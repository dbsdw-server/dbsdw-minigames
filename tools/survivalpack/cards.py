#!/usr/bin/env python3
"""Draw the picture cards of the DbsdwTips explanations into survivalpack/ (font dbsdw:guide).

Needs Pillow and the vanilla textures of the client jar (assets/minecraft/textures, extracted once):
    docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/src" -v "$HOME/.cache/mcassets:/mc:ro" -w /src dbsdw-pillow \
        python tools/survivalpack/cards.py /mc/assets/minecraft/textures

Each card is 176 x 72 in the survival look (parchment in an oak frame, leaf corners) with real item and block
sprites. A dialog shows text only, so a card is a font: cut into 8 strips of 9 px, one glyph per strip, written on
8 lines by the plugin (Cards.java). Card k uses U+E400 + 16 k ... + 7, top strip first. Same seed, same PNGs.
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
SKY_TOP = (126, 178, 232, 255)
SKY_LOW = (190, 222, 246, 255)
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


def tinted(name: str, colour) -> Image.Image:
    """A grey texture (leaves, grass) tinted like the game does."""
    img = sprite(name)
    px = img.load()
    for y in range(img.height):
        for x in range(img.width):
            r, g, b, a = px[x, y]
            px[x, y] = (r * colour[0] // 255, g * colour[1] // 255, b * colour[2] // 255, a)
    return img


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
    """A little survival landscape: sky, sun, hills of grass, oak trees, a house, a path."""
    scene = Image.new("RGBA", (W, H))
    d = ImageDraw.Draw(scene)
    for y in range(H):
        t = y / 40
        c = tuple(int(SKY_TOP[i] + (SKY_LOW[i] - SKY_TOP[i]) * min(1, t)) for i in range(3)) + (255,)
        d.line([0, y, W, y], fill=c)
    d.rectangle([140, 10, 151, 21], fill=(255, 236, 120, 255))
    d.rectangle([142, 12, 149, 19], fill=(255, 250, 190, 255))
    for cx, cy in ((26, 14), (34, 12), (96, 20), (104, 18), (112, 20)):
        d.rectangle([cx, cy, cx + 12, cy + 4], fill=(255, 255, 255, 230))
    grass_top = tinted("grass_block_top", (124, 189, 107))
    side = sprite("grass_block_side")
    overlay = tinted("grass_block_side_overlay", (124, 189, 107))
    dirt = sprite("dirt")
    heights = [54, 54, 52, 52, 50, 50, 52, 54, 54, 54, 52]
    for i, top in enumerate(heights):
        x = i * 16
        scene.alpha_composite(side, (x, top))
        scene.alpha_composite(overlay, (x, top))
        for y in range(top + 16, H, 16):
            scene.alpha_composite(dirt, (x, y))
        scene.alpha_composite(grass_top.crop((0, 0, 16, 2)), (x, top - 2))
    log = sprite("oak_log")
    leaves = tinted("oak_leaves", (89, 174, 48))
    for tx, base in ((8, 54), (150, 54)):
        for y in range(base - 16, base - 33, -16):
            scene.alpha_composite(log, (tx, y))
        for lx in (-16, 0, 16):
            scene.alpha_composite(leaves, (tx + lx, base - 48))
        scene.alpha_composite(leaves, (tx, base - 64))
    planks = sprite("oak_planks")
    for x in (64, 80, 96):
        for y in (34, 18):
            scene.alpha_composite(planks, (x, y))
    d.polygon([(58, 18), (88, 4), (118, 18)], fill=(120, 72, 44, 255))
    d.line([(58, 18), (88, 4), (118, 18)], fill=WOOD_DARK)
    door = sprite("oak_door_bottom")
    scene.alpha_composite(door, (80, 34))
    for wx in (67, 100):
        d.rectangle([wx, 24, wx + 7, 31], fill=(160, 200, 230, 255))
        d.rectangle([wx, 24, wx + 7, 31], outline=WOOD_DARK)
    card = Image.new("RGBA", (W, H))
    frame(card, scene)
    return card


def welcome_rules() -> Image.Image:
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    paste(card, sprite("writable_book", 3), 14, 12)
    rows = [("poppy", 0.0), ("diamond_pickaxe", 0.0), ("bricks", 0.0), ("paper", 0.0)]
    for i, (name, _) in enumerate(rows):
        y = 10 + i * 14
        check(d, 70, y + 5)
        try:
            icon = sprite(name)
        except FileNotFoundError:
            icon = sprite("paper")
        paste(card, icon, 82, y)
        d.rectangle([102, y + 6, 102 + 50 - i * 6, y + 8], fill=SLOT_SHADOW)
        d.rectangle([102, y + 6, 102 + 50 - i * 6, y + 7], fill=INK)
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
    for i, name in enumerate(("emerald", "gold_ingot", "bread", "diamond", "iron_ingot", "apple", "coal")):
        paste(card, sprite(name), 30 + i * 17, 32)
    for i in range(4):
        paste(card, sprite("gold_nugget"), 140 - i * 2, 40 - i * 3, shadow=i == 0)
    return card


def quests_book() -> Image.Image:
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    paste(card, sprite("writable_book", 3), 64, 6)
    icons = ("oak_sapling", "stone_pickaxe", "iron_pickaxe", "diamond_pickaxe", "netherite_pickaxe")
    for i, (colour, icon) in enumerate(zip(TIERS, icons)):
        x = 12 + i * 32
        y = 54 - i * 2 if i < 3 else 54 - (4 - i) * 2
        d.ellipse([x, y - 3, x + 21, y + 14], fill=colour, outline=WOOD_DARK)
        paste(card, sprite(icon), x + 3, y - 1, shadow=False)
    d.line([20, 40, 156, 40], fill=PARCHMENT_DARK)
    return card


def quests_daily() -> Image.Image:
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    paste(card, sprite("clock_08", 3), 10, 12)
    for i, (icon, frac) in enumerate((("wheat", 1.0), ("iron_pickaxe", 0.6), ("bow", 0.25))):
        y = 10 + i * 18
        slot(d, 66, y)
        paste(card, sprite(icon), 67, y + 1, shadow=False)
        bar(d, 88, y + 6, 70, frac, GREEN if frac >= 1 else GOLD)
        if frac >= 1:
            check(d, 150, y - 2)
    return card


def quests_claim() -> Image.Image:
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    paste(card, sprite("ender_pearl", 2), 14, 22)
    slot(d, 60, 14, 44)
    paste(card, sprite("emerald", 2), 66, 20)
    paste(card, sprite("gold_ingot"), 84, 38)
    paste(card, sprite("experience_bottle"), 70, 40)
    d.rectangle([118, 22, 160, 46], fill=GREEN, outline=(40, 70, 30, 255))
    d.rectangle([119, 23, 159, 24], fill=(180, 230, 150, 255))
    for k in range(3):
        check(d, 126 + k * 10, 32)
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
        x, y = 14 + col * 19, 12 + row * 22
        slot(d, x, y)
        icon = sprite(name)
        if i in hidden:
            card.alpha_composite(silhouette(icon, (120, 100, 70, 200)), (x + 1, y + 1))
            glyph(d, x + 6, y + 4, "?", INK, 2)
        else:
            card.alpha_composite(icon, (x + 1, y + 1))
    bar(d, 14, 58, 150, 11 / 16, GREEN)
    return card


def collections_levels() -> Image.Image:
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    labels = ("I", "II", "III", "IV", "V")
    for i, label in enumerate(labels):
        x = 14 + i * 22
        top = 50 - i * 8
        colour = TIERS[i]
        d.rectangle([x, top, x + 15, 62], fill=colour, outline=WOOD_DARK)
        d.line([x + 1, top + 1, x + 14, top + 1], fill=tuple(min(255, c + 50) for c in colour[:3]) + (255,))
        tx = x + 8 - (len(label) * 4 - 1) // 2
        for ch in label:
            tx = glyph(d, tx, top + 4, ch, INK)
    paste(card, sprite("nether_star", 2), 120, 8)
    paste(card, sprite("gold_ingot"), 128, 46)
    paste(card, sprite("gold_nugget"), 146, 50)
    paste(card, sprite("emerald"), 112, 50)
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
        assert img.size == (W, H), name
        img.save(out / f"{name}.png", optimize=True)
        first = BASE + 16 * k
        providers.append({"type": "bitmap", "file": f"dbsdw:font/guide/{name}.png", "ascent": 7, "height": STRIP,
                          "chars": [chr(first + row) for row in range(H // STRIP)]})
    font = ASSETS / "font" / "guide.json"
    font.parent.mkdir(parents=True, exist_ok=True)
    font.write_text(json.dumps({"providers": providers}, indent=2) + "\n", encoding="utf-8")
    print(f"drew {len(CARDS)} cards into {out}")


if __name__ == "__main__":
    main()
