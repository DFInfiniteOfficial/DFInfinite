#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
content_authoring_2026_10_21.py - make the crafting system complete and clean up the remaining
dead content in 32bit\\Client\\Game\\data\\dev\\dfdata (see Research\\Notes\\docs\\CONTENT_AUTHORING_2026-10-21.md).

    python -I content_authoring_2026_10_21.py [--dry-run] [--only items,recipes,monsters,vendors,lootlists]
    python -I undo_content_authoring.py            # undo everything (reads the manifest)

What it does (every step is listed in docs\\CONTENT_AUTHORING_2026-10-21.manifest.json):

  items      creates xml-files/server/resource/<lower name>.xml for the crafting results and ingredients
             whose resourcetree node has SFHasResourceFile=TRUE but no file (the "73" of
             DATA_REPAIR_2026-10-21.md section 4).  Each file is a text clone of the closest sibling of
             the same category (same parser schema, keo.java:447-507 / kkn.java) with the name, Display
             Name and the stat attributes set.  Stat values come from the game's own crafting attribute
             table xml-files/common/crafting/resourceattributeinfo.xml (SFAttributeInfoHarvester output,
             gwc.java:112) where it has an entry, else from the sibling.
  recipes    removes the <SFRecipe> blocks whose result needs a second, missing layer that this pass
             does not invent (deployable structures, props spawned by " Item" objects, axc.java:485-492;
             vehicles / mounts behind figurines): copy-then-replace of the recipe file.
  monsters   removes the three tree nodes whose animation template, render description, mesh and
             collision files do not exist anywhere in this install (r_Gnome, r_Goblin Needler,
             r_Mahirim Cultist) and the r_Goblin Needler line of resourcetospecialeffectlist.xml
             (lju.java:33-35 throws on an unknown name); flips SFHasResourceFile to TRUE for the two
             test craftables that get a file.  Copy-then-replace of both files.
  vendors    points the four unplaced test vendors, inv_weapon_melee.xml and logging_test.xml at
             resources / inventories / skills that exist.
  lootlists  npc_loot_list.xml + dynamiclootinfo.xml: fixes the one wrong file name, drops the two
             entries whose monster / file does not exist.

