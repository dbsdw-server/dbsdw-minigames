package be.dbsdw.minigames.survivalcore;

/**
 * The goal rows of the quest detail: per row (1-4) a glyph with the goal's slot (menu column 1) and a wide track over
 * columns 2-7, and fill pieces in that track. Positions in px from the title start (menu x 8); the pen starts and ends
 * at the title start, like {@link Plaque}.
 */
final class GoalRows {
    static final int ROWS = 4;
    /** 3 px pieces in the 106 px track (menu x 45-150). */
    static final int PIECES = 35;
    /** The row glyph starts at menu x 25 (column 1's slot) and advances 128 (127 px + 1). */
    private static final int ROW_X = 17;
    private static final int ROW_ADVANCE = 128;
    /** The fill starts at menu x 45. */
    private static final int FILL_X = 37;

    private GoalRows() {}

    /** To the row's start, the row glyph, and on to the fill start. */
    static String row(int row) {
        return Plaque.shift(ROW_X) + (char) (0xE22F + row) + Plaque.shift(FILL_X - (ROW_X + ROW_ADVANCE));
    }

    static String fill(int row, int pieces) {
        return (String.valueOf((char) (0xE233 + row)) + Plaque.shift(-1)).repeat(pieces);
    }

    /** From the end of the fill back to the title start. */
    static String back(int pieces) {
        return Plaque.shift(-(FILL_X + pieces * 3));
    }
}
