"""Kristaldiep (Crystal Deep): the opening event's cave map, for up to 16 players per team.

A cave complex, 240 x 180, fully closed. Built on the west half (team 0) and turned 180 degrees.
- centre: one very large cavern with a river, a crystal spire, a gallery along the wall halfway up, a high
  bridge from gallery to gallery past the spire (overpass) and low bridges over the river;
- north the lush cave, in the middle the old mine, south the amethyst cave, all linked by tunnels;
- two hidden highways far below: one from the spawn cavern under the mine and the river to the other side,
  one from the lush cave to the amethyst cave.
Teams start spread out over one wide cavern along the whole west (east) side.

The rock is only a shell around the open space (a solid block would be 2.6 million blocks).
"""
from __future__ import annotations

import math

import parts as P
from mcbuild import Canvas, Pal, fbm, h3, is_full
from woudfront import seg_dist

WORLD = "world"
SX, SY, SZ = 240, 50, 180
G = 10                       # floor (top block) of the central cavern
W = 12                       # floor of the other caves
ORIGIN = (4000, -63, 400)
HALF = SX // 2
CX, CZ = (SX - 1) / 2, (SZ - 1) / 2
SEED = 91
MODES = ["paintball:event"]
SHELL = 2

CANVAS = Canvas(SX, SY, SZ, SEED)

RX, RZ = 46.0, 38.0          # half axes of the central cavern
LEDGE = 22                   # floor of the gallery and the high bridge
DEEP = 2                     # floor of the highways
# side caves: x, z, half axes, height, theme
CAVES = [(64, 40, 23, 18, 15, "lush"), (54, 90, 15, 14, 10, "mine"), (62, 140, 23, 18, 16, "crystal")]
SPAWN_AXIS = ((22, 26), (22, 154))
# tunnels: theme, half width, height, then points (x, z, floor)
TUNNELS = [
    ("mine", 2.6, 5, [(32, 89.5, W), (46, 89.5, W)]),
    ("mine", 2.6, 5, [(64, 89.5, W), (74, 89.5, 11), (82, 89.5, G)]),
    ("lush", 2.6, 5, [(30, 44, W), (48, 40, W)]),
    ("crystal", 2.6, 5, [(30, 136, W), (46, 140, W)]),
    ("lush", 2.6, 5, [(76, 50, W), (86, 60, 11), (94, 68, G)]),
    ("crystal", 2.6, 5, [(76, 130, W), (84, 121, 11), (92, 112, G)]),
    ("stone", 2.3, 5, [(58, 54, W), (50, 66, W), (54, 80, W)]),
    ("stone", 2.3, 5, [(56, 100, W), (48, 114, W), (56, 126, W)]),
    ("lush", 3.0, 6, [(82, 36, W), (98, 26, W), (119.5, 24, W)]),            # outer lanes, across the middle
    ("crystal", 3.0, 6, [(80, 146, W), (98, 154, W), (119.5, 155, W)]),
    ("stone", 2.3, 5, [(104, 27, W), (108, 38, 11), (112, 54, G)]),          # from the outer lanes to the river
    ("stone", 2.3, 5, [(102, 153, W), (104, 140, 11), (106, 125, G)]),
    ("mine", 2.0, 4, [(60, 80, W), (68, 72, 17), (78, 70, LEDGE), (84, 73, LEDGE)]),        # up to the gallery
    ("deep", 1.8, 4, [(30, 110, W), (36, 106, 8), (44, 103, DEEP), (70, 97, DEEP), (100, 89.5, DEEP), (119.5, 89.5, DEEP)]),
    ("deep", 1.8, 4, [(96, 90.5, DEEP), (92, 100, 6), (86, 106, G)]),        # a way out in the cavern
    ("deep", 1.8, 4, [(50, 46, W), (42, 54, 7), (38, 64, DEEP), (38, 112, DEEP), (40, 124, 7), (48, 132, W)]),
]

