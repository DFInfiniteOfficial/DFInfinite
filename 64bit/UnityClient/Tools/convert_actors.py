"""Darkfall actor definitions (xml/animations/<model>.xml) -> neutral JSON + PNG textures for the Unity mirror.

Reads (never writes) 64bit\\Client\\data\\dev\\dfdata. Writes:
  Tools\\out\\characters\\<model>.json       skeleton + skinned parts (consumed by DFCharacterImport.cs in the Unity project)
  Project\\Assets\\DFMirror\\Characters\\_Textures\\<tex>.png   (decoded DDS, shared by all models)

Formats (verified against rebuild64/native static_mesh.cpp, actor_reference_pose.hpp, world_renderer_dx11.cpp):
  .sfam = SFAM v1: 32-byte header, 76-byte materials + texture names, D3DVERTEXELEMENT9 decl, vertices, indices,
          skin info (6 u32), skin subsets (7 u32 + palette slot->bone pairs), reference bones (64-byte name, id, parent,
          pos[3], quat[4]). Vertex (stride 48): pos f3 @0, blend weight f3 @12 (only [0] used), blend indices ubyte4 @24 (palette slots,
          2 influences: w for [0], 1-w for [1]), normal f3 @28, uv f2 @40. Units: inches.
  Skin subset fields: 0 material, 1 attribute id, 2 faceStart, 3 faceCount, 4 vertexStart, 5 vertexCount, 6 #mappings.
  Coordinates: Darkfall == Unity (left-handed, Y up), winding kept, uv v -> 1-v (PNG rows top-down).
Textures: the player races' default body textures come from the paperdoll item whose ResourceName equals the definition's
ResourceType (xml-files/common/paperdoll, e.g. r_Alfar Female), per (mesh file, MaterialID); otherwise the .sfam's own
texture name (texture/dds/<base>.dds). texture_of_doom_* (engine placeholder) -> untextured.

Usage: python convert_actors.py [model ...]   (default: player races + common monsters)
       python convert_actors.py --parts NAME... | --parts-standard | --parts-missing FILE | --outfits [model...]
       (v1.1 equipment parts, see parts_main)
       python convert_actors.py --content-sweep | --characters-sweep [--force] | --styles   (2026-10-26 Wave C/D)
       python convert_actors.py --effects NAME... | --effects-missing FILE | --effects-standard   (v1.3 effect textures)
"""
import json, os, struct, sys, glob, re
import xml.etree.ElementTree as ET
import numpy as np
from PIL import Image

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
DF = str(dfi.CLIENT64 / "data" / "dev" / "dfdata")
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "out", "characters")
# Unity project the textures / shader table / effect PNGs go to: env DFMIRROR_PROJECT (a folder name next to Tools, e.g.
# Project_chars for a private round-2 copy, or an absolute path); default the shared Project.
PROJECT = os.path.join(HERE, "..", os.environ.get("DFMIRROR_PROJECT", "Project"))
TEXOUT = os.path.join(PROJECT, "Assets", "DFMirror", "Characters", "_Textures")

RACES = [f"{r}_{s}" for r in ("hum", "alfar", "mirdain", "mahirim", "ork", "dwarf") for s in ("m", "f")]
MONSTERS = ["goblin_fighter", "goblin_scout", "goblin_juvenile", "goblin_king", "goblin_leader", "goblin_marauder",
            "goblin_shaman", "goblin_warlord", "goblin_worker", "hobgoblin", "hobgoblin_elite", "hobgoblin_grunt",
            "hobgoblin_officer", "hobgoblin_veteran", "ork_soldier", "ork_thug", "ork_veteran", "ork_warmonger",
            "ork_bruiser", "ork_berserker", "ork_protector", "ork_acolyte", "human_fighter_m_01", "human_fighter_f_01",
            "human_bandit_01", "human_outlaw", "human_man_at_arms", "human_enforcer", "human_brawler"]


def norm(n):
    n = n.replace("\\", "/").lower()
    while "//" in n: n = n.replace("//", "/")
    return n


