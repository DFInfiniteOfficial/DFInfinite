r"""Task 2: buildings / props / rocks / trees / bushes on land tiles vs the visible ground of the Unity world.
Per object: base = lowest model point (position + rotated bounds; exported OBJ bounds for buildings / props, the real
mesh extents for vegetation / rocks), top = highest point, footprint = model-space grid over the bounds' X/Z at the
base (trees / bushes: trunk base = position plus a 0.5 m ring). Visible ground per footprint sample = Unity heightmap,
or Darkfall's own triangles (layer nearest to the base) inside patch holes / cavern tiles.
Flags
  lower_layer  base sits on Darkfall's LOWER TIN layer (cave floor / under an arch, gap >= 2.5 m) outside any patch
               hole, so the heightmap (top layer) covers it by >= 1.5 m
  buried       top below the visible ground over >= 90 % of the footprint (invisible)
  floating     base > 0.5 m above the visible ground over >= 75 % of the footprint (trees / bushes: every sample),
               not standing on another object (AABB support test) and not a hanging / attached / water-borne kind
  sunk_trunk   trees / bushes: trunk base > 2 m under the ground (part of the trunk swallowed)
Each flag is also evaluated against Darkfall's TIN alone (df_*): if the original had the same problem the cause is
"darkfall_data", else the export / heightmap.
python -I ground_check.py -> reports\audit2\ground_problems.csv, ground_by_mesh.csv, ground_counts.json"""
import os, sys, re, csv, json, collections
import numpy as np
from multiprocessing import Pool
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import world as W

CATS = ("building", "prop", "rock", "tree", "bush")
ROCKLIKE = re.compile(r"^(rock|cliff|stone|boulder)|_rock|rock\d|_cliff|pebble|monolith", re.I)
HANGING = re.compile(r"lamp|lantern|chandelier|torch|banner|flag|sign|hang|rope|chain|cobweb|web_|window|door|roof|beam|"
                     r"balcon|shelf|shelves|wall_|_wall|bridge|boat|ship|dock|pier|raft|buoy|cloud|bird|light_?beam|"
                     r"glow|fx_|particle|plank|scaffold|railing|gallery|ceiling|hook|cage|vine|ivy|moss_hang|stalactite|"
                     r"waterfall|portal|bell|fan_|pod|canopy|net_|drape|curtain|_arch|arch_|platform|walkway|stair|ladder", re.I)
SUNK_OK = re.compile(r"foundation|base|ground|floor|road|path|street|tile|plate|groundsheet|carpet|rug|decal|dirt|mud|"
                     r"rubble|debris|pile|grave|crater|trench|pit|well|stump|root|grass|moss|leaves|leaf|puddle", re.I)


def mesh_bounds(name):
    m = W.mesh(name)
    if m is None or len(m[0]) == 0: return None
    return m[0].min(0), m[0].max(0)


def footprint_grid(n):
    t = (np.arange(n) + 0.5) / n
    a, b = np.meshgrid(t, t); return a.ravel(), b.ravel()


