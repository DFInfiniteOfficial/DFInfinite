"""Shared fog state updates vs directly evaluated parameters, x64 and x86."""
import hashlib,json,os,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64;REPORT=PORT/'reports'
captures={}
for mode,arch,exe in [('requests','x64','out/native/Release/dfclient64.exe'),('direct','x64','out/native/Release/dfclient64.exe'),('requests','x86','out/shader_x86/Release/dfshader_x86_oracle.exe')]:
    env=os.environ.copy();env['DF64_TEST_FOG_REQUESTS']='2' if mode=='direct' else '1'
    for frame in range(3):
        for ext in ('bgra','json'):(REPORT/f'region_s18_frame{frame}_{arch}.{ext}').unlink(missing_ok=True)
    run=subprocess.run([str(PORT/exe),'--region-frames'],cwd=PORT,env=env,capture_output=True,text=True,timeout=240)
    (REPORT/f'environment_{mode}_{arch}.log').write_text(run.stdout+run.stderr)
    assert run.returncode==0,run.stdout+run.stderr
    frames=[]
    for frame in range(3):
        pixels=(REPORT/f'region_s18_frame{frame}_{arch}.bgra').read_bytes();meta=json.loads((REPORT/f'region_s18_frame{frame}_{arch}.json').read_text())
        assert len(pixels)==1024*1024*4 and hashlib.sha256(pixels).hexdigest()==meta['scene']['sha256']
        frames.append((pixels,meta))
    captures[mode,arch]=frames
assert captures['requests','x64']==captures['direct','x64']==captures['requests','x86']
# Nonzero fog must visibly differ from the default captures at matching times.
default=json.loads((REPORT/'region_frames_parity.json').read_text())
frames=captures['requests','x64']
assert all(frames[i][1]['scene']['sha256']!=default['frames'][i]['sha256'] for i in (1,2))
report=dict(passed=True,frames=[x[1] for x in frames],scope='Numeric camera-relative fog request state consumed by terrain and props, exact direct-parameter and reconstructed x86/x64 parity. No live wire dispatcher, day-cycle or original-client parity claim.')
(REPORT/'environment_frames_parity.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
