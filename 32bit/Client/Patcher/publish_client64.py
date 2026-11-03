r"""Darkfall Infinite - publish the 64-BIT client package (design: 32bit\Client\Launcher\launcher_qt\DESIGN_64BIT.md).

  python -I 32bit\Client\Patcher\publish_client64.py                              publish x64-<date>[.N] from the workspace
  python -I ...\publish_client64.py --dry-run                                        list what would ship, write nothing
  python -I ...\publish_client64.py --variants modern,classic                        also ship the Classic variant's files
  python -I ...\publish_client64.py --no-copy                                        manifest + packs only; the web gate serves
                                                                                     the files from --source (patchFilesRoot=)
  (also: publish_patch.py --client x64 ...  = the same)

What ships is read from the BUILD POINTER of the Modern launch (default 64bit\UnityClient\WAVES_BUILD.txt, as
test_session_unity_waves.ps1 -Waves): player= (Unity mirror player), native= (rebuild64\out\<native>\Release), java= (the ONE
client class set, out\java_client), env=, collision=, collision_catalog=. The pointer and every build folder are only READ.
One client, one set of Java files (2026-10-31): the package ships out\java_client exactly as rebuild64\tools\build_client_java.ps1
built it (its java_client.sha256 list), the admin window included - it opens only for staff accounts (the access level the
server sends) and the server checks every command. Nothing is stripped; a package whose class set differs from the build
output, or whose classpath has a class in two folders, is refused.
Paths in the package are relative to the workspace's 64bit folder (--source), so the player's play folder is a small 64bit tree.

The patch root (default 64bit\Client\Publish\patchroot; a 64-bit server's web gate serves it under /patch/, patchRoot=):
  manifest.json, manifest.sig.json (kind client64-manifest, the OFFICIAL key), files\<path> (copies; not with --no-copy),
  packs\ (small files bundled), history\manifest_<version>.json (+ .sig.json),
  history\manifest_fingerprint.json + .sig.json ([1.2.1] version + SHA-256 of manifest.json, kind client64-fingerprint, the
  OFFICIAL key: launchers 1.2.1+ fetch only this at PLAY; written with every signature, removed when the manifest is unsigned)
Signing needs the official key (dfi_sign.KEY_FILE in DFI_SECRETS_DIR) or --key FILE; without a key the manifest is left
unsigned and every launcher refuses it.
"""
import argparse
import datetime
import glob
import json
import os
import pathlib
import shutil
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
import patchlib as pl  # noqa: E402
import dfi_content as DC  # noqa: E402
import dfi_client64 as C64  # noqa: E402
import dfi_packs  # noqa: E402

DEFAULT_SOURCE = str(dfi.ROOT / "64bit")
DEFAULT_POINTER = str(dfi.UNITY / "WAVES_BUILD.txt")
# Classic's natives (rebuild64\out\<name>\Release). native_display2 (2026-10-30) = the first Classic build that runs from a
# player's play folder (runtime root, any Frontend address); native_display and older only run in the workspace they were built in.
DEFAULT_CLASSIC_NATIVE = "native_display2"
DEFAULT_PATCHROOT = str(dfi.CLIENT64 / "Publish" / "patchroot")
NATIVE_RUNTIME = ("*.dll", "SFBrowser.exe", "client.xml", "standalone.xml")
EXCLUDES = [e for e in pl.DEFAULT_EXCLUDES if e != "Source"] + [
    "*.pdb", "*.lib", "*.exp", "*.ilk", "*.obj", "*.orig*", "*.bak", "*.7z", "*.rar", "*.py", "*.pyc", "__pycache__",
    "*.java", "*_BurstDebugInformation_DoNotShip", "Client/Source/override_ui/src",
    "Client/data/dev/dfdata/pathgraphs_generated", "Client/data/dev/dfdata/worldbuilder",
    "Client/data/dev/dfdata/dfdata.7z", "Client/rebuild64/dx11_dev/out*/reports",
    # build intermediates in rebuild64\dx11_dev\out* (CMake / MSBuild), not read by the client
    "CMakeFiles", "*.dir", "*.tlog", "*.vcxproj", "*.vcxproj.*", "*.filters", "*.sln", "*.cmake", "CMakeCache.txt", "*.recipe",
    "*.lastbuildstate", "*.check_cache", "*.rule", "*.stamp", "*.depend", "*.cpp", "*.asm", "*.err",
    "Client/rebuild64/dx11_dev/*.exe",
]
# The one client class set (rebuild64\tools\build_client_java.ps1): pointer java= must name it, and it ships as built.
CLIENT_JAVA = "Client/rebuild64/out/java_client"
CLIENT_JAVA_LIST = "java_client.sha256"


