# Combat / remote-movement spec for Codex (read-only research, 2026-10-25)

Scope: PLAYABLE_BLOCKERS.md items 1-3. Sources: the unpatched `Build\All\Bin\sfmiddleware_backup_pre_borderless.dll` via
`python -I rebuild64/tools/disasm.py mw <addr>`, Ghidra `Source\native\sfmiddleware\functions`, Java
`Source\java_1048debug`, the private server `rebuild64\server\src` (a copy of `Source\server_host`), and the main
build's notes `Source\notes\*.md`. Nothing was built, launched or changed.

Confidence tags: **[D]** proven from disassembly, **[G]** from Ghidra only, **[J]** from Java/server source, **[N]** from a
main-build note (cited; not re-proven here), **[I]** inferred.

---

## 0. The main point: combat is decided by the server, not by the client native

On this server stack every combat hit test runs on the **GL host** (`dfhost.services.NativeServices`, which stands in
for the engine on the server), not in the client DLL:

| hit kind | server request -> reply | server code | note |
|---|---|---|---|
| melee (player and monster) | 2821 `lou` disc -> 4865 `cfi` | `RequestService` 2821 | [N] two_player_test.md:74, monster_combat_polish.md 1 |
| arrows / missile spells | 2308 `jdj` / 2309 `dc` -> 6144 `om`, then exactly one 6145 `anr` / 6146 `ecr` | `ShooterService` | [N] shooter_impl.md 0-1 |
| area spells (47 of the 56 damage spells) | `cza` 9224 `jic` -> area/sphere sensors on the GL | `SensorService` / RequestService | [N] area_spells.md 1.2 |
| damage, HP, death, corpse, respawn | `hnd` (SFSessionObjectPlayer) on the GL | original test1048 logic | [N] death_mount_test.md 3 |

The client native only has to (a) send correct position reports for the local player, (b) show remote actors where the
server has them, (c) answer the client's own visual missile and targeting requests, and (d) handle the object/world
lifecycle that death and respawn trigger. Nothing the client native answers produces damage.

---

## 1. Remote movement stream (566 `afq` / 898 `gag`)

### 1.1 Clock: one integer step counter, no offset [D/G]
* Physics clock object C = `[[world+0x1c0]+4]`. Fields: `+0x20` double step length (ctor `0133b930` = 0.04 [G]),
  `+0x2c` max catch-up steps (= 25 [G]), `+0x30` stepBase (= 0 [G]), `+0x48` double simulated time, `+0x50` double
  alpha, `+0x58` int current step (= 0 at start [G]).
* `0133bb20` [D]: `target = trunc(T / C.dt)` (`_ftol2` = `014f96c0`), where T is the frame time argument (`[arg+8]`);
  if `target - step > 25` then `step = target - 1`; run fixed steps `while (step < target) { ++step; 0133d9e0 }`;
  `C+0x48 = step*dt`; `alpha = clamp((T - step*dt)/dt, 0, 1)`. `physics_sim.hpp run()` already matches this.
* Every stream read uses **local `C+0x58` directly**: publication `012d5320` reads at(step), render `012d5450` reads
  at(step-1) and at(step) with alpha = `(float)C+0x50` [D]. There is **no clock offset on the receiving side**.
* Sender stamp `013f62b0` [G]: `vS = C+0x58 - C+0x30 + sensor+0x50`; Java sets sensor+0x50 = 100. Current code
  (`mw_physics.cpp:128`) already does this.
