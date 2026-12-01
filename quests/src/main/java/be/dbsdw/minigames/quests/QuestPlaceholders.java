package be.dbsdw.minigames.quests;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

/** {@code %dbsdwquests_claimed%} (quests finished and claimed) and {@code %dbsdwquests_total%}. */
final class QuestPlaceholders extends PlaceholderExpansion {
    private final Plugin plugin;
    private final QuestService service;
    private final PlayerStore store;

    QuestPlaceholders(Plugin plugin, QuestService service, PlayerStore store) {
        this.plugin = plugin;
        this.service = service;
        this.store = store;
    }

    @Override
    public String getIdentifier() {
        return "dbsdwquests";
    }

    @Override
    public String getAuthor() {
        return "DBSDW";
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        return switch (params) {
            case "claimed" -> player == null ? "0" : Integer.toString(store.get(player.getUniqueId()).claimedCount());
            case "total" -> Integer.toString(service.book().storyCount());
            default -> null;
        };
    }
}
