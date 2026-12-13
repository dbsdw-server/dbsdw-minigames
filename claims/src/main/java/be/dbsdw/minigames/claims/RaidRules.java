package be.dbsdw.minigames.claims;

import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * What a claimed player may do to other players' things outside their own claim. A claimed player can't raid, but
 * must never be trappable: fresh blocks (a trap wall) and blocks that are not part of a base (a pillar in the open)
 * stay breakable, containers and markers of others never are.
 */
public final class RaidRules {
    public enum Verdict { ALLOW, DENY, CHECKING }

    /** Who placed a block and when (epoch ms). Null in the API means natural or never placed by a player. */
    public record Placed(UUID placer, long placedAt) {}

    private static final Set<String> MARKERS = Set.of("CHEST", "TRAPPED_CHEST", "BARREL", "SHULKER_BOX", "FURNACE",
            "BLAST_FURNACE", "SMOKER", "CRAFTING_TABLE", "ENCHANTING_TABLE", "RESPAWN_ANCHOR", "BREWING_STAND",
            "HOPPER", "ANVIL", "CHIPPED_ANVIL", "DAMAGED_ANVIL");
    private static final Set<String> CONTAINERS = Set.of("CHEST", "TRAPPED_CHEST", "BARREL", "SHULKER_BOX",
            "FURNACE", "BLAST_FURNACE", "SMOKER", "HOPPER", "DISPENSER", "DROPPER", "BREWING_STAND", "CRAFTER",
            "DECORATED_POT", "CHISELED_BOOKSHELF", "LECTERN", "JUKEBOX", "BEEHIVE", "BEE_NEST", "CAMPFIRE",
            "SOUL_CAMPFIRE", "SHELF");

    /** Natural ground: while the decider is down a claimed player may still mine these (an outage must not stop
     * mining); everything else waits for the decider. */
    private static final Set<String> TERRAIN = Set.of("STONE", "DEEPSLATE", "GRANITE", "DIORITE", "ANDESITE", "TUFF",
            "CALCITE", "DIRT", "GRASS_BLOCK", "COARSE_DIRT", "ROOTED_DIRT", "PODZOL", "MYCELIUM", "SAND", "RED_SAND",
            "GRAVEL", "CLAY", "NETHERRACK", "SOUL_SAND", "SOUL_SOIL", "BASALT", "BLACKSTONE", "END_STONE", "SNOW",
            "SNOW_BLOCK", "ICE", "PACKED_ICE", "DRIPSTONE_BLOCK", "MUD", "SANDSTONE", "RED_SANDSTONE", "MAGMA_BLOCK",
            "OBSIDIAN", "SHORT_GRASS", "TALL_GRASS", "FERN", "LARGE_FERN", "SEAGRASS", "KELP", "KELP_PLANT",
            "MOSS_BLOCK", "SMOOTH_BASALT", "AMETHYST_BLOCK", "BUDDING_AMETHYST", "TERRACOTTA", "CRIMSON_NYLIUM",
            "WARPED_NYLIUM", "NETHER_QUARTZ_ORE", "NETHER_GOLD_ORE", "ANCIENT_DEBRIS", "GLOWSTONE", "POINTED_DRIPSTONE");

    public static boolean isTerrain(String material) {
        return TERRAIN.contains(material) || material.endsWith("_ORE") || material.endsWith("_LEAVES")
                || material.endsWith("_TERRACOTTA") && !material.endsWith("GLAZED_TERRACOTTA");
    }

    private final long freshMillis;

    public RaidRules(long freshMillis) {
        this.freshMillis = freshMillis;
    }

    /** Base markers: what makes nearby blocks of the same owner a base. Ender chests are personal, not a base. */
    public static boolean isMarker(String material) {
        return MARKERS.contains(material) || material.endsWith("_SHULKER_BOX") || material.endsWith("_BED")
                || material.endsWith("_DOOR");
    }

    /** Blocks that hold items (or a record/book) another player could take. */
    public static boolean isContainer(String material) {
        return CONTAINERS.contains(material) || material.endsWith("_SHULKER_BOX") || material.endsWith("_SHELF");
    }

    private static boolean own(OwnerId actor, Function<UUID, OwnerId> ownerOfPlayer, Placed placed) {
        return actor.equals(ownerOfPlayer.apply(placed.placer()));
    }

    /** Breaking a plain block of another player outside the actor's claim. */
    public Verdict breakOutside(OwnerId actor, Function<UUID, OwnerId> ownerOfPlayer, Placed placed, boolean known,
            boolean baseBlock, long now) {
        if (!known) {
            return Verdict.CHECKING;
        }
        if (placed == null || own(actor, ownerOfPlayer, placed)) {
            return Verdict.ALLOW;
        }
        if (now - placed.placedAt() < freshMillis) {
            return Verdict.ALLOW;
        }
        return baseBlock ? Verdict.DENY : Verdict.ALLOW;
    }

    /** Opening, emptying or breaking another player's container. Never, fresh or not. */
    public Verdict containerOutside(OwnerId actor, Function<UUID, OwnerId> ownerOfPlayer, Placed placed, boolean known) {
        if (!known) {
            return Verdict.CHECKING;
        }
        return placed == null || own(actor, ownerOfPlayer, placed) ? Verdict.ALLOW : Verdict.DENY;
    }

    /** Breaking another player's marker (bed, door, crafting table, ...). Never, fresh or not. */
    public Verdict markerOutside(OwnerId actor, Function<UUID, OwnerId> ownerOfPlayer, Placed placed, boolean known) {
        return containerOutside(actor, ownerOfPlayer, placed, known);
    }
}
