"""Can players walk the whole map, get out of every place they can get into, and see there?

~/.cache/dbsdw-maps-venv/bin/python tools/maps/check_walk.py <map>      (needs numpy and numba, see eye.py)

Collision heights per block, steps up to 1.25 (a jump) with headroom, falls of any height, swimming, and for getting IN also
jumps over a one-block gap. Getting OUT counts plain steps only, so a reported trap can still have a tricky way out.
- traps: places reachable from a spawn from which no spawn can be reached on foot;
- stuck spots: places from which 25 steps on foot reach at most 90 other places (pits, basins, sealed corners);
- dead ends: pockets behind one narrow place (cut of radius CUT), at least DEPTH steps deep;
- dark: block light at eye height below DARK (no sky light is counted, so only for closed maps).
"""
import importlib
import math
import os
import sys
from collections import Counter, deque

import numpy as np
from numba import njit

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import eye  # noqa: E402
from mcbuild import is_full, parse  # noqa: E402

CUT, DEPTH, DARK, STEPS, ROOM = 3.4, 5, 8, 25, 90
PASS = ("short_grass", "fern", "rail", "banner", "light", "vines", "roots", "blossom", "torch", "ladder", "flower", "lichen",
        "orchid", "dandelion", "poppy", "allium", "bluet", "sapling", "button", "lever", "sign", "plate", "hanging_moss",
        "propagule", "petals", "litter", "bush", "seagrass", "kelp", "daisy", "tulip", "cornflower", "sugar_cane", "mushroom_")


def span(state):
    """(bottom, top) of the collision box in its cell, or None."""
    name, pr = parse(state)
    if name == "water":
        return None
    if name.startswith("rooted") or name.endswith("_block") or name.endswith("_stem"):
        return 0.0, 1.0
    if name in ("red_mushroom", "brown_mushroom") or name != "sea_lantern" and any(k in name for k in PASS) and not (
            name in ("mangrove_roots", "muddy_mangrove_roots")):
        return None
    if name.endswith("_slab"):
        return {"top": (0.5, 1.0), "double": (0.0, 1.0)}.get(pr.get("type"), (0.0, 0.5))
    if "carpet" in name or name == "lily_pad":
        return 0.0, 0.07
    if name.endswith(("_fence", "_wall", "_fence_gate")):
        return 0.0, 1.5
    if "cluster" in name or name.endswith("_bud"):
        return (0.0, 0.44) if pr.get("facing", "up") == "up" else (0.0, 1.0)
    if "lantern" in name and name != "sea_lantern":
        return (0.06, 0.63) if pr.get("hanging") == "true" else (0.0, 0.57)
    if "trapdoor" in name and pr.get("open") == "true":
        return None
    return 0.0, 1.0


def nodes_of(c):
    """Standing places (x, z, feet height) and water cells (x, z, y, 'w')."""
    cols, wet = {}, {}
    cache = {}
    for (x, y, z), s in c.b.items():
        if s not in cache:
            cache[s] = (span(s), parse(s)[0] == "water")
        sp, w = cache[s]
        if w:
            wet.setdefault((x, z), set()).add(y)
        elif sp:
            cols.setdefault((x, z), []).append((y + sp[0], y + sp[1]))
    for v in cols.values():
        v.sort()
    stand = {}
    for k, v in cols.items():
        for lo, hi in v:
            if free(cols, k, hi, hi + 1.8) and int(math.floor(hi)) not in wet.get(k, ()):
                stand.setdefault(k, []).append(hi)
    return cols, wet, {k: sorted(set(v)) for k, v in stand.items()}


def free(cols, k, a, b):
    return not any(lo < b - 1e-6 and hi > a + 1e-6 for lo, hi in cols.get(k, ()))


def landing(cols, wet, stand, k, h):
    """Where someone ends who steps into column k with the feet at h (free there)."""
    t = [s for s in stand.get(k, ()) if s <= h + 1e-6]
    w = [y for y in wet.get(k, ()) if y + 0.9 <= h + 1]
    a = max(t) if t else -1
    b = max(w) if w else -1
    if a < 0 and b < 0:
        return None
    best = (k[0], k[1], a, 0) if a >= b + 0.5 else (k[0], k[1], float(b), 1)
    floor = best[2] if best[3] == 0 else best[2] + 1
    return best if free(cols, k, floor, h + 1.8) else None


