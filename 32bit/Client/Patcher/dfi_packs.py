r"""Darkfall Infinite - PACKS: small files of the official base bundled into a few big content-addressed files.

Why: a first install is ~100,000 files, 98 % of them under 1 MB. One request per file costs a round trip each, so the
install was bound by latency, not by the player's bandwidth. Packs turn ~98,000 small requests into ~120 big ones.

Layout in the patch root (served by the web gate under /patch/packs/, names checked against [0-9a-f]{64}):
  packs/<sha256>.pack          the member bytes back to back, no header (the pack's name = SHA-256 of its bytes)
  packs/index-<sha256>.json    the pack index: {"format": 1, "max_member": n, "packs": [{"sha256", "size",
                               "members": [[<member sha256>, <size>], ...]}]}; a member's offset = the sum of the sizes
                               before it. A pack may also hold members a newer manifest no longer lists (they are skipped).
The signed base manifest names the index ("packs": {"format": 1, "index": "packs/index-<sha>.json", "sha256", "size",
"count", "bytes", "members"}), so the index - and through it every pack member - is covered by the SAME Ed25519 signature:
the launcher checks the index against that SHA-256 and every member against the manifest's own SHA-256 before it enters the
store. Old launchers (1.1.0) and the install-folder patcher ignore the extra key and keep downloading files/<path>.

Publishing (publish_patch.py) re-uses the previous index: a pack whose members are still >= KEEP_RATIO of its bytes stays as
it is (same name, nothing to upload again); new / changed small files and the leftovers of dropped packs go into new packs.
Standard library only.
"""
import hashlib
import json
import os
import re

FORMAT = 1
MAX_MEMBER = 1 << 20           # files smaller than this go into packs
TARGET = 32 << 20              # pack size aimed for
KEEP_RATIO = 0.75              # an old pack stays while this share of its bytes is still listed
MAX_INDEX = 64 << 20
SHA_RE = re.compile(r"^[0-9a-f]{64}$")
INDEX_RE = re.compile(r"^packs/index-[0-9a-f]{64}\.json$")


class PackError(ValueError):
    pass


def pack_path(sha):
    return "packs/%s.pack" % sha


# ============================================================================================== publisher side
def _small(manifest_files, max_member):
    """{sha: (size, rel)} of the unique small files (the first path in sorted order names it)."""
    out = {}
    for rel in sorted(manifest_files):
        e = manifest_files[rel]
        if e["size"] < max_member and e["sha256"] not in out:
            out[e["sha256"]] = (e["size"], rel)
    return out


def build(manifest_files, files_dir, packs_dir, old_index=None, max_member=MAX_MEMBER, target=TARGET, keep_ratio=KEEP_RATIO,
          log=print):
    """Write the packs for manifest_files ({rel: {"size", "sha256"}}) reading the bodies from files_dir/<rel>.
    Returns (index dict, set of pack sha256 written new). Every member is hashed while it is packed."""
    os.makedirs(packs_dir, exist_ok=True)
    small = _small(manifest_files, max_member)
    packs, covered, new = [], set(), set()
    for p in (old_index or {}).get("packs", []):
        fp = os.path.join(packs_dir, p["sha256"] + ".pack")
        if not os.path.isfile(fp) or os.path.getsize(fp) != p["size"] or not p["size"]:
            continue
        live = [m for m in p["members"] if m[0] in small and m[0] not in covered]
        if sum(m[1] for m in live) >= keep_ratio * p["size"]:
            packs.append(p)
            covered.update(m[0] for m in live)
    kept = len(packs)
    todo = sorted((rel, sha, size) for sha, (size, rel) in small.items() if sha not in covered)
    cur, cur_bytes = [], 0

    def flush():
        h = hashlib.sha256()
        tmp = os.path.join(packs_dir, "pack.publishtmp")
        members = []
        with open(tmp, "wb") as out:
            for rel, sha, size in cur:
                with open(os.path.join(files_dir, *rel.split("/")), "rb") as f:
                    data = f.read()
                if len(data) != size or hashlib.sha256(data).hexdigest() != sha:
                    out.close()
                    os.remove(tmp)
                    raise PackError("%s does not match the manifest (changed while packing?) - publish again" % rel)
                out.write(data)
                h.update(data)
                members.append([sha, size])
        sha = h.hexdigest()
        dst = os.path.join(packs_dir, sha + ".pack")
        if os.path.isfile(dst) and os.path.getsize(dst) == cur_bytes:
            os.remove(tmp)
        else:
            os.replace(tmp, dst)
            new.add(sha)
        packs.append({"sha256": sha, "size": cur_bytes, "members": members})

    for rel, sha, size in todo:
        if cur and cur_bytes + size > target:
            flush()
            cur, cur_bytes = [], 0
        cur.append((rel, sha, size))
        cur_bytes += size
    if cur:
        flush()
    for p in packs:
        _offsets(p)
    index = {"format": FORMAT, "max_member": max_member, "packs": packs}
    log("packs: %d kept, %d new, %d total (%d small files, %.2f GB)" % (
        kept, len(packs) - kept, len(packs), len(small), sum(s for s, _r in small.values()) / 1e9))
    return index, new


