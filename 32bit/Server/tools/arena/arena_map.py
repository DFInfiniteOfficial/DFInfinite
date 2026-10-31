r"""Darkfall Infinite - the ARENA MAP ("The Black Ring"): level x27 of the arena server and its clients (2026-10-24).

    python -I 32bit\Server\tools\arena\arena_map.py build     -> data\arena_map\ (x27.lvl, fires block, report)
    python -I 32bit\Server\tools\arena\arena_map.py verify    the checks of build (layout, tree, types, boxes)
    python -I 32bit\Server\tools\arena\arena_map.py check     layout-free checks of the current arena x27
    python -I 32bit\Server\tools\arena\arena_map.py layout    print the placements (nothing written)
    python -I 32bit\Server\tools\arena\arena_map.py from-worldbuilder [--dry]
        the owner's worldbuilder edit of x27 (sandbox data\wb: built_tiles\x27\x27_lvl.xml after File > Save Worlddata) patched
        onto the ARENA x27 (data\arena_map\level\x27.lvl - never the main game's island x27; never wb_sandbox publish), verified
        (check + the server's LvlCompare); then run build_arena_data.py. Afterwards `build` refuses (it would replace the edits
        with the script layout) unless --force.

What it writes (data\dev and data\wb are never written; the map lab is never read):
  data\arena_map\level\x27.lvl                           the arena tile x27 (LevelID 955)
  data\arena_map\blocks\dynamic_objects_effects.955.xml  the arena's fires (one <Level> block for level 955)
  data\arena_map\arena_map.json                          heights, platform bounds, every record, what was dropped

How x27 is made:
  1. BASE = Source\tools\arena\x27\x27.lab.lvl, a COPY of the map lab's level\x27.lvl (2026-10-24, owner's decision). Audited on
     every build: its 2 non-arena records must be byte for byte the main game's shipped sea tile p01 (level\p01.lvl: sea floor
     75077 + water plane 75079 at 214.84) moved to x27 (positions + whole tiles, guids re-keyed to 955) - so the lab x27 is the
     island tile switched to sea and nothing else; its arena records (guid low bits >= 0xA0000) must all be shipped kit pieces.
     (The MAIN x27 is a hilly island tile, terrain 211..281 m over the arena: its 859 records are not in the arena x27.)
  2. The lab arena records that are pieces of the ring we keep (same type, position, yaw as layout()) are kept byte for byte;
     the others (the lab's old platforms, spawn pads, terraces, stairs) are dropped; the new pieces (platforms below) get guids
     955 << 20 | 0xA0000 + n. Type ids from the main data\dfdata.sfai, cross-checked with static_world_types.csv.
  3. The AABB tree is rebuilt over all leaves (median split on the longest axis, pairs allocated depth first, as the shipped
     files); leaf box = tight rotated render-mesh bounds + 0.2 m; header centre / radius = root box centre / half diagonal.

The spectator / team platforms follow the owner's 2026-10-24 layout (THE PLACES TO TWEAK below: Lobby south, Red west, Blue
east, tops 14 m over the ring floor). The lab's spawn pads, pad portals, terraces and stairs are not built: the platforms stand
where the pads were, and the x27-only arena world has no Heart of Eanna to walk to. Standard library + wb_lvlpatch.py.
"""
import bz2
import collections
import hashlib
import json
import math
import os
import re
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = str(dfi.GAME32)   # game install root (data)
sys.path.insert(0, str(dfi.SERVER_TOOLS32))
import wb_lvlpatch as wl  # noqa: E402  (class Lvl, rotation, union: the main repo's level model)

MAIN = os.path.join(ROOT, "data", "dev", "dfdata")
SFAI = os.path.join(ROOT, "data", "dfdata.sfai")
TYPES_CSV = os.path.join(str(dfi.DFHOST), "gen", "static_world_types.csv")
OUT = os.path.join(ROOT, "data", "arena_map")
LAB_COPY = os.path.join(HERE, "x27", "x27.lab.lvl")   # a COPY of the map lab's client\data\dev\dfdata\level\x27.lvl (2026-10-24)

TILE, LEVEL_ID = "x27", 955          # x 7168..8192, z -11264..-10240
SEA_TILE, SEA_LEVEL_ID = "p01", 115   # the shipped pure sea tile (zones.xml full_agon: p01.lvl LevelID 115)
GUID_LOW = 0xA0000                    # our guids: LEVEL_ID << 20 | GUID_LOW + n
PAD = 0.2

