r"""Build a patch manifest (manifest.json) of a Darkfall 1.0 client install.

Walks the include roots (default: Build/All/Bin, Build/All/test1048.jar, jre, data/dev/dfdata) below
--root, skips the exclude patterns (logs, Source, docs, *.log, *_backup*, ...), and records for every
file its relative path, size, SHA-256 and - for files >= --chunk-threshold - one SHA-256 per
--chunk-size chunk, so a changed 500 MB archive only costs the changed chunks on the player's side.

Examples (PowerShell, from anywhere):
  python -I 32bit\Client\Patcher\build_manifest.py --version 2026.10.20-1 --out C:\patchroot\manifest.json
  python -I ...\build_manifest.py --root 32bit\Client\Game --include data/dfdata_0000.sfad --dry-run
  python -I ...\build_manifest.py --base C:\patchroot\manifest.json --version 2026.10.21-1 --out new.json --delta-out delta.json
  python -I ...\build_manifest.py --base old.json --reuse-unchanged ...   (skip hashing files whose size+mtime match old.json)

--dry-run walks and counts but hashes nothing and writes nothing.
"""
import argparse
import concurrent.futures
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import patchlib as pl  # noqa: E402


def walk(root, includes, excludes, quiet=False):
    """Yield (relpath, size, mtime_ns) for every regular file below the include roots, minus excludes."""
    for inc in includes:
        inc_rel = pl.norm_rel(inc)
        top = os.path.join(root, inc_rel.replace("/", os.sep))
        if os.path.isfile(top):
            if not pl.is_excluded(inc_rel, excludes):
                st = os.stat(top)
                yield inc_rel, st.st_size, st.st_mtime_ns
            continue
        if not os.path.isdir(top):
            if not quiet:
                print("warning: include root not found: %s" % top, file=sys.stderr)
            continue
        stack = [(top, inc_rel)]
        while stack:
            d, drel = stack.pop()
            try:
                with os.scandir(d) as it:
                    for e in it:
                        rel = drel + "/" + e.name
                        if pl.is_excluded(rel, excludes):
                            continue
                        try:
                            if e.is_dir(follow_symlinks=False):
                                stack.append((e.path, rel))
                            elif e.is_file(follow_symlinks=False):
                                st = e.stat(follow_symlinks=False)
                                yield rel, st.st_size, st.st_mtime_ns
                        except OSError as ex:
                            print("warning: %s: %s" % (e.path, ex), file=sys.stderr)
            except OSError as ex:
                print("warning: %s: %s" % (d, ex), file=sys.stderr)