def read_sfam(path):
    b = open(path, "rb").read(); o = 0
    def u32():
        nonlocal o; v = struct.unpack_from("<I", b, o)[0]; o += 4; return v
    magic, ver = u32(), u32()
    if magic != 0x4D414653 or ver != 1: raise ValueError("not SFAM v1")
    nv, ni, nel, fvf, stride, ibits, kind, nmat = [u32() for _ in range(8)]
    mats = []
    for _ in range(nmat):
        props = b[o:o + 76]; o += 76; nt = struct.unpack_from("<I", props, 0)[0]; tex = []
        for _ in range(nt):
            n = u32(); tex.append(b[o:o + n].split(b"\0")[0].decode("latin1")); o += n
        mats.append(tex)
    decl = {}
    for _ in range(nel):
        s, off = struct.unpack_from("<HH", b, o); t, m, u, ui = b[o + 4:o + 8]; o += 8
        if s == 0: decl[(u, ui)] = (off, t)
    if stride != 48 or decl.get((0, 0)) != (0, 2) or decl.get((1, 0)) != (12, 2) or decl.get((2, 0)) != (24, 4) \
            or decl.get((3, 0)) != (28, 2) or decl.get((5, 0)) != (40, 1):
        raise ValueError(f"unsupported vertex layout stride {stride} {decl}")
    vb = np.frombuffer(b, np.uint8, nv * stride, o).reshape(nv, stride); o += nv * stride
    idx = np.frombuffer(b, "<u2" if ibits == 16 else "<u4", ni, o).astype(np.int64); o += ni * (ibits // 8)
    si = [u32() for _ in range(6)]
    if not 1 <= si[0] <= 4: raise ValueError(f"influences per vertex {si[0]} not in 1..4")
    subsets = []
    for _ in range(si[4]):
        f = [u32() for _ in range(7)]; mp = [(u32(), u32()) for _ in range(f[6])]; subsets.append((f, dict(mp)))
    bones = []
    for i in range(si[5]):
        name = b[o:o + 64].split(b"\0")[0].decode("latin1"); o += 64; bid, par = u32(), u32()
        pq = struct.unpack_from("<7f", b, o); o += 28
        if bid != i: raise ValueError("bone id != index")
        bones.append(dict(name=name, parent=par, pos=list(pq[:3]), rot=list(pq[3:])))
    if o != len(b): raise ValueError(f"trailing bytes {len(b) - o}")
    f32 = lambda off, n: vb[:, off:off + 4 * n].copy().view("<f4").reshape(nv, n)
    k = si[0]   # influences: k-1 explicit blend weights (f3 @12), the last = 1 - sum; palette slots ubyte4 @24
    w = f32(12, 3)[:, :max(k - 1, 0)]
    ws = np.concatenate([w, (1 - w.sum(1))[:, None]], 1) if k > 1 else np.ones((nv, 1), np.float32)
    return dict(nv=nv, pos=f32(0, 3), w=f32(12, 1)[:, 0], ws=ws, bi=vb[:, 24:24 + k].copy(), nrm=f32(28, 3), uv=f32(40, 2),
                idx=idx, mats=mats, subsets=subsets, bones=bones, influences=k)


def skin_weights(pf, m):
    """Per vertex up to 4 (bone, weight) pairs, heaviest first (skeleton bone ids via each skin subset's palette).
    2 influences give exactly the old two-bone result; dire_zombie & co. carry 3."""
    nv = m["nv"]; k = m["influences"]
    B = np.zeros((nv, 4), np.int32); W = np.zeros((nv, 4), np.float32); W[:, 0] = 1
    covered = np.zeros(nv, bool)
    for f, mp in m["subsets"]:
        vs, vc = f[4], f[5]
        for v in range(vs, vs + vc):
            acc = {}
            for j in range(k):
                wj = float(min(1, max(0, m["ws"][v, j]))); sl = int(m["bi"][v, j])
                if wj <= 0 and j > 0: continue
                if sl not in mp:
                    if wj < 1e-6: continue
                    raise ValueError(f"{pf}: vertex {v} slot not mapped")
                acc[mp[sl]] = acc.get(mp[sl], 0.0) + wj
            items = sorted(acc.items(), key=lambda x: -x[1])[:4]
            tot = sum(x[1] for x in items) or 1.0
            if len(items) == 1: items = [(items[0][0], 1.0)]; tot = 1.0
            for j, (b, wv) in enumerate(items): B[v, j] = b; W[v, j] = wv / tot
            for j in range(len(items), 4): B[v, j] = items[0][0]; W[v, j] = 0
            covered[v] = True
    return B, W, covered


def skin_fields(B, W):
    d = dict(bone0=B[:, 0].tolist(), bone1=B[:, 1].tolist(), weight0=np.round(W[:, 0], 5).tolist(), weight1=np.round(W[:, 1], 5).tolist())
    if (W[:, 2:] > 1e-5).any():
        d.update(bone2=B[:, 2].tolist(), bone3=B[:, 3].tolist(), weight2=np.round(W[:, 2], 5).tolist(), weight3=np.round(W[:, 3], 5).tolist())
    return d


def actor_def(model):
    p = os.path.join(DF, "xml", "animations", model + ".xml")
    root = ET.parse(p).getroot()
    rt = root.find("GameInfo/ResourceType"); rtype = rt.get("Value") if rt is not None else ""
    meshes = root.find("RenderInformation/FileName/Normal/Meshes")
    parts = []
    if meshes is not None:
        n = int(meshes.find("NumberOfSets/SFInteger").get("Value"))
        for i in range(n):
            e = meshes.find(f"Set{i}/SFString")
            if e is not None: parts.append(e.get("Value"))
    return rtype, parts


_paperdoll = None
def paperdoll():
    """ResourceName (lower) -> {(mesh file lower, material id): (texture, shader)} (first item of that name wins)."""
    global _paperdoll
    if _paperdoll is None:
        _paperdoll = {}
        for f in sorted(glob.glob(os.path.join(DF, "xml-files", "common", "paperdoll", "paperdollitems_*.xml"))):
            for it in ET.parse(f).getroot().findall("SFPaperdollItem"):
                key = (it.get("ResourceName") or "").lower()
                if key in _paperdoll: continue
                m = {}
                for mi in it.findall("SFMeshItem"):
                    if mi.get("MeshItemName") != "SUBSET_MESHITEM": continue
                    for pr in mi.findall("SFMaterialShaderPair"):
                        t = pr.find("SFMaterialItem"); s = pr.find("SFShaderItem")
                        m[(norm(mi.get("FileName")), int(pr.get("MaterialID")))] = (t.get("TextureName") if t is not None else "", s.get("ShaderName") if s is not None else "")
                _paperdoll[key] = m
    return _paperdoll


_npcdoll = None
def npc_paperdoll():
    """NPC paperdolls (paperdollitems_npc *.xml, SFPaperdollItemNPC): ResourceName (lower) -> {material id: (texture, shader)}
    of the first NPC outfit of that resource (FileName NULL = the definition's own body mesh). NPC .sfam files carry only
    texture_of_doom placeholders; the client textures them from these outfits (2026-10-26)."""
    global _npcdoll
    if _npcdoll is None:
        _npcdoll = {}
        for f in sorted(glob.glob(os.path.join(DF, "xml-files", "common", "paperdoll", "paperdollitems_npc*.xml"))):
            for it in ET.parse(f).getroot().findall("SFPaperdollItemNPC"):
                key = (it.get("ResourceName") or "").lower()
                if key in _npcdoll: continue
                m = {}
                for mi in it.findall("SFMeshItem"):
                    for pr in mi.findall("SFMaterialShaderPair"):
                        t = pr.find("SFMaterialItem"); sh = pr.find("SFShaderItem")
                        m.setdefault(int(pr.get("MaterialID") or 0), (t.get("TextureName") if t is not None else "", sh.get("ShaderName") if sh is not None else ""))
                if m: _npcdoll[key] = m
    return _npcdoll


def texture_png(name):
    """authored texture name -> PNG basename in _Textures (None if absent / placeholder)."""
    if not name: return None
    base = os.path.basename(norm(name))
    stem = os.path.splitext(base)[0]
    if stem.startswith("texture_of_doom"): return None
    src = os.path.join(DF, "texture", "dds", stem + ".dds")
    if not os.path.exists(src):
        alt = os.path.join(DF, "texture", base)
        if not os.path.exists(alt): return None
        src = alt
    dst = os.path.join(TEXOUT, stem + ".png")
    if not os.path.exists(dst):
        os.makedirs(TEXOUT, exist_ok=True)
        im = Image.open(src); im.load()
        im = im.convert("RGBA") if im.mode in ("RGBA", "LA", "P") else im.convert("RGB")
        im.save(dst, optimize=False, compress_level=6)
    return stem + ".png"


# Round 2 (2026-10-26): ten older NPC definitions (NPC_hum_m_normal_01.sfam & co., ResourceType r_npc human male ...) carry
# only texture_of_doom placeholders and no paperdoll entry names them, so they were drawn untextured grey. Their UV layouts
# were matched against the unreferenced NPC sheets in texture/dds (UV wireframe overlays, scratch uvfit/sheet.py): the
# 'a' sheet (face / hands) is texture_of_doom_01, the 'b' sheet (clothes) texture_of_doom_02. model -> {material: texture}.
LEGACY_NPC_TEXTURES = {
    "npc_hum_m_normal_01": {0: "tex_npc_hum_m_ped_01.dds", 1: "tex_npc_hum_m_ped_01.dds"},
    "npc_hum_m_big_01": {0: "tex_npc_hum_m_butcher_01.dds", 1: "tex_npc_hum_m_butcher_01.dds"},
    "npc_hum_m_elder_01": {0: "tex_npc_hum_m_elder01.dds"},
    "npc_hum_f_normal_01": {0: "tex_npc_hum_f_ped01b.dds", 1: "tex_npc_hum_f_ped01a.dds"},
    "npc_hum_f_large_01": {0: "tex_npc_hum_f_ped02b.dds", 1: "tex_npc_hum_f_ped02a.dds"},
    "npc_ork_m_trader_01": {0: "tex_npc_ork_m_trader01.dds", 1: "tex_npc_ork_m_trader01.dds"},
    "npc_ork_m_elder_01": {0: "tex_npc_ork_elder01.dds", 1: "tex_npc_ork_elder01.dds"},
    "npc_ork_f_trader_01": {0: "tex_npc_ork_f_trader1b.dds", 1: "tex_npc_ork_f_1a.dds"},
    "npc_mir_f_trader_01": {0: "mir_f_npc_trader01.dds", 1: "mir_f_npc_trader01.dds"},
    "npc_dwf_m_elder_01": {0: "npc_dwf_m_elder03.dds", 1: "npc_dwf_m_elder03.dds"},
}
LEGACY_NPC_SHADER = "shaderanimckey.xml"   # what the NPC paperdolls give their sheets


def convert(model):
    rtype, partfiles = actor_def(model)
    if not partfiles: raise ValueError("no mesh sets")
    pd = paperdoll().get(rtype.lower(), {})
    gsh = global_shader(f"animations/{model}.xml"); ssh = xml_shaders(f"animations/{model}.xml")   # monsters: the def's own shader
    skel = None; parts = []
    for pf in partfiles:
        m = read_sfam(os.path.join(DF, "mesh", "sfa", pf))
        if skel is None: skel = m["bones"]
        else:
            if [x["name"] for x in m["bones"]] != [x["name"] for x in skel] or [x["parent"] for x in m["bones"]] != [x["parent"] for x in skel]:
                raise ValueError(f"{pf}: skeleton differs from the first part")
        nv = m["nv"]
        B, W, covered = skin_weights(pf, m)
        # triangles per material: attribute table (later subset with same attribute overwrites), drawn per material
        attrs = {}
        for f, _ in m["subsets"]: attrs[f[1]] = (f[2], f[3])
        tris = m["idx"].reshape(-1, 3)
        subs = []
        for mat in range(len(m["mats"])):
            faces = [tris[fs:fs + fc] for f, _ in m["subsets"] if f[0] == mat for fs, fc in [attrs[f[1]]]]
            if not faces: continue
            tex, shader = pd.get((norm(pf), mat), (None, None))
            if tex is None: tex = m["mats"][mat][0] if m["mats"][mat] else ""
            if os.path.basename(norm(tex or "")).startswith("texture_of_doom") or not tex:
                nt = npc_paperdoll().get(rtype.lower(), {}).get(mat)
                if nt and nt[0]: tex, shader = nt[0], shader or nt[1]
                elif mat in LEGACY_NPC_TEXTURES.get(model.lower(), {}): tex, shader = LEGACY_NPC_TEXTURES[model.lower()][mat], shader or LEGACY_NPC_SHADER
            subs.append(dict(material=mat, texture=texture_png(tex), authored=tex or "", shader=shader or ssh.get(mat) or gsh or "",
                             indices=np.concatenate(faces).reshape(-1).tolist()))
        uv = m["uv"].copy(); uv[:, 1] = 1 - uv[:, 1]
        parts.append(dict(name=os.path.splitext(pf)[0], vertexCount=nv, uncovered=int((~covered).sum()),
                          positions=np.round(m["pos"], 5).reshape(-1).tolist(), normals=np.round(m["nrm"], 5).reshape(-1).tolist(),
                          uvs=np.round(uv, 6).reshape(-1).tolist(), **skin_fields(B, W), submeshes=subs))
    allpos = np.concatenate([np.array(p["positions"]).reshape(-1, 3) for p in parts])
    out = dict(model=model, resourceType=rtype, bones=skel, parts=parts,
               boundsMin=allpos.min(0).tolist(), boundsMax=allpos.max(0).tolist())
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, model + ".json"), "w") as f: json.dump(out, f, separators=(",", ":"))
    return out


# ---------------------------------------------------------------- v1.1 parts (equipment / hair / weapons)
# Mesh parts named by the mirror's parts table (MIRROR_PROTOCOL.md "## v1.1 parts"): skinned .sfam parts (armour swaps,
# helmets drawn on the actor skeleton) and rigid .sfm meshes (hair, beards, helmets, weapons, shields attached to bones).
# Writes Tools\out\parts\<mesh basename>.json (key = lower-case basename incl. extension, e.g. hum_m_torso02.sfam,
# hum_m_hair_01.sfm) + PNG textures into the shared _Textures folder; DFCharacterImport.ImportParts builds the assets.
PARTS_OUT = os.path.join(HERE, "out", "parts")
WEAPON_RE = re.compile(r"sword|axe|mace|club|dagger|staff|bow|shield|spear|halberd|hammer|blade|knife|flail|scythe|wand")
STANDARD_ATTACH_RE = re.compile(r"hair|chin|beard|mustache|helmet")


def read_sfme(path):
    """Rigid SFME v1 (.sfm): generic D3DVERTEXELEMENT9 declaration; materials carry their attribute range @56."""
    b = open(path, "rb").read(); o = 0
    def u32():
        nonlocal o; v = struct.unpack_from("<I", b, o)[0]; o += 4; return v
    magic, ver = u32(), u32()
    if magic != 0x454D4653 or ver != 1: raise ValueError("not SFME v1")
    nv, ni, nel, fvf, stride, ibits, kind, nmat = [u32() for _ in range(8)]
    mats = []
    for _ in range(nmat):
        props = b[o:o + 76]; o += 76; nt = struct.unpack_from("<I", props, 0)[0]; tex = []
        for _ in range(nt):
            n = u32(); tex.append(b[o:o + n].split(b"\0")[0].decode("latin1")); o += n
        attr, ff, fc, fv, vc = struct.unpack_from("<5I", props, 56)
        mats.append(dict(tex=tex, firstFace=ff, faceCount=fc))
    decl = {}
    for _ in range(nel):
        s, off = struct.unpack_from("<HH", b, o); t, m, u, ui = b[o + 4:o + 8]; o += 8
        if s == 0 and (u, ui) not in decl: decl[(u, ui)] = (off, t)
    vb = np.frombuffer(b, np.uint8, nv * stride, o).reshape(nv, stride); o += nv * stride
    idx = np.frombuffer(b, "<u2" if ibits == 16 else "<u4", ni, o).astype(np.int64)
    def f32(usage, n):
        e = decl.get((usage, 0))
        if e is None: return None
        off, t = e
        if t != n - 1: raise ValueError(f"usage {usage}: declaration type {t} != float{n}")
        return vb[:, off:off + 4 * n].copy().view("<f4").reshape(nv, n)
    pos = f32(0, 3)
    if pos is None: raise ValueError("no position")
    nrm = f32(3, 3); uv = f32(5, 2)
    col = None
    e = decl.get((10, 0))
    if e is not None and e[1] == 4:   # D3DDECLTYPE_D3DCOLOR: bytes B G R A -> RGBA 0..1 (sfx shaders take alpha from it)
        c = vb[:, e[0]:e[0] + 4].astype(np.float32) / 255.0
        col = c[:, [2, 1, 0, 3]]
    return dict(nv=nv, pos=pos, col=col, nrm=nrm if nrm is not None else np.tile([0, 1, 0], (nv, 1)).astype(np.float32),
                uv=uv if uv is not None else np.zeros((nv, 2), np.float32), idx=idx, mats=mats)


