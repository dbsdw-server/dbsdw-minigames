package be.dbsdw.minigames.lang;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.configuration.file.FileConfiguration;

/** The server-list text in a language, from {@code motd.en} and {@code motd.nl} of the config (MiniMessage, {@code \n} for a second line). */
public final class MotdChoice {
    private MotdChoice() {
    }

    public static Component motd(Lang lang, FileConfiguration config) {
        String text = config.getString("motd." + lang.code(), config.getString("motd.en", ""));
        return MiniMessage.miniMessage().deserialize(text);
    }
}
