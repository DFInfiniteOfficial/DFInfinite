r"""Darkfall Infinite ARENA test launcher (2026-10-23) - a small console program next to the normal launcher.

It reuses the player's EXISTING Darkfall Infinite game library (the one the normal launcher installed: %LOCALAPPDATA%\
DarkfallInfinite\Library, or the "library_dir" in %APPDATA%\DarkfallLauncher\settings.json), with the normal launcher's own,
tested code (Source\launcher_qt\delivery.py, launch_logic.py, Source\launcher_gui\launcher_core.py):
  1. account: log in / create an account on the ARENA server (its own accounts; HTTPS, certificate pinned)
  2. sync: the arena server's play folder  <library>\servers\<VPS address>_22000\game  = the official signed game files (already
     in the library: nothing to download) + the arena server's DATA (~13 MB: the arena tile, its stalls and stones, sea tiles)
  3. play: the game from that play folder, with THIS package's arena New UI (arena_ui\: the official New UI + the arena hooks)
     in front of the jar instead of the play folder's own override\.
It never writes the normal launcher's settings, never touches the main server's play folder, and keeps its own log folder
(%APPDATA%\DarkfallArenaTest). The game keeps its settings per server (srv-<VPS address>_22000), so the main server's action
bars and options are not touched. If no library exists yet, step 2 installs the official game files first (~9.5 GB).
The arena's address: arena_server.json next to the program (build_package.sh writes it from DFI_VPS_HOST); run from the
workspace without that file, DFI_VPS_HOST (environment or dfi.local.env) fills in @DFI_VPS_HOST@; neither = it stops.
"""
import getpass
import json
import os
import sys
import threading
import time

APP = "DarkfallArenaTest"
os.environ["DARKFALL_LAUNCHER_HOME"] = os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), APP)
FROZEN = bool(getattr(sys, "frozen", False))
HERE = os.path.dirname(sys.executable if FROZEN else os.path.abspath(__file__))
if not FROZEN:   # run from the workspace: the launcher modules sit in 32bit\Client\Launcher / Patcher
    import pathlib
    sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
    import dfi_paths as dfi
    for p in (dfi.LAUNCHER32 / "launcher_qt", dfi.LAUNCHER32 / "launcher_gui", dfi.PATCHER32, dfi.LAUNCHER32 / "launcher",
              dfi.SERVER_TOOLS32 / "player_package"):
        p = str(p)
        if p not in sys.path:
            sys.path.insert(0, p)

import launch_logic as L      # noqa: E402
import launcher_core as core  # noqa: E402
import delivery as D          # noqa: E402
import api_client             # noqa: E402

CONFIG = os.path.join(HERE, "arena_server.json")
DEFAULT_CFG = {"name": "Darkfall Infinite Arena", "address": "@DFI_VPS_HOST@:22000",
               "tls_pin": "3B77586C7DA7F8FAA55E9368F56392E628EEBE64DBED2A9F0C8E400931B4548D"}


def say(t=""):
    print(t, flush=True)


def main_settings():
    """The normal launcher's settings, READ ONLY (library_dir, official source); never saved by this program."""
    p = os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), "DarkfallLauncher", "settings.json")
    try:
        with open(p, "r", encoding="utf-8") as f:
            s = json.load(f)
    except Exception:
        s = {}
    keep = {}
    for k in ("library_dir", "official_url", "official_pin", "java_path", "xmx", "xms"):
        if s.get(k):
            keep[k] = s[k]
    return keep


SCRIPTED = []   # --dry-run ACCOUNT PASSWORD_FILE: answers for the prompts (test only: log in, sync, print the command, start nothing)
DRY = False


def ask(prompt, secret=False):
    if SCRIPTED:
        return SCRIPTED.pop(0)
    if DRY:
        sys.exit(0)
    try:
        return (getpass.getpass(prompt) if secret else input(prompt)).strip()
    except (EOFError, KeyboardInterrupt):
        say()
        sys.exit(1)


def progress_printer():
    last = [0.0, ""]

    def cb(*a):
        if a and isinstance(a[0], dict):
            d = a[0]
            txt = str(d.get("phase", ""))
            if d.get("files_total"):
                txt += "  %d / %d files" % (d.get("files", 0), d["files_total"])
            if d.get("bytes_total"):
                txt += "  %.0f / %.0f MB" % (d.get("bytes", 0) / 1e6, d["bytes_total"] / 1e6)
        else:
            txt = " ".join(str(x) for x in a if x is not None and not callable(x))
        now = time.time()
        if txt != last[1] and now - last[0] > 3:
            last[0], last[1] = now, txt
            say("   " + txt[:110])
    return cb


