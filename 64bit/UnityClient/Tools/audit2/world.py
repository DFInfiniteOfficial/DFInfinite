r"""Shared helpers for the audit2 scripts: tile index, per-tile ground data (Unity heightmap + patch holes + Darkfall TIN
layers from cache\<T>.npz) and vectorised world-space ground sampling. Read-only on 64bit\UnityClient\World."""
import os, json, glob, math, csv
import numpy as np
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
EXPORT = str(dfi.UNITY_WORLD / "Export"); MESHES = os.path.join(EXPORT, "_shared", "meshes")
HERE = os.path.dirname(os.path.abspath(__file__)); CACHE = os.path.join(HERE, "cache")
REPORTS = str(dfi.UNITY / "reports" / "audit2")
RES = 1025

_index = None
def index():
    """{tile: meta} for every exported tile + {(ix, iz): tile} lookup by 1024 m cell."""
    global _index
    if _index is None:
        metas, cell = {}, {}
        for f in glob.glob(os.path.join(EXPORT, "*", "meta.json")):
            m = json.load(open(f)); t = m["tile"].upper(); metas[t] = m
            cell[(int(math.floor(m["corner_x"] / 1024 + 0.5)), int(math.floor(m["corner_z"] / 1024 + 0.5)))] = t
        _index = (metas, cell)
    return _index

class Tile:
    def __init__(self, t):
        metas, _ = index(); m = metas[t]; self.name = t; self.meta = m
        self.cx, self.cz = m["corner_x"], m["corner_z"]
        self.ocean = bool(m.get("ocean")); self.cavern = bool(m.get("cavern"))
        d = os.path.join(EXPORT, t)
        hp = os.path.join(d, "heights.f32")
        self.H = np.fromfile(hp, "<f4").reshape(RES, RES) if (not self.ocean and os.path.exists(hp)) else None
        hp = os.path.join(d, "patch_holes.u8")
        self.holes = np.fromfile(hp, np.uint8).reshape(1024, 1024).astype(bool) if os.path.exists(hp) else None
        lp = os.path.join(CACHE, t + ".npz")
        if os.path.exists(lp):
            z = np.load(lp); self.top, self.bot, self.cnt = z["top"], z["bot"], z["cnt"]
        else:
            self.top = self.bot = self.cnt = None

_tiles = {}
def tile(t):
    if t not in _tiles:
        if len(_tiles) > 24: _tiles.clear()
        _tiles[t] = Tile(t)
    return _tiles[t]

def tile_of(x, z):
    _, cell = index()
    return cell.get((int(math.floor(x / 1024)), int(math.floor(z / 1024))))

def sample(x, z):
    """Ground at world points. Returns dict of arrays:
       H    Unity heightmap (bilinear; nan on ocean / missing)
       hole True where the Unity terrain has a hole (patch quad) or the tile is a cavern tile (whole Darkfall mesh)
       top, bot, cnt  Darkfall TIN layers (nearest 1 m grid point; nan / 0 where the TIN has no triangle)
       ocean True on ocean tiles"""
    x = np.asarray(x, np.float64); z = np.asarray(z, np.float64); n = x.size
    out = dict(H=np.full(n, np.nan), hole=np.zeros(n, bool), top=np.full(n, np.nan), bot=np.full(n, np.nan),
               cnt=np.zeros(n, np.int16), ocean=np.zeros(n, bool), tile=np.full(n, "", object))
    ix = np.floor(x / 1024).astype(int); iz = np.floor(z / 1024).astype(int)
    _, cell = index()
    for key in set(zip(ix.tolist(), iz.tolist())):
        sel = np.nonzero((ix == key[0]) & (iz == key[1]))[0]
        t = cell.get(key)
        if t is None: continue
        T = tile(t); out["tile"][sel] = t
        if T.ocean: out["ocean"][sel] = True; continue
        u = np.clip(x[sel] - T.cx, 0, 1024 - 1e-6); v = np.clip(z[sel] - T.cz, 0, 1024 - 1e-6)
        i0 = np.floor(u).astype(int); j0 = np.floor(v).astype(int); fu = u - i0; fv = v - j0
        if T.H is not None:
            H = T.H
            out["H"][sel] = (H[j0, i0] * (1 - fu) * (1 - fv) + H[j0, i0 + 1] * fu * (1 - fv) +
                             H[j0 + 1, i0] * (1 - fu) * fv + H[j0 + 1, i0 + 1] * fu * fv)
        if T.cavern: out["hole"][sel] = True
        elif T.holes is not None: out["hole"][sel] = T.holes[j0, i0]
        if T.top is not None:
            gi = np.rint(u).astype(int); gj = np.rint(v).astype(int)
            out["top"][sel] = T.top[gj, gi]; out["bot"][sel] = T.bot[gj, gi]; out["cnt"][sel] = T.cnt[gj, gi]
        elif T.H is not None:   # no TIN cache: assume single layer = heightmap
            out["top"][sel] = out["H"][sel]; out["bot"][sel] = out["H"][sel]; out["cnt"][sel] = 1
    return out

