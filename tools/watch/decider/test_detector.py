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

    # a hut: each layer fills 3x3 columns, corners first, so a few blocks already span 3x3
    HUT = [(0, 0), (2, 2), (0, 2), (2, 0), (1, 1), (1, 0), (0, 1), (2, 1), (1, 2)]

    def place(self, n, cx=0, cz=0, uuid=A, material="minecraft:oak_planks", world="world", y=64):
        rows = []
        for i in range(n):
            self.rowid += 1
            dx, dz = self.HUT[i % 9]
            rows.append((self.rowid, 1_700_000_000, uuid, world, cx * 16 + 3 + dx, y + i // 9, cz * 16 + 3 + dz,
                         material, 1, 0))
        return self.p.apply(rows)

    def place_at(self, points, uuid=A, material="minecraft:cobblestone", world="world"):
        rows = []
        for x, y, z in points:
            self.rowid += 1
            rows.append((self.rowid, 1_700_000_000, uuid, world, x, y, z, material, 1, 0))
        return self.p.apply(rows)

    def run_detector(self, detections=()):
        return detector.candidates(self.p, self.state, None, detections, now_ms=1)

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

    def test_claimed_team_is_never_detected(self):
        # claimed teams claim their chunks themselves; detection is only for players who did not claim
        self.state["owners"] = [{"id": f"team:{TEAM}", "status": "CLAIMED", "chunks": ["world:0:0"]}]
        self.place(20, cx=0)
        self.place(15, cx=1)
        self.place(15, cx=4, uuid=B)
        self.assertEqual([f"player:{B}"], [d["owner"] for d in self.run_detector()])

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

    def test_same_builder_under_a_new_owner_is_not_proposed_again(self):
        # 2026-12-15 live: a team disbanded (or a player left it), so the same blocks counted for "player:<uuid>"
        # and the base came back as a second detection next to the team's open one.
        self.place(20)
        [d] = self.run_detector()
        d["status"] = "pending"
        self.state["teams"] = {}
        self.assertEqual([], self.run_detector([d]))
        d["status"] = "confirmed"
        self.assertEqual([], self.run_detector([d]))

    def test_same_builder_denied_under_old_owner_stays_denied(self):
        self.place(20)
        [d] = self.run_detector()
        d["status"] = "denied"
        self.state["teams"] = {}
        self.assertEqual([], self.run_detector([d]))
        self.place(50, y=120)
        self.assertEqual(1, len(self.run_detector([d])))

    def test_other_builder_in_a_chunk_of_an_open_base_is_still_seen(self):
        self.place(20, uuid=B)
        [d] = self.run_detector()
        d["status"] = "pending"
        self.place(20, cx=5)
        [d2] = self.run_detector([d])
        self.assertEqual(f"team:{TEAM}", d2["owner"])

    def test_denied_chunk_waits_for_50_more(self):
        self.place(20)
        [d] = self.run_detector()
        d["status"] = "denied"
        self.assertEqual([], self.run_detector([d]))
        self.place(49, y=120)
        self.assertEqual([], self.run_detector([d]))
        self.place(1, y=200)
        self.assertEqual(1, len(self.run_detector([d])))

    def test_flowing_water_is_no_base(self):
        # CoreProtect logs flowing water as placed by the player who poured it (2026-12-15: 2024 "blocks" in a cave)
        self.place(200, material="minecraft:water")
        self.place(30, cx=2, material="minecraft:lava")
        self.place(10, cx=4, material="minecraft:nether_portal")
        self.assertEqual([], self.run_detector())
        self.assertEqual({}, self.p.entries("world", 0, 0))

    def test_water_over_a_block_takes_it(self):
        self.place(12)
        self.assertEqual(1, len(self.run_detector()))
        self.place(1, material="minecraft:water")  # same spot as the first block
        self.assertEqual([], self.run_detector())

    def test_old_water_in_index_is_ignored(self):
        # index files written before the fix still hold WATER entries
        self.p._write("world", 0, 0, {cp.pack(3 + i % 3, 64 + i // 9, 3 + i // 3 % 3): [A, 1, "WATER"] for i in range(50)})
        self.assertEqual({}, self.p.entries("world", 0, 0))
        self.assertEqual([], self.run_detector())

    def test_pillar_is_no_base(self):
        self.place_at([(5, 60 + i, 5) for i in range(27)])
        self.assertEqual([], self.run_detector())

    def test_two_by_two_tower_is_no_base(self):
        self.place_at([(5 + i % 2, 90 + i // 4, 5 + i // 2 % 2) for i in range(24)])
        self.assertEqual([], self.run_detector())

    def test_path_two_wide_is_no_base(self):
        self.place_at([(x, 17, z) for x in range(1, 13) for z in (6, 7)])
        self.assertEqual([], self.run_detector())

    def test_pillar_with_a_bed_still_counts(self):
        # markers keep the low bar: a bed or chest plus 6 blocks is proposed whatever the shape
        self.place_at([(5, 60 + i, 5) for i in range(8)])
        self.place_at([(6, 60, 5)], material="minecraft:red_bed")
        [d] = self.run_detector()
        self.assertEqual({"BED": 1}, d["markers"])

    def test_denied_chunk_comes_back_with_a_marker(self):
        self.place(20)
        [d] = self.run_detector()
        d["status"] = "denied"
        self.assertEqual({"world:0:0": 0}, d["chunkMarkers"])
        self.assertEqual([], self.run_detector([d]))
        self.place_at([(10, 64, 10)], material="minecraft:chest")
        [d2] = self.run_detector([d])
        self.assertEqual({"CHEST": 1}, d2["markers"])

    def test_recount_leaves_out_water(self):
        self.place(20)
        d = {"owner": f"team:{TEAM}", "chunks": ["world:0:0"], "counts": {"world:0:0": 900}}
        self.place(9, y=150, material="minecraft:chest")
        counts, markers = detector.recount(self.p, self.state, d)
        self.assertEqual({"world:0:0": 29}, counts)
        self.assertEqual({"world:0:0": 9}, markers)

    def test_tp_lands_on_the_bed(self):
        self.place(20)
        self.place_at([(10, 70, 12)], material="minecraft:red_bed")
        [d] = self.run_detector()
        self.assertEqual([10, 71, 12], d["tp"])

    def test_tp_without_markers_lands_on_a_block_near_the_middle(self):
        self.place(20)
        [d] = self.run_detector()
        x, y, z = d["tp"]
        self.assertIn((x, y - 1, z), {cp.unpack(k) for k in self.p.entries("world", 0, 0)})

    def test_added_chunks_are_not_proposed_again(self):
        self.place(20)
        [d] = self.run_detector()
        d.update(status="confirmed", offered=d["chunks"] + ["world:1:0"], added=["world:1:0"])
        self.place(20, cx=1)
        self.assertEqual([], self.run_detector([d]))

    def test_nether_base(self):
        self.place(12, world="world_nether", cx=-3, cz=7)
        [d] = self.run_detector()
        self.assertEqual("world_nether", d["world"])
        self.assertEqual(["world_nether:-3:7"], d["chunks"])

    def test_changed_only_looks_around(self):
        self.place(20, cx=0)
        changed = self.place(20, cx=30)
        found = detector.candidates(self.p, self.state, changed, (), now_ms=1)
        self.assertEqual([["world:30:0"]], [d["chunks"] for d in found])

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
