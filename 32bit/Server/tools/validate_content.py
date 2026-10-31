#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
validate_content.py - validate the Darkfall 1.0 (build 1048) loose data tree the way the
game's own XML parsers read it.  Read-only: it never writes into the data tree.

    python -I validate_content.py [--root 32bit\\Client\\Game\\data\\dev\\dfdata]
                                  [--java Research\\Decompiles\\java_1048debug]
                                  [--show N] [--category CAT] [--list-unreferenced]
                                  [--json out.json]

What it checks (the Java file:line that enforces each rule is in docs/CONTENT_GUIDE.md):

  resourcetree   xml-files/gamelogicinfo/resourcetree.xml (gwt.java:155-300, 599-626, ca() 410-490)
                 unique names (case-insensitive) and unique integer ids, mandatory nodes, enums,
                 resource file present when SFHasResourceFile=TRUE (hdl.java:230-238 + 219-226),
                 icon file present under texture/dds/, mesh description resolvable.
  resources      xml-files/server/resource/r_*.xml (keo.java): root, version >= 0.2, SFObjectName in
                 the object-name table (kiv.java:140), SFResourceName in tree, file name = lower(name),
                 SFMeshName enum, attribute names (nc.java), SFSkill names in skilltree + skill file,
                 monsters: state manager + inventory file + MonsterInfo/KillOnSightList (auo.isValid)
                 + loot inventory inv_<name>.xml + tree ancestry under r_Monsters.
  spawnpoints    xml-files/object/spawnpoint/*.xml (auy.java:51-162) + zones/dynamic_objects_spawnpoints.xml
                 (bva.java:159-200, 450-478): mandatory nodes, resources exist / are monsters /
                 have monster info, navmesh file in pathgraphs/, level ids in zones.xml.
  loot           npc_loot_list.xml, dynamicloot/dynamiclootinfo.xml, resourcecontainers/monster inventory/*.xml
                 (hst.java:27-67, lft.java:1519-1557, 2418-2433, lnz.java:37-70).
  vendors        zones/dynamic_objects_vendors.xml -> server/vendor/vendors/*.xml (fcf.java:50,154,159)
                 -> shop inventory / training templates.
  bindstones     zones/dynamic_objects_bindstones.xml (bva.java:345-372).
  cities         zones/cities.xml -> server/city/*.xml (jkb.java:24-66, aie.java:38).
  quests         server/quests/questindex.xml -> complex/ simple/ (bhy.java:22-80, lin.java:48-60).
  skills         gamelogicinfo/skilltree.xml <-> server/skill/*.xml (bhk.java:27-62, 86-91).
  crafting       common/crafting/crafting recipes_masterfile.xml -> crafting recipes_*.xml (ibf.java:31-48,
                 69-182): result/required/ingredient names in the tree, ingredients stackable, numeric
                 ranges, skills in the skill tree, one UseInCraftingCheck, one recipe per result, and
                 whether the result resolves to a resource file (hdl.java:208-238).

Exit code: 0 = no errors (warnings allowed), 1 = errors found, 2 = could not run.
"""
import argparse
import json
import os
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
DEFAULT_ROOT = str(dfi.GAME32 / "data" / "dev" / "dfdata")
DEFAULT_JAVA = str(dfi.DECOMPILES / "java_1048debug")

# kiv.java:140 - SFObjectName table (matched case-insensitively, keo.java:er() 702-712)
OBJECT_NAMES = [
    "UNKNOWNOBJECT", "SFCUBE", "SFMIRROR", "SFCAMERA", "SFFILEMESH", "MESHOBJECT", "SFOBJECT",
    "SFLIGHT", "SFPOINTLIGHT", "SFSPOTLIGHT", "SFDIRECTIONALLIGHT", "UNKNOWNOBJECT ID 11",
    "SFSKINNEDMESH", "ANIMATEDOBJECT", "UNKNOWNOBJECT ID 14", "UNKNOWNOBJECT ID 15",
    "UNKNOWNOBJECT ID 16", "UNKNOWNOBJECT ID 17", "UNKNOWNOBJECT ID 18", "UNKNOWNOBJECT ID 19",
    "UNKNOWNOBJECT ID 20", "UNKNOWNOBJECT ID 21", "SFNON_SAVEABLE_OBJECT", "SFELEVATOR_REP",
    "SFTERRAIN_TILE", "SFMICROPHONE", "SFAUDIOOBJECT", "SFFOGOBJECT", "SFLOGICOBJECT",
    "SFOBJECTCOLLECTION", "SFPHYSICALOBJECT", "SFSENSOR", "SFCONTROLLER", "Global Fog",
    "SFWORLDGLOBALPHYSICSENVIRONMENTOBJECT", "SFWORLDGLOBALRENDEROBJECT",
    "SFWORLDPARTICLESYSTEMOBJECT", "SFRELATIONBASE", "SFMODULEOBJECTCOLLECTION", "SFMODULEOBJECT",
    "SFSTORAGEOBJECT", "SFFunctionManager", "SFINTERACTION_LOGIC_TRAINING",
    "SFINTERACTION_LOGIC_SKILL_EXTENSION", "SFINTERACTION_LOGIC_BARBER", "Vendor",
    "SFSPECIALEFFECT_STARTER_LOGIC", "SFWORLDTRI1PARTICLESYSTEMOBJECT", "Unknown ObjectID 48",
    "Unknown ObjectID 49", "Atmosphere", "Hemisphere", "Sun", "SpawnPoint Representation",
    "SFWORLDSHAPEOBJECT", "SFInventoryPlayer", "SFSKILL", "SFCLAN", "Planet", "Wind",
    "SFLOGICOBJECTDESCRIPTION", "SFOBJECTSPACE", "SFRESOURCE", "SFINVENTORY_VENDOR", "SFGIZMOOBJECT",
    "SFINTERACTION_MANAGER", "SFINTERACTION_BUY_LOGIC", "SFINTERACTION_SELL_LOGIC",
    "SFINTERACTION_QUEST_LOGIC", "SFLIGHT_MANAGER", "SFMISSILE_OBJECT", "SFFUNCTION_OBJECT",
    "SFSCRIPT_OBJECT_ROTATE_Y", "SFSPECIAL_EFFECT", "SFSPHERICAL_LIGHT", "SFENVIRONMENT_SETTINGS",
    "SFENVIRONMENT_CELESTIAL BODY", "SFENVIRONMENT_RECORD GLOBAL", "SFENVIRONMENT_RECORD POINT",
    "SFENVIRONMENT_RECORD CELESTIAL", "SFAIMONSTER", "SFENVIRONMENT_ENVIRONMENTMAP", "SFGRAPHPATH",
    "SFLivingCreature", "SFBOAT", "SFGUN", "SFMOUNT", "Rain", "Snow", "Ash", "Stardome", "Meteor Belt",
    "SFOwnedPhysicalObject", "SFGunTank", "Bindstone Representation", "SFInventoryStorage",
    "SFVendorObject", "SFParty", "SFTitleCollection", "SFBuilding", "SFClanStone", "SFChaosStone",
    "SFGreaterStone", "SFGuardTower", "SFFarm", "SFCity", "SFSPhereShapeRepresentation",
    "SFPaperdollManager", "SFStorageObjectTrading", "SFAppaeranceManager", "SFCreatureObject",
    "SFFlyingMonster", "SFGroundedMonster", "SFMonsterObject", "SFPlayerObject", "SFStorageObjectBank",
    "SFStorageObjectClanBank", "SFStorageObjectCorpse", "SFInventoryManagerForCreature",
    "SFInventoryManagerForStorage", "Guard Tower Representation", "Portal Representation",
    "Annotation Manager", "SFBindStone", "SFPortal", "SFAquaticMonster", "Environment Audio",
    "Change Starting Weapons", "SFSkillRelationManager", "SFHouse", "SFControlPoint", "SFTeleporter",
    "SFStation", "SFGenericPhysicalObject", "SFWildlifeObject", "SFAISpawnTile", "SFLocalStorageObject",
    "SFSlotMachine", "SFINTERACTION_OWNED_VENDOR_LOGIC", "SFSiegeStone", "SFGlobalEventRepresentation",
    "SFRoadObject", "SFRoadControlPointObject", "SFLocalStorageStrongBoxServer",
    "SFSoundEmitterRepresentation", "SFMovableLocalStorageObjectServer", "SFTrackFlag",
]
OBJECT_NAMES_LC = {n.lower() for n in OBJECT_NAMES}
MONSTER_OBJECT_NAMES = {"sfgroundedmonster", "sfflyingmonster", "sfaquaticmonster"}

# SFMeshObjectConstants$MeshTypes.java:10-24 (exact, case-sensitive match, line 44)
MESH_TYPES = {
    "MESH_FOR_BOAT", "MESH_FOR_CORPSE", "MESH_FOR_AQUATIC_MONSTER", "MESH_FOR_FLYING_MONSTER",
    "MESH_FOR_GROUNDED_MONSTER", "MESH_FOR_GUN", "MESH_FOR_GUNBASE", "MESH_FOR_ITEM", "MESH_FOR_MOUNT",
    "MESH_FOR_PLAYER", "MESH_FOR_LOCAL_CREATURE", "MESH_FOR_STRUCTURE", "MESH_FOR_VENDOR",
    "MESH_FOR_WARHULK", "MESH_FOR_WILDLIFE",
}
ANIMATED_MESH_TYPES = {"MESH_FOR_AQUATIC_MONSTER", "MESH_FOR_FLYING_MONSTER", "MESH_FOR_GROUNDED_MONSTER",
                       "MESH_FOR_PLAYER", "MESH_FOR_WILDLIFE"}  # MeshTypes.java:53-58 (gxq.b)
# SFInventoryConstants$ActivatableActions.java:7-17
ACTIVATABLE_ACTIONS = {
    "ACTIVATABLE_ACTION_NONE", "ACTIVATABLE_ACTION_ATTACH", "ACTIVATABLE_ACTION_BIND",
    "ACTIVATABLE_ACTION_CONSUME", "ACTIVATABLE_ACTION_OPEN", "ACTIVATABLE_ACTION_READ",
    "ACTIVATABLE_ACTION_VIEW", "ACTIVATABLE_ACTION_START_CONQUEST", "ACTIVATABLE_ACTION_START_CRAFTING",
    "ACTIVATABLE_ACTION_TELEPORT", "ACTIVATABLE_ACTION_USE",
}
# SFPaperdollConstants$LayerTypes.java:10-43
LAYER_TYPES = {
    "LAYER_UNDEFINED", "LAYER_NONE", "LAYER_AMMUNITION", "LAYER_ARMS", "LAYER_CAPE", "LAYER_ELBOW",
    "LAYER_GIRDLE", "LAYER_GLOVES", "LAYER_GREAVES", "LAYER_HELMET", "LAYER_NECK", "LAYER_PANTS",
    "LAYER_PANTSARMOR", "LAYER_RIGHT_EAR", "LAYER_RINGS", "LAYER_ROBE", "LAYER_SHIELD", "LAYER_SHIRT",
    "LAYER_SHOES", "LAYER_SHOULDERS", "LAYER_SKIRT", "LAYER_TORSO", "LAYER_WEAPON", "LAYER_BEARD",
    "LAYER_EAR", "LAYER_FACIAL_VARIATION", "LAYER_FOREHEAD", "LAYER_HAIR", "LAYER_MUSTACHE", "LAYER_NOSE",
    "LAYER_SKIN", "LAYER_TUSK", "LAYER_SKIN_COLOR", "LAYER_HAIR_COLOR",
}
NAVMESH_TYPES = {"AIR", "BIG", "GIGANTIC", "HUGE", "NORMAL", "QUADRUPED_BIG", "QUADRUPED_GIGANTIC",
                 "QUADRUPED_HUGE", "QUADRUPED_NORMAL", "UNDERWATER", "WATER_DWELLER", "WATER_FLOATER",
                 "WILDLIFE"}  # SFAINavMeshGenerator$SFAINavMeshType.java:11-23
DAY_PERIODS = {"MORNING", "DAY", "EVENING", "NIGHT"}            # SFGameTime$DayPeriods.java:11-14
SPECIAL_TYPES = {"GIANT", "NONE", "QUADRUPED"}                   # SFAIMonsterInfo$SpecialTypes.java:11-13
VISION_TYPES = {"NOCTURNAL", "MAGICVISION", "DEFAULT", "LOW_LIGHT"}  # SFAIConstants$SFAIVisionType.java:12-15


class Report:
    def __init__(self):
        self.problems = []          # (severity, category, message)
        self.counts = Counter()
        self.info = {}

    def err(self, cat, msg):
        self.problems.append(("ERROR", cat, msg))

    def warn(self, cat, msg):
        self.problems.append(("WARN", cat, msg))

    def note(self, cat, msg):
        self.problems.append(("INFO", cat, msg))


# ----------------------------------------------------------------------------- xml helpers
# These mirror jqv.java: f() = optional child (505-515), i() = mandatory child, throws (549-559),
# dJ() = <SFString Value> (159-176), dL() SFFloat, dO() SFInteger, dQ() SFBool (192-290).

def child(node, name):
    if node is None:
        return None
    for c in node:
        if c.tag == name:
            return c
    return None


def children(node, name):
    if node is None:
        return []
    return [c for c in node if c.tag == name]


def sf_value(node, kind):
    """Return the Value attribute of the first <SFString/SFFloat/SFInteger/SFBool> child, else None."""
    if node is None:
        return None
    for c in node:
        if kind == "SFBool":
            if c.tag.lower() == "sfbool":
                return c.get("Value")
        elif c.tag == kind:
            return c.get("Value")
    return None


def sf_string(node):
    return sf_value(node, "SFString")


def sf_float(node):
    v = sf_value(node, "SFFloat")
    if v is None:
        return None
    try:
        return float(v)
    except ValueError:
        return "BAD"


def sf_int(node):
    v = sf_value(node, "SFInteger")
    if v is None:
        return None
    try:
        return int(v)
    except ValueError:
        return "BAD"


def sf_bool(node):
    v = sf_value(node, "SFBool")
    if v is None:
        return None
    return v.strip().lower() == "true"   # Boolean.valueOf semantics (jqv.java:284)


def version_of(root):
    vi = root.find("VersionInformation")
    if vi is None:
        return None
    try:
        return (int(vi.get("Major", 0)), int(vi.get("Minor", 0)), int(vi.get("Incremental", 0)))
    except ValueError:
        return None


def version_ok(v, minimum):
    """hhc.b(): document version must be >= minimum (hhc.java:46-57)."""
    return v is not None and v >= minimum


def parse_xml(path, rep, cat):
    try:
        return ET.parse(path).getroot()
    except ET.ParseError as e:
        rep.err(cat, "XML parse error in %s: %s" % (path, e))
    except OSError as e:
        rep.err(cat, "cannot read %s: %s" % (path, e))
    return None


# ----------------------------------------------------------------------------- file index

class FileIndex:
    """Case-insensitive view of the data tree (the native file manager lower-cases names)."""

    def __init__(self, root, fallback=None):
        self.root = root
        self.fallback = fallback      # a second FileIndex consulted when a file is not under root
        self._dir_cache = {}
        self.mesh_by_basename = {}
        self.collision_by_basename = {}
        self.pathgraphs = set()

    def listing(self, rel_dir):
        key = rel_dir.replace("\\", "/").lower().strip("/")
        if key not in self._dir_cache:
            full = os.path.join(self.root, *key.split("/")) if key else self.root
            try:
                names = os.listdir(full)
            except OSError:
                names = []
            self._dir_cache[key] = {n.lower(): n for n in names}
        return self._dir_cache[key]

    def exists(self, rel_path):
        rel = rel_path.replace("\\", "/").replace("//", "/").strip("/")
        if not rel:
            return False
        d, _, base = rel.rpartition("/")
        if base.lower() in self.listing(d):
            return True
        return self.fallback.exists(rel_path) if self.fallback else False

    def real_path(self, rel_path):
        rel = rel_path.replace("\\", "/").replace("//", "/").strip("/")
        d, _, base = rel.rpartition("/")
        real = self.listing(d).get(base.lower())
        if real is None:
            return self.fallback.real_path(rel_path) if self.fallback else None
        return os.path.join(self.root, *([p for p in d.split("/") if p] + [real]))

    def build_binary_indexes(self):
        for sub, target in (("mesh", self.mesh_by_basename), ("collision", self.collision_by_basename)):
            top = os.path.join(self.root, sub)
            for dirpath, _dirs, files in os.walk(top):
                for f in files:
                    target.setdefault(f.lower(), os.path.join(dirpath, f))
        try:
            self.pathgraphs = {n.lower() for n in os.listdir(os.path.join(self.root, "pathgraphs"))}
        except OSError:
            self.pathgraphs = set()
        if self.fallback:
            self.fallback.build_binary_indexes()
            for k, v in self.fallback.mesh_by_basename.items():
                self.mesh_by_basename.setdefault(k, v)
            for k, v in self.fallback.collision_by_basename.items():
                self.collision_by_basename.setdefault(k, v)
            self.pathgraphs |= self.fallback.pathgraphs


# ----------------------------------------------------------------------------- resource tree

class TreeItem:
    __slots__ = ("name", "value", "parent", "children", "fields", "depth")

    def __init__(self, name, value, parent):
        self.name = name
        self.value = value
        self.parent = parent
        self.children = []
        self.fields = {}
        self.depth = 0 if parent is None else parent.depth + 1

    def ancestors(self):
        p = self.parent
        while p is not None:
            yield p
            p = p.parent

    def is_descendant_of(self, other):
        return other is not None and any(a is other for a in self.ancestors())

    def path(self):
        return " > ".join([a.name for a in reversed(list(self.ancestors()))] + [self.name])


class ResourceTree:
    """resourcetree.xml as SFListItemTree (dux.java) sees it: case-insensitive name map + id map."""

    def __init__(self):
        self.by_name = {}    # lower name -> item
        self.by_value = {}   # int -> item
        self.items = []
        self.root = None

    def get(self, name):
        if name is None:
            return None
        return self.by_name.get(name.strip().lower())

    def category(self, name):
        return self.get(name)


def load_resource_tree(fi, rep):
    tree = ResourceTree()
    rel = "xml-files/gamelogicinfo/resourcetree.xml"
    path = fi.real_path(rel)
    if path is None:
        rep.err("resourcetree", "missing %s" % rel)
        return tree
    root = parse_xml(path, rep, "resourcetree")
    if root is None:
        return tree
    if root.tag != "SFListItems":
        rep.err("resourcetree", "root element is %s, expected SFListItems (gwt.java:157-163)" % root.tag)
        return tree
    if not version_ok(version_of(root), (0, 1, 0)):
        rep.err("resourcetree", "VersionInformation must be >= 0.1 (gwt.java:154, jqv.java:149-157)")

    def common(node, parent):
        name = sf_string(child(node, "SFName"))
        value = sf_int(child(node, "SFValue"))
        order = sf_int(child(node, "SFChildOrder"))
        label = name if name else "<item at depth %d under %s>" % (0 if parent is None else parent.depth + 1,
                                                                   parent.name if parent else "root")
        if not name or not name.strip():
            rep.err("resourcetree", "SFName missing/empty (gwt.java:602-606) in %s" % label)
        if value is None or value == "BAD" or value < 0:
            rep.err("resourcetree", "SFValue missing or < 0 (gwt.java:608-612) in %s" % label)
            value = -1
        if order is None or order == "BAD" or order < 0:
            rep.err("resourcetree", "SFChildOrder missing or < 0 (gwt.java:614-618) in %s" % label)
        if child(node, "SFDescription") is None:
            rep.err("resourcetree", "SFDescription node missing (gwt.java:620, jqv.i throws) in %s" % label)
        item = TreeItem(name or label, value, parent)
        # ca(): resource-tree specific mandatory nodes (gwt.java:410-490)
        f = item.fields
        f["icon"] = sf_string(child(node, "SFIconFileName"))
        f["targeting_icon"] = sf_string(child(node, "SFTargetingIconFileName"))
        f["mesh"] = sf_string(child(node, "SFMeshFileName"))
        f["action"] = sf_string(child(node, "SFActivatableActionName"))
        f["has_file"] = sf_bool(child(node, "SFHasResourceFile"))
        f["stackable"] = sf_bool(child(node, "SFStackable"))
        f["layer"] = sf_string(child(node, "SFLayerName"))
        f["cost"] = sf_float(child(node, "SFBaseCostValue"))
        for key, tag in (("icon", "SFIconFileName"), ("targeting_icon", "SFTargetingIconFileName"),
                         ("mesh", "SFMeshFileName"), ("action", "SFActivatableActionName"),
                         ("layer", "SFLayerName")):
            if f[key] is None or not f[key].strip():
                rep.err("resourcetree", "%s missing/empty (gwt.java ca(), throws fwd) in '%s'" % (tag, item.name))
        if f["action"] and f["action"].strip().upper() not in ACTIVATABLE_ACTIONS:
            rep.err("resourcetree", "SFActivatableActionName '%s' not a known action (gwt.java:468-471) in '%s'"
                    % (f["action"], item.name))
        if f["layer"] and f["layer"].strip().upper() not in LAYER_TYPES:
            rep.err("resourcetree", "SFLayerName '%s' not a known layer (gwt.java:481-484) in '%s'"
                    % (f["layer"], item.name))
        for key, tag in (("has_file", "SFHasResourceFile"), ("stackable", "SFStackable")):
            if child(node, tag) is None:
                rep.err("resourcetree", "%s node missing (gwt.java, jqv.i throws) in '%s'" % (tag, item.name))
        if f["cost"] is None or f["cost"] == "BAD":
            if child(node, "SFBaseCostValue") is None:
                rep.err("resourcetree", "SFBaseCostValue node missing in '%s'" % item.name)
        elif f["cost"] < 0:
            rep.err("resourcetree", "SFBaseCostValue < 0 (gwt.java:486-489) in '%s'" % item.name)
        # dux.a(): duplicate detection (dux.java:235-251)
        lc = item.name.lower()
        if lc in tree.by_name:
            rep.err("resourcetree", "duplicate SFName '%s' (dux.java:236/248, node dropped)" % item.name)
        else:
            tree.by_name[lc] = item
        if value in tree.by_value:
            rep.err("resourcetree", "duplicate SFValue %d: '%s' and '%s' (dux.java:242, node dropped)"
                    % (value, tree.by_value[value].name, item.name))
        else:
            tree.by_value[value] = item
        tree.items.append(item)
        if parent is not None:
            parent.children.append(item)
        for c in children(node, "SFListItem"):
            common(c, item)
        return item

    first = children(root, "SFListItem")
    if not first:
        rep.err("resourcetree", "no SFListItem under SFListItems (gwt.java:177)")
        return tree
    if len(first) > 1:
        rep.warn("resourcetree", "%d top-level SFListItem nodes; only the first is read (gwt.java:177)" % len(first))
    tree.root = common(first[0], None)
    rep.counts["resourcetree.items"] = len(tree.items)
    rep.counts["resourcetree.r_names"] = sum(1 for i in tree.items if i.name.lower().startswith("r_"))
    rep.counts["resourcetree.with_resource_file"] = sum(1 for i in tree.items if i.fields.get("has_file"))
    rep.info["resourcetree.max_id"] = max(tree.by_value) if tree.by_value else 0
    return tree


def check_tree_files(tree, fi, rep):
    """Resource file, icon and mesh description existence for each tree node."""
    res_dir = "xml-files/server/resource"
    missing_file = 0
    for item in tree.items:
        f = item.fields
        if f.get("has_file"):
            rel = "%s/%s.xml" % (res_dir, item.name.lower())   # hdl.java:230-238 (zb) + 219-226 (lowercase)
            if not fi.exists(rel):
                missing_file += 1
                rep.err("resourcetree", "SFHasResourceFile=TRUE but %s does not exist ('%s')" % (rel, item.name))
        icon = (f.get("icon") or "").strip()
        if icon and icon.upper() != "NULL":
            if not fi.exists("texture/dds/" + icon):
                rep.warn("resourcetree", "icon texture/dds/%s not found ('%s')" % (icon.replace("//", "/"), item.name))
        ticon = (f.get("targeting_icon") or "").strip()
        if ticon and ticon.upper() != "NULL" and not fi.exists("texture/dds/" + ticon):
            rep.warn("resourcetree", "targeting icon texture/dds/%s not found ('%s')" % (ticon.replace("//", "/"), item.name))
    rep.counts["resourcetree.missing_resource_files"] = missing_file


def resolve_mesh_description(mesh_name, fi, rep, owner, animated):
    """SFMeshFileName -> description file(s) -> binary meshes.  Returns True if everything resolved.

    Animated resources (monsters, players, wildlife): avq.java:57 reads
      xml-files/object/animation/<SFMeshFileName>  (SFAnimationTemplate)
        SFWorldMeshObject -> xml/<value>  (SFObject render description)
          RenderInformation/FileName/Normal/Meshes/Set*/SFString -> mesh/** (basename lookup)
          RenderInformation/FileName/Normal/Animations/Set*/SFString -> mesh/** (.sfas)
        SFAnimationStateTemplateReference -> xml-files/object/animation/states/
        SFAnimationTransitionTemplateReference -> xml-files/object/animation/transitions/
        SFAnimationAACTemplateReference -> xml-files/object/animation/aac/
    Static resources (items, structures): xml/<SFMeshFileName with // -> />  -> Normal/SFString -> mesh/**
    """
    ok = True
    m = (mesh_name or "").strip()
    if not m or m.upper() == "NULL":
        return True
    m = m.replace("\\", "/").replace("//", "/")
    if animated:
        anim_rel = "xml-files/object/animation/" + m
        p = fi.real_path(anim_rel)
        if p is None:
            rep.err("mesh", "%s: animation template %s not found (avq.java:57)" % (owner, anim_rel))
            return False
        root = parse_xml(p, rep, "mesh")
        if root is None:
            return False
        if root.tag != "SFAnimationTemplate":
            rep.err("mesh", "%s: %s root is %s, expected SFAnimationTemplate (avq.java:37)" % (owner, anim_rel, root.tag))
            return False
        wmo = sf_string(child(root, "SFWorldMeshObject"))
        if not wmo:
            rep.err("mesh", "%s: SFWorldMeshObject missing in %s" % (owner, anim_rel))
            ok = False
        else:
            ok &= resolve_sfobject("xml/" + wmo, fi, rep, owner)
        for tag, sub in (("SFAnimationStateTemplateReference", "states"),
                         ("SFAnimationTransitionTemplateReference", "transitions"),
                         ("SFAnimationAACTemplateReference", "aac"),
                         ("SFAnimationPartTemplateReference", "parts"),
                         ("SFAnimationDistanceTimerTemplateReference", "distancetimers")):
            v = sf_string(child(root, tag))
            if v and v.strip():
                rel = "xml-files/object/animation/%s/%s" % (sub, v.strip())
                if not fi.exists(rel):
                    rep.err("mesh", "%s: %s -> %s not found" % (owner, tag, rel))
                    ok = False
        return ok
    # static
    rel = "xml/" + m
    if fi.exists(rel):
        return resolve_sfobject(rel, fi, rep, owner)
    # some tree entries name the animation template for an animated mesh even on non-animated types
    alt = "xml-files/object/animation/" + m
    if fi.exists(alt):
        return resolve_mesh_description(mesh_name, fi, rep, owner, True)
    rep.err("mesh", "%s: mesh description %s not found" % (owner, rel))
    return False


def resolve_sfobject(rel, fi, rep, owner):
    p = fi.real_path(rel)
    if p is None:
        rep.err("mesh", "%s: render description %s not found" % (owner, rel))
        return False
    root = parse_xml(p, rep, "mesh")
    if root is None:
        return False
    ok = True
    ri = root.find("RenderInformation")
    fn = ri.find("FileName") if ri is not None else None
    normal = fn.find("Normal") if fn is not None else None
    if normal is None:
        return True   # nothing we can check
    refs = []
    for grp in ("Meshes", "Animations"):
        g = normal.find(grp)
        if g is not None:
            for s in g:
                if s.tag.startswith("Set"):
                    v = sf_string(s)
                    if v:
                        refs.append(v)
    for s in children(normal, "SFString"):
        if s.get("Value"):
            refs.append(s.get("Value"))
    for r in refs:
        base = r.replace("\\", "/").rsplit("/", 1)[-1].lower()
        if base.endswith((".sfm", ".sfam", ".sfas", ".x")):
            if base not in fi.mesh_by_basename:
                rep.err("mesh", "%s: %s references mesh '%s' not found under mesh/" % (owner, rel, r))
                ok = False
            else:
                stem = base.rsplit(".", 1)[0]
                if base.endswith(".sfam"):
                    # collision scheme naming convention: collision/partial/<stem>.<static|dynamic>.*.sfc
                    has = any(k.startswith(stem + ".") for k in fi.collision_by_basename)
                    if not has:
                        rep.warn("mesh", "%s: no collision/*/%s.*.sfc for animated mesh %s" % (owner, stem, r))
    return ok


