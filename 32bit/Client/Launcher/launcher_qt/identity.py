r"""Darkfall Infinite launcher - one IDENTITY record per server, trust on first use (Source/notes/server_identity.md).

A server is known by "host:gameport". Its record (server_identities.json in the launcher's settings folder):
  {"cert": SHA-256 of its HTTPS certificate, "sign": its content-signing public key (Ed25519, hex), "first": t, "last": t}
* The FIRST time the player joins a server both are remembered silently (no dialog, no key talk).
* From then on the certificate must match (checked right after the TLS handshake, before any byte is sent) and every update
  of that server must be signed by the remembered key.
* A CHANGE of either raises IdentityChanged; the window shows ONE plain warning ("This server's identity changed since you
  last played ...", Continue / Cancel). Continue stores the new value(s) (accept()).
Every server is treated the same way - the owner's own servers too. (The launcher's SELF-UPDATE is different: it is signed
with the official key built into the launcher, its own identity.)
Older launchers kept the certificate in known_servers.json ("host:httpsport") and settings "server_pins" ("host:gameport");
those are taken over silently on first use (migrate()).
"""
import json
import os
import threading
import time

import launch_logic as L
import tlspin

core = L.core
_lock = threading.Lock()


class IdentityChanged(tlspin.PinError):
    """A server's certificate or signing key is not the one remembered for it. what: "certificate" | "signing key" |
    "unsigned" (it signed before and now does not). new = the new value (fingerprint / public key hex) or ""."""

    def __init__(self, key, what, old, new):
        super().__init__("this server's identity changed since you last played (%s)" % what)
        self.key, self.what, self.old, self.new = key, what, old, new


def path():
    return os.path.join(core.app_dir(), "server_identities.json")


def _load():
    try:
        with open(path(), "r", encoding="utf-8") as f:
            d = json.load(f)
        return d if isinstance(d, dict) else {}
    except (OSError, ValueError):
        return {}


def _save(d):
    p = path()
    os.makedirs(os.path.dirname(p), exist_ok=True)
    tmp = p + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(d, f, indent=1, sort_keys=True)
    os.replace(tmp, p)


def key_of(host, game_port):
    return "%s:%d" % (str(host).strip().lower(), int(game_port))


def get(key):
    with _lock:
        return dict(_load().get(key) or {})


def _update(key, **vals):
    with _lock:
        d = _load()
        r = dict(d.get(key) or {})
        now = int(time.time())
        r.setdefault("first", now)
        r["last"] = now
        for k, v in vals.items():
            if v is not None:
                r[k] = v
        d[key] = r
        _save(d)
        return r


def remember(key, cert=None, sign=None):
    """Trust on first use: store what is not known yet (never overwrites)."""
    r = get(key)
    return _update(key, cert=cert if cert and not r.get("cert") else None, sign=sign if sign and not r.get("sign") else None)


def accept(key, cert=None, sign=None):
    """The player chose Continue after an identity warning: the new value(s) replace the old."""
    return _update(key, cert=cert, sign=sign)


def forget(key):
    with _lock:
        d = _load()
        d.pop(key, None)
        _save(d)


def migrate(key, host, https_port, settings_pin=""):
    """Take over an older launcher's certificate trust for this server (known_servers.json / server_pins), once."""
    if get(key).get("cert"):
        return
    old = tlspin.normalize(settings_pin)
    if not old:
        try:
            with open(L.known_servers_file(), "r", encoding="utf-8") as f:
                old = tlspin.normalize(json.load(f).get("%s:%d" % (str(host).lower(), int(https_port)), ""))
        except (OSError, ValueError, AttributeError):
            old = ""
    if old:
        remember(key, cert=old)


class CertChecker(tlspin.Checker):
    """The HTTPS certificate check for a game server, backed by its identity record. hint = a fingerprint from the server list
    (used only while nothing is remembered: a mismatch there is reported like a change)."""

    def __init__(self, key, hint=""):
        super().__init__("")
        self.key = key
        self.hint = tlspin.normalize(hint)

    def check(self, host, port, der):
        fp = tlspin.fingerprint(der)
        self.last_seen = fp
        old = tlspin.normalize(get(self.key).get("cert", "")) or self.hint
        if old and old != fp:
            raise IdentityChanged(self.key, "certificate", old, fp)
        remember(self.key, cert=fp)
        return fp


def checker_for(addr):
    """The certificate checker for a game server address (launch_logic.ServerAddress)."""
    key = key_of(addr.host, addr.game_port)
    migrate(key, addr.host, addr.https_port)
    return CertChecker(key, addr.tls_pin)


def check_signer(key, pub):
    """A server's update is signed by pub (already verified against the bytes). First time: remembered. Same: fine.
    Another key: IdentityChanged."""
    old = get(key).get("sign", "")
    if old and old != pub:
        raise IdentityChanged(key, "signing key", old, pub)
    remember(key, sign=pub)


def check_unsigned(key):
    """A server sent an UNSIGNED update. Fine for a server that never signed (an older web gate); a server that signed before
    and now does not: IdentityChanged."""
    old = get(key).get("sign", "")
    if old:
        raise IdentityChanged(key, "unsigned", old, "")
