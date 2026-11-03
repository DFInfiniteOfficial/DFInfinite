r"""Darkfall Infinite - the owner's OFFICIAL SIGNING tool (Ed25519). Runs on the owner's PC only (the private key never leaves it).

  python -I 32bit\Client\Patcher\dfi_sign.py keygen                                make the key pair (once; refuses to overwrite)
  python -I ...\dfi_sign.py sign-base [--patchroot DIR]                              sign manifest.json (+ history manifests without a signature)
  python -I ...\dfi_sign.py stage-extras [--root DIR]                                build the extra official files the base ships (see below)
  python -I ...\dfi_sign.py publish-launcher --dist DIR --version 1.1.0 [--patchroot DIR]   publish + sign a launcher build
  python -I ...\dfi_sign.py sign-client64 --patchroot DIR                              sign a 64-bit patch root (publish_client64.py)
  python -I ...\dfi_sign.py fingerprint-client64 --patchroot DIR                        [1.2.1] only the version fingerprint of an
                                                                                     already signed 64-bit manifest (manifest untouched)
  python -I ...\dfi_sign.py verify [--patchroot DIR]                                 check every signature with the built-in public key

Key: <secrets>\official_signing_key.json (DFI_SECRETS_DIR, default <workspace>\local\secrets; {"seed": 64 hex, "public": 64 hex}; git-ignored). BACK IT UP OFFLINE
(USB stick + password manager). Lost key = no more official updates for launchers already handed out (they only trust this
public key, built into Client\Patcher\dfi_content.py OFFICIAL_PUBLIC_KEYS). A leaked key = anybody can sign client code:
make a new one, ADD its public half to OFFICIAL_PUBLIC_KEYS, ship a launcher update signed with the old key, then drop the old.

publish_patch.py calls stage-extras before hashing and sign-base after publishing (automatically, when the key exists).

stage-extras writes, into the install root (all generated, git-ignored):
  override\                                           the New UI classes (Source\override_ui without the admin window, the
                                                      player package's --ui rules) - official client code, so it is SIGNED
  Build\All\Bin\client.xml.template                   client.xml with @INSTALL_ROOT@ (the launcher renders it per play folder)
  data\dev\dfdata\xml-files\config\configuration_client_dfhost.xml.template   (BrowserUrlBase rendered per server)
"""
import argparse
import hashlib
import json
import os
import pathlib
import shutil
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
import dfi_content as DC  # noqa: E402
import ed25519  # noqa: E402

ROOT = str(dfi.GAME32)                                   # the dev game folder (install root)
PATCHROOT = str(dfi.PUBLISH32 / "patchroot")
KEY_FILE = str(dfi.SECRETS / "official_signing_key.json")
EXTRA_INCLUDES = ["override", "Build/All/Bin/client.xml.template",
                  "data/dev/dfdata/xml-files/config/configuration_client_dfhost.xml.template"]


def load_key(path=KEY_FILE):
    if not os.path.isfile(path):
        raise SystemExit("no official signing key at %s - put it there or set DFI_SECRETS_DIR (dfi.local.env)" % path)
    with open(path, "r", encoding="utf-8") as f:
        d = json.load(f)
    seed = bytes.fromhex(d["seed"])
    if ed25519.public_key(seed).hex() != d.get("public"):
        raise SystemExit("key file %s is damaged (public key does not match the seed)" % path)
    return seed


def write_json(path, obj):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, indent=1, sort_keys=True)
    os.replace(tmp, path)


def keygen(path, force=False):
    if os.path.exists(path) and not force:
        raise SystemExit("%s already exists - refusing to overwrite the official key (it is what every launcher trusts)" % path)
    seed = os.urandom(32)
    pub = ed25519.public_key(seed)
    write_json(path, {"alg": "ed25519", "seed": seed.hex(), "public": pub.hex(), "key_id": DC.key_id(pub),
                      "created": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())})
    try:
        os.chmod(path, 0o600)
    except OSError:
        pass
    print("official signing key written to %s\npublic key (put it into dfi_content.OFFICIAL_PUBLIC_KEYS): %s" % (path, pub.hex()))
    return pub.hex()


