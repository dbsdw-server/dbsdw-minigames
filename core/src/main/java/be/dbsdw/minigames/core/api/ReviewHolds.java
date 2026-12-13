package be.dbsdw.minigames.core.api;

import java.util.UUID;
import org.bukkit.entity.Player;

/**
 * Players held for a cheat review (DbsdwWatch's threshold trip). A held player is out of every match, queue and
 * room, and cannot join one until released. Where the player stands meanwhile (the review box) is up to the
 * caller. Get it with {@code Bukkit.getServicesManager().load(ReviewHolds.class)}; main thread only.
 */
public interface ReviewHolds {
    /** Takes the player out of their match, queue and room (no lobby teleport) and keeps them out. */
    void hold(Player player);

    /** Lets the player play again and puts them in the lobby. */
    void release(Player player);

    boolean held(UUID player);
}
