package be.dbsdw.minigames.event.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.event.rules.EventAction.BreakStarted;
import be.dbsdw.minigames.event.rules.EventAction.Ended;
import be.dbsdw.minigames.event.rules.EventAction.Extended;
import be.dbsdw.minigames.event.rules.EventAction.OpenSurvival;
import be.dbsdw.minigames.event.rules.EventAction.QueueOpened;
import be.dbsdw.minigames.event.rules.EventAction.Reminder;
import be.dbsdw.minigames.event.rules.EventAction.Start;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class EventMachineTest {
    private static final EventTimes TIMES = new EventTimes(at(13, 0, 0), at(14, 0, 0), at(14, 30, 0),
            Duration.ofMinutes(2), Duration.ofMinutes(5), 16, 16);

    private final EventState state = new EventState();
    private final EventMachine machine = new EventMachine(TIMES, state, new Random(1));

    /** 15 December 2026 in Brussels (UTC+1). */
    private static Instant at(int hour, int minute, int second) {
        return LocalDateTime.of(2026, 12, 15, hour, minute, second).toInstant(ZoneOffset.ofHours(1));
    }

    private static List<UUID> ids(int n) {
        return IntStream.range(0, n).mapToObj(i -> new UUID(7, i)).toList();
    }

    private void queue(List<UUID> players) {
        players.forEach(id -> state.join(id, id.toString()));
    }

    /** Opens the signup at 13:00 and returns the machine ready for 14:00. */
    private void signup() {
        assertEquals(List.of(new QueueOpened()), machine.tick(at(13, 0, 0), List.of()));
    }

    private static Start start(List<EventAction> actions) {
        return actions.stream().filter(Start.class::isInstance).map(Start.class::cast).findFirst().orElseThrow();
    }

    private static List<Integer> sizes(Start start) {
        return start.groups().stream().map(List::size).toList();
    }

    @Test
    void nothingHappensBeforeThirteenAndTheQueueOpensAtThirteen() {
        assertEquals(List.of(), machine.tick(at(12, 59, 59), List.of()));
        assertEquals(Phase.BEFORE, state.phase());
        assertEquals(List.of(new QueueOpened()), machine.tick(at(13, 0, 0), List.of()));
        assertEquals(Phase.SIGNUP, state.phase());
        assertEquals(at(14, 0, 0), state.nextStart());
    }

    @Test
    void remindersComeTenFiveAndTwoMinutesBeforeTheStartEachOnce() {
        signup();
        assertEquals(List.of(), machine.tick(at(13, 49, 59), List.of()));
        assertEquals(List.of(new Reminder(10)), machine.tick(at(13, 50, 0), List.of()));
        assertEquals(List.of(), machine.tick(at(13, 50, 0), List.of()), "the same moment twice");
        assertEquals(List.of(), machine.tick(at(13, 54, 0), List.of()));
        assertEquals(List.of(new Reminder(5)), machine.tick(at(13, 55, 0), List.of()));
        assertEquals(List.of(new Reminder(2)), machine.tick(at(13, 58, 0), List.of()));
        assertEquals(List.of(), machine.tick(at(13, 59, 0), List.of()));
    }

    @Test
    void aLateTickSendsOnlyTheClosestReminder() {
        signup();
        assertEquals(List.of(new Reminder(5)), machine.tick(at(13, 57, 0), List.of()));
        assertEquals(List.of(new Reminder(2)), machine.tick(at(13, 58, 0), List.of()));
    }

    @Test
    void sixteenAtTheStartPlayTheBigMatch() {
        signup();
        List<UUID> players = ids(16);
        queue(players);
        List<EventAction> actions = machine.tick(at(14, 0, 0), players);
        assertEquals(List.of(new Start(List.of(players), true)), actions);
        assertEquals(Phase.PLAYING, state.phase());
        assertEquals(1, state.round());
        assertEquals(List.of(), machine.tick(at(14, 0, 0), players), "the same moment twice");
    }

    @Test
    void fifteenAtTheStartWaitUntilHalfPastTwo() {
        signup();
        assertEquals(List.of(new Extended(at(14, 30, 0))), machine.tick(at(14, 0, 0), ids(15)));
        assertEquals(Phase.WAITING, state.phase());
        assertNull(state.nextStart());
    }

    @Test
    void sixteenWhileWaitingStartAWarningThatEndsInTheMatch() {
        signup();
        machine.tick(at(14, 0, 0), ids(15));
        assertEquals(List.of(new Reminder(2)), machine.tick(at(14, 10, 0), ids(16)));
        assertEquals(at(14, 12, 0), state.nextStart());
        assertEquals(List.of(), machine.tick(at(14, 11, 0), ids(16)));
        assertEquals(List.of(new Start(List.of(ids(16)), true)), machine.tick(at(14, 12, 0), ids(16)));
    }

    @Test
    void ifTheWarningEndsWithFifteenItIsBackToWaiting() {
        signup();
        machine.tick(at(14, 0, 0), ids(15));
        machine.tick(at(14, 10, 0), ids(16));
        assertEquals(List.of(), machine.tick(at(14, 12, 0), ids(15)));
        assertEquals(Phase.WAITING, state.phase());
        assertNull(state.nextStart());
        assertEquals(List.of(new Reminder(2)), machine.tick(at(14, 15, 0), ids(16)), "a new warning");
        assertEquals(at(14, 17, 0), state.nextStart());
    }

    @Test
    void aWarningRunningAtTheDeadlineMayPassIt() {
        signup();
        machine.tick(at(14, 0, 0), ids(15));
        assertEquals(List.of(new Reminder(2)), machine.tick(at(14, 29, 0), ids(16)));
        assertEquals(at(14, 31, 0), state.nextStart());
        assertEquals(List.of(), machine.tick(at(14, 30, 0), ids(16)));
        assertEquals(List.of(new Start(List.of(ids(16)), true)), machine.tick(at(14, 31, 0), ids(16)));
    }

    @Test
    void aWarningThatEndsAfterTheDeadlineWithFifteenSpreadsTheSmallMatches() {
        signup();
        machine.tick(at(14, 0, 0), ids(15));
        machine.tick(at(14, 29, 0), ids(16));
        Start start = start(machine.tick(at(14, 31, 0), ids(15)));
        assertFalse(start.big());
        assertEquals(List.of(6, 5, 4), sizes(start));
    }

    @Test
    void atTheDeadlineNineAreSpreadOverTwoSmallMatches() {
        signup();
        machine.tick(at(14, 0, 0), ids(9));
        assertEquals(List.of(), machine.tick(at(14, 29, 59), ids(9)));
        List<UUID> players = ids(9);
        Start start = start(machine.tick(at(14, 30, 0), players));
        assertFalse(start.big());
        assertEquals(List.of(5, 4), sizes(start));
        assertEquals(new HashSet<>(players), new HashSet<>(start.groups().stream().flatMap(List::stream).toList()));
    }

    @Test
    void smallGroupsAreCutInRandomOrderFromTheSeed() {
        List<UUID> players = ids(9);
        List<List<UUID>> orders = new ArrayList<>();
        for (long seed : new long[] {1, 2}) {
            EventState s = new EventState();
            EventMachine m = new EventMachine(TIMES, s, new Random(seed));
            m.tick(at(14, 0, 0), List.of());
            orders.add(start(m.tick(at(14, 30, 0), players)).groups().getFirst());
        }
        assertFalse(orders.get(0).equals(players.subList(0, 5)) && orders.get(1).equals(players.subList(0, 5)),
                "not simply the first five both times");
        EventMachine again = new EventMachine(TIMES, new EventState(), new Random(1));
        again.tick(at(14, 0, 0), List.of());
        assertEquals(orders.get(0), start(again.tick(at(14, 30, 0), players)).groups().getFirst());
    }

    @Test
    void oneOrNobodyAtTheDeadlineOpensSurvivalAndEndsTheEvent() {
        signup();
        queue(ids(1));
        machine.tick(at(14, 0, 0), ids(1));
        assertEquals(List.of(new OpenSurvival(), new Ended()), machine.tick(at(14, 30, 0), ids(1)));
        assertEquals(Phase.ENDED, state.phase());
        assertTrue(state.opened());
        assertEquals(List.of(), state.queue());
        assertEquals(ids(1), machine.endedQueue());
        assertEquals(List.of(), machine.tick(at(14, 31, 0), ids(1)));
    }

    @Test
    void theFirstMatchOverOpensSurvivalOnceAndTheLastStartsTheBreak() {
        signup();
        machine.tick(at(14, 0, 0), ids(32));
        assertEquals(List.of(), machine.started(at(14, 0, 1), 3));
        assertEquals(List.of(new OpenSurvival()), machine.matchOver(at(14, 15, 0)));
        assertEquals(List.of(), machine.matchOver(at(14, 16, 0)));
        assertEquals(List.of(new BreakStarted(at(14, 22, 0))), machine.matchOver(at(14, 17, 0)));
        assertEquals(Phase.BREAK, state.phase());
        assertEquals(at(14, 22, 0), state.nextStart());
    }

    @Test
    void aMatchThatEndsWhileTheOthersAreStartingIsCounted() {
        signup();
        machine.tick(at(14, 0, 0), ids(32));
        // A game fails at start: its end comes before the glue knows how many matches started.
        assertEquals(List.of(new OpenSurvival()), machine.matchOver(at(14, 0, 1)));
        assertEquals(Phase.PLAYING, state.phase(), "the round is not over yet");
        assertEquals(List.of(), machine.started(at(14, 0, 1), 2));
        assertEquals(Phase.PLAYING, state.phase());
        assertEquals(List.of(new BreakStarted(at(14, 20, 1))), machine.matchOver(at(14, 15, 1)));
    }

    @Test
    void everyMatchEndingBeforeStartedEndsTheRoundAtStarted() {
        signup();
        machine.tick(at(14, 0, 0), ids(32));
        machine.matchOver(at(14, 0, 1));
        assertEquals(List.of(), machine.matchOver(at(14, 0, 1)));
        assertEquals(List.of(new BreakStarted(at(14, 5, 1))), machine.started(at(14, 0, 1), 2));
        assertEquals(Phase.BREAK, state.phase());
    }

    @Test
    void noMatchStartedAtAllIsARoundThatIsOverAndStillOpensSurvival() {
        signup();
        machine.tick(at(14, 0, 0), ids(16));
        assertEquals(List.of(new OpenSurvival(), new BreakStarted(at(14, 5, 0))), machine.started(at(14, 0, 0), 0));
        assertTrue(state.opened());
    }

    @Test
    void aLaterRoundNeverOpensSurvivalAgain() {
        signup();
        machine.tick(at(14, 0, 0), ids(16));
        machine.started(at(14, 0, 1), 1);
        machine.matchOver(at(14, 15, 0));
        Start next = start(machine.tick(at(14, 20, 0), ids(16)));
        assertEquals(2, state.round());
        assertTrue(next.big());
        machine.started(at(14, 20, 1), 1);
        assertEquals(List.of(new BreakStarted(at(14, 40, 0))), machine.matchOver(at(14, 35, 0)));
    }

    @Test
    void aMatchOverOutsideAPlayingRoundIsIgnored() {
        assertEquals(List.of(), machine.matchOver(at(14, 0, 0)));
        assertFalse(state.opened());
    }

    @Test
    void afterTheBreakSixteenStartTheNextRoundAndFifteenEndTheEvent() {
        signup();
        machine.tick(at(14, 0, 0), ids(16));
        machine.started(at(14, 0, 1), 1);
        machine.matchOver(at(14, 15, 0));
        assertEquals(List.of(new Reminder(2)), machine.tick(at(14, 19, 59), ids(16)), "the missed 5 is dropped");
        assertEquals(List.of(new Start(List.of(ids(16)), true)), machine.tick(at(14, 20, 0), ids(16)));

        EventState other = new EventState();
        EventMachine second = new EventMachine(TIMES, other, new Random(1));
        second.tick(at(14, 0, 0), ids(16));
        second.started(at(14, 0, 1), 1);
        second.matchOver(at(14, 15, 0));
        other.join(new UUID(1, 1), "x");
        assertEquals(List.of(new Ended()), second.tick(at(14, 20, 0), ids(15)));
        assertEquals(List.of(), other.queue());
        assertEquals(List.of(new UUID(1, 1)), second.endedQueue());
    }

    @Test
    void remindersAlsoRunInTheBreakButNotForMomentsAlreadyPast() {
        signup();
        machine.tick(at(14, 0, 0), ids(16));
        machine.started(at(14, 0, 1), 1);
        machine.matchOver(at(14, 15, 0));
        assertEquals(List.of(new Reminder(5)), machine.tick(at(14, 15, 0), ids(16)));
        assertEquals(List.of(), machine.tick(at(14, 17, 0), ids(16)));
        assertEquals(List.of(new Reminder(2)), machine.tick(at(14, 18, 0), ids(16)));
    }

    @Test
    void aQueuedPlayerWhoDoesNotCountIsInNoGroupAndKeepsTheirPlace() {
        signup();
        List<UUID> queued = ids(18);
        queue(queued);
        List<UUID> counting = new ArrayList<>(queued);
        UUID away = counting.remove(3);
        Start start = start(machine.tick(at(14, 0, 0), counting));
        assertEquals(List.of(17), sizes(start));
        assertFalse(start.groups().getFirst().contains(away));
        assertEquals(queued, state.queue());
        assertEquals(3, state.queue().indexOf(away));
    }

    @Test
    void withMoreThanCanBePlacedTheFirstInQueueOrderPlay() {
        signup();
        List<UUID> players = ids(70);
        Start start = start(machine.tick(at(14, 0, 0), players));
        assertEquals(List.of(32, 32), sizes(start));
        assertEquals(players.subList(0, 32), start.groups().get(0));
        assertEquals(players.subList(32, 64), start.groups().get(1));
    }

    @Test
    void aFirstTickAtTenPastTwoWithThreeLandsInWaiting() {
        assertEquals(List.of(new QueueOpened(), new Extended(at(14, 30, 0))), machine.tick(at(14, 10, 0), ids(3)));
        assertEquals(Phase.WAITING, state.phase());
    }

    @Test
    void aFirstTickAtTwentyToThreeWithTenStartsSmallMatchesAtOnce() {
        List<EventAction> actions = machine.tick(at(14, 40, 0), ids(10));
        assertEquals(List.of(new QueueOpened()), actions.subList(0, 1));
        Start start = start(actions);
        assertFalse(start.big());
        assertEquals(List.of(6, 4), sizes(start));
        assertEquals(Phase.PLAYING, state.phase());
    }

    @Test
    void aFirstTickAtTwentyToThreeWithNobodyOpensSurvivalAndEnds() {
        assertEquals(List.of(new QueueOpened(), new OpenSurvival(), new Ended()), machine.tick(at(14, 40, 0), List.of()));
    }

    @Test
    void aRestoredRunningRoundIsPlayedAgainThreeMinutesLaterInTheSameRound() {
        signup();
        queue(ids(16));
        machine.tick(at(14, 0, 0), ids(16));
        machine.started(at(14, 0, 1), 1);
        EventState loaded = EventState.load(state.save());
        EventMachine after = new EventMachine(TIMES, loaded, new Random(1));
        assertEquals(List.of(), after.restored(at(14, 10, 0)));
        assertEquals(1, loaded.round());
        assertEquals(at(14, 13, 0), loaded.nextStart());
        assertEquals(ids(16), loaded.queue());
        assertEquals(List.of(), after.tick(at(14, 10, 30), ids(16)));
        assertEquals(List.of(new Reminder(2)), after.tick(at(14, 11, 0), ids(16)));
        assertEquals(List.of(), after.tick(at(14, 12, 59), ids(16)));
        assertEquals(List.of(new Start(List.of(ids(16)), true)), after.tick(at(14, 13, 0), ids(16)));
        assertEquals(1, loaded.round(), "the same round, so the same map");
    }

    @Test
    void aRestoredFirstRoundWithTooFewWaitsForTheDeadlineThenPlaysSmall() {
        signup();
        machine.tick(at(14, 0, 0), ids(16));
        machine.started(at(14, 0, 1), 1);
        EventMachine after = new EventMachine(TIMES, EventState.load(state.save()), new Random(1));
        after.restored(at(14, 5, 0));
        assertEquals(List.of(), after.tick(at(14, 8, 0), ids(3)), "before the deadline: waiting for more");
        Start small = start(after.tick(at(14, 30, 0), ids(3)));
        assertFalse(small.big());
        assertEquals(List.of(3), sizes(small));
    }

    @Test
    void aRestoredCountdownThatPassedWhileDownGetsThreeMoreMinutes() {
        signup();
        machine.tick(at(14, 0, 0), ids(15));
        machine.tick(at(14, 10, 0), ids(16));
        EventState loaded = EventState.load(state.save());
        EventMachine after = new EventMachine(TIMES, loaded, new Random(1));
        assertEquals(List.of(), after.restored(at(14, 20, 0)));
        assertEquals(at(14, 23, 0), loaded.nextStart());
    }

    @Test
    void saveThenLoadGivesTheSameState() {
        signup();
        queue(ids(5));
        machine.tick(at(14, 0, 0), ids(5));
        EventState back = EventState.load(state.save());
        assertEquals(state.phase(), back.phase());
        assertEquals(state.round(), back.round());
        assertEquals(state.opened(), back.opened());
        assertEquals(state.queue(), back.queue());
        assertEquals(state.nextStart(), back.nextStart());
        assertEquals(state.name(ids(5).get(2)), back.name(ids(5).get(2)));
    }

    @Test
    void forceStartNeedsTwoAndWorksInAnyPhaseButPlaying() {
        assertEquals(List.of(), machine.forceStart(at(12, 0, 0), ids(1)));
        Start small = start(machine.forceStart(at(12, 0, 0), ids(5)));
        assertFalse(small.big());
        assertEquals(List.of(5), sizes(small));
        assertEquals(Phase.PLAYING, state.phase());
        assertEquals(List.of(), machine.forceStart(at(12, 1, 0), ids(16)), "not while playing");

        EventState other = new EventState();
        EventMachine m = new EventMachine(TIMES, other, new Random(1));
        m.tick(at(14, 0, 0), ids(3));
        Start big = start(m.forceStart(at(14, 1, 0), ids(16)));
        assertTrue(big.big());
        assertEquals(1, other.round());
    }

    @Test
    void stopOpensSurvivalFirstWhenItWasNotOpenedAndOnlyOnce() {
        signup();
        queue(ids(3));
        assertEquals(List.of(new OpenSurvival(), new Ended()), machine.stop());
        assertEquals(Phase.ENDED, state.phase());
        assertEquals(List.of(), state.queue());
        assertEquals(List.of(), machine.stop());
    }

    @Test
    void stopAfterTheOpeningOnlyEnds() {
        signup();
        machine.tick(at(14, 0, 0), ids(16));
        machine.started(at(14, 0, 1), 1);
        machine.matchOver(at(14, 15, 0));
        assertEquals(List.of(new Ended()), machine.stop());
    }

    @Test
    void theEventTimesRefuseNonsense() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new EventTimes(at(14, 0, 0),
                at(13, 0, 0), at(14, 30, 0), Duration.ofMinutes(2), Duration.ofMinutes(5), 16, 16));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new EventTimes(at(13, 0, 0),
                at(14, 0, 0), at(14, 30, 0), Duration.ofMinutes(2), Duration.ofMinutes(5), 1, 16));
    }

    @Test
    void survivalOpensByTheClockOnceAndNotAgainAfterTheMatch() {
        EventState state = new EventState();
        EventMachine machine = new EventMachine(TIMES, state);
        assertEquals(List.of(new EventAction.OpenSurvival()), machine.openSurvival());
        assertTrue(state.opened());
        assertEquals(List.of(), machine.openSurvival());
    }

    /** 16 at 14:00, 12 from 14:15 while nobody has played yet. */
    private static final EventTimes LOWERED = new EventTimes(at(13, 0, 0), at(14, 0, 0), at(14, 30, 0),
            Duration.ofMinutes(2), Duration.ofMinutes(5), 16, 16, Duration.ofMinutes(15), 12);

    private final EventMachine lowered = new EventMachine(LOWERED, state, new Random(1));

    private void loweredWaiting(int players) {
        lowered.tick(at(13, 0, 0), List.of());
        lowered.tick(at(14, 0, 0), ids(players));
        assertEquals(Phase.WAITING, state.phase());
    }

    @Test
    void twelveAreNotEnoughBeforeAQuarterPast() {
        loweredWaiting(12);
        assertEquals(List.of(), lowered.tick(at(14, 14, 59), ids(12)));
        assertEquals(null, state.nextStart());
        assertEquals(16, lowered.needed(at(14, 14, 59)));
    }

    @Test
    void fromAQuarterPastTwelveStartOneBigMatchAfterTheWarning() {
        loweredWaiting(12);
        assertEquals(List.of(new EventAction.Lowered(12, at(14, 30, 0)), new EventAction.Reminder(2)),
                lowered.tick(at(14, 15, 0), ids(12)));
        assertEquals(at(14, 17, 0), state.nextStart());
        Start start = start(lowered.tick(at(14, 17, 0), ids(12)));
        assertTrue(start.big());
        assertEquals(List.of(12), sizes(start));
    }

    @Test
    void theLoweringIsToldOnceAndLaterPlayersStillStartTheBigMatch() {
        loweredWaiting(8);
        assertEquals(List.of(new EventAction.Lowered(12, at(14, 30, 0))), lowered.tick(at(14, 15, 0), ids(8)));
        assertEquals(List.of(), lowered.tick(at(14, 15, 1), ids(8)));
        lowered.tick(at(14, 25, 0), ids(13));
        assertEquals(at(14, 27, 0), state.nextStart());
        assertEquals(List.of(13), sizes(start(lowered.tick(at(14, 27, 0), ids(13)))));
    }

    @Test
    void underTwelveAtTheDeadlineIsSmallMatches() {
        loweredWaiting(6);
        lowered.tick(at(14, 15, 0), ids(6));
        Start start = start(lowered.tick(at(14, 30, 0), ids(6)));
        assertEquals(false, start.big());
        assertEquals(List.of(6), sizes(start));
    }

    @Test
    void elevenAtTheDeadlineIsSmallAndTwelveIsBig() {
        loweredWaiting(11);
        lowered.tick(at(14, 15, 0), ids(11));
        lowered.tick(at(14, 29, 59), ids(11));
        assertEquals(List.of(new EventAction.Reminder(2)), lowered.tick(at(14, 30, 0), ids(12)));
        assertEquals(false, start(lowered.tick(at(14, 32, 0), ids(11))).big());
    }

    @Test
    void manyPlayersAfterTheLoweringStayInOneMatchAsBefore() {
        loweredWaiting(8);
        lowered.tick(at(14, 16, 0), ids(24));
        assertEquals(List.of(24), sizes(start(lowered.tick(at(14, 18, 0), ids(24)))));
    }

    @Test
    void laterRoundsNeedTheFullNumberAgain() {
        loweredWaiting(12);
        lowered.tick(at(14, 15, 0), ids(12));
        lowered.tick(at(14, 17, 0), ids(12));
        lowered.started(at(14, 17, 1), 1);
        lowered.matchOver(at(14, 32, 0));
        assertEquals(16, lowered.needed(at(14, 37, 0)));
        assertTrue(lowered.tick(at(14, 37, 0), ids(12)).contains(new Ended()));
    }

    @Test
    void theLoweredNumberMustFit() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new EventTimes(at(13, 0, 0),
                at(14, 0, 0), at(14, 30, 0), Duration.ofMinutes(2), Duration.ofMinutes(5), 16, 16,
                Duration.ofMinutes(15), 17));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new EventTimes(at(13, 0, 0),
                at(14, 0, 0), at(14, 30, 0), Duration.ofMinutes(2), Duration.ofMinutes(5), 16, 16,
                Duration.ofMinutes(15), 1));
    }

    @Test
    void staffCanDelayTheFirstStart() {
        signup();
        queue(ids(16));
        assertTrue(machine.delay(at(13, 50, 0), Duration.ofMinutes(10)));
        assertEquals(at(14, 10, 0), state.nextStart());
        assertTrue(machine.tick(at(14, 0, 0), ids(16)).stream().noneMatch(Start.class::isInstance));
        assertEquals(Phase.SIGNUP, state.phase());
        assertEquals(List.of(16), sizes(start(machine.tick(at(14, 10, 0), ids(16)))));
        assertFalse(machine.delay(at(14, 11, 0), Duration.ofMinutes(5)), "nothing planned while playing");
    }

    @Test
    void delayNeverMovesAStartIntoThePast() {
        signup();
        assertTrue(machine.delay(at(13, 30, 0), Duration.ofHours(-2)));
        assertEquals(at(13, 30, 0), state.nextStart());
    }
}
