"""Museum: the personal collection room every survival player gets (DbsdwMuseum, server 4, Folia).

One template for every player, placed by the plugin in the void dimension dbsdw:museum. A floating island
carries a domed hall with a beacon in the middle (the Hall of Rarities) and four wings:
Records (north), Trophies (east), Armoury (west) and the Treasury (south) with the arrival point and the
exit portal.

Export: python3 tools/maps/museum_export.py (room.txt + exhibits.yml for the plugin, previews).
Every exhibit is declared here with where it shows and which items it takes, so the room and the plugin
data can never disagree.
"""
from __future__ import annotations

import math

from mcbuild import Canvas, Grad, Pal, h3
import parts

S = 61            # footprint
C = 30            # centre
F = 12            # floor block y; players stand at F + 1
SY = 34
CANVAS = Canvas(S, SY, S, seed=71)
SPAWN = (30.5, F + 1, 54.5, 180.0)   # x, y, z, yaw (180 = facing north, into the museum)
# World y of the floor block is 63 (players stand at 64): the room's origin y is 63 - F.
ORIGIN_Y = 63 - F

EXHIBITS: list[dict] = []
# Blocks that are part of an exhibit (glass in front of a case, signs, pedestals): clicks there count for it.
SIGNS: dict[str, tuple] = {}

# ------------------------------------------------------------------------- palettes

FLOOR_DARK = Pal(("polished_deepslate", 6), ("deepslate_tiles", 3), ("cracked_deepslate_tiles", 1), seed=3, scale=3)
WALL_LOW = Pal(("polished_deepslate", 5), ("deepslate_bricks", 3), ("cracked_deepslate_bricks", 1), seed=5, scale=2)
WALL_MID = Pal(("tuff_bricks", 6), ("polished_tuff", 2), ("chiseled_tuff_bricks", 1), seed=6, scale=2)
WALL_TOP = Pal(("stone_bricks", 6), ("tuff_bricks", 2), ("cracked_stone_bricks", 1), seed=7, scale=2)
WALL = Grad([WALL_LOW, WALL_MID, WALL_MID, WALL_TOP], F, F + 11, seed=8)
PLASTER = Pal(("calcite", 5), ("smooth_quartz", 2), ("diorite", 1), seed=9, scale=3)
PARQUET_A = "dark_oak_planks"
PARQUET_B = "spruce_planks"
ROOF = Pal(("deepslate_tile_stairs", 1), seed=10)
ISLAND_TOP = Pal(("grass_block", 6), ("moss_block", 2), ("coarse_dirt", 1), seed=11, scale=3)
ISLAND = Grad([Pal(("deepslate", 3), ("tuff", 2), ("cobbled_deepslate", 1), seed=12, scale=2),
               Pal(("stone", 4), ("andesite", 2), ("tuff", 1), seed=13, scale=2),
               Pal(("dirt", 4), ("coarse_dirt", 2), ("stone", 1), seed=14, scale=2)], 0, F - 1, seed=15)

WING_CARPET = {"n": "purple_carpet", "e": "green_carpet", "w": "red_carpet", "s": "yellow_carpet"}


def put(x, y, z, m):
    CANVAS.set(x, y, z, m)


def box(x1, y1, z1, x2, y2, z2, m):
    CANVAS.box(x1, y1, z1, x2, y2, z2, m)


# ------------------------------------------------------------------------- walls as (side, depth, along)
# A wall is described by its outer face and the direction pointing into the room, so the same helpers make
# cases on all four sides. depth 0 is the outer layer; the room starts at depth 3.

DIRS = {"east": (1, 0), "west": (-1, 0), "south": (0, 1), "north": (0, -1)}


class Wall:
    def __init__(self, outer: int, inward: str, axis: str):
        self.outer, self.inward, self.axis = outer, inward, axis   # axis: the coordinate along the wall ('x' or 'z')

    def at(self, depth, along):
        dx, dz = DIRS[self.inward]
        if self.axis == "z":
            return self.outer + dx * depth, along
        return along, self.outer + dz * depth

    def pos(self, depth, y, along):
        x, z = self.at(depth, along)
        return x, y, z


def exhibit(eid, kind, pos, accepts, points, wing, facing=None, hits=(), sign=None, slot=None, stand=None,
            label=None, yaw=None):
    e = {"id": eid, "kind": kind, "pos": list(pos), "accepts": accepts, "points": points, "wing": wing}
    if facing:
        e["facing"] = facing
    if hits:
        e["hits"] = [list(h) for h in hits]
    if sign:
        e["sign"] = list(sign[0])
        e["sign-facing"] = sign[1]
    if slot:
        e["slot"] = slot
    if stand:
        e["stand"] = stand
    if label:
        e["label"] = label
    if yaw is not None:
        e["yaw"] = yaw
    EXHIBITS.append(e)


def wall_sign(pos, facing, wood="dark_oak"):
    put(*pos, f"{wood}_wall_sign[facing={facing},waterlogged=false]")
    return pos, facing


# ------------------------------------------------------------------------- island and shell


