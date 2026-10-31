r"""Darkfall Infinite - build the ARENA server's data from the main game's data + the arena pieces (2026-10-23).

    python -I 32bit\Server\tools\arena\build_arena_data.py [--main DIR] [--pieces DIR] [--out DIR]

The arena ("The Black Ring", game mode, arena-only profile) was prototyped in the map lab; nothing of the lab is read here.
This tool takes the CURRENT main data (default 32bit\Client\Game\data\dev\dfdata) and lays the arena on top of it, so the arena
server and its players' clients run the same data as the main game except for the arena itself (every file and why:
Source\notes\arena_data_diff.md):

  out\server\dfdata\...            files to copy over the arena server's own data copy (data\dev\dfdata)
  out\server\delete.txt            files to delete from that copy (x27's island terrain + collision: the arena's x27 is sea)
  out\server\arena_mode.properties the game mode's config (DfArena reads it; goes to <root>\data\arena_mode.properties)
  out\content\data\dev\dfdata\...  the CLIENT data the arena server publishes (server_content = data-only channel): x27 (sea + the
                                   arena), its empty level and world-map tile, zones.xml with full_agon = x27 only, the arena's
                                   fires, x27's island spawnpoints left out, the full-set tokens, the stall / shop / token files
  out\manifest.json                every file with its SHA-256

Inputs:
  data\arena_map\ (Source\tools\arena\arena_map.py build)   level\x27.lvl, blocks\dynamic_objects_effects.955.xml
  Source\tools\arena\x27\                                   empty\x27_empty.lvl, map16384\x27.dds (audited copies, see arena_map.py)
  --pieces (default Source\server_host\arena\data, the game mode's pieces, owned by the arena server code):
    blocks\resourcetree.nodes.xml              the 12 full-set token nodes (children of r_Misc Loot)
    blocks\resourceattributeinfo.add.xml       their attribute rows (weight 0.1, display name)
    new\xml-files\...                          new files (stalls, shop inventories, token resources)
    arena_mode.properties
  (the pieces' level\, blocks\*.955.xml, removed_tiles.json and server_delete.txt are not used any more)
Standard library only.
"""
import argparse
import hashlib
import json
import os
import re
import shutil
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = str(dfi.GAME32)   # game install root (data)
DEF_MAIN = os.path.join(ROOT, "data", "dev", "dfdata")
DEF_PIECES = os.path.join(str(dfi.DFHOST), "arena", "data")
DEF_OUT = os.path.join(ROOT, "data", "arena_build")
# [arena rev 2 2026-10-24] the arena's stones and vendors are NOT zone objects any more: DfArena creates them at run time from
# arena_mode.properties (GMs move them in game with !arena place), so only the fires and portals of level 955 stay here.
ZONE_FILES = ["dynamic_objects_effects.xml", "dynamic_objects_portals.xml"]
# [arena map 2026-10-24] the arena MAP comes from Source/tools/arena/arena_map.py (data/arena_map, built from the audited copy of
# the lab's x27 in Source/tools/arena/x27/): level x27.lvl + the fires block. The lab's pad portals (to Heart of Eanna, which an
# x27-only world does not have) are not built any more, so the portals block of the pieces is NOT used (MAP_ZONE_FILES).
# Nothing else of the lab's map is shipped: no sea tiles of the island removal, no level/full, no other tile.
DEF_MAP = os.path.join(ROOT, "data", "arena_map")
X27_DIR = os.path.join(HERE, "x27")
MAP_ZONE_FILES = ["dynamic_objects_effects.xml"]
MAP_FILES = {   # overlay path -> source (client AND server)
    "level/x27.lvl": os.path.join(DEF_MAP, "level", "x27.lvl"),
    "level/empty/x27_empty.lvl": os.path.join(X27_DIR, "empty", "x27_empty.lvl"),
    "texture/dds/gui/map/world/16384/x27.dds": os.path.join(X27_DIR, "map16384", "x27.dds"),
}
# x27's island terrain + its collision: left out of the arena SERVER's ground model (the arena's x27 is sea)
SERVER_DELETE = ["mesh/terrain_x27.ter", "mesh/terrain_x27_edit.sftm",
                 "collision/partial/terrain_x27.static.sfaabbtreecollisionscheme.sfc"]
