"""Export Darkfall tiles for the Unity generator.  python export.py S18 [T18 ...]
Writes World\\Export\\<TILE>\\ : meta.json, heightmap.r16, heights.f32, splat_<id>.png,
placements.csv, meshes\\<name>.obj/.mtl, textures\\*.png, materials.json.  Reads Darkfall data only."""
import sys, os, re, json, csv, math, time
import numpy as np
from PIL import Image
from dfread import *

OUT = str(dfi.UNITY_WORLD / "Export")
RES = 1025
CAVERN = set(json.load(open(os.path.join(REF, "cavern_tiles.json")))) if os.path.exists(os.path.join(REF, "cavern_tiles.json")) else set()
INVRGB = {m["id"]: m["mean_rgb"] for m in json.load(open(os.path.join(REF, "inventory.json")))["materials"]}
INV = {m["id"]: m["name"] for m in json.load(open(os.path.join(REF, "inventory.json")))["materials"]}

BUILDING_WORDS = ("keep", "building", "house", "wall", "tower", "bridge", "gate", "mill", "tent", "castle", "stair",
                  "base_0", "dock", "pier", "hut", "barn", "temple", "church", "inn", "shack", "tunnel", "extension",
                  "ruin", "fort", "palisade", "shrine", "statue", "arch", "well")


def category(mesh, shader_names):
    m = mesh.lower()
    if not any(w in m for w in BUILDING_WORDS + ("watering",)) and (
            any("water" in s for s in shader_names) or any(w in m for w in ("_lake_", "water_", "_water", "river"))):
        return "water"
    if m.startswith("tree_") or "_tree_" in m: return "tree"
    if m.startswith("bush_") or "_bush_" in m: return "bush"
    if m.startswith(("rock_", "cliff", "stone_", "boulder")) or "_rock_" in m: return "rock"
    if "swamp" in m: return "other"
    if any(w in m for w in BUILDING_WORDS): return "building"
    return "prop"


def mat_to_quat(m):
    """Darkfall row-vector rotation (p' = p*M) -> Unity quaternion (x,y,z,w); both are left-handed, Y up."""
    R = m.T  # column-vector form
    t = R[0, 0] + R[1, 1] + R[2, 2]
    if t > 0:
        s = math.sqrt(t + 1) * 2; w = s / 4; x = (R[2, 1] - R[1, 2]) / s; y = (R[0, 2] - R[2, 0]) / s; z = (R[1, 0] - R[0, 1]) / s
    elif R[0, 0] > R[1, 1] and R[0, 0] > R[2, 2]:
        s = math.sqrt(1 + R[0, 0] - R[1, 1] - R[2, 2]) * 2; w = (R[2, 1] - R[1, 2]) / s; x = s / 4; y = (R[0, 1] + R[1, 0]) / s; z = (R[0, 2] + R[2, 0]) / s
    elif R[1, 1] > R[2, 2]:
        s = math.sqrt(1 + R[1, 1] - R[0, 0] - R[2, 2]) * 2; w = (R[0, 2] - R[2, 0]) / s; x = (R[0, 1] + R[1, 0]) / s; y = s / 4; z = (R[1, 2] + R[2, 1]) / s
    else:
        s = math.sqrt(1 + R[2, 2] - R[0, 0] - R[1, 1]) * 2; w = (R[1, 0] - R[0, 1]) / s; x = (R[0, 2] + R[2, 0]) / s; y = (R[1, 2] + R[2, 1]) / s; z = s / 4
    return x, y, z, w


def tile_origins(B):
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
        lv = read_level(os.path.join(DF, "level", name + ".lvl"))
        terr = [o for o in lv["objects"] if B.get(o["type"], {}).get("mesh", "").endswith(".ter")]
        if not terr: continue
        o = terr[0]["pos"]; ter = read_terrain(os.path.join(DF, "mesh", B[terr[0]["type"]]["mesh"]))
        Hn, _, _, _ = rasterize(ter, shift=(o[0] - origin[0], o[1] - origin[1], o[2] - origin[2]), fill=False)
        take = np.isnan(H) & ~np.isnan(Hn); H[take] = Hn[take]
        if take.any(): print("  filled %d edge samples from %s" % (take.sum(), name))


