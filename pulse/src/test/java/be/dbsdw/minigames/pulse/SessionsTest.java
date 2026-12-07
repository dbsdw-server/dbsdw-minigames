package be.dbsdw.minigames.pulse;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionsTest {
    @Test
    void botsAreNeverRecorded(@TempDir Path dir) {
        Sessions s = new Sessions("survival", null, new Outbox(dir.resolve("o.jsonl"), 10), Logger.getLogger("t"),
                List.of("PaintBot*", "Swarm*", "Exact"));
        assertTrue(s.ignored("PaintBot2"));
        assertTrue(s.ignored("swarm07"));
        assertTrue(s.ignored("exact"));
        assertFalse(s.ignored("Exactly"));
        assertFalse(s.ignored("MineBird3"));
    }
}
