package be.dbsdw.minigames.core.event;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

class EventGatesTest {
    private final EventGates gates = new EventGates(Logger.getLogger("test"));
    private final Component reason = Component.text("not now");

    @Test
    void noGateMeansMay() {
        assertNull(gates.travelBlock(null));
        assertNull(gates.playBlock(null));
    }

    @Test
    void theGateAnswersAndGatesAreIndependent() {
        gates.travelGate(player -> reason);
        assertSame(reason, gates.travelBlock(null));
        assertNull(gates.playBlock(null));
        gates.playGate(player -> reason);
        assertSame(reason, gates.playBlock(null));
    }

    @Test
    void settingNullRemovesAndANewGateReplaces() {
        Component other = Component.text("other");
        gates.travelGate(player -> reason);
        gates.travelGate(player -> other);
        assertSame(other, gates.travelBlock(null));
        gates.travelGate(null);
        assertNull(gates.travelBlock(null));
    }

    @Test
    void aGateThatThrowsCountsAsMay() {
        gates.travelGate(player -> {
            throw new IllegalStateException("boom");
        });
        gates.playGate(player -> {
            throw new IllegalStateException("boom");
        });
        assertNull(gates.travelBlock(null));
        assertNull(gates.playBlock(null));
    }
}
