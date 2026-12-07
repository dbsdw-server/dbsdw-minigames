package be.dbsdw.minigames.watch;

import be.dbsdw.minigames.core.api.ReviewHolds;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** MinigameCore's {@link ReviewHolds}; only touched when MinigameCore is enabled, so its classes are optional. */
final class CoreHolds {
    private CoreHolds() {
    }

    static boolean present() {
        return Bukkit.getPluginManager().isPluginEnabled("MinigameCore")
                && Bukkit.getServicesManager().load(ReviewHolds.class) != null;
    }

    static void hold(Player player) {
        ReviewHolds holds = Bukkit.getServicesManager().load(ReviewHolds.class);
        if (holds != null) {
            holds.hold(player);
        }
    }

    static void release(Player player) {
        ReviewHolds holds = Bukkit.getServicesManager().load(ReviewHolds.class);
        if (holds != null) {
            holds.release(player);
        }
    }
}
