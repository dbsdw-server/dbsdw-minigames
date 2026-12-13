package be.dbsdw.minigames.event.rules;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** What the machine asks the plugin to do; the plugin does it and tells the machine how it went. */
public sealed interface EventAction {
    /** The signup opened: tell everyone. */
    record QueueOpened() implements EventAction {
    }

    /** {@code minutes} before the next start: remind everyone. */
    record Reminder(int minutes) implements EventAction {
    }

    /** Not enough players at the start: the queue stays open until the deadline. */
    record Extended(Instant deadline) implements EventAction {
    }

    /** Still waiting for the first match: from now on {@code needed} players are enough, until the deadline. */
    record Lowered(int needed, Instant deadline) implements EventAction {
    }

    /**
     * Start one match per group, with these players (queue order for a big match, random order for small
     * ones). Splitting a group into teams is the plugin's job. Then call {@code EventMachine#started}.
     *
     * @param big a big match on the event mode; false: small matches on team deathmatch
     */
    record Start(List<List<UUID>> groups, boolean big) implements EventAction {
        public Start {
            groups = groups.stream().map(List::copyOf).toList();
        }
    }

    /** The first match is over: survival opens. */
    record OpenSurvival() implements EventAction {
    }

    /** Every match of the round is over; the next round may start at {@code nextStart}. */
    record BreakStarted(Instant nextStart) implements EventAction {
    }

    /** The event is over: tell the queue (see {@code EventMachine#endedQueue}). */
    record Ended() implements EventAction {
    }
}
