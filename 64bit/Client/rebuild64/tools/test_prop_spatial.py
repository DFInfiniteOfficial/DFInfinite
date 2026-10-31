"""Compare spatial broad phase against the existing per-object culling path."""
import hashlib,json,os,re,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64; REPORT=PORT/'reports'
captures={};rejections=[]
for mode in ('linear','spatial'):
    env=os.environ.copy()
    for name in ('DF64_DISABLE_CULLING','DF64_TEST_PROP_PAGES','DF64_DISABLE_PROP_INDEX','DF64_TEST_FOG_REQUESTS'):env.pop(name,None)
    if mode=='linear':env['DF64_DISABLE_PROP_INDEX']='1'
    for frame in range(7):
        for ext in ('bgra','json'):(REPORT/f'region_s18_stream_frame{frame}_x64.{ext}').unlink(missing_ok=True)
    run=subprocess.run([str(PORT/'out/native/Release/dfclient64.exe'),'--region-stream-smoke'],cwd=PORT,env=env,capture_output=True,text=True,timeout=240)
    (REPORT/f'prop_spatial_{mode}.log').write_text(run.stdout+run.stderr)
    assert run.returncode==0,run.stdout+run.stderr
    if mode=='spatial':rejections=[int(v) for v in re.findall(r'Prop spatial index rejected (\d+)',run.stdout)]
    frames=[]
    for frame in range(7):
        pixels=(REPORT/f'region_s18_stream_frame{frame}_x64.bgra').read_bytes()
        meta=json.loads((REPORT/f'region_s18_stream_frame{frame}_x64.json').read_text())
        assert len(pixels)==1024*1024*4 and hashlib.sha256(pixels).hexdigest()==meta['scene']['sha256']
        frames.append((pixels,meta))
    captures[mode]=frames
assert captures['linear']==captures['spatial'],'spatial selection changed pixels or resource counters'
assert len(rejections)==7 and max(rejections)>0
report=dict(passed=True,rejected_before_submission=rejections,frames=[x[1] for x in captures['spatial']],scope='S18 spatial broad phase vs linear per-object culling, exact pixels/counters. Not yet full-world page I/O or original-client parity.')
(REPORT/'prop_spatial_parity.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
