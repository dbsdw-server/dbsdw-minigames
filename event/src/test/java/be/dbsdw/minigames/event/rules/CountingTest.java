package be.dbsdw.minigames.event.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CountingTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final UUID C = new UUID(0, 3);
    private static final UUID D = new UUID(0, 4);

    @Test
    void queuedAndHereOrOnSurvivalCountInQueueOrder() {
        List<UUID> queue = List.of(D, C, B, A);
        assertEquals(List.of(D, B), Counting.list(queue, id -> id.equals(D), Set.of(B)));
    }

    @Test
    void notQueuedNeverCounts() {
        assertEquals(List.of(), Counting.list(List.of(), id -> true, Set.of(A, B)));
    }

    @Test
    void aPlayerBusyHereAndNotOnSurvivalDoesNotCount() {
        assertEquals(List.of(A), Counting.list(List.of(A, B), id -> id.equals(A), Set.of()));
    }

    @Test
    void presenceOlderThanTwentySecondsIsNobody() {
        PresenceBook book = new PresenceBook();
        Instant t0 = Instant.parse("2026-12-15T13:00:00Z");
        assertEquals(Set.of(), book.online(t0), "no report yet");
        book.report(t0, List.of(A, B));
        assertEquals(Set.of(A, B), book.online(t0.plusSeconds(20)));
        assertEquals(Set.of(), book.online(t0.plus(Duration.ofSeconds(20)).plusMillis(1)));
        book.report(t0.plusSeconds(30), List.of(C));
        assertEquals(Set.of(C), book.online(t0.plusSeconds(31)));
    }
}
