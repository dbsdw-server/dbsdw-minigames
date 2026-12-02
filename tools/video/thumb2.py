"""YouTube thumbnail, 1280 x 720: the split second before the paintball hits. One big face, one ball, two words. thumb2.py OUT.jpg"""
import math
import os
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont
from scipy.ndimage import gaussian_filter

import actors
import rt
import timeline as TL
from actors import ATLAS, BLUE, GUN, PACK, RED, Cast
from look import DUSK, finish

W, H, N = 1280, 720, 16
FONT = os.path.expanduser("~/.cache/dbsdw-video/fonts/Anton-Regular.ttf")
RED_, BLUE_ = np.array(RED, np.float32), np.array(BLUE, np.float32)
rng = np.random.default_rng(4)

# --- a skin at four times the detail, with a shocked face (the face is 32 x 32 at 32, 32)
sk = np.repeat(np.repeat(ATLAS[1][:64, :64], 4, 0), 4, 1).copy()
L = lambda *c: np.array([*((np.array(c) / 255) ** 2.2), 1], np.float32)
WHT, INK, BROW, MOUTH, TONGUE, TEETH, SKIN, IRIS = L(255, 255, 255), L(24, 18, 22), L(58, 34, 18), L(70, 14, 20), L(226, 92, 98), L(250, 250, 245), L(198, 143, 114), L(70, 70, 200)


def px(x, y, w, h, c):
    sk[32 + y:32 + y + h, 32 + x:32 + x + w] = c


px(0, 8, 32, 24, SKIN)
sk[32 + 8:64, 32:64] *= (1 + .05 * rng.normal(0, 1, (6, 8, 1))).repeat(4, 0).repeat(4, 1)[:24]          # skin texture in the original's blocks
sk[..., 3] = np.maximum(sk[..., 3], 0)
for x in (3, 19):
    px(x, 11, 10, 9, INK); px(x + 1, 12, 8, 7, WHT)          # wide open eyes
for x in (6, 21):                                            # tiny pupils, both on the ball (screen left = the face's right)
    px(x - 1, 14, 4, 4, IRIS); px(x, 15, 2, 2, INK)
px(2, 6, 11, 3, BROW); px(19, 6, 11, 3, BROW)                # raised eyebrows
px(13, 20, 6, 2, L(160, 106, 82))                            # nose shadow
px(9, 23, 14, 9, INK); px(10, 24, 12, 7, MOUTH); px(11, 24, 10, 2, TEETH); px(12, 28, 8, 3, TONGUE)
layer = sk[None].astype(np.float32)
AT = np.concatenate([ATLAS, layer])
HD = len(ATLAS)

# --- camera in the forest, the moon behind the trees
CAM = TL.M.snap((104, 13.0, 33), 1.6)
AIM = CAM + np.array((.94, .10, .12))
f, r, u = rt.basis(CAM, AIM, -.05)
k = math.tan(math.radians(46) / 2)
KX, KY = k, k * H / W


def at(x, y, z):
    return CAM + z * (f + r * (2 * x / W - 1) * KX + u * (1 - 2 * y / H) * KY)


def proj(p):
    q = np.asarray(p, float) - CAM
    z = q @ f
    return (q @ r / z / KX + 1) / 2 * W, (1 - q @ u / z / KY) / 2 * H, z, H / 2 / z / KY


c = Cast()
head = at(930, 345, 1.62)
d = -f * math.cos(.42) - r * math.sin(.42)
pos = head - np.array((0, 28 * actors.PX, 0))
c.player(pos, math.atan2(d[0], d[2]), 0, 0, aim=.0, lean=-.05, pitch=-.03)
for i, F_ in enumerate(c.F):          # swap every skin part to the detailed layer
    if F_[0, 4] == 1:
        F_[:, :4] *= 4
        F_[:, 4] = HD

BALL = at(520, 415, 1.45)
day = DUSK.copy()
day[0:3] *= .35; day[3:6] *= .40; day[12] *= 1.6; day[13:16] *= .55; day[9:12] *= .25; day[16:19] *= .75
hero = day.copy()
hero[9:12] = 0; hero[16:19] = (.56, .54, .58); hero[19:22] = (.10, .10, .12); hero[12] = 0
hero[32:39] = (*(head - f * .55 - r * .75 - np.array((0, .1, 0))), *(BLUE_ * .85 + .02), 3.0)          # the ball's blue on the face
hero[39:46] = (*(head + f * .35 + r * .75 + np.array((0, .45, 0))), 3.4, 1.7, .6, 2.6)                  # warm rim from behind
none = Cast().arrays()
bg, fg, cov = (np.zeros((H, W, n), np.float32) for n in (3, 3, 1))
out, zb = np.zeros((H, W, 3), np.float32), np.zeros((H, W), np.float32)
Z9, Z8 = TL.E0, np.zeros((0, 8))
for i in range(N):
    j = ((.5 + i * .7548776662) % 1, (.5 + i * .5698402910) % 1)
    rt.frame(out, zb, TL.WM, day, TL.MOON * .5, *none, AT, Z9, Z8, CAM, f, r, u, KX, KY, *j, True, True)
    bg += np.minimum(out, 4) / N
    G, B, F = c.arrays()
    rt.frame(out, zb, TL.WM, hero, TL.MOON, G, B, F, AT, Z9, Z8, CAM, f, r, u, KX, KY, *j, False, False)
    m = (zb < 3.2)[..., None].astype(np.float32)
    fg += np.minimum(out, 6) * m / N
    cov += m / N
