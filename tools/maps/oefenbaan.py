"""Oefenbaan: the Paintball practice range, on its own away from the lobby.

Players come here with /range and go back to the lobby with /range again. The range is a closed
log palisade: a firing shed at the south end (where players arrive, facing north), lanes with five
pop-up dummies (the Paintball plugin spawns them), an earth berm with a high log wall at the far
end. Barriers stand on every wall, so nobody climbs out. Forest all round so the view over the
walls is trees, not the flat world.

Ground is at world y -59 (local G = 4), like the lobby. World = local + ORIGIN.
"""
from __future__ import annotations

import json

import parts as P
from mcbuild import Canvas, Pal, edge_dist, fbm, h3, is_full
from woudfront import rect_dist

LOBBY = True                       # build.py: entities + config notes + reachability checks
WORLD = "world"
SX, SY, SZ = 41, 30, 55
G = 4
ORIGIN = (-532, -63, -532)         # far from the lobby (0, 0) and the arenas (x 300 and up)
SEED = 47

CANVAS = Canvas(SX, SY, SZ, SEED)

RANGE = (12, 12, 28, 42)           # palisade x 12 and 28, berm at z 12, firing shed z 38..42
TARGETS = [(15, 30), (20, 25), (24, 29), (17, 19), (23, 16)]   # dummy blocks (Paintball config)
SPAWN = (20.5, G + 1, 40.5, 180.0)  # in the shed, looking down the lanes (north)
TAG = "dbsdw_oefenbaan"            # not dbsdw_lobby: a lobby redeploy kills those everywhere

GRASS = "grass_block[snowy=false]"
FOREST = Pal((GRASS, 6), ("podzol[snowy=false]", 2), ("coarse_dirt", 1), ("moss_block", 1), seed=6, scale=3)
LOGS = Pal(("spruce_log[axis=y]", 8), ("stripped_spruce_log[axis=y]", 1), ("dark_oak_log[axis=y]", 1), seed=20)


def walls():
    """The palisade ring around the range: the rect one block out at the back and the front."""
    x1, z1, x2, z2 = RANGE
    return (x1, z1 - 1, x2, z2 + 1)


def height(x, z):
    edge = edge_dist(x, z, SX, SZ)
    rise = max(0, 6 - edge) * 0.9
    n = (fbm(x, z, 12, SEED) - 0.5) * 5
    flat = 1 - min(1, rect_dist(x, z, walls()) / 4)
    return G + max(0, round(n * (1 - flat))) + round(rise)


def terrain(c: Canvas):
    for x in range(SX):
        for z in range(SZ):
            h = height(x, z)
            c.column(x, z, 0, h - 4, "stone")
            c.column(x, z, max(0, h - 3), h - 1, "dirt")
            c.set(x, h, z, FOREST if fbm(x, z, 10, SEED + 9) > 0.45 or rect_dist(x, z, walls()) > 3 else GRASS)


