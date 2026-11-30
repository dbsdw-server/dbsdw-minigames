package be.dbsdw.minigames.lang;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

/**
 * {@code %dbsdwlang_lang%} is {@code en} or {@code nl}. {@code %dbsdwlang_msg_<key>%} is the text {@code texts.<key>}
 * from DbsdwLang's {@code messages_en.yml} / {@code messages_nl.yml} in the viewer's language, as legacy colour
 * codes, for TAB, holograms, chat formats and anything else that takes PlaceholderAPI text.
 */
final class PapiExpansion extends PlaceholderExpansion {
    private final Plugin plugin;
    private final LanguageService languages;
    private final LangMessages messages;

    PapiExpansion(Plugin plugin, LanguageService languages, LangMessages messages) {
        this.plugin = plugin;
        this.languages = languages;
        this.messages = messages;
    }

    @Override
    public String getIdentifier() {
        return "dbsdwlang";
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
        Lang lang = player == null ? Lang.EN : languages.of(player.getUniqueId());
        if (params.equals("lang")) {
            return lang.code();
        }
        if (params.startsWith("msg_")) {
            String text = messages.raw(lang, "texts." + params.substring("msg_".length()));
            return LegacyComponentSerializer.legacySection().serialize(MiniMessage.miniMessage().deserialize(text));
        }
        return null;
    }
}
