package be.dbsdw.minigames.event;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * One boss bar for the players waiting in the lobby, with a title the server translates for each viewer (the title
 * is a translatable component). The caller says who sees it on every update; anyone else loses it.
 */
final class EventBar {
    private final BossBar bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
    private final Set<UUID> shown = new HashSet<>();

    /** Shows the bar to exactly these players. */
    void update(Component title, double progress, Collection<? extends Player> viewers) {
        bar.name(title);
        bar.progress((float) Math.max(0, Math.min(1, progress)));
        Set<UUID> now = new HashSet<>();
        for (Player player : viewers) {
            now.add(player.getUniqueId());
        }
        shown.removeIf(id -> {
            if (now.contains(id)) {
                return false;
            }
            Player gone = Bukkit.getPlayer(id);
            if (gone != null) {
                gone.hideBossBar(bar);
            }
            return true;
        });
        for (Player player : viewers) {
            if (shown.add(player.getUniqueId())) {
                player.showBossBar(bar);
            }
        }
    }

    /** Hides the bar from a player (on quit, or when they are no longer waiting). */
    void remove(Player player) {
        if (shown.remove(player.getUniqueId())) {
            player.hideBossBar(bar);
        }
    }

    /** Hides the bar from everyone it was shown to who is still online. */
    void hideAll(Collection<? extends Player> online) {
        for (Player player : online) {
            player.hideBossBar(bar);
        }
        shown.clear();
    }
}