def vertex_weights(ter):
    """Per-vertex ground-type weights: (sorted Darkfall ground ids, nv x len(ids) float32), palette slots resolved."""
    w8 = terrain_weights(ter["v"])
    ids = sorted({i for c in ter["chunks"] for i in c["palette"]})
    col = {i: k for k, i in enumerate(ids)}
    W = np.zeros((len(w8), len(ids)), np.float32)
    for c in ter["chunks"]:
        fc, ff, fv, vc = c["ranges"][0]
        for s, mid in enumerate(c["palette"]):
            W[fv:fv + vc, col[mid]] += w8[fv:fv + vc, s]
    return ids, W

LAYERS = {}  # last rasterize: bottom surface + triangle count per grid point (for overhang patches)

def rasterize(ter, shift=(0.0, 0.0, 0.0), fill=True):
    """Sample the terrain TIN exactly (barycentric on its own triangles) on a RESxRES 1 m grid, tile-local.
    Where the TIN folds over itself (overhangs, arches, cave mouths) the TOP surface wins."""
    v = ter["v"]; p = v["p"].astype(np.float64) + np.array(shift)
    ids, W = vertex_weights(ter)
    H = np.full((RES, RES), np.nan); S = np.zeros((RES, RES, len(ids)), np.float32)
    Bot = np.full((RES, RES), np.inf); Cnt = np.zeros((RES, RES), np.int16)
    g0 = -512.0
    for a, b, c in ter["idx"]:
        A, Bv, C = p[a], p[b], p[c]
        xs = (A[0], Bv[0], C[0]); zs = (A[2], Bv[2], C[2])
        i0 = max(0, math.ceil(min(xs) - g0 - 1e-3)); i1 = min(RES - 1, math.floor(max(xs) - g0 + 1e-3))
        j0 = max(0, math.ceil(min(zs) - g0 - 1e-3)); j1 = min(RES - 1, math.floor(max(zs) - g0 + 1e-3))
        if i1 < i0 or j1 < j0: continue
        d = (Bv[2] - C[2]) * (A[0] - C[0]) + (C[0] - Bv[0]) * (A[2] - C[2])
        if abs(d) < 1e-12: continue
        gx, gz = np.meshgrid(np.arange(i0, i1 + 1) + g0, np.arange(j0, j1 + 1) + g0)
        l1 = ((Bv[2] - C[2]) * (gx - C[0]) + (C[0] - Bv[0]) * (gz - C[2])) / d
        l2 = ((C[2] - A[2]) * (gx - C[0]) + (A[0] - C[0]) * (gz - C[2])) / d
        l3 = 1 - l1 - l2
        ok = (l1 >= -1e-4) & (l2 >= -1e-4) & (l3 >= -1e-4)
        if not ok.any(): continue
        jj, ii = np.nonzero(ok); jj = jj + j0; ii = ii + i0
        L1, L2, L3 = l1[ok], l2[ok], l3[ok]
        h = L1 * A[1] + L2 * Bv[1] + L3 * C[1]
        np.minimum.at(Bot, (jj, ii), h); np.add.at(Cnt, (jj, ii), 1)
        cur = H[jj, ii]; up = np.isnan(cur) | (h > cur)
        jj, ii, L1, L2, L3 = jj[up], ii[up], L1[up], L2[up], L3[up]
        H[jj, ii] = h[up]
        S[jj, ii] = L1[:, None] * W[a] + L2[:, None] * W[b] + L3[:, None] * W[c]
    LAYERS["bot"], LAYERS["cnt"], LAYERS["top"] = Bot, Cnt, H.copy()
    holes = int(np.isnan(H).sum())
    if holes and fill:  # gaps in the TIN (cracks / edge slivers): grow valid neighbours inward, recorded in meta.json
        miss = np.isnan(H); ys, xs = np.nonzero(miss)
        print("  WARNING: %d grid points not covered by terrain triangles, e.g. %s" % (holes, list(zip(xs[:5] - 512, ys[:5] - 512))))
        while miss.any():
            acc = np.zeros_like(H); n = np.zeros_like(H); accS = np.zeros_like(S)
            for dy, dx in ((0, 1), (0, -1), (1, 0), (-1, 0)):
                sh = np.roll(np.roll(H, dy, 0), dx, 1); ok = ~np.isnan(sh)
                acc[ok] += sh[ok]; n[ok] += 1; accS[ok] += np.roll(np.roll(S, dy, 0), dx, 1)[ok]
            fill = miss & (n > 0)
            H[fill] = acc[fill] / n[fill]; S[fill] = accS[fill] / n[fill][:, None]; miss = np.isnan(H)
    return H, S, ids, holes


