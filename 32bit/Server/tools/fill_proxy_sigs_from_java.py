"""Fill the few proxy fields whose JNI signature was passed through a variable (sig == '?') by reading the
field's declared type from the decompiled Java source of the owning class (or its superclasses).
Usage: python -I fill_proxy_sigs_from_java.py <proxy_table.csv> <java_src_root>
Rewrites the CSV in place and prints how many were filled.
"""
import csv, os, re, sys
table, src = sys.argv[1:3]
rows = list(csv.DictReader(open(table, encoding="utf-8")))
prim = {"int": "I", "boolean": "Z", "float": "F", "double": "D", "long": "J", "byte": "B", "short": "S", "char": "C"}
decl_re = re.compile(r"^\s+(?:public|protected|private)?\s*(?:static\s+)?(?:final\s+)?(?:transient\s+)?([\w.<>\[\]]+)\s+(\w+)\s*(?:=|;)", re.M)
ext_re = re.compile(r"class\s+\w+(?:<[^>]*>)?\s+extends\s+([\w.]+)")
pkg_re = re.compile(r"^package\s+([\w.]+);", re.M)
imp_re = re.compile(r"^import\s+([\w.]+);", re.M)

def java_path(fqn):
    return os.path.join(src, *fqn.split(".")) + ".java"

def type_to_sig(t, imports, pkg):
    t = t.strip()
    dims = t.count("[]"); t = t.replace("[]", "")
    t = re.sub(r"<.*>", "", t)
    if t in prim:
        core = prim[t]
    else:
        fq = imports.get(t)
        if fq is None:
            fq = t if "." in t else ((pkg + "." if pkg else "") + t)
            if t in ("String", "Object", "Class"):
                fq = "java.lang." + t
        core = "L" + fq.replace(".", "/") + ";"
    return "[" * dims + core

def find_field(fqn, name, depth=0):
    p = java_path(fqn)
    if depth > 6 or not os.path.exists(p):
        return None
    t = open(p, encoding="utf-8", errors="replace").read()
    pkg = pkg_re.search(t); pkg = pkg.group(1) if pkg else ""
    imports = {i.split(".")[-1]: i for i in imp_re.findall(t)}
    for typ, nm in decl_re.findall(t):
        if nm == name and typ not in ("return", "new", "throw", "else", "case"):
            return type_to_sig(typ, imports, pkg)
    m = ext_re.search(t)
    if m:
        base = m.group(1)
        base_fq = imports.get(base.split(".")[-1]) or (base if "." in base else ((pkg + "." if pkg else "") + base))
        return find_field(base_fq, name, depth + 1)
    return None

filled = left = 0
for r in rows:
    if "?" not in r["fields"]:
        continue
    out = []
    for f in r["fields"].split(";"):
        if f.endswith(":?"):
            name = f[:-2]
            sig = find_field(r["class"], name)
            if sig:
                out.append(name + ":" + sig + "*"); filled += 1   # * marks sig recovered from Java, not native
            else:
                out.append(f); left += 1
        else:
            out.append(f)
    r["fields"] = ";".join(out)
with open(table, "w", newline="", encoding="utf-8") as fh:
    w = csv.DictWriter(fh, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
print("filled from Java:", filled, " still unknown:", left)
