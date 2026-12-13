package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import be.dbsdw.minigames.claims.RaidRules.Placed;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlacementTrackerTest {
    /** The same numbers are asserted in tools/watch/decider/test_coreprotect.py (pack must match there). */
    @Test
    void packMatchesDecider() {
        assertEquals(-274877882432L, PlacementTracker.pack(-1, -64, 5));
        assertEquals(8246332962271461695L, PlacementTracker.pack(29999984, 319, -29999984));
        assertEquals(34084858593350L, PlacementTracker.pack(123, 70, -456));
        assertArrayEquals(new int[] {-1, -64, 5}, PlacementTracker.unpack(-274877882432L));
        assertArrayEquals(new int[] {29999984, 319, -29999984}, PlacementTracker.unpack(8246332962271461695L));
    }

    @Test
    void codecRoundTrip() {
        Map<Long, Placed> m = new LinkedHashMap<>();
        m.put(PlacementTracker.pack(1, 2, 3), new Placed(UUID.randomUUID(), 42));
        m.put(PlacementTracker.pack(-5, -60, 9), new Placed(UUID.randomUUID(), 43));
        assertEquals(m, PlacementTracker.decode(PlacementTracker.encode(m)));
        assertEquals(Map.of(), PlacementTracker.decode(new byte[0]));
        assertEquals(Map.of(), PlacementTracker.decode(new byte[] {1, 2, 3}));
    }

    @Test
    void pruneOlderThan15Min() {
        Map<Long, Placed> m = new LinkedHashMap<>();
        m.put(1L, new Placed(UUID.randomUUID(), 0));
        m.put(2L, new Placed(UUID.randomUUID(), 60_000));
        PlacementTracker.prune(m, 15 * 60_000L, 15 * 60_000L);
        assertEquals(1, m.size());
        assertEquals(60_000, m.get(2L).placedAt());
    }
}
