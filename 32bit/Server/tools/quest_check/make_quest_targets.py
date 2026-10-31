"""Writes xml-files/zones/dynamic_objects_questtargets.xml: one server object per quest skill-use target (Darkfall Infinite,
2026-10-23; notes/quest_chains_impl.md section 8). The GameLogic places them at start (DfQuestTargets).

For every USE_SKILL_ON_OBJECT sub quest of the quest index whose target is an object (resource tree group
r_Quest Target Props), the object goes to each of the sub quest's "Target Use Skill" map markers (the designers' own
target positions), standing on the walkable surface at (x, z) nearest to the marker's height: terrain or a placed level
object (cave floor, house floor, ruin) - from dfhost.quests.QuestTargetPlan, i.e. the ground data the server's own
StaticWorld / TerrainHeight use. The mesh is the client description the resource tree names (SFMeshFileName), or the
xml/prop/all/quest_targets/*.xml whose GameInfo ResourceType is the target when the tree has none.

Not placed (listed in the report):
  * targets that the shipped level files already hold at the marker (STATIC below; the client has them with their
    resource type, the original design);
  * creature targets (r_Goblins ...: "cast Mana Missile at a goblin" - spawned monsters, not objects);
  * targets without any marker and without a static placement.

Usage: python -X utf8 -I make_quest_targets.py [dfdata_root] [--plan-root data_root_for_the_planner] [--dry-run]
Needs java (JDK 8) and Source/server_host/classes (+ qtarget_scratch/classes when the planner is not installed yet).
"""
import math
import os
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from xml.sax.saxutils import quoteattr

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import quest_targets as qt  # noqa: E402

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
JAVA = os.path.join(dfi.jdk8() or dfi.require("DFI_JDK8"), "bin", "java.exe")
SH = str(dfi.DFHOST)   # the server host (old Source\server_host)
CP = ";".join([SH + r"\qtarget_scratch\classes", SH + r"\classes", str(dfi.GAME32 / "Build" / "All" / "test1048.jar")])

STATIC = qt.STATIC   # targets the shipped levels already place (no server copy)
CREATURE_GROUPS = {"r_goblins", "r_living creatures"}
# Markers that do not mark the object's floor: (resource lower) -> (x, y hint, z, why)
OVERRIDES = {
    "r_r09 shelf": (1382.84, 341.48, 8022.23,
                    "marker (1390.2, 345.3, 8000.1) floats 24 m over the ground (321.3); the only floor near that height is the "
                    "Nithron tower's upper floor (341.5) with a desk collection at (1384.6, 341.5, 8022.2): the shelf stands beside it"),
}
ENTRANCE_RADIUS = 10.0   # a marker this close to a dungeon entrance portal means "inside that dungeon"


def portals(root):
    """entrance portals (targets below y -1000) -> list of (level id, name, x, y, z, first target), and level id -> name"""
    r = ET.parse(os.path.join(root, "xml-files", "zones", "dynamic_objects_portals.xml")).getroot()
    out = []
    for lv in r.iter("Level"):
        lid = lv.find("Guid/SFInteger").get("Value")
        for p in lv.iter("SFLevelObjectPortal"):
            v = p.find("Position/SFVector3")
            ts = [(float(t.get("X")), float(t.get("Y")), float(t.get("Z"))) for t in p.iter("SFVector3") if t is not v]
            ts = [t for t in ts if t[1] < -1000]
            n = p.find("DisplayName/SFString")
            if ts:
                out.append((lid, n.get("Value") if n is not None else "", float(v.get("X")), float(v.get("Y")), float(v.get("Z")), ts[0]))
    return out


