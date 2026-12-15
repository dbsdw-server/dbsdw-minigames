import base64
import gzip
import io
import json
import os
import struct
import tempfile
import unittest
import zipfile
import zlib
from pathlib import Path

import numpy as np
from PIL import Image

import anvil
import mcassets
import terrain


# ------------------------------------------------------------------ a tiny NBT writer for test worlds
def _str(s):
    b = s.encode()
    return struct.pack(">H", len(b)) + b


def _payload(v):
    """(tag, bytes) for a Python value: int -> int, str -> string, dict -> compound, list -> list,
    ("long", arr) -> long array."""
    if isinstance(v, tuple) and v[0] == "long":
        arr = np.asarray(v[1], dtype=np.uint64)
        return 12, struct.pack(">i", len(arr)) + arr.astype(">u8").tobytes()
    if isinstance(v, bool) or isinstance(v, int):
        return 3, struct.pack(">i", int(v))
    if isinstance(v, str):
        return 8, _str(v)
    if isinstance(v, dict):
        out = b""
        for k, x in v.items():
            t, p = _payload(x)
            out += bytes([t]) + _str(k) + p
        return 10, out + b"\x00"
    if isinstance(v, list):
        if not v:
            return 9, bytes([0]) + struct.pack(">i", 0)
        parts = [_payload(x) for x in v]
        return 9, bytes([parts[0][0]]) + struct.pack(">i", len(v)) + b"".join(p for _, p in parts)
    raise TypeError(v)


def nbt(root: dict) -> bytes:
    return bytes([10]) + _str("") + _payload(root)[1]


def pack(values, bits):
    per = 64 // bits
    longs = []
    for i in range(0, len(values), per):
        n = 0
        for j, v in enumerate(values[i:i + per]):
            n |= int(v) << (j * bits)
        longs.append(n)
    return ("long", longs)


def chunk_nbt(column, palette_form="compound", heightmap=True):
    """A 26.x style chunk. column(x, y, z) -> block name or None (air) for y in -64..319."""
    sections = []
    tops = [0] * 256
    for sy in range(-4, 20):
        names, idx = ["minecraft:air"], []
        for y in range(16):
            for z in range(16):
                for x in range(16):
                    n = column(x, sy * 16 + y, z)
                    n = "minecraft:" + n if n else "minecraft:air"
                    if n not in names:
                        names.append(n)
                    idx.append(names.index(n))
                    if n != "minecraft:air":
                        tops[z * 16 + x] = max(tops[z * 16 + x], sy * 16 + y + 64 + 1)
        if palette_form == "string":
            pal = names
        elif palette_form == "mixed":  # 26.x: plain names wrapped as {"": name} next to compounds
            pal = [{"": n} if "[" not in n else {"id": n.split("[")[0], "properties": dict(
                kv.split("=") for kv in n[n.index("[") + 1:-1].split(","))} for n in names]
        else:
            pal = [{"Name": n} for n in names]
        bs = {"palette": pal}
        if len(names) > 1:
            bs["data"] = pack(idx, max(4, (len(names) - 1).bit_length()))
        sections.append({"Y": sy, "block_states": bs})
    root = {"Status": "minecraft:full", "yPos": -4, "sections": sections}
    if heightmap:
        root["Heightmaps"] = {"MOTION_BLOCKING": pack(tops, 9)}
    return root


def write_region(path: Path, chunks: dict):
    """chunks: {(lx, lz): nbt dict}."""
    header = bytearray(8192)
    body = bytearray()
    sector = 2
    for (lx, lz), root in chunks.items():
        data = zlib.compress(nbt(root))
        blob = struct.pack(">IB", len(data) + 1, 2) + data
        blob += b"\x00" * (-len(blob) % 4096)
        n = len(blob) // 4096
        struct.pack_into(">I", header, 4 * (lx + 32 * lz), (sector << 8) | n)
        body += blob
        sector += n
    path.write_bytes(bytes(header) + bytes(body))


def hill(x, y, z):
    """Ground at 64, a stone pillar at (3, 5) up to 70, water from 60 to 64 at x >= 12."""
    if x >= 12:
        return "stone" if y < 60 else "water" if y <= 64 else None
    if (x, z) == (3, 5) and y <= 70:
        return "stone"
    if y < 64:
        return "dirt"
    return "grass_block" if y == 64 else None


class AnvilTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())

    def test_reads_states_and_heights_in_every_palette_form(self):
        for form in ("compound", "string", "mixed"):
            write_region(self.dir / "r.0.0.mca", {(0, 0): chunk_nbt(hill, form)})
            c = anvil.World(self.dir).chunk(0, 0)
            self.assertEqual(c.state_at(0, 64, 0), "grass_block", form)
            self.assertEqual(c.state_at(0, 65, 0), "air", form)
            self.assertEqual(c.state_at(3, 70, 5), "stone", form)
            self.assertEqual(int(c.heights[5][3]) - 1 + c.min_section * 16, 70, form)

    def test_properties_come_out_like_the_plugin_writes_them(self):
        def logs(x, y, z):
            return "oak_log[axis=x]" if y == 0 else None
        write_region(self.dir / "r.0.0.mca", {(0, 0): chunk_nbt(logs, "mixed")})
        self.assertEqual(anvil.World(self.dir).chunk(0, 0).state_at(1, 0, 1), "oak_log[axis=x]")

    def test_missing_and_broken_chunks_are_none(self):
        write_region(self.dir / "r.0.0.mca", {(0, 0): chunk_nbt(hill)})
        w = anvil.World(self.dir)
        self.assertIsNone(w.chunk(1, 0))
        self.assertIsNone(w.chunk(40, 40))  # no region file at all
        data = bytearray((self.dir / "r.0.0.mca").read_bytes())
        data[8192 + 10:8192 + 40] = b"\xff" * 30
        (self.dir / "r.0.0.mca").write_bytes(bytes(data))
        self.assertIsNone(anvil.World(self.dir).chunk(0, 0))

    def test_a_saved_region_is_read_again_and_its_cached_chunks_dropped(self):
        write_region(self.dir / "r.0.0.mca", {(0, 0): chunk_nbt(hill)})
        w = anvil.World(self.dir, chunk_cache=4)
        first = w.chunk(0, 0)
        self.assertIs(w.chunk(0, 0), first)  # decoded once
        self.assertEqual(first.sections[4][1].dtype, np.uint16)
        write_region(self.dir / "r.0.0.mca", {(0, 0): chunk_nbt(lambda x, y, z: "sand" if y == 64 else hill(x, y, z))})
        os.utime(self.dir / "r.0.0.mca", ns=(1, first_mtime(self.dir) + 10**9))
        self.assertEqual(w.chunk(0, 0).state_at(0, 64, 0), "sand")
        for cx in range(1, 6):
            w.chunk(cx, 0)
        self.assertLessEqual(len(w._chunks), 4)


def first_mtime(d: Path) -> int:
    return (d / "r.0.0.mca").stat().st_mtime_ns


class TerrainTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.region = self.root / "world" / "dimensions" / "minecraft" / "overworld" / "region"
        self.region.mkdir(parents=True)
        write_region(self.region / "r.0.0.mca", {(0, 0): chunk_nbt(hill), (1, 0): chunk_nbt(hill, heightmap=False)})
        self.world = anvil.World(self.region)
        self.surface = terrain.Surface(self.world, self.root / "cache")

    def test_surface_top_block_and_water_depth(self):
        h, b, d, names = self.surface.region(0, 0)
        self.assertEqual(h[0, 0], 64)
        self.assertEqual(names[b[0, 0]], "grass_block")
        self.assertEqual(h[5, 3], 70)
        self.assertEqual(names[b[0, 12]], "water")
        self.assertEqual(d[0, 12], 5)  # water from 60 to 64
        self.assertEqual(h[0, 16], 64)  # the chunk without a heightmap is computed from its blocks
        self.assertEqual(h[0, 40], terrain.MISSING)

    def test_surface_cache_is_used_until_the_region_changes(self):
        self.surface.region(0, 0)
        cached = self.root / "cache" / "r.0.0.npz"
        self.assertTrue(cached.is_file())
        stamp = cached.stat().st_mtime_ns
        self.surface.region(0, 0)
        self.assertEqual(cached.stat().st_mtime_ns, stamp)

    def test_downsample_keeps_the_highest_column(self):
        h = np.array([[1, 2], [3, 9]], np.int16)
        b = np.array([[1, 2], [3, 4]], np.uint16)
        d = np.zeros((2, 2), np.uint8)
        hh, bb, _ = terrain.downsample(h, b, d, 2)
        self.assertEqual((hh[0, 0], bb[0, 0]), (9, 4))

    def test_near_box_with_the_live_snapshot_on_top(self):
        palette, box = terrain.near_box(self.world, 0, 60, 0, 20, 12, 20)
        self.assertEqual(palette[box[64 - 60, 0, 0]], "grass_block")
        self.assertEqual(palette[box[0, 19, 0]], "?")  # z 19 is in chunk (0, 1), which was never generated
        live = {"origin": [0, 65, 0], "size": [2, 1, 1], "palette": ["air", "?", "cobblestone"], "rle": [2, 1, 1, 1]}
        terrain.overlay(palette, box, (0, 60, 0), live)
        self.assertEqual(palette[box[5, 0, 0]], "cobblestone")
        self.assertEqual(palette[box[5, 0, 1]], "air")  # unknown in the live snapshot keeps the disk block
        flat = terrain.rle(box)
        again = terrain.decode_snapshot({"size": [20, 12, 20], "rle": flat})
        self.assertTrue((again == box).all())

    def test_build_writes_aligned_levels(self):
        case = {"checkpoint": {"server": "survival"}, "recording": [[0, 5.5, 65, 5.5], [50, 6.5, 65, 7.5]]}
        out = terrain.build(case, self.world, self.surface)
        self.assertEqual(out["center"], [8, 8])
        cells = [L["cell"] for L in out["levels"]]
        self.assertEqual(cells, [1, 2, 4, 8])
        for L in out["levels"]:
            n = L["n"]
            h = np.frombuffer(base64.b64decode(L["h"]), "<i2")
            self.assertEqual(h.size, n * n)
            self.assertEqual((L["x0"] - 8) % L["cell"], 0)
        near = out["near"]
        self.assertEqual(near["size"][0], terrain.NEAR_XZ)
        self.assertLessEqual(near["origin"][1], 60)

    def test_box_heights_exact_snapped_and_kept(self):
        def box(**kw):
            out = terrain.build_around(self.world, self.surface, 8, 8, near_xz=32, levels_spec=(), **kw)
            return out["near"]["origin"][1], out["near"]["origin"][1] + out["near"]["size"][1] - 1
        auto = box()
        lo, hi = box(snap=16)
        self.assertEqual((lo % 16, (hi + 1) % 16), (0, 0))
        self.assertTrue(lo <= auto[0] and hi >= auto[1])
        self.assertEqual(box(box_y=(-20, 30)), (-20, 30))  # a level: exactly that, nothing above
        self.assertEqual(box(box_y=(-64, 400))[1], -64 + terrain.NEAR_Y_MAX - 1)
        self.assertEqual(box(snap=16, keep_y=(lo - 16, hi + 16)), (lo - 16, hi + 16))  # the range on show fits: kept
        self.assertEqual(box(snap=16, keep_y=(lo + 16, hi)), (lo, hi))  # the ground does not fit in it
        self.assertEqual(box(snap=16, keep_y=(lo - 64, hi + 64)), (lo, hi))  # far taller than needed

    def test_worker_writes_gzipped_terrain_and_skips_unknown_worlds(self):
        data = self.root / "data"
        (data / "cases").mkdir(parents=True)
        (data / "cases" / "a.json").write_text(json.dumps(
            {"checkpoint": {"server": "survival"}, "recording": [[0, 5, 65, 5]]}))
        (data / "cases" / "b.json").write_text(json.dumps(
            {"checkpoint": {"server": "elsewhere"}, "recording": [[0, 5, 65, 5]]}))
        t = terrain.Terrain(terrain.FileStore(data), {"survival": self.root / "world"}, data / "cache")
        self.assertTrue(t.make("a"))
        self.assertFalse(t.make("b"))
        got = json.loads(gzip.decompress((data / "cases" / "a.terrain.json.gz").read_bytes()))
        self.assertEqual(got["world"], "world")
        self.assertEqual(sorted(t.pending()), ["b"])

    def test_region_dir_finds_vanilla_and_custom_dimensions(self):
        (self.root / "world" / "dimensions" / "dbsdw" / "museum" / "region").mkdir(parents=True)
        self.assertEqual(terrain.region_dir(self.root / "world", "world")[1], self.region)
        self.assertEqual(terrain.region_dir(self.root / "world", "museum")[0], "dbsdw_museum")
        self.assertIsNone(terrain.region_dir(self.root / "world", "world_nether"))
        self.assertEqual(terrain.parse_worlds("survival=/a, minigames=/b"),
                         {"survival": Path("/a"), "minigames": Path("/b")})


