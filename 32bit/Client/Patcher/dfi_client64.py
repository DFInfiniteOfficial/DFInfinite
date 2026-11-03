r"""Darkfall Infinite DELIVERY - the 64-bit client package (shared by the publisher and the launcher; design:
32bit\Client\Launcher\launcher_qt\DESIGN_64BIT.md).

A 64-bit server publishes ONE signed manifest in its patch root (the web gate's /patch/, exactly like the 32-bit base):
  manifest.json        format 1 (patchlib / build_manifest.py: files {path: size, sha256, chunks}, packs) PLUS
                         "client_type": "x64", "protocol": 64048, "package": "dfi-client64-1", "launch": {...} (below)
  manifest.sig.json    Ed25519, kind "client64-manifest", the OWNER'S official key (dfi_content.OFFICIAL_PUBLIC_KEYS).
                       Unlike the 32-bit base (1.1.8: a server may sign its own base), the 64-bit package is ALL client code
                       (exe, dll, jar, class), so the launcher only accepts the official signature - never a server key.
The paths mirror the workspace's 64bit folder, so the play folder is a small "64bit" tree:
  Client\...                         64bit\Client (Build\All\test1048.jar, Source\override_ui, data\dev\dfdata, data_trees_v1,
                                     rebuild64\toolchain\jdk8\jre, rebuild64\out\<native>\Release, rebuild64\out\java_*,
                                     rebuild64\out\assets*, rebuild64\dx11_dev\out*, rebuild64\config)
  UnityClient\Builds\<player>\...    the Unity mirror player (variant "modern" only)
The "launch" block says how to start it (all paths relative to the play folder, each checked here):
  {"java", "classpath": [...], "entry": [...], "jvm_args": [...], "natives", "sfbase", "cwd", "tmp", "reports",
   "writable": [...], "token", "env": {DF64_*: value}, "env_paths": {DF64_*: path},
   "variants": {"modern": {"title", "env", "env_paths", "files": [prefix, ...]}, "classic": {...}}}
A file under a variant's "files" prefixes belongs to that variant only; every other file is core (installed for any variant).
[1.2.1] VERSION FINGERPRINT (update speed only, not anti-cheat): beside the manifest the patch root carries
  history/manifest_fingerprint.json      {"format": "dfi-fingerprint-1", "package", "client_type", "version",
                                          "manifest_sha256": SHA-256 of the exact manifest.json bytes, "file_count", "total_size"}
  history/manifest_fingerprint.sig.json  Ed25519, kind "client64-fingerprint", the OFFICIAL key (like the manifest)
It sits in history/ because every web gate already serves /patch/history/manifest_*.json (ContentWeb.HISTORY): no server
change. A launcher (1.2.1+) fetches only this (< 1 KB) at PLAY; when it names the manifest it installed, a stat-only check of
the play folder is enough. Launchers before 1.2.1 never ask for it; a gate without it = the full check as before.
Standard library only.
"""
import json
import re

import dfi_content as DC

KIND = "client64-manifest"          # signature kind: never valid as a 32-bit "base-manifest" (and the other way round)
CLIENT_TYPE = "x64"
PACKAGE = "dfi-client64-1"
PROTOCOL = 64048                    # /api/status "client"."protocol" of a 64-bit server: launchers < 1.2 refuse it cleanly
VARIANTS = ("modern", "classic")    # 64-bit Modern = Java client + Unity mirror player; 64-bit Classic = the native renderer
DEFAULT_VARIANTS = ("modern",)      # [2026-10-30 owner] only Modern is offered (the Classic ocean is flat: an advantage)
TITLES = {"modern": "64-bit Modern", "classic": "64-bit Classic"}
ENTRY_CLASSES = frozenset(("spenefett.SFMainClient", "df64.VendorCompatMain"))
ENV_RE = re.compile(r"^DF64_[A-Z0-9_]{1,40}$")
ENV_VALUE_RE = re.compile(r"^[A-Za-z0-9 ._,:;+=-]{0,200}$")
# JVM options a package may ask for (heap, GC switches, the legacy sort); never agents, debuggers or class-path tricks
JVM_ARG_RE = re.compile(r"^-(Xm[sx]\d{1,6}[mMgG]|Xss\d{1,6}[kKmM]|XX:[-+][A-Za-z][A-Za-z0-9]{1,60}|"
                        r"XX:[A-Za-z][A-Za-z0-9]{1,60}=[A-Za-z0-9.]{1,20}|Djava\.util\.Arrays\.useLegacyMergeSort=true|"
                        r"Dfile\.encoding=[A-Za-z0-9-]{1,20}|Dsun\.java2d\.[a-z]{1,20}=(true|false))$")
