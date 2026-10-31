r"""Tests for the master server list (master_list.py) and the web gate's listing announcer (dfhost.webgate.MasterAnnouncer).

  python -I 32bit\Server\master_list\test_master_list.py              (all)
  python -I ...\test_master_list.py MasterTests                                     (one class)

* the master runs over HTTPS with a throwaway openssl certificate on 127.0.0.1:18900 (allow_private = on, because the
  test "servers" live on 127.0.0.1; the production default refuses private addresses, tested in test_private_refused)
* fake game servers: tiny HTTPS gates on 1891x with their own throwaway certificates, answering /api/status
* AnnouncerTests: the REAL web gate (dfhost.webgate.ClanWebHost from a scratch javac build of Source/server_host/src/dfhost/webgate
  against the live classes folder, read only) on ports 18980/18981 with a throwaway PKCS12 keystore, announcing to the master.
  Skipped when the JDK is missing. Never uses 21000/21080/21443/21900 or 31xxx.
"""
import base64
import hashlib
import http.client
import json
import os
import shutil
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import master_list as M  # noqa: E402

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = str(dfi.GAME32)   # game install root (jre, Build)
SH = str(dfi.DFHOST)     # the server host (old Source\server_host)
TMP = tempfile.mkdtemp(prefix="dfi_master_test_")
MASTER_PORT = 18900
JDK = dfi.jdk8()   # DFI_JDK8 or auto-detected; the web gate tests are skipped without one
for _p in (MASTER_PORT, 18911, 18912, 18913, 18980, 18981):
    assert _p not in (21000, 21080, 21443, 21900) and not 31000 <= _p < 32000
NOWIN = getattr(subprocess, "CREATE_NO_WINDOW", 0)


def openssl():
    exe = shutil.which("openssl") or next((p for p in (r"C:\Program Files\Git\usr\bin\openssl.exe",
                                                       r"C:\Program Files\Git\mingw64\bin\openssl.exe") if os.path.isfile(p)), None)
    if not exe:
        raise unittest.SkipTest("openssl not found")
    return exe


def make_cert(name):
    d = os.path.join(TMP, name)
    os.makedirs(d, exist_ok=True)
    cert, key = os.path.join(d, "cert.pem"), os.path.join(d, "key.pem")
    subprocess.run([openssl(), "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes",
                    "-keyout", key, "-out", cert, "-days", "2", "-subj", "/CN=" + name], check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, creationflags=NOWIN)
    return cert, key, M.cert_fingerprint(cert)


class FakeGate:
    """A Darkfall Infinite web gate as far as the master cares: HTTPS /api/status with a listing key."""

    def __init__(self, port, cert, key, listing=None, online=7, version="1048p-test"):
        self.status = {"ok": True, "name": "Fake", "version": version, "online": online, "motd": "hi", "frontend": "up"}
        if listing:
            self.status["listing"] = listing
        self.hits = 0
        gate = self

        class H(BaseHTTPRequestHandler):
            def do_GET(self):
                gate.hits += 1
                data = json.dumps(gate.status).encode()
                self.send_response(200 if self.path == "/api/status" else 404)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def log_message(self, *a):
                pass
        self.srv = ThreadingHTTPServer(("127.0.0.1", port), H)
        self.srv.daemon_threads = True
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(cert, key)
        self.srv.socket = ctx.wrap_socket(self.srv.socket, server_side=True)
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()

    def stop(self):
        self.srv.shutdown()
        self.srv.server_close()


class Clock:
    def __init__(self):
        self.t = 1_800_000_000.0

    def __call__(self):
        return self.t


def call(method, path, body=None, port=MASTER_PORT, pin=None, raw=None):
    """HTTPS call to the master with its certificate pinned (as the launcher does). -> (status, json)."""
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    c = http.client.HTTPSConnection("127.0.0.1", port, timeout=10, context=ctx)
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    c.request(method, path, body=data, headers={"Content-Type": "application/json"} if data is not None else {})
    fp = hashlib.sha256(c.sock.getpeercert(binary_form=True)).hexdigest().upper()
    if pin:
        assert fp == pin, "master certificate is not the pinned one"
    r = c.getresponse()
    out = r.read()
    c.close()
    try:
        return r.status, json.loads(out.decode())
    except ValueError:
        return r.status, {}


