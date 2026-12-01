"""What items are worth for quest and collection rewards: by how hard they are to get on the DBSDW survival server.

The bazaar shop prices (shop_prices.json) are set for trading, not for effort: they price a totem at $75,000 while
a raid farm makes 20-30 an hour. Rewards use this list instead. Every raw item has a rate: how many a player gets
per hour with the method a player doing that quest would really use on this server. Its value is WAGE / rate, so
an hour of any work is worth about the same. Crafted and smelted items are worth what goes into them.

Values are in the same terms as the old shop sell value (what the item is worth to the player who has it); the
anchor is diamond: about 35 an hour by hand (branch mining at -58, caves, Krater 3x3 pickaxe) gives ~$570, close to
the shop's diamond sell value. The generators multiply these values by their own rates (hand-in 1.5x, gathered
produce 0.4x, collections 0.05x), exactly as they did with the shop values.

Server facts behind the rates (server 4, Folia 26.3, checked 2026-12-01):
  * Bazaar chunk loaders keep farms running without a player (crops, villagers, iron golems, hoppers, furnaces);
    natural mob spawns still need a player nearby, so mob farms are AFK farms.
  * paper-global unsupported-settings allow-piston-duplication: true (TNT, rail and carpet duping work), and the
    StringDupersReturn plugin brings string dupers back: TNT and string are nearly free, TNT mining is cheap.
  * Bazaar Krater pickaxe: mines 3x3 for 30 minutes.
  * World border grows to 25,000 blocks (overworld +-12,500); the nether gets 1/8 of that (about 3,100 blocks
    across), shared by every player, so ancient debris is finite: rated a little lower than bed mining gives.
  * Difficulty normal, monster cap 70, per-player mob spawns, villager trade rebalance off.
Farm rates from the Minecraft Wiki tutorials and community farm tests (raid farm 1.21+: 20-30 totems and 1,000+
emeralds an hour; iron farm 400+ an hour per cell; shulker farms 200+ shells an hour; ancient debris 20-30 an hour
with beds or TNT).
"""

from __future__ import annotations

WAGE = 20_000  # $ per hour of work, in sell-value terms

