"""Extract the native proxy registry from the Ghidra export of sfmiddleware.dll.

Each per-class proxy init function (Source/notes/native_boundary_and_wire.md 2.1) looks like:
    FUN_00a345c0("spenefett/gamelogic/message/SFMessageBase",0x29);   // std::string ctor (literal
    FUN_00a345c0(&DAT_015d3ea8,3);                                      //  ... or raw data address)
    DAT_x = FUN_00ab4120(local_34);                                     // FindClass via loader
    DAT_y = (**(code **)(*env + 0x84))(env, cls, "<init>", &DAT_sig);  // GetMethodID
    DAT_z = (**(code **)(*env + 0x178))(env, cls, &DAT_name, "Lspenefett/util/SFGUID;"); // GetFieldID
    _DAT_0198eb30 = FUN_00b89220;  _DAT_0198eb34 = &LAB_010df650;      // factory table create/destroy
    puVar1 = (undefined4 *)FUN_00ab4fd0();  *puVar1 = 0x188;           // class -> proxy id
Short names ("gO", "I") are raw DAT_ addresses: they are read from the DLL bytes via the PE section table.

Usage: python -I build_proxy_table.py <export_dir> <dll_path> <catalog_csv> <out_dir>
"""
import csv, json, os, re, struct, sys
export, dll_path, catalog_path, out_dir = sys.argv[1:5]
os.makedirs(out_dir, exist_ok=True)

# ---- PE section mapping so DAT_<va> can be read from the file ----
dll = open(dll_path, "rb").read()
pe_off = struct.unpack_from("<I", dll, 0x3c)[0]
nsec = struct.unpack_from("<H", dll, pe_off + 6)[0]
opt_size = struct.unpack_from("<H", dll, pe_off + 20)[0]
image_base = struct.unpack_from("<I", dll, pe_off + 24 + 28)[0]
sec_off = pe_off + 24 + opt_size
sections = []
for i in range(nsec):
    o = sec_off + i * 40
    vsize, va, rawsize, rawptr = struct.unpack_from("<IIII", dll, o + 8)
    sections.append((va, max(vsize, rawsize), rawptr))

def read_cstring(va):
    rva = va - image_base
    for s_va, s_size, s_raw in sections:
        if s_va <= rva < s_va + s_size:
            off = s_raw + (rva - s_va)
            end = dll.find(b"\x00", off, off + 512)
            if end == -1:
                return None
            try:
                return dll[off:end].decode("utf-8")
            except UnicodeDecodeError:
                return dll[off:end].decode("latin-1")
    return None

strings = {}
with open(os.path.join(export, "strings.csv"), encoding="utf-8", errors="replace") as fh:
    for r in csv.DictReader(fh):
        strings[r["address"].lower()] = r["value"]

def resolve(tok):
    tok = tok.strip()
    if tok.startswith("(char *)"):
        tok = tok[len("(char *)"):].strip()
    if tok.startswith('"') and tok.endswith('"'):
        return tok[1:-1].encode("utf-8").decode("unicode_escape", errors="replace")
    m = re.search(r"([0-9a-fA-F]{8})$", tok)
    if m:
        va = int(m.group(1), 16)
        s = read_cstring(va)
        if s is not None:
            return s
        return strings.get(m.group(1).lower(), tok)
    return tok

ARG = r'("(?:[^"\\]|\\.)*"|\(char \*\)&?[A-Za-z_]*DAT_[0-9a-fA-F]{8}|&?s_[A-Za-z0-9_$]*_[0-9a-fA-F]{8}|&?[A-Za-z_]*DAT_[0-9a-fA-F]{8})'
arg_token = re.compile(ARG)
class_ctor = re.compile(r'FUN_00a345c0\(\s*' + ARG + r'\s*,\s*(?:0x[0-9a-fA-F]+|\d+)\s*\)')
proxy_id_a = re.compile(r'FUN_00ab4fd0\(\)\s*;\s*\*\s*\w+\s*=\s*(0x[0-9a-fA-F]+|\d+)\s*;')
proxy_id_b = re.compile(r'\*\s*\([^)]*\)\s*FUN_00ab4fd0\(\)\s*=\s*(0x[0-9a-fA-F]+|\d+)\s*;')
jni_open = re.compile(r'\+\s*(0x84|0x178|0x240)\)\)\s*\(')
table_store = re.compile(r'_?DAT_(0198[0-9a-fA-F]{4})\s*=\s*(&?(?:FUN|LAB)_[0-9a-fA-F]{8}|&?[A-Za-z_]\w*)\s*;')
header = re.compile(r'^// (0[0-9a-f]{7}) (.*?) \((\d+) bytes\)$', re.M)

def scan_args(s, start):
    """Text between the '(' just before start and its balanced ')', honouring string quotes."""
    depth, i, in_str = 1, start, False
    while i < len(s):
        ch = s[i]
        if in_str:
            if ch == "\\":
                i += 1
            elif ch == '"':
                in_str = False
        elif ch == '"':
            in_str = True
        elif ch == '(':
            depth += 1
        elif ch == ')':
            depth -= 1
            if depth == 0:
                return s[start:i]
        i += 1
    return s[start:]

