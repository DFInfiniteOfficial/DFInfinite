import hashlib,json,struct,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64
records=json.loads((PORT/'reports/world_bindings_records.json').read_text(encoding='utf-8'))
canonical=bytearray()
def integer(i):canonical.extend(struct.pack('<I',i))
def string(s):b=s.encode('utf-8');integer(len(b));canonical.extend(b)
for r in records:
    integer(r['id'])
    for field in ('source','kind','mesh_version','mesh','shader_version','global_shader','render_xml'):string(r[field])
    integer(r['global_enabled']);integer(len(r['subset_shaders']))
    for slot,name,selector in r['subset_shaders']:integer(slot);string(name);string(selector)
    integer(len(r['textures']))
    for subset,slot,name in r['textures']:integer(subset);integer(slot);string(name)
run=subprocess.run([str(PORT/'out/native/Release/dfworld_binding_probe.exe')],capture_output=True,text=True,cwd=PORT)
assert run.returncode==0,run.stderr
native=json.loads(run.stdout);source=json.loads((PORT/'reports/world_bindings.json').read_text())
shader_rows=json.loads((PORT/'reports/shader_definitions_records.json').read_text(encoding='utf-8'))
shader_bytes=bytearray()
def shader_string(s):
    raw=s.encode('utf-8');shader_bytes.extend(struct.pack('<I',len(raw)));shader_bytes.extend(raw)
for row in sorted(shader_rows,key=lambda r:r['fields'][0]):
    for s in row['fields']:shader_string(s)
    shader_bytes.extend(struct.pack('<I',len(row['textures'])))
    for slot,name,kind,xml in row['textures']:
        shader_bytes.extend(struct.pack('<I',slot))
        for s in (name,kind,xml):shader_string(s)
    shader_string(row['xml'])
assert native['shader_definition_sha256']==hashlib.sha256(shader_bytes).hexdigest()
assert native['shader_definitions']==len(shader_rows)
shader_lookup={r['fields'][0]:r for r in shader_rows}
surface_bytes=bytearray();mesh_cache={};terrain_names=set();terrain_definitions=0;selected=0;missing_shader=0;required_slots=0;unbound_slots=0
terrain_chunks=0;terrain_palette_textures=0;unbound_details=[]
for record in records:
    name=record['mesh'].replace('\\','/').lower()
    if name not in mesh_cache:
        data=(PORT.parent/'data/dev/dfdata/mesh'/name).read_bytes()
        if data[:4]==b'SFTE':
            mesh_cache[name]=None;terrain_names.add(name)
            chunks,=struct.unpack_from('<I',data,16);offset=24
            for subset in range(chunks):
                count,=struct.unpack_from('<I',data,offset);offset+=4
                palette=struct.unpack_from('<'+'I'*count,data,offset);offset+=4*count
                candidates=[s for s in record['subset_shaders'] if s[0]==subset]
                shader_name=record['global_shader'] if record['global_enabled'] else candidates[0][1]
                assert shader_lookup[shader_name.lower()]['fields'][1].lower()==f'terrain_new_{count}mat.teq'
                assert all(0<=i<=32 for i in palette)
                terrain_chunks+=1;terrain_palette_textures+=count
        else:
            assert data[:8]==b'SFME\x01\0\0\0'
            count,=struct.unpack_from('<I',data,36);offset=40;ranges=[]
            for _ in range(count):
                textures,=struct.unpack_from('<I',data,offset)
                ranges.append(struct.unpack_from('<5I',data,offset+56));offset+=76
                for _ in range(textures):
                    length,=struct.unpack_from('<I',data,offset);offset+=4+length
            mesh_cache[name]=ranges
    if mesh_cache[name] is None:terrain_definitions+=1;continue
    for bounds in mesh_cache[name]:
        subset=bounds[0]
        if record['global_enabled']:shader_name=record['global_shader'].lower()
        else:
            candidates=[s for s in record['subset_shaders'] if s[0]==subset]
            assert len(candidates)<=1
            if candidates:assert candidates[0][2]=='1'
            shader_name=candidates[0][1].lower() if candidates else ''
        shader=shader_lookup.get(shader_name)
        shader_name=shader['fields'][0] if shader else ''
        surface_bytes.extend(struct.pack('<6I',record['id'],*bounds));encoded=shader_name.encode();surface_bytes.extend(struct.pack('<I',len(encoded)));surface_bytes.extend(encoded)
        if not shader:missing_shader+=1;continue
        selected+=1
        for slot,texture_name,kind,xml in shader['textures']:
            required_slots+=1
            if texture_name=='SF_DEFAULT':
                candidates=[t for t in record['textures'] if t[0]==subset and t[1]==slot]
                assert len(candidates)<=1
                if not candidates or not candidates[0][2]:
                    unbound_slots+=1
                    unbound_details.append(dict(type_id=record['id'],source=record['source'],mesh=name,subset=subset,slot=slot,shader=shader_name))
