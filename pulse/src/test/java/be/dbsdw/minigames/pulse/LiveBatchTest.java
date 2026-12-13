package be.dbsdw.minigames.pulse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LiveBatchTest {
    private static final UUID ALEX = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static LiveBatch.Pos at(double x) {
        return new LiveBatch.Pos("Alex", "world", x, 64, 0, 90f, 20, "survival");
    }

    @Test
    void aQuietServerOnlySendsAHeartbeat() {
        LiveBatch b = new LiveBatch(10);
        assertNull(b.drain("survival", 1_000), "nothing happened and nothing was sent yet only 1 s ago");
        JsonObject beat = b.drain("survival", LiveBatch.HEARTBEAT_MS + 1);
        assertNotNull(beat);
        assertEquals(0, beat.getAsJsonArray("players").size());
        assertNull(b.drain("survival", LiveBatch.HEARTBEAT_MS + 2));
    }

    @Test
    void aMovingPlayerIsSentAtOnceAndAStandingOneIsNot() {
        LiveBatch b = new LiveBatch(10);
        assertTrue(b.position(ALEX, at(1)));
        JsonObject first = b.drain("survival", 100);
        assertEquals("Alex", first.getAsJsonArray("players").get(0).getAsJsonObject().get("n").getAsString());
        assertFalse(b.position(ALEX, at(1.1)), "a 0.1 block step is not worth a message");
        assertNull(b.drain("survival", 200));
        assertTrue(b.position(ALEX, at(5)));
        assertNotNull(b.drain("survival", 300));
        b.remove(ALEX);
        assertEquals(0, b.drain("survival", 400).getAsJsonArray("players").size());
    }

    @Test
    void aColumnChangedManyTimesIsSentOnceWithItsLatestState() {
        LiveBatch b = new LiveBatch(10);
        b.block("world", 10, 20, 70, "stone", 70, "stone", "place", "Alex");
        b.block("world", 10, 20, 71, "oak_planks", 71, "oak_planks", "place", "Alex");
        b.block("world", 11, 20, 70, "dirt", 70, "air", "break", "Alex");
        JsonObject out = b.drain("survival", 100);
        var blocks = out.getAsJsonArray("blocks");
        assertEquals(2, blocks.size());
        assertEquals("oak_planks", blocks.get(0).getAsJsonObject().get("b").getAsString());
        assertEquals("break", blocks.get(1).getAsJsonObject().get("a").getAsString());
        assertNull(b.drain("survival", 150), "a drained batch is empty");
    }

    @Test
    void aBurstOverTheCapIsCutOffAndCounted() {
        LiveBatch b = new LiveBatch(3);
        for (int i = 0; i < 10; i++) {
            b.block("world", i, 0, 64, "stone", 64, "stone", "explode", null);
        }
        assertEquals(3, b.drain("survival", 100).getAsJsonArray("blocks").size());
        assertEquals(7, b.takeDropped());
        assertEquals(0, b.takeDropped());
    }

    @Test
    void worldsAreSeparateColumns() {
        LiveBatch b = new LiveBatch(10);
        b.block("world", 0, 0, 64, "stone", 64, "stone", "place", null);
        b.block("world_nether", 0, 0, 64, "netherrack", 64, "netherrack", "place", null);
        assertEquals(2, b.drain("survival", 100).getAsJsonArray("blocks").size());
    }
}
