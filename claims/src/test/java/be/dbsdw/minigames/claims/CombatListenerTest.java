package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class CombatListenerTest {
    final Set<String> blocked = Set.of("home", "spawn", "tpa", "claim escape");

    @Test
    void plainCommandIsBlocked() {
        assertTrue(CombatListener.blocked("/home", blocked));
        assertTrue(CombatListener.blocked("/home base", blocked));
        assertTrue(CombatListener.blocked("/HOME", blocked));
    }

    @Test
    void namespacedCommandIsBlocked() {
        assertTrue(CombatListener.blocked("/essentials:home base", blocked));
        assertTrue(CombatListener.blocked("/essentialsc:spawn", blocked));
    }

    @Test
    void subcommandEntries() {
        assertTrue(CombatListener.blocked("/claim escape", blocked));
        assertTrue(CombatListener.blocked("/dbsdwclaims:claim  ESCAPE", blocked));
        assertFalse(CombatListener.blocked("/claim", blocked));
        assertFalse(CombatListener.blocked("/claim offers", blocked));
    }

    @Test
    void otherCommandsPass() {
        assertFalse(CombatListener.blocked("/homes", blocked));
        assertFalse(CombatListener.blocked("/msg bob hi", blocked));
        assertFalse(CombatListener.blocked("/", blocked));
        assertFalse(CombatListener.blocked("", blocked));
    }
}
