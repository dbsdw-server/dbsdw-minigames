"""Maanwoud (Moon Forest): the opening event's big forest map, for up to 16 players per team.

A mystical forest, 240 x 180, with two halves that play the same but look different.
- The layout is shared and turned 180 degrees: paths, the brook, the giant trees with their bridges,
  the spawns and the centre temple sit at the same places for both teams, so the match is fair.
- Everything else is built per half with its own theme (`WEST`, `EAST`), its own tree species, its own
  scatter seed, and its own buildings:
    west (team 0): light timber woodland, the timber fort as base, the crooked witch's tower,
                   the druid circle (north lane), the glowing mushroom hollow and a hollow log (south);
    east (team 1): moonlit stone forest, the moon observatory as base, the ruined bell tower,
                   the standing stones with a moon dial (north), the crystal glade and a pale log (south).
- centre: the moon temple on terraces, with a gallery, a moon gate in a well and a crypt under it.
- Each base has three gates (north, middle and south lane). Players respawn in their base, or at the
  nearest safe spot along their edge when an enemy is inside it (paintball's SpawnPicker; the first
  `BASE_SPAWNS` spawns of each team are the base spawns).

All side code is written in west coordinates. `Turned(c)` is a view of the canvas that paints those
coordinates onto the east half, turned 180 degrees, so the east buildings land exactly on the rotated
spots of the west ones.
"""
from __future__ import annotations

import math
from collections import deque

import parts as P
import trees
from mcbuild import TEAM, Canvas, Grad, Pal, centre_blend, edge_dist, fbm, h3, is_solid, parse, resolve, rot180
from woudfront import poly_dist, rect_dist

WORLD = "world"
SX, SY, SZ = 240, 64, 180
G = 9                        # ground surface (top block) in local y
ORIGIN = (4000, -63, 0)
HALF = SX // 2
CX, CZ = (SX - 1) / 2, (SZ - 1) / 2
SEED = 73
MODES = ["paintball:event"]

CANVAS = Canvas(SX, SY, SZ, SEED)

DECK = G + 12                # platforms, bridges and the temple gallery
TREES = [(64, 36), (86, 64), (62, 122), (96, 148)]
# The far ends are the rotated partners of the west half's own trees.
MIRROR = [(SX - 1 - x, SZ - 1 - z) for x, z in TREES]
BRIDGES = [(TREES[0], TREES[1]), (TREES[2], TREES[3]), (TREES[0], MIRROR[3]), (TREES[3], MIRROR[0]),
           (TREES[1], (104, 78)), (TREES[2], (48, 92))]
TOWER = (48, 92)             # witch's tower (west) / bell tower (east)
HOLLOW = (56, 152, 17)       # x, z, radius of the mushroom hollow / crystal glade
DRUID = (100, 17, 9)         # druid circle / standing stones
LOG = (78, 126, 14)          # x, z, length of the hollow log (along x)
BROOK = [(34, 76), (46, 72), (58, 78), (70, 90), (74, 101), (90, 106), (102, 124)]
POND = (102, 126, 6)
BASE = (5, 62, 28, 118)      # x1, z1, x2, z2 of the base walls
GATE_N = (13, 17)            # x range of the north gate (in the wall at z1); the south gate is the same at z2
GATE_E = (88, 92)            # z range of the middle gate (in the wall at x2)
HALL = (6, 83, 14, 97)       # the longhouse / observatory hall at the back of the yard
PATHS = [
    [(14, 34), (36, 24), (58, 24), (82, 32), (102, 33), (119, 34)],
    [(14, 90), (34, 88), (46, 82), (64, 82), (80, 80), (96, 89.5)],
    [(14, 144), (34, 136), (54, 134), (76, 136), (98, 138), (119, 145)],
    [(36, 24), (30, 56), (34, 88), (30, 112), (34, 136)],
    [(82, 32), (76, 56), (80, 80), (74, 112), (76, 136)],
    [(14, 34), (15, 48), (15, 62)],          # north gate to the north lane
    [(15, 118), (15, 132), (14, 144)],       # south gate to the south lane
]
CRYPT_Z = (88, 91)           # the tunnel under the temple runs along x at these z
CRYPT_X = 84                 # where its ramp starts

# Spawns: the base spawns first (inside the yard, out of sight of every gate), then the edge spawns.
BASE_SPOTS = [(9, 70), (17, 72), (23, 79), (9, 78), (23, 101), (9, 103), (17, 108), (19, 90)]
EDGE_SPOTS = [(10, 18), (17, 27), (10, 36), (17, 45), (10, 53),
              (10, 127), (17, 135), (10, 144), (17, 153), (10, 162)]
BASE_SPAWNS = len(BASE_SPOTS)
SPAWNS = {0: [(x + 0.5, G + 1, z + 0.5) for x, z in BASE_SPOTS + EDGE_SPOTS]}
SPAWNS[1] = [(SX - p[0], p[1], SZ - p[2]) for p in SPAWNS[0]]
FLAGS = {}
YAW = {0: -90.0, 1: 90.0}
POWERUPS = []


def turned_box(x1, z1, x2, z2):
    return (SX - 1 - x2, SZ - 1 - z2, SX - 1 - x1, SZ - 1 - z1)


CLOSEUPS = {"temple": (88, 60, 152, 120), "tree": (48, 20, 100, 78), "hollow": (36, 130, 78, 174),
            "tower": (34, 76, 66, 108), "druid": (84, 2, 118, 34), "fort": (0, 56, 40, 124),
            "observatory": turned_box(0, 56, 40, 124), "bell": turned_box(34, 76, 66, 108),
            "glade": turned_box(36, 130, 78, 174), "stones": turned_box(84, 2, 118, 34),
            "east_tree": turned_box(48, 20, 100, 78)}



def turned_eye(v):
    return (SX - v[0], v[1], SZ - v[2], SX - v[3], v[4], SZ - v[5])


# First-person views (eye.py): the same spots on both sides, so the two halves can be compared.
_WEST_VIEWS = {"yard": (22.5, G + 2.6, 74.5, 8, G + 3, 92), "gate_mid": (40.5, G + 2.6, 90.5, 20, G + 3, 90),
               "wall_walk": (26.5, G + 5.6, 70.5, 60, G + 3, 92), "landmark": (66.5, G + 2.6, 108.5, 48, G + 12, 92),
               "lane_south": (30.5, G + 2.6, 140.5, 60, G + 1, 150), "lane_north": (70.5, G + 2.6, 24.5, 100, G + 3, 18)}
VIEWS = {f"west_{k}": v for k, v in _WEST_VIEWS.items()}
VIEWS.update({f"east_{k}": turned_eye(v) for k, v in _WEST_VIEWS.items()})
VIEWS["centre"] = (120.5, DECK + 2.6, 60.5, 120, G + 5, 120)

# Reachable on foot (name: x, z, y, radius); ladders do not count in the walkable check.
CHECKS = {"platform 1": (*TREES[0], DECK + 1, 7), "platform 2": (*TREES[1], DECK + 1, 7),
          "platform 3": (*TREES[2], DECK + 1, 7), "platform 4": (*TREES[3], DECK + 1, 7),
          "gallery": (104, 78, DECK + 1, 6), "tower floor 2": (TOWER[0] + 1, TOWER[1], DECK + 1, 4),
          "crypt": (110, 89, G - 5, 8), "temple top": (112, 74, G + 4, 5), "hollow": (56, 152, G - 3, 10),
          "hollow log": (LOG[0] + 6, LOG[1], G + 1, 3), "fort yard": (18, 90, G + 1, 4),
          "fort wall walk": (BASE[2] - 1, 75, G + 4, 2),
          "observatory yard": (SX - 1 - 18, SZ - 1 - 90, G + 1, 4),
          "bell tower floor 2": (SX - 1 - TOWER[0], SZ - 1 - TOWER[1], DECK + 1, 4),
          "crystal glade": (SX - 1 - 56, SZ - 1 - 152, G - 3, 10)}

GRASS = "grass_block[snowy=false]"
PODZOL = "podzol[snowy=false]"
# The temple belongs to both teams: one stone for both of its halves.
TEMPLE = [Pal(("mossy_cobblestone", 3), ("mossy_stone_bricks", 3), ("moss_block", 1), seed=6),
          Pal(("stone_bricks", 4), ("mossy_stone_bricks", 2), ("andesite", 1), ("cracked_stone_bricks", 1), seed=7),
          Pal(("stone_bricks", 5), ("polished_andesite", 2), ("diorite", 1), ("cracked_stone_bricks", 2), seed=8)]


class Theme:
    def __init__(self, **kw):
        self.__dict__.update(kw)


WEST = Theme(
    name="west", wood="spruce", post="spruce_log[axis=y]", light="shroomlight", lantern="lantern",
    bark=Pal(("spruce_wood[axis=y]", 4), ("oak_wood[axis=y]", 3), ("stripped_spruce_wood[axis=y]", 1), seed=2),
    root=Pal(("spruce_wood[axis=y]", 5), ("moss_block", 2), ("rooted_dirt", 1), seed=3, scale=2),
    canopy=Pal((P.leaves("oak"), 4), (P.leaves("azalea"), 3), (P.leaves("flowering_azalea"), 1),
               (P.leaves("birch"), 2), seed=4, scale=3),
    plank=Pal(("spruce_planks", 4), ("oak_planks", 2), ("stripped_spruce_wood[axis=x]", 1), seed=5),
    stone=TEMPLE,
    wall="mossy_stone_brick_wall", slab="mossy_stone_brick_slab[type=bottom]",
    floor=Pal((GRASS, 7), ("moss_block", 2), (PODZOL, 1), ("coarse_dirt", 1), seed=10, scale=5),
    shade=Pal((PODZOL, 4), ("moss_block", 3), ("coarse_dirt", 2), (GRASS, 2), seed=11, scale=4),
    glow=Pal(("mycelium[snowy=false]", 5), ("moss_block", 2), (PODZOL, 1), seed=12, scale=3),
    path=Pal(("dirt_path", 4), ("coarse_dirt", 3), ("gravel", 1), ("mossy_cobblestone", 1), seed=13, scale=2),
    bank=Pal(("moss_block", 3), ("gravel", 1), ("mud", 2), ("mossy_cobblestone", 1), seed=15, scale=2),
    bed=Pal(("gravel", 3), ("clay", 1), ("moss_block", 2), ("prismarine", 1), seed=14, scale=2),
    yard=Pal(("coarse_dirt", 4), ("dirt_path", 3), ("packed_mud", 2), ("gravel", 1), seed=16, scale=2),
    carpet=Pal(("moss_carpet", 3), ("fern", 2), ("short_grass", 2), seed=85),
    deco=Pal(("short_grass", 20), ("fern", 8), ("dandelion", 2), ("poppy", 2), ("oxeye_daisy", 2),
             ("azure_bluet", 1), ("wildflowers[facing=north,flower_amount=3]", 2), seed=80),
    boulder=Pal(("stone", 4), ("andesite", 3), ("cobblestone", 2), ("mossy_cobblestone", 2), ("moss_block", 1), seed=17),
    seed=0)

