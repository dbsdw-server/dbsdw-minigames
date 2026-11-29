"""Font glyphs: HUD icons and the chest-menu background; also the hit splash art (worn as a camera
overlay, see textures.splash_overlay).

Run: python3 tools/pack_src/glyphs.py <resourcepack dir>
Code points are the contract with messages.yml (see the plan's glyph table). White glyphs are
coloured by the text colour; full-colour icons are used with <white>.
"""

from __future__ import annotations

import json
import math
import random
import sys
from pathlib import Path

from palette import (BLUE, BROWN, CYAN, GOLD, LIME, GREEN, KHAKI_DARK, MAGENTA, OLIVE, OLIVE_DARK, OLIVE_LIGHT, ORANGE,
                     OUTLINE, RED, SAND, WHITE, YELLOW)
from pixel import Canvas, blob, darken, ellipse, erode, intersect, lighten, mask, polygon, rect, shift, subtract, union

# --------------------------------------------------------------- HUD icons (9 x 9)
S9 = (9, 9)


def drop() -> Canvas:
    c = Canvas(9)
    m = union(polygon(mask(S9), [(4, 0), (6.5, 4), (1.5, 4)]), ellipse(mask(S9), (1, 2.5, 7, 8)))
    c.fill(m, WHITE)
    c.fill(subtract(m, shift(m, -1, -1)), (205, 205, 205))
    c.px(3, 4, (255, 255, 255))
    c.outline(m, OUTLINE)
    return c


def grid(art: str, colour) -> Canvas:
    """9 x 9 icon from ASCII art: o outline, w white, c colour, d dark colour, l light colour."""
    rows = [r.strip() for r in art.strip("\n").split("\n")]
    pal = {"o": OUTLINE, "w": WHITE, "c": colour, "d": darken(colour, 0.3), "l": lighten(colour, 0.4)}
    c = Canvas(9)
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            if ch in pal:
                c.px(x, y, pal[ch])
    return c


ICONS = {
    "rapid_fire": (ORANGE, """
        ..ooooo..
        .occcwco.
        occcwwcdo
        occwwccdo
        ocwwwwwdo
        occcwwcdo
        ocdcwcddo
        .odwddddo
        ..ooooo..
    """),
    "triple_shot": (MAGENTA, """
        ..ooooo..
        .occccco.
        occcwwcdo
        occcwwcdo
        ocwwccwwo
        ocwwddwwo
        ocddddddo
        .oddddddo
        ..ooooo..
    """),
    "speed": (LIME, """
        ..ooooo..
        .occccco.
        ocwwcwwdo
        occwwcwwo
        occcwwcwo
        occwwcwwo
        ocwwdwwdo
        .oddddddo
        ..ooooo..
    """),
    "repair": (GREEN, """
        ..ooooo..
        .occccco.
        occcwccdo
        occcwccdo
        ocwwwwwdo
        occcwccdo
        ocdcwcddo
        .oddddddo
        ..ooooo..
    """),
}


def shield() -> Canvas:
    """A heater shield: gold rim and middle rib, light and dark olive halves, pointed bottom."""
    art = """
        ooooooooo
        ogggggggo
        ogllgddgo
        ogwlgddgo
        ogllgddgo
        .oglgdgo.
        ..oggGo..
        ...ogo...
        ....o....
    """
    pal = {"o": OUTLINE, "g": GOLD, "G": darken(GOLD, 0.3), "l": OLIVE_LIGHT, "d": OLIVE_DARK, "w": WHITE}
    c = Canvas(9)
    for y, row in enumerate(r.strip() for r in art.strip("\n").split("\n")):
        for x, ch in enumerate(row):
            if ch in pal:
                c.px(x, y, pal[ch])
    return c


def hit_marker() -> Canvas:
    c = Canvas(9)
    m = mask(S9)
    for i in range(9):
        if i not in (3, 4, 5):
            m.putpixel((i, i), 255)
            m.putpixel((8 - i, i), 255)
    c.fill(m, WHITE)
    return c


def bubble() -> Canvas:
    c = Canvas(9)
    ring = subtract(ellipse(mask(S9), (0, 0, 8, 8)), ellipse(mask(S9), (1.5, 1.5, 6.5, 6.5)))
    c.fill(ellipse(mask(S9), (1, 1, 7, 7)), CYAN, 90)
    c.fill(ring, CYAN)
    c.px(3, 2, WHITE).px(2, 3, WHITE)
    return c


