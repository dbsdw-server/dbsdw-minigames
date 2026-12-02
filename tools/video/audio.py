"""The soundtrack, made from scratch: 150 BPM, F minor, plus the resource pack's own game sounds on the moments of timeline.py.

audio.py OUT.wav
"""
import os
import subprocess
import sys

import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, fftconvolve, sosfilt

import timeline as TL
from actors import PACK

SR, BAR, BEAT, S16 = 48000, 1.6, .4, .1
N = int((TL.TOTAL + 1.0) * SR)
rng = np.random.default_rng(9)
bus = {k: np.zeros((N, 2)) for k in ("drums", "bass", "music", "fx", "verb")}


def hz(m):
    return 440 * 2 ** ((m - 69) / 12)


def filt(x, f, kind="low", order=2):
    return sosfilt(butter(order, np.clip(np.array(f) / (SR / 2), 1e-4, .99), kind, output="sos"), x, axis=0)


def put(name, x, t, g=1.0, pan=0.0, send=0.0):
    i = int(t * SR)
    if i >= N or i + len(x) <= 0:
        return
    if i < 0:
        x, i = x[-i:], 0
    x = x[:N - i]
    if x.ndim == 1:
        x = np.stack([x * np.cos((pan + 1) * np.pi / 4), x * np.sin((pan + 1) * np.pi / 4)], 1) * 1.2
    bus[name][i:i + len(x)] += x * g
    if send:
        bus["verb"][i:i + len(x)] += x * g * send


def T(d):
    return np.arange(int(d * SR)) / SR


def env(t, a, d):
    return np.minimum(t / a, 1) * np.exp(-np.maximum(t - a, 0) / d)


def saw(f, t, ph=0.0):
    x = (f * t + ph) % 1
    return 2 * x - 1


def sq(f, t, w=.5):
    return np.where((f * t) % 1 < w, 1.0, -1.0)


def load(name):
    """A sound of the pack."""
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", os.path.join(PACK, "sounds", name + ".ogg"), "-f", "f32le", "-ac", "2", "-ar", str(SR), "-"],
                         capture_output=True, check=True).stdout
    x = np.frombuffer(raw, np.float32).reshape(-1, 2).astype(float)
    return x / (np.abs(x).max() + 1e-9)


G = {n: load(n) for n in ("paintball/shot1", "paintball/shot2", "paintball/splat1", "paintball/splat2", "paintball/hitmarker",
                          "paintball/eliminate", "match/start", "match/countdown", "match/win", "match/time_tick")}


def pitch(x, k):
    i = np.arange(0, len(x) - 1, k)
    return np.stack([np.interp(i, np.arange(len(x)), x[:, c]) for c in (0, 1)], 1)


# --------------------------------------------------------------------------- drums

t = T(.45)
KICK = np.tanh(2.6 * np.sin(2 * np.pi * (48 * t + 130 * .035 * (1 - np.exp(-t / .035)) * 1.6)) * np.exp(-t / .16)) + .25 * rng.normal(0, 1, len(t)) * np.exp(-t / .003)
t = T(.35)
_n = rng.normal(0, 1, len(t))
SNARE = np.tanh(1.8 * (filt(_n, [900, 9000], "band") * np.exp(-t / .085) * 1.3 + np.sin(2 * np.pi * 195 * t) * np.exp(-t / .05) * .9 + filt(_n, 5000, "high") * np.exp(-t / .16) * .25))
t = T(.10)
HAT = filt(rng.normal(0, 1, len(t)), 8200, "high") * np.exp(-t / .016)
t = T(.35)
OHAT = filt(rng.normal(0, 1, len(t)), 7200, "high") * np.exp(-t / .09)
t = T(2.6)
CRASH = filt(rng.normal(0, 1, (len(t), 2)), 3800, "high") * np.exp(-t / .7)[:, None]
t = T(3.0)
BOOM = np.tanh(2.2 * np.sin(2 * np.pi * (30 * t + 70 * .25 * (1 - np.exp(-t / .25)))) * np.exp(-t / .75))
kicks = []


def kick(t, g=1.0):
    put("drums", KICK, t, .85 * g)
    kicks.append(t)


def impact(t, g=1.0):
    put("fx", BOOM, t, .85 * g, 0, .10)
    put("fx", CRASH, t, .26 * g, 0, .35)


