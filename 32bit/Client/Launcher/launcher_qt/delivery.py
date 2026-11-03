r"""Darkfall Infinite launcher - DELIVERY: install the game, sync it per server (GUI-free; tests: test_delivery.py).

[1.1.8, Source/notes/server_identity.md] EVERY SERVER SIGNS ITS OWN FILES, the launcher trusts each server on first use:
its web gate signs the content manifest (content/manifest.sig.json, the server's own key, made on its first start), which
names the exact base manifest (SHA-256) it runs. The first sync of a server remembers its key silently (identity.py, one
record per server together with its HTTPS certificate); later updates must carry that key's signature, a different key or
certificate stops with ONE plain warning (Continue stores the new one). Servers may ship code too (no data-only rule); every
file is still checked by SHA-256. An older web gate without signing: the base must carry the official signature (as 1.1.7).

The LIBRARY (setting "library_dir", default %LOCALAPPDATA%\DarkfallInfinite\Library) holds
  store\ab\<sha256>        every file ONCE, named by its SHA-256 (content-addressed), read-only
  servers\<host_port>\game\  one PLAY FOLDER per server: the full game tree assembled from the store with HARD LINKS
                           (a copy where links are impossible: FAT/exFAT, another drive, NTFS's 1024-link limit)
  servers\<host_port>\state.json   what that play folder holds (path -> sha256), its base + content versions
  bases\<sha256>.json      base manifests seen (by the SHA-256 of their bytes, cached)
  official.json            the official base installed on first run (its files are kept even before any server is played)
So ten servers on the same base cost the disk space of one; a server's own data costs only what differs.

SYNC (mandatory before every launch; sync_server):
  1. base  = the server's own /patch/manifest.json (falls back to the official source when the server has no patch root);
             every base file is checked by its SHA-256. [1.1.8] no signature needed.
  2. overlay = the server's /content/manifest.json (dfi_content.check_overlay_manifest: [1.1.8] any file type and folder, only
             path safety - no '..', absolute paths, device names, case duplicates - and the size limits).
  3. download what the store lacks (base files from the official source, then the server's /patch/files as a mirror - safe,
     the hash decides; overlay files from the server's /content/files), verify size + SHA-256 before a file enters the store.
  4. assemble the play folder: link what changed, remove what is no longer listed, render client.xml and the client config
     (BrowserUrlBase = this server) as normal files. Never writes through a junction / symbolic link (safe_target).
  5. garbage-collect store files no play folder and no kept base references (gc).
VERSION MATCHING [1.1.7, Source/notes/delivery_v2.md]: a server's /api/status says which official client it needs ("client":
  {"protocol":1048,"delivery":2,"base":"1048p-...","base_sha256":..}); compare_client() checks it BEFORE LOGIN: another game
  protocol = refused (nothing is sent), another base = "this server needs client X, you have Y - updating..." (library: the
  sync takes that server's base; an install-folder player gets the server's own play folder). Old servers: unchanged.
PER-SERVER FILE LISTS [1.1.7]: a server's /content/manifest.json may carry "base_files" ({"mode":"exclude"|"include",
  "paths":[...]}): its play folder then gets only those official files below data/dev/dfdata/ (code, jre, the New UI, xml-files
  always). Every file is still checked against the base manifest and shared through the store. A game that closes right after
  starting from such a folder switches that server to the whole base (full_files_servers).
SELF-UPDATE: <official>/launcher/manifest.json + .sig.json (kind "launcher", signed with the OFFICIAL key built into the
launcher = the launcher's own identity) -> versions\<version>\ next to the launcher, every file hash-checked; the next start
hands over to the newest verified version (pick_newer_launcher).
"""
import concurrent.futures
import hashlib
import http.client
import json
import os
import re
import shutil
import stat
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

import launch_logic as L
import tlspin
import identity
import dfi_content as DC
import patchlib as PL
import dfi_packs as PK
import official_host

core = L.core

OFFICIAL_URL = official_host.url(21443, "/patch/")          # the official VPS web gate (/patch/ = the published, signed base)
OFFICIAL_PIN = "612D2688C6ADADC1E0E289A0FD7387696CC52FA1E6683055B2FAC8BBF89571B6"
USER_AGENT = "DarkfallInfiniteLauncher/1.2.1"
CLIENT_PROTOCOL = 1048          # [1.1.7] the game protocol of the official client this launcher plays
DELIVERY_LEVEL = 2              # [1.1.7] delivery rules this launcher knows (2 = version matching + per-server file lists)
MAX_MANIFEST = 256 * 1024 * 1024
CLIENT_XML = "Build/All/Bin/client.xml"
CLIENT_XML_T = CLIENT_XML + ".template"
CLIENT_CFG = "data/dev/dfdata/xml-files/config/configuration_client_dfhost.xml"
CLIENT_CFG_T = CLIENT_CFG + ".template"

DELIVERY_DEFAULTS = {
    "delivery_mode": "auto",       # auto (see mode()) | library | install
    "library_dir": "",             # "" = %LOCALAPPDATA%\DarkfallInfinite\Library
    "official_url": OFFICIAL_URL,
    "official_pin": OFFICIAL_PIN,
    "launcher_updates": True,
    "full_game_files": False,      # [1.1.7] True = ignore servers' file lists (always the whole official base)
    "full_files_servers": [],      # [1.1.7] servers whose file list made the game close at start: whole base for them
}
for _k, _v in DELIVERY_DEFAULTS.items():
    core.DEFAULT_SETTINGS.setdefault(_k, _v)


class SyncError(Exception):
    def __init__(self, message, kind="error"):
        super().__init__(message)
        self.kind = kind            # error | refused (safety rule) | offline | cancelled


def mode(s):
    """library | install. "auto" = library only for the small launcher download (a frozen exe with no game install
    near it and none configured); the owner's tree, old player packages and any configured install keep the install folder."""
    m = s.get("delivery_mode") or "auto"
    if m in ("auto", "install"):
        # [1.1.5] a player launcher (frozen) with no real install (none set, or one inside the launcher's own folders) is a
        # library player even with "Install folder" chosen: the install-folder patcher only ever patches a real install
        # (Lee 2026-10-23: install_dir "" + "install" made UPDATE patch the whole game into versions\<v>\)
        if L.FROZEN and not L.usable_install(s.get("install_dir", "")) and not L.find_install_near(L.exe_dir()):
            return "library"
        return "install"
    return m


def library_dir(s):
    d = s.get("library_dir")
    if d:
        return d
    base = os.environ.get("LOCALAPPDATA") or os.path.join(os.path.expanduser("~"), "AppData", "Local")
    return os.path.join(base, "DarkfallInfinite", "Library")


def server_id(key):
    return re.sub(r"[^a-z0-9._-]", "_", key.lower().replace(":", "_"))[:100]


# =============================================================================================== HTTP
DOWNLOAD_WORKERS = 8            # parallel downloads (measured 2026-10-22, see docs/DELIVERY.md "Download speed")
BUSY_RETRIES = 24               # a gate at its download limit answers 503 + Retry-After: wait (max 5 s each) this many times


