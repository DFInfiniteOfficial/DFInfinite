"""Read original code only; write disassembly and provenance inside particles_dev."""
import sys,importlib.util,struct,json,hashlib,csv
from pathlib import Path
sys.dont_write_bytecode=True
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT=dfi.CLIENT64;OWN=ROOT/'rebuild64/particles_dev';OUT=OWN/'evidence'
sp=importlib.util.spec_from_file_location('original_disasm',ROOT/'rebuild64/tools/disasm.py');m=importlib.util.module_from_spec(sp);sp.loader.exec_module(m)
pe=m.PE(m.DLLS['mw'][0]);index={int(r['address'],16):r for r in csv.DictReader(open(m.DLLS['mw'][1],encoding='utf-8'))}
tables={'particle_draw':0x1621820,'renderbox_draw':0x1621880,'renderbox':0x16222ec,'standard':0x162269c,'tri1':0x1622768}
addresses={0x131c320,0x131c450,0x131c600,0x131ce90,0x131d600,0x131df90,0x1304aa0,0x13dcf00,0x134c220,0x134a390,0x134a680,0x134aaa0,0x134a430,0x13ce710,0x1324320}
addresses.update({0x134b730,0x134bd90,0x13dd350,0x13dd930,0x13ddaf0,0x13c32a0,0x13c45b0,0x13c3010,0x13c1230,0x13c21f0,0x124b880,0x14f497c,0x15216ea})
vt={}
for name,table in tables.items():
 values=struct.unpack('<72I',pe.read(table,72*4));items=[]
 for n,a in enumerate(values):
  if a not in index:break
  addresses.add(a);items.append({'slot':hex(n*4),'address':f'{a:08x}','bytes':index[a]['size_bytes']})
 vt[name]=items
for a in sorted(addresses):
 try:
  _,ins=m.disassemble('mw',a);(OUT/f'{a:08x}.txt').write_text('\n'.join(f'{i.address:08x} {i.mnemonic:8} {i.op_str}' for i in ins))
 except BaseException as e:print(f'{a:08x}: {e}')
(OUT/'vtables.json').write_text(json.dumps(vt,indent=2));(OUT/'manifest.json').write_text(json.dumps({'dll':str(m.DLLS['mw'][0]),'sha256':hashlib.sha256(pe.b).hexdigest(),'functions':sorted(f'{a:08x}' for a in addresses)},indent=2))
for name in ['particle_draw','renderbox_draw']:print(name,vt[name])
for name in ['renderbox','standard','tri1']:print(name,[(r['slot'],r['address'],r['bytes']) for r in vt[name] if int(r['address'],16)>0x1340000])

constants={hex(a):{'bits':hex(struct.unpack('<I',pe.read(a,4))[0]),'float':struct.unpack('<f',pe.read(a,4))[0]} for a in [0x1624408,0x1624444]}
(OUT/'constants.json').write_text(json.dumps(constants,indent=2))
