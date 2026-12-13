"""Tests for the DbsdwClaims base detector."""
from __future__ import annotations

import shutil
import tempfile
import unittest
from pathlib import Path

import coreprotect as cp
import detector

A = "aaaaaaaa-1111-4222-8333-944455556666"
A2 = "a2a2a2a2-1111-4222-8333-944455556666"
B = "bbbbbbbb-1111-4222-8333-944455556666"
TEAM = "11111111-2222-4333-8444-555555555555"


class DetectorTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.p = cp.Placements(self.dir)
        self.rowid = 0
        self.state = {"teams": {TEAM: [A, A2]}, "teamNames": {TEAM: "Wolves"}, "owners": [], "wg": []}

    def tearDown(self):
        shutil.rmtree(self.dir, ignore_errors=True)

    def place(self, n, cx=0, cz=0, uuid=A, material="minecraft:oak_planks", world="world", y=64):
        rows = []
        for i in range(n):
            self.rowid += 1
            rows.append((self.rowid, 1_700_000_000, uuid, world, cx * 16 + i % 16, y + i // 16, cz * 16 + 3, material, 1, 0))
        return self.p.apply(rows)

    def run_detector(self, detections=()):
        # the threshold tests look at every owner; claimed-only is tested on its own below
        return detector.candidates(self.p, self.state, None, detections, now_ms=1, claimed_only=False)

    def test_twelve_blocks_make_base(self):
        self.place(12)
        [d] = self.run_detector()
        self.assertEqual("base", d["kind"])
        self.assertEqual(f"team:{TEAM}", d["owner"])
        self.assertEqual("Wolves", d["ownerName"])
        self.assertEqual(["world:0:0"], d["chunks"])
        self.assertEqual(12, d["blocks"])

    def test_marker_plus_six(self):
        self.place(5)
        self.place(1, material="minecraft:chest", y=100)
        [d] = self.run_detector()
        self.assertEqual({"CHEST": 1}, d["markers"])
        self.assertEqual(6, d["blocks"])

    def test_marker_plus_five_no(self):
        self.place(4)
        self.place(1, material="minecraft:chest", y=100)
        self.assertEqual([], self.run_detector())

    def test_eleven_blocks_no(self):
        self.place(11)
        self.place(5, cx=4)
        self.assertEqual([], self.run_detector())

    def test_border_pair_counts(self):
        self.place(6, cx=0)
        self.place(6, cx=1)
        [d] = self.run_detector()
        self.assertEqual(["world:0:0", "world:1:0"], d["chunks"])

    def test_cluster_and_fringe(self):
        self.place(20, cx=0)
        self.place(20, cx=1, cz=1)
        self.place(3, cx=2, cz=1)
        self.place(2, cx=-1)
        [d] = self.run_detector()
        self.assertEqual(["world:0:0", "world:1:1", "world:2:1"], d["chunks"])

    def test_foreign_chunk_refused(self):
        self.place(20, cx=0)
        self.place(20, cx=1)
        self.place(3, cx=1, uuid=B, y=100)
        [d] = self.run_detector()
        self.assertEqual(["world:0:0"], d["chunks"])
        self.assertEqual({"world:1:0": "foreign-blocks"}, d["refused"])

    def test_teammate_blocks_are_not_foreign(self):
        self.place(20)
        self.place(5, uuid=A2, y=100)
        [d] = self.run_detector()
        self.assertEqual({}, d["refused"])
        self.assertEqual(25, d["blocks"])

    def test_near_region_refused(self):
        self.state["wg"] = [{"world": "world", "id": "spawn", "minX": 40, "minZ": -50, "maxX": 100, "maxZ": 50}]
        self.place(20, cx=0)
        self.place(20, cx=1)
        [d] = self.run_detector()
        self.assertEqual(["world:0:0"], d["chunks"])
        self.assertEqual({"world:1:0": "near-region"}, d["refused"])

    def test_region_in_other_world_ignored(self):
        self.state["wg"] = [{"world": "world_nether", "id": "x", "minX": 0, "minZ": 0, "maxX": 10, "maxZ": 10}]
        self.place(20)
        self.assertEqual(1, len(self.run_detector()))

    def test_expansion_touching_claim(self):
        self.state["owners"] = [{"id": f"team:{TEAM}", "status": "CLAIMED", "chunks": ["world:0:0"]}]
        self.place(20, cx=0)
        self.place(15, cx=1)
        [d] = self.run_detector()
        self.assertEqual("expansion", d["kind"])
        self.assertEqual(["world:1:0"], d["chunks"])

    def test_claimed_by_other_team_is_taken(self):
        self.state["owners"] = [{"id": f"player:{B}", "status": "CLAIMED", "chunks": ["world:1:0"]}]
        self.place(20, cx=0)
        self.place(20, cx=1)
        [d] = self.run_detector()
        self.assertEqual({"world:1:0": "taken"}, d["refused"])

    def test_unclaiming_owner_gets_nothing(self):
        self.state["owners"] = [{"id": f"team:{TEAM}", "status": "UNCLAIMING", "chunks": ["world:5:5"]}]
        self.place(20)
        self.assertEqual([], self.run_detector())

    def test_overlap_not_offered_twice(self):
        self.place(20, cx=0)
        [d] = self.run_detector()
        d["status"] = "pending"
        self.place(20, cx=1)
        [d2] = self.run_detector([d])
        self.assertEqual(["world:1:0"], d2["chunks"])
        d2["status"] = "confirmed"
        self.assertEqual([], self.run_detector([d, d2]))

    def test_denied_chunk_waits_for_50_more(self):
        self.place(20)
        [d] = self.run_detector()
        d["status"] = "denied"
        self.assertEqual([], self.run_detector([d]))
        self.place(49, y=120)
        self.assertEqual([], self.run_detector([d]))
        self.place(1, y=200)
        self.assertEqual(1, len(self.run_detector([d])))

    def test_nether_base(self):
        self.place(12, world="world_nether", cx=-3, cz=7)
        [d] = self.run_detector()
        self.assertEqual("world_nether", d["world"])
        self.assertEqual(["world_nether:-3:7"], d["chunks"])

    def test_changed_only_looks_around(self):
        self.place(20, cx=0)
        changed = self.place(20, cx=30)
        found = detector.candidates(self.p, self.state, changed, (), now_ms=1, claimed_only=False)
        self.assertEqual([["world:30:0"]], [d["chunks"] for d in found])

    def test_only_claimed_teams_are_detected(self):
        self.place(12, uuid=A)
        self.place(12, cx=5, uuid=B)
        self.assertEqual([], detector.candidates(self.p, self.state, None, (), now_ms=1))
        self.state["owners"] = [{"id": f"team:{TEAM}", "status": "CLAIMED", "chunks": []}]
        found = detector.candidates(self.p, self.state, None, (), now_ms=1)
        self.assertEqual([f"team:{TEAM}"], [d["owner"] for d in found])

    def test_old_suggestion_no_longer_blocks(self):
        self.place(12)
        self.state["owners"] = [{"id": f"team:{TEAM}", "status": "CLAIMED", "chunks": []}]
        old = {"id": "x", "owner": f"team:{TEAM}", "status": "suggested", "chunks": ["world:0:0"], "created": 1}
        self.assertEqual([], detector.candidates(self.p, self.state, None, [old], now_ms=2))
        later = 1 + detector.SUGGEST_LIFETIME_MS
        self.assertEqual(1, len(detector.candidates(self.p, self.state, None, [old], now_ms=later)))

    def test_ai_line(self):
        self.place(20)
        self.place(1, material="minecraft:red_bed")
        [d] = self.run_detector()
        line = detector.ai_line(lambda s, q, p: {"kind": {"base": 0.8, "farm": 0.2}}, d)
        self.assertEqual("Looks like a base (80%)", line)
        self.assertEqual("", detector.ai_line(lambda s, q, p: 1 / 0, d))
        self.assertIn("1 bed", detector.findings(d))


if __name__ == "__main__":
    unittest.main()
