r"""Tests for the Qt launcher - headless, never starts the game, never touches the live servers.

  python -I 32bit\Client\Launcher\launcher_qt\test_launcher_qt.py            (all, ~40 s)
  python -I ...\test_launcher_qt.py ApiTests                                      (one class)

* the mock web gate (mock_server.py) on 127.0.0.1:18090 (+ a throttled one on 18091 for the patch UI test), each with an
  HTTPS twin on port + 400 using a throwaway openssl certificate (the launcher talks HTTPS with that certificate pinned);
  the "game port" used is 18010, where nothing listens - only a fake java.bat ever "connects"
* the lobby block goes to a PRIVATE mapping name (never SFLOBBY_LOGININFO_DATA)
* window-size tests write a private registry key HKCU\Software\DarkfallInfiniteLauncherTest (deleted afterwards)
  and a scratch persistence file; the real HKCU\Software\Aventurine\Darkfall is never written
* the UI runs on Qt's offscreen platform; screenshots of each state go to Launcher\launcher_qt\screenshots\
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
import pathlib
import winreg

os.environ["QT_QPA_PLATFORM"] = "offscreen"
os.environ.setdefault("QT_QPA_FONTDIR", os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts"))
TMP = tempfile.mkdtemp(prefix="dfi_qt_test_")
os.environ["DARKFALL_LAUNCHER_HOME"] = os.path.join(TMP, "home")

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
import launch_logic as L  # noqa: E402
import mock_server  # noqa: E402
from api_client import ApiClient, ApiError  # noqa: E402

core = L.core
SHOTS = os.environ.get("DFI_TEST_SHOTS") or os.path.join(HERE, "screenshots")
MOCK_PORT, MOCK_PATCH_PORT, DEAD_PORT, GAME_PORT = 18090, 18091, 18099, 18010
for _p in (MOCK_PORT, MOCK_PATCH_PORT, DEAD_PORT, GAME_PORT):
    assert _p not in (21000, 21080) and not 31000 <= _p < 32000
API = "http://127.0.0.1:%d/" % MOCK_PORT
TEST_REG_KEY = r"Software\DarkfallInfiniteLauncherTest\Darkfall"
DISPLAY_REG_KEY = r"Software\DarkfallInfiniteLauncherTest\DarkfallDisplay"   # [1.1.4] WindowModeTests display mode
UI_REG_KEY = r"Software\DarkfallInfiniteLauncherTest\DarkfallUi"   # [1.1.4] what LOGIN writes in the UI tests (never the game's key)
MOCK = None
TLS_OFF = mock_server.TLS_OFFSET
TLS = None          # (cert.pem, key.pem) of the mocks
REAL_SYSDIR = L.system_dir_x86     # (setUpModule points the check at a scratch folder)
FP = ""             # its SHA-256 (what the launcher pins)


def setUpModule():
    global MOCK, TLS, FP
    cert, key, FP = mock_server.make_test_cert(os.path.join(TMP, "tls"))
    TLS = (cert, key)
    MOCK = mock_server.start_mock(MOCK_PORT, tls=TLS)
    sysd = os.path.join(TMP, "sys_default")                 # [1.1.1] a 'system folder' with DirectX 9 (RuntimeTests use others)
    os.makedirs(sysd, exist_ok=True)
    for x in L.RUNTIME_DLLS:
        open(os.path.join(sysd, x), "wb").close()
    L.system_dir_x86 = lambda: sysd
    # [1.1.4] LOGIN always writes the display mode: into a test key + scratch character folders, never the real game's
    L.DISPLAY_TARGET_OVERRIDE = (UI_REG_KEY, os.path.join(TMP, "ui_chars", "*", "*", "gui_manager_persistence.xml"))


def tearDownModule():
    MOCK.shutdown()
    try:
        import winreg
        for k in (TEST_REG_KEY, DISPLAY_REG_KEY, UI_REG_KEY):
            try:
                winreg.DeleteKey(winreg.HKEY_CURRENT_USER, k)
            except OSError:
                pass
        winreg.DeleteKey(winreg.HKEY_CURRENT_USER, r"Software\DarkfallInfiniteLauncherTest")
    except OSError:
        pass
    shutil.rmtree(TMP, ignore_errors=True)


def dev_install_dir(prefix="tmp"):
    """A fresh scratch dev-tree game folder: <scratch>\\Game (make_install puts Source\\... beside it, like Client\\Source)."""
    return os.path.join(tempfile.mkdtemp(dir=TMP, prefix=prefix), "Game")


def make_install(d, ui=("Source/override", "Source/override_ui")):
    """A scratch install: just enough files for check_install, a fake java.bat (exits 7 after ~2 s). Source/... folders go
    beside the install (the dev tree layout: Client\\Game + Client\\Source), so give it a dev_install_dir() for those."""
    for rel in ("Build/All/test1048.jar", "Build/All/Bin/sfmiddleware.dll", "Build/All/Bin/client.xml"):
        p = os.path.join(d, *rel.split("/"))
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "wb") as f:
            f.write(b"x")
    for u in ui:
        p = os.path.join(os.path.dirname(d) if u.startswith("Source/") else d, *u.split("/"))
        os.makedirs(p, exist_ok=True)
        with open(os.path.join(p, "dummy.class"), "wb") as f:
            f.write(b"\xca\xfe")
    fake = os.path.join(d, "fake_java.bat")
    with open(fake, "w") as f:
        f.write("@echo off\r\necho fake java %*\r\necho SFBASE=[%SFBASE%]\r\nping -n 3 127.0.0.1 >nul\r\nexit /b 7\r\n")
    return fake


class PrivateBlocks:
    """block_factory that maps a private name and remembers every block (to read the image back)."""

    def __init__(self, tag):
        self.tag, self.made = tag, []

    def __call__(self):
        b = core.LobbyBlock(b"DFI_QT_TEST_%s_%d" % (self.tag.encode(), os.getpid()),
                            b"DFI_QT_TEST_EV_%s_%d" % (self.tag.encode(), os.getpid()))
        self.made.append(b)
        return b


# ==================================================================================================== API
class ApiTests(unittest.TestCase):
    def test_status_and_news(self):
        api = ApiClient(API)
        st = api.status()
        self.assertEqual(st["name"], "Darkfall Infinite")
        self.assertEqual(st["online"], 17)
        self.assertTrue(st["version"])
        news = api.news()
        self.assertGreaterEqual(len(news), 2)
        self.assertEqual(set(news[0]), {"date", "title", "body"})

    def test_register_rules_and_duplicate(self):
        api = ApiClient(API)
        self.assertTrue(api.register("Api_User1", "longenough", "a@b.cd"))
        with self.assertRaises(ApiError) as cm:
            api.register("api_user1", "longenough")
        self.assertEqual(cm.exception.kind, "rejected")
        self.assertIn("taken", str(cm.exception))
        for user, pw in (("ab", "longenough"), ("bad name", "longenough"), ("x" * 17, "longenough"), ("okname", "short")):
            with self.assertRaises(ApiError) as cm:
                api.register(user, pw)
            self.assertEqual(cm.exception.kind, "rejected", (user, pw))

    def test_login(self):
        api = ApiClient(API)
        r = api.login("coronn", "password123")
        self.assertEqual(r["characters"], [{"id": 50000, "name": "Coronn Frostrow"}])
        self.assertEqual(api.login("newbie", "password123")["characters"], [])
        # [1.1.3] the limit travels with the login answer
        self.assertEqual((r["max_characters"], r["can_create"]), (4, True))
        v = api.login("veteran", "password123")
        self.assertEqual(([c["id"] for c in v["characters"]], v["max_characters"], v["can_create"]),
                         ([50010, 50011, 50012, 50013], 4, False))
        MOCK.state.legacy_login = True              # a server before 2026-10-23: no limit known, creation offered
        try:
            o = api.login("veteran", "password123")
            self.assertEqual((o["max_characters"], o["can_create"], len(o["characters"])), (0, True, 4))
        finally:
            MOCK.state.legacy_login = False
        with self.assertRaises(ApiError) as cm:
            api.login("coronn", "wrongpass1")
        self.assertEqual((cm.exception.kind, cm.exception.status), ("rejected", 401))
        self.assertIn("Wrong", str(cm.exception))

    def test_offline_and_not_api(self):
        with self.assertRaises(ApiError) as cm:
            ApiClient("http://127.0.0.1:%d/" % DEAD_PORT, timeout=2).status()
        self.assertEqual(cm.exception.kind, "offline")
        self.assertIn("Cannot reach the server", str(cm.exception))
        with self.assertRaises(ApiError) as cm:     # a path the server does not have -> its JSON error
            ApiClient(API)._request("api/nothing")
        self.assertEqual(cm.exception.status, 404)

    def test_non_json_answer(self):
        import http.server
        import threading

        class H(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(200)
                self.end_headers()
                self.wfile.write(b"<html>clan web</html>")

            def log_message(self, *a):
                pass
        srv = http.server.HTTPServer(("127.0.0.1", 18092), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        try:
            with self.assertRaises(ApiError) as cm:
                ApiClient("http://127.0.0.1:18092/").status()
            self.assertEqual(cm.exception.kind, "bad")
            self.assertIn("not with the launcher API", str(cm.exception))
        finally:
            srv.shutdown()


# ==================================================================================================== address / validation
class AddressTests(unittest.TestCase):
    def test_defaults(self):
        a = L.parse_address("127.0.0.1")
        self.assertEqual((a.host, a.game_port, a.web_port, a.https_port), ("127.0.0.1", 21000, 21080, 21443))
        self.assertEqual(a.api_base, "https://127.0.0.1:21443/")       # passwords only over HTTPS
        self.assertEqual(a.manifest_url, "https://127.0.0.1:21443/patch/manifest.json")
        a = L.parse_address("127.0.0.1", use_https=False)
        self.assertEqual(a.api_base, "http://127.0.0.1:21080/")
        self.assertEqual(a.manifest_url, "http://127.0.0.1:21080/patch/manifest.json")
        with self.assertRaises(ValueError):
            L.parse_address("127.0.0.1", tls_pin="abc")
        self.assertEqual(a.server_entry(), {"name": "127.0.0.1:21000", "host": "127.0.0.1", "port": 21000})

    def test_port_and_overrides(self):
        a = L.parse_address(" play.example.org:22000 ")
        self.assertEqual((a.host, a.game_port, a.web_port), ("play.example.org", 22000, 22080))
        a = L.parse_address("play.example.org", game_port_override=23000, web_port_override=8080,
                            patch_url_override="http://cdn.example.org/df")
        self.assertEqual((a.game_port, a.web_port), (23000, 8080))
        self.assertEqual(a.manifest_url, "http://cdn.example.org/df/manifest.json")
        self.assertEqual(L.parse_address("http://10.0.0.5:21000/whatever").host, "10.0.0.5")

    def test_bad(self):
        for bad in ("", "   ", "host:", "host:0", "host:70000", "host:abc", "::1", "bad host", "a..b", "-x.org"):
            with self.assertRaises(ValueError, msg=bad):
                L.parse_address(bad)

    def test_validation(self):
        self.assertEqual(L.validate_username("Coronn_1"), "")
        self.assertTrue(L.validate_username("ab"))
        self.assertTrue(L.validate_username("has space"))
        self.assertTrue(L.validate_username("x" * 17))
        self.assertEqual(L.validate_password("12345678"), "")
        self.assertTrue(L.validate_password("1234567"))
        self.assertTrue(L.validate_password("x" * 65))
        self.assertIn("match", L.validate_password("12345678", "12345679"))
        self.assertEqual(L.validate_email(""), "")
        self.assertTrue(L.validate_email("nope"))


# ==================================================================================================== lobby block / command reuse
class LaunchTests(unittest.TestCase):
    def setUp(self):
        self.inst = dev_install_dir()
        self.fake = make_install(self.inst)
        self.s = dict(core.DEFAULT_SETTINGS, install_dir=self.inst, java_path=self.fake, log_dir=os.path.join(TMP, "logs"))

    def test_block_identical_to_core_and_dflaunch(self):
        import dflaunch
        a = L.parse_address("127.0.0.1:%d" % GAME_PORT)
        sess = L.make_session(self.s, a, "coronn", "password123", 50000, lambda k, t: None)
        blk = sess.lobby_bytes()
        self.assertEqual(blk, core.build_lobby_block("127.0.0.1", GAME_PORT, 1, 50000, "TOKEN-A", "coronn", "password123"))
        self.assertEqual(blk, dflaunch.build_block("127.0.0.1", GAME_PORT, 1, 50000, "TOKEN-A", "coronn", "password123"))
        self.assertIn("id_b(character)=50000", core.describe_block(blk))
        self.assertEqual(len(blk), 272)

    def test_reference_command_always_new_ui(self):
        # [1.1.2] "The game should only run with the New UI, never the classic option": no choice, every command line has it
        root = os.path.abspath(self.inst).replace("\\", "/")
        s = dict(self.s, java_path="")
        for legacy in ({}, {"ui_choice": "classic"}, {"ui_choice": "plain"}, {"ui_choice": "classic", "ui_choice_explicit": True}):
            eff, prob = L.launch_settings(dict(s, **legacy), 0)
            self.assertEqual(prob, "")
            cmd, cwd = core.command_from_settings(eff)
            self.assertEqual(" ".join(cmd), root + "/jre/bin/java.exe -Xmx160m -Xms160m -Djava.library.path=" + root +
                             "/Build/All/Bin -cp " + root.rsplit("/", 1)[0] + "/Source/override_ui;" + root +
                             "/Build/All/test1048.jar spenefett.SFMainClient")      # owner tree: Source\override_ui beside it
            self.assertEqual(cwd, root)
        self.assertFalse(hasattr(L, "UI_CHOICES") or hasattr(L, "default_ui_choice"))
        self.assertNotIn("ui_choice", core.DEFAULT_SETTINGS)
        # player package / play folder: <install>\override
        pkg = tempfile.mkdtemp(dir=TMP)
        make_install(pkg, ui=("override",))
        self.assertEqual(L.resolve_override_dir(pkg), (os.path.join(pkg, "override"), ""))
        self.assertEqual(L.launch_problems(dict(self.s, install_dir=pkg)), [])
        # the classic folder alone (Source\override) is NOT used: no New UI = a launch problem, never a classic start
        cls_only = dev_install_dir()
        make_install(cls_only, ui=("Source/override",))
        ov, prob = L.resolve_override_dir(cls_only)
        self.assertEqual(ov, "")
        self.assertIn("New UI files are missing", prob)
        self.assertTrue(any("New UI" in p for p in L.launch_problems(dict(s, install_dir=cls_only))))
        # an empty override\ counts as missing too
        empty = tempfile.mkdtemp(dir=TMP)
        make_install(empty, ui=())
        os.makedirs(os.path.join(empty, "override"))
        self.assertEqual(L.resolve_override_dir(empty)[0], "")
        # settings of 1.1.1 lose their UI keys at the first start
        st = dict(core.DEFAULT_SETTINGS, install_dir=self.inst, ui_choice="classic", ui_choice_explicit=True)
        self.assertTrue(L.first_run_defaults(st))
        self.assertNotIn("ui_choice", st)
        self.assertNotIn("ui_choice_explicit", st)
        path = os.path.join(TMP, "legacy_settings.json")
        with open(path, "w") as f:
            json.dump({"ui_choice": "classic", "ui_choice_explicit": True, "account": "x"}, f)
        self.assertNotIn("ui_choice", core.load_settings(path))

    def test_session_with_fake_java(self):
        events = []
        blocks = PrivateBlocks("sess")
        a = L.parse_address("127.0.0.1:%d" % GAME_PORT)
        sess = L.make_session(self.s, a, "coronn", "password123", 50000, lambda k, t: events.append((k, t)),
                              block_factory=blocks)
        sess.start()
        time.sleep(0.5)
        self.assertTrue(sess.running())
        self.assertIsNotNone(blocks.made[0].view)             # block held while the client runs
        self.assertEqual(blocks.made[0].read(), sess.lobby_bytes())
        sess.thread.join(15)
        self.assertEqual(sess.returncode, 7)
        self.assertIsNone(blocks.made[0].view)                # released after
        self.assertEqual([k for k, _ in events], ["started", "exited"])
        with open(os.path.join(TMP, "logs", "client_stdout.log"), "rb") as f:
            out = f.read()
        self.assertIn(b"fake java", out)
        self.assertNotIn(b"password123", out)                 # never on the command line
        # the engine's data root: SFBASE = this install, whatever the launcher's own environment says
        self.assertIn(("SFBASE=[%s]" % os.path.abspath(self.s["install_dir"])).encode("mbcs"), out)

    def test_client_env_sets_sfbase(self):
        env = core.client_env(r"C:\Games\DFI", {"PATH": "x", "sfbase": r"C:\Other", "SFBASE": r"C:\Other2"})
        self.assertEqual(env["SFBASE"], r"C:\Games\DFI")
        self.assertEqual([k for k in env if k.upper() == "SFBASE"], ["SFBASE"])
        self.assertEqual(env["PATH"], "x")
        self.assertEqual(core.client_env(r"C:\Games\DFI", {})["SFBASE"], r"C:\Games\DFI")


class WindowModeTests(unittest.TestCase):
    def test_apply_to_private_key_and_persistence(self):
        import winreg
        d = tempfile.mkdtemp(dir=TMP)
        cdir = os.path.join(d, "Character", "1", "50000")
        os.makedirs(cdir)
        pf = os.path.join(cdir, "gui_manager_persistence.xml")
        with open(pf, "w", encoding="utf-8") as f:
            f.write('<x><VideoOptions>\n<MEMBER_VIDEO_RESOLUTION> <Value Value="1920x1200@0"/> </MEMBER_VIDEO_RESOLUTION>\n'
                    '<MEMBER_VIDEO_FULLSCREEN> <Value Value="false"/> </MEMBER_VIDEO_FULLSCREEN>\n</VideoOptions></x>\n')
        glob_ = os.path.join(d, "Character", "*", "*", "gui_manager_persistence.xml")
        modes = ((2560, 1440), {(1920, 1200): [60], (2560, 1440): [144, 60], (1600, 900): [60]})
        with self.assertRaises(ValueError):
            L.apply_window_mode("2304x1296", False, TEST_REG_KEY, glob_, modes)     # not an adapter mode
        with self.assertRaises(ValueError):
            L.apply_window_mode("2560x1440", False, TEST_REG_KEY, glob_, modes)     # windowed = desktop size
        with self.assertRaises(OSError):                                              # nothing written yet
            winreg.OpenKey(winreg.HKEY_CURRENT_USER, TEST_REG_KEY)
        msgs = L.apply_window_mode("1600x900", False, TEST_REG_KEY, glob_, modes)
        self.assertEqual(len(msgs), 2)
        k = winreg.OpenKey(winreg.HKEY_CURRENT_USER, TEST_REG_KEY)
        self.assertEqual([winreg.QueryValueEx(k, n)[0] for n in ("Width", "Height", "FullScreen")], [1600, 900, 0])
        winreg.CloseKey(k)
        with open(pf, encoding="utf-8") as f:
            self.assertIn('Value="1600x900@60"', f.read())
        L.apply_window_mode("2560x1440", True, TEST_REG_KEY, glob_, modes)              # fullscreen may be the desktop size
        with open(pf, encoding="utf-8") as f:
            t = f.read()
        self.assertIn('Value="2560x1440@144"', t)
        self.assertIn('<MEMBER_VIDEO_FULLSCREEN> <Value Value="true"/>', t)

    # ------------------------------------------------------------------ [1.1.4] display mode (borderless)
    MODES = ((2560, 1440), {(1920, 1200): [60], (2560, 1440): [144, 60], (1600, 900): [60], (1920, 1440): [60]})

    def listed(self):
        desktop, adapter = self.MODES
        out = [(w, h, max(hz), w < desktop[0] and h < desktop[1]) for (w, h), hz in adapter.items()]
        out.sort(key=lambda m: (-m[0] * m[1], -m[0]))
        return desktop, out

    def test_display_mode_of_migrates_older_settings(self):
        self.assertEqual(L.display_mode_of({}), "borderless")                                    # new players
        self.assertEqual(L.display_mode_of({"window_mode": "", "window_fullscreen": False}), "borderless")  # 1.1.2 default
        self.assertEqual(L.display_mode_of({"window_mode": "1600x900", "window_fullscreen": False}), "windowed")
        self.assertEqual(L.display_mode_of({"window_mode": "2560x1440", "window_fullscreen": True}), "fullscreen")
        self.assertEqual(L.display_mode_of({"display_mode": "windowed", "window_mode": ""}), "windowed")
        self.assertEqual(L.display_mode_of({"display_mode": "bogus"}), "borderless")
        self.assertEqual(core.DEFAULT_SETTINGS["display_mode"], "")

    def test_sizes_and_plan(self):
        desktop, modes = self.listed()
        self.assertEqual(L.sizes_for("borderless", desktop, modes), [(2560, 1440, 144)])
        self.assertEqual([m[:2] for m in L.sizes_for("windowed", desktop, modes)], [(1920, 1200), (1600, 900)])
        self.assertEqual([m[:2] for m in L.sizes_for("fullscreen", desktop, modes)][0], (2560, 1440))

        def plan(**kw):
            return L.plan_display(kw, desktop, modes)
        self.assertEqual(plan(), ("borderless", "2560x1440", False))
        self.assertEqual(plan(display_mode="borderless", window_mode="1600x900"), ("borderless", "2560x1440", False))
        self.assertEqual(plan(display_mode="windowed", window_mode="1600x900@60"), ("windowed", "1600x900", False))
        self.assertEqual(plan(display_mode="windowed", window_mode="2560x1440"), ("windowed", "1920x1200", False))
        self.assertEqual(plan(display_mode="windowed"), ("windowed", "1920x1200", False))
        self.assertEqual(plan(display_mode="fullscreen"), ("fullscreen", "2560x1440", True))
        self.assertEqual(plan(display_mode="fullscreen", window_mode="1600x900"), ("fullscreen", "1600x900", True))
        self.assertEqual(plan(display_mode="fullscreen", window_mode="2304x1296"), ("fullscreen", "2560x1440", True))

    def _chars(self, res="1920x1200@0", fs="false"):
        d = tempfile.mkdtemp(dir=TMP)
        files = []
        for acc, ch in (("1", "1"), ("1", "50000")):
            cdir = os.path.join(d, "Character", acc, ch)
            os.makedirs(cdir)
            pf = os.path.join(cdir, "gui_manager_persistence.xml")
            with open(pf, "w", encoding="utf-8") as f:
                f.write('<x><VideoOptions>\n<MEMBER_VIDEO_RESOLUTION> <Value Value="%s"/> </MEMBER_VIDEO_RESOLUTION>\n'
                        '<MEMBER_VIDEO_FULLSCREEN> <Value Value="%s"/> </MEMBER_VIDEO_FULLSCREEN>\n</VideoOptions></x>\n' % (res, fs))
            files.append(pf)
        return os.path.join(d, "Character", "*", "*", "gui_manager_persistence.xml"), files

    def _reg(self):
        k = winreg.OpenKey(winreg.HKEY_CURRENT_USER, DISPLAY_REG_KEY)
        try:
            return [winreg.QueryValueEx(k, n)[0] for n in ("Width", "Height", "FullScreen")]
        finally:
            winreg.CloseKey(k)

    def test_apply_display_per_server_copies_and_torn_files(self):
        """[settings 2026-10-23] the New UI's per-server copies (srv-<id> sub folder) are patched too; a torn file (client
        killed mid-save) is left alone for the client's .bak restore; the write is atomic (no temp file left)."""
        glob_, files = self._chars("1920x1200@0", "false")
        srv = os.path.join(os.path.dirname(files[1]), "srv-203.0.113.10_21000", "gui_manager_persistence.xml")
        os.makedirs(os.path.dirname(srv))
        shutil.copy(files[1], srv)
        torn = files[0]
        with open(torn, "r", encoding="utf-8") as f:
            t = f.read()
        with open(torn, "w", encoding="utf-8") as f:
            f.write(t[: len(t) * 2 // 3])
        L.apply_display({"display_mode": "windowed", "window_mode": "1600x900"}, DISPLAY_REG_KEY, glob_, self.MODES)
        for pf in (files[1], srv):
            with open(pf, encoding="utf-8") as f:
                self.assertIn('Value="1600x900@60"', f.read(), pf)
            self.assertFalse(os.path.exists(pf + ".launcher.tmp"))
        with open(torn, encoding="utf-8") as f:
            self.assertEqual(f.read(), t[: len(t) * 2 // 3])

    def test_apply_display_writes_both_stores(self):
        glob_, files = self._chars("1920x1200@0", "true")
        dm, msgs = L.apply_display({}, DISPLAY_REG_KEY, glob_, self.MODES)                            # borderless
        self.assertEqual(dm, "borderless")
        self.assertIn("borderless", msgs[0])
        self.assertEqual(self._reg(), [2560, 1440, 0])                                            # windowed at the desktop
        for pf in files:
            with open(pf, encoding="utf-8") as f:
                t = f.read()
            self.assertIn('MEMBER_VIDEO_RESOLUTION> <Value Value="2560x1440@144"/>', t)          # what login re-applies
            self.assertIn('MEMBER_VIDEO_FULLSCREEN> <Value Value="false"/>', t)
        self.assertEqual(L.apply_display({}, DISPLAY_REG_KEY, glob_, self.MODES)[1][1:], [])          # idempotent
        L.apply_display({"display_mode": "windowed"}, DISPLAY_REG_KEY, glob_, self.MODES)
        self.assertEqual(self._reg(), [1920, 1200, 0])
        L.apply_display({"display_mode": "fullscreen", "window_mode": "1600x900"}, DISPLAY_REG_KEY, glob_, self.MODES)
        self.assertEqual(self._reg(), [1600, 900, 1])
        with open(files[1], encoding="utf-8") as f:
            self.assertIn('MEMBER_VIDEO_FULLSCREEN> <Value Value="true"/>', f.read())
        # borderless must be exactly the desktop, windowed
        with self.assertRaises(ValueError):
            L.apply_window_mode("1920x1200", False, DISPLAY_REG_KEY, glob_, self.MODES, borderless=True)
        with self.assertRaises(ValueError):
            L.apply_window_mode("2560x1440", True, DISPLAY_REG_KEY, glob_, self.MODES, borderless=True)
        # a desktop that is not an adapter mode: nothing written, the start is not blocked
        dm, msgs = L.apply_display({}, DISPLAY_REG_KEY, glob_, ((3440, 1440), {(1920, 1080): [60]}))
        self.assertEqual((dm, len(msgs)), ("borderless", 1))
        self.assertEqual(self._reg(), [1600, 900, 1])

    def test_borderless_helper_signature_matches_patch_tool(self):
        sys.path.insert(0, str(dfi.SERVER_TOOLS32))
        import patch_sfmiddleware_borderless as P
        self.assertEqual(P.helper_bytes()[:len(L.BORDERLESS_HELPER_HEAD)], L.BORDERLESS_HELPER_HEAD)
        self.assertEqual(P.foff(P.HELPER_VA), L.BORDERLESS_HELPER_OFFSET)
        inst = tempfile.mkdtemp(dir=TMP)
        b = os.path.join(inst, "Build", "All", "Bin")
        os.makedirs(b)
        self.assertIsNone(L.borderless_supported(inst))                                           # no DLL
        with open(os.path.join(b, "sfmiddleware.dll"), "wb") as f:
            f.write(b"\0" * (L.BORDERLESS_HELPER_OFFSET + 0x100))
        self.assertFalse(L.borderless_supported(inst))                                            # original = zero padding
        with open(os.path.join(b, "sfmiddleware.dll"), "r+b") as f:
            f.seek(L.BORDERLESS_HELPER_OFFSET)
            f.write(P.helper_bytes())
        self.assertTrue(L.borderless_supported(inst))

    def test_patch_tool_on_a_copy(self):
        sys.path.insert(0, str(dfi.SERVER_TOOLS32))
        import patch_sfmiddleware_borderless as P
        src = P.DEFAULT_DLL
        if not os.path.isfile(src):
            self.skipTest("no sfmiddleware.dll in this tree")
        with open(src, "rb") as f:
            data = f.read()
        st = P.state(data)
        self.assertIn(st, ("original", "patched"))
        orig = data if st == "original" else P.apply_patches(data, False)
        self.assertEqual(P.sha256(orig), P.ORIGINAL_SHA256)
        new = P.apply_patches(orig, True)
        self.assertEqual((P.state(new), P.sha256(new)), ("patched", P.PATCHED_SHA256))
        self.assertEqual(P.apply_patches(new, False), orig)                                      # byte-exact revert
        changed = sum(1 for a, b in zip(orig, new) if a != b)
        self.assertLessEqual(changed, 4 + 0x4f + 4 + 8 + 21)                                       # sites A-E only
        d = tempfile.mkdtemp(dir=TMP)
        copy = os.path.join(d, "sfmiddleware.dll")
        with open(copy, "wb") as f:
            f.write(orig)
        self.assertEqual(P.main(["--apply", "--dll", copy]), 0)
        self.assertTrue(os.path.isfile(os.path.join(d, P.BACKUP_NAME)))
        self.assertEqual(P.main(["--apply", "--dll", copy]), 0)                                   # already patched
        self.assertEqual(P.main(["--revert", "--dll", copy]), 0)
        with open(copy, "rb") as f:
            self.assertEqual(f.read(), orig)
        with open(copy, "r+b") as f:                                                              # a foreign file
            f.seek(100)
            f.write(b"\x01")
        self.assertEqual(P.main(["--apply", "--dll", copy]), 2)

    def test_client_env_dpi_aware(self):
        env = core.client_env(r"C:\Games\DFI", {"PATH": "x"})
        self.assertEqual(env["__COMPAT_LAYER"], "HighDpiAware")
        env = core.client_env(r"C:\Games\DFI", {"__compat_layer": "RunAsInvoker"})
        self.assertEqual([k for k in env if k.upper() == "__COMPAT_LAYER"], ["__COMPAT_LAYER"])
        self.assertEqual(env["__COMPAT_LAYER"], "RunAsInvoker HighDpiAware")
        env = core.client_env(r"C:\Games\DFI", {"__COMPAT_LAYER": "HIGHDPIAWARE"})
        self.assertEqual(env["__COMPAT_LAYER"], "HIGHDPIAWARE")

    def test_list_modes_reads_adapter(self):
        desktop, modes = L.list_window_modes()
        self.assertTrue(modes)
        self.assertTrue(all(ok == (w < desktop[0] and h < desktop[1]) for w, h, _hz, ok in modes))


# ==================================================================================================== patch (scratch manifest)
def make_patchroot(n_files=6, big=600 * 1024):
    """A scratch 'install' with a few files, its manifest (build_manifest.py) and the patch root (manifest + files/)."""
    src = tempfile.mkdtemp(dir=TMP, prefix="src_")
    for i in range(n_files):
        p = os.path.join(src, "data", "dev", "dfdata", "xml-files", "f%d.xml" % i)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "wb") as f:
            f.write(os.urandom(big if i == 0 else 2000 + i * 100))
    jar = os.path.join(src, "Build", "All", "test1048.jar")
    os.makedirs(os.path.dirname(jar), exist_ok=True)
    with open(jar, "wb") as f:
        f.write(os.urandom(50000))
    root = tempfile.mkdtemp(dir=TMP, prefix="patchroot_")
    script = os.path.join(str(dfi.PATCHER32), "build_manifest.py")
    r = subprocess.run([sys.executable, "-I", script, "--root", src, "--version", "qt-test-1", "--out",
                        os.path.join(root, "manifest.json"), "--include", "data/dev/dfdata", "--include", "Build/All/test1048.jar"],
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    assert r.returncode == 0, r.stdout
    shutil.copytree(src, os.path.join(root, "files"))
    with open(os.path.join(root, "manifest.json"), encoding="utf-8") as f:
        m = json.load(f)
    return src, root, m


class PatchTests(unittest.TestCase):
    def test_patch_run_counts(self):
        src, root, m = make_patchroot()
        srv = mock_server.start_mock(MOCK_PATCH_PORT + 2, patch_root=root, tls=TLS)
        try:
            target = tempfile.mkdtemp(dir=TMP, prefix="target_")
            s = dict(core.DEFAULT_SETTINGS, install_dir=target, web_port_override=MOCK_PATCH_PORT + 2,
                     https_port_override=MOCK_PATCH_PORT + 2 + TLS_OFF, tls_pin=FP,
                     server_address="127.0.0.1:%d" % GAME_PORT)
            a = L.address_from_settings(s)
            self.assertTrue(a.manifest_url.startswith("https://"))
            self.assertIn("--tls-pin", L.patch_argv_for(s, a))
            for verify, want_rc in ((True, 1), (False, 0), (True, 0)):
                done = []
                run = L.PatchRun(L.patch_argv_for(dict(s, verify_only=verify), a), lambda line: None, done.append)
                run.start()
                run.join(60)
                snap = run.probe.snapshot()
                self.assertEqual(done, [want_rc], (verify, snap))
                self.assertEqual(snap["verify_total"], m["file_count"])
                self.assertEqual(snap["verified"], m["file_count"])
                if not verify:
                    self.assertEqual(snap["files"], m["file_count"])
                    self.assertEqual(snap["bytes"], m["total_size"])
                    self.assertEqual(run.probe.fraction(), 1.0)
            self.assertEqual(core.read_install_version(target), "qt-test-1")
            import patch_client
            self.assertFalse(hasattr(patch_client.verify_one, "__wrapped_by_probe__"))
            self.assertEqual(patch_client.verify_one.__name__, "verify_one")
            self.assertEqual(patch_client.Patcher.fetch.__qualname__, "Patcher.fetch")    # probe uninstalled
        finally:
            srv.shutdown()

    def test_speed_meter(self):
        sm = L.SpeedMeter(3.0)
        self.assertEqual(sm.sample(0, 0.0), 0.0)
        self.assertAlmostEqual(sm.sample(1000, 1.0), 1000.0)
        self.assertAlmostEqual(sm.sample(5000, 2.0), 2500.0)


# ==================================================================================================== UI (offscreen)
from PySide6.QtCore import QRectF  # noqa: E402
from PySide6.QtGui import QColor, QPainter  # noqa: E402
import launcher_app as A  # noqa: E402
A.EARLY_EXIT_S = 0          # [1.1.1] the fake client exits after ~2 s on purpose; RuntimeUiTests tests the early-exit dialog

APP = None


def app():
    global APP
    if APP is None:
        APP = A.make_app(["test"])
    return APP


def pump(seconds=0.05):
    t = time.time()
    while True:
        app().processEvents()
        if time.time() - t >= seconds:
            return
        time.sleep(0.01)


def wait_until(cond, timeout=15.0, msg=""):
    t = time.time()
    while time.time() - t < timeout:
        app().processEvents()
        if cond():
            pump(0.05)
            return
        time.sleep(0.02)
    raise AssertionError("timed out waiting: " + msg)


def shot(name, w, dialog=None):
    """Save the window (with the dialog composited over a dimmed window) to screenshots/<name>.png."""
    os.makedirs(SHOTS, exist_ok=True)
    pump(0.25)
    pm = w.grab()
    if dialog is not None:
        p = QPainter(pm)
        p.setRenderHint(QPainter.Antialiasing)
        inner = QRectF(pm.rect()).adjusted(A.SHADOW, A.SHADOW, -A.SHADOW, -A.SHADOW)
        p.setPen(QColor(0, 0, 0, 0))
        p.setBrush(QColor(4, 6, 10, 150))
        p.drawRoundedRect(inner, 10, 10)
        dp = dialog.grab()
        p.drawPixmap(int((pm.width() - dp.width()) / 2), int((pm.height() - dp.height()) / 2), dp)
        p.end()
    path = os.path.join(SHOTS, name + ".png")
    pm.save(path)
    return path


class UiTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        app()
        cls.inst = dev_install_dir("inst_")
        cls.fake = make_install(cls.inst)

    def settings(self, **kw):
        s = dict(core.DEFAULT_SETTINGS)
        s.update(install_dir=self.inst, java_path=self.fake, server_address="127.0.0.1:%d" % GAME_PORT,
                 web_port_override=MOCK_PORT, https_port_override=MOCK_PORT + TLS_OFF, tls_pin=FP,
                 minimize_on_play=False, log_dir=os.path.join(TMP, "uilogs"),
                 # [1.1.9] the window is the server list: no master here, the test server is a favourite (selected at start)
                 master_url="none", browser_favourites=[{"key": "127.0.0.1:%d" % GAME_PORT, "address": "127.0.0.1:%d" % GAME_PORT,
                                                         "name": "Darkfall Infinite (test)", "fp": FP, "web_port": MOCK_PORT,
                                                         "https_port": MOCK_PORT + TLS_OFF}])
        if "web_port_override" in kw and "https_port_override" not in kw:
            kw["https_port_override"] = kw["web_port_override"] + TLS_OFF      # the HTTPS twin (or nothing, for DEAD_PORT)
        s.update(kw)
        return s

    def window(self, **kw):
        self.blocks = PrivateBlocks(self.id().split(".")[-1][:12])
        w = A.LauncherWindow(self.settings(**kw), block_factory=self.blocks)
        w.show()
        self.addCleanup(lambda: (w.timer.stop(), w.hide(), w.deleteLater()))
        return w

    def test_01_startup_online(self):
        w = self.window()
        wait_until(lambda: w.pill.state == "online", msg="status online")
        wait_until(lambda: w.news.inner_lay.count() >= 3, msg="news")
        self.assertIn("17 PLAYERS", w.pill.text)
        self.assertIn("Connected to Darkfall Infinite", w.status.text())
        self.assertTrue(w.btn_update.badge)            # server version != installed (unpatched)
        self.assertEqual(w.f_server.text(), "127.0.0.1:%d" % GAME_PORT)
        print("screenshot:", shot("01_main_online", w))

    def test_02_offline(self):
        w = self.window(web_port_override=DEAD_PORT)
        wait_until(lambda: w.pill.state == "offline", msg="status offline")
        self.assertIn("does not answer right now", w.status.text())
        self.assertIn("does not answer", w.news.inner.findChildren(A.QLabel)[0].text())
        print("screenshot:", shot("02_offline", w))

    def test_03_create_account(self):
        w = self.window()
        wait_until(lambda: w.pill.state == "online")
        w.btn_create.click()
        d = w.dialog
        self.assertIsInstance(d, A.CreateAccountDialog)
        d.f_user.setText("x!")
        d.f_pw.setText("short")
        d.f_pw2.setText("other")
        d.f_mail.setText("not-an-email")
        d.btn_create.click()
        pump(0.1)
        self.assertTrue(d.e_user.isVisible() and d.e_pw.isVisible() and d.e_mail.isVisible())
        self.assertFalse(any(r == ("POST", "/api/account/register") for r in MOCK.state.requests[-3:]))
        print("screenshot:", shot("03_create_account_validation", w, d))
        # taken name -> server error shown in the banner
        d.f_user.setText("coronn")
        d.f_pw.setText("longpassword")
        d.f_pw2.setText("longpassword")
        d.f_mail.setText("")
        d.btn_create.click()
        wait_until(lambda: d.banner.isVisible() and d.btn_create.isEnabled(), msg="duplicate banner")
        self.assertIn("taken", d.banner.text())
        print("screenshot:", shot("04_create_account_taken", w, d))
        d.f_user.setText("Newcomer_7")
        d.btn_create.click()
        wait_until(lambda: d.done_ok, msg="created")
        self.assertIn("created", d.banner.text())
        self.assertEqual((w.f_user.text(), w.f_pw.text()), ("Newcomer_7", "longpassword"))
        print("screenshot:", shot("05_create_account_done", w, d))
        d.btn_create.click()             # "USE THIS ACCOUNT" closes
        pump(0.1)
        self.assertIsNone(w.dialog)
        self.assertEqual(MOCK.state.login({"username": "newcomer_7", "password": "longpassword"})["ok"], True)

    def test_04_login_picker_and_launch(self):
        w = self.window()
        wait_until(lambda: w.pill.state == "online")
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.remember.setChecked(True)
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.CharacterPicker), msg="picker")
        d = w.dialog
        self.assertEqual([c.cid for c in d.cards], [50000, 0])
        self.assertEqual(d.selected(), 50000)
        print("screenshot:", shot("06_character_picker", w, d))
        d.btn_play.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="client started")
        blk = self.blocks.made[0].read()
        self.assertEqual(blk, core.build_lobby_block("127.0.0.1", GAME_PORT, 1, 50000, "dfi1:dev", "coronn", "password123"))   # [1.1.9] the dev install's client token
        self.assertFalse(w.btn_login.isEnabled())
        self.assertIn("Game running", w.status.text())
        print("screenshot:", shot("07_game_running", w))
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=20, msg="client exited")
        self.assertIn("exited with code 7", w.status.text())
        self.assertIsNone(self.blocks.made[0].view)
        # remember me: DPAPI blob only, never the plain password
        with open(core.settings_path(), encoding="utf-8") as f:
            raw = f.read()
        self.assertNotIn("password123", raw)
        saved = json.loads(raw)
        self.assertEqual(core.unprotect_password(saved["password_dpapi"]), "password123")
        self.assertEqual(saved["account"], "coronn")
        w2 = A.LauncherWindow(core.load_settings(), autostart=False)
        self.assertEqual((w2.f_user.text(), w2.f_pw.text(), w2.remember.isChecked()), ("coronn", "password123", True))
        w2.deleteLater()
        print("screenshot:", shot("08_game_exited", w))

    def test_04b_picker_several_characters(self):
        """[1.1.3] an account with two characters: both listed, + create (2 of 4 used); the second one is played."""
        w = self.window()
        wait_until(lambda: w.pill.state == "online")
        w.f_user.setText("duo")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.CharacterPicker), msg="picker")
        d = w.dialog
        self.assertEqual([c.cid for c in d.cards], [50020, 50021, 0])
        self.assertEqual([c.name for c in d.cards[:2]], ["Aldric Vane", "Mira Vane"])
        self.assertEqual(d.cards[2].sub, "Opens character creation - 2 of 4 used")
        self.assertIsNone(d.limit_note)
        d._select(d.cards[1])
        self.assertEqual(d.selected(), 50021)
        print("screenshot:", shot("06b_character_picker_several", w, d))
        d.btn_play.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="client started")
        self.assertEqual(self.blocks.made[0].read(),
                         core.build_lobby_block("127.0.0.1", GAME_PORT, 1, 50021, "dfi1:dev", "duo", "password123"))
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=20, msg="client exited")
        # choosing "Create a new character" passes 0 (character creation)
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.CharacterPicker), msg="picker 2")
        d = w.dialog
        d._select(d.cards[2])
        d.btn_play.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="client started 2")
        self.assertEqual(self.blocks.made[1].read()[8:12], b"\0\0\0\0")
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=20, msg="client exited 2")

    def test_04c_picker_at_the_limit(self):
        """[1.1.3] 4 of 4 characters: no "Create a new character", a line says why; any of the four can be played."""
        w = self.window()
        wait_until(lambda: w.pill.state == "online")
        w.f_user.setText("veteran")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.CharacterPicker), msg="picker")
        d = w.dialog
        self.assertEqual([c.cid for c in d.cards], [50010, 50011, 50012, 50013])
        self.assertIsNotNone(d.limit_note)
        self.assertIn("4 of 4 characters", d.limit_note.text())
        d._select(d.cards[3])
        print("screenshot:", shot("06c_character_picker_limit", w, d))
        d.btn_play.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="client started")
        self.assertEqual(int.from_bytes(self.blocks.made[0].read()[8:12], "little"), 50013)
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=20, msg="client exited")

    def test_05_login_no_characters_and_override(self):
        w = self.window()
        w.f_user.setText("newbie")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="started without picker")
        self.assertIsNone(w.dialog)
        self.assertEqual(self.blocks.made[0].read()[8:12], b"\0\0\0\0")      # character id 0 = creation
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=20)
        # Advanced character id override skips the picker even with characters
        w.drawer.char.setValue(50001)
        w.f_user.setText("coronn")
        w.btn_login.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="started with override")
        self.assertIsNone(w.dialog)
        self.assertEqual(int.from_bytes(self.blocks.made[1].read()[8:12], "little"), 50001)
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=20)

    def test_06_wrong_password_and_empty_fields(self):
        w = self.window()
        w.btn_login.click()
        self.assertEqual(w.f_user.property("error"), "true")
        self.assertIn("Enter your account name", w.status.text())
        w.f_user.setText("coronn")
        w.f_pw.setText("nottheone")
        w.btn_login.click()
        wait_until(lambda: w.btn_login.isEnabled() and w.status_kind == "error", msg="rejected")
        self.assertIn("Wrong username or password", w.status.text())
        self.assertEqual(w.f_pw.property("error"), "true")
        self.assertEqual(self.blocks.made, [])           # nothing mapped, nothing started
        print("screenshot:", shot("09_wrong_password", w))
        w.f_server.setText("bad host name")
        w.btn_login.click()
        self.assertEqual(w.f_server.property("error"), "true")

    def test_06b_redesign_states(self):
        """[1.1.9] the states of the two-tab launcher, rendered (Source/notes/launcher_redesign.md)."""
        # first run: no server yet -> the Server Browser opens; the list unreachable -> its empty state with ADD SERVER
        w = self.window(master_url="https://127.0.0.1:%d/" % DEAD_PORT, browser_favourites=[], browser_recent=[],
                        server_address="", delivery_mode="library", library_dir=os.path.join(TMP, "lib_states"))
        wait_until(lambda: w.pages.currentWidget() is w.browser, msg="first run opens the browser")
        wait_until(lambda: w.browser.updated is not None and w.browser.empty.isVisible(), timeout=20, msg="empty state")
        self.assertIn("ADD SERVER", w.browser.empty.text())
        print("screenshot:", shot("50_browser_empty_no_master", w))
        w.browser.on_add()
        wait_until(lambda: w.dialog is not None, msg="add server dialog")
        print("screenshot:", shot("51_add_server", w, w.dialog))
        w.dialog.reject()
        pump(0.2)
        w.switch_tab("play")
        pump(0.2)
        self.assertTrue(w.prompt.isVisible())
        self.assertFalse(w.login_box.isVisible())
        print("screenshot:", shot("52_play_first_run_pick_a_server", w))
        w.btn_pick.click()
        self.assertIs(w.pages.currentWidget(), w.browser)
        # the last server: name, mode, its account fields and PLAY; no address field, no UPDATE
        w2 = self.window()
        wait_until(lambda: w2.pill.state == "online" and "MMO" in w2.sub.text(), msg="server header")
        self.assertTrue(w2.login_box.isVisible())
        self.assertFalse(w2.f_server.isVisible() or w2.btn_update.isVisible())
        print("screenshot:", shot("53_play_last_server", w2))
        # wrong password: said inline, under PLAY
        w2.f_user.setText("coronn")
        w2.f_pw.setText("nottheone")
        w2.btn_login.click()
        wait_until(lambda: w2.btn_login.isEnabled() and w2.inline.isVisible(), msg="inline error")
        self.assertIn("Wrong username or password", w2.inline.text())
        print("screenshot:", shot("54_wrong_password_inline", w2))
        # settings: players' options; developer options folded away
        w2.toggle_advanced()
        pump(0.4)
        self.assertFalse(w2.drawer.dev.isVisible())
        print("screenshot:", shot("55_settings", w2))
        w2.drawer.btn_dev.click()
        pump(0.2)
        print("screenshot:", shot("55b_settings_developer", w2))
        w2.close_advanced()
        # a server that does not answer
        w3 = self.window(web_port_override=DEAD_PORT)
        wait_until(lambda: w3.pill.state == "offline", timeout=20, msg="offline")
        print("screenshot:", shot("56_server_offline", w3))

    def test_07_api_offline_play_anyway(self):
        w = self.window(web_port_override=DEAD_PORT)
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.MessageDialog), msg="play anyway prompt")
        print("screenshot:", shot("10_account_service_offline", w, w.dialog))
        w.dialog.btn_secondary.click()
        pump(0.1)
        self.assertTrue(w.btn_login.isEnabled())
        self.assertEqual(self.blocks.made, [])
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.MessageDialog))
        w.dialog.btn_primary.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="started anyway")
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=20)

    def test_08_missing_install_refused(self):
        w = self.window(install_dir=os.path.join(TMP, "nope"), java_path="")
        w.f_user.setText("newbie")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.MessageDialog), msg="install problem dialog")
        self.assertIn("cannot start", w.status.text().lower())
        self.assertEqual(self.blocks.made, [])
        w.dialog.btn_primary.click()

    def test_09_update_with_progress(self):
        src, root, m = make_patchroot(n_files=8, big=1536 * 1024)
        srv = mock_server.start_mock(MOCK_PATCH_PORT, patch_root=root, throttle_kbps=150, tls=TLS)
        try:
            target = tempfile.mkdtemp(dir=TMP, prefix="uitarget_")
            w = self.window(install_dir=target, web_port_override=MOCK_PATCH_PORT)
            wait_until(lambda: w.pill.state == "online")
            w.btn_update.click()
            wait_until(lambda: "Downloading" in w.prog_title.text() and w.patch.probe.snapshot()["bytes"] > 200000,
                       timeout=30, msg="downloading")
            self.assertIn("of %d files" % m["file_count"], w.prog_detail.text())
            self.assertIn("/s", w.prog_detail.text())
            self.assertFalse(w.btn_login.isEnabled())
            print("screenshot:", shot("11_update_progress", w))
            wait_until(lambda: w.patch is None, timeout=60, msg="update done")
            self.assertEqual(w.prog_title.text(), "Up to date")
            self.assertEqual(w.bar_prog.value(), 1000)
            self.assertIn("up to date", w.status.text())
            self.assertEqual(core.read_install_version(target), "qt-test-1")
            for rel in m["files"]:
                with open(os.path.join(src, *rel.split("/")), "rb") as a, open(os.path.join(target, *rel.split("/")), "rb") as b:
                    self.assertEqual(a.read(), b.read(), rel)
            print("screenshot:", shot("12_update_done", w))
            # verify-only mode (Advanced): passes now, then reports a damaged file
            w.drawer.verify_only.setChecked(True)
            w.btn_update.click()
            wait_until(lambda: w.patch is None, timeout=60)
            self.assertEqual(w.prog_title.text(), "Up to date")
            with open(os.path.join(target, "data", "dev", "dfdata", "xml-files", "f3.xml"), "ab") as f:
                f.write(b"damage")
            w.btn_update.click()
            wait_until(lambda: w.patch is None, timeout=60)
            self.assertEqual(w.prog_title.text(), "Files differ")
            self.assertIn("1 file(s) differ", w.status.text())
            print("screenshot:", shot("13_verify_found_difference", w))
            # a server without a patch -> clear failure
            w.drawer.verify_only.setChecked(False)
            w.drawer.patch_url.setText("http://127.0.0.1:%d/patch/" % DEAD_PORT)
            w.btn_update.click()
            wait_until(lambda: w.patch is None, timeout=60)
            self.assertEqual(w.prog_title.text(), "Update failed")
            self.assertIn("Update failed", w.status.text())
        finally:
            srv.shutdown()

    def test_10_advanced_drawer(self):
        w = self.window()
        wait_until(lambda: w.pill.state == "online")
        w.btn_gear.click()
        pump(0.4)
        self.assertTrue(w.drawer.isVisible())
        self.assertFalse(hasattr(w.drawer, "ui"))               # [1.1.2] no Interface choice any more
        self.assertNotIn("Classic", " ".join(l.text() for l in w.drawer.findChildren(A.QLabel)))
        self.assertIn("127.0.0.1:%d" % MOCK_PORT, w.drawer.port_hint.text())
        # [1.1.4] display mode: borderless by default (desktop only, list locked), windowed lists smaller sizes
        d = w.drawer
        self.assertEqual(d.display.value(), "borderless")
        self.assertEqual((d.window.count(), d.window.isEnabled()), (1, False))
        self.assertIn("(desktop)", d.window.currentText())
        self.assertIn("without a frame", d.window_hint.text())
        print("screenshot:", shot("14_advanced", w))
        d.display.set_value("windowed")
        pump(0.05)
        desktop = w.desktop
        sizes = [d.window.itemData(i) for i in range(d.window.count())]
        self.assertTrue(sizes and all(int(x.split("x")[0]) < desktop[0] and int(x.split("x")[1]) < desktop[1] for x in sizes))
        self.assertTrue(d.window.isEnabled())
        d.display.set_value("fullscreen")
        pump(0.05)
        self.assertGreaterEqual(d.window.count(), len(sizes))
        self.assertEqual(d.window.currentData(), sizes[0])                       # keeps the window size when it fits
        d.window.setCurrentIndex(d.window.findData("%dx%d" % tuple(desktop)))
        print("screenshot:", shot("14b_advanced_fullscreen", w))
        d.display.set_value("borderless")
        pump(0.05)
        w.drawer.game_port.setValue(18011)
        w.drawer.btn_done.click()
        pump(0.1)
        self.assertFalse(w.drawer.isVisible())
        saved = core.load_settings()
        self.assertEqual(saved["game_port_override"], 18011)
        self.assertNotIn("ui_choice", saved)
        self.assertEqual((saved["display_mode"], saved["window_fullscreen"]), ("borderless", False))

    def test_11_first_run_defaults_from_package(self):
        pkg = tempfile.mkdtemp(dir=TMP, prefix="pkg_")
        make_install(pkg, ui=("override",))
        with open(os.path.join(pkg, "player_defaults.json"), "w") as f:
            json.dump({"server_host": "play.example.org", "server_port": 21000, "web_port": 21080, "https_port": 21443,
                       "tls_pin": FP, "patch_url": "https://play.example.org:21443/patch/"}, f)
        s = dict(core.DEFAULT_SETTINGS, install_dir=pkg)
        self.assertTrue(L.first_run_defaults(s))
        self.assertEqual(s["server_address"], "play.example.org")
        self.assertEqual(L.resolve_override_dir(pkg), (os.path.join(pkg, "override"), ""))  # = New UI
        self.assertEqual((s["tls_pin"], s["patch_url_override"], s["https_port_override"]), (FP, "", 0))
        self.assertEqual(L.address_from_settings(s).manifest_url, "https://play.example.org:21443/patch/manifest.json")
        self.assertEqual(L.find_install_near(os.path.join(pkg, "Launcher", "DarkfallInfiniteLauncher")), pkg)

    def test_12_identity_changed_certificate(self):
        """[1.1.8] the server's certificate differs from the one remembered for it: ONE plain warning, nothing sent;
        Cancel keeps it refused, Continue stores the new identity."""
        import identity
        key = identity.key_of("127.0.0.1", GAME_PORT)
        identity.accept(key, cert="00" * 32)                     # as if the player had seen another certificate before
        self.addCleanup(lambda: identity.accept(key, cert=FP))
        w = self.window()
        wait_until(lambda: w.pill.text == "IDENTITY CHANGED", msg="identity pill")
        n = len(MOCK.state.requests)
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.MessageDialog), msg="identity warning")
        text = " ".join(l.text() for l in w.dialog.findChildren(A.QLabel))
        self.assertIn("identity changed since you last played", text)
        self.assertNotIn("SHA", text)                            # no key / fingerprint talk
        print("screenshot:", shot("33_identity_changed", w, w.dialog))
        self.assertEqual(self.blocks.made, [])
        self.assertFalse(any(r[0] == "POST" for r in MOCK.state.requests[n:]))   # the password never left
        w.dialog.btn_secondary.click()                           # Cancel
        pump(0.2)
        self.assertEqual(identity.get(key)["cert"], "00" * 32)
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.MessageDialog), msg="identity warning again")
        w.dialog.btn_primary.click()                             # Continue: the new certificate is remembered
        wait_until(lambda: identity.get(key)["cert"] == FP, msg="new identity stored")
        wait_until(lambda: w.pill.state == "online", msg="online again")


