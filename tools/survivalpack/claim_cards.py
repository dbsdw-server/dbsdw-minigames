#!/usr/bin/env python3
"""Draw the picture cards of the claim explanation (DbsdwClaims, ClaimCards.java) into survivalpack/ (font dbsdw:claims).

Needs Pillow and the vanilla textures of the client jar (assets/minecraft/textures, extracted once):
    docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/src" -v "$HOME/.cache/mcclient/assets:/mc:ro" -w /src dbsdw-pillow \
        python tools/survivalpack/claim_cards.py /mc/assets/minecraft/textures

Same look as the DbsdwTips cards (176 x 72, parchment in an oak frame, leaf corners, real item and block sprites). A
dialog shows text only, so a card is a font: cut into 8 strips of 9 px, one glyph per strip, written on 8 lines by the
plugin. Card k uses U+E600 + 16 k ... + 7, top strip first. Same input, same PNGs.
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
BASE = 0xE600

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
GREEN_DARK = (40, 70, 30, 255)
RED = (229, 84, 75, 255)
RED_DARK = (130, 34, 28, 255)
BLUE = (127, 182, 234, 255)
BLUE_DARK = (52, 92, 140, 255)
GOLD = (232, 184, 74, 255)
GOLD_DARK = (150, 110, 20, 255)
WHITE = (255, 255, 255, 255)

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


def slot(d: ImageDraw.ImageDraw, x: int, y: int, size: int = 18) -> None:
    d.rectangle([x, y, x + size - 1, y + size - 1], fill=SLOT)
    d.line([x, y, x + size - 1, y], fill=SLOT_SHADOW)
    d.line([x, y, x, y + size - 1], fill=SLOT_SHADOW)
    d.line([x + 1, y + size - 1, x + size - 1, y + size - 1], fill=SLOT_LIGHT)
    d.line([x + size - 1, y + 1, x + size - 1, y + size - 1], fill=SLOT_LIGHT)


def check(d: ImageDraw.ImageDraw, x: int, y: int, size: int = 1) -> None:
    """A check mark (7x5 at size 1) with a dark outline."""
    pts = [(0, 2), (1, 3), (2, 4), (3, 3), (4, 2), (5, 1), (6, 0)]
    for px, py in pts:
        d.rectangle([x + px * size - 1, y + py * size - 1, x + px * size + size, y + py * size + size], fill=GREEN_DARK)
    for px, py in pts:
        d.rectangle([x + px * size, y + py * size, x + px * size + size - 1, y + py * size + size - 1], fill=GREEN)


def cross(d: ImageDraw.ImageDraw, x: int, y: int, size: int) -> None:
    """A red cross over a square of {@code size}: "not allowed"."""
    d.line([x, y, x + size, y + size], fill=RED_DARK, width=5)
    d.line([x + size, y, x, y + size], fill=RED_DARK, width=5)
    d.line([x, y, x + size, y + size], fill=RED, width=3)
    d.line([x + size, y, x, y + size], fill=RED, width=3)


def arrow(d: ImageDraw.ImageDraw, x: int, y: int, length: int = 14, colour=INK) -> None:
    """A right-pointing arrow with its tip at (x + length, y)."""
    d.rectangle([x, y - 1, x + length - 5, y + 1], fill=colour)
    d.polygon([(x + length - 6, y - 4), (x + length, y), (x + length - 6, y + 4)], fill=colour)


def shield(d: ImageDraw.ImageDraw, x: int, y: int, scale: int = 2) -> None:
    """The claim shield of the menu icons (16x16 drawing) at {@code scale}."""
    def p(px, py):
        return x + px * scale, y + py * scale
    d.polygon([p(2, 1), p(13, 1), p(13, 8), p(8, 14), p(7, 14), p(2, 8)], fill=BLUE, outline=BLUE_DARK)
    d.rectangle([*p(5, 6), *p(10, 11)], fill=PARCHMENT)
    for bx in (5, 7, 9):
        d.rectangle([*p(bx, 4), *p(bx + 1, 5)], fill=PARCHMENT)
    d.rectangle([*p(7, 9), *p(8, 11)], fill=BLUE_DARK)


def pointer(d: ImageDraw.ImageDraw, x: int, y: int) -> None:
    """A white mouse pointer with a dark rim, tip at (x, y)."""
    pts = [(x, y), (x, y + 11), (x + 3, y + 8), (x + 5, y + 12), (x + 7, y + 11), (x + 5, y + 7), (x + 8, y + 7)]
    d.polygon(pts, fill=WHITE, outline=INK)


def dashed_box(d: ImageDraw.ImageDraw, box, colour, dash: int = 3) -> None:
    x0, y0, x1, y1 = box
    for x in range(x0, x1 + 1, dash * 2):
        d.line([x, y0, min(x + dash - 1, x1), y0], fill=colour)
        d.line([x, y1, min(x + dash - 1, x1), y1], fill=colour)
    for y in range(y0, y1 + 1, dash * 2):
        d.line([x0, y, x0, min(y + dash - 1, y1)], fill=colour)
        d.line([x1, y, x1, min(y + dash - 1, y1)], fill=colour)


def overlay(card: Image.Image, box, rgba) -> None:
    """A see-through colour over part of the card, blended (ImageDraw would replace the pixels)."""
    x0, y0, x1, y1 = box
    card.alpha_composite(Image.new("RGBA", (x1 - x0 + 1, y1 - y0 + 1), rgba), (x0, y0))


def frame(card: Image.Image) -> ImageDraw.ImageDraw:
    """Parchment inside an oak frame with leaves in the corners; returns a drawer for the card."""
    d = ImageDraw.Draw(card)
    d.rectangle([0, 0, W - 1, H - 1], fill=PARCHMENT)
    rng = random.Random(11)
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


def ground(card: Image.Image, x0: int, x1: int, y: int) -> None:
    """A row of grass blocks seen from the side, from x0 to x1, top at y (16 px high, cut at the frame)."""
    grass = sprite("grass_block_side")
    for x in range(x0, x1, 16):
        tile = grass.crop((0, 0, min(16, x1 - x), min(16, H - 4 - y)))
        card.alpha_composite(tile, (x, y))


# ---- the cards ------------------------------------------------------------------------------------------------------

def protect() -> Image.Image:
    """1. A claim: your base inside a blue chunk border, a shield; a raider's sword stays out."""
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    ground(card, 4, W - 4, 52)
    planks, log = sprite("oak_planks"), sprite("oak_log")
    for x in range(28, 92, 16):
        card.alpha_composite(planks, (x, 20))
    card.alpha_composite(log, (12, 20))
    card.alpha_composite(log, (12, 36))
    card.alpha_composite(log, (92, 20))
    card.alpha_composite(log, (92, 36))
    for i, name in enumerate(("barrel_side", "crafting_table_front", "furnace_front", "oak_planks")):
        card.alpha_composite(sprite(name), (28 + 16 * i, 36))
    for x in range(12, 108, 16):
        card.alpha_composite(planks.crop((0, 0, 16, 4)), (x, 16))
    overlay(card, (8, 7, 111, 51), BLUE[:3] + (60,))
    dashed_box(d, (8, 7, 111, 51), BLUE_DARK)
    shield(d, 118, 10, 2)
    sword = sprite("iron_sword", 2)
    paste(card, sword, 140, 28)
    cross(d, 142, 30, 28)
    return card


