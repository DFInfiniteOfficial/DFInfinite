"""Compare native x64 terrain-reader metadata with independently decoded copied assets."""
import json
import re
import struct
import subprocess
from pathlib import Path

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = dfi.CLIENT64
PORT = ROOT / 'rebuild64'
EXE = PORT / 'out/native/Release/dfassets64.exe'
assets = sorted((ROOT / 'data/dev/dfdata/mesh').glob('terrain_*.ter'))
if not assets:
    raise RuntimeError('No copied terrain assets')
selected = [assets[i] for i in sorted(set(round(j*(len(assets)-1)/23) for j in range(24)))]
results=[]
for path in selected:
    b=path.read_bytes()
    magic,version,nv,ni,nc=struct.unpack_from('<4sIIII',b)
    if magic != b'SFTE' or version != 1:
        raise RuntimeError('Unexpected terrain header')
    p=subprocess.run([str(EXE),'--terrain',str(path)],cwd=PORT,capture_output=True,text=True,timeout=30)
    m=re.search(r'vertices=(\d+) triangles=(\d+) materialChunks=(\d+)',p.stdout)
    ok=p.returncode==0 and m is not None and tuple(map(int,m.groups()))==(nv,ni//3,nc)
    results.append({'path':str(path.relative_to(ROOT)),'passed':ok,'vertices':nv,'triangles':ni//3,'native_output':p.stdout,'stderr':p.stderr})
    if not ok:
        raise RuntimeError('Native asset mismatch: '+str(path))
(PORT/'reports/terrain_asset_parity.json').write_text(json.dumps(results,indent=2))
print('PASS',len(results),'real copied terrain assets; counts match independent header decoding')
