r"""Patch a Darkfall 1.0 client install from a manifest (URL or local path).

Verifies every file the manifest lists against the install (--target), downloads only what differs
(whole file, or only the changed chunks of a big file via HTTP Range), verifies the SHA-256 after the
download, writes atomically (temp file + rename) and keeps the replaced files under
<target>\.patch_backup\<version>\ so a bad patch can be rolled back. Files that are not in the manifest
are never touched unless --prune is given (and then they are moved to the backup, not deleted).

Examples (PowerShell):
  python -I 32bit\Client\Patcher\patch_client.py http://127.0.0.1:8080/manifest.json --target C:\Darkfall
  python -I ...\patch_client.py http://host/manifest.json --target C:\Darkfall --verify-only
  python -I ...\patch_client.py http://host/manifest.json --target C:\Darkfall --dry-run
  python -I ...\patch_client.py C:\patchroot\manifest.json --target C:\Darkfall --prune
  python -I ...\patch_client.py --target C:\Darkfall --list-backups
  python -I ...\patch_client.py --target C:\Darkfall --rollback 2026.10.20-1      (or --rollback latest)

Exit codes: 0 = install matches the manifest (after patching), 1 = differences remain / errors,
2 = bad arguments. State: <target>\.patch_state.json (current version); backups carry an index.json.
"""
import argparse
import concurrent.futures
import json
import os
import shutil
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import patchlib as pl  # noqa: E402
import tlspin  # noqa: E402  (https with a pinned self-signed certificate)
import build_manifest  # noqa: E402  (for the directory walk used by --prune)

BACKUP_DIR = ".patch_backup"
STATE_FILE = ".patch_state.json"
TMP_SUFFIX = ".patchtmp"
RETRIES = 3

# every HTTP(S) request of this module goes through _urlopen; main() swaps in a pinned opener for --tls-pin / --tls-known
_urlopen = urllib.request.urlopen


# ----------------------------------------------------------------------------- fetching
class HttpFetcher:
    def __init__(self, files_url, timeout=60):
        self.files_url = files_url if files_url.endswith("/") else files_url + "/"
        self.timeout = timeout
        self.ranges_ok = True

    def url_for(self, rel):
        return self.files_url + urllib.parse.quote(rel)

    def _open(self, rel, headers=None):
        req = urllib.request.Request(self.url_for(rel), headers=headers or {})
        return _urlopen(req, timeout=self.timeout)

    def copy_whole(self, rel, dest_fh, hasher):
        with self._open(rel) as r:
            while True:
                buf = r.read(1024 * 1024)
                if not buf:
                    break
                dest_fh.write(buf)
                hasher.update(buf)

    def read_range(self, rel, start, length):
        """Return bytes [start, start+length) or None if the server does not do ranges."""
        if not self.ranges_ok:
            return None
        with self._open(rel, {"Range": "bytes=%d-%d" % (start, start + length - 1)}) as r:
            if r.status != 206:
                self.ranges_ok = False
                return None
            data = r.read()
        if len(data) != length:
            raise IOError("range %d+%d of %s returned %d bytes" % (start, length, rel, len(data)))
        return data


class FileFetcher:
    def __init__(self, files_dir):
        self.files_dir = files_dir

    def path_for(self, rel):
        return os.path.join(self.files_dir, rel.replace("/", os.sep))

    def copy_whole(self, rel, dest_fh, hasher):
        with open(self.path_for(rel), "rb") as f:
            while True:
                buf = f.read(1024 * 1024)
                if not buf:
                    break
                dest_fh.write(buf)
                hasher.update(buf)

    def read_range(self, rel, start, length):
        with open(self.path_for(rel), "rb") as f:
            f.seek(start)
            data = f.read(length)
        if len(data) != length:
            raise IOError("short range read on %s" % rel)
        return data


def load_manifest(src):
    if src.startswith("http://") or src.startswith("https://"):
        for attempt in range(RETRIES):
            try:
                with _urlopen(src, timeout=60) as r:
                    text = r.read(pl.MAX_MANIFEST_BYTES + 1).decode("utf-8")
                    if len(text) > pl.MAX_MANIFEST_BYTES:
                        raise ValueError("the manifest is larger than %d bytes" % pl.MAX_MANIFEST_BYTES)
                break
            except (urllib.error.URLError, OSError) as ex:
                if attempt == RETRIES - 1 or isinstance(getattr(ex, "reason", ex), tlspin.PinError):
                    raise
                print("manifest fetch failed (%s), retrying" % ex)
                time.sleep(1 + attempt)
        m = pl.load_manifest_text(text)
        base_url = urllib.parse.urljoin(src, m["files_base"])
        return m, ("http", base_url)
    path = os.path.abspath(src)
    m = pl.load_manifest_file(path)
    return m, ("file", os.path.join(os.path.dirname(path), m["files_base"].strip("/").replace("/", os.sep)))


