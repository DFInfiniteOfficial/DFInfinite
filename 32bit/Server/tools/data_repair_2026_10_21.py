#!/usr/bin/env python3
"""Data repair 2026-10-21 for the Darkfall 1.0 (build 1048) data tree  32bit\\Client\\Game\\data\\dev\\dfdata.

What it does (details and parser citations: docs/DATA_REPAIR_2026-10-21.md):
  tree      : 19 monsters that spawn tables reference but the live resourcetree.xml lost (+ the category node
              r_Flying Snakes) are re-inserted from resourcetree43.xml, rewritten into the live 12-element schema.
  assets    : animation templates for bear_polar and moonbeast_cultist (+ render description for the cultist).
  spawntable: the six 'o17_dungeons1_spawns_18..23' typos in dynamic_objects_spawnpoints.xml -> 'o17_dungeon1_...'.
  navmeshes : the five verified generated meshes for t21/v20 copied from pathgraphs_generated/ into pathgraphs/.
  quests    : questindex.xml restored from 'questindex - копия.xml' (1,537 quests) and the 797 simple quest files
              converted from the pre-1048 marker schema (MarkerCaption/MarkerPosition/MarkerType*) to the
              SFSimpleQuestDefinitionNew schema (QuestDiaryText, Marker/Markers FREE markers).

Rules: nothing is modified in place. A replaced file keeps its original next to it as <name>.orig-2026-10-21,
a new file is only created when it does not exist. Everything written is listed in the manifest
docs/DATA_REPAIR_2026-10-21.manifest.json, which undo_data_repair.py uses to put everything back.

Usage:  python -I data_repair_2026_10_21.py [--dry-run] [--only tree,assets,spawntable,navmeshes,quests]
"""
import json
import os
import re
import shutil
import sys
import xml.etree.ElementTree as ET

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = str(dfi.GAME32 / "data" / "dev" / "dfdata")
DOCS = str(dfi.NOTES / "docs")   # old <root>\docs
TAG = "orig-2026-10-21"
MANIFEST = os.path.join(DOCS, "DATA_REPAIR_2026-10-21.manifest.json")

DRY = "--dry-run" in sys.argv
ONLY = None
for a in sys.argv[1:]:
    if a.startswith("--only"):
        ONLY = set(a.split("=", 1)[1].split(",")) if "=" in a else set(sys.argv[sys.argv.index(a) + 1].split(","))

manifest = {"tag": TAG, "root": ROOT, "replaced": [], "created": []}


def p(rel):
    return os.path.join(ROOT, rel.replace("/", os.sep))


def log(msg):
    print(msg)


def replace_file(rel, data):
    """copy-then-replace: original kept as <rel>.orig-2026-10-21 (refuses to run twice)."""
    full = p(rel)
    orig = full + "." + TAG
    if os.path.exists(orig):
        raise SystemExit("refusing: backup already exists, undo first: " + orig)
    if not os.path.exists(full):
        raise SystemExit("refusing: original does not exist: " + full)
    log("  replace  %s  (original -> %s)" % (rel, os.path.basename(orig)))
    if not DRY:
        shutil.copy2(full, orig)
        with open(full, "wb") as f:
            f.write(data)
    manifest["replaced"].append(rel)


def create_file(rel, data):
    full = p(rel)
    if os.path.exists(full):
        raise SystemExit("refusing: file already exists: " + full)
    log("  create   %s  (%d bytes)" % (rel, len(data)))
    if not DRY:
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "wb") as f:
            f.write(data)
    manifest["created"].append(rel)


def sv(item, tag):
    e = item.find(tag)
    return e[0].get("Value") if e is not None and len(e) else None


# --------------------------------------------------------------------------------------- 1. resource tree
MONSTERS = ["r_flying snake", "r_sandscarab", "r_undead dwarf", "r_iklit", "r_nightscarab", "r_hordegaunt",
            "r_vilegaunt", "r_moonbeast cultist", "r_tombscarab", "r_undead dwarf knight", "r_ork veteran",
            "r_ork acolyte", "r_beastman chieftain", "r_darkweaver", "r_bear polar", "r_ice elemental",
            "r_ice elemental lesser", "r_ice golem", "r_poison adept"]
