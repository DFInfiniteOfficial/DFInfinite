r"""Task 1: every non-sea water placement on land tiles vs the CURRENT visible ground of the Unity world.
The water mesh itself (Export\_shared\meshes\<mesh>.obj placed with position + rotation) is sampled on a lattice
(<= 1 m, coarser for huge meshes), reduced to its top surface, and its boundary edges are sampled every ~0.5 m.
Visible ground = Unity heightmap, or Darkfall's own triangles (top / bottom layer) where the terrain has a patch hole
or the tile is a cavern tile. The same test against Darkfall's TIN alone tells whether the original game hid it too.
python -I water_check.py -> reports\audit2\water_objects.csv, water_problems.csv, water_by_mesh.csv"""
import os, sys, json, csv, collections
import numpy as np
from multiprocessing import Pool
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import world as W
TYPES = json.load(open(W.dfi.UNITY_WORLD / "Tools" / "ref" / "water_types.json"))
EPS = 0.05; FLOAT = 0.5
import re
EFFECT = re.compile(r"steam|mist|splash|wheel|smoke|fog|chimney|spray|foam|drip|bubble", re.I)
CONTAINED = re.compile(r"fountain|well|trough|basin|bath|pool|tub|barrel|bucket|cauldron|market|blacksmith|forge|pit_water|captive|aqueduct|channel|canal|sewer", re.I)


def lattice(P, F, step):
    A, B, C = P[F[:, 0]], P[F[:, 1]], P[F[:, 2]]
    e = np.maximum.reduce([np.linalg.norm((B - A)[:, [0, 2]], axis=1), np.linalg.norm((C - B)[:, [0, 2]], axis=1),
                           np.linalg.norm((A - C)[:, [0, 2]], axis=1)])
    k = np.clip(np.ceil(e / step), 1, 400).astype(int); out = [P]
    for kk in np.unique(k):
        sel = k == kk
        a, b = np.meshgrid(np.arange(kk + 1), np.arange(kk + 1)); m = a + b <= kk
        l1 = a[m] / kk; l2 = b[m] / kk; l3 = 1 - l1 - l2
        pts = A[sel][:, None] * l1[None, :, None] + B[sel][:, None] * l2[None, :, None] + C[sel][:, None] * l3[None, :, None]
        out.append(pts.reshape(-1, 3))
    return np.concatenate(out)


def top_surface(S, cell):
    key = np.floor(S[:, 0] / cell).astype(np.int64) * 10_000_000 + np.floor(S[:, 2] / cell).astype(np.int64)
    o = np.lexsort((-S[:, 1], key)); key = key[o]; S = S[o]
    first = np.r_[True, key[1:] != key[:-1]]
    return S[first]


def boundary(P, F, step=0.5):
    q = np.round(P * 100).astype(np.int64)
    _, inv = np.unique(q, axis=0, return_inverse=True); inv = inv.ravel(); Fw = inv[F]
    E = np.sort(np.concatenate([Fw[:, [0, 1]], Fw[:, [1, 2]], Fw[:, [2, 0]]]), 1)
    E = E[E[:, 0] != E[:, 1]]
    u, c = np.unique(E, axis=0, return_counts=True); be = u[c == 1]
    if len(be) == 0: return np.zeros((0, 3))
    rep = np.zeros(inv.max() + 1, int); rep[inv] = np.arange(len(inv)); Pw = P[rep]
    A, B = Pw[be[:, 0]], Pw[be[:, 1]]
    k = np.clip(np.ceil(np.linalg.norm((B - A)[:, [0, 2]], axis=1) / step), 1, 2000).astype(int); out = []
    for kk in np.unique(k):
        sel = k == kk; t = np.arange(kk) / kk
        out.append((A[sel][:, None] * (1 - t)[None, :, None] + B[sel][:, None] * t[None, :, None]).reshape(-1, 3))
    return np.concatenate(out)


