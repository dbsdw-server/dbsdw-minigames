package be.dbsdw.minigames.watch;

import static be.dbsdw.minigames.watch.TestFlags.flag;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CheckpointsTest {
    @Test
    void summaryCountsChecksExcusesAndMaxima() {
        List<Flag> flags = new ArrayList<>();
        flags.add(flag(1, "Jump A", Set.of("knockback", "ice"), 0.9, 1.5));
        flags.add(flag(2, "Jump A", Set.of("ice"), 0.6, 0.65));
        flags.add(flag(3, "Speed B", Set.of(), 1.3, 0.65));
        PlayerWatch.Batch batch = new PlayerWatch.Batch(4, WatchLevel.ALERT, flags, 2, 3, 5, 9);
        UUID id = UUID.fromString("12345678-0000-0000-0000-000000000000");
        JsonObject c = Checkpoints.build("survival", id, "Steve", batch, 99);

        assertEquals("survival-12345678-4", c.get("id").getAsString());
        assertEquals("alert", c.get("level").getAsString());
        JsonObject s = c.getAsJsonObject("summary");
        assertEquals(5, s.get("flags").getAsInt(), "dropped flags count too");
        assertEquals(2, s.getAsJsonObject("checks").getAsJsonObject("Jump A").get("count").getAsInt());
        assertEquals(2, s.getAsJsonObject("excuses").get("ice").getAsInt());
        assertEquals(1, s.getAsJsonObject("excuses").get("knockback").getAsInt());
        assertEquals(2.0, s.get("speed_ratio_max").getAsDouble(), 1e-3);
        assertEquals(10, s.get("lag_gap_max").getAsInt());
        assertEquals("fabric", s.get("brand").getAsString());
        assertEquals(3, s.get("airborne_flags").getAsInt());
        assertEquals(9, s.getAsJsonObject("rates").get("last_30_minutes").getAsInt());
        assertEquals(3, c.getAsJsonArray("flags").size());
    }

    @Test
    void unknownContextLeavesNumbersOut() {
        PlayerWatch.Batch batch = new PlayerWatch.Batch(1, WatchLevel.NORMAL, List.of(flag(1, "Jump A")), 0, 1, 1, 1);
        JsonObject s = Checkpoints.summary(batch);
        assertFalse(s.has("ping_avg"));
        assertFalse(s.has("reach_max"));
        JsonObject f = Checkpoints.flag(flag(1, "Jump A"));
        assertFalse(f.has("speed"));
    }

    @Test
    void listsOnlyTheLastFlags() {
        List<Flag> flags = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            flags.add(flag(i, "Jump A"));
        }
        PlayerWatch.Batch batch = new PlayerWatch.Batch(1, WatchLevel.REST, flags, 0, 1, 1, 50);
        JsonObject c = Checkpoints.build("s", UUID.randomUUID(), "x", batch, 0);
        assertEquals(Checkpoints.LISTED_FLAGS, c.getAsJsonArray("flags").size());
        assertEquals(49, c.getAsJsonArray("flags").get(Checkpoints.LISTED_FLAGS - 1).getAsJsonObject()
                .get("t").getAsLong());
    }
}
