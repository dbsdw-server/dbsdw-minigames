"""Cinematic voxel ray tracer for the launch video: the event maps with coloured block light, sky, sun shadows, fog,
water reflections, players, paint splats and the colour wave that paints the grey world.

Built on the block materials of tools/maps/eye.py. World units are blocks, local map coordinates. Colours are linear RGB.
"""
import math
import os
import sys
from collections import namedtuple

import numpy as np
from numba import njit, prange
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "maps"))

import eye  # noqa: E402
from mcbuild import is_full, parse  # noqa: E402

# Grey textures the game tints green that eye.py's short list does not have.
eye.GREEN = eye.GREEN + ("dark_oak_leaves", "birch_leaves", "spruce_leaves", "acacia_leaves", "mangrove_leaves", "vine",
                         "large_fern", "tall_grass", "bush")

MC = os.path.expanduser("~/.cache/dbsdw-video/mc/assets/minecraft/textures/")

# Colour of the light each source gives (linear-ish RGB) and its strength.
GLOW = {"shroomlight": (1.0, .50, .20), "sea_lantern": (.55, .95, 1.0), "soul_lantern": (.25, .85, 1.0), "lantern": (1.0, .60, .25),
        "cave_vines": (1.0, .62, .22), "cave_vines_plant": (1.0, .62, .22), "glowstone": (1.0, .75, .40),
        "ochre_froglight": (1.0, .78, .40), "pearlescent_froglight": (1.0, .55, .95), "verdant_froglight": (.60, 1.0, .65),
        "end_rod": (1.0, .92, 1.0), "crying_obsidian": (.50, .20, 1.0), "amethyst_cluster": (.70, .35, 1.0), "large_amethyst_bud": (.70, .35, 1.0), "medium_amethyst_bud": (.70, .35, 1.0),
        "campfire": (1.0, .55, .20), "glow_lichen": (.50, .80, .65), "light": (.95, .88, .80)}

Vox = namedtuple("Vox", "v full shape nbox box top side emit ecol tex bl sl hd")


def lin(c):
    return np.asarray(c, dtype=np.float32) ** 2.2


def rgb(h):
    return tuple(float(x) for x in lin(np.array([(h >> 16) & 255, (h >> 8) & 255, h & 255]) / 255))


@njit(parallel=True, cache=True)
def _spread(L, full, steps, keep):
    """Light spreads through open cells and loses a share per block."""
    sx, sy, sz, n = L.shape
    for _ in range(steps):
        N = L.copy()
        for x in prange(sx):
            for y in range(sy):
                for z in range(sz):
                    if full[x, y, z]:
                        continue
                    for c in range(n):
                        m = 0.0
                        if x > 0: m = max(m, L[x - 1, y, z, c])
                        if x < sx - 1: m = max(m, L[x + 1, y, z, c])
                        if y > 0: m = max(m, L[x, y - 1, z, c])
                        if y < sy - 1: m = max(m, L[x, y + 1, z, c])
                        if z > 0: m = max(m, L[x, y, z - 1, c])
                        if z < sz - 1: m = max(m, L[x, y, z + 1, c])
                        if m * keep > N[x, y, z, c]:
                            N[x, y, z, c] = m * keep
        L = N
    return L


def stairs(props):
    """Two boxes: the slab and the raised half."""
    up = props.get("half") == "top"
    a = (0, .5, 0, 1, 1, 1) if up else (0, 0, 0, 1, .5, 1)
    y0, y1 = (0, .5) if up else (.5, 1)
    f = props.get("facing", "north")
    b = {"north": (0, y0, 0, 1, y1, .5), "south": (0, y0, .5, 1, y1, 1), "west": (0, y0, 0, .5, y1, 1), "east": (.5, y0, 0, 1, y1, 1)}[f]
    return [a, b]


