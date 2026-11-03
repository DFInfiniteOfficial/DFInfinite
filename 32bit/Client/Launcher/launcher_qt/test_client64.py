r"""Tests for the 64-BIT client support (client64.py, Patcher\dfi_client64.py + publish_client64.py; DESIGN_64BIT.md).

  python -I 32bit\Client\Launcher\launcher_qt\test_client64.py                  (all unit / integration / UI tests, ~30 s)
  python -I ...\test_client64.py E2E                                               (the END-TO-END run, see E2E below)

Unit + integration tests build a small FAKE 64bit tree, publish it with the real publisher (signed with a throwaway TEST key; the
built-in official public key is swapped for it while the tests run), serve it from the mock gate (127.0.0.1:187xx) and sync /
launch it with the launcher's own code. Nothing touches the live servers, the real library or a real lobby mapping.

E2E (only when asked for by name, needs the workspace's real 64-bit builds and the private server on 127.0.0.1:46000):
publishes the real Modern package (WAVES_BUILD.txt) with a TEST key kept in local\secrets (never the official key) into a temp
patch root (--no-copy), serves it from a mock gate (account df64dev2 + the dev password from local\secrets), installs it with
the launcher into a temp library, starts the Modern client against 127.0.0.1:46000, waits for the login, stops ONLY the
processes it started, and cleans up.
"""
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import pathlib

os.environ["QT_QPA_PLATFORM"] = "offscreen"
os.environ.setdefault("QT_QPA_FONTDIR", os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts"))
TMP = tempfile.mkdtemp(prefix="dfi_client64_test_")
os.environ["DARKFALL_LAUNCHER_HOME"] = os.path.join(TMP, "home")
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
import launch_logic as L  # noqa: E402
import mock_server  # noqa: E402
import delivery as D  # noqa: E402
import client64 as X  # noqa: E402
import dfi_content as DC  # noqa: E402
import dfi_client64 as C  # noqa: E402
import dfi_sign  # noqa: E402
import ed25519  # noqa: E402
import publish_client64 as PUB  # noqa: E402

core = L.core
SHOTS = os.environ.get("DFI_TEST_SHOTS") or os.path.join(HERE, "screenshots")
P_X64, P_OTHER, P_X86, P_UI, GAME = 18701, 18702, 18703, 18704, 18710
for _p in (P_X64, P_OTHER, P_X86, P_UI, GAME, 18705, 18706, 18707, 18708, 18709):
    assert _p not in (21000, 21080, 21443, 46000, 46080) and not 31000 <= _p < 32000
SEED = bytes(range(7, 39))                              # TEST key only
TEST_PUB = ed25519.public_key(SEED).hex()
SAVED_KEYS = list(DC.OFFICIAL_PUBLIC_KEYS)
KEYFILE = os.path.join(TMP, "test_key.json")
SERVERS = []


def setUpModule():
    DC.OFFICIAL_PUBLIC_KEYS[:] = [TEST_PUB]
    dfi_sign.write_json(KEYFILE, {"seed": SEED.hex(), "public": TEST_PUB})


def tearDownModule():
    DC.OFFICIAL_PUBLIC_KEYS[:] = SAVED_KEYS
    for s in SERVERS:
        try:
            s.shutdown()
        except Exception:  # noqa: BLE001
            pass
    shutil.rmtree(TMP, ignore_errors=True)


# ==================================================================================================== a fake 64bit tree
def write(root, rel, data):
    p = os.path.join(root, *rel.split("/"))
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "wb") as f:
        f.write(data)


FAKE = {
    "Client/Build/All/test1048.jar": b"PK-jar" * 500,
    "Client/Source/override_ui/src/DfUiTheme.java": b"class X {}",                       # the source tree: never shipped
    "Client/Source/override_ui/DfUiTheme.class": b"\xca\xfe old",                          # old in-tree classes: not shipped
    "Client/Source/override_ui/chat_mockups/a.png": b"png",
    "Client/data/dev/dfdata/xml-files/client/a.xml": b"<a/>",
    "Client/data/dev/dfdata/texture/rock.dds": os.urandom(200 * 1024),
    "Client/data/dev/dfdata/pathgraphs_generated/nav.bin": b"x" * 1000,                  # never shipped
    "Client/data_trees_v1/collision/partial/t.bin": b"tree",
    "Client/rebuild64/toolchain/jdk8/jre/bin/java.exe": b"MZ-java",
    "Client/rebuild64/toolchain/jdk8/bin/javac.exe": b"MZ-javac",                        # JDK only: never shipped
    "Client/rebuild64/out/native_t1/Release/SFMiddleWare.dll": b"MZ-mw" * 100,
    "Client/rebuild64/out/native_t1/Release/SFJNIUtils.dll": b"MZ-jni",
    "Client/rebuild64/out/native_t1/Release/client.xml": b"<SFConfiguration/>",
    "Client/rebuild64/out/native_t1/Release/dfnet_tests.exe": b"MZ-test",                # tests: never shipped
    "Client/rebuild64/out/native_t1/Release/SFMiddleWare.lib": b"lib",
    "Client/rebuild64/out/native_display2/Release/SFMiddleWare.dll": b"MZ-classic-mw" * 50,                # Classic natives
    "Client/rebuild64/out/java_compat/jtq.class": b"\xca\xfe jtq",
    "Client/rebuild64/out/java_compat_ui/gze.class": b"\xca\xfe gze",                    # old set: not shipped
    "Client/rebuild64/out/java_launcher/df64/VendorCompatMain.class": b"\xca\xfe shim",
    "Client/rebuild64/out/assets/archive_index.raw": b"idx" * 100,
    "Client/rebuild64/out/assets_trees_v1/world_collision.bin": b"coll",
    "Client/rebuild64/config/dfdata_overlay/xml-files/config/configuration_client_df64private.xml": b"<cfg/>",
    "Client/rebuild64/dx11_dev/out/fixed_function/a.pack": b"pack",
    "Client/rebuild64/dx11_dev/out_post/reports/r.txt": b"report",                       # reports: never shipped
    "Client/rebuild64/assets_enhanced/e.dds": b"enh" * 100,                              # Classic only
    "UnityClient/Builds/Build_T/DFMirror.exe": b"MZ-mirror",
    "UnityClient/Builds/Build_T/DFMirror_Data/data.unity3d": os.urandom(1200 * 1024),
    "UnityClient/Builds/Build_T/DFMirror_BurstDebugInformation_DoNotShip/x.pdb": b"dbg",  # never shipped
}
# the one client class set (rebuild64\tools\build_client_java.ps1): ships as built, admin window included (staff-gated in game)
JAVA_CLIENT = {
    "DfUiTheme.class": b"\xca\xfe\xba\xbe ui", "fr.class": b"\xca\xfe fr", "gze.class": b"\xca\xfe gze2", "dkh.class": b"\xca\xfe dkh",
    "DfAdminWindow.class": b"\xca\xfe adminwin", "DfAdminWindow$Win.class": b"\xca\xfe adminwin2", "DfAdminEnv.class": b"\xca\xfe env",
    "dfadmin/Tasks.class": b"\xca\xfe tasks",
}
FAKE.update({"Client/rebuild64/out/java_client/" + k: v for k, v in JAVA_CLIENT.items()})
FAKE["Client/rebuild64/out/java_client/java_client.sha256"] = "".join(
    "%s  %s\n" % (hashlib.sha256(JAVA_CLIENT[k]).hexdigest(), k) for k in sorted(JAVA_CLIENT)).encode()