# ----------------------------------------------------------------------------- attribute names

def load_attribute_names(java_dir, rep):
    """nc.java registers every attribute as nc.a(id, "Name", datatype, ...) (nc.java:1161-1167).
    Returns {lower name: datatype} or None if the source is not available."""
    p = os.path.join(java_dir, "nc.java")
    if not os.path.isfile(p):
        rep.note("resources", "nc.java not found under %s; attribute-name validation skipped" % java_dir)
        return None
    with open(p, encoding="utf-8", errors="replace") as fh:
        txt = fh.read()
    names = {}
    for m in re.finditer(r'nc\.a\((\d+), "([^"]*)", (\d+)', txt):
        names[m.group(2).lower()] = int(m.group(3))
    rep.counts["attributes.defined_in_nc.java"] = len(names)
    return names


def attribute_type(name, attrs):
    """kkn.bP(): exact name, or 'Max <name>' (kkn.java:214-247)."""
    if attrs is None:
        return True
    lc = name.strip().lower()
    if lc in attrs:
        return attrs[lc]
    if lc.startswith("max "):
        return attrs.get(lc[4:].strip(), False)
    return False


# ----------------------------------------------------------------------------- skills

def load_skill_tree(fi, rep):
    names = {}
    leaves = set()
    rel = "xml-files/gamelogicinfo/skilltree.xml"
    p = fi.real_path(rel)
    if p is None:
        rep.err("skills", "missing %s" % rel)
        return names
    root = parse_xml(p, rep, "skills")
    if root is None:
        return names

    def walk(node):
        n = sf_string(child(node, "SFName"))
        kids = children(node, "SFListItem")
        if n:
            names[n.lower()] = n
            if not kids:
                leaves.add(n.lower())
        for c in kids:
            walk(c)
    for c in children(root, "SFListItem"):
        walk(c)
    rep.counts["skilltree.names"] = len(names)
    rep.counts["skilltree.leaves"] = len(leaves)
    names["__leaves__"] = leaves
    return names


