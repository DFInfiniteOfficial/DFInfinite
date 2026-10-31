#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
new_monster.py - clone an existing monster into a new one, the way the parsers expect it.

  python -I new_monster.py --source "r_goblin scout" --name "r_goblin chieftain" \
         --display "Goblin Chieftain" --set "Health=140/140/200" --set "Strength=14" \
         --skill s_Swords=60 \
         --spawnpoint s18_spawns_chieftain --level 662 --pos 2180,249.2,-1430 \
         --navmesh nm_s18_spawns_01 --count 1 --radius 60 \
         [--root DATA] [--out DIR] [--tree-mode sidecar|inplace] [--dry-run]
  python -I new_monster.py --remove OUT/_added/<label>.manifest.json

Writes (new files only, plus the two shared tables):
  xml-files/server/resource/<lower name>.xml                      cloned resource (keo.java)
  xml-files/server/resourcecontainers/monster inventory/inv_<name without r_>.xml   cloned loot (hst.java)
  xml-files/gamelogicinfo/resourcetree.xml                        + one SFListItem next to the source
  xml-files/object/spawnpoint/<spawnpoint>.xml                    (optional) spawnpoint description (auy.java)
  xml-files/zones/dynamic_objects_spawnpoints.xml                 (optional) + one SFLevelObjectSpawnPoint

Shared tables are never overwritten silently: with --out pointing at another folder a patched copy is
written there; with --out == --root the default --tree-mode sidecar writes <file>.<label>.patched next
to the original, and --tree-mode inplace keeps a .bak-<label> copy before overwriting.
A manifest under <out>/_added/ lists everything, and --remove undoes it.

Resource names contain spaces ("r_goblin scout"); quote them.  Lookups are case-insensitive
(dux.java:104-117); file names are the lower-cased resource name (hdl.java:219-238).
"""
import argparse
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import df_content_common as C  # noqa: E402

SPAWN_TEMPLATE = """<?xml version="1.0" encoding="UTF-8" standalone="no"?>
<SFSpawnPoint>
  <VersionInformation Incremental="0" Major="0" Minor="1"/>
  <Guid>
    <SFGUID NodeID="0" ObjectGuid="0" ObjectSpaceGuid="0"/>
  </Guid>
  <SpawnPointName>
    <SFString Value="{name}"/>
  </SpawnPointName>
  <Type>
    <SFString Value="STANDARD"/>
  </Type>
  <Radius>
    <SFFloat Value="{radius}"/>
  </Radius>
  <ResourceSpawnList>
    <ResourceSpawn>
      <SFResourceName>
        <SFString Value="{resource}"/>
      </SFResourceName>
      <SpawnPointResourceSpawnProbability>
        <SFInteger Value="100"/>
      </SpawnPointResourceSpawnProbability>
    </ResourceSpawn>
  </ResourceSpawnList>
  <SpawnPointMOBSNumber>
    <SpawnPointMOBSNumberMin>
      <SFInteger Value="{count}"/>
    </SpawnPointMOBSNumberMin>
    <SpawnPointMOBSNumberMax>
      <SFInteger Value="{count}"/>
    </SpawnPointMOBSNumberMax>
  </SpawnPointMOBSNumber>
  <RespawnIndividualDelay>
    <SpawnPointRespawnIndividualDelayMin>
      <SFFloat Value="{delay_min}"/>
    </SpawnPointRespawnIndividualDelayMin>
    <SpawnPointRespawnIndividualDelayMax>
      <SFFloat Value="{delay_max}"/>
    </SpawnPointRespawnIndividualDelayMax>
  </RespawnIndividualDelay>
  <SpawnPointRevengeMemory>
    <SFDouble Value="0.1"/>
  </SpawnPointRevengeMemory>
  <SFNavMesh>
    <SpawnPointNavMeshName>
      <SFString Value="{navmesh}"/>
    </SpawnPointNavMeshName>
    <SpawnPointNavMeshType>
      <SFString Value="{navmesh_type}"/>
    </SpawnPointNavMeshType>
  </SFNavMesh>
  <SpawnPointTimeDriven>
    <SFString Value="MORNING DAY EVENING NIGHT"/>
  </SpawnPointTimeDriven>
