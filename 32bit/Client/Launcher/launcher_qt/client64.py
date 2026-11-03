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
     [1.2.1] at PLAY only the signed version fingerprint is fetched; when it names the installed manifest, a stat-only check
     of the play folder (dfi_fast_state.json) is enough - see sync_client64.
  3. signs in through the same account API, then starts the client from the play folder as the package's signed "launch"
     block says (Client64Session: the same 272-byte lobby block as the 32-bit client, token "df64").
"""
import ctypes
import hashlib
import json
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
def fetch_package(lib, src, known=None):
    r"""(sha, manifest, files, version, launch) of src's 64-bit package; SyncError when there is none or it is not the
    owner's signed official build. [1.2.1] known = a verified version fingerprint ({"version", "manifest_sha256"}): when the
    library already holds exactly those manifest bytes (bases\x64-<sha>.json, SHA-256 checked), they are used without
    downloading the manifest again - the official signature on the fingerprint vouches for them."""
    data = None
    if known:
        try:
            with open(os.path.join(lib.root, "bases", "x64-%s.json" % known["manifest_sha256"]), "rb") as f:
                data = f.read()
        except OSError:
            data = None
        if data is not None and hashlib.sha256(data).hexdigest() != known["manifest_sha256"]:
            data = None
    if data is not None:
        try:
            m = DC.parse_json_bytes(data, "the 64-bit client list")
            if str(m.get("version", "")) != known["version"]:
                raise DC.Refused("the cached manifest's version is not the fingerprint's")
            files = DC.check_base_manifest(m)
            launch = C.check_launch(m, files)
            version = known["version"]
        except DC.Refused as ex:
            core.log.info("64-bit: cached manifest not usable (%s) - downloading it", ex)
            data = None
    if data is None:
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
    sha = hashlib.sha256(data).hexdigest()
    lib.base_packs[sha] = m.get("packs")
    cached = os.path.join(lib.root, "bases", "x64-%s.json" % sha)
    if not os.path.isfile(cached):
        with open(cached + ".tmp", "wb") as f:
            f.write(data)
        os.replace(cached + ".tmp", cached)
    return sha, m, files, version, launch


# ---------------------------------------------------------------------------------------------- [1.2.1] fast up-to-date check
FAST = "dfi_fast_state.json"     # in the play folder: the installed fingerprint + (size, mtime) of every package file
FAST_FORMAT = 1


def fetch_fingerprint(src):
    """{"version", "manifest_sha256"} from src's signed version fingerprint (history/manifest_fingerprint.json, < 1 KB);
    None when the server publishes none (an older publisher: the full check as before). SyncError "refused" when one is
    there but is not exactly what the OFFICIAL key signed - never silently ignored."""
    data = src.get(C.FP_FILE, C.MAX_FP, missing_ok=True)
    if data is None:
        return None
    sig_raw = src.get(C.FP_SIG, 1 << 16, missing_ok=True)
    try:
        if sig_raw is None:
            raise DC.Refused("it is not signed")
        return C.check_fingerprint(data, DC.parse_json_bytes(sig_raw, "the fingerprint signature"))
    except DC.Refused as ex:
        raise D.SyncError("REFUSED: the 64-bit version fingerprint offered by %s is not the official signed one: %s"
                          % (src.name, ex), "refused")


def scan_stats(play):
    """{rel: (size, mtime_ns)} of every regular file under play. One directory listing per folder and no per-file system
    call: on Windows the size and time come with the listing (FindFirstFile data). Links / junctions are neither followed
    nor listed (a package file behind one counts as changed; the sync then refuses to write through it)."""
    out = {}
    stack = [(play, "")]
    while stack:
        d, pre = stack.pop()
        try:
            it = os.scandir(d)
        except OSError:
            continue
        with it:
            for e in it:
                try:
                    if e.is_symlink() or getattr(e, "is_junction", lambda: False)():
                        continue
                    if e.is_dir(follow_symlinks=False):
                        stack.append((e.path, pre + e.name + "/"))
                    elif e.is_file(follow_symlinks=False):
                        st = e.stat(follow_symlinks=False)
                        out[pre + e.name] = (st.st_size, st.st_mtime_ns)
                except OSError:
                    continue
    return out


def load_fast(play, variant):
    """The play folder's fast state when it is usable for this variant, else None."""
    st = D.load_json(os.path.join(play, FAST))
    if not isinstance(st, dict) or st.get("format") != FAST_FORMAT or st.get("variant") != variant:
        return None
    fp, files, launch = st.get("fingerprint"), st.get("files"), st.get("launch")
    if not isinstance(fp, dict) or not isinstance(files, dict) or not files or not isinstance(launch, dict) or \
            variant not in (launch.get("variants") or {}):
        return None
    return st


