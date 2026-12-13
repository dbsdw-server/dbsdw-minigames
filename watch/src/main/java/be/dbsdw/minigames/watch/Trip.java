package be.dbsdw.minigames.watch;

/**
 * The hard threshold: when a player's weighted flags within {@code windowMillis} reach {@code score}, spread over
 * at least {@code minChecks} different checks, a case goes to staff at once, without asking the model, and the
 * player is held until review. Vulcan is tuned very sensitive here, so the score is high on purpose: the most a
 * fair player reached in the logs was 78 in two minutes; a cheat test reached 699.
 */
public record Trip(boolean enabled, int score, long windowMillis, int minChecks) {
    public Trip {
        if (score < 1 || windowMillis < 1000 || minChecks < 1) {
            throw new IllegalArgumentException("trip needs score >= 1, window >= 1 s and min-checks >= 1");
        }
    }

    /** 150 weighted flags in 2 minutes over at least 2 checks. */
    public static Trip defaults() {
        return new Trip(true, 150, Cadence.minutes(2), 2);
    }
}