STEEP = 2.0   # a 1 m quad whose 4 corners differ by more than this (~60 deg+) is cliff wall
GROW = 0.8    # wall holes keep growing (up to 4 quads) over quads whose corners differ by more than this (~35-40 deg+)

def steep_quads(H):
    r"""1024x1024 quads (row = +Z) on steep cliff walls, grown by one quad so the teeth at the wall's rim and foot go too.
    A heightmap turns a wall running diagonal to the grid into stair-step teeth (sawtooth rims, dark stripes); Darkfall's
    own triangles there instead (unity_mirror\Tools\cliff\export_cliffpatch.py, cliff fix 2026-10-27)."""
    from scipy import ndimage
    c = np.stack([H[:-1, :-1], H[1:, :-1], H[:-1, 1:], H[1:, 1:]])
    with np.errstate(invalid="ignore"): rng = c.max(0) - c.min(0); steep = rng > STEEP
    lab, n = ndimage.label(steep, np.ones((3, 3)))                      # drop lone specks (bumps, not walls)
    if n: steep = np.isin(lab, 1 + np.nonzero(ndimage.sum(steep, lab, range(1, n + 1)) >= 6)[0])
    # grow over the still fairly steep quads around the wall: there the heightmap's bilinear quads stand out of
    # Darkfall's surface (1 m stair-step / diamond edge); the hole edge then lands on gentle ground (cliff round 2)
    with np.errstate(invalid="ignore"): steep = ndimage.binary_dilation(steep, iterations=4, mask=rng > GROW)
    return ndimage.binary_dilation(steep, iterations=1)


def overhang_patch(ter, top, bot, cnt, origin, out, tile):
    """Where Darkfall's terrain really has two layers with room between them (arches, cave mouths, big overhangs: a gap
    of 2.5 m+ over a patch at least ~5 m wide), the Unity terrain gets a hole there and Darkfall's own triangles fill it:
    terrain_patch.obj (world coords, OBJ -X + flipped winding like terrain_mesh.obj), patch_weights.f32 (ground-type
    weights per patch vertex, meta.layers order), patch_holes.u8 (1024x1024 terrain quads, row = +Z, 1 = hole).
    Thin overhang lips stay heightmap (the top surface): a 1 m grid can't show them and nobody walks under them."""
    from scipy import ndimage
    for f in ("terrain_patch.obj", "patch_weights.f32", "patch_holes.u8"):
        if os.path.exists(os.path.join(out, f)): os.remove(os.path.join(out, f))
    gap = np.where(cnt >= 2, top - bot, 0.0)
    core = ndimage.binary_opening(gap > 2.5, iterations=2)
    lab, n = ndimage.label(core)
    if n:
        size = ndimage.sum(core, lab, range(1, n + 1))
        core = np.isin(lab, 1 + np.nonzero(size >= 30)[0])
    reg = ndimage.binary_dilation(core, iterations=2) if core.any() else core
    q = reg[:-1, :-1] | reg[1:, :-1] | reg[:-1, 1:] | reg[1:, 1:]   # quad (j, i) spans grid j..j+1, i..i+1
    q |= steep_quads(top)                                             # + steep cliff walls (no stair-step teeth)
    # tiny terrain islands left between hole quads (1-7 quads) shade differently from the patch around them: holes too
    lab, n = ndimage.label(~q)
    if n: q |= np.isin(lab, 1 + np.nonzero(ndimage.sum(~q, lab, range(1, n + 1)) < 8)[0])
    if not q.any(): return 0, 0
    # every triangle whose footprint touches a hole quad (integral image over its bbox), so the hole is fully covered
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
    vertex_weights(ter)[1][used].astype("<f4").tofile(os.path.join(out, "patch_weights.f32"))
    q.astype(np.uint8).tofile(os.path.join(out, "patch_holes.u8"))
    return int(q.sum()), len(idx)