SECRET_A = "A" * 20 + "secretforgateA_0123456789"
SECRET_B = "B" * 20 + "secretforgateB_0123456789"


def hb(port, fp, secret=SECRET_A, **kw):
    b = {"secret": secret, "name": "Test Server", "description": "A test.", "region": "NA East", "max_players": 100,
         "online": 1, "version": "1048p-test", "host": "127.0.0.1", "game_port": port - 400, "web_port": port - 320,
         "https_port": port, "fingerprint": fp, "website": "https://example.org/df", "discord": "https://discord.gg/abc123"}
    b.update(kw)
    return b


# ==================================================================================================== unit
class ValidationTests(unittest.TestCase):
    cfg = dict(M.DEFAULTS)

    def test_good(self):
        v = M.validate_heartbeat(hb(18911, "ab" * 32, name="  My\tServer\x00 ", region="eu west"), self.cfg)
        self.assertEqual(v["name"], "My Server")
        self.assertEqual(v["region"], "EU West")
        self.assertEqual(v["fingerprint"], "AB" * 32)
        self.assertEqual(M.validate_heartbeat(hb(18911, "ab" * 32, region="Mars"), self.cfg)["region"], "Other")

    def test_bad(self):
        bad = [dict(secret="short"), dict(secret="x" * 40 + "!"), dict(name="ab"), dict(name="x" * 41),
               dict(description="d" * 301), dict(host="bad host"), dict(host="a..b"), dict(game_port=80),
               dict(https_port=70000), dict(https_port="21443"), dict(fingerprint="abc"), dict(max_players=0),
               dict(max_players=True), dict(version="has space"), dict(website="javascript:alert(1)"),
               dict(website="https://x.org/<script>"), dict(discord="https://evil.example/invite/x"), dict(name=5)]
        for kw in bad:
            with self.assertRaises(M.Invalid, msg=kw):
                M.validate_heartbeat(hb(18911, "ab" * 32, **kw), self.cfg)
        with self.assertRaises(M.Invalid):
            M.validate_heartbeat(["not", "an", "object"], self.cfg)

    def test_rate_limiter(self):
        r = M.RateLimiter(6)
        self.assertEqual([r.allow("ip", now=100.0) for _ in range(7)], [True] * 6 + [False])
        self.assertTrue(r.allow("other", now=100.0))
        self.assertTrue(r.allow("ip", now=110.5))          # one token back after 10 s

    def test_banlist(self):
        p = os.path.join(TMP, "ban_unit.txt")
        with open(p, "w") as f:
            f.write("# comment\n203.0.113.0/24\nevil.example\n%s\n" % ("CD" * 32))
        b = M.BanList(p)
        self.assertTrue(b.banned(("203.0.113.9",)))
        self.assertFalse(b.banned(("198.51.100.1",)))
        # [open directory] host names and certificates are never blocked
        self.assertFalse(b.banned((), "evil.example"))
        self.assertFalse(b.banned((), "sub.evil.example"))
        self.assertFalse(b.banned((), "", "cd" * 32))

    def test_private_refused(self):
        with self.assertRaises(M.VerifyError) as cm:
            M.verify_back("127.0.0.1", 18911, "AB" * 32, "k", timeout=2, allow_private=False)
        self.assertIn("public", str(cm.exception))
        with self.assertRaises(M.VerifyError):
            M.resolve_ipv4("10.1.2.3", False)


