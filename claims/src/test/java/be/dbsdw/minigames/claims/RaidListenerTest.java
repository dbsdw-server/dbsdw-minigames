package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.claims.ForeignBlocks.Lookup;
import be.dbsdw.minigames.claims.RaidRules.Placed;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class RaidListenerTest {
    final UUID me = UUID.randomUUID();
    final UUID stranger = UUID.randomUUID();
    final OwnerId mine = OwnerId.player(me);
    final Function<UUID, OwnerId> owners = OwnerId::player;

    @Test
    void markRaidOnlyForForeignBaseBlocks() {
        assertTrue(RaidListener.isRaid(new Lookup(true, new Placed(stranger, 0), true), false, mine, owners));
        assertFalse(RaidListener.isRaid(new Lookup(true, new Placed(stranger, 0), false), false, mine, owners), "a pillar in the open");
        assertTrue(RaidListener.isRaid(new Lookup(true, new Placed(stranger, 0), false), true, mine, owners), "someone's chest");
        assertFalse(RaidListener.isRaid(new Lookup(true, new Placed(me, 0), true), true, mine, owners), "own base");
        assertFalse(RaidListener.isRaid(new Lookup(true, null, true), true, mine, owners), "natural");
        assertFalse(RaidListener.isRaid(new Lookup(false, null, false), true, mine, owners), "unknown");
    }

    @Test
    void dangerousDispenserItems() {
        assertTrue(RaidListener.dangerousDispense("LAVA_BUCKET"));
        assertTrue(RaidListener.dangerousDispense("TNT"));
        assertTrue(RaidListener.dangerousDispense("FIRE_CHARGE"));
        assertFalse(RaidListener.dangerousDispense("ARROW"));
        assertFalse(RaidListener.dangerousDispense("WATER_BUCKET"));
    }
}
