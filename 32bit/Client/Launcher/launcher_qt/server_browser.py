r"""Darkfall Infinite launcher - SERVER BROWSER logic (GUI-free; the tab itself is browser_page.py).

The list comes from the master server list (Server\master_list\master_list.py, default https://<DFI_VPS_HOST>:21900/), whose
certificate is PINNED by its SHA-256 (DEFAULT_MASTER_PIN; settings "master_url" / "master_pin"; an empty pin = a master with
a public CA certificate, checked the normal way). Everything in the list was written by other people's servers, so every
field is re-validated and clipped here, and the UI shows it as plain text only.

  fetch_list(url, pin)        -> [ServerEntry]  (GET <master>/api/servers)
  ping(host, port)            -> ms or None     (TCP connect time to the server's HTTPS port - its web gate; the 2008 game
                                                 Frontend on the game port is not poked by every launcher every minute)
  fetch_details(entry)        -> status + news  (the server's own /api/status + /api/news over HTTPS, certificate pinned to the
                                                 fingerprint the master verified)
  filter_entries(...)         search / view (all, favourites, recent) / hide full / hide offline / same version only
  apply_connect(s, entry)     the settings change "Connect" makes: server address, port overrides, the certificate pin
  pin_key / sync_pin          per-server certificate pins ("server_pins"), so switching servers never mixes up pins
Standard library only; tested by test_launcher_qt.py (BrowserLogicTests, BrowserUiTests).
"""
import concurrent.futures
import json
import re
import socket
import ssl
import time
import unicodedata
import urllib.error
import urllib.request

import launch_logic as L
import tlspin
from api_client import ApiClient, ApiError, USER_AGENT
import official_host

core = L.core

DEFAULT_MASTER_URL = official_host.url(21900)
DEFAULT_MASTER_PIN = "0C6D5C97AD46928267735F1765C1B65AF23AD08E7D3B3B8C52F8AE7D77BE53A5"
# earlier built-in pins: a settings file saved by an older launcher still holds one; it means "the default", not a choice
RETIRED_MASTER_PINS = {"2D9A2419922CAC42FF84D5BD751A5D7338996A4345D6B1F492D88E0AD6844141"}
AUTO_REFRESH_S = 60
MAX_LIST_BYTES = 2 * 1024 * 1024
MAX_ENTRIES = 1000
MAX_RECENT = 12

BROWSER_DEFAULTS = {
    "master_url": DEFAULT_MASTER_URL,
    "master_pin": DEFAULT_MASTER_PIN,      # "" = CA-verified master (a domain with a public certificate)
    "server_pins": {},                     # "host:gameport" -> SHA-256 of that server's certificate (trusted by the player)
    "browser_favourites": [],              # [{"key","address","name","fp"}]
    "browser_recent": [],                  # [{"key","address","name","fp","time"}], newest first
    "browser_view": "all",                 # all | fav | recent
    "browser_search": "",
    "browser_hide_full": False,
    "browser_hide_offline": False,
    "browser_same_version": False,
    "browser_autorefresh": True,
}
for _k, _v in BROWSER_DEFAULTS.items():
    core.DEFAULT_SETTINGS.setdefault(_k, _v)


class MasterError(Exception):
    def __init__(self, message, kind="offline"):
        super().__init__(message)
        self.kind = kind          # offline | tls | bad


# =============================================================================================== entries
def clean(v, hi):
    """Untrusted text -> printable single line, at most hi characters."""
    s = v if isinstance(v, str) else ("" if v is None else str(v))
    s = "".join(ch if unicodedata.category(ch)[0] != "C" else " " for ch in s)
    s = re.sub(r"\s+", " ", s).strip()
    return s[:hi]


def _port(v):
    return v if isinstance(v, int) and not isinstance(v, bool) and 0 < v < 65536 else 0


