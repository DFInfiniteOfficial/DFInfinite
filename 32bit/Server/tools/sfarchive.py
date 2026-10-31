r"""Read-only reader for the client's .sfai/.sfad archives (Darkfall 1.0 and Rise of Agon use the same layout).

Format (worked out 2026-10-21 from data/dfdata.sfai against the loose tree; verified on RoA's dfdata.sfai):
  .sfai  = 'SFAI' u32 version(0x14 = 1.0, 0x1c = RoA) u32 ? u32 ? u32 ? u32 recordCount u32 indexOffset(0x200) u32 compressedSize
           at indexOffset: 'SFZM' + a bzip2 stream WITHOUT its 4-byte 'BZh9' header (prepend it to inflate).
           inflated index = recordCount records of 189 bytes: name (lower case, '\0' padded, 160 bytes),
           then u32 fields at 160: hash, crc?, size, archiveNumber, offset, size again, flags.
  .sfad  = dfdata_<archiveNumber %04d>.sfad; the file's bytes are stored raw at offset (DDS files start with 'DDS ').

Usage:
  python -I Source/tools/sfarchive.py list  <dir-with-dfdata.sfai> [substring]        # names (+size) matching
  python -I Source/tools/sfarchive.py extract <dir> <out-dir> <substring> [substring...]  # copies matching files out
Nothing is ever written into the archive directory. Default dir for RoA: "C:/Program Files (x86)/Darkfall RoA/data".
"""
import bz2, os, struct, sys

RECORD = 189
NAME_LEN = 160


def read_index(archive_dir):
    path = os.path.join(archive_dir, "dfdata.sfai")
    with open(path, "rb") as f:
        data = f.read()
    magic, version, _a, _b, _c, count, index_off, comp_size = struct.unpack_from("<4sIIIIIII", data, 0)
    if magic != b"SFAI" or data[index_off:index_off + 4] != b"SFZM":
        raise ValueError("not an SFAI index: " + path)
    raw = bz2.decompress(b"BZh9" + data[index_off + 4:])
    if len(raw) != count * RECORD:
        raise ValueError("index size %d != %d records x %d" % (len(raw), count, RECORD))
    entries = {}
    for i in range(count):
        rec = raw[i * RECORD:(i + 1) * RECORD]
        name = rec[:NAME_LEN].split(b"\0", 1)[0].decode("latin1")
        _hash, _crc, size, archive, offset, size2, flags = struct.unpack_from("<7I", rec, NAME_LEN)
        entries[name] = (archive, offset, size)
    return version, entries


def read_file(archive_dir, entry):
    archive, offset, size = entry
    with open(os.path.join(archive_dir, "dfdata_%04d.sfad" % archive), "rb") as f:
        f.seek(offset)
        return f.read(size)


def main(argv):
    if len(argv) < 3:
        print(__doc__); return 2
    cmd, archive_dir = argv[1], argv[2]
    version, entries = read_index(archive_dir)
    if cmd == "list":
        subs = [s.lower() for s in argv[3:]]
        n = 0
        for name in sorted(entries):
            if not subs or all(s in name for s in subs):
                print("%9d  %s" % (entries[name][2], name)); n += 1
        print("# version 0x%x, %d of %d entries" % (version, n, len(entries)), file=sys.stderr)
        return 0
    if cmd == "extract":
        out_dir = argv[3]; subs = [s.lower() for s in argv[4:]]
        n = 0
        for name in sorted(entries):
            if any(s in name for s in subs):
                dst = os.path.join(out_dir, name.replace("/", os.sep))
                os.makedirs(os.path.dirname(dst), exist_ok=True)
                with open(dst, "wb") as f:
                    f.write(read_file(archive_dir, entries[name]))
                n += 1
        print("extracted %d files to %s" % (n, out_dir))
        return 0
    print(__doc__); return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
