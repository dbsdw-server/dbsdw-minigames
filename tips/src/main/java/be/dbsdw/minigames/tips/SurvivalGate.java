package be.dbsdw.minigames.tips;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Reads DbsdwBridge's gate for the opening event through PlaceholderAPI, so neither plugin is needed. */
final class SurvivalGate {
    private static final String PLACEHOLDER = "%dbsdwbridge_gate%";

    private SurvivalGate() {}

    /** {@code closed}, {@code event} or {@code open}; the raw placeholder without the bridge, null without PlaceholderAPI. */
    static String value(Player player) {
        return Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI") ? Papi.resolve(player) : null;
    }

    /** Apart, so the PlaceholderAPI classes load only when it is there. */
    private static final class Papi {
        static String resolve(Player player) {
            return PlaceholderAPI.setPlaceholders(player, PLACEHOLDER);
        }
    }
}
