"""Export the Darkfall rock meshes (exact collision shape) and each tree / bush type's collision radius.
python -I export_rocks.py   (reads Darkfall data only; writes Export/_shared/meshes + ref/tree_collision.json)"""
import sys, os, csv, json, re, glob
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from export import *

B = read_bindings()
mesh_dir, tex_dir = os.path.join(OUT, "_shared", "meshes"), os.path.join(OUT, "_shared", "textures")
rocks, trees = {}, {}
for f in glob.glob(os.path.join(OUT, "*", "placements.csv")):
    for r in csv.DictReader(open(f)):
        if r["category"] == "rock": rocks[r["mesh"]] = int(r["type_id"])
        elif r["category"] in ("tree", "bush"): trees[r["mesh"]] = r["source_xml"]
ok = bad = 0; cache, matinfo = {}, {}
for name, tid in sorted(rocks.items()):
    b = B.get(tid)
    try: good = b is not None and export_mesh(b["mesh"], b, mesh_dir, tex_dir, cache, matinfo)
    except Exception as e: print("fail", name, e); good = False
    ok += good; bad += not good
# one materials table for every rock sub-material (texture, alpha, water, shader), like a tile's materials.csv
with open(os.path.join(OUT, "_shared", "rock_materials.csv"), "w", newline="") as f:
    w = csv.writer(f); w.writerow(["material", "texture", "alpha", "water", "shader"])
    for k, v in matinfo.items(): w.writerow([k, v["texture"] or "", int(v["alpha"]), int(v["water"]), v["shader"]])
print("rock meshes: %d exported, %d failed of %d; %d rock materials" % (ok, bad, len(rocks), len(matinfo)))
xmlroot = DF
col = {}
for name, src in trees.items():
    p = os.path.join(xmlroot, src.replace("/", os.sep))
    if not os.path.exists(p): continue
    t = open(p, errors="ignore").read()
    m = re.search(r"<CollisionInformation>.*?<Radius>\s*<SFFloat Value=\"([-0-9.eE]+)\"", t, re.S)
    if m: col[name] = float(m.group(1))
json.dump(col, open(os.path.join(REF, "tree_collision.json"), "w"), indent=0)
vals = sorted(col.values()); print("tree collision radii: %d types, min %.2f median %.2f max %.2f" % (len(vals), vals[0], vals[len(vals)//2], vals[-1]))
