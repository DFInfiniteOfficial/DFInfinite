"""Worldbuilder sandbox: a copy of the editable parts of data\\dev\\dfdata that the worldbuilder writes into.

The worldbuilder (Source\\RunWorldbuilder.bat) runs with SFBASE = data\\wb, so the native data root is
%SFBASE%\\Data\\Dev\\ and everything it saves lands in data\\wb\\Data\\Dev\\dfdata; the live server / client keep
reading the originals in data\\dev\\dfdata.

  python -I wb_sandbox.py create            copy level, xml-files, xml, worldbuilder, pathgraphs; junction the rest
  python -I wb_sandbox.py status            list files that are new or changed in the sandbox copies
  python -I wb_sandbox.py publish [--yes] [REL ...]
                                            copy changed files (or only REL paths, relative to dfdata) back into
                                            data\\dev\\dfdata; an existing original is kept as <file>.orig-<stamp>.
                                            Without --yes it only prints what it would do. A published level\\*.lvl
                                            also prints the restarts / navmesh steps it needs.
  python -I wb_sandbox.py build <tile> [--dry]
                                            rebuild level\\<tile>.lvl in the sandbox from the edited tile XML by
                                            patching the live level in place (wb_lvlpatch.py: moved / rotated / added
                                            mesh objects; unresolved records kept verbatim); report in data\\wb\\build_reports
Junctioned folders (mesh, texture, collision, audio, ...) are NOT copies: worldbuilder tools that write meshes or
collision files (Processing > Mesh Preprocess Steps, Convert Meshes, Collision PreProcess) write the originals.
See Source\\notes\\worldbuilder.md.
"""
import os
import shutil
import subprocess
import sys
import time

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
INSTALL = str(dfi.GAME32)   # game install root (data)
SH = str(dfi.DFHOST)        # the server host (old Source\server_host)
TOOLS = str(dfi.SERVER_TOOLS32)
ORIG = os.path.join(INSTALL, r"data\dev\dfdata")
SANDBOX = os.path.join(INSTALL, r"data\wb\Data\Dev\dfdata")
COPY_DIRS = ["level", "xml-files", "xml", "worldbuilder", "pathgraphs"]
SKIP = {"dfdata.7z"}  # 4 GB archive, not read by anything


def walk(base):
    for dp, dn, fn in os.walk(base):
        for f in fn:
            p = os.path.join(dp, f)
            yield os.path.relpath(p, base)


def create():
    if os.path.exists(SANDBOX):
        sys.exit("sandbox exists: " + SANDBOX + " (delete it by hand to recreate)")
    os.makedirs(SANDBOX)
    for name in sorted(os.listdir(ORIG)):
        src = os.path.join(ORIG, name)
        dst = os.path.join(SANDBOX, name)
        if name in SKIP:
            continue
        if name in COPY_DIRS:
            print("copy     " + name)
            shutil.copytree(src, dst)  # copy2: keeps mtimes, so status can compare
        elif os.path.isdir(src):
            print("junction " + name)
            subprocess.check_call(["cmd", "/c", "mklink", "/J", dst, src], stdout=subprocess.DEVNULL)
        else:
            print("copy     " + name)
            shutil.copy2(src, dst)
    print("sandbox ready: " + SANDBOX)


def changed():
    out = []
    for d in COPY_DIRS:
        sb = os.path.join(SANDBOX, d)
        if not os.path.isdir(sb):
            continue
        for rel in walk(sb):
            rel = os.path.join(d, rel)
            s = os.path.join(SANDBOX, rel)
            o = os.path.join(ORIG, rel)
            if not os.path.exists(o):
                out.append(("new", rel))
            else:
                a, b = os.stat(s), os.stat(o)
                if a.st_size != b.st_size or int(a.st_mtime) != int(b.st_mtime):
                    out.append(("changed", rel))
    return out


def status():
    c = changed()
    for kind, rel in c:
        print("%-8s %s" % (kind, rel))
    print("%d file(s) differ from data\\dev\\dfdata" % len(c))


