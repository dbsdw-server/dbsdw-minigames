package be.dbsdw.minigames.event.rules;

import be.dbsdw.minigames.event.rules.EventAction.BreakStarted;
import be.dbsdw.minigames.event.rules.EventAction.Ended;
import be.dbsdw.minigames.event.rules.EventAction.Extended;
import be.dbsdw.minigames.event.rules.EventAction.Lowered;
import be.dbsdw.minigames.event.rules.EventAction.OpenSurvival;
import be.dbsdw.minigames.event.rules.EventAction.QueueOpened;
import be.dbsdw.minigames.event.rules.EventAction.Reminder;
import be.dbsdw.minigames.event.rules.EventAction.Start;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * The event's clock: from the time, the phase and who counts it decides what happens, as a list of
 * {@link EventAction}s for the plugin to carry out. No Bukkit, no clock of its own: the time is always passed in,
 * and calling {@link #tick} again with the same time does nothing new.
 *
 * <p>For the main thread only (the queue in {@link EventState} may change from others).
 */
public final class EventMachine {
    /** Minutes before a start at which everyone is reminded, once each. */
    static final List<Integer> REMINDERS = List.of(10, 5, 2);
    /** A round that was running at a restart is played again after this. */
    private static final Duration REPLAY_DELAY = Duration.ofMinutes(3);
    /** Fewest players for a match of any kind. */
    private static final int MIN_PLAYERS = 2;

    private final EventTimes times;
    private final EventState state;
    private final RandomGenerator rnd;
    /** How many matches the round has, once the plugin said so; null while they are being started. */
    private Integer expected;
    /** Matches of the round that are over, also those that ended while the others were still starting. */
    private int over;
    private List<UUID> endedQueue = List.of();
    /** Whether {@link Lowered} was given; after a restart it is told again, which does no harm. */
    private boolean loweredTold;

    public EventMachine(EventTimes times, EventState state, RandomGenerator rnd) {
        this.times = times;
        this.state = state;
        this.rnd = rnd;
    }

    public EventMachine(EventTimes times, EventState state) {
        this(times, state, RandomGenerator.getDefault());
    }

    /**
     * How many players a big match needs at this moment: the lowered number while WAITING for the first match, from
     * its time on; else the full number.
     */
    public int needed(Instant at) {
        boolean first = state.phase() == Phase.WAITING && !state.opened();
        return first && times.lowered(at) ? times.lowerNeeded() : times.needed();
    }

    /**
     * One look at the clock. {@code counting} are the queued players who count now, in queue order. Call it about
     * once a second, and again right after any change to who counts.
     */
    public List<EventAction> tick(Instant now, List<UUID> counting) {
        List<EventAction> actions = new ArrayList<>();
        if (state.phase() == Phase.BEFORE) {
            if (now.isBefore(times.signup())) {
                return actions;
            }
            state.setPhase(Phase.SIGNUP);
            state.setNextStart(times.start(), now);
            actions.add(new QueueOpened());
        }
        if (state.phase() == Phase.SIGNUP) {
            // The first start is times.start, unless staff moved it (see delay).
            Instant first = state.nextStart() != null ? state.nextStart() : times.start();
            if (now.isBefore(first)) {
                remind(now, actions);
                return actions;
            }
            if (counting.size() >= times.needed()) {
                actions.add(start(counting, true, now));
                return actions;
            }
            state.setPhase(Phase.WAITING);
            state.setNextStart(null, now);
            if (now.isBefore(times.deadline())) {
                actions.add(new Extended(times.deadline()));
            }
        }
        if (state.phase() == Phase.WAITING) {
            waiting(now, counting, actions);
        } else if (state.phase() == Phase.BREAK) {
            pause(now, counting, actions);
        }
        return actions;
    }

    /** WAITING: a countdown once enough count; at the deadline small matches for whoever is there. */
    private void waiting(Instant now, List<UUID> counting, List<EventAction> actions) {
        Instant next = state.nextStart();
        if (next != null) {
            if (now.isBefore(next)) {
                remind(now, actions);
                return;
            }
            if (counting.size() >= needed(now)) {
                actions.add(start(counting, true, now));
                return;
            }
            state.setNextStart(null, now);
        }
        if (!loweredTold && needed(now) < times.needed() && now.isBefore(times.deadline())) {
            loweredTold = true;
            actions.add(new Lowered(needed(now), times.deadline()));
        }
        if (counting.size() >= needed(now)) {
            // Also at or after the deadline: a running warning may pass it, and so may a new one.
            state.setNextStart(now.plus(times.warning()), now);
            remind(now, actions);
        } else if (!now.isBefore(times.deadline())) {
            if (counting.size() >= MIN_PLAYERS) {
                actions.add(start(counting, false, now));
            } else {
                end(actions);
            }
        }
    }

    /** BREAK: the next round with enough players, else the event ends. */
    private void pause(Instant now, List<UUID> counting, List<EventAction> actions) {
        Instant next = state.nextStart();
        if (next != null && now.isBefore(next)) {
            remind(now, actions);
            return;
        }
        if (counting.size() >= times.needed()) {
            actions.add(start(counting, true, now));
        } else {
            end(actions);
        }
    }

    /** The reminder whose moment has come, if any; earlier ones that were missed are dropped. */
    private void remind(Instant now, List<EventAction> actions) {
        Instant next = state.nextStart();
        if (next == null) {
            return;
        }
        Integer due = null;
        for (int minutes : REMINDERS) {
            if (!state.wasReminded(minutes) && !now.isBefore(next.minus(Duration.ofMinutes(minutes)))) {
                state.markReminded(minutes);
                due = minutes;
            }
        }
        if (due != null) {
            actions.add(new Reminder(due));
        }
    }

    /**
     * A match of the round is over. The first one in the whole event opens survival; the last one of the round
     * starts the break. Matches that end while the others are still starting count as well.
     */
    public List<EventAction> matchOver(Instant now) {
        List<EventAction> actions = new ArrayList<>();
        if (state.phase() != Phase.PLAYING) {
            return actions;
        }
        over++;
        open(actions);
        if (expected != null && over >= expected) {
            roundOver(now, actions);
        }
        return actions;
    }

    /**
     * The plugin placed the groups of the last {@link EventAction.Start}: {@code matches} really started (a failed
     * start counts as over). Call it after the starts, even with 0: that is a round that is over at once.
     */
    public List<EventAction> started(Instant now, int matches) {
        List<EventAction> actions = new ArrayList<>();
        if (state.phase() != Phase.PLAYING) {
            return actions;
        }
        expected = Math.max(0, matches);
        if (over >= expected) {
            open(actions);
            roundOver(now, actions);
        }
        return actions;
    }

    /**
     * After a load: a round that was running died with the server, so it is played again after a countdown, with
     * the same number (the same map). A countdown that passed while the server was down starts again.
     */
    public List<EventAction> restored(Instant now) {
        expected = null;
        over = 0;
        if (state.phase() == Phase.PLAYING) {
            // Before survival opened the deadline rules still hold; afterwards it is an ordinary round.
            state.setPhase(state.opened() ? Phase.BREAK : Phase.WAITING);
            state.setReplay(true);
            state.setNextStart(now.plus(REPLAY_DELAY), now);
        } else if (state.nextStart() != null) {
            boolean passed = !state.nextStart().isAfter(now);
            state.setNextStart(passed && (state.phase() == Phase.WAITING || state.phase() == Phase.BREAK)
                    ? now.plus(REPLAY_DELAY) : state.nextStart(), now);
        }
        return new ArrayList<>();
    }

    /**
     * Staff start: a match with whoever counts (at least 2) now, in any phase but PLAYING; big with
     * {@link #needed} or more.
     */
    public List<EventAction> forceStart(Instant now, List<UUID> counting) {
        List<EventAction> actions = new ArrayList<>();
        if (state.phase() == Phase.PLAYING || counting.size() < MIN_PLAYERS) {
            return actions;
        }
        actions.add(start(counting, counting.size() >= needed(now), now));
        return actions;
    }

    /**
     * Staff move the planned start by {@code by} (a negative amount brings it forward, never before now). False when
     * no start is planned (playing, ended, or waiting for players without a countdown).
     */
    public boolean delay(Instant now, Duration by) {
        Phase phase = state.phase();
        Instant next = state.nextStart();
        if (next == null || (phase != Phase.SIGNUP && phase != Phase.WAITING && phase != Phase.BREAK)) {
            return false;
        }
        Instant moved = next.plus(by);
        state.setNextStart(moved.isBefore(now) ? now : moved, now);
        return true;
    }

    /** Staff stop: survival opens when it has not, the queue is emptied. Nothing when it already ended. */
    public List<EventAction> stop() {
        List<EventAction> actions = new ArrayList<>();
        if (state.phase() != Phase.ENDED) {
            end(actions);
        }
        return actions;
    }

    /** Survival opens now whatever the event is doing (its latest opening time has come); nothing when it is open. */
    public List<EventAction> openSurvival() {
        List<EventAction> actions = new ArrayList<>();
        open(actions);
        return actions;
    }

    /** Who was in the queue when the event last ended, for the plugin to tell them. */
    public List<UUID> endedQueue() {
        return endedQueue;
    }

    private void open(List<EventAction> actions) {
        if (!state.opened()) {
            state.setOpened(true);
            actions.add(new OpenSurvival());
        }
    }

    private void roundOver(Instant now, List<EventAction> actions) {
        Instant next = now.plus(times.breakTime());
        state.setPhase(Phase.BREAK);
        state.setNextStart(next, now);
        expected = null;
        over = 0;
        actions.add(new BreakStarted(next));
    }

    /** Opens survival if needed, then ends the event and empties the queue. */
    private void end(List<EventAction> actions) {
        open(actions);
        state.setPhase(Phase.ENDED);
        state.setNextStart(null, Instant.EPOCH);
        endedQueue = state.clearQueue();
        expected = null;
        over = 0;
        actions.add(new Ended());
    }

    /**
     * Starts the round: who plays where is decided by {@link MatchPlan}. A big round takes the first players in
     * queue order, small matches a random draw of whoever counts.
     */
    private Start start(List<UUID> counting, boolean big, Instant now) {
        // A big match below the full number (the lowered one) is planned as if its size were the full number.
        int needed = big ? Math.min(counting.size(), times.needed()) : times.needed();
        List<Integer> sizes = MatchPlan.sizes(counting.size(), needed, times.maxPerTeam());
        List<UUID> pool = new ArrayList<>(counting);
        if (!big) {
            Collections.shuffle(pool, rnd);
        }
        List<List<UUID>> groups = new ArrayList<>();
        int from = 0;
        for (int size : sizes) {
            groups.add(new ArrayList<>(pool.subList(from, from + size)));
            from += size;
        }
        state.setPhase(Phase.PLAYING);
        state.setNextStart(null, now);
        if (state.replay()) {
            state.setReplay(false);
        } else {
            state.setRound(state.round() + 1);
        }
        expected = null;
        over = 0;
        return new Start(groups, big);
    }
}