def drop_user_files(m):
    """[settings 2026-10-23] a manifest never replaces a player's settings file (patchlib.USER_FILES); returns the names
    dropped (a correct manifest has none: the build excludes them)."""
    bad = sorted(rel for rel in m["files"] if pl.is_user_file(rel))
    for rel in bad:
        del m["files"][rel]
        print("WARNING: the manifest lists a player settings file; ignored: %s" % rel)
    return bad


# ----------------------------------------------------------------------------- state / backups
def read_json(path, default):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return default


def write_json(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + TMP_SUFFIX
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, indent=1, sort_keys=True)
    os.replace(tmp, path)


def list_backups(target):
    bdir = os.path.join(target, BACKUP_DIR)
    out = []
    if os.path.isdir(bdir):
        for name in os.listdir(bdir):
            idx = read_json(os.path.join(bdir, name, "index.json"), None)
            if idx:
                out.append((name, idx))
    out.sort(key=lambda t: t[1].get("time", ""))
    return out


def backup_dir(target, version):
    """<target>/.patch_backup/<version>, refusing a version that would put it anywhere else (L2-09)."""
    pl.check_version(version)
    root = os.path.abspath(os.path.join(target, BACKUP_DIR))
    d = os.path.abspath(os.path.join(root, version))
    if os.path.commonpath([root, d]) != root or d == root:
        raise ValueError("backup folder escapes %s: %r" % (root, version))
    return d


class Backup:
    """One backup set <target>/.patch_backup/<version>/ with an index.json."""

    def __init__(self, target, version, from_version, dry_run):
        self.target = target
        self.dir = backup_dir(target, version)
        self.index_path = os.path.join(self.dir, "index.json")
        self.dry_run = dry_run
        self.lock = threading.Lock()
        self.index = read_json(self.index_path, None) or {
            "version": version, "from_version": from_version, "time": pl.utc_now(),
            "replaced": [], "added": [], "pruned": []}

    def path_for(self, rel):
        return os.path.join(self.dir, rel.replace("/", os.sep))

    def stash(self, rel, kind):
        """Move the current <target>/<rel> into the backup (kind = replaced|pruned). Keeps an older stash."""
        src = os.path.join(self.target, rel.replace("/", os.sep))
        dst = self.path_for(rel)
        if self.dry_run:
            return
        with self.lock:
            if rel in self.index["replaced"] or rel in self.index["pruned"]:
                # already stashed by an earlier run of this same version: keep the original, drop the current
                if kind == "pruned":
                    os.remove(src)
                return
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            os.replace(src, dst)
            self.index[kind].append(rel)

    def note_added(self, rel):
        if self.dry_run:
            return
        with self.lock:
            if rel not in self.index["added"]:
                self.index["added"].append(rel)

    def save(self):
        if self.dry_run:
            return
        if self.index["replaced"] or self.index["added"] or self.index["pruned"]:
            write_json(self.index_path, self.index)


def rollback(target, version, dry_run):
    backups = list_backups(target)
    if not backups:
        print("no backups under %s" % os.path.join(target, BACKUP_DIR))
        return 1
    if version == "latest":
        version = backups[-1][0]
    match = [idx for name, idx in backups if name == version]
    if not match:
        print("no backup for version %r; have: %s" % (version, ", ".join(n for n, _ in backups)))
        return 1
    idx = match[0]
    bdir = os.path.join(target, BACKUP_DIR, version)   # `version` is an existing folder name from the listing above
    print("%srolling back %s -> %s: restore %d replaced, remove %d added, restore %d pruned" % (
        "dry run: " if dry_run else "", version, idx.get("from_version"), len(idx["replaced"]), len(idx["added"]), len(idx["pruned"])))
    errors = 0
    for rel in idx["replaced"] + idx["pruned"]:
        src = os.path.join(bdir, rel.replace("/", os.sep))
        dst = os.path.join(target, rel.replace("/", os.sep))
        if not os.path.isfile(src):
            print("  missing backup copy: %s" % rel)
            errors += 1
            continue
        print("  restore %s" % rel)
        if not dry_run:
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            os.replace(src, dst)
    for rel in idx["added"]:
        dst = os.path.join(target, rel.replace("/", os.sep))
        print("  remove  %s" % rel)
        if not dry_run and os.path.isfile(dst):
            os.remove(dst)
    if not dry_run and errors == 0:
        shutil.rmtree(bdir, ignore_errors=True)
        state = read_json(os.path.join(target, STATE_FILE), {})
        state["version"] = idx.get("from_version")
        state["rolled_back_from"] = version
        state["time"] = pl.utc_now()
        write_json(os.path.join(target, STATE_FILE), state)
    print("rollback %s" % ("complete" if errors == 0 else "finished with %d error(s)" % errors))
    return 0 if errors == 0 else 1


