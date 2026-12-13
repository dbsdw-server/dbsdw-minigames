"""The launch video, shot by shot. 150 BPM at 30 fps: a beat is exactly 12 frames, a bar 48.

Story: the exams turned the world grey. One paintball ends that. Colour runs through both new maps, the teams meet, and the
last two balls collide into the title.
"""
import math

import numpy as np

import rt
import titles as T
from actors import BLUE, RED, TEAM, Cast, ry
from look import CAVE, DUSK, ease, lerp, look, out3, rot, spline
from space import Space, along

FPS, BAR, BEAT = 30, 1.6, 0.4
TALL = False          # set by render.py --tall: reframes the shots that need width
GOLDL, PURPL, WHT = (1.0, .55, .08), (.45, .08, 1.0), (1, 1, 1)
MOON = rt.moon_texture()
_, WM = rt.load_cached("maanwoud", True)
_, WK = rt.load_cached("kristaldiep", False)
M, K = Space("maanwoud", WM), Space("kristaldiep", WK, 1)
E0 = np.zeros((0, 9))


class S:
    """State of one instant."""

    def __init__(self, space, K_, e, t, fov=75, roll=0.0, cast=None, splats=None, waves=None, dots=None, **post):
        self.space, self.K, self.e, self.t = space, K_.copy(), np.asarray(e, float), np.asarray(t, float)
        self.fov, self.roll, self.cast = fov, roll, cast or Cast()
        self.splats = np.array(splats, float).reshape(-1, 9) if splats is not None and len(splats) else E0
        self.waves = np.array(waves, float).reshape(-1, 8) if waves is not None and len(waves) else np.zeros((0, 8))
        self.dots = np.array(dots, float).reshape(-1, 9) if dots is not None and len(dots) else E0
        self.post = post

    def lamp(self, i, p, c, power=6.0, reach=14.0):
        self.K[32 + 7 * i:39 + 7 * i] = (*p, *(np.array(c) * power + power * .04), reach)
        return self


# --------------------------------------------------------------------------- paint in the air


def ball(p, team, r=.14, em=.9):
    return [(*p, r, *(TEAM[team] if isinstance(team, int) else team), em, 1)]


def burst(p, dt, n, col, seed, speed=7.0, life=.9, size=.075, g=16.0, up=2.0):
    if dt <= 0 or dt > life:
        return []
    r = np.random.default_rng(seed)
    v = r.normal(0, 1, (n, 3))
    v *= (r.uniform(.25, 1, (n, 1)) * speed) / np.linalg.norm(v, axis=1, keepdims=True)
    v[:, 1] += up
    dr = (1 - np.exp(-2.2 * dt)) / 2.2
    q = np.asarray(p) + v * dr
    q[:, 1] -= .5 * g * dt * dt * .8
    s = size * r.uniform(.4, 1.5, n) * min(1, (life - dt) / life * 1.8)
    cs = col if isinstance(col, list) else [col]
    return [(*q[i], s[i], *cs[i % len(cs)], .35, 0) for i in range(n)]


def trail(f, t, col, n=26, dt=.012, size=.10):
    """Drops left behind by something that moves along f(time)."""
    o = []
    for i in range(1, n):
        p = np.asarray(f(t - i * dt))
        a = np.sin(np.array((i * 12.9, i * 7.7, i * 3.1)) + int(t / dt) * 1.7) * .012 * i
        o.append((*(p + a - np.array((0, .0008 * i * i, 0))), size * (1 - i / n) * (.7 + .5 * math.sin(i * 5.3)), *col, .6, 0))
    return o


