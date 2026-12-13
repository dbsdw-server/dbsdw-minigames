#!/usr/bin/env python3
"""Draw the picture cards of the DbsdwTips explanations into survivalpack/ (font dbsdw:guide).

Needs Pillow and the vanilla textures of the client jar (assets/minecraft/textures, extracted once):
    docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/src" -v "$HOME/.cache/mcassets:/mc:ro" -w /src dbsdw-pillow \
        python tools/survivalpack/cards.py /mc/assets/minecraft/textures

Each card is 176 x 72 in the survival look (parchment in an oak frame, leaf corners) with real item and block
sprites. A dialog shows text only, so a card is a font: cut into 8 strips of 9 px, one glyph per strip, written on
8 lines by the plugin (Cards.java). Card k uses U+E400 + 16 k ... + 7, top strip first. Same seed, same PNGs.

Card 0 (the logo) is drawn 4 times as sharp, 704 x 288. The game allows glyphs of at most 256 px, so every strip is 4
glyphs of 176 x 36 (shown 44 x 9): U+E500 + 4 row + column, with U+F810 (-1 px) between them to close the 1 px gap.
"""

from __future__ import annotations

import json
import random
import sys
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2] / "survivalpack"
ASSETS = ROOT / "assets" / "dbsdw"
W, H, STRIP = 176, 72, 9
BASE = 0xE400
SHARP_BASE = 0xE500
SHARP = 4  # scale and number of columns of the sharp card
BACK = 0xF810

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
GREEN = (143, 203, 107, 255)
GOLD = (232, 184, 74, 255)
TIERS = [(143, 203, 107, 255), (95, 179, 161, 255), (108, 155, 210, 255), (176, 124, 216, 255), (232, 184, 74, 255)]

# 3x5 pixel glyphs for the few letters the cards write.
GLYPHS = {
    "?": ["111", "001", "011", "000", "010"],
    "I": ["111", "010", "010", "010", "111"],
    "V": ["101", "101", "101", "101", "010"],
}

TEX: Path


def sprite(name: str, scale: int = 1) -> Image.Image:
    """A vanilla item or block texture (first 16x16 frame), scaled without smoothing."""
    for folder in ("item", "block"):
        path = TEX / folder / f"{name}.png"
        if path.exists():
            img = Image.open(path).convert("RGBA")
            img = img.crop((0, 0, img.width, img.width))
            return img.resize((img.width * scale, img.height * scale), Image.NEAREST) if scale != 1 else img
    raise FileNotFoundError(name)


def silhouette(img: Image.Image, colour) -> Image.Image:
    out = Image.new("RGBA", img.size)
    src, dst = img.load(), out.load()
    for y in range(img.height):
        for x in range(img.width):
            if src[x, y][3] > 40:
                dst[x, y] = colour
    return out


def paste(card: Image.Image, img: Image.Image, x: int, y: int, shadow: bool = True) -> None:
    if shadow:
        card.alpha_composite(silhouette(img, (90, 66, 40, 110)), (x + 1, y + 1))
    card.alpha_composite(img, (x, y))


def glyph(d: ImageDraw.ImageDraw, x: int, y: int, ch: str, colour, size: int = 1) -> int:
    for row, bits in enumerate(GLYPHS[ch]):
        for col, bit in enumerate(bits):
            if bit == "1":
                d.rectangle([x + col * size, y + row * size, x + col * size + size - 1, y + row * size + size - 1], fill=colour)
    return x + 4 * size


def slot(d: ImageDraw.ImageDraw, x: int, y: int, size: int = 18) -> None:
    d.rectangle([x, y, x + size - 1, y + size - 1], fill=SLOT)
    d.line([x, y, x + size - 1, y], fill=SLOT_SHADOW)
    d.line([x, y, x, y + size - 1], fill=SLOT_SHADOW)
    d.line([x + 1, y + size - 1, x + size - 1, y + size - 1], fill=SLOT_LIGHT)
    d.line([x + size - 1, y + 1, x + size - 1, y + size - 1], fill=SLOT_LIGHT)


def bar(d: ImageDraw.ImageDraw, x: int, y: int, w: int, fraction: float, colour) -> None:
    d.rectangle([x, y, x + w - 1, y + 5], fill=SLOT_SHADOW)
    d.rectangle([x + 1, y + 1, x + w - 2, y + 4], fill=PARCHMENT_DARK)
    fill = int((w - 2) * fraction)
    if fill > 0:
        d.rectangle([x + 1, y + 1, x + fill, y + 4], fill=colour)
        d.line([x + 1, y + 1, x + fill, y + 1], fill=tuple(min(255, c + 40) for c in colour[:3]) + (255,))