# r_Flying Snakes (the 1037/43 parent of r_Flying Snake) does not exist in the live tree; its sibling r_Sarnakh moved
# to r_Monsters > r_Grounded Monsters > r_Magical Beasts > r_Sarnakhs, so the category goes under r_Magical Beasts.
PARENT_OVERRIDE = {"r_flying snakes": "r_Magical Beasts"}

NODE_FMT = """{i}<SFListItem>
{i}    <SFName>
{i}        <SFString Value="{name}" />
{i}    </SFName>
{i}    <SFValue>
{i}        <SFInteger Value="{id}" />
{i}    </SFValue>
{i}    <SFChildOrder>
{i}        <SFInteger Value="{order}" />
{i}    </SFChildOrder>
{i}    <SFDescription>
{i}        <SFString Value="{desc}" />
{i}    </SFDescription>
{i}    <SFStackable>
{i}        <SFBool Value="{stackable}" />
{i}    </SFStackable>
{i}    <SFHasResourceFile>
{i}        <SFBool Value="{hasfile}" />
{i}    </SFHasResourceFile>
{i}    <SFActivatableActionName>
{i}        <SFString Value="{action}" />
{i}    </SFActivatableActionName>
{i}    <SFMeshFileName>
{i}        <SFString Value="{mesh}" />
{i}    </SFMeshFileName>
{i}    <SFIconFileName>
{i}        <SFString Value="{icon}" />
{i}    </SFIconFileName>
{i}    <SFTargetingIconFileName>
{i}        <SFString Value="{ticon}" />
{i}    </SFTargetingIconFileName>
{i}    <SFLayerName>
{i}        <SFString Value="{layer}" />
{i}    </SFLayerName>
{i}    <SFBaseCostValue>
{i}        <SFFloat Value="{cost}" />
{i}    </SFBaseCostValue>
{children}{i}</SFListItem>
"""


def load_tree(path):
    root = ET.parse(path).getroot()
    items = {}

    def walk(node, path_):
        for ch in node:
            if ch.tag == "SFListItem":
                n = sv(ch, "SFName")
                items[n.lower()] = (path_, ch)
                walk(ch, path_ + [n])
            else:
                walk(ch, path_)
    walk(root, [])
    return items


def node_text(old, indent, name, nid, order, children=""):
    return NODE_FMT.format(
        i=indent, name=name, id=nid, order=order,
        desc=(sv(old, "SFDescription") or " ").replace('"', "&quot;"),
        stackable=sv(old, "SFStackable") or "FALSE", hasfile=sv(old, "SFHasResourceFile") or "TRUE",
        action=sv(old, "SFActivatableActionName") or "Activatable_Action_None",
        mesh=sv(old, "SFMeshFileName") or "NULL", icon=sv(old, "SFIconFileName") or "gui//resources//doom_01.dds",
        ticon=sv(old, "SFTargetingIconFileName") or "NULL", layer=sv(old, "SFLayerName") or "LAYER_NONE",
        cost=sv(old, "SFBaseCostValue") or "0.0", children=children)


def find_item_span(text, name):
    """(start, end_of_closing_tag_start, indent) of the <SFListItem> whose SFName is `name` (exact case)."""
    m = re.search(r'<SFString Value="%s"\s*/>' % re.escape(name), text)
    if not m:
        raise SystemExit("tree: name not found in raw text: " + name)
    start = text.rfind("<SFListItem>", 0, m.start())
    depth = 0
    pos = start
    tok = re.compile(r"<SFListItem>|</SFListItem>")
    while True:
        mm = tok.search(text, pos)
        if not mm:
            raise SystemExit("tree: unbalanced SFListItem for " + name)
        depth += 1 if mm.group() == "<SFListItem>" else -1
        pos = mm.end()
        if depth == 0:
            close_start = mm.start()
            break
    line_start = text.rfind("\n", 0, start) + 1
    indent = text[line_start:start]
    return start, close_start, indent