class Volley:
    """Shots with their balls, hits, splats and bursts."""

    def __init__(self, space, speed=46.0):
        self.space, self.speed, self.s = space, speed, []

    def add(self, t, a, b, team, through=True, size=None):
        a, b = np.asarray(a, float), np.asarray(b, float)
        if through:
            p, d, ok = self.space.hit(a, b)
        else:
            p, d, ok = b, float(np.linalg.norm(b - a)), False
        self.s.append((t, a, p, t + d / self.speed, team, ok, size or .55 + .5 * abs(math.sin(t * 37 + a[0]))))

    def at(self, t):
        dots, sp = [], []
        for i, (t0, a, b, t1, team, ok, size) in enumerate(self.s):
            if t0 <= t < t1:
                f = lambda q: a + (b - a) * max(0, (q - t0) / (t1 - t0)) + np.array((0, .5 * math.sin(min(1, max(0, (q - t0) / (t1 - t0))) * math.pi), 0))
                dots += ball(f(t), team, .13) + trail(f, t, TEAM[team], 9, .006, .07)
            if t0 <= t < t0 + .12:
                dots += burst(a, t - t0 + .01, 10, TEAM[team], i, 5, .12, .05)
            if t >= t1:
                dots += burst(b, t - t1, 26, TEAM[team], i + 99, 6, .7, .075)
                if ok:
                    sp.append((*b, size * out3((t - t1) / .16) + .001, *TEAM[team], i * 3.7, .18))
        return dots, sp

    def times(self):
        return [(s[0], "shot", s[4]) for s in self.s] + [(s[3], "splat", s[4]) for s in self.s]


def floor(space, x, z, y=24):
    return np.array((x, space.ground(x, z, y), z), float)


class Runner:
    """A player running over the ground from a to b."""

    def __init__(self, space, a, b, y=20):
        from scipy.ndimage import gaussian_filter1d
        n = 80
        q = [lerp(a, b, i / (n - 1)) for i in range(n)]
        self.p = np.array([(x, space.ground(x, z, y), z) for x, z in q])
        self.p[:, 1] = gaussian_filter1d(self.p[:, 1], 1.6, mode="nearest")
        self.len = math.dist(a, b)
        self.yaw = math.atan2(b[0] - a[0], b[1] - a[1])

    def at(self, s):
        return along(self.p, s)


def yaw_to(a, b):
    return math.atan2(b[0] - a[0], b[2] - a[2])


def shake(t, a):
    return np.array((math.sin(t * 61) + math.sin(t * 37 + 1), math.sin(t * 53 + 2) + math.sin(t * 31), math.sin(t * 47 + 4))) * a * .5


def pulse(t, every=BEAT, k=9.0):
    return math.exp(-(t % every) * k)


# --------------------------------------------------------------------------- shots. t is the time inside the shot

GREY = DUSK.copy()
GREY[30], GREY[31] = .04, .06
GREY[0:3] *= 2.2

HERO = floor(M, 119.5, 101.5, 20)
HYAW = 0.0
HEYE = HERO + np.array((0, 1.5, 0))


def hook(t):
    """Grey world, one red gun, pointed at you."""
    c = Cast()
    fire = 1.5 * BAR
    k = ease(t / (2 * BAR))
    cam = HERO + lerp((.9, 1.75, 6.4), (-.05, 1.36, 2.5), k)
    rec = max(0, t - fire)
    muzzle = c.player(HERO, 0.0, 0, 0, aim=1.0, pitch=-.02 - .25 * math.exp(-rec * 9) * (rec > 0), swing=0, walk=0)
    d = []
    if t >= fire:
        q = (t - fire) / (2 * BAR - fire)
        p = lerp(muzzle, cam + (HERO - cam) * .02, q ** 1.25)
        d += ball(p, 0, .135, .35) + burst(muzzle, (t - fire) * .35, 90, RED, 5, 3, .5, .012, 2)
    s = S(M, GREY, cam, HERO + np.array((0, 1.50, 0)), lerp(62, 50, k), .03 * math.sin(t), c, dots=d)
    s.post = dict(vignette=.5, exposure=.95)
    return s


AER = (66, 66, 52), (88, 70, 30), (124, 72, 24), (160, 64, 44)
CENTRE = np.array((119.5, 19, 89.5))


def aerial(t):
    """From above: still grey. On the drop the colour runs out of the temple."""
    n = 3.6 * BAR
    drop = 1.6 * BAR
    e = spline(AER, ease(t / n * .9 + .03))
    q = max(0, t - drop)
    r = 0 if t < drop else 4 + 34 * q + 13 * q * q
    g = GREY.copy()
    a = ease(q / 2.2)
    g[30] = .04 + .96 * a
    g[0:3] = GREY[0:3] * (1 - a) + DUSK[0:3] * a
    col = lerp(RED, BLUE, .5 + .5 * math.sin(q * 5))
    d = burst(CENTRE + (0, 6, 0), q * .55, 500, [RED, BLUE, GOLDL], 11, 34, 1.3, .42, 14, 12)
    s = S(M, g, e + shake(t, .22 * math.exp(-q * 4) * (q > 0)), CENTRE + (0, 2, 0), 72 - 6 * math.exp(-q * 5) * (q > 0), 0, waves=[(*CENTRE, r, *col, 1.0)], dots=d)
    s.post = dict(flash=.55 * math.exp(-q * 12) if q > 0 else 0, ca=8 * math.exp(-q * 5) if q > 0 else 0)
    return s


