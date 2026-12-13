package be.dbsdw.minigames.watch;

import static be.dbsdw.minigames.watch.TestFlags.answer;
import static be.dbsdw.minigames.watch.TestFlags.flag;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlayerWatchTest {
    private final Cadence cadence = Cadence.defaults();
    private final Escalation rule = new Escalation(0.85, 0.95);
    private static final long MIN = 60_000;

    @Test
    void normalLevelCheckpointsAfterEightFlags() {
        PlayerWatch w = new PlayerWatch(UUID.randomUUID(), "a", 0);
        for (int i = 0; i < 7; i++) {
            assertFalse(w.add(flag(i, "Jump A"), i, cadence));
        }
        assertTrue(w.add(flag(7, "Jump A"), 7, cadence));
        PlayerWatch.Batch b = w.begin(8);
        assertEquals(8, b.flags().size());
        assertEquals(WatchLevel.NORMAL, b.level());
        assertEquals(0, w.pendingCount());
        assertFalse(w.due(9, cadence), "no second checkpoint while one is in flight");
    }

    @Test
    void timeTriggersCheckpointOnlyWithPendingFlags() {
        PlayerWatch w = new PlayerWatch(UUID.randomUUID(), "a", 0);
        assertFalse(w.due(11 * MIN, cadence));
        w.add(flag(MIN, "Speed B"), MIN, cadence);
        assertFalse(w.due(9 * MIN, cadence));
        assertTrue(w.due(10 * MIN, cadence));
    }

    @Test
    void answerSetsLevelAndUnsureRaisesIt() {
        PlayerWatch w = new PlayerWatch(UUID.randomUUID(), "a", 0);
        w.add(flag(0, "Jump A"), 0, cadence);
        w.begin(1);
        PlayerWatch.Outcome o = w.finish(answer(0.9, 0.05, 0.05, WatchLevel.REST), rule, 2);
        assertEquals(WatchLevel.REST, o.after());
        w.add(flag(3, "Jump A"), 3, cadence);
        w.begin(4);
        o = w.finish(answer(0.2, 0.2, 0.6, WatchLevel.REST), rule, 5);
        assertEquals(WatchLevel.NORMAL, o.after(), "unsure never lowers and goes at least one up");
        assertFalse(o.escalate());
    }

    @Test
    void escalatesOnTwoHighInARowOrOneVeryHigh() {
        PlayerWatch w = new PlayerWatch(UUID.randomUUID(), "a", 0);
        assertFalse(round(w, 0.88, 10).escalate());
        PlayerWatch.Outcome second = round(w, 0.86, 20);
        assertTrue(second.escalate());
        assertEquals(WatchLevel.CLOSE, second.after());
        // no cooldown: every very high answer goes on; within 30 min it is evidence for the open case
        w.opened("case-1", 20);
        assertTrue(round(w, 0.99, 30).escalate());
        assertEquals("case-1", w.openCase(30));
        assertTrue(round(w, 0.99, 31 * MIN + 20).escalate());
        assertEquals(null, w.openCase(31 * MIN + 20), "after 30 min a new case");

        PlayerWatch fresh = new PlayerWatch(UUID.randomUUID(), "b", 0);
        assertTrue(round(fresh, 0.96, 10).escalate());
    }

    @Test
    void highThenLowResetsTheStreak() {
        PlayerWatch w = new PlayerWatch(UUID.randomUUID(), "a", 0);
        round(w, 0.9, 10);
        round(w, 0.1, 20);
        assertFalse(round(w, 0.9, 30).escalate());
    }

    @Test
    void decayDropsOneLevelPerQuietSpellThenForgets() {
        PlayerWatch w = new PlayerWatch(UUID.randomUUID(), "a", 0);
        w.force(WatchLevel.ALERT, 0);
        assertFalse(w.decay(29 * MIN, cadence));
        assertEquals(WatchLevel.ALERT, w.level());
        assertFalse(w.decay(30 * MIN, cadence));
        assertEquals(WatchLevel.NORMAL, w.level());
        assertFalse(w.decay(60 * MIN, cadence));
        assertEquals(WatchLevel.REST, w.level());
        assertTrue(w.decay(90 * MIN, cadence));
    }

    @Test
    void floodIsCappedButCounted() {
        PlayerWatch w = new PlayerWatch(UUID.randomUUID(), "a", 0);
        w.force(WatchLevel.REST, 0);
        // rest wants 20 flags; while a checkpoint is in flight they pile up
        w.add(flag(0, "Jump A"), 0, cadence);
        w.begin(0);
        for (int i = 0; i < PlayerWatch.MAX_PENDING + 50; i++) {
            w.add(flag(i, "Jump A"), i, cadence);
        }
        assertEquals(PlayerWatch.MAX_PENDING + 50, w.pendingCount());
        w.failed();
        PlayerWatch.Batch b = w.begin(1000);
        assertEquals(PlayerWatch.MAX_PENDING, b.flags().size());
        assertEquals(50, b.droppedFlags());
    }

    @Test
    void staffLevelHoldsAgainstAnswersForTenMinutes() {
        PlayerWatch w = new PlayerWatch(UUID.randomUUID(), "a", 0);
        w.add(flag(0, "Step C"), 0, cadence);
        w.begin(0);                       // a checkpoint is in flight
        w.force(WatchLevel.CLOSE, 1000);  // staff set close meanwhile
        assertEquals(WatchLevel.CLOSE, w.finish(answer(0.9, 0.05, 0.05, WatchLevel.REST), rule, 2000).after());
        w.add(flag(3000, "Step C"), 3000, cadence);
        w.begin(3000);
        assertEquals(WatchLevel.CLOSE, w.finish(answer(0.9, 0.05, 0.05, WatchLevel.NORMAL), rule, 9 * MIN).after());
        w.add(flag(11 * MIN, "Step C"), 11 * MIN, cadence);
        w.begin(11 * MIN);
        assertEquals(WatchLevel.REST, w.finish(answer(0.9, 0.05, 0.05, WatchLevel.REST), rule, 11 * MIN).after());
    }

    @Test
    void oneAirPlaceFlagTriggersACheckAtAlertAndHalfwayAtNormal() {
        PlayerWatch w = new PlayerWatch(UUID.randomUUID(), "a", 0);
        assertFalse(w.add(flag(1, "airplace A"), 1, cadence), "normal wants 8: one air place counts 4");
        assertTrue(w.add(flag(2, "Air Place A"), 2, cadence));
        assertEquals(4, PlayerWatch.weight("KillAura B"));
        assertEquals(1, PlayerWatch.weight("Jump A"));
    }

    @Test
    void defaultsLeanToEscalating() {
        assertTrue(Escalation.defaults().escalate(0.8, false));
        assertTrue(Escalation.defaults().escalate(0.6, true));
        assertFalse(Escalation.defaults().escalate(0.6, false));
    }

    private PlayerWatch.Outcome round(PlayerWatch w, double realCheat, long now) {
        w.add(flag(now, "KillAura A"), now, cadence);
        w.begin(now);
        double rest = (1 - realCheat) / 2;
        return w.finish(answer(rest, realCheat, rest, WatchLevel.ALERT), rule, now);
    }
}
