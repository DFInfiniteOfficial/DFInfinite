"""Extract every FileKeys-index-4 entry (the Java classes) from the ROA archive.
Usage: python -I extract4.py <keyfile> <out_dir>   (env ROA_INDEX = decompressed idx_a.bin)
The key is read from <keyfile> and never printed or written anywhere."""
import sys, os, bz2, struct, collections
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import sfa
from rc4 import rc4
key = open(sys.argv[1], 'rb').read().strip(); out = sys.argv[2]
ents = [e for e in sfa.entries() if e[7][1] == 4]
ks = np.frombuffer(rc4(key, bytes(max(e[3] for e in ents))), np.uint8)   # RC4 restarts per file: one keystream fits all
stats = collections.Counter(); majors = collections.Counter(); ext = collections.Counter()
for n, fid, ts, s, arc, off, s2, fl in ents:
    f = sfa._fh.get(arc) or sfa._fh.setdefault(arc, open(os.path.join(sfa.D, 'dfdata_%04d.sfad' % arc), 'rb'))
    f.seek(off); d = np.frombuffer(f.read(s), np.uint8)
    p = (d ^ ks[:len(d)]).tobytes()
    if p[:4] == b'SFZM': p = bz2.decompress(b'BZh9' + p[4:]); stats['sfzm'] += 1
    ext[os.path.splitext(n)[1]] += 1
    if p[:4] != b'\xca\xfe\xba\xbe': stats['not_class'] += 1; print('NOT CLASS', n, p[:8]); continue
    majors[struct.unpack('>H', p[6:8])[0]] += 1
    rel = n[len('classes/'):] if n.startswith('classes/') else n
    path = os.path.join(out, rel.replace('/', os.sep)); os.makedirs(os.path.dirname(path), exist_ok=True)
    open(path, 'wb').write(p); stats['ok'] += 1
print(dict(stats), 'majors', dict(majors), 'ext', dict(ext), 'max size', len(ks))
