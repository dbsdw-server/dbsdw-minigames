#!/usr/bin/env python3
"""Generate DbsdwQuests' quests.yml: story quests from beginner to master, a daily pool and a weekly pool.

Usage: python3 tools/quests/generate_quests.py [--out quests/src/main/resources/quests.yml]

Quests are built from families (ores, wood, crops, mobs, ...) with amounts that grow per tier. Names of blocks,
items and mobs use Minecraft's own translations (<lang:...>), so every player reads them in their client language;
our own words are written in English and Dutch. The output is deterministic: same script, same file.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "economy"))
import prices  # noqa: E402

TIERS = ["beginner", "apprentice", "skilled", "expert", "master"]
ROMAN = ["I", "II", "III", "IV", "V"]
# Money: worked out from effort values (tools/economy/effort.py via prices.py), see reward_parts() and finalize().
BASE = [100, 300, 800, 2000, 5000]      # per quest, by tier
EFFORT = [150, 400, 1000, 2500, 6000]   # per goal that yields nothing to sell (travel, advancements, XP, armour)
POOL_FACTOR = {"story": 1.0, "daily": 0.5, "weekly": 1.5}
PROCESS_RATE = 0.15                     # crafting, smelting, placing: the materials go in, so a small share
# Perks for milestone quests: EssentialsC commands that default players do not have (checked 2026-12-01).
PERKS = {
    "apprentice": ("essentialsc.craftingtable", "/craftingtable"),
    "skilled": ("essentialsc.stonecutter", "/stonecutter"),
    "expert": ("essentialsc.enderchest", "/enderchest"),
    "master": ("essentialsc.anvil", "/anvil"),
}
KM = 100_000  # statistics count centimetres

QUESTS: list[dict] = []
IDS: set[str] = set()
UNPRICED: set[str] = set()


def b(name: str) -> str:
    return f"<lang:block.minecraft.{name.lower()}>"


def i(name: str) -> str:
    return f"<lang:item.minecraft.{name.lower()}>"


def e(name: str) -> str:
    return f"<lang:entity.minecraft.{name.lower()}>"


def t(en: str, nl: str) -> dict:
    return {"en": en, "nl": nl}


def worth(material: str, units: float, rate: float) -> float:
    value = prices.value(material)
    if value is None:
        UNPRICED.add(material)
        return 0.0
    return value * units * rate


def reward_parts(tier: int, goals: list[dict], pool: str) -> tuple[float, float]:
    """(work, hand-in): base + gathered produce + effort for goals without produce, and what hand-ins pay."""
    total = BASE[tier]
    handed_in = 0.0
    for g in goals:
        total += g.get("_worth", 0.0) + g.get("_effort", 0) * EFFORT[tier]
        handed_in += g.get("_deliver", 0.0)
    # The pool factor scales the work part only: a hand-in always pays its full rate.
    return total * POOL_FACTOR[pool], handed_in


# Money levels per pool and tier: finalize() scales the work part of every quest in a group so the group's median
# lands on this, then caps any quest at MAX_OVER_MEDIAN x the median. The medians are the ones players got before
# the effort values (2026-12-01); the owner chose to keep them and cut the outliers.
TARGET_MEDIAN = {"story": [385, 950, 1900, 7000, 17000], "daily": [120, 350, 900, 2200, 5500],
                 "weekly": [600, 1600, 4200, 10000, 25000]}
MAX_OVER_MEDIAN = 2.0


ITEM_SHARE = 0.5  # reward items are worth at most this share of the quest's money (shop sell value)
SWAP_DOWN = {"NETHERITE_INGOT": "NETHERITE_SCRAP 1", "NETHERITE_SCRAP": "DIAMOND 4", "DIAMOND": "IRON_INGOT 8",
             "GOLDEN_APPLE": "GOLDEN_CARROT 8", "EMERALD": "GOLD_INGOT 4", "EXPERIENCE_BOTTLE": "LAPIS_LAZULI 16"}


def cap_items(items: list[str], money: int) -> list[str]:
    """Halves amounts (and swaps single expensive items for cheaper ones) until the items fit ITEM_SHARE of money."""
    parsed = []
    for entry in items:
        material, _, count = entry.partition(" ")
        parsed.append([material, int(count or 1)])

    def value() -> float:
        return sum((prices.value(m) or 0) * n for m, n in parsed)

    for _ in range(20):
        if value() <= money * ITEM_SHARE:
            break
        parsed.sort(key=lambda it: -(prices.value(it[0]) or 0) * it[1])
        top = parsed[0]
        if top[1] > 1:
            top[1] //= 2
        elif top[0] in SWAP_DOWN:
            material, count = SWAP_DOWN[top[0]].split()
            parsed[0] = [material, int(count)]
        else:
            parsed.pop(0)
            if not parsed:
                break
    return [f"{m} {n}" for m, n in parsed]


def quest(qid: str, tier: int, theme: str, icon: str, name: dict, desc: dict, goals: list[dict],
          money: int | None = None, items: list[str] | None = None, perk: str | None = None,
          pool: str = "story") -> None:
    if qid in IDS:
        raise SystemExit(f"duplicate quest id {qid}")
    IDS.add(qid)
    reward: dict = {}
    if perk:
        permission, label = PERKS[perk]
        reward["perks"] = [{"permission": permission, "name": t(label, label)}]
    clean = [{k: v for k, v in g.items() if not k.startswith("_")} for g in goals]
    entry = {"tier": TIERS[tier], "theme": theme, "icon": icon, "name": name, "description": desc,
             "goals": {f"g{n + 1}": g for n, g in enumerate(clean)}, "reward": reward}
    if pool != "story":
        entry["pool"] = pool
    parts = (money, 0.0) if money is not None else reward_parts(tier, goals, pool)
    QUESTS.append({"id": qid, **entry, "_parts": parts, "_fixed": money is not None, "_items": items or []})


def _money(parts: tuple[float, float], scale: float) -> int:
    return prices.nice(parts[0] * scale + parts[1])


def finalize() -> None:
    """Sets every quest's money and items: per pool and tier, scales the work part so the median meets
    TARGET_MEDIAN, caps outliers at MAX_OVER_MEDIAN x that median, then fits the reward items to the money."""
    for pool, medians in TARGET_MEDIAN.items():
        for tier, target in enumerate(medians):
            group = [q for q in QUESTS if q.get("pool", "story") == pool and q["tier"] == TIERS[tier] and not q["_fixed"]]
            if not group:
                continue
            low, high = 0.01, 100.0
            for _ in range(60):  # the median grows with the scale: bisect for the target
                mid = (low * high) ** 0.5
                if sorted(_money(q["_parts"], mid) for q in group)[len(group) // 2] < target:
                    low = mid
                else:
                    high = mid
            cap = prices.nice(target * MAX_OVER_MEDIAN)
            for q in group:
                q["_money"] = min(_money(q["_parts"], high), cap)
    for q in QUESTS:
        money = q.pop("_money", None)
        if money is None:
            money = prices.nice(q["_parts"][0]) if q["_fixed"] else _money(q["_parts"], 1.0)
        reward = {"money": money}
        items = cap_items(q.pop("_items"), money)
        if items:
            reward["items"] = items
        reward.update(q["reward"])
        q["reward"] = reward
        q.pop("_parts")
        q.pop("_fixed")


def valued(goal: dict, amount: int, produce: tuple | None, effort: float) -> dict:
    """produce = (material, units per counted thing[, rate]): paid as gathered produce; otherwise effort."""
    if produce and prices.value(produce[0]) is not None:
        material, units, *rate = produce
        goal["_worth"] = worth(material, units * amount, rate[0] if rate else prices.GATHER_RATE)
    else:
        if produce:
            UNPRICED.add(produce[0])
        goal["_effort"] = effort
    return goal


def stat(stat_name: str, of: list[str] | None, amount: int, text: dict, per: int = 1,
         produce: tuple | None = None, effort: float = 1) -> dict:
    g: dict = {"stat": stat_name, "amount": amount, "text": text}
    if of:
        g["of"] = of
    if per != 1:
        g["per"] = per
    return valued(g, amount, produce, effort)


def counter(name: str | list[str], amount: int, text: dict, per: int = 1,
            produce: tuple | None = None, effort: float = 1) -> dict:
    g: dict = {"counter": name, "amount": amount, "text": text}
    if per != 1:
        g["per"] = per
    return valued(g, amount, produce, effort)


def deliver(material: str, amount: int, text: dict) -> dict:
    pay = prices.deliver_pay(material)
    if pay is None:
        UNPRICED.add(material)
    return {"deliver": material, "amount": amount, "text": text, "_deliver": (pay or 0.0) * amount}


def adv(key: str, text: dict, effort: float = 1) -> dict:
    return {"advancement": key, "text": text, "_effort": effort}


def scale(base: int, step: int, factors=(1, 3, 8, 20, 50)) -> int:
    return base * factors[step]


# ---- story families ------------------------------------------------------------------------------------------------

ORES = [
    # key, ores, smelted (or None), delivered (material, is_block), tiers, base, en, nl, icon
    ("coal", ["COAL_ORE", "DEEPSLATE_COAL_ORE"], None, "COAL", range(0, 3), 32, "Coal", "Steenkool", "COAL"),
    ("copper", ["COPPER_ORE", "DEEPSLATE_COPPER_ORE"], "copper_ingot", "COPPER_INGOT", range(0, 3), 32, "Copper", "Koper", "COPPER_INGOT"),
    ("iron", ["IRON_ORE", "DEEPSLATE_IRON_ORE"], "iron_ingot", "IRON_INGOT", range(0, 4), 16, "Iron", "IJzer", "IRON_INGOT"),
    ("gold", ["GOLD_ORE", "DEEPSLATE_GOLD_ORE", "NETHER_GOLD_ORE"], "gold_ingot", "GOLD_INGOT", range(1, 4), 16, "Gold", "Goud", "GOLD_INGOT"),
    ("redstone", ["REDSTONE_ORE", "DEEPSLATE_REDSTONE_ORE"], None, "REDSTONE", range(1, 4), 24, "Redstone", "Redstone", "REDSTONE"),
    ("lapis", ["LAPIS_ORE", "DEEPSLATE_LAPIS_ORE"], None, "LAPIS_LAZULI", range(1, 4), 16, "Lapis", "Lapis", "LAPIS_LAZULI"),
    ("diamond", ["DIAMOND_ORE", "DEEPSLATE_DIAMOND_ORE"], None, "DIAMOND", range(2, 5), 8, "Diamond", "Diamant", "DIAMOND"),
    ("emerald", ["EMERALD_ORE", "DEEPSLATE_EMERALD_ORE"], None, "EMERALD", range(2, 5), 4, "Emerald", "Smaragd", "EMERALD"),
    ("quartz", ["NETHER_QUARTZ_ORE"], None, "QUARTZ", range(2, 4), 64, "Quartz", "Kwarts", "QUARTZ"),
    ("debris", ["ANCIENT_DEBRIS"], "netherite_scrap", "NETHERITE_SCRAP", range(3, 5), 4, "Netherite", "Netheriet", "NETHERITE_SCRAP"),
]
# What mining one ore block yields on average (no Fortune).
ORE_YIELD = {"coal": ("COAL", 1), "copper": ("RAW_COPPER", 3.5), "iron": ("RAW_IRON", 1), "gold": ("RAW_GOLD", 1),
             "redstone": ("REDSTONE", 4.5), "lapis": ("LAPIS_LAZULI", 6), "diamond": ("DIAMOND", 1),
             "emerald": ("EMERALD_ORE", 1), "quartz": ("QUARTZ", 1), "debris": ("ANCIENT_DEBRIS", 1)}
ORE_WORDS = [("Finder", "zoeker"), ("Digger", "graver"), ("Miner", "mijner"), ("Expert", "expert"), ("Legend", "legende")]
ORE_REWARD = ["TORCH 32", "IRON_PICKAXE 1", "GOLDEN_APPLE 2", "DIAMOND 4", "NETHERITE_INGOT 1"]


def ores() -> None:
    for key, blocks, smelted, drop, tiers, base, en, nl, icon in ORES:
        for step, tier in enumerate(tiers):
            mined = scale(base, step)
            goals = [stat("MINE_BLOCK", blocks, mined, t(f"Mine {en.lower()} ore", f"Mine {nl.lower()}erts"),
                          produce=ORE_YIELD[key])]
            if smelted:
                goals.append(counter(f"smelted/{smelted}", mined // 2, t(f"Smelt {i(smelted)}", f"Smelt {i(smelted)}"),
                                     produce=(smelted.upper(), 1, PROCESS_RATE)))
            goals.append(deliver(drop, max(1, mined // 4), t(f"Hand in {i(drop)}", f"Lever {i(drop)} in")))
            word_en, word_nl = ORE_WORDS[tier]
            quest(f"ore-{key}-{step + 1}", tier, "mining", icon,
                  t(f"{en} {word_en}", f"{nl}{word_nl}"),
                  t(f"Dig for {en.lower()} and bring some back.", f"Graaf naar {nl.lower()} en breng wat mee terug."),
                  goals, items=[ORE_REWARD[tier]])


WOODS = [("oak", "Oak", "Eiken"), ("spruce", "Spruce", "Sparren"), ("birch", "Birch", "Berken"),
         ("jungle", "Jungle", "Jungle"), ("acacia", "Acacia", "Acacia"), ("dark_oak", "Dark Oak", "Donkereiken"),
         ("mangrove", "Mangrove", "Mangrove"), ("cherry", "Cherry", "Kersen"), ("pale_oak", "Pale Oak", "Bleekeiken")]
WOOD_WORDS = [("Grove", "bosje"), ("Lumberyard", "houtzagerij"), ("Forest Keeper", "boswachter")]


def wood() -> None:
    for key, en, nl in WOODS:
        for step in range(3):
            log = f"{key.upper()}_LOG"
            planks = f"{key.upper()}_PLANKS"
            word_en, word_nl = WOOD_WORDS[step]
            quest(f"wood-{key}-{step + 1}", step, "woodcutting", log,
                  t(f"{en} {word_en}", f"{nl} {word_nl}" if step else f"{nl}{word_nl}"),
                  t(f"Chop {en.lower()} trees and plant new ones.", f"Hak {nl.lower()} bomen en plant nieuwe."),
                  [stat("MINE_BLOCK", [log], [64, 256, 1024][step], t(f"Chop {b(log)}", f"Hak {b(log)}"), produce=(log, 1)),
                   counter("trees_planted", [8, 32, 128][step], t("Plant saplings", "Plant boompjes")),
                   deliver(planks, [64, 128, 256][step], t(f"Hand in {b(planks)}", f"Lever {b(planks)} in"))],
                  items=[["BREAD 16", "IRON_AXE 1", "DIAMOND_AXE 1"][step]])


CROPS = [
    # key, harvest goal, delivered, tiers, base harvest, en, nl, icon
    ("wheat", ("counter", "harvested/wheat"), "HAY_BLOCK", range(0, 4), 64, "Wheat", "Tarwe", "WHEAT"),
    ("carrots", ("counter", "harvested/carrots"), "CARROT", range(0, 4), 64, "Carrot", "Wortel", "CARROT"),
    ("potatoes", ("counter", "harvested/potatoes"), "BAKED_POTATO", range(0, 4), 64, "Potato", "Aardappel", "POTATO"),
    ("beetroots", ("counter", "harvested/beetroots"), "BEETROOT", range(0, 4), 48, "Beetroot", "Biet", "BEETROOT"),
    ("melon", ("stat", "MELON"), "MELON_SLICE", range(0, 3), 32, "Melon", "Meloen", "MELON_SLICE"),
    ("pumpkin", ("stat", "PUMPKIN"), "PUMPKIN_PIE", range(0, 3), 32, "Pumpkin", "Pompoen", "PUMPKIN"),
    ("sugar_cane", ("stat", "SUGAR_CANE"), "PAPER", range(0, 3), 64, "Sugar Cane", "Suikerriet", "SUGAR_CANE"),
    ("cocoa", ("counter", "harvested/cocoa"), "COCOA_BEANS", range(1, 4), 32, "Cocoa", "Cacao", "COCOA_BEANS"),
    ("nether_wart", ("counter", "harvested/nether_wart"), "NETHER_WART", range(2, 5), 48, "Nether Wart", "Netherwrat", "NETHER_WART"),
    ("sweet_berries", ("counter", "harvested/sweet_berry_bush"), "SWEET_BERRIES", range(0, 3), 32, "Berry", "Bessen", "SWEET_BERRIES"),
    ("bamboo", ("stat", "BAMBOO"), "BAMBOO", range(1, 3), 128, "Bamboo", "Bamboe", "BAMBOO"),
    ("kelp", ("stat", "KELP_PLANT"), "DRIED_KELP_BLOCK", range(1, 4), 64, "Kelp", "Kelp", "KELP"),
    ("cactus", ("stat", "CACTUS"), "GREEN_DYE", range(0, 2), 32, "Cactus", "Cactus", "CACTUS"),
]
BLOCK_DROPS = {"HAY_BLOCK", "DRIED_KELP_BLOCK", "BAMBOO"}


def name(material: str) -> str:
    return b(material) if material in BLOCK_DROPS else i(material)


# What one harvest yields on average.
CROP_YIELD = {"wheat": ("WHEAT", 1), "carrots": ("CARROT", 2.5), "potatoes": ("POTATO", 2.5), "beetroots": ("BEETROOT", 1),
              "melon": ("MELON_SLICE", 5), "pumpkin": ("PUMPKIN", 1), "sugar_cane": ("SUGAR_CANE", 1),
              "cocoa": ("COCOA_BEANS", 2.5), "nether_wart": ("NETHER_WART", 2.5), "sweet_berries": ("SWEET_BERRIES", 2.5),
              "bamboo": ("BAMBOO", 1), "kelp": ("KELP", 1), "cactus": ("CACTUS", 1)}
# Delivered items that hold several harvests (a hay bale is 9 wheat).
PER_DELIVERED = {"HAY_BLOCK": 9, "DRIED_KELP_BLOCK": 9}


def hand_in(harvested: int, per_harvest: float, delivered: str) -> int:
    """A quarter of what the harvests yield, in delivered items."""
    units = PER_DELIVERED.get(delivered, 1)
    return max(1 if units > 1 else 4, int(harvested * per_harvest * 0.25 / units))


FARM_WORDS = [("Patch", "veldje"), ("Field", "akker"), ("Farm", "boerderij"), ("Estate", "landgoed"), ("Empire", "imperium")]


def crops() -> None:
    for key, (kind, target), drop, tiers, base, en, nl, icon in CROPS:
        for step, tier in enumerate(tiers):
            amount = scale(base, step)
            text = t(f"Harvest ripe {en.lower()}", f"Oogst rijpe {nl.lower()}")
            produce = CROP_YIELD[key]
            harvest = (counter(target, amount, text, produce=produce) if kind == "counter"
                       else stat("MINE_BLOCK", [target], amount, text, produce=produce))
            word_en, word_nl = FARM_WORDS[tier]
            quest(f"crop-{key}-{step + 1}", tier, "farming", icon,
                  t(f"{en} {word_en}", f"{nl}{word_nl}"),
                  t(f"Grow {en.lower()} and keep the harvest coming.", f"Kweek {nl.lower()} en blijf oogsten."),
                  [harvest, deliver(drop, hand_in(amount, produce[1], drop), t(f"Hand in {name(drop)}", f"Lever {name(drop)} in"))],
                  items=[["BONE_MEAL 16", "BONE_MEAL 64", "GOLDEN_CARROT 16", "DIAMOND_HOE 1", "NETHERITE_INGOT 1"][tier]])


MOBS = [
    # entity, delivered drop (or None), tiers, base kills
    ("ZOMBIE", "ROTTEN_FLESH", range(0, 4), 20), ("SKELETON", "BONE", range(0, 4), 20),
    ("SPIDER", "STRING", range(0, 3), 15), ("CREEPER", "GUNPOWDER", range(0, 4), 15),
    ("ENDERMAN", "ENDER_PEARL", range(1, 5), 8), ("WITCH", "GLOWSTONE_DUST", range(2, 4), 5),
    ("SLIME", "SLIME_BALL", range(1, 4), 10), ("DROWNED", None, range(1, 4), 15),
    ("HUSK", None, range(1, 3), 15), ("STRAY", None, range(1, 3), 15),
    ("PILLAGER", None, range(2, 5), 10), ("PHANTOM", "PHANTOM_MEMBRANE", range(2, 4), 5),
    ("BLAZE", "BLAZE_ROD", range(2, 5), 8), ("GHAST", "GHAST_TEAR", range(2, 5), 3),
    ("WITHER_SKELETON", "COAL", range(2, 5), 10), ("MAGMA_CUBE", "MAGMA_CREAM", range(2, 4), 6),
    ("HOGLIN", "LEATHER", range(2, 4), 6), ("PIGLIN_BRUTE", None, range(3, 5), 3),
    ("GUARDIAN", "PRISMARINE_SHARD", range(3, 5), 20), ("SHULKER", "SHULKER_SHELL", range(3, 5), 4),
    ("VINDICATOR", "EMERALD", range(3, 5), 5), ("EVOKER", "TOTEM_OF_UNDYING", range(3, 5), 1),
    ("BREEZE", "BREEZE_ROD", range(3, 5), 4), ("RAVAGER", "SADDLE", range(4, 5), 2),
    ("WARDEN", None, range(4, 5), 1), ("ELDER_GUARDIAN", None, range(4, 5), 3),
]
HUNT_WORDS = [("Hunter", "jager"), ("Slayer", "doder"), ("Bane", "vloek"), ("Nemesis", "aartsvijand"), ("Doom", "ondergang")]


def mobs() -> None:
    for entity, drop, tiers, base in MOBS:
        for step, tier in enumerate(tiers):
            kills = scale(base, step, (1, 3, 6, 12, 25))
            goals = [stat("KILL_ENTITY", [entity], kills, t(f"Defeat {e(entity)}", f"Versla {e(entity)}"),
                          produce=(drop, 1) if drop else None, effort=1 if tier < 4 else 2)]
            if drop:
                goals.append(deliver(drop, max(1, kills // 2 if drop != "TOTEM_OF_UNDYING" else 1),
                                     t(f"Hand in {i(drop)}", f"Lever {i(drop)} in")))
            if tier >= 3:
                goals.append(stat("MOB_KILLS", None, [0, 0, 0, 1500, 5000][tier], t("Defeat any mobs", "Versla mobs")))
            word_en, word_nl = HUNT_WORDS[tier]
            name_en = f"{e(entity)} {word_en}"
            quest(f"hunt-{entity.lower()}-{step + 1}", tier, "combat", "IRON_SWORD" if tier < 3 else "DIAMOND_SWORD",
                  t(name_en, f"{e(entity)}-{word_nl}"),
                  t("Thin out the monsters around your home.", "Hou de monsters rond je huis in toom."),
                  goals, items=[["BREAD 16", "ARROW 64", "GOLDEN_APPLE 2", "DIAMOND 6", "NETHERITE_INGOT 1"][tier]])


def fishing() -> None:
    fish = ["COD", "SALMON", "TROPICAL_FISH", "PUFFERFISH", "SALMON"]
    names = [t("Bobber Watcher", "Dobberkijker"), t("Patient Angler", "Geduldige visser"),
             t("Sea Harvester", "Zee-oogster"), t("Master Angler", "Meestervisser"), t("Lord of the Tides", "Heer van de getijden")]
    for tier in range(5):
        goals = [stat("FISH_CAUGHT", None, [10, 50, 150, 400, 1000][tier], t("Catch fish", "Vang vissen"), produce=("COD", 1)),
                 deliver(fish[tier], [5, 16, 16, 8, 64][tier], t(f"Hand in {i(fish[tier])}", f"Lever {i(fish[tier])} in"))]
        if tier == 0:
            goals.append(adv("minecraft:husbandry/fishy_business", t("Catch your first fish", "Vang je eerste vis")))
        if tier == 2:
            goals.append(adv("minecraft:husbandry/tactical_fishing", t("Catch a fish with a bucket", "Vang een vis met een emmer")))
        quest(f"fish-{tier + 1}", tier, "fishing", "FISHING_ROD", names[tier],
              t("Cast your line and wait for the bite.", "Gooi je lijn uit en wacht op beet."), goals,
              items=[["COOKED_COD 16", "FISHING_ROD 1", "NAME_TAG 2", "NAUTILUS_SHELL 2", "DIAMOND 4"][tier]])


def animals() -> None:
    names = [t("Little Barn", "Kleine stal"), t("Busy Barn", "Drukke stal"), t("Rancher", "Veeboer"),
             t("Herd Master", "Kuddemeester"), t("Ark Builder", "Arkbouwer")]
    for tier in range(5):
        goals = [stat("ANIMALS_BRED", None, [5, 25, 75, 200, 500][tier], t("Breed animals", "Fok dieren"))]
        if tier == 3:
            goals.append(adv("minecraft:husbandry/complete_catalogue", t("Tame every cat variant", "Tem elke kattensoort")))
        if tier == 4:
            goals.append(adv("minecraft:husbandry/bred_all_animals", t("Breed every kind of animal", "Fok elke diersoort")))
        quest(f"breed-{tier + 1}", tier, "animals", "WHEAT", names[tier],
              t("Feed them, pair them, watch the herd grow.", "Voer ze, koppel ze, zie de kudde groeien."), goals,
              items=[["WHEAT 32", "LEAD 4", "SADDLE 1", "NAME_TAG 4", "GOLDEN_CARROT 64"][tier]])
    tames = [("wolf", 0, 1), ("cat", 0, 1), ("horse", 1, 2), ("parrot", 2, 2), ("llama", 1, 3),
             ("donkey", 1, 2), ("mule", 2, 1)]
    for entity, tier, amount in tames:
        quest(f"tame-{entity}", tier, "animals", "BONE" if entity == "wolf" else "LEAD",
              t(f"{e(entity)} Friend", f"Vriend van {e(entity)}"),
              t("Earn the trust of a wild animal.", "Win het vertrouwen van een wild dier."),
              [counter(f"tamed/{entity}", amount, t(f"Tame {e(entity)}", f"Tem {e(entity)}"))],
              items=[["LEAD 2", "NAME_TAG 1", "SADDLE 1", "NAME_TAG 3", "DIAMOND 2"][tier]])
    quest("whole-pack", 3, "animals", "BONE", t("The Whole Pack", "De hele roedel"),
          t("Tame a wolf of every kind.", "Tem een wolf van elke soort."),
          [adv("minecraft:husbandry/whole_pack", t("Tame every wolf variant", "Tem elke wolfsoort")),
           counter("tamed/wolf", 9, t(f"Tame {e('wolf')}", f"Tem {e('wolf')}"))])


def travel() -> None:
    kinds = [
        ("walk", "WALK_ONE_CM", range(0, 5), [5, 25, 75, 200, 500], "LEATHER_BOOTS", ("Wanderer", "Zwerver"), ("Walk", "Wandel")),
        ("boat", "BOAT_ONE_CM", range(0, 3), [2, 10, 40], "OAK_BOAT", ("Sailor", "Zeiler"), ("Sail by boat", "Vaar met een boot")),
        ("horse", "HORSE_ONE_CM", range(1, 4), [5, 20, 60], "SADDLE", ("Rider", "Ruiter"), ("Ride a horse", "Rijd te paard")),
        ("swim", "SWIM_ONE_CM", range(0, 3), [1, 5, 15], "WATER_BUCKET", ("Swimmer", "Zwemmer"), ("Swim", "Zwem")),
        ("fly", "AVIATE_ONE_CM", range(3, 5), [25, 100], "ELYTRA", ("Sky Pilot", "Hemelpiloot"), ("Fly with elytra", "Vlieg met elytra")),
    ]
    for key, stat_name, tiers, kms, icon, (word_en, word_nl), (verb_en, verb_nl) in kinds:
        for step, tier in enumerate(tiers):
            km = kms[step]
            quest(f"travel-{key}-{step + 1}", tier, "exploring", icon,
                  t(f"{word_en} {ROMAN[step]}", f"{word_nl} {ROMAN[step]}"),
                  t("The world is big. Go and see it.", "De wereld is groot. Ga hem bekijken."),
                  [stat(stat_name, None, km, t(f"{verb_en} {km} km", f"{verb_nl} {km} km"), per=KM)],
                  items=[["BREAD 16", "COMPASS 1", "MAP 4", "ENDER_PEARL 8", "FIREWORK_ROCKET 64"][tier]])
    for tier, amount in enumerate([3, 10, 30, 75, 150]):
        quest(f"loot-{tier + 1}", tier, "exploring", "CHEST",
              t(f"Treasure Seeker {ROMAN[tier]}", f"Schattenzoeker {ROMAN[tier]}"),
              t("Find chests nobody opened before you.", "Vind kisten die nog niemand opende."),
              [counter("loot_chests", amount, t("Loot new chests", "Plunder nieuwe kisten"))],
              items=[["MAP 2", "SPYGLASS 1", "GOLDEN_APPLE 2", "DIAMOND 4", "GOLDEN_APPLE 3"][tier]])


BUILD = [
    ("STONE_BRICKS", range(0, 3)), ("BRICKS", range(0, 3)), ("GLASS", range(0, 3)), ("COBBLESTONE", range(0, 2)),
    ("OAK_PLANKS", range(0, 2)), ("TERRACOTTA", range(1, 3)), ("WHITE_CONCRETE", range(1, 3)), ("WHITE_WOOL", range(0, 2)),
    ("DEEPSLATE_TILES", range(2, 4)), ("QUARTZ_BLOCK", range(2, 4)), ("POLISHED_ANDESITE", range(1, 3)),
    ("SANDSTONE", range(0, 2)), ("LANTERN", range(1, 3)), ("BOOKSHELF", range(1, 3)), ("PRISMARINE_BRICKS", range(3, 5)),
    ("PURPUR_BLOCK", range(3, 5)), ("COPPER_BLOCK", range(2, 4)), ("MUD_BRICKS", range(1, 3)),
]
BUILD_WORDS = [("Builder", "Bouwer"), ("Mason", "Metselaar"), ("Architect", "Architect"), ("Grand Architect", "Grootarchitect"), ("Wonder Maker", "Wonderbouwer")]


def building() -> None:
    for block, tiers in BUILD:
        for step, tier in enumerate(tiers):
            amount = [64, 256, 1024, 2048][step]
            word_en, word_nl = BUILD_WORDS[tier]
            quest(f"build-{block.lower()}-{step + 1}", tier, "building", block,
                  t(f"{b(block)} {word_en}", f"{b(block)}-{word_nl.lower()}"),
                  t("Build something worth showing off.", "Bouw iets om mee uit te pakken."),
                  [stat("USE_ITEM", [block], amount, t(f"Place {b(block)}", f"Plaats {b(block)}"),
                        produce=(block, 1, PROCESS_RATE)),
                   deliver(block, amount // 8, t(f"Hand in {b(block)}", f"Lever {b(block)} in"))],
                  items=[["TORCH 32", "SCAFFOLDING 32", "SPYGLASS 1", "DIAMOND 4", "NETHERITE_INGOT 1"][tier]])


CRAFT = [
    # item, is_block, tiers, amounts per step
    ("TORCH", True, range(0, 3), [64, 256, 1024]), ("CHEST", True, range(0, 2), [4, 16]),
    ("FURNACE", True, range(0, 2), [2, 8]), ("RAIL", True, range(1, 3), [64, 256]),
    ("BREAD", False, range(0, 2), [16, 64]), ("BOOKSHELF", True, range(1, 3), [8, 32]),
    ("LANTERN", True, range(1, 3), [16, 64]), ("PISTON", True, range(1, 3), [8, 32]),
    ("HOPPER", True, range(2, 4), [8, 32]), ("CAKE", True, range(1, 2), [3]),
    ("ARMOR_STAND", False, range(1, 2), [4]), ("CAMPFIRE", True, range(0, 1), [2]),
    ("COMPOSTER", True, range(0, 1), [2]), ("SMITHING_TABLE", True, range(2, 3), [1]),
    ("ENCHANTING_TABLE", True, range(2, 3), [1]), ("ANVIL", True, range(2, 3), [1]),
    ("JUKEBOX", True, range(2, 3), [1]), ("GOLDEN_CARROT", False, range(2, 4), [32, 128]),
    ("CRAFTER", True, range(3, 4), [4]), ("BEACON", True, range(4, 5), [1]),
    ("DIAMOND_PICKAXE", False, range(2, 4), [1, 5]), ("NETHERITE_PICKAXE", False, range(4, 5), [1]),
    ("SHIELD", False, range(1, 2), [2]), ("BOW", False, range(0, 2), [1, 5]), ("SPYGLASS", False, range(1, 2), [1]),
    ("LODESTONE", True, range(3, 4), [1]), ("CONDUIT", True, range(4, 5), [1]),
]
CRAFT_WORDS = [("Tinkerer", "Knutselaar"), ("Crafter", "Maker"), ("Artisan", "Ambachtsman"), ("Master Smith", "Meestersmid"), ("Grand Artisan", "Grootmeester")]


def crafting() -> None:
    for item, is_block, tiers, amounts in CRAFT:
        name = b(item) if is_block else i(item)
        for step, tier in enumerate(tiers):
            word_en, word_nl = CRAFT_WORDS[tier]
            quest(f"craft-{item.lower()}-{step + 1}", tier, "crafting", item,
                  t(f"{name} {word_en}", f"{name}-{word_nl.lower()}"),
                  t("A good crafter never runs out of work.", "Een goede maker heeft altijd werk."),
                  [stat("CRAFT_ITEM", [item], amounts[step], t(f"Craft {name}", f"Maak {name}"),
                        produce=(item, 1, PROCESS_RATE))],
                  items=[["COAL 16", "IRON_INGOT 8", "GOLD_INGOT 8", "DIAMOND 4", "NETHERITE_INGOT 1"][tier]])


SMELT = [("cooked_beef", range(0, 2)), ("cooked_porkchop", range(0, 2)), ("cooked_chicken", range(0, 2)),
         ("cooked_mutton", range(0, 2)), ("cooked_cod", range(0, 2)), ("cooked_salmon", range(0, 2)),
         ("baked_potato", range(0, 2)), ("glass", range(0, 3)), ("stone", range(0, 3)), ("smooth_stone", range(1, 3)),
         ("brick", range(0, 2)), ("charcoal", range(0, 2)), ("dried_kelp", range(1, 3))]
BLOCKY = {"glass", "stone", "smooth_stone"}


def cooking() -> None:
    for item, tiers in SMELT:
        name = b(item) if item in BLOCKY else i(item)
        for step, tier in enumerate(tiers):
            amount = [32, 128, 512][step]
            quest(f"smelt-{item}-{step + 1}", tier, "cooking", "FURNACE",
                  t(f"{name} Kitchen {ROMAN[step]}", f"{name}-keuken {ROMAN[step]}"),
                  t("Keep the furnaces burning.", "Hou de ovens brandend."),
                  [counter(f"smelted/{item}", amount, t(f"Smelt or cook {name}", f"Smelt of bak {name}"),
                           produce=(item.upper(), 1, PROCESS_RATE))],
                  items=[["COAL 16", "COAL 32", "BLAST_FURNACE 1"][step]])
    quest("eat-golden", 3, "cooking", "GOLDEN_APPLE", t("Golden Feast", "Gouden feestmaal"),
          t("Only the best on your plate.", "Alleen het beste op je bord."),
          [stat("USE_ITEM", ["GOLDEN_APPLE"], 10, t(f"Eat {i('golden_apple')}", f"Eet {i('golden_apple')}")),
           stat("USE_ITEM", ["GOLDEN_CARROT"], 64, t(f"Eat {i('golden_carrot')}", f"Eet {i('golden_carrot')}"))])
    quest("balanced-diet", 4, "cooking", "CAKE", t("A Balanced Diet", "Gevarieerd eten"),
          t("Taste everything this world has to offer.", "Proef alles wat deze wereld te bieden heeft."),
          [adv("minecraft:husbandry/balanced_diet", t("Eat everything that can be eaten", "Eet alles wat eetbaar is")),
           stat("CAKE_SLICES_EATEN", None, 50, t("Eat cake slices", "Eet stukken taart"))], items=["GOLDEN_APPLE 3"])


ENCHANTS = [
    # enchantment, tier, level wanted, en name, nl name
    ("efficiency", 1, 3, "Swift Digger", "Snelle graver"), ("unbreaking", 1, 3, "Built to Last", "Gemaakt om te blijven"),
    ("sharpness", 2, 4, "Keen Edge", "Scherpe kling"), ("protection", 2, 4, "Iron Skin", "IJzeren huid"),
    ("fortune", 3, 3, "Lucky Strike", "Geluksslag"), ("looting", 3, 3, "Rich Pickings", "Rijke buit"),
    ("silk_touch", 2, 1, "Gentle Hands", "Zachte handen"), ("feather_falling", 2, 4, "Soft Landing", "Zachte landing"),
    ("power", 3, 5, "Deadeye", "Scherpschutter"), ("respiration", 2, 3, "Deep Breath", "Diepe adem"),
    ("depth_strider", 3, 3, "Current Runner", "Stromingsloper"), ("mending", 3, 1, "Self Repair", "Zelfherstel"),
    ("sharpness", 4, 5, "Perfect Edge", "Perfecte kling"), ("efficiency", 4, 5, "Instant Mining", "Direct mijnen"),
    ("protection", 4, 4, "Untouchable", "Onaantastbaar"), ("fortune", 4, 3, "Golden Touch", "Gouden aanraking"),
]


def enchanting() -> None:
    for tier, amount in enumerate([1, 5, 20, 60, 150]):
        goals = [counter("enchanted", amount, t("Enchant items", "Betover items"))]
        if tier == 0:
            goals.append(adv("minecraft:story/enchant_item", t("Enchant your first item", "Betover je eerste item")))
        if tier >= 2:
            goals.append(counter("enchant_levels", [0, 0, 300, 1200, 3500][tier], t("Spend enchanting levels", "Besteed betoverniveaus")))
        quest(f"enchanter-{tier + 1}", tier, "enchanting", "ENCHANTING_TABLE",
              t(f"Enchanter {ROMAN[tier]}", f"Betoveraar {ROMAN[tier]}"),
              t("Lapis, books and a little magic.", "Lapis, boeken en een beetje magie."), goals,
              items=[["LAPIS_LAZULI 16", "BOOKSHELF 8", "EXPERIENCE_BOTTLE 16", "EXPERIENCE_BOTTLE 32", "GOLDEN_APPLE 3"][tier]])
    seen: dict[str, int] = {}
    for ench, tier, level, en, nl in ENCHANTS:
        seen[ench] = seen.get(ench, 0) + 1
        quest(f"enchant-{ench}-{seen[ench]}", tier, "enchanting", "ENCHANTED_BOOK", t(en, nl),
              t(f"Get {ench.replace('_', ' ')} {ROMAN[level - 1]} on your gear.", f"Krijg {ench.replace('_', ' ')} {ROMAN[level - 1]} op je uitrusting."),
              [{"enchant": ench, "amount": level,
                "text": t(f"Own an item with {ench.replace('_', ' ')} {ROMAN[level - 1]}",
                          f"Heb een item met {ench.replace('_', ' ')} {ROMAN[level - 1]}")},
               counter(f"enchanted/{ench}", [1, 2, 3, 5, 8][tier], t(f"Enchant with {ench.replace('_', ' ')}", f"Betover met {ench.replace('_', ' ')}"))])


def brewing() -> None:
    for step, tier in enumerate(range(1, 5)):
        amount = [3, 15, 50, 150][step]
        goals = [counter("brewed", amount, t("Brew potions", "Brouw drankjes")),
                 deliver(["NETHER_WART", "BLAZE_POWDER", "GLOWSTONE_DUST", "GHAST_TEAR"][step], [8, 8, 32, 4][step],
                         t(f"Hand in {i(['NETHER_WART', 'BLAZE_POWDER', 'GLOWSTONE_DUST', 'GHAST_TEAR'][step])}",
                           f"Lever {i(['NETHER_WART', 'BLAZE_POWDER', 'GLOWSTONE_DUST', 'GHAST_TEAR'][step])} in"))]
        if step == 0:
            goals.append(adv("minecraft:nether/brew_potion", t("Brew your first potion", "Brouw je eerste drankje")))
        quest(f"brew-{step + 1}", tier, "brewing", "BREWING_STAND",
              t(f"Potion Brewer {ROMAN[step]}", f"Drankbrouwer {ROMAN[step]}"),
              t("Bubbling bottles and strange smells.", "Borrelende flesjes en rare geuren."), goals,
              items=[["BLAZE_ROD 2", "NETHER_WART 16", "GLOWSTONE 16", "DRAGON_BREATH 4"][step]])
    quest("all-potions", 4, "brewing", "POTION", t("A Furious Cocktail", "Een woeste cocktail"),
          t("Every effect at once.", "Elk effect tegelijk."),
          [adv("minecraft:nether/all_potions", t("Have every potion effect at once", "Heb elk drankeffect tegelijk"))])


ARMOUR = {
    "leather": ["LEATHER_HELMET", "LEATHER_CHESTPLATE", "LEATHER_LEGGINGS", "LEATHER_BOOTS"],
    "chainmail": ["CHAINMAIL_HELMET", "CHAINMAIL_CHESTPLATE", "CHAINMAIL_LEGGINGS", "CHAINMAIL_BOOTS"],
    "iron": ["IRON_HELMET", "IRON_CHESTPLATE", "IRON_LEGGINGS", "IRON_BOOTS"],
    "golden": ["GOLDEN_HELMET", "GOLDEN_CHESTPLATE", "GOLDEN_LEGGINGS", "GOLDEN_BOOTS"],
    "diamond": ["DIAMOND_HELMET", "DIAMOND_CHESTPLATE", "DIAMOND_LEGGINGS", "DIAMOND_BOOTS"],
    "netherite": ["NETHERITE_HELMET", "NETHERITE_CHESTPLATE", "NETHERITE_LEGGINGS", "NETHERITE_BOOTS"],
}


def gear() -> None:
    sets = [("leather", 0, None, "Dressed for the Road", "Gekleed voor onderweg"),
            ("iron", 1, None, "Suit Up", "In het pak"),
            ("golden", 1, None, "Shiny and Brave", "Blinkend en dapper"),
            ("chainmail", 2, None, "Chain Gang", "Maliënkolder"),
            ("diamond", 2, None, "Cover Me in Diamonds", "Bedek me met diamant"),
            ("diamond", 3, ("protection", 4), "Diamond Fortress", "Diamanten vesting"),
            ("netherite", 4, None, "Cover Me in Debris", "Bedek me met puin"),
            ("netherite", 4, ("mending", 1), "Endless Armour", "Eeuwig harnas")]
    for n, (material, tier, ench, en, nl) in enumerate(sets):
        goal = {"wear": ARMOUR[material], "amount": 4, "_effort": 2,
                "text": t(f"Wear a full {material} set", f"Draag een volledig {material} harnas")}
        if ench:
            goal["with"] = {"enchant": ench[0], "level": ench[1]}
            goal["text"] = t(f"Wear a full {material} set, each with {ench[0]} {ROMAN[ench[1] - 1]}",
                             f"Draag een volledig {material} harnas, elk stuk met {ench[0]} {ROMAN[ench[1] - 1]}")
        quest(f"gear-{material}-{n + 1}", tier, "gear", ARMOUR[material][1], t(en, nl),
              t("Dress for the danger ahead.", "Kleed je naar het gevaar dat komt."), [goal],
              items=[["IRON_INGOT 4", "SHIELD 1", "DIAMOND 2", "DIAMOND 8", "NETHERITE_SCRAP 1"][tier]])
    quest("gear-elytra", 3, "gear", "ELYTRA", t("Wings of the End", "Vleugels van het End"),
          t("Wear wings and take off.", "Draag vleugels en stijg op."),
          [{"wear": ["ELYTRA"], "amount": 1, "text": t(f"Wear {i('elytra')}", f"Draag {i('elytra')}")},
           adv("minecraft:end/elytra", t("Find elytra", "Vind elytra"))], items=["FIREWORK_ROCKET 64"])
    quest("gear-turtle", 2, "gear", "TURTLE_HELMET", t("Shell Shocked", "Schildpadhelm"),
          t("Breathe a little longer under water.", "Adem wat langer onder water."),
          [{"wear": ["TURTLE_HELMET"], "amount": 1, "text": t(f"Wear {i('turtle_helmet')}", f"Draag {i('turtle_helmet')}")}])
    quest("gear-trim", 2, "gear", "SMITHING_TABLE", t("Crafting a New Look", "Een nieuwe look"),
          t("Trim your armour at a smithing table.", "Versier je harnas aan een smidstafel."),
          [adv("minecraft:adventure/trim_with_any_armor_pattern", t("Trim a piece of armour", "Versier een harnasstuk"))])


def trading() -> None:
    for step, tier in enumerate(range(1, 5)):
        amount = [5, 25, 100, 300][step]
        quest(f"trade-{step + 1}", tier, "trading", "EMERALD",
              t(f"Merchant {ROMAN[step]}", f"Handelaar {ROMAN[step]}"),
              t("Villagers drive a hard bargain.", "Dorpelingen zijn harde onderhandelaars."),
              [stat("TRADED_WITH_VILLAGER", None, amount, t("Trade with villagers", "Handel met dorpelingen")),
               deliver("EMERALD", [8, 32, 64, 128][step], t(f"Hand in {i('emerald')}", f"Lever {i('emerald')} in"))],
              items=[["BREAD 16", "EMERALD 8", "EMERALD_BLOCK 2", "EMERALD 16"][step]])
    for step, (tier, amount) in enumerate([(2, 1), (3, 5)]):
        quest(f"cure-{step + 1}", tier, "trading", "GOLDEN_APPLE",
              t(f"Village Doctor {ROMAN[step]}", f"Dorpsdokter {ROMAN[step]}"),
              t("A weakness potion and a golden apple work wonders.", "Een zwaktedrankje en een gouden appel doen wonderen."),
              [counter("villagers_cured", amount, t("Cure zombie villagers", "Genees zombiedorpelingen"))],
              items=[["GOLDEN_APPLE 2", "EMERALD 32"][step]])
    for step, (tier, amount) in enumerate([(3, 1), (4, 5)]):
        goals = [counter("raids_won", amount, t("Win raids", "Win overvallen"))]
        if step == 0:
            goals.append(adv("minecraft:adventure/hero_of_the_village", t("Become Hero of the Village", "Word held van het dorp")))
        quest(f"raid-{step + 1}", tier, "trading", "CROSSBOW",
              t(f"Village Defender {ROMAN[step]}", f"Dorpsverdediger {ROMAN[step]}"),
              t("When the pillagers come, stand your ground.", "Als de plunderaars komen, hou stand."), goals,
              items=[["EMERALD 16", "NETHERITE_INGOT 1"][step]])


def experience() -> None:
    levels = [10, 20, 30, 50, 75]
    collected = [500, 2000, 8000, 25000, 80000]
    for tier in range(5):
        quest(f"xp-{tier + 1}", tier, "enchanting", "EXPERIENCE_BOTTLE",
              t(f"Wise One {ROMAN[tier]}", f"Wijze {ROMAN[tier]}"),
              t("Experience is the best teacher.", "Ervaring is de beste leraar."),
              [{"level": levels[tier], "text": t(f"Reach level {levels[tier]}", f"Haal niveau {levels[tier]}")},
               counter("xp_collected", collected[tier], t("Collect experience points", "Verzamel ervaringspunten"))],
              items=[["EXPERIENCE_BOTTLE 8", "EXPERIENCE_BOTTLE 16", "EXPERIENCE_BOTTLE 32", "EXPERIENCE_BOTTLE 32", "EXPERIENCE_BOTTLE 48"][tier]])
    for tier, amount in [(1, 5), (2, 25), (3, 75)]:
        quest(f"repair-{tier}", tier, "crafting", "ANVIL", t(f"Patch It Up {ROMAN[tier - 1]}", f"Oplappen {ROMAN[tier - 1]}"),
              t("Why throw it away when you can fix it?", "Waarom weggooien als je het kunt maken?"),
              [counter("items_repaired", amount, t("Use an anvil", "Gebruik een aambeeld"))])


MILESTONES = [
    # id, tier, theme, icon, en, nl, advancement, advancement text en/nl, extra goal or None, perk
    ("sleep", 0, "adventure", "RED_BED", "Sweet Dreams", "Zoete dromen", "minecraft:adventure/sleep_in_bed", ("Sleep in a bed", "Slaap in een bed"), None, None),
    ("stone-age", 0, "mining", "STONE_PICKAXE", "Stone Age", "Steentijd", "minecraft:story/upgrade_tools", ("Make a better pickaxe", "Maak een betere houweel"), None, None),
    ("hot-stuff", 0, "adventure", "LAVA_BUCKET", "Hot Stuff", "Heet spul", "minecraft:story/lava_bucket", ("Fill a bucket with lava", "Vul een emmer met lava"), None, None),
    ("ice-bucket", 0, "adventure", "OBSIDIAN", "Ice Bucket Challenge", "IJsemmeruitdaging", "minecraft:story/form_obsidian", ("Make obsidian", "Maak obsidiaan"), None, None),
    ("glow-sign", 0, "building", "GLOW_INK_SAC", "Glow and Behold", "Glim en kijk", "minecraft:husbandry/make_a_sign_glow", ("Make a sign glow", "Laat een bord gloeien"), None, None),
    ("wax-on", 0, "building", "HONEYCOMB", "Wax On", "Wax erop", "minecraft:husbandry/wax_on", ("Wax a copper block", "Wax een koperblok"), None, None),
    ("seedy-place", 0, "farming", "WHEAT_SEEDS", "A Seedy Place", "Zaadjes planten", "minecraft:husbandry/plant_seed", ("Plant a seed", "Plant een zaadje"), None, None),
    ("deflect", 1, "combat", "SHIELD", "Not Today, Thank You", "Vandaag niet, bedankt", "minecraft:story/deflect_arrow", ("Block an arrow with a shield", "Blokkeer een pijl met een schild"), None, None),
    ("honey", 1, "farming", "HONEY_BOTTLE", "Bee Our Guest", "Bij ons te gast", "minecraft:husbandry/safely_harvest_honey", ("Harvest honey safely", "Oogst veilig honing"), None, None),
    ("axolotl", 1, "ocean", "AXOLOTL_BUCKET", "The Cutest Predator", "Het schattigste roofdier", "minecraft:husbandry/axolotl_in_a_bucket", ("Catch an axolotl in a bucket", "Vang een axolotl in een emmer"), None, None),
    ("golem", 1, "adventure", "CARVED_PUMPKIN", "Hired Help", "Ingehuurde hulp", "minecraft:adventure/summon_iron_golem", ("Build an iron golem", "Bouw een ijzergolem"), None, None),
    ("spyglass", 1, "exploring", "SPYGLASS", "Is It a Bird?", "Is het een vogel?", "minecraft:adventure/spyglass_at_parrot", ("Look at a parrot through a spyglass", "Bekijk een papegaai door een verrekijker"), None, None),
    ("sherd", 1, "exploring", "BRUSH", "Respecting the Remnants", "Respect voor de resten", "minecraft:adventure/salvage_sherd", ("Brush a suspicious block for a sherd", "Borstel een scherf uit een verdacht blok"), None, None),
    ("meadow-music", 1, "exploring", "JUKEBOX", "Sound of Music", "Klank van muziek", "minecraft:adventure/play_jukebox_in_meadows", ("Play a jukebox in a meadow", "Speel een jukebox in een weide"), None, None),
    ("nether-entry", 2, "nether", "FLINT_AND_STEEL", "We Need to Go Deeper", "We moeten dieper", "minecraft:story/enter_the_nether", ("Enter the Nether", "Ga de Nether in"), ("stat", "MINE_BLOCK", ["NETHERRACK"], 256, ("Mine netherrack", "Mine netherrack")), "skilled"),
    ("fortress", 2, "nether", "NETHER_BRICKS", "A Terrible Fortress", "Een vreselijk fort", "minecraft:nether/find_fortress", ("Find a Nether fortress", "Vind een Netherfort"), None, None),
    ("strider", 2, "nether", "WARPED_FUNGUS_ON_A_STICK", "This Boat Has Legs", "Deze boot heeft benen", "minecraft:nether/ride_strider", ("Ride a strider", "Rijd op een strider"), None, None),
    ("eye-spy", 2, "end", "ENDER_EYE", "Eye Spy", "Ik zie, ik zie", "minecraft:story/follow_ender_eye", ("Follow an eye of ender to a stronghold", "Volg een enderoog naar een stronghold"), None, None),
    ("trial", 2, "adventure", "TRIAL_KEY", "Minecraft: Trial(s) Edition", "Minecraft: Trial(s) Edition", "minecraft:adventure/minecraft_trials_edition", ("Find a trial chamber", "Vind een beproevingskamer"), None, None),
    ("sniffer", 2, "farming", "SNIFFER_EGG", "Smells Interesting", "Dat ruikt interessant", "minecraft:husbandry/obtain_sniffer_egg", ("Get a sniffer egg", "Krijg een snuffelaarsei"), None, None),
    ("bastion", 3, "nether", "GILDED_BLACKSTONE", "Those Were the Days", "Dat waren nog eens tijden", "minecraft:nether/find_bastion", ("Find a bastion", "Vind een bastion"), None, None),
    ("anchor", 3, "nether", "RESPAWN_ANCHOR", "Not Quite Nine Lives", "Niet helemaal negen levens", "minecraft:nether/charge_respawn_anchor", ("Charge a respawn anchor", "Laad een respawnanker op"), None, None),
    ("lodestone", 3, "nether", "LODESTONE", "Country Lode, Take Me Home", "Zeilsteen, breng me thuis", "minecraft:adventure/use_lodestone", ("Use a compass on a lodestone", "Gebruik een kompas op een zeilsteen"), None, None),
    ("free-end", 3, "end", "DRAGON_HEAD", "Free the End", "Bevrijd het End", "minecraft:end/kill_dragon", ("Defeat the Ender Dragon", "Versla de enderdraak"), None, "expert"),
    ("end-city", 3, "end", "PURPUR_BLOCK", "The City at the End", "De stad aan het einde", "minecraft:end/find_end_city", ("Find an End city", "Vind een Endstad"), None, None),
    ("beacon", 3, "nether", "BEACON", "Bring Home the Beacon", "Haal het baken in huis", "minecraft:nether/create_beacon", ("Build a beacon", "Bouw een baken"), None, None),
    ("totem", 3, "adventure", "TOTEM_OF_UNDYING", "Postmortal", "Na de dood", "minecraft:adventure/totem_of_undying", ("Cheat death with a totem", "Bedrieg de dood met een totem"), None, None),
    ("vault", 3, "adventure", "OMINOUS_TRIAL_KEY", "Under Lock and Key", "Achter slot en grendel", "minecraft:adventure/under_lock_and_key", ("Open a vault with a trial key", "Open een kluis met een beproevingssleutel"), None, None),
    ("sniper", 3, "combat", "BOW", "Sniper Duel", "Sluipschuttersduel", "minecraft:adventure/sniper_duel", ("Shoot a skeleton from 50 blocks", "Schiet een skelet neer vanaf 50 blokken"), None, None),
    ("dragon-egg", 4, "end", "DRAGON_EGG", "The Next Generation", "De volgende generatie", "minecraft:end/dragon_egg", ("Hold the dragon egg", "Hou het drakenei vast"), None, "master"),
    ("wither", 4, "nether", "NETHER_STAR", "Withering Heights", "Wither op hoogte", "minecraft:nether/summon_wither", ("Summon the Wither", "Roep de Wither op"), ("stat", "KILL_ENTITY", ["WITHER"], 1, ("Defeat the Wither", "Versla de Wither")), None),
    ("full-beacon", 4, "nether", "BEACON", "Beaconator", "Bakenator", "minecraft:nether/create_full_beacon", ("Build a full-power beacon", "Bouw een baken op volle kracht"), None, None),
    ("adventuring-time", 4, "exploring", "FILLED_MAP", "Adventuring Time", "Avonturentijd", "minecraft:adventure/adventuring_time", ("Visit every biome", "Bezoek elk bioom"), None, None),
    ("frightening", 4, "combat", "TRIDENT", "Very Very Frightening", "Heel heel eng", "minecraft:adventure/very_very_frightening", ("Strike a villager with lightning", "Raak een dorpeling met bliksem"), None, None),
    ("arbalistic", 4, "combat", "CROSSBOW", "Arbalistic", "Kruisboogmeester", "minecraft:adventure/arbalistic", ("Kill five mobs with one crossbow shot", "Dood vijf mobs met één kruisboogschot"), None, None),
    ("all-effects", 4, "brewing", "MILK_BUCKET", "How Did We Get Here?", "Hoe zijn we hier gekomen?", "minecraft:nether/all_effects", ("Have every effect at once", "Heb elk effect tegelijk"), None, None),
]


def milestones() -> None:
    for qid, tier, theme, icon, en, nl, key, (a_en, a_nl), extra, perk in MILESTONES:
        goals = [adv(key, t(a_en, a_nl), effort=2)]
        if extra:
            _, stat_name, of, amount, (x_en, x_nl) = extra
            goals.append(stat(stat_name, of, amount, t(x_en, x_nl)))
        quest(f"milestone-{qid}", tier, theme, icon, t(en, nl), t("A moment worth remembering.", "Een moment om te onthouden."),
              goals, perk=perk)
    quest("milestone-first-craft", 1, "crafting", "CRAFTING_TABLE", t("Handy", "Handig"),
          t("Crafting opens every door.", "Met maken open je elke deur."),
          [stat("CRAFT_ITEM", ["CRAFTING_TABLE"], 1, t(f"Craft {b('crafting_table')}", f"Maak {b('crafting_table')}")),
           stat("CRAFT_ITEM", ["FURNACE"], 1, t(f"Craft {b('furnace')}", f"Maak {b('furnace')}"))], perk="apprentice")


# ---- daily and weekly pools ----------------------------------------------------------------------------------------

DAILY = [
    # id, theme, icon, en, nl, goal builder(tier) -> goal
    ("stone", "mining", "STONE", "Quarry Shift", "Steengroeve", lambda s: stat("MINE_BLOCK", ["STONE", "DEEPSLATE", "COBBLED_DEEPSLATE"], s(64), t("Mine stone or deepslate", "Mine steen of deepslate"))),
    ("coal", "mining", "COAL", "Coal Run", "Koolrit", lambda s: stat("MINE_BLOCK", ["COAL_ORE", "DEEPSLATE_COAL_ORE"], s(12), t("Mine coal ore", "Mine steenkoolerts"))),
    ("iron", "mining", "IRON_INGOT", "Iron Shift", "IJzerdienst", lambda s: stat("MINE_BLOCK", ["IRON_ORE", "DEEPSLATE_IRON_ORE"], s(8), t("Mine iron ore", "Mine ijzererts"))),
    ("logs", "woodcutting", "OAK_LOG", "Timber!", "Timber!", lambda s: stat("MINE_BLOCK", ["OAK_LOG", "SPRUCE_LOG", "BIRCH_LOG", "JUNGLE_LOG", "ACACIA_LOG", "DARK_OAK_LOG", "MANGROVE_LOG", "CHERRY_LOG", "PALE_OAK_LOG"], s(32), t("Chop logs", "Hak boomstammen"))),
    ("zombies", "combat", "ROTTEN_FLESH", "Night Watch", "Nachtwacht", lambda s: stat("KILL_ENTITY", ["ZOMBIE"], s(8), t(f"Defeat {e('zombie')}", f"Versla {e('zombie')}"))),
    ("skeletons", "combat", "BONE", "Rattle and Roll", "Rammelende botten", lambda s: stat("KILL_ENTITY", ["SKELETON"], s(8), t(f"Defeat {e('skeleton')}", f"Versla {e('skeleton')}"))),
    ("creepers", "combat", "GUNPOWDER", "Hiss Off", "Wegwezen, sisser", lambda s: stat("KILL_ENTITY", ["CREEPER"], s(5), t(f"Defeat {e('creeper')}", f"Versla {e('creeper')}"))),
    ("mobs", "combat", "IRON_SWORD", "Monster Sweep", "Monsterjacht", lambda s: stat("MOB_KILLS", None, s(20), t("Defeat any mobs", "Versla mobs"))),
    ("fish", "fishing", "COD", "Gone Fishing", "Uit vissen", lambda s: stat("FISH_CAUGHT", None, s(5), t("Catch fish", "Vang vissen"))),
    ("wheat", "farming", "WHEAT", "Harvest Day", "Oogstdag", lambda s: counter(["harvested/wheat", "harvested/carrots", "harvested/potatoes", "harvested/beetroots"], s(32), t("Harvest ripe crops", "Oogst rijpe gewassen"))),
    ("breed", "animals", "WHEAT", "Matchmaker", "Koppelaar", lambda s: stat("ANIMALS_BRED", None, s(4), t("Breed animals", "Fok dieren"))),
    ("walk", "exploring", "LEATHER_BOOTS", "Morning Walk", "Ochtendwandeling", lambda s: stat("WALK_ONE_CM", None, s(2), t("Walk kilometres", "Wandel kilometers"), per=KM)),
    ("smelt", "cooking", "FURNACE", "Furnace Duty", "Ovendienst", lambda s: counter("smelted", s(24), t("Smelt or cook anything", "Smelt of bak iets"))),
    ("torches", "crafting", "TORCH", "Light It Up", "Licht aan", lambda s: stat("CRAFT_ITEM", ["TORCH"], s(32), t(f"Craft {b('torch')}", f"Maak {b('torch')}"))),
    ("place", "building", "BRICKS", "Building Day", "Bouwdag", lambda s: stat("USE_ITEM", ["STONE_BRICKS", "BRICKS", "OAK_PLANKS", "SPRUCE_PLANKS", "COBBLESTONE", "GLASS"], s(64), t("Place building blocks", "Plaats bouwblokken"))),
    ("trade", "trading", "EMERALD", "Market Day", "Marktdag", lambda s: stat("TRADED_WITH_VILLAGER", None, s(3), t("Trade with villagers", "Handel met dorpelingen"))),
    ("enchant", "enchanting", "ENCHANTING_TABLE", "A Bit of Magic", "Een beetje magie", lambda s: counter("enchanted", s(2), t("Enchant items", "Betover items"))),
    ("brew", "brewing", "BREWING_STAND", "Potion Hour", "Drankuurtje", lambda s: counter("brewed", s(3), t("Brew potions", "Brouw drankjes"))),
    ("xp", "enchanting", "EXPERIENCE_BOTTLE", "Learning Day", "Leerdag", lambda s: counter("xp_collected", s(150), t("Collect experience points", "Verzamel ervaringspunten"))),
    ("deliver-iron", "mining", "IRON_INGOT", "Iron Order", "IJzerbestelling", lambda s: deliver("IRON_INGOT", s(8), t(f"Hand in {i('iron_ingot')}", f"Lever {i('iron_ingot')} in"))),
    ("deliver-bread", "farming", "BREAD", "Bakery Order", "Bakkersbestelling", lambda s: deliver("BREAD", s(12), t(f"Hand in {i('bread')}", f"Lever {i('bread')} in"))),
    ("deliver-wool", "animals", "WHITE_WOOL", "Wool Order", "Wolbestelling", lambda s: deliver("WHITE_WOOL", s(16), t(f"Hand in {b('white_wool')}", f"Lever {b('white_wool')} in"))),
    ("plant", "woodcutting", "OAK_SAPLING", "Green Thumb", "Groene duim", lambda s: counter("trees_planted", s(6), t("Plant saplings", "Plant boompjes"))),
    ("nether", "nether", "NETHERRACK", "Nether Errand", "Netherklus", lambda s: stat("MINE_BLOCK", ["NETHERRACK", "BLACKSTONE", "BASALT"], s(64), t("Mine Nether blocks", "Mine Netherblokken"))),
    ("blaze", "nether", "BLAZE_ROD", "Blaze Patrol", "Blazepatrouille", lambda s: stat("KILL_ENTITY", ["BLAZE"], s(4), t(f"Defeat {e('blaze')}", f"Versla {e('blaze')}"))),
]
WEEKLY = [
    ("miner", "mining", "DIAMOND_PICKAXE", "Deep Mining Week", "Diepe mijnweek", lambda s: [
        stat("MINE_BLOCK", ["STONE", "DEEPSLATE", "COBBLED_DEEPSLATE", "TUFF"], s(1000), t("Mine stone or deepslate", "Mine steen of deepslate")),
        stat("MINE_BLOCK", ["IRON_ORE", "DEEPSLATE_IRON_ORE", "GOLD_ORE", "DEEPSLATE_GOLD_ORE", "DIAMOND_ORE", "DEEPSLATE_DIAMOND_ORE"], s(40), t("Mine iron, gold or diamond ore", "Mine ijzer-, goud- of diamanterts"))]),
    ("hunter", "combat", "DIAMOND_SWORD", "Hunting Week", "Jachtweek", lambda s: [
        stat("MOB_KILLS", None, s(200), t("Defeat any mobs", "Versla mobs")),
        stat("KILL_ENTITY", ["ENDERMAN"], s(10), t(f"Defeat {e('enderman')}", f"Versla {e('enderman')}"))]),
    ("farmer", "farming", "HAY_BLOCK", "Harvest Festival", "Oogstfeest", lambda s: [
        counter("harvested", s(400), t("Harvest ripe crops", "Oogst rijpe gewassen")),
        deliver("HAY_BLOCK", s(4), t(f"Hand in {b('hay_block')}", f"Lever {b('hay_block')} in"))]),
    ("angler", "fishing", "FISHING_ROD", "Fishing Week", "Visweek", lambda s: [
        stat("FISH_CAUGHT", None, s(50), t("Catch fish", "Vang vissen"))]),
    ("traveller", "exploring", "COMPASS", "Travel Week", "Reisweek", lambda s: [
        stat("WALK_ONE_CM", None, s(20), t("Walk kilometres", "Wandel kilometers"), per=KM),
        counter("loot_chests", s(3), t("Loot new chests", "Plunder nieuwe kisten"))]),
    ("builder", "building", "STONE_BRICKS", "Building Week", "Bouwweek", lambda s: [
        stat("USE_ITEM", ["STONE_BRICKS", "BRICKS", "DEEPSLATE_TILES", "QUARTZ_BLOCK", "GLASS", "OAK_PLANKS", "SPRUCE_PLANKS"], s(1000), t("Place building blocks", "Plaats bouwblokken"))]),
    ("smith", "cooking", "BLAST_FURNACE", "Forge Week", "Smidseweek", lambda s: [
        counter("smelted", s(300), t("Smelt or cook anything", "Smelt of bak iets")),
        deliver("IRON_BLOCK", s(1), t(f"Hand in {b('iron_block')}", f"Lever {b('iron_block')} in"))]),
    ("merchant", "trading", "EMERALD_BLOCK", "Trade Week", "Handelsweek", lambda s: [
        stat("TRADED_WITH_VILLAGER", None, s(30), t("Trade with villagers", "Handel met dorpelingen")),
        deliver("EMERALD", s(12), t(f"Hand in {i('emerald')}", f"Lever {i('emerald')} in"))]),
    ("mage", "enchanting", "ENCHANTED_BOOK", "Magic Week", "Magieweek", lambda s: [
        counter("enchanted", s(15), t("Enchant items", "Betover items")),
        counter("brewed", s(15), t("Brew potions", "Brouw drankjes"))]),
    ("rancher", "animals", "LEAD", "Ranch Week", "Ranchweek", lambda s: [
        stat("ANIMALS_BRED", None, s(40), t("Breed animals", "Fok dieren")),
        deliver("LEATHER", s(8), t(f"Hand in {i('leather')}", f"Lever {i('leather')} in"))]),
]
DAILY_SCALE = (1, 2, 3, 5, 8)
WEEKLY_SCALE = (1, 2, 3, 4, 6)


# The lowest tier that gets a daily of this kind (no Nether errands for players who have never been there).
DAILY_MIN_TIER = {"trade": 1, "enchant": 1, "brew": 2, "nether": 2, "blaze": 2}
WEEKLY_MIN_TIER = {"merchant": 1, "mage": 2}


def pools() -> None:
    for key, theme, icon, en, nl, build in DAILY:
        for tier in range(DAILY_MIN_TIER.get(key, 0), 5):
            factor = DAILY_SCALE[tier]
            goal = build(lambda n, f=factor: max(1, n * f))
            quest(f"daily-{key}-{tier + 1}", tier, theme, icon, t(f"{en} {ROMAN[tier]}", f"{nl} {ROMAN[tier]}"),
                  t("Today only.", "Alleen vandaag."), [goal], pool="daily")
    for key, theme, icon, en, nl, build in WEEKLY:
        for tier in range(WEEKLY_MIN_TIER.get(key, 0), 5):
            factor = WEEKLY_SCALE[tier]
            goals = build(lambda n, f=factor: max(1, n * f))
            quest(f"weekly-{key}-{tier + 1}", tier, theme, icon, t(f"{en} {ROMAN[tier]}", f"{nl} {ROMAN[tier]}"),
                  t("This week only.", "Alleen deze week."), goals,
                  items=[["GOLDEN_APPLE 1", "DIAMOND 2", "DIAMOND 4", "NETHERITE_SCRAP 2", "NETHERITE_INGOT 1"][tier]], pool="weekly")


# ---- output --------------------------------------------------------------------------------------------------------

def dump(value, indent: int) -> list[str]:
    pad = "  " * indent
    lines: list[str] = []
    for key, item in value.items():
        if isinstance(item, dict):
            if all(not isinstance(v, (dict, list)) for v in item.values()) and len(item) <= 3:
                inner = ", ".join(f"{k}: {json.dumps(v, ensure_ascii=False)}" for k, v in item.items())
                lines.append(f"{pad}{key}: {{{inner}}}")
            else:
                lines.append(f"{pad}{key}:")
                lines.extend(dump(item, indent + 1))
        elif isinstance(item, list):
            if all(isinstance(v, dict) for v in item):
                lines.append(f"{pad}{key}:")
                for v in item:
                    inner = ", ".join(f"{k}: {json.dumps(x, ensure_ascii=False) if not isinstance(x, dict) else '{' + ', '.join(f'{a}: {json.dumps(c, ensure_ascii=False)}' for a, c in x.items()) + '}'}" for k, x in v.items())
                    lines.append(f"{pad}  - {{{inner}}}")
            else:
                lines.append(f"{pad}{key}: [{', '.join(json.dumps(v, ensure_ascii=False) for v in item)}]")
        else:
            lines.append(f"{pad}{key}: {json.dumps(item, ensure_ascii=False)}")
    return lines


def main() -> None:
    root = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", type=Path, default=root / "quests/src/main/resources/quests.yml")
    args = parser.parse_args()
    for family in (ores, wood, crops, mobs, fishing, animals, travel, building, crafting, cooking, enchanting,
                   brewing, gear, trading, experience, milestones, pools):
        family()
    finalize()
    out = [
        "# DbsdwQuests: every quest. GENERATED by tools/quests/generate_quests.py: change the script, not this file",
        "# (or copy it and stop using the generator). Format: see QuestLoader.",
        "# Tiers: beginner, apprentice, skilled, expert, master. pool: story (once), daily, weekly.",
        "# <lang:...> shows Minecraft's own name of a block, item or mob in the player's client language.",
        "# A tier opens when this % of the tier below is complete (rounded up); a higher rank opens it at once.",
        "unlock-percent:",
        "  apprentice: 25",
        "  skilled: 35",
        "  expert: 45",
        "  master: 55",
        "",
        "quests:",
    ]
    for entry in QUESTS:
        qid = entry.pop("id")
        out.append(f"  {qid}:")
        out.extend(dump(entry, 2))
    args.out.write_text("\n".join(out) + "\n", encoding="utf-8")
    story = sum(1 for q in QUESTS if q.get("pool", "story") == "story")
    if UNPRICED:
        print("no effort value (paid as effort):", ", ".join(sorted(UNPRICED)))
    print(f"wrote {args.out}: {len(QUESTS)} quests ({story} story, "
          f"{sum(1 for q in QUESTS if q.get('pool') == 'daily')} daily, {sum(1 for q in QUESTS if q.get('pool') == 'weekly')} weekly)")
    for n, tier in enumerate(TIERS):
        print(f"  {tier}: {sum(1 for q in QUESTS if q['tier'] == tier and q.get('pool', 'story') == 'story')} story")


if __name__ == "__main__":
    main()
