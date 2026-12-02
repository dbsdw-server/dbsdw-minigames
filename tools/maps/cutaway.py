"""Kristaldiep only: checks that the cave is sealed (no way out of the rock shell) and renders cutaway previews.

python3 tools/maps/cutaway.py
"""
import sys,collections
sys.path.insert(0, __import__('os').path.dirname(__import__('os').path.abspath(__file__)))
import kristaldiep as m, preview, analyze
from mcbuild import Canvas,is_full
m.build(); c=m.CANVAS
# leak check: everything a player could pass (any block that is not a full cube) from the spawns
start=[tuple(int(v) for v in s) for s in m.SPAWNS[0]]
seen=set(start); q=collections.deque(start); leak=None
while q and not leak:
    x,y,z=q.popleft()
    for a,b,d in ((1,0,0),(-1,0,0),(0,1,0),(0,-1,0),(0,0,1),(0,0,-1)):
        n=(x+a,y+b,z+d)
        if not c.inside(*n): leak=(x,y,z); break
        if n not in seen and not is_full((c.b.get(n) or 'air').replace('sea_lantern','stone')): seen.add(n); q.append(n)
print("open cells",len(seen),"LEAK at" if leak else "sealed",leak or "")
out=__import__('os').path.dirname(__import__('os').path.abspath(__file__)) + '/out/kristaldiep/'
import os; os.makedirs(out,exist_ok=True)
def cut(name,y,box=None,scale=None):
    k=Canvas(c.sx,c.sy,c.sz); k.b={p:s for p,s in c.b.items() if p[1]<=y and not s.startswith('light[')}
    if box: preview.iso(k,out+name+'.png',scale=scale or 2,box=box)
    else: preview.iso(k,out+name+'.png')
    return k
k=cut('cut_iso',17)
preview.topdown(k,out+'cut_top.png',marks=[(p[0],p[2],(230,40,40) if t==0 else (40,80,230)) for t,l in m.SPAWNS.items() for p in l])
cut('cut_centre',27,(70,48,170,132)); cut('cut_lush',19,(36,16,104,70)); cut('cut_crystal',19,(34,114,104,168)); cut('cut_mine',17,(0,64,80,116)); cut('cut_deep',5)
