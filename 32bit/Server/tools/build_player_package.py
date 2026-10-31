r"""Darkfall Infinite - build the PLAYER PACKAGE (what a friend installs to play on the owner's server).

Python 3, standard library only. Run with:  python -I 32bit\Server\tools\build_player_package.py ...

Output folder (default 32bit\Client\Publish\DarkfallInfinite_<date>):
  DarkfallInfinite_Player_<date>.zip   the package WITHOUT the 12.5 GB data\dev\dfdata content (one top folder DarkfallInfinite\)
  PUBLISH.txt                          what to forward / serve
[release 2026-10-21] The content comes from the PUBLISHED patch root (32bit\Client\Patcher\publish_patch.py, default
32bit\Client\Publish\patchroot), which the web gate serves under /patch/ over HTTPS (21443) and HTTP (21080). Publish first;
this script only reads its manifest (version, size). --own-manifest restores the old behaviour (a manifest in <out>\patchroot).
The launcher talks HTTPS to the gate and pins its certificate: the SHA-256 from <secrets>\tls_fingerprint.txt
(DFI_SECRETS_DIR, default local\secrets; made by 32bit\Server\dfhost\tools\make_release_secrets.py) goes into player_defaults.json ("tls_pin").
The owner's install is only READ. No server is touched, no client is started.

What is in the package (decided from what the jar-launched client really loads: the launcher command line is
  jre\bin\java.exe -Djava.library.path=Build\All\Bin -cp [override;]Build\All\test1048.jar spenefett.SFMainClient
  so only the jar is on the class path - the Bin\*.jar files are never loaded; commons-collections is inside the jar;
  the native module reads Build\All\Bin\client.xml; Java 6's own XML parser is used, not xercesImpl.jar):
  Build\All\Bin   10 runtime natives: sfmiddleware.dll SF3DEngine.dll SF3DEngine_Erik.dll SFUI.dll SFClient.dll
                  sfjniutils.dll expat.dll icudt38.dll jvm.dll SFBrowser.exe  (a WHITELIST, so new developer files never leak)
                  + client.xml.template (the owner's client.xml with its absolute paths turned into @INSTALL_ROOT@;
                  player_setup.py renders client.xml on the player's machine)
  Build\All\test1048.jar, jre\ (without jre.7z)
  data\dev\dfdata\xml-files\config\configuration_client_dfhost.xml  rendered for --server-host (BrowserUrlBase = the clan web)
  Launcher\DarkfallInfiniteLauncher\ the player launcher: DarkfallInfiniteLauncher.exe (PySide6, PyInstaller one-folder, no Python
                  needed; built by Source\launcher_qt\build_exe.bat; it runs setup_player's logic itself on every start),
  Launcher\launcher_gui (DarkfallLauncher.pyw, launcher_core.py) = the old tkinter launcher, kept as the fallback (needs Python),
  Launcher\patcher (patchlib, patch_client, build_manifest), Launcher\tools\dflaunch.py (only for --list-modes / --window),
  PLAY.bat (starts the exe), PLAY_CLASSIC_LAUNCHER.bat, INSTALL.bat, setup_player.py, serverlist.json,
  player_defaults.json, README_PLAYERS.md, and optionally override\ (see --ui).
Left out on purpose: Source\, docs\, data\dbgate*, accounts, logs, backups, git files, standalone/worldbuilder/navmesh configs,
  the NetBeans/Xerces/Resin/servlet/jgraph/swing-layout jars in Bin, SFClient.exe (engine test tool), the minidump, Build\All\Bin backups.

Client override (class folder first on -cp):
  default        none. Source\override is the /admin window; its hook classes amh and dkh are overrides of GAME classes, so
                 shipping only part of it would break chat, and the window is a GM tool (Source\notes\admin_menu.md).
  --ui           Source\override_ui WITHOUT the admin window: DfAdmin*, dfadmin\, admin_commands.json, src\ and the admin
                 versions of amh / dkh are dropped (the jar's own amh/dkh then load); the UI classes themselves
                 (DfUi*, agd, bcs, bol, cvh, dek, eab, egc, fna, hlw, kcc, kks, kns, lto, xw) do not reference DfAdmin*.
                 NOT TESTED on screen without the admin classes - see the report.
  --override-dir any other class folder, copied as is (class files only; src\ folders are skipped).

Examples
  python -I build_player_package.py --dry-run --server-host play.example.org
  python -I build_player_package.py --server-host play.example.org --ui     (patches from https://play.example.org:21443/patch/)
  python -I build_player_package.py --server-host play.example.org --patch-url http://play.example.org:8080/
  python -I build_player_package.py --server-host 192.0.2.10 --ui --out D:\drop\pkg
"""
import argparse
import datetime
import fnmatch
import json
import os
import pathlib
import re
import subprocess
import sys
import time
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
LAUNCHER = str(dfi.LAUNCHER32)                # launcher_gui, launcher, launcher_qt (old Source\launcher*)
PATCHER = str(dfi.PATCHER32)                  # old Source\patcher
DEFAULT_ROOT = str(dfi.GAME32)                # the owner's game install
PUBLISH = str(dfi.PUBLISH32)                  # old dist (patchroot, packages)
ASSETS = os.path.join(HERE, "player_package")
TOP = "DarkfallInfinite"

