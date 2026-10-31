r"""Headless tests for the owner's launcher.  python -I 32bit\Client\Launcher\launcher_gui\test_launcher.py

Never starts the game, never touches port 21000, never maps the real SFLOBBY_LOGININFO_DATA name
(a private mapping name is used), never writes under %APPDATA% (DARKFALL_LAUNCHER_HOME points at a temp dir).
The patch flow runs against a small scratch install served on 127.0.0.1:18081 by the patcher's own
serve_patches.py; everything is removed afterwards.
"""
import importlib.util
import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
PATCHER = os.path.normpath(os.path.join(HERE, "..", "..", "Patcher"))                  # Client\Patcher
DFLAUNCH = os.path.normpath(os.path.join(HERE, "..", "launcher", "dflaunch.py"))        # Launcher\launcher
PORT = 18081

TMP_HOME = tempfile.mkdtemp(prefix="dfl_home_")
os.environ["DARKFALL_LAUNCHER_HOME"] = TMP_HOME
sys.path.insert(0, HERE)
import launcher_core as core  # noqa: E402
import logging  # noqa: E402
logging.getLogger(core.APP_NAME).addHandler(logging.NullHandler())   # expected warnings stay out of the test output


def load_dflaunch():
    spec = importlib.util.spec_from_file_location("dflaunch_ref", DFLAUNCH)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def private_block():
    return core.LobbyBlock(b"DFL_TEST_LOBBY_DATA_%d" % os.getpid(), b"DFL_TEST_LOBBY_EVENT_%d" % os.getpid())


# =============================================================================== lobby block bytes
class LobbyBlockBytes(unittest.TestCase):
    def test_matches_dflaunch_reference(self):
        ref = load_dflaunch()
        cases = [
            ("127.0.0.1", 21000, 1, 1, "TOKEN-A", "tester", "test"),
            ("127.0.0.1", 21000, 1, 0, "TOKEN-A", "tester", "testpass"),
            ("192.168.1.10", 31001, 7, 50000, "x" * 60, "a" * 200, "p" * 100),      # truncation of all three
            ("localhost", 65535, 0xFFFFFFFF, 0, "", "", ""),
            ("10.0.0.1", 1, 1, 50001, "t\u00f6ken", "n\u00e4me", "p\u00e4ss"),      # utf-8
        ]
        for c in cases:
            with self.subTest(c=c):
                self.assertEqual(core.build_lobby_block(*c), ref.build_block(*c))

    def test_layout(self):
        blk = core.build_lobby_block("1.2.3.4", 21000, 1, 50000, "TOKEN-A", "tester", "secret", resolve=False)
        self.assertEqual(len(blk), 0x110)
        self.assertEqual(blk[0:4], b"\x00\x00\x01\x00")
        self.assertEqual(blk[4:8], b"\x01\x00\x00\x00")
        self.assertEqual(blk[8:12], (50000).to_bytes(4, "little"))
        self.assertEqual(blk[0x10:0x12], b"\x02\x00")
        self.assertEqual(blk[0x12:0x14], (21000).to_bytes(2, "big"))
        self.assertEqual(blk[0x14:0x18], bytes([1, 2, 3, 4]))
        self.assertEqual(blk[0x18:0x1c], (21000).to_bytes(4, "little"))
        self.assertEqual(blk[0x1c:0x1c + 8], b"TOKEN-A\0")
        self.assertEqual(blk[0x48:0x48 + 7], b"tester\0")
        self.assertEqual(blk[0xcc:0xcc + 7], b"secret\0")
        self.assertTrue(all(b == 0 for b in blk[0xd3:]))
        d = core.describe_block(blk)
        self.assertIn("1.2.3.4:21000", d)
        self.assertNotIn("secret", d)
        self.assertNotIn("TOKEN", d)

    def test_truncation_keeps_nul(self):
        blk = core.build_lobby_block("1.2.3.4", 1, 1, 1, "T" * 100, "N" * 200, "P" * 100, resolve=False)
        self.assertEqual(blk[0x1c + 43], 0)            # string A: 43 bytes + NUL
        self.assertEqual(blk[0x1c + 42], ord("T"))
        self.assertEqual(blk[0x48 + 131], 0)
        self.assertEqual(blk[0xcc + 67], 0)
        self.assertEqual(blk[0xcc + 66], ord("P"))

    def test_bad_values(self):
        with self.assertRaises(ValueError):
            core.build_lobby_block("1.2.3.4", 70000, 1, 1, "", "", "", resolve=False)
        with self.assertRaises(ValueError):
            core.build_lobby_block("1.2.3.4", 1, -1, 1, "", "", "", resolve=False)
        with self.assertRaises(OSError):
            core.build_lobby_block("300.1.1.1", 1, 1, 1, "", "", "", resolve=False)


