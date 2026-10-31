# Lists the placed bindstones (zones/dynamic_objects_bindstones.xml) nearest a point: python -I bindstones.py x z [n]
import re, sys, math
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
s = open(dfi.GAME32 / "data" / "dev" / "dfdata" / 'xml-files/zones/dynamic_objects_bindstones.xml', encoding='utf-8', errors='replace').read()
x0, z0 = float(sys.argv[1]), float(sys.argv[2]); n = int(sys.argv[3]) if len(sys.argv) > 3 else 8
rows = []
for m in re.finditer(r'<Level>\s*<Guid>\s*<SFInteger Value="(\d+)"/>.*?</Level>', s, re.S):
    blk = m.group(0)
    for b in re.finditer(r'<SFLevelObjectBindstone>.*?</SFLevelObjectBindstone>', blk, re.S):
        t = b.group(0)
        p = re.search(r'X="([-\d.]+)" Y="([-\d.]+)" Z="([-\d.]+)"', t)
        r = re.search(r'<SFResourceName>\s*<SFString Value="([^"]*)"', t)
        nm = re.search(r'<SFName>\s*<SFString Value="([^"]*)"', t)
        x, y, z = map(float, p.groups())
        rows.append((math.hypot(x - x0, z - z0), m.group(1), x, y, z, r.group(1) if r else '?', nm.group(1) if nm else '?'))
rows.sort()
print(len(rows), 'bindstones')
for d, lvl, x, y, z, r, nm in rows[:n]:
    print('%8.1f m  level %s  (%.1f, %.1f, %.1f)  %s  %s' % (d, lvl, x, y, z, r, nm))
