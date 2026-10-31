"""A world-page batch must have the same pixels and resource lifetime as one level."""
import hashlib,json,os,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64; REPORT=PORT/'reports'
captures={}
for mode in ('single','pages'):
    env=os.environ.copy()
    for name in ('DF64_DISABLE_CULLING','DF64_TEST_PROP_PAGES'):env.pop(name,None)
    if mode=='pages':env['DF64_TEST_PROP_PAGES']='1'
    for frame in range(7):
        for ext in ('bgra','json'):(REPORT/f'region_s18_stream_frame{frame}_x64.{ext}').unlink(missing_ok=True)
    run=subprocess.run([str(PORT/'out/native/Release/dfclient64.exe'),'--region-stream-smoke'],cwd=PORT,env=env,capture_output=True,text=True,timeout=240)
    (REPORT/f'prop_pages_{mode}.log').write_text(run.stdout+run.stderr)
    assert run.returncode==0,run.stdout+run.stderr
    frames=[]
    for frame in range(7):
        pixels=(REPORT/f'region_s18_stream_frame{frame}_x64.bgra').read_bytes()
        meta=json.loads((REPORT/f'region_s18_stream_frame{frame}_x64.json').read_text())
        assert len(pixels)==1024*1024*4 and hashlib.sha256(pixels).hexdigest()==meta['scene']['sha256']
        frames.append((pixels,meta))
    captures[mode]=frames
rows=[]
for frame,(single,pages) in enumerate(zip(captures['single'],captures['pages'])):
    assert single==pages, f'page batching changed pixels or cache lifetime at frame {frame}'
    meta=pages[1]
    assert meta['scene']['unsupported_object_subsets']==meta['scene']['missing_object_textures']==meta['scene']['unresolved_object_instances']==0
    rows.append(dict(frame=frame,sha256=meta['scene']['sha256'],resident_meshes=meta['object_cached_meshes'],uploads=meta['mesh_uploads'],evictions=meta['mesh_evictions'],resident_textures=meta['object_cached_textures'],texture_uploads=meta['object_texture_uploads'],texture_evictions=meta['object_texture_evictions']))
assert sum(r['evictions'] for r in rows)>0 and rows[-1]['uploads']>0
assert sum(r['texture_evictions'] for r in rows)>0 and rows[-1]['texture_uploads']>0
report=dict(passed=True,pages=19,frames=rows,scope='Same S18 placements split across 17 ordered pages and two empty pages. Exact pixels and all counters; shared frame aging, eviction and return reload. Does not establish world spatial selection or original-client parity.')
(REPORT/'prop_pages_parity.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