def java_set_files(source, java_rel=CLIENT_JAVA):
    """{source-relative path: sha256} of the one client class set, from its build list; SystemExit when the folder is not exactly
    the build output (a file missing, changed or added after the build)."""
    d = os.path.join(source, *java_rel.split("/"))
    lst = os.path.join(d, CLIENT_JAVA_LIST)
    if not os.path.isfile(lst):
        raise SystemExit("%s has no %s (run rebuild64\\tools\\build_client_java.ps1)" % (java_rel, CLIENT_JAVA_LIST))
    want = {}
    with open(lst, "r", encoding="utf-8-sig") as f:
        for ln in f:
            ln = ln.strip()
            if ln:
                h, rel = ln.split("  ", 1)
                want[rel] = h.lower()
    have = {}
    for dp, _dns, fns in os.walk(d):
        for fn in fns:
            rel = os.path.relpath(os.path.join(dp, fn), d).replace("\\", "/")
            if rel != CLIENT_JAVA_LIST:
                have[rel] = _sha256(os.path.join(dp, fn))
    if set(have) != set(want) or any(have[k] != want[k] for k in want):
        bad = sorted(set(have) ^ set(want)) + sorted(k for k in want if k in have and have[k] != want[k])
        raise SystemExit("%s is not the build output of build_client_java.ps1 (%s); rebuild it" % (java_rel, ", ".join(bad[:5])))
    return {"%s/%s" % (java_rel, k): v for k, v in want.items()}


def _sha256(path):
    import hashlib
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def java_set_problems(source, files, classpath, java_rel=CLIENT_JAVA):
    """[] when the package ships exactly the one client class set (every file of the build list, same sha256, nothing else in
    that folder) and no class file is in two class folders of the classpath (a class in two folders shadows the other)."""
    bad = []
    want = java_set_files(source, java_rel)
    shipped = {k: v for k, v in files.items() if k.startswith(java_rel + "/")}
    for rel, h in sorted(want.items()):
        e = shipped.get(rel)
        if e is None:
            bad.append("missing " + rel)
        elif e.get("sha256", "").lower() != h:
            bad.append("changed " + rel)
    bad += ["not built " + rel for rel in sorted(set(shipped) - set(want)) if not rel.endswith("/" + CLIENT_JAVA_LIST)]
    seen = {}
    for d in classpath:
        if d.endswith(".jar"):
            continue                              # the original game jar: overridden on purpose
        for rel in files:
            if rel.startswith(d.rstrip("/") + "/") and rel.endswith(".class"):
                cls = rel[len(d.rstrip("/")) + 1:]
                if cls in seen and seen[cls] != d:
                    bad.append("%s in %s and %s" % (cls, seen[cls], d))
                seen.setdefault(cls, d)
    return bad


JVM_ARGS = ["-Xms1024m", "-Xmx2048m", "-XX:-UsePerfData", "-Djava.util.Arrays.useLegacyMergeSort=true"]