# ============================================================================== THE PLACES TO TWEAK
CX, CZ = 7680.0, -10752.0            # arena centre = tile centre (world x, z)
YF = 222.0                           # ring floor (sea level 214.84)
WALL_TOP = YF + 6.0                  # ring wall top (the wall panels stand 6 m over the floor)
PLATFORM_TOP = YF + 14.0             # 236.0: the three platforms, 14 m over the floor, 8 m over the wall top
RAIL = 1.3                           # railing height over the platform top
# platforms: name -> (x0, x1, z0, z1) in arena-local metres (x east, z north); sizes in whole 20 m cubes.
# Faces are kept off the ring slab's block faces (x +-40 / 0, z +-40 / 0) where they would be visible (no z-fighting).
PLATFORMS = {
    "lobby": (-30.0, 30.0, -90.0, -50.0),   # SOUTH, 60 x 40 m, front edge 2.25 m behind the ring wall's south joint column
    "red": (-90.0, -50.0, -20.0, 20.0),     # WEST, 40 x 40 m, outside the west gate
    "blue": (50.0, 90.0, -20.0, 20.0),      # EAST, 40 x 40 m, outside the east gate
}
PLATFORM_LAYERS = 2                  # 20 m cubes stacked under each platform (tops at PLATFORM_TOP, PLATFORM_TOP - 20 ...)
# ==============================================================================

KIT = "building/other/cubic black marble/cubic_black_marble_%s.xml"
D = {
    "block": KIT % "base_004",       # 40 x 5 x 40, origin at the bottom
    "cube": KIT % "bigcube_002",     # 20 x 20 x 20, origin at the bottom
    "wall": KIT % "wall_003",        # 5 x 10 x 1
    "col10": KIT % "column_002",     # 2 x 10 x 2
    "col15": KIT % "column_004",     # 3 x 15 x 3
    "disc": KIT % "disc_002",        # 16 m disc, 2 high
    "post": KIT % "sizec_002",       # 4 x 8 x 4
    "brazier": "prop/all/coast props/all_coast_brazier_tall_01.xml",   # fire se_fire01 at +3.03 (as 99 shipped ones)
    "bowl": "prop/dwarf/dwarf_brazier_floor002.xml",                    # fire se_fire01 at +1.9 (as 184 shipped ones)
}
FIRE = {"brazier": 3.03, "bowl": 1.9}
R_RING = 47.75


def layout():
    """[(key, local x, world y, local z, yaw)] - x east, z north, relative to the arena centre."""
    P = []

    def add(k, x, y, z, ry=0.0):
        P.append((k, x, y, z, ry))
    # ring slab: a plus-shaped 160 m slab of 40 m marble blocks, two layers (the lower one reaches 2.8 m under water)
    for gx in (-60, -20, 20, 60):
        for gz in (-60, -20, 20, 60):
            if abs(gx) == 60 and abs(gz) == 60:
                continue
            add("block", gx, YF - 5, gz)
            add("block", gx, YF - 10, gz)
    # ring wall: 60 slots of 5 m panels on a 47.75 m radius, 10 m gates east and west
    for i in range(60):
        th = math.radians(3 + 6 * i)
        if round(3 + 6 * i) in (3, 357, 177, 183):
            continue
        add("wall", R_RING * math.cos(th), WALL_TOP - 10, R_RING * math.sin(th), -(th + math.pi / 2))
    # gate pylons with fire bowls, and a 10 m column on every 30 degree joint
    for deg in (6, -6, 174, 186):
        th = math.radians(deg)
        add("col15", R_RING * math.cos(th), YF, R_RING * math.sin(th))
        add("bowl", R_RING * math.cos(th), YF + 15, R_RING * math.sin(th))
    for k in (1, 2, 3, 4, 5, 7, 8, 9, 10, 11):
        th = math.radians(30 * k)
        add("col10", R_RING * math.cos(th), YF, R_RING * math.sin(th))
    # centre: a low dais (0.5 m step) with four 15 m pillars
    add("disc", 0, YF - 1.5, 0)
    for j in range(4):
        th = math.radians(45 + 90 * j)
        add("col15", 5.5 * math.cos(th), YF + 0.5, 5.5 * math.sin(th))
    # cover: four 8 m blocks (diamond) on the axes, eight chest-high wall panels on the diagonals
    for j in range(4):
        th = math.radians(90 * j)
        add("post", 22 * math.cos(th), YF, 22 * math.sin(th), math.pi / 4)
    for j in range(8):
        th = math.radians(22.5 + 45 * j)
        add("wall", 33 * math.cos(th), YF - 8.2, 33 * math.sin(th), -(th + math.pi / 2))
    # platforms: 20 m cubes (tops at PLATFORM_TOP), a railing of 5 m wall panels 0.5 m inside every edge (top RAIL over the
    # platform, no gaps; the panels reach 8.7 m down the cube faces), a burning tall brazier in every corner
    for name, (x0, x1, z0, z1) in PLATFORMS.items():
        nx, nz = int(round((x1 - x0) / 20)), int(round((z1 - z0) / 20))
        assert abs(nx * 20 - (x1 - x0)) < 1e-6 and abs(nz * 20 - (z1 - z0)) < 1e-6, name
        for i in range(nx):
            for j in range(nz):
                for k in range(PLATFORM_LAYERS):
                    add("cube", x0 + 10 + 20 * i, PLATFORM_TOP - 20 * (k + 1), z0 + 10 + 20 * j)
        yw = PLATFORM_TOP + RAIL - 10.0
        for i in range(int(round((x1 - x0) / 5))):
            t = x0 + 2.5 + 5 * i
            add("wall", t, yw, z0 + 0.5, 0.0)
            add("wall", t, yw, z1 - 0.5, 0.0)
        for i in range(int(round((z1 - z0) / 5))):
            t = z0 + 2.5 + 5 * i
            add("wall", x0 + 0.5, yw, t, math.pi / 2)
            add("wall", x1 - 0.5, yw, t, math.pi / 2)
        for bx, bz in ((x0 + 2.5, z0 + 2.5), (x0 + 2.5, z1 - 2.5), (x1 - 2.5, z0 + 2.5), (x1 - 2.5, z1 - 2.5)):
            add("brazier", bx, PLATFORM_TOP, bz)
    return P


