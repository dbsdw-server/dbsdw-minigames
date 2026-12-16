"""The world around a case for the 3D replay, read from the saved world on node1 (never from the game server).

Two parts, written to cases/<id>.terrain.json.gz and served gzipped as /api/cases/<id>/terrain:

near    every block in a box of NEAR_XZ x up to NEAR_Y_MAX x NEAR_XZ around the recording, in the block snapshot
        format of the plugin (origin, size, palette, rle). The plugin's own live snapshot is laid over it, so blocks
        that changed after the last world save (a scaffold, a pillar) are as they were at the case.
levels  the surface (top MOTION_BLOCKING block per column) out to FAR_RADIUS blocks, as square grids that get
        coarser with distance: cell 1 to 128 blocks, then 2 to 256, 4 to 512 and 8 blocks per cell out to 1024. Each grid holds
        per cell: top y (int16, MISSING where no chunk was ever generated), block name index, water depth.

Per region file the surface is cached (terrain-cache/<server>/<dimension>/r.x.z.npz) and rebuilt only when the
region file changed, so most cases cost a few region reads.
"""
from __future__ import annotations

import base64
import gzip
import json
import os
import statistics
import sys
import threading
import time
from pathlib import Path

import numpy as np

import anvil

VERSION = 1
MISSING = -32768
NEAR_XZ = 128
NEAR_Y_MAX = 192
KEEP_SLACK = 48  # blocks a kept height range may be taller than the one the ground asks for
FAR_RADIUS = 1024
# (cell size, radius): the square each level covers around the centre. Every level is drawn only outside the
# square of the level before it, so radii are multiples of the next cell size.
LEVELS = ((1, 128), (2, 256), (4, 512), (8, FAR_RADIUS))
WATERY = {"water", "bubble_column", "kelp", "kelp_plant", "seagrass", "tall_seagrass"}
NOT_SURFACE = ("air", "light", "barrier", "structure_void")


def names_only(state: str) -> str:
    i = state.find("[")
    return state if i < 0 else state[:i]


# ------------------------------------------------------------------ worlds
def parse_worlds(spec: str) -> dict[str, Path]:
    """WATCH_WORLDS: "survival=/worlds/survival,minigames=/worlds/minigames" (server name = world folder)."""
    out = {}
    for part in (spec or "").split(","):
        if "=" in part:
            k, v = part.split("=", 1)
            if k.strip() and v.strip():
                out[k.strip()] = Path(v.strip())
    return out


def region_dir(world_root: Path, world_name: str | None) -> tuple[str, Path] | None:
    """The region folder of a Bukkit world inside a server's world folder (26.x keeps every dimension under
    dimensions/<namespace>/<name>/region): "world" is the overworld, "world_nether" and "world_the_end" the
    vanilla ones, any other name is looked up by its last part."""
    name = (world_name or "world").split(":")[-1]
    known = {"world": "minecraft/overworld", "overworld": "minecraft/overworld",
             "world_nether": "minecraft/the_nether", "the_nether": "minecraft/the_nether",
             "world_the_end": "minecraft/the_end", "the_end": "minecraft/the_end"}
    dims = world_root / "dimensions"
    if name in known:
        p = dims / known[name] / "region"
        if p.is_dir():
            return known[name].replace("/", "_"), p
    if dims.is_dir():
        for ns in sorted(dims.iterdir()):
            p = ns / name / "region"
            if p.is_dir():
                return f"{ns.name}_{name}", p
    legacy = world_root / "region" if name == "world" else world_root.parent / name / "region"
    if legacy.is_dir():
        return name, legacy
    return None