def practice_range(c: Canvas):
    x1, z1, x2, z2 = RANGE
    lane = Pal(("coarse_dirt", 4), ("packed_mud", 2), ("dirt_path", 1), ("gravel", 1), seed=30, scale=2)
    for x in range(x1 + 1, x2):
        for z in range(z1, z2 + 1):
            c.set(x, G, z, lane)
            for y in range(G + 1, G + 9):
                c.set(x, y, z, "air")
    # palisade sides and the front behind the shed (3 high, every fourth log one higher)
    for z in range(z1, z2 + 2):
        for x in (x1, x2):
            top = 3 + (1 if z % 4 == 0 else 0)
            c.set(x, G, z, "dirt")
            for y in range(G + 1, G + top + 1):
                c.set(x, y, z, LOGS)
    for x in range(x1, x2 + 1):
        top = 3 + (1 if x % 4 == 0 else 0)
        c.set(x, G, z2 + 1, "dirt")
        for y in range(G + 1, G + top + 1):
            c.set(x, y, z2 + 1, LOGS)
    # back berm: earth bank with hay targets and a high log wall
    for z in range(z1, z1 + 3):
        for x in range(x1 + 1, x2):
            hgt = 3 - (z - z1)
            for y in range(G + 1, G + hgt + 1):
                c.set(x, y, z, Pal(("coarse_dirt", 3), ("rooted_dirt", 1), ("moss_block", 1), seed=31))
            if z == z1 + 2 and x % 3 == 0:
                c.set(x, G + 1, z, "hay_block[axis=y]")
    for x in range(x1, x2 + 1):
        for y in range(G + 1, G + 7):
            c.set(x, y, z1 - 1, LOGS)
        c.set(x, G + 7, z1 - 1, "spruce_slab[type=bottom]" if x % 2 else "spruce_planks")
    # distance markers on the side walls: a lantern every 8 blocks
    for z in range(z2 - 8, z1 + 3, -8):
        for x in (x1, x2):
            c.set(x, G + 4 + (1 if z % 4 == 0 else 0), z, "lantern[hanging=false]")
    # firing shed at the south end: log posts, slab roof with overhang, a rail to lean on
    s1, s2 = z2 - 4, z2
    for x in (x1, x2):
        for z in (s1, s2):
            c.column(x, z, G + 1, G + 4, "spruce_log[axis=y]")
    for x in range(x1 - 1, x2 + 2):
        for z in range(s1 - 1, s2 + 3):
            edge = x in (x1 - 1, x2 + 1) or z in (s1 - 1, s2 + 2)
            c.set(x, G + 5, z, "dark_oak_slab[type=bottom]" if edge else "dark_oak_planks")
    for x in range(x1, x2 + 1):
        c.set(x, G + 4, s1, "spruce_log[axis=x]")
        c.set(x, G + 4, s2 + 1, "spruce_log[axis=x]")
        c.set(x, G, s2, "spruce_planks")
        c.set(x, G, s2 - 1, "spruce_planks")
        c.set(x, G, s2 - 2, "spruce_planks")
    for x in range(x1 + 1, x2):
        if x % 4 != 0:
            c.set(x, G + 1, s1, "spruce_trapdoor[facing=south,half=top,open=false]")
        c.set(x, G + 3, s1 - 1, "air")
    for x in range(x1 + 2, x2 - 1, 4):
        c.set(x, G + 4, s1 + 2, "lantern[hanging=true]")
    # supplies in the back corners of the shed
    for x in (x1 + 1, x2 - 1):
        P.crate(c, x, G + 1, s2, seed=x)
        P.crate(c, x, G + 2, s2, seed=x + 5)
        P.crate(c, x + (1 if x < (x1 + x2) // 2 else -1), G + 1, s2, seed=x + 9)
    # target posts behind each dummy so the dummies read as targets
    for tx, tz in TARGETS:
        c.set(tx, G, tz, "packed_mud")
        c.set(tx, G, tz - 1, "spruce_log[axis=x]")


def woods(c: Canvas):
    step = 3
    for gx in range(0, SX, step):
        for gz in range(0, SZ, step):
            x = gx + int(h3(gx, 5, gz, 60) * step)
            z = gz + int(h3(gz, 6, gx, 61) * step)
            if x >= SX - 1 or z >= SZ - 1 or x < 1 or z < 1 or rect_dist(x, z, walls()) < 5:
                continue
            r = h3(x, 7, z, 62)
            y = c.top_solid(x, z) + 1
            if r > 0.85:
                P.bush(c, x, y, z, r=1.1 + h3(x, 8, z, 63), seed=x * 7 + z)
                continue
            kind = h3(x, 9, z, 64)
            if kind < 0.55:
                P.spruce(c, x, y, z, height=8 + int(h3(x, 1, z, 65) * 6), seed=x + z)
            elif kind < 0.75:
                P.birch(c, x, y, z, height=5 + int(h3(x, 2, z, 66) * 3), seed=x + z)
            else:
                P.oak(c, x, y, z, height=4 + int(h3(x, 3, z, 67) * 3), r=2.3 + h3(x, 4, z, 68), seed=x + z)
    # no canopy hangs over the walls or the lanes
    x1, z1, x2, z2 = walls()
    for (x, y, z), s in list(c.b.items()):
        if x1 - 1 <= x <= x2 + 1 and z1 - 1 <= z <= z2 + 1 and ("leaves" in s or "_log[axis=x]" in s
                                                                    and y > G + 7):
            c.set(x, y, z, "air")
    deco = Pal(("short_grass", 30), ("fern", 6), ("dandelion", 1), ("poppy", 1), seed=120)
    for x in range(1, SX - 1):
        for z in range(1, SZ - 1):
            if rect_dist(x, z, walls()) < 1:
                continue
            y = c.top(x, z)
            if c.get(x, y, z).startswith(("grass_block", "podzol")) and h3(x, 12, z, 121) < 0.3:
                c.set(x, y + 1, z, deco)


def fence_in(c: Canvas):
    """Barriers above every wall of the range, up to the top of the build."""
    x1, z1, x2, z2 = walls()
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            if x in (x1, x2) or z in (z1, z2):
                for y in range(G + 1, SY):
                    if c.empty(x, y, z):
                        c.set(x, y, z, "barrier")


def border(c: Canvas):
    for x in range(SX):
        for z in range(SZ):
            if x in (0, SX - 1) or z in (0, SZ - 1):
                for y in range(1, SY):
                    if c.empty(x, y, z) or not is_full(c.get(x, y, z)):
                        c.set(x, y, z, "barrier")


def clear_spawn(c: Canvas):
    x, y, z = SPAWN[:3]
    for dy in range(0, 3):
        c.set(int(x), int(y) + dy, int(z), "air")


# --------------------------------------------------------------------------- entities


def w(x, y, z):
    ox, oy, oz = ORIGIN
    return x + ox, y + oy, z + oz


def text(x, y, z, title, sub=None, scale=2.0, color="#D9C78F"):
    t = [{"text": title, "color": color, "bold": True}]
    if sub:
        t.append({"text": "\n" + sub, "color": "#BFBFBF", "bold": False})
    comp = json.dumps({"text": "", "extra": t}, separators=(",", ":"))
    wx, wy, wz = w(x, y, z)
    return (f"summon minecraft:text_display {wx} {wy} {wz} {{Tags:[\"{TAG}\"],billboard:\"vertical\","
            f"background:-1442840576,text:{comp},"
            f"transformation:{{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],"
            f"translation:[0f,0f,0f],scale:[{scale}f,{scale}f,{scale}f]}}}}")


def entity_cmds():
    x1, z1, x2, _ = RANGE
    return [
        f"kill @e[type=minecraft:text_display,tag={TAG}]",
        text((x1 + x2) / 2 + 0.5, G + 8.6, z1 - 0.5, "OEFENBAAN", "Typ /range om terug naar de lobby te gaan", 2.2),
    ]


def config_notes():
    x1, z1, x2, z2 = RANGE
    a, b = w(x1, G, z1), w(x2, G + 8, z2)
    sx, sy, sz = w(*SPAWN[:3])
    lines = [f"practice spawn: [{sx}, {sy}, {sz}, {SPAWN[3]}]",
             f"practice corner-1: [{a[0]}, {a[1]}, {a[2]}]  corner-2: [{b[0]}, {b[1]}, {b[2]}]",
             "practice targets:"]
    for tx, tz in TARGETS:
        p = w(tx + 0.5, G + 1, tz + 0.5)
        lines.append(f"  - [{p[0]}, {p[1]}, {p[2]}, 0]")
    return lines


# checks: reachable on foot from the spawn (and the edge of the build is not)
POINTS = {
    "lanes": (20, G + 1, 25),
    "berm": (20, G + 1, RANGE[1] + 4),
    "near the far target": (TARGETS[4][0], G + 1, TARGETS[4][1] + 2),
}


def build():
    c = CANVAS
    c.b.clear()
    terrain(c)
    practice_range(c)
    woods(c)
    clear_spawn(c)
    c.drop_floating()
    c.water_exits()
    fence_in(c)
    border(c)
    c.fix_connections()


CLOSEUPS = {"range": (8, 6, 33, 48), "shed": (8, 34, 33, 48)}
