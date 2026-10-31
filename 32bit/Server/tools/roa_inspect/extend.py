import sys, os, numpy as np; sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import sfa
import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
base = (dfi.GAME32 / "data" / "dev" / "dfdata" / 'xml-files').as_posix()
freq = np.ones(256)
for dp, dn, fn in os.walk(base):
    for f in fn[:50]:
        b = np.frombuffer(open(os.path.join(dp, f), 'rb').read(), np.uint8); freq += np.bincount(b, minlength=256)
logp = np.log(freq / freq.sum())
ks = bytearray(open('ks3.bin', 'rb').read())
LIM = int(sys.argv[1])
cts = []
for n,fid,ts,s,arc,off,s2,fl in sfa.entries():
    if fl[1] == 3 and s > len(ks): cts.append(np.frombuffer(sfa.read(arc, off, min(s, LIM)), np.uint8))
print('files longer than ks', len(cts))
L = max(len(c) for c in cts)
M = np.zeros((len(cts), L), np.int16) - 1
for i, c in enumerate(cts): M[i, :len(c)] = c
cover = (M >= 0).sum(0)
k = np.arange(256, dtype=np.int16)
out = bytearray(ks)
for p in range(len(ks), L):
    col = M[:, p]; col = col[col >= 0]
    if len(col) < int(sys.argv[2]): break
    sc = logp[(col[None, :] ^ k[:, None])].sum(1)
    out.append(int(np.argmax(sc)))
print('extended to', len(out), 'coverage at end', cover[len(out)-1] if len(out) <= L else 0)
open('ks3x.bin', 'wb').write(out)