def fires(P):
    return [("se_fire01", CX + x, y + FIRE[k], CZ + z) for k, x, y, z, ry in P if k in FIRE]


def platform_world():
    """platform bounds in world coordinates (for the server's arena_mode.properties)"""
    return {n: {"x": [CX + x0, CX + x1], "z": [CZ + z0, CZ + z1], "top": PLATFORM_TOP,
                "centre": [CX + (x0 + x1) / 2, PLATFORM_TOP, CZ + (z0 + z1) / 2]}
            for n, (x0, x1, z0, z1) in PLATFORMS.items()}

# ============================================================================== data readers (main data only)


class Sfai:
    """data\\dfdata.sfai: header 'SFAI' + 7 u32 (archives, id count, id off, id size, records, rec off, rec size); sections
    'SFZM' + bzip2 without 'BZh9'; record = 160-byte lower-case name + 7 u32 (id, ...); id section = record index per id."""

    def __init__(self, data):
        (magic, _, idcount, idoff, idsize, self.nrec, recoff, recsize) = struct.unpack_from("<4s7I", data, 0)
        if magic != b"SFAI":
            raise ValueError("not an SFAI file")
        self.records = bz2.decompress(b"BZh9" + data[recoff + 4:recoff + recsize])
        self.ids = struct.unpack("<%dI" % idcount, bz2.decompress(b"BZh9" + data[idoff + 4:idoff + idsize]))

    def name(self, i):
        return self.records[189 * i:189 * i + 160].split(b"\0")[0].decode("latin1")

    def id_of(self, name):
        want = name.lower().encode("latin1")
        for i in range(self.nrec):
            if self.records[189 * i:189 * i + 160].split(b"\0")[0] == want:
                return struct.unpack_from("<I", self.records, 189 * i + 160)[0]
        return None

    def lookup(self, tid):
        if tid >= len(self.ids) or self.ids[tid] == 0xFFFFFFFF:
            return None
        return self.name(self.ids[tid])


def csv_types():
    out = {}
    for line in open(TYPES_CSV, encoding="utf-8", errors="replace"):
        if line.startswith("#"):
            continue
        p = line.split(",")
        if len(p) > 1 and p[0].isdigit():
            out[int(p[0])] = p[1]
    return out


def type_ids(ix):
    out = {}
    csv = csv_types()
    for k, path in D.items():
        tid = ix.id_of("xml/" + path)
        if tid is None:
            raise SystemExit("not in the main archive index: " + path)
        if ix.lookup(tid) != "xml/" + path:
            raise SystemExit("id table does not map %d back to %s" % (tid, path))
        if csv.get(tid) not in (None, path):
            raise SystemExit("static_world_types.csv says %d = %s, not %s" % (tid, csv.get(tid), path))
        out[k] = tid
    return out


_mesh = {}


def mesh_vertices(key):
    """vertex positions of the definition's Normal render mesh (SFME: 9 ints, materials, decl, vertices)"""
    if key not in _mesh:
        xml = open(os.path.join(MAIN, "xml", *D[key].split("/")), errors="replace").read()
        m = re.search(r"<Normal>\s*<SFBool[^>]*/>\s*<SFString Value=\"([^\"]+)\"", xml)
        data = open(os.path.join(MAIN, "mesh", m.group(1)), "rb").read()
        if data[:4] != b"SFME":
            raise SystemExit("not an SFME mesh: " + m.group(1))
        _, nv, ni, ndecl, _, stride, ibits, _, nmat = struct.unpack_from("<9i", data, 4)
        p = 40
        for _ in range(nmat):
            p += 4 + 52 + 20
            n = struct.unpack_from("<i", data, p)[0]
            p += 4 + n
        p += 8 * ndecl
        _mesh[key] = (m.group(1), [struct.unpack_from("<3f", data, p + i * stride) for i in range(nv)])
        if p + nv * stride + ni * (4 if ibits == 32 else 2) != len(data):
            raise SystemExit("mesh layout mismatch: " + m.group(1))
    return _mesh[key]


