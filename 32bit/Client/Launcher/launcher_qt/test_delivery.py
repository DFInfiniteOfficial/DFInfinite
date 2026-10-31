r"""Tests for the DELIVERY system: signing, the data-only rule, the store + hard-linked play folders, sync, self-update.

  python -I 32bit\Client\Launcher\launcher_qt\test_delivery.py            (all)
  python -I ...\test_delivery.py MaliciousTests                                 (one class)

Never touches the live servers or the real library: everything runs on 127.0.0.1 ports 186xx (HTTPS twins on +400) with a
throwaway certificate and a TEST signing key (the built-in official public key is swapped for the test key while the tests
run; the real private key is never read). GateTests run the REAL web gate (ClanWebHost + ContentWeb, scratch javac build).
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
TMP = tempfile.mkdtemp(prefix="dfi_delivery_test_")
os.environ["DARKFALL_LAUNCHER_HOME"] = os.path.join(TMP, "home")
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
import launch_logic as L  # noqa: E402
import mock_server  # noqa: E402
import delivery as D  # noqa: E402
import dfi_content as DC  # noqa: E402
import dfi_packs as PK  # noqa: E402
import dfi_sign  # noqa: E402
import identity  # noqa: E402
import tlspin  # noqa: E402
import ed25519  # noqa: E402
import patchlib as PL  # noqa: E402

core = L.core
ROOT = str(dfi.ROOT)                            # the workspace (git repo)
GAME = str(dfi.GAME32)                          # the dev game folder: jre, Build
JDK = dfi.jdk8()                                # DFI_JDK8 or auto-detected; "" = GateTests skipped
NOWIN = getattr(subprocess, "CREATE_NO_WINDOW", 0)
OFF = mock_server.TLS_OFFSET
P_OFFICIAL, P_A, P_B, P_EVIL, P_NOPATCH = 18601, 18602, 18603, 18604, 18605
for _p in (P_OFFICIAL, P_A, P_B, P_EVIL, P_NOPATCH, 18680, 18681):
    assert _p not in (21000, 21080, 21443) and not 31000 <= _p < 32000

SEED = bytes(range(32))                         # TEST key only
TEST_PUB = ed25519.public_key(SEED).hex()
OTHER_SEED = bytes(range(1, 33))
SAVED_KEYS = list(DC.OFFICIAL_PUBLIC_KEYS)
TLS = FP = None
SERVERS = {}

CFG_T = ('<SFClientConfig>\r\n  <BrowserUrlBase>\r\n    <SFString Value="http://127.0.0.1:21080/"/>\r\n  </BrowserUrlBase>\r\n'
         '</SFClientConfig>\r\n').encode()
BASE_V1 = {
    "Build/All/test1048.jar": b"PK-official-jar" * 4000,
    "Build/All/Bin/sfmiddleware.dll": b"MZ-official-dll" * 3000,
    "Build/All/Bin/client.xml.template": b'<Client LogPath="@INSTALL_ROOT@\\data" Root="@INSTALL_ROOT@"/>',
    "jre/bin/java.exe": b"MZ-java" * 100,
    "override/DfUiTheme.class": b"\xca\xfe\xba\xbe official ui",
    "data/dev/dfdata/xml-files/client/chat/chatlogconfig.xml":
        b'<SFChat><spenefett.gamelogic.framework.object.chat.SFChatEntryConfigTextTemplate a="1"/></SFChat>',
    "data/dev/dfdata/xml-files/config/configuration_client_dfhost.xml.template": CFG_T,
    "data/dev/dfdata/texture/dds/rock.dds": os.urandom(300 * 1024),
    "data/dev/dfdata/audio/wind.wav": os.urandom(100 * 1024),
}


def setUpModule():
    global TLS, FP
    DC.OFFICIAL_PUBLIC_KEYS[:] = [TEST_PUB]
    sysd = os.path.join(TMP, "sys_default")                 # [1.1.1] a 'system folder' with DirectX 9
    os.makedirs(sysd, exist_ok=True)
    for x in L.RUNTIME_DLLS:
        open(os.path.join(sysd, x), "wb").close()
    L.system_dir_x86 = lambda: sysd
    cert, key, FP = mock_server.make_test_cert(os.path.join(TMP, "tls"))
    TLS = (cert, key)


def tearDownModule():
    DC.OFFICIAL_PUBLIC_KEYS[:] = SAVED_KEYS
    for s in SERVERS.values():
        try:
            s.shutdown()
        except Exception:  # noqa: BLE001
            pass
    shutil.rmtree(TMP, ignore_errors=True)


# ==================================================================================================== builders
def publish_base(pr, tree, version, seed=SEED):
    """A signed patch root: files/<rel>, manifest.json (format 1), manifest.sig.json."""
    files = {}
    for rel, data in tree.items():
        p = os.path.join(pr, "files", *rel.split("/"))
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "wb") as f:
            f.write(data)
        files[rel] = {"size": len(data), "sha256": hashlib.sha256(data).hexdigest()}
    m = {"format": 1, "version": version, "files": files, "file_count": len(files), "total_size": sum(len(d) for d in tree.values())}
    with open(os.path.join(pr, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(m, f, indent=1, sort_keys=True)
    if seed is not None:
        dfi_sign.sign_file(seed, os.path.join(pr, "manifest.json"), "base-manifest", version)
    elif os.path.exists(os.path.join(pr, "manifest.sig.json")):
        os.remove(os.path.join(pr, "manifest.sig.json"))
    return m


def publish_content(cr, tree, extra=None, version="c-test", manifest_extra=None, sign_seed=None, base_pr=None):
    """... [1.1.8] sign_seed: the SERVER's key signs content/manifest.json (manifest.sig.json, kind content-manifest);
    base_pr: the patch root whose manifest.json the signed manifest names as "base" (version + SHA-256)."""
    """A server overlay: files/<rel> + manifest.json; extra = raw manifest entries (also malicious ones)."""
    if os.path.isdir(cr):
        shutil.rmtree(cr)
    files = {}
    for rel, data in tree.items():
        p = os.path.join(cr, "files", *rel.split("/"))
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "wb") as f:
            f.write(data)
        files[rel] = {"size": len(data), "sha256": hashlib.sha256(data).hexdigest()}
    files.update(extra or {})
    os.makedirs(cr, exist_ok=True)
    with open(os.path.join(cr, "manifest.json"), "w", encoding="utf-8") as f:
        m = {"ok": True, "format": DC.CONTENT_FORMAT, "version": version, "base": None, "files": files}
        if base_pr:
            with open(os.path.join(base_pr, "manifest.json"), "rb") as g:
                raw = g.read()
            m["base"] = {"version": json.loads(raw.decode("utf-8"))["version"], "sha256": hashlib.sha256(raw).hexdigest()}
        m.update(manifest_extra or {})
        json.dump(m, f)
    if sign_seed is not None:
        dfi_sign.sign_file(sign_seed, os.path.join(cr, "manifest.json"), "content-manifest", version)


def server(name, port, patch_root=None, content_root=None):
    if name in SERVERS:
        SERVERS[name].shutdown()
    SERVERS[name] = mock_server.start_mock(port, patch_root=patch_root, tls=TLS, content_root=content_root, name=name)
    return SERVERS[name]


def addr(port):
    return L.parse_address("127.0.0.1:%d" % (port - 80), web_port_override=port, https_port_override=port + OFF, tls_pin=FP)


def settings(lib="lib", **kw):
    s = dict(core.DEFAULT_SETTINGS)
    s.update(library_dir=os.path.join(TMP, lib), official_url="https://127.0.0.1:%d/patch/" % (P_OFFICIAL + OFF), official_pin=FP)
    s.update(kw)
    return s


def store_objects(lib):
    out = []
    for dp, dn, fns in os.walk(os.path.join(lib, "store")):
        out += fns
    return out


# ==================================================================================================== signatures
class SignatureTests(unittest.TestCase):
    def test_rfc8032_vectors(self):
        for sk, pk, msg, sig in (
            ("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60",
             "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", "",
             "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"),
            ("4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb",
             "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c", "72",
             "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00")):
            sk, pk, msg, sig = bytes.fromhex(sk), bytes.fromhex(pk), bytes.fromhex(msg), bytes.fromhex(sig)
            self.assertEqual(ed25519.public_key(sk), pk)
            self.assertEqual(ed25519.sign(sk, msg), sig)
            self.assertTrue(ed25519.verify(pk, msg, sig))
            self.assertFalse(ed25519.verify(pk, msg + b"x", sig))
            self.assertFalse(ed25519.verify(pk, msg, sig[:-1] + bytes([sig[-1] ^ 1])))

    def test_cross_check_with_openssl(self):
        exe = shutil.which("openssl") or r"C:\Program Files\Git\usr\bin\openssl.exe"
        if not os.path.isfile(exe):
            self.skipTest("openssl not found")
        d = os.path.join(TMP, "ossl")
        os.makedirs(d, exist_ok=True)
        key, msg, sig = os.path.join(d, "k.pem"), os.path.join(d, "m.bin"), os.path.join(d, "s.bin")
        with open(msg, "wb") as f:
            f.write(b"dfi-sig-1\nkind=base-manifest\nversion=x\nsha256=00\n")
        run = lambda *a: subprocess.run([exe] + list(a), check=True, capture_output=True, creationflags=NOWIN)
        run("genpkey", "-algorithm", "ed25519", "-out", key)
        run("pkeyutl", "-sign", "-inkey", key, "-rawin", "-in", msg, "-out", sig)
        der = run("pkey", "-in", key, "-pubout", "-outform", "DER").stdout
        pub = der[-32:]
        with open(msg, "rb") as f, open(sig, "rb") as g:
            self.assertTrue(ed25519.verify(pub, f.read(), g.read()))          # OpenSSL signs, we verify
        # we sign, OpenSSL verifies
        pubpem = os.path.join(d, "pub.der")
        with open(pubpem, "wb") as f:
            f.write(bytes.fromhex("302a300506032b6570032100") + ed25519.public_key(SEED))
        with open(sig, "wb") as f, open(msg, "rb") as g:
            f.write(ed25519.sign(SEED, g.read()))
        r = subprocess.run([exe, "pkeyutl", "-verify", "-pubin", "-keyform", "DER", "-inkey", pubpem, "-rawin", "-in", msg, "-sigfile", sig],
                           capture_output=True, text=True, creationflags=NOWIN)
        self.assertIn("Signature Verified Successfully", r.stdout + r.stderr)

    def test_tamper_other_key_other_kind(self):
        data = b'{"version":"v1","files":{}}'
        sig = DC.make_signature(SEED, data, "base-manifest", "v1")
        self.assertEqual(DC.verify_signed(data, sig, "base-manifest"), "v1")
        for bad_data, bad_sig, kind, why in (
                (data.replace(b"v1", b"v2"), sig, "base-manifest", "does not match"),
                (data, dict(sig, version="v9"), "base-manifest", "not from the expected key"),
                (data, DC.make_signature(OTHER_SEED, data, "base-manifest", "v1"), "base-manifest", "not from the expected key"),
                (data, sig, "launcher", "not a launcher"),
                (data, {"format": "x"}, "base-manifest", "missing")):
            with self.assertRaises(DC.Refused) as cm:
                DC.verify_signed(bad_data, bad_sig, kind)
            self.assertIn(why, str(cm.exception))


# ==================================================================================================== rules
class RuleTests(unittest.TestCase):
    def test_overlay_paths(self):
        good = ["data/dev/dfdata/xml-files/server/quests/q1.xml", "data/dev/dfdata/texture/dds/gui/x.dds",
                "data/dev/dfdata/audio/a.wav", "data/dev/dfdata/mesh/m.sfm", "data/dev/dfdata/level/l.lvl"]
        for g in good:
            self.assertEqual(DC.overlay_problem(g), "", g)
        bad = {
            "data/dev/dfdata/classes/spenefett/Foo.class": "data folder",
            "Build/All/test1048.jar": "outside",
            "Build/All/Bin/evil.dll": "outside",
            "jre/bin/java.exe": "outside",
            "override/DfUiTheme.class": "outside",
            "data/dev/dfdata/texture/run.exe": "not an accepted",
            "data/dev/dfdata/texture/a.bat": "not an accepted", "data/dev/dfdata/texture/a.ps1": "not an accepted",
            "data/dev/dfdata/texture/a.py": "not an accepted", "data/dev/dfdata/texture/a.js": "not an accepted",
            "data/dev/dfdata/texture/a.jar": "not an accepted", "data/dev/dfdata/texture/a.class": "not an accepted",
            "data/dev/dfdata/texture/noext": "without an extension",
            "data/dev/dfdata/xml-files/config/configuration_client_dfhost.xml": "configuration",
            "data/dev/dfdata/xml-files/shaders/s.xml": "configuration and shader",
            "data/dev/dfdata/xml-files/../../../../evil.xml": "'..'",
            "/etc/passwd.xml": "absolute", "C:/Windows/x.xml": "absolute",
            "data/dev/dfdata/texture/a.dds:stream": "forbidden character",
            "data/dev/dfdata/texture\\a.dds": "forbidden character",
            "data/dev/dfdata/texture/CON.dds": "device", "data/dev/dfdata/texture/a.dds.": "ends with a dot",
            "data/dev/dfdata/texture//a.dds": "empty", "data/dev/dfdata/frag/x.frag": "data folder",
        }
        for b, why in bad.items():
            self.assertIn(why, DC.overlay_problem(b), b)

    def test_xml_guard(self):
        ok = [b'<a><b x="1"/></a>', b'<SFChat><spenefett.gamelogic.X/></SFChat>', b'<a class="groupbuttons_img"/>']
        for x in ok:
            self.assertEqual(DC.xml_problem(x), "", x)
        bad = [b'<!DOCTYPE a [<!ENTITY x SYSTEM "file:///c:/windows/win.ini">]><a>&x;</a>',
               b'<sorted-set><java.beans.EventHandler/></sorted-set>', b'<dynamic-proxy><interface>x</interface></dynamic-proxy>',
               b'<a class="java.lang.ProcessBuilder"/>', b'<a resolves-to="x"/>', b'<javax.imageio.ImageIO/>', b'<a><b></a>']
        for x in bad:
            self.assertTrue(DC.xml_problem(x), x)

    def test_manifest_checks(self):
        ent = {"size": 1, "sha256": "0" * 64}
        with self.assertRaises(DC.Refused):
            DC.check_overlay_manifest({"format": DC.CONTENT_FORMAT, "files": {"data/dev/dfdata/texture/A.dds": ent,
                                                                               "data/dev/dfdata/texture/a.dds": ent}})
        with self.assertRaises(DC.Refused):
            DC.check_overlay_manifest({"format": DC.CONTENT_FORMAT, "files": {"data/dev/dfdata/texture/a.dds": {"size": -1, "sha256": "0" * 64}}})
        with self.assertRaises(DC.Refused):
            DC.check_overlay_manifest({"format": "other", "files": {}})
        self.assertEqual(len(DC.check_overlay_manifest({"format": DC.CONTENT_FORMAT, "files": {"data/dev/dfdata/texture/a.dds": ent}})), 1)


# ==================================================================================================== store + sync
class SyncTests(unittest.TestCase):
    """Two servers on the same signed base, each with its own data; the official source holds the same base."""

    @classmethod
    def setUpClass(cls):
        cls.pr = os.path.join(TMP, "official_pr")
        publish_base(cls.pr, BASE_V1, "1048p-test.1")
        server("official", P_OFFICIAL, patch_root=cls.pr)
        cls.ca = os.path.join(TMP, "content_a")
        publish_content(cls.ca, {"data/dev/dfdata/xml-files/server/quests/a_quest.xml": b"<quest name='A'/>",
                                 "data/dev/dfdata/texture/dds/rock.dds": b"server A's own rock texture" * 100})
        cls.cb = os.path.join(TMP, "content_b")
        publish_content(cls.cb, {"data/dev/dfdata/xml-files/server/quests/b_quest.xml": b"<quest name='B'/>"})
        server("A", P_A, patch_root=cls.pr, content_root=cls.ca)
        server("B", P_B, patch_root=cls.pr, content_root=cls.cb)

    def test_1_first_run_installs_official_base(self):
        s = settings("lib1")
        v = D.install_official(s)
        self.assertEqual(v, "1048p-test.1")
        self.assertEqual(len(store_objects(s["library_dir"])), len(BASE_V1))

    def test_2_two_servers_share_the_base(self):
        s = settings("lib2")
        snaps = []
        ra = D.sync_server(s, addr(P_A), snaps.append)
        self.assertEqual(ra["base_version"], "1048p-test.1")
        self.assertEqual(ra["overlay_files"], 2)
        self.assertGreater(ra["downloaded"], 0)
        self.assertTrue(any(x["phase"] == "downloading" for x in snaps))
        rb = D.sync_server(s, addr(P_B))
        self.assertEqual(rb["downloaded"], 2)          # B's quest + the official rock.dds (A replaces it, so A never fetched it)
        lib = s["library_dir"]
        uniq = set(hashlib.sha256(d).hexdigest() for d in BASE_V1.values()) | {
            hashlib.sha256(b"<quest name='A'/>").hexdigest(), hashlib.sha256(b"<quest name='B'/>").hexdigest(),
            hashlib.sha256(b"server A's own rock texture" * 100).hexdigest()}
        self.assertEqual(sorted(store_objects(lib)), sorted(uniq))      # every file stored ONCE
        pa, pb = ra["play"], rb["play"]
        jar_a, jar_b = os.path.join(pa, "Build", "All", "test1048.jar"), os.path.join(pb, "Build", "All", "test1048.jar")
        self.assertTrue(os.path.samefile(jar_a, jar_b))                 # hard links to one store object
        self.assertGreaterEqual(os.stat(jar_a).st_nlink, 3)
        # A's texture overrides the base one, B keeps the official one
        with open(os.path.join(pa, "data", "dev", "dfdata", "texture", "dds", "rock.dds"), "rb") as f:
            self.assertTrue(f.read().startswith(b"server A's own"))
        with open(os.path.join(pb, "data", "dev", "dfdata", "texture", "dds", "rock.dds"), "rb") as f:
            self.assertEqual(f.read(), BASE_V1["data/dev/dfdata/texture/dds/rock.dds"])
        self.assertTrue(os.path.isfile(os.path.join(pa, "data", "dev", "dfdata", "xml-files", "server", "quests", "a_quest.xml")))
        self.assertFalse(os.path.exists(os.path.join(pb, "data", "dev", "dfdata", "xml-files", "server", "quests", "a_quest.xml")))
        # generated per-server files
        with open(os.path.join(pa, "Build", "All", "Bin", "client.xml"), encoding="utf-8") as f:
            self.assertIn(pa, f.read())
        with open(os.path.join(pb, *D.CLIENT_CFG.split("/")), encoding="utf-8") as f:
            self.assertIn('Value="http://127.0.0.1:%d/"' % P_B, f.read())
        self.assertFalse(os.path.samefile(os.path.join(pa, "Build", "All", "Bin", "client.xml"),
                                          os.path.join(pb, "Build", "All", "Bin", "client.xml")))
        # store objects are read-only (a client write cannot change every server's copy)
        self.assertFalse(os.access(jar_a, os.W_OK))
        # the play folder works as an install for launcher_core
        eff = D.play_settings(dict(s), pa)
        eff2, problem = L.launch_settings(eff, 0)
        self.assertEqual(problem, "")
        self.assertEqual(eff2["override_dir"], os.path.join(pa, "override"))
        cmd, cwd = core.command_from_settings(eff2)
        self.assertIn((pa + "/Build/All/test1048.jar").replace(os.sep, "/"), " ".join(cmd).replace(os.sep, "/"))
        self.assertIn((pa + "/override;").replace(os.sep, "/"), " ".join(cmd).replace(os.sep, "/"))
        # a second sync with nothing changed downloads and links nothing
        r2 = D.sync_server(s, addr(P_A))
        self.assertEqual((r2["downloaded"], r2["linked"], r2["copied"]), (0, 0, 0))

    def test_3_content_change_and_gc(self):
        s = settings("lib3")
        D.sync_server(s, addr(P_A))
        old = hashlib.sha256(b"server A's own rock texture" * 100).hexdigest()
        self.assertIn(old, store_objects(s["library_dir"]))
        publish_content(self.ca, {"data/dev/dfdata/xml-files/server/quests/a_quest.xml": b"<quest name='A2'/>"}, version="c-2")
        try:
            r = D.sync_server(s, addr(P_A))
            self.assertEqual(r["content_version"], "c-2")
            self.assertEqual(r["downloaded"], 2)                         # the new quest + the official rock.dds
            self.assertGreaterEqual(r["gc_files"], 2)                  # A's old texture + old quest: nobody needs them now
            objs = store_objects(s["library_dir"])
            self.assertNotIn(old, objs)
            with open(os.path.join(r["play"], "data", "dev", "dfdata", "texture", "dds", "rock.dds"), "rb") as f:
                self.assertEqual(f.read(), BASE_V1["data/dev/dfdata/texture/dds/rock.dds"])   # back to the official one
        finally:
            publish_content(self.ca, {"data/dev/dfdata/xml-files/server/quests/a_quest.xml": b"<quest name='A'/>",
                                      "data/dev/dfdata/texture/dds/rock.dds": b"server A's own rock texture" * 100})

    def test_4_copy_fallback_without_hard_links(self):
        s = settings("lib4")
        real = os.link

        def no_link(*a, **k):
            raise OSError(1, "hard links not supported here")
        os.link = no_link
        try:
            r = D.sync_server(s, addr(P_B))
        finally:
            os.link = real
        self.assertEqual(r["linked"], 0)
        self.assertGreater(r["copied"], 0)
        jar = os.path.join(r["play"], "Build", "All", "test1048.jar")
        with open(jar, "rb") as f:
            self.assertEqual(f.read(), BASE_V1["Build/All/test1048.jar"])
        self.assertEqual(os.stat(jar).st_nlink, 1)

    def test_5_server_without_patch_root_uses_official(self):
        cn = os.path.join(TMP, "content_np")
        publish_content(cn, {})
        server("nopatch", P_NOPATCH, patch_root=None, content_root=cn)
        r = D.sync_server(settings("lib5"), addr(P_NOPATCH))
        self.assertEqual(r["base_version"], "1048p-test.1")
        self.assertTrue(os.path.isfile(os.path.join(r["play"], "jre", "bin", "java.exe")))

    def test_6_damaged_play_folder_is_repaired(self):
        s = settings("lib6")
        r = D.sync_server(s, addr(P_B))
        jar = os.path.join(r["play"], "Build", "All", "test1048.jar")
        D.remove_file(jar)
        r2 = D.sync_server(s, addr(P_B))
        self.assertEqual(r2["linked"], 1)
        with open(jar, "rb") as f:
            self.assertEqual(f.read(), BASE_V1["Build/All/test1048.jar"])

    def test_7_player_settings_survive_sync_and_repair(self):
        """[settings 2026-10-23] files a player's client writes inside a play folder are never replaced or removed,
        not by a sync, not by a verify / repair, not when an older state.json listed them."""
        s = settings("lib7")
        r = D.sync_server(s, addr(P_B))
        play = r["play"]
        mine = {"dfadmin_prefs.txt": b"pin\tgm_list_players\n",
                "Build/All/Bin/gui_persistence.xml": b"<GuiPersistence><Bars Value='3'/></GuiPersistence>",
                "Build/All/Bin/input_persistence.xml.bak": b"<InputPersistence/>"}
        for rel, data in mine.items():
            with open(os.path.join(play, *rel.split("/")), "wb") as f:
                f.write(data)
        # an older sync's state.json that listed two of them (as if a bad base had shipped them)
        sp = os.path.join(os.path.dirname(play), "state.json")
        st = D.load_json(sp)
        st["files"]["Build/All/Bin/gui_persistence.xml"] = "0" * 64
        st["files"]["dfadmin_prefs.txt"] = "1" * 64
        D.save_json(sp, st)
        r2 = D.sync_server(s, addr(P_B), verify=True)
        self.assertEqual(r2["removed"], 0)
        for rel, data in mine.items():
            with open(os.path.join(play, *rel.split("/")), "rb") as f:
                self.assertEqual(f.read(), data, rel)
        self.assertTrue(PL.is_user_file("Build/All/Bin/gui_manager_persistence.xml"))
        self.assertFalse(PL.is_user_file("data/dev/dfdata/xml-files/client/skill/s_dwarven persistence.xml"))

    def test_8_install_folder_player_on_a_server_with_data(self):
        """[1.1.6 arena] The owner's dev tree / an old package (install folder): a REMOTE server that publishes data gets its
        own play folder (signed base + its data) with the install's New UI; local stacks and servers without data: as before."""
        self.assertTrue(D.server_has_content(addr(P_A)))
        self.assertFalse(D.server_has_content(addr(P_OFFICIAL)))     # the official gate: base only, no /content/
        dev = os.path.join(TMP, "devtree", "Game")                     # the dev tree: Game, Source\override_ui beside it
        dev_ui = os.path.join(TMP, "devtree", "Source", "override_ui")
        os.makedirs(dev_ui, exist_ok=True)
        with open(os.path.join(dev_ui, "DfUiArena.class"), "wb") as f:
            f.write(b"\xca\xfe\xba\xbe dev")
        s = settings("lib8", delivery_mode="install", install_dir=dev)
        remote = L.parse_address("203.0.113.5:22000")
        local = L.parse_address("127.0.0.1:21000")
        self.assertEqual(D.launch_mode(s, remote, probe=lambda a: True), "library")
        self.assertEqual(D.launch_mode(s, remote, probe=lambda a: False), "install")     # e.g. the main server: 0 files
        self.assertEqual(D.launch_mode(s, local, probe=lambda a: True), "install")       # the owner's local dev stack
        self.assertEqual(D.launch_mode(settings("lib8", delivery_mode="library"), remote, probe=lambda a: False), "library")
        for h in ("127.0.0.1", "localhost", "10.0.0.5", "192.168.1.20", "172.20.1.1"):
            self.assertTrue(D.is_local_host(h), h)
        for h in ("203.0.113.10", "play.example.org", "172.32.0.1"):
            self.assertFalse(D.is_local_host(h), h)
        # the play folder with the server's data, started with the dev tree's New UI
        r = D.sync_server(s, addr(P_A))
        play = r["play"]
        self.assertTrue(os.path.isfile(os.path.join(play, "data", "dev", "dfdata", "xml-files", "server", "quests", "a_quest.xml")))
        eff, problem = L.launch_settings(D.play_settings(s, play, dev), 0)
        self.assertEqual(problem, "")
        self.assertEqual(eff["override_dir"], dev_ui)
        cmd = " ".join(core.command_from_settings(eff)[0]).replace(os.sep, "/")
        self.assertIn((dev_ui + ";" + play + "/Build/All/test1048.jar").replace(os.sep, "/"), cmd)
        self.assertEqual(core.client_env(eff["install_dir"], base={})["SFBASE"], os.path.abspath(play))
        # library players keep the play folder's own (signed) New UI
        eff2, _ = L.launch_settings(D.play_settings(s, play), 0)
        self.assertEqual(eff2["override_dir"], os.path.join(play, "override"))

    def test_9_install_folder_client_config_follows_the_server(self):
        """[1.1.6] install-folder play: BrowserUrlBase (clan / journal pages) = the selected server, rewritten before each start"""
        dev = os.path.join(TMP, "devtree_cfg")
        p = os.path.join(dev, *D.CLIENT_CFG.split("/"))
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w", encoding="utf-8", newline="") as f:
            f.write('<X>\r\n  <BrowserUrlBase>\r\n    <SFString Value="http://127.0.0.1:21080/"/>\r\n  </BrowserUrlBase>\r\n</X>\r\n')
        self.assertEqual(D.render_install_client_cfg(dev, "203.0.113.10", 21080), p)
        with open(p, encoding="utf-8", newline="") as f:
            t = f.read()
        self.assertIn('Value="http://203.0.113.10:21080/"', t)
        self.assertIn("\r\n", t)                                     # line endings kept
        self.assertIsNone(D.render_install_client_cfg(dev, "203.0.113.10", 21080))   # unchanged: not rewritten
        D.render_install_client_cfg(dev, "127.0.0.1", 21080)        # back on the local stack: the local default again
        with open(p, encoding="utf-8") as f:
            self.assertIn('Value="http://127.0.0.1:21080/"', f.read())
        self.assertIsNone(D.render_install_client_cfg(os.path.join(TMP, "no_such_install"), "x", 1))


