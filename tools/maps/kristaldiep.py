"""Kristaldiep (Crystal Deep): the opening event's cave map, for up to 16 players per team.

A cave complex, 240 x 180, fully closed. Built on the west half (team 0) and turned 180 degrees.
- centre: one very large cavern with a river, a crystal spire, a gallery along the wall halfway up, a high
  bridge from gallery to gallery past the spire (overpass) and low bridges over the river;
- north the lush cave (root tree, pond, ledge), in the middle the old mine (headframe, timber deck), south the amethyst
  cave (geode, ledge), all linked by tunnels with niches and ribs;
- no hidden ways: every tunnel is lit and runs from one cave to another, with glow blocks at both ends in the colour of where it leads.
Teams start spread out over one wide cavern along the whole west (east) side.

The rock is only a shell around the open space (a solid block would be 2.6 million blocks).
"""
from __future__ import annotations

import math
from collections import deque

import parts as P
from mcbuild import Canvas, Mix, Pal, Patches, fbm, h3, is_full, parse, resolve, vnoise
from woudfront import seg_dist

WORLD = "world"
SX, SY, SZ = 240, 50, 180
G = 10                       # floor (top block) of the central cavern
W = 12                       # floor of the other caves
ORIGIN = (4000, -63, 400)
HALF = SX // 2
CX, CZ = (SX - 1) / 2, (SZ - 1) / 2
SEED = 91
# The opening event plays capture the flag here (owner, 2026-12-06); Maanwoud has the team deathmatch.
MODES = ["paintball:ctf-event"]
SHELL = 2

SKY = False   # a cave: no sky light in the eye renders
CANVAS = Canvas(SX, SY, SZ, SEED)

RX, RZ = 46.0, 38.0          # half axes of the central cavern
LEDGE = 22                   # floor of the gallery and the high bridge
DEEP = 2                     # floor of the highways
# side caves: x, z, half axes, height, theme
CAVES = [(64, 40, 23, 18, 20, "lush"), (54, 90, 15, 14, 18, "mine"), (62, 140, 23, 18, 21, "crystal")]
LV = W + 6                   # second level of the side caves
SPAWN_AXIS = ((22, 26), (22, 154))
# Crate stacks of the miners in the spawn cavern (formations keep away from them).
CRATES = ((33, 78), (34, 99), (25, 98), (17, 80), (33, 104), (33, 73))
# tunnels: theme, half width, height, then points (x, z, floor)
TUNNELS = [
    ("mine", 2.6, 5, [(32, 89.5, W), (46, 89.5, W)]),
    ("mine", 2.6, 5, [(64, 89.5, W), (74, 89.5, 11), (82, 89.5, G)]),
    ("lush", 2.6, 5, [(30, 44, W), (48, 40, W)]),
    ("crystal", 2.6, 5, [(30, 136, W), (46, 140, W)]),
    ("lush", 2.6, 5, [(76, 50, W), (86, 60, 11), (94, 68, G)]),
    ("crystal", 2.6, 5, [(76, 130, W), (84, 121, 11), (92, 112, G)]),
    ("mine", 2.3, 5, [(58, 54, W), (50, 66, W), (54, 80, W)]),
    ("mine", 2.3, 5, [(56, 100, W), (48, 114, W), (56, 126, W)]),
    ("lush", 3.0, 6, [(82, 36, W), (98, 26, W), (119.5, 24, W)]),            # outer lanes, across the middle
    ("crystal", 3.0, 6, [(80, 146, W), (98, 154, W), (119.5, 155, W)]),
    ("mine", 2.3, 5, [(104, 27, W), (108, 38, 11), (112, 54, G)]),          # from the outer lanes to the river
    ("mine", 2.3, 5, [(102, 153, W), (104, 140, 11), (106, 125, G)]),
    ("mine", 2.0, 4, [(60, 80, W), (68, 72, 17), (78, 70, LEDGE), (84, 73, LEDGE)]),        # up to the gallery
]

SPAWNS = {0: [(14.5 + 6 * (i % 3), W + 1, 21.5 + 8 * i) for i in range(18)]}
SPAWNS[1] = [(SX - p[0], p[1], SZ - p[2]) for p in SPAWNS[0]]
# Each flag on a podium at the back of its team's spawn cavern, in the middle, between the stream and the spawns.
FLAGS = {0: (13.5, W + 2, 89.5)}
FLAGS[1] = (SX - FLAGS[0][0], FLAGS[0][1], SZ - FLAGS[0][2])
YAW = {0: -90.0, 1: 90.0}
POWERUPS = []
CLOSEUPS = {}
VIEWS = {"spawn_owner": (26.5, W + 8.6, 136.5, 21, W - 1, 108), "spawn_north": (24, W + 6.6, 64, 20, W, 36), "spawn_mine": (16, W + 5.6, 72, 28, W, 96),
         "spawn_eye": (21, W + 2.6, 118, 25, W + 1.5, 150), "spawn_stream": (14, W + 4.6, 50, 8, W, 66),
         "roof": (90, G + 2.6, 80, 112, G + 20, 92), "roof_gallery": (84, LEDGE + 2.6, 68, 116, LEDGE + 9, 92), 
         "river": (103, G + 2.6, 72, 112, G, 64), "tunnel_mouth": (70, W + 3.6, 47, 84, W + 2, 56), "spawn_exit": (26, W + 2.6, 90, 40, W + 3, 89.5),
         "hole": (84, G + 5.6, 96, 90, G, 104), "lane_south": (84, W + 2.6, 147, 100, W + 2, 154),
         "lane_middle": (108.5, W + 2.6, 24.5, 128, W + 3, 24), "lane": (90.5, W + 2.6, 31, 104, W + 2, 25.5),
         "lush": (46.5, W + 2.6, 41, 66, W + 5, 39), "lush_ledge": (50.5, LV + 2.6, 29.5, 68, W + 5, 42),
         "lush_east": (81.5, W + 3.6, 35, 64, W + 6, 38),
         "mine": (42, W + 2.6, 90, 56, W + 5, 92), "mine_deck": (44.5, LV + 2.6, 98, 57, W + 4, 88),
         "geode_out": (48, W + 3.6, 128, 62, W + 6, 140), "mine_east": (68, W + 2.6, 90, 52, W + 5, 92),
         "crystal": (43, W + 2.6, 138, 64, W + 4, 141), "crystal_ledge": (54.5, LV + 2.6, 154.5, 64, W + 5, 138),
         "geode": (55, W + 2.6, 139, 68, W + 4, 140), "crystal_north": (70, W + 2.6, 126, 60, W + 5, 142),
         "stone_tunnel": (57, W + 2.6, 56, 50, W + 2, 66)}
CHECKS = {"lush cave": (64, 40, W + 1, 8), "mine": (54, 90, W + 1, 8), "amethyst cave": (62, 140, W + 1, 8),
          "central west bank": (96, 89, G + 1, 8), "central east bank": (143, 89, G + 1, 8),
          "gallery north": (112, 56, LEDGE + 1, 6), "gallery south": (112, 123, LEDGE + 1, 6),
          "high bridge": (100, 89, LEDGE + 1, 5), "spire platform": (114, 89, LEDGE + 1, 4),
          "lush ledge": (62, 24, LV + 1, 8), "root platform": (66, 46, LV + 1, 5), "mine deck": (54, 102, LV + 1, 6),
          "headframe": (54, 92, LV + 1, 4), "crystal ledge": (62, 156, LV + 1, 8), "geode shelf": (62, 144, LV + 1, 5),
          "north lane middle": (118, 24, W + 1, 3), "south lane middle": (118, 155, W + 1, 3)}

ROCK = {
    "stone": Pal(("stone", 5), ("andesite", 3), ("tuff", 3), ("cobblestone", 1), seed=1, scale=4),
    "lush": Pal(("stone", 3), ("moss_block", 5), ("mossy_cobblestone", 2), ("clay", 1), ("tuff", 2), seed=2, scale=4),
    "crystal": Pal(("calcite", 3), ("smooth_basalt", 4), ("amethyst_block", 3), ("tuff", 2), seed=3, scale=4),
    "mine": Pal(("stone", 10), ("andesite", 4), ("cobblestone", 3), ("coal_ore", 1), ("iron_ore", 0.6),
                ("copper_ore", 0.8), seed=4, scale=2),
    "deep": Patches("deepslate", ("cobbled_deepslate", 0, 0.38), ("tuff", 0.65, 1), seed=5, scale=7, solid=True),
    "main": Patches("tuff", ("deepslate", 0, 0.38), ("stone", 0.63, 1), seed=6, scale=8, solid=True),
}
# Floors: many related blocks, each in clumps of a few blocks (Mix), listed in order of tone so neighbours blend.
# The old per-block speckle read as "random blocks in random places", one main block as "super saai" (owner,
# 2026-12-06). No contrasting odd block (calcite in basalt, moss in bare stone).
FLOOR = {
    "stone": Mix(("gravel", 2), ("andesite", 3), ("stone", 4), ("cobblestone", 2), ("tuff", 2), seed=11),
    "lush": Mix(("rooted_dirt", 1), ("grass_block[snowy=false]", 3), ("moss_block", 5), ("mossy_cobblestone", 1.5),
                ("stone", 1), seed=12),
    "crystal": None,                                     # crystal_floor, below
    "mine": Mix(("packed_mud", 2), ("coarse_dirt", 4), ("gravel", 3), ("cobblestone", 1.5), ("stone", 1), seed=14),
    "deep": Mix(("deepslate_tiles", 3), ("cobbled_deepslate", 4), ("tuff", 1.5), ("gravel", 1), seed=15),
    "main": Mix(("moss_block", 2), ("mossy_cobblestone", 1), ("stone", 3), ("tuff", 4), ("andesite", 2),
                ("gravel", 1), seed=16, scale=5),
}
# Debris and moss along the foot of the walls, so a floor meets its wall naturally (and is never one dull block).
RIM = {"lush": Patches("mossy_cobblestone", ("moss_block", 0.5, 1), seed=121, scale=3),
       "mine": Patches("gravel", ("cobblestone", 0.52, 1), seed=122, scale=3),
       "crystal": Patches("tuff", ("cobbled_deepslate", 0.52, 1), seed=123, scale=3),
       "main": Patches("gravel", ("mossy_cobblestone", 0.55, 1), seed=124, scale=3),
       "deep": Patches("cobbled_deepslate", ("gravel", 0.55, 1), seed=125, scale=3)}
