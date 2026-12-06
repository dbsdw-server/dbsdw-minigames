"""Maanwoud (Moon Forest): the opening event's big forest map, for up to 16 players per team.

A mystical forest, 240 x 180. Built on the west half (team 0) and turned 180 degrees for team 1.
- centre: the moon temple on terraces, with a gallery, a moon gate in a well and a crypt under it;
- four hollow giant trees per half with a platform, joined by bridges (the overpass of both outer lanes);
- north lane: open meadow with a druid circle (long range); south lane: the glowing mushroom hollow
  and a hollow log (close range); middle: the crooked witch's tower, the brook and the temple.
Teams start spread out between the trees along the whole west (east) side: there is no base.
"""
from __future__ import annotations

import math

import parts as P
from mcbuild import Canvas, Grad, Pal, centre_blend, edge_dist, fbm, h3
from woudfront import poly_dist, rect_dist, seg_dist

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
TOWER = (48, 92)
HOLLOW = (56, 152, 17)       # x, z, radius of the mushroom hollow
DRUID = (100, 17, 9)
LOG = (78, 126, 14)          # x, z, length of the hollow log (along x)
BROOK = [(34, 76), (46, 72), (58, 78), (70, 90), (74, 101), (90, 106), (102, 124)]
POND = (102, 126, 6)
PATHS = [
    [(14, 34), (36, 24), (58, 24), (82, 32), (102, 33), (119, 34)],
    [(14, 90), (34, 88), (46, 82), (64, 82), (80, 80), (96, 89.5)],
    [(14, 144), (34, 136), (54, 134), (76, 136), (98, 138), (119, 145)],
    [(36, 24), (30, 56), (34, 88), (30, 112), (34, 136)],
    [(82, 32), (76, 56), (80, 80), (74, 112), (76, 136)],
]
CRYPT_Z = (88, 91)           # the tunnel under the temple runs along x at these z
CRYPT_X = 84                 # where its ramp starts

SPAWNS = {0: [(10.5 + 6 * (i % 3), G + 1, 16.5 + 8.6 * i) for i in range(18)]}
SPAWNS = {0: [(x, y, float(int(z)) + 0.5) for x, y, z in SPAWNS[0]]}
SPAWNS[1] = [(SX - p[0], p[1], SZ - p[2]) for p in SPAWNS[0]]
FLAGS = {}
YAW = {0: -90.0, 1: 90.0}
POWERUPS = []
CLOSEUPS = {"temple": (88, 60, 152, 120), "tree": (48, 20, 100, 78), "hollow": (36, 130, 78, 174),
            "tower": (34, 76, 66, 108), "druid": (84, 2, 118, 34), "spawn": (0, 60, 40, 120)}

# Reachable on foot (name: x, z, y, radius); ladders do not count in the walkable check.
CHECKS = {"platform 1": (*TREES[0], DECK + 1, 7), "platform 2": (*TREES[1], DECK + 1, 7),
          "platform 3": (*TREES[2], DECK + 1, 7), "platform 4": (*TREES[3], DECK + 1, 7),
          "gallery": (104, 78, DECK + 1, 6), "tower floor 2": (TOWER[0] + 1, TOWER[1], DECK + 1, 4),
          "crypt": (110, 89, G - 5, 8), "temple top": (112, 74, G + 4, 5), "hollow": (56, 152, G - 3, 10),
          "hollow log": (LOG[0] + 6, LOG[1], G + 1, 3)}

GRASS = "grass_block[snowy=false]"
PODZOL = "podzol[snowy=false]"
BARK = Pal(("dark_oak_wood[axis=y]", 5), ("spruce_wood[axis=y]", 2), ("stripped_dark_oak_wood[axis=y]", 1), seed=2)
ROOT = Pal(("dark_oak_wood[axis=y]", 5), ("moss_block", 2), ("muddy_mangrove_roots[axis=y]", 1), seed=3, scale=2)
CANOPY = Pal((P.leaves("azalea"), 4), (P.leaves("flowering_azalea"), 2), (P.leaves("dark_oak"), 4),
             (P.leaves("oak"), 2), seed=4, scale=3)
