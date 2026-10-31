r"""Darkfall 1.0 owner's launcher - the logic behind DarkfallLauncher.pyw (no tkinter in here).

Everything the GUI does is a thin call into this module, so all of it is testable headless
(test_launcher.py) and usable from the command line:

  python -I launcher_core.py --print-command            # the exact java command line Play would run
  python -I launcher_core.py --serverlist               # fetch + print the server list
  python -I launcher_core.py --check                    # compare manifest version with the install
  python -I launcher_core.py --block --account x        # hex dump of the lobby block (nothing is mapped)

Sources of truth:
  Source/notes/lobby_shared_memory.md   - the 272-byte SFLOBBY_LOGININFO_DATA block
  Source/launcher/dflaunch.py           - reference block builder + exact java command line
  Source/patcher/README.md section 3    - the launcher spec (settings, startup sequence)
  Source/patcher/patch_client.py        - verify / patch / rollback (imported, run in a thread)

Standard library only. Windows only for the shared-memory and DPAPI parts (ctypes); the pure
functions (settings, server list, block bytes, command line) run anywhere.
"""
import base64
import ctypes
import json
import logging
import os
import socket
import struct
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
PATCHER_DIR = os.path.normpath(os.path.join(HERE, "..", "..", "Patcher"))     # dev tree: 32bit\Client\Patcher
if PATCHER_DIR not in sys.path:
    sys.path.insert(0, PATCHER_DIR)


def _dev_install():
    """The owner's dev game folder (Client\\Game, with Client\\Source\\override_ui beside it) at or above this file, else ""
    (a player's PC: no dev tree; the frozen exe looks up from its own folder too)."""
    d = HERE
    while True:
        if os.path.isdir(os.path.join(d, "Source", "override_ui")) and \
                os.path.isfile(os.path.join(d, "Game", "Build", "All", "test1048.jar")):
            return os.path.join(d, "Game")
        parent = os.path.dirname(d)
        if parent == d:
            return ""
        d = parent


APP_NAME = "DarkfallLauncher"
DEFAULT_INSTALL = _dev_install()
MAIN_CLASS = "spenefett.SFMainClient"
BLOCK_SIZE = 0x110
LOBBY_MAGIC = 0x00010000
MAPPING_NAME = b"SFLOBBY_LOGININFO_DATA"
EVENT_NAME = b"SFLOBBY_LOGININFO_EVENT"
DEFAULT_SERVER = {"name": "Darkfall Infinite - local server 127.0.0.1:21000", "host": "127.0.0.1", "port": 21000,
                  "description": "built-in default: the Frontend on this machine", "builtin": True}

log = logging.getLogger(APP_NAME)


# =============================================================================== settings
def app_dir():
    """%APPDATA%\\DarkfallLauncher (override with DARKFALL_LAUNCHER_HOME, used by the tests)."""
    d = os.environ.get("DARKFALL_LAUNCHER_HOME")
    if not d:
        d = os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), APP_NAME)
    return d


def settings_path():
    return os.path.join(app_dir(), "settings.json")


DEFAULT_SETTINGS = {
    "install_dir": DEFAULT_INSTALL,
    "java_path": "",                 # "" = <install_dir>\jre\bin\java.exe
    "patch_url": "",                 # base URL or folder holding manifest.json + serverlist.json ("" = no patching)
    "serverlist_url": "",            # "" = <patch_url>serverlist.json; may be a local path
    "override_dir": "",              # class folder put first on the java -cp (e.g. the dev tree's Client\Source\override)
    "character_id": 0,               # lobby u32 @0x08 (id_b): 0 = in-game creation/selection
    "id_a": 1,                       # lobby u32 @0x04
    "token": "TOKEN-A",              # lobby string A (free-form for dfhost's Frontend)
    "account": "",
    "remember_account": True,
    "remember_password": False,      # when on, the password is stored DPAPI-encrypted (password_dpapi)
    "password_dpapi": "",
    "last_server": "",
    "skip_patching": False,          # developer: Play without a green patch check
    "prune": False,                  # pass --prune to the patcher (moves stray files into the backup)
    "workers": 4,
    "xmx": "160m",
    "xms": "160m",
    "extra_java_args": [],           # inserted after the -X options (there are no window options in the spec)
    "minimize_on_play": True,
}


