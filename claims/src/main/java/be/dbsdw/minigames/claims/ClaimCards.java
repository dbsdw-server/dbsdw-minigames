package be.dbsdw.minigames.claims;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.Style;

/**
 * Picture cards of the claim explanation, from the survival pack (font {@code dbsdw:claims}, drawn by
 * tools/survivalpack/claim_cards.py): 176 x 72 px, cut into 8 strips of 9 px so they sit on 8 dialog text lines. Card k
 * uses U+E600 + 16 k ... + 7, top strip first. Same technique as the DbsdwTips cards.
 */
final class ClaimCards {
    static final Key FONT = Key.key("dbsdw", "claims");
    static final int BASE = 0xE600;
    static final int STRIPS = 8;
    /** The cards in the pack, in this order: protect, how to claim, the deal, fights, no traps, costs. */
    static final int COUNT = 6;

    private ClaimCards() {}

    /** The glyph of one strip of card {@code k}. */
    static char strip(int k, int row) {
        if (k < 0 || k >= COUNT || row < 0 || row >= STRIPS) {
            throw new IllegalArgumentException("no strip " + row + " of card " + k);
        }
        return (char) (BASE + 16 * k + row);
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
