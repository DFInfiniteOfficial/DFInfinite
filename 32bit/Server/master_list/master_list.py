r"""Darkfall Infinite MASTER SERVER LIST - the public directory the launcher's "Server Browser" tab reads.

    python3 -I master_list.py --config /opt/dfi/master/master.json            (VPS, through dfi-master.service)
    python  -I 32bit\Server\master_list\master_list.py --config master.json   (Windows works the same)

Standard library only (Python 3.8+), one file, HTTPS with its own certificate (PEM). Two kinds of clients:

  game servers  POST /api/heartbeat   every ~60 s (the web gate's listing announcer, dfhost.webgate.MasterAnnouncer)
                POST /api/remove      when the server leaves the list (listing switched off, clean shutdown)
  launchers     GET  /api/servers     the list (JSON)
  anyone        GET  /api/health      {"ok":true,"servers":N}

Heartbeat body (JSON, at most 4 KB):
  {"secret":"<the server's own random listing secret, 32-128 of [A-Za-z0-9_-]>",
   "name":"..", "description":"..", "region":"..", "max_players":200, "online":3, "version":"..",
   "host":"play.example.org" (or "" = the address the heartbeat came from), "game_port":21000, "web_port":21080,
   "https_port":21443, "fingerprint":"<SHA-256 of the server's HTTPS certificate, 64 hex>",
   "website":"https://..", "discord":"https://discord.gg/..", "client":"x86"|"x64" (optional, default x86 = the 32-bit client)}

How a server gets (and stays) listed - nobody can list a fake address or someone else's server:
  1. key = sha256("dfi-listing:" + secret). The FIRST verified heartbeat for host:game_port binds that entry to the key; a
     heartbeat or removal with another secret is refused (403) for as long as the entry is listed.
  2. VERIFY-BACK: before listing (and again when the address, port or certificate changes, and every `reverify_after` s) the
     master connects to https://<host>:<https_port>/api/status itself, requires exactly the announced certificate
     (SHA-256 pin) and requires the status to carry "listing":"<key>". Only the real server, whose operator switched
     listing on, publishes that key; announcing someone else's address fails here. The master also takes the player count,
     version and Frontend state from that answer.
  3. An entry that misses ~3 heartbeats (`expire_after`, default 200 s) disappears; a failed re-verification removes it.
Abuse limits: per-IP token buckets (heartbeats, list reads), at most `max_per_ip` servers per source address and
`max_servers` in total, strict field validation and length limits, request bodies <= 4 KB, a cap on concurrent
connections and on parallel verify-backs, 10 s socket timeouts, verify-back only to PUBLIC IPv4 addresses
(`allow_private` is for tests / a LAN) and ports >= `min_port`, answers of at most 64 KB.
OPEN DIRECTORY (owner's rule, 2026-10-23): any server may list itself; there is no approval, curation, ranking or blocking
of servers by the list's operator, and no key of the operator vouches for any server (players trust each server on first
use, launcher identity.py). The only limits are the anti-abuse ones above plus the abuse list file (`banlist`, re-read when
it changes): IPv4 addresses / CIDR ranges that FLOOD or attack the list service itself ('#' comments). Host-name and
certificate entries of older ban lists are ignored (that would be curation).

Config (JSON; every key optional, defaults below in DEFAULTS); paths are relative to the config file's folder.
The README next to this file has the deploy steps (systemd unit dfi-master.service, ufw 21900/tcp).
"""
import argparse
import hashlib
import http.client
import ipaddress
import json
import logging
import os
import re
import socket
import ssl
import sys
import threading
import time
import unicodedata
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

VERSION = "1.0"
log = logging.getLogger("dfi-master")

DEFAULTS = {
    "bind": "0.0.0.0",
    "port": 21900,
    "cert": "secrets/master_cert.pem",     # PEM certificate (launchers pin its SHA-256, or a public CA cert for a domain)
    "key": "secrets/master_key.pem",       # PEM private key (chmod 600)
    "plain_http": False,                   # True = no TLS (tests only; never on the internet)
    "state_file": "state/state.json",      # the list survives a restart of the master (expired entries are dropped)
    "banlist": "banlist.txt",
    "heartbeat_interval": 60,              # told to the servers in every answer
    "expire_after": 200,                   # seconds without a heartbeat -> gone (about 3 missed beats)
    "reverify_after": 600,                 # verify-back again at least this often
    "verify_timeout": 5.0,
    "max_parallel_verify": 8,
    "allow_private": False,                # verify-back to private / loopback addresses (tests, LAN only)
    "min_port": 1024,
    "max_servers": 500,
    "max_per_ip": 5,                       # servers registered from one source address
    "heartbeats_per_minute": 6,            # per source address (token bucket, burst = this)
    "lists_per_minute": 60,                # GET /api/servers per source address
    "max_connections": 64,
}

