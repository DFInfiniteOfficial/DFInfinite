"""Darkfall tree / bush trunk collision at chest height.
Each type's static SFAABBTREECOLLISIONSCHEME (.sfc) is an AABB tree over the model's collision triangles; its id list
holds index-buffer offsets (triangle * 3) into the .sfm mesh - in practice the trunk subset, not the canopy.
Slicing those triangles at 0.5-2.5 m above the model's ground gives the trunk footprint players bump into.
python -I export_tree_trunks.py   -> ref/tree_trunks.json {"trunks": {mesh: [cx, cz, radius, ...]}, "no_collision": [...]}
  and ref/tree_profiles.txt (trunk centre + radius every metre up the trunk, for the fat-trunk trees)
Coordinates are Darkfall model space (the exporter negates X for the OBJ; the generator does the same)."""
import os, re, csv, glob, json, struct, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dfread import *
EXPORT = str(dfi.UNITY_WORLD / "Export")

def collision_tris(sfc, mesh):
    d = open(sfc, "rb").read()
    n = struct.unpack_from("<I", d, 3)[0]; off = 7 + n * 32
    cnt = struct.unpack_from("<I", d, off)[0]
    ids = np.array(struct.unpack_from("<%dI" % cnt, d, off + 4)) // 3
    m = read_mesh(mesh)
    return m["pos"][m["idx"][ids]]  # (tris, 3, 3)

def slice_at(T, h):
    pts = []
    for a, b in ((0, 1), (1, 2), (2, 0)):
        p, q = T[:, a], T[:, b]; dp, dq = p[:, 1] - h, q[:, 1] - h
        s = (dp * dq) < 0
        t = dp[s] / (dp[s] - dq[s]); pts.append(p[s] + (q[s] - p[s]) * t[:, None])
    return np.concatenate(pts)[:, [0, 2]] if pts else np.zeros((0, 2))

def profile(T, base):
    """Trunk centre + radius every metre, following the trunk upward (points far from the last centre are branches);
    stops where the trunk is lost. -> [[h, cx, cz, r], ...]"""
    cx, cz, r0 = base[0], base[1], base[2]; c = np.array([cx, cz]); r = r0; rows = []
    h = 0.5
    while h <= T[..., 1].max():
        P = slice_at(T, h)
        if len(P) >= 3:
            k = P[np.linalg.norm(P - c, axis=1) <= r * 1.6 + 1.0]
            if len(k) < 3: break
            cn = (k.min(0) + k.max(0)) / 2; rn = float(np.median(np.linalg.norm(k - cn, axis=1)))
            c, r = cn, rn; rows.append([round(h, 2), round(float(c[0]), 3), round(float(c[1]), 3), round(r, 3)])
        elif rows: break
        h += 1.0
    return rows

def trunk(T):
    ground = 0.0  # Darkfall models stand on y=0 (roots dip below it)
    rows = []
    for h in (0.75, 1.25, 1.75, 2.25):
        P = slice_at(T, ground + h)
        if len(P) < 3: continue
        c = (P.min(0) + P.max(0)) / 2
        r = float(np.median(np.linalg.norm(P - c, axis=1)))  # median: one stray root or branch doesn't widen it
        rows.append((c[0], c[1], r))
    if not rows: return None
    a = np.array(rows).mean(0)
    return [round(float(a[0]), 3), round(float(a[1]), 3), round(float(a[2]), 3), len(rows),
            round(float(T[..., 1].min()), 2), round(float(T[..., 1].max()), 2)]

types = {}
for f in glob.glob(os.path.join(EXPORT, "*", "placements.csv")):
    for r in csv.DictReader(open(f)):
        if r["category"] in ("tree", "bush"): types[r["mesh"]] = r["source_xml"]
res, nocol, prof = {}, [], {}
for name, src in sorted(types.items()):
    p = os.path.join(DF, src.replace("/", os.sep))
    if not os.path.exists(p): continue
    t = open(p, errors="ignore").read()
    m = re.search(r'<StaticScheme>\s*<Type Value="(\w+)"\s*/>\s*<FileName Value="([^"]+)"', t)
    mf = re.search(r'<Normal>\s*<SFBool Value="\w+"\s*/>\s*<SFString Value="([^"]+\.sfm)"', t, re.I)
    if not m or m.group(1) != "SFAABBTREECOLLISIONSCHEME" or not mf: nocol.append(name); continue
    sfc = os.path.join(DF, "collision", "partial", m.group(2).lower()); mesh = os.path.join(DF, "mesh", mf.group(1))
    if not (os.path.exists(sfc) and os.path.exists(mesh)): nocol.append(name); continue
    try: r = trunk(collision_tris(sfc, mesh))
    except Exception as e: print("fail", name, e); r = None
    if r:
        res[name] = r
        try: prof[name] = profile(collision_tris(sfc, mesh), r)
        except Exception as e: print("profile fail", name, e)
    else: nocol.append(name)
os.makedirs(REF, exist_ok=True)
json.dump({"trunks": res, "no_collision": nocol}, open(os.path.join(REF, "tree_trunks.json"), "w"), indent=0)
# one line per type, easy for the Unity generator: mesh h,cx,cz,r h,cx,cz,r ...
with open(os.path.join(REF, "tree_profiles.txt"), "w") as f:
    for k, rows in sorted(prof.items()):
        if rows: f.write(k + " " + " ".join("%g,%g,%g,%g" % tuple(x) for x in rows) + chr(10))
print("profiles:", sum(1 for v in prof.values() if v))
rs = sorted(v[2] for v in res.values())
print("trunks: %d types, no collision at chest height / none: %d; radius min %.2f median %.2f max %.2f" % (len(res), len(nocol), rs[0], rs[len(rs)//2], rs[-1]))
