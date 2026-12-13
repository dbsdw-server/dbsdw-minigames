package be.dbsdw.minigames.event.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.event.rules.EventAction.BreakStarted;
import be.dbsdw.minigames.event.rules.EventAction.OpenSurvival;
import be.dbsdw.minigames.event.rules.EventAction.Start;
import be.dbsdw.minigames.event.rules.RoundStarter.Result;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.Random;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** The machine and the round starter wired the way the plugin does it. */
class RoundFlowTest {
    private static final EventTimes TIMES = new EventTimes(at(13, 0, 0), at(14, 0, 0), at(14, 30, 0),
            Duration.ofMinutes(2), Duration.ofMinutes(5), 4, 16);

    private final EventState state = new EventState();
    private final EventMachine machine = new EventMachine(TIMES, state, new Random(1));
    private final List<EventAction> carried = new ArrayList<>();
    /** The result per group size; a start that ends at once calls matchOver before launch returns. */
    private Predicate<List<UUID>> busy = group -> false;
    private boolean endsAtOnce;
    private Instant now = at(14, 0, 0);
    private final RoundStarter starter = new RoundStarter((group, big) -> {
        if (busy.test(group)) {
            return Result.RETRY;
        }
        if (endsAtOnce) {
            carried.addAll(machine.matchOver(now));
        }
        return Result.STARTED;
    });

    private static Instant at(int hour, int minute, int second) {
        return LocalDateTime.of(2026, 12, 15, hour, minute, second).toInstant(ZoneOffset.ofHours(1));
    }

    private static List<UUID> ids(int n) {
        return IntStream.range(0, n).mapToObj(i -> new UUID(7, i)).toList();
    }

    /** What the plugin does with one list of actions. */
    private void perform(List<EventAction> actions) {
        for (EventAction action : actions) {
            carried.add(action);
            if (action instanceof Start s) {
                OptionalInt done = starter.begin(now, s.groups(), s.big());
                done.ifPresent(n -> perform(machine.started(now, n)));
            }
        }
    }

    private void openAndReachStart(List<UUID> players) {
        players.forEach(id -> state.join(id, id.toString()));
        machine.tick(at(13, 0, 0), List.of());
        perform(machine.tick(at(14, 0, 0), players));
    }

    @Test
    void aMatchThatEndsWhileItIsBeingStartedStillOpensSurvivalAndEndsTheRound() {
        endsAtOnce = true;
        openAndReachStart(ids(4));
        assertEquals(1, carried.stream().filter(OpenSurvival.class::isInstance).count());
        assertTrue(carried.stream().anyMatch(BreakStarted.class::isInstance));
        assertEquals(Phase.BREAK, state.phase());
        assertTrue(state.opened());
    }

    @Test
    void aGroupThatNeverStartsDoesNotKeepTheEventInPlayingForever() {
        busy = group -> true;
        openAndReachStart(ids(4));
        assertEquals(Phase.PLAYING, state.phase(), "the groups are being retried");
        for (int s = 1; s <= 60; s++) {
            now = at(14, 0, 0).plusSeconds(s);
            OptionalInt done = starter.tick(now);
            done.ifPresent(n -> perform(machine.started(now, n)));
        }
        assertEquals(Phase.BREAK, state.phase(), "after a minute the round is over with 0 matches");
        assertTrue(state.opened(), "survival opens although no match ever started");
        assertTrue(carried.stream().anyMatch(BreakStarted.class::isInstance));
    }

    @Test
    void oneGroupStartsAndEndsWhileAnotherIsRetriedAndTheRoundWaitsForBoth() {
        endsAtOnce = true;
        List<UUID> ids = ids(32);
        List<UUID> second = ids.subList(16, 32);
        // 32 players with 4 needed: two big matches of 16.
        busy = group -> group.get(0).equals(second.get(0)) && now.isBefore(at(14, 0, 20));
        openAndReachStart(ids);
        assertEquals(Phase.PLAYING, state.phase());
        assertEquals(1, carried.stream().filter(OpenSurvival.class::isInstance).count(), "the first match opened it");
        for (int s = 1; s <= 30 && starter.active(); s++) {
            now = at(14, 0, 0).plusSeconds(s);
            starter.tick(now).ifPresent(n -> perform(machine.started(now, n)));
        }
        assertEquals(Phase.BREAK, state.phase());
        assertEquals(1, carried.stream().filter(OpenSurvival.class::isInstance).count());
        assertEquals(1, carried.stream().filter(BreakStarted.class::isInstance).count());
    }
}
