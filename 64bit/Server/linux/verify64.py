r"""Verify a running 64-bit PUBLIC server from the outside (2026-10-30): what a player's launcher sees.

  python -I 64bit\Server\linux\verify64.py --host <VPS address> [--port-base 24000] [--pin <SHA-256>] [--master https://<host>:21900/]

Checks (exit 0 = all OK):
  1. HTTPS /api/status answers (certificate fingerprint printed; --pin = must match), frontend "up", "client": type x64,
     protocol 64048, clients contains "modern", base = the patch root's version;
  2. /patch/manifest.json over HTTPS: client_type x64, the same version; /patch/manifest.sig.json is there (kind client64-manifest);
  3. the account API is reachable over HTTPS only (plain HTTP refuses a login);
  4. the game port accepts a TCP connection;
  5. with --master: the master list has this server (host + game port) with "client": "x64".
Standard library only; it sends no password and creates nothing.
"""
import argparse
import hashlib
import http.client
import json
import socket
import ssl
import sys


def fetch(host, port, path, tls=True, method="GET", body=None):
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE          # self-signed: the fingerprint is checked instead (as the launcher pins it)
    c = http.client.HTTPSConnection(host, port, timeout=20, context=ctx) if tls else http.client.HTTPConnection(host, port, timeout=20)
    c.request(method, path, body=body, headers={"User-Agent": "DFI-verify64", "Content-Type": "application/json"})
    r = c.getresponse()
    data = r.read()
    fp = ""
    if tls:
        der = c.sock.getpeercert(binary_form=True) if c.sock else None
        fp = hashlib.sha256(der).hexdigest().upper() if der else ""
    c.close()
    return r.status, data, fp


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--host", required=True)
    ap.add_argument("--port-base", type=int, default=24000)
    ap.add_argument("--pin", default="")
    ap.add_argument("--master", default="", help="master list URL, e.g. https://<host>:21900/")
    a = ap.parse_args()
    game, http_port, https = a.port_base, a.port_base + 80, a.port_base + 443
    bad = []

    def ok(cond, what):
        print(("OK    " if cond else "FAIL  ") + what)
        if not cond:
            bad.append(what)

    try:
        code, data, fp = fetch(a.host, https, "/api/status")
        st = json.loads(data.decode("utf-8"))
    except Exception as ex:
        print("FAIL  https://%s:%d/api/status: %s" % (a.host, https, ex))
        return 1
    print("      certificate SHA-256 %s" % fp)
    ok(code == 200, "/api/status HTTP %d" % code)
    if a.pin:
        ok(fp == a.pin.upper(), "certificate matches --pin")
    cl = st.get("client") or {}
    ok(st.get("frontend") == "up", "game server up (frontend=%s, %s online)" % (st.get("frontend"), st.get("online")))
    ok(cl.get("type") == "x64", "client type x64 (%s)" % cl.get("type"))
    ok(cl.get("protocol") == 64048, "protocol 64048 (%s)" % cl.get("protocol"))
    ok("modern" in (cl.get("clients") or ["modern"]), "variant modern offered (%s)" % cl.get("clients"))
    print("      server %r, version %s, base %s, listing %s" % (st.get("name"), st.get("version"), cl.get("base"), "on" if st.get("listing") else "off"))
    try:
        code, data, _ = fetch(a.host, https, "/patch/manifest.json")
        m = json.loads(data.decode("utf-8"))
        ok(code == 200 and m.get("client_type") == "x64", "patch manifest x64 (%s files, %.1f GB)" % (m.get("file_count"), (m.get("total_size") or 0) / 1e9))
        ok(m.get("version") == cl.get("base"), "manifest version %s = status base" % m.get("version"))
        code, data, _ = fetch(a.host, https, "/patch/manifest.sig.json")
        sig = json.loads(data.decode("utf-8")) if code == 200 else {}
        ok(code == 200 and sig.get("kind") == "client64-manifest", "manifest signed (kind %s)" % sig.get("kind"))
    except Exception as ex:
        ok(False, "patch manifest: %s" % ex)
    try:
        code, data, _ = fetch(a.host, http_port, "/api/account/login", tls=False, method="POST", body=b'{"username":"x","password":"y"}')
        ok(code == 403, "plain HTTP refuses the account API (HTTP %d)" % code)
    except Exception as ex:
        ok(False, "http://%s:%d: %s" % (a.host, http_port, ex))
    try:
        socket.create_connection((a.host, game), timeout=10).close()
        ok(True, "game port %d accepts connections" % game)
    except OSError as ex:
        ok(False, "game port %d: %s" % (game, ex))
    if a.master:
        try:
            u = a.master.rstrip("/").split("://", 1)[1]
            mh, mp = u.rsplit(":", 1) if ":" in u else (u, "443")
            code, data, _ = fetch(mh, int(mp), "/api/servers")
            servers = json.loads(data.decode("utf-8")).get("servers", [])
            mine = [s for s in servers if s.get("game_port") == game and (s.get("host") == a.host or s.get("fingerprint") == fp)]
            ok(bool(mine), "listed on the master (%d servers listed)" % len(servers))
            if mine:
                ok(mine[0].get("client") == "x64", "master entry client %s" % mine[0].get("client"))
        except Exception as ex:
            ok(False, "master list: %s" % ex)
    print("ALL OK" if not bad else "%d check(s) FAILED" % len(bad))
    return 0 if not bad else 1


if __name__ == "__main__":
    sys.exit(main())
