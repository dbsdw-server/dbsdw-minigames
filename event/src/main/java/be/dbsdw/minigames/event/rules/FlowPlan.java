package be.dbsdw.minigames.event.rules;

import java.time.Duration;
import java.time.Instant;

/**
 * When the extras around a start happen (owner, 2026-12-06): the warm-up from a while before the first match, and the
 * vote in the last minute before a start that will really happen. No Bukkit; the controller asks once a second.
 *
 * @param warmupLead how long before the first match the warm-up opens (13:45 for 14:00)
 * @param voteLead   the vote opens this long before a start
 * @param voteLength how long the vote is open (it closes {@code voteLead - voteLength} before the start)
 */
public record FlowPlan(Duration warmupLead, Duration voteLead, Duration voteLength) {
    public FlowPlan {
        if (warmupLead.isNegative() || voteLength.isNegative() || voteLength.isZero()
                || voteLead.compareTo(voteLength) < 0) {
            throw new IllegalArgumentException("need warm-up lead >= 0 and vote lead >= vote length > 0");
        }
    }

    /** Where the vote stands for an upcoming start. */
    public enum VoteStage {
        /** No start near, or it is too early. */
        NONE,
        /** Players vote now. */
        OPEN,
        /** The vote is over; the start comes. */
        CLOSED
    }

    /**
     * The start that is coming for sure: a manual start (staff's countdown) wins; otherwise the planned start when
     * it will happen with the players who count now. Null when none.
     */
    public static Instant upcoming(Instant manual, Instant planned, boolean willStart) {
        if (manual != null) {
            return manual;
        }
        return willStart ? planned : null;
    }

    /** The vote's stage for {@code upcoming} (see {@link #upcoming}); only in phases that start rounds. */
    public VoteStage vote(Phase phase, Instant upcoming, Instant now) {
        if (upcoming == null || !startsRounds(phase) || now.isBefore(upcoming.minus(voteLead))) {
            return VoteStage.NONE;
        }
        return now.isBefore(upcoming.minus(voteLead).plus(voteLength)) ? VoteStage.OPEN : VoteStage.CLOSED;
    }

    /** When the vote for {@code upcoming} closes. */
    public Instant voteCloses(Instant upcoming) {
        return upcoming.minus(voteLead).plus(voteLength);
    }

    /**
     * Whether the warm-up is open: from {@code warmupLead} before the first match, in the phases that wait for a
     * round, until the vote of an upcoming start begins, and never while a round is being started.
     *
     * @param firstStart the time of the first match (times.start)
     */
    public boolean warmup(Phase phase, Instant firstStart, Instant upcoming, boolean starting, Instant now) {
        if (starting || !startsRounds(phase) || now.isBefore(firstStart.minus(warmupLead))) {
            return false;
        }
        return upcoming == null || now.isBefore(upcoming.minus(voteLead));
    }

    private static boolean startsRounds(Phase phase) {
        return phase == Phase.SIGNUP || phase == Phase.WAITING || phase == Phase.BREAK;
    }
}
