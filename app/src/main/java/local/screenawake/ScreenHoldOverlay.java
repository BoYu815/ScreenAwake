package local.screenawake;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.ImageView;

final class ScreenHoldOverlay {
    private static final int BASE_FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;

    private final Context context;
    private final WindowManager windows;
    private final Display display;
    private final SharedPreferences position;
    private final int touchSlop;
    private ImageView indicator;
    private WindowManager.LayoutParams params;
    private boolean eyesOpen;
    private int pointerId = -1;
    private boolean dragging;
    private float touchX;
    private float touchY;
    private int startX;
    private int startY;
    private Point dragLimits;

    ScreenHoldOverlay(Context service, Display display) {
        this.display = display;
        Context displayContext = service.createDisplayContext(display);
        context = Build.VERSION.SDK_INT >= 30
                ? displayContext.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                : displayContext;
        windows = context.getSystemService(WindowManager.class);
        position = service.getSharedPreferences("eye_position", Context.MODE_PRIVATE);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    boolean render(boolean visible, boolean looking, boolean holding) {
        if (!Settings.canDrawOverlays(context)) {
            hide();
            return false;
        }
        if (!visible) {
            hide();
            return true;
        }

        int flags = BASE_FLAGS | (holding ? WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON : 0);
        boolean attaching = indicator == null;
        if (!attaching && eyesOpen == looking && params.flags == flags) {
            return true;
        }
        if (attaching) {
            indicator = createIndicator();
            params = createLayout();
            restorePosition();
        }
        if (attaching || eyesOpen != looking) {
            indicator.setImageResource(looking ? R.drawable.ic_eye_open : R.drawable.ic_eye_closed);
            eyesOpen = looking;
        }
        params.flags = flags;
        params.setTitle(looking ? "ScreenAwakeEyeOpen" : "ScreenAwakeEyeClosed");
        if (!attaching) {
            return updateLayout();
        }
        try {
            windows.addView(indicator, params);
            return true;
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException
                 | SecurityException | IllegalArgumentException exception) {
            hide();
            return false;
        }
    }

    void hide() {
        if (indicator == null) {
            return;
        }
        finishDrag();
        try {
            windows.removeViewImmediate(indicator);
        } catch (IllegalArgumentException ignored) {
            // The system can detach the window when permission is revoked.
        }
        indicator = null;
        params = null;
    }

    void onConfigurationChanged() {
        if (indicator != null) {
            finishDrag();
            params.width = dp(48);
            params.height = dp(36);
            restorePosition();
            updateLayout();
        }
    }

    private ImageView createIndicator() {
        ImageView eye = new ImageView(context);
        eye.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        eye.setScaleType(ImageView.ScaleType.FIT_CENTER);
        eye.setPadding(dp(9), dp(5), dp(9), dp(5));
        eye.setOnTouchListener(this::moveIndicator);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(18));
        background.setColor(0xFF152C23);
        background.setStroke(dp(1), 0xFFFFFFFF);
        eye.setBackground(background);
        return eye;
    }

    private WindowManager.LayoutParams createLayout() {
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(dp(48), dp(36),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                BASE_FLAGS, PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | Gravity.END;
        if (Build.VERSION.SDK_INT >= 30) {
            layout.setFitInsetsTypes(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            layout.setFitInsetsIgnoringVisibility(true);
        }
        return layout;
    }

    private boolean updateLayout() {
        try {
            windows.updateViewLayout(indicator, params);
            return true;
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException
                 | SecurityException | IllegalArgumentException exception) {
            hide();
            return false;
        }
    }

    private boolean moveIndicator(View view, MotionEvent event) {
        if (params == null) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pointerId = event.getPointerId(0);
                touchX = event.getRawX();
                touchY = event.getRawY();
                startX = params.x;
                startY = params.y;
                dragLimits = positionLimits();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() != 1 || event.getPointerId(0) != pointerId) {
                    return true;
                }
                float dx = event.getRawX() - touchX;
                float dy = event.getRawY() - touchY;
                if (!dragging && Math.hypot(dx, dy) < touchSlop) {
                    return true;
                }
                dragging = true;
                boolean rightAnchored = context.getResources().getConfiguration().getLayoutDirection()
                        == View.LAYOUT_DIRECTION_LTR;
                int x = clamp(startX + Math.round(rightAnchored ? -dx : dx), dragLimits.x);
                int y = clamp(startY + Math.round(dy), dragLimits.y);
                if (x != params.x || y != params.y) {
                    params.x = x;
                    params.y = y;
                    updateLayout();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging) {
                    view.performClick();
                }
                finishDrag();
                return true;
            case MotionEvent.ACTION_CANCEL:
                finishDrag();
                return true;
            default:
                return true;
        }
    }

    private void finishDrag() {
        if (dragging) {
            SharedPreferences.Editor editor = position.edit();
            if (dragLimits.x > 0) {
                editor.putFloat("x", (float) params.x / dragLimits.x);
            }
            if (dragLimits.y > 0) {
                editor.putFloat("y", (float) params.y / dragLimits.y);
            }
            editor.apply();
        }
        pointerId = -1;
        dragging = false;
        dragLimits = null;
    }

    private void restorePosition() {
        Point limits = positionLimits();
        float x = position.getFloat("x", -1);
        float y = position.getFloat("y", -1);
        params.x = clamp(x < 0 ? dp(14) : Math.round(x * limits.x), limits.x);
        params.y = clamp(y < 0 ? dp(12) : Math.round(y * limits.y), limits.y);
    }

    private Point positionLimits() {
        int width;
        int height;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = windows.getCurrentWindowMetrics();
            Rect bounds = metrics.getBounds();
            Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            width = bounds.width() - insets.left - insets.right;
            height = bounds.height() - insets.top - insets.bottom;
        } else {
            Point size = new Point();
            display.getSize(size);
            width = size.x;
            height = size.y - dp(24);
        }
        return new Point(Math.max(0, width - params.width), Math.max(0, height - params.height));
    }

    private static int clamp(int value, int maximum) {
        return Math.max(0, Math.min(value, maximum));
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