def skinned_part(pf, m, pd=None):
    """One .sfam part (read_sfam result) -> part dict (bone weights mapped to the skeleton, triangles per material)."""
    pd = pd or {}
    nv = m["nv"]
    B, W, covered = skin_weights(pf, m)
    attrs = {}
    for f, _ in m["subsets"]: attrs[f[1]] = (f[2], f[3])
    tris = m["idx"].reshape(-1, 3)
    subs = []
    for mat in range(len(m["mats"])):
        faces = [tris[fs:fs + fc] for f, _ in m["subsets"] if f[0] == mat for fs, fc in [attrs[f[1]]]]
        if not faces: continue
        tex, shader = pd.get((norm(pf), mat), (None, None))
        if tex is None: tex = m["mats"][mat][0] if m["mats"][mat] else ""
        subs.append(dict(material=mat, texture=texture_png(tex), authored=tex or "", shader=shader or "",
                         indices=np.concatenate(faces).reshape(-1).tolist()))
    uv = m["uv"].copy(); uv[:, 1] = 1 - uv[:, 1]
    return dict(name=os.path.splitext(os.path.basename(pf))[0], vertexCount=nv, uncovered=int((~covered).sum()),
                positions=np.round(m["pos"], 5).reshape(-1).tolist(), normals=np.round(m["nrm"], 5).reshape(-1).tolist(),
                uvs=np.round(uv, 6).reshape(-1).tolist(), **skin_fields(B, W), submeshes=subs)


def xml_item(name):
    """xml/waw item -> (mesh file, {subset: default texture}, global shader)."""
    rel = norm(name)
    if rel.startswith("xml/"): rel = rel[4:]
    root = ET.parse(os.path.join(DF, "xml", rel)).getroot()
    fn = root.find("RenderInformation/FileName")
    active = fn.find("ActiveVersion/SFString").get("Value")
    mesh = fn.find(f"{active}/SFString").get("Value")
    sh = root.find("RenderInformation/Shaders"); tex = {}; shader = ""
    if sh is not None:
        av = sh.find("ActiveVersion/SFString"); ver = sh.find(av.get("Value")) if av is not None else None
        g = ver.find("GlobalShader/SFString") if ver is not None else None
        shader = g.get("Value") if g is not None else ""
        d = sh.find("DefaultTextures")
        if d is not None:
            for sub in d:
                t = sub.find("Texture0/SFString")
                if t is not None and sub.tag.startswith("Subset"): tex[int(sub.tag[6:])] = t.get("Value")
    return mesh, tex, shader


def global_shader(name):
    """xml item / actor definition -> its enabled GlobalShader name ('' when disabled or absent)."""
    rel = norm(name)
    if rel.startswith("xml/"): rel = rel[4:]
    try: root = ET.parse(os.path.join(DF, "xml", rel)).getroot()
    except Exception: return ""
    sh = root.find("RenderInformation/Shaders")
    av = sh.find("ActiveVersion/SFString") if sh is not None else None
    ver = sh.find(av.get("Value")) if av is not None else None
    g = ver.find("GlobalShader") if ver is not None else None
    if g is None or g.find("SFBool") is None or g.find("SFBool").get("Value", "").lower() == "false": return ""
    e = g.find("SFString")
    return e.get("Value") if e is not None else ""


def xml_shaders(name):
    """xml item -> {subset: shader} when its GlobalShader is disabled (SubsetShaders/ShaderN = subset N), else {}."""
    rel = norm(name)
    if rel.startswith("xml/"): rel = rel[4:]
    try: root = ET.parse(os.path.join(DF, "xml", rel)).getroot()
    except Exception: return {}
    sh = root.find("RenderInformation/Shaders")
    av = sh.find("ActiveVersion/SFString") if sh is not None else None
    ver = sh.find(av.get("Value")) if av is not None else None
    if ver is None: return {}
    g = ver.find("GlobalShader/SFBool")
    if g is None or g.get("Value", "").lower() != "false": return {}
    out = {}
    ss = ver.find("SubsetShaders")
    for x in (ss if ss is not None else []):
        e = x.find("SFString")
        if x.tag.startswith("Shader") and x.tag[6:].isdigit() and e is not None: out[int(x.tag[6:])] = e.get("Value")
    return out


def mesh_path(mesh):
    """mesh file name (any of x.sfm, mesh/x.sfm, x.sfam, mesh/sfa/x.sfam) -> absolute path."""
    base = os.path.basename(norm(mesh))
    for sub in (["mesh", "sfa"], ["mesh"]) if base.endswith(".sfam") else (["mesh"], ["mesh", "sfa"]):
        p = os.path.join(DF, *sub, base)
        if os.path.exists(p): return p
    raise FileNotFoundError(mesh)


def convert_part(name, extra_textures=()):
    """name = a mesh (.sfam / .sfm, any folder) or an xml/waw item. Returns the part key."""
    defaults, shader, subshaders = {}, "", {}
    if norm(name).endswith(".xml"): mesh, defaults, shader = xml_item(name); subshaders = xml_shaders(name)
    else: mesh = name
    path = mesh_path(mesh); key = os.path.basename(path).lower()
    if key.endswith(".sfam"):
        m = read_sfam(path)
        part = skinned_part(key, m); part["skinned"] = True; part["bones"] = m["bones"]
    else:
        m = read_sfme(path); nv = m["nv"]
        tris = m["idx"].reshape(-1, 3); subs = []
        for i, mt in enumerate(m["mats"]):
            if mt["faceCount"] == 0: continue
            tex = defaults.get(i) or (mt["tex"][0] if mt["tex"] else "")
            subs.append(dict(material=i, texture=texture_png(tex), authored=tex or "", shader=subshaders.get(i, shader),
                             indices=tris[mt["firstFace"]:mt["firstFace"] + mt["faceCount"]].reshape(-1).tolist()))
        if not subs: subs.append(dict(material=0, texture=texture_png(defaults.get(0, "")), authored=defaults.get(0, ""), shader=shader, indices=m["idx"].tolist()))
        uv = m["uv"].copy(); uv[:, 1] = 1 - uv[:, 1]
        part = dict(name=os.path.splitext(key)[0], vertexCount=nv, skinned=False, bones=[],
                    positions=np.round(m["pos"], 6).reshape(-1).tolist(), normals=np.round(m["nrm"], 5).reshape(-1).tolist(),
                    uvs=np.round(uv, 6).reshape(-1).tolist(), bone0=[], bone1=[], weight0=[], weight1=[], submeshes=subs)
        if m.get("col") is not None: part["colors"] = np.round(m["col"], 3).reshape(-1).tolist()
    part["key"] = key; part["materialCount"] = len(m["mats"])
    for t in extra_textures: texture_png(t)
    os.makedirs(PARTS_OUT, exist_ok=True)
    with open(os.path.join(PARTS_OUT, key + ".json"), "w") as f: json.dump(part, f, separators=(",", ":"))
    return key


def paperdoll_items(race_file_filter=None):
    """[(file, ResourceName, [SFMeshItem attrib dict + 'textures': [(mat, tex, shader)]])] for the race paperdoll files."""
    out = []
    for f in sorted(glob.glob(os.path.join(DF, "xml-files", "common", "paperdoll", "paperdollitems_*.xml"))):
        if race_file_filter and not race_file_filter(os.path.basename(f)): continue
        for it in ET.parse(f).getroot().findall("SFPaperdollItem"):
            items = []
            for mi in it.findall("SFMeshItem"):
                d = dict(mi.attrib); d["textures"] = []
                for pr in mi.findall("SFMaterialShaderPair"):
                    t = pr.find("SFMaterialItem"); s = pr.find("SFShaderItem")
                    d["textures"].append((int(pr.get("MaterialID") or 0), t.get("TextureName") if t is not None else "", s.get("ShaderName") if s is not None else ""))
                items.append(d)
            out.append((os.path.basename(f), it.get("ResourceName") or "", items))
    return out


def npc_paperdoll_items():
    """[(file, ResourceName, [SFMeshItem attrib dict + 'textures'])] of the NPC paperdolls (SFPaperdollItemNPC: every outfit of
    every NPC resource - shopkeepers, blacksmiths, guards ... - the client sends their textures as per-part overrides)."""
    out = []
    for f in sorted(glob.glob(os.path.join(DF, "xml-files", "common", "paperdoll", "paperdollitems_npc*.xml"))):
        for it in ET.parse(f).getroot().findall("SFPaperdollItemNPC"):
            items = []
            for mi in it.findall("SFMeshItem"):
                d = dict(mi.attrib); d["textures"] = []
                for pr in mi.findall("SFMaterialShaderPair"):
                    t = pr.find("SFMaterialItem"); sh = pr.find("SFShaderItem")
                    d["textures"].append((int(pr.get("MaterialID") or 0), t.get("TextureName") if t is not None else "", sh.get("ShaderName") if sh is not None else ""))
                items.append(d)
            out.append((os.path.basename(f), (it.get("ResourceName") or "") + " / " + (it.get("NPCName") or ""), items))
    return out


