package be.dbsdw.minigames.pulse.api;

import org.bukkit.entity.Player;

/**
 * Lets other DBSDW plugins add to a player's Pulse session, so the staff analysis sees their features:
 * {@code Bukkit.getServicesManager().load(PulseMoments.class)} (null when DbsdwPulse is not installed; declare it
 * as a softdepend and keep the call in a class that is only loaded when the service exists).
 *
 * <p>Keys and kinds are short lowercase words ({@code [a-z0-9_:. -]}); never put chat text, passwords or other
 * private text in a detail. Safe to call from any thread.
 */
public interface PulseMoments {
    /** A counter in the player's current session, e.g. {@code count(p, "tips:welcome_done", 1)}. */
    void count(Player player, String key, long amount);

    /** A notable moment with a short detail, e.g. {@code moment(p, "tutorial_done", "welcome")}. */
    void moment(Player player, String kind, String detail);
}
