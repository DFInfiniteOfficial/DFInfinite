r"""Side finding: tile-edge ridges / trenches in heights.f32 - an edge sample that sticks out of BOTH neighbouring
inner samples (own tile row 1, neighbour tile row 1023) by > 2 m while Darkfall's TIN at the edge does not.
python -I seam_ridges.py -> reports\audit2\seam_ridges.csv"""
import os, sys, csv
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import world as W
metas, cell = W.index(); rows = []
for (ix, iz), t in cell.items():
    if metas[t].get("ocean"): continue
    T = W.tile(t)
    if T.H is None: continue
    for edge, nb in (("south", (ix, iz - 1)), ("west", (ix - 1, iz))):
        n = cell.get(nb)
        if n is None or metas[n].get("ocean"): continue
        N = W.tile(n)
        if N.H is None: continue
        if edge == "south": e, a, b, tt = T.H[0], T.H[1], N.H[1023], T.top[1] if T.top is not None else None
        else: e, a, b, tt = T.H[:, 0], T.H[:, 1], N.H[:, 1023], T.top[:, 1] if T.top is not None else None
        d = np.minimum(np.abs(e - a), np.abs(e - b)) * np.sign(e - (a + b) / 2)
        bad = (np.abs(d) > 2.0) & (np.sign(e - a) == np.sign(e - b))
        if bad.any():
            k = int(np.argmax(np.abs(d) * bad)); y = float(e[k])
            x = T.cx + (k if edge == "south" else 0); z = T.cz + (0 if edge == "south" else k)
            rows.append(dict(tile=t, neighbour=n, edge=edge, samples=int(bad.sum()), max_m=round(float(np.abs(d[bad]).max()), 2),
                             kind="ridge" if d[k] > 0 else "trench", x=round(x, 1), y=round(y, 1), z=round(z, 1)))
rows.sort(key=lambda r: -r["samples"] * r["max_m"])
with open(os.path.join(W.REPORTS, "seam_ridges.csv"), "w", newline="") as f:
    w = csv.DictWriter(f, list(rows[0].keys()) if rows else ["tile"]); w.writeheader(); w.writerows(rows)
print(len(rows), "seams with ridges/trenches; samples", sum(r["samples"] for r in rows))
for r in rows[:15]: print(r)