def chase(space, path, lookk, dur, v0=0.0, v1=1.0, lag=5.5, fov=92, power=5.0, rad=.55, lift=.45):
    L = len(path) / 2

    def f(t):
        s = v0 + (v1 - v0) * (t / dur)

        def b(i):
            def g(q):
                u = v0 + (v1 - v0) * (q / dur)
                a, n = along(path, u + (lag + 1.2) / L), along(path, u + (lag + 2.2) / L)
                f_, r_, u_ = rt.basis(a, n + 1e-4)
                w = q * 7 + i * math.pi
                return a + r_ * math.cos(w) * rad + u_ * math.sin(w) * rad
            return g
        e = along(path, s) + np.array((0, lift, 0)) * min(1, space.clear(along(path, s)) / 2)
        l = along(path, s + (lag + 2) / L)
        h0, h1 = along(path, s + 2 / L), along(path, s + 10 / L)
        a0, a1 = yaw_to(e, h0), yaw_to(e, h1)
        roll = -.45 * math.sin(a1 - a0)
        d = []
        for i, c in ((0, RED), (1, BLUE)):
            d += ball(b(i)(t), i, .17, 1.2) + trail(b(i), t, c, 40, .010, .11)
        # drops right in front of the lens shrink away instead of blocking the view
        d = [(*x[:3], x[3] * (1 if x[8] else min(1, max(0, (math.dist(x[:3], e) - 2.2) / 2.2))), *x[4:]) for x in d]
        st = S(space, lookk, e, l, fov, roll, dots=d)
        st.lamp(0, b(0)(t), RED, power).lamp(1, b(1)(t), BLUE, power)
        return st
    return f


CANOPY = M.path([(40, 24, 30), (75, 25.5, 50), (90, 24, 74), (104, 24, 100), (120, 24, 108), (150, 24, 118)], 1.6)
canopy = chase(M, CANOPY, DUSK, 2 * BAR, 0, .86)


def orbit(space, kk, centre, r0, r1, a0, a1, h0, h1, dur, fov=70, room=1.4, tilt=0.0, dots=None):
    path = np.array([space.snap(np.asarray(centre) + (math.sin(a) * r, h, math.cos(a) * r), room)
                     for a, r, h in ((a0 + (a1 - a0) * i / 12, r0 + (r1 - r0) * i / 12, h0 + (h1 - h0) * i / 12) for i in range(13))])
    from scipy.ndimage import gaussian_filter1d
    path = gaussian_filter1d(path, 1.6, axis=0, mode="nearest")

    def f(t):
        k = .12 * t / dur + .88 * out3(t / dur) * .55 + .45 * .88 * t / dur
        return S(space, kk, spline(path, k), np.asarray(centre, float), fov, tilt * (1 - 2 * t / dur), dots=dots(t) if dots else None)
    return f


tower = orbit(M, DUSK, (48, 28, 92), 31, 22, -3.0, -1.9, 2, 12, BAR, 70, 1.8, -.05)

CRYPT = M.path([(62, 13, 84), (76, 12.5, 89.5), (88, 9, 89.5), (98, 6, 89.5), (112, 6, 89), (126, 6, 89.5), (142, 6, 90)], 1.2, 2.5)
_crypt = chase(M, CRYPT, DUSK, 2 * BAR, 0, .84, 4.2, 96, 4.5, .32, .1)


def crypt(t):
    s = _crypt(t)
    k = ease((t - .25 * BAR) / BAR)
    s.K[26] *= 1 - .75 * k
    s.K[19:22] *= 1 - .7 * k
    s.post = dict(exposure=1 - ease((t - 1.75 * BAR) / (.25 * BAR)))
    return s


CAVEPATH = K.path([(84, 25, 76), (92, 27, 80), (104, 28, 84), (112, 29, 98), (126, 28, 108)], 1.8, 5)


