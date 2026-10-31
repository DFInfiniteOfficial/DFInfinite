r"""Darkfall Infinite DELIVERY - the shared rules for manifests, server content and signatures.

[launcher 1.1.8, 2026-10-23, Source/notes/server_identity.md] EVERY SERVER SIGNS ITS OWN FILES. A server's web gate signs its
content manifest (content/manifest.sig.json) with the server's own Ed25519 key, made automatically on its first start; that
manifest names the exact base manifest (SHA-256) the server runs. The launcher remembers each server's public key the first
time the player joins it (trust on first use, identity.py) and from then on accepts only that key; a change warns once.
No server is special: the owner's servers work the same way. The OFFICIAL key (OFFICIAL_PUBLIC_KEYS) signs only the owner's
own releases: the launcher's self-updates (its own identity) and the official base used for servers without a patch root.
Servers may ship anything (client code too): the old data-only rule (overlay_problem / xml_problem) is kept for the web gate
and old tools, the launcher only checks path safety (path_problem), sizes and every file's SHA-256.

Signature file (<manifest>.sig.json next to the signed JSON):
  {"format":"dfi-sig-1","alg":"ed25519","key_id":"<first 16 hex of sha256(public key)>","kind":"base-manifest" | "launcher" |
   "content-manifest","version":"...","sha256":"<sha256 of the signed file's exact bytes>","signed_at":"...","sig":"<128 hex>",
   "public":"<64 hex>" (since 1.1.8; older official signatures name the key only by key_id)}
  signed message = b"dfi-sig-1\nkind=<kind>\nversion=<version>\nsha256=<sha256>\n"
"""
import hashlib
import io
import json
import posixpath
import re
import time
import xml.etree.ElementTree as ET

import ed25519

# The owner's official signing key (public half). The private half lives in Source\server_host\secrets\official_signing_key.json
# (git-ignored; back it up offline). A rotated key is ADDED here (old launchers keep trusting the old one until they update).
OFFICIAL_PUBLIC_KEYS = [
    "370c6ba8e2f48cf1fe0f30d6080671e3ae1e2467c9df1a1b3764948c73cc8f24",
]

SIG_FORMAT = "dfi-sig-1"
CONTENT_FORMAT = "dfi-content-1"

DATA_ROOT = "data/dev/dfdata/"
DATA_DIRS = ("xml-files", "mesh", "texture", "collision", "audio", "level", "bitmap", "veg", "xml", "pathgraphs")
DENIED_SUBDIRS = ("data/dev/dfdata/xml-files/config/", "data/dev/dfdata/xml-files/shaders/")
DATA_EXTENSIONS = frozenset((
    "xml", "txt", "csv", "json",                                   # text data
    "dds", "tga", "bmp", "png", "jpg", "jpeg",                     # textures / images
    "wav", "ogg", "mp3",                                           # sound
    "sfm", "sfc", "sfv", "sfvm", "sftm", "sfam", "sfas", "sfk",    # engine meshes / animations / collision
    "lvl", "ter", "teq", "x",                                      # levels / terrain / DirectX meshes
))
DEVICE_NAMES = frozenset(["con", "prn", "aux", "nul"] + ["com%d" % i for i in range(1, 10)] + ["lpt%d" % i for i in range(1, 10)])
MAX_FILE = 256 * 1024 * 1024
MAX_FILES = 50000
MAX_TOTAL = 8 * 1024 * 1024 * 1024
MAX_XML = 32 * 1024 * 1024
_BAD_CHARS = re.compile(r'[\x00-\x1f\x7f\\:*?"<>|]')
SHA_RE = re.compile(r"^[0-9a-f]{64}$")


class Refused(ValueError):
    """A manifest is unusable or unsafe (message names the file and the reason)."""


# ============================================================================================== paths
def path_problem(rel):
    """'' when rel is a safe relative path (forward slashes), else the reason. Location rules are separate (overlay_problem)."""
    if not isinstance(rel, str) or not rel:
        return "empty path"
    if len(rel) > 240:
        return "path longer than 240 characters"
    if rel.startswith("/") or re.match(r"^[A-Za-z]:", rel):
        return "absolute path"
    if _BAD_CHARS.search(rel):
        return "forbidden character (backslash, ':', wildcard, quote or control character)"
    for part in rel.split("/"):
        if part in ("", ".", ".."):
            return "'..', '.' or an empty path part"
        if len(part) > 255:
            return "a name longer than 255 characters"
        if part.endswith((".", " ")) or part.startswith(" "):
            return "a name that starts with a space or ends with a dot or space"
        if part.split(".")[0].lower() in DEVICE_NAMES:
            return "a Windows device name (%s)" % part
    if posixpath.normpath(rel) != rel:
        return "not a normalised path"
    return ""