def texture_png(tex_name, tex_dir, cache):
    if not tex_name: return None
    req = dds_request(tex_name)
    if req in cache: return cache[req]
    src, out = os.path.join(DF, req.replace("/", os.sep)), None
    if not os.path.exists(src):
        alt = os.path.join(DF, "texture", norm(tex_name).replace("/", os.sep))
        src = alt if os.path.exists(alt) else None
    if src:
        name = os.path.splitext(os.path.basename(src))[0] + ".png"
        dst = os.path.join(tex_dir, name)
        try:
            if not os.path.exists(dst):
                im = Image.open(src); im.load()
                im = im.convert("RGBA") if im.mode in ("RGBA", "LA", "P") else im.convert("RGB")
                tmp = dst + ".%d.tmp.png" % os.getpid(); im.save(tmp); os.replace(tmp, dst)
            out = name
        except Exception as e:
            print("  texture fail", src, e)
    cache[req] = out
    return out


def export_mesh(mesh_name, binding, mesh_dir, tex_dir, cache, matinfo):
    base = os.path.splitext(mesh_name)[0]
    done = os.path.join(mesh_dir, base + ".mat.json")
    if os.path.exists(done):  # exported by an earlier tile (or another worker)
        matinfo.update(json.load(open(done))); return True
    mine = {}
    m = read_mesh(os.path.join(DF, "mesh", mesh_name))
    if m["animated"] or m["pos"] is None: return False
    pos, nrm, uv = m["pos"], m["normal"], m["uv"]
    shaders = {s: sh for s, sh, _ in binding["subsets"]}
    lines = ["mtllib %s.mtl" % base]
    # OBJ is right-handed: negate X and flip winding; Unity's OBJ importer undoes both.
    lines += ["v %.5f %.5f %.5f" % (-x, y, z) for x, y, z in pos]
    if uv is not None: lines += ["vt %.6f %.6f" % (u, 1 - v) for u, v in uv[:, :2]]
    if nrm is not None: lines += ["vn %.5f %.5f %.5f" % (-x, y, z) for x, y, z in nrm]
    mtl = []
    for k, mat in enumerate(m["mats"]):
        attr = mat["attr"]
        over = [t for t in binding["textures"] if t[0] == attr and t[1] == 0]
        tex = over[0][2] if over and over[0][2] else (mat["textures"][0] if mat["textures"] else "")
        png = texture_png(tex, tex_dir, cache)
        mname = "%s_m%d" % (base, k)
        shader = binding["globalShader"] if binding["globalEnabled"] else shaders.get(attr, "")
        sl = shader.lower()
        mine[mname] = matinfo[mname] = dict(texture=png, shader=shader, alpha=("_a" in sl or "alpha" in sl or "tent" in sl or "pine" in sl or "ckey" in sl),
                              water="water" in sl)
        mtl += ["newmtl " + mname, "Kd 1 1 1"] + (["map_Kd ../textures/" + png] if png else [])
        lines.append("g sub%d" % k); lines.append("usemtl " + mname)
        for a, b, c in m["idx"][mat["firstFace"]:mat["firstFace"] + mat["faceCount"]] + 1:
            if uv is not None and nrm is not None: lines.append("f %d/%d/%d %d/%d/%d %d/%d/%d" % (a, a, a, c, c, c, b, b, b))
            elif uv is not None: lines.append("f %d/%d %d/%d %d/%d" % (a, a, c, c, b, b))
            else: lines.append("f %d %d %d" % (a, c, b))
    # write-then-rename so parallel workers never see half-written files
    for name, text in ((base + ".obj", "\n".join(lines) + "\n"), (base + ".mtl", "\n".join(mtl) + "\n"), (base + ".mat.json", json.dumps(mine))):
        tmp = os.path.join(mesh_dir, "%s.%d.tmp" % (name, os.getpid())); open(tmp, "w").write(text); os.replace(tmp, os.path.join(mesh_dir, name))
    return True


