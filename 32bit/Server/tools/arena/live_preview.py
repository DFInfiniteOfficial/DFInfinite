r"""[arena map 2026-10-24] PREVIEW of the new arena map for the CURRENTLY LIVE arena server (old arena code, rev 1), run ON THE VPS:

    sudo python3 -I live_preview.py <arena_build dir> <out dir> [--live /opt/dfi-arena]

The live arena (rev 1 code) keeps its stones and stalls as level-955 zone objects (dynamic_objects_bindstones.xml /
_vendors.xml + the 15 vendor files arena_<platform>_<role>.xml) and their positions + the platforms in data/arena_mode.properties,
all at the lab layout (Lobby north, Blue SW, Red SE, tops 250). The new map (arena_map.py) has the platforms Lobby SOUTH, Red
WEST, Blue EAST, tops 236. This tool reads the live arena's own files (read only) and writes <out> = a copy of <arena_build>
plus, for client AND server:
  xml-files/zones/dynamic_objects_bindstones.xml   main file + the live 955 block, positions moved onto the new platforms
  xml-files/zones/dynamic_objects_vendors.xml      main file + the live 955 block, moved the same way
  xml-files/server/vendor/vendors/arena_*.xml      the live arena's 15 vendor files (the rev-2 overlay does not have them)
  xml-files/server/resourcecontainers/shop inventory/inv_arena_*.xml   the live arena's 5 shop lists (what it sells today)
and server/arena_mode.properties = the live file with platforms / spots / stones moved and the ring spawns swapped (Blue now
enters by the EAST gate, Red by the WEST gate).
Move per platform: platform-local offset rotated by a multiple of 90 degrees (so the side that faced the ring still faces it),
centre old -> new, y - 14 (250 -> 236); object yaw + the same angle.
Standard library only (python3 on the VPS).
"""
import math
import os
import re
import shutil
import sys

OLD = {"lobby": ((7680.0, -10681.7), 250.0), "blue": ((7620.0, -10812.0), 250.0), "red": ((7740.0, -10812.0), 250.0)}
NEW = {"lobby": ((7680.0, -10822.0), 236.0, (7650.0, 7710.0, -10842.0, -10802.0)),
       "blue": ((7750.0, -10752.0), 236.0, (7730.0, 7770.0, -10772.0, -10732.0)),
       "red": ((7610.0, -10752.0), 236.0, (7590.0, 7630.0, -10772.0, -10732.0))}
# Ry(phi): x' = cos x + sin z, z' = -sin x + cos z (the .lvl / game yaw convention); chosen so the ring side stays the ring side
PHI = {"lobby": math.pi, "blue": -math.pi / 2, "red": math.pi / 2}


def which(x, z):
    for n, ((cx, cz), _) in OLD.items():
        if abs(x - cx) <= 21 and abs(z - cz) <= 21:
            return n
    return None


def move(x, y, z):
    n = which(x, z)
    if n is None:
        raise SystemExit("not on an old platform: %.1f %.1f %.1f" % (x, y, z))
    (ocx, ocz), oy = OLD[n]
    (ncx, ncz), ny, b = NEW[n]
    dx, dz = x - ocx, z - ocz
    c, s = round(math.cos(PHI[n])), round(math.sin(PHI[n]))
    rx, rz = c * dx + s * dz, -s * dx + c * dz
    X, Y, Z = ncx + rx, y - oy + ny, ncz + rz
    if not (b[0] + 1 <= X <= b[1] - 1 and b[2] + 1 <= Z <= b[3] - 1):
        raise SystemExit("moved point off the new %s platform: %.1f %.1f" % (n, X, Z))
    return n, X, Y, Z


def level_block(t, lid=955):
    m = re.search(r"[ \t]*<Level>\s*<Guid>\s*<SFInteger Value=\"%d\"" % lid, t)
    if not m:
        return None
    e = t.index("</Level>", m.end()) + len("</Level>")
    while t[e:e + 1] in ("\r", "\n"):
        e += 1
    return t[m.start():e]