# ------------------------------------------------------------------ surface per region (cached)
class Surface:
    """Top block per column for whole regions, cached on disk per region file."""

    def __init__(self, world: anvil.World, cache_dir: Path):
        self.world = world
        self.cache = Path(cache_dir)
        self.cache.mkdir(parents=True, exist_ok=True)

    def region(self, rx: int, rz: int) -> tuple[np.ndarray, np.ndarray, np.ndarray, list[str]]:
        """(top y [z][x] int16, name index uint16, water depth uint8, names) for the 512x512 columns of a region."""
        mtime = self.world.region_mtime(rx, rz)
        path = self.cache / f"r.{rx}.{rz}.npz"
        if mtime == 0.0:
            return self._empty()
        if path.is_file():
            try:
                with np.load(path, allow_pickle=False) as z:
                    if float(z["mtime"]) == mtime and int(z["v"]) == VERSION:
                        return z["h"], z["b"], z["d"], [str(n) for n in z["names"]]
            except Exception:
                pass
        h, b, d, names = self._build(rx, rz)
        tmp = path.with_name(path.name + ".tmp.npz")
        np.savez_compressed(tmp, h=h, b=b, d=d, names=np.array(names), mtime=np.float64(mtime), v=np.int32(VERSION))
        tmp.replace(path)
        return h, b, d, names

    @staticmethod
    def _empty():
        return (np.full((512, 512), MISSING, np.int16), np.zeros((512, 512), np.uint16), np.zeros((512, 512), np.uint8),
                ["air"])

    def _build(self, rx: int, rz: int):
        h, b, d, _ = self._empty()
        names = ["air"]
        index = {"air": 0}
        region = self.world.region(rx, rz)
        for lz in range(32):
            for lx in range(32):
                if not region.has(lx, lz):
                    continue
                c = self.world.chunk((rx << 5) + lx, (rz << 5) + lz)
                if c is None or not c.sections:
                    continue
                top, ids, depth = chunk_surface(c, names, index)
                h[lz * 16:lz * 16 + 16, lx * 16:lx * 16 + 16] = top
                b[lz * 16:lz * 16 + 16, lx * 16:lx * 16 + 16] = ids
                d[lz * 16:lz * 16 + 16, lx * 16:lx * 16 + 16] = depth
        return h, b, d, names


def chunk_surface(c: anvil.Chunk, names: list[str], index: dict[str, int]):
    """Top y, name index and water depth for the 16x16 columns of one chunk ([z][x])."""
    lo = min(c.sections)
    hi = max(c.sections)
    ny = (hi - lo + 1) * 16
    ids = np.zeros((ny, 16, 16), np.uint16)
    for sy, (states, idx) in c.sections.items():
        lut = np.array([_name_id(names_only(s), names, index) for s in states], np.uint16)
        block = lut[idx].reshape(16, 16, 16) if idx is not None else np.full((16, 16, 16), lut[0], np.uint16)
        ids[(sy - lo) * 16:(sy - lo + 1) * 16] = block
    base = lo * 16
    if c.heights is not None:
        top = c.heights.astype(np.int32) - 1 + c.min_section * 16 - base  # index into ids, -1 = empty column
    else:  # no heightmap: highest block that is not air
        solid = np.array([n not in NOT_SURFACE for n in names], bool)[ids]
        any_ = solid.any(axis=0)
        top = np.where(any_, ny - 1 - np.argmax(solid[::-1], axis=0), -1)
    top = np.clip(top, -1, ny - 1)
    zz, xx = np.mgrid[0:16, 0:16]
    top_ids = np.where(top >= 0, ids[np.maximum(top, 0), zz, xx], 0).astype(np.uint16)
    out_y = np.where(top >= 0, top + base, MISSING).astype(np.int16)
    watery = np.array([n in WATERY for n in names], bool)
    depth = np.zeros((16, 16), np.uint8)
    wet = watery[top_ids] & (top >= 0)
    if wet.any():
        steps = np.arange(64)
        ys = top[..., None] - steps  # [z][x][k]
        valid = ys >= 0
        w = watery[ids[np.maximum(ys, 0), zz[..., None], xx[..., None]]] & valid
        run = np.cumprod(w, axis=2).sum(axis=2)
        depth = np.where(wet, np.minimum(run, 255), 0).astype(np.uint8)
        # the top of a water column is the water surface; its floor block tells what the bottom looks like
    return out_y, top_ids, depth


def _name_id(name: str, names: list[str], index: dict[str, int]) -> int:
    i = index.get(name)
    if i is None:
        i = len(names)
        names.append(name)
        index[name] = i
    return i


