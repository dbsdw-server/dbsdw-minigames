"""Tests for the live map: WebSocket framing, the hub, the tiles, and a real WebSocket against the site."""
import base64
import http.client
import io
import json
import os
import shutil
import socket
import struct
import tempfile
import threading
import time
import unittest
from pathlib import Path
from urllib.parse import urlencode

import numpy as np

import accounts as acc
import archive as arch
import livemap
import web
import ws
from avatars import Avatars
from db import Database
from test_site import FakeReview
from app import Store


def masked(op: int, payload: bytes) -> bytes:
    """A client frame (clients always mask)."""
    key = b"\x01\x02\x03\x04"
    head = struct.pack("!BB", 0x80 | op, 0x80 | len(payload)) + key
    return head + bytes(b ^ key[i % 4] for i, b in enumerate(payload))


def write_region(root: Path, server: str, rx: int, rz: int, names, fill_name: int, height: int, mtime=1.0):
    folder = root / "terrain-cache" / server / livemap.DIM
    folder.mkdir(parents=True, exist_ok=True)
    h = np.full((512, 512), height, np.int16)
    b = np.full((512, 512), fill_name, np.uint16)
    d = np.zeros((512, 512), np.uint8)
    np.savez_compressed(folder / f"r.{rx}.{rz}.npz", h=h, b=b, d=d, names=np.array(names), mtime=np.float64(mtime),
                        v=np.int32(1))


class WsFraming(unittest.TestCase):
    def test_accept_key_from_the_rfc(self):
        self.assertEqual(ws.accept_key("dGhlIHNhbXBsZSBub25jZQ=="), "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=")

    def test_server_frames(self):
        self.assertEqual(ws.text("hi"), b"\x81\x02hi")
        big = ws.frame(ws.OP_TEXT, b"x" * 300)
        self.assertEqual(big[:4], b"\x81\x7e\x01\x2c")
        self.assertEqual(len(big), 304)

    def test_client_frames_are_unmasked_and_limits_enforced(self):
        got = ws.read_frame(io.BytesIO(masked(ws.OP_TEXT, b'{"a":1}')))
        self.assertEqual(got, (ws.OP_TEXT, b'{"a":1}'))
        self.assertIsNone(ws.read_frame(io.BytesIO(ws.text("unmasked is refused"))))
        self.assertIsNone(ws.read_frame(io.BytesIO(b"")))
        self.assertIsNone(ws.read_frame(io.BytesIO(struct.pack("!BBH", 0x81, 0xFE, 60000) + b"\0" * 4)))


