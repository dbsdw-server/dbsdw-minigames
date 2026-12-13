"""The live world map of staff.dbsdw.com: players and block changes as they happen, on top of tiles drawn from the
saved world.

Three parts, all inside the decider process (no extra container, the tiles read the terrain cache the terrain
builder keeps up to date):

Hub      DbsdwPulse pushes batches (POST /live/push on the plugin port): the positions of the online players and
         the blocks that were placed, broken, burnt or blown up. The hub keeps the latest state per server, hands
         it to every browser on the WebSocket (web.py /api/live) the moment it arrives, and remembers each changed
         column ("overrides") so a tile that is drawn after the change already shows it.
Colors   One flat colour per block, the average of its top texture from the baked atlas (mcassets.py).
Tiles    A 512 x 512 block region as a PNG: top block colour, relief from the height difference with the north-west
         neighbour, water darker with depth, and the overrides laid over it. Overrides are dropped as soon as the
         saved world shows the same thing (or has been saved well after the change).

Nothing here changes the game. The plugin never receives data from the hub.
"""
from __future__ import annotations

import collections
import io
import json
import queue
import re
import sys
import threading
import time
import zlib
from pathlib import Path

import numpy as np

SERVERS = ("survival", "minigames")
DIM = "minecraft_overworld"
MAIN_WORLD = "world"
MISSING = -32768
WATERY = {"water", "bubble_column", "kelp", "kelp_plant", "seagrass", "tall_seagrass"}
NAME = re.compile(r"^[A-Za-z0-9_.*]{1,24}$")
BLOCK = re.compile(r"^[a-z0-9_:./-]{1,64}$")
REGION = 512
MAX_OVERRIDES = 150_000
MAX_EVENTS = 300
ONLINE_S = 30
STALE_S = 600  # a region file written this long after a change certainly holds it (autosave is 5 minutes)
ACTIONS = {"place", "break", "burn", "explode", "fade", "form", "other"}


def bare(name: str) -> str:
    return name[10:] if name.startswith("minecraft:") else name


# ------------------------------------------------------------------------------------------------ colours
class Colors:
    """Block name -> (r, g, b): the average of the top texture, from the atlas baked for the 3D replay."""

    def __init__(self, atlas_json: Path):
        self.path = Path(atlas_json)
        self._map: dict[str, tuple[int, int, int]] | None = None
        self._lock = threading.Lock()

    def _load(self) -> dict[str, tuple[int, int, int]]:
        out: dict[str, tuple[int, int, int]] = {}
        try:
            meta = json.loads(self.path.read_text(encoding="utf-8"))
            colours = meta.get("colours") or []
            for name, variants in (meta.get("blocks") or {}).items():
                try:
                    tile = variants[0]["f"][2]  # the up face
                    c = colours[tile]
                    out[name] = (int(c[0]), int(c[1]), int(c[2]))
                except Exception:
                    continue
        except Exception as e:
            print(f"livemap: no atlas colours yet ({e!r}); flat fallback colours", file=sys.stderr)
        return out

    def get(self, name: str) -> tuple[int, int, int]:
        with self._lock:
            if self._map is None or (not self._map and self.path.is_file()):
                self._map = self._load()
            m = self._map
        n = bare(name)
        c = m.get(n)
        if c is not None:
            return c
        if n in WATERY:
            return (47, 99, 205)
        h = zlib.crc32(n.encode())
        return (90 + (h & 0x3F), 90 + ((h >> 6) & 0x3F), 90 + ((h >> 12) & 0x3F))


# ------------------------------------------------------------------------------------------------ hub
class Client:
    """One browser on the WebSocket: a bounded queue; a browser that cannot keep up is dropped, never waited for."""

    def __init__(self, server: str):
        self.server = server
        self.q: queue.Queue = queue.Queue(maxsize=400)
        self.closed = False

    def send(self, message: dict) -> None:
        try:
            self.q.put_nowait(json.dumps(message, separators=(",", ":")))
        except queue.Full:
            self.closed = True


def _num(v, lo=-3.0e7, hi=3.0e7, default=0.0) -> float:
    try:
        f = float(v)
    except (TypeError, ValueError):
        return default
    return f if lo <= f <= hi else default


