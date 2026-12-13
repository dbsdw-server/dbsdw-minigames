package be.dbsdw.minigames.bridge.gate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.bridge.gate.GateStore.Saved;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GateStoreTest {
    private final Logger log = Logger.getAnonymousLogger();

    GateStoreTest() {
        log.setUseParentHandlers(false);
    }

    @Test
    void stateAndOpenCommandsDoneComeBackAfterARestart(@TempDir Path dir) {
        GateStore store = new GateStore(dir.resolve("event-gate.yml"), log);
        for (GateState state : GateState.values()) {
            assertTrue(store.save(new Saved(state, state == GateState.OPEN)));
            assertEquals(new Saved(state, state == GateState.OPEN),
                    new GateStore(dir.resolve("event-gate.yml"), log).load(true));
        }
        assertFalse(Files.exists(dir.resolve("event-gate.yml.tmp")), "no temp file is left");
    }

    @Test
    void withoutAFileTheGateStartsClosedWhenTheEventIsOnAndOpenWhenItIsOff(@TempDir Path dir) {
        GateStore store = new GateStore(dir.resolve("event-gate.yml"), log);
        assertEquals(new Saved(GateState.CLOSED, false), store.load(true));
        assertEquals(new Saved(GateState.OPEN, false), store.load(false));
    }

    @Test
    void aBrokenFileIsKeptAsBrokenAndTheDefaultApplies(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("event-gate.yml");
        Files.writeString(file, "state: SIDEWAYS\n");
        assertEquals(new Saved(GateState.CLOSED, false), new GateStore(file, log).load(true));
        assertTrue(Files.exists(dir.resolve("event-gate.yml.broken")));
        assertFalse(Files.exists(file));
    }
}
