"""Run fresh x86/x64 original-material captures and compare every output byte."""
import hashlib,json,struct,subprocess,zlib,sys
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64;REPORT=PORT/'reports'
fixture=sys.argv[1] if len(sys.argv)>1 else 'mesh'
assert fixture in ('mesh','terrain')
prefix='original_'+fixture
def chunk(kind,data):return struct.pack('>I',len(data))+kind+data+struct.pack('>I',zlib.crc32(kind+data)&0xffffffff)
for arch,exe in [('x64','out/native/Release/dfgraphics_test.exe'),('x86','out/shader_x86/Release/dfshader_x86_oracle.exe')]:
    for suffix in ('json','bgra'):(REPORT/f'{prefix}_{arch}.{suffix}').unlink(missing_ok=True)
    run=subprocess.run([str(PORT/exe),'--original-'+fixture],capture_output=True,text=True,cwd=PORT)
    (REPORT/f'{prefix}_{arch}.log').write_text(run.stdout+run.stderr)
    assert run.returncode==0,run.stdout+run.stderr
a=(REPORT/f'{prefix}_x64.bgra').read_bytes();b=(REPORT/f'{prefix}_x86.bgra').read_bytes()
assert len(a)==len(b)==256*256*4
metadata=json.loads((REPORT/f'{prefix}_x64.json').read_text())
assert metadata==json.loads((REPORT/f'{prefix}_x86.json').read_text())
assert metadata['sha256']==hashlib.sha256(a).hexdigest()
differences=sum(x!=y for x,y in zip(a,b))
report=dict(passed=differences==0,differing_bytes=differences,**metadata,scope='Diagnostic camera and ambient lighting; compiler mode recorded explicitly; reconstructed x86/x64 harness parity, not original client scene parity')
(REPORT/f'{prefix}_parity.json').write_text(json.dumps(report,indent=2))
rows=bytearray()
for y in range(256):
    rows.append(0)
    for x in range(256):
        i=(y*256+x)*4;rows.extend((a[i+2],a[i+1],a[i]))
(REPORT/f'{prefix}_x64.png').write_bytes(b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>2I5B',256,256,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(rows))+chunk(b'IEND',b''))
print(json.dumps(report,indent=2));raise SystemExit(0 if report['passed'] else 1)