class Hub:
    def __init__(self, root: Path, colors: Colors):
        self.root = Path(root)
        self.colors = colors
        self.lock = threading.RLock()
        self.players: dict[str, dict[str, dict]] = {s: {} for s in SERVERS}
        self.seen: dict[str, float] = {s: 0.0 for s in SERVERS}
        self.online: dict[str, bool] = {s: False for s in SERVERS}
        self.events: dict[str, collections.deque] = {s: collections.deque(maxlen=MAX_EVENTS) for s in SERVERS}
        # server -> (rx, rz) -> (x, z) -> [y, block, ts]
        self.over: dict[str, dict[tuple[int, int], dict[tuple[int, int], list]]] = {s: {} for s in SERVERS}
        self.version: dict[tuple[str, int, int], int] = {}
        self.count = {s: 0 for s in SERVERS}
        # recent single-block changes (x, y, z, block, ts ms) for the 3D view's near box
        self.changes: dict[str, collections.deque] = {s: collections.deque(maxlen=40_000) for s in SERVERS}
        self.clients: set[Client] = set()
        self.dirty = False
        self.totals = {s: {"placed": 0, "broken": 0, "since": int(time.time() * 1000)} for s in SERVERS}
        self._load()

    # -- the plugin pushes ---------------------------------------------------------------------------------
    def push(self, body: dict) -> dict:
        server = str(body.get("server", ""))
        if server not in SERVERS:
            raise ValueError("unknown server")
        now = time.time()
        players = None
        if isinstance(body.get("players"), list):
            players = {}
            for p in body["players"][:300]:
                if not isinstance(p, dict) or not NAME.match(str(p.get("n", ""))):
                    continue
                uid = str(p.get("u", ""))[:40]
                players[uid] = {"u": uid, "n": str(p["n"]), "w": str(p.get("w", ""))[:40],
                                "x": round(_num(p.get("x")), 1), "y": round(_num(p.get("y")), 1),
                                "z": round(_num(p.get("z")), 1), "r": round(_num(p.get("r"), -720, 720), 0),
                                "h": round(_num(p.get("h"), 0, 2048, 20), 1), "m": str(p.get("m", ""))[:12]}
        events = []
        for b in (body.get("blocks") or [])[:600]:
            e = self._event(server, b, now)
            if e:
                events.append(e)
        with self.lock:
            self.seen[server] = now
            changed_online = not self.online[server]
            self.online[server] = True
            if players is not None:
                self.players[server] = players
            for e in events:
                self.events[server].append(e)
        if changed_online:
            self.broadcast(server, {"t": "s", "online": True})
        if players is not None:
            self.broadcast(server, {"t": "p", "players": list(players.values())})
        if events:
            self.broadcast(server, {"t": "b", "blocks": events})
        return {"players": len(players) if players is not None else None, "blocks": len(events)}

    def _event(self, server: str, b, now: float) -> dict | None:
        if not isinstance(b, dict):
            return None
        action = str(b.get("a", "other"))
        action = action if action in ACTIONS else "other"
        top = str(b.get("b", "air"))
        changed = str(b.get("pb", top))
        if not BLOCK.match(top) or not BLOCK.match(changed):
            return None
        x, z = int(_num(b.get("x"))), int(_num(b.get("z")))
        y = int(_num(b.get("y"), -2048, 2048))
        py = int(_num(b.get("py", y), -2048, 2048))
        who = str(b.get("p", ""))
        world = str(b.get("w", ""))[:40]
        ts = int(now * 1000)
        e = {"x": x, "z": z, "y": y, "b": bare(top), "c": list(self.colors.get(top)), "a": action,
             "p": who if NAME.match(who) else "", "py": py, "pb": bare(changed), "w": world, "ts": ts}
        if world == MAIN_WORLD:
            self._override(server, x, z, y, bare(top), ts)
            with self.lock:
                self.changes[server].append((x, py, z, bare(changed) if action == "place" else "air", ts))
        with self.lock:
            t = self.totals[server]
            if action == "place":
                t["placed"] += 1
            elif action in ("break", "burn", "explode"):
                t["broken"] += 1
        return e

    def _override(self, server: str, x: int, z: int, y: int, block: str, ts: int) -> None:
        reg = (x >> 9, z >> 9)
        with self.lock:
            cells = self.over[server].setdefault(reg, {})
            if (x, z) not in cells:
                self.count[server] += 1
            cells[(x, z)] = [y, block, ts]
            self.version[(server, reg[0], reg[1])] = self.version.get((server, reg[0], reg[1]), 0) + 1
            self.dirty = True
            if self.count[server] > MAX_OVERRIDES:  # drop the oldest region's changes first
                oldest = min(self.over[server], key=lambda r: min((c[2] for c in self.over[server][r].values()), default=0))
                self.count[server] -= len(self.over[server].pop(oldest))
                self.version[(server, oldest[0], oldest[1])] = self.version.get((server, oldest[0], oldest[1]), 0) + 1

    # -- browsers ------------------------------------------------------------------------------------------
    def subscribe(self, server: str) -> tuple[Client, dict]:
        with self.lock:
            c = Client(server)
            self.clients.add(c)
            hello = {"t": "hello", "server": server, "online": self.online[server],
                     "players": list(self.players[server].values()), "events": list(self.events[server])[-60:],
                     "totals": dict(self.totals[server]), "now": int(time.time() * 1000)}
        return c, hello

    def unsubscribe(self, c: Client) -> None:
        with self.lock:
            self.clients.discard(c)

    def broadcast(self, server: str, message: dict) -> None:
        with self.lock:
            targets = [c for c in self.clients if c.server == server and not c.closed]
        for c in targets:
            c.send(message)

    # -- housekeeping --------------------------------------------------------------------------------------
    def tick(self) -> None:
        now = time.time()
        for s in SERVERS:
            with self.lock:
                was = self.online[s]
                is_on = now - self.seen[s] < ONLINE_S
                self.online[s] = is_on
                if was and not is_on:
                    self.players[s] = {}
            if was and not is_on:
                self.broadcast(s, {"t": "s", "online": False})
                self.broadcast(s, {"t": "p", "players": []})
        if self.dirty:
            self.save()

    def start(self) -> None:
        def loop():
            while True:
                time.sleep(5)
                try:
                    self.tick()
                except Exception as e:
                    print(f"livemap: tick error {e!r}", file=sys.stderr)
        threading.Thread(target=loop, name="livemap", daemon=True).start()

    def _file(self) -> Path:
        return self.root / "live-overrides.json"

    def save(self) -> None:
        with self.lock:
            data = {s: [[x, z, c[0], c[1], c[2]] for cells in self.over[s].values() for (x, z), c in cells.items()]
                    for s in SERVERS}
            self.dirty = False
        tmp = self._file().with_name("live-overrides.json.tmp")
        tmp.write_text(json.dumps(data, separators=(",", ":")), encoding="utf-8")
        tmp.replace(self._file())

    def _load(self) -> None:
        try:
            data = json.loads(self._file().read_text(encoding="utf-8"))
        except Exception:
            return
        for s in SERVERS:
            for x, z, y, block, ts in data.get(s, []):
                reg = (int(x) >> 9, int(z) >> 9)
                cells = self.over[s].setdefault(reg, {})
                if (int(x), int(z)) not in cells:
                    self.count[s] += 1
                cells[(int(x), int(z))] = [int(y), str(block), int(ts)]


