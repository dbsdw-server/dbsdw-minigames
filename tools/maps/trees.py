"""Tree library: natural trees that stand on the ground and never grow into each other or a building.

Every tree is first drawn into a small local shape, then checked against the canvas, and only then
painted. A tree is refused (plant() returns False) when:
  - its trunk would not stand on soil (or on a solid block, for planters: on_built=True),
  - any of its blocks would leave the canvas, or cross the centre line of an arena that is going to be
    rotated (c.will_rotate = True), which would cut it in half,
  - a log of it would be within 2 blocks of another tree's log, or its trunk would run through
    anything (leaves of another tree included),
  - its crown would push into a building (a few leaves touching a wall are trimmed instead).
A refused tree is tried once more at a smaller size. Leaves never overwrite anything.

Kinds: oak, birch, spruce, pine, dark_oak, pale_oak, cherry, mangrove, jungle, acacia, dead, bush.
Use plant(c, kind, x, z) for a single tree and scatter() for a wood. parts.oak/spruce/birch/bush
call into here, so old map code gets the same checks.

Rules for a tree that looks right (see .claude/skills/build-trees/SKILL.md):
  - every leaf within 4 blocks of a log, so no crown floats away from its tree
  - trunks go into the crown (never stop under it) and branches leave the trunk going up and out
  - the crown is wider than tall for broadleaf, a cone for conifers; ragged edges, never a sphere
  - no two trunks closer than their crowns allow; dense at the border, sparse inside
"""
from __future__ import annotations

import math

from mcbuild import Canvas, h3, parse

LEAF = "[persistent=true]"
SOIL = {"grass_block", "dirt", "coarse_dirt", "rooted_dirt", "podzol", "mycelium", "mud", "moss_block",
        "pale_moss_block", "farmland", "muddy_mangrove_roots", "sand", "red_sand", "gravel", "clay",
        "packed_mud", "dirt_path"}
REPLACEABLE = ("short_grass", "tall_grass", "fern", "large_fern", "dandelion", "poppy", "daisy", "tulip",
               "allium", "orchid", "bluet", "cornflower", "lily_of_the_valley", "petals", "leaf_litter",
               "dry_grass", "bush", "wildflowers", "snow", "dead_bush", "moss_carpet")
BUILT = ("planks", "brick", "polished", "smooth_", "cut_", "chiseled", "glass", "wool", "concrete",
         "stairs", "slab", "fence", "wall", "door", "trapdoor", "tiles", "quartz", "copper", "iron",
         "barrel", "bookshelf", "hay_block", "stripped", "lantern", "torch", "sign", "banner",
         "scaffolding", "ladder", "chain", "terracotta", "cobblestone", "stone_bricks", "barrier")


def _name(s):
    return parse(s)[0] if s else "air"


def _is_log(n):
    return n.endswith(("_log", "_wood", "_stem")) and not n.startswith("stripped_") and n != "mushroom_stem"


def _built(n):
    return any(k in n for k in BUILT) and not n.endswith("_leaves")


def ground_y(c: Canvas, x, z):
    """Highest block that a tree can stand on: skips leaves, logs, plants and other decorations."""
    y = c.sy - 1
    while y >= 0:
        s = c.b.get((x, y, z))
        if s:
            n = _name(s)
            if not (n.endswith("_leaves") or _is_log(n) or any(k in n for k in REPLACEABLE)):
                return y
        y -= 1
    return -1


# --------------------------------------------------------------------------- shape helpers

