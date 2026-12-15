"""DbsdwClaims: who placed which surviving block, read from CoreProtect's MySQL database.

The survival server's CoreProtect logs every placed and broken block. This module follows that log (by rowid) and
keeps, per chunk, the blocks a player placed that are still standing: data/claims/placed/<world>/<cx>.<cz>.json
holds {"<packed>": [uuid, time_ms, MATERIAL]}. The detector and the plugin's raid checks read that index; the plugin
packs positions exactly like PlacementTracker.pack in Java.

Env: CP_MYSQL_HOST (host[:port]), CP_MYSQL_USER, CP_MYSQL_PASSWORD_FILE, CP_MYSQL_DB (default survival_coreprotect),
CLAIMS_WORLDS (default world,world_nether,world_the_end).
"""
from __future__ import annotations

import json
import os
import re
import sys
import threading
import time
from pathlib import Path

DAY_MS = 86_400_000
FIRST_RUN_DAYS = 30
BATCH = 50_000
DEFAULT_WORLDS = ("world", "world_nether", "world_the_end")

# Same lists as RaidRules.isMarker in the plugin: what makes nearby blocks a base (ender chests are personal).
MARKERS = {"CHEST", "TRAPPED_CHEST", "BARREL", "SHULKER_BOX", "FURNACE", "BLAST_FURNACE", "SMOKER",
           "CRAFTING_TABLE", "ENCHANTING_TABLE", "RESPAWN_ANCHOR", "BREWING_STAND", "HOPPER", "ANVIL",
           "CHIPPED_ANVIL", "DAMAGED_ANVIL"}
# Not building: CoreProtect logs flowing water and lava (water-flow/lava-flow/liquid-tracking) as blocks "placed" by
# the player who poured the source, so one bucket in a cave made hundreds of "blocks" and fake bases (2026-12-15).
# Portal and fire blocks appear by themselves. The index keeps none of them.
NOT_BUILDING = {"WATER", "LAVA", "BUBBLE_COLUMN", "NETHER_PORTAL", "END_PORTAL", "END_GATEWAY", "FIRE", "SOUL_FIRE"}
SAFE_WORLD = re.compile(r"^[A-Za-z0-9_.-]{1,64}$")
UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")


def pack(x: int, y: int, z: int) -> int:
    """PlacementTracker.pack: 26 bits x, 26 bits z, 12 bits y, as a signed 64-bit number."""
    v = ((x & 0x3FFFFFF) << 38) | ((z & 0x3FFFFFF) << 12) | (y & 0xFFF)
    return v - (1 << 64) if v >= (1 << 63) else v


def unpack(p: int) -> tuple[int, int, int]:
    p &= (1 << 64) - 1
    x = (p >> 38) & 0x3FFFFFF
    z = (p >> 12) & 0x3FFFFFF
    y = p & 0xFFF
    if x >= 1 << 25:
        x -= 1 << 26
    if z >= 1 << 25:
        z -= 1 << 26
    if y >= 1 << 11:
        y -= 1 << 12
    return x, y, z


def material_name(m: str | None) -> str:
    """"minecraft:oak_door" -> "OAK_DOOR" (the Bukkit Material name)."""
    if not m:
        return ""
    return m.split(":", 1)[-1].upper()


def is_building(material: str) -> bool:
    return material not in NOT_BUILDING


def is_marker(material: str) -> bool:
    return material in MARKERS or material.endswith("_SHULKER_BOX") or material.endswith("_BED") \
        or (material.endswith("_DOOR") and material != "IRON_TRAPDOOR")


class Placements:
    """The surviving placed blocks per chunk, on disk, with the CoreProtect rowid read so far."""

    def __init__(self, root: Path):
        self.dir = Path(root) / "claims" / "placed"
        self.cursor_file = Path(root) / "claims" / "cursor.json"
        self.dir.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self.last_rowid = None
        if self.cursor_file.exists():
            try:
                self.last_rowid = int(json.loads(self.cursor_file.read_text(encoding="utf-8"))["rowid"])
            except (ValueError, KeyError, TypeError):
                self.last_rowid = None

    def _path(self, world: str, cx: int, cz: int) -> Path:
        if not SAFE_WORLD.match(world):
            raise ValueError("bad world")
        return self.dir / world / f"{cx}.{cz}.json"

    def entries(self, world: str, cx: int, cz: int) -> dict:
        """{packed: [uuid, ms, material]} of one chunk (a copy)."""
        p = self._path(world, cx, cz)
        with self._lock:
            if not p.exists():
                return {}
            try:
                raw = json.loads(p.read_text(encoding="utf-8"))
            except ValueError:
                return {}
        return {int(k): v for k, v in raw.items() if is_building(v[2])}

    def _write(self, world: str, cx: int, cz: int, entries: dict) -> None:
        p = self._path(world, cx, cz)
        if not entries:
            p.unlink(missing_ok=True)
            return
        p.parent.mkdir(parents=True, exist_ok=True)
        tmp = p.with_suffix(".tmp")
        tmp.write_text(json.dumps({str(k): v for k, v in entries.items()}, separators=(",", ":")), encoding="utf-8")
        tmp.replace(p)

    def apply(self, rows) -> set:
        """Feed CoreProtect rows (rowid, time_s, uuid, world, x, y, z, material, action, rolled_back) in rowid order.
        Returns the chunks (world, cx, cz) that changed."""
        touched: dict = {}
        last = self.last_rowid
        with self._lock:
            for rowid, t, uuid, world, x, y, z, material, action, rolled_back in rows:
                last = rowid if last is None else max(last, rowid)
                if rolled_back or not world or not SAFE_WORLD.match(world):
                    continue
                key = (world, x >> 4, z >> 4)
                if key not in touched:
                    touched[key] = self.entries(*key)
                ent = touched[key]
                packed = pack(x, y, z)
                if action == 1:
                    u = (uuid or "").lower()
                    name = material_name(material)
                    if not is_building(name):
                        ent.pop(packed, None)  # water, lava, portal, fire took the spot: nobody's block
                    elif UUID_RE.match(u):
                        ent[packed] = [u, int(t) * 1000, name]
                    else:
                        ent.pop(packed, None)  # "#fire", "#piston": nobody's block
                elif action == 0:
                    ent.pop(packed, None)
            for key, ent in touched.items():
                self._write(*key, ent)
            self.last_rowid = last
            if last is not None:
                self.cursor_file.parent.mkdir(parents=True, exist_ok=True)
                tmp = self.cursor_file.with_suffix(".tmp")
                tmp.write_text(json.dumps({"rowid": last}), encoding="utf-8")
                tmp.replace(self.cursor_file)
        return set(touched)

    def chunk(self, world: str, cx: int, cz: int) -> dict:
        """The plugin's view of one chunk: its blocks and the markers of it and its 8 neighbours."""
        blocks = [[k, v[0], v[1]] for k, v in self.entries(world, cx, cz).items()]
        markers = []
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                for k, v in self.entries(world, cx + dx, cz + dz).items():
                    if is_marker(v[2]):
                        markers.append([k, v[0]])
        return {"blocks": blocks, "markers": markers}

    def all_chunks(self):
        """Every chunk with surviving placed blocks: (world, cx, cz)."""
        for wdir in sorted(self.dir.iterdir()) if self.dir.exists() else []:
            if not wdir.is_dir():
                continue
            for f in wdir.glob("*.json"):
                try:
                    cx, cz = f.stem.split(".")
                    yield wdir.name, int(cx), int(cz)
                except ValueError:
                    continue