KEY_PREFIX = b"dfi-listing:"
MAX_BODY = 4096
MAX_STATUS = 65536
HOST_RE = re.compile(r"^[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")
SECRET_RE = re.compile(r"^[A-Za-z0-9_-]{32,128}$")
URL_RE = re.compile(r"^https?://[A-Za-z0-9.-]{1,253}(:\d{1,5})?(/[A-Za-z0-9._~!$&'()*+,;=:@%/?#-]*)?$")
DISCORD_RE = re.compile(r"^https://(discord\.gg|(www\.)?discord\.com/invite)/[A-Za-z0-9-]{2,32}/?$")
VERSION_RE = re.compile(r"^[\x21-\x7e]{1,48}$")
REGIONS = ("NA East", "NA West", "NA Central", "South America", "EU West", "EU East", "Asia", "Oceania", "Africa",
           "Middle East", "Other")


def listing_key(secret):
    """What the server publishes in its /api/status ("listing") and what the master binds the entry to."""
    return hashlib.sha256(KEY_PREFIX + secret.encode("ascii")).hexdigest()


def norm_fp(fp):
    s = re.sub(r"[^0-9A-Fa-f]", "", str(fp or "")).upper()
    return s if len(s) == 64 else ""


# ============================================================================================ validation
class Invalid(ValueError):
    pass


def clean_text(v, field, lo, hi, required=True):
    """Printable single-line text: control / format characters removed, whitespace collapsed, length lo..hi."""
    if v is None:
        v = ""
    if not isinstance(v, str):
        raise Invalid("%s must be text" % field)
    s = "".join(ch if unicodedata.category(ch)[0] != "C" else " " for ch in v)
    s = re.sub(r"\s+", " ", s).strip()
    if not s and not required:
        return ""
    if len(s) < lo or len(s) > hi:
        raise Invalid("%s must be %d-%d characters" % (field, lo, hi))
    return s


def port(v, field, lo):
    if isinstance(v, bool) or not isinstance(v, int) or not lo <= v <= 65535:
        raise Invalid("%s must be a number from %d to 65535" % (field, lo))
    return v


def validate_heartbeat(b, cfg):
    if not isinstance(b, dict):
        raise Invalid("body must be a JSON object")
    secret = b.get("secret")
    if not isinstance(secret, str) or not SECRET_RE.match(secret):
        raise Invalid("secret must be 32-128 characters of A-Z a-z 0-9 _ -")
    host = b.get("host") or ""
    if not isinstance(host, str):
        raise Invalid("host must be text")
    host = host.strip().lower().rstrip(".")
    if host and (len(host) > 253 or not HOST_RE.match(host)):
        raise Invalid("host must be a host name or an IPv4 address")
    lo = int(cfg["min_port"])
    game = port(b.get("game_port", 21000), "game_port", lo)
    out = {
        "secret": secret,
        "host": host,
        "game_port": game,
        "web_port": port(b.get("web_port", game + 80), "web_port", lo),
        "https_port": port(b.get("https_port", game + 443), "https_port", lo),
        "name": clean_text(b.get("name"), "name", 3, 40),
        "description": clean_text(b.get("description"), "description", 0, 300, required=False),
        "region": "",
        "website": "",
        "discord": "",
    }
    fp = norm_fp(b.get("fingerprint"))
    if not fp:
        raise Invalid("fingerprint must be the SHA-256 of the server certificate (64 hex characters)")
    out["fingerprint"] = fp
    region = clean_text(b.get("region"), "region", 0, 24, required=False)
    if region:
        match = [r for r in REGIONS if r.lower() == region.lower()]
        out["region"] = match[0] if match else "Other"
    mp = b.get("max_players", 0)
    if isinstance(mp, bool) or not isinstance(mp, int) or not 1 <= mp <= 10000:
        raise Invalid("max_players must be a number from 1 to 10000")
    out["max_players"] = mp
    on = b.get("online", 0)
    out["online"] = on if isinstance(on, int) and not isinstance(on, bool) and 0 <= on <= mp else 0
    ver = b.get("version") or ""
    if not isinstance(ver, str) or (ver and not VERSION_RE.match(ver)):
        raise Invalid("version must be 1-48 printable ASCII characters without spaces")
    out["version"] = ver
    # [launcher 1.2, 2026-10-30] the client the server needs: x86 (the 32-bit client, also when missing) or x64 (64-bit package)
    cl = b.get("client") or "x86"
    if cl not in ("x86", "x64"):
        raise Invalid("client must be x86 or x64")
    out["client"] = cl
    for field, rx, hi in (("website", URL_RE, 200), ("discord", DISCORD_RE, 100)):
        v = b.get(field) or ""
        if not isinstance(v, str):
            raise Invalid("%s must be text" % field)
        v = v.strip()
        if v and (len(v) > hi or not rx.match(v)):
            raise Invalid("%s is not an accepted link" % field)
        out[field] = v
    return out