def check_skills(fi, rep, skill_names):
    server_dir = "xml-files/server/skill"
    files = fi.listing(server_dir)
    rep.counts["skills.server_files"] = len(files)
    missing = 0
    leaves = skill_names.get("__leaves__", set())
    for lc, orig in skill_names.items():
        if not lc.startswith("s_") or lc not in leaves:
            continue   # category nodes (s_Other Skills ...) have no file by design
        if (lc + ".xml") not in files:
            missing += 1
            rep.warn("skills", "skilltree '%s' has no %s/%s.xml (bhk.java:86-91; loads fail when used)" % (orig, server_dir, lc))
    rep.counts["skills.leaf_without_server_file"] = missing
    unknown = 0
    for lc, real in files.items():
        if not lc.endswith(".xml"):
            continue
        p = os.path.join(fi.root, "xml-files", "server", "skill", real)
        root = parse_xml(p, rep, "skills")
        if root is None:
            continue
        if root.tag != "SFSkill":
            rep.err("skills", "%s root is %s, expected SFSkill (bhk.java:43)" % (real, root.tag))
            continue
        if child(root, "SFSkillClassName") is None or not sf_string(child(root, "SFSkillClassName")):
            rep.err("skills", "%s: SFSkillClassName missing/empty (bhk.java:44-47)" % real)
        n = sf_string(child(root, "SFSkillName"))
        if not n:
            rep.err("skills", "%s: SFSkillName missing" % real)
        elif n.lower() not in skill_names:
            unknown += 1
            rep.warn("skills", "%s: SFSkillName '%s' is not in skilltree.xml (unreachable: bhk.d() needs Xl.getType>0)" % (real, n))
    rep.counts["skills.file_not_in_tree"] = unknown


