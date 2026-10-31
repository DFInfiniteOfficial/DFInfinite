"""Build a catalog of Darkfall message classes from the CFR decompile.

Scans every .java file for classes that extend SFMessageBase or
SFMiddlewareMessage (directly), reads the message id passed to super(...),
lists the public fields, and attaches the proposed deobfuscated name when the
JavaDump_Deobfuscated mappings know one.

Usage: python -I build_message_catalog.py <src_root> <mapping.jsonl> <out_dir>
"""
import json, os, re, sys, csv

src_root, mapping_path, out_dir = sys.argv[1:4]
os.makedirs(out_dir, exist_ok=True)

names = {}
if os.path.exists(mapping_path):
    with open(mapping_path, encoding="utf-8", errors="replace") as fh:
        for line in fh:
            line = line.strip()
            if not line:
                continue
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue
            fqn = row.get("original_fqn") or row.get("original") or row.get("class")
            prop = row.get("proposed_name") or row.get("name")
            if fqn and prop:
                names[fqn] = (prop, row.get("confidence"))

cls_re = re.compile(r"public\s+(?:abstract\s+)?(?:final\s+)?class\s+(\w+)\s*(?:<[^>]*>)?\s*extends\s+([\w.]+)")
super_re = re.compile(r"super\((\d+)\)")
field_re = re.compile(r"^\s+(?:public|protected)\s+(?!static)(?:final\s+)?([\w.<>\[\], ]+?)\s+(\w+)\s*(?:=|;)", re.M)
pkg_re = re.compile(r"^package\s+([\w.]+);", re.M)

rows = []
bases = {"SFMessageBase", "SFMiddlewareMessage"}
for dirpath, _, files in os.walk(src_root):
    for fn in files:
        if not fn.endswith(".java"):
            continue
        path = os.path.join(dirpath, fn)
        try:
            text = open(path, encoding="utf-8", errors="replace").read()
        except OSError:
            continue
        m = cls_re.search(text)
        if not m:
            continue
        cls, base = m.group(1), m.group(2).split(".")[-1]
        if base not in bases:
            continue
        pkg = pkg_re.search(text)
        fqn = (pkg.group(1) + "." if pkg else "") + cls
        ids = sorted({int(x) for x in super_re.findall(text)})
        fields = ["%s %s" % (t.strip(), n) for t, n in field_re.findall(text)]
        prop = names.get(fqn) or names.get(cls)
        rows.append({
            "message_id": ids[0] if len(ids) == 1 else ("|".join(map(str, ids)) if ids else ""),
            "class": fqn,
            "base": base,
            "proposed_name": prop[0] if prop else "",
            "confidence": prop[1] if prop else "",
            "field_count": len(fields),
            "fields": "; ".join(fields)[:1500],
            "file": os.path.relpath(path, src_root).replace("\\", "/"),
        })

def sort_key(r):
    mid = r["message_id"]
    try:
        return (0, int(mid))
    except ValueError:
        return (1, str(mid))
rows.sort(key=sort_key)

with open(os.path.join(out_dir, "message_catalog.csv"), "w", newline="", encoding="utf-8") as fh:
    w = csv.DictWriter(fh, fieldnames=list(rows[0].keys()))
    w.writeheader(); w.writerows(rows)
with open(os.path.join(out_dir, "message_catalog.json"), "w", encoding="utf-8") as fh:
    json.dump(rows, fh, indent=1)

with_id = [r for r in rows if r["message_id"] != ""]
named = [r for r in rows if r["proposed_name"]]
mw = [r for r in rows if r["base"] == "SFMiddlewareMessage"]
print("message classes:", len(rows))
print("  with a numeric id:", len(with_id))
print("  SFMiddlewareMessage (native boundary):", len(mw))
print("  with a deobfuscated name:", len(named))
ids = [r["message_id"] for r in with_id if "|" not in str(r["message_id"])]
print("  id range:", min(map(int, ids)), "-", max(map(int, ids)))
dups = {}
for r in with_id:
    dups.setdefault(r["message_id"], []).append(r["class"])
print("  ids shared by >1 class:", sum(1 for v in dups.values() if len(v) > 1))
