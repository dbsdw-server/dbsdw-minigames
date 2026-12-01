package be.dbsdw.minigames.survivalcore;

/**
 * Lays out the progress plaque in a menu title with the survival font's glyphs. Positions are in px from where the
 * title starts (the menu's x 8); a bitmap glyph advances its width + 1. The title is built in three coloured parts
 * that follow each other: {@link #layout} (background and plaque, then to the bar start), {@link #fill} (the bar)
 * and {@link #text} (the percentage, then back to the title start).
 */
final class Plaque {
    private static final int BACKGROUND_ADVANCE = 177;
    private static final int PIECE_STEP = 3;

    private Plaque() {}

    /** Background, plaque, and a move to the bar start (x 0). */
    static String layout(String background) {
        return shift(-8) + background + shift(-BACKGROUND_ADVANCE) + SurvivalUi.PLAQUE + shift(-(BACKGROUND_ADVANCE - 8));
    }

    /** {@code pieces} bar pieces of 3 px each (a piece advances 4, so each is followed by a 1 px step back). */
    static String fill(int pieces) {
        return (SurvivalUi.PLAQUE_FILL + shift(-1)).repeat(pieces);
    }

    /** From the end of the bar to the centred percentage, the digits, and back to the title start. */
    static String text(int pieces, int percent) {
        String digits = Integer.toString(percent);
        int width = digits.length() * 4 + 6;
        int start = SurvivalUi.TEXT_LEFT + (SurvivalUi.TEXT_WIDTH - width) / 2;
        StringBuilder out = new StringBuilder(shift(start - pieces * PIECE_STEP));
        for (char c : digits.toCharArray()) {
            out.append((char) (SurvivalUi.DIGIT_ZERO + (c - '0')));
        }
        out.append(SurvivalUi.PERCENT);
        return out.append(shift(-(start + width))).toString();
    }

    /** Space glyphs that move the pen by {@code px}: +i is -2^i, +i is +2^i (i = 0..8). */
    static String shift(int px) {
        StringBuilder out = new StringBuilder();
        int left = Math.abs(px);
        char base = px < 0 ? '' : '';
        for (int i = 8; i >= 0; i--) {
            while (left >= 1 << i) {
                out.append((char) (base + i));
                left -= 1 << i;
            }
        }
        return out.toString();
    }

    /** The total move of a string of shift glyphs (for tests). */
    static int moved(String shifts) {
        int px = 0;
        for (char c : shifts.toCharArray()) {
            if (c >= '' && c <= '') {
                px -= 1 << (c - '');
            } else if (c >= '' && c <= '') {
                px += 1 << (c - '');
            }
        }
        return px;
    }
}
