"""Readers for Darkfall 1.0 data (ported from rebuild64/native, read-only on game data)."""
import struct, os
import numpy as np

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
DF = str(dfi.CLIENT64 / "data" / "dev" / "dfdata")
REF = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ref")

class R:
    def __init__(s, b, o=0): s.b, s.o = b, o
    def u32(s): v = struct.unpack_from("<I", s.b, s.o)[0]; s.o += 4; return v
    def u16(s): v = struct.unpack_from("<H", s.b, s.o)[0]; s.o += 2; return v
    def u8(s): v = s.b[s.o]; s.o += 1; return v
    def f32(s, n=1):
        v = struct.unpack_from("<%df" % n, s.b, s.o); s.o += 4 * n; return v if n > 1 else v[0]
    def take(s, n): v = s.b[s.o:s.o + n]; s.o += n; return v
    def str(s): return s.take(s.u32()).decode("latin1")

def read_level(path):
    r = R(open(path, "rb").read()); assert r.u32() == 0x564c4653 and r.u32() == 1
    center = r.f32(3); radius = r.f32()
    objs = []
    for _ in range(r.u32()):
        guid, space, flags = r.u32(), r.u32(), r.u8()
        pos, rot = r.f32(3), r.f32(3); tid = r.u32()
        objs.append(dict(guid=guid, space=space, flags=flags, pos=pos, rot=rot, type=tid))
    return dict(center=center, radius=radius, objects=objs)

def read_bindings(path=os.path.join(REF, "world_bindings.bin")):
    r = R(open(path, "rb").read()); assert r.u32() == 0x42574644 and r.u32() == 1
    out = {}
    for _ in range(r.u32()):
        o = dict(type=r.u32(), source=r.str(), kind=r.str(), meshVersion=r.str(), mesh=r.str(), shaderVersion=r.str())
        o["globalEnabled"] = r.u32() != 0; o["globalShader"] = r.str()
        o["subsets"] = [(r.u32(), r.str(), r.str()) for _ in range(r.u32())]
        o["textures"] = [(r.u32(), r.u32(), r.str()) for _ in range(r.u32())]
        o["renderXml"] = r.str(); out[o["type"]] = o
    return out

def read_bounds(path=os.path.join(REF, "object_bounds.bin")):
    r = R(open(path, "rb").read()); assert r.u32() == 0x42424644 and r.u32() == 1
    return {r.u32(): r.f32(6) for _ in range(r.u32())}

def norm(n):
    n = n.replace("\\", "/").lower()
    while "//" in n: n = n.replace("//", "/")
    return n

def read_catalog(path=os.path.join(REF, "archive_index.raw")):
    b = open(path, "rb").read(); names = {}
    for p in range(0, len(b), 189):
        names[norm(b[p:p + 160].split(b"\0")[0].decode("latin1"))] = True
    return names

def dds_request(name):
    n = norm(name)
    d = n.rfind(".")
    if d >= 0: n = n[:d] + ".dds"
    return norm("texture/dds/" + n)

def read_terrain(path):
    b = open(path, "rb").read(); r = R(b); assert r.u32() == 0x45544653 and r.u32() == 1
    nv, ni, nchunks = r.u32(), r.u32(), r.u32()
    start = len(b) - (nv * 32 + ni * 4)
    rpc = r.u32()
    chunks = []
    for _ in range(nchunks):
        chunks.append(dict(palette=[r.u32() for _ in range(r.u32())]))
    for c in chunks:
        c["ranges"] = [(r.u32(), r.u32(), r.u32(), r.u32()) for _ in range(rpc)]  # faceCount, firstFace, firstVertex, vertexCount
    v = np.frombuffer(b, dtype=np.dtype([("p", "<f4", 3), ("n", "<f4", 3), ("w0", "<u4"), ("w1", "<u4")]), count=nv, offset=start)
    idx = np.frombuffer(b, dtype="<u4", count=ni, offset=start + nv * 32).reshape(-1, 3)
    return dict(v=v, idx=idx, chunks=chunks)

def terrain_weights(v):
    """D3DCOLOR TEXCOORD0/1 -> 8 slot weights (x=R=bits16-23, y=G, z=B, w=A)."""
    out = np.zeros((len(v), 8), np.float32)
    for k, w in enumerate((v["w0"], v["w1"])):
        out[:, 4 * k + 0] = (w >> 16) & 255; out[:, 4 * k + 1] = (w >> 8) & 255
        out[:, 4 * k + 2] = w & 255; out[:, 4 * k + 3] = (w >> 24) & 255
    return out / 255.0

def read_mesh(path):
    """SFME static mesh: positions, normals, uv0, indices, subsets (attribute, firstFace, faceCount), texture names."""
    b = open(path, "rb").read(); r = R(b)
    magic = r.u32(); assert magic in (0x454d4653, 0x4d414653) and r.u32() == 1
    nv, ni, nel, fvf, stride, ibits, kind, nmat = [r.u32() for _ in range(8)]
    mats = []
    for _ in range(nmat):
        props = r.take(76); nt = struct.unpack_from("<I", props, 0)[0]
        texs = [r.take(r.u32()).split(b"\0")[0].decode("latin1") for _ in range(nt)]
        attr, ff, fc, fv, vc = struct.unpack_from("<5I", props, 56)
        mats.append(dict(textures=texs, attr=attr, firstFace=ff, faceCount=fc))
    decl = []
    for _ in range(nel):
        stream, off = r.u16(), r.u16(); typ, meth, usage, uidx = r.u8(), r.u8(), r.u8(), r.u8()
        decl.append((stream, off, typ, usage, uidx))
    vb = np.frombuffer(b, np.uint8, nv * stride, r.o).reshape(nv, stride); r.o += nv * stride
    idx = np.frombuffer(b, "<u2" if ibits == 16 else "<u4", ni, r.o).astype(np.uint32).reshape(-1, 3)
    def attr(usage, typ_expect=None, uidx=0):
        for s, off, typ, u, ui in decl:
            if s == 0 and u == usage and ui == uidx:
                n = {0: 1, 1: 2, 2: 3, 3: 4}.get(typ)
                if n is None: return None
                return vb[:, off:off + 4 * n].copy().view("<f4").reshape(nv, n)
        return None
    return dict(animated=magic == 0x4d414653, pos=attr(0), normal=attr(3), uv=attr(5), idx=idx, mats=mats)

def placement_matrix(rot, pos):
    """Row-vector matrix yaw(Y)/pitch(X)/roll(Z) from world_transform.hpp; returns 3x3 rows + translation."""
    x, y, z = rot; import math
    cx, sx, cy, sy, cz, sz = math.cos(x), math.sin(x), math.cos(y), math.sin(y), math.cos(z), math.sin(z)
    m = np.array([[cy*cz+sy*sx*sz, cx*sz, -sy*cz+cy*sx*sz],
                  [-cy*sz+sy*sx*cz, cx*cz, sy*sz+cy*sx*cz],
                  [sy*cx, -sx, cy*cx]], np.float64)
    return m, np.array(pos, np.float64)
