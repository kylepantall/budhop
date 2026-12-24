package io.github.kylepantall.budhop.core;

/**
 * Decides when the phone should take the buds.
 *
 * The phone takes them once per playback start and once per call, and only
 * when they are not already here. One attempt per start is what keeps the
 * phone and the Mac from pulling the buds back and forth: if the Mac takes
 * them while the phone is still playing, the phone does not take them back
 * until something new starts.
 */
public final class SwitchPolicy {

    /**
     * How long media must keep playing before it counts. Short sounds from
     * a game or a feed should not move the buds.
     */
    public static final long MEDIA_SUSTAIN_MS = 600;

    /** Minimum gap between attempts, so a connect in flight is not repeated. */
    public static final long COOLDOWN_MS = 8000;

    public enum Trigger { MEDIA, CALL }

    public enum IdleReason {
        DISABLED,
        NO_BUDS_CHOSEN,
        NOTHING_ACTIVE,
        ALREADY_HERE,
        ALREADY_TRIED,
        COOLING_DOWN
    }

    public enum Kind { CONNECT, WAIT, IDLE }

    public static final class Input {
        public boolean enabled;
        public boolean budsChosen;

        public boolean mediaActive;
        /** How long media has been playing without a break. */
        public long mediaActiveForMs;
        /** The buds' media link to this phone is up. */
        public boolean mediaLinkUp;
        /** An attempt was already made for this stretch of playback. */
        public boolean mediaAttempted;

        public boolean callActive;
        /** The buds' call link to this phone is up. */
        public boolean callLinkUp;
        public boolean callAttempted;

        public long sinceLastAttemptMs;
    }

    public static final class Decision {
        public final Kind kind;
        /** Set for CONNECT. */
        public final Trigger trigger;
        /** Set for IDLE. */
        public final IdleReason reason;
        /** Set for WAIT: look again after this long. */
        public final long waitMs;

        private Decision(Kind kind, Trigger trigger, IdleReason reason, long waitMs) {
            this.kind = kind;
            this.trigger = trigger;
            this.reason = reason;
            this.waitMs = waitMs;
        }

        static Decision connect(Trigger trigger) {
            return new Decision(Kind.CONNECT, trigger, null, 0);
        }

        static Decision idle(IdleReason reason) {
            return new Decision(Kind.IDLE, null, reason, 0);
        }

        static Decision waitFor(long ms) {
            return new Decision(Kind.WAIT, null, null, ms);
        }
    }

    private SwitchPolicy() {}

    public static Decision decide(Input in) {
        if (!in.enabled) {
            return Decision.idle(IdleReason.DISABLED);
        }
        if (!in.budsChosen) {
            return Decision.idle(IdleReason.NO_BUDS_CHOSEN);
        }

        // A call matters more than media and is never worth delaying.
        boolean callWants = in.callActive && !in.callLinkUp && !in.callAttempted;
        boolean mediaWants = in.mediaActive && !in.mediaLinkUp && !in.mediaAttempted;

        if (callWants || mediaWants) {
            if (in.sinceLastAttemptMs < COOLDOWN_MS) {
                return Decision.idle(IdleReason.COOLING_DOWN);
            }
            if (callWants) {
                return Decision.connect(Trigger.CALL);
            }
            if (in.mediaActiveForMs < MEDIA_SUSTAIN_MS) {
                return Decision.waitFor(MEDIA_SUSTAIN_MS - in.mediaActiveForMs);
            }
            return Decision.connect(Trigger.MEDIA);
        }

        if (!in.callActive && !in.mediaActive) {
            return Decision.idle(IdleReason.NOTHING_ACTIVE);
        }
        boolean callSettled = !in.callActive || in.callLinkUp;
        boolean mediaSettled = !in.mediaActive || in.mediaLinkUp;
        return Decision.idle(callSettled && mediaSettled ? IdleReason.ALREADY_HERE : IdleReason.ALREADY_TRIED);
    }
}
