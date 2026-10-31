r"""Minimal patch server: serves manifest.json, serverlist.json and the file bodies over HTTP.

Patch root layout (what the future launcher reads):
  <patch_root>\manifest.json      built by build_manifest.py
  <patch_root>\serverlist.json    [{"name": "...", "host": "...", "port": 21000, "description": "..."}, ...]
  <patch_root>\files\<relative path as in the manifest>      the file bodies (or use --files-root)

Examples (PowerShell):
  python -I 32bit\Client\Patcher\serve_patches.py --root C:\patchroot
  python -I ...\serve_patches.py --root C:\patchroot --files-root 32bit\Client\Game --bind 0.0.0.0 --port 8080
      (serve the bodies straight out of an install instead of copying them under files\)
  python -I ...\serve_patches.py --root C:\patchroot --init-serverlist "My server" 192.168.1.10 21000 "LAN test"
  python -I ...\serve_patches.py --root C:\patchroot --dry-run      (check the root and print what would be served)

Supports single-range GET (Range: bytes=a-b) so patch_client.py can fetch only the changed chunks of a
big file. Standard library only; no TLS - put it behind a reverse proxy for the internet.
"""
import argparse
import email.utils
import http.server
import json
import os
import socketserver
import sys
import threading
import urllib.parse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import patchlib as pl  # noqa: E402


_mcache = {"key": None, "paths": frozenset()}
_mlock = threading.Lock()


def manifest_paths(root):
    """The set of file paths in <root>/manifest.json, re-read when the file changes."""
    mpath = os.path.join(root, "manifest.json")
    try:
        st = os.stat(mpath)
        key = (st.st_mtime_ns, st.st_size)
    except OSError:
        return frozenset()
    with _mlock:
        if _mcache["key"] != key:
            try:
                with open(mpath, "r", encoding="utf-8") as f:
                    _mcache["paths"] = frozenset((json.load(f).get("files") or {}).keys())
            except (OSError, ValueError, AttributeError):
                _mcache["paths"] = frozenset()
            _mcache["key"] = key
        return _mcache["paths"]


class PatchHandler(http.server.BaseHTTPRequestHandler):
    server_version = "dfpatch/1"
    root = "."
    files_root = None  # if set, /files/<rel> is served from here instead of <root>/files/<rel>
    files_base = "files/"
    quiet = False

    def log_message(self, fmt, *args):
        if not self.quiet:
            sys.stdout.write("%s - %s\n" % (self.address_string(), fmt % args))
            sys.stdout.flush()

    def resolve(self):
        path = urllib.parse.unquote(urllib.parse.urlsplit(self.path).path)
        rel = path.lstrip("/")
        if rel == "":
            return None, "index"
        try:
            rel = pl.safe_relpath(rel)
        except ValueError:
            return None, None
        base = self.files_base.strip("/")
        if self.files_root and (rel == base or rel.startswith(base + "/")):
            sub = rel[len(base):].lstrip("/")
            if not sub:
                return None, None
            # [release 2026-10-21] only files the manifest lists: --files-root is usually the whole install, which also
            # holds accounts, secrets and the database
            if sub not in manifest_paths(self.root):
                return None, None
            return os.path.join(self.files_root, sub.replace("/", os.sep)), None
        return os.path.join(self.root, rel.replace("/", os.sep)), None

    def do_HEAD(self):
        self.do_GET(head=True)

    def do_GET(self, head=False):
        full, special = self.resolve()
        if special == "index":
            body = ("dfpatch server\nmanifest.json\nserverlist.json\n%s<relative path>\n" % self.files_base).encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            if not head:
                self.wfile.write(body)
            return
        if full is None or not os.path.isfile(full):
            self.send_error(404, "not found")
            return
        st = os.stat(full)
        size = st.st_size
        start, end = 0, size - 1
        rng = self.headers.get("Range")
        partial = False
        if rng and rng.startswith("bytes="):
            spec = rng[6:].split(",")[0].strip()
            try:
                s, e = spec.split("-")
                if s == "":
                    start = max(0, size - int(e))
                else:
                    start = int(s)
                    end = int(e) if e else size - 1
            except ValueError:
                self.send_error(400, "bad range")
                return
            if start >= size or start < 0 or end < start:
                self.send_response(416)
                self.send_header("Content-Range", "bytes */%d" % size)
                self.end_headers()
                return
            end = min(end, size - 1)
            partial = True
        length = end - start + 1
        name = os.path.basename(full).lower()
        ctype = "application/json" if name.endswith(".json") else "application/octet-stream"
        self.send_response(206 if partial else 200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(length))
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Last-Modified", email.utils.formatdate(st.st_mtime, usegmt=True))
        if name in ("manifest.json", "serverlist.json"):
            self.send_header("Cache-Control", "no-cache")
        if partial:
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        self.end_headers()
        if head:
            return
        try:
            with open(full, "rb") as f:
                f.seek(start)
                left = length
                while left > 0:
                    buf = f.read(min(1024 * 1024, left))
                    if not buf:
                        break
                    self.wfile.write(buf)
                    left -= len(buf)
        except (ConnectionAbortedError, ConnectionResetError, BrokenPipeError):
            pass