def load(module, outdoor):
    """Build a map module and turn it into arrays."""
    import importlib
    m = importlib.import_module(module)
    m.build()
    c = m.CANVAS
    shp = (c.sx, c.sy, c.sz)
    v, full = np.zeros(shp, np.int32), np.zeros(shp, np.bool_)
    L = np.zeros((*shp, 3), np.float32)
    tx, ids, mats = eye.Textures(), {"air": 0}, [(3, [(0, 0, 0, 1, 1, 1)], 0, 0, 0.0, (0, 0, 0))]
    leaf = np.zeros(shp, np.bool_)
    for p, s in c.b.items():
        if s not in ids:
            ids[s] = len(mats)
            name, props = parse(s)
            shape, box, top, side, e = eye.material(s, tx)
            col = GLOW.get(name, (1, .9, .8))
            mats.append((shape, stairs(props) if name.endswith("_stairs") else [box], top, side, e / 15, col))
        v[p] = ids[s]
        name, props = parse(s)
        leaf[p] = name.endswith("_leaves")
        full[p] = is_full(s) and not leaf[p] and name != "barrier"
        e = int(props.get("level", 15)) if name == "light" else eye.EMIT.get(name, 0)
        if name.startswith("cave_vines") and props.get("berries") != "true":
            e = 0
        if e:
            L[p] = np.array(GLOW.get(name, (1, .9, .8))) * (e / 15) * (.35 if name == "light" else 1.0)
    # (continued) light grids
    L = _spread(L, full, 18, 0.82)
    S = np.zeros((*shp, 1), np.float32)
    if outdoor:
        s = np.ones((c.sx, c.sz), np.float32)
        for y in range(c.sy - 1, -1, -1):
            s = np.where(full[:, y, :], 0.0, np.where(leaf[:, y, :], s * 0.80, s))
            S[:, y, :, 0] = s
        S = _spread(S, full, 12, 0.80)
    n = len(mats)
    box = np.zeros((n, 2, 6), np.float64)
    for i, mt in enumerate(mats):
        for j, b in enumerate(mt[1]):
            box[i, j] = b
    tex = np.stack(tx.data).astype(np.float32)
    tex[..., :3] = lin(tex[..., :3] / 255)
    ecol = np.array([mt[5] for mt in mats], np.float64)
    solid_top = np.zeros((c.sx, c.sz), np.int32)
    return m, Vox(v, full, np.array([mt[0] for mt in mats], np.int64), np.array([len(mt[1]) for mt in mats], np.int64), box,
                  np.array([mt[2] for mt in mats], np.int64), np.array([mt[3] for mt in mats], np.int64),
                  np.array([mt[4] for mt in mats], np.float64), ecol, tex, L, S[..., 0], solid_top)


def load_cached(module, outdoor):
    """Building a map takes a while: keep the arrays on disk, keyed by the map sources."""
    import hashlib
    import importlib
    h = hashlib.sha1()
    for f in (os.path.join(HERE, "..", "maps", module + ".py"), os.path.join(HERE, "..", "maps", "eye.py"), __file__):
        h.update(open(f, "rb").read())
    p = os.path.expanduser(f"~/.cache/dbsdw-video/{module}-{h.hexdigest()[:12]}.npz")
    if os.path.exists(p):
        z = np.load(p)
        return importlib.import_module(module), Vox(*(z[n] for n in Vox._fields))
    m, W = load(module, outdoor)
    np.savez_compressed(p, **W._asdict())
    return m, W


# --------------------------------------------------------------------------- tracing


@njit(cache=True, inline="always")
def _fr(x):
    return x - math.floor(x)


@njit(cache=True)
def _h(x, y, z):
    n = (x * 374761393 + y * 668265263 + z * 1442695041) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    n = (n ^ (n >> 16)) & 0xFFFFFFFF
    return (n & 0xFFFFFF) / 16777216.0


@njit(cache=True)
def _noise(x, y, z):
    i, j, k = math.floor(x), math.floor(y), math.floor(z)
    a, b, c = x - i, y - j, z - k
    a, b, c = a * a * (3 - 2 * a), b * b * (3 - 2 * b), c * c * (3 - 2 * c)
    s = 0.0
    for p in (0, 1):
        for q in (0, 1):
            for r in (0, 1):
                s += (a if p else 1 - a) * (b if q else 1 - b) * (c if r else 1 - c) * _h(i + p, j + q, k + r)
    return s


@njit(cache=True)
def _slab(o0, o1, o2, d0, d1, d2, b0, b1, b2, b3, b4, b5):
    """Ray against a box: entry distance, axis (or -1)."""
    t1, t2 = (b0 - o0) / d0, (b3 - o0) / d0
    if t1 > t2: t1, t2 = t2, t1
    lo, hi, ax = t1, t2, 0
    t1, t2 = (b1 - o1) / d1, (b4 - o1) / d1
    if t1 > t2: t1, t2 = t2, t1
    if t1 > lo: lo, ax = t1, 1
    if t2 < hi: hi = t2
    t1, t2 = (b2 - o2) / d2, (b5 - o2) / d2
    if t1 > t2: t1, t2 = t2, t1
    if t1 > lo: lo, ax = t1, 2
    if t2 < hi: hi = t2
    if lo <= hi and hi > 0 and lo > 0:
        return lo, ax
    return -1.0, 0


