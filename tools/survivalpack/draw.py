#!/usr/bin/env python3
"""Draw the DBSDW survival pack (textures + the JSON that uses them) into survivalpack/.

Needs Pillow. The host has no pip, so run it in the local docker image (see memory / README):
    docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/src" -w /src dbsdw-pillow python tools/survivalpack/draw.py

Everything is drawn from code with a fixed random seed, so the PNGs only change when this script does.
Then build the zip with: python3 tools/build_pack.py --src survivalpack --name dbsdw-survival-pack.zip

Look: warm parchment inside an oak frame, leaf corners, recessed slots; survival, not army.
Glyphs (font dbsdw:survival), kept in step with SurvivalUi:
  \\ue200-\\ue204 menu backgrounds (quests, quest tier, quest detail, profile, collections), 176x222,
  \\ue206 menu background of the daily and weekly quests (like the detail: rows drawn by row glyphs),
  \\ue207 / \\ue208 the /claim menu and its "your chunks" pages (DbsdwClaims, ClaimMenu),
  \\ue210 / \\ue211 progress bar piece full / empty (white, tinted by the text colour),
  \\uf800 = -8 px, \\uf801 = -169 px (move to the menu's left edge and back).
"""

from __future__ import annotations

import json
import math
import random
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2] / "survivalpack"
ASSETS = ROOT / "assets" / "dbsdw"

WOOD_DARK = (74, 50, 32, 255)
WOOD = (122, 86, 52, 255)
WOOD_LIGHT = (150, 109, 68, 255)
PARCHMENT = (234, 223, 196, 255)
PARCHMENT_DARK = (214, 198, 160, 255)
SLOT = (201, 180, 140, 255)
SLOT_SHADOW = (150, 128, 92, 255)
SLOT_LIGHT = (246, 238, 218, 255)
LEAF = (94, 140, 58, 255)
LEAF_LIGHT = (127, 176, 79, 255)
INK = (63, 42, 20, 255)
TIERS = {"beginner": (143, 203, 107), "apprentice": (95, 179, 161), "skilled": (108, 155, 210),
         "expert": (176, 124, 216), "master": (232, 184, 74)}


def save(img: Image.Image, rel: str) -> None:
    path = ASSETS / "textures" / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    img.save(path, optimize=True)


def write_json(rel: str, data: dict, root: Path = ASSETS) -> None:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


# ---- menu backgrounds ----------------------------------------------------------------------------------------------

def slot(d: ImageDraw.ImageDraw, x: int, y: int) -> None:
    """An 18x18 recessed slot whose top-left corner is (x, y), like vanilla's but in parchment tones."""
    d.rectangle([x, y, x + 17, y + 17], fill=SLOT)
    d.line([x, y, x + 16, y], fill=SLOT_SHADOW)
    d.line([x, y, x, y + 16], fill=SLOT_SHADOW)
    d.line([x + 1, y + 17, x + 17, y + 17], fill=SLOT_LIGHT)
    d.line([x + 17, y + 1, x + 17, y + 17], fill=SLOT_LIGHT)


