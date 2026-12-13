package be.dbsdw.minigames.museum;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** Every exhibit has a gray icon in the survival pack (tools/survivalpack/gray_items.py), and the icon fits the exhibit. */
class GrayIconsTest {
    private static ExhibitBook book() throws IOException, InvalidConfigurationException {
        try (InputStream in = GrayIconsTest.class.getResourceAsStream("/exhibits.yml")) {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            return ExhibitBook.load(yaml);
        }
    }

    @Test
    void everyExhibitHasAGrayIconThatFits() throws Exception {
        Path items = Path.of("..", "survivalpack", "assets", "dbsdw", "items", "gray");
        List<String> missing = new ArrayList<>();
        for (Exhibit e : book().all()) {
            String icon = Accepts.icon(e.accepts());
            assertTrue(Accepts.matches(e.accepts(), icon), e.id() + ": icon " + icon + " does not fit " + e.accepts());
            if (!Files.exists(items.resolve(icon.toLowerCase(Locale.ROOT) + ".json"))) {
                missing.add(e.id() + " -> " + icon);
            }
        }
        assertEquals(List.of(), missing, "run tools/survivalpack/gray_items.py");
    }

    @Test
    void anyTierExhibitsShowAnIronOne() {
        assertEquals("IRON_SWORD", Accepts.icon("suffix:_SWORD"));
        assertEquals("IRON_HELMET", Accepts.icon("slot:head"));
        assertEquals("IRON_SWORD", Accepts.icon("tool"));
        assertEquals("SHIELD", Accepts.icon("item:SHIELD,TOTEM_OF_UNDYING"));
    }
}