@njit(cache=True)
def cast(W, e0, e1, e2, d0, d1, d2, tmax, steps, stopwater):
    """Nearest block along a ray: (t, material, axis or 3 for plants, u, v, water length, water t, water axis)."""
    if abs(d0) < 1e-9: d0 = 1e-9
    if abs(d1) < 1e-9: d1 = 1e-9
    if abs(d2) < 1e-9: d2 = 1e-9
    sx, sy, sz = W.v.shape
    # skip to the map volume
    t0 = 0.0
    if not (0 <= e0 < sx and 0 <= e1 < sy and 0 <= e2 < sz):
        te, _ = _slab(e0, e1, e2, d0, d1, d2, 0.0, 0.0, 0.0, float(sx), float(sy), float(sz))
        if te < 0 or te > tmax:
            return tmax, 0, 0, 0.0, 0.0, 0.0, -1.0, 0
        t0 = te + 1e-4
    p0, p1, p2 = math.floor(e0 + d0 * t0), math.floor(e1 + d1 * t0), math.floor(e2 + d2 * t0)
    s0, s1, s2 = (1 if d0 > 0 else -1), (1 if d1 > 0 else -1), (1 if d2 > 0 else -1)
    l0, l1, l2 = abs(1 / d0), abs(1 / d1), abs(1 / d2)
    m0 = (p0 + (1 if d0 > 0 else 0) - e0) / d0
    m1 = (p1 + (1 if d1 > 0 else 0) - e1) / d1
    m2 = (p2 + (1 if d2 > 0 else 0) - e2) / d2
    t, wlen, wt, wa, last = t0, 0.0, -1.0, 1, 1
    for _ in range(steps):
        if p0 < 0 or p1 < 0 or p2 < 0 or p0 >= sx or p1 >= sy or p2 >= sz or t > tmax:
            break
        m = W.v[p0, p1, p2]
        tn = min(m0, m1, m2)
        if m > 0 and W.shape[m] != 3:
            sh = W.shape[m]
            if sh == 2:
                top = 1.0
                if p1 + 1 < sy:
                    q = W.v[p0, p1 + 1, p2]
                    if q == 0 or W.shape[q] != 2: top = .875
                if top < 1.0 and wt < 0:
                    ta, xa = _slab(e0 - p0, e1 - p1, e2 - p2, d0, d1, d2, 0.0, 0.0, 0.0, 1.0, top, 1.0)
                    if ta > 0:
                        wt, wa = ta, xa
                    elif e1 + d1 * t < p1 + top:
                        wt, wa = t, last
                elif wt < 0:
                    wt, wa = t, last
                if wt < 0:
                    tn = t
                wlen += tn - t
            else:
                o0, o1, o2 = e0 - p0, e1 - p1, e2 - p2
                th, ax, uu, vv = -1.0, 0, 0.0, 0.0
                im = W.side[m]
                if sh == 1:
                    for q in (1.0, -1.0):
                        den = d0 - q * d2
                        if abs(den) < 1e-9:
                            continue
                        tt = ((0.0 if q > 0 else 1.0) - o0 + q * o2) / den
                        x, y = o0 + d0 * tt, o1 + d1 * tt
                        if tt > 0 and 0 <= x < 1 and 0 <= y < 1 and (th < 0 or tt < th):
                            if W.tex[im, int((1 - y) * 15.99), int(x * 15.99), 3] > 100:
                                th, uu, vv, ax = tt, x, 1 - y, 3
                else:
                    for j in range(W.nbox[m]):
                        b = W.box[m, j]
                        a, c = _slab(o0, o1, o2, d0, d1, d2, b[0], b[1], b[2], b[3], b[4], b[5])
                        if a > 0 and (th < 0 or a < th):
                            th, ax = a, c
                    if th > 0:
                        x, y, z = o0 + d0 * th, o1 + d1 * th, o2 + d2 * th
                        if ax == 1:
                            uu, vv, im = x, z, W.top[m]
                        else:
                            uu, vv = (z if ax == 0 else x), 1 - y
                if 0 < th < tmax:
                    uu, vv = min(max(uu, 0.0), .999), min(max(vv, 0.0), .999)
                    if W.tex[im, int(vv * 16), int(uu * 16), 3] > 100:
                        return th, m, ax, uu, vv, wlen, wt, wa
        t = min(m0, m1, m2)
        if m0 <= m1 and m0 <= m2:
            m0 += l0; p0 += s0; last = 0
        elif m1 <= m2:
            m1 += l1; p1 += s1; last = 1
        else:
            m2 += l2; p2 += s2; last = 2
    return tmax, 0, 0, 0.0, 0.0, wlen, wt, wa


