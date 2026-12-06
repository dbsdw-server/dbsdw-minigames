package be.dbsdw.minigames.watch;

/**
 * When a case goes on to staff: "real cheat" scored at least {@code twice} on two checkpoints in a row, or at
 * least {@code once} on one.
 */
public record Escalation(double twice, double once) {
    public Escalation {
        if (!(twice > 0 && twice <= once && once <= 1)) {
            throw new IllegalArgumentException("need 0 < twice <= once <= 1");
        }
    }

    /** 0.6 twice in a row or 0.8 once. The small model is rarely more sure than that, and staff would rather
     * see an extra case than miss a cheater. */
    public static Escalation defaults() {
        return new Escalation(0.6, 0.8);
    }

    /** Whether {@code realCheat} on this checkpoint counts toward the two-in-a-row rule. */
    public boolean high(double realCheat) {
        return realCheat >= twice;
    }

    /** Whether to escalate now, given whether the previous checkpoint was already high. */
    public boolean escalate(double realCheat, boolean previousHigh) {
        return realCheat >= once || (previousHigh && high(realCheat));
    }
}