GLOW = {"stone": "ochre_froglight[axis=y]", "lush": "shroomlight", "crystal": "pearlescent_froglight[axis=y]",
        "mine": "shroomlight", "deep": "verdant_froglight[axis=y]", "main": "sea_lantern"}
PLANK = Pal(("spruce_planks", 4), ("dark_oak_planks", 1), ("stripped_spruce_wood[axis=x]", 1), seed=20)


def noise3(x, y, z, scale, seed):
    """3D value noise in [0, 1)."""
    i, t = math.floor(y / scale), y / scale - math.floor(y / scale)
    t = t * t * (3 - 2 * t)
    return vnoise(x, z, scale, seed + i * 17) * (1 - t) + vnoise(x, z, scale, seed + (i + 1) * 17) * t


# Rock in large soft patches too (Patches solid=True): the speckled palettes read as patchwork up close.
BASALT = Patches("smooth_basalt", ("tuff", 0, 0.40), ("deepslate", 0.67, 1), seed=51, scale=7, solid=True)
MOSSY = Patches("moss_block", ("mossy_cobblestone", 0.64, 1), seed=52, scale=5, solid=True)
DAMP = Patches("stone", ("tuff", 0, 0.38), ("andesite", 0.65, 1), seed=53, scale=7, solid=True)
STRATA = (Patches("stone", ("andesite", 0.66, 1), seed=54, scale=6, solid=True),
          Patches("tuff", ("andesite", 0.66, 1), seed=55, scale=6, solid=True),
          Patches("andesite", ("stone", 0.66, 1), seed=56, scale=6, solid=True),
          Patches("granite", ("dripstone_block", 0.64, 1), seed=57, scale=6, solid=True))
ORES = (("coal_ore", "coal_ore", "coal_block"), ("copper_ore", "copper_ore", "raw_copper_block"),
        ("iron_ore", "iron_ore", "raw_iron_block"), ("gold_ore", "stone", "gold_ore"))


def crystal_rock(x, y, z):
    """Dark basalt with amethyst veins in a calcite rim."""
    v = abs(noise3(x, y, z, 11, 61) - 0.5) + (h3(x, y, z, 62) - 0.5) * 0.012
    return "amethyst_block" if v < 0.062 else "calcite" if v < 0.090 else BASALT(x, y, z)


def lush_rock(x, y, z):
    """Moss creeps up from the floor and hangs in patches; damp stone shows between it."""
    v = noise3(x, y, z, 8, 63) + max(0, W + 4 - y) * 0.07 + (h3(x, y, z, 64) - 0.5) * 0.1
    return MOSSY(x, y, z) if v > 0.54 else DAMP(x, y, z)


def mine_rock(x, y, z):
    """Rock in bands, with ore in lumps of one kind."""
    if noise3(x, y, z, 4, 65) > 0.74:
        return ORES[int(noise3(x, y, z, 14, 66) * 7) % 4][int(h3(x, y, z, 67) * 3)]
    return STRATA[int((y + fbm(x, z, 14, 68) * 5) / 2.5) % 4](x, y, z)


MAIN_ROCK = ROCK["main"]
TILES = Pal(("deepslate_tiles", 6), ("cracked_deepslate_tiles", 1), ("polished_deepslate", 3), ("deepslate_bricks", 2), seed=103, scale=3)


def NIGHT(x, y, z):
    """The magical roof: dark tiles with a glowing vein of crying obsidian and amethyst running through them."""
    v = abs(fbm(x, z, 22, 116, 2) - 0.5) + (h3(x, y, z, 117) - 0.5) * 0.02
    if v < 0.016:
        return "crying_obsidian"
    return "amethyst_block" if v < 0.036 else TILES(x, y, z)


ROOF = LEDGE + 8             # from about here up the central cavern is a night sky of dark tiles, with small stars


def main_rock(x, y, z):
    """The walls of the central cavern fade into a dark roof."""
    return NIGHT(x, y, z) if y + (noise3(x, y, z, 6, 104) - 0.5) * 8 > ROOF - 2 else MAIN_ROCK(x, y, z)


ROCK.update(main=main_rock, crystal=crystal_rock, lush=lush_rock, mine=mine_rock)


CRYSTAL_GROUND = Mix(("tuff", 3), ("smooth_basalt", 4), ("deepslate", 2), ("cobbled_deepslate", 2), seed=13)


def crystal_floor(x, y, z):
    """Dark basalt, tuff and deepslate with small clusters of calcite. The flat amethyst-and-calcite veins looked
    like a pasted blocky pattern in game (owner screenshot 4138,-49,424, 2026-12-06): amethyst stays on the walls,
    the crystals and the geode."""
    return CRYSTAL_GROUND(x, y, z)


FLOOR["crystal"] = crystal_floor


# the spawn cavern: trails to the three tunnels, a stream along the outer wall, and a floor that follows the cave next door
TRAILS = [((29, 16), (30, 44)), ((30, 44), (29, 66)), ((29, 66), (32, 89.5)), ((32, 89.5), (29, 112)), ((29, 112), (30, 136)),
          ((30, 136), (29, 164)), ((12, 46), (30, 44)), ((12, 88), (32, 89.5)), ((12, 134), (30, 136))]
TRAIL = Mix(("rooted_dirt", 1), ("coarse_dirt", 4), ("packed_mud", 3), ("gravel", 1), seed=106, scale=3.5)
TRAIL_EDGE = Patches("gravel", ("coarse_dirt", 0.55, 1), seed=118, scale=3)
MOSS_FLOOR = Mix(("grass_block[snowy=false]", 3), ("moss_block", 5), ("mossy_cobblestone", 2), ("stone", 1.5),
                seed=107)
MINE_FLOOR = Mix(("coarse_dirt", 1), ("gravel", 2.5), ("andesite", 3), ("stone", 4), ("cobblestone", 2), ("tuff", 2),
                 seed=108)


def trail_d(x, z):
    return min(seg_dist(x, z, *t) for t in TRAILS) + (fbm(x, z, 7, 109) - 0.5) * 1.6


def stream_d(x, z):
    """Below 1 in the stream; it widens into small pools."""
    return abs(x - 9 - 1.6 * math.sin(z / 10)) / (1.1 + 2.2 * max(0, fbm(x, z, 16, 110) - 0.42) * 2)


def zone(x, z):
    """The theme of the spawn cavern here, with ragged borders."""
    v = z + (fbm(x, z, 12, 111) - 0.5) * 26
    return "lush" if v < 64 else "mine" if v < 116 else "crystal"


def spawn_floor(x, y, z):
    d = trail_d(x, z)
    if d < 1.9:
        return TRAIL(x, y, z)
    if d < 2.5:                                              # a gravel fringe gives the trail a clear edge
        return TRAIL_EDGE(x, y, z)
    return {"lush": MOSS_FLOOR, "mine": MINE_FLOOR, "crystal": crystal_floor}[zone(x, z)](x, y, z)


FLOOR["stone"] = spawn_floor
RIM["stone"] = lambda x, y, z: RIM[zone(x, z)](x, y, z)
ROCK["stone"] = lambda x, y, z: {"lush": lush_rock, "mine": mine_rock, "crystal": crystal_rock}[zone(x, z)](x, y, z)


def mat(table, theme):
    """The material of a theme. In the outer lanes moss and amethyst blend towards the middle of the map, where
    the lush half meets the turned crystal half."""
    def pick(x, y, z):
        t = theme
        if t in ("lush", "crystal") and x > 100:
            # smooth noise only: the hash made single moss blocks in the amethyst floor (owner screenshot 4138,-49,424)
            if fbm(x + y, z - y, 10, 69, 2) < 0.30 + 0.22 * (x - 100) / (HALF - 0.5 - 100):
                t = "crystal" if t == "lush" else "lush"
        return resolve(table[t], x, y, z)
    return pick


def river_x(z):
    """Odd around the centre, so the river is its own rotated partner."""
    return CX + 9 * math.sin((z - CZ) / 16)


def ell(x, z):
    """Normalised distance from the centre of the central cavern (1 = its wall), a bit ragged."""
    return math.hypot((x - CX) / RX, (z - CZ) / RZ) + (fbm(x, z, 12, SEED) - 0.5) * 0.10 * min(1, abs(x - CX) / 10)


# --------------------------------------------------------------------------- carving


def cave_d(x, z, i):
    """Normalised distance from the centre of side cave i (1 = its wall)."""
    cx, cz, rx, rz = CAVES[i][:4]
    return math.hypot((x - cx) / rx, (z - cz) / rz) + (fbm(x, z, 10, SEED + 2) - 0.5) * 0.35


def stations():
    """Every few blocks along a tunnel: (theme, half width, height, x, z, floor, normal x, normal z, number)."""
    n = 0
    for theme, w, h, pts in TUNNELS:
        for (x1, z1, f1), (x2, z2, f2) in zip(pts, pts[1:]):
            if theme == "deep" or max(f1, f2) > W:
                continue
            length = math.hypot(x2 - x1, z2 - z1)
            for i in range(3, int(length) - 1, 6):
                t = i / length
                x, z = x1 + (x2 - x1) * t, z1 + (z2 - z1) * t
                if (x > HALF - 4 or ell(x, z) < 1.13 or seg_dist(x, z, *SPAWN_AXIS) < 21
                        or min(cave_d(x, z, k) for k in range(3)) < 1.2):
                    continue
                n += 1
                yield theme, w, h, x, z, round(f1 + (f2 - f1) * t), -(z2 - z1) / length, (x2 - x1) / length, n


