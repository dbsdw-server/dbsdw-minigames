"""Tests for claims_view: the level of a base and its top-down picture."""
from __future__ import annotations

import io
import unittest
from types import SimpleNamespace

import numpy as np

import claims_view
import coreprotect as cp

A = "aaaaaaaa-1111-4222-8333-944455556666"


class FakeWorld:
    """Stone everywhere up to y 63 with an air room at y -30..-27 in chunk 0,0 that has an oak floor at y -31."""

    def chunk(self, cx, cz):
        sections = {}
        for sy in range(-4, 4):
            idx = np.zeros((16, 16, 16), np.int64)  # [y][z][x] -> states
            for ly in range(16):
                y = sy * 16 + ly
                if y > 63:
                    idx[ly] = 1
                elif cx == 0 and cz == 0 and -30 <= y <= -27:
                    idx[ly, 4:12, 4:12] = 1
                elif cx == 0 and cz == 0 and y == -31:
                    idx[ly, 4:12, 4:12] = 2
            sections[sy] = (["minecraft:stone", "minecraft:air", "minecraft:oak_planks"], idx.reshape(-1))
        return SimpleNamespace(sections=sections)


class Colors:
    def get(self, name):
        return {"stone": (120, 120, 120), "oak_planks": (160, 120, 70)}.get(name, (200, 0, 200))


DET = {"id": "d1", "world": "world", "owner": f"player:{A}", "status": "pending", "chunks": ["world:0:0"],
       "refused": {}, "yRange": [-31, -29]}


class ViewTest(unittest.TestCase):
    def test_proof_level_is_above_the_busiest_floor(self):
        spots = [[5, -30, 5, "CHEST"], [6, -30, 5, "CHEST"], [7, 10, 5, "BED"]]
        self.assertEqual([(-30, 2), (10, 1)], claims_view.floors(spots))
        self.assertEqual(-28, claims_view.proof_level(DET, spots))
        self.assertEqual(-28, claims_view.proof_level(DET, []))  # top block + 1

    def test_bounds_add_a_margin_and_cap_huge_bases(self):
        self.assertEqual((-16, -16, 48, 48), claims_view.bounds(DET))
        huge = dict(DET, chunks=[f"world:{i}:0" for i in range(40)])
        x0, _, w, _ = claims_view.bounds(huge)
        self.assertEqual(claims_view.MAX_SIDE_CHUNKS * 16, w)
        self.assertLessEqual(x0, 20 * 16)

    def test_slice_shows_the_floor_of_the_room_not_the_rock(self):
        x0, z0, img = claims_view.slice_rgba(FakeWorld(), DET, -28, Colors())
        px = img.load()
        room = px[8 - x0, 8 - z0]
        rock = px[0 - x0, 0 - z0]
        self.assertGreater(room[0], room[2] + 30)  # oak, darker with depth but still brown
        self.assertEqual(rock[0], rock[2])  # stone at the level itself

    def test_payload_and_picture(self):
        got = claims_view.slice_payload(FakeWorld(), DET, -28, Colors())
        self.assertEqual((-16, -16, 48, 48, -28), (got["x0"], got["z0"], got["w"], got["h"], got["y"]))
        png = claims_view.picture(FakeWorld(), DET, [[5, -30, 5, "CHEST"]], Colors())
        self.assertTrue(png.startswith(b"\x89PNG"))
        self.assertIsNone(claims_view.picture(None, DET, [], Colors()))

    def test_placed_blocks_of_every_owner(self):
        import tempfile
        from pathlib import Path
        p = cp.Placements(Path(tempfile.mkdtemp()))
        p.apply([(1, 1_700_000_000, A, "world", 5, -30, 5, "minecraft:chest", 1, 0),
                 (2, 1_700_000_000, "bbbbbbbb-1111-4222-8333-944455556666", "world", 6, -30, 5, "minecraft:stone", 1, 0)])
        got = claims_view.placed_blocks(p, {"teams": {}}, DET)
        self.assertEqual((["chest"], [[5, -30, 5, 0]]), (got["names"], got["blocks"]))
        self.assertEqual(2, len(claims_view.placed_blocks(p, {"teams": {}}, dict(
            DET, owners=[f"player:{A}", "player:bbbbbbbb-1111-4222-8333-944455556666"]))["blocks"]))


if __name__ == "__main__":
    unittest.main()
