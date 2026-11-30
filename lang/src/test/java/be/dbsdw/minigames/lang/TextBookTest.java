package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TextBookTest {
    private static Map<String, String> flat(String yaml) {
        return TextBook.flatten(new StringReader(yaml));
    }

    @Test
    void flattenJoinsNestedKeysWithDots() {
        Map<String, String> m = flat("""
                version: 3
                team:
                  "0": "<red>Red</red>"
                  "1": Blue
                menu:
                  games:
                    title: Pick
                """);
        assertEquals("3", m.get("version"));
        assertEquals("<red>Red</red>", m.get("team.0"));
        assertEquals("Blue", m.get("team.1"));
        assertEquals("Pick", m.get("menu.games.title"));
        assertEquals(4, m.size());
    }

    @Test
    void emptyOrBrokenYamlGivesNoTexts() {
        assertTrue(flat("").isEmpty());
        assertTrue(flat("just a string").isEmpty());
        assertTrue(flat("a: [unclosed").isEmpty());
    }

    @Test
    void viewerLanguageThenEnglishThenDutchThenKey() {
        List<String> warnings = new ArrayList<>();
        TextBook book = new TextBook(Map.of(
                Lang.EN, Map.of("both", "Hello", "en-only", "English"),
                Lang.NL, Map.of("both", "Hallo", "nl-only", "Nederlands")), warnings::add);
        assertEquals("Hallo", book.raw(Lang.NL, "both"));
        assertEquals("Hello", book.raw(Lang.EN, "both"));
        assertEquals("English", book.raw(Lang.NL, "en-only"));
        assertEquals("Nederlands", book.raw(Lang.EN, "nl-only"));
        assertTrue(warnings.isEmpty());
        assertEquals("nowhere", book.raw(Lang.EN, "nowhere"));
        assertEquals("nowhere", book.raw(Lang.NL, "nowhere"));
        assertEquals(List.of("nowhere"), warnings, "one warning per missing key");
    }

    @Test
    void keysAreThoseOfTheLanguage() {
        TextBook book = new TextBook(Map.of(Lang.EN, Map.of("a", "1", "b", "2"), Lang.NL, Map.of("a", "x")), w -> { });
        assertEquals(Set.of("a", "b"), book.keys(Lang.EN));
        assertEquals(Set.of("a"), book.keys(Lang.NL));
    }
}
