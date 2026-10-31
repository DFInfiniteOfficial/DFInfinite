"""Recover SFMiddleware request type IDs from the copied Ghidra decompilation (read-only evidence).

Evidence sources (all under Research\\NativeDumps\\native\\sfmiddleware, decompiled from the
UNPATCHED sfmiddleware.dll, see SYNC_FROM_MAIN_2026-10-23.md):
  1. Constructors: a function that stores `*(short*)(obj+0x22) = ID` and then a named
     `Class::vftable` into the object. Gives ID -> class name (when Ghidra kept the RTTI name).
  2. Factory registrations: functions that allocate SIZE bytes, call FUN_00a8b670(ID, obj, ...)
     and then call a constructor. Gives ID -> allocation size -> constructor.
  3. The object-request dispatcher FUN_012ffc30 (switch on the ushort at request+0x22). Gives
     ID -> handler function.

The tool asserts that every identification it reports comes from at least one explicit source and
that constructor and factory evidence never disagree. It writes a JSON report. It does not decide
wire semantics; it only names the in-process request classes.
"""
import json
import os
import re
import sys

import pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
MW = str(dfi.NATIVE_DUMPS / "native" / "sfmiddleware")
OUT = os.path.join(ROOT, "rebuild64", "reports", "object_request_types.json")

HEADER = re.compile(r"^// ([0-9a-f]{8}) ")
TYPE_STORE = re.compile(r"\+ 0x22\) = (0x[0-9a-f]+);")
VFTABLE = re.compile(r"= (?:&)?([A-Za-z_][A-Za-z_0-9:]*)::vftable;")
PTR_VFTABLE = re.compile(r"^\s*\*(?:\(undefined4 \*\))?\w+ = &?(PTR_\w+);")
REGISTER = re.compile(r"FUN_00a8b670\((?:\w+,)?(0x[0-9a-f]+),")
ALLOC = re.compile(r"FUN_00a89690\((0x[0-9a-f]+)\)")
CALL = re.compile(r"FUN_([0-9a-f]{8})\(")
CASE = re.compile(r"case (0x[0-9a-f]+):")


def functions(path):
    cur, lines = None, []
    with open(path, encoding="utf-8", errors="replace") as f:
        for line in f:
            m = HEADER.match(line)
            if m:
                if cur:
                    yield cur, lines
                cur, lines = m.group(1), []
            elif cur:
                lines.append(line)
    if cur:
        yield cur, lines


