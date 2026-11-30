package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.StringReader;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class MotdChoiceTest {
    private static String plain(Lang lang, String yaml) {
        return PlainTextComponentSerializer.plainText().serialize(
                MotdChoice.motd(lang, YamlConfiguration.loadConfiguration(new StringReader(yaml))));
    }

    @Test
    void picksTheLanguageAndKeepsTheSecondLine() {
        String yaml = "motd:\n  en: \"<red>Hello\\nLog in\"\n  nl: \"<red>Hallo\\nLog in\"\n";
        assertEquals("Hello\nLog in", plain(Lang.EN, yaml));
        assertEquals("Hallo\nLog in", plain(Lang.NL, yaml));
    }

    @Test
    void missingDutchFallsBackToEnglishAndMissingEverythingIsEmpty() {
        assertEquals("Hello", plain(Lang.NL, "motd:\n  en: Hello\n"));
        assertEquals("", plain(Lang.EN, "other: 1\n"));
    }
}