SPAWNS = {0: [(14.5 + 6 * (i % 3), W + 1, 21.5 + 8 * i) for i in range(18)]}
SPAWNS[1] = [(SX - p[0], p[1], SZ - p[2]) for p in SPAWNS[0]]
FLAGS = {}
YAW = {0: -90.0, 1: 90.0}
POWERUPS = []
CLOSEUPS = {}
CHECKS = {"lush cave": (64, 40, W + 1, 8), "mine": (54, 90, W + 1, 8), "amethyst cave": (62, 140, W + 1, 8),
          "central west bank": (96, 89, G + 1, 8), "central east bank": (143, 89, G + 1, 8),
          "gallery north": (112, 56, LEDGE + 1, 6), "gallery south": (112, 123, LEDGE + 1, 6),
          "high bridge": (100, 89, LEDGE + 1, 5), "spire platform": (114, 89, LEDGE + 1, 4),
          "highway under the river": (115, 89, DEEP + 1, 4), "flank highway": (38, 90, DEEP + 1, 4),
          "north lane middle": (118, 24, W + 1, 3), "south lane middle": (118, 155, W + 1, 3)}

ROCK = {
    "stone": Pal(("stone", 5), ("andesite", 3), ("tuff", 3), ("cobblestone", 1), seed=1, scale=4),
    "lush": Pal(("stone", 3), ("moss_block", 5), ("mossy_cobblestone", 2), ("clay", 1), ("tuff", 2), seed=2, scale=4),
    "crystal": Pal(("calcite", 3), ("smooth_basalt", 4), ("amethyst_block", 3), ("tuff", 2), seed=3, scale=4),
    "mine": Pal(("stone", 10), ("andesite", 4), ("cobblestone", 3), ("coal_ore", 1), ("iron_ore", 0.6),
                ("copper_ore", 0.8), seed=4, scale=2),
    "deep": Pal(("deepslate", 5), ("cobbled_deepslate", 3), ("tuff", 2), ("deepslate_bricks", 1), seed=5, scale=3),
    "main": Pal(("deepslate", 3), ("tuff", 4), ("stone", 4), ("dripstone_block", 3), seed=6, scale=6),
}
FLOOR = {
    "stone": Pal(("stone", 3), ("gravel", 2), ("andesite", 3), ("cobblestone", 1), seed=11, scale=3),
    "lush": Pal(("moss_block", 6), ("grass_block[snowy=false]", 2), ("clay", 1), ("rooted_dirt", 1), seed=12, scale=4),
    "crystal": Pal(("calcite", 4), ("smooth_basalt", 3), ("tuff", 2), ("amethyst_block", 1), seed=13, scale=3),
    "mine": Pal(("gravel", 3), ("coarse_dirt", 3), ("cobblestone", 2), ("stone", 2), seed=14, scale=2),
    "deep": Pal(("cobbled_deepslate", 3), ("deepslate_tiles", 2), ("gravel", 1), seed=15, scale=2),
    "main": Pal(("tuff", 3), ("moss_block", 3), ("stone", 3), ("dripstone_block", 3), ("gravel", 1), seed=16, scale=7),
}
GLOW = {"stone": "ochre_froglight[axis=y]", "lush": "shroomlight", "crystal": "pearlescent_froglight[axis=y]",
        "mine": "shroomlight", "deep": "verdant_froglight[axis=y]", "main": "sea_lantern"}
PLANK = Pal(("spruce_planks", 4), ("dark_oak_planks", 1), ("stripped_spruce_wood[axis=x]", 1), seed=20)


def river_x(z):
    """Odd around the centre, so the river is its own rotated partner."""
    return CX + 9 * math.sin((z - CZ) / 16)


def ell(x, z):
    """Normalised distance from the centre of the central cavern (1 = its wall), a bit ragged."""
    return math.hypot((x - CX) / RX, (z - CZ) / RZ) + (fbm(x, z, 12, SEED) - 0.5) * 0.10 * min(1, abs(x - CX) / 10)


