package be.dbsdw.minigames.survivalcore;

/** How many pieces of a progress bar are filled. */
public final class Bars {
    private Bars() {}

    /**
     * Pieces filled for a fraction (clamped to 0..1): started shows at least one piece, and anything short of done
     * leaves at least one piece empty, so a bar never looks finished before it is.
     */
    public static int filled(double fraction, int segments) {
        double clamped = Double.isNaN(fraction) ? 0 : Math.max(0, Math.min(1, fraction));
        int filled = (int) Math.floor(clamped * segments);
        if (clamped > 0 && filled == 0) {
            filled = 1;
        }
        if (clamped < 1 && filled == segments) {
            filled = segments - 1;
        }
        return filled;
    }

    /** Whole percent, rounded down so 99.9 % never shows as 100 %. */
    public static int percent(double fraction) {
        return (int) Math.floor((Double.isNaN(fraction) ? 0 : Math.max(0, Math.min(1, fraction))) * 100);
    }
}
