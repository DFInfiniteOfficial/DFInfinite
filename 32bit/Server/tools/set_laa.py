"""Copy a 32-bit PE executable and set IMAGE_FILE_LARGE_ADDRESS_AWARE (0x20) in the copy (checksum zeroed).

Usage: python -I set_laa.py SRC.exe DST.exe
Used for jre\\bin\\java_wb.exe (worldbuilder): a 32-bit process gets 4 GB of address space on 64-bit Windows instead
of 2 GB, so Direct3D still has room after the Java heap and a loaded tile (Source/notes/worldbuilder.md).
"""
import shutil
import struct
import sys

src, dst = sys.argv[1], sys.argv[2]
shutil.copy2(src, dst)
with open(dst, "r+b") as f:
    data = bytearray(f.read())
    pe = struct.unpack_from("<I", data, 0x3C)[0]
    if data[pe:pe + 4] != b"PE\0\0":
        sys.exit("not a PE file")
    ch_off = pe + 4 + 18
    ch = struct.unpack_from("<H", data, ch_off)[0]
    print("characteristics before: 0x%04x" % ch)
    struct.pack_into("<H", data, ch_off, ch | 0x20)
    opt = pe + 24
    struct.pack_into("<I", data, opt + 64, 0)  # CheckSum (not verified for user-mode exes)
    f.seek(0)
    f.write(data)
    print("characteristics after:  0x%04x -> %s" % (ch | 0x20, dst))
