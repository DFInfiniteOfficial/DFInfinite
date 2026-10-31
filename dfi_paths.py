"""dfi_paths - workspace paths and machine settings for Python scripts.

Import it from any script in the tree (it finds the root by walking up from the script):

    import sys, pathlib
    sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
    import dfi_paths as dfi

Paths come from this file's own location; machine settings from dfi.local.env (see dfi.local.env.example).
"""
import os
import re
import shutil
from pathlib import Path

ROOT = Path(__file__).resolve().parent

# ---- workspace layout (README.md "Layout")
GAME32 = ROOT / "32bit" / "Client" / "Game"
CLIENT32_SRC = ROOT / "32bit" / "Client" / "Source"
LAUNCHER32 = ROOT / "32bit" / "Client" / "Launcher"
PATCHER32 = ROOT / "32bit" / "Client" / "Patcher"
PUBLISH32 = ROOT / "32bit" / "Client" / "Publish"
WORLDBUILDER32 = ROOT / "32bit" / "Client" / "Worldbuilder"
DFHOST = ROOT / "32bit" / "Server" / "dfhost"
SERVER_TOOLS32 = ROOT / "32bit" / "Server" / "tools"
LINUX32 = ROOT / "32bit" / "Server" / "linux"
ADMIN_PANEL = ROOT / "32bit" / "Server" / "admin_panel"
MASTER_LIST = ROOT / "32bit" / "Server" / "master_list"
LOGWATCH = ROOT / "32bit" / "Server" / "logwatch"
SERVER_DRAFTS = ROOT / "32bit" / "Server" / "server_drafts"
CLIENT64 = ROOT / "64bit" / "Client"
REBUILD64 = ROOT / "64bit" / "Client" / "rebuild64"
SERVER64 = ROOT / "64bit" / "Server"
UNITY = ROOT / "64bit" / "UnityClient"
UNITY_WORLD = ROOT / "64bit" / "UnityClient" / "World"
RESEARCH = ROOT / "Research"
DECOMPILES = ROOT / "Research" / "Decompiles"
NATIVE_DUMPS = ROOT / "Research" / "NativeDumps"
NOTES = ROOT / "Research" / "Notes"
REPORTS64 = ROOT / "Research" / "Reports64"
LOCAL = ROOT / "local"  # untracked machine data (secrets, outputs)

# ---- private folder: secrets + machine settings, kept OUTSIDE the workspace so it never travels with a copy.
# DFI_PRIVATE_DIR (environment), else the folder 'DFInfinite_Private' next to the workspace, else the workspace itself.
PRIVATE = Path(os.environ.get("DFI_PRIVATE_DIR", "").strip() or (ROOT.parent / "DFInfinite_Private"))
if not PRIVATE.is_dir():
    PRIVATE = None

# ---- machine settings: environment variable > dfi.local.env (private folder, else workspace) > default
_LOCAL_ENV = {}
_env_file = PRIVATE / "dfi.local.env" if PRIVATE and (PRIVATE / "dfi.local.env").is_file() else ROOT / "dfi.local.env"
ENV_FILE = _env_file
if _env_file.is_file():
    for _line in _env_file.read_text(encoding="utf-8").splitlines():
        _m = re.match(r"^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$", _line)
        if _m:
            _LOCAL_ENV[_m.group(1)] = re.sub(r"\s+#.*$", "", _m.group(2)).strip()


def setting(name, default=""):
    v = os.environ.get(name, "").strip() or _LOCAL_ENV.get(name, "")
    return v if v else default


def require(name):
    v = setting(name)
    if not v:
        raise SystemExit(f"{name} is not set: add it to {ENV_FILE} (see dfi.local.env.example) "
                         f"or set it as an environment variable")
    return v


SECRETS = Path(setting("DFI_SECRETS_DIR", str((PRIVATE or LOCAL) / "secrets")))
OUT = Path(setting("DFI_OUT_DIR", str(LOCAL / "out")))


# ---- tool detectors (each returns "" when nothing is found)
def jdk8():
    v = setting("DFI_JDK8", os.environ.get("JAVA8_HOME", ""))
    if v:
        return v
    found = []
    for base in filter(None, (os.environ.get("ProgramFiles"), os.environ.get("ProgramFiles(x86)"))):
        for vendor in Path(base).glob("*"):
            for j in vendor.glob("*"):
                if re.match(r"(?i)^(jdk-?8|jdk1\.8|zulu-?8|openjdk-?8)", j.name) and (j / "bin" / "javac.exe").is_file():
                    found.append(j)
    return str(max(found, key=lambda p: p.name)) if found else ""


def unity_editor():
    v = setting("DFI_UNITY_EDITOR")
    if v:
        return v
    p = Path(os.environ.get("ProgramFiles", r"C:\Program Files")) / "Unity" / "Hub" / "Editor" / "6000.0.37f1" / "Editor" / "Unity.exe"
    return str(p) if p.is_file() else ""


def git_home():
    v = setting("DFI_GIT_HOME")
    if v:
        return v
    g = shutil.which("git")
    for d in (Path(g).resolve().parents if g else []):
        if (d / "usr" / "bin" / "bash.exe").is_file():
            return str(d)
    return ""


def python():
    return setting("DFI_PYTHON", shutil.which("python") or "python")


# ---- old absolute / old-layout paths -> this tree (dfi_layout.tsv)
_LAYOUT = []
for _line in (ROOT / "dfi_layout.tsv").read_text(encoding="utf-8").splitlines():
    if _line and not _line.startswith("#"):
        _old, _new = _line.split("\t")[:2]
        _LAYOUT.append((_old, _new))
_LAYOUT.sort(key=lambda e: len(e[0]), reverse=True)

_OLD_ROOTS = [
    (re.compile(r"(?i)^[a-z]:/+DFStandalone0\.(?:31|2)(?=/|$)"), "@32"),
    (re.compile(r"(?i)^[a-z]:/+DFInfinite64(?=/|$)"), "@64"),
    (re.compile(r"(?i)^[a-z]:/+DFUnityWorld(?=/|$)"), "@world"),
    (re.compile(r"(?i)^[a-z]:/+dump_agent(?=/|$)"), "@dump_agent"),
    (re.compile(r"(?i)^[a-z]:/+dump(?=/|$)"), "@dump"),
]


def legacy(path):
    """Map an old absolute path (C:\\DFInfinite64\\data_trees_v1), an old 32-bit relative path
    (Source/server_host/classes) or a workspace-relative path (64bit/Client/data_trees_v1) to a Path in this tree.
    Any other absolute path is returned unchanged."""
    p = str(path).replace("\\", "/")
    key = None
    for rx, tag in _OLD_ROOTS:
        m = rx.match(p)
        if m:
            key = tag + p[m.end():]
            break
    if key is None:
        if re.match(r"^[A-Za-z]:/", p) or p.startswith("/"):
            return Path(path)
        if re.match(r"^(32bit|64bit|Research)(/|$)", p):
            return ROOT / p
        key = "@32/" + p.lstrip("/")
    low = key.lower()
    for old, new in _LAYOUT:
        o = old.rstrip("*").lower()
        hit = low.startswith(o) if old.endswith("*") else (low == o or low.startswith(o + "/"))
        if hit:
            return ROOT / (new + key[len(o):])
    return Path(path)


# ---- engine configs: point Build/All/bin/*.xml at this workspace the first time (dfi_setup.py)
try:
    import dfi_setup as _dfi_setup
    _dfi_setup.ensure()
except Exception as _e:  # never block a script over this; dfi_setup.py --check shows the state
    print(f"dfi_paths: engine config setup skipped ({_e})", file=__import__("sys").stderr)