# Raw items: (per hour, how). The rate is for the method a player at the quest's level uses on this server.
RAW: dict[str, tuple[float, str]] = {
    # bulk blocks: Efficiency pick or shovel, cobble generators, Krater 3x3, TNT dupers
    "COBBLESTONE": (6000, "cobble generator, Efficiency pickaxe"), "COBBLED_DEEPSLATE": (5000, "mining at depth"),
    "STONE": (5000, "silk touch or smelted cobble"), "DEEPSLATE": (4000, "silk touch"),
    "NETHERRACK": (10000, "instant-mine with Efficiency"), "DIRT": (5000, "shovel"), "SAND": (5000, "shovel, deserts"),
    "RED_SAND": (4000, "badlands"), "GRAVEL": (5000, "shovel"), "ANDESITE": (5000, "pickaxe"),
    "DIORITE": (5000, "pickaxe"), "GRANITE": (5000, "pickaxe"), "TUFF": (4000, "pickaxe at depth"),
    "CALCITE": (1500, "geodes, mountains"), "END_STONE": (3000, "End islands"), "BASALT": (4000, "basalt deltas"),
    "BLACKSTONE": (4000, "basalt deltas, bastions"), "SOUL_SAND": (3000, "soul sand valley"),
    "SOUL_SOIL": (3000, "soul sand valley"), "MUD": (1500, "water bottle on dirt"), "CLAY_BALL": (2000, "swamps, rivers"),
    "FLINT": (1000, "gravel"), "ICE": (2000, "silk touch on frozen oceans"), "PACKED_ICE": (1500, "icebergs"),
    "SNOWBALL": (6000, "snow golem farm"), "MOSS_BLOCK": (3000, "bone meal spreads it"),
    "DRIPSTONE_BLOCK": (1500, "dripstone caves"), "MAGMA_BLOCK": (2000, "nether, ocean floor"),
    "OBSIDIAN": (300, "lava and water, then mining"), "CRYING_OBSIDIAN": (400, "piglin bartering with a gold farm"),
    "TERRACOTTA": (3000, "badlands"), "AMETHYST_SHARD": (600, "geodes"), "PURPUR_BLOCK": (1500, "End cities, chorus"),
    "PRISMARINE_SHARD": (4000, "guardian farm"), "PRISMARINE_CRYSTALS": (2000, "guardian farm"),
    "SPONGE": (60, "ocean monuments"),
    # wood: by hand with an Efficiency axe, tree farms
    "OAK_LOG": (1200, "Efficiency axe"), "SPRUCE_LOG": (1200, "Efficiency axe, 2x2 trees"),
    "BIRCH_LOG": (1200, "Efficiency axe"), "JUNGLE_LOG": (1200, "Efficiency axe"), "ACACIA_LOG": (1200, "Efficiency axe"),
    "DARK_OAK_LOG": (1200, "Efficiency axe"), "MANGROVE_LOG": (900, "swamps, roots in the way"),
    "CHERRY_LOG": (900, "cherry groves only"), "PALE_OAK_LOG": (800, "pale gardens only, creakings"),
    "CRIMSON_STEM": (1000, "nether forests"), "WARPED_STEM": (1000, "nether forests"),
    "APPLE": (400, "oak and dark oak leaves while chopping"),
    # ores, mined by hand (the effort of a mining goal); hand-ins of farmable metals use the farm rate below
    "COAL": (1100, "mining, Krater 3x3"), "RAW_COPPER": (1500, "big veins"), "RAW_IRON": (280, "mining by hand"),
    "RAW_GOLD": (120, "mining by hand, more in badlands"), "REDSTONE": (2000, "mining, witch farms"),
    "LAPIS_LAZULI": (900, "mining, 4-9 per ore"), "DIAMOND": (35, "branch mining at -58, no farm exists"),
    "EMERALD_ORE": (30, "single ores in mountains"), "QUARTZ": (1600, "nether, Krater 3x3"),
    "ANCIENT_DEBRIS": (20, "beds or duped TNT at y15; the small nether is shared, so it runs out"),
    # farms (chunk loaders keep them going without a player)
    "IRON_INGOT": (1000, "iron golem farm, several cells"), "GOLD_INGOT": (1000, "zombified piglin gold farm"),
    "COPPER_INGOT": (1300, "raw copper smelted, drowned farms"), "EMERALD": (1000, "raid farm or villager trading"),
    "TOTEM_OF_UNDYING": (25, "raid farm (1.21+: 20-30 an hour)"), "OMINOUS_BOTTLE": (60, "raid farm captains"),
    "WHEAT": (4000, "villager auto farm"), "WHEAT_SEEDS": (10000, "villager auto farm"),
    "CARROT": (5000, "villager auto farm"), "POTATO": (5000, "villager auto farm"),
    "BEETROOT": (4000, "auto farm"), "PUMPKIN": (4000, "observer farm"), "MELON_SLICE": (15000, "observer farm"),
    "SUGAR_CANE": (4000, "observer farm"), "CACTUS": (4000, "cactus farm"), "BAMBOO": (10000, "observer farm"),
    "KELP": (8000, "kelp farm"), "COCOA_BEANS": (2000, "jungle farm"), "NETHER_WART": (1200, "wart farm, by hand"),
    "SWEET_BERRIES": (2000, "bushes, fox farm"), "GLOW_BERRIES": (2000, "cave vines farm"),
    "SUNFLOWER": (2000, "bone meal"), "DANDELION": (5000, "bone meal on grass"), "POPPY": (5000, "bone meal on grass"),
    "CORNFLOWER": (5000, "bone meal on grass"), "LILY_OF_THE_VALLEY": (5000, "bone meal on grass"),
    # animals: breeding pens, chicken cookers, sheep and string dupers
    "BEEF": (500, "cow pen, breed and kill"), "PORKCHOP": (500, "pig pen"), "MUTTON": (500, "sheep pen"),
    "CHICKEN": (2000, "chicken cooker"), "RABBIT": (200, "hunting"), "LEATHER": (250, "cow pen"),
    "RABBIT_HIDE": (200, "hunting"), "FEATHER": (3000, "chicken farm"), "EGG": (3000, "chicken farm"),
    "ARMADILLO_SCUTE": (100, "brushing armadillos"), "TURTLE_SCUTE": (50, "turtle farm"),
    "HONEYCOMB": (300, "bee farm"), "HONEY_BOTTLE": (200, "bee farm"), "WHITE_WOOL": (3000, "sheep farm, string dupers"),
    "STRING": (20000, "string dupers (StringDupersReturn)"),
    # fish and sea
    "COD": (2000, "guardian farm, AFK fishing"), "SALMON": (400, "fishing"), "TROPICAL_FISH": (300, "fishing"),
    "PUFFERFISH": (300, "fishing"), "INK_SAC": (1500, "squid farm"), "GLOW_INK_SAC": (400, "glow squid farm"),
    "NAUTILUS_SHELL": (40, "fishing, drowned farm"), "HEART_OF_THE_SEA": (4, "treasure maps"),
    "TRIDENT": (15, "drowned farm"),
    # mob drops (AFK farms, monster cap 70)
    "ROTTEN_FLESH": (5000, "zombie spawner, drowned farm"), "BONE": (2500, "skeleton spawner, mob farm"),
    "ARROW": (3000, "skeleton spawner"), "SPIDER_EYE": (1500, "cave spider spawner"),
    "GUNPOWDER": (2500, "creeper farm"), "ENDER_PEARL": (1500, "enderman farm in the End"),
    "SLIME_BALL": (1200, "slime chunk farm"), "MAGMA_CREAM": (1000, "magma cube farm"),
    "BLAZE_ROD": (800, "blaze spawner farm"), "GHAST_TEAR": (150, "ghast farm, hard on a small nether"),
    "PHANTOM_MEMBRANE": (300, "phantom farm"), "BREEZE_ROD": (500, "trial chamber breeze spawner"),
    "SHULKER_SHELL": (150, "shulker farm, after moving shulkers from End cities"),
    "GLOWSTONE_DUST": (1500, "witch farm, nether ceilings"), "WITHER_SKELETON_SKULL": (30, "wither skeleton farm"),
    "NETHER_STAR": (10, "wither fights with farmed skulls"), "DRAGON_BREATH": (300, "bottles during dragon fights"),
    # loot
    "ECHO_SHARD": (8, "ancient city chests"), "DISC_FRAGMENT_5": (6, "ancient city chests"),
    "ELYTRA": (3, "End ships"), "DRAGON_HEAD": (3, "End ships"), "ENCHANTED_GOLDEN_APPLE": (0.5, "chests only"),
    "HEAVY_CORE": (1, "ominous vaults"), "TRIAL_KEY": (15, "trial chambers"), "OMINOUS_TRIAL_KEY": (5, "ominous trials"),
    "NETHERITE_UPGRADE_SMITHING_TEMPLATE": (5, "bastions; a copy costs 7 diamonds"),
}

