r"""Mock of the Darkfall Infinite web gate API + patch files, for testing the launcher without the real servers.

  python -I 32bit\Client\Launcher\launcher_qt\mock_server.py                         # 127.0.0.1:18090
  python -I ...\mock_server.py --patch-root C:\scratch\patchroot --throttle 400         # serve a patch, 400 KB/s
  then in the launcher: server address 127.0.0.1:18010 and Advanced > web port 18090   (never 21000/21080: live)

Implements exactly the contract the launcher builds against (api_client.py docstring):
  GET  /api/status, GET /api/news, POST /api/account/register, POST /api/account/login
  GET  /patch/manifest.json, GET /patch/files/<path>   (single Range: bytes=a-b, like serve_patches.py)
Accounts live in memory (or --accounts FILE, JSON). Seeded: coronn / password123 with the character
50000 "Coronn Frostrow", and newbie / password123 without characters. Standard library only.
"""
import argparse
import json
import os
import re
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

USER_RE = re.compile(r"^[A-Za-z0-9_]{3,16}$")

SEED = {
    "coronn": {"password": "password123", "email": "", "characters": [{"id": 50000, "name": "Coronn Frostrow"}]},
    "newbie": {"password": "password123", "email": "", "characters": []},
    # [1.1.3] multi-character accounts: two characters (one more allowed) and a full account (4 of 4)
    "duo": {"password": "password123", "email": "", "characters": [{"id": 50020, "name": "Aldric Vane"}, {"id": 50021, "name": "Mira Vane"}]},
    "veteran": {"password": "password123", "email": "", "characters": [{"id": 50010 + i, "name": n} for i, n in
                enumerate(("Bram Ironhand", "Cela Dusk", "Dorn Ashby", "Eli Fenwick"))]},
}
NEWS = [
    {"date": "2026-10-21", "title": "Darkfall Infinite launcher", "body": "Log in, create your account and patch the game from one window. "
     "Your password is only stored if you tick Remember me, and then encrypted for your Windows account."},
    {"date": "2026-10-20", "title": "Agon is open again", "body": "The world of Agon is back online. Clans, sieges and the open sea "
     "are waiting. Report bugs in the clan forums."},
    {"date": "2026-10-18", "title": "New UI preview", "body": "The redesigned interface can be selected in the launcher under Advanced > "
     "Interface. Classic stays available."},
]


class MockState:
    def __init__(self, accounts_file=None, online=17, motd="Welcome to Agon.", version="1048p-2026.10.21", name="Darkfall Infinite",
                 listing=None, news=None, client=None):
        self.lock = threading.Lock()
        self.accounts_file = accounts_file
        self.accounts = json.loads(json.dumps(SEED))
        if accounts_file and os.path.isfile(accounts_file):
            with open(accounts_file, "r", encoding="utf-8") as f:
                self.accounts.update(json.load(f))
        self.online, self.motd, self.version = online, motd, version
        self.name, self.listing = name, listing      # listing: the server browser's key (master verify-back)
        self.client = client        # [1.1.7] /api/status "client" (the official client this server needs), None = not sent
        self.news = NEWS if news is None else news
        self.requests = []          # (method, path) log for the tests
        self.connections = 0        # [1.1.1] TCP connections accepted (keep-alive tests)
        self.cut = {}               # [1.1.1] path -> [bytes, times]: drop the connection after that many body bytes (resume tests)
        self.tamper = {}            # [1.1.1] path -> body offset whose byte is flipped (tampered pack tests)
        self.busy = {}              # [1.1.1] path -> number of 503 + Retry-After answers before serving it
        self.max_characters = 4     # [1.1.3] the server's per-account limit (0 = none)
        self.legacy_login = False   # [1.1.3] True = answer like a server before 2026-10-23 (no maxCharacters / canCreate)

    def save(self):
        if self.accounts_file:
            with open(self.accounts_file, "w", encoding="utf-8") as f:
                json.dump(self.accounts, f, indent=1)

    def register(self, b):
        u, p, e = str(b.get("username") or ""), str(b.get("password") or ""), str(b.get("email") or "")
        if not USER_RE.match(u):
            return {"ok": False, "error": "Username must be 3-16 letters, digits or underscore."}
        if len(p) < 8:
            return {"ok": False, "error": "Password must be at least 8 characters."}
        with self.lock:
            if u.lower() in self.accounts:
                return {"ok": False, "error": "That username is already taken."}
            self.accounts[u.lower()] = {"password": p, "email": e, "characters": [], "name": u}
            self.save()
        return {"ok": True}

    def login(self, b):
        u, p = str(b.get("username") or ""), str(b.get("password") or "")
        with self.lock:
            a = self.accounts.get(u.lower())
        if not a or a["password"] != p:
            return {"ok": False, "error": "Wrong username or password."}
        r = {"ok": True, "account": a.get("name", u.lower()), "characters": a["characters"]}
        if not self.legacy_login:
            r["maxCharacters"] = self.max_characters
            r["canCreate"] = self.max_characters <= 0 or len(a["characters"]) < self.max_characters
        return r


