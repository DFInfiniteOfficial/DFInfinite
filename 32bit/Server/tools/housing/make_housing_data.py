r"""Player housing data for a Darkfall 1048 data tree (Darkfall Infinite, 2026-10-23). Idempotent.

    python -X utf8 -I make_housing_data.py <dfdata_root> [--dry]

<dfdata_root> holds xml-files\ (home: 32bit\Client\Game\data\dev\dfdata, VPS: /opt/dfi/data/dev/dfdata).
Every changed file is backed up once as <file>.orig-2026-10-23-housing. See Source/notes/housing_impl.md.

The 1048 data holds exactly ONE player village with ONE house plot: server/playervillage/chilbourne.xml
(r_Village Control Point + an r_house_01 plot = cottage base r_House_01_Base). No plot is added here. What is changed:

  1. villages   zones/playervillages.xml lists chilbourne.xml (it was an empty placeholder written by our dbgate setup
                on 2026-10-20, so the gld never created the village and its plot).
  2. guids      chilbourne.xml gets the ObjectSpaceGuid / Guid nodes the 1048 parser (gep.s / gep.by) reads (the file is
                an older format without them: jqv.dO(null) = 0, so the village and every element got GUID (0,0,0)).
                Element GUIDs are what the stored village matches its houses by (ajh.b: idv.iLX == azv.aj()), so they
                are fixed numbers: village (0,1,1), control point (0,1,2), cottage plot (0,1,3).
  3. upgrades   server/playerhouse/houseupgradedefinitions.xml did not exist (byk loads it in its constructor; null =
                NullPointerException at the first house upgrade, so no door, no safe, no furniture). Reconstructed from
                the data that is there: the buildable items (r_Buildables, "<X> Item"), the extension objects they
                become (r_Player House Structures, "<X>") and the attach points of each house mesh
                (gamelogicinfo/attachpoints.xml, "AttachPoint House ..."). An item is offered for a house type only if
                that house mesh has its attach point.
  4. vendor     no vendor sold deeds or buildables (they only appear in a GM test kit). Edwin the Merchant in
                Chilbourne (s21) gets a second shop list inv_player_housing.xml: the cottage deed plus the buildables a
                cottage can take, at the resource tree's base cost (deed 100 gold, door / safe 10, decor 20, crafting 50).
"""
import math
import os
import re
import shutil
import sys

SUFFIX = ".orig-2026-10-23-housing"
MARK = "<!-- [housing 2026-10-23] Source/tools/housing/make_housing_data.py, Source/notes/housing_impl.md -->"

# item -> (extension, [attach point preferences]); the first attach point the house mesh has is used
HOUSE_TYPES = {"r_House_01": "playerhouse_house_01.xml", "r_House_02": "playerhouse_house_02.xml",
               "r_House_03": "playerhouse_house_03.xml", "r_House_04": "playerhouse_house_04.xml",
               "r_House_05": "playerhouse_house_05.xml"}
AP = "AttachPoint House "
def misc(*n): return [AP + "Internal Misc %d" % i for i in n]
UPGRADES = [
    ("r_Front Door", "r_House Door", [AP + "Door Closed"]),
    ("r_Player House Safe Item", "r_Player House Safe", [AP + "Bank 1"]),
    ("r_Small Anvil Item", "r_Small Anvil", [AP + "Crafting Station"]),
    ("r_Small Enchantment Station Item", "r_Small Enchantment Station", [AP + "Crafting Station"]),
    ("r_Small Oven Item", "r_Small Oven", [AP + "Crafting Station"]),
    ("r_Small Workbench Item", "r_Small Workbench", [AP + "Crafting Station"]),
    ("r_House Tenant Extension_1 Item", "r_House Tenant Extension_1", [AP + "Bed 1"]),
    ("r_House Tenant Extension_2 Item", "r_House Tenant Extension_2", [AP + "Bed 1"]),
    ("r_Weather Vane Item", "r_Weather Vane", [AP + "Ridge Element"]),
    ("r_Small Golden Spire Item", "r_Small Golden Spire", [AP + "Ridge Element"]),
    ("r_Solar Sphere Item", "r_Solar Sphere", [AP + "Magical Element"]),
    ("r_Fountain Item", "r_Fountain", [AP + "External Element"]),
    ("r_Silver Birch Item", "r_Silver Birch", [AP + "External Element"]),
    ("r_Dragon Pillar Item", "r_Dragon Pillar", [AP + "External Misc 1", AP + "External Element"]),
    ("r_Flame Carrier Statue Item", "r_Flame Carrier Statue", [AP + "External Misc 1", AP + "External Element"]),
]
for g in ("Archangelica", "Baneberry", "Hellbore", "Herb", "Mandrake", "Snakeweed"):
    UPGRADES.append(("r_%s Garden Item" % g, "r_%s Garden" % g, [AP + "Herb Garden"]))
