r"""Darkfall Infinite launcher (Qt) - the GUI-free logic on top of Source\launcher_gui\launcher_core.py.

launcher_core.py stays the single source of truth for the settings file, DPAPI, the 272-byte lobby block, the
java command line, ClientSession and PatchJob. This module only adds what the new launcher needs on top:
  * extra settings keys (server address, port overrides, window size, log folder, ...)
  * server address parsing ("host" / "host:port" -> game port, web/account/patch port)
  * the New UI override class folder (always in front of the jar; [1.1.2] there is no classic / plain choice any more)
  * the dflaunch-style window size (registry + per-character persistence), without sys.exit
  * a live byte/file counter around patch_client (speed + file counts for the progress bar)
  * install discovery and the player-package first-run setup for the frozen exe
Standard library only (no Qt in here); tested by test_launcher_qt.py.
"""
import glob
import json
import logging
import os
import re
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
FROZEN = bool(getattr(sys, "frozen", False))
# dev tree: Launcher\launcher_gui, Launcher\launcher, Client\Patcher, Server\tools\player_package next to this folder;
# frozen: PyInstaller bundles the modules themselves
for _rel in ("../launcher_gui", "../../Patcher", "../launcher", "../../../Server/tools/player_package"):
    _p = os.path.normpath(os.path.join(HERE, _rel))
    if os.path.isdir(_p) and _p not in sys.path:
        sys.path.insert(0, _p)

import launcher_core as core  # noqa: E402
import tlspin  # noqa: E402  (Client/Patcher/tlspin.py: https with the server's pinned certificate)

log = core.log

# [1.1.2] fresh-PC proof on the owner's PC: DFI_FRESH_PC_SIMULATION=1 hides the owner's dev game folder (core.DEFAULT_INSTALL,
# the workspace's Client\Game), so the launcher behaves exactly as on a PC where that folder does not exist
# (docs/DELIVERY.md "Launcher 1.1.2")
if os.environ.get("DFI_FRESH_PC_SIMULATION") == "1":
    core.DEFAULT_INSTALL = os.path.join(os.environ.get("LOCALAPPDATA") or HERE, "DFI_no_dev_tree_here")
    core.DEFAULT_SETTINGS["install_dir"] = core.DEFAULT_INSTALL
core.DEFAULT_SETTINGS.setdefault("launcher_music", False)   # [1.1.9] Settings > Launcher music (off until the player turns it on)

GAME_PORT = 21000
WEB_PORT_OFFSET = 80          # 21000 -> 21080 (the web gate over plain HTTP: clan web for the game's browser, status, patches)
HTTPS_PORT_OFFSET = 443       # 21000 -> 21443 (the same web gate over HTTPS: account API + patches; passwords only go here)
DEFAULT_ADDRESS = "127.0.0.1"

QT_DEFAULTS = {
    "server_address": DEFAULT_ADDRESS,   # host or host:port (game port)
    "game_port_override": 0,             # 0 = from the address / 21000
    "web_port_override": 0,              # 0 = game port + 80
    "patch_url_override": "",            # "" = https://<host>:<https>/patch/ (http://<host>:<web>/patch/ with use_https off)
    "https_port_override": 0,            # 0 = game port + 443
    "use_https": True,                   # account API + patches over HTTPS (the server's own certificate, pinned)
    "tls_pin": "",                       # SHA-256 of the server certificate; "" = trust on first use (known_servers.json)
    "display_mode": "",                  # [1.1.4] borderless | windowed | fullscreen; "" = from the two keys below
                                         # (what an older launcher chose), else borderless - see display_mode_of
    "window_mode": "",                   # windowed / fullscreen size "WxH" or "WxH@Hz"; "" = the best one
    "window_fullscreen": False,
    "character_override": 0,             # 0 = ask (picker); else this character id is always used
    "log_dir": "",                       # "" = the launcher's app folder
    "verify_only": False,                # UPDATE only checks the files
}
for _k, _v in QT_DEFAULTS.items():
    core.DEFAULT_SETTINGS.setdefault(_k, _v)

load_settings = core.load_settings
save_settings = core.save_settings
protect_password = core.protect_password
unprotect_password = core.unprotect_password


# =============================================================================== address
class ServerAddress:
    def __init__(self, host, game_port, web_port, patch_url_override="", https_port=0, use_https=True, tls_pin=""):
        self.host, self.game_port, self.web_port = host, int(game_port), int(web_port)
        self.patch_url_override = patch_url_override
        self.https_port = int(https_port) or (self.game_port + HTTPS_PORT_OFFSET)
        self.use_https = bool(use_https)
        self.tls_pin = tlspin.normalize(tls_pin)

    @property
    def api_base(self):
        """The account API (passwords): HTTPS unless use_https is off (then only a test/LAN gate without TLS works)."""
        if self.use_https:
            return "https://%s:%d/" % (self.host, self.https_port)
        return "http://%s:%d/" % (self.host, self.web_port)

    @property
    def plain_base(self):
        return "http://%s:%d/" % (self.host, self.web_port)

    def opener(self):
        """urllib opener that checks the server certificate against this server's identity record ([1.1.8] identity.py:
        remembered on first use, a change raises identity.IdentityChanged)."""
        import identity
        return tlspin.build_opener(checker=identity.checker_for(self))

    def api(self, timeout=8.0):
        from api_client import ApiClient
        return ApiClient(self.api_base, timeout=timeout, opener=self.opener())

    @property
    def patch_url(self):
        u = self.patch_url_override or (self.api_base + "patch/")
        return u if u.endswith("/") or not u.startswith(("http://", "https://")) else u + "/"

    @property
    def manifest_url(self):
        return core.join_url(self.patch_url, "manifest.json")

    def server_entry(self):
        """The dict ClientSession expects (name/host/port)."""
        return {"name": "%s:%d" % (self.host, self.game_port), "host": self.host, "port": self.game_port}

    def __repr__(self):
        return "ServerAddress(%s game %d web %d https %d%s)" % (self.host, self.game_port, self.web_port, self.https_port,
                                                                "" if self.use_https else " (https off)")


def known_servers_file():
    return os.path.join(core.app_dir(), "known_servers.json")


_HOST_RE = re.compile(r"^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)*$")


def parse_address(text, game_port_override=0, web_port_override=0, patch_url_override="", https_port_override=0,
                  use_https=True, tls_pin=""):
    """'host' | 'host:port' (port = the game/Frontend port) -> ServerAddress. Raises ValueError with a user message."""
    t = (text or "").strip()
    t = re.sub(r"^[a-zA-Z]+://", "", t).split("/", 1)[0]
    if not t:
        raise ValueError("Enter a server address (for example 127.0.0.1 or play.example.org).")
    port = None
    if t.count(":") == 1:
        t, p = t.split(":")
        if not p.isdigit() or not 0 < int(p) < 65536:
            raise ValueError("The port after ':' must be a number from 1 to 65535.")
        port = int(p)
    elif ":" in t:
        raise ValueError("IPv6 addresses are not supported by the game; use an IPv4 address or a host name.")
    if len(t) > 253 or not _HOST_RE.match(t):
        raise ValueError("'%s' is not a valid host name or IPv4 address." % t)
    game = int(game_port_override) or port or GAME_PORT
    web = int(web_port_override) or (game + WEB_PORT_OFFSET)
    https = int(https_port_override or 0) or (game + HTTPS_PORT_OFFSET)
    for n, v in (("game", game), ("web", web), ("HTTPS", https)):
        if not 0 < v < 65536:
            raise ValueError("The %s port %d is out of range." % (n, v))
    if tls_pin and not tlspin.normalize(tls_pin):
        raise ValueError("The certificate pin must be 64 hex characters (SHA-256) or empty.")
    return ServerAddress(t, game, web, patch_url_override, https, use_https, tls_pin)


