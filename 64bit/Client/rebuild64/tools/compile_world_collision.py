"""Compile the static collision/physics catalog for the native physics world (chunk C, PLAYABLE_C_PHYSICS.md).

Inputs (copied original data, read-only): reports/world_bindings_records.json (type id -> object XML, produced by
compile_world_bindings.py), the object XMLs (CollisionInformation, PhysicsInformation), collision/partial/*.sfc and
xml/animations/*.xml (actors) and xml/special_effects/*.xml (assembled effect meshes).

Per world object type: PhysicsObjectType bits (names from 012b10a0; no PhysicsInformation = Static, the base
SFPhysicsObject default +0xa4 = 1, 012b0f60), the StaticScheme kind and file, for AABB trees with flags 0x0c the
render mesh whose index buffer the tree indexes (the scheme file name is "<mesh>.static.SFAABBTREECOLLISIONSCHEME.sfc"
[I: binding by name]), for sphere schemes the spheres, and the bounding sphere.
Per actor XML (xml/animations): PhysicsObjectType bits and WaterTransition (Submerged/Surface/Touching/Floating; the
SFPhysicsObject defaults are 2.0/1.0/0/1.5 at +0x94/+0x9c/+0xa0/+0x98, 012b0f60).
Output: out/assets/world_collision.bin (DFWC v2), report reports/world_collision.json.
DF64 overlay (not original): --overlay <folder> reads <folder>/<xml path> and <folder>/collision/partial/<file> first
(a data_trees_v1 style overlay); it requires --out <file> (and writes the report next to it), so the shipped catalog
is never overwritten by an overlay build. Without --overlay the output is unchanged.
v2 keeps archive/world type IDs separate from GameInfo resource IDs, used by
water/contact/query replies. Names/IDs come from the original resource tree.
"""
import argparse, json, math, struct, xml.etree.ElementTree as ET
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = dfi.CLIENT64; PORT = ROOT / 'rebuild64'; DATA = ROOT / 'data/dev/dfdata'
TYPE_BITS = {'static': 1, 'liquid': 2, 'waterfall': 4, 'river': 8, 'tombstone': 0x10, 'ladder': 0x20, 'character': 0x40,
             'mount': 0x80, 'smallboat': 0x100, 'tank': 0x200, 'largeboat': 0x400, 'elevator': 0x800,
             'spawnablestructure': 0x1000, 'wildlife': 0x2000, 'repulsive': 0x4000, 'mediumboat': 0x8000,
             'targetablenoncollider': 0x10000, 'seamonster': 0x20000, 'bipedmonster': 0x40000,
             'quadpedmonster': 0x80000, 'flyingmonster': 0x100000}
SCHEMES = {'SFDUMMYCOLLISIONSCHEME': 0, 'SFSPHERECOLLISIONSCHEME': 2, 'SFSPHERECOLLECTIONCOLLISIONSCHEME': 0xb,
           'SFAABBTREECOLLISIONSCHEME': 0xc}
SUFFIX = '.static.sfaabbtreecollisionscheme.sfc'
OVERLAY = None   # --overlay folder (Path) or None


def data(rel):
    """dfdata/<rel>, or the overlay's copy when --overlay is given and it has one."""
    if OVERLAY is not None:
        o = OVERLAY / rel
        if o.is_file():
            return o
    return DATA / rel


def finite(v):
    if not math.isfinite(v):
        raise ValueError('non-finite value')
    return v


def safe(name):
    if not name or '/' in name or '\\' in name or ':' in name or name.startswith('.'):
        raise ValueError('unsafe file name ' + repr(name))
    return name.lower()


def parse(path):
    raw = path.read_bytes()
    if b'<!DOCTYPE' in raw.upper() or b'<!ENTITY' in raw.upper():
        raise ValueError('DTD/entity forbidden')
    return ET.fromstring(raw)


def physics_type(doc):
    node = doc.find('PhysicsInformation/PhysicsObjectType')
    if node is None:
        return 1, 'default Static'
    name = (node.get('Value') or '').strip().lower()
    if name not in TYPE_BITS:
        raise ValueError('unknown PhysicsObjectType ' + name)
    return TYPE_BITS[name], name


