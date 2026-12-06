package be.dbsdw.minigames.event.rules;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The vote for the next round's map and mode: a fixed number of options, one vote per player (a new vote replaces
 * the old one), open until a fixed moment. Players who do not vote do not count. A tie, or no votes at all, goes to
 * option 0 (Maanwoud, owner 2026-12-06). Main thread only.
 */
public final class VoteBox {
    private final int options;
    private final Map<UUID, Integer> votes = new HashMap<>();
    private Instant closesAt;
    /** The start this vote is for, so one start gets one vote. */
    private Instant forStart;
    private boolean open;

    public VoteBox(int options) {
        if (options < 1) {
            throw new IllegalArgumentException("a vote needs at least one option");
        }
        this.options = options;
    }

    /** Opens a fresh vote for the start at {@code forStart}, until {@code closesAt}. */
    public void open(Instant forStart, Instant closesAt) {
        votes.clear();
        this.forStart = forStart;
        this.closesAt = closesAt;
        this.open = true;
    }

    public boolean isOpen() {
        return open;
    }

    /** Whether a vote was already opened (and maybe closed) for this start. */
    public boolean heldFor(Instant start) {
        return start != null && start.equals(forStart);
    }

    public Instant closesAt() {
        return closesAt;
    }

    /** Casts or changes a vote; false when the vote is closed or the option does not exist. */
    public boolean cast(UUID player, int option) {
        if (!open || option < 0 || option >= options) {
            return false;
        }
        votes.put(player, option);
        return true;
    }

    /** Votes per option. */
    public int[] counts() {
        int[] counts = new int[options];
        votes.values().forEach(o -> counts[o]++);
        return counts;
    }

    /** The winner now: most votes, option 0 on a tie that includes it, else the lowest of the tied options. */
    public int leader() {
        int[] counts = counts();
        int best = 0;
        for (int i = 1; i < options; i++) {
            if (counts[i] > counts[best]) {
                best = i;
            }
        }
        return best;
    }

    /** Closes the vote; the winner (see {@link #leader}). */
    public int close() {
        open = false;
        return leader();
    }

    /** Forgets the vote entirely (the start it was for did not happen). */
    public void reset() {
        votes.clear();
        open = false;
        forStart = null;
        closesAt = null;
    }
}
