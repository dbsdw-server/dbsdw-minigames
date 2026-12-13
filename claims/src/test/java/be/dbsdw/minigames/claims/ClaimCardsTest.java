package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClaimCardsTest {
    @Test
    void stripsFollowThePackLayout() {
        assertEquals((char) 0xE600, ClaimCards.strip(0, 0));
        assertEquals((char) 0xE607, ClaimCards.strip(0, 7));
        assertEquals((char) 0xE610, ClaimCards.strip(1, 0));
        assertEquals((char) 0xE657, ClaimCards.strip(5, 7));
        assertThrows(IllegalArgumentException.class, () -> ClaimCards.strip(ClaimCards.COUNT, 0));
        assertThrows(IllegalArgumentException.class, () -> ClaimCards.strip(0, 8));
    }

    /** Every glyph the plugin writes exists in the pack's font (when the pack is in this checkout). */
    @Test
    void everyStripIsInTheFont() throws Exception {
        Path font = Path.of("../survivalpack/assets/dbsdw/font/claims.json");
        if (!Files.exists(font)) {
            font = Path.of("survivalpack/assets/dbsdw/font/claims.json");
        }
        if (!Files.exists(font)) {
            return;
        }
        JsonObject root = JsonParser.parseString(Files.readString(font)).getAsJsonObject();
        Set<Character> glyphs = new HashSet<>();
        root.getAsJsonArray("providers").forEach(p -> p.getAsJsonObject().getAsJsonArray("chars")
                .forEach(row -> row.getAsString().chars().forEach(ch -> glyphs.add((char) ch))));
        for (int k = 0; k < ClaimCards.COUNT; k++) {
            for (int row = 0; row < ClaimCards.STRIPS; row++) {
                assertEquals(true, glyphs.contains(ClaimCards.strip(k, row)), "card " + k + " strip " + row);
            }
        }
    }
}