SMELT = ("COAL", 1 / 8)  # fuel for one smelted item

# Crafted, smelted or traded items: what goes in, divided by how many come out.
CRAFTED: dict[str, tuple[list[tuple[str, float]], float]] = {
    "STICK": ([("OAK_PLANKS", 2)], 4), "TORCH": ([("COAL", 1), ("STICK", 1)], 4), "CHARCOAL": ([("OAK_LOG", 1), SMELT], 1),
    "BONE_MEAL": ([("BONE", 1)], 3), "PAPER": ([("SUGAR_CANE", 3)], 3), "BOOK": ([("PAPER", 3), ("LEATHER", 1)], 1),
    "BRICK": ([("CLAY_BALL", 1), SMELT], 1), "BRICKS": ([("BRICK", 4)], 1),
    "MUD_BRICKS": ([("MUD", 1), ("WHEAT", 0.25)], 1), "STONE_BRICKS": ([("STONE", 1)], 1),
    "SMOOTH_STONE": ([("STONE", 1), SMELT], 1), "POLISHED_ANDESITE": ([("ANDESITE", 1)], 1),
    "DEEPSLATE_TILES": ([("COBBLED_DEEPSLATE", 1)], 1), "SANDSTONE": ([("SAND", 4)], 1),
    "GLASS": ([("SAND", 1), SMELT], 1), "PRISMARINE_BRICKS": ([("PRISMARINE_SHARD", 9)], 1),
    "QUARTZ_BLOCK": ([("QUARTZ", 4)], 1), "GLOWSTONE": ([("GLOWSTONE_DUST", 4)], 1),
    "HAY_BLOCK": ([("WHEAT", 9)], 1), "DRIED_KELP": ([("KELP", 1), SMELT], 1),
    "DRIED_KELP_BLOCK": ([("DRIED_KELP", 9)], 1), "COPPER_BLOCK": ([("COPPER_INGOT", 9)], 1),
    "IRON_BLOCK": ([("IRON_INGOT", 9)], 1), "GOLD_BLOCK": ([("GOLD_INGOT", 9)], 1),
    "EMERALD_BLOCK": ([("EMERALD", 9)], 1), "IRON_NUGGET": ([("IRON_INGOT", 1)], 9),
    "GOLD_NUGGET": ([("GOLD_INGOT", 1)], 9),
    # food
    "BAKED_POTATO": ([("POTATO", 1), SMELT], 1), "COOKED_BEEF": ([("BEEF", 1), SMELT], 1),
    "COOKED_PORKCHOP": ([("PORKCHOP", 1), SMELT], 1), "COOKED_MUTTON": ([("MUTTON", 1), SMELT], 1),
    "COOKED_CHICKEN": ([("CHICKEN", 1)], 1), "COOKED_COD": ([("COD", 1), SMELT], 1),
    "COOKED_SALMON": ([("SALMON", 1), SMELT], 1), "BREAD": ([("WHEAT", 3)], 1),
    "PUMPKIN_PIE": ([("PUMPKIN", 1), ("SUGAR_CANE", 1), ("EGG", 1)], 1),
    "CAKE": ([("WHEAT", 3), ("SUGAR_CANE", 2), ("EGG", 1), ("IRON_INGOT", 0.3)], 1),
    "GOLDEN_CARROT": ([("GOLD_NUGGET", 8), ("CARROT", 1)], 1), "GOLDEN_APPLE": ([("GOLD_INGOT", 8), ("APPLE", 1)], 1),
    # dyes
    "WHITE_DYE": ([("BONE_MEAL", 1)], 1), "BLACK_DYE": ([("INK_SAC", 1)], 1), "RED_DYE": ([("POPPY", 1)], 1),
    "YELLOW_DYE": ([("DANDELION", 1)], 1), "BLUE_DYE": ([("CORNFLOWER", 1)], 1), "GREEN_DYE": ([("CACTUS", 1), SMELT], 1),
    "BROWN_DYE": ([("COCOA_BEANS", 1)], 1), "ORANGE_DYE": ([("RED_DYE", 1), ("YELLOW_DYE", 1)], 2),
    "PINK_DYE": ([("RED_DYE", 1), ("WHITE_DYE", 1)], 2), "LIME_DYE": ([("GREEN_DYE", 1), ("WHITE_DYE", 1)], 2),
    "GRAY_DYE": ([("BLACK_DYE", 1), ("WHITE_DYE", 1)], 2), "LIGHT_GRAY_DYE": ([("BLACK_DYE", 1), ("WHITE_DYE", 2)], 3),
    "LIGHT_BLUE_DYE": ([("BLUE_DYE", 1), ("WHITE_DYE", 1)], 2), "CYAN_DYE": ([("BLUE_DYE", 1), ("GREEN_DYE", 1)], 2),
    "PURPLE_DYE": ([("BLUE_DYE", 1), ("RED_DYE", 1)], 2), "MAGENTA_DYE": ([("PURPLE_DYE", 1), ("PINK_DYE", 1)], 2),
    # tools, blocks, gear
    "CHEST": ([("OAK_PLANKS", 8)], 1), "FURNACE": ([("COBBLESTONE", 8)], 1),
    "BLAST_FURNACE": ([("IRON_INGOT", 5), ("FURNACE", 1), ("SMOOTH_STONE", 3)], 1),
    "BUCKET": ([("IRON_INGOT", 3)], 1), "HOPPER": ([("IRON_INGOT", 5), ("CHEST", 1)], 1),
    "ANVIL": ([("IRON_INGOT", 31)], 1), "IRON_AXE": ([("IRON_INGOT", 3), ("STICK", 2)], 1),
    "IRON_PICKAXE": ([("IRON_INGOT", 3), ("STICK", 2)], 1), "SHIELD": ([("IRON_INGOT", 1), ("OAK_PLANKS", 6)], 1),
    "BOW": ([("STRING", 3), ("STICK", 3)], 1), "FISHING_ROD": ([("STRING", 2), ("STICK", 3)], 1),
    "LEAD": ([("STRING", 4), ("SLIME_BALL", 1)], 2), "LANTERN": ([("IRON_NUGGET", 8), ("TORCH", 1)], 1),
    "PISTON": ([("OAK_PLANKS", 3), ("COBBLESTONE", 4), ("IRON_INGOT", 1), ("REDSTONE", 1)], 1),
    "RAIL": ([("IRON_INGOT", 6), ("STICK", 1)], 16), "COMPASS": ([("IRON_INGOT", 4), ("REDSTONE", 1)], 1),
    "MAP": ([("PAPER", 8), ("COMPASS", 1)], 1), "BOOKSHELF": ([("OAK_PLANKS", 6), ("BOOK", 3)], 1),
    "SCAFFOLDING": ([("BAMBOO", 6), ("STRING", 1)], 6), "SMITHING_TABLE": ([("IRON_INGOT", 2), ("OAK_PLANKS", 4)], 1),
    "COMPOSTER": ([("OAK_PLANKS", 3.5)], 1), "CAMPFIRE": ([("STICK", 3), ("COAL", 1), ("OAK_LOG", 3)], 1),
    "ARMOR_STAND": ([("STICK", 6), ("SMOOTH_STONE", 0.5)], 1), "LODESTONE": ([("STONE_BRICKS", 8), ("IRON_INGOT", 1)], 1),
    "SPYGLASS": ([("AMETHYST_SHARD", 1), ("COPPER_INGOT", 2)], 1),
    "CRAFTER": ([("IRON_INGOT", 5), ("REDSTONE", 3), ("OAK_PLANKS", 8)], 1),
    "JUKEBOX": ([("DIAMOND", 1), ("OAK_PLANKS", 8)], 1),
    "BEACON": ([("NETHER_STAR", 1), ("OBSIDIAN", 3), ("GLASS", 5)], 1),
    "CONDUIT": ([("HEART_OF_THE_SEA", 1), ("NAUTILUS_SHELL", 8)], 1),
    "MACE": ([("HEAVY_CORE", 1), ("BREEZE_ROD", 1)], 1),
    "DIAMOND_AXE": ([("DIAMOND", 3), ("STICK", 2)], 1), "DIAMOND_PICKAXE": ([("DIAMOND", 3), ("STICK", 2)], 1),
    "DIAMOND_HOE": ([("DIAMOND", 2), ("STICK", 2)], 1),
    "ENCHANTING_TABLE": ([("DIAMOND", 2), ("OBSIDIAN", 4), ("BOOK", 1)], 1),
    "NETHERITE_SCRAP": ([("ANCIENT_DEBRIS", 1), SMELT], 1),
    "NETHERITE_INGOT": ([("NETHERITE_SCRAP", 4), ("GOLD_INGOT", 4)], 1),
    "NETHERITE_PICKAXE": ([("DIAMOND_PICKAXE", 1), ("NETHERITE_INGOT", 1),
                           ("NETHERITE_UPGRADE_SMITHING_TEMPLATE", 1)], 1),
    "BLAZE_POWDER": ([("BLAZE_ROD", 1)], 2), "WIND_CHARGE": ([("BREEZE_ROD", 1)], 4),
    "FIREWORK_ROCKET": ([("PAPER", 1), ("GUNPOWDER", 1)], 3),
    # villager trades (1.21, trade rebalance off)
    "EXPERIENCE_BOTTLE": ([("EMERALD", 3)], 1), "SADDLE": ([("EMERALD", 6)], 1), "NAME_TAG": ([("EMERALD", 20)], 1),
}

