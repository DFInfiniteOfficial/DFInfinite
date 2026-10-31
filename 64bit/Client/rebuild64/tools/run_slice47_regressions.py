"""Slice 47 (PERF P5/P6 + actor root bone) regression run; raw stdout compared with the slice46 baseline (kept unchanged).
Optional argv[1]: output folder under reports/integration (default slice47_regressions); argv[2]: baseline folder (default slice46_regressions)."""
import hashlib,json,os,subprocess,sys,time
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
root=dfi.CLIENT64
port=root/'rebuild64';out=port/'reports/integration'/(sys.argv[1] if len(sys.argv)>1 else 'slice47_regressions');out.mkdir(parents=True,exist_ok=True)
env=os.environ.copy()
for key in list(env):
 if key.startswith('DF64_'): env.pop(key)
env['TEMP']=env['TMP']=str(port/'tmp');env['PYTHONDONTWRITEBYTECODE']='1'
names=['verify_actor_timer_evidence','extract_object_request_types','verify_assemble_spawn_evidence','test_actor_timer_frames','test_actor_frames','test_region_frames','test_environment_frames','test_prop_spatial','test_prop_pages','test_world_prop_pages','test_region_streaming','test_world_stream_replay','test_world_actors']
results=[]
for name in names:
 start=time.monotonic();log=out/(name+'.log')
 with log.open('wb') as f: run=subprocess.run([sys.executable,'-I',str(port/'tools'/(name+'.py'))],cwd=root,env=env,stdout=f,stderr=subprocess.STDOUT)
 data=log.read_bytes();previous=(port/'reports/integration'/(sys.argv[2] if len(sys.argv)>2 else 'slice46_regressions')/(name+'.log')).read_bytes()
 result={'name':name,'exit':run.returncode,'seconds':round(time.monotonic()-start,3),'byte_identical_baseline':data==previous,'sha256':hashlib.sha256(data).hexdigest()};results.append(result)
 (out/'regression_summary.json').write_text(json.dumps(results,indent=2)+'\n',encoding='utf-8')
 print(json.dumps(result),flush=True)
 if run.returncode: print(data[-2500:].decode(errors='replace'),flush=True)
sys.exit(1 if any(r['exit'] for r in results) else 0)