class Source:
    """One HTTP(S) base URL (official patch root, a server's gate). [1.1.1] Persistent connections: every worker thread keeps
    ONE HTTP/1.1 keep-alive connection per source (no TLS handshake per file). A new connection is pinned exactly as before
    (tlspin.PinnedHTTPSConnection: the certificate fingerprint is checked right after the handshake, before any request byte);
    a reused connection is the same, already checked socket. A connection that broke is dropped and the request retried on a
    fresh one (a keep-alive connection the server closed while idle)."""

    def __init__(self, base, opener, name, checker=None):
        self.base = base if base.endswith("/") else base + "/"
        self.opener = opener            # kept for callers that still want urllib
        self.name = name
        self.checker = checker
        u = urllib.parse.urlsplit(self.base)
        self.scheme, self.host, self.port, self.prefix = u.scheme, u.hostname, u.port, u.path or "/"
        self._local = threading.local()
        self._all = []
        self._all_lock = threading.Lock()
        self.connections = 0            # connections opened (tests / measurements)
        self.requests = 0

    # ---------------------------------------------------------------- connections
    def _new_conn(self, timeout):
        if self.scheme == "https":
            if self.checker is not None:
                c = tlspin.PinnedHTTPSConnection(self.host, self.port, timeout=timeout, context=tlspin.client_context())
                c.checker = self.checker
            else:
                import ssl
                c = http.client.HTTPSConnection(self.host, self.port, timeout=timeout, context=ssl.create_default_context())
        else:
            c = http.client.HTTPConnection(self.host, self.port, timeout=timeout)
        with self._all_lock:
            self._all.append(c)
            self.connections += 1
        return c

    def _drop(self):
        c = getattr(self._local, "c", None)
        self._local.c = None
        if c is not None:
            try:
                c.close()
            except Exception:  # noqa: BLE001
                pass

    def close(self):
        """Close every pooled connection (all threads)."""
        with self._all_lock:
            conns, self._all = self._all, []
        for c in conns:
            try:
                c.close()
            except Exception:  # noqa: BLE001
                pass
        self._local = threading.local()

    def _request(self, path, timeout, headers=None):
        """GET path on this thread's connection. Returns the http.client response (a 503 only after BUSY_RETRIES); the
        caller reads it to the end (or calls _drop) before this thread's next request."""
        hdr = {"User-Agent": USER_AGENT, "Cache-Control": "no-cache", "Accept-Encoding": "identity"}
        hdr.update(headers or {})
        url = self.prefix + urllib.parse.quote(path, safe="/")
        busy = broken = 0
        while True:
            c = getattr(self._local, "c", None)
            reused = c is not None and c.sock is not None
            if c is None:
                c = self._local.c = self._new_conn(timeout)
            try:
                if c.sock is not None:
                    c.sock.settimeout(timeout)
                c.request("GET", url, headers=hdr)
                r = c.getresponse()
            except identity.IdentityChanged as ex:
                self._drop()
                e = SyncError("%s: this server's identity changed since you last played (%s)" % (self.name, ex.what), "identity")
                e.identity = ex
                raise e
            except tlspin.PinError as ex:
                self._drop()
                raise SyncError("%s: identity check failed (%s)" % (self.name, ex), "refused")
            except (http.client.HTTPException, OSError) as ex:
                self._drop()
                broken += 1
                if reused and broken == 1:
                    continue                     # the server closed an idle keep-alive connection: once more, fresh
                if broken <= 3:
                    time.sleep(0.5 * broken)
                    continue
                raise SyncError("cannot reach %s (%s)" % (self.name, getattr(ex, "reason", ex)), "offline")
            self.requests += 1
            if r.status == 503 and busy < BUSY_RETRIES:
                busy += 1
                try:
                    wait = float(r.getheader("Retry-After") or 2)
                except ValueError:
                    wait = 2.0
                self._finish(r)
                time.sleep(max(0.2, min(wait, 5.0)))
                continue
            return r

    def _finish(self, r, limit=1 << 20):
        """Drain a response we do not need, so the connection can be reused; drop the connection when that is not cheap."""
        try:
            if r.length is not None and r.length <= limit:
                r.read()
            elif not r.isclosed():
                self._drop()
                return
        except (http.client.HTTPException, OSError):
            self._drop()
            return
        if r.will_close:
            self._drop()

    # ---------------------------------------------------------------- requests
    def get(self, path, limit=MAX_MANIFEST, missing_ok=False, timeout=30):
        """Bytes, or None when missing_ok and the server says 404."""
        r = self._request(path, timeout)
        if r.status == 404 and missing_ok:
            self._finish(r)
            return None
        if r.status != 200:
            self._finish(r)
            raise SyncError("%s answered HTTP %d for %s" % (self.name, r.status, path), "offline")
        if r.length is not None and r.length > limit:
            self._drop()
            raise SyncError("%s: %s is too large" % (self.name, path))
        try:
            data = r.read(limit + 1)
        except (http.client.HTTPException, OSError) as ex:
            self._drop()
            raise SyncError("cannot reach %s (%s)" % (self.name, ex), "offline")
        if len(data) > limit:
            self._drop()
            raise SyncError("%s: %s is too large" % (self.name, path))
        if r.will_close or not r.isclosed():
            self._drop()
        return data

    def stream_to(self, path, fh, h, size, progress, cancel):
        """Download path into fh (hashing into h); at most size bytes. Returns bytes written."""
        r = self._request(path, 60)
        if r.status != 200:
            self._finish(r)
            raise SyncError("%s answered HTTP %d for %s" % (self.name, r.status, path), "offline")
        n = 0
        clean = False
        try:
            if r.length is not None and r.length > size:
                raise SyncError("%s sent more bytes than listed for %s" % (self.name, path), "refused")
            while True:
                if cancel is not None and cancel.is_set():
                    raise SyncError("cancelled", "cancelled")
                buf = r.read1(min(1 << 20, size - n + 1))      # whatever arrived: smooth progress
                if not buf:
                    break
                n += len(buf)
                if n > size:
                    raise SyncError("%s sent more bytes than listed for %s" % (self.name, path), "refused")
                fh.write(buf)
                h.update(buf)
                progress(len(buf))
            if r.length == 0 and not r.isclosed():
                r.read()                                         # read1 does not mark the response done; read() does
            clean = r.isclosed() and not r.will_close
        except (http.client.HTTPException, OSError) as ex:
            raise SyncError("%s: download of %s broke off (%s)" % (self.name, path, ex), "offline")
        finally:
            if not clean:
                self._drop()
        return n

    def open_range(self, path, start, end, timeout=60):
        """(response, offset of its first byte) for bytes start..end (inclusive) of path. A server that ignores Range answers
        200: the stream then starts at 0 and the caller skips. None when the server does not have the file (404/410/416)."""
        r = self._request(path, timeout, {"Range": "bytes=%d-%d" % (start, end)})
        if r.status == 206:
            m = re.match(r"bytes (\d+)-(\d+)/", r.getheader("Content-Range") or "")
            if not m or int(m.group(1)) != start:
                self._drop()
                raise SyncError("%s answered a wrong range for %s" % (self.name, path), "offline")
            return r, start
        if r.status == 200:
            return r, 0
        self._finish(r)
        if r.status in (404, 410, 416):
            return None
        raise SyncError("%s answered HTTP %d for %s" % (self.name, r.status, path), "offline")

    def release(self, r):
        """After open_range: keep the connection when the response was read to its end, else drop it."""
        if not r.isclosed() or r.will_close:
            self._drop()


def reachable(src):
    """Whether src answers at all (one quick request) - an unreachable official source is skipped as a download mirror."""
    try:
        src.get("manifest.sig.json", 1 << 20, missing_ok=True, timeout=6)
        return True
    except SyncError:
        return False


def official_source(s):
    url = s.get("official_url") or OFFICIAL_URL
    pin = s.get("official_pin", OFFICIAL_PIN)
    if url.startswith("https://") and tlspin.normalize(pin):
        chk = tlspin.Checker(pin)
        return Source(url, tlspin.build_opener(checker=chk), "the official download server", checker=chk)
    return Source(url, urllib.request.build_opener(), "the official download server")


def server_source(addr, sub=""):
    """The server's web gate over HTTPS (its certificate pinned); sub="patch/" = its patch root (the base it runs)."""
    base = addr.api_base + sub
    if base.startswith("https://"):
        chk = identity.checker_for(addr)           # [1.1.8] the server's identity record (trust on first use)
        return Source(base, tlspin.build_opener(checker=chk), "the server %s" % addr.host, checker=chk)
    return Source(base, addr.opener(), "the server %s" % addr.host)


# =============================================================================================== the store
def _readonly(path):
    try:
        os.chmod(path, stat.S_IREAD)
    except OSError:
        pass


def _writable(path):
    try:
        os.chmod(path, stat.S_IREAD | stat.S_IWRITE)
    except OSError:
        pass


def _is_link(p):
    return os.path.islink(p) or bool(getattr(os.path, "isjunction", lambda _p: False)(p))