def sign_file(seed, path, kind, version):
    with open(path, "rb") as f:
        data = f.read()
    sig = DC.make_signature(seed, data, kind, version)
    write_json(path[:-len(".json")] + ".sig.json", sig)
    return sig


def sign_base(patchroot, seed):
    """manifest.json -> manifest.sig.json; history/manifest_<v>.json -> history/manifest_<v>.sig.json (missing ones)."""
    out = []
    m = os.path.join(patchroot, "manifest.json")
    if os.path.isfile(m):
        with open(m, "rb") as f:
            v = json.loads(f.read().decode("utf-8"))["version"]
        sign_file(seed, m, "base-manifest", v)
        out.append(m)
    hist = os.path.join(patchroot, "history")
    if os.path.isdir(hist):
        for n in sorted(os.listdir(hist)):
            if n.startswith("manifest_") and n.endswith(".json") and not n.endswith(".sig.json") and                     n != "manifest_fingerprint.json":       # [1.2.1] the 64-bit fingerprint is not a manifest
                p = os.path.join(hist, n)
                if not os.path.isfile(p[:-5] + ".sig.json"):
                    with open(p, "rb") as f:
                        v = json.loads(f.read().decode("utf-8"))["version"]
                    sign_file(seed, p, "base-manifest", v)
                    out.append(p)
    return out


def stage_extras(root):
    """Generate the official extras into the install root (see the module doc). Returns the includes that exist."""
    sys.path.insert(0, str(dfi.SERVER_TOOLS32))
    import build_player_package as bpp
    done = []
    # 1. New UI override (class files + resources, without the admin window)
    src = os.path.join(os.path.dirname(os.path.normpath(root)), "Source", "override_ui")   # dev tree: Client\Source beside Client\Game
    dst = os.path.join(root, "override")
    if os.path.isdir(src):
        skip = bpp.override_skip("ui")
        want = {}
        for dp, dns, fns in os.walk(src):
            for fn in fns:
                full = os.path.join(dp, fn)
                rel = os.path.relpath(full, src).replace("\\", "/")
                if not skip(rel):
                    want[rel] = full
        bad = bpp.check_ui_override_clean([p for p in want.values()])
        if bad:
            raise SystemExit("override_ui still references the admin window: %s" % bad[:3])
        for rel, full in want.items():
            t = os.path.join(dst, *rel.split("/"))
            if not os.path.isfile(t) or os.path.getsize(t) != os.path.getsize(full) or \
                    int(os.path.getmtime(t)) != int(os.path.getmtime(full)):
                os.makedirs(os.path.dirname(t), exist_ok=True)
                shutil.copy2(full, t)
        for dp, dns, fns in os.walk(dst, topdown=False):            # drop what override_ui no longer has
            for fn in fns:
                rel = os.path.relpath(os.path.join(dp, fn), dst).replace("\\", "/")
                if rel not in want:
                    os.remove(os.path.join(dp, fn))
            if dp != dst and not os.listdir(dp):
                os.rmdir(dp)
        done.append("override")
    # 2. client.xml template
    try:
        text, _n = bpp.render_client_template(root)
        _write_if_changed(os.path.join(root, "Build", "All", "Bin", "client.xml.template"), text)
        done.append(EXTRA_INCLUDES[1])
    except SystemExit as ex:
        print("client.xml.template not staged: %s" % ex)
    # 3. the per-server client config as a template (the original, BrowserUrlBase is rendered by the launcher)
    cfg = os.path.join(root, *bpp.CLIENT_CFG.split("/"))
    if os.path.isfile(cfg):
        with open(cfg, "r", encoding="utf-8", newline="") as f:
            _write_if_changed(cfg + ".template", f.read())
        done.append(EXTRA_INCLUDES[2])
    return done


