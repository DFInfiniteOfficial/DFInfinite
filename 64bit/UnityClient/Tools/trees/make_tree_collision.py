"""New Darkfall tree collision from Unity (Gaia) tree trunks -> self-contained AABB-tree .sfc files (flags 0x2C).

Why 0x2C ("own geometry"): the original data ships 558 such files (e.g. a05_stairs_01...sfc) and all three readers
accept them by the file's own flag byte, so the replacement needs NO new .sfm and NO XML change when the tree type
already uses SFAABBTREECOLLISIONSCHEME:
  * 64-bit client   rebuild64/native/collision.cpp readCollision (flags 0x0c|0x2c, ownsGeometry=flags==0x2c) and
                    native/world_collision.hpp WorldCollision::loadShape (own vertices/indices win over the .sfm)
  * 64-bit server   rebuild64/server/src/dfhost/terrain/MeshFiles.readCollision (Collision.own) and
                    LevelObjects.collisionSoup (c.own != null -> no .sfm lookup)
File layout written (little endian), as collision.cpp encodeCollision:
  u8 0xC5, u8 0x2C, u8 0; u32 nodes; nodes * (6 f32 box min xyz/max xyz, u32 first, u32 count)
  (count==0: inner node, children at first, first+1, first > own index; count>0: leaf, items[first:first+count]);
  u32 items; items * u32 (triangle*3 into the own index buffer); u32 ni; ni * u32 indices; u32 nv; nv * 3 f32;
  u32 ni; ni * u32 adjacency (adj[3t+e] = 3*t' of the triangle sharing edge (i[3t+e], i[3t+(e+1)%3]), 0xffffffff = open).
Tree as the shipped files / NmFile: median split on the longest centroid axis, leaves <= 3 triangles, both children
allocated as a pair right after their parent's turn (depth first). Winding: cross(b-a, c-a) points OUT of the solid
(checked against the original trunk of tree_pines_common010_p216; the native sweep only hits faces it moves against).

Usage (python -I is fine, numpy only):
  python -I make_tree_collision.py build  input.json [--out 64bit\\Client\\data_trees_v1] [--sides 12] [--sink 1.5]
  python -I make_tree_collision.py verify [--out 64bit\\Client\\data_trees_v1] [--input input.json] [--no-native] [--no-java]
  python -I make_tree_collision.py selftest      (writes the tiny test set into data_trees_v1\\_test and verifies it)
Input JSON: {"types": {"<mesh>": {"source_xml": "xml/nature/<mesh>.xml", "parts": [
   {"kind": "trunk", "rings": [[h, cx, cz, r], ...]},            (Darkfall model space, metres, h ascending)
   {"kind": "branch", "from": [x,y,z], "to": [x,y,z], "r": 0.3, "r_to": optional}]}}}   (other keys ignored)
"""
import argparse, csv, json, math, os, re, shutil, struct, subprocess, sys
import numpy as np
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi

DATA = str(dfi.CLIENT64 / "data" / "dev" / "dfdata")            # original copied data, read only
OUT = str(dfi.CLIENT64 / "data_trees_v1")
REBUILD = str(dfi.REBUILD64)
NATIVE_PROBE = os.path.join(REBUILD, r"out\native\Release\dfgeometry64.exe")   # the client's own readCollision
JDK = os.path.join(REBUILD, r"toolchain\jdk8\bin")
SERVER_CLASSES = str(dfi.SERVER64 / "server" / "classes")
HERE = os.path.dirname(os.path.abspath(__file__))
SUFFIX = ".static.sfaabbtreecollisionscheme.sfc"
OPEN = 0xFFFFFFFF


# ------------------------------------------------------------------ geometry
class Mesh:
    def __init__(s): s.v = []; s.t = []           # vertices [x,y,z], triangles [a,b,c]

    def add_v(s, p): s.v.append([float(p[0]), float(p[1]), float(p[2])]); return len(s.v) - 1

    def add_t(s, a, b, c, inside):
        """Triangle with cross(b-a, c-a) pointing away from the point `inside` (a point on the part's axis)."""
        A, B, C = (np.array(s.v[i]) for i in (a, b, c))
        n = np.cross(B - A, C - A)
        if np.dot(n, (A + B + C) / 3 - np.asarray(inside, float)) < 0: b, c = c, b
        s.t.append([a, b, c])


