package be.dbsdw.minigames.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** An unquoted colon in plugin.yml once made Paper skip the plugin without loading it. */
class PluginYmlTest {
    @Test
    void parsesAndNamesTheMainClass() throws Exception {
        // Other plugins' jars on the test classpath have a plugin.yml too.
        String ours = null;
        for (URL url : Collections.list(getClass().getClassLoader().getResources("plugin.yml"))) {
            try (var in = url.openStream()) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                if (text.startsWith("name: DbsdwEvent")) {
                    ours = text;
                }
            }
        }
        Map<?, ?> yml = assertInstanceOf(Map.class, new Yaml().load(ours));
        assertEquals("be.dbsdw.minigames.event.EventPlugin", yml.get("main"));
        assertEquals(List.of("MinigameCore", "DbsdwLang", "Paintball"), yml.get("depend"));
        assertInstanceOf(String.class, yml.get("description"));
    }
}
