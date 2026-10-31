"""Replay the current world terrain build against previously verified reference hashes."""
from pathlib import Path
import json,subprocess,hashlib,os
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
p=dfi.REBUILD64;r=p/'reports';prior=json.loads((r/'world_streaming_parity.json').read_text())
env=os.environ.copy()
for name in ('DF64_DISABLE_CULLING','DF64_TEST_PROP_PAGES','DF64_TEST_FOG_REQUESTS'):env.pop(name,None)
for i in range(7):
    for ext in ('bgra','json'):(r/f'world_terrain_stream_frame{i}_x64.{ext}').unlink(missing_ok=True)
run=subprocess.run([str(p/'out/native/Release/dfclient64.exe'),'--world-stream-smoke'],cwd=p,env=env,capture_output=True,text=True,timeout=180)
(r/'dispatch_world_replay.log').write_text(run.stdout+run.stderr)
assert run.returncode==0,run.stdout+run.stderr
rows=[]
for old in prior['frames']:
    i=old['frame'];m=json.loads((r/f'world_terrain_stream_frame{i}_x64.json').read_text());pixels=(r/f'world_terrain_stream_frame{i}_x64.bgra').read_bytes()
    assert hashlib.sha256(pixels).hexdigest()==m['scene']['sha256']==old['sha256']
    assert m['scene']['instances']==614 and m['scene']['draws']==old['draws']
    for current,previous in [('terrain_culled','culled_tiles'),('resident_terrain','resident_tiles'),('terrain_uploads','uploads'),('terrain_evictions','evictions')]:assert m[current]==old[previous]
    rows.append(m)
(r/'dispatch_world_replay.json').write_text(json.dumps(dict(passed=True,frames=rows,scope='Fresh final binary streamed replay against previously verified unculled hashes/counters; full unculled world reference not rerun.'),indent=2))
print('PASS 7 world traversal frames: exact prior reference pixels and residency counters')
