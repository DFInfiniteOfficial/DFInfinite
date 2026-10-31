"""Generate the x64 proxy layer (SFMiddleWare64) from the original proxy catalog.

Inputs (all copied, read-only reference data):
  Source/catalog/proxy_table.csv            1,716 proxy classes: id, JNI class, bound fields (GetFieldID order)
  Source/catalog/proxy_wire_fields.csv      payload fields: JNI sig, wire kind, nullable, original x86 struct offset,
                                            present_if (the 873 conditional fields)
  Source/catalog/proxy_order_verification.csv  header GUID fields per class (k = 0/1/2), vtable, verification status
  Source/catalog/class_index.csv            Java class hierarchy (extends), used for the root id (queue / router key)
Rules: Source/notes/proxy_serialization_rules.md (sections 2, 4, 5; appendix A.3 rows are already in the wire CSV).

Outputs (build products, under rebuild64/out/generated):
  proxy_table.gen.cpp    FieldDesc/ProxyClassDesc tables for every class + the present_if predicates as C++
  proxy_structs.gen.hpp  one typed x64 struct per proxy class (P<id>_<class>) with from(Record)/to()
  proxy_structs.gen.cpp  their definitions
and reports/proxy_table_report.json.

The x64 structs are NOT the 32-bit layout: struct_off is kept only as evidence for field identity (FieldDesc.offset).
The root id is the proxy id of the top-most proxied Java ancestor [I]: it matches all 8 documented queue roots
(0x188, 0xc0, 0x465, 0xba, 0x124, 0x214, 0x10, 0x40) and the router roots 0x23 (gsv) / 0x20e (erq).
"""
import csv, json, re, sys
from collections import Counter, defaultdict
from pathlib import Path

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = dfi.CLIENT64
PORT = ROOT / 'rebuild64'
CAT = dfi.SERVER64 / 'catalog'   # the 64-bit proxy catalog (64bit/Server/catalog; old Source/catalog), read only
OUT = PORT / 'out/generated'
REPORT = PORT / 'reports/proxy_table_report.json'

CPP_KEYWORDS = set('''alignas alignof and and_eq asm auto bitand bitor bool break case catch char char16_t char32_t class
compl const constexpr const_cast continue decltype default delete do double dynamic_cast else enum explicit export extern
false float for friend goto if inline int long mutable namespace new noexcept not not_eq nullptr operator or or_eq private
protected public register reinterpret_cast return short signed sizeof static static_assert static_cast struct switch
template this thread_local throw true try typedef typeid typename union unsigned using virtual void volatile wchar_t
while xor xor_eq kId from to desc'''.split())

VALUE_TYPES = {  # declared class -> (C++ type, proxy id)
    'Lspenefett/util/SFGUID;': ('uint64_t', 240),
    'Lspenefett/util/SFVector3;': ('Vec3', 278),
    'Lspenefett/util/SFVector2;': ('Vec2', 277),
    'Lspenefett/util/SFColor;': ('Color', 238),
    'Lspenefett/util/SFColorRGBA;': ('ColorRGBA', 239),
    'Ljei;': ('Quat', 275),
    'Lspenefett/util/SFGameTime;': ('GameTime', 276),
}
SCALAR = {'Z': ('bool', 'Bool'), 'B': ('int8_t', 'Byte'), 'S': ('int16_t', 'Short'), 'C': ('uint16_t', 'Char'),
          'I': ('int32_t', 'Int'), 'F': ('float', 'Float'), 'J': ('int64_t', 'Long'), 'D': ('double', 'Double')}
ARRAY_PRIM = {'[I': ('int32_t', 'ArrInt'), '[F': ('float', 'ArrFloat'), '[J': ('int64_t', 'ArrLong'),
              '[D': ('double', 'ArrDouble'), '[Z': ('bool', 'ArrBool'), '[B': ('int8_t', 'ArrByte')}
WIRE_FOR = {'Bool': 'b1', 'Byte': 'b1', 'Short': 'b2', 'Char': 'b2', 'Int': 'b4', 'Float': 'b4', 'Long': 'b8', 'Double': 'b8',
            'String': 'str', 'Object': 'object', 'ArrString': 'a_str', 'ArrObject': 'a_obj', 'ArrInt': 'a_4', 'ArrFloat': 'a_4',
            'ArrLong': 'a_8', 'ArrDouble': 'a_8', 'ArrBool': 'a_bool', 'ArrByte': 'a_1'}