LAB_ZONE_FILES = ["dynamic_objects_bindstones.xml", "dynamic_objects_effects.xml", "dynamic_objects_vendors.xml",
                  "dynamic_objects_portals.xml"]
LEVEL_ID = 955
CONFIGS = ["configuration_server_dfhost.xml", "configuration_server_dfhost_gld.xml",
           "configuration_server_dfhost_webgate.xml", "configuration_server_dfhost_ai_full_agon.xml"]


def rd(p):
    with open(p, "r", encoding="utf-8", newline="") as f:
        return f.read()


def wr(p, text):
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8", newline="") as f:
        f.write(text)


def sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def level_block(text, lid):
    """the <Level> ... </Level> element (with its leading indentation and trailing newline) of level lid, or None"""
    for m in re.finditer(r"[ \t]*<Level>\s*<Guid>\s*<SFInteger Value=\"(\d+)\"", text):
        if int(m.group(1)) != lid:
            continue
        end = text.index("</Level>", m.end()) + len("</Level>")
        if text[end:end + 2] == "\r\n":
            end += 2
        elif text[end:end + 1] == "\n":
            end += 1
        return text[m.start():end]
    return None


def eol_at(text, i):
    """the line ending used by the line before position i"""
    j = text.rfind("\n", 0, i)
    return "\r\n" if j > 0 and text[j - 1] == "\r" else "\n"


def with_eol(block, eol):
    return block.replace("\r\n", "\n").replace("\n", eol)


def inserted(base, final):
    """final = base + one contiguous insertion: (offset in base, inserted text)"""
    p = 0
    n = min(len(base), len(final))
    while p < n and base[p] == final[p]:
        p += 1
    s = 0
    while s < len(base) - p and base[len(base) - 1 - s] == final[len(final) - 1 - s]:
        s += 1
    ins = final[p:len(final) - s]
    if base[:p] + ins + base[p:] != final:
        raise SystemExit("not a single insertion")
    return p, ins


# ============================================================================================ import from the lab (once)

def import_lab(pieces):
    """[arena map 2026-10-24] RETIRED: the one-time import from the map lab (2026-10-23) also brought the lab's island-removal
    sea tiles and the lab's x27. The map now comes from Source/tools/arena/arena_map.py; the game-mode pieces in --pieces are
    maintained in the repo. Nothing here reads the map lab any more."""
    raise SystemExit("--import-lab is retired (see Source/notes/arena_data_diff.md)")


# ============================================================================================ build

