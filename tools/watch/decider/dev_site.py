"""Runs only the cheats.dbsdw.com website on a copy of the data, for development and screenshots:

    WATCH_SITE_INSECURE=1 python dev_site.py ./devdata 8780 [--fake-blocks]

No model, no Discord. --fake-blocks gives cases without a block snapshot a made-up landscape around their
path (grass, stone, a pond, trees, a small house with slabs), so the 3D view can be tried before the plugin
sends real snapshots. It prints a setup link for an admin account "dev" on first start.
"""
from __future__ import annotations

import json
import math
import random
import sys
import threading
import time
from pathlib import Path

import accounts as acc
import archive as arch
import web
from app import Store
from db import Database


def fake_blocks(rec: list) -> dict:
    xs, ys, zs = [r[1] for r in rec], [r[2] for r in rec], [r[3] for r in rec]
    ox, oz = int(math.floor(min(xs))) - 12, int(math.floor(min(zs))) - 12
    sx, sz = min(64, int(max(xs) - min(xs)) + 25), min(64, int(max(zs) - min(zs)) + 25)
    ground = int(math.floor(min(ys))) - 1
    oy, sy = ground - 6, 24
    palette = ["air", "?", "stone", "dirt", "grass_block[snowy=false]", "water[level=0]", "oak_log[axis=y]",
               "oak_leaves[distance=1,persistent=false]", "spruce_planks", "spruce_slab[type=bottom]", "glass",
               "poppy", "short_grass", "cobblestone", "oak_fence[east=false]", "torch", "sand", "spruce_stairs[facing=north]"]
    P = {n.split("[")[0]: i for i, n in enumerate(palette)}
    rnd = random.Random(7)
    vox = [0] * (sx * sy * sz)

    def put(x, y, z, name):
        if 0 <= x < sx and 0 <= y < sy and 0 <= z < sz:
            vox[x + sx * (z + sz * y)] = P[name]

    def height(x, z):
        return ground + int(round(math.sin(x / 9) * 1.2 + math.cos(z / 11) * 1.0))

    for x in range(sx):
        for z in range(sz):
            hgt = height(x, z) - oy
            pond = (x - sx * 0.75) ** 2 + (z - sz * 0.25) ** 2 < 30
            for y in range(sy):
                if y < hgt - 3:
                    put(x, y, z, "stone")
                elif y < hgt:
                    put(x, y, z, "dirt")
                elif y == hgt:
                    put(x, y, z, "sand" if pond else "grass_block")
            if pond:
                put(x, hgt, z, "sand")
                put(x, hgt + 1, z, "water")
            elif rnd.random() < 0.06:
                put(x, hgt + 1, z, "short_grass")
            elif rnd.random() < 0.015:
                put(x, hgt + 1, z, "poppy")
    for tx, tz in [(4, 5), (sx - 6, sz - 7), (8, sz - 5), (sx - 10, 9)]:
        g = height(tx, tz) - oy
        for y in range(g + 1, g + 6):
            put(tx, y, tz, "oak_log")
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                for dy in range(4, 7):
                    if abs(dx) + abs(dz) + (dy - 4) < 5 and not (dx == 0 and dz == 0 and dy < 6):
                        put(tx + dx, g + dy, tz + dz, "oak_leaves")
    hx, hz = sx // 2 + 4, sz - 12
    g = height(hx, hz) - oy
    for dx in range(7):
        for dz in range(6):
            put(hx + dx, g, hz + dz, "cobblestone")
            for dy in range(1, 4):
                if dx in (0, 6) or dz in (0, 5):
                    put(hx + dx, g + dy, hz + dz, "glass" if dy == 2 and dx in (2, 4) else "spruce_planks")
            put(hx + dx, g + 4, hz + dz, "spruce_slab")
    put(hx + 3, g + 1, hz, "air")
    put(hx + 3, g + 2, hz, "air")
    put(hx + 3, g + 1, hz - 1, "spruce_stairs")
    for dx in range(-3, 10):
        put(hx + dx, g + 1, hz - 4, "oak_fence")
    put(hx - 3, g + 2, hz - 4, "torch")
    rle, run, count = [], vox[0], 0
    for v in vox:
        if v == run:
            count += 1
        else:
            rle += [run, count]
            run, count = v, 1
    rle += [run, count]
    return {"origin": [ox, oy, oz], "size": [sx, sy, sz], "palette": palette, "rle": rle, "world": "world", "fake": True}