bg = np.stack([gaussian_filter(bg[..., q], 9) for q in range(3)], 2)
x_ = (np.arange(W) / W)[None, :, None]
bg *= .55 + .55 * x_                      # darker behind the words
glow = gaussian_filter(cov[..., 0], 26)[..., None] * np.array((.55, .35, .85), np.float32) * .45
acc = (bg + glow) * (1 - cov) + fg

# --- the paintball: the pack's sprite, with paint streaming off it
def quad(x, y, sx, sy, a, col, al=1.0):
    R = math.hypot(sx, sy) + 1
    x0, x1, y0, y1 = max(0, int(x - R)), min(W, int(x + R) + 1), max(0, int(y - R)), min(H, int(y + R) + 1)
    if x0 >= x1 or y0 >= y1:
        return
    Y, X = np.mgrid[y0:y1, x0:x1].astype(np.float32)
    X, Y = X + .5 - x, Y + .5 - y
    q, v = X * math.cos(a) + Y * math.sin(a), -X * math.sin(a) + Y * math.cos(a)
    c_ = np.clip(sx - np.abs(q) + .5, 0, 1) * np.clip(sy - np.abs(v) + .5, 0, 1) * al
    li = np.where(v < -sy * .25, 1.3, .9)[..., None]
    acc[y0:y1, x0:x1] = acc[y0:y1, x0:x1] * (1 - c_[..., None]) + col * li * c_[..., None]


SPR = np.asarray(Image.open(PACK + "/textures/item/paintball.png").convert("RGBA"), np.float32) / 255
bx, by, n = 478.0, 500.0, 224.0
a0 = math.atan2(345 - by, 930 - bx)                  # it flies at the face
dx, dy = math.cos(a0), math.sin(a0)
for i in range(46, 0, -1):
    t = 1 - i / 47
    w = n * .36 * t ** .7
    quad(bx - dx * i * 13 + rng.normal(0, 2), by - dy * i * 13 + i * i * .035, 14, w, a0, BLUE_ * (.8 + .5 * t), .10 + .55 * t)
for i in range(64):
    q = rng.uniform(.2, 3.0)
    s = rng.uniform(4, 15) * (1.2 - .25 * q)
    quad(bx - dx * n * q + rng.normal(0, 34 + 10 * q), by - dy * n * q + rng.normal(0, 34 + 10 * q) + 10 * q, s * 1.5, s, a0 + rng.normal(0, .2), BLUE_ * 1.25)
x0, x1, y0, y1 = int(bx - n / 2) - 1, int(bx + n / 2) + 2, int(by - n / 2) - 1, int(by + n / 2) + 2
a, col = np.zeros((y1 - y0, x1 - x0, 1), np.float32), np.zeros((y1 - y0, x1 - x0, 3), np.float32)
for jy in (1 / 6, .5, 5 / 6):
    for jx in (1 / 6, .5, 5 / 6):
        V, U = np.mgrid[y0:y1, x0:x1].astype(np.float32)
        U, V = ((U + jx - bx) / n + .5) * 16, ((V + jy - by) / n + .5) * 16
        ok = (U >= 0) & (U < 16) & (V >= 0) & (V < 16)
        t = SPR[np.clip(V, 0, 15).astype(int), np.clip(U, 0, 15).astype(int)]
        h = (ok & (t[..., 3] > .4)).astype(np.float32)[..., None] / 9
        a += h
        col += t[..., :3] ** 2.2 * BLUE_ * 1.6 * (1.35 - .5 * np.clip(V / 16, 0, 1)[..., None]) * h
        col += ((np.abs(U - 5.5) < 1) & (np.abs(V - 5.5) < 1)).astype(np.float32)[..., None] * .9 * h
acc[y0:y1, x0:x1] = acc[y0:y1, x0:x1] * (1 - a) + col

img = Image.fromarray(finish(acc, grain=0, vignette=.45, sat=1.25, bloom=.05))


# --- words
def words(s, size, x, y, fill, tilt, stroke=12, shadow=12):
    fnt = ImageFont.truetype(FONT, size)
    l, t, r_, b = fnt.getbbox(s, stroke_width=stroke)
    p = 40
    lay = Image.new("RGBA", (r_ - l + 2 * p, b - t + 2 * p))
    sh = Image.new("RGBA", lay.size)
    ImageDraw.Draw(sh).text((p - l, p - t + shadow), s, font=fnt, fill=(0, 0, 0, 200), stroke_width=stroke, stroke_fill=(0, 0, 0, 200))
    lay.alpha_composite(sh.filter(ImageFilter.GaussianBlur(5)))
    ImageDraw.Draw(lay).text((p - l, p - t), s, font=fnt, fill=fill, stroke_width=stroke, stroke_fill=(14, 10, 26))
    lay = lay.rotate(tilt, Image.BICUBIC, expand=True)
    img.paste(lay, (x - p, y - p), lay)
    return lay.size


words("PAINTBALL", 164, 30, 8, (255, 255, 255), 2.5)
words("FIGHT", 200, 30, 152, (255, 214, 10), 2.5)
words("DBSDW.COM", 66, 34, 612, (255, 255, 255), 0, 8, 6)
img.save(sys.argv[1], quality=95, subsampling=0)