def leaf_corner(d: ImageDraw.ImageDraw, x: int, y: int, fx: int, fy: int) -> None:
    """A small sprig of leaves in a corner; fx/fy (+1/-1) point it into the panel."""
    for i in range(7):
        d.point((x + fx * i, y + fy * (i // 2)), fill=LEAF)
    for lx, ly in [(2, 1), (4, 2), (6, 3), (1, 3), (3, 4)]:
        d.point((x + fx * lx, y + fy * ly), fill=LEAF_LIGHT)
        d.point((x + fx * (lx + 1), y + fy * ly), fill=LEAF)


def ornament(d: ImageDraw.ImageDraw, kind: str, x: int, y: int) -> None:
    """A 10x10 picture at the right of the title band."""
    if kind == "quests":  # open book
        d.rectangle([x, y + 2, x + 4, y + 8], fill=(246, 238, 218, 255), outline=INK)
        d.rectangle([x + 5, y + 2, x + 9, y + 8], fill=(246, 238, 218, 255), outline=INK)
        for r in (4, 6):
            d.line([x + 1, y + r, x + 3, y + r], fill=SLOT_SHADOW)
            d.line([x + 6, y + r, x + 8, y + r], fill=SLOT_SHADOW)
    elif kind == "tier":  # banner
        d.line([x + 1, y, x + 8, y], fill=WOOD_DARK)
        d.polygon([(x + 2, y + 1), (x + 7, y + 1), (x + 7, y + 9), (x + 4, y + 7), (x + 2, y + 9)], fill=(176, 64, 48, 255))
        d.point((x + 4, y + 4), fill=(232, 184, 74, 255))
    elif kind in ("detail", "periodic"):  # scroll
        d.rectangle([x + 1, y + 1, x + 8, y + 8], fill=(246, 238, 218, 255), outline=INK)
        d.line([x, y + 1, x + 9, y + 1], fill=WOOD)
        d.line([x, y + 8, x + 9, y + 8], fill=WOOD)
        for r in (3, 5):
            d.line([x + 2, y + r, x + 7, y + r], fill=SLOT_SHADOW)
    elif kind == "profile":  # shield
        d.polygon([(x + 1, y), (x + 8, y), (x + 8, y + 5), (x + 4, y + 9), (x + 1, y + 5)], fill=(108, 155, 210, 255), outline=INK)
        d.line([x + 4, y + 1, x + 4, y + 7], fill=(232, 184, 74, 255))
    elif kind == "collections":  # chest
        d.rectangle([x, y + 2, x + 9, y + 9], fill=WOOD_LIGHT, outline=WOOD_DARK)
        d.line([x, y + 5, x + 9, y + 5], fill=WOOD_DARK)
        d.rectangle([x + 4, y + 4, x + 5, y + 6], fill=(232, 184, 74, 255))


def background(kind: str, seed: int) -> Image.Image:
    rnd = random.Random(seed)
    img = Image.new("RGBA", (176, 222), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    # oak frame with grain
    d.rounded_rectangle([0, 0, 175, 221], radius=4, fill=WOOD, outline=WOOD_DARK)
    for _ in range(140):
        x, y = rnd.randrange(2, 174), rnd.randrange(2, 220)
        d.line([x, y, x + rnd.randrange(2, 6), y], fill=WOOD_LIGHT if rnd.random() < 0.5 else WOOD_DARK)
    # parchment
    d.rounded_rectangle([4, 4, 171, 217], radius=2, fill=PARCHMENT)
    for _ in range(900):
        x, y = rnd.randrange(5, 171), rnd.randrange(5, 217)
        d.point((x, y), fill=PARCHMENT_DARK)
    # title band and ornament
    d.line([6, 15, 169, 15], fill=PARCHMENT_DARK)
    ornament(d, kind, 160, 4)
    # container slots (6 rows) and the player inventory (3 rows + hotbar)
    for row in range(6):
        for col in range(9):
            if kind not in ROW_MENUS or (row, col) in ROW_MENUS[kind]:
                slot(d, 7 + col * 18, 17 + row * 18)
    # divider: a vine between the menu and the inventory, after the client's "Inventory" label at (8, 128)
    for x in range(70, 166):
        d.point((x, 132 + (1 if (x // 6) % 2 else 0)), fill=LEAF)
        if x % 12 == 3:
            d.point((x, 131), fill=LEAF_LIGHT)
            d.point((x + 1, 131), fill=LEAF_LIGHT)
    for row in range(3):
        for col in range(9):
            slot(d, 7 + col * 18, 139 + row * 18)
    for col in range(9):
        slot(d, 7 + col * 18, 197)
    # leaf corners on the frame
    leaf_corner(d, 2, 2, 1, 1)
    leaf_corner(d, 173, 2, -1, 1)
    leaf_corner(d, 2, 219, 1, -1)
    leaf_corner(d, 173, 219, -1, -1)
    return img


# ---- the Bosco Bazaar main menu (/shop, a Skript menu) ---------------------------------------------------------------
# Skript gives menu titles as plain text, so this background lives in the default font (minecraft:default):
#  = the 176x222 picture,  = -8 px,  = -169 px. The Skript only uses them once the client
# reported the pack as loaded; without the pack the shop keeps its glass-pane look.
# Slots are drawn only where the menu puts buttons (bzOpenMain in bazaar_gui.sk); each row of goods sits on a
# coloured shelf, the title sits on a hanging sign under a striped awning.
BOSCO_ORANGE = (255, 138, 91, 255)
BOSCO_TEAL = (32, 162, 176, 255)
CREAM = (250, 240, 214, 255)
GOLD = (232, 184, 74, 255)
GOLD_DARK = (176, 128, 40, 255)
RIBBONS = {1: BOSCO_TEAL, 2: GOLD, 3: (232, 96, 80, 255), 4: (150, 110, 200, 255)}  # categories, deals, trending, more


def coin_stack(d: ImageDraw.ImageDraw, x: int, y: int, n: int) -> None:
    """n coins stacked upwards from (x, y): each 7x3 with a dark rim."""
    for i in range(n):
        top = y - i * 2
        d.ellipse([x, top, x + 6, top + 3], fill=GOLD, outline=GOLD_DARK)
    d.point((x + 2, y - (n - 1) * 2 + 1), fill=(255, 236, 140, 255))


def ribbon(d: ImageDraw.ImageDraw, x: int, y: int, colour: tuple) -> None:
    """A small pennant 8 wide, 14 tall, pointing down; (x, y) is its top-left."""
    dark = tuple(max(0, c - 60) for c in colour[:3]) + (255,)
    d.polygon([(x, y), (x + 7, y), (x + 7, y + 13), (x + 3, y + 10), (x, y + 13)], fill=colour, outline=dark)
    d.line([x + 1, y + 1, x + 6, y + 1], fill=tuple(min(255, c + 50) for c in colour[:3]) + (255,))


def shop_background(seed: int) -> Image.Image:
    rnd = random.Random(seed)
    img = background("quests", seed)
    d = ImageDraw.Draw(img)
    # clear the menu part; the inventory below stays as in every survival menu
    d.rectangle([5, 4, 170, 127], fill=PARCHMENT)
    for _ in range(500):
        x, y = rnd.randrange(5, 171), rnd.randrange(5, 127)
        d.point((x, y), fill=PARCHMENT_DARK)
    # striped awning over the title band with a scalloped edge
    stripes = [BOSCO_ORANGE, CREAM, BOSCO_TEAL, CREAM]
    for x in range(5, 171):
        d.line([x, 4, x, 11], fill=stripes[((x - 5) // 8) % 4])
    for i, x in enumerate(range(5, 171, 8)):
        d.pieslice([x, 8, x + 7, 15], 0, 180, fill=stripes[i % 4])
    d.line([4, 3, 171, 3], fill=WOOD_DARK)
    # hanging sign for the title text (the client draws the title at x 8, y 6, about 7 px tall)
    d.line([12, 3, 12, 4], fill=INK)
    d.line([76, 3, 76, 4], fill=INK)
    d.rounded_rectangle([5, 4, 84, 14], radius=2, fill=WOOD_DARK, outline=(52, 34, 20, 255))
    # header: gold rim around the slot of the shop star, coin stacks on both sides
    d.rounded_rectangle([77, 16, 98, 36], radius=2, fill=GOLD, outline=GOLD_DARK)
    slot(d, 79, 17)
    for x, n in ((44, 3), (53, 4), (62, 2), (108, 2), (117, 4), (126, 3)):
        coin_stack(d, x, 30, n)
    # display case: oak frame around rows 1-4, columns 1-7
    d.rectangle([22, 32, 153, 108], fill=WOOD, outline=WOOD_DARK)
    d.rectangle([24, 34, 151, 106], fill=PARCHMENT_DARK)
    for row in range(1, 5):
        for col in range(1, 8):
            slot(d, 7 + col * 18, 17 + row * 18)
        ribbon(d, 11, 17 + row * 18 + 2, RIBBONS[row])
        ribbon(d, 157, 17 + row * 18 + 2, RIBBONS[row])
    # bottom bar of buttons
    d.rectangle([5, 106, 170, 126], fill=WOOD_LIGHT, outline=WOOD_DARK)
    for col in range(9):
        slot(d, 7 + col * 18, 107)
    return img


# ---- small glyphs and item icons -----------------------------------------------------------------------------------

def bar_piece(full: bool) -> Image.Image:
    img = Image.new("RGBA", (4, 7), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    colour = (255, 255, 255, 255) if full else (200, 200, 200, 255)
    d.rectangle([0, 1, 3, 5], fill=colour)
    d.line([1, 0, 2, 0], fill=colour)
    d.line([1, 6, 2, 6], fill=colour)
    return img


def tier_badge(colour: tuple[int, int, int], level: int) -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    dark = tuple(max(0, c - 70) for c in colour) + (255,)
    light = tuple(min(255, c + 50) for c in colour) + (255,)
    d.ellipse([1, 1, 14, 14], fill=colour + (255,), outline=dark)
    d.arc([3, 3, 12, 12], 200, 290, fill=light)
    # one pip per level, in a row
    start = 8 - level
    for n in range(level):
        d.rectangle([start + n * 2, 7, start + n * 2, 9], fill=(255, 250, 230, 255))
    d.line([6, 14, 4, 15], fill=dark)
    d.line([9, 14, 11, 15], fill=dark)
    return img


def claim_icon() -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rectangle([2, 6, 13, 14], fill=(150, 109, 68, 255), outline=WOOD_DARK)
    d.rectangle([2, 4, 13, 7], fill=(170, 125, 78, 255), outline=WOOD_DARK)
    d.rectangle([7, 6, 8, 9], fill=(232, 184, 74, 255))
    for x, y in [(4, 1), (11, 2), (8, 0)]:
        d.point((x, y), fill=(255, 236, 140, 255))
        d.point((x - 1, y + 1), fill=(255, 236, 140, 160))
        d.point((x + 1, y + 1), fill=(255, 236, 140, 160))
    return img


def sun_icon() -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for x0, y0, x1, y1 in [(7, 0, 8, 2), (7, 13, 8, 15), (0, 7, 2, 8), (13, 7, 15, 8)]:
        d.rectangle([x0, y0, x1, y1], fill=(240, 190, 60, 255))
    for p in [(2, 2), (13, 2), (2, 13), (13, 13)]:
        d.point(p, fill=(240, 190, 60, 255))
    d.ellipse([3, 3, 12, 12], fill=(255, 214, 80, 255), outline=(214, 150, 40, 255))
    return img


def calendar_icon() -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rectangle([1, 2, 14, 14], fill=(246, 238, 218, 255), outline=INK)
    d.rectangle([1, 2, 14, 5], fill=(108, 155, 210, 255), outline=INK)
    for r in range(2):
        for c in range(4):
            d.point((3 + c * 3, 8 + r * 3), fill=SLOT_SHADOW)
    d.point((9, 11), fill=(176, 64, 48, 255))
    d.line([4, 1, 4, 3], fill=INK)
    d.line([11, 1, 11, 3], fill=INK)
    return img


def pack_icon() -> Image.Image:
    img = background("quests", 99).crop((0, 0, 64, 64)).resize((128, 128), Image.NEAREST)
    d = ImageDraw.Draw(img)
    d.rectangle([28, 34, 62, 94], fill=(246, 238, 218, 255), outline=INK, width=3)
    d.rectangle([66, 34, 100, 94], fill=(246, 238, 218, 255), outline=INK, width=3)
    for y in range(46, 86, 10):
        d.line([34, y, 56, y], fill=SLOT_SHADOW, width=2)
        d.line([72, y, 94, y], fill=SLOT_SHADOW, width=2)
    d.ellipse([88, 14, 116, 42], fill=LEAF_LIGHT, outline=LEAF, width=3)
    return img


# ---- the progress plaque above a menu ------------------------------------------------------------------------------
# All plaque glyphs are 32 px tall with ascent 31, so their top row sits 18 px above the menu (a menu background with
# ascent 13 starts at the menu's top edge). The plaque uses rows 0-15 of that; the rest is transparent.
PLAQUE_TRACK = (8, 133)  # inner x range of the bar: 42 pieces of 3 px (SurvivalUi.PLAQUE_PIECES)
DIGITS = {
    "0": ["111", "101", "101", "101", "111"], "1": ["010", "110", "010", "010", "111"],
    "2": ["111", "001", "111", "100", "111"], "3": ["111", "001", "111", "001", "111"],
    "4": ["101", "101", "111", "001", "001"], "5": ["111", "100", "111", "001", "111"],
    "6": ["111", "100", "111", "101", "111"], "7": ["111", "001", "001", "001", "001"],
    "8": ["111", "101", "111", "101", "111"], "9": ["111", "101", "111", "001", "111"],
    "%": ["11001", "11010", "00100", "01011", "10011"],
}


def plaque() -> Image.Image:
    img = Image.new("RGBA", (176, 32), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, 175, 15], radius=3, fill=WOOD, outline=WOOD_DARK)
    d.rounded_rectangle([2, 2, 173, 13], radius=1, fill=PARCHMENT)
    d.rectangle([7, 4, 134, 11], fill=(96, 72, 48, 255), outline=SLOT_SHADOW)
    d.line([8, 5, 133, 5], fill=(80, 58, 38, 255))
    leaf_corner(d, 2, 2, 1, 1)
    leaf_corner(d, 173, 13, -1, -1)
    return img


def fill_piece() -> Image.Image:
    """One 3 px step of the bar fill, white so the text colour tints it; a lighter top row gives it a shine."""
    img = Image.new("RGBA", (3, 32), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rectangle([0, 6, 2, 10], fill=(225, 225, 225, 255))
    d.line([0, 5, 2, 5], fill=(255, 255, 255, 255))
    return img


def digit(rows: list[str]) -> Image.Image:
    img = Image.new("RGBA", (len(rows[0]), 32), (0, 0, 0, 0))
    for y, row in enumerate(rows):
        for x, bit in enumerate(row):
            if bit == "1":
                img.putpixel((x, 5 + y), (255, 255, 255, 255))
    return img


def shifts() -> dict[str, int]:
    """Space glyphs: \uf810+i moves back 2^i px, \uf830+i moves forward 2^i px (i = 0..8), so code can reach any x."""
    advances = {}
    for i in range(9):
        advances[chr(0xF810 + i)] = -(2 ** i)
        advances[chr(0xF830 + i)] = 2 ** i
    return advances


# ---- goal rows in the quest detail ---------------------------------------------------------------------------------
# The detail menu draws no slots in rows 1-4; each goal gets a row glyph instead: its slot (column 1) and a wide bar
# track over columns 2-7. Fill pieces (3 px, white, tinted by the text colour) go in the track. Row r (1-4) has its
# slot top at menu y 17 + 18r; a glyph's top is at 13 - ascent.
DETAIL_SLOTS = {(0, 4), (5, 0), (5, 2), (5, 4), (5, 6)}  # (row, column): summary, back, track, reward, claim
# The daily and weekly menu shows its quests the same way, one per row; it only has the period button and back.
PERIODIC_SLOTS = {(0, 4), (5, 4)}
ROW_MENUS = {"detail": DETAIL_SLOTS, "periodic": PERIODIC_SLOTS}


def goal_row() -> Image.Image:
    """Slot at x 0-17, track at x 19-126 (y 5-12): the row starts at menu x 25 (column 1)."""
    img = Image.new("RGBA", (127, 18), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    slot(d, 0, 0)
    d.rectangle([19, 5, 126, 12], fill=(96, 72, 48, 255), outline=SLOT_SHADOW)
    d.line([20, 6, 125, 6], fill=(80, 58, 38, 255))
    return img


def goal_fill() -> Image.Image:
    img = Image.new("RGBA", (3, 6), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rectangle([0, 1, 2, 5], fill=(225, 225, 225, 255))
    d.line([0, 0, 2, 0], fill=(255, 255, 255, 255))
    return img


# ---- the /claim menu (DbsdwClaims) ------------------------------------------------------------------------------
# Layout (ClaimMenuLayout): column 0 rows 0-4 information, columns 1-7 rows 0-4 a map of the chunks around the player
# (north up, the player in the centre cell), column 8 rows 0-4 actions, bottom row slots 45 (rules), 49 (close) and
# 53 (unclaim). Free chunks show the drawn map; claimed ones are covered by coloured panes.
CLAIM_BLUE = (127, 182, 234, 255)
CLAIM_BLUE_DARK = (70, 112, 160, 255)
MAP_PAPER = (226, 212, 172, 255)
MAP_PAPER_DARK = (205, 186, 140, 255)
MAP_LINE = (168, 142, 98, 255)


def frame(rnd: random.Random) -> tuple[Image.Image, ImageDraw.ImageDraw]:
    """The oak frame and parchment every survival menu shares, with the vine divider and the player inventory."""
    img = Image.new("RGBA", (176, 222), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, 175, 221], radius=4, fill=WOOD, outline=WOOD_DARK)
    for _ in range(140):
        x, y = rnd.randrange(2, 174), rnd.randrange(2, 220)
        d.line([x, y, x + rnd.randrange(2, 6), y], fill=WOOD_LIGHT if rnd.random() < 0.5 else WOOD_DARK)
    d.rounded_rectangle([4, 4, 171, 217], radius=2, fill=PARCHMENT)
    for _ in range(900):
        x, y = rnd.randrange(5, 171), rnd.randrange(5, 217)
        d.point((x, y), fill=PARCHMENT_DARK)
    d.line([6, 15, 169, 15], fill=PARCHMENT_DARK)
    for x in range(70, 166):
        d.point((x, 132 + (1 if (x // 6) % 2 else 0)), fill=LEAF)
        if x % 12 == 3:
            d.point((x, 131), fill=LEAF_LIGHT)
            d.point((x + 1, 131), fill=LEAF_LIGHT)
    for row in range(3):
        for col in range(9):
            slot(d, 7 + col * 18, 139 + row * 18)
    for col in range(9):
        slot(d, 7 + col * 18, 197)
    leaf_corner(d, 2, 2, 1, 1)
    leaf_corner(d, 173, 2, -1, 1)
    leaf_corner(d, 2, 219, 1, -1)
    leaf_corner(d, 173, 219, -1, -1)
    return img, d


def claim_shield(d: ImageDraw.ImageDraw, x: int, y: int) -> None:
    """The 10x10 claim shield in the title band."""
    d.polygon([(x + 1, y), (x + 8, y), (x + 8, y + 5), (x + 4, y + 9), (x + 1, y + 5)], fill=CLAIM_BLUE, outline=INK)
    d.line([x + 2, y + 2, x + 7, y + 2], fill=(246, 238, 218, 255))
    d.line([x + 4, y + 3, x + 4, y + 7], fill=CLAIM_BLUE_DARK)


def compass(d: ImageDraw.ImageDraw, cx: int, cy: int) -> None:
    """A small compass rose with its north point in the claim blue."""
    d.polygon([(cx, cy - 7), (cx + 2, cy), (cx - 2, cy)], fill=CLAIM_BLUE_DARK)
    d.polygon([(cx, cy + 7), (cx + 2, cy), (cx - 2, cy)], fill=MAP_LINE)
    d.polygon([(cx - 7, cy), (cx, cy - 2), (cx, cy + 2)], fill=MAP_LINE)
    d.polygon([(cx + 7, cy), (cx, cy - 2), (cx, cy + 2)], fill=MAP_LINE)
    d.point((cx, cy), fill=(246, 238, 218, 255))
    # an N next to the north point, 4x5 pixels
    for px, py in [(0, 0), (0, 1), (0, 2), (0, 3), (0, 4), (1, 1), (2, 2), (3, 0), (3, 1), (3, 2), (3, 3), (3, 4)]:
        d.point((cx + 4 + px, cy - 8 + py), fill=INK)


def wood_panel(d: ImageDraw.ImageDraw, rnd: random.Random, box: tuple[int, int, int, int]) -> None:
    """A carved oak board with grain, a dark rim and a lit top edge."""
    x0, y0, x1, y1 = box
    d.rectangle(box, fill=WOOD, outline=WOOD_DARK)
    for _ in range((x1 - x0) * (y1 - y0) // 14):
        x, y = rnd.randrange(x0 + 1, x1), rnd.randrange(y0 + 1, y1)
        d.line([x, y, min(x1 - 1, x + rnd.randrange(1, 4)), y], fill=WOOD_LIGHT if rnd.random() < 0.45 else WOOD_DARK)
    d.line([x0 + 1, y0 + 1, x1 - 1, y0 + 1], fill=WOOD_LIGHT)


def wood_slot(d: ImageDraw.ImageDraw, x: int, y: int) -> None:
    """An 18x18 slot sunk into wood: darker inside, a shadow top-left and a lit edge bottom-right."""
    d.rectangle([x, y, x + 17, y + 17], fill=(92, 64, 40, 255))
    d.line([x, y, x + 16, y], fill=(52, 34, 20, 255))
    d.line([x, y, x, y + 16], fill=(52, 34, 20, 255))
    d.line([x + 1, y + 17, x + 17, y + 17], fill=WOOD_LIGHT)
    d.line([x + 17, y + 1, x + 17, y + 17], fill=WOOD_LIGHT)


def claims_background(seed: int) -> Image.Image:
    rnd = random.Random(seed)
    img, d = frame(rnd)
    # title ribbon: a blue cloth tab with the shield, to the right of the title text
    d.polygon([(150, 3), (171, 3), (171, 15), (160, 12), (150, 15)], fill=CLAIM_BLUE_DARK)
    d.line([150, 3, 171, 3], fill=CLAIM_BLUE)
    claim_shield(d, 156, 4)
    # oak boards left and right of the map, and along the bottom row
    wood_panel(d, rnd, (5, 16, 25, 107))
    wood_panel(d, rnd, (150, 16, 170, 107))
    wood_panel(d, rnd, (5, 106, 170, 125))
    for row in range(5):
        wood_slot(d, 7, 17 + row * 18)
        wood_slot(d, 151, 17 + row * 18)
    for col in (0, 4, 8):
        wood_slot(d, 7 + col * 18, 107)
    # brass studs on the bottom board between the slots
    for x in (52, 64, 112, 124):
        d.point((x, 115), fill=(232, 184, 74, 255))
        d.point((x + 1, 116), fill=(150, 100, 30, 255))
    compass(d, 7 + 2 * 18 + 9, 116)
    claim_shield(d, 7 + 6 * 18 + 4, 111)
    # the map: aged paper, burnt edges, two folds, a dotted chunk grid and soft contour lines
    mx0, my0, mx1, my1 = 25, 17, 25 + 7 * 18 - 1, 17 + 5 * 18 - 1
    d.rectangle([mx0 - 1, my0 - 1, mx1 + 1, my1 + 1], outline=(52, 34, 20, 255))
    d.rectangle([mx0, my0, mx1, my1], fill=MAP_PAPER)
    for _ in range(700):
        d.point((rnd.randrange(mx0, mx1 + 1), rnd.randrange(my0, my1 + 1)), fill=MAP_PAPER_DARK)
    burnt = [(150, 112, 66, 255), (176, 140, 92, 255), (196, 168, 120, 255)]
    for i, colour in enumerate(burnt):
        d.rectangle([mx0 + i, my0 + i, mx1 - i, my1 - i], outline=colour)
    for _ in range(40):  # ragged burn spots on the rim
        x, y = rnd.randrange(mx0, mx1 + 1), rnd.choice([my0 + 3, my1 - 3, rnd.randrange(my0, my1 + 1)])
        if x < mx0 + 4 or x > mx1 - 4 or y <= my0 + 3 or y >= my1 - 3:
            d.point((x, y), fill=burnt[1])
    for _ in range(6):
        y = rnd.randrange(my0 + 6, my1 - 6)
        amp, phase, period = rnd.uniform(2, 5), rnd.uniform(0, 6.28), rnd.choice([9, 11, 13])
        for x in range(mx0 + 4, mx1 - 3):
            yy = int(y + amp * math.sin(phase + x / period))
            if my0 + 3 < yy < my1 - 3 and x % 3:
                d.point((x, yy), fill=MAP_PAPER_DARK)
    fx, fy = mx0 + 3 * 18 + 9, my0 + 2 * 18 + 9  # folds through the middle of the map
    for y in range(my0 + 3, my1 - 2):
        d.point((fx, y), fill=(240, 230, 200, 255))
        d.point((fx + 1, y), fill=MAP_PAPER_DARK)
    for x in range(mx0 + 3, mx1 - 2):
        d.point((x, fy), fill=(240, 230, 200, 255))
        d.point((x, fy + 1), fill=MAP_PAPER_DARK)
    for col in range(1, 7):
        x = mx0 + col * 18
        for y in range(my0 + 3, my1 - 2, 2):
            d.point((x, y), fill=MAP_LINE)
    for row in range(1, 5):
        y = my0 + row * 18
        for x in range(mx0 + 3, mx1 - 2, 2):
            d.point((x, y), fill=MAP_LINE)
    return img


def claims_list_background(seed: int) -> Image.Image:
    """The "your chunks" pages: a ledger of five rows of chunk cards, back / previous / close / next at the bottom."""
    rnd = random.Random(seed)
    img, d = frame(rnd)
    d.polygon([(150, 3), (171, 3), (171, 15), (160, 12), (150, 15)], fill=CLAIM_BLUE_DARK)
    d.line([150, 3, 171, 3], fill=CLAIM_BLUE)
    claim_shield(d, 156, 4)
    d.rectangle([5, 16, 170, 107], fill=MAP_PAPER, outline=(52, 34, 20, 255))
    for _ in range(600):
        d.point((rnd.randrange(6, 170), rnd.randrange(17, 107)), fill=MAP_PAPER_DARK)
    for row in range(5):  # ledger lines under every row
        d.line([6, 17 + row * 18 + 17, 169, 17 + row * 18 + 17], fill=MAP_LINE)
        for col in range(9):
            slot(d, 7 + col * 18, 17 + row * 18)
    wood_panel(d, rnd, (5, 106, 170, 125))
    for col in (0, 3, 4, 5):
        wood_slot(d, 7 + col * 18, 107)
    return img


# ---- /claim menu icons (item models dbsdw:claim_*) -----------------------------------------------------------------

GOLD = (232, 184, 74, 255)
GOLD_DARK = (150, 100, 30, 255)
GOLD_LIGHT = (255, 230, 150, 255)
STEEL = (200, 206, 214, 255)
STEEL_DARK = (96, 102, 112, 255)
RED = (200, 64, 52, 255)
RED_DARK = (120, 32, 26, 255)
GREEN = (110, 180, 80, 255)
GREEN_DARK = (50, 100, 40, 255)
PAPER = (246, 238, 218, 255)
GREY = (150, 150, 150, 255)
GREY_DARK = (80, 80, 80, 255)
BLUE = CLAIM_BLUE
BLUE_DARK = (52, 92, 140, 255)


def canvas(size: int = 16) -> tuple[Image.Image, ImageDraw.ImageDraw]:
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    return img, ImageDraw.Draw(img)


def shield_shape(d: ImageDraw.ImageDraw, fill, dark, light) -> None:
    d.polygon([(2, 1), (13, 1), (13, 8), (8, 14), (7, 14), (2, 8)], fill=fill, outline=dark)
    d.line([3, 2, 3, 8], fill=light)
    d.line([3, 2, 12, 2], fill=light)


def icon_shield(kind: str) -> Image.Image:
    img, d = canvas()
    if kind == "unclaimed":
        shield_shape(d, (170, 160, 140, 255), GREY_DARK, (205, 198, 180, 255))
        return img
    shield_shape(d, BLUE, BLUE_DARK, (190, 222, 250, 255))
    # a small white keep with battlements: the base that is protected
    d.rectangle([5, 6, 10, 11], fill=PAPER)
    for x in (5, 7, 9):
        d.rectangle([x, 4, x + 1, 5], fill=PAPER)
    d.rectangle([7, 9, 8, 11], fill=BLUE_DARK)
    if kind == "ending":
        for x, y in [(9, 1), (10, 2), (9, 3), (10, 4), (11, 5), (10, 6), (11, 7), (12, 8)]:
            d.point((x, y), fill=INK)
    elif kind == "unclaim":
        d.line([4, 3, 11, 10], fill=RED, width=2)
        d.line([11, 3, 4, 10], fill=RED, width=2)
    elif kind == "keep":
        d.line([4, 8, 6, 10], fill=GREEN, width=2)
        d.line([6, 10, 11, 4], fill=GREEN, width=2)
    return img


def icon_coins() -> Image.Image:
    img, d = canvas()
    for x0, y0 in [(1, 9), (5, 10), (3, 6), (7, 6), (5, 2)]:
        d.ellipse([x0, y0, x0 + 8, y0 + 4], fill=GOLD, outline=GOLD_DARK)
        d.line([x0 + 2, y0 + 1, x0 + 5, y0 + 1], fill=GOLD_LIGHT)
    return img


def icon_map() -> Image.Image:
    img, d = canvas()
    panels = [(1, 3, 5, 13), (5, 2, 10, 12), (10, 3, 14, 13)]
    for i, (x0, y0, x1, y1) in enumerate(panels):
        d.rectangle([x0, y0, x1, y1], fill=PAPER if i % 2 == 0 else (222, 207, 170, 255), outline=WOOD_DARK)
    d.ellipse([3, 6, 8, 10], fill=(140, 190, 100, 255))
    d.line([9, 4, 12, 11], fill=(100, 150, 220, 255))
    d.rectangle([6, 5, 8, 7], outline=BLUE_DARK)
    return img


def icon_swords(crossed: bool) -> Image.Image:
    img, d = canvas()
    def sword(im: Image.Image) -> Image.Image:
        dd = ImageDraw.Draw(im)
        for i in range(9):  # blade from top-left down to the guard, outlined
            dd.point((2 + i, 1 + i), fill=STEEL_DARK)
            dd.point((3 + i, 1 + i), fill=STEEL)
            dd.point((3 + i, 2 + i), fill=(240, 244, 250, 255))
            dd.point((4 + i, 2 + i), fill=STEEL_DARK)
        dd.line([9, 13, 13, 9], fill=GOLD_DARK, width=1)
        dd.line([10, 13, 13, 10], fill=GOLD, width=1)
        dd.line([12, 12, 14, 14], fill=WOOD_DARK, width=2)
        return im
    if crossed:
        a = sword(Image.new("RGBA", (16, 16), (0, 0, 0, 0)))
        img.alpha_composite(a.transpose(Image.FLIP_LEFT_RIGHT))
        img.alpha_composite(a)
        d.point((7, 7), fill=(255, 120, 90, 255))
        d.point((8, 6), fill=(255, 220, 140, 255))
        return img
    # a sword resting point down, a green leaf tied to the grip: no fight
    d.rectangle([7, 4, 8, 14], fill=STEEL, outline=STEEL_DARK)
    d.line([7, 5, 7, 13], fill=(240, 244, 250, 255))
    d.rectangle([4, 3, 11, 3], fill=GOLD, outline=GOLD_DARK)
    d.rectangle([5, 2, 10, 4], outline=GOLD_DARK)
    d.rectangle([7, 0, 8, 2], fill=WOOD_DARK)
    d.ellipse([9, 6, 14, 10], fill=GREEN, outline=GREEN_DARK)
    d.line([10, 9, 13, 7], fill=(160, 220, 120, 255))
    return img


def icon_banner() -> Image.Image:
    img, d = canvas()
    d.line([2, 1, 13, 1], fill=WOOD_DARK)
    d.line([2, 0, 2, 15], fill=WOOD)
    d.polygon([(4, 2), (12, 2), (12, 13), (8, 10), (4, 13)], fill=BLUE, outline=BLUE_DARK)
    d.polygon([(6, 4), (10, 4), (10, 7), (8, 9), (6, 7)], fill=PAPER)
    return img


def icon_borders() -> Image.Image:
    img, d = canvas()
    d.rectangle([2, 2, 13, 13], fill=(126, 224, 160, 60))
    for i in range(1, 15, 4):
        for box in ([i, 1, i + 2, 2], [i, 13, i + 2, 14], [1, i, 2, i + 2], [13, i, 14, i + 2]):
            d.rectangle(box, fill=(70, 170, 110, 255))
    for x, y in [(5, 5), (10, 8), (6, 10)]:
        d.point((x, y), fill=(255, 255, 255, 255))
        for dx, dy in [(-1, 0), (1, 0), (0, -1), (0, 1)]:
            d.point((x + dx, y + dy), fill=(126, 224, 160, 255))
    return img


def icon_magnifier() -> Image.Image:
    img, d = canvas()
    d.ellipse([2, 2, 10, 10], fill=(190, 222, 250, 200), outline=GOLD_DARK)
    d.arc([3, 3, 9, 9], 200, 260, fill=(255, 255, 255, 255))
    d.line([9, 9, 13, 13], fill=WOOD_DARK, width=3)
    return img


def icon_scroll(sealed: bool) -> Image.Image:
    img, d = canvas()
    if not sealed:
        d.rectangle([2, 6, 13, 10], fill=(200, 192, 170, 255), outline=GREY_DARK)
        d.ellipse([11, 5, 14, 11], fill=(180, 172, 150, 255), outline=GREY_DARK)
        return img
    d.rectangle([3, 2, 12, 13], fill=PAPER, outline=WOOD_DARK)
    d.line([2, 2, 13, 2], fill=WOOD)
    d.line([2, 13, 13, 13], fill=WOOD)
    for y in (5, 7, 9):
        d.line([5, y, 10, y], fill=SLOT_SHADOW)
    d.ellipse([8, 9, 13, 14], fill=RED, outline=RED_DARK)
    d.point((10, 11), fill=(255, 140, 120, 255))
    return img


def icon_ledger() -> Image.Image:
    img, d = canvas()
    d.rectangle([2, 1, 13, 14], fill=(120, 70, 40, 255), outline=WOOD_DARK)
    d.line([3, 1, 3, 14], fill=(90, 50, 28, 255))
    d.rectangle([5, 4, 11, 9], fill=MAP_PAPER, outline=GOLD_DARK)
    d.rectangle([7, 5, 9, 7], fill=BLUE)
    d.line([10, 0, 10, 4], fill=BLUE)
    d.line([11, 0, 11, 3], fill=BLUE_DARK)
    return img


def icon_door() -> Image.Image:
    img, d = canvas()
    d.rectangle([2, 1, 10, 14], fill=(60, 44, 30, 255), outline=WOOD_DARK)
    d.polygon([(3, 2), (8, 3), (8, 15), (3, 14)], fill=WOOD_LIGHT, outline=WOOD_DARK)
    d.point((7, 9), fill=GOLD)
    d.line([10, 8, 14, 8], fill=GREEN, width=2)
    d.polygon([(12, 5), (15, 8), (12, 11)], fill=GREEN)
    return img


def icon_book() -> Image.Image:
    img, d = canvas()
    d.polygon([(1, 3), (7, 4), (7, 14), (1, 13)], fill=PAPER, outline=WOOD_DARK)
    d.polygon([(8, 4), (14, 3), (14, 13), (8, 14)], fill=PAPER, outline=WOOD_DARK)
    for y in (6, 8, 10):
        d.line([2, y, 6, y + 1], fill=SLOT_SHADOW)
    d.polygon([(9, 5), (13, 5), (13, 8), (11, 11), (9, 8)], fill=BLUE, outline=BLUE_DARK)
    return img


def icon_cross() -> Image.Image:
    img, d = canvas()
    d.line([3, 3, 12, 12], fill=RED_DARK, width=4)
    d.line([12, 3, 3, 12], fill=RED_DARK, width=4)
    d.line([3, 3, 12, 12], fill=(236, 96, 80, 255), width=2)
    d.line([12, 3, 3, 12], fill=(236, 96, 80, 255), width=2)
    return img


def icon_arrow(direction: str) -> Image.Image:
    img, d = canvas()
    d.rectangle([3, 6, 12, 9], fill=WOOD_LIGHT, outline=WOOD_DARK)
    d.polygon([(10, 2), (15, 7), (15, 8), (10, 13)], fill=GOLD, outline=GOLD_DARK)
    if direction == "back":
        d.line([3, 6, 3, 2], fill=WOOD_DARK, width=2)
    if direction in ("prev", "back"):
        img = img.transpose(Image.FLIP_LEFT_RIGHT)
    return img


def icon_card(world: str) -> Image.Image:
    img, d = canvas()
    top, body, speck = {"overworld": ((110, 170, 70, 255), (134, 96, 67, 255), (100, 150, 60, 255)),
                        "nether": ((150, 50, 50, 255), (110, 40, 40, 255), (240, 140, 40, 255)),
                        "end": ((230, 230, 170, 255), (210, 210, 150, 255), (150, 90, 170, 255))}[world]
    d.rectangle([1, 1, 14, 14], fill=body, outline=(40, 30, 20, 255))
    d.rectangle([2, 2, 13, 5], fill=top)
    for x, y in [(4, 9), (9, 7), (11, 11), (6, 12)]:
        d.point((x, y), fill=speck)
    d.rectangle([1, 1, 14, 14], outline=CLAIM_BLUE_DARK)
    return img


def icon_claim_here() -> Image.Image:
    """Claim the chunk you stand in: a shield with a green plus."""
    img, d = canvas()
    shield_shape(d, BLUE, BLUE_DARK, (190, 222, 250, 255))
    d.rectangle([9, 7, 15, 13], fill=GREEN_DARK)
    d.rectangle([11, 8, 13, 12], fill=GREEN)
    d.rectangle([10, 9, 14, 11], fill=GREEN)
    return img


def icon_claim_base() -> Image.Image:
    """Your detected base: a little map with green chunks and a shield."""
    img, d = canvas()
    d.rectangle([1, 2, 14, 13], fill=MAP_PAPER, outline=WOOD_DARK)
    for x, y in [(3, 4), (6, 4), (3, 7), (6, 7), (9, 7)]:
        d.rectangle([x, y, x + 2, y + 2], fill=(126, 224, 160, 255), outline=(40, 130, 80, 255))
    d.polygon([(9, 9), (14, 9), (14, 12), (11, 15), (9, 12)], fill=BLUE, outline=BLUE_DARK)
    return img


CLAIM_ICONS = {
    "claim_here": icon_claim_here, "claim_base": icon_claim_base,
    "claim_claimed": lambda: icon_shield("claimed"), "claim_ending": lambda: icon_shield("ending"),
    "claim_unclaimed": lambda: icon_shield("unclaimed"), "claim_unclaim": lambda: icon_shield("unclaim"),
    "claim_keep": lambda: icon_shield("keep"), "claim_price": icon_coins, "claim_chunks": icon_map,
    "claim_fight": lambda: icon_swords(True), "claim_peace": lambda: icon_swords(False), "claim_team": icon_banner,
    "claim_borders": icon_borders, "claim_request": icon_magnifier, "claim_offers": lambda: icon_scroll(True),
    "claim_offers_none": lambda: icon_scroll(False), "claim_list": icon_ledger, "claim_escape": icon_door,
    "claim_rules": icon_book, "claim_close": icon_cross, "claim_next": lambda: icon_arrow("next"),
    "claim_prev": lambda: icon_arrow("prev"),
    "claim_card_overworld": lambda: icon_card("overworld"), "claim_card_nether": lambda: icon_card("nether"),
    "claim_card_end": lambda: icon_card("end"),
}

# Map tiles: 18x18, shown 1.125x so neighbouring tiles touch. mask bits: 1 north, 2 east, 4 south, 8 west = the
# neighbour there belongs to the same owner, so no edge on that side: a claim of several chunks reads as one area
# with one outline. ClaimMenu picks claim_tile_<kind>_<mask>, and claim_you_<kind>_<mask> for the player's own cell.
TILE_KINDS = {"own": ((127, 182, 234), (52, 92, 140)), "other": ((229, 84, 75), (130, 34, 28)),
              "region": ((232, 195, 74), (150, 110, 20)), "suggest": ((126, 224, 160), (40, 130, 80))}
# A free chunk the player clicked once: "click again to claim" (gold, a plus in the middle).
PICK = ((255, 214, 90), (170, 120, 10))


def map_tile(kind: str, mask: int, you: bool = False) -> Image.Image:
    img, d = canvas(18)
    if kind == "free" and not you:  # see-through, a faint plus: clicking a free chunk claims it
        d.line([7, 9, 11, 9], fill=(90, 66, 40, 70))
        d.line([9, 7, 9, 11], fill=(90, 66, 40, 70))
    if kind == "pick":
        wash, edge = PICK
        d.rectangle([0, 0, 17, 17], fill=wash + (130,), outline=edge + (255,))
        d.rectangle([1, 1, 16, 16], outline=(255, 240, 180, 255))
        if not you:
            d.rectangle([8, 4, 9, 13], fill=(255, 255, 255, 255))
            d.rectangle([4, 8, 13, 9], fill=(255, 255, 255, 255))
    elif kind != "free":
        wash, edge = TILE_KINDS[kind]
        d.rectangle([0, 0, 17, 17], fill=wash + (105,))
        if kind == "other":  # diagonal hatching, so others' claims differ by more than colour
            for k in range(-18, 18, 4):
                d.line([k, 17, k + 17, 0], fill=edge + (95,))
        elif kind == "suggest":  # dashed diagonal: "this is your base, not claimed yet"
            for k in range(-18, 18, 6):
                d.line([k, 0, k + 17, 17], fill=edge + (80,))
        elif kind == "region":
            for x in range(2, 18, 5):
                for y in range(2, 18, 5):
                    d.point((x, y), fill=edge + (150,))
        else:
            for x in range(1, 18, 4):
                for y in range(1 + (x // 4) % 2 * 2, 18, 4):
                    d.point((x, y), fill=(255, 255, 255, 70))
        solid = edge + (235,)
        if not mask & 1:
            d.line([0, 0, 17, 0], fill=solid)
        if not mask & 2:
            d.line([17, 0, 17, 17], fill=solid)
        if not mask & 4:
            d.line([0, 17, 17, 17], fill=solid)
        if not mask & 8:
            d.line([0, 0, 0, 17], fill=solid)
    if you:  # "you are here": a blue square around the cell (the owner preferred it over a map pin)
        d.rectangle([0, 0, 17, 17], outline=CLAIM_BLUE)
        d.rectangle([1, 1, 16, 16], outline=CLAIM_BLUE_DARK)
    return img


def claim_tiles() -> dict[str, Image.Image]:
    out = {}
    for kind in TILE_KINDS:
        for mask in range(16):
            out[f"claim_tile_{kind}_{mask}"] = map_tile(kind, mask)
            out[f"claim_you_{kind}_{mask}"] = map_tile(kind, mask, you=True)
    out["claim_you_free"] = map_tile("free", 0, you=True)
    out["claim_tile_free"] = map_tile("free", 0)
    out["claim_tile_pick"] = map_tile("pick", 0)
    out["claim_you_pick"] = map_tile("pick", 0, you=True)
    return out


# ---- JSON ----------------------------------------------------------------------------------------------------------

BACKGROUNDS = [("quests", ""), ("tier", ""), ("detail", ""), ("profile", ""), ("collections", ""), ("periodic", "")]
ICONS = {"quest_claim": claim_icon, "quest_daily": sun_icon, "quest_weekly": calendar_icon}
# Our sound events (UiSound.packEvent) layered from vanilla sound files the client already has.
SOUNDS = {
    "survival.ui.click": [("random/click", 0.5, 1.3)],
    "survival.ui.page": [("item/book/page1", 0.9, 1.0), ("item/book/page2", 0.9, 1.05)],
    "survival.ui.deny": [("note/bass", 0.7, 0.6)],
    "survival.ui.deliver": [("random/pop", 0.8, 0.9), ("random/orb", 0.4, 0.8)],
    "survival.quest.progress": [("note/chime", 0.45, 1.6)],
    "survival.quest.complete": [("ui/toast/challenge_complete", 0.6, 1.0)],
    "survival.quest.claim": [("random/levelup", 0.7, 1.1), ("random/orb", 0.6, 1.2)],
    "survival.tier.unlock": [("block/beacon/activate", 0.8, 1.2), ("note/bell", 0.6, 1.0)],
}


def main() -> None:
    providers = []
    for n, (kind, char) in enumerate(BACKGROUNDS):
        save(background(kind, 1000 + n), f"font/menu_{kind}.png")
        providers.append({"type": "bitmap", "file": f"dbsdw:font/menu_{kind}.png", "ascent": 13, "height": 222, "chars": [char]})
    save(claims_background(2000), "font/menu_claims.png")
    providers.append({"type": "bitmap", "file": "dbsdw:font/menu_claims.png", "ascent": 13, "height": 222, "chars": ["\ue207"]})
    save(claims_list_background(2001), "font/menu_claims_list.png")
    providers.append({"type": "bitmap", "file": "dbsdw:font/menu_claims_list.png", "ascent": 13, "height": 222, "chars": ["\ue208"]})
    save(bar_piece(True), "font/bar_full.png")
    save(bar_piece(False), "font/bar_empty.png")
    providers.append({"type": "bitmap", "file": "dbsdw:font/bar_full.png", "ascent": 7, "height": 7, "chars": [""]})
    providers.append({"type": "bitmap", "file": "dbsdw:font/bar_empty.png", "ascent": 7, "height": 7, "chars": [""]})
    save(plaque(), "font/plaque.png")
    providers.append({"type": "bitmap", "file": "dbsdw:font/plaque.png", "ascent": 31, "height": 32, "chars": [chr(0xE205)]})
    save(fill_piece(), "font/plaque_fill.png")
    providers.append({"type": "bitmap", "file": "dbsdw:font/plaque_fill.png", "ascent": 31, "height": 32, "chars": [chr(0xE212)]})
    for n, (char, rows) in enumerate(DIGITS.items()):
        name = "percent" if char == "%" else char
        save(digit(rows), f"font/plaque_{name}.png")
        providers.append({"type": "bitmap", "file": f"dbsdw:font/plaque_{name}.png", "ascent": 31, "height": 32,
                          "chars": [chr(0xE220 + n)]})
    providers.append({"type": "space", "advances": {chr(0xF800): -8, chr(0xF801): -169, **shifts()}})
    save(goal_row(), "font/goal_row.png")
    save(goal_fill(), "font/goal_fill.png")
    for r in range(1, 5):
        top = 17 + 18 * r
        providers.append({"type": "bitmap", "file": "dbsdw:font/goal_row.png", "ascent": 13 - top, "height": 18,
                          "chars": [chr(0xE22F + r)]})
        providers.append({"type": "bitmap", "file": "dbsdw:font/goal_fill.png", "ascent": 13 - (top + 6), "height": 6,
                          "chars": [chr(0xE233 + r)]})
    write_json("font/survival.json", {"providers": providers})
    save(shop_background(2000), "font/menu_shop.png")
    write_json("../minecraft/font/default.json", {"providers": [
        {"type": "bitmap", "file": "dbsdw:font/menu_shop.png", "ascent": 13, "height": 222, "chars": ["\ue290"]},
        {"type": "space", "advances": {"\uf8e0": -8, "\uf8e1": -169}}]})

    icons = dict(ICONS)
    for level, (tier, colour) in enumerate(TIERS.items(), start=1):
        icons[f"tier_{tier}"] = lambda c=colour, lv=level: tier_badge(c, lv)
    for name, draw in icons.items():
        save(draw(), f"item/{name}.png")
        write_json(f"models/item/{name}.json", {"parent": "minecraft:item/generated", "textures": {"layer0": f"dbsdw:item/{name}"}})
        write_json(f"items/{name}.json", {"model": {"type": "minecraft:model", "model": f"dbsdw:item/{name}"}})
    icons.update(CLAIM_ICONS)
    for name, draw in CLAIM_ICONS.items():
        save(draw(), f"item/{name}.png")
        write_json(f"models/item/{name}.json", {"parent": "minecraft:item/generated", "textures": {"layer0": f"dbsdw:item/{name}"}})
        write_json(f"items/{name}.json", {"model": {"type": "minecraft:model", "model": f"dbsdw:item/{name}"}})
    # map tiles are 18 px: drawn 1.125x in menus so neighbouring slots touch. oversized_in_gui stops the client
    # from clipping them to the 16 px slot (without it the outer row and column of pixels are cut off).
    for name, tile in claim_tiles().items():
        save(tile, f"item/{name}.png")
        write_json(f"models/item/{name}.json", {"parent": "minecraft:item/generated", "textures": {"layer0": f"dbsdw:item/{name}"},
                                                "display": {"gui": {"rotation": [0, 0, 0], "translation": [0, 0, 0],
                                                                    "scale": [1.125, 1.125, 1.125]}}})
        write_json(f"items/{name}.json", {"model": {"type": "minecraft:model", "model": f"dbsdw:item/{name}"},
                                          "oversized_in_gui": True})

    write_json("sounds.json", {event: {"sounds": [{"name": f"minecraft:{f}", "volume": v, "pitch": p} for f, v, p in layers]}
                               for event, layers in SOUNDS.items()})
    write_json("pack.mcmeta", {"pack": {"description": "DBSDW Survival", "min_format": [97, 1], "max_format": [97, 1]}}, ROOT)
    pack_icon().save(ROOT / "pack.png", optimize=True)
    print(f"drew {len(BACKGROUNDS)} backgrounds, 2 bar pieces, {len(icons)} icons, {len(SOUNDS)} sounds into {ROOT}")


if __name__ == "__main__":
    main()