def write_index(index, packs_dir):
    """Write the index content-addressed; returns the manifest's "packs" entry."""
    plain = {"format": index["format"], "max_member": index["max_member"],
             "packs": [{"sha256": p["sha256"], "size": p["size"], "members": p["members"]} for p in index["packs"]]}
    data = json.dumps(plain, separators=(",", ":"), sort_keys=True).encode("utf-8")
    sha = hashlib.sha256(data).hexdigest()
    p = os.path.join(packs_dir, "index-%s.json" % sha)
    if not os.path.isfile(p):
        with open(p + ".tmp", "wb") as f:
            f.write(data)
        os.replace(p + ".tmp", p)
    return {"format": FORMAT, "index": "packs/index-%s.json" % sha, "sha256": sha, "size": len(data),
            "count": len(index["packs"]), "bytes": sum(p["size"] for p in index["packs"]),
            "members": sum(len(p["members"]) for p in index["packs"])}


def prune(packs_dir, keep_indexes):
    """Delete pack files and indexes not referenced by any of keep_indexes (list of (entry, index dict)). Returns count."""
    keep = set()
    for ent, idx in keep_indexes:
        if ent:
            keep.add(os.path.basename(ent["index"]))
        for p in (idx or {}).get("packs", []):
            keep.add(p["sha256"] + ".pack")
    n = 0
    if os.path.isdir(packs_dir):
        for f in os.listdir(packs_dir):
            if (f.endswith(".pack") or (f.startswith("index-") and f.endswith(".json"))) and f not in keep:
                os.remove(os.path.join(packs_dir, f))
                n += 1
    return n


def load_index_file(patchroot, entry):
    if not entry:
        return None
    try:
        with open(os.path.join(patchroot, *entry["index"].split("/")), "rb") as f:
            return parse_index(f.read(), entry)
    except (OSError, PackError, KeyError, TypeError):
        return None


def verify_published(patchroot, manifest):
    """Problems ([] = fine) of the packs a manifest names: index hash, every pack's size + hash, members vs the manifest."""
    ent = manifest.get("packs")
    if not ent:
        return []
    probs = []
    try:
        with open(os.path.join(patchroot, *ent["index"].split("/")), "rb") as f:
            idx = parse_index(f.read(), ent)
    except (OSError, PackError, KeyError, TypeError) as ex:
        return ["pack index: %s" % ex]
    listed = {e["sha256"]: e["size"] for e in manifest["files"].values()}
    for p in idx["packs"]:
        fp = os.path.join(patchroot, "packs", p["sha256"] + ".pack")
        try:
            if os.path.getsize(fp) != p["size"]:
                probs.append("%s: size differs" % fp)
                continue
            h = hashlib.sha256()
            with open(fp, "rb") as f:
                for b in iter(lambda: f.read(1 << 20), b""):
                    h.update(b)
            if h.hexdigest() != p["sha256"]:
                probs.append("%s: SHA-256 differs" % fp)
        except OSError as ex:
            probs.append("%s: %s" % (fp, ex))
        for sha, size, _off in p["offsets"]:
            if sha in listed and listed[sha] != size:
                probs.append("pack %s member %s: size differs from the manifest" % (p["sha256"][:12], sha[:12]))
    return probs