class Shape:
    def __init__(self, seed):
        self.seed = seed
        self.logs: dict[tuple, str] = {}
        self.leaves: dict[tuple, str] = {}
        self.extra: dict[tuple, str] = {}   # hanging moss, petals: only placed where there is room

    def log(self, x, y, z, wood, axis="y"):
        name = wood if wood.endswith(("_log", "_wood", "_stem")) else f"{wood}_log"
        self.logs[(x, y, z)] = f"{name}[axis={axis}]"
        self.leaves.pop((x, y, z), None)

    def limb(self, a, b, wood):
        """A log line from a to b. Each step is face-connected (no blocks joined only at an edge or
        corner); a block's axis follows the direction it was reached in."""
        (x1, y1, z1), (x2, y2, z2) = a, b
        n = max(abs(x2 - x1), abs(y2 - y1), abs(z2 - z1), 1)
        prev = (x1, y1, z1)
        if prev not in self.logs:
            self.log(*prev, wood)
        for i in range(1, n + 1):
            t = i / n
            p = (round(x1 + (x2 - x1) * t), round(y1 + (y2 - y1) * t), round(z1 + (z2 - z1) * t))
            cur = list(prev)
            for k, axis in ((0, "x"), (2, "z"), (1, "y")):   # sideways first, then up
                if p[k] != cur[k]:
                    cur[k] = p[k]
                    q = tuple(cur)
                    if q not in self.logs:
                        self.log(*q, wood, axis)
            prev = p
        return prev

    def crown(self, cx, cy, cz, rx, ry, rz, leaf, rough=0.35, salt=0, flat_bottom=None):
        for x in range(math.floor(cx - rx - 1), math.ceil(cx + rx + 2)):
            for y in range(math.floor(cy - ry - 1), math.ceil(cy + ry + 2)):
                if flat_bottom is not None and y < flat_bottom:
                    continue
                for z in range(math.floor(cz - rz - 1), math.ceil(cz + rz + 2)):
                    d = ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2 + ((z - cz) / rz) ** 2
                    if d <= 1 + (h3(x, y + salt, z, self.seed) - 0.5) * 2 * rough and (x, y, z) not in self.logs:
                        self.leaves[(x, y, z)] = leaf

    def dome(self, cx, base, cz, r, tall, leaf, rough=0.9, salt=0, under=1):
        """A rounded crown: widest a third of the way up, narrowing to a round top, with a smaller
        layer underneath and a ragged edge. base = lowest full layer, tall = layers above it."""
        widest = base + tall * 0.3
        top = base + tall
        for y in range(base - under, top + 1):
            if y < base:
                rr = r * 0.62
            elif y <= widest:
                rr = r * (0.82 + 0.18 * (y - base) / max(0.5, widest - base))
            else:
                t = (y - widest) / (top - widest + 0.6)
                rr = r * math.sqrt(max(0.0, 1 - t * t))
            if rr < 0.5:
                rr = 0.5
            ri = math.ceil(rr + 1)
            for x in range(math.floor(cx) - ri, math.ceil(cx) + ri + 1):
                for z in range(math.floor(cz) - ri, math.ceil(cz) + ri + 1):
                    d = math.hypot(x - cx, z - cz)
                    if d <= rr + (h3(x, y + salt, z, self.seed) - 0.5) * 2 * rough * min(1.0, rr / 2) \
                            and (x, y, z) not in self.logs:
                        self.leaves[(x, y, z)] = leaf
        # a few clumps poking out of the top so no two crowns end the same way
        for i in range(2):
            ox = round((h3(i, salt, 1, self.seed) - 0.5) * r)
            oz = round((h3(i, salt, 2, self.seed) - 0.5) * r)
            y = top
            while (round(cx) + ox, y, round(cz) + oz) in self.leaves:
                y += 1
            if (round(cx) + ox, y - 1, round(cz) + oz) in self.leaves and h3(i, salt, 3, self.seed) > 0.35:
                self.leaves[(round(cx) + ox, y, round(cz) + oz)] = leaf

    def tidy(self, reach=4):
        """Drop leaves farther than `reach` (through leaves) from a log, and lone leaves with at most one
        neighbour, so the crown has no floating crumbs."""
        from collections import deque
        self.leaves = {p: s for p, s in self.leaves.items() if p not in self.logs}
        dist = {p: 0 for p in self.logs}
        q = deque(self.logs)
        while q:
            x, y, z = q.popleft()
            d = dist[(x, y, z)]
            if d >= reach:
                continue
            for n in ((x + 1, y, z), (x - 1, y, z), (x, y + 1, z), (x, y - 1, z), (x, y, z + 1), (x, y, z - 1)):
                if n in self.leaves and n not in dist:
                    dist[n] = d + 1
                    q.append(n)
        self.leaves = {p: s for p, s in self.leaves.items() if p in dist}
        for _ in range(2):
            lone = [p for p in self.leaves if sum(
                (p[0] + a, p[1] + b, p[2] + c) in self.leaves or (p[0] + a, p[1] + b, p[2] + c) in self.logs
                for a, b, c in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1))) <= 1]
            for p in lone:
                self.leaves.pop(p, None)
        # no bare log ends sticking out of the crown: cap them with a leaf
        cap = next(iter(self.leaves.values()), None)
        if cap:
            for (x, y, z) in list(self.logs):
                if (x, y + 1, z) not in self.logs and (x, y + 1, z) not in self.leaves and y > 1:
                    self.leaves[(x, y + 1, z)] = cap


