from pathlib import Path
import json,hashlib,struct,datetime
own=Path(__file__).resolve().parents[1];base=own.parent
manifest=json.loads((own/'out/icheck/manifest.json').read_text())
for n,h in manifest['source_sha256'].items():
 if hashlib.sha256((base/n).read_bytes()).hexdigest()!=h:raise RuntimeError(f'{n} changed since integration check; rerun check and compile')
for n,h in manifest['patched_sha256'].items():
 if hashlib.sha256((own/'out/icheck'/n).read_bytes()).hexdigest()!=h:raise RuntimeError(f'{n} copy changed since check')
objects=list((own/'out/dfparticles.dir/Release').glob('*.obj'))
if not objects:raise RuntimeError('no compiled objects')
for obj in objects:
 if struct.unpack('<H',obj.read_bytes()[:2])[0]!=0x8664:raise RuntimeError(f'{obj} is not AMD64 COFF')
lib=own/'out/Release/dfparticles.lib'
inputs=[own/'CMakeLists.txt']+sorted((own/'src').glob('*'))
report={'utc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'status':'compile_only_success','configuration':'Release x64 /MT /W4 /WX','tests_run':False,'client_launched':False,'integration_applied':False,'library':str(lib),'library_sha256':hashlib.sha256(lib.read_bytes()).hexdigest(),'amd64_object_count':len(objects),'input_sha256':{str(f.relative_to(own)):hashlib.sha256(f.read_bytes()).hexdigest() for f in inputs if f.is_file()},'checked_middleware':manifest}
(own/'out/compile_report.json').write_text(json.dumps(report,indent=2))
print('Recorded compile-only result; AMD64 object files:',len(objects))
