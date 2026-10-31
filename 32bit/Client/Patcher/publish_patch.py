r"""Darkfall Infinite - publish a patch: hash the shipped client files, copy them into the patch root, switch the manifest.

  python -I 32bit\Client\Patcher\publish_patch.py                             publish (version 1048p-<date>[.N])
  python -I ...\publish_patch.py --dry-run                                       what would change, write nothing
  python -I ...\publish_patch.py --check                                         did the install drift from the published patch?
  python -I ...\publish_patch.py --server-host play.example.org                  also (re)write serverlist.json
  python -I ...\publish_patch.py --client x64 [publish_client64.py options]       the 64-BIT client package instead (its own
                                                                                 patch root; see publish_client64.py)

The patch root (default 32bit\Client\Publish\patchroot) is what the web gate serves under /patch/ (clanweb
patchRoot=...; no restart needed, the gate re-reads manifest.json when it changes):
  manifest.json       the current manifest (format 1, Source\patcher\README.md)
  files\<path>        a COPY of every file the manifest lists (the gate serves only manifest-listed paths from here)
  serverlist.json     the server list (optional for the Qt launcher)
  history\            every published manifest (manifest_<version>.json) and its delta (delta_<version>.json)
What is shipped = the player package's rules (Server\tools\build_player_package.py): the 10 runtime files of Build\All\Bin,
Build\All\test1048.jar, jre\ (without jre.7z) and data\dev\dfdata (without the developer leftovers: dfdata.7z, the AI navmeshes,
worldbuilder\, *.orig* / *.bak / archives, and the per-server configuration_client_dfhost.xml, which the package renders).

Steps of a publish (the old patch keeps being served until the very last step):
  1. build_manifest.py into manifest.next.json (re-hashes only files whose size/mtime changed since the last publish)
  2. nothing changed -> stop (no new version); else copy added/changed files into files\ (temp + rename, hash checked while
     copying: a file that changes during the copy aborts the publish)
  3. history copy, then manifest.next.json -> manifest.json (atomic): from now on launchers see the new version
  4. files no longer listed are deleted from files\ (copies only; the install is never written)
Rules: never reuse a version for different content (the player's backup folder is named after it); publish again after any change
under the shipped roots (--check tells you), and players press UPDATE.
"""
import argparse
import datetime
import hashlib
import json
import os
import shutil
import pathlib
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
sys.path.insert(0, str(dfi.SERVER_TOOLS32))
import patchlib as pl  # noqa: E402
import build_player_package as bpp  # noqa: E402  (the shipped-file rules live there, one source of truth)
import dfi_sign  # noqa: E402  ([delivery] stage the official extras, sign the manifest)
import dfi_packs  # noqa: E402  ([1.1.1] small files bundled into packs for first installs)

DEFAULT_ROOT = str(dfi.GAME32)
DEFAULT_PATCHROOT = str(dfi.PUBLISH32 / "patchroot")


def manifest_args(root, version, out, base=None, delta=None, dry=False):
    cmd = [sys.executable, "-I", os.path.join(HERE, "build_manifest.py"), "--root", root, "--version", version, "--out", out,
           "--quiet"]
    for f in bpp.BIN_RUNTIME:
        cmd += ["--include", "Build/All/Bin/" + f]
    cmd += ["--include", "Build/All/test1048.jar", "--include", "jre", "--include", "data/dev/dfdata"]
    # the engine opens the archive index data\dfdata.sfai at start ("Corrupted data files" without it; the .sfad parts are not read)
    cmd += ["--include", "data/dfdata.sfai"]
    # [delivery 2026-10-22] the official extras staged by dfi_sign.stage_extras (New UI override, client.xml template,
    # client config template): part of the SIGNED base, so the launcher can build per-server play folders from it
    for x in dfi_sign.EXTRA_INCLUDES:
        if os.path.exists(os.path.join(root, *x.split("/"))):
            cmd += ["--include", x]
    for x in ["jre/" + e for e in bpp.JRE_EXCLUDE] + [bpp.CLIENT_CFG] + bpp.DFDATA_EXCLUDE:
        cmd += ["--exclude", x]
    if base:
        cmd += ["--base", base, "--reuse-unchanged"]
        if delta:
            cmd += ["--delta-out", delta]
    if dry:
        cmd.append("--dry-run")
    return cmd


def load(path):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return None


def next_version(old):
    v = "1048p-" + datetime.date.today().strftime("%Y.%m.%d")
    if not old or not old.startswith(v):
        return v
    rest = old[len(v):]
    n = int(rest[1:]) if rest.startswith(".") and rest[1:].isdigit() else 1
    return "%s.%d" % (v, n + 1)


