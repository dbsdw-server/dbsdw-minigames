package be.dbsdw.minigames.survivalcore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class InfoLineTest {
    @Test
    void upperCaseWithoutAccentsOrUnknownCharacters() {
        assertEquals("12/399 QUESTS · 2 READY", InfoLine.fit("12/399 quests · 2 ready"));
        assertEquals("CAFE", InfoLine.fit("café"));
        assertEquals("AB", InfoLine.fit("a€b"));
    }

    @Test
    void longLinesAreCutToTheBand() {
        String fitted = InfoLine.fit("120/350 gevonden · 12 op te halen · pagina 1/4");
        assertTrue(InfoLine.width(fitted) <= InfoLine.MAX_WIDTH, fitted);
        assertTrue(fitted.startsWith("120/350 GEVONDEN"));
    }

    @Test
    void widthsFollowTheGlyphs() {
        assertEquals(4 + 6 + 3 + 4, InfoLine.width("AM 1"));
    }

    @Test
    void everyCharacterHasAnAdvance() {
        assertEquals(PixelFont.CHARS.length(), PixelFont.ADVANCES.length);
    }
}
