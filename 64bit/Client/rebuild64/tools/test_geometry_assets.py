"""Validate every copied static mesh, AABB collision scheme and shipped navmesh.
Independent Python geometry extraction is compared byte-for-byte via SHA-256 with
the native decoder; the native decoder also reserializes each entire asset exactly.
Only the 64-bit client folder (64bit\\Client) is accessed. No original project, game or server is opened.
"""
import hashlib
import json
import struct
import subprocess
from pathlib import Path

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = dfi.CLIENT64
PORT = ROOT / 'rebuild64'
DATA = ROOT / 'data/dev/dfdata'

def oracle(kind, path):
    b = path.read_bytes()
    if kind == 'mesh':
        version, nv, ni, ne, fvf, stride, bits, mesh_kind, nm = struct.unpack_from('<9I', b, 4)
        assert version == 1 and mesh_kind == 0 and bits in (16, 32)
        cursor = 40
        subset_bytes = bytearray()
        for _ in range(nm):
            nt, = struct.unpack_from('<I', b, cursor)
            subset_bytes.extend(b[cursor+56:cursor+76])
            cursor += 76
            for _ in range(nt):
                length, = struct.unpack_from('<I', b, cursor)
                cursor += 4 + length
        pos = None
        for element in struct.iter_unpack('<HH4B', b[cursor:cursor + ne * 8]):
            stream, offset, dtype, method, usage, usage_index = element
            if stream == 0 and usage == usage_index == method == 0 and dtype == 2:
                assert pos is None
                pos = offset
        assert pos is not None
        vertex_start = len(b) - ni * (bits // 8) - nv * stride
        assert cursor + ne * 8 == vertex_start
        canonical = b''.join(b[vertex_start + i * stride + pos:vertex_start + i * stride + pos + 12] for i in range(nv))
        indices = struct.unpack_from('<' + ('H' if bits == 16 else 'I') * ni, b, len(b) - ni * (bits // 8))
        canonical += struct.pack('<' + 'I' * ni, *indices)
        return dict(vertices=nv, indices=ni, stride=stride, indexBits=bits, materials=nm,
                    geometrySha256=hashlib.sha256(canonical).hexdigest(),subsetSha256=hashlib.sha256(subset_bytes).hexdigest())
    start = 4 if kind == 'navmesh' else 0
    magic, flags, reserved, nn = struct.unpack_from('<3BI', b, start)
    assert magic == 0xc5 and reserved == 0
    cursor = start + 7 + nn * 32
    count, = struct.unpack_from('<I', b, cursor)
    items = b[cursor + 4:cursor + 4 + count * 4]
    cursor += 4 + count * 4
    nv = ni = 0
    canonical = items
    if kind == 'navmesh' or flags == 0x2c:
        ni, = struct.unpack_from('<I', b, cursor)
        indices = b[cursor + 4:cursor + 4 + ni * 4]
        cursor += 4 + ni * 4
        nv, = struct.unpack_from('<I', b, cursor)
        vertices = b[cursor + 4:cursor + 4 + nv * 12]
        cursor += 4 + nv * 12
        na, = struct.unpack_from('<I', b, cursor)
        assert na == ni
        adjacency = b[cursor + 4:cursor + 4 + na * 4]
        cursor += 4 + na * 4
        canonical = vertices + indices + items + adjacency
    assert cursor == len(b)
    return dict(vertices=nv, indices=ni, nodes=nn, items=count,
                geometrySha256=hashlib.sha256(canonical).hexdigest())

def main():
    cases = [('mesh', p) for p in sorted((DATA / 'mesh').glob('*.sfm'))]
    cases += [('collision', p) for p in sorted((DATA / 'collision/partial').glob('*.sfaabbtreecollisionscheme.sfc'))]
    # _hmp is the optional height-map cache, not the version-1 triangle-navmesh format
    # (see copied navmesh_impl.md and its distinct binary header). Keep explicit inventory.
    height_maps = [p for p in sorted((DATA / 'pathgraphs').glob('*_hmp')) if p.is_file()]
    cases += [('navmesh', p) for p in sorted((DATA / 'pathgraphs').glob('*')) if p.is_file() and p not in height_maps]
    manifest = PORT / 'tmp/geometry_manifest.tsv'
    manifest.write_text(''.join(kind + '\t' + str(p) + '\n' for kind, p in cases), encoding='utf-8')
    print('Native validation:', len(cases), 'assets', flush=True)
    run = subprocess.run([str(PORT / 'out/native/Release/dfgeometry64.exe'), '--batch', str(manifest)],
                         cwd=PORT, capture_output=True, text=True, encoding='utf-8')
    (PORT / 'reports/geometry_native.jsonl').write_text(run.stdout, encoding='utf-8')
    rows = [json.loads(line) for line in run.stdout.splitlines()]
    failures = []
    assert len(rows) == len(cases), (len(rows), len(cases), run.stderr)
    totals = {}
    for number, ((kind, path), row) in enumerate(zip(cases, rows), 1):
        totals[kind] = totals.get(kind, 0) + 1
        try:
            assert row['file'].lower() == str(path).lower(), 'manifest order mismatch'
            assert 'error' not in row, row.get('error')
            expected = oracle(kind, path)
            assert row['roundTrip']
            for key, value in expected.items():
                assert row[key] == value, (key, row[key], value)
        except Exception as exc:
            failures.append({'path': str(path.relative_to(ROOT)), 'error': str(exc)})
        if number % 1000 == 0:
            print('Independent comparisons:', number, 'failures:', len(failures), flush=True)
    report = dict(total=len(cases), by_kind=totals, native_exit=run.returncode,
                  separate_height_map_format=[str(p.relative_to(ROOT)) for p in height_maps],
                  passed=not failures and run.returncode == 0, failures=failures)
    (PORT / 'reports/geometry_asset_parity.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(json.dumps(report, indent=2))
    return 0 if report['passed'] else 1

if __name__ == '__main__':
    raise SystemExit(main())