def check(d: ImageDraw.ImageDraw, x: int, y: int, colour=GREEN) -> None:
    """A 7x5 check mark with a dark outline."""
    pts = [(0, 2), (1, 3), (2, 4), (3, 3), (4, 2), (5, 1), (6, 0)]
    for px, py in pts:
        d.rectangle([x + px, y + py, x + px, y + py + 1], fill=(40, 70, 30, 255))
    for px, py in pts:
        d.point((x + px, y + py), fill=colour)


def frame(card: Image.Image, inside=None) -> ImageDraw.ImageDraw:
    """Parchment (or a picture) inside an oak frame with leaves in the corners; returns a drawer for the card."""
    d = ImageDraw.Draw(card)
    if inside is not None:
        card.alpha_composite(inside, (0, 0))
    else:
        d.rectangle([0, 0, W - 1, H - 1], fill=PARCHMENT)
        rng = random.Random(7)
        for _ in range(90):
            d.point((rng.randrange(4, W - 4), rng.randrange(4, H - 4)), fill=PARCHMENT_DARK)
    d.rectangle([0, 0, W - 1, H - 1], outline=WOOD_DARK)
    d.rectangle([1, 1, W - 2, H - 2], outline=WOOD)
    d.rectangle([2, 2, W - 3, H - 3], outline=WOOD_LIGHT)
    d.rectangle([3, 3, W - 4, H - 4], outline=WOOD_DARK)
    for cx, cy, sx, sy in ((0, 0, 1, 1), (W - 1, 0, -1, 1), (0, H - 1, 1, -1), (W - 1, H - 1, -1, -1)):
        for dx, dy, colour in ((1, 1, LEAF), (2, 1, LEAF_LIGHT), (1, 2, LEAF_LIGHT), (3, 1, LEAF), (1, 3, LEAF),
                               (2, 2, LEAF), (4, 2, LEAF_LIGHT), (2, 4, LEAF_LIGHT), (3, 3, LEAF_LIGHT), (5, 1, LEAF),
                               (1, 5, LEAF)):
            d.point((cx + sx * dx, cy + sy * dy), fill=colour)
    for x, y in ((0, 0), (W - 1, 0), (0, H - 1), (W - 1, H - 1)):
        d.point((x, y), fill=(0, 0, 0, 0))
    return d


# ---- the cards ------------------------------------------------------------------------------------------------------

def welcome_server() -> Image.Image:
    """The school's logo, horizontal: logo.png (4x, transparent), made from the parts of logo_dbsdw.svg on donboscosdw.be."""
    logo = Image.open(Path(__file__).with_name("logo.png")).convert("RGBA")
    card = Image.new("RGBA", (W, H))
    frame(card)
    card = card.resize((W * SHARP, H * SHARP), Image.NEAREST)
    card.alpha_composite(logo)
    return card