def ground_eval(Pts):
    """Per point: unity_hidden, df_hidden, d_unity (water - visible ground below), d_df, cause code, raw samples.
    Darkfall side uses every TIN layer (exact triangle queries), Unity side the heightmap or, in patch holes /
    cavern tiles, the same Darkfall triangles."""
    x, z, y = Pts[:, 0], Pts[:, 2], Pts[:, 1]
    g = W.sample(x, z); st = W.tin_stats(x, z, y, EPS)
    H, hole = g["H"], g["hole"]
    with np.errstate(invalid="ignore"):
        df_hidden = (st["n"] > 0) & ~np.isfinite(st["below"])      # below every Darkfall surface
        d_df = y - st["below"]
        u_hidden = np.where(hole, df_hidden, np.isfinite(H) & (y < H - EPS))
        d_u = np.where(hole, d_df, y - H)
        cause = np.full(len(y), "", object)
        nh = ~hole & u_hidden
        cause[nh & (st["n"] == 0)] = "tin_gap"
        cause[nh & df_hidden] = "darkfall_data"
        ov = nh & ~df_hidden & (st["n"] > 0)
        cause[ov & np.isfinite(st["above"])] = "overhang_cave"
        cause[ov & ~np.isfinite(st["above"])] = "heightmap_above_tin"
        cause[hole & u_hidden] = "darkfall_data"
        cause[g["ocean"]] = ""
    g["tin_top"] = st["top"]; g["tin_above"] = st["above"]
    return u_hidden, df_hidden, d_u, d_df, cause, g


class WaterIndex:
    """Top-surface samples of every water object of a tile (incl. sea planes), to tell an edge that rests on other
    water (ripples, splashes, a lake plane on a sea plane) from one hanging in the air."""
    def __init__(self, items):
        self.ok = bool(items)
        if not self.ok: return
        P = np.concatenate([p for p, _ in items]); I = np.concatenate([np.full(len(p), i) for p, i in items])
        k = self.key(P[:, 0], P[:, 2]); o = np.argsort(k)
        self.k, self.y, self.i = k[o], P[o, 1], I[o]
    @staticmethod
    def key(x, z): return np.floor(x / 2).astype(np.int64) * 1_000_003 + np.floor(z / 2).astype(np.int64)
    def supported(self, Pts, me):
        out = np.zeros(len(Pts), bool)
        if not self.ok or not len(Pts): return out
        k = self.key(Pts[:, 0], Pts[:, 2]); lo = np.searchsorted(self.k, k, "left"); hi = np.searchsorted(self.k, k, "right")
        n = hi - lo; pi = np.repeat(np.arange(len(Pts)), n)
        if not len(pi): return out
        j = np.repeat(lo - np.r_[0, np.cumsum(n)[:-1]], n) + np.arange(len(pi))
        yy = Pts[pi, 1]
        m = (self.i[j] != me) & (self.y[j] >= yy - 1.5) & (self.y[j] <= yy + 0.3)
        out[pi[m]] = True
        return out


SEA = 214.838

def placed(r):
    mf = W.mesh(r["mesh"])
    if mf is None or len(mf[1]) == 0: return None
    V, F = mf
    R = W.quat_matrix(*(float(r[k]) for k in ("qx", "qy", "qz", "qw"))); s = float(r["scale"] or 1)
    return (V * s) @ R.T + np.array([float(r["x"]), float(r["y"]), float(r["z"])]), F