def address_from_settings(s):
    return parse_address(s.get("server_address", ""), s.get("game_port_override", 0), s.get("web_port_override", 0),
                         s.get("patch_url_override", ""), s.get("https_port_override", 0), s.get("use_https", True),
                         s.get("tls_pin", ""))


# =============================================================================== validation (same rules as the API)
USER_RE = re.compile(r"^[A-Za-z0-9_]{3,16}$")
EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
PASSWORD_MIN = 8
PASSWORD_MAX = 64     # the lobby block holds 67 UTF-8 bytes of password; keep a margin


def validate_username(u):
    if not u:
        return "Enter a username."
    if not USER_RE.match(u):
        return "Username: 3-16 characters, letters, digits and underscore only."
    return ""


def validate_password(p, confirm=None):
    if not p:
        return "Enter a password."
    if len(p) < PASSWORD_MIN:
        return "Password: at least %d characters." % PASSWORD_MIN
    if len(p.encode("utf-8")) > PASSWORD_MAX:
        return "Password: at most %d characters." % PASSWORD_MAX
    if confirm is not None and p != confirm:
        return "The two passwords do not match."
    return ""


def validate_email(e):
    if e and not EMAIL_RE.match(e):
        return "That e-mail address does not look right (or leave it empty)."
    return ""


# =============================================================================== install / New UI
def is_install(d):
    return bool(d) and os.path.isfile(os.path.join(d, "Build", "All", "test1048.jar"))


def find_install_near(start, levels=3):
    """The install root at or above `start` (the player package keeps the exe in <root>\\Launcher\\...). [1.1.5] The
    launcher's own folders (launcher_owned: its exe folder, <home>\\versions\\<v>) never count, even with game files in them."""
    d = os.path.abspath(start)
    for _ in range(levels + 1):
        if (is_install(d) or os.path.isfile(os.path.join(d, "Build", "All", "Bin", "client.xml.template"))) \
                and not launcher_owned(d):
            return d
        parent = os.path.dirname(d)
        if parent == d:
            break
        d = parent
    return None


def exe_dir():
    return os.path.dirname(os.path.abspath(sys.executable if FROZEN else __file__))


def launcher_home_of(exe_folder):
    """The folder that holds the launcher (and its versions\\): the parent of the exe folder, or two up from versions\\<v>."""
    parent = os.path.dirname(os.path.abspath(exe_folder))
    if os.path.basename(parent).lower() == "versions":
        return os.path.dirname(parent)
    return parent


def _under(d, root):
    d, root = os.path.normcase(os.path.abspath(d)), os.path.normcase(os.path.abspath(root))
    return d == root or d.startswith(root.rstrip("\\/") + os.sep)


def launcher_owned(d):
    """[1.1.5] True for a folder at or under the running launcher's own exe folder or <home>\\versions\\ (where self-updates
    live). Such a folder is never a game install: launchers up to 1.1.4 could patch the whole game into versions\\<v>\\
    (Advanced > Install folder with no folder set = the patcher's --target "" = the working directory = versions\\<v>)."""
    if not d:
        return False
    ed = exe_dir()
    return _under(d, ed) or _under(d, os.path.join(launcher_home_of(ed), "versions"))


def usable_install(d):
    """A real game install the launcher may run and patch: has the game jar and is not one of the launcher's own folders."""
    return is_install(d) and not launcher_owned(d)


def patch_target_problem(s):
    """[1.1.5] Why the install-folder patcher must not run on s["install_dir"] ('' = fine): never an empty target (that was
    the working directory), never the launcher's own folders, and for a player launcher (frozen) only a real game install
    (a launcher-only player has no install folder: UPDATE syncs the library instead)."""
    d = (s.get("install_dir") or "").strip()
    if not d:
        return "No install folder is set (Advanced > Install folder) - nothing to update."
    if launcher_owned(d):
        return "%s is the launcher's own folder, not a game install - game files are never written there." % d
    if FROZEN and not is_install(d):
        return "%s is not a Darkfall Infinite install (no Build\\All\\test1048.jar) - choose Library in Advanced." % d
    return ""


def _nonempty_dir(d):
    try:
        return os.path.isdir(d) and bool(os.listdir(d))
    except OSError:
        return False


# [1.1.2] owner: "The game should only run with the New UI, never the classic option." There is no UI choice any more:
# every start puts the New UI class folder in front of the jar, and a missing one is a launch problem (never a classic start).
LEGACY_UI_KEYS = ("ui_choice", "ui_choice_explicit")      # settings keys of launchers up to 1.1.1 (dropped)


def dev_ui_dir(install):
    """The owner's dev tree keeps the New UI sources beside the game folder: <install>\\..\\Source\\override_ui."""
    return os.path.join(os.path.dirname(os.path.normpath(install)), "Source", "override_ui") if install else ""


def ui_dir_candidates(install):
    """Where the New UI classes live: the owner's dev tree (Client\\Source\\override_ui) first; the signed official base and the
    player package ship them (without the admin window) as <install>\\override."""
    return [c for c in (dev_ui_dir(install), os.path.join(install, "override")) if c]


def resolve_override_dir(install):
    """-> (New UI class folder, '') or ('', problem text). Never '' without a problem: the game does not start classic."""
    cands = ui_dir_candidates(install or "")
    for c in cands:
        if _nonempty_dir(c):
            return c, ""
    log.info("New UI class folder not found (looked for %s)", " / ".join(cands))
    return "", "the New UI files are missing (no override folder in the game folder)"


# =============================================================================== window size (dflaunch --window)
def _dflaunch():
    import dflaunch
    return dflaunch


def list_window_modes():
    """-> (desktop (w, h), [(w, h, max_hz, windowed_ok), ...]) of the primary display, sorted large first.
    Same list the game validates against (Source/notes/client_window_size.md 3d)."""
    desktop, modes = _dflaunch().display_modes()
    out = []
    for (w, h), hz in modes.items():
        out.append((w, h, max(hz), w < desktop[0] and h < desktop[1]))
    out.sort(key=lambda m: (-m[0] * m[1], -m[0]))
    return desktop, out


def parse_mode(text):
    m = re.fullmatch(r"\s*(\d+)\s*[xX]\s*(\d+)\s*(?:@\s*(\d+))?\s*", text or "")
    if not m:
        raise ValueError("bad size %r - use WIDTHxHEIGHT or WIDTHxHEIGHT@HZ" % (text,))
    return int(m.group(1)), int(m.group(2)), int(m.group(3) or 0)


