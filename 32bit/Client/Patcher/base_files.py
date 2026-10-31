r"""Darkfall Infinite - make a server's BASE FILE LIST (server_content\BASE_FILES.json): which files of the signed official base
its players need. Launcher 1.1.7+ then downloads only those into that server's play folder (Source/notes/delivery_v2.md).

    python -I base_files.py zone  --content <server_content> [--manifest <patchroot\manifest.json>] [--keep-radius 1] [--write]
    python -I base_files.py sea   --content <server_content> [--manifest <patchroot\manifest.json>] [--keep-radius 1] [--write]
    python -I base_files.py trace --content <server_content> --trace <files.txt|procmon.csv> [--manifest ...] [--write]
    python -I base_files.py size  --content <server_content> [--manifest ...]       (what a player of that server downloads)

zone   (the arena, 2026-10-23) The server's own client zones.xml lists the levels of the world zone "full_agon" (the arena: only
       x27.lvl). The client loads the levels of that list, and a tile's terrain comes with its level (the stock sea tile p01
       has a level and NO terrain files), so the terrain pieces of every tile NOT in that list are left out (mesh\terrain_<t>*,
       collision\partial\terrain_<t>*, veg\terrain_<t>*), except tiles within --keep-radius of a listed one. Everything
       else stays (objects, textures, sounds, levels, XML): any item / spell / creature the server sends has its files.
       Measured for the arena: 9.60 GB -> 5.46 GB. NOT yet proven with a real client (see delivery_v2.md); a client that
       closes right after starting makes launcher 1.1.7 fall back to the whole base for that server by itself.
sea    (conservative; an arena that turns tiles into sea) Tiles this server's own content turns into plain sea (its level\<tile>.lvl is a stock sea-tile
       layout, like the shipped p01, which has NO terrain files at all) need none of the base's terrain pieces of that tile:
       mesh\terrain_<tile>*, collision\partial\terrain_<tile>*, veg\terrain_<tile>*. Those are left out (mode "exclude").
       Tiles within --keep-radius of a tile the server builds on (non-sea content level, e.g. the arena tile x27) are kept
       whole. Nothing else is left out: object meshes, textures, sounds, levels and every XML stay, so any item, spell,
       creature or effect the server can send still has its files.
trace  (aggressive, needs a real client run) Every data\dev\dfdata\ file a recorded client opened (a Process Monitor CSV /
       any text with one path per line) + the always-kept folders -> mode "include". Only use a trace of a COMPLETE session
       (login, every place the server lets players go, every UI window) - a file the trace missed is then missing in game.
size   Prints full base vs this server's download (base files kept + its own content), and the store sharing with the main
       server. Without --write nothing is written. Standard library only.
"""
import argparse
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
DEF_MANIFEST = os.path.normpath(os.path.join(HERE, "..", "Publish", "patchroot", "manifest.json"))   # Client\Publish\patchroot
DATA = "data/dev/dfdata/"
# the launcher keeps these whole whatever the list says (delivery.ALWAYS); listed here so "size" counts the same way
ALWAYS = ("data/dev/dfdata/xml-files/", "data/dev/dfdata/xml/", "data/dev/dfdata/classes/", "data/dev/dfdata/bitmap/")
TILE = re.compile(r"^([a-z]{1,2})(\d{2})$")
SEA_LEVEL_MAX = 1024          # a stock sea tile's level is ~242 bytes; a tile with objects / terrain is tens of KB


def load_manifest(p):
    with open(p, "r", encoding="utf-8") as f:
        m = json.load(f)
    return m["version"], {k: v for k, v in m["files"].items()}


def content_files(content):
    out = {}
    for dp, _dn, fns in os.walk(content):
        for fn in fns:
            full = os.path.join(dp, fn)
            rel = os.path.relpath(full, content).replace(os.sep, "/")
            if rel.startswith(DATA):
                out[rel] = os.path.getsize(full)
    return out


def col_index(letters):
    n = 0
    for ch in letters:
        n = n * 26 + (ord(ch) - 96)
    return n


def tile_xy(t):
    m = TILE.match(t)
    return (col_index(m.group(1)), int(m.group(2))) if m else None


