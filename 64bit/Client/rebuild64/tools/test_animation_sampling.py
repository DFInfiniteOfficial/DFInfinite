"""Independent polynomial/linear oracle; not an original x86 playback oracle."""
import hashlib
import json
import struct
import subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64
PORT=ROOT/'rebuild64'
def f32(x): return struct.unpack('<f',struct.pack('<f',x))[0]
def expected(b):
    version,clips=struct.unpack_from('<II',b,4)
    assert version==2
    o=12; result=bytearray(); samples=0
    for _ in range(clips):
        count,=struct.unpack_from('<I',b,o+128); o+=152
        for _ in range(count):
            dt,n,fmt=struct.unpack_from('<dII',b,o+132); o+=148
            assert n
            channels=[]
            for c in range(7):
                mode=(fmt>>(4*c))&3; order=(fmt>>(4*c+2))&3
                if mode<2:
                    size=1 if mode==0 else n
                    values=struct.unpack_from('<'+'f'*size,b,o);o+=4*size
                    channels.append((mode,values))
                else:
                    assert mode==2
                    size,=struct.unpack_from('<H',b,o);o+=2
                    segments=[];end=0
                    for _ in range(size):
                        end+=b[o];o+=1
                        coeff=struct.unpack_from('<'+'f'*(order+1),b,o);o+=4*(order+1)
                        segments.append((end,coeff))
                    assert segments
                    channels.append((mode,segments))
            for index in (0,n//2,n-1):
                time=f32((index+0.25)*dt)
                for mode,values in channels:
                    if mode==0: value=values[0]
                    elif mode==1: value=f32(values[index]+(values[(index+1)%n]-values[index])*0.25)
                    else:
                        coeff=next((coeff for end,coeff in values if index<end),values[-1][1])
                        value=coeff[0]; power=time
                        for coefficient in coeff[1:]:
                            value=f32(value+power*coefficient);power=f32(power*time)
                    result+=struct.pack('<f',value);samples+=1
    assert o==len(b)
    return hashlib.sha256(result).hexdigest(),samples
def main():
    files=sorted((ROOT/'data/dev/dfdata/mesh/sfa').glob('*.sfas'))
    files=[p for p in files if struct.unpack_from('<I',p.read_bytes(),4)[0]==2]
    manifest=PORT/'tmp/sampling_manifest.tsv'
    manifest.write_text(''.join('animation-samples\t'+str(p)+'\n' for p in files),encoding='utf-8')
    run=subprocess.run([str(PORT/'out/native/Release/dfgeometry64.exe'),'--batch',str(manifest)],cwd=PORT,capture_output=True,text=True)
    (PORT/'reports/animation_sampling_native.jsonl').write_text(run.stdout,encoding='utf-8')
    rows=[json.loads(line) for line in run.stdout.splitlines()]
    assert len(rows)==len(files)
    failures=[]; samples=0
    for path,row in zip(files,rows):
        try:
            digest,count=expected(path.read_bytes());samples+=count
            assert row.get('geometrySha256')==digest,row
        except Exception as exc:failures.append(dict(file=str(path),error=str(exc)))
    report=dict(passed=not failures and run.returncode==0,files=len(files),channel_samples=samples,
                scope='Independent formula parity; not x86 binary or in-game playback parity',failures=failures)
    (PORT/'reports/animation_sampling.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps(report,indent=2))
    return 0 if report['passed'] else 1
if __name__=='__main__':raise SystemExit(main())