def island():
    c = CANVAS
    for x in range(S):
        for z in range(S):
            d = math.hypot(x - C, z - C)
            edge = 31.5 + (h3(x, 0, z, 41) - 0.5) * 2.5
            if d > edge:
                continue
            # an upside-down cone with a rough underside
            depth = int((1 - (d / edge) ** 1.6) * (F - 1) + h3(x, 1, z, 42) * 2)
            for y in range(max(0, F - 1 - depth), F):
                c.set(x, y, z, ISLAND)
            c.set(x, F, z, ISLAND_TOP)


def outer_walls():
    """Hall: x/z 17..43 square; wings 11 wide inside, 17 deep, to the canvas edge."""
    # hall shell
    box(17, F, 17, 43, F, 43, FLOOR_DARK)
    for y in range(F + 1, F + 11):
        for i in range(17, 44):
            for d in range(3):
                for (x, z) in ((17 + d, i), (43 - d, i), (i, 17 + d), (i, 43 - d)):
                    put(x, y, z, WALL)
    box(17, F + 11, 17, 43, F + 11, 43, PLASTER)        # ceiling slab (the dome is cut out of it)
    # cornice outside
    for i in range(16, 45):
        for (x, z, f) in ((16, i, "west"), (44, i, "east"), (i, 16, "north"), (i, 44, "south")):
            if CANVAS.get(x, F + 11, z) == "air":
                put(x, F + 11, z, f"polished_deepslate_stairs[facing={opposite(f)},half=top,shape=straight,waterlogged=false]")
    for w in ("n", "s", "e", "w"):
        wing_shell(w)


def opposite(f):
    return {"north": "south", "south": "north", "east": "west", "west": "east"}[f]


def wing_box(w):
    """Interior box of a wing: (x1, z1, x2, z2)."""
    return {"n": (25, 3, 35, 16), "s": (25, 44, 35, 57), "w": (3, 25, 16, 35), "e": (44, 25, 57, 35)}[w]


def wing_shell(w):
    x1, z1, x2, z2 = wing_box(w)
    ox1, oz1, ox2, oz2 = x1 - 3, z1 - 3, x2 + 3, z2 + 3
    # the wings join the hall: their walls stop at the hall wall
    if w == "n":
        oz2 = 17
    if w == "s":
        oz1 = 43
    if w == "w":
        ox2 = 17
    if w == "e":
        ox1 = 43
    box(ox1, F, oz1, ox2, F, oz2, FLOOR_DARK)
    for y in range(F + 1, F + 9):
        for x in range(ox1, ox2 + 1):
            for z in range(oz1, oz2 + 1):
                inside = x1 <= x <= x2 and z1 <= z <= z2
                if not inside and CANVAS.empty(x, y, z):
                    put(x, y, z, WALL)
    # ceiling: dark oak beams across the wing every third block, spruce boards between
    along_x = w in ("w", "e")
    for x in range(ox1, ox2 + 1):
        for z in range(oz1, oz2 + 1):
            if 17 <= x <= 43 and 17 <= z <= 43:
                continue
            if x1 <= x <= x2 and z1 <= z <= z2:
                k = x if along_x else z
                beam = k % 3 == 0
                put(x, F + 8, z, ("stripped_dark_oak_log[axis=" + ("z" if along_x else "x") + "]") if beam else "spruce_planks")
                if beam:
                    put(x, F + 7, z, "dark_oak_planks")
            else:
                put(x, F + 8, z, WALL_TOP)
    # low gable roof (half pitch) along the wing, overhanging one block
    for x in range(ox1 - 1, ox2 + 2):
        for z in range(oz1 - 1, oz2 + 2):
            if 17 <= x <= 43 and 17 <= z <= 43:
                continue
            across = (z - C) if along_x else (x - C)
            k = 9 - abs(across)
            if k < 0:
                continue
            y = F + 9 + k // 2
            if across == 0:
                put(x, y, z, "deepslate_tile_slab[type=bottom,waterlogged=false]" if k % 2 == 0 else "deepslate_tile_slab[type=top,waterlogged=false]")
            elif k % 2 == 0:
                down = ("north" if across < 0 else "south") if along_x else ("west" if across < 0 else "east")
                put(x, y, z, f"deepslate_tile_stairs[facing={opposite(down)},half=bottom,shape=straight,waterlogged=false]")
            else:
                put(x, y, z, "deepslate_tile_slab[type=top,waterlogged=false]")
            for yy in range(F + 9, y):
                put(x, yy, z, "spruce_planks")
            # gable end: plaster with timber edges at the wing's outer end
            outer = (x == ox1 - 1 if w == "w" else x == ox2 + 1) if along_x else (z == oz1 - 1 if w == "n" else z == oz2 + 1)
            if outer:
                for yy in range(F + 9, y):
                    put(x, yy, z, "stripped_dark_oak_log[axis=y]" if abs(across) in (0, 8) else PLASTER)


# ------------------------------------------------------------------------- the hall (Hall of Rarities)

