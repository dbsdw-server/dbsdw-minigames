package be.dbsdw.minigames.bridge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PaidIdsTest {
    @TempDir
    Path dir;

    @Test
    void survivesRestart() throws Exception {
        Path file = dir.resolve("paid.txt");
        new PaidIds(file).addAll(List.of(3L, 4L));
        PaidIds again = new PaidIds(file);
        assertTrue(again.contains(3));
        assertTrue(again.contains(4));
        assertFalse(again.contains(5));
    }

    @Test
    void forgetRemovesFromFile() throws Exception {
        Path file = dir.resolve("paid.txt");
        PaidIds ids = new PaidIds(file);
        ids.addAll(List.of(3L, 4L));
        ids.forget(List.of(3L));
        assertFalse(ids.contains(3));
        PaidIds again = new PaidIds(file);
        assertFalse(again.contains(3));
        assertTrue(again.contains(4));
    }

    @Test
    void missingFileIsEmpty() throws Exception {
        assertFalse(new PaidIds(dir.resolve("none.txt")).contains(1));
    }
}