# ==================================================================================================== malicious servers
class MaliciousTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.pr = os.path.join(TMP, "official_pr")
        if not os.path.isfile(os.path.join(cls.pr, "manifest.json")):
            publish_base(cls.pr, BASE_V1, "1048p-test.1")
        server("official", P_OFFICIAL, patch_root=cls.pr)
        cls.ce = os.path.join(TMP, "content_evil")

    def evil(self, tree=None, extra=None, patch_root=None):
        publish_content(self.ce, tree or {}, extra)
        server("evil", P_EVIL, patch_root=patch_root or self.pr, content_root=self.ce)
        s = settings("lib_evil_%d" % int(time.time() * 1000))
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(s, addr(P_EVIL))
        play = os.path.join(s["library_dir"], "servers", D.server_id("127.0.0.1:%d" % (P_EVIL - 80)), "game")
        return cm.exception, play, s

    def test_code_from_a_server_is_accepted_now(self):
        """[1.1.8] no data-only rule any more: a server may ship code too (its own client build), still hash-checked."""
        tree = {"Build/All/Bin/SFClient.dll": b"MZ server build", "override/DfUiTheme.class": b"\xca\xfe server ui",
                "data/dev/dfdata/classes/spenefett/Mod.class": b"\xca\xfe mod", "data/dev/dfdata/texture/tool.exe": b"MZ"}
        publish_content(self.ce, tree)
        server("evil", P_EVIL, patch_root=self.pr, content_root=self.ce)
        r = D.sync_server(settings("lib_code_ok"), addr(P_EVIL))
        for rel, data in tree.items():
            with open(os.path.join(r["play"], *rel.split("/")), "rb") as f:
                self.assertEqual(f.read(), data, rel)

    def test_path_traversal_refused(self):
        ent = {"size": 4, "sha256": hashlib.sha256(b"evil").hexdigest()}
        for rel in ("data/dev/dfdata/xml-files/../../../../../evil.xml", "/evil.xml", "C:/evil.xml",
                    "data/dev/dfdata/texture/..\\..\\evil.dds", "data/dev/dfdata/texture/a.dds:ads"):
            ex, play, s = self.evil(extra={rel: ent})
            self.assertEqual(ex.kind, "refused", rel)
            self.assertFalse(os.path.exists(os.path.join(s["library_dir"], "evil.xml")))
            self.assertFalse(os.path.exists(os.path.join(TMP, "evil.xml")))

    def test_corrupted_file_rejected_by_hash(self):
        """[1.1.8] the SHA-256 check stays: a file whose bytes do not match the manifest never enters the store."""
        # the server lists one hash and sends other bytes
        rel = "data/dev/dfdata/texture/x.dds"
        publish_content(self.ce, {rel: b"evil"})
        mp = os.path.join(self.ce, "manifest.json")
        with open(mp, encoding="utf-8") as f:
            m = json.load(f)
        m["files"][rel]["sha256"] = hashlib.sha256(b"good").hexdigest()
        with open(mp, "w", encoding="utf-8") as f:
            json.dump(m, f)
        server("evil", P_EVIL, patch_root=self.pr, content_root=self.ce)
        s = settings("lib_evil_hash")
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(s, addr(P_EVIL))
        self.assertEqual(cm.exception.kind, "refused")
        self.assertIn("does not match its listed SHA-256", str(cm.exception))
        self.assertNotIn(hashlib.sha256(b"evil").hexdigest(), store_objects(s["library_dir"]))

    def test_corrupted_base_file_rejected_by_hash(self):
        """a base file whose bytes changed on the server after publishing never enters the store"""
        pr = os.path.join(TMP, "corrupt_pr")
        publish_base(pr, BASE_V1, "1048p-corrupt.1")
        with open(os.path.join(pr, "files", "Build", "All", "test1048.jar"), "wb") as f:
            f.write(b"PK-corrupted")
        publish_content(self.ce, {})
        server("evil", P_EVIL, patch_root=pr, content_root=self.ce)
        s = settings("lib_corrupt", official_url="https://127.0.0.1:%d/patch/" % (P_EVIL + OFF))
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(s, addr(P_EVIL))
        self.assertIn("does not match", str(cm.exception))
        self.assertNotIn(hashlib.sha256(b"PK-corrupted").hexdigest(), store_objects(s["library_dir"]))

    def test_junction_in_play_folder_refused(self):
        s = settings("lib_junction")
        publish_content(self.ce, {})
        server("evil", P_EVIL, patch_root=self.pr, content_root=self.ce)
        r = D.sync_server(s, addr(P_EVIL))
        outside = os.path.join(TMP, "outside_target")
        os.makedirs(outside, exist_ok=True)
        tex = os.path.join(r["play"], "data", "dev", "dfdata", "texture")
        shutil.rmtree(tex, onerror=lambda f, p, e: (D._writable(p), f(p)))
        subprocess.run(["cmd", "/c", "mklink", "/J", tex, outside], check=True, capture_output=True, creationflags=NOWIN)
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(s, addr(P_EVIL))
        self.assertIn("junction", str(cm.exception))
        self.assertEqual(os.listdir(outside), [])                       # nothing written through it


