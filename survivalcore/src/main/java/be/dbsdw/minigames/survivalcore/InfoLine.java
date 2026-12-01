package be.dbsdw.minigames.survivalcore;

import java.text.Normalizer;
import java.util.Locale;

/** Fits text to the menu info line: upper case, accents dropped, only characters the pixel font has, cut to width. */
final class InfoLine {
    /** Where the line starts, in px from the title start (menu x 70, right of the "Inventory" label). */
    static final int START = 62;
    /** Room up to the leaf sprig at menu x 157. */
    static final int MAX_WIDTH = 94;

    private InfoLine() {}

    static int advance(char c) {
        int index = PixelFont.CHARS.indexOf(c);
        return index < 0 ? 0 : PixelFont.ADVANCES[index];
    }

    static int width(String text) {
        int width = 0;
        for (char c : text.toCharArray()) {
            width += advance(c);
        }
        return width;
    }

    static String fit(String line) {
        if (line == null) {
            return "";
        }
        String plain = Normalizer.normalize(line, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toUpperCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        int width = 0;
        for (char c : plain.toCharArray()) {
            int advance = advance(c);
            if (advance == 0) {
                continue;
            }
            if (width + advance > MAX_WIDTH) {
                break;
            }
            out.append(c);
            width += advance;
        }
        return out.toString().strip();
    }
}
