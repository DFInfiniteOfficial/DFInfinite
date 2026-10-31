#!/usr/bin/env python3
"""Darkfall 1.0 (build 1048) terrain / navmesh file tools - pure Python, no dependencies.

Formats (see Source/notes/terrain_and_navmesh_gen.md):
  mesh/terrain_<tile>.ter                         "SFTE" terrain render mesh, 32-byte vertices (pos, normal, blend), int32 indices
  mesh/<name>.sfm                                 "SFME" static mesh, header + V x stride vertices + I x uint16 indices
  collision/partial/*.sfaabbtreecollisionscheme.sfc  0xC5 + AABB tree (+ own geometry when flags 0x2C)
  pathgraphs/nm_<spawnpoint>                      navmesh: version 1, 0xC5 0x0C 0x00, tree, items, indices, vertices, adjacency
  pathgraphs/nm_<spawnpoint>_hmp                  AIR / UNDERWATER height map (rr.mB / eqw): big-endian int MJ, MK, Ne, MZ, float MW, MD,
                                                  MP, MO, Ne x int16 (Short.MIN_VALUE = no hit)
  level/<level>.lvl                               "SFLV" placed objects: 37-byte records (guid, flags, position, rotation, type id),
                                                  guid -> slot table, AABB tree whose 1-object leaves are the padded (0.2 m) bounds
  xml-files/zones/zones.xml                       level bounding boxes (tile = 1024 m, terrain is relative to the box centre)

Commands:
  python -I terrain_navmesh.py probe X Z              ground / all surfaces / liquid under a world position
  python -I terrain_navmesh.py nm <nm file>           structure summary of a navmesh file (counts, bounds, components, edge lengths)
  python -I terrain_navmesh.py nmcheck <nm file>      full structural check (adjacency symmetric + edge sharing, tree coverage)
  python -I terrain_navmesh.py hmp <_hmp file>        header and height statistics of an AIR / UNDERWATER height map
  python -I terrain_navmesh.py lvl <level> [N]        placed objects of level/<level>.lvl: header, rotation statistics, most used type ids,
                                                      N first records with their leaf boxes (the type id -> mesh table is dfhost.terrain.LevelObjects)
  python -I terrain_navmesh.py ter <tile>             terrain tile summary
  python -I terrain_navmesh.py spawn <spawnpoint>     spawnpoint position, radius, type, ground height, shipped / generated mesh
  python -I terrain_navmesh.py coverage               how many spawnpoints have a mesh in pathgraphs/ and pathgraphs_generated/
Options: --root <dfdata> (default 32bit/Client/Game/data/dev/dfdata)
"""
import collections
import math
import os
import re
import struct
import sys

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = str(dfi.GAME32 / "data" / "dev" / "dfdata")


# ----------------------------------------------------------------------------- readers
def read_ter(path):
    """-> (vertices [(x,y,z)], normals [(nx,ny,nz)], indices [int]) in tile-local coordinates."""
    f = open(path, 'rb').read()
    if f[:4] != b'SFTE':
        raise ValueError('not SFTE: ' + path)
    ver, nv, ni = struct.unpack_from('<3i', f, 4)
    if ver != 1 or ni % 3:
        raise ValueError('bad header %s' % path)
    vstart = len(f) - 4 * ni - 32 * nv
    if vstart < 24:
        raise ValueError('vertex block offset %d: %s' % (vstart, path))
    vs = [struct.unpack_from('<3f', f, vstart + 32 * i) for i in range(nv)]
    ns = [struct.unpack_from('<3f', f, vstart + 32 * i + 12) for i in range(nv)]
    idx = struct.unpack_from('<%di' % ni, f, vstart + 32 * nv)
    return vs, ns, list(idx)