class Library:
    def __init__(self, root):
        self.root = os.path.abspath(root)
        self.store = os.path.join(self.root, "store")
        self.tmp = os.path.join(self.root, "tmp")
        self.lock = threading.Lock()
        self.base_packs = {}            # base sha -> the signed manifest's "packs" entry (fetch_base)
        for d in (self.store, self.tmp, os.path.join(self.root, "servers"), os.path.join(self.root, "bases")):
            os.makedirs(d, exist_ok=True)
        if _is_link(self.root) or _is_link(self.store):
            raise SyncError("the library folder must not be a link or junction: %s" % self.root, "refused")

    def obj(self, sha):
        return os.path.join(self.store, sha[:2], sha)

    def has(self, sha, size):
        try:
            st = os.stat(self.obj(sha))
            return st.st_size == size
        except OSError:
            return False

    def put_file(self, tmp, sha):
        """Move a verified temp file into the store (read-only)."""
        dst = self.obj(sha)
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        if os.path.exists(dst):
            os.remove(tmp)
            return dst
        os.replace(tmp, dst)
        _readonly(dst)
        return dst

    def put_bytes(self, data):
        sha = hashlib.sha256(data).hexdigest()
        if not self.has(sha, len(data)):
            tmp = os.path.join(self.tmp, "%s.%d.part" % (sha, threading.get_ident()))
            with open(tmp, "wb") as f:
                f.write(data)
            self.put_file(tmp, sha)
        return sha

    def read(self, sha):
        with open(self.obj(sha), "rb") as f:
            return f.read()

    def fetch(self, sha, size, sources, rel, progress, cancel, check=None):
        """Download one object from the first source that has it; verify size + SHA-256 (+ check(bytes) for overlay
        files) before it enters the store."""
        last = None
        for src, path in sources:
            tmp = os.path.join(self.tmp, "%s.%d.part" % (sha, threading.get_ident()))
            got = [0]

            def prog(n):
                got[0] += n
                progress(n)
            try:
                h = hashlib.sha256()
                with open(tmp, "wb") as f:
                    n = src.stream_to(path, f, h, size, prog, cancel)
                if n != size or h.hexdigest() != sha:
                    raise SyncError("%s sent a file that does not match its listed SHA-256: %s" % (src.name, rel), "refused")
                if check is not None:
                    with open(tmp, "rb") as f:
                        why = check(f.read())
                    if why:
                        raise SyncError("refused %s from %s: %s" % (rel, src.name, why), "refused")
                return self.put_file(tmp, sha)
            except (SyncError, urllib.error.URLError, OSError) as ex:
                progress(-got[0])                  # roll the progress back for a retry from the next source
                try:
                    os.remove(tmp)
                except OSError:
                    pass
                if isinstance(ex, SyncError) and (ex.kind == "cancelled" or (ex.kind == "refused" and check is not None)):
                    raise                          # cancelled, or a server's own file broke the rules: no retry elsewhere
                last = ex if isinstance(ex, SyncError) else SyncError("%s: %s" % (src.name, getattr(ex, "reason", ex)), "offline")
        raise SyncError("could not download %s (%s)" % (rel, last), last.kind if last else "offline")

    # ---------------------------------------------------------------- linking
    def place(self, sha, target, old_sha=None):
        """target <- store object (hard link, else copy). Returns 'link' or 'copy'.
        old_sha = the store object the file there held before: removing a hard link makes the shared inode writable
        (remove_file), so it is write-protected again afterwards [L2-12]."""
        src = self.obj(sha)
        if os.path.lexists(target):
            remove_file(target)
            if old_sha and old_sha != sha and os.path.exists(self.obj(old_sha)):
                _readonly(self.obj(old_sha))
        os.makedirs(os.path.dirname(target), exist_ok=True)
        try:
            os.link(src, target)
            return "link"
        except OSError:
            shutil.copyfile(src, target)
            return "copy"

    def gc(self, keep):
        """Delete store objects not in keep (set of sha256). Returns (files, bytes)."""
        n = b = 0
        for d in os.listdir(self.store):
            dp = os.path.join(self.store, d)
            if not os.path.isdir(dp):
                continue
            for f in os.listdir(dp):
                if f not in keep:
                    p = os.path.join(dp, f)
                    try:
                        b += os.path.getsize(p)
                        _writable(p)
                        os.remove(p)
                        n += 1
                    except OSError:
                        pass
        for f in os.listdir(self.tmp):
            try:
                os.remove(os.path.join(self.tmp, f))
            except OSError:
                pass
        return n, b

    def referenced(self):
        """Every sha256 a play folder or a kept base needs."""
        keep = set()
        sdir = os.path.join(self.root, "servers")
        for sid in os.listdir(sdir):
            # [1.2] state64.json = the server's 64-bit play folder (client64.py), kept like the 32-bit one
            for name in ("state.json", "state64.json"):
                st = load_json(os.path.join(sdir, sid, name)) or {}
                keep.update((st.get("files") or {}).values())
        off = load_json(os.path.join(self.root, "official.json")) or {}
        if off.get("base_sha"):
            m = load_json(os.path.join(self.root, "bases", off["base_sha"] + ".json"))
            if m:
                keep.update(e["sha256"] for e in m.get("files", {}).values())
        return keep


def remove_file(p):
    """Remove a play-folder file that may be a hard link to a read-only store object. Clearing read-only on one link clears
    it on the shared file, so callers put it back on the store object afterwards (sync_server does)."""
    if not os.path.lexists(p):
        return
    _writable(p)
    os.remove(p)


def load_json(path):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return None


def save_json(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, indent=1, sort_keys=True)
    os.replace(tmp, path)


def safe_target(root, rel, checked):
    """root/rel for writing, never through a junction / symbolic link and never outside root."""
    why = DC.path_problem(rel)
    if why:
        raise SyncError("unsafe path %s: %s" % (rel, why), "refused")
    parts = rel.split("/")
    cur = root
    for part in parts[:-1]:
        cur = os.path.join(cur, part)
        if cur in checked:
            continue
        if _is_link(cur):
            raise SyncError("refusing to write through a link / junction: %s" % cur, "refused")
        checked.add(cur)
    t = os.path.join(root, *parts)
    if _is_link(t):
        raise SyncError("refusing to replace a link / junction: %s" % t, "refused")
    if os.path.commonpath([os.path.abspath(t), os.path.abspath(root)]) != os.path.abspath(root):
        raise SyncError("path leaves the play folder: %s" % rel, "refused")
    return t


# =============================================================================================== manifests
def fetch_base(lib, src, name="manifest", expect_sha=None):
    """(base sha, {path: entry}, version) from src's patch root; None when src has no patch root.
    expect_sha: [1.1.8] the SHA-256 the server's SIGNED content manifest names - the base is exactly those bytes (no separate
    signature). Else the manifest must carry the OFFICIAL signature (the official source; an older web gate's server).
    [1.1.7] name="history/manifest_<version>" = an older official release (the official source keeps every one)."""
    if expect_sha:
        cached = os.path.join(lib.root, "bases", expect_sha + ".json")
        raw = None
        try:
            with open(cached, "rb") as f:
                raw = f.read()
        except OSError:
            pass
        if raw is None or hashlib.sha256(raw).hexdigest() != expect_sha:
            raw = src.get(name + ".json", MAX_MANIFEST, missing_ok=True)
            if raw is None:
                return None
            if hashlib.sha256(raw).hexdigest() != expect_sha:
                raise SyncError("%s is updating its game files right now - press PLAY again in a moment" % src.name, "offline")
        m = DC.parse_json_bytes(raw, "the base manifest")
        try:
            files = DC.check_base_manifest(m)
        except DC.Refused as ex:
            raise SyncError("the game file list of %s is not usable: %s" % (src.name, ex), "refused")
        lib.base_packs[expect_sha] = m.get("packs")
        if not os.path.isfile(cached):
            with open(cached, "wb") as f:
                f.write(raw)
        return expect_sha, files, str(m.get("version", ""))
    sig_raw = src.get(name + ".sig.json", 1 << 20, missing_ok=True)
    if sig_raw is None:
        return None
    sig = DC.parse_json_bytes(sig_raw, "the official signature")
    cached = os.path.join(lib.root, "bases", "%s.json" % str(sig.get("sha256", ""))[:64]) if DC.SHA_RE.match(str(sig.get("sha256", ""))) else None
    if cached and os.path.isfile(cached):
        # [L2-15] the cache (bases/<sha>.json) is also filled with a server-SIGNED base (expect_sha path above), so a hit is never
        # trusted on its name: the cached bytes must still carry THIS source's official signature (cheap: one hash + one verify).
        try:
            with open(cached, "rb") as f:
                raw_c = f.read(MAX_MANIFEST + 1)
        except OSError:
            raw_c = b""
        if raw_c and len(raw_c) <= MAX_MANIFEST:
            try:
                DC.verify_signed(raw_c, sig, "base-manifest")
            except DC.Refused as ex:
                raise SyncError("the game files offered by %s are not signed by the official key: %s" % (src.name, ex), "refused")
            m = DC.parse_json_bytes(raw_c, "the base manifest")
            lib.base_packs[sig["sha256"]] = m.get("packs")
            try:
                return sig["sha256"], DC.check_base_manifest(m), str(m.get("version", ""))
            except DC.Refused as ex:
                raise SyncError("the game file list of %s is not usable: %s" % (src.name, ex), "refused")
    data = src.get(name + ".json", MAX_MANIFEST, missing_ok=True)
    if data is None:
        return None
    try:
        version = DC.verify_signed(data, sig, "base-manifest")
    except DC.Refused as ex:
        raise SyncError("the game files offered by %s are not signed by the official key: %s" % (src.name, ex), "refused")
    m = DC.parse_json_bytes(data, "the base manifest")
    try:
        files = DC.check_base_manifest(m)
    except DC.Refused as ex:                                    # [improvement 7]
        raise SyncError("the game file list of %s is not usable: %s" % (src.name, ex), "refused")
    sha = hashlib.sha256(data).hexdigest()
    lib.base_packs[sha] = m.get("packs")
    with open(os.path.join(lib.root, "bases", sha + ".json"), "wb") as f:
        f.write(data)
    return sha, files, version