# ============================================================================================ helpers
class RateLimiter:
    """Token bucket per key (source IP): `per_minute` tokens per minute, burst = per_minute."""

    def __init__(self, per_minute):
        self.rate = float(per_minute) / 60.0
        self.burst = float(max(1, per_minute))
        self.b = {}
        self.lock = threading.Lock()

    def allow(self, key, now=None):
        now = time.monotonic() if now is None else now
        with self.lock:
            tokens, t = self.b.get(key, (self.burst, now))
            tokens = min(self.burst, tokens + (now - t) * self.rate)
            ok = tokens >= 1.0
            self.b[key] = (tokens - 1.0 if ok else tokens, now)
            if len(self.b) > 10000:            # forget full buckets
                for k in [k for k, (tk, tt) in self.b.items() if tk + (now - tt) * self.rate >= self.burst]:
                    del self.b[k]
            return ok


class BanList:
    """IPv4 / CIDR / host name / fingerprint per line; re-read when the file's mtime changes."""

    def __init__(self, path):
        self.path = path
        self.stamp = None
        self.nets, self.names, self.fps = [], set(), set()
        self.lock = threading.Lock()

    def _reload(self):
        try:
            st = os.stat(self.path).st_mtime_ns if self.path else None
        except OSError:
            st = None
        if st == self.stamp:
            return
        nets, names, fps = [], set(), set()
        if st is not None:
            with open(self.path, "r", encoding="utf-8-sig") as f:
                for line in f:
                    t = line.split("#", 1)[0].strip().lower()
                    if not t:
                        continue
                    try:
                        nets.append(ipaddress.ip_network(t, strict=False))
                    except ValueError:
                        # [open directory] names / certificates are not blocked any more (that would be curation)
                        log.warning("abuse list %s: %r ignored - only abusive addresses / ranges are listed", self.path, t)
            log.info("abuse list %s: %d networks", self.path, len(nets))
        self.nets, self.names, self.fps, self.stamp = nets, names, fps, st

    def banned(self, ips=(), host="", fp=""):
        with self.lock:
            self._reload()
            for ip in ips:
                if not ip:
                    continue
                try:
                    a = ipaddress.ip_address(ip)
                except ValueError:
                    continue
                if any(a in n for n in self.nets if n.version == a.version):
                    return "address %s is banned" % ip
        return ""


class VerifyError(Exception):
    pass


def resolve_ipv4(host, allow_private):
    try:
        infos = socket.getaddrinfo(host, None, socket.AF_INET, socket.SOCK_STREAM)
    except (socket.gaierror, UnicodeError) as ex:
        raise VerifyError("cannot resolve %s (%s)" % (host, ex))
    for info in infos:
        ip = info[4][0]
        a = ipaddress.ip_address(ip)
        if allow_private and not (a.is_multicast or a.is_unspecified or a.is_reserved):
            return ip
        if a.is_global:
            return ip
    raise VerifyError("%s does not resolve to a public IPv4 address" % host)