def move_block(b):
    """every object in a 955 block: <Position> moved, the following <Rotation> yaw + phi"""
    out, pos = [], 0
    for m in re.finditer(r"<Position>\s*<SFVector3 X=\"([-\d.]+)\" Y=\"([-\d.]+)\" Z=\"([-\d.]+)\"\s*/>\s*</Position>\s*"
                         r"<Rotation>\s*<SFVector3 X=\"([-\d.]+)\" Y=\"([-\d.]+)\" Z=\"([-\d.]+)\"", b):
        n, X, Y, Z = move(float(m.group(1)), float(m.group(2)), float(m.group(3)))
        yaw = float(m.group(5)) + PHI[n]
        yaw = math.atan2(math.sin(yaw), math.cos(yaw))
        seg = m.group(0)
        seg = seg.replace('X="%s" Y="%s" Z="%s"' % m.group(1, 2, 3), 'X="%.3f" Y="%.3f" Z="%.3f"' % (X, Y, Z), 1)
        seg = seg.replace('X="%s" Y="%s" Z="%s"' % m.group(4, 5, 6), 'X="%s" Y="%.3f" Z="%s"' % (m.group(4), yaw, m.group(6)), 1)
        out.append(b[pos:m.start()] + seg)
        pos = m.end()
    out.append(b[pos:])
    return "".join(out), len(out) - 1


def main(argv):
    build, out = argv[0], argv[1]
    live = argv[argv.index("--live") + 1] if "--live" in argv else "/opt/dfi-arena"
    L = os.path.join(live, "data", "dev", "dfdata")
    M = "/opt/dfi/data/dev/dfdata"
    if os.path.exists(out):
        shutil.rmtree(out)
    shutil.copytree(build, out)
    srv = os.path.join(out, "server", "dfdata")
    cli = os.path.join(out, "content", "data", "dev", "dfdata")

    def put(rel, data):
        for base in (srv, cli):
            p = os.path.join(base, rel)
            os.makedirs(os.path.dirname(p), exist_ok=True)
            open(p, "wb").write(data)
    for z in ("dynamic_objects_bindstones.xml", "dynamic_objects_vendors.xml"):
        rel = "xml-files/zones/" + z
        lt = open(os.path.join(L, rel), encoding="utf-8", newline="").read()
        b = level_block(lt)
        if b is None:
            raise SystemExit("the live arena has no 955 block in " + z)
        mt = open(os.path.join(M, rel), encoding="utf-8", newline="").read()
        if level_block(mt) is not None:
            raise SystemExit("main already has a 955 block in " + z)
        nb, k = move_block(b)
        i = mt.rindex("</SFLevelInfoFile>")
        put(rel, (mt[:i] + nb + mt[i:]).encode("utf-8"))
        print("%s: %d objects moved" % (z, k))
    for d, pat in (("xml-files/server/vendor/vendors", "arena_"), ("xml-files/server/resourcecontainers/shop inventory", "inv_arena_")):
        names = sorted(f for f in os.listdir(os.path.join(L, d)) if f.startswith(pat))
        for f in names:
            put(d + "/" + f, open(os.path.join(L, d, f), "rb").read())
        print("%s: %d live files" % (d, len(names)))
    # arena_mode.properties
    t = open(os.path.join(live, "data", "arena_mode.properties"), encoding="utf-8").read()
    lines = []
    for ln in t.split("\n"):
        k, _, v = ln.partition("=")
        if k in ("platform.lobby", "platform.blue", "platform.red"):
            n = k.split(".")[1]
            b = NEW[n][2]
            ln = "%s=%.1f,%.1f,%.1f,%.1f,%.1f" % (k, b[0], b[1], b[2], b[3], NEW[n][1])
        elif k.endswith(".spots") and k.startswith("platform."):
            pts = []
            for p in v.split(";"):
                x, y, z = (float(a) for a in p.split(","))
                _, X, Y, Z = move(x, y, z)
                pts.append("%.1f,%.1f,%.1f" % (X, Y, Z))
            ln = k + "=" + ";".join(pts)
        elif k.startswith("stone."):
            kind, _, p = v.partition("|")
            x, y, z = (float(a) for a in p.split(","))
            _, X, Y, Z = move(x, y, z)
            ln = "%s=%s|%.2f,%.2f,%.2f" % (k, kind, X, Y, Z)
        lines.append(ln)
    t2 = "\n".join(lines)
    sb = re.search(r"^spawn\.blue=(.*)$", t2, re.M).group(1)
    sr = re.search(r"^spawn\.red=(.*)$", t2, re.M).group(1)
    t2 = re.sub(r"^spawn\.blue=.*$", lambda m: "spawn.blue=" + sr, t2, flags=re.M)
    t2 = re.sub(r"^spawn\.red=.*$", lambda m: "spawn.red=" + sb, t2, flags=re.M)
    t2 = ("# [arena map preview 2026-10-24] Source/tools/arena/live_preview.py: platforms / spots / stones moved onto the new map "
          "(Lobby S, Red W, Blue E, tops 236); ring spawns swapped (Blue east gate, Red west gate)\n" + t2)
    open(os.path.join(out, "server", "arena_mode.properties"), "w", encoding="utf-8", newline="\n").write(t2)
    print("arena_mode.properties written")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
