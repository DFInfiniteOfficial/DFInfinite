r"""World overview PNGs of the audit2 findings: grey hillshade of the Unity heightmaps (16 m / px, north up) with one
dot per problem. python -I maps.py -> reports\audit2\map_water.png, map_ground.png"""
import os, sys, csv, math
import numpy as np
from PIL import Image, ImageDraw
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import world as W
STEP = 16; PX = 1024 // STEP


def base_map():
    metas, cell = W.index()
    xs = [k[0] for k in cell]; zs = [k[1] for k in cell]
    x0, x1, z0, z1 = min(xs), max(xs) + 1, min(zs), max(zs) + 1
    img = np.full(((z1 - z0) * PX, (x1 - x0) * PX), np.nan, np.float32)
    for (ix, iz), t in cell.items():
        hp = os.path.join(W.EXPORT, t, "heights.f32")
        if metas[t].get("ocean") or not os.path.exists(hp): continue
        H = np.fromfile(hp, "<f4").reshape(W.RES, W.RES)[:1024:STEP, :1024:STEP]
        r0 = (z1 - 1 - iz) * PX
        img[r0:r0 + PX, (ix - x0) * PX:(ix - x0 + 1) * PX] = H[::-1]
    land = np.isfinite(img); h = np.where(land, img, 0)
    gy, gx = np.gradient(h); shade = np.clip(0.6 + (gx - gy) * 0.02, 0.15, 1.0)
    rgb = np.where(land[..., None], (shade[..., None] * np.array([200, 200, 190])), np.array([40, 60, 90])).astype(np.uint8)
    to_px = lambda x, z: ((x / 1024 - x0) * PX, (z1 - z / 1024) * PX)
    return Image.fromarray(rgb), to_px


def draw(csvname, colorkey, colors, out, title):
    p = os.path.join(W.REPORTS, csvname)
    if not os.path.exists(p): return
    im, to_px = base_map(); d = ImageDraw.Draw(im)
    rows = list(csv.DictReader(open(p)))
    for r in rows:
        c = colors.get(r[colorkey])
        if c is None: continue
        X, Y = to_px(float(r["x"]), float(r["z"]))
        d.ellipse((X - 2, Y - 2, X + 2, Y + 2), fill=c)
    y = 6
    d.text((8, y), title, fill=(255, 255, 255)); y += 16
    for k, c in colors.items():
        d.rectangle((8, y + 2, 16, y + 10), fill=c); d.text((22, y), "%s (%d)" % (k, sum(1 for r in rows if r[colorkey] == k)), fill=(255, 255, 255)); y += 14
    im.save(os.path.join(W.REPORTS, out))


if __name__ == "__main__":
    draw("water_problems.csv", "status", {"hidden_full": (255, 0, 0), "hidden_mostly": (255, 150, 0), "floating": (0, 220, 255), "edge_floating": (120, 120, 255)},
         "map_water.png", "audit2 water: hidden / floating water objects")
    draw("ground_problems.csv", "flag", {"lower_layer": (255, 0, 255), "floating": (0, 220, 255), "buried": (255, 60, 0), "sunk_trunk": (255, 220, 0)},
         "map_ground.png", "audit2 objects vs ground")
