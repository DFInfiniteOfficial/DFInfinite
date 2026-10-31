"""Pick a camera spot inside a dungeon for the headless world test: floor cells (up-facing triangles) with a ceiling above,
far from walls. python -B find_view.py N23_DUNGEON1 [mesh]   (reads Tools/out/dungeons; mirror-exported main mesh only)"""
import sys, os, csv, math
import numpy as np
sys.dont_write_bytecode = True
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
OUT = str(dfi.UNITY / "Tools" / "out" / "dungeons")
page = sys.argv[1] if len(sys.argv) > 1 else "N23_DUNGEON1"
rows = list(csv.DictReader(open(os.path.join(OUT, page, "placements.csv"))))
tris = []
for r in rows:
    obj = os.path.join(OUT, "_shared", "meshes", r["mesh"] + ".obj")
    if r["source"] != "mirror" or not os.path.exists(obj): continue
    if abs(float(r["qx"])) + abs(float(r["qy"])) + abs(float(r["qz"])) > 1e-4: continue   # identity-rotation pieces only (the shell)
    v = []; f = []
    for line in open(obj):
        if line.startswith("v "): s = line.split(); v.append((-float(s[1]), float(s[2]), float(s[3])))
        elif line.startswith("f "): s = line.split(); f.append([int(x.split("/")[0]) - 1 for x in s[1:4]])
    if len(f) < 200 or r["mesh"].startswith("mist_"): continue
    V = np.array(v) + np.array([float(r["x"]), float(r["y"]), float(r["z"])])
    tris.append(V[np.array(f)])
    print("shell piece", r["mesh"], len(f), "tris")
T = np.concatenate(tris)
n = np.cross(T[:, 1] - T[:, 0], T[:, 2] - T[:, 0]); n /= np.linalg.norm(n, axis=1, keepdims=True) + 1e-12
c = T.mean(1)
# OBJ winding was flipped on export and is flipped back in Unity; use |n.y| and classify floor/ceiling by height relation instead
horiz = np.abs(n[:, 1]) > 0.85
H = c[horiz]
x0, z0 = H[:, 0].min(), H[:, 2].min()
nx, nz = int(H[:, 0].max() - x0) + 2, int(H[:, 2].max() - z0) + 2
cells = {}
for p in H:
    k = (int(p[0] - x0), int(p[2] - z0)); cells.setdefault(k, []).append(p[1])
best = None
for (i, j), ys in cells.items():
    ys = sorted(ys)
    lo = ys[0]; above = [y for y in ys if y > lo + 2.2]
    if not above: continue
    ceil = above[0]
    # openness: neighbours within 4 m that also have floor at about this height
    open_ = 0
    for di in range(-4, 5):
        for dj in range(-4, 5):
            ys2 = cells.get((i + di, j + dj))
            if ys2 and min(abs(y - lo) for y in ys2) < 0.6: open_ += 1
    score = open_ + min(ceil - lo, 6)
    if best is None or score > best[0]: best = (score, i + x0 + 0.5, lo, j + z0 + 0.5, ceil)
print("best spot: x %.1f floor %.2f z %.1f ceiling %.2f (score %d)" % (best[1], best[2], best[3], best[4], best[0]))
