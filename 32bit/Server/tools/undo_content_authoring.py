#!/usr/bin/env python3
"""Undo of the 2026-10-21 content authoring pass (one command):

    python -I 32bit\\Server\\tools\\undo_content_authoring.py [--dry-run]

Reads docs/CONTENT_AUTHORING_2026-10-21.manifest.json, restores every replaced file from its
<name>.orig-2026-10-21-authoring copy (and removes the copy), deletes every file the pass created, then
deletes the manifest.  Safe to run twice (missing pieces are reported, not fatal).  Takes effect on the
next server restart, like the pass itself.  It does not touch the earlier repair's .orig-2026-10-21 files.
"""
import json
import os
import shutil
import sys

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
MANIFEST = str(dfi.NOTES / "docs" / "CONTENT_AUTHORING_2026-10-21.manifest.json")
DRY = "--dry-run" in sys.argv


def main():
    if not os.path.exists(MANIFEST):
        print("nothing to undo: no manifest at " + MANIFEST)
        return 0
    m = json.load(open(MANIFEST, encoding="utf-8"))
    root, tag = str(dfi.legacy(m["root"])), m["tag"]   # the manifest may hold the old install path
    restored = removed = missing = 0
    for rel in m["replaced"]:
        full = os.path.join(root, rel.replace("/", os.sep))
        orig = full + "." + tag
        if not os.path.exists(orig):
            print("  missing backup, left as is: " + orig)
            missing += 1
            continue
        if not DRY:
            shutil.copy2(orig, full)
            os.remove(orig)
        restored += 1
    for rel in m["created"]:
        full = os.path.join(root, rel.replace("/", os.sep))
        if not os.path.exists(full):
            missing += 1
            continue
        if not DRY:
            os.remove(full)
        removed += 1
    if not DRY:
        os.remove(MANIFEST)
    print("%srestored %d replaced files, removed %d created files, %d already gone" %
          ("(dry run) " if DRY else "", restored, removed, missing))
    return 0


if __name__ == "__main__":
    sys.exit(main())
