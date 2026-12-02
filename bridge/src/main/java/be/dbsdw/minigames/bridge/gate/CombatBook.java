package be.dbsdw.minigames.bridge.gate;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** When each player last took damage from a player or a mob; such a player is not moved in the middle of a fight. */
public final class CombatBook {
    /** Damage this recent counts as combat. */
    public static final Duration WINDOW = Duration.ofSeconds(10);

    private final Map<UUID, Instant> lastHit = new ConcurrentHashMap<>();

    public void hit(UUID player, Instant now) {
        lastHit.put(player, now);
    }

    public boolean inCombat(UUID player, Instant now) {
        Instant at = lastHit.get(player);
        return at != null && Duration.between(at, now).compareTo(WINDOW) < 0;
    }

    public void forget(UUID player) {
        lastHit.remove(player);
    }
}
