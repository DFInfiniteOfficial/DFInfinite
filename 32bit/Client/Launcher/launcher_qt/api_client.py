r"""Darkfall Infinite account / status API client (JSON over HTTP on the web gate, default http://<server>:21080/).

Contract (Source\launcher_qt\README.md "API"; Source\launcher_qt\mock_server.py implements it for the tests):
  GET  /api/status            -> {"ok":true,"name":"Darkfall Infinite","version":"...","online":N,"motd":"..."}
  GET  /api/news              -> {"ok":true,"items":[{"date":"2026-10-21","title":"...","body":"..."}]}
  POST /api/account/register  {"username","password","email"} -> {"ok":true} | {"ok":false,"error":"..."}
  POST /api/account/login     {"username","password"} -> {"ok":true,"account":"...","characters":[{"id":50000,"name":"..."}],
                              "maxCharacters":4,"canCreate":true}   (the last two since 2026-10-23; launcher 1.1.3)
                                                       | {"ok":false,"error":"..."}
Standard library only. Every call raises ApiError with a message fit for the user; .kind tells the UI what happened:
  offline   - could not connect / timed out (server or web gate down, wrong address, firewall)
  rejected  - the server answered {"ok":false,"error":...} (wrong password, name taken, ...)
  bad       - the server answered something that is not the contract (old web gate without the API, proxy page, ...)
"""
import json
import socket
import urllib.error
import urllib.request

USER_AGENT = "DarkfallInfiniteLauncher/1.0"


MAX_API_BYTES = 4 * 1024 * 1024        # no account-API answer is anywhere near this


class ApiError(Exception):
    def __init__(self, message, kind="bad", status=None):
        super().__init__(message)
        self.kind, self.status = kind, status


class ApiClient:
    def __init__(self, base_url, timeout=8.0, opener=None):
        """opener: a urllib opener (launch_logic.ServerAddress.opener() = https with the pinned server certificate)."""
        self.base = base_url if base_url.endswith("/") else base_url + "/"
        self.timeout = timeout
        self.opener = opener

    def _request(self, path, body=None):
        url = self.base + path.lstrip("/")
        data = None
        headers = {"User-Agent": USER_AGENT, "Accept": "application/json", "Cache-Control": "no-cache"}
        if body is not None:
            data = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"
        req = urllib.request.Request(url, data=data, headers=headers, method="POST" if body is not None else "GET")
        status = None
        try:
            with (self.opener.open if self.opener else urllib.request.urlopen)(req, timeout=self.timeout) as r:
                status, raw = r.status, r.read(MAX_API_BYTES + 1)   # [improvement 2] capped
                if len(raw) > MAX_API_BYTES:
                    raise ApiError("the server answered with more data than expected", "bad")
        except urllib.error.HTTPError as ex:      # 4xx/5xx may still carry {"ok":false,"error":...}
            status = ex.code
            try:
                raw = ex.read()
            except OSError:
                raw = b""
            if not raw:
                raise ApiError(self._http_text(ex.code, path), "bad", ex.code)
        except (urllib.error.URLError, socket.timeout, ConnectionError, TimeoutError, OSError) as ex:
            reason = getattr(ex, "reason", ex)
            if type(reason).__name__ in ("PinError", "IdentityChanged") or type(ex).__name__ in ("PinError", "IdentityChanged"):
                e = ApiError("Not sent - this server's identity changed since you last played.", "tls")   # [1.1.8] identity.py
                e.identity = reason if type(reason).__name__ == "IdentityChanged" else None
                raise e
            raise ApiError("Cannot reach the server at %s (%s)." % (self.base.rstrip("/"), _short(reason)), "offline")
        try:
            obj = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, ValueError):
            raise ApiError(self._http_text(status, path) if status and status >= 400 else
                           "The server at %s answered, but not with the launcher API (is the web gate up to date?)."
                           % self.base.rstrip("/"), "bad", status)
        if not isinstance(obj, dict) or "ok" not in obj:
            raise ApiError("Unexpected answer from the server (%s)." % path, "bad", status)
        if not obj.get("ok"):
            raise ApiError(str(obj.get("error") or "The server refused the request."), "rejected", status)
        return obj

    @staticmethod
    def _http_text(code, path):
        if code == 404:
            return "The server does not offer %s yet (HTTP 404) - is the account API installed?" % path
        return "The server answered HTTP %s for %s." % (code, path)

    # ------------------------------------------------------------------ calls
    def status(self):
        o = self._request("api/status")
        return {"name": str(o.get("name") or "Darkfall Infinite"), "version": str(o.get("version") or ""),
                "online": _int(o.get("online")), "motd": str(o.get("motd") or ""),
                "frontend": str(o.get("frontend") or "up"),     # the real gate adds up|down for the game Frontend
                "client": o.get("client") if isinstance(o.get("client"), dict) else None,   # [1.1.7] the client it needs
                "mode": str(o.get("mode") or "")[:24]}                                         # [1.1.9] MMO / Arena / ...

    def news(self):
        o = self._request("api/news")
        items = o.get("items") or []
        out = []
        for it in items if isinstance(items, list) else []:
            if isinstance(it, dict):
                out.append({"date": str(it.get("date") or ""), "title": str(it.get("title") or ""),
                            "body": str(it.get("body") or "")})
        return out

    def register(self, username, password, email=""):
        self._request("api/account/register", {"username": username, "password": password, "email": email or ""})
        return True

    def login(self, username, password):
        o = self._request("api/account/login", {"username": username, "password": password})
        chars = []
        for c in o.get("characters") or []:
            if isinstance(c, dict) and _int(c.get("id")) > 0:
                chars.append({"id": _int(c.get("id")), "name": str(c.get("name") or "Character %s" % c.get("id"))})
        # [1.1.3] multi-character accounts: the server's per-account limit (0 = none) and whether one more may be created;
        # servers before 2026-10-23 send neither (then: no limit known, creation offered as before)
        mx = _int(o.get("maxCharacters"))
        can = o.get("canCreate")
        can = (mx <= 0 or len(chars) < mx) if not isinstance(can, bool) else can
        return {"account": str(o.get("account") or username), "characters": chars, "max_characters": mx, "can_create": can}


def _int(v):
    try:
        return int(v)
    except (TypeError, ValueError):
        return 0


def _short(reason):
    s = str(reason)
    if "10061" in s or "refused" in s.lower():
        return "connection refused"
    if "timed out" in s.lower():
        return "timed out"
    if "11001" in s or "getaddrinfo" in s:
        return "unknown host"
    return s[:80]
