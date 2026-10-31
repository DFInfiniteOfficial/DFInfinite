"""Verify, for every row of proxy_table.csv, that the proxy's writeStream (vtable slot 7) and readStream
(slot 4) process its bound fields in binding (GetFieldID) order, each with the encoding its JNI signature
implies. Also records per field: struct offset, nullable flag, and any presence condition (flag-word tests).

Read-only. Reads sfmiddleware.dll bytes (to read vtables) and the Ghidra per-function .c export.
It never loads or runs the DLL.

Usage:
  python -I verify_proxy_order.py [--dll PATH] [--export DIR] [--table CSV]
                                  [--out RESULT.csv] [--wire WIRE.csv] [--show ID ...]

Method
  create_fn (or, when the CSV cell is empty, the factory the init function stores at
  DAT_0198def0 + 8*id) -> ctor -> '*this = &PTR_xxx' = vtable -> slot[7] writeStream, slot[4] readStream.
  The block 'if (param_3 != 0) { ... }' at the top of a stream function is the header-GUID block: each
  FUN_00a35330 (8-byte reservation) / FUN_011f0780 in it is one header GUID, taken from the first bound
  fields. The rest of the body is scanned statement by statement (textual order == execution order: the
  bodies are 'if (ok) { next }' chains) and turned into tokens:
     b1 b2 b4 b8   inline FUN_00a35330 + store of that size, or FUN_011f3620 (1) / 011f3640 (2) /
                   011f3690 (4) / 011f3660 (8)
     str           FUN_011f36b0              object   FUN_011f3850 (u16 class id + nested writeStream)
     a_obj         FUN_011f3ca0              a_str    FUN_011f3990
     a_4           FUN_011f41f0 ([I, [F)     a_bool   FUN_011f3ef0
     a_8           FUN_011f4150 / 011f4350   a_1      FUN_011f4030 ([B)
  Calls to another proxy's writeStream (a base-class writer) are expanded in place.
  Reader primitives are mapped the same way (see READ_TOK).
Expected tokens come from each bound field's JNI signature:
     Z B -> b1   C S -> b2   I F -> b4   J D -> b8   String -> str   L..; -> object
     [String -> a_str   [L..; -> a_obj   [I [F -> a_4   [Z -> a_bool   [J [D -> a_8   [B -> a_1
Statuses: match | csv-incomplete (sequence differs AND the init has more GetFieldID sites than the CSV
has fields: the CSV row lost a field) | mismatch | unanalyzed.
"""
import argparse, csv, os, re, struct, sys
from collections import Counter

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ap = argparse.ArgumentParser()
ap.add_argument('--dll', default=str(dfi.GAME32 / 'Build/All/bin/sfmiddleware.dll'))
ap.add_argument('--export', default=str(dfi.NATIVE_DUMPS / 'native/sfmiddleware'))
ap.add_argument('--table', default=str(dfi.DFHOST / 'catalog/proxy_table.csv'))
ap.add_argument('--out', default=None, help='optional per-row result CSV')
ap.add_argument('--wire', default=None, help='optional per-field wire table CSV (only rows that verified)')
ap.add_argument('--show', nargs='*', default=[], help='print details for these proxy ids')
args = ap.parse_args()

# ---------------- PE reading (vtables live in .rdata) ----------------
dll = open(args.dll, 'rb').read()
pe = struct.unpack_from('<I', dll, 0x3c)[0]
nsec = struct.unpack_from('<H', dll, pe + 6)[0]
optsz = struct.unpack_from('<H', dll, pe + 20)[0]
BASE = struct.unpack_from('<I', dll, pe + 24 + 28)[0]
SECS = []
o = pe + 24 + optsz
for _ in range(nsec):
    vs, va, rs, ra = struct.unpack_from('<IIII', dll, o + 8)
    SECS.append((va, vs, ra, rs)); o += 40

def read_va(va, n):
    rva = va - BASE
    for sva, vs, ra, rs in SECS:
        if sva <= rva < sva + rs:
            off = ra + rva - sva
            return dll[off:off + n]
    return None

def vt_slots(vt):
    b = read_va(vt, 40)
    return ['%08x' % v for v in struct.unpack('<10I', b)] if b and len(b) == 40 else None

# ---------------- Ghidra export ----------------
FILES = {}
for r in csv.DictReader(open(os.path.join(args.export, 'functions_index.csv'), encoding='utf-8', errors='replace')):
    FILES[r['address'].lower()] = r['file']
