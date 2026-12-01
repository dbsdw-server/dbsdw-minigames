package be.dbsdw.minigames.core.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;
import org.junit.jupiter.api.Test;

class PublicQueueRulesTest {
    @Test
    void applyKeepsModeButSetsTeamLimits() {
        ModeSpec tdm = new ModeSpec("paintball", "tdm", "TDM", 2, 2, 8, Set.of());
        ModeSpec pub = PublicQueueRules.paintballDefaults().apply(tdm);
        assertEquals("paintball:tdm", pub.key());
        assertEquals(2, pub.startMinimum());
        assertEquals(6, pub.maximum());
        assertEquals(tdm.names(), pub.names());
    }

    @Test
    void rejectsNoticeAfterMaxWait() {
        assertThrows(IllegalArgumentException.class, () -> new PublicQueueRules(1, 3, 120, 60));
    }

    @Test
    void rejectsTargetBelowMinimum() {
        assertThrows(IllegalArgumentException.class, () -> new PublicQueueRules(3, 2, 60, 120));
    }
}