EAST = Theme(
    name="east", wood="dark_oak", post="dark_oak_log[axis=y]", light="pearlescent_froglight[axis=y]",
    lantern="soul_lantern",
    bark=Pal(("pale_oak_wood[axis=y]", 4), ("dark_oak_wood[axis=y]", 3), ("stripped_pale_oak_wood[axis=y]", 1), seed=2),
    root=Pal(("dark_oak_wood[axis=y]", 5), ("pale_moss_block", 2), ("muddy_mangrove_roots[axis=y]", 1), seed=3, scale=2),
    canopy=Pal((P.leaves("pale_oak"), 4), (P.leaves("cherry"), 3), (P.leaves("dark_oak"), 3), seed=4, scale=3),
    plank=Pal(("dark_oak_planks", 4), ("pale_oak_planks", 2), ("stripped_dark_oak_wood[axis=x]", 1), seed=5),
    stone=[Pal(("cobbled_deepslate", 3), ("stone_bricks", 2), ("mossy_stone_bricks", 2), ("tuff", 1), seed=26),
           Pal(("stone_bricks", 4), ("calcite", 2), ("polished_diorite", 1), ("cracked_stone_bricks", 1), seed=27),
           Pal(("calcite", 4), ("polished_diorite", 2), ("diorite", 1), seed=28)],
    wall="stone_brick_wall", slab="stone_brick_slab[type=bottom]",
    floor=Pal(("moss_block", 5), (GRASS, 3), ("pale_moss_block", 2), (PODZOL, 1), seed=20, scale=5),
    shade=Pal(("pale_moss_block", 3), (PODZOL, 3), ("moss_block", 3), ("rooted_dirt", 1), seed=21, scale=4),
    glow=Pal(("moss_block", 4), ("calcite", 2), ("pale_moss_block", 2), ("amethyst_block", 1), seed=22, scale=3),
    path=Pal(("dirt_path", 3), ("packed_mud", 2), ("mossy_stone_bricks", 1), ("gravel", 1), seed=23, scale=2),
    bank=Pal(("pale_moss_block", 2), ("gravel", 2), ("mud", 2), ("calcite", 1), seed=25, scale=2),
    bed=Pal(("gravel", 3), ("clay", 2), ("calcite", 1), ("prismarine", 1), seed=24, scale=2),
    yard=Pal(("stone_bricks", 4), ("mossy_stone_bricks", 2), ("gravel", 2), ("moss_block", 1), seed=29, scale=2),
    carpet=Pal(("pale_moss_carpet", 3), ("moss_carpet", 1), ("fern", 2), ("short_grass", 1), seed=86),
    deco=Pal(("short_grass", 18), ("fern", 8), ("cornflower", 2), ("lily_of_the_valley", 2), ("blue_orchid", 1),
             ("closed_eyeblossom", 2), ("firefly_bush", 1), seed=81),
    boulder=Pal(("calcite", 3), ("stone", 2), ("tuff", 2), ("cobbled_deepslate", 1), ("pale_moss_block", 1), seed=18),
    seed=500)


class _TurnedBlocks:
    """c.b as the Turned view sees it (only the reads the tree library uses)."""

    def __init__(self, c: Canvas):
        self.c = c

    def _k(self, k):
        return (self.c.sx - 1 - k[0], k[1], self.c.sz - 1 - k[2])

    def get(self, k, default=None):
        s = self.c.b.get(self._k(k))
        return default if s is None else rot180(s)

    def __contains__(self, k):
        return self._k(k) in self.c.b

    def __getitem__(self, k):
        return rot180(self.c.b[self._k(k)])


class Turned(Canvas):
    """The east half seen from the west: code written in west coordinates paints the east half, turned
    180 degrees around the centre (block states turned too, team_ blocks blue)."""

    def __init__(self, c: Canvas):
        self.c = c
        self.sx, self.sy, self.sz, self.seed = c.sx, c.sy, c.sz, c.seed
        self.b = _TurnedBlocks(c)
        self.allowed = []
        self.rotated = False
        self.will_rotate = True

    def set(self, x, y, z, m):
        if not self.inside(x, y, z):
            return
        s = resolve(m, x, y, z)
        if s is None:
            return
        self.c.set(self.sx - 1 - x, y, self.sz - 1 - z, "air" if s == "air" else rot180(s).replace(TEAM, "blue_"))

    def get(self, x, y, z) -> str:
        return rot180(self.c.get(self.sx - 1 - x, y, self.sz - 1 - z))

    def allow(self, x1, y1, z1, x2, y2, z2, why, checks=("floating", "support")):
        self.c.allow(self.sx - 1 - x1, y1, self.sz - 1 - z1, self.sx - 1 - x2, y2, self.sz - 1 - z2, why, checks)


def dist(x, z, a):
    return math.hypot(x - a[0], z - a[1])


def temple_r(x, z):
    return math.hypot(x - CX, z - CZ)


def name(s):
    return parse(s)[0] if s else "air"


# --------------------------------------------------------------------------- terrain


def flatness(x, z):
    """1 where the ground must be level (buildings, paths, spawns), 0 in the open forest."""
    f = max(0.0, 1 - max(0, temple_r(x, z) - 26) / 8)
    for t in TREES:
        f = max(f, 1 - max(0, dist(x, z, t) - 9) / 6)
    f = max(f, 1 - max(0, dist(x, z, TOWER) - 8) / 5)
    f = max(f, 1 - max(0, dist(x, z, DRUID) - 11) / 6)
    f = max(f, 1 - max(0, rect_dist(x, z, (LOG[0], LOG[1] - 5, LOG[0] + LOG[2], LOG[1] + 5))) / 5)
    f = max(f, 1 - max(0, poly_dist(x, z, BROOK) - 5) / 6)
    f = max(f, 1 - max(0, dist(x, z, POND) - 8) / 6)
    f = max(f, 1 - max(0, min(math.hypot(x - s[0], z - s[2]) for s in SPAWNS[0]) - 2) / 4)
    f = max(f, 1 - max(0, rect_dist(x, z, (CRYPT_X, CRYPT_Z[0] - 1, HALF, CRYPT_Z[1] + 1)) - 2) / 4)
    f = max(f, 1 - max(0, rect_dist(x, z, BASE) - 2) / 5)
    return max(0.0, min(1.0, f))


def _height(x, z):
    n = (fbm(x, z, 34, SEED) - 0.5) * 11
    p = min(poly_dist(x, z, q) for q in PATHS)
    n *= 0.45 + 0.55 * min(1, p / 9)
    n *= 1 - flatness(x, z)
    d = dist(x, z, HOLLOW)
    if d < HOLLOW[2]:
        n = n * (d / HOLLOW[2]) - 5 * (1 - (d / HOLLOW[2]) ** 2)
    edge = edge_dist(x, z, SX, SZ, arena=True)
    rise = max(0, 7 - edge) * 0.9
    # behind the base the border belt is an embankment that only starts behind the back wall
    rise *= min(1.0, max(0.0, rect_dist(x, z, BASE) - 1) / 3)
    return n + rise


_smooth_height = centre_blend(_height, SX, SZ)


def height(x, z):
    """Ground height; the same for a spot and its rotated partner, blended at the centre line."""
    return G + round(_smooth_height(x, z))


def terrain(c: Canvas, t: Theme):
    for x in range(HALF):
        for z in range(SZ):
            h = height(x, z)
            b = min(poly_dist(x, z, BROOK) - 0.0, max(0.0, dist(x, z, POND) - POND[2] + 2.2))
            if b < 2.4:
                c.column(x, z, 0, G - 3, "stone")
                c.set(x, G - 2, z, t.bed)
                c.set(x, G - 1, z, "water")
                continue
            c.column(x, z, 0, max(0, h - 4), "stone")
            c.column(x, z, max(1, h - 3), h - 1, "dirt")
            if b < 4.2:
                top = t.bank
            elif min(poly_dist(x, z, p) for p in PATHS) < 1.7 + 0.8 * h3(x, 1, z, 16):
                top = t.path
            elif dist(x, z, HOLLOW) < HOLLOW[2] + 1:
                top = t.glow
            else:
                top = t.shade if fbm(x, z, 22, SEED + 5 + t.seed) > 0.54 else t.floor
            c.set(x, h, z, top)


def footbridges(c: Canvas, t: Theme):
    """Small arched stone bridges where a path meets the brook."""
    for (bx, bz, along) in ((62, 82, "x"), (74, 98, "x"), (88, 105, "z")):
        for i in range(-6, 7):
            rise = 2 if abs(i) <= 2 else 1 if abs(i) <= 4 else 0
            for w in range(-2, 3):
                x, z = (bx + i, bz + w) if along == "x" else (bx + w, bz + i)
                if x >= HALF:
                    continue
                y = G + rise
                for k in range(1, 5):
                    c.set(x, y + k, z, "air")
                c.set(x, y, z, t.stone[1])
                if abs(i) > 3 or abs(w) == 2:
                    for k in range(G - 1 if abs(i) > 4 else y - 1, y):
                        c.set(x, k, z, t.stone[0])
                if abs(w) == 2 and abs(i) <= 4:
                    c.set(x, y + 1, z, t.wall)


# --------------------------------------------------------------------------- the moon temple (shared)


def gallery_gap(a):
    """The gallery is broken on two opposite sides (the angle is taken modulo a half turn)."""
    return 2.15 < (a % math.pi) < 2.65


