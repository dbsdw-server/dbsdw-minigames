package be.dbsdw.minigames.event.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.event.rules.RoundStarter.Result;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RoundStarterTest {
    private static final Instant T0 = Instant.parse("2026-12-15T13:00:00Z");
    private static final List<UUID> A = List.of(new UUID(1, 1), new UUID(1, 2));
    private static final List<UUID> B = List.of(new UUID(2, 1), new UUID(2, 2));

    /** Results per group, in order of the calls; the last one repeats. */
    private final Map<List<UUID>, List<Result>> script = new HashMap<>();
    private final List<List<UUID>> calls = new ArrayList<>();
    private final List<Boolean> bigs = new ArrayList<>();
    private final RoundStarter starter = new RoundStarter((group, big) -> {
        calls.add(group);
        bigs.add(big);
        List<Result> results = script.getOrDefault(group, List.of(Result.STARTED));
        int seen = (int) calls.stream().filter(group::equals).count();
        return results.get(Math.min(seen, results.size()) - 1);
    });

    @Test
    void everyGroupStartsAtOnceAndTheCountComesBack() {
        assertEquals(OptionalInt.of(2), starter.begin(T0, List.of(A, B), true));
        assertFalse(starter.active());
        assertEquals(List.of(true, true), bigs);
    }

    @Test
    void aBusyGroupIsTriedEveryTenSecondsAndTheRoundIsToldWhenItStarts() {
        script.put(B, List.of(Result.RETRY, Result.RETRY, Result.STARTED));
        assertEquals(OptionalInt.empty(), starter.begin(T0, List.of(A, B), false));
        assertTrue(starter.active());
        assertEquals(1, starter.pending());
        assertEquals(OptionalInt.empty(), starter.tick(T0.plusSeconds(9)));
        assertEquals(2, calls.size(), "no try before ten seconds");
        assertEquals(OptionalInt.empty(), starter.tick(T0.plusSeconds(10)));
        assertEquals(OptionalInt.of(2), starter.tick(T0.plusSeconds(20)));
        assertEquals(List.of(A, B, B, B), calls, "only the group left is tried again, never the one that started");
        assertFalse(starter.active());
    }

    @Test
    void aGroupThatNeverStartsIsDroppedAfterAMinuteSoTheRoundCanEnd() {
        script.put(B, List.of(Result.RETRY));
        starter.begin(T0, List.of(A, B), true);
        OptionalInt done = OptionalInt.empty();
        for (int s = 1; s <= 59; s++) {
            done = starter.tick(T0.plusSeconds(s));
            assertEquals(OptionalInt.empty(), done, "second " + s);
        }
        assertEquals(OptionalInt.of(1), starter.tick(T0.plusSeconds(60)), "the tries stop after a minute");
        assertFalse(starter.active());
        assertEquals(7, calls.stream().filter(B::equals).count(), "now and then every ten seconds for a minute");
        assertEquals(OptionalInt.empty(), starter.tick(T0.plusSeconds(70)));
    }

    @Test
    void whenNothingEverStartsTheRoundIsOverWithZero() {
        script.put(A, List.of(Result.RETRY));
        starter.begin(T0, List.of(A), true);
        assertEquals(OptionalInt.of(0), starter.tick(T0.plusSeconds(60)));
    }

    @Test
    void aLateTickStillEndsTheTries() {
        script.put(A, List.of(Result.RETRY));
        starter.begin(T0, List.of(A), true);
        assertEquals(OptionalInt.of(0), starter.tick(T0.plusSeconds(95)));
        assertEquals(2, calls.size());
    }

    @Test
    void aFailedGroupIsNotTriedAgain() {
        script.put(A, List.of(Result.FAILED));
        assertEquals(OptionalInt.of(1), starter.begin(T0, List.of(A, B), true));
        assertEquals(2, calls.size());
    }

    @Test
    void cancelDropsTheGroupsLeft() {
        script.put(A, List.of(Result.RETRY));
        starter.begin(T0, List.of(A), true);
        starter.cancel();
        assertFalse(starter.active());
        assertEquals(OptionalInt.empty(), starter.tick(T0.plusSeconds(30)));
        assertEquals(1, calls.size());
    }

    @Test
    void aSecondRoundCannotBeginWhileOneIsBeingStarted() {
        script.put(A, List.of(Result.RETRY));
        starter.begin(T0, List.of(A), true);
        assertThrows(IllegalStateException.class, () -> starter.begin(T0, List.of(B), true));
        starter.cancel();
        assertEquals(OptionalInt.of(1), starter.begin(T0, List.of(B), true));
    }
}
