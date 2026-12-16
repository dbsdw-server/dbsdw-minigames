"""Tests for DbsdwClaims in the decider: store, staff decisions, plugin API, site API."""
from __future__ import annotations

import http.client
import json
import shutil
import tempfile
from types import SimpleNamespace
import threading
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlencode

import accounts as acc
import app
import archive as arch
import claims
import coreprotect as cp
import detector
import engine
import web
from avatars import Avatars
from db import Database

TOKEN = "t" * 32
A = "aaaaaaaa-1111-4222-8333-944455556666"
B = "bbbbbbbb-1111-4222-8333-944455556666"
TEAM = "11111111-2222-4333-8444-555555555555"
OWNER = f"team:{TEAM}"


def detection(det_id="d1", chunks=("world:0:0", "world:1:0", "world:2:0"), owner=OWNER, kind="base"):
    return {"id": det_id, "kind": kind, "world": "world", "owner": owner, "ownerName": "Wolves", "placers": [A],
            "chunks": list(chunks), "refused": {"world:3:0": "foreign-blocks"}, "counts": {}, "blocks": 40,
            "markers": {"CHEST": 2, "BED": 1}, "beds": 1, "score": 0.9, "center": [8, 64, 8], "yRange": [64, 70],
            "footprint": 30, "ai": "Looks like a base (80%)"}


class StoreTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.pushed = []
        self.store = claims.ClaimsStore(self.dir, lambda q, c: self.pushed.append((q, c)), now=lambda: 1000)
        self.events = []
        self.store.listeners.append(lambda e, d: self.events.append((e, d.get("id"))))

    def tearDown(self):
        shutil.rmtree(self.dir, ignore_errors=True)

    def test_prices_match_java(self):
        p = {"free": 2, "start": 500, "factor": 1.5}
        self.assertEqual(0, claims.price_of(p, 0, 2))
        self.assertEqual(500 + 750 + 1125, claims.price_of(p, 0, 5))
        self.assertEqual(750, claims.price_of(p, 3, 1))

    def test_confirm_queues_offer_without_unticked(self):
        self.store.add(detection())
        det = self.store.decide("d1", "site:Staff1", "confirm", ["world:1:0"])
        self.assertEqual("confirmed", det["status"])
        self.assertEqual(["world:0:0", "world:2:0"], det["offered"])
        sent = [c for q, c in self.pushed if c["type"] == "claims.base"]
        self.assertEqual([{"type": "claims.base", "id": "d1", "owner": OWNER, "chunks": ["world:0:0", "world:2:0"],
                           "time": 1000}], sent)
        self.assertEqual({claims.QUEUE}, {q for q, _ in self.pushed})
        self.assertIn(("decided", "d1"), self.events)

    def test_same_builder_next_door_merges_into_the_waiting_base(self):
        self.store.add(detection("d1", chunks=("world:0:0",)))
        self.store.now = lambda: 2000
        got = self.store.add(dict(detection("d2", chunks=("world:1:0", "world:1:1"), owner=f"player:{A}"),
                                  refused={"world:0:0": "foreign-blocks"}, blocks=10, markers={"CHEST": 1}))
        self.assertEqual("d1", got["id"])
        d1 = self.store.get("d1")
        self.assertEqual("pending", d1["status"])
        self.assertEqual(["world:0:0", "world:1:0", "world:1:1"], d1["chunks"])
        self.assertEqual(f"player:{A}", d1["owner"])  # the newest owner id is the one the plugin knows now
        self.assertEqual({"world:3:0": "foreign-blocks"}, d1["refused"])  # its own chunk is no longer refused
        self.assertEqual(50, d1["blocks"])
        self.assertEqual({"CHEST": 3, "BED": 1}, d1["markers"])
        d2 = self.store.get("d2")
        self.assertEqual(("merged", "d1"), (d2["status"], d2["mergedInto"]))
        self.assertEqual([d1["id"]], [d["id"] for d in self.store.detections("pending")])
        self.assertIn(("decided", "d2"), self.events)
        self.assertIn(("decided", "d1"), self.events)

    def test_other_builder_next_door_merges_too(self):
        # owner 2026-12-16: bases of several teams or players with touching chunks are one base
        self.store.add(detection("d1", chunks=("world:0:0",)))
        self.store.add(dict(detection("d2", chunks=("world:1:0",), owner=f"player:{B}"), placers=[B]))
        [d1] = self.store.detections("pending")
        self.assertEqual("d1", d1["id"])
        self.assertEqual(OWNER, d1["owner"])
        self.assertEqual([OWNER, f"player:{B}"], d1["owners"])
        det = self.store.decide("d1", "x", "confirm")
        sent = [c for _, c in self.pushed if c["type"] == "claims.base"]
        self.assertEqual([("d1", OWNER), (claims.ClaimsStore._base_id(det, f"player:{B}"), f"player:{B}")],
                         [(c["id"], c["owner"]) for c in sent])
        self.assertTrue(all(c["chunks"] == ["world:0:0", "world:1:0"] for c in sent))

    def test_same_builder_far_away_stays_apart(self):
        self.store.add(detection("d1", chunks=("world:0:0",)))
        self.store.add(detection("d2", chunks=("world:5:0",), owner=f"player:{A}"))
        self.assertEqual(2, len(self.store.detections("pending")))

    def test_denied_bases_are_not_merged(self):
        self.store.add(detection("d1", chunks=("world:0:0",)))
        self.store.decide("d1", "x", "deny")
        self.store.add(detection("d2", chunks=("world:1:0",), owner=f"player:{A}"))
        self.assertEqual("pending", self.store.get("d2")["status"])

    def test_protected_base_grows_by_itself(self):
        self.store.add(detection("d1", chunks=("world:0:0",)))
        self.store.decide("d1", "x", "confirm")
        self.pushed.clear()
        self.store.add(detection("d2", chunks=("world:1:0", "world:2:0")))
        d1 = self.store.get("d1")
        self.assertEqual("confirmed", d1["status"])
        self.assertEqual(["world:0:0", "world:1:0", "world:2:0"], d1["offered"])
        self.assertEqual("merged", self.store.get("d2")["status"])
        [sent] = [c for _, c in self.pushed if c["type"] == "claims.base"]
        self.assertEqual(("d1", ["world:0:0", "world:1:0", "world:2:0"]), (sent["id"], sent["chunks"]))

    def test_protected_base_five_chunks_bigger_waits_for_staff(self):
        self.store.add(detection("d1", chunks=("world:0:0",)))
        self.store.decide("d1", "x", "confirm")
        self.store.add(detection("d2", chunks=("world:1:0", "world:2:0", "world:3:0", "world:4:0")))
        self.assertEqual("confirmed", self.store.get("d1")["status"])  # +4
        self.pushed.clear()
        self.store.add(detection("d3", chunks=("world:5:0",)))  # +5
        d1 = self.store.get("d1")
        self.assertEqual("pending", d1["status"])
        self.assertEqual(1, d1["regrow"]["from"])
        self.assertEqual(5, len(d1["regrow"]["protected"]))
        self.assertEqual([], [c for _, c in self.pushed if c["type"] == "claims.base"])  # old protection stays
        self.assertEqual(6, len(claims.ClaimsStore._det_chunks(d1)))
        self.assertTrue(self.store.base_chunks() >= set(claims.ClaimsStore._det_chunks(d1)))
        det = self.store.decide("d1", "x", "confirm")
        self.assertEqual((6, None), (det["confirmedSize"], det.get("regrow")))
        self.store.add(detection("d4", chunks=("world:6:0",)))
        self.assertEqual("confirmed", self.store.get("d1")["status"])  # counted from the new confirm

    def test_touching_protected_bases_become_one(self):
        # 2026-12-16 live: one cave base was 7 protected bases next to each other
        self.store.add(detection("d1", chunks=("world:0:0",)))
        self.store.decide("d1", "x", "confirm")
        self.store.add(dict(detection("d2", chunks=("world:5:0",), owner=f"player:{B}"), placers=[B]))
        self.store.decide("d2", "x", "confirm")
        self.store._save(dict(self.store.get("d2"), offered=["world:1:0"], chunks=["world:1:0"]))
        self.pushed.clear()
        self.assertEqual(1, self.store.merge_waiting())
        d1, d2 = self.store.get("d1"), self.store.get("d2")
        self.assertEqual(("confirmed", ["world:0:0", "world:1:0"], 2), (d1["status"], d1["offered"], d1["confirmedSize"]))
        self.assertEqual("merged", d2["status"])
        sent = [(c["id"], c["owner"], c["chunks"]) for _, c in self.pushed if c["type"] == "claims.base"]
        self.assertIn(("d2", f"player:{B}", []), sent)
        self.assertIn(("d1", OWNER, ["world:0:0", "world:1:0"]), sent)
        self.assertIn((claims.ClaimsStore._base_id(d1, f"player:{B}"), f"player:{B}", ["world:0:0", "world:1:0"]), sent)

    def test_denied_growth_keeps_the_old_protection(self):
        self.store.add(detection("d1", chunks=("world:0:0",)))
        self.store.decide("d1", "x", "confirm")
        self.store.add(detection("d2", chunks=[f"world:{i}:0" for i in range(1, 6)]))
        self.assertEqual("pending", self.store.get("d1")["status"])
        det = self.store.decide("d1", "y", "deny")
        self.assertEqual(("confirmed", ["world:0:0"]), (det["status"], det["offered"]))
        self.assertEqual({f"world:{i}:0" for i in range(1, 6)}, set(det["deniedChunks"]))
        self.assertEqual("x", det["decidedBy"])

    def test_new_builder_on_a_protected_base_waits_for_staff(self):
        self.store.add(detection("d1", chunks=("world:0:0",)))
        self.store.decide("d1", "x", "confirm")
        self.store.add(dict(detection("d2", chunks=("world:1:0",), owner=f"player:{B}"), placers=[B]))
        d1 = self.store.get("d1")
        self.assertEqual("pending", d1["status"])
        self.assertEqual([f"player:{B}"], d1["regrow"]["newOwners"])

    def test_waiting_duplicates_already_stored_merge_on_start(self):
        self.store._save(dict(detection("d1", chunks=("world:0:0",)), status="pending", created=1))
        self.store._save(dict(detection("d2", chunks=("world:0:1",), owner=f"player:{A}"), status="pending", created=2))
        self.store._save(dict(detection("d3", chunks=("world:0:2",), owner=f"player:{B}"), placers=[B],
                              status="pending", created=3))
        self.assertEqual(2, self.store.merge_waiting())
        self.assertEqual(["d1"], sorted(d["id"] for d in self.store.detections("pending")))
        self.assertEqual(["world:0:0", "world:0:1", "world:0:2"], self.store.get("d1")["chunks"])
        self.assertEqual(0, self.store.merge_waiting())

    def test_refused_chunks_never_offered(self):
        self.store.add(detection())
        det = self.store.decide("d1", "x", "confirm")
        self.assertNotIn("world:3:0", det["offered"])

    def test_confirm_skips_chunks_claimed_meanwhile(self):
        self.store.add(detection())
        self.store.set_state({"owners": [{"id": f"player:{B}", "status": "CLAIMED", "chunks": ["world:0:0"]}], "teams": {}})
        det = self.store.decide("d1", "x", "confirm")
        self.assertEqual(["world:1:0", "world:2:0"], det["offered"])
        self.assertEqual("taken", det["refused"]["world:0:0"])

    def test_confirm_with_added_chunks(self):
        self.store.add(detection())
        det = self.store.decide("d1", "site:Staff1", "confirm", [], ["world:2:1", "world:3:2"])  # 3:2 touches 2:1
        self.assertEqual(["world:0:0", "world:1:0", "world:2:0", "world:2:1", "world:3:2"], det["offered"])
        self.assertEqual(["world:2:1", "world:3:2"], det["added"])
        self.assertEqual(set(det["offered"]), self.store.base_chunks())

    def test_added_chunk_must_touch_the_base(self):
        self.store.add(detection())
        with self.assertRaisesRegex(claims.ClaimsError, "does not touch"):
            self.store.decide("d1", "x", "confirm", [], ["world:5:5"])
        self.assertEqual("pending", self.store.get("d1")["status"])

    def test_added_chunk_checks(self):
        self.store.add(detection())
        self.store.add(detection(det_id="other", chunks=("world:0:2",), owner=f"player:{B}"))
        self.store.set_state({"owners": [{"id": f"player:{B}", "status": "CLAIMED", "chunks": ["world:-1:0"]}], "teams": {},
                              "wg": [{"world": "world", "id": "spawn", "minX": 64, "minZ": 0, "maxX": 80, "maxZ": 10}]})
        base = ["world:0:0", "world:1:0", "world:2:0"]
        for chunk, why in (("world:-1:0", "claimed"), ("world_nether:0:1", "another world"), ("world:3:1", "protected area"),
                           ("nope", "bad chunk")):
            with self.assertRaisesRegex(claims.ClaimsError, why):
                self.store.check_added(self.store.get("d1"), [chunk], base)
        self.assertEqual(["world:0:1", "world:1:1"], self.store.check_added(self.store.get("d1"), ["world:1:1", "world:0:1"], base))
        with self.assertRaisesRegex(claims.ClaimsError, "someone else"):
            self.store.check_added(self.store.get("d1"), ["world:0:1", "world:0:2"], ["world:0:0"])

    def test_add_chunks_to_confirmed_base(self):
        self.store.add(detection())
        with self.assertRaisesRegex(claims.ClaimsError, "only a confirmed"):
            self.store.add_chunks("d1", "x", ["world:0:1"])
        self.store.decide("d1", "site:Staff1", "confirm", ["world:2:0"])
        self.pushed.clear()
        det = self.store.add_chunks("d1", "site:Staff2", ["world:0:1"])
        self.assertEqual(["world:0:0", "world:1:0", "world:0:1"], det["offered"])
        self.assertEqual(1, det["rev"])
        self.assertEqual([("site:Staff2", ["world:0:1"])], [(h["by"], h["added"]) for h in det["history"]])
        base = [c for _, c in self.pushed if c["type"] == "claims.base"]
        self.assertEqual([["world:0:0", "world:1:0", "world:0:1"]], [c["chunks"] for c in base])
        self.store._bases = None
        self.assertEqual({"world:0:0", "world:1:0", "world:0:1"}, self.store.base_chunks())  # unticked 2:0 is not a base
        with self.assertRaisesRegex(claims.ClaimsError, "no new chunks"):
            self.store.add_chunks("d1", "x", ["world:0:1"])

    def test_reopen_denied_then_confirm(self):
        self.store.add(detection())
        self.store.decide("d1", "site:Staff1", "deny")
        with self.assertRaisesRegex(claims.ClaimsError, "already denied"):
            self.store.decide("d1", "x", "confirm")
        det = self.store.reopen("d1", "site:Staff2")
        self.assertEqual("pending", det["status"])
        self.assertNotIn("decidedBy", det)
        self.assertEqual([("site:Staff2", "denied", "site:Staff1")],
                         [(h["by"], h["reopened"], h["decidedBy"]) for h in det["history"]])
        self.assertFalse([c for _, c in self.pushed if c["type"] == "claims.base"])  # a denied one was never protected
        det = self.store.decide("d1", "site:Staff2", "confirm", ["world:0:0"], ["world:1:1"])
        self.assertEqual(["world:1:0", "world:2:0", "world:1:1"], det["offered"])

    def test_reopen_confirmed_unprotects_and_keeps_added(self):
        self.store.add(detection())
        self.store.decide("d1", "x", "confirm", [], ["world:2:1"])
        self.pushed.clear()
        det = self.store.reopen("d1", "site:Staff1")
        self.assertNotIn("offered", det)
        self.assertEqual([{"type": "claims.base", "id": "d1", "owner": OWNER, "chunks": [], "time": 1000}],
                         [c for _, c in self.pushed if c["type"] == "claims.base"])
        self.store._bases = None
        self.assertIn("world:2:1", self.store.base_chunks())  # waiting: still a base for the raid checks
        det = self.store.decide("d1", "x", "confirm")
        self.assertEqual(["world:0:0", "world:1:0", "world:2:0", "world:2:1"], det["offered"])

    def test_reopen_refused(self):
        self.store.add(detection())
        with self.assertRaisesRegex(claims.ClaimsError, "only a denied or confirmed"):
            self.store.reopen("d1", "x")
        self.store.decide("d1", "x", "deny")
        self.store.add(detection(det_id="d2", chunks=("world:2:0", "world:3:0")))
        with self.assertRaisesRegex(claims.ClaimsError, "d2 covers"):
            self.store.reopen("d1", "x")

    def test_edit_confirmed_base(self):
        self.store.add(detection())
        self.store.decide("d1", "x", "confirm")
        self.pushed.clear()
        det = self.store.edit_chunks("d1", "site:Staff1", ["world:3:1"], ["world:0:0"])
        self.assertEqual(["world:1:0", "world:2:0", "world:3:1"], det["offered"])
        self.assertEqual([["world:1:0", "world:2:0", "world:3:1"]], [c["chunks"] for _, c in self.pushed if c["type"] == "claims.base"])
        with self.assertRaisesRegex(claims.ClaimsError, "reopen the base instead"):
            self.store.edit_chunks("d1", "x", [], ["world:1:0", "world:2:0", "world:3:1"])
        with self.assertRaisesRegex(claims.ClaimsError, "only chunks of the base"):
            self.store.edit_chunks("d1", "x", [], ["world:9:9"])
        with self.assertRaisesRegex(claims.ClaimsError, "does not touch"):
            self.store.edit_chunks("d1", "x", ["world:0:5"], [])  # a removed chunk no longer counts as the base

    def test_deny_counts_again_without_liquids(self):
        p = cp.Placements(self.dir)
        p.apply([(i + 1, 1, A, "world", i % 4, 64, i // 4, "minecraft:stone", 1, 0) for i in range(7)])
        self.store.placements = p
        self.store.add(detection(det_id="w", chunks=("world:0:0",), owner=f"player:{A}"))
        self.store.update("w", counts={"world:0:0": 900})
        det = self.store.decide("w", "x", "deny")
        self.assertEqual({"world:0:0": 7}, det["counts"])

    def test_tp_needs_the_plugin_feature(self):
        self.store.add(detection())
        with self.assertRaisesRegex(claims.ClaimsError, "next restart"):
            self.store.request_tp("d1", "Staff1")
        self.store.set_state({"owners": [], "teams": {}, "features": ["tp", 7]})
        self.assertEqual(["tp"], self.store.state()["features"])
        rid = self.store.request_tp("d1", "Staff1")
        [cmd] = [c for _, c in self.pushed if c["type"] == "claims.tp"]
        self.assertEqual({"id": rid, "player": "Staff1", "world": "world", "x": 8, "y": 64, "z": 8, "ownerName": "Wolves"},
                         {k: cmd[k] for k in ("id", "player", "world", "x", "y", "z", "ownerName")})
        self.assertEqual("sent", self.store.tp_status(rid)["status"])
        self.store.tp_result({"id": rid, "ok": True, "detail": "8 65 8"})
        self.assertEqual(("done", "8 65 8"), (self.store.tp_status(rid)["status"], self.store.tp_status(rid)["detail"]))
        self.assertEqual({"ok": False}, self.store.tp_result({"id": "nope"}))

    def test_marker_spots(self):
        p = cp.Placements(self.dir)
        p.apply([(1, 1, A, "world", 3, 64, 4, "minecraft:red_bed", 1, 0), (2, 1, A, "world", 5, 64, 4, "minecraft:stone", 1, 0),
                 (3, 1, B, "world", 6, 64, 4, "minecraft:chest", 1, 0), (4, 1, A, "world", 20, 70, 4, "minecraft:blast_furnace", 1, 0)])
        self.store.placements = p
        self.store.set_state({"owners": [], "teams": {TEAM: [A]}})
        det = detection()
        self.assertEqual([[3, 64, 4, "BED"], [20, 70, 4, "BLAST_FURNACE"]], sorted(self.store.marker_spots(det)))

    def test_tp_command(self):
        det = detection()
        self.assertEqual("/execute in minecraft:overworld run tp @s 8 64 8", detector.tp_command(det))
        det.update(world="world_nether", tp=[1, 70, -3])
        self.assertEqual("/execute in minecraft:the_nether run tp @s 1 70 -3", detector.tp_command(det))

    def test_deny_queues_nothing(self):
        self.store.add(detection())
        det = self.store.decide("d1", "x", "deny")
        self.assertEqual("denied", det["status"])
        self.assertEqual([], self.pushed)

    def test_decided_once(self):
        self.store.add(detection())
        self.store.decide("d1", "x", "deny")
        with self.assertRaises(claims.ClaimsError):
            self.store.decide("d1", "y", "confirm")

    def test_everything_unticked_refused(self):
        self.store.add(detection(chunks=("world:0:0",)))
        with self.assertRaises(claims.ClaimsError):
            self.store.decide("d1", "x", "confirm", ["world:0:0"])
        self.assertEqual("pending", self.store.get("d1")["status"])

    def test_state_roundtrip(self):
        state = {"owners": [{"id": OWNER, "name": "Wolves", "status": "CLAIMED", "chunks": ["world_nether:-3:7"]}],
                 "teams": {TEAM: [A]}, "teamNames": {TEAM: "Wolves"},
                 "wg": [{"world": "world", "id": "spawn", "minX": 0, "minZ": 0, "maxX": 10, "maxZ": 10}],
                 "pricing": {"free": 2, "start": 500, "factor": 1.5}}
        self.store.set_state(state)
        got = self.store.state()
        for k in state:
            self.assertEqual(state[k], got[k])
        self.assertEqual({"world_nether:-3:7": OWNER}, self.store.claimed_chunks())
        with self.assertRaises(claims.ClaimsError):
            self.store.set_state({"owners": [{"id": "team:../x"}], "teams": {}})

    def test_offer_result(self):
        self.store.add(detection())
        self.store.decide("d1", "x", "confirm")
        self.store.offer_result({"id": "d1", "result": "declined", "detail": "No"})
        self.assertEqual("declined", self.store.get("d1")["status"])
        with self.assertRaises(claims.ClaimsError):
            self.store.offer_result({"id": "d1", "result": "stolen"})

    def test_placed_returns_3x3_markers(self):
        p = cp.Placements(self.dir)
        p.apply([(1, 1_700_000_000, A, "world", 5, 64, 5, "minecraft:stone", 1, 0),
                 (2, 1_700_000_000, A, "world", 20, 64, 5, "minecraft:chest", 1, 0),
                 (3, 1_700_000_000, A, "world", 40, 64, 5, "minecraft:chest", 1, 0)])
        self.store.add(detection(chunks=("world:0:0",)))
        got = self.store.placed(p, "world", 0, 0)
        self.assertEqual([[cp.pack(5, 64, 5), A, 1_700_000_000_000]], got["blocks"])
        self.assertEqual([[cp.pack(20, 64, 5), A]], got["markers"])
        self.assertTrue(got["base"])
        self.assertFalse(self.store.placed(p, "world", 9, 9)["base"])

    def test_denied_base_is_not_protected(self):
        self.store.add(detection(det_id="a", chunks=("world:0:0",)))
        self.store.add(detection(det_id="b", chunks=("world:5:0",)))
        self.store.decide("b", "site:Staff1", "deny")
        self.store._bases = None
        self.assertEqual({"world:0:0"}, self.store.base_chunks())

    def test_recount_old_detections_once(self):
        p = cp.Placements(self.dir)
        p.apply([(i + 1, 1_700_000_000, A, "world", i % 4, 64 + i // 16, i // 4 % 4, "minecraft:water", 1, 0)
                 for i in range(300)])
        p.apply([(1000 + i, 1_700_000_000, A, "world", i, 70, 9, "minecraft:stone", 1, 0) for i in range(5)])
        self.store.add(detection(det_id="w", chunks=("world:0:0",), owner=f"player:{A}"))
        self.store.update("w", counts={"world:0:0": 300})
        self.store.decide("w", "site:Staff1", "deny")
        self.assertEqual(1, self.store.recount_old(p))
        det = self.store.get("w")
        self.assertEqual({"world:0:0": 5}, det["counts"])
        self.assertEqual({"world:0:0": 300}, det["countsOld"])
        self.assertEqual(0, self.store.recount_old(p))

    def test_loop_finds_requested_base(self):
        p = cp.Placements(self.dir)
        p.apply([(i + 1, 1_700_000_000, A, "world", i % 4, 64, 3 + i // 4, "minecraft:stone", 1, 0) for i in range(11)]
                + [(12, 1_700_000_000, A, "world", 9, 64, 9, "minecraft:chest", 1, 0)])
        loop = claims.ClaimsLoop(self.store, p, lambda: None, ("world",),
                                 decide=lambda s, q, pr: {"kind": {"base": 0.7, "farm": 0.3}})
        [det] = loop.run_once()
        self.assertEqual("Looks like a base (70%)", det["ai"])
        self.assertEqual(f"player:{A}", det["owner"])
        self.assertEqual([], loop.run_once())  # pending: not proposed again
        loop.request({"world": "world", "x": 5, "z": 5, "name": "Steve", "player": A, "owner": f"player:{A}"})
        self.assertEqual([], loop.run_once())


class DiscordTest(unittest.TestCase):
    def test_embed_lists_refused_chunks(self):
        import claims_discord
        det = detection()
        det.update(status="pending", price=500)
        data = claims_discord.claim_embed(det, "https://staff.example")
        self.assertEqual("Base found: team Wolves", data["title"])
        fields = {n: v for n, v, _ in data["fields"]}
        self.assertEqual("3", fields["Chunks"])  # protection costs nothing: no price
        self.assertEqual("`56, 8` blocks of another team", fields["Not protected"])
        self.assertIn("Looks like a base", fields["Model"])
        ids = [b.get("custom_id") or b["url"] for b in data["buttons"]]
        self.assertEqual(["https://staff.example/map#claim=d1", "claims:confirm:d1", "claims:deny:d1"], ids)
        self.assertFalse(any(b.get("disabled") for b in data["buttons"]))
        det.update(status="denied", decidedBy="site:Staff1")
        data = claims_discord.claim_embed(det)
        self.assertIn("Denied by Staff1", data["description"])
        self.assertTrue(all(b.get("disabled") for b in data["buttons"]))

    def test_picture_without_tiles(self):
        import claims_discord
        d = Path(tempfile.mkdtemp())
        try:
            p = cp.Placements(d)
            p.apply([(i + 1, 1, A, "world_nether", i, 70 + i % 3, 3, "minecraft:stone_bricks", 1, 0) for i in range(30)])
            det = detection(chunks=("world_nether:0:0", "world_nether:1:0"))
            det["world"] = "world_nether"
            det["refused"] = {"world_nether:2:0": "foreign-blocks"}
            png = claims_discord.picture(det, p)
            self.assertTrue(png.startswith(b"\x89PNG"))
        finally:
            shutil.rmtree(d, ignore_errors=True)


class Map3dTest(unittest.TestCase):
    def test_near_box_nether_dir(self):
        import gzip

        import livemap
        from test_terrain import chunk_nbt, write_region

        def nether(x, y, z):
            if y >= 120:
                return "bedrock"
            if y < 64:
                return "netherrack"
            return "chest" if (x, y, z) == (4, 64, 4) else None

        root = Path(tempfile.mkdtemp())
        try:
            region = root / "worlds" / "survival" / "dimensions" / "minecraft" / "the_nether" / "region"
            region.mkdir(parents=True)
            write_region(region / "r.0.0.mca", {(0, 0): chunk_nbt(nether)})
            hub = livemap.Hub(root, livemap.Colors(root / "none.json"))
            wb = livemap.WorldBuilder(root, hub, {"survival": root / "worlds" / "survival"})
            raw = wb.payload("survival", 8, 8, 96, "world_nether", 60, 70)
            out = json.loads(gzip.decompress(raw))
            self.assertEqual("world_nether", out["dim"])
            self.assertEqual([], out["levels"])
            y0, ny = out["near"]["origin"][1], out["near"]["size"][1]
            self.assertLessEqual(y0, 60)
            self.assertLess(y0 + ny, 120)  # cut off below the roof
            self.assertIn("chest", out["near"]["palette"])
            self.assertNotIn("bedrock", out["near"]["palette"])
            self.assertIsNone(wb.payload("survival", 8, 8, 96, "world_bogus"))
        finally:
            shutil.rmtree(root, ignore_errors=True)

    def test_map_page_has_bases_tab(self):
        site = Path(__file__).parent / "site" / "static" / "js"
        m = (site / "map.js").read_text(encoding="utf-8")
        self.assertIn('import { createBases } from "./claims.js"', m)
        self.assertIn("bases.section", m)
        c = (site / "claims.js").read_text(encoding="utf-8")
        for needle in ("/api/claims", "\"confirm\"", "unticked", "#claim="):
            self.assertIn(needle, c)
        self.assertIn("openBase(d)", (site / "map3d.js").read_text(encoding="utf-8"))


class PluginApiTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.store = app.Store(Path(self.dir.name))
        self.decider = d = app.Decider(engine.FakeEngine(), self.store)
        d.placements = cp.Placements(self.store.root)
        d.claims = claims.ClaimsStore(self.store.root, self.store.push_command)
        d.claims_loop = claims.ClaimsLoop(d.claims, d.placements, lambda: None, ("world",))
        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), app.make_handler(d, TOKEN))
        threading.Thread(target=self.httpd.serve_forever, daemon=True).start()
        self.base = f"http://127.0.0.1:{self.httpd.server_address[1]}"

    def tearDown(self):
        self.httpd.shutdown()
        self.dir.cleanup()

    def call(self, path, body=None, token=TOKEN):
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(self.base + path, data=data, method="POST" if data else "GET")
        if token:
            req.add_header("Authorization", f"Bearer {token}")
        req.add_header("Content-Type", "application/json")
        with urllib.request.urlopen(req) as r:
            return json.loads(r.read())

    def test_routes(self):
        self.assertEqual({"ok": True}, self.call("/claims/state", {"owners": [], "teams": {TEAM: [A]}}))
        self.assertEqual({TEAM: [A]}, self.decider.claims.state()["teams"])
        self.assertEqual({"ok": True}, self.call("/claims/request", {"world": "world", "x": 1, "z": 2}))
        self.assertEqual({"ok": True}, self.call("/claims/log", {"staff": "Admin", "what": "give world:0:0"}))
        got = self.call("/claims/placed?world=world&cx=0&cz=0")
        self.assertEqual({"blocks": [], "markers": [], "base": False}, got)
        self.decider.claims.add(detection())
        self.decider.claims.decide("d1", "x", "confirm")
        cmds = self.call("/commands?server=survival-claims")
        self.assertEqual(["claims.base", "claims.refresh"], [c["type"] for c in cmds])
        self.assertEqual({"ok": True}, self.call("/claims/offer-result", {"id": "d1", "result": "claimed"}))
        self.assertEqual("claimed", self.decider.claims.get("d1")["status"])

    def test_bad_input(self):
        for path, body in (("/claims/placed?world=../x&cx=0&cz=0", None), ("/claims/placed?world=world&cx=a&cz=0", None),
                           ("/claims/offer-result", {"id": "d1", "result": "x"})):
            with self.assertRaises(urllib.error.HTTPError) as e:
                self.call(path, body)
            self.assertEqual(400, e.exception.code)
        with self.assertRaises(urllib.error.HTTPError) as e:
            self.call("/claims/placed?world=world&cx=0&cz=0", token="wrong")
        self.assertEqual(401, e.exception.code)


class SiteApiTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())
        cls.store = app.Store(cls.dir)
        db = Database(cls.dir / "site.db")
        cls.accounts = acc.Accounts(db, "http://localhost")
        cls.claims = claims.ClaimsStore(cls.dir, cls.store.push_command)
        cls.site = web.Site(cls.store, arch.Archive(db), cls.accounts, None, insecure=True,
                            avatars=Avatars(cls.dir / "avatars", fetch=lambda u: None), claims=cls.claims)
        cls.server = web.Server(("127.0.0.1", 0), web.make_handler(cls.site))
        cls.port = cls.server.server_address[1]
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        for name, role in (("Viewer1", "viewer"), ("Staff1", "staff")):
            link = cls.accounts.add(name, role, "console")["link"]
            cls.accounts.finish_setup(link.rsplit("/", 1)[1], "long enough password")

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        shutil.rmtree(cls.dir)

    def req(self, method, path, body=None, headers=None, cookie=None):
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        hd = dict(headers or {})
        if cookie:
            hd["Cookie"] = cookie
        if isinstance(body, dict):
            body = json.dumps(body)
            hd.setdefault("Content-Type", "application/json")
        c.request(method, path, body=body, headers=hd)
        r = c.getresponse()
        data = r.read()
        c.close()
        return r, data

    def login(self, user, ip):
        r, _ = self.req("POST", "/login", urlencode({"user": user, "password": "long enough password", "next": "/map"}),
                        {"Content-Type": "application/x-www-form-urlencoded", "X-Real-IP": ip})
        cookie = r.getheader("Set-Cookie").split(";")[0]
        r, data = self.req("GET", "/api/me", cookie=cookie)
        return cookie, json.loads(data)["csrf"]

    def test_site_requires_staff(self):
        self.claims.add(detection("s1"))
        r, _ = self.req("GET", "/api/claims")
        self.assertEqual(401, r.status)
        cookie, csrf = self.login("Viewer1", "10.0.1.1")
        r, _ = self.req("GET", "/api/claims", cookie=cookie)
        self.assertEqual(403, r.status)
        r, _ = self.req("POST", "/api/claims/s1/confirm", {}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(403, r.status)
        cookie, csrf = self.login("Staff1", "10.0.1.2")
        r, _ = self.req("POST", "/api/claims/s1/confirm", {"unticked": ["world:2:0"]}, cookie=cookie)
        self.assertEqual(403, r.status)  # no CSRF
        r, data = self.req("GET", "/api/claims?status=pending", cookie=cookie)
        self.assertEqual(["s1"], [d["id"] for d in json.loads(data)["detections"]])
        r, data = self.req("POST", "/api/claims/s1/confirm", {"unticked": ["world:2:0"]}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(200, r.status, data)
        det = json.loads(data)
        self.assertEqual(["world:0:0", "world:1:0"], det["offered"])
        self.assertEqual("site:Staff1", det["decidedBy"])
        r, data = self.req("POST", "/api/claims/s1/deny", {}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(409, r.status)
        self.assertIn("tpCommand", det)
        r, data = self.req("POST", "/api/claims/s1/add", {"added": ["world:9:9"]}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(400, r.status)
        r, data = self.req("POST", "/api/claims/s1/add", {"added": ["world:1:1"]}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(200, r.status, data)
        self.assertEqual(["world:0:0", "world:1:0", "world:1:1"], json.loads(data)["offered"])
        r, data = self.req("POST", "/api/claims/s1/edit", {"removed": ["world:0:0"]}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(["world:1:0", "world:1:1"], json.loads(data)["offered"])
        r, data = self.req("POST", "/api/claims/s1/reopen", {}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(200, r.status, data)
        self.assertEqual("pending", json.loads(data)["status"])
        r, data = self.req("POST", "/api/claims/s1/reopen", {}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(400, r.status)
        r, data = self.req("GET", "/api/claims", cookie=cookie)
        self.assertTrue(all(d["tpCommand"].startswith("/execute in minecraft:") for d in json.loads(data)["detections"]))
        self.assertFalse(json.loads(data)["online"])
        r, data = self.req("POST", "/api/claims/s1/tp", {}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(409, r.status)
        self.assertIn("niet online", json.loads(data)["error"])
        self.site.live = SimpleNamespace(lock=threading.RLock(), players={"survival": {"u": {"n": "staff1"}}})
        try:
            r, data = self.req("POST", "/api/claims/s1/tp", {}, {"X-CSRF": csrf}, cookie)
            self.assertEqual(409, r.status)  # the plugin has not said it can teleport
            self.claims.set_state({"owners": [], "teams": {}, "features": ["tp"]})
            r, data = self.req("POST", "/api/claims/s1/tp", {}, {"X-CSRF": csrf}, cookie)
            self.assertEqual(200, r.status, data)
            rid = json.loads(data)["request"]
            self.claims.tp_result({"id": rid, "ok": False, "detail": "no safe spot within 16 blocks"})
            r, data = self.req("GET", f"/api/claims/tp/{rid}", cookie=cookie)
            self.assertEqual("failed", json.loads(data)["status"])
        finally:
            self.site.live = None


if __name__ == "__main__":
    unittest.main()
