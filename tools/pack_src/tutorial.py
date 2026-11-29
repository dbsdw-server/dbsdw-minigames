"""Illustrations for the Verfbom (bomb mode) intro dialog and the /tutorial menu.

Run: python3 tools/pack_src/tutorial.py <resourcepack dir>

Each card is a 176 x 72 picture in the pack's army look (olive camo, khaki ground, warm outlines,
bright paint on top). A dialog shows text only, so a card is a font: it is cut into 8 strips of
9 pixels, one glyph per strip, and the plugin writes the 8 glyphs on 8 lines. Every line of a
dialog text is 9 pixels high, so the strips meet without a gap and the layout around the picture
is right (one big glyph would overlap the lines under it). Code points: card k uses
U+E300 + 16 k ... + 7, from the top strip down (PackAssets.java in the Paintball plugin agrees).
"""

from __future__ import annotations

import json
import math
import random
import sys
from pathlib import Path

from PIL import Image

from glyphs import TINY
from palette import (BLUE, BROWN, GOLD, GREEN, GUNMETAL, GUNMETAL_DARK, KHAKI, KHAKI_DARK, OLIVE, OLIVE_DARK,
                     OLIVE_LIGHT, OUTLINE, RED, SAND, STEEL, WHITE, YELLOW)
from pixel import Canvas, blob, darken, dilate, ellipse, erode, intersect, lighten, mask, polygon, rect, shift, subtract, union

W, H = 176, 72
S = (W, H)
STRIP = 9
GROUND = 56
AMBER = (0xFF, 0xB5, 0x2E)
SKIN = (0xE4, 0xBC, 0x8C)
BOT_GREY = (0xB4, 0xB8, 0xAE)

# Order = code point order: card k starts at U+E300 + 16 k.
CARDS = ("intro", "attack", "defend", "rounds", "shop", "bots")
BASE = 0xE300


def m() -> Image.Image:
    return mask(S)


# --------------------------------------------------------------- building blocks

def card_base(seed: int) -> tuple[Canvas, Image.Image]:
    """Olive camo sky, khaki ground with a darker horizon, rounded corners and an outline."""
    c = Canvas(W, H)
    panel = rect(m(), (0, 0, W - 1, H - 1), radius=5)
    c.fill(panel, OLIVE)
    rng = random.Random(seed)
    for i in range(18):
        colour = (OLIVE_DARK, BROWN, OLIVE_LIGHT)[i % 3]
        x, y = rng.uniform(0, W), rng.uniform(0, GROUND)
        b = intersect(blob(rng, W, x, y, rng.uniform(9, 16), bumps=5, wobble=0.6).crop((0, 0, W, H)), panel)
        c.fill(b, darken(colour, 0.12))
    ground = intersect(panel, rect(m(), (0, GROUND, W - 1, H - 1)))
    c.fill(ground, KHAKI)
    c.fill(intersect(panel, rect(m(), (0, GROUND, W - 1, GROUND))), KHAKI_DARK)
    c.fill(intersect(panel, rect(m(), (0, GROUND + 1, W - 1, GROUND + 1))), lighten(KHAKI, 0.25))
    # pebbles and tufts on the ground
    for _ in range(26):
        x, y = rng.randrange(4, W - 4), rng.randrange(GROUND + 3, H - 3)
        c.px(x, y, KHAKI_DARK if rng.random() < 0.7 else lighten(KHAKI, 0.3))
    return c, panel


def finish(c: Canvas, panel: Image.Image) -> Canvas:
    """Clips everything to the rounded panel and draws the frame last."""
    alpha = c.img.getchannel("A")
    c.img.putalpha(intersect(alpha, panel))
    c.fill(subtract(panel, erode(panel, 1)), OUTLINE)
    c.fill(subtract(erode(panel, 1), erode(panel, 2)), lighten(OLIVE, 0.18))
    return c


