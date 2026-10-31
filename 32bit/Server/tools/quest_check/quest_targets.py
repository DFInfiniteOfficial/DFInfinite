"""Quest skill-use targets: which complex quests need an object in the world, which object, where, and whether it is placed.

A USE_SKILL_ON_OBJECT_QUEST sub quest completes when the player hits an object whose resource type is (a descendant of)
the sub quest's TargetedResources/ResourceName with the sub quest's SkillName (s_Use Object, s_Mana Missile, ...); the GL
learns the resource type from the skill hit (dgy SFUseObjectFO r_Quest Target Props branch, SFContainerSkill ->
jis.c -> fiu.a). The target objects (resource tree group r_Quest Target Props, meshes prop/all/quest_targets/*.xml) were
never placed in the shipped levels and no zone file places them, so 61 complex quests (and every quest behind them in a
prerequisite chain) could not be finished. Darkfall Infinite places them as server objects from
xml-files/zones/dynamic_objects_questtargets.xml (dfhost QuestTargets, notes/quest_chains_impl.md section 8).

This script lists every such sub quest with its target, the "Target Use Skill" marker positions, the resource / mesh
checks and the placement state, and counts the complex quests that are blocked (directly or through a prerequisite).

Usage:  python -X utf8 -I quest_targets.py [dfdata_root] [--json out.json] [--quiet]
Exit 0 when no complex quest of the index is blocked by a missing target.
"""
import json
import os
import re
import sys
import xml.etree.ElementTree as ET

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = str(dfi.GAME32 / "data" / "dev" / "dfdata")
PLACEMENT = os.path.join("xml-files", "zones", "dynamic_objects_questtargets.xml")
# Targets the shipped level files already place (found with dfhost.quests.QuestTargetPlan -scan; make_quest_targets.py
# does not copy them). The client has them with their resource type, the original design.
STATIC = {
    "r_m25 shelf for necromancy book": "m25.lvl type 72385 at (-3587.5, 297.1, -8961.2) = the m25_the_book_hunt marker; the "
                                       "only placement of that id (quest_targets ids are 72xxx), so it is m25_shelf_for_necromancy_book",
    "r_v17 human statue": "v17.lvl type 72412 (prop/all/quest_targets/v17_human_statue.xml) at (5491.5, 314.1, -232.1); "
                          "u15_use_skill_in_v17 has no marker",
}


def text(el, tag, default=""):
    x = el.find(tag)
    return (x.text or "").strip() if x is not None and x.text else default


def ints(el, tag):
    x = el.find(tag)
    return [int(i.text) for i in x.findall("int")] if x is not None else []


def load_tree(root):
    """resource name (lower) -> dict(name, value, parents [names], mesh)"""
    tree = ET.parse(os.path.join(root, "xml-files", "gamelogicinfo", "resourcetree.xml")).getroot()
    res = {}

    def walk(item, parents):
        n = item.find("SFName/SFString")
        if n is None:
            for ch in item.findall("SFListItem"):
                walk(ch, parents)
            return
        name = n.get("Value").strip()
        v = item.find("SFValue/SFInteger")
        m = item.find("SFMeshFileName/SFString")
        res[name.lower()] = dict(name=name, value=int(v.get("Value")) if v is not None else -1, parents=list(parents),
                                 mesh=(m.get("Value") if m is not None else "NULL"))
        for ch in item.findall("SFListItem"):
            walk(ch, parents + [name])
    for ch in tree.findall("SFListItem"):
        walk(ch, [])
    return res


def mesh_of(root, rel):
    """the .sfm file named by an object description (xml/<rel>), or None"""
    p = os.path.join(root, "xml", rel.replace("//", "/").replace("/", os.sep))
    if not os.path.exists(p):
        return None, "description missing: xml/" + rel.replace("//", "/")
    s = open(p, encoding="utf-8", errors="replace").read()
    m = re.search(r"<Normal>\s*<SFBool[^>]*>\s*<SFString Value=\"([^\"]+)\"", s)
    if not m:
        return None, "no Normal mesh in xml/" + rel
    sfm = m.group(1)
    rt = re.search(r"<ResourceType Value=\"([^\"]*)\"", s)
    return sfm, (rt.group(1) if rt else "")