# ==================================================================================================== TLS pinning
class TlsTests(unittest.TestCase):
    def test_pinned_and_wrong_pin(self):
        a = L.parse_address("127.0.0.1:%d" % GAME_PORT, https_port_override=MOCK_PORT + TLS_OFF, tls_pin=FP)
        self.assertEqual(a.api().status()["online"], 17)
        self.assertEqual(a.api().login("coronn", "password123")["account"], "coronn")
        n = len(MOCK.state.requests)
        # [1.1.8] a pin from a package / the list counts while nothing is remembered for that server (another game port here)
        bad = L.parse_address("127.0.0.1:%d" % (GAME_PORT + 77), https_port_override=MOCK_PORT + TLS_OFF, tls_pin="AB" * 32)
        with self.assertRaises(ApiError) as cm:
            bad.api().login("coronn", "password123")
        self.assertEqual(cm.exception.kind, "tls")
        self.assertEqual(MOCK.state.requests[n:], [])     # refused after the handshake, before any request byte

    def test_trust_on_first_use(self):
        import tlspin
        known = os.path.join(TMP, "known_%d.json" % os.getpid())
        port = MOCK_PATCH_PORT + 5
        srv = mock_server.start_mock(port, tls=TLS)
        try:
            op = tlspin.build_opener(known_file=known)
            with op.open("https://127.0.0.1:%d/api/status" % (port + TLS_OFF), timeout=5) as r:
                self.assertEqual(r.status, 200)
            with open(known, encoding="utf-8") as f:
                self.assertEqual(json.load(f), {"127.0.0.1:%d" % (port + TLS_OFF): FP})
        finally:
            srv.shutdown()
        cert2, key2, fp2 = mock_server.make_test_cert(os.path.join(TMP, "tls2"))
        self.assertNotEqual(fp2, FP)
        srv = mock_server.start_mock(port, tls=(cert2, key2))
        try:
            api = ApiClient("https://127.0.0.1:%d/" % (port + TLS_OFF), opener=tlspin.build_opener(known_file=known))
            with self.assertRaises(ApiError) as cm:
                api.login("coronn", "password123")
            self.assertEqual(cm.exception.kind, "tls")
            self.assertIn("changed", str(cm.exception))
            self.assertFalse(any(r[0] == "POST" for r in srv.state.requests))
        finally:
            srv.shutdown()

    def test_patch_client_wrong_pin_fails(self):
        src, root, m = make_patchroot(n_files=2)
        srv = mock_server.start_mock(MOCK_PATCH_PORT + 6, patch_root=root, tls=TLS)
        try:
            target = tempfile.mkdtemp(dir=TMP, prefix="pintarget_")
            url = "https://127.0.0.1:%d/patch/manifest.json" % (MOCK_PATCH_PORT + 6 + TLS_OFF)
            lines = []
            rc = core.run_patch_client([url, "--target", target, "--tls-pin", "CD" * 32], lines.append)
            self.assertNotEqual(rc, 0)
            self.assertTrue(any("changed" in l for l in lines), lines[-3:])
            rc = core.run_patch_client([url, "--target", target, "--tls-pin", FP], lines.append)
            self.assertEqual(rc, 0, lines[-5:])
        finally:
            srv.shutdown()


