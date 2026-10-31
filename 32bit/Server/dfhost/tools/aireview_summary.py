#!/usr/bin/env python3
"""[ai review 2026-10-23, notes/ai_review_2026-10-23.md] TEST ONLY: per-run AI numbers from the AI node log of a
private aireview stack run (-Ddfhost.aiProbe=true -Ddfhost.services.combatTap=true).

  python -I aireview_summary.py <ai log> <start ms> <end ms> [player x,y,z] [--from S] [--to S]

Uses the ai-probe lines (5 Hz per monster within 150 m of a player it knows) and the combat-tap lines.
Numbers:
  engaged         monsters that had the player as target at least once
  time-to-reach   per engaged monster: first target sample -> first sample within 4 m (melee) / any attack action
  attack share    engaged samples whose action is an attack (RANGE_ATTACK, FORCED_*_ATTACK, MAGIC_OFFENSIVE) or
                  STOP_NEAR_ENEMY (a melee monster standing at its target, swinging) / engaged samples
  stuck           Java STUCKED actions (the AI's own stuck detector) + samples where an engaged monster > 4 m from
                  the player moved < 0.3 m in 2 s
  target losses   tgt player -> none while the player is within 40 m (the monster's own view)
  coward/flee     samples in TACTIC COWARD_MELEE / PANIC
  path states     share of PATH_NO_DESTINATION / NO_SOURCE / NO_CONNECTION among path answers seen
  nosrc           samples with lzi.lDU (path source not found; 15 s of it -> "Monster outside navmesh" suicide)
  los to player   2823 lines ending within 2.5 m of the player: blocked / clear
  attack starts   combat-tap "out START s_<weapon or spell>" (not Walk/Run/Jump/Sheathe/Unsheathe)
"""
import re, sys, math
from collections import defaultdict

args = [a for a in sys.argv[1:]]
frm = to = None
if '--from' in args: i = args.index('--from'); frm = float(args[i + 1]); del args[i:i + 2]
if '--to' in args: i = args.index('--to'); to = float(args[i + 1]); del args[i:i + 2]
log, start, end = args[0], int(args[1]), int(args[2])
player = [float(v) for v in args[3].split(',')] if len(args) > 3 else None
if frm is not None: start, end = start + int(frm * 1000), (start + int(to * 1000) if to is not None else end)

P = re.compile(r'ai-probe: wall=(\d+) m=(\S+) sp=(\S+) pos=([-\d.]+),([-\d.]+),([-\d.]+)(?: hp=([\d.]+))? tgt=(\S+)(?: tpos=([-\d.]+),([-\d.]+),([-\d.]+) d=([-\d.]+))? near=([-\d.]+),([-\d.]+),([-\d.]+) nd=([-\d.]+)(?: tactic=(.+?) action=(\S+))?(?: path=(\S+))? nosrc=(\w+)')
T = re.compile(r'combat-tap: wall=(\d+) (.*)')
mon = defaultdict(list)
los = [0, 0]
starts = defaultdict(int)
for line in open(log, encoding='utf-8', errors='replace'):
    m = P.search(line)
    if m:
        w = int(m.group(1))
        if w < start or w > end: continue
        tgt = m.group(8)
        mon[m.group(2)].append(dict(w=w, sp=m.group(3), pos=(float(m.group(4)), float(m.group(5)), float(m.group(6))),
                                    tgt=tgt, d=float(m.group(12)) if m.group(12) else None, nd=float(m.group(16)),
                                    tactic=m.group(17) or '', action=m.group(18) or '', path=m.group(19) or '', nosrc=m.group(20) == 'true',
                                    near=(float(m.group(13)), float(m.group(14)), float(m.group(15)))))
        continue
    m = T.search(line)
    if not m: continue
    w = int(m.group(1))
    if w < start or w > end: continue
    s = m.group(2)
    mm = re.match(r'out cgs START (\S+(?: \S+)?) cfg', s)
    if mm:
        k = mm.group(1)
        if not re.match(r's_(Walk|Run|Jump|Sheathe|Unsheathe|Crouch|Swim)', k): starts[k] += 1
        continue
    mm = re.match(r'gmb los from \[([-\d.E]+),([-\d.E]+),([-\d.E]+)\] dir \[([-\d.E]+),([-\d.E]+),([-\d.E]+)\] len ([\d.]+) -> (\w+)', s)
    if mm and player:
        o = [float(mm.group(i)) for i in (1, 2, 3)]; d = [float(mm.group(i)) for i in (4, 5, 6)]; L = float(mm.group(7))
        e = [o[i] + d[i] * L for i in range(3)]
        if math.dist((e[0], e[2]), (player[0], player[2])) < 2.5 and abs(e[1] - player[1]) < 3:
            los[0 if mm.group(8) == 'BLOCKED' else 1] += 1

