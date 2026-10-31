r"""World-wide terrain audit: Darkfall's terrain TIN vs the heightmap the Unity world is built from (Export\<T>\heights.f32).
Per tile:
  uncovered  grid points no terrain triangle covers (edge = outer 2 m ring, inner = real gaps / openings in the TIN)
  layered    points covered by 2+ triangles more than 1 m apart (overhangs, cave mouths, folded cliffs)
  wrong      points whose exported height is > 1 m off the TIN's TOP surface (rasterizer took a lower layer)
  spikes     points > 3 m off the median of their 3x3 neighbourhood (1 m grid), exported heights
  steep      points with slope > 60 degrees (heightmap stretches vertical walls)
  seam_e/n   max height difference against the east / north neighbour's shared edge (exported)
python -I audit_terrain.py [tiles...]   -> Logs\terrain_audit.csv (+ ref\terrain_issues\<T>.npz masks for the worst tiles)"""
import os, sys, json, glob, math, csv
import numpy as np
from multiprocessing import Pool
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dfread import *
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
EXPORT = str(dfi.UNITY_WORLD / "Export"); RES = 1025
MASKS = os.path.join(REF, "terrain_issues")


def raster_layers(ter):
    """Top and bottom TIN height plus triangle count at every 1 m grid point (tile-local)."""
    p = ter["v"]["p"].astype(np.float64)
    top = np.full((RES, RES), -np.inf); bot = np.full((RES, RES), np.inf); cnt = np.zeros((RES, RES), np.int16)
    g0 = -512.0
    for a, b, c in ter["idx"]:
        A, Bv, C = p[a], p[b], p[c]
        xs = (A[0], Bv[0], C[0]); zs = (A[2], Bv[2], C[2])
        i0 = max(0, math.ceil(min(xs) - g0 - 1e-3)); i1 = min(RES - 1, math.floor(max(xs) - g0 + 1e-3))
        j0 = max(0, math.ceil(min(zs) - g0 - 1e-3)); j1 = min(RES - 1, math.floor(max(zs) - g0 + 1e-3))
        if i1 < i0 or j1 < j0: continue
        d = (Bv[2] - C[2]) * (A[0] - C[0]) + (C[0] - Bv[0]) * (A[2] - C[2])
        if abs(d) < 1e-12: continue
        gx, gz = np.meshgrid(np.arange(i0, i1 + 1) + g0, np.arange(j0, j1 + 1) + g0)
        l1 = ((Bv[2] - C[2]) * (gx - C[0]) + (C[0] - Bv[0]) * (gz - C[2])) / d
        l2 = ((C[2] - A[2]) * (gx - C[0]) + (A[0] - C[0]) * (gz - C[2])) / d
        l3 = 1 - l1 - l2
        ok = (l1 >= -1e-4) & (l2 >= -1e-4) & (l3 >= -1e-4)
        if not ok.any(): continue
        jj, ii = np.nonzero(ok); jj = jj + j0; ii = ii + i0
        h = l1[ok] * A[1] + l2[ok] * Bv[1] + l3[ok] * C[1]
        np.maximum.at(top, (jj, ii), h); np.minimum.at(bot, (jj, ii), h); np.add.at(cnt, (jj, ii), 1)
    return top, bot, cnt


def tile_ter(tile):
    B = read_bindings()
    lv = read_level(os.path.join(DF, "level", tile.lower() + ".lvl"))
    terr = [o for o in lv["objects"] if B.get(o["type"], {}).get("mesh", "").endswith(".ter")]
    return terr[0]["pos"], read_terrain(os.path.join(DF, "mesh", B[terr[0]["type"]]["mesh"]))