_cache = {}
def src(addr):
    if addr not in _cache:
        f = FILES.get(addr)
        _cache[addr] = open(os.path.join(args.export, f), encoding='utf-8', errors='replace').read() if f else None
    return _cache[addr]

VT_RE = re.compile(r'\*(?:\([^)]*\))?\s*\w+\s*=\s*&?PTR_(?:LAB|FUN)_([0-9a-f]{8})')
ALLOC = ('00a89690', '00a8a230')
def vtable_of(create_fn):
    a = create_fn.split('_')[-1].lower()
    seen, todo = set(), [a]
    while todo and len(seen) < 6:
        x = todo.pop(0)
        if x in seen:
            continue
        seen.add(x)
        s = src(x)
        if not s:
            continue
        m = VT_RE.findall(s)
        if m:
            return int(m[-1], 16)          # last store wins (derived ctor after base ctor)
        todo += [c for c in re.findall(r'FUN_([0-9a-f]{8})\(', s) if c not in ALLOC and c != x]
    return None

# ---------------- primitives ----------------
WRITE_TOK = {
    '011f3620': 'b1', '011f3640': 'b2', '011f3690': 'b4', '011f3660': 'b8', '011f36b0': 'str',
    '011f3850': 'object', '011f3ca0': 'a_obj', '011f3990': 'a_str', '011f41f0': 'a_4', '011f3ef0': 'a_bool',
    '011f4150': 'a_8', '011f4350': 'a_8', '011f4030': 'a_1',
}
# primitives whose last argument is the 'null permitted' flag
NULLABLE_ARG = {'011f36b0', '011f3850', '011f3ca0', '011f3990', '011f41f0', '011f3ef0'}
READ_TOK = {
    '011f1960': 'b1', '011f1a60': 'b2', '011f1b60': 'b4', '011f1c60': 'b8', '011f0780': 'b8',
    '011f0300': 'str', '011f0890': 'object', '011f1240': 'a_obj', '011f0b90': 'a_str',
    '011f2310': 'a_4', '011f28a0': 'a_4', '011f1d60': 'a_bool', '011f2040': 'a_1',
    '011f2600': 'a_8', '011f2b90': 'a_8',
}
CAST_SIZE = {'undefined1': 1, 'byte': 1, 'char': 1, 'bool': 1, 'undefined2': 2, 'short': 2, 'ushort': 2,
             'undefined4': 4, 'int': 4, 'uint': 4, 'float': 4, 'undefined8': 8, 'double': 8, 'longlong': 8,
             'ulonglong': 8}
HDR_RE = re.compile(r"if \(param_3 != '\\0'\) \{")
OFF = r'(0x[0-9a-f]+|\d+)'
FLAG_RE = re.compile(r'\(\*(?:\((\w+) \*\)\(in_ECX \+ ' + OFF + r'\)|(\w+)) & ' + OFF + r'\) (!=|==) 0')
ALIAS_RE = re.compile(r'(\w+) = \((\w+) \*\)\(in_ECX \+ ' + OFF + r'\);')
ECXOFF_RE = re.compile(r'in_ECX \+ ' + OFF + r'\b')

def toint(x):
    return int(x, 16) if x.startswith('0x') else int(x)

def split_header(body):
    """Remove the leading 'if (param_3 != 0) {...}' block; return (rest, header_text)."""
    m = HDR_RE.search(body)
    if not m:
        return body, ''
    i, depth = m.end(), 1
    while i < len(body) and depth:
        depth += {'{': 1, '}': -1}.get(body[i], 0); i += 1
    return body[:m.start()] + body[i:], body[m.end():i]

WRITERS, READERS = {}, {}   # stream fn address -> proxy id (to expand base-class calls)