for a in ("Badger", "Bear", "Deer", "Goat", "Lion", "Minotaur", "Tiger", "Wolf"):
    UPGRADES.append(("r_Mounted %s Head Item" % a, "r_Mounted %s Head" % a, [AP + "Animal Head 1"]))
for p in ("Fly with Me", "Lady Grey", "The Golden Talon", "The Wax Dragon"):           # big paintings
    UPGRADES.append(("r_%s Item" % p, "r_" + p, [AP + "Painting 1"]))
for p in ("Niflheim Homestead", "The Clearing", "Yssam Sunset", "In the Eyes of Nature"):  # small paintings
    UPGRADES.append(("r_%s Item" % p, "r_" + p, [AP + "Painting 2", AP + "Painting 1"]))
for i in range(1, 5):
    UPGRADES.append(("r_Tapestry Big_0%d Item" % i, "r_Tapestry Big_0%d" % i, [AP + "Wall Tapestry 1"]))
    UPGRADES.append(("r_Tapestry Small_0%d Item" % i, "r_Tapestry Small_0%d" % i, [AP + "Wall Tapestry 2", AP + "Wall Tapestry 1"]))
for i in range(1, 5):
    UPGRADES.append(("r_Carpet_0%d Item" % i, "r_Carpet_0%d" % i, misc(1)))
for n in ("Small Table and Chairs", "Oak Table and Chairs"):
    UPGRADES.append(("r_%s Item" % n, "r_" + n, misc(2, 1)))
for n in ("Bookshelf", "Large Bookshelf", "Cupboard", "Oak Cupboard"):
    UPGRADES.append(("r_%s Item" % n, "r_" + n, misc(3, 2, 1)))
for n in ("Bar Counter", "Large Bar Counter"):
    UPGRADES.append(("r_%s Item" % n, "r_" + n, misc(4, 3, 2, 1)))
for n in ("Assorted Flowers", "Bench with Plants", "Flower Pot Arrangement", "Potted Palm"):
    UPGRADES.append(("r_%s Item" % n, "r_" + n, misc(5, 4, 3, 2, 1)))

# extension object class (SFObjectName) by kind; the house's own managers assert these classes (fxj.a(idv) / c(dmz):
# props + tenant extensions -> eup SFGenericPhysicalObjectManagerServer (frf), banks -> brd SFLocalStorageObjectManagerServer
# (jvb, inventory type INVENTORY_PLAYER_HOUSE_BANK), everything else -> lpo building manager (fwj SFBuilding)
SAFE_EXT = {"r_player house safe"}
BUILDING_EXT_PREFIX = ("r_small anvil", "r_small enchantment station", "r_small oven", "r_small workbench", "r_silver birch")


def ext_class(ext):
    e = ext.lower()
    if e in SAFE_EXT:
        return "SFLocalStorageObject"
    if e.startswith(BUILDING_EXT_PREFIX) or e.endswith(" garden"):
        return "SFBuilding"
    return "SFGenericPhysicalObject"


def display_names(root):
    t = read(os.path.join(root, "xml-files", "common", "crafting", "resourceattributeinfo.xml"))
    out = {}
    for m in re.finditer(r'<SFResourceAttributeInfo>\s*<SFResourceName>\s*<SFString Value="([^"]+)"/>(.*?)</SFResourceAttributeInfo>', t, re.S):
        d = re.search(r'Display Name"/>\s*</SFAttributeName>\s*<SFValue>\s*<SFString Value="([^"]*)"', m.group(2))
        if d:
            out[m.group(1).lower()] = d.group(1)
    return out