def read_pointer(path):
    out = {}
    with open(path, "r", encoding="utf-8-sig") as f:
        for ln in f:
            if "=" in ln and not ln.lstrip().startswith("#"):
                k, v = ln.split("=", 1)
                out[k.strip()] = v.strip()
    for k in ("player", "native"):
        if not out.get(k):
            raise SystemExit("%s has no %s= line" % (path, k))
    return out


def rel_to_source(source, value, port_rel="Client/rebuild64"):
    """A pointer value (workspace-relative 64bit/..., rebuild64-relative out\\..., or an old absolute path) -> source-relative."""
    v = value.replace("\\", "/").strip()
    if v.startswith("64bit/"):
        p = pathlib.Path(source) / v[len("64bit/"):]           # workspace-relative: the --source folder IS 64bit
    elif ":" in v[:3]:
        p = dfi.legacy(v)                                       # an old absolute path (C:\DFInfinite64\...)
    else:
        p = pathlib.Path(source) / port_rel / v                 # rebuild64-relative (java=out\...)
    r = os.path.relpath(str(p), source).replace("\\", "/")
    if r.startswith(".."):
        raise SystemExit("pointer path %s is outside %s" % (value, source))
    return r


def package_plan(source, ptr, variants, classic_native=DEFAULT_CLASSIC_NATIVE):
    """(includes, launch block) for the build named by the pointer (Modern) + classic_native (Classic's natives)."""
    port = "Client/rebuild64"
    native = "%s/out/%s/Release" % (port, ptr["native"])
    nd = os.path.join(source, *native.split("/"))
    if not os.path.isfile(os.path.join(nd, "SFMiddleWare.dll")):
        raise SystemExit("no SFMiddleWare.dll in %s" % nd)
    cnative = "%s/out/%s/Release" % (port, classic_native)
    cnd = os.path.join(source, *cnative.split("/"))
    if "classic" in variants and not os.path.isfile(os.path.join(cnd, "SFMiddleWare.dll")):
        raise SystemExit("no SFMiddleWare.dll in %s (Classic natives, --classic-native)" % cnd)
    player = "UnityClient/Builds/%s" % ptr["player"]
    if "modern" in variants and not os.path.isfile(os.path.join(source, *player.split("/"), "DFMirror.exe")):
        raise SystemExit("no DFMirror.exe in %s" % os.path.join(source, player))
    java_patch = rel_to_source(source, ptr["java"]) if ptr.get("java") else ""
    if java_patch != CLIENT_JAVA:
        raise SystemExit("pointer java=%s: the package ships only the one client class set out\\java_client (build_client_java.ps1)"
                         % (ptr.get("java") or ""))
    java_set_files(source, java_patch)          # the folder is exactly the build output
    for need in ("out/java_compat/jtq.class", "toolchain/jdk8/jre/bin/java.exe"):
        if not os.path.isfile(os.path.join(source, *port.split("/"), *need.split("/"))):
            raise SystemExit("missing %s/%s (run rebuild64\\build.ps1)" % (port, need))
    if os.path.isfile(os.path.join(source, *port.split("/"), "out", "java_compat", "gze.class")):
        raise SystemExit("stale out/java_compat/gze.class (rerun rebuild64\\build.ps1)")
    coll = rel_to_source(source, ptr["collision"]) if ptr.get("collision") else ""
    cat = rel_to_source(source, ptr["collision_catalog"]) if ptr.get("collision_catalog") else ""
    inc = ["Client/Build/All/test1048.jar", "Client/data/dev/dfdata", port + "/toolchain/jdk8/jre",
           port + "/out/java_compat", port + "/out/java_launcher", port + "/out/assets", port + "/config"]
    for d, v in ((nd, "modern"), (cnd, "classic")):
        if v in variants:
            inc += sorted(set(os.path.relpath(p, source).replace("\\", "/") for pat in NATIVE_RUNTIME for p in glob.glob(os.path.join(d, pat))))
    inc += sorted(os.path.relpath(p, source).replace("\\", "/") for p in glob.glob(os.path.join(source, "Client", "rebuild64", "dx11_dev", "out*"))
                  if os.path.isdir(p))
    for x in (java_patch, coll, cat):
        if x:
            inc.append(x)
    if "modern" in variants:
        inc.append(player)
    if "classic" in variants and os.path.isdir(os.path.join(source, "Client", "rebuild64", "assets_enhanced")):
        inc.append(port + "/assets_enhanced")
    cp = [port + "/out/java_launcher", port + "/out/java_compat", java_patch, "Client/Build/All/test1048.jar"]
    env = {}
    for kv in (ptr.get("env") or "").split(";"):
        if "=" in kv:
            k, v = kv.split("=", 1)
            env[k.strip()] = v.strip()
    env["DF64_RENDER_BACKEND"] = "dx11"
    env_paths = {}
    if coll:
        env_paths["DF64_COLLISION_OVERLAY"] = coll
        if cat:
            env_paths["DF64_COLLISION_CATALOG"] = cat
    vs = {}
    if "modern" in variants:
        vs["modern"] = {"title": C64.TITLES["modern"], "env": {"DF64_UNITY_MIRROR": "1", "DF64_UNITY_MIRROR_ONLY": "1"},
                        "env_paths": {"DF64_UNITY_PLAYER": player + "/DFMirror.exe"}, "files": ["UnityClient", native],
                        "natives": native}
    if "classic" in variants:
        vs["classic"] = {"title": C64.TITLES["classic"], "env": {}, "env_paths": {},
                         "files": [port + "/assets_enhanced", cnative], "natives": cnative}
    launch = {"java": port + "/toolchain/jdk8/jre/bin/java.exe", "classpath": cp,
              "entry": ["df64.VendorCompatMain", "spenefett.SFMainClient"], "jvm_args": JVM_ARGS,
              "natives": native if "modern" in variants else cnative,
              "sfbase": "Client", "cwd": port, "tmp": port + "/tmp", "reports": port + "/reports",
              "writable": [port + "/tmp", port + "/reports", port + "/userdata"], "token": "df64", "env": env,
              "env_paths": env_paths, "variants": vs, "build": {"player": ptr["player"], "native": ptr["native"],
                                                                 "java": ptr.get("java", "")}}
    return inc, launch


