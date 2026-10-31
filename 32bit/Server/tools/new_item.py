#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
new_item.py - clone an existing item/weapon/armour resource into a new one.

  python -I new_item.py --source "r_alfar bladeaxe" --name "r_chieftain cleaver" \
         --display "Chieftain Cleaver" --set "Weapon Basic Damage=0.8" --set "Durability=120/120/240" \
         --cost 400 [--icon gui//resources//x.dds] [--mesh waw//racial_weapons//y.xml] \
         [--loot-into "inv_goblin chieftain.xml" --loot-qty 1 --loot-prob 0.5] \
         [--root DATA] [--out DIR] [--tree-mode sidecar|inplace] [--dry-run]
  python -I new_item.py --remove OUT/_added/<label>.manifest.json

Writes:
  xml-files/server/resource/<lower name>.xml            cloned resource (keo.java:447-507, kkn.java)
  xml-files/gamelogicinfo/resourcetree.xml              + one SFListItem next to the source (gwt.java:410-490)
  xml-files/server/resourcecontainers/monster inventory/<--loot-into>   (optional) + one <SFItem> line

See new_monster.py for the --out / --tree-mode / manifest rules.  Resource names contain spaces; quote them.
"""
import argparse
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import df_content_common as C  # noqa: E402


def add_loot_line(inv_text, resource, qty, prob):
    """Insert <SFItem ResourceName=.. Quantity=.. Probability=../> as the first child of SFLootInventory."""
    m = re.search(r"<SFLootInventory>", inv_text)
    if not m:
        raise C.ToolError("inventory file has no <SFLootInventory> (hst.java:53 treats it as optional, so add the node first)")
    nl = inv_text.find("\n", m.end())
    # indentation of the next line
    nxt = re.match(r"[ \t]*", inv_text[nl + 1:]).group(0) or "\t\t"
    line = '%s<SFItem ResourceName="%s" Quantity="%d" Probability="%s" />\n' % (nxt, resource, qty, prob)
    return inv_text[:nl + 1] + line + inv_text[nl + 1:]


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default=C.DEFAULT_ROOT)
    ap.add_argument("--out")
    ap.add_argument("--source", help="existing item resource name, e.g. \"r_alfar bladeaxe\"")
    ap.add_argument("--name", help="new resource name (r_...)")
    ap.add_argument("--display")
    ap.add_argument("--id", type=int)
    ap.add_argument("--set", action="append", help="attribute override Name=Value[/Max[/MaxMax]]")
    ap.add_argument("--description")
    ap.add_argument("--icon", help="SFIconFileName, relative to texture/dds/ (default: same as source)")
    ap.add_argument("--mesh", help="SFMeshFileName (default: same as source, e.g. waw//racial_weapons//x.xml)")
    ap.add_argument("--cost", type=float, help="SFBaseCostValue (vendor price base)")
    ap.add_argument("--stackable", choices=["TRUE", "FALSE"])
    ap.add_argument("--loot-into", help="monster inventory file (inv_*.xml) to add the item to")
    ap.add_argument("--loot-qty", type=int, default=1)
    ap.add_argument("--loot-prob", default="0.5")
    ap.add_argument("--tree-mode", choices=["sidecar", "inplace"], default="sidecar")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--remove", metavar="MANIFEST")
    args = ap.parse_args(argv)
    if args.remove:
        for line in C.remove_from_manifest(args.remove):
            print(line)
        return 0
    if not args.source or not args.name:
        ap.error("--source and --name are required")
    try:
        return run(args)
    except C.ToolError as e:
        print("error: %s" % e, file=sys.stderr)
        return 1


def run(args):
    root = args.root
    name = args.name.strip()
    if not name.lower().startswith("r_"):
        raise C.ToolError("new name must start with r_")
    display = args.display or " ".join(w.capitalize() for w in name[2:].split())
    label = "item_" + C.slug(name)
    plan = C.Plan(root, args.out, args.tree_mode, args.dry_run, label)

    tree_path = C.find_ci(root, C.TREE_REL)
    if tree_path is None:
        raise C.ToolError("resourcetree.xml not found under %s" % root)
    tree = C.TreeText(tree_path)
    if not tree.has(args.source):
        raise C.ToolError("source '%s' is not in resourcetree.xml" % args.source)
    if tree.has(name):
        raise C.ToolError("'%s' already exists in resourcetree.xml" % name)
    if tree.is_under(args.source, "r_Monsters"):
        raise C.ToolError("source is a monster; use new_monster.py")
    source_canonical = tree.node(args.source).find("SFName/SFString").get("Value")
    src_res = C.find_ci(root, "%s/%s.xml" % (C.RES_DIR, source_canonical.lower()))
    if src_res is None:
        raise C.ToolError("source resource file %s/%s.xml not found (the tree node may inherit its file from an ancestor; clone that ancestor instead)" % (C.RES_DIR, source_canonical.lower()))
    text = C.read_text(src_res)
    text, n = C.set_sf_value(text, "SFResourceName", "SFString", name)
    if n != 1:
        raise C.ToolError("source has no SFResourceName")
    text, found = C.set_named_attribute(text, "Display Name", display)
    if not found:
        plan.note("source has no 'Display Name' attribute; the client shows the tree name")
    for attr, (v, mx, mxmx) in C.parse_set_args(args.set).items():
        text, found = C.set_named_attribute(text, attr, v, mx, mxmx)
        if not found:
            raise C.ToolError("attribute '%s' is not defined in the source resource; add the SFFloatAttribute block by hand (name must exist in nc.java)" % attr)
    plan.create("%s/%s.xml" % (C.RES_DIR, name.lower()), text)

    new_id = args.id if args.id is not None else tree.next_id()
    if new_id in tree.values:
        raise C.ToolError("id %d already used" % new_id)
    stackable = None if args.stackable is None else (args.stackable == "TRUE")
    offset, block = tree.clone_node_text(source_canonical, name, new_id,
                                         description=args.description or display,
                                         mesh=args.mesh, icon=args.icon, cost=args.cost, stackable=stackable)
    plan.modify(C.TREE_REL, tree.text[:offset] + block + tree.text[offset:], "resourcetree")
    mesh = args.mesh or tree.mesh_of(source_canonical)
    icon = args.icon or tree.field(source_canonical, "SFIconFileName")
    plan.note("tree node: SFName=%s SFValue=%d after '%s'; mesh=%s icon=%s layer=%s action=%s"
              % (name, new_id, source_canonical, mesh, icon, tree.field(source_canonical, "SFLayerName"),
                 tree.field(source_canonical, "SFActivatableActionName")))
    if mesh and mesh.upper() != "NULL" and C.find_ci(root, "xml/" + mesh.replace("//", "/")) is None:
        plan.note("mesh description xml/%s not found; the item will fall back to mesh_of_doom" % mesh.replace("//", "/"))
    if icon and icon.upper() != "NULL" and C.find_ci(root, "texture/dds/" + icon.replace("//", "/")) is None:
        plan.note("icon texture/dds/%s not found" % icon.replace("//", "/"))

    if args.loot_into:
        inv_rel = "%s/%s" % (C.MONSTER_INV_DIR, args.loot_into)
        # prefer a file this run's --out already holds (e.g. created by new_monster.py), else the root copy
        inv_path = C.find_ci(plan.out, inv_rel) or C.find_ci(root, inv_rel)
        if inv_path is None:
            raise C.ToolError("loot file %s not found under %s or %s" % (inv_rel, plan.out, root))
        try:
            p = float(args.loot_prob)
            if not 0 < p <= 1:
                raise ValueError
        except ValueError:
            raise C.ToolError("--loot-prob must be in (0,1]")
        plan.modify(inv_rel, add_loot_line(C.read_text(inv_path), name, args.loot_qty, args.loot_prob), "loot")
        plan.note("loot: <SFItem ResourceName=\"%s\" Quantity=\"%d\" Probability=\"%s\"/> added to %s"
                  % (name, args.loot_qty, args.loot_prob, args.loot_into))

    print(plan.describe())
    mpath = plan.apply()
    if args.dry_run:
        print("dry run: nothing written")
    else:
        print("manifest: %s" % mpath)
    print("in game: /equip \"%s\"" % name)
    return 0


if __name__ == "__main__":
    sys.exit(main())