def load_settings(path=None):
    path = path or settings_path()
    s = dict(DEFAULT_SETTINGS)
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if isinstance(data, dict):
            for k, v in data.items():
                if k in DEFAULT_SETTINGS and isinstance(v, type(DEFAULT_SETTINGS[k])):
                    s[k] = v
                elif k in DEFAULT_SETTINGS:
                    log.warning("settings: ignoring %s=%r (wrong type)", k, v)
    except FileNotFoundError:
        pass
    except (OSError, ValueError) as ex:
        log.warning("settings unreadable (%s), using defaults", ex)
    return s


def save_settings(s, path=None):
    path = path or settings_path()
    os.makedirs(os.path.dirname(path), exist_ok=True)
    out = {k: s.get(k, DEFAULT_SETTINGS[k]) for k in DEFAULT_SETTINGS}
    if not out["remember_account"]:
        out["account"] = ""
    if not out["remember_password"]:
        out["password_dpapi"] = ""
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(out, f, indent=1, sort_keys=True)
    os.replace(tmp, path)
    return path


def bundled_java(root):
    """[1.1.10] the bundled 32-bit java: java_laa.exe (a copy with LARGEADDRESSAWARE = 4 GB address space on 64-bit Windows
    instead of 2 GB, Source/tools/set_laa.py) when the install has it, else java.exe."""
    laa = os.path.join(root, "jre", "bin", "java_laa.exe")
    return laa if os.path.isfile(laa) else os.path.join(root, "jre", "bin", "java.exe")


def java_path_for(s):
    return s.get("java_path") or bundled_java(s["install_dir"])


def manifest_url_for(s):
    return join_url(s.get("patch_url", ""), "manifest.json") if s.get("patch_url") else ""


def serverlist_url_for(s):
    if s.get("serverlist_url"):
        return s["serverlist_url"]
    return join_url(s["patch_url"], "serverlist.json") if s.get("patch_url") else ""


def join_url(base, name):
    """'http://h:8080' + 'manifest.json' -> 'http://h:8080/manifest.json'; local folders join with os.sep."""
    if base.startswith(("http://", "https://")):
        return base if base.endswith(name) else (base if base.endswith("/") else base + "/") + name
    return base if base.lower().endswith(name.lower()) else os.path.join(base, name)


# =============================================================================== DPAPI
class _DATA_BLOB(ctypes.Structure):
    _fields_ = [("cbData", ctypes.c_uint32), ("pbData", ctypes.POINTER(ctypes.c_char))]


def _dpapi(func, data):
    crypt32 = ctypes.WinDLL("crypt32", use_last_error=True)
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    inp = _DATA_BLOB(len(data), ctypes.cast(ctypes.create_string_buffer(data, len(data)), ctypes.POINTER(ctypes.c_char)))
    out = _DATA_BLOB()
    fn = getattr(crypt32, func)   # CryptProtectData / CryptUnprotectData share the argument shape
    fn.restype = ctypes.c_int
    ok = fn(ctypes.byref(inp), None, None, None, None, 0, ctypes.byref(out))
    if not ok:
        raise OSError("%s failed: %d" % (func, ctypes.get_last_error()))
    try:
        return ctypes.string_at(out.pbData, out.cbData)
    finally:
        kernel32.LocalFree(out.pbData)


def protect_password(password):
    """str -> base64 text of the DPAPI (current user) ciphertext. '' -> ''."""
    if not password:
        return ""
    return base64.b64encode(_dpapi("CryptProtectData", password.encode("utf-8"))).decode("ascii")


def unprotect_password(blob_b64):
    if not blob_b64:
        return ""
    try:
        return _dpapi("CryptUnprotectData", base64.b64decode(blob_b64)).decode("utf-8")
    except (OSError, ValueError, UnicodeDecodeError) as ex:
        log.warning("stored password could not be decrypted (%s); ignoring it", ex)
        return ""