# ------------------------------------------------------------------ area + levels
def surface_area(surface: Surface, x0: int, z0: int, size: int):
    """Full-resolution surface of the square [x0, x0+size) x [z0, z0+size), names merged over the regions."""
    h = np.full((size, size), MISSING, np.int16)
    b = np.zeros((size, size), np.uint16)
    d = np.zeros((size, size), np.uint8)
    names = ["air"]
    index = {"air": 0}
    for rz in range(z0 >> 9, (z0 + size - 1 >> 9) + 1):
        for rx in range(x0 >> 9, (x0 + size - 1 >> 9) + 1):
            rh, rb, rd, rnames = surface.region(rx, rz)
            # overlap of this region with the area
            ax0, ax1 = max(x0, rx << 9), min(x0 + size, (rx + 1) << 9)
            az0, az1 = max(z0, rz << 9), min(z0 + size, (rz + 1) << 9)
            if ax0 >= ax1 or az0 >= az1:
                continue
            lut = np.array([_name_id(n, names, index) for n in rnames], np.uint16)
            src = (slice(az0 - (rz << 9), az1 - (rz << 9)), slice(ax0 - (rx << 9), ax1 - (rx << 9)))
            dst = (slice(az0 - z0, az1 - z0), slice(ax0 - x0, ax1 - x0))
            h[dst] = rh[src]
            b[dst] = lut[rb[src]]
            d[dst] = rd[src]
    return h, b, d, names


def downsample(h, b, d, cell: int):
    """Per cell of cell x cell columns: the highest column (mountains and trees keep their outline)."""
    if cell == 1:
        return h, b, d
    n = h.shape[0] // cell
    hh = h.reshape(n, cell, n, cell).transpose(0, 2, 1, 3).reshape(n, n, cell * cell)
    pick = np.argmax(hh, axis=2)
    take = lambda a: np.take_along_axis(a.reshape(n, cell, n, cell).transpose(0, 2, 1, 3).reshape(n, n, cell * cell),
                                        pick[..., None], axis=2)[..., 0]
    return take(h), take(b), take(d)


def b64(a: np.ndarray) -> str:
    return base64.b64encode(np.ascontiguousarray(a).astype(a.dtype.newbyteorder("<")).tobytes()).decode()


# ------------------------------------------------------------------ near box (every block)
def near_box(world: anvil.World, x0: int, y0: int, z0: int, sx: int, sy: int, sz: int):
    """Every block state in the box as (palette, uint16 indices [y][z][x]); palette[0] air, palette[1] unknown."""
    palette = ["air", "?"]
    index = {"air": 0, "?": 1}
    out = np.ones((sy, sz, sx), np.uint16)  # unknown until a chunk fills it
    for cz in range(z0 >> 4, (z0 + sz - 1 >> 4) + 1):
        for cx in range(x0 >> 4, (x0 + sx - 1 >> 4) + 1):
            c = world.chunk(cx, cz)
            if c is None:
                continue
            ax0, ax1 = max(x0, cx << 4), min(x0 + sx, (cx + 1) << 4)
            az0, az1 = max(z0, cz << 4), min(z0 + sz, (cz + 1) << 4)
            for sy_ in range(y0 >> 4, (y0 + sy - 1 >> 4) + 1):
                ay0, ay1 = max(y0, sy_ << 4), min(y0 + sy, (sy_ + 1) << 4)
                sec = c.sections.get(sy_)
                dst = (slice(ay0 - y0, ay1 - y0), slice(az0 - z0, az1 - z0), slice(ax0 - x0, ax1 - x0))
                if sec is None:
                    out[dst] = 0  # a section that was never written is air
                    continue
                states, idx = sec
                lut = np.array([_name_id(s, palette, index) for s in states], np.uint16)
                block = lut[idx].reshape(16, 16, 16) if idx is not None else np.full((16, 16, 16), lut[0], np.uint16)
                out[dst] = block[ay0 - (sy_ << 4):ay1 - (sy_ << 4), az0 - (cz << 4):az1 - (cz << 4),
                                 ax0 - (cx << 4):ax1 - (cx << 4)]
    return palette, out