# ---------------------------------------------------------------------------------------------------- MySQL

def fetch(conn, after_rowid, worlds=DEFAULT_WORLDS, limit=BATCH, now_ms=None) -> list:
    """The next block rows after after_rowid (None: start 30 days back), only places and breaks in the claim worlds."""
    worlds = [w for w in worlds if SAFE_WORLD.match(w)]
    if not worlds:
        return []
    with conn.cursor() as cur:
        if after_rowid is None:
            since = int(((now_ms or time.time() * 1000) - FIRST_RUN_DAYS * DAY_MS) / 1000)
            cur.execute("SELECT MIN(rowid) FROM co_block WHERE time >= %s", (since,))
            first = cur.fetchone()
            if not first or first[0] is None:
                return []
            after_rowid = int(first[0]) - 1
        marks = ",".join(["%s"] * len(worlds))
        cur.execute(
            "SELECT b.rowid, b.time, u.uuid, w.world, b.x, b.y, b.z, m.material, b.action, b.rolled_back "
            "FROM co_block b JOIN co_world w ON w.id = b.wid "
            "LEFT JOIN co_user u ON u.rowid = b.user "
            "LEFT JOIN co_material_map m ON m.id = b.type "
            f"WHERE b.rowid > %s AND b.action IN (0, 1) AND w.world IN ({marks}) "
            "ORDER BY b.rowid LIMIT %s", (after_rowid, *worlds, limit))
        rows = list(cur.fetchall())
    if not rows:
        # nothing in our worlds: still move past the rows of other worlds and other actions
        with conn.cursor() as cur:
            cur.execute("SELECT MAX(rowid) FROM (SELECT rowid FROM co_block WHERE rowid > %s ORDER BY rowid LIMIT %s) t",
                        (after_rowid, limit))
            top = cur.fetchone()
        if top and top[0] is not None:
            return [(int(top[0]), 0, None, "", 0, 0, 0, None, -1, 0)]  # a cursor-only row, skipped by apply
    return rows


def connect():
    import pymysql
    host = os.environ.get("CP_MYSQL_HOST", "")
    if not host:
        return None
    port = 3306
    if ":" in host:
        host, p = host.rsplit(":", 1)
        port = int(p)
    pw_file = os.environ.get("CP_MYSQL_PASSWORD_FILE", "")
    password = Path(pw_file).read_text(encoding="utf-8").strip() if pw_file else ""
    return pymysql.connect(host=host, port=port, user=os.environ.get("CP_MYSQL_USER", "claims_ro"), password=password,
                           database=os.environ.get("CP_MYSQL_DB", "survival_coreprotect"), connect_timeout=10,
                           read_timeout=120, autocommit=True)


def worlds_from_env() -> tuple:
    raw = os.environ.get("CLAIMS_WORLDS", "")
    ws = tuple(w.strip() for w in raw.split(",") if w.strip())
    return ws or DEFAULT_WORLDS


def sync(placements: Placements, conn, worlds=DEFAULT_WORLDS, max_batches=40) -> set:
    """Read new CoreProtect rows into the index; returns the chunks that changed."""
    changed = set()
    for _ in range(max_batches):
        rows = fetch(conn, placements.last_rowid, worlds)
        if not rows:
            break
        changed |= placements.apply(rows)
        if len(rows) < BATCH:
            break
    return changed


def main_once(root: Path) -> None:  # pragma: no cover - manual run: python coreprotect.py
    conn = connect()
    if conn is None:
        sys.exit("CP_MYSQL_HOST is not set")
    p = Placements(root)
    changed = sync(p, conn, worlds_from_env())
    print(f"coreprotect: {len(changed)} chunks changed, cursor {p.last_rowid}", file=sys.stderr)


if __name__ == "__main__":  # pragma: no cover
    main_once(Path(os.environ.get("WATCH_DATA", "data")))
