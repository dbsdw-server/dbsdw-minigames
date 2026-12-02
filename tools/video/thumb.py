"""YouTube thumbnail, 1280 x 720: red against blue, two streams of paintballs meet in front of the moon. thumb.py OUT.jpg

The balls are the game's own: the pack's paintball sprite, always facing the camera, tinted in the team colour.
"""
import math
import sys

import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter

import rt
import timeline as TL
import titles as T
from actors import ATLAS, BLUE, GUN, PACK, RED, Cast
from look import DUSK, finish

W, H, N = 1280, 720, 16
TEAM = (np.array(RED, np.float32), np.array(BLUE, np.float32))
A, D, C = TL.AXIS, TL.MOOND, TL.SKY
flat = np.array((D[0], 0, D[2])) / math.hypot(D[0], D[2])
up = np.array((0, 1.0, 0))
rng = np.random.default_rng(21)

g = DUSK.copy()
g[25] = .27
g[0:3] *= .30; g[3:6] *= .16; g[13:16] *= .12; g[12] *= .5; g[27] = 2.0; g[9:12] *= .25
g[16:19] = (.50, .48, .66)
MOON = TL.MOON * np.array((.235, .25, .33), np.float32)

# --- the players, three quarters towards the camera, guns on each other
c = Cast()
muzzle = []
for team, s, skin in ((0, -1, 0), (1, 1, 4)):
    p = C + A * s * 1.93 - flat * .10 - up * 1.40
    d = -A * s * .90 - flat * .44
    c.player(p, math.atan2(d[0], d[2]), team, skin, aim=(.60, .80)[team], lean=.06, pitch=(-.10, -.16)[team])
    b = np.array(c.B[len(c.B) - len(GUN)])                    # the barrel is the gun's first box: its far end is the muzzle
    muzzle.append((b[:3] - b[9:12] * b[14], -b[9:12]))
e = C - D * 3.9 - up * .10
f, r, u = rt.basis(e, C - up * .12)
k = math.tan(math.radians(62) / 2)
KX, KY = k, k * H / W


def at(x, y, z):
    """The point that shows at pixel x y, z blocks deep."""
    return e + z * (f + r * (2 * x / W - 1) * KX + u * (1 - 2 * y / H) * KY)


HIT = at(560, 268, 3.7)
g[32:39] = (*(HIT - flat * .9 - A * .5), *(TEAM[0] * 1.1 + .45), 6)
g[39:46] = (*(HIT - flat * .9 + A * .5), *(TEAM[1] * 1.1 + .45), 6)
G, B, F = c.arrays()
acc, out, zb = np.zeros((H, W, 3), np.float32), np.zeros((H, W, 3), np.float32), np.zeros((H, W), np.float32)
far = np.zeros((H, W), np.float32)
for i in range(N):
    rt.frame(out, zb, TL.WM, g, MOON, G, B, F, ATLAS, TL.E0, np.zeros((0, 8)), e, f, r, u, KX, KY, (.5 + i * .7548776662) % 1, (.5 + i * .5698402910) % 1, True, True)
    acc += np.minimum(out, 12) / N
    far += (zb > 30) / N


def proj(p):
    q = np.asarray(p, float) - e
    z = q @ f
    return (q @ r / z / KX + 1) / 2 * W, (1 - q @ u / z / KY) / 2 * H, z, H / 2 / z / KY          # x, y, depth, pixels per block


# --- the explosion between the moon and the players
hx, hy, _, _ = proj(HIT)
lay = np.zeros((H, W, 3), np.float32)
mask = T.splat(lay, hx / W, hy / H, .150, 31, 17)
cell, gh, gw = T.grid(lay)
yy, xx = np.mgrid[0:gh, 0:gw].astype(np.float32)
edge = (xx / gw - hx / W) + .10 * (yy / gh - hy / H) + (T.noise(gh, gw, 9, 5) - .5) * .13
base = np.full((H, W, 3), -1.0, np.float32)
T.compose(base, mask, np.where((edge < 0)[..., None], T.RED8, T.BLUE8), 4)
m = np.repeat(np.repeat(mask, cell, 0), cell, 1)[:H, :W, None].astype(np.float32) * far[..., None]
acc = acc * (1 - m) + (np.clip(base, 0, 255) / 255) ** 2.2 * 1.15 * m

# --- paint drops thrown out of the hit: square, pulled long in their direction
def quad(x, y, sx, sy, a, col, z, al=1.0):
    R = math.hypot(sx, sy) + 1
    x0, x1, y0, y1 = max(0, int(x - R)), min(W, int(x + R) + 1), max(0, int(y - R)), min(H, int(y + R) + 1)
    if x0 >= x1 or y0 >= y1:
        return
    Y, X = np.mgrid[y0:y1, x0:x1].astype(np.float32)
    X, Y = X + .5 - x, Y + .5 - y
    q, v = X * math.cos(a) + Y * math.sin(a), -X * math.sin(a) + Y * math.cos(a)
    c_ = np.clip(sx - np.abs(q) + .5, 0, 1) * np.clip(sy - np.abs(v) + .5, 0, 1) * (zb[y0:y1, x0:x1] > z) * al
    li = np.where(v < -sy * .25, 1.25, .88)[..., None]
    acc[y0:y1, x0:x1] = acc[y0:y1, x0:x1] * (1 - c_[..., None]) + col * li * c_[..., None]