def quat_matrix(qx, qy, qz, qw):
    """Unity quaternion -> 3x3 column-vector rotation (world = R @ v)."""
    return np.array([[1 - 2 * (qy * qy + qz * qz), 2 * (qx * qy - qz * qw), 2 * (qx * qz + qy * qw)],
                     [2 * (qx * qy + qz * qw), 1 - 2 * (qx * qx + qz * qz), 2 * (qy * qz - qx * qw)],
                     [2 * (qx * qz - qy * qw), 2 * (qy * qz + qx * qw), 1 - 2 * (qx * qx + qy * qy)]])

_mesh = {}
def mesh(name):
    """(V Darkfall model space (OBJ X negated back), F int triangles) or None."""
    if name in _mesh: return _mesh[name]
    p = os.path.join(MESHES, name + ".obj"); r = None
    if os.path.exists(p):
        V, F = [], []
        for l in open(p):
            if l.startswith("v "): a = l.split(); V.append((-float(a[1]), float(a[2]), float(a[3])))
            elif l.startswith("f "):
                ids = [int(s.split("/")[0]) for s in l.split()[1:]]
                for k in range(1, len(ids) - 1): F.append((ids[0], ids[k], ids[k + 1]))
        if V:
            V = np.array(V); F = np.array(F, int) - 1 if F else np.zeros((0, 3), int)
            F = np.where(F < 0, F + len(V) + 1, F)
            r = (V, F)
    if len(_mesh) > 400: _mesh.clear()
    _mesh[name] = r
    return r

def placements(t):
    p = os.path.join(EXPORT, t, "placements.csv")
    return list(csv.DictReader(open(p))) if os.path.exists(p) else []

def land_tiles():
    metas, _ = index()
    return sorted(t for t, m in metas.items() if not m.get("ocean"))


# ---------------- exact Darkfall TIN queries (every layer, not just top / bottom) ----------------
import sys as _sys
_sys.path.insert(0, str(dfi.UNITY_WORLD / "Tools"))
_B = None; _tins = {}
CELL = 4.0

