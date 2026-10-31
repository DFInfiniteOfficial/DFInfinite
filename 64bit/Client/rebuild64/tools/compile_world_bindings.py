"""Compile authored render references for every type used by copied SFLV levels.
No fallback shaders, filename-extension substitutions, or invented transforms.
"""
import collections, hashlib, json, re, struct
import xml.etree.ElementTree as ET
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64; PORT=ROOT/'rebuild64'; DATA=ROOT/'data/dev/dfdata'
def value(node,kind='SFString'):
    if node is None:return ''
    child=node.find(kind)
    if child is None:return ''
    return (child.get('Value') or child.findtext('Value') or '').strip()
def text(b,s):
    raw=s.encode('utf-8');b.extend(struct.pack('<I',len(raw)));b.extend(raw)
def direct_exists(folder,name):
    name=name.replace('\\','/').lower()
    if ':' in name or name.startswith('/') or any(part in ('.','..') for part in name.split('/')):return False
    path=(DATA/folder/name).resolve()
    return path.is_relative_to(DATA.resolve()) and path.is_file()
def main():
    raw=(PORT/'out/assets/archive_index.raw').read_bytes()
    catalog={struct.unpack_from('<I',raw,o+160)[0]:raw[o:o+160].split(b'\0')[0].decode('ascii') for o in range(0,len(raw),189)}
    uses=collections.Counter();levels=0
    for path in sorted((DATA/'level').glob('*.lvl')):
        data=path.read_bytes();assert data[:8]==b'SFLV\x01\x00\x00\x00'
        n,=struct.unpack_from('<I',data,24);assert 28+n*37<=len(data);levels+=1
        uses.update(struct.unpack_from('<I',data,28+i*37+33)[0] for i in range(n))
    records=[];unresolved=[];failures=[];types=collections.Counter();missing_mesh=[];missing_shader=[]
    for fid in sorted(uses):
        if fid not in catalog:unresolved.append(dict(id=fid,placements=uses[fid]));continue
        path=(DATA/catalog[fid]).resolve()
        try:
            if not path.is_relative_to(DATA.resolve()):raise ValueError('definition outside copied data root')
            content=path.read_bytes()
            if b'<!DOCTYPE' in content.upper() or b'<!ENTITY' in content.upper():raise ValueError('DTD/entity is not allowed')
            doc=ET.fromstring(content);info=doc.find('RenderInformation')
            if info is None:records.append(dict(id=fid,source=catalog[fid],kind='',mesh_version='',mesh='',shader_version='',global_enabled=False,global_shader='',subset_shaders=[],textures=[],render_xml=''));types['no_render_information']+=1;continue
            kind=value(info.find('ObjectType'));types[kind]+=1
            filename=info.find('FileName');mv=value(filename.find('ActiveVersion')) if filename is not None else ''
            mesh=value(filename.find(mv)) if filename is not None and mv else ''
            shaders=info.find('Shaders');sv=value(shaders.find('ActiveVersion')) if shaders is not None else ''
            active=shaders.find(sv) if shaders is not None and sv else None
            global_node=active.find('GlobalShader') if active is not None else None
            enabled=value(global_node,'SFBool').lower()=='true';global_shader=value(global_node)
            subsets=[];textures=[]
            if active is not None:
                for node in active.findall('SubsetShaders/*'):
                    match=re.fullmatch(r'Shader(\d+)',node.tag)
                    if match:subsets.append((int(match[1]),value(node),value(node,'SFInteger')))
            if shaders is not None:
                for subset in shaders.findall('DefaultTextures/*'):
                    match=re.fullmatch(r'Subset(\d+)',subset.tag)
                    if not match:continue
                    for node in subset:
                        slot=re.fullmatch(r'Texture(\d+)',node.tag)
                        if slot:textures.append((int(match[1]),int(slot[1]),value(node)))
            if mesh and not direct_exists('mesh',mesh):missing_mesh.append(dict(id=fid,name=mesh))
            for name in ([global_shader] if enabled else [s[1] for s in subsets]):
                if name and not direct_exists('xml/shader',name):missing_shader.append(dict(id=fid,name=name))
            records.append(dict(id=fid,source=catalog[fid],kind=kind,mesh_version=mv,mesh=mesh,shader_version=sv,
                global_enabled=enabled,global_shader=global_shader,subset_shaders=subsets,textures=textures,render_xml=ET.tostring(info,encoding='unicode')))
        except Exception as exc:failures.append(dict(id=fid,source=catalog[fid],error=str(exc)))
    b=bytearray(b'DFWB'+struct.pack('<II',1,len(records)))
    for r in records:
        b.extend(struct.pack('<I',r['id']))
        for key in ('source','kind','mesh_version','mesh','shader_version'):text(b,r[key])
        b.extend(struct.pack('<I',r['global_enabled']));text(b,r['global_shader'])
        b.extend(struct.pack('<I',len(r['subset_shaders'])))
        for subset,name,selector in r['subset_shaders']:b.extend(struct.pack('<I',subset));text(b,name);text(b,selector)
        b.extend(struct.pack('<I',len(r['textures'])))
        for subset,slot,name in r['textures']:b.extend(struct.pack('<II',subset,slot));text(b,name)
        text(b,r['render_xml'])
    (PORT/'out/assets/world_bindings.bin').write_bytes(b)
    (PORT/'reports/world_bindings_records.json').write_text(json.dumps(records,indent=2),encoding='utf-8')
    report=dict(compiled=not failures,levels=levels,placements=sum(uses.values()),unique_types=len(uses),records=len(records),
        kinds=types,unresolved_ids=unresolved,xml_failures=failures,missing_direct_mesh_references=missing_mesh,
        missing_direct_shader_references=missing_shader,binary_sha256=hashlib.sha256(b).hexdigest(),
        scope='Authored reference extraction only; no LOD/quality selection, multiset expansion, texture remapping, Euler interpretation or rendered-world parity')
    (PORT/'reports/world_bindings.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps({k:v for k,v in report.items() if k not in ('missing_direct_mesh_references','missing_direct_shader_references','unresolved_ids','xml_failures')},indent=2))
    print('XML failures:',len(failures),'missing direct meshes:',len(missing_mesh),'missing direct shaders:',len(missing_shader))
    return 0 if not failures else 1
if __name__=='__main__':raise SystemExit(main())
