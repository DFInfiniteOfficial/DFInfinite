"""Compare hidden presented camera travel with and without rigid mesh streaming."""
import hashlib,json,os,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64; REPORT=PORT/'reports'
captures={}
for mode in ('reference','streamed'):
    env=os.environ.copy();env.pop('DF64_DISABLE_CULLING',None)
    if mode=='reference':env['DF64_DISABLE_CULLING']='1'
    for frame in range(7):
        for ext in ('bgra','json'):(REPORT/f'region_s18_stream_frame{frame}_x64.{ext}').unlink(missing_ok=True)
    run=subprocess.run([str(PORT/'out/native/Release/dfclient64.exe'),'--region-stream-smoke'],cwd=PORT,env=env,capture_output=True,text=True)
    (REPORT/f'region_streaming_{mode}.log').write_text(run.stdout+run.stderr)
    assert run.returncode==0,run.stdout+run.stderr
    frames=[]
    for frame in range(7):
        pixels=(REPORT/f'region_s18_stream_frame{frame}_x64.bgra').read_bytes()
        metadata=json.loads((REPORT/f'region_s18_stream_frame{frame}_x64.json').read_text())
        assert len(pixels)==1024*1024*4 and hashlib.sha256(pixels).hexdigest()==metadata['scene']['sha256']
        assert metadata['scene']['unsupported_object_subsets']==metadata['scene']['missing_object_textures']==metadata['scene']['unresolved_object_instances']==0
        frames.append((pixels,metadata))
    captures[mode]=frames
rows=[]
for frame,(reference,streamed) in enumerate(zip(captures['reference'],captures['streamed'])):
    assert reference[0]==streamed[0],f'visible pixels changed at frame {frame}'
    meta=streamed[1];base=reference[1]
    assert meta['scene']['object_instances_drawn']+meta['culled_instances']==base['scene']['object_instances_drawn']
    rows.append(dict(frame=frame,sha256=meta['scene']['sha256'],culled=meta['culled_instances'],draws=meta['scene']['object_subsets_drawn'],reference_draws=base['scene']['object_subsets_drawn'],resident_meshes=meta['object_cached_meshes'],uploads=meta['mesh_uploads'],evictions=meta['mesh_evictions']))
assert sum(r['culled'] for r in rows)>0 and sum(r['evictions'] for r in rows)>0
assert rows[-1]['uploads']>0, 'camera return did not exercise resource reload'
report=dict(passed=True,frames=rows,scope='Exact x64 pixels against unculled same-shader path, camera out-and-back and mesh eviction/reload. No original-client, gameplay, full-world streaming or FPS parity claim.')
(REPORT/'region_streaming_parity.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