def carve():
    """(x, y, z) -> theme for every open cell of the west half. Features only ever add open space."""
    air = {}

    def span(x, z, floor, ceil, theme):
        for y in range(max(1, floor) + 1, min(SY - SHELL - 1, ceil) + 1):
            air.setdefault((x, y, z), theme)

    for x in range(SHELL + 1, HALF):
        for z in range(SHELL + 1, SZ - SHELL - 1):
            e = ell(x, z)
            if e < 1:
                span(x, z, G, round(G + 2 + 31 * math.sqrt(1 - e ** 6) + (fbm(x, z, 9, SEED + 1) - 0.5) * 5), "main")
            for i, (cx, cz, rx, rz, h, theme) in enumerate(CAVES):
                d = cave_d(x, z, i)
                if d < 1:
                    # level floors: the old low rises left one-block lumps and ledges in the walkways (owner, 2026-12-06)
                    span(x, z, W, round(W + 4 + (h - 4) * math.sqrt(1 - d * d)
                                       + (fbm(x, z, 6, SEED + 6) - 0.5) * 4 * min(1, (1 - d) * 3)), theme)
            d = (seg_dist(x, z, *SPAWN_AXIS) + (fbm(x, z, 13, SEED + 4) - 0.5) * 7) / 15.0
            if d < 1 and x > 5:
                span(x, z, W, round(W + 5 + 9 * math.sqrt(1 - d * d) + (fbm(x, z, 6, SEED + 5) - 0.5) * 5 * min(1, (1 - d) * 3)),
                     "stone")                            # a ragged roof: a smooth one showed long straight terraces
    for theme, w, h, pts in TUNNELS:
        for (x1, z1, f1), (x2, z2, f2) in zip(pts, pts[1:]):
            dx, dz = x2 - x1, z2 - z1
            l2 = dx * dx + dz * dz
            r = int(w + 2)
            for x in range(int(min(x1, x2)) - r, min(HALF, int(max(x1, x2)) + r + 1)):
                for z in range(int(min(z1, z2)) - r, int(max(z1, z2)) + r + 1):
                    t = max(0.0, min(1.0, ((x - x1) * dx + (z - z1) * dz) / l2))
                    d = math.hypot(x - x1 - t * dx, z - z1 - t * dz)
                    if d <= w + (h3(x // 2, 0, z // 2, 21) - 0.5) * 0.8:
                        f = round(f1 + (f2 - f1) * t)
                        span(x, z, f, f + h - (1 if d > w - 0.9 else 0), theme)
    for theme, w, h, x, z, f, nx, nz, n in stations():        # niches, on alternating sides
        if n % 2:
            side = 1 if n % 4 == 1 else -1
            a, b = x + nx * side * (w + 0.3), z + nz * side * (w + 0.3)
            for i in range(int(a) - 3, int(a) + 5):
                for k in range(int(b) - 3, int(b) + 5):
                    d = math.hypot(i - a, k - b)
                    if d <= 2.1:
                        span(i, k, f, f + (4 if d < 1.7 else 3), theme)
    for z0, theme in ((24, "lush"), (155, "crystal")):         # a chamber where the two halves of an outer lane meet
        for x in range(111, HALF):
            for z in range(z0 - 8, z0 + 9):
                d = math.hypot((x - CX) / 8.0, (z - z0) / 6.0) + (fbm(x, z, 6, 97) - 0.5) * 0.25 * min(1, (CX - x) / 4)
                if d < 1:
                    span(x, z, W, round(W + 4 + 5 * math.sqrt(1 - d * d)), theme)
    return air


def rock(c: Canvas, air):
    """A shell of SHELL blocks around the open space, in the theme of the cave it belongs to."""
    r = range(-SHELL, SHELL + 1)
    around = [(dx, dy, dz) for dx in r for dy in r for dz in r if (dx or dy or dz)]
    six = ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1))

    def is_air(p):
        return p in air or (p[0] >= HALF and (SX - 1 - p[0], p[1], SZ - 1 - p[2]) in air)

    for (x, y, z), theme in air.items():
        if all(is_air((x + a, y + b, z + d)) for a, b, d in six):
            continue
        for a, b, d in around:
            p = (x + a, y + b, z + d)
            if p[0] < HALF and p not in c.b and not is_air(p):
                c.set(*p, mat(ROCK, theme))
    # the open space touching the middle from the other side needs its shell in this half too
    for (x, y, z), theme in air.items():
        if x < HALF - SHELL - 1:
            continue
        ox, oz = SX - 1 - x, SZ - 1 - z
        for a, b, d in around:
            p = (ox + a, y + b, oz + d)
            if p[0] < HALF and p not in c.b and not is_air(p):
                c.set(*p, mat(ROCK, theme))
    near = [(1, 0), (-1, 0), (0, 1), (0, -1)]
    far = [(2, 0), (-2, 0), (0, 2), (0, -2), (1, 1), (1, -1), (-1, 1), (-1, -1)]
    for (x, y, z), theme in air.items():
        if (x, y - 1, z) not in air:
            wall = any(not is_air((x + a, y, z + b)) for a, b in near) or (
                fbm(x, z, 4, 126) > 0.52 and any(not is_air((x + a, y, z + b)) for a, b in far))
            c.set(x, y - 1, z, mat(RIM, theme) if wall else mat(FLOOR, theme))
        elif (x, y + 1, z) not in air and theme != "main" and h3(x, y, z, 22) < 0.012:
            c.set(x, y + 1, z, GLOW[theme])


# --------------------------------------------------------------------------- the central cavern


def gallery(c: Canvas):
    """The ledge along the wall, with a low lip, and a ramp up to it that can be walked under at its high end."""
    for x in range(60, HALF):
        for z in range(40, 140):
            e = ell(x, z)
            if e >= 1:
                continue
            if e > 0.85:
                for y in range(LEDGE - 2, LEDGE + 1):
                    c.set(x, y, z, FLOOR["main"] if y == LEDGE else "tuff")
                # a continuous lip with an opening every few blocks, not loose bricks
                if e < 0.875 and int(math.atan2(z - CZ, x - CX) * 14) % 4:
                    c.set(x, LEDGE + 1, z, "tuff_bricks")
            elif e > 0.73:
                a = math.atan2((z - CZ) / RZ, (x - CX) / RX) % (2 * math.pi)
                t = (a - 1.72) / 1.2
                if 0 <= t <= 1.06:
                    y = G + round(min(1, t) * (LEDGE - G))
                    for k in range(max(G + 1, y - 2), y + 1):
                        c.set(x, k, z, FLOOR["main"] if k == y else "tuff")
                    for k in (1, 2, 3):
                        c.set(x, y + k, z, "air")


def ramp_mouth(c: Canvas):
    """No lip where the ramp reaches the gallery."""
    for x in range(60, HALF):
        for z in range(40, 140):
            a = math.atan2((z - CZ) / RZ, (x - CX) / RX) % (2 * math.pi)
            if 0.84 < ell(x, z) < 0.89 and 2.7 < a < 3.02:
                c.set(x, LEDGE + 1, z, "air")


def river(c: Canvas):
    bed = Pal(("gravel", 3), ("clay", 2), ("prismarine", 1), ("sea_lantern", 0.35), seed=25, scale=1)
    for z in range(40, 140):
        for x in range(90, HALF):
            if ell(x, z) > 0.96:
                continue
            d = abs(x - river_x(z))
            if d < 3.6:
                c.set(x, G - 2, z, ROCK["main"])
                c.set(x, G - 1, z, bed)
                c.set(x, G, z, "water")                       # level with the banks, so everyone can walk out
            elif d < 5:
                c.set(x, G, z, Patches("gravel", ("moss_block", 0.56, 1), seed=26, scale=5))
                c.set(x, G - 1, z, ROCK["main"])
                c.set(x, G - 2, z, ROCK["main"])


def low_bridge(c: Canvas, z0):
    """A small humpbacked timber bridge (its partner crosses on the other side of the centre)."""
    rx = round(river_x(z0))
    for x in range(rx - 7, min(HALF, rx + 8)):
        o = abs(x - rx)
        y = G + (2 if o <= 2 else 1 if o <= 4 else 0)
        for z in range(z0 - 2, z0 + 3):
            side = abs(z - z0) == 2
            c.set(x, y, z, "stripped_spruce_wood[axis=x]" if side else PLANK)
            if o == 5 or o == 3:
                c.set(x, y - 1, z, "spruce_planks") if y - 1 >= G else None
            if side and o <= 5:
                c.set(x, y + 1, z, "spruce_fence")
        if o == 5:
            for z in (z0 - 2, z0 + 2):
                c.set(x, y + 1, z, "stripped_spruce_wood[axis=y]")
                c.set(x, y + 2, z, "lantern[hanging=false]")