def leaf_box(key, pos, rot):
    R = wl.rotation(*rot)
    lo, hi = [1e30] * 3, [-1e30] * 3
    for x, y, z in mesh_vertices(key)[1]:
        for i in range(3):
            w = R[i][0] * x + R[i][1] * y + R[i][2] * z + pos[i]
            lo[i] = min(lo[i], w)
            hi[i] = max(hi[i], w)
    return [lo[0] - PAD, lo[1] - PAD, lo[2] - PAD, hi[0] + PAD, hi[1] + PAD, hi[2] + PAD]


def tile_rc(t):
    m = re.match(r"([a-z]+)(\d+)$", t)
    s = m.group(1)
    col = ord(s[0]) - 97 if len(s) == 1 else 26 + ord(s[0]) - 97
    return col, int(m.group(2))


def sea_base():
    """the shipped sea tile p01 moved to x27 (centre + record positions by whole tiles, guids re-keyed)"""
    d = bytearray(open(os.path.join(MAIN, "level", SEA_TILE + ".lvl"), "rb").read())
    c0, r0 = tile_rc(SEA_TILE)
    c1, r1 = tile_rc(TILE)
    dx, dz = (c1 - c0) * 1024.0, -(r1 - r0) * 1024.0
    cx, cy, cz = struct.unpack_from("<3f", d, 8)
    struct.pack_into("<3f", d, 8, cx + dx, cy, cz + dz)
    n = struct.unpack_from("<i", d, 24)[0]

    def rekey(g):
        assert g >> 20 == SEA_LEVEL_ID, (g, SEA_LEVEL_ID)
        return LEVEL_ID << 20 | (g & 0xFFFFF)
    for i in range(n):
        o = 28 + 37 * i
        struct.pack_into("<i", d, o, rekey(struct.unpack_from("<i", d, o)[0]))
        x, y, z = struct.unpack_from("<3f", d, o + 9)
        struct.pack_into("<3f", d, o + 9, x + dx, y, z + dz)
    p = 28 + 37 * n
    n2 = struct.unpack_from("<i", d, p)[0]
    for i in range(n2):
        o = p + 4 + 12 * i
        struct.pack_into("<i", d, o, rekey(struct.unpack_from("<i", d, o)[0]))
    return bytes(d)


def build_level(base, objs):
    """base .lvl + objs [(type id, pos, rot, leaf box)] -> (bytes, added rows). Records / slots appended, tree rebuilt."""
    lv = wl.Lvl(base)
    leaf = lv.leaf_of_slot()
    boxes = {k: lv.world_box(i) for k, i in leaf.items()}
    used = set(wl.Lvl.rec(r)["guid"] for r in lv.recs)
    slot_mid = lv.slots[0][1] if lv.slots else 0
    k = max([s[2] for s in lv.slots] + [len(lv.items) - 1, -1]) + 1
    low = GUID_LOW
    added = []
    for tid, pos, rot, box, raw in objs:
        if raw is not None:
            g = wl.Lvl.rec(raw)["guid"]
            if g in used:
                raise SystemExit("duplicate guid %d" % g)
            used.add(g)
            lv.recs.append(bytearray(raw))
        else:
            while (LEVEL_ID << 20 | low) in used:
                low += 1
            g = LEVEL_ID << 20 | low
            used.add(g)
            lv.recs.append(bytearray(struct.pack("<iiB6fi", g, 0, 0, *pos, *rot, tid)))
        lv.slots.append([g, slot_mid, k])
        boxes[k] = box
        added.append({"guid": g, "type": tid, "pos": [round(v, 4) for v in pos], "yaw": round(rot[1], 5), "slot": k})
        k += 1
    lv.items = [0] * k
    nodes = [None]

    def build(ni, slots):
        bb = [min(boxes[s][0] for s in slots), min(boxes[s][1] for s in slots), min(boxes[s][2] for s in slots),
              max(boxes[s][3] for s in slots), max(boxes[s][4] for s in slots), max(boxes[s][5] for s in slots)]
        if len(slots) == 1:
            nodes[ni] = bb + [slots[0], 1]
            return
        ax = max(range(3), key=lambda a: bb[a + 3] - bb[a])
        slots = sorted(slots, key=lambda s: (boxes[s][ax] + boxes[s][ax + 3], s))
        h = len(slots) // 2
        a = len(nodes)
        nodes.extend([None, None])
        nodes[ni] = bb + [a, 0]
        build(a, slots[:h])
        build(a + 1, slots[h:])
    build(0, sorted(boxes))
    rb = nodes[0][:6]
    lv.cx, lv.cy, lv.cz = (rb[0] + rb[3]) / 2, (rb[1] + rb[4]) / 2, (rb[2] + rb[5]) / 2
    lv.radius = math.sqrt(sum(((rb[i + 3] - rb[i]) / 2) ** 2 for i in range(3)))
    lv.nodes = [[nd[0] - lv.cx, nd[1] - lv.cy, nd[2] - lv.cz, nd[3] - lv.cx, nd[4] - lv.cy, nd[5] - lv.cz, nd[6], nd[7]]
                for nd in nodes]
    return lv.to_bytes(), added


