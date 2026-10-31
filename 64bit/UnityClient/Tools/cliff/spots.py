# Find cliff test spots: steepest cells in a world box, and patch-hole clusters per tile.
import os, sys, json, numpy as np
from scipy import ndimage
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
E = str(dfi.UNITY_WORLD / "Export")
def load(t):
    m = json.load(open(os.path.join(E, t, "meta.json"))); r = m["resolution"]
    h = np.fromfile(os.path.join(E, t, "heights.f32"), "<f4").reshape(r, r)
    return m, h
def H(m, h, x, z):
    return float(h[int(round(z - m["corner_z"])), int(round(x - m["corner_x"]))])
cmd = sys.argv[1]
if cmd == "box":
    t, x0, x1, z0, z1 = sys.argv[2], *map(float, sys.argv[3:7])
    m, h = load(t)
    gz, gx = np.gradient(h); s = np.hypot(gx, gz)
    for z in np.arange(z0, z1 + 1, 20):
        print(f"z={z:7.0f} " + " ".join(f"{H(m,h,x,z):4.0f}{'#' if s[int(round(z-m['corner_z'])),int(round(x-m['corner_x']))]>1.5 else ' '}" for x in np.arange(x0, x1 + 1, 20)))
elif cmd == "patch":
    t = sys.argv[2]; m, h = load(t)
    q = np.fromfile(os.path.join(E, t, "patch_holes.u8"), np.uint8).reshape(1024, 1024)
    lab, n = ndimage.label(q); sz = ndimage.sum(q, lab, range(1, n + 1))
    for k in np.argsort(-sz)[:6]:
        zz, xx = np.nonzero(lab == k + 1)
        cx, cz = xx.mean() + m["corner_x"], zz.mean() + m["corner_z"]
        print(f"{t} cluster {int(sz[k])} quads centre ({cx:.0f},{H(m,h,cx,cz):.0f},{cz:.0f}) x {xx.min()+m['corner_x']:.0f}..{xx.max()+m['corner_x']:.0f} z {zz.min()+m['corner_z']:.0f}..{zz.max()+m['corner_z']:.0f}")