class Server(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def check_root(root, files_root, files_base):
    problems = []
    mpath = os.path.join(root, "manifest.json")
    spath = os.path.join(root, "serverlist.json")
    manifest = None
    if os.path.isfile(mpath):
        try:
            manifest = pl.load_manifest_file(mpath)
            print("manifest.json: version %s, %d files, %s, files_base %r" % (
                manifest["version"], manifest["file_count"], pl.human(manifest["total_size"]), manifest["files_base"]))
            if manifest["files_base"].strip("/") != files_base.strip("/"):
                problems.append("manifest files_base %r != server --files-base %r" % (manifest["files_base"], files_base))
        except (ValueError, OSError) as ex:
            problems.append("manifest.json unreadable: %s" % ex)
    else:
        problems.append("no manifest.json in %s" % root)
    if os.path.isfile(spath):
        try:
            with open(spath, "r", encoding="utf-8") as f:
                sl = json.load(f)
            if not isinstance(sl, list):
                raise ValueError("serverlist.json must be a JSON list")
            for s in sl:
                for key in ("name", "host", "port"):
                    if key not in s:
                        raise ValueError("server entry missing %r: %r" % (key, s))
            print("serverlist.json: %d server(s): %s" % (len(sl), ", ".join("%s=%s:%s" % (s["name"], s["host"], s["port"]) for s in sl)))
        except (ValueError, OSError) as ex:
            problems.append("serverlist.json bad: %s" % ex)
    else:
        problems.append("no serverlist.json in %s (use --init-serverlist)" % root)
    if manifest is not None:
        base_dir = files_root or os.path.join(root, files_base.strip("/").replace("/", os.sep))
        missing = [p for p in manifest["files"] if not os.path.isfile(os.path.join(base_dir, p.replace("/", os.sep)))]
        if missing:
            problems.append("%d manifest file(s) missing under %s, e.g. %s" % (len(missing), base_dir, missing[0]))
        else:
            print("all %d manifest files present under %s" % (len(manifest["files"]), base_dir))
    for p in problems:
        print("WARNING: " + p)
    return not problems


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default=".", help="patch root holding manifest.json + serverlist.json (+ files\\)")
    ap.add_argument("--files-root", help="serve the file bodies from this directory (e.g. an install) instead of <root>\\files")
    ap.add_argument("--files-base", default="files/", help="URL prefix of the file bodies (must match the manifest; default files/)")
    ap.add_argument("--bind", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8080)
    ap.add_argument("--init-serverlist", nargs=4, metavar=("NAME", "HOST", "PORT", "DESCRIPTION"),
                    help="write a one-entry serverlist.json into --root if none exists, then continue")
    ap.add_argument("--dry-run", action="store_true", help="check the root, print what would be served, do not listen")
    ap.add_argument("--quiet", action="store_true", help="no per-request log lines")
    a = ap.parse_args()

    root = os.path.abspath(a.root)
    if not os.path.isdir(root):
        sys.exit("patch root not found: %s" % root)
    if a.init_serverlist:
        spath = os.path.join(root, "serverlist.json")
        if os.path.exists(spath):
            print("serverlist.json exists, not overwriting")
        else:
            name, host, port, desc = a.init_serverlist
            entry = [{"name": name, "host": host, "port": int(port), "description": desc}]
            if a.dry_run:
                print("dry run: would write %s: %s" % (spath, json.dumps(entry)))
            else:
                with open(spath, "w", encoding="utf-8") as f:
                    json.dump(entry, f, indent=1)
                print("wrote %s" % spath)
    ok = check_root(root, os.path.abspath(a.files_root) if a.files_root else None, a.files_base)
    if a.dry_run:
        print("dry run: would listen on http://%s:%d/ (manifest at http://%s:%d/manifest.json)" % (a.bind, a.port, a.bind, a.port))
        sys.exit(0 if ok else 1)

    PatchHandler.root = root
    PatchHandler.files_root = os.path.abspath(a.files_root) if a.files_root else None
    PatchHandler.files_base = a.files_base if a.files_base.endswith("/") else a.files_base + "/"
    PatchHandler.quiet = a.quiet
    srv = Server((a.bind, a.port), PatchHandler)
    print("serving %s on http://%s:%d/  (manifest: http://%s:%d/manifest.json)  Ctrl+C to stop" % (root, a.bind, a.port, a.bind, a.port))
    sys.stdout.flush()
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        srv.server_close()


if __name__ == "__main__":
    main()
