"""DbsdwClaims: find bases (and expansions of claimed bases) in the CoreProtect placements index.

A chunk is part of a base of an owner (a BetterTeams team, or a player without a team) when that owner has at least
12 surviving placed blocks in it, or a marker (chest, bed, furnace, door...) plus 6 blocks; two neighbouring chunks
with 6+ blocks each together also count (a base on a chunk border). Neighbouring base chunks (8-neighbours) form one
detection; chunks next to it with 3+ blocks of the owner come along. Deliberately low: the owner rather has a 10x10
hut proposed than a whole build left unprotected; staff filter.

Only players who did not claim are detected (owner 2026-12-13): a confirmed base is protected against claimed
players. Claimed teams claim their chunks themselves and are never detected.

A cluster without any marker must also look like a building: blocks over at least 9 columns, at least 3 wide both
ways. Pillars, towers of one column, bridges, paths and tunnel plugs are not bases (2026-12-15: a pillar of 27 blocks
and a cobblestone path were flagged). Water, lava, portals and fire never count (coreprotect.NOT_BUILDING).

A denied chunk comes back when the owner adds 50 more blocks there, or any new marker (a chest, bed, furnace...).

Chunks are refused (staff see why) when another team has 3+ blocks there (no trapping someone and claiming the
spot), when a WorldGuard region is within a chunk, or when another team claimed it.
"""
from __future__ import annotations

import hashlib
import time

from coreprotect import is_marker, unpack

BASE_BLOCKS = 12
MARKER_BLOCKS = 6
PAIR_BLOCKS = 6
FRINGE_BLOCKS = 3
FOREIGN_BLOCKS = 3
DENIED_GROWTH = 50
MIN_FOOTPRINT = 9
MIN_WIDTH = 3
COUNTS_VERSION = 2  # counts without liquids, plus chunkMarkers
REGION_MARGIN_CHUNKS = 1
OPEN_STATUSES = ("pending", "confirmed")
CLAIMED_STATUSES = ("CLAIMED", "UNCLAIMING")


def enc(world: str, cx: int, cz: int) -> str:
    return f"{world}:{cx}:{cz}"


def dec(key: str) -> tuple:
    world, cx, cz = key.rsplit(":", 2)
    return world, int(cx), int(cz)


def neighbours8(world, cx, cz):
    for dx in (-1, 0, 1):
        for dz in (-1, 0, 1):
            if dx or dz:
                yield world, cx + dx, cz + dz


class Owners:
    """Player -> owner id ("team:<uuid>" or "player:<uuid>") from the plugin's state push."""

    def __init__(self, state: dict):
        self.of = {}
        for team, members in (state.get("teams") or {}).items():
            for m in members:
                self.of[str(m).lower()] = f"team:{team}"
        self.names = {f"team:{t}": n for t, n in (state.get("teamNames") or {}).items()}
        self.claimed = {}  # chunk key -> owner
        self.status = {}
        for o in state.get("owners") or []:
            self.status[o["id"]] = o.get("status", "")
            if o.get("name"):
                self.names.setdefault(o["id"], o["name"])
            for k in o.get("chunks") or []:
                self.claimed[k] = o["id"]
        self.regions = list(state.get("wg") or [])

    def owner(self, uuid: str) -> str:
        return self.of.get(uuid, f"player:{uuid}")

    def near_region(self, world: str, cx: int, cz: int) -> bool:
        m = REGION_MARGIN_CHUNKS * 16
        x0, z0 = cx * 16 - m, cz * 16 - m
        x1, z1 = cx * 16 + 15 + m, cz * 16 + 15 + m
        for r in self.regions:
            if r.get("world") == world and r["minX"] <= x1 and r["maxX"] >= x0 and r["minZ"] <= z1 and r["maxZ"] >= z0:
                return True
        return False


class _Chunk:
    """Counts of one chunk per owner."""
    __slots__ = ("blocks", "markers", "beds", "placers", "points", "materials")

    def __init__(self):
        self.blocks = {}
        self.markers = {}
        self.beds = {}
        self.placers = {}
        self.points = {}
        self.materials = {}