def riser(a, z, g=.4, f0=300, f1=9000):
    d = z - a
    t = T(d)
    n = rng.normal(0, 1, len(t))
    o = np.zeros(len(t))
    B = 48
    for i in range(B):                # noise through a rising band, block by block with overlap
        c = f0 * (f1 / f0) ** (i / B)
        s, e = int(i * len(t) / B), min(len(t), int((i + 2) * len(t) / B))
        w = np.sin(np.linspace(0, np.pi, e - s)) ** 1
        o[s:e] += filt(n[s:e], [c * .7, min(c * 1.5, 22000)], "band") * w
    f = 110 * 2 ** (3 * (t / d) ** 1.4)
    p = np.cumsum(f) / SR
    o += .16 * ((p % 1) * 2 - 1) * (t / d)
    put("fx", o * (t / d) ** 2, a, g, 0, .3)


def whoosh(tc, d=.5, g=.35, pan=.8):
    t = T(d)
    w = np.sin(np.pi * t / d) ** 2
    n = filt(rng.normal(0, 1, len(t)), [500, 5200], "band") * w
    p = np.linspace(-pan, pan, len(t))
    put("fx", np.stack([n * np.cos((p + 1) * np.pi / 4), n * np.sin((p + 1) * np.pi / 4)], 1), tc - d / 2, g, 0, .25)


# --------------------------------------------------------------------------- music

CHORDS = [(53, (65, 68, 72, 75)), (49, (65, 68, 73, 77)), (56, (63, 68, 72, 75)), (51, (63, 67, 70, 75))]       # Fm7 Db Ab Eb
HOOK = [(0, 77, 2), (3, 80, 1), (4, 84, 2), (7, 82, 1), (8, 80, 2), (10, 77, 1), (12, 80, 2), (14, 82, 2),
        (16, 84, 3), (20, 85, 2), (23, 84, 1), (24, 80, 3), (28, 77, 2), (30, 75, 2)]


def supersaw(notes, d, cut=6000, a=.004, rel=.05):
    t = T(d + rel)
    L, R = np.zeros(len(t)), np.zeros(len(t))
    for m in notes:
        for i, dt in enumerate((-.14, -.09, -.04, 0, .05, .10, .15)):
            s = saw(hz(m + dt), t, rng.random())
            p = (i - 3) / 3 * .8
            L += s * (1 - p) / 2; R += s * (1 + p) / 2
    e = np.minimum(t / a, 1) * np.clip((d + rel - t) / rel, 0, 1)
    return filt(np.stack([L, R], 1) * e[:, None], cut) / (len(notes) * 2.4)


def bassnote(m, d, drive=2.5, cut=900):
    t = T(d)
    f = hz(m)
    x = np.sin(2 * np.pi * f * t) * .9 + filt(saw(f * 2, t) + saw(f * 2.01, t, .3), cut) * .35
    return np.tanh(drive * x) * np.minimum(t / .004, 1) * np.clip((d - t) / .015, 0, 1)


def chip(m, d, w=.25):
    t = T(d + .12)
    v = hz(m) * (1 + .004 * np.sin(2 * np.pi * 6 * t) * np.minimum(t / .15, 1))
    p = np.cumsum(v) / SR
    x = np.where(p % 1 < w, 1.0, -1.0) * .5 + .35 * ((p * 1.003 % 1) * 2 - 1)
    return filt(x, 7500) * np.minimum(t / .003, 1) * np.exp(-t / (d * 1.1 + .05)) * np.clip((d + .12 - t) / .05, 0, 1)


def bell(m, d=1.6):
    t = T(d)
    f = hz(m)
    return (np.sin(2 * np.pi * f * t + 2.2 * np.exp(-t / .12) * np.sin(2 * np.pi * f * 3.5 * t)) * np.exp(-t / .45))


