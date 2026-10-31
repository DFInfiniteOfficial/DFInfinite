r"""Rebuild a compiled level (level\<tile>.lvl) from an edited worldbuilder tile by patching the shipped level in place.

Why not the worldbuilder's own converter (`SFMainWorldbuilder -makelevel <tile>`, bqz)?  It compiles the level from the
objectspace alone, so on an imported tile (Source\tools\wb_import) it drops every .lvl record the importer could not
identify (6.4 % overall, 263 of 2,180 on s18), renumbers every object guid (terrain 1, the rest 100..), writes the
level under the importer's ObjectSpaceGuid (50000 + LevelID) instead of the LevelID, and rewrites
xml-files\zones\dynamic_objects_*.xml with the tile's entries replaced by the (empty) dynamic objects of the imported
tile.  See Source\notes\worldbuilder.md section 9.

This tool instead:
  * reads the BASE level (default: the live data\dev\dfdata\level\<tile>.lvl, never written) and the edited tile XML
    (built_tiles\<tile>\<tile>_lvl.xml or dungeons\...\<name>_lvl.xml in the sandbox);
  * matches XML objects to .lvl records by guid (XML Guid = low 20 bits of the .lvl guid, WbImportLevels) and by
    definition (type table Source\server_host\gen\static_world_types.csv);
  * MOVED / ROTATED objects: rewrites position + rotation of that one record, updates its AABB-tree leaf box (translated
    exactly when the rotation is unchanged, else from the definition's BoundingBox rotated with R = Ry*Rx*Rz + 0.2 m
    pad) and refits the ancestors;
  * ADDED objects: appends a record (guid = LevelID<<20 | XML guid if free, else the next free one; type id from the
    type table's reverse map), a slot entry, a trailing item and a new leaf under a new root;
  * everything else - unresolved records, lights / sound records without a tree slot, the guid numbering, the record
    order, the untouched tree nodes - is copied byte for byte.
  * DELETED objects (a resolvable record missing from the XML) are NOT applied: reported and kept.
  * Dynamic objects in the XML (spawnpoints, bindstones, portals, vendors ...) are reported and ignored: they live in
    xml-files\zones\dynamic_objects_*.xml, not in the .lvl.

  python -I wb_lvlpatch.py <tile-or-level-name> [--base FILE] [--xml FILE] [--out FILE] [--dry]

Exit code 0 = written (or nothing to do), 2 = refused (nothing written).
"""
import argparse
import collections
import math
import os
import re
import struct
import sys
import xml.etree.ElementTree as ET

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
INSTALL = str(dfi.GAME32)   # game install root (data)
LIVE = os.path.join(INSTALL, r"data\dev\dfdata")
SANDBOX = os.path.join(INSTALL, r"data\wb\Data\Dev\dfdata")
TYPES = os.path.join(str(dfi.DFHOST), r"gen\static_world_types.csv")
PAD = 0.2
POS_TOL = 1e-3   # m
ROT_TOL = 1e-4   # rad
REC = 37
MESH_ELEMENTS = ("SFWorldMeshObject", "SFWorldAnimatedMeshObject")


# ---------------------------------------------------------------- .lvl