_URL_RE = re.compile(r"^https?://[A-Za-z0-9.-]{1,253}(:\d{1,5})?(/[A-Za-z0-9._~!$&'()*+,;=:@%/?#-]*)?$")


class ServerEntry:
    """One server of the browser (from the master, or a favourite added by address)."""

    __slots__ = ("key", "host", "game_port", "web_port", "https_port", "name", "description", "region", "version", "online",
                 "max_players", "fingerprint", "frontend", "website", "discord", "listed", "favourite_only", "last_seen",
                 "client")

    def __init__(self, host, game_port, web_port=0, https_port=0, name="", description="", region="", version="", online=0,
                 max_players=0, fingerprint="", frontend="up", website="", discord="", listed=True, last_seen=0):
        self.host, self.game_port = host, int(game_port)
        self.web_port = int(web_port) or self.game_port + L.WEB_PORT_OFFSET
        self.https_port = int(https_port) or self.game_port + L.HTTPS_PORT_OFFSET
        self.key = pin_key_of(host, self.game_port)
        self.name = name or self.address
        self.description, self.region, self.version = description, region, version
        self.online, self.max_players = int(online), int(max_players)
        self.fingerprint, self.frontend = fingerprint, frontend
        self.website, self.discord = website, discord
        self.listed, self.favourite_only, self.last_seen = listed, not listed, last_seen
        self.client = "x86"              # [1.2] x86 = the 32-bit client (also when the master / server does not say), x64

    @property
    def address(self):
        """What the login view's Server address field gets."""
        return self.host if self.game_port == L.GAME_PORT else "%s:%d" % (self.host, self.game_port)

    @property
    def full(self):
        return self.max_players > 0 and self.online >= self.max_players

    @classmethod
    def from_master(cls, d):
        """Validated entry from the master's JSON, or None (bad entries are skipped, never shown)."""
        if not isinstance(d, dict):
            return None
        host = clean(d.get("host"), 253).lower()
        if not host or not L._HOST_RE.match(host):
            return None
        game, web, https = _port(d.get("game_port")), _port(d.get("web_port")), _port(d.get("https_port"))
        fp = tlspin.normalize(clean(d.get("fingerprint"), 100))
        if not game or not https or not fp:
            return None
        mp = d.get("max_players")
        mp = mp if isinstance(mp, int) and not isinstance(mp, bool) and 0 < mp <= 10000 else 0
        on = d.get("online")
        on = on if isinstance(on, int) and not isinstance(on, bool) and on >= 0 else 0
        web_site = clean(d.get("website"), 200)
        disc = clean(d.get("discord"), 100)
        ls = d.get("last_seen")
        e = cls(host, game, web, https, name=clean(d.get("name"), 40) or host, description=clean(d.get("description"), 300),
                   region=clean(d.get("region"), 24), version=clean(d.get("version"), 48), online=min(on, mp or on),
                   max_players=mp, fingerprint=fp, frontend="down" if d.get("frontend") == "down" else "up",
                   website=web_site if _URL_RE.match(web_site) else "",
                   discord=disc if disc.startswith("https://") and _URL_RE.match(disc) else "",
                   listed=True, last_seen=ls if isinstance(ls, (int, float)) else 0)
        e.client = "x64" if d.get("client") == "x64" else "x86"      # [1.2] missing = the 32-bit client
        return e

    @classmethod
    def from_record(cls, f, pins):
        """A favourite / recently played server that is not on the master list right now (private, unlisted or offline)."""
        try:
            a = L.parse_address(f.get("address", ""))
        except (ValueError, AttributeError):
            return None
        fp = tlspin.normalize(f.get("fp", "")) or tlspin.normalize(pins.get(pin_key_of(a.host, a.game_port), ""))
        e = cls(a.host.lower(), a.game_port, _port(f.get("web_port")), _port(f.get("https_port")),
                name=clean(f.get("name"), 40) or a.host, fingerprint=fp, listed=False)
        e.online = -1                    # unknown until its status answers
        return e

    from_favourite = from_record

    def __repr__(self):
        return "ServerEntry(%s %r %d/%d)" % (self.key, self.name, self.online, self.max_players)