def effects_block(P):
    body = ""
    for name, x, y, z in fires(P):
        body += ("      <SFLevelObjectSpecialEffect>\n        <SFEffectType>\n          <SFString Value=\"%s\" />\n"
                 "        </SFEffectType>\n        <TargetPosition>\n          <SFVector3 X=\"%.3f\" Y=\"%.3f\" Z=\"%.3f\" />\n"
                 "        </TargetPosition>\n      </SFLevelObjectSpecialEffect>\n" % (name, x, y, z))
    return ("  <Level>\n    <Guid>\n      <SFInteger Value=\"%d\" />\n    </Guid>\n    <LevelObjectList>\n%s"
            "    </LevelObjectList>\n  </Level>\n" % (LEVEL_ID, body))


def sha(p):
    return hashlib.sha256(open(p, "rb").read()).hexdigest()

# ============================================================================== commands


def lab_records():
    """the base: the copy of the map lab's x27.lvl (Source/tools/arena/x27/x27.lab.lvl) split into its non-arena records
    (guid low bits < 0xA0000) and its arena records"""
    lab = wl.Lvl(open(LAB_COPY, "rb").read())
    lo = [bytes(r) for r in lab.recs if wl.Lvl.rec(r)["guid"] & 0xFFFFF < GUID_LOW]
    hi = [bytes(r) for r in lab.recs if wl.Lvl.rec(r)["guid"] & 0xFFFFF >= GUID_LOW]
    return lab, lo, hi


def audit(ix, tids, log=print):
    """checks the lab copy: non-arena records = the main game's sea tile p01 moved to x27 (nothing lab-made), arena records
    = shipped kit pieces only. Returns (base records, {layout index: lab record}, dropped lab records)"""
    lab, lo, hi = lab_records()
    sea = wl.Lvl(sea_base())
    if lo != [bytes(r) for r in sea.recs]:
        raise SystemExit("AUDIT: the lab x27's non-arena records are not the main p01 sea records moved to x27")
    log("audit: %d non-arena records = main level/p01.lvl (sea floor 75077 + water plane 75079) moved to x27, byte for byte"
        % len(lo))
    kit = set("xml/" + p for p in D.values()) | {"xml/" + KIT % "stairs_005"}
    odd = [wl.Lvl.rec(r) for r in hi if ix.lookup(wl.Lvl.rec(r)["type"]) not in kit]
    if odd:
        raise SystemExit("AUDIT: lab arena records that are not kit pieces: %s" % odd)
    log("audit: %d arena records, all shipped kit pieces (%s)" % (len(hi), ", ".join(
        "%d %s" % (v, k.rsplit("/", 1)[1][:-4]) for k, v in collections.Counter(ix.lookup(wl.Lvl.rec(r)["type"]) for r in hi).most_common())))
    # which lab arena records are pieces of the ring we keep (same type, position, yaw)
    P = layout()
    keep, used = {}, set()
    for li, (key, x, y, z, ry) in enumerate(P):
        for hj, r in enumerate(hi):
            if hj in used:
                continue
            d = wl.Lvl.rec(r)
            if d["type"] == tids[key] and abs(d["pos"][0] - (CX + x)) < 2e-3 and abs(d["pos"][1] - y) < 2e-3                     and abs(d["pos"][2] - (CZ + z)) < 2e-3 and abs(d["rot"][1] - ry) < 1e-5:
                keep[li] = r
                used.add(hj)
                break
    dropped = [r for hj, r in enumerate(hi) if hj not in used]
    return lo, keep, dropped