# ==================================================================================================== service
class MasterTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.mcert, cls.mkey, cls.mfp = make_cert("master")
        cls.gcert, cls.gkey, cls.gfp = make_cert("gateA")
        cls.g2cert, cls.g2key, cls.g2fp = make_cert("gateB")
        cls.ban = os.path.join(TMP, "banlist.txt")
        open(cls.ban, "w").close()
        cls.clock = Clock()
        cfg = M.load_config(None, {"bind": "127.0.0.1", "port": MASTER_PORT, "cert": cls.mcert, "key": cls.mkey,
                                   "state_file": os.path.join(TMP, "state", "state.json"), "banlist": cls.ban,
                                   "allow_private": True, "verify_timeout": 3.0, "heartbeats_per_minute": 1000,
                                   "max_per_ip": 50})
        cls.cfg = cfg
        cls.srv = M.MasterServer(("127.0.0.1", MASTER_PORT), M.Directory(cfg, clock=cls.clock),
                                 M.server_tls_context(cls.mcert, cls.mkey), 64)
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()
        cls.gate = FakeGate(18911, cls.gcert, cls.gkey, listing=M.listing_key(SECRET_A), online=7)

    @classmethod
    def tearDownClass(cls):
        cls.gate.stop()
        cls.srv.shutdown()
        cls.srv.server_close()

    def setUp(self):
        with self.srv.directory.lock:
            self.srv.directory.entries.clear()
        self.srv.directory.hb_limit = M.RateLimiter(1000)
        self.srv.directory.list_limit = M.RateLimiter(1000)

    def listed(self):
        st, d = call("GET", "/api/servers", pin=self.mfp)
        self.assertEqual(st, 200)
        return {e["id"]: e for e in d["servers"]}

    def test_register_verify_back_and_list(self):
        hits = self.gate.hits
        st, d = call("POST", "/api/heartbeat", hb(18911, self.gfp, online=99), pin=self.mfp)
        self.assertEqual((st, d.get("ok"), d.get("verified")), (200, True, True), d)
        self.assertEqual(d["id"], "127.0.0.1:18511")
        self.assertEqual(d["interval"], 60)
        self.assertGreater(self.gate.hits, hits)                       # the master connected back
        e = self.listed()["127.0.0.1:18511"]
        self.assertEqual(e["online"], 7)                               # from the verified /api/status, not the claimed 99
        self.assertEqual((e["name"], e["region"], e["max_players"], e["fingerprint"]), ("Test Server", "NA East", 100, self.gfp))
        self.assertEqual((e["game_port"], e["web_port"], e["https_port"]), (18511, 18591, 18911))
        self.assertNotIn("key", e)
        self.assertNotIn("source_ip", e)
        # a second beat right away: no new verify-back, still listed
        hits = self.gate.hits
        st, d = call("POST", "/api/heartbeat", hb(18911, self.gfp, online=3), pin=self.mfp)
        self.assertEqual((st, d["verified"]), (200, False))
        self.assertEqual(self.gate.hits, hits)
        self.assertEqual(self.listed()["127.0.0.1:18511"]["online"], 3)

    def test_spoof_rejected(self):
        # 1. someone announces gate A's address with their own secret: gate A does not publish that key
        st, d = call("POST", "/api/heartbeat", hb(18911, self.gfp, secret=SECRET_B), pin=self.mfp)
        self.assertEqual(st, 422, d)
        self.assertIn("listing key", d["error"])
        # 2. the right address and key, but another certificate announced (a man in the middle / a copy)
        st, d = call("POST", "/api/heartbeat", hb(18911, self.g2fp), pin=self.mfp)
        self.assertEqual(st, 422)
        self.assertIn("not the announced", d["error"])
        # 3. an address where no gate answers
        st, d = call("POST", "/api/heartbeat", hb(18913, self.gfp), pin=self.mfp)
        self.assertEqual(st, 422)
        self.assertIn("cannot connect", d["error"])
        self.assertEqual(self.listed(), {})

    def test_gate_without_listing_switched_on(self):
        g = FakeGate(18912, self.g2cert, self.g2key, listing=None)
        try:
            st, d = call("POST", "/api/heartbeat", hb(18912, self.g2fp, secret=SECRET_B), pin=self.mfp)
            self.assertEqual(st, 422)
            self.assertIn("not switched on", d["error"])
        finally:
            g.stop()

    def test_secret_protects_entry(self):
        self.assertEqual(call("POST", "/api/heartbeat", hb(18911, self.gfp), pin=self.mfp)[0], 200)
        # same id, other secret -> refused before any verify-back
        st, d = call("POST", "/api/heartbeat", hb(18911, self.gfp, secret=SECRET_B, name="Hijacked"), pin=self.mfp)
        self.assertEqual(st, 403)
        self.assertEqual(self.listed()["127.0.0.1:18511"]["name"], "Test Server")
        st, d = call("POST", "/api/remove", {"secret": SECRET_B, "host": "127.0.0.1", "game_port": 18511}, pin=self.mfp)
        self.assertEqual(st, 403)
        self.assertIn("127.0.0.1:18511", self.listed())
        st, d = call("POST", "/api/remove", {"secret": SECRET_A, "host": "127.0.0.1", "game_port": 18511}, pin=self.mfp)
        self.assertEqual((st, d["removed"]), (200, True))
        self.assertEqual(self.listed(), {})

    def test_expiry_and_reverify(self):
        self.assertEqual(call("POST", "/api/heartbeat", hb(18911, self.gfp), pin=self.mfp)[0], 200)
        self.clock.t += 150
        self.assertIn("127.0.0.1:18511", self.listed())
        self.clock.t += 60                                             # 210 s > expire_after 200
        self.assertEqual(self.listed(), {})
        # after expiry another key may try again, but verify-back still guards it
        self.assertEqual(call("POST", "/api/heartbeat", hb(18911, self.gfp, secret=SECRET_B), pin=self.mfp)[0], 422)
        self.assertEqual(call("POST", "/api/heartbeat", hb(18911, self.gfp), pin=self.mfp)[0], 200)
        # re-verification after reverify_after; a server that stopped publishing the key is dropped
        self.clock.t += 50
        self.gate.status.pop("listing")
        try:
            st, d = call("POST", "/api/heartbeat", hb(18911, self.gfp), pin=self.mfp)
            self.assertEqual(st, 200)                                  # not due yet
            for _ in range(13):                                        # beats every 50 s keep it alive past 600 s
                self.clock.t += 50
                st, d = call("POST", "/api/heartbeat", hb(18911, self.gfp), pin=self.mfp)
                if st != 200:
                    break
            self.assertEqual(st, 422)
            self.assertEqual(self.listed(), {})
        finally:
            self.gate.status["listing"] = M.listing_key(SECRET_A)

    def test_rate_limit(self):
        self.srv.directory.hb_limit = M.RateLimiter(6)
        codes = [call("POST", "/api/heartbeat", hb(18911, self.gfp), pin=self.mfp)[0] for _ in range(7)]
        self.assertEqual(codes, [200] * 6 + [429])
        self.srv.directory.list_limit = M.RateLimiter(3)
        self.assertEqual([call("GET", "/api/servers")[0] for _ in range(4)], [200, 200, 200, 429])

    def test_limits_and_bad_requests(self):
        try:                       # refused before the body is read: a 413, or a reset if the client was still sending
            self.assertEqual(call("POST", "/api/heartbeat", raw=b"{" + b" " * 5000 + b"}")[0], 413)
        except (ConnectionResetError, ConnectionAbortedError, BrokenPipeError):
            pass
        self.assertEqual(call("POST", "/api/heartbeat", raw=b"not json")[0], 400)
        self.assertEqual(call("POST", "/api/heartbeat", hb(18911, self.gfp, name="x"))[0], 400)
        self.assertEqual(call("PUT", "/api/heartbeat", raw=b"{}")[0], 405)
        self.assertEqual(call("GET", "/nothing")[0], 404)
        st, d = call("GET", "/api/health")
        self.assertEqual((st, d["ok"]), (200, True))
        d = self.srv.directory
        old = d.cfg["max_per_ip"]
        d.cfg["max_per_ip"] = 0
        try:
            self.assertEqual(call("POST", "/api/heartbeat", hb(18911, self.gfp))[0], 429)
        finally:
            d.cfg["max_per_ip"] = old

    def test_banlist_drops_and_refuses(self):
        self.assertEqual(call("POST", "/api/heartbeat", hb(18911, self.gfp), pin=self.mfp)[0], 200)
        with open(self.ban, "w") as f:                         # [open directory] a certificate entry is ignored
            f.write(self.gfp + "   # somebody's server\n")
        os.utime(self.ban, (time.time() + 3, time.time() + 3))
        self.assertIn("127.0.0.1:18511", self.listed())
        with open(self.ban, "w") as f:                         # an address that floods the list service
            f.write("127.0.0.1   # flood source\n")
        os.utime(self.ban, (time.time() + 5, time.time() + 5))
        try:
            self.assertEqual(self.listed(), {})
            st, d = call("POST", "/api/heartbeat", hb(18911, self.gfp), pin=self.mfp)
            self.assertEqual(st, 403)
            self.assertIn("banned", d["error"])
        finally:
            open(self.ban, "w").close()
            os.utime(self.ban, (time.time() + 10, time.time() + 10))

    def test_state_survives_restart(self):
        self.assertEqual(call("POST", "/api/heartbeat", hb(18911, self.gfp), pin=self.mfp)[0], 200)
        d2 = M.Directory(self.cfg, clock=self.clock)
        self.assertIn("127.0.0.1:18511", d2.entries)
        self.clock.t += 500
        self.assertEqual(M.Directory(self.cfg, clock=self.clock).entries, {})
        self.clock.t -= 500

    def test_plain_http_refused_on_tls_port(self):
        c = http.client.HTTPConnection("127.0.0.1", MASTER_PORT, timeout=5)
        with self.assertRaises((OSError, http.client.HTTPException)):
            c.request("GET", "/api/servers")
            c.getresponse().read()