# ---- what the client runtime consists of (relative to Build/All/Bin)
BIN_RUNTIME = ["sfmiddleware.dll", "SF3DEngine.dll", "SF3DEngine_Erik.dll", "SFUI.dll", "SFClient.dll", "sfjniutils.dll",
               "expat.dll", "icudt38.dll", "jvm.dll", "SFBrowser.exe"]
JRE_EXCLUDE = ["jre.7z"]                      # 19 MB archive of the same JRE
# not content the client reads (all found by walking the live tree 2026-10-21):
#   dfdata.7z 4.1 GB (a pristine archive that sits INSIDE the tree), pathgraphs_generated 2.3 GB (the AI node's own navmeshes,
#   Source/notes/terrain_and_navmesh_gen.md), worldbuilder\ (the editor's config), *.orig* / *.bak (800+ undo copies of the data repair)
DFDATA_EXCLUDE = ["data/dev/dfdata/dfdata.7z", "data/dev/dfdata/pathgraphs_generated", "data/dev/dfdata/worldbuilder",
                  "*.orig*", "*.bak", "*.7z", "*.rar"]
CLIENT_XML = "Build/All/Bin/client.xml"
CLIENT_CFG = "data/dev/dfdata/xml-files/config/configuration_client_dfhost.xml"
# client.xml holds the install's absolute paths: this tree's game folder, or the old install path it was copied from
OWNER_ROOTS = [DEFAULT_ROOT]   # client.xml holds this workspace's game root (filled in by dfi_setup.py)

# the launcher + patcher files a player needs (32bit\Client\Launcher, 32bit\Client\Patcher)
LAUNCHER_FILES = [(os.path.join(LAUNCHER, "launcher_gui", "DarkfallLauncher.pyw"), "Launcher/launcher_gui/DarkfallLauncher.pyw"),
                  (os.path.join(LAUNCHER, "launcher_gui", "launcher_core.py"), "Launcher/launcher_gui/launcher_core.py"),
                  (os.path.join(PATCHER, "patchlib.py"), "Launcher/patcher/patchlib.py"),
                  (os.path.join(PATCHER, "patch_client.py"), "Launcher/patcher/patch_client.py"),
                  (os.path.join(PATCHER, "build_manifest.py"), "Launcher/patcher/build_manifest.py"),
                  (os.path.join(PATCHER, "tlspin.py"), "Launcher/patcher/tlspin.py"),
                  (os.path.join(LAUNCHER, "launcher", "dflaunch.py"), "Launcher/tools/dflaunch.py")]
# the Qt launcher (PyInstaller one-folder output of 32bit\Client\Launcher\launcher_qt\build_exe.bat)
QT_LAUNCHER_DIST = os.path.join(LAUNCHER, "launcher_qt", "dist", "DarkfallInfiniteLauncher")
QT_LAUNCHER_ARC = "Launcher/DarkfallInfiniteLauncher"
QT_LAUNCHER_EXE = "DarkfallInfiniteLauncher.exe"

# an archive entry whose path matches one of these is a build error (checked on the final ZIP)
FORBIDDEN = ["Source/*", "docs/*", "*/dbgate*", "data/dbgate*", "*accounts*", "*.log", "*backup*", "*.git*", "*.orig-*",
             ".patch_*", "*.patchtmp", "*.dmp", "*standalone*.xml", "*worldbuilder*", "*navmesh*", "*xercesImpl*", "*resin.jar",
             "*/server_host/*", "*.rar", "*.7z", "__pycache__/*", "*/__pycache__/*", "*.pyc", "*/src/*.java", "data/dev/dfdata/*/*/*"]


def human(n):
    for u in ("B", "KB", "MB", "GB"):
        if n < 1024 or u == "GB":
            return "%.1f %s" % (n, u) if u != "B" else "%d B" % n
        n /= 1024.0


def fwd(p):
    return p.replace("\\", "/")


