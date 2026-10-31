"""Assembled actors drawn in the S18 world scene (hidden diagnostic, no game/server launch).

Runs dfclient64 --region-frames twice with the same zoomed scene camera: DF64_TEST_WORLD_ACTORS=2 (no actors)
and =1 (three goblin_fighter actors assembled through ResourceAssembleSpawnService with the original-derived
initial clip; the 0x229 placement replies are computed by SpawnPlacementService (013de9d0 port) against the S18
terrain AABB-tree collision from a request 1 m above the nearest terrain vertex). Verifies that actors add pixels only near their
placements, that each actor is visible, that the animation changes actor pixels between frames, and that
nothing else in the frame changes.
"""
import hashlib, json, os, re, subprocess
from pathlib import Path
import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT = dfi.REBUILD64; REPORT = PORT / 'reports'
W = H = 1024
runs = {}
for mode in ('2', '1'):
    env = os.environ.copy()
    for name in [k for k in env if k.startswith('DF64_')]:
        env.pop(name)
    env['DF64_TEST_WORLD_ACTORS'] = mode
    for f in range(3):
        for ext in ('bgra', 'json'):
            (REPORT / f'region_s18_frame{f}_x64.{ext}').unlink(missing_ok=True)
    run = subprocess.run([str(PORT / 'out/native/Release/dfclient64.exe'), '--region-frames'], cwd=PORT, env=env,
                         capture_output=True, text=True, timeout=300)
    (REPORT / f'world_actors_mode{mode}.log').write_text(run.stdout + run.stderr)
    assert run.returncode == 0, run.stdout + run.stderr
    stats = [tuple(map(int, m)) for m in re.findall(r'World actors: (\d+) placed, (\d+) drawn, (\d+) subsets, (\d+) unsupported', run.stdout)]
    frames = []
    for f in range(3):
        pixels = (REPORT / f'region_s18_frame{f}_x64.bgra').read_bytes()
        meta = json.loads((REPORT / f'region_s18_frame{f}_x64.json').read_text())
        assert len(pixels) == W * H * 4 and hashlib.sha256(pixels).hexdigest() == meta['scene']['sha256']
        frames.append(pixels)
    placements = [(int(m[0]), float(m[1]), float(m[2]), float(m[3]), float(m[4])) for m in
                  re.findall(r'World actor placement: result (-?\d+), contact sweep, tries \d+, requested y (\S+), placed (\S+) (\S+) (\S+)', run.stdout)]
    runs[mode] = (frames, stats, placements)
assert runs['2'][1] == [(0, 0, 0, 0)] * 3, runs['2'][1]
# Collision-computed placement (013de9d0 port): three contact-sweep placements, result 0, exact candidate x/z kept
# (offsets -4/0/+4 m on X and 0/+3/-2 m on Z), the height dropped from the request onto the terrain surface
# (within 1.5 m of the nearest-vertex estimate, and below the request that started 1 m above it).
placements = runs['1'][2]
assert runs['2'][2] == [] and len(placements) == 3 and all(p[0] == 0 for p in placements), placements
base_x, base_z = placements[1][2], placements[1][4] - 3
assert [round(p[2] - base_x, 3) for p in placements] == [-4, 0, 4] and [round(p[4] - base_z, 3) for p in placements] == [0, 3, -2], placements
assert all(p[3] < p[1] and abs(p[3] - (p[1] - 1.0)) < 1.5 for p in placements), placements
assert [(s[0], s[1], s[3]) for s in runs['1'][1]] == [(3, 3, 0), (3, 3, 0), (2, 2, 0)] and all(s[2] > 0 for s in runs['1'][1]), runs['1'][1]


def diff(a, b):
    out = []
    for i in range(0, W * H * 4, 4):
        if a[i:i + 3] != b[i:i + 3]:
            out.append(i // 4)
    return out


masks = []; centres = []
for f in range(3):
    d = diff(runs['1'][0][f], runs['2'][0][f])
    xs = [p % W for p in d]; ys = [p // W for p in d]
    assert len(d) > (300 if f < 2 else 150), ('too few actor pixels', f, len(d))
    # 32 m square over 1024 px * 0.95 => ~30 px per metre; actors are within +-5 m of the centre.
    assert min(xs) > 300 and max(xs) < 724 and min(ys) > 300 and max(ys) < 724, ('actor pixels outside placement area', f, min(xs), max(xs), min(ys), max(ys))
    # One cluster per actor: split by expected x offsets (-4, 0, +4 m around the centre).
    clusters = [sum(1 for x in xs if lo <= x < hi) for lo, hi in ((300, 450), (450, 575), (575, 724))]
    expected_visible = [True, True, f < 2]  # frame 2: SFObjectRemoveRequest removed the third actor
    assert [c > 50 for c in clusters] == expected_visible and (f < 2 or clusters[2] == 0), ('actor visibility', f, clusters)
    left = [x for x in xs if x < 450]
    centres.append(sum(left) / len(left))
    masks.append(dict(frame=f, actor_pixels=len(d), bbox=[min(xs), min(ys), max(xs), max(ys)], clusters=clusters))
# Frame 1: SFObjectMovementRequest mode 2 moved the first actor +1 m on X (~30.4 px at this camera).
shift = centres[1] - centres[0]
assert 25 < shift < 36 and abs(centres[2] - centres[1]) < 6, ('movement', centres)
animated = diff(runs['1'][0][0], runs['1'][0][1])
assert animated, 'animation did not change actor pixels'
background_change = diff(runs['2'][0][0], runs['2'][0][1])
mask0 = set(diff(runs['1'][0][0], runs['2'][0][0])) | set(diff(runs['1'][0][1], runs['2'][0][1]))
outside = [p for p in animated if p not in mask0 and p not in set(background_change)]
assert not outside, ('frame change outside actor and background-time pixels', len(outside))
report = dict(passed=True, actor_stats=runs['1'][1], placements=[dict(result=p[0], requested_y=p[1], placed=p[2:]) for p in placements], first_actor_x_centres=centres, movement_shift_px=shift, frames=masks, animated_pixels_between_frames=len(animated),
              background_time_changes=len(background_change),
              scope='Three goblin_fighter actors created through the recovered 0xae path (initial clip normal_idle from goblins_states.xml), '
                    'drawn with the definition authored global shader (shaderanimalphametal.xml), original SFAnimationContainer 0.0254 scale, at collision-computed placements in the S18 scene with the scene camera and '
                    'environment lighting. Frame 1 applies SFObjectMovementRequest 0x7a mode 2 (+1 m X) to actor 1; frame 2 applies SFObjectRemoveRequest 0x7e mode 2 to actor 3. Placement heights come from the ported 013de9d0 contact sweep against the S18 terrain collision (test-shaped requests, not original grounded-monster requests). '
                    'Not compared against the original engine.')
(REPORT / 'world_actors_validation.json').write_text(json.dumps(report, indent=1))
print(json.dumps(report, indent=1))