_veg_cache = {}


def vegetation_info(mesh_name, binding):
    """Real mesh extents (object_bounds.bin is an inflated cube for vegetation) and the mean colour of the
    leaf / bark textures (alpha-tested pixels only), so replacements can be sized and tinted like Darkfall's."""
    if mesh_name in _veg_cache: return _veg_cache[mesh_name]
    info = None
    try:
        m = read_mesh(os.path.join(DF, "mesh", mesh_name)); p = m["pos"]
        texs = [t[2] for t in binding["textures"] if t[2]] or [mt["textures"][0] for mt in m["mats"] if mt["textures"]]
        cols = []
        for tx in texs:
            f = os.path.join(DF, dds_request(tx).replace("/", os.sep))
            if not os.path.exists(f): continue
            im = np.asarray(Image.open(f).convert("RGBA")).astype(np.float32) / 255
            a = im[..., 3] > 0.5
            if a.any(): cols.append((float(a.mean()), im[..., :3][a].mean(0)))
        # leaves = the most cut-out texture (lowest alpha coverage); otherwise the only one
        leaf = min(cols, key=lambda c: c[0])[1] if cols else np.array([0.3, 0.32, 0.18])
        info = (p.min(0), p.max(0), leaf)
    except Exception as e:
        print("  vegetation info fail", mesh_name, e)
    _veg_cache[mesh_name] = info
    return info


def export_objects(lv, B, bounds, out, mesh_dir, tex_dir):
    """Every Darkfall object of the level -> placements.csv (+ meshes / materials for buildings, props, water)."""
    rows, exported, failed, matinfo, cache, cats = [], set(), set(), {}, {}, {}
    for o in lv["objects"]:
        b = B.get(o["type"])
        if not b or not b["mesh"].lower().endswith(".sfm"): continue
        shader_names = [s.lower() for _, s, _ in b["subsets"]] + [b["globalShader"].lower()]
        cat = category(b["mesh"], shader_names)
        M, P = placement_matrix(o["rot"], o["pos"]); q = mat_to_quat(M)
        bb = bounds.get(o["type"], (0, 0, 0, 0, 0, 0)); leaf = (0, 0, 0)
        if cat in ("tree", "bush", "rock"):
            vi = vegetation_info(b["mesh"], b)
            if vi: bb = (*vi[0], *vi[1]); leaf = vi[2]
        base = os.path.splitext(b["mesh"])[0]
        # trees: Darkfall's own model too (unique trees keep it, see ref/tree_keep.txt; the generator decides)
        if cat in ("building", "prop", "water", "other", "tree"):
            if b["mesh"] not in exported and b["mesh"] not in failed:
                try:
                    ok = export_mesh(b["mesh"], b, mesh_dir, tex_dir, cache, matinfo)
                except Exception as e:
                    print("  mesh fail", b["mesh"], e); ok = False
                (exported if ok else failed).add(b["mesh"])
            if b["mesh"] in failed and cat != "tree": cat = "skipped_" + cat   # a tree without its model still gets a Gaia tree
        cats[cat] = cats.get(cat, 0) + 1
        rows.append([cat, base, o["type"], *("%.4f" % v for v in o["pos"]), *("%.6f" % v for v in q), 1,
                     *("%.3f" % v for v in bb), o["guid"], b["source"], *("%.3f" % v for v in leaf)])
    with open(os.path.join(out, "placements.csv"), "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["category", "mesh", "type_id", "x", "y", "z", "qx", "qy", "qz", "qw", "scale",
                    "bmin_x", "bmin_y", "bmin_z", "bmax_x", "bmax_y", "bmax_z", "guid", "source_xml", "color_r", "color_g", "color_b"])
        w.writerows(rows)
    json.dump(matinfo, open(os.path.join(out, "materials.json"), "w"), indent=1)
    with open(os.path.join(out, "materials.csv"), "w", newline="") as f:
        w = csv.writer(f); w.writerow(["material", "texture", "alpha", "water", "shader"])
        for k, v in matinfo.items(): w.writerow([k, v["texture"] or "", int(v["alpha"]), int(v["water"]), v["shader"]])
    return cats