def load_placed(root):
    """resource name (lower) -> [ (x, y, z, level) ] from the placement file"""
    p = os.path.join(root, PLACEMENT)
    out = {}
    if not os.path.exists(p):
        return out, False
    r = ET.parse(p).getroot()
    for lvl in r.iter("Level"):
        g = lvl.find("Guid/SFInteger")
        lid = g.get("Value") if g is not None else "?"
        for o in lvl.iter("SFLevelObjectQuestTarget"):
            rn = o.find("ResourceName/SFString").get("Value").strip()
            v = o.find("Position/SFVector3")
            d = o.find("DescriptionFilename/SFString")
            out.setdefault(rn.lower(), []).append((float(v.get("X")), float(v.get("Y")), float(v.get("Z")), lid,
                                                   d.get("Value") if d is not None else ""))
    return out, True


def main():
    argv = sys.argv[1:]
    args = [a for i, a in enumerate(argv) if not a.startswith("--") and not (i and argv[i - 1] == "--json")]
    root = args[0] if args else ROOT
    out_json = argv[argv.index("--json") + 1] if "--json" in argv else None
    quiet = "--quiet" in argv
    qdir = os.path.join(root, "xml-files", "server", "quests")
    idx = ET.parse(os.path.join(qdir, "questindex.xml")).getroot()
    cfiles = [c.get("Filename") for c in idx.find("ComplexQuests")]
    sfiles = [s.get("Filename") for s in idx.find("SimpleQuests")]
    tree = load_tree(root)
    placed, have_file = load_placed(root)
    mesh_dir = os.path.join(root, "mesh")
    meshes = {f.lower() for f in os.listdir(mesh_dir)} if os.path.isdir(mesh_dir) else set()

    simple = {}
    for f in sfiles:
        p = os.path.join(qdir, "simple", f)
        if not os.path.exists(p):
            continue
        r = ET.parse(p).getroot()
        if text(r, "Type") != "USE_SKILL_ON_OBJECT_QUEST":
            simple[int(text(r, "ID"))] = None
            continue
        markers = []
        for m in r.iter("spenefett.gamelogic.framework.quest.definition.SFQuestMarkerUtil"):
            pos = m.find("Position")
            markers.append(dict(caption=text(m, "Caption"), icon=text(m, "MarkerIconType"),
                                x=float(text(pos, "x", "0")), y=float(text(pos, "y", "0")), z=float(text(pos, "z", "0"))))
        targets = [(text(t, "ResourceName"), int(text(t, "Amount", "1") or 1)) for t in r.iter("SFResourceAndQuantity")]
        simple[int(text(r, "ID"))] = dict(file=f, id=int(text(r, "ID")), skill=text(r, "SkillName"), tile=text(r, "TileLocation"),
                                          targets=targets, markers=markers, endnpc=text(r, "QuestEndNpcName"),
                                          linked=text(r, "LinkedSpawnpoints") == "true",
                                          start=text(r, "QuestStartText"), diary=text(r, "QuestDiaryText"))
    cq = {}
    for f in cfiles:
        p = os.path.join(qdir, "complex", f)
        if not os.path.exists(p):
            continue
        r = ET.parse(p).getroot()
        cq[int(text(r, "ID"))] = dict(file=f, id=int(text(r, "ID")), name=text(r, "Name"), subs=ints(r, "SubQuestIDs"),
                                      prereq=ints(r, "SolvedQuestsRequirement"), tile=text(r, "TileLocation"))

    # monsters some spawnpoint spawns (creature targets)
    spawned = set()
    sdir = os.path.join(root, "xml-files", "object", "spawnpoint")
    for f in os.listdir(sdir):
        if f.endswith(".xml"):
            for m in re.finditer(r'<SFResourceName>\s*<SFString Value="([^"]*)"', open(os.path.join(sdir, f), encoding="utf-8").read()):
                spawned.add(m.group(1).strip().lower())
    # per use-skill sub quest: the target and why it is (not) available
    steps, notes = {}, {}
    for sid, s in simple.items():
        if not s:
            continue
        probs = []
        for name, amount in s["targets"]:
            r = tree.get(name.lower())
            if r is None:
                probs.append("target resource '%s' not in the resource tree" % name)
                continue
            if "r_Quest Target Props" not in r["parents"]:
                # a creature group (r_Goblins: "cast Mana Missile at a goblin"): needs a spawned descendant, not an object
                kinds = {k for k, v in tree.items() if k == name.lower() or name in v["parents"]}
                if not kinds & spawned:
                    probs.append("creature target '%s': no spawnpoint spawns one" % name)
                else:
                    notes.setdefault(sid, []).append("creature target %s (spawned)" % name)
                continue
            if name.lower() in STATIC:
                notes.setdefault(sid, []).append("static level object: " + STATIC[name.lower()])
                continue
            # any placed object of this resource or of a descendant counts (the GL uses isDescendant)
            got = [k for k in placed if k == name.lower() or name in tree.get(k, {}).get("parents", [])]
            if not got:
                probs.append("target '%s' not placed" % name)
                continue
            for k in got:
                for (_x, _y, _z, _lid, desc) in placed[k]:
                    sfm, info = mesh_of(root, desc)
                    if sfm is None:
                        probs.append("target '%s': %s" % (name, info))
                    elif meshes and sfm.lower() not in meshes:
                        probs.append("target '%s': mesh %s not in dfdata/mesh" % (name, sfm))
        steps[sid] = probs

    blocked_direct = {}
    for q in cq.values():
        why = []
        for s in q["subs"]:
            if s in steps and steps[s]:
                why += ["sub %d %s: %s" % (s, simple[s]["file"], p) for p in steps[s]]
        if why:
            blocked_direct[q["id"]] = why
    memo, stack = {}, set()

    def blocked(qid):
        if qid in memo:
            return memo[qid]
        if qid not in cq or qid in stack:
            return None
        stack.add(qid)
        res = "self" if qid in blocked_direct else None
        if res is None:
            for p in cq[qid]["prereq"]:
                if blocked(p):
                    res = "prereq %d" % p
                    break
        stack.discard(qid)
        memo[qid] = res
        return res

    all_blocked = {q: blocked(q) for q in cq if blocked(q)}
    with_step = [q for q in cq.values() if any(s in steps for s in q["subs"])]
    targets = sorted({n for s in simple.values() if s for n, _ in s["targets"]})
    print("complex quests: %d; with a use-skill step: %d; use-skill sub quests: %d; distinct targets: %d; placement file: %s"
          % (len(cq), len(with_step), len(steps), len(targets), "yes" if have_file else "no"))
    print("placed target objects: %d for %d resources" % (sum(len(v) for v in placed.values()), len(placed)))
    print("blocked complex quests: %d directly, %d including the prerequisite chains" % (len(blocked_direct), len(all_blocked)))
    kinds = {}
    for sid in steps:
        for n in notes.get(sid, []):
            kinds[n.split(":")[0].split(" (")[0]] = kinds.get(n.split(":")[0].split(" (")[0], 0) + 1
    if kinds:
        print("use-skill steps not needing a placed object: " + ", ".join("%s %d" % kv for kv in sorted(kinds.items())))
    if not quiet:
        for qid in sorted(blocked_direct):
            print("  %-48s %s" % (cq[qid]["file"], "; ".join(blocked_direct[qid])))
    if out_json:
        json.dump(dict(steps={str(k): dict(simple[k], problems=v) for k, v in steps.items()},
                       complex={str(k): v for k, v in cq.items()},
                       blocked_direct={str(k): v for k, v in blocked_direct.items()},
                       blocked={str(k): v for k, v in all_blocked.items()}), open(out_json, "w"), indent=1)
    print("\nRESULT: %d complex quests blocked by a missing skill-use target" % len(all_blocked))
    return 1 if all_blocked else 0


if __name__ == "__main__":
    sys.exit(main())
