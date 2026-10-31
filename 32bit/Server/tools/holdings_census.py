"""[rubble census 2026-10-23, Source/notes/holdings_impl.md 10] Data census of the clan cities / hamlets.

For every holding in xml-files/zones/cities.xml: type, position, element count, how many elements have a
"<element> Rubble" type in the resource tree (= the unbuilt wall pieces the server shows; only walls and the
harbour base have one), the clan stone, unresolved element types, and whether the clan stone lies inside the
city radius measured in 3D from the plan centre (gay.bam: the claim takes the nearest stone whose city radius
contains the player). Read only.   python -I 32bit/Server/tools/holdings_census.py [dfdata root]
"""
import math
import os
import re
import sys
import xml.etree.ElementTree as ET

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
root = os.path.join(sys.argv[1] if len(sys.argv) > 1 else str(dfi.GAME32 / "data" / "dev" / "dfdata"), "xml-files")
tree = open(os.path.join(root, "gamelogicinfo", "resourcetree.xml"), encoding="utf-8", errors="replace").read()
names = set(n.lower() for n in re.findall(r'<SFName>\s*<SFString Value="([^"]*)"', tree))
files = [c.get("Filename") for c in ET.parse(os.path.join(root, "zones", "cities.xml")).getroot().iter("City")]
tot = {"1": [0, 0], "2": [0, 0]}
problems = 0
print("%-16s %-6s %8s %8s %4s %6s %-20s %s" % ("holding", "type", "x", "z", "el", "rubble", "stone", "claim radius / notes"))
for f in files:
    c = ET.parse(os.path.join(root, "server", "city", f)).getroot()
    p = c.find("SFPosition/SFVector3")
    centre = [float(p.get(k)) for k in "XYZ"]
    radius = float(c.get("Radius"))
    els = c.findall("ElementInfoList/ElementInfo")
    rubble, stone, unresolved = 0, None, []
    for e in els:
        n = e.get("ResourceTypeName")
        if n.lower() not in names:
            unresolved.append(n)
        if (n + " Rubble").lower() in names:
            rubble += 1
        if n.lower().startswith("r_clanstone"):
            v = e.find("SFPosition/SFVector3")
            stone = (n, [float(v.get(k)) for k in "XYZ"])
    t = c.get("Type")
    tot[t][0] += 1
    tot[t][1] += rubble
    note = ""
    if stone is None:
        note, problems = "NO CLAN STONE", problems + 1
    else:
        d = math.dist(centre, stone[1])
        note = "stone %.0f m of %.0f" % (d, radius) + ("" if d <= radius else " NOT CLAIMABLE")
        problems += d > radius
    if unresolved:
        note += " unresolved " + ",".join(unresolved)
        problems += 1
    print("%-16s %-6s %8.0f %8.0f %4d %6d %-20s %s" % (c.get("Name"), {"1": "City", "2": "Hamlet"}.get(t, t), centre[0], centre[2],
                                                    len(els), rubble, stone[0] if stone else "-", note))
print("cities %d (rubble %d), hamlets %d (rubble %d), problems %d" % (tot["1"][0], tot["1"][1], tot["2"][0], tot["2"][1], problems))