</SFSpawnPoint>
"""

TABLE_ENTRY = """        <SFLevelObjectSpawnPoint>
          <SFGUID>
            <SFGUID NodeID="3" ObjectGuid="{oguid}" ObjectSpaceGuid="{osguid}"/>
          </SFGUID>
          <Position>
            <SFVector3 X="{x}" Y="{y}" Z="{z}"/>
          </Position>
          <DescriptionFilename>
            <SFString Value="{file}"/>
          </DescriptionFilename>
        </SFLevelObjectSpawnPoint>
"""

TABLE_LEVEL = """    <Level>
      <Guid>
        <SFInteger Value="{level}"/>
      </Guid>
      <LevelObjectList>
{entry}      </LevelObjectList>
    </Level>
"""


def insert_spawn_table_entry(text, level, pos, file_name):
    """Add an SFLevelObjectSpawnPoint to the <Level> with Guid `level` (created if absent)."""
    x, y, z = pos
    lvl_pat = re.compile(r'<Level>\s*<Guid>\s*<SFInteger Value="%d"\s*/>\s*</Guid>' % level)
    m = lvl_pat.search(text)
    if m:
        end_list = text.find("</LevelObjectList>", m.end())
        if end_list < 0:
            raise C.ToolError("level %d has no </LevelObjectList>" % level)
        seg = text[m.end():end_list]
        guids = re.findall(r'<SFGUID NodeID="\d+" ObjectGuid="(\d+)" ObjectSpaceGuid="(\d+)"', seg)
        if guids:
            osguid = guids[0][1]
            oguid = max(int(g[0]) for g in guids) + 1
        else:
            osguid, oguid = "0", 10001
        entry = TABLE_ENTRY.format(oguid=oguid, osguid=osguid, x=x, y=y, z=z, file=file_name)
        # keep indentation consistent: entry goes right before </LevelObjectList>
        line_start = text.rfind("\n", 0, end_list) + 1
        return text[:line_start] + entry + text[line_start:], "added to existing level %d (ObjectGuid %s, ObjectSpaceGuid %s)" % (level, oguid, osguid)
    # new level block before the last </Group> (or before </SFLevelInfoFile>)
    anchor = text.rfind("</Group>")
    if anchor < 0:
        anchor = text.rfind("</SFLevelInfoFile>")
    if anchor < 0:
        raise C.ToolError("spawn table has neither </Group> nor </SFLevelInfoFile>")
    entry = TABLE_ENTRY.format(oguid=10001, osguid=0, x=x, y=y, z=z, file=file_name)
    block = TABLE_LEVEL.format(level=level, entry=entry)
    line_start = text.rfind("\n", 0, anchor) + 1
    return text[:line_start] + block + text[line_start:], "created new <Level> %d block" % level


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default=C.DEFAULT_ROOT)
    ap.add_argument("--out", help="output root (default: --root)")
    ap.add_argument("--source", help="existing monster resource name, e.g. \"r_goblin scout\"")
    ap.add_argument("--name", help="new resource name, e.g. \"r_goblin chieftain\" (must start with r_)")
    ap.add_argument("--display", help="Display Name / InGameName (default: name without r_, title-cased)")
    ap.add_argument("--id", type=int, help="SFValue for the tree node (default: max existing id + 1)")
    ap.add_argument("--set", action="append", help="attribute override Name=Value[/Max[/MaxMax]] (repeatable)")
    ap.add_argument("--skill", action="append", help="skill level override s_Name=Level (1..100, repeatable)")
    ap.add_argument("--description", help="SFDescription for the tree node")
    ap.add_argument("--no-loot", action="store_true", help="do not clone the monster inventory file")
    ap.add_argument("--spawnpoint", help="also create a spawnpoint description with this SpawnPointName")
    ap.add_argument("--level", type=int, help="level id (zones.xml LevelID) to register the spawnpoint in, e.g. 662 = S18")
    ap.add_argument("--pos", help="X,Y,Z world position for the spawnpoint")
    ap.add_argument("--navmesh", help="SpawnPointNavMeshName (default nm_<spawnpoint>; reuse an existing pathgraphs/nm_* to spawn today)")
    ap.add_argument("--navmesh-type", default="NORMAL")
    ap.add_argument("--radius", type=float, default=60.0)
    ap.add_argument("--count", type=int, default=1, help="SpawnPointMOBSNumber min = max")
    ap.add_argument("--delay", default="2.0,4.0", help="respawn delay min,max (minutes)")
    ap.add_argument("--tree-mode", choices=["sidecar", "inplace"], default="sidecar")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--remove", metavar="MANIFEST", help="undo a previous run")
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
        raise C.ToolError("new name must start with r_ (lft.java uses the r_ prefix everywhere)")
    display = args.display or " ".join(w.capitalize() for w in name[2:].split())
    label = "monster_" + C.slug(name)
    plan = C.Plan(root, args.out, args.tree_mode, args.dry_run, label)

    tree_path = C.find_ci(root, C.TREE_REL)
    if tree_path is None:
        raise C.ToolError("resourcetree.xml not found under %s" % root)
    tree = C.TreeText(tree_path)
    if not tree.has(args.source):
        raise C.ToolError("source '%s' is not in resourcetree.xml" % args.source)
    if tree.has(name):
        raise C.ToolError("'%s' already exists in resourcetree.xml (dux.java:236 would drop the duplicate)" % name)
    if not tree.is_under(args.source, "r_Monsters"):
        raise C.ToolError("source '%s' is not under r_Monsters; keo.java:582-584 would reject the clone as 'not a monster'" % args.source)
    source_canonical = tree.node(args.source).find("SFName/SFString").get("Value")

    src_res = C.find_ci(root, "%s/%s.xml" % (C.RES_DIR, source_canonical.lower()))
    if src_res is None:
        raise C.ToolError("source resource file %s/%s.xml not found" % (C.RES_DIR, source_canonical.lower()))
    text = C.read_text(src_res)
    if "<MonsterInfo>" not in text:
        raise C.ToolError("source has no <MonsterInfo>; it cannot be spawned (keo.java:49-56)")
    text, n = C.set_sf_value(text, "SFResourceName", "SFString", name)
    if n != 1:
        raise C.ToolError("source has no SFResourceName")
    text, _ = C.set_sf_value(text, "InGameName", "SFString", display)
    text, found = C.set_named_attribute(text, "Display Name", display)
    if not found:
        plan.note("source had no 'Display Name' string attribute; InGameName set only")
    for attr, (v, mx, mxmx) in C.parse_set_args(args.set).items():
        text, found = C.set_named_attribute(text, attr, v, mx, mxmx)
        if not found:
            raise C.ToolError("attribute '%s' is not defined in the source resource; add the block by hand" % attr)
    for it in args.skill or []:
        if "=" not in it:
            raise C.ToolError("--skill expects s_Name=Level")
        sk, lvl = it.split("=", 1)
        try:
            f = float(lvl)
        except ValueError:
            raise C.ToolError("skill level '%s' is not a number" % lvl)
        if f < 1 or f > 100:
            raise C.ToolError("skill level must be 1..100 (keo.java:787-792)")
        text, found = C.set_skill_level(text, sk, lvl)
        if not found:
            raise C.ToolError("skill '%s' not present in the source; add an <SFSkill> block by hand" % sk)
    res_rel = "%s/%s.xml" % (C.RES_DIR, name.lower())
    plan.create(res_rel, text)

    # loot inventory (hst.java:44-47: inv_<name without r_>.xml, mandatory for monsters)
    if not args.no_loot:
        src_inv = C.find_ci(root, "%s/inv_%s.xml" % (C.MONSTER_INV_DIR, source_canonical.lower()[2:]))
        inv_rel = "%s/inv_%s.xml" % (C.MONSTER_INV_DIR, name.lower()[2:])
        if src_inv is None:
            plan.note("source has no loot inventory file; writing an empty one (SFSkinningInventory is mandatory)")
            inv_text = ('<XML>\n\t<VersionInformation Major="0" Minor="1" Incremental="0" />\n'
                        '\t<SFLootInventory>\n\t</SFLootInventory>\n\t<SFSkinningInventory>\n\t</SFSkinningInventory>\n</XML>\n')
        else:
            inv_text = C.read_text(src_inv)
        plan.create(inv_rel, inv_text)

    # tree node
    new_id = args.id if args.id is not None else tree.next_id()
    if new_id in tree.values:
        raise C.ToolError("id %d is already used in the tree (dux.java:242)" % new_id)
    offset, block = tree.clone_node_text(source_canonical, name, new_id,
                                         description=args.description or ("Description of %s" % name))
    new_tree_text = tree.text[:offset] + block + tree.text[offset:]
    plan.modify(C.TREE_REL, new_tree_text, "resourcetree")
    plan.note("tree node: SFName=%s SFValue=%d inserted after '%s' (same parent, mesh %s)"
              % (name, new_id, source_canonical, tree.mesh_of(source_canonical)))

    # spawnpoint
    if args.spawnpoint:
        if args.level is None or not args.pos:
            raise C.ToolError("--spawnpoint needs --level and --pos")
        try:
            pos = tuple(float(v) for v in args.pos.split(","))
            assert len(pos) == 3
        except (ValueError, AssertionError):
            raise C.ToolError("--pos must be X,Y,Z")
        dmin, dmax = (args.delay.split(",") + ["4.0"])[:2]
        navmesh = args.navmesh or ("nm_" + args.spawnpoint)
        sp_text = SPAWN_TEMPLATE.format(name=args.spawnpoint, radius=args.radius, resource=name,
                                        count=args.count, delay_min=dmin, delay_max=dmax,
                                        navmesh=navmesh, navmesh_type=args.navmesh_type.upper())
        sp_file = args.spawnpoint + ".xml"
        plan.create("%s/%s" % (C.SPAWN_DIR, sp_file), sp_text)
        if C.find_ci(root, "pathgraphs/" + navmesh) is None:
            plan.note("navmesh pathgraphs/%s does not exist: the spawnpoint will self-destruct silently (eal.java:1110-1116) until it is generated or --navmesh names an existing one" % navmesh)
        table_path = C.find_ci(root, C.SPAWN_TABLE_REL)
        if table_path is None:
            raise C.ToolError("%s not found" % C.SPAWN_TABLE_REL)
        table_text = C.read_text(table_path)
        if re.search(r'Value="%s"' % re.escape(sp_file), table_text, re.I):
            raise C.ToolError("spawn table already references %s" % sp_file)
        table_text, how = insert_spawn_table_entry(table_text, args.level, pos, sp_file)
        plan.modify(C.SPAWN_TABLE_REL, table_text, "spawntable")
        plan.note("spawn table: " + how)

    print(plan.describe())
    mpath = plan.apply()
    if args.dry_run:
        print("dry run: nothing written")
    else:
        print("manifest: %s" % mpath)
        print("next: python -I validate_content.py --root \"%s\"   (then restart the standalone; resource files are read at first use, the tree at startup)" % plan.out)
    print("in game: /spawn_monster \"%s\"" % name)
    return 0


if __name__ == "__main__":
    sys.exit(main())