def spheres(kind, file):
    raw = data('collision/partial/' + file).read_bytes()
    if kind == 2:
        if len(raw) != 19 or raw[:3] != b'\xc5\x02\x00':
            raise ValueError('unexpected sphere scheme layout')
        return [tuple(finite(v) for v in struct.unpack_from('<4f', raw, 3))]
    if len(raw) < 7 or raw[:3] != b'\xc5\x0b\x00':
        raise ValueError('unexpected sphere collection layout')
    n = struct.unpack_from('<I', raw, 3)[0]
    if n > 4096 or len(raw) != 7 + 16 * n:
        raise ValueError('sphere collection size mismatch')
    return [tuple(finite(v) for v in struct.unpack_from('<4f', raw, 7 + 16 * i)) for i in range(n)]


def bounding(doc):
    s = doc.find('CollisionInformation/BoundingInformation/BoundingSphere')
    if s is None:
        return [0.0, 0.0, 0.0], 0.0
    c = s.find('Center/SFVector3')
    r = s.find('Radius/SFFloat')
    return [finite(float(c.get(k))) for k in ('X', 'Y', 'Z')], finite(float(r.get('Value')))


def text(b, s):
    raw = s.encode('utf-8'); b.extend(struct.pack('<I', len(raw))); b.extend(raw)


def game_resource_names():
    tree = parse(DATA / 'xml-files/gamelogicinfo/resourcetree.xml')
    names = {}
    for node in tree.iter('SFListItem'):
        name, value = node.find('SFName/SFString'), node.find('SFValue/SFInteger')
        if name is None or value is None:
            continue
        key, number = name.get('Value', '').strip().lower(), int(value.get('Value'))
        if not key or number <= 0:
            continue
        if key in names and names[key] != number:
            raise ValueError('ambiguous original game resource name ' + key)
        names[key] = number
    return names


