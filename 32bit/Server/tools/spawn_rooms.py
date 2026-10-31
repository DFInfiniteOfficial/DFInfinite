"""[ai review 2026-10-23, Source/notes/ai_review_2026-10-23.md] Rooms of a dungeon, which spawnpoints cover them, and a
coverage-driven placement of the dungeon's own spawnpoints.

Inputs: dfdata, floors_<TYPE>.csv per navmesh type (dfhost.terrain.DungeonFloors from the dungeon's arrival spots: the
floor a player reaches, on the generator's own grid/slope/headroom rules for that monster type).

Rooms: NORMAL floor points (DungeonFloors stride 2 = 0.6 m) that are "open" (>= 70 % of a 4 m disc walkable at the same
height) joined by 0.9 m / 0.7 m steps; components of >= 100 m2 are rooms, the narrow parts between them corridors.
Coverage of a room by a spawnpoint: share of the room's floor within the spawn sensor (1.35 x radius, 3D: a player there
makes the spawnpoint spawn) and within the leash (0.7 x radius: lzi.dh - a melee monster attacks a target there; outside
it, it turns coward 80 % of the time, cke.afm).

  python -I spawn_rooms.py census <dfdata> <floors dir> <level> [table.xml]
  python -I spawn_rooms.py place <dfdata> <floors dir> <level> <out.csv> --keep 01,07 [--exclude file] [--spacing 35]

place: the spawnpoints not in --keep are placed one by one (largest radius first) on the open floor of their own type's
reach, >= 20 m from every portal / arrival spot, >= spacing (then 25 m) from every other spawnpoint, and either outside the
sensor of every arrival spot or with the arrival well inside the leash (<= 0.6 x radius); among those, the spot whose leash
zone covers the most floor not yet inside any leash zone wins (minus 0.5 x metres moved). Output: name,x,y,z (y = floor +
1 m, as spawn_place.py). --exclude: lines name,x,z of spots whose generated mesh failed (8 m around them skipped on the next run).
Needs numpy + scipy.
"""
import sys, csv, math, re, xml.etree.ElementTree as ET
import numpy as np
from scipy.spatial import cKDTree
from scipy.sparse import coo_matrix
from scipy.sparse.csgraph import connected_components

CELL = 0.6          # DungeonFloors stride 2 x 0.3 m (NORMAL)
AREA = CELL * CELL


def load_floor(path, step):
    a = np.loadtxt(path, delimiter=',', skiprows=1, usecols=(2, 3, 4))
    k = np.stack([np.round(a[:, 0] / step), np.round(a[:, 1] / 0.5), np.round(a[:, 2] / step)], 1)
    _, idx = np.unique(k, axis=0, return_index=True)
    return a[np.sort(idx)]


def table(dfdata, level, path=None):
    s = open(path or dfdata + '/xml-files/zones/dynamic_objects_spawnpoints.xml', encoding='utf-8').read()
    sp = {}
    for m in re.finditer(r'<SFVector3 X="([^"]+)" Y="([^"]+)" Z="([^"]+)"/>\s*</Position>\s*<DescriptionFilename>\s*<SFString Value="(' + level + r'_spawns_\d+)\.xml"', s):
        sp[m.group(4)] = tuple(float(m.group(i)) for i in (1, 2, 3))
    out = {}
    for n, p in sp.items():
        d = open(dfdata + '/xml-files/object/spawnpoint/' + n + '.xml', encoding='utf-8').read()
        r = float(re.search(r'<Radius>\s*<SFFloat Value="([^"]+)"', d).group(1))
        t = re.search(r'<SpawnPointNavMeshType>\s*<SFString Value="([^"]+)"', d)
        out[n] = dict(pos=np.array(p), r=r, type=t.group(1) if t else 'NORMAL')
    return out


def portal_marks(dfdata, ymax=-1000):
    pr = ET.parse(dfdata + '/xml-files/zones/dynamic_objects_portals.xml').getroot()
    marks, arrivals = [], []
    for o in pr.iter('SFLevelObjectPortal'):
        p = o.find('Position/SFVector3'); pp = (float(p.get('X')), float(p.get('Y')), float(p.get('Z')))
        tg = [(float(v.get('X')), float(v.get('Y')), float(v.get('Z'))) for v in o.find('Targets').iter('SFVector3')]
        if pp[1] < ymax: marks.append(pp)
        for t in tg:
            if t[1] < ymax: marks.append(t); arrivals.append(t)
    return np.array(marks), np.array(arrivals)