class Handler(BaseHTTPRequestHandler):
    server_version = "dfi-mock/1"
    protocol_version = "HTTP/1.1"   # [1.1.1] keep-alive like the real gate (every answer carries Content-Length)
    state = None
    patch_root = None
    content_root = None   # [delivery] folder with manifest.json + files/ served as /content/ (the server's data overlay)
    throttle = 0          # bytes per second for /patch/files (0 = unlimited)
    quiet = True

    def setup(self):
        super().setup()
        with self.state.lock:
            self.state.connections += 1

    def log_message(self, fmt, *args):
        if not self.quiet:
            sys.stdout.write("%s %s\n" % (self.address_string(), fmt % args))

    def _json(self, obj, code=200):
        data = json.dumps(obj).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()
        self.wfile.write(data)

    def _path(self):
        return urllib.parse.unquote(urllib.parse.urlsplit(self.path).path)

    def do_GET(self):
        p = self._path()
        self.state.requests.append(("GET", p))
        if p == "/api/status":
            st = {"ok": True, "name": self.state.name, "version": self.state.version,
                  "online": self.state.online, "motd": self.state.motd, "frontend": "up",
                  "mode": getattr(self.state, "mode", "MMO")}            # [1.1.9] the kind of server (MMO / Arena / ...)
            if self.state.listing:
                st["listing"] = self.state.listing
            if self.state.client is not None:
                st["client"] = self.state.client
            return self._json(st)
        if p == "/api/news":
            return self._json({"ok": True, "items": self.state.news})
        if p.startswith("/patch/"):
            return self._patch(p[len("/patch/"):], head=False)
        if p.startswith("/content/") and self.content_root:
            return self._patch(p[len("/content/"):], head=False, root=self.content_root)
        self._json({"ok": False, "error": "not found"}, 404)

    def do_HEAD(self):
        p = self._path()
        if p.startswith("/patch/"):
            return self._patch(p[len("/patch/"):], head=True)
        self.send_response(404)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_POST(self):
        p = self._path()
        self.state.requests.append(("POST", p))
        try:
            n = int(self.headers.get("Content-Length") or 0)
            body = json.loads(self.rfile.read(n).decode("utf-8")) if n else {}
            if not isinstance(body, dict):
                raise ValueError
        except ValueError:
            return self._json({"ok": False, "error": "bad JSON"}, 400)
        if p == "/api/account/register":
            r = self.state.register(body)
            return self._json(r, 200 if r["ok"] else 400)
        if p == "/api/account/login":
            r = self.state.login(body)
            return self._json(r, 200 if r["ok"] else 401)
        self._json({"ok": False, "error": "not found"}, 404)

    def _patch(self, rel, head, root=None):
        if root is None and getattr(self, "files_root", None) and rel.startswith("files/"):
            # [1.2] like the web gate's patchFilesRoot=: the file bodies come from another folder (a --no-copy patch root)
            root, rel = self.files_root, rel[len("files/"):]
        root = root or self.patch_root
        if not root:
            return self._json({"ok": False, "error": "no patch root"}, 404)
        rel = rel.replace("\\", "/")
        with self.state.lock:
            n = self.state.busy.get(rel, 0)
            if n:
                self.state.busy[rel] = n - 1
        if n:
            body = b"busy, retry"
            self.send_response(503)
            self.send_header("Retry-After", "0")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if ".." in rel.split("/") or rel.startswith("/") or ":" in rel:
            return self._json({"ok": False, "error": "bad path"}, 400)
        full = os.path.join(root, *rel.split("/"))
        if not os.path.isfile(full):
            return self._json({"ok": False, "error": "not found"}, 404)
        size = os.path.getsize(full)
        start, end, code = 0, size - 1, 200
        rng = self.headers.get("Range")
        if rng:
            m = re.fullmatch(r"bytes=(\d+)-(\d*)", rng.strip())
            if not m or int(m.group(1)) >= size:
                self.send_response(416)
                self.send_header("Content-Range", "bytes */%d" % size)
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
            start = int(m.group(1))
            end = min(size - 1, int(m.group(2))) if m.group(2) else size - 1
            code = 206
        self.send_response(code)
        self.send_header("Content-Type", "application/json" if rel.endswith(".json") else "application/octet-stream")
        self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Accept-Ranges", "bytes")
        if code == 206:
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        self.end_headers()
        if head:
            return
        st = self.state
        with st.lock:
            cut = st.cut.get(rel)
            if cut and cut[1] > 0:
                cut[1] -= 1
                cut = cut[0]
            else:
                cut = None
            flip = st.tamper.get(rel)
        sent = 0
        with open(full, "rb") as f:
            f.seek(start)
            left = end - start + 1
            step = 16384
            while left > 0:
                buf = f.read(min(step, left))
                if not buf:
                    break
                if flip is not None and start + sent <= flip < start + sent + len(buf):
                    i = flip - start - sent
                    buf = buf[:i] + bytes([buf[i] ^ 0xFF]) + buf[i + 1:]
                if cut is not None and sent + len(buf) >= cut:
                    self.wfile.write(buf[:max(0, cut - sent)])
                    self.wfile.flush()
                    self.close_connection = True
                    try:
                        self.connection.shutdown(2)
                    except OSError:
                        pass
                    return
                self.wfile.write(buf)
                sent += len(buf)
                left -= len(buf)
                if self.throttle and not rel.endswith(".json"):
                    time.sleep(len(buf) / float(self.throttle))