def check(t):
    rows = []; PL = W.placements(t); items = []
    for i, r in enumerate(PL):
        if r["mesh"] not in TYPES and r["category"] != "water": continue
        pf = placed(r)
        if pf is None: continue
        ext = np.ptp(pf[0][:, [0, 2]], 0)
        st = 8.0 if ext[0] * ext[1] > 2.5e5 else 1.0
        items.append((top_surface(lattice(pf[0], pf[1], st), st * 0.7), i))
    WI = WaterIndex(items)
    hb = [r for r in PL if r["category"] in ("building", "prop") and r["mesh"] not in TYPES]
    if hb:
        Cn = np.stack(np.meshgrid([0, 1], [0, 1], [0, 1], indexing="ij"), -1).reshape(8, 3)
        bx = []
        for r in hb:
            b0 = np.array([float(r[k]) for k in ("bmin_x", "bmin_y", "bmin_z")]); b1 = np.array([float(r[k]) for k in ("bmax_x", "bmax_y", "bmax_z")])
            mb = W.mesh(r["mesh"])
            if mb is not None and len(mb[0]): b0, b1 = mb[0].min(0), mb[0].max(0)
            Rr = W.quat_matrix(*(float(r[k]) for k in ("qx", "qy", "qz", "qw")))
            c = (b0 + Cn * (b1 - b0)) @ Rr.T + np.array([float(r["x"]), float(r["y"]), float(r["z"])])
            bx.append(np.r_[c.min(0), c.max(0)])
        HB = np.array(bx)
    else:
        HB = np.zeros((0, 6))

    def in_object(Pt):
        out = np.zeros(len(Pt), bool)
        for k0 in range(0, len(Pt), 2048):
            q = Pt[k0:k0 + 2048, None, :]
            out[k0:k0 + 2048] = ((q[..., 0] >= HB[None, :, 0] - 0.5) & (q[..., 0] <= HB[None, :, 3] + 0.5) & (q[..., 2] >= HB[None, :, 2] - 0.5) &
                                 (q[..., 2] <= HB[None, :, 5] + 0.5) & (q[..., 1] >= HB[None, :, 1] - 0.5) & (q[..., 1] <= HB[None, :, 4] + 0.5)).any(1)
        return out
    for wi, r in enumerate(PL):
        m = r["mesh"]; kind = TYPES.get(m, "unknown" if r["category"] == "water" else None)
        if kind is None or kind in ("sea", "surf"): continue  # sea = Crest at sea level, surf = hidden (Crest foam)
        mf = W.mesh(m)
        if mf is None or len(mf[1]) == 0:
            rows.append(dict(tile=t, mesh=m, kind=kind, category=r["category"], guid=r["guid"], status="no_mesh",
                             px=r["x"], py=r["y"], pz=r["z"])); continue
        P, F = placed(r)
        ext = np.ptp(P[:, [0, 2]], 0); area = ext[0] * ext[1]
        step = 1.0 if area < 4e4 else (2.0 if area < 2.5e5 else 4.0)
        if max(ext) < 4: step = 0.25
        S = top_surface(lattice(P, F, step), step * 0.7)
        Bd = boundary(P, F, max(0.25, step / 2))
        uh, dh, du, ddf, cause, g = ground_eval(S)
        land = ~g["ocean"]; n = int(land.sum())
        if n == 0: continue
        bf_u = bf_df = bmax = 0.0
        if len(Bd):
            _, _, bdu, bddf, _, bg = ground_eval(Bd)
            with np.errstate(invalid="ignore"):
                rest = WI.supported(Bd, wi) | in_object(Bd) | ((Bd[:, 1] >= SEA - 0.3) & (bg["H"] < SEA))   # on other water / the sea
            bdu = np.where(rest, 0.0, bdu); bddf = np.where(rest, 0.0, bddf)
            ol = ~bg["ocean"]
            if ol.any():
                with np.errstate(invalid="ignore"):
                    bf_u = float(np.mean(bdu[ol] > FLOAT)); bf_df = float(np.mean(bddf[ol] > FLOAT))
                    bmax = float(np.nanmax(bdu[ol])) if np.isfinite(bdu[ol]).any() else 0.0
        fh = float(uh[land].mean()); fdf = float(dh[land].mean())
        cc = collections.Counter(cause[land & uh])
        if fh >= 0.98: st = "hidden_full"
        elif fh >= 0.75: st = "hidden_mostly"
        elif bf_u >= 0.15 and EFFECT.search(m): st = "effect_ok"
        elif bf_u >= 0.15 and ("waterfall" in m.lower() or r["category"] != "water" or CONTAINED.search(m)): st = "floating_contained"
        elif bf_u >= 0.5: st = "floating"
        elif bf_u >= 0.15: st = "edge_floating"
        else: st = "ok"
        vis = land & ~uh
        with np.errstate(invalid="ignore"):
            dvis = float(np.nanmedian(du[vis])) if vis.any() and np.isfinite(du[vis]).any() else np.nan
            dall = float(np.nanmedian(du[land])) if np.isfinite(du[land]).any() else np.nan
        sel = (land & uh) if st.startswith("hidden") else land
        c = S[sel].mean(0)
        main = cc.most_common(1)[0][0] if cc else ""
        if st.startswith("hidden") and fdf >= 0.75 * fh: main = "darkfall_data"
        if st in ("floating", "edge_floating"):
            main = "darkfall_data" if bf_df >= 0.5 * bf_u else "heightmap_lower_than_tin"
        if "puddle" in m.lower() and np.isfinite(dall) and abs(dall) < 0.15:
            main = (main + "+" if main else "") + "ground_level_decal"
        rows.append(dict(tile=t, mesh=m, kind=kind, category=r["category"], guid=r["guid"], status=st, cause=main,
                         x=round(float(c[0]), 2), y=round(float(c[1]), 2), z=round(float(c[2]), 2),
                         px=r["x"], py=r["y"], pz=r["z"], samples=n, area_m2=round(float(n * (step * 0.7) ** 2)),
                         hidden_frac=round(fh, 3), df_hidden_frac=round(fdf, 3), edge_float_frac=round(bf_u, 3),
                         df_edge_float_frac=round(bf_df, 3), edge_float_max=round(bmax, 2),
                         median_d_all=round(dall, 2) if np.isfinite(dall) else "",
                         median_d_visible=round(dvis, 2) if np.isfinite(dvis) else "",
                         surface_ymin=round(float(S[:, 1].min()), 2), surface_ymax=round(float(S[:, 1].max()), 2),
                         in_hole_frac=round(float(g["hole"][land].mean()), 3),
                         cause_mix=";".join("%s:%d" % kv for kv in cc.most_common())))
    return rows


