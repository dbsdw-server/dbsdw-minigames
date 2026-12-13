package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClaimMenuLayoutTest {
    @Test
    void mapIsSevenByFiveAroundThePlayer() {
        assertEquals(35, ClaimMenuLayout.MAP_SLOTS.size());
        Set<Integer> seen = new HashSet<>();
        for (int slot : ClaimMenuLayout.MAP_SLOTS) {
            int[] d = ClaimMenuLayout.offset(slot);
            seen.add(slot);
            assertEquals(slot, ClaimMenuLayout.slot(d[0], d[1]));
        }
        assertEquals(35, seen.size());
        // the player's own chunk is in the middle, north (-z) is up, east (+x) is right
        assertEquals(22, ClaimMenuLayout.slot(0, 0));
        assertEquals(4, ClaimMenuLayout.slot(0, -2));
        assertEquals(25, ClaimMenuLayout.slot(3, 0));
        assertEquals(37, ClaimMenuLayout.slot(-3, 2));
        assertEquals(-1, ClaimMenuLayout.slot(4, 0));
        assertNull(ClaimMenuLayout.offset(0));
        assertNull(ClaimMenuLayout.offset(8));
    }

    @Test
    void infoActionAndBottomSlotsNeverOverlapTheMap() {
        Set<Integer> all = new HashSet<>(ClaimMenuLayout.MAP_SLOTS);
        for (int s : ClaimMenuLayout.INFO_SLOTS) {
            assertEquals(true, all.add(s), "info " + s);
        }
        for (int s : ClaimMenuLayout.ACTION_SLOTS) {
            assertEquals(true, all.add(s), "action " + s);
        }
        assertEquals(true, all.add(ClaimMenuLayout.RULES));
        assertEquals(true, all.add(ClaimMenuLayout.UNCLAIM));
    }

    @Test
    void chunkListPages() {
        assertEquals(1, ClaimMenuLayout.pages(0));
        assertEquals(1, ClaimMenuLayout.pages(45));
        assertEquals(2, ClaimMenuLayout.pages(46));
        assertEquals(0, ClaimMenuLayout.page(-3, 46));
        assertEquals(1, ClaimMenuLayout.page(7, 46));
    }
}
