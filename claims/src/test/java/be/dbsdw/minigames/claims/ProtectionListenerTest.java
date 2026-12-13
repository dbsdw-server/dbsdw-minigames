package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProtectionListenerTest {
    final OwnerId a = OwnerId.team(UUID.randomUUID());
    final OwnerId b = OwnerId.team(UUID.randomUUID());

    @Test
    void crossesBorderBetweenOwners() {
        assertTrue(ProtectionListener.crossesInto(a, b));
        assertTrue(ProtectionListener.crossesInto(null, b));
    }

    @Test
    void sameOwnerNotCrossing() {
        assertFalse(ProtectionListener.crossesInto(a, a));
        assertFalse(ProtectionListener.crossesInto(a, null));
        assertFalse(ProtectionListener.crossesInto(null, null));
    }

    @Test
    void pistonRules() {
        assertTrue(ProtectionListener.pistonAllowed(a, a, null), "own piston pushes own blocks out");
        assertTrue(ProtectionListener.pistonAllowed(null, null, null));
        assertFalse(ProtectionListener.pistonAllowed(null, null, a), "wild piston pushes into a claim");
        assertFalse(ProtectionListener.pistonAllowed(null, a, null), "wild piston pulls a claimed block out");
        assertFalse(ProtectionListener.pistonAllowed(b, b, a), "piston of another claim pushes in");
    }

    @Test
    void protectedEntities() {
        assertTrue(ProtectionListener.protectedEntity("COW"));
        assertTrue(ProtectionListener.protectedEntity("VILLAGER"));
        assertTrue(ProtectionListener.protectedEntity("ARMOR_STAND"));
        assertTrue(ProtectionListener.protectedEntity("ITEM_FRAME"));
        assertTrue(ProtectionListener.protectedEntity("OAK_BOAT"));
        assertFalse(ProtectionListener.protectedEntity("ZOMBIE"));
        assertFalse(ProtectionListener.protectedEntity("CREEPER"));
        assertFalse(ProtectionListener.protectedEntity("PLAYER"));
    }

    @Test
    void worldChangingItems() {
        assertTrue(ProtectionListener.worldItem("BONE_MEAL"));
        assertTrue(ProtectionListener.worldItem("DIAMOND_HOE"));
        assertTrue(ProtectionListener.worldItem("IRON_AXE"));
        assertTrue(ProtectionListener.worldItem("WOODEN_SHOVEL"));
        assertTrue(ProtectionListener.worldItem("PIG_SPAWN_EGG"));
        assertTrue(ProtectionListener.worldItem("HONEYCOMB"));
        assertTrue(ProtectionListener.worldItem("END_CRYSTAL"));
        assertFalse(ProtectionListener.worldItem("BREAD"));
        assertFalse(ProtectionListener.worldItem("DIAMOND_SWORD"));
        assertFalse(ProtectionListener.worldItem("BOW"));
    }
}