def split_args(s):
    out, depth, cur, in_str = [], 0, [], False
    for ch in s:
        if in_str:
            cur.append(ch)
            if ch == '"':
                in_str = False
            continue
        if ch == '"':
            in_str = True
        elif ch == '(':
            depth += 1
        elif ch == ')':
            depth -= 1
        if ch == ',' and depth == 0:
            out.append("".join(cur)); cur = []
        else:
            cur.append(ch)
    out.append("".join(cur))
    return [a.strip() for a in out]

text = open(os.path.join(export, "all_functions.c"), encoding="utf-8", errors="replace").read()
heads = list(header.finditer(text))
rows = []; seen_ids = {}
for i, h in enumerate(heads):
    body = text[h.end(): heads[i + 1].start() if i + 1 < len(heads) else len(text)]
    if "FUN_00ab4120(" not in body or "FUN_00ab4fd0(" not in body:
        continue
    cm = class_ctor.search(body)
    pm = proxy_id_a.search(body) or proxy_id_b.search(body)
    if not cm or not pm:
        continue
    cls = resolve(cm.group(1)).replace("/", ".")
    pid = int(pm.group(1), 0)
    methods, fields, static_fields = [], [], []
    for jm in jni_open.finditer(body):
        args = split_args(scan_args(body, jm.end()))
        # JNI GetFieldID/GetMethodID(env, cls, name, sig): name and sig are args 3 and 4 when present
        if len(args) >= 4:
            name = resolve(args[2]) if arg_token.fullmatch(args[2]) else "?" + args[2]
            sig = resolve(args[3]) if arg_token.fullmatch(args[3]) else "?"
            pair = name + ":" + sig
        else:
            strs = [resolve(a) for a in args if arg_token.fullmatch(a)]
            if len(strs) < 2:
                continue
            pair = strs[-2] + ":" + strs[-1]
        {"0x84": methods, "0x178": fields, "0x240": static_fields}[jm.group(1)].append(pair)
    create = destroy = ""; table_ids = set()
    for tm in table_store.finditer(body):
        addr = int(tm.group(1), 16)
        off = addr - 0x0198def0
        if 0 <= off < 0x800 * 8:
            table_ids.add(off // 8)
            if off % 8 == 0:
                create = tm.group(2).lstrip("&")
            else:
                destroy = tm.group(2).lstrip("&")
    seen_ids.setdefault(pid, []).append(cls)
    rows.append({
        "proxy_id": pid, "class": cls, "init_function": h.group(1),
        "fields": ";".join(fields), "field_count": len(fields),
        "static_fields": ";".join(static_fields),
        "methods": ";".join(m for m in methods if not m.startswith("<init>")),
        "create_fn": create, "destroy_fn": destroy,
        "table_id_check": "|".join(str(t) for t in sorted(table_ids)) if table_ids else "",
        "table_id_matches": ("yes" if table_ids == {pid} else ("no" if table_ids else "n/a")),
    })

java_ids = {}
with open(catalog_path, encoding="utf-8") as fh:
    for r in csv.DictReader(fh):
        java_ids[r["class"]] = r["message_id"]
for r in rows:
    r["java_message_id"] = java_ids.get(r["class"], "")
rows.sort(key=lambda r: r["proxy_id"])
cols = ["proxy_id", "class", "java_message_id", "field_count", "fields", "static_fields", "methods",
        "create_fn", "destroy_fn", "init_function", "table_id_check", "table_id_matches"]
with open(os.path.join(out_dir, "proxy_table.csv"), "w", newline="", encoding="utf-8") as fh:
    w = csv.DictWriter(fh, fieldnames=cols, extrasaction="ignore"); w.writeheader(); w.writerows(rows)
with open(os.path.join(out_dir, "proxy_table.json"), "w", encoding="utf-8") as fh:
    json.dump(rows, fh, indent=1)
if not rows:
    print("NO ROWS - patterns did not match"); sys.exit(1)
dups = {k: v for k, v in seen_ids.items() if len(v) > 1}
print("proxy classes:", len(rows), " distinct ids:", len(seen_ids), " id range:", min(seen_ids), "-", max(seen_ids))
print("with java message id:", sum(1 for r in rows if r["java_message_id"]), " with >=1 field:", sum(1 for r in rows if r["field_count"]), " total fields:", sum(r["field_count"] for r in rows))
print("factory table check: yes", sum(1 for r in rows if r["table_id_matches"] == "yes"), " no", sum(1 for r in rows if r["table_id_matches"] == "no"), " n/a", sum(1 for r in rows if r["table_id_matches"] == "n/a"))
print("duplicate ids:", len(dups), list(dups.items())[:3])
unresolved = sum(1 for r in rows for f in r["fields"].split(";") if f and ("DAT_" in f or f.split(":")[0].startswith("s_")))
print("unresolved field tokens:", unresolved)
for want in ("cmq", "fjo", "spenefett.gamelogic.message.SFMessageBase", "cld", "spenefett.util.SFGUID"):
    for r in rows:
        if r["class"] == want:
            print("  ", r["proxy_id"], r["class"], "java", r["java_message_id"], "fields", r["fields"][:160], "create", r["create_fn"]); break