def rooms(pts):
    xz = pts[:, [0, 2]]
    full = math.pi * 16 / AREA
    openf = np.zeros(len(pts))
    for i, js in enumerate(cKDTree(xz).query_ball_point(xz, 4.0)):
        openf[i] = np.count_nonzero(np.abs(pts[js, 1] - pts[i, 1]) < 1.5) / full
    oi = np.nonzero(openf >= 0.7)[0]
    t3 = cKDTree(np.stack([pts[oi, 0], pts[oi, 1] * (0.9 / 0.7), pts[oi, 2]], 1))
    pairs = t3.query_pairs(0.9 * 1.0001, output_type='ndarray')
    g = coo_matrix((np.ones(len(pairs)), (pairs[:, 0], pairs[:, 1])), shape=(len(oi), len(oi)))
    nc, lab = connected_components(g, directed=False)
    out = []
    for c in range(nc):
        mem = oi[lab == c]
        if len(mem) * AREA < 100: continue
        out.append(dict(pts=mem, area=len(mem) * AREA, c=pts[mem].mean(0)))
    out.sort(key=lambda r: -r['area'])
    for i, r in enumerate(out): r['id'] = 'R%02d' % (i + 1)
    return out, openf


def zone(pts, p, rad, dy=None):
    m = np.linalg.norm(pts - p, axis=1) <= rad
    if dy is not None: m &= np.abs(pts[:, 1] - p[1]) < dy
    return m


def census(pts, rms, sps):
    sens = np.zeros(len(pts), bool); leash = np.zeros(len(pts), bool)
    for n, s in sps.items():
        sens |= zone(pts, s['pos'], 1.35 * s['r']); leash |= zone(pts, s['pos'], 0.7 * s['r'], 6)
    rows = []
    for rm in rms:
        m = rm['pts']
        inside = [n[-2:] for n, s in sorted(sps.items()) if np.min(np.linalg.norm(pts[m] - s['pos'] + np.array([0, 1.0, 0]), axis=1)) < 3.0]
        rows.append((rm['id'], rm['area'], rm['c'], 100.0 * sens[m].mean(), 100.0 * leash[m].mean(), inside))
    return rows


def print_census(rows, title):
    print(title)
    tot = sum(r[1] for r in rows)
    s = sum(r[1] * r[3] for r in rows) / tot; l = sum(r[1] * r[4] for r in rows) / tot
    empty = [r for r in rows if r[4] < 10]
    print('  rooms %d, floor %.0f m2; area-weighted: in a spawn sensor %.0f %%, in a leash zone %.0f %%; rooms with < 10 %% leash cover: %d (%.0f m2); rooms with no spawnpoint: %d'
          % (len(rows), tot, s, l, len(empty), sum(r[1] for r in empty), sum(1 for r in rows if not r[5])))
    for r in rows:
        print('  %s %6.0f m2 at (%7.1f, %7.1f, %6.1f): sensor %3.0f %%  leash %3.0f %%  spawnpoints in room: %s' % (r[0], r[1], r[2][0], r[2][1], r[2][2], r[3], r[4], ','.join(r[5]) or '-'))