* Where the ~93-100 step lead comes from [J]: the private Frontend's `MovementClock` (`rebuild64\server\src\dfhost\
  frontend\MovementClock.java`) learns `clientStep` from the receiver's **own stamped** reports (local+100) and maps
  every remote sample to `estimate(ns) - 2`. So remote samples arrive at about local step + 98. The buffer keeps only
  `maxFrames` entries (ctrl+0x80, default **100**), so its front sits near local-1, and the original at(local) returns a
  sample stamped about 98 steps (about 3.9 s) after it arrived. This fits the 32-bit owner report "hits before mesh
  catches up" (position_replication.md:3). [I] **Do not add a client offset.** If the lag needs fixing, the change
  belongs in the Frontend mapping (subtract the receiver's sensor offset), done as a separate server change with an A/B
  test against the original 32-bit client. That is a server decision, not part of this spec.

### 1.2 Controller layout (ctor `012d4e40` [D], handler `01336400` [D])
| off | meaning | default | set by 566 mask |
|---|---|---|---|
| +0x18 | attached object GUID (looked up at insert) | | 0x88 attach `012d5870` |
| +0x20 | displayed state: pos fixed[3] | | attach / render |
| +0x2c | target pos fixed[3] | | attach / render |
| +0x38 | displayed velocity float[3] | 0 | attach |
| +0x44 | target velocity float[3] | 0 | attach / render |
| +0x50 | longitudinal accel params p0..p3 | 10, 20, 10, 5 | (not set by 566) |
| +0x60 | lateral accel params p0..p3 | 10, 20, 10, 3 | (not set by 566) |
| +0x70 | stream buffer (vector of 0x28-byte entries at +0x74..+0x7c) | | |
| +0x80 | maxFrames | 100 | 0x10 (`apI`) |
| +0x84 | step seconds | 0.04 | create |
| +0x88 | max prediction distance | 10 | 0x40 (`apK`) |
| +0x8c/+0x90/+0x94 | position / velocity / rotation prediction | | 0x2000/0x4000/0x8000 |
| +0x98 | render enabled | | 0x20 (`apJ`) |
| +0x9c | step seconds (`[world+0x1c0]+0xc`) | 0.04 | create |
| +0xa0 | teleport distance (m) | 4 | 0x80 (`apL`) |
| +0xa4 | ground-project on publish/render | 0 (Java ctw sets 1) | 0x100 (`apM`) |
| +0xa5 | ground-project on sample insert | 0 | 0x200 (`apN`) |
| +0xa8 | probe start height | 0.8 | 0x400 (`apO`) |
| +0xac | probe ray length | 0.8 | 0x800 (`apP`) |
| +0xb0 | min movement before re-probe | 0.15 | 0x1000 (`apQ`) |
| +0xb4 | `apF` (read only by the virtual getter `012d4df0`; its consumer is not traced) | 0 | create |
| +0xb8 | camera radius for ground projection (m) | 100 | none |
| +0xbc | last probed raw position (fixed) | 0 | `012d4fd0` |

Buffer entry (0x28 bytes) [D]: `+0` predicted byte (prediction `013d3060` writes 1, a real sample 0), `+4` int step,
`+8` stopped byte (`apH`; prediction sets it when it passes the max distance), `+0xc` pos fixed[3] (16.16), `+0x18`
quat[4].

### 1.3 Buffer lookup `013d29f0` / gate `013d2bd0` [D]
* One entry per integer step; `index = step - front.step`. At or before the front, return the front. Past the back,
  call `013d2d60` (predict one more) until back.step >= step.
* `013d2bd0(step)`: returns **false when step < front.step**; otherwise it extends prediction the same way and
  returns true.
* Missing today: render must stop when `013d2bd0` returns false (keep the last render pose). The current `render()`
  always reads at(step-1) and at(step).

### 1.4 Ground projection `012d4fd0` [D] (`animation_stream_projection.hpp` matches it)
`if |pos - last(+0xbc)| < +0xb0: return` (pos unchanged). Otherwise `last = pos` (stored before the ray).
`origin = pos + up*(+0xa8)` (add done in 16.16 ints: `trunc(v*65536)`), `dir = -up`, `length = +0xac`; raycast
`012ea330` against `[[obj+0x40]+0xc]` with the ignore mask 0xd20de, nearest hit. If `0 < d < length`:
`pos += up*(+0xa8 - d)` through `012e4510` (each axis clamped to [0xc0000001, 0x3fffffff]).

Who calls it [D]:
* insert `012d52a0`: only if **+0xa5** is set and the attached object is found in `world+8`. The sample is projected
  before `013d2710`. There is no camera gate on this path.
* publish `012d5320` and render `012d5450`: only if **+0xa4** is set, `world+0x19c != 0`, and
  `|pos - [world+0x19c]+0x18| < +0xb8 (100 m)`. [I] `world+0x19c` is the active camera/listener; confirm before
  wiring. Missing today: the 100 m camera gate.

### 1.5 Publication `012d5320` [D]
`s = at(C+0x58)` (raw sample, no interpolation, no acceleration). Ground-project it as in 1.4, then write the body:
`+0x2c..+0x34 = pos fixed`, `+0x44..+0x50 = quat`. No velocity, stopped or rest writes. Current `step()` also sets
`b->stable/rest = key.stopped`; that is not in `012d5320`, so trace it or remove it.

### 1.6 Render `012d5450` [D]
```
if !ctrl+0x98 || !gate(step): return            // gate = 013d2bd0
a = at(step-1); b = at(step); alpha = (float)C+0x50
vel  = fvec(b.pos - a.pos) * (1/65536) * (1 / ctrl+0x9c)    // m/s
P    = fixedLerp(a.pos, b.pos, alpha)           // 012e4330
if |P - disp(+0x20)| > ctrl+0xa0:               // teleport
    target(+0x2c) = P; disp(+0x20) = P           // velocities untouched
elif a.predicted || b.predicted:                // ONLY while extrapolating
    target(+0x2c) = P; targetVel(+0x44) = vel
    if frameDt([arg3+0x10]) > 0: P = accelerate(ctrl+0x20, dt)   // 013d1eb0, also writes disp
// both samples real: P is used as is, no acceleration
if ctrl+0xa4 && camera gate: groundProject(P)
disp(+0x20) = P
q = slerp(a.quat, b.quat, alpha)                // import thunk 01431386 [I: D3DXQuaternionSlerp]
renderNode([arg1+0xc]) +0x80 = P (fixed), +0x8c = q
```

### 1.7 Acceleration `013d1eb0` (state S = ctrl+0x20) [D for structure/constants, I for argument names]
* `dt = clamp(frameDt, 0.001, 1.0)`; `e = (S.target - S.pos)/65536` (m).
* If `|e| < 1e-5`: `S.vel = S.targetVel`, accel = 0.
* Otherwise the error is split into axes. If `|targetVel|^2 >= 1e-5`, the longitudinal axis is `u = normalize(targetVel)`
  and the two lateral axes come from cross products with world up (or from `0125d9d0` when `vt.x^2 + vt.z^2 < 1e-4`).
  If the target is not moving, the axis comes from the current velocity or from e. Each axis calls `13d7c70`: params
  +0x30 (= ctrl+0x50) for the longitudinal axis, params +0x40 (= ctrl+0x60) for both lateral axes.
* Integration: `S.pos += vel*dt + 0.5*a*dt^2` (16.16 add with clamp, `012e4510`); `S.vel += a*dt`; the output
  position = S.pos.
* 1-D solver `13d7d40(dt, d, v, vt)` with params p0 (accel), p1 (reverse brake), p2 (decel), p3 (gain) [D]:
  if `d < 0`, return `-f(dt, -d, -v, -vt)`. If `vt >= 0`: `v < 0` gives p1; else `vt > v` gives p0; else
  `x = ((vt-v)*(-1/p2))*vt + d > ((vt^2-v^2)/p2)*(-0.5)` gives p0, otherwise -p2. If `vt < 0`: `v >= 0` gives -p1;
  `vt > v` gives p2; else a stop-distance test gives either `-(p0)` or p2. The result is multiplied by `(1 + p3*d)`.
* Overshoot guard `13d7c70` [D]: `r = 13d7d40(...)`. If `d > 0`, `v*vt >= 0` and `(v + 0.5*r*dt)*dt > d`, return
  `(vt - v)/dt`. The mirror case applies for `d <= 0`. Otherwise return r.
* Port it instruction by instruction from the disassembly; do not approximate it with a spring.
  Regenerate the listings with `python -I rebuild64/tools/disasm.py mw 13d1eb0` (also 13d7c70 and 13d7d40) into
  `reports/...`.

### 1.8 Still not traced
`013d2710` with step < front+2 (branch `13d2951`) and the current 4096-step reseed rule; `apF`'s consumer;
`world+0x19c` identity.

---

## 2. Combat flows end to end

### 2.1 Melee (both directions) [N/J]
* Player swing: Java skill state machine -> 4617 `cgs` (START/PERFORM, `Rotation` = camera/aim) -> GL. The GL
  `ksp.aEU` builds 2821 `lou` {`lpx` origin, `dvV` = rot*(0,1,0) disc normal, `lpy` = rot*(0,0,1) swing,
  `dpc` reach, `liF` 60 deg} -> RequestService -> 4865 `cfi` -> damage -> attribute updates to the client
  (two_player_test.md:74, :169).
* Monster swing: AI `lzi` melee -> the same 2821 on the GL, using the AI's stored aim (`evf.java:376-399`,
  monster_combat_polish.md 1).