# ----------------------------------------------------------------------------- verify
def verify_one(target, rel, ent, chunk_size, chunk_threshold):
    """Return (status, bad_chunk_indexes). status: ok | missing | changed."""
    path = os.path.join(target, rel.replace("/", os.sep))
    try:
        st = os.stat(path)
    except OSError:
        return "missing", None
    if not os.path.isfile(path):
        return "missing", None
    size, sha, chunks = pl.hash_file(path, chunk_size, chunk_threshold, size=st.st_size)
    if size == ent["size"] and sha == ent["sha256"]:
        return "ok", None
    bad = None
    want = ent.get("chunks")
    if want and chunks and size == ent["size"] and len(chunks) == len(want):
        bad = [i for i, (h1, h2) in enumerate(zip(chunks, want)) if h1 != h2]
    return "changed", bad


# ----------------------------------------------------------------------------- download
class Patcher:
    def __init__(self, manifest, fetcher, target, backup, args):
        self.m = manifest
        self.fetcher = fetcher
        self.target = target
        self.backup = backup
        self.a = args
        self.lock = threading.Lock()
        self.bytes_downloaded = 0
        self.bytes_by_range = 0
        self.failures = []
        self.done = 0

    def _place(self, rel, tmp, existed):
        dest = os.path.join(self.target, rel.replace("/", os.sep))
        if existed:
            self.backup.stash(rel, "replaced")
        else:
            self.backup.note_added(rel)
        os.replace(tmp, dest)

    def _download_whole(self, rel, ent, tmp):
        import hashlib
        h = hashlib.sha256()
        with open(tmp, "wb") as f:
            self.fetcher.copy_whole(rel, f, h)
        size = os.path.getsize(tmp)
        if size != ent["size"] or h.hexdigest() != ent["sha256"]:
            raise IOError("downloaded %s does not match manifest (size %d/%d, sha %s)" % (rel, size, ent["size"], h.hexdigest()[:12]))
        with self.lock:
            self.bytes_downloaded += size

    def _download_chunks(self, rel, ent, tmp, bad):
        """Copy the local file to tmp, fetch the bad chunks by range. Returns False to ask for a whole download."""
        dest = os.path.join(self.target, rel.replace("/", os.sep))
        shutil.copyfile(dest, tmp)
        cs = self.m["chunk_size"]
        with open(tmp, "r+b") as f:
            for i in bad:
                start = i * cs
                length = min(cs, ent["size"] - start)
                data = self.fetcher.read_range(rel, start, length)
                if data is None:
                    return False
                if pl.hash_bytes(data) != ent["chunks"][i]:
                    raise IOError("chunk %d of %s failed its hash after download" % (i, rel))
                f.seek(start)
                f.write(data)
                with self.lock:
                    self.bytes_downloaded += length
                    self.bytes_by_range += length
        size, sha, _ = pl.hash_file(tmp, cs, self.m["chunk_threshold"])
        if size != ent["size"] or sha != ent["sha256"]:
            raise IOError("%s does not match after chunk patching" % rel)
        return True

    def fetch(self, item):
        rel, ent, status, bad = item
        dest = os.path.join(self.target, rel.replace("/", os.sep))
        tmp = dest + TMP_SUFFIX
        existed = status != "missing"
        use_chunks = (bad is not None and not self.a.no_chunks
                      and len(bad) <= max(1, int(len(ent["chunks"]) * self.a.chunk_ratio)))
        if self.a.dry_run:
            with self.lock:
                if use_chunks:
                    self.bytes_downloaded += sum(min(self.m["chunk_size"], ent["size"] - i * self.m["chunk_size"]) for i in bad)
                    self.bytes_by_range += sum(min(self.m["chunk_size"], ent["size"] - i * self.m["chunk_size"]) for i in bad)
                else:
                    self.bytes_downloaded += ent["size"]
                self.done += 1
            if self.a.verbose:
                print("  would %s %s%s" % ("replace" if existed else "add", rel,
                                           " (%d/%d chunks)" % (len(bad), len(ent["chunks"])) if use_chunks else ""))
            return
        os.makedirs(os.path.dirname(dest) or self.target, exist_ok=True)
        last_err = None
        for attempt in range(RETRIES):
            try:
                ok = False
                if use_chunks and attempt == 0:
                    ok = self._download_chunks(rel, ent, tmp, bad)
                if not ok:
                    self._download_whole(rel, ent, tmp)
                self._place(rel, tmp, existed)
                with self.lock:
                    self.done += 1
                if self.a.verbose:
                    print("  %s %s%s" % ("replaced" if existed else "added", rel,
                                         " (%d/%d chunks by range)" % (len(bad), len(ent["chunks"])) if ok else ""))
                return
            except (OSError, urllib.error.URLError, IOError) as ex:
                last_err = ex
                try:
                    if os.path.exists(tmp):
                        os.remove(tmp)
                except OSError:
                    pass
                time.sleep(0.5 * (attempt + 1))
        with self.lock:
            self.failures.append((rel, str(last_err)))
        print("  FAILED %s: %s" % (rel, last_err))