POINTER = "player=Build_T\nnative=native_t1\njava=out\\java_client\nport=46000\nenv=\n" \
          "collision=64bit/Client/data_trees_v1\ncollision_catalog=64bit/Client/rebuild64/out/assets_trees_v1/world_collision.bin\n"


def make_source(name="src64", extra=None):
    root = os.path.join(TMP, name)
    for rel, data in dict(FAKE, **(extra or {})).items():
        write(root, rel, data)
    with open(os.path.join(root, "UnityClient", "WAVES_BUILD.txt"), "w", encoding="utf-8") as f:
        f.write(POINTER)
    return root


def publish(src, pr, variants=("modern",), version=None, key=KEYFILE, copy=True):
    return PUB.publish(src, os.path.join(src, "UnityClient", "WAVES_BUILD.txt"), pr, version=version, variants=variants, copy=copy,
                       key_file=key, log=lambda *_a: None)


def serve(port, pr, allowed=("modern",), accounts=None, **kw):
    with open(os.path.join(pr, "manifest.json"), "rb") as f:
        client = C.requirement_from_manifest(f.read(), allowed)
    acc = None
    if accounts:
        acc = os.path.join(TMP, "acc_%d.json" % port)
        with open(acc, "w", encoding="utf-8") as f:
            json.dump(accounts, f)
    kw.setdefault("version", client["base"])           # the real gate's version() = its patch root's manifest version
    srv = mock_server.start_mock(port, patch_root=pr, client=client, accounts_file=acc, **kw)
    SERVERS.append(srv)
    return srv


def settings(port, **kw):
    s = dict(core.DEFAULT_SETTINGS)
    s.update(server_address="127.0.0.1:%d" % GAME, web_port_override=port, use_https=False, delivery_mode="library",
             library_dir=os.path.join(TMP, "lib_%d" % port), official_url="http://127.0.0.1:1/patch/", official_pin="",
             log_dir=os.path.join(TMP, "logs"), minimize_on_play=False, master_url="none")
    s.update(kw)
    return s


def addr_of(s):
    return L.address_from_settings(s)


# ==================================================================================================== server info
class ServerInfoTests(unittest.TestCase):
    def test_missing_means_32bit(self):
        for st in (None, {}, {"client": None}, {"client": {"base": "1048p-x", "protocol": 1048}}, {"client": {"type": "x86"}},
                   {"client": "x64"}):
            self.assertEqual(X.server_client(st), {"type": "x86"}, st)

    def test_x64_fields(self):
        i = X.server_client({"client": {"type": "x64", "protocol": 64048, "base": "x64-1", "base_sha256": "A" * 64,
                                        "clients": ["classic", "bogus", "modern"]}})
        self.assertEqual((i["type"], i["protocol"], i["clients"], i["base_sha256"]), ("x64", 64048, ["modern", "classic"], "a" * 64))
        self.assertEqual(X.server_client({"client": {"type": "x64"}})["clients"], ["modern"])       # no list = Modern

    def test_variant_choice(self):
        both = {"type": "x64", "protocol": C.PROTOCOL, "clients": ["modern", "classic"]}
        s = dict(core.DEFAULT_SETTINGS)
        self.assertEqual(X.offered(s, both), ["modern"])                     # Classic hidden by default (owner 2026-10-30)
        self.assertEqual(X.choose_variant(s, "h:1", both), ("modern", ""))
        s["x64_classic"] = True
        self.assertEqual(X.offered(s, both), ["modern", "classic"])
        X.remember_variant(s, "h:1", "classic")
        self.assertEqual(X.choose_variant(s, "h:1", both)[0], "classic")     # remembered per server
        self.assertEqual(X.choose_variant(s, "h:2", both)[0], "modern")
        only_modern = dict(both, clients=["modern"])                          # a server may allow Modern only
        self.assertEqual(X.choose_variant(s, "h:1", only_modern)[0], "modern")
        only_classic = dict(both, clients=["classic"])
        s["x64_classic"] = False
        v, why = X.choose_variant(s, "h:1", only_classic)
        self.assertIsNone(v)
        self.assertIn("64-bit Classic", why)
        v, why = X.choose_variant(s, "h:1", dict(both, protocol=99999))
        self.assertIsNone(v)
        self.assertIn("newer", why)

    def test_display_options(self):
        """The launcher's Settings > Display (shared with the 32-bit client) -> DF64_DISPLAY_MODE / WINDOW_MODE / MONITOR."""
        modes = ((1920, 1080), [(1920, 1080, 144, False), (1600, 900, 60, True), (1280, 720, 60, True)])
        s = dict(core.DEFAULT_SETTINGS)
        self.assertEqual(X.display_env(dict(s, display_mode="borderless"), modes), {"DF64_DISPLAY_MODE": "borderless", "DF64_MONITOR": "0"})
        self.assertEqual(X.display_env(dict(s, display_mode="windowed", window_mode="1280x720"), modes),
                         {"DF64_DISPLAY_MODE": "windowed", "DF64_WINDOW_MODE": "1280x720", "DF64_MONITOR": "0"})
        e = X.display_env(dict(s, display_mode="windowed", window_mode="1920x1080"), modes)   # too big for a window: largest that fits
        self.assertEqual(e["DF64_WINDOW_MODE"], "1600x900")
        e = X.display_env(dict(s, display_mode="fullscreen", window_mode="", monitor=2), modes)
        self.assertEqual((e["DF64_DISPLAY_MODE"], e["DF64_WINDOW_MODE"], e["DF64_MONITOR"]), ("fullscreen", "1920x1080", "2"))
        self.assertEqual(X.display_env(dict(s, display_mode="resizable", window_mode="1600x900"), modes)["DF64_DISPLAY_MODE"], "resizable")
        self.assertEqual(X.display_env(dict(s, display_mode="maximized", window_mode="1600x900"), modes),
                         {"DF64_DISPLAY_MODE": "maximized", "DF64_MONITOR": "0"})
        self.assertEqual(L.display_mode_of({"display_mode": "maximized"}), "windowed")      # the 32-bit client: a normal window
        self.assertEqual(L.display_choice({"display_mode": "maximized"}), "maximized")
        self.assertEqual(X.display_env(dict(s, display_mode="borderless"), modes=("broken",)), {})

    def test_older_launcher_refuses_cleanly(self):
        """A 1.1.x launcher reads the x64 block as another game protocol: refused before anything is sent."""
        req = D.requirement({"client": {"type": "x64", "protocol": C.PROTOCOL, "base": "x64-1", "base_sha256": "a" * 64}})
        act, _have, msg = D.compare_client(dict(core.DEFAULT_SETTINGS), L.parse_address("127.0.0.1:%d" % GAME), req)
        self.assertEqual(act, "refuse")
        self.assertIn("different game client", msg)

    def test_launcher_version_1_2_1(self):
        """[1.2.1] fast up-to-date check (1.2.0: the release that plays 64-bit servers): version, user agent, and the 1.1.x /
        1.2.0 self-update sees it as newer."""
        import re
        with open(os.path.join(HERE, "launcher_app.py"), "r", encoding="utf-8") as f:
            ver = re.search(r'^APP_VERSION = "([^"]+)"', f.read(), re.M).group(1)
        self.assertEqual(ver, "1.2.1")
        self.assertEqual(D.USER_AGENT, "DarkfallInfiniteLauncher/" + ver)
        self.assertGreater(D._vt(ver), D._vt("1.2.0"))
        self.assertGreater(D._vt(ver), D._vt("1.1.11"))
        self.assertGreater(D._vt(ver), D._vt("1.1.9"))

    def test_master_entry_client(self):
        import server_browser as SB
        base = {"host": "play.example.org", "game_port": 21000, "https_port": 21443, "fingerprint": "AB" * 32, "name": "X"}
        self.assertEqual(SB.ServerEntry.from_master(base).client, "x86")
        self.assertEqual(SB.ServerEntry.from_master(dict(base, client="x64")).client, "x64")
        self.assertEqual(SB.ServerEntry.from_master(dict(base, client="weird")).client, "x86")