def _count(entries: dict, owners: Owners) -> _Chunk:
    c = _Chunk()
    for packed, (uuid, _ms, material) in entries.items():
        o = owners.owner(uuid)
        c.blocks[o] = c.blocks.get(o, 0) + 1
        c.placers.setdefault(o, {})
        c.placers[o][uuid] = c.placers[o].get(uuid, 0) + 1
        c.points.setdefault(o, []).append(unpack(packed))
        if is_marker(material):
            mk = c.markers.setdefault(o, {})
            name = marker_name(material)
            mk[name] = mk.get(name, 0) + 1
            c.materials.setdefault(o, []).append((unpack(packed), name))
            if material.endswith("_BED"):
                c.beds[o] = c.beds.get(o, 0) + 1
    return c


# Where /tp puts staff: on the first of these markers (nearest the middle), else on the block nearest the middle.
TP_MARKERS = ("BED", "CHEST", "BARREL", "TRAPPED_CHEST", "SHULKER_BOX", "FURNACE", "CRAFTING_TABLE")
DIMENSIONS = {"world": "overworld", "world_nether": "the_nether", "world_the_end": "the_end"}


def tp_point(points, marked, center) -> list:
    """[x, y, z] to stand on: one block above a marker or a placed block, the one nearest the centre."""
    def near(p):
        return (p[0] - center[0]) ** 2 + (p[2] - center[2]) ** 2 + (p[1] - center[1]) ** 2
    for name in TP_MARKERS:
        spots = [p for p, n in marked if n == name]
        if spots:
            x, y, z = min(spots, key=near)
            return [x, y + 1, z]
    if not points:
        return list(center)
    x, y, z = min(points, key=near)
    return [x, y + 1, z]


def tp_command(det: dict) -> str:
    """The command staff paste in game to go to a detection, from any dimension."""
    world = det.get("world", "world")
    dim = DIMENSIONS.get(world) or ("the_nether" if world.endswith("_nether") else "the_end" if world.endswith("_the_end")
                                    else "overworld")
    x, y, z = det.get("tp") or det.get("center") or [0, 64, 0]
    return f"/execute in minecraft:{dim} run tp @s {x} {y} {z}"


def marker_name(material: str) -> str:
    """A marker's short name: every bed is BED, every door DOOR, every shulker box SHULKER_BOX."""
    return "BED" if material.endswith("_BED") else "DOOR" if material.endswith("_DOOR") else \
        "SHULKER_BOX" if material.endswith("SHULKER_BOX") else material


def building_shape(points) -> bool:
    """Blocks (x, y, z) that could be a building: 9+ columns, 3+ wide along x and along z."""
    cols = {(p[0], p[2]) for p in points}
    if len(cols) < MIN_FOOTPRINT:
        return False
    xs = [c[0] for c in cols]
    zs = [c[1] for c in cols]
    return max(xs) - min(xs) + 1 >= MIN_WIDTH and max(zs) - min(zs) + 1 >= MIN_WIDTH


def recount(placements, state: dict, det: dict) -> tuple:
    """The owner's blocks and markers now, per chunk of a stored detection: ({chunk: blocks}, {chunk: markers})."""
    owners = Owners(state)
    o = det["owner"]
    counts, markers = {}, {}
    for e in sorted(set(det.get("counts") or {}) | set(det.get("chunks") or []) | set(det.get("added") or [])):
        c = _count(placements.entries(*dec(e)), owners)
        counts[e] = c.blocks.get(o, 0)
        markers[e] = sum((c.markers.get(o) or {}).values())
    return counts, markers