HALL_WALLS = {"w": Wall(17, "east", "z"), "e": Wall(43, "west", "z"), "n": Wall(17, "south", "x"), "s": Wall(43, "north", "x")}
WALL_RARE = ["ZOMBIE_HEAD", "SKELETON_SKULL", "CREEPER_HEAD", "WITHER_SKELETON_SKULL", "PIGLIN_HEAD", "ENCHANTED_GOLDEN_APPLE",
             "TRIDENT", "NAME_TAG", "SADDLE", "IRON_HORSE_ARMOR", "GOLDEN_HORSE_ARMOR", "DIAMOND_HORSE_ARMOR",
             "SPONGE", "GOAT_HORN", "TRIAL_KEY", "OMINOUS_TRIAL_KEY", "OMINOUS_BOTTLE", "WIND_CHARGE",
             "ENCHANTED_BOOK", "EXPERIENCE_BOTTLE", "NETHERITE_UPGRADE_SMITHING_TEMPLATE", "DISC_FRAGMENT_5",
             "SNIFFER_EGG", "TURTLE_EGG"]


def arch(wall: Wall, centre: int, half: int, top: int, trim="polished_deepslate"):
    """Opening through a 3-thick wall with a stepped round top and a trim frame on both faces."""
    for d in range(3):
        for a in range(centre - half, centre + half + 1):
            for y in range(F + 1, F + top + 1):
                corner = abs(a - centre) == half and y == F + top
                if not corner:
                    put(*wall.pos(d, y, a), "air")
        for a in (centre - half - 1, centre + half + 1):
            for y in range(F + 1, F + top + 1):
                put(*wall.pos(d, y, a), "deepslate_bricks" if d != 1 else trim)
        for a in range(centre - half - 1, centre + half + 2):
            put(*wall.pos(d, F + top + 1, a), "chiseled_deepslate" if a == centre else "deepslate_bricks")


def hall():
    c = CANVAS
    # floor: dark border, checker field, a compass rosette around the beacon
    for x in range(20, 41):
        for z in range(20, 41):
            d = math.hypot(x - C, z - C)
            if x in (20, 40) or z in (20, 40):
                m = "polished_blackstone_bricks"
            elif d < 1.5:
                m = "beacon" if (x, z) == (C, C) else "chiseled_polished_blackstone"
            elif d < 2.6:
                m = "waxed_cut_copper"
            elif d < 3.6:
                m = "polished_blackstone"
            elif abs(x - C) <= 1 or abs(z - C) <= 1:
                m = "polished_tuff" if (x + z) % 2 else "tuff_bricks"
            elif abs(abs(x - C) - abs(z - C)) == 0 and d < 9:
                m = "waxed_cut_copper"
            else:
                m = "polished_deepslate" if (x + z) % 2 == 0 else "polished_andesite"
            put(x, F, z, m)
    # beacon pyramid under the floor
    box(C - 2, F - 2, C - 2, C + 2, F - 2, C + 2, "iron_block")
    box(C - 1, F - 1, C - 1, C + 1, F - 1, C + 1, "iron_block")
    put(C, F, C, "beacon")
    # carpets from the arches to the rosette
    for i in range(21, 41):
        for (x, z, w) in ((C, i, None),):
            pass
    for k in range(4, 10):
        for w, (dx, dz) in (("n", (0, -1)), ("s", (0, 1)), ("w", (-1, 0)), ("e", (1, 0))):
            for side in (-1, 0, 1):
                x = C + dx * k + (side if dz else 0)
                z = C + dz * k + (side if dx else 0)
                if k == 5 and side == 0:
                    continue    # pedestals stand there
                put(x, F + 1, z, WING_CARPET[w])
    # arches to the wings
    for w, wall in HALL_WALLS.items():
        arch(wall, C, 2, 6)
    # wall cases (24 rare finds), pilasters between them, an upper band with windows
    rare = iter(WALL_RARE)
    for w in ("n", "e", "s", "w"):
        wall = HALL_WALLS[w]
        for a in (21, 23, 25, 35, 37, 39):
            mat = next(rare)
            frame = wall.pos(1, F + 2, a)
            put(*wall.pos(0, F + 2, a), "chiseled_tuff_bricks")
            put(*frame, "air")
            put(*wall.pos(1, F + 3, a), "light[level=11,waterlogged=false]")
            put(*wall.pos(0, F + 3, a), "chiseled_tuff_bricks")
            for y in (F + 2, F + 3):
                put(*wall.pos(2, y, a), "glass_pane[east=false,north=false,south=false,west=false,waterlogged=false]")
            put(*wall.pos(2, F + 1, a), "chiseled_deepslate")
            put(*wall.pos(2, F + 4, a), f"polished_deepslate_stairs[facing={wall.inward},half=top,shape=straight,waterlogged=false]")
            sign = wall_sign(wall.pos(3, F + 1, a), wall.inward)
            exhibit(f"rarities.{mat.lower()}", "frame", frame, f"item:{mat}", 10, "rarities", facing=wall.inward,
                    hits=[wall.pos(2, F + 2, a), wall.pos(2, F + 3, a), sign[0]], sign=sign)
        for a in (20, 22, 24, 26, 34, 36, 38, 40):
            for y in range(F + 1, F + 5):
                put(*wall.pos(2, y, a), "stripped_dark_oak_log[axis=y]")
            put(*wall.pos(3, F + 5, a), f"dark_oak_stairs[facing={opposite(wall.inward)},half=top,shape=straight,waterlogged=false]")
        # band above the cases
        for a in range(20, 41):
            if 27 <= a <= 33:
                continue
            put(*wall.pos(2, F + 5, a), "deepslate_bricks" if a % 2 else "chiseled_deepslate")
            for y in range(F + 6, F + 11):
                put(*wall.pos(2, y, a), PLASTER)
        # tall windows high up, two on each side of the arch
        for a in (23, 37):
            for y in range(F + 7, F + 10):
                for aa in (a, a + 1):
                    for d in range(3):
                        put(*wall.pos(d, y, aa), "light_blue_stained_glass_pane[east=false,north=false,south=false,west=false,waterlogged=false]"
                            if d == 1 else "air")
            for aa in (a - 1, a + 2):
                for y in range(F + 7, F + 10):
                    put(*wall.pos(2, y, aa), "stripped_dark_oak_log[axis=y]")
            for aa in (a, a + 1):
                put(*wall.pos(2, F + 6, aa), f"dark_oak_stairs[facing={wall.inward},half=bottom,shape=straight,waterlogged=false]")
    # corner pillars inside
    for (x, z) in ((20, 20), (40, 20), (20, 40), (40, 40)):
        for y in range(F + 1, F + 11):
            put(x, y, z, "deepslate_bricks" if y < F + 10 else "chiseled_deepslate")
    dome()
    centre_pedestals()
    chandeliers_hall()