class Lvl:
    """SFLV: header 28 bytes; N x 37-byte records; N2 x {guid, int, slot}; T x {min3, max3 (rel. centre), first, count};
    M x int32 (zeros). Internal tree node: count 0, children at first and first+1. Leaf: slots [first, first+count)."""

    def __init__(self, data):
        if data[:4] != b"SFLV":
            raise ValueError("not an SFLV file")
        self.version, self.cx, self.cy, self.cz, self.radius, n = struct.unpack_from("<i4fi", data, 4)
        p = 28
        self.recs = [bytearray(data[p + i * REC:p + (i + 1) * REC]) for i in range(n)]
        p += n * REC
        n2 = struct.unpack_from("<i", data, p)[0]; p += 4
        self.slots = [list(struct.unpack_from("<iii", data, p + 12 * i)) for i in range(n2)]
        p += 12 * n2
        t = struct.unpack_from("<i", data, p)[0]; p += 4
        self.nodes = [list(struct.unpack_from("<6fii", data, p + 32 * i)) for i in range(t)]
        p += 32 * t
        m = struct.unpack_from("<i", data, p)[0]; p += 4
        self.items = list(struct.unpack_from("<%di" % m, data, p)); p += 4 * m
        self.tail = data[p:]

    @staticmethod
    def rec(r):
        g, two, fl, x, y, z, rx, ry, rz, t = struct.unpack_from("<iiB6fi", r, 0)
        return {"guid": g, "two": two, "flags": fl, "pos": (x, y, z), "rot": (rx, ry, rz), "type": t}

    def to_bytes(self):
        out = bytearray(b"SFLV")
        out += struct.pack("<i4fi", self.version, self.cx, self.cy, self.cz, self.radius, len(self.recs))
        for r in self.recs:
            out += r
        out += struct.pack("<i", len(self.slots))
        for s in self.slots:
            out += struct.pack("<iii", *s)
        out += struct.pack("<i", len(self.nodes))
        for nd in self.nodes:
            out += struct.pack("<6fii", *nd)
        out += struct.pack("<i", len(self.items))
        out += struct.pack("<%di" % len(self.items), *self.items)
        out += self.tail
        return bytes(out)

    # tree helpers (boxes in world coordinates)
    def world_box(self, i):
        nd = self.nodes[i]
        return [nd[0] + self.cx, nd[1] + self.cy, nd[2] + self.cz, nd[3] + self.cx, nd[4] + self.cy, nd[5] + self.cz]

    def set_world_box(self, i, b):
        nd = self.nodes[i]
        nd[0:6] = [b[0] - self.cx, b[1] - self.cy, b[2] - self.cz, b[3] - self.cx, b[4] - self.cy, b[5] - self.cz]

    def parents(self):
        par = {}
        stack = [0] if self.nodes else []
        while stack:
            i = stack.pop()
            nd = self.nodes[i]
            if nd[7] == 0:
                for c in (nd[6], nd[6] + 1):
                    par[c] = i
                    stack.append(c)
        return par

    def leaf_of_slot(self):
        out = {}
        for i, nd in enumerate(self.nodes):
            if nd[7] > 0:
                for s in range(nd[6], nd[6] + nd[7]):
                    out[s] = i
        return out


def union(a, b):
    return [min(a[0], b[0]), min(a[1], b[1]), min(a[2], b[2]), max(a[3], b[3]), max(a[4], b[4]), max(a[5], b[5])]


def rotation(rx, ry, rz):
    """R = Ry(ry) * Rx(rx) * Rz(rz), row major (terrain_and_navmesh_gen.md 9.1)."""
    cx, sx, cy, sy, cz, sz = math.cos(rx), math.sin(rx), math.cos(ry), math.sin(ry), math.cos(rz), math.sin(rz)
    Ry = [[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]]
    Rx = [[1, 0, 0], [0, cx, -sx], [0, sx, cx]]
    Rz = [[cz, -sz, 0], [sz, cz, 0], [0, 0, 1]]
    mul = lambda A, B: [[sum(A[i][k] * B[k][j] for k in range(3)) for j in range(3)] for i in range(3)]
    return mul(mul(Ry, Rx), Rz)


def placed_box(local, pos, rot):
    R = rotation(*rot)
    lo, hi = [1e30] * 3, [-1e30] * 3
    for cx in (local[0], local[3]):
        for cy in (local[1], local[4]):
            for cz in (local[2], local[5]):
                for i in range(3):
                    v = R[i][0] * cx + R[i][1] * cy + R[i][2] * cz + pos[i]
                    lo[i] = min(lo[i], v); hi[i] = max(hi[i], v)
    return [lo[0] - PAD, lo[1] - PAD, lo[2] - PAD, hi[0] + PAD, hi[1] + PAD, hi[2] + PAD]


# ---------------------------------------------------------------- data

def norm_path(p):
    p = p.replace("\\", "/").strip().lower()
    while p.startswith("/"):
        p = p[1:]
    if p.startswith("xml/"):
        p = p[4:]
    return p


IMPORT_TYPES = os.path.join(INSTALL, r"data\wb\wb_import_types.csv")