def next_version(old):
    v = "x64-" + datetime.date.today().strftime("%Y.%m.%d")
    if not old or not old.startswith(v):
        return v
    rest = old[len(v):]
    n = int(rest[1:]) if rest.startswith(".") and rest[1:].isdigit() else 1
    return "%s.%d" % (v, n + 1)


def load(path):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return None


def drop_fingerprint(pr):
    """Remove the fingerprint (+ signature): it must never name another manifest than manifest.json."""
    for rel in (C64.FP_FILE, C64.FP_SIG):
        p = os.path.join(pr, *rel.split("/"))
        if os.path.isfile(p):
            os.remove(p)


def write_fingerprint(pr, seed):
    """[1.2.1] history/manifest_fingerprint.json (+ .sig.json, kind client64-fingerprint) for the patch root's manifest.json.
    The manifest's own signature is checked first (with the public half of seed): a fingerprint never vouches for bytes the
    official key did not sign. Returns the fingerprint dict."""
    import dfi_sign
    with open(os.path.join(pr, "manifest.json"), "rb") as f:
        raw = f.read()
    with open(os.path.join(pr, "manifest.sig.json"), "r", encoding="utf-8") as f:
        msig = json.load(f)
    DC.verify_signed(raw, msig, C64.KIND, [dfi_sign.ed25519.public_key(seed).hex()])
    data = C64.make_fingerprint(raw)
    fp = os.path.join(pr, *C64.FP_FILE.split("/"))
    os.makedirs(os.path.dirname(fp), exist_ok=True)
    sig = DC.make_signature(seed, data, C64.FP_KIND, json.loads(data.decode("utf-8"))["version"])
    with open(fp + ".next", "wb") as f:                     # both files replaced together (signature first)
        f.write(data)
    dfi_sign.write_json(os.path.join(pr, *C64.FP_SIG.split("/")), sig)
    os.replace(fp + ".next", fp)
    return json.loads(data.decode("utf-8"))


