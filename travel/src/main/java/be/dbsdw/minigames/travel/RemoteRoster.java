package be.dbsdw.minigames.travel;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Which minigame players the survival TAB list shows. The entries have the players' real UUIDs, so one must
 * be gone before that player's own entry arrives, and must not be removed while they are online here (the
 * client would drop their own entry). Not thread-safe.
 */
public final class RemoteRoster {
    /** Entries to send; {@code removed} goes first (a changed player is in both). */
    public record Change(List<RemotePlayer> added, List<UUID> removed) {}

    private final Map<UUID, RemotePlayer> shown = new LinkedHashMap<>();
    private final Map<UUID, Instant> holds = new HashMap<>();

    /** Takes in the players now on the minigame server, given who is online here. */
    public Change update(List<RemotePlayer> remote, Set<UUID> local, Instant now) {
        holds.values().removeIf(until -> !now.isBefore(until));
        shown.keySet().removeAll(local);
        Map<UUID, RemotePlayer> wanted = new LinkedHashMap<>();
        for (RemotePlayer player : remote) {
            if (!local.contains(player.id()) && !holds.containsKey(player.id())) {
                wanted.put(player.id(), player);
            }
        }
        List<UUID> removed = new ArrayList<>();
        shown.forEach((id, player) -> {
            if (!player.equals(wanted.get(id))) {
                removed.add(id);
            }
        });
        removed.forEach(shown::remove);
        List<RemotePlayer> added = new ArrayList<>();
        wanted.forEach((id, player) -> {
            if (shown.putIfAbsent(id, player) == null) {
                added.add(player);
            }
        });
        return new Change(added, removed);
    }

    /**
     * Keeps {@code id} out of the list until then (replacing an earlier hold, so a quit ends the long one of
     * the login); true when their entry was shown and must be removed now.
     */
    public boolean hold(UUID id, Instant until) {
        holds.put(id, until);
        return shown.remove(id) != null;
    }

    public List<RemotePlayer> shown() {
        return List.copyOf(shown.values());
    }
}
