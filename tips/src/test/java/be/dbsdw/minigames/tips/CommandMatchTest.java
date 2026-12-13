package be.dbsdw.minigames.tips;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CommandMatchTest {
    @Test
    void firstWordsMatchWithoutNamespaceOrCase() {
        assertTrue(CommandMatch.matches("/tpa Bob", "tpa"));
        assertTrue(CommandMatch.matches("/essentials:TPA Bob", "tpa"));
        assertTrue(CommandMatch.matches("/team create Wolves", "team create"));
        assertFalse(CommandMatch.matches("/team info", "team create"));
        assertFalse(CommandMatch.matches("/team", "team create"));
        assertFalse(CommandMatch.matches("/tpaccept", "tpa"));
        assertFalse(CommandMatch.matches("/", "tpa"));
        assertEquals("sethome", CommandMatch.label("/Essentials:SetHome base"));
    }
}