PLANK = Pal(("dark_oak_planks", 4), ("spruce_planks", 2), ("stripped_dark_oak_wood[axis=x]", 1), seed=5)
STONE = [Pal(("mossy_cobblestone", 3), ("mossy_stone_bricks", 3), ("moss_block", 1), seed=6),
         Pal(("stone_bricks", 4), ("mossy_stone_bricks", 2), ("andesite", 1), ("cracked_stone_bricks", 1), seed=7),
         Pal(("stone_bricks", 5), ("polished_andesite", 2), ("diorite", 1), ("cracked_stone_bricks", 2), seed=8)]


def dist(x, z, a):
    return math.hypot(x - a[0], z - a[1])


def temple_r(x, z):
    return math.hypot(x - CX, z - CZ)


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
    return n + max(0, 7 - edge) * 0.9


_smooth_height = centre_blend(_height, SX, SZ)


def height(x, z):
    """Ground height; blended at the centre line so the turned east half meets it without a step."""
    return G + round(_smooth_height(x, z))


def terrain(c: Canvas):
    floor = Pal((GRASS, 6), ("moss_block", 3), (PODZOL, 2), ("rooted_dirt", 1), seed=10, scale=5)
    shade = Pal((PODZOL, 4), ("moss_block", 4), ("rooted_dirt", 2), (GRASS, 1), seed=11, scale=4)
    glow = Pal(("mycelium[snowy=false]", 5), ("moss_block", 2), (PODZOL, 1), seed=12, scale=3)
    path = Pal(("dirt_path", 4), ("mossy_cobblestone", 2), ("coarse_dirt", 2), ("gravel", 1), seed=13, scale=2)
    bed = Pal(("gravel", 3), ("clay", 1), ("moss_block", 2), ("prismarine", 1), seed=14, scale=2)
    bank = Pal(("moss_block", 3), ("gravel", 1), ("mud", 2), ("mossy_cobblestone", 1), seed=15, scale=2)
    for x in range(HALF):
        for z in range(SZ):
            h = height(x, z)
            b = min(poly_dist(x, z, BROOK) - 0.0, max(0.0, dist(x, z, POND) - POND[2] + 2.2))
            if b < 2.4:
                c.column(x, z, 0, G - 3, "stone")
                c.set(x, G - 2, z, bed)
                c.set(x, G - 1, z, "water")
                continue
            c.column(x, z, 0, max(0, h - 4), "stone")
            c.column(x, z, max(1, h - 3), h - 1, "dirt")
            if b < 4.2:
                top = bank
            elif min(poly_dist(x, z, p) for p in PATHS) < 1.7 + 0.8 * h3(x, 1, z, 16):
                top = path
            elif dist(x, z, HOLLOW) < HOLLOW[2] + 1:
                top = glow
            else:
                top = shade if fbm(x, z, 22, SEED + 5) > 0.54 else floor
            c.set(x, h, z, top)


def footbridges(c: Canvas):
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
                c.set(x, y, z, STONE[1])
                if abs(i) > 3 or abs(w) == 2:
                    for k in range(G - 1 if abs(i) > 4 else y - 1, y):
                        c.set(x, k, z, STONE[0])
                if abs(w) == 2 and abs(i) <= 4:
                    c.set(x, y + 1, z, "mossy_stone_brick_wall")


# --------------------------------------------------------------------------- the moon temple


def gallery_gap(a):
    """The gallery is broken on two opposite sides (the angle is taken modulo a half turn)."""
    return 2.15 < (a % math.pi) < 2.65


def temple(c: Canvas):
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
            c.set(x, G + 1, z, STONE[0])
            if x % 2:
                c.set(x, G + 2, z, "mossy_stone_brick_slab[type=bottom]")


# --------------------------------------------------------------------------- giant trees and bridges