assert native['world_surface_sha256']==hashlib.sha256(surface_bytes).hexdigest()
for key,expected in [('unique_world_meshes',len(mesh_cache)-len(terrain_names)),('terrain_meshes',len(terrain_names)),('terrain_definitions',terrain_definitions),('terrain_chunks_verified',terrain_chunks),('terrain_palette_textures_verified',terrain_palette_textures),('selected_material_subsets',selected),('missing_subset_shaders',missing_shader),('required_texture_slots',required_slots),('default_slots_without_explicit_override',unbound_slots)]:assert native[key]==expected,(key,native[key],expected)
assert native['binding_sha256']==hashlib.sha256(canonical).hexdigest()
assert native['definitions']==len(records)==source['records']
assert native['levels']==source['levels'] and native['objects']==source['placements']
assert native['resolved']==source['placements']-sum(r['placements'] for r in source['unresolved_ids'])
raw=(PORT/'out/assets/archive_index.raw').read_bytes()
catalog={raw[o:o+160].split(b'\0')[0].decode('ascii').replace('\\','/').lower():struct.unpack_from('<I',raw,o+160)[0] for o in range(0,len(raw),189)}
terrain_rows=json.loads((PORT/'reports/terrain_materials_records.json').read_text());terrain_bytes=bytearray();layer_count=0
for row in terrain_rows:
    terrain_bytes.extend(struct.pack('<I',row['id']))
    for layer in row['layers']:
        for s in (layer['name'],layer['size']):
            encoded=s.encode();terrain_bytes.extend(struct.pack('<I',len(encoded)));terrain_bytes.extend(encoded)
        assert 'texture/dds/'+layer['name'].lower()+'.dds' in catalog
        layer_count+=1
assert native['terrain_material_sha256']==hashlib.sha256(terrain_bytes).hexdigest()
assert native['terrain_material_layers_resolved']==layer_count
(PORT/'reports/world_unbound_texture_slots.json').write_text(json.dumps(unbound_details,indent=2))
texture_bytes=bytearray();missing=[];resolved_textures=0;empty_textures=0
for r in records:
    for subset,slot,name in r['textures']:
        normalized=name.replace('\\','/').lower()
        assert ':' not in normalized and not normalized.startswith('/')
        assert not any(part in ('.','..') for part in normalized.split('/'))
        if '.' in normalized:normalized=normalized.rsplit('.',1)[0]+'.dds'
        path='texture/dds/'+normalized
        resource=catalog.get(path,0xffffffff)
        texture_bytes.extend(struct.pack('<4I',r['id'],subset,slot,resource))
        if not name:empty_textures+=1
        elif resource==0xffffffff:missing.append(dict(type_id=r['id'],subset=subset,slot=slot,authored=name,request=path))
        else:resolved_textures+=1
assert native['texture_resolution_sha256']==hashlib.sha256(texture_bytes).hexdigest()
assert native['definition_texture_resolved']==resolved_textures and native['definition_texture_missing']==len(missing)
assert native['definition_texture_empty']==empty_textures
(PORT/'reports/world_texture_resolution.json').write_text(json.dumps(dict(resolved=resolved_textures,empty=empty_textures,missing=missing),indent=2))
report=dict(passed=True,**native,scope='Original render references resolved to native level instances; not yet a world draw list')
(PORT/'reports/world_binding_parity.json').write_text(json.dumps(report,indent=2))
print(json.dumps(report,indent=2))