def poly_radius(r, sides):
    """Vertex radius of the regular N-gon with the same area as the circle of radius r (slice radius ~ r)."""
    return r * math.sqrt(2 * math.pi / (sides * math.sin(2 * math.pi / sides)))


def frame(axis):
    a = np.asarray(axis, float); a /= np.linalg.norm(a)
    h = np.array([0.0, 0.0, 1.0]) if abs(a[1]) > 0.9 else np.array([0.0, 1.0, 0.0])
    u = np.cross(a, h); u /= np.linalg.norm(u); w = np.cross(a, u)
    return u, w


def tube(m, centres, radii, sides, axes_horizontal):
    """Closed prism through ring centres. axes_horizontal: rings lie in horizontal planes (trunk) or perpendicular to
    the segment (branch). Caps at both ends (fans from the centre)."""
    rings = []
    for k, (c, r) in enumerate(zip(centres, radii)):
        R = poly_radius(r, sides)
        if axes_horizontal: u, w = np.array([1.0, 0, 0]), np.array([0, 0, 1.0])
        else: u, w = frame(np.asarray(centres[-1]) - np.asarray(centres[0]))
        rings.append([m.add_v(np.asarray(c) + R * (math.cos(2 * math.pi * j / sides) * u + math.sin(2 * math.pi * j / sides) * w))
                      for j in range(sides)])
    for k in range(len(rings) - 1):
        mid = (np.asarray(centres[k]) + np.asarray(centres[k + 1])) / 2
        for j in range(sides):
            a, b = rings[k][j], rings[k][(j + 1) % sides]; c, d = rings[k + 1][j], rings[k + 1][(j + 1) % sides]
            m.add_t(a, b, d, mid); m.add_t(a, d, c, mid)
    for k, nb in ((0, 1), (len(rings) - 1, len(rings) - 2)):
        c = m.add_v(centres[k]); inside = (np.asarray(centres[k]) + np.asarray(centres[nb])) / 2
        for j in range(sides): m.add_t(c, rings[k][j], rings[k][(j + 1) % sides], inside)


def build_mesh(parts, sides, sink):
    m = Mesh()
    for p in parts:
        if p["kind"] == "trunk":
            rings = sorted([list(map(float, r)) for r in p["rings"]], key=lambda r: r[0])
            if len(rings) < 1: raise ValueError("trunk without rings")
            if any(r[3] <= 0 for r in rings): raise ValueError("trunk ring radius <= 0")
            if sink > 0 and rings[0][0] > -sink: rings.insert(0, [-sink, rings[0][1], rings[0][2], rings[0][3]])   # into sloped ground
            if len(rings) < 2: raise ValueError("trunk needs 2 rings")
            tube(m, [[r[1], r[0], r[2]] for r in rings], [r[3] for r in rings], sides, True)
        elif p["kind"] == "branch":
            a, b = np.asarray(p["from"], float), np.asarray(p["to"], float)
            if np.linalg.norm(b - a) < 1e-3 or p["r"] <= 0: raise ValueError("degenerate branch")
            tube(m, [a, b], [float(p["r"]), float(p.get("r_to", p["r"]))], max(6, sides - 4), False)
        else:
            raise ValueError("unknown part kind " + str(p.get("kind")))
    return np.array(m.v, np.float32), np.array(m.t, np.uint32)


def adjacency(tris):
    edges = {}
    for t, tri in enumerate(tris):
        for e in range(3):
            a, b = int(tri[e]), int(tri[(e + 1) % 3]); edges.setdefault((min(a, b), max(a, b)), []).append(t)
    adj = np.full(3 * len(tris), OPEN, np.uint32)
    for t, tri in enumerate(tris):
        for e in range(3):
            a, b = int(tri[e]), int(tri[(e + 1) % 3]); other = [x for x in edges[(min(a, b), max(a, b))] if x != t]
            if len(other) == 1: adj[3 * t + e] = 3 * other[0]
    return adj


