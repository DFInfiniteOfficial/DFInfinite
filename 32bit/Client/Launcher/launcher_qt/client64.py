r"""Darkfall Infinite launcher - the 64-BIT client (GUI-free; design: DESIGN_64BIT.md; tests: test_client64.py).

One launcher plays both kinds of servers. A server says which client it needs in its /api/status "client" block:
  missing / no "type"             the 32-bit client (every server before launcher 1.2) - delivery.py as before
  {"type":"x64", "protocol":64048, "base":"x64-...", "base_sha256":..., "clients":["modern"]}   the 64-bit package
For a 64-bit server the launcher (always library mode - the 32-bit install folder has nothing to do with it):
  1. picks the variant: "modern" (Java client + Unity mirror player) or "classic" (the native renderer). The server lists what
     it allows ("clients"); the launcher hides Classic unless the setting x64_classic is on (owner 2026-10-30: only Modern is
     offered for now); the choice is remembered per server (x64_variants).
  2. syncs the server's 64-bit package from its /patch/ (manifest.json + manifest.sig.json, kind client64-manifest, OFFICIAL key
     only - it is all client code), core files + the chosen variant's files, into the shared content-addressed store
     (delivery.Library) and the server's play folder <library>\servers\<server>\client64\ (hard links), state64.json.
  3. signs in through the same account API, then starts the client from the play folder as the package's signed "launch"
     block says (Client64Session: the same 272-byte lobby block as the 32-bit client, token "df64").
"""
import ctypes
import os
import threading
import time

import launch_logic as L
import delivery as D
import dfi_content as DC
import dfi_client64 as C
import patchlib as PL

core = L.core

X64_DEFAULTS = {
    "x64_variants": {},            # "host:gameport" -> "modern" | "classic": the player's choice per 64-bit server
    "x64_classic": False,          # Classic offered at all (hidden until the owner turns it on; servers may still forbid it)
    "monitor": 0,                  # 64-bit client display: 0 = primary, N = Windows display number (display_mode / window_mode
                                   # are the 32-bit launcher's settings, shared)
}
for _k, _v in X64_DEFAULTS.items():
    core.DEFAULT_SETTINGS.setdefault(_k, _v)

PLAY_DIR = "client64"
STATE = "state64.json"
MAX_PATH = 259          # the game (Java class loading, natives) cannot open longer Windows paths


# =============================================================================================== what a server needs
def server_client(status):
    """{"type": "x86"} or {"type": "x64", "protocol", "base", "base_sha256", "clients": [variants the server allows]}."""
    c = (status or {}).get("client") if isinstance(status, dict) else None
    if not isinstance(c, dict) or c.get("type") != C.CLIENT_TYPE:
        return {"type": "x86"}
    try:
        proto = int(c.get("protocol"))
    except (TypeError, ValueError):
        proto = C.PROTOCOL
    cl = c.get("clients")
    clients = [v for v in C.VARIANTS if v in cl] if isinstance(cl, list) else list(C.DEFAULT_VARIANTS)
    sha = str(c.get("base_sha256") or "").lower()
    return {"type": "x64", "protocol": proto, "base": str(c.get("base") or "")[:100], "clients": clients,
            "base_sha256": sha if DC.SHA_RE.match(sha) else ""}


def is_x64(info):
    return bool(info) and info.get("type") == "x64"


def offered(s, info):
    """The variants this player can pick on this server: what the server allows and this launcher offers."""
    mine = ["modern"] + (["classic"] if s.get("x64_classic") else [])
    return [v for v in C.VARIANTS if v in (info or {}).get("clients", []) and v in mine]


def choose_variant(s, key, info):
    """(variant, message): the remembered choice for this server when it is still offered, else the first offered one;
    (None, why) when nothing can be played."""
    if info.get("protocol") != C.PROTOCOL:
        return None, ("This server needs a newer 64-bit client (protocol %s); update the launcher." % info.get("protocol"))
    opts = offered(s, info)
    if not opts:
        allowed = ", ".join(C.TITLES[v] for v in info.get("clients", [])) or "none"
        return None, "This 64-bit server allows: %s. This launcher offers 64-bit Modern only." % allowed
    v = (s.get("x64_variants") or {}).get(key)
    return (v if v in opts else opts[0]), ""