def apply_window_mode(mode, fullscreen, reg_key=None, persist_glob=None, modes=None, borderless=False):
    """dflaunch.apply_window_size without sys.exit/print: validate against the adapter list and the strict
    smaller-than-desktop rule, then write HKCU\\<reg_key> Width/Height/FullScreen and MEMBER_VIDEO_RESOLUTION /
    _FULLSCREEN in every gui_manager_persistence.xml (one-time .orig backup each). Returns a list of messages;
    raises ValueError when the size would not work. reg_key / persist_glob / modes are parameters for the tests.
    borderless=True: windowed at exactly the desktop size, which the patched sfmiddleware.dll draws without a frame
    (Source/notes/client_window_size.md section 6); written as Width/Height = desktop, FullScreen = 0."""
    import winreg
    dl = _dflaunch()
    w, h, hz = parse_mode(mode)
    desktop, adapter = modes if modes is not None else dl.display_modes()
    if (w, h) not in adapter:
        raise ValueError("%dx%d is not a display mode of this graphics adapter; the game would fall back to 1024x768." % (w, h))
    if borderless:
        if fullscreen or (w, h) != tuple(desktop):
            raise ValueError("borderless is always the %dx%d desktop size, windowed." % tuple(desktop))
    elif not fullscreen and not (w < desktop[0] and h < desktop[1]):
        raise ValueError("%dx%d windowed must be smaller than the %dx%d desktop in both directions." % (w, h, desktop[0], desktop[1]))
    if hz == 0:
        hz = max(adapter[(w, h)])
    reg_key = reg_key or dl.REG_KEY
    msgs = []
    key = winreg.CreateKeyEx(winreg.HKEY_CURRENT_USER, reg_key, 0, winreg.KEY_READ | winreg.KEY_WRITE)
    try:
        winreg.SetValueEx(key, "Width", 0, winreg.REG_DWORD, w)
        winreg.SetValueEx(key, "Height", 0, winreg.REG_DWORD, h)
        winreg.SetValueEx(key, "FullScreen", 0, winreg.REG_DWORD, 1 if fullscreen else 0)
    finally:
        winreg.CloseKey(key)
    msgs.append("registry HKCU\\%s = %dx%d %s" % (reg_key, w, h, "fullscreen" if fullscreen else
                                                 ("borderless" if borderless else "windowed")))
    for path in dl.persist_files(persist_glob or dl.PERSIST_GLOB):     # [settings 2026-10-23] + the srv-* copies
        changed, old_res, _old_fs = dl.patch_persistence_file(path, w, h, hz, fullscreen)
        if changed:
            msgs.append("%s: %s -> %dx%d@%d" % (path, old_res, w, h, hz))
    return msgs


DISPLAY_MODES = ("windowed", "borderless", "fullscreen")          # what the 32-bit client can do
# [1.2] the Settings choices (the 64-bit client also has resizable and maximized; the 32-bit client opens those as "windowed")
DISPLAY_CHOICES = ("windowed", "resizable", "maximized", "borderless", "fullscreen")
# the borderless helper the patch tool puts into sfmiddleware.dll (Source/tools/patch_sfmiddleware_borderless.py, part C):
# its file offset and first bytes; test_launcher_qt checks they equal the tool's
BORDERLESS_HELPER_OFFSET = 0xb59a60
BORDERLESS_HELPER_HEAD = bytes.fromhex("8b0833c085c974463881ec010000743c5251e800000000")


def display_mode_of(s):
    """borderless | windowed | fullscreen. An explicit display_mode wins; settings of an older launcher (no display_mode)
    keep what they chose there: a fullscreen size -> fullscreen, a window size -> windowed, nothing -> borderless."""
    m = s.get("display_mode") or ""
    if m in DISPLAY_MODES:
        return m
    if m in ("resizable", "maximized"):          # [1.2] 64-bit choices: a normal framed window for the 32-bit client
        return "windowed"
    if s.get("window_mode"):
        return "fullscreen" if s.get("window_fullscreen") else "windowed"
    return "borderless"


def display_choice(s):
    """[1.2] the Settings choice as saved (any of DISPLAY_CHOICES); display_mode_of() is what the 32-bit client gets."""
    m = s.get("display_mode") or ""
    return m if m in DISPLAY_CHOICES else display_mode_of(s)


def sizes_for(display_mode, desktop, modes):
    """The sizes the resolution list offers for a display mode: [(w, h, max_hz), ...] large first.
    modes = list_window_modes()[1]. borderless: only the desktop; windowed: strictly smaller than the desktop (the
    engine's rule for a framed window); fullscreen: every adapter size."""
    if display_mode == "borderless":
        hz = [m[2] for m in modes if (m[0], m[1]) == tuple(desktop)]
        return [(desktop[0], desktop[1], hz[0] if hz else 0)]
    if display_mode == "windowed":
        return [(w, h, hz) for w, h, hz, ok in modes if ok]
    return [(w, h, hz) for w, h, hz, _ok in modes]


def plan_display(s, desktop, modes):
    """-> (display_mode, "WxH", fullscreen) that the launcher writes before the game starts. A saved size that does not
    fit the mode (another monitor, a size of the other mode) falls back to the best size of that mode:
    windowed -> the largest window, fullscreen -> the desktop size."""
    dm = display_mode_of(s)
    sizes = sizes_for(dm, desktop, modes)
    if dm == "borderless" or not sizes:
        return "borderless", "%dx%d" % tuple(desktop), False
    have = ["%dx%d" % (w, h) for w, h, _hz in sizes]
    want = (s.get("window_mode") or "").split("@")[0].replace(" ", "")
    if want not in have:
        full = "%dx%d" % tuple(desktop)
        want = full if dm == "fullscreen" and full in have else have[0]
    return dm, want, dm == "fullscreen"


# (reg_key, persist_glob) used instead of the game's real registry key / character folders when set (the tests)
DISPLAY_TARGET_OVERRIDE = None


def apply_display(s, reg_key=None, persist_glob=None, modes=None):
    """Write the display mode of the settings into both stores of the game (registry + every character's video options),
    so the in-game Options > Video values that login re-applies agree with it. modes: (desktop, {(w, h): [hz]}) as
    dflaunch.display_modes() returns it (tests). Returns (display_mode, messages)."""
    if DISPLAY_TARGET_OVERRIDE and reg_key is None and persist_glob is None:
        reg_key, persist_glob = DISPLAY_TARGET_OVERRIDE
    desktop, adapter = modes if modes is not None else _dflaunch().display_modes()
    listed = [(w, h, max(hz), w < desktop[0] and h < desktop[1]) for (w, h), hz in adapter.items()]
    listed.sort(key=lambda m: (-m[0] * m[1], -m[0]))
    dm, size, fullscreen = plan_display(s, desktop, listed)
    if dm == "borderless" and tuple(desktop) not in adapter:      # never seen; the game then keeps its own size
        return dm, ["the desktop %dx%d is not an adapter mode - nothing written" % tuple(desktop)]
    return dm, apply_window_mode(size, fullscreen, reg_key, persist_glob, (desktop, adapter), borderless=(dm == "borderless"))