def aabb_tree(V, T, leaf=3):
    tv = V[T]; lo, hi, cen = tv.min(1), tv.max(1), tv.mean(1)
    nodes = [None]; items = []
    def box(ids): return list(lo[ids].min(0)) + list(hi[ids].max(0))
    def rec(i, ids):
        if len(ids) <= leaf:
            nodes[i] = box(ids) + [len(items), len(ids)]; items.extend(int(t) * 3 for t in ids); return
        c = cen[ids]; ax = int(np.argmax(c.max(0) - c.min(0)))
        ids = ids[np.argsort(c[:, ax], kind="stable")]; h = len(ids) // 2
        first = len(nodes); nodes.extend([None, None]); nodes[i] = box(ids) + [first, 0]
        rec(first, ids[:h]); rec(first + 1, ids[h:])
    rec(0, np.arange(len(T)))
    return nodes, items


def encode(V, T):
    nodes, items = aabb_tree(V, T); idx = T.reshape(-1); adj = adjacency(T)
    b = bytearray(b"\xc5\x2c\x00") + struct.pack("<I", len(nodes))
    for n in nodes: b += struct.pack("<6f2I", *n)
    b += struct.pack("<I", len(items)) + struct.pack("<%dI" % len(items), *items)
    b += struct.pack("<I", len(idx)) + idx.astype("<u4").tobytes()
    b += struct.pack("<I", len(V)) + V.astype("<f4").tobytes()
    b += struct.pack("<I", len(adj)) + adj.astype("<u4").tobytes()
    return bytes(b), len(nodes)


# ------------------------------------------------------------------ readers (ports of the game's)
def read_native(d):
    """Port of rebuild64/native/collision.cpp readCollision (navigation=false), same checks; returns dict."""
    o = 0
    if d[0] != 0xC5: raise ValueError("not an AABB collision scheme")
    flags, res = d[1], d[2]
    if flags not in (0x0C, 0x2C) or res != 0: raise ValueError("unsupported AABB flags")
    o = 3; n = struct.unpack_from("<I", d, o)[0]; o += 4
    nodes = [struct.unpack_from("<6f2I", d, o + 32 * i) for i in range(n)]; o += 32 * n
    for nd in nodes:
        if any(nd[k] > nd[k + 3] for k in range(3)): raise ValueError("inverted AABB")
    ni = struct.unpack_from("<I", d, o)[0]; o += 4
    items = list(struct.unpack_from("<%dI" % ni, d, o)); o += 4 * ni
    if any(v % 3 for v in items): raise ValueError("unaligned AABB triangle offset")
    for i, nd in enumerate(nodes):
        first, count = nd[6], nd[7]
        if (count == 0 and (first <= i or first + 1 >= n)) or (count and first + count > len(items)):
            raise ValueError("invalid AABB node span")
    r = dict(flags=flags, nodes=nodes, items=items, idx=None, v=None, adj=None)
    if flags == 0x2C:
        c = struct.unpack_from("<I", d, o)[0]; o += 4
        if c % 3: raise ValueError("non-triangular collision indices")
        r["idx"] = np.frombuffer(d, "<u4", c, o).copy(); o += 4 * c
        nv = struct.unpack_from("<I", d, o)[0]; o += 4
        r["v"] = np.frombuffer(d, "<f4", 3 * nv, o).reshape(nv, 3).copy(); o += 12 * nv
        na = struct.unpack_from("<I", d, o)[0]; o += 4
        if na != c: raise ValueError("collision adjacency size mismatch")
        r["adj"] = np.frombuffer(d, "<u4", na, o).copy(); o += 4 * na
        if any(a != OPEN and (a % 3 or a >= c) for a in r["adj"]): raise ValueError("invalid adjacency offset")
        if len(r["idx"]) and r["idx"].max() >= nv: raise ValueError("collision vertex index out of range")
        if any(i >= c for i in items): raise ValueError("AABB item outside geometry")
    if o != len(d): raise ValueError("trailing bytes")
    return r


