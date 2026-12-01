package be.dbsdw.minigames.tips;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TipStateTest {
    @Test
    void roundTrip() {
        TipState state = new TipState();
        state.addActive(1234);
        state.markDone("back");
        state.markDone("sell");
        state.markShown("sethome");
        state.seeIntro("welcome", 2);
        state.home("10:-20:world");
        TipState read = TipState.decode(state.encode());
        assertEquals(state.encode(), read.encode());
        assertTrue(read.done("back"));
        assertEquals(new TipState.Shown(1, 1234), read.shown("sethome"));
        assertEquals(1234, read.lastTip());
        assertEquals(2, read.intro("welcome"));
        assertEquals("10:-20:world", read.home());
    }

    @Test
    void garbageGivesAnEmptyState() {
        for (String text : new String[] {null, "", "x", "1|done=", "1|shown=a:b:c|active=zz"}) {
            TipState state = TipState.decode(text);
            assertFalse(state.done("back"));
            assertEquals(-1, state.lastTip());
            assertNull(state.home());
        }
    }
}