def pin_key_of(host, game_port):
    return "%s:%d" % (str(host).lower(), int(game_port))


def pin_key(address_text, game_port_override=0):
    """'host[:port]' -> 'host:gameport' (the per-server pin / favourite key), '' when the text is not an address."""
    try:
        a = L.parse_address(address_text, game_port_override)
    except ValueError:
        return ""
    return pin_key_of(a.host, a.game_port)


def group_fp(fp):
    """'0C6D5C97...' -> '2D9A 2419 922C ...' (readable when shown to the player)."""
    fp = tlspin.normalize(fp) or fp
    return " ".join(fp[i:i + 4] for i in range(0, len(fp), 4))


# =============================================================================================== master
def master_opener(url, pin):
    """https with the master's certificate pinned; with no pin, the normal CA + host name check (public certificate)."""
    if url.startswith("https://") and tlspin.normalize(pin):
        return tlspin.build_opener(pin)
    if url.startswith("https://"):
        return urllib.request.build_opener(urllib.request.HTTPSHandler(context=ssl.create_default_context()))
    return urllib.request.build_opener()           # plain http: tests / a LAN only (the default master is https)


def fetch_list(url, pin="", timeout=8.0):
    """GET <master>/api/servers -> [ServerEntry] sorted by players. Raises MasterError."""
    base = url if url.endswith("/") else url + "/"
    req = urllib.request.Request(base + "api/servers", headers={"User-Agent": USER_AGENT, "Accept": "application/json",
                                                                "Cache-Control": "no-cache"})
    try:
        with master_opener(base, pin).open(req, timeout=timeout) as r:
            raw = r.read(MAX_LIST_BYTES + 1)
    except urllib.error.HTTPError as ex:
        raise MasterError("The server list answered HTTP %d." % ex.code, "bad")
    except (urllib.error.URLError, OSError) as ex:
        reason = getattr(ex, "reason", ex)
        if type(reason).__name__ in ("PinError", "SSLCertVerificationError") or type(ex).__name__ == "PinError":
            raise MasterError("The server list's identity check failed: its certificate is not the one this launcher trusts "
                              "(%s). Nothing was sent. If the list moved, install the current launcher." % _short(reason), "tls")
        raise MasterError("Cannot reach the server list at %s (%s)." % (base.rstrip("/"), _short(reason)))
    if len(raw) > MAX_LIST_BYTES:
        raise MasterError("The server list answer is too large.", "bad")
    try:
        d = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, ValueError):
        raise MasterError("The server list did not answer with JSON.", "bad")
    if not isinstance(d, dict) or d.get("ok") is not True or not isinstance(d.get("servers"), list):
        raise MasterError("Unexpected answer from the server list.", "bad")
    out, seen = [], set()
    for item in d["servers"][:MAX_ENTRIES]:
        e = ServerEntry.from_master(item)
        if e is not None and e.key not in seen:
            seen.add(e.key)
            out.append(e)
    out.sort(key=lambda e: (-e.online, e.name.lower()))
    return out


def _short(reason):
    s = str(reason)
    if "10061" in s or "refused" in s.lower():
        return "connection refused"
    if "timed out" in s.lower():
        return "timed out"
    if "11001" in s or "getaddrinfo" in s:
        return "unknown host"
    return s[:80]


# =============================================================================================== ping / details
def ping(host, port, timeout=2.0):
    """TCP connect time in ms to host:port (the server's HTTPS port), None when it does not answer."""
    t = time.perf_counter()
    try:
        with socket.create_connection((host, int(port)), timeout=timeout):
            return max(1, int(round((time.perf_counter() - t) * 1000)))
    except OSError:
        return None


