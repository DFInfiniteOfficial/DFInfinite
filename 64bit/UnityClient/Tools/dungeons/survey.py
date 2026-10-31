import os, sys, collections
sys.dont_write_bytecode = True
from dfread import *
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
B = read_bindings(os.path.join(str(dfi.UNITY_WORLD / "Tools" / "ref"), "world_bindings.bin"))
L = os.path.join(DF, "level")
prefabs = set(os.path.splitext(f)[0] for f in os.listdir(dfi.UNITY / "Project" / "Assets" / "DFWorld" / "DF" / "Prefabs") if f.endswith(".prefab"))
allm = collections.Counter(); missing = collections.Counter(); kinds = collections.Counter()
for f in sorted(os.listdir(L)):
    if "dungeon" not in f or not f.endswith(".lvl"): continue
    lv = read_level(os.path.join(L, f))
    n = 0; nm = 0; ext = collections.Counter()
    for o in lv["objects"]:
        b = B.get(o["type"])
        if not b: ext["nobind"] += 1; continue
        m = b["mesh"]; ext[os.path.splitext(m)[1].lower()] += 1
        if not m.lower().endswith(".sfm"): continue
        base = os.path.splitext(m)[0]; n += 1; allm[base] += 1
        if base not in prefabs: nm += 1; missing[base] += 1
    print(f, "c=(%.0f,%.0f,%.0f) r=%.0f" % (*lv["center"], lv["radius"]), "objs", len(lv["objects"]), "sfm", n, "noprefab", nm, dict(ext))
print("distinct meshes", len(allm), "missing prefabs", len(missing))
print(missing.most_common(30))
