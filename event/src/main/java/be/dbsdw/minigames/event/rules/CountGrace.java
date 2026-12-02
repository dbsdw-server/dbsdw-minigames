package be.dbsdw.minigames.event.rules;

import java.time.Duration;
import java.time.Instant;

/**
 * Right after the server starts nobody is online and survival has not reported yet, so the count is 0 although
 * the queue is full. Until the grace has passed a decision that depends on the count (end the event, give up on
 * a round, spread the queue over small matches) must not be made.
 */
public final class CountGrace {
    /** Long enough for players to come back and for several presence reports. */
    public static final Duration DEFAULT = Duration.ofSeconds(90);

    private final Instant since;
    private final Duration grace;

    public CountGrace(Instant since, Duration grace) {
        this.since = since;
        this.grace = grace;
    }

    /** Whether the count can be trusted now. */
    public boolean over(Instant now) {
        return !now.isBefore(since.plus(grace));
    }

    /**
     * Whether the machine may look at the clock. During the grace only the phases that never decide by count
     * go on: a running round, a finished event, and the time before the first start (where the clock only
     * opens the queue and sends reminders).
     */
    public boolean mayTick(Phase phase, Instant now, EventTimes times) {
        return switch (phase) {
            case PLAYING, ENDED -> true;
            case BEFORE, SIGNUP -> now.isBefore(times.start()) || over(now);
            case WAITING, BREAK -> over(now);
        };
    }
}
