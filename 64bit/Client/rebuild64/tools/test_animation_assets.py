"""Independent SFAM/SFAS extraction oracle, isolated copied assets only."""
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
DATA=ROOT/'data/dev/dfdata/mesh/sfa'

def animation(b):
    version, clips=struct.unpack_from('<II',b,4)
    assert b[:4]==b'SFAS' and version in (1,2)
    o=12; canonical=bytearray(); tracks=keys=0
    for _ in range(clips):
        count,=struct.unpack_from('<I',b,o+128)
        canonical+=b[o+136:o+144]+struct.pack('<I',count)
        o+=152; tracks+=count
        for _ in range(count):
            bone,=struct.unpack_from('<I',b,o+128)
            interval_offset=o+(136 if version==1 else 132)
            num_keys,=struct.unpack_from('<I',b,interval_offset+8)
            canonical+=struct.pack('<I',bone)+b[interval_offset:interval_offset+12]
            keys+=num_keys
            if version==1:
                o+=152; canonical+=b[o:o+num_keys*28]; o+=num_keys*28
            else:
                fmt,=struct.unpack_from('<I',b,o+144); canonical+=struct.pack('<I',fmt); o+=148
                for channel in range(7):
                    mode=(fmt>>(4*channel))&3; order=(fmt>>(4*channel+2))&3
                    if mode<2:
                        n=4 if mode==0 else num_keys*4
                        canonical+=b[o:o+n]; o+=n
                    else:
                        assert mode==2
                        n,=struct.unpack_from('<H',b,o); o+=2
                        canonical+=struct.pack('<I',n)
                        size=n*(1+4*(order+1)); canonical+=b[o:o+size]; o+=size
    assert o==len(b)
    return dict(clips=clips, tracks=tracks, keys=keys, geometrySha256=hashlib.sha256(canonical).hexdigest())

def skinned(b):
    version,nv,ni,ne,fvf,stride,bits,kind,nm=struct.unpack_from('<9I',b,4)
    assert b[:4]==b'SFAM' and version==kind==1
    o=40
    for _ in range(nm):
        textures,=struct.unpack_from('<I',b,o); o+=76
        for _ in range(textures):
            size,=struct.unpack_from('<I',b,o); o+=4+size
    decl=list(struct.iter_unpack('<HH4B',b[o:o+ne*8])); o+=ne*8
    offsets=[d[1] for d in decl if d[0]==0 and d[2:]==(2,0,0,0)]
    assert len(offsets)==1
    pos=offsets[0]
    canonical=b''.join(b[o+i*stride+pos:o+i*stride+pos+12] for i in range(nv)); o+=nv*stride
    indices=struct.unpack_from('<'+('H' if bits==16 else 'I')*ni,b,o); o+=ni*(bits//8)
    canonical+=struct.pack('<'+'I'*ni,*indices)
    skin_materials,bones=struct.unpack_from('<II',b,o+16); o+=24
    mappings=bytearray()
    for _ in range(skin_materials):
        mapping_count,=struct.unpack_from('<I',b,o+24); o+=28
        mappings+=b[o:o+mapping_count*8]; o+=mapping_count*8
    for i in range(bones):
        canonical+=b[o+64:o+100]; o+=100
    canonical+=mappings
    assert o==len(b)
    return dict(vertices=nv,indices=ni,stride=stride,indexBits=bits,materials=nm,bones=bones,
                geometrySha256=hashlib.sha256(canonical).hexdigest())

def main():
    cases=[('animation',p) for p in sorted(DATA.glob('*.sfas'))]+[('skinned',p) for p in sorted(DATA.glob('*.sfam'))]
    manifest=PORT/'tmp/animation_manifest.tsv'
    manifest.write_text(''.join(k+'\t'+str(p)+'\n' for k,p in cases),encoding='utf-8')
    run=subprocess.run([str(PORT/'out/native/Release/dfgeometry64.exe'),'--batch',str(manifest)],cwd=PORT,capture_output=True,text=True,encoding='utf-8')
    (PORT/'reports/animation_native.jsonl').write_text(run.stdout,encoding='utf-8')
    rows=[json.loads(s) for s in run.stdout.splitlines()]; assert len(rows)==len(cases)
    failures=[]; totals={}; clips=tracks=keys=bones=0
    for (kind,p),row in zip(cases,rows):
        totals[kind]=totals.get(kind,0)+1
        try:
            assert row['file'].lower()==str(p).lower()
            assert 'error' not in row,row.get('error')
            expected=(animation if kind=='animation' else skinned)(p.read_bytes())
            assert row['roundTrip']
            for key,value in expected.items():assert row[key]==value,(key,row[key],value)
            clips+=row['clips'];tracks+=row['tracks'];keys+=row['keys'];bones+=row['bones']
        except Exception as exc:failures.append({'file':str(p.relative_to(ROOT)),'error':str(exc)})
    report=dict(passed=not failures and run.returncode==0,total=len(cases),by_kind=totals,
                clips=clips,tracks=tracks,keys=keys,reference_bones=bones,failures=failures)
    (PORT/'reports/animation_asset_parity.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps(report,indent=2))
    return 0 if report['passed'] else 1

if __name__=='__main__':raise SystemExit(main())