def cmd_build():
    if os.path.isfile(WB_MARK) and "--force" not in sys.argv:
        raise SystemExit("data/arena_map/level/x27.lvl carries worldbuilder edits (%s); build would replace them with the "
                         "script layout. Use --force to do that anyway." % WB_MARK)
    ix = Sfai(open(SFAI, "rb").read())
    tids = type_ids(ix)
    P = layout()
    lo, keep, dropped = audit(ix, tids)
    inv = {v: k for k, v in tids.items()}
    # base = the 2 sea records; then every layout piece in layout order: a lab ring record we keep is appended byte for byte
    # (its guid, position, rotation and type as the lab wrote them), a new piece gets a new guid
    objs, rows = [], []
    for li, (key, x, y, z, ry) in enumerate(P):
        if li in keep:
            d = wl.Lvl.rec(keep[li])
            objs.append((d["type"], d["pos"], d["rot"], leaf_box(key, d["pos"], d["rot"]), keep[li]))
        else:
            pos = (CX + x, y, CZ + z)
            rot = (0.0, ry, 0.0)
            objs.append((tids[key], pos, rot, leaf_box(key, pos, rot), None))
        rows.append(li)
    data, added_all = build_level(sea_base(), objs)
    for a_, li in zip(added_all, rows):
        a_["what"] = P[li][0]
        a_["lab"] = li in keep
    added = [a_ for a_ in added_all if not a_["lab"]]
    os.makedirs(os.path.join(OUT, "level", "empty"), exist_ok=True)
    os.makedirs(os.path.join(OUT, "blocks"), exist_ok=True)
    lvl = os.path.join(OUT, "level", TILE + ".lvl")
    open(lvl, "wb").write(data)
    open(os.path.join(OUT, "blocks", "dynamic_objects_effects.955.xml"), "w", newline="\n").write(effects_block(P))
    drop_rows = []
    for r in dropped:
        d = wl.Lvl.rec(r)
        drop_rows.append({"guid": d["guid"], "what": ix.lookup(d["type"]).rsplit("/", 1)[1][:-4],
                          "pos": [round(v, 3) for v in d["pos"]], "yaw": round(d["rot"][1], 5)})
    rep = {"tile": TILE, "level_id": LEVEL_ID, "centre": [CX, YF, CZ], "ring_floor": YF, "wall_top": WALL_TOP,
           "platform_top": PLATFORM_TOP, "platforms": platform_world(), "sea_level": 214.84,
           "base": "Source/tools/arena/x27/x27.lab.lvl (copy of the map lab's level/x27.lvl, sha256 %s)" % sha(LAB_COPY),
           "x27_lvl": lvl, "x27_sha256": sha(lvl), "objects": added_all, "records": len(wl.Lvl(data).recs),
           "kept_lab_ring_records": len(keep), "added": len(added), "added_pieces": dict(collections.Counter(a["what"] for a in added)),
           "dropped_lab_records": len(dropped), "dropped_by_piece": dict(collections.Counter(x["what"] for x in drop_rows)),
           "type_ids": tids, "fires": len(fires(P)), "dropped_objects": drop_rows}
    json.dump(rep, open(os.path.join(OUT, "arena_map.json"), "w"), indent=1)
    print("x27: %s (%d bytes, %d records = 2 sea + %d lab ring records kept + %d new; %d lab records dropped; %d fires)" % (
        lvl, len(data), rep["records"], len(keep), len(added), len(dropped), len(fires(P))))
    print("new pieces:", rep["added_pieces"])
    print("dropped lab pieces:", rep["dropped_by_piece"])
    for n, p in platform_world().items():
        print("platform %-5s x %.0f..%.0f z %.0f..%.0f top %.1f" % (n, p["x"][0], p["x"][1], p["z"][0], p["z"][1], p["top"]))
    return cmd_verify()


