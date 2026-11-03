"""DFMirror character creator export (2026-10-31, HDRP creator).
The character creator is the streamed level page zz_charcreator.lvl (centre -1872 284 1872, radius 729): ~340 props (the race
vignettes, water / lava sheets) on the page's OWN terrain (terrain_a01.ter placed at -1872 0 1872, a standard 1024 m tile layout,
heights 205..365). The world tile under it (O15 and neighbours, flat ~226 m there) is NOT drawn in the creator, so the mirror
needs the page's terrain too.
  1. props: export_dungeons.py zz_charcreator (same writers, same _shared mesh / texture cache) -> out/dungeons/ZZ_CHARCREATOR
  2. terrain: the world exporter's TIN rasterizer (World/Tools/export.py rasterize, read only) ->
     out/dungeons/ZZ_CHARCREATOR/terrain/heights.f32 (1025 x 1025 float32, row = +Z from corner_z, absolute heights),
     splat_<id>.png (8-bit weights), terrain.json (corner, size, min / max height, layers like World/Export/<tile>/meta.json)
  Unity: -executeMethod DFMirrorDungeons.BuildCreator (Assets/DFMirror/Creator/ZZ_CHARCREATOR.unity + Resources/DFMirrorCreator.txt).
  python -B export_creator.py
Reads Darkfall data only; writes only under 64bit/UnityClient/Tools/out.
"""
import sys, os, json, subprocess, pathlib
sys.dont_write_bytecode = True
HERE = pathlib.Path(__file__).resolve().parent
WORLD_TOOLS = next(p for p in HERE.parents if (p / "dfi_paths.py").is_file()) / "64bit" / "UnityClient" / "World" / "Tools"
PAGE = "zz_charcreator"


def export_terrain(out_dir):
    sys.path.insert(0, str(WORLD_TOOLS))   # World's dfread / export (REF = World/Tools/ref)
    import numpy as np
    from PIL import Image
    import export as W
    lv = W.read_level(os.path.join(W.DF, "level", PAGE + ".lvl"))
    B = W.read_bindings()
    terr = [o for o in lv["objects"] if B.get(o["type"], {}).get("mesh", "").endswith(".ter")]
    if not terr: raise SystemExit("no terrain object in " + PAGE)
    origin = terr[0]["pos"]
    ter = W.read_terrain(os.path.join(W.DF, "mesh", B[terr[0]["type"]]["mesh"]))
    H, S, ids, holes = W.rasterize(ter, fill=True)
    H = H + origin[1]
    hmin, hmax = float(H.min()), float(H.max())
    os.makedirs(out_dir, exist_ok=True)
    H.astype("<f4").tofile(os.path.join(out_dir, "heights.f32"))
    tot = S.sum(2, keepdims=True); tot[tot == 0] = 1; S = S / tot
    layers = []
    for k, mid in enumerate(ids):
        g = np.round(S[:, :, k] * 255).astype(np.uint8)
        Image.fromarray(np.stack([g, g, g], -1)).save(os.path.join(out_dir, "splat_%02d.png" % mid))
        layers.append(dict(id=mid, name=W.INV.get(mid, "?"), file="splat_%02d.png" % mid, share=round(float(S[:, :, k].mean()), 5),
                           mean_rgb=W.INVRGB.get(mid, [0.2, 0.2, 0.2])))
    meta = dict(tile=PAGE.upper(), origin_x=origin[0], origin_z=origin[2], size=1024.0, resolution=W.RES,
                corner_x=origin[0] - 512, corner_z=origin[2] - 512, min_height=hmin, max_height=hmax, uncovered_samples=holes,
                layers=layers, mesh=B[terr[0]["type"]]["mesh"])
    json.dump(meta, open(os.path.join(out_dir, "terrain.json"), "w"), indent=1)
    print("terrain %s: heights %.2f..%.2f, %d uncovered samples, layers %s" % (meta["mesh"], hmin, hmax, holes, [l["name"] for l in layers]))


def main():
    r = subprocess.run([sys.executable, "-B", str(HERE / "export_dungeons.py"), PAGE], cwd=str(HERE))
    if r.returncode: raise SystemExit("export_dungeons.py %s failed (%d)" % (PAGE, r.returncode))
    import dfi_paths as dfi
    export_terrain(str(dfi.UNITY / "Tools" / "out" / "dungeons" / PAGE.upper() / "terrain"))


if __name__ == "__main__":
    sys.path.insert(0, str(next(p for p in HERE.parents if (p / "dfi_paths.py").is_file())))
    main()