# ----------------------------------------------------------------------------- resources

class ResourceInfo:
    __slots__ = ("file", "name", "item", "object_name", "is_monster_object", "has_monster_info",
                 "kill_on_sight", "mesh_type", "state_manager", "inventory_file")

    def __init__(self):
        self.file = None
        self.name = None
        self.item = None
        self.object_name = None
        self.is_monster_object = False
        self.has_monster_info = False
        self.kill_on_sight = False
        self.mesh_type = None
        self.state_manager = None
        self.inventory_file = None


def check_resources(fi, rep, tree, attrs, skill_names):
    """Every xml-files/server/resource/r_*.xml through keo.java's rules."""
    res_dir = "xml-files/server/resource"
    listing = fi.listing(res_dir)
    monsters_root = tree.get("r_Monsters")
    infos = {}
    n_files = 0
    for lc, real in sorted(listing.items()):
        if not (lc.startswith("r_") and lc.endswith(".xml")):
            continue
        n_files += 1
        p = os.path.join(fi.root, "xml-files", "server", "resource", real)
        root = parse_xml(p, rep, "resources")
        if root is None:
            continue
        owner = real
        if root.tag != "SFResource":
            rep.err("resources", "%s: root is %s, expected SFResource (keo.java:46/73)" % (owner, root.tag))
            continue
        v = version_of(root)
        if not version_ok(v, (0, 2, 0)):
            rep.err("resources", "%s: VersionInformation %s < 0.2 -> 'Too old version' (keo.java:45, hLo=(0,2,0))" % (owner, v))
        info = ResourceInfo()
        info.file = real
        on = sf_string(child(root, "SFObjectName"))
        if not on or not on.strip():
            rep.err("resources", "%s: SFObjectName missing/empty (keo.java:74-75, er() 702-706)" % owner)
        elif on.strip().lower() not in OBJECT_NAMES_LC:
            rep.err("resources", "%s: SFObjectName '%s' not in object-name table -> 'Invalid ObjectType' (keo.java:707-712, 301)" % (owner, on))
        info.object_name = (on or "").strip()
        info.is_monster_object = info.object_name.lower() in MONSTER_OBJECT_NAMES
        rn = sf_string(child(root, "SFResourceName"))
        if not rn or not rn.strip():
            rep.err("resources", "%s: SFResourceName missing/empty (keo.java:449, es() 714-724)" % owner)
            continue
        info.name = rn.strip()
        item = tree.get(info.name)
        if item is None:
            rep.warn("resources", "%s: SFResourceName '%s' is not in resourcetree.xml; the file is unreachable (lookups start from the tree, hdl.java:230) and would fail with 'ResourceType is invalid' (keo.java:450-453)" % (owner, rn))
        else:
            info.item = item
            expected = item.name.lower() + ".xml"
            if lc != expected:
                rep.warn("resources", "%s: file name differs from lower(SFResourceName)='%s'; the factory only opens %s (hdl.java:230-238)" % (owner, expected, expected))
            if not item.fields.get("has_file"):
                rep.warn("resources", "%s: tree node '%s' has SFHasResourceFile=FALSE, so this file is never opened for it (hdl.java:232)" % (owner, item.name))
        q = sf_int(child(root, "SFQuantity"))
        if q is None or q == "BAD":
            rep.err("resources", "%s: SFQuantity missing (keo.java:455)" % owner)
        elif q < 0:
            rep.err("resources", "%s: SFQuantity < 0 (keo.java:457)" % owner)
        moi = child(root, "SFMeshObjectInfo")
        if moi is None:
            rep.err("resources", "%s: SFMeshObjectInfo missing (keo.java:467)" % owner)
        else:
            mn = sf_string(child(moi, "SFMeshName"))
            if not mn or not mn.strip():
                rep.err("resources", "%s: SFMeshObjectInfo/SFMeshName missing/empty (keo.java:757)" % owner)
            elif mn.strip() not in MESH_TYPES:
                rep.err("resources", "%s: SFMeshName '%s' is not a MeshTypes constant (keo.java:758-760)" % (owner, mn))
            info.mesh_type = (mn or "").strip()
        if item is not None:
            mf = (item.fields.get("mesh") or "").strip()
            if not mf:
                rep.err("resources", "%s: tree SFMeshFileName empty -> 'MeshFileName is not defined' (keo.java:462-465)" % owner)
        # attributes (kkn.java)
        if attrs is not None:
            for tag, want in (("SFFloatAttribute", 2), ("SFStringAttribute", 7), ("SFIntegerAttribute", 3),
                              ("SFBooleanAttribute", 0)):
                for a in children(root, tag):
                    an = sf_string(child(a, "SFAttributeName"))
                    if not an:
                        rep.err("resources", "%s: %s without SFAttributeName (kkn.java:256/341)" % (owner, tag))
                        continue
                    t = attribute_type(an, attrs)
                    if t is False:
                        rep.err("resources", "%s: attribute name '%s' unknown -> 'AttributeName is invalid' (kkn.java:229-246, nc.java:960-966)" % (owner, an))
                    elif t is not True and want in (2, 7) and t != want:
                        rep.err("resources", "%s: '%s' is datatype %d but used as %s (kkn.java:343-344)" % (owner, an, t, tag))
                    if child(a, "SFValue") is None:
                        rep.err("resources", "%s: %s '%s' has no SFValue (kkn.java:347)" % (owner, tag, an))
        # skills (keo.java:779-800)
        for s in children(root, "SFSkill"):
            sn = sf_string(child(s, "SFSkillName"))
            lvl = sf_float(child(s, "SFSkillLevel"))
            if not sn:
                rep.err("resources", "%s: SFSkill without SFSkillName (keo.java:781-784)" % owner)
                continue
            if lvl is None or lvl == "BAD":
                rep.err("resources", "%s: skill '%s' has no SFSkillLevel (keo.java:785)" % (owner, sn))
            elif lvl > 100 or lvl < 1:
                rep.err("resources", "%s: skill '%s' level %s outside 1..100 (keo.java:787-792)" % (owner, sn, lvl))
            if sn.lower() not in skill_names:
                rep.err("resources", "%s: skill '%s' not in skilltree.xml -> 'Skill could not be loaded' (keo.java:793-796, bhk.java:36-41)" % (owner, sn))
            elif not fi.exists("xml-files/server/skill/%s.xml" % sn.lower()):
                rep.err("resources", "%s: skill file xml-files/server/skill/%s.xml missing (bhk.java:86-91)" % (owner, sn.lower()))
        # monsters
        mi = child(root, "MonsterInfo")
        info.has_monster_info = mi is not None
        if mi is not None:
            kos = child(mi, "KillOnSightList")
            info.kill_on_sight = kos is not None
            if kos is None:
                rep.err("monsters", "%s: MonsterInfo has no KillOnSightList -> auo.isValid()=false, spawnpoints drop it silently (keo.java:321-338, auo.java:88-90, eal.java:1363-1371)" % owner)
            else:
                for rnode in children(kos, "SFResourceName"):
                    kn = sf_string(rnode)
                    if kn and tree.get(kn) is None:
                        rep.warn("monsters", "%s: KillOnSightList resource '%s' not in tree (getType=-1, keo.java:327)" % (owner, kn))
            t = sf_string(child(mi, "Type"))
            if t and t.strip().upper() not in SPECIAL_TYPES:
                rep.err("monsters", "%s: MonsterInfo/Type '%s' not GIANT/NONE/QUADRUPED (keo.java:339-342)" % (owner, t))
            vt = sf_string(child(mi, "VisionType"))
            if vt and vt.strip().upper() not in VISION_TYPES:
                rep.err("monsters", "%s: VisionType '%s' invalid (keo.java:373-376)" % (owner, vt))
            adp = sf_string(child(mi, "ActiveDayPeriods"))
            if adp:
                for w in adp.split(" "):
                    if w and w.upper() not in DAY_PERIODS:
                        rep.err("monsters", "%s: ActiveDayPeriods word '%s' invalid (keo.java:378-385)" % (owner, w))
            if item is not None and monsters_root is not None and not item.is_descendant_of(monsters_root):
                rep.err("monsters", "%s: has MonsterInfo but tree node '%s' is not under r_Monsters -> 'is not a monster' (keo.java:582-584, 599-601)" % (owner, item.name))
        if info.is_monster_object or mi is not None:
            sm = sf_string(child(root, "SFObjectStateManagerFileName"))
            info.state_manager = sm
            if not sm or not sm.strip():
                rep.err("monsters", "%s: SFObjectStateManagerFileName missing/empty (keo.java:593-596)" % owner)
            elif not fi.exists("%s/%s" % (res_dir, sm.strip())):
                rep.err("monsters", "%s: state manager %s/%s not found (keo.java:597)" % (owner, res_dir, sm))
            im = child(root, "SFInventoryManager")
            if im is None:
                rep.err("monsters", "%s: SFInventoryManager missing (keo.java:520, jqv.i throws)" % owner)
            else:
                invf = sf_string(child(im, "SFInventoryFileName"))
                info.inventory_file = invf
                if not invf or not invf.strip():
                    rep.err("monsters", "%s: SFInventoryFileName missing/empty (keo.java:912-914)" % owner)
                elif not fi.exists("%s/%s" % (res_dir, invf.strip())):
                    rep.err("monsters", "%s: inventory layout %s/%s not found (eph.java:48-49)" % (owner, res_dir, invf))
            if item is not None and monsters_root is not None and item.is_descendant_of(monsters_root):
                loot = "xml-files/server/resourcecontainers/monster inventory/inv_%s.xml" % item.name.lower()[2:]
                if not fi.exists(loot):
                    rep.err("monsters", "%s: loot inventory %s missing -> 'Parsing of lootlist ... failed' (keo.java:603-608, lft.java:1519-1526, hst.java:44-47)" % (owner, loot))
        infos[info.name.lower()] = info
    rep.counts["resources.files"] = n_files
    rep.counts["resources.monsters(MonsterInfo)"] = sum(1 for i in infos.values() if i.has_monster_info)
    return infos