def same_content(a, b):
    fa, fb = a.get("files", {}), b.get("files", {})
    if set(fa) != set(fb):
        return False
    return all(fa[k]["sha256"] == fb[k]["sha256"] and fa[k]["size"] == fb[k]["size"] for k in fa)


def copy_checked(src, dst, ent):
    """Copy src -> dst via a temp file, hashing on the way; the hash must equal the manifest's (else the file moved under us)."""
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    tmp = dst + ".publishtmp"
    h = hashlib.sha256()
    n = 0
    with open(src, "rb") as fi, open(tmp, "wb") as fo:
        while True:
            buf = fi.read(4 << 20)
            if not buf:
                break
            h.update(buf)
            fo.write(buf)
            n += len(buf)
    if n != ent["size"] or h.hexdigest() != ent["sha256"]:
        os.remove(tmp)
        raise RuntimeError("%s changed while publishing (size %d vs %d) - publish again" % (src, n, ent["size"]))
    st = os.stat(src)
    os.replace(tmp, dst)
    os.utime(dst, ns=(st.st_atime_ns, st.st_mtime_ns))
    return n


def check(root, pr):
    m = load(os.path.join(pr, "manifest.json"))
    if not m:
        print("no published manifest in %s" % pr)
        return 1
    drift = []
    for rel, ent in m["files"].items():
        p = os.path.join(root, *rel.split("/"))
        try:
            st = os.stat(p)
        except OSError:
            drift.append(("missing", rel))
            continue
        if st.st_size != ent["size"] or (ent.get("mtime_ns") and st.st_mtime_ns != ent["mtime_ns"]):
            drift.append(("changed", rel))
    missing_copies = [rel for rel in m["files"] if not os.path.isfile(os.path.join(pr, "files", *rel.split("/")))]
    print("published version %s: %d files, %s" % (m["version"], m["file_count"], pl.human(m["total_size"])))
    print("install vs published: %d file(s) differ (new files under the roots are only seen by a publish)" % len(drift))
    for kind, rel in drift[:20]:
        print("  %-8s %s" % (kind, rel))
    if len(drift) > 20:
        print("  ...")
    print("patch root copies missing: %d" % len(missing_copies))
    if drift:
        print("-> run publish_patch.py to ship these changes")
    return 1 if (drift or missing_copies) else 0


def sign_published(pr):
    """[delivery] sign manifest.json (+ unsigned history manifests) with the official key, when this PC has it."""
    if not os.path.isfile(dfi_sign.KEY_FILE):
        print("NOTE: no official signing key (%s) - manifest not signed; library-mode launchers will refuse it" % dfi_sign.KEY_FILE)
        return
    for p in dfi_sign.sign_base(pr, dfi_sign.load_key()):
        print("signed %s" % os.path.relpath(p, pr))