# --------------------------------------------------------------------------- carving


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
            for cx, cz, rx, rz, h, theme in CAVES:
                d = math.hypot((x - cx) / rx, (z - cz) / rz) + (fbm(x, z, 10, SEED + 2) - 0.5) * 0.35
                if d < 1:
                    bump = round((fbm(x, z, 11, SEED + 3) - 0.5) * 3 * min(1, (1 - d) * 4))
                    span(x, z, W + bump, round(W + 4 + (h - 4) * math.sqrt(1 - d * d)), theme)
            d = (seg_dist(x, z, *SPAWN_AXIS) + (fbm(x, z, 13, SEED + 4) - 0.5) * 7) / 15.0
            if d < 1 and x > 5:
                span(x, z, W, round(W + 5 + 9 * math.sqrt(1 - d * d)), "stone")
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
                c.set(*p, ROCK[theme])
    # the open space touching the middle from the other side needs its shell in this half too
    for (x, y, z), theme in air.items():
        if x < HALF - SHELL - 1:
            continue
        ox, oz = SX - 1 - x, SZ - 1 - z
        for a, b, d in around:
            p = (ox + a, y + b, oz + d)
            if p[0] < HALF and p not in c.b and not is_air(p):
                c.set(*p, ROCK[theme])
    for (x, y, z), theme in air.items():
        if (x, y - 1, z) not in air:
            c.set(x, y - 1, z, FLOOR[theme])
        elif (x, y + 1, z) not in air and y > 5 and h3(x, y, z, 22) < 0.012:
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
                    c.set(x, y, z, FLOOR["main"] if y == LEDGE else ROCK["main"])
                if e < 0.875 and h3(x // 3, 0, z // 3, 23) < 0.6:
                    c.set(x, LEDGE + 1, z, "tuff_bricks")
            elif e > 0.73:
                a = math.atan2((z - CZ) / RZ, (x - CX) / RX) % (2 * math.pi)
                t = (a - 1.72) / 1.2
                if 0 <= t <= 1.06:
                    y = G + round(min(1, t) * (LEDGE - G))
                    for k in range(max(G + 1, y - 2), y + 1):
                        c.set(x, k, z, FLOOR["main"] if k == y else ROCK["main"])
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
                c.set(x, G - 2, z, bed)
                c.set(x, G - 1, z, "water")
                c.set(x, G, z, "air")
            elif d < 5:
                c.set(x, G, z, Pal(("gravel", 2), ("mossy_cobblestone", 2), ("moss_block", 2), seed=26))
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
    gem = Pal(("amethyst_block", 6), ("calcite", 2), ("smooth_basalt", 1), ("pearlescent_froglight[axis=y]", 0.7), seed=27)
    for x in range(106, HALF):
        for z in range(76, 104):
            d = math.hypot(x - CX, z - CZ)
            for y in range(G - 2, SY - 8):
                r = 6.5 - (y - G) * 0.17 + (h3(x // 2, y // 4, z // 2, 28) - 0.5) * 1.2
                if d <= max(1.4, r):
                    c.set(x, y, z, gem)
                elif LEDGE - 4 <= y < LEDGE and d <= 4.6 + (y - LEDGE + 5):
                    c.set(x, y, z, ROCK["main"])
            if 3.2 < d <= 9.4:
                c.set(x, LEDGE, z, Pal(("polished_tuff", 3), ("tuff_bricks", 3), ("calcite", 1), seed=29))
                for k in (1, 2, 3):
                    if d > 4.4:
                        c.set(x, LEDGE + k, z, "air")
                if d > 8.6 and abs(z - CZ) > 3:
                    c.set(x, LEDGE + 1, z, "tuff_brick_wall")
    # smaller crystals on the banks and along the wall
    for x0, dz, h, lean in ((104, -11, 9, 1), (104, 12, 7, -1), (88, -20, 8, 1), (90, 14, 6, 1), (100, -27, 7, -1),
                            (101, 26, 8, 1), (84, -10, 5, -1)):
        for i in range(h):
            c.disc(x0 + lean * (i // 3), G + 1 + i, round(CZ) + dz, max(0.6, 2.4 - i * 0.24), gem)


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


# --------------------------------------------------------------------------- dressing


def timber_frames(c: Canvas, air):
    """Pit props in the straight mine tunnels, and a rail track."""
    for x1, x2 in ((34, 45), (66, 81)):
        for x in range(x1, x2):
            f = next((y for y in range(W + 2, G - 1, -1) if is_full(c.get(x, y, 89))), W)
            if (x - x1) % 5 == 1:
                for z in (87, 92):
                    c.column(x, z, f + 1, f + 4, "spruce_log[axis=y]")
                c.box(x, f + 5, 87, x, f + 5, 92, "spruce_log[axis=z]")
                c.set(x, f + 4, 88, "lantern[hanging=true]")
            elif x < 46:
                c.set(x, f + 1, 90, "rail[shape=east_west]")
    cx, cz = 54, 90
    for dx, dz in ((-7, -6), (6, -7), (-6, 7), (7, 6)):
        y = floor_at(c, cx + dx, cz + dz)
        if y is not None:
            P.crate_stack(c, cx + dx, y + 1, cz + dz, w=2, d=2, h=2, seed=dx * 3 + dz)
    for dx, dz in ((0, -8), (1, 8), (-3, 0), (4, 2)):
        y = floor_at(c, cx + dx, cz + dz)
        if y is not None:
            c.blob(cx + dx, y + 1, cz + dz, 1.9, 1.7, 1.6, ROCK["mine"], rough=0.4, seed=dx + 30)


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


def formations(c: Canvas):
    """Pillars, stalagmites and stalactites on a jittered grid: the cover of the open caves."""
    step = 6
    drip = {"main": Pal(("dripstone_block", 5), ("tuff", 2), ("stone", 1), seed=31),
            "lush": Pal(("moss_block", 3), ("mossy_cobblestone", 3), ("stone", 2), seed=32),
            "crystal": Pal(("amethyst_block", 5), ("calcite", 3), seed=33),
            "stone": Pal(("dripstone_block", 3), ("stone", 3), ("andesite", 2), seed=34), "mine": ROCK["mine"]}
    for gx in range(4, HALF, step):
        for gz in range(4, SZ, step):
            x, z = gx + int(h3(gx, 5, gz, 35) * step), gz + int(h3(gz, 6, gx, 36) * step)
            if x >= HALF - 2 or z >= SZ - 4 or keep_free(x, z):
                continue
            y = floor_at(c, x, z)
            if y is None:
                continue
            theme = "main" if ell(x, z) < 1 else min(
                ((math.hypot((x - a) / rx, (z - b) / rz), t) for a, b, rx, rz, _, t in CAVES))[1]
            if theme != "main" and x < 40 and seg_dist(x, z, *SPAWN_AXIS) < 17:
                theme = "stone"
            top = ceiling(c, x, y + 1, z)
            r, size = h3(x, 7, z, 37), 1.5 + h3(x, 8, z, 38) * 1.5
            room = top - y
            if r < 0.09 and room < 20:                        # a pillar from floor to ceiling
                for k in range(y, top + 1):
                    t = abs((k - y) / max(1, room) - 0.5) * 2
                    c.disc(x, k, z, size * (0.6 + 0.5 * t), drip[theme], cond=lambda a, b, d: c.empty(a, b, d))
            elif r < 0.46:                                    # a stalagmite
                h = min(room - 4, 3 + int(h3(x, 9, z, 39) * (9 if theme == "main" else 4)))
                for k in range(h):
                    c.disc(x, y + 1 + k, z, max(0.5, size * 1.15 * (1 - k / h)), drip[theme], cond=lambda a, b, d: c.empty(a, b, d))
            if room > 11 and h3(x, 10, z, 40) < 0.6:          # a stalactite next to it
                h = 2 + int(h3(x, 11, z, 41) * min(9, room - 9))
                for k in range(h):
                    c.disc(x + 1, top - 1 - k, z, max(0.5, 2.0 * (1 - k / h)), drip[theme], cond=lambda a, b, d: c.empty(a, b, d))


def curtains(c: Canvas, air):
    """Moss and roots hang over the mouths of the hidden highways (players walk through them)."""
    for (mx, mz) in ((31, 109), (49, 47), (47, 131), (87, 105)):
        for x in range(mx - 2, mx + 3):
            for z in range(mz - 2, mz + 3):
                for y in range(W + 8, G, -1):
                    if c.empty(x, y, z) and is_full(c.get(x, y + 1, z)) and h3(x, y, z, 42) < 0.7:
                        c.set(x, y, z, "hanging_roots")
                        break


def ground_cover(c: Canvas, air):
    lush = Pal(("moss_carpet", 4), ("short_grass", 4), ("fern", 3), ("azalea", 1), ("flowering_azalea", 1), seed=43)
    for (x, y, z), theme in air.items():
        if not c.empty(x, y, z) or not is_full(c.get(x, y - 1, z)) or keep_free(x, z):
            continue
        r, below = h3(x, y, z, 44), c.get(x, y - 1, z)
        if theme == "lush" and r < 0.28 and below.startswith(("moss", "grass")):
            c.set(x, y, z, lush)
        elif theme == "main" and y <= G + 2 and r < 0.12 and below.startswith("moss"):
            c.set(x, y, z, Pal(("moss_carpet", 4), ("fern", 2), ("azalea", 1), seed=45))
        elif theme == "crystal" and r < 0.05 and below.startswith(("amethyst", "calcite")):
            c.set(x, y, z, "amethyst_cluster[facing=up]")


def lights(c: Canvas, air):
    """Invisible light blocks on a grid in the open space, so opponents can be seen everywhere."""
    for (x, y, z), theme in air.items():
        if x % 6 == 2 and z % 6 == 2 and y % 6 == (3 if theme == "deep" else 1) and c.empty(x, y, z):
            c.set(x, y, z, f"light[level={9 if theme == 'deep' else 12}]")


def spawn_marks(c: Canvas):
    for i, (x, _, z) in enumerate(SPAWNS[0]):
        x, z = int(x), int(z)
        for dx in range(-1, 3):
            for dz in (-1, 0, 1):
                c.column(x + dx, z + dz, W + 1, W + 3, "air")
                c.set(x + dx, W, z + dz, FLOOR["stone"])
        for dz in (-2, -1, 0, 1, 2):                          # a half wall in front of every spawn point
            if c.empty(x + 4, W + 1, z + dz) and is_full(c.get(x + 4, W, z + dz)):
                c.set(x + 4, W + 1, z + dz, ROCK["stone"])
                if abs(dz) < 2:
                    c.set(x + 4, W + 2, z + dz, "cobblestone_slab[type=bottom]")
        if i % 3 == 0:
            if is_full(c.get(x - 3, W, z)):
                c.column(x - 3, z, W + 1, W + 3, "stripped_spruce_log[axis=y]")
                c.set(x - 3, W + 4, z, "lantern[hanging=false]")
                c.set(x - 2, W + 3, z, "team_wall_banner[facing=east]")


def build():
    c = CANVAS
    c.b.clear()
    air = carve()
    rock(c, air)
    gallery(c)
    river(c)
    spire(c)
    ramp_mouth(c)
    high_bridge(c)
    low_bridge(c, 72)
    formations(c)
    timber_frames(c, air)
    spawn_marks(c)
    curtains(c, air)
    ground_cover(c, air)
    c.rotate_west_half()
    c.drop_floating()
    c.fix_connections()
    west = {p: t for p, t in air.items()}
    lights(c, west)
    for (x, y, z), s in [(p, s) for p, s in c.b.items() if s.startswith("light[")]:
        q = (SX - 1 - x, y, SZ - 1 - z)
        if c.empty(*q):
            c.set(*q, s)