class Pkg:
    """The list of (archive path, source path | bytes) entries that will go into the ZIP."""

    def __init__(self):
        self.entries = {}          # arcname -> ("file", path, size) | ("data", bytes)

    def add_file(self, arc, path):
        arc = TOP + "/" + fwd(arc)
        self.entries[arc] = ("file", path, os.path.getsize(path))

    def add_data(self, arc, data, crlf=False):
        if isinstance(data, str):
            if crlf:
                data = data.replace("\r\n", "\n").replace("\n", "\r\n")
            data = data.encode("utf-8")
        self.entries[TOP + "/" + fwd(arc)] = ("data", data)

    def add_tree(self, base, arc_prefix, skip=lambda rel: False):
        n = 0
        for dp, dn, fn in os.walk(base):
            dn[:] = sorted(d for d in dn if d != "__pycache__")
            for f in sorted(fn):
                full = os.path.join(dp, f)
                rel = fwd(os.path.relpath(full, base))
                if skip(rel):
                    continue
                self.add_file(arc_prefix + "/" + rel, full)
                n += 1
        return n

    def total(self):
        return sum(e[2] if e[0] == "file" else len(e[1]) for e in self.entries.values())


def read_text(path):
    with open(path, "r", encoding="utf-8", newline="") as f:
        return f.read()


def render_client_template(root):
    text = read_text(os.path.join(root, CLIENT_XML))
    owner = "|".join(re.escape(r) for r in OWNER_ROOTS)
    n = len(re.findall(owner, text, re.I))
    if n == 0:
        sys.exit("client.xml has no %s paths any more - rework render_client_template()" % " / ".join(OWNER_ROOTS))
    out = re.sub(owner, "@INSTALL_ROOT@", text, flags=re.I)
    if re.search(r"[A-Za-z]:\\", out):
        sys.exit("client.xml still contains an absolute path after the replacement: %s"
                 % re.findall(r"[^\"'<>]*[A-Za-z]:\\[^\"'<>]*", out)[:3])
    return out, n


def render_client_cfg(root, host, webport):
    text = read_text(os.path.join(root, CLIENT_CFG))
    pat = re.compile(r'(<BrowserUrlBase>\s*<SFString Value=")[^"]*("/>)')
    new, n = pat.subn(lambda m: m.group(1) + "http://%s:%d/" % (host, webport) + m.group(2), text)
    if n != 1:
        sys.exit("expected exactly one BrowserUrlBase in %s, found %d" % (CLIENT_CFG, n))
    return new


# [release 2026-10-21] DfAdminSkin / DfAdminSkinData stay: they are the shared window look (game classes only), used by the
# New UI's own windows (action bar settings, city builder); the admin WINDOW (DfAdminWindow, DfAdminHook, DfAdminResources,
# DfAdminChatHook, dfadmin\, the admin dkh) is still dropped. [2026-10-24] amh SHIPS: it has no admin code any more (the chat
# routing - /crosshair, /resetui, our ! commands - is DfUiChatRoute; /admin is plugged in only by the admin dkh), so the
# player's / commands work.
OVERRIDE_UI_DROP = [r"DfAdmin(?!Skin).*", r"dfadmin(/.*)?", r"admin_commands\.json", r"src(/.*)?", r"dkh\.class",
                    r".*\.java", r".*\.orig.*", r"[a-z_]*_mockups(/.*)?", r"screenshots(/.*)?",
                    r"loading_art(/.*)?", r"loading_mockups(/.*)?", r"loading_tips\.txt", r"loading_anchors\.txt", r"loading_music(/.*)?"]   # loading screen sources (the textures ship as patch content)


def override_skip(kind):
    pats = [re.compile("^(?:" + p + ")$") for p in OVERRIDE_UI_DROP] if kind == "ui" else \
        [re.compile(r"^(?:src(/.*)?|.*\.java|.*\.orig.*|.*\.txt|.*\.json)$")]
    return lambda rel: any(p.match(rel) for p in pats)


def check_ui_override_clean(files):
    """The stripped --ui tree must not reference the dropped admin classes (string scan of the class files; DfAdminSkin* ship)."""
    bad = []
    # dfadmin/<Class> = the admin package; "gui/dfadmin/" is a texture folder (patch content) and fine
    pat = re.compile(rb"DfAdmin(?:Window|Hook|Resources)|(?<![A-Za-z0-9_/])dfadmin/[A-Z]")
    for p in files:
        if p.endswith(".class"):
            with open(p, "rb") as f:
                d = f.read()
            if pat.search(d):
                bad.append(p)
    return bad


