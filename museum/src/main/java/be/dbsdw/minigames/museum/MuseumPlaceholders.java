package be.dbsdw.minigames.museum;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

/** {@code %dbsdwmuseum_score%}, {@code %dbsdwmuseum_filled%} and {@code %dbsdwmuseum_total%}. */
final class MuseumPlaceholders extends PlaceholderExpansion {
    private final Plugin plugin;
    private final ExhibitBook book;
    private final RoomStore store;
    private final RoomIndex index;

    MuseumPlaceholders(Plugin plugin, ExhibitBook book, RoomStore store, RoomIndex index) {
        this.plugin = plugin;
        this.book = book;
        this.store = store;
        this.index = index;
    }

    @Override
    public String getIdentifier() {
        return "dbsdwmuseum";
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
        boolean has = player != null && index.roomOf(player.getUniqueId()) >= 0;
        return switch (params) {
            case "score" -> has ? Integer.toString(store.get(player.getUniqueId()).score(book)) : "0";
            case "filled" -> has ? Integer.toString(store.get(player.getUniqueId()).filled(book)) : "0";
            case "total" -> Integer.toString(book.all().size());
            default -> null;
        };
    }
}