def tris_of(r):
    """Collision triangles (tris, 3, 3) the way export_tree_trunks.collision_tris selects them (item offset // 3),
    but from the own geometry (export_tree_trunks.py itself assumes 0x0C + .sfm)."""
    ids = np.array(r["items"]) // 3
    return r["v"][r["idx"].reshape(-1, 3)[ids]]


def slice_at(T, h):   # = World\Tools\export_tree_trunks.py slice_at
    pts = []
    for a, b in ((0, 1), (1, 2), (2, 0)):
        p, q = T[:, a], T[:, b]; dp, dq = p[:, 1] - h, q[:, 1] - h
        s = (dp * dq) < 0
        t = dp[s] / (dp[s] - dq[s]); pts.append(p[s] + (q[s] - p[s]) * t[:, None])
    return np.concatenate(pts)[:, [0, 2]] if pts else np.zeros((0, 2))


def ring_at(rings, h):
    rings = sorted(rings, key=lambda r: r[0])
    if h <= rings[0][0]: return rings[0][1:]
    for a, b in zip(rings, rings[1:]):
        if a[0] <= h <= b[0]:
            t = (h - a[0]) / (b[0] - a[0]); return [a[k] + (b[k] - a[k]) * t for k in (1, 2, 3)]
    return None


# ------------------------------------------------------------------ build
def scheme_of(xml_text):
    m = re.search(r'<StaticScheme>\s*<Type Value="(\w+)"\s*/>\s*<FileName Value="([^"]+)"', xml_text)
    return (m.group(1).upper(), m.group(2)) if m else (None, None)


def shared_xmls(file_lower):
    """Every original object XML whose StaticScheme names this file (they all get the new collision)."""
    out = []
    for dp, _, fs in os.walk(os.path.join(DATA, "xml")):
        for f in fs:
            if not f.lower().endswith(".xml"): continue
            p = os.path.join(dp, f)
            try: t = open(p, errors="ignore").read()
            except OSError: continue
            if file_lower in t.lower():
                st, fn = scheme_of(t)
                if fn and fn.lower() == file_lower: out.append(os.path.relpath(p, DATA).replace("\\", "/"))
    return sorted(out)