def tiny_text(c: Canvas, x: int, y: int, text: str, colour) -> int:
    """Writes capitals and digits in the shop's 5 px font; returns the x after the text."""
    for ch in text:
        if ch == " ":
            x += 3
            continue
        rows = TINY[ch].split("|")
        for dy, row in enumerate(rows):
            for dx, px in enumerate(row):
                if px == "X":
                    c.px(x + dx, y + dy, colour)
        x += len(rows[0]) + 1
    return x


def tiny_width(text: str) -> int:
    return sum(3 if ch == " " else len(TINY[ch].split("|")[0]) + 1 for ch in text) - 1


def splat(c: Canvas, seed: int, cx: float, cy: float, r: float, colour, alpha: int = 255) -> None:
    rng = random.Random(seed)
    b = blob(rng, W, cx, cy, r, bumps=6, wobble=0.55).crop((0, 0, W, H))
    for _ in range(6):
        a = rng.uniform(0, math.tau)
        d = r + rng.uniform(3, 9)
        rr = rng.uniform(1, 2.6)
        px, py = cx + d * math.cos(a), cy + d * math.sin(a)
        ellipse(b, (px - rr, py - rr, px + rr, py + rr))
    c.fill(b, colour, alpha)
    c.fill(subtract(b, shift(b, -1, -1)), darken(colour, 0.25), alpha)
    c.fill(subtract(b, shift(b, 1, 1)), lighten(colour, 0.3), alpha)


def figure(c: Canvas, x: int, feet: int, team, crouch: bool = False, facing: int = 1, bot: bool = False) -> None:
    """A blocky paintball player, 12 wide: helmet, goggles in the team colour, vest, arms, legs, boots.
    {@code x} is the left edge, {@code feet} the ground line; crouching takes 5 pixels off the legs."""
    legs = 4 if crouch else 9
    body_top = feet - legs - 9
    head_top = body_top - 8
    skin = BOT_GREY if bot else SKIN
    head = rect(m(), (x + 2, head_top, x + 9, head_top + 7))
    helmet = rect(m(), (x + 1, head_top - 1, x + 10, head_top + 2), radius=1)
    body = rect(m(), (x + 2, body_top, x + 9, body_top + 8))
    arm_l = rect(m(), (x, body_top + 1, x + 1, body_top + 7))
    arm_r = rect(m(), (x + 10, body_top + 1, x + 11, body_top + 7))
    leg_l = rect(m(), (x + 2, feet - legs, x + 4, feet - 1))
    leg_r = rect(m(), (x + 7, feet - legs, x + 9, feet - 1))
    if crouch:
        leg_l = rect(m(), (x + 1, feet - legs, x + 5, feet - 1))
        leg_r = rect(m(), (x + 6, feet - legs, x + 10, feet - 1))
    whole = union(head, helmet, body, arm_l, arm_r, leg_l, leg_r)
    c.outline(whole, OUTLINE)
    c.fill(head, skin)
    c.shaded(helmet, OLIVE_DARK if not bot else GUNMETAL, light=0.3, shade=0.2)
    # goggles: a band in the team colour with a white glint on the side the player faces
    band = rect(m(), (x + 2, head_top + 3, x + 9, head_top + 4))
    c.fill(band, team)
    c.px(x + (7 if facing > 0 else 3), head_top + 3, WHITE)
    c.px(x + (8 if facing > 0 else 4), head_top + 3, lighten(team, 0.6))
    c.px(x + 4, head_top + 6, darken(skin, 0.25)).px(x + 7, head_top + 6, darken(skin, 0.25))
    c.shaded(body, team, light=0.35, shade=0.3)
    c.fill(rect(m(), (x + 2, body_top + 6, x + 9, body_top + 6)), darken(OLIVE_DARK, 0.2))
    c.fill(arm_l, darken(team, 0.25)).fill(arm_r, darken(team, 0.25))
    c.px(x, body_top + 7, skin).px(x + 1, body_top + 7, skin).px(x + 10, body_top + 7, skin).px(x + 11, body_top + 7, skin)
    c.fill(union(leg_l, leg_r), OLIVE_DARK)
    c.fill(rect(m(), (x + 1, feet - 2, x + 10, feet - 1)) if crouch else
           union(rect(m(), (x + 2, feet - 2, x + 4, feet - 1)), rect(m(), (x + 7, feet - 2, x + 9, feet - 1))), GUNMETAL_DARK)
    if bot:
        # an antenna with a blinking tip: bots read as bots at a glance
        c.fill(rect(m(), (x + 5, head_top - 5, x + 5, head_top - 2)), OUTLINE)
        c.px(x + 5, head_top - 6, AMBER).px(x + 4, head_top - 6, OUTLINE).px(x + 6, head_top - 6, OUTLINE)
        c.px(x + 5, head_top - 7, OUTLINE)


