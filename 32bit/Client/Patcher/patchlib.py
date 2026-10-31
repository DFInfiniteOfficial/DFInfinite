r"""Shared code for the Darkfall 1.0 patcher scripts (build_manifest.py, serve_patches.py, patch_client.py).

Standard library only. The scripts are run with ``python -I``, which does not put the script's own
directory on sys.path, so each script does ``sys.path.insert(0, <its own dir>)`` before importing this.

Manifest format (``manifest.json``, "format": 1)::

    {
      "format": 1,
      "version": "2026.10.20-1",          # free string, also the backup folder name on the player's machine
      "created": "2026-10-20T23:10:00Z",
      "chunk_size": 4194304,               # bytes; files >= chunk_threshold carry per-chunk hashes
      "chunk_threshold": 8388608,
      "files_base": "files/",             # where the file bodies live, relative to the manifest URL
      "roots": ["Build/All/Bin", ...],    # the include roots that were walked (used by --prune)
      "excludes": ["*.log", ...],         # the exclude patterns that were applied (used by --prune)
      "file_count": N, "total_size": N,
      "files": {
        "Build/All/Bin/sfmiddleware.dll": {"size": 14093824, "sha256": "...", "mtime_ns": ...,
                                           "chunks": ["<sha256 of chunk 0>", ...]},   # only for big files
        ...
      }
    }

Paths are relative to the install root, forward slashes, case preserved. A manifest is untrusted input
on the player's machine: ``safe_relpath`` rejects absolute paths, drive letters and ``..``.
"""
import fnmatch
import hashlib
import json
import os
import posixpath
import re
import time

MANIFEST_FORMAT = 1
MAX_MANIFEST_BYTES = 256 * 1024 * 1024      # cap for a manifest read from a server (the launcher uses the same limit)
DEFAULT_CHUNK_SIZE = 4 * 1024 * 1024
DEFAULT_CHUNK_THRESHOLD = 8 * 1024 * 1024
READ_BUFFER = 1024 * 1024

# What a client install consists of (relative to the install root). Directories or single files.
DEFAULT_INCLUDES = [
    "Build/All/Bin",
    "Build/All/test1048.jar",
    "jre",
    "data/dev/dfdata",
]
# fnmatch patterns, case-insensitive, tested against the relative path and against each path component.
DEFAULT_EXCLUDES = [
    "*.log",
    "*_backup*",
    "logs",
    "Source",
    "docs",
    ".patch_backup",
    ".patch_state.json",
    "*.patchtmp",
    "Thumbs.db",
    "desktop.ini",
]
# [settings 2026-10-23] files the PLAYER'S client writes (Source/notes/settings_persistence.md). The game's own settings
# live in %APPDATA%\Darkfall\Character\..., outside every install / play folder; these patterns are the guard in case one
# ever lands inside one: never shipped (build excludes), never replaced or deleted by an update / repair / sync, never
# pruned as an "extra" file.
USER_FILES = [
    "*_persistence.xml",
    "*_persistence.xml.*",
    "*_persistence_backup.xml",
    "dfprefs_build.txt",
    "dfcrosshair.xml",
    "dfcrosshair.xml.*",
    "dfadmin_prefs.txt",
    "dfadmin_prefs.txt.*",
]
DEFAULT_EXCLUDES = DEFAULT_EXCLUDES + USER_FILES


def norm_rel(path):
    """Normalise a relative path to the manifest form (forward slashes, no leading ./)."""
    p = path.replace("\\", "/")
    while p.startswith("./"):
        p = p[2:]
    return p.strip("/")


VERSION_RE = re.compile(r"^[A-Za-z0-9._-]{1,80}$")


def check_version(version):
    """The manifest `version` is also a folder name under <target>/.patch_backup (L2-09): letters, digits . _ - only, and
    never "." / ".." - so it can never be absolute, drive-qualified or climb out of the backup folder."""
    if not isinstance(version, str) or not VERSION_RE.match(version) or version.strip(".") == "":
        raise ValueError("unsafe manifest version: %r" % (version,))
    return version