# ==================================================================================================== launcher self-update
class SelfUpdateTests(unittest.TestCase):
    def make_build(self, d, version):
        os.makedirs(os.path.join(d, "_internal"), exist_ok=True)
        with open(os.path.join(d, "DarkfallInfiniteLauncher.exe"), "wb") as f:
            f.write(b"MZ launcher " + version.encode())
        with open(os.path.join(d, "_internal", "python312.dll"), "wb") as f:
            f.write(os.urandom(5000))

    def test_update_download_verify_pick(self):
        pr = os.path.join(TMP, "official_pr")
        if not os.path.isfile(os.path.join(pr, "manifest.json")):
            publish_base(pr, BASE_V1, "1048p-test.1")
        server("official", P_OFFICIAL, patch_root=pr)
        build = os.path.join(TMP, "build_1_2_0")
        self.make_build(build, "1.2.0")
        dfi_sign.publish_launcher(build, pr, "1.2.0", SEED)
        s = settings("lib_upd")
        self.assertIsNone(D.check_launcher_update(s, "1.2.0"))          # not newer
        upd = D.check_launcher_update(s, "1.1.0")
        self.assertEqual(upd[0], "1.2.0")
        home = os.path.join(TMP, "pkg", "Launcher")
        os.makedirs(home, exist_ok=True)
        folder = D.download_launcher(s, upd, home)
        self.assertEqual(D.verify_launcher_folder(folder), "1.2.0")
        exe = D.pick_newer_launcher(home, "1.1.0")
        self.assertEqual(exe, os.path.join(home, "versions", "1.2.0", "DarkfallInfiniteLauncher.exe"))
        self.assertIsNone(D.pick_newer_launcher(home, "1.2.0"))
        self.assertEqual(D.launcher_home(os.path.join(home, "versions", "1.2.0")), home)
        self.assertEqual(D.launcher_home(os.path.join(home, "DarkfallInfiniteLauncher")), home)
        # a changed file in the downloaded folder -> never started
        with open(os.path.join(folder, "_internal", "python312.dll"), "ab") as f:
            f.write(b"trojan")
        self.assertIsNone(D.pick_newer_launcher(home, "1.1.0"))
        # a launcher manifest signed by another key -> refused
        dfi_sign.publish_launcher(build, pr, "1.3.0", OTHER_SEED)
        with self.assertRaises(D.SyncError) as cm:
            D.check_launcher_update(s, "1.1.0")
        self.assertIn("not from the expected key", str(cm.exception))
        dfi_sign.publish_launcher(build, pr, "1.2.0", SEED)


# ==================================================================================================== packs + keep-alive (1.1.1)
P_PACK, P_PACK2 = 18606, 18607


