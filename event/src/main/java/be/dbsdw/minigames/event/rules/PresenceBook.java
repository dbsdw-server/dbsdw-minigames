package be.dbsdw.minigames.event.rules;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Who survival says is online there, from its last report. A report older than {@link #MAX_AGE} counts as nobody:
 * survival may have stopped, and then its players are not coming.
 *
 * <p>Thread-safe: HTTP threads write, the main thread reads.
 */
public final class PresenceBook {
    /** A report is trusted this long. */
    public static final Duration MAX_AGE = Duration.ofSeconds(20);

    private record Report(Instant at, Set<UUID> online) {}

    private volatile Report report = new Report(Instant.MIN, Set.of());

    public void report(Instant now, Collection<UUID> online) {
        report = new Report(now, Set.copyOf(online));
    }

    /** Who was online on survival in the last report; nobody when it is older than {@link #MAX_AGE}. */
    public Set<UUID> online(Instant now) {
        Report r = report;
        return Duration.between(r.at(), now).compareTo(MAX_AGE) > 0 ? Set.of() : r.online();
    }
}
