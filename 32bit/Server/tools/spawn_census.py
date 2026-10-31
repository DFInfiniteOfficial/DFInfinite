"""Spawnpoint census for Darkfall 1.0 data (dfdata).

For every SFLevelObjectSpawnPoint of xml-files/zones/dynamic_objects_spawnpoints.xml: level (tile / dungeon / test),
description file, spawnpoint name, navmesh name + type, navmesh file (shipped pathgraphs/ vs pathgraphs_generated/ vs
missing), monster resources present, time of day, slots. Optional: a VPS file listing of pathgraphs* to compare.

usage: python -I spawn_census.py <dfdata> [--csv out.csv] [--vps-list file]
"""
import os, sys, csv, re, collections
import xml.etree.ElementTree as ET

def val(node, path):
    n = node.find(path)
    if n is None: return None
    return n.get('Value')

def main():
    root = sys.argv[1]
    out = None; vps = None
    a = sys.argv[2:]
    while a:
        k = a.pop(0)
        if k == '--csv': out = a.pop(0)
        elif k == '--vps-list': vps = a.pop(0)
    xf = os.path.join(root, 'xml-files')
    zones = ET.parse(os.path.join(xf, 'zones', 'zones.xml')).getroot()
    levels = {}
    for lv in zones.iter('Level'):
        lid = lv.get('LevelID')
        if lid: levels[int(lid)] = lv.get('Filename', '')
    full_agon = set()
    for z in zones.iter():
        if z.get('Name') == 'full_agon' or z.get('ZoneName') == 'full_agon':
            for lv in z.iter():
                for k in ('LevelID', 'Value', 'Id'):
                    if lv.get(k) and lv.get(k).isdigit(): full_agon.add(int(lv.get(k)))
    sp = ET.parse(os.path.join(xf, 'zones', 'dynamic_objects_spawnpoints.xml')).getroot()
    shipped = set(os.listdir(os.path.join(root, 'pathgraphs')))
    gen = set(os.listdir(os.path.join(root, 'pathgraphs_generated')))
    vps_files = None
    if vps:
        vps_files = set(l.strip().split('/')[-1] for l in open(vps) if l.strip())
    resdir = os.path.join(xf, 'server', 'resource')
    resfiles = set(f.lower() for f in os.listdir(resdir))
    rows = []
    for lv in sp.iter('Level'):
        lid = int(val(lv, 'Guid/SFInteger'))
        lname = levels.get(lid, '?').replace('.lvl', '')
        for o in lv.iter('SFLevelObjectSpawnPoint'):
            p = o.find('Position/SFVector3')
            x, y, z = float(p.get('X')), float(p.get('Y')), float(p.get('Z'))
            desc = val(o, 'DescriptionFilename/SFString')
            r = dict(level=lid, levelname=lname, desc=desc, x=x, y=y, z=z)
            kind = 'test' if lname.startswith('gamelogic') or lid in (1502, 1503, 1504, 1505, 1508) else (
                'dungeon' if 'dungeon' in lname else 'surface')
            r['kind'] = kind
            dp = os.path.join(xf, 'object', 'spawnpoint', desc)
            if not os.path.exists(dp):
                r['status'] = 'no_description'; rows.append(r); continue
            d = ET.parse(dp).getroot()
            r['name'] = val(d, 'SpawnPointName/SFString')
            r['nm'] = val(d, 'SFNavMesh/SpawnPointNavMeshName/SFString')
            r['nmtype'] = val(d, 'SFNavMesh/SpawnPointNavMeshType/SFString')
            r['time'] = val(d, 'SpawnPointTimeDriven/SFString')
            r['radius'] = val(d, 'Radius/SFFloat')
            r['mobs'] = '%s-%s' % (val(d, 'SpawnPointMOBSNumber/SpawnPointMOBSNumberMin/SFInteger'),
                                   val(d, 'SpawnPointMOBSNumber/SpawnPointMOBSNumberMax/SFInteger'))
            res = [rs.find('SFResourceName/SFString').get('Value') for rs in d.iter('ResourceSpawn')]
            r['resources'] = ';'.join(res)
            missing = [m for m in res if (m.lower() + '.xml') not in resfiles]
            r['res_missing'] = ';'.join(missing)
            # the AI asks for "nm_" + SpawnPointName (eal.aze), not the SFNavMesh name
            nmf = 'nm_' + (r['name'] or '')
            r['nmfile'] = nmf
            r['nm_mismatch'] = '' if (r['nm'] or '') == nmf else (r['nm'] or '')
            r['mesh'] = 'shipped' if nmf in shipped else ('generated' if nmf in gen else 'missing')
            if vps_files is not None:
                r['vps_mesh'] = 'yes' if nmf in vps_files else 'no'
            if missing and len(missing) == len(res): r['status'] = 'no_valid_monster'
            elif r['mesh'] == 'missing': r['status'] = 'no_navmesh'
            else: r['status'] = 'ok'
            rows.append(r)
    keys = ['kind', 'level', 'levelname', 'desc', 'name', 'x', 'y', 'z', 'status', 'mesh', 'vps_mesh', 'nmfile',
            'nm_mismatch', 'nmtype', 'time', 'radius', 'mobs', 'resources', 'res_missing']
    if out:
        with open(out, 'w', newline='') as f:
            w = csv.DictWriter(f, keys, extrasaction='ignore'); w.writeheader()
            for r in rows: w.writerow(r)
    c = collections.Counter((r['kind'], r['status'], r.get('mesh', '-')) for r in rows)
    print('entries', len(rows))
    for k in sorted(c): print('  %-8s %-18s %-10s %5d' % (k + (c[k],)))
    names = collections.Counter(r.get('name') for r in rows)
    print('duplicate names', [n for n, k in names.items() if k > 1])
    if vps_files is not None:
        print('local-mesh but not on VPS:', sum(1 for r in rows if r.get('mesh') in ('shipped', 'generated') and r.get('vps_mesh') == 'no'))
    dl = collections.defaultdict(lambda: collections.Counter())
    for r in rows:
        if r['kind'] == 'dungeon': dl[r['levelname']][r['status']] += 1
    print('dungeon levels:')
    for k in sorted(dl): print('  %-22s %s' % (k, dict(dl[k])))

main()
