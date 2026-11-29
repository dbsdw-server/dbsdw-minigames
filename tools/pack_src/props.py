"""Props of the bomb mode and the shop: the paint bomb, the two grenades, the defuse kit (3D box
models) and the sprite icons of the vest, the boots and the two cartridges.

Run: python3 tools/pack_src/props.py <resourcepack dir>
Same look as the gun: army gear in olive drab, khaki and gunmetal with soft cartoon outlines; the
paint stays bright. The 3D props sit on the bottom of their block (y = 0) so a planted bomb shown by
an item display lifted half a block stands on the ground.
"""

from __future__ import annotations

import sys
from pathlib import Path

from PIL import Image

from boxmodel import Box, build
from models import model_ref, part, rod, rounded, save_png, write_json
from palette import (GOLD, GREEN, GUNMETAL, GUNMETAL_DARK, KHAKI, KHAKI_DARK, MAGENTA, OLIVE, OLIVE_DARK,
                     OLIVE_LIGHT, ORANGE, OUTLINE, RED, SAND, STEEL, WHITE, YELLOW)
from pixel import Canvas, darken, dilate, ellipse, lighten, mask, polygon, rect, subtract

SCREEN = (0x3A, 0x12, 0x10)
DIGIT = (0xFF, 0x4A, 0x3A)


# ---------------------------------------------------------------- face details