def cavern(t):
    """Darkness. Every beat switches on more light."""
    n = 2 * BAR
    s = S(K, CAVE, along(CAVEPATH, .02 + .40 * ease(t / n)), lerp((122, 20, 92), (121, 17, 89), t / n), 88, .04 * math.sin(t))
    b = [0, 0, .10, .10, .34, .34, .6, .6, 1.0]
    q = t / BEAT
    i = min(int(q), 8)
    lv = (0, .07, .16, .34, 1.0, 1.0, 1.0, 1.0, 1.0)[i]
    fl = math.exp(-(q - i) * 5) if 1 <= i <= 4 else 0
    s.K[26] *= lv * (1 + .9 * fl)
    s.K[19:22] *= lv
    s.K[13:16] *= lv
    s.post = dict(bloom=.16 + .25 * fl * (i == 4), flash=.35 * fl * (i == 4), ca=6 * fl * (i == 4))
    if i >= 1:
        p = along(CAVEPATH, min(1, .16 + .5 * ease(t / n)))
    return s




def dolly(space, kk, e0, t0, e1, t1, dur, fov=80, tilt=0.0, room=1.2):
    e0, e1 = space.snap(e0, room), space.snap(e1, room)

    def f(t):
        k = .55 * t / dur + .45 * out3(t / dur)
        return S(space, kk, lerp(e0, e1, k), lerp(t0, t1, k), fov, tilt * (1 - 2 * t / dur))
    return f


_rg = np.random.default_rng(3)
_hv = M.view(np.array((56, 11, 152)) + _rg.uniform((-10, -3, -10), (10, 5, 10), (60, 3)), (56, 8, 152), (9, 20), (1, 16), room=1.8)
_hd = (np.array((56, 11, 152)) - _hv) / np.linalg.norm(np.array((56, 11, 152)) - _hv)
hollow = dolly(M, DUSK, _hv, (56, 12, 152), _hv + _hd * 1.2 + np.array((-_hd[2], 0, _hd[0])) * 3.4, (56, 11, 152), BAR, 84, .06)
geode = dolly(K, CAVE, (42.5, 15.5, 137), (62, 16, 143), (50, 15.0, 138.5), (64, 17, 139), BAR, 84, .06)
lush = dolly(K, CAVE, (48.5, 19.5, 33), (66, 17, 43), (50.5, 22.5, 30.5), (68, 18, 41), BAR, 84, -.06)
mine = dolly(K, CAVE, (42, 15, 90), (56, 17, 92), (45, 20.5, 96.5), (57, 17, 88), BAR, 86, .05)
SPIRE = K.path([(80, 25, 73), (92, 26, 82), (106, 26, 96), (120, 27, 108), (138, 26, 104), (150, 25, 92)], 1.5, 4)
spire = chase(K, SPIRE, CAVE, BAR, .02, .70, 5.0, 94, 5.0)


def squad(space, kk, team, lanes, d, dur, cam, seed, speed=6.2, top=18, light=1.0):
    """A team running at the camera, which backs off just above the ground. lanes: (start, end) pairs of x z."""
    runs = [Runner(space, a, b, top) for a, b in lanes]

    def f(t):
        c = Cast()
        sh = []
        for i, r in enumerate(runs):
            s = min(.98, (t * speed) / r.len + .02)
            p = r.at(s)
            up = .25 + .75 * (i % 3 == 0)
            m = c.player(p, r.yaw, team, i * 2 + seed, walk=t * 11 + i * 1.7, swing=1, aim=up * .9, lean=.14)
            k = (t + i * .13) % .52
            if i % 3 == 0:
                q = m + rot((0, .02, 1), r.yaw) * k * 42
                sh += ball(q, team, .13) if k < .5 else []
                sh += burst(m, k + .01, 8, TEAM[team], i, 4, .12, .05)
        e, l = cam(t / dur)
        return S(space, kk, e + shake(t, .05), l, 74, .03 * math.sin(t * 3), c, dots=sh, exposure=light)
    return f


def red_cam(k):
    x = 102.5 + 9.5 * k
    y = M.ground(x, 33.5, 18) + .75
    return np.array((x, max(y, M.ground(x - 1, 33.5, 18) + .75), 33.5)), np.array((x - 10, y + 1.0, 33.0))


