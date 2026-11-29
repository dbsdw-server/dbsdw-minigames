package be.dbsdw.minigames.paintball;

import be.dbsdw.minigames.paintball.rules.ShopItem;

/**
 * Where things sit in the shop menu: which slot each item has, and the pixel arithmetic for the title (the pack's
 * dbsdw:shop fonts draw the background, the group names and the prices through the title). Pure, no Bukkit.
 */
public final class ShopLayout {
    /** The background glyph (font dbsdw:shop); its prefix leaves the cursor at x = 8. */
    public static final String BACKGROUND = "";
    /** The tick (font dbsdw:shop_price) and the coin (fonts dbsdw:shop and dbsdw:shop_price). */
    public static final String TICK = "";
    public static final String COIN = "";

    private static final int NEG_BASE = 0xF811;
    private static final int POS_BASE = 0xF821;
    private static final int BITS = 8;

    private ShopLayout() {
    }

    /** The slot of an item in the menu, or -1 when the layout has none (repair in the bomb mode, defuse kit outside it). */
    public static int slot(ShopItem item, boolean bombMode) {
        return switch (item) {
            case VEST -> 9;
            case BOOTS -> 10;
            case DEFUSE_KIT -> bombMode ? 11 : -1;
            case REPAIR -> bombMode ? -1 : 11;
            case RAPID_CARTRIDGE -> 13;
            case TRIPLE_CARTRIDGE -> 14;
            case PAINT_GRENADE -> 16;
            case SMOKE_GRENADE -> 17;
        };
    }

    /** The pixel advance of one character in the vanilla font (visible width plus one pixel of spacing). */
    private static int advance(char c) {
        return switch (c) {
            case '', '' -> 8;
            case ' ', 'I', 't', '"', '(', ')', '*', '[', ']', '{', '}' -> 4;
            case '!', '\'', ',', '.', ':', ';', 'i', '|' -> 2;
            case 'l', '`' -> 3;
            case 'f', 'k', '<', '>' -> 5;
            case '@', '~' -> 7;
            default -> 6;
        };
    }

    /** The visible width in pixels of a text in the vanilla font: the sum of the advances, minus the last spacing pixel. */
    public static int textWidth(String s) {
        int sum = 0;
        for (int i = 0; i < s.length(); i++) {
            sum += advance(s.charAt(i));
        }
        return Math.max(0, sum - 1);
    }

    /**
     * The visible width of a text in the pack's tiny capital font (fonts dbsdw:shop_head and dbsdw:shop_price): glyphs
     * 3 px wide, M and W 5, N 4, one pixel between them, a space 3 px; the tick and the coin 7 px.
     */
    public static int tinyWidth(String s) {
        int sum = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            sum += switch (c) {
                case 'M', 'W' -> 6;
                case 'N' -> 5;
                case ' ' -> 3;
                default -> TICK.charAt(0) == c || COIN.charAt(0) == c ? 8 : 4;
            };
        }
        return Math.max(0, sum - 1);
    }

    /** The space glyphs (font dbsdw:shop) that move the cursor by px pixels; px may be negative or large. */
    public static String shift(int px) {
        StringBuilder sb = new StringBuilder();
        int left = Math.abs(px);
        int base = px < 0 ? NEG_BASE : POS_BASE;
        for (int bit = BITS - 1; bit >= 0; bit--) {
            int step = 1 << bit;
            while (left >= step) {
                sb.append((char) (base + bit));
                left -= step;
            }
        }
        return sb.toString();
    }

    /** The pixels a string of space glyphs moves the cursor by (the inverse of {@link #shift}). */
    public static int shiftWidth(String s) {
        int sum = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '') {
                sum -= 8;
            } else if (c == '') {
                sum -= 169;
            } else if (c >= NEG_BASE && c < NEG_BASE + BITS) {
                sum -= 1 << (c - NEG_BASE);
            } else if (c >= POS_BASE && c < POS_BASE + BITS) {
                sum += 1 << (c - POS_BASE);
            } else {
                throw new IllegalArgumentException("not a space glyph: U+" + Integer.toHexString(c));
            }
        }
        return sum;
    }
}
