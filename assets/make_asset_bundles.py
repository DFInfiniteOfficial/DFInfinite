"""make_asset_bundles - pack the 64-bit game assets into versioned archives and write assets/manifest.json.

Run it on the machine that HAS the assets (the full workspace), never needed for a normal clone:

    python assets/make_asset_bundles.py --out E:\\asset_out                 pack every bundle, write assets/manifest.json
    python assets/make_asset_bundles.py --out E:\\asset_out --only data64-core,trees64
    python assets/make_asset_bundles.py --list                               show what each bundle would hold (no archives)
    python assets/make_asset_bundles.py --out E:\\asset_out --upload        also copy the archives to the remote (rclone)

    options: --root <workspace>   where the assets are (default: this repository / workspace root)
             --remote <rclone>    upload target (default: DFI_ASSETS_REMOTE, else bundles.json remote_default)
             --max-part-mb N      split a bundle into parts of at most N MB of input (default 4096)

What it does
  - bundles.json says which folders / files go into which bundle (paths relative to the root, the same paths the
    archives hold). Symlinks / junctions are refused. Files are added in sorted order with uid/gid 0 and no owner names.
  - client64-runtime ("reset_engine_configs"): Build/All/bin/*.xml go in with the @DFI_GAME_ROOT@ placeholder
    (dfi_setup.py logic), so this machine's folder never travels; fetch_assets runs dfi_setup.py after unpacking.
  - every archive's SHA-256 and size go into assets/manifest.json (commit that file). Archive names carry the version:
    <bundle>-v<version>[.partNN].tar[.gz]. Bump the version in bundles.json when the content changes.
  - --upload copies with rclone (remote from DFI_ASSETS_REMOTE / dfi.local.env, credentials from your rclone config or
    RCLONE_CONFIG_* environment variables; DFI_RCLONE_CONFIG names a config file, e.g. in DFInfinite_Private). It never
    deletes anything on the remote.
"""
import argparse
import datetime
import fnmatch
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parent
sys.path.insert(0, str(REPO))
try:
    import dfi_paths as dfi  # machine settings (dfi.local.env) - optional
except Exception:  # noqa: BLE001
    dfi = None
import dfi_setup  # noqa: E402  (placeholder logic for the engine configs)

GLOB = re.compile(r"[*?\[]")
# never packed in any bundle: OS litter and crash dumps (a minidump holds process memory)
DEFAULT_EXCLUDE = ["**/Thumbs.db", "**/desktop.ini", "**/*.dmp", "**/hs_err_pid*"]


def setting(name, default=""):
    v = os.environ.get(name, "").strip()
    if not v and dfi is not None:
        v = dfi.setting(name, "")
    return v or default


def match(rel, patterns):
    for p in patterns:
        if fnmatch.fnmatchcase(rel, p) or (p.startswith("**/") and fnmatch.fnmatchcase(rel, p[3:])):
            return True
    return False


def collect(root, bundle):
    """[(rel posix path, Path, size)] of every file in the bundle, sorted; refuses links."""
    files = {}
    excl = DEFAULT_EXCLUDE + bundle.get("exclude", [])
    for inc in bundle["include"]:
        if GLOB.search(inc):
            hits = sorted(root.glob(inc))
        else:
            hits = [root / inc]
        if not hits or not hits[0].exists():
            raise SystemExit(f"[{bundle['name']}] missing: {inc}")
        for h in hits:
            if h.is_symlink() or (os.name == "nt" and h.is_dir() and os.path.isjunction(h)):
                raise SystemExit(f"[{bundle['name']}] link not allowed: {h}")
            walk = [h] if h.is_file() else (p for p in h.rglob("*"))
            for p in walk:
                if p.is_symlink() or (p.is_dir() and os.name == "nt" and os.path.isjunction(p)):
                    raise SystemExit(f"[{bundle['name']}] link not allowed: {p}")
                if not p.is_file():
                    continue
                rel = p.relative_to(root).as_posix()
                if match(rel, excl):
                    continue
                files[rel] = (rel, p, p.stat().st_size)
    return [files[k] for k in sorted(files)]


def split(files, max_bytes):
    parts, cur, size = [], [], 0
    for f in files:
        if cur and size + f[2] > max_bytes:
            parts.append(cur)
            cur, size = [], 0
        cur.append(f)
        size += f[2]
    if cur:
        parts.append(cur)
    return parts


def engine_config_bytes(rel, path, root):
    """Build/All/bin/*.xml with the placeholder instead of this machine's folder."""
    raw = path.read_bytes()
    text = raw.decode("utf-8", "surrogateescape")
    old = dfi_setup.current_root(text)
    if old and old != dfi_setup.TOKEN:
        text = re.sub(re.escape(old), lambda _: dfi_setup.TOKEN, text, flags=re.I)
    game = str((root / "64bit" / "Client").resolve())
    for form in (game, game.replace("\\", "/")):
        if form.lower() in text.lower():
            raise SystemExit(f"{rel}: still holds {form} after the placeholder reset")
    return text.encode("utf-8", "surrogateescape")