def giant_tree(c: Canvas, cx, cz, seed):
    """Hollow trunk with two doorways, a ladder to the platform at DECK, and a wide canopy above it."""
    r0 = 4.0
    peak = DECK + 18
    for y in range(G - 2, peak):
        r = r0 + max(0, 3 - (y - G) * 0.6) * 0.5 - max(0, y - DECK) * 0.09
        for x in range(cx - 7, cx + 8):
            for z in range(cz - 7, cz + 8):
                d = math.hypot(x - cx, z - cz)
                if d <= r + (h3(x, y // 3, z, seed) - 0.5) * 0.7:
                    c.set(x, y, z, BARK)
    for k in range(7):                                   # roots
        a = k * 2 * math.pi / 7 + h3(cx, k, cz, seed)
        for i in range(3, 10):
            x, z = round(cx + i * math.cos(a)), round(cz + i * math.sin(a))
            top = G + max(0, round(4.5 - i * 0.55))
            for dx, dz in ((0, 0), (1, 0), (0, 1)):
                c.column(x + dx, z + dz, G - 1, top, ROOT)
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
    c.disc(cx, G, cz, 2.4, PLANK)
    for x in range(cx - 8, cx + 9):                      # platform and railing
        for z in range(cz - 8, cz + 9):
            d = math.hypot(x - cx, z - cz)
            if d <= 7.4 and not (d > 2.4 and c.get(x, DECK, z) != "air"):
                c.set(x, DECK, z, PLANK)
            if 6.6 < d <= 7.4:
                c.set(x, DECK + 1, z, "dark_oak_fence")
    for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):    # braces under the platform, doors at the top
        for i in range(3, 7):
            c.set(cx + dx * i, DECK - 7 + i, cz + dz * i, "dark_oak_wood[axis=y]")
            c.set(cx + dx * i, DECK - 8 + i, cz + dz * i, "dark_oak_wood[axis=y]")
        for i in range(2, 6):
            for w in (-1, 0, 1):
                for y in (DECK + 1, DECK + 2, DECK + 3):
                    c.set(cx + dx * i + dz * w, y, cz + dz * i + dx * w, "air")
    for y in range(G + 1, DECK + 1):
        c.set(cx, y, cz - 3, "dark_oak_wood[axis=y]")
        c.set(cx, y, cz - 2, "ladder[facing=south]")
    for i, (dx, dz) in enumerate(((5, 5), (-5, 5), (5, -5), (-5, -5))):  # low cover on the platform
        c.set(cx + dx - (dx > 0) * 1, DECK + 1, cz + dz, P.SANDBAG if i % 2 else "dark_oak_planks")
        c.set(cx + dx - (dx > 0) * 1, DECK + 2, cz + dz, "dark_oak_slab[type=bottom]")
    for k in range(6):                                   # branches with leaf clouds and a light in each
        a = k * math.pi / 3 + h3(cz, k, cx, seed) * 0.6
        L = 8 + h3(cx, k, cz, seed + 1) * 4
        y0, y1 = DECK + 8 + k % 3, DECK + 13 + (k % 3) * 2
        ex, ez = cx + L * math.cos(a), cz + L * math.sin(a)
        c.beam(cx, y0, cz, round(ex), y1, round(ez), "dark_oak_wood[axis=y]")
        c.beam(cx, y0 + 1, cz, round(ex), y1 + 1, round(ez), "dark_oak_wood[axis=y]")
        c.blob(ex, y1 + 1, ez, 6.5, 3.8, 6.5, CANOPY, rough=0.3, seed=seed + k)
        c.set(round(ex), y1 - 2, round(ez), "shroomlight")
        c.set(round(ex), y1 - 1, round(ez), "dark_oak_wood[axis=y]")
        c.set(round(ex), y1, round(ez), "dark_oak_wood[axis=y]")
    c.blob(cx, peak, cz, 8, 4.5, 8, CANOPY, rough=0.3, seed=seed + 9)


def sky_bridge(c: Canvas, a, b):
    """Plank bridge from deck to deck, three wide, sagging in the middle. Only its west half is drawn."""
    length = dist(a[0], a[1], b)
    ux, uz = (b[0] - a[0]) / length, (b[1] - a[1]) / length
    sag = 1 if length < 45 else 2
    # trees: from their platform; the tower: from its wall; the temple: right onto the gallery
    cut_b = 5.5 if b in TREES or b in MIRROR else 4.0 if b == TOWER else -1.5
    for x in range(max(0, int(min(a[0], b[0])) - 3), min(HALF, int(max(a[0], b[0])) + 4)):
        for z in range(int(min(a[1], b[1])) - 3, int(max(a[1], b[1])) + 4):
            s = (x - a[0]) * ux + (z - a[1]) * uz
            w = abs((x - a[0]) * uz - (z - a[1]) * ux)
            if not 5.5 <= s <= length - cut_b or w > 2.4:
                continue
            y = DECK - round(sag * math.sin(math.pi * s / length))
            c.set(x, y, z, PLANK)
            for k in (1, 2, 3):
                c.set(x, y + k, z, "air")
            if w > 1.6:
                c.set(x, y + 1, z, "dark_oak_fence")
                if int(s) % 11 == 0 and w > 2.0:
                    c.set(x, y + 1, z, "dark_oak_wood[axis=y]")
                    c.set(x, y + 2, z, "soul_lantern[hanging=false]")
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
                if x < HALF and c.get(x, DECK + 1, z).startswith(("dark_oak_fence", "dark_oak_planks")):
                    c.set(x, DECK + 1, z, "air")


# --------------------------------------------------------------------------- landmarks


def witch_tower(c: Canvas):
    """A crooked round tower: every floor is shifted a little, with a pointed roof of warped wood."""
    cx, cz = TOWER
    wall = [STONE[0], STONE[1], Pal(("mud_bricks", 3), ("packed_mud", 2), ("stripped_spruce_wood[axis=y]", 1), seed=40)]
    shift = (0, 0, 1, 2)
    for f in range(4):
        x0, y0 = cx + shift[f], G + f * 6
        r = 5.6 if f < 2 else 5.0 + (f == 3) * 0.8
        for x in range(x0 - 7, x0 + 8):
            for z in range(cz - 7, cz + 8):
                d = math.hypot(x - x0, z - cz)
                if d > r:
                    continue
                c.set(x, y0, z, PLANK if f else STONE[1])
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
        c.set(cx, y, cz - 4, "dark_oak_wood[axis=y]")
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


def mushroom_hollow(c: Canvas):
    red = Pal(("red_mushroom_block", 7), ("mushroom_stem", 1), seed=45)
    teal = Pal(("warped_wart_block", 6), ("verdant_froglight[axis=y]", 1), seed=46)
    brown = Pal(("brown_mushroom_block", 6), ("ochre_froglight[axis=y]", 1), seed=47)
    hx, hz, _ = HOLLOW
    for i, (dx, dz, h, r, cap) in enumerate((
            (0, 0, 12, 7.2, teal), (-10, -5, 8, 4.6, red), (9, -7, 7, 4.4, brown), (8, 8, 9, 5.0, red),
            (-8, 8, 6, 3.6, teal), (0, -12, 5, 3.0, brown), (-1, 12, 5, 2.8, red), (14, 1, 5, 3.0, teal),
            (-14, 2, 5, 2.8, brown), (4, -3, 4, 2.2, red), (-5, 2, 4, 2.4, brown))):
        mushroom(c, hx + dx, hz + dz, h, r, cap, 48 + i)


def druid_circle(c: Canvas):
    dx0, dz0, r = DRUID
    tall = Grad([STONE[0], Pal(("stone", 2), ("andesite", 2), ("tuff", 1), seed=50), Pal("stone", "calcite", seed=51)], G, G + 7, seed=52)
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
                c.line(x + ox, G + 7, z + oz, x2 + ox, G + 7, z2 + oz, STONE[1])
    c.disc(dx0, G, dz0, 4.4, Pal("mossy_cobblestone", "stone_bricks", "moss_block", seed=54))
    c.box(dx0 - 1, G + 1, dz0 - 1, dx0 + 1, G + 1, dz0, "chiseled_stone_bricks")
    c.set(dx0, G + 2, dz0, "amethyst_block")
    c.set(dx0, G + 3, dz0, "amethyst_cluster[facing=up]")


def hollow_log(c: Canvas):
    x0, z0, n = LOG
    for x in range(x0, x0 + n):
        for z in range(z0 - 5, z0 + 6):
            for y in range(G, G + 9):
                d = math.hypot(z - z0, y - (G + 3.4))
                if d <= 4.5 + (h3(x // 2, y, z, 55) - 0.5) * 0.5:
                    if d < 3.2 and y > G:
                        c.set(x, y, z, "air")
                    elif not (n // 2 - 2 < x - x0 < n // 2 + 2 and z > z0 and y > G):  # a broken side in the middle
                        c.set(x, y, z, Pal(("dark_oak_wood[axis=x]", 5), ("moss_block", 2), ("stripped_dark_oak_wood[axis=x]", 1), seed=56))
        if (x - x0) % 6 == 3:
            c.set(x, G + 6, z0, "shroomlight")


def stone_arch(c: Canvas, x, z, along="x"):
    """A mossy arch over a path that runs along `along`."""
    for w in range(-5, 6):
        for d in (0, 1):
            px, pz = (x + d, z + w) if along == "x" else (x + w, z + d)
            y = c.top_solid(px, pz)
            lift = 7 - round(abs(w) ** 2 * 0.12)
            if abs(w) >= 4:
                c.column(px, pz, y, G + lift + 1, Grad([STONE[0], STONE[1]], G, G + 8, seed=57))
            else:
                c.column(px, pz, G + lift, G + lift + 1, STONE[1])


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


def forest(c: Canvas):
    step = 6
    for gx in range(0, HALF, step):
        for gz in range(0, SZ, step):
            x = gx + int(h3(gx, 5, gz, 60) * step)
            z = gz + int(h3(gz, 6, gx, 61) * step)
            if x >= HALF - 4 or z >= SZ:
                continue
            border = x < 6 or z < 6 or z > SZ - 7
            if not border and (blocked(x, z) or near_spawn(x, z, 3.2)):
                continue
            meadow = z < 46 and x > 74
            dens = 0.97 if border else 0.1 if meadow else 0.22 + 0.5 * fbm(x, z, 26, SEED + 2)
            y = c.top_solid(x, z) + 1
            r = h3(x, 7, z, 62)
            s = x * 7 + z
            if r > dens:
                k = h3(x, 8, z, 63)
                if k < 0.45:
                    P.bush(c, x, y, z, r=1.5 + h3(x, 9, z, 64), kind="oak", seed=s)
                elif k < 0.75:
                    P.boulder(c, x, y, z, r=1.7 + h3(x, 9, z, 65) * 1.2, seed=s)
                else:
                    P.fallen_log(c, x, y, z, length=5, axis="z" if k < 0.88 else "x", kind="dark_oak", seed=s)
                continue
            k = h3(x, 10, z, 66)
            if border and k < 0.6:
                P.spruce(c, x, y, z, height=12 + int(h3(x, 1, z, 67) * 7), seed=s)
            elif k < 0.18:
                P.oak(c, x, y, z, height=7 + int(h3(x, 1, z, 68) * 3), r=3.4, kind="cherry", seed=s)
            elif k < 0.36:
                P.oak(c, x, y, z, height=8 + int(h3(x, 1, z, 69) * 4), r=3.2, kind="pale_oak", seed=s)
            elif k < 0.52:
                P.birch(c, x, y, z, height=8 + int(h3(x, 1, z, 70) * 3), seed=s)
            elif k < 0.66:
                P.spruce(c, x, y, z, height=11 + int(h3(x, 1, z, 71) * 5), seed=s)
            else:
                P.oak(c, x, y, z, height=7 + int(h3(x, 1, z, 72) * 4), r=3.3, kind="dark_oak", seed=s)
            for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):     # thick foot: cover and roots
                if h3(x + dx, 0, z + dz, 73) < 0.5 and c.empty(x + dx, y, z + dz) and not c.empty(x + dx, y - 1, z + dz):
                    c.set(x + dx, y, z + dz, ROOT)


def spawn_cover(c: Canvas):
    """Each spawn point has a mossy half wall in front of it and a small shrine lamp in team colour nearby."""
    for i, (x, _, z) in enumerate(SPAWNS[0]):
        x, z = int(x), int(z)
        for dx in range(-2, 4):                          # level ground, nothing at head height
            for dz in range(-2, 3):
                if math.hypot(dx, dz) < 2.6:
                    c.column(x + dx, z + dz, G + 1, G + 5, "air")
                    c.set(x + dx, G, z + dz, "moss_block")
        for dz in (-2, -1, 0, 1, 2):
            y = c.top_solid(x + 4, z + dz) + 1
            c.set(x + 4, y, z + dz, STONE[0])
            if abs(dz) < 2:
                c.set(x + 4, y + 1, z + dz, STONE[0] if dz else "mossy_stone_brick_slab[type=bottom]")
        if i % 3 == 1:
            y = c.top_solid(x - 3, z) + 1
            c.column(x - 3, z, y, y + 2, STONE[1])
            c.set(x - 3, y + 3, z, "soul_lantern[hanging=false]")
            c.set(x - 2, y + 2, z, "team_wall_banner[facing=east]")


def ground_cover(c: Canvas):
    deco = Pal(("short_grass", 20), ("fern", 10), ("blue_orchid", 2), ("allium", 2), ("lily_of_the_valley", 1),
               ("azure_bluet", 1), seed=80)
    night = Pal(("red_mushroom", 2), ("brown_mushroom", 2), ("warped_roots", 4), ("fern", 2), seed=81)
    for x in range(1, HALF):
        for z in range(1, SZ - 1):
            y = c.top(x, z)
            s = c.get(x, y, z)
            r = h3(x, 12, z, 82)
            if s.startswith("grass_block") and r < 0.3:
                c.set(x, y + 1, z, deco)
            elif s.startswith("mycelium") and r < 0.18:
                c.set(x, y + 1, z, Pal(("red_mushroom", 1), ("brown_mushroom", 1), seed=83))
            elif s.startswith("podzol") and r < 0.16:
                c.set(x, y + 1, z, Pal(("fern", 4), ("brown_mushroom", 1), seed=84))
            elif s.startswith("moss_block") and y <= G + 4 and r < 0.2:
                c.set(x, y + 1, z, Pal(("moss_carpet", 3), ("fern", 2), ("short_grass", 2), seed=85))


def border(c: Canvas):
    for x in range(SX):
        for z in range(SZ):
            if x in (0, SX - 1) or z in (0, SZ - 1):
                for y in range(1, SY):
                    if not P_full(c, x, y, z):
                        c.set(x, y, z, "barrier")


def P_full(c, x, y, z):
    from mcbuild import is_full
    return is_full(c.b.get((x, y, z)))


def build():
    c = CANVAS
    c.b.clear()
    c.allowed.clear()
    c.will_rotate = True   # trees and props must stay in the west half (it is turned onto the east)
    terrain(c)
    temple(c)
    crypt(c)
    for i, (x, z) in enumerate(TREES):
        giant_tree(c, x, z, 100 + i * 20)
    witch_tower(c)
    for a, b in BRIDGES:
        sky_bridge(c, a, b)
    mushroom_hollow(c)
    druid_circle(c)
    hollow_log(c)
    for x, z, along in ((40, 24, "x"), (40, 135, "x"), (31, 60, "z"), (77, 60, "z")):
        stone_arch(c, x, z, along)
    footbridges(c)
    spawn_cover(c)
    forest(c)
    ground_cover(c)
    c.rotate_west_half()
    c.drop_floating()
    border(c)
    c.fix_connections()