# =============================================================================== server list
def parse_serverlist(text_or_obj):
    """Validate serverlist.json content. Returns a list of dicts with name/host/port(int)/description
    (+ optional id_a/id_b/manifest/patch_notes). Raises ValueError on bad input."""
    data = json.loads(text_or_obj) if isinstance(text_or_obj, (str, bytes)) else text_or_obj
    if not isinstance(data, list):
        raise ValueError("serverlist.json must be a JSON list")
    out = []
    for i, e in enumerate(data):
        if not isinstance(e, dict):
            raise ValueError("entry %d is not an object" % i)
        for key in ("name", "host", "port"):
            if key not in e:
                raise ValueError("entry %d is missing %r" % (i, key))
        try:
            port = int(e["port"])
        except (TypeError, ValueError):
            raise ValueError("entry %d: port %r is not a number" % (i, e["port"]))
        if not 0 < port < 65536:
            raise ValueError("entry %d: port %d out of range" % (i, port))
        s = {"name": str(e["name"]), "host": str(e["host"]).strip(), "port": port,
             "description": str(e.get("description", ""))}
        for opt in ("manifest", "patch_notes"):
            if e.get(opt):
                s[opt] = str(e[opt])
        for opt in ("id_a", "id_b"):
            if opt in e:
                s[opt] = int(e[opt])
        if not s["host"]:
            raise ValueError("entry %d: empty host" % i)
        out.append(s)
    return out


def fetch_text(src, timeout=15):
    """GET a URL or read a local file; returns str."""
    if src.startswith(("http://", "https://")):
        req = urllib.request.Request(src, headers={"Cache-Control": "no-cache", "User-Agent": APP_NAME})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.read().decode("utf-8")
    with open(src, "r", encoding="utf-8") as f:
        return f.read()


def serverlist_cache_path():
    return os.path.join(app_dir(), "serverlist.cache.json")


def load_serverlist(src, cache_path=None, timeout=15):
    """Fetch and parse the server list; on success cache it. On failure fall back to the cache.
    Returns (servers, status_text). The built-in default entry is always first."""
    cache_path = cache_path or serverlist_cache_path()
    servers, status = [], ""
    if src:
        try:
            servers = parse_serverlist(fetch_text(src, timeout))
            status = "%d server(s) from %s" % (len(servers), src)
            try:
                os.makedirs(os.path.dirname(cache_path), exist_ok=True)
                with open(cache_path, "w", encoding="utf-8") as f:
                    json.dump(servers, f, indent=1)
            except OSError as ex:
                log.warning("could not write serverlist cache: %s", ex)
        except (OSError, ValueError, urllib.error.URLError) as ex:
            status = "server list unavailable (%s)" % ex
            try:
                with open(cache_path, "r", encoding="utf-8") as f:
                    servers = parse_serverlist(f.read())
                status += "; using the cached list (%d)" % len(servers)
            except (OSError, ValueError):
                status += "; no cached list"
    else:
        status = "no server list URL configured"
    return merge_default_server(servers), status


def merge_default_server(servers):
    out = [dict(DEFAULT_SERVER)]
    for s in servers:
        if (s["host"], s["port"]) == (DEFAULT_SERVER["host"], DEFAULT_SERVER["port"]):
            out[0] = dict(s, builtin=True)
        else:
            out.append(s)
    return out


def server_label(s):
    return "%s  (%s:%d)" % (s["name"], s["host"], s["port"])


# =============================================================================== lobby block
def build_lobby_block(host, port, id_a, id_b, token, account, password, resolve=True):
    """The 272-byte SFLOBBY_LOGININFO_DATA image. Same bytes as dflaunch.build_block (tested).
    host: DNS name or dotted IPv4 (resolved to IPv4 unless resolve=False, then it must be dotted)."""
    if not 0 <= port < 65536:
        raise ValueError("port out of range: %r" % port)
    for name, v in (("id_a", id_a), ("id_b", id_b)):
        if not 0 <= int(v) <= 0xFFFFFFFF:
            raise ValueError("%s out of range: %r" % (name, v))
    ip = socket.inet_aton(socket.gethostbyname(host) if resolve else host)
    blk = bytearray(BLOCK_SIZE)
    struct.pack_into("<I", blk, 0x00, LOBBY_MAGIC)
    struct.pack_into("<I", blk, 0x04, int(id_a))
    struct.pack_into("<I", blk, 0x08, int(id_b))
    struct.pack_into("<H", blk, 0x10, 2)          # sockaddr_in.sin_family = AF_INET
    struct.pack_into(">H", blk, 0x12, port)       # sin_port, network order (not read by the 1.0 client)
    blk[0x14:0x18] = ip                           # sin_addr, network order (read)
    struct.pack_into("<I", blk, 0x18, port)       # the port field the 1.0 client reads
    for off, size, s in ((0x1c, 44, token), (0x48, 132, account), (0xcc, 68, password)):
        b = s.encode("utf-8")[: size - 1]         # NUL-terminated: at most size-1 bytes
        blk[off:off + len(b)] = b
    return bytes(blk)


