import sys, os
sys.path.insert(0, os.path.dirname(__file__))
from dfread import *
import numpy as np
from collections import defaultdict

for t in ['n22', 'n23', 's18', 'g03', 'k22']:
    ter = read_terrain(os.path.join(DF, 'mesh', 'terrain_%s.ter' % t))
    p = ter['v']['p']
    gx = np.floor((p[:, 0] + 512) / 4).astype(int)
    gz = np.floor((p[:, 2] + 512) / 4).astype(int)
    cell = defaultdict(list)
    for i in range(len(p)):
        cell[(gx[i], gz[i])].append(float(p[i, 1]))
    spans = np.array([max(v) - min(v) for v in cell.values()])
    print("%s: verts %d, Y %.0f..%.0f, cells %d, >15m span (overhang): %d (%.1f%%), max span %.0f" % (
        t, len(p), p[:, 1].min(), p[:, 1].max(), len(cell), (spans > 15).sum(), 100 * (spans > 15).mean(), spans.max()))