def write_tokens(addr, depth=0):
    """-> (tokens, notes, hdr). token = dict(kind, off, nullable, cond)"""
    s = src(addr)
    if s is None:
        return None, ['no-decompile'], 0
    body, head = split_header(s[s.find('{'):])
    hdr = head.count('FUN_00a35330')
    out, notes = [], []
    var_size, loads, alias = {}, {}, {}
    stack = []            # one entry per open brace: list of conditions active inside it
    for stmt in re.split(r'(?<=[;{}])', body):
        st = stmt.strip()
        if not st:
            continue
        if st == '}':
            if stack: stack.pop()
            continue
        for m in ALIAS_RE.finditer(st):
            alias[m.group(1)] = toint(m.group(3))
        # field conditions in this statement (text before the first call)
        conds = []
        if re.match(r'(\}\s*)?(else\s*)?if\s*\(', st) or ' && ' in st:
            pre = st.split('FUN_')[0]
            for m in FLAG_RE.finditer(pre):
                off = toint(m.group(2)) if m.group(2) else alias.get(m.group(3))
                conds.append((off, toint(m.group(4)), m.group(5)))
            if not conds and ('in_ECX' in pre or any(a in pre for a in alias)):
                conds.append(('raw', pre[:400], ''))
        active = [c for lvl in stack for c in lvl] + conds
        def emit(kind, off, nullable=None):
            out.append(dict(kind=kind, off=off, nullable=nullable, cond=list(active)))
        handled = False
        m = re.match(r'(\w+)\s*=\s*\*\((\w+) \*\)\(in_ECX \+ ' + OFF + r'\);', st)
        if m and 'FUN_' not in st:
            loads[m.group(1)] = toint(m.group(3)); handled = True
        m = re.search(r'(\w+)\s*=\s*\((\w+)\s*\*\)\s*FUN_00a35330\(', st)
        if m:
            var_size[m.group(1)] = CAST_SIZE.get(m.group(2), 4); handled = True
        elif re.search(r'(\w+)\s*=\s*FUN_00a35330\(', st):
            var_size[re.search(r'(\w+)\s*=\s*FUN_00a35330\(', st).group(1)] = 4; handled = True
        if not handled:
            m = re.match(r'\*\s*(\w+)\s*=\s*(.*);', st) or re.match(r'\*\s*\(\s*\w+\s*\*\s*\)\s*(\w+)\s*=\s*(.*);', st)
            if m and m.group(1) in var_size:
                rhs = m.group(2)
                mo = ECXOFF_RE.search(rhs)
                off = toint(mo.group(1)) if mo else loads.get(rhs.strip())
                emit('b%d' % var_size[m.group(1)], off); handled = True
            m2 = re.match(r'(\w+)\[1\]\s*=', st)
            if m2 and m2.group(1) in var_size and out and out[-1]['kind'] == 'b4':
                out[-1]['kind'] = 'b8'; handled = True
        if handled:
            if st.endswith('{'): stack.append(conds)
            continue
        for mc in re.finditer(r'FUN_([0-9a-f]{8})\((?=([^;]*))', st):
            c, argtxt = mc.group(1), mc.group(2).split('FUN_')[0]
            if c == '00a35330':
                continue
            mo = ECXOFF_RE.search(argtxt)
            off = toint(mo.group(1)) if mo else None
            if c in WRITE_TOK:
                nul = None
                if c in NULLABLE_ARG:
                    mn = re.match(r'[^()]*?(?:\([^()]*\)[^()]*?)*,\s*(\d)\s*\)', argtxt)
                    nul = (mn.group(1) == '1') if mn else None
                if c == '011f4150':
                    nul = True
                if c in ('011f4030', '011f4350'):
                    nul = False
                emit(WRITE_TOK[c], off, nul)
            elif c in WRITERS and depth < 4:
                sub, n2, h2 = write_tokens(c, depth + 1)
                notes.append('base-writer %s (proxy %s)' % (c, WRITERS[c]))
                out += sub or []
                hdr += h2
            else:
                notes.append('call %s' % c)
        if st.endswith('{'):
            # a block opened after an inline call is the failure branch ('{ return 0; }'), not a field scope
            stack.append([] if 'FUN_' in st else conds)
    return out, notes, hdr

def read_tokens(addr, depth=0):
    s = src(addr)
    if s is None:
        return None, 0
    body, head = split_header(s[s.find('{'):])
    hdr = head.count('FUN_011f0780')
    # one-statement form: if ((param_3 != '\0') && (cVar1 = FUN_011f0780(..), ...)) {
    for m in re.finditer(r"if \(\(param_3 != '\\0'\) && \(cVar\d = FUN_011f0780\([^;{]*\{", body):
        hdr += 1
        body = body.replace(m.group(0), '{', 1)
    # early-return form: if (param_3 == '\0') { return } GUID GUID ... (header-only base classes)
    early = "if (param_3 == '\\0')" in body
    out = []
    for c in re.findall(r'FUN_([0-9a-f]{8})\(', body):
        if c in READ_TOK:
            out.append(READ_TOK[c])
        elif c in READERS and depth < 4:
            sub, h2 = read_tokens(c, depth + 1)
            out += sub or []; hdr += h2
        elif c not in ('00a35330',):
            out.append('?' + c)
    if early:
        while out and out[0] == 'b8':
            out.pop(0); hdr += 1
    return out, hdr

