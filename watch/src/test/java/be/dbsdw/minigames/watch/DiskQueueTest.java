package be.dbsdw.minigames.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DiskQueueTest {
    @TempDir
    Path dir;

    @Test
    void keepsTheNewestUpToTheCap() throws IOException {
        DiskQueue q = new DiskQueue(dir.resolve("q.jsonl"), 3);
        for (int i = 1; i <= 5; i++) {
            q.add("{\"n\":" + i + "}");
        }
        assertEquals(3, q.size());
        assertEquals(List.of("{\"n\":3}", "{\"n\":4}", "{\"n\":5}"), q.drain());
        assertEquals(0, q.size());
        assertEquals(List.of(), q.drain());
    }

    @Test
    void refusesMultiLineEntries() {
        DiskQueue q = new DiskQueue(dir.resolve("q.jsonl"), 3);
        assertThrows(IllegalArgumentException.class, () -> q.add("a\nb"));
    }
}
