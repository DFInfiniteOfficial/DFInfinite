"""Per-phase archer statistics of a combat-test run (notes/monster_combat_polish.md).

usage: python -I combattest_summary.py <tag> [<tag> ...]
Reads data/combattest_client_<tag>.log (phase wall-clock windows), data/dfhost_ai400_combattest_<tag>.log (combat-tap:
s_Archery START = draw, es state=5 = release; combat-probe samples of the GM goblin: target / facing gate) and
data/dfhost_gl300_combattest_<tag>.log (combat-tap "launch dc" = an arrow leaves, with the yaw error against the
GL-indexed player; shooter: HIT obj type 100132 = an arrow hit the player). Shooter lines carry no wall clock: they are
mapped through the GL's first tap line (host uptime -> wall).
"""
import pathlib
import re
import sys

sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi

ROOT = str(dfi.GAME32 / "data") + "/"
up = re.compile(r"\[host\s+([\d.]+) t\d+\]")


def run(tag):
    phases = []
    for line in open(ROOT + "combattest_client_%s.log" % tag, encoding="utf-8", errors="replace"):
        m = re.search(r"phase (\S+)\s+speed\s+([\d.]+)\s+wall (\d+)\.\.(\d+)", line)
        if m:
            phases.append(dict(kind=m.group(1), speed=float(m.group(2)), a=int(m.group(3)), b=int(m.group(4)),
                               draw=0, release=0, launch=0, wrong=0, hit=0, miss=0, samples=0, none=0, gate=0))

    def phase_of(w):
        for p in phases:
            if p["a"] <= w < p["b"]:
                return p
        return None

    for line in open(ROOT + "dfhost_ai400_combattest_%s.log" % tag, encoding="utf-8", errors="replace"):
        mw = re.search(r"wall=(\d+)", line)
        if not mw:
            continue
        p = phase_of(int(mw.group(1)))
        if p is None:
            continue
        if "combat-probe: wall=" in line and "'r_Goblin Scout'" in line:
            p["samples"] += 1
            if "target=none" in line:
                p["none"] += 1
            if "GATE-OPEN" in line:
                p["gate"] += 1
        elif "combat-tap: wall=" in line and "START s_Archery" in line:
            p["draw"] += 1
        elif "combat-tap: wall=" in line and "es s_Archery state=5" in line:
            p["release"] += 1

    gl = open(ROOT + "dfhost_gl300_combattest_%s.log" % tag, encoding="utf-8", errors="replace").read().splitlines()
    offset = None
    for line in gl:
        m, mw = up.search(line), re.search(r"wall=(\d+)", line)
        if m and mw:
            offset = int(mw.group(1)) - float(m.group(1)) * 1000.0
            break
    for line in gl:
        m = up.search(line)
        if not m or offset is None:
            continue
        p = phase_of(offset + float(m.group(1)) * 1000.0)
        if p is None:
            continue
        if "launch dc" in line:
            p["launch"] += 1
            e = re.search(r"yaw err ([\d.]+) deg", line)
            if e and float(e.group(1)) > 30.0:
                p["wrong"] += 1
        elif "shooter: physics shot" in line:
            if "HIT obj" in line and "type=100132" in line:
                p["hit"] += 1
            elif "GROUND" in line or "maximum distance" in line or "HIT obj" in line:
                p["miss"] += 1

    print("run %s" % tag)
    print("  %-7s %5s %5s %7s %6s %10s %4s %5s %12s %10s" % ("phase", "speed", "draws", "release", "arrows", "wrong-way", "hits",
                                                           "miss", "target-lost", "gate-open"))
    for p in phases:
        n = max(1, p["samples"])
        print("  %-7s %5.1f %5d %7d %6d %10d %4d %5d %11.0f%% %9.0f%%" % (p["kind"], p["speed"], p["draw"], p["release"], p["launch"],
                                                                     p["wrong"], p["hit"], p["miss"], 100.0 * p["none"] / n, 100.0 * p["gate"] / n))
    return phases


if __name__ == "__main__":
    for t in sys.argv[1:]:
        run(t)