def remember_variant(s, key, variant):
    d = dict(s.get("x64_variants") or {})
    d[key] = variant
    s["x64_variants"] = d


X64_DISPLAY_MODES = ("windowed", "resizable", "maximized", "borderless", "fullscreen")


def display_env(s, modes=None):
    r"""The 64-bit client's display options for THIS launch (natives native_unity26 / native_display and newer; older ones
    ignore them), from the launcher's own Settings > Display - the same settings the 32-bit client uses: display_mode
    (windowed | borderless | fullscreen; "resizable" from the settings file), window_mode (WxH, fitted to the desktop as for
    the 32-bit client, launch_logic.plan_display) and monitor (0 = primary). Passed as DF64_DISPLAY_MODE / DF64_WINDOW_MODE /
    DF64_MONITOR (= tools\launch_client64.ps1 -DisplayOnce): the launcher's choice wins at every start, as it does for the
    32-bit client; the client's own userdata\display.properties is left alone. modes = (desktop, list_window_modes) for tests."""
    want = s.get("display_mode") or ""
    try:
        desktop, mlist = modes if modes is not None else L.list_window_modes()
        dm, size, _fs = L.plan_display(dict(s, display_mode=want if want in L.DISPLAY_MODES else ""), desktop, mlist)
        if want == "resizable":
            dm, size = "resizable", L.plan_display(dict(s, display_mode="windowed"), desktop, mlist)[1]
        elif want == "maximized":                 # fills the monitor's work area: no size
            dm, size = "maximized", ""
    except Exception as ex:  # noqa: BLE001 - no display information: the client's own saved choice
        core.log.info("64-bit display options not passed: %s", ex)
        return {}
    env = {"DF64_DISPLAY_MODE": dm}
    if dm not in ("borderless", "maximized") and size:
        env["DF64_WINDOW_MODE"] = size
    try:
        mon = int(s.get("monitor") or 0)
    except (TypeError, ValueError):
        mon = 0
    env["DF64_MONITOR"] = str(max(0, min(mon, 99)))
    return env


# =============================================================================================== the package
def fetch_package(lib, src):
    """(sha, manifest, files, version, launch) of src's 64-bit package; SyncError when there is none or it is not the
    owner's signed official build."""
    sig_raw = src.get("manifest.sig.json", 1 << 20, missing_ok=True)
    data = src.get("manifest.json", D.MAX_MANIFEST, missing_ok=True)
    if data is None:
        raise D.SyncError("%s publishes no 64-bit client (no patch root)" % src.name, "offline")
    if sig_raw is None:
        raise D.SyncError("REFUSED: the 64-bit client offered by %s is not signed" % src.name, "refused")
    try:
        sig = DC.parse_json_bytes(sig_raw, "the official signature")
        version = DC.verify_signed(data, sig, C.KIND)                 # the OFFICIAL key only, never a server's own key
        m = DC.parse_json_bytes(data, "the 64-bit client list")
        files = DC.check_base_manifest(m)
        launch = C.check_launch(m, files)
    except DC.Refused as ex:
        raise D.SyncError("REFUSED: the 64-bit client offered by %s is not the official signed build: %s" % (src.name, ex),
                          "refused")
    sha = __import__("hashlib").sha256(data).hexdigest()
    lib.base_packs[sha] = m.get("packs")
    cached = os.path.join(lib.root, "bases", "x64-%s.json" % sha)
    if not os.path.isfile(cached):
        with open(cached, "wb") as f:
            f.write(data)
    return sha, m, files, version, launch


