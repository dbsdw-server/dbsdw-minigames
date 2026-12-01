#!/usr/bin/env python3
"""Generate DbsdwCollections' collections.yml: four categories of items and creatures with rarity classes.

Usage: python3 tools/collections/generate_collections.py [--out collections/src/main/resources/collections.yml]

A rarity sets the amounts for levels I-V and the money per level. Names come from Minecraft itself in game,
so this file only lists material and entity names.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "economy"))
import prices  # noqa: E402

# Money per level for an item with an effort value (tools/economy/effort.py): this share of the value of the level's
# amount, at least the rarity's money (so cheap bulk items still pay something).
COLLECT_RATE = 0.05
# No level pays more than this many times its rarity's money (the same outlier cap the quests use).
MAX_OVER_RARITY = 2.0

RARITIES = {
    # amounts per level, money per level
    "bulk": ([256, 1024, 4096, 16384, 65536], [50, 150, 400, 1000, 2500]),
    "common": ([64, 256, 1024, 4096, 16384], [50, 150, 400, 1000, 2500]),
    "uncommon": ([16, 64, 256, 1024, 4096], [75, 200, 500, 1250, 3000]),
    "scarce": ([4, 16, 64, 256, 1024], [150, 400, 1000, 2500, 6000]),
    "rare": ([1, 3, 8, 20, 50], [500, 1200, 3000, 7000, 15000]),
    "unique": ([1], [25000]),
    "mob": ([10, 50, 250, 1000, 5000], [100, 300, 800, 2000, 5000]),
    "tough": ([5, 25, 100, 400, 1500], [250, 600, 1500, 4000, 10000]),
    "boss": ([1, 3, 5, 10, 25], [5000, 10000, 20000, 40000, 80000]),
}
COLOURS = ["WHITE", "ORANGE", "MAGENTA", "LIGHT_BLUE", "YELLOW", "LIME", "PINK", "GRAY", "LIGHT_GRAY", "CYAN",
           "PURPLE", "BLUE", "BROWN", "GREEN", "RED", "BLACK"]
WOODS = ["OAK", "SPRUCE", "BIRCH", "JUNGLE", "ACACIA", "DARK_OAK", "MANGROVE", "CHERRY", "PALE_OAK"]


def resources() -> dict[str, str]:
    items: dict[str, str] = {}
    for name in ["COBBLESTONE", "COBBLED_DEEPSLATE", "DIRT", "NETHERRACK"]:
        items[name] = "bulk"
    for name in ["STONE", "ANDESITE", "DIORITE", "GRANITE", "TUFF", "CALCITE", "SAND", "RED_SAND", "GRAVEL", "MUD",
                 "BLACKSTONE", "BASALT", "SOUL_SAND", "SOUL_SOIL", "END_STONE", "SNOWBALL", "ICE", "CLAY_BALL", "FLINT",
                 "COAL", "RAW_IRON", "IRON_INGOT", "RAW_COPPER", "COPPER_INGOT", "REDSTONE", "QUARTZ",
                 "DRIPSTONE_BLOCK", "MOSS_BLOCK", "STICK"]:
        items[name] = "common"
    for wood in WOODS:
        items[f"{wood}_LOG"] = "common"
    for name in ["CRIMSON_STEM", "WARPED_STEM", "BAMBOO"]:
        items[name] = "common"
    for name in ["WHEAT", "WHEAT_SEEDS", "CARROT", "POTATO", "BEETROOT", "MELON_SLICE", "PUMPKIN", "SUGAR_CANE", "KELP",
                 "CACTUS", "APPLE", "EGG", "BEEF", "PORKCHOP", "CHICKEN", "MUTTON", "COD", "SALMON",
                 "ROTTEN_FLESH", "BONE", "STRING", "GUNPOWDER", "LEATHER", "FEATHER", "ARROW"]:
        items[name] = "common"
    for name in ["RAW_GOLD", "GOLD_INGOT", "LAPIS_LAZULI", "GLOWSTONE_DUST", "AMETHYST_SHARD", "OBSIDIAN", "PACKED_ICE",
                 "MAGMA_BLOCK", "COCOA_BEANS", "NETHER_WART", "SWEET_BERRIES", "GLOW_BERRIES", "HONEYCOMB",
                 "RABBIT", "SPIDER_EYE", "ENDER_PEARL", "SLIME_BALL", "INK_SAC", "GLOW_INK_SAC", "RABBIT_HIDE",
                 "TROPICAL_FISH", "PUFFERFISH", "BLAZE_ROD", "MAGMA_CREAM", "PRISMARINE_SHARD", "CRYING_OBSIDIAN"]:
        items[name] = "uncommon"
    for name in ["DIAMOND", "EMERALD", "GHAST_TEAR", "PHANTOM_MEMBRANE", "PRISMARINE_CRYSTALS", "SHULKER_SHELL",
                 "BREEZE_ROD", "ARMADILLO_SCUTE", "TURTLE_SCUTE", "HONEY_BOTTLE", "NAUTILUS_SHELL"]:
        items[name] = "scarce"
    for name in ["NETHERITE_SCRAP", "NETHERITE_INGOT", "ECHO_SHARD"]:
        items[name] = "rare"
    return items


def decorative() -> dict[str, str]:
    items: dict[str, str] = {}
    for colour in COLOURS:
        items[f"{colour}_DYE"] = "uncommon"
        items[f"{colour}_WOOL"] = "uncommon"
        items[f"{colour}_CONCRETE"] = "uncommon"
        items[f"{colour}_TERRACOTTA"] = "uncommon"
        items[f"{colour}_STAINED_GLASS"] = "uncommon"
    for flower in ["DANDELION", "POPPY", "BLUE_ORCHID", "ALLIUM", "AZURE_BLUET", "RED_TULIP", "ORANGE_TULIP",
                   "WHITE_TULIP", "PINK_TULIP", "OXEYE_DAISY", "CORNFLOWER", "LILY_OF_THE_VALLEY", "SUNFLOWER",
                   "LILAC", "ROSE_BUSH", "PEONY", "PINK_PETALS", "TORCHFLOWER", "PITCHER_PLANT"]:
        items[flower] = "uncommon"
    for name in ["WITHER_ROSE", "SPORE_BLOSSOM"]:
        items[name] = "rare"
    for sherd in ["ANGLER", "ARCHER", "ARMS_UP", "BLADE", "BREWER", "BURN", "DANGER", "EXPLORER", "FLOW", "FRIEND",
                  "GUSTER", "HEART", "HEARTBREAK", "HOWL", "MINER", "MOURNER", "PLENTY", "PRIZE", "SCRAPE", "SHEAF",
                  "SHELTER", "SKULL", "SNORT"]:
        items[f"{sherd}_POTTERY_SHERD"] = "rare"
    for trim in ["COAST", "DUNE", "EYE", "HOST", "RAISER", "RIB", "SENTRY", "SHAPER", "SILENCE", "SNOUT", "SPIRE",
                 "TIDE", "VEX", "WARD", "WAYFINDER", "WILD", "FLOW", "BOLT"]:
        items[f"{trim}_ARMOR_TRIM_SMITHING_TEMPLATE"] = "rare"
    return items


def rare() -> dict[str, str]:
    items: dict[str, str] = {}
    for disc in ["13", "CAT", "BLOCKS", "CHIRP", "FAR", "MALL", "MELLOHI", "STAL", "STRAD", "WARD", "11", "WAIT",
                 "OTHERSIDE", "5", "PIGSTEP", "RELIC", "CREATOR", "CREATOR_MUSIC_BOX", "PRECIPICE"]:
        items[f"MUSIC_DISC_{disc}"] = "rare"
    for name in ["ZOMBIE_HEAD", "SKELETON_SKULL", "CREEPER_HEAD", "WITHER_SKELETON_SKULL", "PIGLIN_HEAD",
                 "HEART_OF_THE_SEA", "TOTEM_OF_UNDYING", "ENCHANTED_GOLDEN_APPLE", "TRIDENT", "NAME_TAG", "SADDLE",
                 "IRON_HORSE_ARMOR", "GOLDEN_HORSE_ARMOR", "DIAMOND_HORSE_ARMOR", "SPONGE", "GOAT_HORN", "TRIAL_KEY",
                 "OMINOUS_TRIAL_KEY", "OMINOUS_BOTTLE", "WIND_CHARGE", "ENCHANTED_BOOK", "EXPERIENCE_BOTTLE",
                 "NETHERITE_UPGRADE_SMITHING_TEMPLATE", "DISC_FRAGMENT_5", "SNIFFER_EGG", "TURTLE_EGG", "NETHER_STAR"]:
        items[name] = "rare"
    for name in ["DRAGON_EGG", "DRAGON_HEAD", "ELYTRA", "HEAVY_CORE", "MACE"]:
        items[name] = "unique"
    return items


def creatures() -> dict[str, str]:
    mobs: dict[str, str] = {}
    for name in ["ZOMBIE", "SKELETON", "CREEPER", "SPIDER", "CAVE_SPIDER", "SLIME", "DROWNED", "HUSK", "STRAY",
                 "PHANTOM", "SILVERFISH", "ZOMBIFIED_PIGLIN", "MAGMA_CUBE", "PILLAGER", "BOGGED",
                 "COW", "PIG", "SHEEP", "CHICKEN", "RABBIT", "SQUID", "COD", "SALMON"]:
        mobs[name] = "mob"
    for name in ["ENDERMAN", "WITCH", "ENDERMITE", "VINDICATOR", "VEX", "GUARDIAN", "BLAZE", "GHAST",
                 "WITHER_SKELETON", "PIGLIN", "HOGLIN", "ZOGLIN", "SHULKER", "BREEZE", "CREAKING", "GLOW_SQUID",
                 "ZOMBIE_VILLAGER", "PIGLIN_BRUTE", "EVOKER", "RAVAGER"]:
        mobs[name] = "tough"
    for name in ["ELDER_GUARDIAN", "WARDEN", "WITHER", "ENDER_DRAGON"]:
        mobs[name] = "boss"
    return mobs


def level_money(material: str, rarity: str) -> list[int] | None:
    """Money per level from the effort value, or None to use the rarity's money."""
    worth = prices.value(material)
    if worth is None:
        return None
    levels, base = RARITIES[rarity]
    money, last = [], 0
    for amount, floor in zip(levels, base):
        value = min(prices.nice(max(floor, amount * worth * COLLECT_RATE)), prices.nice(floor * MAX_OVER_RARITY))
        value = max(value, last + 10)
        money.append(value)
        last = value
    return money if money != base else None