def groove(a, z, style, lead=None, arp=None, bells=False):
    for bar in range(a, z):
        t0 = bar * BAR
        root, ch = CHORDS[bar % 4]
        last = bar == z - 1
        if style == "half":                       # heavy half-time
            for k in (0, 3, 10) + ((13,) if bar % 2 else ()):
                kick(t0 + k * S16)
            put("drums", SNARE, t0 + 8 * S16, .62, 0, .14)
            for k in range(16):
                put("drums", HAT, t0 + k * S16, (.20 if k % 4 else .30) * (.7 + .3 * rng.random()), .3 * (-1) ** k)
            if bar % 2:
                for k in range(3):
                    put("drums", HAT, t0 + (14 + k / 3 * 2) * S16, .22, .5)
            put("drums", OHAT, t0 + 6 * S16, .16, -.3)
            pat = ((0, 3), (3, 3), (6, 2), (10, 3), (13, 3))
        else:                                     # drum and bass at full speed
            for k in (0, 10) + ((7,) if bar % 2 else ()):
                kick(t0 + k * S16)
            for k in (4, 12):
                put("drums", SNARE, t0 + k * S16, .62, 0, .10)
            for k in (7, 9, 15):
                put("drums", SNARE, t0 + k * S16, .12, .2)
            for k in range(16):
                put("drums", HAT if k % 4 != 2 else OHAT, t0 + k * S16, .25 if k % 2 == 0 else .16, .35 * (-1) ** k)
            pat = ((0, 2), (2, 1), (3, 2), (6, 2), (8, 2), (10, 3), (13, 1), (14, 2))
        if last:
            for k in range(8):
                put("drums", SNARE, t0 + (12 + k / 2) * S16, .15 + .05 * k, 0, .1)
        for i, (k, l) in enumerate(pat):
            m = root - 24 + (12 if i % 4 == 2 else 0)
            put("bass", bassnote(m, l * S16 * .95, 3.0, 700 + 900 * (i % 3)), t0 + k * S16, .40)
        for k, l in ((0, 2.5), (3, 2.5), (6, 4), (11, 2), (14, 1.6)):
            put("music", supersaw(ch, l * S16, 7000), t0 + k * S16, .36, 0, .16)
        if arp:
            for k in range(16):
                m = (ch + tuple(c + 12 for c in ch))[(k * 3 + bar) % 8] + arp
                put("music", chip(m, .07, .125), t0 + k * S16, .085, .6 * np.sin(k * 1.7), .25)
        if bells:
            for k, j in ((0, 3), (3, 1), (6, 2), (8, 0), (11, 3), (14, 2)):
                put("music", bell(ch[j] + 12), t0 + k * S16, .13, .5 * (-1) ** k, .5)
        if lead is not None:
            for k, m, l in HOOK:
                if (bar - a) % 2 == k // 16:
                    put("music", chip(m + lead, l * S16 * .95), t0 + (k % 16) * S16, .22, 0, .25)
                    put("music", chip(m + lead - 12, l * S16 * .95, .5), t0 + (k % 16) * S16 + .004, .11, -.2, .1)


def b(x):
    return x * BAR


# 0-2: dead world. A clock, a low drone, then the shot.
t = T(b(2))
put("music", filt(sum(saw(hz(m), t, i * .3) for i, m in enumerate((29, 41, 41.08, 48))), 260) * np.minimum(t / .05, 1), 0, .13, 0, .3)
for i in range(6):
    put("fx", G["match/time_tick"], i * BEAT, .55 + .05 * i, 0, .45)
    put("fx", HAT, i * BEAT + .2, .10, 0, .5)