def standard_part_names():
    names, textures = set(), set()
    for f, rn, items in paperdoll_items():
        for d in items:
            fn = norm(d.get("FileName") or "")
            sub = d.get("MeshItemName") == "SUBSET_MESHITEM"
            if sub or (fn and STANDARD_ATTACH_RE.search(fn)):
                if fn and fn != "null": names.add(fn)
                for _, t, _ in d["textures"]: textures.add(t)
    for x in sorted(os.listdir(os.path.join(DF, "xml", "waw"))):
        if WEAPON_RE.search(x.lower()): names.add("waw/" + x.lower())
    return sorted(names), sorted(t for t in textures if t)


# Race attach points (xml-files/gamelogicinfo/attachpoints.xml): name -> (frame bone, translation m, YPR rotation rad).
def attach_points(model):
    r = ET.parse(os.path.join(DF, "xml-files", "gamelogicinfo", "attachpoints.xml")).getroot()
    for s in r.iter("SFAttachPointSet"):
        if s.find("DescriptionFilename/SFString").get("Value").lower() != f"animations/{model}.xml": continue
        out = {}
        for a in s.iter("SFAttachPoint"):
            t = a.find("SFTranslation/SFVector3"); ro = a.find("SFRotation/SFVector3")
            out[a.find("SFAttachPointName/SFString").get("Value")] = (a.find("SFFrameName/SFString").get("Value"),
                [float(t.get(k)) for k in "XYZ"], [float(ro.get(k)) for k in "XYZ"])
        return out
    return {}


RACE_FILES = {"hum": "human", "alfar": "alfar", "mirdain": "mirdain", "mahirim": "mahirim", "ork": "ork", "dwarf": "dwarf"}
SUBSET_INDEX = {"subset head": 0, "subset torso": 1, "subset arms": 2, "subset legs": 3}


def outfits(models=None):
    """Test outfits for the headless Unity capture: per race, the parts the client would publish (body defaults, face,
    hair/beard, a banded or plate set, sword + shield) resolved from the race paperdoll + attach points. Writes
    out\\outfits.json and converts every referenced mesh / texture."""
    models = models or RACES
    allitems = paperdoll_items()
    result = []
    for model in models:
        race, sex = model.split("_")
        pfile = f"paperdollitems_{RACE_FILES[race]} {'male' if sex == 'm' else 'female'}.xml"
        items = {rn.lower(): its for f, rn, its in allitems if f == pfile}
        bones = [b["name"] for b in json.load(open(os.path.join(OUT, model + ".json")))["bones"]]
        aps = attach_points(model)
        rtype, defparts = actor_def(model)
        def first(prefix): return next((rn for rn in items if rn.startswith(prefix.lower())), None)
        weapon_kits = [("waw/waw_sword001.xml", "AttachPoint_Weapon"), ("waw/waw_shield001.xml", "AttachPoint_Shield")]
        sets = {
            "banded": [rtype, first("r_Face_"), first("r_Hair_"), first("r_Beard_"), "r_Armor Banded Torso", "r_Armor Banded Arms",
                       "r_Armor Banded Pants", "r_Armor Banded Shoulders", "r_Armor Banded Elbows", "r_Armor Banded Girdle"],
            "plate": [rtype, first("r_Face_"), first("r_Beard_")] + [rn for rn in items if rn.startswith("r_armor full plate")],
        }
        for set_name, names in sets.items():
            parts = {i: dict(kind="subset", partIndex=i, mesh=os.path.basename(norm(p)), textures={}, shader="") for i, p in enumerate(defparts)}
            attached = []
            for rn in [n.lower() for n in names if n]:
                for d in items.get(rn, []):
                    fn = norm(d.get("FileName") or "")
                    if d.get("MeshItemName") in ("SUBSET_MESHITEM", "DUMMY_MESHITEM"):
                        i = SUBSET_INDEX.get((d.get("SubsetName") or "").lower())
                        if i is None or i not in parts: continue
                        if fn and fn != "null": parts[i]["mesh"] = os.path.basename(fn)
                        for mat, t, sh in d["textures"]:
                            parts[i]["textures"][mat] = t
                            if sh: parts[i]["shader"] = sh
                    elif d.get("MeshItemName") == "ATTACHED_MESHITEM" and fn and fn != "null":
                        ap = aps.get(d.get("AttachPointName") or "")
                        if not ap or ap[0] not in bones: continue
                        attached.append(dict(kind="attached", item=fn, ap=d.get("AttachPointName"), bone=bones.index(ap[0]), t=ap[1], r=ap[2],
                                             textures={m: t for m, t, _ in d["textures"]}, shader=next((sh for _, _, sh in d["textures"] if sh), "")))
            for item, apn in weapon_kits:
                ap = aps.get(apn)
                if ap and ap[0] in bones: attached.append(dict(kind="attached", item=item, ap=apn, bone=bones.index(ap[0]), t=ap[1], r=ap[2], textures={}, shader=""))
            out_parts = []
            for i in sorted(parts):
                p = parts[i]
                try: key = convert_part(p["mesh"], p["textures"].values())
                except Exception as e: print(f"  part {p['mesh']}: {type(e).__name__}: {e}"); continue
                out_parts.append(dict(mesh=key, partIndex=i, bone=-1, attached=False, t=[0, 0, 0], r=[0, 0, 0],
                                      textures=[dict(material=m, name=t) for m, t in sorted(p["textures"].items())], shader=p["shader"]))
            for a in attached:
                try:
                    mesh, defaults, shader = xml_item(a["item"])
                    key = convert_part(a["item"], list(a["textures"].values()) + list(defaults.values()))
                except Exception as e: print(f"  attached {a['item']}: {type(e).__name__}: {e}"); continue
                tex = dict(defaults); tex.update(a["textures"])
                out_parts.append(dict(mesh=key, partIndex=0, bone=a["bone"], attached=True, t=a["t"], r=a["r"], item=a["item"], attachPoint=a["ap"],
                                      textures=[dict(material=m, name=t) for m, t in sorted(tex.items())], shader=a["shader"] or shader))
            result.append(dict(model=model, name=set_name, parts=out_parts))
            print(f"OUTFIT {model:10s} {set_name:7s} " + " ".join(p["mesh"] for p in out_parts))
    with open(os.path.join(HERE, "out", "outfits.json"), "w") as f: json.dump(dict(outfits=result), f, indent=1)


def parts_main(args):
    """--parts NAME...   convert the named meshes / xml items
       --parts-standard  every paperdoll body/armour mesh + hair/beard/helmet attachments + xml/waw weapons/shields, and
                         every texture the race paperdolls reference
       --parts-missing F names the Unity player logged as missing (lines 'mesh <name>' / 'texture <name>')
       --outfits [model...]  test outfits (out\\outfits.json) for DFCharacterImport.TestParts"""
    mode = args[0]; rest = args[1:]
    names, textures = [], []
    if mode == "--parts": names = rest
    elif mode == "--parts-standard": names, textures = standard_part_names()
    elif mode == "--parts-missing":
        for line in open(rest[0], encoding="utf-8", errors="replace"):
            k, _, v = line.strip().partition(" ")
            (names if k == "mesh" else textures if k == "texture" else []).append(v.strip())
    elif mode == "--outfits": outfits(rest or None); return
    elif mode == "--parts-sweep": return parts_sweep("--force" in rest)
    elif mode == "--parts-sfx":     # re-convert every rigid mesh with vertex colours used by effects (sfx_*.sfm + xml/special_effects)
        names = sorted({os.path.basename(f).lower() for f in glob.glob(os.path.join(DF, "mesh", "sfx_*.sfm"))})
        for f in sorted(glob.glob(os.path.join(DF, "xml", "special_effects", "*.xml"))):
            try: mesh, _, _ = xml_item("special_effects/" + os.path.basename(f).lower())
            except Exception: continue
            if mesh and mesh.lower().endswith(".sfm"): names.append("special_effects/" + os.path.basename(f).lower())
    elif mode == "--shader-table": return shader_table()
    elif mode == "--content-sweep": return content_sweep("--force" in rest)
    elif mode == "--characters-sweep": return characters_sweep("--force" in rest)
    elif mode == "--styles": return texture_styles()
    elif mode == "--mount-poses": return mount_poses()
    elif mode == "--server-sweep": return server_sweep("--fix" in rest)
    ok = fail = 0
    for n in sorted(set(names)):
        try: convert_part(n); ok += 1
        except Exception as e: fail += 1; print(f"FAIL part {n}: {type(e).__name__}: {e}")
    tok = sum(1 for t in sorted(set(textures)) if texture_png(t))
    print(f"parts: {ok} converted, {fail} failed -> {PARTS_OUT}; textures {tok}/{len(set(textures))}")


SHADER_TABLE = os.path.join(PROJECT, "Assets", "DFMirror", "Resources", "DFMirrorShaderTable.txt")


def shader_family(teq):
    """Material family of a .teq (Unity approximation): ghost, elemental, lightning, metalrotate, metal (env-mapped alpha mask),
    glow (alpha = bloom mask), transparent, hair, sails/banner (two-sided cut) or '-'."""
    for k, fam in (("ghost", "ghost"), ("elemental", "elemental"), ("lightning", "lightning"), ("metalrotate", "metalrotate"),
                   ("glowmetal", "metal"), ("alphametal", "metal"), ("alphaglow", "glow"), ("transparent", "transparent"),
                   ("hair", "hair")):
        if k in teq: return fam
    return "-"


