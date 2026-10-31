"""Read-only: locate the vtable of an MSVC class by its RTTI name in the unpatched middleware DLL.
Usage: python -I rtti.py <.?AVName@@> [entries]"""
import struct, sys
import pathlib
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[2] / 'tools'))   # rebuild64\tools
from disasm import PE, DLLS
pe = PE(DLLS['mw'][0]); b = pe.b
name = sys.argv[1].encode(); n = int(sys.argv[2]) if len(sys.argv) > 2 else 12
def va_of(off):
    pe_off = struct.unpack_from('<I', b, 60)[0]
    for i in range(pe.n):
        s = pe.opt + pe.size + 40 * i
        vsz, va, rsz, raw = struct.unpack_from('<IIII', b, s + 8)
        if raw <= off < raw + rsz: return pe.base + va + off - raw
i = b.find(name)
td = va_of(i) - 8
print('TypeDescriptor %08x' % td)
for j in range(0, len(b) - 20, 4):
    sig, o, cd, t, ch = struct.unpack_from('<IIIII', b, j)
    if t == td and sig == 0 and o == 0:
        col = va_of(j); print('COL %08x' % col)
        pc = struct.pack('<I', col); k = b.find(pc)
        while k >= 0:
            vt = va_of(k) + 4; print('vtable %08x' % vt)
            print(' '.join('%08x' % struct.unpack_from('<I', b, k + 4 + 4 * e)[0] for e in range(n)))
            k = b.find(pc, k + 1)
