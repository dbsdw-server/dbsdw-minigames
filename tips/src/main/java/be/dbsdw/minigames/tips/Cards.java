package be.dbsdw.minigames.tips;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.Style;

/**
 * Picture cards from the survival pack (font {@code dbsdw:guide}, drawn by tools/survivalpack/cards.py): 176 x 72 px,
 * cut into 8 strips of 9 px so they sit on 8 dialog text lines. Card k uses U+E400 + 16 k ... + 7, top strip first.
 * Card 0 (the logo) is 4 times as sharp: each strip is 4 glyphs, U+E500 + 4 row + column, with a -1 px space between.
 */
final class Cards {
    static final Key FONT = Key.key("dbsdw", "guide");
    static final int BASE = 0xE400;
    static final int STRIPS = 8;
    static final int SHARP_BASE = 0xE500;
    static final int SHARP_COLUMNS = 4;
    /** Closes the 1 px the game puts after every glyph. */
    static final char BACK = (char) 0xF810;

    private Cards() {}

    /** DbsdwClaims' cards (font dbsdw:claims, tools/survivalpack/claim_cards.py): card k is U+E600 + 16 k ... + 7. */
    static final Key CLAIMS_FONT = Key.key("dbsdw", "claims");
    static final int CLAIMS_BASE = 0xE600;

    /** Card {@code k} of the claim explanation (1 = how to claim), as 8 lines like {@link #card}. */
    static Component claimCard(int k) {
        StringBuilder strips = new StringBuilder();
        for (int i = 0; i < STRIPS; i++) {
            if (i > 0) {
                strips.append('\n');
            }
            strips.append((char) (CLAIMS_BASE + 16 * k + i));
        }
        return Component.text(strips.toString(), Style.style().font(CLAIMS_FONT)
                .color(NamedTextColor.WHITE).shadowColor(ShadowColor.none()).build());
    }

    /** The glyphs of one strip of card {@code k}. */
    static String strip(int k, int row) {
        if (k != 0) {
            return String.valueOf((char) (BASE + 16 * k + row));
        }
        StringBuilder out = new StringBuilder();
        for (int col = 0; col < SHARP_COLUMNS; col++) {
            if (col > 0) {
                out.append(BACK);
            }
            out.append((char) (SHARP_BASE + SHARP_COLUMNS * row + col));
        }
        return out.toString();
    }

    /** Card {@code k} as 8 lines, without the text shadow (it would draw a dark copy). */
    static Component card(int k) {
        StringBuilder strips = new StringBuilder();
        for (int i = 0; i < STRIPS; i++) {
            if (i > 0) {
                strips.append('\n');
            }
            strips.append(strip(k, i));
        }
        return Component.text(strips.toString(), Style.style().font(FONT)
                .color(NamedTextColor.WHITE).shadowColor(ShadowColor.none()).build());
    }
}
