"""Map pictures for the opening event's vote dialog: Maanwoud and Kristaldiep, side by side.

Run: python3 tools/pack_src/event_maps.py <resourcepack dir>

The pictures are cut from the map renders in docs/superpowers/notes/maps-previews. A dialog shows text only, so,
like the tutorial cards, each picture is a font cut into 8 strips that the plugin writes on 8 lines of 9 pixels.
The texture has 4 times the resolution of the glyph (36 texture pixels per 9-pixel strip), so the picture stays
sharp at higher GUI scales. Code points: picture k uses U+E400 + 16 k ... + 7, from the top strip down
(EventDialogs.java in the event plugin agrees).
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

from PIL import Image, ImageDraw

# Size on screen, in GUI pixels; the texture is SCALE times larger.
W, H = 108, 72
STRIP = 9
SCALE = 4
GAP = 8
BASE = 0xE400
OUTLINE = (0x2A, 0x24, 0x1C, 255)
FRAME = (0xE8, 0xD9, 0xA8, 255)

PREVIEWS = Path(__file__).resolve().parents[2] / "docs" / "superpowers" / "notes" / "maps-previews"
# name, render, the share of the render to keep around its centre (a little zoom on the map itself)
MAPS = (("maanwoud", "maanwoud_iso.png", 0.86), ("kristaldiep", "kristaldiep_cut_iso.png", 0.86))


def picture(render: Path, keep: float) -> Image.Image:
    src = Image.open(render).convert("RGB")
    tw, th = W * SCALE, H * SCALE
    # largest box of the target's shape inside the kept part of the render, centred
    kw, kh = src.width * keep, src.height * keep
    if kw / kh > tw / th:
        cw, ch = kh * tw / th, kh
    else:
        cw, ch = kw, kw * th / tw
    left, top = (src.width - cw) / 2, (src.height - ch) / 2
    img = src.crop((round(left), round(top), round(left + cw), round(top + ch))).resize((tw, th), Image.LANCZOS)
    img = img.convert("RGBA")
    # rounded corners and a two-tone frame, like the tutorial cards
    radius = 5 * SCALE
    alpha = Image.new("L", (tw, th), 0)
    ImageDraw.Draw(alpha).rounded_rectangle((0, 0, tw - 1, th - 1), radius=radius, fill=255)
    img.putalpha(alpha)
    draw = ImageDraw.Draw(img)
    draw.rounded_rectangle((0, 0, tw - 1, th - 1), radius=radius, outline=OUTLINE, width=SCALE)
    draw.rounded_rectangle((SCALE, SCALE, tw - 1 - SCALE, th - 1 - SCALE), radius=radius - SCALE, outline=FRAME,
                           width=SCALE)
    return img


def main(out: Path) -> None:
    base = out / "assets" / "dbsdw"
    folder = base / "textures" / "font" / "event"
    folder.mkdir(parents=True, exist_ok=True)
    providers = []
    for k, (name, render, keep) in enumerate(MAPS):
        img = picture(PREVIEWS / render, keep)
        img.save(folder / f"{name}.png", optimize=True)
        first = BASE + 16 * k
        providers.append({"type": "bitmap", "file": f"dbsdw:font/event/{name}.png", "ascent": 7,
                          "height": STRIP, "chars": [chr(first + row) for row in range(H // STRIP)]})
    # the gap between the two pictures on one line
    providers.append({"type": "space", "advances": {" ": GAP}})
    path = base / "font" / "event.json"
    path.write_text(json.dumps({"providers": providers}, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
