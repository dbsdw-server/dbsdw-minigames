"""Quick look: one contact sheet of test views. test_rt.py <out.png>"""
import math
import sys
import time

import numpy as np
from PIL import Image

import rt
from actors import ATLAS, Cast
from look import CAVE, DUSK, finish

W, H = 640, 360
MOON = rt.moon_texture()
Z = np.zeros


def shot(vox, K, e, t, fov, cast=None, S=None, V=None):
    G, B, F = (cast or Cast()).arrays()
    f, r, u = rt.basis(e, t)
    kx = math.tan(math.radians(fov / 2))
    out, zb = Z((H, W, 3), np.float32), Z((H, W), np.float32)
    acc = Z((H, W, 3), np.float32)
    t0 = time.time()
    for jx, jy in ((.25, .25), (.75, .75)):
        rt.frame(out, zb, vox, K, MOON, G, B, F, ATLAS, S if S is not None else Z((0, 9)), V if V is not None else Z((0, 8)),
                 np.array(e, float), f, r, u, kx, kx * H / W, jx, jy, True, True)
        acc += out / 2
    print("%.2fs" % (time.time() - t0), flush=True)
    return finish(acc)


def main():
    ims = []
    m, w = rt.load_cached("maanwoud", True)
    print("maanwoud ready", flush=True)
    c = Cast()
    c.player((112, 11, 100), math.pi, 0, 0, aim=1)
    c.player((116, 11, 98), math.pi, 1, 3, walk=1, swing=1)
    ims.append(shot(w, DUSK, (60, 52, 10), (119, 12, 90), 70))
    ims.append(shot(w, DUSK, (96, 16, 112), (119, 16, 89), 75))
    ims.append(shot(w, DUSK, (114, 12.7, 95.5), (114, 12, 100), 70, c))
    ims.append(shot(w, DUSK, (40, 11, 138), (56, 12, 152), 80))
    m, w = rt.load_cached("kristaldiep", False)
    print("kristaldiep ready", flush=True)
    ims.append(shot(w, CAVE, (90, 24, 89), (125, 14, 89), 85))
    ims.append(shot(w, CAVE, (43, 14.6, 138), (64, 16, 141), 80))
    Image.fromarray(np.vstack([np.hstack(ims[i:i + 2]) for i in (0, 2, 4)])).save(sys.argv[1])


main()