def overlay_problem(rel):
    """'' when a SERVER may ship this path (data only), else the reason."""
    why = path_problem(rel)
    if why:
        return why
    low = rel.lower()
    if not low.startswith(DATA_ROOT):
        return "outside the data folders (only %s<%s>/... is allowed; code and program folders are never accepted)" % (
            DATA_ROOT, "|".join(DATA_DIRS))
    top = low[len(DATA_ROOT):].split("/", 1)
    if len(top) < 2 or top[0] not in DATA_DIRS:
        return "not in an allowed data folder (%s)" % ", ".join(DATA_DIRS)
    for d in DENIED_SUBDIRS:
        if low.startswith(d):
            return "client configuration and shader folders are not accepted from servers"
    name = low.rsplit("/", 1)[-1]
    ext = name.rsplit(".", 1)[-1] if "." in name else ""
    if ext not in DATA_EXTENSIONS:
        return "file type '.%s' is not an accepted data type" % ext if ext else "a file without an extension"
    return ""


# ============================================================================================== XML guard
_DOTTED_OK = ("spenefett.",)
_BAD_TAGS = frozenset(("dynamic-proxy", "java-class", "java-method", "java-field", "jdk-proxy"))
_CLASS_ATTRS = ("class", "resolves-to", "defined-in", "serialization")


def xml_problem(data):
    """'' when this XML is plain game data, else the reason (DOCTYPE/entities, or something XStream would turn into a
    non-game Java object)."""
    if len(data) > MAX_XML:
        return "XML larger than %d MB" % (MAX_XML >> 20)
    low = data.lower()
    if b"<!doctype" in low or b"<!entity" in low:
        return "XML with a DOCTYPE / ENTITY declaration"
    try:
        it = ET.iterparse(io.BytesIO(data), events=("start",))
        for _ev, el in it:
            tag = el.tag
            if not isinstance(tag, str):
                continue
            if "}" in tag:
                tag = tag.split("}", 1)[1]
            if tag in _BAD_TAGS:
                return "XML element <%s> (would create a Java object)" % tag
            if "." in tag and not tag.startswith(_DOTTED_OK):
                return "XML element <%s> names a non-game Java class" % tag[:80]
            for k, v in el.attrib.items():
                k = k.split("}", 1)[-1]
                if k in ("resolves-to", "defined-in", "serialization"):
                    return "XML attribute %s=... (XStream class control)" % k
                if k == "class" and "." in v and not v.startswith(_DOTTED_OK):
                    return "XML attribute class=\"%s\" names a non-game Java class" % v[:80]
    except ET.ParseError as ex:
        return "XML does not parse (%s)" % ex
    return ""


def content_problem(rel, data):
    """Checks a downloaded overlay file's bytes (after the path / hash checks)."""
    if rel.lower().endswith(".xml"):
        return xml_problem(data)
    return ""


# ============================================================================================== manifests
def check_overlay_manifest(m):
    """Validates a server's /content/manifest.json. Returns {path: {"size","sha256"}}. Raises Refused for an unsafe path, a
    malformed entry or the limits (the whole server is then refused)."""
    if not isinstance(m, dict) or m.get("format") != CONTENT_FORMAT or not isinstance(m.get("files"), dict):
        raise Refused("the server's content list is not a Darkfall Infinite content manifest")
    files = m["files"]
    if len(files) > MAX_FILES:
        raise Refused("the server lists %d content files (max %d)" % (len(files), MAX_FILES))
    out, seen, total = {}, {}, 0
    for rel, ent in files.items():
        why = path_problem(rel)          # [1.1.8] any folder / file type; only path safety
        if why:
            raise Refused("%s: %s" % (rel[:200], why))
        if not isinstance(ent, dict) or not isinstance(ent.get("size"), int) or isinstance(ent.get("size"), bool) \
                or not 0 <= ent["size"] <= MAX_FILE or not isinstance(ent.get("sha256"), str) or not SHA_RE.match(ent["sha256"]):
            raise Refused("%s: bad size or sha256 (or larger than %d MB)" % (rel[:200], MAX_FILE >> 20))
        low = rel.lower()
        if low in seen:
            raise Refused("%s and %s differ only by upper / lower case" % (seen[low], rel))
        seen[low] = rel
        total += ent["size"]
        out[rel] = {"size": ent["size"], "sha256": ent["sha256"]}
    if total > MAX_TOTAL:
        raise Refused("the server's content is larger than %d GB" % (MAX_TOTAL >> 30))
    return out


