r"""Darkfall Infinite - OFFICIAL PATCH SOURCE, launcher self-update only (2026-11-01).

Launchers 1.1.x / 1.2.x look for their self-update on the official source https://<VPS>:21443/patch/launcher/manifest.json
(+ manifest.sig.json, files/<path>), pinned to the old 32-bit main server's certificate. That server is stopped since
2026-10-30, so no launcher found an update. This serves ONLY that path, read-only, with the same certificate, without
starting the 32-bit game server:

    python3 -I official_patch_https.py --root /opt/dfi-officialpatch/patchroot --cert tls_cert.pem --key tls_key.pem

GET / HEAD under /patch/launcher/ only (everything else 404), single Range requests, no directory listings, symlinks and
paths outside <root>/launcher refused. Standard library only (Python 3.8+). Unit: dfi-officialpatch.service (same folder).
The content comes from 32bit\Client\Patcher\dfi_sign.py publish-launcher (signed with the OFFICIAL key; launchers verify it).
Stop it (systemctl disable --now dfi-officialpatch) before the old 32-bit main server is started again: it uses port 21443 itself.
"""
import argparse
import email.utils
import http.server
import os
import re
import ssl
import sys

PREFIX = "/patch/launcher/"
CHUNK = 1 << 16


class Handler(http.server.BaseHTTPRequestHandler):
    server_version = "dfi-officialpatch/1.0"
    sys_version = ""
    root = ""                       # <patch root>/launcher, set in main()

    def log_message(self, fmt, *args):
        sys.stdout.write("%s %s\n" % (self.address_string(), fmt % args))
        sys.stdout.flush()

    def _target(self):
        path = self.path.split("?", 1)[0].split("#", 1)[0]
        if not path.startswith(PREFIX) or "\\" in path or "%" in path:
            return None
        rel = path[len(PREFIX):]
        parts = rel.split("/")
        if not rel or any(p in ("", ".", "..") or p.startswith(".") for p in parts):
            return None
        full = os.path.join(self.root, *parts)
        real = os.path.realpath(full)
        if not real.startswith(os.path.realpath(self.root) + os.sep) or real != os.path.abspath(full):
            return None                 # outside the root or through a symlink
        return real if os.path.isfile(real) else None

    def _send(self, head):
        f = self._target()
        if f is None:
            self.send_error(404)
            return
        size = os.path.getsize(f)
        start, end = 0, size - 1
        rng = self.headers.get("Range")
        status = 200
        if rng:
            m = re.match(r"^bytes=(\d*)-(\d*)$", rng.strip())
            if not m or (not m.group(1) and not m.group(2)):
                self.send_error(416)
                return
            if m.group(1):
                start = int(m.group(1))
                end = int(m.group(2)) if m.group(2) else size - 1
            else:
                start = max(0, size - int(m.group(2)))
            end = min(end, size - 1)
            if start > end:
                self.send_response(416)
                self.send_header("Content-Range", "bytes */%d" % size)
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
            status = 206
        self.send_response(status)
        self.send_header("Content-Type", "application/json" if f.endswith(".json") else "application/octet-stream")
        self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Last-Modified", email.utils.formatdate(os.path.getmtime(f), usegmt=True))
        self.send_header("Cache-Control", "no-cache")
        if status == 206:
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        self.end_headers()
        if head:
            return
        with open(f, "rb") as fh:
            fh.seek(start)
            left = end - start + 1
            while left > 0:
                b = fh.read(min(CHUNK, left))
                if not b:
                    break
                self.wfile.write(b)
                left -= len(b)

    def do_GET(self):
        self._send(False)

    def do_HEAD(self):
        self._send(True)


class Server(http.server.ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 64

    def get_request(self):
        sock, addr = super().get_request()
        sock.settimeout(30)
        return sock, addr


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", required=True, help="patch root; only <root>/launcher is served")
    ap.add_argument("--cert", required=True)
    ap.add_argument("--key", required=True)
    ap.add_argument("--bind", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=21443)
    a = ap.parse_args(argv)
    Handler.root = os.path.join(os.path.abspath(a.root), "launcher")
    if not os.path.isfile(os.path.join(Handler.root, "manifest.json")):
        raise SystemExit("no %s/manifest.json (dfi_sign.py publish-launcher)" % Handler.root)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(a.cert, a.key)
    srv = Server((a.bind, a.port), Handler)
    srv.socket = ctx.wrap_socket(srv.socket, server_side=True)
    print("official patch source (launcher only) on https://%s:%d%s from %s" % (a.bind, a.port, PREFIX, Handler.root), flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    sys.exit(main())