def delta(base, new):
    """Compare two manifests' file dicts. Returns dict with added/changed/removed/unchanged lists."""
    bf, nf = base["files"], new["files"]
    added = sorted(p for p in nf if p not in bf)
    removed = sorted(p for p in bf if p not in nf)
    changed, unchanged = [], []
    for p, ent in nf.items():
        if p in bf:
            (changed if bf[p]["sha256"] != ent["sha256"] else unchanged).append(p)
    changed.sort()
    unchanged.sort()
    return {"added": added, "changed": changed, "removed": removed, "unchanged": unchanged}


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default=os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "Game")),
                    help="install root (default: the Game folder beside this Patcher folder, Client\\Game)")
    ap.add_argument("--include", action="append", help="include root (dir or file) relative to --root; repeatable; "
                    "default: " + ", ".join(pl.DEFAULT_INCLUDES))
    ap.add_argument("--exclude", action="append", help="extra exclude pattern (fnmatch, case-insensitive, matched "
                    "against the relative path and each component); repeatable. Defaults: " + ", ".join(pl.DEFAULT_EXCLUDES))
    ap.add_argument("--no-default-excludes", action="store_true")
    ap.add_argument("--version", default=time.strftime("%Y.%m.%d-%H%M"), help="version string (default: date-time)")
    ap.add_argument("--out", default="manifest.json", help="output manifest path (default ./manifest.json)")
    ap.add_argument("--files-base", default="files/", help="where the file bodies live relative to the manifest URL (default files/)")
    ap.add_argument("--chunk-size", type=int, default=pl.DEFAULT_CHUNK_SIZE)
    ap.add_argument("--chunk-threshold", type=int, default=pl.DEFAULT_CHUNK_THRESHOLD,
                    help="files at least this big get per-chunk hashes (default 8 MiB)")
    ap.add_argument("--workers", type=int, default=max(4, (os.cpu_count() or 4)), help="hashing threads")
    ap.add_argument("--base", help="previous manifest: print a delta summary against it (and see --delta-out, --reuse-unchanged)")
    ap.add_argument("--delta-out", help="write the delta (added/changed/removed lists) as JSON here")
    ap.add_argument("--reuse-unchanged", action="store_true",
                    help="with --base: do not re-hash files whose size and mtime equal the base entry (fast rebuilds)")
    ap.add_argument("--dry-run", action="store_true", help="walk and count only; no hashing, no output file")
    ap.add_argument("--quiet", action="store_true")
    a = ap.parse_args()

    root = os.path.abspath(a.root)
    includes = a.include or pl.DEFAULT_INCLUDES
    excludes = ([] if a.no_default_excludes else list(pl.DEFAULT_EXCLUDES)) + (a.exclude or [])
    if a.chunk_size <= 0 or a.chunk_threshold < a.chunk_size:
        sys.exit("--chunk-threshold must be >= --chunk-size > 0")

    base = None
    if a.base:
        base = pl.load_manifest_file(a.base)
        if a.reuse_unchanged and base.get("chunk_size") != a.chunk_size:
            sys.exit("--reuse-unchanged needs the same --chunk-size as the base manifest (%s)" % base.get("chunk_size"))

    t0 = time.time()
    entries = list(walk(root, includes, excludes))
    t_walk = time.time() - t0
    total = sum(s for _, s, _ in entries)
    if not a.quiet:
        print("walked %d files, %s in %.1fs (root %s)" % (len(entries), pl.human(total), t_walk, root))
    if a.dry_run:
        for rel, size, _ in entries[:20]:
            print("  %10d  %s" % (size, rel))
        if len(entries) > 20:
            print("  ... %d more" % (len(entries) - 20))
        print("dry run: nothing hashed, nothing written")
        return

    files = {}
    reused = 0
    todo = []
    for rel, size, mt in entries:
        if a.reuse_unchanged and base is not None:
            b = base["files"].get(rel)
            if b and b.get("size") == size and b.get("mtime_ns") == mt and b.get("sha256"):
                files[rel] = {"size": size, "sha256": b["sha256"], "mtime_ns": mt}
                if b.get("chunks") is not None:
                    files[rel]["chunks"] = b["chunks"]
                reused += 1
                continue
        todo.append((rel, size, mt))

    # Hash big files first so the pool stays busy at the end.
    todo.sort(key=lambda t: -t[1])
    done_bytes = [0]
    last = [time.time()]

    def job(item):
        rel, size, mt = item
        path = os.path.join(root, rel.replace("/", os.sep))
        s, h, ch = pl.hash_file(path, a.chunk_size, a.chunk_threshold, size=size)
        ent = {"size": s, "sha256": h, "mtime_ns": mt}
        if ch is not None:
            ent["chunks"] = ch
        return rel, ent

    t1 = time.time()
    with concurrent.futures.ThreadPoolExecutor(max_workers=a.workers) as ex:
        for rel, ent in ex.map(job, todo, chunksize=16):
            files[rel] = ent
            done_bytes[0] += ent["size"]
            if not a.quiet and time.time() - last[0] > 5:
                last[0] = time.time()
                print("  hashed %d/%d files, %s" % (len(files) - reused, len(todo), pl.human(done_bytes[0])))
    t_hash = time.time() - t1

    manifest = {
        "format": pl.MANIFEST_FORMAT,
        "version": a.version,
        "created": pl.utc_now(),
        "chunk_size": a.chunk_size,
        "chunk_threshold": a.chunk_threshold,
        "files_base": a.files_base,
        "roots": [pl.norm_rel(i) for i in includes],
        "excludes": excludes,
        "file_count": len(files),
        "total_size": sum(e["size"] for e in files.values()),
        "files": files,
    }
    out = os.path.abspath(a.out)
    os.makedirs(os.path.dirname(out) or ".", exist_ok=True)
    pl.dump_manifest(manifest, out)
    chunked = sum(1 for e in files.values() if "chunks" in e)
    if not a.quiet:
        print("hashed %d files (%s) in %.1fs%s; %d files carry chunk hashes" % (
            len(todo), pl.human(done_bytes[0]), t_hash, (", reused %d from base" % reused) if reused else "", chunked))
        print("wrote %s: version %s, %d files, %s, total %.1fs" % (
            out, a.version, len(files), pl.human(manifest["total_size"]), time.time() - t0))

    if base is not None:
        d = delta(base, manifest)
        dl = sum(files[p]["size"] for p in d["added"] + d["changed"])
        print("delta vs %s (version %s): %d added, %d changed, %d removed, %d unchanged; %s to download whole" % (
            a.base, base.get("version"), len(d["added"]), len(d["changed"]), len(d["removed"]), len(d["unchanged"]), pl.human(dl)))
        if a.delta_out:
            d["base_version"] = base.get("version")
            d["version"] = a.version
            pl.dump_manifest(d, os.path.abspath(a.delta_out))
            print("wrote delta %s" % a.delta_out)


if __name__ == "__main__":
    main()