def audit(tile):
    try:
        origin, ter = tile_ter(tile)
        top, bot, cnt = raster_layers(ter)
        H = np.fromfile(os.path.join(EXPORT, tile, "heights.f32"), "<f4").reshape(RES, RES).astype(np.float64) - origin[1]
        cov = cnt > 0
        edge = np.zeros((RES, RES), bool); edge[:2] = edge[-2:] = True; edge[:, :2] = edge[:, -2:] = True
        unc_edge = int((~cov & edge).sum()); unc_in = int((~cov & ~edge).sum())
        layered = cov & (top - bot > 1.0)
        wrong = cov & (np.abs(H - top) > 1.0)
        Hp = np.pad(H, 1, mode="edge")
        nb = np.stack([Hp[1 + dy:RES + 1 + dy, 1 + dx:RES + 1 + dx] for dy in (-1, 0, 1) for dx in (-1, 0, 1)])
        spikes = np.abs(H - np.median(nb, 0)) > 3.0
        gy, gx = np.gradient(H); steep = np.hypot(gx, gy) > math.tan(math.radians(60))
        row = dict(tile=tile, uncovered_edge=unc_edge, uncovered_inner=unc_in, layered=int(layered.sum()),
                   wrong=int(wrong.sum()), wrong_max=round(float(np.abs(H - top)[wrong].max()) if wrong.any() else 0, 1),
                   spikes=int(spikes.sum()), steep=int(steep.sum()), hmin=round(float(H.min() + origin[1]), 1), hmax=round(float(H.max() + origin[1]), 1))
        if unc_in or layered.any() or wrong.any() or spikes.sum() > 20:
            os.makedirs(MASKS, exist_ok=True)
            np.savez_compressed(os.path.join(MASKS, tile + ".npz"), uncovered=~cov, layered=layered, wrong=wrong, spikes=spikes, top=top.astype(np.float32), bot=bot.astype(np.float32))
        return row
    except Exception as e:
        return dict(tile=tile, error=str(e))


def seams(rows):
    """Exported heights along shared tile edges (world grid)."""
    org = {}
    for f in glob.glob(os.path.join(EXPORT, "*", "meta.json")):
        m = json.load(open(f))
        if not m.get("ocean"): org[(round(m["corner_x"]), round(m["corner_z"]))] = m["tile"]
    H = lambda t: np.fromfile(os.path.join(EXPORT, t, "heights.f32"), "<f4").reshape(RES, RES)
    by = {r["tile"]: r for r in rows}
    for (cx, cz), t in org.items():
        if t not in by: continue
        a = H(t)
        e = org.get((cx + 1024, cz)); n = org.get((cx, cz + 1024))
        if e: by[t]["seam_e"] = round(float(np.abs(a[:, -1] - H(e)[:, 0]).max()), 2)
        if n: by[t]["seam_n"] = round(float(np.abs(a[-1, :] - H(n)[0, :]).max()), 2)


if __name__ == "__main__":
    tiles = sys.argv[1:] or sorted(os.path.basename(os.path.dirname(f)) for f in glob.glob(os.path.join(EXPORT, "*", "meta.json")) if not json.load(open(f)).get("ocean"))
    with Pool(20) as pool: rows = pool.map(audit, tiles, chunksize=1)
    seams(rows)
    keys = ["tile", "uncovered_edge", "uncovered_inner", "layered", "wrong", "wrong_max", "spikes", "steep", "seam_e", "seam_n", "hmin", "hmax", "error"]
    out = str(dfi.UNITY_WORLD / "Logs" / "terrain_audit.csv"); os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", newline="") as f:
        w = csv.DictWriter(f, keys); w.writeheader(); [w.writerow(r) for r in rows]
    ok = [r for r in rows if "error" not in r]
    tot = lambda k: sum(r.get(k, 0) or 0 for r in ok)
    print("tiles %d (errors %d)" % (len(ok), len(rows) - len(ok)))
    for k in ("uncovered_edge", "uncovered_inner", "layered", "wrong", "spikes", "steep"):
        print("%-16s total %9d  tiles>0 %3d  worst %s" % (k, tot(k), sum(1 for r in ok if r.get(k)), sorted(ok, key=lambda r: -(r.get(k) or 0))[:6] and [(r["tile"], r.get(k)) for r in sorted(ok, key=lambda r: -(r.get(k) or 0))[:6]]))
    for k in ("seam_e", "seam_n"):
        s = sorted((r for r in ok if r.get(k) is not None), key=lambda r: -r[k])
        print("%-16s >0.1 m: %d  worst %s" % (k, sum(1 for r in s if r[k] > 0.1), [(r["tile"], r[k]) for r in s[:8]]))