def describe_block(blk):
    """One safe line about a block (no password, no token)."""
    magic, id_a, id_b = struct.unpack_from("<III", blk, 0)
    ip = socket.inet_ntoa(blk[0x14:0x18])
    port = struct.unpack_from("<I", blk, 0x18)[0]
    acct = blk[0x48:0x48 + 132].split(b"\0", 1)[0].decode("utf-8", "replace")
    return "magic=0x%08x id_a=%d id_b(character)=%d frontend=%s:%d account=%r" % (magic, id_a, id_b, ip, port, acct)


class LobbyBlock:
    """Owns the named mapping + event. Create before the client starts, close after it exits.
    Names are parameters so the tests can use a private mapping and never touch the game's."""

    INVALID_HANDLE_VALUE = ctypes.c_void_p(-1).value
    PAGE_READWRITE = 0x04
    FILE_MAP_ALL_ACCESS = 0xF001F
    ERROR_ALREADY_EXISTS = 0xB7

    def __init__(self, mapping_name=MAPPING_NAME, event_name=EVENT_NAME):
        import ctypes.wintypes as wt
        self.mapping_name, self.event_name = mapping_name, event_name
        self.k32 = k32 = ctypes.WinDLL("kernel32", use_last_error=True)
        k32.CreateFileMappingA.restype = wt.HANDLE
        k32.CreateFileMappingA.argtypes = [wt.HANDLE, wt.LPVOID, wt.DWORD, wt.DWORD, wt.DWORD, wt.LPCSTR]
        k32.MapViewOfFile.restype = wt.LPVOID
        k32.MapViewOfFile.argtypes = [wt.HANDLE, wt.DWORD, wt.DWORD, wt.DWORD, ctypes.c_size_t]
        k32.CreateEventA.restype = wt.HANDLE
        k32.CreateEventA.argtypes = [wt.LPVOID, wt.BOOL, wt.BOOL, wt.LPCSTR]
        k32.SetEvent.argtypes = [wt.HANDLE]
        k32.UnmapViewOfFile.argtypes = [wt.LPCVOID]
        k32.CloseHandle.argtypes = [wt.HANDLE]
        self.h = self.view = self.ev = None
        self.existed_before = False
        self.image = None

    def open(self):
        k32 = self.k32
        self.h = k32.CreateFileMappingA(self.INVALID_HANDLE_VALUE, None, self.PAGE_READWRITE, 0, BLOCK_SIZE, self.mapping_name)
        if not self.h:
            raise OSError("CreateFileMappingA failed: %d" % ctypes.get_last_error())
        self.existed_before = ctypes.get_last_error() == self.ERROR_ALREADY_EXISTS
        self.view = k32.MapViewOfFile(self.h, self.FILE_MAP_ALL_ACCESS, 0, 0, BLOCK_SIZE)
        if not self.view:
            err = ctypes.get_last_error()
            self.close()
            raise OSError("MapViewOfFile failed: %d" % err)
        return self

    def write(self, blk):
        assert len(blk) == BLOCK_SIZE
        ctypes.memmove(self.view, blk, BLOCK_SIZE)
        self.image = bytes(blk)

    def signal(self):
        self.ev = self.k32.CreateEventA(None, True, False, self.event_name)
        if not self.ev:
            raise OSError("CreateEventA failed: %d" % ctypes.get_last_error())
        self.k32.SetEvent(self.ev)

    def read(self):
        return ctypes.string_at(self.view, BLOCK_SIZE)

    def changed_offsets(self):
        """Offsets the consumer changed since the last call (the client zeroes scratch fields when it has read the block)."""
        cur = self.read()
        if self.image is None or cur == self.image:
            return []
        changed = [i for i in range(BLOCK_SIZE) if cur[i] != self.image[i]]
        self.image = cur
        return changed

    def close(self):
        k32 = self.k32
        if self.view:
            k32.UnmapViewOfFile(self.view)
            self.view = None
        for attr in ("h", "ev"):
            h = getattr(self, attr)
            if h:
                k32.CloseHandle(h)
                setattr(self, attr, None)

    def __enter__(self):
        return self.open()

    def __exit__(self, *exc):
        self.close()