def verify_back(host, https_port, fingerprint, key, timeout=5.0, allow_private=False):
    """Connect to https://host:https_port/api/status with the certificate pinned; require "listing" == key.
    Returns (resolved ip, status dict). Raises VerifyError with a reason fit for the server operator."""
    ip = resolve_ipv4(host, allow_private)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False               # identity = the pinned certificate, checked right after the handshake
    ctx.verify_mode = ssl.CERT_NONE
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    try:
        raw = socket.create_connection((ip, https_port), timeout=timeout)
    except OSError as ex:
        raise VerifyError("cannot connect to %s:%d (%s) - is the HTTPS port open to the internet?" % (host, https_port, ex))
    try:
        try:
            s = ctx.wrap_socket(raw, server_hostname=None)
        except (ssl.SSLError, OSError) as ex:
            raise VerifyError("TLS handshake with %s:%d failed (%s)" % (host, https_port, ex))
        raw = s
        der = s.getpeercert(binary_form=True)
        fp = hashlib.sha256(der or b"").hexdigest().upper()
        if fp != fingerprint:
            raise VerifyError("%s:%d presents certificate %s..., not the announced %s..." % (host, https_port, fp[:16], fingerprint[:16]))
        conn = http.client.HTTPConnection(host, https_port, timeout=timeout)
        conn.sock = s
        try:
            conn.request("GET", "/api/status", headers={"Host": "%s:%d" % (host, https_port), "User-Agent": "DFI-Master/" + VERSION,
                                                        "Accept": "application/json", "Connection": "close"})
            r = conn.getresponse()
            body = r.read(MAX_STATUS + 1)
        except (OSError, http.client.HTTPException) as ex:
            raise VerifyError("no /api/status answer from %s:%d (%s)" % (host, https_port, ex))
        if r.status != 200 or len(body) > MAX_STATUS:
            raise VerifyError("/api/status of %s:%d answered HTTP %d" % (host, https_port, r.status))
        try:
            st = json.loads(body.decode("utf-8"))
        except (UnicodeDecodeError, ValueError):
            raise VerifyError("/api/status of %s:%d is not JSON" % (host, https_port))
        if not isinstance(st, dict) or st.get("ok") is not True:
            raise VerifyError("/api/status of %s:%d is not a Darkfall Infinite gate" % (host, https_port))
        if st.get("listing") != key:
            raise VerifyError("the server at %s:%d does not publish this listing key - public listing is not switched on there, "
                              "or it belongs to another operator" % (host, https_port))
        return ip, st
    finally:
        try:
            raw.close()
        except OSError:
            pass


