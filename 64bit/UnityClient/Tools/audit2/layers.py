r"""Cache Darkfall's TIN layers per land tile: top / bottom surface height (world Y) and triangle count at every 1 m
grid point (same grid as Export\<T>\heights.f32). Uses audit_terrain.raster_layers (read-only on 64bit\UnityClient\World).
python -I layers.py [tiles...]  -> cache\<T>.npz (top, bot float32 world, cnt int16)"""
import os, sys, json, glob
import numpy as np
from multiprocessing import Pool
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
sys.path.insert(0, str(dfi.UNITY_WORLD / "Tools"))
import audit_terrain as at
EXPORT = str(dfi.UNITY_WORLD / "Export"); CACHE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "cache")

def one(tile):
    out = os.path.join(CACHE, tile + ".npz")
    if os.path.exists(out): return tile, "cached"
    try:
        origin, ter = at.tile_ter(tile)
        top, bot, cnt = at.raster_layers(ter)
        top = np.where(cnt > 0, top + origin[1], np.nan).astype(np.float32)
        bot = np.where(cnt > 0, bot + origin[1], np.nan).astype(np.float32)
        np.savez_compressed(out, top=top, bot=bot, cnt=cnt)
        return tile, "ok"
    except Exception as e:
        return tile, "error " + str(e)

if __name__ == "__main__":
    os.makedirs(CACHE, exist_ok=True)
    tiles = sys.argv[1:] or sorted(os.path.basename(os.path.dirname(f)) for f in glob.glob(os.path.join(EXPORT, "*", "meta.json")) if not json.load(open(f)).get("ocean"))
    with Pool(20) as p:
        res = p.map(one, tiles, chunksize=1)
    print(len(res), "tiles;", sum(1 for r in res if r[1].startswith("error")), "errors", [r for r in res if r[1].startswith("error")][:10])