def play_dir(s, addr):
    r"""(state folder, play folder). The play folder is SHORT (<library>\x64\<10 hex>): the package's deepest files
    (data\dev\dfdata\classes\...$...class, 168 characters) must stay under Windows' 260-character limit, which a folder
    named after the server inside the user profile already breaks (e2e 2026-10-30)."""
    import hashlib
    key = D.server_id("%s:%d" % (addr.host, addr.game_port))
    sdir = os.path.join(D.library_dir(s), "servers", key)
    return sdir, os.path.join(D.library_dir(s), "x64", hashlib.sha256(key.encode("utf-8")).hexdigest()[:10])


def too_long(play, files):
    """Package paths that would end up longer than MAX_PATH in this play folder."""
    n = len(os.path.abspath(play)) + 1
    return [rel for rel in files if n + len(rel) > MAX_PATH]


def sync_client64(s, addr, variant, progress_cb=None, cancel=None, verify=False, req=None):
    """Bring this server's 64-bit play folder to the package it publishes (core + variant). Installs it on the first PLAY."""
    lib = D.Library(D.library_dir(s))
    prog = D.Progress(progress_cb)
    prog.set("checking %s" % addr.host)
    src = D.server_source(addr, "patch/")
    try:
        sha, _m, files, version, launch = fetch_package(lib, src)
        if variant not in launch["variants"]:
            raise D.SyncError("%s does not offer the %s client" % (src.name, C.TITLES.get(variant, variant)), "mismatch")
        want = dict((rel, e) for rel, e in C.files_for(files, launch, variant).items() if not PL.is_user_file(rel))
        long_paths = too_long(play_dir(s, addr)[1], want)          # before any download
        if long_paths:
            raise D.SyncError("The library folder %s is too deep for the 64-bit client: %d game file(s) would get paths "
                              "longer than Windows allows (%d characters), e.g. %s. Choose a shorter library folder in "
                              "Settings." % (D.library_dir(s), len(long_paths), MAX_PATH + 1, long_paths[0][:80]), "refused")
        wanted = {}
        for rel, e in want.items():
            wanted.setdefault(e["sha256"], (e["size"], rel, [(src, "files/" + rel)], None))
        if verify:
            D.verify_store(lib, wanted, prog, cancel)
        downloaded = D.download_missing(lib, wanted, prog, cancel, packs=(D.pack_index(lib, sha, [src]), [src]))
    finally:
        src.close()
    sdir, play = play_dir(s, addr)
    os.makedirs(sdir, exist_ok=True)
    os.makedirs(play, exist_ok=True)
    if D._is_link(play) or D._is_link(sdir):
        raise D.SyncError("the play folder must not be a link / junction: %s" % play, "refused")
    old = D.load_json(os.path.join(sdir, STATE)) or {}
    old_files = old.get("files") or {}
    eff = dict((rel, e["sha256"]) for rel, e in want.items())
    prog.set("assembling the game folder", files_total=len(eff))
    checked = set()
    linked = copied = removed = 0
    for rel, h in sorted(eff.items()):
        if cancel is not None and cancel.is_set():
            raise D.SyncError("cancelled", "cancelled")
        t = D.safe_target(play, rel, checked)
        ok = False
        if old_files.get(rel) == h:
            try:
                ok = os.lstat(t).st_size == os.stat(lib.obj(h)).st_size
                if ok and verify:
                    ok = os.path.samefile(t, lib.obj(h)) or D._sha_file(t) == h
            except OSError:
                ok = False
        if not ok:
            how = lib.place(h, t, old_sha=old_files.get(rel))
            D._readonly(lib.obj(h))
            linked, copied = (linked + 1, copied) if how == "link" else (linked, copied + 1)
        prog.file_done()
    for rel, h in old_files.items():
        if rel not in eff and not PL.is_user_file(rel):
            t = os.path.join(play, *rel.split("/"))
            if os.path.lexists(t) and not D._is_link(t):
                D.remove_file(t)
                removed += 1
            if os.path.exists(lib.obj(h)):
                D._readonly(lib.obj(h))
    for w in launch["writable"]:                    # reports, tmp, userdata: the client writes there
        os.makedirs(D.safe_target(play, w + "/x", checked)[:-2], exist_ok=True)
    D.save_json(os.path.join(sdir, STATE), {"server": "%s:%d" % (addr.host, addr.game_port), "files": eff, "base_sha": sha,
                                            "base_version": version, "variant": variant, "launch": launch,
                                            "synced": int(time.time())})
    prog.set("cleaning up")
    gcn, gcb = lib.gc(lib.referenced())
    prog.set("done")
    return {"play": play, "client_type": "x64", "variant": variant, "launch": launch, "base_version": version, "base_sha": sha,
            "content_version": "", "partial": 0, "downloaded": downloaded, "linked": linked, "copied": copied,
            "removed": removed, "gc_files": gcn, "gc_bytes": gcb}