def _same(v, got):
    return got is not None and isinstance(v, list) and len(v) == 2 and got[0] == v[0] and got[1] == v[1]


def changed_files(fast, stats):
    """Package files whose size / time differ from the snapshot (missing ones included)."""
    return [rel for rel, v in fast["files"].items() if not _same(v, stats.get(rel))]


def save_fast(play, version, sha, variant, launch, rels, stats=None):
    """Atomic write of the fast state after a good install / update / verify (stats = a fresh scan_stats, else scanned)."""
    stats = scan_stats(play) if stats is None else stats
    obj = {"format": FAST_FORMAT, "fingerprint": {"version": version, "manifest_sha256": sha}, "variant": variant,
           "launch": launch, "saved": int(time.time()),
           "files": dict((rel, list(stats[rel]) if rel in stats else None) for rel in rels)}
    path = os.path.join(play, FAST)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, separators=(",", ":"))
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)


def drop_fast(play):
    try:
        os.remove(os.path.join(play, FAST))
    except OSError:
        pass


def play_dir(s, addr):
    r"""(state folder, play folder). The play folder is SHORT (<library>\x64\<10 hex>): the package's deepest files
    (data\dev\dfdata\classes\...$...class, 168 characters) must stay under Windows' 260-character limit, which a folder
    named after the server inside the user profile already breaks (e2e 2026-10-30)."""
    key = D.server_id("%s:%d" % (addr.host, addr.game_port))
    sdir = os.path.join(D.library_dir(s), "servers", key)
    return sdir, os.path.join(D.library_dir(s), "x64", hashlib.sha256(key.encode("utf-8")).hexdigest()[:10])


def too_long(play, files):
    """Package paths that would end up longer than MAX_PATH in this play folder."""
    n = len(os.path.abspath(play)) + 1
    return [rel for rel in files if n + len(rel) > MAX_PATH]


def _result(play, variant, launch, version, sha, **kw):
    r = {"play": play, "client_type": "x64", "variant": variant, "launch": launch, "base_version": version, "base_sha": sha,
         "content_version": "", "partial": 0, "downloaded": 0, "linked": 0, "copied": 0, "removed": 0, "gc_files": 0,
         "gc_bytes": 0, "fast": False, "rehashed": 0, "repaired": 0}
    r.update(kw)
    return r


