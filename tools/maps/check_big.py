"""Extra checks for the big event maps: CHECKS reachable on foot, sight at 30-70 blocks, edges, symmetry.

python3 tools/maps/check_big.py maanwoud|kristaldiep
"""

import sys,random,math; sys.path.insert(0, __import__('os').path.dirname(__import__('os').path.abspath(__file__)))
import importlib; m=importlib.import_module(sys.argv[1]); import analyze
from mcbuild import rot180
m.build(); c=m.CANVAS
area=analyze.walkable(c,[tuple(int(v) for v in s) for t in m.SPAWNS for s in m.SPAWNS[t]])
def near(x,z,y,r=7): return sum(1 for p in area if abs(p[0]-x)<=r and abs(p[2]-z)<=r and abs(p[1]-y)<=1)
for n,a in getattr(m,"CHECKS",{}).items(): print(n, near(*a))
rnd=random.Random(3); cells=list(area); tot=op=0
while tot<2500:
    a,b=rnd.choice(cells),rnd.choice(cells); d=math.dist(a,b)
    if 30<=d<=70:
        tot+=1; op+=analyze.los(c,(a[0]+.5,a[1]+1.62,a[2]+.5),(b[0]+.5,b[1]+1.62,b[2]+.5))
print("pairs 30-70 apart that see each other: %.1f%%"%(100*op/tot), "edge floor",sum(1 for p in area if p[0] in(0,m.SX-1) or p[2] in (0,m.SZ-1)))
sw=lambda s:s.replace("red_","@").replace("blue_","red_").replace("@","blue_")
bad=[k for k,v in c.b.items() if "banner" not in v and "mushroom" not in v and c.b.get((m.SX-1-k[0],k[1],m.SZ-1-k[2])) is None]
print("blocks without a partner:",len(bad),bad[:5])