def main():
    # [2026-10-30] one publisher per client type: the 64-bit package has its own patch root, manifest rules and signature kind
    argv = sys.argv[1:]
    if "--client" in argv:
        i = argv.index("--client")
        kind = argv[i + 1] if i + 1 < len(argv) else ""
        rest = argv[:i] + argv[i + 2:]
        if kind == "x64":
            import publish_client64
            return publish_client64.main(rest)
        if kind != "x86":
            sys.exit("--client must be x86 (default) or x64")
        sys.argv = [sys.argv[0]] + rest
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default=DEFAULT_ROOT, help="the install to ship from (read only), default %(default)s")
    ap.add_argument("--patchroot", default=None, help=r"default 32bit\Client\Publish\patchroot")
    ap.add_argument("--version", default=None, help="version string (default 1048p-<yyyy.mm.dd>, then .2, .3 ... the same day)")
    ap.add_argument("--dry-run", action="store_true", help="list/count only; nothing hashed, copied or switched")
    ap.add_argument("--check", action="store_true", help="compare the install with the published manifest (size + mtime)")
    ap.add_argument("--force", action="store_true", help="publish a new version even when nothing changed")
    ap.add_argument("--server-host", default=None, help="write serverlist.json for this host")
    ap.add_argument("--server-port", type=int, default=21000)
    ap.add_argument("--server-name", default="Darkfall Infinite")
    ap.add_argument("--no-packs", action="store_true", help="do not build packs (launchers then download every file alone)")
    a = ap.parse_args()
    root = os.path.normpath(a.root)
    pr = os.path.normpath(a.patchroot or DEFAULT_PATCHROOT)
    if a.check:
        return check(root, pr)
    cur_path = os.path.join(pr, "manifest.json")
    old = load(cur_path)
    version = a.version or next_version(old and old.get("version"))
    if not all(c.isalnum() or c in "._-" for c in version):
        sys.exit("version must be filesystem-safe: %r" % version)
    if old and old.get("version") == version and not a.dry_run:
        sys.exit("version %s is already published - pass a new --version" % version)
    print("%s %s -> %s (from %s)" % ("DRY RUN" if a.dry_run else "publish", root, pr, (old or {}).get("version", "nothing")))
    if a.dry_run:
        r = subprocess.run(manifest_args(root, version, os.path.join(pr, "x.json"), dry=True), stdout=subprocess.PIPE,
                           stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
        print(r.stdout.strip()[-1500:])
        return r.returncode
    try:
        print("staged official extras: %s" % ", ".join(dfi_sign.stage_extras(root)))
    except (SystemExit, OSError, ImportError) as ex:
        print("WARNING: official extras not staged (%s) - the base ships without them" % ex)
    os.makedirs(os.path.join(pr, "history"), exist_ok=True)
    nxt = os.path.join(pr, "manifest.next.json")
    delta = os.path.join(pr, "history", "delta_%s.json" % version)
    t = time.time()
    r = subprocess.run(manifest_args(root, version, nxt, base=cur_path if old else None, delta=delta if old else None),
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
    if r.returncode != 0:
        print(r.stdout[-2000:])
        sys.exit("build_manifest.py failed")
    new = load(nxt)
    print("hashed in %.0f s: %d files, %s" % (time.time() - t, new["file_count"], pl.human(new["total_size"])))
    want_packs = not a.no_packs
    if old and same_content(old, new) and not a.force and (bool(old.get("packs")) == want_packs):
        os.remove(nxt)
        if os.path.isfile(delta):
            os.remove(delta)
        print("nothing changed since %s - no new version (use --force to publish anyway)" % old["version"])
        sign_published(pr)
        return 0
    # copy what is new or different into files\
    of = (old or {}).get("files", {})
    copied = nbytes = 0
    t = time.time()
    for rel, ent in sorted(new["files"].items()):
        dst = os.path.join(pr, "files", *rel.split("/"))
        o = of.get(rel)
        if o and o["sha256"] == ent["sha256"] and os.path.isfile(dst) and os.path.getsize(dst) == ent["size"]:
            continue
        nbytes += copy_checked(os.path.join(root, *rel.split("/")), dst, ent)
        copied += 1
        if copied % 5000 == 0:
            print("  copied %d files, %s" % (copied, pl.human(nbytes)))
    print("copied %d file(s), %s in %.0f s" % (copied, pl.human(nbytes), time.time() - t))
    # [1.1.1] packs of the small files (built from the hash-checked copies in files\), named by the signed manifest
    old_idx = dfi_packs.load_index_file(pr, (old or {}).get("packs"))
    if want_packs:
        t = time.time()
        idx, _new_packs = dfi_packs.build(new["files"], os.path.join(pr, "files"), os.path.join(pr, "packs"), old_idx)
        new["packs"] = dfi_packs.write_index(idx, os.path.join(pr, "packs"))
        pl.dump_manifest(new, nxt)
        print("packs: %d pack(s), %d members, %s, index %s in %.0f s" % (
            new["packs"]["count"], new["packs"]["members"], pl.human(new["packs"]["bytes"]), new["packs"]["index"], time.time() - t))
    else:
        idx = None
    # switch
    shutil.copyfile(nxt, os.path.join(pr, "history", "manifest_%s.json" % version))
    os.replace(nxt, cur_path)
    print("PUBLISHED %s: %d files, %s - launchers see it on their next status / UPDATE" % (
        version, new["file_count"], pl.human(new["total_size"])))
    # prune copies the manifest no longer lists
    removed = 0
    if old:
        for rel in set(of) - set(new["files"]):
            p = os.path.join(pr, "files", *rel.split("/"))
            if os.path.isfile(p):
                os.remove(p)
                removed += 1
    if removed:
        print("removed %d file(s) no longer shipped from files\\" % removed)
    # packs: keep the current and the previous index (a launcher that read the previous manifest may still be installing)
    n = dfi_packs.prune(os.path.join(pr, "packs"), [(new.get("packs"), idx), ((old or {}).get("packs"), old_idx)])
    if n:
        print("removed %d pack file(s) no longer referenced" % n)
    sign_published(pr)
    if a.server_host or not os.path.isfile(os.path.join(pr, "serverlist.json")):
        host = a.server_host or "127.0.0.1"
        with open(os.path.join(pr, "serverlist.json"), "w", encoding="utf-8") as f:
            json.dump([{"name": a.server_name, "host": host, "port": a.server_port,
                        "description": "Darkfall Online 1.0 private server"}], f, indent=1)
    return 0


if __name__ == "__main__":
    sys.exit(main())