def sea_tiles(content):
    """(tiles this content makes plain sea, tiles it builds on) from its level/<tile>.lvl files."""
    sea, built = set(), set()
    lv = os.path.join(content, *DATA.split("/"), "level")
    if not os.path.isdir(lv):
        return sea, built
    for fn in os.listdir(lv):
        base, ext = os.path.splitext(fn.lower())
        if ext != ".lvl" or not TILE.match(base):
            continue
        size = os.path.getsize(os.path.join(lv, fn))
        full = os.path.join(lv, "full", base + "_full.lvl")
        full_size = os.path.getsize(full) if os.path.isfile(full) else 0
        (sea if size <= SEA_LEVEL_MAX and full_size <= SEA_LEVEL_MAX else built).add(base)
    return sea, built


def terrain_tile(rel):
    """The tile of a base file that is part of that tile's TERRAIN (mesh/collision/veg terrain_<tile>...), else None."""
    low = rel.lower()
    for pre in ("data/dev/dfdata/mesh/terrain_", "data/dev/dfdata/collision/partial/terrain_", "data/dev/dfdata/veg/terrain_"):
        if low.startswith(pre):
            m = re.match(r"([a-z]{1,2}\d{2})(?=[_.])", low[len(pre):])
            return m.group(1) if m else None
    return None


def make_sea(files, content, radius, far=0):
    sea, built = sea_tiles(content)
    keep = set()
    for t in built:
        xy = tile_xy(t)
        for s in sea:
            sxy = tile_xy(s)
            if xy and sxy and abs(xy[0] - sxy[0]) <= radius and abs(xy[1] - sxy[1]) <= radius:
                keep.add(s)
    drop = sea - keep
    nfar = 0
    if far > 0:                 # AGGRESSIVE (needs a real client test): also every terrain tile farther than `far` tiles
        bxy = [tile_xy(t) for t in built if tile_xy(t)]
        for rel in files:
            t = terrain_tile(rel)
            xy = tile_xy(t) if t else None
            if xy and t not in drop and all(max(abs(xy[0] - b[0]), abs(xy[1] - b[1])) > far for b in bxy):
                drop.add(t)
                nfar += 1
    paths = sorted(rel for rel in files if terrain_tile(rel) in drop)
    note = ("sea profile: terrain of %d tiles this server turns into open sea left out (%d kept within %d tile(s) of its "
            "%d built tile(s): %s)" % (len(sea - keep), len(keep), radius, len(built), ",".join(sorted(built))[:200]))
    if far > 0:
        note += "; AGGRESSIVE: also the terrain of every tile farther than %d tiles (%d more tiles)" % (far, len(drop) - len(sea - keep))
    return {"format": 1, "mode": "exclude", "note": note, "paths": paths}


def zone_tiles(content, zone="full_agon"):
    """The tiles whose levels the content's client zones.xml lists in zone (None: the content has no zones.xml)."""
    p = os.path.join(content, *DATA.split("/"), "xml-files", "zones", "zones.xml")
    if not os.path.isfile(p):
        return None
    with open(p, "r", encoding="utf-8", errors="replace") as f:
        t = f.read()
    m = re.search(r'<Zone\s+Name="%s"\s*>(.*?)</Zone>' % re.escape(zone), t, re.S)
    if not m:
        return None
    out = set()
    for fn in re.findall(r'<Level\s+Filename="([^"]+)"', re.sub(r"<!--.*?-->", "", m.group(1), flags=re.S)):
        b = os.path.splitext(os.path.basename(fn.replace("\\", "/")).lower())[0]
        b = re.sub(r"_(empty|full)$", "", b)
        if TILE.match(b):
            out.add(b)
    return out


def make_zone(files, content, radius):
    listed = zone_tiles(content)
    if not listed:
        sys.exit("zone profile: no full_agon level list in %s (the server's client zones.xml) - nothing to decide on" % content)
    xy = [tile_xy(t) for t in listed]
    drop = set()
    for rel in files:
        t = terrain_tile(rel)
        txy = tile_xy(t) if t else None
        if txy and t not in listed and all(max(abs(txy[0] - b[0]), abs(txy[1] - b[1])) > radius for b in xy):
            drop.add(t)
    paths = sorted(rel for rel in files if terrain_tile(rel) in drop)
    note = ("zone profile: the client zone full_agon lists %d level(s) (%s); the terrain of %d other tiles is left out "
            "(tiles within %d of a listed one kept)" % (len(listed), ",".join(sorted(listed))[:120], len(drop), radius))
    return {"format": 1, "mode": "exclude", "note": note, "paths": paths}