def step_tree():
    log("[tree] re-inserting %d monsters + r_Flying Snakes into resourcetree.xml" % len(MONSTERS))
    live_path = p("xml-files/gamelogicinfo/resourcetree.xml")
    live = load_tree(live_path)
    old = load_tree(p("xml-files/gamelogicinfo/resourcetree43.xml"))
    used_ids = {int(sv(ch, "SFValue")) for _, ch in live.values()}
    next_id = max(used_ids) + 1
    text = open(live_path, "r", encoding="utf-8").read()

    def take_id(wanted):
        nonlocal next_id
        if wanted not in used_ids:
            used_ids.add(wanted)
            return wanted
        while next_id in used_ids:
            next_id += 1
        used_ids.add(next_id)
        return next_id

    # group by parent (live name, exact case)
    plan = {}
    for n in MONSTERS:
        if n in live:
            log("  skip %s: already in the live tree" % n)
            continue
        path_, ch = old[n]
        parent43 = path_[-1]
        parent_live = PARENT_OVERRIDE.get(parent43.lower(), parent43)
        plan.setdefault(parent_live, []).append((n, ch))
    orders = {}
    for parent_live, nodes in plan.items():
        key = parent_live.lower()
        if key == "r_flying snakes":
            # nested: category node (from the old tree) with the monster inside, under r_Magical Beasts
            cat_old = old["r_flying snakes"][1]
            host = PARENT_OVERRIDE["r_flying snakes"]
            start, close, indent = find_item_span(text, host)
            sib_orders = [int(sv(c, "SFChildOrder")) for _, c in live.values() if _ and _[-1].lower() == host.lower()]
            order = max(sib_orders + [-1]) + 1
            cat_id = take_id(int(sv(cat_old, "SFValue")))
            kids = ""
            for i, (n, ch) in enumerate(nodes):
                nid = take_id(int(sv(ch, "SFValue")))
                kids += node_text(ch, indent + "        ", sv(ch, "SFName"), nid, i)
                log("  node %-24s id=%-6s order=%-2s parent=%s > %s (new category, id %s, order %s)" %
                    (sv(ch, "SFName"), nid, i, host, sv(cat_old, "SFName"), cat_id, order))
            block = node_text(cat_old, indent + "    ", sv(cat_old, "SFName"), cat_id, order, kids)
            text = text[:close] + block + text[close:]
            continue
        if key not in live:
            raise SystemExit("tree: parent %s is not in the live tree" % parent_live)
        start, close, indent = find_item_span(text, live[key][1].find("SFName")[0].get("Value"))
        sib_orders = [int(sv(c, "SFChildOrder")) for _, c in live.values() if _ and _[-1].lower() == key]
        order = max(sib_orders + [-1]) + 1
        block = ""
        for n, ch in nodes:
            nid = take_id(int(sv(ch, "SFValue")))
            block += node_text(ch, indent + "    ", sv(ch, "SFName"), nid, order)
            log("  node %-24s id=%-6s order=%-2s parent=%s" % (sv(ch, "SFName"), nid, order, parent_live))
            order += 1
        text = text[:close] + block + text[close:]
    # sanity: parse result, check uniqueness
    newroot = ET.fromstring(text)
    names, ids = [], []
    for it in newroot.iter("SFListItem"):
        names.append(sv(it, "SFName").lower())
        ids.append(sv(it, "SFValue"))
    assert len(names) == len(set(names)), "duplicate names after insert"
    assert len(ids) == len(set(ids)), "duplicate ids after insert"
    for n in MONSTERS:
        assert n in names, n
    log("  result: %d items (was %d), max id %d" % (len(names), len(live), max(int(i) for i in ids)))
    replace_file("xml-files/gamelogicinfo/resourcetree.xml", text.encode("utf-8"))