# ==================================================================================================== the real web gate
def scratch_build():
    """javac 32bit/Server/dfhost/src/dfhost/webgate/*.java against the live classes folder (read only) into TMP/classes."""
    javac = os.path.join(JDK, "bin", "javac.exe")
    if not os.path.isfile(javac):
        raise unittest.SkipTest("JDK 8 not found (set DFI_JDK8): " + (JDK or "none detected"))
    sh = SH
    out = os.path.join(TMP, "classes")
    os.makedirs(out, exist_ok=True)
    srcs = [os.path.join(sh, "src", "dfhost", "webgate", f) for f in os.listdir(os.path.join(sh, "src", "dfhost", "webgate"))
            if f.endswith(".java")]
    r = subprocess.run([javac, "-nowarn", "-source", "1.6", "-target", "1.6", "-encoding", "UTF-8",
                        "-bootclasspath", os.path.join(ROOT, "jre", "lib", "rt.jar") + ";" + os.path.join(ROOT, "jre", "lib", "jsse.jar"),
                        "-cp", os.path.join(sh, "classes") + ";" + os.path.join(ROOT, "Build", "All", "test1048.jar"),
                        "-d", out] + srcs, capture_output=True, text=True, creationflags=NOWIN)
    if r.returncode != 0:
        raise AssertionError("javac failed:\n" + r.stdout + r.stderr)
    return out


