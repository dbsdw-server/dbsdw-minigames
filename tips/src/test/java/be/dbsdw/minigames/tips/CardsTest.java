package be.dbsdw.minigames.tips;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The glyphs agree with tools/survivalpack/cards.py. */
class CardsTest {
    @Test
    void logoStripsAreFourGlyphsTheOthersOne() {
        assertEquals("", Cards.strip(0, 0));
        assertEquals("", Cards.strip(0, 7));
        assertEquals("", Cards.strip(1, 0));
        assertEquals("", Cards.strip(8, 7));
    }
}