def temple(c: Canvas):
    STONE = TEMPLE
    floor = Pal(("stone_bricks", 5), ("mossy_stone_bricks", 3), ("polished_andesite", 3), ("andesite", 2), seed=20, scale=3)
    for x in range(88, HALF):
        for z in range(60, 120):
            r = temple_r(x, z)
            step = 3 if r < 16.5 else 2 if r < 20.5 else 1 if r < 24.5 else 0
            if not step:
                continue
            for y in range(G, G + step):
                c.set(x, y, z, STONE[0] if r > 23 else STONE[1])
            c.set(x, G + step, z, "moss_block" if h3(x, 2, z, 21) < 0.12 else floor)
            for y in range(G + step + 1, G + 30):
                c.set(x, y, z, "air")
    top = G + 3
    # gallery ring at DECK with a parapet, on columns
    for x in range(88, HALF):
        for z in range(60, 120):
            r = temple_r(x, z)
            a = math.atan2(z - CZ, x - CX)
            if not 12.5 <= r <= 19.5 or gallery_gap(a):
                continue
            c.set(x, DECK, z, floor)
            c.set(x, DECK - 1, z, STONE[1] if r > 18.2 or r < 13.8 else "air")
            # parapet: two high blocks, an opening every now and then, a low lip inside
            if r > 18.5 and not (int(a * 9.5) % 4 == 0) and dist(x, z, (104, 78)) > 4:
                c.set(x, DECK + 1, z, STONE[2])
            elif r < 13.4:
                c.set(x, DECK + 1, z, "stone_brick_slab[type=bottom]")
    for k in range(12):
        a = math.pi / 12 + k * math.pi / 6
        px, pz = CX + 16.6 * math.cos(a), CZ + 16.6 * math.sin(a)
        broken = gallery_gap(a) or gallery_gap(a + 0.2) or gallery_gap(a - 0.2)
        grad = Grad([STONE[0], STONE[1], STONE[2]], top, DECK, seed=22 + k)
        hi = top + 5 if broken else DECK - 1
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                x, z = round(px) + dx, round(pz) + dz
                if x >= HALF:
                    continue
                lim = top + 1 if abs(dx) == abs(dz) == 1 else hi - (2 if broken and dx == 1 else 0)
                for y in range(top, lim + 1):
                    c.set(x, y, z, grad)
                c.set(x, top + 1, z, "chiseled_stone_bricks")
                if not broken:
                    c.set(x, DECK - 2, z, "chiseled_stone_bricks")
    # a solid curved ramp up to the gallery (its partner is on the other side)
    for x in range(88, HALF):
        for z in range(60, 120):
            r = temple_r(x, z)
            if not 8.6 <= r <= 12.6:
                continue
            a = math.atan2(z - CZ, x - CX) % (2 * math.pi)
            t = (a - 1.75) / 2.6
            if not 0 <= t <= 1:
                continue
            y = top + round(t * (DECK - top))
            for k in range(1, 5):
                c.set(x, y + k, z, "air")
            c.set(x, y, z, floor)
            for k in range(max(top + 1, y - 2), y):
                c.set(x, k, z, STONE[1])
            if y - 2 > top + 1 and (round(a * 8) % 5) == 0:
                c.column(x, z, top + 1, y - 3, STONE[0])
            if t > 0.97:
                for xx in range(x - 1, x + 2):
                    c.set(min(xx, HALF - 1), DECK, z, floor)
    # the moon well and the moon gate: a ring of light standing in the water
    for x in range(108, HALF):
        for z in range(78, 102):
            r = temple_r(x, z)
            if r < 5.2:
                c.set(x, top, z, "water")
                c.set(x, top - 1, z, "sea_lantern" if h3(x, 0, z, 30) < 0.25 else "prismarine_bricks")
            elif r < 6.6:
                c.set(x, top + 1, z, "polished_diorite_slab[type=bottom]" if h3(x, 1, z, 31) < 0.5 else "polished_diorite")
    for z in range(80, 100):
        for y in range(top - 1, top + 18):
            d = math.hypot(z - CZ, y - (top + 8))
            if 5.6 <= d <= 7.6:
                c.set(HALF - 1, y, z, "pearlescent_froglight[axis=y]" if d < 6.6 else "quartz_bricks")
    c.box(HALF - 2, top - 1, 86, HALF - 1, top + 1, 93, "quartz_bricks")