def shader_table():
    """--shader-table: xml/shader/*.xml -> Resources/DFMirrorShaderTable.txt, one line per Darkfall shader:
    name blend zwrite alphaSrc scrollU scrollV rotY alphaTest cullNone family alphaRef atlas ambMode   (blend 1 = SrcAlpha/InvSrcAlpha, alphaSrc 0 tex / 1 vcol.g / 2 1-vcol.r,
    scroll in uv/s from 'Out.Tex.x|y = Input.Tex.x|y + frac(TOTAL_TIME*k)', rotY rad/s from SFVectorRotateY(pos, TOTAL_TIME*k)).
    Speeds taken from material constants (AmbMaterial) are not known offline -> 0."""
    T = os.path.join(DF, "xml-files", "shaders")
    consts = {}
    for fr in glob.glob(os.path.join(T, "*.frag")):
        for m in re.finditer(r"static\s+const\s+float\s+(\w+)\s*=\s*([-\d.]+)f?", open(fr, errors="replace").read()): consts[m.group(1)] = float(m.group(2))
    def num(x):
        x = x.strip().rstrip("f")
        try: return float(x)
        except ValueError: return consts.get(x, 0.0)
    lines = []
    for f in sorted(glob.glob(os.path.join(DF, "xml", "shader", "*.xml"))):
        src = open(f, errors="replace").read()
        m = re.search(r'<RenderEffect>\s*<SFString Value="([^"]+)"', src)
        if not m or not os.path.exists(os.path.join(T, m.group(1))): continue
        t = re.sub(r"//.*", "", open(os.path.join(T, m.group(1)), errors="replace").read())
        def g(k, d):
            mm = re.search(k + r"\s*=\s*(\w+)", t, re.I); return mm.group(1).lower() if mm else d
        blend = 1 if g("AlphaBlendEnable", "false") == "true" else 0
        zw = 0 if g("ZWriteEnable", "true") == "false" else 1
        dw = re.search(r"Out\.Diff\.w\s*=([^;]*);", t)
        a = 0
        if dw and "1.0f - Input.Diff.r" in dw.group(1).replace("1.0 -", "1.0f -"): a = 2
        elif dw and "Input.Diff.g" in dw.group(1): a = 1
        su = sv = 0.0
        for ax, sg, k in re.findall(r"(?:Out|o)\.Tex0?\.(x|y)\s*=\s*(?:Input|i)\.Tex0?\.\w\s*([+-])\s*frac\(TOTAL_TIME\s*(?:\*\s*([\w.]+))?\s*\)", t):
            v = (num(k) if k else 1.0) * (-1 if sg == "-" else 1)
            if ax == "x": su = v
            else: sv = v
        r = re.search(r"SFVectorRotateY\(Input\.Pos\.xyz\s*,\s*TOTAL_TIME\s*\*\s*([\w.]+)\)", t)
        rot = 0.0
        if r:
            k = r.group(1); mm = re.search(r"float\s+" + k + r"\s*=\s*([-\d.]+)", t)
            rot = float(mm.group(1).rstrip("f")) if mm else num(k)
        if not r:
            r2 = re.search(r"float\s+(\w+)\s*=\s*([-\d.]+)f?\s*;\s*float3\s+\w+\s*=\s*SFVectorRotateY\(Input\.Pos\.xyz\s*,\s*TOTAL_TIME\s*\*\s*\)", t)
            if r2: rot = float(r2.group(2))
        at = 1 if g("AlphaTestEnable", "false") == "true" else 0
        cull = 1 if g("CullMode", "ccw") == "none" else 0
        fam = shader_family(m.group(1).lower())
        # alpha-test threshold in texture alpha: getAlphaTestVal* (alphaHDRL.frag) keeps alpha > 127/255; AnimFace keeps
        # alpha >= 0.02; plain 'Out.a = tex.a' with ALPHAREF n: n/255 (GREATER) or ~1/255 (NOTEQUAL 0)
        ref = 0.5
        if at:
            lt = re.search(r"\.a\s*<\s*([\d.]+)", t); rv = re.search(r"ALPHAREF\s*=\s*(\w+)", t, re.I); fn = g("ALPHAFUNC", "")
            if re.search(r"getAlphaTestVal", t): ref = 0.5
            elif lt: ref = float(lt.group(1))
            elif rv:
                n = int(rv.group(1), 0)
                ref = n / 255 if fn in ("greater", "greaterequal") else (1 / 255 if n == 0 else 0.5)
        # texture-animation atlas (texturefunctions.frag SFGetTextureAnimation): NUM_FRAMES_SQRT^2 frames at 30 fps
        atlas = 0
        if "SFGetTextureAnimation" in t:
            mm = re.search(r"NUM_FRAMES_SQRT\s*=\s*([\d.]+)", t); atlas = int(float(mm.group(1))) if mm else 0
        # runtime material (REPGlobalMaterialAmbient = v1.5 part extras objectAmbient) laws, 2026-10-26 ROUND2 fx:
        # 1 = uv * (1 + vcol.g * sin t) + frac(t * amb.xy) (sfx_spell*), 2 = uv.y + lerp(amb.z, amb.w, saturate((age - amb.x) / amb.y))
        # (sfx_meshexplotion_control*), 3 = timed explosion (amb.x = life, uv scroll amb.yz; sfx_timed_explosion*), 4 = timed reverse
        amb = 0
        if re.search(r"lerp\(\s*AmbMaterial\.z\s*,\s*AmbMaterial\.w", t): amb = 2
        elif "RiseMultiplier" in t and "AmbMaterial.x" in t: amb = 4 if re.search(r"RiseMultiplier\s*=\s*1\.0f?\s*-\s*RiseMultiplier", t) else 3
        elif re.search(r"Out\.Tex\.x\s*=\s*Input\.Tex\.x\s*\*\s*Scale\s*\+\s*frac\(TOTAL_TIME\s*\*\s*AmbMaterial\.x\)", t): amb = 1
        lines.append(f"{os.path.basename(f).lower()} {blend} {zw} {a} {su:g} {sv:g} {rot:g} {at} {cull} {fam} {ref:.3f} {atlas} {amb}")
    with open(SHADER_TABLE, "w", encoding="utf-8") as fo: fo.write("\n".join(lines) + "\n")
    print(f"shader table: {len(lines)} shaders, {sum(1 for l in lines if l.split()[1] == '1')} alpha-blended -> {os.path.normpath(SHADER_TABLE)}")


SWEEP_XML_DIRS = ("waw", "special", "special_effects", "item", "dropitems", "other", "prop")


def parts_sweep(force=False):
    """--parts-sweep [--force]: broad coverage so actors never lose their body to an unconverted part (2026-10-26):
    every .sfam of every actor definition (xml/animations/*.xml, Normal mesh sets), every xml item with a mesh in
    xml/{waw,special,special_effects,item,dropitems,other,prop} (weapons, armour attachments, eyes, projectiles, sfx
    meshes, tombstones), every paperdoll mesh (all races, all item kinds) and every texture those reference.
    One conversion per mesh key; keys whose json already exists are skipped unless --force. Writes out\\sweep_report.txt."""
    jobs = {}           # mesh key -> (name to convert, extra textures)
    textures = set()
    bad = []
    def add(name, tex=()):
        try: key = os.path.basename(mesh_path(name)).lower()
        except Exception as e: bad.append(f"{name}: {type(e).__name__}"); return
        if key not in jobs: jobs[key] = (name, set())
        jobs[key][1].update(t for t in tex if t)
    for f in sorted(glob.glob(os.path.join(DF, "xml", "animations", "*.xml"))):
        try: _, parts = actor_def(os.path.splitext(os.path.basename(f))[0])
        except Exception as e: bad.append(f"{os.path.basename(f)}: {type(e).__name__}"); continue
        for p in parts:
            if p and not os.path.basename(norm(p)).startswith(("template", "null")): add(p)
    for d in SWEEP_XML_DIRS:
        # recursive (waw/racial_weapons, special/special_occasions ...) except prop/ (its subfolders are static world props,
        # the server-created ones come from content_sweep)
        pat = os.path.join(DF, "xml", d, "*.xml") if d == "prop" else os.path.join(DF, "xml", d, "**", "*.xml")
        for f in sorted(glob.glob(pat, recursive=True)):
            rel = norm(os.path.relpath(f, os.path.join(DF, "xml")))
            try: mesh, defaults, _ = xml_item(rel)
            except Exception: continue          # no RenderInformation mesh (effect-only definitions)
            if not mesh or not mesh.lower().endswith((".sfm", ".sfam")): continue
            try: key = os.path.basename(mesh_path(mesh)).lower()
            except Exception: bad.append(f"{rel} -> {mesh}: missing"); continue
            if key not in jobs: jobs[key] = (rel, set())
            jobs[key][1].update(t for t in defaults.values() if t)
    for _, _, items in paperdoll_items() + npc_paperdoll_items():
        for it in items:
            fn = norm(it.get("FileName") or "")
            for _, t, _ in it["textures"]:
                if t: textures.add(t)
            if not fn or fn == "null": continue
            if fn.endswith(".xml"):
                try: mesh, defaults, _ = xml_item(fn); key = os.path.basename(mesh_path(mesh)).lower()
                except Exception: bad.append(f"paperdoll {fn}: unresolved"); continue
                if key not in jobs: jobs[key] = (fn, set())
                jobs[key][1].update(t for t in defaults.values() if t)
            else: add(fn)
    ok = skipped = fail = 0; fails = []
    for key in sorted(jobs):
        name, tex = jobs[key]
        if not force and os.path.exists(os.path.join(PARTS_OUT, key + ".json")):
            skipped += 1
            for t in tex: texture_png(t)
            continue
        try: convert_part(name, tex); ok += 1
        except Exception as e: fail += 1; fails.append(f"{key} ({name}): {type(e).__name__}: {e}")
    tok = sum(1 for t in sorted(textures) if texture_png(t))
    lines = [f"sweep: {len(jobs)} mesh keys: {ok} converted, {skipped} already present, {fail} failed; paperdoll textures {tok}/{len(textures)}",
             f"unresolved references: {len(bad)}"] + ["FAIL " + x for x in fails] + ["UNRESOLVED " + x for x in bad]
    with open(os.path.join(HERE, "out", "sweep_report.txt"), "w", encoding="utf-8") as f: f.write("\n".join(lines) + "\n")
    print("\n".join(lines[:2] + ["FAIL " + x for x in fails[:40]]))


# ---------------------------------------------------------------- 2026-10-26 Wave C: server-created objects + actors
# Kind-6 actors (ships, clan-city / player-housing buildings, siege, portals, chests ...) arrive as a mesh name; the parts
# library needs that mesh or Unity draws a cube. Sources: every definition the server can create (resourcetree
# SFMeshFileName) + these folders recursively. One conversion per mesh key (skip existing unless --force).
CONTENT_CATEGORIES = [
    ("racial_weapons", ["waw/racial_weapons"]),
    ("special_occasions", ["special/special_occasions"]),
    ("ships_sails", ["prop/all/boats_playercontrolled"]),
    ("clan_city", ["building/all/clan_cities"]),
    ("player_housing", ["building/all/player_housing"]),
    ("siege", ["prop/all/warhulks", "prop/all/cannons_stationary", "building/all/sea_fortress", "building/all/trading_route"]),
    ("props", ["prop/all/chests_metal", "prop/all/portals", "prop/all/quest_targets", "prop/all/starting_village_props"]),
]