# =============================================================================================== launching
def _abs(play, rel):
    return os.path.join(play, *rel.split("/"))


def launch_problems64(play, launch, variant):
    probs = []
    nat = (launch["variants"].get(variant) or {}).get("natives") or launch["natives"]
    for rel in [launch["java"], nat + "/SFMiddleWare.dll"] + launch["classpath"]:
        if not os.path.exists(_abs(play, rel)):
            probs.append("missing %s" % rel)
    v = launch["variants"].get(variant)
    if v is None:
        probs.append("this package has no %s client" % variant)
    else:
        for rel in v["env_paths"].values():
            if not os.path.exists(_abs(play, rel)):
                probs.append("missing %s" % rel)
    return probs


def command64(play, launch, variant="modern"):
    java = _abs(play, launch["java"])
    nat = (launch["variants"].get(variant) or {}).get("natives") or launch["natives"]
    tmp, reports, natives = _abs(play, launch["tmp"]), _abs(play, launch["reports"]), _abs(play, nat)
    cp = ";".join(_abs(play, c) for c in launch["classpath"])
    argv = [java] + launch["jvm_args"] + ["-Djava.io.tmpdir=" + tmp, "-XX:ErrorFile=" + os.path.join(reports, "hs_err_pid%p.log"),
                                          "-Djava.library.path=" + natives, "-cp", cp] + launch["entry"]
    return argv, _abs(play, launch["cwd"])


