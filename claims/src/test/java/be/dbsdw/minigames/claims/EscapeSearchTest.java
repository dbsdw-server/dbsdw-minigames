package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class EscapeSearchTest {
    /** Flat stone floor at y=63, air above; a claim on x,z in [0,15]. */
    static class Flat implements EscapeSearch.Probe {
        int lavaX = Integer.MIN_VALUE;
        int ceiling = Integer.MAX_VALUE;
        boolean allBlocked;

        @Override public boolean solid(int x, int y, int z) { return y <= 63; }
        @Override public boolean air(int x, int y, int z) { return y > 63 && y < ceiling; }
        @Override public boolean hazard(int x, int y, int z) { return x == lavaX && y == 63; }
        @Override public boolean blocked(int x, int z) { return allBlocked || (x >= 0 && x <= 15 && z >= 0 && z <= 15); }
    }

    @Test
    void findsNearestOutsideClaim() {
        Optional<int[]> r = EscapeSearch.find(new Flat(), 3, 64, 8, 48, -64, 319);
        assertArrayEquals(new int[] {-1, 64, 8}, r.orElseThrow());
    }

    @Test
    void skipsLava() {
        Flat f = new Flat();
        f.lavaX = -1;
        int[] r = EscapeSearch.find(f, 3, 64, 8, 48, -64, 319).orElseThrow();
        assertTrue(r[0] != -1, "not on the lava column");
    }

    @Test
    void needsTwoAir() {
        Flat f = new Flat();
        f.ceiling = 65; // only one air block above the floor everywhere
        assertTrue(EscapeSearch.find(f, 3, 64, 8, 48, -64, 319).isEmpty());
    }

    @Test
    void emptyWhenAllBlocked() {
        Flat f = new Flat();
        f.allBlocked = true;
        assertTrue(EscapeSearch.find(f, 3, 64, 8, 48, -64, 319).isEmpty());
    }

    @Test
    void prefersHeightNearStart() {
        EscapeSearch.Probe cave = new Flat() {
            // two floors: 63 and 100 (with air between 64..99 and above 101)
            @Override public boolean solid(int x, int y, int z) { return y <= 63 || y == 100; }
            @Override public boolean air(int x, int y, int z) { return !solid(x, y, z); }
        };
        int[] r = EscapeSearch.find(cave, 3, 101, 8, 48, -64, 319).orElseThrow();
        assertArrayEquals(new int[] {-1, 101, 8}, r);
    }
}
