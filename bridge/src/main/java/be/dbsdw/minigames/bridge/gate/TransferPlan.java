package be.dbsdw.minigames.bridge.gate;

import be.dbsdw.minigames.travel.EventStatus;
import be.dbsdw.minigames.travel.TransferLine;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Who of the queued players on survival is moved to the minigames now. Once the gate is OPEN and the next round
 * will really start, they are moved from {@code nextStart} minus the line's lead time until {@code nextStart}
 * (never after it). A player who could not be moved (in combat, dead, not logged in) is simply offered again on the
 * next call, which is every 5 seconds. Each player is handed out once per start.
 *
 * <p>Thread-safe: the poller asks on an async thread while players' own threads report back.
 */
public final class TransferPlan {
    private Instant forStart;
    private final Set<UUID> handed = new HashSet<>();

    /**
     * The players to try now, in queue order.
     *
     * @param here queued players who are on survival, with their IP address
     */
    public synchronized List<UUID> due(EventStatus status, Instant now, Map<UUID, String> here) {
        Instant next = status.nextStart();
        if (!status.willStart() || next == null || here.isEmpty()) {
            return List.of();
        }
        if (!next.equals(forStart)) {
            forStart = next;
            handed.clear();
        }
        Map<String, Integer> perIp = new HashMap<>();
        here.values().forEach(ip -> perIp.merge(ip, 1, Integer::sum));
        Duration lead = TransferLine.lead(perIp);
        if (now.isBefore(next.minus(lead)) || !now.isBefore(next)) {
            return List.of();
        }
        List<UUID> due = new ArrayList<>();
        for (UUID id : status.queue()) {
            if (here.containsKey(id) && !handed.contains(id)) {
                due.add(id);
            }
        }
        return due;
    }

    /** The player was put in the line for the current start: do not offer them again. */
    public synchronized void handed(UUID player) {
        handed.add(player);
    }

    /** The player's transfer failed: offer them again while there is time. */
    public synchronized void again(UUID player) {
        handed.remove(player);
    }
}
