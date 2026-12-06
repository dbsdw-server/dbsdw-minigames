"""After deploy.sh: write a verify function that says MISSING for blocks that are not what the canvas has.

    python3 tools/maps/verify.py <map> [n]    (after build.py; deploy.sh uploads it with the others)
    then: mcc "function dbsdw_maps:<map>/forceload"; mcc "function dbsdw_maps:<map>/verify"
A clean run prints only 'VERIFY <map> done'.
"""
import importlib
import os
import random
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

name = sys.argv[1]
n = int(sys.argv[2]) if len(sys.argv) > 2 else 60
m = importlib.import_module(name)
m.build()
c = m.CANVAS
ox, oy, oz = m.ORIGIN
rnd = random.Random(7)
cells = [k for k, s in c.b.items() if s.split("[")[0] not in ("barrier", "light", "water")]
lines = []
for (x, y, z) in rnd.sample(cells, min(n, len(cells))):
    st = c.b[(x, y, z)].split("[")[0]
    lines.append(f"execute unless block {ox + x} {oy + y} {oz + z} minecraft:{st} run say MISSING {ox + x} {oy + y} {oz + z} {st}")
lines.append(f"say VERIFY {name} done")
here = os.path.dirname(os.path.abspath(__file__))
fdir = os.path.join(here, "out", name, "datapack", "dbsdw_maps", "data", "dbsdw_maps", "function", name)
with open(os.path.join(fdir, "verify.mcfunction"), "w") as f:
    f.write("\n".join(lines) + "\n")
print(f"{len(lines) - 1} checks in verify.mcfunction")