for i in range(170):
    a = rng.uniform(-math.pi, math.pi)
    side = 0 if math.cos(a) * 1.0 + rng.normal(0, .16) < 0 else 1
    q = .55 + 2.0 * rng.random() ** 1.8
    p = HIT + (A * math.cos(a) * 1.25 + up * math.sin(a) * .95) * q - flat * rng.uniform(-.2, 1.3)
    x, y, z, s = proj(p)
    if not (0 <= x < W and 0 <= y < H) or far[int(y), int(x)] < .5:          # never over a player
        continue
    b = math.atan2(y - hy, x - hx)
    w = rng.uniform(.010, .030) * s * (1.25 - .3 * q)
    quad(x, y, w * rng.uniform(1.0, 2.4), w, b, TEAM[side] * 1.15, z)

# --- the paintballs
SPR = np.asarray(Image.open(PACK + "/textures/item/paintball.png").convert("RGBA"), np.float32) / 255
SRGB = SPR[..., :3] ** 2.2


def ball(p, v, team, size=.40, blur=0.0, trail=1.0):
    """v: direction it flies in. The trail is paint coming off it, then the sprite on top."""
    x, y, z, s = proj(p)
    col = TEAM[team]
    if trail:
        for i in range(26, 0, -1):
            q = np.asarray(p) - v * i * .030 * trail + rng.normal(0, .0016 * i, 3)
            X, Y, Z, S = proj(q)
            t = 1 - i / 27
            X0, Y0, _, _ = proj(q - v * .05)
            quad(X, Y, .060 * S * (.5 + t), size * .30 * S * t ** .8, math.atan2(Y - Y0, X - X0), col * (.75 + .45 * t), Z, .16 + .62 * t)
    n = size * s
    R = n / 2 + 2 + blur * 3
    x0, x1, y0, y1 = max(0, int(x - R)), min(W, int(x + R) + 1), max(0, int(y - R)), min(H, int(y + R) + 1)
    if x0 >= x1 or y0 >= y1:
        return
    a, rgb_ = np.zeros((y1 - y0, x1 - x0, 1), np.float32), np.zeros((y1 - y0, x1 - x0, 3), np.float32)
    for jy in (1 / 6, .5, 5 / 6):
        for jx in (1 / 6, .5, 5 / 6):
            V, U = np.mgrid[y0:y1, x0:x1].astype(np.float32)
            U, V = ((U + jx - x) / n + .5) * 16, ((V + jy - y) / n + .5) * 16
            ok = (U >= 0) & (U < 16) & (V >= 0) & (V < 16)
            t = SPR[np.clip(V, 0, 15).astype(int), np.clip(U, 0, 15).astype(int)], SRGB[np.clip(V, 0, 15).astype(int), np.clip(U, 0, 15).astype(int)]
            h = (ok & (t[0][..., 3] > .4)).astype(np.float32)[..., None] / 9
            a += h
            # lit like the rest of the scene: moonlight from behind above, its own paint colour, a wet spark
            sh = 1.30 - .42 * np.clip(V / 16, 0, 1)[..., None]
            rgb_ += t[1] * col * 1.45 * sh * h
            sp = (np.hypot(U - 5.5, V - 5.0) < 1.15).astype(np.float32)[..., None]
            rgb_ += sp * .95 * h
    if blur:
        a = gaussian_filter(a, (blur, blur, 0)); rgb_ = gaussian_filter(rgb_, (blur, blur, 0))
    vis = (zb[y0:y1, x0:x1, None] > z)
    acc[y0:y1, x0:x1] = acc[y0:y1, x0:x1] * (1 - a * vis) + rgb_ * vis


todo = []
for team, (M, aim) in enumerate(muzzle):                       # one ball each, just out of the barrel
    way = (HIT - M) / np.linalg.norm(HIT - M)
    todo.append((M + way * .30, way, team, .30, 0, .42))
for team, x, y, z_, n in ((0, 455, 478, 2.1, .30), (1, 690, 470, 2.7, .30)):      # two that missed and come at you
    p = at(x, y, z_)
    todo.append((p, (p - HIT) / np.linalg.norm(p - HIT), team, n, 0, 1.15))
for t in sorted(todo, key=lambda t: -((t[0] - e) @ f)):
    ball(*t)

img = finish(acc, grain=0, vignette=.40, sat=1.22, bloom=.09).astype(np.float32)
D_ = lambda s, y, p, t, cx, **kw: T.text(img, s, y, p * H / 1080, t, cx=cx, fit=1.0, depth=11, **kw)
T.row(img, [("PAINTBALL", 9, dict(side=T.RED8 * .72)), ("FIGHT", 9, dict(side=T.BLUE8 * .72))], .875, 21, 5, D_)
T.text(img, "DBSDW.COM", .095, 11, 9, T.GOLD, np.array((110, 60, 10)), depth=9)
Image.fromarray(np.clip(img, 0, 255).astype(np.uint8)).save(sys.argv[1], quality=95, subsampling=0)
