package local.screenawake;

final class AttentionGate {
    private static final long CONFIRMATION_WINDOW_MS = 1_600;
    private static final long INDICATOR_GRACE_MS = 1_000;
    private static final long LOOK_AWAY_GRACE_MS = 4_000;
    private static final long STALE_FRAME_MS = 2_500;

    private long lastFrameAt = -1;
    private long previousMatchAt = -1;
    private long lastConfirmedAt = -1;

    void record(boolean looking, long now) {
        if (!shouldHold(now)) {
            lastConfirmedAt = -1;
        }
        lastFrameAt = now;
        if (looking) {
            if (lastConfirmedAt >= 0 || (previousMatchAt >= 0
                    && now - previousMatchAt <= CONFIRMATION_WINDOW_MS)) {
                lastConfirmedAt = now;
            }
            previousMatchAt = now;
        } else {
            previousMatchAt = -1;
        }
    }

    boolean shouldHold(long now) {
        return lastConfirmedAt >= 0 && now - lastConfirmedAt < LOOK_AWAY_GRACE_MS
                && now - lastFrameAt < STALE_FRAME_MS;
    }

    boolean isLooking(long now) {
        return shouldHold(now) && now - lastConfirmedAt < INDICATOR_GRACE_MS;
    }

    void reset() {
        lastFrameAt = -1;
        previousMatchAt = -1;
        lastConfirmedAt = -1;
    }
}