def write_archive(dest, fmt, files, root, reset_configs):
    mode = "w:gz" if fmt == "tar.gz" else "w"
    kw = {"compresslevel": 6} if fmt == "tar.gz" else {}
    cfg = re.compile(r"^64bit/Client/Build/All/bin/[^/]+\.xml$", re.I)
    tmp = dest.with_name(dest.name + ".partial")
    with tarfile.open(tmp, mode, format=tarfile.PAX_FORMAT, **kw) as tar:
        for rel, path, _size in files:
            st = path.stat()
            info = tarfile.TarInfo(rel)
            info.mtime = int(st.st_mtime)
            info.mode = 0o755 if st.st_mode & 0o111 else 0o644
            info.uid = info.gid = 0
            info.uname = info.gname = ""
            if reset_configs and cfg.match(rel):
                data = engine_config_bytes(rel, path, root)
                info.size = len(data)
                tar.addfile(info, io.BytesIO(data))
            else:
                info.size = st.st_size
                with path.open("rb") as fh:
                    tar.addfile(info, fh)
    h = hashlib.sha256()
    with tmp.open("rb") as fh:
        for chunk in iter(lambda: fh.read(8 << 20), b""):
            h.update(chunk)
    tmp.replace(dest)
    return h.hexdigest(), dest.stat().st_size


def find_rclone():
    for c in (setting("DFI_RCLONE"), shutil.which("rclone")):
        if c and Path(c).is_file():
            return c
    base = Path(os.environ.get("LOCALAPPDATA", "")) / "Microsoft" / "WinGet" / "Packages"
    if base.is_dir():
        for p in base.glob("Rclone.Rclone*/**/rclone.exe"):
            return str(p)
    raise SystemExit("rclone not found: install it or set DFI_RCLONE to rclone(.exe)")


def rclone_args():
    cfg = setting("DFI_RCLONE_CONFIG")
    return ["--config", cfg] if cfg else []


def main(argv):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", type=Path, default=REPO)
    ap.add_argument("--out", type=Path)
    ap.add_argument("--only", default="")
    ap.add_argument("--list", action="store_true")
    ap.add_argument("--upload", action="store_true")
    ap.add_argument("--remote", default="")
    ap.add_argument("--max-part-mb", type=int, default=4096)
    a = ap.parse_args(argv)
    root = a.root.resolve()
    spec = json.loads((HERE / "bundles.json").read_text(encoding="utf-8"))
    only = {x.strip() for x in a.only.split(",") if x.strip()}
    bundles = [b for b in spec["bundles"] if not only or b["name"] in only]
    if only - {b["name"] for b in bundles}:
        raise SystemExit(f"unknown bundle(s): {', '.join(sorted(only - {b['name'] for b in bundles}))}")
    remote = a.remote or setting("DFI_ASSETS_REMOTE") or spec["remote_default"]

    if a.list:
        total = 0
        for b in bundles:
            files = collect(root, b)
            n = sum(f[2] for f in files)
            total += n
            parts = len(split(files, a.max_part_mb << 20))
            print(f"{b['name']:<30} v{b['version']}  {len(files):>7} files  {n / 2**20:>10,.1f} MB  {parts} part(s)"
                  f"{'  (optional)' if b.get('optional') else ''}")
        print(f"{'total':<30}      {total / 2**20:>20,.1f} MB (before compression)")
        return 0

    if not a.out:
        raise SystemExit("--out <folder> is required (outside the repository)")
    out = a.out.resolve()
    if str(out).lower().startswith(str(REPO).lower() + os.sep) or out == REPO:
        raise SystemExit("--out must be outside the repository")
    out.mkdir(parents=True, exist_ok=True)
    man_path = HERE / "manifest.json"
    manifest = json.loads(man_path.read_text(encoding="utf-8")) if man_path.is_file() else {}
    by_name = {b["name"]: b for b in manifest.get("bundles", [])}
    for b in bundles:
        files = collect(root, b)
        groups = split(files, a.max_part_mb << 20)
        ext = ".tar.gz" if b["format"] == "tar.gz" else ".tar"
        parts = []
        for i, g in enumerate(groups, 1):
            obj = f"{b['name']}-v{b['version']}" + (f".part{i:02d}" if len(groups) > 1 else "") + ext
            print(f"packing {obj}: {len(g)} files, {sum(f[2] for f in g) / 2**20:,.1f} MB ...", flush=True)
            sha, size = write_archive(out / obj, b["format"], g, root, b.get("reset_engine_configs", False))
            parts.append({"object": obj, "sha256": sha, "size": size, "files": len(g),
                          "unpacked_bytes": sum(f[2] for f in g)})
            print(f"  {obj}  {size / 2**20:,.1f} MB  sha256 {sha}")
        by_name[b["name"]] = {
            "name": b["name"], "version": b["version"], "optional": bool(b.get("optional")),
            "description": b.get("description", ""), "format": b["format"],
            "prefixes": sorted({GLOB.split(i)[0].rsplit("/", 1)[0] if GLOB.search(i) else i for i in b["include"]}),
            "engine_configs": bool(b.get("reset_engine_configs")), "parts": parts}
    order = [b["name"] for b in spec["bundles"]]
    manifest = {
        "_comment": "Generated by assets/make_asset_bundles.py - do not edit. fetch_assets.ps1 / fetch_assets.py read it.",
        "format": 1,
        "generated_utc": datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat(),
        "remote_default": spec["remote_default"],
        "bundles": [by_name[n] for n in order if n in by_name]}
    man_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {man_path}")

    if a.upload:
        rc = find_rclone()
        for b in bundles:
            for p in by_name[b["name"]]["parts"]:
                cmd = [rc, *rclone_args(), "copyto", str(out / p["object"]), f"{remote.rstrip('/')}/{p['object']}",
                       "--progress", "--s3-chunk-size", "64M"]
                print("upload:", p["object"], "->", remote)
                if subprocess.run(cmd).returncode != 0:
                    raise SystemExit(f"upload failed: {p['object']}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
