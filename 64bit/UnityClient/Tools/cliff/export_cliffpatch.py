# Sandbox variant of export.py overhang_patch (World\Tools\export.py, read-only here): the overhang patch
# also covers steep cliff walls. A steep Darkfall wall resampled on the 1 m heightmap grid becomes stair-step teeth
# wherever it runs diagonal to the grid (saw-tooth rims, vertical shadow "curtains" down the face); Darkfall's own
# triangles drawn there instead keep the exact Darkfall surface. Heights.f32 is unchanged.
#   python export_cliffpatch.py S18 O18 F06   -> 64bit\UnityClient\sandbox_export\<TILE>\
#        terrain_patch.obj, patch_weights.f32, patch_holes.u8 (same formats as export.py writes)
# Round 2: steep_quads also grows the walls over steep-ish quads (GROW). Export\ already has round 1's wall holes, so
# this ORs the grown walls into Export\<TILE>\patch_holes.u8.
# To merge into export.py: in overhang_patch, OR `steep_quads(H)` into q before the triangle selection (H = the
# heights grid without origin added is fine: only differences are used).
import os, sys
import numpy as np
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
sys.path.insert(0, str(dfi.UNITY_WORLD / "Tools"))
import export as ex
from dfread import read_bindings, read_level, read_terrain
from scipy import ndimage

OUT = str(dfi.UNITY / "sandbox_export")
STEEP = 2.0   # a 1 m quad whose 4 corners differ by more than this (~60 deg+) is cliff wall


GROW = 0.8   # round 2: wall holes keep growing over quads whose corners differ by more than this (~35-40 deg+)


def steep_quads(H):
    """1024x1024 quads (row = +Z) on steep cliff walls, grown by one quad so the teeth at the wall's rim and foot go too.
    Round 2 (2026-10-28): before that one-quad margin, the walls also grow (up to 4 quads) over the still fairly steep
    quads around them (corners > GROW apart): there the heightmap's bilinear quads stood out of Darkfall's surface and
    showed as a 1 m stair-step / diamond edge along the hole; the hole edge now lands on gentle ground where both agree."""
    c = np.stack([H[:-1, :-1], H[1:, :-1], H[:-1, 1:], H[1:, 1:]])
    rng = c.max(0) - c.min(0)
    steep = rng > STEEP
    lab, n = ndimage.label(steep, np.ones((3, 3)))                      # drop lone specks (bumps, not walls)
    if n: steep = np.isin(lab, 1 + np.nonzero(ndimage.sum(steep, lab, range(1, n + 1)) >= 6)[0])
    steep = ndimage.binary_dilation(steep, iterations=4, mask=rng > GROW)
    return ndimage.binary_dilation(steep, iterations=1)


def patch(tile):
    src = os.path.join(ex.OUT, tile); out = os.path.join(OUT, tile); os.makedirs(out, exist_ok=True)
    B = read_bindings()
    lv = read_level(os.path.join(ex.DF, "level", tile.lower() + ".lvl"))
    terr = [o for o in lv["objects"] if B.get(o["type"], {}).get("mesh", "").endswith(".ter")]
    origin = terr[0]["pos"]
    ter = read_terrain(os.path.join(ex.DF, "mesh", B[terr[0]["type"]]["mesh"]))
    H = np.fromfile(os.path.join(src, "heights.f32"), "<f4").reshape(ex.RES, ex.RES).astype(np.float64)
    hp = os.path.join(src, "patch_holes.u8")
    over = np.fromfile(hp, np.uint8).reshape(1024, 1024).astype(bool) if os.path.exists(hp) else np.zeros((1024, 1024), bool)
    wall = steep_quads(H)
    q = over | wall
    # round 2: tiny terrain islands left between hole quads (1-7 quads) shade differently from the patch around them
    # (heightmap normals vs Darkfall's surface) and showed as single lighter / darker squares: they become holes too
    lab, n = ndimage.label(~q)
    if n: q |= np.isin(lab, 1 + np.nonzero(ndimage.sum(~q, lab, range(1, n + 1)) < 8)[0])
    # every triangle whose footprint touches a hole quad (integral image over its bbox), as in export.py overhang_patch
    I = np.pad(q.astype(np.int32).cumsum(0).cumsum(1), ((1, 0), (1, 0)))
    pp = ter["v"]["p"].astype(np.float64); T = ter["idx"]
    x = pp[T][:, :, 0] + 512; z = pp[T][:, :, 2] + 512
    i0 = np.clip(np.floor(x.min(1)).astype(int), 0, 1023); i1 = np.clip(np.floor(x.max(1)).astype(int), 0, 1023)
    j0 = np.clip(np.floor(z.min(1)).astype(int), 0, 1023); j1 = np.clip(np.floor(z.max(1)).astype(int), 0, 1023)
    inside = (x.max(1) >= 0) & (x.min(1) <= 1024) & (z.max(1) >= 0) & (z.min(1) <= 1024)
    hit = (I[j1 + 1, i1 + 1] - I[j0, i1 + 1] - I[j1 + 1, i0] + I[j0, i0]) > 0
    sel = T[inside & hit]
    used, inv = np.unique(sel, return_inverse=True); idx = inv.reshape(-1, 3)
    P = pp[used] + np.array([origin[0], origin[1], origin[2]]); N = ter["v"]["n"][used]
    L = ["o patch_%s" % tile.upper()]
    L += ["v %.4f %.4f %.4f" % (-a, b, c) for a, b, c in P]
    L += ["vn %.5f %.5f %.5f" % (-a, b, c) for a, b, c in N]
    L += ["f %d//%d %d//%d %d//%d" % (a, a, c, c, b, b) for a, b, c in idx + 1]
    open(os.path.join(out, "terrain_patch.obj"), "w").write(chr(10).join(L) + chr(10))
    ex.vertex_weights(ter)[1][used].astype("<f4").tofile(os.path.join(out, "patch_weights.f32"))
    q.astype(np.uint8).tofile(os.path.join(out, "patch_holes.u8"))
    print("%s: %d overhang + %d cliff-wall quads -> %d holes, %d Darkfall triangles" % (tile, over.sum(), (wall & ~over).sum(), q.sum(), len(idx)))


if __name__ == "__main__":
    for t in sys.argv[1:]: patch(t.upper())