class HubAndTiles(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.colors = livemap.Colors(self.dir / "mc" / "atlas.json")
        self.hub = livemap.Hub(self.dir, self.colors)
        self.tiles = livemap.Tiles(self.dir, self.hub, self.colors)

    def tearDown(self):
        shutil.rmtree(self.dir)

    def player(self, name="Steve", x=10.5):
        return {"u": "00000000-0000-0000-0000-000000000001", "n": name, "w": "world", "x": x, "y": 64, "z": -3, "r": 90, "h": 20, "m": "survival"}

    def test_push_reaches_browsers_and_new_browsers_get_the_state(self):
        client, hello = self.hub.subscribe("survival")
        self.assertFalse(hello["online"])
        self.hub.push({"server": "survival", "players": [self.player()],
                       "blocks": [{"x": 5, "z": 6, "y": 70, "b": "minecraft:oak_planks", "a": "place", "p": "Steve", "w": "world", "py": 70}]})
        kinds = [json.loads(client.q.get_nowait())["t"] for _ in range(3)]
        self.assertEqual(sorted(kinds), ["b", "p", "s"])
        late, hello = self.hub.subscribe("survival")
        self.assertTrue(hello["online"])
        self.assertEqual(hello["players"][0]["n"], "Steve")
        self.assertEqual(hello["events"][0]["b"], "oak_planks")
        self.assertEqual(hello["totals"]["placed"], 1)
        other, hello = self.hub.subscribe("minigames")
        self.assertEqual(hello["players"], [])

    def test_bad_input_is_dropped(self):
        with self.assertRaises(ValueError):
            self.hub.push({"server": "nope"})
        r = self.hub.push({"server": "survival", "players": [{"n": "bad name!"}, "x", self.player()],
                           "blocks": [{"x": 1, "z": 1, "y": 1, "b": "Bad Block!"}, 5]})
        self.assertEqual((r["players"], r["blocks"]), (1, 0))

    def test_going_quiet_empties_the_map(self):
        self.hub.push({"server": "survival", "players": [self.player()]})
        client, _ = self.hub.subscribe("survival")
        self.hub.seen["survival"] = time.time() - 60
        self.hub.tick()
        msgs = [json.loads(client.q.get_nowait()) for _ in range(2)]
        self.assertEqual([m["t"] for m in msgs], ["s", "p"])
        self.assertEqual(msgs[1]["players"], [])

    def test_slow_browser_is_dropped_not_waited_for(self):
        client, _ = self.hub.subscribe("survival")
        for i in range(500):
            client.send({"i": i})
        self.assertTrue(client.closed)

    def test_tile_has_colours_relief_and_the_override(self):
        write_region(self.dir, "survival", 0, 0, ["air", "stone", "water"], 1, 70)
        got = self.tiles.tile("survival", 0, 0)
        self.assertIsNotNone(got)
        from PIL import Image
        img = Image.open(io.BytesIO(got[0]))
        self.assertEqual(img.size, (512, 512))
        flat = img.getpixel((100, 100))
        self.assertEqual(flat[3], 255)
        # a change placed after the world was read is drawn at once, and the tile's version moves on
        before = got[1]
        self.hub.push({"server": "survival", "blocks": [{"x": 100, "z": 100, "y": 90, "b": "water", "a": "place", "w": "world"}]})
        again = self.tiles.tile("survival", 0, 0)
        self.assertNotEqual(again[1], before)
        px = Image.open(io.BytesIO(again[0])).getpixel((100, 100))
        self.assertNotEqual(px, flat)
        self.assertGreater(px[2], px[0])  # water is blue
        # a smaller tile for far zoom
        small = self.tiles.tile("survival", 0, 0, 8)
        self.assertEqual(Image.open(io.BytesIO(small[0])).size, (64, 64))

    def test_recent_block_changes_are_kept_for_the_3d_near_box(self):
        self.hub.push({"server": "survival", "blocks": [
            {"x": 3, "z": 4, "y": 70, "py": 70, "b": "oak_planks", "pb": "oak_planks", "a": "place", "w": "world"},
            {"x": 3, "z": 5, "y": 69, "py": 70, "b": "stone", "pb": "dirt", "a": "break", "w": "world"},
            {"x": 3, "z": 6, "y": 69, "py": 70, "b": "stone", "pb": "dirt", "a": "place", "w": "world_nether"}]})
        got = [(x, y, z, b) for x, y, z, b, _ in self.hub.changes["survival"]]
        self.assertEqual(got, [(3, 70, 4, "oak_planks"), (3, 70, 5, "air")])

    def test_changes_are_laid_over_the_near_box(self):
        import terrain
        palette = ["air", "?", "stone"]
        box = np.full((4, 4, 4), 2, np.uint16)  # [y][z][x], all stone, origin (10, 60, 20)
        n = terrain.apply_changes(palette, box, (10, 60, 20), [(11, 61, 22, "oak_planks"), (12, 60, 20, "air"), (99, 61, 22, "gold_block")])
        self.assertEqual(n, 2)
        self.assertEqual(palette[box[1, 2, 1]], "oak_planks")
        self.assertEqual(box[0, 0, 2], 0)
        self.assertEqual(int(box[3, 3, 3]), 2)

    def test_tile_renders_wait_for_a_free_slot(self):
        # a map that opens zoomed out asks for every region at once; rendering them all at once ran the decider
        # out of memory (25 MB each) and the kernel killed it
        self.tiles.region_path("survival", 0, 0).parent.mkdir(parents=True, exist_ok=True)
        np.savez(self.tiles.region_path("survival", 0, 0), h=np.full((512, 512), 64, np.int16),
                 b=np.zeros((512, 512), np.uint16), d=np.zeros((512, 512), np.uint8),
                 names=np.array(["stone"]), mtime=np.array(time.time()))
        busy, peak, lock = [0], [0], threading.Lock()
        real = self.tiles._render

        def slow(*a):
            with lock:
                busy[0] += 1
                peak[0] = max(peak[0], busy[0])
            time.sleep(0.02)
            try:
                return real(*a)
            finally:
                with lock:
                    busy[0] -= 1
        self.tiles._render = slow
        threads = [threading.Thread(target=self.tiles.tile, args=("survival", 0, 0, z)) for z in (1, 2, 4, 8) * 6]
        for t in threads:
            t.start()
        for t in threads:
            t.join()
        self.assertLessEqual(peak[0], livemap.RENDER_SLOTS)

    def test_png_cache_is_bounded_by_bytes_not_count(self):
        # small zoomed-out tiles all stay (a map opened zoomed out shows every region), big ones push out the oldest
        self.tiles._remember(("s", 0, 0, 8, "v"), b"x" * 1000)
        for i in range(300):
            self.tiles._remember(("s", i, 1, 8, "v"), b"x" * 1000)
        self.assertEqual(len(self.tiles._png), 301)
        big = livemap.PNG_BUDGET // 3
        for i in range(4):
            self.tiles._remember(("s", i, 2, 1, "v"), b"x" * big)
        self.assertLessEqual(self.tiles._png_bytes, livemap.PNG_BUDGET)
        self.assertNotIn(("s", 0, 0, 8, "v"), self.tiles._png)
        self.assertIn(("s", 3, 2, 1, "v"), self.tiles._png)

    def test_world_payload_levels_and_kept_heights(self):
        import gzip

        import anvil
        import terrain
        from test_terrain import chunk_nbt, hill, write_region
        region = self.dir / "worlds" / "s" / "dimensions" / "minecraft" / "overworld" / "region"
        region.mkdir(parents=True)
        write_region(region / "r.0.0.mca", {(x, z): chunk_nbt(hill) for x in range(2) for z in range(2)})
        terrain.Surface(anvil.World(region), self.dir / "terrain-cache" / "survival" / "minecraft_overworld").region(0, 0)
        wb = livemap.WorldBuilder(self.dir, self.hub, {"survival": self.dir / "worlds" / "s"})
        load = lambda **kw: json.loads(gzip.decompress(wb.payload("survival", 16, 16, 96, **kw)))
        full = load()
        y0 = full["near"]["origin"][1]
        y1 = y0 + full["near"]["size"][1] - 1
        self.assertEqual((y0 % 16, (y1 + 1) % 16), (0, 0))
        self.assertEqual(len(full["levels"]), len(livemap.LIVE_LEVELS))
        level = load(y0=40, y1=62)  # a level: the box from 40 to 62, no far surface
        self.assertEqual((level["near"]["origin"][1], level["near"]["size"][1]), (40, 23))
        self.assertEqual(level["levels"], [])
        deep = load(y0=-300, y1=10)
        self.assertEqual((deep["near"]["origin"][1], deep["near"]["size"][1]), (-64, 75))
        kept = load(keep=(y0 - 16, y1 + 16))
        self.assertEqual(kept["near"]["origin"][1], y0 - 16)
        self.assertEqual(load(y0=40, y1=62, keep=(0, 100))["near"]["origin"][1], 40)  # a level ignores keep

    def test_override_is_dropped_when_the_saved_world_shows_it(self):
        write_region(self.dir, "survival", 0, 0, ["air", "stone"], 1, 70)
        self.hub.push({"server": "survival", "blocks": [{"x": 4, "z": 4, "y": 70, "b": "stone", "a": "place", "w": "world"}]})
        self.assertEqual(self.hub.count["survival"], 1)
        self.tiles.tile("survival", 0, 0)
        self.assertEqual(self.hub.count["survival"], 0)

    def test_override_is_dropped_when_the_world_was_saved_long_after(self):
        write_region(self.dir, "survival", 0, 0, ["air", "stone"], 1, 70, mtime=time.time() + livemap.STALE_S + 60)
        self.hub.push({"server": "survival", "blocks": [{"x": 4, "z": 4, "y": 99, "b": "stone", "a": "place", "w": "world"}]})
        self.tiles.tile("survival", 0, 0)
        self.assertEqual(self.hub.count["survival"], 0)

    def test_other_worlds_are_not_on_the_map(self):
        self.hub.push({"server": "survival", "blocks": [{"x": 4, "z": 4, "y": 99, "b": "stone", "a": "place", "w": "world_nether"}]})
        self.assertEqual(self.hub.count["survival"], 0)

    def test_overrides_survive_a_restart(self):
        self.hub.push({"server": "survival", "blocks": [{"x": -600, "z": 4, "y": 80, "b": "stone", "a": "place", "w": "world"}]})
        self.hub.save()
        again = livemap.Hub(self.dir, self.colors)
        self.assertEqual(again.over["survival"][(-2, 0)][(-600, 4)][:2], [80, "stone"])

    def test_regions_and_missing_tiles(self):
        write_region(self.dir, "survival", -1, 2, ["air", "stone"], 1, 70)
        self.assertEqual([(r["x"], r["z"]) for r in self.tiles.regions("survival")], [(-1, 2)])
        self.assertIsNone(self.tiles.tile("survival", 5, 5))


class LiveSite(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())
        cls.store = Store(cls.dir)
        db = Database(cls.dir / "site.db")
        cls.accounts = acc.Accounts(db, "http://localhost")
        colors = livemap.Colors(cls.dir / "mc" / "atlas.json")
        cls.hub = livemap.Hub(cls.dir, colors)
        cls.tiles = livemap.Tiles(cls.dir, cls.hub, colors)
        write_region(cls.dir, "survival", 0, 0, ["air", "stone"], 1, 70)
        cls.site = web.Site(cls.store, arch.Archive(db), cls.accounts, FakeReview(cls.store), insecure=True, trust_proxy=True,
                            avatars=Avatars(cls.dir / "avatars", fetch=lambda u: b""), live=cls.hub, tiles=cls.tiles)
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

    def cookie(self, user):
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        c.request("POST", "/login", urlencode({"user": user, "password": "long enough password", "next": "/map"}),
                  {"Content-Type": "application/x-www-form-urlencoded", "X-Real-IP": "10.1.1.%d" % (len(user) + 1)})
        r = c.getresponse()
        r.read()
        return r.getheader("Set-Cookie").split(";")[0]

    def open_ws(self, cookie, path="/api/live?server=survival", origin=True):
        s = socket.create_connection(("127.0.0.1", self.port), timeout=5)
        key = base64.b64encode(os.urandom(16)).decode()
        head = (f"GET {path} HTTP/1.1\r\nHost: 127.0.0.1:{self.port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                f"Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\nCookie: {cookie}\r\n")
        if origin:
            head += f"Origin: http://127.0.0.1:{self.port}\r\n"
        s.sendall((head + "\r\n").encode())
        f = s.makefile("rwb")
        status = f.readline().decode()
        headers = {}
        while True:
            line = f.readline().decode().strip()
            if not line:
                break
            k, _, v = line.partition(":")
            headers[k.lower()] = v.strip()
        return s, f, status, headers, key

    @staticmethod
    def read_text(f):
        head = f.read(2)
        n = head[1] & 0x7F
        if n == 126:
            n = struct.unpack("!H", f.read(2))[0]
        elif n == 127:
            n = struct.unpack("!Q", f.read(8))[0]
        return head[0] & 0x0F, f.read(n)

    def test_websocket_streams_players_and_blocks_live(self):
        s, f, status, headers, key = self.open_ws(self.cookie("Staff1"))
        self.assertIn("101", status)
        self.assertEqual(headers["sec-websocket-accept"], ws.accept_key(key))
        op, payload = self.read_text(f)
        hello = json.loads(payload)
        self.assertEqual((op, hello["t"], hello["server"]), (ws.OP_TEXT, "hello", "survival"))
        self.hub.push({"server": "survival", "players": [{"u": "u1", "n": "Alex", "w": "world", "x": 1, "y": 2, "z": 3}],
                       "blocks": [{"x": 9, "z": 9, "y": 65, "b": "stone", "a": "break", "p": "Alex", "w": "world"}]})
        seen = {}
        for _ in range(3):
            op, payload = self.read_text(f)
            m = json.loads(payload)
            seen[m["t"]] = m
        self.assertEqual(seen["p"]["players"][0]["n"], "Alex")
        self.assertEqual(seen["b"]["blocks"][0]["a"], "break")
        # ping gets a pong, a close frame ends the stream on the server
        s.sendall(masked(ws.OP_PING, b"x"))
        op, payload = self.read_text(f)
        self.assertEqual((op, payload), (ws.OP_PONG, b"x"))
        s.sendall(masked(ws.OP_CLOSE, b""))
        time.sleep(0.5)
        self.assertEqual(len([c for c in self.hub.clients if not c.closed]), 0)
        s.close()

    def test_websocket_needs_staff_and_the_same_origin(self):
        s, f, status, *_ = self.open_ws("x=1")
        self.assertIn("401", status)
        s.close()
        s, f, status, *_ = self.open_ws(self.cookie("Viewer1"))
        self.assertIn("403", status)
        s.close()
        cookie = self.cookie("Staff1")
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        c.request("GET", "/api/live", headers={"Cookie": cookie, "Upgrade": "websocket", "Sec-WebSocket-Key": "abc",
                                                "Sec-WebSocket-Version": "13", "Origin": "https://evil.example"})
        self.assertEqual(c.getresponse().status, 403)

    def test_tile_and_region_endpoints(self):
        cookie = self.cookie("Staff1")
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        c.request("GET", "/api/map/survival/regions", headers={"Cookie": cookie})
        r = c.getresponse()
        data = json.loads(r.read())
        self.assertEqual([(x["x"], x["z"]) for x in data["regions"]], [(0, 0)])
        c.request("GET", "/api/map/survival/tile/0/0.png?z=4", headers={"Cookie": cookie})
        r = c.getresponse()
        body = r.read()
        self.assertEqual((r.status, r.getheader("Content-Type"), body[:4]), (200, "image/png", b"\x89PNG"))
        etag = r.getheader("ETag")
        c.request("GET", "/api/map/survival/tile/0/0.png?z=4", headers={"Cookie": cookie, "If-None-Match": etag})
        r = c.getresponse()
        r.read()
        self.assertEqual(r.status, 304)
        # a hostile z never reaches a header
        c.request("GET", "/api/map/survival/tile/0/0.png?z=1%0d%0aX-Evil:%201", headers={"Cookie": cookie})
        r = c.getresponse()
        r.read()
        self.assertEqual(r.status, 200)
        self.assertIsNone(r.getheader("X-Evil"))
        self.assertTrue(r.getheader("ETag").endswith('-1"'))
        c.request("GET", "/api/map/survival/world?x=0&z=0", headers={"Cookie": cookie})
        r = c.getresponse()
        r.read()
        self.assertEqual(r.status, 404)  # no world mounted in the test
        c.request("GET", "/api/map/survival/tile/7/7.png", headers={"Cookie": cookie})
        r = c.getresponse()
        r.read()
        self.assertEqual(r.status, 404)
        c.request("GET", "/api/map/survival/regions", headers={"Cookie": self.cookie("Viewer1")})
        r = c.getresponse()
        r.read()
        self.assertEqual(r.status, 403)
        c.request("GET", "/map", headers={"Cookie": cookie})
        r = c.getresponse()
        r.read()
        self.assertEqual(r.status, 200)


if __name__ == "__main__":
    unittest.main()