* The client native has no reply in this path. What it needs: correct local position reports (`0x9f` kef ->
  `P212_dit` `0xd4` and the 0x245 step stamps) and remote display (section 1).
* Gotcha: the 120 s spawn/respawn protection blocks health damage while stamina still drains (two_player_test.md:146).
  Do not read that as a client bug.

### 2.2 Arrows and missiles
* Damage [N]: GL `ddg` -> ShooterService -> `anr`/`ecr` -> notification -> damage. A terrain hit must carry
  ResourceType r_Terrain (103404); 0 is rejected by `bib.a` (area_spells.md 1.1).
* Client visual [J]: `jfb` SFMissileObjectClient sends `0xaa` jdj / `0x13b` dc. It waits for **`0xde` om** (stores the
  timer GUID `XE`; cW != 0 -> selfDestruct), then one **`0xdf` anr / `0x13a` ecr**, which only removes the timer and
  effect (`mT`, jfb.java:80-123). Nothing goes back to the server.
* Why the empty-world Rend/ManaMissile casts did no damage: no target existed; the server's own missile reached max
  distance. The client's `anr` cannot cause damage. To accept this, hit a live mob and check the GL log for the
  shooter hit line, then the HP change.
* The current `mw_combat.cpp` missile code matches this contract.

### 2.3 Direct and AOE spells [N]
Container spell -> missile (2.2) or a direct target -> `bib.a` targets -> subskill `cza` SFAreaModificationSkill ->
9224 `jic` -> area/sphere query on the GL (area_spells.md 1.2 table). Client native side: the targeting line sensor
`0x9e` fpk -> `0xd3` P211 `bxg` (`hiv`/`atl`, 100 m + skills, own body excluded) feeds target info and third-person
aim (third_person_aim.md:60-70); `0x67d`/`0x67f` client areas -> 1659 `cxy` are only used by client-side effects.

