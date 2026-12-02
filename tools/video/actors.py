"""Players with the pack's gun, as oriented textured boxes for rt.ents.

A box row B: centre 0:3, world-to-local rows 3:12, half size 12:15, tint 15:18, emission 18, always-coloured flag 19.
Faces F[i, face] = u0 v0 u1 v1 atlas tinted, faces ordered +x -x +y -y +z -z. Player space: x left, y up, z forward.
"""
import json
import math
import os

import numpy as np
from PIL import Image

from rt import HERE, MC, lin, rgb

PACK = os.path.join(HERE, "..", "..", "resourcepack", "assets", "dbsdw")
RED, BLUE = rgb(0xFF3B30), rgb(0x2F7BFF)
TEAM = (RED, BLUE)
PX = 0.9375 / 16
SKINS = ["steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri"]


def _atlas():
    """256 x 256 layers: gun, the skins, leather armour, leather leggings."""
    layers = []

    def add(im):
        a = np.zeros((256, 256, 4), np.float32)
        im = np.asarray(im.convert("RGBA"), np.float32) / 255
        a[:im.shape[0], :im.shape[1]] = im
        a[..., :3] = lin(a[..., :3])
        layers.append(a)

    add(Image.open(os.path.join(PACK, "textures/item/gun.png")))
    for s in SKINS:
        add(Image.open(MC + f"entity/player/wide/{s}.png"))
    add(Image.open(MC + "entity/equipment/humanoid/leather.png"))
    add(Image.open(MC + "entity/equipment/humanoid_leggings/leather.png"))
    return np.stack(layers)


ATLAS = _atlas()
LEATHER, LEGGINGS = 1 + len(SKINS), 2 + len(SKINS)


def rx(a):
    c, s = math.cos(a), math.sin(a)
    return np.array([[1, 0, 0], [0, c, -s], [0, s, c]])


def ry(a):
    c, s = math.cos(a), math.sin(a)
    return np.array([[c, 0, s], [0, 1, 0], [-s, 0, c]])


def rz(a):
    c, s = math.cos(a), math.sin(a)
    return np.array([[c, -s, 0], [s, c, 0], [0, 0, 1]])


def uv(u, v, w, h, d, layer, tint=0, mirror=False):
    """Face rectangles of a skin box."""
    f = [(u + d + w, v + d, u + 2 * d + w, v + d + h), (u, v + d, u + d, v + d + h), (u + d, v, u + d + w, v + d),
         (u + d + w, v, u + d + 2 * w, v + d), (u + d, v + d, u + d + w, v + d + h), (u + 2 * d + w, v + d, u + 2 * d + 2 * w, v + d + h)]
    if mirror:
        f = [(c, b, a, e) for a, b, c, e in (f[1], f[0], f[2], f[3], f[4], f[5])]
    return np.array([(*q, layer, tint) for q in f], float)


def _gun():
    m = json.load(open(os.path.join(PACK, "models/item/gun.json")))
    parts = []
    for e in m["elements"]:
        a, b = np.array(e["from"], float), np.array(e["to"], float)
        c, half, R = (a + b) / 2, np.maximum((b - a) / 2, .01), np.eye(3)
        if "rotation" in e:
            q = e["rotation"]
            R = {"x": rx, "y": ry, "z": rz}[q["axis"]](math.radians(q["angle"]))
            o = np.array(q["origin"], float)
            c = o + R @ (c - o)
        F = np.full((6, 6), -1.0)
        for i, n in enumerate(("east", "west", "up", "down", "south", "north")):
            if n in e["faces"]:
                f = e["faces"][n]
                F[i] = (*[k * 16 for k in f["uv"]], 0, 1 if f.get("tintindex") == 0 else 0)
        parts.append((c - 8, half, R, F))
    return parts


GUN = _gun()


