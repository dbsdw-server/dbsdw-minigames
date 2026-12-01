#!/usr/bin/env python3
"""Draw the DBSDW survival pack (textures + the JSON that uses them) into survivalpack/.

Needs Pillow. The host has no pip, so run it in the local docker image (see memory / README):
    docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/src" -w /src dbsdw-pillow python tools/survivalpack/draw.py

Everything is drawn from code with a fixed random seed, so the PNGs only change when this script does.
Then build the zip with: python3 tools/build_pack.py --src survivalpack --name dbsdw-survival-pack.zip

Look: warm parchment inside an oak frame, leaf corners, recessed slots; survival, not army.
Glyphs (font dbsdw:survival), kept in step with SurvivalUi:
  \\ue200-\\ue204 menu backgrounds (quests, quest tier, quest detail, profile, collections), 176x222,
  \\ue210 / \\ue211 progress bar piece full / empty (white, tinted by the text colour),
  \\uf800 = -8 px, \\uf801 = -169 px (move to the menu's left edge and back).
"""

from __future__ import annotations

import json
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
    elif kind == "detail":  # scroll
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
            slot(d, 7 + col * 18, 17 + row * 18)
    # divider: a vine between the menu and the inventory, after the client's "Inventory" label at (8, 128)
    for x in range(158, 166):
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


# ---- the info line on a menu -------------------------------------------------------------------------------------
# A small pixel font (font dbsdw:menu_line) whose glyphs sit in the band between the menu and the player inventory,
# right of the client's "Inventory" label: top at menu y 129 (ascent 13 - 129 = -116). Upper case only.
# draw.py also writes PixelFont.java (each character's advance) so the code can move the pen back after the line.
LINE_ASCENT = -116
PIXEL_FONT = {
    "A": ["010", "101", "111", "101", "101"], "B": ["110", "101", "110", "101", "110"], "C": ["011", "100", "100", "100", "011"],
    "D": ["110", "101", "101", "101", "110"], "E": ["111", "100", "110", "100", "111"], "F": ["111", "100", "110", "100", "100"],
    "G": ["011", "100", "101", "101", "011"], "H": ["101", "101", "111", "101", "101"], "I": ["111", "010", "010", "010", "111"],
    "J": ["001", "001", "001", "101", "010"], "K": ["101", "101", "110", "101", "101"], "L": ["100", "100", "100", "100", "111"],
    "M": ["10001", "11011", "10101", "10001", "10001"], "N": ["1001", "1101", "1011", "1001", "1001"],
    "O": ["010", "101", "101", "101", "010"], "P": ["110", "101", "110", "100", "100"], "Q": ["010", "101", "101", "110", "011"],
    "R": ["110", "101", "110", "101", "101"], "S": ["011", "100", "010", "001", "110"], "T": ["111", "010", "010", "010", "010"],
    "U": ["101", "101", "101", "101", "111"], "V": ["101", "101", "101", "101", "010"],
    "W": ["10001", "10001", "10101", "11011", "10001"], "X": ["101", "101", "010", "101", "101"],
    "Y": ["101", "101", "010", "010", "010"], "Z": ["111", "001", "010", "100", "111"],
    **DIGITS,
    "/": ["001", "001", "010", "100", "100"], ":": ["0", "1", "0", "1", "0"], ".": ["0", "0", "0", "0", "1"],
    ",": ["0", "0", "0", "1", "1"], "-": ["000", "000", "111", "000", "000"], "+": ["000", "010", "111", "010", "000"],
    "(": ["01", "10", "10", "10", "01"], ")": ["10", "01", "01", "01", "10"], "!": ["1", "1", "1", "0", "1"],
    "?": ["111", "001", "010", "000", "010"], "'": ["1", "1", "0", "0", "0"], "\u00b7": ["0", "0", "1", "0", "0"],
    "\u00d7": ["000", "101", "010", "101", "000"],
}
SPACE_ADVANCE = 3


def pixel_sheet() -> tuple[Image.Image, list[str]]:
    """All pixel-font glyphs in a sheet of 16 x n cells of 5 x 5 px; returns the sheet and the provider's chars rows."""
    chars = list(PIXEL_FONT)
    rows = [chars[i:i + 16] for i in range(0, len(chars), 16)]
    img = Image.new("RGBA", (16 * 5, len(rows) * 5), (0, 0, 0, 0))
    for r, row in enumerate(rows):
        for c, ch in enumerate(row):
            for y, line in enumerate(PIXEL_FONT[ch]):
                for x, bit in enumerate(line):
                    if bit == "1":
                        img.putpixel((c * 5 + x, r * 5 + y), (255, 255, 255, 255))
    return img, ["".join(row).ljust(16, "\u0000") for row in rows]


def write_pixel_font_java() -> None:
    """The advance of every pixel-font character (glyph width + 1; space 3), for SurvivalUi's info line."""
    path = Path(__file__).resolve().parents[2] / "survivalcore/src/main/java/be/dbsdw/minigames/survivalcore/PixelFont.java"
    chars = "".join(PIXEL_FONT) + " "
    advances = ", ".join(str(len(PIXEL_FONT[c][0]) + 1) for c in PIXEL_FONT) + f", {SPACE_ADVANCE}"
    escaped = "".join(c if c.isascii() and c not in '"\\' else f"\\u{ord(c):04x}" for c in chars)
    path.write_text(f"""package be.dbsdw.minigames.survivalcore;

/** GENERATED by tools/survivalpack/draw.py: the pixel font of the menu info line (font dbsdw:menu_line). */
final class PixelFont {{
    static final String CHARS = "{escaped}";
    static final int[] ADVANCES = {{{advances}}};

    private PixelFont() {{}}
}}
""", encoding="utf-8")


# ---- JSON ----------------------------------------------------------------------------------------------------------

BACKGROUNDS = [("quests", ""), ("tier", ""), ("detail", ""), ("profile", ""), ("collections", "")]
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
    write_json("font/survival.json", {"providers": providers})
    sheet, rows = pixel_sheet()
    save(sheet, "font/pixel_font.png")
    write_json("font/menu_line.json", {"providers": [
        {"type": "bitmap", "file": "dbsdw:font/pixel_font.png", "ascent": LINE_ASCENT, "height": 5, "chars": rows},
        {"type": "space", "advances": {" ": SPACE_ADVANCE}}]})
    write_pixel_font_java()

    icons = dict(ICONS)
    for level, (tier, colour) in enumerate(TIERS.items(), start=1):
        icons[f"tier_{tier}"] = lambda c=colour, lv=level: tier_badge(c, lv)
    for name, draw in icons.items():
        save(draw(), f"item/{name}.png")
        write_json(f"models/item/{name}.json", {"parent": "minecraft:item/generated", "textures": {"layer0": f"dbsdw:item/{name}"}})
        write_json(f"items/{name}.json", {"model": {"type": "minecraft:model", "model": f"dbsdw:item/{name}"}})

    write_json("sounds.json", {event: {"sounds": [{"name": f"minecraft:{f}", "volume": v, "pitch": p} for f, v, p in layers]}
                               for event, layers in SOUNDS.items()})
    write_json("pack.mcmeta", {"pack": {"description": "DBSDW Survival", "min_format": [97, 1], "max_format": [97, 1]}}, ROOT)
    pack_icon().save(ROOT / "pack.png", optimize=True)
    print(f"drew {len(BACKGROUNDS)} backgrounds, 2 bar pieces, {len(icons)} icons, {len(SOUNDS)} sounds into {ROOT}")


if __name__ == "__main__":
    main()