def build_import_types(out=IMPORT_TYPES, log=print):
    """type id -> definition exactly as WbImportLevels -all wrote it: pair every still-generated tile XML of the sandbox
    with its live .lvl by guid. (The StaticWorld table resolves over 1,201 levels and picks differently for ~150 ids.)"""
    os_dir = os.path.join(SANDBOX, "xml-files", "objectspace")
    pairs = collections.defaultdict(collections.Counter)
    files = 0
    for dp, dn, fn in os.walk(os_dir):
        for f in fn:
            if not f.endswith("_lvl.xml"):
                continue
            p = os.path.join(dp, f)
            with open(p, encoding="utf-8", errors="replace") as fh:
                head = fh.read(400)
            if "GENERATED by WbImportLevels" not in head:
                continue
            m = re.search(r"from level/(\S+) \(LevelID", head)
            lvlf = os.path.join(LIVE, "level", m.group(1).replace("/", os.sep)) if m else None
            if not lvlf or not os.path.isfile(lvlf):
                continue
            lv = Lvl(open(lvlf, "rb").read())
            by_low = {}
            for r in lv.recs:
                g, = struct.unpack_from("<i", r, 0)
                by_low[g & 0xFFFFF] = struct.unpack_from("<i", r, 33)[0]
            objs, _ = read_tile_xml(p)
            for o in objs:
                t = by_low.get(o["guid"])
                if t is not None:
                    pairs[t][o["path"]] += 1
            files += 1
    with open(out, "w", encoding="utf-8") as f:
        f.write("# type id -> definition as imported by WbImportLevels, from %d generated tile files (wb_lvlpatch.py --import-types)\n" % files)
        for t in sorted(pairs):
            path, n = pairs[t].most_common(1)[0]
            f.write("%d,%s,%d%s\n" % (t, path, n, ",conflict" if len(pairs[t]) > 1 else ""))
    log("wrote %s: %d type ids from %d files" % (out, len(pairs), files))


def load_types(path=TYPES):
    """by_id: type id -> definition (the importer's choice first, then the StaticWorld table); rev: definition -> ids."""
    by_id, notes = {}, {}
    if os.path.isfile(IMPORT_TYPES):
        with open(IMPORT_TYPES, encoding="utf-8") as f:
            for line in f:
                if line.startswith("#"):
                    continue
                parts = line.rstrip("\n").split(",")
                if len(parts) >= 2 and parts[0].isdigit():
                    by_id[int(parts[0])] = parts[1]
                    if len(parts) > 3:
                        notes[int(parts[0])] = parts[3]
    with open(path, encoding="utf-8") as f:
        for line in f:
            if line.startswith("#") or line.startswith("type_id"):
                continue
            parts = line.rstrip("\n").split(",")
            if len(parts) < 2 or not parts[0].isdigit() or int(parts[0]) in by_id:
                continue
            by_id[int(parts[0])] = norm_path(parts[1])
            notes[int(parts[0])] = ",".join(parts[4:]) if len(parts) > 4 else ""
    rev = collections.defaultdict(list)
    for tid, p in by_id.items():
        rev[p].append(tid)
    for p in rev:   # prefer ids whose resolution was clean (no "ambiguous"/"loose" note), then the smallest
        rev[p].sort(key=lambda t: (1 if notes.get(t) else 0, t))
    return by_id, rev, notes


_def_cache = {}


def definition(root, path):
    """(bbox [minxyz,maxxyz] or None, mesh name or None) of dfdata\\xml\\<path>."""
    if path in _def_cache:
        return _def_cache[path]
    res = (None, None)
    f = os.path.join(root, "xml", path.replace("/", os.sep))
    # regex, not a parser: many shipped definitions are not well-formed XML (the game's reader is lenient)
    try:
        t = open(f, encoding="latin-1").read()
        box = None
        vec = r'<SFVector3\s+X="([^"]+)"\s+Y="([^"]+)"\s+Z="([^"]+)"'
        m = re.search(r"<BoundingBox>\s*<Min>\s*" + vec + r".*?<Max>\s*" + vec, t, re.S)
        if m:
            box = [float(v) for v in m.groups()]
        n = re.search(r"<FileName>.*?<Normal>.*?<SFString Value=\"([^\"]*)\"", t, re.S)
        res = (box, n.group(1).lower() if n else None)
    except (OSError, ValueError):
        pass
    _def_cache[path] = res
    return res


