"""Read-only helpers for evidence work on the copied original PEs (reuses rebuild64/tools/disasm.py).

Usage:
  python -I pe_peek.py vtable <dll-key> <hexaddr> [count]   -> dword entries
  python -I pe_peek.py dwords <dll-key> <hexaddr> [count]
  python -I pe_peek.py floats <dll-key> <hexaddr> [count]
  python -I pe_peek.py callers <dll-key> <hexaddr>           -> functions (Ghidra index) containing call/jmp <addr>
  python -I pe_peek.py refs <dll-key> <hexvalue>             -> instructions with that immediate/displacement (index scan)
"""
import csv, struct, sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'tools'))
import disasm  # noqa: E402
import capstone  # noqa: E402


def functions(key):
    with open(disasm.DLLS[key][1], encoding='utf-8') as f:
        for row in csv.DictReader(f):
            yield int(row['address'], 16), int(row['size_bytes'])


def main():
    cmd, key, addr = sys.argv[1], sys.argv[2], int(sys.argv[3], 16)
    count = int(sys.argv[4], 0) if len(sys.argv) > 4 else 16
    pe = disasm.PE(disasm.DLLS[key][0])
    if cmd in ('vtable', 'dwords'):
        for i in range(count):
            print('%08x +%03x  %08x' % (addr + 4 * i, 4 * i, struct.unpack('<I', pe.read(addr + 4 * i, 4))[0]))
    elif cmd == 'floats':
        for i in range(count):
            print('%08x +%03x  %r' % (addr + 4 * i, 4 * i, struct.unpack('<f', pe.read(addr + 4 * i, 4))[0]))
    elif cmd in ('callers', 'refs'):
        md = capstone.Cs(capstone.CS_ARCH_X86, capstone.CS_MODE_32)
        needle = '0x%x' % addr
        for start, size in functions(key):
            try:
                code = pe.read(start, size)
            except ValueError:
                continue
            for i in md.disasm(code, start):
                if cmd == 'callers' and i.mnemonic in ('call', 'jmp') and i.op_str == needle:
                    print('%08x in %08x' % (i.address, start))
                elif cmd == 'refs' and needle in i.op_str:
                    print('%08x in %08x  %s %s' % (i.address, start, i.mnemonic, i.op_str))


if __name__ == '__main__':
    main()