class AtlasTest(unittest.TestCase):
    def test_rotation_matches_minecraft(self):
        # observer facing=up uses x=270: its front (north) ends up on top; furnace facing=east uses y=90
        self.assertEqual(mcassets.rotate("north", 270, 0), "up")
        self.assertEqual(mcassets.rotate("north", 0, 90), "east")
        self.assertEqual(mcassets.rotate("up", 90, 90), "east")  # horizontal log along x: ends east/west

    def test_bake_resolves_models_rotations_tints_and_leaves(self):
        tmp = Path(tempfile.mkdtemp())
        jar = tmp / "client.jar"

        def png(rgba, holes=False):
            im = Image.new("RGBA", (16, 32), rgba)  # 16x32: an animated strip, only the first frame is used
            if holes:
                im.putpixel((0, 0), (0, 0, 0, 0))
            buf = io.BytesIO()
            im.save(buf, "PNG")
            return buf.getvalue()

        files = {
            "blockstates/oak_log.json": {"variants": {"axis=x": {"model": "block/oak_log_h", "x": 90, "y": 90},
                                                      "axis=y": {"model": "block/oak_log"}}},
            "models/block/cube_column.json": {"elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": {
                d: {"texture": "#end" if d in ("up", "down") else "#side"} for d in mcassets.DIRS}}]},
            "models/block/cube_column_h.json": {"elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": {
                d: {"texture": "#end" if d in ("up", "down") else "#side"} for d in mcassets.DIRS}}]},
            "models/block/oak_log.json": {"parent": "block/cube_column", "textures": {"end": "block/top", "side": "block/bark"}},
            "models/block/oak_log_h.json": {"parent": "block/cube_column_h", "textures": {"end": {"sprite": "block/top"}, "side": "block/bark"}},
            "blockstates/oak_leaves.json": {"variants": {"": {"model": "block/oak_leaves"}}},
            "models/block/oak_leaves.json": {"elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": {
                d: {"texture": "#all", "tintindex": 0} for d in mcassets.DIRS}}], "textures": {"all": "block/leaves"}},
        }
        with zipfile.ZipFile(jar, "w") as z:
            for name, obj in files.items():
                z.writestr("assets/minecraft/" + name, json.dumps(obj))
            z.writestr("assets/minecraft/textures/block/top.png", png((200, 150, 100, 255)))
            z.writestr("assets/minecraft/textures/block/bark.png", png((80, 60, 40, 255)))
            z.writestr("assets/minecraft/textures/block/leaves.png", png((255, 255, 255, 255), holes=True))
        meta = mcassets.bake(jar, tmp / "out")
        logs = {tuple(sorted(v.get("when", {}).items())): v["f"] for v in meta["blocks"]["oak_log"]}
        up_y = logs[(("axis", "y"),)]
        up_x = logs[(("axis", "x"),)]
        top, bark = up_y[2], up_y[0]
        self.assertEqual(meta["colours"][top], [200, 150, 100])
        self.assertEqual(up_x[0], top)  # lying along x: the cut ends face east and west
        self.assertEqual(up_x[2], bark)
        leaf = meta["blocks"]["oak_leaves"][0]["f"][2]
        self.assertEqual(meta["alpha"][leaf], 0)  # holes filled like fast graphics
        self.assertAlmostEqual(meta["colours"][leaf][1], mcassets.FOLIAGE[1], delta=3)  # tinted with the foliage colour
        self.assertTrue((tmp / "out" / "atlas.png").is_file())
        self.assertEqual(meta["colours"][0], [255, 255, 255])


if __name__ == "__main__":
    unittest.main()