def howto() -> Image.Image:
    """2. How to claim: the /claim map, a free chunk clicked twice turns into your claim."""
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    tile = 13
    x0, y0 = 10, 12
    own = {(1, 1), (2, 1), (1, 2)}
    other = {(5, 0), (6, 0)}
    for col in range(7):
        for row in range(4):
            x, y = x0 + col * tile, y0 + row * tile
            d.rectangle([x, y, x + tile - 1, y + tile - 1], fill=(222, 207, 170, 255), outline=SLOT_SHADOW)
            if (col, row) in own:
                d.rectangle([x + 1, y + 1, x + tile - 2, y + tile - 2], fill=BLUE)
            elif (col, row) in other:
                d.rectangle([x + 1, y + 1, x + tile - 2, y + tile - 2], fill=(236, 150, 140, 255))
                for k in range(0, tile - 2, 3):
                    d.line([x + 1 + k, y + tile - 2, x + tile - 2, y + 1 + k], fill=RED)
    # the picked chunk: gold outline, a pointer on it and two click ripples
    px, py = x0 + 2 * tile, y0 + 2 * tile
    d.rectangle([px - 1, py - 1, px + tile, py + tile], outline=GOLD_DARK)
    d.rectangle([px, py, px + tile - 1, py + tile - 1], outline=GOLD)
    pointer(d, px + 6, py + 6)
    for r in (3, 6):
        d.arc([px + 6 - r, py + 6 - r, px + 6 + r, py + 6 + r], 200, 330, fill=WHITE)
    arrow(d, 106, 36, 16)
    # after: the same spot is yours
    d.rectangle([128, 20, 128 + 2 * tile, 20 + 2 * tile], fill=BLUE, outline=BLUE_DARK)
    shield(d, 128 + 3, 20 + 3, 1)
    check(d, 150, 50, 2)
    return card