def resource_xml(name, cls, mesh, display, item):
    s = ['<?xml version="1.0" encoding="UTF-8"?>', MARK, "<SFResource>", '    <VersionInformation Incremental="0" Major="0" Minor="3"/>',
         '    <SFObjectName>', '        <SFString Value="%s"/>' % cls, '    </SFObjectName>',
         '    <SFResourceName>', '        <SFString Value="%s"/>' % name, '    </SFResourceName>',
         '    <SFQuantity>', '        <SFInteger Value="1"/>', '    </SFQuantity>',
         '    <SFMeshObjectInfo>', '        <SFMeshName>', '            <SFString Value="%s"/>' % mesh, '        </SFMeshName>', '    </SFMeshObjectInfo>',
         '    <SFStringAttribute>', '        <SFAttributeName>', '            <SFString Value="Display Name"/>', '        </SFAttributeName>',
         '        <SFValue>', '            <SFString Value="%s"/>' % display, '        </SFValue>', '    </SFStringAttribute>']
    if item:
        s += ['    <SFFloatAttribute>', '        <SFAttributeName>', '            <SFString Value="Weight"/>', '        </SFAttributeName>',
              '        <SFValue><SFFloat Value="1.0"/></SFValue>', '        <SFMaxMaxValue><SFFloat Value="1.0"/></SFMaxMaxValue>',
              '        <SFMaxValue><SFFloat Value="1.0"/></SFMaxValue>', '        <SFMinValue><SFFloat Value="1.0"/></SFMinValue>', '    </SFFloatAttribute>']
    elif cls == "SFBuilding":
        s += ['    <SFFloatAttribute>', '        <SFAttributeName>', '            <SFString Value="Health"/>', '        </SFAttributeName>',
              '        <SFValue><SFFloat Value="20000.0"/></SFValue>', '        <SFMaxMaxValue><SFFloat Value="20000.0"/></SFMaxMaxValue>',
              '        <SFMaxValue><SFFloat Value="20000.0"/></SFMaxValue>', '        <SFMinValue><SFFloat Value="0.0"/></SFMinValue>', '    </SFFloatAttribute>',
              '    <SFBooleanAttribute>', '        <SFAttributeName>', '            <SFString Value="Active"/>', '        </SFAttributeName>',
              '        <SFValue><SFBool Value="true"/></SFValue>', '    </SFBooleanAttribute>']
    s.append("</SFResource>")
    return "\n".join(s) + "\n"


VILLAGES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "villages.tsv")


def read(p):
    with open(p, "rb") as f:
        return f.read().decode("utf-8", "replace")


def write(p, text, dry, log):
    old = read(p) if os.path.exists(p) else None
    if old == text:
        return
    log.append(("change " if old is not None else "new    ") + p)
    if dry:
        return
    if old is not None and not os.path.exists(p + SUFFIX):
        shutil.copy2(p, p + SUFFIX)
    d = os.path.dirname(p)
    if not os.path.isdir(d):
        os.makedirs(d)
    with open(p, "wb") as f:
        f.write(text.encode("utf-8"))


def resource_names(root):
    t = read(os.path.join(root, "xml-files", "gamelogicinfo", "resourcetree.xml"))
    names = {}
    for m in re.finditer(r'<SFName>\s*<SFString Value="([^"]*)"\s*/>\s*</SFName>\s*<SFValue>\s*<SFInteger Value="(\d+)"', t):
        names.setdefault(m.group(1).lower(), int(m.group(2)))
    return names


def attach_points(root):
    t = read(os.path.join(root, "xml-files", "gamelogicinfo", "attachpoints.xml"))
    out = {}
    for m in re.finditer(r"<SFAttachPointSet>(.*?)</SFAttachPointSet>", t, re.S):
        b = m.group(1)
        d = re.search(r'DescriptionFilename>\s*<SFString Value="([^"]+)"', b)
        if d:
            out[d.group(1).replace("\\", "/").lower()] = set(re.findall(r'SFAttachPointName>\s*<SFString Value="([^"]+)"', b))
    return out