# =============================================================================== client command line
def build_java_command(install_dir, java_path=None, override_dir="", xmx="160m", xms="160m", extra_args=()):
    """Pure: (argv list, cwd). Mirrors dflaunch.py exactly:
      <root>/jre/bin/java.exe -Xmx160m -Xms160m -Djava.library.path=<root>/Build/All/Bin -cp <root>/Build/All/test1048.jar spenefett.SFMainClient
    with root written with forward slashes and cwd = root. override_dir, if given, is put first on -cp."""
    root = os.path.abspath(install_dir).replace("\\", "/")
    java = (java_path or bundled_java(root)).replace("\\", "/")
    cp = root + "/Build/All/test1048.jar"
    if override_dir:
        cp = os.path.abspath(override_dir).replace("\\", "/") + os.pathsep + cp
    cmd = [java, "-Xmx" + xmx, "-Xms" + xms] + list(extra_args) + [
        "-Djava.library.path=" + root + "/Build/All/Bin", "-cp", cp, MAIN_CLASS]
    return cmd, root


def client_env(install_dir, base=None):
    """The game client's environment: a copy of ours with SFBASE = the install folder.
    The native engine takes its data root from %SFBASE% + "\\Data\\Dev\\" (sfmiddleware FUN_00a95a10, sfjniutils
    FUN_100014b0); without SFBASE it would look in "\\Data\\Dev\\" at the root of the current drive, and an SFBASE
    left over from another install would load THAT install's data. So it is always set, never inherited."""
    env = dict(os.environ if base is None else base)
    for k in [k for k in env if k.upper() == "SFBASE"]:
        del env[k]
    env["SFBASE"] = os.path.abspath(install_dir)
    # [1.1.4] DPI aware like the launcher (the 2009 java.exe has no manifest for it): with Windows scaling at 125 %+ an
    # unaware client sees a scaled-down desktop (GetSystemMetrics), so borderless / large windows would not get the real
    # resolution and Windows would stretch the picture. The compatibility layer applies to this process tree only.
    layers = [k for k in env if k.upper() == "__COMPAT_LAYER"]
    cur = " ".join(env.pop(k) for k in layers).split()
    if "highdpiaware" not in [c.lower() for c in cur]:
        cur.append("HighDpiAware")
    env["__COMPAT_LAYER"] = " ".join(cur)
    return env


def command_from_settings(s):
    return build_java_command(s["install_dir"], s.get("java_path") or None, s.get("override_dir", ""),
                              s.get("xmx", "160m"), s.get("xms", "160m"), s.get("extra_java_args", []))


def check_install(s):
    """List of human-readable problems that would stop Play (empty = fine)."""
    probs = []
    root = s["install_dir"]
    java = java_path_for(s)
    if not os.path.isdir(root):
        probs.append("install dir not found: %s" % root)
    if not os.path.isfile(java):
        probs.append("java.exe not found: %s" % java)
    for rel in ("Build/All/test1048.jar", "Build/All/Bin/sfmiddleware.dll", "Build/All/Bin/client.xml"):
        if not os.path.isfile(os.path.join(root, rel.replace("/", os.sep))):
            probs.append("missing %s" % rel)
    if s.get("override_dir") and not os.path.isdir(s["override_dir"]):
        probs.append("override dir not found: %s" % s["override_dir"])
    return probs