def ping_all(entries, timeout=2.0, workers=16):
    """{key: ms or None} for every entry, measured in parallel."""
    out = {}
    if not entries:
        return out
    with concurrent.futures.ThreadPoolExecutor(max_workers=min(workers, len(entries))) as ex:
        futs = {ex.submit(ping, e.host, e.https_port, timeout): e.key for e in entries}
        for f in concurrent.futures.as_completed(futs):
            out[futs[f]] = f.result()
    return out


def entry_api(entry, timeout=6.0):
    """ApiClient for the server's own gate: HTTPS, certificate pinned to the listed fingerprint (or, for a favourite without
    one, the launcher's trust-on-first-use file)."""
    base = "https://%s:%d/" % (entry.host, entry.https_port)
    op = tlspin.build_opener(entry.fingerprint) if entry.fingerprint else tlspin.build_opener("", L.known_servers_file())
    return ApiClient(base, timeout=timeout, opener=op)


def fetch_details(entry, timeout=6.0):
    """{'status': {...} or None, 'news': [...], 'error': ''} from the server itself (never raises)."""
    api = entry_api(entry, timeout)
    out = {"status": None, "news": [], "error": ""}
    try:
        out["status"] = api.status()
    except ApiError as ex:
        out["error"] = str(ex)
        return out
    try:
        out["news"] = api.news()[:3]
    except ApiError:
        pass
    return out


# =============================================================================================== filtering
def filter_entries(entries, search="", view="all", hide_full=False, hide_offline=False, same_version=False,
                   installed_version="", favourites=(), recent=(), pings=None):
    """The rows to show. pings: {key: ms | None (no answer)}; a key missing = not measured yet (never hidden as offline)."""
    q = (search or "").strip().lower()
    fav = set(favourites)
    rec = set(recent)
    pings = pings or {}
    known_version = installed_version and installed_version != "unpatched"
    out = []
    for e in entries:
        if view == "fav" and e.key not in fav:
            continue
        if view == "recent" and e.key not in rec:
            continue
        if q and q not in " ".join((e.name, e.region, e.description, e.host, e.version)).lower():
            continue
        if hide_full and e.full:
            continue
        if hide_offline and (e.frontend == "down" or (e.key in pings and pings[e.key] is None)):
            continue
        if same_version and known_version and e.version and e.version != installed_version:
            continue
        out.append(e)
    return out


# =============================================================================================== settings
def favourite_keys(s):
    return [f.get("key") for f in s.get("browser_favourites") or [] if isinstance(f, dict)]


def recent_keys(s):
    return [f.get("key") for f in s.get("browser_recent") or [] if isinstance(f, dict)]


def recent_record(s, key):
    for r in s.get("browser_recent") or []:
        if isinstance(r, dict) and r.get("key") == key:
            return r
    return None