def read_sfm(path):
    """-> (vertices, normals or None, indices). Vertex block located from the end: len - isz*I - stride*V."""
    f = open(path, 'rb').read()
    if f[:4] != b'SFME':
        raise ValueError('not SFME: ' + path)
    nv, ni = struct.unpack_from('<2i', f, 8)
    stride = struct.unpack_from('<i', f, 24)[0]
    for isz in (2, 4):
        vstart = len(f) - isz * ni - stride * nv
        if 28 <= vstart <= 65536 and not (isz == 2 and nv > 65536):
            break
    else:
        raise ValueError('cannot locate the vertex block: ' + path)
    vs = [struct.unpack_from('<3f', f, vstart + stride * i) for i in range(nv)]
    ns = [struct.unpack_from('<3f', f, vstart + stride * i + 12) for i in range(nv)] if stride >= 24 else None
    idx = struct.unpack_from('<%d%s' % (ni, 'H' if isz == 2 else 'i'), f, vstart + stride * nv)
    return vs, ns, list(idx)


def read_tree(f, off):
    """AABB tree as serialised in nm_ and .sfc files -> (nodes [(min3, max3, first, count)], items [tri], off)."""
    n, = struct.unpack_from('<i', f, off); off += 4
    nodes = [struct.unpack_from('<6f2i', f, off + 32 * i) for i in range(n)]; off += 32 * n
    m, = struct.unpack_from('<i', f, off); off += 4
    items = [x // 3 for x in struct.unpack_from('<%di' % m, f, off)]; off += 4 * m
    return nodes, items, off


def read_sfc(path):
    """-> dict(flags, nodes, items, own=(vertices, indices, adjacency) or None)."""
    f = open(path, 'rb').read()
    if f[0] != 0xC5:
        raise ValueError('bad magic: ' + path)
    flags = f[1]
    nodes, items, off = read_tree(f, 3)
    own = None
    if off + 8 <= len(f):
        ni, = struct.unpack_from('<i', f, off); off += 4
        idx = list(struct.unpack_from('<%di' % ni, f, off)); off += 4 * ni
        nv, = struct.unpack_from('<i', f, off); off += 4
        vs = [struct.unpack_from('<3f', f, off + 12 * i) for i in range(nv)]; off += 12 * nv
        na, = struct.unpack_from('<i', f, off); off += 4
        adj = list(struct.unpack_from('<%di' % na, f, off)); off += 4 * na
        own = (vs, idx, adj)
    return dict(flags=flags, nodes=nodes, items=items, own=own, size=len(f), end=off)


def read_nm(path):
    """-> dict(nodes, items, idx, verts, adj) ; raises on any format error (parses to the exact length)."""
    f = open(path, 'rb').read()
    ver, = struct.unpack_from('<i', f, 0)
    if ver != 1 or f[4] != 0xC5:
        raise ValueError('bad header: ' + path)
    nodes, items, off = read_tree(f, 7)
    ni, = struct.unpack_from('<i', f, off); off += 4
    idx = list(struct.unpack_from('<%di' % ni, f, off)); off += 4 * ni
    nv, = struct.unpack_from('<i', f, off); off += 4
    verts = [struct.unpack_from('<3f', f, off + 12 * i) for i in range(nv)]; off += 12 * nv
    na, = struct.unpack_from('<i', f, off); off += 4
    if na != ni:
        raise ValueError('adjacency count %d != %d' % (na, ni))
    adj = [(-1 if a < 0 else a // 3) for a in struct.unpack_from('<%di' % na, f, off)]; off += 4 * na
    if off != len(f):
        raise ValueError('%d trailing bytes' % (len(f) - off))
    return dict(nodes=nodes, items=items, idx=idx, verts=verts, adj=adj, header=(f[5], f[6]))


def read_hmp(path):
    """-> dict(mj, mk, ne, mz, mw, md, mp, mo, heights [float or None]) as eqw.aHt() reads it (big endian)."""
    f = open(path, 'rb').read()
    mj, mk, ne, mz = struct.unpack_from('>4i', f, 0)
    mw, md, mp, mo = struct.unpack_from('>4f', f, 16)
    if ne != mz * mz or len(f) != 32 + 2 * ne:
        raise ValueError('bad _hmp layout: Ne %d MZ %d size %d' % (ne, mz, len(f)))
    raw = struct.unpack_from('>%dh' % ne, f, 32)
    hs = [None if s == -32768 else (s + 32767.0) * ((mo - mp) / 65534.0) + mp for s in raw]
    return dict(mj=mj, mk=mk, ne=ne, mz=mz, mw=mw, md=md, mp=mp, mo=mo, heights=hs)


def read_lvl(path):
    """-> dict(centre, radius, objects [dict(guid, flags, x, y, z, rx, ry, rz, tid, box)]) ; box = world leaf box (padded 0.2 m) or None."""
    d = open(path, 'rb').read()
    if d[:4] != b'SFLV':
        raise ValueError('not SFLV: ' + path)
    cx, cy, cz, rad = struct.unpack_from('<4f', d, 8)
    n, = struct.unpack_from('<i', d, 24)
    off = 28
    objs = []
    for i in range(n):
        guid, _two = struct.unpack_from('<Ii', d, off)
        x, y, z, rx, ry, rz = struct.unpack_from('<6f', d, off + 9)
        tid, = struct.unpack_from('<i', d, off + 33)
        objs.append(dict(guid=guid, flags=d[off + 8], x=x, y=y, z=z, rx=rx, ry=ry, rz=rz, tid=tid, box=None, shared=0))
        off += 37
    byguid = dict((o['guid'], o) for o in objs)
    if off + 4 <= len(d):
        c, = struct.unpack_from('<i', d, off); off += 4
        slots = {}
        for i in range(c):
            g, _two, slot = struct.unpack_from('<Iii', d, off); off += 12
            if g in byguid:
                slots[slot] = byguid[g]
        t, = struct.unpack_from('<i', d, off); off += 4
        for i in range(t):
            nd = struct.unpack_from('<6f2i', d, off); off += 32
            if nd[7] > 0:
                box = [nd[0] + cx, nd[1] + cy, nd[2] + cz, nd[3] + cx, nd[4] + cy, nd[5] + cz]
                for k in range(nd[7]):
                    o = slots.get(nd[6] + k)
                    if o is not None:
                        o['box'] = box; o['shared'] = nd[7]
    return dict(centre=(cx, cy, cz), radius=rad, objects=objs)


def check_nm(m):
    """Structural checks like dfhost.services.NavMesh.validate(): returns a list of problems (empty = ok)."""
    errs = []
    idx, adj, verts = m['idx'], m['adj'], m['verts']
    t = len(idx) // 3
    for i in idx:
        if i < 0 or i >= len(verts):
            errs.append('vertex index out of range'); break
    for ti in range(t):
        for k in range(3):
            u = adj[3 * ti + k]
            if u < 0:
                continue
            if u >= t:
                errs.append('neighbour out of range'); break
            a, b = idx[3 * ti + k], idx[3 * ti + (k + 1) % 3]
            tri_u = idx[3 * u:3 * u + 3]
            if a not in tri_u or b not in tri_u:
                errs.append('triangle %d edge %d: neighbour %d does not share the edge' % (ti, k, u))
            if ti not in adj[3 * u:3 * u + 3]:
                errs.append('adjacency not symmetric %d/%d' % (ti, u))
            if len(errs) > 5:
                return errs
    seen = [0] * t
    for n, (x0, y0, z0, x1, y1, z1, first, count) in enumerate(m['nodes']):
        if count > 0:
            for i in range(first, first + count):
                seen[m['items'][i]] += 1
        elif first <= n or first + 1 >= len(m['nodes']):
            errs.append('bad inner node %d' % n)
    miss = sum(1 for s in seen if s != 1)
    if miss:
        errs.append('%d triangles not covered exactly once by the tree' % miss)
    # components
    comp = [-1] * t
    ncomp = 0
    for s in range(t):
        if comp[s] >= 0:
            continue
        stack = [s]; comp[s] = ncomp
        while stack:
            u = stack.pop()
            for k in range(3):
                w = adj[3 * u + k]
                if w >= 0 and comp[w] < 0:
                    comp[w] = ncomp; stack.append(w)
        ncomp += 1
    if ncomp != 1:
        errs.append('%d connected components' % ncomp)
    return errs


# ----------------------------------------------------------------------------- world layout
def levels(root=ROOT):
    """-> {name: (minX, maxX, minZ, maxZ, id)} from zones.xml (first id per level name wins)."""
    z = open(os.path.join(root, 'xml-files', 'zones', 'zones.xml'), encoding='utf-8').read()
    out = {}
    for fn, lid, ax, ay, az, ix, iy, iz in re.findall(
            r'<Level Filename="([^"]+)" LevelID="(\d+)" MaxBBoxX="([^"]+)" MaxBBoxY="([^"]+)" MaxBBoxZ="([^"]+)" MinBBoxX="([^"]+)" MinBBoxY="([^"]+)" MinBBoxZ="([^"]+)"', z):
        name = os.path.basename(fn).lower().replace('.lvl', '')
        out.setdefault(name, (float(ix), float(ax), float(iz), float(az), int(lid)))
    return out


def tile_at(x, z, lv):
    for name, (x0, x1, z0, z1, lid) in lv.items():
        if abs(x1 - x0 - 1024) < 0.01 and x0 <= x < x1 and z0 <= z < z1:
            return name
    return None


def spawnpoints(root=ROOT):
    """-> list of dict(level, x, y, z, name, radius, type, navmesh) from dynamic_objects_spawnpoints.xml + descriptions."""
    t = open(os.path.join(root, 'xml-files', 'zones', 'dynamic_objects_spawnpoints.xml'), encoding='utf-8', errors='replace').read()
    out = []
    for lid, body in re.findall(r'<Level>\s*<Guid>\s*<SFInteger Value="(\d+)"/>\s*</Guid>(.*?)</Level>', t, re.S):
        for m in re.finditer(r'<SFVector3 X="([^"]+)" Y="([^"]+)" Z="([^"]+)"/>\s*</Position>\s*<DescriptionFilename>\s*<SFString Value="([^"]+)"', body, re.S):
            name = m[4][:-4] if m[4].lower().endswith('.xml') else m[4]
            sp = dict(level=int(lid), x=float(m[1]), y=float(m[2]), z=float(m[3]), name=name, radius=100.0, type='NORMAL', navmesh='nm_' + name)
            p = os.path.join(root, 'xml-files', 'object', 'spawnpoint', m[4])
            if os.path.exists(p):
                d = open(p, encoding='utf-8', errors='replace').read()
                r = re.search(r'<Radius>\s*<SFFloat Value="([^"]+)"', d)
                if r: sp['radius'] = float(r[1])
                r = re.search(r'<SpawnPointNavMeshType>\s*<SFString Value="([^"]+)"', d)
                if r: sp['type'] = r[1].strip().upper()
                r = re.search(r'<SpawnPointNavMeshName>\s*<SFString Value="([^"]+)"', d)
                if r: sp['navmesh'] = r[1]
                r = re.search(r'<SpawnPointName>\s*<SFString Value="([^"]+)"', d)
                if r: sp['name'] = r[1]
            out.append(sp)
    return out


# ----------------------------------------------------------------------------- height query
class Terrain:
    """Ground heights from mesh/terrain_<tile>.ter (tile-local, origin = bbox centre) with an 8 m grid index."""
    LIQUID = ('water', 'lake', 'river', 'swamp', 'pond', 'moat', 'lava', 'tar_', '_tar', 'acid', 'sea', 'ocean', 'liquid', 'stream')

    def __init__(self, root=ROOT):
        self.root = root
        self.lv = levels(root)
        self.tiles = {}

    def _load(self, name):
        x0, x1, z0, z1, lid = self.lv[name]
        cx, cz = (x0 + x1) / 2, (z0 + z1) / 2
        p = os.path.join(self.root, 'mesh', 'terrain_%s.ter' % name)
        if not os.path.exists(p):
            return None
        vs, ns, idx = read_ter(p)
        solid = [(vs, ns, idx, 'terrain')]
        liquid = []
        cdir = os.path.join(self.root, 'collision', 'partial')
        done = set()
        for fn in sorted(os.listdir(cdir)):
            ln = fn.lower()
            if not ln.endswith('.static.sfaabbtreecollisionscheme.sfc'):
                continue
            if not (ln.startswith(name + '_') or ln.startswith('terrain_' + name + '_')):
                continue
            base = fn[:-len('.static.sfaabbtreecollisionscheme.sfc')]
            if base.lower().endswith('.sfm'):
                base = base[:-4]
            if base.lower() in done:
                continue
            done.add(base.lower())
            try:
                c = read_sfc(os.path.join(cdir, fn))
                if c['own']:
                    pv, pn, pi = c['own'][0], None, c['own'][1]
                else:
                    sfm = os.path.join(self.root, 'mesh', base + '.sfm')
                    if not os.path.exists(sfm):
                        continue
                    pv, pn, pi0 = read_sfm(sfm)
                    pi = []
                    for t in c['items']:
                        pi.extend(pi0[3 * t:3 * t + 3])
            except Exception:
                continue
            ys = [v[1] for v in pv]
            tmin, tmax = min(v[1] for v in vs), max(v[1] for v in vs)
            if max(ys) < tmin - 40 or min(ys) > tmax + 60 or min(v[0] for v in pv) < -520 or max(v[0] for v in pv) > 520:
                continue    # object-local geometry (placed by the .lvl), cannot be positioned
            (liquid if any(k in base.lower() for k in self.LIQUID) else solid).append((pv, pn, pi, base))
        return dict(cx=cx, cz=cz, solid=self._grid(solid), liquid=self._grid(liquid))

    @staticmethod
    def _grid(parts):
        tris = []
        grid = collections.defaultdict(list)
        for vs, ns, idx, nm in parts:
            for t in range(len(idx) // 3):
                a, b, c = vs[idx[3 * t]], vs[idx[3 * t + 1]], vs[idx[3 * t + 2]]
                ux, uy, uz = b[0] - a[0], b[1] - a[1], b[2] - a[2]
                wx, wy, wz = c[0] - a[0], c[1] - a[1], c[2] - a[2]
                nx, ny, nz = uy * wz - uz * wy, uz * wx - ux * wz, ux * wy - uy * wx
                l = math.sqrt(nx * nx + ny * ny + nz * nz)
                fy = ny / l if l else 0.0
                if ns is not None:
                    vn = ns[idx[3 * t]][1] + ns[idx[3 * t + 1]][1] + ns[idx[3 * t + 2]][1]
                    if vn * fy < 0:
                        fy = -fy
                k = len(tris)
                tris.append((a, b, c, fy, nm))
                for i in range(int(math.floor(min(a[0], b[0], c[0]) / 8)), int(math.floor(max(a[0], b[0], c[0]) / 8)) + 1):
                    for j in range(int(math.floor(min(a[2], b[2], c[2]) / 8)), int(math.floor(max(a[2], b[2], c[2]) / 8)) + 1):
                        grid[(i, j)].append(k)
        return tris, grid

    def tile(self, x, z):
        name = tile_at(x, z, self.lv)
        if name is None:
            return None, None
        if name not in self.tiles:
            self.tiles[name] = self._load(name)
        return name, self.tiles[name]

    @staticmethod
    def _heights(tg, lx, lz, min_ny):
        tris, grid = tg
        out = []
        for k in grid.get((int(math.floor(lx / 8)), int(math.floor(lz / 8))), ()):
            a, b, c, fy, nm = tris[k]
            if fy < min_ny:
                continue
            d = (b[2] - c[2]) * (a[0] - c[0]) + (c[0] - b[0]) * (a[2] - c[2])
            if abs(d) < 1e-12:
                continue
            l1 = ((b[2] - c[2]) * (lx - c[0]) + (c[0] - b[0]) * (lz - c[2])) / d
            l2 = ((c[2] - a[2]) * (lx - c[0]) + (a[0] - c[0]) * (lz - c[2])) / d
            l3 = 1 - l1 - l2
            if l1 >= -1e-6 and l2 >= -1e-6 and l3 >= -1e-6:
                out.append((l1 * a[1] + l2 * b[1] + l3 * c[1], nm, fy))
        out.sort(reverse=True)
        return out

    def surfaces(self, x, z, min_ny=0.05):
        """-> (tile name, solid surfaces [(y, piece, normal_y)] descending, liquid surfaces)"""
        name, t = self.tile(x, z)
        if t is None:
            return name, [], []
        lx, lz = x - t['cx'], z - t['cz']
        return name, self._heights(t['solid'], lx, lz, min_ny), self._heights(t['liquid'], lx, lz, -1.0)

    def height(self, x, z):
        """Highest upward-facing solid surface under (x, z) in world coordinates, or None."""
        name, s, l = self.surfaces(x, z)
        return s[0][0] if s else None


# ----------------------------------------------------------------------------- commands
def cmd_nm(path, full=False):
    m = read_nm(path)
    idx, verts, adj = m['idx'], m['verts'], m['adj']
    t = len(idx) // 3
    xs = [v[0] for v in verts]; ys = [v[1] for v in verts]; zs = [v[2] for v in verts]
    el = []
    for ti in range(t):
        for k in range(3):
            a, b = verts[idx[3 * ti + k]], verts[idx[3 * ti + (k + 1) % 3]]
            el.append(math.hypot(a[0] - b[0], a[2] - b[2]))
    el.sort()
    border = sum(1 for a in adj if a < 0)
    print('%s: %d triangles, %d vertices, %d tree nodes, header bytes %s' % (os.path.basename(path), t, len(verts), len(m['nodes']), m['header']))
    print('  bounds x %.1f..%.1f y %.1f..%.1f z %.1f..%.1f' % (min(xs), max(xs), min(ys), max(ys), min(zs), max(zs)))
    print('  edge length p10/p50/p90/max %.2f/%.2f/%.2f/%.2f m, border edges %d' % (el[len(el) // 10], el[len(el) // 2], el[9 * len(el) // 10], el[-1], border))
    if full:
        errs = check_nm(m)
        print('  check:', 'OK' if not errs else errs)


def cmd_probe(x, z, root):
    tr = Terrain(root)
    name, s, l = tr.surfaces(x, z)
    print('tile', name)
    print('ground', s[0][0] if s else None)
    print('solid surfaces', [(round(y, 3), nm, round(fy, 2)) for y, nm, fy in s])
    print('liquid surfaces', [(round(y, 3), nm) for y, nm, fy in l])


def cmd_ter(tile, root):
    vs, ns, idx = read_ter(os.path.join(root, 'mesh', 'terrain_%s.ter' % tile))
    lv = levels(root).get(tile)
    ys = [v[1] for v in vs]
    down = steep = 0
    for t in range(len(idx) // 3):
        a, b, c = vs[idx[3 * t]], vs[idx[3 * t + 1]], vs[idx[3 * t + 2]]
        ux, uy, uz = b[0] - a[0], b[1] - a[1], b[2] - a[2]; wx, wy, wz = c[0] - a[0], c[1] - a[1], c[2] - a[2]
        ny = uz * wx - ux * wz
        l = math.sqrt((uy * wz - uz * wy) ** 2 + ny ** 2 + (ux * wy - uy * wx) ** 2)
        if l == 0: continue
        if ny / l < 0: down += 1
        if abs(ny / l) < 0.5: steep += 1
    print('terrain_%s.ter: %d vertices, %d triangles, local y %.1f..%.1f, down-facing %d, steep %d, level bbox %s' % (tile, len(vs), len(idx) // 3, min(ys), max(ys), down, steep, lv))


def cmd_spawn(name, root):
    tr = Terrain(root)
    for sp in spawnpoints(root):
        if sp['name'].lower() != name.lower():
            continue
        tile, s, l = tr.surfaces(sp['x'], sp['z'])
        g = s[0][0] if s else None
        print(sp, 'tile', tile, 'ground', g, 'spawn y - ground', None if g is None else round(sp['y'] - g, 2))
        for d in ('pathgraphs', 'pathgraphs_generated'):
            p = os.path.join(root, d, sp['navmesh'])
            if os.path.exists(p):
                cmd_nm(p)


def cmd_hmp(path):
    h = read_hmp(path)
    hs = [v for v in h['heights'] if v is not None]
    print('%s: MJ %d MK %d MZ %d (Ne %d) MW %.2f MD %s MP %.2f MO %.2f; %d cells with a height (%.1f%%), %.1f..%.1f m, step %.4f m'
          % (os.path.basename(path), h['mj'], h['mk'], h['mz'], h['ne'], h['mw'], 'none' if h['md'] > 1e30 else '%.2f' % h['md'],
             h['mp'], h['mo'], len(hs), 100.0 * len(hs) / h['ne'], min(hs) if hs else 0, max(hs) if hs else 0, (h['mo'] - h['mp']) / 65534.0))


def cmd_lvl(name, root, show=10):
    p = os.path.join(root, 'level', name + '.lvl')
    L = read_lvl(p)
    objs = L['objects']
    print('%s: centre (%.1f, %.1f, %.1f) radius %.1f, %d objects, %d with a leaf box (%d shared leaves)' % (
        os.path.basename(p), L['centre'][0], L['centre'][1], L['centre'][2], L['radius'], len(objs),
        sum(1 for o in objs if o['box']), sum(1 for o in objs if o['shared'] > 1)))
    rot = sum(1 for o in objs if abs(o['rx']) > 1e-3 or abs(o['rz']) > 1e-3)
    yaw = sum(1 for o in objs if abs(o['ry']) > 1e-3)
    print('  rotated about y: %d, with pitch / roll: %d, flags != 0: %d, %d distinct type ids' % (
        yaw, rot, sum(1 for o in objs if o['flags']), len(set(o['tid'] for o in objs))))
    ys = [o['y'] for o in objs]
    print('  object y %.1f..%.1f' % (min(ys), max(ys)))
    print('  most used type ids:', collections.Counter(o['tid'] for o in objs).most_common(12))
    for o in objs[:show]:
        rel = None if not o['box'] else [round(v - w, 2) for v, w in zip(o['box'], (o['x'], o['y'], o['z']) * 2)]
        print('  guid %d type %d at (%.2f, %.2f, %.2f) rot (%.3f, %.3f, %.3f) leaf box - position %s%s' % (
            o['guid'], o['tid'], o['x'], o['y'], o['z'], o['rx'], o['ry'], o['rz'], rel, ' (shared leaf)' if o['shared'] > 1 else ''))


def cmd_coverage(root):
    sps = spawnpoints(root)
    lv = levels(root)
    byid = dict((v[4], k) for k, v in lv.items())
    shipped = gen = none = 0
    types = collections.Counter()
    nodesc = dungeon_gen = dungeon_none = hmp_ok = hmp_missing = 0
    missing = []
    for sp in sps:
        lname = byid.get(sp['level'], '?')
        dungeon = not os.path.exists(os.path.join(root, 'mesh', 'terrain_%s.ter' % lname))
        has_desc = os.path.exists(os.path.join(root, 'xml-files', 'object', 'spawnpoint', sp['name'] + '.xml'))
        if not has_desc:
            nodesc += 1
        gp = os.path.join(root, 'pathgraphs_generated', sp['navmesh'])
        if os.path.exists(os.path.join(root, 'pathgraphs', sp['navmesh'])):
            shipped += 1
        elif os.path.exists(gp):
            gen += 1
            if dungeon: dungeon_gen += 1
            if sp['type'] in ('AIR', 'UNDERWATER'):
                if os.path.exists(gp + '_hmp'): hmp_ok += 1
                else: hmp_missing += 1
        else:
            none += 1; types[sp['type']] += 1
            if dungeon: dungeon_none += 1
            missing.append('%s%s' % (sp['name'], ' (no description file)' if not has_desc else ''))
    print('spawnpoints %d: shipped mesh %d, generated mesh %d (in dungeon levels %d), none %d %s' % (len(sps), shipped, gen, dungeon_gen, none, dict(types)))
    print('  without description file %d; dungeon-level spawnpoints without mesh %d; AIR/UNDERWATER meshes with _hmp %d, without %d' % (nodesc, dungeon_none, hmp_ok, hmp_missing))
    print('  without mesh:', ', '.join(sorted(missing)))


def main(argv):
    root = ROOT
    if '--root' in argv:
        i = argv.index('--root'); root = argv[i + 1]; del argv[i:i + 2]
    if not argv:
        print(__doc__); return 2
    cmd = argv[0]
    if cmd == 'probe':
        cmd_probe(float(argv[1]), float(argv[2]), root)
    elif cmd == 'nm':
        for p in argv[1:]: cmd_nm(p)
    elif cmd == 'nmcheck':
        for p in argv[1:]: cmd_nm(p, True)
    elif cmd == 'hmp':
        for p in argv[1:]: cmd_hmp(p)
    elif cmd == 'lvl':
        cmd_lvl(argv[1], root, int(argv[2]) if len(argv) > 2 else 10)
    elif cmd == 'ter':
        cmd_ter(argv[1], root)
    elif cmd == 'spawn':
        cmd_spawn(argv[1], root)
    elif cmd == 'coverage':
        cmd_coverage(root)
    else:
        print(__doc__); return 2
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
