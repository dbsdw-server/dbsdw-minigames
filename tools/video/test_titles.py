"""Every title must sit in the middle: draws the overlay on black and measures the ink. test_titles.py"""
import numpy as np

import timeline as TL
import titles as T


def ink(f, w=1920, h=1080):
    img = np.zeros((h, w, 3), np.float32)
    f(img)
    xs = np.where((img.sum(2) > 60).any(0))[0]
    return (xs.min() + xs.max() + 1) / 2 - w / 2, xs.min(), xs.max()


bad = 0
for s, px in (("EXAMS", 20), ("OVER!", 46), ("SEASON 2", 24), ("PAINT", 40), ("MAANWOUD", 22), ("KRISTALDIEP", 22), ("16+ PLAYERS", 20), ("BIGGER TEAMS", 20),
              ("WIN 1000", 22), ("SURVIVAL MONEY PER MATCH", 7), ("PAINT FIRST.", 27), ("15 DECEMBER", 17), ("SURVIVAL OPENS AFTER THE FIRST MATCH", 8)):
    for t in (.08, .2, 2.0):
        off = ink(lambda im: TL.drawn(im, s, .5, px, t, 9))[0] if True else 0
        if abs(off) > (px * 4 if t < 1 else 4):
            bad += 1
            print("OFF", s, "t", t, "by", off)
r = ink(lambda im: T.row(im, [("13:00 JOIN SURVIVAL", 2, {}), ("14:00 BIG BATTLE", 2, {})], .6, 8, 14, lambda s, y, p, t, cx, **k: TL.drawn(im, s, y, p, t, 9, cx=cx, fit=1.0)))
print("two-part row off by", r[0])
print("problems:", bad)