for i in range(3):
    put("fx", BOOM[:SR // 2], i * 2 * BEAT, .30)
riser(b(.75), b(1.5), .22)
put("fx", G["paintball/shot1"], b(1.5), 1.0, 0, .5)
put("fx", pitch(G["paintball/shot1"], .45), b(1.5), .9, 0, .4)
whoosh(b(1.86), .55, .75, .2)
# 2: the hit
impact(b(1.98), 1.0)
put("fx", G["paintball/splat1"], b(1.98), 1.0, 0, .3)
put("fx", pitch(G["paintball/splat2"], .40), b(1.98), 1.0, 0, .3)
put("fx", pitch(G["paintball/splat1"], .65), b(1.98) + .03, .8, 0, .3)
# 2-4: build
for bar in (2, 3):
    root, ch = CHORDS[bar % 4]
    x = supersaw(ch, BAR, 700 if bar == 2 else 2200, .05)
    put("music", x, b(bar) + (.15 if bar == 2 else 0), .30, 0, .3)
    for k in range(16):
        put("music", chip(ch[k % 4] + 12, .07, .125), b(bar) + k * S16, .04 + .05 * (bar - 2) + .003 * k, .6 * np.sin(k), .4)
for k in range(16 + 12):
    q = k / 27
    tt = b(3) + (k * S16 if k < 8 else .8 + (k - 8) * S16 / 2 if k < 20 else 1.4 + (k - 20) * S16 / 8)
    if tt < b(4) - .12:
        put("drums", SNARE, tt, .10 + .25 * q)
riser(b(2.6), b(4) - .06, .42)
# 4-10 Maanwoud
impact(b(4), 1.0)
groove(4, 10, "half", lead=0, arp=0)
for a in (6, 8, 9):
    whoosh(b(a), .45, .40, .8 if a % 2 else -.8)
put("fx", CRASH, b(6), .16); put("fx", CRASH, b(8), .16)
# 10-12 under the temple: everything sinks
cut0 = int(b(10) * SR)
groove(10, 12, "half", lead=None, arp=0)
whoosh(b(10), .6, .5)
for i in range(8):
    whoosh(b(10.3) + i * .33, .22, .16, .7 * (-1) ** i)
# 12-13 darkness; the lights come on beat by beat
put("music", filt(sum(saw(hz(m), T(BAR), i * .3) for i, m in enumerate((29, 41, 41.1))), 220), b(12), .12, 0, .4)
for i, m in enumerate((84, 87, 92, 96)):
    q = b(12) + (i + 1) * BEAT
    if i < 3:
        put("fx", BOOM[:SR], q, .42 + .1 * i, 0, .3)
        put("fx", SNARE, q, .20, 0, .9)
        put("music", bell(m), q, .28, .4 * (-1) ** i, .8)
riser(b(12.2), b(13) - .04, .30)
impact(b(13), 1.0)
groove(13, 18, "half", lead=0, arp=12, bells=True)
for a in (14, 15, 16, 17):
    whoosh(b(a), .4, .40, .8 if a % 2 else -.8)
# 18-24 the battle
impact(b(18), .8)
put("fx", G["match/start"], b(18) - .02, .5, 0, .2)
groove(18, 24, "dnb", lead=12, arp=0)
whoosh(b(19), .4, .4); whoosh(b(20), .4, .4, -.8); whoosh(b(22), .4, .4)
r = np.random.default_rng(2)
for base, vol, g in ((20, TL.FPV, .42), (22, TL.CFV, .17)):
    for q, what, team in vol.times():
        if 0 <= q < 2 * BAR:
            x = G[f"paintball/{what}{1 + int(r.random() < .5)}"]
            put("fx", pitch(x, r.uniform(.9, 1.15)), b(base) + q, g * (1.0 if team == 0 or base == 22 else .5), -.4 if team == 0 and base == 22 else .4 * team, .08)
for q, _ in TL.HITS:
    put("fx", G["paintball/hitmarker"], b(20) + q, .9)
    put("fx", G["paintball/eliminate"], b(20) + q + .02, .55, 0, .1)
for i in range(8):
    put("fx", G[f"paintball/shot{1 + i % 2}"], b(18) + .1 + i * .2, .22, .5 * (-1) ** i, .1)
for i in range(8):
    put("fx", G[f"paintball/shot{1 + i % 2}"], b(19) + .1 + i * .2, .22, .5 * (-1) ** i, .3)
# 24-26 silence, a heartbeat, the last second
put("fx", CRASH[::-1][-int(.8 * SR):] * .5, b(24) - .8, .5)
impact(b(24), .55)
for i in range(4):
    for d, g in ((0, .75), (.16, .5)):
        put("fx", BOOM[:int(.35 * SR)] * np.linspace(1, 0, int(.35 * SR)), b(24) + i * 2 * BEAT + d, g * (.7 + .12 * i))
t = T(b(2) - .1)
put("music", np.sin(2 * np.pi * np.cumsum(hz(89) * (1 + .5 * (t / t[-1]) ** 3)) / SR) * (t / t[-1]) ** 2, b(24), .07, 0, .8)
for i in range(3):
    put("fx", G["match/countdown"], b(25) + i * BEAT, .55, 0, .5)
riser(b(24.6), b(26) - .10, .36, 200, 12000)
# 26 the end card
impact(b(26), 1.25)
for k in ("paintball/splat1", "paintball/splat2"):
    put("fx", pitch(G[k], .4), b(26), 1.0, 0, .4); put("fx", G[k], b(26) + .02, .9, 0, .3)
put("fx", pitch(G["paintball/splat1"], .5), b(26) + .45, .8, 0, .3)
groove(26, 30, "half", lead=0, arp=12, bells=True)
for i in range(8):          # the words land
    pass
impact(b(30), .9)
put("music", supersaw((53, 60, 65, 68, 72, 77), 1.3, 5200, .004, .5), b(30), .55, 0, .5)
put("music", bell(89, 2.0), b(30), .25, 0, .8)
put("bass", bassnote(29, 1.4, 2.5, 600) * np.exp(-T(1.4) / .6), b(30), .5)

# --------------------------------------------------------------------------- mix

# the music sinks with the crypt (bars 10-12): blend into ever darker copies
for n in ("drums", "bass", "music"):
    x = bus[n][cut0:int(b(12) * SR)].copy()
    q = np.linspace(0, 1, len(x))[:, None]
    mid, deep = filt(x, 900), filt(x, 180)
    w1, w2 = np.clip(1 - q * 2.2, 0, 1), np.clip(q * 2.2 - 1, 0, 1)
    bus[n][cut0:int(b(12) * SR)] = (x * w1 + mid * (1 - w1) * (1 - w2) + deep * w2 * 1.3) * np.clip((1 - q) * 14, 0, 1)

duck = np.ones(N)
t = T(.26)
shape = 1 - .72 * np.exp(-t / .075) * np.minimum(1, (.26 - t) / .05)
for k in kicks:
    i = int(k * SR)
    e = min(N, i + len(shape))
    duck[i:e] = np.minimum(duck[i:e], shape[:e - i])
bus["music"] *= duck[:, None]
bus["bass"] *= (.35 + .65 * duck)[:, None]
t = T(1.9)
ir = rng.normal(0, 1, (len(t), 2)) * np.exp(-t / .42)[:, None] * np.minimum(t / .012, 1)[:, None]
ir = filt(filt(ir, 260, "high"), 7500)
ir /= np.sqrt((ir ** 2).sum(0))
wet = np.stack([fftconvolve(bus["verb"][:, c], ir[:, c])[:N] for c in (0, 1)], 1)
mix = filt(bus["drums"] * .90 + bus["bass"] * .50 + filt(bus["music"], 150, "high") * 2.0 + bus["fx"] * .85 + wet * .60, 30, "high")
for a, z in ((b(4) - .06, b(4)), (b(26) - .09, b(26)), (b(13) - .04, b(13))):      # a breath before the hits
    mix[int(a * SR):int(z * SR)] *= .04
for a, z, g in ((0, 1.5, .85), (2, 4, .80), (24, 26, .72)):                        # quiet parts stay quiet, so the drops hit
    mix[int(b(a) * SR):int(b(z) * SR)] *= g
x = mix * .46
k = .62                                                                            # clean below k, rounded above it
mix = np.where(np.abs(x) < k, x, np.sign(x) * (k + (1 - k) * np.tanh((np.abs(x) - k) / (1 - k))))
q = int(TL.TOTAL * SR)
mix = mix[:q]
f = int(.6 * SR)
mix[-f:] *= np.linspace(1, 0, f)[:, None] ** 1.5
wavfile.write(sys.argv[1], SR, (np.clip(mix / max(1, np.abs(mix).max()) * .97, -1, 1) * 32767).astype(np.int16))
for i in range(0, 31, 2):
    s = mix[int(b(i) * SR):int(b(i + 2) * SR)]
    if len(s):
        print(f"bars {i}-{i + 2}: rms {20 * np.log10(np.sqrt((s ** 2).mean()) + 1e-9):.1f} dB peak {np.abs(s).max():.2f}")

for nm, a, z in (("drop 1", 4, 6), ("caves", 13, 15), ("battle", 20, 22), ("end", 26, 28)):
    s = mix[int(b(a) * SR):int(b(z) * SR)].mean(1)
    P = np.abs(np.fft.rfft(s)) ** 2
    f = np.fft.rfftfreq(len(s), 1 / SR)
    print(nm, " ".join(f"{lo}-{hi}:{10 * np.log10(P[(f >= lo) & (f < hi)].sum() / P.sum()):.0f}dB" for lo, hi in ((20, 60), (60, 120), (120, 300), (300, 1000), (1000, 4000), (4000, 16000))))
