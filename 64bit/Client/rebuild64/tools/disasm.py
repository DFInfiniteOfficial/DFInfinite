"""Read-only x86 disassembly of a function from a copied original PE (capstone), for evidence work.

Usage: python -I disasm.py <dll-key> <hexaddr> [bytes] [--out file]
dll-key: mw (UNPATCHED sfmiddleware_backup_pre_borderless.dll), engine (SF3DEngine.dll), client (SFClient.dll)
Without [bytes] the size is taken from the matching Ghidra functions_index.csv.
"""
import csv, struct, sys
from pathlib import Path
import capstone

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = dfi.CLIENT64
DLLS = {
    'mw': (ROOT / 'Build/All/Bin/sfmiddleware_backup_pre_borderless.dll', ROOT / 'Source/native/sfmiddleware/functions_index.csv'),
    'engine': (ROOT / 'Build/All/Bin/SF3DEngine.dll', ROOT / 'Source/native/sf3dengine/functions_index.csv'),
    'client': (ROOT / 'Build/All/Bin/SFClient.dll', ROOT / 'Source/native/sfclient/functions_index.csv'),
}


class PE:
    def __init__(self, path):
        b = self.b = path.read_bytes()
        pe = struct.unpack_from('<I', b, 60)[0]
        assert b[pe:pe + 4] == b'PE\0\0'
        self.n = struct.unpack_from('<H', b, pe + 6)[0]
        self.opt = pe + 24
        self.size = struct.unpack_from('<H', b, pe + 20)[0]
        self.base = struct.unpack_from('<I', b, self.opt + 28)[0]

    def offset(self, address):
        for i in range(self.n):
            s = self.opt + self.size + 40 * i
            vsz, va, rsz, raw = struct.unpack_from('<IIII', self.b, s + 8)
            if va <= address - self.base < va + rsz:
                return raw + address - self.base - va
        raise ValueError('address not backed by file: %x' % address)

    def read(self, address, count):
        o = self.offset(address)
        return self.b[o:o + count]

    def cstring(self, address, limit=256):
        data = self.read(address, limit)
        return data.split(b'\0', 1)[0].decode('latin-1')


def function_size(index, address):
    with open(index, encoding='utf-8') as f:
        for row in csv.DictReader(f):
            if int(row['address'], 16) == address:
                return int(row['size_bytes'])
    raise SystemExit('function not in index: %x' % address)


def disassemble(key, address, count=None):
    dll, index = DLLS[key]
    pe = PE(dll)
    if count is None:
        count = function_size(index, address)
    md = capstone.Cs(capstone.CS_ARCH_X86, capstone.CS_MODE_32)
    return pe, list(md.disasm(pe.read(address, count), address))


def main():
    args = [a for a in sys.argv[1:] if not a.startswith('--')]
    out = sys.argv[sys.argv.index('--out') + 1] if '--out' in sys.argv else None
    if out:
        args.remove(out)
    key, addr = args[0], int(args[1], 16)
    count = int(args[2], 0) if len(args) > 2 else None
    pe, ins = disassemble(key, addr, count)
    lines = []
    for i in ins:
        note = ''
        if i.mnemonic == 'push' and i.op_str.startswith('0x'):
            v = int(i.op_str, 16)
            try:
                s = pe.cstring(v, 80)
                if len(s) >= 4 and s.isprintable():
                    note = '  ; "%s"' % s
            except ValueError:
                pass
        lines.append('%08x  %-8s %s%s' % (i.address, i.mnemonic, i.op_str, note))
    text = '\n'.join(lines)
    if out:
        Path(out).write_text(text + '\n', encoding='utf-8')
    print(text)


if __name__ == '__main__':
    main()