def crypt(c: Canvas):
    """The root tunnel under the temple: a ramp at each end, pillars and lights inside."""
    z1, z2 = CRYPT_Z
    wall = Pal(("deepslate_bricks", 3), ("mossy_cobblestone", 2), ("cracked_deepslate_bricks", 1), ("tuff", 2), seed=35)
    for x in range(CRYPT_X, HALF):
        y = max(G - 6, G - (x - CRYPT_X) // 1)
        roof = y + 5
        for z in range(z1 - 1, z2 + 2):
            side = z in (z1 - 1, z2 + 1)
            c.set(x, y, z, Pal("mossy_cobblestone", "packed_mud", "deepslate_tiles", seed=36))
            for k in range(1, 5):
                c.set(x, y + k, z, wall if side and y + k <= G else ("air" if not side else None))
            if roof <= G + 1 and y == G - 6:
                c.set(x, roof, z, wall)
        if y == G - 6 and x % 7 == 0:
            c.set(x, y + 4, z1, "shroomlight")
            c.set(x, y + 4, z2, "shroomlight")
        if y == G - 6 and x % 9 == 4:
            c.column(x, z1 if (x // 9) % 2 else z2, y + 1, y + 4, "stripped_dark_oak_wood[axis=y]")
    for z in (z1 - 1, z2 + 1):
        for x in range(CRYPT_X - 1, CRYPT_X + 5):
            c.set(x, G + 1, z, TEMPLE[0])
            if x % 2:
                c.set(x, G + 2, z, "mossy_stone_brick_slab[type=bottom]")


# --------------------------------------------------------------------------- giant trees and bridges


def giant_tree(c: Canvas, t: Theme, cx, cz, seed):
    """Hollow trunk with two doorways, a ladder to the platform at DECK, and a wide canopy above it."""
    r0 = 4.0
    peak = DECK + 18
    fence = f"{t.wood}_fence"
    for y in range(G - 2, peak):
        r = r0 + max(0, 3 - (y - G) * 0.6) * 0.5 - max(0, y - DECK) * 0.09
        for x in range(cx - 7, cx + 8):
            for z in range(cz - 7, cz + 8):
                d = math.hypot(x - cx, z - cz)
                if d <= r + (h3(x, y // 3, z, seed) - 0.5) * 0.7:
                    c.set(x, y, z, t.bark)
    for k in range(7):                                   # roots
        a = k * 2 * math.pi / 7 + h3(cx, k, cz, seed)
        for i in range(3, 10):
            x, z = round(cx + i * math.cos(a)), round(cz + i * math.sin(a))
            top = G + max(0, round(4.5 - i * 0.55))
            for dx, dz in ((0, 0), (1, 0), (0, 1)):
                c.column(x + dx, z + dz, G - 1, top, t.root)
    for y in range(G + 1, DECK + 4):                     # the shaft
        for x in range(cx - 2, cx + 3):
            for z in range(cz - 2, cz + 3):
                if math.hypot(x - cx, z - cz) < 2.4:
                    c.set(x, y, z, "air")
    for x in range(cx - 10, cx + 11):                    # doorways east and west, cut through the roots
        for z in (cz - 1, cz, cz + 1):
            for y in range(G + 1, G + 4):
                c.set(x, y, z, "air")
            if abs(x - cx) > 2:
                c.set(x, G, z, Pal("moss_block", "dirt_path", seed=seed))
    c.disc(cx, G, cz, 2.4, t.plank)
    for x in range(cx - 8, cx + 9):                      # platform and railing
        for z in range(cz - 8, cz + 9):
            d = math.hypot(x - cx, z - cz)
            if d <= 7.4 and not (d > 2.4 and c.get(x, DECK, z) != "air"):
                c.set(x, DECK, z, t.plank)
            if 6.6 < d <= 7.4:
                c.set(x, DECK + 1, z, fence)
    for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):    # braces under the platform, doors at the top
        for i in range(3, 7):
            c.set(cx + dx * i, DECK - 7 + i, cz + dz * i, t.post)
            c.set(cx + dx * i, DECK - 8 + i, cz + dz * i, t.post)
        for i in range(2, 6):
            for w in (-1, 0, 1):
                for y in (DECK + 1, DECK + 2, DECK + 3):
                    c.set(cx + dx * i + dz * w, y, cz + dz * i + dx * w, "air")
    for y in range(G + 1, DECK + 1):
        c.set(cx, y, cz - 3, t.post)
        c.set(cx, y, cz - 2, "ladder[facing=south]")
    for i, (dx, dz) in enumerate(((5, 5), (-5, 5), (5, -5), (-5, -5))):  # low cover on the platform
        c.set(cx + dx - (dx > 0) * 1, DECK + 1, cz + dz, P.SANDBAG if i % 2 else f"{t.wood}_planks")
        c.set(cx + dx - (dx > 0) * 1, DECK + 2, cz + dz, f"{t.wood}_slab[type=bottom]")
    for k in range(6):                                   # branches with leaf clouds and a light in each
        a = k * math.pi / 3 + h3(cz, k, cx, seed) * 0.6
        L = 8 + h3(cx, k, cz, seed + 1) * 4
        y0, y1 = DECK + 8 + k % 3, DECK + 13 + (k % 3) * 2
        ex, ez = cx + L * math.cos(a), cz + L * math.sin(a)
        c.beam(cx, y0, cz, round(ex), y1, round(ez), t.post)
        c.beam(cx, y0 + 1, cz, round(ex), y1 + 1, round(ez), t.post)
        c.blob(ex, y1 + 1, ez, 6.5, 3.8, 6.5, t.canopy, rough=0.3, seed=seed + k)
        c.set(round(ex), y1 - 2, round(ez), t.light)
        c.set(round(ex), y1 - 1, round(ez), t.post)
        c.set(round(ex), y1, round(ez), t.post)
    c.blob(cx, peak, cz, 8, 4.5, 8, t.canopy, rough=0.3, seed=seed + 9)


def sky_bridge(c: Canvas, t: Theme, a, b):
    """Plank bridge from deck to deck, three wide, sagging in the middle. Only its west half is drawn."""
    length = dist(a[0], a[1], b)
    ux, uz = (b[0] - a[0]) / length, (b[1] - a[1]) / length
    sag = 1 if length < 45 else 2
    fence = f"{t.wood}_fence"
    # trees: from their platform; the tower: from its wall; the temple: right onto the gallery
    cut_b = 5.5 if b in TREES or b in MIRROR else 4.0 if b == TOWER else -1.5
    for x in range(max(0, int(min(a[0], b[0])) - 3), min(HALF, int(max(a[0], b[0])) + 4)):
        for z in range(int(min(a[1], b[1])) - 3, int(max(a[1], b[1])) + 4):
            s = (x - a[0]) * ux + (z - a[1]) * uz
            w = abs((x - a[0]) * uz - (z - a[1]) * ux)
            if not 5.5 <= s <= length - cut_b or w > 2.4:
                continue
            y = DECK - round(sag * math.sin(math.pi * s / length))
            c.set(x, y, z, t.plank)
            for k in (1, 2, 3):
                c.set(x, y + k, z, "air")
            if w > 1.6:
                c.set(x, y + 1, z, fence)
                if int(s) % 11 == 0 and w > 2.0:
                    c.set(x, y + 1, z, t.post)
                    c.set(x, y + 2, z, f"{t.lantern}[hanging=false]")
    if b == TOWER:                                       # a doorway in the tower wall
        for i in range(2, 9):
            for w in (-1, 0, 1):
                for k in (1, 2, 3):
                    x, z = round(b[0] + 1 - ux * i - uz * w), round(b[1] - uz * i + ux * w)
                    c.set(x, DECK + k, z, "air")
    # the railings of both platforms are open where the bridge starts
    for end, sgn in ((a, 1), (b, -1)):
        for i in range(5, 9):
            for w in (-1, 0, 1):
                x, z = round(end[0] + sgn * ux * i - uz * w), round(end[1] + sgn * uz * i + ux * w)
                if x < HALF and name(c.get(x, DECK + 1, z)).endswith(("_fence", "_planks")):
                    c.set(x, DECK + 1, z, "air")


# --------------------------------------------------------------------------- west landmarks


def witch_tower(c: Canvas, t: Theme):
    """A crooked round tower: every floor is shifted a little, with a pointed roof of warped wood."""
    cx, cz = TOWER
    wall = [t.stone[0], t.stone[1], Pal(("mud_bricks", 3), ("packed_mud", 2), ("stripped_spruce_wood[axis=y]", 1), seed=40)]
    shift = (0, 0, 1, 2)
    for f in range(4):
        x0, y0 = cx + shift[f], G + f * 6
        r = 5.6 if f < 2 else 5.0 + (f == 3) * 0.8
        for x in range(x0 - 7, x0 + 8):
            for z in range(cz - 7, cz + 8):
                d = math.hypot(x - x0, z - cz)
                if d > r:
                    continue
                c.set(x, y0, z, t.plank if f else t.stone[1])
                for y in range(y0 + 1, y0 + 6):
                    c.set(x, y, z, wall[min(f, 2)] if d > r - 1.1 else "air")
        for a in range(4):                                # windows and the doors
            ax, az = round(x0 + (r - 0.4) * math.cos(a * math.pi / 2)), round(cz + (r - 0.4) * math.sin(a * math.pi / 2))
            lo, hi = (1, 3) if f == 0 and a in (0, 2) or f == 2 and a == 1 else (2, 3)
            for dx in (-1, 0, 1):
                for dz in (-1, 0, 1):
                    if math.hypot(ax + dx - x0, az + dz - cz) > r - 1.3 and (abs(dz) if a % 2 == 0 else abs(dx)) < (2 if lo == 1 else 1):
                        for y in range(y0 + lo, y0 + hi + 1):
                            c.set(ax + dx, y, az + dz, "air")
    for y in range(G + 1, G + 19):
        c.set(cx, y, cz - 4, "spruce_wood[axis=y]")
        c.set(cx, y, cz - 3, "ladder[facing=south]")
    roof = Pal(("warped_planks", 4), ("dark_prismarine", 2), ("warped_wart_block", 1), seed=41)
    top = G + 24
    for i in range(13):
        c.disc(cx + 2 + i // 5, top + i, cz, max(0.4, 7.2 - i * 0.58), roof)
    c.set(cx + 4, top + 13, cz, "warped_planks")
    c.set(cx + 4, top + 14, cz, "soul_lantern[hanging=false]")
    for dz in (-2, 2):
        c.set(cx + 3, G + 23, cz + dz, "ochre_froglight[axis=y]")
    c.set(cx - 3, G + 1, cz + 2, "cauldron")
    c.set(cx + 3, G + 1, cz + 3, "bookshelf")
    c.set(cx + 3, G + 1, cz - 3, "bookshelf")
    c.set(cx + 3, G + 2, cz + 3, "bookshelf")


def mushroom(c: Canvas, x, z, h, r, cap, seed):
    y = c.top_solid(x, z) + 1
    for i in range(h):
        for dx, dz in ((0, 0),) + (((1, 0), (-1, 0), (0, 1), (0, -1)) if r > 3 else ()):
            c.set(x + dx, y + i, z + dz, "mushroom_stem")
    for k, rr in enumerate((r, r - 0.4, r - 1.6, r - 3.0)):
        if rr > 0.5:
            c.disc(x, y + h + k, z, rr, cap)
    for dx in range(-int(r), int(r) + 2):
        for dz in range(-int(r), int(r) + 2):
            d = math.hypot(dx, dz)
            if r - 1.2 < d <= r and h3(x + dx, h, z + dz, seed) < 0.75:
                c.set(x + dx, y + h - 1, z + dz, cap)
            elif 1.5 < d < r - 1.2 and h3(x + dx, h, z + dz, seed + 1) < 0.2:
                c.set(x + dx, y + h - 1, z + dz, "shroomlight")


# The big pieces in the hollow / glade: (dx, dz, height, radius); the crystal glade uses the same spots.
HOLLOW_PIECES = ((0, 0, 12, 7.2), (-10, -5, 8, 4.6), (9, -7, 7, 4.4), (8, 8, 9, 5.0), (-8, 8, 6, 3.6),
                 (0, -12, 5, 3.0), (-1, 12, 5, 2.8), (14, 1, 5, 3.0), (-14, 2, 5, 2.8), (4, -3, 4, 2.2),
                 (-5, 2, 4, 2.4))


def mushroom_hollow(c: Canvas, t: Theme):
    red = Pal(("red_mushroom_block", 7), ("mushroom_stem", 1), seed=45)
    teal = Pal(("warped_wart_block", 6), ("verdant_froglight[axis=y]", 1), seed=46)
    brown = Pal(("brown_mushroom_block", 6), ("ochre_froglight[axis=y]", 1), seed=47)
    caps = (teal, red, brown, red, teal, brown, red, teal, brown, red, brown)
    hx, hz, _ = HOLLOW
    for i, ((dx, dz, h, r), cap) in enumerate(zip(HOLLOW_PIECES, caps)):
        mushroom(c, hx + dx, hz + dz, h, r, cap, 48 + i)


def druid_circle(c: Canvas, t: Theme, tall=None, centre=True):
    dx0, dz0, r = DRUID
    tall = tall or Grad([t.stone[0], Pal(("stone", 2), ("andesite", 2), ("tuff", 1), seed=50),
                         Pal("stone", "calcite", seed=51)], G, G + 7, seed=52)
    for k in range(9):
        a = k * 2 * math.pi / 9
        x, z = round(dx0 + r * math.cos(a)), round(dz0 + r * math.sin(a))
        h = 4 + int(h3(x, 0, z, 53) * 3)
        for ox, oz in ((0, 0), (1, 0), (0, 1), (1, 1)):
            c.column(x + ox, z + oz, G, G + h - (1 if ox and oz else 0), tall)
        if k % 3 == 0:                                   # lintel to the next stone
            b = (k + 1) * 2 * math.pi / 9
            x2, z2 = round(dx0 + r * math.cos(b)), round(dz0 + r * math.sin(b))
            for ox, oz in ((0, 0), (1, 0), (0, 1), (1, 1)):
                c.column(x + ox, z + oz, G + 4, G + 6, tall)
                c.column(x2 + ox, z2 + oz, G, G + 6, tall)
                c.line(x + ox, G + 7, z + oz, x2 + ox, G + 7, z2 + oz, t.stone[1])
    if centre:
        c.disc(dx0, G, dz0, 4.4, Pal("mossy_cobblestone", "stone_bricks", "moss_block", seed=54))
        c.box(dx0 - 1, G + 1, dz0 - 1, dx0 + 1, G + 1, dz0, "chiseled_stone_bricks")
        c.set(dx0, G + 2, dz0, "amethyst_block")
        c.set(dx0, G + 3, dz0, "amethyst_cluster[facing=up]")


def hollow_log(c: Canvas, t: Theme, wood=None):
    x0, z0, n = LOG
    wood = wood or Pal(("oak_wood[axis=x]", 5), ("moss_block", 2), ("stripped_oak_wood[axis=x]", 1), seed=56)
    for x in range(x0, x0 + n):
        for z in range(z0 - 5, z0 + 6):
            for y in range(G, G + 9):
                d = math.hypot(z - z0, y - (G + 3.4))
                if d <= 4.5 + (h3(x // 2, y, z, 55) - 0.5) * 0.5:
                    if d < 3.2 and y > G:
                        c.set(x, y, z, "air")
                    elif not (n // 2 - 2 < x - x0 < n // 2 + 2 and z > z0 and y > G):  # a broken side in the middle
                        c.set(x, y, z, wood)
        if (x - x0) % 6 == 3:
            c.set(x, G + 6, z0, t.light)


def stone_arch(c: Canvas, t: Theme, x, z, along="x"):
    """A mossy arch over a path that runs along `along`."""
    for w in range(-5, 6):
        for d in (0, 1):
            px, pz = (x + d, z + w) if along == "x" else (x + w, z + d)
            y = c.top_solid(px, pz)
            lift = 7 - round(abs(w) ** 2 * 0.12)
            if abs(w) >= 4:
                c.column(px, pz, y, G + lift + 1, Grad([t.stone[0], t.stone[1]], G, G + 8, seed=57))
            else:
                c.column(px, pz, G + lift, G + lift + 1, t.stone[1])


# --------------------------------------------------------------------------- east landmarks


def bell_tower(c: Canvas, t: Theme):
    """A square stone bell tower on the witch's tower's spot, with the same floors (ground, G+6, DECK,
    G+18), doors on the same sides, an open belfry with a hanging bell and a collapsed corner."""
    cx, cz = TOWER
    R = 5
    wall = Grad([t.stone[0], t.stone[1], t.stone[2]], G, G + 24, seed=60)
    for f in range(4):
        y0 = G + f * 6
        for x in range(cx - R, cx + R + 1):
            for z in range(cz - R, cz + R + 1):
                edge = abs(x - cx) == R or abs(z - cz) == R
                c.set(x, y0, z, t.stone[1] if f == 0 else (wall if edge else t.plank))
                for y in range(y0 + 1, y0 + 6):
                    c.set(x, y, z, wall if edge and f < 3 else "air")
        # doors: east and west on the ground floor, south on floor 2 (as the witch's tower); windows elsewhere
        for side, (sx, sz) in enumerate(((1, 0), (0, 1), (-1, 0), (0, -1))):
            door = f == 0 and side in (0, 2) or f == 2 and side == 1
            lo, hi, w = (1, 3, 1) if door else (2, 3, 0)
            for k in range(-w, w + 1):
                x, z = cx + sx * R + abs(sz) * k, cz + sz * R + abs(sx) * k
                for y in range(y0 + lo, y0 + hi + 1):
                    c.set(x, y, z, "air")
    for x, z in ((cx - R - 1, cz - R - 1), (cx + R + 1, cz - R - 1), (cx - R - 1, cz + R + 1), (cx + R + 1, cz + R + 1)):
        for ox, oz in ((0, 0), (1 if x < cx else -1, 0), (0, 1 if z < cz else -1)):   # buttresses
            hi = G + 10 - 3 * (ox != 0 or oz != 0)
            c.column(x + ox, z + oz, G - 1, hi, t.stone[0])
            c.set(x + ox, hi + 1, z + oz, t.slab)
    for y in range(G + 1, G + 19):                       # ladder up to the belfry floor (beside the window)
        c.set(cx + 2, y, cz - R + 1, "ladder[facing=south]")
    # belfry: corner pillars, arches, a beam across the top with the bell under it
    top = G + 18
    for x in range(cx - R, cx + R + 1):
        for z in range(cz - R, cz + R + 1):
            corner = abs(x - cx) >= R - 1 and abs(z - cz) >= R - 1
            edge = abs(x - cx) == R or abs(z - cz) == R
            for y in range(top + 1, top + 6):
                if corner:
                    c.set(x, y, z, wall)
                elif edge and y in (top + 1, top + 5):
                    c.set(x, y, z, wall if y == top + 5 else t.slab)
            if edge:
                c.set(x, top + 6, z, t.stone[1])
    c.set(cx + 2, G + 19, cz - R + 1, "air")
    for x in range(cx - R + 1, cx + R):
        c.set(x, top + 6, cz, "dark_oak_log[axis=x]")
    c.set(cx, top + 5, cz, "bell[attachment=ceiling,facing=north]")
    # pyramid roof of deepslate tiles, its north-east corner fallen in
    roof = Pal(("deepslate_tiles", 4), ("cracked_deepslate_tiles", 2), ("deepslate_bricks", 1), seed=61)
    for i in range(R + 1):
        r = R - i
        for x in range(cx - r, cx + r + 1):
            for z in range(cz - r, cz + r + 1):
                if r - 1 <= max(abs(x - cx), abs(z - cz)) <= r and not ((x - cx) + (cz - z) > 5 + i):
                    c.set(x, top + 7 + i, z, roof)
    c.set(cx, top + 13, cz, "deepslate_tile_wall")
    c.set(cx, top + 14, cz, f"{t.lantern}[hanging=false]")
    c.set(cx, top + 12, cz, roof)
    # the fallen corner lies at the foot of the tower
    for k in range(12):
        x = cx + R + 2 + int(h3(k, 1, cx, 62) * 5)
        z = cz - R - 2 - int(h3(k, 2, cz, 63) * 5)
        y = c.top_solid(x, z) + 1
        c.set(x, y, z, roof if k % 3 else t.stone[0])
        if k % 4 == 0:
            c.set(x, y + 1, z, "cracked_deepslate_tiles")
    c.set(cx + 3, G + 1, cz + 3, "barrel[facing=up]")
    c.set(cx - 3, G + 1, cz + 3, "chiseled_stone_bricks")
    c.set(cx - 3, G + 2, cz + 3, f"{t.lantern}[hanging=false]")


def crystal(c: Canvas, x, z, h, r, seed):
    """A leaning crystal spire: amethyst and calcite, glowing at its foot, a cluster on top."""
    y0 = c.top_solid(x, z) + 1
    body = Pal(("amethyst_block", 5), ("calcite", 2), ("purple_stained_glass", 1), seed=seed)
    base_r = max(0.9, r * 0.32)
    lean = (h3(x, 0, z, seed) - 0.5) * 0.25, (h3(z, 0, x, seed) - 0.5) * 0.25
    tall = h + 3
    tip = None
    for i in range(tall):
        rr = base_r * (1 - i / (tall + 1)) + 0.35
        px, pz = x + lean[0] * i, z + lean[1] * i
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                bx, bz = round(px) + dx, round(pz) + dz
                if math.hypot(bx - px, bz - pz) <= rr:
                    c.set(bx, y0 + i, bz, body)
        tip = (round(px), y0 + i, round(pz))
    c.set(tip[0], tip[1] + 1, tip[2], "amethyst_cluster[facing=up]")
    c.set(x, y0 - 1, z, "pearlescent_froglight[axis=y]")
    for k, (dx, dz, f) in enumerate(((2, 0, "east"), (-2, 0, "west"), (0, 2, "south"), (0, -2, "north"))):
        bx, bz = x + dx * (base_r > 1.2) + (dx // 2), z + dz * (base_r > 1.2) + (dz // 2)
        if c.empty(bx, y0, bz) and not c.empty(bx, y0 - 1, bz) and h3(x, k, z, seed + 3) < 0.6:
            c.set(bx, y0, bz, "verdant_froglight[axis=y]" if k == 0 else "calcite")
            c.set(bx, y0 + 1, bz, f"large_amethyst_bud[facing=up]")


def crystal_glade(c: Canvas, t: Theme):
    hx, hz, _ = HOLLOW
    for i, (dx, dz, h, r) in enumerate(HOLLOW_PIECES):
        crystal(c, hx + dx, hz + dz, h, r, 90 + i)


def standing_stones(c: Canvas, t: Theme):
    """The druid circle's twin: pale standing stones with lintels, and a moon dial in the middle."""
    tall = Grad([t.stone[0], Pal(("calcite", 3), ("tuff", 1), ("polished_diorite", 1), seed=70),
                 Pal(("calcite", 3), ("diorite", 1), seed=71)], G, G + 7, seed=72)
    druid_circle(c, t, tall=tall, centre=False)
    dx0, dz0, _ = DRUID
    c.disc(dx0, G, dz0, 4.4, Pal(("polished_diorite", 3), ("calcite", 2), ("moss_block", 1), seed=73))
    for k in range(12):                                  # hour marks of the moon dial
        a = k * math.pi / 6
        c.set(round(dx0 + 3.6 * math.cos(a)), G, round(dz0 + 3.6 * math.sin(a)), "chiseled_quartz_block")
    c.set(dx0, G, dz0, "sea_lantern")
    c.column(dx0, dz0, G + 1, G + 3, "quartz_pillar[axis=y]")
    c.set(dx0, G + 4, dz0, "end_rod[facing=up]")
    c.set(dx0 + 1, G + 1, dz0, "polished_diorite_slab[type=bottom]")
    c.set(dx0 - 1, G + 1, dz0, "polished_diorite_slab[type=bottom]")


# --------------------------------------------------------------------------- the bases


def in_gate(x, z):
    x1, z1, x2, z2 = BASE
    if z in (z1, z2) and GATE_N[0] <= x <= GATE_N[1]:
        return True
    return x == x2 and GATE_E[0] <= z <= GATE_E[1]


def base(c: Canvas, t: Theme, fort: bool):
    """The team base against the edge: a walled yard with three gates, baffles behind the gates (no
    gate sees a spawn), a wall walk on the lane side, a hall at the back and a corner tower."""
    x1, z1, x2, z2 = BASE
    if fort:
        wallpal = Pal(("stripped_spruce_log[axis=y]", 4), ("spruce_log[axis=y]", 3), ("oak_log[axis=y]", 1), seed=200)
        walk = Pal(("spruce_planks", 3), ("oak_planks", 1), seed=201)
        baffle = Pal(("spruce_log[axis=x]", 3), ("stripped_spruce_log[axis=x]", 1), seed=202)
    else:
        wallpal = Grad([t.stone[0], t.stone[1], t.stone[2]], G, G + 6, seed=203)
        walk = Pal(("stone_bricks", 3), ("polished_diorite", 1), ("calcite", 1), seed=204)
        baffle = Pal(("stone_bricks", 3), ("calcite", 1), ("chiseled_stone_bricks", 1), seed=205)
    # the yard: level, open sky
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            c.column(x, z, G + 1, G + 24, "air")
            c.column(x, z, G - 2, G - 1, "dirt")
            c.set(x, G, z, t.yard)
    # walls: back wall 5 high, the others 4 high with merlons on top
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            if not (x in (x1, x2) or z in (z1, z2)) or in_gate(x, z):
                continue
            c.column(x, z, G - 1, G, t.stone[0])
            if x == x1:
                c.column(x, z, G + 1, G + 5, wallpal)
                continue
            c.column(x, z, G + 1, G + 4, wallpal)
            if (x + z) % 2 == 0:
                c.set(x, G + 5, z, wallpal if not fort else "stripped_spruce_log[axis=y]")
            elif not fort:
                c.set(x, G + 5, z, t.slab)
    # the wall walk inside the lane wall (2 wide, at G+3), with steps up from the yard
    for zs, ze, up in ((z1 + 2, GATE_E[0] - 3, 1), (GATE_E[1] + 3, z2 - 2, -1)):
        for z in range(zs, ze + 1):
            for x in (x2 - 1, x2 - 2):
                c.set(x, G + 3, z, walk)
            if (z - zs) % 4 == 0:
                c.column(x2 - 2, z, G + 1, G + 2, wallpal if not fort else "spruce_log[axis=y]")
        first = ze if up == 1 else zs                    # steps at the gate end
        for x in (x2 - 1, x2 - 2):
            c.set(x, G + 1, first + up * 2, walk)
            c.set(x, G + 2, first + up, walk)
            c.set(x, G + 1, first + up, walk)
            c.column(x, first + up * 2, G + 2, G + 4, "air")
            c.column(x, first + up, G + 3, G + 5, "air")
    # gates
    for gx, gz, along in (((GATE_N[0] + GATE_N[1]) // 2, z1, "x"), ((GATE_N[0] + GATE_N[1]) // 2, z2, "x"),
                          (x2, (GATE_E[0] + GATE_E[1]) // 2, "z")):
        half = (GATE_N[1] - GATE_N[0]) // 2 + 1
        for k in range(-half, half + 1):
            x, z = (gx + k, gz) if along == "x" else (gx, gz + k)
            side = abs(k) == half
            if side:                                     # gate posts
                c.column(x, z, G + 1, G + 7, "spruce_log[axis=y]" if fort else t.stone[0])
            else:
                c.set(x, G, z, t.path)
                c.column(x, z, G + 1, G + 4, "air")
                c.set(x, G + 5, z, ("spruce_log[axis=" + along + "]") if fort else "chiseled_stone_bricks")
                c.set(x, G + 6, z, f"{t.wood}_planks" if fort else t.stone[1])
        # a little roof over the gate (fort) or a crown of slabs (observatory), a lantern underneath
        for k in range(-half - 1, half + 2):
            for d in (-1, 0, 1):
                x, z = (gx + k, gz + d) if along == "x" else (gx + d, gz + k)
                c.set(x, G + 8, z, f"{t.wood}_slab[type=bottom]" if fort else t.slab)
                if fort and abs(k) <= half and d == 0:
                    c.set(x, G + 7, z, f"{t.wood}_planks")
        if fort:
            for k in (-half, half):
                x, z = (gx + k, gz) if along == "x" else (gx, gz + k)
                c.set(x, G + 7, z, "spruce_log[axis=y]")
        else:
            for k in range(-half, half + 1):
                x, z = (gx + k, gz) if along == "x" else (gx, gz + k)
                c.set(x, G + 7, z, t.stone[1])
        lx, lz = (gx, gz + (1 if gz == z1 else -1)) if along == "x" else (gx - 1, gz)
        c.set(lx, G + 5, lz, t.stone[1] if not fort else f"{t.wood}_planks")
        c.set(lx, G + 4, lz, f"{t.lantern}[hanging=true]")
    # baffles behind the gates: 2 high, so no gate looks into the yard
    gx = (GATE_N[0] + GATE_N[1]) // 2
    for z in (z1 + 4, z2 - 4):
        for x in range(gx - 5, gx + 6):
            c.column(x, z, G + 1, G + 2, baffle)
        c.set(gx - 5, G + 3, z, f"{t.wood}_slab[type=bottom]" if fort else t.slab)
        c.set(gx + 5, G + 3, z, f"{t.wood}_slab[type=bottom]" if fort else t.slab)
    for z in range(GATE_E[0] - 6, GATE_E[1] + 7):
        c.column(x2 - 5, z, G + 1, G + 2, baffle)
    # low cover in the yard (block + slab: shoot over standing, hide sneaking)
    for (x, z) in ((20, 84), (20, 96), (13, 76), (13, 104)):
        for d in (-1, 0, 1):
            if fort:
                c.set(x, G + 1, z + d, "barrel[facing=up]" if d == 0 else "spruce_planks")
                c.set(x, G + 2, z + d, "spruce_slab[type=bottom]")
            else:
                c.set(x, G + 1, z + d, t.stone[1])
                c.set(x, G + 2, z + d, t.slab)
    hall(c, t, fort)
    if fort:
        P.watchtower(c, 7, G + 1, 109, height=7, wood="spruce", ladder_side="west")
    else:
        turret(c, t, 9, 111)


def hall(c: Canvas, t: Theme, fort: bool):
    """Fort: a timber longhouse with a gable roof. Observatory: a stone hall with a broken dome and a
    copper telescope through its slit. Open towards the yard."""
    hx1, hz1, hx2, hz2 = HALL
    cxh, czh = (hx1 + hx2) // 2, (hz1 + hz2) // 2
    wallpal = Pal(("spruce_planks", 3), ("stripped_spruce_log[axis=y]", 1), seed=210) if fort else \
        Grad([t.stone[0], t.stone[1]], G, G + 5, seed=211)
    corner = "spruce_log[axis=y]" if fort else "chiseled_stone_bricks"
    for x in range(hx1, hx2 + 1):
        for z in range(hz1, hz2 + 1):
            edge = x in (hx1, hx2) or z in (hz1, hz2)
            c.set(x, G, z, f"{t.wood}_planks" if fort else t.stone[1])
            if not edge:
                continue
            front = x == hx2
            for y in range(G + 1, G + 6):
                if front and (z - hz1) % 3 != 0 and y < G + 4:
                    c.set(x, y, z, "air")                # open front between posts
                elif x in (hx1, hx2) and z in (hz1, hz2):
                    c.set(x, y, z, corner)
                else:
                    c.set(x, y, z, wallpal if not (front and (z - hz1) % 3 == 0 and fort) else "spruce_log[axis=y]")
    if fort:
        # gable roof along z, the ridge over the middle of the hall
        for x in range(hx1 - 1, hx2 + 2):
            d = abs(x - cxh)
            y = G + 6 + (5 - d)
            for z in range(hz1 - 1, hz2 + 2):
                if d == 0:
                    c.set(x, y, z, "spruce_planks")
                else:
                    c.set(x, y, z, f"spruce_stairs[facing={'east' if x < cxh else 'west'},half=bottom]")
                    if z in (hz1, hz2):                  # gable ends
                        for yy in range(G + 6, y):
                            c.set(x, yy, z, "spruce_planks")
                if z in (hz1 - 1, hz2 + 1) and d > 0:
                    c.set(x, y - 1, z, "air")
        for z in (hz1 + 3, hz2 - 3):                    # under the ridge (the middle one is in the lookout now)
            c.set(cxh, G + 10, z, "lantern[hanging=true]")
        c.box(hx1 + 1, G + 1, hz1 + 1, hx1 + 1, G + 2, hz1 + 3, "barrel[facing=up]")
        c.set(hx1 + 1, G + 1, hz2 - 1, "crafting_table")
        c.set(hx1 + 1, G + 1, hz2 - 2, "smithing_table")
        c.box(hx1 + 1, G + 1, czh - 1, hx1 + 2, G + 1, czh + 1, "hay_block[axis=y]")
        for z in range(hz1, hz2 + 1, 4):
            c.set(hx2 + 1, G + 4, z, "spruce_trapdoor[facing=east,half=top,open=false]")
        lookout_tower(c, t)
        return
    # observatory: flat roof, a dome on top with a slit to the east, a telescope pointing out of it
    for x in range(hx1, hx2 + 1):
        for z in range(hz1, hz2 + 1):
            c.set(x, G + 6, z, t.stone[1] if x in (hx1, hx2) or z in (hz1, hz2) else "polished_deepslate")
    for z in range(hz1 + 1, hz2):
        if z % 3 == 0:
            c.set(hx1 + 1, G + 1, z, "bookshelf")
            c.set(hx1 + 1, G + 2, z, "bookshelf")
    c.set(hx1 + 1, G + 1, czh, "cartography_table")
    c.set(hx1 + 2, G + 1, czh, "lectern[facing=east]")
    for z in (hz1 + 3, czh, hz2 - 3):
        c.set(cxh, G + 5, z, f"{t.lantern}[hanging=true]")
    # the dome sits on the roof, and the roof is reachable: a ladder at the back corner
    for y in range(G + 1, G + 7):
        c.set(hx1 + 1, y, hz1 + 1, "ladder[facing=east]")
    c.set(hx1 + 1, G + 6, hz1 + 1, "ladder[facing=east]")
    observatory_tower(c, t)


# Both base towers stand on the hall's centre and have their top floor at the same height, reached by a ladder of
# the same length from the hall floor: the observatory's gallery and the fort's lookout give the same view.
PERCH = G + 18
TOWER_LADDER = (11, 93)      # observatory ladder (the fort's sits one block north, inside its square shaft)


def _inward(dx, dz):
    """The stair facing that puts a stair's tall back towards the centre (dx, dz from the centre)."""
    if abs(dx) >= abs(dz):
        return "west" if dx > 0 else "east"
    return "north" if dz > 0 else "south"


def observatory_tower(c: Canvas, t: Theme):
    """The moon observatory: a round pale stone tower out of the hall roof with dark pilasters, a corbelled gallery
    with a parapet at PERCH, a drum and a patina copper dome with an open slit. A brass refractor points out of the
    slit at the sky; the dome's north-east panels have fallen in onto the hall roof, its ribs still stand."""
    hx1, hz1, hx2, hz2 = HALL
    cx, cz = (hx1 + hx2) // 2, (hz1 + hz2) // 2
    R = 4.5                                              # shaft and drum radius
    shaft = Grad([Pal(("cobbled_deepslate", 2), ("stone_bricks", 3), ("mossy_stone_bricks", 2), seed=230),
                  Pal(("stone_bricks", 3), ("calcite", 3), ("cracked_stone_bricks", 1), seed=231),
                  Pal(("calcite", 5), ("polished_diorite", 2), ("stone_bricks", 1), seed=232)], G + 6, PERCH, seed=233)
    rib = Pal(("polished_deepslate", 3), ("deepslate_bricks", 2), ("cracked_deepslate_bricks", 1), seed=234)
    walk = Pal(("stone_bricks", 3), ("polished_diorite", 1), ("calcite", 1), seed=235)
    drum = Pal(("calcite", 4), ("polished_diorite", 2), ("smooth_quartz", 1), seed=236)

    def polar(x, z):
        dx, dz = x - cx, z - cz
        a = math.atan2(dz, dx) / (math.pi / 4) % 1       # 0 (or 1) on one of the eight pilaster lines
        return dx, dz, math.hypot(dx, dz), min(a, 1 - a)

    for x in range(cx - 7, cx + 8):
        for z in range(cz - 7, cz + 8):
            dx, dz, d, off = polar(x, z)
            if d <= R:                                   # the shaft, hollow, with bands at the foot and halfway
                for y in range(G + 7, PERCH):
                    if d <= R - 1:
                        c.set(x, y, z, "air")
                    elif abs(off - 0.5) < 0.12 and y in (G + 9, G + 10, G + 14, G + 15):
                        c.set(x, y, z, "light_blue_stained_glass")        # tall lancet windows
                    else:
                        c.set(x, y, z, rib if y in (G + 7, G + 12) else shaft)
                c.set(x, PERCH, z, t.plank)
            elif d <= R + 1:
                if off < 0.13:                           # pilasters, from the roof (or a corbel) up to the gallery
                    on_roof = hx1 - 1 <= x <= hx2 and hz1 <= z <= hz2
                    lo = (G + 6 if x < hx1 else G + 7) if on_roof else G + 7
                    if not on_roof:
                        c.set(x, G + 6, z, f"deepslate_brick_stairs[facing={_inward(dx, dz)},half=top]")
                    c.column(x, z, lo, PERCH - 1, rib)
                else:                                    # corbels under the gallery
                    c.set(x, PERCH - 1, z, f"stone_brick_stairs[facing={_inward(dx, dz)},half=top]")
                c.set(x, PERCH, z, walk)
            elif d <= R + 2:                             # gallery rim and its parapet (block + slab: 1.5 high)
                c.set(x, PERCH, z, walk)
                c.set(x, PERCH + 1, z, t.stone[1])
                merlon = abs(off - 0.5) < 0.07 and d > R + 1.5
                c.set(x, PERCH + 2, z, t.stone[1] if merlon else t.slab)
                if merlon:
                    c.set(x, PERCH + 3, z, "waxed_copper_lantern[hanging=false]")
                elif h3(x, PERCH, z, 237) < 0.1:
                    c.set(x, PERCH - 1, z, "pale_hanging_moss[tip=true]")
    # the drum: two courses with doors to the gallery (north, south), a dark band, a course of little windows and
    # the copper rail the dome turns on
    for x in range(cx - 5, cx + 6):
        for z in range(cz - 5, cz + 6):
            dx, dz, d, off = polar(x, z)
            if not R - 1 < d <= R:
                continue
            for y in range(PERCH + 1, PERCH + 6):
                door = y < PERCH + 3 and dx == 0 and abs(dz) == 4
                window = y == PERCH + 4 and abs(off - 0.5) < 0.12
                c.set(x, y, z, "air" if door else "light_blue_stained_glass" if window else
                      rib if y == PERCH + 3 else "waxed_cut_copper" if y == PERCH + 5 else drum)
            if dx == 0 and abs(dz) == 4:
                c.set(x, PERCH + 3, z, "chiseled_stone_bricks")              # door heads
    for x, z in ((cx - 3, cz - 3), (cx - 3, cz + 3), (cx + 3, cz + 3)):
        c.set(x, PERCH + 2, z, "waxed_copper_bulb[lit=true,powered=false]")  # glow in the drum wall
    # the dome: oxidised copper panels between eight ribs and a ring, the slit open from the east rim over the top
    dc, Rd = PERCH + 6, 5.5
    panel = Pal(("waxed_oxidized_copper", 6), ("waxed_weathered_copper", 2), ("waxed_oxidized_cut_copper", 1), seed=238)
    for x in range(cx - 6, cx + 7):
        for z in range(cz - 6, cz + 7):
            for y in range(dc, dc + 7):
                dx, dz, _, off = polar(x, z)
                d = math.sqrt(dx * dx + dz * dz + (y - dc) ** 2)
                if not Rd - 1.0 < d <= Rd:
                    continue
                if abs(dz) <= 1 and dx >= -1:
                    continue                             # the observing slit
                is_rib = off < 0.1 or y == dc + 2 or (abs(dz) == 2 and dx >= -1)
                broken = dz <= -2 and dx >= -2 and (y - dc) + 0.6 * dx > 1.6
                if broken and not (is_rib and h3(x, y, z, 239) < 0.75):
                    continue
                c.set(x, y, z, "waxed_weathered_cut_copper" if is_rib else panel)
    # the refractor at 45 degrees: a white tube with brass rings, a brass dew shade with the lens set back in it, on a
    # blackstone pier; the eyepiece end low over the floor
    p0, p1 = (cx - 2.5, PERCH + 3.2, cz + 0.0), (cx + 7.5, PERCH + 13.2, cz + 0.0)
    L2 = sum((b - a) ** 2 for a, b in zip(p0, p1))
    L = math.sqrt(L2)
    for x in range(cx - 5, cx + 11):
        for y in range(PERCH, PERCH + 17):
            for z in range(cz - 2, cz + 3):
                v = (x - p0[0], y - p0[1], z - p0[2])
                s = sum(a * (b - q) for a, b, q in zip(v, p1, p0)) / L2
                if not 0 <= s <= 1:
                    continue
                r = math.sqrt(max(0.0, sum(a * a for a in v) - (s * L) ** 2))
                shade = s > 0.86
                if r > 1.25:
                    continue
                if shade:
                    m = ("light_blue_stained_glass" if s < 0.9 else "air") if r < 0.5 else "waxed_copper_block"
                elif s < 0.08:
                    m = "waxed_copper_block"                                   # the eyepiece end
                else:
                    m = "waxed_cut_copper" if int(s * L) % 3 == 0 else "smooth_quartz"
                c.set(x, y, z, m)
    c.set(cx + 1, PERCH + 1, cz, "chiseled_polished_blackstone")
    for y in range(PERCH + 2, PERCH + 8):
        if c.get(cx + 1, y, cz) != "air":
            break
        c.set(cx + 1, y, cz, "polished_blackstone_bricks")
    c.set(cx - 2, PERCH + 1, cz + 2, "waxed_oxidized_copper_golem_statue[copper_golem_pose=standing,facing=east]")
    c.set(cx - 3, PERCH + 1, cz - 2, "lectern[facing=east]")
    # the ladder from the hall floor, through the roof and the shaft, up to the gallery floor
    lx, lz = TOWER_LADDER
    c.column(lx, lz + 1, G + 1, G + 5, t.stone[1])
    for y in range(G + 1, PERCH + 1):
        c.set(lx, y, lz, "ladder[facing=north]")
    # the fallen panels lie on the hall roof below the broken side
    for k in range(14):
        x, z = cx - 1 + int(h3(k, 1, 0, 240) * 6), hz1 + int(h3(k, 2, 0, 241) * 3)
        if (x, z) == (hx1 + 1, hz1 + 1) or not c.empty(x, G + 7, z):
            continue
        c.set(x, G + 7, z, ("waxed_oxidized_copper", "waxed_oxidized_cut_copper_slab[type=bottom]", "calcite",
                            "waxed_weathered_cut_copper_stairs[facing=north,half=bottom]")[k % 4])


def lookout_tower(c: Canvas, t: Theme):
    """The fort's lookout: a square timber tower that rises through the longhouse ridge, timber-framed with X braces
    and shuttered windows, a platform at PERCH with a 1.5-high breastwork, a pyramid roof with the alarm bell and the
    team banner. Same top floor, ladder and cover as the observatory's gallery."""
    hx1, hz1, hx2, hz2 = HALL
    cx, cz = (hx1 + hx2) // 2, (hz1 + hz2) // 2
    x1, z1, x2, z2 = cx - 3, cz - 3, cx + 3, cz + 3
    boards = Pal(("spruce_planks", 5), ("dark_oak_planks", 1), ("stripped_spruce_wood[axis=y]", 1), seed=250)
    deck = Pal(("spruce_planks", 4), ("dark_oak_planks", 1), seed=251)
    brace = "stripped_dark_oak_wood[axis=y]"
    for x, z in ((x1, z1), (x2, z1), (x1, z2), (x2, z2)):  # legs inside the longhouse
        c.column(x, z, G + 1, PERCH - 1, "spruce_log[axis=y]")
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            edge = x in (x1, x2) or z in (z1, z2)
            corner = x in (x1, x2) and z in (z1, z2)
            for y in range(G + 6, PERCH):
                if not edge:
                    c.set(x, y, z, "air")
                elif corner:
                    continue
                elif y in (G + 12, PERCH - 1):           # horizontal beams
                    c.set(x, y, z, f"spruce_log[axis={'x' if z in (z1, z2) else 'z'}]")
                else:
                    u = (x - x1) if z in (z1, z2) else (z - z1)
                    v = y - (G + 7)
                    window = u == 3 and y in (G + 14, G + 15)
                    cross = 0 <= v <= 4 and (u - 1 == v or 5 - u == v)
                    c.set(x, y, z, "air" if window else brace if cross else boards)
    for y in (G + 14, G + 15):                           # shutters beside the windows, flat against the wall
        for k in (-1, 1):
            c.set(cx + k, y, z1 - 1, "spruce_trapdoor[facing=north,half=bottom,open=true]")
            c.set(cx + k, y, z2 + 1, "spruce_trapdoor[facing=south,half=bottom,open=true]")
            c.set(x1 - 1, y, cz + k, "spruce_trapdoor[facing=west,half=bottom,open=true]")
            c.set(x2 + 1, y, cz + k, "spruce_trapdoor[facing=east,half=bottom,open=true]")
    # the platform, one block wider all round, on brackets; a breastwork of planks and slabs
    for x in range(x1 - 1, x2 + 2):
        for z in range(z1 - 1, z2 + 2):
            rim = x in (x1 - 1, x2 + 1) or z in (z1 - 1, z2 + 1)
            c.set(x, PERCH, z, deck)
            if not rim:
                continue
            dx, dz = x - cx, z - cz
            c.set(x, PERCH - 1, z, f"spruce_stairs[facing={_inward(dx, dz)},half=top]")
            if x in (x1 - 1, x2 + 1) and z in (z1 - 1, z2 + 1):
                c.column(x, z, PERCH + 1, PERCH + 5, "stripped_spruce_log[axis=y]")   # cabin posts
            else:
                c.set(x, PERCH + 1, z, "spruce_planks")
                c.set(x, PERCH + 2, z, "spruce_slab[type=bottom]")
    # pyramid roof, each course filled so it holds together; lanterns under the eaves, the bell under the top
    for i in range(6):
        h, y = 5 - i, PERCH + 5 + i
        for x in range(cx - h, cx + h + 1):
            for z in range(cz - h, cz + h + 1):
                dx, dz = x - cx, z - cz
                ring = max(abs(dx), abs(dz)) == h
                hip = abs(dx) == abs(dz) == h
                c.set(x, y, z, "dark_oak_planks" if hip or h == 0 else
                      f"spruce_stairs[facing={_inward(dx, dz)},half=bottom]" if ring else "spruce_planks")
    for x, z in ((cx - 5, cz - 5), (cx + 5, cz - 5), (cx - 5, cz + 5), (cx + 5, cz + 5)):
        c.set(x, PERCH + 4, z, "lantern[hanging=true]")
    c.set(cx, PERCH + 4, cz, "bell[attachment=ceiling,facing=north]")
    c.set(cx, PERCH + 11, cz, "spruce_fence")
    c.set(cx, PERCH + 12, cz, "team_banner[rotation=12]")
    # the ladder from the hall floor to the platform, against the south wall of the shaft
    lx, lz = TOWER_LADDER[0], z2 - 1
    c.column(lx, z2, G + 1, G + 5, "spruce_planks")
    for y in range(G + 1, PERCH + 1):
        c.set(lx, y, lz, "ladder[facing=north]")


def turret(c: Canvas, t: Theme, cx, cz):
    """The observatory's corner tower: round, with a platform and merlons, a ladder inside."""
    top = G + 8
    for x in range(cx - 3, cx + 4):
        for z in range(cz - 3, cz + 4):
            d = math.hypot(x - cx, z - cz)
            if d > 3.1:
                continue
            for y in range(G + 1, top):
                c.set(x, y, z, Grad([t.stone[0], t.stone[1]], G, top, seed=220) if d > 2.1 else "air")
            c.set(x, top, z, t.stone[1])
            if d > 2.1 and (x + z) % 2 == 0:
                c.set(x, top + 1, z, t.stone[2])
    for y in range(G + 1, top + 1):
        c.set(cx, y, cz - 2, "ladder[facing=south]")
    for y in (G + 1, G + 2):                             # door towards the yard
        c.set(cx + 3, y, cz, "air")
        c.set(cx + 2, y, cz, "air")
    c.set(cx, top + 1, cz + 1, f"{t.lantern}[hanging=false]")


# --------------------------------------------------------------------------- the forest itself


def blocked(x, z, pad=0.0):
    if temple_r(x, z) < 28 + pad or dist(x, z, TOWER) < 9 + pad or dist(x, z, DRUID) < 14 + pad:
        return True
    if any(dist(x, z, t) < 11 + pad for t in TREES) or dist(x, z, HOLLOW) < HOLLOW[2] + pad:
        return True
    if poly_dist(x, z, BROOK) < 4.5 + pad or dist(x, z, POND) < 9 + pad:
        return True
    if rect_dist(x, z, (LOG[0] - 4, LOG[1] - 5, LOG[0] + LOG[2] + 4, LOG[1] + 5)) < 2 + pad:
        return True
    if rect_dist(x, z, (CRYPT_X - 4, CRYPT_Z[0] - 2, HALF, CRYPT_Z[1] + 2)) < 2 + pad:
        return True
    return min(poly_dist(x, z, p) for p in PATHS) < 3.2 + pad


def near_spawn(x, z, d):
    return min(math.hypot(x - s[0], z - s[2]) for s in SPAWNS[0]) < d


def boulder(c: Canvas, t: Theme, x, y, z, r, seed):
    c.blob(x, y - 0.6, z, r * 1.1, r * 0.8, r, t.boulder, only_empty=False, rough=0.35, seed=seed)


def forest(c: Canvas, t: Theme):
    step = 6
    west = t is WEST
    sd = t.seed
    for gx in range(0, HALF, step):
        for gz in range(0, SZ, step):
            x = gx + int(h3(gx, 5, gz, 60 + sd) * step)
            z = gz + int(h3(gz, 6, gx, 61 + sd) * step)
            if x >= HALF - 4 or z >= SZ:
                continue
            if rect_dist(x, z, BASE) < 4:
                continue
            border = x < 6 or z < 6 or z > SZ - 7
            if not border and (blocked(x, z) or near_spawn(x, z, 3.2)):
                continue
            meadow = z < 46 and x > 74
            dens = 0.97 if border else 0.1 if meadow else 0.22 + 0.5 * fbm(x, z, 26, SEED + 2 + sd)
            y = c.top_solid(x, z) + 1
            r = h3(x, 7, z, 62 + sd)
            s = x * 7 + z + sd
            if r > dens:
                k = h3(x, 8, z, 63 + sd)
                if k < 0.45:
                    P.bush(c, x, y, z, r=1.5 + h3(x, 9, z, 64), kind="oak" if west else "dark_oak", seed=s)
                elif k < 0.75:
                    boulder(c, t, x, y, z, 1.7 + h3(x, 9, z, 65) * 1.2, s)
                else:
                    P.fallen_log(c, x, y, z, length=5, axis="z" if k < 0.88 else "x",
                                 kind="spruce" if west else "pale_oak", seed=s)
                continue
            k = h3(x, 10, z, 66 + sd)
            size = h3(x, 1, z, 67 + sd)
            if west:
                if border and k < 0.6:
                    P.spruce(c, x, y, z, height=12 + int(size * 7), seed=s)
                elif k < 0.32:
                    P.oak(c, x, y, z, height=7 + int(size * 4), r=3.3, kind="oak", seed=s)
                elif k < 0.56:
                    P.birch(c, x, y, z, height=8 + int(size * 3), seed=s)
                elif k < 0.8:
                    P.spruce(c, x, y, z, height=11 + int(size * 5), seed=s)
                else:
                    P.bush(c, x, y, z, r=2.0 + size, kind="azalea", seed=s)
            else:
                if border and k < 0.6:
                    P.oak(c, x, y, z, height=9 + int(size * 4), r=3.4, kind="dark_oak" if k < 0.3 else "pale_oak", seed=s)
                elif k < 0.3:
                    P.oak(c, x, y, z, height=7 + int(size * 3), r=3.4, kind="cherry", seed=s)
                elif k < 0.6:
                    P.oak(c, x, y, z, height=8 + int(size * 4), r=3.2, kind="pale_oak", seed=s)
                else:
                    P.oak(c, x, y, z, height=7 + int(size * 4), r=3.3, kind="dark_oak", seed=s)
            for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):     # thick foot: cover and roots
                if h3(x + dx, 0, z + dz, 73) < 0.5 and c.empty(x + dx, y, z + dz) and not c.empty(x + dx, y - 1, z + dz):
                    c.set(x + dx, y, z + dz, t.root)


def spawn_cover(c: Canvas, t: Theme):
    """Each edge spawn has a half wall in front of it and a small shrine lamp in team colour nearby;
    base spawns get a cleared spot (the yard and its baffles are their cover)."""
    for i, (x, _, z) in enumerate(SPAWNS[0]):
        x, z = int(x), int(z)
        for dx in range(-2, 3):                          # level ground, nothing at head height
            for dz in range(-2, 3):
                if math.hypot(dx, dz) < 2.6 and not in_base(x + dx, z + dz):
                    c.column(x + dx, z + dz, G + 1, G + 5, "air")
                    c.set(x + dx, G, z + dz, "moss_block")
        if i < BASE_SPAWNS:
            c.set(x, G, z, "chiseled_stone_bricks" if t is EAST else "stripped_spruce_wood[axis=y]")
            continue
        for dz in (-2, -1, 0, 1, 2):
            y = c.top_solid(x + 4, z + dz) + 1
            c.set(x + 4, y, z + dz, t.stone[0])
            if abs(dz) < 2:
                c.set(x + 4, y + 1, z + dz, t.stone[0] if dz else t.slab)
        if i % 3 == 1:
            y = c.top_solid(x - 3, z) + 1
            c.column(x - 3, z, y, y + 2, t.stone[1])
            c.set(x - 3, y + 3, z, f"{t.lantern}[hanging=false]")
            c.set(x - 2, y + 2, z, "team_wall_banner[facing=east]")


def in_base(x, z):
    x1, z1, x2, z2 = BASE
    return x1 <= x <= x2 and z1 <= z <= z2


def ground_cover(c: Canvas, t: Theme):
    for x in range(1, HALF):
        for z in range(1, SZ - 1):
            if in_base(x, z):
                continue
            y = c.top(x, z)
            s = c.get(x, y, z)
            r = h3(x, 12, z, 82 + t.seed)
            if s.startswith("grass_block") and r < 0.3:
                c.set(x, y + 1, z, t.deco)
            elif s.startswith("mycelium") and r < 0.18:
                c.set(x, y + 1, z, Pal(("red_mushroom", 1), ("brown_mushroom", 1), seed=83))
            elif s.startswith("podzol") and r < 0.16:
                c.set(x, y + 1, z, Pal(("fern", 4), ("brown_mushroom", 1), seed=84))
            elif s.startswith(("moss_block", "pale_moss_block")) and y <= G + 4 and r < 0.2:
                c.set(x, y + 1, z, t.carpet)


def border(c: Canvas):
    from mcbuild import is_full
    for x in range(SX):
        for z in range(SZ):
            if x in (0, SX - 1) or z in (0, SZ - 1):
                for y in range(1, SY):
                    if not is_full(c.b.get((x, y, z))):
                        c.set(x, y, z, "barrier")


# --------------------------------------------------------------------------- build


def half(c: Canvas, t: Theme):
    """Everything of one half, in west coordinates (c is the canvas or its Turned view)."""
    west = t is WEST
    terrain(c, t)
    base(c, t, fort=west)
    temple(c)
    crypt(c)
    for i, (x, z) in enumerate(TREES):
        giant_tree(c, t, x, z, 100 + i * 20 + t.seed)
    if west:
        witch_tower(c, t)
    else:
        bell_tower(c, t)
    for a, b in BRIDGES:
        sky_bridge(c, t, a, b)
    if west:
        mushroom_hollow(c, t)
        druid_circle(c, t)
        hollow_log(c, t)
    else:
        crystal_glade(c, t)
        standing_stones(c, t)
        hollow_log(c, t, Pal(("pale_oak_wood[axis=x]", 5), ("pale_moss_block", 2),
                             ("stripped_pale_oak_wood[axis=x]", 1), seed=57))
    for x, z, along in ((40, 24, "x"), (40, 135, "x"), (31, 60, "z"), (77, 60, "z")):
        stone_arch(c, t, x, z, along)
    footbridges(c, t)
    spawn_cover(c, t)
    forest(c, t)
    ground_cover(c, t)


def fill_pits(c: Canvas, y1, y2):
    """Close one-block holes in decks and bridges (air with solid blocks below and on all four sides):
    a player who drops into one cannot step out."""
    for (x, y, z) in [k for k in c.b if y1 <= k[1] <= y2]:
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            p = (x + dx, y, z + dz)
            if p in c.b or not is_solid(c.b.get((p[0], y - 1, p[2]))):
                continue
            if all(is_solid(c.b.get((p[0] + ex, y, p[2] + ez))) for ex, ez in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                c.b[p] = c.b[(x, y, z)]


def build():
    c = CANVAS
    c.b.clear()
    c.allowed.clear()
    c.will_rotate = True   # trees and props stay in their own half
    half(c, WEST)
    for k in [k for k in c.b if TEAM in c.b[k]]:
        c.b[k] = c.b[k].replace(TEAM, "red_")
    half(Turned(c), EAST)
    c.will_rotate = False
    c.rotated = True       # the ground is the same on both sides: let the lint look for a seam
    c.drop_floating()
    fill_pits(c, G + 6, DECK + 2)
    c.water_exits()
    border(c)
    c.fix_connections()


# --------------------------------------------------------------------------- arena file and report


def arena_yaml(origin):
    import build as B
    import sys
    text = B.arena_yaml(sys.modules[__name__], origin)
    return text + f'base-spawns: {{"0": {BASE_SPAWNS}, "1": {BASE_SPAWNS}}}\n'


def _bfs(area, start, goal_test):
    """Walking distance (steps) over the walkable cells from the cell nearest to start."""
    s = min(area, key=lambda p: (p[0] - start[0]) ** 2 + (p[2] - start[1]) ** 2 + (p[1] - start[2]) ** 2 * 0.1)
    seen = {s: 0}
    q = deque([s])
    while q:
        p = q.popleft()
        if goal_test(p):
            return seen[p]
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            for dy in (0, 1, -1, -2, -3):
                n = (p[0] + dx, p[1] + dy, p[2] + dz)
                if n in area and n not in seen:
                    seen[n] = seen[p] + 1
                    q.append(n)
                    break
    return -1


def report():
    """The usual arena report plus a fairness check per half."""
    import random
    import analyze
    c = CANVAS
    lines, area = analyze.report(c, SPAWNS, FLAGS)
    rnd = random.Random(9)
    eye = 1.62
    sides = {}
    for side in (0, 1):
        cells = [p for p in area if (p[0] < HALF) == (side == 0)]
        sample = rnd.sample(cells, min(4000, len(cells)))
        covered = 0
        for (x, y, z) in sample:
            covered += any(is_solid(c.b.get((x + dx, y, z + dz))) and is_solid(c.b.get((x + dx, y + 1, z + dz)))
                           for dx in range(-3, 4) for dz in range(-3, 4) if dx or dz)
        far = seen = 0
        for _ in range(3000):
            a, b = rnd.sample(cells, 2)
            if math.dist(a, b) < 30:
                continue
            far += 1
            seen += analyze.los(c, (a[0] + .5, a[1] + eye, a[2] + .5), (b[0] + .5, b[1] + eye, b[2] + .5))
        bx = (BASE[0] + BASE[2]) // 2 if side == 0 else SX - 1 - (BASE[0] + BASE[2]) // 2
        bz = 90 if side == 0 else SZ - 1 - 90
        walk = _bfs(area, (bx, bz, G + 1), lambda p: temple_r(p[0], p[2]) < 12 and p[1] >= G + 3)
        sides[side] = (100 * covered / len(sample), 100 * seen / max(1, far), walk)
        lines.append(f"half {side}: cover {sides[side][0]:.1f}%, far sightlines {sides[side][1]:.1f}%, "
                     f"base to temple {walk} steps")
    (c0, s0, w0), (c1, s1, w1) = sides[0], sides[1]
    ok = abs(c0 - c1) <= 5 and abs(s0 - s1) <= 5 and w0 > 0 and w1 > 0 and abs(w0 - w1) <= 0.05 * max(w0, w1)
    # no gate opening may see a base spawn of its own base
    gate_seen = 0
    for side in (0, 1):
        tf = (lambda x, z: (x, z)) if side == 0 else (lambda x, z: (SX - 1 - x, SZ - 1 - z))
        gates = [(x, BASE[1]) for x in range(GATE_N[0], GATE_N[1] + 1)] + \
                [(x, BASE[3]) for x in range(GATE_N[0], GATE_N[1] + 1)] + \
                [(BASE[2], z) for z in range(GATE_E[0], GATE_E[1] + 1)]
        for gx, gz in gates:
            for sx, sz in BASE_SPOTS:
                a, b = tf(gx, gz), tf(sx, sz)
                gate_seen += analyze.los(c, (a[0] + .5, G + 1 + eye, a[1] + .5), (b[0] + .5, G + 1 + eye, b[1] + .5))
    lines.append(f"gate-to-base-spawn sightlines: {gate_seen}")
    ok = ok and gate_seen == 0
    lines.append("FAIRNESS OK" if ok else "FAIRNESS CHECK FAILED (cover/sightlines within 5 points, walk within 5 %, "
                 "no gate sees a spawn)")
    return lines
