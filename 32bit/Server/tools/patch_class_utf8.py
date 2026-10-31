"""Replace one CONSTANT_Utf8 value in a .class file's constant pool (byte-exact otherwise).

Usage: python -I patch_class_utf8.py IN.class OUT.class OLD NEW
Used for the worldbuilder fix (Source/notes/worldbuilder.md): the obfuscated jar renamed
spenefett.gamelogic.SFObjectLogicModuleManagerWorldbuilder to `cxf` but khl/ag still register
and look the module up under the old string literal.
"""
import struct
import sys


def patch(data, old, new):
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise SystemExit("not a class file")
    count = struct.unpack(">H", data[8:10])[0]
    out = bytearray(data[:10])
    pos = 10
    i = 1
    hits = 0
    while i < count:
        tag = data[pos]
        if tag == 1:
            n = struct.unpack(">H", data[pos + 1:pos + 3])[0]
            s = data[pos + 3:pos + 3 + n]
            if s == old:
                out += bytes([1]) + struct.pack(">H", len(new)) + new
                hits += 1
            else:
                out += data[pos:pos + 3 + n]
            pos += 3 + n
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            out += data[pos:pos + 5]
            pos += 5
        elif tag in (5, 6):
            out += data[pos:pos + 9]
            pos += 9
            i += 1
        elif tag in (7, 8, 16, 19, 20):
            out += data[pos:pos + 3]
            pos += 3
        elif tag == 15:
            out += data[pos:pos + 4]
            pos += 4
        else:
            raise SystemExit("unknown constant tag %d at %d" % (tag, pos))
        i += 1
    out += data[pos:]
    return bytes(out), hits


def main():
    src, dst, old, new = sys.argv[1:5]
    with open(src, "rb") as f:
        data = f.read()
    res, hits = patch(data, old.encode("utf-8"), new.encode("utf-8"))
    if hits == 0:
        raise SystemExit("string not found in " + src)
    with open(dst, "wb") as f:
        f.write(res)
    print("%s -> %s : %d constant(s) replaced" % (src, dst, hits))


if __name__ == "__main__":
    main()