class Tin:
    def __init__(self, t):
        global _B
        import dfread
        if _B is None: _B = dfread.read_bindings()
        lv = dfread.read_level(os.path.join(dfread.DF, "level", t.lower() + ".lvl"))
        terr = [o for o in lv["objects"] if _B.get(o["type"], {}).get("mesh", "").endswith(".ter")]
        ter = dfread.read_terrain(os.path.join(dfread.DF, "mesh", _B[terr[0]["type"]]["mesh"]))
        P = ter["v"]["p"].astype(np.float64) + np.array(terr[0]["pos"], np.float64)
        T = ter["idx"].astype(np.int64)
        A, Bv, C = P[T[:, 0]], P[T[:, 1]], P[T[:, 2]]
        d = (Bv[:, 2] - C[:, 2]) * (A[:, 0] - C[:, 0]) + (C[:, 0] - Bv[:, 0]) * (A[:, 2] - C[:, 2])
        ok = np.abs(d) > 1e-9
        self.A, self.B, self.C, self.d = A[ok], Bv[ok], C[ok], d[ok]
        X = np.stack([self.A[:, 0], self.B[:, 0], self.C[:, 0]], 1); Z = np.stack([self.A[:, 2], self.B[:, 2], self.C[:, 2]], 1)
        cx0 = np.floor(X.min(1) / CELL).astype(np.int64); cx1 = np.floor(X.max(1) / CELL).astype(np.int64)
        cz0 = np.floor(Z.min(1) / CELL).astype(np.int64); cz1 = np.floor(Z.max(1) / CELL).astype(np.int64)
        span = int(max((cx1 - cx0).max(), (cz1 - cz0).max())) + 1
        keys, tris = [], []
        ids = np.arange(len(cx0))
        for dx in range(span):
            mx = cx0 + dx <= cx1
            if not mx.any(): break
            for dz in range(span):
                m = mx & (cz0 + dz <= cz1)
                if not m.any(): break
                keys.append(self.key(cx0[m] + dx, cz0[m] + dz)); tris.append(ids[m])
        keys = np.concatenate(keys); tris = np.concatenate(tris)
        o = np.argsort(keys, kind="stable"); self.keys = keys[o]; self.tris = tris[o]

    @staticmethod
    def key(cx, cz): return cx * 1_000_003 + cz

    def query(self, x, z):
        """All TIN surface heights at points: (point index array, height array)."""
        k = self.key(np.floor(x / CELL).astype(np.int64), np.floor(z / CELL).astype(np.int64))
        lo = np.searchsorted(self.keys, k, "left"); hi = np.searchsorted(self.keys, k, "right")
        n = hi - lo
        pi = np.repeat(np.arange(len(x)), n)
        if len(pi) == 0: return pi, np.zeros(0)
        start = np.repeat(lo - np.r_[0, np.cumsum(n)[:-1]], n) + np.arange(len(pi))
        tri = self.tris[start]
        A, B, C, d = self.A[tri], self.B[tri], self.C[tri], self.d[tri]
        gx, gz = x[pi], z[pi]
        l1 = ((B[:, 2] - C[:, 2]) * (gx - C[:, 0]) + (C[:, 0] - B[:, 0]) * (gz - C[:, 2])) / d
        l2 = ((C[:, 2] - A[:, 2]) * (gx - C[:, 0]) + (A[:, 0] - C[:, 0]) * (gz - C[:, 2])) / d
        l3 = 1 - l1 - l2
        ok = (l1 >= -1e-5) & (l2 >= -1e-5) & (l3 >= -1e-5)
        h = l1[ok] * A[ok, 1] + l2[ok] * B[ok, 1] + l3[ok] * C[ok, 1]
        return pi[ok], h

def tin(t):
    if t not in _tins:
        if len(_tins) > 12: _tins.clear()
        try: _tins[t] = Tin(t)
        except Exception: _tins[t] = None
    return _tins[t]

def tin_query(x, z):
    """All Darkfall TIN surface heights at world points (any tile): (point index, height)."""
    x = np.asarray(x, np.float64); z = np.asarray(z, np.float64)
    ix = np.floor(x / 1024).astype(int); iz = np.floor(z / 1024).astype(int)
    _, cell = index(); P, Hs = [], []
    for key in set(zip(ix.tolist(), iz.tolist())):
        t = cell.get(key)
        if t is None or index()[0][t].get("ocean"): continue
        sel = np.nonzero((ix == key[0]) & (iz == key[1]))[0]
        T = tin(t)
        if T is None: continue
        pi, h = T.query(x[sel], z[sel]); P.append(sel[pi]); Hs.append(h)
    if not P: return np.zeros(0, int), np.zeros(0)
    return np.concatenate(P), np.concatenate(Hs)

def tin_stats(x, z, y, tol=0.05):
    """Per point vs Darkfall's TIN: below = highest surface <= y + tol, above = lowest surface > y + tol,
    nearest = surface nearest to y, top = highest surface, n = surfaces (nan / 0 where the TIN has none)."""
    n = len(x); pi, h = tin_query(x, z); yy = np.asarray(y, np.float64)
    below = np.full(n, -np.inf); above = np.full(n, np.inf); top = np.full(n, -np.inf); cnt = np.zeros(n, int)
    near = np.full(n, np.nan); best = np.full(n, np.inf)
    if len(pi):
        m = h <= yy[pi] + tol
        np.maximum.at(below, pi[m], h[m]); np.minimum.at(above, pi[~m], h[~m]); np.maximum.at(top, pi, h); np.add.at(cnt, pi, 1)
        dd = np.abs(h - yy[pi]); np.minimum.at(best, pi, dd)
        hit = dd <= best[pi]; near[pi[hit]] = h[hit]
    fix = lambda a: np.where(np.isfinite(a), a, np.nan)
    return dict(below=fix(below), above=fix(above), top=fix(top), near=near, n=cnt)
