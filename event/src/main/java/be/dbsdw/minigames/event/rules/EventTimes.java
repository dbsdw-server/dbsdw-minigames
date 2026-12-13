package be.dbsdw.minigames.event.rules;

import java.time.Duration;
import java.time.Instant;

/**
 * The event's clock and numbers, from the config.
 *
 * @param signup      the queue opens
 * @param start       the first match starts, with {@code needed} players
 * @param deadline    after this, whoever is there is spread over small matches
 * @param warning     the countdown between "enough players" and the start of a waiting match
 * @param breakTime   the pause after a round
 * @param needed      players a big match needs
 * @param maxPerTeam  most players one team of a match takes
 * @param lowerAfter  this long after {@code start}, still waiting for the first match, {@code lowerNeeded} is enough
 * @param lowerNeeded players the first big match needs from then on; {@code needed} for no lowering
 */
public record EventTimes(Instant signup, Instant start, Instant deadline, Duration warning, Duration breakTime,
                         int needed, int maxPerTeam, Duration lowerAfter, int lowerNeeded) {
    /** Times without a lowered number. */
    public EventTimes(Instant signup, Instant start, Instant deadline, Duration warning, Duration breakTime,
                      int needed, int maxPerTeam) {
        this(signup, start, deadline, warning, breakTime, needed, maxPerTeam, Duration.ZERO, needed);
    }

    public EventTimes {
        if (signup.isAfter(start) || start.isAfter(deadline)) {
            throw new IllegalArgumentException("signup, start and deadline must be in that order");
        }
        if (warning.isNegative() || warning.isZero() || breakTime.isNegative() || breakTime.isZero()) {
            throw new IllegalArgumentException("the warning and the break must be longer than 0");
        }
        if (needed < 2 || maxPerTeam < 1) {
            throw new IllegalArgumentException("needed must be 2 or more and maxPerTeam 1 or more");
        }
        if (lowerAfter.isNegative() || lowerNeeded < 2 || lowerNeeded > needed) {
            throw new IllegalArgumentException("the lowered number must be 2 or more and at most needed, and its time "
                    + "not before the start");
        }
    }

    /** Whether the lowered number holds for a first match at this moment. */
    public boolean lowered(Instant now) {
        return lowerNeeded < needed && !now.isBefore(start.plus(lowerAfter));
    }
}
