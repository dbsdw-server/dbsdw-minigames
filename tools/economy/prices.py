"""Shop prices for balancing quest and collection rewards (shared by tools/quests and tools/collections).

shop_prices.json is a snapshot of the bazaar catalog defaults (buy prices); selling pays buy x 0.3 (sell-ratio),
less under sell pressure. Rules used by the generators:
  * sell(m): what a player gets for selling one m in the shop: the money the item itself is worth to them.
  * Deliver goals take items, so they pay DELIVER_RATE x sell value: more than selling, less than buying back
    (0.45 of the buy price), so buying from the shop to hand in always loses money.
  * Gather goals (mine, kill, harvest) let the player keep the produce, so they pay GATHER_RATE x its sell value on top.
"""

from __future__ import annotations

import json
from pathlib import Path

_DATA = json.loads((Path(__file__).with_name("shop_prices.json")).read_text(encoding="utf-8"))
SELL_RATIO = _DATA["sell_ratio"]
PRICES = _DATA["prices"]
DELIVER_RATE = 1.5
GATHER_RATE = 0.4

# Items the shop does not list, valued from what they are made of or close relatives (buy-price terms).
DERIVED = {
    "COBBLED_DEEPSLATE": ("COBBLESTONE", 1.0), "DEEPSLATE": ("STONE", 1.0), "RAW_IRON": ("IRON_INGOT", 0.8),
    "RAW_GOLD": ("GOLD_INGOT", 0.85), "RAW_COPPER": ("COPPER_INGOT", 0.8), "NETHERITE_SCRAP": ("NETHERITE_SCRAP", 1.0),
    "ROTTEN_FLESH": ("BONE", 0.5), "PUMPKIN_PIE": ("PUMPKIN", 2.0), "MELON_SLICE": ("MELON", 0.2),
    "BAKED_POTATO": ("POTATO", 1.5), "HAY_BLOCK": ("WHEAT", 9.0), "DRIED_KELP_BLOCK": ("KELP", 9.0),
}


# Mob drops and finds the shop does not sell (buy-price terms, set by hand next to the shop's own prices).
FALLBACK = {
    "BONE": 40, "ROTTEN_FLESH": 10, "SPIDER_EYE": 60, "SLIME_BALL": 120, "PHANTOM_MEMBRANE": 400,
    "GHAST_TEAR": 1500, "MAGMA_CREAM": 200, "PRISMARINE_SHARD": 60, "PRISMARINE_CRYSTALS": 80, "SHULKER_SHELL": 3000,
    "BREEZE_ROD": 600, "TOTEM_OF_UNDYING": 15000, "SADDLE": 2000, "COD": 40, "SALMON": 50, "TROPICAL_FISH": 80,
    "PUFFERFISH": 80, "FEATHER": 30, "INK_SAC": 40, "LEATHER": 120, "WHEAT_SEEDS": 20, "BEEF": 60, "PORKCHOP": 60,
    "CHICKEN": 50, "MUTTON": 50, "RABBIT": 60, "GLOWSTONE_DUST": 60, "BEETROOT": 30, "PAPER": 30, "BRICK": 15,
}


def buy(material: str) -> float | None:
    entry = PRICES.get(material)
    if entry:
        return entry["buy"]
    if material in FALLBACK:
        return float(FALLBACK[material])
    if material.endswith("_PLANKS") and "OAK_PLANKS" in PRICES:
        return PRICES["OAK_PLANKS"]["buy"]
    if material in DERIVED:
        base, factor = DERIVED[material]
        if base != material and base in PRICES:
            return PRICES[base]["buy"] * factor
    return None


def sell(material: str) -> float | None:
    entry = PRICES.get(material)
    if entry and "sell" in entry:
        return entry["sell"]
    value = buy(material)
    return None if value is None else value * SELL_RATIO


def nice(amount: float) -> int:
    """Rounds money to two significant digits (1234 -> 1200, 87 -> 90), at least 10."""
    if amount < 10:
        return 10
    digits = len(str(int(amount))) - 2
    step = 10 ** max(digits, 1)
    return int(round(amount / step) * step)