redsquad = squad(M, DUSK, 0, [((90 + 2.3 * (i % 3) + (i % 2), 27.5 + 1.7 * i), (116 + 2 * (i % 3), 28.5 + 1.45 * i)) for i in range(8)], None, BAR, red_cam, 0)


BL = [((90.5 + 1.1 * i, 78 + 2.2 * (i % 3)), (90.5 + 1.1 * i, 108 + 2.0 * (i % 3))) for i in range(8)]
_bt = [floor(K, lerp(p, q, k)[0], lerp(p, q, k)[1], 13) + (0, 1.2, 0) for p, q in BL for k in (.12, .28, .42)]
_bv = K.view(_bt, (94, 11, 89), (7, 17), (.8, 3.2), (-1.1, 1.1), 1.0)


def blue_cam(k):
    d = np.array((94.3, 12.4, 87.0)) - _bv
    return _bv + d * .04 * k, lerp((94.3, 12.2, 86), (94.3, 12.4, 91), k)


bluesquad = squad(K, CAVE, 1, BL, None, BAR, blue_cam, 3, top=13, light=2.1)

# First person in the temple: you are red.
FP0, FP1 = floor(M, 119.5, 112.5, 18), floor(M, 119.5, 107.5, 18)
FOES = [floor(M, x, z, 17) for x, z in ((116.5, 100.0), (122.6, 100.5), (119.6, 98.0), (126.0, 103.0), (113.2, 103.5))]
FPV = Volley(M, 48)
HITS = []


def fp_eye(t):
    e = lerp(FP0, FP1, t / (2 * BAR)) + np.array((.35 * math.sin(t * 2.1), 1.62 + .05 * abs(math.sin(t * 8)), 0))
    return e


def fp_aim(t):
    pts = [FOES[4] + (0, 1.2, 0), FOES[0] + (0, 1.3, 0), FOES[2] + (0, 1.3, 0), FOES[1] + (0, 1.3, 0), FOES[3] + (0, 1.2, 0)]
    return spline(pts, ease(t / (2 * BAR) * 1.02))


for _i in range(32):
    _t = _i * BEAT / 4
    if _i % 8 in (6, 7):
        continue
    _e, _a = fp_eye(_t), fp_aim(_t)
    _f, _r, _u = rt.basis(_e, _a)
    _m = _e + _f * 2.0 + _r * .42 - _u * .34
    _tg = _a + np.array((math.sin(_i * 2.4) * .8, math.cos(_i * 1.9) * .6, 0))
    _best = min(range(5), key=lambda j: np.linalg.norm(np.cross(_tg - _e, FOES[j] + (0, 1.1, 0) - _e)) / np.linalg.norm(_tg - _e))
    if _i in (5, 12, 18, 27):
        _p = FOES[_best] + (0, 1.15, 0)
        FPV.add(_t, _m, _p, 0, through=False)
        HITS.append((FPV.s[-1][3], _best))
    else:
        FPV.add(_t, _m, _tg, 0)
for _i in range(12):
    _t = .25 + _i * .24
    _j = _i % 5
    FPV.add(_t, FOES[_j] + (.2, 1.3, .6), fp_eye(_t + .3) + (1.2 * math.sin(_i * 4), .5 * math.cos(_i * 3), 2), 1)


def firstperson(t):
    c = Cast()
    e, a = fp_eye(t), fp_aim(t)
    for j, p in enumerate(FOES):
        out = [h for h, k in HITS if k == j and t > h]
        fall = out3((t - min(out)) / .45) if out else 0
        x = p + np.array((.9 * math.sin(t * 2.3 + j * 2), 0, .0)) * (not out)
        c.player((x[0], p[1], x[2]), yaw_to(p, e), 1, j * 2 + 1, walk=t * 9 + j, swing=.8 * (not out), aim=1 - fall, fall=-fall)
    f, r, u = rt.basis(e, a)
    k = t % (BEAT / 4) if int(t / (BEAT / 4)) % 8 not in (6, 7) else .2
    kick = math.exp(-k * 30)
    pos = e + f * (1.10 - .08 * kick) + r * (.30 if TALL else .66) - u * (.74 - .012 * math.sin(t * 8))
    Rg = np.stack([r, u, -f], 1) @ ry(.06)
    c.gun(pos, Rg, .78, 0)
    d, sp = FPV.at(t)
    s = S(M, DUSK, e, a, 74 + 1.5 * kick, .02 * math.sin(t * 2), c, splats=sp, dots=d)
    s.post = dict(ca=2 * kick)
    s.hits = [h for h, _ in HITS]
    return s