def dome():
    """A glass dome with copper ribs over the hall; the beacon beam goes out through a clear oculus."""
    r_out, base = 11.2, F + 11
    for x in range(18, 43):
        for z in range(18, 43):
            d2 = (x - C) ** 2 + (z - C) ** 2
            if d2 <= 10.2 ** 2:
                put(x, base, z, "air")
            for y in range(base, base + 12):
                dy = y - base
                d = math.sqrt(d2 + (dy * 1.05) ** 2)
                if r_out - 1.2 <= d <= r_out and math.sqrt(d2) <= 1.6:
                    put(x, y, z, "glass")      # the oculus: plain glass, so the beacon beam stays white
                elif r_out - 1.2 <= d <= r_out:
                    ang = (math.degrees(math.atan2(z - C, x - C)) + 360) % 45
                    rib = ang < 7 or ang > 38 or dy in (0, 5)
                    if dy == 0:
                        put(x, y, z, "waxed_oxidized_cut_copper")
                    elif rib:
                        put(x, y, z, "waxed_weathered_cut_copper")
                    else:
                        put(x, y, z, "light_blue_stained_glass" if h3(x, y, z, 5) < 0.75 else "cyan_stained_glass")
    # a ring of copper lanterns where the dome meets the ceiling
    for a in range(0, 360, 30):
        x = round(C + 9.0 * math.cos(math.radians(a)))
        z = round(C + 9.0 * math.sin(math.radians(a)))
        if CANVAS.get(x, base, z) == "air" and CANVAS.get(x, base + 1, z) != "air":
            pass


def pedestal(x, z, top="chiseled_tuff_bricks", base="polished_deepslate"):
    put(x, F + 1, z, base)
    put(x, F + 2, z, top)
    for f, (dx, dz) in DIRS.items():
        if CANVAS.empty(x + dx, F + 1, z + dz):
            put(x + dx, F + 1, z + dz, f"polished_blackstone_stairs[facing={opposite(f)},half=bottom,shape=straight,waterlogged=false]")


def centre_pedestals():
    ring = [((C, C - 5), "DRAGON_EGG", "block", 25, "north"),
            ((C + 5, C), "ELYTRA", "frame", 25, "east"),
            ((C, C + 5), "DRAGON_HEAD", "block", 25, "south"),
            ((C - 5, C), "MACE", "frame", 25, "west"),
            ((C - 4, C - 4), "HEAVY_CORE", "block", 25, "north"),
            ((C + 4, C - 4), "NETHER_STAR", "frame", 15, "east"),
            ((C + 4, C + 4), "TOTEM_OF_UNDYING", "frame", 15, "south"),
            ((C - 4, C + 4), "HEART_OF_THE_SEA", "frame", 15, "west")]
    for (x, z), mat, kind, points, face in ring:
        pedestal(x, z, top="chiseled_quartz_block" if points == 25 else "chiseled_tuff_bricks")
        dx, dz = DIRS[face]
        sign = wall_sign((x + dx, F + 2, z + dz), face, wood="spruce")
        pos = (x, F + 3, z)
        exhibit(f"rarities.{mat.lower()}", kind, pos, f"item:{mat}", points, "rarities",
                facing="up" if kind == "frame" else face, hits=[(x, F + 1, z), (x, F + 2, z), sign[0]], sign=sign)
    # candles on stands around the beacon rosette
    for (x, z) in ((C - 2, C - 2), (C + 2, C - 2), (C - 2, C + 2), (C + 2, C + 2)):
        put(x, F + 1, z, "polished_blackstone_wall")
        put(x, F + 2, z, "candle[candles=3,lit=true,waterlogged=false]")


