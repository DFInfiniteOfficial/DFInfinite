"""Inventory of every water object in Darkfall's placements (all tiles): physics type, water shader, swim thresholds,
world surface height (min/max), flatness and footprint. Reads the original object XMLs (read-only) + our export.
Writes Tools/ref/water_audit.csv and prints a summary."""
import csv, os, re, json, glob, collections, numpy as np
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
DF = str(dfi.CLIENT64 / "data" / "dev" / "dfdata"); E = str(dfi.UNITY_WORLD / "Export"); OUT = str(dfi.UNITY_WORLD / "Tools" / "ref" / "water_audit.csv")
xmlcache, meshcache = {}, {}
def xinfo(rel):
    if rel in xmlcache: return xmlcache[rel]
    p = os.path.join(DF, rel.replace("/", os.sep)); t = open(p, encoding="latin1").read() if os.path.exists(p) else ""
    g = lambda pat: (re.search(pat, t, re.I) or [None, ""])[1]
    shaders = sorted(set(s.lower() for s in re.findall(r'(shader[a-z_0-9]*\.xml)', t, re.I)))
    wt = {k: g(r'<%s Value="([-0-9.]+)"' % k) for k in ("Submerged", "Surface", "Floating", "Touching")}
    r = dict(res=g(r'<ResourceType Value="([^"]+)"'), phys=g(r'<PhysicsObjectType Value="([^"]+)"').lower(),
             shader=next((s for s in shaders if any(k in s for k in ("water", "lava", "acid"))), shaders[0] if shaders else ""), **wt)
    xmlcache[rel] = r; return r
def mesh(name):
    if name in meshcache: return meshcache[name]
    p = os.path.join(E, "_shared", "meshes", name + ".obj")
    V = np.array([[float(a) for a in l.split()[1:4]] for l in open(p) if l.startswith("v ")]) if os.path.exists(p) else np.zeros((0, 3))
    meshcache[name] = V; return V
rows = []
for d in sorted(os.listdir(E)):
    pc = os.path.join(E, d, "placements.csv")
    if not os.path.exists(pc): continue
    for r in csv.DictReader(open(pc)):
        x = xinfo(r["source_xml"]) if r["source_xml"] else {}
        if not (r["category"] == "water" or x.get("res") == "r_Water" or x.get("phys") in ("liquid", "river", "waterfall")): continue
        V = mesh(r["mesh"]); s = float(r["scale"] or 1)
        if len(V) == 0: continue
        qx, qy, qz, qw = (float(r[k]) for k in ("qx", "qy", "qz", "qw"))
        tilted = abs(qx) > 0.01 or abs(qz) > 0.01
        y = float(r["y"]) + V[:, 1] * s
        area = (np.ptp(V[:, 0]) * np.ptp(V[:, 2])) * s * s
        rows.append(dict(tile=d, mesh=r["mesh"], category=r["category"], xml=r["source_xml"], res=x.get("res", ""), phys=x.get("phys", ""),
                         shader=x.get("shader", ""), submerged=x.get("Submerged", ""), surface=x.get("Surface", ""), floating=x.get("Floating", ""), touching=x.get("Touching", ""),
                         x=round(float(r["x"]), 2), z=round(float(r["z"]), 2), ymin=round(float(y.min()), 3), ymax=round(float(y.max()), 3),
                         spread=round(float(np.ptp(y)), 3), bbox_area=round(area), tilted=int(tilted), verts=len(V)))
with open(OUT, "w", newline="") as f:
    w = csv.DictWriter(f, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
print(len(rows), "water objects on", len({r["tile"] for r in rows}), "tiles ->", OUT)
c = collections.Counter((r["shader"], r["phys"]) for r in rows)
for k, v in c.most_common(): print("%5d  %-26s %s" % (v, k[0], k[1]))

# ---- Crest classification per mesh (read by DFWorldWater.ConvertTileWater via Tools/ref/water_types.json) ----
#  sea   : coast planes at Darkfall sea level (214.838)          -> clip include only (renderer at sea level)
#  lake  : swimmable still water (coast/moat/swamp/waves shader)  -> clip include + level input from the mesh
#  river : physics River, river/stream meshes (sloped)            -> clip include + level input from the mesh
#  surf  : shoreline wave strips on top of real water             -> hidden (Crest shore foam replaces them)
#  keep  : lava / tar / acid / mud / poison, waterfalls, decorative static water -> Darkfall mesh as before
SEA = 214.838
NONWATER = ("lava", "tar", "acid", "mud", "poison", "black")
def kind(r):
    m, s, p = r["mesh"].lower(), r["shader"], r["phys"]
    if m.startswith("terrain_") and m.endswith("_surf"): return "surf"
    if any(k in m for k in NONWATER) or any(k in s for k in ("lava", "mud")): return "keep"
    if "waterfall" in m or p == "waterfall": return "keep"
    if p == "river" and ("river" in m or "stream" in m): return "river"
    if p == "liquid" and any(k in s for k in ("watercoast", "watermoat", "waterswamp", "waterriver", "waterwaves")):
        return "sea" if m.endswith("_waterplain_coast") and abs(float(r["ymax"]) - SEA) < 0.05 else ("river" if float(r["spread"]) > 0.5 else "lake")
    return "keep"
types = {}
for r in rows:
    k = kind(r)
    if types.get(r["mesh"], k) != k: print("  WARNING mixed kind for", r["mesh"], types[r["mesh"]], k)
    types[r["mesh"]] = k
json.dump(types, open(dfi.UNITY_WORLD / "Tools" / "ref" / "water_types.json", "w"), indent=0, sort_keys=True)
print(collections.Counter(kind(r) for r in rows))
