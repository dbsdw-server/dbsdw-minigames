"""Render what a player sees at a world position, to check a spot from an in-game screenshot.

    ~/.cache/dbsdw-maps-venv/bin/python tools/maps/shot.py <map> <out dir> name=x,y,z,yaw,pitch [...]

x, y, z: the world coordinates from the screenshot (feet; the eye is 1.6 higher).
yaw/pitch: Minecraft degrees (yaw 0 = south/+z, 90 = west/-x, 180 = north, -90 = east; pitch 90 = down).
Each view is rendered at 4 yaws when yaw is '*', so you can find the screenshot's direction.
"""
import importlib
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import eye  # noqa: E402


def main():
    m = importlib.import_module(sys.argv[1])
    out = sys.argv[2]
    os.makedirs(out, exist_ok=True)
    m.build()
    scene = eye.Scene(m.CANVAS, sky=getattr(m, "SKY", True))
    ox, oy, oz = m.ORIGIN
    for arg in sys.argv[3:]:
        name, spec = arg.split("=")
        x, y, z, yaw, pitch = spec.split(",")
        ex, ey, ez = float(x) - ox + 0.5, float(y) - oy + 1.6, float(z) - oz + 0.5
        yaws = [0, 90, 180, 270] if yaw == "*" else [float(yaw)]
        for a in yaws:
            p = math.radians(float(pitch))
            r = math.radians(a)
            dx, dy, dz = -math.sin(r) * math.cos(p), -math.sin(p), math.cos(r) * math.cos(p)
            path = os.path.join(out, f"{name}_{int(a)}.png" if yaw == "*" else f"{name}.png")
            scene.view(path, ex, ey, ez, ex + dx * 10, ey + dy * 10, ez + dz * 10)
            print(path)


if __name__ == "__main__":
    main()
