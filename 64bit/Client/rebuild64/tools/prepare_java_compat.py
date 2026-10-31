"""Patch only the two original module-removal iteration sites; never edit the JAR."""
from pathlib import Path
from zipfile import ZipFile
import hashlib
import json
import struct

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT = dfi.REBUILD64
ORIGINAL = "4c78b7111faed8e9707e1c039c398c39159dd8b21bcef1302449e8b148baa502"


def u2(data, at):
    return struct.unpack_from(">H", data, at)[0]


def u4(data, at):
    return struct.unpack_from(">I", data, at)[0]


def inspect(data):
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise ValueError("not a Java class")
    cp, at, index = {}, 10, 1
    while index < u2(data, 8):
        tag = data[at]
        at += 1
        if tag == 1:
            length = u2(data, at)
            cp[index] = data[at + 2:at + 2 + length].decode("utf-8")
            at += 2 + length
        elif tag in (3, 4, 9, 10, 11, 12, 18):
            at += 4
        elif tag in (5, 6):
            at += 8
            index += 1
        elif tag in (7, 8, 16):
            at += 2
        elif tag == 15:
            at += 3
        else:
            raise ValueError(f"unexpected constant-pool tag {tag}")
        index += 1
    cp_end = at
    at += 6
    interfaces = u2(data, at)
    at += 2 + 2 * interfaces
    methods = {}
    for kind in ("fields", "methods"):
        count = u2(data, at)
        at += 2
        for _ in range(count):
            name, descriptor, attributes = u2(data, at + 2), u2(data, at + 4), u2(data, at + 6)
            at += 8
            for _ in range(attributes):
                attribute_name, length = u2(data, at), u4(data, at + 2)
                body = at + 6
                if kind == "methods" and cp[attribute_name] == "Code":
                    code_at, code_length = body + 8, u4(data, body + 4)
                    methods[(cp[name], cp[descriptor])] = (code_at, data[code_at:code_at + code_length])
                at = body + length
    return cp_end, methods


def patch(original):
    if hashlib.sha256(original).hexdigest() != ORIGINAL:
        raise ValueError("original jtq.class changed; re-audit before patching")
    cp_end, methods = inspect(original)
    count = u2(original, 8)
    owner = b"df64/ModuleShutdownSnapshot"
    name = b"values"
    descriptor = b"(Ljava/util/Map;)Ljava/util/Collection;"
    utf = lambda value: b"\x01" + struct.pack(">H", len(value)) + value
    extra = (utf(owner) + b"\x07" + struct.pack(">H", count)
             + utf(name) + utf(descriptor)
             + b"\x0c" + struct.pack(">HH", count + 2, count + 3)
             + b"\x0a" + struct.pack(">HH", count + 1, count + 4))
    replacement = b"\xb8" + struct.pack(">H", count + 5) + b"\x00\x00"
    modified = bytearray(original)
    sites = [("cleanUp", "()V", 4), ("bUA", "()Z", 258)]
    for method, signature, pc in sites:
        offset, code = methods[(method, signature)]
        if code[pc:pc + 5] != b"\xb9\x00\x70\x01\x00":
            raise ValueError(f"original Map.values instruction changed: {method}+{pc}")
        modified[offset + pc:offset + pc + 5] = replacement
    output = bytes(modified[:8]) + struct.pack(">H", count + 6) + bytes(modified[10:cp_end]) + extra + bytes(modified[cp_end:])
    _, patched_methods = inspect(output)
    for key, (_, code) in methods.items():
        expected = bytearray(code)
        for method, signature, pc in sites:
            if key == (method, signature):
                expected[pc:pc + 5] = replacement
        if patched_methods[key][1] != expected:
            raise ValueError(f"unintended method change: {key}")
    # Removing only the appended constants and restoring the two instructions
    # must reconstruct every byte of the input, including all debug attributes.
    restored = bytearray(output[:8] + original[8:10] + output[10:cp_end] + output[cp_end + len(extra):])
    for method, signature, pc in sites:
        at = methods[(method, signature)][0] + pc
        restored[at:at + 5] = b"\xb9\x00\x70\x01\x00"
    if restored != original:
        raise ValueError("non-instruction/debug metadata changed")
    return output, sites


def main():
    with ZipFile(PORT.parent / "Build/All/test1048.jar") as jar:
        original = jar.read("jtq.class")
    output, sites = patch(original)
    target = PORT / "out/java_compat/jtq.class"
    target.parent.mkdir(parents=True, exist_ok=True)
    if not target.exists() or target.read_bytes() != output:
        target.write_bytes(output)
    report = PORT / "reports/module_shutdown_patch.json"
    report.write_text(json.dumps({"original_sha256": ORIGINAL, "patched_sha256": hashlib.sha256(output).hexdigest(),
                                 "sites": sites, "other_method_code_and_debug_attributes_unchanged": True}, indent=2) + "\n")
    print("Original module shutdown: two snapshot call sites prepared; every other original class byte preserved")


if __name__ == "__main__":
    main()
