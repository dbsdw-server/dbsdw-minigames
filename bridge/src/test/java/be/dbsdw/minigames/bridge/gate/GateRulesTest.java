package be.dbsdw.minigames.bridge.gate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.travel.EventStatus;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GateRulesTest {
    private static final Instant OPENS = at(13, 0, 0);
    private static final Instant LATEST = at(15, 0, 0);

    private static Instant at(int hour, int minute, int second) {
        return LocalDateTime.of(2026, 12, 15, hour, minute, second).toInstant(ZoneOffset.ofHours(1));
    }

    private static Optional<EventStatus> status(boolean opened) {
        return Optional.of(new EventStatus("PLAYING", null, false, opened, 3, 16, List.of()));
    }

    private static GateState next(GateState now, Instant time, Optional<EventStatus> status) {
        return GateRules.next(now, time, OPENS, LATEST, status);
    }

    @Test
    void closedStaysClosedUntilThirteenAndThenTheEventStarts() {
        assertEquals(GateState.CLOSED, next(GateState.CLOSED, at(12, 59, 59), Optional.empty()));
        assertEquals(GateState.EVENT, next(GateState.CLOSED, at(13, 0, 0), Optional.empty()));
    }

    @Test
    void theEventOpensWhenTheFirstMatchIsOver() {
        assertEquals(GateState.EVENT, next(GateState.EVENT, at(14, 0, 0), status(false)));
        assertEquals(GateState.OPEN, next(GateState.EVENT, at(14, 20, 0), status(true)));
    }

    @Test
    void survivalOpensAtThreeOnItsOwnClockWithMinigamesDownAndWithoutAnyStatus() {
        assertEquals(GateState.EVENT, next(GateState.EVENT, at(14, 59, 59), Optional.empty()));
        assertEquals(GateState.OPEN, next(GateState.EVENT, at(15, 0, 0), Optional.empty()));
    }

    @Test
    void closedAtThreeIsOpenAtOnce() {
        assertEquals(GateState.OPEN, next(GateState.CLOSED, at(15, 0, 0), Optional.empty()));
        assertEquals(GateState.OPEN, next(GateState.CLOSED, at(16, 30, 0), status(false)));
    }

    @Test
    void openNeverChangesWhateverTheTimeOrStatus() {
        assertEquals(GateState.OPEN, next(GateState.OPEN, at(9, 0, 0), Optional.empty()));
        assertEquals(GateState.OPEN, next(GateState.OPEN, at(14, 0, 0), status(false)));
    }

    @Test
    void anOpenedStatusBeforeTheOpeningTimeDoesNotOpenSurvival() {
        assertEquals(GateState.CLOSED, next(GateState.CLOSED, at(12, 0, 0), status(true)));
        assertEquals(GateState.OPEN, next(GateState.CLOSED, at(13, 0, 0), status(true)));
    }

    @Test
    void threeTransfersInFiveMinutesStopTheFourth() {
        Instant now = at(14, 0, 0);
        List<Instant> two = List.of(now.minusSeconds(100), now.minusSeconds(50));
        List<Instant> three = List.of(now.minusSeconds(200), now.minusSeconds(100), now.minusSeconds(50));
        assertTrue(GateRules.mayTransfer(List.of(), now));
        assertTrue(GateRules.mayTransfer(two, now));
        assertFalse(GateRules.mayTransfer(three, now));
    }

    @Test
    void theOldestTransferDropsOutAfterFiveMinutes() {
        Instant now = at(14, 0, 0);
        assertTrue(GateRules.mayTransfer(
                List.of(now.minusSeconds(301), now.minusSeconds(100), now.minusSeconds(50)), now));
        assertFalse(GateRules.mayTransfer(
                List.of(now.minusSeconds(299), now.minusSeconds(100), now.minusSeconds(50)), now));
    }

    @Test
    void theHistoryCountsPerPlayer() {
        TransferHistory history = new TransferHistory();
        java.util.UUID a = new java.util.UUID(1, 1);
        java.util.UUID b = new java.util.UUID(1, 2);
        Instant now = at(14, 0, 0);
        for (int i = 0; i < 3; i++) {
            history.record(a, now.minusSeconds(60L * i));
        }
        assertFalse(history.allowed(a, now));
        assertTrue(history.allowed(b, now));
        assertTrue(history.allowed(a, now.plusSeconds(400)), "forgiven after five minutes");
    }
}