def chandelier(x, z, top, drop=3):
    for y in range(top - drop + 1, top):
        put(x, y, z, "iron_chain[axis=y,waterlogged=false]")
    y = top - drop
    put(x, y, z, "waxed_copper_bulb[lit=true,powered=false]")
    for f, (dx, dz) in DIRS.items():
        put(x + dx, y, z + dz, f"waxed_cut_copper_slab[type=top,waterlogged=false]")
        put(x + dx, y - 1, z + dz, "lantern[hanging=true,waterlogged=false]")


def chandeliers_hall():
    for (x, z) in ((24, 24), (36, 24), (24, 36), (36, 36)):
        chandelier(x, z, F + 11, drop=4)


# ------------------------------------------------------------------------- wings


def wing_floor(w):
    x1, z1, x2, z2 = wing_box(w)
    along_x = w in ("w", "e")
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            a, b = (x, z) if along_x else (z, x)
            edge = b in ((z1, z2) if along_x else (x1, x2))
            if edge:
                m = "polished_deepslate"
            else:
                m = PARQUET_A if ((a // 2) + b) % 2 == 0 else PARQUET_B
            put(x, F, z, m)
            centre = (z if along_x else x) == C
            if centre or abs((z if along_x else x) - C) == 1:
                put(x, F + 1, z, WING_CARPET[w])
    # hidden lights under the ceiling so nothing is dark
    for x in range(x1 + 1, x2, 4):
        for z in range(z1 + 1, z2, 4):
            if CANVAS.empty(x, F + 6, z):
                put(x, F + 6, z, "light[level=13,waterlogged=false]")


def wing_lights(w):
    x1, z1, x2, z2 = wing_box(w)
    along_x = w in ("w", "e")
    for k in range((x1 if along_x else z1) + 3, (x2 if along_x else z2), 5):
        x, z = (k, C) if along_x else (C, k)
        chandelier(x, z, F + 8, drop=2)


def wing_windows(w):
    """Clerestory windows high in the side walls, looking out at the sky."""
    x1, z1, x2, z2 = wing_box(w)
    along_x = w in ("w", "e")
    walls = ([Wall(z1 - 3, "south", "x"), Wall(z2 + 3, "north", "x")] if along_x
             else [Wall(x1 - 3, "east", "z"), Wall(x2 + 3, "west", "z")])
    lo, hi = (x1, x2) if along_x else (z1, z2)
    for wall in walls:
        for a in range(lo + 1, hi, 4):
            for y in (F + 5, F + 6):
                for aa in (a, a + 1):
                    for d in range(3):
                        put(*wall.pos(d, y, aa), "white_stained_glass_pane[east=false,north=false,south=false,west=false,waterlogged=false]"
                            if d == 1 else "air")
            for aa in (a, a + 1):
                put(*wall.pos(2, F + 4, aa), f"spruce_trapdoor[facing={wall.inward},half=top,open=false,powered=false,waterlogged=false]")


def records():
    """North wing: two rows of jukeboxes with the disc framed above, and a stage at the end."""
    discs = ["13", "CAT", "BLOCKS", "CHIRP", "FAR", "MALL", "MELLOHI", "STAL", "STRAD", "WARD", "11", "WAIT",
             "OTHERSIDE", "5", "PIGSTEP", "RELIC", "CREATOR", "CREATOR_MUSIC_BOX", "PRECIPICE", "TEARS", "LAVA_CHICKEN"]
    it = iter(discs)
    for wall in (Wall(22, "east", "z"), Wall(38, "west", "z")):
        for z in range(6, 15):
            disc = next(it)
            juke = wall.pos(3, F + 1, z)
            put(*juke, "jukebox[has_record=false]")
            put(*wall.pos(2, F + 2, z), "spruce_planks" if z % 2 else "stripped_spruce_log[axis=y]")
            frame = wall.pos(3, F + 2, z)
            exhibit(f"records.{disc.lower()}", "frame", frame, f"item:MUSIC_DISC_{disc}", 5, "records",
                    facing=wall.inward, hits=[juke])
        for z in (5, 15):
            for y in range(F + 1, F + 4):
                put(*wall.pos(3, y, z), "stripped_dark_oak_log[axis=y]")
        for z in range(5, 16):
            put(*wall.pos(3, F + 4, z), f"dark_oak_slab[type=bottom,waterlogged=false]")
    # stage at the north end
    box(25, F + 1, 3, 35, F + 1, 4, "dark_oak_planks")
    for x in range(25, 36):
        put(x, F + 1, 5, "dark_oak_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]")
    for x in (26, 34):
        for y in range(F + 2, F + 5):
            put(x, y, 3, "note_block[instrument=harp,note=0,powered=false]")
        put(x, F + 5, 3, "waxed_copper_bulb[lit=true,powered=false]")
    end = Wall(0, "south", "x")
    for x in range(25, 36):
        for y in range(F + 2, F + 7):
            put(*end.pos(2, y, x), "purple_wool" if y < F + 6 and 27 <= x <= 33 else "dark_oak_planks")
    for x, disc in zip((28, 30, 32), it):
        juke = (x, F + 2, 3)
        put(*juke, "jukebox[has_record=false]")
        exhibit(f"records.{disc.lower()}", "frame", (x, F + 3, 3), f"item:MUSIC_DISC_{disc}", 5, "records",
                facing="south", hits=[juke])
    for x in (27, 29, 31, 33):
        put(x, F + 2, 3, "dark_oak_slab[type=bottom,waterlogged=false]")


TROPHIES = [("ENDER_PEARL", "enderman"), ("BLAZE_ROD", "blaze"), ("GHAST_TEAR", "ghast"), ("SHULKER_SHELL", "shulker"),
            ("BREEZE_ROD", "breeze"), ("PRISMARINE_CRYSTALS", "guardian"), ("PHANTOM_MEMBRANE", "phantom"),
            ("MAGMA_CREAM", "magma_cube"), ("SLIME_BALL", "slime"), ("GLOW_INK_SAC", "glow_squid"),
            ("NAUTILUS_SHELL", "drowned"), ("RESIN_CLUMP", "creaking"), ("RABBIT_FOOT", "rabbit")]
# label = the mob's entity id: the sign shows its name in the player's own language
BOSSES = [("WET_SPONGE", "elder_guardian"), ("SCULK_CATALYST", "warden"), ("DRAGON_BREATH", "ender_dragon")]


def trophies():
    """East wing: plaques on both walls, the three boss trophies on pedestals down the middle."""
    it = iter(TROPHIES)
    for wall in (Wall(22, "south", "x"), Wall(38, "north", "x")):
        for x in (46, 48, 50, 52, 54, 56):
            mat, mob = next(it)
            put(*wall.pos(2, F + 2, x), "chiseled_polished_blackstone")
            put(*wall.pos(2, F + 3, x), "polished_blackstone_bricks")
            for xx in (x - 1, x + 1):
                put(*wall.pos(3, F + 2, xx), f"spruce_trapdoor[facing={opposite(wall.inward) if False else wall.inward},half=bottom,open=true,powered=false,waterlogged=false]")
            put(*wall.pos(3, F + 3, x), f"spruce_trapdoor[facing={wall.inward},half=bottom,open=false,powered=false,waterlogged=false]")
            sign = wall_sign(wall.pos(3, F + 1, x), wall.inward, wood="spruce")
            exhibit(f"trophies.{mat.lower()}", "frame", wall.pos(3, F + 2, x), f"item:{mat}", 8, "trophies",
                    facing=wall.inward, hits=[sign[0]], sign=sign, label=mob)
        for x in (45, 47, 49, 51, 53, 55, 57):
            put(*wall.pos(2, F + 4, x), "waxed_copper_bulb[lit=true,powered=false]" if x % 4 == 1 else WALL_MID)
    # the end wall: the last trophy, big, in a frame of logs and moss
    mat, mob = next(it)
    end = Wall(60, "west", "z")
    for z in range(27, 34):
        for y in range(F + 1, F + 7):
            put(*end.pos(2, y, z), "stripped_spruce_log[axis=y]" if z in (27, 33) or y in (F + 1, F + 6) else "moss_block")
    put(*end.pos(2, F + 3, C), "chiseled_polished_blackstone")
    sign = wall_sign(end.pos(3, F + 2, C), "west", wood="spruce")
    exhibit(f"trophies.{mat.lower()}", "frame", end.pos(3, F + 3, C), f"item:{mat}", 8, "trophies",
            facing="west", hits=[sign[0]], sign=sign, label=mob)
    for z in (28, 32):
        put(*end.pos(3, F + 1, z), "flowering_azalea")
    for (mat, mob), x in zip(BOSSES, (47, 51, 55)):
        pedestal(x, C, top="chiseled_polished_blackstone", base="polished_blackstone_bricks")
        sign = wall_sign((x - 1, F + 2, C), "west", wood="spruce")
        exhibit(f"trophies.{mat.lower()}", "frame", (x, F + 3, C), f"item:{mat}", 15, "trophies",
                facing="up", hits=[(x, F + 1, C), (x, F + 2, C), sign[0]], sign=sign, label=mob)


ARMOUR_SLOTS = [("head", "slot:head"), ("chest", "slot:chest"), ("legs", "slot:legs"), ("feet", "slot:feet"),
                ("hand", "tool"), ("offhand", "item:SHIELD,TOTEM_OF_UNDYING")]
RACK = [("sword", "suffix:_SWORD"), ("axe", "suffix:_AXE"), ("pickaxe", "suffix:_PICKAXE"), ("spear", "suffix:_SPEAR"),
        ("bow", "item:BOW"), ("crossbow", "item:CROSSBOW"), ("shield", "item:SHIELD")]


def armoury():
    """West wing: four armour stands in lit alcoves, a weapon rack on the end wall."""
    n = 0
    for wall, yaw in ((Wall(22, "south", "x"), 0.0), (Wall(38, "north", "x"), 180.0)):
        for x in (6, 12):
            n += 1
            # alcove: 3 wide, 1 deep into the wall, with a banner-red back and a lamp
            for xx in (x - 1, x, x + 1):
                for y in range(F + 1, F + 5):
                    put(*wall.pos(2, y, xx), "air")
                    put(*wall.pos(1, y, xx), "red_terracotta" if xx == x and y < F + 4 else "deepslate_bricks")
                put(*wall.pos(2, F, xx), "polished_blackstone")
            for xx in (x - 2, x + 2):
                for y in range(F + 1, F + 5):
                    put(*wall.pos(2, y, xx), "stripped_dark_oak_log[axis=y]")
            put(*wall.pos(2, F + 4, x), "lantern[hanging=true,waterlogged=false]")
            put(*wall.pos(1, F + 4, x), "deepslate_bricks")
            for xx in (x - 1, x, x + 1):
                put(*wall.pos(2, F + 5, xx), f"dark_oak_stairs[facing={opposite(wall.inward)},half=top,shape=straight,waterlogged=false]")
            stand = wall.pos(2, F + 1, x)
            put(*stand, "smooth_stone_slab[type=bottom,waterlogged=false]")
            for slot, rule in ARMOUR_SLOTS:
                exhibit(f"armoury.stand{n}.{slot}", "stand", stand, rule, 3, "armoury", slot=slot,
                        stand=f"armoury.stand{n}", yaw=yaw, hits=[stand])
    end = Wall(0, "east", "x" if False else "z")
    for z in range(26, 35):
        for y in range(F + 1, F + 5):
            put(*end.pos(2, y, z), "dark_oak_planks" if y in (F + 2, F + 3) else "stripped_dark_oak_log[axis=z]")
    for z, (kind, rule) in zip((27, 28, 29, 30, 31, 32, 33), RACK):
        y = F + 2 if z != 30 else F + 3
        exhibit(f"armoury.rack.{kind}", "frame", end.pos(3, y, z), rule, 3, "armoury", facing="east")
    put(*end.pos(3, F + 2, 30), "air")
    for z in (26, 34):
        put(*end.pos(3, F + 1, z), "anvil[facing=north]" if z == 26 else "smithing_table")
    put(*end.pos(3, F + 1, 30), "grindstone[face=floor,facing=east]")


TREASURY = [("NETHERITE_BLOCK", 15), ("DIAMOND_BLOCK", 8), ("EMERALD_BLOCK", 8), ("GOLD_BLOCK", 4), ("IRON_BLOCK", 4),
            ("LAPIS_BLOCK", 4), ("REDSTONE_BLOCK", 4), ("COPPER_BLOCK", 4), ("AMETHYST_BLOCK", 4), ("QUARTZ_BLOCK", 4),
            ("COAL_BLOCK", 4), ("ANCIENT_DEBRIS", 8)]


def treasury():
    """South wing: lit niches with one precious block each; the arrival point and the exit portal."""
    it = iter(TREASURY)
    for wall in (Wall(22, "east", "z"), Wall(38, "west", "z")):
        for z in (46, 48, 50, 52, 54, 56):
            mat, points = next(it)
            block = wall.pos(1, F + 2, z)
            put(*block, "air")
            put(*wall.pos(1, F + 1, z), "polished_blackstone_bricks")
            put(*wall.pos(1, F + 3, z), "lantern[hanging=true,waterlogged=false]")
            put(*wall.pos(1, F + 4, z), "polished_blackstone_bricks")
            put(*wall.pos(0, F + 2, z), "gilded_blackstone")
            for y in (F + 2, F + 3):
                put(*wall.pos(2, y, z), "air")
            put(*wall.pos(2, F + 1, z), "chiseled_polished_blackstone")
            put(*wall.pos(2, F + 4, z), f"polished_blackstone_brick_stairs[facing={wall.inward},half=top,shape=straight,waterlogged=false]")
            sign = wall_sign(wall.pos(3, F + 1, z), wall.inward)
            accepts = "item:COPPER_BLOCK,WAXED_COPPER_BLOCK" if mat == "COPPER_BLOCK" else f"item:{mat}"
            exhibit(f"treasury.{mat.lower()}", "block", block, accepts, points, "treasury", facing=wall.inward,
                    hits=[sign[0], wall.pos(2, F + 1, z)], sign=sign)
        for z in (45, 47, 49, 51, 53, 55, 57):
            for y in range(F + 1, F + 5):
                put(*wall.pos(2, y, z), "stripped_dark_oak_log[axis=y]")
    # exit portal in the south end wall
    for x in range(27, 34):
        for y in range(F, F + 7):
            put(x, y, 58, "crying_obsidian" if h3(x, y, 58, 9) < 0.25 else "obsidian")
    for x in range(28, 33):
        for y in range(F + 1, F + 6):
            put(x, y, 58, "nether_portal[axis=x]")
    put(30, F + 7, 57, "player_wall_head[facing=north]")
    put(30, F + 7, 58, "chiseled_polished_blackstone")
    for x in (26, 34):
        for y in range(F + 1, F + 8):
            put(x, y, 57, "polished_blackstone_wall" if y < F + 7 else "lantern[hanging=false,waterlogged=false]")
    # guide lectern by the arrival point
    put(27, F + 1, 52, "lectern[facing=east,has_book=true,powered=false]")


def built(x, z, pad=1):
    """True on and next to the building's footprint."""
    for (x1, z1, x2, z2) in ((17, 17, 43, 43), (22, 0, 38, 17), (22, 43, 38, 60), (0, 22, 17, 38), (43, 22, 60, 38)):
        if x1 - pad <= x <= x2 + pad and z1 - pad <= z <= z2 + pad:
            return True
    return False


def garden():
    """The island around the museum: a gravel path round the building, a big tree in each corner garden,
    bushes, flowers and lamp posts. It is what players see through the windows."""
    c = CANVAS
    path = Pal(("gravel", 3), ("coarse_dirt", 2), ("packed_mud", 1), seed=21, scale=2)
    for x in range(S):
        for z in range(S):
            if c.get(x, F, z).startswith(("grass_block", "moss_block", "coarse_dirt")) and built(x, z, 2) and not built(x, z, 0):
                put(x, F, z, path)
    flowers = ["poppy", "cornflower", "oxeye_daisy", "allium", "azure_bluet", "lily_of_the_valley", "dandelion"]
    for qx, qz, seed in ((10, 10, 1), (50, 10, 2), (10, 50, 3), (50, 50, 4)):
        parts.oak(c, qx, F + 1, qz, height=6, r=3.2, kind="oak" if seed % 2 else "cherry", seed=seed)
        for i in range(7):
            a = h3(qx, i, qz, 30 + seed) * 6.283
            r = 5 + h3(qz, i, qx, 31 + seed) * 4
            bx, bz = round(qx + math.cos(a) * r), round(qz + math.sin(a) * r)
            if not built(bx, bz, 1) and c.get(bx, F, bz).startswith(("grass_block", "moss_block")) and c.empty(bx, F + 1, bz):
                parts.bush(c, bx, F + 1, bz, r=1.3, seed=seed * 10 + i)
    for x in range(S):
        for z in range(S):
            if built(x, z, 2) or not c.get(x, F, z).startswith("grass_block") or not c.empty(x, F + 1, z):
                continue
            r = h3(x, 7, z, 44)
            if r < 0.10:
                put(x, F + 1, z, flowers[int(h3(z, 8, x, 45) * len(flowers))])
            elif r < 0.22:
                put(x, F + 1, z, "short_grass")
    # lamp posts at the corners of the path
    for (x, z) in ((20, 14), (40, 14), (20, 46), (40, 46), (14, 20), (46, 20), (14, 40), (46, 40)):
        if not c.empty(x, F + 1, z):
            continue
        for y in range(F + 1, F + 4):
            put(x, y, z, "polished_blackstone_wall")
        put(x, F + 4, z, "waxed_copper_lantern[hanging=false,waterlogged=false]")


def facade():
    """Outside walls: a dark plinth, timber pilasters every few blocks and a copper parapet on the hall roof."""
    c = CANVAS
    for (x, y, z), st in list(c.b.items()):
        if y != F + 1 or not (built(x, z, 0)):
            continue
    for x in range(S):
        for z in range(S):
            if not built(x, z, 0) or built(x, z, -1):
                continue
            if c.empty(x, F + 1, z):
                continue
            if (x + z) % 4 == 0 and not c.get(x, F + 4, z).endswith("pane]") and "glass" not in c.get(x, F + 5, z):
                for y in range(F + 1, F + 8):
                    if "glass" in c.get(x, y, z) or c.empty(x, y, z):
                        break
                    put(x, y, z, "stripped_dark_oak_log[axis=y]")
            put(x, F + 1, z, "polished_blackstone_bricks")
    # parapet round the hall roof
    for i in range(17, 44):
        for (x, z) in ((17, i), (43, i), (i, 17), (i, 43)):
            if c.empty(x, F + 12, z):
                put(x, F + 12, z, "waxed_weathered_cut_copper_slab[type=bottom,waterlogged=false]")


def build():
    island()
    outer_walls()
    hall()
    for w in ("n", "s", "e", "w"):
        wing_floor(w)
        wing_windows(w)
    records()
    trophies()
    armoury()
    treasury()
    for w in ("n", "s", "e", "w"):
        wing_lights(w)
    facade()
    garden()
    CANVAS.fix_connections()


GUIDE = (27, F + 1, 52)
OWNER_HEAD = (30, F + 7, 57)
TITLE_SIGN = None
PORTAL = (28, F + 1, 58, 32, F + 5, 58)
CLOSEUPS = {}
