import sys, os, collections
sys.path.insert(0, os.path.dirname(__file__))
from dfread import *

B = read_bindings()
for t in ["b21", "s18", "k12"]:
    lv = read_level(os.path.join(DF, "level", t + ".lvl"))
    c = collections.Counter((o["space"], o["flags"]) for o in lv["objects"])
    print(t, c.most_common(6))
lv = read_level(os.path.join(DF, "level", "b21.lvl"))
ys = sorted(o["pos"][1] for o in lv["objects"])
print("b21 y range", ys[0], ys[len(ys) // 2], ys[-1])
rot = collections.Counter((round(o["rot"][0], 1), round(o["rot"][2], 1)) for o in lv["objects"])
print("pitch/roll", rot.most_common(6))
high = [(B[o["type"]]["mesh"], [round(v) for v in o["pos"]], [round(r, 2) for r in o["rot"]]) for o in lv["objects"] if o["pos"][1] > 200][:12]
for h in high: print(h)
# all tiles: how many objects are not in space 0
tot = collections.Counter()
for f in open(os.path.join(REF, "tiles.txt")).read().split():
    for o in read_level(os.path.join(DF, "level", f + ".lvl"))["objects"]:
        tot[o["space"] != 0] += 1
print("objects in space!=0 across the world:", tot)