def sign(pr, key_file):
    import dfi_sign
    if not os.path.isfile(key_file):
        print("NOTE: no signing key at %s - manifest NOT signed; launchers refuse an unsigned 64-bit package" % key_file)
        drop_fingerprint(pr)
        return False
    seed = dfi_sign.load_key(key_file)
    m = os.path.join(pr, "manifest.json")
    v = load(m)["version"]
    dfi_sign.sign_file(seed, m, C64.KIND, v)
    h = os.path.join(pr, "history", "manifest_%s.json" % v)
    if os.path.isfile(h):
        dfi_sign.sign_file(seed, h, C64.KIND, v)
    print("signed manifest.json (%s, key %s)" % (C64.KIND, os.path.basename(key_file)))
    fp = write_fingerprint(pr, seed)
    print("signed %s (%s %s, manifest sha256 %s)" % (C64.FP_FILE, C64.FP_KIND, fp["version"], fp["manifest_sha256"][:16]))
    return True


def publish(source=DEFAULT_SOURCE, pointer=DEFAULT_POINTER, patchroot=DEFAULT_PATCHROOT, version=None, variants=("modern",),
            copy=True, packs=True, dry=False, key_file=None, force=False, log=print, classic_native=DEFAULT_CLASSIC_NATIVE):
    """Returns the published manifest dict (or None for a dry run / nothing changed)."""
    import publish_patch as pp
    source, pr = os.path.normpath(source), os.path.normpath(patchroot)
    variants = tuple(v for v in C64.VARIANTS if v in variants)
    if not variants:
        raise SystemExit("--variants: at least one of %s" % ", ".join(C64.VARIANTS))
    ptr = read_pointer(pointer)
    inc, launch = package_plan(source, ptr, variants, classic_native)
    cur = os.path.join(pr, "manifest.json")
    old = load(cur)
    version = version or next_version(old and old.get("version"))
    if not pl.VERSION_RE.match(version):
        raise SystemExit("version must be filesystem-safe: %r" % version)
    if old and old.get("version") == version and not dry:
        raise SystemExit("version %s is already published - pass a new --version" % version)
    log("%s 64-bit client %s -> %s (player %s, native %s, variants %s)" % ("DRY RUN" if dry else "publish", source, pr,
                                                                           ptr["player"], ptr["native"], ",".join(variants)))
    os.makedirs(os.path.join(pr, "history"), exist_ok=True)
    nxt = os.path.join(pr, "manifest.next.json")
    cmd = [sys.executable, "-I", os.path.join(HERE, "build_manifest.py"), "--root", source, "--version", version, "--out", nxt,
           "--quiet", "--no-default-excludes"]
    for x in inc:
        cmd += ["--include", x]
    for x in EXCLUDES:
        cmd += ["--exclude", x]
    if old:
        cmd += ["--base", cur, "--reuse-unchanged"]
    if dry:
        cmd.append("--dry-run")
    t = time.time()
    r = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
    if dry:
        log(r.stdout.strip()[-3000:])
        return None
    if r.returncode != 0:
        log(r.stdout[-2000:])
        raise SystemExit("build_manifest.py failed")
    new = load(nxt)
    new.update({"client_type": C64.CLIENT_TYPE, "package": C64.PACKAGE, "protocol": C64.PROTOCOL, "launch": launch})
    C64.check_launch(new, new["files"])          # never publish a package the launcher would refuse
    problems = java_set_problems(source, new["files"], launch["classpath"])
    if problems:
        os.remove(nxt)
        raise SystemExit("the package's Java classes are not the one client class set: %s" % ", ".join(problems[:5]))
    log("hashed in %.0f s: %d files, %s" % (time.time() - t, new["file_count"], pl.human(new["total_size"])))
    if old and pp.same_content(old, new) and old.get("launch") == launch and not force:
        os.remove(nxt)
        log("nothing changed since %s - no new version" % old["version"])
        if key_file:
            sign(pr, key_file)
        return None
    files_dir = os.path.join(pr, "files")
    of = (old or {}).get("files", {})
    if copy:
        copied = nbytes = 0
        for rel, ent in sorted(new["files"].items()):
            dst = os.path.join(files_dir, *rel.split("/"))
            o = of.get(rel)
            if o and o["sha256"] == ent["sha256"] and os.path.isfile(dst) and os.path.getsize(dst) == ent["size"]:
                continue
            nbytes += pp.copy_checked(os.path.join(source, *rel.split("/")), dst, ent)
            copied += 1
        log("copied %d file(s), %s" % (copied, pl.human(nbytes)))
    else:
        files_dir = source
        log("--no-copy: serve the files from %s (web gate patchFilesRoot=, manifest-listed paths only)" % source)
    old_idx = dfi_packs.load_index_file(pr, (old or {}).get("packs"))
    idx = None
    if packs:
        idx, _n = dfi_packs.build(new["files"], files_dir, os.path.join(pr, "packs"), old_idx, log=lambda *_a: None)
        new["packs"] = dfi_packs.write_index(idx, os.path.join(pr, "packs"))
        log("packs: %d pack(s), %d members, %s" % (new["packs"]["count"], new["packs"]["members"], pl.human(new["packs"]["bytes"])))
    pl.dump_manifest(new, nxt)
    shutil.copyfile(nxt, os.path.join(pr, "history", "manifest_%s.json" % version))
    drop_fingerprint(pr)                         # [1.2.1] the old fingerprint names the old manifest (sign() writes the new one)
    os.replace(nxt, cur)
    log("PUBLISHED %s: %d files, %s" % (version, new["file_count"], pl.human(new["total_size"])))
    if copy and old:
        for rel in set(of) - set(new["files"]):
            p = os.path.join(files_dir, *rel.split("/"))
            if os.path.isfile(p):
                os.remove(p)
    dfi_packs.prune(os.path.join(pr, "packs"), [(new.get("packs"), idx), ((old or {}).get("packs"), old_idx)])
    if key_file:
        sign(pr, key_file)
    return new


