"""First-person previews from inside a map, with the game's textures and block light: what a player sees in a cave.

~/.cache/dbsdw-maps-venv/bin/python tools/maps/eye.py <map> <out dir> [view ...]

Needs numpy, numba and Pillow (`uv venv -p 3.11 ~/.cache/dbsdw-maps-venv`, then `uv pip install numpy numba pillow`)
and the block textures of the client jar in ~/.cache/mcassets (other blocks get the colour of preview.py).
Views come from the module: VIEWS = {"name": (eye x, eye y, eye z, target x, target y, target z)}, local coordinates.
Shapes are simple (fences are posts, stairs are cubes) and the light is close to the game's, not the same.
"""
import importlib
import math
import os
import sys
from collections import deque

import numpy as np
from numba import njit, prange
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import preview  # noqa: E402
from mcbuild import is_full, parse  # noqa: E402

TEX = os.path.expanduser("~/.cache/mcassets/assets/minecraft/textures/block")
EMIT = {"shroomlight": 15, "sea_lantern": 15, "lantern": 15, "cave_vines": 14, "cave_vines_plant": 14, "glowstone": 15,
        "ochre_froglight": 15, "pearlescent_froglight": 15, "verdant_froglight": 15, "amethyst_cluster": 5,
        "large_amethyst_bud": 4, "medium_amethyst_bud": 2, "soul_lantern": 10, "campfire": 15, "glow_lichen": 7,
        "end_rod": 14, "crying_obsidian": 10}
CROSS = ("cluster", "_bud", "vines", "fern", "short_grass", "blossom", "hanging_roots", "torch", "flower", "orchid", "bush",
         "dandelion", "poppy", "allium", "bluet", "sapling", "warped_roots")
GREEN = ("short_grass", "fern", "lily_pad", "oak_leaves", "jungle_leaves", "vine", "tall_grass", "large_fern")
# Foliage the game tints by kind (fixed colours) or by biome (a forest default here).
TINT = {"birch_leaves": (0.50, 0.65, 0.33), "spruce_leaves": (0.38, 0.60, 0.38), "dark_oak_leaves": (0.45, 0.72, 0.28),
        "acacia_leaves": (0.55, 0.72, 0.28), "mangrove_leaves": (0.57, 0.73, 0.24)}
W, H, SS, FOV = 960, 600, 2, 85.0
CUBE, PLANT, WATER, NONE = 0, 1, 2, 3


def light_map(b, sky=None):
    """Block light: flood fill from every source (python dict of cells). sky = (sx, sy, sz): open-air maps
    also get sky light, 15 straight down each column until a full block or leaves (which let 13 through)."""
    lv, q = {}, deque()
    if sky:
        sx, sy, sz = sky
        for x in range(sx):
            for z in range(sz):
                v = 15
                for y in range(sy - 1, -1, -1):
                    s = b.get((x, y, z))
                    if s is not None and is_full(s):
                        break
                    if s is not None and s.split("[")[0].endswith("_leaves"):
                        v -= 2
                        if v <= 3:
                            break
                    if lv.get((x, y, z), 0) < v:
                        lv[(x, y, z)] = v
                        q.append((x, y, z))
    for p, s in b.items():
        name, props = parse(s)
        e = int(props.get("level", 15)) if name == "light" else EMIT.get(name, 0)
        if name in ("cave_vines", "cave_vines_plant") and props.get("berries") != "true":
            e = 0
        if e:
            lv[p] = e
            q.append(p)
    while q:
        x, y, z = p = q.popleft()
        n = lv[p] - 1
        if n <= 0:
            continue
        for a, c, d in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
            o = (x + a, y + c, z + d)
            if lv.get(o, 0) < n and not is_full(b.get(o)):
                lv[o] = n
                q.append(o)
    return lv


