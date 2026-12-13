package be.dbsdw.minigames.event.rules;

import java.time.Instant;

/**
 * What the event says about its next start: when it is, and whether it will really happen with the players who
 * count now. Survival uses it to move queued players, and the play lock to keep arenas free.
 *
 * @param nextStart null when no start is planned
 */
public record StatusPlan(Instant nextStart, boolean willStart) {
    /**
     * @param nextStart  {@link EventState#nextStart()}
     * @param deadline   after this, small matches start with everyone who counts
     * @param needed     players a big match needs
     * @param counting   queued players who count now
     */
    public static StatusPlan of(Phase phase, Instant nextStart, Instant deadline, int needed, int counting,
                                Instant now) {
        return switch (phase) {
            case BEFORE, PLAYING, ENDED -> new StatusPlan(nextStart, false);
            case SIGNUP, WAITING, BREAK -> {
                if (nextStart != null) {
                    // A start after the deadline is small when too few count (a round replayed after a restart).
                    boolean small = phase == Phase.WAITING && !nextStart.isBefore(deadline) && counting >= 2;
                    yield new StatusPlan(nextStart, counting >= needed || small);
                }
                // Waiting for enough players: at the deadline small matches start for two or more.
                if (phase == Phase.WAITING && now.isBefore(deadline)) {
                    yield new StatusPlan(deadline, counting >= 2);
                }
                yield new StatusPlan(null, false);
            }
        };
    }
}