def check_tree_meshes(tree, fi, rep, infos):
    """Resolve SFMeshFileName for every tree node that has a resource file (the only ones instantiated)."""
    monsters_root = tree.get("r_Monsters")
    checked = 0
    for item in tree.items:
        if not item.fields.get("has_file"):
            continue
        mesh = (item.fields.get("mesh") or "").strip()
        if not mesh or mesh.upper() == "NULL":
            continue
        info = infos.get(item.name.lower())
        animated = False
        if info is not None and info.mesh_type in ANIMATED_MESH_TYPES:
            animated = True
        elif monsters_root is not None and item.is_descendant_of(monsters_root):
            animated = True
        checked += 1
        resolve_mesh_description(mesh, fi, rep, "'%s'" % item.name, animated)
    rep.counts["mesh.descriptions_checked"] = checked


# ----------------------------------------------------------------------------- spawnpoints

def check_spawnpoints(fi, rep, tree, infos):
    sp_dir = "xml-files/object/spawnpoint"
    listing = fi.listing(sp_dir)
    monsters_root = tree.get("r_Monsters")
    spawn_files = {}
    n = 0
    for lc, real in sorted(listing.items()):
        if not lc.endswith(".xml"):
            continue
        n += 1
        p = os.path.join(fi.root, "xml-files", "object", "spawnpoint", real)
        root = parse_xml(p, rep, "spawnpoints")
        if root is None:
            continue
        owner = real
        if root.tag != "SFSpawnPoint":
            rep.err("spawnpoints", "%s: root %s, expected SFSpawnPoint (auy.java:147, lov.java:577)" % (owner, root.tag))
            continue
        name = sf_string(child(root, "SpawnPointName"))
        if not name:
            rep.err("spawnpoints", "%s: SpawnPointName missing -> 'Name Missing.Corrupted' (auy.java:57-61)" % owner)
            continue
        if child(root, "Radius") is None:
            rep.err("spawnpoints", "%s: Radius missing (auy.java:63-67)" % owner)
        rid = child(root, "RespawnIndividualDelay")
        if rid is None:
            rep.err("spawnpoints", "%s: RespawnIndividualDelay missing (auy.java:69-73)" % owner)
        else:
            for t in ("SpawnPointRespawnIndividualDelayMin", "SpawnPointRespawnIndividualDelayMax"):
                if child(rid, t) is None:
                    rep.err("spawnpoints", "%s: %s missing (auy.java:75-85)" % (owner, t))
        rsl = child(root, "ResourceSpawnList")
        spawns = children(rsl, "ResourceSpawn")
        if not spawns:
            rep.err("spawnpoints", "%s: ResourceSpawnList has no ResourceSpawn -> 'Spawn List Corrupted' (auy.java:95-99)" % owner)
        valid_mobs = 0
        resources = []
        for rs in spawns:
            rn = sf_string(child(rs, "SFResourceName"))
            prob = child(rs, "SpawnPointResourceSpawnProbability")
            if not rn or prob is None:
                rep.err("spawnpoints", "%s: ResourceSpawn needs SFResourceName and SpawnPointResourceSpawnProbability (auy.java:102-109)" % owner)
                continue
            resources.append(rn)
            item = tree.get(rn)
            if item is None:
                rep.err("spawnpoints", "%s: resource '%s' not in resourcetree.xml (auy.java:112, getType=-1 -> no monster info)" % (owner, rn))
                continue
            info = infos.get(item.name.lower())
            if info is None:
                rep.err("spawnpoints", "%s: resource '%s' has no xml-files/server/resource/%s.xml (keo.qg, auy.java:113-121)" % (owner, rn, item.name.lower()))
                continue
            if not info.has_monster_info:
                rep.err("spawnpoints", "%s: resource '%s' has no MonsterInfo node -> never registered, dropped by eal.azg (keo.java:49-56)" % (owner, rn))
                continue
            if not info.kill_on_sight:
                rep.err("spawnpoints", "%s: resource '%s' MonsterInfo lacks KillOnSightList -> invalid, dropped (eal.java:1363-1371)" % (owner, rn))
                continue
            if monsters_root is not None and not item.is_descendant_of(monsters_root):
                rep.err("spawnpoints", "%s: resource '%s' is not under r_Monsters (keo.java:582-584)" % (owner, rn))
                continue
            valid_mobs += 1
        if spawns and valid_mobs == 0:
            rep.err("spawnpoints", "%s: no valid monster left -> spawnpoint self-destructs silently (eal.java:1372-1376)" % owner)
        nm = child(root, "SFNavMesh")
        nm_name = sf_string(child(nm, "SpawnPointNavMeshName"))
        nm_type = sf_string(child(nm, "SpawnPointNavMeshType"))
        if not nm_name:
            rep.err("spawnpoints", "%s: SFNavMesh/SpawnPointNavMeshName missing -> NullPointerException in eal.hI (auy.java:126-128, eal.java:706)" % owner)
        else:
            if nm_name.lower() not in fi.pathgraphs:
                rep.warn("spawnpoints", "%s: navmesh pathgraphs/%s does not exist -> NOT_AVAILABLE, self-destruct (eal.java:1110-1116)" % (owner, nm_name.lower()))
        if not nm_type or nm_type.strip().upper() not in NAVMESH_TYPES:
            rep.err("spawnpoints", "%s: SpawnPointNavMeshType '%s' invalid (auy.java:129)" % (owner, nm_type))
        mobs = child(root, "SpawnPointMOBSNumber")
        if mobs is None or child(mobs, "SpawnPointMOBSNumberMin") is None or child(mobs, "SpawnPointMOBSNumberMax") is None:
            rep.err("spawnpoints", "%s: SpawnPointMOBSNumber/Min/Max missing (auy.java:151-162; missing nodes read as 0 = never spawns)" % owner)
        spawn_files[lc] = {"name": name, "resources": resources, "navmesh": nm_name, "navmesh_ok": bool(nm_name) and nm_name.lower() in fi.pathgraphs}
    rep.counts["spawnpoints.files"] = n
    rep.counts["spawnpoints.with_navmesh"] = sum(1 for s in spawn_files.values() if s["navmesh_ok"])
    rep.counts["pathgraphs.files"] = len(fi.pathgraphs)

    # zone table
    zone_rel = "xml-files/zones/dynamic_objects_spawnpoints.xml"
    p = fi.real_path(zone_rel)
    referenced = set()
    level_ids = load_level_ids(fi, rep)
    if p is None:
        rep.err("spawnpoints", "missing %s (bva.java:74-76)" % zone_rel)
    else:
        root = parse_xml(p, rep, "spawnpoints")
        if root is not None:
            if root.tag != "SFLevelInfoFile":
                rep.err("spawnpoints", "%s root %s, expected SFLevelInfoFile (bva.java:161-164)" % (zone_rel, root.tag))
            v = version_of(root)
            if v != (0, 1, 0):
                rep.err("spawnpoints", "%s version %s != 0.1 -> 'Vrong Version', table dropped (bva.java:167-170)" % (zone_rel, v))
            entries = 0
            missing = 0
            levels = 0
            for lvl in root.iter("Level"):
                levels += 1
                lid = sf_int(child(lvl, "Guid"))
                if level_ids and lid not in level_ids:
                    rep.warn("spawnpoints", "%s: level id %s is not in zones.xml" % (zone_rel, lid))
                lol = child(lvl, "LevelObjectList")
                for sp in children(lol, "SFLevelObjectSpawnPoint"):
                    entries += 1
                    df = sf_string(child(sp, "DescriptionFilename"))
                    if not df:
                        rep.err("spawnpoints", "%s: SFLevelObjectSpawnPoint without DescriptionFilename in level %s" % (zone_rel, lid))
                        continue
                    referenced.add(df.lower())
                    if df.lower() not in listing:
                        missing += 1
                        rep.err("spawnpoints", "%s: level %s references %s/%s which does not exist (lov.java:451-457, silent)" % (zone_rel, lid, sp_dir, df))
                    if child(sp, "Position") is None:
                        rep.err("spawnpoints", "%s: entry %s has no Position (bva.java:470-476)" % (zone_rel, df))
            rep.counts["spawntable.levels"] = levels
            rep.counts["spawntable.entries"] = entries
            rep.counts["spawntable.missing_description_files"] = missing
    unref = sorted(set(k for k in listing if k.endswith(".xml")) - referenced)
    rep.counts["spawnpoints.unreferenced_files"] = len(unref)
    rep.info["spawnpoints.unreferenced"] = unref
    return spawn_files


