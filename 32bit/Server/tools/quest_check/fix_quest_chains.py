r"""Quest chain data fixes for a Darkfall 1048 data tree (Darkfall Infinite, 2026-10-22). Idempotent.

    python -X utf8 -I fix_quest_chains.py <dfdata_root> [--dry]

<dfdata_root> is the folder holding xml-files\ (live home: 32bit\Client\Game\data\dev\dfdata, VPS: /opt/dfi/data/dev/dfdata).
Every file is backed up once as <file>.orig-2026-10-22-chains before its first change. Afterwards run
quest_chains.py on the same root: it must report 0 chain-breaking problems.

What it changes (findings of quest_chains.py, see Source/notes/quest_chains_impl.md):
  1. disabled   the 9 developer test complex quests of disabled_quests.txt (rejected by the GL's validator at every
                start) and their sub quests leave questindex.xml; the test vendors stop listing them.
  2. offered    8 real complex quests that no vendor offered (so they and, for i13_the_blood_of_the_enemy, the chain
                behind it could never be accepted) are added to the quest list of the NPC their last sub quest
                returns to (QuestEndNpcName) - that NPC also offers the prerequisite quest or its neighbours.
  3. races      v15_the_shrine_guardians.xml asked for dwarf/mirdain in the middle of a mahirim/ork chain (offered by
                the ork Hardzkul Warmaster, faction Defenders of the Swamp): nobody could finish the chain and the two
                quests after it. Set to mahirim/ork like the rest of the chain.
  4. tiles      {$p9}-style tile tokens in quest texts -> {$p09} (tileinfomap.xml uses two digits; the game printed
                "Unknown Area" and logged "contains as Tile Parameter [p9] which is invalid").
"""
import os
import re
import shutil
import sys

SUFFIX = ".orig-2026-10-22-chains"
HERE = os.path.dirname(os.path.abspath(__file__))

# quest file -> vendor file that gets it (vendor = the InteractionName of the quest's QuestEndNpcName)
OFFER_FIXES = {
    "q23_the_temples_final_trial.xml": "p24_nathar_blackorb_quest.xml",        # Nathar Blackorb (prereq 693 there too)
    "i13_the_blood_of_the_enemy.xml": "i13_isenda_quest.xml",                  # Isenda the Clever (unblocks i13_a_clear_message)
    "g18_angry_lizard_people.xml": "g18_silawen_the_councillor.xml",           # Silawen the Councillor (prereqs there too)
    "i19_skin_of_the_dead.xml": "i19_larwain_crystaldew_quest.xml",            # Larwain Crystaldew
    "u12_an_ancient_site.xml": "u12_stranglar_bloodaks_quest.xml",             # Stranglar Bloodaks
    "w13_dragonbound.xml": "w12_bigork_blacktongue_quest.xml",                 # Bigork Blacktongue
    "p11_the_aerie_of_the_gravelord.xml": "p11_thain_strongforge_quest.xml",   # Thain Strongforge (prereq 2229 there too)
    "u15_vandalism_in_v17.xml": "u15_bigclubs_trollmangler_quest.xml",         # Bigclubs Trollmangler
}
RACE_FIXES = {"v15_the_shrine_guardians.xml": ["mahirim", "ork"]}

changed = []
DRY = "--dry" in sys.argv


def backup(path):
    if not os.path.exists(path + SUFFIX):
        shutil.copy2(path, path + SUFFIX)


def write(path, old, new):
    if old == new:
        return False
    changed.append(path)
    if not DRY:
        backup(path)
        with open(path, "w", encoding="utf-8", newline="") as f:
            f.write(new)
    return True


