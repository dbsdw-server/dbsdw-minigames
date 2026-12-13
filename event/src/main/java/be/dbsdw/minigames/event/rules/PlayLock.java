package be.dbsdw.minigames.event.rules;

import java.time.Duration;
import java.time.Instant;

/** When players may not join a queue or room because arenas and players are needed for a start. */
public final class PlayLock {
    /** The lock starts this long before a start. */
    public static final Duration LEAD = Duration.ofMinutes(5);

    private PlayLock() {}

    /**
     * Whether a start is near: from {@link #LEAD} before {@code next} (also when it is due and the tick has not
     * come yet), and while a round is still being started (its groups are being retried).
     *
     * @param next     when the next start is due, or null when none is planned
     * @param starting a round's matches are being started now
     */
    public static boolean window(Phase phase, Instant next, boolean starting, Instant now) {
        if (starting) {
            return true;
        }
        if (phase == Phase.BEFORE || phase == Phase.PLAYING || phase == Phase.ENDED || next == null) {
            return false;
        }
        return !now.isBefore(next.minus(LEAD));
    }

    /**
     * Whether a player may not join a queue or room. The queue's own players are always held back in the
     * window. Everyone else only when the round will really start, because then the arenas are needed; the
     * game does not tell which queue the player wants, so the paintball queue cannot be told apart.
     */
    public static boolean locked(boolean window, boolean willStart, boolean queued) {
        return window && (queued || willStart);
    }
}
