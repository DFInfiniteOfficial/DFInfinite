"""Index every decompiled Java class: package, name, proposed deobfuscated name, parent, interfaces,
message id, size, and the log tag it uses (the SF* string passed to the logger), so the obfuscated
tree can be navigated by meaning.
Usage: python -I build_class_index.py <src_root> <mapping.jsonl> <investigate.jsonl> <out.csv>
"""
import csv, json, os, re, sys
src, mapping, investigate, out = sys.argv[1:5]
names = {}
for path in (mapping, investigate):
    if not os.path.exists(path): continue
    for line in open(path, encoding="utf-8", errors="replace"):
        line = line.strip()
        if not line: continue
        try: r = json.loads(line)
        except json.JSONDecodeError: continue
        fqn = r.get("original_fqn"); prop = r.get("proposed_name")
        if fqn and prop and fqn not in names:
            names[fqn] = (prop, r.get("confidence", ""), "manual" if path == mapping else "investigate")
decl = re.compile(r"^(?:public\s+|abstract\s+|final\s+|static\s+)*(class|interface|enum)\s+(\w+)(?:<[^>]*>)?(?:\s+extends\s+([\w.,\s<>]+?))?(?:\s+implements\s+([\w.,\s<>]+?))?\s*\{", re.M)
pkg_re = re.compile(r"^package\s+([\w.]+);", re.M)
super_re = re.compile(r"super\((\d+)\)")
log_re = re.compile(r'dkh\.c\(\s*\d+\s*,\s*"([A-Za-z0-9_$]+)"')
native_re = re.compile(r"\bnative\b")
rows = []
for dp, _, fs in os.walk(src):
    for fn in fs:
        if not fn.endswith(".java"): continue
        p = os.path.join(dp, fn)
        t = open(p, encoding="utf-8", errors="replace").read()
        m = decl.search(t)
        if not m: continue
        kind, cls, ext, impl = m.groups()
        pk = pkg_re.search(t); pkg = pk.group(1) if pk else ""
        fqn = (pkg + "." if pkg else "") + cls
        ids = sorted({int(x) for x in super_re.findall(t)})
        tags = [x for x, _ in sorted(((k, v) for k, v in __import__("collections").Counter(log_re.findall(t)).items()), key=lambda kv: -kv[1])][:2]
        prop = names.get(fqn) or names.get(cls)
        rows.append({
            "fqn": fqn, "package": pkg, "class": cls, "kind": kind,
            "proposed_name": prop[0] if prop else "", "confidence": prop[1] if prop else "", "name_source": prop[2] if prop else "",
            "extends": (ext or "").strip(), "implements": (impl or "").strip(),
            "message_id": ids[0] if len(ids) == 1 else "|".join(map(str, ids)),
            "log_tag": "|".join(tags), "has_native": bool(native_re.search(t)),
            "lines": t.count("\n") + 1, "file": os.path.relpath(p, src).replace("\\", "/"),
        })
rows.sort(key=lambda r: (r["package"], r["class"]))
with open(out, "w", newline="", encoding="utf-8") as fh:
    w = csv.DictWriter(fh, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
obf = [r for r in rows if r["package"] == ""]
named = [r for r in obf if r["proposed_name"]]
tagged = [r for r in obf if r["log_tag"] and not r["proposed_name"]]
print("classes indexed:", len(rows), " obfuscated (root package):", len(obf), " of which named by mappings:", len(named), " unnamed but with a log tag:", len(tagged))
print("spenefett.*:", sum(1 for r in rows if r["package"].startswith("spenefett")), " third-party:", sum(1 for r in rows if r["package"] and not r["package"].startswith(("spenefett", "com.aventurine"))))