def build(inp, out, sides, sink, scan_shared=True):
    spec = json.load(open(inp, encoding="utf-8"))["types"]
    os.makedirs(os.path.join(out, "collision", "partial"), exist_ok=True)
    rows = []
    for mesh, t in sorted(spec.items()):
        src = t["source_xml"].replace("\\", "/")
        xp = os.path.join(DATA, src.replace("/", os.sep))
        text = open(xp, errors="ignore").read()
        st, fn = scheme_of(text)
        xml_override = ""
        if st == "SFAABBTREECOLLISIONSCHEME" and fn:
            sfc = fn.lower()
        else:   # sphere / dummy / none: the XML must name a new AABB scheme (needs catalog + server XML overlay)
            sfc = (mesh + ".sfm" + SUFFIX).lower()
            if st is None: raise ValueError(mesh + ": no StaticScheme in " + src)
            new = re.sub(r'(<StaticScheme>\s*<Type Value=")\w+("\s*/>\s*<FileName Value=")[^"]+(")',
                         r'\g<1>SFAABBTREECOLLISIONSCHEME\g<2>' + mesh + ".sfm" + SUFFIX.replace("sfaabbtreecollisionscheme", "SFAABBTREECOLLISIONSCHEME") + r'\g<3>', text, count=1)
            dst = os.path.join(out, src.replace("/", os.sep)); os.makedirs(os.path.dirname(dst), exist_ok=True)
            open(dst, "w", newline="").write(new); xml_override = src
        for p in t["parts"]:
            if p["kind"] == "trunk" and max(float(x[0]) for x in p["rings"]) < 2.0:
                print("WARNING %s: trunk rings end at %.2f m - collision stops there (players / spells pass above)" % (mesh, max(float(x[0]) for x in p["rings"])))
        V, T = build_mesh(t["parts"], sides, sink)
        data, nn = encode(V, T)
        open(os.path.join(out, "collision", "partial", sfc), "wb").write(data)
        trunk = next((p for p in t["parts"] if p["kind"] == "trunk"), None)
        r1 = ring_at(trunk["rings"], 1.0) if trunk else None
        rows.append(dict(mesh=mesh, source_xml=src, original_scheme=st or "", original_file=fn or "",
                         output=("collision/partial/" + sfc), xml_override=xml_override,
                         shared_by=";".join(shared_xmls(sfc)) if scan_shared else "",
                         parts=len(t["parts"]), tris=len(T), verts=len(V), nodes=nn, bytes=len(data),
                         y_min=round(float(V[:, 1].min()), 3), y_max=round(float(V[:, 1].max()), 3),
                         r_at_1m=round(r1[2], 3) if r1 else ""))
        print("wrote %-40s %5d tris %4d nodes %s" % (sfc, len(T), nn, "(XML override " + src + ")" if xml_override else ""))
    with open(os.path.join(out, "manifest.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
    shutil.copyfile(inp, os.path.join(out, "input.json"))
    return rows


# ------------------------------------------------------------------ verify
JAVA_SRC = r'''
import dfhost.terrain.MeshFiles;
import java.io.File;
/** Reads each .sfc with the 64-bit server's own MeshFiles.readCollision and casts 8 horizontal rays at y=h from 30 m
 *  out toward (cx, cz) at height h: prints file, flags, own tris, mean hit distance from the centre. args: file cx cz h ... */
public class TreeCollisionCheck {
    public static void main(String[] a) throws Exception {
        for (int i = 0; i + 3 < a.length; i += 4) {
            MeshFiles.Collision c = MeshFiles.readCollision(new File(a[i]));
            float cx = Float.parseFloat(a[i + 1]), cz = Float.parseFloat(a[i + 2]), hy = Float.parseFloat(a[i + 3]);
            MeshFiles.Soup s = c.own; double sum = 0; int hits = 0;
            for (int k = 0; k < 8; k++) {
                double an = Math.PI * 2 * k / 8 + 0.1, dx = -Math.cos(an), dz = -Math.sin(an);
                double ox = cx - 30 * dx, oy = hy, oz = cz - 30 * dz, best = 1e9;
                for (int t = 0; s != null && t < s.idx.length; t += 3) {
                    double[] p0 = v(s, s.idx[t]), p1 = v(s, s.idx[t + 1]), p2 = v(s, s.idx[t + 2]);
                    double[] e1 = sub(p1, p0), e2 = sub(p2, p0), d = {dx, 0, dz}, h = cross(d, e2);
                    double det = dot(e1, h); if (Math.abs(det) < 1e-12) continue;
                    double[] q = {ox - p0[0], oy - p0[1], oz - p0[2]};
                    double u = dot(q, h) / det; if (u < 0 || u > 1) continue;
                    double[] qq = cross(q, e1); double w = dot(d, qq) / det; if (w < 0 || u + w > 1) continue;
                    double tt = dot(e2, qq) / det;
                    double[] n = cross(e1, e2);
                    if (tt > 0 && tt < best && dot(n, d) < 0) best = tt;   // front face only (outward winding)
                }
                if (best < 1e9) { sum += 30 - best; hits++; }
            }
            System.out.println(a[i] + "|" + Integer.toHexString(c.flags) + "|" + (s == null ? -1 : s.tris()) + "|" + c.items.length + "|" + hits + "|" + (hits > 0 ? sum / hits : -1));
        }
    }
    static double[] v(MeshFiles.Soup s, int i) { return new double[]{s.v[3 * i], s.v[3 * i + 1], s.v[3 * i + 2]}; }
    static double[] sub(double[] a, double[] b) { return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    static double[] cross(double[] a, double[] b) { return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]}; }
}
'''


def java_check(files_centres):
    jd = os.path.join(HERE, "java"); od = os.path.join(jd, "out"); os.makedirs(od, exist_ok=True)
    sp = os.path.join(jd, "TreeCollisionCheck.java")
    if not os.path.exists(sp) or open(sp).read() != JAVA_SRC: open(sp, "w").write(JAVA_SRC)
    subprocess.run([os.path.join(JDK, "javac.exe"), "-nowarn", "-cp", SERVER_CLASSES, "-d", od, sp], check=True, capture_output=True)
    args = [x for f, cx, cz, h in files_centres for x in (f, "%g" % cx, "%g" % cz, "%g" % h)]
    p = subprocess.run([os.path.join(JDK, "java.exe"), "-cp", od + ";" + SERVER_CLASSES, "TreeCollisionCheck"] + args,
                       check=True, capture_output=True, text=True, creationflags=0x08000000)
    out = {}
    for ln in p.stdout.splitlines():
        f, flags, tris, items, hits, dist = ln.split("|"); out[os.path.normcase(f)] = (flags, int(tris), int(items), int(hits), float(dist))
    return out


def verify(out, inp=None, native=True, java=True, tol=0.05):
    rows = list(csv.DictReader(open(os.path.join(out, "manifest.csv"))))
    spec = json.load(open(inp or os.path.join(out, "input.json"), encoding="utf-8"))["types"]
    fails = 0; jobs = []
    for row in rows:
        path = os.path.join(out, row["output"].replace("/", os.sep)); d = open(path, "rb").read(); msg = []
        r = read_native(d)                                              # 1. native reader port (strict)
        ok = r["flags"] == 0x2C
        nt = len(r["idx"]) // 3
        leaf_items = sorted(i for n in r["nodes"] if n[7] for i in r["items"][n[6]:n[6] + n[7]])
        ok &= leaf_items == list(range(0, 3 * nt, 3))                   # every triangle in exactly one leaf
        V = r["v"]; TV = V[r["idx"].reshape(-1, 3)]
        def contains(i):
            n = r["nodes"][i]; lo, hi = np.array(n[:3]), np.array(n[3:6])
            if n[7]:
                ids = np.array(r["items"][n[6]:n[6] + n[7]]) // 3; p = TV[ids].reshape(-1, 3)
                return bool(np.all(p >= lo - 1e-5) and np.all(p <= hi + 1e-5))
            return all(np.all(np.array(r["nodes"][c][:3]) >= lo - 1e-5) and np.all(np.array(r["nodes"][c][3:6]) <= hi + 1e-5) and contains(c) for c in (n[6], n[6] + 1))
        ok_tree = contains(0); ok &= ok_tree
        adj = r["adj"]; sym = all(a == OPEN or adj[a:a + 3].tolist().count(3 * (k // 3)) == 1 for k, a in enumerate(adj))
        open_edges = int(np.sum(adj == OPEN)); ok &= sym and open_edges == 0          # closed solids
        T = tris_of(r)
        # 2. export_tree_trunks slicing at 1 m against the input ring
        trunk = next((p for p in spec[row["mesh"]]["parts"] if p["kind"] == "trunk"), None)
        res = ""
        if trunk:
            top = max(float(x[0]) for x in trunk["rings"]); hc = 1.0 if top >= 1.0 else top - 0.05   # 1 m, or just under a short trunk's top
            ex = ring_at(trunk["rings"], hc); P = slice_at(T, hc)
            # keep the trunk's slice points only (a branch crossing 1 m is not the trunk)
            P = P[np.linalg.norm(P - np.array(ex[:2]), axis=1) <= ex[2] * 2.0]
            c = (P.min(0) + P.max(0)) / 2; rad = float(np.median(np.linalg.norm(P - c, axis=1)))
            err = abs(rad - ex[2]) / ex[2]; cerr = float(np.linalg.norm(c - np.array(ex[:2])))
            ok &= err <= tol and cerr <= 0.02 + 0.05 * ex[2]
            res = "slice@%.2fm r=%.3f (input %.3f, %+.1f%%) centre off %.3f m" % (hc, rad, ex[2], 100 * (rad - ex[2]) / ex[2], cerr)
            jobs.append((path, ex[0], ex[1], ex[2], row, hc))
        print("%s %-55s tris %d nodes %d tree %s adj %s %s" % ("OK  " if ok else "FAIL", row["output"], nt, len(r["nodes"]),
              "ok" if ok_tree else "BAD", "closed" if (sym and open_edges == 0) else "open=%d sym=%s" % (open_edges, sym), res))
        fails += not ok
    inside = os.path.normcase(os.path.abspath(out)).startswith(os.path.normcase(str(dfi.CLIENT64) + os.sep))
    if native and not inside: print("  native check skipped: the client (asset_io.hpp isolatedPath) only reads files under 64bit\\Client")
    if native and inside and os.path.exists(NATIVE_PROBE):             # 3. the client's compiled reader
        for path, *_ in jobs:
            p = subprocess.run([NATIVE_PROBE, "--collision", path], capture_output=True, text=True, creationflags=0x08000000)
            good = p.returncode == 0 and '"roundTrip":true' in p.stdout
            print("  native dfgeometry64 --collision: %s %s" % ("OK" if good else "FAIL", (p.stdout or p.stderr).strip()[:160]))
            fails += not good
    # 4. the server's MeshFiles reader + 8 front-face-only rays at 1 m (all 8 hitting proves the outward winding)
    if java and os.path.exists(os.path.join(JDK, "javac.exe")) and jobs:
        jr = java_check([(p, cx, cz, hc) for p, cx, cz, _, _, hc in jobs])
        for path, cx, cz, rad, row, hc in jobs:
            flags, tris, items, hits, dist = jr[os.path.normcase(path)]
            good = flags == "2c" and tris == int(row["tris"]) and hits == 8 and abs(dist - rad) / rad <= 0.06
            print("  server MeshFiles.readCollision: %s flags 0x%s own tris %d, 8 rays at the slice height hit %d, mean distance %.3f (input r %.3f)" % ("OK" if good else "FAIL", flags, tris, hits, dist, rad))
            fails += not good
    print("verify: %d type(s), %d failure(s)" % (len(rows), fails))
    return fails


def selftest(out_root):
    test = os.path.join(out_root, "_test"); os.makedirs(test, exist_ok=True)
    inp = os.path.join(test, "test_input.json")
    rings = [[h + 0.5, 0.0, 0.0, 0.6] for h in range(12)] + [[12.0, 0.0, 0.0, 0.6]]
    json.dump({"types": {"tree_pines_common010_p216": {"source_xml": "xml/nature/tree_pines_common010_p216.xml", "parts": [
        {"kind": "trunk", "rings": rings},
        {"kind": "branch", "from": [0.0, 6.0, 0.0], "to": [2.5, 7.5, 0.0], "r": 0.2}]}}}, open(inp, "w"), indent=1)
    build(inp, test, 12, 1.5)
    return verify(test, inp)


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("mode", choices=["build", "verify", "selftest"]); ap.add_argument("input", nargs="?")
    ap.add_argument("--out", default=OUT); ap.add_argument("--input", dest="vinput")
    ap.add_argument("--sides", type=int, default=12); ap.add_argument("--sink", type=float, default=1.5)
    ap.add_argument("--no-native", action="store_true"); ap.add_argument("--no-java", action="store_true")
    ap.add_argument("--no-shared-scan", action="store_true")
    a = ap.parse_args()
    if not (8 <= a.sides <= 12): sys.exit("--sides must be 8..12")
    if os.path.normcase(os.path.abspath(a.out)).startswith(os.path.normcase(str(dfi.CLIENT64 / "data") + os.sep)) or \
       os.path.normcase(os.path.abspath(a.out)).startswith(os.path.normcase(REBUILD)):
        sys.exit("refusing to write into the original data / rebuild64")
    if a.mode == "build":
        build(a.input, a.out, a.sides, a.sink, not a.no_shared_scan); sys.exit(verify(a.out, a.input, not a.no_native, not a.no_java) != 0)
    if a.mode == "verify": sys.exit(verify(a.out, a.vinput, not a.no_native, not a.no_java) != 0)
    sys.exit(selftest(a.out) != 0)
