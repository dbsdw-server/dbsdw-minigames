package be.dbsdw.minigames.bridge.gate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.bridge.gate.NoticePlanner.Notice;
import be.dbsdw.minigames.travel.EventStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransferAndNoticeTest {
    private static final Instant T = Instant.parse("2026-12-15T13:00:00Z");
    private static final UUID A = new UUID(1, 1);
    private static final UUID B = new UUID(1, 2);
    private static final UUID C = new UUID(1, 3);

    private static EventStatus status(String phase, Instant next, boolean will, List<UUID> queue) {
        return new EventStatus(phase, next, will, true, queue.size(), 16, queue);
    }

    private static Map<UUID, String> here(UUID... ids) {
        Map<UUID, String> map = new LinkedHashMap<>();
        for (UUID id : ids) {
            map.put(id, "10.0.0." + (id.getLeastSignificantBits() % 200));
        }
        return map;
    }

    // TransferPlan

    @Test
    void queuedPlayersAreMovedFromTwoMinutesBeforeTheStartUntilTheStart() {
        TransferPlan plan = new TransferPlan();
        Instant start = T.plus(Duration.ofMinutes(10));
        EventStatus status = status("BREAK", start, true, List.of(A, B, C));
        assertEquals(List.of(), plan.due(status, start.minusSeconds(121), here(A, B)));
        assertEquals(List.of(A, B), plan.due(status, start.minusSeconds(120), here(A, B)), "in queue order, only those here");
        assertEquals(List.of(), plan.due(status, start, here(A, B)), "never after the start");
    }

    @Test
    void aBusyIpStartsTheLineEarlier() {
        TransferPlan plan = new TransferPlan();
        Instant start = T.plus(Duration.ofMinutes(10));
        List<UUID> crowd = new java.util.ArrayList<>();
        Map<UUID, String> sameIp = new LinkedHashMap<>();
        for (int i = 0; i < 30; i++) {
            UUID id = new UUID(5, i);
            crowd.add(id);
            sameIp.put(id, "192.168.1.1");
        }
        EventStatus status = status("BREAK", start, true, crowd);
        // 30 players on one IP: 5 s each plus 20 s slack is 170 s.
        assertEquals(List.of(), plan.due(status, start.minusSeconds(171), sameIp));
        assertEquals(30, plan.due(status, start.minusSeconds(170), sameIp).size());
    }

    @Test
    void aPlayerHandedOutIsNotOfferedAgainButOneWhoCouldNotGoIsOfferedEveryCall() {
        TransferPlan plan = new TransferPlan();
        Instant start = T.plus(Duration.ofMinutes(10));
        EventStatus status = status("BREAK", start, true, List.of(A, B));
        Instant now = start.minusSeconds(100);
        assertEquals(List.of(A, B), plan.due(status, now, here(A, B)));
        plan.handed(A);
        assertEquals(List.of(B), plan.due(status, now.plusSeconds(5), here(A, B)), "B was in combat: asked again");
        plan.again(A);
        assertEquals(List.of(A, B), plan.due(status, now.plusSeconds(10), here(A, B)));
    }

    @Test
    void aNewStartForgetsWhoWasHandedOut() {
        TransferPlan plan = new TransferPlan();
        Instant first = T.plus(Duration.ofMinutes(10));
        plan.due(status("BREAK", first, true, List.of(A)), first.minusSeconds(60), here(A));
        plan.handed(A);
        Instant second = first.plus(Duration.ofMinutes(20));
        assertEquals(List.of(A), plan.due(status("BREAK", second, true, List.of(A)), second.minusSeconds(60), here(A)));
    }

    @Test
    void nobodyIsMovedWhenTheRoundWillNotStart() {
        TransferPlan plan = new TransferPlan();
        Instant start = T.plus(Duration.ofMinutes(10));
        assertEquals(List.of(), plan.due(status("BREAK", start, false, List.of(A)), start.minusSeconds(30), here(A)));
        assertEquals(List.of(), plan.due(status("PLAYING", null, true, List.of(A)), start, here(A)));
    }

    // NoticePlanner

    @Test
    void theQueueOpeningIsToldOnceWhenTheStatusLeavesBefore() {
        NoticePlanner planner = new NoticePlanner();
        assertEquals(List.of(), planner.update(Optional.of(status("BEFORE", null, false, List.of())), T));
        assertEquals(List.of(new Notice.QueueOpened()),
                planner.update(Optional.of(status("SIGNUP", T.plus(Duration.ofHours(1)), false, List.of())), T));
        assertEquals(List.of(),
                planner.update(Optional.of(status("SIGNUP", T.plus(Duration.ofHours(1)), false, List.of())), T));
    }

    @Test
    void aFreshPlannerDoesNotRepeatOldNews() {
        NoticePlanner planner = new NoticePlanner();
        assertEquals(List.of(), planner.update(Optional.of(status("SIGNUP", T.plus(Duration.ofHours(1)), false,
                List.of())), T));
    }

    @Test
    void theEventEndingIsToldToThoseWhoWereQueued() {
        NoticePlanner planner = new NoticePlanner();
        planner.update(Optional.of(status("BREAK", T.plusSeconds(3600), false, List.of(A, B))), T);
        assertEquals(List.of(new Notice.EventOver(List.of(A, B))),
                planner.update(Optional.of(status("ENDED", null, false, List.of())), T.plusSeconds(5)));
        assertEquals(List.of(), planner.update(Optional.of(status("ENDED", null, false, List.of())), T.plusSeconds(10)));
    }

    @Test
    void remindersComeOnceEachAndOnlyForAStartThatWillHappen() {
        NoticePlanner planner = new NoticePlanner();
        Instant start = T.plus(Duration.ofMinutes(30));
        EventStatus status = status("BREAK", start, true, List.of(A));
        assertEquals(List.of(), planner.update(Optional.of(status), start.minusSeconds(601)));
        assertEquals(List.of(new Notice.Reminder(10, start)), planner.update(Optional.of(status), start.minusSeconds(600)));
        assertEquals(List.of(), planner.update(Optional.of(status), start.minusSeconds(599)));
        assertEquals(List.of(new Notice.Reminder(5, start)), planner.update(Optional.of(status), start.minusSeconds(300)));
        assertEquals(List.of(new Notice.Reminder(2, start)), planner.update(Optional.of(status), start.minusSeconds(120)));
        assertEquals(List.of(), planner.update(Optional.of(status), start.minusSeconds(60)));
        // A round that will not start is not announced.
        NoticePlanner quiet = new NoticePlanner();
        assertEquals(List.of(), quiet.update(Optional.of(status("BREAK", start, false, List.of(A))), start.minusSeconds(300)));
    }

    @Test
    void aLateFirstLookSendsOnlyTheClosestReminder() {
        NoticePlanner planner = new NoticePlanner();
        Instant start = T.plus(Duration.ofMinutes(30));
        assertEquals(List.of(new Notice.Reminder(2, start)),
                planner.update(Optional.of(status("BREAK", start, true, List.of(A))), start.minusSeconds(100)));
    }

    @Test
    void aStatusThatCannotBeReadChangesNothing() {
        NoticePlanner planner = new NoticePlanner();
        planner.update(Optional.of(status("BEFORE", null, false, List.of())), T);
        assertEquals(List.of(), planner.update(Optional.empty(), T.plusSeconds(5)));
        assertTrue(planner.last().isPresent());
        assertFalse(planner.update(Optional.of(status("SIGNUP", T.plusSeconds(3600), false, List.of())), T.plusSeconds(10)).isEmpty());
    }
}