COLOURS = ["WHITE", "ORANGE", "MAGENTA", "LIGHT_BLUE", "YELLOW", "LIME", "PINK", "GRAY", "LIGHT_GRAY", "CYAN",
           "PURPLE", "BLUE", "BROWN", "GREEN", "RED", "BLACK"]
for _c in COLOURS:
    CRAFTED.setdefault(f"{_c}_CONCRETE", ([("SAND", 4), ("GRAVEL", 4), (f"{_c}_DYE", 1)], 8))
    CRAFTED.setdefault(f"{_c}_STAINED_GLASS", ([("GLASS", 8), (f"{_c}_DYE", 1)], 8))
    CRAFTED.setdefault(f"{_c}_TERRACOTTA", ([("TERRACOTTA", 1)], 1))  # badlands have it ready-coloured
    CRAFTED.setdefault(f"{_c}_WOOL", ([("WHITE_WOOL", 1), (f"{_c}_DYE", 1)], 1))
for _log in ["OAK", "SPRUCE", "BIRCH", "JUNGLE", "ACACIA", "DARK_OAK", "MANGROVE", "CHERRY", "PALE_OAK"]:
    CRAFTED.setdefault(f"{_log}_PLANKS", ([(f"{_log}_LOG", 1)], 4))
CRAFTED.pop("WHITE_WOOL", None)  # raw: sheep farm

