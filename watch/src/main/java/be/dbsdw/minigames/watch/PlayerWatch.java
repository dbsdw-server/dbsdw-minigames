package be.dbsdw.minigames.watch;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

/**
 * The watch state of one player: their level, the flags since the last checkpoint and a short flag history.
 * Flags arrive on Vulcan's thread, answers on the HTTP thread and timers on the async scheduler, so every
 * method is synchronized.
 */
public final class PlayerWatch {
    /** Flags kept for one checkpoint; a flood beyond this only counts. */
    static final int MAX_PENDING = 200;
    /** The flag history window for the 1/5/30 minute rates. */
    static final long HISTORY_MILLIS = Cadence.minutes(30);
    /** After an escalation, new high answers within this time are added to that case instead of a new one. */
    static final long ESCALATION_COOLDOWN = Cadence.minutes(30);
    /** Flags kept for the hard threshold's window; beyond this the oldest go (their weight stays counted). */
    static final int MAX_RECENT = 400;
    /** A level staff set by hand is a floor for this long: the model's answers cannot lower it. */
    static final long FORCE_HOLD = Cadence.minutes(10);
    /** Checks a normal client almost never trips; one such flag counts as this many toward a checkpoint. */
    static final int HIGH_SIGNAL_WEIGHT = 4;
    private static final java.util.List<String> HIGH_SIGNAL = java.util.List.of(
            "airplace", "killaura", "reach", "scaffold", "autoclicker", "timer", "fastplace", "aim");

    private final UUID id;
    private final String name;
    /** When this watch began; part of every case id, so a later watch of the same player never reuses one. */
    private final long epoch;
    private final Deque<Flag> recent = new ArrayDeque<>();
    private final Deque<long[]> recentWeights = new ArrayDeque<>();
    private String lastCase;
    private WatchLevel level = WatchLevel.NORMAL;
    private final List<Flag> pending = new ArrayList<>();
    private int droppedFlags;
    private int weight;
    private final Deque<Long> history = new ArrayDeque<>();
    private long lastCheckpoint;
    private long lastFlag;
    private boolean inFlight;
    private boolean previousHigh;
    private long escalatedAt = Long.MIN_VALUE / 2;
    private int sequence;
    private Answer lastAnswer;
    private WatchLevel forced = WatchLevel.REST;
    private long forcedUntil = Long.MIN_VALUE / 2;

    public PlayerWatch(UUID id, String name, long now) {
        this.id = id;
        this.name = name;
        this.lastCheckpoint = now;
        this.lastFlag = now;
        this.epoch = now;
    }

    /** The flags of one checkpoint, taken out of the watch. */
    public record Batch(int sequence, WatchLevel level, List<Flag> flags, int droppedFlags,
                        int lastMinute, int last5Minutes, int last30Minutes, long epoch) {
        public Batch(int sequence, WatchLevel level, List<Flag> flags, int droppedFlags,
                     int lastMinute, int last5Minutes, int last30Minutes) {
            this(sequence, level, flags, droppedFlags, lastMinute, last5Minutes, last30Minutes, 0);
        }
    }

    /** What changed after an answer. */
    public record Outcome(WatchLevel before, WatchLevel after, boolean escalate) {
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public synchronized WatchLevel level() {
        return level;
    }

    public synchronized Answer lastAnswer() {
        return lastAnswer;
    }

    public synchronized int pendingCount() {
        return pending.size() + droppedFlags;
    }

    /** Adds a flag; returns whether a checkpoint is now due. */
    public synchronized boolean add(Flag flag, long now, Cadence cadence) {
        if (pending.size() >= MAX_PENDING) {
            pending.removeFirst();
            droppedFlags++;
        }
        pending.add(flag);
        int w = weight(flag.check());
        weight += w;
        recent.addLast(flag);
        recentWeights.addLast(new long[] {now, w, flag.check().hashCode()});
        if (recent.size() > MAX_RECENT) {
            recent.removeFirst();
        }
        history.addLast(now);
        lastFlag = now;
        trim(now);
        return due(now, cadence);
    }

    /** Whether a checkpoint should be sent now. */
    public synchronized boolean due(long now, Cadence cadence) {
        if (inFlight || pending.isEmpty()) {
            return false;
        }
        Cadence.Step step = cadence.step(level);
        return weight + droppedFlags >= step.flags() || now - lastCheckpoint >= step.millis();
    }

    /** Takes the pending flags out for a checkpoint. Call only when {@link #due} said so. */
    public synchronized Batch begin(long now) {
        trim(now);
        inFlight = true;
        lastCheckpoint = now;
        sequence++;
        Batch batch = new Batch(sequence, level, List.copyOf(pending), droppedFlags,
                countSince(now - Cadence.minutes(1)), countSince(now - Cadence.minutes(5)), history.size(), epoch);
        pending.clear();
        droppedFlags = 0;
        weight = 0;
        return batch;
    }

