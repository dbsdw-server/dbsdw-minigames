package be.dbsdw.minigames.pulse;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OutboxTest {
    @Test
    void keepsTheNewestAndHandsOutTheOldestFirst(@TempDir Path dir) throws IOException {
        Outbox box = new Outbox(dir.resolve("outbox.jsonl"), 3);
        for (int i = 1; i <= 5; i++) {
            box.add("{\"n\":" + i + "}");
        }
        assertEquals(3, box.size());
        assertEquals(List.of("{\"n\":3}", "{\"n\":4}"), box.take(2));
        assertEquals(List.of("{\"n\":5}"), box.take(10));
        assertEquals(List.of(), box.take(10));
    }
}