class Cast:
    """Collects the boxes of one frame."""

    def __init__(self):
        self.B, self.F, self.G = [], [], []

    def box(self, c, R, half, F, tint=(1, 1, 1), em=0.0, colour=0.0):
        self.B.append((*c, *R.T.reshape(-1), *half, *tint, em, colour))
        self.F.append(F)

    def group(self, start, c, r):
        self.G.append((*c, r, start, len(self.B)))

    def gun(self, pos, R, scale, team, em=0.0, colour=1.0, own=True, off=(0, 0, 0)):
        """R turns gun model space (barrel to -z) into the world; pos is the model's centre (8 8 8)."""
        s0 = len(self.B)
        k = scale / 16
        for c, half, r, F in GUN:
            self.box(pos + R @ ((c + off) * k), R @ r, half * k, F, TEAM[team], em, colour)
        if own:
            self.group(s0, pos, 1.45 * scale)

    def player(self, pos, yaw, team, skin=0, walk=0.0, swing=0.0, aim=0.0, pitch=0.0, lean=0.0, crouch=0.0, colour=1.0, fall=0.0):
        """pos feet, yaw radians (0 looks to +z, pi/2 to +x), walk phase, swing 0..1, aim 0..1 raises the gun."""
        s0 = len(self.B)
        pos = np.asarray(pos, float)
        base = ry(yaw) @ rx(lean - fall * 1.45)
        t = TEAM[team]
        sk = 1 + skin % len(SKINS)
        leg = math.sin(walk) * .95 * swing

        def part(pivot, rot, centre, size, F, grow=0.0, tint=(1, 1, 1)):
            q = base @ rot
            c = pos + base @ (np.array(pivot, float) * PX) + q @ (np.array(centre, float) * PX)
            self.box(c, q, (np.array(size, float) / 2 + grow) * PX, F, tint, 0.0, colour)
            return q, c

        head = rx(pitch - lean)
        bob = -2.0 * crouch
        part((0, 24 + bob, 0), head, (0, 4, 0), (8, 8, 8), uv(0, 0, 8, 8, 8, sk))
        part((0, 24 + bob, 0), head, (0, 4, 0), (8, 8, 8), uv(32, 0, 8, 8, 8, sk), .5)
        I = rx(.35 * crouch)
        part((0, 24 + bob, 0), I, (0, -6, 0), (8, 12, 4), uv(16, 16, 8, 12, 4, sk))
        part((0, 24 + bob, 0), I, (0, -6, 0), (8, 12, 4), uv(16, 16, 8, 12, 4, LEATHER, 1), 1.0, t)
        for side, u0, v0 in ((-1, 40, 16), (1, 32, 48)):
            a = -side * leg * .7 * (1 - aim) if side > 0 else -side * leg * .35 * (1 - aim)
            rot = rx(a - aim * (1.15 if side < 0 else 1.25) - pitch * -aim) @ rz(0)
            if side > 0:
                rot = ry(-.55 * aim) @ rot
            if side < 0:
                rot = rx(-.30 * (1 - aim)) @ rot
            q, c = part((side * 5, 22 + bob, 0), rot, (side, -4, 0), (4, 12, 4), uv(u0, v0, 4, 12, 4, sk))
            part((side * 5, 22 + bob, 0), rot, (side, -4, 0), (4, 12, 4), uv(40, 16, 4, 12, 4, LEATHER, 1, side > 0), 1.0, t)
            if side < 0:
                hand = c + q @ (np.array((0, -5.2, 0)) * PX)
        for side, u0, v0 in ((-1, 0, 16), (1, 16, 48)):
            rot = rx(side * leg)
            P = (side * 2, 12 - 0 * crouch, -2.5 * crouch)
            part(P, rot, (0, -6, 0), (4, 12, 4), uv(u0, v0, 4, 12, 4, sk))
            part(P, rot, (0, -6, 0), (4, 12, 4), uv(0, 16, 4, 12, 4, LEGGINGS, 1, side > 0), .5, t)
            part(P, rot, (0, -6, 0), (4, 12, 4), uv(0, 16, 4, 12, 4, LEATHER, 1, side > 0), 1.0, t)
        # the gun: grip in the hand, barrel forward
        g = base @ rx(pitch) @ ry(math.pi)
        self.gun(hand, g, .6, team, colour=colour, own=False, off=(0, -3.0, -4.0))
        self.group(s0, pos + base @ np.array((0, 1.0, .25)), 1.75)
        return hand + g @ (np.array((0, 1.6, -19.0)) * .6 / 16)          # muzzle

    def arrays(self):
        if not self.B:
            return np.zeros((0, 6)), np.zeros((0, 20)), np.zeros((0, 6, 6))
        return np.array(self.G, float), np.array(self.B, float), np.array(self.F, float)