def run_manifest(a, root, out_manifest, dry):
    script = os.path.join(PATCHER, "build_manifest.py")
    cmd = [sys.executable, "-I", script, "--root", root, "--version", a.manifest_version, "--out", out_manifest]
    for f in BIN_RUNTIME:
        cmd += ["--include", "Build/All/Bin/" + f]
    cmd += ["--include", "Build/All/test1048.jar", "--include", "jre", "--include", "data/dev/dfdata"]
    # the engine opens the archive index data\dfdata.sfai at start ("Corrupted data files" without it; the .sfad parts are not read)
    cmd += ["--include", "data/dfdata.sfai"]
    for x in ["jre/" + e for e in JRE_EXCLUDE] + [CLIENT_CFG] + DFDATA_EXCLUDE:
        cmd += ["--exclude", x]
    if a.manifest_base:
        cmd += ["--base", a.manifest_base, "--reuse-unchanged"]
    if dry:
        cmd.append("--dry-run")
    t = time.time()
    r = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
    print("  manifest command: " + " ".join('"%s"' % c if " " in c else c for c in cmd[2:6]) + " ... (%d args)" % len(cmd))
    lines = r.stdout.strip().splitlines()
    for line in [l for l in lines if l.startswith(("walked", "dry run", "hashed", "manifest", "wrote", "total"))][:6] or lines[-4:]:
        print("   | " + line)
    print("  manifest step took %.1f s, exit %d" % (time.time() - t, r.returncode))
    if r.returncode != 0:
        sys.exit("build_manifest.py failed")
    return r.stdout