@njit(cache=True)
def ents(G, B, F, A, e0, e1, e2, d0, d1, d2, tmax):
    """Nearest entity box: (t, box index, axis, sign, texel colour). G groups (sphere, first, last), B boxes, F face uvs."""
    best, bi, bax, bs = tmax, -1, 0, 1
    r, g, b = 0.0, 0.0, 0.0
    for gi in range(G.shape[0]):
        c0, c1, c2 = G[gi, 0] - e0, G[gi, 1] - e1, G[gi, 2] - e2
        tc = c0 * d0 + c1 * d1 + c2 * d2
        rr = G[gi, 3]
        if tc < -rr or c0 * c0 + c1 * c1 + c2 * c2 - tc * tc > rr * rr or tc - rr > best:
            continue
        for i in range(int(G[gi, 4]), int(G[gi, 5])):
            q = B[i]
            x, y, z = e0 - q[0], e1 - q[1], e2 - q[2]
            o0, o1, o2 = q[3] * x + q[4] * y + q[5] * z, q[6] * x + q[7] * y + q[8] * z, q[9] * x + q[10] * y + q[11] * z
            v0, v1, v2 = q[3] * d0 + q[4] * d1 + q[5] * d2, q[6] * d0 + q[7] * d1 + q[8] * d2, q[9] * d0 + q[10] * d1 + q[11] * d2
            if abs(v0) < 1e-9: v0 = 1e-9
            if abs(v1) < 1e-9: v1 = 1e-9
            if abs(v2) < 1e-9: v2 = 1e-9
            t, ax = _slab(o0, o1, o2, v0, v1, v2, -q[12], -q[13], -q[14], q[12], q[13], q[14])
            if t <= 0 or t >= best:
                continue
            x, y, z = o0 + v0 * t, o1 + v1 * t, o2 + v2 * t
            x, y, z = (x / q[12] + 1) / 2, (y / q[13] + 1) / 2, (z / q[14] + 1) / 2
            if ax == 0:
                s = 1 if v0 < 0 else -1
                f, u, v = (0, 1 - z, 1 - y) if s > 0 else (1, z, 1 - y)
            elif ax == 1:
                s = 1 if v1 < 0 else -1
                f, u, v = (2, x, z) if s > 0 else (3, x, 1 - z)
            else:
                s = 1 if v2 < 0 else -1
                f, u, v = (4, x, 1 - y) if s > 0 else (5, 1 - x, 1 - y)
            w = F[i, f]
            if w[4] < 0:
                continue
            tu = int(w[0] + (w[2] - w[0]) * min(max(u, 0.001), .999))
            tv = int(w[1] + (w[3] - w[1]) * min(max(v, 0.001), .999))
            c = A[int(w[4]), tv, tu]
            if c[3] < .4:
                continue
            best, bi, bax, bs = t, i, ax, s
            if w[5] > 0:
                r, g, b = c[0] * q[15], c[1] * q[16], c[2] * q[17]
            else:
                r, g, b = c[0], c[1], c[2]
    return best, bi, bax, bs, r, g, b


@njit(cache=True)
def _lit(W, x, y, z):
    """Trilinear block light (RGB) and sky light; solid cells darken, which gives soft corners."""
    x, y, z = x - .5, y - .5, z - .5
    i, j, k = math.floor(x), math.floor(y), math.floor(z)
    r = g = b = s = n = 0.0
    X, Y, Z = W.v.shape
    for p in (0, 1):
        for q in (0, 1):
            for o in (0, 1):
                a, c, d = i + p, j + q, k + o
                w = (x - i if p else 1 - x + i) * (y - j if q else 1 - y + j) * (z - k if o else 1 - z + k)
                if a < 0 or c < 0 or d < 0 or a >= X or c >= Y or d >= Z:
                    s += w; n += w
                    continue
                if W.full[a, c, d]:
                    n += w * .5
                else:
                    r += w * W.bl[a, c, d, 0]; g += w * W.bl[a, c, d, 1]; b += w * W.bl[a, c, d, 2]
                    s += w * W.sl[a, c, d]
                    n += w
    if n < 1e-6:
        return 0.0, 0.0, 0.0, 0.0
    return r / n, g / n, b / n, s / n