def check(t):
    T = W.tile(t)
    if T.ocean: return [], {}
    P = [r for r in W.placements(t) if r["category"] in CATS]
    if not P: return [], {}
    N = len(P)
    cat = np.array([r["category"] for r in P], object)
    names = [r["mesh"] for r in P]
    kind = np.array([("rock" if (c == "prop" and ROCKLIKE.search(m)) else c) for c, m in zip(cat, names)], object)
    pos = np.array([[float(r["x"]), float(r["y"]), float(r["z"])] for r in P])
    q = np.array([[float(r[k]) for k in ("qx", "qy", "qz", "qw")] for r in P])
    bmin = np.array([[float(r["bmin_x"]), float(r["bmin_y"]), float(r["bmin_z"])] for r in P])
    bmax = np.array([[float(r["bmax_x"]), float(r["bmax_y"]), float(r["bmax_z"])] for r in P])
    src = np.array(["csv"] * N, object)
    for i, (c, m) in enumerate(zip(cat, names)):
        if c in ("building", "prop"):
            b = mesh_bounds(m)
            if b is not None: bmin[i], bmax[i] = b; src[i] = "obj"
    R = np.stack([W.quat_matrix(*qq) for qq in q])                       # (N,3,3)
    corners = np.stack(np.meshgrid([0, 1], [0, 1], [0, 1], indexing="ij"), -1).reshape(8, 3)
    C = bmin[:, None, :] + corners[None] * (bmax - bmin)[:, None, :]     # (N,8,3) model
    Cw = np.einsum("nij,nkj->nki", R, C) + pos[:, None, :]
    base = Cw[:, :, 1].min(1); topy = Cw[:, :, 1].max(1)
    veg = np.isin(kind, ("tree", "bush"))
    base = np.where(veg, pos[:, 1], base)
    height = topy - base
    aabb_min = Cw.min(1); aabb_max = Cw.max(1)
    # footprint samples
    ext = np.maximum(bmax[:, 0] - bmin[:, 0], bmax[:, 2] - bmin[:, 2])
    nmax = 7; a, b = footprint_grid(nmax); NS = len(a)
    M = np.stack([bmin[:, 0, None] + a[None] * (bmax - bmin)[:, 0, None], np.repeat(bmin[:, 1, None], NS, 1),
                  bmin[:, 2, None] + b[None] * (bmax - bmin)[:, 2, None]], -1)   # (N,NS,3)
    Sw = np.einsum("nij,nkj->nki", R, M) + pos[:, None, :]
    ring = np.array([[0, 0]] + [[0.5 * np.cos(k), 0.5 * np.sin(k)] for k in np.linspace(0, 2 * np.pi, 9)[:-1]])
    vegS = pos[:, None, [0, 2]] + ring[None]                              # (N,9,2)
    small = ext < 1.0
    xs = np.where(veg[:, None], np.concatenate([vegS[:, :, 0], np.repeat(vegS[:, :1, 0], NS - 9, 1)], 1), Sw[:, :, 0])
    zs = np.where(veg[:, None], np.concatenate([vegS[:, :, 1], np.repeat(vegS[:, :1, 1], NS - 9, 1)], 1), Sw[:, :, 2])
    g = W.sample(xs.ravel(), zs.ravel())
    sh = (N, NS)
    H = g["H"].reshape(sh); hole = g["hole"].reshape(sh); ocean = g["ocean"].reshape(sh)
    st = W.tin_stats(xs.ravel(), zs.ravel(), np.repeat(base, NS), 0.05)
    near = st["near"].reshape(sh); top = st["top"].reshape(sh); cnt = st["n"].reshape(sh)
    B = base[:, None]; TOPY = topy[:, None]
    with np.errstate(invalid="ignore"):
        df_g = near                                                                   # Darkfall: surface nearest to the base
        vis = np.where(hole, df_g, H)                                                 # Unity visible ground
        valid = np.isfinite(vis) & ~ocean
        nval = np.maximum(valid.sum(1), 1)
        frac = lambda m: (m & valid).sum(1) / nval
        gap = B - vis; gap_df = B - df_g
        f_float = frac(gap > 0.5); f_float_df = frac(gap_df > 0.5)
        f_bur = frac(TOPY < vis - 0.05); f_bur_df = frac(TOPY < df_g - 0.05)
        lowm = ~hole & (cnt >= 2) & (top - near > 2.5) & (B - near > -1.5) & (B - near < 1.0) & (H - B > 1.5)
        f_low = frac(lowm)
        f_low_patch = frac(hole & (cnt >= 2) & (top - near > 2.5) & (B - near > -1.5) & (B - near < 1.0) & (H - B > 1.5))
        gapm = np.where(valid, gap, np.nan)
        med_gap = np.nanmedian(gapm, 1); min_gap = np.nanmin(np.where(valid, gap, np.inf), 1)
        med_cover = np.nanmedian(np.where(lowm, H - B, np.nan), 1)
        hm_vs_tin = np.nanmedian(np.where(valid & ~hole, H - top, np.nan), 1)
        in_hole = (hole & valid).sum(1) / nval
    anyvalid = valid.any(1)
    # support test for floating candidates: standing on / inside another object's world AABB
    is_float = np.where(veg, (min_gap > 0.5) & anyvalid, (f_float >= 0.75) & anyvalid)
    hang = np.array([bool(HANGING.search(m)) for m in names])
    supported = np.zeros(N, bool)
    cand = np.nonzero(is_float)[0]
    hosts = np.nonzero(np.isin(cat, ("building", "prop", "rock")) & (height > 0.3))[0]
    if len(cand) and len(hosts):
        px = np.where(veg[cand], pos[cand, 0], (aabb_min[cand, 0] + aabb_max[cand, 0]) / 2)
        pz = np.where(veg[cand], pos[cand, 2], (aabb_min[cand, 2] + aabb_max[cand, 2]) / 2)
        hmn = aabb_min[hosts]; hmx = aabb_max[hosts]
        for k0 in range(0, len(cand), 512):
            s = slice(k0, k0 + 512)
            inside = ((px[s, None] >= hmn[None, :, 0] - 0.3) & (px[s, None] <= hmx[None, :, 0] + 0.3) &
                      (pz[s, None] >= hmn[None, :, 2] - 0.3) & (pz[s, None] <= hmx[None, :, 2] + 0.3) &
                      (base[cand[s], None] >= hmn[None, :, 1] - 0.5) & (base[cand[s], None] <= hmx[None, :, 1] + 0.5) &
                      (hosts[None, :] != cand[s, None]))
            supported[cand[s]] = inside.any(1)
    rows, counts = [], collections.Counter()
    for i in range(N):
        if not anyvalid[i]: counts[(kind[i], "no_ground")] += 1; continue
        k = kind[i]; nm = names[i]; flag = cause = ""; sev = 0.0
        if f_low[i] >= 0.5:
            flag = "lower_layer"; cause = "heightmap_covers_cave_floor"; sev = float(med_cover[i])
        elif f_bur[i] >= 0.9:
            flag = "buried"; cause = "darkfall_data" if f_bur_df[i] >= 0.9 else ("heightmap_above_tin" if hm_vs_tin[i] > 0.3 else "export_other")
            sev = float(np.nanmedian(np.where(valid[i], vis[i] - topy[i], np.nan)))
        elif is_float[i] and not supported[i] and not hang[i]:
            flag = "floating"
            dff = (min(gap_df[i][valid[i]]) > 0.5) if veg[i] else f_float_df[i] >= 0.75
            cause = "darkfall_data" if dff else ("heightmap_below_tin" if hm_vs_tin[i] < -0.3 else ("patch_layer" if in_hole[i] > 0.5 else "export_other"))
            sev = float(med_gap[i])
        elif veg[i] and med_gap[i] < -2.0:
            flag = "sunk_trunk"; cause = "darkfall_data" if np.nanmedian(gap_df[i][valid[i]]) < -2.0 else ("heightmap_above_tin" if hm_vs_tin[i] > 0.3 else "export_other")
            sev = float(-med_gap[i])
        elif is_float[i] and (supported[i] or hang[i]):
            counts[(k, "floating_exempt")] += 1; continue
        if f_low_patch[i] >= 0.5: counts[(k, "lower_layer_in_patch_ok")] += 1
        if not flag: counts[(k, "ok")] += 1; continue
        if flag == "buried" and k == "rock": pass
        expected = (flag == "buried" and (bool(SUNK_OK.search(nm)) or k == "rock")) or (flag == "sunk_trunk" and k == "bush")
        counts[(k, flag)] += 1
        sx, sz = (pos[i, 0], pos[i, 2]) if veg[i] else ((aabb_min[i, 0] + aabb_max[i, 0]) / 2, (aabb_min[i, 2] + aabb_max[i, 2]) / 2)
        rows.append(dict(tile=t, category=cat[i], kind=k, mesh=nm, guid=P[i]["guid"], flag=flag, cause=cause, expected_sunk=int(expected),
                         severity_m=round(sev, 2), x=round(float(sx), 2), y=round(float(base[i]), 2), z=round(float(sz), 2),
                         px=P[i]["x"], py=P[i]["y"], pz=P[i]["z"], height=round(float(height[i]), 2), extent=round(float(ext[i]), 2),
                         base=round(float(base[i]), 2), top=round(float(topy[i]), 2),
                         ground_med=round(float(np.nanmedian(np.where(valid[i], vis[i], np.nan))), 2),
                         tin_top_med=round(float(np.nanmedian(top[i])), 2) if np.isfinite(top[i]).any() else "",
                         tin_near_med=round(float(np.nanmedian(near[i])), 2) if np.isfinite(near[i]).any() else "",
                         f_float=round(float(f_float[i]), 2), f_float_df=round(float(f_float_df[i]), 2), f_buried=round(float(f_bur[i]), 2),
                         f_lower=round(float(f_low[i]), 2), in_hole=round(float(in_hole[i]), 2),
                         heightmap_minus_tin=round(float(hm_vs_tin[i]), 2) if np.isfinite(hm_vs_tin[i]) else "",
                         bounds_src=src[i], cavern=int(T.cavern)))
    return rows, dict(("%s|%s" % kk, v) for kk, v in counts.items())


