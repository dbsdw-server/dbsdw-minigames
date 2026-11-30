package be.dbsdw.minigames.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import be.dbsdw.minigames.lang.MessageParity;
import be.dbsdw.minigames.lang.TextBook;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The English and Dutch message files have the same keys and the same placeholders. */
class MessagesParityTest {
    private static Map<String, String> load(String name) throws IOException {
        try (InputStream in = MessagesParityTest.class.getResourceAsStream("/" + name)) {
            return TextBook.flatten(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    @Test
    void englishAndDutchMatch() throws IOException {
        Map<String, String> en = load("messages_en.yml");
        Map<String, String> nl = load("messages_nl.yml");
        assertFalse(en.isEmpty());
        assertEquals(List.of(), MessageParity.problems(en, nl, java.util.Set.of("room.created", "stats.usage", "stats.top-usage")));
    }
}