def borderless_supported(install):
    """True when the install's sfmiddleware.dll carries the borderless patch (without it a desktop-size window falls back
    to the largest framed window, Source/notes/client_window_size.md section 6); None when it cannot be read."""
    try:
        with open(os.path.join(install, "Build", "All", "Bin", "sfmiddleware.dll"), "rb") as fh:
            fh.seek(BORDERLESS_HELPER_OFFSET)
            return fh.read(len(BORDERLESS_HELPER_HEAD)) == BORDERLESS_HELPER_HEAD
    except OSError:
        return None


# =============================================================================== settings helpers
def log_dir_for(s):
    return s.get("log_dir") or core.app_dir()


def setup_logging(s):
    path = os.path.join(log_dir_for(s), "launcher.log")
    for h in list(log.handlers):
        if isinstance(h, logging.FileHandler):
            log.removeHandler(h)
            h.close()
    return core.setup_logging(path)


def first_run_defaults(s):
    """Fill gaps from the install the exe sits in (player package) and from its player_defaults.json."""
    changed = False
    near = find_install_near(exe_dir()) if FROZEN else None
    # the exe of a player package belongs to that install (setup_player.py forces the same); elsewhere only fill a gap
    is_package = bool(near) and os.path.isfile(os.path.join(near, "Build", "All", "Bin", "client.xml.template"))
    if near and os.path.normcase(near) != os.path.normcase(s.get("install_dir", "")) and \
            (is_package or not is_install(s.get("install_dir", ""))):
        s["install_dir"] = near
        changed = True
    # [1.1.2] the launcher-only download (no install around the exe) with settings of an older run: an install_dir that is
    # not a dev tree (e.g. a full player package the player extracted and ran before, <Downloads>\DarkfallInfinite-
    # full\DarkfallInfinite) is dropped, so the official signed files come into the library (owner: the zip is the path)
    # [1.1.5] an install folder inside the launcher's own folder (versions\<v>\ half filled by the old patcher) is never used
    if FROZEN and s.get("install_dir") and launcher_owned(s["install_dir"]):
        log.info("first run: dropping the install folder %s (the launcher's own folder; library mode)", s["install_dir"])
        s["install_dir"] = ""
        if s.get("delivery_mode") == "install":
            s["delivery_mode"] = "auto"
        changed = True
    # [1.1.5] "Install folder" chosen without a real install (Lee 2026-10-23: install_dir "" + delivery_mode install made
    # UPDATE run the patcher into the working directory = versions\<v>\): back to auto (= library for the launcher download)
    if FROZEN and not near and s.get("delivery_mode") == "install" and not usable_install(s.get("install_dir", "")):
        s["delivery_mode"] = "auto"
        changed = True
    if FROZEN and not near and s.get("install_dir") and not is_dev_tree(s["install_dir"]):
        log.info("first run: dropping the install folder %s of an older run (library mode)", s["install_dir"])
        s["install_dir"] = ""
        if s.get("delivery_mode") == "install":
            s["delivery_mode"] = "auto"
        if s.get("patch_url_override"):                 # the old package's patch URL belonged to that install
            s["patch_url_override"] = ""
        changed = True
    pd = core.DEFAULT_SETTINGS
    defaults_file = os.path.join(s.get("install_dir", ""), "player_defaults.json")
    if s.get("install_dir") and s.get("server_address", DEFAULT_ADDRESS) == pd["server_address"] and os.path.isfile(defaults_file):
        try:
            with open(defaults_file, "r", encoding="utf-8") as f:
                d = json.load(f)
            host, port = str(d.get("server_host") or ""), int(d.get("server_port") or GAME_PORT)
            if host and host != s.get("server_address"):
                s["server_address"] = host if port == GAME_PORT else "%s:%d" % (host, port)
                changed = True
            # a package built with its own --patch-url (not the web gate's /patch/) pre-fills Advanced > Patch URL
            web = int(d.get("web_port") or port + WEB_PORT_OFFSET)
            if web != port + WEB_PORT_OFFSET and not s.get("web_port_override"):
                s["web_port_override"] = web
                changed = True
            hp = int(d.get("https_port") or port + HTTPS_PORT_OFFSET)
            if hp != port + HTTPS_PORT_OFFSET and not s.get("https_port_override"):
                s["https_port_override"] = hp
                changed = True
            pin = tlspin.normalize(str(d.get("tls_pin") or ""))
            if pin and not s.get("tls_pin"):
                s["tls_pin"] = pin
                changed = True
            pu = str(d.get("patch_url") or "")
            if host and pu and not s.get("patch_url_override") and \
                    pu not in ("http://%s:%d/patch/" % (host, web), "https://%s:%d/patch/" % (host, hp)):
                s["patch_url_override"] = pu
                changed = True
        except (OSError, ValueError):
            pass
    # [1.1.2] no UI choice any more (always the New UI): drop what launchers up to 1.1.1 stored
    for k in LEGACY_UI_KEYS:
        if k in s:
            s.pop(k)
            changed = True
    # [1.1.1] a frozen launcher on another PC: the owner's dev path is not an install there (it is only a default)
    if FROZEN and core.DEFAULT_INSTALL and os.path.normcase(s.get("install_dir", "")) == os.path.normcase(core.DEFAULT_INSTALL) \
            and not is_install(core.DEFAULT_INSTALL):
        s["install_dir"] = ""
        changed = True
    # [1.1.9] no server is preselected any more: the launcher opens on the server list (every server the same)
    # [1.1.2] settings of older launchers store the official source's URL + pin: with the built-in URL, the built-in pin
    # wins; and the official server itself is always checked against that pin (a stale pin from an old package would
    # refuse every login)
    d_url, d_pin = pd.get("official_url"), tlspin.normalize(str(pd.get("official_pin") or ""))
    if d_url and d_pin and s.get("official_url") == d_url and tlspin.normalize(str(s.get("official_pin") or "")) != d_pin:
        s["official_pin"] = d_pin
        changed = True
    # [1.1.2] a stale certificate pin of an OLD package for the owner's update host is replaced (migration of old data;
    # identity.py takes it over as that server's first identity)
    host, pin = official_server(s)
    if FROZEN and host and pin:
        try:
            a = address_from_settings(dict(s, tls_pin=""))
        except ValueError:
            a = None
        if a is not None and a.host.lower() == host.lower() and a.game_port == GAME_PORT:
            if tlspin.normalize(s.get("tls_pin", "")) != pin:
                s["tls_pin"] = pin
                changed = True
            key = "%s:%d" % (host.lower(), GAME_PORT)
            pins = dict(s.get("server_pins") or {})
            if pins.get(key) != pin:
                pins[key] = pin
                s["server_pins"] = pins
                changed = True
    return changed


def is_dev_tree(d):
    """The owner's development tree (Source\\override_ui beside the install), which a frozen launcher keeps using."""
    return is_install(d) and os.path.isdir(dev_ui_dir(d))