# ==================================================================================================== SERVER BROWSER
# The real master list service (Server\master_list\master_list.py) on 127.0.0.1:18950 over HTTPS (throwaway certificate,
# pinned like the shipped launcher pins the official one) + mock gates that register through real heartbeats and are
# verified back by the master. allow_private is on only because everything runs on 127.0.0.1.
sys.path.insert(0, str(dfi.MASTER_LIST))
import master_list  # noqa: E402
import server_browser as SB  # noqa: E402

BR_MASTER = 18950
INSTALLED = "1048p-2026.10.21"
BR_GATES = [  # (web port, game port, name, region, online, max, version)
    (18101, 18011, "Agon Prime", "NA East", 17, 200, INSTALLED),
    (18102, 18012, "Frostrow PvP", "EU West", 3, 50, "1048p-2026.10.15"),
    (18103, 18013, "Sanctuary RP", "NA West", 50, 50, INSTALLED),
    (18104, 18014, "Old Guard", "Oceania", 2, 100, INSTALLED),
]
for _w, _g, *_r in BR_GATES:
    assert _w + TLS_OFF not in (21443,) and not 31000 <= _w < 32000


def master_call(path, body, pin):
    import ssl as _ssl
    import http.client as _hc
    ctx = _ssl.SSLContext(_ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname, ctx.verify_mode = False, _ssl.CERT_NONE
    c = _hc.HTTPSConnection("127.0.0.1", BR_MASTER, timeout=15, context=ctx)
    c.request("POST", path, body=json.dumps(body).encode(), headers={"Content-Type": "application/json"})
    import hashlib as _h
    assert _h.sha256(c.sock.getpeercert(True)).hexdigest().upper() == pin
    r = c.getresponse()
    return r.status, json.loads(r.read())


class BrowserLogicTests(unittest.TestCase):
    def test_entry_validation(self):
        good = {"host": "Play.Example.org", "game_port": 21000, "web_port": 21080, "https_port": 21443, "fingerprint": "ab" * 32,
                "name": "  <b>Bold</b>\x07 name ", "online": 5, "max_players": 100, "website": "javascript:alert(1)",
                "discord": "https://discord.gg/abc", "description": "x" * 900}
        e = SB.ServerEntry.from_master(good)
        self.assertEqual((e.key, e.address, e.name), ("play.example.org:21000", "play.example.org", "<b>Bold</b> name"))
        self.assertEqual((e.website, e.discord, len(e.description)), ("", "https://discord.gg/abc", 300))
        for bad in ({"host": "bad host"}, {"fingerprint": "zz"}, {"game_port": 0}, {"https_port": "21443"}, {"host": "::1"}):
            d = dict(good)
            d.update(bad)
            self.assertIsNone(SB.ServerEntry.from_master(d), bad)
        self.assertIsNone(SB.ServerEntry.from_master("nope"))
        e = SB.ServerEntry.from_master(dict(good, online=500))
        self.assertEqual(e.online, 100)                     # never more than max
        self.assertTrue(e.full)

    def test_filters(self):
        mk = lambda n, g, on, mx, v, fe="up": SB.ServerEntry("127.0.0.1", g, name=n, online=on, max_players=mx, version=v, frontend=fe,
                                                             fingerprint="AB" * 32, region="EU West")
        es = [mk("Alpha", 1, 1, 10, "v1"), mk("Beta", 2, 10, 10, "v1"), mk("Gamma", 3, 0, 10, "v2"), mk("Delta", 4, 0, 10, "v1", "down")]
        k = [e.key for e in es]
        names = lambda r: [e.name for e in r]
        self.assertEqual(names(SB.filter_entries(es, "gam")), ["Gamma"])
        self.assertEqual(names(SB.filter_entries(es, "eu west")), ["Alpha", "Beta", "Gamma", "Delta"])
        self.assertEqual(names(SB.filter_entries(es, hide_full=True)), ["Alpha", "Gamma", "Delta"])
        self.assertEqual(names(SB.filter_entries(es, hide_offline=True, pings={k[0]: 5, k[2]: None})), ["Alpha", "Beta"])
        self.assertEqual(names(SB.filter_entries(es, same_version=True, installed_version="v1")), ["Alpha", "Beta", "Delta"])
        self.assertEqual(len(SB.filter_entries(es, same_version=True, installed_version="unpatched")), 4)
        self.assertEqual(names(SB.filter_entries(es, view="fav", favourites=[k[1]])), ["Beta"])
        self.assertEqual(names(SB.filter_entries(es, view="recent", recent=[k[3], k[0]])), ["Alpha", "Delta"])

    def test_connect_pins_recent_favourites(self):
        s = dict(core.DEFAULT_SETTINGS)
        s.update(server_address="home.example.org", tls_pin="11" * 32, server_pins={}, browser_recent=[], browser_favourites=[])
        self.assertEqual(SB.seed_pin(s), "home.example.org:21000")
        self.assertEqual(s["server_pins"], {"home.example.org:21000": "11" * 32})
        e = SB.ServerEntry("play.example.org", 22000, 22090, 22500, name="Other", fingerprint="22" * 32)
        SB.apply_connect(s, e)
        self.assertEqual((s["server_address"], s["web_port_override"], s["https_port_override"], s["tls_pin"]),
                         ("play.example.org:22000", 22090, 22500, "22" * 32))
        self.assertEqual(s["server_pins"]["home.example.org:21000"], "11" * 32)      # the old server keeps its own pin
        a = L.address_from_settings(s)
        self.assertEqual((a.game_port, a.web_port, a.https_port, a.tls_pin), (22000, 22090, 22500, "22" * 32))
        self.assertEqual(s["browser_recent"], [])                                     # only a real game start counts as played
        SB.mark_played(s, s["server_address"], 0, "coronn", "Other")
        r = s["browser_recent"][0]
        self.assertEqual((r["key"], r["account"], r["name"], r["https_port"], r["fp"]),
                         ("play.example.org:22000", "coronn", "Other", 22500, "22" * 32))
        self.assertEqual(SB.ago(r["time"]), "just now")
        self.assertEqual(SB.ago(time.time() - 7300), "2 h ago")
        self.assertEqual(SB.ago(time.time() - 3 * 86400), "3 days ago")
        back = SB.ServerEntry.from_record(r, s["server_pins"])
        self.assertEqual((back.key, back.https_port, back.web_port, back.fingerprint, back.listed),
                         ("play.example.org:22000", 22500, 22090, "22" * 32, False))
        self.assertTrue(SB.toggle_favourite(s, e))
        self.assertEqual(SB.favourite_keys(s), ["play.example.org:22000"])
        self.assertFalse(SB.toggle_favourite(s, e))
        with self.assertRaises(ValueError):
            SB.add_favourite_address(s, "bad host!")
        f = SB.add_favourite_address(s, "friend.example.org:23000", "Friend")
        self.assertEqual((f.key, SB.favourite_keys(s)), ("friend.example.org:23000", ["friend.example.org:23000"]))
        for _ in range(20):
            SB.mark_played(s, "x%d.example.org" % _, 0, "a")
        self.assertEqual(len(s["browser_recent"]), SB.MAX_RECENT)

    def test_master_client_pin_and_errors(self):
        with self.assertRaises(SB.MasterError) as cm:
            SB.fetch_list("https://127.0.0.1:%d/" % DEAD_PORT, "AB" * 32, timeout=2)
        self.assertEqual(cm.exception.kind, "offline")


class BrowserUiTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        app()
        cls.inst = dev_install_dir("brinst_")
        cls.fake = make_install(cls.inst)
        with open(os.path.join(cls.inst, ".patch_state.json"), "w") as f:
            json.dump({"version": INSTALLED}, f)
        mcert, mkey, cls.mfp = mock_server.make_test_cert(os.path.join(TMP, "master_tls"))
        cfg = master_list.load_config(None, {"bind": "127.0.0.1", "port": BR_MASTER, "cert": mcert, "key": mkey, "state_file": "",
                                             "banlist": "", "allow_private": True, "heartbeats_per_minute": 1000})
        cls.master = master_list.start(cfg)
        cls.gates = []
        news = [{"date": "2026-10-22", "title": "Siege tonight", "body": "Clan war at 20:00 server time. Bring siege stones."}]
        for i, (web, game, name, region, online, mx, ver) in enumerate(BR_GATES):
            secret = ("gate%d" % i) * 4 + "_listing_secret_0123456789"
            g = mock_server.start_mock(web, tls=TLS, online=online, name=name, version=ver, listing=master_list.listing_key(secret),
                                       motd="Welcome to %s!" % name, news=news)
            cls.gates.append(g)
            st, ans = master_call("/api/heartbeat", {
                "secret": secret, "name": name, "region": region, "max_players": mx, "online": online, "version": ver,
                "host": "127.0.0.1", "game_port": game, "web_port": web, "https_port": web + TLS_OFF, "fingerprint": FP,
                "description": "%s - a %s server for the browser test." % (name, region),
                "website": "https://example.org/%d" % i}, cls.mfp)
            assert st == 200 and ans["verified"], ans
        cls.gates[3].shutdown()                  # listed, then its gate went away -> ping fails -> "offline"
        cls.gates[3] = None

    @classmethod
    def tearDownClass(cls):
        for g in cls.gates:
            if g is not None:
                g.shutdown()
        cls.master.shutdown()
        cls.master.server_close()

    def settings(self, **kw):
        now = int(time.time())
        s = dict(core.DEFAULT_SETTINGS)
        s.update(install_dir=self.inst, java_path=self.fake, server_address="127.0.0.1:%d" % GAME_PORT,
                 web_port_override=MOCK_PORT, https_port_override=MOCK_PORT + TLS_OFF, tls_pin=FP, ui_choice="newui",
                 minimize_on_play=False, log_dir=os.path.join(TMP, "uilogs"),
                 master_url="https://127.0.0.1:%d/" % BR_MASTER, master_pin=self.mfp, server_pins={},
                 browser_view="all", browser_search="", browser_hide_full=False, browser_hide_offline=False,
                 browser_same_version=False,
                 browser_favourites=[{"key": "127.0.0.1:%d" % GAME_PORT, "address": "127.0.0.1:%d" % GAME_PORT,
                                      "name": "Home (private)", "fp": FP, "web_port": MOCK_PORT, "https_port": MOCK_PORT + TLS_OFF}],
                 browser_recent=[{"key": "127.0.0.1:18012", "address": "127.0.0.1:18012", "name": "Frostrow PvP", "fp": FP,
                                  "web_port": 18102, "https_port": 18102 + TLS_OFF, "time": now - 7300, "account": "coronn"},
                                 {"key": "127.0.0.1:18015", "address": "127.0.0.1:18015", "name": "Lost Isles (old)", "fp": "",
                                  "https_port": 18998, "time": now - 3 * 86400 - 60, "account": "newbie"}])
        s.update(kw)
        return s

    def window(self, **kw):
        self.blocks = PrivateBlocks(self.id().split(".")[-1][:12])
        w = A.LauncherWindow(self.settings(**kw), block_factory=self.blocks)
        w.show()
        self.addCleanup(lambda: (w.timer.stop(), w.browser.timer.stop(), w.hide(), w.deleteLater()))
        return w

    def open_browser(self, w, rows=6):
        w.switch_tab("browser")
        b = w.browser
        wait_until(lambda: b.updated is not None and len(b.entries) >= rows and len(b.pings) >= rows
                   and all(e.online >= 0 for e in b.entries if not e.listed and b.pings.get(e.key)), timeout=20, msg="list + pings")
        pump(0.3)
        return b

    def rows(self, b):
        return [b.tree.topLevelItem(i).text(1) for i in range(b.tree.topLevelItemCount())]

    def test_20_list_and_offline(self):
        w = self.window()
        b = self.open_browser(w)
        self.assertIs(w.pages.currentWidget(), b)
        rows = self.rows(b)                                          # default sort: players, most first
        self.assertEqual(rows[0], "Sanctuary RP")
        self.assertEqual(sorted(rows[1:3]), ["Agon Prime", "Home (private)"])
        self.assertEqual(rows[3:], ["Frostrow PvP", "Old Guard", "Lost Isles (old)"])
        it = {b.tree.topLevelItem(i).text(1): b.tree.topLevelItem(i) for i in range(b.tree.topLevelItemCount())}
        self.assertEqual(it["Agon Prime"].text(3), "17 / 200")
        self.assertTrue(it["Agon Prime"].text(5).endswith("ms"))
        self.assertEqual(it["Old Guard"].text(5), "offline")
        self.assertEqual(it["Lost Isles (old)"].text(5), "offline")
        self.assertEqual(it["Home (private)"].text(3), "17")           # status asked directly (not on the list)
        self.assertEqual(it["Home (private)"].text(0), "★")
        self.assertIn("6 servers", b.count.text())                     # [1.1.9] what the list shows
        print("screenshot:", shot("15_server_browser", w))

    def test_21_filters_favourites_recent(self):
        w = self.window()
        b = self.open_browser(w)
        b.search.setText("frost")
        self.assertEqual(self.rows(b), ["Frostrow PvP"])
        b.search.setText("")
        b.hide_full.setChecked(True)
        self.assertNotIn("Sanctuary RP", self.rows(b))
        b.hide_offline.setChecked(True)
        self.assertNotIn("Old Guard", self.rows(b))
        self.assertNotIn("Lost Isles (old)", self.rows(b))
        b.same_version.setChecked(True)
        self.assertNotIn("Frostrow PvP", self.rows(b))
        for t in (b.hide_full, b.hide_offline, b.same_version):
            t.setChecked(False)
        # star on a row -> favourite; Favourites view
        agon = [b.tree.topLevelItem(i) for i in range(b.tree.topLevelItemCount()) if b.tree.topLevelItem(i).text(1) == "Agon Prime"][0]
        b._item_clicked(agon, 0)
        self.assertIn("127.0.0.1:18011", SB.favourite_keys(w.s))
        b.view.set_value("fav")
        self.assertEqual(sorted(self.rows(b)), ["Agon Prime", "Home (private)"])
        print("screenshot:", shot("16_favourites", w))
        # Recently played: newest first, "2 h ago  ·  coronn", the offline unlisted one greyed
        b.view.set_value("recent")
        self.assertEqual(self.rows(b), ["Frostrow PvP", "Lost Isles (old)"])
        self.assertEqual(b.tree.headerItem().text(2), "LAST PLAYED")
        self.assertEqual(b.tree.topLevelItem(0).text(2), "2 h ago  ·  coronn")
        self.assertEqual(b.tree.topLevelItem(1).text(2), "3 days ago  ·  newbie")
        self.assertEqual(b.tree.topLevelItem(1).text(5), "offline")
        b.select("127.0.0.1:18012")
        wait_until(lambda: "Welcome to Frostrow" in b.d_motd.text(), msg="recent details")
        self.assertIn("Last played 2 h ago as coronn", b.d_desc.text())
        print("screenshot:", shot("17_recently_played", w))
        # both lists survive a restart (settings file)
        w.save()
        s2 = core.load_settings()
        self.assertIn("127.0.0.1:18011", SB.favourite_keys(s2))
        self.assertEqual(SB.recent_keys(s2)[:2], ["127.0.0.1:18012", "127.0.0.1:18015"])
        self.assertEqual(s2["browser_view"], "recent")

    def test_22_details_trust_connect_play(self):
        w = self.window(browser_recent=[])
        b = self.open_browser(w, rows=5)
        b.select("127.0.0.1:18011")
        wait_until(lambda: "Welcome to Agon Prime!" in b.d_motd.text(), msg="details from the server itself")
        self.assertIn("Siege tonight", b.d_news.text())
        self.assertEqual(b.d_name.text(), "Agon Prime")
        self.assertFalse(b.d_fp.isVisible())                     # [1.1.8] no certificate talk
        self.assertTrue(b.btn_web.isVisible())
        print("screenshot:", shot("18_server_details", w))
        b.btn_connect.click()                                     # [1.1.8] a new server is trusted quietly: no dialog
        pump(0.1)
        self.assertIsNone(w.dialog)
        self.assertIs(w.pages.currentWidget(), w.play_page)
        self.assertEqual(w.f_server.text(), "127.0.0.1:18011")
        self.assertEqual((w.s["web_port_override"], w.s["https_port_override"], w.s["tls_pin"]), (18101, 18101 + TLS_OFF, FP))
        self.assertEqual(w.s["server_pins"]["127.0.0.1:18011"], FP)
        self.assertEqual(w.s["server_pins"]["127.0.0.1:%d" % GAME_PORT], FP)          # the home server keeps its pin
        wait_until(lambda: w.pill.state == "online" and "17 PLAYERS" in w.pill.text, msg="status of the chosen server")
        wait_until(lambda: w.news.motd.text() == "Welcome to Agon Prime!", msg="motd of the chosen server")
        print("screenshot:", shot("20_connected_from_browser", w))
        # second connect: already trusted -> no dialog
        w.switch_tab("browser")
        b.select("127.0.0.1:18011")
        b.btn_connect.click()
        pump(0.1)
        self.assertIsNone(w.dialog)
        self.assertIs(w.pages.currentWidget(), w.play_page)
        # play -> Recently played gets this server with the account
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.CharacterPicker), msg="picker")
        w.dialog.btn_play.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="client started")
        self.assertEqual(self.blocks.made[0].read(), core.build_lobby_block("127.0.0.1", 18011, 1, 50000, "dfi1:dev", "coronn", "password123"))
        r = w.s["browser_recent"][0]
        self.assertEqual((r["key"], r["account"], r["name"]), ("127.0.0.1:18011", "coronn", "Agon Prime"))
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=20, msg="client exited")
        # typing the home address again brings back the home pin (per-server pins), and that server is trusted
        w.f_server.setText("127.0.0.1:%d" % GAME_PORT)
        w.drawer.web_port.setValue(MOCK_PORT)
        w.drawer.https_port.setValue(MOCK_PORT + TLS_OFF)
        w._server_edited()
        self.assertEqual(w.drawer.tls_pin.text(), FP)
        wait_until(lambda: w.pill.state == "online" and w.status_info.get("name") == "Darkfall Infinite", msg="home again")

    def test_23_add_by_address_and_untrusted_master(self):
        w = self.window(browser_favourites=[], browser_recent=[], master_pin="00" * 32)
        w.switch_tab("browser")
        b = w.browser
        wait_until(lambda: b.updated is not None, msg="list attempt")
        self.assertIn("identity check failed", b.list_error)
        self.assertTrue(b.empty.isVisible())
        self.assertIn("could not be loaded", b.empty.text())
        b.on_add()
        d = w.dialog
        import browser_page
        self.assertIsInstance(d, browser_page.AddServerDialog)
        d.f_addr.setText("bad host!")
        d.submit()
        self.assertTrue(d.err.isVisible())
        d.f_addr.clear()
        d.f_addr.insert("127.0.0.1:%d" % GAME_PORT)          # typing clears the error
        self.assertFalse(d.err.isVisible())
        d.f_name.setText("My friend's server")
        print("screenshot:", shot("21_add_server", w, d))
        d.submit()
        pump(0.1)
        self.assertIsNone(w.dialog)
        self.assertEqual(SB.favourite_keys(w.s), [])                     # [1.1.9] an added server lands in Recent
        self.assertEqual(SB.recent_keys(w.s)[0], "127.0.0.1:%d" % GAME_PORT)
        self.assertEqual(self.rows(b), ["My friend's server"])
        self.assertEqual(b.selected_key, "127.0.0.1:%d" % GAME_PORT)

    def test_24_server_text_is_plain(self):
        w = self.window(browser_favourites=[], browser_recent=[])
        b = w.browser
        e = SB.ServerEntry("127.0.0.1", 18017, name="<b>Bold</b><img src=x>", description="<a href='x'>click</a>",
                           fingerprint=FP)
        b.entries, b.by_key, b.selected_key = [e], {e.key: e}, e.key
        b._show_details(e)
        for l in (b.d_name, b.d_desc, b.d_motd, b.d_news, b.d_sub):
            self.assertEqual(l.textFormat(), A.Qt.PlainText)
        self.assertEqual(b.d_name.text(), "<b>Bold</b><img src=x>")
        self.assertEqual(w.status.textFormat(), A.Qt.PlainText)
        self.assertEqual(w.news.motd.textFormat(), A.Qt.PlainText)