def main():
    today = datetime.date.today().isoformat()
    ap = argparse.ArgumentParser(description="Build the Darkfall Infinite player package (ZIP without the dfdata content + manifest).",
                                 formatter_class=argparse.RawDescriptionHelpFormatter, epilog=__doc__)
    ap.add_argument("--root", default=DEFAULT_ROOT, help="the owner's install (read only), default %(default)s")
    ap.add_argument("--out", default=None, help=r"output folder, default 32bit\Client\Publish\DarkfallInfinite_<date>")
    ap.add_argument("--dry-run", action="store_true", help="list what would be packed with sizes, write nothing, hash nothing")
    ap.add_argument("--server-host", default=None, help="the server's public DNS name or IPv4 (required for a real build)")
    ap.add_argument("--server-port", type=int, default=21000, help="Frontend port (default 21000)")
    ap.add_argument("--web-port", type=int, default=21080, help="clan web port for BrowserUrlBase (default 21080)")
    ap.add_argument("--https-port", type=int, default=21443, help="the web gate's HTTPS port: account API + patches (default 21443)")
    ap.add_argument("--tls-pin", default=None, help="SHA-256 of the gate's certificate (default: <secrets>\\"
                    "tls_fingerprint.txt, DFI_SECRETS_DIR); 'none' = no pin (the launcher then trusts the first certificate it sees)")
    ap.add_argument("--patchroot", default=None, help="the published patch root (default 32bit\\Client\\Publish\\patchroot)")
    ap.add_argument("--own-manifest", action="store_true", help="hash the content into <out>\\patchroot like before (old flow)")
    ap.add_argument("--server-name", default="Darkfall Infinite", help="name shown in the launcher's server list")
    ap.add_argument("--server-description", default="Darkfall Online 1.0 private server")
    ap.add_argument("--patch-url", default=None, help="base URL of the patch server (manifest.json + files/), default "
                    "https://<server-host>:<https-port>/patch/ (the web gate, which the launcher also derives on its own)")
    ap.add_argument("--launcher-dist", default=QT_LAUNCHER_DIST, help="the built launcher folder (32bit\\Client\\Launcher\\launcher_qt\\build_exe.bat), "
                    "default %(default)s")
    ap.add_argument("--no-qt-launcher", action="store_true", help="ship only the old tkinter launcher (players then need Python)")
    ap.add_argument("--ui", action="store_true", help="ship 32bit\\Client\\Source\\override_ui without the admin window (default: no override at all)")
    ap.add_argument("--override-dir", default=None, help="ship this class folder as override\\ (class files only)")
    ap.add_argument("--manifest-version", default=None, help="manifest version string, default 1048p-<yyyy.mm.dd>")
    ap.add_argument("--manifest-base", default=None, help="older manifest.json: reuse hashes of unchanged files (same machine only)")
    ap.add_argument("--no-manifest", action="store_true", help="skip hashing the 12.5 GB (zip only; for quick tests)")
    a = ap.parse_args()

    root = os.path.normpath(a.root)
    if not os.path.isdir(os.path.join(root, "Build", "All", "Bin")):
        sys.exit("not an install root: " + root)
    if a.dry_run and not a.server_host:
        a.server_host = "<server-host>"
    if not a.dry_run and not a.server_host:
        sys.exit("--server-host is required (the address friends connect to)")
    if a.server_host and not a.dry_run and a.server_host in ("127.0.0.1", "localhost"):
        print("WARNING: --server-host %s only works on this PC" % a.server_host)
    a.manifest_version = a.manifest_version or "1048p-" + today.replace("-", ".")
    if not re.match(r"^[A-Za-z0-9._-]+$", a.manifest_version):
        sys.exit("--manifest-version must be filesystem-safe: " + a.manifest_version)
    patch_url = a.patch_url or "https://%s:%d/patch/" % (a.server_host, a.https_port)
    classic_patch_url = "http://%s:%d/patch/" % (a.server_host, a.web_port)
    tls_pin = ""
    if a.tls_pin and a.tls_pin.lower() == "none":
        tls_pin = ""
    else:
        pin_src = a.tls_pin or os.path.join(str(dfi.SECRETS), "tls_fingerprint.txt")
        if a.tls_pin and not os.path.isfile(a.tls_pin):
            tls_pin = re.sub(r"[^0-9A-Fa-f]", "", a.tls_pin).upper()
        elif os.path.isfile(pin_src):
            with open(pin_src, "r", encoding="utf-8-sig") as f:
                tls_pin = re.sub(r"[^0-9A-Fa-f]", "", f.readline()).upper()
        elif not a.dry_run:
            sys.exit("no certificate fingerprint: %s is missing (DFI_SECRETS_DIR); run 32bit\\Server\\dfhost\\tools\\"
                     "make_release_secrets.py or pass --tls-pin" % pin_src)
        if tls_pin and len(tls_pin) != 64:
            sys.exit("--tls-pin must be a SHA-256 (64 hex characters)")
    published = os.path.normpath(a.patchroot or os.path.join(PUBLISH, "patchroot"))
    pm_path = os.path.join(published, "manifest.json")
    if not a.own_manifest and os.path.isfile(pm_path) and not any(x.startswith("--manifest-version") for x in sys.argv):
        with open(pm_path, "r", encoding="utf-8") as f:
            a.manifest_version = json.load(f).get("version") or a.manifest_version     # the published patch's version
    if not patch_url.endswith("/"):
        patch_url += "/"
    out = os.path.normpath(a.out or os.path.join(PUBLISH, "DarkfallInfinite_" + today))
    zip_name = "DarkfallInfinite_Player_%s.zip" % today
    print("%s  root=%s" % ("DRY RUN" if a.dry_run else "BUILD", root))
    print("  server %s:%d  patch %s  override=%s  out=%s" % (a.server_host, a.server_port, patch_url,
          "ui (no admin)" if a.ui else (a.override_dir or "none"), out))
    print("  https %d, certificate pin %s" % (a.https_port, (tls_pin[:16] + "...") if tls_pin else "NONE (trust on first use)"))

    pkg = Pkg()
    missing = []
    # ---- client runtime
    bin_dir = os.path.join(root, "Build", "All", "Bin")
    for f in BIN_RUNTIME:
        p = os.path.join(bin_dir, f)
        (pkg.add_file("Build/All/Bin/" + f, p) if os.path.isfile(p) else missing.append(p))
    bin_left = sorted(set(os.listdir(bin_dir)) - set(BIN_RUNTIME) - {"client.xml"})
    jar = os.path.join(root, "Build", "All", "test1048.jar")
    (pkg.add_file("Build/All/test1048.jar", jar) if os.path.isfile(jar) else missing.append(jar))
    n_jre = pkg.add_tree(os.path.join(root, "jre"), "jre", skip=lambda rel: rel in JRE_EXCLUDE or rel.lower().endswith(".log") or "hs_err" in rel.lower())
    if missing:
        sys.exit("missing runtime files: " + ", ".join(missing))
    client_tmpl, n_paths = render_client_template(root)
    pkg.add_data("Build/All/Bin/client.xml.template", client_tmpl)
    pkg.add_data(CLIENT_CFG, render_client_cfg(root, a.server_host, a.web_port))

    # ---- launcher + patcher
    for p, arc in LAUNCHER_FILES:
        if not os.path.isfile(p):
            sys.exit("missing source file: " + p)
        pkg.add_file(arc, p)
    pkg.add_file("setup_player.py", os.path.join(ASSETS, "player_setup.py"))
    n_qt = 0
    if not a.no_qt_launcher:
        exe = os.path.join(a.launcher_dist, QT_LAUNCHER_EXE)
        if not os.path.isfile(exe):
            sys.exit("the launcher exe is not built: %s\n  run 32bit\\Client\\Launcher\\launcher_qt\\build_exe.bat first (or pass --no-qt-launcher)" % exe)
        n_qt = pkg.add_tree(a.launcher_dist, QT_LAUNCHER_ARC)
        print("  launcher: %s (%d files)" % (exe, n_qt))

    # ---- override
    ov_note = "No client override folder is shipped: the game runs from the plain jar."
    ov_src = None
    if a.ui and a.override_dir:
        sys.exit("use either --ui or --override-dir")
    if a.ui:
        ov_src, kind = str(dfi.CLIENT32_SRC / "override_ui"), "ui"
    elif a.override_dir:
        ov_src, kind = os.path.normpath(a.override_dir), "dir"
    n_ov = 0
    if ov_src:
        if not os.path.isdir(ov_src):
            sys.exit("override folder not found: " + ov_src)
        n_ov = pkg.add_tree(ov_src, "override", skip=override_skip(kind))
        ovfiles = [e[1] for k, e in pkg.entries.items() if k.startswith(TOP + "/override/")]
        if kind == "ui":
            bad = check_ui_override_clean(ovfiles)
            if bad:
                sys.exit("--ui: these classes still reference the admin window: " + ", ".join(os.path.basename(b) for b in bad))
        ov_note = ("The launcher puts the shipped `override\\` class folder (%s, %d files) in front of the game jar; it replaces game classes "
                   "of the same name. The /admin window is NOT included." % ("the UI overhaul" if a.ui else "custom", n_ov))

    # ---- generated files
    content_bytes = None
    n_content = None
    sl = [{"name": a.server_name, "host": a.server_host, "port": a.server_port, "description": a.server_description}]
    sl_text = json.dumps(sl, indent=1) + "\n"
    pkg.add_data("serverlist.json", sl_text)
    pkg.add_data("player_defaults.json", json.dumps({"server_name": a.server_name, "server_host": a.server_host,
                 "server_port": a.server_port, "patch_url": patch_url, "classic_patch_url": classic_patch_url,
                 "web_port": a.web_port, "https_port": a.https_port, "tls_pin": tls_pin,
                 "manifest_version": a.manifest_version, "built": today}, indent=1) + "\n")
    if n_qt:
        pkg.add_data("PLAY.bat", PLAY_EXE_BAT, crlf=True)
        pkg.add_data("PLAY_CLASSIC_LAUNCHER.bat", PLAY_BAT, crlf=True)
    else:
        pkg.add_data("PLAY.bat", PLAY_BAT, crlf=True)
    pkg.add_data("INSTALL.bat", INSTALL_BAT, crlf=True)

    # ---- the manifest (real run: hashes everything; dry run: walk + count)
    manifest_path = os.path.join(out, "patchroot", "manifest.json")
    mout = ""
    if a.own_manifest and not a.no_manifest:
        print("manifest (content the patcher delivers):")
        os.makedirs(os.path.dirname(manifest_path), exist_ok=True) if not a.dry_run else None
        mout = run_manifest(a, root, manifest_path, a.dry_run)
    elif not a.no_manifest:
        manifest_path = os.path.join(published, "manifest.json")
        if not os.path.isfile(manifest_path):
            if not a.dry_run:
                sys.exit("no published patch in %s - run Source\\patcher\\publish_patch.py first (or --no-manifest)" % published)
        else:
            with open(manifest_path, "r", encoding="utf-8") as f:
                pv = json.load(f).get("version")
            print("published patch: %s (version %s)" % (manifest_path, pv))
            if a.manifest_version != pv and not any(x.startswith("--manifest-version") for x in sys.argv):
                a.manifest_version = pv
    # numbers for the report (from the real manifest when it exists)
    if not a.dry_run and os.path.isfile(manifest_path):
        with open(manifest_path, "r", encoding="utf-8") as f:
            mj = json.load(f)
        n_content, content_bytes = mj["file_count"], mj["total_size"]
        dfd = [v["size"] for k, v in mj["files"].items() if k.startswith("data/dev/dfdata/")]
        content_dfdata = sum(dfd)
    else:
        n_content = content_dfdata = None

    def content_text():
        if content_dfdata:
            return human(content_bytes if content_bytes else content_dfdata)
        return "12.7 GB"

    readme = read_text(os.path.join(ASSETS, "README_PLAYERS.template.md"))
    pm = re.match(r"^https?://[^/:]+(?::(\d+))?", patch_url)
    patch_port = pm.group(1) if pm and pm.group(1) else ("443" if patch_url.startswith("https") else "80")
    subs = {"SERVER_NAME": a.server_name, "HOST": a.server_host, "PORT": str(a.server_port), "WEBPORT": str(a.web_port),
            "HTTPSPORT": str(a.https_port),
            "PATCH_URL": patch_url, "VERSION": a.manifest_version, "BUILD": today, "CONTENT_SIZE": content_text(),
            "DISK_SIZE": "15 GB", "PATCH_PORT_TEXT": "TCP **%s**" % patch_port, "OVERRIDE_NOTE": ov_note}
    for k, v in subs.items():
        readme = readme.replace("@@%s@@" % k, v)
    left = re.findall(r"@@[A-Z_]+@@", readme)
    if left:
        sys.exit("unfilled README placeholders: %s" % left)
    pkg.add_data("README_PLAYERS.md", readme, crlf=True)

    # ---- report / listing
    total = pkg.total()
    groups = {}
    for arc, e in pkg.entries.items():
        parts = arc.split("/")[1:]
        key = "/".join(parts[:3]) if parts[0] == "Build" else (parts[0] + "/" if len(parts) > 1 else "(root files)")
        size = e[2] if e[0] == "file" else len(e[1])
        g = groups.setdefault(key, [0, 0])
        g[0] += 1
        g[1] += size
    print("ZIP contents (%d entries, %s uncompressed):" % (len(pkg.entries), human(total)))
    for k in sorted(groups):
        print("  %-34s %5d files %10s" % (k, groups[k][0], human(groups[k][1])))
    print("  Bin files NOT shipped (developer-only): " + ", ".join(bin_left))
    print("  client.xml: %d absolute path(s) of the owner's install turned into @INSTALL_ROOT@" % n_paths)
    print("  override: " + ("none" if not ov_src else "%d files from %s" % (n_ov, ov_src)))
    if a.dry_run:
        print("DRY RUN: nothing written, nothing hashed. Real build: drop --dry-run and give --server-host.")
        return 0

    # ---- write the ZIP
    os.makedirs(out, exist_ok=True)
    zpath = os.path.join(out, zip_name)
    tmp = zpath + ".tmp"
    t = time.time()
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for arc in sorted(pkg.entries):
            e = pkg.entries[arc]
            if e[0] == "file":
                z.write(e[1], arc)
            else:
                z.writestr(zipfile.ZipInfo(arc, date_time=time.localtime()[:6]), e[1], compress_type=zipfile.ZIP_DEFLATED)
    os.replace(tmp, zpath)
    zsize = os.path.getsize(zpath)
    print("wrote %s  %s  (%.1f s)" % (zpath, human(zsize), time.time() - t))

    # ---- patch root extras
    if a.own_manifest:
        pr = os.path.join(out, "patchroot")
        os.makedirs(pr, exist_ok=True)
        with open(os.path.join(pr, "serverlist.json"), "w", encoding="utf-8") as f:
            f.write(sl_text)
    with open(os.path.join(out, "PUBLISH.txt"), "w", encoding="utf-8", newline="\r\n") as f:
        on_gate = patch_url.rstrip("/").endswith((":%d/patch" % a.web_port, ":%d/patch" % a.https_port))
        serve = (SERVE_GATE_TXT if on_gate else SERVE_OWN_TXT).format(
            out=out, root=root, patch_url=patch_url, port=patch_port, host=a.server_host, src=PATCHER,
            published=published, web=a.web_port, https=a.https_port, game=a.server_port)
        f.write(PUBLISH_TXT.format(zip=zip_name, version=a.manifest_version, serve=serve))

    # ---- verify the ZIP
    problems = []
    with zipfile.ZipFile(zpath) as z:
        bad = z.testzip()
        if bad:
            problems.append("corrupt entry " + bad)
        names = z.namelist()
        for n in names:
            rel = n.split("/", 1)[1] if "/" in n else n
            for pat in FORBIDDEN:
                if fnmatch.fnmatchcase(rel.lower(), pat.lower()) or fnmatch.fnmatchcase(n.lower(), pat.lower()):
                    if rel == CLIENT_CFG:      # the one allowed file under data\dev\dfdata
                        continue
                    problems.append("forbidden entry %s (matches %s)" % (n, pat))
                    break
        dfd = [n for n in names if "/data/dev/dfdata/" in "/" + n]
        if dfd != [TOP + "/" + CLIENT_CFG]:
            problems.append("dfdata content in the ZIP: %s" % dfd[:5])
        # jre/bin/SFBrowser.exe + icudt38.dll: the client starts the browser helper by bare name, so Windows looks in
        # java.exe's folder first; without them the Clans and Journal windows stay blank (owner-confirmed 2026-10-21)
        for need in ("README_PLAYERS.md", "PLAY.bat", "setup_player.py", "Build/All/test1048.jar", "jre/bin/java.exe",
                     "jre/bin/SFBrowser.exe", "jre/bin/icudt38.dll",
                     "Build/All/Bin/sfmiddleware.dll", "Build/All/Bin/client.xml.template", "Launcher/launcher_gui/DarkfallLauncher.pyw",
                     "Launcher/patcher/patch_client.py", "serverlist.json") + \
                ((QT_LAUNCHER_ARC + "/" + QT_LAUNCHER_EXE, "PLAY_CLASSIC_LAUNCHER.bat") if n_qt else ()):
            if TOP + "/" + need not in names:
                problems.append("missing in ZIP: " + need)
        # text files must not mention the owner's private paths / this machine (except the launcher defaults, which setup overwrites)
        for n in ("Build/All/Bin/client.xml.template", CLIENT_CFG, "README_PLAYERS.md", "serverlist.json", "player_defaults.json"):
            txt = z.read(TOP + "/" + n).decode("utf-8", "replace")
            if re.search(r"DFStandalone|ProjectDFInfinite|[A-Za-z]:\\Users|" + re.escape(os.environ.get("USERNAME") or "\0"), txt, re.I):
                problems.append("owner path in " + n)
    if problems:
        print("PACKAGE CHECK FAILED:")
        for p in problems:
            print("  - " + p)
        return 1
    print("package check OK: %d entries, no Source/ docs/ dbgate accounts logs backups git files, dfdata content only the one config file" % len(names))
    print("sizes: ZIP %s | uncompressed %s | content via patcher %s (%s files)" % (
        human(zsize), human(total), human(content_bytes) if content_bytes else "n/a",
        "{:,}".format(n_content) if n_content else "n/a"))
    return 0