def bomb(c: Canvas, x: int, y: int, planted: bool = False) -> None:
    """The paint bomb, 20 x 14: an olive canister with amber hazard bands, a handle and a small screen."""
    body = rect(m(), (x, y + 3, x + 19, y + 13), radius=3)
    handle = subtract(rect(m(), (x + 6, y, x + 13, y + 4), radius=2), rect(m(), (x + 8, y + 2, x + 11, y + 4)))
    whole = union(body, handle)
    c.outline(whole, OUTLINE)
    c.shaded(body, OLIVE, light=0.3, shade=0.35)
    c.fill(handle, GUNMETAL)
    for bx in (x + 2, x + 15):
        band = intersect(body, rect(m(), (bx, y + 3, bx + 2, y + 13)))
        c.fill(band, AMBER)
        for yy in range(y + 4, y + 13, 3):
            c.px(bx, yy, OUTLINE).px(bx + 1, yy + 1, OUTLINE)
    screen = rect(m(), (x + 6, y + 6, x + 13, y + 10))
    c.fill(screen, GUNMETAL_DARK)
    lit = RED if planted else (0x60, 0x20, 0x1C)
    for sx in (x + 7, x + 9, x + 11):
        c.px(sx, y + 8, lit)
    if planted:
        c.px(x + 12, y + 7, RED)
    # paint seeping from the seam: it's a paint bomb
    c.px(x + 4, y + 14, AMBER).px(x + 17, y + 14, AMBER)