def _leaf(kind):
    return f"{kind}_leaves{LEAF}"


def _r(seed, k, lo, hi):
    return lo + (hi - lo) * h3(seed, k, seed * 7 + k, 991)


def _dir(seed, k):
    a = h3(seed, k, 3, 17) * math.tau
    return math.cos(a), math.sin(a)


# --------------------------------------------------------------------------- tree kinds
# Each returns a Shape with the trunk base at (0, 0, 0) = the first block above the ground.

def _oak(seed, size, wood="oak", leaf_kind="oak", mix="azalea"):
    s = Shape(seed)
    h = round(_r(seed, 1, 4, 6) * size)
    r = _r(seed, 2, 2.6, 3.3) * size
    tall = max(3, round(r * 1.25))
    for y in range(h + tall - 1):
        s.log(0, y, 0, wood)          # the trunk runs up inside the crown
    leaf = _leaf(leaf_kind)
    alt = _leaf(mix) if mix else leaf
    s.dome(0, h, 0, r, tall, leaf, salt=1)
    nb = 2 + (h3(seed, 3, 0, 5) > 0.55)
    for i in range(nb):
        dx, dz = _dir(seed, 10 + i)
        ln = r * 0.95
        tip = s.limb((0, h - 1 + (i % 2), 0), (round(dx * ln), h + 1 + (i % 2) + round(ln * 0.4), round(dz * ln)), wood)
        rr = r * 0.62
        s.dome(tip[0], tip[1] - 1, tip[2], rr, max(2, round(rr * 1.2)), leaf, salt=20 + i)
    for p in list(s.leaves):
        if h3(*p, seed + 77) < 0.14:
            s.leaves[p] = alt
    s.tidy(4)
    return s


def _birch(seed, size):
    s = Shape(seed)
    h = round(_r(seed, 1, 5, 7) * size)
    tall = round(_r(seed, 2, 4, 5.5) * size)
    for y in range(h + tall):
        s.log(0, y, 0, "birch")
    leaf = _leaf("birch")
    s.dome(0, h, 0, 2.0 * size, tall, leaf, rough=0.8, salt=3)
    dx, dz = _dir(seed, 4)
    if h3(seed, 5, 0, 1) > 0.4:
        s.limb((0, h, 0), (round(dx * 1.6), h + 1, round(dz * 1.6)), "birch")
    s.tidy(3)
    return s