def team_splat() -> Canvas:
    c = Canvas(9)
    rng = random.Random(9)
    m = union(blob(rng, 9, 4, 4.5, 3.2, bumps=4, wobble=0.5), ellipse(mask(S9), (7, 0, 8.5, 1.5)))
    c.fill(m, WHITE)
    c.fill(subtract(m, shift(m, -1, -1)), (200, 200, 200))
    return c


# --------------------------------------------------------------- hit splash overlay (256 x 144)

def overlay() -> Canvas:
    """Paint on the goggles: splats and drips around the screen edges, the centre stays clear."""
    w, h = 256, 144
    c = Canvas(w, h)
    rng = random.Random(77)
    m = mask((w, h))
    top = (256 - h) // 2  # blobs are drawn on a 256 x 256 square, then the middle band is kept
    spots = [(-6, 10, 34), (30, -8, 26), (250, 6, 30), (262, 70, 30), (220, 150, 34), (10, 140, 32),
             (128, -14, 18), (120, 160, 16), (-10, 80, 20), (190, -10, 20), (70, 150, 20)]
    for x, y, r in spots:
        r = r * 0.85
        b = blob(rng, 256, x, y + top, r, bumps=7, wobble=0.6).crop((0, top, w, top + h))
        m = union(m, b)
        for _ in range(5):
            a = rng.uniform(0, math.tau)
            d = r + rng.uniform(4, 16)
            rr = rng.uniform(1.5, 4)
            px, py = x + d * math.cos(a), y + d * math.sin(a)
            ellipse(m, (px - rr, py - rr, px + rr, py + rr))
    # drips running down from the top splats
    for x0 in (14, 40, 238, 118, 196):
        length = rng.randint(14, 34)
        rect(m, (x0, 0, x0 + 3, length), radius=1)
        ellipse(m, (x0 - 1, length - 2, x0 + 4, length + 3))
    c.fill(m, WHITE, 170)
    c.fill(subtract(m, erode(m, 2)), (225, 225, 225), 205)
    c.fill(subtract(erode(m, 4), shift(erode(m, 4), 3, 3)), WHITE, 215)
    return c


# --------------------------------------------------------------- chest-menu background (176 x 168)

# Slot frames (top-left corners) of a 3-row chest screen: chest rows, inventory rows, hotbar.
SLOT_ROWS = (17, 35, 53, 84, 102, 120, 142)


def menu_background() -> Canvas:
    """The whole 3-row chest screen: an olive camo top with paint splashes for the menu, a sand
    lower part where the client's dark "Inventory" label stays readable. Slot interiors are transparent,
    so the vanilla slots and the items in them show through whatever order the client draws in."""
    w, h = 176, 168
    c = Canvas(w, h)
    navy, light = OLIVE, SAND
    panel = rect(mask((w, h)), (0, 0, w - 1, h - 1), radius=4)
    top = intersect(panel, rect(mask((w, h)), (0, 0, w - 1, 71)))
    c.fill(panel, light)
    c.fill(top, navy)
    camo_rng = random.Random(21)
    for i in range(16):
        colour = (OLIVE_DARK, BROWN, OLIVE_LIGHT)[i % 3]
        x, y = camo_rng.uniform(0, w), camo_rng.uniform(16, 72)
        b = intersect(blob(camo_rng, w, x, y, camo_rng.uniform(8, 14), bumps=5, wobble=0.6).crop((0, 0, w, h)), top)
        c.fill(b, darken(colour, 0.15))
    c.fill(rect(mask((w, h)), (1, 72, w - 2, 72)), darken(light, 0.25))
    header = rect(mask((w, h)), (3, 3, w - 4, 14), radius=2)
    c.fill(header, OLIVE_DARK)
    rng = random.Random(5)
    for colour, x in ((RED, 128), (BLUE, 146), (YELLOW, 162)):
        b = intersect(blob(rng, w, x, 6, 6.5, bumps=5, wobble=0.5).crop((0, 0, w, h)), panel)
        c.fill(b, colour)
        c.fill(subtract(b, shift(b, -1, -1)), darken(colour, 0.3))
    for x0, length, colour in ((132, 20, RED), (151, 14, BLUE), (164, 24, YELLOW)):
        c.fill(union(rect(mask((w, h)), (x0, 10, x0 + 2, length), radius=1),
                     ellipse(mask((w, h)), (x0 - 1, length - 2, x0 + 3, length + 2))), colour)
    # a few paint drops on the light part
    for colour, (x, y, r) in ((RED, (166, 160, 3)), (BLUE, (160, 163, 2)), (YELLOW, (10, 162, 2))):
        c.fill(intersect(ellipse(mask((w, h)), (x - r, y - r, x + r, y + r)), panel), colour)
    for y in SLOT_ROWS:
        dark = y < 72
        frame_c = darken(OLIVE_DARK, 0.45) if dark else darken(light, 0.45)
        rim_c = lighten(navy, 0.25) if dark else WHITE
        for col in range(9):
            x = 7 + 18 * col
            c.fill(rect(mask((w, h)), (x, y, x + 17, y + 17)), frame_c)
            c.fill(rect(mask((w, h)), (x + 1, y + 17, x + 17, y + 17)), rim_c)
            c.fill(rect(mask((w, h)), (x + 17, y + 1, x + 17, y + 17)), rim_c)
            c.img.paste((0, 0, 0, 0), (x + 1, y + 1, x + 17, y + 17))
    c.fill(subtract(panel, erode(panel, 1)), OUTLINE)
    return c


