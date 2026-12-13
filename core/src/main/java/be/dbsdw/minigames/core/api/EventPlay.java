package be.dbsdw.minigames.core.api;

import java.util.List;
import java.util.UUID;
import org.bukkit.entity.Player;

/**
 * What a game offers the opening event outside its matches: the practice range and a free-for-all warm-up that
 * players walk in and out of. Paintball registers it; the event plugin gets it with
 * {@code getServer().getServicesManager().load(EventPlay.class)}. Main thread only.
 */
public interface EventPlay {
    /** A player's warm-up result. */
    record Score(UUID player, String name, int kills) {
    }

    /**
     * Opens the warm-up on this arena (it is held, so no match gets it meanwhile). True when it is open, also when
     * it was open already; false when the arena is unknown, in use or its world is not loaded.
     */
    boolean openWarmup(String arena);

    /**
     * Closes the warm-up: everyone in it goes back to the lobby and the arena is released. The players' kills,
     * most first (players with 0 kills are left out); empty when it was not open.
     */
    List<Score> closeWarmup();

    boolean warmupOpen();

    /** Brings the player into the warm-up; false when it is closed or the player is in a match. */
    boolean joinWarmup(Player player);

    /** Takes the player out of the warm-up, back to the lobby; false when they were not in it. */
    boolean leaveWarmup(Player player);

    boolean inWarmup(UUID player);

    /** Takes the player to the practice range; false when there is none or the player is in a match. */
    boolean toRange(Player player);
}
