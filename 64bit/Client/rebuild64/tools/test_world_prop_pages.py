"""Compare real requested S18/T18 page residency with direct page loading."""
import hashlib,json,os,re,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64; REPORT=PORT/'reports'
captures={};residency=[]
for mode in ('direct','resident'):
    env=os.environ.copy()
    for name in ('DF64_DISABLE_CULLING','DF64_TEST_PROP_PAGES','DF64_DISABLE_PROP_INDEX','DF64_TEST_FOG_REQUESTS','DF64_TEST_WORLD_PROP_PAGES'):env.pop(name,None)
    env['DF64_TEST_WORLD_PROP_PAGES']='2' if mode=='direct' else '1'
    for frame in range(7):
        for ext in ('bgra','json'):(REPORT/f'region_s18_stream_frame{frame}_x64.{ext}').unlink(missing_ok=True)
    (REPORT/'region_s18_unsupported.jsonl').unlink(missing_ok=True)
    run=subprocess.run([str(PORT/'out/native/Release/dfclient64.exe'),'--region-stream-smoke'],cwd=PORT,env=env,capture_output=True,text=True,timeout=240)
    (REPORT/f'world_prop_pages_{mode}.log').write_text(run.stdout+run.stderr)
    assert run.returncode==0,run.stdout+run.stderr
    if mode=='resident':assert (REPORT/'region_s18_unsupported.jsonl').exists();gaps=[json.loads(l) for l in (REPORT/'region_s18_unsupported.jsonl').read_text().splitlines() if l.strip()]
    if mode=='resident':residency=[tuple(map(int,v)) for v in re.findall(r'World prop pages: (\d+) loads, (\d+) evictions, (\d+) resident',run.stdout)]
    frames=[]
    for frame in range(7):
        pixels=(REPORT/f'region_s18_stream_frame{frame}_x64.bgra').read_bytes()
        meta=json.loads((REPORT/f'region_s18_stream_frame{frame}_x64.json').read_text())
        assert len(pixels)==1024*1024*4 and hashlib.sha256(pixels).hexdigest()==meta['scene']['sha256']
        assert all(meta['scene'][name]==0 for name in ('missing_object_textures','unresolved_object_instances')),meta
        frames.append((pixels,meta))
    captures[mode]=frames
assert captures['direct']==captures['resident'],'page residency changed pixels or resource counters'
assert [x[1]['scene']['unsupported_object_subsets'] for x in captures['resident']]==[0]*7,[x[1]['scene']['unsupported_object_subsets'] for x in captures['resident']]
assert residency==[(1,0,1),(1,1,1),(0,0,1),(0,0,1),(0,0,1),(1,0,2),(0,1,1)]
shader_gaps=[g for g in gaps if g.get('reason')=='shader integration pending']
assert not any(g.get('truncated') for g in gaps),'gap log truncated'
# The four T18 gaps found by the deduplicated all-frame gap log (reports/t18_gap_identification_before_shaders.json)
# are now rendered with their unchanged original effects; any new gap on any frame fails the test.
assert not gaps,gaps
report=dict(passed=True,unsupported_t18_subsets=shader_gaps,complete_material_coverage_for_tested_pages=True,original_engine_comparison=False,wind_recovered=False,page_load_eviction_residency=residency,frames=[x[1] for x in captures['resident']],scope='Real S18/T18 requested page changes and CPU eviction/reload, exact direct-loading pixels and GPU counters. Explicit page selection; not automatic full-world coverage or async streaming.')
(REPORT/'world_prop_pages_parity.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