# --------------------------------------------------------------------------------------- 2. assets
def step_assets():
    log("[assets] animation templates bear_polar.xml, moonbeast_cultist.xml (+ render description)")
    bb = open(p("xml-files/object/animation/bear_brown.xml"), "r", encoding="utf-8").read()
    assert "animations/bear_brown.xml" in bb and "bears_states.xml" in bb
    bp = bb.replace("animations/bear_brown.xml", "animations/bear_polar.xml").replace("bears_states.xml", "bear_polar_states.xml")
    create_file("xml-files/object/animation/bear_polar.xml", bp.encode("utf-8"))
    sh = open(p("xml-files/object/animation/moonbeast_shaman.xml"), "r", encoding="utf-8").read()
    assert "animations/moonbeast_shaman.xml" in sh
    # the cultist has no state file or dynhit config of its own: keep the shaman's (same skeleton, moonbeasts.sfas)
    mc = sh.replace("animations/moonbeast_shaman.xml", "animations/moonbeast_cultist.xml")
    create_file("xml-files/object/animation/moonbeast_cultist.xml", mc.encode("utf-8"))
    rd = open(p("xml/animations/moonbeast_shaman.xml"), "r", encoding="utf-8").read()
    rd2 = (rd.replace('ResourceType Value="r_moonbeast shaman"', 'ResourceType Value="r_moonbeast cultist"')
             .replace("moonbeast_shaman.sfam", "moonbeast_cultist.sfam")
             .replace("moonbeast_shaman.static.", "moonbeast_cultist.static.")
             .replace("moonbeast_shaman.dynamic.", "moonbeast_cultist.dynamic."))
    for must in ("mesh/sfa/moonbeast_cultist.sfam",
                 "collision/partial/moonbeast_cultist.static.sfspherecollectioncollisionscheme.sfc",
                 "collision/partial/moonbeast_cultist.dynamic.sfspherecollectioncollisionscheme.sfc",
                 "xml/animations/moonbeast_shaman_dynhit_config.xml"):
        assert os.path.exists(p(must)), must
    create_file("xml/animations/moonbeast_cultist.xml", rd2.encode("utf-8"))


# --------------------------------------------------------------------------------------- 3. spawn table typo
def step_spawntable():
    log("[spawntable] o17_dungeons1_spawns_18..23 -> o17_dungeon1_spawns_18..23")
    rel = "xml-files/zones/dynamic_objects_spawnpoints.xml"
    text = open(p(rel), "r", encoding="utf-8").read()
    n = 0
    for k in range(18, 24):
        bad = 'Value="o17_dungeons1_spawns_%d.xml"' % k
        good = 'Value="o17_dungeon1_spawns_%d.xml"' % k
        assert text.count(bad) == 1, bad
        assert os.path.exists(p("xml-files/object/spawnpoint/o17_dungeon1_spawns_%d.xml" % k))
        text = text.replace(bad, good)
        n += 1
    log("  %d entries fixed (level 8261)" % n)
    replace_file(rel, text.encode("utf-8"))


# --------------------------------------------------------------------------------------- 4. navmeshes
NAVMESHES = ["nm_t21_spawns_01", "nm_t21_spawns_02", "nm_t21_spawns_03", "nm_t21_spawns_06", "nm_v20_spawns_06"]


def step_navmeshes():
    log("[navmeshes] copying %d verified generated meshes into pathgraphs/" % len(NAVMESHES))
    for n in NAVMESHES:
        data = open(p("pathgraphs_generated/" + n), "rb").read()
        assert data[:1] == b"\x01" or len(data) > 1000, n
        create_file("pathgraphs/" + n, data)