def fetch_overlay(src):
    """(content version, {path: entry}) from a server's /content/ (empty when the server publishes none)."""
    return fetch_overlay_full(src)[:2]


def _signed_content(src):
    """(manifest bytes, signature or None); a signature that does not match the bytes is fetched once more (the server
    re-published between the two requests), then refused."""
    for attempt in (1, 2):
        data = src.get("content/manifest.json", 64 * 1024 * 1024, missing_ok=True)
        if data is None:
            return None, None
        raw = src.get("content/manifest.sig.json", 1 << 20, missing_ok=True)
        if raw is None:
            return data, None
        sig = DC.parse_json_bytes(raw, "the server's signature")
        pub = DC.signer_public(sig)
        try:
            DC.verify_signed(data, sig, "content-manifest", keys=[pub] if pub else [])
            return data, dict(sig, public=pub)
        except DC.Refused as ex:
            if attempt == 2:
                raise SyncError("REFUSED: the files of %s are not signed by its key (%s)" % (src.name, ex), "refused")
            time.sleep(1.0)
    return None, None


def fetch_overlay_full(src, ident=None):
    """[1.1.7] (content version, {path: entry}, base file list or None) from a server's /content/manifest.json.
    [1.1.8] ident = the server's identity key: the manifest's signature is checked and its key remembered / compared
    (identity.check_signer); fetch_overlay_signed() also returns the signed base reference."""
    return fetch_overlay_signed(src, ident)[:3]


def fetch_overlay_signed(src, ident=None):
    """(content version, files, base file list, signed base ref {"version","sha256"} or None, signed?)"""
    data, sig = _signed_content(src)
    try:
        if ident is not None:
            if sig is not None:
                identity.check_signer(ident, sig["public"])
            else:
                identity.check_unsigned(ident)
    except identity.IdentityChanged as ex:
        e = SyncError("%s: this server's identity changed since you last played (%s)" % (src.name, ex.what), "identity")
        e.identity = ex
        raise e
    if data is None:
        return "", {}, None, None, False
    m = DC.parse_json_bytes(data, "the server's content list")
    try:
        files = DC.check_overlay_manifest(m)
    except DC.Refused as ex:
        raise SyncError("REFUSED: this server's file list is broken or unsafe - %s" % ex, "refused")
    ref = m.get("base") if sig is not None and isinstance(m.get("base"), dict) else None
    if ref is not None and not DC.SHA_RE.match(str(ref.get("sha256") or "")):
        ref = None
    return str(m.get("version", ""))[:40], files, parse_base_files(m.get("base_files")), ref, sig is not None


# =============================================================================================== [1.1.7] per-server file lists
LISTABLE = "data/dev/dfdata/"
# always the whole folder, whatever a server's list says: small, and read broadly by the game (catalogs, configs, classes)
ALWAYS = ("data/dev/dfdata/xml-files/", "data/dev/dfdata/xml/", "data/dev/dfdata/classes/", "data/dev/dfdata/bitmap/")
MAX_LIST = 200000


def parse_base_files(spec):
    """A server's "base_files" entry -> {"mode", "exact": set, "dirs": tuple, "count"} or None (no / unusable list = whole base).
    The list only ever SELECTS official files (each still checked against the base manifest): a bad list cannot add anything."""
    if not isinstance(spec, dict) or spec.get("mode") not in ("exclude", "include") or not isinstance(spec.get("paths"), list):
        return None
    if len(spec["paths"]) > MAX_LIST:
        return None
    exact, dirs = set(), []
    for p in spec["paths"]:
        if not isinstance(p, str) or not p.startswith(LISTABLE) or ".." in p or "\\" in p or len(p) > 400:
            return None
        (dirs.append(p) if p.endswith("/") else exact.add(p))
    return {"mode": spec["mode"], "exact": exact, "dirs": tuple(dirs), "count": len(spec["paths"]),
            "note": str(spec.get("note") or "")[:200]}


def base_file_needed(lst, rel):
    """True when the play folder of a server with file list lst needs the official file rel."""
    if lst is None or not rel.startswith(LISTABLE) or rel.startswith(ALWAYS) or rel in (CLIENT_CFG_T, CLIENT_CFG):
        return True
    listed = rel in lst["exact"] or (bool(lst["dirs"]) and rel.startswith(lst["dirs"]))
    return not listed if lst["mode"] == "exclude" else listed


def partial_play_folder(play):
    """The server id when play is a library play folder whose last sync left official files out (its file list), else ""."""
    try:
        sdir = os.path.dirname(os.path.abspath(play))
        st = load_json(os.path.join(sdir, "state.json")) or {}
        return os.path.basename(sdir) if st.get("partial") and os.path.basename(play) == "game" else ""
    except (OSError, TypeError, ValueError):
        return ""


def first_run_installs(s):
    """[1.1.7] Whether the first-run install of the whole official base should run: yes, unless the server the player has
    chosen publishes a base file list (an arena): that player then gets exactly what that server needs at his first LOGIN
    instead of the whole base up front. No server chosen / unreachable / an older server: yes (as before)."""
    try:
        a = L.address_from_settings(s)
        if a is None or not (s.get("server_address") or "").strip():
            return True
        try:                                 # [1.2] a 64-bit server: its own client package at the first PLAY, no 32-bit base
            import client64
            if client64.server_client(a.api(timeout=6).status())["type"] == "x64":
                return False
        except Exception:  # noqa: BLE001
            pass
        src = server_source(a)
        try:
            return fetch_overlay_full(src)[2] is None
        finally:
            src.close()
    except Exception:  # noqa: BLE001
        return True


def first_run(s, progress_cb=None, cancel=None):
    """[1.1.7] The launcher's first-run job: install the official base, or skip it for a server with a file list."""
    if not first_run_installs(s):
        return {"skipped": True}
    return {"base_version": install_official(s, progress_cb, cancel), "installed": True}


def uses_file_list(s, sid):
    return not s.get("full_game_files") and sid not in (s.get("full_files_servers") or [])


# =============================================================================================== [1.1.7] version matching
def requirement(status):
    """The official client a server needs, from its /api/status ("client"), or None (an older server: no check).
    {"base": version, "base_sha256": sha or "", "protocol": int, "delivery": int}"""
    c = (status or {}).get("client") if isinstance(status, dict) else None
    if not isinstance(c, dict) or not isinstance(c.get("base"), str) or not c["base"].strip():
        return None

    def num(v, d):
        try:
            return int(v)
        except (TypeError, ValueError):
            return d
    sha = str(c.get("base_sha256") or "").lower()
    return {"base": c["base"].strip()[:100], "base_sha256": sha if DC.SHA_RE.match(sha) else "",
            "protocol": num(c.get("protocol"), CLIENT_PROTOCOL), "delivery": num(c.get("delivery"), 1)}


