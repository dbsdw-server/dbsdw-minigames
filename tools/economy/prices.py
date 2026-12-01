"""Item values for balancing quest and collection rewards (shared by tools/quests and tools/collections).

Rewards are valued by effort (effort.py): how hard an item is to get on the DBSDW survival server. The bazaar shop
prices (shop_prices.json, a snapshot of bazaar_catalog.sk) are only used as a guard: a hand-in never pays more than
BUY_GUARD x the shop's buy price, so buying an item from the shop to hand it in never makes money.

Rules used by the generators:
  * value(m): what one m is worth by effort (sell-value terms).
  * Deliver goals take items, so they pay DELIVER_RATE x value (capped by the shop guard).
  * Gather goals (mine, kill, harvest) let the player keep the produce, so they pay GATHER_RATE x its value on top.
"""

from __future__ import annotations

import json
from pathlib import Path

import effort

_DATA = json.loads((Path(__file__).with_name("shop_prices.json")).read_text(encoding="utf-8"))
SELL_RATIO = _DATA["sell_ratio"]
PRICES = _DATA["prices"]
DELIVER_RATE = 1.5
GATHER_RATE = 0.4
BUY_GUARD = 0.9  # a hand-in pays at most this share of the shop's buy price per item


def value(material: str) -> float | None:
    """Effort value of one item, or None when it has none (collectibles: paid by rarity or as effort)."""
    return effort.value(material)


def shop_buy(material: str) -> float | None:
    """The bazaar's buy price, or None when the shop does not sell it."""
    entry = PRICES.get(material)
    return entry["buy"] if entry else None


def deliver_pay(material: str) -> float | None:
    """What handing in one item pays: DELIVER_RATE x value, never more than BUY_GUARD x the shop buy price."""
    v = value(material)
    if v is None:
        return None
    pay = v * DELIVER_RATE
    buy = shop_buy(material)
    return min(pay, buy * BUY_GUARD) if buy is not None else pay


def nice(amount: float) -> int:
    """Rounds money to two significant digits (1234 -> 1200, 87 -> 90), at least 10."""
    if amount < 10:
        return 10
    digits = len(str(int(amount))) - 2
    step = 10 ** max(digits, 1)
    return int(round(amount / step) * step)