def candidates(placements, state: dict, changed=None, detections=(), now_ms=None) -> list:
    """New detections. changed = chunks (world, cx, cz) to look around (None = every chunk in the index);
    detections = the stored ones (for dedupe)."""
    now_ms = now_ms or int(time.time() * 1000)
    owners = Owners(state)
    cache = {}

    def chunk(key):
        if key not in cache:
            cache[key] = _count(placements.entries(*key), owners)
        return cache[key]

    def qualifies(key, o):
        c = chunk(key)
        n = c.blocks.get(o, 0)
        if n >= BASE_BLOCKS or (n >= MARKER_BLOCKS and c.markers.get(o)):
            return True
        if n >= PAIR_BLOCKS:
            return any(chunk(nb).blocks.get(o, 0) + n >= BASE_BLOCKS and chunk(nb).blocks.get(o, 0) >= PAIR_BLOCKS
                       for nb in neighbours8(*key))
        return False

    start = list(placements.all_chunks()) if changed is None else list(changed)
    seeds = set()
    for key in start:
        for k in [key, *neighbours8(*key)]:
            for o in chunk(k).blocks:
                if qualifies(k, o):
                    seeds.add((k, o))

    # dedupe info from stored detections, keyed by owner and by each player who built it: an owner id changes when
    # a player joins or leaves a team (or the team disbands), the builders do not (2026-12-15: one build came back
    # as a detection per team and per former member).
    open_chunks = {}  # (owner or "placer:<uuid>", chunk key) of pending/confirmed detections
    denied = {}  # (owner or "placer:<uuid>", chunk key) -> (blocks, markers) when denied/declined
    for d in detections:
        st = d.get("status")
        who = [d["owner"], *(f"placer:{u}" for u in d.get("placers") or [])]
        for k in set(d.get("chunks") or []) | set(d.get("added") or []):
            if st in OPEN_STATUSES:
                for w in who:
                    open_chunks[(w, k)] = d["id"]
            elif st in ("denied", "declined"):
                n = (d.get("counts") or {}).get(k, 0)
                # older detections have no markers per chunk: take all of the detection's markers
                m = (d.get("chunkMarkers") or {}).get(k, sum((d.get("markers") or {}).values()))
                for w in who:
                    was = denied.get((w, k), (0, 0))
                    denied[(w, k)] = (max(was[0], n), max(was[1], m))

    done = set()
    out = []
    for seed in sorted(seeds):
        if seed in done:
            continue
        key0, o = seed
        # the base chunks of this owner connected to the seed
        cluster, todo = set(), [key0]
        while todo:
            k = todo.pop()
            if k in cluster:
                continue
            cluster.add(k)
            done.add((k, o))
            for nb in neighbours8(*k):
                if nb not in cluster and qualifies(nb, o):
                    todo.append(nb)
        fringe = set()
        for k in cluster:
            for nb in neighbours8(*k):
                if nb not in cluster and chunk(nb).blocks.get(o, 0) >= FRINGE_BLOCKS:
                    fringe.add(nb)
        all_keys = cluster | fringe
        own_claim = {k for k in all_keys if owners.claimed.get(enc(*k)) == o}
        if owners.status.get(o) in CLAIMED_STATUSES:
            continue
        touching = bool(own_claim) or any(owners.claimed.get(enc(*nb)) == o for k in all_keys for nb in neighbours8(*k))
        chunks, refused, counts, chunk_markers = [], {}, {}, {}
        for k in sorted(all_keys - own_claim):
            e = enc(*k)
            c = chunk(k)
            counts[e] = c.blocks.get(o, 0)
            chunk_markers[e] = sum((c.markers.get(o) or {}).values())
            who = [o, *(f"placer:{u}" for u in c.placers.get(o) or {})]
            if any((w, e) in open_chunks for w in who):
                continue
            was = [denied[(w, e)] for w in who if (w, e) in denied]
            if was:
                was_blocks, was_markers = max(b for b, _ in was), max(m for _, m in was)
                if counts[e] < was_blocks + DENIED_GROWTH and chunk_markers[e] <= was_markers:
                    continue
            taken = owners.claimed.get(e)
            if taken and taken != o:
                refused[e] = "taken"
            elif any(n >= FOREIGN_BLOCKS for other, n in c.blocks.items() if other != o):
                refused[e] = "foreign-blocks"
            elif owners.near_region(*k):
                refused[e] = "near-region"
            else:
                chunks.append(e)
        if not chunks:
            continue
        blocks = sum(chunk(k).blocks.get(o, 0) for k in all_keys)
        markers, beds, placers, pts, marked = {}, 0, {}, [], []
        for k in all_keys:
            c = chunk(k)
            for name, n in (c.markers.get(o) or {}).items():
                markers[name] = markers.get(name, 0) + n
            beds += c.beds.get(o, 0)
            for u, n in (c.placers.get(o) or {}).items():
                placers[u] = placers.get(u, 0) + n
            pts += c.points.get(o, [])
            marked += c.materials.get(o, [])
        n_markers = sum(markers.values())
        if not n_markers and not building_shape(pts):
            continue  # a pillar, a bridge or a path
        score = min(1.0, blocks / 50 + 0.6 * min(n_markers, 5) / 5 + 0.4 * (beds > 0))
        center = [round(sum(p[i] for p in pts) / len(pts)) for i in range(3)] if pts else [0, 0, 0]
        ys = [p[1] for p in pts] or [0]
        world = key0[0]
        claimed_owner = owners.status.get(o) == "CLAIMED"
        kind = "expansion" if claimed_owner and touching else "base"
        ident = hashlib.sha1(f"{o}|{'|'.join(chunks)}|{now_ms}".encode()).hexdigest()[:12]
        out.append({
            "id": ident, "kind": kind, "status": "pending", "world": world, "owner": o,
            "ownerName": owners.names.get(o, ""), "claimed": claimed_owner,
            "placers": [u for u, _ in sorted(placers.items(), key=lambda t: -t[1])],
            "chunks": chunks, "refused": refused, "counts": counts, "chunkMarkers": chunk_markers,
            "countsV": COUNTS_VERSION, "blocks": blocks, "markers": markers,
            "beds": beds, "score": round(score, 3), "center": center, "yRange": [min(ys), max(ys)],
            "footprint": len({(p[0], p[2]) for p in pts}), "tp": tp_point(pts, marked, center), "created": now_ms,
            "ai": "",
        })
    out.sort(key=lambda d: -d["score"])
    return out