def spire(c: Canvas):
    """The crystal spire in the river, with a platform the high bridge runs to."""
    for x in range(106, HALF):
        for z in range(76, 104):
            d = math.hypot(x - CX, z - CZ)
            for y in range(G - 2, SY - 8):
                r = 6.5 - (y - G) * 0.17 + (h3(x // 2, y // 4, z // 2, 28) - 0.5) * 1.2
                if d <= max(1.4, r):
                    # Amethyst with a calcite skin and glowing veins that run straight up, not a random patchwork.
                    vein = h3(x, 0, z, 26) < 0.07
                    c.set(x, y, z, "pearlescent_froglight[axis=y]" if vein else
                          "calcite" if d > max(1.4, r) - 0.9 and y < G + 4 else "amethyst_block")
                elif LEDGE - 4 <= y < LEDGE and d <= 4.6 + (y - LEDGE + 5):
                    c.set(x, y, z, ROCK["main"])
            if 3.2 < d <= 9.4:
                c.set(x, LEDGE, z, "tuff_bricks" if d > 8.2 or d < 4.2 else "polished_tuff")
                for k in (1, 2, 3):
                    if d > 4.4:
                        c.set(x, LEDGE + k, z, "air")
                if d > 8.6 and abs(z - CZ) > 3:
                    c.set(x, LEDGE + 1, z, "tuff_brick_wall")
    # smaller crystals on the banks and along the wall
    for x0, dz, h, lean in ((104, -11, 9, 1), (104, 12, 7, -1), (88, -20, 8, 1), (90, 14, 6, 1), (100, -27, 7, -1),
                            (101, 26, 8, 1), (84, -10, 5, -1)):
        for i in range(h):
            cx = x0 + lean * (i // 3)
            body = "calcite" if i < 2 else "amethyst_block"
            c.disc(cx, G + 1 + i, round(CZ) + dz, max(0.6, 2.4 - i * 0.24), body)
            if 1 < i < h - 1:
                c.set(cx, G + 1 + i, round(CZ) + dz, "pearlescent_froglight[axis=y]")   # a glowing core


def high_bridge(c: Canvas):
    z1, z2 = 88, 91
    for x in range(72, 112):
        if ell(x, 89) > 0.9:
            continue
        for z in range(z1 - 1, z2 + 2):
            side = z in (z1 - 1, z2 + 1)
            c.set(x, LEDGE, z, "stripped_spruce_wood[axis=x]" if side else PLANK)
            for k in (1, 2, 3):
                c.set(x, LEDGE + k, z, "air")
            if side:
                c.set(x, LEDGE + 1, z, "spruce_fence")
                if x % 9 == 4:
                    c.set(x, LEDGE + 1, z, "stripped_spruce_wood[axis=y]")
                    c.set(x, LEDGE + 2, z, "lantern[hanging=false]")
        if x % 9 == 4 and abs(x - river_x(89)) > 8:          # trestles down to the floor, with braces
            for z in (z1 - 1, z2 + 1):
                c.column(x, z, G + 1, LEDGE - 1, "spruce_log[axis=y]")
            c.box(x, G + 7, z1, x, G + 7, z2, "spruce_log[axis=z]")
            c.allow(x, G + 1, z1 - 1, x, G + 1, z2 + 1, "legs of the high bridge's trestles", checks=("path",))


# --------------------------------------------------------------------------- dressing


def timber_frames(c: Canvas, air):
    """Pit props in the straight mine tunnels, and a rail track."""
    for x1, x2 in ((34, 45), (66, 81)):
        for x in range(x1, x2):
            f = next((y for y in range(W + 2, G - 1, -1) if is_full(c.get(x, y, 89))), W)
            if (x - x1) % 5 == 1:
                # the posts stand against the rock on both sides (a post a block off the wall stood in the way)
                lo, hi = 89, 90
                while lo > 84 and c.empty(x, f + 1, lo - 1) and c.empty(x, f + 2, lo - 1):
                    lo -= 1
                while hi < 95 and c.empty(x, f + 1, hi + 1) and c.empty(x, f + 2, hi + 1):
                    hi += 1
                if lo < 86 or hi > 93:                         # the tunnel opens into a cave here: no rock to stand on
                    continue
                for z in (lo, hi):
                    c.column(x, z, f + 1, f + 4, "spruce_log[axis=y]")
                c.box(x, f + 5, lo, x, f + 5, hi, "spruce_log[axis=z]")
                c.set(x, f + 4, lo + 1, "lantern[hanging=true]")
            elif x < 46:
                c.set(x, f + 1, 90, "rail[shape=east_west]")


def floor_at(c: Canvas, x, z, lo=G - 1, hi=W + 4):
    """The floor between lo and hi with three open blocks above it, or None."""
    for y in range(hi, lo - 1, -1):
        if is_full(c.get(x, y, z)) and all(c.empty(x, y + k, z) for k in (1, 2, 3)):
            return y
    return None


def ceiling(c: Canvas, x, y, z):
    while y < SY and c.empty(x, y, z):
        y += 1
    return y


def keep_free(x, z):
    """Tunnel axes, spawn points, the river, the ramp and the bridge feet stay clear."""
    for _, w, _, pts in TUNNELS:
        for (x1, z1, f1), (x2, z2, f2) in zip(pts, pts[1:]):
            if max(f1, f2) > DEEP + 2 and max(f1, f2) < LEDGE and seg_dist(x, z, (x1, z1), (x2, z2)) < w + 1.6:
                return True
    if min(math.hypot(x - s[0], z - s[2]) for s in SPAWNS[0]) < 2.6:
        return True
    e = ell(x, z)
    return e < 1 and (abs(x - river_x(z)) < 6.5 or 0.70 < e < 0.87 and z > CZ or abs(z - CZ) < 5 or x > HALF - 4
                      or (abs(z - 72) < 5 and x > 98) or (abs(z - 107) < 5 and x > 112))


# --------------------------------------------------------------------------- the side caves

TREE, POND, GEODE, FRAME = (66, 41), (61.5, 31), (62, 139), (54, 90)
# second level per cave: band starts at this distance, angles: foot of ramp, flat from, flat to, foot of ramp
LEDGES = {0: (0.74, -2.95, -2.30, -1.15, -0.50), 1: (0.64, 0.30, 1.05, 2.15, 2.90), 2: (0.74, 0.66, 1.25, 2.25, 2.92)}
BARK = Pal(("oak_wood[axis=y]", 6), ("jungle_wood[axis=y]", 2), ("moss_block", 1.2), seed=71, scale=2)
GEM = Pal(("amethyst_block", 12), ("pearlescent_froglight[axis=y]", 0.7), seed=72)


def ledge_y(x, z, i):
    """Height of the second level (or its ramps) of cave i here, or None."""
    band, a0, a1, a2, a3 = LEDGES[i]
    cx, cz, rx, rz = CAVES[i][:4]
    a, d = math.atan2((z - cz) / rz, (x - cx) / rx), cave_d(x, z, i)
    if not band < d < 1 or not a0 <= a <= a3:
        return None
    t = min(1.0, (a - a0) / (a1 - a0), (a3 - a) / (a3 - a2))
    return W + round(6 * t)


def taken(x, z):
    """Landmarks, ledges and what belongs to them: no random rocks here."""
    return (math.hypot(x - TREE[0], z - TREE[1]) < 10 or math.hypot(x - POND[0], z - POND[1]) < 6.5
            or math.hypot(x - GEODE[0], z - GEODE[1]) < 12 or cave_d(x, z, 1) < 1.1
            or 70 <= x <= 84 and 39 <= z <= 45 or 64 <= x <= 72 and 22 <= z <= 36
            or any(ledge_y(x + a, z + b, i) is not None for i in (0, 2) for a in (-2, 0, 2) for b in (-2, 0, 2)))


def ledge(c: Canvas, i, top, body, post=None, rail=None):
    """The second level along the wall: open underneath where it is flat, solid ramps at both ends."""
    band, _, a1, a2, _ = LEDGES[i]
    cx, cz, rx, rz = CAVES[i][:4]
    for x in range(int(cx - rx) - 4, int(cx + rx) + 5):
        for z in range(int(cz - rz) - 4, int(cz + rz) + 5):
            y = ledge_y(x, z, i)
            if y is None or not c.empty(x, max(y, W + 3), z):
                continue
            d, a = cave_d(x, z, i), math.atan2((z - cz) / rz, (x - cx) / rx)
            flat = a1 <= a <= a2
            low = LV if post else LV - 1
            for k in range(low if flat else W - 2, y + 1):
                if c.empty(x, k, z):
                    c.set(x, k, z, top if k == y else body)
            if not all(c.empty(x, y + k, z) for k in (1, 2, 3)):    # too low to stand: close it
                for k in (1, 2, 3):
                    if c.empty(x, y + k, z):
                        c.set(x, y + k, z, body if not post else ROCK["mine"])
            elif flat and d < band + (0.07 if post else 0.095):    # wide enough that its blocks join side to side
                if rail:
                    c.set(x, y + 1, z, rail)
                elif int(a * 7) % 4:                          # a lip with a regular opening, not loose stones
                    c.set(x, y + 1, z, body)
    if post:
        for k in range(6):                                          # posts under the inner edge
            a = a1 + (a2 - a1) * (k + 0.5) / 6
            for r in range(8, 18):
                x, z = round(cx + r * math.cos(a)), round(cz + r * math.sin(a))
                if parse_name(c.get(x, LV, z)) and is_full(c.get(x, LV, z)) and not keep_free(x, z):
                    for y in range(LV - 1, W - 3, -1):
                        if not c.empty(x, y, z):
                            break
                        c.set(x, y, z, post)
                    c.allow(x, W - 3, z, x, LV - 1, z, "a post under the deck", checks=("path",))
                    break


def parse_name(s):
    return s != "air"


def crossing(c: Canvas, x1, z1, x2, z2, y, m, edge=None):
    """A flat walkway with free headroom."""
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            c.set(x, y, z, m)
            for k in (1, 2, 3):
                c.set(x, y + k, z, "air")


def lush_cave(c: Canvas, air):
    ledge(c, 0, Patches("moss_block", ("mossy_cobblestone", 0.65, 1), seed=74, scale=7), lush_rock)
    px, pz = POND
    for x in range(54, 70):                                         # the pond and its rim
        for z in range(24, 39):
            d = math.hypot((x - px) / 4.6, (z - pz) / 3.4) + (fbm(x, z, 5, 75) - 0.5) * 0.4
            if d < 1.45 and ledge_y(x, z, 0) is None:
                for y in range(W - 3, W + 1):
                    c.set(x, y, z, Patches("moss_block", ("clay", 0, 0.35), seed=76, scale=5))
                for y in (W + 1, W + 2):
                    if c.get(x, y, z) != "air":
                        c.set(x, y, z, "air")
                if d < 1:
                    c.set(x, W - 1, z, Pal(("clay", 4), ("gravel", 2), ("sea_lantern", 0.6), seed=77))
                    c.set(x, W, z, "water")
                    if h3(x, 0, z, 78) < 0.12:
                        c.set(x, W + 1, z, "lily_pad")
    fx, fz = round(px) - 1, round(pz)                               # water falls from a closed hole in the ceiling
    top = min(ceiling(c, x, W + 2, fz) for x in (fx - 1, fx, fx + 1))
    for x in range(fx - 2, fx + 3):
        for z in (fz - 1, fz, fz + 1):
            for y in range(top, top + 3):
                c.set(x, y, z, DAMP)
    for x in (fx - 1, fx, fx + 1):
        c.set(x, top, fz, "water")
        c.set(x, W, fz, "water")
        for y in range(W + 1, top):
            c.set(x, y, fz, "water[level=8]")

    tx, tz = TREE
    roof = ceiling(c, tx, W + 2, tz)
    for y in range(W - 1, roof + 2):                                # the trunk, wide at both ends
        r = 2.7 + 2.0 * math.exp(-(y - W) / 2.2) + 4.0 * math.exp(-(roof - y) / 2.5)
        c.disc(tx, y, tz, r + (h3(0, y // 2, 1, 79) - 0.5) * 0.5, BARK,
               cond=lambda a, b, d: c.empty(a, b, d) or b <= W)
    for x in range(tx - 8, tx + 9):                                 # the platform around it
        for z in range(tz - 8, tz + 9):
            d = math.hypot(x - tx, z - tz)
            if 2.4 < d <= 6.6:
                if c.empty(x, LV, z):
                    c.set(x, LV, z, "spruce_planks")
                if d < 4.8 and c.empty(x, LV - 1, z):
                    c.set(x, LV - 1, z, BARK)
                a = math.atan2(z - tz, x - tx)                # a moss rim, open where the walkways arrive
                if d > 5.4 and abs(a + 1.57) > 0.45 and abs(a) > 0.45 and c.empty(x, LV + 1, z):
                    c.set(x, LV + 1, z, "moss_block")
    for k, a in enumerate((0.75, 1.45, 2.1, 2.85, -2.75, -2.1, -0.6)):     # roots arch from the trunk to the floor
        reach = 8.5 + h3(k, 0, 0, 82) * 2
        pts = []
        for i in range(24):
            t = i / 23
            r = 2 + t * reach
            pts.append((round(tx + r * math.cos(a)), round(W + 10 * math.sqrt(max(0, 1 - t ** 2.4))),
                        round(tz + r * math.sin(a)), t, r))
        for (x1, y1, z1, t, r), (x2, y2, z2, _, _) in zip(pts, pts[1:]):
            if keep_free(x2, z2):
                break
            thick = ((0, 0), (1, 0), (0, 1), (1, 1)) if t < 0.5 else ((0, 0), (1, 0)) if t < 0.8 else ((0, 0),)
            for ox, oz in thick:
                cells = []
                cur = [x1 + ox, y1, z1 + oz]
                cells.append(tuple(cur))
                for k, v in ((0, x2 + ox), (2, z2 + oz), (1, y2)):
                    while cur[k] != v:
                        cur[k] += 1 if v > cur[k] else -1
                        cells.append(tuple(cur))
                for p in cells:
                    if c.empty(*p) and not (LV + 1 <= p[1] <= LV + 3 and r > 6.6):
                        c.set(*p, BARK)
    crossing(c, 67, 25, 69, tz - 5, LV, "spruce_planks")
    for x in range(tx + 6, tx + 17):                                # a root to walk up from the east
        y = LV - max(0, round((x - tx - 6.5) * 0.62))
        for z in (41, 42, 43):
            for k in range(W - 1, y + 1):
                if y > W and (k >= y - 1 or z == 42):
                    c.set(x, k, z, BARK if k < y else "oak_wood[axis=x]")
            for k in (1, 2, 3):
                if y >= W:
                    c.set(x, max(y, W) + k, z, "air")
    for k in range(16):                                             # leaves under the ceiling
        a, r = h3(k, 1, 0, 85) * 6.28, 3 + h3(k, 2, 0, 85) * 12
        x, z = round(tx + r * math.cos(a)), round(tz + r * math.sin(a) * 0.8)
        y = ceiling(c, x, W + 3, z) if (x, W + 3, z) in air else 0
        if y > LV + 7:
            c.blob(x, y - 1, z, 3.2, 1.7, 3.2, Pal((P.leaves("azalea"), 3), (P.leaves("flowering_azalea"), 1), seed=86), seed=k)


def mine_cave(c: Canvas, air):
    ledge(c, 1, PLANK, PLANK, post="spruce_log[axis=y]", rail="spruce_fence")
    cx, cz = FRAME
    c.box(cx - 2, W - 1, cz - 2, cx + 2, W, cz + 2, FLOOR["mine"])
    c.box(cx - 1, W - 2, cz - 1, cx + 1, W - 2, cz + 1, "stone")    # the covered shaft, lit from below
    c.box(cx - 1, W - 1, cz - 1, cx + 1, W - 1, cz + 1, "shroomlight")
    c.box(cx - 1, W, cz - 1, cx + 1, W, cz + 1, "waxed_copper_grate")
    roof = min(ceiling(c, cx + a, W + 2, cz + b) for a in (-3, 0, 3) for b in (-3, 0, 3))
    head = roof - 2
    for x in range(cx - 4, cx + 5):                                 # the platform of the headframe, open in the middle
        for z in range(cz - 4, cz + 5):
            e = max(abs(x - cx), abs(z - cz))
            if 2 <= e <= 4:
                c.set(x, LV, z, PLANK)
            if e == 4 and not (z == cz + 4 and abs(x - cx) < 2):
                c.set(x, LV + 1, z, "spruce_fence")
    c.allow(cx - 3, W + 1, cz - 3, cx + 3, W + 1, cz + 3, "the four legs of the headframe", checks=("path",))
    for a in (-3, 3):
        for b in (-3, 3):
            for y in range(W + 1, head + 1):
                c.set(cx + a, y, cz + b, "spruce_log[axis=y]")
            for y in range(W, W - 3, -1):
                if c.empty(cx + a, y, cz + b):
                    c.set(cx + a, y, cz + b, "spruce_log[axis=y]")
    for a in (-3, 3):
        c.box(cx - 3, head, cz + a, cx + 3, head, cz + a, "stripped_spruce_log[axis=x]")
        c.box(cx + a, head, cz - 2, cx + a, head, cz + 2, "stripped_spruce_log[axis=z]")
        for k in range(1, 3):                                       # braces
            c.set(cx - 3 + k, LV - 3 + k, cz + a, "spruce_log[axis=x]")
            c.set(cx + 3 - k, LV - 3 + k, cz + a, "spruce_log[axis=x]")
    c.box(cx - 2, head, cz, cx + 2, head, cz, "stripped_spruce_log[axis=x]")
    c.box(cx - 1, head - 1, cz, cx + 1, head - 1, cz, "dark_oak_planks")
    for y in range(LV - 1, head - 1):                               # the ore bucket hangs in the shaft
        c.set(cx, y, cz, "iron_chain[axis=y]")
    c.set(cx, LV - 2, cz, "cauldron")
    for a in (-3, 3):
        c.set(cx + a, LV - 1, cz, "spruce_log[axis=x]")
        c.set(cx + a, LV - 2, cz, "lantern[hanging=true]")
    crossing(c, cx - 1, cz + 4, cx + 1, cz + 10, LV, PLANK)
    for a, b in ((-4, -4), (4, -4), (-4, 4), (4, 4)):               # lamps on the corners of the railing
        c.set(cx + a, LV + 1, cz + b, "stripped_spruce_log[axis=y]")
        c.set(cx + a, LV + 2, cz + b, "lantern[hanging=false]")
    for x in range(44, 51):                                         # level ground for the track and the wagon on it
        for z in (90, 91):
            c.set(x, W, z, FLOOR["mine"])
            c.set(x, W - 1, z, ROCK["mine"])
            for k in (1, 2, 3):
                c.set(x, W + k, z, "air")
    for x in (46, 47):
        c.set(x, W + 1, 90, "rail[shape=east_west]")
    for x, z, axis, load in ((48, 90, "x", "raw_iron_block"), (60, 93, "x", "coal_block"), (49, 95, "z", "raw_copper_block")):
        y = floor_at(c, x, z)                                       # ore wagons: two blocks high, good cover
        if y is None:
            continue
        for a in range(3):
            for b in range(2):
                p = (x + a, z + b) if axis == "x" else (x + b, z + a)
                for k in range(W - 2, y + 1):
                    if c.empty(p[0], k, p[1]):
                        c.set(p[0], k, p[1], FLOOR["mine"])
                c.set(p[0], y + 1, p[1], "polished_deepslate" if a != 1 else "spruce_planks")
                c.set(p[0], y + 2, p[1], load if a == 1 else "spruce_planks")
    for x, z in ((46, 94), (62, 86), (51, 80), (61, 99), (48, 99)):
        y = floor_at(c, x, z)
        if y is not None and not keep_free(x, z):
            P.crate_stack(c, x, y + 1, z, w=2, d=2, h=2, seed=x + z)


def crumbs(c: Canvas, x1, y1, z1, x2, y2, z2, least):
    """Remove loose bits (fewer than `least` blocks joined together, not resting on the floor) in a box."""
    seen = set()
    for x in range(x1, x2 + 1):
        for y in range(y1, y2 + 1):
            for z in range(z1, z2 + 1):
                if (x, y, z) in seen or c.empty(x, y, z):
                    continue
                grp, todo, grounded = {(x, y, z)}, [(x, y, z)], False
                while todo and len(grp) < least and not grounded:
                    p = todo.pop()
                    for d in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
                        q = (p[0] + d[0], p[1] + d[1], p[2] + d[2])
                        if q in grp or c.empty(*q):
                            continue
                        if not (x1 <= q[0] <= x2 and y1 <= q[1] <= y2 and z1 <= q[2] <= z2):
                            grounded = True                    # joined to rock outside the box
                            break
                        grp.add(q)
                        todo.append(q)
                seen |= grp
                if not grounded and len(grp) < least:
                    for p in grp:
                        c.set(*p, "air")


def big_crystal(c: Canvas, x, y, z, dx, dy, dz, length, r):
    """A slanted crystal, thick at its foot."""
    n = math.sqrt(dx * dx + dy * dy + dz * dz)
    for i in range(int(length * 2)):
        t = i / (length * 2)
        a, b, d = (x + dx / n * i / 2, y + dy / n * i / 2, z + dz / n * i / 2)
        q = max(0.55, r * (1 - t ** 2))
        for p in range(math.floor(a - q), math.ceil(a + q) + 1):
            for u in range(math.floor(b - q), math.ceil(b + q) + 1):
                for v in range(math.floor(d - q), math.ceil(d + q) + 1):
                    if (p - a) ** 2 + (u - b) ** 2 + (v - d) ** 2 <= q * q and c.empty(p, u, v):
                        c.set(p, u, v, GEM)


def crystal_cave(c: Canvas, air):
    ledge(c, 2, Patches("smooth_basalt", ("tuff", 0, 0.36), ("calcite", 0.63, 1), seed=88, scale=8), crystal_rock)
    gx, gz = GEODE
    gy, R = W + 3, 9.0
    for x in range(gx - 11, gx + 12):                               # the geode: basalt, calcite, amethyst, hollow
        for z in range(gz - 11, gz + 12):
            for y in range(W + 1, gy + 12):
                d = math.dist((x, y, z), (gx, gy, gz)) + (noise3(x, y, z, 4, 89) - 0.5) * 1.2
                crack = (x - gx) * 0.5 + (z - gz) * 0.87 + (h3(0, y // 2, x // 2, 90) - 0.5)
                bite = min(math.dist((x, y, z), (gx - 7, gy + 6, gz - 6)) - 6, math.dist((x, y, z), (gx + 8, gy + 6, gz - 5)) - 5,
                           math.dist((x, y, z), (gx - 3, gy + 8, gz + 8)) - 4.5) + (h3(x, y, z, 96) - 0.5)
                if d > R or bite < 0 and y > W + 2 or y > LV + 2 and abs(crack) < 1.0 + (y - LV) * 0.22:
                    if d > 6.1 or y > W:
                        c.set(x, y, z, "air") if d <= R else None
                    continue
                if d < 6.1:
                    c.set(x, y, z, "air")
                else:
                    c.set(x, y, z, GEM if d < 7.1 else "calcite" if d < 8.1 else crystal_rock)
    for x in range(gx - 7, gx + 8):
        for z in range(gz - 7, gz + 8):
            d = math.hypot(x - gx, z - gz)
            if d < 7:
                c.set(x, W, z, Patches("amethyst_block", ("calcite", 0, 0.38), seed=91, scale=5))
            if z > gz + 1 and 3.4 < d < 6.6:                        # half a shelf inside, at the height of the ledge
                c.set(x, LV, z, "calcite" if d < 4.4 else "amethyst_block")
    for a in range(-11, 12):                                        # doorways west, east and north
        for b in (-2, -1, 0, 1, 2):
            for y in range(W + 1, W + (5 if abs(b) < 2 else 4)):
                if abs(a) > 4:
                    c.set(gx + a, y, gz + b, "air")
                if a < -4:
                    c.set(gx + b, y, gz + a, "air")
    crumbs(c, gx - 12, W + 1, gz - 12, gx + 12, LV + 14, gz + 12, 20)   # bits of shell left by the doorways
    crossing(c, gx - 1, gz + 5, gx + 1, gz + 16, LV, "calcite")
    for x, z, dx, dz, n, r in ((gx + 4, gz + 4, -.3, -.2, 3, 1.1), (gx - 4, gz - 4, .2, .3, 4, 1.2), (gx + 4, gz - 4, -.2, .2, 3, 1.0)):
        big_crystal(c, x, W + 1, z, dx, 1, dz, n, r)
    for x, z, dx, dz, n, r in ((46, 146, .6, -.1, 11, 2.0), (78, 138, -.5, .3, 12, 2.2), (72, 127, -.2, .6, 10, 2.0),
                               (47, 131, .5, .4, 8, 1.6), (75, 150, -.5, -.5, 9, 1.8), (63, 125, .5, .3, 7, 1.5),
                               (80, 137, .3, -.2, 5, 1.3), (45, 148, -.1, -.5, 5, 1.2)):
        y = floor_at(c, x, z)
        if y is not None and not keep_free(x, z) and ledge_y(x, z, 2) is None:
            big_crystal(c, x, y, z, dx, 1, dz, n, r)
    for x, z, dx, dz, n in ((52, 134, .4, .2, 7), (70, 133, -.3, .3, 8), (74, 144, -.5, 0, 8), (56, 128, .1, .5, 6), (50, 143, .4, 0, 7)):
        y = ceiling(c, x, W + 3, z)                                 # and some from the ceiling
        if y > W + 13:
            big_crystal(c, x, y, z, dx, -1, dz, n, 1.7)


def tunnel_dressing(c: Canvas, air):
    """Something in every niche, and a rock rib opposite of it."""
    for theme, w, h, x, z, f, nx, nz, n in stations():
        side = 1 if n % 4 in (1, 2) else -1
        if n % 2 == 0:                                              # a rib: cover on one side of the tunnel
            a, b = x + nx * side * (w + 0.1), z + nz * side * (w + 0.1)
            for i in range(int(a) - 2, int(a) + 4):
                for k in range(int(b) - 2, int(b) + 4):
                    for y in range(f, f + h + 1):
                        q = 1.0 + 0.5 * abs((y - f) / h * 2 - 1) ** 2
                        if math.hypot(i - a, k - b) <= q and c.empty(i, y, k) and math.hypot(i - x, k - z) > 0.9:
                            c.set(i, y, k, mat(ROCK, theme))
            if theme in ("stone", "mine"):
                a, b = round(x), round(z)
                top = ceiling(c, a, f + 2, b)
                if top - f > 4:
                    c.set(a, top - 1, b, "lantern[hanging=true]")
            continue
        # against the back of the niche: in its middle it stood in the walkway (owner: "random blocks")
        a = b = y = None
        for o in (2.4, 2.1, 1.8, 1.5, 1.3):
            i, k = round(x + nx * side * (w + o)), round(z + nz * side * (w + o))
            y = floor_at(c, i, k, f - 1, f + 1)
            if y is not None:
                a, b = i, k
                break
        if a is None:
            continue
        kind = theme
        if theme in ("lush", "crystal") and x > 108 and n % 4 == 1:
            kind = "crystal" if theme == "lush" else "lush"
        if kind == "crystal":
            big_crystal(c, a, y + 1, b, -nx * side * 0.4, 1, -nz * side * 0.4, 3, 1.1)
        elif kind == "lush":
            c.set(a, y + 1, b, P.leaves("flowering_azalea"))
            c.set(a, y, b, "shroomlight")
            c.set(a, y + 2, b, P.leaves("azalea"))
        else:
            c.set(a, y + 1, b, "barrel[facing=up]")
            c.set(a, y + 2, b, "lantern[hanging=false]")


WAY = {"lush": "verdant_froglight[axis=y]", "crystal": "pearlescent_froglight[axis=y]", "mine": "shroomlight",
       "spawn": "ochre_froglight[axis=y]", "centre": "sea_lantern"}


def place_of(x, z):
    if ell(x, z) < 1.06:
        return "centre"
    i = min(range(3), key=lambda k: cave_d(x, z, k))
    if cave_d(x, z, i) < 1.15:
        return CAVES[i][5]
    return "spawn" if seg_dist(x, z, *SPAWN_AXIS) < 19 else None


def way_marks(c: Canvas, air):
    """Glow blocks in both walls at the ends of every tunnel, in the colour of the cave at its other end."""
    for theme, w, h, pts in TUNNELS:
        ends = (pts[0], pts[-1])
        for (a, b), (near, nxt) in (((ends[0], ends[1]), (pts[0], pts[1])), ((ends[1], ends[0]), (pts[-1], pts[-2]))):
            to = place_of(b[0], b[1])
            if b[0] > HALF - 2:                               # an outer lane leads to the other team's cave of the other kind
                to = "crystal" if theme == "lush" else "lush"
            if to is None or a[0] > HALF - 2:
                continue
            length = math.hypot(nxt[0] - near[0], nxt[1] - near[1])
            ux, uz = (nxt[0] - near[0]) / length, (nxt[1] - near[1]) / length
            for s in range(0, int(length)):                   # the first place inside the tunnel proper
                x, z = near[0] + ux * s, near[1] + uz * s
                if place_of(x, z) is None or s > length - 3:
                    break
            f = round(near[2] + (nxt[2] - near[2]) * s / length)
            for side in (1, -1):
                for o in range(1, 8):
                    i, k = round(x - uz * side * o), round(z + ux * side * o)
                    if is_full(c.get(i, f + 3, k)):
                        for y in (f + 2, f + 3):
                            c.set(i, y, k, WAY[to])
                        break


def lane_chambers(c: Canvas):
    """Where moss meets amethyst: a crystal wrapped in moss in the middle, with low cover around it."""
    for z0 in (24, 155):
        for x in range(112, HALF):
            for z in range(z0 - 5, z0 + 6):
                d = math.hypot(x - CX, z - (z0 if z0 < CZ else z0))
                for y in range(W + 1, W + 11):
                    r = 2.3 - (y - W) * 0.10 + 1.0 * math.exp(-(y - W) / 1.2) + max(0, y - W - 6) * 0.45
                    if d < r and c.empty(x, y, z):
                        c.set(x, y, z, "moss_block" if y < W + 4 else GEM)


def wall_clusters(c: Canvas, air):
    """Amethyst grows on the amethyst: on walls and ceilings above head height, and near the floor only outside the paths."""
    sides = (("west", 1, 0, 0), ("east", -1, 0, 0), ("north", 0, 0, 1), ("south", 0, 0, -1), ("down", 0, 1, 0))
    for (x, y, z), theme in sorted(air.items()):
        if theme not in ("crystal", "lush") or not c.empty(x, y, z) or h3(x, y, z, 99) > 0.16:
            continue
        if any(not c.empty(x, y - k, z) for k in (1, 2)):      # leave the walking space free
            continue
        for facing, a, b, d in sides:
            if c.get(x + a, y + b, z + d) == "amethyst_block":
                kind = ("amethyst_cluster", "amethyst_cluster", "large_amethyst_bud")[int(h3(x, y, z, 100) * 3)]
                c.set(x, y, z, f"{kind}[facing={facing}]")
                break


def glow_berries(c: Canvas, air):
    """Vines with glow berries under the lush ceilings, never down to where players walk."""
    for (x, y, z), theme in sorted(air.items()):
        if theme != "lush" or not c.empty(x, y, z) or not is_full(c.get(x, y + 1, z)):
            continue
        r = h3(x, y, z, 93)
        room = 0
        while room < 12 and c.empty(x, y - room, z):
            room += 1
        if r < 0.035 and room > 3:
            n = min(room - 3, 1 + int(h3(x, 1, z, 94) * 6))
            for k in range(n):
                c.set(x, y - k, z, "cave_vines[age=25,berries=true]" if k == n - 1 else
                      f"cave_vines_plant[berries={'true' if h3(x, k, z, 95) < 0.4 else 'false'}]")
        elif r < 0.039 and room > 3:
            c.set(x, y, z, "spore_blossom")


def formations(c: Canvas):
    """Pillars, stalagmites and stalactites on a jittered grid: the cover of the open caves."""
    step = 6
    stalk = Pal(("dripstone_block", 5), ("tuff", 2), ("stone", 1), seed=31)
    drip = {"main": lambda a, b, d: NIGHT(a, b, d) if b > ROOF - 3 + h3(a, b, d, 105) * 4 else stalk(a, b, d),
            "lush": Pal(("moss_block", 3), ("mossy_cobblestone", 3), ("stone", 2), seed=32),
            "crystal": Pal(("amethyst_block", 5), ("calcite", 3), seed=33),
            "mine": ROCK["mine"]}
    drip["stone"] = lambda a, b, d: {"lush": drip["lush"], "crystal": crystal_rock,
                                     "mine": Pal(("dripstone_block", 6), ("stone", 2), seed=34)}[zone(a, d)](a, b, d)
    for gx in range(4, HALF, step):
        for gz in range(4, SZ, step):
            x, z = gx + int(h3(gx, 5, gz, 35) * step), gz + int(h3(gz, 6, gx, 36) * step)
            if x >= HALF - 2 or z >= SZ - 4 or keep_free(x, z) or taken(x, z):
                continue
            if x < 40 and trail_d(x, z) < 3.6:                # never on the trails of the spawn cavern
                continue
            y = floor_at(c, x, z)
            if y is None:
                continue
            theme = "main" if ell(x, z) < 1 else min(
                ((math.hypot((x - a) / rx, (z - b) / rz), t) for a, b, rx, rz, _, t in CAVES))[1]
            if theme != "main" and x < 40 and seg_dist(x, z, *SPAWN_AXIS) < 17:
                theme = "stone"
            # Only on level ground: a foot on a rise or against a crate made stepped heaps (owner, 2026-12-06).
            if any(floor_at(c, x + a, z + b) != y for a, b in ((-2, 0), (2, 0), (0, -2), (0, 2))):
                continue
            if any(abs(x - cx) < 5 and abs(z - cz) < 5 for cx, cz in CRATES):
                continue
            if any("leaves" in c.get(x + a, y, z + b) or "azalea" in c.get(x + a, y, z + b)
                   for a in (-2, -1, 0, 1, 2) for b in (-2, -1, 0, 1, 2)):
                continue                                      # not on a bush or the root tree's leaves
            top = ceiling(c, x, y + 1, z)
            if not is_full(c.get(x, top, z)) or not is_full(c.get(x + 1, top, z)) or "leaves" in c.get(x, top, z):
                continue                                      # hang only from rock, never from the root tree's leaves
            r, size = h3(x, 7, z, 37), 0.9 + h3(x, 8, z, 38) * 0.5
            room = top - y
            # One block per formation, not a patchwork of every block of the palette.
            block = drip[theme](x, y, z)
            solid = lambda a, b, d, block=block: block
            if r < 0.09 and room < 20:                        # a pillar from floor to ceiling
                for k in range(y, top + 1):
                    t = abs((k - y) / max(1, room) - 0.5) * 2
                    c.disc(x, k, z, size * (0.6 + 0.5 * t), solid, cond=lambda a, b, d: c.empty(a, b, d))
            elif r < 0.40:                                    # a stalagmite: slim foot, smooth taper, a point
                h = min(room - 4, 4 + int(h3(x, 9, z, 39) * (8 if theme == "main" else 4)))
                if h < 4:
                    continue
                for k in range(h):
                    t = k / h
                    c.disc(x, y + 1 + k, z, max(0.5, size * (1 - t) ** 0.8), solid,
                           cond=lambda a, b, d: c.empty(a, b, d))
                if theme in ("main", "stone", "mine") and c.empty(x, y + 1 + h, z) and c.empty(x, y + 2 + h, z):
                    c.set(x, y + 1 + h, z, "pointed_dripstone[vertical_direction=up,thickness=frustum]")
                    c.set(x, y + 2 + h, z, "pointed_dripstone[vertical_direction=up,thickness=tip]")
            if room > 11 and h3(x, 10, z, 40) < 0.6:          # a stalactite next to it
                h = 2 + int(h3(x, 11, z, 41) * min(9, room - 9))
                for k in range(h):
                    c.disc(x + 1, top - 1 - k, z, max(0.5, 1.6 * (1 - k / h) ** 1.3), solid, cond=lambda a, b, d: c.empty(a, b, d))
                if theme in ("main", "stone", "mine") and c.empty(x + 1, top - 1 - h, z):
                    c.set(x + 1, top - 1 - h, z, "pointed_dripstone[vertical_direction=down,thickness=tip]")


# --------------------------------------------------------------------------- a rolling floor
# The owner found the level floors "mega saai en vlak en kaal" (2026-12-06), and before that the one-block lumps
# "boulders in the paths". A floor of half-block steps does both: it rolls and rises into scree along the walls,
# yet every step is a slab, so it is walked without jumping, and trails, tunnels and spawns stay level.

SLAB = {"stone": "stone_slab", "andesite": "andesite_slab", "cobblestone": "cobblestone_slab", "tuff": "tuff_slab",
        "mossy_cobblestone": "mossy_cobblestone_slab", "cobbled_deepslate": "cobbled_deepslate_slab",
        "deepslate_tiles": "deepslate_tile_slab", "deepslate": "cobbled_deepslate_slab",
        "smooth_basalt": "tuff_slab", "calcite": "polished_tuff_slab"}
SLAB_OF_THEME = {"lush": "mossy_cobblestone_slab", "mine": "cobblestone_slab", "crystal": "cobbled_deepslate_slab",
                 "main": "tuff_slab", "deep": "cobbled_deepslate_slab"}
RISE = 3                     # at most three half blocks (one and a half) above the level floor


def theme_at(x, z, theme):
    return zone(x, z) if theme == "stone" else theme


def level_spot(x, z):
    """Where the floor must stay level: walkways, spawns, the flag, the stream, crates and landmarks."""
    if keep_free(x, z) or x > 106:
        return True
    if x < 40 and (trail_d(x, z) < 3.2 or stream_d(x, z) < 2.6
                   or min(math.hypot(x - s[0], z - s[2]) for s in SPAWNS[0]) < 6.5
                   or math.hypot(x - FLAGS[0][0], z - FLAGS[0][2]) < 7):
        return True
    if any(abs(x - cx) < 4 and abs(z - cz) < 4 for cx, cz in CRATES):
        return True
    return (math.hypot(x - TREE[0], z - TREE[1]) < 10 or math.hypot(x - POND[0], z - POND[1]) < 7
            or math.hypot(x - GEODE[0], z - GEODE[1]) < 12 or cave_d(x, z, 1) < 0.75
            or any(ledge_y(x + a, z + b, i) is not None for i in range(3) for a in (-1, 0, 1) for b in (-1, 0, 1)))


def relief(c: Canvas, air):
    cells = {}                                                    # (x, z) -> (floor y, theme)
    for (x, y, z), theme in air.items():
        if (x, y - 1, z) not in air and y - 1 in (W, G) and x < HALF - 2 and theme != "deep":
            if all(c.empty(x, y + k, z) for k in range(3)):
                cells[(x, z)] = (y - 1, theme)
    half = {}
    for (x, z), (f, theme) in cells.items():
        # stays level under anything low (a bridge, a deck) and holds its neighbours down too
        if level_spot(x, z) or not all(c.empty(x, f + k, z) for k in range(1, 6)):
            half[(x, z)] = 0
            continue
        wall = min((k for k in range(1, 5) for a, b in ((k, 0), (-k, 0), (0, k), (0, -k)) if (x + a, z + b) not in cells),
                   default=5)
        t = (fbm(x, z, 9, 131) - 0.47) * 7 + max(0, 4 - wall) * 0.9
        half[(x, z)] = max(0, min(RISE, round(t)))
    n4 = ((1, 0), (-1, 0), (0, 1), (0, -1))

    def slopes():
        """Level spots hold the floor down; elsewhere a cell is at most one half block above a neighbour."""
        changed = True
        while changed:
            changed = False
            for (x, z), h in half.items():
                lo = min((half[(x + a, z + b)] for a, b in n4 if (x + a, z + b) in half), default=h)
                if h > lo + 1:
                    half[(x, z)] = lo + 1
                    changed = True

    slopes()
    for _ in range(4):                    # no lone bumps or ridges: every step of a rise is two blocks wide both ways
        for level in range(RISE, 0, -1):
            for (x, z), h in half.items():
                up = lambda a, b: half.get((x + a, z + b), 0) >= level
                if h >= level and not ((up(1, 0) or up(-1, 0)) and (up(0, 1) or up(0, -1))):   # no 1-wide ridges
                    half[(x, z)] = level - 1
        slopes()
    for (x, z), h in half.items():
        if not h:
            continue
        f, theme = cells[(x, z)]
        top = f + h // 2
        for y in range(f + 1, top + 1):
            c.set(x, y, z, c.get(x, f, z))                       # the floor's own block, so its pattern carries on
        if h % 2:
            name = c.get(x, top, z).split("[")[0]
            c.set(x, top + 1, z, SLAB.get(name, SLAB_OF_THEME.get(theme_at(x, z, theme), "stone_slab")) + "[type=bottom]")


NATURAL_FLOOR = {"stone", "tuff", "andesite", "cobblestone", "gravel", "coarse_dirt", "packed_mud", "moss_block",
                 "mossy_cobblestone", "cobbled_deepslate", "smooth_basalt", "deepslate", "rooted_dirt", "dripstone_block"}


def floor_detail(c: Canvas, air):
    """Small things on the floor along the walls and on the rises, never on the walkways: dripstone tips, amethyst
    buds, glow lichen, moss carpet, leaf litter."""
    for (x, y, z), theme in air.items():
        if not c.empty(x, y, z) or not is_full(c.get(x, y - 1, z)) or x >= HALF - 2 or y > LEDGE:
            continue
        if keep_free(x, z) or (x < 40 and trail_d(x, z) < 2.6):
            continue
        near = sum(1 for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1), (2, 0), (-2, 0), (0, 2), (0, -2))
                   if not c.empty(x + a, y, z + b))
        r, clump = h3(x, y, z, 141), vnoise(x, z, 3, 142)
        if near == 0 and clump < 0.72:
            continue
        t = theme_at(x, z, theme)
        below = c.get(x, y - 1, z).split("[")[0]
        # buds and dripstone tips can be bumped into: only right against the rock, where nobody walks
        against = any(is_full(c.get(x + a, y, z + b)) and is_full(c.get(x + a, y + 1, z + b))
                      for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)))
        if not against and t != "lush":
            continue
        if t == "crystal" and r < 0.30:
            c.set(x, y, z, ("small_amethyst_bud", "medium_amethyst_bud")[int(h3(x, y, z, 143) * 2)] + "[facing=up]")
        elif t in ("mine", "main", "stone") and r < 0.22 and below in ("stone", "tuff", "andesite", "dripstone_block", "cobblestone"):
            c.set(x, y, z, "pointed_dripstone[vertical_direction=up,thickness=tip]")
        elif t in ("main", "mine") and r < 0.30 and below in NATURAL_FLOOR:
            c.set(x, y, z, "glow_lichen[down=true]")
        elif t == "lush" and r < 0.35 and below in ("moss_block", "grass_block"):
            c.set(x, y, z, ("leaf_litter[facing=north,segment_amount=4]", "moss_carpet")[int(h3(x, y, z, 144) * 2)])


def ground_cover(c: Canvas, air):
    lush = Pal(("moss_carpet", 4), ("short_grass", 4), ("fern", 3), ("azalea", 1), ("flowering_azalea", 1), seed=43)
    for (x, y, z), theme in air.items():
        if not c.empty(x, y, z) or not is_full(c.get(x, y - 1, z)):
            continue
        r, below = h3(x, y, z, 44), c.get(x, y - 1, z)
        if theme == "stone":                                  # the spawn cavern
            spot = trail_d(x, z) > 2 and not keep_free(x, z)
            if below.startswith(("moss_block", "grass_block")) and r < 0.30 and trail_d(x, z) > 1.6:
                c.set(x, y, z, Pal(("moss_carpet", 4), ("short_grass", 4), ("fern", 3), seed=47))
            elif spot and r < 0.10 and below.startswith(("amethyst", "calcite")):
                c.set(x, y, z, "amethyst_cluster[facing=up]")
            continue
        if keep_free(x, z):                                   # soft plants only, nothing to trip over
            if theme == "lush" and r < 0.22 and below.startswith(("moss_block", "grass")):
                c.set(x, y, z, Pal(("moss_carpet", 5), ("short_grass", 3), ("fern", 2), seed=46))
            continue
        if theme == "lush" and r < 0.28 and below.startswith(("moss_block", "grass")):
            c.set(x, y, z, lush)
        elif theme == "main" and y <= G + 2 and r < 0.12 and below == "moss_block":
            c.set(x, y, z, Pal(("moss_carpet", 4), ("fern", 2), seed=45))
        elif theme == "crystal" and r < 0.10 and below.startswith(("amethyst", "calcite")):
            c.set(x, y, z, "amethyst_cluster[facing=up]")


LIT = 11                     # block light every walking place has at least
EMIT = {"shroomlight": 15, "sea_lantern": 15, "lantern": 15, "ochre_froglight": 15, "pearlescent_froglight": 15,
        "verdant_froglight": 15, "cave_vines": 14, "cave_vines_plant": 14, "amethyst_cluster": 5, "large_amethyst_bud": 4,
        "end_rod": 14, "crying_obsidian": 10}


def stars(c: Canvas, air):
    """End rods of all sizes of sky: small white stars under the roof of the central cavern, clusters on the vein."""
    for (x, y, z), theme in sorted(air.items()):
        if theme != "main" or y < ROOF or not c.empty(x, y, z) or not is_full(c.get(x, y + 1, z)):
            continue
        r, above = h3(x, y, z, 118), c.get(x, y + 1, z)
        if above == "amethyst_block" and r < 0.22:
            c.set(x, y, z, "amethyst_cluster[facing=down]")
        elif r > 1 - 0.005 - 0.022 * max(0, fbm(x, z, 14, 119) - 0.45) * 4:
            c.set(x, y, z, "end_rod[facing=down]")


def lights(c: Canvas, air):
    """Invisible light blocks on a grid, then one more wherever a floor is still darker than LIT. Both halves at once."""
    lv = {}

    def spread(p, n):
        lv[p] = max(n, lv.get(p, 0))
        q = deque([p])
        while q:
            x, y, z = a = q.popleft()
            v = lv[a] - 1
            for i, j, k in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
                b = (x + i, y + j, z + k)
                if v > lv.get(b, 0) and not is_full(c.b.get(b)) and "sea_lantern" not in c.get(*b):
                    lv[b] = v
                    q.append(b)

    def put(p):
        for a in (p, (SX - 1 - p[0], p[1], SZ - 1 - p[2])):
            if c.empty(*a):
                c.set(*a, "light[level=15]")
                spread(a, 15)

    for p, s in list(c.b.items()):
        name, props = parse(s)
        if name in EMIT and not (name.startswith("cave_vines") and props.get("berries") != "true"):
            spread(p, EMIT[name])
    for x, y, z in sorted(air):
        if x % 6 == 2 and z % 6 == 2 and y % 5 == 4 and (air[x, y, z] != "main" or y < LEDGE - 2):
            put((x, y, z))
    for x, y, z in sorted(air):                               # a dim glow under the roof, so the tiles can be seen
        if air[x, y, z] == "main" and y > ROOF and x % 5 == 2 and z % 5 == 2 and (x, y + 3, z) not in air and (x, y + 2, z) in air:
            for a in ((x, y, z), (SX - 1 - x, y, SZ - 1 - z)):
                if c.empty(*a):
                    c.set(*a, "light[level=7]")
                    spread(a, 7)
    for x, y, z in sorted(air):
        if air[x, y, z] == "main" and y > LEDGE + 2:          # the sky of the central cavern keeps its own light
            continue
        thin = c.empty(x, y, z) or any(k in c.get(x, y, z) for k in ("lichen", "carpet", "litter", "dripstone", "bud"))
        if thin and c.empty(x, y + 1, z) and not c.empty(x, y - 1, z) and lv.get((x, y + 1, z), 0) < LIT:
            put((x, y + 1, z))


def spawn_cavern(c: Canvas, air):
    """The stream, and stores of the miners in the middle part."""
    bed = Pal(("gravel", 4), ("clay", 2), ("sea_lantern", 0.5), seed=115)
    for x in range(5, 18):
        for z in range(8, SZ - 8):
            if air.get((x, W + 1, z)) == "stone" and (x, W, z) not in air and stream_d(x, z) < 1 and c.empty(x, W + 1, z):
                if all(is_full(c.get(x + a, W, z + b)) or c.get(x + a, W, z + b) == "water" for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                    c.set(x, W - 1, z, bed)
                    c.set(x, W, z, "water")
    # crates only: the old pit-prop piles lay across the walkways (owner: "logs in the path")
    for x, z in CRATES:
        kind = "crates"
        y = floor_at(c, x, z)
        if y is None or keep_free(x, z):
            continue
        if any(floor_at(c, x + a, z + b) != y for a in (-1, 0, 1, 2) for b in (-1, 0, 1, 2)):
            continue                                          # never half sunk into a rise
        if kind == "crates":
            P.crate_stack(c, x, y + 1, z, w=2, d=2, h=2, seed=x + z)
            continue
        for k, n in ((0, 3), (1, 2)):                         # a pile of pit props
            for i in range(n):
                for j in range(4):
                    if c.empty(x + i - 1, y + 1 + k, z + j) and is_full(c.get(x + i - 1, y + k, z + j)):
                        c.set(x + i - 1, y + 1 + k, z + j, "spruce_log[axis=z]")


def spawn_marks(c: Canvas):
    for i, (x, _, z) in enumerate(SPAWNS[0]):
        x, z = int(x), int(z)
        for dx in range(-1, 3):
            for dz in (-1, 0, 1):
                c.column(x + dx, z + dz, W + 1, W + 3, "air")
                c.set(x + dx, W, z + dz, FLOOR["stone"])
        # a timber breastwork in front of every spawn point (was a heap of mixed rock: "boulders", owner 2026-12-06)
        for dz in (-2, -1, 0, 1, 2):
            if c.empty(x + 4, W + 1, z + dz) and is_full(c.get(x + 4, W, z + dz)):
                c.set(x + 4, W + 1, z + dz, "stripped_spruce_log[axis=z]")
                c.set(x + 4, W + 2, z + dz, "spruce_slab[type=bottom]")
        if i % 3 == 0:
            pz = next((z + o for o in (0, 2, -2) if trail_d(x - 3, z + o) > 2.6), None)   # never on a trail
            if pz is not None and is_full(c.get(x - 3, W, pz)):
                c.column(x - 3, pz, W + 1, W + 3, "stripped_spruce_log[axis=y]")
                c.allow(x - 3, W + 1, pz, x - 3, W + 1, pz, "lantern post with the team banner at a spawn", checks=("path",))
                c.set(x - 3, W + 4, pz, "lantern[hanging=false]")
                c.set(x - 2, W + 3, pz, "team_wall_banner[facing=east]")


def flag_place(c: Canvas):
    """The flag podium: solid floor under it, a lantern post on each side and the team banner behind it."""
    fx, fy, fz = int(FLAGS[0][0]), int(FLAGS[0][1]), int(FLAGS[0][2])
    for dx in range(-3, 3):
        for dz in range(-3, 4) if dx > -3 else range(-1, 2):
            c.column(fx + dx, fz + dz, W - 2, W, ROCK["stone"])
            c.column(fx + dx, fz + dz, W + 1, W + 4, "air")
    P.flag_podium(c, fx, fy, fz, stone="polished_deepslate", trim="deepslate_brick_stairs")
    for dz in (-3, 3):
        c.column(fx, fz + dz, W + 1, W + 2, "stripped_spruce_log[axis=y]")
        c.set(fx, W + 3, fz + dz, "lantern[hanging=false]")
    c.column(fx - 3, fz, W + 1, W + 2, "stripped_spruce_log[axis=y]")
    c.set(fx - 3, W + 3, fz, "sea_lantern")
    c.set(fx - 2, W + 2, fz, "team_wall_banner[facing=east]")


def build():
    c = CANVAS
    c.b.clear()
    c.allowed.clear()
    c.will_rotate = True   # trees and props must stay in the west half (it is turned onto the east)
    air = carve()
    rock(c, air)
    gallery(c)
    river(c)
    spire(c)
    ramp_mouth(c)
    high_bridge(c)
    low_bridge(c, 72)
    lush_cave(c, air)
    mine_cave(c, air)
    crystal_cave(c, air)
    relief(c, air)
    formations(c)
    timber_frames(c, air)
    tunnel_dressing(c, air)
    lane_chambers(c)
    way_marks(c, air)
    spawn_cavern(c, air)
    spawn_marks(c)
    flag_place(c)
    ground_cover(c, air)
    floor_detail(c, air)
    wall_clusters(c, air)
    glow_berries(c, air)
    stars(c, air)
    c.rotate_west_half()
    c.drop_floating()
    c.water_exits()
    c.fix_connections()
    lights(c, air)