def decode_snapshot(blocks: dict) -> np.ndarray | None:
    try:
        sx, sy, sz = (int(v) for v in blocks["size"])
        rle = blocks["rle"]
        vals = np.array(rle[0::2], np.int64)
        counts = np.array(rle[1::2], np.int64)
        flat = np.repeat(vals, counts)[:sx * sy * sz]
        if flat.size < sx * sy * sz:
            flat = np.concatenate([flat, np.ones(sx * sy * sz - flat.size, np.int64)])
        return flat.reshape(sy, sz, sx)
    except (KeyError, TypeError, ValueError):
        return None


def overlay(palette: list[str], box: np.ndarray, origin: tuple[int, int, int], live: dict) -> None:
    """Lays the plugin's live snapshot over the box read from disk (its unknown blocks are left alone)."""
    arr = decode_snapshot(live)
    if arr is None:
        return
    index = {s: i for i, s in enumerate(palette)}
    lut = np.array([_name_id(str(s), palette, index) for s in live.get("palette") or []], np.uint16)
    if not lut.size:
        return
    lx, ly, lz = (int(v) for v in live["origin"])
    bx, by, bz = origin
    sy, sz, sx = box.shape
    ly0, lz0, lx0 = max(ly, by), max(lz, bz), max(lx, bx)
    ly1, lz1, lx1 = min(ly + arr.shape[0], by + sy), min(lz + arr.shape[1], bz + sz), min(lx + arr.shape[2], bx + sx)
    if ly0 >= ly1 or lz0 >= lz1 or lx0 >= lx1:
        return
    src = arr[ly0 - ly:ly1 - ly, lz0 - lz:lz1 - lz, lx0 - lx:lx1 - lx]
    src = np.clip(src, 0, lut.size - 1)
    mapped = lut[src]
    known = mapped != 1
    dst = box[ly0 - by:ly1 - by, lz0 - bz:lz1 - bz, lx0 - bx:lx1 - bx]
    dst[known] = mapped[known]


def rle(arr: np.ndarray) -> list[int]:
    flat = arr.reshape(-1)
    if not flat.size:
        return []
    edges = np.flatnonzero(flat[1:] != flat[:-1]) + 1
    starts = np.concatenate([[0], edges])
    counts = np.diff(np.concatenate([starts, [flat.size]]))
    out = np.empty(starts.size * 2, np.int64)
    out[0::2] = flat[starts]
    out[1::2] = counts
    return out.tolist()


# ------------------------------------------------------------------ one case
def case_position(case: dict) -> tuple[float, float, float, float, float] | None:
    """(median x, median z, min y, max y, last y) of the recording, else the centre of the plugin snapshot."""
    rec = [r for r in case.get("recording") or [] if isinstance(r, list) and len(r) >= 4]
    if rec:
        xs = [float(r[1]) for r in rec]
        ys = [float(r[2]) for r in rec]
        zs = [float(r[3]) for r in rec]
        return statistics.median(xs), statistics.median(zs), min(ys), max(ys), ys[-1]
    b = case.get("blocks") or {}
    if b.get("origin") and b.get("size"):
        (x, y, z), (sx, sy, sz) = b["origin"], b["size"]
        return x + sx / 2, z + sz / 2, y + sy / 2, y + sy / 2, y + sy / 2
    return None


def build(case: dict, world: anvil.World, surface: Surface, world_min_y: int = -64, world_max_y: int = 319) -> dict | None:
    pos = case_position(case)
    if pos is None:
        return None
    mx, mz, ymin, ymax, _ = pos
    return build_around(world, surface, mx, mz, ymin, ymax, world_min_y, world_max_y, live=case.get("blocks"))


def apply_changes(palette: list[str], box: np.ndarray, origin: tuple[int, int, int], changes) -> int:
    """Lays recent block changes [(x, y, z, block name or "air")] over the near box (the saved world may not have them
    yet). Returns how many were inside the box."""
    index = {s: i for i, s in enumerate(palette)}
    sy, sz, sx = box.shape
    n = 0
    for x, y, z, block in changes:
        lx, ly, lz = x - origin[0], y - origin[1], z - origin[2]
        if 0 <= lx < sx and 0 <= ly < sy and 0 <= lz < sz:
            box[ly, lz, lx] = _name_id("air" if block in ("air", "cave_air", "void_air") else block, palette, index)
            n += 1
    return n