# --------------------------------------------------------------------------------------- 5. quests
# The old files carry up to four marker slots: MarkerCaption/MarkerPosition/MarkerType, then the same with suffix
# 1, 2, 3. The old MarkerType integer is the QuestMarkerTypes ordinal (0 None, 1 RewardMarkerType = the quest-end
# NPC, 3 Delivery target, 4 Kill target, ...). SFSimpleQuestDefinitionNew.createMarkers() turns the new
# MarkerIconType string back into that ordinal with QuestMarkerTypes.getOrdinalByName(), which compares against the
# getName() display strings (QuestMarkerTypes.java:55-78, :83-89); an unknown string gives -1 and fbr.k() then
# rejects the quest ("Marker type invalid"), so only these exact strings may be written.
ICON_BY_ORDINAL = {1: "Target Reward", 2: "Target Talk", 3: "Target Delivery", 4: "Target Kill",
                   5: "Target Use Skill", 6: "Target Gather", 7: "Target Search"}
OLD_TAGS = re.compile(r"\n[ \t]*<(MarkerCaption\d?|MarkerPosition\d?|MarkerType\d?|MarkersLoaded)(?:\s*/>|>.*?</\1>)", re.S)
# Element name inside the array: lin.wZ() (lin.java:30-40) registers aliases for six classes only, not for
# SFQuestMarkerUtil, so its @XStreamAlias("Markers") is unknown to the game's XStream and the array items must be
# written with the class name (verified with Source/tools/quest_check: "Markers : Markers" CannotResolveClassException).
MARKER_CLASS = "spenefett.gamelogic.framework.quest.definition.SFQuestMarkerUtil"
MARKER_FMT = ("\n    <" + MARKER_CLASS + ">\n      <Caption>%s</Caption>\n      <MarkerIconType>%s</MarkerIconType>\n"
              "      <Position>\n        <x>%s</x>\n        <y>%s</y>\n        <z>%s</z>\n      </Position>\n"
              "      <MarkerTargetType>FREE</MarkerTargetType>\n      <Visible>true</Visible>\n    </" + MARKER_CLASS + ">")


def inner(text, tag):
    m = re.search(r"<%s>(.*?)</%s>" % (tag, tag), text, re.S)
    return m.group(1) if m else None


def convert_simple_quest(text, fn):
    """pre-1048 simple quest -> SFSimpleQuestDefinitionNew schema. Returns (new_text, info)."""
    if "<QuestDiaryText>" in text or "<Marker>" in text:
        raise SystemExit("quest already converted: " + fn)
    qtype = inner(text, "Type")
    markers = []
    for sfx in ("", "1", "2", "3"):
        caption = (inner(text, "MarkerCaption" + sfx) or "").strip()
        mtype = int((inner(text, "MarkerType" + sfx) or "0").strip() or 0)
        pos = inner(text, "MarkerPosition" + sfx)
        if not pos or mtype not in ICON_BY_ORDINAL or not caption:
            continue
        xyz = tuple((inner(pos, c) or "0").strip() for c in "xyz")
        if not any(float(v) != 0.0 for v in xyz):
            continue
        markers.append(MARKER_FMT % (caption, ICON_BY_ORDINAL[mtype], xyz[0], xyz[1], xyz[2]))
    diary = (inner(text, "ShortDescription") or "").strip() or (inner(text, "QuestStartText") or "").strip() \
        or (inner(text, "Name") or "").strip()
    assert diary, "no text for QuestDiaryText in " + fn
    new = OLD_TAGS.sub("", text)
    block = "\n  <QuestDiaryText>%s</QuestDiaryText>" % diary
    if markers:
        block += "\n  <Marker>" + "".join(markers) + "\n  </Marker>"
    anchor = "\n  <Type>"
    assert anchor in new, fn
    new = new.replace(anchor, block + anchor, 1)
    # fbr.d() (fbr.java:230-243) lower-cases TileLocation but does not trim it; "u21 " would fail the tileinfomap lookup
    new = re.sub(r"<TileLocation>\s*([^<]*?)\s*</TileLocation>", lambda m: "<TileLocation>%s</TileLocation>" % m.group(1), new)
    assert "<MarkerCaption" not in new and "<MarkerType" not in new and "<MarkersLoaded" not in new \
        and "<MarkerPosition" not in new, fn
    return new, {"type": qtype, "marker": bool(markers), "markers": len(markers)}