CLEARED = ("SFBASE", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH", "JAVA_HOME")


def env64(play, launch, variant, s, base=None):
    """The client's environment: ours without any DF64_* / Java option variables, plus exactly the package's."""
    env = dict(os.environ if base is None else base)
    for k in list(env):
        if k.upper().startswith("DF64_") or k.upper() in CLEARED:
            del env[k]
    tmp = _abs(play, launch["tmp"])
    env["SFBASE"] = _abs(play, launch["sfbase"])
    env["TEMP"] = env["TMP"] = tmp
    v = launch["variants"][variant]
    env.update(launch["env"])
    env.update(v["env"])
    for k, rel in list(launch["env_paths"].items()) + list(v["env_paths"].items()):
        env[k] = _abs(play, rel)
    # the natives' rebuild64 root inside the play folder (DESIGN_64BIT.md "Blockers": the natives still use the folder
    # compiled in at build time; this is the value a runtime override should take)
    env["DF64_PORT_DIR"] = _abs(play, launch["cwd"])
    env.update(display_env(s))
    return env


class Client64Session(core.ClientSession):
    """The 64-bit client from a play folder: same lobby block and watcher as the 32-bit session, its own command line and
    environment; after the client exits, a mirror player IT started (child of its JVM, inside this play folder) is stopped."""

    def __init__(self, settings, addr, account, password, on_event, play, launch, variant, stdout_path=None, block_factory=None):
        kw = {"stdout_path": stdout_path}
        if block_factory is not None:
            kw["block_factory"] = block_factory
        super().__init__(settings, addr.server_entry(), account, password, on_event, **kw)
        self.play, self.launch, self.variant = play, launch, variant

    def command(self):
        return command64(self.play, self.launch, self.variant)

    def environment(self):
        return env64(self.play, self.launch, self.variant, self.s)

    def _watch(self):
        try:
            while self.proc.poll() is None:
                time.sleep(0.5)
            n = stop_own_mirrors(self.proc.pid, self.play)
            if n:
                core.log.info("stopped %d mirror player(s) left by the 64-bit client", n)
        except Exception as ex:  # noqa: BLE001
            core.log.info("mirror cleanup: %s", ex)
        super()._watch()


def make_session64(s, addr, account, password, character_id, on_event, r, block_factory=None):
    eff = dict(s, token=r["launch"]["token"], character_id=int(character_id), install_dir=r["play"])
    return Client64Session(eff, addr, account, password, on_event, r["play"], r["launch"], r["variant"],
                           stdout_path=os.path.join(L.log_dir_for(s), "client64_stdout.log"), block_factory=block_factory)


# ---------------------------------------------------------------------------------------- own child processes (Windows)
class _PE32(ctypes.Structure):
    _fields_ = [("dwSize", ctypes.c_uint32), ("cntUsage", ctypes.c_uint32), ("th32ProcessID", ctypes.c_uint32),
                ("th32DefaultHeapID", ctypes.c_size_t), ("th32ModuleID", ctypes.c_uint32), ("cntThreads", ctypes.c_uint32),
                ("th32ParentProcessID", ctypes.c_uint32), ("pcPriClassBase", ctypes.c_long), ("dwFlags", ctypes.c_uint32),
                ("szExeFile", ctypes.c_wchar * 260)]


def child_processes(parent_pid, name):
    """[(pid, full exe path)] of the processes named name whose parent is parent_pid (Windows; [] elsewhere)."""
    if os.name != "nt":
        return []
    k32 = ctypes.WinDLL("kernel32", use_last_error=True)
    k32.CreateToolhelp32Snapshot.restype = ctypes.c_void_p
    snap = k32.CreateToolhelp32Snapshot(2, 0)
    if not snap or snap == ctypes.c_void_p(-1).value:
        return []
    out = []
    try:
        pe = _PE32()
        pe.dwSize = ctypes.sizeof(_PE32)
        ok = k32.Process32FirstW(ctypes.c_void_p(snap), ctypes.byref(pe))
        while ok:
            if pe.th32ParentProcessID == parent_pid and pe.szExeFile.lower() == name.lower():
                out.append((pe.th32ProcessID, _image_path(k32, pe.th32ProcessID)))
            ok = k32.Process32NextW(ctypes.c_void_p(snap), ctypes.byref(pe))
    finally:
        k32.CloseHandle(ctypes.c_void_p(snap))
    return out


def _image_path(k32, pid):
    k32.OpenProcess.restype = ctypes.c_void_p
    h = k32.OpenProcess(0x1000, False, pid)             # PROCESS_QUERY_LIMITED_INFORMATION
    if not h:
        return ""
    try:
        buf = ctypes.create_unicode_buffer(1024)
        n = ctypes.c_uint32(1024)
        return buf.value if k32.QueryFullProcessImageNameW(ctypes.c_void_p(h), 0, buf, ctypes.byref(n)) else ""
    finally:
        k32.CloseHandle(ctypes.c_void_p(h))


def stop_own_mirrors(java_pid, play):
    """Terminate DFMirror.exe processes started by OUR client JVM from OUR play folder (never anybody else's player)."""
    root = os.path.normcase(os.path.abspath(play)) + os.sep
    n = 0
    for pid, exe in child_processes(java_pid, "DFMirror.exe"):
        if exe and os.path.normcase(os.path.abspath(exe)).startswith(root):
            k32 = ctypes.WinDLL("kernel32", use_last_error=True)
            k32.OpenProcess.restype = ctypes.c_void_p
            h = k32.OpenProcess(0x0001, False, pid)      # PROCESS_TERMINATE
            if h:
                try:
                    if k32.TerminateProcess(ctypes.c_void_p(h), 1):
                        n += 1
                finally:
                    k32.CloseHandle(ctypes.c_void_p(h))
    return n
