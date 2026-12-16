"""DbsdwClaims: find bases (and expansions of claimed bases) in the CoreProtect placements index.

A chunk is part of a base of an owner (a BetterTeams team, or a player without a team) when that owner has at least
12 surviving placed blocks in it, or a marker (chest, bed, furnace, door...) plus 6 blocks; two neighbouring chunks
with 6+ blocks each together also count (a base on a chunk border). Neighbouring base chunks (8-neighbours) form one
detection; chunks next to it with 3+ blocks of the owner come along. Touching clusters of different owners are one
detection with every owner (owner 2026-12-16), and their blocks are not foreign to each other; neither are the
blocks of an owner whose open base touches it. Deliberately low: the owner rather has a 10x10
hut proposed than a whole build left unprotected; staff filter.

Only players who did not claim are detected (owner 2026-12-13): a confirmed base is protected against claimed
players. Claimed teams claim their chunks themselves and are never detected.

A base has storage: a chest, trapped chest, barrel or shulker box of the owner in its chunks. Staff decisions of
2026-12-15 taught this: of 33 bases staff decided on the map, 7 of the 8 with storage were confirmed and 24 of the 25
without were denied (pillars, paths, bridges, huts with only a bed or a crafting table, big builds with nothing to
lose). The one confirmed without storage was a loose piece of a storage base next door, which the store now merges.
Water, lava, portals and fire never count (coreprotect.NOT_BUILDING).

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
STORAGE = {"CHEST", "TRAPPED_CHEST", "BARREL", "SHULKER_BOX"}  # marker names (marker_name)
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


def owners_of(det: dict) -> list:
    """Every owner of a detection: a merged base can have several (teams or players whose bases touched)."""
    return list(det.get("owners") or [det["owner"]])


def det_chunks(d: dict) -> list:
    """The chunks a detection protects: what was offered once confirmed, else what was found plus what staff
    added."""
    if d.get("status") == "confirmed" and d.get("offered"):
        return list(d["offered"])
    return list(dict.fromkeys(list(d.get("chunks") or []) + list(d.get("added") or [])))


def touching_groups(items) -> list:
    """Groups of (tag, {chunk (world, cx, cz)}) whose chunks overlap or touch (8-neighbours), in input order."""
    items = list(items)
    parent = list(range(len(items)))

    def root(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i

    near = {}
    for i, (_, keys) in enumerate(items):
        for k in keys:
            near.setdefault(k, set()).add(i)
    for i, (_, keys) in enumerate(items):
        for k in keys:
            for nb in [k, *neighbours8(*k)]:
                for j in near.get(nb, ()):
                    a, b = root(i), root(j)
                    if a != b:
                        parent[max(a, b)] = min(a, b)
    groups = {}
    for i, it in enumerate(items):
        groups.setdefault(root(i), []).append(it)
    return [groups[r] for r in sorted(groups)]


def _summary(chunks, os_) -> dict:
    """Blocks, markers, placers, centre, height range, footprint and teleport spot of these owners in these chunks."""
    blocks, markers, beds, placers, pts, marked = 0, {}, 0, {}, [], []
    for c in chunks:
        for o in os_:
            blocks += c.blocks.get(o, 0)
            for name, n in (c.markers.get(o) or {}).items():
                markers[name] = markers.get(name, 0) + n
            beds += c.beds.get(o, 0)
            for u, n in (c.placers.get(o) or {}).items():
                placers[u] = placers.get(u, 0) + n
            pts += c.points.get(o, [])
            marked += c.materials.get(o, [])
    n_markers = sum(markers.values())
    score = min(1.0, blocks / 50 + 0.6 * min(n_markers, 5) / 5 + 0.4 * (beds > 0))
    center = [round(sum(p[i] for p in pts) / len(pts)) for i in range(3)] if pts else [0, 0, 0]
    ys = [p[1] for p in pts] or [0]
    return {"placers": [u for u, _ in sorted(placers.items(), key=lambda t: -t[1])], "blocks": blocks,
            "markers": markers, "beds": beds, "score": round(score, 3), "center": center, "yRange": [min(ys), max(ys)],
            "footprint": len({(p[0], p[2]) for p in pts}), "tp": tp_point(pts, marked, center)}


def summarize(placements, state: dict, det: dict) -> dict:
    """The summary fields of a detection counted again from the index, over all its chunks and owners (a merge
    must not add up overlapping chunks twice)."""
    owners = Owners(state)
    keys = set(det.get("chunks") or []) | set(det.get("added") or []) | set(det.get("offered") or []) | \
        set(det.get("refused") or {})
    os_ = owners_of(det)
    info = _summary([_count(placements.entries(*dec(k)), owners) for k in sorted(keys)], os_)
    info["placers"] = list(dict.fromkeys([*info["placers"], *(det.get("placers") or [])]))
    return info


def marker_name(material: str) -> str:
    """A marker's short name: every bed is BED, every door DOOR, every shulker box SHULKER_BOX."""
    return "BED" if material.endswith("_BED") else "DOOR" if material.endswith("_DOOR") else \
        "SHULKER_BOX" if material.endswith("SHULKER_BOX") else material


