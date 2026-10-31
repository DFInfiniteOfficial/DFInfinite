r"""Darkfall Infinite - first-run / every-run setup for the player package (Python 3, standard library only).

Run by PLAY.bat / INSTALL.bat as:  python -I setup_player.py
Idempotent and quiet when nothing changes. It never deletes anything.

What it does
  1. Build\All\Bin\client.xml  <- Build\All\Bin\client.xml.template with @INSTALL_ROOT@ replaced by the folder this
     file sits in. The native client reads client.xml for its log folder and file paths, and those are absolute.
     (client.xml is deliberately NOT in the patch manifest, so the patcher never puts the owner's paths back.)
  2. creates <root>\data (the client writes data\client_<n>.log there).
  3. %APPDATA%\DarkfallLauncher\settings.json: install_dir, override_dir, patch_url (only when still empty),
     last_server (only when still empty). Account / password / other keys are kept as they are.
  4. %APPDATA%\DarkfallLauncher\serverlist.cache.json: seeded from serverlist.json when no cache exists yet, so the
     server is in the dropdown even before the patch server has been reached.
Options: --check (print what would change, write nothing).
"""
import json
import os
import sys
from xml.sax.saxutils import escape

ROOT = os.path.normpath(os.path.dirname(os.path.abspath(__file__)))
TOKEN = "@INSTALL_ROOT@"


def read_json(path, default):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return default


def write_atomic(path, data, binary=False):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "wb" if binary else "w", **({} if binary else {"encoding": "utf-8", "newline": ""})) as f:
        f.write(data)
    os.replace(tmp, path)


def main(root=None, check=None):
    """root: the install folder (default: the folder this file sits in; the frozen launcher exe passes its install)."""
    ROOT = os.path.normpath(root) if root else globals()["ROOT"]
    if check is None:
        check = "--check" in sys.argv[1:]
    changed = []
    problems = []

    if " " in ROOT or any(c in ROOT for c in "&%^!"):
        problems.append("the install folder %r has a space or a shell character in it; the native client has not been "
                        "tested with that. Move the folder to something like C:\\DarkfallInfinite." % ROOT)
    low = ROOT.lower()
    if "\\program files" in low or "\\onedrive" in low:
        problems.append("install under C:\\Program Files or OneDrive is not recommended (the game writes logs next to itself).")

    defaults = read_json(os.path.join(ROOT, "player_defaults.json"), {})

    # 1. client.xml
    bin_dir = os.path.join(ROOT, "Build", "All", "Bin")
    tmpl = os.path.join(bin_dir, "client.xml.template")
    out = os.path.join(bin_dir, "client.xml")
    if os.path.isfile(tmpl):
        with open(tmpl, "r", encoding="utf-8", newline="") as f:
            text = f.read()
        text = text.replace(TOKEN, escape(ROOT, {"'": "&apos;", '"': "&quot;"}))
        old = None
        try:
            with open(out, "r", encoding="utf-8", newline="") as f:
                old = f.read()
        except OSError:
            pass
        if old != text:
            changed.append("client.xml (paths -> %s)" % ROOT)
            if not check:
                write_atomic(out, text)
    else:
        problems.append("Build\\All\\Bin\\client.xml.template is missing - is this the whole package?")

    # 2. data folder
    datadir = os.path.join(ROOT, "data")
    if not os.path.isdir(datadir):
        changed.append("data\\ folder")
        if not check:
            os.makedirs(datadir, exist_ok=True)

    # 3. launcher settings
    appdir = os.environ.get("DARKFALL_LAUNCHER_HOME") or os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), "DarkfallLauncher")
    spath = os.path.join(appdir, "settings.json")
    s = read_json(spath, {})
    if not isinstance(s, dict):
        s = {}
    want = dict(s)
    want["install_dir"] = ROOT
    ov = os.path.join(ROOT, "override")
    want["override_dir"] = ov if os.path.isdir(ov) and os.listdir(ov) else ""
    if not want.get("patch_url") and defaults.get("patch_url"):
        want["patch_url"] = defaults["patch_url"]
    if not want.get("tls_pin") and defaults.get("tls_pin"):
        want["tls_pin"] = defaults["tls_pin"]          # the web gate's certificate (HTTPS patches + account API)
    if not want.get("last_server") and defaults.get("server_name"):
        want["last_server"] = defaults["server_name"]
    if want != s:
        changed.append("launcher settings (%s)" % spath)
        if not check:
            write_atomic(spath, json.dumps(want, indent=1, sort_keys=True))

    # 4. server list cache
    cpath = os.path.join(appdir, "serverlist.cache.json")
    if not os.path.isfile(cpath):
        servers = read_json(os.path.join(ROOT, "serverlist.json"), None)
        if isinstance(servers, list) and servers:
            changed.append("server list cache")
            if not check:
                write_atomic(cpath, json.dumps(servers, indent=1))

    for p in problems:
        print("WARNING:", p)
    if changed:
        print(("would set up: " if check else "set up: ") + "; ".join(changed))
    return 1 if (problems and any("missing" in p for p in problems)) else 0


if __name__ == "__main__":
    sys.exit(main())
