package local.screenawake;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.Observer;

public final class MainActivity extends Activity {
    private static final int REQUEST_PERMISSIONS = 1;
    private static final int BACKGROUND = 0xFFF3F7F1;
    private static final int WHITE = Color.WHITE;
    private static final int INK = 0xFF152C23;
    private static final int MUTED = 0xFF496054;
    private static final int GREEN = 0xFF1A684D;
    private static final int PALE_GREEN = 0xFFDEEFE2;

    private final Observer<MonitoringService.Status> observer = this::render;
    private TextView statusTitle;
    private TextView statusDetail;
    private TextView overlayDetail;
    private Button primaryButton;
    private Button overlayButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightNavigationBars(true);
        setContentView(buildContent());
    }

    @Override
    protected void onStart() {
        super.onStart();
        MonitoringService.status().observeForever(observer);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render(MonitoringService.status().getValue());
    }

    @Override
    protected void onStop() {
        MonitoringService.status().removeObserver(observer);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onStop();
    }

    private View buildContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        ViewCompat.setOnApplyWindowInsetsListener(scroll, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        FrameLayout frame = new FrameLayout(this);
        scroll.addView(frame);
        LinearLayout content = column();
        content.setPadding(dp(24), dp(32), dp(24), dp(24));
        int width = getResources().getConfiguration().screenWidthDp >= 600
                ? dp(560) : FrameLayout.LayoutParams.MATCH_PARENT;
        frame.addView(content, new FrameLayout.LayoutParams(width,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        add(content, text(R.string.app_name, 34, INK, true), 0);
        add(content, text(R.string.subtitle, 16, MUTED, false), 8);

        LinearLayout statusCard = card(PALE_GREEN);
        statusTitle = text(R.string.idle, 22, INK, true);
        statusTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusDetail = text(R.string.idle_detail, 15, MUTED, false);
        add(statusCard, statusTitle, 0);
        add(statusCard, statusDetail, 8);
        add(content, statusCard, 28);

        primaryButton = button(R.string.start, GREEN, WHITE);
        primaryButton.setOnClickListener(view -> toggleMonitoring());
        add(content, primaryButton, 12);

        LinearLayout overlayCard = card(WHITE);
        add(overlayCard, text(R.string.overlay_title, 18, INK, true), 0);
        overlayDetail = text(R.string.overlay_disabled, 15, MUTED, false);
        add(overlayCard, overlayDetail, 6);
        overlayButton = button(R.string.enable_overlay, PALE_GREEN, GREEN);
        overlayButton.setOnClickListener(view -> openOverlaySettings());
        add(overlayCard, overlayButton, 14);
        add(content, overlayCard, 18);
        add(content, text(R.string.offline, 14, MUTED, false), 18);
        TextView version = text(R.string.app_version, 13, MUTED, false);
        version.setText(getString(R.string.app_version, BuildConfig.VERSION_NAME));
        add(content, version, 12);
        return scroll;
    }

    private void render(MonitoringService.Status status) {
        if (status == null) {
            return;
        }
        boolean overlayAllowed = Settings.canDrawOverlays(this);
        overlayDetail.setText(overlayAllowed ? R.string.overlay_enabled : R.string.overlay_disabled);
        overlayButton.setText(overlayAllowed ? R.string.manage_overlay : R.string.enable_overlay);
        primaryButton.setText(status.running() ? R.string.stop : R.string.start);
        statusTitle.setText(status.title());
        statusDetail.setText(status.detail());
        if (status.holding()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void toggleMonitoring() {
        MonitoringService.Status status = MonitoringService.status().getValue();
        if (status != null && status.running()) {
            stopService(new Intent(this, MonitoringService.class));
            return;
        }
        boolean needsCamera = checkSelfPermission(Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED;
        boolean needsNotification = Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
                && !getPreferences(MODE_PRIVATE).getBoolean("asked_notifications", false);
        if (needsNotification) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked_notifications", true).apply();
        }
        if (needsCamera && needsNotification) {
            requestPermissions(new String[]{Manifest.permission.CAMERA,
                    Manifest.permission.POST_NOTIFICATIONS}, REQUEST_PERMISSIONS);
        } else if (needsCamera) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_PERMISSIONS);
        } else if (needsNotification) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_PERMISSIONS);
        } else {
            startMonitoring();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_PERMISSIONS || grantResults.length == 0) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startMonitoring();
        } else {
            int message = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
                    ? R.string.camera_permission : R.string.camera_permission_settings;
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        }
    }

    private void startMonitoring() {
        try {
            ContextCompat.startForegroundService(this, new Intent(this, MonitoringService.class));
        } catch (IllegalStateException | SecurityException exception) {
            Toast.makeText(this, R.string.start_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void openOverlaySettings() {
        try {
            Uri packageUri = Uri.fromParts("package", getPackageName(), null);
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri));
        } catch (ActivityNotFoundException exception) {
            Toast.makeText(this, R.string.overlay_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card(int color) {
        LinearLayout card = column();
        card.setBackground(rounded(color));
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        return card;
    }

    private TextView text(int label, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setLineSpacing(dp(3), 1f);
        if (bold) {
            text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        return text;
    }

    private Button button(int label, int background, int foreground) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setTextColor(foreground);
        button.setMinHeight(dp(52));
        button.setPadding(dp(16), dp(9), dp(16), dp(9));
        button.setStateListAnimator(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000),
                rounded(background), null));
        return button;
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(16));
        shape.setColor(color);
        return shape;
    }

    private void add(LinearLayout parent, View child, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topMargin);
        parent.addView(child, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
