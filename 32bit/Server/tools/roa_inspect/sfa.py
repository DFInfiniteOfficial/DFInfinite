import struct, bz2, sys, os, collections
D = r"C:\Program Files (x86)\Darkfall RoA\data"
a = open(os.environ.get('ROA_INDEX', 'idx_a.bin'), 'rb').read()  # decompressed dfdata.sfai entry table (see notes/roa_client_comparison.md)
def entries():
    for i in range(len(a)//189):
        e = a[i*189:(i+1)*189]
        name = e[:160].split(b'\0')[0].decode('latin1')
        fid, ts, size, arc, off, size2 = struct.unpack('<6I', e[160:184])
        yield name, fid, ts, size, arc, off, size2, e[184:]
_fh = {}
def read(arc, off, size):
    f = _fh.get(arc) or _fh.setdefault(arc, open(os.path.join(D, 'dfdata_%04d.sfad' % arc), 'rb'))
    f.seek(off); d = f.read(size)
    if d[:4] == b'SFZM':
        d = bz2.decompress(b'BZh9' + d[4:])
    return d
if __name__ == '__main__':
    cmd = sys.argv[1]
    if cmd == 'list':
        with open('roa_files.txt','w',encoding='utf-8') as o:
            for n,fid,ts,s,arc,off,s2,fl in entries():
                o.write(f'{n}\t{s}\t{s2}\t{arc}\t{off}\t{fl.hex()}\n')
    elif cmd == 'extract':
        pat = sys.argv[2]; out = sys.argv[3]
        n_ok = 0
        for n,fid,ts,s,arc,off,s2,fl in entries():
            if n.startswith(pat):
                p = os.path.join(out, n.replace('/', os.sep)); os.makedirs(os.path.dirname(p), exist_ok=True)
                open(p,'wb').write(read(arc,off,s)); n_ok += 1
        print('extracted', n_ok)
