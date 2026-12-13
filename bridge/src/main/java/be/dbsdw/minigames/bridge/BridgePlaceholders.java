package be.dbsdw.minigames.bridge;

import be.dbsdw.minigames.lang.LangMessages;
import java.util.function.Supplier;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

/**
 * PlaceholderAPI placeholders. {@code %dbsdwbridge_leave%} is "is naar de minigames" while the player
 * leaves for the minigames and "left the game" otherwise, for chat plugins that send their own leave
 * line, e.g. EssentialsC: {@code leave: ... <player> %dbsdwbridge_leave%}.
 * {@code %dbsdwbridge_gate%} is the opening event's gate: {@code closed}, {@code event} or {@code open}
 * ({@code open} too when there is no event). DbsdwTips keeps its Welcome back until it is {@code open}.
 */
final class BridgePlaceholders extends PlaceholderExpansion {
    private final Plugin plugin;
    private final MinigamesLeave leave;
    private final LangMessages messages;
    private final Supplier<String> gate;

    BridgePlaceholders(Plugin plugin, MinigamesLeave leave, LangMessages messages, Supplier<String> gate) {
        this.plugin = plugin;
        this.leave = leave;
        this.messages = messages;
        this.gate = gate;
    }

    @Override
    public String getIdentifier() {
        return "dbsdwbridge";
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
        if ("gate".equals(params)) {
            return gate.get();
        }
        if (!"leave".equals(params)) {
            return null;
        }
        boolean minigames = player != null && leave.isLeaving(player.getUniqueId());
        return messages.raw(be.dbsdw.minigames.lang.Lang.EN, minigames ? "leave-text-minigames" : "leave-text-normal");
    }
}