# ---------------- expected ----------------
SIG_RE = re.compile(r'(\w+):(\[*(?:L[^;]+;|[ZBCSIJFD?]))')
def expect(sig):
    if sig in ('Z', 'B'): return 'b1'
    if sig in ('C', 'S'): return 'b2'
    if sig in ('I', 'F'): return 'b4'
    if sig in ('J', 'D'): return 'b8'
    if sig == 'Ljava/lang/String;': return 'str'
    if sig.startswith('L'): return 'object'
    if sig == '[Ljava/lang/String;': return 'a_str'
    if sig.startswith('[L') or sig.startswith('[['): return 'a_obj'
    return {'[I': 'a_4', '[F': 'a_4', '[Z': 'a_bool', '[J': 'a_8', '[D': 'a_8', '[B': 'a_1', '[S': 'a_2', '[C': 'a_2'}.get(sig, '?')

GF_ARG = r'("[^"]*"|&?\w*DAT_[0-9a-f]{8}|&?s_\w+_[0-9a-f]{8}|\(char\*\)&?\w*DAT_[0-9a-f]{8})'
GF_RE = re.compile(r'\+0x178\)\)\(DAT_01991ef0,\w+,' + GF_ARG + ',' + GF_ARG + r'\)')
def cstr(arg):
    if arg.startswith('"'):
        return arg[1:-1]
    va = int(arg[-8:], 16)
    b = read_va(va, 256) or b''
    return b.split(b'\0')[0].decode('latin-1')
def init_fields(init_addr):
    """Re-extract the GetFieldID (name, sig) list, in call order, straight from the init function."""
    s = src(init_addr.lower())
    if not s:
        return None
    flat = re.sub(r'\s+', '', s)
    return [(cstr(a), cstr(b)) for a, b in GF_RE.findall(flat)]

FACT_RE = re.compile(r'_?DAT_(01[0-9a-f]{6})\s*=\s*(?:FUN|LAB)_([0-9a-f]{8});')
def factory_from_init(r):
    """create_fn is empty for 678 rows of the CSV: take it from the init function's table store."""
    s = src(r['init_function'].lower())
    if not s:
        return ''
    for a, f in FACT_RE.findall(s):
        off = int(a, 16) - 0x0198def0
        if off >= 0 and off % 8 == 0 and off // 8 == int(r['proxy_id']):
            return 'FUN_' + f
    return ''

rows = list(csv.DictReader(open(args.table, encoding='utf-8')))
info = {}
for r in rows:
    cf = r['create_fn'] or factory_from_init(r)
    vt = vtable_of(cf) if cf else None
    sl = vt_slots(vt) if vt else None
    info[r['proxy_id']] = (vt, sl, cf)
    if sl:
        WRITERS[sl[7]] = r['proxy_id']
        READERS[sl[4]] = r['proxy_id']

