"""[spawn census 2026-10-23, Source/notes/spawn_census.md] Place dead dungeon spawnpoints on reachable dungeon floors.

Inputs: dfdata, floors.csv (dfhost.terrain.DungeonFloors: level,seed,x,y,z = walkable floor reachable from the dungeon's
arrival spots), census.csv (spawn_census.py), optional exclude file (name,x,z of candidates that failed before).
Rules: a candidate floor point must be open (>= --open of its 6 m disc walkable at the same height: no narrow corridor),
>= 20 m from every portal and arrival spot of the dungeon, >= --spacing (relaxed to 20 m when nothing fits) from every
other spawnpoint of the dungeon (working ones and ones placed in this run). Score = spacing (capped 80 m) - 0.15 x
distance to the spawnpoint's original table position (keep it near where the designers meant it). --near-arrival N:
the first N spawnpoints of each dungeon go 22 m .. min(50 m, 0.8 x sensor radius) (radius x 1.35) from the arrival centre so a
player arriving is inside their sensor. Output CSV: name,level,x,y,z (y = floor + 1 m),distance_moved,spacing,decision.

usage: python -I spawn_place.py <dfdata> floors.csv census.csv out.csv [--exclude f] [--spacing 35] [--open 0.8] [--near-arrival o17_dungeon1:3]
"""
import sys, csv, math, collections, xml.etree.ElementTree as ET

def main():
    a = sys.argv[1:]
    root, floors_f, census_f, out_f = a[:4]
    spacing, openf, exclude, near = 35.0, 0.8, set(), {}
    i = 4
    while i < len(a):
        if a[i] == '--spacing': spacing = float(a[i + 1]); i += 2
        elif a[i] == '--open': openf = float(a[i + 1]); i += 2
        elif a[i] == '--exclude':
            for line in open(a[i + 1]):
                p = line.strip().split(',')
                if len(p) >= 3: exclude.add((p[0], round(float(p[1])), round(float(p[2]))))
            i += 2
        elif a[i] == '--near-arrival':
            lv, n = a[i + 1].split(':'); near[lv] = int(n); i += 2
        else: raise SystemExit('unknown ' + a[i])
    floors = collections.defaultdict(list)
    seen = set()
    for r in csv.DictReader(open(floors_f)):
        x, y, z = float(r['x']), float(r['y']), float(r['z'])
        k = (r['level'], round(x / 2.25), round(y / 2), round(z / 2.25))   # several seeds flood the same floor on shifted grids
        if k in seen: continue
        seen.add(k)
        floors[r['level']].append((x, y, z))
    census = list(csv.DictReader(open(census_f)))
    # portals + arrival spots per point
    pr = ET.parse(root + '/xml-files/zones/dynamic_objects_portals.xml').getroot()
    marks, arrivals = [], collections.defaultdict(list)
    for L in pr.iter('Level'):
        for o in L.iter('SFLevelObjectPortal'):
            p = o.find('Position/SFVector3'); marks.append((float(p.get('X')), float(p.get('Y')), float(p.get('Z'))))
            tg = [(float(v.get('X')), float(v.get('Y')), float(v.get('Z'))) for v in o.find('Targets').iter('SFVector3')]
            marks.extend(tg)
            if p is not None and float(p.get('Y')) > -1000:   # an entrance: its targets are the dungeon's arrival spots
                arrivals[o.find('DisplayName/SFString').get('Value')].extend(tg)
    w = csv.writer(open(out_f, 'w', newline=''))
    w.writerow(['name', 'level', 'x', 'y', 'z', 'moved', 'spacing', 'decision'])
    for lv in sorted(floors):
        pts = floors[lv]
        grid = collections.defaultdict(list)
        for p in pts: grid[(int(p[0] // 6), int(p[2] // 6))].append(p)
        def nb(p, r):
            gx, gz = int(p[0] // 6), int(p[2] // 6); k = int(r // 6) + 1
            for dx in range(-k, k + 1):
                for dz in range(-k, k + 1):
                    for q in grid.get((gx + dx, gz + dz), ()): yield q
        step = 2.25
        full = math.pi * 36 / (step * step)
        cands = []
        for p in pts:
            if (lv, round(p[0]), round(p[2])) in exclude: continue
            n = sum(1 for q in nb(p, 6) if (q[0] - p[0]) ** 2 + (q[2] - p[2]) ** 2 <= 36 and abs(q[1] - p[1]) < 2.5)
            if n < openf * full: continue
            if any(math.dist(p, m) < 20 for m in marks): continue
            cands.append(p)
        rows = [r for r in census if r['levelname'] == lv]
        anchors = [(float(r['x']), float(r['y']), float(r['z'])) for r in rows if r['status'] == 'ok']
        dead = [r for r in rows if r['status'] != 'ok']
        dname = None
        arr = []
        for k, v in arrivals.items():
            if v and any(math.dist(v[0], c) < 400 for c in pts[:200]): dname = k; arr = v
        ac = tuple(sum(c[i] for c in arr) / len(arr) for i in range(3)) if arr else None
        nnear = near.get(lv, 0)
        # spawnpoints with the largest sensor first for the arrival area
        order = sorted(dead, key=lambda r: -float(r['radius'])) if nnear else dead
        placed = 0
        for r in order:
            o = (float(r['x']), float(r['y']), float(r['z']))
            sensor = float(r['radius']) * 1.35
            pool = cands
            if placed < nnear and ac is not None:
                pool = [c for c in cands if 22 <= math.dist(c, ac) <= min(50.0, 0.8 * sensor)]
            best, bs, bsp = None, -1e9, 0
            for sp_req in (spacing, 28.0, 20.0):
                for c in pool:
                    s = min([math.dist(c, q) for q in anchors] + [999])
                    if s < sp_req: continue
                    sc = min(s, 80) - 0.15 * math.dist(c, o)
                    if sc > bs: best, bs, bsp = c, sc, s
                if best: break
            if best is None:
                w.writerow([r['name'], lv, '', '', '', '', '', 'no_candidate']); continue
            anchors.append(best); placed += 1
            w.writerow([r['name'], lv, '%.2f' % best[0], '%.2f' % (best[1] + 1.0), '%.2f' % best[2],
                        '%.1f' % math.dist(best, o), '%.1f' % bsp,
                        'placed' + (' near-arrival %.0f m' % math.dist(best, ac) if placed <= nnear and ac else '')])
        sys.stderr.write('%s (%s): %d floor points, %d open candidates, %d dead, %d placed\n' % (lv, dname, len(pts), len(cands), len(dead), placed))

main()