# ============================================================================================ the list
class Directory:
    """The entries (id = host:game_port) with their key binding; thread-safe; persisted to state_file."""

    PUBLIC = ("id", "name", "description", "region", "host", "game_port", "web_port", "https_port", "fingerprint", "version", "client",
              "online", "max_players", "frontend", "website", "discord", "first_seen", "last_seen", "verified_at")

    def __init__(self, cfg, verify=verify_back, clock=time.time):
        self.cfg = cfg
        self.verify = verify
        self.clock = clock
        self.lock = threading.RLock()
        self.entries = {}
        self.bans = BanList(cfg.get("banlist_path"))
        self.verify_slots = threading.BoundedSemaphore(int(cfg["max_parallel_verify"]))
        self.hb_limit = RateLimiter(int(cfg["heartbeats_per_minute"]))
        self.list_limit = RateLimiter(int(cfg["lists_per_minute"]))
        self.state_file = cfg.get("state_path")
        self._load()

    # ---------------------------------------------------------------- persistence
    def _load(self):
        if not self.state_file or not os.path.isfile(self.state_file):
            return
        try:
            with open(self.state_file, "r", encoding="utf-8") as f:
                d = json.load(f)
            now = self.clock()
            for k, e in (d.get("entries") or {}).items():
                if isinstance(e, dict) and now - float(e.get("last_seen", 0)) <= float(self.cfg["expire_after"]):
                    self.entries[k] = e
            log.info("state: %d entries loaded from %s", len(self.entries), self.state_file)
        except (OSError, ValueError, TypeError) as ex:
            log.warning("state file %s unreadable (%s) - starting with an empty list", self.state_file, ex)

    def _save(self):
        if not self.state_file:
            return
        try:
            os.makedirs(os.path.dirname(os.path.abspath(self.state_file)), exist_ok=True)
            tmp = self.state_file + ".tmp"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump({"saved": self.clock(), "entries": self.entries}, f, indent=1, sort_keys=True)
            os.replace(tmp, self.state_file)
        except OSError as ex:
            log.warning("cannot save state: %s", ex)

    # ---------------------------------------------------------------- operations
    def prune(self):
        now = self.clock()
        with self.lock:
            gone = [k for k, e in self.entries.items() if now - e["last_seen"] > float(self.cfg["expire_after"])]
            for k in list(self.entries):
                e = self.entries[k]
                if k not in gone and self.bans.banned((e.get("ip"), e.get("source_ip")), e.get("host"), e.get("fingerprint")):
                    gone.append(k)
            for k in gone:
                log.info("expired/banned: %s (%s)", k, self.entries[k].get("name"))
                del self.entries[k]
            if gone:
                self._save()
        return len(gone)

    def heartbeat(self, body, source_ip):
        """-> (http status, answer dict)."""
        if not self.hb_limit.allow(source_ip):
            return 429, {"ok": False, "error": "too many heartbeats from %s - slow down" % source_ip}
        try:
            hb = validate_heartbeat(body, self.cfg)
        except Invalid as ex:
            return 400, {"ok": False, "error": str(ex)}
        host = hb["host"] or source_ip
        sid = "%s:%d" % (host, hb["game_port"])
        why = self.bans.banned((source_ip,), host, hb["fingerprint"])
        if why:
            return 403, {"ok": False, "error": "refused: " + why}
        key = listing_key(hb["secret"])
        now = self.clock()
        self.prune()
        with self.lock:
            old = self.entries.get(sid)
            if old is not None and old["key"] != key:
                return 403, {"ok": False, "error": "%s is listed by another server key (wait until it expires, ~%d s after its last "
                                                   "heartbeat)" % (sid, int(self.cfg["expire_after"]))}
            if old is None:
                if len(self.entries) >= int(self.cfg["max_servers"]):
                    return 503, {"ok": False, "error": "the list is full"}
                if sum(1 for e in self.entries.values() if e.get("source_ip") == source_ip) >= int(self.cfg["max_per_ip"]):
                    return 429, {"ok": False, "error": "too many servers listed from %s" % source_ip}
            need = old is None or old["https_port"] != hb["https_port"] or old["fingerprint"] != hb["fingerprint"] or \
                now - old.get("verified_at", 0) > float(self.cfg["reverify_after"])
        status = None
        ip = old.get("ip") if old else None
        if need:
            if not self.verify_slots.acquire(timeout=float(self.cfg["verify_timeout"]) * 2):
                return 503, {"ok": False, "error": "busy - try again"}
            try:
                ip, status = self.verify(host, hb["https_port"], hb["fingerprint"], key, float(self.cfg["verify_timeout"]),
                                         bool(self.cfg["allow_private"]))
            except VerifyError as ex:
                with self.lock:
                    if sid in self.entries and self.entries[sid]["key"] == key:
                        del self.entries[sid]           # listed before, not reachable / not opted in any more
                        self._save()
                log.info("verify-back FAILED for %s from %s: %s", sid, source_ip, ex)
                return 422, {"ok": False, "error": "verify-back failed: %s" % ex}
            finally:
                self.verify_slots.release()
            why = self.bans.banned((ip,), host, hb["fingerprint"])
            if why:
                return 403, {"ok": False, "error": "refused: " + why}
        with self.lock:
            cur = self.entries.get(sid)
            if cur is not None and cur["key"] != key:       # someone else won a race while we verified
                return 403, {"ok": False, "error": "%s is listed by another server key" % sid}
            e = dict(cur or {"id": sid, "first_seen": now, "key": key, "source_ip": source_ip})
            for k in ("name", "description", "region", "game_port", "web_port", "https_port", "fingerprint", "version",
                      "max_players", "website", "discord", "client"):
                e[k] = hb[k]
            e["host"], e["last_seen"], e["ip"], e["source_ip"] = host, now, ip, source_ip
            if status is not None:
                e["verified_at"] = now
                n = status.get("online")
                e["online"] = max(0, min(n if isinstance(n, int) and not isinstance(n, bool) else 0, hb["max_players"]))
                e["frontend"] = "down" if status.get("frontend") == "down" else "up"
                sc = status.get("client")            # [launcher 1.2] the verified status says it best
                e["client"] = "x64" if isinstance(sc, dict) and sc.get("type") == "x64" else e.get("client", "x86")
                sv = status.get("version")
                if isinstance(sv, str) and VERSION_RE.match(sv):
                    e["version"] = sv
            else:
                e["online"] = hb["online"]
            self.entries[sid] = e
            if cur is None or status is not None:
                self._save()
        if cur is None:
            log.info("LISTED %s %r from %s (verified %s)", sid, hb["name"], source_ip, ip)
        return 200, {"ok": True, "id": sid, "listed": True, "verified": status is not None, "interval": int(self.cfg["heartbeat_interval"]),
                     "expire_after": int(self.cfg["expire_after"])}

    def remove(self, body, source_ip):
        if not self.hb_limit.allow(source_ip):
            return 429, {"ok": False, "error": "too many requests"}
        if not isinstance(body, dict) or not isinstance(body.get("secret"), str) or not SECRET_RE.match(body["secret"]):
            return 400, {"ok": False, "error": "secret missing or malformed"}
        host = body.get("host") or source_ip
        if not isinstance(host, str) or not HOST_RE.match(host.strip().lower().rstrip(".") or "-"):
            return 400, {"ok": False, "error": "bad host"}
        try:
            game = port(body.get("game_port", 21000), "game_port", 1)
        except Invalid as ex:
            return 400, {"ok": False, "error": str(ex)}
        sid = "%s:%d" % (host.strip().lower().rstrip("."), game)
        key = listing_key(body["secret"])
        with self.lock:
            e = self.entries.get(sid)
            if e is None:
                return 200, {"ok": True, "removed": False}
            if e["key"] != key:
                return 403, {"ok": False, "error": "wrong key for %s" % sid}
            del self.entries[sid]
            self._save()
        log.info("REMOVED %s by its owner (%s)", sid, source_ip)
        return 200, {"ok": True, "removed": True}

    def listing(self):
        self.prune()
        with self.lock:
            servers = [{k: e.get(k) for k in self.PUBLIC} for e in self.entries.values()]
        servers.sort(key=lambda e: (-(e.get("online") or 0), (e.get("name") or "").lower()))
        return {"ok": True, "master": VERSION, "generated": int(self.clock()), "interval": int(self.cfg["heartbeat_interval"]),
                "servers": servers}