# Side view of the whole fight, on the open meadow.
CFV = Volley(M, 40)
CR = [floor(M, 109.5 + 2.2 * (i % 2), 25 + 2.3 * i, 17) for i in range(8)]
CB = [floor(M, 129.5 - 2.2 * (i % 2), 25 + 2.3 * i, 17) for i in range(8)]
_rng = np.random.default_rng(4)
for _i in range(70):
    _t = _i * .045
    _a, _b = int(_rng.integers(8)), int(_rng.integers(8))
    _j = _rng.normal(0, 1.1, 3)
    if _i % 2:
        CFV.add(_t, CR[_a] + (.8, 1.2, 0), CB[_b] + (0, 1.2, 0) + _j, 0)
    else:
        CFV.add(_t, CB[_a] + (-.8, 1.2, 0), CR[_b] + (0, 1.2, 0) + _j, 1)
_cv = M.view([p + (0, 1.2, 0) for p in CR + CB], (119.5, 10, 33), (13, 24), (2, 9), (-.55, .55), 1.5)
_cs = np.array((-(33 - _cv[2]), 0, 119.5 - _cv[0])) / math.hypot(33 - _cv[2], 119.5 - _cv[0])


def crossfire(t):
    c = Cast()
    for i in range(8):
        for p, q, tm in ((CR[i], CB[i], 0), (CB[i], CR[i], 1)):
            z = 1.1 * math.sin(t * 2.0 + i * 1.3 + tm)
            c.player(p + (0, 0, z), yaw_to(p, q), tm, i * 2 + tm, walk=t * 9 + i, swing=.8, aim=1, lean=.08)
    d, sp = CFV.at(t)
    k = t / (2 * BAR)
    e = _cv + _cs * (2.4 * k - 1.2) * min(1, M.clear(_cv) / 2)
    return S(M, DUSK, e + shake(t, .06), lerp((111.5, 11.3, 33), (128, 11.3, 33), ease(k)) if TALL else lerp((118.5, 11.3, 33), (120.5, 11.3, 33), k), 86, .05 - .1 * k, c, splats=sp, dots=d)


MOOND = DUSK[22:25]
SKY = np.array((119.5, 36.0, 89.5))
AXIS = np.array((-MOOND[2], 0, MOOND[0])) / math.hypot(MOOND[0], MOOND[2])


def standoff(t):
    """Silence. Two balls in front of the moon."""
    n = 2 * BAR
    k = t / n
    gap = 2.9 * (1 - k) ** 1.1 + .20
    g = DUSK.copy()
    g[25] = .20
    g[9:12] *= .3; g[16:19] *= .5; g[0:3] *= .6; g[3:6] *= .45; g[13:16] *= .4; g[27] = 1.6
    e = SKY - MOOND * lerp(8.5, 5.2, ease(k)) * (1.75 if TALL else 1) + AXIS * lerp(1.2, 0, ease(k))
    p, q = SKY - AXIS * gap, SKY + AXIS * gap
    d = ball(p, 0, .24, .35) + ball(q, 1, .24, .35)
    for i in range(1, 60):
        w = (np.array((0, 1.0, 0)) * math.sin(i * 2.4 + t * 3) + MOOND * math.cos(i * 2.4 + t * 3)) * (.04 + .006 * i)
        d.append((*(p - AXIS * i * .06 + w), .06 * (1 - i / 60), *RED, .5, 0))
        d.append((*(q + AXIS * i * .06 - w), .06 * (1 - i / 60), *BLUE, .5, 0))
    s = S(M, g, e, SKY, lerp(62, 44, ease(k)), .10 * (1 - k), dots=d)
    s.lamp(0, p, RED, 7, 12).lamp(1, q, BLUE, 7, 12)
    s.post = dict(vignette=.5, ca=3 * k)
    return s