# ------------------------------------------------------------------------------------------------ tiles
class Tiles:
    """PNG tiles of a region from the terrain cache (terrain.py keeps r.<x>.<z>.npz up to date)."""

    def __init__(self, root: Path, hub: Hub, colors: Colors):
        self.cache_dir = Path(root) / "terrain-cache"
        self.hub, self.colors = hub, colors
        self._png: collections.OrderedDict = collections.OrderedDict()
        self._lock = threading.Lock()
        self._regions: dict[str, tuple[float, list]] = {}

    def region_path(self, server: str, rx: int, rz: int) -> Path:
        return self.cache_dir / server / DIM / f"r.{rx}.{rz}.npz"

    def regions(self, server: str) -> list[dict]:
        """Regions that have a tile: [{"x", "z", "v"}] (v changes when the tile does), cached for 5 s."""
        now = time.time()
        with self._lock:
            got = self._regions.get(server)
            if got and now - got[0] < 5:
                return got[1]
        out = []
        folder = self.cache_dir / server / DIM
        if folder.is_dir():
            for p in folder.glob("r.*.*.npz"):
                m = re.match(r"^r\.(-?\d+)\.(-?\d+)\.npz$", p.name)
                if m:
                    rx, rz = int(m.group(1)), int(m.group(2))
                    try:
                        mt = p.stat().st_mtime_ns
                    except OSError:
                        continue
                    out.append({"x": rx, "z": rz, "v": self.version(server, rx, rz, mt)})
        with self._lock:
            self._regions[server] = (now, out)
        return out

    def version(self, server: str, rx: int, rz: int, mtime_ns: int) -> str:
        with self.hub.lock:
            v = self.hub.version.get((server, rx, rz), 0)
        return f"{mtime_ns // 1_000_000:x}.{v}"

    def tile(self, server: str, rx: int, rz: int, z: int = 1) -> tuple[bytes, str] | None:
        """(png bytes, version) of the region at z blocks per pixel (1, 2, 4 or 8); None when the world there has
        not been read yet."""
        if z not in (1, 2, 4, 8):
            z = 1
        path = self.region_path(server, rx, rz)
        try:
            st = path.stat()
        except OSError:
            return None
        ver = self.version(server, rx, rz, st.st_mtime_ns)
        key = (server, rx, rz, z, ver)
        with self._lock:
            hit = self._png.get(key)
            if hit is not None:
                self._png.move_to_end(key)
                return hit, ver
        png = self._render(server, rx, rz, z, path)
        if png is None:
            return None
        ver = self.version(server, rx, rz, st.st_mtime_ns)  # pruning may have changed it
        with self._lock:
            self._png[(server, rx, rz, z, ver)] = png
            while len(self._png) > 120:
                self._png.popitem(last=False)
        return png, ver

    def _surface(self, server: str, rx: int, rz: int, path: Path):
        """(h, rgb, wet, d) of a region with the not-yet-saved changes laid over it; None when unreadable.
        h int16 [z][x] (MISSING = never generated), rgb float32 [z][x][3], wet bool, d water depth uint8."""
        try:
            with np.load(path, allow_pickle=False) as f:
                h = f["h"].astype(np.int16).copy()
                b = f["b"].copy()
                d = f["d"].copy()
                names = [bare(str(n)) for n in f["names"]]
                built_from = float(f["mtime"])
        except Exception as e:
            print(f"livemap: tile {server} {rx},{rz} unreadable: {e!r}", file=sys.stderr)
            return None
        lut = np.array([self.colors.get(n) for n in names], np.float32)
        wet_lut = np.array([n in WATERY for n in names], bool)
        rgb = lut[b]
        wet = wet_lut[b]
        # overrides: changes the saved world does not show (yet)
        with self.hub.lock:
            cells = self.hub.over[server].get((rx, rz))
            items = list(cells.items()) if cells else []
        drop = []
        for (x, zz), (y, block, ts) in items:
            lx, lz = x - (rx << 9), zz - (rz << 9)
            if not (0 <= lx < 512 and 0 <= lz < 512):
                continue
            if (int(h[lz, lx]) == y and names[int(b[lz, lx])] == block) or built_from > ts / 1000.0 + STALE_S:
                drop.append((x, zz))
                continue
            h[lz, lx] = y
            rgb[lz, lx] = self.colors.get(block)
            wet[lz, lx] = block in WATERY
            d[lz, lx] = 3
        if drop:
            with self.hub.lock:
                cells = self.hub.over[server].get((rx, rz), {})
                for key in drop:
                    if cells.pop(key, None) is not None:
                        self.hub.count[server] -= 1
                self.hub.dirty = True
        return h, rgb, wet, d

    def _render(self, server: str, rx: int, rz: int, z: int, path: Path) -> bytes | None:
        from PIL import Image
        got = self._surface(server, rx, rz, path)
        if got is None:
            return None
        h, rgb, wet, d = got
        valid = h != MISSING
        hf = h.astype(np.float32)
        ref = np.empty_like(hf)
        ref[1:, 1:] = hf[:-1, :-1]
        ref[0, :] = hf[0, :]
        ref[:, 0] = hf[:, 0]
        ok = valid.copy()
        ok[1:, 1:] &= valid[:-1, :-1]
        ok[0, :] = False
        ok[:, 0] = False
        diff = np.where(ok, np.clip(hf - ref, -6, 6), 0.0)
        light = 1.0 + 0.075 * diff
        depth_dark = 1.0 - np.minimum(0.7, d.astype(np.float32) * 0.055)
        shade = np.where(wet, depth_dark, light)
        out = np.clip(rgb * shade[..., None], 0, 255).astype(np.uint8)
        alpha = np.where(valid, 255, 0).astype(np.uint8)
        img = Image.fromarray(np.dstack([out, alpha]), "RGBA")
        if z > 1:
            img = img.reduce(z)
        buf = io.BytesIO()
        img.save(buf, format="PNG", compress_level=3)
        return buf.getvalue()

    # -- 3D: the same surface as a height grid -------------------------------------------------------------
    def mesh(self, server: str, rx: int, rz: int, z: int = 4) -> tuple[bytes, str] | None:
        """The region as a coarse height grid for the 3D map (gzip): header "M3", version 1, z, n (uint16), then n*n
        int16 heights (MISSING = nothing there) and n*n*3 colour bytes, one cell per z x z columns (the highest
        column wins, so trees and mountains keep their outline). Water is already darkened by depth."""
        if z not in (2, 4, 8):
            z = 4
        path = self.region_path(server, rx, rz)
        try:
            st = path.stat()
        except OSError:
            return None
        key = (server, rx, rz, z, self.version(server, rx, rz, st.st_mtime_ns), "m")
        with self._lock:
            hit = self._png.get(key)
            if hit is not None:
                self._png.move_to_end(key)
                return hit, key[4]
        got = self._surface(server, rx, rz, path)
        if got is None:
            return None
        h, rgb, wet, d = got
        colour = rgb * np.where(wet, 1.0 - np.minimum(0.7, d.astype(np.float32) * 0.055), 1.0)[..., None]
        n = REGION // z
        key_h = np.where(h == MISSING, -30000, h).astype(np.int32)
        cells = key_h.reshape(n, z, n, z).transpose(0, 2, 1, 3).reshape(n, n, z * z)
        pick = np.argmax(cells, axis=2)
        best = np.take_along_axis(cells, pick[..., None], axis=2)[..., 0]
        hs = np.where(best == -30000, MISSING, best).astype(np.int16)
        cols = colour.reshape(n, z, n, z, 3).transpose(0, 2, 1, 3, 4).reshape(n, n, z * z, 3)
        cs = np.take_along_axis(cols, pick[..., None, None], axis=2)[:, :, 0, :]
        body = (b"M3" + bytes([1, z]) + int(n).to_bytes(2, "little") + hs.astype("<i2").tobytes()
                + np.clip(cs, 0, 255).astype(np.uint8).tobytes())
        import gzip
        data = gzip.compress(body, 4)
        ver = self.version(server, rx, rz, st.st_mtime_ns)
        with self._lock:
            self._png[(server, rx, rz, z, ver, "m")] = data
            while len(self._png) > 160:
                self._png.popitem(last=False)
        return data, ver


