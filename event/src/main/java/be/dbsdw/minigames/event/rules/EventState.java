package be.dbsdw.minigames.event.rules;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What the event remembers: its phase, when the next match is due, the round, whether survival was opened, and the
 * queue in order. Saved after every change, so a crash or restart changes nothing.
 *
 * <p>Thread-safe: the queue changes on HTTP threads too ("leave" from survival), the machine ticks on the main
 * thread; every method takes the same lock. The machine's own steps are not atomic as a whole.
 */
public final class EventState {
    private Phase phase = Phase.BEFORE;
    private Instant nextStart;
    private int round;
    private boolean opened;
    /** The round that was running when the server restarted is played again: its number does not grow. */
    private boolean replay;
    private final Map<UUID, String> queue = new LinkedHashMap<>();
    /** Reminder minutes already sent (or already past) for the current {@code nextStart}. */
    private final Set<Integer> reminded = new HashSet<>();

    public synchronized Phase phase() {
        return phase;
    }

    /** When the next match is due, or null when none is planned. */
    public synchronized Instant nextStart() {
        return nextStart;
    }

    /** The number of the round now playing or last played (0 before the first). */
    public synchronized int round() {
        return round;
    }

    /** Whether survival was opened (the first match is over). */
    public synchronized boolean opened() {
        return opened;
    }

    synchronized boolean replay() {
        return replay;
    }

    /** The queue, in order: who stands where. */
    public synchronized List<UUID> queue() {
        return List.copyOf(queue.keySet());
    }

    /** The name a player had when they joined, or their id when unknown. */
    public synchronized String name(UUID id) {
        return queue.getOrDefault(id, id.toString());
    }

    public synchronized boolean queued(UUID id) {
        return queue.containsKey(id);
    }

    /** Puts the player at the end of the queue. False before the signup, after the end, or when already in it. */
    public synchronized boolean join(UUID id, String name) {
        if (phase == Phase.BEFORE || phase == Phase.ENDED || queue.containsKey(id)) {
            return false;
        }
        queue.put(id, name);
        return true;
    }

    /** Takes the player out; the others keep their order. False when they were not in it. */
    public synchronized boolean leave(UUID id) {
        return queue.remove(id) != null;
    }

    synchronized void setPhase(Phase phase) {
        this.phase = phase;
    }

    synchronized void setRound(int round) {
        this.round = round;
    }

    synchronized void setOpened(boolean opened) {
        this.opened = opened;
    }

    synchronized void setReplay(boolean replay) {
        this.replay = replay;
    }

    /**
     * Plans the next match for {@code next} (null: none). Reminders whose moment had already passed at {@code now}
     * are not sent later: a moment equal to {@code now} still counts.
     */
    synchronized void setNextStart(Instant next, Instant now) {
        nextStart = next;
        reminded.clear();
        if (next != null) {
            for (int minutes : EventMachine.REMINDERS) {
                if (next.minus(java.time.Duration.ofMinutes(minutes)).isBefore(now)) {
                    reminded.add(minutes);
                }
            }
        }
    }

    synchronized boolean wasReminded(int minutes) {
        return reminded.contains(minutes);
    }

    synchronized void markReminded(int minutes) {
        reminded.add(minutes);
    }

    /** Everyone out of the queue; returns who was in it. */
    synchronized List<UUID> clearQueue() {
        List<UUID> was = List.copyOf(queue.keySet());
        queue.clear();
        return was;
    }

    /** The state as plain data for YAML: strings, numbers, booleans, lists and maps. */
    public synchronized Map<String, Object> save() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("phase", phase.name());
        if (nextStart != null) {
            data.put("next-start", nextStart.toString());
        }
        data.put("round", round);
        data.put("opened", opened);
        data.put("replay", replay);
        List<Map<String, Object>> people = new ArrayList<>();
        queue.forEach((id, name) -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", id.toString());
            entry.put("name", name);
            people.add(entry);
        });
        data.put("queue", people);
        return data;
    }

    /**
     * The state saved by {@link #save}. Queue entries that do not parse are skipped.
     *
     * @throws IllegalArgumentException when the phase or the next start is missing or unreadable
     */
    public static EventState load(Map<String, Object> data) {
        EventState state = new EventState();
        Object phase = data.get("phase");
        if (!(phase instanceof String name)) {
            throw new IllegalArgumentException("no phase");
        }
        state.phase = Phase.valueOf(name);
        Object next = data.get("next-start");
        if (next != null) {
            try {
                state.nextStart = Instant.parse(String.valueOf(next));
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("bad next-start: " + next, e);
            }
        }
        state.round = data.get("round") instanceof Number n ? n.intValue() : 0;
        state.opened = Boolean.TRUE.equals(data.get("opened"));
        state.replay = Boolean.TRUE.equals(data.get("replay"));
        if (data.get("queue") instanceof List<?> people) {
            for (Object person : people) {
                if (!(person instanceof Map<?, ?> entry)) {
                    continue;
                }
                try {
                    UUID id = UUID.fromString(String.valueOf(entry.get("id")));
                    state.queue.put(id, entry.get("name") == null ? id.toString() : String.valueOf(entry.get("name")));
                } catch (IllegalArgumentException e) {
                    // skip the entry
                }
            }
        }
        return state;
    }
}