def read_tile_xml(path):
    root = ET.parse(path).getroot()
    objs, other = [], collections.Counter()
    for el in root:
        if el.tag in MESH_ELEMENTS:
            g = el.find("Guid/SFInteger")
            p = el.find("Position/SFVector3")
            r = el.find("Rotation/SFVector3")
            d = el.find("DescriptionFilename/SFString")
            if g is None or p is None or d is None:
                other[el.tag + " (incomplete)"] += 1
                continue
            rot = (float(r.get("X")), float(r.get("Y")), float(r.get("Z"))) if r is not None else (0.0, 0.0, 0.0)
            objs.append({"guid": int(g.get("Value")), "pos": (float(p.get("X")), float(p.get("Y")), float(p.get("Z"))),
                         "rot": rot, "path": norm_path(d.get("Value")), "tag": el.tag})
        elif el.tag not in ("ObjectSpaceGuid", "VersionInformation", "Active", "Locked", "Inlined", "ObjectSpaceType"):
            other[el.tag] += 1
    return objs, other


def tile_xml_path(name):
    os_dir = os.path.join(SANDBOX, "xml-files", "objectspace")
    m = re.match(r"^([a-z]+\d+)_dungeon(\d+)", name)
    if m:
        return os.path.join(os_dir, "dungeons", m.group(1), "dungeon" + m.group(2), name + "_lvl.xml")
    return os.path.join(os_dir, "built_tiles", name, name + "_lvl.xml")


def f32(v):
    return struct.unpack("<f", struct.pack("<f", v))[0]


def differs(a, b, tol):
    return any(abs(f32(x) - f32(y)) > tol for x, y in zip(a, b))


# ---------------------------------------------------------------- patch