# ---------------------------------------------------------------------------------------------------- model line

AI_OPTIONS = {
    "base": "a home or base: a bed, storage, furnaces, walls and a roof",
    "farm": "a farm or a machine: crops, redstone, animal pens",
    "path": "a bridge, path, pillar or tower to get somewhere",
    "trap": "a trap or grief: blocks around another player's build or a hole",
    "build": "a decoration or a build without storage",
}
AI_LINES = {
    "base": "Looks like a base",
    "farm": "Probably a farm or machine",
    "path": "Probably a bridge, path or pillar",
    "trap": "Might be a trap or grief, check it",
    "build": "A build without storage",
}


def findings(det: dict) -> str:
    m = ", ".join(f"{n} {k.lower().replace('_', ' ')}" for k, n in sorted(det["markers"].items())) or "no markers"
    return (f"A Minecraft survival player (or team) placed {det['blocks']} blocks that still stand in "
            f"{len(det['chunks']) + len(det['refused'])} chunks of the {det['world']}. Markers: {m}. "
            f"The blocks cover {det['footprint']} columns and go from height {det['yRange'][0]} to {det['yRange'][1]}. "
            f"{len(det['placers'])} player(s) placed them. Chunks with blocks of other teams: "
            f"{sum(1 for r in det['refused'].values() if r == 'foreign-blocks')}.")


def ai_line(decide, det: dict) -> str:
    """One line of model advice for staff; empty when the model fails. decide(state, questions, priority)."""
    try:
        probs = decide(findings(det), {"kind": {"type": "choice", "instructions":
                                                "What did the player most likely build here?",
                                                "criteria": AI_OPTIONS}}, "low")["kind"]
        best = max(probs, key=probs.get)
        return f"{AI_LINES.get(best, best)} ({round(probs[best] * 100)}%)"
    except Exception:
        return ""