def check_base_manifest(m):
    """The official base manifest (already signature-checked): {path: {"size","sha256"}}; paths must still be safe."""
    if not isinstance(m, dict) or not isinstance(m.get("files"), dict) or not m.get("version"):
        raise Refused("not a base manifest")
    out, seen = {}, {}
    for rel, ent in m["files"].items():
        why = path_problem(rel)
        if why:
            raise Refused("official manifest path %s: %s" % (rel[:200], why))
        low = rel.lower()                # [L2-10] NTFS is case-insensitive: a/x and A/x would land on one file
        if low in seen:
            raise Refused("official manifest: %s and %s differ only by upper / lower case" % (seen[low][:100], rel[:100]))
        seen[low] = rel
        if not isinstance(ent, dict) or not isinstance(ent.get("size"), int) or not SHA_RE.match(str(ent.get("sha256", ""))):
            raise Refused("official manifest entry %s is malformed" % rel[:200])
        out[rel] = {"size": ent["size"], "sha256": ent["sha256"]}
    return out


# ============================================================================================== signatures
def key_id(pub):
    return hashlib.sha256(pub).hexdigest()[:16]


def sig_message(kind, version, sha):
    return ("%s\nkind=%s\nversion=%s\nsha256=%s\n" % (SIG_FORMAT, kind, version, sha)).encode("utf-8")


def make_signature(seed, data, kind, version):
    pub = ed25519.public_key(seed)
    sha = hashlib.sha256(data).hexdigest()
    return {"format": SIG_FORMAT, "alg": "ed25519", "key_id": key_id(pub), "kind": kind, "version": version, "sha256": sha,
            "signed_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
            "sig": ed25519.sign(seed, sig_message(kind, version, sha)).hex(), "public": pub.hex()}


def verify_signed(data, sig, kind, keys=None):
    """data = the exact bytes of the signed JSON file; sig = its parsed .sig.json. Returns the signed version.
    Raises Refused when the signature is missing, from another key, for other bytes, or for another kind of file."""
    keys = [k for k in (keys if keys is not None else OFFICIAL_PUBLIC_KEYS) if k and not k.startswith("@")]
    if not keys:
        raise Refused("no signing key to check against")
    if not isinstance(sig, dict) or sig.get("format") != SIG_FORMAT or sig.get("alg") != "ed25519":
        raise Refused("the signature is missing or unreadable")
    if sig.get("kind") != kind:
        raise Refused("the signature is for a %s, not a %s" % (sig.get("kind"), kind))
    sha = hashlib.sha256(data).hexdigest()
    if sig.get("sha256") != sha:
        raise Refused("the signature does not match these bytes (changed after signing, or a newer file is being published)")
    try:
        raw = bytes.fromhex(str(sig.get("sig", "")))
    except ValueError:
        raise Refused("the signature is not hex")
    msg = sig_message(kind, str(sig.get("version", "")), sha)
    for k in keys:
        pub = bytes.fromhex(k)
        if ed25519.verify(pub, msg, raw):
            return str(sig.get("version", ""))
    raise Refused("the signature is not from the expected key (key id %s)" % str(sig.get("key_id"))[:16])


def signer_public(sig):
    """[1.1.8] The public key (64 hex) a signature names: its "public", else an official key matching its key_id; "" = none."""
    if not isinstance(sig, dict):
        return ""
    pub = str(sig.get("public") or "").lower()
    if SHA_RE.match(pub):
        return pub
    kid = str(sig.get("key_id") or "")
    for k in OFFICIAL_PUBLIC_KEYS:
        if k and key_id(bytes.fromhex(k)) == kid:
            return k
    return ""


def parse_json_bytes(data, what):
    try:
        return json.loads(data.decode("utf-8"))
    except (UnicodeDecodeError, ValueError):
        raise Refused("%s is not JSON" % what)