    /** Applies the decider's answer to a checkpoint. */
    public synchronized Outcome finish(Answer answer, Escalation rule, long now) {
        inFlight = false;
        lastAnswer = answer;
        WatchLevel before = level;
        WatchLevel next = answer.nextLevel(level);
        if (answer.verdict() == Answer.Verdict.UNSURE && next.ordinal() <= level.ordinal()) {
            // "unsure" never reaches staff; it makes the watch closer instead.
            next = level.up();
        }
        double rc = answer.realCheat();
        // No cooldown: a high answer always goes on. Within ESCALATION_COOLDOWN of the last case it is added to
        // that case as new evidence (see openCase), so staff never miss flags and never get a flood of posts.
        boolean escalate = rule.escalate(rc, previousHigh);
        previousHigh = rule.high(rc) && !escalate;
        if (escalate) {
            next = WatchLevel.CLOSE;
        }
        if (now < forcedUntil && next.ordinal() < forced.ordinal()) {
            next = forced;
        }
        level = next;
        return new Outcome(before, next, escalate);
    }

    /** The weighted flag score within the trip window, and whether it crossed the hard threshold. */
    public synchronized boolean tripped(long now, Trip trip) {
        if (!trip.enabled()) {
            return false;
        }
        while (!recentWeights.isEmpty() && recentWeights.peekFirst()[0] < now - trip.windowMillis()) {
            recentWeights.removeFirst();
        }
        long score = 0;
        java.util.Set<Long> checks = new java.util.HashSet<>();
        for (long[] r : recentWeights) {
            score += r[1];
            checks.add(r[2]);
        }
        return score >= trip.score() && checks.size() >= trip.minChecks();
    }

    /** The weighted score in the window, for logs and the case. */
    public synchronized long tripScore(long now, Trip trip) {
        long score = 0;
        for (long[] r : recentWeights) {
            if (r[0] >= now - trip.windowMillis()) {
                score += r[1];
            }
        }
        return score;
    }

    /**
     * Takes the flags of the trip window (and anything pending) out for a threshold case. A model checkpoint
     * that is in flight stays in flight; its answer only adds evidence later.
     */
    public synchronized Batch tripBatch(long now, Trip trip) {
        trim(now);
        sequence++;
        List<Flag> flags = new ArrayList<>(recent);
        if (flags.isEmpty()) {
            flags.addAll(pending);
        }
        Batch batch = new Batch(sequence, WatchLevel.CLOSE, List.copyOf(flags), Math.max(0, history.size() - flags.size()),
                countSince(now - Cadence.minutes(1)), countSince(now - Cadence.minutes(5)), history.size(), epoch);
        pending.clear();
        droppedFlags = 0;
        weight = 0;
        recent.clear();
        recentWeights.clear();
        level = WatchLevel.CLOSE;
        return batch;
    }

    /** A case was opened for this player. */
    public synchronized void opened(String caseId, long now) {
        lastCase = caseId;
        escalatedAt = now;
    }

    /** The case that new evidence belongs to: the last one, if it is recent; otherwise null (a new case). */
    public synchronized String openCase(long now) {
        return lastCase != null && now - escalatedAt < ESCALATION_COOLDOWN ? lastCase : null;
    }

    /** The checkpoint could not be answered (it is queued elsewhere); the level stays. */
    public synchronized void failed() {
        inFlight = false;
    }

    /** Staff set the level by hand; for {@link #FORCE_HOLD} the model's answers cannot go below it. */
    public synchronized void force(WatchLevel level, long now) {
        this.level = level;
        this.forced = level;
        this.forcedUntil = now + FORCE_HOLD;
        lastFlag = now;
    }

    /**
     * Drops one level after a quiet spell. Returns true when the player is at rest, quiet and idle, so the
     * watch can be forgotten.
     */
    public synchronized boolean decay(long now, Cadence cadence) {
        trim(now);
        if (now - lastFlag < cadence.decayMillis()) {
            return false;
        }
        if (level == WatchLevel.REST) {
            return pending.isEmpty() && !inFlight;
        }
        level = level.down();
        lastFlag = now;
        return false;
    }

    /** How much a flag of this check counts toward the next checkpoint. */
    static int weight(String check) {
        String c = check.toLowerCase(java.util.Locale.ROOT).replace(" ", "");
        for (String h : HIGH_SIGNAL) {
            if (c.startsWith(h)) {
                return HIGH_SIGNAL_WEIGHT;
            }
        }
        return 1;
    }

    private void trim(long now) {
        while (!history.isEmpty() && history.peekFirst() < now - HISTORY_MILLIS) {
            history.removeFirst();
        }
    }

    private int countSince(long since) {
        int n = 0;
        for (long t : history) {
            if (t >= since) {
                n++;
            }
        }
        return n;
    }
}