# =============================================================================== Win32 mapping (private name)
class LobbyMapping(unittest.TestCase):
    def test_create_write_read_change_close(self):
        blk = core.build_lobby_block("1.2.3.4", 21000, 1, 0, "TOKEN-A", "tester", "pw", resolve=False)
        with private_block() as a:
            self.assertFalse(a.existed_before)
            a.write(blk)
            a.signal()
            self.assertEqual(a.read(), blk)
            self.assertEqual(a.changed_offsets(), [])
            # a second opener (the "client") sees the same bytes and zeroes a scratch field
            b = private_block().open()
            try:
                self.assertTrue(b.existed_before)
                self.assertEqual(b.read(), blk)
                import ctypes
                ctypes.memset(b.view + 0x0c, 0x55, 4)
            finally:
                b.close()
            self.assertEqual(a.changed_offsets(), [0x0c, 0x0d, 0x0e, 0x0f])
            self.assertEqual(a.changed_offsets(), [])
        self.assertIsNone(a.view)
        self.assertIsNone(a.h)
        self.assertIsNone(a.ev)


# =============================================================================== command line
class JavaCommand(unittest.TestCase):
    def test_exact_reference_command(self):
        root = core.DEFAULT_INSTALL.replace("\\", "/")                     # the dev tree's Client\Game ("" off the tree)
        java = "/jre/bin/java_laa.exe" if os.path.isfile(root + "/jre/bin/java_laa.exe") else "/jre/bin/java.exe"   # [1.1.10]
        want = [root + java, "-Xmx160m", "-Xms160m", "-Djava.library.path=" + root + "/Build/All/Bin",
                "-cp", root + "/Build/All/test1048.jar", "spenefett.SFMainClient"]       # dflaunch.py lines 90-93
        cmd, cwd = core.build_java_command(core.DEFAULT_INSTALL)
        self.assertEqual(cmd, want)
        self.assertEqual(cwd, root)
        cmd2, _ = core.command_from_settings(dict(core.DEFAULT_SETTINGS))
        self.assertEqual(cmd2, want)

    def test_override_and_options(self):
        cmd, cwd = core.build_java_command(r"D:\Game\DF", r"C:\jdk8\bin\java.exe", r"D:\Game\DF\Source\override",
                                           xmx="1024m", xms="256m", extra_args=["-Dfoo=bar"])
        self.assertEqual(cmd[0], "C:/jdk8/bin/java.exe")
        self.assertEqual(cmd[1:4], ["-Xmx1024m", "-Xms256m", "-Dfoo=bar"])
        self.assertEqual(cmd[-3:], ["-cp", "D:/Game/DF/Source/override;D:/Game/DF/Build/All/test1048.jar", "spenefett.SFMainClient"])
        self.assertEqual(cwd, "D:/Game/DF")

    def test_check_install_reports_missing(self):
        s = dict(core.DEFAULT_SETTINGS, install_dir=os.path.join(TMP_HOME, "nope"))
        probs = core.check_install(s)
        self.assertTrue(any("install dir not found" in p for p in probs))
        self.assertTrue(any("java.exe" in p for p in probs))

    def test_patch_argv(self):
        s = dict(core.DEFAULT_SETTINGS, install_dir=r"C:\X", patch_url="http://h:8080")
        self.assertEqual(core.patch_argv(s, "verify"), ["http://h:8080/manifest.json", "--target", r"C:\X", "--workers", "4", "--verify-only"])
        self.assertEqual(core.patch_argv(s, "update")[-1], "4")
        self.assertEqual(core.patch_argv(dict(s, prune=True), "update")[-1], "--prune")
        self.assertEqual(core.patch_argv(s, "rollback"), ["--target", r"C:\X", "--workers", "4", "--rollback", "latest"])
        self.assertEqual(core.patch_argv(s, "update", "http://other/m.json")[0], "http://other/m.json")
        with self.assertRaises(ValueError):
            core.patch_argv(dict(s, patch_url=""), "verify")

    def test_progress_parser(self):
        self.assertAlmostEqual(core.parse_progress("  verified 50/100"), 0.25)
        self.assertAlmostEqual(core.parse_progress("  3/4 files, 1.0 MB downloaded"), 0.875)
        self.assertEqual(core.parse_progress("downloaded 6.3 MB for 4 files (1.0 MB by chunk range) in 1.4s; 0 failure(s)"), 1.0)
        self.assertIsNone(core.parse_progress("manifest version 1.0: 3 files"))