def main():
    cfg = dict(DEFAULT_CFG)
    try:
        with open(CONFIG, "r", encoding="utf-8") as f:
            cfg.update(json.load(f))
    except Exception:
        pass
    if "@DFI_VPS_HOST@" in cfg["address"]:   # [2026-10-30] no address in the source: arena_server.json or DFI_VPS_HOST
        vps = os.environ.get("DFI_VPS_HOST") or ("" if FROZEN else dfi.setting("DFI_VPS_HOST"))
        if not vps:
            say("The arena server's address is not set: put arena_server.json next to this program, or set DFI_VPS_HOST.")
            return 2
        cfg["address"] = cfg["address"].replace("@DFI_VPS_HOST@", vps.strip())
    os.makedirs(os.environ["DARKFALL_LAUNCHER_HOME"], exist_ok=True)
    ui = os.environ.get("DFI_ARENA_UI") or os.path.join(HERE, "arena_ui")
    say("=" * 70)
    say(" %s - test launcher" % cfg["name"])
    say(" server %s (certificate pinned)" % cfg["address"])
    say("=" * 70)
    if not os.path.isfile(os.path.join(ui, "DfUiArena.class")):
        say("The arena_ui folder is missing next to this program. Unpack the whole zip.")
        ask("Press Enter to close.")
        return 1
    s = dict(core.DEFAULT_SETTINGS)
    s.update(main_settings())
    addr = L.parse_address(cfg["address"], tls_pin=cfg["tls_pin"])
    api = api_client.ApiClient(addr.api_base, opener=addr.opener())
    try:
        st = api.status()
        say(" server: %s, %s player(s) online" % ("ONLINE" if st.get("frontend") == "up" else "game server DOWN", st.get("online", "?")))
        if st.get("motd"):
            say(" " + str(st.get("motd"))[:200])
    except Exception as e:
        say(" The arena server does not answer: %s" % e)
        ask("Press Enter to close.")
        return 1
    say()
    say(" Arena accounts are separate from the main server's accounts.")
    while True:
        c = ask(" [L] log in   [C] create an arena account   [Q] quit : ").lower()
        if c == "q":
            return 0
        if c == "c":
            u = ask(" new account name (3-16 letters, digits, _): ")
            p1 = ask(" password (8-64 characters): ", True)
            p2 = ask(" password again: ", True)
            if p1 != p2:
                say(" The passwords differ.")
                continue
            try:
                api.register(u, p1, "")
                say(" Account '%s' created. Now log in with it." % u)
            except Exception as e:
                say(" Not created: %s" % e)
            continue
        if c != "l":
            continue
        u = ask(" account: ")
        pw = ask(" password: ", True)
        try:
            r = api.login(u, pw)
        except Exception as e:
            say(" Login failed: %s" % e)
            continue
        account = r.get("account") or u
        chars = r.get("characters") or []
        cid = 0
        if chars:
            say(" characters:")
            for i, ch in enumerate(chars, 1):
                say("   %d) %s" % (i, ch.get("name") or ch.get("id")))
            if r.get("canCreate", True):
                say("   N) create a new character")
            pick = ask(" pick: ").lower()
            if pick != "n":
                try:
                    cid = int(chars[int(pick) - 1]["id"])
                except Exception:
                    say(" not a choice")
                    continue
        say()
        say(" Syncing the arena game files (first time: links the game you already have + ~13 MB arena data) ...")
        try:
            res = D.sync_server(s, addr, progress_printer())
        except Exception as e:
            say(" Sync failed: %s" % e)
            ask(" Press Enter to close.")
            return 1
        play = res["play"]
        say(" game folder: %s (downloaded %s file(s))" % (play, res.get("downloaded", "?")))
        eff = dict(s)
        eff.update({"install_dir": play, "override_dir": ui, "character_id": cid, "java_path": ""})
        probs = core.check_install(eff)
        if probs:
            say(" The game folder is not complete: " + "; ".join(probs))
            ask(" Press Enter to close.")
            return 1
        done = threading.Event()
        rc = {}

        def on_event(kind, text):
            if kind in ("started", "error", "exited"):
                say(" game %s %s" % (kind, text or ""))
            if kind in ("exited", "error"):
                rc["k"] = kind
                done.set()
        logdir = os.environ["DARKFALL_LAUNCHER_HOME"]
        if DRY:
            cmd, cwd = core.command_from_settings(eff)
            say(" DRY RUN - would start: %s" % " ".join(cmd))
            say(" cwd %s, SFBASE %s" % (cwd, core.client_env(play).get("SFBASE")))
            return 0
        sess = core.ClientSession(eff, addr.server_entry(), account, pw, on_event,
                                  stdout_path=os.path.join(logdir, "client_stdout.log"))
        say(" Starting the game (keep this window open while you play) ...")
        sess.start()
        done.wait()
        say(" The game closed. Log: %s" % os.path.join(logdir, "client_stdout.log"))
        if ask(" Play again? [y/N] ").lower() != "y":
            return 0


if __name__ == "__main__":
    if len(sys.argv) >= 4 and sys.argv[1] == "--dry-run":
        DRY = True
        with open(sys.argv[3], "r", encoding="utf-8") as f:
            SCRIPTED[:] = ["l", sys.argv[2], f.readline().strip(), "1"]
    sys.exit(main() or 0)
