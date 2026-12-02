package be.dbsdw.minigames.travel;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The order in which players are sent to the other server, paced so that the connection throttle
 * (one connection per IP per few seconds) never refuses anyone: a gap per IP and a smaller gap between any two
 * transfers. A player whose IP is still cooling down does not hold up the players behind on other IPs.
 *
 * <p>Thread-safe: on Folia {@link #remove} is called from a player's own region thread on quit while
 * {@link #next} runs on the async scheduler; every method takes the same lock.
 */
public final class TransferLine {
    /** Seconds one player of an IP needs in the line; the server's throttle is 4 s, so one more. */
    private static final long SECONDS_PER_PLAYER = 5;
    private static final Duration MINIMUM_LEAD = Duration.ofSeconds(120);
    private static final Duration SLACK = Duration.ofSeconds(20);

    private final Duration perIp;
    private final Duration any;
    private final Map<UUID, String> waiting = new LinkedHashMap<>();
    private final Map<String, Instant> lastByIp = new HashMap<>();
    private Instant lastAny;

    /**
     * @param perIp least time between two transfers of the same IP
     * @param any   least time between two transfers of anyone
     */
    public TransferLine(Duration perIp, Duration any) {
        this.perIp = perIp;
        this.any = any;
    }

    /** Puts a player at the end of the line; false when the player is already in it (the place is kept). */
    public synchronized boolean add(UUID player, String ip) {
        return waiting.putIfAbsent(player, ip) == null;
    }

    /** Takes a player out, e.g. on quit; nothing happens when the player is not in the line. */
    public synchronized void remove(UUID player) {
        waiting.remove(player);
    }

    /** The place of the player, counted from 1, or 0 when not in the line. */
    public synchronized int position(UUID player) {
        int place = 1;
        for (UUID id : waiting.keySet()) {
            if (id.equals(player)) {
                return place;
            }
            place++;
        }
        return 0;
    }

    /** Players in the line. */
    public synchronized int size() {
        return waiting.size();
    }

    /** Takes out the first player whose IP is free at {@code now}, or nothing when no one may go yet. */
    public synchronized Optional<UUID> next(Instant now) {
        if (lastAny != null && now.isBefore(lastAny.plus(any))) {
            return Optional.empty();
        }
        lastByIp.values().removeIf(last -> !now.isBefore(last.plus(perIp)));
        for (Iterator<Map.Entry<UUID, String>> it = waiting.entrySet().iterator(); it.hasNext();) {
            Map.Entry<UUID, String> entry = it.next();
            if (!lastByIp.containsKey(entry.getValue())) {
                it.remove();
                lastByIp.put(entry.getValue(), now);
                lastAny = now;
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    /**
     * How long before a start the line must begin so everyone is across in time: at least two minutes, or
     * 5 s for each player of the busiest IP plus 20 s when that is more.
     */
    public static Duration lead(Map<String, Integer> playersPerIp) {
        int busiest = playersPerIp.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        Duration needed = Duration.ofSeconds(SECONDS_PER_PLAYER * busiest).plus(SLACK);
        return needed.compareTo(MINIMUM_LEAD) > 0 ? needed : MINIMUM_LEAD;
    }
}
