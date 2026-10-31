"""Verify animated resident scene frames through bootstrap and independent x86 harness."""
import json,hashlib,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64;REPORT=PORT/'reports'
for arch,exe in [('x64','out/native/Release/dfclient64.exe'),('x86','out/shader_x86/Release/dfshader_x86_oracle.exe')]:
    for frame in range(3):
        for suffix in ('json','bgra'):(REPORT/f'region_s18_frame{frame}_{arch}.{suffix}').unlink(missing_ok=True)
    run=subprocess.run([str(PORT/exe),'--region-frames'],cwd=PORT,capture_output=True,text=True)
    (REPORT/f'region_frames_{arch}.log').write_text(run.stdout+run.stderr)
    assert run.returncode==0,run.stdout+run.stderr
results=[];first=None;cache=None
for frame in range(3):
    a=(REPORT/f'region_s18_frame{frame}_x64.bgra').read_bytes();b=(REPORT/f'region_s18_frame{frame}_x86.bgra').read_bytes()
    x=json.loads((REPORT/f'region_s18_frame{frame}_x64.json').read_text());y=json.loads((REPORT/f'region_s18_frame{frame}_x86.json').read_text())
    assert len(a)==len(b)==1024*1024*4 and a==b and x==y
    assert x['frame']==frame and x['time']==frame*.375 and x['scene']['sha256']==hashlib.sha256(a).hexdigest()
    assert x['scene']['object_instances_drawn']==2179 and x['scene']['object_subsets_drawn']==6803
    assert x['scene']['unsupported_object_subsets']==x['scene']['missing_object_textures']==x['scene']['unresolved_object_instances']==0
    counts=[x[k] for k in ('object_cached_meshes','object_cached_textures','object_cached_effects')]
    if cache is None:cache=counts
    assert cache==counts
    if first is None:first=a
    changed=sum(v!=w for v,w in zip(first,a));assert frame==0 or changed>100
    results.append(dict(frame=frame,time=x['time'],changed_bytes_from_frame0=changed,sha256=x['scene']['sha256'],cached_resources=counts))
report=dict(passed=True,frames=results,scope='Resident scene resources and deterministic time advancement; diagnostic calm wind/lighting, not original-client environment or real-time performance parity')
(REPORT/'region_frames_parity.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
