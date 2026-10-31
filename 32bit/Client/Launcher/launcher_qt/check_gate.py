r"""Check a Darkfall Infinite web gate with the LAUNCHER'S OWN client code (api_client + tlspin + patch_client).

  python -I 32bit\Client\Launcher\launcher_qt\check_gate.py                            live gate on 127.0.0.1 (21080 / 21443)
  python -I ...\check_gate.py --host play.example.org                                   from outside (router test)
  python -I ...\check_gate.py --web-port 48180 --https-port 48543 --register relcheck1  a private test gate + a registration
  python -I ...\check_gate.py --verify 32bit\Client\Game                               also VERIFY an install against the patch

Checks, in order: HTTPS status with the certificate pinned (default pin: <secrets>\tls_fingerprint.txt, DFI_SECRETS_DIR),
news, that plain HTTP refuses an account call (403, nothing processed), that a WRONG pin is refused before anything is sent,
the patch manifest over HTTPS, optionally a login (--login NAME, password asked on stdin), a registration (--register NAME,
random password printed once) and a verify-only patch run (--verify DIR, reads every file, writes nothing).
Exit 0 = every check passed. Never starts the game, never changes the server except --register.
"""
import argparse
import getpass
import json
import os
import pathlib
import secrets
import sys
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
import launch_logic as L  # noqa: E402
import tlspin  # noqa: E402
from api_client import ApiError  # noqa: E402

PIN_FILE = str(dfi.SECRETS / "tls_fingerprint.txt")
fails = []


def ok(cond, what):
    print(("ok    " if cond else "FAIL  ") + what)
    if not cond:
        fails.append(what)
    return cond


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--game-port", type=int, default=21000)
    ap.add_argument("--web-port", type=int, default=0, help="default game port + 80")
    ap.add_argument("--https-port", type=int, default=0, help="default game port + 443")
    ap.add_argument("--pin", default=None, help="certificate SHA-256 (default: %s)" % PIN_FILE)
    ap.add_argument("--login", default=None, help="also log in as NAME (password read from stdin / prompt)")
    ap.add_argument("--register", default=None, help="also register NAME with a random password (creates a real account!)")
    ap.add_argument("--verify", default=None, help="verify-only patch run of this install folder against the gate's manifest")
    a = ap.parse_args()
    pin = a.pin
    if pin is None:
        with open(PIN_FILE, "r", encoding="utf-8-sig") as f:
            pin = f.readline().strip()
    addr = L.parse_address("%s:%d" % (a.host, a.game_port), web_port_override=a.web_port, https_port_override=a.https_port,
                           tls_pin=pin)
    print("gate %s  (pin %s...)" % (addr, addr.tls_pin[:16]))
    api = addr.api(timeout=10)
    try:
        st = api.status()
        ok(True, "HTTPS status: %s version %s, online %d, game Frontend %s" % (st["name"], st["version"], st["online"], st["frontend"]))
    except ApiError as ex:
        ok(False, "HTTPS status: %s" % ex)
        return 1
    try:
        ok(isinstance(api.news(), list), "HTTPS news")
    except ApiError as ex:
        ok(False, "HTTPS news: %s" % ex)
    # plain HTTP must refuse account calls
    req = urllib.request.Request(addr.plain_base + "api/account/login", data=json.dumps({"username": "nobody_x",
                                 "password": "not-a-real-password"}).encode(), headers={"Content-Type": "application/json"})
    try:
        urllib.request.urlopen(req, timeout=10).read()
        ok(False, "plain HTTP account call refused (it was ACCEPTED)")
    except urllib.error.HTTPError as ex:
        ok(ex.code == 403 and b"secure" in ex.read(), "plain HTTP account call refused (HTTP %d)" % ex.code)
    except OSError as ex:
        ok(False, "plain HTTP %s not reachable: %s" % (addr.plain_base, ex))
    # wrong pin refused before sending
    bad = L.parse_address("%s:%d" % (a.host, a.game_port), web_port_override=a.web_port, https_port_override=a.https_port,
                          tls_pin="0" * 64)
    try:
        bad.api(timeout=10).status()
        ok(False, "wrong certificate pin refused (it was accepted)")
    except ApiError as ex:
        ok(ex.kind == "tls", "wrong certificate pin refused (%s)" % ex.kind)
    # patch manifest over HTTPS
    try:
        with addr.opener().open(addr.manifest_url, timeout=60) as r:
            m = json.loads(r.read().decode("utf-8"))
        ok(m.get("file_count", 0) > 0, "HTTPS patch manifest %s: %d files" % (m.get("version"), m.get("file_count", 0)))
    except (OSError, ValueError) as ex:
        ok(False, "HTTPS patch manifest %s: %s" % (addr.manifest_url, ex))
    if a.login:
        pw = getpass.getpass("password for %s: " % a.login) if sys.stdin.isatty() else sys.stdin.readline().rstrip("\r\n")
        try:
            r = api.login(a.login, pw)
            ok(True, "login %s: %d character(s) %s" % (r["account"], len(r["characters"]), [c["name"] for c in r["characters"]]))
        except ApiError as ex:
            ok(False, "login %s: %s" % (a.login, ex))
    if a.register:
        pw = secrets.token_urlsafe(12)
        try:
            api.register(a.register, pw)
            r = api.login(a.register, pw)
            ok(r["account"].lower() == a.register.lower(), "registered + logged in as %s (password %s)" % (r["account"], pw))
        except ApiError as ex:
            ok(False, "register %s: %s" % (a.register, ex))
    if a.verify:
        import launcher_core as core
        lines = []
        rc = core.run_patch_client([addr.manifest_url, "--target", a.verify, "--verify-only", "--tls-pin", addr.tls_pin],
                                   lines.append)
        tail = [l for l in lines if l.strip()][-2:]
        ok(rc == 0, "verify-only %s: exit %s %s" % (a.verify, rc, tail))
    print("ALL OK" if not fails else "%d FAILED" % len(fails))
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
