package be.dbsdw.minigames.travel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransferLineTest {
    private static final Instant T0 = Instant.parse("2026-12-15T12:00:00Z");
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final UUID C = new UUID(0, 3);

    private static TransferLine line() {
        return new TransferLine(Duration.ofSeconds(5), Duration.ofMillis(500));
    }

    @Test
    void sameIpWaitsFiveSeconds() {
        TransferLine line = line();
        line.add(A, "1.1.1.1");
        line.add(B, "1.1.1.1");
        assertEquals(Optional.of(A), line.next(T0));
        assertEquals(Optional.empty(), line.next(T0.plusMillis(4900)));
        assertEquals(Optional.of(B), line.next(T0.plusSeconds(5)));
    }

    @Test
    void anyTwoTransfersAreHalfASecondApart() {
        TransferLine line = line();
        line.add(A, "1.1.1.1");
        line.add(B, "2.2.2.2");
        assertEquals(Optional.of(A), line.next(T0));
        assertEquals(Optional.empty(), line.next(T0.plusMillis(400)));
        assertEquals(Optional.of(B), line.next(T0.plusMillis(500)));
    }

    @Test
    void blockedIpDoesNotHoldUpAnotherIp() {
        TransferLine line = line();
        line.add(A, "1.1.1.1");
        line.add(B, "1.1.1.1");
        line.add(C, "2.2.2.2");
        assertEquals(Optional.of(A), line.next(T0));
        assertEquals(Optional.of(C), line.next(T0.plusSeconds(1)));
        assertEquals(Optional.empty(), line.next(T0.plusSeconds(2)));
        assertEquals(1, line.position(B));
        assertEquals(Optional.of(B), line.next(T0.plusSeconds(5)));
    }

    @Test
    void addingTwiceKeepsOneEntry() {
        TransferLine line = line();
        assertTrue(line.add(A, "1.1.1.1"));
        assertTrue(line.add(B, "2.2.2.2"));
        assertFalse(line.add(A, "9.9.9.9"));
        assertEquals(1, line.position(A));
        assertEquals(2, line.position(B));
        assertEquals(2, line.size());
    }

    @Test
    void quitLeavesTheLine() {
        TransferLine line = line();
        line.add(A, "1.1.1.1");
        line.remove(A);
        assertEquals(0, line.position(A));
        assertEquals(Optional.empty(), line.next(T0));
        line.remove(A);
        assertEquals(0, line.size());
    }

    @Test
    void leftPlayerCanComeBackAtTheEnd() {
        TransferLine line = line();
        line.add(A, "1.1.1.1");
        line.add(B, "2.2.2.2");
        line.remove(A);
        assertTrue(line.add(A, "1.1.1.1"));
        assertEquals(1, line.position(B));
        assertEquals(2, line.position(A));
    }

    @Test
    void leadIsTwoMinutesOrFiveSecondsPerPlayerOfTheBusiestIp() {
        assertEquals(Duration.ofSeconds(120), TransferLine.lead(Map.of("a", 3)));
        assertEquals(Duration.ofSeconds(170), TransferLine.lead(Map.of("a", 30, "b", 1)));
        assertEquals(Duration.ofSeconds(120), TransferLine.lead(Map.of()));
    }
}