def build_around(world: anvil.World, surface: Surface, mx: float, mz: float, ymin: float | None = None,
                 ymax: float | None = None, world_min_y: int = -64, world_max_y: int = 319, live: dict | None = None,
                 changes=None, near_xz: int = NEAR_XZ, levels_spec=LEVELS, box_y: tuple[int, int] | None = None,
                 snap: int = 0, keep_y: tuple[int, int] | None = None, hollow=None) -> dict | None:
    """The terrain payload of the 3D replay around a point: every block in a near_xz x <=192 x near_xz box (with
    `live`, a plugin snapshot, and `changes`, recent block changes, laid over it) and the surface out to
    FAR_RADIUS in levels of 1, 2, 4 and 8 blocks per cell. ymin/ymax: the height range of what is happening there
    (None = the ground around it). box_y: exactly this height range of the box instead (the 3D map's levels).
    snap: widen the height range to multiples of this, so boxes built close to each other share their range.
    keep_y: the height range of the box shown so far: kept when the new range fits in it and is not much smaller,
    so the 3D map can keep the columns that did not change. hollow(palette, box, origin): changes the near box
    in place before it is sent (the see-through view of a base, claims_view.hollow)."""
    # the far grids are centred on a multiple of 8 so every level's cells line up
    cx, cz = int(round(mx / 8)) * 8, int(round(mz / 8)) * 8
    t0 = time.time()
    h, b, d, names = surface_area(surface, cx - FAR_RADIUS, cz - FAR_RADIUS, FAR_RADIUS * 2)
    levels = []
    for cell, radius in levels_spec:
        off = FAR_RADIUS - radius
        hs, bs, ds = (a[off:off + radius * 2, off:off + radius * 2] for a in (h, b, d))
        hl, bl, dl = downsample(hs, bs, ds, cell)
        levels.append({"cell": cell, "x0": cx - radius, "z0": cz - radius, "n": radius * 2 // cell,
                       "h": b64(hl.astype(np.int16)), "b": b64(bl.astype(np.uint16)), "d": b64(dl.astype(np.uint8))})

    # near box: around the point, from a little under the lowest of path and ground to the highest of both
    nx0, nz0 = int(np.floor(mx)) - near_xz // 2, int(np.floor(mz)) - near_xz // 2
    sub = h[nz0 - (cz - FAR_RADIUS):nz0 - (cz - FAR_RADIUS) + near_xz, nx0 - (cx - FAR_RADIUS):nx0 - (cx - FAR_RADIUS) + near_xz]
    known = sub[sub != MISSING]
    ground_lo = int(np.percentile(known, 5)) if known.size else int(ymin if ymin is not None else 64)
    ground_hi = int(known.max()) if known.size else int(ymax if ymax is not None else 64)
    lo = ground_lo - 10 if ymin is None else ymin
    hi = ground_hi if ymax is None else ymax
    y0 = max(world_min_y, min(int(np.floor(lo)), ground_lo) - 12)
    y1 = min(world_max_y, max(int(np.ceil(hi)) + 8, ground_hi + 1))
    if y1 - y0 + 1 > NEAR_Y_MAX:  # very tall area: keep the part around the player
        y0 = max(world_min_y, min(y0, int(np.floor(lo)) - 24))
        y1 = y0 + NEAR_Y_MAX - 1
    if snap > 1:
        y0 = max(world_min_y, y0 // snap * snap)
        y1 = min(world_max_y, -(-(y1 + 1) // snap) * snap - 1)
    if keep_y is not None and box_y is None:
        k0, k1 = int(keep_y[0]), int(keep_y[1])
        if world_min_y <= k0 <= y0 and y1 <= k1 <= world_max_y and (k1 - k0) - (y1 - y0) <= KEEP_SLACK \
                and k1 - k0 + 1 <= NEAR_Y_MAX:
            y0, y1 = k0, k1
    if box_y is not None:
        y0 = max(world_min_y, min(world_max_y, int(box_y[0])))
        y1 = max(y0, min(world_max_y, int(box_y[1]), y0 + NEAR_Y_MAX - 1))
    palette, box = near_box(world, nx0, y0, nz0, near_xz, y1 - y0 + 1, near_xz)
    if isinstance(live, dict) and live.get("rle"):
        overlay(palette, box, (nx0, y0, nz0), live)
    if changes:
        apply_changes(palette, box, (nx0, y0, nz0), changes)
    if hollow is not None:
        hollow(palette, box, (nx0, y0, nz0))
    near = {"origin": [nx0, y0, nz0], "size": [near_xz, y1 - y0 + 1, near_xz], "palette": palette, "rle": rle(box)}
    return {"v": VERSION, "center": [cx, cz], "near": near, "levels": levels, "names": names,
            "radius": FAR_RADIUS, "built": int(time.time() * 1000), "seconds": round(time.time() - t0, 1)}


# ------------------------------------------------------------------ worker
class Terrain:
    """Builds the terrain of every case that has none, in the background, lowest priority."""

    def __init__(self, store, worlds: dict[str, Path], cache_root: Path, mem_fn=None, idle_fn=None):
        self.store = store
        self.worlds = worlds
        self.cache_root = Path(cache_root)
        self.mem_fn = mem_fn
        self.idle_fn = idle_fn
        self._surfaces: dict[tuple[str, str], tuple[anvil.World, Surface]] = {}
        self._lock = threading.Lock()
        self._skip: set[str] = set()

    def path(self, case_id: str) -> Path:
        return self.store.root / "cases" / f"{case_id}.terrain.json.gz"

    def has(self, case_id: str) -> bool:
        return self.path(case_id).is_file()

    def _world(self, server: str, world_name: str | None):
        root = self.worlds.get(server)
        if root is None:
            return None
        found = region_dir(root, world_name)
        if found is None:
            return None
        key, rdir = found
        got = self._surfaces.get((server, key))
        if got is None:
            w = anvil.World(rdir)
            got = (w, Surface(w, self.cache_root / server / key))
            self._surfaces[(server, key)] = got
        return got

    def make(self, case_id: str) -> bool:
        """Builds one case's terrain; False when its world is not available here."""
        case = self.store.load_case(case_id)
        cp = case.get("checkpoint") or {}
        server = str(cp.get("server") or "")
        world_name = (case.get("blocks") or {}).get("world") or cp.get("world") or "world"
        got = self._world(server, world_name)
        if got is None:
            return False
        with self._lock:
            out = build(case, *got)
        if out is None:
            return False
        out["world"] = world_name
        p = self.path(case_id)
        tmp = p.with_name(p.name + ".tmp")
        tmp.write_bytes(gzip.compress(json.dumps(out, separators=(",", ":")).encode(), compresslevel=6))
        tmp.replace(p)
        print(f"terrain: {case_id} built in {out['seconds']} s ({p.stat().st_size // 1024} KB)", file=sys.stderr)
        return True

    def pending(self) -> list[str]:
        out = []
        for case_id in self.store.case_ids():
            if not self.has(case_id) and case_id not in self._skip:
                out.append(case_id)
        return out[::-1]  # newest first

    def loop(self, sleep=time.sleep):
        while True:
            try:
                for case_id in self.pending():
                    if self.mem_fn and self.mem_fn() < 400:
                        break
                    if self.idle_fn and self.idle_fn() < 20:
                        break
                    try:
                        if not self.make(case_id):
                            self._skip.add(case_id)
                    except Exception as e:
                        print(f"terrain: {case_id} failed: {e!r}", file=sys.stderr)
                        self._skip.add(case_id)
            except Exception as e:
                print(f"terrain: loop error {e!r}", file=sys.stderr)
            sleep(20)


class MapBuilder:
    """Keeps the surface cache of every region of the overworld up to date for the live map (livemap.py reads the
    same r.<x>.<z>.npz files), nearest to the spawn first. Lowest priority: waits while the host is busy, sleeps
    between regions, and shares the terrain lock so it never reads a world at the same time as a case build."""

    def __init__(self, terrain: Terrain, data: Path, pause=2.0, again=300.0):
        self.t = terrain
        self.progress_file = Path(data) / "map-progress.json"
        self.pause, self.again = pause, again
        self.progress: dict[str, dict] = {}

    @staticmethod
    def region_files(rdir: Path) -> list[tuple[int, int]]:
        out = []
        for p in rdir.glob("r.*.*.mca"):
            parts = p.name.split(".")
            try:
                if p.stat().st_size > 0:
                    out.append((int(parts[1]), int(parts[2])))
            except (ValueError, IndexError, OSError):
                continue
        out.sort(key=lambda r: r[0] * r[0] + r[1] * r[1])
        return out

    def _busy(self) -> bool:
        return bool((self.t.mem_fn and self.t.mem_fn() < 300) or (self.t.idle_fn and self.t.idle_fn() < 20))

    def _write(self) -> None:
        tmp = self.progress_file.with_name("map-progress.json.tmp")
        tmp.write_text(json.dumps(self.progress), encoding="utf-8")
        tmp.replace(self.progress_file)

    def pass_once(self, sleep=time.sleep) -> int:
        """One pass over every world; returns how many regions were (re)built."""
        built_now = 0
        for server in list(self.t.worlds):
            got = self.t._world(server, "world")
            if got is None:
                continue
            world, surface = got
            files = self.region_files(world.dir)
            done = 0
            self.progress[server] = {"total": len(files), "built": 0, "updated": int(time.time())}
            for rx, rz in files:
                path = surface.cache / f"r.{rx}.{rz}.npz"
                fresh = False
                if path.is_file():
                    try:
                        with np.load(path, allow_pickle=False) as z:
                            fresh = float(z["mtime"]) == world.region_mtime(rx, rz) and int(z["v"]) == VERSION
                    except Exception:
                        fresh = False
                if not fresh:
                    while self._busy():
                        sleep(30)
                    started = time.time()
                    with self.t._lock:
                        surface.region(rx, rz)
                    built_now += 1
                    print(f"map: {server} region {rx},{rz} in {time.time() - started:.1f} s", file=sys.stderr)
                    sleep(self.pause)
                done += 1
                if done % 5 == 0 or done == len(files):
                    self.progress[server].update(built=done, updated=int(time.time()))
                    self._write()
            self.progress[server].update(built=done, updated=int(time.time()))
            self._write()
        return built_now

    def loop(self, sleep=time.sleep) -> None:
        while True:
            try:
                self.pass_once(sleep)
            except Exception as e:
                print(f"map: pass failed: {e!r}", file=sys.stderr)
            sleep(self.again)


class FileStore:
    """The decider's case files, read-only except for the terrain files next to them."""

    def __init__(self, root: Path):
        self.root = Path(root)

    def case_ids(self) -> list[str]:
        paths = sorted((self.root / "cases").glob("*.json"), key=lambda p: p.stat().st_mtime)
        return [p.stem for p in paths]

    def load_case(self, case_id: str) -> dict:
        return json.loads((self.root / "cases" / f"{case_id}.json").read_text(encoding="utf-8"))


def main() -> None:
    """Runs as its own container (dbsdw-terrain, run-terrain.sh) next to the decider: own memory cap, the worlds
    mounted read-only, the decider's data folder shared. Bakes the texture atlas once, then builds terrain for
    every case without one."""
    import mcassets
    data = Path(os.environ.get("WATCH_DATA", "/data"))
    worlds = parse_worlds(os.environ.get("WATCH_WORLDS", ""))
    if not worlds:
        sys.exit("WATCH_WORLDS must name the world folders, e.g. survival=/worlds/survival")
    mcassets.ensure(data)
    from review import mem_available_mb
    from scheduler import cpu_idle_percent
    t = Terrain(FileStore(data), worlds, data / "terrain-cache", mem_available_mb, cpu_idle_percent)
    print(f"terrain: watching {data / 'cases'} for {', '.join(worlds)}", file=sys.stderr)
    if os.environ.get("WATCH_MAP", "1") == "1":
        threading.Thread(target=MapBuilder(t, data).loop, name="map", daemon=True).start()
        print("terrain: building the live map's surface cache for every region", file=sys.stderr)
    t.loop()


if __name__ == "__main__":
    main()
