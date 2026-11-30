package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** DbsdwLang's own two message files must match. Other plugins add the same test for their files. */
class LangFilesParityTest {
    private static Map<String, String> load(String name) throws IOException {
        try (InputStream in = LangFilesParityTest.class.getResourceAsStream("/" + name)) {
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
}