# =============================================================================== settings
class Settings(unittest.TestCase):
    def test_round_trip_and_defaults(self):
        path = os.path.join(TMP_HOME, "rt", "settings.json")
        s = core.load_settings(path)
        self.assertEqual(s, core.DEFAULT_SETTINGS)
        s.update(install_dir=r"D:\DF", override_dir=r"D:\DF\Source\override", character_id=50000, account="owner",
                 skip_patching=True, extra_java_args=["-Dx=1"], patch_url="http://127.0.0.1:18081/")
        core.save_settings(s, path)
        again = core.load_settings(path)
        self.assertEqual(again, s)
        self.assertEqual(core.java_path_for(again), r"D:\DF\jre\bin\java.exe")
        self.assertEqual(core.manifest_url_for(again), "http://127.0.0.1:18081/manifest.json")
        self.assertEqual(core.serverlist_url_for(again), "http://127.0.0.1:18081/serverlist.json")
        self.assertEqual(core.serverlist_url_for(dict(again, serverlist_url=r"C:\sl.json")), r"C:\sl.json")
        self.assertEqual(core.join_url(r"C:\patchroot", "manifest.json"), r"C:\patchroot\manifest.json")
        self.assertEqual(core.join_url("http://h/manifest.json", "manifest.json"), "http://h/manifest.json")

    def test_forget_account_and_password(self):
        path = os.path.join(TMP_HOME, "rt2", "settings.json")
        s = dict(core.DEFAULT_SETTINGS, account="x", remember_account=False, password_dpapi="abc", remember_password=False)
        core.save_settings(s, path)
        with open(path, encoding="utf-8") as f:
            raw = json.load(f)
        self.assertEqual(raw["account"], "")
        self.assertEqual(raw["password_dpapi"], "")

    def test_bad_types_ignored(self):
        path = os.path.join(TMP_HOME, "rt3", "settings.json")
        os.makedirs(os.path.dirname(path))
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"character_id": "fifty", "install_dir": 5, "token": "ok", "unknown": 1}, f)
        s = core.load_settings(path)
        self.assertEqual(s["character_id"], 0)
        self.assertEqual(s["install_dir"], core.DEFAULT_INSTALL)
        self.assertEqual(s["token"], "ok")

    def test_dpapi_round_trip(self):
        blob = core.protect_password("h\u00fcnter2 \u2603")
        self.assertNotIn("nter2", blob)
        self.assertEqual(core.unprotect_password(blob), "h\u00fcnter2 \u2603")
        self.assertEqual(core.protect_password(""), "")
        self.assertEqual(core.unprotect_password(""), "")
        self.assertEqual(core.unprotect_password("not base64 at all!!"), "")
        self.assertEqual(core.unprotect_password("AAAA"), "")