# --------------------------------------------------------------- shop menu (3-row chest)

# Columns of the shop's groups: armour 0-2, weapons 4-5, grenades 7-8; columns 3 and 6 divide them.
SHOP_GROUPS = ((0, 2), (4, 5), (7, 8))
SHOP_AMBER = (0xFF, 0xB5, 0x2E)


def shop_background() -> Canvas:
    """The paintball shop: olive camo top. Row 0 holds three group plates (the plugin writes the group
    names on them), row 1 the item slots of each group with dividers between the groups, row 2 a dark
    price tag under every item slot (the plugin writes price or bought mark on it). Only the item slots
    and the player's inventory slots are holes, so empty slots elsewhere never show."""
    w, h = 176, 168
    c = Canvas(w, h)
    panel = rect(mask((w, h)), (0, 0, w - 1, h - 1), radius=4)
    top = intersect(panel, rect(mask((w, h)), (0, 0, w - 1, 71)))
    c.fill(panel, SAND)
    c.fill(top, OLIVE)
    camo_rng = random.Random(33)
    for i in range(16):
        colour = (OLIVE_DARK, BROWN, OLIVE_LIGHT)[i % 3]
        x, y = camo_rng.uniform(0, w), camo_rng.uniform(16, 72)
        b = intersect(blob(camo_rng, w, x, y, camo_rng.uniform(8, 14), bumps=5, wobble=0.6).crop((0, 0, w, h)), top)
        c.fill(b, darken(colour, 0.15))
    c.fill(rect(mask((w, h)), (1, 72, w - 2, 72)), darken(SAND, 0.25))
    c.fill(rect(mask((w, h)), (3, 3, w - 4, 14), radius=2), OLIVE_DARK)
    for first, last in SHOP_GROUPS:
        x0, x1 = 7 + 18 * first, 7 + 18 * last + 17
        plate = rect(mask((w, h)), (x0, 19, x1, 31), radius=2)
        c.shaded(plate, OUTLINE, light=0.12, shade=0.0)
        c.fill(rect(mask((w, h)), (x0 + 2, 31, x1 - 2, 31)), SHOP_AMBER)
        for col in range(first, last + 1):
            x = 7 + 18 * col
            # item slot (a hole) in row 1
            c.fill(rect(mask((w, h)), (x, 35, x + 17, 52)), darken(OLIVE_DARK, 0.45))
            c.fill(rect(mask((w, h)), (x + 1, 52, x + 17, 52)), lighten(OLIVE, 0.25))
            c.fill(rect(mask((w, h)), (x + 17, 36, x + 17, 52)), lighten(OLIVE, 0.25))
            c.img.paste((0, 0, 0, 0), (x + 1, 36, x + 17, 52))
            # price tag in row 2
            tag = rect(mask((w, h)), (x, 55, x + 17, 66), radius=2)
            c.shaded(tag, darken(OUTLINE, 0.0), light=0.1, shade=0.0)
    # dashed dividers between the groups
    for col in (3, 6):
        x = 7 + 18 * col + 8
        for y in range(20, 68, 3):
            c.fill(rect(mask((w, h)), (x, y, x + 1, y + 1)), darken(OLIVE_DARK, 0.35))
    for y in SLOT_ROWS[3:]:
        for col in range(9):
            x = 7 + 18 * col
            c.fill(rect(mask((w, h)), (x, y, x + 17, y + 17)), darken(SAND, 0.45))
            c.fill(rect(mask((w, h)), (x + 1, y + 17, x + 17, y + 17)), WHITE)
            c.fill(rect(mask((w, h)), (x + 17, y + 1, x + 17, y + 17)), WHITE)
            c.img.paste((0, 0, 0, 0), (x + 1, y + 1, x + 17, y + 17))
    c.fill(subtract(panel, erode(panel, 1)), OUTLINE)
    return c