def edges(c):
    cols, wet, stand = nodes_of(c)
    nodes = [(k[0], k[1], h, 0) for k, v in stand.items() for h in v] + [(k[0], k[1], float(y), 1) for k, v in wet.items() for y in v]
    index = {n: i for i, n in enumerate(nodes)}
    plain, jump = [], []
    for n, i in index.items():
        x, z, h, w = n
        top = h + 1.0 if w else h + 1.25                  # highest floor to climb onto
        if w:
            for y in (h + 1, h - 1):
                if (x, z, y, 1) in index:
                    plain.append((i, index[(x, z, y, 1)]))
            if h + 1 in wet.get((x, z), ()):
                top = h + 0.5
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            k = (x + dx, z + dz)
            for t in stand.get(k, ()):
                if h < t <= top + 1e-6 and free(cols, (x, z), h + 0.1, t + 1.8):
                    plain.append((i, index[(k[0], k[1], t, 0)]))
            if w and (k[0], k[1], h, 1) in index:
                plain.append((i, index[(k[0], k[1], h, 1)]))
            if free(cols, k, h + 0.01, h + 1.8):
                to = landing(cols, wet, stand, k, h)
                if to and to in index:
                    plain.append((i, index[to]))
            if not w and free(cols, (x, z), h + 0.01, h + 3.0) and free(cols, k, h + 0.5, h + 3.0):
                k2 = (x + 2 * dx, z + 2 * dz)
                for t in stand.get(k2, ()):
                    if h - 4 < t <= h + 1.05 and free(cols, k2, t + 0.01, max(t, h) + 1.9):
                        jump.append((i, index[(k2[0], k2[1], t, 0)]))
    return nodes, index, plain, jump


def flood(n, es, starts):
    adj = [[] for _ in range(n)]
    for a, b in es:
        adj[a].append(b)
    dist = {s: 0 for s in starts}
    q = deque(starts)
    while q:
        a = q.popleft()
        for b in adj[a]:
            if b not in dist:
                dist[b] = dist[a] + 1
                q.append(b)
    return dist


def csr(n, es):
    es = np.array(sorted(set(es)), dtype=np.int64)
    ptr = np.zeros(n + 1, dtype=np.int64)
    np.add.at(ptr, es[:, 0] + 1, 1)
    return np.cumsum(ptr), es[:, 1].copy()


@njit(cache=True)
def pockets(ptr, to, pos, starts, samples, cut):
    """For every sample: how many nodes are cut off from the spawns without the ball around it."""
    n = len(pos)
    out = np.zeros(len(samples), dtype=np.int64)
    far = np.zeros(len(samples), dtype=np.float64)
    q = np.empty(n, dtype=np.int64)
    for i, s in enumerate(samples):
        seen = np.zeros(n, dtype=np.uint8)
        p = pos[s]
        blocked = 0
        for v in range(n):
            if abs(pos[v, 0] - p[0]) <= cut and abs(pos[v, 2] - p[2]) <= cut and abs(pos[v, 1] - p[1]) <= 4:
                if (pos[v, 0] - p[0]) ** 2 + (pos[v, 2] - p[2]) ** 2 <= cut * cut:
                    seen[v] = 2
                    blocked += 1
        head, tail = 0, 0
        for v in starts:
            if seen[v] == 0:
                seen[v] = 1
                q[tail] = v
                tail += 1
        while head < tail:
            a = q[head]
            head += 1
            for e in range(ptr[a], ptr[a + 1]):
                b = to[e]
                if seen[b] == 0:
                    seen[b] = 1
                    q[tail] = b
                    tail += 1
        out[i] = n - blocked - tail
        if 0 < out[i] < n // 4:
            for v in range(n):
                if seen[v] == 0:
                    d = math.sqrt((pos[v, 0] - p[0]) ** 2 + (pos[v, 2] - p[2]) ** 2)
                    if d > far[i]:
                        far[i] = d
    return out, far


