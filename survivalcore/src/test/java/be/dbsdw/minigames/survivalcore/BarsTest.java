package be.dbsdw.minigames.survivalcore;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class BarsTest {
    @Test
    void filledPieces() {
        assertEquals(0, Bars.filled(0, 10));
        assertEquals(5, Bars.filled(0.5, 10));
        assertEquals(10, Bars.filled(1, 10));
        assertEquals(10, Bars.filled(3, 10));
        assertEquals(0, Bars.filled(Double.NaN, 10));
    }

    @Test
    void startedShowsOnePieceAndAlmostDoneLeavesOneEmpty() {
        assertEquals(1, Bars.filled(0.001, 10));
        assertEquals(9, Bars.filled(0.999, 10));
    }

    @Test
    void percentRoundsDown() {
        assertEquals(99, Bars.percent(0.999));
        assertEquals(100, Bars.percent(1));
        assertEquals(0, Bars.percent(-1));
    }
}
