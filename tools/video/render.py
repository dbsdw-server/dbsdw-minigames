"""Render the launch video.

render.py sheet OUT.png t1 t2 ...        a contact sheet of moments (seconds), small and quick
render.py video OUT.mp4 [--tall] [--scale .5] [--sub 4] [--from s] [--to s]   silent video; add sound with audio.py
"""
import argparse
import math
import subprocess

import numpy as np
from PIL import Image

import rt
import timeline as TL
from actors import ATLAS
from look import finish


def one(t, w, h, sub, shutter=.5, seed=0):
    if t > TL.b(26) + .85:          # the end card covers everything
        img = np.zeros((h, w, 3), np.float32)
        TL.overlay(img, t)
        return np.clip(img, 0, 255).astype(np.uint8)
    acc = np.zeros((h, w, 3), np.float32)
    out, zb = np.zeros_like(acc), np.zeros((h, w), np.float32)
    post = None
    for i in range(sub):
        q = t + (i / sub) * shutter / TL.FPS
        s = TL.state(q)
        post = post or s.post
        f, r, u = rt.basis(s.e, s.t, s.roll)
        k = math.tan(math.radians(s.fov / 2))
        if w >= h:
            kx, ky = k, k * h / w
        else:
            ky = k * .86
            kx = ky * w / h
        s.K[29] = q
        G, B, F = s.cast.arrays()
        # R2 sequence: even subpixel coverage
        jx, jy = (.5 + i * .7548776662) % 1, (.5 + i * .5698402910) % 1
        rt.frame(out, zb, s.space.W, s.K, TL.MOON, G, B, F, ATLAS, s.splats, s.waves, s.e, f, r, u, kx, ky, jx, jy, True, True)
        for j in range(3):          # paint is cheap to draw: three steps per sample, so fast balls blur into a streak
            o, p = out.copy() if j < 2 else out, TL.state(q + j / (3 * sub) * shutter / TL.FPS) if j else s
            if j:
                f, r, u = rt.basis(p.e, p.t, p.roll)
            rt.dots(o, zb, p.dots, p.e, f, r, u, kx, ky)
            acc += np.minimum(o, 12) / (3 * sub)
    img = finish(acc, seed=seed, **post).astype(np.float32)
    TL.overlay(img, t)
    return np.clip(img, 0, 255).astype(np.uint8)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("mode")
    p.add_argument("out")
    p.add_argument("times", nargs="*", type=float)
    p.add_argument("--tall", action="store_true")
    p.add_argument("--scale", type=float, default=1.0)
    p.add_argument("--sub", type=int, default=4)
    p.add_argument("--from", dest="a", type=float, default=0)
    p.add_argument("--to", dest="b", type=float, default=TL.TOTAL)
    p.add_argument("--cols", type=int, default=4)
    o = p.parse_args()
    TL.TALL = o.tall
    w, h = (1080, 1920) if o.tall else (1920, 1080)
    w, h = int(w * o.scale) // 2 * 2, int(h * o.scale) // 2 * 2
    if o.mode == "sheet":
        ims = [one(t, w, h, o.sub) for t in o.times]
        ims += [np.zeros_like(ims[0])] * (-len(ims) % o.cols)
        Image.fromarray(np.vstack([np.hstack(ims[i:i + o.cols]) for i in range(0, len(ims), o.cols)])).save(o.out, quality=88)
        return
    ff = subprocess.Popen(["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{w}x{h}", "-r", "30", "-i", "-",
                           "-c:v", "libx264", "-preset", "medium", "-crf", "15", "-pix_fmt", "yuv420p", "-threads", "2", o.out], stdin=subprocess.PIPE)
    for n in range(round(o.a * 30), round(o.b * 30)):
        ff.stdin.write(one(n / 30, w, h, o.sub, seed=n).tobytes())
        if n % 48 == 0:
            print(f"frame {n}", flush=True)
    ff.stdin.close()
    ff.wait()


main()
