package be.dbsdw.minigames.survivalcore;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The plaque's glyph string must leave the pen exactly where the title text starts, whatever the progress. */
class PlaqueTest {
    /** Pen movement of a title string: glyph advances (width + 1) plus the shift glyphs. */
    private static int pen(String text) {
        int px = Plaque.moved(text);
        for (char c : text.toCharArray()) {
            if (c >= '\ue200' && c <= '\ue206') {
                px += 177;
            } else if (c >= '\ue230' && c <= '\ue233') {
                px += 128;
            } else if (c == '\ue212' || c >= '\ue220' && c <= '\ue229' || c >= '\ue234' && c <= '\ue237') {
                px += 4;
            } else if (c == '\ue22a') {
                px += 6;
            }
        }
        return px;
    }

    @Test
    void shiftsAddUp() {
        for (int px : new int[] {-300, -169, -8, -1, 0, 1, 77, 255, 511}) {
            assertEquals(px, Plaque.moved(Plaque.shift(px)), "shift " + px);
        }
    }

    @Test
    void penEndsAtTheTitleStart() {
        for (int percent = 0; percent <= 100; percent++) {
            int pieces = Bars.filled(percent / 100.0, SurvivalUi.PLAQUE_PIECES);
            String all = Plaque.layout("") + Plaque.fill(pieces) + Plaque.text(pieces, percent);
            assertEquals(0, pen(all), "percent " + percent);
        }
    }

    @Test
    void goalRowsReturnToTheTitleStart() {
        for (int row = 1; row <= GoalRows.ROWS; row++) {
            for (int pieces = 0; pieces <= GoalRows.PIECES; pieces++) {
                assertEquals(0, pen(GoalRows.row(row) + GoalRows.fill(row, pieces) + GoalRows.back(pieces)), "row " + row);
            }
            assertEquals(37, pen(GoalRows.row(row)), "fill starts at menu x 45");
        }
        assertEquals(105, GoalRows.PIECES * 3, "35 pieces fill the 106 px track");
    }

    @Test
    void barStartsAtTheTrackAndFitsIt() {
        assertEquals(0, pen(Plaque.layout("")));
        assertEquals(SurvivalUi.PLAQUE_PIECES * 3, pen(Plaque.fill(SurvivalUi.PLAQUE_PIECES)));
        assertEquals(126, SurvivalUi.PLAQUE_PIECES * 3, "the track is 126 px wide (x 8..133 in the plaque)");
    }
}