# look: [0:3 zenith, 3:6 horizon, 6:9 sun dir, 9:12 sun colour, 12 fog density, 13:16 fog colour, 16:19 ambient sky colour,
#        19:22 ambient floor, 22:25 moon dir, 25 moon half size, 26 block light gain, 27 stars, 28 fog height falloff, 29 time,
#        30 sky saturation (0 grey), 31 base saturation of the world, 32:39 and 39:46 moving lights (x y z r g b reach)]
@njit(cache=True)
def sky(K, M, d0, d1, d2):
    h = max(0.0, d1)
    a = (1 - h) ** 4.4
    r, g, b = K[0] * (1 - a) + K[3] * a, K[1] * (1 - a) + K[4] * a, K[2] * (1 - a) + K[5] * a
    s = max(0.0, d0 * K[6] + d1 * K[7] + d2 * K[8])
    gl = .55 * s ** 6 + 1.6 * s ** 60
    r += K[9] * gl * .35; g += K[10] * gl * .35; b += K[11] * gl * .35
    if K[27] > 0 and d1 > 0.02:
        q = 150.0
        m = max(abs(d0), abs(d1), abs(d2))
        i, j, k = math.floor(d0 / m * q), math.floor(d1 / m * q), math.floor(d2 / m * q)
        n = _h(i, j, k)
        if n > .9975:
            st = K[27] * (n - .9975) * 400 * (1 - a) * (.6 + .4 * math.sin(K[29] * 5 + n * 9e5))
            r += st; g += st; b += st * 1.15
    if K[25] > 0:
        c = d0 * K[22] + d1 * K[23] + d2 * K[24]
        if c > 0:
            # square moon: basis right / up
            rx, rz = -K[24], K[22]
            l = math.sqrt(rx * rx + rz * rz)
            rx /= l; rz /= l
            u = (d0 * rx + d2 * rz) / c
            ux, uy, uz = -rz * K[23], rz * K[22] - rx * K[24], rx * K[23]
            v = (d0 * ux + d1 * uy + d2 * uz) / c
            if uy < 0: v = -v
            x, y = u / K[25], v / K[25]
            rr = math.sqrt(x * x + y * y)
            hal = .55 * math.exp(-max(0.0, rr - .9) * 1.1)
            r += .50 * hal; g += .45 * hal; b += .75 * hal
            if abs(x) < 1 and abs(y) < 1:
                n = M.shape[0]
                t = M[int((1 - y) / 2 * n * .999), int((x + 1) / 2 * n * .999)]
                w = min(1.0, (t[0] + t[1] + t[2]) * 1.6)
                r = r * (1 - w) + t[0] * 2.6; g = g * (1 - w) + t[1] * 2.5; b = b * (1 - w) + t[2] * 2.7
    if K[30] < 1:
        l = .3 * r + .55 * g + .15 * b
        r = l + (r - l) * K[30]; g = l + (g - l) * K[30]; b = l + (b - l) * K[30]
    return r, g, b