def main():
    ctors = {}       # addr -> {"id":..., "class":..., "vftable_ptr":...}
    registrations = []
    inline = {}  # id -> {(class, function)} from inline construction anywhere
    for addr, lines in functions(os.path.join(MW, "all_functions.c")):
        body = "".join(lines)
        if len(lines) < 80:
            stores = TYPE_STORE.findall(body)
            if len(stores) == 1:
                cls = VFTABLE.search(body)
                ptr = None
                if not cls:
                    for ln in lines:
                        pm = PTR_VFTABLE.match(ln)
                        if pm:
                            ptr = pm.group(1)
                            break
                ctors[addr] = {"id": int(stores[0], 16), "class": cls.group(1) if cls else None, "vftable_ptr": ptr}
        for i, ln in enumerate(lines):
            m = TYPE_STORE.search(ln)
            if m:
                for ln2 in lines[i + 1:i + 5]:
                    v = VFTABLE.search(ln2)
                    if v:
                        inline.setdefault(int(m.group(1), 16), set()).add((v.group(1), addr))
                        break
        if "FUN_00a8b670" in body and len(lines) < 60:
            reg = REGISTER.search(body)
            alloc = ALLOC.search(body)
            if reg:
                calls = [c for c in CALL.findall(body.split("FUN_00a8b670", 1)[1])]
                registrations.append({"function": addr, "id": int(reg.group(1), 16),
                                      "size": int(alloc.group(1), 16) if alloc else None, "calls": calls})
    for r in registrations:
        r["constructor"] = next((c for c in r["calls"] if c in ctors), None)
        del r["calls"]

    # Dispatcher cases -> handler call that follows the case label.
    disp = open(os.path.join(MW, "functions", "012ffc30_FUN_012ffc30.c"), encoding="utf-8").read().splitlines()
    # The "!=" branch form means the handler follows only for the *other* id; resolve the ones
    # with explicit evidence from the decompiled control flow (verified by reading 012ffc30):
    explicit = {0x172: "01304830", 0x79: "01300c30", 0x7a: "01300200", 0x7b: "01300640", 0x7c: "013009b0",
                0x7e: "013008f0", 0x80: "01301810", 0x81: "013020b0", 0x233: "01304aa0", 0x1d5: "01304990",
                0x1d6: "013de9d0", 0x455: "013052c0", 0x476: "01305300", 0x583: "01305500", 0x634: "01302740",
                0x638: "013de810", 0x6bb: "01303510", 0x6e1: "013032a0", 0x6f3: "01302e80"}

    by_id = {}
    for addr, c in ctors.items():
        by_id.setdefault(c["id"], {"constructors": [], "classes": set(), "registrations": []})
        by_id[c["id"]]["constructors"].append(addr)
        if c["class"]:
            by_id[c["id"]]["classes"].add(c["class"])
    for tid, pairs in inline.items():
        e = by_id.setdefault(tid, {"constructors": [], "classes": set(), "registrations": []})
        for cls, fn in pairs:
            e["classes"].add(cls)
            e.setdefault("inline_constructions", []).append(fn)
    conflicts = []
    for r in registrations:
        e = by_id.setdefault(r["id"], {"constructors": [], "classes": set(), "registrations": []})
        e["registrations"].append({"function": r["function"], "size": r["size"], "constructor": r["constructor"]})
        if r["constructor"] and ctors[r["constructor"]]["id"] != r["id"]:
            conflicts.append(r)
    dispatch = []
    for tid, h in sorted(explicit.items()):
        e = by_id.get(tid, {"classes": set(), "constructors": [], "registrations": []})
        dispatch.append({"id": tid, "id_hex": hex(tid), "handler": h,
                         "classes": sorted(e["classes"]), "constructors": e["constructors"],
                         "registrations": e["registrations"], "inline_constructions": sorted(set(e.get("inline_constructions", [])))})
    report = {
        "evidence": "Source/native/sfmiddleware (Ghidra decompilation of unpatched sfmiddleware.dll)",
        "constructor_count": len(ctors),
        "registration_count": len(registrations),
        "conflicts": conflicts,
        "object_request_dispatch_012ffc30": dispatch,
        "all_named_ids": sorted(({"id_hex": hex(k), "classes": sorted(v["classes"])} for k, v in by_id.items() if v["classes"]),
                                key=lambda x: int(x["id_hex"], 16)),
    }
    # Assertions on the findings this rebuild relies on.
    named = {d["id"]: d["classes"] for d in dispatch}
    disp_text = "\n".join(disp)
    checks = {
        "0x1d6 is SFObjectSpawnRequest": named.get(0x1d6) == ["SFObjectSpawnRequest"],
        "0x7a is SFObjectMovementRequest": named.get(0x7a) == ["SFObjectMovementRequest"],
        "0x7e is SFObjectRemoveRequest": named.get(0x7e) == ["SFObjectRemoveRequest"],
        "0x476 is SFObjectPingRequest": named.get(0x476) == ["SFObjectPingRequest"],
        "no conflicts for dispatched ids": not [c for c in conflicts if c["id"] in explicit],
        "each dispatched id has at most one class": all(len(v) <= 1 for v in named.values()),
        "every handler is called in 012ffc30": all(("FUN_" + h + "(") in disp_text for h in explicit.values()),
        "every case id appears in 012ffc30": all(hex(t) in disp_text for t in explicit),
        "spawn factory allocates 0x98": any(r["size"] == 0x98 and r["constructor"] == "00fa3380" for r in by_id.get(0x1d6, {}).get("registrations", [])),
    }
    # Resource-request side: ResourceAssembleSpawnRequest (render resource request id 0xae).
    def fn_text(addr):
        name = [n for n in os.listdir(os.path.join(MW, "functions")) if n.startswith(addr + "_")][0]
        return open(os.path.join(MW, "functions", name), encoding="utf-8", errors="replace").read()
    rr = fn_text("01234590")
    reg_ae = fn_text("010641a0")
    ctor_ae = fn_text("0105bd20")
    refl_ae = fn_text("01063680")
    fields = ["RequestingObjectGUID", "AssignGUID", "MeshVersion", "ObjectType", "OwnerGUID", "Preload",
              "ResourceAssembleSpawnRequestActionType", "ResourceAssembleSpawnRequestType", "ShaderVersion",
              "SpawnRequest", "XMLFilename", "ObjectGUID"]
    checks.update({
        "0xae registered with size 0x128 and ctor 0105bd20": "FUN_00a8b670(0xae," in reg_ae and "0x128" in reg_ae and "FUN_0105bd20(" in reg_ae,
        "0xae ctor embeds SFObjectSpawnRequest (FUN_00fa3380)": "FUN_00fa3380(param_1 + 0x1a)" in ctor_ae,
        "RenderResourceRequest dispatcher 01234590 routes 0xae to 01234a10": re.search(r"case 0xae:\s*\n\s*FUN_01234a10\(", rr) is not None and "Unknown RenderResourceRequest!" in rr,
        "01234a10 builds SFObjectSpawnRequest for type 0x10 and 0x20": fn_text("01234a10").count("FUN_00fa3380(") == 2 and "== 0x10" in fn_text("01234a10") and "== 0x20" in fn_text("01234a10"),
        "ResourceAssembleSpawnRequest reflection names all fields": all('"%s"' % f in refl_ae for f in fields),
        "spawn handler replies with type 0x229": "0x229" in fn_text("013de9d0"),
    })
    report["resource_assemble_spawn_request"] = {
        "render_resource_request_id": "0xae", "size": "0x128", "factory": "010641a0", "constructor": "0105bd20",
        "reflection": "01063680", "reflected_fields_in_order": fields,
        "dispatcher": "01234590 (RenderResourceRequest switch)", "handler": "01234a10 (Resource/SFResourceManager.cpp)",
        "nested": "SFObjectSpawnRequest 0x1d6 -> object request dispatcher 012ffc30 -> 013de9d0 (spawn placement, reply 0x229)",
    }
    report["checks"] = checks
    report["passed"] = all(checks.values())
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(report, f, indent=1, default=sorted)
    for d in dispatch:
        print(d["id_hex"], d["handler"], ",".join(d["classes"]) or "(unnamed)", [r["size"] for r in d["registrations"]])
    print("checks", checks)
    print("PASS" if report["passed"] else "FAIL")
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    sys.exit(main())
