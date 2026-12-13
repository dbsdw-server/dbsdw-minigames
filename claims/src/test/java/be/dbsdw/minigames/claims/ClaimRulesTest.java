package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.claims.ClaimRules.Act;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClaimRulesTest {
    final OwnerId owner = OwnerId.team(UUID.randomUUID());
    final OwnerId outsider = OwnerId.player(UUID.randomUUID());

    @Test
    void ownerMayDoEverything() {
        for (Act act : Act.values()) {
            assertTrue(ClaimRules.allowed(owner, owner, act, false), act.name());
        }
    }

    @Test
    void outsiderNothing() {
        for (Act act : Act.values()) {
            assertFalse(ClaimRules.allowed(owner, outsider, act, false), act.name());
        }
    }

    @Test
    void enemyMayBreakNotExplode() {
        assertTrue(ClaimRules.allowed(owner, outsider, Act.BREAK, true));
        assertTrue(ClaimRules.allowed(owner, outsider, Act.PLACE, true));
        assertTrue(ClaimRules.allowed(owner, outsider, Act.INTERACT, true));
        assertTrue(ClaimRules.allowed(owner, outsider, Act.CONTAINER, true));
        assertTrue(ClaimRules.allowed(owner, outsider, Act.ENTITY, true));
        assertFalse(ClaimRules.allowed(owner, outsider, Act.EXPLOSION, true));
        assertFalse(ClaimRules.allowed(owner, outsider, Act.FIRE, true));
        assertFalse(ClaimRules.allowed(owner, outsider, Act.BUCKET, true));
    }

    @Test
    void nonPlayerCauseNeverInClaim() {
        assertFalse(ClaimRules.allowed(owner, null, Act.EXPLOSION, false));
        assertFalse(ClaimRules.allowed(owner, null, Act.BREAK, true));
    }

    @Test
    void wildernessAllowsAll() {
        assertTrue(ClaimRules.allowed(null, outsider, Act.EXPLOSION, false));
        assertTrue(ClaimRules.allowed(null, null, Act.FIRE, false));
    }
}
