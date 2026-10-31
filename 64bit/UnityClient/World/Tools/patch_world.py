import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
p = str(dfi.UNITY_WORLD / "Tools" / "export.py")
s = open(p).read()
NL = "\\" + "n"  # the two characters backslash-n as they appear in export.py source


def rep(a, b):
    global s
    assert a in s, a[:70]
    s = s.replace(a, b)


rep('''def neighbour_heights(H, tile, origin, B):
    """Fill grid points the tile's own TIN misses (edge slivers) from the neighbouring tiles' TINs (shared edges)."""
    letter, num = tile[0].lower(), int(tile[1:])
    for dl, dn in ((-1, 0), (1, 0), (0, -1), (0, 1), (-1, -1), (1, 1), (-1, 1), (1, -1)):
        if not np.isnan(H).any(): return
        name = "%s%02d" % (chr(ord(letter) + dl), num + dn)
        path = os.path.join(DF, "level", name + ".lvl")
        if not os.path.exists(path): continue
        lv = read_level(path)''', '''def tile_origins(B):
    """{tile: (x, y, z)} terrain origin of every world tile (cached in ref/tile_origins.json)."""
    path = os.path.join(REF, "tile_origins.json")
    if os.path.exists(path): return {k: tuple(v) for k, v in json.load(open(path)).items()}
    ter = {t for t, b in B.items() if b["mesh"].endswith(".ter")}
    out = {}
    for f in sorted(os.listdir(os.path.join(DF, "level"))):
        if not f.endswith(".lvl"): continue
        lv = read_level(os.path.join(DF, "level", f))
        o = [x for x in lv["objects"] if x["type"] in ter]
        if o: out[f[:-4]] = tuple(o[0]["pos"])
    json.dump(out, open(path, "w"), indent=0)
    return out


def neighbour_heights(H, tile, origin, B):
    """Fill grid points the tile's own TIN misses (edge slivers) from the neighbouring tiles' TINs (shared edges)."""
    for name, o2 in tile_origins(B).items():
        if not np.isnan(H).any(): return
        if name == tile.lower() or abs(o2[0] - origin[0]) > 1100 or abs(o2[2] - origin[2]) > 1100: continue
        lv = read_level(os.path.join(DF, "level", name + ".lvl"))''')
rep('''    mesh_dir, tex_dir = os.path.join(out, "meshes"), os.path.join(out, "textures")
    for d in (out, mesh_dir, tex_dir): os.makedirs(d, exist_ok=True)''', '''    # Darkfall meshes and textures are shared by all tiles: Export/_shared/meshes, Export/_shared/textures
    mesh_dir, tex_dir = os.path.join(OUT, "_shared", "meshes"), os.path.join(OUT, "_shared", "textures")
    for d in (out, mesh_dir, tex_dir): os.makedirs(d, exist_ok=True)''')
rep('''def export_mesh(mesh_name, binding, mesh_dir, tex_dir, cache, matinfo):
    base = os.path.splitext(mesh_name)[0]''', '''def export_mesh(mesh_name, binding, mesh_dir, tex_dir, cache, matinfo):
    base = os.path.splitext(mesh_name)[0]
    done = os.path.join(mesh_dir, base + ".mat.json")
    if os.path.exists(done):  # exported by an earlier tile (or another worker)
        matinfo.update(json.load(open(done))); return True
    mine = {}''')
rep('''        matinfo[mname] = dict(texture=png''', '''        mine[mname] = matinfo[mname] = dict(texture=png''')
rep('''    open(os.path.join(mesh_dir, base + ".obj"), "w").write("%s".join(lines) + "%s")
    open(os.path.join(mesh_dir, base + ".mtl"), "w").write("%s".join(mtl) + "%s")
    return True''' % (NL, NL, NL, NL), '''    # write-then-rename so parallel workers never see half-written files
    for name, text in ((base + ".obj", "%s".join(lines) + "%s"), (base + ".mtl", "%s".join(mtl) + "%s"), (base + ".mat.json", json.dumps(mine))):
        tmp = os.path.join(mesh_dir, "%%s.%%d.tmp" %% (name, os.getpid())); open(tmp, "w").write(text); os.replace(tmp, os.path.join(mesh_dir, name))
    return True''' % (NL, NL, NL, NL))
rep('''                im.save(dst)''', '''                tmp = dst + ".%d.tmp.png" % os.getpid(); im.save(tmp); os.replace(tmp, dst)''')
rep('''if __name__ == "__main__":
    for t in sys.argv[1:] or ["S18"]: export_tile(t)''', '''def _safe(tile):
    try:
        export_tile(tile); return tile, None
    except BaseException as e:
        return tile, repr(e)


if __name__ == "__main__":
    # python export.py S18 T18 ...        one or more tiles
    # python export.py --world [--force]  every terrain tile, 8 processes, skips tiles already exported
    args = sys.argv[1:]
    if "--world" in args:
        from multiprocessing import Pool
        tile_origins(read_bindings())
        tiles = [t.upper() for t in open(os.path.join(REF, "tiles.txt")).read().split() if not t.startswith("zz_")]
        todo = [t for t in tiles if "--force" in args or not os.path.exists(os.path.join(OUT, t, "meta.json"))]
        print("%d tiles, %d to export" % (len(tiles), len(todo)), flush=True)
        fails = []
        with Pool(8) as pool:
            for i, (t, err) in enumerate(pool.imap_unordered(_safe, todo), 1):
                if err: fails.append((t, err))
                print("[%d/%d] %s %s" % (i, len(todo), t, err or "ok"), flush=True)
        open(os.path.join(OUT, "world_export_failures.txt"), "w").write("@NL@".join("%s %s" % f for f in fails))
        print("done, %d failures" % len(fails), flush=True)
    else:
        for t in args or ["S18"]: export_tile(t)'''.replace("@NL@", NL))
open(p, "w").write(s)
print("ok")