class Textures:
    def __init__(self):
        self.ids, self.data = {}, []

    def get(self, names, state):
        for n in names:
            f = os.path.join(TEX, n + ".png")
            if n in self.ids:
                return self.ids[n]
            if os.path.exists(f):
                im = np.asarray(Image.open(f).convert("RGBA"), dtype=np.float32)[:16, :16]
                if im.shape[:2] != (16, 16):
                    continue
                return self.add(n, im.copy())
        c = preview.color(state) or (255, 0, 255)
        return self.add(state, np.full((16, 16, 4), (*c, 255), dtype=np.float32))

    def add(self, key, im):
        if key not in self.ids:
            self.ids[key] = len(self.data)
            self.data.append(im)
        return self.ids[key]


def material(state, tx):
    """(shape, box, texture top, texture side, light)"""
    name, props = parse(state)
    name = name.removeprefix("waxed_")
    if name in ("light", "barrier", "air"):
        return NONE, (0, 0, 0, 1, 1, 1), 0, 0, 0
    if name == "water":
        return WATER, (0, 0, 0, 1, 1, 1), 0, 0, 0
    base = name.replace("_wood", "_log") if name.endswith("_wood") else name
    for suffix in ("_slab", "_stairs", "_fence", "_wall", "_carpet", "_trapdoor"):
        if name.endswith(suffix) and not os.path.exists(os.path.join(TEX, name + ".png")):
            stem = name[: -len(suffix)]
            base = next((v for v in (stem, stem + "s", stem + "_planks", stem + "_block", stem + "_wool")
                         if os.path.exists(os.path.join(TEX, v + ".png"))), stem)
    lit = "_lit" if props.get("berries") == "true" else ""
    side = tx.get([base + lit, base + "_side", base + "_side1"] if lit else [base + "_side", base, base + "_side1"], state)
    top = side if name.endswith("_wood") else tx.get([base + "_top", base, base + "_side"], state)
    if props.get("axis") in ("x", "z") and not name.endswith("_wood"):
        top = side
    if name == "grass_block" or any(g == name for g in GREEN) or name in TINT:
        for t in {top} if name == "grass_block" else {top, side}:
            im = tx.data[t]
            on = im[im[..., 3] > 100]
            if len(on) and abs(on[:, 0].mean() - on[:, 1].mean()) < 4:          # a grey texture the game tints
                im[..., :3] *= np.array(TINT.get(name, (0.50, 0.78, 0.32)), dtype=np.float32)
    e = 0 if name.startswith("cave_vines") and not lit else EMIT.get(name, 0)
    box = (0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    if any(k in name for k in CROSS) and "block" not in name:
        return PLANT, box, side, side, e
    if "lantern" in name and name != "sea_lantern":
        d = 0.06 if props.get("hanging") == "true" else 0.0
        c = tx.add("lantern_box", np.full((16, 16, 4), (238, 170, 90, 255), dtype=np.float32))
        return CUBE, (0.31, d, 0.31, 0.69, d + 0.5, 0.69), c, c, e
    if name.endswith("_slab"):
        box = (0, 0.5, 0, 1, 1, 1) if props.get("type") == "top" else (0, 0, 0, 1, 0.5, 1) if props.get("type") != "double" else box
    elif "carpet" in name or "rail" in name or "lily" in name:
        box = (0, 0, 0, 1, 0.06, 1)
    elif "fence" in name or name.endswith("_wall"):
        box = (0.0 if props.get("west", "false") not in ("false", "none") else 0.36, 0.0,
               0.0 if props.get("north", "false") not in ("false", "none") else 0.36,
               1.0 if props.get("east", "false") not in ("false", "none") else 0.64, 1.0,
               1.0 if props.get("south", "false") not in ("false", "none") else 0.64)
    elif name == "end_rod":
        side = top = tx.add("end_rod_box", np.full((16, 16, 4), (250, 240, 235, 255), dtype=np.float32))
        box = (0.42, 0, 0.42, 0.58, 1, 0.58)
    elif "chain" in name:
        box = (0.42, 0, 0.42, 0.58, 1, 0.58)
    elif "banner" in name:
        box = (0.05, 0, 0.05, 0.95, 1, 0.12)
    return CUBE, box, top, side, e


@njit(cache=True)
def _hit_box(o0, o1, o2, d0, d1, d2, b):
    lo, hi, ax = -1e9, 1e9, 0
    for a, (o, d) in enumerate(((o0, d0), (o1, d1), (o2, d2))):
        t1, t2 = (b[a] - o) / d, (b[a + 3] - o) / d
        if t1 > t2:
            t1, t2 = t2, t1
        if t1 > lo:
            lo, ax = t1, a
        hi = min(hi, t2)
    return (lo, ax) if lo <= hi and hi > 0 else (-1.0, 0)


@njit(cache=True)
def _light(lv, full, x, y, z):
    """Trilinear block light; solid cells count as dark, which gives soft corners."""
    x, y, z = x - 0.5, y - 0.5, z - 0.5
    i, j, k = math.floor(x), math.floor(y), math.floor(z)
    s = 0.0
    n = 0.0
    for a in (0, 1):
        for b in (0, 1):
            for c in (0, 1):
                p, q, r = i + a, j + b, k + c
                if not (0 <= p < lv.shape[0] and 0 <= q < lv.shape[1] and 0 <= r < lv.shape[2]):
                    continue
                w = (a * (x - i) + (1 - a) * (1 - x + i)) * (b * (y - j) + (1 - b) * (1 - y + j)) * (c * (z - k) + (1 - c) * (1 - z + k))
                if full[p, q, r]:
                    n += w * 0.45
                else:
                    s += w * lv[p, q, r]
                    n += w
    return s / n if n > 1e-6 else 0.0


@njit(parallel=True, cache=True)
def _render(vox, lv, full, shape, box, top, side, emit, tex, eye, f, r, u, w, h, k, sky):
    out = np.zeros((h, w, 3), dtype=np.float32)
    for j in prange(h):
        for i in range(w):
            a, v = (2 * (i + 0.5) / w - 1) * k, (1 - 2 * (j + 0.5) / h) * k * h / w
            d = f + r * a + u * v
            for q in range(3):
                if abs(d[q]) < 1e-9:
                    d[q] = 1e-9
            p = np.floor(eye).astype(np.int64)
            t, axis, tint = 0.0, 1, 0.0
            tm, dl, st = np.empty(3), np.empty(3), np.empty(3, dtype=np.int64)
            for q in range(3):
                st[q] = 1 if d[q] > 0 else -1
                dl[q] = abs(1 / d[q])
                tm[q] = ((p[q] + (1 if d[q] > 0 else 0)) - eye[q]) / d[q]
            hit = False
            for _ in range(420):
                if not (0 <= p[0] < vox.shape[0] and 0 <= p[1] < vox.shape[1] and 0 <= p[2] < vox.shape[2]):
                    break
                m = vox[p[0], p[1], p[2]]
                if m > 0 and shape[m] != 3:
                    if shape[m] == 2:
                        tint = min(0.7, tint + 0.28)
                    else:
                        o0, o1, o2 = eye[0] - p[0], eye[1] - p[1], eye[2] - p[2]
                        th, ax, uu, vv, im = -1.0, 0, 0.0, 0.0, side[m]
                        if shape[m] == 1:
                            for s in (1.0, -1.0):
                                den = d[0] - s * d[2]
                                if abs(den) < 1e-9:
                                    continue
                                tt = ((0.0 if s > 0 else 1.0) - o0 + s * o2) / den
                                x, y = o0 + d[0] * tt, o1 + d[1] * tt
                                if tt > 0 and 0 <= x < 1 and 0 <= y < 1 and (th < 0 or tt < th):
                                    if tex[side[m], int((1 - y) * 15.99), int(x * 15.99), 3] > 100:
                                        th, uu, vv, ax = tt, x, 1 - y, 1
                        else:
                            th, ax = _hit_box(o0, o1, o2, d[0], d[1], d[2], box[m])
                            if th > 0:
                                x, y, z = o0 + d[0] * th, o1 + d[1] * th, o2 + d[2] * th
                                if ax == 1:
                                    uu, vv, im = x, z, top[m]
                                else:
                                    uu, vv = (z if ax == 0 else x), 1 - y
                        if th > 0:
                            c = tex[im, int(min(max(vv, 0.0), 0.999) * 16), int(min(max(uu, 0.0), 0.999) * 16)]
                            if c[3] > 100:
                                n = 0.5 if shape[m] == 0 else 0.0
                                h0, h1, h2 = eye[0] + d[0] * th, eye[1] + d[1] * th, eye[2] + d[2] * th
                                if ax == 0:
                                    h0 -= n * st[0]
                                elif ax == 1:
                                    h1 -= n * st[1]
                                else:
                                    h2 -= n * st[2]
                                l = max(float(emit[m]), _light(lv, full, h0, h1, h2)) / 15
                                b = l / (4 - 3 * l)
                                b = 0.04 + 0.96 * (0.75 * b + 0.25 * (1 - (1 - b) ** 4))
                                if shape[m] == 0 and emit[m] < 8:
                                    b *= 0.6 if ax == 0 else 0.8 if ax == 2 else (1.0 if d[1] < 0 else 0.5)
                                for q in range(3):
                                    out[j, i, q] = c[q] * b
                                hit = True
                                break
                axis = 0 if tm[0] < tm[1] and tm[0] < tm[2] else (1 if tm[1] < tm[2] else 2)
                t = tm[axis]
                tm[axis] += dl[axis]
                p[axis] += st[axis]
            if sky and not hit:
                out[j, i, 0], out[j, i, 1], out[j, i, 2] = 150 + 40 * v, 185 + 30 * v, 235.0
            if tint > 0:
                out[j, i, 0] = out[j, i, 0] * (1 - tint) + 40 * tint
                out[j, i, 1] = out[j, i, 1] * (1 - tint) + 85 * tint
                out[j, i, 2] = out[j, i, 2] * (1 - tint) + 170 * tint
    return out


class Scene:
    def __init__(self, c, sky=False):
        self.vox = np.zeros((c.sx, c.sy, c.sz), dtype=np.int32)
        self.lv = np.zeros_like(self.vox, dtype=np.float32)
        self.full = np.zeros_like(self.vox, dtype=np.bool_)
        tx, ids = Textures(), {"air": 0}
        mats = [(NONE, (0, 0, 0, 1, 1, 1), 0, 0, 0)]
        for p, s in c.b.items():
            if s not in ids:
                ids[s] = len(mats)
                mats.append(material(s, tx))
            self.vox[p] = ids[s]
            self.full[p] = is_full(s)
        self.sky = bool(sky)
        for p, v in light_map(c.b, (c.sx, c.sy, c.sz) if sky else None).items():
            if c.inside(*p):
                self.lv[p] = v
        self.shape = np.array([m[0] for m in mats])
        self.box = np.array([m[1] for m in mats], dtype=np.float64)
        self.top, self.side, self.emit = (np.array([m[i] for m in mats]) for i in (2, 3, 4))
        self.tex = np.stack(tx.data)

    def view(self, path, ex, ey, ez, tx, ty, tz):
        f = np.array([tx - ex, ty - ey, tz - ez], dtype=np.float64)
        f /= np.linalg.norm(f)
        r = np.array([-f[2], 0.0, f[0]]) / math.hypot(f[0], f[2])
        u = np.cross(r, f)
        im = _render(self.vox, self.lv, self.full, self.shape, self.box, self.top, self.side, self.emit, self.tex,
                     np.array([ex, ey, ez], dtype=np.float64), f, r, u, W * SS, H * SS, math.tan(math.radians(FOV / 2)), self.sky)
        im = im.reshape(H, SS, W, SS, 3).mean(axis=(1, 3))
        Image.fromarray(np.clip(im, 0, 255).astype(np.uint8)).save(path)


def main():
    m = importlib.import_module(sys.argv[1])
    out = sys.argv[2]
    os.makedirs(out, exist_ok=True)
    m.build()
    scene = Scene(m.CANVAS, sky=getattr(m, "SKY", True) and "--dark" not in sys.argv)
    for name in [a for a in sys.argv[3:] if not a.startswith("--")] or m.VIEWS:
        scene.view(os.path.join(out, f"eye_{name}.png"), *m.VIEWS[name])
        print("eye", name)


if __name__ == "__main__":
    main()