# ------------------------------------------------------------------------------------------------ 3D world
class WorldBuilder:
    """The terrain payload of the 3D replay (terrain.build_around) around any point of the live world, for the 3D
    map: real blocks close by, the surface in levels of detail out to 1 km. Reads the saved world read-only
    (the worlds are mounted into this container) and the surface cache the terrain builder keeps; never builds
    a region itself. The latest block changes from the hub are laid over the near box."""

    def __init__(self, root: Path, hub: Hub, worlds: dict[str, Path]):
        self.root, self.hub, self.worlds = Path(root), hub, worlds
        self._open: dict[str, tuple] = {}
        self._cache: collections.OrderedDict = collections.OrderedDict()
        self._lock = threading.Lock()

    def available(self, server: str) -> bool:
        return server in self.worlds

    def _world(self, server: str):
        got = self._open.get(server)
        if got is None:
            import anvil
            import terrain
            found = terrain.region_dir(self.worlds[server], "world")
            if found is None:
                return None
            key, rdir = found

            class ReadOnlySurface(terrain.Surface):
                """Uses the cached surface of a region as it is; the terrain builder keeps it up to date."""

                def region(self, rx, rz):
                    try:
                        with np.load(self.cache / f"r.{rx}.{rz}.npz", allow_pickle=False) as z:
                            return z["h"], z["b"], z["d"], [str(n) for n in z["names"]]
                    except Exception:
                        return self._empty()

            w = anvil.World(rdir)
            got = (w, ReadOnlySurface(w, self.root / "terrain-cache" / server / key))
            self._open[server] = got
        return got

    def payload(self, server: str, x: float, z: float, near: int = 128) -> bytes | None:
        """gzip JSON of the terrain around (x, z); None when this server's world is not mounted here."""
        if not self.available(server):
            return None
        near = min(192, max(96, near // 32 * 32))
        cx, cz = int(round(x / 32)) * 32, int(round(z / 32)) * 32  # one build serves every look within 16 blocks
        key = (server, cx, cz, near)
        now = time.time()
        with self._lock:
            hit = self._cache.get(key)
            if hit and now - hit[0] < 20:
                return hit[1]
            got = self._world(server)
            if got is None:
                return None
            world, surface = got
            import gzip

            import terrain
            with self.hub.lock:
                recent = list(self.hub.changes[server])
            changes = []
            for bx, by, bz, block, ts in recent:
                if abs(bx - cx) <= near and abs(bz - cz) <= near and world.region_mtime(bx >> 9, bz >> 9) <= ts / 1000.0 + STALE_S:
                    changes.append((bx, by, bz, block))
            out = terrain.build_around(world, surface, cx, cz, changes=changes, near_xz=near)
            if out is None:
                return None
            data = gzip.compress(json.dumps(out, separators=(",", ":")).encode(), compresslevel=4)
            self._cache[key] = (now, data)
            while len(self._cache) > 8:
                self._cache.popitem(last=False)
            return data