def _spruce(seed, size, tall=False):
    s = Shape(seed)
    h = round(_r(seed, 1, 9, 13) * size * (1.25 if tall else 1))
    for y in range(h):
        s.log(0, y, 0, "spruce")
    leaf = _leaf("spruce")
    bare = round(h * (0.55 if tall else 0.22))
    rmax = (2.0 if tall else 3.1) * size
    for y in range(bare, h + 1):
        t = (y - bare) / max(1, h - bare)
        r = (1 - t) * rmax + 0.6
        if (y - bare) % 2 == 1:
            r *= 0.62
        ri = math.ceil(r)
        for x in range(-ri, ri + 1):
            for z in range(-ri, ri + 1):
                if x * x + z * z <= r * r + 0.4 and h3(x, y, z, seed) > 0.1 and (x, y, z) not in s.logs:
                    s.leaves[(x, y, z)] = leaf
    s.leaves[(0, h, 0)] = leaf
    s.leaves[(0, h + 1, 0)] = leaf
    s.tidy(4)
    return s


def _dark_oak(seed, size, wood="dark_oak", leaf_kind="dark_oak", moss=False):
    s = Shape(seed)
    h = round(_r(seed, 1, 6, 8) * size)
    for y in range(h + 1):
        for x in (0, 1):
            for z in (0, 1):
                s.log(x, y, z, wood)
    # roots: a few corner logs flare out at the base
    for i, (x, z, dx, dz) in enumerate(((0, 0, -1, 0), (1, 1, 1, 0), (0, 1, 0, 1), (1, 0, 0, -1))):
        if h3(seed, i, 9, 2) > 0.45:
            s.log(x + dx, 0, z + dz, wood, "x" if dx else "z")
    leaf = _leaf(leaf_kind)
    r = _r(seed, 2, 3.6, 4.6) * size
    tips = [(0.5, h + 1, 0.5)]
    for i in range(4):
        dx, dz = _dir(seed, 20 + i)
        ln = r * 0.75
        tip = (round(0.5 + dx * ln), h + round(ln * 0.3), round(0.5 + dz * ln))
        s.limb((round(0.5 + dx), h - 2, round(0.5 + dz)), tip, wood)
        tips.append(tip)
    s.dome(0.5, h, 0.5, r, max(3, round(r * 0.8)), leaf, salt=2)
    for i, (tx, ty, tz) in enumerate(tips[1:]):
        s.dome(tx, ty, tz, r * 0.5, 2, leaf, salt=10 + i * 7)
    for y in range(h + 1, h + 3):
        for x in (0, 1):
            for z in (0, 1):
                s.log(x, y, z, wood)
    s.tidy(4)
    if moss:
        for (x, y, z) in list(s.leaves):
            if (x, y - 1, z) not in s.leaves and (x, y - 1, z) not in s.logs and h3(x, y, z, seed + 5) < 0.18:
                s.extra[(x, y - 1, z)] = "pale_hanging_moss[tip=true]"
    return s


def _cherry(seed, size):
    s = Shape(seed)
    h = round(_r(seed, 1, 3.5, 5) * size)
    for y in range(h + 1):
        s.log(0, y, 0, "cherry")
    leaf = _leaf("cherry")
    n = 2 + (h3(seed, 2, 0, 1) > 0.5)
    for i in range(n):
        a = (i / n + h3(seed, 3, 0, 1) * 0.3) * math.tau
        dx, dz = math.cos(a), math.sin(a)
        ln = _r(seed, 30 + i, 2.5, 3.6) * size
        tip = (round(dx * ln), h + round(ln * 0.8), round(dz * ln))
        s.limb((0, h, 0), tip, "cherry")
        rr = 2.9 * size
        s.dome(tip[0], tip[1], tip[2], rr, 3, leaf, salt=i * 5)
        # drooping edge
        for (x, y, z) in list(s.leaves):
            if y == tip[1] - 1 and (x - tip[0]) ** 2 + (z - tip[2]) ** 2 > (rr - 0.8) ** 2 and h3(x, y, z, seed) < 0.5:
                s.leaves[(x, y - 1, z)] = leaf
    s.tidy(4)
    return s