def _write_if_changed(path, text):
    try:
        with open(path, "r", encoding="utf-8", newline="") as f:
            if f.read() == text:
                return
    except OSError:
        pass
    with open(path, "w", encoding="utf-8", newline="") as f:
        f.write(text)


def publish_launcher(dist, patchroot, version, seed, exe="DarkfallInfiniteLauncher.exe"):
    """Copy a launcher build (one-folder) to <patchroot>/launcher/files/, write + sign launcher/manifest.json."""
    if not os.path.isfile(os.path.join(dist, exe)):
        raise SystemExit("%s has no %s" % (dist, exe))
    if not all(c.isalnum() or c in "._-" for c in version):
        raise SystemExit("version must be filesystem-safe")
    lr = os.path.join(patchroot, "launcher")
    files = {}
    for dp, dns, fns in os.walk(dist):
        for fn in fns:
            full = os.path.join(dp, fn)
            rel = os.path.relpath(full, dist).replace("\\", "/")
            why = DC.path_problem(rel)
            if why:
                raise SystemExit("%s: %s" % (rel, why))
            h = hashlib.sha256()
            with open(full, "rb") as f:
                for chunk in iter(lambda: f.read(1 << 20), b""):
                    h.update(chunk)
            files[rel] = {"size": os.path.getsize(full), "sha256": h.hexdigest()}
            t = os.path.join(lr, "files", *rel.split("/"))
            os.makedirs(os.path.dirname(t), exist_ok=True)
            shutil.copyfile(full, t)
    m = {"format": "dfi-launcher-1", "version": version, "exe": exe, "file_count": len(files),
         "created": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), "files": files}
    mp = os.path.join(lr, "manifest.json")
    nxt = mp + ".next"
    with open(nxt, "w", encoding="utf-8") as f:
        json.dump(m, f, indent=1, sort_keys=True)
    with open(nxt, "rb") as f:
        sig = DC.make_signature(seed, f.read(), "launcher", version)
    write_json(os.path.join(lr, "manifest.sig.json.next"), sig)
    os.replace(nxt, mp)
    os.replace(os.path.join(lr, "manifest.sig.json.next"), os.path.join(lr, "manifest.sig.json"))
    for dp, dns, fns in os.walk(os.path.join(lr, "files"), topdown=False):     # remove files of older builds
        for fn in fns:
            rel = os.path.relpath(os.path.join(dp, fn), os.path.join(lr, "files")).replace("\\", "/")
            if rel not in files:
                os.remove(os.path.join(dp, fn))
    return m


def verify_all(patchroot, keys=None):
    bad = 0
    # [2026-11-01] the history list alone is conditional (before, a patch root without history\ - the launcher-only official
    # patch root - checked nothing and printed nothing)
    for p in ([os.path.join(patchroot, "manifest.json"), os.path.join(patchroot, "launcher", "manifest.json")] +
              ([os.path.join(patchroot, "history", n) for n in sorted(os.listdir(os.path.join(patchroot, "history")))
                if n.startswith("manifest_") and n.endswith(".json") and not n.endswith(".sig.json")]
               if os.path.isdir(os.path.join(patchroot, "history")) else [])):
        if not os.path.isfile(p):
            continue
        if os.path.basename(p) == "manifest_fingerprint.json":
            bad += verify_fingerprint(patchroot, keys)
            continue
        kind = "launcher" if os.path.basename(os.path.dirname(p)) == "launcher" else "base-manifest"
        try:
            with open(p, "rb") as f:
                data = f.read()
            if kind == "base-manifest" and b'"client_type": "x64"' in data:
                kind = "client64-manifest"           # [2026-10-30] a 64-bit patch root (publish_client64.py)
            with open(p[:-5] + ".sig.json", "r", encoding="utf-8") as f:
                sig = json.load(f)
            print("ok    %s  (%s %s)" % (p, kind, DC.verify_signed(data, sig, kind, keys)))
            if p == os.path.join(patchroot, "manifest.json"):
                import dfi_packs                         # [1.1.1] the packs the signed manifest names
                m = json.loads(data.decode("utf-8"))
                if m.get("packs"):
                    probs = dfi_packs.verify_published(patchroot, m)
                    for x in probs:
                        print("FAIL  pack %s" % x)
                    bad += len(probs)
                    if not probs:
                        print("ok    %d pack(s), %d members, index %s" % (m["packs"]["count"], m["packs"]["members"], m["packs"]["index"]))
        except (OSError, ValueError, DC.Refused) as ex:
            bad += 1
            print("FAIL  %s: %s" % (p, ex))
    return bad


