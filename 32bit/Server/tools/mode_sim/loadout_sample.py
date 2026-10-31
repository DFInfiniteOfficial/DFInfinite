r"""A realistic Loadouts test feed (spec 9.6) from the game's own resource tree, for ModeSim / mode_render.py.

  python -I 32bit/Server/tools/mode_sim/loadout_sample.py

Writes Source/tools/mode_sim/loadout_sample.txt: "[mode] ..." lines exactly as the server sends them (hello, teams, loadouts,
loadout, loadoutitems, catalog in parts), with the catalog entries carrying the resource name as an optional 4th field
(id:category:label:resource - the extension the client asks for), and loadout_layers.txt (resource -> paperdoll layer) for the
simulator's resolver. Items are real game items (names, icons and layers from resourcetree.xml).
"""
import os
import random
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import restree  # noqa: E402

OUT = os.path.dirname(os.path.abspath(__file__))


def main():
    it = restree.items()
    rnd = random.Random(7)

    def under(group, layer_ok=True):
        return sorted(n for n, v in it.items() if group in v["path"] and v.get("icon") and (not layer_ok or v.get("layer", "LAYER_NONE") != "LAYER_NONE"))

    cat = []   # (category, label, resource)
    for s in ["Full Plate Armour Set", "Plate Armour Set", "Chain Armour Set", "Scale Armour Set", "Studded Leather Set", "Leather Armour Set",
              "Padded Armour Set", "Bone Armour Set"]:
        cat.append(("set", s, None))
    for mat in ["r_Armor Full Plate", "r_Armor Plate", "r_Armor Chain", "r_Armor Scale", "r_Armor Studded", "r_Armor Leather", "r_Armor Padded",
                "r_Armor Bone", "r_Armor Banded"]:
        for n in under(mat):
            cat.append(("armour", n[2:].replace("Armor ", ""), n))
    for grp, c, k in [("r_Melee Weapons", "weapon", 30), ("r_Shields", "shield", 12), ("r_Bows", "bow", 10), ("r_Magic Staffs", "staff", 10)]:
        names = under(grp)
        for n in sorted(rnd.sample(names, min(k, len(names)))):
            cat.append((c, n[2:], n))
    for n in under("r_Accessories"):
        cat.append(("jewel", n[2:], n))
    for n in [x for x in under("r_Drink", False) if "Potion" in x or "Elixir" in x][:10]:
        cat.append(("potion", n[2:], n))
    for n in under("r_Food", False)[:10]:
        cat.append(("food", n[2:], n))
    cat.append(("other", "Arrows", "r_Arrows"))
    ids = {}
    entries = []
    for i, (c, label, res) in enumerate(cat):
        ids[res or label] = i + 1
        entries.append("%d:%s:%s%s" % (i + 1, c, label.replace(":", " ").replace(";", " "), (":" + res) if res else ""))
    # catalog parts (<= 1,800 characters each)
    parts, cur = [], ""
    for e in entries:
        if cur and len(cur) + 1 + len(e) > 1800:
            parts.append(cur)
            cur = ""
        cur = (cur + ";" + e) if cur else e
    parts.append(cur)

    def find(word, c):
        for (cc, label, res) in cat:
            if cc == c and word.lower() in label.lower():
                return ids[res or label]
        raise SystemExit("no %s %s" % (c, word))

    lines = ["hello 1 arena The Black Ring", "team red DC4A3C Red team", "team blue 3B82F6 Blue team",
             "me team=red ready=0 vote=none in=0 gm=0 mods=- bleed=-1 name=Ealna Wrothtorpe",
             "state phase=idle next=tvt why=default ok=0 type=none votes=tvt:0,ffa:0,champ:0 ready=0 members=3"]
    lines.append("loadouts max=5 count=3")
    knight = [(find("Full Plate Armour Set", "set"), 1, "w"), (find("Bastard Sword", "weapon") if any("Bastard" in l for (_, l, _) in cat) else find("Sword", "weapon"), 1, "w"),
              (find("Shield", "shield"), 1, "w"), (find("Health", "potion"), 5, "b"), (find("Medallion", "jewel"), 1, "w")]
    archer = [(find("Leather Torso", "armour"), 1, "w"), (find("Leather Helm", "armour") if any("Leather Helm" in l for (_, l, _) in cat) else find("Leather", "armour"), 1, "w"),
              (find("Leather Gloves", "armour") if any("Leather Gloves" in l for (_, l, _) in cat) else find("Leather", "armour"), 1, "w"),
              (find("Bow", "bow"), 1, "w"), (find("Arrows", "other"), 200, "b"), (find("Sword", "weapon"), 1, "b"), (find("Health", "potion"), 5, "b")]
    mage = [(find("Padded", "armour"), 1, "w"), (find("Staff", "staff"), 1, "w"), (find("Ring", "jewel"), 1, "w"), (find("Mana", "potion"), 10, "b")]
    for slot, name, summary, its in [(1, "Plate Knight", "Full Plate set, Bastard Sword, shield, 5 health potions", knight),
                                      (2, "Archer", "Leather, Composite Bow, 200 arrows, spare sword, 5 potions", archer),
                                      (4, "Battle Mage", "Padded robe, staff, ring, 10 mana potions", mage)]:
        lines.append("loadout %d %s|%s" % (slot, name, summary))
        lines.append("loadoutitems %d 1/1 %s" % (slot, ",".join("%d:%d:%s" % e for e in its)))
    for i, p in enumerate(parts):
        lines.append("catalog %d/%d %s" % (i + 1, len(parts), p))
    with open(os.path.join(OUT, "loadout_sample.txt"), "w", encoding="utf-8", newline="\n") as f:
        for l in lines:
            f.write("[mode] " + l + "\n")
    with open(os.path.join(OUT, "loadout_layers.txt"), "w", encoding="utf-8", newline="\n") as f:
        for (c, label, res) in cat:
            if res:
                f.write("%s\t%s\n" % (res, it[res].get("layer", "LAYER_NONE")))
    print("loadout sample: %d catalog items in %d parts, %d lines -> %s" % (len(cat), len(parts), len(lines), OUT))


if __name__ == "__main__":
    main()