# =============================================================================== server list
class ServerList(unittest.TestCase):
    def test_parse(self):
        text = json.dumps([{"name": "EU1", "host": "192.168.1.10", "port": "21000", "description": "LAN",
                            "id_b": 50000, "manifest": "http://x/m.json"},
                           {"name": "Local", "host": "127.0.0.1", "port": 21000}])
        sl = core.parse_serverlist(text)
        self.assertEqual(sl[0]["port"], 21000)
        self.assertEqual(sl[0]["id_b"], 50000)
        self.assertEqual(sl[0]["manifest"], "http://x/m.json")
        self.assertEqual(sl[1]["description"], "")
        merged = core.merge_default_server(sl)
        self.assertEqual(len(merged), 2)                    # Local replaced the built-in default entry
        self.assertTrue(merged[0]["builtin"])
        self.assertEqual(merged[0]["name"], "Local")
        self.assertEqual(core.merge_default_server([])[0]["name"], core.DEFAULT_SERVER["name"])
        for bad in ('{"a":1}', '[{"name":"x","host":"h"}]', '[{"name":"x","host":"h","port":"abc"}]',
                    '[{"name":"x","host":"h","port":70000}]', '[{"name":"x","host":"","port":1}]', '[1]'):
            with self.assertRaises(ValueError):
                core.parse_serverlist(bad)

    def test_local_file_and_cache_fallback(self):
        d = os.path.join(TMP_HOME, "sl")
        os.makedirs(d)
        src = os.path.join(d, "serverlist.json")
        cache = os.path.join(d, "cache.json")
        with open(src, "w", encoding="utf-8") as f:
            json.dump([{"name": "A", "host": "10.0.0.1", "port": 21000}], f)
        servers, status = core.load_serverlist(src, cache)
        self.assertEqual([s["name"] for s in servers], [core.DEFAULT_SERVER["name"], "A"])
        self.assertTrue(os.path.isfile(cache))
        os.remove(src)
        servers, status = core.load_serverlist(src, cache)
        self.assertIn("cached", status)
        self.assertEqual(servers[1]["name"], "A")
        servers, status = core.load_serverlist("http://127.0.0.1:1/serverlist.json", os.path.join(d, "none.json"), timeout=2)
        self.assertEqual(len(servers), 1)
        self.assertIn("no cached list", status)
        servers, status = core.load_serverlist("", cache)
        self.assertIn("no server list URL", status)


# =============================================================================== client session (fake java)
class FakeClient(unittest.TestCase):
    def test_session_with_fake_java(self):
        """Start a .bat in place of java.exe: the lobby block must be held until it exits, then released."""
        d = os.path.join(TMP_HOME, "fake")
        os.makedirs(d)
        fake = os.path.join(d, "fake_java.bat")
        with open(fake, "w") as f:
            f.write("@echo off\r\necho fake java %*\r\nping -n 2 127.0.0.1 >nul\r\nexit /b 7\r\n")
        s = dict(core.DEFAULT_SETTINGS, install_dir=d, java_path=fake, character_id=50000)
        server = {"name": "t", "host": "127.0.0.1", "port": 21000}
        events = []
        done = threading.Event()

        def on_event(kind, text):
            events.append((kind, text))
            if kind == "exited":
                done.set()
        sess = core.ClientSession(s, server, "tester", "pw", on_event, stdout_path=os.path.join(d, "out.log"),
                                  block_factory=private_block)
        self.assertEqual(core.describe_block(sess.lobby_bytes()), "magic=0x00010000 id_a=1 id_b(character)=50000 frontend=127.0.0.1:21000 account='tester'")
        sess.start()
        self.assertTrue(sess.running())
        self.assertIsNotNone(sess.block.view)
        self.assertTrue(done.wait(20))
        sess.thread.join(5)
        self.assertEqual(sess.returncode, 7)
        self.assertIsNone(sess.block.view)
        self.assertEqual(events[0][0], "started")
        self.assertEqual(events[-1], ("exited", "exited with code 7"))
        with open(os.path.join(d, "out.log"), "rb") as f:
            out = f.read()
        self.assertIn(b"spenefett.SFMainClient", out)
        self.assertIn(b"-Xmx160m", out)
        self.assertNotIn(b"pw", out.split(b"fake java")[1][:10])  # the password never goes on the command line
    def test_stdout_log_handle_is_closed_when_popen_fails(self):
        """audit 3 / L2-18: Popen raising must not leave client_stdout.log open (Windows cannot delete an open file)."""
        d = os.path.join(TMP_HOME, "popenfail")
        os.makedirs(d)
        s = dict(core.DEFAULT_SETTINGS, install_dir=d, java_path=os.path.join(d, "nope.bat"), character_id=50000)
        out = os.path.join(d, "out.log")
        sess = core.ClientSession(s, {"name": "t", "host": "127.0.0.1", "port": 21000}, "tester", "pw", lambda *x: None,
                                  stdout_path=out, block_factory=private_block)
        real = core.subprocess.Popen

        def boom(*a, **k):
            raise OSError(2, "no such program")
        core.subprocess.Popen = boom
        try:
            with self.assertRaises(OSError) as cm:      # the exception (and its traceback) stays alive during the check
                sess.start()
            os.remove(out)                              # fails with PermissionError when the handle leaked
            self.assertFalse(os.path.exists(out))
            self.assertIsNone(sess.block)
            del cm
        finally:
            core.subprocess.Popen = real


    def test_server_id_b_overrides_setting(self):
        s = dict(core.DEFAULT_SETTINGS, character_id=50000)
        sess = core.ClientSession(s, {"name": "t", "host": "1.2.3.4", "port": 21000, "id_b": 0, "id_a": 9}, "a", "b", lambda *x: None)
        sess_blk = sess.lobby_bytes()
        self.assertEqual(sess_blk[8:12], b"\0\0\0\0")
        self.assertEqual(sess_blk[4:8], (9).to_bytes(4, "little"))


