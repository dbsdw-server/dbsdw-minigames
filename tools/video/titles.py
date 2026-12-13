"""Titles in the game's font and full-screen paint, both on a coarse pixel grid like the resource pack's art."""
import math

import numpy as np
from PIL import Image
from scipy.ndimage import binary_dilation, gaussian_filter, zoom

from rt import MC

_font = np.asarray(Image.open(MC + "font/ascii.png").convert("RGBA"))[..., 3] > 100
RED8, BLUE8 = np.array((255, 59, 48), np.float32), np.array((47, 123, 255), np.float32)
WHITE, INK, GOLD = np.array((255, 255, 255), np.float32), np.array((20, 18, 30), np.float32), np.array((255, 196, 60), np.float32)
PURPLE = np.array((176, 84, 255), np.float32)


def glyph(ch):
    n = _font.shape[0] // 16
    i = ord(ch)
    g = _font[(i // 16) * n:(i // 16) * n + n, (i % 16) * n:(i % 16) * n + n]
    if ch == " ":
        return np.zeros((n, 3), bool)
    xs = np.where(g.any(0))[0]
    return g[:, xs.min():xs.max() + 1]


def width(text):
    return sum(glyph(c).shape[1] + 1 for c in text) - 1


def blit(img, mask, x, y, colour, a=1.0):
    h, w = img.shape[:2]
    x, y = int(round(x)), int(round(y))
    x0, y0, x1, y1 = max(0, x), max(0, y), min(w, x + mask.shape[1]), min(h, y + mask.shape[0])
    if x0 >= x1 or y0 >= y1 or a <= 0:
        return
    m = mask[y0 - y:y1 - y, x0 - x:x1 - x].astype(np.float32)[..., None] * a
    img[y0:y1, x0:x1] = img[y0:y1, x0:x1] * (1 - m) + np.asarray(colour, np.float32) * m


def back(t, s=2.2):
    """Ease out with overshoot."""
    t = min(max(t, 0), 1) - 1
    return 1 + t * t * ((s + 1) * t + s)


def ease_in(t):
    return min(max(t, 0), 1) ** 2


def text(img, s, cy, px, t, colour=WHITE, side=INK, depth=None, stagger=.035, cx=None, pop=.22, a=1.0, fit=.90, shake=0.0, outline=True):
    """Centred text, px screen pixels per font pixel, letters popping in one by one from time 0. cy is a share of the height."""
    h, w = img.shape[:2]
    tw = width(s)
    px = min(px, w * fit / tw)
    px = max(1, int(px))
    depth = max(1, int(px * .75)) if depth is None else depth
    x = (w if cx is None else 2 * cx * w) / 2 - tw * px / 2 - depth * .25          # the extruded side counts as width
    mid, st = (len(s) - 1) / 2, min(stagger, .22 / max(1, len(s) / 2))             # letters pop in from the middle: always centred
    y = cy * h - 4 * px
    x = round(x)
    if shake:
        x += math.sin(t * 91) * shake * px
        y += math.cos(t * 77) * shake * px
    for layer in ("out", "side", "face"):
        q = x
        for i, ch in enumerate(s):
            g = glyph(ch)
            k = (t - abs(i - mid) * st) / pop
            if k > 0 and ch != " ":
                z = max(.05, back(k))
                p = max(1, int(round(px * z)))
                m = np.repeat(np.repeat(g, p, 0), p, 1)
                ox, oy = q + g.shape[1] * (px - p) / 2, y + 8 * (px - p) / 2
                if layer == "out" and outline:
                    o = max(2, px // 3)
                    mm = np.pad(m, o)
                    mm = binary_dilation(mm, np.ones((3, 3), bool), iterations=min(o, 6))
                    blit(img, mm, ox - o, oy - o + depth / 2, INK, .55 * a * min(1, k))
                elif layer == "side":
                    for d in range(depth, 0, -max(1, depth // 4)):
                        blit(img, m, ox + d * .5, oy + d, side, a * min(1, k))
                elif layer == "face":
                    blit(img, m, ox, oy, colour, a * min(1, k * 2))
            q += (g.shape[1] + 1) * px
    return px


_n = {}


def noise(h, w, scale, seed):
    k = (h, w, scale, seed)
    if k not in _n:
        r = np.random.default_rng(seed).random((int(h / scale) + 3, int(w / scale) + 3))
        z = zoom(r, (scale, scale), order=3)[:h, :w]
        _n[k] = ((z - z.min()) / (z.max() - z.min())).astype(np.float32)
    return _n[k]


CELL = 6          # screen pixels per paint pixel (at 1080)


def grid(img):
    h, w = img.shape[:2]
    c = max(2, round(CELL * min(h, w) / 1080))
    return c, -(-h // c), -(-w // c)


def compose(img, mask, colour, seed=3, dark=.30):
    """Lay paint (mask on the coarse grid) over the frame with a wet edge, a highlight and a drop shadow."""
    c, gh, gw = grid(img)
    if not mask.any():
        return
    h, w = img.shape[:2]
    up = lambda m: np.repeat(np.repeat(m, c, 0), c, 1)[:h, :w]
    m = mask.astype(np.float32)
    soft = gaussian_filter(m, 2.2)
    gy, gx = np.gradient(soft)
    light = np.clip(1 + (-gy * 1.0 - gx * .7) * -3.2, .62, 1.0)
    shine = ((gy * .8 + gx * .6) > .085) & mask
    n = noise(gh, gw, 9, seed)
    sh = np.floor((light * (1 - dark * .35 * n)) * 8) / 8
    col = np.asarray(colour, np.float32)
    col = col if col.ndim == 3 else np.broadcast_to(col, (gh, gw, 3))
    col = col * sh[..., None]
    col = np.where(shine[..., None], col * .45 + 140, col)
    s = up(np.roll(np.roll(m, 2, 0), 1, 1))[..., None] * .35
    M = up(m)[..., None]
    img *= 1 - s * (1 - M)
    img[:] = img * (1 - M) + up(col) * M


def splat(img, cx, cy, r, seed, rays=15):
    """Coarse mask of a splat: centre as a share of the screen, r as a share of the long side."""
    c, gh, gw = grid(img)
    yy, xx = np.mgrid[0:gh, 0:gw].astype(np.float32)
    xx, yy = xx - cx * gw, yy - cy * gh
    L = max(gh, gw)
    d, a = np.hypot(xx, yy) / L, np.arctan2(yy, xx)
    rng = np.random.default_rng(seed)
    f = np.full_like(d, .74)
    m = np.zeros((gh, gw), bool)
    for _ in range(rays):
        th, ln, wd = rng.uniform(-math.pi, math.pi), rng.uniform(.15, .75), rng.uniform(.05, .17)
        q = (a - th + math.pi) % (2 * math.pi) - math.pi
        f += ln * np.exp(-(q / wd) ** 2) * .8
        rr, rd = r * rng.uniform(1.15, 1.9), r * rng.uniform(.02, .07)
        m |= np.hypot(xx / L - math.cos(th) * rr, yy / L - math.sin(th) * rr) < rd
    f += (noise(gh, gw, 12, seed) - .5) * .18
    return m | (d < r * f)


def curtain(img, t, seed):
    """Paint that covers the whole screen at t 0 and has run off at t 1, with drips."""
    c, gh, gw = grid(img)
    n = noise(1 * 4, gw, 7, seed)[0] * .75 + noise(4, gw, 3, seed + 1)[0] * .25
    top = (t ** 1.25) * 1.45 * gh - (1 - n) * gh * .55 * math.sin(min(1, t * 1.3) * math.pi) ** .8
    yy = np.arange(gh)[:, None]
    return yy > top[None, :] if t > 0 else np.ones((gh, gw), bool)


def fill_down(img, t, seed):
    """Paint running down from the top until it covers everything."""
    c, gh, gw = grid(img)
    n = noise(4, gw, 7, seed)[0] * .7 + noise(4, gw, 3, seed + 1)[0] * .3
    b = t * gh * 1.25 * (.35 + .95 * n + t * .5)
    return np.arange(gh)[:, None] < b[None, :]


def row(img, parts, cy, px, gap, draw):
    """Several texts on one line, centred together. parts: (text, time, kwargs); gap in font pixels; draw(text, cy, px, t, cx, **k)."""
    w = img.shape[1]
    tot = sum(width(p[0]) for p in parts) + gap * (len(parts) - 1)
    u = min(img.shape[0] / 1080, w / 1920) if w > img.shape[0] else w / 1080
    p = max(1, int(min(px * u, w * .90 / tot)))
    x = w / 2 - tot * p / 2
    for s, t, k in parts:
        n = width(s) * p
        draw(s, cy, p / u + 1e-6, t, (x + n / 2) / w, **k)
        x += n + gap * p