def fail(msg):
    raise SystemExit('compile_proxy_table: ' + msg)


def sig_kind(sig):
    sig = sig.rstrip('*')
    if sig in SCALAR: return SCALAR[sig][1]
    if sig == 'Ljava/lang/String;': return 'String'
    if sig.startswith('L') and sig.endswith(';'): return 'Object'
    if sig == '[Ljava/lang/String;': return 'ArrString'
    if sig.startswith('[L') and sig.endswith(';'): return 'ArrObject'
    if sig in ARRAY_PRIM: return ARRAY_PRIM[sig][1]
    fail('unsupported JNI signature ' + sig)


def ident(name):
    s = re.sub(r'[^A-Za-z0-9_]', '_', name)
    if not s or s[0].isdigit(): s = '_' + s
    return s + '_' if s in CPP_KEYWORDS else s


def parse_fields(text):
    out = []
    for part in [p for p in re.split(r';(?=[A-Za-z_$][A-Za-z0-9_$]*:)', text) if p]:
        name, sig = part.split(':', 1)
        if sig.startswith('L') or sig.startswith('[L'):
            if not sig.endswith(';'): sig += ';'
        out.append((name, sig.rstrip('*') if sig.endswith('*') else sig))
    return out


def vname(n):
    return 'Guid' if n == 'uint64_t' else n


def cstr(s):
    return '"' + s.replace('\\', '\\\\').replace('"', '\\"').replace('\n', '\\n') + '"'


def translate_condition(text, pid, offsets, names, index):
    """present_if -> C++ boolean expression over earlier fields (iv(r,i))."""
    parts = re.split(r'\s+and\s+(?=if\b|\()', text.strip())
    exprs = []
    for part in parts:
        part = part.strip()
        if part.startswith('if'):
            c = part[2:].strip()
            c = re.sub(r'&&\s*\(cVar\d+\s*=\s*$', '', c).strip()
            c = re.sub(r'\{\s*$', '', c).strip()
            def off(m):
                o = int(m.group(1), 16)
                if o not in offsets: fail(f'proxy {pid}: condition offset 0x{o:x} names no field')
                i = offsets[o]
                if i >= index: fail(f'proxy {pid}: condition on a later field')
                return f'iv(r,{i})'
            c = re.sub(r"\*\((?:char|int|uint|short|byte|undefined1|undefined4) \*\)\(in_ECX \+ (0x[0-9a-f]+)\)", off, c)
            c = c.replace("'\\x01'", '1').replace("'\\0'", '0')
            if not re.fullmatch(r"[\siv\(\)r,0-9a-fx=<>!&|]*", c): fail(f'proxy {pid}: untranslatable condition {part!r}')
            bal = c.count('(') - c.count(')')
            if bal > 0: c += ')' * bal
            while bal < 0 and c.endswith(')'): c = c[:-1]; bal += 1
            exprs.append('(' + c + ')')
        else:
            m = re.fullmatch(r'\((\w+) & (0x[0-9a-f]+)\) != 0', part)
            if not m: fail(f'proxy {pid}: unexpected condition {part!r}')
            if m.group(1) not in names: fail(f'proxy {pid}: condition field {m.group(1)} absent')
            i = names[m.group(1)]
            if i >= index: fail(f'proxy {pid}: condition on a later field')
            exprs.append(f'((iv(r,{i}) & {m.group(2)}) != 0)')
    return ' && '.join(exprs)