def read(path):
    with open(path, encoding="utf-8", newline="") as f:
        return f.read()


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if not args:
        print(__doc__)
        return 2
    root = args[0]
    qdir = os.path.join(root, "xml-files", "server", "quests")
    vdir = os.path.join(root, "xml-files", "server", "vendor", "vendors")
    tilemap = read(os.path.join(root, "xml-files", "gamelogicinfo", "tileinfomap.xml"))
    tiles = {t.lower() for t in re.findall(r'Filename="([^"]+)"', tilemap)}

    # 1. disabled test quests
    disabled = [l.split("#")[0].strip() for l in open(os.path.join(HERE, "disabled_quests.txt"), encoding="utf-8")
                if l.split("#")[0].strip()]
    idx_path = os.path.join(qdir, "questindex.xml")
    idx = read(idx_path)
    live_complex = re.findall(r'<ComplexQuest Filename="([^"]+)"/>', idx)
    sub_ids = lambda txt: [int(x) for x in re.findall(r"<int>(\d+)</int>",
                                                      (re.search(r"<SubQuestIDs>(.*?)</SubQuestIDs>", txt, re.S) or
                                                       re.search(r"()", "")).group(1))]
    used_by_real = set()
    for f in live_complex:
        if f not in disabled:
            used_by_real.update(sub_ids(read(os.path.join(qdir, "complex", f))))
    drop_ids = set()
    for f in disabled:
        p = os.path.join(qdir, "complex", f)
        if os.path.exists(p):
            drop_ids.update(i for i in sub_ids(read(p)) if i not in used_by_real)
    simple_by_id = {}
    for f in re.findall(r'<SimpleQuest Filename="([^"]+)"/>', idx):
        m = re.search(r"<ID>(\d+)</ID>", read(os.path.join(qdir, "simple", f)))
        if m:
            simple_by_id[int(m.group(1))] = f
    new = idx
    for f in disabled:
        new = re.sub(r'[ \t]*<ComplexQuest Filename="%s"/>\r?\n' % re.escape(f), "", new)
    for i in sorted(drop_ids):
        if i in simple_by_id:
            new = re.sub(r'[ \t]*<SimpleQuest Filename="%s"/>\r?\n' % re.escape(simple_by_id[i]), "", new)
    if write(idx_path, idx, new):
        print("questindex.xml: %d test complex quests and %d of their sub quests removed"
              % (sum(1 for f in disabled if f in live_complex), sum(1 for i in drop_ids if i in simple_by_id)))
    for v in sorted(os.listdir(vdir)):
        if not v.endswith(".xml"):
            continue
        p = os.path.join(vdir, v)
        old = read(p)
        new = old
        for f in disabled:
            new = re.sub(r'[ \t]*<InteractionQuestFile>\s*<SFString Value="%s"\s*/>\s*</InteractionQuestFile>\r?\n'
                         % re.escape(f), "", new)
        if write(p, old, new):
            print("vendor %s: test quests no longer listed" % v)

    # 2. quests no vendor offered
    for qf, vf in OFFER_FIXES.items():
        p = os.path.join(vdir, vf)
        old = read(p)
        if ('Value="%s"' % qf) in old:
            continue
        m = re.search(r"\n([ \t]*)</InteractionQuestList>", old)
        if not m:
            print("WARNING: %s has no InteractionQuestList, %s not added" % (vf, qf))
            continue
        ind = m.group(1) + "  "
        block = "\n%s<InteractionQuestFile>\n%s  <SFString Value=\"%s\"/>\n%s</InteractionQuestFile>" % (ind, ind, qf, ind)
        new = old[:m.start()] + block + old[m.start():]
        write(p, old, new)
        print("vendor %s now offers %s" % (vf, qf))

    # 3. race requirement inside a chain
    for qf, races in RACE_FIXES.items():
        p = os.path.join(qdir, "complex", qf)
        old = read(p)
        m = re.search(r"([ \t]*)<RaceRequirement>.*?</RaceRequirement>", old, re.S)
        ind = m.group(1)
        block = ind + "<RaceRequirement>\n" + "".join("%s  <string>%s</string>\n" % (ind, r) for r in races) + ind + \
            "</RaceRequirement>"
        new = old[:m.start()] + block + old[m.end():]
        if write(p, old, new):
            print("%s: RaceRequirement -> %s" % (qf, ", ".join(races)))

    # 4. one-digit tile tokens
    def fix_tok(m):
        t = m.group(1)
        if t.lower() in tiles:
            return m.group(0)
        mm = re.match(r"^([A-Za-z])(\d)$", t)
        if mm and (mm.group(1) + "0" + mm.group(2)).lower() in tiles:
            return "{$" + mm.group(1) + "0" + mm.group(2) + "}"
        return m.group(0)
    for sub in ("complex", "simple"):
        d = os.path.join(qdir, sub)
        for f in sorted(os.listdir(d)):
            if not f.endswith(".xml"):
                continue
            p = os.path.join(d, f)
            old = read(p)
            new = re.sub(r"\{\$([^}]*)\}", fix_tok, old)
            if write(p, old, new):
                print("%s/%s: tile tokens fixed" % (sub, f))

    print("%s%d file(s) changed" % ("DRY RUN: " if DRY else "", len(changed)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
