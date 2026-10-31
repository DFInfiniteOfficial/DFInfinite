"""DFMirror dungeon export (game chat, 2026-10-27; audit3 W4-A / L5-01).
Darkfall dungeon level pages (<tile>_dungeon<n>.lvl, ~2 km under the surface, no terrain) -> DFMirror-owned export:
  64bit/UnityClient/Tools/out/dungeons/<PAGE>/placements.csv + meta.json, dungeons.json (index)
  64bit/UnityClient/Tools/out/dungeons/_shared/meshes/<mesh>.obj/.mtl/.mat.json, textures/*.png
Meshes that already have a Darkfall prefab in the world chat's Assets/DFWorld/DF/Prefabs are referenced, not exported again.
Reads Darkfall data + World/Tools/ref (read only); never writes outside unity_mirror/Tools.
The mesh / texture writers are copies of World/Tools/export.py (export_mesh, texture_png, mat_to_quat).
  python -B export_dungeons.py            every dungeon page (+ dungeons.json)
  python -B export_dungeons.py n23_dungeon1 ...
"""
import sys, os, json, csv, math
sys.dont_write_bytecode = True
from PIL import Image
from dfread import *

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
REFW = str(dfi.UNITY_WORLD / "Tools" / "ref")
OUT = str(dfi.UNITY / "Tools" / "out" / "dungeons")
WORLD_PREFABS = str(dfi.UNITY / "Project" / "Assets" / "DFWorld" / "DF" / "Prefabs")


def mat_to_quat(m):
    R = m.T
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


def export_mesh(mesh_name, binding, mesh_dir, tex_dir, cache):
    base = os.path.splitext(mesh_name)[0]
    if os.path.exists(os.path.join(mesh_dir, base + ".mat.json")): return True
    mine = {}
    m = read_mesh(os.path.join(DF, "mesh", mesh_name))
    if m["animated"] or m["pos"] is None: return False
    pos, nrm, uv = m["pos"], m["normal"], m["uv"]
    shaders = {s: sh for s, sh, _ in binding["subsets"]}
    lines = ["mtllib %s.mtl" % base]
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
        mine[mname] = dict(texture=png, shader=shader, alpha=("_a" in sl or "alpha" in sl or "tent" in sl or "pine" in sl or "ckey" in sl),
                           water="water" in sl)
        mtl += ["newmtl " + mname, "Kd 1 1 1"] + (["map_Kd ../textures/" + png] if png else [])
        lines.append("g sub%d" % k); lines.append("usemtl " + mname)
        for a, b, c in m["idx"][mat["firstFace"]:mat["firstFace"] + mat["faceCount"]] + 1:
            if uv is not None and nrm is not None: lines.append("f %d/%d/%d %d/%d/%d %d/%d/%d" % (a, a, a, c, c, c, b, b, b))
            elif uv is not None: lines.append("f %d/%d %d/%d %d/%d" % (a, a, c, c, b, b))
            else: lines.append("f %d %d %d" % (a, c, b))
    for name, text in ((base + ".obj", "\n".join(lines) + "\n"), (base + ".mtl", "\n".join(mtl) + "\n"), (base + ".mat.json", json.dumps(mine))):
        tmp = os.path.join(mesh_dir, "%s.%d.tmp" % (name, os.getpid())); open(tmp, "w").write(text); os.replace(tmp, os.path.join(mesh_dir, name))
    return True


def pages(args):
    lv = os.path.join(DF, "level")
    if args: return [a.lower().replace(".lvl", "") for a in args]
    return sorted(f[:-4] for f in os.listdir(lv) if f.endswith(".lvl") and "_dungeon" in f)


def main():
    B = read_bindings(os.path.join(REFW, "world_bindings.bin"))
    prefabs = {os.path.splitext(f)[0] for f in os.listdir(WORLD_PREFABS) if f.endswith(".prefab")}
    mesh_dir, tex_dir = os.path.join(OUT, "_shared", "meshes"), os.path.join(OUT, "_shared", "textures")
    for d in (mesh_dir, tex_dir): os.makedirs(d, exist_ok=True)
    exported, failed, cache, index = set(), set(), {}, []
    for page in pages(sys.argv[1:]):
        lv = read_level(os.path.join(DF, "level", page + ".lvl"))
        rows, stats = [], dict(world=0, mirror=0, skipped=0)
        for o in lv["objects"]:
            b = B.get(o["type"])
            if not b or not b["mesh"].lower().endswith(".sfm"): stats["skipped"] += 1; continue
            base = os.path.splitext(b["mesh"])[0]
            shader = (b["globalShader"] if b["globalEnabled"] else ";".join(s for _, s, _ in b["subsets"])).lower()
            if base in prefabs: src = "world"
            else:
                if b["mesh"] not in exported and b["mesh"] not in failed:
                    try: ok = export_mesh(b["mesh"], b, mesh_dir, tex_dir, cache)
                    except Exception as e: print("  mesh fail", b["mesh"], e); ok = False
                    (exported if ok else failed).add(b["mesh"])
                if b["mesh"] in failed: stats["skipped"] += 1; continue
                src = "mirror"
            stats[src] += 1
            M, P = placement_matrix(o["rot"], o["pos"]); q = mat_to_quat(M)
            rows.append([src, base, o["type"], *("%.4f" % v for v in o["pos"]), *("%.6f" % v for v in q), o["guid"], shader])
        if not rows: print(page, "no drawable objects - skipped"); continue
        d = os.path.join(OUT, page.upper()); os.makedirs(d, exist_ok=True)
        with open(os.path.join(d, "placements.csv"), "w", newline="") as f:
            w = csv.writer(f); w.writerow(["source", "mesh", "type_id", "x", "y", "z", "qx", "qy", "qz", "qw", "guid", "shader"]); w.writerows(rows)
        meta = dict(page=page, scene=page.upper(), center=list(lv["center"]), radius=lv["radius"], objects=len(rows), **stats)
        json.dump(meta, open(os.path.join(d, "meta.json"), "w"), indent=1)
        index.append(meta)
        print(page, stats, flush=True)
    if not sys.argv[1:]:
        json.dump(index, open(os.path.join(OUT, "dungeons.json"), "w"), indent=1)
    print("done: %d pages, %d meshes exported, %d failed: %s" % (len(index), len(exported), len(failed), sorted(failed)[:40]))


if __name__ == "__main__":
    main()
