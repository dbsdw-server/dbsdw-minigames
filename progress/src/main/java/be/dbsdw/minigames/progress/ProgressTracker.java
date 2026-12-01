package be.dbsdw.minigames.progress;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import be.dbsdw.minigames.survivalcore.UiSound;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerStatisticIncrementEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Drives the checks: a debounced one after any statistic goes up, one after join, and a regular one per online player
 * on that player's scheduler (Folia). Also announces a new rank once (remembered on the player).
 */
final class ProgressTracker implements Listener {
    private final Plugin plugin;
    private final ProgressService service;
    private final LangMessages messages;
    private final long periodTicks;
    private final NamespacedKey rankKey;

    ProgressTracker(Plugin plugin, ProgressService service, LangMessages messages, long periodTicks) {
        this.plugin = plugin;
        this.service = service;
        this.messages = messages;
        this.periodTicks = Math.max(200, periodTicks);
        this.rankKey = new NamespacedKey(plugin, "rank");
        service.onCheck(this::checkRank);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onStatistic(PlayerStatisticIncrementEvent event) {
        service.requestCheck(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        service.requestCheck(event.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        player.getScheduler().runAtFixedRate(plugin, task -> service.check(player), null, 60, periodTicks);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        service.forget(event.getPlayer().getUniqueId());
    }

    private void checkRank(Player player) {
        Rank rank = service.rank(player);
        String stored = player.getPersistentDataContainer().get(rankKey, PersistentDataType.STRING);
        Rank before = Rank.parse(stored).orElse(null);
        if (before == rank) {
            return;
        }
        player.getPersistentDataContainer().set(rankKey, PersistentDataType.STRING, rank.key());
        if (before != null && rank.ordinal() > before.ordinal()) {
            TagResolver name = Placeholder.parsed("rank", "<" + rank.color() + ">" + messages.raw(player, "rank." + rank.key()));
            player.showTitle(Title.title(messages.get(player, "rank-up.title", name), messages.get(player, "rank-up.subtitle", name)));
            player.sendMessage(messages.get(player, "rank-up.chat", name));
            SurvivalUi.get().play(player, UiSound.UNLOCK);
            be.dbsdw.minigames.survivalcore.Guide.milestone(player, be.dbsdw.minigames.survivalcore.Guide.RANK_UP);
        }
    }
}
