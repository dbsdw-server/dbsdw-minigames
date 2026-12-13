package be.dbsdw.minigames.event.rules;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.event.rules.FlowPlan.VoteStage;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VoteAndFlowTest {
    private static final Instant START = Instant.parse("2026-12-15T13:00:00Z");
    private static final FlowPlan PLAN = new FlowPlan(Duration.ofMinutes(15), Duration.ofSeconds(40),
            Duration.ofSeconds(30));

    private static Instant at(int minutes, int seconds) {
        return START.plus(Duration.ofMinutes(minutes)).plusSeconds(seconds);
    }

    @Test
    void mostVotesWinOnlyVotersCount() {
        VoteBox box = new VoteBox(2);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        assertFalse(box.cast(a, 1), "closed before it opens");
        box.open(START, at(0, 30));
        assertTrue(box.cast(a, 1));
        assertTrue(box.cast(b, 1));
        assertTrue(box.cast(c, 0));
        assertFalse(box.cast(c, 2));
        assertArrayEquals(new int[] {1, 2}, box.counts());
        assertEquals(1, box.close());
        assertFalse(box.cast(c, 1));
        assertTrue(box.heldFor(START));
        assertFalse(box.heldFor(at(5, 0)));
    }

    @Test
    void tieAndNoVotesGoToMaanwoud() {
        VoteBox box = new VoteBox(2);
        box.open(START, at(0, 30));
        assertEquals(0, box.leader());
        box.cast(UUID.randomUUID(), 1);
        box.cast(UUID.randomUUID(), 0);
        assertEquals(0, box.close());
    }

    @Test
    void changingAVoteReplacesIt() {
        VoteBox box = new VoteBox(2);
        UUID a = UUID.randomUUID();
        box.open(START, at(0, 30));
        box.cast(a, 0);
        box.cast(a, 1);
        assertArrayEquals(new int[] {0, 1}, box.counts());
        box.reset();
        assertFalse(box.isOpen());
        assertFalse(box.heldFor(START));
    }

    @Test
    void voteOpensFortySecondsBeforeAndClosesTenBefore() {
        assertEquals(VoteStage.NONE, PLAN.vote(Phase.SIGNUP, START, at(-1, 0)));
        assertEquals(VoteStage.OPEN, PLAN.vote(Phase.SIGNUP, START, at(-1, 20)));
        assertEquals(VoteStage.OPEN, PLAN.vote(Phase.SIGNUP, START, at(-1, 49)));
        assertEquals(VoteStage.CLOSED, PLAN.vote(Phase.SIGNUP, START, at(-1, 50)));
        assertEquals(VoteStage.NONE, PLAN.vote(Phase.PLAYING, START, at(-1, 30)));
        assertEquals(VoteStage.NONE, PLAN.vote(Phase.WAITING, null, at(-1, 30)));
        assertEquals(at(-1, 50), PLAN.voteCloses(START));
    }

    @Test
    void manualStartWinsOverThePlan() {
        Instant manual = at(3, 0);
        assertEquals(manual, FlowPlan.upcoming(manual, START, false));
        assertEquals(START, FlowPlan.upcoming(null, START, true));
        assertNull(FlowPlan.upcoming(null, START, false));
    }

    @Test
    void warmupFromQuarterBeforeUntilTheVote() {
        assertFalse(PLAN.warmup(Phase.SIGNUP, START, START, false, at(-16, 0)));
        assertTrue(PLAN.warmup(Phase.SIGNUP, START, START, false, at(-15, 0)));
        assertTrue(PLAN.warmup(Phase.SIGNUP, START, START, false, at(-1, 19)));
        assertFalse(PLAN.warmup(Phase.SIGNUP, START, START, false, at(-1, 20)));
        // Not enough players: no upcoming start, the warm-up stays open while waiting.
        assertTrue(PLAN.warmup(Phase.WAITING, START, null, false, at(5, 0)));
        assertTrue(PLAN.warmup(Phase.BREAK, START, at(40, 0), false, at(36, 0)));
        assertFalse(PLAN.warmup(Phase.PLAYING, START, null, false, at(20, 0)));
        assertFalse(PLAN.warmup(Phase.WAITING, START, null, true, at(20, 0)));
        assertFalse(PLAN.warmup(Phase.ENDED, START, null, false, at(90, 0)));
    }

    @Test
    void badPlansAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new FlowPlan(Duration.ofMinutes(15), Duration.ofSeconds(10), Duration.ofSeconds(30)));
        assertThrows(IllegalArgumentException.class,
                () -> new FlowPlan(Duration.ofMinutes(15), Duration.ofSeconds(40), Duration.ZERO));
    }
}
