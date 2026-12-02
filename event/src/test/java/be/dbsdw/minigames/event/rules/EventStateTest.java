package be.dbsdw.minigames.event.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventStateTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final UUID C = new UUID(0, 3);

    @Test
    void nobodyCanJoinBeforeTheSignupOrAfterTheEnd() {
        EventState state = new EventState();
        assertFalse(state.join(A, "a"));
        state.setPhase(Phase.ENDED);
        assertFalse(state.join(A, "a"));
        assertEquals(List.of(), state.queue());
    }

    @Test
    void joiningWorksInEveryPhaseBetweenIncludingWhilePlaying() {
        for (Phase phase : List.of(Phase.SIGNUP, Phase.WAITING, Phase.PLAYING, Phase.BREAK)) {
            EventState state = new EventState();
            state.setPhase(phase);
            assertTrue(state.join(A, "a"), phase.name());
            assertFalse(state.join(A, "again"), "twice in " + phase);
            assertEquals(List.of(A), state.queue());
            assertEquals("a", state.name(A));
        }
    }

    @Test
    void leavingKeepsTheOrderOfTheOthersAndAComebackGoesLast() {
        EventState state = new EventState();
        state.setPhase(Phase.SIGNUP);
        state.join(A, "a");
        state.join(B, "b");
        state.join(C, "c");
        assertTrue(state.leave(B));
        assertFalse(state.leave(B));
        assertEquals(List.of(A, C), state.queue());
        state.join(B, "b");
        assertEquals(List.of(A, C, B), state.queue());
    }

    @Test
    void leavingStillWorksAfterTheEnd() {
        EventState state = new EventState();
        state.setPhase(Phase.SIGNUP);
        state.join(A, "a");
        state.setPhase(Phase.ENDED);
        assertTrue(state.leave(A));
    }

    @Test
    void saveAndLoadKeepEverything() {
        EventState state = new EventState();
        state.setPhase(Phase.SIGNUP);
        state.join(B, "Bee");
        state.join(A, "Ay");
        state.setPhase(Phase.BREAK);
        state.setRound(2);
        state.setOpened(true);
        state.setReplay(true);
        state.setNextStart(Instant.parse("2026-12-15T13:55:00Z"), Instant.parse("2026-12-15T13:50:00Z"));
        EventState back = EventState.load(state.save());
        assertEquals(Phase.BREAK, back.phase());
        assertEquals(2, back.round());
        assertTrue(back.opened());
        assertTrue(back.replay());
        assertEquals(Instant.parse("2026-12-15T13:55:00Z"), back.nextStart());
        assertEquals(List.of(B, A), back.queue());
        assertEquals("Bee", back.name(B));
    }

    @Test
    void aMissingNextStartStaysNull() {
        EventState back = EventState.load(new EventState().save());
        assertEquals(Phase.BEFORE, back.phase());
        assertEquals(null, back.nextStart());
        assertEquals(0, back.round());
        assertFalse(back.opened());
    }

    @Test
    void brokenDataIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> EventState.load(Map.of("phase", "NONSENSE")));
        assertThrows(IllegalArgumentException.class, () -> EventState.load(Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> EventState.load(Map.of("phase", "SIGNUP", "next-start", "not a time")));
    }

    @Test
    void badQueueEntriesAreSkipped() {
        Map<String, Object> data = Map.of("phase", "SIGNUP", "queue", List.of(
                Map.of("id", A.toString(), "name", "a"), Map.of("id", "garbage", "name", "x"), "junk",
                Map.of("id", B.toString())));
        EventState state = EventState.load(data);
        assertEquals(List.of(A, B), state.queue());
        assertEquals(B.toString(), state.name(B));
    }
}
