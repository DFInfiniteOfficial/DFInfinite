"""Independent palette/range and unchanged geometry checks for every terrain asset."""
import collections,hashlib,json,struct,subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT=dfi.REBUILD64;DATA=PORT.parent/'data/dev/dfdata'
files=sorted((DATA/'mesh').glob('*.ter'));manifest=PORT/'tmp/terrain_material_manifest.tsv'
manifest.write_text(''.join('terrain\t'+str(p)+'\n' for p in files))
run=subprocess.run([str(PORT/'out/native/Release/dfgeometry64.exe'),'--batch',str(manifest)],capture_output=True,text=True,cwd=PORT)
(PORT/'reports/terrain_material_native.jsonl').write_text(run.stdout)
rows=[json.loads(s) for s in run.stdout.splitlines()];assert len(rows)==len(files)
failures=[];chunks=0;palette_ids=set();range_counts=collections.Counter()
for file,row in zip(files,rows):
    try:
        assert 'error' not in row,row.get('error')
        b=file.read_bytes();magic,version,nv,ni,nc,nr=struct.unpack_from('<4s5I',b);assert magic==b'SFTE' and version==1
        offset=24;palettes=[];canonical=bytearray(struct.pack('<I',nr))
        for _ in range(nc):
            n,=struct.unpack_from('<I',b,offset);offset+=4
            palettes.append(struct.unpack_from('<'+'I'*n,b,offset));offset+=n*4
        for palette in palettes:
            canonical.extend(struct.pack('<I',len(palette)));canonical.extend(struct.pack('<'+'I'*len(palette),*palette));palette_ids.update(palette)
            canonical.extend(b[offset:offset+nr*16]);offset+=nr*16
        assert offset==len(b)-nv*32-ni*4
        assert row['subsetSha256']==hashlib.sha256(canonical).hexdigest()
        assert row['geometrySha256']==hashlib.sha256(b[offset:]).hexdigest()
        assert row['roundTrip'] and (row['vertices'],row['indices'],row['materials'])==(nv,ni,nc)
        chunks+=nc;range_counts[nr]+=1
    except Exception as exc:failures.append(dict(file=file.name,error=str(exc)))
report=dict(passed=not failures and run.returncode==0,files=len(files),material_chunks=chunks,ranges_per_chunk=dict(range_counts),palette_ids=sorted(palette_ids),failures=failures,
    scope='Original terrain palettes, bounded face/vertex ranges and unchanged portable upload geometry; GPU fixture parity is tested separately by test_original_mesh.py terrain')
(PORT/'reports/terrain_material_parity.json').write_text(json.dumps(report,indent=2));print(json.dumps(report,indent=2));raise SystemExit(0 if report['passed'] else 1)