def _strap(img: Image.Image, d: str) -> None:
    """Stencilled warning stripes along the bomb crate sides."""
    w, h = img.size
    if d in ("north", "south") and w > 12:
        for x in range(2, w - 2):
            for y in range(h - 5, h - 2):
                if ((x + y) // 3) % 2 == 0:
                    img.putpixel((x, y), YELLOW + (255,))


def _screen(img: Image.Image, d: str) -> None:
    """A red timer read-out with 88:88 on the top face of the timer box."""
    if d != "up":
        return
    w, h = img.size
    for x in range(2, w - 2):
        for y in range(2, h - 2):
            img.putpixel((x, y), SCREEN + (255,))
    # little seven-segment-ish digits: four columns of bars
    cols = [3 + i * max(2, (w - 6) // 4) for i in range(4)]
    for i, cx in enumerate(cols):
        for y in (3, h // 2, h - 4):
            for x in range(cx, min(cx + 2, w - 3)):
                if 0 <= y < h:
                    img.putpixel((x, y), DIGIT + (255,))
        if i == 1 and cx + 3 < w - 2:
            img.putpixel((cx + 3, h // 2 - 1), DIGIT + (255,))
            img.putpixel((cx + 3, h // 2 + 1), DIGIT + (255,))


def _keypad(img: Image.Image, d: str) -> None:
    """Rows of light keys on the front of the timer box."""
    if d != "south":
        return
    w, h = img.size
    for x in range(2, w - 2, 3):
        for y in range(2, h - 2, 3):
            img.putpixel((x, y), lighten(GUNMETAL, 0.5) + (255,))


def _label(colour):
    """A paint canister's label: a white band with a colour splash."""
    def draw(img: Image.Image, d: str) -> None:
        w, h = img.size
        if d in ("up", "down", "east", "west") and w > 6:
            across = w > h
            n = w if across else h
            for i in range(int(n * 0.3), int(n * 0.7)):
                for j in range(1, (h if across else w) - 1):
                    xy = (i, j) if across else (j, i)
                    img.putpixel(xy, SAND + (255,))
            mid = n // 2
            for i in range(mid - 1, mid + 2):
                for j in range(2, (h if across else w) - 2):
                    xy = (i, j) if across else (j, i)
                    img.putpixel(xy, colour + (255,))
    return draw


def _band(colour):
    def draw(img: Image.Image, d: str) -> None:
        w, h = img.size
        if d in ("north", "south", "east", "west"):
            for x in range(w):
                for y in range(int(h * 0.4), int(h * 0.62)):
                    img.putpixel((x, y), colour + (255,))
    return draw


def _grooves(img: Image.Image, d: str) -> None:
    """Grenade shell: dark vertical grooves and a light pip between them, like a fragmentation body."""
    if d in ("up", "down"):
        return
    w, h = img.size
    dark, light = darken(OLIVE, 0.35), lighten(OLIVE, 0.25)
    for x in range(1, w - 1):
        for y in range(h):
            if x % 4 == 0:
                img.putpixel((x, y), dark + (255,))
            elif x % 4 == 2 and y == h // 2:
                img.putpixel((x, y), light + (255,))


def _cross(img: Image.Image, d: str) -> None:
    """A white cross-and-wrench patch on the front and top of the defuse kit."""
    w, h = img.size
    if d not in ("south", "up") or w < 10:
        return
    cx, cy = w // 2, h // 2
    for i in range(-3, 4):
        for t in (-1, 0):
            img.putpixel((cx + i, cy + t), WHITE + (255,))
            img.putpixel((cx + t, cy + i), WHITE + (255,))


# ---------------------------------------------------------------- 3D props

def bomb_boxes() -> list[Box]:
    """The paint bomb: an olive crate strapped with khaki bands, two steel paint canisters with amber
    labels on top, a timer box with a keypad and a red read-out, a red light and two wires."""
    return [
        part((2, 0, 4), (14, 0.75, 12), GUNMETAL_DARK, gloss=False),
        part((2.5, 0.75, 4.5), (13.5, 4, 11.5), OLIVE, decorate=_strap),
        part((5, 0.5, 4.25), (6, 4.25, 11.75), KHAKI_DARK, gloss=False),
        part((10, 0.5, 4.25), (11, 4.25, 11.75), KHAKI_DARK, gloss=False),
        # paint canisters lying along z on the left of the top
        *rod("z", (4.0, 5.25), 1.25, 5, 11, STEEL, decorate=_label(YELLOW)),
        *rod("z", (6.75, 5.25), 1.25, 5, 11, STEEL, decorate=_label(YELLOW)),
        *rod("z", (4.0, 5.25), 0.5, 4.5, 5, GUNMETAL, gloss=False),
        *rod("z", (6.75, 5.25), 0.5, 4.5, 5, GUNMETAL, gloss=False),
        # timer box
        part((8.5, 4, 5.5), (13, 6.5, 10.5), GUNMETAL, decorate=_screen),
        part((8.75, 4.25, 10.5), (12.75, 6.25, 10.75), GUNMETAL_DARK, decorate=_keypad, gloss=False),
        # red light
        part((12, 6.5, 6), (12.75, 7.25, 6.75), RED, gloss=False),
        # wires from the canisters to the timer
        part((7.75, 4.25, 7.25), (8.5, 4.75, 7.75), RED, gloss=False, outline=None),
        part((7.75, 4.25, 9.0), (8.5, 4.75, 9.5), WHITE, gloss=False, outline=None),
    ]


def _sphere(cx: float, cz: float, cy: float, r: float, step: float, colour, band=None) -> list[Box]:
    """A ball from thin round slices with no outlines, so it reads smooth; slices whose centre lies in
    `band` (y_from, y_to, colour) take the band colour."""
    import math
    boxes = []
    y = cy - r + step / 2
    while y < cy + r:
        k = math.sqrt(max(r * r - (y + step / 2 - cy) ** 2 if y + step / 2 < cy else r * r - (y - step / 2 - cy) ** 2, 0))
        k = max(round(k * 4) / 4, 0.5)
        c = band[2] if band and band[0] <= y + step / 2 <= band[1] else colour
        boxes += rod("y", (cx, cz), k, y - step / 2, y + step / 2, c, gloss=False, outline=None)
        y += step
    return boxes


def _pull_ring(x0: float, y0: float, size: float, z: float) -> list[Box]:
    """A square-ish pull ring standing in the x-y plane (four thin steel bars)."""
    t = 0.35
    return [
        part((x0, y0, z - t / 2), (x0 + size, y0 + t, z + t / 2), STEEL, gloss=False, outline=None),
        part((x0, y0 + size - t, z - t / 2), (x0 + size, y0 + size, z + t / 2), STEEL, gloss=False, outline=None),
        part((x0, y0, z - t / 2), (x0 + t, y0 + size, z + t / 2), STEEL, gloss=False, outline=None),
        part((x0 + size - t, y0, z - t / 2), (x0 + size, y0 + size, z + t / 2), STEEL, gloss=False, outline=None),
    ]


SPOON = (0x7A, 0x7E, 0x62)


def paint_grenade_boxes() -> list[Box]:
    """Shaped like a US M67: a smooth olive steel ball with a paint-red marking band near the top, the
    fuze on top, the spoon (safety lever) running over the fuze and down the side, and the safety pin
    with its pull ring on the other side."""
    return [
        *_sphere(8, 8, 3.25, 3.25, 0.5, OLIVE, band=(5.0, 5.5, RED)),
        # fuze body and cap
        *rod("y", (8, 8), 1.0, 6.25, 7.5, GUNMETAL),
        *rod("y", (8, 8), 0.75, 7.5, 7.9, GUNMETAL_DARK, gloss=False),
        # spoon: over the fuze, then hugging the ball down past its middle
        part((7.5, 7.5, 7.4), (9.75, 7.9, 8.6), SPOON, gloss=False),
        part((9.5, 6.25, 7.4), (10.0, 7.9, 8.6), SPOON, gloss=False),
        part((10.0, 5.0, 7.4), (10.75, 6.5, 8.6), SPOON, gloss=False),
        part((10.75, 2.5, 7.4), (11.35, 5.25, 8.6), SPOON, gloss=False),
        # safety pin through the fuze and its pull ring hanging on the other side
        part((6.25, 6.75, 7.85), (8.0, 7.1, 8.15), STEEL, gloss=False, outline=None),
        *_pull_ring(4.25, 5.25, 2.0, 8.0),
    ]


def _stencil(img: Image.Image, d: str) -> None:
    """Two lines of white stencilled lettering on the sides of a smoke can."""
    if d in ("up", "down"):
        return
    w, h = img.size
    for row, y in enumerate((int(h * 0.42), int(h * 0.56))):
        for x in range(2, w - 2):
            if x % 5 != 4 and x < w - 2 - row * 3:
                img.putpixel((x, y), (0xE8, 0xE8, 0xDC, 255))


def _holes(img: Image.Image, d: str) -> None:
    """Four emission holes on the top of a smoke can."""
    if d != "up":
        return
    w, h = img.size
    for fx, fy in ((0.28, 0.28), (0.72, 0.28), (0.28, 0.72), (0.72, 0.72)):
        x, y = int(w * fx), int(h * fy)
        for dx in (0, 1):
            for dy in (0, 1):
                if 0 <= x + dx < w and 0 <= y + dy < h:
                    img.putpixel((x + dx, y + dy), GUNMETAL_DARK + (255,))


def smoke_grenade_boxes() -> list[Box]:
    """Shaped like a US M18 smoke grenade: a tall olive can with white stencilled lettering, the top
    painted the smoke colour (white) with four emission holes, the fuze, a long spoon down the side and
    the pull ring."""
    return [
        *rod("y", (8, 8), 2.25, 0, 7.0, OLIVE_DARK, decorate=_stencil),
        *rod("y", (8, 8), 2.25, 7.0, 7.75, WHITE, decorate=_holes, gloss=False),
        *rod("y", (8, 8), 0.9, 7.75, 8.75, GUNMETAL),
        part((7.5, 8.5, 7.4), (10.75, 8.9, 8.6), SPOON, gloss=False),
        part((10.25, 1.0, 7.4), (10.75, 8.9, 8.6), SPOON, gloss=False),
        part((6.0, 8.0, 7.85), (7.9, 8.35, 8.15), STEEL, gloss=False, outline=None),
        *_pull_ring(4.0, 6.5, 2.0, 8.0),
    ]


def defuse_kit_boxes() -> list[Box]:
    """An olive hard case with rounded corners, a dark lid seam, steel latches, a khaki label and a
    carrying handle; wire cutters and a screwdriver lie on the lid."""
    return [
        *rounded((2.5, 0, 4.5), (13.5, 4, 11.5), 1.0, OLIVE),
        *rounded((2.25, 2.75, 4.25), (13.75, 3.25, 11.75), 1.0, OLIVE_DARK, gloss=False),
        # latches and label on the front
        part((4.25, 1.75, 11.5), (5.5, 3.75, 11.9), STEEL, gloss=False),
        part((10.5, 1.75, 11.5), (11.75, 3.75, 11.9), STEEL, gloss=False),
        part((6.5, 0.75, 11.5), (9.5, 2.25, 11.7), SAND, gloss=False),
        # handle
        part((6.0, 4, 7.5), (6.75, 5.5, 8.5), GUNMETAL, gloss=False),
        part((9.25, 4, 7.5), (10.0, 5.5, 8.5), GUNMETAL, gloss=False),
        part((6.0, 5.5, 7.5), (10.0, 6.25, 8.5), GUNMETAL, gloss=False),
        # wire cutters at the back of the lid: two orange grips and steel jaws
        part((3.5, 4, 5.25), (7.25, 4.75, 5.75), ORANGE, gloss=False),
        part((3.5, 4, 6.25), (7.25, 4.75, 6.75), ORANGE, gloss=False),
        part((7.25, 4, 5.5), (9.5, 4.5, 6.5), STEEL, gloss=False),
        # screwdriver at the front of the lid
        part((10.25, 4, 9.25), (12.5, 4.75, 10.0), YELLOW, gloss=False),
        part((7.0, 4, 9.5), (10.25, 4.4, 9.75), STEEL, gloss=False, outline=None),
    ]


def display(gui_scale: float, hand_scale: float) -> dict:
    return {
        "gui": {"rotation": [30, 225, 0], "translation": [0, 3, 0], "scale": [gui_scale] * 3},
        "ground": {"rotation": [0, 0, 0], "translation": [0, 2, 0], "scale": [0.5, 0.5, 0.5]},
        "fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
        "head": {"rotation": [0, 0, 0], "translation": [0, 13, 0], "scale": [0.6, 0.6, 0.6]},
        "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 1], "scale": [hand_scale * 0.6] * 3},
        "thirdperson_lefthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 1], "scale": [hand_scale * 0.6] * 3},
        "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, 6, -2], "scale": [hand_scale] * 3},
        "firstperson_lefthand": {"rotation": [0, 225, 0], "translation": [0, 6, -2], "scale": [hand_scale] * 3},
    }


PROPS = {
    "bomb": (bomb_boxes, display(0.85, 0.6), 256),
    "paint_grenade": (paint_grenade_boxes, display(1.1, 0.9), 256),
    "smoke_grenade": (smoke_grenade_boxes, display(1.0, 0.9), 256),
    "defuse_kit": (defuse_kit_boxes, display(0.9, 0.6), 256),
}


# ---------------------------------------------------------------- sprites (32 x 32)

def vest() -> Canvas:
    """An olive paint vest with khaki pockets, shoulder straps and a sand name tape."""
    c = Canvas(32)
    body = polygon(mask((32, 32)), [(8, 5), (12, 5), (14, 9), (18, 9), (20, 5), (24, 5), (27, 10), (26, 28),
                                    (6, 28), (5, 10)])
    c.shaded(body, OLIVE, light=0.3, shade=0.3, outline=OUTLINE)
    c.fill(rect(mask((32, 32)), (15, 9, 16, 27)), OLIVE_DARK)
    for x0 in (8, 18):
        pocket = rect(mask((32, 32)), (x0, 18, x0 + 5, 24), radius=1)
        c.shaded(pocket, KHAKI, light=0.25, shade=0.25, outline=darken(KHAKI, 0.5))
    for x0 in (9, 21):
        c.fill(rect(mask((32, 32)), (x0, 6, x0 + 1, 16)), OLIVE_DARK)
    tape = rect(mask((32, 32)), (18, 12, 24, 14))
    c.shaded(tape, SAND, light=0.2, shade=0.2, outline=darken(SAND, 0.5))
    return c


def boots() -> Canvas:
    """A khaki army boot with an olive collar band, laces and white speed streaks."""
    c = Canvas(32)
    boot = polygon(mask((32, 32)), [(10, 5), (19, 5), (19, 18), (27, 21), (28, 26), (8, 26), (9, 16)])
    c.shaded(boot, KHAKI_DARK, light=0.25, shade=0.3, outline=OUTLINE)
    sole = rect(mask((32, 32)), (8, 25, 28, 28), radius=1)
    c.shaded(sole, (0x3A, 0x30, 0x24), light=0.15, shade=0.2, outline=OUTLINE)
    c.fill(rect(mask((32, 32)), (10, 9, 18, 11)), OLIVE_DARK)
    for y in (13, 16):
        c.fill(rect(mask((32, 32)), (12, y, 17, y)), SAND)
    for i, y in enumerate((8, 13, 18)):
        c.fill(rect(mask((32, 32)), (1 + i, y, 7, y + 1)), WHITE)
    return c


def cartridge(colour, icon: str) -> Canvas:
    """A paint cartridge: a steel tube with a coloured paint window and a power-up mark."""
    c = Canvas(32)
    tube = rect(mask((32, 32)), (10, 4, 22, 28), radius=3)
    c.shaded(tube, STEEL, light=0.35, shade=0.3, outline=OUTLINE)
    cap = rect(mask((32, 32)), (11, 2, 21, 6), radius=1)
    c.shaded(cap, GUNMETAL, light=0.3, shade=0.2, outline=OUTLINE)
    window = rect(mask((32, 32)), (12, 9, 20, 25), radius=2)
    c.shaded(window, colour, light=0.35, shade=0.3)
    mark = mask((32, 32))
    if icon == "bolt":
        polygon(mark, [(17, 11), (13, 18), (16, 18), (14, 23), (19, 16), (16, 16), (18, 11)])
    else:
        for cy in (12, 17, 22):
            ellipse(mark, (14.5, cy - 1.5, 17.5, cy + 1.5))
    c.shaded(subtract(mark, mask((32, 32))), WHITE, light=0.0, shade=0.15, outline=darken(colour, 0.5))
    return c


SPRITES = {
    "shop_vest": vest,
    "shop_boots": boots,
    "shop_rapid_cartridge": lambda: cartridge(ORANGE, "bolt"),
    "shop_triple_cartridge": lambda: cartridge(MAGENTA, "triple"),
}


# ---------------------------------------------------------------- bomb site decals (64 x 64, flat)

SITE_AMBER = (0xFF, 0xB5, 0x2E)
LETTERS = {
    "a": [".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"],
    "b": ["####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."],
}


def site_decal(letter: str | None) -> Canvas:
    """A bomb site painted on the floor: a rough amber paint ring with splatter, a dashed inner ring
    and the site letter (none for a single site). Transparent elsewhere."""
    import math
    import random
    size = 64
    c = Canvas(size)
    rng = random.Random(64 + (ord(letter) if letter else 0))
    cx = cy = (size - 1) / 2
    for y in range(size):
        for x in range(size):
            d = math.hypot(x - cx, y - cy)
            a = math.atan2(y - cy, x - cx)
            wobble = 0.8 * math.sin(a * 7 + 1.3) + 0.6 * math.sin(a * 13)
            if 26.5 + wobble <= d <= 30.5 + wobble * 0.5:
                c.px(x, y, SITE_AMBER, 235)
            elif 25.5 + wobble <= d < 26.5 + wobble:
                c.px(x, y, darken(SITE_AMBER, 0.35), 235)
            elif 20 <= d <= 21.5 and int((a + math.pi) / (2 * math.pi) * 24) % 2 == 0:
                c.px(x, y, darken(SITE_AMBER, 0.15), 200)
    for _ in range(18):
        a = rng.uniform(0, 2 * math.pi)
        r = rng.uniform(22.5, 31.5)
        x, y = cx + math.cos(a) * r, cy + math.sin(a) * r
        rad = rng.uniform(0.6, 1.6)
        c.fill(ellipse(mask((size, size)), (x - rad, y - rad, x + rad, y + rad)), SITE_AMBER, 235)
    if letter:
        art = LETTERS[letter]
        scale = 4
        x0, y0 = int(cx - 2.5 * scale) + 1, int(cy - 3.5 * scale) + 1
        m = mask((size, size))
        for j, row in enumerate(art):
            for i, ch in enumerate(row):
                if ch == "#":
                    rect(m, (x0 + i * scale, y0 + j * scale, x0 + i * scale + scale - 1, y0 + j * scale + scale - 1))
        c.fill(subtract(dilate(m, 1), m), darken(SITE_AMBER, 0.6), 235)
        c.fill(m, SITE_AMBER, 245)
    return c


def flat_model(texture: str) -> dict:
    """One square lying flat through the middle of the block (y = 8), seen from above and below, so an
    item display can scale it in x and z without moving it up or down."""
    face = {"uv": [0, 0, 16, 16], "texture": "#0"}
    return {"textures": {"0": texture, "particle": texture},
            "elements": [{"from": [0, 8, 0], "to": [16, 8, 16], "shade": False,
                          "faces": {"up": face, "down": face}}],
            "display": {"fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]}}}


SITES = {"bomb_site": None, "bomb_site_a": "a", "bomb_site_b": "b"}


def main(out: Path) -> None:
    assets = out / "assets" / "dbsdw"
    models, items, tex = assets / "models" / "item", assets / "items", assets / "textures" / "item"
    for name, (boxes, disp, size) in PROPS.items():
        model, texture = build(boxes(), f"dbsdw:item/{name}", size)
        model["display"] = disp
        model["gui_light"] = "side"
        write_json(models / f"{name}.json", model)
        save_png(tex / f"{name}.png", texture)
        write_json(items / f"{name}.json", {"model": model_ref(f"dbsdw:item/{name}", False)})
    for name, draw in SPRITES.items():
        draw().save(tex / f"{name}.png")
        write_json(models / f"{name}.json", {"parent": "minecraft:item/generated",
                                             "textures": {"layer0": f"dbsdw:item/{name}"}})
        write_json(items / f"{name}.json", {"model": model_ref(f"dbsdw:item/{name}", False)})
    for name, letter in SITES.items():
        site_decal(letter).save(tex / f"{name}.png")
        write_json(models / f"{name}.json", flat_model(f"dbsdw:item/{name}"))
        write_json(items / f"{name}.json", {"model": model_ref(f"dbsdw:item/{name}", False)})


if __name__ == "__main__":
    main(Path(sys.argv[1]))
