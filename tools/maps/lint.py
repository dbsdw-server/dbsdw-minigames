"""Build lint: finds the small faults players notice in game, before a map goes out.

    python3 tools/maps/lint.py <map>          lint only (builds the canvas, no datapack)
    build.py runs it after every build and stops when there are errors.

Errors (the build stops):
  floating   a block that does not reach the ground through other blocks. Leaves and decorations
             (flowers, carpets, lanterns...) do not hold anything up, so a log or a brick resting only
             on leaves is floating too.
  support    a decoration without the block it needs: a flower or carpet over air, a hanging lantern
             with nothing above, a wall torch or ladder with nothing behind, a lily pad off the water.
  seam       on a rotated arena: a straight step in the ground along the centre line, where the
             turned east half meets the west half.
Warnings (in the report, with close-ups; look at each one):
  trees      two trees grown into each other (logs of different trees close together), or a tree
             crown pushed into a building.
  soil       a plant on the wrong ground (a flower on stone pops off at the first block update).
  step       a long straight cliff in natural ground (a seam between two pieces of terrain).
  path       something standing in the middle of a path.

A fault that is meant (a floating cauldron, a sky island) goes in an allow box in the map module:
    c.allow(x1, y1, z1, x2, y2, z2, "floating cauldron over the pool", checks=("floating",))
Allow boxes turn with rotate_west_half. They show up in the report, so they stay visible.
"""
from __future__ import annotations

import importlib
import os
import sys
from collections import defaultdict, deque

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from mcbuild import Canvas, is_full, parse  # noqa: E402

ERRORS = ("floating", "support", "seam", "water")
N6 = ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1))
N4 = ((1, 0), (-1, 0), (0, 1), (0, -1))

# Plants: need soil (or at least a block) under them.
PLANT = ("short_grass", "tall_grass", "fern", "flower", "dandelion", "poppy", "tulip", "daisy", "allium",
         "orchid", "bluet", "cornflower", "lily_of_the_valley", "sapling", "bush", "petals", "wildflowers",
         "leaf_litter", "dry_grass", "dead_bush", "mushroom", "azalea", "sweet_berry", "torchflower",
         "pitcher", "peony", "lilac", "rose_bush", "sunflower", "propagule", "roots", "eyeblossom",
         "cactus_flower", "sugar_cane", "bamboo", "seagrass", "kelp", "pickle", "fungus", "sprouts")
SOIL = ("grass_block", "dirt", "coarse_dirt", "rooted_dirt", "podzol", "mycelium", "mud", "moss_block",
        "farmland", "sand", "red_sand", "gravel", "clay", "pale_moss_block", "muddy_mangrove_roots",
        "suspicious", "nylium", "soul_soil", "dirt_path", "packed_mud", "moss_carpet")
# Need any block below (not air, not another of these).
ON_FLOOR = ("carpet", "pressure_plate", "rail", "candle", "snow", "redstone_wire", "torch", "lantern",
            "campfire", "flower_pot", "sign", "banner", "skull", "head", "pot", "lily_pad", "frogspawn",
            "turtle_egg", "sniffer_egg", "dragon_egg", "door", "repeater", "comparator", "button", "lever")
# Hang from the block above.
HANGING = ("hanging_roots", "spore_blossom", "pale_hanging_moss", "cave_vines", "weeping_vines",
           "hanging_sign")
DECO = PLANT + ON_FLOOR + HANGING + ("vine", "ladder", "chain", "cobweb", "glow_lichen", "sculk_vein",
                                     "resin_clump", "amethyst_cluster", "amethyst_bud", "dripstone",
                                     "end_rod", "lightning_rod", "item_frame", "tripwire", "scaffolding")
NATURAL = {"grass_block", "dirt", "coarse_dirt", "rooted_dirt", "podzol", "mycelium", "mud", "moss_block",
           "sand", "red_sand", "gravel", "clay", "stone", "andesite", "diorite", "granite", "tuff",
           "deepslate", "calcite", "dripstone_block", "snow_block", "pale_moss_block", "terracotta",
           "sandstone", "red_sandstone", "smooth_basalt", "basalt", "blackstone", "dirt_path", "packed_mud"}
BUILT_HINT = ("planks", "bricks", "brick", "polished", "smooth_", "cut_", "chiseled", "glass", "wool",
              "concrete", "stairs", "slab", "fence", "wall", "door", "trapdoor", "tiles", "quartz",
              "copper", "iron", "barrel", "crate", "bookshelf", "hay_block", "stripped")
