package be.dbsdw.minigames.claims;

import java.util.ArrayList;
import java.util.List;

/**
 * Where things sit in the 6-row {@code /claim} menu (and where the drawn background in the survival pack has its
 * slots): the left column is information, the middle 7 x 5 is a map of the chunks around the player (north up, the
 * player's own chunk in the centre), the right column is actions, the bottom row holds the rules, close and unclaim.
 */
final class ClaimMenuLayout {
    static final int ROWS = 6;
    static final int MAP_W = 7;
    static final int MAP_H = 5;
    static final int[] INFO_SLOTS = {0, 9, 18, 27, 36};
    static final int[] ACTION_SLOTS = {8, 17, 26, 35, 44};
    static final int RULES = 45;
    static final int CLOSE = 49;
    static final int UNCLAIM = 53;
    static final List<Integer> MAP_SLOTS;
    /** Chunks per page in the "your chunks" list: rows 0-4. */
    static final int PAGE = 45;
    static final int BACK = 45;
    static final int PREV = 48;
    static final int NEXT = 50;

    static {
        List<Integer> s = new ArrayList<>();
        for (int row = 0; row < MAP_H; row++) {
            for (int col = 1; col <= MAP_W; col++) {
                s.add(row * 9 + col);
            }
        }
        MAP_SLOTS = List.copyOf(s);
    }

    private ClaimMenuLayout() {}

    /** The slot showing the chunk dx east and dz south of the player's, or -1 when it is off the map. */
    static int slot(int dx, int dz) {
        int col = dx + MAP_W / 2 + 1;
        int row = dz + MAP_H / 2;
        if (col < 1 || col > MAP_W || row < 0 || row >= MAP_H) {
            return -1;
        }
        return row * 9 + col;
    }

    /** {dx, dz} of a map slot, or null when the slot is not part of the map. */
    static int[] offset(int slot) {
        int row = slot / 9;
        int col = slot % 9;
        if (slot < 0 || row >= MAP_H || col < 1 || col > MAP_W) {
            return null;
        }
        return new int[] {col - 1 - MAP_W / 2, row - MAP_H / 2};
    }

    static int pages(int chunks) {
        return Math.max(1, (chunks + PAGE - 1) / PAGE);
    }

    /** {@code page} clamped to the pages there are. */
    static int page(int page, int chunks) {
        return Math.max(0, Math.min(page, pages(chunks) - 1));
    }
}