def resourcetree_defs():
    src = open(os.path.join(DF, "xml-files", "gamelogicinfo", "resourcetree.xml"), errors="replace").read()
    out = set()
    for m in re.findall(r'<SFMeshFileName>\s*<SFString Value="([^"]+)"', src):
        n = norm(m).strip("/")
        if n and n != "null" and "/" in n and n.endswith(".xml") and os.path.exists(os.path.join(DF, "xml", n)): out.add(n)
    return out


def content_sweep(force=False):
    """--content-sweep [--force]: CONTENT_CATEGORIES + every non-actor resourcetree definition (category 'resourcetree').
    Writes out\\content_report.txt with per-category counts."""
    cats = []; seen = set()
    for cat, dirs in CONTENT_CATEGORIES:
        defs = []
        for d in dirs:
            defs += [norm(os.path.relpath(f, os.path.join(DF, "xml"))) for f in sorted(glob.glob(os.path.join(DF, "xml", d, "**", "*.xml"), recursive=True))]
        cats.append((cat, defs)); seen.update(defs)
    cats.append(("resourcetree", sorted(d for d in resourcetree_defs() if d not in seen)))
    lines = []; total = dict(ok=0, present=0, fail=0)
    done = set()
    for cat, defs in cats:
        keys = {}; nomesh = 0; missing = []
        for rel in defs:
            try: mesh, defaults, _ = xml_item(rel)
            except Exception: nomesh += 1; continue
            if not mesh or not mesh.lower().endswith((".sfm", ".sfam")): nomesh += 1; continue
            try: key = os.path.basename(mesh_path(mesh)).lower()
            except Exception: missing.append(f"{rel} -> {mesh}"); continue
            if key not in keys: keys[key] = (rel, set())
            keys[key][1].update(t for t in defaults.values() if t)
        ok = present = fail = 0; fails = []
        for key in sorted(keys):
            rel, tex = keys[key]
            if key in done: present += 1; continue
            done.add(key)
            if not force and os.path.exists(os.path.join(PARTS_OUT, key + ".json")): present += 1; continue
            try: convert_part(rel, tex); ok += 1
            except Exception as e: fail += 1; fails.append(f"  FAIL {key} ({rel}): {type(e).__name__}: {e}")
        total["ok"] += ok; total["present"] += present; total["fail"] += fail
        head = (f"{cat:18s} defs {len(defs):4d} meshes {len(keys):4d}: converted {ok:4d}, already present {present:4d}, failed {fail:3d}, "
                f"mesh file missing {len(missing):3d}, no mesh {nomesh:3d}")
        print(head)
        lines += [head] + fails + [f"  MISSING {x}" for x in missing]
    lines.append(f"TOTAL converted {total['ok']}, already present {total['present']}, failed {total['fail']}")
    print(lines[-1])
    with open(os.path.join(HERE, "out", "content_report.txt"), "w", encoding="utf-8") as f: f.write("\n".join(lines) + "\n")
    texture_styles()


RACE_PART_RE = re.compile(r"^(alfar|dwarf|hum|mahirim|mirdain|ork)_[mf]_")


def characters_sweep(force=False):
    """--characters-sweep [--force]: every actor definition (xml/animations) with .sfam meshes that has no prefab json yet:
    NPCs, dragons, dire_zombie ... Race armour single-part defs (<race>_<sex>_torso02 ...) and the crouch variants are
    skipped (parts library / MirrorCharacterLibrary alias). Writes out\\characters_report.txt."""
    cats = {}
    for f in sorted(glob.glob(os.path.join(DF, "xml", "animations", "*.xml"))):
        mdl = os.path.splitext(os.path.basename(f))[0].lower()
        if RACE_PART_RE.match(mdl): continue
        try: _, parts = actor_def(mdl)
        except Exception: continue
        if not parts or not all(p.lower().endswith(".sfam") for p in parts): continue
        if not force and os.path.exists(os.path.join(OUT, mdl + ".json")): continue
        cat = "npc" if mdl.startswith("npc_") or mdl in ("playervendor_gnome_01", "human_guildmaster") else \
              "dragon" if "dragon" in mdl else mdl if mdl == "dire_zombie" else "other"
        c = cats.setdefault(cat, [0, 0, []])
        try: convert(mdl); c[0] += 1
        except Exception as e: c[1] += 1; c[2].append(f"  FAIL {mdl}: {type(e).__name__}: {e}")
    lines = []
    for cat, (ok, fail, fl) in sorted(cats.items()):
        lines.append(f"{cat:12s} converted {ok:4d}, failed {fail:3d}"); lines += fl
    print("\n".join(lines))
    with open(os.path.join(HERE, "out", "characters_report.txt"), "w", encoding="utf-8") as f: f.write("\n".join(lines) + "\n")
    texture_styles()


STYLES_FILE = os.path.join(HERE, "out", "texture_styles.txt")


TRANSLUCENT_FAMILIES = ("ghost", "elemental", "lightning", "transparent")


def texture_styles():
    """--styles: Tools\\out\\texture_styles.txt, 'stem style' for every _Textures PNG whose Darkfall shaders need more than
    plain URP Lit. The style is decided from every known (texture, shader) use: converted characters and parts, the 12
    race paperdolls and the xml items (global / subset shaders). Shader data = DFMirrorShaderTable.txt (--shader-table).
       ghost | elemental | lightning | transparent  -> DFMirror/ActorFx translucent modes (any use wins)
       metalrotate                                  -> ActorFx mode 3
       metal   alpha-masked env metal (alphametal / alphaglowmetal): URP Lit smoothness from albedo alpha
       glow    alpha = bloom mask (alphaglow): emission from <stem>_glowmask.png (rgb * alpha, written here)
       cut / cut2  alpha-tested (AlphaTestEnable: kept where alpha > 127/255) one-sided / two-sided (CullMode NONE, hair);
               only when the PNG really has alpha below 255. DFMirrorTexturePostprocessor gives these alphaIsTransparency
               and mip coverage preservation at 0.5.
    Used by DFCharacterImport (default materials) and MirrorPartLibrary.MaterialFor (runtime texture overrides)."""
    tbl = {}
    if os.path.exists(SHADER_TABLE):
        for l in open(SHADER_TABLE, encoding="utf-8"):
            f = l.split()
            if len(f) >= 10: tbl[f[0]] = (f[7] == "1", f[8] == "1", f[9], float(f[10]) if len(f) > 10 else 0.5)
    uses = {}; cutoff = {}
    def use(tex, shader):
        if not tex: return
        stem = os.path.splitext(os.path.basename(norm(tex)))[0]
        if not stem: return
        sh = os.path.basename(norm(shader or ""))
        at, cn, fam, ref = tbl.get(sh, (False, False, "-", 0.5))
        if "hair" in sh: fam = "hair"
        if at or fam == "hair": cutoff[stem] = min(cutoff.get(stem, 1.0), 0.5 if fam == "hair" or not at else ref)
        uses.setdefault(stem, set()).add(("cut2" if cn or fam == "hair" else "cut") if at or fam == "hair" else fam)
    for jf in glob.glob(os.path.join(OUT, "*.json")) + glob.glob(os.path.join(PARTS_OUT, "*.json")):
        try: d = json.load(open(jf))
        except Exception: continue
        for p in d.get("parts", [d]):
            for sm in p.get("submeshes", []):
                if sm.get("shader"): use(sm.get("texture"), sm.get("shader"))
    for _, _, items in paperdoll_items() + npc_paperdoll_items():
        for it in items:
            for _, t, sh in it["textures"]: use(t, sh)
    for f in glob.glob(os.path.join(DF, "xml", "waw", "**", "*.xml"), recursive=True) + \
             glob.glob(os.path.join(DF, "xml", "special", "**", "*.xml"), recursive=True) + \
             [os.path.join(DF, "xml", d) for d in resourcetree_defs()] + \
             [f for _, dirs in CONTENT_CATEGORIES for d in dirs for f in glob.glob(os.path.join(DF, "xml", d, "**", "*.xml"), recursive=True)]:
        rel = norm(os.path.relpath(f, os.path.join(DF, "xml")))
        try: _, defaults, shader = xml_item(rel)
        except Exception: continue
        sub = xml_shaders(rel)
        for i, t in defaults.items(): use(t, sub.get(i, shader))
    out = []; counts = {}
    for stem in sorted(uses):
        st = uses[stem]
        # hair / beard sheets stay the two-sided cut even where an NPC outfit draws them with a transparent shader (round 2:
        # the NPC paperdolls turned alfar_hair_05/07 and mirdain_female_hair5/7 "transparent")
        if ("hair" in stem.lower() or "beard" in stem.lower()) and "cut2" in st: st = {"cut2"}
        style = next((f for f in TRANSLUCENT_FAMILIES if f in st), None) or ("metalrotate" if "metalrotate" in st else None) \
            or ("metal" if "metal" in st else None) or ("glow" if "glow" in st else None) \
            or ("cut2" if "cut2" in st else "cut" if "cut" in st else None)
        if not style: continue
        png = os.path.join(TEXOUT, stem.lower() + ".png")
        if not os.path.exists(png): continue
        if style in ("cut", "cut2", "glow"):
            im = Image.open(png)
            if im.mode != "RGBA": continue
            a = np.asarray(im.getchannel("A"))
            if a.min() == 255: continue
            if style in ("cut", "cut2") and a.min() >= cutoff.get(stem, 0.5) * 255: continue   # nothing would be cut away
            if style == "glow":
                gm = os.path.join(TEXOUT, stem.lower() + "_glowmask.png")
                if not os.path.exists(gm):
                    rgb = np.asarray(im.convert("RGB")).astype(np.float32) * (a[..., None].astype(np.float32) / 255.0)
                    Image.fromarray(rgb.clip(0, 255).astype(np.uint8), "RGB").save(gm, compress_level=6)
        out.append(f"{stem.lower()}	{style}	{cutoff.get(stem, 0.5):.3f}"); counts[style] = counts.get(style, 0) + 1
    with open(STYLES_FILE, "w", encoding="utf-8") as f: f.write("\n".join(out) + "\n")
    print(f"texture styles: {len(out)} textures {counts} -> {STYLES_FILE}")