@njit(cache=True)
def _shade(W, K, M, G, B, F, A, S, V, e0, e1, e2, d0, d1, d2, shadows, refl):
    """Colour and distance for one ray."""
    te, bi, bax, bs, cr, cg, cb = ents(G, B, F, A, e0, e1, e2, d0, d1, d2, 400.0)
    t, m, ax, u, v, wlen, wt, wa = cast(W, e0, e1, e2, d0, d1, d2, te, 700, False)
    hit = m > 0 or bi >= 0
    r = g = b = 0.0
    if not hit:
        r, g, b = sky(K, M, d0, d1, d2)
        t = 400.0
    else:
        x, y, z = e0 + d0 * t, e1 + d1 * t, e2 + d2 * t
        em, wet = 0.0, 0.0
        if m > 0:
            im = W.top[m] if ax == 1 else W.side[m]
            c = W.tex[im, int(v * 16), int(u * 16)]
            cr, cg, cb = c[0], c[1], c[2]
            em = W.emit[m]
            n0 = n1 = n2 = 0.0
            if ax == 0: n0 = -1.0 if d0 > 0 else 1.0
            elif ax == 1: n1 = -1.0 if d1 > 0 else 1.0
            elif ax == 2: n2 = -1.0 if d2 > 0 else 1.0
            else: n1 = 1.0
            # paint splats, in texels so they match the game's look
            if S.shape[0] > 0 and ax != 3:
                px, py, pz = (math.floor((x + n0 * .02) * 16) + .5) / 16, (math.floor((y + n1 * .02) * 16) + .5) / 16, (math.floor((z + n2 * .02) * 16) + .5) / 16
                for i in range(S.shape[0] - 1, -1, -1):
                    s = S[i]
                    q0, q1, q2 = px - s[0], py - s[1], pz - s[2]
                    q = q0 * q0 + q1 * q1 + q2 * q2
                    R = s[3]
                    if q > R * R * 2.0 or R <= 0:
                        continue
                    q = math.sqrt(q) + 1e-6
                    # rays and blobs
                    f = .45 + .95 * _noise(q0 / q * 2.6 + s[7], q1 / q * 2.6 + 7, q2 / q * 2.6)
                    f += .35 * (_noise(px * 3 + s[7], py * 3, pz * 3) - .5)
                    if q < R * f:
                        k = .8 + .35 * _noise(px * 5, py * 5, pz * 5 + s[7])
                        cr, cg, cb = s[4] * k, s[5] * k, s[6] * k
                        em = max(em * .3, s[8]); wet = 1.0
                        break
        else:
            q = B[bi]
            o = 3 + 3 * bax
            n0, n1, n2 = q[o] * bs, q[o + 1] * bs, q[o + 2] * bs
            em = q[18]
        # light
        lr, lg, lb, ls = _lit(W, x + n0 * .5, y + n1 * .5, z + n2 * .5)
        face = 1.0
        if ax != 3 or bi >= 0 and m == 0:
            face = .78 * abs(n0) + (1.0 if n1 > 0 else .55) * abs(n1) + .88 * abs(n2)
        bg = K[26]
        for i in (32, 39):           # moving lights: position, colour, reach
            if K[i + 6] > 0:
                q0, q1, q2 = K[i] - x, K[i + 1] - y, K[i + 2] - z
                q = q0 * q0 + q1 * q1 + q2 * q2
                if q < K[i + 6] * K[i + 6]:
                    nd = max(.25, (n0 * q0 + n1 * q1 + n2 * q2) / math.sqrt(q + 1e-6)) if ax != 3 or m == 0 else .7
                    a = nd * (1 - math.sqrt(q) / K[i + 6]) ** 2 / (.35 + .12 * q) / bg
                    lr += K[i + 3] * a; lg += K[i + 4] * a; lb += K[i + 5] * a
        r = cr * (lr * bg + K[16] * ls + K[19]) * face
        g = cg * (lg * bg + K[17] * ls + K[20]) * face
        b = cb * (lb * bg + K[18] * ls + K[21]) * face
        nl = n0 * K[6] + n1 * K[7] + n2 * K[8]
        if ax == 3 and m > 0: nl = .6
        if K[9] + K[10] + K[11] > 0 and nl > 0 and ls > .02:
            sh = 1.0
            if shadows:
                ox, oy, oz = x + n0 * .01, y + n1 * .01, z + n2 * .01
                ts, ms, _a, _b, _c, _d, _e, _g = cast(W, ox, oy, oz, K[6], K[7], K[8], 90.0, 110, False)
                if ms > 0:
                    sh = 0.0
                elif G.shape[0] > 0:
                    ts, be, _a2, _b2, _c2, _d2, _e2 = ents(G, B, F, A, ox, oy, oz, K[6], K[7], K[8], 30.0)
                    if be >= 0: sh = 0.0
            r += cr * K[9] * nl * sh; g += cg * K[10] * nl * sh; b += cb * K[11] * nl * sh
        if wet > 0:      # glossy highlight from the main light and the sky
            fr = (1 - max(0.0, -(d0 * n0 + d1 * n1 + d2 * n2))) ** 4
            r += .10 * fr + .02; g += .10 * fr + .02; b += .12 * fr + .02
        if em > 0:
            if bi >= 0 and m == 0 or wet > 0:
                r += cr * em; g += cg * em; b += cb * em
            else:
                r += cr * em * W.ecol[m, 0] * 2.6; g += cg * em * W.ecol[m, 1] * 2.6; b += cb * em * W.ecol[m, 2] * 2.6
        # the colour wave: the world is grey where no paint has passed yet
        sat, rim, rr, rg, rb = K[31], 0.0, 0.0, 0.0, 0.0
        if sat < 1 and V.shape[0] > 0 and not (bi >= 0 and m == 0 and B[bi, 19] > 0):
            nx = _noise(x * .45, y * .45, z * .45) * 3.4 + _noise(math.floor(x * 4) * .5, math.floor(y * 4) * .5, math.floor(z * 4) * .5) * 1.2
            for i in range(V.shape[0]):
                w = V[i]
                if w[3] <= 0:
                    continue
                q = w[3] + nx - 2.3 - math.sqrt((x - w[0]) ** 2 + (y - w[1]) ** 2 + (z - w[2]) ** 2)
                if q > 0:
                    sat = 1.0
                    e = math.exp(-q * .9) * w[7]
                    if e > rim:
                        rim, rr, rg, rb = e, w[4], w[5], w[6]
        if bi >= 0 and m == 0 and B[bi, 19] > 0:
            sat = 1.0
        if sat < 1:
            l = .3 * r + .55 * g + .15 * b
            r = l + (r - l) * sat; g = l + (g - l) * sat; b = l + (b - l) * sat
        r += rr * rim * 2.2; g += rg * rim * 2.2; b += rb * rim * 2.2
    # water
    if wt >= 0 and wt < t:
        wx, wy, wz, tt = e0 + d0 * wt, e1 + d1 * wt, e2 + d2 * wt, K[29]
        lr, lg, lb, ls = _lit(W, wx - d0 * .3, wy - d1 * .3 + .2, wz - d2 * .3)
        lr, lg, lb = lr * K[26] + K[16] * ls + K[19], lg * K[26] + K[17] * ls + K[20], lb * K[26] + K[18] * ls + K[21]
        a = 1 - math.exp(-(wlen + .25) * .42)
        r, g, b = r * (1 - a) * .85 + (.008 + .03 * lr) * a, g * (1 - a) + (.05 + .13 * lg) * a, b * (1 - a) + (.07 + .20 * lb) * a
        if wa != 1:          # falling water: pixel streaks running down, foam where they are thick
            pu = math.floor((wz if wa == 0 else wx) * 16)
            pv = math.floor(wy * 16 + tt * 92)
            n = .62 * _noise(pu * .42, pv * .075, 3.0) + .38 * _noise(pu * .9, pv * .16 + tt * 3, 9.0)
            n = math.floor(n * 7) / 7
            al = min(.96, .58 + .5 * n)
            c0, c1, c2 = .05 + .16 * n, .22 + .30 * n, .40 + .42 * n
            if n > .55:
                c0, c1, c2 = .62, .80, .92
            r = r * (1 - al) + c0 * (lr + .03) * al; g = g * (1 - al) + c1 * (lg + .03) * al; b = b * (1 - al) + c2 * (lb + .04) * al
        else:
            n = _noise(math.floor(wx * 16) * .16 + tt * .5, math.floor(wz * 16) * .16, tt * .9)
            if n > .70:
                r += .05 * lr + .01; g += .09 * lg + .012; b += .11 * lb + .015
        if refl and d1 < -.01 and wa == 1:
            n0 = (_noise(wx * 1.7 + tt, wz * 1.7, tt) - .5) * .10
            n2 = (_noise(wx * 1.7 + 31, wz * 1.7 + tt, tt) - .5) * .10
            r0, r1, r2 = d0 + 2 * n0 * -d1, -d1, d2 + 2 * n2 * -d1
            l = math.sqrt(r0 * r0 + r1 * r1 + r2 * r2)
            r0, r1, r2 = r0 / l, r1 / l, r2 / l
            tr, mr, ar, ur, vr, _w, _x, _y = cast(W, wx, wy + .02, wz, r0, r1, r2, 120.0, 160, False)
            if mr > 0:
                im = W.top[mr] if ar == 1 else W.side[mr]
                c = W.tex[im, int(vr * 16), int(ur * 16)]
                lr, lg, lb, ls = _lit(W, wx + r0 * (tr - .4), wy + r1 * (tr - .4), wz + r2 * (tr - .4))
                q0 = c[0] * (lr * K[26] + K[16] * ls + K[19]) + c[0] * W.emit[mr] * 2 * W.ecol[mr, 0]
                q1 = c[1] * (lg * K[26] + K[17] * ls + K[20]) + c[1] * W.emit[mr] * 2 * W.ecol[mr, 1]
                q2 = c[2] * (lb * K[26] + K[18] * ls + K[21]) + c[2] * W.emit[mr] * 2 * W.ecol[mr, 2]
            else:
                q0, q1, q2 = sky(K, M, r0, r1, r2)
            f = .06 + .94 * (1 - abs(d1)) ** 4
            f = min(.85, f + .12)
            r, g, b = r * (1 - f) + q0 * f, g * (1 - f) + q1 * f, b * (1 - f) + q2 * f
    # fog, thicker near the ground, glowing towards the sun
    if K[12] > 0:
        dist = t if hit else 260.0
        if K[28] > 0:
            hy = K[28]
            k = d1 * hy
            base = math.exp(-max(0.0, e1 - 9) * hy)
            dens = base * ((1 - math.exp(-k * dist)) / k if abs(k) > 1e-4 else dist)
        else:
            dens = dist
        f = 1 - math.exp(-K[12] * min(dens, 2000.0))
        s = max(0.0, d0 * K[6] + d1 * K[7] + d2 * K[8]) ** 5
        fr, fg, fb = K[13] + K[9] * s * .22, K[14] + K[10] * s * .22, K[15] + K[11] * s * .22
        if K[30] < 1:
            l = .3 * fr + .55 * fg + .15 * fb
            fr = l + (fr - l) * K[30]; fg = l + (fg - l) * K[30]; fb = l + (fb - l) * K[30]
        r, g, b = r * (1 - f) + fr * f, g * (1 - f) + fg * f, b * (1 - f) + fb * f
    return r, g, b, (t if hit else 400.0)