def publish_base_packed(pr, tree, version, target=64 * 1024, old_index=None, seed=SEED):
    """publish_base + packs of the small files (dfi_packs, like publish_patch.py), named by the signed manifest."""
    m = publish_base(pr, tree, version, seed)
    idx, _new = PK.build(m["files"], os.path.join(pr, "files"), os.path.join(pr, "packs"), old_index, target=target, log=lambda *_a: None)
    m["packs"] = PK.write_index(idx, os.path.join(pr, "packs"))
    with open(os.path.join(pr, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(m, f, indent=1, sort_keys=True)
    dfi_sign.sign_file(seed, os.path.join(pr, "manifest.json"), "base-manifest", version)
    return m, idx


def many_small(n=400, seed=7):
    import random
    rnd = random.Random(seed)
    tree = dict(BASE_V1)
    for i in range(n):
        tree["data/dev/dfdata/xml-files/client/gen/f%04d.xml" % i] = (b"<g n='%d'/>" % i) + bytes(rnd.getrandbits(8) for _ in range(rnd.randint(300, 3000)))
    return tree


def gets(srv, prefix):
    return [p for m, p in srv.state.requests if m == "GET" and p.startswith(prefix)]


def check_store(lib, m):
    """Every manifest file is in the store with the right bytes."""
    for rel, e in m["files"].items():
        p = os.path.join(lib, "store", e["sha256"][:2], e["sha256"])
        with open(p, "rb") as f:
            assert hashlib.sha256(f.read()).hexdigest() == e["sha256"], rel


class PackTests(unittest.TestCase):
    """Packs of small files + persistent pinned connections: a first install takes a handful of requests, not one per file."""

    @classmethod
    def setUpClass(cls):
        cls.tree = many_small()
        cls.pr = os.path.join(TMP, "pack_pr")
        cls.m, cls.idx = publish_base_packed(cls.pr, cls.tree, "1048p-pack.1")
        cls.srv = server("packs", P_PACK, patch_root=cls.pr)

    def setUp(self):
        st = self.srv.state
        st.requests[:] = []
        st.cut.clear()
        st.tamper.clear()
        st.busy.clear()
        st.connections = 0

    def big_pack(self):
        return max(self.idx["packs"], key=lambda p: len(p["members"]))

    def alone(self):
        """The files a first install fetches one by one: those in packs too small to be worth a request of their own."""
        planned = set(m[0] for _p, need in PK.plan(self.idx, {e["sha256"]: e["size"] for e in self.m["files"].values()})
                      for m in need)
        return sorted("/patch/files/" + r for r, e in self.m["files"].items() if e["sha256"] not in planned)

    def rels(self, pack, start=0):
        shas = set(x[0] for x in pack["offsets"][start:])
        return set("/patch/files/" + r for r, e in self.m["files"].items() if e["sha256"] in shas)

    def s(self, lib):
        return settings(lib, official_url="https://127.0.0.1:%d/patch/" % (P_PACK + OFF))

    def test_1_first_install_comes_in_packs_over_few_connections(self):
        self.assertGreaterEqual(self.m["packs"]["count"], 5)
        # the old fields are untouched; old launchers' checks accept the manifest (an addition only)
        with open(os.path.join(self.pr, "manifest.json"), "rb") as f:
            raw = f.read()
        self.assertEqual(len(DC.check_base_manifest(json.loads(raw.decode()))), len(self.tree))
        import patchlib
        self.assertEqual(len(patchlib.load_manifest_text(raw.decode())["files"]), len(self.tree))
        lib = os.path.join(TMP, "lib_pack1")
        t = time.time()
        D.install_official(self.s("lib_pack1"))
        check_store(lib, self.m)
        files = gets(self.srv, "/patch/files/")
        packs = gets(self.srv, "/patch/packs/")
        # only files of packs with fewer than PLAN_MIN_MEMBERS (here: the few 50-300 KB files) come alone
        self.assertEqual(sorted(files), self.alone())
        self.assertLess(len(files), 10)
        self.assertGreaterEqual(len(packs), 6)
        self.assertEqual(len([p for p in packs if "/index-" in p]), 1)
        # keep-alive: one TLS connection per worker (+ the manifest / signature requests), not one per file
        self.assertLessEqual(self.srv.state.connections, D.DOWNLOAD_WORKERS + 3)
        print("\n  packs: %d files in %d request(s) over %d connection(s), %.2f s" % (
            len(self.tree), len(self.srv.state.requests), self.srv.state.connections, time.time() - t))

    def test_2_tampered_pack_member_is_rejected(self):
        p = self.big_pack()
        sha, size, off = p["offsets"][3]
        self.srv.state.tamper["packs/%s.pack" % p["sha256"]] = off + size // 2
        lib = os.path.join(TMP, "lib_pack2")
        D.install_official(self.s("lib_pack2"))
        check_store(lib, self.m)                                  # nothing tampered entered the store ...
        rel = next(r for r, e in self.m["files"].items() if e["sha256"] == sha)
        files = gets(self.srv, "/patch/files/")
        self.assertIn("/patch/files/" + rel, files)               # ... the member came alone, from files/
        # members before the bad one stayed (they were good); the rest of that pack came file by file
        self.assertEqual(sorted(files), sorted(set(self.alone()) | self.rels(p, 3)))

    def test_3_tampered_index_means_no_packs(self):
        ipath = os.path.join(self.pr, *self.m["packs"]["index"].split("/"))
        with open(ipath, "rb") as f:
            good = f.read()
        try:
            with open(ipath, "wb") as f:
                f.write(good.replace(b'"format":1', b'"format":1 '))
            D.install_official(self.s("lib_pack3"))
            check_store(os.path.join(TMP, "lib_pack3"), self.m)
            self.assertEqual(len(gets(self.srv, "/patch/files/")), len(self.tree))
            self.assertEqual([p for p in gets(self.srv, "/patch/packs/") if p.endswith(".pack")], [])
            # file by file, still over persistent connections (one per worker), not one connection per file
            self.assertLessEqual(self.srv.state.connections, D.DOWNLOAD_WORKERS + 3)
        finally:
            with open(ipath, "wb") as f:
                f.write(good)

    def test_4_interrupted_pack_resumes(self):
        p = self.big_pack()
        path = "packs/%s.pack" % p["sha256"]
        self.srv.state.cut[path] = [p["size"] // 3, 2]           # the connection drops twice, a third of the way in
        lib = os.path.join(TMP, "lib_pack4")
        D.install_official(self.s("lib_pack4"))
        check_store(lib, self.m)
        self.assertEqual(sorted(gets(self.srv, "/patch/files/")), self.alone())   # resumed in the pack: no fallback
        reqs = gets(self.srv, "/patch/" + path)
        self.assertEqual(len(reqs), 3)

    def test_5_interrupted_install_resumes_after_restart(self):
        """A cancelled first install keeps what it stored; the next start downloads only the rest."""
        s = self.s("lib_pack5")
        cancel = threading.Event()
        seen = [0]

        def cb(snap):
            seen[0] = snap["files"]
            if snap["files"] >= 100:
                cancel.set()
        with self.assertRaises(D.SyncError):
            D.install_official(s, cb, cancel)
        have = len(store_objects(os.path.join(TMP, "lib_pack5")))
        self.assertGreater(have, 50)
        self.srv.state.requests[:] = []
        D.install_official(s)
        check_store(os.path.join(TMP, "lib_pack5"), self.m)
        self.assertLess(len(gets(self.srv, "/patch/files/")) + len(gets(self.srv, "/patch/packs/")), len(self.tree) - 50)
        self.srv.state.requests[:] = []
        D.install_official(s)                                      # third run: nothing left to do
        self.assertEqual(gets(self.srv, "/patch/files/") + gets(self.srv, "/patch/packs/"), [])

    def test_6_small_update_fetches_only_changed_files(self):
        pr = os.path.join(TMP, "pack_pr_upd")
        tree = dict(self.tree)
        m1, idx1 = publish_base_packed(pr, tree, "1048p-upd.1")
        srv = server("packs2", P_PACK2, patch_root=pr)
        s = settings("lib_pack6", official_url="https://127.0.0.1:%d/patch/" % (P_PACK2 + OFF))
        D.install_official(s)
        for i in (5, 77, 300):
            tree["data/dev/dfdata/xml-files/client/gen/f%04d.xml" % i] = b"<changed %d/>" % i
        m2, idx2 = publish_base_packed(pr, tree, "1048p-upd.2", old_index=idx1)
        kept = set(p["sha256"] for p in idx1["packs"]) & set(p["sha256"] for p in idx2["packs"])
        self.assertGreaterEqual(len(kept), len(idx1["packs"]) - 1)           # unchanged packs keep their names
        srv.state.requests[:] = []
        D.install_official(s)
        check_store(os.path.join(TMP, "lib_pack6"), m2)
        self.assertEqual(sorted(gets(srv, "/patch/files/")), sorted(
            "/patch/files/data/dev/dfdata/xml-files/client/gen/f%04d.xml" % i for i in (5, 77, 300)))
        self.assertEqual([p for p in gets(srv, "/patch/packs/") if p.endswith(".pack")], [])

    def test_7_keepalive_keeps_the_pin(self):
        off = D.official_source(self.s("lib_pack7"))
        for _ in range(30):
            off.get("manifest.sig.json")
        self.assertEqual((off.connections, self.srv.state.connections), (1, 1))
        off.close()
        n = len(self.srv.state.requests)
        bad = D.official_source(self.s("lib_pack7") | {"official_pin": "AB" * 32})
        with self.assertRaises(D.SyncError) as cm:
            bad.get("manifest.sig.json")
        self.assertEqual(cm.exception.kind, "refused")
        self.assertEqual(len(self.srv.state.requests), n)        # no request byte left with the wrong certificate
        # a connection the server closed while idle is replaced transparently
        off.get("manifest.sig.json")
        off._local.c.sock.close()
        self.assertIn(b"dfi-sig-1", off.get("manifest.sig.json"))
        off.close()

    def test_8_busy_gate_is_waited_for(self):
        self.srv.state.busy["manifest.sig.json"] = 2
        off = D.official_source(self.s("lib_pack8"))
        self.assertIn(b"dfi-sig-1", off.get("manifest.sig.json"))
        off.close()
        self.assertEqual(len([p for p in gets(self.srv, "/patch/manifest.sig.json")]), 3)

    def test_9_launcher_1_1_0_still_installs(self):
        """The delivery.py of launcher 1.1.0 (git) against the packed patch root: it ignores packs, downloads every file."""
        old = os.path.join(TMP, "old110")
        os.makedirs(old, exist_ok=True)
        # [2026-10-30] found by its commit message, not by hash: the 2026-10-29 history rewrite (personal data scrub) gave every
        # commit a new hash (the old 7198918 no longer exists). A copy without .git (dfi_export.ps1) cannot run this test.
        try:
            rev = subprocess.run(["git", "-C", ROOT, "log", "--format=%H", "--grep=^delivery: launcher installs + syncs per server",
                                  "--", "Source/launcher_qt/delivery.py"], capture_output=True, text=True, creationflags=NOWIN).stdout.split()
        except OSError:
            rev = []
        if not rev:
            self.skipTest("launcher 1.1.0's delivery.py is not in this repository's history (no git or no .git)")
        src = subprocess.run(["git", "-C", ROOT, "show", rev[-1] + ":Source/launcher_qt/delivery.py"], capture_output=True,
                             check=True, creationflags=NOWIN).stdout
        with open(os.path.join(old, "delivery_110.py"), "wb") as f:
            f.write(src)
        import importlib.util
        spec = importlib.util.spec_from_file_location("delivery_110", os.path.join(old, "delivery_110.py"))
        D0 = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(D0)
        D0.install_official(self.s("lib_pack9"))
        check_store(os.path.join(TMP, "lib_pack9"), self.m)
        self.assertEqual(len(gets(self.srv, "/patch/files/")), len(self.tree))
        self.assertEqual(gets(self.srv, "/patch/packs/"), [])


# ==================================================================================================== [1.1.7] delivery v2
P_V2_OFF, P_V2_LIST, P_V2_OLD, P_V2_INC = 18620, 18621, 18622, 18623
BASE_V2 = dict(BASE_V1, **{"data/dev/dfdata/texture/dds/rock.dds": os.urandom(300 * 1024)})   # the next release: a new rock


class DeliveryV2Tests(unittest.TestCase):
    """[1.1.7] version matching (the server's /api/status "client"), per-server base file lists, an older base from the
    official history (Source/notes/delivery_v2.md)."""

    @classmethod
    def setUpClass(cls):
        # the official source: current = v2, history keeps v1 (signed)
        cls.pr = os.path.join(TMP, "v2_official")
        old = os.path.join(TMP, "v2_old_pr")
        publish_base(old, BASE_V1, "1048p-v2.1")
        publish_base(cls.pr, BASE_V2, "1048p-v2.2")
        os.makedirs(os.path.join(cls.pr, "history"), exist_ok=True)
        for n in ("manifest.json", "manifest.sig.json"):
            shutil.copyfile(os.path.join(old, n), os.path.join(cls.pr, "history", n.replace("manifest", "manifest_1048p-v2.1")))
        with open(os.path.join(cls.pr, "manifest.json"), "rb") as f:
            cls.sha2 = hashlib.sha256(f.read()).hexdigest()
        server("v2off", P_V2_OFF, patch_root=cls.pr)
        # a server with its own base patch root (v2) and a file list that leaves out the rock + the wind
        cls.cl = os.path.join(TMP, "v2_content_list")
        publish_content(cls.cl, {"data/dev/dfdata/xml-files/server/quests/arena.xml": b"<quest name='arena'/>"},
                        manifest_extra={"base_files": {"format": 1, "mode": "exclude", "note": "test",
                                                       "paths": ["data/dev/dfdata/texture/dds/rock.dds", "data/dev/dfdata/audio/",
                                                                 "data/dev/dfdata/xml-files/client/chat/chatlogconfig.xml"]}})
        server("v2list", P_V2_LIST, patch_root=cls.pr, content_root=cls.cl)
        # a server WITHOUT a patch root that still runs the older release v1 (clientBase=)
        cn = os.path.join(TMP, "v2_content_old")
        publish_content(cn, {})
        server("v2old", P_V2_OLD, patch_root=None, content_root=cn)
        # include mode: only the audio folder of the listable data (code + xml-files always come)
        ci = os.path.join(TMP, "v2_content_inc")
        publish_content(ci, {}, manifest_extra={"base_files": {"mode": "include", "paths": ["data/dev/dfdata/audio/"]}})
        server("v2inc", P_V2_INC, patch_root=cls.pr, content_root=ci)

    def s(self, lib, **kw):
        return settings(lib, official_url="https://127.0.0.1:%d/patch/" % (P_V2_OFF + OFF), **kw)

    def test_1_requirement_and_compare(self):
        self.assertIsNone(D.requirement({"ok": True, "version": "1048p-x"}))          # an older server: no check
        self.assertIsNone(D.requirement(None))
        req = D.requirement({"client": {"protocol": 1048, "delivery": 2, "base": "1048p-v2.2", "base_sha256": self.sha2}})
        self.assertEqual(req, {"base": "1048p-v2.2", "base_sha256": self.sha2, "protocol": 1048, "delivery": 2})
        bad = D.requirement({"client": {"protocol": 2001, "base": "x", "base_sha256": "nothex"}})
        self.assertEqual(bad["base_sha256"], "")
        act, _h, msg = D.compare_client(self.s("v2lib1"), addr(P_V2_LIST), bad)
        self.assertEqual(act, "refuse")
        self.assertIn("protocol 2001", msg)
        s = self.s("v2lib1", delivery_mode="library")
        act, have, msg = D.compare_client(s, addr(P_V2_LIST), req)
        self.assertEqual(act, "sync")
        self.assertIn("This server needs client 1048p-v2.2, you have none yet - updating", msg)
        r = D.sync_server(s, addr(P_V2_LIST), req=req)
        self.assertEqual(r["base_sha"], self.sha2)
        self.assertEqual(D.compare_client(s, addr(P_V2_LIST), req)[0], "ok")
        # the next release on the server: the play folder still has v2.2 -> "updating" again
        req3 = dict(req, base="1048p-v2.3", base_sha256="ab" * 32)
        self.assertIn("you have 1048p-v2.2 - updating", D.compare_client(s, addr(P_V2_LIST), req3)[2])
        self.assertEqual(D.compare_client(s, addr(P_V2_LIST), None), ("ok", None, ""))

    def test_2_install_folder_players(self):
        """an old package on another base -> the server's play folder; the owner's dev tree -> played as it is (warning);
        a local stack -> never touched"""
        pkg = os.path.join(TMP, "v2_pkg")
        os.makedirs(os.path.join(pkg, "Build", "All"), exist_ok=True)
        with open(os.path.join(pkg, ".patch_state.json"), "w") as f:
            json.dump({"version": "1048p-v2.1"}, f)
        s = self.s("v2lib2", delivery_mode="install", install_dir=pkg)
        req = {"base": "1048p-v2.2", "base_sha256": "", "protocol": 1048, "delivery": 2}
        remote = L.parse_address("203.0.113.5:21000")
        orig = L.installed_version
        try:
            L.installed_version = lambda st: "1048p-v2.1"
            self.assertEqual(D.compare_client(s, remote, req)[0], "sync")
            self.assertEqual(D.launch_mode(s, remote, probe=lambda a: False, req=req), "library")
            self.assertEqual(D.launch_mode(s, remote, probe=lambda a: False, req=dict(req, base="1048p-v2.1")), "install")
            self.assertEqual(D.launch_mode(s, remote, probe=lambda a: False), "install")              # older server: as 1.1.6
            self.assertEqual(D.compare_client(s, L.parse_address("127.0.0.1:21000"), req)[0], "ok")
            dev = os.path.join(TMP, "v2_dev", "Game")
            os.makedirs(os.path.join(TMP, "v2_dev", "Source", "override_ui"), exist_ok=True)
            os.makedirs(os.path.join(dev, "Build", "All"), exist_ok=True)
            orig_dev = L.is_dev_tree
            L.is_dev_tree = lambda d: d == dev
            try:
                sd = dict(s, install_dir=dev)
                act, _h, msg = D.compare_client(sd, remote, req)
                self.assertEqual(act, "warn")
                self.assertIn("played as it is", msg)
                self.assertEqual(D.launch_mode(sd, remote, probe=lambda a: False, req=req), "install")
            finally:
                L.is_dev_tree = orig_dev
        finally:
            L.installed_version = orig

    def test_3_server_without_patch_root_on_an_older_release(self):
        """clientBase=1048p-v2.1 on a server without a patch root: the signed v2.1 manifest from the official history; the
        files that changed since are no longer on the official source -> a clear "wrong client" error, never a hang. A player
        who still has them in the store gets the old release."""
        req = {"base": "1048p-v2.1", "base_sha256": "", "protocol": 1048, "delivery": 2}
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(self.s("v2lib3"), addr(P_V2_OLD), req=req)
        self.assertEqual(cm.exception.kind, "mismatch")
        self.assertIn("needs client 1048p-v2.1", str(cm.exception))
        # the old rock is already in this player's store (he played v2.1 before): the old release assembles
        s = self.s("v2lib3b")
        lib = D.Library(s["library_dir"])
        lib.put_bytes(BASE_V1["data/dev/dfdata/texture/dds/rock.dds"])
        r = D.sync_server(s, addr(P_V2_OLD), req=req)
        self.assertEqual(r["base_version"], "1048p-v2.1")
        with open(os.path.join(r["play"], "data", "dev", "dfdata", "texture", "dds", "rock.dds"), "rb") as f:
            self.assertEqual(f.read(), BASE_V1["data/dev/dfdata/texture/dds/rock.dds"])
        # a version nobody published: refused with the clear message
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(self.s("v2lib3c"), addr(P_V2_OLD), req=dict(req, base="1048p-never"))
        self.assertEqual(cm.exception.kind, "mismatch")
        self.assertIn("does not offer it", str(cm.exception))
        # no requirement (an older server): the official current base, as before
        self.assertEqual(D.sync_server(self.s("v2lib3d"), addr(P_V2_OLD))["base_version"], "1048p-v2.2")

    def test_4_file_list_exclude(self):
        s = self.s("v2lib4")
        r = D.sync_server(s, addr(P_V2_LIST))
        play = r["play"]
        ex = lambda rel: os.path.isfile(os.path.join(play, *rel.split("/")))   # noqa: E731
        self.assertFalse(ex("data/dev/dfdata/texture/dds/rock.dds"))
        self.assertFalse(ex("data/dev/dfdata/audio/wind.wav"))
        self.assertTrue(ex("data/dev/dfdata/xml-files/client/chat/chatlogconfig.xml"))   # xml-files: always
        for rel in ("Build/All/test1048.jar", "jre/bin/java.exe", "override/DfUiTheme.class", D.CLIENT_CFG, D.CLIENT_XML,
                    "data/dev/dfdata/xml-files/server/quests/arena.xml"):
            self.assertTrue(ex(rel), rel)
        self.assertEqual(r["partial"], 2)
        self.assertEqual(D.partial_play_folder(play), D.server_id("127.0.0.1:%d" % (P_V2_LIST - 80)))
        self.assertNotIn(hashlib.sha256(BASE_V2["data/dev/dfdata/texture/dds/rock.dds"]).hexdigest(), store_objects(s["library_dir"]))
        # a crash at start from this folder -> the server is on the whole-base list: the next sync brings everything
        s2 = dict(s, full_files_servers=[D.partial_play_folder(play)])
        r2 = D.sync_server(s2, addr(P_V2_LIST))
        self.assertEqual(r2["partial"], 0)
        self.assertTrue(ex("data/dev/dfdata/texture/dds/rock.dds") and ex("data/dev/dfdata/audio/wind.wav"))
        self.assertEqual(D.partial_play_folder(play), "")
        # the global switch does the same; and back to the list: the left-out files leave the play folder again
        r3 = D.sync_server(self.s("v2lib4", full_game_files=True), addr(P_V2_LIST))
        self.assertEqual(r3["partial"], 0)
        r4 = D.sync_server(s, addr(P_V2_LIST))
        self.assertEqual((r4["partial"], r4["removed"]), (2, 2))
        self.assertFalse(ex("data/dev/dfdata/audio/wind.wav"))

    def test_5_file_list_include_and_bad_lists(self):
        r = D.sync_server(self.s("v2lib5"), addr(P_V2_INC))
        play = r["play"]
        ex = lambda rel: os.path.isfile(os.path.join(play, *rel.split("/")))   # noqa: E731
        self.assertTrue(ex("data/dev/dfdata/audio/wind.wav"))
        self.assertFalse(ex("data/dev/dfdata/texture/dds/rock.dds"))
        self.assertTrue(ex("Build/All/test1048.jar") and ex("data/dev/dfdata/xml-files/client/chat/chatlogconfig.xml"))
        # a list can only SELECT: anything odd = no list = the whole base
        for bad in ({"mode": "drop", "paths": []}, {"mode": "exclude", "paths": ["Build/All/test1048.jar"]},
                    {"mode": "exclude", "paths": ["data/dev/dfdata/../../jre/x"]}, {"mode": "exclude", "paths": "x"},
                    {"mode": "include", "paths": [1]}, None, []):
            self.assertIsNone(D.parse_base_files(bad), bad)
        lst = D.parse_base_files({"mode": "include", "paths": ["data/dev/dfdata/audio/"]})
        for rel in ("Build/All/test1048.jar", "override/x.class", D.CLIENT_CFG_T, "data/dev/dfdata/xml-files/a.xml",
                    "data/dev/dfdata/classes/a.class", "data/dfdata.sfai"):
            self.assertTrue(D.base_file_needed(lst, rel), rel)
        self.assertFalse(D.base_file_needed(lst, "data/dev/dfdata/mesh/terrain_a01.ter"))

    def test_6_first_run_install_skipped_for_a_server_with_a_file_list(self):
        def st(port, lib):
            return self.s(lib, server_address="127.0.0.1:%d" % (port - 80), web_port_override=port,
                          https_port_override=port + OFF, tls_pin=FP)
        self.assertTrue(D.first_run_installs(st(P_V2_OFF, "v2lib6")))           # the official server: the whole base
        self.assertTrue(D.first_run_installs(self.s("v2lib6", server_address="")))
        self.assertTrue(D.first_run_installs(st(18699, "v2lib6")))              # unreachable: as before
        s = st(P_V2_LIST, "v2lib6b")
        self.assertFalse(D.first_run_installs(s))                               # an arena with a file list: nothing up front
        self.assertEqual(D.first_run(s), {"skipped": True})
        self.assertEqual(store_objects(s["library_dir"]), [])

# ==================================================================================================== [1.1.8] server identity
P_ID, P_ID2 = 18630, 18631
SERVER_SEED_A = bytes(range(100, 132))
SERVER_SEED_B = bytes(range(140, 172))


class IdentityTests(unittest.TestCase):
    """Every server signs its own content manifest (which names its exact base); the launcher remembers the key the first
    time (silently), accepts updates signed by it, refuses a bad signature, and stops with an identity warning on a new key."""

    @classmethod
    def setUpClass(cls):
        cls.pr = os.path.join(TMP, "id_pr")
        publish_base(cls.pr, BASE_V1, "1048p-id.1", seed=None)          # the server's base carries NO signature of its own
        cls.ca = os.path.join(TMP, "id_content")

    def serve(self, tree, seed, version="c-1", port=P_ID):
        publish_content(self.ca, tree, version=version, sign_seed=seed, base_pr=self.pr)
        server("id%d" % port, port, patch_root=self.pr, content_root=self.ca)

    def key(self, port=P_ID):
        return identity.key_of("127.0.0.1", port - 80)

    def test_1_first_join_stores_the_key_and_signed_updates_pass(self):
        self.assertEqual(identity.get(self.key()), {})
        self.serve({"data/dev/dfdata/xml-files/server/quests/q.xml": b"<q n='1'/>"}, SERVER_SEED_A)
        s = settings("lib_id1")
        r = D.sync_server(s, addr(P_ID))                                 # first join: no dialog, nothing asked
        self.assertEqual(r["base_version"], "1048p-id.1")                 # the unsigned base, named by the signed manifest
        rec = identity.get(self.key())
        self.assertEqual(rec["sign"], ed25519.public_key(SERVER_SEED_A).hex())
        self.assertTrue(rec.get("cert"))                                  # the HTTPS certificate in the same record
        # an update signed by the same key: fluent
        self.serve({"data/dev/dfdata/xml-files/server/quests/q.xml": b"<q n='2'/>"}, SERVER_SEED_A, version="c-2")
        r2 = D.sync_server(s, addr(P_ID))
        self.assertEqual((r2["content_version"], r2["downloaded"]), ("c-2", 1))
        # code from a server is fine now (still hash-checked)
        self.serve({"override/DfUiTheme.class": b"\xca\xfe the server's own ui"}, SERVER_SEED_A, version="c-3")
        r3 = D.sync_server(s, addr(P_ID))
        with open(os.path.join(r3["play"], "override", "DfUiTheme.class"), "rb") as f:
            self.assertEqual(f.read(), b"\xca\xfe the server's own ui")

    def test_2_wrong_signature_and_corrupted_file_refused(self):
        self.serve({"data/dev/dfdata/texture/x.dds": b"good"}, SERVER_SEED_A, port=P_ID2)
        s = settings("lib_id2")
        D.sync_server(s, addr(P_ID2))
        # the manifest changed after signing (a file added by somebody else): refused
        mp = os.path.join(self.ca, "manifest.json")
        with open(mp, encoding="utf-8") as f:
            m = json.load(f)
        m["files"]["Build/All/test1048.jar"] = {"size": 6, "sha256": hashlib.sha256(b"trojan").hexdigest()}
        with open(mp, "w", encoding="utf-8") as f:
            json.dump(m, f)
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(s, addr(P_ID2))
        self.assertEqual(cm.exception.kind, "refused")
        self.assertIn("not signed by its key", str(cm.exception))
        # a correctly signed manifest, but the server sends other bytes for a file: refused by SHA-256
        self.serve({"data/dev/dfdata/texture/y.dds": b"listed"}, SERVER_SEED_A, version="c-9", port=P_ID2)
        with open(os.path.join(self.ca, "files", "data", "dev", "dfdata", "texture", "y.dds"), "wb") as f:
            f.write(b"other!")
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(s, addr(P_ID2))
        self.assertIn("does not match its listed SHA-256", str(cm.exception))
        # the base the signed manifest names is not what the patch root serves: never mixed
        self.serve({}, SERVER_SEED_A, version="c-10", port=P_ID2)
        other = os.path.join(TMP, "id_pr_other")
        publish_base(other, dict(BASE_V1, **{"jre/bin/java.exe": b"MZ-other"}), "1048p-id.other", seed=None)
        server("id%d" % P_ID2, P_ID2, patch_root=other, content_root=self.ca)
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(settings("lib_id2b"), addr(P_ID2))     # (a library that does not have the named base yet)
        self.assertIn("updating its game files", str(cm.exception))

    def test_3_key_change_warns_continue_stores_cancel_aborts(self):
        port = P_ID2 + 1
        self.serve({}, SERVER_SEED_A, port=port)
        s = settings("lib_id3")
        D.sync_server(s, addr(port))
        self.serve({}, SERVER_SEED_B, version="c-new", port=port)        # reinstalled / taken over: another key
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(s, addr(port))
        ex = cm.exception
        self.assertEqual(ex.kind, "identity")
        self.assertEqual(ex.identity.what, "signing key")
        self.assertEqual(ex.identity.new, ed25519.public_key(SERVER_SEED_B).hex())
        # Cancel = nothing stored: still refused
        with self.assertRaises(D.SyncError):
            D.sync_server(s, addr(port))
        # Continue = the new key is stored, the sync goes through
        identity.accept(self.key(port), sign=ex.identity.new)
        self.assertEqual(D.sync_server(s, addr(port))["content_version"], "c-new")
        # signed before, unsigned now: also an identity change
        publish_content(self.ca, {}, version="c-unsigned")
        server("id%d" % port, port, patch_root=self.pr, content_root=self.ca)
        with self.assertRaises(D.SyncError) as cm:
            D.sync_server(s, addr(port))
        self.assertEqual((cm.exception.kind, cm.exception.identity.what), ("identity", "unsigned"))

    def test_4_certificate_change_raises_the_identity_warning(self):
        k = identity.key_of("203.0.113.9", 21000)
        chk = identity.CertChecker(k)
        self.assertEqual(chk.check("203.0.113.9", 21443, b"cert-one"), tlspin.fingerprint(b"cert-one"))   # first use: kept
        self.assertEqual(identity.get(k)["cert"], tlspin.fingerprint(b"cert-one"))
        chk.check("203.0.113.9", 21443, b"cert-one")
        with self.assertRaises(identity.IdentityChanged) as cm:
            chk.check("203.0.113.9", 21443, b"cert-two")
        self.assertEqual(cm.exception.what, "certificate")
        identity.accept(k, cert=cm.exception.new)
        chk.check("203.0.113.9", 21443, b"cert-two")
        # an older launcher's trust is taken over silently (known_servers.json)
        k2 = identity.key_of("203.0.113.10", 21000)
        tlspin.Checker("", L.known_servers_file()).check("203.0.113.10", 21443, b"old-cert")
        identity.migrate(k2, "203.0.113.10", 21443)
        self.assertEqual(identity.get(k2)["cert"], tlspin.fingerprint(b"old-cert"))

    def test_5_older_gate_unsigned_content_still_needs_the_official_base_signature(self):
        port = P_ID2 + 2
        publish_content(self.ca, {})
        server("id%d" % port, port, patch_root=self.pr, content_root=self.ca)        # unsigned content + unsigned base
        try:
            r = D.sync_server(settings("lib_id5", official_url="https://127.0.0.1:18699/patch/"), addr(port))
        except D.SyncError as ex:
            r = None
            self.assertEqual(ex.kind, "offline")             # nothing signed to trust that base by
        self.assertIsNone(r)                                  # the server's own UNSIGNED base is never used without a signature


# ==================================================================================================== the real web gate
def scratch_build():
    javac = os.path.join(JDK, "bin", "javac.exe") if JDK else ""
    if not os.path.isfile(javac):
        raise unittest.SkipTest("JDK 8 not found")
    sh = str(dfi.DFHOST)
    out = os.path.join(TMP, "classes")
    os.makedirs(out, exist_ok=True)
    src = os.path.join(sh, "src", "dfhost", "webgate")
    r = subprocess.run([javac, "-nowarn", "-source", "1.6", "-target", "1.6", "-encoding", "UTF-8", "-bootclasspath",
                        os.path.join(GAME, "jre", "lib", "rt.jar") + ";" + os.path.join(GAME, "jre", "lib", "jsse.jar"),
                        "-cp", os.path.join(sh, "classes") + ";" + os.path.join(GAME, "Build", "All", "test1048.jar"), "-d", out]
                       + [os.path.join(src, f) for f in os.listdir(src) if f.endswith(".java")],
                       capture_output=True, text=True, creationflags=NOWIN)
    if r.returncode:
        raise AssertionError(r.stdout + r.stderr)
    return out


class GateTests(unittest.TestCase):
    """ClanWebHost with content= (the dev's folder) + patchRoot= (signed base): publish, refuse, RELOAD, then a launcher sync."""

    @classmethod
    def setUpClass(cls):
        cls.classes = scratch_build()
        d = cls.d = os.path.join(TMP, "gate")
        os.makedirs(os.path.join(d, "dbgate"), exist_ok=True)
        cls.pr = os.path.join(d, "patchroot")
        publish_base(cls.pr, BASE_V1, "1048p-gate.1")
        cls.content = os.path.join(d, "server_content")
        cls.put("data/dev/dfdata/xml-files/server/quests/gate_quest.xml", b"<quest name='gate'/>")
        cls.put("data/dev/dfdata/texture/dds/gate.dds", b"DDS gate texture")
        cls.put("data/dev/dfdata/classes/spenefett/Evil.class", b"\xca\xfe")            # refused by the gate
        cls.put("data/dev/dfdata/texture/run.exe", b"MZ")                              # refused
        cls.put("data/dev/dfdata/xml-files/client/evil.xml", b"<java.lang.Runtime/>")  # refused (XStream)
        cls.put("README.txt", b"notes")                                                 # ignored
        with open(os.path.join(d, "kspw.txt"), "w") as f:
            f.write("gatepass1\n")
        cls.ks = os.path.join(d, "gate.p12")
        subprocess.run([os.path.join(JDK, "bin", "keytool.exe"), "-genkeypair", "-alias", "gate", "-keyalg", "EC", "-keysize", "256",
                        "-storetype", "PKCS12", "-keystore", cls.ks, "-storepass", "gatepass1", "-keypass", "gatepass1",
                        "-dname", "CN=testgate", "-validity", "2"], check=True, capture_output=True, creationflags=NOWIN)
        with open(os.path.join(d, "accounts.properties"), "w") as f:
            f.write("nextAccountId=1\n")
        cls.log = os.path.join(d, "clanweb.log")
        cp = ";".join([cls.classes, os.path.join(str(dfi.DFHOST), "classes"), os.path.join(GAME, "Build", "All", "test1048.jar")])
        cls.proc = subprocess.Popen(
            [os.path.join(JDK, "bin", "java.exe"), "-cp", cp, "dfhost.webgate.ClanWebHost", "http=18680", "https=18681",
             "webgate=127.0.0.1:18699", "log=" + cls.log, "static=" + d, "xmlDump=", "accounts=" + os.path.join(d, "accounts.properties"),
             "dbgateDir=" + os.path.join(d, "dbgate"), "statusFile=" + os.path.join(d, "status.properties"),
             "news=" + os.path.join(d, "news.json"), "passwordFile=" + os.path.join(d, "kspw.txt"), "tlsKeystore=" + cls.ks,
             "tlsPasswordFile=" + os.path.join(d, "kspw.txt"), "patchRoot=" + cls.pr, "content=" + cls.content,
             "contentCache=" + os.path.join(d, "content_cache.tsv"), "maxSeconds=300"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, creationflags=NOWIN)
        import tlspin
        t = time.time()
        while time.time() - t < 30:
            try:
                cls.fp = tlspin.probe("127.0.0.1", 18681, 2)
                break
            except OSError:
                time.sleep(0.3)

    @classmethod
    def put(cls, rel, data):
        p = os.path.join(cls.content, *rel.split("/"))
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "wb") as f:
            f.write(data)

    @classmethod
    def tearDownClass(cls):
        cls.proc.kill()
        cls.proc.wait(10)

    def read_log(self):
        with open(self.log, encoding="utf-8", errors="replace") as f:
            return f.read()

    def wait_log(self, text, n=1, timeout=20):
        t = time.time()
        while time.time() - t < timeout:
            if self.read_log().count(text) >= n:
                return
            time.sleep(0.25)
        raise AssertionError("no %r in the gate log:\n%s" % (text, self.read_log()[-2500:]))

    def gate_addr(self):
        return L.parse_address("127.0.0.1:18000", web_port_override=18680, https_port_override=18681, tls_pin=self.fp)

    def manifest(self):
        src = D.server_source(self.gate_addr())
        return json.loads(src.get("content/manifest.json").decode())

    def test_publish_refuse_reload_and_sync(self):
        self.wait_log("content: start scan")
        log = self.read_log()
        self.assertIn("2 file(s) published (3 re-hashed, 3 refused)", log)     # (the refused XML was read once)
        self.assertIn("REFUSED data/dev/dfdata/classes/spenefett/Evil.class", log)
        self.assertIn("REFUSED data/dev/dfdata/texture/run.exe", log)
        self.assertIn("REFUSED data/dev/dfdata/xml-files/client/evil.xml: XML element <java.lang.Runtime>", log)
        m = self.manifest()
        self.assertEqual(sorted(m["files"]), ["data/dev/dfdata/texture/dds/gate.dds", "data/dev/dfdata/xml-files/server/quests/gate_quest.xml"])
        self.assertEqual(m["base"]["version"], "1048p-gate.1")
        with open(os.path.join(self.pr, "manifest.json"), "rb") as f:
            self.assertEqual(m["base"]["sha256"], hashlib.sha256(f.read()).hexdigest())
        # a refused file is not downloadable either; the signature is served
        src = D.server_source(self.gate_addr())
        self.assertIsNone(src.get("content/files/data/dev/dfdata/texture/run.exe", missing_ok=True))
        self.assertIsNone(src.get("content/files/../../secrets/x", missing_ok=True))
        self.assertIn(b"dfi-sig-1", src.get("patch/manifest.sig.json"))
        # the player syncs against the real gate (official source = this gate too)
        s = settings("lib_gate", official_url="https://127.0.0.1:18681/patch/", official_pin=self.fp)
        r = D.sync_server(s, self.gate_addr())
        self.assertEqual((r["base_version"], r["overlay_files"]), ("1048p-gate.1", 2))
        with open(os.path.join(r["play"], "data", "dev", "dfdata", "texture", "dds", "gate.dds"), "rb") as f:
            self.assertEqual(f.read(), b"DDS gate texture")
        # the dev changes one file and touches RELOAD: only that file is re-hashed, the next launch syncs it
        time.sleep(1.1)
        self.put("data/dev/dfdata/xml-files/server/quests/gate_quest.xml", b"<quest name='gate v2'/>")
        self.put("RELOAD", b"")
        self.wait_log("content: RELOAD scan")
        self.assertIn("2 file(s) published (1 re-hashed, 3 refused)", self.read_log().split("RELOAD scan")[-1])
        r2 = D.sync_server(s, self.gate_addr())
        self.assertEqual(r2["downloaded"], 1)
        self.assertNotEqual(r2["content_version"], r["content_version"])
        with open(os.path.join(r2["play"], "data", "dev", "dfdata", "xml-files", "server", "quests", "gate_quest.xml"), "rb") as f:
            self.assertEqual(f.read(), b"<quest name='gate v2'/>")


    def test_v2_client_requirement_and_base_file_list(self):
        """[delivery v2] /api/status names the base this gate runs (version + SHA-256 of its signed manifest); a
        server_content/BASE_FILES.json is published inside /content/manifest.json (and never as a content file), a bad one is
        ignored with a log line; a launcher sync then leaves the listed official files out of this server's play folder."""
        self.wait_log("content: start scan")
        st = D.server_source(self.gate_addr())
        status = json.loads(st.get("api/status").decode("utf-8"))
        with open(os.path.join(self.pr, "manifest.json"), "rb") as f:
            sha = hashlib.sha256(f.read()).hexdigest()
        self.assertEqual(status["client"], {"protocol": 1048, "delivery": 2, "base": "1048p-gate.1", "base_sha256": sha})
        req = D.requirement(status)
        self.assertEqual(req["base_sha256"], sha)
        with open(os.path.join(self.content, "BASE_FILES.json"), "w") as f:
            json.dump({"format": 1, "mode": "exclude", "note": "gate test", "paths": ["data/dev/dfdata/audio/"]}, f)
        time.sleep(1.1)
        n0 = self.read_log().count("content: RELOAD scan")
        self.put("RELOAD", b"x")
        self.wait_log("content: RELOAD scan", n=n0 + 1)
        m = self.manifest()
        self.assertEqual(m["base_files"], {"format": 1, "mode": "exclude", "note": "gate test", "paths": ["data/dev/dfdata/audio/"]})
        self.assertNotIn("BASE_FILES.json", m["files"])
        self.assertNotIn("REFUSED BASE_FILES.json", self.read_log())
        s = settings("lib_gate_v2", official_url="https://127.0.0.1:18681/patch/", official_pin=self.fp, delivery_mode="library")
        r = D.sync_server(s, self.gate_addr(), req=req)
        self.assertEqual(r["partial"], 1)
        # [1.1.8] the REAL gate signs its content manifest with its own key (Java Ed25519 -> verified by the Python verifier),
        # the manifest names the exact base, and the launcher remembered the gate's key on this first join
        src = D.server_source(self.gate_addr())
        data, sig = src.get("content/manifest.json"), json.loads(src.get("content/manifest.sig.json").decode("utf-8"))
        self.assertEqual(DC.verify_signed(data, sig, "content-manifest", keys=[sig["public"]]), json.loads(data.decode())["version"])
        self.assertEqual(json.loads(data.decode())["base"]["sha256"], sha)
        self.assertEqual(identity.get(identity.key_of("127.0.0.1", 18000))["sign"], sig["public"])
        self.assertTrue(os.path.isfile(os.path.join(self.d, "server_signing_key.json")))       # made on the first start
        self.assertFalse(os.path.exists(os.path.join(r["play"], "data", "dev", "dfdata", "audio", "wind.wav")))
        self.assertEqual(D.compare_client(s, self.gate_addr(), req)[0], "ok")
        # a list that names code: ignored (log), players get the whole base
        with open(os.path.join(self.content, "BASE_FILES.json"), "w") as f:
            json.dump({"mode": "exclude", "paths": ["Build/All/test1048.jar"]}, f)
        time.sleep(1.1)
        n0 = self.read_log().count("content: RELOAD scan")
        self.put("RELOAD", b"y")
        self.wait_log("content: RELOAD scan", n=n0 + 1)
        self.assertIn("BASE_FILES.json ignored", self.read_log())
        self.assertNotIn("base_files", self.manifest())
        os.remove(os.path.join(self.content, "BASE_FILES.json"))

    def test_packs_and_keepalive_on_the_real_gate(self):
        """[1.1.1] /patch/packs/ (only the two name shapes), Range on a pack, one keep-alive TLS connection for many files."""
        files = {r: {"size": len(d), "sha256": hashlib.sha256(d).hexdigest()} for r, d in BASE_V1.items()}
        idx, _n = PK.build(files, os.path.join(self.pr, "files"), os.path.join(self.pr, "packs"), target=128 * 1024,
                           log=lambda *_a: None)
        ent = PK.write_index(idx, os.path.join(self.pr, "packs"))
        src = D.server_source(self.gate_addr(), "patch/")
        self.assertIsNotNone(PK.parse_index(src.get(ent["index"]), ent))
        for bad in ("packs/" + "0" * 64 + ".pack", "packs/../manifest.json", "packs/x.pack", "packs/index-" + "a" * 64 + ".pack"):
            self.assertIsNone(src.get(bad, missing_ok=True), bad)
        p = max(idx["packs"], key=lambda q: len(q["members"]))
        sha, size, off = p["offsets"][-1]
        r, pos = src.open_range(PK.pack_path(p["sha256"]), off, off + size - 1)
        data = r.read()
        src.release(r)
        self.assertEqual((pos, hashlib.sha256(data).hexdigest()), (off, sha))
        for rel in sorted(BASE_V1) * 4:
            self.assertEqual(len(src.get("files/" + rel)), len(BASE_V1[rel]))
        self.assertEqual(src.connections, 1)                     # 37 requests, one TLS handshake
        # a download through packs from the real gate (thresholds lowered: this base is tiny)
        lib = D.Library(os.path.join(TMP, "lib_gate_packs"))
        wanted = {e["sha256"]: (e["size"], rel, [(src, "files/" + rel)], None) for rel, e in files.items()}
        saved = PK.PLAN_MIN_TOTAL, PK.PLAN_MIN_MEMBERS
        PK.PLAN_MIN_TOTAL, PK.PLAN_MIN_MEMBERS = 1, 1
        try:
            D.download_missing(lib, wanted, D.Progress(), None, packs=(idx, [src]))
        finally:
            PK.PLAN_MIN_TOTAL, PK.PLAN_MIN_MEMBERS = saved
        for e in files.values():
            self.assertTrue(lib.has(e["sha256"], e["size"]))
        log = self.read_log()
        self.assertNotIn("Exception", log)


# ==================================================================================================== the launcher window
APP = None
SHOTS = os.environ.get("DFI_TEST_SHOTS") or os.path.join(HERE, "screenshots")
P_UI, P_UI_EVIL, P_UI_NOUI, P_FRESH = 18611, 18612, 18613, 18614


def app():
    global APP
    if APP is None:
        import launcher_app as A
        A.EARLY_EXIT_S = 0      # [1.1.1] the fake client exits after ~2 s on purpose
        APP = A.make_app(["test"])
    return APP


def pump(sec=0.05):
    t = time.time()
    while True:
        app().processEvents()
        if time.time() - t >= sec:
            return
        time.sleep(0.01)


def wait_until(cond, timeout=30.0, msg=""):
    t = time.time()
    while time.time() - t < timeout:
        app().processEvents()
        if cond():
            pump(0.05)
            return
        time.sleep(0.02)
    raise AssertionError("timed out waiting: " + msg)


def shot(name, w, dialog=None):
    from PySide6.QtCore import QRectF
    from PySide6.QtGui import QColor, QPainter
    import launcher_app as A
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
    print("screenshot:", path)
    return path


class DeliveryUiTests(unittest.TestCase):
    """LOGIN in library mode: mandatory sync with progress -> character picker -> the game starts FROM THE PLAY FOLDER."""

    @classmethod
    def setUpClass(cls):
        app()
        cls.pr = os.path.join(TMP, "ui_pr")
        publish_base(cls.pr, dict(BASE_V1), "1048p-2026.10.22")
        server("official", P_OFFICIAL, patch_root=cls.pr)
        cls.cu = os.path.join(TMP, "content_ui")
        publish_content(cls.cu, {"data/dev/dfdata/xml-files/server/quests/ui_quest.xml": b"<quest name='Frost Isle'/>",
                                 "data/dev/dfdata/texture/dds/frost_isle.dds": os.urandom(1200 * 1024)},   # the server's own art
                        version="c-7f3a91d2")
        SERVERS["ui"] = mock_server.start_mock(P_UI, patch_root=cls.pr, tls=TLS, content_root=cls.cu, throttle_kbps=350,
                                               name="Agon Prime")
        ce = os.path.join(TMP, "content_ui_evil")
        publish_content(ce, {}, extra={"data/dev/dfdata/texture/../../../../rock.dds":     # [1.1.8] path outside the game folder
                                       {"size": 4, "sha256": hashlib.sha256(b"evil").hexdigest()}})
        SERVERS["ui_evil"] = mock_server.start_mock(P_UI_EVIL, patch_root=cls.pr, tls=TLS, content_root=ce, name="Totally Legit")
        d = cls.fake_dir = os.path.join(TMP, "fakejava")
        os.makedirs(d, exist_ok=True)
        cls.fake = os.path.join(d, "fake_java.bat")
        with open(cls.fake, "w") as f:
            f.write("@echo off\r\necho fake java %*\r\necho SFBASE=[%SFBASE%]\r\necho CWD=[%CD%]\r\nping -n 3 127.0.0.1 >nul\r\nexit /b 0\r\n")

    def window(self, port, lib, **kw):
        import launcher_app as A
        s = settings(lib, delivery_mode="library", server_address="127.0.0.1:%d" % (port - 80), web_port_override=port,
                     https_port_override=port + OFF, tls_pin=FP, java_path=self.fake, minimize_on_play=False,
                     log_dir=os.path.join(TMP, "uilogs_" + lib), install_dir=os.path.join(TMP, "no_install"),
                     master_url="none", browser_favourites=[{"key": "127.0.0.1:%d" % (port - 80), "address": "127.0.0.1:%d" % (port - 80),
                                                             "name": "Agon Prime", "fp": FP, "web_port": port, "https_port": port + OFF}])
        s.update(kw)
        tag = self.id().split(".")[-1][:10]
        self.blocks = []

        def factory():
            b = core.LobbyBlock(b"DFI_DLV_TEST_%s_%d" % (tag.encode(), os.getpid()), b"DFI_DLV_EV_%s_%d" % (tag.encode(), os.getpid()))
            self.blocks.append(b)
            return b
        w = A.LauncherWindow(s, block_factory=factory, autostart=False)
        w.show()
        w.refresh_status(news=True)
        self.addCleanup(lambda: (w.timer.stop(), w.hide(), w.deleteLater()))
        return w

    def test_1_play_syncs_then_signs_in_and_plays_from_the_play_folder(self):
        """[1.1.9] PLAY on the selected server: download exactly its client (progress, size, speed, time left, CANCEL), THEN
        sign in, pick the character and start - from that server's play folder, with the client token of exactly those files."""
        import launcher_app as A
        w = self.window(P_UI, "lib_ui")
        wait_until(lambda: w.pill.state == "online", msg="online")
        wait_until(lambda: w.login_box.isVisible(), msg="server selected")
        self.assertIn("PLAY downloads", w.version_lbl.text())
        self.assertFalse(w.btn_update.isVisible())                     # no UPDATE button any more
        shot("40_server_selected", w)
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: w.prog_title.text() == "Downloading" and w.sync_snap.get("bytes", 0) > 150000, msg="downloading")
        self.assertTrue(w.btn_cancel.isVisible())
        self.assertIn("/s", w.prog_detail.text())
        self.assertIsNone(w.dialog)                                     # no sign-in, no character before the client is there
        self.assertEqual(self.blocks, [])
        shot("41_downloading_client", w)
        wait_until(lambda: isinstance(w.dialog, A.CharacterPicker), timeout=60, msg="picker after the sync")
        shot("42_character_select", w, w.dialog)
        w.dialog.btn_play.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", timeout=60, msg="started after the sync")
        play = os.path.join(TMP, "lib_ui", "servers", D.server_id("127.0.0.1:%d" % (P_UI - 80)), "game")
        st = D.load_json(os.path.join(os.path.dirname(play), "state.json"))
        self.assertEqual(self.blocks[0].read(), core.build_lobby_block("127.0.0.1", P_UI - 80, 1, 50000, "dfi1:" + st["base_sha"][:16],
                                                                       "coronn", "password123"))
        shot("23_synced_and_playing", w)
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=30, msg="exited")
        with open(os.path.join(TMP, "uilogs_lib_ui", "client_stdout.log"), encoding="utf-8", errors="replace") as f:
            out = f.read()
        self.assertIn("SFBASE=[%s]" % play, out)                       # the game ran from the server's play folder
        self.assertIn(play.replace("\\", "/") + "/Build/All/test1048.jar", out.replace("\\", "/"))
        self.assertTrue(os.path.isfile(os.path.join(play, "data", "dev", "dfdata", "xml-files", "server", "quests", "ui_quest.xml")))
        # the next PLAY with nothing changed: the fast path, no download
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.CharacterPicker), timeout=30, msg="picker 2")
        self.assertIn("0 downloaded", w.prog_detail.text())
        w.dialog.btn_play.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", timeout=30, msg="started 2")
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=30, msg="exited 2")

    def test_1b_cancel_the_download(self):
        import launcher_app as A
        w = self.window(P_UI, "lib_ui_cancel")
        wait_until(lambda: w.login_box.isVisible(), msg="server selected")
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: w.prog_title.text() == "Downloading" and w.sync_snap.get("bytes", 0) > 50000, msg="downloading")
        w.btn_cancel.click()
        wait_until(lambda: w.sync_cancel is None, timeout=30, msg="cancelled")
        self.assertEqual(w.btn_login.text(), "PLAY")
        self.assertNotIsInstance(w.dialog, A.CharacterPicker)
        self.assertEqual(self.blocks, [])

    def test_2_refused_server_never_starts(self):
        import launcher_app as A
        w = self.window(P_UI_EVIL, "lib_ui_evil")
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()                                             # [1.1.9] the sync comes first: refused before any sign-in
        try:
            wait_until(lambda: isinstance(w.dialog, A._PlainMessage), timeout=30, msg="refused dialog")
        except AssertionError:
            raise AssertionError("no refused dialog; status: %s / %s / dialog %r" % (w.status.text(), w.prog_detail.text(), w.dialog))
        self.assertEqual(self.blocks, [])
        self.assertEqual(w.btn_login.text(), "PLAY")
        self.assertIn("rock.dds", " ".join(l.text() for l in w.dialog.findChildren(A.QLabel)))
        shot("24_server_refused", w, w.dialog)
        w.dialog.btn_primary.click()

    def _login_play(self, w):
        import launcher_app as A
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.CharacterPicker), timeout=30, msg="picker")
        w.dialog.btn_play.click()

    def test_4_deleted_new_ui_is_restored_before_start(self):
        # [1.1.2] the player deletes override\ in the play folder: the mandatory sync puts it back, the game starts WITH it
        s = settings("lib_ui_del", install_dir=os.path.join(TMP, "no_install"))
        a = L.parse_address("127.0.0.1:%d" % (P_UI - 80), web_port_override=P_UI, https_port_override=P_UI + OFF, tls_pin=FP)
        play = D.sync_server(s, a)["play"]
        ov = os.path.join(play, "override")
        for f in os.listdir(ov):
            os.chmod(os.path.join(ov, f), 0o666)
        shutil.rmtree(ov)
        w = self.window(P_UI, "lib_ui_del")
        self._login_play(w)
        wait_until(lambda: w.btn_login.text() == "PLAYING", timeout=60, msg="started")
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=30, msg="exited")
        self.assertTrue(os.path.isfile(os.path.join(ov, "DfUiTheme.class")))
        with open(os.path.join(TMP, "uilogs_lib_ui_del", "client_stdout.log"), encoding="utf-8", errors="replace") as f:
            out = f.read().replace("\\", "/")
        self.assertIn(ov.replace("\\", "/") + ";", out)                 # -cp <play>/override;<play>/Build/All/test1048.jar

    def test_5_base_without_new_ui_never_starts_classic(self):
        # [1.1.2] a (signed) base without override\: one repair sync, then "cannot start" - never the classic game
        import launcher_app as A
        pr = os.path.join(TMP, "noui_pr")
        publish_base(pr, {k: v for k, v in BASE_V1.items() if not k.startswith("override/")}, "1048p-2026.10.20")
        SERVERS["noui"] = mock_server.start_mock(P_UI_NOUI, patch_root=pr, tls=TLS, name="Old Base")
        w = self.window(P_UI_NOUI, "lib_ui_noui")
        syncs = []
        orig = w.run_sync
        w.run_sync = lambda *a, **k: (syncs.append(k.get("verify", False)), orig(*a, **k))[1]
        self._login_play(w)
        wait_until(lambda: w.dialog is not None and not isinstance(w.dialog, A.CharacterPicker), timeout=60, msg="cannot start")
        text = " ".join(l.text() for l in w.dialog.findChildren(A.QLabel))
        self.assertIn("New UI files are missing", text)
        self.assertEqual(syncs, [False, True])                          # the mandatory sync, then one repair (verify)
        self.assertEqual(self.blocks, [])                               # never started
        self.assertEqual(w.btn_login.text(), "PLAY")
        shot("30_new_ui_missing", w, w.dialog)
        w.dialog.btn_primary.click()

    def test_6_wrong_client_refused_before_login(self):
        """[1.1.7] a server that needs another game client: refused BEFORE LOGIN (no password sent), clear dialog."""
        import launcher_app as A
        st = SERVERS["ui"].state
        st.client = {"protocol": 2001, "delivery": 2, "base": "2001p-future"}
        self.addCleanup(lambda: setattr(st, "client", None))
        w = self.window(P_UI, "lib_ui_wrong")
        wait_until(lambda: w.pill.state == "online", msg="online")
        n_login = sum(1 for m, p in st.requests if p == "/api/account/login")
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.MessageDialog), timeout=20, msg="wrong client dialog")
        self.assertIn("different game client (protocol 2001)", w.status.text())
        self.assertEqual(sum(1 for m, p in st.requests if p == "/api/account/login"), n_login)   # the password never left
        self.assertEqual(self.blocks, [])
        self.assertTrue(w.btn_login.isEnabled())
        shot("31_wrong_client", w, w.dialog)

    def test_7_other_base_says_updating(self):
        """[1.1.7] the server announces its base: LOGIN -> "This server needs client X, you have Y - updating..." -> sync ->
        the game starts; the next LOGIN with the same base says nothing."""
        import launcher_app as A
        st = SERVERS["ui"].state
        st.client = {"protocol": 1048, "delivery": 2, "base": "1048p-2026.10.22"}
        self.addCleanup(lambda: setattr(st, "client", None))
        w = self.window(P_UI, "lib_ui_ver")
        wait_until(lambda: w.pill.state == "online", msg="online")
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: "needs client 1048p-2026.10.22, you have none yet - updating" in w.status.text(), timeout=20,
                   msg="updating message")
        shot("32_client_updating", w)
        wait_until(lambda: isinstance(w.dialog, A.CharacterPicker), timeout=60, msg="picker")
        w.dialog.btn_play.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", timeout=90, msg="started after the sync")
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=30, msg="exited")
        s0 = w.collect()
        self.assertEqual(D.compare_client(s0, w.address(), D.requirement({"client": st.client}))[0], "ok")

    def test_3_advanced_shows_library(self):
        w = self.window(P_UI, "lib_ui_adv")
        w.open_advanced()
        pump(0.4)
        self.assertEqual(w.drawer.delivery.value(), "library")
        self.assertIn("own game folder", w.drawer.delivery_hint.text())
        shot("25_advanced_library", w)
        w.drawer.delivery.set_value("install")
        w.close_advanced()
        self.assertEqual(D.mode(w.s), "install")

    def test_8_server_text_is_plain_and_launch_mode_is_off_the_gui_thread(self):
        """audit 3: L2-14 (server strings are never Qt rich text) and L2-17 (launch_mode, which may ask the server for its
        content list, runs in the worker thread - never on the GUI thread)."""
        import threading
        import launcher_app as A
        from PySide6.QtCore import Qt
        w = self.window(P_UI, "lib_ui_w5")
        wait_until(lambda: w.login_box.isVisible(), msg="server selected")
        # L2-14: the labels fed by server text are plain text; the account name is escaped in the one rich-text label
        for lab in (w.inline, w.prog_detail, w.status, w.news.motd):
            self.assertEqual(lab.textFormat(), Qt.PlainText)
        hostile = "<b>x</b><img src='file://evil/share/x.png'>"
        w.inline.setText(hostile)
        self.assertEqual(w.inline.text(), hostile)
        reg = A.CreateAccountDialog(w, w.worker, lambda: None, lambda *a: None)
        self.assertEqual(reg.banner.textFormat(), Qt.PlainText)
        self.assertEqual(reg.e_user.textFormat(), Qt.PlainText)
        picker = A.CharacterPicker(w, "<b>boss</b>", [{"id": 1, "name": "Coronn"}], lambda *a: None)
        texts = " ".join(l.text() for l in picker.findChildren(A.QLabel))
        self.assertIn("&lt;b&gt;boss&lt;/b&gt;", texts)
        self.assertNotIn("<b>boss</b>", texts)
        # L2-17
        seen = []
        real = D.launch_mode

        def spy(*a, **k):
            seen.append(threading.current_thread() is threading.main_thread())
            return real(*a, **k)
        D.launch_mode = spy
        self.addCleanup(lambda: setattr(D, "launch_mode", real))
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: bool(seen), msg="launch_mode called")
        self.assertEqual(seen, [False])
        wait_until(lambda: w.prog_title.text() == "Downloading", msg="sync started")
        w.btn_cancel.click()
        wait_until(lambda: w.sync_cancel is None, timeout=30, msg="cancelled")


