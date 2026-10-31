"""PERF P5 visual check: compare two smoke PNG sets (8-bit RGB, stored/zlib as written by dx11_client_smoke).
Usage: python -I tools/perf_png_diff.py <dir> <tagA> <tagB> [out_dir]
Prints per image: max channel diff, mean abs diff, pixels with any diff > 8, and writes <name>_diff_<A>_<B>.png
(|a-b| x4, clamped) plus a side-by-side <name>_ab_<A>_<B>.png into out_dir.
"""
import struct
import sys
import zlib
from pathlib import Path


def read_png(path):
    data = path.read_bytes()
    assert data[:8] == b'\x89PNG\r\n\x1a\n', path
    pos, idat, w, h = 8, b'', 0, 0
    while pos < len(data):
        n, = struct.unpack('>I', data[pos:pos + 4])
        kind, body = data[pos + 4:pos + 8], data[pos + 8:pos + 8 + n]
        if kind == b'IHDR':
            w, h, depth, color = struct.unpack('>IIBB', body[:10])
            assert depth == 8 and color == 2, 'RGB8 only'
        elif kind == b'IDAT':
            idat += body
        pos += 12 + n
    raw = zlib.decompress(idat)
    stride = w * 3
    rows, prev = [], bytearray(stride)
    for y in range(h):
        f = raw[y * (stride + 1)]
        line = bytearray(raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        if f == 1:
            for i in range(3, stride):
                line[i] = (line[i] + line[i - 3]) & 255
        elif f == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 255
        elif f != 0:
            raise ValueError('filter %d' % f)
        rows.append(bytes(line))
        prev = line
    return w, h, b''.join(rows)


def write_png(path, w, h, rgb):
    raw = b''.join(b'\x00' + rgb[y * w * 3:(y + 1) * w * 3] for y in range(h))
    def chunk(kind, body):
        return struct.pack('>I', len(body)) + kind + body + struct.pack('>I', zlib.crc32(kind + body) & 0xffffffff)
    path.write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw, 6)) + chunk(b'IEND', b''))


def main():
    folder, a, b = Path(sys.argv[1]), sys.argv[2], sys.argv[3]
    out = Path(sys.argv[4]) if len(sys.argv) > 4 else folder
    out.mkdir(parents=True, exist_ok=True)
    for pa in sorted(folder.glob(f'*_{a}.png')):
        pb = folder / pa.name.replace(f'_{a}.png', f'_{b}.png')
        if not pb.exists():
            continue
        wa, ha, ra = read_png(pa)
        wb, hb, rb = read_png(pb)
        if (wa, ha) != (wb, hb):
            print(pa.name, 'size differs')
            continue
        diff = bytes(min(255, abs(x - y) * 4) for x, y in zip(ra, rb))
        mx = max(abs(x - y) for x, y in zip(ra, rb))
        total = sum(abs(x - y) for x, y in zip(ra, rb))
        big = sum(1 for i in range(0, len(ra), 3) if max(abs(ra[i + k] - rb[i + k]) for k in range(3)) > 8)
        name = pa.name[:-len(f'_{a}.png')]
        print(f'{name}: max {mx} mean {total / len(ra):.4f} pixels>8 {big} ({100.0 * big / (wa * ha):.3f}%)')
        write_png(out / f'{name}_diff_{a}_{b}.png', wa, ha, diff)
        side = b''.join(ra[y * wa * 3:(y + 1) * wa * 3] + rb[y * wa * 3:(y + 1) * wa * 3] for y in range(ha))
        write_png(out / f'{name}_ab_{a}_{b}.png', wa * 2, ha, side)


if __name__ == '__main__':
    main()
