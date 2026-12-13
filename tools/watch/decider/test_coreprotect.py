"""Tests for the CoreProtect placements index (DbsdwClaims)."""
from __future__ import annotations

import shutil
import tempfile
import unittest
from pathlib import Path

import coreprotect as cp

A = "5c6b2e4a-1111-4222-8333-944455556666"
B = "7d7b2e4a-1111-4222-8333-944455556666"


def row(rowid, x, y, z, material="minecraft:stone", action=1, uuid=A, world="world", rolled_back=0, t=1_700_000_000):
    return (rowid, t, uuid, world, x, y, z, material, action, rolled_back)


class FakeCursor:
    def __init__(self, conn):
        self.conn = conn

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False

    def execute(self, sql, args):
        self.conn.calls.append((sql, args))
        self.result = self.conn.answers.pop(0) if self.conn.answers else []

    def fetchone(self):
        return self.result[0] if self.result else None

    def fetchall(self):
        return self.result


class FakeConn:
    def __init__(self, answers):
        self.answers = list(answers)
        self.calls = []

    def cursor(self):
        return FakeCursor(self)


class PlacementsTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.p = cp.Placements(self.dir)

    def tearDown(self):
        shutil.rmtree(self.dir, ignore_errors=True)

    def test_pack_matches_java(self):
        # the same numbers as PlacementTrackerTest
        self.assertEqual(-274877882432, cp.pack(-1, -64, 5))
        self.assertEqual(8246332962271461695, cp.pack(29999984, 319, -29999984))
        self.assertEqual(34084858593350, cp.pack(123, 70, -456))
        self.assertEqual((-1, -64, 5), cp.unpack(cp.pack(-1, -64, 5)))
        self.assertEqual((29999984, 319, -29999984), cp.unpack(8246332962271461695))

    def test_place_then_break_removes(self):
        changed = self.p.apply([row(1, 10, 64, 10), row(2, 11, 64, 10), row(3, 10, 64, 10, action=0, uuid=B)])
        self.assertEqual({("world", 0, 0)}, changed)
        e = self.p.entries("world", 0, 0)
        self.assertEqual([cp.pack(11, 64, 10)], list(e))
        self.assertEqual([A, 1_700_000_000_000, "STONE"], e[cp.pack(11, 64, 10)])

    def test_rolled_back_ignored(self):
        self.p.apply([row(1, 10, 64, 10, rolled_back=1), row(2, -1, 64, -1)])
        self.assertEqual({}, self.p.entries("world", 0, 0))
        self.assertEqual(1, len(self.p.entries("world", -1, -1)))

    def test_natural_placer_is_nobody(self):
        self.p.apply([row(1, 10, 64, 10), row(2, 10, 64, 10, uuid="#fire")])
        self.assertEqual({}, self.p.entries("world", 0, 0))

    def test_cursor_persists(self):
        self.p.apply([row(7, 1, 1, 1), row(9, 2, 2, 2)])
        self.assertEqual(9, cp.Placements(self.dir).last_rowid)

    def test_chunk_has_3x3_markers(self):
        self.p.apply([row(1, 5, 64, 5), row(2, 20, 64, 5, "minecraft:chest"), row(3, 40, 64, 5, "minecraft:red_bed"),
                      row(4, 6, 64, 5, "minecraft:ender_chest")])
        c = self.p.chunk("world", 0, 0)
        self.assertEqual([[cp.pack(5, 64, 5), A, 1_700_000_000_000], [cp.pack(6, 64, 5), A, 1_700_000_000_000]],
                         sorted(c["blocks"]))
        self.assertEqual([[cp.pack(20, 64, 5), A]], c["markers"])  # the bed is 2 chunks away; ender chests are personal

    def test_markers(self):
        for m in ("CHEST", "OAK_DOOR", "WHITE_BED", "BLUE_SHULKER_BOX", "SHULKER_BOX", "CHIPPED_ANVIL"):
            self.assertTrue(cp.is_marker(m), m)
        for m in ("ENDER_CHEST", "IRON_TRAPDOOR", "OAK_TRAPDOOR", "STONE"):
            self.assertFalse(cp.is_marker(m), m)

    def test_fetch_first_run_starts_30_days_back(self):
        conn = FakeConn([[(500,)], [row(500, 1, 1, 1)]])
        rows = cp.fetch(conn, None, ("world",), now_ms=40 * cp.DAY_MS)
        self.assertEqual(1, len(rows))
        self.assertEqual((10 * 86400,), conn.calls[0][1])
        self.assertEqual((499, "world", cp.BATCH), conn.calls[1][1])

    def test_fetch_skips_rows_of_other_worlds(self):
        conn = FakeConn([[], [(1234,)]])
        rows = cp.fetch(conn, 1000, ("world",))
        self.p.apply(rows)
        self.assertEqual(1234, self.p.last_rowid)
        self.assertEqual([], list(self.p.all_chunks()))

    def test_bad_world_names_refused(self):
        with self.assertRaises(ValueError):
            self.p.entries("../etc", 0, 0)


if __name__ == "__main__":
    unittest.main()