# ==================================================================================================== 1.1.1: runtime check + defaults
def fake_sysdir(name, dlls=()):
    d = os.path.join(TMP, "sys_" + name)
    os.makedirs(d, exist_ok=True)
    for x in dlls:
        with open(os.path.join(d, x), "wb") as f:
            f.write(b"MZ")
    return d


class RuntimeTests(unittest.TestCase):
    """The DirectX 9 check (with a scratch 'system folder'), the early-exit text, the JVM's stderr in client_stdout.log."""

    def test_missing_and_found(self):
        inst = tempfile.mkdtemp(dir=TMP, prefix="rt_")
        empty = fake_sysdir("empty")
        self.assertEqual([m["dll"] for m in L.missing_runtimes(inst, empty)], ["d3dx9_32.dll", "d3dx9_39.dll"])
        self.assertTrue(all(m["url"] == L.DIRECTX_URL for m in L.missing_runtimes(inst, empty)))
        self.assertEqual([m["dll"] for m in L.missing_runtimes(inst, fake_sysdir("half", ["D3DX9_39.dll"]))], ["d3dx9_32.dll"])
        os.makedirs(os.path.join(inst, "jre", "bin"), exist_ok=True)
        with open(os.path.join(inst, "jre", "bin", "d3dx9_32.dll"), "wb") as f:      # next to java.exe counts too
            f.write(b"MZ")
        self.assertEqual(L.missing_runtimes(inst, fake_sysdir("half", ["D3DX9_39.dll"])), [])
        self.assertTrue(os.path.basename(REAL_SYSDIR()).lower() in ("syswow64", "system32"))

    def test_failure_text_and_stderr_captured(self):
        inst = dev_install_dir("rt2_")
        make_install(inst)
        bad = os.path.join(inst, "crash_java.bat")
        with open(bad, "w") as f:      # what a JVM does when a native will not load: the error goes to stderr, exit 1
            f.write("@echo off\r\necho starting\r\necho Exception in thread \"main\" java.lang.UnsatisfiedLinkError: "
                    "sfmiddleware.dll: Can't find dependent libraries 1>&2\r\nexit /b 1\r\n")
        os.makedirs(os.path.join(inst, "data"), exist_ok=True)
        with open(os.path.join(inst, "data", "client_3.log"), "w") as f:
            f.write("line a\nengine: d3d init failed\n")
        s = dict(core.DEFAULT_SETTINGS, install_dir=inst, java_path=bad, log_dir=os.path.join(TMP, "rtlogs"))
        sess = L.make_session(s, L.parse_address("127.0.0.1:%d" % GAME_PORT), "u", "p", 0, lambda k, t: None,
                              block_factory=PrivateBlocks("rt"))
        sess.start()
        sess.thread.join(15)
        self.assertEqual(sess.returncode, 1)
        text = L.client_failure_text(sess.stdout_path, inst)
        self.assertIn("UnsatisfiedLinkError", text)              # stderr reaches client_stdout.log
        self.assertIn("starting", text)
        self.assertIn("client_3.log:\nline a\nengine: d3d init failed", text)
        self.assertNotIn("====", text)                          # only the last run, without its command line

    def test_first_run_defaults_ui_install_server(self):
        # [1.1.2] any stored UI choice (auto-derived or explicit) is dropped: always the New UI
        for extra in ({"ui_choice": "classic"}, {"ui_choice": "classic", "ui_choice_explicit": True}):
            s = dict(core.DEFAULT_SETTINGS, install_dir=TMP, **extra)
            self.assertTrue(L.first_run_defaults(s))
            self.assertFalse(set(extra) & set(s))
        # a frozen launcher on a PC without the owner's tree: no dev Client\Game, the official server instead of 127.0.0.1
        saved = L.FROZEN, core.DEFAULT_INSTALL
        try:
            L.FROZEN, core.DEFAULT_INSTALL = True, os.path.join(TMP, "no_such_tree")
            s = dict(core.DEFAULT_SETTINGS, install_dir=core.DEFAULT_INSTALL, official_url="https://203.0.113.10:21443/patch/",
                     official_pin="61" * 32, tls_pin="")
            self.assertTrue(L.first_run_defaults(s))
            # [1.1.9] no server preselected and nothing pinned specially: the launcher opens on the server list
            self.assertEqual((s["install_dir"], s["server_address"], s["tls_pin"]), ("", "127.0.0.1", ""))
            self.assertEqual(L.default_install(), "")
            # a chosen server is kept; a local official source (a test / LAN) does not change the default
            s = dict(core.DEFAULT_SETTINGS, install_dir="", server_address="play.example.org", official_url="https://203.0.113.10:21443/patch/")
            L.first_run_defaults(s)
            self.assertEqual(s["server_address"], "play.example.org")
            s = dict(core.DEFAULT_SETTINGS, install_dir="", official_url="https://127.0.0.1:18601/patch/")
            L.first_run_defaults(s)
            self.assertEqual(s["server_address"], L.DEFAULT_ADDRESS)
            # the owner's tree (an install) stays the default
            core.DEFAULT_INSTALL = dev_install_dir("owner_")
            make_install(core.DEFAULT_INSTALL)
            s = dict(core.DEFAULT_SETTINGS, install_dir=core.DEFAULT_INSTALL)
            L.first_run_defaults(s)
            self.assertEqual((s["install_dir"], s["server_address"]), (core.DEFAULT_INSTALL, L.DEFAULT_ADDRESS))
        finally:
            L.FROZEN, core.DEFAULT_INSTALL = saved