def play_state(s, addr):
    return load_json(os.path.join(library_dir(s), "servers", server_id("%s:%d" % (addr.host, addr.game_port)), "state.json")) or {}


def compare_client(s, addr, req):
    """[1.1.7] Before LOGIN: (action, have, message). action:
    "ok"      nothing to do (no requirement, same version, a local stack);
    "sync"    another base: the mandatory sync (library) / the server's own play folder (install folder) brings the right one;
    "warn"    the owner's dev tree on a server with another base: played as it is (his tree is newer / his own work);
    "refuse"  another game protocol: this launcher cannot play that server (nothing is sent to it)."""
    if req is None:
        return "ok", None, ""
    if req["protocol"] != CLIENT_PROTOCOL:
        return ("refuse", None, "This server needs a different game client (protocol %s); this launcher plays the official "
                "Darkfall Infinite %d client. Update the launcher, or pick another server." % (req["protocol"], CLIENT_PROTOCOL))
    need = req["base"]
    if mode(s) == "library":
        st = play_state(s, addr)
        have = st.get("base_version") or (load_json(os.path.join(library_dir(s), "official.json")) or {}).get("version")
        same = (st.get("base_sha") == req["base_sha256"]) if (req["base_sha256"] and st.get("base_sha")) else have == need
        if same:
            return "ok", have, ""
        return "sync", have, "This server needs client %s, you have %s - updating..." % (need, have or "none yet")
    have = L.installed_version(s)
    if is_local_host(addr.host) or have == need:
        return "ok", have, ""
    if L.is_dev_tree(s.get("install_dir", "")):
        return "warn", have, "This server runs client %s; your dev tree says %s (played as it is)." % (need, have or "?")
    return ("sync", have, "This server needs client %s, you have %s - updating (a game folder for this server)..."
            % (need, have or "an unknown version"))


# =============================================================================================== sync
class Progress:
    def __init__(self, cb=None):
        self.cb = cb or (lambda *_a: None)
        self.lock = threading.Lock()
        self.phase, self.done, self.total, self.files_done, self.files_total = "starting", 0, 0, 0, 0

    def set(self, phase, total=None, files_total=None):
        with self.lock:
            self.phase = phase
            if total is not None:
                self.total, self.done = total, 0
            if files_total is not None:
                self.files_total, self.files_done = files_total, 0
        self.cb(self.snapshot())

    def add(self, n):
        with self.lock:
            self.done += n
            now = time.time()
            due = now - getattr(self, "_last", 0) >= 0.1
            if due:
                self._last = now
        if due:
            self.cb(self.snapshot())

    def file_done(self):
        with self.lock:
            self.files_done += 1
        self.cb(self.snapshot())

    def snapshot(self):
        with self.lock:
            return {"phase": self.phase, "bytes": self.done, "bytes_total": self.total, "files": self.files_done,
                    "files_total": self.files_total}


def fetch_pack(lib, pack, need, sources, progress, cancel):
    """Download the needed members of one pack (need = [(sha, size, offset)], sorted by offset) with ONE ranged request per
    try, from the first needed byte to the last; members are verified one by one against the manifest's SHA-256
    before they enter the store. An interrupted stream resumes at the first member not yet stored (up to 4 tries per source).
    A member that does not match = that source's pack is refused (nothing of it is stored). Returns the shas still missing:
    the caller fetches them file by file."""
    path = PK.pack_path(pack["sha256"])
    left = [m for m in need if not lib.has(m[0], m[1])]
    for m in [m for m in left if m[1] == 0]:
        lib.put_bytes(b"")
        progress.file_done()
    left = [m for m in left if m[1] > 0]
    for src in sources:
        tries = 0
        while left and tries < 4:
            tries += 1
            if cancel is not None and cancel.is_set():
                raise SyncError("cancelled", "cancelled")
            try:
                got = src.open_range(path, left[0][2], left[-1][2] + left[-1][1] - 1)
            except SyncError as ex:
                if ex.kind in ("cancelled", "refused"):
                    raise
                time.sleep(0.5 * tries)
                continue
            if got is None:
                break                                   # this source has no such pack
            r, pos = got
            done = 0
            try:
                for sha, size, off in left:
                    if cancel is not None and cancel.is_set():
                        raise SyncError("cancelled", "cancelled")
                    while pos < off:
                        b = r.read(min(off - pos, 1 << 20))
                        if not b:
                            raise OSError("the pack stream ended early")
                        pos += len(b)
                    data = r.read(size)
                    if len(data) != size:
                        raise OSError("the pack stream ended early")
                    pos += size
                    if hashlib.sha256(data).hexdigest() != sha:
                        raise SyncError("%s sent a pack member that does not match the manifest (%s)" % (src.name, path),
                                        "refused")
                    lib.put_bytes(data)
                    done += 1
                    progress.add(size)
                    progress.file_done()
            except SyncError as ex:
                left = left[done:]
                src.release(r)
                if ex.kind == "refused":
                    L.log.warning("packs: %s", ex)
                    break                               # never trust this source's copy again; the rest go file by file
                raise
            except (http.client.HTTPException, OSError) as ex:
                left = left[done:]
                src._drop()
                L.log.info("packs: %s from %s broke off after %d member(s) (%s) - resuming", path, src.name, done, ex)
                continue
            left = left[done:]
            src.release(r)
    return [m[0] for m in left]


def _sources_of(wanted):
    out = []
    for w in wanted.values():
        for src, _p in w[2]:
            if not any(src is x for x in out):
                out.append(src)
    return out


def download_missing(lib, wanted, progress, cancel, workers=None, packs=None):
    """wanted: {sha: (size, rel, [(source, path), ...], check)}. Downloads in parallel over persistent connections.
    packs = (pack index, [sources]) of the base: big missing sets of small BASE files come in packs (dfi_packs.plan),
    everything else - and whatever a pack could not deliver - file by file."""
    workers = workers or DOWNLOAD_WORKERS
    todo = {sha: w for sha, w in wanted.items() if not lib.has(sha, w[0])}
    progress.set("downloading", total=sum(w[0] for w in todo.values()), files_total=len(todo))
    if not todo:
        return 0
    plan = []
    if packs and packs[0] is not None:
        plan = PK.plan(packs[0], {sha: w[0] for sha, w in todo.items() if w[3] is None})
    in_pack = set(m[0] for _p, need in plan for m in need)
    if plan:
        L.log.info("download: %d file(s), %d of them from %d pack(s)", len(todo), len(in_pack), len(plan))
    errors, leftover = [], []
    try:
        with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as ex:
            futs = {}
            for p, need in sorted(plan, key=lambda x: -x[0]["size"]):
                futs[ex.submit(fetch_pack, lib, p, need, packs[1], progress, cancel)] = None
            for sha, w in sorted(todo.items(), key=lambda kv: -kv[1][0]):      # big files first: the tail is short
                if sha not in in_pack:
                    futs[ex.submit(lib.fetch, sha, w[0], w[2], w[1], progress.add, cancel, w[3])] = sha
            for f in concurrent.futures.as_completed(futs):
                try:
                    res = f.result()
                    if futs[f] is None:
                        leftover += res
                    else:
                        progress.file_done()
                except SyncError as e:
                    errors.append(e)
                    if cancel is not None:
                        cancel.set()
        if not errors and leftover:
            L.log.info("packs: %d file(s) not delivered by packs - downloading them one by one", len(leftover))
            with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as ex:
                futs = [ex.submit(lib.fetch, sha, todo[sha][0], todo[sha][2], todo[sha][1], progress.add, cancel, todo[sha][3])
                        for sha in leftover]
                for f in concurrent.futures.as_completed(futs):
                    try:
                        f.result()
                        progress.file_done()
                    except SyncError as e:
                        errors.append(e)
                        if cancel is not None:
                            cancel.set()
    finally:
        for src in _sources_of(todo) + (list(packs[1]) if packs else []):
            src.close()
    if errors:
        e = next((x for x in errors if x.kind == "refused"), next((x for x in errors if x.kind != "cancelled"), errors[0]))
        raise e
    return len(todo)


