package be.dbsdw.minigames.bridge.gate;

import be.dbsdw.minigames.travel.EventStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Which broadcasts survival makes from a change in the minigame server's status, each once: the queue opened, a
 * reminder before a start, and "the event is over" for the players who were queued. A planner that has not seen
 * an earlier status says nothing about changes (a restart of survival does not repeat old news).
 *
 * <p>Thread-safe.
 */
public final class NoticePlanner {
    /** Minutes before a start at which queued players are reminded; the same as the event plugin's. */
    static final List<Integer> REMINDERS = List.of(10, 5, 2);

    /** What to tell. */
    public sealed interface Notice {
        /** The queue opened (everyone). */
        record QueueOpened() implements Notice {}

        /** A start is {@code minutes} away (queued players). */
        record Reminder(int minutes, Instant start) implements Notice {}

        /** The event ended; {@code wasQueued} are the players who were in the queue before. */
        record EventOver(List<UUID> wasQueued) implements Notice {}
    }

    private EventStatus last;
    private Instant remindedFor;
    private final Set<Integer> reminded = new HashSet<>();

    /** Looks at a new status (empty: none could be read, nothing changes). */
    public synchronized List<Notice> update(Optional<EventStatus> status, Instant now) {
        List<Notice> notices = new ArrayList<>();
        if (status.isEmpty()) {
            return notices;
        }
        EventStatus current = status.get();
        if (last != null) {
            if (last.phase().equals("BEFORE") && !current.phase().equals("BEFORE")
                    && !current.phase().equals("ENDED")) {
                notices.add(new Notice.QueueOpened());
            }
            if (!last.phase().equals("ENDED") && current.phase().equals("ENDED") && !last.queue().isEmpty()) {
                notices.add(new Notice.EventOver(last.queue()));
            }
        }
        last = current;
        remind(current, now, notices);
        return notices;
    }

    /** The last status seen, if any. */
    public synchronized Optional<EventStatus> last() {
        return Optional.ofNullable(last);
    }

    private void remind(EventStatus status, Instant now, List<Notice> notices) {
        Instant next = status.nextStart();
        boolean open = status.phase().equals("SIGNUP") || status.phase().equals("WAITING")
                || status.phase().equals("BREAK");
        if (next == null || !open || !(status.phase().equals("SIGNUP") || status.willStart())
                || !now.isBefore(next)) {
            return;
        }
        if (!next.equals(remindedFor)) {
            remindedFor = next;
            reminded.clear();
        }
        Integer due = null;
        for (int minutes : REMINDERS) {
            if (!reminded.contains(minutes) && !now.isBefore(next.minus(Duration.ofMinutes(minutes)))) {
                reminded.add(minutes);
                due = minutes;
            }
        }
        if (due != null) {
            notices.add(new Notice.Reminder(due, next));
        }
    }
}