def official_server(s):
    """(host, certificate pin) of the official source (settings official_url / official_pin), or ("", "") for a local one."""
    import urllib.parse
    url = s.get("official_url") or ""
    try:
        host = urllib.parse.urlsplit(url).hostname or ""
    except ValueError:
        host = ""
    if not host or host in ("127.0.0.1", "localhost", "::1"):
        return "", ""
    return host, tlspin.normalize(str(s.get("official_pin") or ""))


def default_install():
    """The install folder used when none is set: the owner's dev tree only where it exists (or when not frozen)."""
    return core.DEFAULT_INSTALL if (not FROZEN or is_install(core.DEFAULT_INSTALL)) else ""


# =============================================================================== runtime prerequisites (1.1.1)
DIRECTX_URL = "https://www.microsoft.com/en-us/download/details.aspx?id=35"
# Static imports of the game's 32-bit natives (pefile, 2026-10-22): sfmiddleware.dll + SFClient.dll -> d3dx9_39.dll,
# SF3DEngine.dll / SF3DEngine_Erik.dll / SFClient.exe -> d3dx9_32.dll; both come only with the DirectX End-User Runtime
# (June 2010), never with Windows 10/11. No VC++ 2005/2008 CRT is needed: no native imports msvcr80/msvcr90 or carries a
# VC80/VC90 manifest dependency (the CRTs are linked in; the 2008 JRE's jvm.dll uses msvcr71.dll, shipped in jre\bin).
RUNTIME_DLLS = ("d3dx9_32.dll", "d3dx9_39.dll")


def system_dir_x86():
    """Where Windows keeps 32-bit system DLLs: SysWOW64 on 64-bit Windows, System32 on 32-bit Windows."""
    windir = os.environ.get("WINDIR") or os.environ.get("SystemRoot") or r"C:\Windows"
    wow = os.path.join(windir, "SysWOW64")
    return wow if os.path.isdir(wow) else os.path.join(windir, "System32")


def missing_runtimes(install="", sysdir=None):
    """The DLLs the game needs that this PC lacks: [{"dll", "what", "url"}] ([] = fine). A DLL counts as present in the
    32-bit system folder or where the 32-bit java.exe finds it first (jre\\bin, the install root = its working folder)."""
    dirs = [sysdir or system_dir_x86()]
    if install:
        dirs += [os.path.join(install, "jre", "bin"), install]
    out = []
    for dll in RUNTIME_DLLS:
        if not any(os.path.isfile(os.path.join(d, dll)) for d in dirs):
            out.append({"dll": dll, "what": "Microsoft DirectX 9 (DirectX End-User Runtime, June 2010)", "url": DIRECTX_URL})
    return out


# ------------------------------------------------------------------------------- [1.1.2] DirectX install from the launcher
# Microsoft's DirectX End-User Runtime web installer (adds only the missing old d3dx9 files). The launcher downloads it into a
# fresh private temp folder, refuses it unless its Authenticode signature is valid AND the signer is Microsoft Corporation, runs
# it elevated (Windows shows the UAC prompt) with /Q, then checks the DLLs again.
DXWEBSETUP_URL = "https://download.microsoft.com/download/1/7/1/1718CCC4-6315-4D8E-9543-8E28A4E18C4C/dxwebsetup.exe"
DXWEBSETUP_MAX = 16 * 1024 * 1024
DIRECTX_SIGNER = "Microsoft Corporation"


class DirectXError(Exception):
    pass


def _drop_download_folder(folder):
    import shutil
    if os.path.basename(folder).startswith("dfi_directx_"):
        shutil.rmtree(folder, ignore_errors=True)


def download_directx_installer(dest_dir=None, url=DXWEBSETUP_URL, opener=None, progress=None, cancel=None):
    """Download dxwebsetup.exe into a NEW private folder (no planted DLLs next to it) and return its path.
    opener: a urllib opener (tests); default = urllib with the system's certificate store (normal HTTPS checks)."""
    import tempfile
    import urllib.request
    folder = tempfile.mkdtemp(prefix="dfi_directx_", dir=dest_dir)
    path = os.path.join(folder, "dxwebsetup.exe")
    op = opener or urllib.request.build_opener()
    req = urllib.request.Request(url, headers={"User-Agent": "DarkfallInfiniteLauncher"})
    try:
        with op.open(req, timeout=30) as r, open(path, "wb") as f:
            total = int(r.headers.get("Content-Length") or 0)
            if total > DXWEBSETUP_MAX:
                raise DirectXError("the DirectX installer is unexpectedly large (%d bytes)" % total)
            n = 0
            while True:
                if cancel is not None and cancel.is_set():
                    raise DirectXError("cancelled")
                b = r.read(65536)
                if not b:
                    break
                n += len(b)
                if n > DXWEBSETUP_MAX:
                    raise DirectXError("the DirectX installer is unexpectedly large")
                f.write(b)
                if progress:
                    progress(n, total)
    except DirectXError:
        _drop_download_folder(folder)       # [improvement 5] a failed / refused download leaves no folder or partial exe
        raise
    except Exception as ex:  # noqa: BLE001 - network problems become one message
        _drop_download_folder(folder)
        raise DirectXError("could not download the DirectX installer: %s" % ex)
    if n < 4096:
        raise DirectXError("the DirectX download is too small (%d bytes)" % n)
    return path


