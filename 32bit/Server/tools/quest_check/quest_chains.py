"""Static check of every quest chain in a Darkfall 1048 data tree (Darkfall Infinite, 2026-10-22).

A "chain" here is (a) a complex quest and its SubQuestIDs (done in order, one vendor) and (b) the prerequisite links
between complex quests (SolvedQuestsRequirement = "solve these first"). The game itself only checks (a) at startup
(fbr.a, SFQuestValidationSystem: "Sub quest N not valid for complex quest X"); this script also checks what makes a
chain unfinishable at run time:

  index      every complex / simple file of questindex.xml exists, ids unique
  subquest   every SubQuestID is a simple quest of the index (else the GL removes the complex quest at startup)
  offered    the complex quest is in the InteractionQuestList of a vendor that is PLACED in the world
             (zones/dynamic_objects_vendors.xml) - otherwise nobody can accept it
  endnpc     every sub quest's QuestEndNpcName is the InteractionName of a placed vendor (turn-in / talk target)
  prereq     every SolvedQuestsRequirement id is a complex quest of the index, itself reachable (recursively, no
             cycle), and at least one race can do the whole chain (RaceRequirement of all links intersect)
  killtarget every KILL_QUEST target (or a descendant of that resource-tree group) is spawned by some spawn point
             (player-race targets r_Orks, r_Humans... are PvP quests and skipped); informational
  tiles      {$xNN} tile tokens in quest texts resolve in gamelogicinfo/tileinfomap.xml (else "Unknown Area")
  disabled   files listed in DISABLED (developer test quests) must not be in the index

Usage:  python -X utf8 -I quest_chains.py [dfdata_root] [--json out.json]
Exit code 0 when every chain in the index is finishable, 1 otherwise.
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
ALL_RACES = ["alfar", "dwarf", "human", "mahirim", "mirdain", "ork"]
PLAYER_RACES = {"r_alfar", "r_dwarves", "r_humans", "r_mahirim", "r_mirdain", "r_orks"}


def text(el, tag, default=""):
    x = el.find(tag)
    return (x.text or "").strip() if x is not None and x.text else default


def ints(el, tag):
    x = el.find(tag)
    return [int(i.text) for i in x.findall("int")] if x is not None else []


def strs(el, tag):
    x = el.find(tag)
    return [(s.text or "").strip().lower() for s in x.findall("string")] if x is not None else None


def load(root):
    qdir = os.path.join(root, "xml-files", "server", "quests")
    idx = ET.parse(os.path.join(qdir, "questindex.xml")).getroot()
    cfiles = [c.get("Filename") for c in idx.find("ComplexQuests")]
    sfiles = [s.get("Filename") for s in idx.find("SimpleQuests")]
    problems = []
    complex_, simple = {}, {}
    for f in cfiles:
        p = os.path.join(qdir, "complex", f)
        if not os.path.exists(p):
            problems.append(("index", f, "complex file missing"))
            continue
        r = ET.parse(p).getroot()
        q = dict(file=f, id=int(text(r, "ID")), name=text(r, "Name"), subs=ints(r, "SubQuestIDs"),
                 prereq=ints(r, "SolvedQuestsRequirement"), races=strs(r, "RaceRequirement"),
                 tile=text(r, "TileLocation"), avatar=text(r, "FactionAvatar"),
                 highscore=text(r, "HighScoreRecording") == "true",
                 texts=[text(r, t) for t in ("Name", "QuestStartText", "QuestEndText", "ShortDescription")])
        if q["id"] in complex_:
            problems.append(("index", f, "duplicate complex id %d (%s)" % (q["id"], complex_[q["id"]]["file"])))
        complex_[q["id"]] = q
    for f in sfiles:
        p = os.path.join(qdir, "simple", f)
        if not os.path.exists(p):
            problems.append(("index", f, "simple file missing"))
            continue
        r = ET.parse(p).getroot()
        q = dict(file=f, id=int(text(r, "ID")), name=text(r, "Name"), type=text(r, "Type"),
                 endnpc=text(r, "QuestEndNpcName"), tile=text(r, "TileLocation"),
                 targets=[text(t, "ResourceName") for t in r.iter("SFResourceAndQuantity")],
                 texts=[text(r, t) for t in ("Name", "QuestStartText", "QuestEndText", "ShortDescription",
                                             "QuestFinishedText", "QuestDiaryText")])
        if q["id"] in simple:
            problems.append(("index", f, "duplicate simple id %d (%s)" % (q["id"], simple[q["id"]]["file"])))
        simple[q["id"]] = q
    return qdir, complex_, simple, problems


def load_vendors(root):
    xf = os.path.join(root, "xml-files")
    placed = ET.parse(os.path.join(xf, "zones", "dynamic_objects_vendors.xml")).getroot()
    placed_files = {}
    for o in placed.iter("SFLevelObjectInteraction"):
        d = o.find("DescriptionFilename/SFString")
        if d is not None:
            placed_files[d.get("Value").lower()] = placed_files.get(d.get("Value").lower(), 0) + 1
    vdir = os.path.join(xf, "server", "vendor", "vendors")
    offers = {}      # complex file (lower) -> [vendor names]
    names = set()    # InteractionName of placed vendors (lower)
    for f in os.listdir(vdir):
        if not f.endswith(".xml") or f.lower() not in placed_files:
            continue
        if TEST_VENDOR.match(f.lower()):
            continue   # developer test vendors next to the world origin do not count as a quest giver
        try:
            r = ET.parse(os.path.join(vdir, f)).getroot()
        except ET.ParseError:
            continue
        n = r.find(".//InteractionName/SFString")
        vname = n.get("Value") if n is not None else f
        names.add(vname.strip().lower())
        for qf in r.iter("InteractionQuestFile"):
            s = qf.find("SFString")
            if s is not None:
                offers.setdefault(s.get("Value").lower(), []).append(vname)
    return offers, names


def load_tiles(root):
    r = ET.parse(os.path.join(root, "xml-files", "gamelogicinfo", "tileinfomap.xml")).getroot()
    return {t.get("Filename").lower() for t in r.iter("TileInfo")}


TEST_VENDOR = re.compile(r"^(test_vendor_\d+|gamelogic_test_vendor\d*|test_testesen)\.xml$")
DISABLED_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "disabled_quests.txt")


def disabled_list():
    if not os.path.exists(DISABLED_FILE):
        return []
    return [l.split("#")[0].strip() for l in open(DISABLED_FILE, encoding="utf-8") if l.split("#")[0].strip()]


def main():
    argv = sys.argv[1:]
    args = [a for i, a in enumerate(argv) if not a.startswith("--") and not (i and argv[i - 1] == "--json")]
    root = args[0] if args else ROOT
    out_json = sys.argv[sys.argv.index("--json") + 1] if "--json" in sys.argv else None
    qdir, cq, sq, problems = load(root)
    offers, vnames = load_vendors(root)
    tiles = load_tiles(root)
    tok = re.compile(r"\{\$([^}]*)\}")

    for f in disabled_list():
        if any(q["file"] == f for q in cq.values()):
            problems.append(("disabled", f, "developer test quest still in the index"))

    # per complex quest checks
    for q in cq.values():
        for s in q["subs"]:
            if s not in sq:
                problems.append(("subquest", q["file"], "sub quest %d not in the index" % s))
        if q["file"].lower() not in offers:
            problems.append(("offered", q["file"], "no placed vendor offers it"))
        for s in q["subs"]:
            if s in sq and sq[s]["endnpc"] and sq[s]["endnpc"].lower() not in vnames:
                problems.append(("endnpc", q["file"], "sub quest %d end NPC '%s' is not a placed vendor"
                                 % (s, sq[s]["endnpc"])))
        if q["tile"].lower() not in tiles:
            problems.append(("tile", q["file"], "TileLocation '%s' not in tileinfomap" % q["tile"]))
        if not q["avatar"]:
            problems.append(("avatar", q["file"], "no FactionAvatar"))

    # prerequisite chains: races that can finish the whole chain (memoised DFS, cycle-safe)
    memo, stack = {}, set()

    def chain_races(qid):
        if qid in memo:
            return memo[qid]
        if qid not in cq or qid in stack:
            return set()
        stack.add(qid)
        q = cq[qid]
        r = set(q["races"]) if q["races"] else set(ALL_RACES)
        for p in q["prereq"]:
            r &= chain_races(p)
        stack.discard(qid)
        memo[qid] = r
        return r

    for q in cq.values():
        for p in q["prereq"]:
            if p not in cq:
                problems.append(("prereq", q["file"], "prerequisite %d is not a complex quest of the index" % p))
        if q["prereq"] and not chain_races(q["id"]) and all(p in cq for p in q["prereq"]):
            problems.append(("prereq", q["file"], "no race can finish the prerequisite chain"))

    # tile tokens
    for coll, kind in ((cq, "complex"), (sq, "simple")):
        for q in coll.values():
            for t in q["texts"]:
                for m in tok.findall(t or ""):
                    if m.strip().lower() not in tiles:
                        problems.append(("tiletoken", q["file"], "{$%s} not a tile" % m))

    # kill targets that no spawn point spawns (informational: the kill may still be possible elsewhere)
    spawned = set()
    sdir = os.path.join(root, "xml-files", "object", "spawnpoint")
    for f in os.listdir(sdir):
        if f.endswith(".xml"):
            for m in re.finditer(r'<SFResourceName>\s*<SFString Value="([^"]*)"', open(os.path.join(sdir, f),
                                                                                    encoding="utf-8").read()):
                spawned.add(m.group(1).strip().lower())
    # a kill target may be a group node of the resource tree (r_Goblins): any spawned descendant counts
    tree_desc = {}
    tree = ET.parse(os.path.join(root, "xml-files", "gamelogicinfo", "resourcetree.xml")).getroot()

    def walk(item):
        n = item.find("SFName/SFString")
        names = {n.get("Value").strip().lower()} if n is not None else set()
        for ch in item.iter("SFListItem"):
            if ch is item:
                continue
            m = ch.find("SFName/SFString")
            if m is not None:
                names.add(m.get("Value").strip().lower())
        if n is not None:
            tree_desc[n.get("Value").strip().lower()] = names
    for it in tree.iter("SFListItem"):
        walk(it)
    for q in cq.values():
        for s in q["subs"]:
            if s in sq and sq[s]["type"] == "KILL_QUEST":
                for t in sq[s]["targets"]:
                    if t.lower() in PLAYER_RACES:
                        continue   # PvP quest: the targets are player characters of that race
                    if t and not (tree_desc.get(t.lower(), {t.lower()}) & spawned):
                        problems.append(("killtarget", q["file"], "sub quest %d kill target '%s' is in no spawn point"
                                         % (s, t)))

    # sub quests shared between complex quests (informational)
    users = {}
    for q in cq.values():
        for s in q["subs"]:
            users.setdefault(s, []).append(q["id"])
    shared = {s: u for s, u in users.items() if len(u) > 1}
    orphans = sorted(set(sq) - set(users))

    multi = [q for q in cq.values() if len(q["subs"]) > 1]
    print("complex quests in index: %d, simple: %d, multi-step (>1 sub quest): %d, with prerequisites: %d"
          % (len(cq), len(sq), len(multi), sum(1 for q in cq.values() if q["prereq"])))
    print("longest sub-quest chain: %d steps; sub quests shared by >1 complex: %d; simple quests used by none: %d"
          % (max(len(q["subs"]) for q in cq.values()), len(shared), len(orphans)))
    depth_memo = {}

    def depth(qid, seen=()):
        if qid in depth_memo:
            return depth_memo[qid]
        if qid not in cq or qid in seen:
            return 0
        d = 1 + max([depth(p, seen + (qid,)) for p in cq[qid]["prereq"]] or [0])
        depth_memo[qid] = d
        return d
    print("longest prerequisite chain: %d complex quests" % max(depth(i) for i in cq))
    by = {}
    for k, f, m in problems:
        by.setdefault(k, []).append((f, m))
    for k in sorted(by):
        print("\n[%s] %d" % (k, len(by[k])))
        for f, m in by[k][:400]:
            print("   %s: %s" % (f, m))
    if out_json:
        json.dump(dict(problems=problems, shared={str(k): v for k, v in shared.items()}, orphans=orphans,
                       multi=[(q["id"], q["file"], q["subs"]) for q in multi]), open(out_json, "w"), indent=1)
    hard = [p for p in problems if p[0] in ("index", "subquest", "offered", "endnpc", "prereq", "tile", "avatar",
                                             "disabled")]
    print("\nRESULT: %d problems (%d chain-breaking)" % (len(problems), len(hard)))
    return 1 if hard else 0


if __name__ == "__main__":
    sys.exit(main())
