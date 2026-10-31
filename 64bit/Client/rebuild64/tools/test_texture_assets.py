"""Compare x64 DDS dimensions/mips/format and unchanged compressed payloads."""
import hashlib,json,struct,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64;PORT=ROOT/'rebuild64'
def main():
    files=sorted((ROOT/'data/dev/dfdata').rglob('*.dds'))
    manifest=PORT/'tmp/texture_manifest.tsv';manifest.write_text(''.join('texture\t'+str(p)+'\n' for p in files))
    print('Validating',len(files),'DDS assets',flush=True)
    run=subprocess.run([str(PORT/'out/native/Release/dfgeometry64.exe'),'--batch',str(manifest)],cwd=PORT,capture_output=True,text=True)
    (PORT/'reports/texture_native.jsonl').write_text(run.stdout)
    rows=[json.loads(s) for s in run.stdout.splitlines()];assert len(rows)==len(files)
    failures=[];formats={};cubes=0
    for p,row in zip(files,rows):
        try:
            assert 'error' not in row,row.get('error')
            b=p.read_bytes();height,width=struct.unpack_from('<II',b,12);mips=max(1,struct.unpack_from('<I',b,28)[0]);flags,fmt=struct.unpack_from('<II',b,80)
            if not flags&4:fmt=21
            faces=1;caps2,=struct.unpack_from('<I',b,112)
            if caps2&0x200:faces=sum(bool(caps2&(0x400<<i)) for i in range(6));cubes+=1
            expected=dict(width=width,height=height,mips=mips,format=fmt,surfaces=mips*faces,geometrySha256=hashlib.sha256(b[128:]).hexdigest())
            for key,value in expected.items():assert row[key]==value,(key,row[key],value)
            assert row['roundTrip'];formats[str(fmt)]=formats.get(str(fmt),0)+1
        except Exception as exc:failures.append({'file':str(p.relative_to(ROOT)),'error':str(exc)})
    report=dict(passed=not failures and run.returncode==0,files=len(files),cubemaps=cubes,formats=formats,failures=failures)
    (PORT/'reports/texture_asset_parity.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2))
    return 0 if report['passed'] else 1
if __name__=='__main__':raise SystemExit(main())
