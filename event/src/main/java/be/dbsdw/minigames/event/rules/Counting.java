package be.dbsdw.minigames.event.rules;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** Who counts towards the players an event match needs. */
public final class Counting {
    private Counting() {}

    /**
     * The queued players who count, in queue order: those who can be placed here at once ({@code hereAndFree}:
     * online on this server and in no match or room), or who are on survival according to its last report
     * ({@code onSurvival}; they are moved before the start).
     */
    public static List<UUID> list(List<UUID> queue, Predicate<UUID> hereAndFree, Set<UUID> onSurvival) {
        return queue.stream().filter(id -> hereAndFree.test(id) || onSurvival.contains(id)).toList();
    }
}
