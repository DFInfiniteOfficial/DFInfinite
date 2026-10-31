"""Exercise the actual presentation path, bounded and hidden, with deterministic camera input."""
import hashlib,json,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64;REPORT=PORT/'reports'
for frame in range(3):
    for suffix in ('json','bgra'):(REPORT/f'region_s18_viewer_frame{frame}_x64.{suffix}').unlink(missing_ok=True)
run=subprocess.run([str(PORT/'out/native/Release/dfclient64.exe'),'--region-viewer-smoke'],cwd=PORT,capture_output=True,text=True)
(REPORT/'region_viewer_smoke.log').write_text(run.stdout+run.stderr);assert run.returncode==0,run.stdout+run.stderr
frames=[]
for frame in range(3):
    b=(REPORT/f'region_s18_viewer_frame{frame}_x64.bgra').read_bytes();reference=(REPORT/f'region_s18_frame{frame}_x64.bgra').read_bytes()
    metadata=json.loads((REPORT/f'region_s18_viewer_frame{frame}_x64.json').read_text())
    assert len(b)==len(reference)==1024*1024*4 and hashlib.sha256(b).hexdigest()==metadata['scene']['sha256']
    changes=sum(a!=v for a,v in zip(b,reference));assert changes==0 if frame==0 else changes>100000
    assert metadata['scene']['unsupported_object_subsets']==0 and metadata['scene']['object_instances_drawn']==2179
    frames.append(dict(frame=frame,changed_bytes_from_stationary_camera=changes,sha256=metadata['scene']['sha256']))
report=dict(passed=True,presented_frames=3,frames=frames,scope='Hidden presentation with deterministic pan/zoom and resident resources; visible keyboard controls and device-loss recovery not manually tested')
(REPORT/'region_viewer_smoke.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
