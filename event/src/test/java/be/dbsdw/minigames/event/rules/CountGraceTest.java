package be.dbsdw.minigames.event.rules;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class CountGraceTest {
    private static final Instant BOOT = Instant.parse("2026-12-15T13:10:00Z");
    private static final EventTimes TIMES = new EventTimes(Instant.parse("2026-12-15T12:00:00Z"),
            Instant.parse("2026-12-15T13:00:00Z"), Instant.parse("2026-12-15T13:30:00Z"),
            Duration.ofMinutes(2), Duration.ofMinutes(5), 16, 16);
    private final CountGrace grace = new CountGrace(BOOT, CountGrace.DEFAULT);

    @Test
    void theCountIsNotTrustedForNinetySeconds() {
        assertFalse(grace.over(BOOT));
        assertFalse(grace.over(BOOT.plusSeconds(89)));
        assertTrue(grace.over(BOOT.plusSeconds(90)));
    }

    @Test
    void waitingAndBreakDoNotDecideDuringTheGraceButDoAfterwards() {
        Instant early = BOOT.plusSeconds(5);
        assertFalse(grace.mayTick(Phase.WAITING, early, TIMES));
        assertFalse(grace.mayTick(Phase.BREAK, early, TIMES));
        assertTrue(grace.mayTick(Phase.WAITING, BOOT.plusSeconds(90), TIMES));
        assertTrue(grace.mayTick(Phase.BREAK, BOOT.plusSeconds(90), TIMES));
    }

    @Test
    void aLateStartInSignupOrBeforeWaitsToo() {
        Instant early = BOOT.plusSeconds(5);
        assertFalse(grace.mayTick(Phase.SIGNUP, early, TIMES), "the start has passed: the next tick could end it");
        assertFalse(grace.mayTick(Phase.BEFORE, early, TIMES));
    }

    @Test
    void beforeTheFirstStartTheClockMayRunAtOnce() {
        Instant before = TIMES.start().minusSeconds(60);
        CountGrace fresh = new CountGrace(before, CountGrace.DEFAULT);
        assertTrue(fresh.mayTick(Phase.BEFORE, before, TIMES));
        assertTrue(fresh.mayTick(Phase.SIGNUP, before, TIMES));
    }

    @Test
    void aRunningRoundAndAnEndedEventNeverWait() {
        assertTrue(grace.mayTick(Phase.PLAYING, BOOT, TIMES));
        assertTrue(grace.mayTick(Phase.ENDED, BOOT, TIMES));
    }
}