TOKEN_RE = re.compile(r"^[A-Za-z0-9:._-]{1,40}$")


class Refused(DC.Refused):
    pass


# ---------------------------------------------------------------------------------------------- [1.2.1] version fingerprint
FP_KIND = "client64-fingerprint"    # signature kind: never valid for a manifest (and the other way round)
FP_FORMAT = "dfi-fingerprint-1"
FP_FILE = "history/manifest_fingerprint.json"
FP_SIG = "history/manifest_fingerprint.sig.json"
MAX_FP = 64 * 1024


def make_fingerprint(raw):
    """The fingerprint file's bytes for the manifest bytes raw (exactly what is published as manifest.json)."""
    import hashlib
    m = json.loads(raw.decode("utf-8"))
    d = {"format": FP_FORMAT, "package": PACKAGE, "client_type": CLIENT_TYPE, "version": str(m["version"]),
         "manifest_sha256": hashlib.sha256(raw).hexdigest(), "file_count": int(m.get("file_count") or len(m.get("files") or {})),
         "total_size": int(m.get("total_size") or 0)}
    return (json.dumps(d, indent=1, sort_keys=True) + "\n").encode("utf-8")


def check_fingerprint(data, sig, keys=None):
    """{"version", "manifest_sha256"} of a signed fingerprint (data = its exact bytes, sig = its parsed .sig.json).
    Raises Refused unless the OFFICIAL key signed exactly these bytes as a client64-fingerprint for the version they name."""
    signed = DC.verify_signed(data, sig, FP_KIND, keys)
    d = DC.parse_json_bytes(data, "the version fingerprint")
    if not isinstance(d, dict) or d.get("format") != FP_FORMAT or d.get("package") != PACKAGE or d.get("client_type") != CLIENT_TYPE:
        raise Refused("not a Darkfall Infinite 64-bit version fingerprint")
    sha = str(d.get("manifest_sha256") or "")
    if not DC.SHA_RE.match(sha):
        raise Refused("the version fingerprint names no manifest SHA-256")
    if str(d.get("version", "")) != signed or not signed:
        raise Refused("the version fingerprint's version (%s) is not the signed one (%s)" % (str(d.get("version"))[:60], signed[:60]))
    return {"version": signed, "manifest_sha256": sha}


def _rel(v, what):
    if not isinstance(v, str):
        raise Refused("launch %s: not a path" % what)
    why = DC.path_problem(v.rstrip("/"))
    if why:
        raise Refused("launch %s %r: %s" % (what, v[:100], why))
    return v.rstrip("/")


def _has_file_under(files, prefix):
    p = prefix + "/"
    return any(rel.startswith(p) for rel in files)


def _env(d, what, files=None):
    if not isinstance(d, dict):
        raise Refused("launch %s: not a map" % what)
    out = {}
    for k, v in d.items():
        if not isinstance(k, str) or not ENV_RE.match(k):
            raise Refused("launch %s: %r is not a DF64_ variable" % (what, str(k)[:60]))
        if files is None:
            if not isinstance(v, str) or not ENV_VALUE_RE.match(v):
                raise Refused("launch %s %s: value not accepted" % (what, k))
            out[k] = v
        else:
            r = _rel(v, "%s %s" % (what, k))
            if r not in files and not _has_file_under(files, r):
                raise Refused("launch %s %s: %s is not in the package" % (what, k, r))
            out[k] = r
    return out


