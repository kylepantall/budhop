package io.github.kylepantall.budhop.core;

/**
 * Tracks one stretch of playback, so the phone tries for the buds once per
 * stretch and not once per track.
 *
 * Players often stop for a moment between tracks. A pause shorter than
 * {@link #RESTART_GAP_MS} counts as the same stretch; a longer one means the
 * next start is a new one, which is allowed its own attempt.
 */
public final class PlaybackSession {

    public static final long RESTART_GAP_MS = 2500;

    private static final long NOT_ACTIVE = -1;

    private long activeSince = NOT_ACTIVE;
    private long inactiveSince;
    private boolean everStopped;
    private boolean attempted;

    public void update(boolean active, long nowMs) {
        if (active) {
            if (activeSince != NOT_ACTIVE) {
                return;
            }
            boolean sameStretch = everStopped && nowMs - inactiveSince < RESTART_GAP_MS;
            if (!sameStretch) {
                attempted = false;
            }
            activeSince = nowMs;
        } else if (activeSince != NOT_ACTIVE) {
            activeSince = NOT_ACTIVE;
            inactiveSince = nowMs;
            everStopped = true;
        }
    }

    public boolean isActive() {
        return activeSince != NOT_ACTIVE;
    }

    public long activeForMs(long nowMs) {
        return isActive() ? nowMs - activeSince : 0;
    }

    public boolean attempted() {
        return attempted;
    }

    public void markAttempted() {
        attempted = true;
    }
}