def main():
    table = list(csv.DictReader(open(CAT / 'proxy_table.csv', newline='', encoding='utf-8')))
    wire_rows = list(csv.DictReader(open(CAT / 'proxy_wire_fields.csv', newline='', encoding='utf-8')))
    verify = {r['proxy_id']: r for r in csv.DictReader(open(CAT / 'proxy_order_verification.csv', newline='', encoding='utf-8'))}
    classes = list(csv.DictReader(open(CAT / 'class_index.csv', newline='', encoding='utf-8')))
    by_fqn = {r['fqn']: r for r in classes}
    by_simple = defaultdict(list)
    for r in classes: by_simple[r['class']].append(r['fqn'])

    def resolve(name):
        if name in by_fqn: return name
        c = by_simple.get(name.split('.')[-1], [])
        return c[0] if c else None

    wire = defaultdict(list)
    for r in wire_rows: wire[int(r['proxy_id'])].append(r)
    rows = {}
    for r in table:
        pid = int(r['proxy_id'])
        if pid in rows: fail(f'duplicate proxy id {pid}')
        if not (0 < pid < 0x800): fail(f'proxy id {pid} out of range')
        rows[pid] = r
    if len(rows) != 1716: fail(f'expected 1716 proxy classes, found {len(rows)}')
    id_of_class = {rows[p]['class']: p for p in rows}

    def chain(cls):
        out, c = [], resolve(cls)
        while c and c not in out:
            out.append(c)
            e = by_fqn[c]['extends']
            c = resolve(e) if e else None
        return out

    report = Counter()
    defects = []
    descs = []
    for pid in sorted(rows):
        r = rows[pid]
        table_fields = parse_fields(r['fields'])
        v = verify.get(str(pid))
        header = [h for h in (v['header_guids'].split(';') if v and v['header_guids'] else []) if h]
        if len(header) > 2: fail(f'proxy {pid}: more than two header GUIDs')
        tf = dict(table_fields)
        for h in header:
            if tf.get(h) != 'Lspenefett/util/SFGUID;': fail(f'proxy {pid}: header {h} is not a bound SFGUID')
        body = sorted(wire.get(pid, []), key=lambda x: int(x['index']))
        if [int(x['index']) for x in body] != list(range(len(body))): fail(f'proxy {pid}: wire indices not contiguous')
        names = {x['field']: i for i, x in enumerate(body)}
        if len(names) != len(body): fail(f'proxy {pid}: duplicate wire field names')
        body_set = set(names) | set(header)
        missing_in_table = sorted(set(names) - set(tf))
        missing_in_wire = sorted(set(tf) - body_set)
        if missing_in_table: defects.append({'proxy': pid, 'class': r['class'], 'csv_lost_binding': missing_in_table})
        if missing_in_wire: defects.append({'proxy': pid, 'class': r['class'], 'bound_but_not_on_wire': missing_in_wire})
        offsets = {}
        for i, x in enumerate(body):
            if x['struct_off']:
                o = int(x['struct_off'], 16)
                offsets.setdefault(o, i)
        fields = []
        for i, x in enumerate(body):
            kind = sig_kind(x['sig'])
            if WIRE_FOR[kind] != x['wire_kind']: fail(f'proxy {pid} field {x["field"]}: wire kind {x["wire_kind"]} does not match {x["sig"]}')
            sig = x['sig'] if x['sig'].endswith(';') or kind not in ('Object', 'ArrObject', 'String', 'ArrString') else x['sig'] + ';'
            cond = translate_condition(x['present_if'], pid, offsets, names, i) if x['present_if'] else None
            if cond: report['conditional_fields'] += 1
            fields.append({'name': x['field'], 'sig': sig, 'kind': kind, 'nullable': x['nullable'],
                           'offset': int(x['struct_off'], 16) if x['struct_off'] else 0xffff, 'cond': cond, 'cond_text': x['present_if']})
        ch = chain(r['class'])
        proxied = [id_of_class[c] for c in ch if c in id_of_class]
        root = proxied[-1] if proxied else pid
        parent = proxied[1] if len(proxied) > 1 else 0
        jmid = int(r['java_message_id']) if r['java_message_id'] else -1
        short = r['class'].split('.')[-1]
        descs.append({'id': pid, 'class': r['class'], 'jni': r['class'].replace('.', '/'), 'short': short, 'root': root,
                      'parent': parent, 'java_id': jmid, 'header': header, 'fields': fields,
                      'init': r['init_function'], 'vtable': v['vtable'] if v else '', 'status': v['status'] if v else 'absent'})
        report['header_k%d' % len(header)] += 1
        report['fields'] += len(fields)
    roots = Counter(d['root'] for d in descs)
    for q in (0x188, 0xc0, 0x465, 0xba, 0x124, 0x214, 0x10, 0x40, 0x23, 0x20e, 78):
        if q not in roots: fail(f'documented root 0x{q:x} has no classes')

    OUT.mkdir(parents=True, exist_ok=True)
    # ---------------- proxy_table.gen.cpp ----------------
    t = ['// GENERATED by rebuild64/tools/compile_proxy_table.py from Source/catalog. Do not edit.',
         '#include "proxy_runtime.hpp"', 'namespace df64::mw {', 'namespace {', 'using S=Sig;']
    for d in descs:
        for i, f in enumerate(d['fields']):
            if f['cond']:
                t.append(f'bool c{d["id"]}_{i}(const Record& r){{return {f["cond"]};}}')
    for d in descs:
        if not d['fields']: continue
        t.append(f'const FieldDesc f{d["id"]}[]={{')
        for i, f in enumerate(d['fields']):
            nul = {'': -1, '0': 0, '1': 1}[f['nullable']]
            cond = f'&c{d["id"]}_{i}' if f['cond'] else 'nullptr'
            t.append(f'  {{{cstr(f["name"])},{cstr(f["sig"])},S::{f["kind"]},{nul},0x{f["offset"]:x},{cond},{cstr(f["cond_text"]) if f["cond"] else "nullptr"}}},')
        t.append('};')
    t.append('const ProxyClassDesc classes[]={')
    for d in descs:
        h = d['header'] + [None] * (2 - len(d['header']))
        hs = ','.join(cstr(x) if x else 'nullptr' for x in h)
        fl = f'f{d["id"]}' if d['fields'] else 'nullptr'
        t.append(f'  {{{d["id"]},{d["root"]},{d["parent"]},{d["java_id"]},{cstr(d["jni"])},{cstr(d["short"])},{len(d["header"])},{{{hs}}},{fl},{len(d["fields"])},{cstr(d["init"])},{cstr(d["vtable"])}}},')
    t.append('};')
    t += ['struct Index { const ProxyClassDesc* byId[0x800]{}; Index(){for(const auto& c:classes)byId[c.id]=&c;} };',
          'const Index& index(){static const Index i;return i;}', '}',
          'const ProxyClassDesc* proxyClass(uint16_t id){return id<0x800?index().byId[id]:nullptr;}',
          'const ProxyClassDesc* proxyClassList(size_t& count){count=sizeof(classes)/sizeof(classes[0]);return classes;}',
          f'constexpr size_t kGeneratedProxyClasses={len(descs)};',
          'static_assert(sizeof(classes)/sizeof(classes[0])==kGeneratedProxyClasses);', '}']
    (OUT / 'proxy_table.gen.cpp').write_text('\n'.join(t) + '\n', encoding='utf-8')

    # ---------------- typed structs ----------------
    def cpp_type(f):
        k, s = f['kind'], f['sig']
        if k in ('Bool', 'Byte', 'Short', 'Char', 'Int', 'Float', 'Long', 'Double'): return SCALAR[s][0]
        if k == 'String': return 'std::optional<std::string>'
        if k == 'Object': return f'std::optional<{VALUE_TYPES[s][0]}>' if s in VALUE_TYPES else 'RecordPtr'
        if k == 'ArrString': return 'std::optional<std::vector<std::string>>'
        if k == 'ArrObject':
            el = s[1:]
            return f'std::optional<std::vector<{VALUE_TYPES[el][0]}>>' if el in VALUE_TYPES else 'std::optional<std::vector<RecordPtr>>'
        return f'std::optional<std::vector<{ARRAY_PRIM[s][0]}>>'

    def getter(f, i):
        k, s = f['kind'], f['sig']
        if k in ('Bool', 'Byte', 'Short', 'Char', 'Int', 'Long'): return f'static_cast<{SCALAR[s][0]}>(getInt(r,{i}))'
        if k in ('Float', 'Double'): return f'static_cast<{SCALAR[s][0]}>(getReal(r,{i}))'
        if k == 'String': return f'getString(r,{i})'
        if k == 'Object': return f'get{vname(VALUE_TYPES[s][0])}(r,{i})' if s in VALUE_TYPES else f'getRecord(r,{i})'
        if k == 'ArrString': return f'getStrings(r,{i})'
        if k == 'ArrObject':
            el = s[1:]
            if el in VALUE_TYPES:
                return f'get{vname(VALUE_TYPES[el][0])}s(r,{i})'
            return f'getRecords(r,{i})'
        return f'getArray<{ARRAY_PRIM[s][0]}>(r,{i})'

    def setter(f, i, m):
        k, s = f['kind'], f['sig']
        if k in ('Bool', 'Byte', 'Short', 'Char', 'Int', 'Long'): return f'setInt(*rec_,{i},{m});'
        if k in ('Float', 'Double'): return f'setReal(*rec_,{i},{m});'
        if k == 'String': return f'setString(*rec_,{i},{m});'
        if k == 'Object': return f'setValue(*rec_,{i},{m});' if s in VALUE_TYPES else f'setRecord(*rec_,{i},{m});'
        if k == 'ArrString': return f'setStrings(*rec_,{i},{m});'
        if k == 'ArrObject': return f'setValues(*rec_,{i},{m});' if s[1:] in VALUE_TYPES else f'setRecords(*rec_,{i},{m});'
        return f'setArray(*rec_,{i},{m});'

    h = ['// GENERATED by rebuild64/tools/compile_proxy_table.py from Source/catalog. Do not edit.',
         '// One x64 view struct per original proxy class. Member names are the bound (obfuscated) JNI field names;',
         '// comments give the original 32-bit proxy struct offset (evidence for identity only, not the x64 layout).',
         '#pragma once', '#include "proxy_runtime.hpp"', 'namespace df64::mw::px {']
    c = ['// GENERATED by rebuild64/tools/compile_proxy_table.py. Do not edit.', '#include "proxy_structs.gen.hpp"',
         'namespace df64::mw::px {']
    for d in descs:
        sn = f'P{d["id"]}_{ident(d["short"])}'
        d['struct'] = sn
        used = set()
        h.append(f'struct {sn} {{  // proxy {d["id"]} (0x{d["id"]:x}) {d["class"]}, root {d["root"]}' + (f', Java id {d["java_id"]}' if d['java_id'] >= 0 else ''))
        h.append(f'  static constexpr uint16_t kId={d["id"]};')
        for x in d['header']:
            m = ident(x); used.add(m)
            h.append(f'  uint64_t {m}=0;  // header GUID')
        members = []
        for i, f in enumerate(d['fields']):
            m = ident(f['name'])
            while m in used: m += '_'
            used.add(m); members.append(m)
            init = '{}' if f['kind'] not in ('Bool',) else '=false'
            cond_note = ' '.join(f['cond_text'].split()) if f['cond'] else ''
            note = (f'  // +0x{f["offset"]:x}' if f['offset'] != 0xffff else '  //') + (f' if {cond_note}' if f['cond'] else '')
            h.append(f'  {cpp_type(f)} {m}{init};{note}')
        h.append(f'  static {sn} from(const Record& in_);')
        h.append('  RecordPtr to() const;')
        h.append('};')
        c.append(f'{sn} {sn}::from(const Record& in_){{')
        c.append(f'  requireId(in_,kId);{sn} o;')
        for j, x in enumerate(d['header']):
            c.append(f'  o.{ident(x)}=in_.header[{j}];')
        for i, (f, m) in enumerate(zip(d['fields'], members)):
            c.append(f'  o.{m}={getter(f, i).replace("(r,", "(in_,")};')
        c.append('  return o;}')
        c.append(f'RecordPtr {sn}::to() const{{')
        c.append('  auto rec_=makeRecord(kId);')
        for j, x in enumerate(d['header']):
            c.append(f'  rec_->header[{j}]={ident(x)};')
        for i, (f, m) in enumerate(zip(d['fields'], members)):
            c.append('  ' + setter(f, i, m))
        c.append('  return rec_;}')
    h.append('}')
    c.append('}')
    (OUT / 'proxy_structs.gen.hpp').write_text('\n'.join(h) + '\n', encoding='utf-8')
    (OUT / 'proxy_structs.gen.cpp').write_text('\n'.join(c) + '\n', encoding='utf-8')

    rep = {'classes': len(descs), 'payload_fields': report['fields'], 'conditional_fields': report['conditional_fields'],
           'header_guid_classes': {k: report[k] for k in ('header_k0', 'header_k1', 'header_k2')},
           'verification_status': Counter(d['status'] for d in descs),
           'roots': {str(k): v for k, v in sorted(roots.items(), key=lambda kv: -kv[1])},
           'catalog_defects': defects,
           'source': ['Source/catalog/proxy_table.csv', 'Source/catalog/proxy_wire_fields.csv',
                      'Source/catalog/proxy_order_verification.csv', 'Source/catalog/class_index.csv']}
    REPORT.parent.mkdir(parents=True, exist_ok=True)
    REPORT.write_text(json.dumps(rep, indent=1), encoding='utf-8')
    print(f'proxy table: {len(descs)} classes, {report["fields"]} payload fields, {report["conditional_fields"]} conditional, '
          f'k0/1/2 = {report["header_k0"]}/{report["header_k1"]}/{report["header_k2"]}, {len(defects)} catalog notes')


if __name__ == '__main__':
    main()