class FreshPcTests(unittest.TestCase):
    """[1.1.2] A friend's PC with ONLY the launcher zip: FROZEN semantics, no owner tree (the dev Client\\Game hidden), empty
    %APPDATA% / %LOCALAPPDATA%, the exe in a fresh 'Downloads' folder. First run -> library mode + the official server; the
    official base installs (a mock official source, signed with the test key), the chosen server syncs, and LOGIN would start
    java with the New UI override from the play folder. (The real VPS run is in docs/DELIVERY.md "Launcher 1.1.2".)"""

    @classmethod
    def setUpClass(cls):
        app()
        cls.pr = os.path.join(TMP, "fresh_pr")
        cls.base = dict(BASE_V1)
        cls.base["data/dfdata.sfai"] = b"SFAI archive index" * 50
        publish_base(cls.pr, cls.base, "1048p-2026.10.22.3")
        SERVERS["fresh"] = mock_server.start_mock(P_FRESH, patch_root=cls.pr, tls=TLS, name="Fresh Official")

    def setUp(self):
        n = self._testMethodName[:6]
        self.home, self.local = os.path.join(TMP, "fresh_appdata_" + n), os.path.join(TMP, "fresh_localappdata_" + n)
        self.exe_dir = os.path.join(TMP, "Downloads_" + n, "DarkfallInfiniteLauncher")
        os.makedirs(self.exe_dir)
        self.saved = (L.FROZEN, core.DEFAULT_INSTALL, dict(core.DEFAULT_SETTINGS), L.exe_dir,
                      os.environ.get("DARKFALL_LAUNCHER_HOME"), os.environ.get("LOCALAPPDATA"))
        L.FROZEN = True
        core.DEFAULT_INSTALL = core.DEFAULT_SETTINGS["install_dir"] = os.path.join(TMP, "no_owner_tree")
        L.exe_dir = lambda: self.exe_dir
        os.environ["DARKFALL_LAUNCHER_HOME"], os.environ["LOCALAPPDATA"] = self.home, self.local

    def tearDown(self):
        L.FROZEN, core.DEFAULT_INSTALL, ds, L.exe_dir, h, la = self.saved
        core.DEFAULT_SETTINGS.clear()
        core.DEFAULT_SETTINGS.update(ds)
        for k, v in (("DARKFALL_LAUNCHER_HOME", h), ("LOCALAPPDATA", la)):
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v

    def first_start(self):
        """What main() does on the very first start, then the player picks the (mock) server from the browser."""
        self.assertFalse(os.path.exists(core.settings_path()))
        s = L.load_settings()
        self.assertTrue(L.first_run_defaults(s))
        # the real defaults: no install, the official VPS server with the built-in pin, library mode under %LOCALAPPDATA%
        # [1.1.9] no server preselected: the launcher opens on the server list
        self.assertEqual((s["install_dir"], s["server_address"], s["tls_pin"]), ("", "127.0.0.1", ""))
        self.assertEqual(D.mode(s), "library")
        self.assertEqual(D.library_dir(s), os.path.join(self.local, "DarkfallInfinite", "Library"))
        self.assertNotIn("ui_choice", s)
        # the mock stands in for the VPS (official source + game server; the test key signs its base)
        s.update(official_url="https://127.0.0.1:%d/patch/" % (P_FRESH + OFF), official_pin=FP,
                 server_address="127.0.0.1:%d" % (P_FRESH - 80), web_port_override=P_FRESH,
                 https_port_override=P_FRESH + OFF, tls_pin=FP, java_path="", minimize_on_play=False)
        L.save_settings(s)
        return s

    def test_1_dry_launch_installs_syncs_and_has_new_ui(self):
        import launcher_app as A
        self.first_start()
        out = os.path.join(TMP, "fresh_launch.txt")
        self.assertEqual(A.dry_launch(out, sync=True), 0)
        with open(out, encoding="utf-8") as f:
            rep = f.read()
        lib = os.path.join(self.local, "DarkfallInfinite", "Library")
        play = os.path.join(lib, "servers", D.server_id("127.0.0.1:%d" % (P_FRESH - 80)), "game")
        self.assertIn("frozen=True mode=library", rep)
        self.assertIn("installed official base 1048p-2026.10.22.3", rep)
        self.assertIn("override=%s\n" % os.path.join(play, "override"), rep)
        cmd = [l for l in rep.splitlines() if l.startswith("command=")][0].replace("\\", "/")
        p = play.replace("\\", "/")
        self.assertIn("-cp %s/override;%s/Build/All/test1048.jar spenefett.SFMainClient" % (p, p), cmd)
        self.assertTrue(cmd.startswith("command=%s/jre/bin/java.exe" % p))
        self.assertIn("problems=[]", rep)
        self.assertIn("directx_missing=[]", rep)
        for rel in ("data/dfdata.sfai", "Build/All/Bin/client.xml", "jre/bin/java.exe", "override/DfUiTheme.class"):
            self.assertTrue(os.path.isfile(os.path.join(play, *rel.split("/"))), rel)
        with open(os.path.join(play, "Build", "All", "Bin", "client.xml"), encoding="utf-8") as f:
            self.assertIn(play, f.read())
        with open(os.path.join(play, *D.CLIENT_CFG.split("/")), encoding="utf-8") as f:
            self.assertIn('Value="http://127.0.0.1:%d/"' % P_FRESH, f.read())
        self.assertTrue(os.path.isfile(os.path.join(lib, "official.json")))
        self.assertEqual(os.listdir(self.exe_dir), [])                  # nothing written next to the exe

    def test_3_old_settings_and_partial_library_from_1_1_0(self):
        # the friend's real PC: settings.json of 1.1.0 / an older player package (ui_choice classic, install_dir = his old
        # extracted full package, a stale certificate pin, the old official pin) and a library that stalled half way
        import launcher_app as A
        old_pkg = os.path.join(TMP, "lee_Downloads", "DarkfallInfinite-full", "DarkfallInfinite")
        for rel in ("Build/All/test1048.jar", "Build/All/Bin/client.xml.template", "override/Old.class"):
            p = os.path.join(old_pkg, *rel.split("/"))
            os.makedirs(os.path.dirname(p), exist_ok=True)
            with open(p, "wb") as f:
                f.write(b"old")
        with open(os.path.join(old_pkg, "player_defaults.json"), "w") as f:
            json.dump({"server_host": "203.0.113.10", "server_port": 21000, "tls_pin": "AB" * 32}, f)
        os.makedirs(self.home)
        # [2026-10-30] the official address is not in the source any more (build_exe.bat bakes DFI_VPS_HOST into the exe; a
        # source checkout has none), so the pin migration had nothing to migrate to: this test builds one in for its run, the
        # documentation address 203.0.113.10 standing in for the VPS (tearDown restores DEFAULT_SETTINGS)
        off_url = "https://203.0.113.10:21443/patch/"
        core.DEFAULT_SETTINGS["official_url"] = off_url
        with open(core.settings_path(), "w", encoding="utf-8") as f:
            json.dump({"install_dir": old_pkg, "ui_choice": "classic", "ui_choice_explicit": True, "delivery_mode": "install",
                       "server_address": "203.0.113.10", "tls_pin": "AB" * 32, "server_pins": {"203.0.113.10:21000": "AB" * 32},
                       "official_url": off_url, "official_pin": "CD" * 32, "account": "lee", "remember_account": True,
                       "patch_url_override": "https://203.0.113.10:21443/patch/"}, f)
        # half of the base already in the store (verified objects of the stalled run) + a stale .part
        lib_root = os.path.join(self.local, "DarkfallInfinite", "Library")
        lib = D.Library(lib_root)
        kept = {}
        for i, (rel, data) in enumerate(sorted(self.base.items())):
            if i % 2 == 0:
                sha = lib.put_bytes(data)
                kept[sha] = os.stat(lib.obj(sha)).st_mtime_ns
        with open(os.path.join(lib.tmp, "deadbeef.123.part"), "wb") as f:
            f.write(b"half a file")
        self.assertFalse(os.path.exists(os.path.join(lib_root, "official.json")))
        # first start of 1.1.2
        s = L.load_settings()
        self.assertTrue(L.first_run_defaults(s))
        L.save_settings(s)
        pin = L.tlspin.normalize(D.OFFICIAL_PIN)
        self.assertEqual((s["install_dir"], s["delivery_mode"], s["server_address"], s["tls_pin"], s["official_pin"],
                          s["patch_url_override"]), ("", "auto", "203.0.113.10", pin, pin, ""))
        self.assertEqual(s["server_pins"]["203.0.113.10:21000"], pin)
        self.assertEqual(D.mode(s), "library")
        self.assertNotIn("ui_choice", L.load_settings())
        self.assertEqual(L.load_settings()["account"], "lee")                 # the rest of the settings survive
        self.assertEqual(L.address_from_settings(s).manifest_url, "https://203.0.113.10:21443/patch/manifest.json")
        # the install itself (the mock stands in for the VPS): the half library is reused, the rest comes, New UI on -cp
        s.update(official_url="https://127.0.0.1:%d/patch/" % (P_FRESH + OFF), official_pin=FP,
                 server_address="127.0.0.1:%d" % (P_FRESH - 80), web_port_override=P_FRESH,
                 https_port_override=P_FRESH + OFF, tls_pin=FP)
        L.save_settings(s)
        out = os.path.join(TMP, "fresh_launch_old.txt")
        self.assertEqual(A.dry_launch(out, sync=True), 0)
        with open(out, encoding="utf-8") as f:
            rep = f.read()
        self.assertIn("installed official base", rep)
        self.assertIn("override=%s" % os.path.join(lib_root, "servers"), rep)
        self.assertNotIn(old_pkg, rep)
        for sha, mt in kept.items():                                          # reused, not downloaded again
            self.assertEqual(os.stat(lib.obj(sha)).st_mtime_ns, mt)
        self.assertEqual(os.listdir(lib.tmp), [])                             # the stale .part is gone

    def test_2_window_first_run_installs_then_login_plays_with_new_ui(self):
        import launcher_app as A
        s = self.first_start()
        fake = os.path.join(TMP, "fresh_java.bat")
        with open(fake, "w") as f:
            f.write("@echo off\r\necho fake java %*\r\nping -n 2 127.0.0.1 >nul\r\nexit /b 0\r\n")
        s["java_path"] = fake
        s["log_dir"] = os.path.join(TMP, "fresh_logs")
        blocks = []

        def factory():
            b = core.LobbyBlock(b"DFI_FRESH_TEST_%d" % os.getpid(), b"DFI_FRESH_EV_%d" % os.getpid())
            blocks.append(b)
            return b
        s["master_url"] = "none"
        w = A.LauncherWindow(s, block_factory=factory)       # autostart: [1.1.9] nothing is downloaded before PLAY
        w.show()
        self.addCleanup(lambda: (w.timer.stop(), w.browser.timer.stop(), w.hide(), w.deleteLater()))
        pump(1.0)
        self.assertIsNone(w.sync_cancel)
        self.assertFalse(os.path.isdir(os.path.join(self.local, "DarkfallInfinite", "Library", "store")) and
                         os.listdir(os.path.join(self.local, "DarkfallInfinite", "Library", "store")))
        w.f_user.setText("coronn")
        w.f_pw.setText("password123")
        w.btn_login.click()
        wait_until(lambda: isinstance(w.dialog, A.CharacterPicker), timeout=60, msg="picker after the download")
        w.dialog.btn_play.click()
        wait_until(lambda: w.btn_login.text() == "PLAYING", timeout=60, msg="started")
        wait_until(lambda: w.btn_login.text() == "PLAY", timeout=30, msg="exited")
        play = os.path.join(self.local, "DarkfallInfinite", "Library", "servers",
                            D.server_id("127.0.0.1:%d" % (P_FRESH - 80)), "game")
        self.assertEqual(len(blocks), 1)
        with open(os.path.join(TMP, "fresh_logs", "client_stdout.log"), encoding="utf-8", errors="replace") as f:
            out = f.read().replace("\\", "/")
        self.assertIn(play.replace("\\", "/") + "/override;", out)


