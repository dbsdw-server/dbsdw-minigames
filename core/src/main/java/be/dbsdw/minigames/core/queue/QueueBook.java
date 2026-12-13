package be.dbsdw.minigames.core.queue;

import be.dbsdw.minigames.core.api.ModeSpec;
import be.dbsdw.minigames.core.api.PublicQueueRules;
import be.dbsdw.minigames.core.arena.ArenaDefinition;
import be.dbsdw.minigames.core.arena.ArenaPool;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * Every public queue and its countdown. A queue has its own key and plays one mode; a mode can have
 * several queues, one per team size (see {@link QueueSizes}). A player is in at most one queue. Call
 * {@link #tick()} once per server tick; it reserves arenas, runs countdowns and says when a match
 * should start.
 */
public final class QueueBook {
    public enum Toggle { JOINED, LEFT, MOVED }

    private static final int TICKS_PER_SECOND = 20;
    private static final Set<Integer> ANNOUNCE = Set.of(30, 20, 10, 5, 4, 3, 2, 1);

    private final ArenaPool pool;
    private final QueueTimings timings;
    private final RandomGenerator rnd;
    private final Map<String, ModeQueue> queues = new LinkedHashMap<>();
    /** Ticks since the book was made; join times are on this clock. */
    private long now;

    public QueueBook(ArenaPool pool, QueueTimings timings, RandomGenerator rnd) {
        this.pool = pool;
        this.timings = timings;
        this.rnd = rnd;
    }

    /** A queue under the mode's own key. */
    public void addMode(ModeSpec mode) {
        addQueue(mode.key(), mode);
    }

    /** A queue under its own key that starts matches of {@code mode} (its team sizes included). */
    public void addQueue(String key, ModeSpec mode) {
        queues.putIfAbsent(key, new ModeQueue(key, mode, null));
    }

    /**
     * A queue with a wait clock (see {@link PublicQueueRules}): it starts at once when full
     * ({@code mode.maximum()}), and otherwise only once the player who has waited longest has waited
     * {@code rules.maxWaitSeconds()}. {@code mode} is the mode as the queue plays it ({@code rules.apply}).
     */
    public void addQueue(String key, ModeSpec mode, PublicQueueRules rules) {
        queues.putIfAbsent(key, new ModeQueue(key, mode, rules));
    }

    /** How long the longest waiter of a queue with a wait clock has waited; empty otherwise or when nobody waits. */
    public OptionalInt waitedSeconds(String key) {
        ModeQueue queue = queues.get(key);
        if (queue == null || queue.rules == null || queue.players.isEmpty()) {
            return OptionalInt.empty();
        }
        return OptionalInt.of((int) (queue.waitedTicks() / TICKS_PER_SECOND));
    }

    /** The maximum wait of a queue with a wait clock; empty for other queues. */
    public OptionalInt maxWaitSeconds(String key) {
        ModeQueue queue = queues.get(key);
        return queue == null || queue.rules == null ? OptionalInt.empty() : OptionalInt.of(queue.rules.maxWaitSeconds());
    }

    /** The mode a queue plays. */
    public Optional<ModeSpec> mode(String key) {
        ModeQueue queue = queues.get(key);
        return queue == null ? Optional.empty() : Optional.of(queue.mode);
    }

    /** Every queue key, in the order the queues were added. */
    public List<String> keys() {
        return List.copyOf(queues.keySet());
    }

    /** The keys of the queues that play the mode with this key, in the order they were added. */
    public List<String> keysOf(String modeKey) {
        return queues.values().stream().filter(q -> q.mode.key().equals(modeKey)).map(q -> q.key).toList();
    }

    /** Drops a queue; returns who was queued in it and releases its reserved arena. */
    public List<UUID> removeQueue(String key) {
        ModeQueue queue = queues.remove(key);
        if (queue == null) {
            return List.of();
        }
        queue.stopCountdown();
        return List.copyOf(queue.players.keySet());
    }

    public Toggle toggle(UUID player, String modeKey) {
        ModeQueue target = queues.get(modeKey);
        if (target == null) {
            throw new IllegalArgumentException("unknown mode " + modeKey);
        }
        if (target.players.remove(player) != null) {
            return Toggle.LEFT;
        }
        boolean moved = remove(player);
        target.players.put(player, now);
        return moved ? Toggle.MOVED : Toggle.JOINED;
    }

    /** Takes the player out of whatever queue they are in. */
    public boolean remove(UUID player) {
        for (ModeQueue queue : queues.values()) {
            if (queue.players.remove(player) != null) {
                return true;
            }
        }
        return false;
    }

    public Optional<String> queueOf(UUID player) {
        return queues.values().stream()
                .filter(q -> q.players.containsKey(player))
                .map(q -> q.key)
                .findFirst();
    }

    /** The players queued for the mode, in join order. */
    public List<UUID> queued(String key) {
        ModeQueue queue = queues.get(key);
        return queue == null ? List.of() : List.copyOf(queue.players.keySet());
    }

    /** The queued players who would start if the countdown ended now (the first {@code maximum}). */
    public List<UUID> starting(String key) {
        ModeQueue queue = queues.get(key);
        return queue == null ? List.of() : queue.starting();
    }

    /**
     * Puts players back at the front of a queue, in order (a start that fell through). In a queue with
     * a wait clock they count as having waited the full time, so they do not wait again.
     */
    public void requeueFront(String key, List<UUID> players) {
        ModeQueue queue = queues.get(key);
        if (queue == null) {
            throw new IllegalArgumentException("unknown mode " + key);
        }
        players.forEach(this::remove);
        Map<UUID, Long> rest = new LinkedHashMap<>(queue.players);
        queue.players.clear();
        long joined = queue.rules == null ? now : now - (long) queue.rules.maxWaitSeconds() * TICKS_PER_SECOND;
        players.forEach(id -> queue.players.put(id, joined));
        queue.players.putAll(rest);
    }

    /**
     * The other queues of the same mode as {@code key} (other team sizes) with players waiting, in
     * the order they were added.
     */
    public List<String> waitingSiblings(String key) {
        ModeQueue queue = queues.get(key);
        if (queue == null) {
            return List.of();
        }
        return queues.values().stream()
                .filter(q -> q != queue && q.mode.key().equals(queue.mode.key()) && !q.players.isEmpty())
                .map(q -> q.key)
                .toList();
    }

    public int size(String key) {
        ModeQueue queue = queues.get(key);
        return queue == null ? 0 : queue.players.size();
    }

    public OptionalInt secondsLeft(String key) {
        ModeQueue queue = queues.get(key);
        if (queue == null || queue.arena == null) {
            return OptionalInt.empty();
        }
        return OptionalInt.of((queue.ticksLeft + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND);
    }

    public List<QueueEvent> tick() {
        now++;
        List<QueueEvent> events = new ArrayList<>();
        for (ModeQueue queue : queues.values()) {
            queue.tick(events);
        }
        return events;
    }

    private final class ModeQueue {
        final String key;
        final ModeSpec mode;
        /** Null: no wait clock (the countdown starts as soon as the minimum is queued). */
        final PublicQueueRules rules;
        /** Queued players in join order, with their join time (book ticks). */
        final LinkedHashMap<UUID, Long> players = new LinkedHashMap<>();
        ArenaDefinition arena;
        int ticksLeft;
        boolean waitingAnnounced;
        boolean noticeSent;
        boolean needOneMoreSent;

        ModeQueue(String key, ModeSpec mode, PublicQueueRules rules) {
            this.key = key;
            this.mode = mode;
            this.rules = rules;
        }

        long waitedTicks() {
            long first = players.values().stream().mapToLong(Long::longValue).min().orElse(now);
            return now - first;
        }

        /** Wait clock: the notice and the lone-player line; true when the clock allows a start below full. */
        boolean clock(List<QueueEvent> events) {
            if (players.isEmpty()) {
                noticeSent = false;
                needOneMoreSent = false;
                return false;
            }
            long waited = waitedTicks();
            long notice = (long) rules.noticeSeconds() * TICKS_PER_SECOND;
            long max = (long) rules.maxWaitSeconds() * TICKS_PER_SECOND;
            if (waited < notice) {
                noticeSent = false;
            }
            if (waited < max) {
                needOneMoreSent = false;
            }
            if (arena == null && players.size() < mode.maximum()) {
                if (!noticeSent && waited >= notice && waited < max) {
                    noticeSent = true;
                    events.add(new QueueEvent.WaitNotice(key, List.copyOf(players.keySet()),
                            (int) ((max - waited) / TICKS_PER_SECOND)));
                }
                if (!needOneMoreSent && waited >= max && players.size() < mode.startMinimum()) {
                    needOneMoreSent = true;
                    events.add(new QueueEvent.NeedOneMore(key, players.keySet().iterator().next()));
                }
            }
            return waited >= max;
        }

        void tick(List<QueueEvent> events) {
            int size = players.size();
            boolean waitedOut = rules != null && clock(events);
            if (arena == null) {
                if (size < mode.startMinimum()) {
                    waitingAnnounced = false;
                    return;
                }
                if (rules != null && size < mode.maximum() && !waitedOut) {
                    return;
                }
                Optional<ArenaDefinition> reserved = pool.reserve(mode, rnd);
                if (reserved.isEmpty()) {
                    if (!waitingAnnounced) {
                        waitingAnnounced = true;
                        events.add(new QueueEvent.WaitingForArena(key, List.copyOf(players.keySet())));
                    }
                    return;
                }
                waitingAnnounced = false;
                arena = reserved.get();
                int seconds = size >= mode.maximum() ? timings.fullCountdownSeconds() : timings.countdownSeconds();
                ticksLeft = seconds * TICKS_PER_SECOND;
                events.add(new QueueEvent.CountdownStarted(key, arena.name(), seconds));
                return;
            }
            if (size < mode.startMinimum()) {
                stopCountdown();
                events.add(new QueueEvent.CountdownCancelled(key, List.copyOf(players.keySet())));
                return;
            }
            int fullTicks = timings.fullCountdownSeconds() * TICKS_PER_SECOND;
            if (size >= mode.maximum() && ticksLeft > fullTicks) {
                ticksLeft = fullTicks;
                events.add(new QueueEvent.CountdownTick(key, timings.fullCountdownSeconds(), starting()));
                return;
            }
            ticksLeft--;
            if (ticksLeft == 0) {
                List<UUID> starting = starting();
                starting.forEach(players::remove);
                events.add(new QueueEvent.Start(key, mode, arena, starting));
                arena = null;
                return;
            }
            if (ticksLeft % TICKS_PER_SECOND == 0 && ANNOUNCE.contains(ticksLeft / TICKS_PER_SECOND)) {
                events.add(new QueueEvent.CountdownTick(key, ticksLeft / TICKS_PER_SECOND, starting()));
            }
        }

        List<UUID> starting() {
            return players.keySet().stream().limit(mode.maximum()).toList();
        }

        void stopCountdown() {
            if (arena != null) {
                pool.release(arena.name());
                arena = null;
            }
        }
    }
}