def upgrades_xml(root):
    names = resource_names(root)
    aps = attach_points(root)
    lines = ['<?xml version="1.0" encoding="UTF-8"?>', MARK,
             "<!-- Reconstructed: the 1048 data had no houseupgradedefinitions.xml. Item -> extension -> attach point of the",
             "     house mesh; an item is listed for a house only if the mesh has the attach point. No prerequisites. -->",
             "<SFHouseUpgradeDefinitions>", '  <VersionInformation Incremental="0" Major="0" Minor="1"/>']
    report = []
    for house, mesh in sorted(HOUSE_TYPES.items()):
        have = aps.get("building/all/player_housing/" + mesh, set())
        lines.append('  <SFHouseResourceType ResourceType="%s">' % house)
        n = 0
        for item, ext, prefs in UPGRADES:
            if item.lower() not in names or ext.lower() not in names:
                report.append("missing resource %s / %s" % (item, ext))
                continue
            ap = next((a for a in prefs if a in have), None)
            if ap is None:
                continue
            lines.append('    <SFUpgradeDefinition ResourceType="%s" ExtensionResourceType="%s" AttachPointName="%s"/>' % (item, ext, ap))
            n += 1
        lines.append("  </SFHouseResourceType>")
        report.append("%s: %d upgrades (%d attach points)" % (house, n, len(have)))
    lines.append("</SFHouseUpgradeDefinitions>")
    return "\n".join(lines) + "\n", report


def cottage_items(xml):
    out = []
    m = re.search(r'<SFHouseResourceType ResourceType="r_House_01">(.*?)</SFHouseResourceType>', xml, re.S)
    for it in re.findall(r'SFUpgradeDefinition ResourceType="([^"]+)"', m.group(1)):
        out.append(it)
    return out


def shop_xml(items):
    lines = ['<?xml version="1.0" encoding="UTF-8"?>', MARK, "<SFInteractionInventory>",
             '    <VersionInformation Incremental="0" Major="0" Minor="3"/>']
    for it in ["r_House Deed_01"] + items:
        lines += ["    <SFItemRepresentation>", "        <SFResourceName>", '            <SFString Value="%s"/>' % it,
                  "        </SFResourceName>", "    </SFItemRepresentation>"]
    lines.append("</SFInteractionInventory>")
    return "\n".join(lines) + "\n"


HOUSE_RES = {"01": "r_house_01", "02": "r_house_02", "03": "r_house_03", "04": "r_house_04", "05": "r_house_05"}


def load_villages(path):
    """villages.tsv: village, file, osid, guid, kind (cp | 01..05), x, y, z, yaw (radians), note -> ordered dict"""
    out = {}
    order = []
    for line in read(path).splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        f = line.split("\t")
        v = out.get(f[0])
        if v is None:
            v = out[f[0]] = {"name": f[0], "file": f[1], "osid": int(f[2]), "rows": []}
            order.append(f[0])
        v["rows"].append((int(f[3]), f[4], float(f[5]), float(f[6]), float(f[7]), float(f[8])))
    return [out[n] for n in order]


def quat(yaw):
    return "W=\"%.7f\" X=\"0.0\" Y=\"%.7f\" Z=\"0.0\"" % (math.cos(yaw / 2), math.sin(yaw / 2))


def village_file_xml(v):
    s = ['<?xml version="1.0" encoding="UTF-8"?>', '<SFPlayerVillage Name="%s" Type="0">' % v["name"],
         '  <VersionInformation Incremental="0" Major="0" Minor="1"/>', "  " + MARK,
         "  <!-- %s -->" % ("ORIGINAL 1048 village (control point and plot 3 from the data; plot 3 moved onto flat ground; "
                            "plots 4+ are NEW)" if v["name"] == "Chilbourne" else "NEW village (not in the 1048 data), planned by "
                            "dfhost.housing.VillagePlanner; edit Source/tools/housing/villages.tsv"),
         '  <ObjectSpaceGuid><SFInteger Value="%d"/></ObjectSpaceGuid>' % v["osid"],
         '  <Guid><SFInteger Value="1"/></Guid>', "  <ElementInfoList>"]
    for guid, kind, x, y, z, yaw in sorted(v["rows"]):
        res = "r_Village Control Point" if kind == "cp" else HOUSE_RES[kind]
        s += ['    <ElementInfo ResourceTypeName="%s">' % res, '      <Guid><SFInteger Value="%d"/></Guid>' % guid,
              '      <SFPosition>', '        <SFVector3 X="%.4f" Y="%.4f" Z="%.4f"/>' % (x, y, z), '      </SFPosition>',
              '      <SFRotation>', '        <SFQuaternion %s/>' % quat(yaw), '      </SFRotation>', '    </ElementInfo>']
    s += ["  </ElementInfoList>", "</SFPlayerVillage>"]
    return "\n".join(s) + "\n"


