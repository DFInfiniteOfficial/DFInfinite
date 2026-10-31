# Lists placed vendors near given points with their shop inventories (econ test helper).
import re, sys, os, math
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
root = str(dfi.GAME32 / "data" / "dev" / "dfdata" / "xml-files")
txt = open(os.path.join(root, "zones", "dynamic_objects_vendors.xml"), encoding="utf-8", errors="replace").read()
pts = [(3696.5, -2687.6), (5384, -2552)]
ents = re.findall(r'<SFLevelObjectInteraction>(.*?)</SFLevelObjectInteraction>', txt, re.S)
rows = []
for e in ents:
    g = re.search(r'NodeID="(\d+)" ObjectGuid="(\d+)" ObjectSpaceGuid="(\d+)"', e)
    p = re.search(r'<Position>\s*<SFVector3 X="([-\d.E]+)" Y="([-\d.E]+)" Z="([-\d.E]+)"', e)
    f = re.search(r'<DescriptionFilename>\s*<SFString Value="([^"]+)"', e)
    x, y, z = float(p.group(1)), float(p.group(2)), float(p.group(3))
    d = min(math.hypot(x - a, z - b) for a, b in pts)
    rows.append((d, x, y, z, f.group(1), g.groups()))
rows.sort()
for d, x, y, z, fn, g in rows[:int(sys.argv[1]) if len(sys.argv) > 1 else 30]:
    vf = os.path.join(root, "server", "vendor", "vendors", fn)
    inv = []; name = "?"; it = "?"
    if os.path.exists(vf):
        v = open(vf, encoding="utf-8", errors="replace").read()
        inv = re.findall(r'<InteractionBuySellInventoryFile>\s*<SFString Value="([^"]+)"', v) or re.findall(r'InteractionBuySellInventoryFile[^>]*>([^<]+)<', v)
        m = re.search(r'<InteractionName>\s*<SFString Value="([^"]*)"', v); name = m.group(1) if m else "?"
        m = re.search(r'<InteractionType>\s*<SFInt Value="([^"]*)"', v) or re.search(r'<InteractionType>\s*<\w+ Value="([^"]*)"', v); it = m.group(1) if m else "?"
    else:
        name = "(file missing)"
    print("%7.0f m  [%.1f, %.1f, %.1f]  %s  '%s' type %s guid %s inv %s" % (d, x, y, z, fn, name, it, g, inv))