PATH = {"dirt_path", "coarse_dirt", "gravel", "packed_mud", "cobblestone", "mossy_cobblestone", "andesite", "tuff",
        "rooted_dirt", "mud"}


def name_of(s):
    return parse(s)[0]


def kind(s):
    """'leaf', 'deco', 'water' or 'block'."""
    n = name_of(s)
    if n.endswith("_leaves"):
        return "leaf"
    if n == "water" or n == "bubble_column":
        return "water"
    if n in ("barrier", "light"):
        return "skip"
    if n in ("sea_lantern", "jack_o_lantern", "mangrove_roots", "muddy_mangrove_roots") or n.endswith("trapdoor"):
        return "block"
    if n in ("iron_chain", "chain"):
        return "block"   # a chain holds what hangs from it
    if any(k in n for k in DECO) and not n.endswith(("_block", "_planks", "_log", "_wood", "_stem")):
        if n in ("mushroom_stem",) or n.endswith("mushroom_block"):
            return "block"
        return "deco"
    return "block"


def is_log(n):
    return (n.endswith(("_log", "_wood", "_stem", "_hyphae")) and not n.startswith("stripped_")
            and n != "mushroom_stem")


def solid(p, b):
    s = b.get(p)
    return s is not None and name_of(s) != "air" and kind(s) == "block"


def built(n):
    """Made by people: planks, logs, barrels, bricks... (not rock or soil)."""
    return any(k in n for k in BUILT_HINT) or n.endswith(("_log", "_wood"))