def village_list_xml(villages):
    s = ['<?xml version="1.0" encoding="UTF-8" standalone="no"?>',
         "<!-- added 2026-10-20 by dfhost.dbgate setup: the game data had no village list; empty list = no player villages (see Source/notes/dbgate_impl.md) -->",
         "<SFPlayerVillageList>", '  <VersionInformation Incremental="0" Major="0" Minor="1"/>', "  " + MARK]
    for v in villages:
        s.append('  <PlayerVillage Filename="%s"/>' % v["file"])
    s.append("</SFPlayerVillageList>")
    return "\n".join(s) + "\n"


def all_items(xml):
    out = []
    for it in re.findall(r'SFUpgradeDefinition ResourceType="([^"]+)"', xml):
        if it not in out:
            out.append(it)
    return out


def shop_xml(items):
    lines = ['<?xml version="1.0" encoding="UTF-8"?>', MARK, "<SFInteractionInventory>",
             '    <VersionInformation Incremental="0" Major="0" Minor="3"/>']
    for it in ["r_House Deed_01", "r_House Deed_02", "r_House Deed_03", "r_House Deed_04", "r_House Deed_05"] + items:
        lines += ["    <SFItemRepresentation>", "        <SFResourceName>", '            <SFString Value="%s"/>' % it,
                  "        </SFResourceName>", "    </SFItemRepresentation>"]
    lines.append("</SFInteractionInventory>")
    return "\n".join(lines) + "\n"