def main():
    a = sys.argv[1:]
    mode, dfdata, fdir, level = a[:4]
    pts = load_floor(fdir + '/floors_NORMAL.csv', CELL)
    rms, openf = rooms(pts)
    if mode == 'census':
        sps = table(dfdata, level, a[4] if len(a) > 4 else None)
        print_census(census(pts, rms, sps), 'census %s (%s)' % (level, a[4] if len(a) > 4 else 'table'))
        return
    out_f = a[4]; keep, exclude, spacing = set(), set(), 35.0
    i = 5
    while i < len(a):
        if a[i] == '--keep': keep = set(level + '_spawns_' + k for k in a[i + 1].split(',')); i += 2
        elif a[i] == '--exclude':
            for line in open(a[i + 1]):
                p = line.strip().split(',')
                if len(p) >= 3: exclude.add((p[0], round(float(p[1])), round(float(p[2]))))
            i += 2
        elif a[i] == '--spacing': spacing = float(a[i + 1]); i += 2
        else: raise SystemExit('unknown ' + a[i])
    sps = table(dfdata, level)
    marks, arrivals = portal_marks(dfdata)
    lo, hi = pts.min(0) - 50, pts.max(0) + 50
    marks = marks[np.all((marks >= lo) & (marks <= hi), axis=1)]
    arrivals = arrivals[np.all((arrivals >= lo) & (arrivals <= hi), axis=1)]
    # [islands 2026-10-23] only the types of the spawnpoints being placed need their reach file
    floor = {t: (pts if t == 'NORMAL' else load_floor(fdir + '/floors_%s.csv' % t, 0.9)) for t in set(s['type'] for n, s in sps.items() if n not in keep)}
    ci = np.nonzero(openf >= 0.8)[0]
    key = np.stack([np.floor(pts[ci, 0] / 3), np.floor(pts[ci, 1] / 2), np.floor(pts[ci, 2] / 3)], 1)
    _, first = np.unique(key, axis=0, return_index=True)
    cand = pts[ci[np.sort(first)]]
    q = cand + np.array([0, 1.0, 0])
    covered = np.zeros(len(pts), bool)
    placed = {n: s['pos'] for n, s in sps.items() if n in keep}
    for n, p in placed.items(): covered |= zone(pts, p, 0.7 * sps[n]['r'], 6)
    todo = sorted([n for n in sps if n not in keep], key=lambda n: (-sps[n]['r'], n))
    w = csv.writer(open(out_f, 'w', newline=''))
    w.writerow(['name', 'x', 'y', 'z', 'gain_m2', 'moved'])
    ptree = cKDTree(pts)
    base_ok = cKDTree(marks).query(q)[0] >= 20 if len(marks) else np.ones(len(q), bool)
    rq = np.round(cand[:, [0, 2]]).astype(int)
    for n in todo:
        s = sps[n]; r = s['r']
        ok = base_ok.copy()
        for ar in arrivals:
            d = np.linalg.norm(q - ar, axis=1); ok &= ~((d > 0.6 * r) & (d < 1.35 * r))
        if s['type'] != 'NORMAL':
            tf = floor[s['type']]; dd, jj = cKDTree(tf[:, [0, 2]]).query(cand[:, [0, 2]])
            ok &= (dd < 1.0) & (np.abs(tf[jj, 1] - cand[:, 1]) < 1.5)
        for (en, ex, ez) in exclude:   # a failed spot rules out its 8 m surroundings (same floor kit, same mesher result)
            if en == n: ok &= (cand[:, 0] - ex) ** 2 + (cand[:, 2] - ez) ** 2 > 64
        best = None
        for sp_ in (spacing, 25.0):
            okk = ok.copy()
            if placed: okk &= cKDTree(np.array(list(placed.values()))).query(q)[0] >= sp_
            idx = np.nonzero(okk)[0]
            if len(idx) == 0: continue
            unc = ~covered
            gains = np.zeros(len(idx))
            for t, nbr in enumerate(ptree.query_ball_point(q[idx], 0.7 * r)):
                if not nbr: continue
                nbr = np.asarray(nbr)
                gains[t] = np.count_nonzero(unc[nbr] & (np.abs(pts[nbr, 1] - q[idx[t]][1]) < 6)) * AREA
            score = gains - 0.5 * np.linalg.norm(q[idx] - s['pos'], axis=1)
            b = int(np.argmax(score)); best = (q[idx[b]], gains[b]); break
        if best is None:
            print(n, 'NO SPOT'); continue
        p = best[0]; placed[n] = p
        covered |= zone(pts, p, 0.7 * r, 6)
        w.writerow([n, '%.2f' % p[0], '%.2f' % p[1], '%.2f' % p[2], '%.0f' % best[1], '%.1f' % np.linalg.norm(p - s['pos'])])
        print('%s %s r=%.0f -> (%.1f, %.1f, %.1f) new leash floor %.0f m2, moved %.0f m' % (n, s['type'], r, p[0], p[1], p[2], best[1], np.linalg.norm(p - s['pos'])))


if __name__ == '__main__':
    main()