# =============================================================================== patch flow (scratch install on :18081)
class PatchFlow(unittest.TestCase):
    server = None

    @classmethod
    def setUpClass(cls):
        cls.base = tempfile.mkdtemp(prefix="dfl_patch_")
        cls.install = os.path.join(cls.base, "install")      # the "published" build
        cls.client = os.path.join(cls.base, "client")        # the player's copy to be repaired
        cls.patchroot = os.path.join(cls.base, "patchroot")
        import random
        rnd = random.Random(7)
        files = {"Build/All/Bin/sfmiddleware.dll": 3 * 1024 * 1024 + 123, "Build/All/Bin/SFUI.dll": 200000,
                 "Build/All/Bin/client.xml": 900, "Build/All/test1048.jar": 50000}
        for i in range(20):
            files["data/dev/dfdata/xml/file%02d.xml" % i] = 300 + i
        for rel, size in files.items():
            p = os.path.join(cls.install, rel.replace("/", os.sep))
            os.makedirs(os.path.dirname(p), exist_ok=True)
            with open(p, "wb") as f:
                f.write(rnd.randbytes(size))
        os.makedirs(cls.patchroot)
        with open(os.path.join(cls.patchroot, "serverlist.json"), "w", encoding="utf-8") as f:
            json.dump([{"name": "Scratch", "host": "127.0.0.1", "port": 18999, "description": "test entry"}], f)
        r = subprocess.run([sys.executable, "-I", os.path.join(PATCHER, "build_manifest.py"), "--root", cls.install,
                            "--version", "1.0-launcher-test", "--out", os.path.join(cls.patchroot, "manifest.json"),
                            "--chunk-size", str(1024 * 1024), "--chunk-threshold", str(2 * 1024 * 1024), "--quiet"],
                           capture_output=True, text=True, timeout=120)
        assert r.returncode == 0, r.stdout + r.stderr
        shutil.copytree(cls.install, cls.client)
        # damage the copy: 5 bytes in chunk 1 of the big file, truncate SFUI.dll, delete client.xml, edit one xml, add a stray
        p = os.path.join(cls.client, "Build", "All", "Bin", "sfmiddleware.dll")
        with open(p, "r+b") as f:
            f.seek(1024 * 1024 + 100)
            f.write(b"XXXXX")
        with open(os.path.join(cls.client, "Build", "All", "Bin", "SFUI.dll"), "r+b") as f:
            f.truncate(1000)
        os.remove(os.path.join(cls.client, "Build", "All", "Bin", "client.xml"))
        with open(os.path.join(cls.client, "data", "dev", "dfdata", "xml", "file03.xml"), "ab") as f:
            f.write(b"<edit/>")
        with open(os.path.join(cls.client, "data", "dev", "dfdata", "xml", "EXTRA.xml"), "wb") as f:
            f.write(b"stray")
        cls.server = subprocess.Popen([sys.executable, "-I", os.path.join(PATCHER, "serve_patches.py"), "--root", cls.patchroot,
                                       "--files-root", cls.install, "--bind", "127.0.0.1", "--port", str(PORT), "--quiet"],
                                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                                      creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        for _ in range(50):
            try:
                socket.create_connection(("127.0.0.1", PORT), timeout=0.5).close()
                break
            except OSError:
                time.sleep(0.2)
        else:
            raise RuntimeError("serve_patches did not come up on %d" % PORT)
        cls.url = "http://127.0.0.1:%d/" % PORT

    @classmethod
    def tearDownClass(cls):
        if cls.server:
            cls.server.kill()
            cls.server.wait(10)
        shutil.rmtree(cls.base, ignore_errors=True)

    def settings(self, **kw):
        return dict(core.DEFAULT_SETTINGS, install_dir=self.client, patch_url=self.url, **kw)

    def run_job(self, argv):
        lines, progress = [], []
        done = threading.Event()
        job = core.PatchJob(argv, lines.append, progress.append, lambda rc: done.set())
        job.start()
        self.assertTrue(done.wait(120), "patch job timed out: %s" % lines[-5:])
        job.join(5)
        return job.rc, lines, progress

    def test_flow(self):
        s = self.settings()
        # server list over HTTP
        servers, status = core.load_serverlist(core.serverlist_url_for(s), os.path.join(TMP_HOME, "pf_cache.json"))
        self.assertEqual([x["name"] for x in servers], [core.DEFAULT_SERVER["name"], "Scratch"])
        # version check: unpatched -> update
        remote, local, msg = core.check_manifest_version(core.manifest_url_for(s), self.client)
        self.assertEqual((remote, local), ("1.0-launcher-test", "unpatched"))
        self.assertTrue(msg.startswith("update unpatched -> 1.0-launcher-test"))
        # 1. verify finds exactly the damage
        rc, lines, _ = self.run_job(core.patch_argv(s, "verify"))
        self.assertEqual(rc, 1, lines)
        text = "\n".join(lines)
        self.assertIn("20 ok, 1 missing, 3 changed", text)
        self.assertIn("sfmiddleware.dll (1/4 chunks differ)", text)
        self.assertIn("EXTRA.xml", text)
        # 2. dry run writes nothing
        rc, lines, _ = self.run_job(core.patch_argv(s, "dry-run"))
        self.assertEqual(rc, 1)
        self.assertIn("dry run: nothing written", "\n".join(lines))
        self.assertFalse(os.path.exists(os.path.join(self.client, "Build", "All", "Bin", "client.xml")))
        # 3. update repairs, progress reaches 1.0, state file written, stray kept (prune off)
        rc, lines, progress = self.run_job(core.patch_argv(s, "update"))
        self.assertEqual(rc, 0, lines)
        text = "\n".join(lines)
        self.assertIn("downloaded", text)
        self.assertIn("0 failure(s)", text)
        self.assertEqual(progress[-1], 1.0)
        self.assertEqual(core.read_install_version(self.client), "1.0-launcher-test")
        self.assertTrue(os.path.exists(os.path.join(self.client, "data", "dev", "dfdata", "xml", "EXTRA.xml")))
        with open(os.path.join(self.client, "Build", "All", "Bin", "sfmiddleware.dll"), "rb") as f1, \
                open(os.path.join(self.install, "Build", "All", "Bin", "sfmiddleware.dll"), "rb") as f2:
            self.assertEqual(f1.read(), f2.read())
        # 4. re-verify clean, version check says up to date
        rc, lines, _ = self.run_job(core.patch_argv(s, "verify"))
        self.assertEqual(rc, 0, lines)
        self.assertTrue(core.check_manifest_version(core.manifest_url_for(s), self.client)[2].startswith("up to date"))
        # 5. list backups, rollback restores the damage, verify fails again
        rc, lines, _ = self.run_job(core.patch_argv(s, "list-backups"))
        self.assertEqual(rc, 0)
        self.assertIn("1.0-launcher-test", "\n".join(lines))
        rc, lines, _ = self.run_job(core.patch_argv(s, "rollback"))
        self.assertEqual(rc, 0, lines)
        self.assertEqual(os.path.getsize(os.path.join(self.client, "Build", "All", "Bin", "SFUI.dll")), 1000)
        self.assertFalse(os.path.exists(os.path.join(self.client, "Build", "All", "Bin", "client.xml")))
        rc, lines, _ = self.run_job(core.patch_argv(s, "verify"))
        self.assertEqual(rc, 1)
        # 6. update with prune moves the stray file; then rollback brings it back
        rc, lines, _ = self.run_job(core.patch_argv(self.settings(prune=True), "update"))
        self.assertEqual(rc, 0, lines)
        self.assertFalse(os.path.exists(os.path.join(self.client, "data", "dev", "dfdata", "xml", "EXTRA.xml")))
        rc, lines, _ = self.run_job(core.patch_argv(s, "rollback"))
        self.assertEqual(rc, 0, lines)
        self.assertTrue(os.path.exists(os.path.join(self.client, "data", "dev", "dfdata", "xml", "EXTRA.xml")))
        # 7. bad URL is reported, not raised
        rc, lines, _ = self.run_job(core.patch_argv(dict(s, patch_url="http://127.0.0.1:1/"), "verify"))
        self.assertEqual(rc, 1)
        self.assertTrue(any("ERROR" in l or "failed" in l for l in lines), lines)
        # stdout/argv restored
        self.assertIs(sys.stdout, sys.__stdout__)

    def test_gui_headless(self):
        """Hidden Tk root, no mainloop: run the startup sequence against the scratch server with update() pumps."""
        import tkinter as tk
        spec = importlib.util.spec_from_file_location("DarkfallLauncher", os.path.join(HERE, "DarkfallLauncher.pyw"))
        gui = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(gui)
        root = tk.Tk()
        root.withdraw()
        try:
            s = self.settings(account="owner", remember_account=True)
            app = gui.LauncherApp(root, settings=s, autostart=False)
            self.assertEqual(app.v_account.get(), "owner")
            self.assertEqual(str(app.btn_play["state"]), "disabled")     # patch URL set, nothing checked yet
            app.startup()
            t0 = time.time()
            while time.time() - t0 < 30 and ("Scratch" not in str(app.cb_server["values"]) or app.remote_version is None):
                root.update()
                time.sleep(0.05)
            self.assertIn("Scratch", str(app.cb_server["values"]))
            self.assertEqual(app.remote_version, "1.0-launcher-test")
            # collect_settings round trip incl. DPAPI password
            app.v_password.set("pw1")
            app.v_remember_pw.set(True)
            app.sv["character_id"].set("50000")
            app.sv["override_dir"].set(r"D:\Game\DF\Source\override")
            s2 = app.collect_settings()
            self.assertEqual(s2["character_id"], 50000)
            self.assertEqual(core.unprotect_password(s2["password_dpapi"]), "pw1")
            self.assertTrue(core.command_from_settings(s2)[0][-2].startswith("D:/Game/DF/Source/override;"))
            app.sv["character_id"].set("abc")
            with self.assertRaises(ValueError):
                app.collect_settings()
            app.sv["character_id"].set("0")
            # verify through the GUI's PatchJob plumbing (install is clean or damaged, either way the job must finish)
            app.run_patch("verify")
            t0 = time.time()
            while time.time() - t0 < 120 and (app.patch_job.is_alive() or not app.q.empty()):
                root.update()
                time.sleep(0.05)
            self.assertIn("finished with exit code", app.patch_log.get("1.0", "end"))
            # skip patching turns Play on even when the check failed
            app.v_skip.set(True)
            app._skip_changed()
            self.assertEqual(str(app.btn_play["state"]), "normal")
            self.assertIn("unpatched", app.btn_play["text"])
            self.assertTrue(os.path.isfile(core.settings_path()))
        finally:
            root.destroy()


if __name__ == "__main__":
    try:
        unittest.main(verbosity=2, exit=False)
    finally:
        shutil.rmtree(TMP_HOME, ignore_errors=True)