def merchants(xf):
    """(x, z, vendor file) of every placed merchant (zones/dynamic_objects_vendors.xml)"""
    t = read(os.path.join(xf, "zones", "dynamic_objects_vendors.xml"))
    out = []
    for m in re.finditer(r"<SFLevelObjectInteraction>(.*?)</SFLevelObjectInteraction>", t, re.S):
        b = m.group(1)
        p = re.search(r'<Position>\s*<SFVector3 X="([-\d.]+)" Y="([-\d.]+)" Z="([-\d.]+)"', b)
        d = re.search(r'DescriptionFilename>\s*<SFString Value="([^"]+)"', b)
        if p and d and "merchant" in d.group(1).lower() and float(p.group(2)) > -500:
            out.append((float(p.group(1)), float(p.group(3)), d.group(1)))
    return out


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    root = sys.argv[1]
    dry = "--dry" in sys.argv
    xf = os.path.join(root, "xml-files")
    log = []
    up, report = upgrades_xml(root)
    # 1./2. villages: the list and one file per village from villages.tsv (Chilbourne = the original, rewritten)
    villages = load_villages(VILLAGES)
    write(os.path.join(xf, "zones", "playervillages.xml"), village_list_xml(villages), dry, log)
    for v in villages:
        write(os.path.join(xf, "server", "playervillage", v["file"]), village_file_xml(v), dry, log)
    report.append("villages: %d, plots: %d (%s)" % (len(villages), sum(len(v["rows"]) - 1 for v in villages),
                  ", ".join("%s %d" % (k, sum(1 for v in villages for r in v["rows"] if r[1] == k)) for k in ("01", "02", "03", "04", "05"))))
    # 3. upgrade definitions
    write(os.path.join(xf, "server", "playerhouse", "houseupgradedefinitions.xml"), up, dry, log)
    # 4. shop list (5 deeds + every buildable) and the merchant nearest to each village sells it
    write(os.path.join(xf, "server", "resourcecontainers", "shop inventory", "inv_player_housing.xml"), shop_xml(all_items(up)), dry, log)
    ms = merchants(xf)
    sellers = []
    for v in villages:
        cp = [r for r in v["rows"] if r[1] == "cp"][0]
        best = min(ms, key=lambda m: (m[0] - cp[2]) ** 2 + (m[1] - cp[4]) ** 2)
        if best[2] not in sellers:
            sellers.append(best[2])
        report.append("  %-36s plots %2d  shop at %s (%.0f m)" % (v["name"], len(v["rows"]) - 1, best[2], math.hypot(best[0] - cp[2], best[1] - cp[4])))
    for vf in sellers:
        ed = os.path.join(xf, "server", "vendor", "vendors", vf)
        t = read(ed)
        if "inv_player_housing.xml" not in t:
            k = t.rfind("</InteractionBuySellInventoryList>")
            if k < 0:
                report.append("  no shop list in " + vf)
                continue
            t = (t[:k] + "<InteractionBuySellInventoryFile>\n                <SFString Value=\"inv_player_housing.xml\" />\n"
                 "            </InteractionBuySellInventoryFile>\n        " + t[k:])
            write(ed, t, dry, log)
    # 5. resource files of the buildable items and their extension objects (none existed: "File
    #    'xml-files/server/resource/r_front door.xml' was not found" -> the vendor could not create the item)
    names = display_names(root)
    resdir = os.path.join(xf, "server", "resource")
    have = set(f.lower() for f in os.listdir(resdir))
    nres = 0
    for item, ext, prefs in UPGRADES:
        for n, is_item in ((item, True), (ext, False)):
            if n == "r_House Door" or (n.lower() + ".xml") in have:
                continue
            disp = names.get(n.lower()) or n[2:].replace("_0", " ").replace("_", " ")
            if is_item and disp.endswith(" Item"):
                disp = disp[:-5]
            write(os.path.join(resdir, n.lower() + ".xml"),
                  resource_xml(n, "SFPHYSICALOBJECT" if is_item else ext_class(n), "MESH_FOR_ITEM" if is_item else "MESH_FOR_STRUCTURE", disp, is_item), dry, log)
            have.add(n.lower() + ".xml")
            nres += 1
    report.append("resource files written: %d" % nres)
    # 6. the house resources r_House_0N lack the attributes the door code needs: "Structure Accessories" (1424, int;
    #    fxj.c(dmz) / a(idv) set bit 1 when a front door is installed -> NullPointerException at fxj.c:927 without it, and
    #    the GameLogic died of the error storm) and "Gate Closed" (1408, bool; the client's door state, aoh)
    for i in range(1, 6):
        hp = os.path.join(resdir, "r_house_0%d.xml" % i)
        t = read(hp)
        if "Structure Accessories" not in t:
            add = "\n".join(["    " + MARK,
                             "    <SFIntegerAttribute>", "        <SFAttributeName>", '            <SFString Value="Structure Accessories"/>',
                             "        </SFAttributeName>", "        <SFValue>", '            <SFInteger Value="0"/>', "        </SFValue>",
                             "    </SFIntegerAttribute>",
                             "    <SFBooleanAttribute>", "        <SFAttributeName>", '            <SFString Value="Gate Closed"/>',
                             "        </SFAttributeName>", "        <SFValue>", '            <SFBool Value="true"/>', "        </SFValue>",
                             "    </SFBooleanAttribute>", ""])
            k = t.rindex("</SFResource>")
            write(hp, t[:k] + add + t[k:], dry, log)
    # 7. the house safe (SFLocalStorageObject) had no state object definition: "createStateObject() No stateobjectdefinition
    #    mapped to ... StateObjectType='PHYSICAL_OBJECT' ObjectType='SFLocalStorageObject'" -> NullPointerException at
    #    idd.a(djb, gcu) and the safe was never sent to clients. Same entry as SFHouse / SFGenericPhysicalObject.
    sd = os.path.join(xf, "server", "subscription", "stateobjectdefinitions.xml")
    t = read(sd)
    if '"SFLocalStorageObject"' not in t:
        entry = "\n".join(["        " + MARK, "        <SFStateObjectDefinition>", "                <SFStateObjectName>",
                           '                        <SFString Value="Physical_Object"/>', "                </SFStateObjectName>",
                           "                <SFObjectName>", '                        <SFString Value="SFLocalStorageObject"/>',
                           "                </SFObjectName>", "                <SFKeyName>", '                        <SFString Value="Public"/>',
                           "                </SFKeyName>", "        </SFStateObjectDefinition>", ""])
        k = t.index("        <SFStateObjectDefinition>")
        write(sd, t[:k] + entry + t[k:], dry, log)
    for r in report:
        print("  " + r)
    for l in log:
        print(l)
    print("%s: %d file(s) %s" % (root, len(log), "would change (dry run)" if dry else "written"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