def recount(placements, state: dict, det: dict) -> tuple:
    """The owner's blocks and markers now, per chunk of a stored detection: ({chunk: blocks}, {chunk: markers})."""
    owners = Owners(state)
    os_ = owners_of(det)
    counts, markers = {}, {}
    for e in sorted(set(det.get("counts") or {}) | set(det.get("chunks") or []) | set(det.get("added") or [])):
        c = _count(placements.entries(*dec(e)), owners)
        counts[e] = sum(c.blocks.get(o, 0) for o in os_)
        markers[e] = sum(sum((c.markers.get(o) or {}).values()) for o in os_)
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
    open_owners = []  # (world, {chunk (world, cx, cz)}, {owner ids}) of pending/confirmed detections
    denied = {}  # (owner or "placer:<uuid>", chunk key) -> (blocks, markers) when denied/declined
    for d in detections:
        st = d.get("status")
        who = [*owners_of(d), *(f"placer:{u}" for u in d.get("placers") or [])]
        if st in OPEN_STATUSES:
            mine = det_chunks(d)
            for k in mine:
                for w in who:
                    open_chunks[(w, k)] = d["id"]
            open_owners.append((d.get("world"), {dec(k) for k in mine}, set(owners_of(d))))
        elif st in ("denied", "declined"):
            for k in set(d.get("chunks") or []) | set(d.get("added") or []):
                n = (d.get("counts") or {}).get(k, 0)
                # older detections have no markers per chunk: take all of the detection's markers
                m = (d.get("chunkMarkers") or {}).get(k, sum((d.get("markers") or {}).values()))
                for w in who:
                    was = denied.get((w, k), (0, 0))
                    denied[(w, k)] = (max(was[0], n), max(was[1], m))
        # growth staff denied on a protected base: the same rule as a denied base for those chunks
        for k, (n, m) in (d.get("deniedChunks") or {}).items():
            for w in who:
                was = denied.get((w, k), (0, 0))
                denied[(w, k)] = (max(was[0], n), max(was[1], m))

    # the base chunks of each owner, connected, with the fringe around them
    clusters = []  # (owner, {chunk keys})
    done = set()
    for seed in sorted(seeds):
        if seed in done:
            continue
        key0, o = seed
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
        if owners.status.get(o) in CLAIMED_STATUSES:
            continue
        fringe = set()
        for k in cluster:
            for nb in neighbours8(*k):
                if nb not in cluster and chunk(nb).blocks.get(o, 0) >= FRINGE_BLOCKS:
                    fringe.add(nb)
        clusters.append((o, cluster | fringe))

    out = []
    # one base per group of touching clusters, whoever built them (owner 2026-12-16: bases of several teams or
    # players with touching chunks are one base)
    for group in touching_groups(clusters):
        all_keys = set().union(*(keys for _, keys in group))
        totals = {}
        for o, _ in group:
            totals[o] = sum(chunk(k).blocks.get(o, 0) for k in all_keys)
        os_ = sorted(totals, key=lambda o: (-totals[o], o))  # the owner with the most blocks first
        o = os_[0]
        # blocks of owners whose open base touches this one are no foreign blocks either: they merge with it
        mates = set(os_)
        for world, keys, others in open_owners:
            if any(k[0] == world and (k in keys or any(nb in keys for nb in neighbours8(*k))) for k in all_keys):
                mates |= others
        own_claim = {k for k in all_keys if owners.claimed.get(enc(*k)) in mates}
        touching = bool(own_claim) or any(owners.claimed.get(enc(*nb)) in mates for k in all_keys for nb in neighbours8(*k))
        chunks, refused, counts, chunk_markers = [], {}, {}, {}
        for k in sorted(all_keys - own_claim):
            e = enc(*k)
            c = chunk(k)
            counts[e] = sum(c.blocks.get(x, 0) for x in os_)
            chunk_markers[e] = sum(sum((c.markers.get(x) or {}).values()) for x in os_)
            who = [*os_, *(f"placer:{u}" for x in os_ for u in c.placers.get(x) or {})]
            if any((w, e) in open_chunks for w in who):
                continue
            was = [denied[(w, e)] for w in who if (w, e) in denied]
            if was:
                was_blocks, was_markers = max(b for b, _ in was), max(m for _, m in was)
                if counts[e] < was_blocks + DENIED_GROWTH and chunk_markers[e] <= was_markers:
                    continue
            taken = owners.claimed.get(e)
            if taken and taken not in mates:
                refused[e] = "taken"
            elif any(n >= FOREIGN_BLOCKS for other, n in c.blocks.items() if other not in mates):
                refused[e] = "foreign-blocks"
            elif owners.near_region(*k):
                refused[e] = "near-region"
            else:
                chunks.append(e)
        if not chunks:
            continue
        info = _summary([chunk(k) for k in all_keys], os_)
        if not STORAGE & set(info["markers"]):
            continue  # nothing stored: staff deny these (see the module docstring)
        world = min(all_keys)[0]
        claimed_owner = owners.status.get(o) == "CLAIMED"
        kind = "expansion" if claimed_owner and touching else "base"
        ident = hashlib.sha1(f"{o}|{'|'.join(chunks)}|{now_ms}".encode()).hexdigest()[:12]
        out.append({
            "id": ident, "kind": kind, "status": "pending", "world": world, "owner": o, "owners": os_,
            "ownerName": owners.names.get(o, ""), "ownerNames": {x: owners.names[x] for x in os_ if x in owners.names},
            "claimed": claimed_owner, "chunks": chunks, "refused": refused, "counts": counts,
            "chunkMarkers": chunk_markers, "countsV": COUNTS_VERSION, **info, "created": now_ms, "ai": "",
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
