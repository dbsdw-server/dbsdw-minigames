package be.dbsdw.minigames.core.progress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LevelRoadTest {
    @Test
    void roadSnakesThroughFiveRows() {
        assertEquals(29, LevelRoad.PER_PAGE);
        // First lane left to right.
        assertEquals(0, LevelRoad.slot(0));
        assertEquals(8, LevelRoad.slot(8));
        // Down at the right edge, then back to the left.
        assertEquals(17, LevelRoad.slot(9));
        assertEquals(26, LevelRoad.slot(10));
        assertEquals(18, LevelRoad.slot(18));
        // Down at the left edge, then right again to the bottom corner.
        assertEquals(27, LevelRoad.slot(19));
        assertEquals(36, LevelRoad.slot(20));
        assertEquals(44, LevelRoad.slot(28));
    }

    @Test
    void everyStepIsNextToTheLast() {
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < LevelRoad.PER_PAGE; i++) {
            int slot = LevelRoad.slot(i);
            assertTrue(slot >= 0 && slot < LevelRoad.ROWS * LevelRoad.COLUMNS);
            assertTrue(seen.add(slot), "slot used twice: " + slot);
            if (i > 0) {
                int prev = LevelRoad.slot(i - 1);
                int dRow = Math.abs(slot / 9 - prev / 9);
                int dCol = Math.abs(slot % 9 - prev % 9);
                assertEquals(1, dRow + dCol, "tile " + i + " does not touch tile " + (i - 1));
            }
        }
    }

    @Test
    void pagesCoverEveryLevel() {
        assertEquals(4, LevelRoad.pages(100));
        assertEquals(1, LevelRoad.pages(29));
        assertEquals(2, LevelRoad.pages(30));
        assertEquals(1, LevelRoad.pages(0));
        assertEquals(0, LevelRoad.pageOf(1));
        assertEquals(0, LevelRoad.pageOf(29));
        assertEquals(1, LevelRoad.pageOf(30));
        assertEquals(3, LevelRoad.pageOf(100));
        assertEquals(88, LevelRoad.firstLevel(3));
        assertEquals(100, LevelRoad.lastLevel(3, 100));
        assertEquals(58, LevelRoad.lastLevel(1, 100));
    }
}