def site(c: Canvas, cx: int, cy: int, rx: int = 26, ry: int = 6) -> None:
    """The bomb site painted on the ground, seen from the side: an amber ring with hazard dashes."""
    outer = ellipse(m(), (cx - rx, cy - ry, cx + rx, cy + ry))
    inner = ellipse(m(), (cx - rx + 4, cy - ry + 2, cx + rx - 4, cy + ry - 2))
    ring = subtract(outer, inner)
    c.fill(inner, darken(KHAKI, 0.12))
    c.fill(ring, AMBER)
    for xx in range(cx - rx, cx + rx, 4):
        for yy in range(cy - ry, cy + ry + 1):
            if ring.getpixel((xx, yy)) and (xx // 4) % 2 == 0:
                c.px(xx, yy, darken(AMBER, 0.35))


def bar(c: Canvas, x: int, y: int, w: int, frac: float, colour) -> None:
    """A progress bar like the action bar's: dark track, coloured fill, light top line."""
    track = rect(m(), (x, y, x + w - 1, y + 4), radius=1)
    c.outline(track, OUTLINE)
    c.fill(track, GUNMETAL_DARK)
    fill_w = max(1, round((w - 2) * frac))
    c.fill(rect(m(), (x + 1, y + 1, x + fill_w, y + 3)), colour)
    c.fill(rect(m(), (x + 1, y + 1, x + fill_w, y + 1)), lighten(colour, 0.45))


def keycap(c: Canvas, x: int, y: int, label: str) -> int:
    """A sand keyboard key with a tiny label; returns its width."""
    w = max(11, tiny_width(label) + 6)
    cap = rect(m(), (x, y, x + w - 1, y + 10), radius=2)
    c.outline(cap, OUTLINE)
    c.fill(cap, darken(SAND, 0.3))
    top = rect(m(), (x, y, x + w - 1, y + 8), radius=2)
    c.fill(top, SAND)
    c.fill(rect(m(), (x + 1, y, x + w - 2, y)), lighten(SAND, 0.5))
    tiny_text(c, x + (w - tiny_width(label)) // 2, y + 2, label, OUTLINE)
    return w


def arrow(c: Canvas, x0: int, x1: int, y: int, colour, dashed: bool = True) -> None:
    """A horizontal arrow from x0 to x1 (pointing to x1)."""
    step = 1 if x1 > x0 else -1
    for xx in range(x0, x1 - 3 * step, step):
        if not dashed or ((xx - x0) // 3) % 2 == 0:
            c.px(xx, y, colour).px(xx, y + 1, colour)
    head = polygon(m(), [(x1, y + 0.5), (x1 - 4 * step, y - 3), (x1 - 4 * step, y + 4)])
    c.outline(head, OUTLINE)
    c.fill(head, colour)


def ball(c: Canvas, x: int, y: int, colour) -> None:
    c.fill(ellipse(m(), (x, y, x + 2, y + 2)), colour)
    c.px(x, y, lighten(colour, 0.6))


def coin(c: Canvas, x: int, y: int) -> None:
    disc = ellipse(m(), (x, y, x + 6, y + 6))
    c.outline(disc, OUTLINE)
    c.shaded(disc, AMBER, light=0.3, shade=0.3)
    c.px(x + 3, y + 2, darken(AMBER, 0.4)).px(x + 3, y + 3, darken(AMBER, 0.4)).px(x + 3, y + 4, darken(AMBER, 0.4))


def coin_pile(c: Canvas, x: int, feet: int) -> None:
    """Stacks of flat coins on the ground."""
    for sx, n in ((0, 5), (8, 7), (16, 4)):
        for i in range(n):
            yy = feet - 3 - 2 * i
            slab = rect(m(), (x + sx, yy, x + sx + 7, yy + 2), radius=1)
            c.outline(slab, OUTLINE)
            c.fill(slab, AMBER)
            c.fill(rect(m(), (x + sx + 1, yy, x + sx + 6, yy)), lighten(AMBER, 0.45))
            c.px(x + sx + 7, yy + 1, darken(AMBER, 0.35))


def sprite(c: Canvas, pack: Path, name: str, x: int, y: int, size: int = 16) -> None:
    """Pastes one of the pack's 32 x 32 item sprites, scaled down without smoothing."""
    img = Image.open(pack / "assets" / "dbsdw" / "textures" / "item" / f"{name}.png").convert("RGBA")
    img = img.resize((size, size), Image.NEAREST)
    c.img.alpha_composite(img, (x, y))


def trophy(c: Canvas, cx: int, top: int) -> None:
    cup = union(rect(m(), (cx - 7, top, cx + 7, top + 3)), polygon(m(), [(cx - 7, top + 3), (cx + 7, top + 3), (cx + 3, top + 11), (cx - 3, top + 11)]))
    handles = subtract(union(ellipse(m(), (cx - 11, top + 1, cx - 4, top + 8)), ellipse(m(), (cx + 4, top + 1, cx + 11, top + 8))),
                       union(ellipse(m(), (cx - 9, top + 3, cx - 6, top + 6)), ellipse(m(), (cx + 6, top + 3, cx + 9, top + 6))))
    stem = rect(m(), (cx - 1, top + 11, cx + 1, top + 14))
    foot = rect(m(), (cx - 6, top + 15, cx + 6, top + 18), radius=1)
    whole = union(cup, handles, stem, foot)
    c.outline(whole, OUTLINE)
    c.shaded(union(cup, handles, stem), GOLD, light=0.4, shade=0.3)
    c.shaded(foot, GUNMETAL, light=0.3, shade=0.3)
    c.px(cx - 4, top + 2, WHITE).px(cx - 3, top + 4, lighten(GOLD, 0.7))


def swap_icon(c: Canvas, cx: int, cy: int) -> None:
    """Two arrows over each other, the sign for the sides swapping."""
    arrow(c, cx - 7, cx + 7, cy - 3, WHITE, dashed=False)
    arrow(c, cx + 7, cx - 7, cy + 3, WHITE, dashed=False)


def plate(c: Canvas, box, colour=OUTLINE) -> None:
    p = rect(m(), box, radius=2)
    c.shaded(p, colour, light=0.12, shade=0.0)


# --------------------------------------------------------------- the cards

def card_intro(pack: Path) -> Canvas:
    """Red against blue, the paint bomb between them."""
    c, panel = card_base(11)
    splat(c, 3, 30, 30, 15, RED, 120)
    splat(c, 4, 146, 30, 15, BLUE, 120)
    figure(c, 22, GROUND + 2, RED, facing=1)
    figure(c, 142, GROUND + 2, BLUE, facing=-1)
    # paintballs flying both ways
    for x, y in ((44, 29), (54, 27), (64, 26)):
        ball(c, x, y, RED)
    for x, y in ((128, 31), (118, 29), (108, 28)):
        ball(c, x, y, BLUE)
    site(c, 88, GROUND + 6, rx=24, ry=5)
    bomb(c, 78, GROUND - 8, planted=True)
    # sparks around the bomb
    for x, y in ((74, 44), (102, 42), (88, 38), (70, 52), (106, 50)):
        c.px(x, y, YELLOW).px(x + 1, y, AMBER)
    return finish(c, panel)


def card_attack(pack: Path) -> Canvas:
    """Bring the bomb to the site and sneak (shift) on it to plant."""
    c, panel = card_base(12)
    site(c, 118, GROUND + 6)
    arrow(c, 10, 92, GROUND + 7, AMBER)
    figure(c, 104, GROUND + 3, RED, crouch=True, facing=1)
    bomb(c, 118, GROUND - 7)
    plate(c, (90, 12, 150, 30))
    bar(c, 96, 21, 49, 0.6, AMBER)
    tiny_text(c, 96, 15, "LEGGEN", AMBER)
    w = keycap(c, 10, 14, "SHIFT")
    tiny_text(c, 10 + w + 4, 17, "INGEDRUKT", SAND)
    return finish(c, panel)


def card_defend(pack: Path) -> Canvas:
    """Sneak next to the planted bomb to defuse it; the kit makes it quicker."""
    c, panel = card_base(13)
    site(c, 104, GROUND + 6)
    bomb(c, 100, GROUND - 7, planted=True)
    # the fuse timer over the bomb
    plate(c, (102, 33, 120, 41))
    tiny_text(c, 105, 35, "21", RED)
    figure(c, 80, GROUND + 3, BLUE, crouch=True, facing=1)
    # the defuse kit in hand: a green case with a white cross
    kit = rect(m(), (92, GROUND - 9, 99, GROUND - 4), radius=1)
    c.outline(kit, OUTLINE)
    c.shaded(kit, GREEN, light=0.3, shade=0.3)
    c.px(95, GROUND - 7, WHITE).px(96, GROUND - 7, WHITE).px(95, GROUND - 6, WHITE).px(96, GROUND - 6, WHITE)
    plate(c, (14, 12, 84, 30))
    tiny_text(c, 20, 15, "ONTMANTELEN", (0x9C, 0xC0, 0x5A))
    bar(c, 20, 21, 59, 0.75, (0x9C, 0xC0, 0x5A))
    w = keycap(c, 128, 14, "SHIFT")
    c.px(128 + w // 2, 27, SAND)
    return finish(c, panel)


def card_rounds(pack: Path) -> Canvas:
    """Rounds: the first half one team attacks, then the sides swap; the most rounds wins."""
    c, panel = card_base(14)
    plate(c, (8, 8, 167, 36), darken(OLIVE_DARK, 0.25))
    won = [RED, BLUE, RED, RED, BLUE, RED, None, None]
    for i in range(8):
        x = 12 + i * 17 + (22 if i >= 4 else 0)
        attackers = RED if i < 4 else BLUE
        pip = rect(m(), (x, 18, x + 12, 30), radius=2)
        c.outline(pip, OUTLINE)
        c.fill(pip, darken(attackers, 0.55))
        c.fill(subtract(pip, erode(pip, 1)), attackers)
        if won[i] is not None:
            dot = ellipse(m(), (x + 3, 21, x + 9, 27))
            c.fill(dot, won[i])
            c.px(x + 4, 22, lighten(won[i], 0.6))
        else:
            c.fill(rect(m(), (x + 5, 24, x + 7, 24)), lighten(attackers, 0.2))
    # who attacks, over each half
    tiny_text(c, 44 - tiny_width("AANVAL") // 2, 11, "AANVAL", RED)
    tiny_text(c, 133 - tiny_width("AANVAL") // 2, 11, "AANVAL", BLUE)
    swap_icon(c, 88, 24)
    trophy(c, 88, GROUND - 16)
    figure(c, 52, GROUND + 2, RED, facing=1)
    figure(c, 112, GROUND + 2, BLUE, facing=-1)
    return finish(c, panel)


def card_shop(pack: Path) -> Canvas:
    """In the buy phase: open the shop with F and spend the money from the last rounds."""
    c, panel = card_base(15)
    w = keycap(c, 10, 22, "F")
    arrow(c, 10 + w + 3, 38, 27, SAND, dashed=False)
    plate(c, (42, 10, 140, 48))
    for i, name in enumerate(("shop_vest", "shop_boots", "shop_rapid_cartridge", "shop_triple_cartridge")):
        x = 48 + i * 23
        slot = rect(m(), (x, 14, x + 17, 31))
        c.fill(slot, darken(OLIVE_DARK, 0.45))
        c.fill(rect(m(), (x + 1, 31, x + 17, 31)), lighten(OLIVE, 0.25))
        c.fill(rect(m(), (x + 17, 15, x + 17, 31)), lighten(OLIVE, 0.25))
        sprite(c, pack, name, x + 1, 15)
        tag = rect(m(), (x, 34, x + 17, 43), radius=2)
        c.shaded(tag, GUNMETAL_DARK, light=0.15, shade=0.0)
        price = ("6", "4", "8", "9")[i]
        tiny_text(c, x + 3, 36, price, (0x9C, 0xC0, 0x5A))
        coin(c, x + 8, 35)
    coin_pile(c, 146, GROUND + 4)
    return finish(c, panel)


def card_bots(pack: Path) -> Canvas:
    """The guided match: you and a bot teammate against two bots, a task bar shows what to do."""
    c, panel = card_base(16)
    plate(c, (40, 8, 136, 22), darken(OLIVE_DARK, 0.3))
    c.fill(rect(m(), (44, 12, 49, 17), radius=1), AMBER)
    tiny_text(c, 45, 12, "1", OUTLINE)
    tiny_text(c, 54, 12, "OPDRACHT", AMBER)
    arrow(c, 106, 128, 14, WHITE, dashed=False)
    bar(c, 44, 25, 88, 0.45, AMBER)
    figure(c, 26, GROUND + 2, RED, facing=1)
    figure(c, 44, GROUND + 2, RED, facing=1, bot=True)
    bomb(c, 58, GROUND - 7)
    figure(c, 122, GROUND + 2, BLUE, facing=-1, bot=True)
    figure(c, 140, GROUND + 2, BLUE, facing=-1, bot=True)
    for x, y in ((74, 38), (84, 37), (94, 37)):
        ball(c, x, y, RED)
    return finish(c, panel)


DRAW = {"intro": card_intro, "attack": card_attack, "defend": card_defend, "rounds": card_rounds,
        "shop": card_shop, "bots": card_bots}


def main(out: Path) -> None:
    base = out / "assets" / "dbsdw"
    providers = []
    for k, name in enumerate(CARDS):
        card = DRAW[name](out)
        assert card.size == S
        card.save(base / "textures" / "font" / "tutorial" / f"{name}.png")
        first = BASE + 16 * k
        providers.append({"type": "bitmap", "file": f"dbsdw:font/tutorial/{name}.png", "ascent": 7,
                          "height": STRIP, "chars": [chr(first + row) for row in range(H // STRIP)]})
    path = base / "font" / "tutorial.json"
    path.write_text(json.dumps({"providers": providers}, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