class DevStore(Store):
    def __init__(self, root: Path, fake: bool):
        super().__init__(root)
        self.fake = fake

    def load_case(self, case_id: str) -> dict:
        case = super().load_case(case_id)
        if self.fake and not case.get("blocks") and case.get("recording"):
            case["blocks"] = fake_blocks(case["recording"])
        return case


def fake_live(hub, centers: list[tuple[int, int]]) -> None:
    """--fake-live: a few made-up players walk around the given centres and build and break things."""
    rnd = random.Random(3)
    names = ["Alex", "Steve", "Noor", "MineBird3", "Wannes"]
    blocks = ["oak_planks", "stone", "glass", "bricks", "water", "lava", "grass_block", "sand", "spruce_log", "iron_block"]
    t = 0.0
    while True:
        players, changes = [], []
        for i, (cx, cz) in enumerate(centers[:5]):
            a = t * (0.25 + i * 0.07) + i
            x, z = cx + math.cos(a) * (30 + 12 * i), cz + math.sin(a) * (30 + 12 * i)
            players.append({"u": f"00000000-0000-0000-0000-00000000000{i + 1}", "n": names[i], "w": "world", "x": x, "y": 70,
                            "z": z, "r": (math.degrees(-math.atan2(-math.sin(a), math.cos(a))) + 90) % 360,
                            "h": 20 if i != 1 else 8, "m": "survival"})
            if rnd.random() < 0.5:
                bx, bz = int(x + rnd.randint(-4, 4)), int(z + rnd.randint(-4, 4))
                b = rnd.choice(blocks)
                changes.append({"x": bx, "z": bz, "y": 70, "b": b, "a": rnd.choice(["place", "place", "break"]), "p": names[i],
                                "w": "world", "py": 70, "pb": b})
        hub.push({"server": "survival", "players": players, "blocks": changes})
        t += 0.5
        time.sleep(0.5)


def main(argv):
    root = Path(argv[0] if argv else "devdata")
    port = int(argv[1]) if len(argv) > 1 else 8780
    store = DevStore(root, "--fake-blocks" in argv)
    db = Database(root / "site.db")
    archive = arch.Archive(db)
    accounts = acc.Accounts(db, f"http://localhost:{port}")
    archive.import_cases(store)
    if not accounts.user("dev"):
        print(accounts.add("dev", "admin", "console:dev")["link"])
    import review as reviews
    review = reviews.Review(store, None, None, staff={})  # decisions work; commands just queue in the data dir
    import engine as engines
    import pulse_model
    import pulse_report
    from pulse_store import PulseStore
    from scheduler import Scheduler
    pulse = PulseStore(root / "pulse.db")
    reporter = pulse_report.Reporter(pulse)
    model = pulse_model.PulseModel(pulse, Scheduler(engines.FakeEngine(), idle=lambda: 100.0), "fake-rules", root, reporter)
    if "--fake-pulse" in argv and pulse.db.one("SELECT COUNT(*) AS n FROM sessions")["n"] == 0:
        import pulse_fake
        now = int(time.time() * 1000)
        print(f"pulse: {pulse_fake.generate(pulse, now)} fake sessions", file=sys.stderr)
        model.batch()
        reporter.make(now)
    import livemap
    colors = livemap.Colors(root / "mc" / "atlas.json")
    hub = livemap.Hub(root, colors)
    hub.start()
    tiles = livemap.Tiles(root, hub, colors)
    if "--fake-live" in argv:
        import numpy as np
        centers = []
        for r in tiles.regions("survival"):  # where the world has real ground
            with np.load(tiles.region_path("survival", r["x"], r["z"]), allow_pickle=False) as f:
                if (f["h"] != livemap.MISSING).mean() > 0.5:
                    centers.append((r["x"] * 512 + 256, r["z"] * 512 + 256))
        centers = centers[:5] or [(0, 0)]
        threading.Thread(target=fake_live, args=(hub, centers), daemon=True).start()
    import os
    import terrain
    worlds = livemap.WorldBuilder(root, hub, terrain.parse_worlds(os.environ.get("WATCH_WORLDS", "")))
    web.start(web.Site(store, archive, accounts, review, insecure=True, trust_proxy=False, pulse=pulse,
                       pulse_model=model, pulse_report=reporter, live=hub, tiles=tiles, worlds=worlds), port)
    while True:
        time.sleep(3600)


if __name__ == "__main__":
    main(sys.argv[1:])