def make_trace(files, trace):
    seen = set()
    low_map = {k.lower(): k for k in files}
    with open(trace, "r", encoding="utf-8", errors="replace") as f:
        for line in f:
            l = line.replace("\\", "/").lower()
            i = l.find(DATA)
            while i >= 0:
                tail = re.match(r"[^\",\r\n]+", l[i:])
                if tail:
                    cand = tail.group(0).strip()
                    if cand in low_map:
                        seen.add(low_map[cand])
                i = l.find(DATA, i + 1)
    paths = sorted(seen)
    return {"format": 1, "mode": "include", "note": "trace profile: %d data files a recorded client opened (%s)"
            % (len(paths), os.path.basename(trace)), "paths": paths}


def needed(lst, rel):
    if lst is None or not rel.startswith(DATA) or rel.startswith(ALWAYS) or rel.startswith("data/dev/dfdata/xml-files/config/"):
        return True
    exact = lst["_exact"]
    dirs = lst["_dirs"]
    listed = rel in exact or (bool(dirs) and rel.startswith(dirs))
    return not listed if lst["mode"] == "exclude" else listed


def size_report(files, content, lst):
    if lst is not None:
        lst = dict(lst, _exact=set(p for p in lst["paths"] if not p.endswith("/")), _dirs=tuple(p for p in lst["paths"] if p.endswith("/")))
    cf = content_files(content) if content else {}
    full = sum(v["size"] for v in files.values())
    kept = {k: v for k, v in files.items() if needed(lst, k) and k not in cf}
    kb = sum(v["size"] for v in kept.values())
    shas = set(v["sha256"] for v in kept.values())
    out = {"base_files": len(files), "base_bytes": full, "kept_files": len(kept), "kept_bytes": kb,
           "content_files": len(cf), "content_bytes": sum(cf.values()), "unique_objects": len(shas),
           "download_bytes": kb + sum(cf.values()), "left_out_bytes": full - kb}
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("profile", choices=("zone", "sea", "trace", "size"))
    ap.add_argument("--content", required=True, help="the server's server_content folder (data laid out like the install)")
    ap.add_argument("--manifest", default=DEF_MANIFEST, help="the signed official base manifest (default %(default)s)")
    ap.add_argument("--keep-radius", type=int, default=1, help="sea profile: keep tiles this close to a built tile (default 1)")
    ap.add_argument("--far", type=int, default=0, help="sea profile, AGGRESSIVE: also leave out the terrain of tiles farther "
                    "than this many tiles from a built tile (0 = off; needs a real client test)")
    ap.add_argument("--trace", help="trace profile: recorded file list / Process Monitor CSV")
    ap.add_argument("--write", action="store_true", help="write <content>\\BASE_FILES.json (else only print)")
    a = ap.parse_args()
    version, files = load_manifest(a.manifest)
    if a.profile == "size":
        p = os.path.join(a.content, "BASE_FILES.json")
        lst = json.load(open(p, encoding="utf-8")) if os.path.isfile(p) else None
        r = size_report(files, a.content, lst)
        r["base"] = version
        r["list"] = (lst or {}).get("note", "none")
        print(json.dumps(r, indent=1))
        return 0
    if a.profile == "zone":
        lst = make_zone(files, a.content, a.keep_radius)
    elif a.profile == "sea":
        lst = make_sea(files, a.content, a.keep_radius, a.far)
    else:
        lst = make_trace(files, a.trace)
    lst["base"] = version
    r = size_report(files, a.content, lst)
    print(lst["note"])
    print("entries %d; base %s: %.2f GB in %d files -> this server's players download %.2f GB (%d base files kept + %d own files)"
          % (len(lst["paths"]), version, r["base_bytes"] / 1e9, r["base_files"], r["download_bytes"] / 1e9, r["kept_files"],
             r["content_files"]))
    if a.write:
        out = os.path.join(a.content, "BASE_FILES.json")
        with open(out + ".tmp", "w", encoding="utf-8", newline="\n") as f:
            json.dump(lst, f, indent=0, sort_keys=True)
        os.replace(out + ".tmp", out)
        print("wrote %s (touch RELOAD in the content folder so the gate publishes it)" % out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