def pack_index(lib, base_sha, sources):
    """The verified pack index of the base base_sha (its manifest names it), or None (no packs / not reachable)."""
    ent = PK.check_entry(lib.base_packs.get(base_sha))
    if ent is None:
        return None
    cache = os.path.join(lib.root, "bases", "packindex-%s.json" % ent["sha256"])
    try:
        with open(cache, "rb") as f:
            return PK.parse_index(f.read(), ent)
    except (OSError, PK.PackError):
        pass
    for src in sources:
        try:
            data = src.get(ent["index"], PK.MAX_INDEX, missing_ok=True)
            if data is None:
                continue
            idx = PK.parse_index(data, ent)
        except (SyncError, PK.PackError) as ex:
            L.log.info("packs: index from %s not usable (%s)", src.name, ex)
            continue
        with open(cache + ".tmp", "wb") as f:
            f.write(data)
        os.replace(cache + ".tmp", cache)
        return idx
    return None


def install_official(s, progress_cb=None, cancel=None):
    """First run: the official base into the store (no server needed). Returns the base version."""
    lib = Library(library_dir(s))
    prog = Progress(progress_cb)
    prog.set("checking the official game files")
    off = official_source(s)
    got = fetch_base(lib, off)
    if got is None:
        raise SyncError("the official download server has no game files", "offline")
    sha, files, version = got
    wanted = {e["sha256"]: (e["size"], rel, [(off, "files/" + rel)], None) for rel, e in files.items()}
    try:
        download_missing(lib, wanted, prog, cancel, packs=(pack_index(lib, sha, [off]), [off]))
    finally:
        off.close()
    save_json(os.path.join(lib.root, "official.json"), {"base_sha": sha, "version": version, "time": int(time.time())})
    prog.set("done")
    return version


_XML_SPECIAL = set("'\"&<>")


def _short_path(p):
    """The 8.3 form of an existing Windows path ('' when there is none)."""
    if os.name != "nt":
        return ""
    try:
        import ctypes
        buf = ctypes.create_unicode_buffer(1024)
        n = ctypes.windll.kernel32.GetShortPathNameW(p, buf, 1024)
        return buf.value if 0 < n < 1024 else ""
    except Exception:
        return ""


def xml_path(play):
    """[L2-11] The play folder as it goes into client.xml (single-quoted attributes). A path without ' " & < > is used as is.
    Otherwise (a Windows user name like O'Brien) the 8.3 short path when that is clean, else the XML-escaped path. T2 (does the
    2008 native parser decode entities) is an owner test needing the game; the short path avoids depending on the answer."""
    if not (set(play) & _XML_SPECIAL):
        return play
    short = _short_path(play)
    if short and not (set(short) & _XML_SPECIAL):
        return short
    from xml.sax.saxutils import escape
    return escape(play, {"'": "&apos;", '"': "&quot;"})


def render_client_xml(text, play):
    return text.replace("@INSTALL_ROOT@", xml_path(play))


def verify_store(lib, wanted, prog, cancel):
    """[L2-12] REPAIR: hash every store object the play folder needs (a hard-linked play file IS the store object, so hashing
    the links alone proves nothing) and delete the ones whose bytes are wrong, so the download step fetches them again. The
    old size-only Library.has() could not see a same-size corruption. Returns how many were damaged."""
    prog.set("verifying game files", files_total=len(wanted))
    bad = 0
    for sha, w in wanted.items():
        if cancel is not None and cancel.is_set():
            raise SyncError("cancelled", "cancelled")
        if lib.has(sha, w[0]):
            p = lib.obj(sha)
            try:
                good = _sha_file(p) == sha
            except OSError:
                good = False
            if not good:
                bad += 1
                L.log.warning("verify: store object %s (%s) is damaged - fetching it again", sha[:12], w[1][:120])
                _writable(p)
                try:
                    os.remove(p)
                except OSError:
                    pass
        prog.file_done()
    return bad


def render_client_cfg(text, host, web_port):
    pat = re.compile(r'(<BrowserUrlBase>\s*<SFString Value=")[^"]*("/>)')
    new, n = pat.subn(lambda m: m.group(1) + "http://%s:%d/" % (host, web_port) + m.group(2), text)
    return new if n == 1 else text


def resolve_base(lib, off, req):
    """[1.1.7] The official base a server WITHOUT a patch root needs: the official current one when it matches (or nothing is
    required), else that release's manifest from the official history. SyncError when it cannot be had."""
    cur = fetch_base(lib, off)
    if cur is None:
        raise SyncError("neither the server nor the official source offers game files", "offline")
    if req is None or cur[2] == req["base"] or (req["base_sha256"] and cur[0] == req["base_sha256"]):
        return cur, False
    if not re.match(r"^[A-Za-z0-9._-]{1,80}$", req["base"]):
        raise SyncError("this server names an invalid client version", "refused")
    old = fetch_base(lib, off, "history/manifest_%s" % req["base"])
    if old is None:
        raise SyncError("This server needs client %s, but the official download server does not offer it (it offers %s). "
                        "The server has to update, or publish its client files (patch root)." % (req["base"], cur[2]), "mismatch")
    return old, True