TLS_OFFSET = 400        # the HTTPS twin of a mock on port P listens on P + 400 (the real gate: 21080 http, 21443 https)


class MockServer(ThreadingHTTPServer):
    daemon_threads = True
    twin = None

    def handle_error(self, request, client_address):
        pass                    # a client that hangs up mid-download (cancel / resume tests) is not an error here

    def shutdown(self):
        if self.twin is not None:
            self.twin.shutdown()
            self.twin.server_close()
        super().shutdown()
        self.server_close()


def make_test_cert(folder):
    """A throwaway self-signed certificate (cert.pem, key.pem) made with openssl (Git for Windows ships one).
    Returns (cert, key, SHA-256 fingerprint upper hex). Test use only."""
    import base64
    import hashlib
    import shutil
    import subprocess
    exe = shutil.which("openssl") or next((p for p in (r"C:\Program Files\Git\usr\bin\openssl.exe",
                                                       r"C:\Program Files\Git\mingw64\bin\openssl.exe") if os.path.isfile(p)), None)
    if not exe:
        raise RuntimeError("openssl not found (needed to make the mock's test certificate)")
    os.makedirs(folder, exist_ok=True)
    cert, key = os.path.join(folder, "cert.pem"), os.path.join(folder, "key.pem")
    subprocess.run([exe, "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", key, "-out", cert, "-days", "2",
                    "-subj", "/CN=mock-gate"], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    with open(cert, "r", encoding="ascii") as f:
        body = "".join(l.strip() for l in f if l.strip() and not l.startswith("-----"))
    return cert, key, hashlib.sha256(base64.b64decode(body)).hexdigest().upper()


def start_mock(port=18090, bind="127.0.0.1", patch_root=None, throttle_kbps=0, accounts_file=None, online=17, tls=None, **state_kw):
    """Start in a daemon thread; returns the server (server.state = MockState). server.shutdown() to stop.
    tls=(cert.pem, key.pem): also serve the same state over HTTPS on port + TLS_OFFSET (server.twin)."""
    content_root = state_kw.pop("content_root", None)
    files_root = state_kw.pop("files_root", None)          # [1.2] /patch/files/<rel> from this folder (patchFilesRoot=)
    state = MockState(accounts_file, online=online, **state_kw)   # name=, listing=, motd=, version=, news=
    h = type("BoundHandler", (Handler,), {"state": state, "patch_root": patch_root, "throttle": int(throttle_kbps * 1024),
                                          "content_root": content_root, "files_root": files_root})
    srv = MockServer((bind, port), h)
    srv.state = state
    threading.Thread(target=srv.serve_forever, name="mock-api", daemon=True).start()
    if tls:
        import ssl
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(tls[0], tls[1])
        twin = MockServer((bind, port + TLS_OFFSET), h)
        twin.daemon_threads = True
        twin.socket = ctx.wrap_socket(twin.socket, server_side=True)
        twin.state = state
        srv.twin = twin
        threading.Thread(target=twin.serve_forever, name="mock-api-tls", daemon=True).start()
    return srv


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--bind", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=18090)
    ap.add_argument("--patch-root", help="folder with manifest.json and files/ (served under /patch/)")
    ap.add_argument("--throttle", type=float, default=0, help="KB/s for patch file bodies (to watch the progress bar)")
    ap.add_argument("--accounts", help="JSON file to keep registered accounts in (default: memory only)")
    ap.add_argument("--online", type=int, default=17)
    a = ap.parse_args()
    if a.port in (21000, 21080) or 31000 <= a.port < 32000:
        sys.exit("refusing a live server port")
    srv = start_mock(a.port, a.bind, a.patch_root, a.throttle, a.accounts, a.online)
    srv.RequestHandlerClass.quiet = False
    print("mock web gate on http://%s:%d/  (Ctrl+C to stop)" % (a.bind, a.port))
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        srv.shutdown()


if __name__ == "__main__":
    main()
