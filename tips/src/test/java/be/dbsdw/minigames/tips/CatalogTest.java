package be.dbsdw.minigames.tips;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.lang.MessageParity;
import be.dbsdw.minigames.lang.TextBook;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Every tip and explanation page has its texts, in English and Dutch alike. */
class CatalogTest {
    private static Map<String, String> load(String name) throws IOException {
        try (InputStream in = CatalogTest.class.getResourceAsStream("/" + name)) {
            return TextBook.flatten(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    @Test
    void englishAndDutchMatch() throws IOException {
        Map<String, String> en = load("messages_en.yml");
        Map<String, String> nl = load("messages_nl.yml");
        assertFalse(en.isEmpty());
        assertEquals(List.of(), MessageParity.problems(en, nl));
    }

    @Test
    void everyTipAndPageHasItsTexts() throws IOException {
        Map<String, String> en = load("messages_en.yml");
        List<String> missing = new ArrayList<>();
        for (Tip tip : Tips.ALL) {
            for (String part : new String[] {"name", "short", "hover", "text"}) {
                String key = "tip." + tip.id() + "." + part;
                if (!en.containsKey(key)) {
                    missing.add(key);
                }
            }
        }
        for (Intros.Intro intro : Intros.ALL) {
            for (int page = 0; page < intro.pages(); page++) {
                String key = "intro." + intro.id() + "." + page;
                if (!en.containsKey(key + ".title") || !en.containsKey(key + ".text")) {
                    missing.add(key);
                }
            }
        }
        assertEquals(List.of(), missing);
        assertTrue(Tips.ALL.size() >= 21);
    }
}
