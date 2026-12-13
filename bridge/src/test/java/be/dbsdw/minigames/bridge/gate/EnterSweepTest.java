package be.dbsdw.minigames.bridge.gate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.bridge.gate.EnterSweep.Candidate;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EnterSweepTest {
    private static final UUID P = new UUID(1, 1);
    private static final Instant T = Instant.parse("2026-12-15T13:00:00Z");
    private static final Candidate WAITING = new Candidate(true, false, true, false, false, false);
    private final EnterSweep sweep = new EnterSweep();

    @Test
    void aPlayerWhoNeverGotInTheLineIsDueOnceTheLoginPathHadItsChance() {
        assertFalse(sweep.due(P, WAITING, T), "just seen: the login event may still do it");
        assertFalse(sweep.due(P, WAITING, T.plusSeconds(4)));
        assertTrue(sweep.due(P, WAITING, T.plusSeconds(10)));
    }

    @Test
    void aPlayerIsNeverDueTwiceWithinTenSeconds() {
        sweep.due(P, WAITING, T);
        assertTrue(sweep.due(P, WAITING, T.plusSeconds(10)));
        assertFalse(sweep.due(P, WAITING, T.plusSeconds(15)));
        assertTrue(sweep.due(P, WAITING, T.plusSeconds(20)));
    }

    @Test
    void theLineRetriesAndTheLoopRuleAreNeverBypassed() {
        sweep.due(P, WAITING, T);
        Instant later = T.plusSeconds(60);
        assertFalse(sweep.due(P, new Candidate(true, false, true, true, false, false), later), "in the line or being sent");
        assertFalse(sweep.due(P, new Candidate(true, false, true, false, true, false), later), "a retry is pending");
        assertFalse(sweep.due(P, new Candidate(true, false, true, false, false, true), later), "stopped by the loop rule");
        assertFalse(sweep.due(P, new Candidate(true, false, false, false, false, false), later), "cannot travel");
        assertFalse(sweep.due(P, new Candidate(true, true, true, false, false, false), later), "staff");
        assertTrue(sweep.due(P, WAITING, later));
    }

    @Test
    void aPlayerNotLoggedInIsNotDueAndStartsTheGraceAgainAfterTheLogin() {
        assertFalse(sweep.due(P, new Candidate(false, false, false, false, false, false), T));
        assertFalse(sweep.due(P, WAITING, T.plusSeconds(100)), "first seen logged in just now");
        assertTrue(sweep.due(P, WAITING, T.plusSeconds(106)));
    }

    @Test
    void forgettingStartsOver() {
        sweep.due(P, WAITING, T);
        assertTrue(sweep.due(P, WAITING, T.plusSeconds(10)));
        sweep.forget(P);
        assertFalse(sweep.due(P, WAITING, T.plusSeconds(11)));
        sweep.due(P, WAITING, T.plusSeconds(12));
        sweep.forgetAll();
        assertFalse(sweep.due(P, WAITING, T.plusSeconds(30)));
    }
}