class ClientSession:
    """Fill the lobby block, start the client hidden, keep the block alive until it exits.
    on_event(kind, text) is called from the watcher thread: kind in started|block|exited|error."""

    def __init__(self, settings, server, account, password, on_event, stdout_path=None, block_factory=LobbyBlock):
        self.s, self.server, self.account, self.password = settings, server, account, password
        self.on_event = on_event
        self.stdout_path = stdout_path or os.path.join(app_dir(), "client_stdout.log")
        self.block_factory = block_factory
        self.proc = None
        self.block = None
        self.returncode = None
        self.thread = None

    def lobby_bytes(self):
        s, srv = self.s, self.server
        return build_lobby_block(srv["host"], srv["port"], srv.get("id_a", s.get("id_a", 1)),
                                 srv.get("id_b", s.get("character_id", 0)), s.get("token", "TOKEN-A"),
                                 self.account, self.password)

    def command(self):
        """(argv, cwd) of the client; the 64-bit session (launcher_qt client64.py) builds its own."""
        return command_from_settings(self.s)

    def environment(self):
        return client_env(self.s["install_dir"])

    def start(self):
        blk = self.lobby_bytes()
        cmd, cwd = self.command()
        self.block = self.block_factory().open()
        try:
            self.block.write(blk)
            self.block.signal()
            log.info("lobby block written: %s existed_before=%s", describe_block(blk), self.block.existed_before)
            if self.block.existed_before:
                self.on_event("block", "warning: the lobby mapping already existed (another launcher or client is holding it)")
            flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
            os.makedirs(os.path.dirname(self.stdout_path), exist_ok=True)
            with open(self.stdout_path, "ab") as out:       # [L2-18] closed even when Popen raises
                out.write(("\n==== %s %s\n" % (time.strftime("%Y-%m-%d %H:%M:%S"), " ".join(cmd))).encode("utf-8"))
                out.flush()
                self.proc = subprocess.Popen(cmd, cwd=cwd, stdout=out, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                    creationflags=flags, env=self.environment())
            log.info("client started pid %d: %s (cwd %s)", self.proc.pid, " ".join(cmd), cwd)
            self.on_event("started", "client running (pid %d)" % self.proc.pid)
        except Exception:
            self.block.close()
            self.block = None
            raise
        self.thread = threading.Thread(target=self._watch, name="client-watch", daemon=True)
        self.thread.start()
        return self

    def _watch(self):
        try:
            while True:
                rc = self.proc.poll()
                if rc is not None:
                    self.returncode = rc
                    break
                ch = self.block.changed_offsets()
                if ch:
                    msg = "block changed by client at offsets: %s%s" % (ch[:16], " ..." if len(ch) > 16 else "")
                    log.info(msg)
                    self.on_event("block", msg)
                time.sleep(0.5)
        finally:
            self.block.close()
            log.info("client exited with code %s; lobby block released", self.returncode)
            self.on_event("exited", "exited with code %s" % self.returncode)

    def running(self):
        return self.proc is not None and self.proc.poll() is None


# =============================================================================== patching
def read_install_version(install_dir):
    try:
        with open(os.path.join(install_dir, ".patch_state.json"), "r", encoding="utf-8") as f:
            return json.load(f).get("version") or "unpatched"
    except (OSError, ValueError):
        return "unpatched"


def check_manifest_version(manifest_url, install_dir, timeout=30):
    """(remote_version, local_version, text). Fetches the whole manifest (it is what the patcher needs anyway)."""
    import patchlib as pl
    text = fetch_text(manifest_url, timeout) if manifest_url.startswith(("http://", "https://")) else None
    m = pl.load_manifest_text(text) if text is not None else pl.load_manifest_file(manifest_url)
    local = read_install_version(install_dir)
    remote = m["version"]
    if local == remote:
        msg = "up to date (%s, %d files)" % (remote, m["file_count"])
    else:
        msg = "update %s -> %s (%d files in manifest)" % (local, remote, m["file_count"])
    return remote, local, msg


class _LineWriter:
    """A file-like that hands complete lines to a callback (used to capture patch_client's prints)."""

    def __init__(self, cb):
        self.cb, self.buf = cb, ""

    def write(self, s):
        self.buf += s
        while "\n" in self.buf:
            line, self.buf = self.buf.split("\n", 1)
            self.cb(line)
        return len(s)

    def flush(self):
        if self.buf:
            self.cb(self.buf)
            self.buf = ""


_patch_lock = threading.Lock()


def parse_progress(line):
    """Progress fraction (0..1) from a patch_client output line, or None."""
    import re
    m = re.search(r"verified (\d+)/(\d+)", line)
    if m:
        return 0.5 * int(m.group(1)) / max(1, int(m.group(2)))
    m = re.search(r"(\d+)/(\d+) files, .* downloaded", line)
    if m:
        return 0.5 + 0.5 * int(m.group(1)) / max(1, int(m.group(2)))
    if line.startswith(("verified ", "verify ")) and " files in " in line:
        return 0.5
    if line.startswith(("downloaded ", "would download ", "install is now at", "nothing to do", "rollback ")):
        return 1.0
    return None