ATTACK = re.compile(r'ATTACK|MAGIC_OFFENSIVE|STOP_NEAR_ENEMY')
dur = (end - start) / 1000.0
eng = reach = 0; ttr = []; eng_samples = att_samples = 0; stuck_j = stuck_m = 0; losses = 0; coward = 0; nosrc = 0; badpath = 0
paths = defaultdict(int); total = 0; per_sp = defaultdict(lambda: [0, 0, 0])
for g, ss in mon.items():
    ss.sort(key=lambda s: s['w'])
    total += len(ss)
    first_t = first_r = None
    prev_t = None
    for i, s in enumerate(ss):
        isp = s['tgt'] != 'none' and s['d'] is not None and s['tpos_is_player'] if False else (s['tgt'] != 'none' and s['d'] is not None)
        if s['nosrc']: nosrc += 1
        if 'COWARD' in s['tactic'] or 'PANIC' in s['tactic'] or 'FLEE' in s['tactic']: coward += 1
        if s['action'] == 'STUCKED': stuck_j += 1
        if s['action'] == 'BAD_PATH': badpath += 1
        p = s['path']
        if p and p != 'nullN/A':
            paths[re.sub(r'\[.*|N/A', '', p)] += 1
        if isp:
            eng_samples += 1
            if first_t is None: first_t = s['w']
            if ATTACK.search(s['action']) or (s['d'] is not None and s['d'] <= 4.0): att_samples += 1 if ATTACK.search(s['action']) else 0
            if first_r is None and (s['d'] <= 4.0 or ATTACK.search(s['action'])): first_r = s['w']
            # movement over the last 2 s
            j = i
            while j > 0 and s['w'] - ss[j - 1]['w'] <= 2000: j -= 1
            if s['w'] - ss[j]['w'] >= 1800 and s['d'] > 4.0 and math.dist(s['pos'], ss[j]['pos']) < 0.3 and not ATTACK.search(s['action']): stuck_m += 1
        if prev_t is not None and prev_t and not isp and s['nd'] < 40: losses += 1
        prev_t = isp
        per_sp[s['sp']][0] += 1
        if isp: per_sp[s['sp']][1] += 1
        if s['nosrc']: per_sp[s['sp']][2] += 1
    if first_t is not None:
        eng += 1
        if first_r is not None: reach += 1; ttr.append((first_r - first_t) / 1000.0)
ttr.sort()
pt = sum(paths.values()) or 1
print(f"run {log} window {dur:.0f} s: monsters seen {len(mon)}, samples {total}")
print(f"  engaged {eng}, reached/attacked {reach}; time-to-reach median {ttr[len(ttr)//2] if ttr else float('nan'):.1f} s (n={len(ttr)}, max {max(ttr) if ttr else float('nan'):.1f})")
print(f"  attack share {100.0 * att_samples / max(1, eng_samples):.1f} % of {eng_samples} engaged samples; attack starts {sum(starts.values())} ({dict(starts)})")
print(f"  stuck: Java STUCKED samples {stuck_j}, engaged-not-moving samples {stuck_m}")
print(f"  target losses (player within 40 m) {losses}; coward/panic samples {coward}; nosrc samples {nosrc}; BAD_PATH samples {badpath}")
print("  path states " + ", ".join(f"{k} {100.0 * v / pt:.0f}%" for k, v in sorted(paths.items(), key=lambda kv: -kv[1])))
if player: print(f"  LOS lines to the player: blocked {los[0]}, clear {los[1]}")
print("  per spawnpoint (samples / engaged / nosrc): " + ", ".join(f"{k.replace('o17_dungeon1_spawns_', 'u')} {v[0]}/{v[1]}/{v[2]}" for k, v in sorted(per_sp.items())))
