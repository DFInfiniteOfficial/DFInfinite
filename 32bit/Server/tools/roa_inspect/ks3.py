import sys, os; sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import sfa
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
base = (dfi.GAME32 / "data" / "dev" / "dfdata").as_posix() + '/'
ours = {}
for dp, dn, fn in os.walk(base + 'xml-files'):
    for f in fn:
        p = os.path.join(dp, f); ours[os.path.relpath(p, base).replace(os.sep, '/').lower()] = p
k3 = [(n, s, arc, off) for n,fid,ts,s,arc,off,s2,fl in sfa.entries() if fl[1] == 3]
print('key3 files', len(k3), 'max', max(x[1] for x in k3))
def printable(b): return sum(32 <= c < 127 or c in (9, 10, 13) for c in b) / max(1, len(b))
same = [(s, n, arc, off) for n, s, arc, off in k3 if n in ours and os.path.getsize(ours[n]) == s]
same.sort(reverse=True); print('same-size common', len(same))
probe = [x for x in k3][:300:7]
ks = b''
for s, n, arc, off in same:
    if s <= len(ks): break
    cand = bytes(a ^ b for a, b in zip(sfa.read(arc, off, s), open(ours[n], 'rb').read()))
    sc = [printable(bytes(a ^ b for a, b in zip(sfa.read(a2, o2, min(s2, 400)), cand))) for n2, s2, a2, o2 in probe]
    if sum(sc) / len(sc) > 0.97:
        ks = cand; print('keystream from', n, s, 'probe printable', round(sum(sc)/len(sc), 3)); break
open('ks3.bin', 'wb').write(ks); print('len', len(ks))