if __name__ == "__main__":
    tiles = sys.argv[1:] or W.land_tiles()
    with Pool(20) as p: res = p.map(check, tiles, chunksize=2)
    rows = [r for rr, _ in res for r in rr]
    counts = collections.Counter()
    for _, c in res: counts.update(c)
    os.makedirs(W.REPORTS, exist_ok=True)
    keys = list(rows[0].keys())
    rows.sort(key=lambda r: (r["flag"], -abs(r["severity_m"]) * np.log1p(max(r["height"], r["extent"]))))
    with open(os.path.join(W.REPORTS, "ground_problems.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, keys); w.writeheader(); w.writerows(rows)
    agg = collections.defaultdict(lambda: [0, 0.0, collections.Counter(), ""])
    for r in rows:
        a = agg[(r["flag"], r["kind"], r["mesh"])]; a[0] += 1; a[1] = max(a[1], abs(r["severity_m"])); a[2][r["cause"]] += 1
        a[3] = a[3] or "%s (%.1f, %.1f, %.1f)" % (r["tile"], r["x"], r["y"], r["z"])
    with open(os.path.join(W.REPORTS, "ground_by_mesh.csv"), "w", newline="") as f:
        w = csv.writer(f); w.writerow(["flag", "kind", "mesh", "count", "max_severity_m", "causes", "example"])
        for (fl, k, m), a in sorted(agg.items(), key=lambda kv: (kv[0][0], -kv[1][0])):
            w.writerow([fl, k, m, a[0], round(a[1], 2), "; ".join("%s=%d" % kv for kv in a[2].most_common()), a[3]])
    json.dump(dict(sorted(counts.items())), open(os.path.join(W.REPORTS, "ground_counts.json"), "w"), indent=1)
    print(len(rows), "flagged")
    print(collections.Counter((r["flag"], r["kind"], r["cause"]) for r in rows).most_common(40))
