package be.dbsdw.minigames.travel;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventStatusTest {
    private static final Instant START = Instant.parse("2026-12-15T13:00:00Z");

    @Test
    void roundTripWithNoQueue() {
        EventStatus status = new EventStatus("SIGNUP", START, true, false, 11, 16, List.of());
        assertEquals(Optional.of(status), EventStatus.decode(status.encode()));
    }

    @Test
    void roundTripWithTwoQueuedAndNoNextStart() {
        EventStatus status = new EventStatus("WAITING", null, false, true, 2, 16,
                List.of(new UUID(1, 2), new UUID(3, 4)));
        assertEquals(Optional.of(status), EventStatus.decode(status.encode()));
    }

    @Test
    void queueKeepsItsOrder() {
        List<UUID> queue = List.of(new UUID(0, 9), new UUID(0, 1), new UUID(0, 5));
        EventStatus status = new EventStatus("PLAYING", START, false, true, 3, 16, queue);
        assertEquals(queue, EventStatus.decode(status.encode()).orElseThrow().queue());
    }

    @Test
    void badQueueLinesAreSkipped() {
        EventStatus status = new EventStatus("BREAK", START, true, true, 1, 16, List.of(new UUID(1, 2)));
        String text = status.encode() + "garbage\n\n";
        assertEquals(Optional.of(status), EventStatus.decode(text));
    }

    @Test
    void rubbishIsNotAStatus() {
        assertEquals(Optional.empty(), EventStatus.decode("rubbish"));
        assertEquals(Optional.empty(), EventStatus.decode(""));
        assertEquals(Optional.empty(), EventStatus.decode("\n"));
        assertEquals(Optional.empty(), EventStatus.decode("\n\n"));
        assertEquals(Optional.empty(), EventStatus.decode("SIGNUP\tnot-a-time\ttrue\tfalse\t1\t16\n"));
        assertEquals(Optional.empty(), EventStatus.decode("SIGNUP\t\tmaybe\tfalse\t1\t16\n"));
        assertEquals(Optional.empty(), EventStatus.decode("SIGNUP\t\ttrue\tfalse\tx\t16\n"));
    }
}