P_LEE = 18615


def fake_launcher_build(d, version, signed_manifest=True):
    """A launcher folder like download_launcher leaves it: exe + _internal + .dfi_launcher.json (unsigned is fine here)."""
    os.makedirs(os.path.join(d, "_internal"), exist_ok=True)
    files = {}
    for rel, data in (("DarkfallInfiniteLauncher.exe", b"MZ launcher " + version.encode()),
                      ("_internal/python312.dll", b"MZ python " * 100)):
        with open(os.path.join(d, *rel.split("/")), "wb") as f:
            f.write(data)
        files[rel] = {"size": len(data), "sha256": hashlib.sha256(data).hexdigest()}
    if signed_manifest:
        with open(os.path.join(d, ".dfi_launcher.json"), "w", encoding="utf-8") as f:
            json.dump({"version": version, "exe": "DarkfallInfiniteLauncher.exe", "files": files}, f)
        with open(os.path.join(d, ".dfi_launcher.sig.json"), "w", encoding="utf-8") as f:
            json.dump({"sig": "test"}, f)
    return sorted(os.listdir(d))


def write_tree(root, rels):
    for rel in rels:
        p = os.path.join(root, *rel.split("/"))
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "wb") as f:
            f.write(b"x" * 10)


class LeeSelfUpdatedLauncherTests(unittest.TestCase):
    """[1.1.5] Lee 2026-10-23: the launcher-only zip extracted to Downloads\\DarkfallInfiniteLauncher-1.1.1\\, self-updated to
    versions\\1.1.4\\ beside it, the game in the library. UPDATE ran the OLD install-folder patcher (delivery_mode "install" with
    no install folder -> --target "" = the working directory = versions\\1.1.4\\) and wrote the whole game there; the next start
    took versions\\1.1.4 as the install ("missing Build/All/Bin/client.xml"). Now: UPDATE = library sync + repair, the patcher
    never targets the launcher's folders, a half-written versions\\<v>\\ is dropped and its game files removed."""

    @classmethod
    def setUpClass(cls):
        app()
        cls.pr = os.path.join(TMP, "lee_pr")
        publish_base(cls.pr, dict(BASE_V1), "1048p-2026.10.23.9")
        SERVERS["lee"] = mock_server.start_mock(P_LEE, patch_root=cls.pr, tls=TLS, name="Lee Official")

    def setUp(self):
        n = self._testMethodName[:6]
        self.local = os.path.join(TMP, "lee_localappdata_" + n)
        self.home = os.path.join(TMP, "lee_" + n, "Downloads", "DarkfallInfiniteLauncher-1.1.1")
        self.top = os.path.join(self.home, "DarkfallInfiniteLauncher")           # the zip's exe (the player's shortcut)
        self.v114 = os.path.join(self.home, "versions", "1.1.4")
        fake_launcher_build(self.top, "1.1.1", signed_manifest=False)
        fake_launcher_build(os.path.join(self.home, "versions", "1.1.3"), "1.1.3")
        self.launcher_files = fake_launcher_build(self.v114, "1.1.4")
        self.saved = (L.FROZEN, core.DEFAULT_INSTALL, dict(core.DEFAULT_SETTINGS), L.exe_dir,
                      os.environ.get("DARKFALL_LAUNCHER_HOME"), os.environ.get("LOCALAPPDATA"))
        L.FROZEN = True
        core.DEFAULT_INSTALL = core.DEFAULT_SETTINGS["install_dir"] = os.path.join(TMP, "no_owner_tree")
        L.exe_dir = lambda: self.v114                                           # 1.1.4 runs from versions\1.1.4
        os.environ["DARKFALL_LAUNCHER_HOME"] = os.path.join(TMP, "lee_appdata_" + n)
        os.environ["LOCALAPPDATA"] = self.local

    def tearDown(self):
        L.FROZEN, core.DEFAULT_INSTALL, ds, L.exe_dir, h, la = self.saved
        core.DEFAULT_SETTINGS.clear()
        core.DEFAULT_SETTINGS.update(ds)
        for k, v in (("DARKFALL_LAUNCHER_HOME", h), ("LOCALAPPDATA", la)):
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v

    def lee_settings(self, **kw):
        s = L.load_settings()
        s.update(official_url="https://127.0.0.1:%d/patch/" % (P_LEE + OFF), official_pin=FP,
                 server_address="127.0.0.1:%d" % (P_LEE - 80), web_port_override=P_LEE, https_port_override=P_LEE + OFF,
                 tls_pin=FP, java_path="", minimize_on_play=False, account="Wee", remember_account=True)
        s.update(kw)
        return s

    def test_1_update_runs_library_sync_not_the_patcher(self):
        import launcher_app as A
        # what 16:32:45 left in settings.json: "Install folder" chosen, no install folder; the library already synced
        s = self.lee_settings(install_dir="", delivery_mode="install")
        D.install_official(s)
        D.sync_server(s, L.address_from_settings(s))
        L.save_settings(s)
        s = L.load_settings()
        self.assertTrue(L.first_run_defaults(s))                   # the next start repairs the stuck choice
        self.assertEqual((s["install_dir"], s["delivery_mode"]), ("", "auto"))
        self.assertEqual(D.mode(s), "library")
        # even with "Install folder" picked again in Advanced, a launcher without a real install is a library player
        w = A.LauncherWindow(s, autostart=False)
        w.show()
        self.addCleanup(lambda: (w.hide(), w.deleteLater()))
        w.drawer.delivery.set_value("install")
        self.assertEqual(D.mode(w.collect()), "library")
        w.btn_update.click()
        self.assertIsNone(w.patch)                                 # never the install-folder patcher
        self.assertIsNotNone(w.sync_cancel)                        # the library sync + repair
        wait_until(lambda: w.sync_cancel is None, timeout=60, msg="sync finished")
        self.assertIsNone(w.patch)
        self.assertIn("up to date", w.status.text())
        self.assertNotIn("Updating from", w.status.text())
        self.assertEqual(sorted(os.listdir(self.v114)), self.launcher_files)     # nothing written next to the exe
        # the patcher itself refuses an empty target and the launcher's own folders
        a = L.address_from_settings(s)
        for bad in ("", self.v114, os.path.join(self.v114, "game"), self.top, os.path.join(self.home, "versions", "1.1.3")):
            with self.assertRaises(ValueError, msg=bad):
                L.patch_argv_for(dict(s, install_dir=bad), a)

    def test_2_half_written_versions_folder_recovered(self):
        # 16:34: the patcher had written part of the game into versions\1.1.4 and settings pointed there
        game = ("Build/All/test1048.jar", "Build/All/Bin/client.xml.template", "jre/bin/java.exe", "override/DfUiTheme.class",
                "data/dev/dfdata/texture/dds/rock.dds", ".patch_state.json", ".patch_backup/x/index.json",
                "data/dev/dfdata/audio/wind.wav.patchtmp")
        write_tree(self.v114, game)
        write_tree(os.path.join(self.v114, "_internal"), ("data/launcher_own.txt",))   # a launcher file named like a game root
        L.save_settings(self.lee_settings(install_dir=self.v114, delivery_mode="auto"))
        self.assertTrue(L.is_install(self.v114))
        self.assertTrue(L.launcher_owned(self.v114))
        self.assertIsNone(L.find_install_near(self.v114))           # (was: versions\1.1.4 itself)
        s = L.load_settings()
        self.assertTrue(L.first_run_defaults(s))
        self.assertEqual(s["install_dir"], "")
        self.assertEqual(D.mode(s), "library")
        with self.assertRaises(ValueError):
            L.patch_argv_for(dict(s, install_dir=self.v114), L.address_from_settings(s))
        # the start-up tidy removes the game files from versions\1.1.4 (only the game's roots; the launcher stays intact)
        write_tree(self.home, ("Build/All/test1048.jar", "notes/keep.txt"))     # outside versions\: never touched
        write_tree(self.top, ("data/keep.txt",))
        out =D.tidy_launcher_home(self.v114, "1.1.4")
        self.assertEqual(sorted(os.path.basename(p) for p in out["game_files"]),
                         sorted(["Build", "data", "jre", "override", ".patch_state.json", ".patch_backup"]))
        self.assertEqual(sorted(os.listdir(self.v114)), self.launcher_files)
        self.assertTrue(os.path.isfile(os.path.join(self.v114, "_internal", "data", "launcher_own.txt")))
        self.assertTrue(os.path.isfile(os.path.join(self.v114, "DarkfallInfiniteLauncher.exe")))
        self.assertTrue(os.path.isfile(os.path.join(self.home, "Build", "All", "test1048.jar")))
        self.assertTrue(os.path.isfile(os.path.join(self.home, "notes", "keep.txt")))
        self.assertTrue(os.path.isfile(os.path.join(self.top, "data", "keep.txt")))
        self.assertEqual(out["versions"], [])                       # 1.1.3 = the one previous version, kept as fallback

    def test_3_old_full_package_and_owner_tree_unchanged(self):
        # an old full player package: exe in <root>\Launcher\DarkfallInfiniteLauncher, also after a self-update
        pkg = os.path.join(TMP, "lee_pkg", "DarkfallInfinite")
        write_tree(pkg, ("Build/All/test1048.jar", "Build/All/Bin/client.xml.template"))
        for ed in (os.path.join(pkg, "Launcher", "DarkfallInfiniteLauncher"), os.path.join(pkg, "Launcher", "versions", "1.1.5")):
            L.exe_dir = lambda ed=ed: ed
            self.assertEqual(L.find_install_near(ed), pkg)
            s = dict(core.DEFAULT_SETTINGS, install_dir="", delivery_mode="auto")
            L.first_run_defaults(s)
            self.assertEqual(s["install_dir"], pkg)
            self.assertEqual(D.mode(s), "install")
            self.assertEqual(L.patch_target_problem(s), "")
        # the owner's dev tree, not frozen: install mode, the patcher may run (also into a fresh folder, as before)
        L.FROZEN = False
        write_tree(os.path.join(TMP, "lee_owner_tree"), ("Game/Build/All/test1048.jar", "Source/override_ui/DfUiTheme.class"))
        owner = os.path.join(TMP, "lee_owner_tree", "Game")
        s = dict(core.DEFAULT_SETTINGS, install_dir=owner, delivery_mode="auto")
        self.assertEqual(D.mode(s), "install")
        self.assertEqual(L.patch_target_problem(s), "")
        self.assertEqual(L.patch_target_problem(dict(s, install_dir=os.path.join(TMP, "fresh_target"))), "")