SEA_LEVEL = 214.8376  # Darkfall's sea (terrain_*_waterplain_coast / water_level_textured surface)

def grid_origin(tile):
    """Tile centre from its grid name: column letters A..Z, AA.. (x = -15872 + 1024 col), row 1.. (z = 15872 - 1024 (row-1))."""
    m = re.fullmatch(r"([A-Z]+)(\d+)", tile.upper()); L, n = m.group(1), int(m.group(2))
    col = ord(L[0]) - 65 if len(L) == 1 else 26 + ord(L[1]) - 65
    return (-15872.0 + 1024 * col, 0.0, 15872.0 - 1024 * (n - 1))


def export_ocean_tile(tile, lv, B, bounds, out, mesh_dir, tex_dir, t0):
    """Open-sea tile (no .ter): the level holds Darkfall's sea surface, sea floor and anything built at sea."""
    origin = grid_origin(tile)
    cats = export_objects(lv, B, bounds, out, mesh_dir, tex_dir)
    ys = [o["pos"][1] for o in lv["objects"]] or [SEA_LEVEL]
    meta = dict(tile=tile.upper(), origin_x=origin[0], origin_y=0.0, origin_z=origin[2], size=1024.0, resolution=0,
                corner_x=origin[0] - 512, corner_z=origin[2] - 512, min_height=float(min(ys + [SEA_LEVEL - 60])), max_height=SEA_LEVEL,
                uncovered_samples=0, cavern=False, ocean=True, patch_quads=0, sea_level=SEA_LEVEL,
                sea_level_note="ocean tile: no terrain; sea surface + sea floor are Darkfall meshes in placements.csv",
                layers=[], categories=cats,
                axes="Darkfall world == Unity world: Y up, X/Z ground, metres, left-handed; rotation quaternions are Unity xyzw")
    json.dump(meta, open(os.path.join(out, "meta.json"), "w"), indent=1)
    print("  %s ocean tile done %.1fs: %s" % (tile, time.time() - t0, cats))