def step_quests():
    log("[quests] questindex.xml <- full index copy; 797 simple quest files -> 1048 schema")
    qdir = "xml-files/server/quests"
    full = open(p(qdir + "/questindex \u2014 \u043a\u043e\u043f\u0438\u044f.xml"), "rb").read()
    idx = ET.fromstring(full)
    cq = [e.get("Filename") for e in idx.iter("ComplexQuest")]
    sq = [e.get("Filename") for e in idx.iter("SimpleQuest")]
    assert len(cq) == 740 and len(sq) == 797, (len(cq), len(sq))
    for f in cq:
        assert os.path.exists(p(qdir + "/complex/" + f)), f
    for f in sq:
        assert os.path.exists(p(qdir + "/simple/" + f)), f
    replace_file(qdir + "/questindex.xml", full)
    stats = {"converted": 0, "with_marker": 0}
    for f in sorted(os.listdir(p(qdir + "/simple"))):
        if not f.lower().endswith(".xml"):
            continue
        rel = qdir + "/simple/" + f
        text = open(p(rel), "r", encoding="utf-8").read()
        new, info = convert_simple_quest(text, f)
        stats["converted"] += 1
        stats["with_marker"] += info["marker"]
        if DRY and stats["converted"] <= 2:
            log("  sample %s -> marker=%s" % (f, info["marker"]))
        # quiet replace (797 lines would drown the log)
        full_ = p(rel)
        orig = full_ + "." + TAG
        if os.path.exists(orig):
            raise SystemExit("refusing: backup already exists, undo first: " + orig)
        if not DRY:
            shutil.copy2(full_, orig)
            with open(full_, "w", encoding="utf-8", newline="") as fh:
                fh.write(new)
        manifest["replaced"].append(rel)
    log("  converted %d simple quests, %d got a FREE map marker from the old MarkerPosition" % (stats["converted"], stats["with_marker"]))


STEPS = [("tree", step_tree), ("assets", step_assets), ("spawntable", step_spawntable),
         ("navmeshes", step_navmeshes), ("quests", step_quests)]


def reconvert_quests():
    """Regenerate every converted simple quest from its .orig copy (used after a converter fix; no new backups)."""
    m = json.load(open(MANIFEST, encoding="utf-8"))
    n = 0
    for rel in m["replaced"]:
        if "/quests/simple/" not in rel:
            continue
        orig = p(rel) + "." + TAG
        text = open(orig, "r", encoding="utf-8").read()
        new, info = convert_simple_quest(text, os.path.basename(rel))
        if not DRY:
            with open(p(rel), "w", encoding="utf-8", newline="") as fh:
                fh.write(new)
        n += 1
    log("re-converted %d simple quests from their %s copies" % (n, TAG))


def main():
    if "--reconvert-quests" in sys.argv:
        reconvert_quests()
        return
    if os.path.exists(MANIFEST) and not DRY:
        raise SystemExit("manifest exists (%s): the repair was already applied; run undo_data_repair.py first" % MANIFEST)
    log("data repair 2026-10-21 %s root=%s" % ("(DRY RUN)" if DRY else "", ROOT))
    for name, fn in STEPS:
        if ONLY and name not in ONLY:
            continue
        fn()
    if not DRY:
        with open(MANIFEST, "w", encoding="utf-8") as f:
            json.dump(manifest, f, indent=1, ensure_ascii=False)
        log("manifest: %s (%d replaced, %d created)" % (MANIFEST, len(manifest["replaced"]), len(manifest["created"])))
    else:
        log("dry run: %d files would be replaced, %d created" % (len(manifest["replaced"]), len(manifest["created"])))


if __name__ == "__main__":
    main()