res = Counter()
rstat = Counter()
detail, wire = [], []
for r in rows:
    pid = r['proxy_id']
    vt, sl, cf = info[pid]
    fields = SIG_RE.findall(r['fields'])
    hdr, toks, notes = 0, None, []
    if not sl:
        notes = ['no-vtable']
    else:
        toks, notes, hdr = write_tokens(sl[7])
    got = [t['kind'] for t in toks] if toks is not None else None
    head_fields, body_fields = fields[:hdr], fields[hdr:]
    if any(sg != 'Lspenefett/util/SFGUID;' for n, sg in head_fields):
        notes.append('header-not-guid ' + ','.join(n for n, sg in head_fields))
    exp = [expect(s) for n, s in body_fields]
    isrc = src(r['init_function'].lower()) or ''
    n_getfield = len(re.findall(r'\+\s*0x178\)', isrc))   # JNIEnv->GetFieldID call sites in the init
    if n_getfield != len(fields):
        notes.append('csv-fields %d vs GetFieldID sites %d' % (len(fields), n_getfield))
    initf = init_fields(r['init_function'])
    if initf is None or len(initf) != n_getfield:
        notes.append('init-parse %s of %d' % (None if initf is None else len(initf), n_getfield))
    elif len(initf) == len(fields) and [n for n, s in initf] != [n for n, s in fields]:
        notes.append('init-order-differs-from-csv')
    if got is None or any(n.startswith('call ') for n in notes) or '?' in exp:
        status = 'unanalyzed'
    elif got == exp:
        status = 'match'
    elif initf and len(initf) == n_getfield and [expect(s) for n, s in initf[hdr:]] == got:
        # the CSV row lost or mangled a binding; the init function's own GetFieldID list matches exactly
        status = 'match-init-fields'
        csvn = [n for n, s in fields]
        missing = ['%s:%s at binding index %d' % (n, s, i) for i, (n, s) in enumerate(initf) if n not in csvn]
        notes.append('csv row differs from init bindings; init has ' + ','.join(missing))
        fields = initf
        head_fields, body_fields = fields[:hdr], fields[hdr:]
        exp = [expect(s) for n, s in body_fields]
    elif any(n.startswith('csv-fields') for n in notes):
        status = 'csv-incomplete'
    else:
        status = 'mismatch'
    res[status] += 1
    # reader check: same kind sequence and same header count as the writer
    rs = 'n/a'
    if sl and got is not None:
        rt, rh = read_tokens(sl[4])
        if rt is None:
            rs = 'no-decompile'
        elif rt == got and rh == hdr:
            rs = 'same'
        elif any(t.startswith('?') for t in rt):
            rs = 'unknown-call'
        else:
            rs = 'differs'
        rstat[rs] += 1
    # conditions -> field names
    off2name = {}
    if status in ('match', 'match-init-fields'):
        for t, (n, sg) in zip(toks, body_fields):
            off2name[t['off']] = n
    condtxt = []
    if toks:
        for i, t in enumerate(toks):
            if t['cond']:
                nm = body_fields[i][0] if status in ('match', 'match-init-fields') else '#%d' % i
                cs = ' and '.join(('(%s & 0x%x) %s 0' % (off2name.get(c[0], 'off_0x%x' % c[0] if isinstance(c[0], int) else '?'), c[1], c[2]))
                                  if c[0] != 'raw' else c[1] for c in t['cond'])
                condtxt.append('%s if %s' % (nm, cs))
    if condtxt:
        notes.append('conditional: ' + ' | '.join(condtxt))
    if status in ('match', 'match-init-fields'):
        for i, ((n, sg), t) in enumerate(zip(body_fields, toks)):
            wire.append((pid, r['class'], i, n, sg, t['kind'], '' if t['nullable'] is None else int(t['nullable']),
                         '0x%x' % t['off'] if isinstance(t['off'], int) else '', condtxt and next((c.split(' if ', 1)[1] for c in condtxt if c.startswith(n + ' if ')), '') or ''))
    detail.append((pid, r['class'], cf, vt and '%08x' % vt, sl and sl[7], sl and sl[4], status, rs,
                   ';'.join(n for n, s in head_fields), ' '.join(exp), ' '.join(got or []), '; '.join(notes)))
    if pid in args.show:
        print(pid, r['class'], 'vt', vt and '%08x' % vt, 'write', sl and sl[7], 'read', sl and sl[4], status, 'reader', rs)
        print('  header  ', [n for n, s in head_fields])
        print('  fields  ', [n + ':' + s for n, s in body_fields])
        print('  expected', exp)
        print('  observed', [(t['kind'], t['off'] if not isinstance(t['off'], int) else hex(t['off']), t['nullable']) for t in toks or []])
        print('  notes   ', notes)

print('rows %d | writeStream: match %d, match-after-reextracting-init-bindings %d, mismatch %d, '
      'csv-incomplete %d, could-not-analyze %d'
      % (len(rows), res['match'], res['match-init-fields'], res['mismatch'], res['csv-incomplete'], res['unanalyzed']))
csv_bad = sum(1 for d in detail if 'csv row differs' in d[11])
print('CSV rows whose field list differs from the init function GetFieldID list:', csv_bad)
print('readStream vs writeStream token sequence:', dict(rstat))
print('rows with conditional fields:', sum(1 for d in detail if 'conditional:' in d[11]))
print('header GUID count:', Counter(len(d[8].split(';')) if d[8] else 0 for d in detail))
print('non-match notes:', Counter(n.split(' ')[0] for d in detail if d[6] != 'match' for n in d[11].split('; ') if n).most_common(10))
if args.out:
    with open(args.out, 'w', newline='', encoding='utf-8') as f:
        w = csv.writer(f)
        w.writerow(['proxy_id', 'class', 'create_fn', 'vtable', 'writeStream', 'readStream', 'status', 'reader',
                    'header_guids', 'expected', 'observed', 'notes'])
        w.writerows(detail)
if args.wire:
    with open(args.wire, 'w', newline='', encoding='utf-8') as f:
        w = csv.writer(f)
        w.writerow(['proxy_id', 'class', 'index', 'field', 'sig', 'wire_kind', 'nullable', 'struct_off', 'present_if'])
        w.writerows(wire)