def export_tile(tile, terrain_only=False):
    t0 = time.time(); tl = tile.lower(); out = os.path.join(OUT, tile.upper())
    # Darkfall meshes and textures are shared by all tiles: Export/_shared/meshes, Export/_shared/textures
    mesh_dir, tex_dir = os.path.join(OUT, "_shared", "meshes"), os.path.join(OUT, "_shared", "textures")
    for d in (out, mesh_dir, tex_dir): os.makedirs(d, exist_ok=True)
    B = read_bindings(); bounds = read_bounds()
    lv = read_level(os.path.join(DF, "level", tl + ".lvl"))
    terr = [o for o in lv["objects"] if B.get(o["type"], {}).get("mesh", "").endswith(".ter")]
    if not terr:
        if not re.fullmatch(r"[A-Z]{1,2}\d\d", tile.upper()): raise SystemExit("no terrain in " + tile)
        if terrain_only: return
        return export_ocean_tile(tile, lv, B, bounds, out, mesh_dir, tex_dir, t0)
    origin = terr[0]["pos"]
    ter = read_terrain(os.path.join(DF, "mesh", B[terr[0]["type"]]["mesh"]))
    H, S, ids, holes = rasterize(ter, fill=False)
    top, bot, cnt = LAYERS["top"], LAYERS["bot"], LAYERS["cnt"]
    if holes:
        print("  %d grid points not covered by this tile's terrain triangles" % holes)
        uncovered = np.isnan(H)
        neighbour_heights(H, tile.upper(), origin, B)  # exact heights from the neighbouring tile's mesh
        H2, S2, _, _ = rasterize(ter, fill=True)       # splat (and any height still missing) grown from covered samples
        S[uncovered] = S2[uncovered]
        still = np.isnan(H); H[still] = H2[still]
        if still.any(): print("  WARNING: %d samples estimated (no terrain mesh covers them)" % still.sum())
    H += origin[1]
    hmin, hmax = float(H.min()), float(H.max()); span = max(hmax - hmin, 1.0)
    H.astype("<f4").tofile(os.path.join(out, "heights.f32"))
    cavern = tile.upper() in CAVERN
    patch_quads, patch_tris = (0, 0) if cavern else overhang_patch(ter, top, bot, cnt, origin, out, tile)
    if patch_quads: print("  overhang patch: %d terrain quads -> %d Darkfall triangles" % (patch_quads, patch_tris))
    if cavern:  # exact .ter geometry as a mesh (world coords, OBJ: -X + flipped winding, parsed back in Unity)
        v = ter["v"]; pp = v["p"].astype(np.float64) + np.array([origin[0], origin[1], origin[2]])
        nn = v["n"]; idx = ter["idx"]
        L = ["o terrain_%s" % tile.upper()]
        L += ["v %.4f %.4f %.4f" % (-x, y, z) for x, y, z in pp]
        L += ["vn %.5f %.5f %.5f" % (-a, b, c) for a, b, c in nn]
        for a, b, c in idx + 1:
            L.append("f %d//%d %d//%d %d//%d" % (a, a, c, c, b, b))
        open(os.path.join(out, "terrain_mesh.obj"), "w").write(chr(10).join(L) + chr(10))
        vertex_weights(ter)[1].astype("<f4").tofile(os.path.join(out, "terrain_weights.f32"))  # nv x layers, meta.layers order
        print("  cavern tile: terrain_mesh.obj %d verts %d tris" % (len(pp), len(idx)))
    np.round((H - hmin) / span * 65535).astype("<u2").tofile(os.path.join(out, "heightmap.r16"))
    tot = S.sum(2, keepdims=True); tot[tot == 0] = 1; S /= tot
    layers = []
    for k, mid in enumerate(ids):
        g = np.round(S[:, :, k] * 255).astype(np.uint8)  # RGB, not L: Unity's LoadImage puts 8-bit grey into alpha only
        Image.fromarray(np.stack([g, g, g], -1)).save(os.path.join(out, "splat_%02d.png" % mid))
        layers.append(dict(id=mid, name=INV.get(mid, "?"), file="splat_%02d.png" % mid, share=round(float(S[:, :, k].mean()), 5),
                           mean_rgb=INVRGB.get(mid, [0.2, 0.2, 0.2])))
    print("  terrain %.1fs heights %.2f..%.2f layers %s" % (time.time() - t0, hmin, hmax, [l["name"] for l in layers]))
    if terrain_only:  # objects unchanged: refresh only the terrain fields of meta.json
        mp = os.path.join(out, "meta.json"); meta = json.load(open(mp))
        meta.update(min_height=hmin, max_height=hmax, uncovered_samples=holes, layers=layers, patch_quads=patch_quads,
                    heights_f32="heights.f32 float32 LE, same layout, exact TIN samples (top surface where the TIN folds)")
        json.dump(meta, open(mp, "w"), indent=1)
        return
    cats = export_objects(lv, B, bounds, out, mesh_dir, tex_dir)
    meta = dict(tile=tile.upper(), origin_x=origin[0], origin_y=origin[1], origin_z=origin[2], size=1024.0, resolution=RES,
                corner_x=origin[0] - 512, corner_z=origin[2] - 512, min_height=hmin, max_height=hmax, uncovered_samples=holes,
                cavern=(tile.upper() in CAVERN), patch_quads=patch_quads, sea_level=-100000.0, sea_level_note="-100000 = no ocean in this tile; water comes from the water meshes",
                heightmap="heightmap.r16 uint16 LE, row-major, row = +Z (corner_z first), col = +X; h = min + v/65535*(max-min)",
                heights_f32="heights.f32 float32 LE, same layout, exact TIN samples (top surface where the TIN folds)",
                layers=layers, categories=cats,
                axes="Darkfall world == Unity world: Y up, X/Z ground, metres, left-handed; rotation quaternions are Unity xyzw")
    json.dump(meta, open(os.path.join(out, "meta.json"), "w"), indent=1)
    print("  %s done %.1fs: %s, %d meshes exported, %d failed" % (tile, time.time() - t0, cats, len(exported), len(failed)))


