"""After merging worker tiles: every worker imports newly copied Darkfall textures itself, so a new texture gets a
different GUID in each copy and materials / prefabs made in worker k point at worker k's GUID. Rewrite those references
in the main project to the main project's GUID (by file name). world_build.ps1 runs this in the merge step.
python -I fix_texture_guids.py [workers=6]"""
import os, glob, re, sys
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
MAIN = str(dfi.UNITY / "Project" / "Assets" / "DFWorld")
def guid(p):
    for l in open(p, encoding="utf-8", errors="ignore"):
        if l.startswith("guid:"): return l.split()[1]
mg = {os.path.basename(f): guid(f) for f in glob.glob(os.path.join(MAIN, "DF", "Textures", "*.meta"))}
remap = {}
for k in range(1, int(sys.argv[1]) + 1 if len(sys.argv) > 1 else 7):
    for f in glob.glob(os.path.join(str(dfi.UNITY_WORLD), "Project_w%d" % k, r"Assets\DFWorld\DF\Textures\*.meta")):
        g = guid(f); n = os.path.basename(f)
        if n in mg and g and g != mg[n]: remap[g] = mg[n]
changed = 0
for f in glob.glob(os.path.join(MAIN, "**", "*.mat"), recursive=True) + glob.glob(os.path.join(MAIN, "DF", "Prefabs", "*.prefab")):
    s = open(f, encoding="utf-8", errors="ignore").read()
    t = re.sub(r"guid: ([0-9a-f]{32})", lambda m: "guid: " + remap.get(m.group(1), m.group(1)), s)
    if t != s: open(f, "w", encoding="utf-8").write(t); changed += 1
print("texture guids remapped: %d, files fixed: %d" % (len(remap), changed))
