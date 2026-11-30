package be.dbsdw.minigames.core.progress;

import java.util.ArrayList;
import java.util.List;

/**
 * The winding road of levels in the progress menu: one tile per level, snaking through the top five
 * rows of a chest. It runs left to right on the first row, drops down at the right edge, runs right
 * to left on the third row, drops down at the left edge and runs left to right again on the fifth:
 *
 * <pre>
 *   1  2  3  4  5  6  7  8  9
 *   .  .  .  .  .  .  .  . 10
 *  19 18 17 16 15 14 13 12 11
 *  20  .  .  .  .  .  .  .  .
 *  21 22 23 24 25 26 27 28 29
 * </pre>
 *
 * Every page holds {@link #PER_PAGE} levels; the next page picks up where the last one stopped.
 */
public final class LevelRoad {
    public static final int COLUMNS = 9;
    public static final int ROWS = 5;
    /** Chest slots of the road on a page, in the order the levels follow it. */
    private static final int[] PATH = path();
    public static final int PER_PAGE = PATH.length;

    private LevelRoad() {
    }

    private static int[] path() {
        List<Integer> slots = new ArrayList<>();
        boolean right = true;
        for (int row = 0; row < ROWS; row++) {
            if (row % 2 == 0) {
                for (int i = 0; i < COLUMNS; i++) {
                    slots.add(row * COLUMNS + (right ? i : COLUMNS - 1 - i));
                }
            } else {
                // The bend: one tile down at the edge the lane above ended on.
                slots.add(row * COLUMNS + (right ? COLUMNS - 1 : 0));
                right = !right;
            }
        }
        return slots.stream().mapToInt(Integer::intValue).toArray();
    }

    /** The chest slot of the {@code index}-th tile on a page (0-based). */
    public static int slot(int index) {
        return PATH[index];
    }

    /** How many pages a road up to {@code maxLevel} takes, at least 1. */
    public static int pages(int maxLevel) {
        return Math.max(1, (Math.max(1, maxLevel) + PER_PAGE - 1) / PER_PAGE);
    }

    /** The page (0-based) that has this level on it. */
    public static int pageOf(int level) {
        return (Math.max(1, level) - 1) / PER_PAGE;
    }

    /** The first level on a page (0-based page). */
    public static int firstLevel(int page) {
        return page * PER_PAGE + 1;
    }

    /** The last level on a page, never past {@code maxLevel}. */
    public static int lastLevel(int page, int maxLevel) {
        return Math.min(maxLevel, firstLevel(page) + PER_PAGE - 1);
    }
}
