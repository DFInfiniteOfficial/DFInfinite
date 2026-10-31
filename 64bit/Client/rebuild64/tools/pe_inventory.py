"""PE machine/import/export inventory of copied client binaries; no executable loading."""
import hashlib
import json
import struct
from pathlib import Path

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = dfi.CLIENT64

def inspect(path):
    b = path.read_bytes()
    def u16(o): return struct.unpack_from('<H', b, o)[0]
    def u32(o): return struct.unpack_from('<I', b, o)[0]
    pe = u32(0x3c)
    if b[pe:pe+4] != b'PE\0\0': raise ValueError('not PE')
    machine = u16(pe+4); sections = u16(pe+6); opt = pe+24
    is64 = u16(opt) == 0x20b
    dd = opt + (112 if is64 else 96)
    sec = opt + u16(pe+20)
    mapping = [(u32(sec+i*40+12), max(u32(sec+i*40+8), u32(sec+i*40+16)), u32(sec+i*40+20)) for i in range(sections)]
    def offset(rva):
        for va, size, raw in mapping:
            if va <= rva < va+size: return raw+rva-va
        if rva < u32(opt+60): return rva
        raise ValueError('unmapped RVA '+hex(rva))
    def string(rva):
        o=offset(rva); return b[o:b.index(b'\0',o)].decode('ascii',errors='replace')
    imports=[]
    if u32(dd+8):
        at=offset(u32(dd+8))
        while any(b[at:at+20]):
            imports.append(string(u32(at+12))); at+=20
    exports=[]
    if u32(dd):
        ex=offset(u32(dd)); count=u32(ex+24); names=offset(u32(ex+32)) if count else 0
        exports=[string(u32(names+i*4)) for i in range(count)]
    return {'path':str(path.relative_to(ROOT)), 'machine':hex(machine), 'architecture':'x64' if machine==0x8664 else 'x86' if machine==0x14c else 'other',
            'sha256':hashlib.sha256(b).hexdigest(),'imports':imports,'exports':exports}

if __name__=='__main__':
    paths=sorted(p for p in (ROOT/'Build/All/Bin').iterdir() if p.suffix.lower() in ('.dll','.exe'))
    paths += sorted((ROOT/'rebuild64/out/native/Release').glob('*.dll'))
    paths += sorted((ROOT/'rebuild64/out/native/Release').glob('*.exe'))
    results=[inspect(p) for p in paths]
    (ROOT/'rebuild64/reports/pe_inventory.json').write_text(json.dumps(results,indent=2),encoding='utf-8')
    for r in results: print(r['architecture'],r['path'],'imports=',len(r['imports']),'exports=',len(r['exports']))
