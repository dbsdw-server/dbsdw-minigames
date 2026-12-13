package be.dbsdw.minigames.bridge.gate;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The safety net for the AuthMe login event: while the gate is EVENT, a player who is logged in but was never put in
 * the line (the event did not fire for a fresh registration, a session login or a ticket login) would wait at spawn
 * forever. This decides who is due for the normal enter path. It never overrides the line's own rules: a player who
 * is already in the line, being sent, waiting for a retry, held back by the loop rule, or who cannot travel is not
 * due, and nobody is due twice within {@link #EVERY}.
 *
 * <p>Thread-safe.
 */
public final class EnterSweep {
    /** At most one entry per player in this time. */
    public static final Duration EVERY = Duration.ofSeconds(10);
    /** A player seen logged in this long ago has had their chance through the login event. */
    public static final Duration LOGIN_PATH_GRACE = Duration.ofSeconds(5);

    /** What is known about one player right now. */
    public record Candidate(boolean authenticated, boolean exempt, boolean eligible, boolean inLine,
                            boolean retryPending, boolean loopBlocked) {}

    private final Map<UUID, Instant> firstSeen = new HashMap<>();
    private final Map<UUID, Instant> lastEntered = new HashMap<>();

    /** Whether the player is to be put through the enter path now; true is recorded as an entry. */
    public synchronized boolean due(UUID player, Candidate c, Instant now) {
        if (!c.authenticated()) {
            firstSeen.remove(player);
            return false;
        }
        Instant seen = firstSeen.computeIfAbsent(player, id -> now);
        if (c.exempt() || !c.eligible() || c.inLine() || c.retryPending() || c.loopBlocked()
                || Duration.between(seen, now).compareTo(LOGIN_PATH_GRACE) < 0) {
            return false;
        }
        Instant last = lastEntered.get(player);
        if (last != null && Duration.between(last, now).compareTo(EVERY) < 0) {
            return false;
        }
        lastEntered.put(player, now);
        return true;
    }

    public synchronized void forget(UUID player) {
        firstSeen.remove(player);
        lastEntered.remove(player);
    }

    /** The gate left EVENT. */
    public synchronized void forgetAll() {
        firstSeen.clear();
        lastEntered.clear();
    }
}