CATEGORIES = [
    ("resources", "IRON_INGOT", 25000, resources, "items"),
    ("decorative", "PINK_TULIP", 40000, decorative, "items"),
    ("rare", "MUSIC_DISC_CAT", 100000, rare, "items"),
    ("creatures", "ZOMBIE_HEAD", 60000, creatures, "creatures"),
]


def main() -> None:
    root = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", type=Path, default=root / "collections/src/main/resources/collections.yml")
    args = parser.parse_args()
    lines = ["# DbsdwCollections. GENERATED by tools/collections/generate_collections.py: change the script, not this file.",
             "# An item counts when picked up, crafted or smelted (or carried); a creature when defeated.",
             "# A rarity sets the amounts for levels I-V and the money per level.", "rarities:"]
    for name, (levels, money) in RARITIES.items():
        lines.append(f"  {name}: {{levels: {levels}, money: {money}}}")
    lines.append("categories:")
    seen: set[str] = set()
    total = 0
    for key, icon, bonus, build, kind in CATEGORIES:
        entries = build()
        lines += [f"  {key}:", f"    icon: {icon}", f"    complete-money: {bonus}", f"    {kind}:"]
        for subject, rarity in entries.items():
            ident = f"{kind}:{subject}"
            if ident in seen:
                raise SystemExit(f"{subject} is in two categories")
            seen.add(ident)
            money = level_money(subject, rarity) if kind == "items" else None
            lines.append(f"      {subject}: {{rarity: {rarity}, money: {money}}}" if money else f"      {subject}: {rarity}")
        total += len(entries)
        print(f"  {key}: {len(entries)}")
    args.out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"wrote {args.out}: {total} entries")


if __name__ == "__main__":
    main()