class RuntimeUiTests(unittest.TestCase):
    """LOGIN on a PC without DirectX 9: the dialog, the download link, CHECK AGAIN; an early exit gets its last lines."""

    @classmethod
    def setUpClass(cls):
        app()
        cls.inst = dev_install_dir("rtui_")
        cls.fake = make_install(cls.inst)
        os.environ["DFI_TEST_NO_BROWSER"] = "1"
        cls.saved = L.system_dir_x86, A.EARLY_EXIT_S

    @classmethod
    def tearDownClass(cls):
        L.system_dir_x86, A.EARLY_EXIT_S = cls.saved

    def window(self, **kw):
        s = dict(core.DEFAULT_SETTINGS)
        s.update(install_dir=self.inst, java_path=self.fake, server_address="127.0.0.1:%d" % GAME_PORT,
                 web_port_override=MOCK_PORT, https_port_override=MOCK_PORT + TLS_OFF, tls_pin=FP,
                 minimize_on_play=False, log_dir=os.path.join(TMP, "rtuilogs"), character_override=50000)
        s.update(kw)
        self.blocks = PrivateBlocks(self.id().split(".")[-1][:12])
        w = A.LauncherWindow(s, block_factory=self.blocks)
        w.show()
        self.addCleanup(lambda: (w.timer.stop(), w.hide(), w.deleteLater()))
        return w

    def test_1_missing_directx_blocks_then_check_again_starts(self):
        sysd = fake_sysdir("ui_empty")
        L.system_dir_x86 = lambda: sysd
        A.EARLY_EXIT_S = 0
        w = self.window()
        wait_until(lambda: w.pill.state == "online")
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.RuntimeDialog), msg="runtime dialog")
        d = w.dialog
        self.assertEqual(self.blocks.made, [])                   # the game was not started, no lobby block
        self.assertIn("d3dx9_32.dll, d3dx9_39.dll", " ".join(l.text() for l in d.findChildren(A.QLabel)))
        print("screenshot:", shot("26_missing_directx", w, d))
        d.btn_download.click()
        self.assertEqual(d.opened, [L.DIRECTX_URL])
        self.assertIs(w.dialog, d)                               # the dialog stays while the player installs
        d.btn_primary.click()                                    # CHECK AGAIN, still missing -> asked again
        wait_until(lambda: isinstance(w.dialog, A.RuntimeDialog) and w.dialog is not d, msg="asked again")
        fake_sysdir("ui_empty", ["d3dx9_32.dll", "d3dx9_39.dll"])   # "installed"
        w.dialog.btn_primary.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="started after the check")
        self.assertEqual(len(self.blocks.made), 1)
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=20, msg="exited")

    def test_2_early_exit_shows_the_last_lines(self):
        sysd = fake_sysdir("ui_full", ["d3dx9_32.dll", "d3dx9_39.dll"])
        L.system_dir_x86 = lambda: sysd
        A.EARLY_EXIT_S = 10
        w = self.window()
        wait_until(lambda: w.pill.state == "online")
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="started")
        wait_until(lambda: w.dialog is not None, timeout=20, msg="early-exit dialog")
        text = " ".join(l.text() for l in w.dialog.findChildren(A.QLabel))
        self.assertIsInstance(w.dialog, A.EarlyExitDialog)
        self.assertIn("closed right after starting (code 7)", text)
        self.assertIn("fake java", w.dialog.box.toPlainText())   # the client's own output
        self.assertIn("exited with code 7", w.status.text())
        print("screenshot:", shot("27_early_exit", w, w.dialog))
        # ... and when DirectX vanished in between, the exit is explained by it instead
        w.dialog.btn_primary.click()
        pump(0.1)
        empty = fake_sysdir("ui_empty2")
        w.btn_login.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="started 2")
        L.system_dir_x86 = lambda: empty
        wait_until(lambda: isinstance(w.dialog, A.RuntimeDialog), timeout=20, msg="runtime dialog after exit")
        self.assertIn("The game closed because this PC lacks", " ".join(l.text() for l in w.dialog.findChildren(A.QLabel)))

    def _login_to_dialog(self, sysname):
        sysd = fake_sysdir(sysname)
        L.system_dir_x86 = lambda: sysd
        A.EARLY_EXIT_S = 0
        w = self.window()
        wait_until(lambda: w.pill.state == "online")
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.RuntimeDialog), msg="runtime dialog")
        return w, w.dialog, sysd

    def test_3_install_directx_button_installs_then_starts(self):
        # [1.1.2] INSTALL DIRECTX: the whole flow in the window, with the installer function mocked (download + signature +
        # elevated run are tested in DirectXInstallTests); success accepts the dialog and the game starts
        w, d, sysd = self._login_to_dialog("ui_dx_ok")
        calls = []

        def fake_install(install, progress):
            calls.append(install)
            progress("Downloading the DirectX installer from Microsoft ...")
            time.sleep(0.3)
            fake_sysdir("ui_dx_ok", ["d3dx9_32.dll", "d3dx9_39.dll"])
            return L.missing_runtimes(install)
        d.installer = fake_install
        self.assertEqual(d.btn_install.text(), "INSTALL DIRECTX")
        self.assertEqual(d.btn_download.text(), "MICROSOFT PAGE")
        d.btn_install.click()
        wait_until(lambda: "Downloading" in d.progress.text(), msg="progress shown")
        print("screenshot:", shot("28_installing_directx", w, d))
        wait_until(lambda: w.btn_login.text() == "PLAYING", msg="started after the install")
        self.assertEqual(d.install_result, "ok")
        self.assertEqual(calls, [self.inst])
        self.assertEqual(len(self.blocks.made), 1)
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=20, msg="exited")

    def test_4_install_directx_refused_signature_keeps_dialog(self):
        w, d, sysd = self._login_to_dialog("ui_dx_bad")

        def fake_install(install, progress):
            raise L.DirectXError("the downloaded installer is signed by 'Evil Corp', not Microsoft Corporation - it was not started")
        d.installer = fake_install
        d.btn_install.click()
        wait_until(lambda: d.install_result is not None, msg="install failed")
        self.assertIn("Evil Corp", d.install_result)
        self.assertIn("MICROSOFT PAGE", d.progress.text())
        self.assertIs(w.dialog, d)                               # still open: the page fallback, CHECK AGAIN
        self.assertTrue(d.btn_install.isEnabled() and d.btn_download.isEnabled())
        self.assertEqual(self.blocks.made, [])                   # never started
        print("screenshot:", shot("29_directx_refused", w, d))
        d.btn_download.click()
        self.assertEqual(d.opened, [L.DIRECTX_URL])
        d.btn_secondary.click()                                  # CANCEL
        pump(0.2)
        self.assertEqual(w.btn_login.text(), "PLAY")