def check_mark() -> Canvas:
    """A white tick, 7 x 7, coloured by the text colour."""
    c = Canvas(7)
    for x, y in ((0, 3), (1, 4), (2, 5), (3, 4), (4, 3), (5, 2), (6, 1), (1, 3), (2, 4), (3, 3), (4, 2), (5, 1)):
        c.px(x, y, WHITE)
    return c


def coin() -> Canvas:
    """A small amber coin with a dark rim, 7 x 7, full colour."""
    c = Canvas(7)
    m = ellipse(mask((7, 7)), (0, 0, 6, 6))
    c.shaded(m, SHOP_AMBER, light=0.3, shade=0.3)
    c.fill(subtract(m, erode(m, 1)), darken(SHOP_AMBER, 0.5))
    c.px(3, 2, darken(SHOP_AMBER, 0.4)).px(3, 3, darken(SHOP_AMBER, 0.4)).px(3, 4, darken(SHOP_AMBER, 0.4))
    return c


# A tiny 5 px tall capital font for the shop's plates and price tags: the vanilla font is too wide there
# (a four-digit price is wider than a tag, GRANATEN wider than its plate). Glyphs are 3 px wide, M and W 5,
# N 4; the plugin's ShopLayout.tinyWidth must agree. Every glyph touches its last column, so the game
# measures exactly that width.
TINY = {
    "A": ".X.|X.X|XXX|X.X|X.X", "B": "XX.|X.X|XX.|X.X|XX.", "C": ".XX|X..|X..|X..|.XX",
    "D": "XX.|X.X|X.X|X.X|XX.", "E": "XXX|X..|XX.|X..|XXX", "F": "XXX|X..|XX.|X..|X..",
    "G": ".XX|X..|X.X|X.X|.XX", "H": "X.X|X.X|XXX|X.X|X.X", "I": "XXX|.X.|.X.|.X.|XXX",
    "J": "..X|..X|..X|X.X|.X.", "K": "X.X|X.X|XX.|X.X|X.X", "L": "X..|X..|X..|X..|XXX",
    "M": "X...X|XX.XX|X.X.X|X...X|X...X", "N": "X..X|XX.X|X.XX|X..X|X..X", "O": ".X.|X.X|X.X|X.X|.X.",
    "P": "XX.|X.X|XX.|X..|X..", "Q": ".X.|X.X|X.X|XX.|.XX", "R": "XX.|X.X|XX.|X.X|X.X",
    "S": ".XX|X..|.X.|..X|XX.", "T": "XXX|.X.|.X.|.X.|.X.", "U": "X.X|X.X|X.X|X.X|XXX",
    "V": "X.X|X.X|X.X|X.X|.X.", "W": "X...X|X...X|X.X.X|XX.XX|X...X", "X": "X.X|X.X|.X.|X.X|X.X",
    "Y": "X.X|X.X|.X.|.X.|.X.", "Z": "XXX|..X|.X.|X..|XXX",
    "0": "XXX|X.X|X.X|X.X|XXX", "1": "XX.|.X.|.X.|.X.|XXX", "2": "XX.|..X|.X.|X..|XXX",
    "3": "XX.|..X|.X.|..X|XX.", "4": "X.X|X.X|XXX|..X|..X", "5": "XXX|X..|XX.|..X|XX.",
    "6": ".XX|X..|XXX|X.X|XXX", "7": "XXX|..X|.X.|.X.|.X.", "8": "XXX|X.X|XXX|X.X|XXX",
    "9": "XXX|X.X|XXX|..X|XX.",
}
TINY_CELL = 5


