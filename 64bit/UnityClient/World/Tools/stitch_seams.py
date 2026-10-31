"""Close cracks between neighbouring terrain tiles (run after export.py --world --terrain).
Each tile is sampled from its own Darkfall TIN; where a cliff runs exactly along a tile edge, the two tiles hold different
sides of the wall at the shared samples and Unity shows a crack. Both tiles get the higher value there (the same top-
surface rule as the rasterizer) unless one side was guessed (see below); meta.json min/max follow. Ocean and cavern tiles are left alone.
python -I stitch_seams.py   -> prints how many samples changed"""
import os, json, glob
import numpy as np
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
EXPORT = str(dfi.UNITY_WORLD / "Export"); RES = 1025

tiles = {}
for f in glob.glob(os.path.join(EXPORT, "*", "meta.json")):
    m = json.load(open(f))
    if m.get("ocean") or m.get("cavern"): continue
    tiles[(round(m["corner_x"]), round(m["corner_z"]))] = m["tile"]
H = {t: np.fromfile(os.path.join(EXPORT, t, "heights.f32"), "<f4").reshape(RES, RES) for t in tiles.values()}
changed = {t: 0 for t in H}
for _ in range(2):  # twice, so a corner shared by four tiles settles on the highest of them
    for (cx, cz), t in tiles.items():
        a = H[t]
        for dx, dz in ((1024, 0), (0, 1024)):
            n = tiles.get((cx + dx, cz + dz))
            if not n: continue
            b = H[n]
            ea, eb = (a[:, -1], b[:, 0]) if dx else (a[-1, :], b[0, :])   # views: writes go into the arrays
            ia, ib = (a[:, -2], b[:, 1]) if dx else (a[-2, :], b[1, :])   # the samples just inside each tile
            # A real cliff on the edge: both edge samples agree with their own tile's inside -> the higher one (top
            # surface). An edge sample that disagrees with its own inside by > 3 m was guessed (no Darkfall triangle
            # under it) -> take the other tile's value; both off -> the mean of the two insides. (2026-10-28: the old
            # always-higher rule spread guessed edge rows into both tiles = walls up to 175 m along tile edges.)
            okA, okB = np.abs(ea - ia) <= 3, np.abs(eb - ib) <= 3
            hi = np.where(okA & okB, np.maximum(ea, eb), np.where(okA, ea, np.where(okB, eb, (ia + ib) / 2)))
            changed[t] += int((np.abs(ea - hi) > 1e-4).sum()); changed[n] += int((np.abs(eb - hi) > 1e-4).sum())
            ea[:] = hi; eb[:] = hi
for t, k in changed.items():
    if not k: continue
    H[t].astype("<f4").tofile(os.path.join(EXPORT, t, "heights.f32"))
    mp = os.path.join(EXPORT, t, "meta.json"); m = json.load(open(mp))
    m["min_height"], m["max_height"] = float(H[t].min()), float(H[t].max()); m["stitched_samples"] = k
    json.dump(m, open(mp, "w"), indent=1)
print("stitched %d samples in %d tiles" % (sum(changed.values()), sum(1 for k in changed.values() if k)))
