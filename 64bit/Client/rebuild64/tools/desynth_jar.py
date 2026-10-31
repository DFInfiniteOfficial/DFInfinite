# usage: python -I desynth_jar.py <in.jar> <out.jar>
# Writes a COMPILE-ONLY copy of the game jar in which no field, method or class is marked synthetic.
#
# Why: the obfuscator turned inner classes into top-level classes (abe, bhs, ...) but kept the compiler's
# synthetic accessors (access$000 -> renamed a/b/c...). The decompiled source calls them by name
# (guw.a(this.abP)), and javac refuses to bind source code to ACC_SYNTHETIC members, so those files
# fail with "cannot find symbol" or "non-static method a(alc) cannot be referenced from a static context".
# With the flag cleared javac binds the call to the same name+descriptor that exists in the real jar, so
# the produced bytecode is identical in shape and links against the ORIGINAL jar at run time.
# Never run the game with this jar: it is only for javac's class path.
import sys, zipfile, struct

SYN = 0x1000

def fix(b):
    b = bytearray(b)
    if b[:4] != b'\xca\xfe\xba\xbe':
        return bytes(b), 0
    n = struct.unpack_from('>H', b, 8)[0]
    p = 10
    i = 1
    while i < n:
        t = b[p]
        if t == 1:
            ln = struct.unpack_from('>H', b, p + 1)[0]
            if b[p + 3:p + 3 + ln] == b'Synthetic':      # the old-style attribute marks members synthetic too
                b[p + 3:p + 3 + ln] = b'Synthetiq'
            p += 3 + ln
        elif t in (3, 4, 9, 10, 11, 12, 18): p += 5
        elif t in (5, 6): p += 9; i += 1
        elif t in (7, 8, 16): p += 3
        elif t == 15: p += 4
        else: raise ValueError('bad constant tag %d at %d' % (t, p))
        i += 1
    cleared = 0
    fl = struct.unpack_from('>H', b, p)[0]
    if fl & SYN: struct.pack_into('>H', b, p, fl & ~SYN); cleared += 1
    p += 6
    ni = struct.unpack_from('>H', b, p)[0]; p += 2 + 2 * ni
    for _ in range(2):                                   # fields, then methods
        cnt = struct.unpack_from('>H', b, p)[0]; p += 2
        for _ in range(cnt):
            fl = struct.unpack_from('>H', b, p)[0]
            if fl & SYN: struct.pack_into('>H', b, p, fl & ~SYN); cleared += 1
            na = struct.unpack_from('>H', b, p + 6)[0]; p += 8
            for _ in range(na):
                p += 6 + struct.unpack_from('>I', b, p + 2)[0]
    return bytes(b), cleared

def main(src, dst):
    total = 0; classes = 0
    with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst, 'w', zipfile.ZIP_DEFLATED) as zo:
        for e in zi.infolist():
            d = zi.read(e.filename)
            if e.filename.endswith('.class'):
                d, c = fix(d); total += c; classes += 1
            zo.writestr(e.filename, d)
    print('classes', classes, 'synthetic flags cleared', total)

if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
