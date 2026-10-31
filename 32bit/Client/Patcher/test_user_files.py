r"""[settings 2026-10-23] The patcher never ships, replaces, deletes or prunes a player's settings file
(patchlib.USER_FILES; Source/notes/settings_persistence.md).
    python -I 32bit\Client\Patcher\test_user_files.py
A tiny install root -> build_manifest -> patch_client (update with --prune, a repair after damage, a manifest that lists a
settings file) against a target folder holding settings files; they must come through byte for byte."""
import json
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import patchlib as pl  # noqa: E402

fails = []


def check(ok, what):
    print(("  ok    " if ok else "  FAIL  ") + what)
    if not ok:
        fails.append(what)


def put(root, rel, data):
    p = os.path.join(root, *rel.split("/"))
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "wb") as f:
        f.write(data)


def get(root, rel):
    p = os.path.join(root, *rel.split("/"))
    if not os.path.isfile(p):
        return None
    with open(p, "rb") as f:
        return f.read()


def run(*args):
    r = subprocess.run([sys.executable, "-I"] + list(args), capture_output=True, text=True)
    return r.returncode, r.stdout + r.stderr


def main():
    tmp = tempfile.mkdtemp(prefix="dfi_userfiles_")
    try:
        src, pr, tgt = os.path.join(tmp, "src"), os.path.join(tmp, "patchroot"), os.path.join(tmp, "target")
        game = {"Build/All/Bin/client.dll": b"dll v2" * 100, "Build/All/test1048.jar": b"jar v2" * 100,
                "data/dev/dfdata/xml-files/client/skill/s_dwarven persistence.xml": b"<skill/>"}
        for rel, d in game.items():
            put(src, rel, d)
        # the build machine has settings files inside the include roots: they must not be shipped
        put(src, "Build/All/Bin/gui_persistence.xml", b"<builder's own layout/>")
        put(src, "Build/All/Bin/input_persistence.xml.bak", b"<x/>")
        rc, out = run(os.path.join(HERE, "build_manifest.py"), "--root", src, "--include", "Build/All", "--include",
                      "data/dev/dfdata", "--version", "t-2", "--out", os.path.join(pr, "manifest.json"), "--quiet")
        check(rc == 0, "build_manifest ran (%s)" % out.strip()[-200:])
        m = pl.load_manifest_file(os.path.join(pr, "manifest.json"))
        check(sorted(m["files"]) == sorted(game), "the manifest ships the game files only, no settings file")
        for rel in game:
            put(os.path.join(pr, "files"), rel, game[rel])

        # the player's install: an old version plus settings files under the manifest roots
        put(tgt, "Build/All/Bin/client.dll", b"dll v1")
        put(tgt, "Build/All/test1048.jar", b"jar v2" * 100)
        mine = {"Build/All/Bin/gui_persistence.xml": b"<GuiPersistence><Bars Value='3'/></GuiPersistence>",
                "Build/All/Bin/gui_manager_persistence.xml.bak": b"<GuiManagerPersistence/>",
                "Build/All/Bin/gui_persistence_backup.xml": b"<GuiPersistence/>",
                "data/dev/dfdata/dfadmin_prefs.txt": b"pin\tx\n"}
        for rel, d in mine.items():
            put(tgt, rel, d)
        put(tgt, "Build/All/Bin/stray.tmp", b"a real stray file")
        pc = os.path.join(HERE, "patch_client.py")
        rc, out = run(pc, os.path.join(pr, "manifest.json"), "--target", tgt, "--prune")
        check(rc == 0, "update with --prune (rc %d)" % rc)
        check(all(get(tgt, r) == d for r, d in mine.items()), "every settings file is untouched after the update")
        check(get(tgt, "Build/All/Bin/stray.tmp") is None, "a real stray file is still pruned (into the backup)")
        check("persistence" not in "".join(l for l in out.splitlines() if "extra" in l or "prune" in l),
              "settings files are not even listed as extras")

        # repair after damage
        put(tgt, "Build/All/test1048.jar", b"damaged")
        rc, out = run(pc, os.path.join(pr, "manifest.json"), "--target", tgt, "--prune")
        check(rc == 0 and get(tgt, "Build/All/test1048.jar") == game["Build/All/test1048.jar"], "repair restores the jar")
        check(all(get(tgt, r) == d for r, d in mine.items()), "settings files untouched by the repair")

        # a (bad or hostile) manifest that lists a settings file
        m2 = json.load(open(os.path.join(pr, "manifest.json"), encoding="utf-8"))
        ent = dict(m2["files"]["Build/All/Bin/client.dll"])
        m2["files"]["Build/All/Bin/gui_persistence.xml"] = ent
        m2["file_count"] += 1
        json.dump(m2, open(os.path.join(pr, "manifest_bad.json"), "w", encoding="utf-8"))
        put(os.path.join(pr, "files"), "Build/All/Bin/gui_persistence.xml", game["Build/All/Bin/client.dll"])
        rc, out = run(pc, os.path.join(pr, "manifest_bad.json"), "--target", tgt)
        check("player settings file; ignored" in out, "the manifest entry is refused with a warning")
        check(get(tgt, "Build/All/Bin/gui_persistence.xml") == mine["Build/All/Bin/gui_persistence.xml"],
              "the player's gui_persistence.xml was not replaced")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    print("ALL PASSED" if not fails else "%d FAILED" % len(fails))
    return 1 if fails else 0


if __name__ == "__main__":
    sys.exit(main())