### 2.4 Death, corpse, respawn [N]
* Death: `hnd.bx(true)` -> **11037 `eac` faw=1** (death screen). The corpse is a **new object**: `brv` CREATE of
  ObjectType 117 `r_Player Corpse` (`duc`, 7200 s). The player object and mesh are removed (death_mount_test.md 1d, 3).
* Respawn: 11046 `lzm` (AOI removal) -> 11047 `eod` -> **11035 `ibs`** bindstone position -> client 414 `fxc` ->
  **11027 `dfu`** -> client 416 `ffx` -> new mesh, LifeMode Alive, 5 % HP, 120 s protection, then 11037 faw=3.
* Native duties: delete/unlink the old body and stream (`unlink` path), create the new object at the `ibs` position
  (terrain `ensureTerrain` at the new spot), and re-seed or attach streams (`reset` -> `seed(step)`).
* A monster corpse changing type goes through the ResourceType refresh `bdf.JE` -> native `0x172` (already
  implemented). [I] Confirm this with a live mob kill.

### 2.5 Resources 376 / 377 / 378 are level loading, not corpses [J/G]
* 376 = `kkc` (0x178) level assemble -> reply `csa` (8); `lob` asserts cW == 0.
* 377 = `ela` (0x179) SFObjectLoadSensorRequest: `lob.ph` registers (qC 1) or unregisters (qC 2) one global callback.
* 378 = `im` (0x17a), produced by `01270110` [G]: for an engine object with `+0x68` set, when it is inserted into the
  scene (`0126f860`, loaded = 1) or removed (`01270490`, loaded = 0). Fields: GUID obj+0x20, owner obj+0x28, loaded,
  ResourceType obj+0xdc.
