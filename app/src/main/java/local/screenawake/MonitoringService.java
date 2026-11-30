package local.screenawake;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.hardware.display.DisplayManager;
import android.media.Image;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.Display;

import androidx.camera.core.Camera;
import androidx.camera.core.CameraInfoUnavailableException;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.CameraState;
import androidx.camera.core.ExperimentalGetImage;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleService;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ProcessLifecycleOwner;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MonitoringService extends LifecycleService {
    private static final String TAG = "ScreenAwake";
    private static final String ACTION_STOP = "local.screenawake.STOP";
    private static final String CHANNEL_ID = "attention";
    private static final int NOTIFICATION_ID = 1;
    private static final long SAMPLE_INTERVAL_MS = 400;
    private static final long CHECK_INTERVAL_MS = 500;

    record Status(boolean running, boolean holding, int title, int detail) {}

    private static final Status IDLE = new Status(false, false, R.string.idle, R.string.idle_detail);
    private static final MutableLiveData<Status> STATUS = new MutableLiveData<>(IDLE);

    static LiveData<Status> status() {
        return STATUS;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AttentionGate attention = new AttentionGate();
    private final ExecutorService analysisExecutor = Executors.newSingleThreadExecutor();
    private final LifecycleEventObserver activityVisibility = (source, event) -> {
        if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_STOP) {
            updateAttentionStatus();
        }
    };
    private final Runnable check = new Runnable() {
        @Override
        public void run() {
            if (running) {
                updateCameraAndStatus();
                handler.postDelayed(this, CHECK_INTERVAL_MS);
            }
        }
    };
    private final BroadcastReceiver screenEvents = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                stopCamera();
            }
            updateCameraAndStatus();
        }
    };

    private Executor mainExecutor;
    private PowerManager power;
    private KeyguardManager keyguard;
    private NotificationManager notifications;
    private Display display;
    private ScreenHoldOverlay overlay;
    private FaceDetector detector;
    private ProcessCameraProvider provider;
    private Camera camera;
    private ImageAnalysis analysis;
    private boolean running;
    private boolean receiverRegistered;
    private boolean cameraUnavailable;
    private boolean receivedResult;
    private boolean detectorFailed;
    private int stopReason;
    private int lastNotificationText;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        super.onStartCommand(intent, flags, startId);
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) {
            return START_NOT_STICKY;
        }

        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW));
        try {
            int serviceType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA : 0;
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(R.string.starting),
                    serviceType);
        } catch (SecurityException | IllegalStateException exception) {
            failAndStop(R.string.start_failed, exception);
            return START_NOT_STICKY;
        }
        lastNotificationText = R.string.starting;
        running = true;
        mainExecutor = ContextCompat.getMainExecutor(this);
        power = getSystemService(PowerManager.class);
        keyguard = getSystemService(KeyguardManager.class);
        display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if (display != null) {
            overlay = new ScreenHoldOverlay(this, display);
        }

        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        ContextCompat.registerReceiver(this, screenEvents, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        receiverRegistered = true;

        try {
            detector = FaceDetection.getClient(new FaceDetectorOptions.Builder()
                    .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                    .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                    .setMinFaceSize(0.14f)
                    .build());
            ListenableFuture<ProcessCameraProvider> pendingProvider = ProcessCameraProvider.getInstance(this);
            pendingProvider.addListener(() -> initializeCamera(pendingProvider), mainExecutor);
            ProcessLifecycleOwner.get().getLifecycle().addObserver(activityVisibility);
            check.run();
        } catch (RuntimeException exception) {
            failAndStop(R.string.camera_failed, exception);
        }
        return START_NOT_STICKY;
    }

    private void initializeCamera(ListenableFuture<ProcessCameraProvider> pendingProvider) {
        if (!running) {
            return;
        }
        try {
            provider = pendingProvider.get();
            if (!provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                failAndStop(R.string.no_front_camera, null);
                return;
            }
            updateCameraAndStatus();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            failAndStop(R.string.camera_failed, exception);
        } catch (ExecutionException | CameraInfoUnavailableException | RuntimeException exception) {
            failAndStop(R.string.camera_failed, exception);
        }
    }

    private boolean screenUnlocked() {
        return power.isInteractive() && !keyguard.isKeyguardLocked();
    }

    private void updateCameraAndStatus() {
        if (!running) {
            return;
        }
        if (!screenUnlocked()) {
            stopCamera();
            updateStatus(new Status(true, false, R.string.paused, R.string.paused_detail), R.string.paused);
            return;
        }
        if (provider != null && analysis == null) {
            try {
                startCamera();
            } catch (RuntimeException exception) {
                failAndStop(R.string.camera_failed, exception);
                return;
            }
        }
        if (analysis != null && display != null) {
            analysis.setTargetRotation(display.getRotation());
        }
        updateAttentionStatus();
    }

    @androidx.annotation.OptIn(markerClass = ExperimentalGetImage.class)
    private void startCamera() {
        ResolutionSelector resolution = new ResolutionSelector.Builder()
                .setResolutionStrategy(new ResolutionStrategy(new Size(640, 480),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build();
        ImageAnalysis source = new ImageAnalysis.Builder()
                .setResolutionSelector(resolution)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build();
        if (display != null) {
            source.setTargetRotation(display.getRotation());
        }
        source.setAnalyzer(analysisExecutor, new FrameAnalyzer(source, detector, mainExecutor));
        analysis = source;
        camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, source);
        camera.getCameraInfo().getCameraState().observe(this, state -> {
            if (!running || analysis != source) {
                return;
            }
            cameraUnavailable = state.getError() != null
                    || state.getType() == CameraState.Type.PENDING_OPEN;
            if (cameraUnavailable || state.getType() != CameraState.Type.OPEN) {
                attention.reset();
                receivedResult = false;
            }
            updateAttentionStatus();
        });
    }

    private void stopCamera() {
        attention.reset();
        cameraUnavailable = false;
        receivedResult = false;
        detectorFailed = false;
        if (overlay != null) {
            overlay.hide();
        }
        ImageAnalysis source = analysis;
        analysis = null;
        if (camera != null) {
            camera.getCameraInfo().getCameraState().removeObservers(this);
            camera = null;
        }
        if (source != null) {
            source.clearAnalyzer();
            provider.unbind(source);
        }
    }

    private void updateAttentionStatus() {
        if (!running || !screenUnlocked()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        boolean holding = attention.shouldHold(now);
        boolean appVisible = ProcessLifecycleOwner.get().getLifecycle().getCurrentState()
                .isAtLeast(Lifecycle.State.STARTED);
        boolean crossApp = overlay != null && overlay.render(!appVisible, attention.isLooking(now), holding);
        if (cameraUnavailable) {
            updateStatus(new Status(true, false, R.string.camera_unavailable,
                    R.string.camera_unavailable_detail), R.string.notification_waiting);
        } else if (detectorFailed) {
            updateStatus(new Status(true, false, R.string.status_error, R.string.detector_failed),
                    R.string.detector_failed);
        } else if (holding) {
            int detail = crossApp ? R.string.holding_detail : R.string.holding_app_only;
            updateStatus(new Status(true, true, R.string.holding, detail), R.string.notification_default);
        } else if (receivedResult) {
            updateStatus(new Status(true, false, R.string.searching, R.string.searching_detail),
                    R.string.notification_default);
        } else {
            updateStatus(new Status(true, false, R.string.starting, R.string.searching_detail), R.string.starting);
        }
    }

    private void updateStatus(Status status, int notificationText) {
        if (!status.equals(STATUS.getValue())) {
            STATUS.setValue(status);
        }
        if (notificationText != lastNotificationText) {
            notifications.notify(NOTIFICATION_ID, notification(notificationText));
            lastNotificationText = notificationText;
        }
    }

    private Notification notification(int detail) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, MonitoringService.class)
                .setAction(ACTION_STOP), flags);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(detail))
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(0, getString(R.string.stop), stop)
                .build();
    }

    private void failAndStop(int detail, Throwable exception) {
        if (exception != null) {
            Log.w(TAG, "Unable to start attention detection", exception);
        }
        stopReason = detail;
        running = false;
        stopSelf();
    }

    @Override
    public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (overlay != null) {
            overlay.onConfigurationChanged();
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(check);
        ProcessLifecycleOwner.get().getLifecycle().removeObserver(activityVisibility);
        if (receiverRegistered) {
            unregisterReceiver(screenEvents);
        }
        stopCamera();
        if (detector != null) {
            detector.close();
        }
        analysisExecutor.shutdown();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        STATUS.setValue(stopReason == 0 ? IDLE
                : new Status(false, false, R.string.status_error, stopReason));
        super.onDestroy();
    }

    private static boolean looksAtScreen(Face face) {
        Float leftEye = face.getLeftEyeOpenProbability();
        Float rightEye = face.getRightEyeOpenProbability();
        return leftEye != null && rightEye != null && leftEye >= 0.5f && rightEye >= 0.5f
                && Math.abs(face.getHeadEulerAngleX()) <= 25f
                && Math.abs(face.getHeadEulerAngleY()) <= 18f
                && Math.abs(face.getHeadEulerAngleZ()) <= 35f;
    }

    @ExperimentalGetImage
    private final class FrameAnalyzer implements ImageAnalysis.Analyzer {
        private final ImageAnalysis source;
        private final FaceDetector faceDetector;
        private final Executor resultExecutor;
        private long lastSampleAt = -SAMPLE_INTERVAL_MS;

        FrameAnalyzer(ImageAnalysis source, FaceDetector faceDetector, Executor resultExecutor) {
            this.source = source;
            this.faceDetector = faceDetector;
            this.resultExecutor = resultExecutor;
        }

        @Override
        public void analyze(ImageProxy frame) {
            long now = SystemClock.elapsedRealtime();
            if (now - lastSampleAt < SAMPLE_INTERVAL_MS) {
                frame.close();
                return;
            }
            Image image = frame.getImage();
            if (image == null) {
                frame.close();
                return;
            }
            lastSampleAt = now;
            try {
                InputImage input = InputImage.fromMediaImage(image, frame.getImageInfo().getRotationDegrees());
                faceDetector.process(input).addOnCompleteListener(resultExecutor, task -> {
                    frame.close();
                    if (!running || analysis != source || !screenUnlocked()) {
                        return;
                    }
                    if (task.isSuccessful()) {
                        boolean looking = false;
                        for (Face face : task.getResult()) {
                            if (looksAtScreen(face)) {
                                looking = true;
                                break;
                            }
                        }
                        cameraUnavailable = false;
                        detectorFailed = false;
                        receivedResult = true;
                        attention.record(looking, now);
                        updateAttentionStatus();
                    } else {
                        reportFailure();
                    }
                });
            } catch (RuntimeException exception) {
                frame.close();
                resultExecutor.execute(this::reportFailure);
            }
        }

        private void reportFailure() {
            if (running && analysis == source && screenUnlocked()) {
                attention.reset();
                detectorFailed = true;
                updateAttentionStatus();
            }
        }
    }
}
