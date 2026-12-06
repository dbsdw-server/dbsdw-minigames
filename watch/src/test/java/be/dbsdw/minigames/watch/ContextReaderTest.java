package be.dbsdw.minigames.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ContextReaderTest {
    @Test
    void surfacesNameTheirExcuse() {
        assertEquals("ice", ContextReader.surface("BLUE_ICE"));
        assertEquals("ice", ContextReader.surface("PACKED_ICE"));
        assertEquals("slime", ContextReader.surface("SLIME_BLOCK"));
        assertEquals("bed", ContextReader.surface("RED_BED"));
        assertNull(ContextReader.surface("STONE"));
    }

    @Test
    void maxSpeedIsGenerous() {
        double plain = ContextReader.maxSpeed(-1, false, false, false);
        assertEquals(0.65, plain, 1e-9);
        assertTrue(ContextReader.maxSpeed(1, false, false, false) > plain * 1.39);
        assertTrue(ContextReader.maxSpeed(-1, true, false, false) > 1.4);
        assertTrue(ContextReader.maxSpeed(-1, false, false, true) > 1.6);
    }

    @Test
    void yawWraps() {
        assertEquals(-20f, ContextTracker.wrap(340f));
        assertEquals(20f, ContextTracker.wrap(-340f));
    }
}
