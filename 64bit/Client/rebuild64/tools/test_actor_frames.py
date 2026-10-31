"""Original goblin fixture: fresh x64/x86 pixels and changing animated silhouette."""
import hashlib,json,subprocess,struct,zlib,xml.etree.ElementTree as ET
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64;REPORT=PORT/'reports';DATA=PORT.parent/'data/dev/dfdata'
doc=ET.parse(DATA/'xml/animations/goblin_scout.xml')
assert doc.find('.//FileName/Normal/Meshes/Set0/SFString').get('Value')=='goblin_scout.sfam'
assert doc.find('.//FileName/Normal/Animations/Set0/SFString').get('Value')=='goblins.sfas'
assert doc.find('.//Shaders/ActiveVersion/SFString').get('Value')=='Normal'
assert doc.find('.//Shaders/Normal/GlobalShader/SFBool').get('Value').lower()=='true'
assert doc.find('.//Shaders/Normal/GlobalShader/SFString').get('Value')=='shaderanimalphametal.xml'
shader=ET.parse(DATA/'xml/shader/shaderanimalphametal.xml')
assert shader.find('.//RenderEffect/SFString').get('Value')=='animationalphametal.teq'
for arch,exe in [('x64','out/native/Release/dfclient64.exe'),('x86','out/shader_x86/Release/dfshader_x86_oracle.exe')]:
    for frame in range(3):
        for ext in ('json','bgra'):(REPORT/f'actor_goblin_frame{frame}_{arch}.{ext}').unlink(missing_ok=True)
    run=subprocess.run([str(PORT/exe),'--actor-frames'],cwd=PORT,capture_output=True,text=True)
    (REPORT/f'actor_frames_{arch}.log').write_text(run.stdout+run.stderr)
    assert run.returncode==0,run.stdout+run.stderr
rows=[];first=None
for frame in range(3):
    a=(REPORT/f'actor_goblin_frame{frame}_x64.bgra').read_bytes();b=(REPORT/f'actor_goblin_frame{frame}_x86.bgra').read_bytes()
    x=json.loads((REPORT/f'actor_goblin_frame{frame}_x64.json').read_text());y=json.loads((REPORT/f'actor_goblin_frame{frame}_x86.json').read_text())
    assert a==b and x==y and len(a)==512*512*4 and hashlib.sha256(a).hexdigest()==x['sha256']
    mask=[a[i:i+4]!=b'\x30\x20\x10\xff' for i in range(0,len(a),4)]
    if first is None:first=mask
    changed=sum(v!=w for v,w in zip(mask,first));assert frame==0 or changed>1000
    rows.append(dict(**x,silhouette_changed_pixels=changed))
    raw=b''.join(b'\0'+b''.join(bytes((a[i+2],a[i+1],a[i])) for i in range(y*512*4,(y+1)*512*4,4)) for y in range(512))
    def chunk(k,d):return struct.pack('>I',len(d))+k+d+struct.pack('>I',zlib.crc32(k+d)&0xffffffff)
    (REPORT/f'actor_goblin_frame{frame}_x64.png').write_bytes(b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>2I5B',512,512,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(raw))+chunk(b'IEND',b''))
report=dict(passed=True,frames=rows,scope='Authored goblin assets, compressed full-body run clip and unchanged original skin shader. Reconstructed x86/x64 harness parity, not original-client animation/controller parity or gameplay actors.')
(REPORT/'actor_frames_parity.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