def load_level_ids(fi, rep):
    rel = "xml-files/zones/zones.xml"
    p = fi.real_path(rel)
    ids = set()
    if p is None:
        rep.warn("zones", "missing %s" % rel)
        return ids
    root = parse_xml(p, rep, "zones")
    if root is None:
        return ids
    zones = 0
    for z in root.iter("Zone"):
        zones += 1
        for l in z.iter("Level"):
            try:
                ids.add(int(l.get("LevelID", "0")))
            except ValueError:
                pass
    rep.counts["zones.zones"] = zones
    rep.counts["zones.level_ids"] = len(ids)
    return ids


# ----------------------------------------------------------------------------- loot

def check_item_list(node, tree, rep, owner, cat):
    """lnz.java:37-70 - SFItem ResourceName must resolve; SFRandomItem probabilities sum in (0, 1]."""
    for it in children(node, "SFItem"):
        rn = it.get("ResourceName")
        if not rn:
            rep.err(cat, "%s: SFItem without ResourceName (lnz.java:152-154)" % owner)
        elif tree.get(rn) is None:
            rep.err(cat, "%s: SFItem ResourceName '%s' not in tree -> 'ResourceName is invalid' (lnz.java:156-158)" % (owner, rn))
        try:
            if int(it.get("Quantity", "1")) < 0:
                raise ValueError
        except ValueError:
            rep.err(cat, "%s: SFItem '%s' Quantity invalid (lnz.java:165)" % (owner, rn))
    for ri in children(node, "SFRandomItem"):
        total = 0.0
        for it in children(ri, "SFItem"):
            rn = it.get("ResourceName")
            if not rn or tree.get(rn) is None:
                rep.err(cat, "%s: SFRandomItem/SFItem ResourceName '%s' invalid (lnz.java:156-158)" % (owner, rn))
            try:
                total += float(it.get("Probability", "0"))
            except ValueError:
                rep.err(cat, "%s: SFRandomItem probability not a number" % owner)
        if total <= 0.0 or total > 1.0000049999998737:
            rep.err(cat, "%s: SFRandomItem probability sum %.4f outside (0,1] -> 'ProbabilitySum is invalid' (lnz.java:62-64)" % (owner, total))


def check_loot(fi, rep, tree):
    monsters_root = tree.get("r_Monsters")
    inv_dir = "xml-files/server/resourcecontainers/monster inventory"
    listing = fi.listing(inv_dir)
    n = 0
    for lc, real in sorted(listing.items()):
        if not lc.endswith(".xml"):
            continue
        n += 1
        owner = "monster inventory/" + real
        # lft.rw/rB: inv_<x>.xml -> r_<x> must exist and be a monster (lft.java:1545-1557, 2418-2433)
        if not lc.startswith("inv_"):
            rep.warn("loot", "%s: file name does not start with inv_ (lft.java:2423-2425, 'invalid monster inventoryfile')" % owner)
        else:
            rn = "r_" + lc[4:-4]
            item = tree.get(rn)
            if item is None:
                rep.warn("loot", "%s: no tree resource '%s' for this file (lft.java:2431-2432 -> bwW() skips it)" % (owner, rn))
            elif monsters_root is not None and not item.is_descendant_of(monsters_root):
                rep.warn("loot", "%s: '%s' is not under r_Monsters (lft.java:1555-1557)" % (owner, rn))
        p = os.path.join(fi.root, "xml-files", "server", "resourcecontainers", "monster inventory", real)
        root = parse_xml(p, rep, "loot")
        if root is None:
            continue
        if root.tag != "XML":
            rep.err("loot", "%s: root %s, expected XML (hst.java:50)" % (owner, root.tag))
            continue
        if not version_ok(version_of(root), (0, 1, 0)):
            rep.err("loot", "%s: VersionInformation < 0.1 (hst.java:49)" % owner)
        skin = child(root, "SFSkinningInventory")
        if skin is None:
            rep.err("loot", "%s: SFSkinningInventory missing (mandatory, hst.java:57)" % owner)
        else:
            check_item_list(skin, tree, rep, owner, "loot")
        loot = child(root, "SFLootInventory")
        if loot is not None:
            check_item_list(loot, tree, rep, owner, "loot")
    rep.counts["loot.monster_inventory_files"] = n
    for rel in ("xml-files/server/resource/npc_loot_list.xml", "xml-files/server/dynamicloot/dynamiclootinfo.xml"):
        p = fi.real_path(rel)
        if p is None:
            rep.warn("loot", "missing %s" % rel)
            continue
        root = parse_xml(p, rep, "loot")
        if root is None:
            continue
        cnt = 0
        for ri in root.iter("SFResourceItem"):
            cnt += 1
            rn = sf_string(child(ri, "SFResourceName"))
            f = sf_string(child(ri, "SFFile"))
            if rn and tree.get(rn) is None:
                rep.err("loot", "%s: SFResourceName '%s' not in tree" % (rel, rn))
            if f and not fi.exists("%s/%s" % (inv_dir, f)):
                rep.err("loot", "%s: SFFile %s not found in %s" % (rel, f, inv_dir))
        rep.counts["loot.%s.entries" % os.path.basename(rel)] = cnt
    # chest / shop / treasure map inventories: only check item names resolve
    for sub in ("chest inventory", "treasure map inventory"):
        d = "xml-files/server/resourcecontainers/" + sub
        cnt = 0
        for lc, real in fi.listing(d).items():
            if not lc.endswith(".xml"):
                continue
            cnt += 1
            root = parse_xml(os.path.join(fi.root, *d.split("/"), real), rep, "loot")
            if root is None:
                continue
            for inv in root.iter():
                if inv.tag in ("SFLootInventory", "SFSkinningInventory", "SFChestInventory", "SFInventory"):
                    check_item_list(inv, tree, rep, sub + "/" + real, "loot")
        rep.counts["loot.%s.files" % sub.replace(" ", "_")] = cnt


# ----------------------------------------------------------------------------- vendors

