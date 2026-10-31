r"""Decode DXT1/DXT3/DXT5 DDS files (no mipmaps needed) and write PNG previews, or a contact sheet of many.

  python -I Source/tools/dds_preview.py sheet <out.png> <scale> <file.dds> [file.dds ...]   # one row per file, labelled by order
  python -I Source/tools/dds_preview.py png <in.dds> <out.png> [scale]
Pure standard library. Transparent pixels are shown over a dark checker.
"""
import os, struct, sys, zlib


def _from565(c):
    return (((c >> 11) & 31) / 31.0, ((c >> 5) & 63) / 63.0, (c & 31) / 31.0)


def decode_dds(path):
    """-> (w, h, pixels) with pixels a list of (r, g, b, a) floats, row-major."""
    with open(path, "rb") as f:
        b = f.read()
    if b[:4] != b"DDS ":
        raise ValueError("not DDS: " + path)
    h, w = struct.unpack_from("<II", b, 12)
    pf_flags, fourcc = struct.unpack_from("<I4s", b, 80)
    px = [(0.0, 0.0, 0.0, 0.0)] * (w * h)
    off = 128
    if not pf_flags & 4:
        bpp = struct.unpack_from("<I", b, 88)[0]
        for y in range(h):
            for x in range(w):
                if bpp == 32:
                    bb, g, r, a = b[off:off + 4]; off += 4
                    px[y * w + x] = (r / 255.0, g / 255.0, bb / 255.0, a / 255.0)
                else:
                    bb, g, r = b[off:off + 3]; off += 3
                    px[y * w + x] = (r / 255.0, g / 255.0, bb / 255.0, 1.0)
        return w, h, px
    bw, bh = (w + 3) // 4, (h + 3) // 4
    for by in range(bh):
        for bx in range(bw):
            alpha = [1.0] * 16
            if fourcc == b"DXT5":
                a0, a1 = b[off], b[off + 1]
                abits = int.from_bytes(b[off + 2:off + 8], "little")
                if a0 > a1:
                    lv = [a0, a1] + [((7 - i) * a0 + i * a1) // 7 for i in range(1, 7)]
                else:
                    lv = [a0, a1] + [((5 - i) * a0 + i * a1) // 5 for i in range(1, 5)] + [0, 255]
                alpha = [lv[(abits >> (3 * i)) & 7] / 255.0 for i in range(16)]
                off += 8
            elif fourcc == b"DXT3":
                abits = int.from_bytes(b[off:off + 8], "little")
                alpha = [((abits >> (4 * i)) & 15) / 15.0 for i in range(16)]
                off += 8
            c0, c1, cbits = struct.unpack_from("<HHI", b, off); off += 8
            e0, e1 = _from565(c0), _from565(c1)
            if c0 > c1 or fourcc != b"DXT1":
                pal = [e0, e1, tuple((2 * e0[k] + e1[k]) / 3 for k in range(3)), tuple((e0[k] + 2 * e1[k]) / 3 for k in range(3))]
                pal_a = [1.0, 1.0, 1.0, 1.0]
            else:
                pal = [e0, e1, tuple((e0[k] + e1[k]) / 2 for k in range(3)), (0.0, 0.0, 0.0)]
                pal_a = [1.0, 1.0, 1.0, 0.0]
            for i in range(16):
                x, y = bx * 4 + i % 4, by * 4 + i // 4
                if x < w and y < h:
                    c = pal[(cbits >> (2 * i)) & 3]
                    px[y * w + x] = (c[0], c[1], c[2], alpha[i] * pal_a[(cbits >> (2 * i)) & 3])
    return w, h, px


def write_png(path, w, h, px, bg=(0.16, 0.16, 0.18), scale=1):
    raw = bytearray()
    for y in range(h * scale):
        raw.append(0)
        for x in range(w * scale):
            r, g, b, a = px[(y // scale) * w + (x // scale)]
            k = 0.06 if ((x // 8 + y // 8) % 2) else 0.0
            raw += bytes(int(round(255 * min(1.0, max(0.0, c * a + (bgc + k) * (1 - a))))) for c, bgc in zip((r, g, b), bg))

    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w * scale, h * scale, 8, 2, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(bytes(raw), 6)) + chunk(b"IEND", b""))
    with open(path, "wb") as f:
        f.write(png)


def sheet(out, scale, files):
    imgs = [decode_dds(f) for f in files]
    gap = 4
    W = max(w for w, h, _ in imgs) * scale + 2 * gap
    H = sum(h * scale + gap for _, h, _ in imgs) + gap
    px = [(0.0, 0.0, 0.0, 0.0)] * (W * H)
    y0 = gap
    for (w, h, p) in imgs:
        for y in range(h * scale):
            for x in range(w * scale):
                px[(y0 + y) * W + gap + x] = p[(y // scale) * w + (x // scale)]
        y0 += h * scale + gap
    write_png(out, W, H, px)
    return out


if __name__ == "__main__":
    a = sys.argv[1:]
    if not a:
        print(__doc__); sys.exit(2)
    if a[0] == "sheet":
        print(sheet(a[1], int(a[2]), a[3:]))
    elif a[0] == "png":
        w, h, px = decode_dds(a[1])
        write_png(a[2], w, h, px, scale=int(a[3]) if len(a) > 3 else 1)
        print(a[2], w, h)
    else:
        print(__doc__); sys.exit(2)
