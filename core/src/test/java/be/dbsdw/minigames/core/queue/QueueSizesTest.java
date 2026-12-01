package be.dbsdw.minigames.core.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class QueueSizesTest {
    @Test
    void baseKeyDropsTheSize() {
        assertEquals("paintball:tdm", QueueSizes.baseKey("paintball:tdm:2v2"));
        assertEquals("paintball:tdm", QueueSizes.baseKey("paintball:tdm"));
        assertEquals("chess:std", QueueSizes.baseKey("chess:std:1v1v1"));
    }
}
