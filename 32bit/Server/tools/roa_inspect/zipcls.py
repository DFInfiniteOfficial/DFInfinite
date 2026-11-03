"""Decrypt the key-4 .class files inside the split darkfall_decrypted_assets.zip.00N.
Usage: python -I zipcls.py <keyfile> <zip.001 path> <out_dir> <current_classes_dir>"""
import sys, os, io, zipfile, struct, bz2, collections, hashlib
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from rc4 import rc4
class Multi(io.RawIOBase):
    def __init__(s, paths):
        s.f = [open(p, 'rb') for p in paths]; s.sz = [os.path.getsize(p) for p in paths]; s.pos = 0; s.tot = sum(s.sz)
    def seekable(s): return True
    def readable(s): return True
    def tell(s): return s.pos
    def seek(s, o, w=0):
        s.pos = o if w == 0 else (s.pos + o if w == 1 else s.tot + o); return s.pos
    def readinto(s, b):
        n = len(b); got = 0; p = s.pos
        for f, z in zip(s.f, s.sz):
            if p >= z: p -= z; continue
            f.seek(p); chunk = f.read(min(n - got, z - p)); b[got:got+len(chunk)] = chunk; got += len(chunk); p = 0
            if got == n: break
        s.pos += got; return got
key = open(sys.argv[1], 'rb').read().strip()
base = sys.argv[2][:-4]; parts = [base + '.%03d' % i for i in range(1, 10) if os.path.exists(base + '.%03d' % i)]
z = zipfile.ZipFile(io.BufferedReader(Multi(parts), 1 << 20))
names = [n for n in z.namelist() if n.endswith('.class')]
ks = None; st = collections.Counter(); out = sys.argv[3]; cur = sys.argv[4]
for n in names:
    d = z.read(n)
    if ks is None or len(ks) < len(d): ks = np.frombuffer(rc4(key, bytes(max(len(d), 300000))), np.uint8)
    p = (np.frombuffer(d, np.uint8) ^ ks[:len(d)]).tobytes()
    if p[:4] == b'SFZM': p = bz2.decompress(b'BZh9' + p[4:]); st['sfzm'] += 1
    if p[:4] != b'\xca\xfe\xba\xbe': st['not_class'] += 1; continue
    st['ok'] += 1
    rel = n.split('classes/', 1)[-1]
    path = os.path.join(out, rel.replace('/', os.sep)); os.makedirs(os.path.dirname(path), exist_ok=True); open(path, 'wb').write(p)
    c = os.path.join(cur, rel.replace('/', os.sep))
    if not os.path.exists(c): st['not_in_current'] += 1
    elif open(c, 'rb').read() == p: st['same_as_current'] += 1
    else: st['differs_from_current'] += 1
print(len(names), 'class entries;', dict(st), 'sample name', names[0])
