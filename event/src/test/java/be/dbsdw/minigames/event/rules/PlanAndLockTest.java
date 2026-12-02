package be.dbsdw.minigames.event.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class PlanAndLockTest {
    private static final Instant NOW = Instant.parse("2026-12-15T13:10:00Z");
    private static final Instant DEADLINE = NOW.plus(Duration.ofMinutes(30));

    @Test
    void aPlannedStartWillHappenWithEnoughPlayers() {
        Instant next = NOW.plusSeconds(120);
        assertEquals(new StatusPlan(next, true), StatusPlan.of(Phase.WAITING, next, DEADLINE, 16, 16, NOW));
        assertEquals(new StatusPlan(next, false), StatusPlan.of(Phase.WAITING, next, DEADLINE, 16, 15, NOW));
        assertEquals(new StatusPlan(next, false), StatusPlan.of(Phase.BREAK, next, DEADLINE, 16, 3, NOW));
        assertEquals(new StatusPlan(next, true), StatusPlan.of(Phase.SIGNUP, next, DEADLINE, 16, 20, NOW));
    }

    @Test
    void aReplayedStartAfterTheDeadlineIsSmallButStillHappens() {
        Instant next = DEADLINE.plusSeconds(60);
        assertEquals(new StatusPlan(next, true), StatusPlan.of(Phase.WAITING, next, DEADLINE, 16, 8, NOW));
        assertEquals(new StatusPlan(next, false), StatusPlan.of(Phase.WAITING, next, DEADLINE, 16, 1, NOW));
        assertEquals(new StatusPlan(next, false), StatusPlan.of(Phase.BREAK, next, DEADLINE, 16, 8, NOW));
    }

    @Test
    void waitingWithoutACountdownLooksAtTheDeadlineForSmallMatches() {
        assertEquals(new StatusPlan(DEADLINE, true), StatusPlan.of(Phase.WAITING, null, DEADLINE, 16, 2, NOW));
        assertEquals(new StatusPlan(DEADLINE, false), StatusPlan.of(Phase.WAITING, null, DEADLINE, 16, 1, NOW));
        assertEquals(new StatusPlan(null, false),
                StatusPlan.of(Phase.WAITING, null, DEADLINE, 16, 9, DEADLINE.plusSeconds(1)));
    }

    @Test
    void aRunningOrFinishedEventPlansNothing() {
        assertFalse(StatusPlan.of(Phase.PLAYING, null, DEADLINE, 16, 30, NOW).willStart());
        assertFalse(StatusPlan.of(Phase.ENDED, null, DEADLINE, 16, 30, NOW).willStart());
        assertNull(StatusPlan.of(Phase.BREAK, null, DEADLINE, 16, 30, NOW).nextStart());
    }

    @Test
    void theWindowOpensFiveMinutesBeforeAStart() {
        Instant next = NOW.plusSeconds(600);
        assertFalse(PlayLock.window(Phase.WAITING, next, false, next.minusSeconds(301)));
        assertTrue(PlayLock.window(Phase.WAITING, next, false, next.minusSeconds(300)));
        assertTrue(PlayLock.window(Phase.WAITING, next, false, next.plusSeconds(1)), "due, the tick has not come yet");
    }

    @Test
    void noWindowWithoutAStartOrOutsideTheOpenPhases() {
        assertFalse(PlayLock.window(Phase.WAITING, null, false, NOW));
        assertFalse(PlayLock.window(Phase.BEFORE, NOW, false, NOW));
        assertFalse(PlayLock.window(Phase.PLAYING, NOW, false, NOW));
        assertFalse(PlayLock.window(Phase.ENDED, NOW, false, NOW));
    }

    @Test
    void aRoundBeingStartedKeepsTheWindowOpen() {
        assertTrue(PlayLock.window(Phase.PLAYING, null, true, NOW));
    }

    @Test
    void queuedPlayersAreHeldInTheWindowAndOthersOnlyWhenARoundWillStart() {
        assertTrue(PlayLock.locked(true, false, true));
        assertFalse(PlayLock.locked(true, false, false));
        assertTrue(PlayLock.locked(true, true, false));
        assertFalse(PlayLock.locked(false, true, true));
    }

    @Test
    void timesShowAsClockAndCountdown() {
        ZoneId brussels = ZoneId.of("Europe/Brussels");
        assertEquals("14:00", EventFormat.clock(Instant.parse("2026-12-15T13:00:00Z"), brussels));
        assertEquals("12:40", EventFormat.countdown(Duration.ofSeconds(760)));
        assertEquals("60:00", EventFormat.countdown(Duration.ofHours(1)));
        assertEquals("0:05", EventFormat.countdown(Duration.ofMillis(4200)));
        assertEquals("0:00", EventFormat.countdown(Duration.ofSeconds(-3)));
    }
}
