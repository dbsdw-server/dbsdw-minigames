package be.dbsdw.minigames.travel;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventPresenceTest {
    @Test
    void roundTripKeepsOrder() {
        EventPresence presence = new EventPresence(List.of(new UUID(5, 6), new UUID(1, 2)));
        assertEquals(presence, EventPresence.decode(presence.encode()));
    }

    @Test
    void nobodyOnlineIsEmptyText() {
        assertEquals("", new EventPresence(List.of()).encode());
        assertEquals(new EventPresence(List.of()), EventPresence.decode(""));
    }

    @Test
    void badLinesAreSkipped() {
        UUID id = new UUID(1, 2);
        assertEquals(new EventPresence(List.of(id)), EventPresence.decode("rubbish\n" + id + "\n\nnot-a-uuid\n"));
    }

    @Test
    void aBlankLineIsNobody() {
        assertEquals(new EventPresence(List.of()), EventPresence.decode("\n"));
    }
}