@njit(parallel=True, cache=True)
def frame(out, zb, W, K, M, G, B, F, A, S, V, eye_, f, r, u, kx, ky, jx, jy, shadows, refl):
    h, w = zb.shape
    for j in prange(h):
        for i in range(w):
            a, v = (2 * (i + jx) / w - 1) * kx, (1 - 2 * (j + jy) / h) * ky
            d0, d1, d2 = f[0] + r[0] * a + u[0] * v, f[1] + r[1] * a + u[1] * v, f[2] + r[2] * a + u[2] * v
            l = math.sqrt(d0 * d0 + d1 * d1 + d2 * d2)
            c0, c1, c2, t = _shade(W, K, M, G, B, F, A, S, V, eye_[0], eye_[1], eye_[2], d0 / l, d1 / l, d2 / l, shadows, refl)
            out[j, i, 0] = c0; out[j, i, 1] = c1; out[j, i, 2] = c2
            zb[j, i] = t / l


@njit(cache=True)
def dots(out, zb, P, eye_, f, r, u, kx, ky):
    """Paint: P = x y z radius r g b emission kind. Kind 0 a square drop, 1 a shaded ball. Depth tested against zb."""
    h, w = zb.shape
    for n in range(P.shape[0]):
        p = P[n]
        a, b, c = p[0] - eye_[0], p[1] - eye_[1], p[2] - eye_[2]
        z = a * f[0] + b * f[1] + c * f[2]
        if z < .06 or p[3] <= 0:
            continue
        x = (a * r[0] + b * r[1] + c * r[2]) / z / kx
        y = (a * u[0] + b * u[1] + c * u[2]) / z / ky
        px, py = (x + 1) / 2 * w, (1 - y) / 2 * h
        s = p[3] / z / ky * h / 2
        if s < .35: s = .35
        if px + s < 0 or py + s < 0 or px - s > w or py - s > h:
            continue
        for j in range(max(0, int(py - s)), min(h, int(py + s) + 1)):
            for i in range(max(0, int(px - s)), min(w, int(px + s) + 1)):
                q, v = (i + .5 - px) / s, (j + .5 - py) / s
                if p[8] > 0:
                    d = q * q + v * v
                    if d > 1 or z - p[3] * math.sqrt(1 - d) > zb[j, i]:
                        continue
                    nz = math.sqrt(1 - d)
                    l = .35 + .65 * max(0.0, -.45 * q - .6 * v + .66 * nz)
                    sp = max(0.0, -.38 * q - .5 * v + .78 * nz) ** 40 * 1.4
                    rim = (1 - nz) ** 3 * .5
                    for k in range(3):
                        out[j, i, k] = p[4 + k] * (l + p[7] + rim) + sp
                else:
                    if abs(q) > 1 or abs(v) > 1 or z > zb[j, i]:
                        continue
                    l = .9 if v > 0 else 1.15
                    for k in range(3):
                        out[j, i, k] = p[4 + k] * (l + p[7])


def basis(e, t, roll=0.0):
    f = np.asarray(t, float) - np.asarray(e, float)
    f /= np.linalg.norm(f)
    r = np.array([-f[2], 0.0, f[0]])
    r /= np.linalg.norm(r)
    u = np.cross(r, f)
    c, s = math.cos(roll), math.sin(roll)
    return f, r * c + u * s, u * c - r * s


def moon_texture():
    im = np.asarray(Image.open(MC + "environment/celestial/moon/full_moon.png").convert("RGBA"), np.float32) / 255
    t = lin(im[..., :3]) * im[..., 3:]
    ys, xs = np.where(t.sum(2) > .15)         # the disc, without the glow around it
    t = (t / t.max()) ** .42 * .85
    return np.ascontiguousarray(t[ys.min():ys.max() + 1, xs.min():xs.max() + 1]).astype(np.float32)