# Items with no effort value on purpose: collectibles (sherds, trims, discs, heads, eggs, flowers) whose collection
# money comes from their rarity in generate_collections.py, not from a price.
NO_VALUE_SUFFIXES = ("_POTTERY_SHERD", "_ARMOR_TRIM_SMITHING_TEMPLATE")
NO_VALUE_PREFIXES = ("MUSIC_DISC_",)


def _crafted(material: str, seen: tuple[str, ...]) -> float | None:
    parts, out = CRAFTED[material]
    total = 0.0
    for part, count in parts:
        v = _value(part, seen + (material,))
        if v is None:
            return None
        total += v * count
    return total / out


def _value(material: str, seen: tuple[str, ...] = ()) -> float | None:
    if material in seen:
        raise ValueError(f"recipe loop: {' -> '.join(seen + (material,))}")
    if material in RAW:
        return WAGE / RAW[material][0]
    if material in CRAFTED:
        return _crafted(material, seen)
    return None


_CACHE: dict[str, float | None] = {}


def value(material: str) -> float | None:
    """Effort value of one item (sell-value terms), or None when the list gives it no value."""
    if material not in _CACHE:
        _CACHE[material] = _value(material)
    return _CACHE[material]


def how(material: str) -> str:
    """Short note on where the value comes from, for reports."""
    if material in RAW:
        rate, note = RAW[material]
        return f"{rate:g}/h: {note}"
    if material in CRAFTED:
        parts, out = CRAFTED[material]
        made = " + ".join(f"{c:g} {p.lower()}" for p, c in parts)
        return f"({made})" + (f" / {out:g}" if out != 1 else "")
    return "no value (collectible: rarity money)"
