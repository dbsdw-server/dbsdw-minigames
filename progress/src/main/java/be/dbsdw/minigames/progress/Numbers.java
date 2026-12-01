package be.dbsdw.minigames.progress;

/** Numbers for players: thousands with a dot (12.345), the way both English and Dutch players here read them. */
public final class Numbers {
    private Numbers() {}

    public static String format(long value) {
        String digits = Long.toString(Math.abs(value));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0) {
                out.append('.');
            }
            out.append(digits.charAt(i));
        }
        return (value < 0 ? "-" : "") + out;
    }
}
