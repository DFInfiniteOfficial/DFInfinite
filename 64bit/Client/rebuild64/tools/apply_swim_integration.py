"""Apply main-only swim check copies after a successful, hash-bound compile check.

No writes to swim_dev, misc_dev, particles_dev, legacy sources or assets.
Backups and an application journal remain under reports/overnight/swim_integration.
"""
import hashlib
import json
from pathlib import Path

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = dfi.REBUILD64
OWN = ROOT / "reports/overnight/swim_integration"
FILES = ["CMakeLists.txt", "native/physics_sim.hpp", "native/middleware/mw_physics.cpp",
         "native/middleware/mw_physics.hpp", "native/middleware/mw_engine.cpp", "native/middleware/mw_combat.cpp"]


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    manifest = json.loads((OWN / "manifest.json").read_text(encoding="utf-8-sig"))
    receipt = json.loads((OWN / "compile_receipt.json").read_text(encoding="utf-8-sig"))
    if receipt["exit"] != 0 or receipt["manifest_sha256"] != sha(OWN / "manifest.json"):
        raise RuntimeError("Compile receipt does not match check manifest")
    for name, expected in receipt["products"].items():
        path = (OWN / name).resolve()
        if OWN not in path.parents or sha(path) != expected:
            raise RuntimeError("Compiled check artifact changed: " + name)
    for name, expected in manifest["source_sha256"].items():
        path = (ROOT / name).resolve()
        if ROOT not in path.parents or sha(path) != expected:
            raise RuntimeError("Input changed since compilation: " + name)
    patches = {name.replace("\\", "/"): digest for name, digest in manifest["patched_sha256"].items()}
    if set(patches) != set(FILES):
        raise RuntimeError("Unexpected set of main integration files")
    content = {}
    for name in FILES:
        source = OWN / "icheck" / name
        if sha(source) != patches[name]:
            raise RuntimeError("Check copy changed since compilation: " + name)
        content[name] = source.read_bytes()
    if b"controllerStep" in (ROOT / "native/physics_sim.hpp").read_bytes():
        raise RuntimeError("Physics extension already integrated")
    # Every check passes before the first main source mutation.
    for name in FILES:
        backup = OWN / "before_main" / name
        backup.parent.mkdir(parents=True, exist_ok=True)
        if backup.exists():
            raise RuntimeError("Prior backup/application exists: " + name)
        backup.write_bytes((ROOT / name).read_bytes())
    journal = {"mode": "apply", "compiled_manifest_sha256": receipt["manifest_sha256"], "applied": {}}
    for name in FILES:
        (ROOT / name).write_bytes(content[name])
        journal["applied"][name] = sha(ROOT / name)
        (OWN / "applied.json").write_text(json.dumps(journal, indent=2) + "\n")
    print("Applied six verified main files; isolated layer sources unchanged.")


if __name__ == "__main__":
    main()