def _mangrove(seed, size):
    s = Shape(seed)
    lift = 2
    h = round(_r(seed, 1, 5, 7) * size)
    for y in range(lift, lift + h + 1):
        s.log(0, y, 0, "mangrove")
    root = "mangrove_roots[waterlogged=false]"
    for y in range(lift):
        s.logs[(0, y, 0)] = root
    dirs = [(2, 0), (-2, 0), (0, 2), (0, -2)]
    skip = int(h3(seed, 4, 0, 1) * 4)
    for i, (dx, dz) in enumerate(dirs):
        if i == skip and h3(seed, 5, 0, 1) > 0.4:
            continue
        for p in ((dx // 2, lift - 1, dz // 2), (dx, lift - 1, dz), (dx, 0, dz)):
            s.logs[p] = root
    leaf = _leaf("mangrove")
    r = _r(seed, 2, 2.6, 3.4) * size
    s.dome(0, lift + h - 1, 0, r, max(3, round(r)), leaf, salt=4)
    for i in range(2):
        dx, dz = _dir(seed, 40 + i)
        tip = s.limb((0, lift + h - 2, 0), (round(dx * r * 0.8), lift + h, round(dz * r * 0.8)), "mangrove")
        s.dome(tip[0], tip[1] - 1, tip[2], r * 0.6, 2, leaf, salt=30 + i * 3)
    s.tidy(4)
    for (x, y, z) in list(s.leaves):
        if (x, y - 1, z) not in s.leaves and h3(x, y, z, seed + 9) < 0.08:
            s.extra[(x, y - 1, z)] = "mangrove_propagule[hanging=true,age=4,stage=0]"
    return s


def _jungle(seed, size):
    s = _oak(seed, size * 1.25, wood="jungle", leaf_kind="jungle", mix=None)
    return s


def _acacia(seed, size):
    s = Shape(seed)
    h = round(_r(seed, 1, 3, 4) * size)
    for y in range(h):
        s.log(0, y, 0, "acacia")
    leaf = _leaf("acacia")
    for i in range(2):
        dx, dz = _dir(seed, 50 + i * 3)
        tip = s.limb((0, h - 1, 0), (round(dx * 3 * size), h + 2, round(dz * 3 * size)), "acacia")
        s.crown(tip[0], tip[1] + 1, tip[2], 2.8 * size, 0.9, 2.8 * size, leaf, rough=0.25, salt=i,
                flat_bottom=tip[1] + 1)
    s.tidy(4)
    return s


def _dead(seed, size):
    """A dead snag: bare trunk, a broken top and two short stubs."""
    s = Shape(seed)
    h = round(_r(seed, 1, 4, 6.5) * size)
    wood = "spruce" if h3(seed, 2, 0, 1) > 0.5 else "oak"
    for y in range(h):
        s.log(0, y, 0, wood)
    for i in range(2):
        dx, dz = [(1, 0), (-1, 0), (0, 1), (0, -1)][int(h3(seed, 60 + i, 0, 1) * 4)]
        y = h - 2 - i * 2
        if y > 1:
            s.log(dx, y, dz, wood, "x" if dx else "z")
            if h3(seed, 70 + i, 0, 1) > 0.5:
                s.log(dx, y + 1, dz, wood)
    return s


def _bush(seed, size, leaf_kind="oak"):
    s = Shape(seed)
    s.log(0, 0, 0, leaf_kind if leaf_kind in ("oak", "spruce", "birch", "dark_oak") else "oak")
    r = 1.7 * size
    leaf = _leaf(leaf_kind)
    s.dome(0, 0, 0, r, 2, leaf, under=0, salt=5)
    for p in list(s.leaves):
        if h3(*p, seed + 3) < 0.25:
            s.leaves[p] = _leaf("azalea")
    s.tidy(3)
    return s


KINDS = {
    "oak": lambda sd, sz: _oak(sd, sz),
    "birch": _birch,
    "spruce": lambda sd, sz: _spruce(sd, sz),
    "pine": lambda sd, sz: _spruce(sd, sz, tall=True),
    "dark_oak": lambda sd, sz: _dark_oak(sd, sz),
    "pale_oak": lambda sd, sz: _dark_oak(sd, sz, "pale_oak", "pale_oak", moss=True),
    "cherry": _cherry,
    "mangrove": _mangrove,
    "jungle": _jungle,
    "acacia": _acacia,
    "dead": _dead,
    "bush": _bush,
}


# --------------------------------------------------------------------------- placing

def _fits(c: Canvas, shape: Shape, x0, y0, z0, sink=False):
    """None when the shape cannot go here; otherwise the set of leaf cells to skip (occupied or trimmed).
    sink: logs and roots may replace soil and water anywhere (custom trees with prop roots)."""
    half = c.sx // 2
    rot = getattr(c, "will_rotate", False)
    cells = list(shape.logs) + list(shape.leaves)
    for (a, b, d) in cells:
        x, y, z = x0 + a, y0 + b, z0 + d
        if not c.inside(x, y, z) or (rot and x >= half) or x <= 0 or z <= 0 or x >= c.sx - 1 or z >= c.sz - 1:
            return None
    for (a, b, d) in shape.logs:
        x, y, z = x0 + a, y0 + b, z0 + d
        here = c.b.get((x, y, z))
        if here and not any(k in _name(here) for k in REPLACEABLE):
            # roots may sink into the ground
            if (b <= 0 or sink) and (_name(here) in SOIL or (sink and _name(here) == "water")):
                continue
            return None
        for dx in (-2, -1, 0, 1, 2):
            for dy in (-2, -1, 0, 1, 2):
                for dz in (-2, -1, 0, 1, 2):
                    n = c.b.get((x + dx, y + dy, z + dz))
                    if n and _is_log(_name(n)) and (a + dx, b + dy, d + dz) not in shape.logs:
                        return None
                    if n and max(abs(dx), abs(dy), abs(dz)) == 1 and _built(_name(n)):
                        return None
    skip = set()
    touching = 0
    for (a, b, d) in shape.leaves:
        x, y, z = x0 + a, y0 + b, z0 + d
        if (x, y, z) in c.b and not any(k in _name(c.b[(x, y, z)]) for k in REPLACEABLE):
            if _is_log(_name(c.b[(x, y, z)])):
                return None   # another tree's trunk inside our crown
            skip.add((a, b, d))
            continue
        for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
            n = c.b.get((x + dx, y + dy, z + dz))
            if n:
                nn = _name(n)
                if _built(nn):
                    touching += 1
                    skip.add((a, b, d))
                    break
                if _is_log(nn) and (a + dx, b + dy, d + dz) not in shape.logs:
                    return None
    if touching > 6:
        return None
    return skip


def _resolve_y(c, x, z, y, on_built):
    g = ground_y(c, x, z)
    if y is not None:
        u = _name(c.b.get((x, y - 1, z)))
        # an explicit y counts when it stands on something real (a planter, a roof); on leaves or air
        # (a scatter that took the top of another tree) the tree goes down to the ground
        on_built = on_built or (u != "air" and not u.endswith("_leaves") and not _is_log(u)
                                and not any(k in u for k in REPLACEABLE))
    if y is None or not on_built:
        y = g + 1
    under = _name(c.b.get((x, y - 1, z)))
    if under not in SOIL and not (on_built and under != "air" and not under.endswith("_leaves")):
        return None
    return y


def place_shape(c: Canvas, shape: Shape, x: int, z: int, y: int | None = None, on_built=False) -> bool:
    """Check a ready shape against the canvas and paint it. False when it does not fit."""
    y = _resolve_y(c, x, z, y, on_built)
    if y is None:
        return False
    skip = _fits(c, shape, x, y, z)
    if skip is None:
        return False
    for (a, b, d), s in shape.logs.items():
        c.set(x + a, y + b, z + d, s)
        # trunk blocks over a dip go down to the ground
        if b == 0:
            yy = y - 1
            while yy > 0 and (x + a, yy, z + d) not in c.b:
                c.set(x + a, yy, z + d, s)
                yy -= 1
    for p, s in shape.leaves.items():
        if p not in skip and p not in shape.logs:
            c.set(x + p[0], y + p[1], z + p[2], s)
    for (a, b, d), s in shape.extra.items():
        px, py, pz = x + a, y + b, z + d
        if c.empty(px, py, pz) and c.b.get((px, py + 1, pz)):
            c.set(px, py, pz, s)
    return True


def plant(c: Canvas, kind: str, x: int, z: int, y: int | None = None, size: float = 1.0, seed: int = 0,
          on_built: bool = False) -> bool:
    """Plant one tree with its trunk at (x, z). y = the first block above the ground; None finds the
    ground (skipping leaves and plants). Returns False when it does not fit (see the module doc)."""
    make = KINDS[kind]
    sd = seed or (x * 73856093 ^ z * 19349663) & 0xFFFF
    for sz in (size, size * 0.8, size * 0.65):
        if not place_shape(c, make(sd, sz), x, z, y, on_built):
            continue
        if kind == "cherry":
            for i in range(10):
                dx, dz = round((h3(x, i, z, 5) - 0.5) * 8), round((h3(z, i, x, 6) - 0.5) * 8)
                gy = ground_y(c, x + dx, z + dz)
                if _name(c.b.get((x + dx, gy, z + dz))) in ("grass_block", "moss_block", "podzol") and \
                        c.empty(x + dx, gy + 1, z + dz):
                    c.set(x + dx, gy + 1, z + dz, f"pink_petals[facing=north,flower_amount={1 + i % 4}]")
        return True
    return False


def scatter(c: Canvas, kinds, area, spacing=6.0, density=1.0, size=(0.85, 1.15), seed=0, on_built=False):
    """Plant a wood: candidates on a jittered grid (spacing apart), kept where area(x, z) is true and
    the noise says so (density 0..1 or a function of x, z). kinds = [(kind, weight), ...].
    Returns the number planted."""
    total = sum(w for _, w in kinds)
    n = 0
    step = max(2, int(spacing))
    for gx in range(0, c.sx, step):
        for gz in range(0, c.sz, step):
            x = gx + int(h3(gx, 1, gz, seed) * step)
            z = gz + int(h3(gx, 2, gz, seed) * step)
            if not (0 < x < c.sx - 1 and 0 < z < c.sz - 1) or not area(x, z):
                continue
            dens = density(x, z) if callable(density) else density
            if h3(x, 3, z, seed) > dens:
                continue
            pick = h3(x, 4, z, seed) * total
            for k, w in kinds:
                pick -= w
                if pick <= 0:
                    break
            sz = size[0] + (size[1] - size[0]) * h3(x, 5, z, seed)
            if plant(c, k, x, z, size=sz, seed=(x * 31 + z * 17 + seed) & 0xFFFF, on_built=on_built):
                n += 1
    return n


def guard(c: Canvas, fn, *args, **kw) -> bool:
    """Run a map's own tree function (fn(c, ...)) on a scratch layer, check what it drew like a library
    tree (no overlap with other trees or buildings, inside the canvas and the west half), and paint it
    only when it fits. Returns False when the tree was refused."""
    from collections import ChainMap

    layer = Canvas(c.sx, c.sy, c.sz, c.seed)
    layer.b = ChainMap({}, c.b)
    layer.will_rotate = getattr(c, "will_rotate", False)
    fn(layer, *args, **kw)
    writes = layer.b.maps[0]
    if not writes:
        return False
    shape = Shape(0)
    for p, st in writes.items():
        n = _name(st)
        if _is_log(n) or "mangrove_roots" in n:
            shape.logs[p] = st
        elif n.endswith("_leaves"):
            shape.leaves[p] = st
        else:
            shape.extra[p] = st
    skip = _fits(c, shape, 0, 0, 0, sink=True)
    if skip is None:
        return False
    for p, st in writes.items():
        if p not in skip:
            c.b[p] = st
    return True
