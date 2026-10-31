"""[spawn census 2026-10-23, Source/notes/spawn_census.md] Move spawnpoints whose table position has no walkable floor
near it onto the closest floor the navmesh generator found (NavMeshGen prints "[relocate (x, y, z) d=.. comp=..]").

Only entries whose proposal is within --max metres (3D, default 30) are moved; the spawnpoint keeps its description file
(monsters, counts, radius, timers). New position = (x, floor y + --lift, z). The table is edited in place as text (one
SFVector3 per moved entry); a backup <file>.orig-<tag> is written first. Prints a CSV of every proposal and the decision.

usage: python -I spawn_relocate.py <dfdata> <navmeshgen.log> [--max 30] [--lift 1.0] [--tag 2026-10-23] [--dry]
       python -I spawn_relocate.py <dfdata> --positions placed.csv [--dry]   (spawn_place.py output: name,level,x,y,z,..;
       rows with an x are written as is - y already includes the lift)
"""
import re, sys, os, shutil, math

def main():
    a = sys.argv[1:]
    root, log = a[0], a[1]
    mx, lift, tag, dry = 30.0, 1.0, '2026-10-23', False
    i = 3 if log == '--positions' else 2
    while i < len(a):
        if a[i] == '--max': mx = float(a[i + 1]); i += 2
        elif a[i] == '--lift': lift = float(a[i + 1]); i += 2
        elif a[i] == '--tag': tag = a[i + 1]; i += 2
        elif a[i] == '--dry': dry = True; i += 1
        else: raise SystemExit('unknown ' + a[i])
    props = {}
    if log == '--positions':
        import csv
        for r in csv.DictReader(open(a[2])):
            if r['x']: props[r['name']] = (float(r['x']), float(r['y']) - lift, float(r['z']), 0.0, 0)
        mx = 1e9
        log = None
    for line in (open(log, encoding='utf-8', errors='replace') if log else []):
        m = re.match(r'^nm_(\S+)\s.*\[relocate \(([-\d.]+), ([-\d.]+), ([-\d.]+)\) d=([\d.]+) comp=(\d+)\]', line)
        if m:
            props[m.group(1)] = tuple(float(m.group(k)) for k in (2, 3, 4, 5)) + (int(m.group(6)),)
        elif re.match(r'^nm_(\S+)\s.*\[relocate none\]', line):
            props.setdefault(re.match(r'^nm_(\S+)', line).group(1), None)
    path = os.path.join(root, 'xml-files', 'zones', 'dynamic_objects_spawnpoints.xml')
    text = open(path, encoding='utf-8').read()
    print('name,decision,old_x,old_y,old_z,new_x,new_y,new_z,distance,component')
    moved = 0
    for name in sorted(props):
        p = props[name]
        blk = re.search(r'(<SFLevelObjectSpawnPoint>(?:(?!</SFLevelObjectSpawnPoint>).)*?<SFVector3 X="([-\d.]+)" Y="([-\d.]+)" Z="([-\d.]+)"/>'
                        r'(?:(?!</SFLevelObjectSpawnPoint>).)*?<SFString Value="' + re.escape(name) + r'\.xml"/>)', text, re.S)
        if blk is None:
            print('%s,not_in_table' % name); continue
        ox, oy, oz = (float(blk.group(k)) for k in (2, 3, 4))
        if p is None:
            print('%s,no_floor_in_radius,%.3f,%.3f,%.3f,,,,,' % (name, ox, oy, oz)); continue
        x, y, z, d, comp = p
        if d > mx:
            print('%s,too_far,%.3f,%.3f,%.3f,%.2f,%.2f,%.2f,%.1f,%d' % (name, ox, oy, oz, x, y + lift, z, d, comp)); continue
        old = blk.group(1)
        new = re.sub(r'<SFVector3 X="[-\d.]+" Y="[-\d.]+" Z="[-\d.]+"/>',
                     '<SFVector3 X="%.3f" Y="%.3f" Z="%.3f"/>' % (x, y + lift, z), old, count=1)
        text = text.replace(old, new, 1)
        moved += 1
        print('%s,moved,%.3f,%.3f,%.3f,%.2f,%.2f,%.2f,%.1f,%d' % (name, ox, oy, oz, x, y + lift, z, d, comp))
    if not dry and moved:
        bak = path + '.orig-' + tag
        if not os.path.exists(bak): shutil.copy2(path, bak)
        open(path, 'w', encoding='utf-8', newline='').write(text)
    sys.stderr.write('moved %d (dry=%s)\n' % (moved, dry))

main()
