package be.dbsdw.minigames.bridge.gate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Each player's successful transfers to the minigames, in memory only (a restart forgives everyone). */
public final class TransferHistory {
    private final Map<UUID, List<Instant>> done = new ConcurrentHashMap<>();

    public void record(UUID player, Instant now) {
        done.compute(player, (id, list) -> {
            List<Instant> kept = new ArrayList<>(list == null ? List.of() : list);
            kept.removeIf(at -> java.time.Duration.between(at, now).compareTo(GateRules.LOOP_WINDOW) >= 0);
            kept.add(now);
            return kept;
        });
    }

    /** Whether {@link GateRules#mayTransfer} allows another transfer now. */
    public boolean allowed(UUID player, Instant now) {
        List<Instant> list = done.get(player);
        return list == null || GateRules.mayTransfer(List.copyOf(list), now);
    }
}
