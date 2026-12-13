"""Tree gallery: every kind of trees.py at three sizes on a flat field, for looking at the shapes.

    python3 tools/maps/build.py treegallery --no-report        (iso.png)
    ~/.cache/dbsdw-maps-venv/bin/python tools/maps/eye.py treegallery out/treegallery
"""
from mcbuild import Canvas
import trees

WORLD = "world"
ORIGIN = (0, -63, 0)
KINDS = list(trees.KINDS)
CANVAS = Canvas(len(KINDS) * 14 + 6, 40, 58)
SPAWNS, FLAGS, YAW = {}, {}, {}
VIEWS = {"row1": (30, 11, 57, 30, 9, 20), "row2": (85, 11, 57, 85, 9, 20), "row3": (140, 11, 57, 140, 9, 20)}


def build():
    c = CANVAS
    c.b.clear()
    for x in range(c.sx):
        for z in range(c.sz):
            for y in range(4):
                c.set(x, y, z, "dirt")
            c.set(x, 4, z, "grass_block")
    for i, k in enumerate(KINDS):
        for j, size in enumerate((0.8, 1.0, 1.25)):
            trees.plant(c, k, 7 + i * 14, 10 + j * 18, size=size, seed=11 + j * 7)
