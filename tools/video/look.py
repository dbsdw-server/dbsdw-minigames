"""Looks (sky, sun, fog, ambient light) and the camera finish: bloom, tone curve, grade, vignette."""
import math

import numpy as np
from scipy.ndimage import gaussian_filter, zoom


def look(**k):
    K = np.zeros(46)

    def put(i, v):
        K[i:i + len(v)] = v

    def unit(v):
        v = np.array(v, float)
        return v / np.linalg.norm(v)

    put(0, k.get("zenith", (0, 0, 0))); put(3, k.get("horizon", (0, 0, 0)))
    put(6, unit(k.get("sun", (0, 1, 0)))); put(9, k.get("sunlight", (0, 0, 0)))
    K[12] = k.get("fog", 0); put(13, k.get("fogcolour", (0, 0, 0)))
    put(16, k.get("ambient", (0, 0, 0))); put(19, k.get("floor", (0, 0, 0)))
    put(22, unit(k.get("moon", (0, 1, .1)))); K[25] = k.get("moonsize", 0)
    K[26] = k.get("blocklight", 1); K[27] = k.get("stars", 0); K[28] = k.get("fogheight", 0)
    K[30] = k.get("skysat", 1); K[31] = k.get("sat", 1)
    return K


# Maanwoud: last minutes of dusk, low warm sun in the west, a huge square moon in the east.
DUSK = look(zenith=(.022, .030, .17), horizon=(1.0, .36, .17), sun=(-.80, .42, -.40), sunlight=(2.3, 1.15, .55),
            fog=.0045, fogcolour=(.25, .13, .25), fogheight=.035, ambient=(.30, .28, .55), floor=(.020, .020, .040),
            moon=(.86, .36, .22), moonsize=.17, blocklight=2.2, stars=.8)
# Kristaldiep: no sky, coloured glow, violet haze.
CAVE = look(fog=.0055, fogcolour=(.060, .030, .115), floor=(.022, .020, .035), blocklight=2.3)


def tone(x):
    """ACES-like curve, linear in, sRGB out (0..1)."""
    x = np.maximum(x, 0)
    x = (x * (2.51 * x + .03)) / (x * (2.43 * x + .59) + .14)
    return np.clip(x, 0, 1) ** (1 / 2.2)


_vig = {}


def finish(acc, bloom=.16, exposure=1.0, vignette=.28, sat=1.12, flash=0.0, ca=0.0, grain=.010, seed=0):
    """Linear HDR frame to 8 bit."""
    h, w = acc.shape[:2]
    x = np.nan_to_num(acc) * exposure
    q = 4
    small = x[:h // q * q, :w // q * q].reshape(h // q, q, w // q, q, 3).mean(axis=(1, 3))
    hot = np.minimum(np.maximum(small - .55, 0), 6)
    s = h / 1080 if h < w else w / 1080
    b = np.stack([gaussian_filter(hot[..., c], 4 * s) * .6 + gaussian_filter(hot[..., c], 16 * s) * .9 for c in range(3)], 2)
    b = np.repeat(np.repeat(b, q, 0), q, 1)
    if b.shape != x.shape:
        b = np.pad(b, ((0, h - b.shape[0]), (0, w - b.shape[1]), (0, 0)), mode="edge")
    if h >= 700:
        b = np.stack([gaussian_filter(b[..., c], 1.6) for c in range(3)], 2)
    x = x + b * bloom * 3
    if ca > 0:
        n = max(1, int(ca * w / 1920))
        x[..., 0], x[..., 2] = np.roll(x[..., 0], n, 1), np.roll(x[..., 2], -n, 1)
    if (h, w) not in _vig:
        yy, xx = np.mgrid[0:h, 0:w]
        _vig[h, w] = (((xx / w - .5) * 2) ** 2 + ((yy / h - .5) * 2) ** 2)[..., None].astype(np.float32)
    y = tone(x)
    l = (y * (.3, .59, .11)).sum(2, keepdims=True)
    y = l + (y - l) * sat
    y = y * (1 - vignette * _vig[h, w] ** 1.2 * .5)
    if flash:
        y = y * (1 - flash) + flash
    if grain:
        y = y + np.random.default_rng(seed).normal(0, grain, (h, w, 1)).astype(np.float32)
    return (np.clip(y, 0, 1) * 255 + .5).astype(np.uint8)


def ease(t):
    t = min(max(t, 0), 1)
    return t * t * (3 - 2 * t)


def out3(t):
    t = min(max(t, 0), 1)
    return 1 - (1 - t) ** 3


def lerp(a, b, t):
    return np.asarray(a, float) * (1 - t) + np.asarray(b, float) * t


def spline(points, t):
    """Catmull-Rom through points, t 0..1."""
    p = np.asarray(points, float)
    n = len(p) - 1
    x = min(max(t, 0), .999999) * n
    i = int(x)
    f = x - i
    a, b, c, d = p[max(i - 1, 0)], p[i], p[i + 1], p[min(i + 2, n)]
    return .5 * (2 * b + (c - a) * f + (2 * a - 5 * b + 4 * c - d) * f * f + (3 * b - a - 3 * c + d) * f ** 3)


def rot(v, yaw):
    c, s = math.cos(yaw), math.sin(yaw)
    return np.array([v[0] * c + v[2] * s, v[1], -v[0] * s + v[2] * c])