def ago(t, now=None):
    """'just now' / '5 min ago' / '2 h ago' / '3 days ago'."""
    d = max(0, int((now or time.time()) - (t or 0)))
    if not t:
        return "never"
    if d < 60:
        return "just now"
    if d < 3600:
        return "%d min ago" % (d // 60)
    if d < 86400:
        return "%d h ago" % (d // 3600)
    return "%d day%s ago" % (d // 86400, "" if d // 86400 == 1 else "s")


def mark_played(s, address_text, game_port_override=0, account="", name=""):
    """Recently played: called when the game starts on a server (the login view's address + the account used)."""
    k = pin_key(address_text, game_port_override)
    if not k:
        return None
    old = recent_record(s, k) or {}
    a = L.parse_address(address_text, game_port_override)
    rec = dict(old)
    rec.update({"key": k, "address": old.get("address") or (a.host if a.game_port == L.GAME_PORT else "%s:%d" % (a.host, a.game_port)),
                "name": clean(name, 40) or old.get("name") or a.host, "fp": tlspin.normalize((s.get("server_pins") or {}).get(k, "")) or old.get("fp", ""),
                "time": int(time.time()), "account": clean(account, 16)})
    for k2, sk in (("web_port", "web_port_override"), ("https_port", "https_port_override")):
        if int(s.get(sk) or 0):
            rec[k2] = int(s[sk])
        else:
            rec.pop(k2, None)
    s["browser_recent"] = ([rec] + [r for r in (s.get("browser_recent") or []) if isinstance(r, dict) and r.get("key") != k])[:MAX_RECENT]
    return rec


def _record(e):
    rec = {"key": e.key, "address": e.address, "name": e.name, "fp": e.fingerprint}
    if e.web_port != e.game_port + L.WEB_PORT_OFFSET:
        rec["web_port"] = e.web_port
    if e.https_port != e.game_port + L.HTTPS_PORT_OFFSET:
        rec["https_port"] = e.https_port
    return rec


def toggle_favourite(s, e):
    """Adds or removes e; returns True when it is a favourite now."""
    favs = [f for f in (s.get("browser_favourites") or []) if isinstance(f, dict)]
    if any(f.get("key") == e.key for f in favs):
        s["browser_favourites"] = [f for f in favs if f.get("key") != e.key]
        return False
    s["browser_favourites"] = favs + [_record(e)]
    return True


def add_favourite_address(s, text, name=""):
    """'host[:port]' typed by the player -> favourite (raises ValueError with a user message). Returns the ServerEntry."""
    a = L.parse_address(text)
    e = ServerEntry(a.host.lower(), a.game_port, name=clean(name, 40) or a.host,
                    fingerprint=tlspin.normalize((s.get("server_pins") or {}).get(pin_key_of(a.host, a.game_port), "")), listed=False)
    if e.key not in favourite_keys(s):
        s["browser_favourites"] = [f for f in (s.get("browser_favourites") or []) if isinstance(f, dict)] + [_record(e)]
    return e


def add_recent_address(s, text, name=""):
    """[1.1.9] ADD SERVER: 'host[:port]' typed by the player -> the top of Recent (star it into Favorites). Raises ValueError
    with a user message. Returns the ServerEntry."""
    a = L.parse_address(text)
    e = ServerEntry(a.host.lower(), a.game_port, name=clean(name, 40) or a.host,
                    fingerprint=tlspin.normalize((s.get("server_pins") or {}).get(pin_key_of(a.host, a.game_port), "")), listed=False)
    old = recent_record(s, e.key) or {}
    rec = dict(old, **_record(e))
    rec.setdefault("time", 0)                     # added, never played yet
    s["browser_recent"] = ([rec] + [r for r in (s.get("browser_recent") or []) if isinstance(r, dict) and r.get("key") != e.key])[:MAX_RECENT]
    return e


def known_pin(s, e):
    return tlspin.normalize((s.get("server_pins") or {}).get(e.key, ""))


def apply_connect(s, e):
    """What CONNECT does to the settings (the window then shows them): the address, port overrides matching the server, its
    certificate pin (per server) and the recent list."""
    s["server_address"] = e.address
    s["game_port_override"] = 0
    s["web_port_override"] = e.web_port if e.web_port != e.game_port + L.WEB_PORT_OFFSET else 0
    s["https_port_override"] = e.https_port if e.https_port != e.game_port + L.HTTPS_PORT_OFFSET else 0
    pins = dict(s.get("server_pins") or {})
    fp = e.fingerprint or tlspin.normalize(pins.get(e.key, ""))
    if fp:
        pins[e.key] = fp
    s["server_pins"] = pins
    s["tls_pin"] = fp
    return s


def seed_pin(s):
    """The pin a settings file already has (player package / Advanced) belongs to its current address."""
    k = pin_key(s.get("server_address", ""), s.get("game_port_override", 0))
    pin = tlspin.normalize(s.get("tls_pin", ""))
    if k and pin and k not in (s.get("server_pins") or {}):
        pins = dict(s.get("server_pins") or {})
        pins[k] = pin
        s["server_pins"] = pins
    return k