def build(main, pieces, out):
    if os.path.isdir(out):
        shutil.rmtree(out)
    srv = os.path.join(out, "server", "dfdata")
    cli = os.path.join(out, "content", "data", "dev", "dfdata")
    both = []   # rel paths written for client AND server

    def put(rel, text=None, src=None):
        for base in (srv, cli):
            p = os.path.join(base, rel)
            os.makedirs(os.path.dirname(p), exist_ok=True)
            if src:
                shutil.copyfile(src, p)
            else:
                wr(p, text)
        both.append(rel)

    # 1. the arena map: x27 (sea + the arena), its empty level, its world-map tile (Source/tools/arena/arena_map.py)
    lv = 0
    for rel, src in MAP_FILES.items():
        if not os.path.isfile(src):
            raise SystemExit("missing %s - run Source/tools/arena/arena_map.py build first" % src)
        put(rel, src=src)
        lv += 1
    # 2. the arena's <Level> blocks in the zone object files (the fires, from data/arena_map/blocks)
    for z in MAP_ZONE_FILES:
        rel = "xml-files/zones/" + z
        t = rd(os.path.join(main, rel))
        if level_block(t, LEVEL_ID) is not None:
            raise SystemExit("the main %s already has a level %d block" % (z, LEVEL_ID))
        i = t.rindex("</SFLevelInfoFile>")
        put(rel, t[:i] + with_eol(rd(os.path.join(DEF_MAP, "blocks", z.replace(".xml", ".955.xml"))), eol_at(t, i)) + t[i:])
    # 2b. the main x27's island monsters (dynamic_objects_spawnpoints.xml, level 955: x27_spawns_01..04) are not arena objects
    rel = "xml-files/zones/dynamic_objects_spawnpoints.xml"
    t = rd(os.path.join(main, rel))
    b955 = level_block(t, LEVEL_ID)
    # [arena v1.1 2026-10-24] instead: the ring's own spawnpoint x27_arena_ring (0 monsters) so the AI node loads the ring's
    # navmesh (nm_x27_arena_ring, server_new/pathgraphs_generated) - the monsters of the Champion Spawn / "Random monsters"
    ring = os.path.join(pieces, "blocks", "dynamic_objects_spawnpoints.955.xml")
    if os.path.isfile(ring):
        t2 = t.replace(b955, "", 1) if b955 is not None else t
        # inside the last <Group> when the file has groups (the game reads only the groups' levels then: bva.b(Node))
        i = t2.rindex("</Group>") if "</Group>" in t2 else t2.rindex("</SFLevelInfoFile>")
        i = t2.rindex("\n", 0, i) + 1
        blk = "".join(("  " + l) if l.strip() else l for l in rd(ring).splitlines(True)) if "</Group>" in t2 else rd(ring)
        wr(os.path.join(srv, rel), t2[:i] + with_eol(blk, eol_at(t2, i)) + t2[i:])
    elif b955 is not None:
        wr(os.path.join(srv, rel), t.replace(b955, "", 1))   # server only: the client never reads spawnpoints
    # server-only new files (the ring spawnpoint's description + navmesh)
    sn = os.path.join(pieces, "server_new")
    for dp, _, fs in os.walk(sn):
        for f in fs:
            src = os.path.join(dp, f)
            rel2 = os.path.relpath(src, sn).replace("\\", "/")
            if os.path.exists(os.path.join(main, rel2)):
                raise SystemExit("the main data already has " + rel2)
            dst = os.path.join(srv, rel2)
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            shutil.copyfile(src, dst)
    # 3. the full-set tokens: resource tree nodes (first children of r_Misc Loot) + attribute rows
    rel = "xml-files/gamelogicinfo/resourcetree.xml"
    t = rd(os.path.join(main, rel))
    nodes = rd(os.path.join(pieces, "blocks", "resourcetree.nodes.xml"))
    tokens = re.findall(r"<SFString Value=\"(r_Full Set [^\"]+)\"", nodes)
    if any(('"%s"' % x) in t for x in tokens):
        raise SystemExit("the main resource tree already has the arena tokens")
    a = t.index('<SFString Value="r_Misc Loot" />')
    j = t.index("\n", t.index("</SFTargetingIconFileName>", a)) + 1
    put(rel, t[:j] + with_eol(nodes, eol_at(t, j)) + t[j:])
    rel = "xml-files/common/crafting/resourceattributeinfo.xml"
    t = rd(os.path.join(main, rel))
    i = t.rindex("</XML>")
    put(rel, t[:i] + with_eol(rd(os.path.join(pieces, "blocks", "resourceattributeinfo.add.xml")), eol_at(t, i)) + t[i:])
    # 4. new files
    nw = 0
    for dp, _, fs in os.walk(os.path.join(pieces, "new")):
        for f in fs:
            src = os.path.join(dp, f)
            rel = os.path.relpath(src, os.path.join(pieces, "new")).replace("\\", "/")
            if os.path.exists(os.path.join(main, rel)):
                raise SystemExit("the main data already has " + rel)
            if "/shop inventory/" in rel:
                # a stall row whose item the main data does not have (the lab's own "Grave-Lord Torso") empties the whole
                # stall on the server: keep only items of the built resource tree that have a resource file
                tree = rd(os.path.join(srv, "xml-files/gamelogicinfo/resourcetree.xml"))
                names = set(re.findall(r"<SFName>\s*<SFString Value=\"([^\"]+)\"", tree))
                files = set(x.lower() for x in os.listdir(os.path.join(main, "xml-files/server/resource")))
                files |= set(x.lower() for x in os.listdir(os.path.join(pieces, "new", "xml-files/server/resource")))
                t = rd(src)
                drop = []

                def keep(m):
                    n = re.search(r"<SFString Value=\"([^\"]+)\"", m.group(0)).group(1)
                    if n in names and (n.lower() + ".xml") in files:
                        return m.group(0)
                    drop.append(n)
                    return ""
                t = re.sub(r"[ \t]*<SFItemRepresentation>.*?</SFItemRepresentation>\r?\n", keep, t, flags=re.S)
                if drop:
                    print("%s: dropped %s (not in the main data)" % (os.path.basename(rel), ", ".join(drop)))
                put(rel, t)
            else:
                put(rel, src=src)
            nw += 1
    # 5. the zone "full_agon" holds ONLY the arena tile on the arena server AND in its clients' overlay.
    # [arena fix 2026-10-23] The lab's own zone name "arena_only" reached the real client in the world entry (11035 hbt) and the
    # client, whose zones.xml has no such zone, stayed on its loading screen for ever (the headless test client does not load
    # zones). Keeping the game's own zone name with a one-level list gives the same server (only x27 loaded) and a client that
    # knows the zone; it then loads its tiles by distance as always.
    rel = "xml-files/zones/zones.xml"
    t = rd(os.path.join(main, rel))
    m = re.search(r'<Level Filename="x27\.lvl" LevelID="955"[^>]*/>', t)
    a = t.index('<Zone Name="full_agon">')
    b = t.index("<LevelList>", a) + len("<LevelList>")
    c = t.index("</LevelList>", b)
    e = eol_at(t, c)
    ind = t[t.rindex("\n", 0, c) + 1:c]
    t2 = (t[:b] + e + "        <!-- [arena server] only the arena tile (Source/notes/arena_server_vps.md) -->" + e + "        " + m.group(0)
          + e + ind + t[c:])
    put(rel, t2)   # [arena map 2026-10-24] client too: the client registers the levels of the world entry's zone (ewj.aJF)
    vps = dfi.require("DFI_VPS_HOST")   # the arena runs on the VPS
    for c in CONFIGS:
        rel = "xml-files/config/" + c
        s = rd(os.path.join(main, rel))
        # the clan / journal pages of THIS server (the world entry carries it; the main server's own config says 127.0.0.1:21080)
        s = s.replace('<SFString Value="http://127.0.0.1:21080/"/>', '<SFString Value="http://%s:22080/"/>' % vps)
        wr(os.path.join(srv, rel), s)
    shutil.copyfile(os.path.join(pieces, "arena_mode.properties"), os.path.join(out, "server", "arena_mode.properties"))
    with open(os.path.join(out, "server", "delete.txt"), "w", newline="\n") as f:
        f.write("# x27's island terrain + collision (paths below data/dev/dfdata): the arena's x27 is sea\n"
                + "\n".join(r for r in SERVER_DELETE if os.path.isfile(os.path.join(main, r))) + "\n")
    man = {}
    for top in ("server", "content"):
        for dp, _, fs in os.walk(os.path.join(out, top)):
            for f in fs:
                p = os.path.join(dp, f)
                man[os.path.relpath(p, out).replace("\\", "/")] = sha(p)
    json.dump(man, open(os.path.join(out, "manifest.json"), "w"), indent=1, sort_keys=True)
    print("arena data built in %s: %d map files, %d new files, %d client files, %d files in all"
          % (out, lv, nw, len(both), len(man)))
    return 0


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--main", default=DEF_MAIN)
    ap.add_argument("--pieces", default=DEF_PIECES)
    ap.add_argument("--out", default=DEF_OUT)
    ap.add_argument("--import-lab", action="store_true", help="copy the arena pieces out of the map lab first (retired)")
    a = ap.parse_args(argv)
    if a.import_lab:
        import_lab(a.pieces)
    return build(a.main, a.pieces, a.out)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
