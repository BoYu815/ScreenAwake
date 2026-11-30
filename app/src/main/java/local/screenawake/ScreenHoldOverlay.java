package local.screenawake;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

final class ScreenHoldOverlay {
    private final Context context;
    private final WindowManager windows;
    private View indicator;

    ScreenHoldOverlay(Context service, Display display) {
        Context displayContext = service.createDisplayContext(display);
        context = Build.VERSION.SDK_INT >= 30
                ? displayContext.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                : displayContext;
        windows = context.getSystemService(WindowManager.class);
    }

    boolean setHolding(boolean hold) {
        if (!hold || !Settings.canDrawOverlays(context)) {
            if (indicator != null) {
                try {
                    windows.removeViewImmediate(indicator);
                } catch (IllegalArgumentException ignored) {
                    // The system can detach the window when permission is revoked.
                }
                indicator = null;
            }
            return false;
        }
        if (indicator != null) {
            return true;
        }

        View dot = new View(context);
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xFF1A684D);
        circle.setStroke(dp(1), 0xFFFFFFFF);
        dot.setBackground(circle);

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(dp(12), dp(12),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = dp(14);
        params.y = dp(8);
        params.alpha = 0.65f;
        params.setTitle("ScreenAwakeIndicator");
        try {
            windows.addView(dot, params);
            indicator = dot;
            return true;
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException
                 | SecurityException exception) {
            return false;
        }
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