def groups(pts, r=3):
    """Cluster nearby points: [(size, centre)], biggest first."""
    cells, out = {}, []
    for p in pts:
        cells.setdefault((int(p[0]) // r, int(p[2]) // r, int(p[1]) // 5), []).append(p)
    todo = set(cells)
    while todo:
        q, g = [todo.pop()], []
        while q:
            a = q.pop()
            g += cells[a]
            for d in ((i, j, k) for i in (-1, 0, 1) for j in (-1, 0, 1) for k in (-1, 0, 1)):
                b = (a[0] + d[0], a[1] + d[1], a[2] + d[2])
                if b in todo:
                    todo.remove(b)
                    q.append(b)
        m = tuple(sum(p[i] for p in g) / len(g) for i in range(3))
        out.append((len(g), min(g, key=lambda p: math.dist(p, m))))
    return sorted(out, key=lambda v: -v[0])


def tunnels(m, nodes, plain, got):
    """Modules with TUNNELS: walk every tunnel along its middle, both ways; a blocked or one-way part shows up."""
    adj, by = [[] for _ in nodes], {}
    for a, b in plain:
        adj[a].append(b)
    for i in got:
        by.setdefault((nodes[i][0], nodes[i][1]), []).append(i)

    def near(x, z, f):
        best = (99, None)
        for a in range(int(x) - 3, int(x) + 4):
            for b in range(int(z) - 3, int(z) + 4):
                for i in by.get((a, b), ()):
                    best = min(best, (math.hypot(a + .5 - x, b + .5 - z) + 2 * max(0, abs(nodes[i][2] - f - 1) - 1), i))
        return best

    def steps(a, b):
        d, q = {a: 0}, deque([a])
        while q:
            v = q.popleft()
            if v == b or d[v] > 24:
                return d[v]
            for u in adj[v]:
                if u not in d:
                    d[u] = d[v] + 1
                    q.append(u)
        return 99

    bad = 0
    for n, (theme, _, _, pts) in enumerate(m.TUNNELS):
        for p, r in zip(pts, pts[1:]):
            k = max(1, round(math.hypot(r[0] - p[0], r[1] - p[1]) / 6))
            mid = [near(*(p[j] + (r[j] - p[j]) * i / k for j in range(3))) for i in range(k + 1)]
            for a, b in zip(mid, mid[1:]):
                if a[0] > 3 or b[0] > 3 or max(steps(a[1], b[1]), steps(b[1], a[1])) > 24:
                    bad += 1
                    print(f"  tunnel {n} ({theme}) blocked or one-way between", p, r)
    print(f"TUNNELS: {len(m.TUNNELS)} walked both ways, {bad} faulty parts")


def analyse(m):
    c, o = m.CANVAS, m.ORIGIN
    nodes, index, plain, jump = edges(c)
    starts = []
    for lst in m.SPAWNS.values():
        for sx, sy, sz in (s[:3] for s in lst):
            k = [i for (x, z, h, w), i in index.items() if x == int(sx) and z == int(sz) and abs(h - sy) <= 1.5]
            starts += k[:1]
    got = flood(len(nodes), plain + jump, starts)
    back = flood(len(nodes), [(b, a) for a, b in plain], starts)
    pt = lambda i: (nodes[i][0], nodes[i][2], nodes[i][1])
    wp = lambda p: tuple(round(p[i] + o[i]) for i in range(3))
    traps = [i for i in got if i not in back]
    lv = eye.light_map(c.b)
    dark = []
    hist = Counter()
    for i in got:
        x, z, h, w = nodes[i]
        l = max(lv.get((x, int(h + 1.62), z), 0), lv.get((x, int(h + 0.3), z), 0))
        hist[l] += 1
        if l < DARK:
            dark.append(i)
    ok = [i for i in got if i in back]
    num = {a: k for k, a in enumerate(ok)}
    es = [(num[a], num[b]) for a, b in plain if a in num and b in num]
    ptr, to = csr(len(ok), es + [(b, a) for a, b in es])
    pos = np.array([pt(i) for i in ok], dtype=np.float64)
    smp = np.array([num[i] for i in ok if nodes[i][0] < c.sx // 2 and (nodes[i][0] + nodes[i][1]) % 2 == 0], dtype=np.int64)
    size, far = pockets(ptr, to, pos, np.array([num[s] for s in starts if s in num], dtype=np.int64), smp, CUT)
    ends = [(int(size[k]), float(far[k]), tuple(pos[s])) for k, s in enumerate(smp) if 12 < size[k] < len(ok) // 8 and far[k] >= DEPTH]
    print(f"{len(starts)} spawns; standing places reachable: {len(got)}, of which back to a spawn on foot: {len(ok)}")
    print(f"TRAPS: {len(traps)} places")
    for n, p in groups([pt(i) for i in traps])[:40]:
        print(f"  {n:4d} places around local {tuple(round(v, 1) for v in p)} = world {wp(p)}")
    if hasattr(m, "TUNNELS"):
        tunnels(m, nodes, plain, got)
    adj = [[] for _ in nodes]
    for a, b in plain:
        adj[a].append(b)
    tight = []
    for i in got:                                             # how far does someone get on foot from here?
        dist, q = {i: 0}, deque([i])
        while q and len(dist) <= ROOM:
            v = q.popleft()
            if dist[v] < STEPS:
                for u in adj[v]:
                    if u not in dist:
                        dist[u] = dist[v] + 1
                        q.append(u)
        if len(dist) <= ROOM:
            tight.append(i)
    print(f"STUCK SPOTS (at most {ROOM} places within {STEPS} steps): {len(tight)}, {sum(nodes[i][3] for i in tight)} in water")
    for n, p in groups([pt(i) for i in tight])[:24]:
        print(f"  {n:4d} places around local {tuple(round(float(v), 1) for v in p)} = world {wp(p)}")
    print("DEAD ENDS (pocket size, depth, its entrance):")
    left = sorted(ends, key=lambda e: -e[1])
    while left:
        e = left[0]
        print(f"  {e[0]:4d} places, {e[1]:.0f} deep, entrance local {tuple(round(float(v), 1) for v in e[2])} = world {wp(e[2])}")
        left = [f for f in left if math.dist(f[2], e[2]) > 14]
    print("light at eye height:", " ".join(f"{k}:{v}" for k, v in sorted(hist.items())))
    print(f"DARK (below {DARK}): {len(dark)} places, {100 * len(dark) / len(got):.0f} %")
    for n, p in groups([pt(i) for i in dark])[:14]:
        print(f"  {n:4d} places around local {tuple(round(v, 1) for v in p)} = world {wp(p)}")


if __name__ == "__main__":
    mod = importlib.import_module(sys.argv[1])
    mod.build()
    analyse(mod)
