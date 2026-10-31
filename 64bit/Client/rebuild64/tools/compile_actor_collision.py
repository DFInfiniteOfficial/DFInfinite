"""Compile actor collision shapes for spawn placement (013de9d0 / 013def60).

For every xml/animations/*.xml SFObject: CollisionInformation/BoundingInformation/BoundingSphere (centre,
radius = the collision-information radius R used for the 1.5R raise and the 4R contact sweep) and the
StaticScheme spheres. Scheme files (collision/partial/<name>, lower-case):
  SFSPHERECOLLISIONSCHEME           c5 02 00, then x y z r                      (type 2)
  SFSPHERECOLLECTIONCOLLISIONSCHEME c5 0b 00, u32 count, count * (x y z r)      (type 0xb)
  SFDUMMYCOLLISIONSCHEME            no spheres                                  (type 0)
Which scheme (static/dynamic) the original contact sweep uses is not traced; StaticScheme is compiled.
Output: out/assets/actor_collision.bin (DFCL v1), report: reports/actor_collision.json.
"""
import json,math,struct,xml.etree.ElementTree as ET
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64;PORT=ROOT/'rebuild64';DATA=ROOT/'data/dev/dfdata'
SCHEME_TYPES={'SFSPHERECOLLISIONSCHEME':2,'SFSPHERECOLLECTIONCOLLISIONSCHEME':0xb,'SFDUMMYCOLLISIONSCHEME':0}
def finite(v):
    if not math.isfinite(v):raise ValueError('non-finite collision value')
    return v
def read_scheme(kind,name):
    if kind==0:return []
    if '/' in name or '\\' in name or ':' in name or name.startswith('.'):raise ValueError('unsafe scheme name')
    raw=(DATA/'collision/partial'/name.lower()).read_bytes()
    if kind==2:
        if len(raw)!=19 or raw[:3]!=b'\xc5\x02\x00':raise ValueError('unexpected sphere scheme layout')
        return [tuple(finite(v) for v in struct.unpack_from('<4f',raw,3))]
    if len(raw)<7 or raw[:3]!=b'\xc5\x0b\x00':raise ValueError('unexpected sphere collection layout')
    count=struct.unpack_from('<I',raw,3)[0]
    if count>4096 or len(raw)!=7+16*count:raise ValueError('sphere collection size mismatch')
    return [tuple(finite(v) for v in struct.unpack_from('<4f',raw,7+16*i)) for i in range(count)]
def main():
    records=[];unsupported=[]
    for p in sorted((DATA/'xml/animations').glob('*.xml')):
        raw=p.read_bytes()
        if b'<!DOCTYPE' in raw.upper() or b'<!ENTITY' in raw.upper():raise ValueError('DTD/entity forbidden')
        source=p.relative_to(DATA).as_posix().lower()
        try:
            root=ET.fromstring(raw);info=root.find('CollisionInformation')
            if info is None:raise ValueError('no CollisionInformation')
            sphere=info.find('BoundingInformation/BoundingSphere')
            c=sphere.find('Center/SFVector3');center=[finite(float(c.get(k))) for k in ('X','Y','Z')]
            radius=finite(float(sphere.find('Radius/SFFloat').get('Value')))
            static=info.find('CollisionModelInformation/StaticScheme')
            kind_name=static.find('Type').get('Value').strip().upper();name=static.find('FileName').get('Value').strip()
            if kind_name not in SCHEME_TYPES:raise ValueError('unsupported scheme type '+kind_name)
            kind=SCHEME_TYPES[kind_name];spheres=read_scheme(kind,name)
            records.append(dict(source=source,center=center,radius=radius,scheme=kind_name,scheme_type=kind,file=name.lower(),spheres=spheres))
        except (ValueError,AttributeError,TypeError,OSError) as e:unsupported.append(dict(source=source,error=str(e)))
    b=bytearray(b'DFCL'+struct.pack('<II',1,len(records)))
    for r in records:
        s=r['source'].encode('utf-8');b.extend(struct.pack('<I',len(s)));b.extend(s)
        b.extend(struct.pack('<4f',*r['center'],r['radius']));b.extend(struct.pack('<II',r['scheme_type'],len(r['spheres'])))
        for sp in r['spheres']:b.extend(struct.pack('<4f',*sp))
    (PORT/'out/assets/actor_collision.bin').write_bytes(b)
    (PORT/'reports/actor_collision.json').write_text(json.dumps(dict(records=len(records),unsupported=unsupported,shapes=records),indent=1),encoding='utf-8')
    print(f'Actor collision: {len(records)} shapes, {len(unsupported)} unsupported')
if __name__=='__main__':main()