def patch(name, base, xml_path, out, dry=False, log=print):
    lv = Lvl(open(base, "rb").read())
    objs, other = read_tile_xml(xml_path)
    by_id, rev, notes = load_types()
    recs = [Lvl.rec(r) for r in lv.recs]
    # The tile's own mapping wins: an imported tile may come from an earlier import run whose resolution differs (s18 was
    # imported alone before -all). Majority vote per type id over the XML objects whose guid is in the base level.
    low_type = {}
    for r in recs:
        low_type.setdefault(r["guid"] & 0xFFFFF, []).append(r["type"])
    votes = collections.defaultdict(collections.Counter)
    for o in objs:
        ts = low_type.get(o["guid"])
        if ts and len(ts) == 1:
            votes[ts[0]][o["path"]] += 1
    local = 0
    for t, c in votes.items():
        path, n = c.most_common(1)[0]
        if n * 2 > sum(c.values()):
            if by_id.get(t) != path:
                local += 1
            by_id[t] = path
    rev = collections.defaultdict(list)
    for t, p in by_id.items():
        rev[p].append(t)
    for p in rev:
        rev[p].sort(key=lambda t: (0 if t in votes else 1, 1 if notes.get(t) else 0, t))
    log("type ids: %d known, %d taken from this tile's own XML where it differs from the import / StaticWorld tables" % (len(by_id), local))
    hi = collections.Counter((r["guid"] >> 20) & 0xFFF for r in recs).most_common(1)[0][0]
    by_low = collections.defaultdict(list)
    for i, r in enumerate(recs):
        by_low[r["guid"] & 0xFFFFF].append(i)
    slot_of_guid = {s[0]: s[2] for s in lv.slots}   # guid -> tree item index (the third field, not the list position)
    leaf_of_slot = lv.leaf_of_slot()
    two_common = collections.Counter(r["two"] for r in recs).most_common(1)[0][0]
    slot_mid = collections.Counter(s[1] for s in lv.slots).most_common(1)[0][0] if lv.slots else 0

    log("base %s: %d records, %d slots, %d tree nodes, %d items, guid block %d" % (base, len(recs), len(lv.slots), len(lv.nodes), len(lv.items), hi))
    log("xml  %s: %d mesh objects%s" % (xml_path, len(objs), (", other elements " + dict(other).__repr__()) if other else ""))

    matched, moves, adds, retypes, variants, errors = set(), [], [], [], 0, []
    seen = set()
    for o in objs:
        if o["guid"] in seen:
            errors.append("duplicate XML guid %d" % o["guid"])
            continue
        seen.add(o["guid"])
        cand = by_low.get(o["guid"], [])
        idx = cand[0] if len(cand) == 1 else None
        if idx is not None:
            r = recs[idx]
            rpath = by_id.get(r["type"])
            if rpath is None:
                adds.append(o)          # guid collides with a record the importer could not identify: a new object
                continue
            matched.add(idx)
            if rpath != o["path"]:
                same_mesh = definition(LIVE, rpath)[1] == definition(LIVE, o["path"])[1] and definition(LIVE, rpath)[1]
                if same_mesh:
                    variants += 1       # kit variant of one geometry (type table picked another name): not an edit
                else:
                    tid = rev.get(o["path"])
                    if not tid:
                        errors.append("guid %d: definition changed to %s, which has no known .lvl type id" % (o["guid"], o["path"]))
                        continue
                    retypes.append((idx, o, tid[0]))
            if differs(o["pos"], r["pos"], POS_TOL) or differs(o["rot"], r["rot"], ROT_TOL):
                moves.append((idx, o))
        else:
            adds.append(o)

    # added objects that are already in the base (a previous build with a reassigned guid): skip
    real_adds = []
    for o in adds:
        tid = rev.get(o["path"])
        if not tid:
            errors.append("added %s (XML guid %d): no known .lvl type id for this definition (the type table holds only "
                          "definitions placed in some shipped level)" % (o["path"], o["guid"]))
            continue
        dup = [i for i, r in enumerate(recs) if r["type"] in tid and not differs(o["pos"], r["pos"], POS_TOL) and not differs(o["rot"], r["rot"], ROT_TOL)]
        if dup:
            matched.update(dup)
            continue
        real_adds.append((o, tid[0]))

    missing = [i for i, r in enumerate(recs) if i not in matched and by_id.get(r["type"]) and (r["guid"] & 0xFFFFF) not in seen]
    unresolved = [i for i, r in enumerate(recs) if by_id.get(r["type"]) is None]
    log("matched %d, moved/rotated %d, added %d, definition changed %d, kit-variant name differences ignored %d" % (len(matched), len(moves), len(real_adds), len(retypes), variants))
    log("kept verbatim: %d records with unresolved type ids, %d resolvable records missing from the XML (deletions are not applied)" % (len(unresolved), len(missing)))
    for i in missing[:10]:
        r = recs[i]
        log("  not in XML (kept): guid %d (low %d) %s at %.2f %.2f %.2f" % (r["guid"], r["guid"] & 0xFFFFF, by_id.get(r["type"]), *r["pos"]))
    if other:
        log("ignored (dynamic objects belong in xml-files\\zones\\dynamic_objects_*.xml): %s" % dict(other))
    if errors:
        for e in errors:
            log("ERROR " + e)
        log("refused: nothing written")
        return 2

    changed_leaves = set()
    edits = []
    for idx, o in moves:
        r = recs[idx]
        rb = lv.recs[idx]
        struct.pack_into("<6f", rb, 9, *(o["pos"] + o["rot"]))
        k = slot_of_guid.get(r["guid"])
        leaf = leaf_of_slot.get(k) if k is not None else None
        how = "no tree slot"
        if leaf is not None:
            single = lv.nodes[leaf][7] == 1
            if single and not differs(o["rot"], r["rot"], ROT_TOL):
                d = [o["pos"][i] - r["pos"][i] for i in range(3)]
                b = lv.world_box(leaf)
                lv.set_world_box(leaf, [b[0] + d[0], b[1] + d[1], b[2] + d[2], b[3] + d[0], b[4] + d[1], b[5] + d[2]])
                how = "leaf %d translated" % leaf
            else:
                local = definition(LIVE, o["path"])[0]
                if local is None:
                    log("ERROR guid %d: rotated, but %s has no BoundingBox for the leaf" % (o["guid"], o["path"]))
                    log("refused: nothing written")
                    return 2
                nb = placed_box(local, o["pos"], o["rot"])
                lv.set_world_box(leaf, nb if single else union(lv.world_box(leaf), nb))
                how = "leaf %d from the definition box%s" % (leaf, "" if single else " (shared leaf, union)")
            changed_leaves.add(leaf)
        edits.append("moved guid %d (XML %d) %s: (%.3f %.3f %.3f / %.4f %.4f %.4f) -> (%.3f %.3f %.3f / %.4f %.4f %.4f), %s" % (
            r["guid"], o["guid"], o["path"], *(r["pos"] + r["rot"]), *(o["pos"] + o["rot"]), how))
    for idx, o, tid in retypes:
        struct.pack_into("<i", lv.recs[idx], 33, tid)
        edits.append("definition of guid %d -> %s (type id %d)" % (recs[idx]["guid"], o["path"], tid))

    used = set(r["guid"] for r in recs)
    for o, tid in real_adds:
        g = (hi << 20) | o["guid"]
        if g in used or o["guid"] > 0xFFFFF:
            g = (hi << 20) | (max(x & 0xFFFFF for x in used if ((x >> 20) & 0xFFF) == hi) + 1)
        used.add(g)
        rb = bytearray(struct.pack("<iiB6fi", g, two_common, 0, *(o["pos"] + o["rot"]), tid))
        lv.recs.append(rb)
        local = definition(LIVE, o["path"])[0]
        if local is None:
            log("ERROR added %s has no BoundingBox in its definition" % o["path"])
            log("refused: nothing written")
            return 2
        nb = placed_box(local, o["pos"], o["rot"])
        k = max([s[2] for s in lv.slots] + [len(lv.items) - 1, -1]) + 1   # next free tree item index
        lv.slots.append([g, slot_mid, k])
        while len(lv.items) <= k:
            lv.items.append(0)
        # new root: (old root copy, new leaf)
        t = len(lv.nodes)
        lv.nodes.append(list(lv.nodes[0]))
        lv.nodes.append([0, 0, 0, 0, 0, 0, k, 1])
        lv.set_world_box(t + 1, nb)
        lv.nodes[0][6], lv.nodes[0][7] = t, 0
        changed_leaves.add(t + 1)
        edits.append("added guid %d (XML %d, low %d) %s type id %d%s at (%.3f %.3f %.3f / %.4f %.4f %.4f), slot %d, leaf %d" % (
            g, o["guid"], g & 0xFFFFF, o["path"], tid, (" [" + notes[tid] + "]") if notes.get(tid) else "", *(o["pos"] + o["rot"]), k, t + 1))

    if not edits:
        log("no edits: the XML matches the base level")
        return 0

    # refit ancestors of the changed leaves
    par = lv.parents()
    todo = set()
    for leaf in changed_leaves:
        i = leaf
        while i in par:
            i = par[i]
            todo.add(i)
    for i in sorted(todo, key=lambda n: -depth(par, n)):
        c = lv.nodes[i][6]
        lv.set_world_box(i, union(lv.world_box(c), lv.world_box(c + 1)))
    # header: centre / radius = root box centre / half diagonal (as shipped); re-express nodes when the root moved
    rb = lv.world_box(0)
    cen = [(rb[0] + rb[3]) / 2, (rb[1] + rb[4]) / 2, (rb[2] + rb[5]) / 2]
    if differs(cen, (lv.cx, lv.cy, lv.cz), 1e-4):
        boxes = [lv.world_box(i) for i in range(len(lv.nodes))]
        lv.cx, lv.cy, lv.cz = cen
        for i, b in enumerate(boxes):
            lv.set_world_box(i, b)
        lv.radius = math.sqrt(sum(((rb[i + 3] - rb[i]) / 2) ** 2 for i in range(3)))
        edits.append("level bounds grew: centre (%.2f %.2f %.2f), radius %.2f" % (lv.cx, lv.cy, lv.cz, lv.radius))
    for e in edits:
        log(e)
    data = lv.to_bytes()
    check = Lvl(data)
    assert len(check.recs) == len(lv.recs) and len(check.slots) == len(lv.slots)
    if dry:
        log("dry run: would write %s (%d bytes)" % (out, len(data)))
        return 0
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out + ".tmp", "wb") as f:
        f.write(data)
    os.replace(out + ".tmp", out)
    log("wrote %s (%d bytes, %d records, base %d)" % (out, len(data), len(lv.recs), len(recs)))
    return 0


def depth(par, n):
    d = 0
    while n in par:
        n = par[n]; d += 1
    return d


def main(argv):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    if argv and argv[0] == "--import-types":
        build_import_types()
        return 0
    ap.add_argument("level")
    ap.add_argument("--base")
    ap.add_argument("--xml")
    ap.add_argument("--out")
    ap.add_argument("--dry", action="store_true")
    a = ap.parse_args(argv)
    name = a.level.lower()
    base = a.base or os.path.join(LIVE, "level", name + ".lvl")
    xmlp = a.xml or tile_xml_path(name)
    out = a.out or os.path.join(SANDBOX, "level", name + ".lvl")
    return patch(name, base, xmlp, out, a.dry)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