def sync_server(s, addr, progress_cb=None, cancel=None, verify=False, req=None):
    """Bring the play folder of server `addr` to (base of that server) + (its data content). Returns a dict with
    play, base_version, content_version, downloaded, linked, copied, removed, gc_files, gc_bytes."""
    lib = Library(library_dir(s))
    prog = Progress(progress_cb)
    prog.set("checking %s" % addr.host)
    srv = server_source(addr)
    srv_patch = server_source(addr, "patch/")
    off = official_source(s)
    ident = identity.key_of(addr.host, addr.game_port)
    # [1.1.8] the server's SIGNED content manifest first: it names the exact base; its key is this server's identity
    content_version, overlay, flist, base_ref, signed = fetch_overlay_signed(srv, ident)
    from_history = False
    if signed and base_ref is not None:
        base = fetch_base(lib, srv_patch, expect_sha=base_ref["sha256"])
        if base is None:
            raise SyncError("%s names game files it does not offer (no patch root)" % srv.name, "offline")
    elif signed:
        base = None                                  # a server without its own base: the official one (official key)
    else:
        base = fetch_base(lib, srv_patch)            # an older web gate: its base must carry the official signature
    from_server = base is not None
    if base is None:
        base, from_history = resolve_base(lib, off, req)
    base_sha, base_files, base_version = base
    sid = server_id("%s:%d" % (addr.host, addr.game_port))
    partial = 0
    if flist is not None and uses_file_list(s, sid):         # [1.1.7] only the official files this server's players need
        n0 = len(base_files)
        base_files = dict((rel, e) for rel, e in base_files.items() if base_file_needed(flist, rel))
        partial = n0 - len(base_files)
        L.log.info("sync: %s lists the official files it needs (%s, %d entries): %d of %d left out", addr.host,
                   flist["mode"], flist["count"], partial, n0)
    # [settings 2026-10-23] a player's settings file is never placed, replaced or removed (patchlib.USER_FILES)
    base_files = dict((rel, e) for rel, e in base_files.items() if not PL.is_user_file(rel))
    overlay = dict((rel, e) for rel, e in overlay.items() if not PL.is_user_file(rel))
    # effective file set: the signed base, then the server's data on top (data paths only, already checked)
    eff = dict((rel, e["sha256"]) for rel, e in base_files.items())
    base_srcs = ([] if not reachable(off) else [off]) + ([srv_patch] if from_server else [])
    # [L2-10] NTFS is case-insensitive: the merge is by lower-case path and the server's data (its spelling) wins
    low_base = dict((rel.lower(), rel) for rel in eff)
    for rel, e in overlay.items():
        other = low_base.get(rel.lower())
        if other is not None and other != rel:
            del eff[other]
        eff[rel] = e["sha256"]
    wanted = {}
    for rel, e in base_files.items():
        if eff.get(rel) == e["sha256"]:             # (a base file the server replaces is not downloaded)
            wanted.setdefault(e["sha256"], (e["size"], rel, [(x, "files/" + rel) for x in base_srcs], None))
    for rel, e in overlay.items():
        if e["sha256"] not in wanted:
            wanted[e["sha256"]] = (e["size"], rel, [(srv, "content/files/" + rel)], None)
    if verify:
        verify_store(lib, wanted, prog, cancel)
    try:
        downloaded = download_missing(lib, wanted, prog, cancel, packs=(pack_index(lib, base_sha, base_srcs), base_srcs))
    except SyncError as ex:
        if from_history and ex.kind != "cancelled":
            # an older release: the official source only keeps the CURRENT files - what changed since is gone
            raise SyncError("This server needs client %s (an older release). The official download server no longer offers all "
                            "of its files (%s). The server has to update, or publish its client files (patch root)."
                            % (base_version, ex), "mismatch")
        raise
    finally:
        for x in (srv, srv_patch, off):
            x.close()
    sdir = os.path.join(lib.root, "servers", sid)
    play = os.path.join(sdir, "game")
    os.makedirs(play, exist_ok=True)
    if _is_link(play) or _is_link(sdir):
        raise SyncError("the play folder must not be a link / junction: %s" % play, "refused")
    old = load_json(os.path.join(sdir, "state.json")) or {}
    old_files = old.get("files") or {}
    old_low = dict((k.lower(), v) for k, v in old_files.items())      # [L2-10 / L2-12] what a case-variant of a path held before
    prog.set("assembling the game folder", files_total=len(eff))
    checked = set()
    linked = copied = removed = 0
    for rel, sha in sorted(eff.items()):
        if cancel is not None and cancel.is_set():
            raise SyncError("cancelled", "cancelled")
        t = safe_target(play, rel, checked)
        ok = False
        if old_files.get(rel) == sha:
            try:
                st = os.lstat(t)
                ok = st.st_size == os.stat(lib.obj(sha)).st_size
                if ok and verify:
                    # [L2-12] the store object was hashed above (verify_store), so a link to it is good; anything else is hashed now
                    ok = os.path.samefile(t, lib.obj(sha)) or _sha_file(t) == sha
            except OSError:
                ok = False
        if not ok:
            how = lib.place(sha, t, old_sha=old_low.get(rel.lower()))
            _readonly(lib.obj(sha))
            if how == "link":
                linked += 1
            else:
                copied += 1
        prog.file_done()
    eff_low = set(k.lower() for k in eff)
    for rel, sha in old_files.items():
        if rel not in eff and not PL.is_user_file(rel):
            t = os.path.join(play, *rel.split("/"))
            # [L2-10] a path that only changed its case is the file just placed (same file on NTFS): never delete it
            if rel.lower() not in eff_low and os.path.lexists(t) and not _is_link(t):
                remove_file(t)
                removed += 1
            if os.path.exists(lib.obj(sha)):
                _readonly(lib.obj(sha))
    # generated per-server files (normal files, never links)
    gen = []
    if CLIENT_XML_T in eff:
        t = safe_target(play, CLIENT_XML, checked)
        _write_text(t, render_client_xml(lib.read(eff[CLIENT_XML_T]).decode("utf-8"), play),
                    protect=[lib.obj(old_files[CLIENT_XML])] if old_files.get(CLIENT_XML) else ())
        gen.append(CLIENT_XML)
    if CLIENT_CFG_T in eff:
        t = safe_target(play, CLIENT_CFG, checked)
        _write_text(t, render_client_cfg(lib.read(eff[CLIENT_CFG_T]).decode("utf-8"), addr.host, addr.web_port),
                    protect=[lib.obj(old_files[CLIENT_CFG])] if old_files.get(CLIENT_CFG) else ())
        gen.append(CLIENT_CFG)
    os.makedirs(os.path.join(play, "data"), exist_ok=True)       # the client writes data\client_<n>.log here
    save_json(os.path.join(sdir, "state.json"), {"server": "%s:%d" % (addr.host, addr.game_port), "files": eff,
                                                  "generated": gen, "base_sha": base_sha, "base_version": base_version,
                                                  "content_version": content_version, "synced": int(time.time()),
                                                  "partial": partial})
    prog.set("cleaning up")
    gcn, gcb = lib.gc(lib.referenced())
    prog.set("done")
    if req is not None and req["base_sha256"] and from_server and base_sha != req["base_sha256"]:
        L.log.info("sync: %s announced base %s but its patch root now has %s (changed meanwhile)", addr.host, req["base"],
                   base_version)
    return {"play": play, "base_version": base_version, "base_sha": base_sha, "partial": partial,
            "content_version": content_version, "overlay_files": len(overlay),
            "downloaded": downloaded, "linked": linked, "copied": copied, "removed": removed, "gc_files": gcn, "gc_bytes": gcb}


def _write_text(path, text, protect=()):
    """Write a generated file as a normal file. `protect` = store objects the old file may have been a hard link to: they are
    write-protected again after remove_file made the shared inode writable [L2-12]."""
    if os.path.lexists(path):
        remove_file(path)
        for p in protect:
            if os.path.exists(p):
                _readonly(p)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as f:
        f.write(text)


