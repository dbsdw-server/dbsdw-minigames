package be.dbsdw.minigames.event.rules;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Starts the matches of a round. A group whose match cannot start yet (a player busy, no free arena, too few
 * players here) is tried again every {@link #RETRY_EVERY} for {@link #RETRY_FOR}, then dropped, so a group that
 * never starts cannot hold the round up: the caller learns the number of matches that really started once, when
 * nothing is left to try, and tells the machine ({@code EventMachine#started}). Until then the machine does not
 * know how many matches the round has; matches that end meanwhile are counted by it already.
 *
 * <p>For the main thread only. The launcher decides who is placed and must not throw.
 */
public final class RoundStarter {
    public enum Result {
        /** The match started. */
        STARTED,
        /** Not now; try again while there is time. */
        RETRY,
        /** Never; do not try again. */
        FAILED
    }

    @FunctionalInterface
    public interface Launcher {
        Result launch(List<UUID> group, boolean big);
    }

    public static final Duration RETRY_EVERY = Duration.ofSeconds(10);
    public static final Duration RETRY_FOR = Duration.ofMinutes(1);

    private final Launcher launcher;
    private List<List<UUID>> waiting = List.of();
    private boolean big;
    private int started;
    private Instant began;
    private Instant nextTry;
    private boolean active;

    public RoundStarter(Launcher launcher) {
        this.launcher = launcher;
    }

    /** Whether groups are still being tried. */
    public boolean active() {
        return active;
    }

    /** Groups still to start. */
    public int pending() {
        return waiting.size();
    }

    /**
     * Tries every group once.
     *
     * @return the number of matches started when nothing is left to try, else empty (see {@link #tick})
     * @throws IllegalStateException when a round is still being started
     */
    public OptionalInt begin(Instant now, List<List<UUID>> groups, boolean big) {
        if (active) {
            throw new IllegalStateException("a round is still being started");
        }
        this.waiting = new ArrayList<>(groups);
        this.big = big;
        this.started = 0;
        this.began = now;
        this.active = true;
        return attempt(now);
    }

    /** Retries the groups left when it is time; the number of matches started once nothing is left to try. */
    public OptionalInt tick(Instant now) {
        if (!active || now.isBefore(nextTry)) {
            return OptionalInt.empty();
        }
        return attempt(now);
    }

    /** Gives up on the groups left (the event was stopped). */
    public void cancel() {
        active = false;
        waiting = List.of();
    }

    private OptionalInt attempt(Instant now) {
        List<List<UUID>> left = new ArrayList<>();
        for (List<UUID> group : waiting) {
            switch (launcher.launch(group, big)) {
                case STARTED -> started++;
                case RETRY -> left.add(group);
                case FAILED -> { }
            }
        }
        waiting = left;
        if (left.isEmpty() || !now.isBefore(began.plus(RETRY_FOR))) {
            active = false;
            waiting = List.of();
            return OptionalInt.of(started);
        }
        nextTry = now.plus(RETRY_EVERY);
        return OptionalInt.empty();
    }
}
