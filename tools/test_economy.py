"""Reward balance: effort values (tools/economy/effort.py) and the quests and collections built from them.

Run: python3 -m unittest discover -s tools
"""

from __future__ import annotations

import json
import re
import statistics
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools" / "economy"))
import effort  # noqa: E402
import prices  # noqa: E402


class EffortValues(unittest.TestCase):
    def test_every_listed_item_has_a_value(self):
        for material in list(effort.RAW) + list(effort.CRAFTED):
            with self.subTest(material=material):
                self.assertIsNotNone(effort.value(material))
                self.assertGreater(effort.value(material), 0)

    def test_farmable_items_are_not_worth_more_than_hand_mined_rarities(self):
        diamond = effort.value("DIAMOND")
        for farmable in ["TOTEM_OF_UNDYING", "SHULKER_SHELL", "EMERALD", "IRON_INGOT", "GOLD_INGOT", "ENDER_PEARL",
                         "BLAZE_ROD", "TRIDENT"]:
            with self.subTest(material=farmable):
                self.assertLess(effort.value(farmable), 2.5 * diamond)

    def test_farms_beat_hand_mining_for_metals(self):
        self.assertLess(effort.value("IRON_INGOT"), effort.value("RAW_IRON"))
        self.assertLess(effort.value("GOLD_INGOT"), effort.value("RAW_GOLD"))

    def test_hand_in_never_beats_buying_from_the_shop(self):
        for material in prices.PRICES:
            pay = prices.deliver_pay(material)
            if pay is not None:
                with self.subTest(material=material):
                    self.assertLessEqual(pay, prices.shop_buy(material) * prices.BUY_GUARD + 1e-9)


def load_quests() -> dict[str, dict]:
    """The parts of quests.yml these tests need (tier, pool, money, delivered items), without a YAML library."""
    quests: dict[str, dict] = {}
    current: dict = {}
    for line in (ROOT / "quests/src/main/resources/quests.yml").read_text(encoding="utf-8").splitlines():
        if m := re.match(r"^  ([a-z0-9_\-]+):$", line):
            current = quests.setdefault(m.group(1), {"pool": "story", "delivers": []})
        elif m := re.match(r'^    (tier|pool): (".*")$', line):
            current[m.group(1)] = json.loads(m.group(2))
        elif m := re.match(r"^(?:      money: |    reward: \{money: )(\d+)", line):
            current["money"] = int(m.group(1))
        elif m := re.match(r'^        deliver: (".*")$', line):
            current["delivers"].append(json.loads(m.group(1)))
    return quests


class GeneratedRewards(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.quests = load_quests()

    def test_no_quest_pays_more_than_twice_its_tier_median(self):
        sys.path.insert(0, str(ROOT / "tools" / "quests"))
        import generate_quests as gen
        for pool, medians in gen.TARGET_MEDIAN.items():
            for n, tier in enumerate(gen.TIERS):
                money = [q["money"] for q in self.quests.values() if q["pool"] == pool and q["tier"] == tier]
                if not money:
                    continue
                with self.subTest(pool=pool, tier=tier):
                    self.assertLessEqual(max(money), prices.nice(medians[n] * gen.MAX_OVER_MEDIAN))
                    self.assertAlmostEqual(statistics.median(money) / medians[n], 1.0, delta=0.15)

    def test_totem_hand_in_pays_like_an_ordinary_quest(self):
        for qid, q in self.quests.items():
            if "TOTEM_OF_UNDYING" in q["delivers"]:
                with self.subTest(quest=qid):
                    self.assertLessEqual(q["money"], 2 * 17000)


if __name__ == "__main__":
    unittest.main()
