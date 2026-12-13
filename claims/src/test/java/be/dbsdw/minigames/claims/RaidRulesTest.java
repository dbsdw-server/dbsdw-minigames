package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.claims.RaidRules.Placed;
import be.dbsdw.minigames.claims.RaidRules.Verdict;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class RaidRulesTest {
    static final long MIN = 60_000;
    final UUID me = UUID.randomUUID();
    final UUID mate = UUID.randomUUID();
    final UUID stranger = UUID.randomUUID();
    final OwnerId myTeam = OwnerId.team(UUID.randomUUID());
    final Function<UUID, OwnerId> owners = u -> Map.of(me, myTeam, mate, myTeam).getOrDefault(u, OwnerId.player(u));
    final RaidRules rules = new RaidRules(15 * MIN);
    final long now = 100 * MIN;

    @Test
    void trapWallFreshIsBreakable() {
        assertEquals(Verdict.ALLOW, rules.breakOutside(myTeam, owners, new Placed(stranger, now - 14 * MIN), true, true, now));
    }

    @Test
    void oldPillarAwayFromBaseIsBreakable() {
        assertEquals(Verdict.ALLOW, rules.breakOutside(myTeam, owners, new Placed(stranger, now - 60 * MIN), true, false, now));
    }

    @Test
    void oldBaseBlockIsNot() {
        assertEquals(Verdict.DENY, rules.breakOutside(myTeam, owners, new Placed(stranger, now - 15 * MIN), true, true, now));
    }

    @Test
    void unknownIsChecking() {
        assertEquals(Verdict.CHECKING, rules.breakOutside(myTeam, owners, null, false, false, now));
        assertEquals(Verdict.CHECKING, rules.containerOutside(myTeam, owners, null, false));
    }

    @Test
    void naturalBlockIsFree() {
        assertEquals(Verdict.ALLOW, rules.breakOutside(myTeam, owners, null, true, true, now));
    }

    @Test
    void ownTeamBlockAlways() {
        assertEquals(Verdict.ALLOW, rules.breakOutside(myTeam, owners, new Placed(mate, 0), true, true, now));
        assertEquals(Verdict.ALLOW, rules.containerOutside(myTeam, owners, new Placed(mate, 0), true));
    }

    @Test
    void foreignContainerNever() {
        assertEquals(Verdict.DENY, rules.containerOutside(myTeam, owners, new Placed(stranger, now - 1), true));
        assertEquals(Verdict.ALLOW, rules.containerOutside(myTeam, owners, null, true));
    }

    @Test
    void foreignMarkerNeverEvenFresh() {
        // a freshly placed chest is a container: the 15-minute rule is for trap walls, not for loot
        assertEquals(Verdict.DENY, rules.markerOutside(myTeam, owners, new Placed(stranger, now - MIN), true));
    }

    @Test
    void markersIncludeBedsAndDoorsNotEnderChest() {
        assertTrue(RaidRules.isMarker("RED_BED"));
        assertTrue(RaidRules.isMarker("OAK_DOOR"));
        assertTrue(RaidRules.isMarker("CHEST"));
        assertTrue(RaidRules.isMarker("TRAPPED_CHEST"));
        assertTrue(RaidRules.isMarker("SHULKER_BOX"));
        assertTrue(RaidRules.isMarker("LIME_SHULKER_BOX"));
        assertTrue(RaidRules.isMarker("CHIPPED_ANVIL"));
        assertTrue(RaidRules.isMarker("HOPPER"));
        assertTrue(RaidRules.isMarker("RESPAWN_ANCHOR"));
        assertFalse(RaidRules.isMarker("ENDER_CHEST"));
        assertFalse(RaidRules.isMarker("IRON_TRAPDOOR"));
        assertFalse(RaidRules.isMarker("OAK_TRAPDOOR"));
        assertFalse(RaidRules.isMarker("DIRT"));
    }

    @Test
    void containersKnown() {
        assertTrue(RaidRules.isContainer("BARREL"));
        assertTrue(RaidRules.isContainer("DECORATED_POT"));
        assertTrue(RaidRules.isContainer("CHISELED_BOOKSHELF"));
        assertFalse(RaidRules.isContainer("ENDER_CHEST"));
        assertFalse(RaidRules.isContainer("CRAFTING_TABLE"));
    }

    @Test
    void terrainForOutages() {
        assertTrue(RaidRules.isTerrain("STONE"));
        assertTrue(RaidRules.isTerrain("DEEPSLATE_DIAMOND_ORE"));
        assertTrue(RaidRules.isTerrain("OAK_LEAVES"));
        assertTrue(RaidRules.isTerrain("ORANGE_TERRACOTTA"));
        assertFalse(RaidRules.isTerrain("ORANGE_GLAZED_TERRACOTTA"));
        assertFalse(RaidRules.isTerrain("COBBLESTONE"));
        assertFalse(RaidRules.isTerrain("OAK_PLANKS"));
        assertFalse(RaidRules.isTerrain("OAK_LOG"));
    }
}