class LauncherVersionsTidyTests(unittest.TestCase):
    """[1.1.5] Older launchers in <home>\\versions\\ are deleted once a newer one runs from there (one previous kept)."""

    def test_prune_older_versions(self):
        home = os.path.join(TMP, "tidy_home")
        vdir = os.path.join(home, "versions")
        for v in ("1.1.2", "1.1.3", "1.1.4", "1.1.5", "1.1.6", "1.1.0"):
            fake_launcher_build(os.path.join(vdir, v), v)
        for v in ("1.1.4.part", "1.1.7.part", "1.1.1.del"):
            os.makedirs(os.path.join(vdir, v, "_internal"))
        top = os.path.join(home, "DarkfallInfiniteLauncher")
        fake_launcher_build(top, "1.1.1", signed_manifest=False)
        with open(os.path.join(vdir, "readme.txt"), "w") as f:
            f.write("not a folder")
        # not running from versions\ (the top-level launcher, or an unrelated folder): nothing happens
        self.assertEqual(D.prune_launcher_versions(home, top, "1.1.5"), [])
        self.assertEqual(D.prune_launcher_versions(home, os.path.join(vdir, "1.1.4"), "1.1.5"), [])
        # 1.1.2 still running (a file of it held open): skipped now, removed at a later start
        held = open(os.path.join(vdir, "1.1.2", "_internal", "python312.dll"), "rb")
        try:
            removed = D.prune_launcher_versions(home, os.path.join(vdir, "1.1.5"), "1.1.5")
        finally:
            held.close()
        expect = {"1.1.0", "1.1.3", "1.1.4.part", "1.1.1.del"}
        if os.name != "nt":
            expect.add("1.1.2")
        self.assertEqual(set(removed), expect)
        left = sorted(os.listdir(vdir))
        self.assertIn("1.1.5", left)                     # the running one
        self.assertIn("1.1.4", left)                     # the one previous, a fallback for the top-level launcher
        self.assertIn("1.1.6", left)                     # newer: never touched
        self.assertIn("1.1.7.part", left)                # a download of a newer one (maybe in progress)
        self.assertIn("readme.txt", left)
        self.assertTrue(os.path.isfile(os.path.join(top, "DarkfallInfiniteLauncher.exe")))
        if os.name == "nt":
            self.assertIn("1.1.2", left)
            self.assertEqual(D.prune_launcher_versions(home, os.path.join(vdir, "1.1.5"), "1.1.5"), ["1.1.2"])
        self.assertEqual(sorted(os.listdir(vdir)), ["1.1.4", "1.1.5", "1.1.6", "1.1.7.part", "readme.txt"])



