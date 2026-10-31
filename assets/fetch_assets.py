"""fetch_assets - download, verify (SHA-256) and unpack the 64-bit game assets listed in assets/manifest.json.

Twin of fetch_assets.ps1 (same options, same result). Python 3.12+, rclone.

    python assets/fetch_assets.py                    every non-optional bundle that is not installed yet
    python assets/fetch_assets.py --list             what the manifest offers and what is installed
    python assets/fetch_assets.py --only trees64,toolchain64
    python assets/fetch_assets.py --all              also the optional bundles (data64-sfad)
    options: --force (download + unpack again), --keep (keep the archives in the cache), --verify-only (check cached
             archives, unpack nothing), --cache <dir> (default DFI_ASSETS_CACHE, else <repo>/.assets_cache),
             --remote <rclone remote:path> (default DFI_ASSETS_REMOTE, else the manifest's remote_default)

Credentials are never in the repository: rclone reads its own config (the remote named in DFI_ASSETS_REMOTE, default
"r2:"), or DFI_RCLONE_CONFIG names a config file (e.g. in DFInfinite_Private), or RCLONE_CONFIG_R2_* environment
variables define it. DFI_* settings may also come from dfi.local.env (dfi_paths). Installed state: <repo>/.assets_state.json.
"""
import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tarfile
from pathlib import Path, PurePosixPath

HERE = Path(__file__).resolve().parent
REPO = HERE.parent
sys.path.insert(0, str(REPO))
try:
    import dfi_paths as dfi
except Exception:  # noqa: BLE001
    dfi = None
STATE = REPO / ".assets_state.json"


def setting(name, default=""):
    v = os.environ.get(name, "").strip()
    if not v and dfi is not None:
        v = dfi.setting(name, "")
    return v or default


def find_rclone():
    for c in (setting("DFI_RCLONE"), shutil.which("rclone")):
        if c and Path(c).is_file():
            return c
    base = Path(os.environ.get("LOCALAPPDATA", "")) / "Microsoft" / "WinGet" / "Packages"
    if base.is_dir():
        for p in base.glob("Rclone.Rclone*/**/rclone.exe"):
            return str(p)
    raise SystemExit("rclone not found: install it (winget install Rclone.Rclone) or set DFI_RCLONE")


def sha256(path):
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(8 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def load_state():
    try:
        return json.loads(STATE.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def save_state(state):
    tmp = STATE.with_suffix(".tmp")
    tmp.write_text(json.dumps(state, indent=2) + "\n", encoding="utf-8")
    tmp.replace(STATE)


def check_members(tar, prefixes, obj):
    """every member a plain file / folder inside one of the bundle's folders; no absolute paths, no '..', no links"""
    for m in tar.getmembers():
        p = PurePosixPath(m.name)
        if p.is_absolute() or ".." in p.parts or ":" in m.name or "\\" in m.name:
            raise SystemExit(f"{obj}: unsafe path {m.name!r}")
        if not (m.isfile() or m.isdir()):
            raise SystemExit(f"{obj}: not a plain file: {m.name!r}")
        if not any(m.name == x or m.name.startswith(x + "/") for x in prefixes):
            raise SystemExit(f"{obj}: {m.name!r} is outside {prefixes}")


def main(argv):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--only", default="")
    ap.add_argument("--all", action="store_true")
    ap.add_argument("--list", action="store_true")
    ap.add_argument("--force", action="store_true")
    ap.add_argument("--keep", action="store_true")
    ap.add_argument("--verify-only", action="store_true")
    ap.add_argument("--cache", default="")
    ap.add_argument("--remote", default="")
    a = ap.parse_args(argv)
    man = json.loads((HERE / "manifest.json").read_text(encoding="utf-8"))
    if not man.get("bundles"):
        raise SystemExit("assets/manifest.json lists no bundles yet (run make_asset_bundles.py on the asset machine)")
    state = load_state()
    only = {x.strip() for x in a.only.split(",") if x.strip()}
    unknown = only - {b["name"] for b in man["bundles"]}
    if unknown:
        raise SystemExit(f"unknown bundle(s): {', '.join(sorted(unknown))}")
    if a.list:
        for b in man["bundles"]:
            size = sum(p["size"] for p in b["parts"])
            have = state.get(b["name"], {}).get("version")
            print(f"{b['name']:<30} v{b['version']}  {size / 2**20:>10,.1f} MB  {len(b['parts'])} part(s)"
                  f"{'  optional' if b['optional'] else ''}  installed: {('v%s' % have) if have else 'no'}")
        return 0
    if only:
        pick = [b for b in man["bundles"] if b["name"] in only]
    else:
        pick = [b for b in man["bundles"] if a.all or not b["optional"]]
    remote = (a.remote or setting("DFI_ASSETS_REMOTE") or man["remote_default"]).rstrip("/")
    cache = Path(a.cache or setting("DFI_ASSETS_CACHE") or (REPO / ".assets_cache")).resolve()
    cache.mkdir(parents=True, exist_ok=True)
    rclone, cfg = None, (["--config", setting("DFI_RCLONE_CONFIG")] if setting("DFI_RCLONE_CONFIG") else [])
    configs_touched = False
    for b in pick:
        want = [p["sha256"] for p in b["parts"]]
        if not a.force and not a.verify_only and state.get(b["name"], {}).get("sha256") == want:
            print(f"{b['name']}: v{b['version']} already installed")
            continue
        for p in b["parts"]:
            f = cache / p["object"]
            if not (f.is_file() and f.stat().st_size == p["size"] and sha256(f) == p["sha256"]):
                if a.verify_only:
                    raise SystemExit(f"{p['object']}: missing or wrong in {cache}")
                rclone = rclone or find_rclone()
                print(f"download {remote}/{p['object']} ({p['size'] / 2**20:,.1f} MB)", flush=True)
                if subprocess.run([rclone, *cfg, "copyto", f"{remote}/{p['object']}", str(f), "--progress"]).returncode:
                    raise SystemExit(f"download failed: {p['object']}")
                got = sha256(f)
                if f.stat().st_size != p["size"] or got != p["sha256"]:
                    f.unlink(missing_ok=True)
                    raise SystemExit(f"{p['object']}: SHA-256 mismatch (got {got}, manifest {p['sha256']}); removed")
            print(f"  {p['object']}: SHA-256 ok")
        if a.verify_only:
            continue
        for p in b["parts"]:
            f = cache / p["object"]
            with tarfile.open(f, "r:*") as tar:
                check_members(tar, b["prefixes"], p["object"])
                tar.extractall(REPO, filter="data")
            print(f"  unpacked {p['object']} ({p['files']} files)")
            if not a.keep:
                f.unlink()
        state[b["name"]] = {"version": b["version"], "sha256": want}
        save_state(state)
        configs_touched |= bool(b.get("engine_configs"))
    if configs_touched:
        subprocess.run([sys.executable, "-I", str(REPO / "dfi_setup.py")], check=False)
    print("assets: done")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
