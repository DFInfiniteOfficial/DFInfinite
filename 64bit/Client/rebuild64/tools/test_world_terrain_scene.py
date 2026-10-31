"""Assemble every original terrain placement and compare native world captures."""
import hashlib,json,struct,subprocess,zlib,sys
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64;REPORT=PORT/'reports';DATA=PORT.parent/'data/dev/dfdata'
region=len(sys.argv)>1 and sys.argv[1]=='region'
prefix='region_s18' if region else 'world_terrain'
for arch,exe in [('x64','out/native/Release/dfclient64.exe'),('x86','out/shader_x86/Release/dfshader_x86_oracle.exe')]:
    for suffix in ('json','bgra'):(REPORT/f'{prefix}_{arch}.{suffix}').unlink(missing_ok=True)
    run=subprocess.run([str(PORT/exe),'--region-s18' if region else '--world-terrain'],capture_output=True,text=True,cwd=PORT)
    (REPORT/f'{prefix}_{arch}.log').write_text(run.stdout+run.stderr)
    assert run.returncode==0,run.stdout+run.stderr
    print(arch,'world render completed',flush=True)
rows=json.loads((REPORT/'world_bindings_records.json').read_text());terrain={r['id']:r for r in rows if r['mesh'].endswith('.ter')}
identity=bytearray();instances=chunks=vertices=triangles=0
for path in sorted((DATA/'level').glob('*.lvl')):
    if region and path.name!='s18.lvl':continue
    b=path.read_bytes();count,=struct.unpack_from('<I',b,24)
    for i in range(count):
        offset=28+i*37;guid,space=struct.unpack_from('<II',b,offset);type_id,=struct.unpack_from('<I',b,offset+33)
        if type_id not in terrain:continue
        assert space==0 and b[offset+8]==1 and not any(struct.unpack_from('<3f',b,offset+21))
        identity.extend(struct.pack('<II',guid,type_id));identity.extend(b[offset+9:offset+21]);instances+=1
        t=(DATA/'mesh'/terrain[type_id]['mesh']).read_bytes();nv,ni,nc=struct.unpack_from('<III',t,8)
        vertices+=nv;triangles+=ni//3;chunks+=nc
a=(REPORT/f'{prefix}_x64.bgra').read_bytes();b=(REPORT/f'{prefix}_x86.bgra').read_bytes()
assert len(a)==len(b)==1024*1024*4
metadata=json.loads((REPORT/f'{prefix}_x64.json').read_text())
assert metadata==json.loads((REPORT/f'{prefix}_x86.json').read_text())
metadata={**metadata.pop('scene'),**metadata}
for key,value in [('instances',instances),('chunks',chunks),('vertices',vertices),('triangles',triangles),('placement_sha256',hashlib.sha256(identity).hexdigest()),('sha256',hashlib.sha256(a).hexdigest())]:assert metadata[key]==value,(key,metadata[key],value)
differences=sum(x!=y for x,y in zip(a,b))
if region:assert metadata['object_instances_drawn']==2179 and metadata['object_subsets_drawn']==6803 and metadata['unresolved_object_instances']==metadata['unsupported_object_subsets']==metadata['missing_object_textures']==0
report=dict(passed=differences==0,differing_bytes=differences,**metadata,terrain_compiler='original_flags',object_compiler='experimental_d3dx31' if region else None,scope='Offline bootstrap scene with original terrain and supported region materials; diagnostic camera/lighting; unimplemented materials explicitly reported; no original-client visual or gameplay parity')
(REPORT/f'{prefix}_parity.json').write_text(json.dumps(report,indent=2))
def chunk(kind,data):return struct.pack('>I',len(data))+kind+data+struct.pack('>I',zlib.crc32(kind+data)&0xffffffff)
pixels=bytearray()
for y in range(1024):
    pixels.append(0)
    for x in range(1024):
        i=(y*1024+x)*4;pixels.extend((a[i+2],a[i+1],a[i]))
(REPORT/f'{prefix}_x64.png').write_bytes(b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>2I5B',1024,1024,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(pixels))+chunk(b'IEND',b''))
print(json.dumps(report,indent=2));raise SystemExit(0 if report['passed'] else 1)