TERRAIN_ONLY = False

def _init(t):
    global TERRAIN_ONLY
    TERRAIN_ONLY = t

def _safe(tile):
    try:
        export_tile(tile, TERRAIN_ONLY); return tile, None
    except BaseException as e:
        return tile, repr(e)


if __name__ == "__main__":
    # python export.py S18 T18 ...        one or more tiles
    # python export.py --world [--force]  every terrain tile, 8 processes, skips tiles already exported
    # python export.py --world --terrain  heights / splats / overhang patches of every exported tile (objects untouched)
    args = sys.argv[1:]
    TERRAIN_ONLY = "--terrain" in args
    if "--ocean" in args:  # every grid level without terrain (open sea), 8 processes
        from multiprocessing import Pool
        lvls = sorted(os.path.basename(f)[:-4].upper() for f in os.listdir(os.path.join(DF, "level")) if f.endswith(".lvl"))
        todo = [t for t in lvls if re.fullmatch(r"[A-Z]{1,2}\d\d", t) and not os.path.exists(os.path.join(OUT, t, "meta.json"))]
        print("%d ocean tiles to export" % len(todo), flush=True)
        with Pool(8) as pool:
            for i, (t, err) in enumerate(pool.imap_unordered(_safe, todo), 1):
                if err: print("[%d/%d] %s %s" % (i, len(todo), t, err), flush=True)
        sys.exit(0)
    if "--world" in args:
        from multiprocessing import Pool
        tile_origins(read_bindings())
        tiles = [t.upper() for t in open(os.path.join(REF, "tiles.txt")).read().split() if not t.startswith("zz_")]
        exists = lambda t: os.path.exists(os.path.join(OUT, t, "meta.json"))
        todo = [t for t in tiles if exists(t)] if TERRAIN_ONLY else [t for t in tiles if "--force" in args or not exists(t)]
        print("%d tiles, %d to export" % (len(tiles), len(todo)), flush=True)
        fails = []
        with Pool(20 if TERRAIN_ONLY else 8, initializer=_init, initargs=(TERRAIN_ONLY,)) as pool:
            for i, (t, err) in enumerate(pool.imap_unordered(_safe, todo), 1):
                if err: fails.append((t, err))
                print("[%d/%d] %s %s" % (i, len(todo), t, err or "ok"), flush=True)
        open(os.path.join(OUT, "world_export_failures.txt"), "w").write("\n".join("%s %s" % f for f in fails))
        print("done, %d failures" % len(fails), flush=True)
    else:
        for t in [a for a in args if not a.startswith("--")] or ["S18"]: export_tile(t, TERRAIN_ONLY)