PLAY_EXE_BAT = r"""@echo off
rem Darkfall Infinite - starts the launcher (no Python needed). The launcher fixes the game's paths for this folder on every start.
set "HERE=%~dp0"
if exist "%HERE%Launcher\DarkfallInfiniteLauncher\DarkfallInfiniteLauncher.exe" (
    start "" "%HERE%Launcher\DarkfallInfiniteLauncher\DarkfallInfiniteLauncher.exe"
    exit /b 0
)
echo The launcher is missing (Launcher\DarkfallInfiniteLauncher). Use PLAY_CLASSIC_LAUNCHER.bat ^(needs Python 3^).
pause
exit /b 1
"""

PLAY_BAT = r"""@echo off
rem Darkfall Infinite - the classic (tkinter) launcher. Every start first runs setup_player.py (fixes the game's paths for this folder).
set "HERE=%~dp0"
where python >nul 2>&1
if errorlevel 1 (
    echo Python 3 was not found. Install it from https://www.python.org/downloads/ ^(tick "Add python.exe to PATH" and keep tcl/tk^), then run this again.
    pause
    exit /b 1
)
python -I "%HERE%setup_player.py"
if errorlevel 1 (
    pause
    exit /b 1
)
where pythonw >nul 2>&1
if errorlevel 1 (
    python -I "%HERE%Launcher\launcher_gui\DarkfallLauncher.pyw"
) else (
    start "" pythonw -I "%HERE%Launcher\launcher_gui\DarkfallLauncher.pyw"
)
"""