# ============================================================================================ HTTP(S)
class Handler(BaseHTTPRequestHandler):
    server_version = "DFI-Master/" + VERSION
    sys_version = ""
    timeout = 10
    protocol_version = "HTTP/1.0"

    def log_message(self, fmt, *args):
        log.debug("%s %s", self.client_address[0], fmt % args)

    def _json(self, code, obj):
        data = json.dumps(obj, separators=(",", ":")).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def _path(self):
        return self.path.split("?", 1)[0]

    def do_GET(self):
        d = self.server.directory
        p = self._path()
        if p in ("/api/servers", "/api/servers/"):
            if not d.list_limit.allow(self.client_address[0]):
                return self._json(429, {"ok": False, "error": "too many requests"})
            return self._json(200, d.listing())
        if p == "/api/health":
            return self._json(200, {"ok": True, "master": VERSION, "servers": len(d.entries)})
        self._json(404, {"ok": False, "error": "not found"})

    def do_POST(self):
        p = self._path()
        if p not in ("/api/heartbeat", "/api/remove"):
            return self._json(404, {"ok": False, "error": "not found"})
        try:
            n = int(self.headers.get("Content-Length") or "-1")
        except ValueError:
            n = -1
        if n < 0:
            return self._json(411, {"ok": False, "error": "Content-Length required"})
        if n > MAX_BODY:
            return self._json(413, {"ok": False, "error": "body too large"})
        try:
            body = json.loads(self.rfile.read(n).decode("utf-8")) if n else None
        except (UnicodeDecodeError, ValueError):
            return self._json(400, {"ok": False, "error": "body must be JSON"})
        d = self.server.directory
        ip = self.client_address[0]
        code, ans = d.heartbeat(body, ip) if p == "/api/heartbeat" else d.remove(body, ip)
        if code != 200:
            log.info("%s %s -> %d %s", ip, p, code, ans.get("error"))
        self._json(code, ans)

    def _refuse(self):
        self._json(405, {"ok": False, "error": "method not allowed"})

    do_PUT = do_DELETE = do_PATCH = do_OPTIONS = _refuse


class MasterServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True
    request_queue_size = 64

    def __init__(self, addr, directory, tls_ctx=None, max_connections=64):
        super().__init__(addr, Handler)
        self.directory = directory
        self.tls_ctx = tls_ctx
        self.slots = threading.BoundedSemaphore(int(max_connections))

    def process_request(self, request, client_address):
        if not self.slots.acquire(blocking=False):      # too many open connections: drop this one at once
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, client_address)
        except Exception:
            self.slots.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.slots.release()

    def finish_request(self, request, client_address):
        request.settimeout(Handler.timeout)
        if self.tls_ctx is None:
            return super().finish_request(request, client_address)
        try:
            tls = self.tls_ctx.wrap_socket(request, server_side=True)     # handshake in this worker thread, not in accept()
        except (ssl.SSLError, OSError) as ex:
            log.debug("TLS handshake from %s failed: %s", client_address[0], ex)
            return
        try:
            super().finish_request(tls, client_address)
        finally:
            try:
                tls.close()
            except OSError:
                pass

    def handle_error(self, request, client_address):
        log.debug("connection from %s ended with %s", client_address[0], sys.exc_info()[1])


def server_tls_context(cert, key):
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(cert, key)
    return ctx


def cert_fingerprint(cert_pem_path):
    with open(cert_pem_path, "r", encoding="ascii") as f:
        der = ssl.PEM_cert_to_DER_cert(f.read())
    return hashlib.sha256(der).hexdigest().upper()


def load_config(path=None, overrides=None):
    cfg = dict(DEFAULTS)
    base = os.getcwd()
    if path:
        with open(path, "r", encoding="utf-8-sig") as f:
            d = json.load(f)
        if not isinstance(d, dict):
            raise ValueError("config must be a JSON object")
        unknown = set(d) - set(DEFAULTS)
        if unknown:
            raise ValueError("unknown config keys: %s" % ", ".join(sorted(unknown)))
        cfg.update(d)
        base = os.path.dirname(os.path.abspath(path))
    cfg.update(overrides or {})

    def rel(v):
        return os.path.join(base, v) if v else ""
    cfg["cert"], cfg["key"] = rel(cfg["cert"]), rel(cfg["key"])
    cfg["state_path"], cfg["banlist_path"] = rel(cfg["state_file"]), rel(cfg["banlist"])
    return cfg


def start(cfg, verify=verify_back):
    """Start the master in a daemon thread; returns the server (.directory; .shutdown() + .server_close() to stop)."""
    tls = None if cfg.get("plain_http") else server_tls_context(cfg["cert"], cfg["key"])
    d = Directory(cfg, verify=verify)
    srv = MasterServer((cfg["bind"], int(cfg["port"])), d, tls, cfg["max_connections"])
    threading.Thread(target=srv.serve_forever, name="master-http", daemon=True).start()

    def janitor():
        while True:
            time.sleep(10)
            try:
                d.prune()
            except Exception:  # noqa: BLE001
                log.exception("prune failed")
    threading.Thread(target=janitor, name="master-prune", daemon=True).start()
    return srv


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--config", help="JSON config (see DEFAULTS); paths in it are relative to its folder")
    ap.add_argument("--port", type=int)
    ap.add_argument("--fingerprint", action="store_true", help="print the SHA-256 of the configured certificate and exit")
    ap.add_argument("-v", "--verbose", action="store_true")
    a = ap.parse_args(argv)
    logging.basicConfig(level=logging.DEBUG if a.verbose else logging.INFO, stream=sys.stdout,
                        format="%(asctime)s %(levelname)s %(message)s")
    cfg = load_config(a.config, {"port": a.port} if a.port else None)
    if a.fingerprint:
        print(cert_fingerprint(cfg["cert"]))
        return 0
    if cfg.get("plain_http") and cfg["bind"] not in ("127.0.0.1", "localhost"):
        log.warning("plain_http is on and bound to %s - test use only", cfg["bind"])
    srv = start(cfg)
    log.info("DFI master list %s on %s://%s:%d/ (certificate SHA-256 %s), %d entries", VERSION,
             "http" if cfg.get("plain_http") else "https", cfg["bind"], int(cfg["port"]),
             "-" if cfg.get("plain_http") else cert_fingerprint(cfg["cert"]), len(srv.directory.entries))
    stop = threading.Event()
    try:
        import signal
        signal.signal(signal.SIGTERM, lambda *_: stop.set())
    except (ImportError, ValueError):
        pass
    try:
        while not stop.wait(1.0):
            pass
    except KeyboardInterrupt:
        pass
    srv.shutdown()
    srv.server_close()
    srv.directory._save()
    log.info("stopped")
    return 0


if __name__ == "__main__":
    sys.exit(main())