class Lint:
    def __init__(self, c: Canvas):
        self.c = c
        self.found: list[tuple[str, tuple, str]] = []   # (check, pos, message)

    def add(self, check, pos, msg):
        for x1, y1, z1, x2, y2, z2, checks, _why in self.c.allowed:
            if check in checks and x1 <= pos[0] <= x2 and y1 <= pos[1] <= y2 and z1 <= pos[2] <= z2:
                return
        self.found.append((check, pos, msg))

    # ----------------------------------------------------------------- floating
    def floating(self):
        b = self.c.b
        kinds = {p: kind(s) for p, s in b.items()}
        carriers = {p for p, k in kinds.items() if k in ("block", "water")}
        low = min((p[1] for p in carriers), default=0)
        ground = deque(p for p in carriers if p[1] <= low)
        held = set(ground)
        while ground:
            x, y, z = ground.popleft()
            for dx, dy, dz in N6:
                n = (x + dx, y + dy, z + dz)
                if n in carriers and n not in held:
                    held.add(n)
                    ground.append(n)
        # leaves hang on held blocks, through other leaves
        leaves = {p for p, k in kinds.items() if k == "leaf"}
        q = deque(p for p in leaves if any((p[0] + d[0], p[1] + d[1], p[2] + d[2]) in held for d in N6))
        lheld = set(q)
        while q:
            x, y, z = q.popleft()
            for dx, dy, dz in N6:
                n = (x + dx, y + dy, z + dz)
                if n in leaves and n not in lheld:
                    lheld.add(n)
                    q.append(n)
        for group in _groups(carriers - held):
            p = min(group, key=lambda k: k[1])
            on_leaves = any((g[0] + d[0], g[1] + d[1], g[2] + d[2]) in leaves for g in group for d in N6)
            what = name_of(b[p])
            self.add("floating", p, f"{len(group)} block(s) ({what}) "
                     + ("held up only by leaves" if on_leaves else "not connected to the ground"))
        for group in _groups(leaves - lheld):
            p = min(group, key=lambda k: k[1])
            self.add("floating", p, f"{len(group)} leaves floating in the air")
        self.held = held | lheld

    # ----------------------------------------------------------------- support
    def support(self):
        b = self.c.b
        for (x, y, z), s in b.items():
            if kind(s) != "deco":
                continue
            n, props = parse(s)
            below = b.get((x, y - 1, z))
            above = b.get((x, y + 1, z))
            bn = name_of(below) if below else "air"
            if n == "lily_pad" or n == "frogspawn":
                if bn != "water":
                    self.add("support", (x, y, z), f"{n} not on water (on {bn})")
                continue
            if n in ("seagrass", "tall_seagrass", "kelp", "kelp_plant", "sea_pickle"):
                continue
            if any(k in n for k in HANGING) or props.get("hanging") == "true":
                if not above or name_of(above) == "light":
                    self.add("support", (x, y, z), f"{n} hangs from nothing")
                continue
            if n.startswith("wall_") or "_wall_" in n or n == "ladder" or (
                    ("button" in n or "lever" in n) and props.get("face") == "wall"):
                f = props.get("facing")
                d = {"north": (0, 1), "south": (0, -1), "east": (-1, 0), "west": (1, 0)}.get(f)
                if d and not b.get((x + d[0], y, z + d[1])):
                    self.add("support", (x, y, z), f"{n} on a wall that is not there (facing {f})")
                continue
            if n in ("vine", "glow_lichen", "sculk_vein", "resin_clump", "cobweb", "iron_chain", "chain",
                     "end_rod", "lightning_rod", "waxed_lightning_rod", "tripwire", "scaffolding") \
                    or "amethyst" in n or "dripstone" in n or "chain" in n or "item_frame" in n:
                if not any(b.get((x + d[0], y + d[1], z + d[2])) for d in N6):
                    self.add("support", (x, y, z), f"{n} touches nothing")
                continue
            if props.get("half") == "upper" or (n.startswith("tall_") or n in (
                    "large_fern", "peony", "lilac", "rose_bush", "sunflower", "pitcher_plant")) and props.get("half") == "upper":
                if not below or name_of(below) != n:
                    self.add("support", (x, y, z), f"top half of {n} without its bottom half")
                continue
            if not below or kind(below) in ("skip",) or (kind(below) == "deco" and n != bn and n not in (
                    "sugar_cane", "bamboo", "cactus") and "carpet" not in bn):
                self.add("support", (x, y, z), f"{n} stands on {'air' if not below else bn}")
                continue
            if n in ("sugar_cane", "bamboo") and bn == n:
                continue
            if n == "sugar_cane" and not any(name_of(b.get((x + dx, y - 1, z + dz), "air")) == "water" or
                                             "waterlogged=true" in b.get((x + dx, y - 1, z + dz), "")
                                             for dx, dz in N4):
                self.add("support", (x, y, z), "sugar cane without water next to its foot")
                continue
            if any(k in n for k in PLANT) and "carpet" not in n and "pot" not in n:
                if kind(below) == "leaf":
                    continue  # moss/flowers on canopies are fine in game
                if not any(k in bn for k in SOIL) and bn != n:
                    self.add("soil", (x, y, z), f"{n} on {bn}")

    # ----------------------------------------------------------------- trees
    def trees(self):
        b = self.c.b
        logs = {p for p, s in b.items() if is_log(name_of(s))}
        comp = {}
        for i, g in enumerate(_groups(logs)):
            # only a log group with a crown is a tree (posts and beams of buildings are not)
            crown = sum(1 for (x, y, z) in g for dx, dy, dz in N6
                        if name_of(b.get((x + dx, y + dy, z + dz), "air")).endswith("_leaves"))
            if crown < 4:
                for p in g:
                    logs.discard(p)
                continue
            for p in g:
                comp[p] = i
        # logs of two different trees within 2 blocks of each other = grown into each other
        grid = defaultdict(list)
        for p in logs:
            grid[(p[0] // 3, p[1] // 3, p[2] // 3)].append(p)
        seen_pairs = set()
        for p in logs:
            gx, gy, gz = p[0] // 3, p[1] // 3, p[2] // 3
            for ax in (-1, 0, 1):
                for ay in (-1, 0, 1):
                    for az in (-1, 0, 1):
                        for q in grid.get((gx + ax, gy + ay, gz + az), ()):
                            if comp[q] == comp[p]:
                                continue
                            if max(abs(q[0] - p[0]), abs(q[1] - p[1]), abs(q[2] - p[2])) <= 2:
                                pair = tuple(sorted((comp[p], comp[q])))
                                if pair not in seen_pairs:
                                    seen_pairs.add(pair)
                                    self.add("trees", p, "two trees grown into each other")
        # crowns pushed into buildings
        for (x, y, z), s in b.items():
            if not name_of(s).endswith("_leaves"):
                continue
            for dx, dy, dz in N6:
                n = b.get((x + dx, y + dy, z + dz))
                if n and kind(n) == "block" and any(h in name_of(n) for h in BUILT_HINT):
                    self.add("trees", (x, y, z), f"tree crown against {name_of(n)}")
                    break

    # ----------------------------------------------------------------- seams
    def ground_heights(self):
        b = self.c.b
        tops = {}
        for (x, y, z), s in b.items():
            if name_of(s) in NATURAL and y > tops.get((x, z), -1):
                tops[(x, z)] = y
        return tops

    def seams(self):
        c = self.c
        tops = self.ground_heights()
        # walking surface: full blocks laid straight on the ground (a plank floor in a dip) count
        for (x, z), y in list(tops.items()):
            while is_full(c.b.get((x, y + 1, z))) and not name_of(c.b[(x, y + 1, z)]).endswith("_leaves") \
                    and y + 1 - tops[(x, z)] < 3:
                y += 1
            tops[(x, z)] = y

        def step(a, b2):
            if a in tops and b2 in tops:
                return tops[b2] - tops[a]
            return None

        if c.rotated:
            half = c.sx // 2
            run = []
            for z in range(c.sz):
                d = step((half - 1, z), (half, z))
                near = [step((half - 1 - k, z), (half - k, z)) for k in (1, -1)]   # a lone step right on the line, not a slope through it
                calm = all(n is not None and abs(n) == 0 for n in near)
                if d and calm:
                    run.append(z)
                else:
                    if len(run) >= 3:
                        self.add("seam", (half, tops[(half, run[0])], run[0]),
                                 f"straight step along the centre line, z {run[0]}..{run[-1]}")
                    run = []
            if len(run) >= 3:
                self.add("seam", (half, tops[(half, run[0])], run[0]),
                         f"straight step along the centre line, z {run[0]}..{run[-1]}")
        # long straight cliffs in natural ground, both directions
        for axis in ("x", "z"):
            a_len, b_len = (c.sx, c.sz) if axis == "x" else (c.sz, c.sx)
            for i in range(1, a_len - 2):     # not the outermost columns (the barrier wall)
                run = []
                for j in range(b_len + 1):
                    if j < b_len:
                        p, q = ((i, j), (i + 1, j)) if axis == "x" else ((j, i), (j, i + 1))
                        d = step(p, q)
                        # a terrace edge: flat on both sides of the step (a smooth slope is fine)
                        pp, qq = ((i - 1, j), (i + 2, j)) if axis == "x" else ((j, i - 1), (j, i + 2))
                        if d and (step(pp, p) or step(q, qq)):
                            d = None
                    else:
                        d = None
                    sign = (d > 0) - (d < 0) if d else 0
                    if sign and (not run or run[-1][1] == sign):
                        run.append((j, sign))
                        continue
                    if len(run) >= 14:
                        j0 = run[0][0]
                        p = (i, j0) if axis == "x" else (j0, i)
                        self.add("step", (p[0], tops.get(p, 0), p[1]),
                                 f"straight {len(run)}-block cliff along {'z' if axis == 'x' else 'x'}")
                    run = [(j, sign)] if sign else []

    # ----------------------------------------------------------------- paths
    def paths(self):
        b = self.c.b
        # an obstacle: a block on the ground whose four neighbours are open path at the same level
        for (x, y, z), s in b.items():
            n = name_of(s)
            if kind(s) != "block" or n in PATH:
                continue
            under = b.get((x, y - 1, z))
            if not under or name_of(under) not in PATH:
                continue
            def open_path(dx, dz):
                fl = b.get((x + dx, y - 1, z + dz))
                return fl and name_of(fl) in PATH and (x + dx, y, z + dz) not in b and (x + dx, y + 1, z + dz) not in b
            # path on both opposite sides: the thing stands in the way, not along the edge
            if not ((open_path(1, 0) and open_path(-1, 0)) or (open_path(0, 1) and open_path(0, -1))):
                continue
            # against a wall (a neighbour solid two blocks high): a post or barrel along the edge of a tunnel
            if any(solid((x + dx, y, z + dz), b) and solid((x + dx, y + 1, z + dz), b) for dx, dz in N4):
                continue
            # part of a built piece of four or more blocks (a breastwork, a wagon, a crate stack): cover that is
            # meant. A natural lump (stone, moss, basalt) is always reported, whatever its size.
            group = self._layer_group(x, y, z, 4)
            if len(group) >= 4 and all(built(name_of(b[p])) for p in group):
                continue
            self.add("path", (x, y, z), f"{n} in the middle of a path")

    def _layer_group(self, x, y, z, limit):
        """Up to `limit` solid blocks connected to (x, y, z) in its own layer."""
        b = self.c.b
        seen, todo = {(x, y, z)}, [(x, y, z)]
        while todo and len(seen) < limit:
            px, py, pz = todo.pop()
            for dx, dz in N4:
                q = (px + dx, py, pz + dz)
                if q not in seen and solid(q, b) and name_of(b[q]) not in PATH:
                    seen.add(q)
                    todo.append(q)
        return seen

    # ----------------------------------------------------------------- water
    def water(self):
        """Water a swimmer cannot climb out of (no floor at most one block up, no ladder): c.water_exits() fixes it."""
        _n, trapped = self.c.water_exits(fix=False)
        for p in trapped:
            self.add("water", p, "water nobody can climb out of (run c.water_exits() after drop_floating)")

    def run(self):
        self.floating()
        self.water()
        self.support()
        self.trees()
        self.seams()
        self.paths()
        return self.found


def _groups(cells):
    cells = set(cells)
    out = []
    while cells:
        s = cells.pop()
        g = [s]
        q = deque([s])
        while q:
            x, y, z = q.popleft()
            for dx, dy, dz in N6:
                n = (x + dx, y + dy, z + dz)
                if n in cells:
                    cells.remove(n)
                    g.append(n)
                    q.append(n)
        out.append(g)
    return out


def clusters(found, cell=10):
    """Group findings per check and area, so one bad tree is one line."""
    groups = defaultdict(list)
    for check, pos, msg in found:
        groups[(check, pos[0] // cell, pos[2] // cell)].append((pos, msg))
    out = []
    for (check, _, _), items in groups.items():
        out.append((check, items))
    out.sort(key=lambda g: (ERRORS.index(g[0]) if g[0] in ERRORS else 9, -len(g[1])))
    return out


def report(m, outdir=None, closeups=24):
    """Lint a built module. Returns (lines, errors). Writes lint.txt and close-ups when outdir is set."""
    c = m.CANVAS
    ox, oy, oz = m.ORIGIN
    found = Lint(c).run()
    cl = clusters(found)
    errors = sum(1 for check, _p, _m in found if check in ERRORS)
    counts = defaultdict(int)
    for check, _p, _m in found:
        counts[check] += 1
    lines = ["LINT " + ("FAILED" if errors else "OK") + ": "
             + ", ".join(f"{k} {counts[k]}" for k in (*ERRORS, "trees", "soil", "step", "path") if counts[k])
             or "LINT OK: nothing found"]
    for x1, y1, z1, x2, y2, z2, checks, why in c.allowed:
        lines.append(f"  allowed {'/'.join(checks)} at {x1 + ox} {y1 + oy} {z1 + oz} .. {x2 + ox} {y2 + oy} {z2 + oz}: {why}")
    for i, (check, items) in enumerate(cl):
        (x, y, z), msg = items[0]
        lvl = "ERROR" if check in ERRORS else "warn "
        more = f" (+{len(items) - 1} more here)" if len(items) > 1 else ""
        lines.append(f"{lvl} #{i:<3} {check:<8} world {x + ox} {y + oy} {z + oz}  local {x} {y} {z}: {msg}{more}")
    if outdir:
        d = os.path.join(outdir, "lint")
        os.makedirs(d, exist_ok=True)
        for f in os.listdir(d):
            os.remove(os.path.join(d, f))
        with open(os.path.join(outdir, "lint.txt"), "w") as f:
            f.write("\n".join(lines) + "\n")
        if closeups:
            import preview
            for i, (check, items) in enumerate(cl[:closeups]):
                (x, y, z), _msg = items[0]
                mark = Canvas(c.sx, c.sy, c.sz)
                mark.b = dict(c.b)
                for (px, py, pz), _ in items:
                    mark.b[(px, py, pz)] = "magenta_concrete"
                # cut away everything above the fault so it is visible
                top = max(p[1] for p, _ in items) + 3
                mark.b = {k: v for k, v in mark.b.items() if k[1] <= top}
                box = (max(0, x - 12), max(0, z - 12), min(c.sx - 1, x + 12), min(c.sz - 1, z + 12))
                preview.iso(mark, os.path.join(d, f"{i:02d}_{check}.png"), scale=3, box=box)
    return lines, errors


def main():
    name = sys.argv[1]
    m = importlib.import_module(name)
    m.build()
    here = os.path.dirname(os.path.abspath(__file__))
    lines, errors = report(m, os.path.join(here, "out", name), closeups=0 if "--no-pics" in sys.argv else 24)
    limit = None if "--all" in sys.argv else 60
    print("\n".join(lines[:limit]))
    if limit and len(lines) > limit:
        print(f"... {len(lines) - limit} more in out/{name}/lint.txt")
    sys.exit(1 if errors else 0)


if __name__ == "__main__":
    main()