def finale(t):
    g = DUSK.copy()
    g[25] = .20
    g[9:12] *= .3; g[16:19] *= .5; g[0:3] *= .6; g[3:6] *= .45; g[13:16] *= .4
    d = burst(SKY, t * .9 + .02, 900, [RED, BLUE], 21, 15, 1.6, .045, 5, 1)
    s = S(M, g, SKY - MOOND * 5.2 * (1.75 if TALL else 1) + shake(t, .25 * math.exp(-t * 5)), SKY, 48, 0, dots=d)
    s.post = dict(flash=.9 * math.exp(-t * 9), ca=12 * math.exp(-t * 4))
    return s


# --------------------------------------------------------------------------- overlays. Times are global seconds


def b(x):
    return x * BAR


def show(t, a, z, f):
    if b(a) <= t < b(z):
        f(t - b(a), b(z) - t)


def drawn(img, s, cy, px, t, left, colour=T.WHITE, side=T.INK, out=.12, **k):
    if left <= .004 or t <= 0:
        return
    u = min(img.shape[0] / 1080, img.shape[1] / 1920) if img.shape[1] > img.shape[0] else img.shape[1] / 1080
    T.text(img, s, cy, px * u, t, colour, side, a=min(1, left / out), **k)


def overlay(img, t):
    h, w = img.shape[:2]
    tall = h > w
    D = lambda *a, **k: drawn(img, *a, **k)
    up, low = (.17, .66) if tall else (.15, .82)

    show(t, .25, 1.98, lambda q, l: (D("EXAMS", up, 20, q, l), D("EXAMENS", up + (.06 if tall else .11), 7, q - .12, l, T.WHITE, outline=False)))
    # the hit: paint on the lens, then it runs off
    if b(1.98) <= t < b(3.5):
        q = t - b(1.98)
        if q < .62 * BAR:
            m = T.splat(img, .5, .5, .05 + 1.25 * T.back(q / .16, 1.0) if q < .16 else 1.4, 7)
        else:
            m = T.curtain(img, (q - .62 * BAR) / (.88 * BAR), 5)
        T.compose(img, m, T.RED8)
        if q > .10:
            D("OVER!", .46, 46, q - .10, max(.001, b(2.75) - t), T.WHITE, np.array((120, 12, 16)), stagger=.02, shake=.25 * math.exp(-q * 6))
            D("VOORBIJ!", .46 + (.12 if tall else .26), 10, q - .25, max(.001, b(2.75) - t), T.WHITE, np.array((120, 12, 16)), outline=False)
    show(t, 3.25, 4.2, lambda q, l: D("SEASON 2", .44, 24, q, l))
    show(t, 4.2, 5.95, lambda q, l: (D("STARTS WITH", .27 if not tall else .34, 13 if tall else 15, q, l),
                                     D("PAINT", .55 if not tall else .45, 40, q - .16, l, T.WHITE, T.RED8 * .8, shake=.1 * math.exp(-q * 4))))
    show(t, 6.25, 7.9, lambda q, l: (D("MAANWOUD", low, 22, q, l, T.WHITE, np.array((150, 60, 150))), D("THE MOON FOREST", low + (.05 if tall else .105), 7, q - .25, l, outline=False)))
    show(t, 12.98, 13.98, lambda q, l: (D("KRISTALDIEP", low, 22, q, l, T.WHITE, T.PURPLE * .75), D("THE CRYSTAL CAVES", low + (.05 if tall else .105), 7, q - .25, l, outline=False)))
    show(t, 18.05, 18.95, lambda q, l: D("16+ PLAYERS", up, 20, q, l, T.WHITE, T.RED8 * .8))
    show(t, 19.05, 19.95, lambda q, l: D("BIGGER TEAMS", up, 20, q, l, T.WHITE, T.BLUE8 * .8))
    show(t, 22.1, 23.95, lambda q, l: (D("WIN 1000", up, 22, q, l, T.GOLD, np.array((130, 70, 10))), D("SURVIVAL MONEY PER MATCH", up + (.055 if tall else .115), 7, q - .3, l, outline=False)))
    # hit markers in first person
    if b(20) <= t < b(22):
        for a, _ in HITS:
            q = t - b(20) - a
            if 0 <= q < .22:
                r = int((16 + 60 * q) * min(h, w) / 1080)
                n = max(2, int(5 * min(h, w) / 1080))
                for i in range(r // 2, r + n * 3, n):
                    for sx, sy in ((1, 1), (1, -1), (-1, 1), (-1, -1)):
                        T.blit(img, np.ones((n, n), bool), w / 2 + sx * i - n / 2, h / 2 + sy * i - n / 2, T.WHITE, 1 - q / .22)
        n = max(2, int(4 * min(h, w) / 1080))
        for i in range(-4, 5):
            T.blit(img, np.ones((n, n), bool), w / 2 + i * n - n / 2, h / 2 - n / 2, T.WHITE, .7)
            T.blit(img, np.ones((n, n), bool), w / 2 - n / 2, h / 2 + i * n - n / 2, T.WHITE, .7)
    if t >= b(26):
        endcard(img, t - b(26), D, tall)


END = 4 * BAR + 1.6


def endcard(img, q, D, tall):
    """Half red, half blue, and what to do."""
    h, w = img.shape[:2]
    c, gh, gw = T.grid(img)
    yy, xx = np.mgrid[0:gh, 0:gw].astype(np.float32)
    n = T.noise(gh, gw, 14, 8)
    edge = (yy / gh - .5 + .22 * (xx / gw - .5) if tall else (xx / gw - .5) + .22 * (yy / gh - .5)) + (n - .5) * .16 + .010 * np.sin(q * 1.3 + yy * .12)
    col = np.where((edge < 0)[..., None], T.RED8, T.BLUE8) * .86
    k = (q - .22) / .55
    if k > 0:
        m = T.splat(img, .5, .5, 1.6 * T.ease_in(k), 12, 18) if k < 1 else np.ones((gh, gw), bool)
        T.compose(img, m, col, 4)
        if k >= 1:          # a bright seam where the colours meet, pulsing with the beat
            s = np.abs(edge) < .006 + .006 * pulse(q)
            T.compose(img, s, np.array((255, 225, 250), np.float32), 4, 0)
    L = max(.001, END - q - .05)
    a = BAR * .5
    if tall:
        D("DBSDW SEASON 2", .13, 10, q - a - .4, L)
        D("PAINT", .24, 30, q - a, L, fit=.80, shake=.12 * math.exp(-max(0, q - a) * 5)); D("FIRST.", .375, 30, q - a - .2, L, fit=.80)
        D("15 DECEMBER", .50, 15, q - BAR, L, T.GOLD, np.array((110, 60, 10)), fit=.80)
        D("13:00 JOIN SURVIVAL", .575, 8, q - 1.5 * BAR, L, fit=.80)
        D("14:00 BIG BATTLE", .62, 8, q - 1.75 * BAR, L, fit=.80)
        D("THEN SURVIVAL OPENS", .665, 8, q - 2 * BAR, L, fit=.80)
        D("JAVA 1.21.9 OR NEWER - CET", .72, 6, q - 2.5 * BAR, L, fit=.80)
    else:
        D("DBSDW SEASON 2", .095, 10, q - a - .4, L)
        D("PAINT FIRST.", .29, 27, q - a, L, shake=.12 * math.exp(-max(0, q - a) * 5))
        D("15 DECEMBER", .50, 17, q - BAR, L, T.GOLD, np.array((110, 60, 10)))
        T.row(img, [("13:00 JOIN SURVIVAL", q - 1.5 * BAR, {}), ("14:00 BIG BATTLE", q - 1.75 * BAR, {})], .655, 8, 14,
              lambda s, y, p, t, cx, **k: D(s, y, p, t, L, cx=cx, fit=1.0, **k))
        D("SURVIVAL OPENS AFTER THE FIRST MATCH", .76, 8, q - 2 * BAR, L)
        D("JAVA 1.21.9 OR NEWER - TIMES IN CET", .90, 5, q - 2.5 * BAR, L, outline=False)


# bars: start, end, shot
CUTS = [(0, 2, hook), (2, 6, None), (6, 8, canopy), (8, 9, hollow), (9, 10, tower), (10, 12, crypt), (12, 14, cavern), (14, 15, geode),
        (15, 16, lush), (16, 17, mine), (17, 18, spire), (18, 19, redsquad), (19, 20, bluesquad), (20, 22, firstperson), (22, 24, crossfire),
        (24, 26, standoff), (26, 99, finale)]
TOTAL = b(26) + END


def state(t):
    for a, z, f in CUTS:
        if b(a) <= t + 1e-6 < b(z):
            q = t - b(a)
            if f is None:
                return aerial(max(0, q - .4 * BAR))
            return f(q)
    return finale(t - b(26))
