"""[ai review 2026-10-23] Write spawnpoint positions from a CSV (name,x,y,z,...) into a copy of the spawn table.
  python -I spawn_apply.py <table.xml> <positions.csv> <out.xml>
Only the <Position> of the named entries changes; every other byte of the table stays as it is."""
import sys, csv, re
src, pos, out = sys.argv[1:4]
s = open(src, encoding='utf-8', newline='').read()
n = 0
for r in csv.DictReader(open(pos)):
    pat = re.compile(r'(<SFVector3 X=")[^"]+(" Y=")[^"]+(" Z=")[^"]+("/>\s*</Position>\s*<DescriptionFilename>\s*<SFString Value="' + re.escape(r['name']) + r'\.xml")')
    s, k = pat.subn(lambda m: m.group(1) + '%.3f' % float(r['x']) + m.group(2) + '%.3f' % float(r['y']) + m.group(3) + '%.3f' % float(r['z']) + m.group(4), s)
    if k != 1: raise SystemExit('%s: %d matches' % (r['name'], k))
    n += 1
open(out, 'w', encoding='utf-8', newline='').write(s)
print('%d positions written to %s' % (n, out))