def safe_relpath(rel):
    """Return the normalised relative path or raise ValueError if it could escape the install root."""
    p = norm_rel(rel)
    if not p or p.startswith("/") or ":" in p:
        raise ValueError("unsafe path in manifest: %r" % rel)
    parts = p.split("/")
    if any(part in ("", ".", "..") for part in parts):
        raise ValueError("unsafe path in manifest: %r" % rel)
    if posixpath.normpath(p) != p:
        raise ValueError("unsafe path in manifest: %r" % rel)
    return p


def is_excluded(rel, patterns):
    """True if the relative path or any of its components matches one of the fnmatch patterns."""
    rel_l = rel.lower()
    parts = rel_l.split("/")
    for pat in patterns:
        pat_l = pat.lower().replace("\\", "/")
        if fnmatch.fnmatchcase(rel_l, pat_l):
            return True
        if "/" not in pat_l and any(fnmatch.fnmatchcase(part, pat_l) for part in parts):
            return True
    return False


def is_user_file(rel):
    """True for a player's settings file (USER_FILES): an updater must never write, replace or remove it."""
    return is_excluded(rel, USER_FILES)


def hash_file(path, chunk_size=DEFAULT_CHUNK_SIZE, chunk_threshold=DEFAULT_CHUNK_THRESHOLD, size=None):
    """Return (size, sha256_hex, chunk_hashes_or_None). Chunk hashes only for files >= chunk_threshold."""
    if size is None:
        size = os.stat(path).st_size
    whole = hashlib.sha256()
    chunks = None
    with open(path, "rb", buffering=0) as f:
        if size >= chunk_threshold:
            chunks = []
            remaining = size
            while remaining > 0:
                want = min(chunk_size, remaining)
                ch = hashlib.sha256()
                got = 0
                while got < want:
                    buf = f.read(min(READ_BUFFER, want - got))
                    if not buf:
                        raise IOError("short read on %s" % path)
                    ch.update(buf)
                    whole.update(buf)
                    got += len(buf)
                chunks.append(ch.hexdigest())
                remaining -= want
        else:
            while True:
                buf = f.read(READ_BUFFER)
                if not buf:
                    break
                whole.update(buf)
    return size, whole.hexdigest(), chunks


def hash_bytes(data):
    return hashlib.sha256(data).hexdigest()


def load_manifest_text(text):
    m = json.loads(text)
    if not isinstance(m, dict) or m.get("format") != MANIFEST_FORMAT or not isinstance(m.get("files"), dict):
        raise ValueError("not a format-%d manifest" % MANIFEST_FORMAT)
    check_version(m.get("version"))
    # validate every path once, here, so the rest of the code can trust the keys
    files = {}
    for rel, ent in m["files"].items():
        p = safe_relpath(rel)
        if not isinstance(ent, dict) or not isinstance(ent.get("size"), int) or not isinstance(ent.get("sha256"), str):
            raise ValueError("bad manifest entry for %r" % rel)
        if ent.get("chunks") is not None and not isinstance(ent["chunks"], list):
            raise ValueError("bad chunk list for %r" % rel)
        files[p] = ent
    m["files"] = files
    m.setdefault("file_count", len(files))
    m.setdefault("total_size", sum(e["size"] for e in files.values()))
    m.setdefault("chunk_size", DEFAULT_CHUNK_SIZE)
    m.setdefault("chunk_threshold", DEFAULT_CHUNK_THRESHOLD)
    m.setdefault("files_base", "files/")
    m.setdefault("roots", DEFAULT_INCLUDES)
    m.setdefault("excludes", DEFAULT_EXCLUDES)
    return m


def load_manifest_file(path):
    with open(path, "r", encoding="utf-8") as f:
        return load_manifest_text(f.read())


def dump_manifest(m, path):
    tmp = path + ".patchtmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(m, f, indent=1, sort_keys=True)
    os.replace(tmp, path)


def human(n):
    n = float(n)
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if n < 1024 or unit == "TB":
            return ("%.0f %s" if unit == "B" else "%.1f %s") % (n, unit)
        n /= 1024.0


def utc_now():
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