# ---------------------------------------------------------------- round 2 (2026-10-26, chars): mounted rider poses
# Real animation data for the headless "rider on every mount" capture (DFMirrorCharsTest): .sfas v2 clips (7 channels per
# track: pos xyz + quat xyzw, constant / linear keys / polynomial segments, as rebuild64 tools/test_animation_sampling.py),
# sampled at frame 0 of the mount's mount_idle and the rider race's char_horse_idle. Bone 0's animated quaternion is
# inverted like its reference pose (SF3DEngine; rebuild64 tmp/anim2_re/rootinv.py). The rider object hangs on the mount's
# AttachPoint_Mount_Rider1 frame (attachpoints.xml: frame bone + translation m + yaw/pitch/roll rad, the VisualSystem attach law
# the parts importer uses): rider = mountActor * bone * T(t in inches) * R(ypr), scale = the mount's 0.0254.
MOUNTS = ["horse", "battlehorn", "death_pig", "eradan", "shulgan_drake"]
MOUNT_RIDERS = {"horse": "hum_m", "battlehorn": "alfar_f", "death_pig": "ork_m", "eradan": "dwarf_m", "shulgan_drake": "mahirim_f"}


def read_sfas(path):
    b = open(path, "rb").read()
    ver, n = struct.unpack_from("<II", b, 4)
    if ver != 2: raise ValueError(f"sfas version {ver}")
    o = 12; clips = {}
    for _ in range(n):
        name = b[o:o + 128].split(b"\0")[0].decode("latin1"); count, = struct.unpack_from("<I", b, o + 128); o += 152; tracks = {}
        for _ in range(count):
            tn = b[o:o + 128].split(b"\0")[0].decode("latin1")
            dt, nn, fmt = struct.unpack_from("<dII", b, o + 132); o += 148
            ch = []
            for c in range(7):
                mode = (fmt >> (4 * c)) & 3; order = (fmt >> (4 * c + 2)) & 3
                if mode < 2:
                    size = 1 if mode == 0 else nn
                    ch.append((mode, struct.unpack_from("<" + "f" * size, b, o))); o += 4 * size
                else:
                    size, = struct.unpack_from("<H", b, o); o += 2; segs = []; end = 0
                    for _ in range(size):
                        end += b[o]; o += 1; segs.append((end, struct.unpack_from("<" + "f" * (order + 1), b, o))); o += 4 * (order + 1)
                    ch.append((mode, segs))
            tracks[tn] = (dt, nn, ch)
        clips[name] = tracks
    if o != len(b): raise ValueError("sfas trailing bytes")
    return clips


def sample_track(track, index):
    dt, n, ch = track; t = index * dt; out = []
    for mode, v in ch:
        if mode == 0: out.append(v[0])
        elif mode == 1: out.append(v[index % n])
        else:
            coeff = next((c for e, c in v if index < e), v[-1][1]); val = coeff[0]; pw = t
            for k in coeff[1:]: val += pw * k; pw *= t
            out.append(val)
    return out


def actor_sfas(model):
    src = open(os.path.join(DF, "xml", "animations", model + ".xml"), errors="replace").read()
    return sorted(set(m.lower() for m in re.findall(r'([\w\-]+\.sfas)', src, re.I)))


def qmul(a, b):
    ax, ay, az, aw = a; bx, by, bz, bw = b
    return [aw * bx + ax * bw + ay * bz - az * by, aw * by - ax * bz + ay * bw + az * bx, aw * bz + ax * by - ay * bx + az * bw, aw * bw - ax * bx - ay * by - az * bz]


def qrot(q, v):
    x, y, z, w = q; vx, vy, vz = v
    tx, ty, tz = 2 * (y * vz - z * vy), 2 * (z * vx - x * vz), 2 * (x * vy - y * vx)
    return [vx + w * tx + y * tz - z * ty, vy + w * ty + z * tx - x * tz, vz + w * tz + x * ty - y * tx]


def qnorm(q):
    n = sum(c * c for c in q) ** 0.5 or 1.0
    return [c / n for c in q]


def ypr(rx, ry, rz):
    """D3DXQuaternionRotationYawPitchRoll(yaw=ry, pitch=rx, roll=rz) (same law as DFCharacterImport.YawPitchRoll)."""
    import math
    x, y, z = rx * .5, ry * .5, rz * .5
    sx, cx, sy, cy, sz, cz = math.sin(x), math.cos(x), math.sin(y), math.cos(y), math.sin(z), math.cos(z)
    return qnorm([cy * sx * cz + sy * cx * sz, sy * cx * cz - cy * sx * sz, cy * cx * sz - sy * sx * cz, cy * cx * cz + sy * sx * sz])


def clip_pose(model, clip_name):
    """Local TRS per prefab bone (characters json order): [px,py,pz,qx,qy,qz,qw]; untracked bones keep the reference pose."""
    bones = json.load(open(os.path.join(OUT, model + ".json")))["bones"]
    clip = None
    for f in actor_sfas(model):
        p = os.path.join(DF, "mesh", "sfa", f)
        if not os.path.exists(p): continue
        try: c = read_sfas(p)
        except Exception: continue
        if clip_name in c: clip = c[clip_name]; break
    if clip is None: raise KeyError(f"{model}: no clip {clip_name} in {actor_sfas(model)}")
    out = []; used = 0
    for i, b in enumerate(bones):
        tr = clip.get(b["name"])
        if tr is not None:
            v = sample_track(tr, 0); pos, q = v[:3], qnorm(v[3:]); used += 1
        else:
            pos, q = b["pos"], qnorm(b["rot"])
        if i == 0: q = [-q[0], -q[1], -q[2], q[3]]      # root: inverse quaternion (animated and reference alike)
        out.append([round(x, 6) for x in list(pos) + list(q)])
    return out, used, bones


def mount_poses():
    """--mount-poses: Tools/out/mount_poses.json for DFMirrorCharsTest (rider on each of the 5 mount definitions)."""
    scenes = []
    for mount in MOUNTS:
        rider = MOUNT_RIDERS[mount]
        mpose, mused, mbones = clip_pose(mount, "mount_idle")
        rpose, rused, _ = clip_pose(rider, "char_horse_idle")
        aps = attach_points(mount)
        frame, t, r = aps["AttachPoint_Mount_Rider1"]
        # FK of the mount skeleton (inches, actor space) down to the frame bone
        names = [b["name"] for b in mbones]
        world = [None] * len(mbones)
        for i, b in enumerate(mbones):
            lp, lq = mpose[i][:3], mpose[i][3:]
            if i == 0: world[i] = (lp, lq)
            else:
                pp, pq = world[b["parent"]]
                world[i] = ([a + c for a, c in zip(pp, qrot(pq, lp))], qmul(pq, lq))
        bp, bq = world[names.index(frame)]
        inch = 1 / 0.0254
        rp = [a + c for a, c in zip(bp, qrot(bq, [x * inch for x in t]))]
        rq = qmul(bq, ypr(*r))
        scenes.append(dict(mount=mount, rider=rider, frame=frame, mountFlat=[x for b in mpose for x in b], riderFlat=[x for b in rpose for x in b],
                           mountTracks=mused, riderTracks=rused,
                           riderPos=[round(x * 0.0254, 6) for x in rp], riderRot=[round(x, 6) for x in rq]))
        print(f"MOUNT {mount:14s} rider {rider:9s} tracks {mused}/{len(mpose)} + {rused}/{len(rpose)} frame {frame} rider@ {[round(x * 0.0254, 3) for x in rp]} m")
    with open(os.path.join(HERE, "out", "mount_poses.json"), "w") as f: json.dump(dict(scenes=scenes), f)


# ---------------------------------------------------------------- round 2 (2026-10-26, chars): server-creatable sweep
CHAR_ALIASES = {"npc_hum_m_guard": "npc_hum_m_normal_01", "npc_mahirim_f_trader_01": "npc_mahirim_f_normal_01",
                "npc_mahirim_m_trader_01": "npc_mahirim_m_normal_01"}   # = MirrorCharacterLibrary.Aliases


def char_canonical(name, have):
    """Python twin of MirrorCharacterLibrary.Canonical (exact, orc_ -> ork_, _crouch, aliases, numbered variant)."""
    n = name.lower()
    if n in have: return n
    if n.startswith("orc_") and "ork_" + n[4:] in have: return "ork_" + n[4:]
    if n.endswith("_crouch") and n[:-7] in have: return n[:-7]
    if n in CHAR_ALIASES and CHAR_ALIASES[n] in have: return CHAR_ALIASES[n]
    u = n.rfind("_")
    if 0 < u < len(n) - 1 and n[u + 1:].isdigit() and n[:u] in have: return n[:u]
    return None