def authenticode_signer(path):
    """-> (valid, signer name, detail). valid = WinVerifyTrust accepts the file's embedded Authenticode signature (chain to a
    trusted root, not tampered); signer = the simple display name of the signing certificate. Windows only (ctypes)."""
    import ctypes
    from ctypes import wintypes as W

    class GUID(ctypes.Structure):
        _fields_ = [("Data1", W.DWORD), ("Data2", W.WORD), ("Data3", W.WORD), ("Data4", ctypes.c_ubyte * 8)]

    class WINTRUST_FILE_INFO(ctypes.Structure):
        _fields_ = [("cbStruct", W.DWORD), ("pcwszFilePath", W.LPCWSTR), ("hFile", W.HANDLE), ("pgKnownSubject", ctypes.c_void_p)]

    class WINTRUST_DATA(ctypes.Structure):
        _fields_ = [("cbStruct", W.DWORD), ("pPolicyCallbackData", ctypes.c_void_p), ("pSIPClientData", ctypes.c_void_p),
                    ("dwUIChoice", W.DWORD), ("fdwRevocationChecks", W.DWORD), ("dwUnionChoice", W.DWORD),
                    ("pFile", ctypes.POINTER(WINTRUST_FILE_INFO)), ("dwStateAction", W.DWORD), ("hWVTStateData", W.HANDLE),
                    ("pwszURLReference", W.LPCWSTR), ("dwProvFlags", W.DWORD), ("dwUIContext", W.DWORD),
                    ("pSignatureSettings", ctypes.c_void_p)]

    class BLOB(ctypes.Structure):
        _fields_ = [("cbData", W.DWORD), ("pbData", ctypes.c_void_p)]

    class ALGID(ctypes.Structure):
        _fields_ = [("pszObjId", ctypes.c_char_p), ("Parameters", BLOB)]

    class SIGNER_INFO(ctypes.Structure):           # CMSG_SIGNER_INFO (only the head is read)
        _fields_ = [("dwVersion", W.DWORD), ("Issuer", BLOB), ("SerialNumber", BLOB)]

    class CERT_INFO(ctypes.Structure):             # only the fields CERT_FIND_SUBJECT_CERT reads
        _fields_ = [("dwVersion", W.DWORD), ("SerialNumber", BLOB), ("SignatureAlgorithm", ALGID), ("Issuer", BLOB),
                    ("NotBefore", ctypes.c_ulonglong), ("NotAfter", ctypes.c_ulonglong), ("Subject", BLOB),
                    ("SubjectPublicKeyInfo", ALGID * 1), ("pad", ctypes.c_byte * 64)]

    wt = ctypes.WinDLL("wintrust")
    c32 = ctypes.WinDLL("crypt32")
    action = GUID(0x00AAC56B, 0xCD44, 0x11D0, (ctypes.c_ubyte * 8)(0x8C, 0xC2, 0x00, 0xC0, 0x4F, 0xC2, 0x95, 0xEE))
    fi = WINTRUST_FILE_INFO(ctypes.sizeof(WINTRUST_FILE_INFO), os.path.abspath(path), None, None)
    data = WINTRUST_DATA()
    data.cbStruct = ctypes.sizeof(WINTRUST_DATA)
    data.dwUIChoice = 2                 # WTD_UI_NONE
    data.fdwRevocationChecks = 0        # WTD_REVOKE_NONE (an offline PC must not fail the check)
    data.dwUnionChoice = 1              # WTD_CHOICE_FILE
    data.pFile = ctypes.pointer(fi)
    data.dwStateAction = 1              # WTD_STATEACTION_VERIFY
    wt.WinVerifyTrust.argtypes = [W.HWND, ctypes.POINTER(GUID), ctypes.c_void_p]
    wt.WinVerifyTrust.restype = ctypes.c_long
    rc = wt.WinVerifyTrust(None, ctypes.byref(action), ctypes.byref(data))
    data.dwStateAction = 2              # WTD_STATEACTION_CLOSE
    wt.WinVerifyTrust(None, ctypes.byref(action), ctypes.byref(data))
    valid = rc == 0
    detail = "signature valid" if valid else "WinVerifyTrust 0x%08X" % (rc & 0xFFFFFFFF)
    # the signer certificate (KB323809): the signer info's issuer + serial -> the certificate in the embedded store
    enc, ctype, fmt = W.DWORD(), W.DWORD(), W.DWORD()
    store, msg = ctypes.c_void_p(), ctypes.c_void_p()
    c32.CryptQueryObject.argtypes = [W.DWORD, ctypes.c_void_p, W.DWORD, W.DWORD, W.DWORD, ctypes.POINTER(W.DWORD),
                                     ctypes.POINTER(W.DWORD), ctypes.POINTER(W.DWORD), ctypes.POINTER(ctypes.c_void_p),
                                     ctypes.POINTER(ctypes.c_void_p), ctypes.c_void_p]
    c32.CryptMsgGetParam.argtypes = [ctypes.c_void_p, W.DWORD, W.DWORD, ctypes.c_void_p, ctypes.POINTER(W.DWORD)]
    c32.CertFindCertificateInStore.argtypes = [ctypes.c_void_p, W.DWORD, W.DWORD, W.DWORD, ctypes.c_void_p, ctypes.c_void_p]
    c32.CertFindCertificateInStore.restype = ctypes.c_void_p
    c32.CertGetNameStringW.argtypes = [ctypes.c_void_p, W.DWORD, W.DWORD, ctypes.c_void_p, W.LPWSTR, W.DWORD]
    c32.CertFreeCertificateContext.argtypes = [ctypes.c_void_p]
    c32.CertCloseStore.argtypes = [ctypes.c_void_p, W.DWORD]
    c32.CryptMsgClose.argtypes = [ctypes.c_void_p]
    signer = ""
    p = ctypes.create_unicode_buffer(os.path.abspath(path))
    if c32.CryptQueryObject(1, ctypes.cast(p, ctypes.c_void_p), 0x400, 2, 0, ctypes.byref(enc), ctypes.byref(ctype),
                            ctypes.byref(fmt), ctypes.byref(store), ctypes.byref(msg), None):
        # CERT_QUERY_OBJECT_FILE, CERT_QUERY_CONTENT_FLAG_PKCS7_SIGNED_EMBED, CERT_QUERY_FORMAT_FLAG_BINARY
        try:
            n = W.DWORD(0)
            if c32.CryptMsgGetParam(msg, 6, 0, None, ctypes.byref(n)) and n.value:      # CMSG_SIGNER_INFO_PARAM
                buf = ctypes.create_string_buffer(n.value)
                if c32.CryptMsgGetParam(msg, 6, 0, buf, ctypes.byref(n)):
                    si = SIGNER_INFO.from_buffer(buf)
                    ci = CERT_INFO()
                    ci.Issuer, ci.SerialNumber = si.Issuer, si.SerialNumber
                    cert = c32.CertFindCertificateInStore(store, 0x10001, 0, 0xB0000, ctypes.byref(ci), None)
                    if cert:                       # X509_ASN_ENCODING | PKCS_7_ASN_ENCODING, CERT_FIND_SUBJECT_CERT
                        out = ctypes.create_unicode_buffer(512)
                        c32.CertGetNameStringW(cert, 4, 0, None, out, 512)     # CERT_NAME_SIMPLE_DISPLAY_TYPE
                        signer = out.value
                        c32.CertFreeCertificateContext(cert)
        finally:
            if store:
                c32.CertCloseStore(store, 0)
            if msg:
                c32.CryptMsgClose(msg)
    return valid, signer, detail


def check_directx_installer(path, verifier=None):
    """Raise DirectXError unless `path` carries a valid Authenticode signature by Microsoft Corporation."""
    try:
        valid, signer, detail = (verifier or authenticode_signer)(path)
    except (OSError, AttributeError, ValueError) as ex:
        raise DirectXError("could not check the installer's signature: %s" % ex)
    if not valid:
        raise DirectXError("the downloaded DirectX installer is not validly signed (%s) - it was not started" % detail)
    if signer != DIRECTX_SIGNER:
        raise DirectXError("the downloaded installer is signed by %r, not %s - it was not started" % (signer, DIRECTX_SIGNER))
    log.info("DirectX installer %s: signature valid, signer %s", path, signer)
    return signer