def check_vendors(fi, rep, tree, skill_names):
    vend_dir = "xml-files/server/vendor/vendors"
    shop_dir = "xml-files/server/resourcecontainers/shop inventory"
    train_dir = "xml-files/server/vendor/trainingtemplates"
    behav_dir = "xml-files/server/vendor/vendorbehaviortemplates"
    listing = fi.listing(vend_dir)
    referenced = set()
    rel = "xml-files/zones/dynamic_objects_vendors.xml"
    p = fi.real_path(rel)
    if p is None:
        rep.warn("vendors", "missing %s (bva.java:57-59)" % rel)
    else:
        root = parse_xml(p, rep, "vendors")
        if root is not None:
            if version_of(root) != (0, 1, 0):
                rep.err("vendors", "%s version != 0.1 (bva.java:167-170)" % rel)
            cnt = 0
            for e in root.iter("SFLevelObjectInteraction"):
                cnt += 1
                df = sf_string(child(e, "DescriptionFilename"))
                if not df:
                    rep.err("vendors", "%s: SFLevelObjectInteraction without DescriptionFilename" % rel)
                    continue
                referenced.add(df.lower())
                if df.lower() not in listing:
                    rep.err("vendors", "%s: %s/%s does not exist (fcf.java:50)" % (rel, vend_dir, df))
            rep.counts["vendors.placed"] = cnt
    n = 0
    for lc, real in sorted(listing.items()):
        if not lc.endswith(".xml"):
            continue
        n += 1
        owner = "vendors/" + real
        root = parse_xml(os.path.join(fi.root, *vend_dir.split("/"), real), rep, "vendors")
        if root is None:
            continue
        if root.tag != "SFInteractionTemplate":
            rep.err("vendors", "%s: root %s, expected SFInteractionTemplate (jq.java:61)" % (owner, root.tag))
            continue
        inter = child(root, "SFInteraction")
        if inter is None:
            rep.err("vendors", "%s: SFInteraction missing (jq.java:67)" % owner)
            continue
        rf = sf_string(child(inter, "InteractionResourceFile"))
        if not rf or tree.get(rf) is None:
            rep.err("vendors", "%s: InteractionResourceFile '%s' not in tree (fcf.java:96)" % (owner, rf))
        for inv in children(child(inter, "InteractionBuySellInventoryList"), "InteractionBuySellInventoryFile"):
            f = sf_string(inv)
            if f and not fi.exists("%s/%s" % (shop_dir, f)):
                rep.err("vendors", "%s: shop inventory %s/%s missing (fcf.java:154)" % (owner, shop_dir, f))
        for tr in children(child(inter, "TrainingList"), "TrainingItem"):
            f = sf_string(tr)
            if f and not fi.exists("%s/%s" % (train_dir, f)):
                rep.err("vendors", "%s: training template %s/%s missing (fcf.java:159)" % (owner, train_dir, f))
        for b in children(child(inter, "VendorBehaviorList"), "VendorBehaviorTemplate"):
            f = sf_string(b)
            if f and not fi.exists("%s/%s" % (behav_dir, f)):
                rep.warn("vendors", "%s: behaviour template %s/%s missing" % (owner, behav_dir, f))
    rep.counts["vendors.files"] = n
    rep.counts["vendors.unreferenced_files"] = len([k for k in listing if k.endswith(".xml") and k not in referenced])
    # shop inventories
    cnt = 0
    for lc, real in fi.listing(shop_dir).items():
        if not lc.endswith(".xml"):
            continue
        cnt += 1
        root = parse_xml(os.path.join(fi.root, *shop_dir.split("/"), real), rep, "vendors")
        if root is None:
            continue
        if root.tag != "SFInteractionInventory":
            rep.err("vendors", "shop inventory/%s: root %s, expected SFInteractionInventory (eph.java:105)" % (real, root.tag))
            continue
        for ir in children(root, "SFItemRepresentation"):
            rn = sf_string(child(ir, "SFResourceName"))
            if not rn or tree.get(rn) is None:
                rep.err("vendors", "shop inventory/%s: SFResourceName '%s' invalid (eph.java:154-161)" % (real, rn))
    rep.counts["vendors.shop_inventories"] = cnt
    cnt = 0
    for lc, real in fi.listing(train_dir).items():
        if not lc.endswith(".xml"):
            continue
        cnt += 1
        root = parse_xml(os.path.join(fi.root, *train_dir.split("/"), real), rep, "vendors")
        if root is None:
            continue
        for sk in root.iter("SkillName"):
            if sk.text and sk.text.strip().lower() not in skill_names:
                rep.err("vendors", "trainingtemplates/%s: SkillName '%s' not in skilltree (eph.java:246-248)" % (real, sk.text.strip()))
    rep.counts["vendors.training_templates"] = cnt


# ----------------------------------------------------------------------------- bindstones / cities / quests

def check_crafting(fi, rep, tree, skill_names):
    """ibf.java: masterfile (31-48) -> recipe files (C(), 50-67) -> de() 69-127 / a() 129-146 / df() 148-182 / dg()."""
    cat = "crafting"
    base = "xml-files/common/crafting"
    rel = base + "/crafting recipes_masterfile.xml"
    p = fi.real_path(rel)
    if p is None:
        rep.warn(cat, "missing %s (ibf.java:31)" % rel)
        return
    root = parse_xml(p, rep, cat)
    if root is None:
        return
    if not version_ok(version_of(root), (0, 1, 0)):
        rep.err(cat, "%s: VersionInformation < 0.1 (ibf.java:32)" % rel)
    living = tree.get("r_Living Creatures")          # lft.kYb (lft.java:542), ibf.java:95
    files = 0
    recipes = 0
    results_no_file = []
    seen_per_skill = defaultdict(set)                  # euj.rA(skill) map: one recipe per result (ibf.java:64)
    for fn in root.iter("FileName"):
        name = sf_string(fn)
        if not name or not name.strip():
            rep.err(cat, "%s: FileName node without value (ibf.java:35)" % rel)
            continue
        skill_key = (fn.get("SkillName") or "").strip().lower() or "__default__"
        if skill_key != "__default__" and skill_key not in skill_names:
            rep.err(cat, "%s: FileName SkillName '%s' not in skilltree (ibf.java:41)" % (rel, fn.get("SkillName")))
        frel = "%s/%s" % (base, name.strip())
        fp = fi.real_path(frel)
        if fp is None:
            rep.err(cat, "%s: recipe file %s does not exist (ibf.java:43-44)" % (rel, frel))
            continue
        files += 1
        owner = "crafting/" + name.strip()
        r = parse_xml(fp, rep, cat)
        if r is None:
            continue
        if not version_ok(version_of(r), (0, 1, 0)):
            rep.err(cat, "%s: VersionInformation < 0.1 (ibf.java:53)" % owner)
        for rec in r.iter("SFRecipe"):
            recipes += 1
            rn = (rec.get("ResourceName") or "").strip()
            if not rn:
                rep.err(cat, "%s: SFRecipe without ResourceName (ibf.java:70-72)" % owner)
                continue
            item = tree.get(rn)
            if item is None:
                rep.err(cat, "%s: recipe ResourceName '%s' not in tree -> 'ResourceName is invalid' (ibf.java:73-75)" % (owner, rn))
            else:
                if rn.lower() in seen_per_skill[skill_key]:
                    rep.err(cat, "%s: a crafting recipe for '%s' already exists (ibf.java:64-66, arb)" % (owner, rn))
                seen_per_skill[skill_key].add(rn.lower())
                # hdl.zb(): the first ancestor (or self) with SFHasResourceFile decides the file (hdl.java:208-216)
                holder = item
                while holder is not None and not holder.fields.get("has_file"):
                    holder = holder.parent
                if holder is None or not fi.exists("xml-files/server/resource/%s.xml" % holder.name.lower()):
                    results_no_file.append(rn)
                    rep.err(cat, "%s: recipe result '%s' has no resource file -> crafting it creates a null object (hdl.java:219-238)" % (owner, rn))
            try:
                if int(rec.get("Quantity", "0")) <= 0:
                    rep.err(cat, "%s: '%s' Quantity must be > 0 (ibf.java:76-78)" % (owner, rn))
            except ValueError:
                rep.err(cat, "%s: '%s' Quantity not an integer (ibf.java:76)" % (owner, rn))
            try:
                d = float(rec.get("Difficulty", "0"))
                if d < -1.0 or d > 1.0:
                    rep.err(cat, "%s: '%s' Difficulty %s outside [-1,1] (ibf.java:80-82)" % (owner, rn, rec.get("Difficulty")))
            except ValueError:
                rep.err(cat, "%s: '%s' Difficulty not a number (ibf.java:80)" % (owner, rn))
            try:
                if float(rec.get("DurationMultiplier", "0")) <= 0.0:
                    rep.err(cat, "%s: '%s' DurationMultiplier must be > 0 (ibf.java:84-86)" % (owner, rn))
            except ValueError:
                rep.err(cat, "%s: '%s' DurationMultiplier not a number (ibf.java:84)" % (owner, rn))
            rr = (rec.get("RequiredResourceName") or "").strip()
            if not rr:
                rep.err(cat, "%s: '%s' RequiredResourceName missing (ibf.java:88-90)" % (owner, rn))
            else:
                ri = tree.get(rr)
                if ri is None:
                    rep.err(cat, "%s: '%s' RequiredResourceName '%s' not in tree (ibf.java:92-94)" % (owner, rn, rr))
                elif living is not None and ri is not living and not ri.is_descendant_of(living):
                    rep.err(cat, "%s: '%s' RequiredResource '%s' is not a r_Living Creatures (ibf.java:95-97)" % (owner, rn, rr))
            flagged = 0
            for sk in children(rec, "SFRequiredSkill"):
                sn = (sk.get("SkillName") or "").strip()
                if not sn or sn.lower() not in skill_names:
                    rep.err(cat, "%s: '%s' SkillName '%s' not in skilltree (ibf.java dg())" % (owner, rn, sn))
                if (sk.get("UseInCraftingCheck") or "").strip().lower() == "true":
                    flagged += 1
            if flagged > 1:
                rep.err(cat, "%s: '%s' more than one SFRequiredSkill with UseInCraftingCheck=true (ibf.java:117-119)" % (owner, rn))
            ings = children(rec, "SFIngredient")
            if not ings:
                rep.err(cat, "%s: '%s' has no SFIngredient (ibf.java:131-133, arb)" % (owner, rn))
            for ing in ings:
                inm = (ing.get("ResourceName") or "").strip()
                ii = tree.get(inm) if inm else None
                if ii is None:
                    rep.err(cat, "%s: '%s' ingredient '%s' not in tree (ibf.java:152-156)" % (owner, rn, inm))
                else:
                    if not ii.fields.get("stackable"):
                        rep.err(cat, "%s: '%s' ingredient '%s' is not stackable (ibf.java:180-182)" % (owner, rn, inm))
                    holder = ii
                    while holder is not None and not holder.fields.get("has_file"):
                        holder = holder.parent
                    if holder is None or not fi.exists("xml-files/server/resource/%s.xml" % holder.name.lower()):
                        rep.err(cat, "%s: '%s' ingredient '%s' has no resource file (cannot exist in a backpack)" % (owner, rn, inm))
                try:
                    if int(ing.get("Quantity", "0")) <= 0:
                        rep.err(cat, "%s: '%s' ingredient '%s' Quantity must be > 0 (ibf.java:160-162)" % (owner, rn, inm))
                except ValueError:
                    rep.err(cat, "%s: '%s' ingredient '%s' Quantity not an integer" % (owner, rn, inm))
                try:
                    fl = float(ing.get("FractionLoss", "0"))
                    if fl < 0.0 or fl > 10.0:
                        rep.err(cat, "%s: '%s' ingredient '%s' FractionLoss outside [0,10] (ibf.java:164-166)" % (owner, rn, inm))
                except ValueError:
                    rep.err(cat, "%s: '%s' ingredient '%s' FractionLoss not a number" % (owner, rn, inm))
    rep.counts["crafting.recipe_files"] = files
    rep.counts["crafting.recipes"] = recipes
    rep.counts["crafting.results_without_resource_file"] = len(results_no_file)