INSTALL_BAT = r"""@echo off
rem Darkfall Infinite - setup only (PLAY.bat does the same before it starts the launcher).
set "HERE=%~dp0"
python -I "%HERE%setup_player.py"
echo.
echo Done. Start the game with PLAY.bat.
pause
"""

SERVE_GATE_TXT = r"""The web gate serves the PUBLISHED patch root {published} under /patch/ (clanweb patchRoot=..., stack.ps1):
the launcher fetches {patch_url}manifest.json and {patch_url}files/<path> over HTTPS with the certificate pinned.
Publish a new patch (after ANY change to the shipped files; no restart needed):
  python -I {src}\publish_patch.py            (python -I {src}\publish_patch.py --check  = is it current?)
Forward / open these TCP ports to this PC ({host}): {game} (game), {web} (clan + journal window, plain HTTP for the game's
browser), {https} (accounts + patches, HTTPS). Nothing else (31xxx stays local). Release checklist: docs\RELEASE_CHECKLIST.md."""

SERVE_OWN_TXT = r"""Serve the content (bodies come straight from your install, nothing is copied; the manifest was built from it):
  python -I {src}\serve_patches.py --root {out}\patchroot --files-root {root} --bind 0.0.0.0 --port {port}
Players use {patch_url} (the launcher: Advanced > Patch URL is pre-filled with it from player_defaults.json)
Open TCP {port} (patch), 21000 (game) and 21080 (clan web) to {host}. docs\OPS_SECURITY.md lists only 21000 and 21080 - the patch port is
an addition; serve_patches has no TLS or auth, so keep it to this one job or put it behind a reverse proxy / a static host."""

PUBLISH_TXT = r"""Darkfall Infinite - publishing this build ({version})
================================================================
Files here
  {zip}            give this to your friends (no game content inside, it fetches that from your patch server)
  patchroot\manifest.json     the content list (hashes of the runtime files, the jre, the jar and data\dev\dfdata)
  patchroot\serverlist.json   what the launcher shows in its server dropdown

{serve}

Rules
  * The manifest hashes the files as they are NOW. If you change anything under Build\All\Bin (the 10 runtime files), test1048.jar,
    jre or data\dev\dfdata, rebuild the manifest (rerun build_player_package.py with --manifest-base patchroot\manifest.json for speed,
    and a NEW --manifest-version) and restart nothing - the server picks up manifest.json on the next request.
  * Never reuse a version string for different content.
  * Two files are deliberately not in the manifest: Build\All\Bin\client.xml (absolute install path, made by setup_player.py) and
    data\dev\dfdata\xml-files\config\configuration_client_dfhost.xml (clan address; shipped in the ZIP).
"""


if __name__ == "__main__":
    sys.exit(main())
