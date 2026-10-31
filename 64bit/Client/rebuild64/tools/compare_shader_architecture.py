import json
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64
def read(name): return [json.loads(line) for line in (PORT/'reports'/name).read_text().splitlines()]
results=[]
for suffix in ('','_legacy'):
    x64=read('shader_compile'+suffix+'.jsonl');x86=read('shader_compile'+suffix+'_x86.jsonl')
    assert len(x64)==len(x86)==449
    differences=[]
    for a,b in zip(x64,x86):
        for key in ('file','passed','hresult','diagnostic'):
            if a[key]!=b[key]:differences.append(dict(file=a['file'],field=key,x64=a[key],x86=b[key]))
    results.append(dict(mode=suffix or 'baseline',effects=len(x64),compiled=sum(r['passed'] for r in x64),
                        differences=differences))
report=dict(passed=not any(r['differences'] for r in results),results=results,
            scope='x86/x64 D3DX9_32 compilation result and diagnostics parity; not pixel or game parity')
(PORT/'reports/shader_architecture_parity.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
print(json.dumps(report,indent=2))
raise SystemExit(0 if report['passed'] else 1)
