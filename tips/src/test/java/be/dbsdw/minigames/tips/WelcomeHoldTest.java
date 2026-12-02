package be.dbsdw.minigames.tips;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The Welcome waits while survival is not open ({@code %dbsdwbridge_gate%} is closed or event). */
class WelcomeHoldTest {
    @Test
    void showsAtLoginWhenOpenOrWithoutTheBridge() {
        // null: no PlaceholderAPI; the raw placeholder: no bridge, or one without the gate.
        for (String gate : new String[] {"open", "OPEN", null, "", "%dbsdwbridge_gate%", "something"}) {
            WelcomeHold hold = new WelcomeHold();
            assertTrue(hold.login(false, gate), "gate " + gate);
            assertFalse(hold.waiting());
        }
    }

    @Test
    void waitsWhileClosedOrEventAndShowsOnceWhenItOpens() {
        for (String gate : new String[] {"closed", "event", " Event "}) {
            WelcomeHold hold = new WelcomeHold();
            assertFalse(hold.login(false, gate), "gate " + gate);
            assertTrue(hold.waiting());
            assertFalse(hold.check(false, true, "closed"));
            assertFalse(hold.check(false, true, "event"));
            assertTrue(hold.check(false, true, "open"));
            assertFalse(hold.check(false, true, "open"));
        }
    }

    @Test
    void waitsForAGoodMomentAfterOpening() {
        WelcomeHold hold = new WelcomeHold();
        hold.login(false, "event");
        assertFalse(hold.check(false, false, "open"));
        assertTrue(hold.waiting());
        assertTrue(hold.check(false, true, "open"));
    }

    @Test
    void neverForWhoSawItOrDidNotLogInYet() {
        WelcomeHold seen = new WelcomeHold();
        assertFalse(seen.login(true, "open"));
        assertFalse(seen.login(true, "event"));
        assertFalse(seen.waiting());

        WelcomeHold sawItMeanwhile = new WelcomeHold(); // with /tutorial
        sawItMeanwhile.login(false, "event");
        assertFalse(sawItMeanwhile.check(true, true, "open"));
        assertFalse(sawItMeanwhile.waiting());

        assertFalse(new WelcomeHold().check(false, true, "open"));
    }
}
