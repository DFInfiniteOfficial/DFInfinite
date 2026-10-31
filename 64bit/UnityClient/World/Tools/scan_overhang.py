"""Overhang fraction per tile -> ref/overhang.json. A tile is a 'cavern/overhang' tile (needs a real .ter mesh,
not a heightmap) when a meaningful fraction of its 4 m cells span a large vertical range (walls/spires/caves)."""
import sys, os, json
sys.path.insert(0, os.path.dirname(__file__))
from dfread import *
import numpy as np
from collections import defaultdict

B = read_bindings()
ter_types = {t for t, b in B.items() if b["mesh"].endswith(".ter")}
out = {}
tiles = [t[:-4] for t in sorted(os.listdir(os.path.join(DF, "level"))) if t.endswith(".lvl")]
for n, t in enumerate(tiles):
    lv = read_level(os.path.join(DF, "level", t + ".lvl"))
    terr = [o for o in lv["objects"] if o["type"] in ter_types]
    if not terr:
        continue
    try:
        ter = read_terrain(os.path.join(DF, "mesh", B[terr[0]["type"]]["mesh"]))
    except Exception:
        continue
    p = ter["v"]["p"]
    gx = np.floor((p[:, 0] + 512) / 4).astype(int)
    gz = np.floor((p[:, 2] + 512) / 4).astype(int)
    cell = defaultdict(lambda: [1e9, -1e9])
    for i in range(len(p)):
        y = float(p[i, 1]); c = cell[(gx[i], gz[i])]
        if y < c[0]: c[0] = y
        if y > c[1]: c[1] = y
    spans = np.array([c[1] - c[0] for c in cell.values()])
    frac = float((spans > 15).mean())
    out[t.upper()] = round(frac, 4)
    if n % 100 == 0:
        print("  %d/%d" % (n, len(tiles)), flush=True)
json.dump(out, open(os.path.join(REF, "overhang.json"), "w"))
heavy = sorted([(f, t) for t, f in out.items()], reverse=True)
print("tiles with overhang fraction > 0.02:", sum(1 for f, _ in heavy if f > 0.02))
print("top 25:", heavy[:25])