def sync_client64(s, addr, variant, progress_cb=None, cancel=None, verify=False, req=None, expect_sha=""):
    """Bring this server's 64-bit play folder to the package it publishes (core + variant). Installs it on the first PLAY.
    [1.2.1] FAST CHECK (update speed only, not anti-cheat; the signatures stay strict):
      1. fetch only the signed version fingerprint (fetch_fingerprint); none = the full check exactly as before 1.2.1.
      2. it names the manifest this play folder was last synced to (dfi_fast_state.json) -> stat-only check of every
         package file against the saved (size, mtime); all equal = ready, nothing else is read or downloaded.
      3. some differ -> only those are hashed; wrong / missing ones are repaired (the manifest comes from the library's
         copy when the fingerprint names it, else from the server).
      4. another fingerprint -> the full manifest, but files unchanged on disk since the last sync and listed with the
         same SHA-256 are taken as they are: only changed / added files are fetched, obsolete ones removed as before.
    verify=True (UPDATE / Settings > Repair / a broken start) = the full hash check of every file, as before.
    expect_sha = the manifest SHA-256 the server's /api/status names: a fingerprint naming another one is stale (ignored)."""
    t0 = time.time()
    lib = D.Library(D.library_dir(s))
    prog = D.Progress(progress_cb)
    prog.set("checking %s" % addr.host)
    sdir, play = play_dir(s, addr)
    src = D.server_source(addr, "patch/")
    try:
        fp = None if verify else fetch_fingerprint(src)
        if fp and expect_sha and fp["manifest_sha256"] != expect_sha:
            core.log.info("64-bit: the fingerprint names manifest %s, the server runs %s - full check", fp["manifest_sha256"][:12],
                          expect_sha[:12])
            fp = None
        fast = load_fast(play, variant) if fp else None
        stats = scan_stats(play) if fast else None
        same_fp = bool(fast) and fast["fingerprint"] == fp
        if same_fp and not changed_files(fast, stats):
            core.log.info("64-bit: %s is up to date (fingerprint %s, %d files stat-checked in %.2f s)", fp["version"],
                          fp["manifest_sha256"][:12], len(fast["files"]), time.time() - t0)
            prog.set("done")
            return _result(play, variant, fast["launch"], fp["version"], fp["manifest_sha256"], fast=True,
                           seconds=time.time() - t0)
        sha, _m, files, version, launch = fetch_package(lib, src, known=fp if same_fp else None)
        if variant not in launch["variants"]:
            raise D.SyncError("%s does not offer the %s client" % (src.name, C.TITLES.get(variant, variant)), "mismatch")
        want = dict((rel, e) for rel, e in C.files_for(files, launch, variant).items() if not PL.is_user_file(rel))
        long_paths = too_long(play, want)          # before any download
        if long_paths:
            raise D.SyncError("The library folder %s is too deep for the 64-bit client: %d game file(s) would get paths "
                              "longer than Windows allows (%d characters), e.g. %s. Choose a shorter library folder in "
                              "Settings." % (D.library_dir(s), len(long_paths), MAX_PATH + 1, long_paths[0][:80]), "refused")
        old = D.load_json(os.path.join(sdir, STATE)) or {}
        old_files = old.get("files") or {}
        # [1.2.1] files unchanged on disk since the last good sync (fast state consistent with state64.json, same SHA-256)
        trusted, rehash = set(), []
        if fast and fast["fingerprint"].get("manifest_sha256") == old.get("base_sha") and old.get("variant") == variant:
            snap = fast["files"]
            for rel, e in want.items():
                if old_files.get(rel) != e["sha256"] or rel not in snap:
                    continue
                if _same(snap[rel], stats.get(rel)):
                    trusted.add(rel)
                else:
                    rehash.append(rel)
        bad = set()
        if rehash:                                  # stat changed: hash only these; a wrong one is repaired
            prog.set("checking %d changed file(s)" % len(rehash), files_total=len(rehash))
            for rel in rehash:
                t = os.path.join(play, *rel.split("/"))
                try:
                    good = not D._is_link(t) and os.path.isfile(t) and os.path.getsize(t) == want[rel]["size"] and \
                        D._sha_file(t) == want[rel]["sha256"]
                except OSError:
                    good = False
                if good:
                    trusted.add(rel)
                else:
                    bad.add(rel)
                    core.log.warning("64-bit: %s is damaged or missing - repairing it", rel[:160])
                prog.file_done()
        wanted = {}
        for rel, e in want.items():
            if rel not in trusted:
                wanted.setdefault(e["sha256"], (e["size"], rel, [(src, "files/" + rel)], None))
        if verify:
            D.verify_store(lib, wanted, prog, cancel)
        elif bad:                                   # a damaged hard-linked file IS its store object: check that too
            D.verify_store(lib, dict((want[rel]["sha256"], wanted[want[rel]["sha256"]]) for rel in bad), prog, cancel)
        downloaded = D.download_missing(lib, wanted, prog, cancel, packs=(D.pack_index(lib, sha, [src]), [src]))
    finally:
        src.close()
    os.makedirs(sdir, exist_ok=True)
    os.makedirs(play, exist_ok=True)
    if D._is_link(play) or D._is_link(sdir):
        raise D.SyncError("the play folder must not be a link / junction: %s" % play, "refused")
    drop_fast(play)                                 # rewritten below once the folder is complete again
    eff = dict((rel, e["sha256"]) for rel, e in want.items())
    prog.set("assembling the game folder", files_total=len(eff))
    checked = set()
    linked = copied = removed = 0
    for rel, h in sorted(eff.items()):
        if cancel is not None and cancel.is_set():
            raise D.SyncError("cancelled", "cancelled")
        if rel in trusted:
            prog.file_done()
            continue
        t = D.safe_target(play, rel, checked)
        ok = False
        if old_files.get(rel) == h and rel not in bad:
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
    save_fast(play, version, sha, variant, launch, eff)
    prog.set("cleaning up")
    gcn, gcb = lib.gc(lib.referenced())
    prog.set("done")
    return _result(play, variant, launch, version, sha, downloaded=downloaded, linked=linked, copied=copied, removed=removed,
                   gc_files=gcn, gc_bytes=gcb, rehashed=len(rehash), repaired=len(bad), seconds=time.time() - t0)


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