if __name__ == "__main__":
    tiles = sys.argv[1:] or W.land_tiles()
    with Pool(20) as p: res = p.map(check, tiles, chunksize=2)
    rows = [r for rr in res for r in rr]
    keys = list(max(rows, key=len).keys())
    os.makedirs(W.REPORTS, exist_ok=True)

    def dump(name, rr):
        with open(os.path.join(W.REPORTS, name), "w", newline="") as f:
            w = csv.DictWriter(f, keys, extrasaction="ignore"); w.writeheader(); w.writerows(rr)
    dump("water_objects.csv", rows)
    rank = {"hidden_full": 4, "hidden_mostly": 3, "floating": 2, "edge_floating": 1, "no_mesh": 0}
    prob = sorted((r for r in rows if r["status"] not in ("ok", "floating_contained", "effect_ok")), key=lambda r: (-rank.get(r["status"], 0), -(r.get("area_m2") or 0)))
    dump("water_problems.csv", prob)
    agg = collections.defaultdict(collections.Counter)
    for r in rows: agg[(r["mesh"], r["kind"])][r["status"] + "|" + r.get("cause", "")] += 1
    with open(os.path.join(W.REPORTS, "water_by_mesh.csv"), "w", newline="") as f:
        w = csv.writer(f); w.writerow(["mesh", "kind", "count", "problems", "status|cause counts"])
        for (m, k), c in sorted(agg.items(), key=lambda kv: -sum(v for s, v in kv[1].items() if not s.startswith(("ok", "floating_contained", "effect_ok")))):
            w.writerow([m, k, sum(c.values()), sum(v for s, v in c.items() if not s.startswith(("ok", "floating_contained", "effect_ok"))), "; ".join("%s=%d" % kv for kv in c.most_common())])
    print(len(rows), "water objects;", collections.Counter(r["status"] for r in rows))
    print(collections.Counter((r["status"], r.get("cause", "")) for r in prob).most_common(30))
