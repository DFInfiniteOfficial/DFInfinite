"""Preserve actor multisets; resolve unique original assets and report gaps."""
import collections,json,struct,xml.etree.ElementTree as ET
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64;PORT=ROOT/'rebuild64';DATA=ROOT/'data/dev/dfdata'
def value(node,kind='SFString'):
    if node is None:return ''
    c=node.find(kind)
    return (c.get('Value') or c.findtext('Value') or '').strip() if c is not None else ''
def safe(name):
    name=name.replace('\\','/').lower()
    if not name or ':' in name or name.startswith('/') or any(x in ('','.','..') for x in name.split('/')):raise ValueError('unsafe resource name')
    return name
def main():
    assets=collections.defaultdict(list)
    for p in sorted((DATA/'mesh').rglob('*')):
        if p.is_file() and p.suffix.lower() in ('.sfam','.sfas'):assets[p.name.lower()].append(p.relative_to(DATA).as_posix().lower())
    records=[];unsupported=[];missing=[]
    for p in sorted((DATA/'xml/animations').glob('*.xml')):
        raw=p.read_bytes()
        if b'<!DOCTYPE' in raw.upper() or b'<!ENTITY' in raw.upper():raise ValueError('DTD/entity forbidden')
        info=ET.fromstring(raw).find('RenderInformation')
        if info is None or value(info.find('ObjectType'))!='ANIMATEDOBJECT':continue
        source=p.relative_to(DATA).as_posix().lower()
        try:
            files=info.find('FileName');version=value(files.find('ActiveVersion'));active=files.find(version);sets={}
            for group in ('Meshes','Animations'):
                parent=active.find(group)
                if parent is None:raise ValueError('non-multiset layout')
                count=int(value(parent.find('NumberOfSets'),'SFInteger'))
                if not 0<=count<=4096:raise ValueError('set count limit')
                expected={'NumberOfSets'}|{'Set'+str(i) for i in range(count)}
                if len(parent)!=len(expected) or {n.tag for n in parent}!=expected:raise ValueError('noncontiguous/duplicate set IDs')
                entries=[]
                for i in range(count):
                    authored=value(parent.find('Set'+str(i)));name=safe(authored);candidates=assets.get(Path(name).name,[])
                    if '/' in name:candidates=[x for x in candidates if x=='mesh/'+name]
                    resolved=candidates[0] if len(candidates)==1 else ''
                    if not resolved:missing.append(dict(source=source,group=group,set=i,authored=authored,candidates=candidates))
                    entries.append((authored,resolved))
                sets[group]=entries
            shaders=info.find('Shaders');sv=value(shaders.find('ActiveVersion'));shader=shaders.find(sv+'/GlobalShader')
            records.append(dict(source=source,version=version,shader_version=sv,global_shader=value(shader),global_enabled=value(shader,'SFBool').lower()=='true',meshes=sets['Meshes'],animations=sets['Animations']))
        except (ValueError,AttributeError,TypeError) as e:unsupported.append(dict(source=source,error=str(e)))
    b=bytearray(b'DFAC'+struct.pack('<II',1,len(records)))
    def text(s):
        raw=s.encode('utf-8');b.extend(struct.pack('<I',len(raw)));b.extend(raw)
    for r in records:
        for k in ('source','version','shader_version','global_shader'):text(r[k])
        b.extend(struct.pack('<I',r['global_enabled']))
        for k in ('meshes','animations'):
            b.extend(struct.pack('<I',len(r[k])))
            for authored,resolved in r[k]:text(authored);text(resolved)
    (PORT/'out/assets/actor_definitions.bin').write_bytes(b)
    (PORT/'reports/actor_definitions.json').write_text(json.dumps(dict(records=len(records),unsupported=unsupported,unresolved_resources=missing,definitions=records),indent=2),encoding='utf-8')
    print(f'Actor catalog: {len(records)} definitions, {len(unsupported)} unsupported layouts, {len(missing)} unresolved slots')
if __name__=='__main__':main()