def check_launch(m, files):
    """The manifest's launch block, validated against its own file list ({path: entry}). Returns a clean copy.
    Raises Refused when anything points outside the package or asks for something a launcher never runs."""
    if not isinstance(m, dict) or m.get("client_type") != CLIENT_TYPE or m.get("package") != PACKAGE:
        raise Refused("not a Darkfall Infinite 64-bit client package")
    la = m.get("launch")
    if not isinstance(la, dict):
        raise Refused("the 64-bit package has no launch description")
    out = {}
    java = _rel(la.get("java"), "java")
    if java not in files or not java.lower().endswith("/java.exe"):
        raise Refused("launch java: %s is not a java.exe of the package" % java)
    out["java"] = java
    cp = la.get("classpath")
    if not isinstance(cp, list) or not cp or len(cp) > 16:
        raise Refused("launch classpath: 1 to 16 entries")
    out["classpath"] = []
    for e in cp:
        r = _rel(e, "classpath entry")
        if r not in files and not _has_file_under(files, r):
            raise Refused("launch classpath entry %s is not in the package" % r)
        out["classpath"].append(r)
    entry = la.get("entry")
    if not isinstance(entry, list) or not entry or len(entry) > 2 or any(e not in ENTRY_CLASSES for e in entry):
        raise Refused("launch entry: only %s" % ", ".join(sorted(ENTRY_CLASSES)))
    out["entry"] = list(entry)
    args = la.get("jvm_args") or []
    if not isinstance(args, list) or len(args) > 16 or any(not isinstance(a, str) or not JVM_ARG_RE.match(a) for a in args):
        raise Refused("launch jvm_args: an option outside the accepted set")
    out["jvm_args"] = list(args)
    for k in ("natives", "sfbase", "cwd"):
        r = _rel(la.get(k), k)
        if not _has_file_under(files, r):
            raise Refused("launch %s: no package files under %s" % (k, r))
        out[k] = r
    if not any(rel.startswith(out["natives"] + "/") and rel.lower().endswith("/sfmiddleware.dll") for rel in files):
        raise Refused("launch natives: no SFMiddleWare.dll in %s" % out["natives"])
    for k in ("tmp", "reports"):
        out[k] = _rel(la.get(k), k)
    out["writable"] = [_rel(w, "writable") for w in (la.get("writable") or [])][:8]
    tok = la.get("token") or "df64"
    if not isinstance(tok, str) or not TOKEN_RE.match(tok):
        raise Refused("launch token not accepted")
    out["token"] = tok
    out["env"] = _env(la.get("env") or {}, "env")
    out["env_paths"] = _env(la.get("env_paths") or {}, "env_paths", files)
    vs = la.get("variants")
    if not isinstance(vs, dict) or not vs:
        raise Refused("launch variants missing")
    out["variants"] = {}
    for name, v in vs.items():
        if name not in VARIANTS or not isinstance(v, dict):
            raise Refused("launch variant %r unknown" % str(name)[:40])
        prefixes = []
        for p in v.get("files") or []:
            r = _rel(p, "variant %s files" % name)
            prefixes.append(r + "/")
        # [2026-10-30] each variant may bring its own natives (Modern native_unityNN, Classic native_display)
        nat = _rel(v.get("natives"), "variant %s natives" % name) if v.get("natives") else out["natives"]
        if not any(rel.startswith(nat + "/") and rel.lower().endswith("/sfmiddleware.dll") for rel in files):
            raise Refused("variant %s natives: no SFMiddleWare.dll in %s" % (name, nat))
        out["variants"][name] = {"title": str(v.get("title") or TITLES[name])[:40], "env": _env(v.get("env") or {}, name + " env"),
                                 "env_paths": _env(v.get("env_paths") or {}, name + " env_paths", files), "files": prefixes,
                                 "natives": nat}
    return out


def variant_of(rel, launch):
    """The variant a package file belongs to ("" = core: every variant needs it)."""
    for name, v in launch["variants"].items():
        if any(rel.startswith(p) for p in v["files"]):
            return name
    return ""


def files_for(files, launch, variant):
    """{path: entry} a play folder of this variant holds: core + that variant's own files."""
    return dict((rel, e) for rel, e in files.items() if variant_of(rel, launch) in ("", variant))


def requirement_from_manifest(raw, allowed=DEFAULT_VARIANTS):
    """The /api/status "client" block a 64-bit server sends for its patch root manifest bytes raw (the web gate's
    AccountWeb.clientRequirement does the same in Java). allowed = the server's clients64= option."""
    import hashlib
    m = json.loads(raw.decode("utf-8"))
    offered = [v for v in VARIANTS if v in ((m.get("launch") or {}).get("variants") or {}) and v in allowed]
    return {"protocol": PROTOCOL, "delivery": 2, "base": str(m.get("version", "")), "base_sha256": hashlib.sha256(raw).hexdigest(),
            "type": CLIENT_TYPE, "clients": offered}