def run_patch_client(argv, on_line):
    """Run patch_client.main() in this thread with sys.argv/stdout swapped. Returns the exit code.
    Only one run at a time (process-wide argv/stdout). Never raises for patcher errors."""
    import patch_client
    with _patch_lock:
        old_argv, old_out, old_err = sys.argv, sys.stdout, sys.stderr
        w = _LineWriter(on_line)
        sys.argv = ["patch_client.py"] + list(argv)
        sys.stdout = sys.stderr = w
        try:
            try:
                rc = patch_client.main()
                rc = 0 if rc is None else int(rc)
            except SystemExit as ex:
                rc = ex.code if isinstance(ex.code, int) else (0 if ex.code is None else 2)
                if ex.code and not isinstance(ex.code, int):
                    on_line(str(ex.code))
            except Exception as ex:  # a bug or an unexpected I/O error: report, do not kill the GUI
                on_line("ERROR: %s: %s" % (type(ex).__name__, ex))
                log.exception("patch_client raised")
                rc = 1
            w.flush()
        finally:
            sys.argv, sys.stdout, sys.stderr = old_argv, old_out, old_err
    return rc


def patch_argv(s, mode, manifest_url=None):
    """argv for patch_client for mode in verify|update|dry-run|rollback|list-backups."""
    target = ["--target", s["install_dir"], "--workers", str(int(s.get("workers", 4)))]
    if mode == "rollback":
        return target + ["--rollback", "latest"]
    if mode == "list-backups":
        return target + ["--list-backups"]
    url = manifest_url or manifest_url_for(s)
    if not url:
        raise ValueError("no patch URL configured (Settings > Patch URL)")
    argv = [url] + target
    if mode == "verify":
        argv.append("--verify-only")
    elif mode == "dry-run":
        argv.append("--dry-run")
    elif mode == "update":
        if s.get("prune"):
            argv.append("--prune")
    else:
        raise ValueError("unknown patch mode %r" % mode)
    if url.startswith("https://") and s.get("tls_pin"):
        argv += ["--tls-pin", s["tls_pin"]]          # the server's own certificate (player_defaults.json -> settings)
    return argv


class PatchJob(threading.Thread):
    """Background patch run. on_line(text), on_progress(0..1), on_done(rc) are called from this thread."""

    def __init__(self, argv, on_line, on_progress=None, on_done=None):
        super().__init__(name="patch-job", daemon=True)
        self.argv, self.on_line, self.on_progress, self.on_done = argv, on_line, on_progress, on_done
        self.rc = None

    def _line(self, line):
        self.on_line(line)
        if self.on_progress:
            p = parse_progress(line)
            if p is not None:
                self.on_progress(p)

    def run(self):
        self.rc = run_patch_client(self.argv, self._line)
        if self.on_done:
            self.on_done(self.rc)


# =============================================================================== logging
def setup_logging(path=None):
    path = path or os.path.join(app_dir(), "launcher.log")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    h = logging.FileHandler(path, encoding="utf-8")
    h.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(message)s"))
    log.addHandler(h)
    log.setLevel(logging.INFO)
    return path


# =============================================================================== CLI
def main(argv=None):
    import argparse
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--settings", help="settings.json to use (default %s)" % settings_path())
    ap.add_argument("--print-command", action="store_true", help="print the java command line Play would run")
    ap.add_argument("--serverlist", action="store_true", help="fetch and print the server list")
    ap.add_argument("--check", action="store_true", help="compare the manifest version with the install")
    ap.add_argument("--block", action="store_true", help="hex-dump the lobby block for --host/--port/--account (nothing is mapped)")
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=21000)
    ap.add_argument("--account", default="tester")
    ap.add_argument("--password", default="")
    a = ap.parse_args(argv)
    s = load_settings(a.settings)
    if a.print_command:
        cmd, cwd = command_from_settings(s)
        print("cwd:", cwd)
        print(" ".join(cmd))
        for p in check_install(s):
            print("problem:", p)
    if a.serverlist:
        servers, status = load_serverlist(serverlist_url_for(s))
        print(status)
        for srv in servers:
            print("  " + server_label(srv) + ("  " + srv["description"] if srv.get("description") else ""))
    if a.check:
        url = manifest_url_for(s)
        print(check_manifest_version(url, s["install_dir"])[2] if url else "no patch URL configured")
    if a.block:
        blk = build_lobby_block(a.host, a.port, s["id_a"], s["character_id"], s["token"], a.account, a.password)
        print(describe_block(blk))
        for off in range(0, BLOCK_SIZE, 16):
            print("%04x  %s" % (off, blk[off:off + 16].hex(" ")))
    return 0


if __name__ == "__main__":
    sys.exit(main())