* `lob.a(im)` (lob.java:371) calls `mP` / `mS`, which track `loU` per object space and clean up level-attached
  objects (1287 `awh`). Today `mw_engine.cpp:479-484` only reports this as a gap.
* [I] This is lower priority than sections 1-2. It may matter for teleport/respawn zone changes (`lob` unload loop
  at :305-319). The `+0x68` flag source is not traced.

---

## 3. 0x583 / 0x638 / 0x6e1 / 0x6f3: what the original does and what the current code does

The current code: `visual_dev/src/visual_system.cpp:110-114` answers all four with an explicit failure (`cW = -1`).
Main routes them there (`mw_engine.cpp:266`). No live log in `reports/` shows any of them reaching the x64 client.

| id | Java sender | original handler -> reply [G] | what failure does | combat? |
|---|---|---|---|---|
| 0x583 `bym` ObjectParking | `hnd` teleport, `bdf.Jx` (asserts isServerObject), `jis` (server) | `01305500` -> 0x584 `avr` {blj ok, blk pos, bll rot} | `hnd` keeps the current position; `jis` aborts the dismount | no; server-side, so the GL answers it |
| 0x638 `dzf` FindGroundPosition | `jul.cG` (chat command) | `013de810` (ray/slope/water tests `013de0e0`/`013de290`/`013de3f0`) -> 0x639 `jpz` {jNQ, jNR} | the command fails | no |
| 0x6e1 `ktn` ComplexBounds | `gox` | `013032a0` -> 0x6e2 `cuw` {AABB render+0xc0..0xd4, centre, radius} | caller gets -1 | no |
| 0x6f3 `jtp` AudioOcclusion | `bmy` SFEnvironmentAudioObject2 (client) | `01302e80` (`013608a0` per object) -> 0x6f4 `gx` | environment audio has no occlusion | no |

Details: `specs/requests/03_animation_actor_visual.md:812-867`. None of the four blocks combat. Only 0x6e1 (S) and
0x6f3 (M) can be reached by a client actor. Implement them after sections 1-2.

---

## 4. Ordered checklist for Codex
1. Render `012d5450`: add the `013d2bd0` gate (skip while step < front), teleport (+0xa0), the predicted-only
   target/velocity update, and an exact port of `013d1eb0`/`13d7c70`/`13d7d40` using ctrl+0x50/+0x60 defaults.
   Keep the displayed state (+0x20/+0x38) per controller.
2. Ground projection: insert path only when `apN` (+0xa5); publish/render when `apM` with the 100 m camera gate
   (confirm `world+0x19c`). Use one shared +0xbc cache.
3. Publication: raw at(step) plus projection only. Drop or justify the stable/rest writes.
4. Keep the clock as it is (`step = trunc(T/0.04)`, stamp +100). Record the measured lead in a test and do not add an
   offset. Put the Frontend-side lag question to the owner.
5. Tests: the solver's branch table (13d7d40 every sign case, 13d7c70 overshoot), the render predicted/real/teleport
   cases, the gate, and the projection gates.
6. Live combat acceptance on the GL (no client native changes needed): melee a mob, then mob melee you (HP via
   attributes); bow on a mob (GL shooter hit line); fireball AOE on a mob; death -> eac faw1 -> corpse 117 ->
   ibs/dfu respawn. Wait out the 120 s protection.
7. After that: `im` 0x17a producer, then 0x6e1 / 0x6f3 real replies.