def _sha_file(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def play_settings(s, play, ui_install=None):
    """The settings launcher_core gets for a play folder (the folder IS the install; its jre; its override).
    [1.1.6] ui_install: take the New UI classes from that install instead (the owner's dev tree playing a server with content:
    his live Source\\override_ui stays in use, the server's data comes from the play folder)."""
    eff = dict(s)
    eff["install_dir"] = play
    if ui_install:
        eff["ui_install"] = ui_install
    if s.get("java_path") and not os.path.isfile(s["java_path"]):
        eff["java_path"] = ""
    return eff


def is_local_host(host):
    """The owner's own machine / LAN dev stack: never redirected to a play folder (his dev data is what it runs)."""
    h = (host or "").strip().lower()
    if h in ("localhost", "::1", "") or h.endswith(".localhost"):
        return True
    p = h.split(".")
    if len(p) == 4 and all(x.isdigit() for x in p):
        a, b = int(p[0]), int(p[1])
        return a in (10, 127) or (a == 192 and b == 168) or (a == 172 and 16 <= b <= 31) or (a == 169 and b == 254)
    return False


def server_has_content(addr):
    """[1.1.6] True when the server publishes its own data (/content/manifest.json with files). Unreachable / none = False."""
    src = server_source(addr)
    try:
        return bool(fetch_overlay(src)[1])
    except Exception:
        return False
    finally:
        src.close()


def launch_mode(s, addr, probe=server_has_content, req=None):
    """[1.1.6] How LOGIN plays this server: "library" (sync, play folder) or "install" (the install folder as it is).
    Library players: always "library". An install-folder player (the owner's dev tree, an old package) also gets the server's
    own play folder - the official base from the library + that server's data - when a REMOTE server publishes content
    (an arena server): its data would otherwise never reach the game. Local stacks and servers without content: the install."""
    m = mode(s)
    if m == "library":
        return "library"
    if is_local_host(addr.host):
        return "install"
    # [1.1.7] an install folder on another official base than the server's: the server's play folder brings the right one
    # (never for the owner's dev tree: his tree is his own work)
    if req is not None and compare_client(s, addr, req)[0] == "sync":
        return "library"
    return "library" if probe(addr) else "install"


def render_install_client_cfg(install, host, web_port):
    """[1.1.6] Install-folder play: the client config's BrowserUrlBase (clan / journal pages) = the selected server, rewritten
    before every start (the dev tree's file said 127.0.0.1 for every server). Returns the path when it changed, else None."""
    p = os.path.join(install, *CLIENT_CFG.split("/"))
    try:
        with open(p, "rb") as f:
            raw = f.read()
    except OSError:
        return None
    text = raw.decode("utf-8", "replace")
    new = render_client_cfg(text, host, web_port)
    if new == text:
        return None
    tmp = p + ".tmp"
    with open(tmp, "wb") as f:
        f.write(new.encode("utf-8"))
    os.replace(tmp, p)
    return p


# =============================================================================================== launcher self-update
def _vt(v):
    return tuple(int(x) for x in re.findall(r"\d+", v or "0")[:4])


def check_launcher_update(s, current):
    """(version, manifest bytes, sig) of a NEWER signed launcher on the official source, or None."""
    off = official_source(s)
    sig_raw = off.get("launcher/manifest.sig.json", 1 << 20, missing_ok=True)
    data = off.get("launcher/manifest.json", 16 << 20, missing_ok=True) if sig_raw else None
    if not sig_raw or not data:
        return None
    sig = DC.parse_json_bytes(sig_raw, "the launcher signature")
    try:
        version = DC.verify_signed(data, sig, "launcher")
    except DC.Refused as ex:
        raise SyncError("launcher update refused: %s" % ex, "refused")
    m = DC.parse_json_bytes(data, "the launcher manifest")
    if m.get("version") != version or _vt(version) <= _vt(current):
        return None
    return version, data, sig


def launcher_home(exe_dir):
    """The folder that holds the launcher (and its versions\\): the parent of the exe folder, or two up from versions\\<v>."""
    return L.launcher_home_of(exe_dir)


def download_launcher(s, update, home, progress_cb=None, cancel=None):
    """Download a verified launcher build into <home>/versions/<version>/ (every file hash-checked). Returns the folder."""
    version, data, sig = update
    m = json.loads(data.decode("utf-8"))
    if not re.match(r"^[0-9A-Za-z._-]{1,40}$", version):
        raise SyncError("bad launcher version", "refused")
    dest = os.path.join(home, "versions", version)
    part = dest + ".part"
    if os.path.isdir(part):
        shutil.rmtree(part, ignore_errors=True)
    os.makedirs(part, exist_ok=True)
    off = official_source(s)
    prog = Progress(progress_cb)
    files = m.get("files") or {}
    prog.set("downloading the launcher %s" % version, total=sum(e["size"] for e in files.values()), files_total=len(files))
    checked = set()
    for rel, e in files.items():
        t = safe_target(part, rel, checked)
        os.makedirs(os.path.dirname(t), exist_ok=True)
        h = hashlib.sha256()
        with open(t, "wb") as f:
            n = off.stream_to("launcher/files/" + rel, f, h, e["size"], prog.add, cancel)
        if n != e["size"] or h.hexdigest() != e["sha256"]:
            raise SyncError("launcher file %s does not match its signed hash" % rel, "refused")
        prog.file_done()
    with open(os.path.join(part, ".dfi_launcher.json"), "wb") as f:
        f.write(data)
    save_json(os.path.join(part, ".dfi_launcher.sig.json"), sig)
    if os.path.isdir(dest):
        shutil.rmtree(dest, ignore_errors=True)
    os.replace(part, dest)
    return dest


def verify_launcher_folder(folder):
    """The version of a downloaded launcher folder when its signed manifest and every file check out, else None."""
    try:
        with open(os.path.join(folder, ".dfi_launcher.json"), "rb") as f:
            data = f.read()
        sig = load_json(os.path.join(folder, ".dfi_launcher.sig.json"))
        version = DC.verify_signed(data, sig, "launcher")
        m = json.loads(data.decode("utf-8"))
        for rel, e in (m.get("files") or {}).items():
            p = os.path.join(folder, *rel.split("/"))
            if os.path.getsize(p) != e["size"] or _sha_file(p) != e["sha256"]:
                return None
        if not os.path.isfile(os.path.join(folder, m.get("exe", ""))):
            return None
        return version
    except (OSError, ValueError, DC.Refused, KeyError, TypeError):
        return None


def pick_newer_launcher(home, own_version, exe_name="DarkfallInfiniteLauncher.exe"):
    """The exe of the newest VERIFIED launcher in <home>/versions newer than own_version, or None."""
    vdir = os.path.join(home, "versions")
    if not os.path.isdir(vdir):
        return None
    best = None
    for v in os.listdir(vdir):
        if v.endswith((".part", ".del")) or _vt(v) <= _vt(own_version):
            continue
        if best is not None and _vt(v) <= _vt(best[0]):
            continue
        folder = os.path.join(vdir, v)
        if verify_launcher_folder(folder) == v:
            best = (v, os.path.join(folder, exe_name))
    return best[1] if best else None


# [1.1.5] tidying <home>\versions\ ---------------------------------------------------------------------------------------
# Game top-level entries the old install-folder patcher wrote (the patch manifest's roots + its state / backup / temp files).
GAME_TOP = ("Build", "data", "jre", "override", ".patch_state.json", ".patch_backup")


def _launcher_tops(folder):
    """Top-level names of a downloaded launcher folder (from its manifest), or None when it has no manifest."""
    try:
        with open(os.path.join(folder, ".dfi_launcher.json"), "rb") as f:
            m = json.loads(f.read().decode("utf-8"))
        tops = {rel.split("/")[0].lower() for rel in (m.get("files") or {})}
        tops.add(str(m.get("exe") or "").split("/")[0].lower())
        return tops | {".dfi_launcher.json", ".dfi_launcher.sig.json"}
    except (OSError, ValueError, AttributeError, TypeError):
        return None


def remove_game_files_in_versions(home, log=None):
    """Lee 2026-10-23: launchers up to 1.1.4 could patch the whole game into <home>\\versions\\<v>\\. Remove those game
    files: only inside <home>\\versions\\<v>\\ folders that hold a downloaded launcher (its manifest), only the game's
    top-level entries (GAME_TOP) and never a name of the launcher's own files. Returns the removed paths."""
    vdir = os.path.join(home, "versions")
    removed = []
    try:
        names = os.listdir(vdir)
    except OSError:
        return removed
    for v in names:
        folder = os.path.join(vdir, v)
        if v.endswith((".part", ".del")) or _is_link(folder) or not os.path.isdir(folder):
            continue
        tops = _launcher_tops(folder)
        if tops is None:
            continue
        for e in os.listdir(folder):
            if e not in GAME_TOP or e.lower() in tops:
                continue
            p = os.path.join(folder, e)
            if _is_link(p):
                continue
            try:
                if os.path.isdir(p):
                    shutil.rmtree(p)
                else:
                    os.remove(p)
                removed.append(p)
            except OSError as ex:
                if log:
                    log.info("launcher folder tidy: could not remove %s (%s)", p, ex)
    if removed and log:
        log.info("launcher folder tidy: removed game files the old patcher wrote into the launcher folder: %s", removed)
    return removed


def prune_launcher_versions(home, running_dir, own_version, keep_previous=1, log=None):
    """Delete OLDER launchers in <home>\\versions\\ once a newer one runs from <home>\\versions\\<own_version>\\: keeps the
    running folder, the newest `keep_previous` older ones (the top-level launcher falls back to them when the newest no
    longer verifies) and anything newer. Never touches anything outside <home>\\versions\\ (the top-level launcher the
    player's shortcut starts stays). A folder whose exe still runs cannot be renamed on Windows: it is skipped and retried
    at the next start. Returns the removed folder names."""
    vdir = os.path.join(home, "versions")
    own = os.path.join(vdir, own_version)
    if os.path.normcase(os.path.abspath(running_dir)) != os.path.normcase(os.path.abspath(own)):
        return []
    try:
        names = os.listdir(vdir)
    except OSError:
        return []
    doomed, older = [], []
    for v in names:
        p = os.path.join(vdir, v)
        if _is_link(p) or not os.path.isdir(p) or v == own_version:
            continue
        if v.endswith(".del"):
            doomed.append(v)                                 # a removal an earlier start did not finish
        elif v.endswith(".part"):
            if _vt(v[:-5]) <= _vt(own_version):
                doomed.append(v)                             # a stale download of a version that is not newer
        elif _vt(v) < _vt(own_version):
            older.append(v)
    older.sort(key=_vt, reverse=True)
    removed = []
    for v in older[max(0, keep_previous):] + doomed:
        p = os.path.join(vdir, v)
        if not v.endswith(".del"):
            dead = p + ".del"
            try:
                if os.path.isdir(dead):
                    shutil.rmtree(dead, ignore_errors=True)
                os.rename(p, dead)                           # fails while that launcher runs (Windows): retried next start
            except OSError as ex:
                if log:
                    log.info("launcher versions: %s kept for now (%s)", v, ex)
                continue
            p = dead
        shutil.rmtree(p, ignore_errors=True)
        if not os.path.exists(p):
            removed.append(v)
    if removed and log:
        log.info("launcher versions: removed %s (running %s)", removed, own_version)
    return removed


def tidy_launcher_home(exe_dir, own_version, log=None):
    """[1.1.5] At every start of a player launcher: game files out of versions\\<v>\\, older versions out of versions\\."""
    home = launcher_home(exe_dir)
    out = {"game_files": remove_game_files_in_versions(home, log)}
    out["versions"] = prune_launcher_versions(home, exe_dir, own_version, log=log)
    return out