def cmd_verify():
    ok = True

    def check(c, msg):
        nonlocal ok
        print(("PASS " if c else "FAIL ") + msg)
        ok &= bool(c)
    ix = Sfai(open(SFAI, "rb").read())
    tids = type_ids(ix)
    rep = json.load(open(os.path.join(OUT, "arena_map.json")))
    lv = wl.Lvl(open(os.path.join(OUT, "level", TILE + ".lvl"), "rb").read())
    base = wl.Lvl(sea_base())
    check(lv.to_bytes() == open(os.path.join(OUT, "level", TILE + ".lvl"), "rb").read() and lv.tail == b"", "x27.lvl re-reads byte for byte")
    check(all(a == b for a, b in zip(base.recs, lv.recs)) and len(base.recs) == 2,
          "the 2 sea records (sea floor 75077 + water plane 75079 of p01, moved to x27) come first, unchanged")
    check([wl.Lvl.rec(r)["type"] for r in base.recs] == [75077, 75079], "sea base = underwater_tile_01 + water plane")
    new = [wl.Lvl.rec(x) for x in lv.recs[2:]]
    check(len(new) == rep["added"] + rep["kept_lab_ring_records"] == len(layout()),
          "%d arena records = the layout (%d lab ring records kept, %d new)" % (len(new), rep["kept_lab_ring_records"], rep["added"]))
    kit = set("xml/" + p for p in D.values())
    check(all(ix.lookup(x["type"]) in kit for x in new), "every added type id resolves (main dfdata.sfai) to a kit definition")
    check(set(x["type"] for x in new) <= set(tids.values()), "type ids: %s" % sorted(set(x["type"] for x in new)))
    check(all(wl.Lvl.rec(r)["guid"] >> 20 == LEVEL_ID for r in lv.recs),
          "every guid carries LevelID %d" % LEVEL_ID)
    check(len(set(wl.Lvl.rec(r)["guid"] for r in lv.recs)) == len(lv.recs), "guids unique")
    check(sorted(s[0] for s in lv.slots) == sorted(wl.Lvl.rec(r)["guid"] for r in lv.recs), "one slot per record")
    seen, stack, fine = [], [0], True
    while stack:
        i = stack.pop()
        nd = lv.nodes[i]
        if nd[7] == 0:
            for c in (nd[6], nd[6] + 1):
                b, cb = lv.world_box(i), lv.world_box(c)
                fine &= all(b[j] <= cb[j] + 1e-3 for j in range(3)) and all(b[j] >= cb[j] - 1e-3 for j in range(3, 6))
                stack.append(c)
        else:
            seen.extend(range(nd[6], nd[6] + nd[7]))
    check(sorted(seen) == sorted(s[2] for s in lv.slots) and fine and len(lv.nodes) == 2 * len(lv.slots) - 1,
          "AABB tree rebuilt: %d nodes over %d leaves, every slot in one leaf, boxes nested" % (len(lv.nodes), len(seen)))
    rb = lv.world_box(0)
    check(abs(lv.cx - (rb[0] + rb[3]) / 2) < 1e-2 and abs(lv.radius - math.sqrt(sum(((rb[i + 3] - rb[i]) / 2) ** 2 for i in range(3)))) < 1e-2,
          "header centre (%.1f, %.1f, %.1f) radius %.1f = root box" % (lv.cx, lv.cy, lv.cz, lv.radius))
    leaf = lv.leaf_of_slot()
    slot = {s[0]: s[2] for s in lv.slots}
    inv = {v: k for k, v in tids.items()}
    worst = 0
    for x in new:
        want = leaf_box(inv[x["type"]], x["pos"], x["rot"])
        got = lv.world_box(leaf[slot[x["guid"]]])
        worst = max(worst, max(abs(a - b) for a, b in zip(want, got)))
    check(worst < 2e-3, "leaf boxes = tight rotated mesh bounds + 0.2 m (max error %.5f m)" % worst)
    boxes = [lv.world_box(leaf[slot[x["guid"]]]) for x in new]
    check(all(7168 <= b_[0] and b_[3] <= 8192 and -11264 <= b_[2] and b_[5] <= -10240 for b_ in boxes),
          "every arena piece (leaf box) lies inside tile x27")
    # nothing of a platform reaches into the ring (wall radius 47.75 + 1 m)
    near = min(math.hypot(max(x0, min(0.0, x1)) if not (x0 <= 0 <= x1) else 0.0, max(z0, min(0.0, z1)) if not (z0 <= 0 <= z1) else 0.0)
               for (x0, x1, z0, z1) in PLATFORMS.values())
    check(near >= R_RING + 1.0, "platforms stay outside the ring wall (closest platform point %.2f m from the centre)" % near)
    check(PLATFORM_TOP - WALL_TOP >= 6.0, "platform top %.1f is %.1f m over the wall top %.1f" % (PLATFORM_TOP, PLATFORM_TOP - WALL_TOP, WALL_TOP))
    blk = open(os.path.join(OUT, "blocks", "dynamic_objects_effects.955.xml")).read()
    import xml.dom.minidom
    try:
        xml.dom.minidom.parseString("<r>" + blk + "</r>")
        wf = True
    except Exception:
        wf = False
    check(wf and blk.count("<SFLevelObjectSpecialEffect>") == rep["fires"], "effects block well-formed, %d fires" % rep["fires"])
    print("VERIFY %s" % ("OK" if ok else "FAILED"))
    return 0 if ok else 1