def main(argv=None):
    import dfi_sign
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--source", default=DEFAULT_SOURCE, help="the workspace's 64bit folder (read only)")
    ap.add_argument("--pointer", default=DEFAULT_POINTER, help="build pointer file (player=, native=, java=, ...)")
    ap.add_argument("--patchroot", default=DEFAULT_PATCHROOT)
    ap.add_argument("--version", default=None, help="default x64-<yyyy.mm.dd>, then .2, .3 ... the same day")
    ap.add_argument("--variants", default="modern", help="modern (default), classic or modern,classic")
    ap.add_argument("--classic-native", default=DEFAULT_CLASSIC_NATIVE, help="Classic's natives: rebuild64\\out\\<name>\\Release")
    ap.add_argument("--no-copy", action="store_true", help="no files\\ copies (the gate serves --source with patchFilesRoot=)")
    ap.add_argument("--no-packs", action="store_true")
    ap.add_argument("--key", default=dfi_sign.KEY_FILE, help="signing key (default: the official key)")
    ap.add_argument("--force", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args(argv)
    publish(a.source, a.pointer, a.patchroot, a.version, [v.strip() for v in a.variants.split(",")], not a.no_copy,
            not a.no_packs, a.dry_run, a.key, a.force, classic_native=a.classic_native)
    return 0


if __name__ == "__main__":
    sys.exit(main())