# ============================================================================================== launcher side
def _offsets(p):
    """Adds "offsets": [(member sha, size, offset)]; raises PackError when the member sizes do not add up to the pack."""
    off, offs = 0, []
    for m in p["members"]:
        if not isinstance(m, list) or len(m) != 2 or not SHA_RE.match(str(m[0])) or not isinstance(m[1], int) or m[1] < 0:
            raise PackError("malformed pack member")
        offs.append((m[0], m[1], off))
        off += m[1]
    if off != p["size"]:
        raise PackError("pack %s: member sizes do not add up" % p["sha256"][:12])
    p["offsets"] = offs
    return p


def check_entry(ent):
    """The manifest's "packs" entry (from the SIGNED manifest) or None when absent / not understood (= no packs)."""
    if not isinstance(ent, dict) or ent.get("format") != FORMAT:
        return None
    if not INDEX_RE.match(str(ent.get("index", ""))) or not SHA_RE.match(str(ent.get("sha256", ""))):
        return None
    if not isinstance(ent.get("size"), int) or not 0 < ent["size"] <= MAX_INDEX:
        return None
    if ent["index"] != "packs/index-%s.json" % ent["sha256"]:
        return None
    return ent


def parse_index(data, entry):
    """The index bytes, checked against the signed entry (size + SHA-256) and for shape. Adds "offsets":
    [(member sha, size, offset)] to each pack. Raises PackError."""
    if len(data) != entry["size"] or hashlib.sha256(data).hexdigest() != entry["sha256"]:
        raise PackError("the pack index does not match the signed manifest")
    try:
        idx = json.loads(data.decode("utf-8"))
    except (UnicodeDecodeError, ValueError):
        raise PackError("the pack index is not JSON")
    if not isinstance(idx, dict) or idx.get("format") != FORMAT or not isinstance(idx.get("packs"), list):
        raise PackError("not a pack index")
    for p in idx["packs"]:
        if not isinstance(p, dict) or not SHA_RE.match(str(p.get("sha256", ""))) or not isinstance(p.get("size"), int) \
                or not isinstance(p.get("members"), list):
            raise PackError("malformed pack entry")
        _offsets(p)
    return idx


PLAN_MIN_TOTAL = 256           # packs only when at least this many small base files are missing (first install, big update)
PLAN_MIN_MEMBERS = 8           # ... and a pack holds at least this many of them
PLAN_MIN_DENSITY = 0.5         # ... making up at least half of the byte span fetched from it


def plan(idx, todo, min_total=None, min_members=None, min_density=None):
    """Which packs to fetch for todo ({sha: size} of missing BASE files). Returns [(pack, [(sha, size, off)...])]; members
    picked appear once. Packs only pay off for big missing sets (first install, a large update): below min_total missing
    small files nothing is packed, and a pack is used only when its needed members are >= min_density of the byte span."""
    min_total = PLAN_MIN_TOTAL if min_total is None else min_total
    min_members = PLAN_MIN_MEMBERS if min_members is None else min_members
    min_density = PLAN_MIN_DENSITY if min_density is None else min_density
    if idx is None:
        return []
    cand = {sha for sha, size in todo.items() if size < idx.get("max_member", MAX_MEMBER)}
    if len(cand) < min_total:
        return []
    out, taken = [], set()
    for p in idx["packs"]:
        need = [(sha, size, off) for sha, size, off in p["offsets"] if sha in cand and sha not in taken and todo[sha] == size]
        if len(need) < min_members:
            continue
        span = need[-1][2] + need[-1][1] - need[0][2]
        if sum(n[1] for n in need) < min_density * span:
            continue
        taken.update(n[0] for n in need)
        out.append((p, need))
    return out