def welcome_rules() -> Image.Image:
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    paste(card, sprite("writable_book", 2), 14, 20)
    for i, icon in enumerate(("poppy", "diamond_pickaxe", "bricks", "paper")):
        x, y = 60 + (i % 2) * 54, 14 + (i // 2) * 28
        check(d, x, y + 6)
        paste(card, sprite(icon), x + 11, y)
        d.rectangle([x + 31, y + 5, x + 48, y + 6], fill=INK)
        d.rectangle([x + 31, y + 10, x + 42, y + 11], fill=SLOT_SHADOW)
    return card


def welcome_shop() -> Image.Image:
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    # an awning with red and white stripes over a counter
    for i, x in enumerate(range(18, 158, 10)):
        colour = (196, 58, 48, 255) if i % 2 == 0 else (240, 232, 214, 255)
        d.rectangle([x, 8, x + 9, 20], fill=colour)
        d.polygon([(x, 21), (x + 9, 21), (x + 4, 25)], fill=colour)
    d.line([18, 8, 157, 8], fill=WOOD_DARK)
    for x in (20, 154):
        d.rectangle([x, 21, x + 2, 52], fill=WOOD)
    planks = sprite("oak_planks")
    for x in range(18, 158, 16):
        card.alpha_composite(planks.crop((0, 0, min(16, 158 - x), 14)), (x, 50))
    d.line([18, 50, 157, 50], fill=WOOD_DARK)
    for i, name in enumerate(("emerald", "gold_ingot", "bread", "diamond", "iron_ingot", "apple")):
        paste(card, sprite(name), 30 + i * 20, 31)
    return card


def quests_book() -> Image.Image:
    """The book on top, the five ranks in a row under it."""
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    paste(card, sprite("writable_book", 2), 72, 6)
    d.rectangle([24, 53, 151, 54], fill=SLOT_SHADOW)
    icons = ("oak_sapling", "stone_pickaxe", "iron_pickaxe", "diamond_pickaxe", "netherite_pickaxe")
    for i, (colour, icon) in enumerate(zip(TIERS, icons)):
        x = 13 + i * 32
        d.ellipse([x, 43, x + 21, 64], fill=colour, outline=WOOD_DARK)
        paste(card, sprite(icon), x + 3, 46, shadow=False)
    return card


def quests_daily() -> Image.Image:
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    paste(card, sprite("clock_08", 3), 11, 12)
    for i, (icon, frac) in enumerate((("wheat", 1.0), ("iron_pickaxe", 0.6), ("bow", 0.25))):
        y = 7 + i * 20
        slot(d, 68, y)
        paste(card, sprite(icon), 69, y + 1, shadow=False)
        bar(d, 91, y + 6, 62, frac, GREEN if frac >= 1 else GOLD)
        if frac >= 1:
            check(d, 157, y + 6)
    return card


def quests_claim() -> Image.Image:
    """Hand in, track, claim: three slots with arrows between them and the progress under them."""
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    for i, (icon, frac) in enumerate((("wheat", 0.35), ("ender_pearl", 0.7), ("emerald", 1.0))):
        x = 14 + i * 54
        slot(d, x, 9, 40)
        paste(card, sprite(icon, 2), x + 4, 13)
        bar(d, x, 55, 40, frac, GREEN if frac >= 1 else GOLD)
        if i < 2:
            d.rectangle([x + 43, 28, x + 47, 30], fill=INK)
            d.polygon([(x + 47, 25), (x + 51, 29), (x + 47, 33)], fill=INK)
    return card


def collections_discover() -> Image.Image:
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    found = ("diamond", "apple", "oak_sapling", "feather", "bone", "emerald", "amethyst_shard", "string",
             "copper_ingot", "slime_ball", "honeycomb", "blaze_rod", "prismarine_shard", "ink_sac", "glow_berries",
             "rabbit_foot")
    hidden = {2, 6, 9, 13, 15}
    for i, name in enumerate(found):
        col, row = i % 8, i // 8
        x, y = 12 + col * 19, 10 + row * 22
        slot(d, x, y)
        icon = sprite(name)
        if i in hidden:
            glyph(d, x + 6, y + 4, "?", INK, 2)
        else:
            card.alpha_composite(icon, (x + 1, y + 1))
    bar(d, 12, 56, 151, 11 / 16, GREEN)
    return card


def collections_levels() -> Image.Image:
    """Five rising levels on the left, the rewards on the right."""
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    for i, label in enumerate(("I", "II", "III", "IV", "V")):
        x, top, colour = 12 + i * 20, 48 - i * 9, TIERS[i]
        d.rectangle([x, top, x + 15, 62], fill=colour, outline=WOOD_DARK)
        d.line([x + 1, top + 1, x + 14, top + 1], fill=tuple(min(255, c + 50) for c in colour[:3]) + (255,))
        tx = x + 8 - (len(label) * 4 - 1) // 2
        for ch in label:
            tx = glyph(d, tx, top + 5, ch, INK)
    paste(card, sprite("nether_star", 2), 124, 8)
    paste(card, sprite("emerald"), 121, 46)
    paste(card, sprite("gold_ingot"), 143, 46)
    return card


def tutorial_menu() -> Image.Image:
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    for i, icon in enumerate(("oak_sapling", "writable_book", "bundle")):
        x = 20 + i * 50
        slot(d, x, 14, 40)
        paste(card, sprite(icon, 2), x + 4, 18)
        d.rectangle([x + 6, 58, x + 33, 59], fill=TIERS[[0, 4, 2][i]])
    return card


CARDS = (welcome_server, welcome_rules, welcome_shop, quests_book, quests_daily, quests_claim,
         collections_discover, collections_levels, tutorial_menu)


def main() -> None:
    global TEX
    TEX = Path(sys.argv[1] if len(sys.argv) > 1 else "/mc/assets/minecraft/textures")
    out = ASSETS / "textures" / "font" / "guide"
    out.mkdir(parents=True, exist_ok=True)
    providers = []
    for k, draw in enumerate(CARDS):
        name = draw.__name__
        img = draw()
        img.save(out / f"{name}.png", optimize=True)
        if k == 0:
            assert img.size == (W * SHARP, H * SHARP), name
            providers.append({"type": "bitmap", "file": f"dbsdw:font/guide/{name}.png", "ascent": 7, "height": STRIP,
                              "chars": ["".join(chr(SHARP_BASE + SHARP * row + col) for col in range(SHARP))
                                        for row in range(H // STRIP)]})
            continue
        assert img.size == (W, H), name
        first = BASE + 16 * k
        providers.append({"type": "bitmap", "file": f"dbsdw:font/guide/{name}.png", "ascent": 7, "height": STRIP,
                          "chars": [chr(first + row) for row in range(H // STRIP)]})
    providers.append({"type": "space", "advances": {chr(BACK): -1}})
    font = ASSETS / "font" / "guide.json"
    font.parent.mkdir(parents=True, exist_ok=True)
    font.write_text(json.dumps({"providers": providers}, indent=2) + "\n", encoding="utf-8")
    print(f"drew {len(CARDS)} cards into {out}")


if __name__ == "__main__":
    main()
