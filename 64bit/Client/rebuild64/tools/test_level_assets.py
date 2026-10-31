"""Exact persistent file-ID resolution and binary level parity, never bounds guessing."""
import bz2
import hashlib
import json
import struct
import subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64; PORT=ROOT/'rebuild64'; DATA=ROOT/'data/dev/dfdata'
def main():
    packed=(ROOT/'data/dfdata.sfai').read_bytes(); offset=struct.unpack_from('<I',packed,24)[0]
    raw=bz2.decompress(b'BZh9'+packed[offset+4:]); catalog={}
    for o in range(0,len(raw),189):
        file_id,=struct.unpack_from('<I',raw,o+160); name=raw[o:o+160].split(b'\0')[0]
        assert file_id not in catalog
        catalog[file_id]=name
    files=sorted((DATA/'level').glob('*.lvl'))
    manifest=PORT/'tmp/level_manifest.tsv'; manifest.write_text(''.join('level\t'+str(p)+'\n' for p in files))
    run=subprocess.run([str(PORT/'out/native/Release/dfgeometry64.exe'),'--batch',str(manifest)],cwd=PORT,capture_output=True,text=True)
    (PORT/'reports/level_native.jsonl').write_text(run.stdout)
    rows=[json.loads(s) for s in run.stdout.splitlines()]; assert len(rows)==len(files)
    failures=[]; missing={}; objects=resolved=0; unique=set()
    for p,row in zip(files,rows):
        try:
            assert 'error' not in row,row.get('error')
            b=p.read_bytes(); n,=struct.unpack_from('<I',b,24); canonical=bytearray(); found=0
            for i in range(n):
                record=b[28+i*37:28+(i+1)*37]; fid,=struct.unpack_from('<I',record,33); unique.add(fid)
                name=catalog.get(fid,b'')
                if name:found+=1
                else:missing[fid]=missing.get(fid,0)+1
                canonical+=record+name+b'\0'
            assert row['roundTrip'] and row['objects']==n and row['resolved']==found
            assert row['geometrySha256']==hashlib.sha256(canonical).hexdigest()
            objects+=n;resolved+=found
        except Exception as exc:failures.append({'file':str(p.relative_to(ROOT)),'error':str(exc)})
    absent=[catalog[fid].decode('latin1') for fid in sorted(unique) if fid in catalog and not (DATA/catalog[fid].decode('latin1')).is_file()]
    report=dict(passed=not failures and run.returncode==0,levels=len(files),objects=objects,resolved=resolved,
                unique_types=len(unique),unresolved_ids=missing,missing_loose_definitions=absent,failures=failures)
    (PORT/'reports/level_asset_parity.json').write_text(json.dumps(report,indent=2))
    print(json.dumps(report,indent=2))
    return 0 if report['passed'] else 1
if __name__=='__main__':raise SystemExit(main())
