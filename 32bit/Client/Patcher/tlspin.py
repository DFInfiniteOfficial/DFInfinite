r"""Certificate pinning for the Darkfall Infinite web gate's HTTPS (self-signed certificate, no public CA).

The server's certificate is trusted by its SHA-256 fingerprint (64 hex characters, colons/spaces ignored), not by a CA and not
by host name, so the owner can use a plain IP or a dynamic DNS name. Two ways to know the fingerprint:
  * pinned  - given explicitly (the player package ships it in player_defaults.json -> launcher setting "tls_pin");
  * TOFU    - "trust on first use": no pin given, the first fingerprint seen for host:port is stored in a small JSON file
              (known_servers.json in the launcher's folder) and every later connection must match it.
A mismatch raises PinError (an OSError, so urllib reports it as URLError(reason=PinError)) and nothing is sent: the TLS
handshake is completed before any request byte (and so any password) leaves the machine.

    opener = tlspin.build_opener(pin="612D...B6")              # or known_file=r"...\known_servers.json"
    opener.open("https://host:21443/api/status", timeout=8)
Standard library only.
"""
import hashlib
import http.client
import json
import os
import re
import ssl
import threading
import urllib.request

_lock = threading.Lock()


class PinError(OSError):
    """The server's certificate is not the pinned / previously seen one."""


def normalize(fp):
    s = re.sub(r"[^0-9A-Fa-f]", "", fp or "").upper()
    return s if len(s) == 64 else ""


def fingerprint(der):
    return hashlib.sha256(der).hexdigest().upper()


def _load(path):
    try:
        with open(path, "r", encoding="utf-8") as f:
            d = json.load(f)
        return d if isinstance(d, dict) else {}
    except (OSError, ValueError):
        return {}


def _save(path, d):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(d, f, indent=1, sort_keys=True)
    os.replace(tmp, path)


class Checker:
    """Decides whether a certificate (DER bytes) is acceptable for host:port."""

    def __init__(self, pin="", known_file=None, on_new=None):
        self.pin = normalize(pin)
        if pin and not self.pin:
            raise ValueError("certificate pin must be 64 hex characters (SHA-256): %r" % pin)
        self.known_file = known_file
        self.on_new = on_new
        self.last_seen = None

    def check(self, host, port, der):
        fp = fingerprint(der)
        self.last_seen = fp
        if self.pin:
            if fp != self.pin:
                raise PinError("the server's certificate changed since your last visit (now %s..., before %s...)"
                               % (fp[:16], self.pin[:16]))
            return fp
        if not self.known_file:
            return fp            # no pin and nowhere to remember: encrypted, but not authenticated (CLI use only)
        key = "%s:%d" % (str(host).lower(), int(port))
        with _lock:
            d = _load(self.known_file)
            old = normalize(d.get(key, ""))
            if old and old != fp:
                raise PinError("the certificate of %s changed since your last visit (now %s..., before %s...)"
                               % (key, fp[:16], old[:16]))
            if not old:
                d[key] = fp
                _save(self.known_file, d)
                if self.on_new:
                    self.on_new(key, fp)
        return fp


def client_context():
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False           # identity = the pinned fingerprint, checked right after the handshake
    ctx.verify_mode = ssl.CERT_NONE
    try:
        ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    except (AttributeError, ValueError):
        pass
    return ctx


class PinnedHTTPSConnection(http.client.HTTPSConnection):
    checker = None

    def connect(self):
        super().connect()
        der = self.sock.getpeercert(binary_form=True)
        try:
            if not der:
                raise PinError("the server sent no certificate")
            self.checker.check(self.host, self.port, der)
        except Exception:
            self.sock.close()
            self.sock = None
            raise


class PinnedHTTPSHandler(urllib.request.HTTPSHandler):
    def __init__(self, checker):
        self.checker = checker
        super().__init__(context=client_context())

    def https_open(self, req):
        checker = self.checker

        def factory(host, **kw):
            c = PinnedHTTPSConnection(host, **kw)
            c.checker = checker
            return c
        return self.do_open(factory, req, context=self._context)


def build_opener(pin="", known_file=None, on_new=None, checker=None):
    """urllib opener: http:// as usual, https:// with the pin / TOFU check. checker overrides pin/known_file."""
    return urllib.request.build_opener(PinnedHTTPSHandler(checker or Checker(pin, known_file, on_new)))


def probe(host, port, timeout=6.0):
    """The SHA-256 fingerprint of the certificate host:port presents (no trust decision; for display and tests)."""
    import socket
    with socket.create_connection((host, int(port)), timeout=timeout) as raw:
        with client_context().wrap_socket(raw, server_hostname=None) as s:
            return fingerprint(s.getpeercert(binary_form=True))