class DirectXInstallTests(unittest.TestCase):
    """[1.1.2] launch_logic.install_directx: download (mocked opener) -> Authenticode check -> elevated run (mocked) -> re-check."""

    def setUp(self):
        self.saved = L.system_dir_x86
        self.sysd = fake_sysdir("dx_%s" % self._testMethodName[-12:])
        L.system_dir_x86 = lambda: self.sysd
        self.runs = []

    def tearDown(self):
        L.system_dir_x86 = self.saved

    def downloader(self):
        p = L.download_directx_installer(os.path.join(TMP), opener=FakeOpener(b"MZ" + b"\0" * 300000))
        self.path = p
        return p

    def runner(self, exe, args):
        self.runs.append((exe, args, os.path.isfile(exe)))
        fake_sysdir("dx_%s" % self._testMethodName[-12:], list(L.RUNTIME_DLLS))
        return 0

    def test_ok_flow(self):
        said = []
        still = L.install_directx("", said.append, downloader=self.downloader,
                                  verifier=lambda p: (True, "Microsoft Corporation", "signature valid"), runner=self.runner)
        self.assertEqual(still, [])
        self.assertEqual(len(self.runs), 1)
        exe, args, existed = self.runs[0]
        self.assertEqual((os.path.basename(exe), args, existed), ("dxwebsetup.exe", "/Q", True))
        self.assertTrue(os.path.basename(os.path.dirname(exe)).startswith("dfi_directx_"))   # its own fresh folder
        self.assertFalse(os.path.exists(os.path.dirname(exe)))                                 # removed afterwards
        self.assertTrue(any("signature" in x for x in said) and any("Windows prompt" in x for x in said))

    def test_refused_signatures_never_run(self):
        for verdict in ((True, "Evil Corp", "signature valid"), (False, "Microsoft Corporation", "WinVerifyTrust 0x800B0100"),
                        (True, "", "signature valid"), (True, "Microsoft Corporation Ltd", "signature valid")):
            with self.assertRaises(L.DirectXError):
                L.install_directx("", downloader=self.downloader, verifier=lambda p, v=verdict: v, runner=self.runner)
            self.assertFalse(os.path.exists(self.path))
        self.assertEqual(self.runs, [])

    def test_still_missing_after_a_failed_run(self):
        with self.assertRaises(L.DirectXError) as cm:
            L.install_directx("", downloader=self.downloader, verifier=lambda p: (True, "Microsoft Corporation", "ok"),
                              runner=lambda exe, args: 1603)
        self.assertIn("1603", str(cm.exception))
        # a run that "succeeds" but leaves a DLL missing -> the list comes back (the dialog says so)
        still = L.install_directx("", downloader=self.downloader, verifier=lambda p: (True, "Microsoft Corporation", "ok"),
                                  runner=lambda exe, args: 0)
        self.assertEqual([m["dll"] for m in still], list(L.RUNTIME_DLLS))

    def test_download_limits(self):
        with self.assertRaises(L.DirectXError):
            L.download_directx_installer(TMP, opener=FakeOpener(b"MZ"))                             # too small
        with self.assertRaises(L.DirectXError):
            L.download_directx_installer(TMP, opener=FakeOpener(b"\0" * 10, length=L.DXWEBSETUP_MAX + 1))  # too large
        with self.assertRaises(L.DirectXError):
            L.download_directx_installer(TMP, opener=FakeOpener(None))                              # network error
        self.assertTrue(L.DXWEBSETUP_URL.startswith("https://download.microsoft.com/"))

    def test_real_authenticode_check(self):
        # WinVerifyTrust + the signer name on real files (offline): python.exe from python.org is signed by the PSF -> valid
        # but NOT Microsoft = refused; a tampered copy = invalid
        valid, signer, _ = L.authenticode_signer(sys.executable)
        if not valid:
            self.skipTest("this python.exe carries no embedded signature")
        self.assertEqual(signer, "Python Software Foundation")
        with self.assertRaises(L.DirectXError) as cm:
            L.check_directx_installer(sys.executable)
        self.assertIn("Python Software Foundation", str(cm.exception))
        data = open(sys.executable, "rb").read()
        bad = os.path.join(TMP, "tampered.exe")
        with open(bad, "wb") as f:
            f.write(data[:200] + bytes([data[200] ^ 0xFF]) + data[201:])
        self.assertFalse(L.authenticode_signer(bad)[0])
        with self.assertRaises(L.DirectXError):
            L.check_directx_installer(bad)
        unsigned = os.path.join(TMP, "unsigned.exe")
        with open(unsigned, "wb") as f:
            f.write(b"MZ" + b"\0" * 5000)
        self.assertEqual(L.authenticode_signer(unsigned)[:2], (False, ""))


class FakeOpener:
    """urllib opener stand-in: open() returns the bytes (or raises for None)."""

    def __init__(self, data, length=None):
        self.data, self.length = data, length

    def open(self, req, timeout=None):
        import io
        if self.data is None:
            raise OSError("network down")
        r = io.BytesIO(self.data)
        r.headers = {"Content-Length": str(self.length if self.length is not None else len(self.data))}
        return r


if __name__ == "__main__":
    unittest.main(verbosity=2)
