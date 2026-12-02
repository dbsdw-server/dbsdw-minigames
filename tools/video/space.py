"""Free space in a map: keep cameras out of blocks, and fly between points without hitting anything."""
import hashlib
import heapq
import math
import os

import numpy as np
from scipy.ndimage import distance_transform_edt, gaussian_filter1d

import rt


class Space:
    def __init__(self, name, W, ceiling=None):
        self.name, self.W = name, W
        solid = (W.v > 0) & (W.shape[W.v] == 0)
        if ceiling is not None:          # a cave: everything above the roof counts as rock
            above = np.cumsum(solid[:, ::-1, :], axis=1)[:, ::-1, :] == 0
            solid = solid | above
        self.solid = solid
        pad = np.pad(solid, 1, constant_values=True)
        pad[:, -1, :] = False if ceiling is None else True
        self.c = distance_transform_edt(~pad)[1:-1, 1:-1, 1:-1].astype(np.float32)

    def clear(self, p):
        i = [int(math.floor(a)) for a in p]
        if all(0 <= a < s for a, s in zip(i, self.c.shape)):
            return float(self.c[tuple(i)])
        return 9.0

    def snap(self, p, r=1.8):
        """The closest point with at least r blocks of room."""
        p = np.asarray(p, float)
        if self.clear(p) >= r:
            return p
        lo = np.maximum(np.floor(p).astype(int) - 14, 0)
        hi = np.minimum(np.floor(p).astype(int) + 15, self.c.shape)
        q = np.argwhere(self.c[lo[0]:hi[0], lo[1]:hi[1], lo[2]:hi[2]] >= r) + lo + .5
        if not len(q):
            raise ValueError(f"{self.name}: no room near {p}")
        return q[np.argmin(((q - p) ** 2).sum(1))]

    def ground(self, x, z, y):
        """Feet height at x z, searching down from y."""
        i, k = int(x), int(z)
        j = int(y)
        while j > 0 and not self.solid[i, j, k]:
            j -= 1
        return j + 1.0

    def hit(self, e, t, far=120.0):
        """Where a ray from e through t lands: (point, distance, hit anything)."""
        d = np.asarray(t, float) - np.asarray(e, float)
        d /= np.linalg.norm(d)
        q = rt.cast(self.W, *map(float, e), *d, far, 600, False)
        return np.asarray(e, float) + d * q[0], q[0], q[1] > 0

    def view(self, targets, centre, r, h, angles=(0, 2 * math.pi), room=1.3, n=1500, seed=1):
        """The camera spot around centre that sees most of the targets (leaves and plants block too)."""
        rng = np.random.default_rng(seed)
        best, at = -1e9, None
        T = np.asarray(targets, float)
        for _ in range(n):
            a, q, y = rng.uniform(*angles), rng.uniform(*r), rng.uniform(*h)
            e = np.asarray(centre, float) + (math.sin(a) * q, y, math.cos(a) * q)
            if self.clear(e) < room or min(e) < 2 or e[0] > self.c.shape[0] - 2 or e[2] > self.c.shape[2] - 2:
                continue
            s = 0.0
            for p in T:
                d = float(np.linalg.norm(p - e))
                t = self.hit(e, p)[1]
                s += 1.0 if t > d - 1.0 else -.5 * (t < 4)
            s = s / len(T) - .006 * q
            if s > best:
                best, at = s, e
        print(f"view {self.name}: {np.round(at, 1)} sees {best:.2f}", flush=True)
        return at

    def path(self, points, r=1.6, smooth=3.0):
        """A smooth flight through the points, evenly spaced (one sample per half block); kept on disk."""
        key = hashlib.sha1(repr((self.name, [tuple(map(float, p)) for p in points], r, smooth, int(self.solid.sum()))).encode()).hexdigest()[:14]
        f = os.path.expanduser(f"~/.cache/dbsdw-video/path-{key}.npy")
        if os.path.exists(f):
            return np.load(f)
        pts = [self.snap(p, r) for p in points]
        cells = []
        for a, b in zip(pts, pts[1:]):
            cells += self._astar(tuple(np.floor(a).astype(int)), tuple(np.floor(b).astype(int)), r)
        q = np.array(cells, float) + .5
        q = gaussian_filter1d(q, smooth, axis=0, mode="nearest")
        d = np.concatenate([[0], np.cumsum(np.linalg.norm(np.diff(q, axis=0), axis=1))])
        n = max(8, int(d[-1] * 2))
        q = np.stack([np.interp(np.linspace(0, d[-1], n), d, q[:, i]) for i in range(3)], 1)
        bad = sum(self.clear(p) < .8 for p in q)
        print(f"path {self.name}: {d[-1]:.0f} blocks, {bad} tight samples of {n}", flush=True)
        np.save(f, q)
        return q

    def _astar(self, a, b, r):
        c, sh = self.c, self.c.shape
        g, came, done = {a: 0.0}, {}, set()
        q = [(0.0, a)]
        steps = [(x, y, z, math.sqrt(x * x + y * y + z * z)) for x in (-1, 0, 1) for y in (-1, 0, 1) for z in (-1, 0, 1) if x or y or z]
        while q:
            _, p = heapq.heappop(q)
            if p == b:
                o = [p]
                while p in came:
                    p = came[p]
                    o.append(p)
                return o[::-1]
            if p in done:
                continue
            done.add(p)
            for x, y, z, l in steps:
                n = (p[0] + x, p[1] + y, p[2] + z)
                if not (0 <= n[0] < sh[0] and 0 <= n[1] < sh[1] and 0 <= n[2] < sh[2]) or n in done:
                    continue
                k = c[n]
                if k < min(r, 1.0):
                    continue
                w = g[p] + l * (1 + 5 / (k * k) + (6 if k < r else 0))
                if w < g.get(n, 1e18):
                    g[n] = w
                    came[n] = p
                    heapq.heappush(q, (w + math.dist(n, b), n))
        raise ValueError(f"{self.name}: no way from {a} to {b}")


def along(path, s):
    """Point s (0..1) along an evenly spaced path."""
    x = min(max(s, 0), 1) * (len(path) - 1)
    i = min(int(x), len(path) - 2)
    return path[i] * (1 - (x - i)) + path[i + 1] * (x - i)