def tiny_sheet() -> Canvas:
    """The tiny font as one row of 5 x 5 cells, white so the text colour tints it."""
    c = Canvas(TINY_CELL * len(TINY), TINY_CELL)
    for i, art in enumerate(TINY.values()):
        for y, row in enumerate(art.split("|")):
            for x, ch in enumerate(row):
                if ch == "X":
                    c.px(TINY_CELL * i + x, y, WHITE)
    return c


# Text tops: a glyph's top lands at y = 13 - ascent in the chest screen (title baseline).
SHOP_HEAD_ASCENT = -10    # group names on the plates of row 0 (y 23 to 27)
SHOP_PRICE_ASCENT = -45   # prices on the tags of row 2 (y 58 to 62)
SHOP_TICK_ASCENT = -44    # the 7 px tick on the tags (y 57 to 63)
# Space glyphs in dbsdw:shop: -1 ... -128 and +1 ... +128 in powers of two.
SHOP_SPACES = {**{chr(0xF811 + i): -(1 << i) for i in range(8)}, **{chr(0xF821 + i): 1 << i for i in range(8)},
               "\uf800": -8, "\uf801": -169}


# --------------------------------------------------------------- fonts

HUD = [  # (char, file, ascent, height)
    ("", "drop", 8, 9), ("", "shield", 8, 9), ("", "rapid_fire", 8, 9),
    ("", "triple_shot", 8, 9), ("", "speed", 8, 9), ("", "repair", 8, 9),
    ("", "hit_marker", 8, 9), ("", "protected", 8, 9), ("", "team", 8, 9),
]
MENU_ASCENT, MENU_HEIGHT = 13, 168


def bitmap(file: str, ascent: int, height: int, char: str) -> dict:
    return {"type": "bitmap", "file": f"dbsdw:font/{file}.png", "ascent": ascent, "height": height,
            "chars": [char]}


def main(out: Path) -> None:
    base = out / "assets" / "dbsdw"
    tex = base / "textures" / "font"
    drop().save(tex / "drop.png")
    shield().save(tex / "shield.png")
    for name, (colour, art) in ICONS.items():
        grid(art, colour).save(tex / f"{name}.png")
    hit_marker().save(tex / "hit_marker.png")
    bubble().save(tex / "protected.png")
    team_splat().save(tex / "team.png")
    menu_background().save(tex / "menu.png")
    shop_background().save(tex / "shop.png")
    check_mark().save(tex / "check.png")
    coin().save(tex / "coin.png")
    tiny_sheet().save(tex / "tiny.png")

    def write(name: str, providers: list[dict]) -> None:
        path = base / "font" / f"{name}.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps({"providers": providers}, indent=2) + "\n", encoding="utf-8")

    # The space keeps its normal width, so messages can put spaces between icons in this font.
    write("hud", [bitmap(f, a, h, ch) for ch, f, a, h in HUD] + [{"type": "space", "advances": {" ": 4}}])
    write("menu", [bitmap("menu", MENU_ASCENT, MENU_HEIGHT, ""),
                   {"type": "space", "advances": {"": -8, "": -169}}])

    # The shop: background, cash coin, and the spaces the plugin places text with.
    write("shop", [bitmap("shop", MENU_ASCENT, MENU_HEIGHT, "\ue110"), bitmap("coin", 7, 7, "\ue112"),
                   {"type": "space", "advances": SHOP_SPACES}])

    def text_font(ascent: int, extra: list[dict]) -> list[dict]:
        sheet = {"type": "bitmap", "file": "dbsdw:font/tiny.png", "ascent": ascent, "height": TINY_CELL,
                 "chars": ["".join(TINY)]}
        return [{"type": "space", "advances": {" ": 3}}, sheet, *extra]

    write("shop_head", text_font(SHOP_HEAD_ASCENT, []))
    write("shop_price", text_font(SHOP_PRICE_ASCENT, [bitmap("check", SHOP_TICK_ASCENT, 7, "\ue111"),
                                                      bitmap("coin", SHOP_TICK_ASCENT, 7, "\ue112")]))


if __name__ == "__main__":
    main(Path(sys.argv[1]))