# ==================================================================================================== audit-3 W5-E corner cases
P_W5, P_W5_OFF = 18640, 18641


class W5ECornerCaseTests(unittest.TestCase):
    """audit 3 / W5-E: L2-09 .. L2-12, L2-15, L2-16 (Qt widgets and the GUI-thread rule: DeliveryUiTests.test_8; the Popen
    handle: launcher_gui/test_launcher.py; the patchers: Source/tools/test_w5a_patchers.sh)."""

    @classmethod
    def setUpClass(cls):
        cls.pr = os.path.join(TMP, "w5_pr")
        publish_base(cls.pr, dict(BASE_V1), "1048p-w5.1")
        server("w5off", P_W5_OFF, patch_root=cls.pr)
        cls.cw = os.path.join(TMP, "w5_content")
        publish_content(cls.cw, {}, version="c-0")
        server("w5", P_W5, patch_root=cls.pr, content_root=cls.cw)

    def s(self, lib):
        return settings(lib, official_url="https://127.0.0.1:%d/patch/" % (P_W5_OFF + OFF), official_pin=FP)

    # ---- L2-09
    def test_l2_09_manifest_version_is_never_a_path(self):
        good = {"format": 1, "version": "2026.10.20-1", "files": {"a.txt": {"size": 1, "sha256": "0" * 64}}}
        m = PL.load_manifest_text(json.dumps(good))
        self.assertEqual((m["file_count"], m["total_size"]), (1, 1))          # improvement 3: defaults instead of KeyError
        for bad in ("..\\..\\x", "C:\\Users\\Public\\x", "../../AppData/Startup", "a/b", "..", ".", "", "x" * 81, "a b", 5, None):
            with self.assertRaises(ValueError, msg=repr(bad)):
                PL.load_manifest_text(json.dumps(dict(good, version=bad)))
        import patch_client as PC
        tgt = os.path.join(TMP, "w5_target")
        os.makedirs(tgt, exist_ok=True)
        with self.assertRaises(ValueError):
            PC.Backup(tgt, "..\\..\\x", None, True)
        with self.assertRaises(ValueError):
            PC.Backup(tgt, "C:\\Users\\Public\\x", None, True)
        b = PC.Backup(tgt, "2026.10.20-1", None, True)
        self.assertEqual(os.path.dirname(b.dir), os.path.abspath(os.path.join(tgt, PC.BACKUP_DIR)))
        # improvement 4: a colon anywhere in a path (NTFS alternate data stream) is refused
        for bad in ("data/a.txt:evil", "data/x:y/b", "C:/x"):
            with self.assertRaises(ValueError, msg=bad):
                PL.safe_relpath(bad)
        self.assertEqual(PL.safe_relpath("data/a b/c.txt"), "data/a b/c.txt")

    # ---- L2-10
    def test_l2_10_case_only_rename_keeps_the_file(self):
        publish_content(self.cw, {"data/dev/dfdata/xml-files/server/Quests/Foo.xml": b"<q/>" * 10}, version="c-1")
        s = self.s("lib_w5_case")
        r = D.sync_server(s, addr(P_W5))
        d = os.path.join(r["play"], "data", "dev", "dfdata", "xml-files", "server", "Quests")
        self.assertEqual(os.listdir(d), ["Foo.xml"])
        publish_content(self.cw, {"data/dev/dfdata/xml-files/server/Quests/foo.xml": b"<q2/>" * 10}, version="c-2")
        r = D.sync_server(s, addr(P_W5))
        self.assertEqual(os.listdir(d), ["foo.xml"])                          # the file is there, under the new spelling
        with open(os.path.join(d, "foo.xml"), "rb") as f:
            self.assertEqual(f.read(), b"<q2/>" * 10)
        # base and overlay that differ only by case: ONE file, the server's spelling and data win
        publish_content(self.cw, {"Build/All/TEST1048.JAR": b"server jar"}, version="c-3")
        r = D.sync_server(s, addr(P_W5))
        names = [n for n in os.listdir(os.path.join(r["play"], "Build", "All")) if n.lower() == "test1048.jar"]
        self.assertEqual(names, ["TEST1048.JAR"])
        with open(os.path.join(r["play"], "Build", "All", "TEST1048.JAR"), "rb") as f:
            self.assertEqual(f.read(), b"server jar")
        # an official manifest listing a/x and A/x is refused
        m = {"version": "v", "files": {"a/x.txt": {"size": 1, "sha256": "1" * 64}, "A/X.txt": {"size": 1, "sha256": "2" * 64}}}
        with self.assertRaises(DC.Refused):
            DC.check_base_manifest(m)

    # ---- L2-11
    def test_l2_11_play_path_in_client_xml(self):
        import xml.etree.ElementTree as ET
        tpl = "<C a='-Djava.class.path=@INSTALL_ROOT@' b='@INSTALL_ROOT@\\data\\x.log'/>"
        plain = r"C:\Users\Bob\AppData\Local\DarkfallInfinite\Library\game"
        self.assertEqual(D.xml_path(plain), plain)
        nasty = "C:\\Users\\no_such_o'Brien & <co> \"q\"\\Lib\\game"
        root = ET.fromstring(D.render_client_xml(tpl, nasty))                 # still well-formed XML ...
        self.assertEqual(root.get("a"), "-Djava.class.path=" + nasty)         # ... and decodes to the exact path
        # a folder that exists: the 8.3 short path (clean) or the escaped path, never a malformed file
        d = os.path.join(TMP, "o'b & c")
        os.makedirs(d, exist_ok=True)
        root = ET.fromstring(D.render_client_xml(tpl, d))
        got = root.get("b")[:-len("\\data\\x.log")]
        self.assertTrue(os.path.samefile(got, d), got)

    # ---- L2-12
    def test_l2_12_repair_hashes_store_objects_and_old_object_is_protected(self):
        s = self.s("lib_w5_repair")
        publish_content(self.cw, {}, version="c-r")
        r = D.sync_server(s, addr(P_W5))
        lib = D.Library(s["library_dir"])
        jar_sha = hashlib.sha256(BASE_V1["Build/All/test1048.jar"]).hexdigest()
        obj = lib.obj(jar_sha)
        play_jar = os.path.join(r["play"], "Build", "All", "test1048.jar")
        self.assertTrue(os.path.samefile(obj, play_jar))                      # a hard link
        D._writable(obj)
        with open(obj, "r+b") as f:                                           # same size, wrong bytes
            f.write(b"CORRUPT")
        D._readonly(obj)
        D.sync_server(s, addr(P_W5))                                          # an ordinary sync cannot see it (size only)
        with open(play_jar, "rb") as f:
            self.assertTrue(f.read().startswith(b"CORRUPT"))
        r3 = D.sync_server(s, addr(P_W5), verify=True)                        # REPAIR does
        with open(play_jar, "rb") as f:
            self.assertEqual(f.read(), BASE_V1["Build/All/test1048.jar"])
        self.assertEqual(r3["downloaded"], 1)
        self.assertTrue(os.path.samefile(lib.obj(jar_sha), play_jar))
        # replacing a linked file write-protects the OLD store object again
        old_sha = hashlib.sha256(b"old object").hexdigest()
        new_sha = hashlib.sha256(b"new object").hexdigest()
        for sha, data in ((old_sha, b"old object"), (new_sha, b"new object")):
            tmp = os.path.join(lib.tmp, "w5_" + sha[:8])
            with open(tmp, "wb") as f:
                f.write(data)
            lib.put_file(tmp, sha)
        tgt = os.path.join(TMP, "w5_place", "x.bin")
        lib.place(old_sha, tgt)
        lib.place(new_sha, tgt, old_sha=old_sha)
        self.assertFalse(os.stat(lib.obj(old_sha)).st_mode & 0o200, "old store object must be read-only again")
        with open(tgt, "rb") as f:
            self.assertEqual(f.read(), b"new object")

    # ---- L2-15
    def test_l2_15_cache_hit_still_needs_the_official_signature(self):
        class Src:
            name = "fake"

            def __init__(self, files):
                self.files = files

            def get(self, name, cap, missing_ok=False):
                return self.files.get(name)
        lib = D.Library(os.path.join(TMP, "lib_w5_sig"))
        base = json.dumps({"format": 1, "version": "v-evil", "files": {"a.txt": {"size": 1, "sha256": "3" * 64}}}).encode()
        sha = hashlib.sha256(base).hexdigest()
        evil_sig = DC.make_signature(OTHER_SEED, base, "base-manifest", "v-evil")
        with open(os.path.join(lib.root, "bases", sha + ".json"), "wb") as f:          # as left by a server-signed base
            f.write(base)
        with self.assertRaises(D.SyncError) as cm:
            D.fetch_base(lib, Src({"manifest.sig.json": json.dumps(evil_sig).encode()}))
        self.assertEqual(cm.exception.kind, "refused")
        good_sig = DC.make_signature(SEED, base, "base-manifest", "v-evil")
        got = D.fetch_base(lib, Src({"manifest.sig.json": json.dumps(good_sig).encode()}))      # official + cached: no download
        self.assertEqual((got[0], got[2]), (sha, "v-evil"))
        with open(os.path.join(lib.root, "bases", sha + ".json"), "wb") as f:                  # tampered cache: refused too
            f.write(base.replace(b"v-evil", b"v-EVIL"))
        with self.assertRaises(D.SyncError):
            D.fetch_base(lib, Src({"manifest.sig.json": json.dumps(good_sig).encode()}))

    # ---- L2-16
    def test_l2_16_install_repair_pins_the_accepted_certificate(self):
        a = addr(P_W5)
        key = identity.key_of(a.host, a.game_port)
        cert = "AB" * 32
        old = identity.get(key)
        self.addCleanup(lambda: identity.accept(key, cert=old["cert"]) if old.get("cert") else identity.forget(key))
        inst = os.path.join(TMP, "w5_install")
        os.makedirs(inst, exist_ok=True)
        s = settings("lib_w5_pin", install_dir=inst, delivery_mode="install")
        identity.accept(key, cert=cert)
        argv = L.patch_argv_for(s, a)
        self.assertEqual(argv[argv.index("--tls-pin") + 1], cert)
        self.assertNotIn("--tls-known", argv)


if __name__ == "__main__":
    unittest.main(verbosity=2)