def dungeon_spawnpoints(root):
    """level id -> [(x, y, z, description)]"""
    r = ET.parse(os.path.join(root, "xml-files", "zones", "dynamic_objects_spawnpoints.xml")).getroot()
    out = {}
    for lv in r.iter("Level"):
        lid = lv.find("Guid/SFInteger").get("Value")
        for sp in lv.iter("SFLevelObjectSpawnPoint"):
            v = sp.find(".//SFVector3")
            d = sp.find(".//DescriptionFilename/SFString")
            out.setdefault(lid, []).append((float(v.get("X")), float(v.get("Y")), float(v.get("Z")), d.get("Value") if d is not None else ""))
    return out


def level_names(root):
    """level id -> name from zones.xml (e.g. 8541 -> k18_dungeon1)"""
    s = open(os.path.join(root, "xml-files", "zones", "zones.xml"), encoding="utf-8", errors="replace").read()
    out = {}
    for m in re.finditer(r'<Level Filename="([^"]+)\.lvl" LevelID="(\d+)"', s):
        if m.group(2) != "0" and "/" not in m.group(1):
            out[m.group(2)] = m.group(1).lower()
    return out


def norm(p):
    return re.sub(r"/+", "/", p.replace("\\", "/"))


def descriptions(root):
    """resource name (lower) -> description path under xml/ (quest_targets folder, by GameInfo ResourceType)"""
    out = {}
    base = os.path.join(root, "xml", "prop", "all", "quest_targets")
    for dp, _, files in os.walk(base):
        for f in files:
            if not f.lower().endswith(".xml"):
                continue
            s = open(os.path.join(dp, f), encoding="utf-8", errors="replace").read()
            m = re.search(r'<ResourceType Value="([^"]*)"', s)
            if m and m.group(1).strip():
                rel = norm(os.path.relpath(os.path.join(dp, f), os.path.join(root, "xml")))
                out.setdefault(m.group(1).strip().lower(), rel)
    return out


def display(name):
    n = re.sub(r"^r_", "", name).strip()
    n = re.sub(r"^[a-z]_?[a-z]?\d\d\s+", "", n, flags=re.I)     # tile prefix: "f16 ", "r_o25 ", "U22 "
    return " ".join(w if w.lower() in ("of", "for", "the", "n") and i else w.capitalize() for i, w in enumerate(n.split()))