def run_elevated_and_wait(exe, args="", cancel=None):
    """ShellExecuteEx(runas) - Windows shows the UAC prompt - and wait for the process. Returns its exit code.
    Raises DirectXError when the player declines the prompt."""
    import ctypes
    from ctypes import wintypes as W

    class SEI(ctypes.Structure):
        _fields_ = [("cbSize", W.DWORD), ("fMask", ctypes.c_ulong), ("hwnd", W.HWND), ("lpVerb", W.LPCWSTR),
                    ("lpFile", W.LPCWSTR), ("lpParameters", W.LPCWSTR), ("lpDirectory", W.LPCWSTR), ("nShow", ctypes.c_int),
                    ("hInstApp", W.HINSTANCE), ("lpIDList", ctypes.c_void_p), ("lpClass", W.LPCWSTR), ("hkeyClass", W.HKEY),
                    ("dwHotKey", W.DWORD), ("hIconOrMonitor", W.HANDLE), ("hProcess", W.HANDLE)]

    sei = SEI()
    sei.cbSize = ctypes.sizeof(SEI)
    sei.fMask = 0x00000040 | 0x00000400        # SEE_MASK_NOCLOSEPROCESS | SEE_MASK_FLAG_NO_UI
    sei.lpVerb, sei.lpFile, sei.lpParameters = "runas", exe, args
    sei.lpDirectory = os.path.dirname(exe)
    sei.nShow = 1
    sh = ctypes.WinDLL("shell32", use_last_error=True)
    k32 = ctypes.WinDLL("kernel32", use_last_error=True)
    sh.ShellExecuteExW.argtypes = [ctypes.POINTER(SEI)]
    k32.WaitForSingleObject.argtypes = [W.HANDLE, W.DWORD]
    k32.GetExitCodeProcess.argtypes = [W.HANDLE, ctypes.POINTER(W.DWORD)]
    k32.CloseHandle.argtypes = [W.HANDLE]
    if not sh.ShellExecuteExW(ctypes.byref(sei)):
        err = ctypes.get_last_error()
        if err == 1223:                            # ERROR_CANCELLED: the UAC prompt was declined
            raise DirectXError("the Windows prompt was declined - DirectX was not installed")
        raise DirectXError("could not start the DirectX installer (Windows error %d)" % err)
    if not sei.hProcess:
        return 0
    try:
        while k32.WaitForSingleObject(sei.hProcess, 500) == 0x102:     # WAIT_TIMEOUT
            if cancel is not None and cancel.is_set():
                break
        code = W.DWORD(0)
        k32.GetExitCodeProcess(sei.hProcess, ctypes.byref(code))
        return code.value
    finally:
        k32.CloseHandle(sei.hProcess)


def install_directx(install="", progress=None, cancel=None, downloader=None, verifier=None, runner=None):
    """The whole flow for the INSTALL DIRECTX button (runs in a worker thread): download -> signature (Microsoft Corporation,
    else refused and never started) -> run elevated with /Q -> check the DLLs again. Returns the still-missing list ([] = ok).
    downloader / verifier / runner replace the network / WinVerifyTrust / ShellExecute parts in the tests."""
    def say(text):
        if progress:
            progress(text)
    say("Downloading the DirectX installer from Microsoft ...")
    path = (downloader or download_directx_installer)()
    try:
        say("Checking the installer's signature ...")
        check_directx_installer(path, verifier)
        say("Installing DirectX - confirm the Windows prompt; this can take a few minutes ...")
        rc = (runner or run_elevated_and_wait)(path, "/Q")
        log.info("DirectX installer exit code %s", rc)
        still = missing_runtimes(install)
        if still and rc not in (0, None):
            raise DirectXError("the DirectX installer stopped with code %s and %s is still missing" %
                               (rc, ", ".join(m["dll"] for m in still)))
        return still
    finally:
        folder = os.path.dirname(path)
        if os.path.basename(folder).startswith("dfi_directx_"):      # only the private folder made by the download
            import shutil
            shutil.rmtree(folder, ignore_errors=True)


def client_failure_text(stdout_path, install="", lines=14):
    """The last lines the client wrote (client_stdout.log since its last start, plus the newest data\\client_*.log)."""
    parts = []
    try:
        with open(stdout_path, "rb") as f:
            f.seek(0, 2)
            f.seek(max(0, f.tell() - 65536))
            text = f.read().decode("utf-8", "replace")
        run = text.rsplit("\n==== ", 1)[-1].splitlines()[1:]
        run = [l for l in run if l.strip()]
        parts.append("client_stdout.log:\n" + ("\n".join(run[-lines:]) if run else "(nothing written)"))
    except OSError:
        pass
    try:
        logs = glob.glob(os.path.join(install, "data", "client_*.log")) if install else []
        if logs:
            newest = max(logs, key=os.path.getmtime)
            with open(newest, "rb") as f:
                f.seek(0, 2)
                f.seek(max(0, f.tell() - 16384))
                tail = [l for l in f.read().decode("utf-8", "replace").splitlines() if l.strip()][-6:]
            if tail:
                parts.append("%s:\n%s" % (os.path.basename(newest), "\n".join(tail)))
    except OSError:
        pass
    return "\n\n".join(parts)


def run_player_setup(install):
    """The player package's setup_player.py (client.xml from its template, data\\, settings seed), run in-process
    by the frozen exe because a player has no Python. Returns its output lines ([] when not a package)."""
    if not os.path.isfile(os.path.join(install, "Build", "All", "Bin", "client.xml.template")):
        return []
    import io
    import contextlib
    import player_setup
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        rc = player_setup.main(root=install, check=False)
    lines = [l for l in buf.getvalue().splitlines() if l.strip()]
    log.info("player setup rc=%s: %s", rc, " | ".join(lines))
    return lines


def launch_settings(s, character_id):
    """The settings dict handed to launcher_core (the New UI override dir, the chosen character id)."""
    eff = dict(s)
    # [1.1.6] a play folder played from the owner's dev tree / an install-folder setup keeps that install's New UI (D.play_settings)
    ov, problem = resolve_override_dir(s.get("ui_install") or s["install_dir"])
    eff["override_dir"] = ov
    eff["character_id"] = int(character_id)
    return eff, problem


def launch_problems(s, character_id=0):
    eff, problem = launch_settings(s, character_id)
    probs = core.check_install(eff)
    if problem:
        probs.append(problem)
    return probs


def make_session(s, addr, account, password, character_id, on_event, block_factory=None):
    eff, _ = launch_settings(s, character_id)
    kw = {"stdout_path": os.path.join(log_dir_for(s), "client_stdout.log")}
    if block_factory is not None:
        kw["block_factory"] = block_factory
    return core.ClientSession(eff, addr.server_entry(), account, password, on_event, **kw)


def installed_version(s):
    return core.read_install_version(s.get("install_dir", ""))


