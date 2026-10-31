"""Tile residency across the complete terrain catalog, compared with unculled draws."""
import hashlib,json,os,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64;REPORT=PORT/'reports';captures={}
for mode in ('streamed','reference'):
    env=os.environ.copy();env.pop('DF64_DISABLE_CULLING',None)
    if mode=='reference':env['DF64_DISABLE_CULLING']='1'
    for frame in range(7):
        for ext in ('json','bgra'):(REPORT/f'world_terrain_stream_frame{frame}_x64.{ext}').unlink(missing_ok=True)
    run=subprocess.run([str(PORT/'out/native/Release/dfclient64.exe'),'--world-stream-smoke'],cwd=PORT,env=env,capture_output=True,text=True)
    (REPORT/f'world_streaming_{mode}.log').write_text(run.stdout+run.stderr);assert run.returncode==0,run.stdout+run.stderr
    captures[mode]=[]
    for frame in range(7):
        raw=(REPORT/f'world_terrain_stream_frame{frame}_x64.bgra').read_bytes()
        meta=json.loads((REPORT/f'world_terrain_stream_frame{frame}_x64.json').read_text())
        assert len(raw)==1024*1024*4 and hashlib.sha256(raw).hexdigest()==meta['scene']['sha256']
        captures[mode].append((raw,meta))
    print(mode,'world traversal completed',flush=True)
rows=[]
for frame,(streamed,reference) in enumerate(zip(captures['streamed'],captures['reference'])):
    assert streamed[0]==reference[0],f'world pixels changed in frame {frame}'
    meta=streamed[1];base=reference[1];assert meta['scene']['instances']==base['scene']['instances']==614
    rows.append(dict(frame=frame,culled_tiles=meta['terrain_culled'],resident_tiles=meta['resident_terrain'],uploads=meta['terrain_uploads'],evictions=meta['terrain_evictions'],draws=meta['scene']['draws'],reference_draws=base['scene']['draws'],sha256=meta['scene']['sha256']))
assert all(row['culled_tiles']>500 for row in rows)
assert sum(row['evictions'] for row in rows)>0 and rows[-1]['uploads']>0
assert max(row['resident_tiles'] for row in rows)<614
report=dict(passed=True,frames=rows,scope='Synchronous terrain mesh residency over all 614 tiles. No non-S18 props, async I/O, texture eviction, gameplay or original-client fidelity claim.')
(REPORT/'world_streaming_parity.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