class AnnouncerTests(unittest.TestCase):
    """ClanWebHost (HTTPS on 18981) + MasterAnnouncer -> the master on 18900 -> verify-back -> listed -> switched off -> removed."""

    @classmethod
    def setUpClass(cls):
        cls.classes = scratch_build()
        cls.mcert, cls.mkey, cls.mfp = make_cert("master2")
        cls.clock = time.time
        cfg = M.load_config(None, {"bind": "127.0.0.1", "port": MASTER_PORT + 1, "cert": cls.mcert, "key": cls.mkey,
                                   "state_file": "", "banlist": "", "allow_private": True, "verify_timeout": 5.0})
        cls.srv = M.MasterServer(("127.0.0.1", MASTER_PORT + 1), M.Directory(cfg), M.server_tls_context(cls.mcert, cls.mkey), 64)
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()
        d = os.path.join(TMP, "gate")
        os.makedirs(os.path.join(d, "dbgate"), exist_ok=True)
        cls.dir = d
        cls.ks = os.path.join(d, "gate.p12")
        with open(os.path.join(d, "kspw.txt"), "w") as f:
            f.write("gatepass1\n")
        subprocess.run([os.path.join(JDK, "bin", "keytool.exe"), "-genkeypair", "-alias", "gate", "-keyalg", "EC", "-keysize", "256",
                        "-storetype", "PKCS12", "-keystore", cls.ks, "-storepass", "gatepass1", "-keypass", "gatepass1",
                        "-dname", "CN=testgate", "-validity", "2"], check=True, capture_output=True, creationflags=NOWIN)
        with open(os.path.join(d, "accounts.properties"), "w") as f:
            f.write("nextAccountId=1\n")
        with open(os.path.join(d, "frontend_status.properties"), "w") as f:
            f.write("up=true\nonline=4\nintervalMs=600000\ntime=%d\n" % int(time.time() * 1000))
        cls.props = os.path.join(d, "listing.properties")
        cls.write_props(True)
        cls.secret_file = os.path.join(d, "listing_secret.txt")
        cp = ";".join([cls.classes, os.path.join(SH, "classes"), os.path.join(ROOT, "Build", "All", "test1048.jar")])
        cls.log = os.path.join(d, "clanweb.log")
        cls.proc = subprocess.Popen(
            [os.path.join(JDK, "bin", "java.exe"), "-cp", cp, "dfhost.webgate.ClanWebHost", "http=18980", "https=18981",
             "webgate=127.0.0.1:18999", "log=" + cls.log, "static=" + d, "xmlDump=",
             "accounts=" + os.path.join(d, "accounts.properties"), "dbgateDir=" + os.path.join(d, "dbgate"),
             "statusFile=" + os.path.join(d, "frontend_status.properties"), "news=" + os.path.join(d, "news.json"),
             "passwordFile=" + os.path.join(d, "kspw.txt"), "tlsKeystore=" + cls.ks, "tlsPasswordFile=" + os.path.join(d, "kspw.txt"),
             "listing=" + cls.props, "listingSecret=" + cls.secret_file, "maxSeconds=300"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, creationflags=NOWIN)

    @classmethod
    def write_props(cls, enabled, name="Announcer Test"):
        with open(cls.props, "w", encoding="utf-8") as f:
            f.write("# test\nenabled=%s\nmaster=https://127.0.0.1:%d/\nmasterPin=%s\nname=%s\ndescription=Real gate, scratch build\n"
                    "region=EU West\nmaxPlayers=64\npublicHost=127.0.0.1\nwebsite=https://example.org\ninterval=5\n"
                    % ("true" if enabled else "false", MASTER_PORT + 1, cls.mfp, name))

    @classmethod
    def tearDownClass(cls):
        cls.proc.kill()
        cls.proc.wait(10)
        cls.srv.shutdown()
        cls.srv.server_close()

    def wait(self, cond, timeout=40, what=""):
        t = time.time()
        while time.time() - t < timeout:
            if cond():
                return
            time.sleep(0.25)
        log = self.read_log()[-3000:]
        raise AssertionError("timed out: %s\n--- clanweb.log tail ---\n%s" % (what, log))

    def read_log(self):
        if not os.path.isfile(self.log):
            return "(no log)"
        with open(self.log, encoding="utf-8", errors="replace") as f:
            return f.read()

    def entries(self):
        return dict(self.srv.directory.entries)

    def test_announce_list_update_and_switch_off(self):
        self.wait(lambda: "127.0.0.1:18538" in self.entries(), what="gate listed")
        e = self.entries()["127.0.0.1:18538"]                         # game port = https - 443 by default
        self.assertEqual((e["name"], e["region"], e["max_players"], e["https_port"], e["web_port"]),
                         ("Announcer Test", "EU West", 64, 18981, 18980))
        self.assertEqual(e["online"], 4)
        self.assertTrue(e.get("verified_at"))
        # the gate publishes the listing key in its /api/status, and the secret file exists (64 hex)
        with open(self.secret_file) as f:
            secret = f.read().strip()
        self.assertRegex(secret, r"^[0-9a-f]{64}$")
        self.assertEqual(e["key"], M.listing_key(secret))
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        ctx.check_hostname, ctx.verify_mode = False, ssl.CERT_NONE
        c = http.client.HTTPSConnection("127.0.0.1", 18981, timeout=5, context=ctx)
        c.request("GET", "/api/status")
        st = json.loads(c.getresponse().read())
        self.assertEqual(st["listing"], M.listing_key(secret))
        with socket.create_connection(("127.0.0.1", 18981), timeout=5) as raw:
            with ctx.wrap_socket(raw) as s:
                self.assertEqual(e["fingerprint"], hashlib.sha256(s.getpeercert(True)).hexdigest().upper())
        # a changed description is picked up without a restart
        self.write_props(True, name="Renamed Server")
        self.wait(lambda: self.entries().get("127.0.0.1:18538", {}).get("name") == "Renamed Server", what="rename")
        # switched off -> the announcer removes the entry and stops publishing the key
        self.write_props(False)
        self.wait(lambda: "127.0.0.1:18538" not in self.entries(), what="removed after enabled=false")
        c = http.client.HTTPSConnection("127.0.0.1", 18981, timeout=5, context=ctx)
        c.request("GET", "/api/status")
        self.assertNotIn("listing", json.loads(c.getresponse().read()))
        log = self.read_log()
        self.assertIn("listing: listed as 127.0.0.1:18538", log)
        self.assertNotIn(secret, log)                                   # the secret never goes into the log


if __name__ == "__main__":
    try:
        unittest.main(verbosity=2)
    finally:
        shutil.rmtree(TMP, ignore_errors=True)
