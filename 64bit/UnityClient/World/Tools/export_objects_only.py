"""Re-export only the objects (placements.csv, materials, Darkfall meshes) of every exported tile, terrain untouched.
python export_objects_only.py   (8 processes; meta.json categories refreshed)"""
import os, sys, json, glob
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import export as ex
from dfread import read_bindings, read_bounds, read_level, DF

def one(tile):
    try:
        out = os.path.join(ex.OUT, tile)
        mesh_dir, tex_dir = os.path.join(ex.OUT, "_shared", "meshes"), os.path.join(ex.OUT, "_shared", "textures")
        lv = read_level(os.path.join(DF, "level", tile.lower() + ".lvl"))
        cats = ex.export_objects(lv, read_bindings(), read_bounds(), out, mesh_dir, tex_dir)
        mp = os.path.join(out, "meta.json"); m = json.load(open(mp)); m["categories"] = cats; json.dump(m, open(mp, "w"), indent=1)
        return tile, None
    except BaseException as e:
        return tile, repr(e)

if __name__ == "__main__":
    from multiprocessing import Pool
    tiles = sorted(os.path.basename(os.path.dirname(f)) for f in glob.glob(os.path.join(ex.OUT, "*", "meta.json")))
    with Pool(8) as pool:
        res = pool.map(one, tiles, chunksize=4)
    bad = [r for r in res if r[1]]
    print("%d tiles, %d failures %s" % (len(res), len(bad), bad[:5]))