def main():
    argv = sys.argv[1:]
    args = [a for i, a in enumerate(argv) if not a.startswith("--") and not (i and argv[i - 1] == "--plan-root")]
    root = args[0] if args else qt.ROOT
    plan_root = argv[argv.index("--plan-root") + 1] if "--plan-root" in argv else root
    dry = "--dry-run" in argv
    tree = qt.load_tree(root)
    desc_by_res = descriptions(root)
    qdir = os.path.join(root, "xml-files", "server", "quests")
    idx = ET.parse(os.path.join(qdir, "questindex.xml")).getroot()
    cfiles = [c.get("Filename") for c in idx.find("ComplexQuests")]
    used = set()
    for f in cfiles:
        r = ET.parse(os.path.join(qdir, "complex", f)).getroot()
        used.update(qt.ints(r, "SubQuestIDs"))

    targets = {}      # resource lower -> dict(name, desc, quests[], markers[])
    report = []
    for f in sorted(os.listdir(os.path.join(qdir, "simple"))):
        if not f.endswith(".xml"):
            continue
        r = ET.parse(os.path.join(qdir, "simple", f)).getroot()
        if qt.text(r, "Type") != "USE_SKILL_ON_OBJECT_QUEST" or int(qt.text(r, "ID")) not in used:
            continue
        for t in r.iter("SFResourceAndQuantity"):
            name = qt.text(t, "ResourceName")
            res = tree.get(name.lower())
            if res is None:
                report.append("UNKNOWN  %s: target %s not in the resource tree" % (f, name))
                continue
            if name.lower() in CREATURE_GROUPS or "r_Quest Target Props" not in res["parents"]:
                report.append("CREATURE %s: target %s (%s) is not an object" % (f, name, "/".join(res["parents"][-2:])))
                continue
            e = targets.setdefault(name.lower(), dict(name=res["name"], quests=[], markers=[], skill=set()))
            e["quests"].append(f)
            e["skill"].add(qt.text(r, "SkillName"))
            for m in r.iter("spenefett.gamelogic.framework.quest.definition.SFQuestMarkerUtil"):
                if "Skill" not in qt.text(m, "MarkerIconType"):
                    continue
                p = m.find("Position")
                e["markers"].append((qt.text(m, "Caption"), float(qt.text(p, "x", "0")), float(qt.text(p, "y", "0")), float(qt.text(p, "z", "0"))))

    # mesh descriptions: the tree's SFMeshFileName, else the client description with that GameInfo ResourceType, else
    # a client description with the same mesh as the server's own xml-files/object/questtarget/ description
    mesh_desc = {}
    for dp, _, files in os.walk(os.path.join(root, "xml", "prop", "all", "quest_targets")):
        for f in files:
            if f.lower().endswith(".xml"):
                m = re.search(r'<Normal>\s*<SFBool[^>]*>\s*<SFString Value="([^"]+)"', open(os.path.join(dp, f), encoding="utf-8", errors="replace").read())
                if m:
                    mesh_desc.setdefault(m.group(1).lower(), []).append(norm(os.path.relpath(os.path.join(dp, f), os.path.join(root, "xml"))))
    server_mesh = {}
    sdir = os.path.join(root, "xml-files", "object", "questtarget")
    for f in os.listdir(sdir) if os.path.isdir(sdir) else []:
        s = open(os.path.join(sdir, f), encoding="utf-8", errors="replace").read()
        rt = re.search(r'<ResourceType Value="([^"]*)"', s)
        m = re.search(r'<Normal>\s*<SFBool[^>]*>\s*<SFString Value="([^"]+)"', s)
        if rt and m:
            server_mesh[rt.group(1).strip().lower()] = m.group(1).lower()
    for k, e in targets.items():
        mesh = tree[k]["mesh"]
        d, how = None, ""
        if mesh and mesh != "NULL" and os.path.exists(os.path.join(root, "xml", norm(mesh))):
            d, how = norm(mesh), "tree"
        if d is None and k in desc_by_res:
            d, how = desc_by_res[k], "client description with this ResourceType"
        if d is None and server_mesh.get(k) in mesh_desc:
            # same mesh; prefer a description of the same tile (x11_chest_amber_lyre.xml for r_x11 chest for amber harp)
            tile = re.sub(r"^r_", "", k).split(" ")[0][:3]
            cands = sorted(mesh_desc[server_mesh[k]], key=lambda c: (not c.split("/")[-1].lower().startswith(tile), c))
            d, how = cands[0], "client description %s has the mesh of xml-files/object/questtarget's (%s)" % (cands[0], server_mesh[k])
        e["desc"], e["desc_how"] = d, how

    # where each object goes: the markers; a marker on a dungeon entrance -> inside that dungeon (the spawnpoint farthest
    # from the arrival point = the dungeon's far end, on its floor); OVERRIDES for markers that do not mark a floor
    ports = portals(root)
    sps = dungeon_spawnpoints(root)
    names = level_names(root)
    for k, e in targets.items():
        spots = []
        if k in OVERRIDES:
            x, y, z, why = OVERRIDES[k]
            spots.append(dict(cap="override", x=x, y=y, z=z, level="", note=why))
        else:
            for cap, x, y, z in e["markers"]:
                near = [p for p in ports if math.hypot(p[2] - x, p[4] - z) < ENTRANCE_RADIUS]
                if near:
                    lid, pname, px, py, pz, arrive = near[0]
                    dl = [lv for lv in sps if any(math.dist(arrive, sp[:3]) < 400 for sp in sps[lv])]
                    far = sorted(((math.dist(arrive, sp[:3]), lv, sp) for lv in dl for sp in sps[lv]), key=lambda t: -t[0])
                    if far:
                        # the three spawnpoints farthest from the arrival point; the first with a floor beside it wins
                        alts = []
                        for d, lv, sp in far[:3]:
                            lname = names.get(lv, "")
                            alts.append(dict(cap=cap, x=sp[0], y=sp[1], z=sp[2], level=lname, dungeon=True,
                                             note="marker (%.1f, %.1f, %.1f) is the %s dungeon entrance; placed inside %s at its far end, beside "
                                                  "spawnpoint %s (%.0f m from the arrival point)" % (x, y, z, pname, lname, sp[3], d)))
                        spots.append(dict(alts=alts))
                        continue
                spots.append(dict(cap=cap, x=x, y=y, z=z, level="", note=""))
        e["spots"] = [sp if "alts" not in sp else sp["alts"] for sp in spots]

    # planner: walkable surfaces (dungeon spots: 8 candidates 3-5 m around the spawnpoint, on that dungeon's floors)
    jobs = []
    offs = [(4, 0), (-4, 0), (0, 4), (0, -4), (3, 3), (-3, 3), (3, -3), (-3, -3)]
    for k, e in sorted(targets.items()):
        if k in STATIC or not e["desc"]:
            continue
        for i, spot in enumerate(e["spots"]):
            for a, sp in enumerate(spot if isinstance(spot, list) else [spot]):
                cands = offs if sp.get("dungeon") else [(0, 0)]
                for j, (dx, dz) in enumerate(cands):
                    jobs.append(("%s#%d#%d#%d" % (k, i, a, j), sp["x"] + dx, sp["y"], sp["z"] + dz, sp["level"]))
    tmp = tempfile.mkdtemp(prefix="qtplan")
    tin, tout = os.path.join(tmp, "in.tsv"), os.path.join(tmp, "out.tsv")
    with open(tin, "w", encoding="utf-8") as fh:
        for key, x, y, z, lv in jobs:
            fh.write("%s\t%r\t%r\t%r\t%s\n" % (key, x, y, z, lv))
    rc = subprocess.run([JAVA, "-Xmx6g", "-cp", CP, "dfhost.quests.QuestTargetPlan", "-root", plan_root, tin, tout],
                        capture_output=True, text=True)
    if rc.returncode != 0:
        print(rc.stdout, rc.stderr)
        sys.exit(2)
    surf = {}
    for line in open(tout, encoding="utf-8"):
        f = line.rstrip("\n").split("\t")
        walk = [float(v) for v in f[4].split(";") if v] if len(f) > 4 else []
        surf[f[0]] = dict(level=f[1], ground=float(f[2]), walk=walk)
    pos = {j[0]: j[1:4] for j in jobs}

    levels = {}
    placed = 0
    for k, e in sorted(targets.items()):
        quests = ", ".join(sorted(set(e["quests"])))
        if k in STATIC:
            report.append("STATIC   %-36s %s (%s)" % (e["name"], STATIC[k], quests))
            continue
        if not e["desc"]:
            report.append("NO MESH  %-36s no description under xml/ (%s)" % (e["name"], quests))
            continue
        if not e["spots"]:
            report.append("NO SPOT  %-36s no Target Use Skill marker and no static placement (%s)" % (e["name"], quests))
            continue
        for i, spot in enumerate(e["spots"]):
            # the candidate whose walkable surface is nearest to the spot's height (dungeon: within 3 m of the spawnpoint;
            # alternatives in order, the first that has one wins)
            best, sp = None, None
            for a, alt in enumerate(spot if isinstance(spot, list) else [spot]):
                cand = None
                for key in sorted(kk for kk in surf if kk.startswith("%s#%d#%d#" % (k, i, a))):
                    s = surf[key]
                    if not s["walk"]:
                        continue
                    gy = min(s["walk"], key=lambda v: abs(v - alt["y"])) if alt["y"] else s["ground"]
                    if cand is None or abs(gy - alt["y"]) < abs(cand[1] - alt["y"]):
                        cand = (key, gy, s)
                if cand is not None and not (alt.get("dungeon") and abs(cand[1] - alt["y"]) > 3.0):
                    best, sp = cand, alt
                    break
                sp = alt
            if best is None:
                report.append("NO GROUND %s spot %d (%.1f, %.1f) %s: no floor" % (e["name"], i, sp["x"], sp["z"], sp["level"]))
                continue
            key, gy, s = best
            x, _, z = pos[key]
            lvl = s["level"].split(":")
            lid = lvl[1] if len(lvl) > 1 else "0"
            levels.setdefault((lid, lvl[0]), []).append(dict(name=e["name"], desc=e["desc"], disp=display(e["name"]), x=x, y=gy, z=z,
                                                             cap=sp["cap"], marker_y=sp["y"], quests=quests, skill=", ".join(sorted(e["skill"])),
                                                             note=sp["note"]))
            report.append("PLACED   %-36s %-52s at (%.2f, %.2f, %.2f) spot y %.2f '%s' level %s [%s] %s%s%s"
                          % (e["name"], e["desc"], x, gy, z, sp["y"], sp["cap"], lvl[0], ", ".join(sorted(e["skill"])), quests,
                             (" | " + sp["note"]) if sp["note"] else "", (" | mesh: " + e["desc_how"]) if e["desc_how"] != "tree" else ""))
            placed += 1

    out = ['<?xml version="1.0" encoding="UTF-8" standalone="no"?>',
           '<!-- Darkfall Infinite: quest skill-use target objects, placed by the GameLogic at start (DfQuestTargets).',
           '     Written by Source/tools/quest_check/make_quest_targets.py from the quests\' "Target Use Skill" markers;',
           '     y = the walkable surface (terrain or placed level geometry) nearest to the marker height. Server data only. -->',
           '<SFLevelInfoFile>', '  <VersionInformation Incremental="0" Major="0" Minor="1"/>']
    for (lid, lname), objs in sorted(levels.items(), key=lambda kv: kv[0][1]):
        out += ['  <Level>', '    <Guid>', '      <SFInteger Value="%s"/>' % lid, '    </Guid>', '    <!-- %s -->' % lname,
                '    <LevelObjectList>']
        for o in objs:
            out += ['      <SFLevelObjectQuestTarget>',
                    '        <!-- %s; marker "%s" y %.2f; skill %s%s -->' % (o["quests"], o["cap"].replace("--", "-"), o["marker_y"], o["skill"],
                                                                     ("; " + o["note"].replace("--", "-")) if o["note"] else ""),
                    '        <ResourceName>', '          <SFString Value=%s/>' % quoteattr(o["name"]), '        </ResourceName>',
                    '        <DescriptionFilename>', '          <SFString Value=%s/>' % quoteattr(o["desc"]), '        </DescriptionFilename>',
                    '        <DisplayName>', '          <SFString Value=%s/>' % quoteattr(o["disp"]), '        </DisplayName>',
                    '        <Position>', '          <SFVector3 X="%.3f" Y="%.3f" Z="%.3f"/>' % (o["x"], o["y"], o["z"]), '        </Position>',
                    '        <Rotation>', '          <SFVector3 X="0.0" Y="0.0" Z="0.0"/>', '        </Rotation>',
                    '      </SFLevelObjectQuestTarget>']
        out += ['    </LevelObjectList>', '  </Level>']
    out.append('</SFLevelInfoFile>')
    for l in sorted(report):
        print(l)
    print("\n%d objects for %d target resources (%d static, %d creature/other steps)" % (
        placed, len(targets), sum(1 for k in targets if k in STATIC), sum(1 for l in report if l.startswith("CREATURE"))))
    dst = os.path.join(root, qt.PLACEMENT)
    if dry:
        print("dry run: would write", dst)
        return 0
    with open(dst, "w", encoding="utf-8", newline="\n") as fh:
        fh.write("\n".join(out) + "\n")
    print("wrote", dst)
    return 0


if __name__ == "__main__":
    sys.exit(main())