def deal() -> Image.Image:
    """3. The deal: no raiding other bases, no first hits, no TNT or lava near others."""
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    items = ("iron_sword", "tnt_side", "lava_bucket", "flint_and_steel")
    for i, name in enumerate(items):
        x = 14 + i * 40
        slot(d, x, 16, 36)
        paste(card, sprite(name, 2), x + 2, 18)
        cross(d, x + 4, 20, 26)
    return card


def combat() -> Image.Image:
    """4. A fight: they hit, you hit back, and for 30 seconds your door is open for them."""
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    slot(d, 10, 16, 36)
    paste(card, sprite("diamond_sword", 2), 12, 18)
    arrow(d, 50, 34, 16)
    slot(d, 70, 16, 36)
    paste(card, sprite("iron_sword", 2).transpose(Image.FLIP_LEFT_RIGHT), 72, 18)
    arrow(d, 110, 34, 16)
    slot(d, 130, 16, 36)
    paste(card, sprite("oak_door", 2), 132, 18)
    d.rectangle([131, 17, 164, 50], outline=RED)
    paste(card, sprite("clock_00"), 148, 50)
    return card


def trap() -> Image.Image:
    """5. Nobody gets trapped: fresh walls can be broken, and /claim escape gets you out."""
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    ground(card, 4, W - 4, 56)
    cobble = sprite("cobblestone")
    for (cx, cy) in ((14, 8), (30, 8), (46, 8), (14, 24), (46, 24), (14, 40), (30, 40), (46, 40)):
        card.alpha_composite(cobble.crop((0, 0, 16, min(16, 56 - cy))), (cx, cy))
    pearl = sprite("ender_pearl")
    # the pearl's dotted way out, over the wall to the free grass
    pts = [(38 + t * 9, int(30 - 28 * (t / 10) * (1 - t / 10) * 4 / 1.0)) for t in range(11)]
    for (x, y) in pts[1:-1]:
        d.rectangle([x, y, x + 1, y + 1], fill=(110, 70, 160, 255))
    paste(card, pearl, 30, 26)
    paste(card, pearl, pts[-1][0] - 6, 38)
    check(d, pts[-1][0] - 4, 28, 2)
    paste(card, sprite("clock_00"), 64, 40)
    return card


def costs() -> Image.Image:
    """6. Costs: the first chunks are free, every next one costs more."""
    card = Image.new("RGBA", (W, H))
    d = frame(card)
    heights = [5, 5, 10, 16, 24, 34]
    for i, h in enumerate(heights):
        x = 14 + i * 26
        top = 60 - h
        colour = GREEN if i < 2 else GOLD
        dark = GREEN_DARK if i < 2 else GOLD_DARK
        d.rectangle([x, top, x + 17, 59], fill=colour, outline=dark)
        d.line([x + 1, top + 1, x + 16, top + 1], fill=tuple(min(255, c + 40) for c in colour[:3]) + (255,))
        if i < 2:
            check(d, x + 3, top - 12, 2)
        else:
            paste(card, sprite("gold_ingot"), x + 1, top - 18)
    return card


CARDS = (protect, howto, deal, combat, trap, costs)


def main() -> None:
    global TEX
    TEX = Path(sys.argv[1] if len(sys.argv) > 1 else "/mc/assets/minecraft/textures")
    out = ASSETS / "textures" / "font" / "claims"
    out.mkdir(parents=True, exist_ok=True)
    providers = []
    for k, draw in enumerate(CARDS):
        name = draw.__name__
        img = draw()
        assert img.size == (W, H), name
        img.save(out / f"{name}.png", optimize=True)
        first = BASE + 16 * k
        providers.append({"type": "bitmap", "file": f"dbsdw:font/claims/{name}.png", "ascent": 7, "height": STRIP,
                          "chars": [chr(first + row) for row in range(H // STRIP)]})
    font = ASSETS / "font" / "claims.json"
    font.parent.mkdir(parents=True, exist_ok=True)
    font.write_text(json.dumps({"providers": providers}, indent=2) + "\n", encoding="utf-8")
    print(f"drew {len(CARDS)} cards into {out}")


if __name__ == "__main__":
    main()