def server_sweep(fix=False):
    """--server-sweep [--fix]: EVERY definition the server can create or the client can draw as an actor - resourcetree.xml
    SFMeshFileName (1,526 values), every xml/animations actor definition with meshes, every paperdoll mesh and texture - checked
    against the converted libraries (characters json -> prefab, parts json -> part mesh, _Textures PNG). With --fix every
    convertible miss is converted. Writes out/server_sweep.txt (counts, grey submeshes, the true leftovers)."""
    have_chars = {os.path.splitext(f)[0].lower() for f in os.listdir(OUT) if f.endswith(".json")}
    have_parts = {os.path.splitext(f)[0].lower() for f in os.listdir(PARTS_OUT) if f.endswith(".json")}
    pngs = {os.path.splitext(f)[0].lower() for f in os.listdir(TEXOUT) if f.endswith(".png")}
    rows = []   # (category, definition, status, detail)
    part_cache = {}

    def part_status(key):
        if key not in part_cache:
            try: d = json.load(open(os.path.join(PARTS_OUT, key + ".json")))
            except Exception: part_cache[key] = None; return None
            subs = d.get("submeshes", [])
            grey = [x for x in subs if not x.get("texture")]
            part_cache[key] = (len(subs), [(x.get("authored") or "") for x in grey])
        return part_cache[key]

    def check_item(cat, rel, given=()):
        """given = textures the caller supplies for this mesh (paperdoll item): its grey default material is then never drawn
        (the client sends those textures as per-part overrides)."""
        try: mesh, defaults, _ = xml_item(rel)
        except FileNotFoundError: rows.append((cat, rel, "LEFTOVER", "definition xml missing in the data")); return
        except Exception as e: rows.append((cat, rel, "nomesh", f"{type(e).__name__}")); return
        if not mesh or not mesh.lower().endswith((".sfm", ".sfam")): rows.append((cat, rel, "nomesh", mesh or "-")); return
        try: key = os.path.basename(mesh_path(mesh)).lower()
        except Exception: rows.append((cat, rel, "LEFTOVER", f"mesh {mesh} missing in the data")); return
        if key not in have_parts and fix:
            try: convert_part(rel, [t for t in defaults.values() if t]); have_parts.add(key)
            except Exception as e: rows.append((cat, rel, "FAIL", f"{key}: {type(e).__name__}: {e}")); return
        if key not in have_parts: rows.append((cat, rel, "MISSING", key)); return
        st = part_status(key)
        given_ok = [t for t in given if os.path.splitext(os.path.basename(norm(t)))[0].lower() in pngs]
        if st and st[1] and given_ok: rows.append((cat, rel, "ok", f"{key} (textured by the paperdoll: {given_ok[0]})")); return
        if st and st[1]:
            real = [a for a in st[1] if a and not os.path.basename(norm(a)).startswith("texture_of_doom")]
            rows.append((cat, rel, "grey" if real else "untextured-in-data", f"{key}: {len(st[1])}/{st[0]} submeshes {sorted(set(st[1]))[:3]}"))
        else: rows.append((cat, rel, "ok", key))

    def check_actor(cat, model):
        try: _, parts = actor_def(model)
        except FileNotFoundError: rows.append((cat, model, "LEFTOVER", "actor xml missing")); return
        if not parts: rows.append((cat, model, "nomesh", "-")); return
        c = char_canonical(model, have_chars)
        if c is None and fix:
            try: convert(model); have_chars.add(model.lower()); c = model.lower()
            except FileNotFoundError as e: rows.append((cat, model, "LEFTOVER", f"{os.path.basename(str(e.filename))} missing in the data")); return
            except Exception as e: rows.append((cat, model, "FAIL", f"{type(e).__name__}: {e}")); return
        if c is None: rows.append((cat, model, "MISSING", ",".join(parts))); return
        d = json.load(open(os.path.join(OUT, c + ".json")))
        subs = [sm for p in d["parts"] for sm in p["submeshes"]]
        grey = [sm.get("authored") or "" for sm in subs if not sm.get("texture")]
        if grey:
            real = [a for a in grey if a and not os.path.basename(norm(a)).startswith("texture_of_doom")]
            rows.append((cat, model, "grey" if (real or any(os.path.basename(norm(a)).startswith("texture_of_doom") for a in grey)) else "untextured-in-data",
                         f"{c}: {len(grey)}/{len(subs)} submeshes {sorted(set(grey))[:3]}"))
        else: rows.append((cat, model, "ok" if c == model.lower() else "alias", c))

    # 1. resourcetree
    src = open(os.path.join(DF, "xml-files", "gamelogicinfo", "resourcetree.xml"), errors="replace").read()
    rt = sorted({norm(m).strip("/") for m in re.findall(r'<SFMeshFileName>\s*<SFString Value="([^"]*)"', src)})
    for v in rt:
        if not v or v == "null": continue
        if "/" not in v:
            if os.path.exists(os.path.join(DF, "xml", "animations", v)): check_actor("resourcetree-actor", os.path.splitext(v)[0])
            elif v == "mesh_of_doom.xml": rows.append(("resourcetree-other", v, "nomesh", "engine placeholder: figurines / inventory-only items, never drawn in the world"))
            else: rows.append(("resourcetree-other", v, "LEFTOVER", "unknown"))
        else: check_item("resourcetree-item", v)
    # 2. every actor definition with skinned meshes (players, monsters, NPCs, mounts, dragons; race armour single-part defs excluded)
    for f in sorted(glob.glob(os.path.join(DF, "xml", "animations", "*.xml"))):
        mdl = os.path.splitext(os.path.basename(f))[0].lower()
        if RACE_PART_RE.match(mdl) and not mdl.endswith("_crouch"): continue
        try: _, parts = actor_def(mdl)
        except Exception: continue
        if not parts or not all(p.lower().endswith(".sfam") for p in parts): continue
        check_actor("actor-xml", mdl)
    # 3. paperdolls (all races + every NPC outfit): meshes and textures
    for fname, rn, items in paperdoll_items() + npc_paperdoll_items():
        for it in items:
            fn = norm(it.get("FileName") or "")
            if fn and fn != "null":
                if fn.endswith(".xml"): check_item("paperdoll-mesh", fn, [t for _, t, _ in it["textures"] if t])
                else:
                    try: key = os.path.basename(mesh_path(fn)).lower()
                    except Exception: rows.append(("paperdoll-mesh", fn, "LEFTOVER", "mesh missing in the data")); continue
                    if key not in have_parts and fix:
                        try: convert_part(fn); have_parts.add(key)
                        except Exception as e: rows.append(("paperdoll-mesh", fn, "FAIL", str(e))); continue
                    rows.append(("paperdoll-mesh", fn, "ok" if key in have_parts else "MISSING", key))
            for _, t, _ in it["textures"]:
                if not t: continue
                stem = os.path.splitext(os.path.basename(norm(t)))[0].lower()
                if stem not in pngs and fix and texture_png(t): pngs.add(stem)
                exists = os.path.exists(os.path.join(DF, "texture", "dds", stem + ".dds")) or os.path.exists(os.path.join(DF, "texture", os.path.basename(norm(t))))
                rows.append(("paperdoll-texture", t, "ok" if stem in pngs else ("MISSING" if exists else "LEFTOVER"), stem))
    uniq = {}
    for r in rows: uniq[(r[0], r[1].lower())] = r
    rows = sorted(uniq.values())
    from collections import Counter
    cnt = Counter((r[0], r[2]) for r in rows)
    cats = sorted({r[0] for r in rows})
    lines = [f"server sweep{' (--fix)' if fix else ''}: {len(rows)} definitions / references"]
    for c in cats: lines.append(f"  {c:20s} " + ", ".join(f"{st} {n}" for (cc, st), n in sorted(cnt.items()) if cc == c))
    for status in ("MISSING", "FAIL", "grey", "LEFTOVER", "untextured-in-data", "alias", "nomesh"):
        sel = [r for r in rows if r[2] == status]
        if sel: lines.append(f"{status} ({len(sel)}):"); lines += [f"  {r[0]:20s} {r[1]} -> {r[3]}" for r in sel]
    with open(os.path.join(HERE, "out", "server_sweep.txt"), "w", encoding="utf-8") as f: f.write("\n".join(lines) + "\n")
    print("\n".join(lines[:12]))


FXOUT = os.path.join(PROJECT, "Assets", "DFMirror", "Resources", "DFMirrorFx")


def effect_png(name):
    """v1.3 effect texture (particle / glow) -> Resources/DFMirrorFx/<stem>.png, resolved like the client's fxTexture
    (name, its DDS twin texture/dds/<stem>.dds, texture/<name>). Returns the PNG path or None."""
    if not name: return None
    base = os.path.basename(norm(name)); stem = os.path.splitext(base)[0]
    cands = [os.path.join(DF, "texture", "dds", stem + ".dds"), os.path.join(DF, norm(name)), os.path.join(DF, "texture", base)]
    cands += glob.glob(os.path.join(DF, "texture", "**", stem + ".*"), recursive=True)
    src = next((c for c in cands if os.path.isfile(c)), None)
    if not src: return None
    dst = os.path.join(FXOUT, stem + ".png")
    if not os.path.exists(dst):
        os.makedirs(FXOUT, exist_ok=True)
        im = Image.open(src); im.load(); im.convert("RGBA").save(dst, optimize=False, compress_level=6)
    return dst


def effects_main(args):
    """--effects NAME...        convert the named effect textures
       --effects-missing FILE   names the Unity player logged (Tools/out/missing_effects.txt, lines 'texture <name>')
       --effects-standard       every texture/dds/sfx_* and particle_* texture (large: ~800 files)"""
    mode, rest = args[0], args[1:]
    if mode == "--effects": names = rest
    elif mode == "--effects-missing":
        names = [l.strip().partition(" ")[2].strip() for l in open(rest[0], encoding="utf-8", errors="replace") if l.startswith("texture ")]
    else:
        names = [f for f in os.listdir(os.path.join(DF, "texture", "dds")) if f.lower().startswith(("sfx_", "particle_"))]
    ok = 0
    for n in sorted(set(names)):
        if effect_png(n): ok += 1
        else: print(f"MISS effect texture {n}")
    print(f"effects: {ok}/{len(set(names))} textures -> {os.path.normpath(FXOUT)}")


def main():
    if len(sys.argv) > 1 and sys.argv[1].startswith("--effects"): return effects_main(sys.argv[1:])
    if len(sys.argv) > 1 and sys.argv[1].startswith("--"): return parts_main(sys.argv[1:])
    models = sys.argv[1:] or RACES + MONSTERS
    ok = 0
    for mdl in models:
        try:
            o = convert(mdl)
            h = (o["boundsMax"][1] - o["boundsMin"][1]) * 0.0254
            tex = sorted({s["texture"] or "-" for p in o["parts"] for s in p["submeshes"]})
            unc = sum(p["uncovered"] for p in o["parts"])
            print(f"OK   {mdl:22s} bones {len(o['bones']):3d} parts {len(o['parts'])} height {h:.2f} m uncovered {unc} tex {' '.join(tex)}")
            ok += 1
        except Exception as e:
            print(f"FAIL {mdl:22s} {type(e).__name__}: {e}")
    print(f"{ok}/{len(models)} converted -> {OUT}")


if __name__ == "__main__":
    main()