# ==================================================================================================== package rules
class PackageTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = make_source()
        cls.pr = os.path.join(TMP, "pr_rules")
        cls.m = publish(cls.src, cls.pr, variants=("modern", "classic"))

    def test_what_ships(self):
        f = self.m["files"]
        for rel in ("Client/Build/All/test1048.jar", "Client/rebuild64/out/native_t1/Release/SFMiddleWare.dll",
                    "UnityClient/Builds/Build_T/DFMirror.exe", "Client/rebuild64/assets_enhanced/e.dds",
                    "Client/rebuild64/out/java_client/fr.class", "Client/data_trees_v1/collision/partial/t.bin"):
            self.assertIn(rel, f)
        for rel in ("Client/Source/override_ui/src/DfUiTheme.java", "Client/data/dev/dfdata/pathgraphs_generated/nav.bin",
                    "Client/rebuild64/toolchain/jdk8/bin/javac.exe", "Client/rebuild64/out/native_t1/Release/dfnet_tests.exe",
                    "Client/rebuild64/out/native_t1/Release/SFMiddleWare.lib", "Client/rebuild64/dx11_dev/out_post/reports/r.txt",
                    "UnityClient/Builds/Build_T/DFMirror_BurstDebugInformation_DoNotShip/x.pdb"):
            self.assertNotIn(rel, f)
        # one client, one set of Java files: the build output ships as built, admin window included (it opens only for staff);
        # the old class folders (Source\override_ui classes, java_compat_ui) are not part of the package any more
        for k in JAVA_CLIENT:
            self.assertEqual(f["Client/rebuild64/out/java_client/" + k]["sha256"], hashlib.sha256(JAVA_CLIENT[k]).hexdigest())
        self.assertFalse([r for r in f if r.startswith(("Client/Source/override_ui/", "Client/rebuild64/out/java_compat_ui/"))])

    def test_java_set_must_be_the_build_output(self):
        # a class added to / changed in the folder after the build is refused
        src = make_source("src64_extra", {"Client/rebuild64/out/java_client/DfUiLeak.class": b"\xca\xfe extra"})
        with self.assertRaises(SystemExit) as cm:
            publish(src, os.path.join(TMP, "pr_extra"))
        self.assertIn("build output", str(cm.exception))
        src = make_source("src64_changed", {"Client/rebuild64/out/java_client/fr.class": b"\xca\xfe edited"})
        with self.assertRaises(SystemExit):
            publish(src, os.path.join(TMP, "pr_changed"))
        # a pointer naming another class folder is refused
        src = make_source("src64_other", {"Client/rebuild64/out/admin_tools9/java/fr.class": b"\xca\xfe fr"})
        with open(os.path.join(src, "UnityClient", "WAVES_BUILD.txt"), "w", encoding="utf-8") as fp:
            fp.write(POINTER.replace("java=out\\java_client", "java=out\\admin_tools9\\java"))
        with self.assertRaises(SystemExit) as cm:
            publish(src, os.path.join(TMP, "pr_other"))
        self.assertIn("one client class set", str(cm.exception))

    def test_classpath_duplicates_refused(self):
        files = {"Client/rebuild64/out/java_client/" + k: {"sha256": hashlib.sha256(v).hexdigest()} for k, v in JAVA_CLIENT.items()}
        files["Client/rebuild64/out/java_compat/gze.class"] = {"sha256": "0"}
        cp = ["Client/rebuild64/out/java_compat", "Client/rebuild64/out/java_client", "Client/Build/All/test1048.jar"]
        self.assertEqual(PUB.java_set_problems(self.src, {k: v for k, v in files.items() if "java_compat/" not in k}, cp), [])
        self.assertTrue([p for p in PUB.java_set_problems(self.src, files, cp) if "gze.class in" in p])

    def test_launch_block(self):
        la = self.m["launch"]
        self.assertEqual(la["classpath"], ["Client/rebuild64/out/java_launcher", "Client/rebuild64/out/java_compat",
                                           "Client/rebuild64/out/java_client", "Client/Build/All/test1048.jar"])
        self.assertEqual(la["variants"]["modern"]["env_paths"]["DF64_UNITY_PLAYER"], "UnityClient/Builds/Build_T/DFMirror.exe")
        self.assertEqual(self.m["client_type"], "x64")

    def test_signature_kind(self):
        with open(os.path.join(self.pr, "manifest.json"), "rb") as f:
            data = f.read()
        with open(os.path.join(self.pr, "manifest.sig.json"), "r", encoding="utf-8") as f:
            sig = json.load(f)
        self.assertEqual(DC.verify_signed(data, sig, C.KIND), self.m["version"])
        with self.assertRaises(DC.Refused):
            DC.verify_signed(data, sig, "base-manifest")         # never usable as a 32-bit base (and the other way round)
        self.assertEqual(dfi_sign.verify_all(self.pr, keys=[TEST_PUB]), 0)

    def test_variant_split(self):
        la = C.check_launch(self.m, self.m["files"])
        modern = C.files_for(self.m["files"], la, "modern")
        classic = C.files_for(self.m["files"], la, "classic")
        self.assertIn("UnityClient/Builds/Build_T/DFMirror.exe", modern)
        self.assertNotIn("UnityClient/Builds/Build_T/DFMirror.exe", classic)
        self.assertIn("Client/rebuild64/assets_enhanced/e.dds", classic)
        self.assertNotIn("Client/rebuild64/assets_enhanced/e.dds", modern)
        self.assertIn("Client/Build/All/test1048.jar", modern)
        self.assertIn("Client/Build/All/test1048.jar", classic)

    def test_launch_block_refusals(self):
        files = self.m["files"]

        def bad(mut):
            m = json.loads(json.dumps(self.m))
            mut(m["launch"])
            with self.assertRaises(DC.Refused):
                C.check_launch(m, files)
        bad(lambda la: la.update(java="../evil/java.exe"))
        bad(lambda la: la.update(java="Client/Build/All/test1048.jar"))
        bad(lambda la: la["classpath"].append("C:/Windows/evil"))
        bad(lambda la: la["classpath"].append("Client/not/there"))
        bad(lambda la: la["jvm_args"].append("-javaagent:x.jar"))
        bad(lambda la: la["jvm_args"].append("-agentlib:jdwp=transport=dt_socket"))
        bad(lambda la: la.update(entry=["evil.Main"]))
        bad(lambda la: la["env"].update(PATH="C:/evil"))
        bad(lambda la: la["env_paths"].update(DF64_X="../../x"))
        bad(lambda la: la["variants"].update(other={}))
        bad(lambda la: la.update(natives="Client/Build"))
        m = dict(self.m, client_type="x86")
        with self.assertRaises(DC.Refused):
            C.check_launch(m, files)

    def test_requirement_mirrors_gate(self):
        with open(os.path.join(self.pr, "manifest.json"), "rb") as f:
            raw = f.read()
        r = C.requirement_from_manifest(raw, ("modern",))
        self.assertEqual((r["type"], r["protocol"], r["clients"], r["base"]), ("x64", C.PROTOCOL, ["modern"], self.m["version"]))
        self.assertEqual(r["base_sha256"], hashlib.sha256(raw).hexdigest())
        self.assertEqual(C.requirement_from_manifest(raw, ("modern", "classic"))["clients"], ["modern", "classic"])

    def test_publish_patch_dispatch(self):
        pr = os.path.join(TMP, "pr_dispatch")
        r = subprocess.run([sys.executable, "-I", os.path.join(str(dfi.PATCHER32), "publish_patch.py"), "--client", "x64",
                            "--source", self.src, "--pointer", os.path.join(self.src, "UnityClient", "WAVES_BUILD.txt"),
                            "--patchroot", pr, "--key", KEYFILE, "--version", "x64-test.1"], capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertTrue(os.path.isfile(os.path.join(pr, "manifest.sig.json")))


# ==================================================================================================== sync + launch
class SyncTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = make_source("src_sync")
        cls.pr = os.path.join(TMP, "pr_sync")
        publish(cls.src, cls.pr, variants=("modern", "classic"), version="x64-t.1")
        cls.srv = serve(P_X64, cls.pr, allowed=("modern", "classic"))

    def test_1_install_modern_then_classic(self):
        s = settings(P_X64)
        a = addr_of(s)
        r = X.sync_client64(s, a, "modern")
        play = r["play"]
        self.assertEqual((r["client_type"], r["variant"], r["base_version"]), ("x64", "modern", "x64-t.1"))
        self.assertEqual(os.path.dirname(play), os.path.join(D.library_dir(s), "x64"))       # short: Windows' 260-char limit
        self.assertEqual(len(os.path.basename(play)), 10)
        dll = os.path.join(play, "Client", "rebuild64", "out", "native_t1", "Release", "SFMiddleWare.dll")
        mirror = os.path.join(play, "UnityClient", "Builds", "Build_T", "DFMirror.exe")
        self.assertTrue(os.path.isfile(dll) and os.path.isfile(mirror))
        self.assertFalse(os.path.exists(os.path.join(play, "Client", "rebuild64", "assets_enhanced")))
        self.assertTrue(os.path.isdir(os.path.join(play, "Client", "rebuild64", "userdata")))
        lib = D.Library(D.library_dir(s))
        self.assertTrue(os.path.samefile(dll, lib.obj(hashlib.sha256(FAKE["Client/rebuild64/out/native_t1/Release/SFMiddleWare.dll"]).hexdigest())))
        self.assertEqual(X.launch_problems64(play, r["launch"], "modern"), [])
        st = D.load_json(os.path.join(X.play_dir(s, a)[0], X.STATE))
        self.assertEqual(st["variant"], "modern")
        # a second sync: nothing downloaded, nothing relinked
        r2 = X.sync_client64(s, a, "modern")
        self.assertEqual((r2["downloaded"], r2["linked"] + r2["copied"]), (0, 0))
        # switch to Classic: the mirror player goes, the enhanced assets come
        r3 = X.sync_client64(s, a, "classic")
        self.assertFalse(os.path.exists(mirror))
        self.assertFalse(os.path.exists(dll))                       # Modern's natives go, Classic's own come
        cdll = os.path.join(play, "Client", "rebuild64", "out", "native_display2", "Release", "SFMiddleWare.dll")
        self.assertTrue(os.path.isfile(cdll))
        self.assertIn("-Djava.library.path=" + os.path.dirname(cdll), X.command64(play, r3["launch"], "classic")[0])
        self.assertEqual(X.launch_problems64(play, r3["launch"], "classic"), [])
        self.assertTrue(os.path.isfile(os.path.join(play, "Client", "rebuild64", "assets_enhanced", "e.dds")))
        self.assertGreater(r3["removed"], 0)

    def test_2_command_and_environment(self):
        s = settings(P_X64)
        r = X.sync_client64(s, addr_of(s), "modern")
        play, la = r["play"], r["launch"]
        argv, cwd = X.command64(play, la)
        self.assertEqual(argv[0], os.path.join(play, "Client", "rebuild64", "toolchain", "jdk8", "jre", "bin", "java.exe"))
        self.assertEqual(argv[-2:], ["df64.VendorCompatMain", "spenefett.SFMainClient"])
        cp = argv[argv.index("-cp") + 1].split(";")
        self.assertTrue(all(p.startswith(play) for p in cp))
        self.assertEqual(cwd, os.path.join(play, "Client", "rebuild64"))
        self.assertIn("-Djava.library.path=" + os.path.join(play, "Client", "rebuild64", "out", "native_t1", "Release"), argv)
        env = X.env64(play, la, "modern", s, base={"PATH": "x", "DF64_TEST_INPUT_FILE": "evil", "JAVA_TOOL_OPTIONS": "-javaagent:x",
                                                    "SFBASE": "C:/other", "df64_lower": "y"})
        self.assertNotIn("DF64_TEST_INPUT_FILE", env)
        self.assertNotIn("JAVA_TOOL_OPTIONS", env)
        self.assertNotIn("df64_lower", env)
        self.assertEqual(env["SFBASE"], os.path.join(play, "Client"))
        self.assertEqual(env["DF64_UNITY_MIRROR"], "1")
        self.assertEqual(env["DF64_UNITY_MIRROR_ONLY"], "1")
        self.assertEqual(env["DF64_UNITY_PLAYER"], os.path.join(play, "UnityClient", "Builds", "Build_T", "DFMirror.exe"))
        self.assertEqual(env["DF64_COLLISION_OVERLAY"], os.path.join(play, "Client", "data_trees_v1"))
        self.assertEqual(env["DF64_RENDER_BACKEND"], "dx11")
        self.assertEqual(env["PATH"], "x")

    def test_3_session_lobby_block(self):
        s = settings(P_X64)
        r = X.sync_client64(s, addr_of(s), "modern")
        made = []

        def blocks():
            b = core.LobbyBlock(b"DFI_X64_TEST_%d" % os.getpid(), b"DFI_X64_TEST_EV_%d" % os.getpid())
            made.append(b)
            return b
        events = []
        sess = X.make_session64(s, addr_of(s), "df64dev2", "pw-secret-1", 50001, lambda k, t: events.append(k), r,
                                block_factory=blocks)
        sess.command = lambda: ([sys.executable, "-c", "import time,sys; time.sleep(1.5); sys.exit(7)"], TMP)
        seen_env = sess.environment()
        sess.start()
        self.assertEqual(sess.lobby_bytes(), core.build_lobby_block("127.0.0.1", GAME, 1, 50001, "df64", "df64dev2", "pw-secret-1"))
        sess.thread.join(20)
        self.assertEqual(sess.returncode, 7)
        self.assertEqual(events[0], "started")
        self.assertEqual(events[-1], "exited")
        self.assertNotIn("pw-secret-1", " ".join(sess.command()[0]))
        self.assertEqual(seen_env["SFBASE"], os.path.join(r["play"], "Client"))

    def test_4_refusals(self):
        # another key signed it
        src = make_source("src_evil")
        pr = os.path.join(TMP, "pr_evil")
        other = os.path.join(TMP, "other_key.json")
        oseed = bytes(range(40, 72))
        dfi_sign.write_json(other, {"seed": oseed.hex(), "public": ed25519.public_key(oseed).hex()})
        publish(src, pr, key=other, version="x64-evil.1")
        serve(P_OTHER, pr)
        s = settings(P_OTHER)
        with self.assertRaises(D.SyncError) as cm:
            X.sync_client64(s, addr_of(s), "modern")
        self.assertEqual(cm.exception.kind, "refused")
        self.assertIn("official", str(cm.exception))
        # signed as a 32-bit base (kind base-manifest): refused as a 64-bit package
        dfi_sign.sign_file(SEED, os.path.join(pr, "manifest.json"), "base-manifest", "x64-evil.1")
        with self.assertRaises(D.SyncError):
            X.sync_client64(s, addr_of(s), "modern")
        # unsigned
        os.remove(os.path.join(pr, "manifest.sig.json"))
        with self.assertRaises(D.SyncError) as cm:
            X.sync_client64(s, addr_of(s), "modern")
        self.assertEqual(cm.exception.kind, "refused")

    def test_5_tampered_file(self):
        src = make_source("src_tamper")
        pr = os.path.join(TMP, "pr_tamper")
        publish(src, pr, version="x64-tamper.1")
        srv = serve(P_X86, pr)
        srv.state.tamper["files/UnityClient/Builds/Build_T/DFMirror_Data/data.unity3d"] = 4096
        s = settings(P_X86)
        with self.assertRaises(D.SyncError) as cm:
            X.sync_client64(s, addr_of(s), "modern")
        self.assertEqual(cm.exception.kind, "refused")

    def test_7_too_deep_library_refused_before_download(self):
        deep = os.path.join(TMP, "d" * 120, "e" * 90)
        s = settings(P_X64, library_dir=deep)
        with self.assertRaises(D.SyncError) as cm:
            X.sync_client64(s, addr_of(s), "modern")
        self.assertIn("too deep", str(cm.exception))
        self.assertFalse(os.path.isdir(os.path.join(deep, "store", "00")) and os.listdir(os.path.join(deep, "store")))

    def test_6_gc_keeps_64bit_files(self):
        """A 32-bit sync's garbage collection must not delete the 64-bit play folder's store objects (state64.json)."""
        s = settings(P_X64)
        r = X.sync_client64(s, addr_of(s), "modern")
        lib = D.Library(D.library_dir(s))
        keep = lib.referenced()
        st = D.load_json(os.path.join(X.play_dir(s, addr_of(s))[0], X.STATE))
        self.assertTrue(set(st["files"].values()) <= keep)
        lib.gc(keep)
        self.assertEqual(X.launch_problems64(r["play"], r["launch"], "modern"), [])


# ==================================================================================================== [1.2.1] fast check
P_FAST = 18705


class FastCheckTests(unittest.TestCase):
    """[1.2.1] the signed version fingerprint + the play folder's stat snapshot (client64.sync_client64)."""
    n = 0

    def setUp(self):
        FastCheckTests.n += 1
        self.port = P_FAST + FastCheckTests.n             # a fresh server, patch root and library per test
        self.src = make_source("src_fast%d" % self.n)
        self.pr = os.path.join(TMP, "pr_fast%d" % self.n)
        publish(self.src, self.pr, version="x64-fast.1")
        self.srv = serve(self.port, self.pr)
        self.s = settings(self.port)
        self.a = addr_of(self.s)

    def gets(self):
        return [p for m, p in self.srv.state.requests if m == "GET" and p.startswith("/patch/")]

    def sync(self, **kw):
        del self.srv.state.requests[:]
        return X.sync_client64(self.s, self.a, "modern", **kw)

    def test_1_publish_writes_signed_fingerprint(self):
        with open(os.path.join(self.pr, "manifest.json"), "rb") as f:
            raw = f.read()
        with open(os.path.join(self.pr, *C.FP_FILE.split("/")), "rb") as f:
            data = f.read()
        sig = D.load_json(os.path.join(self.pr, *C.FP_SIG.split("/")))
        fp = C.check_fingerprint(data, sig)
        self.assertEqual(fp, {"version": "x64-fast.1", "manifest_sha256": hashlib.sha256(raw).hexdigest()})
        self.assertLess(len(data), 1024)
        self.assertEqual(dfi_sign.verify_all(self.pr), 0)                    # manifest + fingerprint + packs all ok
        # the manifest's signature is never a fingerprint's (and the other way round)
        with self.assertRaises(DC.Refused):
            C.check_fingerprint(data, D.load_json(os.path.join(self.pr, "manifest.sig.json")))
        with self.assertRaises(DC.Refused):
            DC.verify_signed(raw, sig, C.KIND)
        # a fingerprint that no longer names manifest.json: verify reports it stale
        mf = os.path.join(self.pr, "manifest.json")
        with open(mf, "ab") as f:
            f.write(b"\n")
        dfi_sign.sign_file(SEED, mf, C.KIND, "x64-fast.1")
        self.assertEqual(dfi_sign.verify_fingerprint(self.pr), 1)
        dfi_sign.main(["fingerprint-client64", "--patchroot", self.pr, "--key", KEYFILE])    # the fingerprint only
        self.assertEqual(dfi_sign.verify_all(self.pr), 0)

    def test_2_match_is_the_fast_path(self):
        r = self.sync()
        self.assertFalse(r["fast"])
        self.assertTrue(os.path.isfile(os.path.join(r["play"], X.FAST)))
        r2 = self.sync()
        self.assertTrue(r2["fast"])
        self.assertEqual((r2["base_version"], r2["variant"], r2["launch"]), ("x64-fast.1", "modern", r["launch"]))
        self.assertEqual(sorted(self.gets()), ["/patch/" + C.FP_FILE, "/patch/" + C.FP_SIG])   # nothing else was read
        self.assertEqual(X.launch_problems64(r2["play"], r2["launch"], "modern"), [])
        # the status names another manifest than the fingerprint (a stale fingerprint): the full check
        r3 = self.sync(expect_sha="0" * 64)
        self.assertFalse(r3["fast"])
        self.assertIn("/patch/manifest.json", self.gets())
        # UPDATE / Repair (verify) never takes the fast path
        r4 = self.sync(verify=True)
        self.assertFalse(r4["fast"])
        self.assertNotIn("/patch/" + C.FP_FILE, self.gets())

    def test_3_mismatch_downloads_only_the_difference(self):
        r = self.sync()
        play = r["play"]
        tex = "Client/data/dev/dfdata/texture/rock.dds"
        write(self.src, tex, os.urandom(200 * 1024))                                         # changed
        write(self.src, "Client/data/dev/dfdata/texture/new.dds", b"new texture" * 50)        # added
        os.remove(os.path.join(self.src, "Client", "data_trees_v1", "collision", "partial", "t.bin"))   # obsolete
        os.makedirs(os.path.join(self.src, "Client", "data_trees_v1", "collision", "keep"), exist_ok=True)
        write(self.src, "Client/data_trees_v1/collision/keep/k.bin", b"keep")                # (the folder stays listed)
        publish(self.src, self.pr, version="x64-fast.2")
        r2 = self.sync()
        self.assertFalse(r2["fast"])
        self.assertEqual(r2["base_version"], "x64-fast.2")
        self.assertIn("/patch/manifest.json", self.gets())
        self.assertEqual(r2["downloaded"], 3)                    # changed + 2 added; nothing else fetched
        self.assertEqual(r2["linked"] + r2["copied"], 3)         # nothing else relinked
        self.assertEqual(r2["removed"], 1)
        self.assertEqual(r2["rehashed"], 0)
        self.assertFalse(os.path.exists(os.path.join(play, "Client", "data_trees_v1", "collision", "partial", "t.bin")))
        with open(os.path.join(play, *tex.split("/")), "rb") as f, open(os.path.join(self.src, *tex.split("/")), "rb") as g:
            self.assertEqual(f.read(), g.read())
        self.assertTrue(self.sync()["fast"])                     # the new fingerprint is remembered

    def test_4_tampered_fingerprint_refused(self):
        self.sync()
        fpf = os.path.join(self.pr, *C.FP_FILE.split("/"))
        with open(fpf, "rb") as f:
            good = f.read()
        bad = good.replace(b"x64-fast.1", b"x64-fast.9")
        with open(fpf, "wb") as f:
            f.write(bad)
        with self.assertRaises(D.SyncError) as cm:
            self.sync()
        self.assertEqual(cm.exception.kind, "refused")
        self.assertIn("fingerprint", str(cm.exception))
        # signed, but by another key
        oseed = bytes(range(80, 112))
        dfi_sign.write_json(os.path.join(self.pr, *C.FP_SIG.split("/")), DC.make_signature(oseed, bad, C.FP_KIND, "x64-fast.9"))
        with self.assertRaises(D.SyncError) as cm:
            self.sync()
        self.assertEqual(cm.exception.kind, "refused")
        # the official key's signature of the MANIFEST put next to the fingerprint
        with open(fpf, "wb") as f:
            f.write(good)
        shutil.copyfile(os.path.join(self.pr, "manifest.sig.json"), os.path.join(self.pr, *C.FP_SIG.split("/")))
        with self.assertRaises(D.SyncError) as cm:
            self.sync()
        self.assertEqual(cm.exception.kind, "refused")
        # the fingerprint without a signature
        os.remove(os.path.join(self.pr, *C.FP_SIG.split("/")))
        with self.assertRaises(D.SyncError) as cm:
            self.sync()
        self.assertEqual(cm.exception.kind, "refused")

    def test_5_missing_fingerprint_falls_back_to_the_full_check(self):
        PUB.drop_fingerprint(self.pr)                            # a server published before 1.2.1
        r = self.sync()
        self.assertFalse(r["fast"])
        self.assertTrue(os.path.isfile(os.path.join(r["play"], X.FAST)))
        r2 = self.sync()
        self.assertFalse(r2["fast"])                             # every PLAY: manifest + full check, as 1.2.0
        self.assertIn("/patch/manifest.json", self.gets())
        self.assertEqual((r2["downloaded"], r2["linked"] + r2["copied"]), (0, 0))
        # the server starts publishing it: the very next PLAY is the fast path (the state already holds the fingerprint)
        dfi_sign.main(["fingerprint-client64", "--patchroot", self.pr, "--key", KEYFILE])
        self.assertTrue(self.sync()["fast"])

    def test_6_stat_change_rehashes_only_that_file(self):
        r = self.sync()
        rel = "Client/data/dev/dfdata/texture/rock.dds"
        p = os.path.join(r["play"], *rel.split("/"))
        st = os.stat(p)
        os.utime(p, ns=(st.st_atime_ns, st.st_mtime_ns + 5 * 10 ** 9))      # same bytes, another time
        hashed = []
        orig = D._sha_file
        D._sha_file = lambda q: (hashed.append(os.path.normcase(os.path.abspath(q))), orig(q))[1]
        try:
            r2 = self.sync()
        finally:
            D._sha_file = orig
        self.assertFalse(r2["fast"])
        self.assertEqual(hashed, [os.path.normcase(os.path.abspath(p))])  # that file only
        self.assertEqual((r2["rehashed"], r2["repaired"], r2["downloaded"], r2["linked"] + r2["copied"]), (1, 0, 0, 0))
        self.assertNotIn("/patch/manifest.json", self.gets())               # the library's copy (the fingerprint names it)
        self.assertTrue(self.sync()["fast"])                                # the new time is remembered
        # same size, other bytes (written through the hard link): hashed, store object dropped, fetched again
        os.chmod(p, 0o666)
        with open(p, "r+b") as f:
            f.write(b"\0" * 64)
        r3 = self.sync()
        self.assertEqual((r3["rehashed"], r3["repaired"], r3["downloaded"]), (1, 1, 1))
        with open(p, "rb") as f:
            self.assertEqual(hashlib.sha256(f.read()).hexdigest(), hashlib.sha256(FAKE[rel]).hexdigest())
        # a deleted file: repaired the same way
        os.chmod(p, 0o666)
        os.remove(p)
        r4 = self.sync()
        self.assertEqual((r4["rehashed"], r4["repaired"]), (1, 1))
        self.assertTrue(os.path.isfile(p))
        self.assertTrue(self.sync()["fast"])


# ==================================================================================================== the window
class UiTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        global A
        import launcher_app as A
        from PySide6.QtGui import QColor, QPainter  # noqa: F401
        cls.app = A.make_app(["test"])
        cls.src = make_source("src_ui")
        cls.pr = os.path.join(TMP, "pr_ui")
        publish(cls.src, cls.pr, variants=("modern", "classic"), version="x64-ui.1")
        cls.srv = serve(P_UI, cls.pr, allowed=("modern", "classic"),
                        accounts={"df64dev2": {"password": "password123", "email": "", "characters": [{"id": 50001, "name": "Test Dwarf"}]}},
                        name="Darkfall Infinite 64 (test)")

    def wait(self, cond, timeout=20, msg=""):
        t = time.time()
        while time.time() - t < timeout:
            self.app.processEvents()
            if cond():
                return
            time.sleep(0.02)
        raise AssertionError("timed out: " + msg)

    def shot(self, name, w):
        os.makedirs(SHOTS, exist_ok=True)
        t = time.time()
        while time.time() - t < 0.3:
            self.app.processEvents()
            time.sleep(0.02)
        w.grab().save(os.path.join(SHOTS, name + ".png"))

    def window(self, **kw):
        s = settings(P_UI, **kw)
        s["browser_favourites"] = [{"key": "127.0.0.1:%d" % GAME, "address": "127.0.0.1:%d" % GAME, "name": "Darkfall Infinite 64 (test)",
                                    "fp": "", "web_port": P_UI, "https_port": 0}]
        s["last_server"] = "127.0.0.1:%d" % GAME
        tag = self.id().split(".")[-1][:12]
        w = A.LauncherWindow(s, block_factory=lambda: core.LobbyBlock(b"DFI_X64_UI_%s_%d" % (tag.encode(), os.getpid()),
                                                                      b"DFI_X64_UI_EV_%s_%d" % (tag.encode(), os.getpid())))
        w.show()
        self.addCleanup(lambda: (w.timer.stop(), w.hide(), w.deleteLater()))
        return w

    def test_1_x64_server_shown_modern_only(self):
        w = self.window()
        self.wait(lambda: w.pill.state == "online", msg="online")
        self.wait(lambda: getattr(w, "server_x64", None) is not None, msg="x64 info")
        self.assertIn("64-BIT", w.sub.text())
        self.assertFalse(w.variant_box.isVisible())          # Classic hidden: no choice to show
        self.shot("60_x64_server_modern_only", w)

    def test_2_classic_enabled_shows_choice(self):
        w = self.window(x64_classic=True)
        self.wait(lambda: getattr(w, "server_x64", None) is not None, msg="x64 info")
        self.assertTrue(w.variant_box.isVisible())
        self.assertEqual(w.variant.value(), "modern")
        w.variant.set_value("classic")
        self.assertEqual(w.s["x64_variants"]["127.0.0.1:%d" % GAME], "classic")
        self.shot("61_x64_choice_when_classic_enabled", w)

    def test_4_settings_display_choices(self):
        w = self.window(display_mode="maximized")
        self.wait(lambda: w.pill.state == "online", msg="online")
        w.open_advanced()
        self.assertEqual(list(w.drawer.display.buttons), ["windowed", "resizable", "maximized", "borderless", "fullscreen"])
        self.assertEqual(w.drawer.display.value(), "maximized")
        self.assertFalse(w.drawer.window.isEnabled())                    # maximized: no size to pick
        self.shot("63_settings_display_maximized", w)
        w.drawer.display.set_value("resizable")
        self.assertEqual(w.collect()["display_mode"], "resizable")

    def test_3_play_installs_signs_in_and_starts(self):
        started = []
        orig = X.command64
        X.command64 = lambda play, la, *_v: (started.append(play) or ([sys.executable, "-c", "import time; time.sleep(2)"], TMP))
        self.addCleanup(lambda: setattr(X, "command64", orig))
        w = self.window(character_override=50001)
        self.wait(lambda: getattr(w, "server_x64", None) is not None, msg="x64 info")
        w.f_user.setText("df64dev2")
        w.f_pw.setText("password123")
        w.on_login()
        self.wait(lambda: w.session is not None and w.session.proc is not None, timeout=60,
                  msg="client started (status: %s)" % w.status.text())
        self.assertTrue(started and os.path.basename(os.path.dirname(started[0])) == "x64")
        self.assertIsInstance(w.session, X.Client64Session)
        self.assertEqual(w.session.lobby_bytes()[0x1c:0x20], b"df64")
        self.shot("62_x64_playing", w)
        self.wait(lambda: "closed" in w.status.text().lower(), timeout=30, msg="exited")
        self.assertIn("x64-ui.1", w.version_lbl.text())


# ==================================================================================================== END TO END
class E2E(unittest.TestCase):
    """The real Modern package from the workspace, a TEST key, a temp library, the private server on 127.0.0.1:46000."""
    FRONTEND = 46000
    ACCOUNT = "df64dev2"          # never df64dev (the owner's)
    WINDOW_S = 75                 # how long the test client may run

    def test_modern_end_to_end(self):
        secrets = str(dfi.SECRETS)
        key = os.path.join(secrets, "test_client64_signing_key.json")          # TEST key, local\secrets only
        if not os.path.isfile(key):
            dfi_sign.keygen(key)
        with open(key, "r", encoding="utf-8") as f:
            DC.OFFICIAL_PUBLIC_KEYS[:] = [json.load(f)["public"]]
        with open(os.path.join(secrets, "df64_dev_password.txt"), "r", encoding="utf-8") as f:
            pw = f.read().strip()
        work = os.environ.get("DFI_E2E_DIR") or TMP          # a kept folder (DFI_E2E_DIR) lets a second run reuse the install
        pr = os.path.join(work, "e2e_patchroot")
        t0 = time.time()
        # DFI_E2E_POINTER=<pointer file>: test a build before the published pointer names it (default WAVES_BUILD.txt)
        pointer = os.environ.get("DFI_E2E_POINTER") or PUB.DEFAULT_POINTER
        m = PUB.publish(PUB.DEFAULT_SOURCE, pointer, pr, version=None, variants=("modern",), copy=False,
                        key_file=key, log=print) or json.load(open(os.path.join(pr, "manifest.json"), encoding="utf-8"))
        print("E2E publish %s: %d files, %.1f GB in %.0f s" % (m["version"], m["file_count"], m["total_size"] / 1e9, time.time() - t0))
        with open(os.path.join(pr, "manifest.json"), "rb") as f:
            client = C.requirement_from_manifest(f.read(), ("modern",))
        acc = os.path.join(TMP, "e2e_acc.json")
        with open(acc, "w", encoding="utf-8") as f:
            json.dump({self.ACCOUNT: {"password": pw, "email": "", "characters": [{"id": 50001, "name": "df64dev2 test"}]}}, f)
        pw = None
        gate = mock_server.start_mock(18720, patch_root=pr, files_root=PUB.DEFAULT_SOURCE, client=client, accounts_file=acc,
                                      name="64-bit test gate", version=client["base"])
        SERVERS.append(gate)
        lib = os.path.join(work, "e2e_library")
        s = dict(core.DEFAULT_SETTINGS)
        s.update(server_address="127.0.0.1:%d" % self.FRONTEND, web_port_override=18720, use_https=False, library_dir=lib,
                 delivery_mode="library", log_dir=os.path.join(work, "e2e_logs"), master_url="none")
        a = L.address_from_settings(s)
        st = a.api().status()
        info = X.server_client(st)
        self.assertEqual(info["type"], "x64")
        variant, why = X.choose_variant(s, "127.0.0.1:%d" % self.FRONTEND, info)
        self.assertEqual(variant, "modern", why)
        t0 = time.time()
        last = [0]

        def cb(snap):
            if time.time() - last[0] > 15:
                last[0] = time.time()
                print("  sync %s %s/%s files %s/%s MB" % (snap["phase"], snap["files"], snap["files_total"], snap["bytes"] >> 20,
                                                          snap["bytes_total"] >> 20))
        r = X.sync_client64(s, a, variant, cb)
        print("E2E install: %d downloaded, %d linked, %d copied in %.0f s -> %s" % (r["downloaded"], r["linked"], r["copied"],
                                                                                  time.time() - t0, r["play"]))
        self.assertEqual(X.launch_problems64(r["play"], r["launch"], "modern"), [])
        r2 = X.sync_client64(s, a, variant)                       # update check: nothing to do
        self.assertEqual(r2["downloaded"], 0)
        login = a.api().login(self.ACCOUNT, json.load(open(acc, encoding="utf-8"))[self.ACCOUNT]["password"])
        cid = login["characters"][0]["id"]
        # [2026-10-30] never next to another 64-bit client: a second client from the same natives shares their compiled-in
        # rebuild64 folder (userdata, reports), and the owner's client shut down twice right when this test's client started
        busy = _running_clients()
        if busy:
            self.skipTest("another 64-bit client is running (%s) - not launching" % busy)
        # the lobby mapping must be free (an owner's launcher may hold it while his client starts): never take it over
        if _mapping_exists(b"SFLOBBY_LOGININFO_DATA"):
            self.skipTest("SFLOBBY_LOGININFO_DATA is held by another launcher right now")
        # [2026-10-30] natives from native_unity27 / native_display2 on take their root at run time (DF64_PORT_DIR = the play
        # folder's Client\rebuild64) and accept a log file only under it: the test log goes to the play folder. Older natives
        # (native_unity26 and before) had the workspace root compiled in and refused any SFBASE but the workspace's
        # 64bit\Client (getDFBasePath SecurityException -> ExceptionInInitializerError); DFI_E2E_WORKSPACE_SFBASE=1 (old
        # natives only) starts the installed client with SFBASE = the workspace and logs into the workspace's reports.
        workspace_sfbase = os.environ.get("DFI_E2E_WORKSPACE_SFBASE") == "1"
        port_root = str(dfi.REBUILD64) if workspace_sfbase else os.path.join(r["play"], "Client", "rebuild64")
        live = os.path.join(port_root, "reports", "test_unity", "live")
        os.makedirs(live, exist_ok=True)
        own_log = os.path.join(live, "launcher64_e2e_%s.log" % time.strftime("%Y%m%dT%H%M%S"))
        orig_env = X.env64
        extra = {"DF64_TEST_LOG_FILE": own_log}
        if workspace_sfbase:
            extra["SFBASE"] = str(dfi.CLIENT64)
        X.env64 = lambda *aa, **kw: dict(orig_env(*aa, **kw), **extra)
        events = []
        try:
            sess = X.make_session64(s, a, self.ACCOUNT, json.load(open(acc, encoding="utf-8"))[self.ACCOUNT]["password"], cid,
                                    lambda k, t: events.append((k, t)), r)
            sess.start()
        finally:
            X.env64 = orig_env
        os.remove(acc)
        java_pid = sess.proc.pid
        print("E2E started java pid %d (character %d)" % (java_pid, cid))
        mirror, logged_in, t0 = None, False, time.time()
        try:
            while time.time() - t0 < self.WINDOW_S and sess.running():
                kids = X.child_processes(java_pid, "DFMirror.exe")
                mirror = mirror or (kids[0] if kids else None)
                txt = _read(own_log)
                if "login refused" in txt:
                    break
                # in the world: the Unity player runs and the server's sensors answer (as in the owner's session logs)
                if "lobby: account 'df64dev2'" in txt and mirror and "Unity player started" in txt and "-> sensor (" in txt:
                    logged_in = True
                    time.sleep(10)
                    break
                time.sleep(2)
        finally:
            alive = sess.running()
            stopped = X.stop_own_mirrors(java_pid, r["play"])
            if sess.running():
                sess.proc.terminate()
            sess.thread.join(30)
            print("E2E stop: java alive at stop=%s, own mirror players stopped=%d, rc=%s" % (alive, stopped, sess.returncode))
        txt = _read(own_log)
        print("E2E client log %s (%d bytes); lines of interest:" % (own_log, len(txt)))
        for ln in txt.splitlines():
            if any(k in ln for k in ("lobby", "Frontend", "UnityMirror", "error", "Error", "world", "login", "Login", "Application: root", "asRun")):
                print("   ", ln[:220])
        print("E2E mirror player: %s" % (mirror,))
        self.assertIn("lobby: account 'df64dev2'", txt)
        self.assertNotIn("login refused", txt)
        self.assertTrue(logged_in, "the client did not reach the world within %d s" % self.WINDOW_S)
        self.assertIsNotNone(mirror, "the Unity mirror player did not start")
        self.assertTrue(mirror[1].lower().startswith(r["play"].lower()), "the mirror ran from the play folder")


def _read(p):
    try:
        with open(p, "r", encoding="utf-8", errors="replace") as f:
            return f.read()
    except OSError:
        return ""


def _any(txt, keys):
    return any(k in txt for k in keys)


def _running_clients():
    """'' or a description of running 64-bit game clients (java.exe running spenefett.SFMainClient, any DFMirror.exe)."""
    ps = ("Get-CimInstance Win32_Process | Where-Object { ($_.Name -eq 'java.exe' -and $_.CommandLine -like '*SFMainClient*') "
          "-or $_.Name -eq 'DFMirror.exe' } | ForEach-Object { \"$($_.Name) $($_.ProcessId)\" }")
    r = subprocess.run(["powershell", "-NoProfile", "-Command", ps], capture_output=True, text=True,
                       creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    return ", ".join(x.strip() for x in r.stdout.splitlines() if x.strip()) if r.returncode == 0 else "unknown (process list failed)"


def _mapping_exists(name):
    import ctypes
    k32 = ctypes.WinDLL("kernel32", use_last_error=True)
    k32.OpenFileMappingA.restype = ctypes.c_void_p
    h = k32.OpenFileMappingA(0x0004, False, name)
    if h:
        k32.CloseHandle(ctypes.c_void_p(h))
        return True
    return False


def load_tests(loader, tests, pattern):
    """E2E runs only when named (python test_client64.py E2E)."""
    suite = unittest.TestSuite()
    for cls in (ServerInfoTests, PackageTests, SyncTests, FastCheckTests, UiTests):
        suite.addTests(loader.loadTestsFromTestCase(cls))
    return suite


if __name__ == "__main__":
    unittest.main(verbosity=2)