def verify_fingerprint(patchroot, keys=None):
    """[1.2.1] history/manifest_fingerprint.json: signed (kind client64-fingerprint) and naming exactly manifest.json."""
    import dfi_client64 as C64
    p = os.path.join(patchroot, *C64.FP_FILE.split("/"))
    try:
        with open(p, "rb") as f:
            data = f.read()
        with open(os.path.join(patchroot, *C64.FP_SIG.split("/")), "r", encoding="utf-8") as f:
            sig = json.load(f)
        fp = C64.check_fingerprint(data, sig, keys)
        with open(os.path.join(patchroot, "manifest.json"), "rb") as f:
            raw = f.read()
        if hashlib.sha256(raw).hexdigest() != fp["manifest_sha256"]:
            raise DC.Refused("stale: it names manifest %s, manifest.json is %s (run fingerprint-client64)"
                             % (fp["manifest_sha256"][:16], hashlib.sha256(raw).hexdigest()[:16]))
        v = str(json.loads(raw.decode("utf-8")).get("version", ""))
        if v != fp["version"]:
            raise DC.Refused("stale: version %s, manifest.json is %s" % (fp["version"], v))
        print("ok    %s  (%s %s, manifest %s)" % (p, C64.FP_KIND, fp["version"], fp["manifest_sha256"][:16]))
        return 0
    except (OSError, ValueError, DC.Refused) as ex:
        print("FAIL  %s: %s" % (p, ex))
        return 1


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("cmd", choices=["keygen", "sign-base", "sign-client64", "fingerprint-client64", "stage-extras", "publish-launcher", "verify"])
    ap.add_argument("--key", default=KEY_FILE)
    ap.add_argument("--root", default=ROOT)
    ap.add_argument("--patchroot", default=None)
    ap.add_argument("--dist", default=str(dfi.LAUNCHER32 / "launcher_qt" / "dist" / "DarkfallInfiniteLauncher"))
    ap.add_argument("--version", default=None)
    ap.add_argument("--force", action="store_true")
    a = ap.parse_args(argv)
    pr = a.patchroot or PATCHROOT
    if a.cmd == "keygen":
        keygen(a.key, a.force)
    elif a.cmd == "sign-base":
        for p in sign_base(pr, load_key(a.key)):
            print("signed %s" % p)
    elif a.cmd == "sign-client64":                  # [2026-10-30] a 64-bit patch root (kind client64-manifest)
        import publish_client64
        if not publish_client64.sign(pr, a.key):
            return 1
    elif a.cmd == "fingerprint-client64":           # [1.2.1] the fingerprint only (the signed manifest is not touched)
        import publish_client64
        fp = publish_client64.write_fingerprint(pr, load_key(a.key))
        print("signed %s: %s, manifest sha256 %s" % ("history/manifest_fingerprint.json", fp["version"], fp["manifest_sha256"]))
    elif a.cmd == "stage-extras":
        print("staged: %s" % ", ".join(stage_extras(a.root)))
    elif a.cmd == "publish-launcher":
        if not a.version:
            raise SystemExit("--version is required (the launcher's APP_VERSION)")
        m = publish_launcher(a.dist, pr, a.version, load_key(a.key))
        print("launcher %s published + signed: %d files" % (m["version"], m["file_count"]))
    elif a.cmd == "verify":
        return 1 if verify_all(pr) else 0
    return 0


if __name__ == "__main__":
    sys.exit(main())
