"""dfi_setup - write this machine's install folders into the game engine configs (Build/All/bin/*.xml).

The 2015 engine reads absolute paths from its XML configs (java.class.path, log files, the data archive). The workspace ships
them with the placeholder @DFI_GAME_ROOT@; this script replaces it (or the folder a previous run wrote) with the real game
root of this workspace:  32bit/Client/Game for the 32-bit configs, 64bit/Client for the 64-bit ones.

    python dfi_setup.py            fill in this workspace's folders (safe to run again; dfi_paths.ps1 / .py call it when needed)
    python dfi_setup.py --check    exit 1 when a config does not point at this workspace
    python dfi_setup.py --reset    put the placeholder back (do this before handing the workspace to someone else)
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
TOKEN = "@DFI_GAME_ROOT@"
GAME_ROOTS = [ROOT / "32bit" / "Client" / "Game", ROOT / "64bit" / "Client"]
SKIP = re.compile(r"(?i)_original_2015\.xml$")      # the as-shipped 2015 reference config, never used
CLASSPATH = re.compile(r"-Djava\.class\.path=([^'\"]+)['\"]")


def configs(game):
    d = game / "Build" / "All" / "bin"
    return sorted(p for p in d.glob("*.xml") if not SKIP.search(p.name)) if d.is_dir() else []


def current_root(text):
    """the root a config points at now: the placeholder, or its java.class.path value"""
    if TOKEN in text:
        return TOKEN
    m = CLASSPATH.search(text)
    return m.group(1).rstrip("\\/") if m else None


def rewrite(path, target):
    raw = path.read_bytes()
    text = raw.decode("utf-8", "surrogateescape")
    old = current_root(text)
    if old is None or old == target:
        return False
    new = re.sub(re.escape(old), lambda _: target, text, flags=re.I)
    path.write_bytes(new.encode("utf-8", "surrogateescape"))
    return True


def main(argv):
    reset, check = "--reset" in argv, "--check" in argv
    changed, wrong = 0, []
    for game in GAME_ROOTS:
        target = TOKEN if reset else str(game)
        for p in configs(game):
            if check:
                if current_root(p.read_text(encoding="utf-8", errors="replace")) not in (None, str(game)):
                    wrong.append(p)
            elif rewrite(p, target):
                changed += 1
    if check:
        for p in wrong:
            print("not set up for this folder:", p.relative_to(ROOT))
        return 1 if wrong else 0
    print(f"dfi_setup: {changed} engine config(s) {'reset to ' + TOKEN if reset else 'pointed at this workspace'}")
    return 0


def ensure():
    """called by dfi_paths: set the configs up when they do not point at this workspace yet (quiet when nothing to do)"""
    for game in GAME_ROOTS:
        for p in configs(game):
            if current_root(p.read_text(encoding="utf-8", errors="replace")) not in (None, str(game)):
                main([])
                return


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