def main(out=None, report=None):
    records = json.loads((PORT / 'reports/world_bindings_records.json').read_text(encoding='utf-8'))
    types = []; gaps = []; counts = {}; resources = game_resource_names(); resource_gaps = []
    def resource_id(doc, source):
        node = doc.find('GameInfo/ResourceType')
        name = (node.get('Value') or '').strip() if node is not None else ''
        if not name or name.lower() in ('null', '-1'):
            return -1
        number = resources.get(name.lower(), -1)
        if number < 0:
            resource_gaps.append(dict(source=source, name=name))
        return number
    for rec in records:
        fid = rec['id']
        try:
            doc = parse(data(rec['source']))
            bits, tname = physics_type(doc)
            center, radius = bounding(doc)
            st = doc.find('CollisionInformation/CollisionModelInformation/StaticScheme')
            kind, file, mesh, sph = 0, '', '', []
            if st is not None:
                kname = (st.find('Type').get('Value') or '').strip().upper()
                if kname not in SCHEMES:
                    raise ValueError('unsupported static scheme ' + kname)
                kind = SCHEMES[kname]
                file = safe((st.find('FileName').get('Value') or '').strip())
                if kind:
                    p = data('collision/partial/' + file)
                    if not p.is_file():
                        raise ValueError('scheme file absent ' + file)
                    if kind in (2, 0xb):
                        sph = spheres(kind, file)
                    else:
                        flags = p.read_bytes()[1]
                        if flags == 0x2c:
                            kind = 0x2c
                        elif flags == 0x0c:
                            if not file.endswith(SUFFIX):
                                raise ValueError('0x0c scheme without mesh name ' + file)
                            mesh = file[:-len(SUFFIX)]
                            if not (DATA / 'mesh' / mesh).is_file() and (DATA / 'mesh' / (mesh + '.sfm')).is_file():
                                mesh += '.sfm'   # scheme names without the .sfm extension [I]
                            elif not (DATA / 'mesh' / mesh).is_file() and (DATA / 'mesh' / (mesh + '.ter')).is_file():
                                mesh += '.ter'   # terrain: the tree indexes the .ter index buffer (ACTOR_INTEGRATION_2.md)
                            if not (DATA / 'mesh' / mesh).is_file():
                                raise ValueError('0x0c scheme mesh absent ' + mesh)
                        else:
                            raise ValueError('AABB flags %x' % flags)
            counts[kind] = counts.get(kind, 0) + 1
            types.append(dict(id=fid, type=bits, type_name=tname, resource=resource_id(doc, rec['source']), kind=kind, file=file, mesh=mesh, center=center, radius=radius, spheres=sph))
        except (ValueError, OSError, AttributeError, TypeError, ET.ParseError) as e:
            gaps.append(dict(id=fid, source=rec['source'], error=str(e)))
    actors = []
    # [ships 2026-11-01] the player ship hulls (xml/prop/all/boats_playercontrolled) are dynamic bodies too: their own
    # PhysicsInformation (LargeBoat / MediumBoat / SmallBoat + WaterTransition) was never compiled, so every hull fell back to
    # "Character assumed" (no boat water query, no boat turn on a normal server). Only files with a boat PhysicsObjectType
    # (the hulls; sails, wakes, rudders, chests keep their old path). Keys stay single-slash: the catalog lookup folds the
    # original "prop//all//..." resource spelling (world_collision.hpp normalizedSource).
    hull_sources = []
    for p in sorted((DATA / 'xml/prop/all/boats_playercontrolled').glob('*.xml')):
        node = parse(p).find('PhysicsInformation/PhysicsObjectType')
        if node is not None and (node.get('Value') or '').strip().lower() in ('smallboat', 'mediumboat', 'largeboat'):
            hull_sources.append(p)
    physics_sources = sorted((DATA / 'xml/animations').glob('*.xml')) + sorted((DATA / 'xml/special_effects').glob('*.xml')) + hull_sources
    for p in physics_sources:
        source = p.relative_to(DATA).as_posix().lower()
        try:
            doc = parse(p)
            if '/special_effects/' in source and doc.find('PhysicsInformation/PhysicsObjectType') is None:
                continue  # No new default inference for effect resources.
            bits, tname = physics_type(doc) if doc.find('PhysicsInformation/PhysicsObjectType') is not None else (0x40, 'default Character [I]')
            wt = doc.find('PhysicsInformation/WaterTransition')
            def wv(tag, default):
                n = wt.find(tag) if wt is not None else None
                return finite(float(n.get('Value'))) if n is not None else default
            actors.append(dict(source=source, type=bits, type_name=tname, resource=resource_id(doc, source), submerged=wv('Submerged', 2.0), surface=wv('Surface', 1.0),
                               touching=wv('Touching', 0.0), floating=wv('Floating', 1.5)))
        except (ValueError, OSError, AttributeError, TypeError, ET.ParseError) as e:
            gaps.append(dict(source=source, error=str(e)))
    b = bytearray(b'DFWC' + struct.pack('<III', 2, len(types), len(actors)))
    for t in types:
        b.extend(struct.pack('<IIiI', t['id'], t['type'], t['resource'], t['kind'])); text(b, t['file']); text(b, t['mesh'])
        b.extend(struct.pack('<4f', *t['center'], t['radius'])); b.extend(struct.pack('<I', len(t['spheres'])))
        for s in t['spheres']:
            b.extend(struct.pack('<4f', *s))
    for a in actors:
        text(b, a['source']); b.extend(struct.pack('<Ii4f', a['type'], a['resource'], a['submerged'], a['surface'], a['touching'], a['floating']))
    b.extend(struct.pack('<I', len(resources)))
    for name, number in sorted(resources.items()):
        text(b, name); b.extend(struct.pack('<i', number))
    (out or PORT / 'out/assets/world_collision.bin').write_bytes(b)
    (report or PORT / 'reports/world_collision.json').write_text(json.dumps(dict(types=len(types), scheme_kinds={hex(k): v for k, v in counts.items()},
        actors=len(actors), gaps=gaps, game_resource_names=len(resources), resource_gaps=resource_gaps), indent=1), encoding='utf-8')
    print(f'World collision: {len(types)} object types, {len(actors)} actor physics records, {len(gaps)} gaps')
    print(f'Original GameInfo resources: {len(resources)} names, {len(resource_gaps)} unresolved references')


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('--overlay', type=Path, help='overlay folder that mirrors dfdata (xml/..., collision/partial/...)')
    ap.add_argument('--out', type=Path, help='catalog output (required with --overlay; never out/assets/world_collision.bin)')
    a = ap.parse_args()
    shipped = (PORT / 'out/assets/world_collision.bin').resolve()
    if a.overlay is not None:
        if a.out is None or a.out.resolve() == shipped:
            ap.error('--overlay needs --out <new file>; the shipped catalog is not overwritten')
        if not (a.overlay / 'collision/partial').is_dir():
            ap.error('overlay has no collision/partial folder')
        OVERLAY = a.overlay.resolve()
    if a.out is not None:
        a.out.parent.mkdir(parents=True, exist_ok=True)
    main(a.out, a.out.with_name(a.out.stem + '_report.json') if a.out is not None else None)