# ----------------------------------------------------------------------------- main
def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("manifest", nargs="?", help="manifest URL (http[s]://.../manifest.json) or local path")
    ap.add_argument("--target", required=True, help="install directory to patch")
    ap.add_argument("--files-url", help="override where the file bodies are fetched from (URL or directory)")
    ap.add_argument("--verify-only", action="store_true", help="only report differences; exit 1 if any")
    ap.add_argument("--dry-run", action="store_true", help="verify and print the download plan; write nothing")
    ap.add_argument("--prune", action="store_true", help="move files under the manifest roots that are not in the manifest into the backup")
    ap.add_argument("--rollback", metavar="VERSION", help="undo the patch of VERSION (or 'latest') from <target>\\.patch_backup")
    ap.add_argument("--list-backups", action="store_true")
    ap.add_argument("--workers", type=int, default=4, help="parallel verify/download threads (default 4)")
    ap.add_argument("--no-chunks", action="store_true", help="always download whole files")
    ap.add_argument("--chunk-ratio", type=float, default=0.75,
                    help="download whole instead of by range when more than this fraction of chunks differ (default 0.75)")
    ap.add_argument("--verbose", "-v", action="store_true", help="one line per file")
    ap.add_argument("--tls-pin", default="", help="https: trust only the certificate with this SHA-256 fingerprint (64 hex)")
    ap.add_argument("--tls-known", default="", help="https without --tls-pin: JSON file of host:port -> fingerprint "
                    "(trust on first use, refuse a changed certificate)")
    a = ap.parse_args()
    global _urlopen
    if a.tls_pin or a.tls_known:
        try:
            _urlopen = tlspin.build_opener(a.tls_pin, a.tls_known or None).open
        except ValueError as ex:
            ap.error(str(ex))
    else:
        _urlopen = urllib.request.urlopen

    target = os.path.abspath(a.target)
    if a.list_backups:
        bs = list_backups(target)
        state = read_json(os.path.join(target, STATE_FILE), {})
        print("current version: %s" % state.get("version"))
        for name, idx in bs:
            print("  %s  (from %s, %s): %d replaced, %d added, %d pruned" % (
                name, idx.get("from_version"), idx.get("time"), len(idx["replaced"]), len(idx["added"]), len(idx["pruned"])))
        if not bs:
            print("  no backups")
        return 0
    if a.rollback:
        return rollback(target, a.rollback, a.dry_run)
    if not a.manifest:
        ap.error("manifest URL/path is required (or use --rollback / --list-backups)")
    if not os.path.isdir(target):
        if a.verify_only or a.dry_run:
            print("target %s does not exist" % target)
        else:
            os.makedirs(target, exist_ok=True)

    t0 = time.time()
    m, (kind, files_src) = load_manifest(a.manifest)
    drop_user_files(m)
    if a.files_url:
        kind = "http" if a.files_url.startswith(("http://", "https://")) else "file"
        files_src = a.files_url
    fetcher = HttpFetcher(files_src) if kind == "http" else FileFetcher(os.path.abspath(files_src))
    state = read_json(os.path.join(target, STATE_FILE), {})
    print("manifest version %s: %d files, %s; install %s (currently %s)" % (
        m["version"], m["file_count"], pl.human(m["total_size"]), target, state.get("version") or "unpatched"))

    # ---- verify
    cs, ct = m["chunk_size"], m["chunk_threshold"]
    items = sorted(m["files"].items(), key=lambda kv: -kv[1]["size"])
    results = {}
    progress = [time.time()]

    def vjob(kv):
        rel, ent = kv
        return rel, verify_one(target, rel, ent, cs, ct)

    with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, a.workers)) as ex:
        for i, (rel, res) in enumerate(ex.map(vjob, items, chunksize=16)):
            results[rel] = res
            if time.time() - progress[0] > 5:
                progress[0] = time.time()
                print("  verified %d/%d" % (i + 1, len(items)))
    todo = [(rel, m["files"][rel], st, bad) for rel, (st, bad) in results.items() if st != "ok"]
    n_missing = sum(1 for t in todo if t[2] == "missing")
    n_changed = len(todo) - n_missing
    need = sum(t[1]["size"] for t in todo)
    print("verified %d files in %.1fs: %d ok, %d missing, %d changed (%s)" % (
        len(items), time.time() - t0, len(items) - len(todo), n_missing, n_changed, pl.human(need)))
    if a.verbose or a.verify_only:
        for rel, ent, st, bad in sorted(todo):
            extra = " (%d/%d chunks differ)" % (len(bad), len(ent["chunks"])) if bad is not None else ""
            print("  %-8s %s%s" % (st, rel, extra))

    # ---- extras (only acted on with --prune)
    extras = []
    walk_excl = list(m["excludes"]) + [BACKUP_DIR, STATE_FILE, "*" + TMP_SUFFIX] + pl.USER_FILES   # never pruned
    for rel, _size, _mt in build_manifest.walk(target, m["roots"], walk_excl, quiet=True):
        if rel not in m["files"]:
            extras.append(rel)
    if extras:
        print("%d file(s) under the manifest roots are not in the manifest%s" % (
            len(extras), "" if a.prune else " (kept; use --prune to move them to the backup)"))
        if a.verbose or a.verify_only or a.prune:
            for rel in sorted(extras)[:50]:
                print("  extra    %s" % rel)
            if len(extras) > 50:
                print("  ... %d more" % (len(extras) - 50))

    if a.verify_only:
        return 1 if todo else 0
    if not todo and not (a.prune and extras):
        print("nothing to do")
        if not a.dry_run and state.get("version") != m["version"]:
            state.update({"version": m["version"], "manifest": a.manifest, "time": pl.utc_now()})
            write_json(os.path.join(target, STATE_FILE), state)
        return 0

    # ---- download
    backup = Backup(target, m["version"], state.get("version"), a.dry_run)
    p = Patcher(m, fetcher, target, backup, a)
    t1 = time.time()
    with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, a.workers)) as ex:
        for _ in ex.map(p.fetch, todo):
            if time.time() - progress[0] > 5:
                progress[0] = time.time()
                print("  %d/%d files, %s downloaded" % (p.done, len(todo), pl.human(p.bytes_downloaded)))
    if a.prune:
        for rel in extras:
            print("  %sprune %s" % ("would " if a.dry_run else "", rel))
            backup.stash(rel, "pruned")
    backup.save()
    verb = "would download" if a.dry_run else "downloaded"
    print("%s %s for %d files (%s by chunk range) in %.1fs; %d failure(s)" % (
        verb, pl.human(p.bytes_downloaded), len(todo), pl.human(p.bytes_by_range), time.time() - t1, len(p.failures)))
    if a.dry_run:
        print("dry run: nothing written")
        return 1 if todo else 0

    # ---- re-verify what we wrote
    bad_after = []
    for rel, ent, _st, _bad in todo:
        st2, _ = verify_one(target, rel, ent, cs, ct)
        if st2 != "ok":
            bad_after.append(rel)
    if bad_after:
        print("ERROR: %d file(s) still differ after patching: %s" % (len(bad_after), ", ".join(bad_after[:5])))
    ok = not p.failures and not bad_after
    if ok:
        state.update({"version": m["version"], "manifest": a.manifest, "time": pl.utc_now()})
        write_json(os.path.join(target, STATE_FILE), state)
        print("install is now at version %s (backup of replaced files: %s)" % (
            m["version"], os.path.join(target, BACKUP_DIR, m["version"]) if (backup.index["replaced"] or backup.index["pruned"]) else "none needed"))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
