package be.dbsdw.minigames.collections;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

/** {@code %dbsdwcollections_discovered%} and {@code %dbsdwcollections_total%}. */
final class CollectionPlaceholders extends PlaceholderExpansion {
    private final Plugin plugin;
    private final CollectionService service;
    private final CollectionStore store;

    CollectionPlaceholders(Plugin plugin, CollectionService service, CollectionStore store) {
        this.plugin = plugin;
        this.service = service;
        this.store = store;
    }

    @Override
    public String getIdentifier() {
        return "dbsdwcollections";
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
            case "discovered" -> player == null ? "0" : Integer.toString(store.get(player.getUniqueId()).discoveredCount());
            case "total" -> Integer.toString(service.book().all().size());
            default -> null;
        };
    }
}