def check_bindstones(fi, rep, tree):
    rel = "xml-files/zones/dynamic_objects_bindstones.xml"
    p = fi.real_path(rel)
    if p is None:
        rep.warn("bindstones", "missing %s (bva.java:91-93)" % rel)
        return
    root = parse_xml(p, rep, "bindstones")
    if root is None:
        return
    if version_of(root) != (0, 1, 0):
        rep.err("bindstones", "%s version != 0.1 (bva.java:167-170)" % rel)
    cnt = 0
    for b in root.iter("SFLevelObjectBindstone"):
        cnt += 1
        rn = sf_string(child(b, "SFResourceName"))
        nm = sf_string(child(b, "SFName"))
        item = tree.get(rn)
        if item is None:
            rep.err("bindstones", "%s: bindstone '%s' resource '%s' not in tree (bva.java:347-351)" % (rel, nm, rn))
        elif not item.fields.get("has_file") and not fi.exists("xml-files/server/resource/%s.xml" % item.name.lower()):
            rep.warn("bindstones", "%s: bindstone resource '%s' has no resource file" % (rel, rn))
        if child(b, "Position") is None:
            rep.err("bindstones", "%s: bindstone '%s' has no Position" % (rel, nm))
    rep.counts["bindstones.placed"] = cnt


def check_cities(fi, rep, tree):
    rel = "xml-files/zones/cities.xml"
    p = fi.real_path(rel)
    if p is None:
        rep.warn("cities", "missing %s (jkb.java:26)" % rel)
        return
    root = parse_xml(p, rep, "cities")
    if root is None:
        return
    if root.tag != "SFCityList":
        rep.err("cities", "%s root %s, expected SFCityList (jkb.java:44)" % (rel, root.tag))
        return
    if version_of(root) != (0, 1, 0):
        rep.err("cities", "%s version != 0.1 -> empty list (jkb.java:49-51)" % rel)
    city_dir = "xml-files/server/city"
    cnt = 0
    for c in children(root, "City"):
        cnt += 1
        f = c.get("Filename")
        if not f:
            rep.err("cities", "%s: City without Filename attribute (jkb.java:55-60)" % rel)
            continue
        cp = fi.real_path("%s/%s" % (city_dir, f))
        if cp is None:
            rep.err("cities", "%s: %s/%s missing (aie.java:38)" % (rel, city_dir, f))
            continue
        croot = parse_xml(cp, rep, "cities")
        if croot is None:
            continue
        if croot.tag != "SFCity":
            rep.err("cities", "%s: root %s, expected SFCity" % (f, croot.tag))
            continue
        for a in ("Name", "PowerLevel", "Radius", "Type"):
            if croot.get(a) is None:
                rep.err("cities", "%s: SFCity attribute %s missing (aie.java:63-77)" % (f, a))
        if child(croot, "SFPosition") is None:
            rep.err("cities", "%s: SFPosition missing (aie.java:82)" % f)
        for e in croot.iter("ElementInfo"):
            rn = e.get("ResourceTypeName")
            if rn and tree.get(rn) is None:
                rep.err("cities", "%s: ElementInfo ResourceTypeName '%s' not in tree" % (f, rn))
            for pr in e.iter("SFPair"):
                r2 = pr.get("Resource")
                if r2 and tree.get(r2) is None:
                    rep.err("cities", "%s: PreReq Resource '%s' not in tree" % (f, r2))
    rep.counts["cities.listed"] = cnt
    rep.counts["cities.files_on_disk"] = len([k for k in fi.listing(city_dir) if k.endswith(".xml")])


def check_quests(fi, rep, tree):
    rel = "xml-files/server/quests/questindex.xml"
    p = fi.real_path(rel)
    if p is None:
        rep.warn("quests", "missing %s (bhy.java:22-27: no quests loaded)" % rel)
        return
    root = parse_xml(p, rep, "quests")
    if root is None:
        return
    if root.tag != "QuestIndex":
        rep.err("quests", "%s root %s, expected QuestIndex (bhy.java:33)" % (rel, root.tag))
        return
    if version_of(root) != (0, 1, 0):
        rep.err("quests", "%s version != 0.1 -> no quests (bhy.java:38-41)" % rel)
    listed = 0
    for kind, sub in (("ComplexQuest", "complex"), ("SimpleQuest", "simple")):
        for q in root.iter(kind):
            listed += 1
            f = q.get("Filename")
            qp = fi.real_path("xml-files/server/quests/%s/%s" % (sub, f or ""))
            if qp is None:
                rep.err("quests", "%s: %s %s missing under quests/%s (lin.java:56-60)" % (rel, kind, f, sub))
                continue
            qroot = parse_xml(qp, rep, "quests")
            if qroot is None:
                continue
            for r in qroot.iter("Reward"):
                rn = r.findtext("ResourceName")
                if rn and tree.get(rn) is None:
                    rep.err("quests", "%s: Reward ResourceName '%s' not in tree" % (f, rn))
            for t in qroot.iter("SFResourceAndQuantity"):
                rn = t.findtext("ResourceName")
                if rn and tree.get(rn) is None:
                    rep.err("quests", "%s: TargetedResources ResourceName '%s' not in tree" % (f, rn))
    rep.counts["quests.indexed"] = listed
    rep.counts["quests.simple_files_on_disk"] = len([k for k in fi.listing("xml-files/server/quests/simple") if k.endswith(".xml")])
    rep.counts["quests.complex_files_on_disk"] = len([k for k in fi.listing("xml-files/server/quests/complex") if k.endswith(".xml")])


# ----------------------------------------------------------------------------- main

def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default=DEFAULT_ROOT, help="data root (default %s)" % DEFAULT_ROOT)
    ap.add_argument("--java", default=DEFAULT_JAVA, help="decompiled Java dir, used for nc.java attribute names")
    ap.add_argument("--fallback-root", help="second data root for files missing under --root (validate a partial scratch copy against the real tree)")
    ap.add_argument("--show", type=int, default=40, help="max problems to print per category (default 40, 0 = all)")
    ap.add_argument("--category", action="append", help="only print these categories (repeatable)")
    ap.add_argument("--list-unreferenced", action="store_true", help="print unreferenced spawn files")
    ap.add_argument("--json", help="write full report to this JSON file")
    args = ap.parse_args(argv)

    if not os.path.isdir(args.root):
        print("data root not found: %s" % args.root, file=sys.stderr)
        return 2
    rep = Report()
    fb = FileIndex(args.fallback_root) if args.fallback_root else None
    fi = FileIndex(args.root, fb)
    fi.build_binary_indexes()
    rep.counts["mesh.binary_files"] = len(fi.mesh_by_basename)
    rep.counts["collision.binary_files"] = len(fi.collision_by_basename)

    tree = load_resource_tree(fi, rep)
    check_tree_files(tree, fi, rep)
    attrs = load_attribute_names(args.java, rep)
    skill_names = load_skill_tree(fi, rep)
    check_skills(fi, rep, skill_names)
    infos = check_resources(fi, rep, tree, attrs, skill_names)
    check_tree_meshes(tree, fi, rep, infos)
    check_spawnpoints(fi, rep, tree, infos)
    check_loot(fi, rep, tree)
    check_vendors(fi, rep, tree, skill_names)
    check_crafting(fi, rep, tree, skill_names)
    check_bindstones(fi, rep, tree)
    check_cities(fi, rep, tree)
    check_quests(fi, rep, tree)

    errors = [p for p in rep.problems if p[0] == "ERROR"]
    warns = [p for p in rep.problems if p[0] == "WARN"]
    print("== validate_content: %s" % args.root)
    print("-- counts")
    for k in sorted(rep.counts):
        print("   %-45s %d" % (k, rep.counts[k]))
    for k in sorted(rep.info):
        if k != "spawnpoints.unreferenced":
            print("   %-45s %s" % (k, rep.info[k]))
    print("-- problems: %d errors, %d warnings" % (len(errors), len(warns)))
    by_cat = defaultdict(list)
    for sev, cat, msg in rep.problems:
        by_cat[cat].append((sev, msg))
    for cat in sorted(by_cat):
        if args.category and cat not in args.category:
            continue
        items = by_cat[cat]
        ne = sum(1 for s, _ in items if s == "ERROR")
        nw = sum(1 for s, _ in items if s == "WARN")
        print("   [%s] %d errors, %d warnings" % (cat, ne, nw))
        shown = items if args.show == 0 else items[:args.show]
        for sev, msg in shown:
            print("      %-5s %s" % (sev, msg))
        if len(items) > len(shown):
            print("      ... %d more (use --show 0 or --json)" % (len(items) - len(shown)))
    if args.list_unreferenced:
        print("-- unreferenced spawn description files:")
        for f in rep.info.get("spawnpoints.unreferenced", []):
            print("   " + f)
    if args.json:
        with open(args.json, "w", encoding="utf-8") as fh:
            json.dump({"root": args.root, "counts": rep.counts, "info": rep.info,
                       "problems": [{"severity": s, "category": c, "message": m} for s, c, m in rep.problems]},
                      fh, indent=1)
        print("-- json written to %s" % args.json)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
