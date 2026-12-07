package be.dbsdw.minigames.pulse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SessionTest {
    private static final long T0 = 1_800_000_000_000L;
    private final UUID friend = UUID.randomUUID();

    private Session session() {
        return new Session("survival-abc", UUID.randomUUID(), "Steve", T0);
    }

    private static List<String> kinds(JsonObject json) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : json.getAsJsonArray("moments")) {
            out.add(e.getAsJsonObject().get("kind").getAsString());
        }
        return out;
    }

    @Test
    void quittingRightAfterLosingItemsIsARageQuit() {
        Session s = session();
        s.death(T0 + 60_000, "lava", 23);
        s.finish(T0 + 100_000, "quit", null);
        JsonObject j = s.toJson(true);
        assertEquals(List.of("death_loss", "rage_quit"), kinds(j));
        assertTrue(j.get("final").getAsBoolean());
        for (JsonElement m : j.getAsJsonArray("moments")) {
            assertTrue(m.getAsJsonObject().get("last10").getAsBoolean());
        }
    }

    @Test
    void aDeathWithoutLossOrALateQuitIsNoRageQuit() {
        Session s = session();
        s.death(T0, "fall", 0);
        s.finish(T0 + 10_000, "quit", null);
        assertEquals(List.of(), kinds(s.toJson(true)));
        Session t = session();
        t.death(T0, "lava", 5);
        t.finish(T0 + 600_000, "quit", null);
        assertEquals(List.of("death_loss"), kinds(t.toJson(true)));
    }

    @Test
    void lagBeforeLeavingAndKicks() {
        Session s = session();
        assertFalse(s.sample(T0 + 10_000, 2900, 19.9, false, false)); // right after the join: not judged
        assertTrue(s.sample(T0 + 40_000, 700, 19.9, false, false));
        assertFalse(s.sample(T0 + 50_000, 800, 19.9, false, false)); // one lag moment per 2 minutes
        s.finish(T0 + 70_000, "quit", null);
        assertEquals(List.of("lag_spike", "lag_quit"), kinds(s.toJson(true)));
        Session k = session();
        k.finish(T0, "kick", "anticheat");
        JsonObject j = k.toJson(true);
        assertEquals("kick", j.get("quit").getAsString());
        assertEquals(List.of("kicked"), kinds(j));
    }

    @Test
    void threeFailedCommandsMakeOneConfusedMoment() {
        Session s = session();
        s.failedCommand(T0, "spawn");
        s.failedCommand(T0 + 1000, "spawn");
        s.failedCommand(T0 + 2000, "rtp");
        s.failedCommand(T0 + 3000, "rtp");
        assertEquals(List.of("confused"), kinds(s.toJson(false)));
    }

    @Test
    void aloneForTenMinutesOncePerStretch() {
        Session s = session();
        for (int i = 0; i <= 70; i++) {
            s.sample(T0 + i * 10_000L, 40, 20, false, true);
        }
        assertEquals(List.of("alone"), kinds(s.toJson(false)));
        assertEquals(710, s.toJson(false).get("alone_s").getAsLong());
        s.brandIfMissing("fabric");
        s.brandIfMissing("vanilla");
        assertEquals("fabric", s.toJson(false).get("brand").getAsString());
    }

    @Test
    void totalsStatsSocialAndSnapshots() {
        Session s = session();
        s.count("cmd:quests", 2);
        s.count("cmd:quests", 1);
        s.count("zero", 0);
        s.statsStart(Map.of("walk_cm", 100L, "deaths", 2L));
        s.statsEnd(Map.of("walk_cm", 350L, "deaths", 2L));
        s.near(friend, "Alex", 10);
        s.near(friend, "Alex", 10);
        s.messaged(friend, "Alex");
        s.snapshotStart(Map.of("quests_claimed", "3"));
        s.snapshotEnd(Map.of("quests_claimed", "5", "rank", "skilled"));
        s.sample(T0 + 40_000, 50, 20, false, false);
        s.sample(T0 + 50_000, 70, 15, true, false);
        JsonObject j = s.toJson(false);
        JsonObject c = j.getAsJsonObject("counters");
        assertEquals(3, c.get("cmd:quests").getAsLong());
        assertFalse(c.has("zero"));
        assertEquals(250, c.get("stat:walk_cm").getAsLong());
        assertFalse(c.has("stat:deaths"));
        JsonObject f = j.getAsJsonObject("social").getAsJsonObject(friend.toString());
        assertEquals(20, f.get("near_s").getAsLong());
        assertEquals(1, f.get("msgs").getAsLong());
        assertEquals("3", j.getAsJsonObject("snapshots").getAsJsonObject("quests_claimed").get("start").getAsString());
        assertEquals("skilled", j.getAsJsonObject("snapshots").getAsJsonObject("rank").get("end").getAsString());
        assertEquals(60, j.get("ping_avg").getAsLong());
        assertEquals(15.0, j.get("tps_min").getAsDouble());
        assertEquals(10, j.get("afk_s").getAsLong());
        assertFalse(j.get("final").getAsBoolean());
    }

    @Test
    void numbersFromPlaceholders() {
        assertEquals("1234.50", Hooks.number("1234.50"));
        assertEquals("1234.50", Hooks.number("1,234.50"));
        assertEquals("1234.50", Hooks.number("1.234,50"));
        assertEquals("1234", Hooks.number("€ 1 234"));
        assertEquals("1234", Hooks.number("1.234"));
        assertEquals("12.5", Hooks.number("12,5"));
        assertEquals("skilled", Hooks.number("skilled"));
    }
}