Nothing is modified in place: new files are only created (never overwritten), replaced files keep the
original next to them as <name>.orig-2026-10-21-authoring (the earlier repair already owns the
.orig-2026-10-21 copies of resourcetree.xml).  Running servers are not touched; changes take effect
at the next restart (CONTENT_GUIDE.md section 0.4).
"""
import argparse
import datetime
import json
import os
import re
import shutil
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import df_content_common as C  # noqa: E402

ROOT = C.DEFAULT_ROOT
TAG = "orig-2026-10-21-authoring"
MANIFEST = os.path.join(C.DOCS, "CONTENT_AUTHORING_2026-10-21.manifest.json")
RES = "xml-files/server/resource"
CRAFT = "xml-files/common/crafting"
VEND = "xml-files/server/vendor/vendors"
SHOP = "xml-files/server/resourcecontainers/shop inventory"
TRAIN = "xml-files/server/vendor/trainingtemplates"
TREE = "xml-files/gamelogicinfo/resourcetree.xml"
SFX = "xml-files/gamelogicinfo/resourcetospecialeffectlist.xml"

# ----------------------------------------------------------------------------- item table
# (new name, sibling to clone, display name, {attribute: value | (value, max, maxmax)})
# Weapon damage / durability / weight / display: resourceattributeinfo.xml entry of the new item.
# Attack time, critical and threat modifiers: the live sibling (the category's current balance).
POLEARM = "r_Fauchard"       # 0.63 dmg, 66/66/132 dur, atm 0.2, crit 0.75, threat 0.25, weight 2.5/5/10
CLUB = "r_Cudgel"            # 0.49 dmg, 72/72/144 dur, atm 0.5, crit 0.3, threat 0.1, weight 1.8/6/10
SITHRA = "r_Shadebringer"    # 1.0 dmg, 40/40/40 dur, atm 0.27, crit 0.33, threat 0.5, weight 3/5/10
FOOD = "r_Cooked Cod"        # Nourishment Duration 120, weight 0.1
GEM = "r_Gem Crystal"        # stackable material, quantity 1, weight 1.0
CLOTH = "r_Cloth"            # stackable material, quantity 10, weight 0.1/0.5/0.5
POWDER = "r_Black Powder"    # stackable material, quantity 1, weight 0.5
RING = "r_Ruby Ring"         # durability 15/15/30, weight 0.1
NECK = "r_Gemstone Carcanet"  # durability 15/15/30, weight 0.1
TOOL = "r_Pickaxe"           # durability 50/50/50, weight 1.0
TESTI = "r_Test_Craftable_Item_A"
TESTG = "r_Test_Ingredient_A"


def weapon(name, sib, display, dmg, dur, weight, maxmax_factor=2):
    return (name, sib, display, {
        "Weapon Basic Damage": str(dmg),
        "Durability": (str(dur), str(dur), str(dur * maxmax_factor)),
        "Weight": str(weight),
    })


def mat(name, sib, display, weight):
    w = str(weight)
    return (name, sib, display, {"Weight": (w, w, w)})


ITEMS = [
    # polearms (crafting recipes_weaponsmithing.xml, s_Weaponsmithing 25..75 / Mastery 1..50)
    weapon("r_Glaive", POLEARM, "Glaive", 0.52, 61.0, 2.5),
    weapon("r_Impaler", POLEARM, "Skewer", 0.57, 66.0, 2.5),
    weapon("r_Dragon Tail", POLEARM, "Dragon Tail", 0.62, 72.0, 2.5),
    weapon("r_Imperial Halberd", POLEARM, "Imperial Halberd", 0.68, 77.0, 2.5),
    weapon("r_Guisarme", POLEARM, "Guisarme", 0.8, 83.0, 2.5),
    weapon("r_Partisan", POLEARM, "Partisan", 0.8, 83.0, 2.5),
    weapon("r_Polehammer", POLEARM, "Pole Hammer", 0.86, 89.0, 2.5),
    weapon("r_Spetum", POLEARM, "Spetum", 0.86, 89.0, 2.5),
    # clubs
    weapon("r_Mace Simple", CLUB, "Simple Mace", 0.38, 57.0, 1.6),
    weapon("r_Punisher", CLUB, "Punisher", 0.42, 61.0, 1.6),
    weapon("r_Enigma", CLUB, "Enigma", 0.46, 64.0, 1.8),
    weapon("r_Bonecrippler", CLUB, "Bonecrippler", 0.51, 68.0, 1.8),
    weapon("r_Composite Club", CLUB, "Composite Club", 0.51, 68.0, 1.8),
    weapon("r_Manus Dei", CLUB, "Manus Dei", 0.61, 72.0, 1.8),
    weapon("r_Spirit Club", CLUB, "Spirit Club", 0.66, 76.0, 1.6),
    # sithras: a matched set with r_Shadebringer (same recipe tier, cost 7770); same stats, other element
    weapon("r_Betrayer", SITHRA, "Betrayer", 1.0, 40.0, 3.0, 1),
    weapon("r_Conqueror", SITHRA, "Conqueror", 1.0, 40.0, 3.0, 1),
    weapon("r_Plaguebearer", SITHRA, "Plaguebearer", 1.0, 40.0, 3.0, 1),
    weapon("r_Redeemer", SITHRA, "Redeemer", 1.0, 40.0, 3.0, 1),
    weapon("r_Souleater", SITHRA, "Souleater", 1.0, 40.0, 3.0, 1),
    weapon("r_Stormcaller", SITHRA, "Stormcaller", 1.0, 40.0, 3.0, 1),
    # food (crafting recipes_cooking.xml)
    ("r_Bass Sushi", FOOD, "Bass Sushi", {"Nourishment Duration": "600.0", "Weight": ("0.5", "0.5", "0.5")}),
    ("r_Cod Sushi", FOOD, "Cod Sushi", {"Nourishment Duration": "600.0", "Weight": ("0.5", "0.5", "0.5")}),
    ("r_Herring Sushi", FOOD, "Herring Sushi", {"Nourishment Duration": "600.0", "Weight": ("0.5", "0.5", "0.5")}),
    ("r_Salmon Sushi", FOOD, "Salmon Sushi", {"Nourishment Duration": "600.0", "Weight": ("0.5", "0.5", "0.5")}),
    ("r_Swordfish Sushi", FOOD, "Swordfish Sushi", {"Nourishment Duration": "600.0", "Weight": ("0.5", "0.5", "0.5")}),
    ("r_Trout Sushi", FOOD, "Trout Sushi", {"Nourishment Duration": "600.0", "Weight": ("0.5", "0.5", "0.5")}),
    ("r_Fish Stew", FOOD, "Fish Stew", {"Nourishment Duration": "1500.0", "Weight": ("0.5", "0.5", "0.5")}),
    # elemental blades (alchemy) and fibulae (jewelsmithing): sithra ingredients, stackable materials
    mat("r_Blade Acid", GEM, "Acid Blade", 0.1),
    mat("r_Blade Fire", GEM, "Fire Blade", 0.1),
    mat("r_Blade Holy", GEM, "Holy Blade", 0.1),
    mat("r_Blade Ice", GEM, "Ice Blade", 0.1),
    mat("r_Blade Lightning", GEM, "Lightning Blade", 0.1),
    mat("r_Blade Poison", GEM, "Poison Blade", 0.1),
    mat("r_Blade Unholy", GEM, "Unholy Blade", 0.1),
    mat("r_Fibula Acid", GEM, "Acid Fibula", 0.1),
    mat("r_Fibula Fire", GEM, "Fire Fibula", 0.1),
    mat("r_Fibula Holy", GEM, "Holy Fibula", 0.1),
    mat("r_Fibula Ice", GEM, "Ice Fibula", 0.1),
    mat("r_Fibula Lightning", GEM, "Lightning Fibula", 0.1),
    mat("r_Fibula Poison", GEM, "Poison Fibula", 0.1),
    mat("r_Fibula Unholy", GEM, "Unholy Fibula", 0.1),
    # materials
    ("r_Seaweed", CLOTH, "Seaweed", {"Weight": "0.1"}),
    mat("r_Shock Charge", POWDER, "Shock Charge", 0.05),
    # jewelry
    ("r_Arcane Ring", RING, "Arcane Ring", {"Durability": ("20.0", "20.0", "40.0"), "Weight": "0.1"}),
    ("r_Wyrd Amulet", NECK, "Wyrd Amulet", {"Durability": ("20.0", "20.0", "40.0"), "Weight": "0.1"}),
    # tool
    ("r_Shovel", TOOL, "Shovel", {"Durability": ("50.0", "50.0", "50.0"), "Weight": "1.0"}),
    # developer test crafting
    ("r_Test_Craftable_Item_B", TESTI, "Test_Craftable_Item_B", {}),
    ("r_Test_Craftable_Item_C", TESTI, "Test_Craftable_Item_C", {}),
    ("r_Test_Craftable_Item_D", TESTI, "Test_Craftable_Item_D", {}),
    ("r_Test_Ingredient_C", TESTG, "Test_Ingredient_C", {}),
]

# tree nodes that say SFHasResourceFile=FALSE but have no ancestor with a file (hdl.zb() -> null);
# they get a file above, so the flag must become TRUE
FLAG_TO_TRUE = ["r_Test_Craftable_Item_B", "r_Test_Craftable_Item_C"]

# ----------------------------------------------------------------------------- recipes to remove
# result -> the missing second layer (axc.java:485-492 strips " Item" to find the thing to spawn;
# figurines name their vehicle in "Boat/Warhulk/Mount ResourceType")
RECIPES_REMOVE = {
    "crafting recipes_construction.xml": [
        ("r_Deployable Personal Strongbox Item", "r_Deployable Personal Strongbox (structure, no file)"),
        ("r_Deployable Party Strongbox Item", "r_Deployable Party Strongbox (structure, no file)"),
        ("r_Deployable Clan Strongbox Item", "r_Deployable Clan Strongbox (structure, no file)"),
        ("r_Deployable Ship Strongbox Item", "r_Deployable Ship Strongbox (structure, no file)"),
        ("r_Deployable Ship FishBox Item", "r_Deployable Ship Fishbox (structure, no file)"),
        ("r_Deployable Ship Clan Strongbox Item", "r_Deployable Ship Clan Strongbox (structure, no file)"),
        ("r_Deployable Depth Charger Item", "r_Deployable Depth Charger (structure, no file)"),
        ("r_Figurine Funhulk_01", "r_Funhulk_01 (vehicle, no file; its r_Funhulk_01 Cannon_01 has none either)"),
        ("r_Figurine Funhulk_02", "r_Funhulk_02 (vehicle, no file)"),
        ("r_Figurine Funhulk_03", "r_Funhulk_03 (vehicle, no file)"),
        ("r_Fun Flag Start Item", "r_Fun Flag Start (prop, no file)"),
        ("r_Fun Flag End Item", "r_Fun Flag End (prop, no file)"),
        ("r_Fun Flag Middle_01 Item", "r_Fun Flag Middle_01 (prop, no file)"),
        ("r_Fun Flag Middle_02 Item", "r_Fun Flag Middle_02 (prop, no file)"),
        ("r_Fun Flag Middle_03 Item", "r_Fun Flag Middle_03 (prop, no file)"),
        ("r_Player Use Flag 01 Item", "r_Player Use Flag 01 (prop, no file)"),
        ("r_Player Use Flag 02 Item", "r_Player Use Flag 02 (prop, no file)"),
        ("r_Player Use Flag 03 Item", "r_Player Use Flag 03 (prop, no file)"),
    ],
    "crafting recipes_shipbuilding.xml": [
        ("r_Figurine Ship_03", "r_Ship_03 (SFBoat, no file; r_Ship_03_Sail_01 has none either)"),
        ("r_Figurine Medium Ship_01", "r_Medium Ship_01 (SFBoat, no file; sail prop has none either)"),
    ],
    "crafting recipes_woodcutting.xml": [
        ("r_Camp Fire Item", "r_Camp Fire (dynamic workstation, no file)"),
        ("r_Front Door", "r_House Door (housing structure, no file, mesh playerhouse_door_01.xml missing)"),
        ("r_Player House Ladder Item", "r_Player House Ladder (housing prop, no file)"),
        ("r_Figurine Small Ship_01", "r_Small Ship_01 (SFBoat, no file; sail prop has none either)"),
    ],
    "crafting recipes_taming.xml": [
        ("r_Figurine Tribeland Bear", "r_Tribeland Bear (mount under r_Mounts, no file)"),
    ],
}

MONSTER_NODES_REMOVE = ["r_Gnome", "r_Goblin Needler", "r_Mahirim Cultist"]

# ----------------------------------------------------------------------------- vendors
VENDOR_EDITS = {
    # file: [(old text, new text, why)]
    VEND + "/fitte.xml": [
        ('<SFString Value="r_alfar vendor3" />', '<SFString Value="r_NPC Alfar Normal Male" />', "r_alfar vendor3 is not in the tree"),
        ('<SFString Value="inv_leather.xml" />', '<SFString Value="inv_fighter_alfar_basic.xml" />', "inv_leather.xml does not exist"),
    ],
    VEND + "/kuk.xml": [
        ('<SFString Value="r_alfar vendor3" />', '<SFString Value="r_NPC Alfar Normal Male" />', "r_alfar vendor3 is not in the tree"),
        ('<SFString Value="inv_full_plate.xml" />', '<SFString Value="inv_fighter_alfar_advanced.xml" />', "inv_full_plate.xml does not exist"),
    ],
    VEND + "/maggy popstone.xml": [
        ('<SFString Value="r_NPC Human male" />', '<SFString Value="r_NPC Human Normal Male" />', "r_NPC Human male is not in the tree"),
        ('<SFString Value="inv_full_plate.xml" />', '<SFString Value="inv_fighter_human_advanced.xml" />', "inv_full_plate.xml does not exist"),
        ('<SFString Value="inv_leather.xml" />', '<SFString Value="inv_fighter_human_basic.xml" />', "inv_leather.xml does not exist"),
    ],
    VEND + "/test_testesen.xml": [
        ('<SFString Value="r_NPC Human Female" />', '<SFString Value="r_NPC Human Normal Female" />', "r_NPC Human Female is not in the tree"),
    ],
    SHOP + "/inv_weapon_melee.xml": [
        ('<SFString Value="r_Small Shortbow"/>', '<SFString Value="r_Shortbow"/>', "r_Small Shortbow is not in the tree"),
    ],
    TRAIN + "/logging_test.xml": [
        ("<SkillName>s_Master Bowyer</SkillName>", "<SkillName>s_Bowyer Mastery</SkillName>", "s_Master Bowyer is not in the skill tree; s_Bowyer Mastery is and has a training rule"),
        (re.compile(r'[ \t]*<ServiceSkillItem>\s*<SkillName>s_Heavy Armor</SkillName>\s*</ServiceSkillItem>[ \t]*\r?\n?'), "",
         "s_Heavy Armor is not in the skill tree and no armour skill has a training rule (eph.java:252-254)"),
    ],
}

LOOT_LIST_FILES = ["xml-files/server/resource/npc_loot_list.xml", "xml-files/server/dynamicloot/dynamiclootinfo.xml"]


# ----------------------------------------------------------------------------- helpers
class Job:
    def __init__(self, dry):
        self.dry = dry
        self.created = []
        self.replaced = []
        self.notes = []
        self.errors = 0

    def path(self, rel):
        return os.path.join(ROOT, *rel.split("/"))

    def create(self, rel, text):
        p = self.path(rel)
        if C.find_ci(ROOT, rel) is not None:
            raise C.ToolError("refusing to overwrite existing file " + p)
        print("  CREATE   " + rel)
        if not self.dry:
            C.write_text(p, text)
        self.created.append(rel)

    def replace(self, rel, text):
        p = C.find_ci(ROOT, rel)
        if p is None:
            raise C.ToolError("file to replace does not exist: " + rel)
        orig = p + "." + TAG
        if os.path.exists(orig):
            raise C.ToolError("backup already exists, refusing: " + orig)
        print("  REPLACE  %s  (original kept as %s)" % (rel, os.path.basename(orig)))
        if not self.dry:
            shutil.copy2(p, orig)
            C.write_text(p, text)
        self.replaced.append(rel)

    def note(self, msg):
        print("  NOTE     " + msg)
        self.notes.append(msg)


def read_text(path):
    """Like df_content_common.read_text but keeps CRLF line ends so a replaced file differs only where edited."""
    with open(path, "r", encoding="utf-8", errors="surrogateescape", newline="") as fh:
        return fh.read()


def sub_once(text, old, new, what):
    if hasattr(old, "pattern"):
        hits = old.findall(text)
        if len(hits) != 1:
            raise C.ToolError("%s: expected exactly one match of %r, found %d" % (what, old.pattern, len(hits)))
        return old.sub(new, text, count=1)
    n = text.count(old)
    if n != 1:
        raise C.ToolError("%s: expected exactly one occurrence of %r, found %d" % (what, old, n))
    return text.replace(old, new)


def remove_recipe(text, result):
    pat = re.compile(r'[ \t]*<SFRecipe\b[^>]*\bResourceName="%s"[^>]*>.*?</SFRecipe>[ \t]*\r?\n?' % re.escape(result), re.S | re.I)
    hits = pat.findall(text)
    if len(hits) != 1:
        raise C.ToolError("recipe for %s: expected exactly one block, found %d" % (result, len(hits)))
    return pat.sub("", text, count=1), hits[0]


# ----------------------------------------------------------------------------- steps
def step_items(job, tree):
    for name, sib, display, sets in ITEMS:
        if not tree.has(name):
            raise C.ToolError("%s is not in resourcetree.xml" % name)
        if not tree.has(sib):
            raise C.ToolError("sibling %s is not in resourcetree.xml" % sib)
        src = C.find_ci(ROOT, "%s/%s.xml" % (RES, sib.lower()))
        if src is None:
            raise C.ToolError("sibling file for %s not found" % sib)
        text = read_text(src)
        text, n = C.set_sf_value(text, "SFResourceName", "SFString", name)
        if n != 1:
            raise C.ToolError("%s: sibling has no SFResourceName" % sib)
        text, found = C.set_named_attribute(text, "Display Name", display)
        if not found:
            raise C.ToolError("%s: sibling has no Display Name" % sib)
        for attr, val in sets.items():
            if isinstance(val, tuple):
                text, found = C.set_named_attribute(text, attr, val[0], val[1], val[2])
            else:
                text, found = C.set_named_attribute(text, attr, val)
            if not found:
                raise C.ToolError("%s: sibling %s has no attribute %s" % (name, sib, attr))
        job.create("%s/%s.xml" % (RES, name.lower()), text)
    job.note("%d resource files created" % len(ITEMS))


def step_recipes(job):
    for fn, entries in RECIPES_REMOVE.items():
        rel = CRAFT + "/" + fn
        text = read_text(C.find_ci(ROOT, rel))
        for result, why in entries:
            text, block = remove_recipe(text, result)
            job.note("recipe removed: %s (%s) - needs %s" % (result, fn, why))
        job.replace(rel, text)


def step_monsters(job, tree):
    tree.text = text = read_text(tree.path)   # keep the file's own line ends
    for name in MONSTER_NODES_REMOVE:
        node = tree.node(name)
        if node is None:
            raise C.ToolError("%s not in tree" % name)
        if [c for c in node if c.tag == "SFListItem"]:
            raise C.ToolError("%s has children, refusing" % name)
        start, end = tree.block_span(name)
        # eat the whitespace before the block (back to the previous line end)
        ls = text.rfind("\n", 0, start)
        cut_from = ls if ls >= 0 else start
        removed = text[cut_from:end]
        text = text[:cut_from] + text[end:]
        tree.text = text
        job.note("tree node removed: %s (id %s, parent %s), %d lines" % (
            name, node.find("SFValue/SFInteger").get("Value"), tree.ancestors(name)[0], removed.count("\n")))
    for name in FLAG_TO_TRUE:
        start, end = tree.block_span(name)
        block = text[start:end]
        new_block, n = C.set_sf_value(block, "SFHasResourceFile", "SFBool", "TRUE")
        if n != 1 or new_block == block:
            raise C.ToolError("%s: SFHasResourceFile not found or already TRUE" % name)
        text = text[:start] + new_block + text[end:]
        tree.text = text
        job.note("tree node %s: SFHasResourceFile FALSE -> TRUE" % name)
    job.replace(TREE, text)
    sfx = read_text(C.find_ci(ROOT, SFX))
    pat = re.compile(r'[ \t]*<SFMapping\b[^>]*ResourceName="r_Goblin Needler"[^>]*/>[ \t]*\r?\n?', re.I)
    if len(pat.findall(sfx)) != 1:
        raise C.ToolError("resourcetospecialeffectlist.xml: expected one r_Goblin Needler mapping")
    job.replace(SFX, pat.sub("", sfx, count=1))
    job.note("resourcetospecialeffectlist.xml: r_Goblin Needler -> pumpkin_head_01 mapping removed (lju.java:33-35 would throw)")


def step_vendors(job):
    for rel, edits in VENDOR_EDITS.items():
        text = read_text(C.find_ci(ROOT, rel))
        for old, new, why in edits:
            text = sub_once(text, old, new, rel)
            job.note("%s: %s" % (os.path.basename(rel), why))
        job.replace(rel, text)


def step_lootlists(job):
    item_pat = re.compile(r'[ \t]*<SFResourceItem>.*?</SFResourceItem>[ \t]*\r?\n?', re.S)
    for rel in LOOT_LIST_FILES:
        text = read_text(C.find_ci(ROOT, rel))
        kept = []
        dropped = []
        pieces = []
        last = 0
        for m in item_pat.finditer(text):
            blk = m.group(0)
            if 'Value="r_kobolds"' in blk or 'Value="r_Hobgoblin Stormtrooper"' in blk:
                dropped.append(re.search(r'SFResourceName>\s*<SFString Value="([^"]*)"', blk).group(1))
                pieces.append(text[last:m.start()])
                last = m.end()
            else:
                kept.append(blk)
        pieces.append(text[last:])
        text = "".join(pieces)
        text = sub_once(text, 'Value="inv_zombie warrior armless.xml"', 'Value="inv_zombie warrior.xml"', rel)
        job.note("%s: dropped %s; inv_zombie warrior armless.xml -> inv_zombie warrior.xml" % (os.path.basename(rel), ", ".join(dropped)))
        job.replace(rel, text)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--only", help="comma list of steps: items,recipes,monsters,vendors,lootlists")
    args = ap.parse_args(argv)
    steps = set((args.only or "items,recipes,monsters,vendors,lootlists").split(","))
    if os.path.exists(MANIFEST) and not args.dry_run:
        print("manifest already exists (%s): run undo_content_authoring.py first" % MANIFEST)
        return 2
    job = Job(args.dry_run)
    tree = C.TreeText(C.find_ci(ROOT, TREE))
    try:
        if "items" in steps:
            print("== items")
            step_items(job, tree)
        if "recipes" in steps:
            print("== recipes")
            step_recipes(job)
        if "monsters" in steps:
            print("== monsters / tree")
            step_monsters(job, tree)
        if "vendors" in steps:
            print("== vendors")
            step_vendors(job)
        if "lootlists" in steps:
            print("== loot lists")
            step_lootlists(job)
    except C.ToolError as e:
        print("error: %s" % e, file=sys.stderr)
        return 1
    if args.dry_run:
        print("dry run: nothing written (%d would be created, %d replaced)" % (len(job.created), len(job.replaced)))
        return 0
    m = {"root": ROOT, "tag": TAG, "when": datetime.datetime.now().isoformat(timespec="seconds"),
         "created": job.created, "replaced": job.replaced, "notes": job.notes}
    with open(MANIFEST, "w", encoding="utf-8") as fh:
        json.dump(m, fh, indent=1)
    print("manifest: %s (%d created, %d replaced)" % (MANIFEST, len(job.created), len(job.replaced)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