# =============================================================================== patching with live counters
class PatchProbe:
    """Live counters around patch_client (it only prints every 5 s): files verified, files downloaded, bytes.
    Installed by wrapping patch_client.verify_one, Patcher.fetch and the fetchers' copy/range methods for the
    duration of one run (one patch run at a time - launcher_core serialises them anyway)."""

    def __init__(self):
        self.lock = threading.Lock()
        self.verified = 0
        self.verify_total = 0
        self.downloaded_files = 0
        self.download_total = 0
        self.bytes = 0
        self.bytes_total = 0
        self.phase = "starting"
        self.started = time.time()
        self._saved = []

    def add_bytes(self, n):
        with self.lock:
            self.bytes += n

    def install(self):
        import patch_client as pc
        probe = self
        orig_verify, orig_fetch = pc.verify_one, pc.Patcher.fetch
        orig_http_copy, orig_http_range = pc.HttpFetcher.copy_whole, pc.HttpFetcher.read_range
        orig_file_copy, orig_file_range = pc.FileFetcher.copy_whole, pc.FileFetcher.read_range

        class _Counting:
            def __init__(self, fh):
                self.fh = fh

            def write(self, b):
                probe.add_bytes(len(b))
                return self.fh.write(b)

        def verify_one(*a, **k):
            r = orig_verify(*a, **k)
            with probe.lock:
                if probe.phase in ("starting", "verifying"):     # not the re-verify after the download
                    probe.verified += 1
            return r

        def fetch(self_, item):
            r = orig_fetch(self_, item)
            with probe.lock:
                probe.downloaded_files += 1
            return r

        def wrap_copy(orig):
            def copy_whole(self_, rel, dest_fh, hasher):
                return orig(self_, rel, _Counting(dest_fh), hasher)
            return copy_whole

        def wrap_range(orig):
            def read_range(self_, rel, start, length):
                d = orig(self_, rel, start, length)
                if d:
                    probe.add_bytes(len(d))
                return d
            return read_range

        self._saved = [(pc, "verify_one", orig_verify), (pc.Patcher, "fetch", orig_fetch),
                       (pc.HttpFetcher, "copy_whole", orig_http_copy), (pc.HttpFetcher, "read_range", orig_http_range),
                       (pc.FileFetcher, "copy_whole", orig_file_copy), (pc.FileFetcher, "read_range", orig_file_range)]
        pc.verify_one = verify_one
        pc.Patcher.fetch = fetch
        pc.HttpFetcher.copy_whole = wrap_copy(orig_http_copy)
        pc.HttpFetcher.read_range = wrap_range(orig_http_range)
        pc.FileFetcher.copy_whole = wrap_copy(orig_file_copy)
        pc.FileFetcher.read_range = wrap_range(orig_file_range)

    def uninstall(self):
        for obj, name, orig in self._saved:
            setattr(obj, name, orig)
        self._saved = []

    _SIZE = {"B": 1, "KB": 1024, "MB": 1024 ** 2, "GB": 1024 ** 3, "TB": 1024 ** 4}

    def feed_line(self, line):
        """Totals from patch_client's own summary lines."""
        m = re.search(r"manifest version \S+: (\d+) files", line)
        if m:
            with self.lock:
                self.verify_total, self.phase = int(m.group(1)), "verifying"
            return
        m = re.search(r"verified (\d+) files in [\d.]+s: (\d+) ok, (\d+) missing, (\d+) changed \(([\d.]+) ([KMGT]?B)\)", line)
        if m:
            with self.lock:
                self.download_total = int(m.group(3)) + int(m.group(4))
                self.bytes_total = int(float(m.group(5)) * self._SIZE[m.group(6)])
                self.phase = "downloading" if self.download_total else "verified"
            return
        if line.startswith(("install is now at", "nothing to do")):
            with self.lock:
                self.phase = "done"

    def snapshot(self):
        with self.lock:
            return {"phase": self.phase, "verified": self.verified, "verify_total": self.verify_total,
                    "files": self.downloaded_files, "files_total": self.download_total,
                    "bytes": self.bytes, "bytes_total": self.bytes_total, "elapsed": time.time() - self.started}

    def fraction(self):
        s = self.snapshot()
        v = s["verified"] / s["verify_total"] if s["verify_total"] else 0.0
        if s["phase"] in ("starting", "verifying"):
            return 0.4 * min(1.0, v) if s["files_total"] == 0 else 0.4
        if s["phase"] == "downloading":
            d = s["bytes"] / s["bytes_total"] if s["bytes_total"] else (s["files"] / max(1, s["files_total"]))
            return 0.4 + 0.6 * min(1.0, d)
        return 1.0


class SpeedMeter:
    """Bytes/s over a sliding window of samples."""

    def __init__(self, window=3.0):
        self.window, self.samples = window, []

    def sample(self, nbytes, t=None):
        t = time.time() if t is None else t
        self.samples.append((t, nbytes))
        while len(self.samples) > 2 and t - self.samples[0][0] > self.window:
            self.samples.pop(0)
        if len(self.samples) < 2:
            return 0.0
        (t0, b0), (t1, b1) = self.samples[0], self.samples[-1]
        return (b1 - b0) / (t1 - t0) if t1 > t0 else 0.0


_music_open = [False]


def music(on, path):
    """[1.1.9] Launcher music via Windows MCI (winmm): loops path while on. Raises OSError where it cannot play."""
    import ctypes
    mci = ctypes.windll.winmm.mciSendStringW
    if _music_open[0]:
        mci("stop dfi_music", None, 0, None)
        mci("close dfi_music", None, 0, None)
        _music_open[0] = False
    if not on:
        return
    if not os.path.isfile(path):
        raise OSError("no music file %s" % path)
    if mci('open "%s" type mpegvideo alias dfi_music' % path, None, 0, None) != 0:
        raise OSError("MCI cannot open %s" % path)
    _music_open[0] = True
    mci("setaudio dfi_music volume to 250", None, 0, None)
    mci("play dfi_music repeat", None, 0, None)


def human_duration(sec):
    """[1.1.9] 75 -> "1 min 15 s", 3700 -> "1 h 2 min" (download time left)."""
    sec = int(max(0, sec))
    if sec < 60:
        return "%d s" % sec
    if sec < 3600:
        return "%d min %d s" % (sec // 60, sec % 60) if sec < 600 else "%d min" % (sec // 60)
    return "%d h %d min" % (sec // 3600, (sec % 3600) // 60)


def human_bytes(n):
    for u in ("B", "KB", "MB", "GB"):
        if n < 1024 or u == "GB":
            return ("%d %s" % (n, u)) if u == "B" else ("%.1f %s" % (n, u))
        n /= 1024.0


def patch_argv_for(s, addr):
    problem = patch_target_problem(s)        # [1.1.5] never the working directory / the launcher's own folders
    if problem:
        raise ValueError(problem)
    mode ="verify" if s.get("verify_only") else "update"
    argv = core.patch_argv(s, mode, addr.manifest_url)
    if addr.manifest_url.startswith("https://") and "--tls-pin" not in argv:
        # [L2-16] the certificate the PLAYER accepted (identity record: "Continue" after a certificate-changed warning) is the
        # pin; known_servers.json is only the fallback. known_servers.json alone kept raising "certificate changed" after Continue.
        pin = ""
        try:
            import identity
            pin = tlspin.normalize(identity.get(identity.key_of(addr.host, addr.game_port)).get("cert") or "")
        except Exception:
            pin = ""
        pin = pin or addr.tls_pin
        argv += ["--tls-pin", pin] if pin else ["--tls-known", known_servers_file()]
    return argv


class PatchRun(threading.Thread):
    """core.PatchJob's run + the PatchProbe. on_line/on_done are called from this thread."""

    def __init__(self, argv, on_line, on_done):
        super().__init__(name="patch-run", daemon=True)
        self.argv, self.on_line, self.on_done = argv, on_line, on_done
        self.probe = PatchProbe()
        self.rc = None

    def _line(self, line):
        self.probe.feed_line(line)
        self.on_line(line)

    def run(self):
        self.probe.install()
        try:
            self.rc = core.run_patch_client(self.argv, self._line)
        finally:
            self.probe.uninstall()
            with self.probe.lock:
                self.probe.phase = "done"
        self.on_done(self.rc)
