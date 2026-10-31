"""[tester token 2026-10-24, Source/notes/tester_token.md] Adds the alpha "Tester's Token" item to the MAIN game data (idempotent).

    python -I 32bit/Server/tools/tester_token_data.py [dfdata dir]      default: 32bit/Client/Game/data/dev/dfdata

Three files (server AND client read them):
  xml-files/gamelogicinfo/resourcetree.xml          + node r_Testers Token (104400), first child of r_Traderoute Items
  xml-files/common/crafting/resourceattributeinfo.xml  + its row (weight 0.1, display name "Tester's Token")
  xml-files/server/resource/r_testers token.xml     new resource file

Why under r_Traderoute Items: lft.Km(type) is the game's "bound item" rule (descendants of r_Quest Items, r_Traderoute Items,
the starting weapons, ...). Km items cannot leave the backpack / paperdoll for the ground, a bank, a trade, a vendor or a
corpse (gsr.canMoveItem, exn.gz, corpse filter gxu.kV(false)); server and client both apply it. r_Quest Items is NOT used:
fiu.validateQuestItems removes quest items that no active delivery quest needs at every login. r_Traderoute Items is read only
by Km (no other code touches it).
"""
import os
import sys

NAME = "r_Testers Token"
VALUE = 104400   # main tree max 103900; the arena overlay uses 104300..104311
DISPLAY = "Tester's Token"
DESC = ("Alpha tester's token. Double-click it: every skill and spell is raised to its cap, every attribute to its maximum, and "
        "1,000,000 gold is placed in your bank. One use. Bound to you: it cannot be dropped, traded, banked, sold or looted.")
ICON = "gui//resources//item_stone_rune.dds"

NODE = """                <SFListItem>
                    <SFName>
                        <SFString Value="%s" />
                    </SFName>
                    <SFValue>
                        <SFInteger Value="%d" />
                    </SFValue>
                    <SFChildOrder>
                        <SFInteger Value="900" />
                    </SFChildOrder>
                    <SFDescription>
                        <SFString Value="%s" />
                    </SFDescription>
                    <SFIconFileName>
                        <SFString Value="%s" />
                    </SFIconFileName>
                    <SFMeshFileName>
                        <SFString Value="mesh_of_doom.xml" />
                    </SFMeshFileName>
                    <SFActivatableActionName>
                        <SFString Value="Activatable_Action_Use" />
                    </SFActivatableActionName>
                    <SFHasResourceFile>
                        <SFBool Value="TRUE" />
                    </SFHasResourceFile>
                    <SFStackable>
                        <SFBool Value="FALSE" />
                    </SFStackable>
                    <SFLayerName>
                        <SFString Value="LAYER_NONE" />
                    </SFLayerName>
                    <SFBaseCostValue>
                        <SFFloat Value="0.0" />
                    </SFBaseCostValue>
                    <SFTargetingIconFileName>
                        <SFString Value="NULL" />
                    </SFTargetingIconFileName>
                </SFListItem>
""" % (NAME, VALUE, DESC.replace("'", "&apos;"), ICON)

ATTR = """  <SFResourceAttributeInfo>
    <SFResourceName>
      <SFString Value="%s"/>
    </SFResourceName>
    <SFFloatAttribute>
      <SFAttributeName>
        <SFString Value="Weight"/>
      </SFAttributeName>
      <SFValue>
        <SFFloat Value="0.1"/>
      </SFValue>
    </SFFloatAttribute>
    <SFStringAttribute>
      <SFAttributeName>
        <SFString Value="Display Name"/>
      </SFAttributeName>
      <SFValue>
        <SFString Value="%s"/>
      </SFValue>
    </SFStringAttribute>
  </SFResourceAttributeInfo>
""" % (NAME, DISPLAY.replace("'", "&apos;"))

RESOURCE = """<?xml version="1.0" encoding="UTF-8"?>
<SFResource>
    <VersionInformation Incremental="0" Major="0" Minor="3"/>
    <SFObjectName>
        <SFString Value="SFPHYSICALOBJECT"/>
    </SFObjectName>
    <SFResourceName>
        <SFString Value="%s"/>
    </SFResourceName>
    <SFQuantity>
        <SFInteger Value="1"/>
    </SFQuantity>
    <SFMeshObjectInfo>
        <SFMeshName>
            <SFString Value="MESH_FOR_ITEM"/>
        </SFMeshName>
    </SFMeshObjectInfo>
    <SFStringAttribute>
        <SFAttributeName>
            <SFString Value="Display Name"/>
        </SFAttributeName>
        <SFValue>
            <SFString Value="%s"/>
        </SFValue>
    </SFStringAttribute>
    <SFFloatAttribute>
        <SFAttributeName>
            <SFString Value="Weight"/>
        </SFAttributeName>
        <SFValue>
            <SFFloat Value="0.1"/>
        </SFValue>
        <SFMaxMaxValue>
            <SFFloat Value="0.1"/>
        </SFMaxMaxValue>
        <SFMaxValue>
            <SFFloat Value="0.1"/>
        </SFMaxValue>
        <SFMinValue>
            <SFFloat Value="0.1"/>
        </SFMinValue>
    </SFFloatAttribute>
</SFResource>
""" % (NAME, DISPLAY.replace("'", "&apos;"))


def rd(p):
    with open(p, "rb") as f:
        return f.read().decode("utf-8")


def wr(p, t):
    with open(p, "wb") as f:
        f.write(t.encode("utf-8"))


def main():
    if len(sys.argv) > 1:
        root = sys.argv[1]
    else:
        import pathlib
        sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
        import dfi_paths as dfi
        root = str(dfi.GAME32 / "data" / "dev" / "dfdata")
    x = os.path.join(root, "xml-files")
    # 1. resource tree
    p = os.path.join(x, "gamelogicinfo", "resourcetree.xml")
    t = rd(p)
    if ('Value="%s"' % NAME) in t:
        print("tree: already has " + NAME)
    else:
        if ('<SFInteger Value="%d" />' % VALUE) in t:
            raise SystemExit("tree: value %d is taken" % VALUE)
        crlf = "\r\n" in t[:2000]
        a = t.index('<SFString Value="r_Traderoute Items" />')
        j = t.index("\n", t.index("</SFTargetingIconFileName>", a)) + 1
        node = NODE.replace("\n", "\r\n") if crlf else NODE
        wr(p, t[:j] + node + t[j:])
        print("tree: added %s = %d under r_Traderoute Items" % (NAME, VALUE))
    # 2. attribute rows
    p = os.path.join(x, "common", "crafting", "resourceattributeinfo.xml")
    t = rd(p)
    if ('Value="%s"' % NAME) in t:
        print("attributes: already has " + NAME)
    else:
        i = t.rindex("</XML>")
        wr(p, t[:i] + ATTR + t[i:])
        print("attributes: added the row")
    # 3. resource file
    p = os.path.join(x, "server", "resource", NAME.lower() + ".xml")
    if os.path.exists(p) and rd(p) == RESOURCE:
        print("resource: already there")
    else:
        wr(p, RESOURCE)
        print("resource: wrote " + p)


if __name__ == "__main__":
    main()