def publish(args):
    yes = "--yes" in args
    only = [a.replace("/", "\\").lower() for a in args if a != "--yes"]
    stamp = time.strftime("%Y-%m-%d-%H%M")
    levels = []
    for kind, rel in changed():
        if only and rel.lower() not in only:
            continue
        if ".orig-" in rel or rel.lower().endswith(".build.txt"):
            continue
        s = os.path.join(SANDBOX, rel)
        o = os.path.join(ORIG, rel)
        if rel.lower().startswith("level\\") and rel.lower().endswith(".lvl"):
            levels.append(rel)
        if os.path.exists(o):
            print("%s %s  (original kept as %s.orig-%s)" % ("publish" if yes else "would publish", rel, os.path.basename(o), stamp))
            if yes:
                shutil.copy2(o, o + ".orig-" + stamp)
        else:
            print("%s %s  (new file)" % ("publish" if yes else "would publish", rel))
        if yes:
            os.makedirs(os.path.dirname(o), exist_ok=True)
            shutil.copy2(s, o)
    if not yes:
        print("dry run - add --yes to copy")
    if levels:
        restarts(levels, stamp, yes)


def restarts(levels, stamp, done):
    """What has to happen after a compiled level changes (Source\\notes\\worldbuilder.md section 9.5)."""
    names = [os.path.splitext(os.path.basename(r))[0].lower() for r in levels]
    print("")
    print("%s level(s) %s:" % ("Published" if done else "After publishing", ", ".join(names)))
    print("  * server: the game hosts read level\\<tile>.lvl through dfhost.terrain.StaticWorld (LevelObjects.readLvl)")
    print("    once per level and keep it (level bounds forever) -> restart the GL group when no one is logged in:")
    print("      powershell -NoProfile -ExecutionPolicy Bypass -File %s\\stack.ps1 restart -Only gl" % SH)
    print("      (= stats, GL, gld, AI, webgate; wait >= 60 s after the last client quit; DEVELOPER_GUIDE 3.1-3.2)")
    print("    the type table (Source\\server_host\\gen\\static_world_types.csv) needs no rebuild: build only reuses known type ids.")
    print("  * navmeshes of spawnpoints on the tile are NOT rebuilt by this; preview, then copy (section 9.6):")
    for n in names:
        print("      cd /d %s\\data\\dev && java -Xmx5g -cp %s\\classes;"
              "%s\\Build\\All\\test1048.jar dfhost.terrain.NavMeshGen -root %s\\data\\wb\\Data\\Dev\\dfdata "
              "-tile %s -all -placed -out %s\\data\\wb\\navmesh_%s" % (INSTALL, SH, INSTALL, INSTALL, n, INSTALL, n))
    print("    shipped pathgraphs\\nm_* win over pathgraphs_generated\\ (DataFiles.navMesh); the AI node loads meshes at start.")
    print("  * clients: quit and relaunch (the client reads data\\dev\\dfdata\\level\\ when it enters the zone).")
    if done:
        print("  * undo: copy level\\<tile>.lvl.orig-%s back over level\\<tile>.lvl and restart the same way." % stamp)


BUILD_REPORTS = os.path.join(INSTALL, r"data\wb\build_reports")


def build(args):
    """Patch level\\<name>.lvl from the edited tile XML (Source\\tools\\wb_lvlpatch.py) into the sandbox."""
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import wb_lvlpatch
    dry = "--dry" in args
    names = [a.lower() for a in args if not a.startswith("--")]
    if not names:
        sys.exit("usage: wb_sandbox.py build <tile|level> [...] [--dry]")
    os.makedirs(BUILD_REPORTS, exist_ok=True)
    rc = 0
    for name in names:
        report = os.path.join(BUILD_REPORTS, "%s-%s.txt" % (name, time.strftime("%Y-%m-%d-%H%M%S")))
        lines = []

        def log(s):
            print(s)
            lines.append(s)
        base = os.path.join(ORIG, "level", name + ".lvl")
        xmlp = wb_lvlpatch.tile_xml_path(name)
        out = os.path.join(SANDBOX, "level", name + ".lvl")
        if not os.path.isfile(base) or not os.path.isfile(xmlp):
            log("%s: missing %s" % (name, base if not os.path.isfile(base) else xmlp))
            rc = 2
            continue
        r = wb_lvlpatch.patch(name, base, xmlp, out, dry, log)
        rc = max(rc, r)
        with open(report, "w", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")
        print("report: " + report)
        if r == 0 and not dry:
            print("verify : java -cp %s\\wb_lvlpatch\\classes;%s\\classes "
                  "LvlCompare %s %s" % (TOOLS, SH, base, out))
            print("publish: python -I %s publish level\\%s.lvl            (dry run; then --yes)" % (os.path.abspath(__file__), name))
    sys.exit(rc)


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    cmd = sys.argv[1]
    if cmd == "create":
        create()
    elif cmd == "status":
        status()
    elif cmd == "publish":
        publish(sys.argv[2:])
    elif cmd == "build":
        build(sys.argv[2:])
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