def verify_level(path, log=print):
    """layout-free checks of an arena x27 (used after worldbuilder edits)"""
    ok = True

    def check(c, msg):
        nonlocal ok
        log(("PASS " if c else "FAIL ") + msg)
        ok &= bool(c)
    ix = Sfai(open(SFAI, "rb").read())
    raw = open(path, "rb").read()
    lv = wl.Lvl(raw)
    sea = wl.Lvl(sea_base())
    check(lv.to_bytes() == raw and lv.tail == b"", "re-reads byte for byte")
    check([bytes(r) for r in lv.recs[:2]] == [bytes(r) for r in sea.recs], "the 2 sea records come first, unchanged")
    recs = [wl.Lvl.rec(r) for r in lv.recs]
    check(all(r["guid"] >> 20 == LEVEL_ID for r in recs), "every guid carries LevelID %d" % LEVEL_ID)
    check(len(set(r["guid"] for r in recs)) == len(recs), "guids unique")
    check(sorted(s[0] for s in lv.slots) == sorted(r["guid"] for r in recs), "one slot per record")
    unres = [r for r in recs[2:] if not (ix.lookup(r["type"]) or "").startswith("xml/")]
    check(not unres, "every type id resolves to a shipped definition in the main dfdata.sfai (%d unresolved)" % len(unres))
    seen, stack, fine = [], [0], True
    while stack:
        i = stack.pop()
        nd = lv.nodes[i]
        if nd[7] == 0:
            for c in (nd[6], nd[6] + 1):
                b, cb = lv.world_box(i), lv.world_box(c)
                fine &= all(b[j] <= cb[j] + 1e-3 for j in range(3)) and all(b[j] >= cb[j] - 1e-3 for j in range(3, 6))
                stack.append(c)
        else:
            seen.extend(range(nd[6], nd[6] + nd[7]))
    check(sorted(seen) == sorted(s[2] for s in lv.slots) and fine, "AABB tree: every slot in one leaf, boxes nested")
    xs = [r["pos"] for r in recs[2:]]
    check(all(7168 <= p[0] <= 8192 and -11264 <= p[2] <= -10240 for p in xs), "every placed object inside tile x27")
    defs = collections.Counter((ix.lookup(r["type"]) or "?").rsplit("/", 1)[-1] for r in recs[2:])
    log("objects: %d (%s)" % (len(recs) - 2, ", ".join("%d %s" % (v, k[:-4]) for k, v in defs.most_common())))
    return ok


WB_MARK = os.path.join(OUT, "WORLDBUILDER_EDITED.txt")


def cmd_from_worldbuilder():
    """the owner's worldbuilder edit of x27 -> the ARENA x27 (never the main game's level):
    base = data/arena_map/level/x27.lvl (the current arena x27), edits = the sandbox's built_tiles/x27/x27_lvl.xml
    (File > Save Worlddata), patched in place by Source/tools/wb_lvlpatch.py (moved / rotated / added objects; deletions and
    dynamic objects are reported, not applied). The previous arena x27 is kept as x27.lvl.before-wb-<stamp>."""
    import shutil
    import subprocess
    import time
    dry = "--dry" in sys.argv
    lvl = os.path.join(OUT, "level", TILE + ".lvl")
    xml_path = wl.tile_xml_path(TILE)
    if not os.path.isfile(lvl):
        raise SystemExit("no arena x27 yet: run arena_map.py build first")
    print("base : %s\nedits: %s" % (lvl, xml_path))
    stamp = time.strftime("%Y-%m-%d-%H%M%S")
    tmp = os.path.join(OUT, "level", TILE + ".wb_%s.lvl" % stamp)
    r = wl.patch(TILE, lvl, xml_path, tmp, dry)
    if dry or r:
        return r
    if open(tmp, "rb").read() == open(lvl, "rb").read():
        os.remove(tmp)
        print("no edits: the arena x27 is unchanged")
        return 0
    if not verify_level(tmp):
        print("VERIFY FAILED - the arena x27 was NOT replaced; the patched file is %s" % tmp)
        return 1
    java = os.path.join(dfi.jdk8(), "bin", "java.exe")   # no JDK 8 found: the LvlCompare step is skipped
    cp = os.path.join(str(dfi.SERVER_TOOLS32), "wb_lvlpatch", "classes") + ";" + os.path.join(str(dfi.DFHOST), "classes")
    if os.path.isfile(java):
        out = subprocess.run([java, "-cp", cp, "LvlCompare", lvl, tmp], capture_output=True, text=True,
                             creationflags=0x08000000).stdout
        print("server reader (LvlCompare old -> new): " + (out.strip().splitlines() or ["?"])[-1])
    shutil.copyfile(lvl, lvl + ".before-wb-" + stamp)
    os.replace(tmp, lvl)
    with open(WB_MARK, "a") as f:
        f.write("%s  x27.lvl patched from %s (previous: x27.lvl.before-wb-%s)\n" % (stamp, xml_path, stamp))
    print("arena x27 updated: %s (previous kept as x27.lvl.before-wb-%s)" % (lvl, stamp))
    print("note: the fires (blocks/dynamic_objects_effects.955.xml) come from the layout; a moved brazier keeps its old fire")
    print("next: python -I Source\\tools\\arena\\build_arena_data.py   (rebuilds the arena overlay; never publish x27 into main)")
    return 0


def cmd_layout():
    for row in layout():
        print(row)
    print(json.dumps(platform_world(), indent=1))
    return 0


if __name__ == "__main__":
    c = sys.argv[1] if len(sys.argv) > 1 else ""
    sys.exit({"build": cmd_build, "verify": cmd_verify, "layout": cmd_layout, "from-worldbuilder": cmd_from_worldbuilder,
              "check": lambda: 0 if verify_level(os.path.join(OUT, "level", TILE + ".lvl")) else 1}.get(c, lambda: print(__doc__) or 2)())
