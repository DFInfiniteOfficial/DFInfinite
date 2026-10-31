# Playable chunk C: native physics, walk controller, sensors (PLAYABLE_DESIGN.md section 7)

Written 2026-10-24 (Claude). **Build only** (owner rule: build first, test later). `.\rebuild64\build.ps1` (no -Test /
-GraphicsTest) rc 0. Nothing was run: no unit case, no client, no JVM, no capture. The new `dfgeometry_tests` physics
cases compile but have not been executed. HANDOFF.md was not edited (coordinator).

| Binary | SHA-256 |
| --- | --- |
| `out\native\Release\dfclient64.exe` | `38394b1bf7fc5de88c1272b8ec97f9bade2425bf57d46b61fd362a475277257f` |
| `out\native\Release\SFMiddleWare.dll` | `f66e52129ff48c1d56445800c438b9306e52bc23d68db6c422e33f6c1fe1ab0a` |

Evidence tags: **[D]** read from the disassembly of the unpatched `sfmiddleware_backup_pre_borderless.dll`
(`tools\disasm.py mw`, this session), **[G]** Ghidra decompile only, **[J]** Java (`JavaDump`), **[I]** inference.
This is still **not a playable client**: no 2D UI (chunk D), no network (chunk E), nothing executed.

## 1. Files

| File | Content |
| --- | --- |
| `native/physics_sim.hpp` | Physics core (namespace `df64::phys`): 16.16 math, shapes, swept sphere/triangle, plane-constrained direction, contacts, bodies, SFWalkPhysicsController, fixed-step simulation, water state, sensor hook. Header only. |
| `native/world_collision.hpp` | `WorldCollisionCatalog` (DFWC v1), `WorldCollision`: static scene from terrain tiles + streamed level objects, implements `SpawnCollisionWorld` for 013de9d0. |
| `native/middleware/mw_physics.hpp/.cpp` | `PhysicsWorld` interface (extended), `NativePhysics`: requests 0x17e/0x202/0x224/0x88/0xa0/0x244, receipts 0xce/0xd0, responses 0xd5/0x245/0x62f, 0x57 gravity/friction, 0x7a mode 8 reset, 0x7e unlink. |
| `tools/compile_world_collision.py` | New build step (after `compile_actor_collision.py`): `out/assets/world_collision.bin` + `reports/world_collision.json`. 7,857 object types (AABB 0x0c: 6,674 incl. 614 terrain, 0x2c: 504, sphere: 50, dummy: 629), 984 actor physics records, 0 gaps. |
| `native/spawn_placement.hpp` | Typed sweep hits (liquid/river/waterfall rejected, IgnorePhysicsObjectTypes), slope limit from the shape, mode 0x20 (013dffc0), `typedRay`. |
| `native/actor_object_requests.hpp` | `setFixed` (physics write-back), `rotation`, `physicsUnlink` hook on retire/remove. |
| `native/middleware/mw_world.*`, `mw_engine.*` | WorldCollision replaces the terrain-only spawn world; `syncCollision()` each frame before the physics step; `NativePhysics` installed; physics ids routed; 0x57 forwarded. |
| `native/geometry_tests.cpp` | `physicsChecks()` (compile only). `CMakeLists.txt`: `mw_physics.cpp` in `SFMiddleWare64`. `build.ps1`: new data step. |

## 2. Recovered pipeline (addresses)

### 2.1 Simulation and stepping
- SFPhysicsSystem ctor `0127c980` [D]: sim object `0133b860`, step +0x20 = double 0.03999999910593033; defaults `0133b930` [D]:
  gravity +0x08..+0x10 = (0, -9.80665, 0), +0x28 = 3 collision iterations, +0x2c = 25 max catch-up, +0x34 = 1 water-query
  interval (steps), +0x38 = 25.0 max velocity, +0x3c = 15.0 repulsion push, +0x58 step number, +0x30 step base, ±16384 m bounds.
- Run `0133bb20` [D]: `target = trunc(totalTime / step)` (SFGameTime +8, x87 fdiv + _ftol2); if `target - step# > 25` then
  `step# = target - 1`; one `0133d9e0` per missing step; +0x48 simulated time, +0x50 interpolation clamp(0..1). After a frame
  with steps every attached controller gets vtbl+0x28 (`012d81c0`: clears moving +0x38, Jump +0x48, Sidestep +0x49) — the
  walk intent is per frame.
- Step `0133d9e0` [G, key branches D]: contact refresh of every object (`0133c1f0`), water query (`0133ca80`), then per
  dynamics object: copy the engine object position into the dynamics object when they differ, step it unless Rest (+0x55),
  write the new position back to the engine object (`012e5780`), zero the velocity when the clamped next velocity was zero;
  then contact refresh again, Stable/Rest (`0133c5b0`), sensors (`0133fa80`).
- Object step `0133f460` [D]: Repulsive push (types 0x40/0x80, `0125f350`: contacts with 0x4000 objects inside their angle
  window, `v = n̄·15·scale`, position += trunc(v·65536) **without dt**) or the controller (vtbl+0x20); clamp `0136a360`;
  collision `0133d380`; controller post step (vtbl+0x24).

### 2.2 Dynamics object fields (SFPhysicsObject `012b0f60`, SFPhysicsDynamicsObject `01369f30`) [D defaults]
+0x04 current 16.16 position, +0x10 velocity, +0x2c next position, +0x38 next velocity, +0xb0 force accumulator, +0xe0 external
force flag, +0xe1/+0xe4 max-velocity override, +0x54 Stable (1), +0x55 Rest (1), +0x56 has-contacts, +0x58 friction **3.0**,
+0x5c force fields (1), +0x5d collide with liquids (0), +0x60 WaterContactState, +0x64 water resource (-1), +0x68/+0x6c water
distances (FLT_MAX), +0x88 impulse scale 1.0, +0x8c/+0x90 repulsion window 0..π, +0x94/+0x98/+0x9c/+0xa0 = 2.0/1.5/1.0/0
(WaterTransition Submerged/Floating/Surface/Touching [I mapping, consistent with the 012e67c0 thresholds]), +0xa4 type (1),
+0xa8 MaxVelocity **4.0**, **+0xac slope limit 1.2217305 rad (70°)**, +0xdc controller. The slope limit has no XML key
(no `ContactAngle`/slope tag in `xml/animations`), it is only copied from a template (`012316b0`, `01231c70`), so 70° is the
effective value [D ctor, G copies].

### 2.3 Integrator and clamp
- `0136a120` [D]: a = force accumulator (mass 1). If `a·v != 0` and `tc = -|v|²/(a·v)` is in [0, dt]: x = v·tc + a·tc²/2, v = 0
  (the force stops the body inside the step); else x = v·dt + a·dt²/2, v += a·dt. next = cur + cvttss2si(x·65536).
- `0136a360` [D]: |next v| clamped to 25 (or the +0xe4 override); the step displacement |next − cur| clamped to 25·dt.

### 2.4 Collision loop, sweep and contact solver (the former "biggest unknown")
- `0133d380` [D]: up to 3 iterations: sweep cur→next (`012e5ae0`), add every penetration contact (`0133c0c0`); no info or
  toi > 1 → commit (`0136a0b0`: cur = next, v = next v); else respond (`0133eb80` → `0133ec20`); "done" ends the loop; after
  the last iteration the body stays where the responses left it.
- During the sweep the moving object's rotation is set to identity (`013d8f60` / `013d9020` [G]): the sphere collection is
  axis aligned. Characters use the **static scheme** (`012cbda0` [D]: the dynamic scheme only for monsters 0xc0000 against
  non-character types).
- Broadphase `012e5ae0` [G]: candidates from the sphere trees (port: grid); skip disabled, waterfalls (4), liquids/rivers
  (2/8) unless +0x5d, ignore mask. Selection: the first penetration info wins over everything after it; otherwise the
  earliest blocking hit (strictly smaller toi). Pair infos start with toi 1.0.
- Sphere collection vs AABB tree `012bb910` [G]: per sphere, start/end centre in the tree's space (`01390c80`), AABB ± 1.1 r,
  tree query, per triangle `013916b0`: D3DXPlaneFromPoints with |n|²−1 ≤ 1e-5, then `01401340`.
- Swept sphere vs triangle `01401340` [D]: s0 = n·c + d, vn = n·Δ; vn = 0: embedded if 0 ≤ s0 ≤ r; else t1 = (r−s0)/vn,
  t0 = −s0/vn; t0 > t1: hit at t1 (point c+Δt1−n r) or embedded; t0 ≤ t1: plane crossing from behind at t0, ignored unless
  inside (no hit when vn ≥ 0). Point in triangle (`01372c60`/`01372df0`, barycentric, inclusive). Outside: three edge calls
  `01400f60` [D partial] = cylinder quadratic `014008f0` (Ericson form; root in (0,1], projection within the segment), the
  embedded-edge case (centre within r of the line, plane embedded), and the **start vertex only** (`01400810`) when the
  cylinder had two roots and the projection fell before the edge start. Quadratic `0124b760` [D] (q = −½(b + sign(b)√disc)).
  Result normal = plane normal or (hit centre − closest point); contact records normalize it and rotate it to world
  (`01391ce0`). Type 1 (embedded) moving into the surface sets the penetration flag; embedded and moving away still adds a contact.
- Contact response `0133ec20` [D]:
  - |next−cur| ≤ 1e-5 or zero direction → done, next = cur, v = next v = 0 (the hit contact is added).
  - penetration → dir constrained by all contact normals (`013d3f10`, includeDir = 0); success: next = cur +
    trunc(out·(out·dir)·len·65536), **next v = out·max(out·dir, 0)** (unit scale, the speed is not kept — as in the original);
    failure → done, v = 0.
  - blocking hit → p = cur + trunc(float(next−cur)·toi) (clamped to ±0x3fffffff, `012e4330`), contacts refreshed at p, hit
    contact added; remaining displacement constrained (`013d3f10`, includeDir = 1): success → cur = p, next = p +
    trunc(w·|rem|·65536), next v = w·|next v| with w = out·max(out·r̂em, 0); failure or |rem| ≤ 1e-5 → next = p, commit, done.
  - Boats (0x400/0x8000) use `013d48b0`: not reproduced (013d3f10 used).
- Plane-constrained direction `013d3f10` [G]: per normal the slide `cross(cross(up,p),n)` (or the projection when degenerate or
  backwards) + n·eps, the crease of every non-parallel pair + (ni+nj)·eps, optionally p; valid when no normal opposes it; the
  valid candidate most aligned with p wins; none → failure. eps = 0.005.
- Contacts (`0133c0c0` / `0133bed0` / `0133c1f0`) [G]: persistent per (other, sphere, triangle); refreshed every step
  (`01392120` [G]: kept while 0 ≤ plane distance ≤ r+0.01 and 1e-5 ≤ |c − closest| ≤ r+0.01; normal recomputed).
- Ground stick `0133e8c0` [D] (walk post step `012d8130` when airSteps > 3 and the object has contacts): sweep 0.5 m down;
  a blocking hit with acos(n·up) < slope limit moves the body to the hit (offset = trunc(Δ·toi)), adds the contact.
  **There is no explicit step-up**: steps and curbs are climbed by the sphere sweep + crease slide; descending is the ground
  stick. Walking applies **no gravity** (see 2.5).
- Friction `0136a5b0` [D]: on supporting contacts (`012b18c0` static-like types) when grounded and the support normal is within
  the slope limit: force += −t̂·|F·n̂|·friction against the tangential velocity, only when moving and pressed into the surface.
- Grounded `0125ebf0` [D]: a contact normal within the slope limit of up, or a pair at ≥ 45° (opposite parallel normals: the
  upward one within the limit; otherwise first normal with y > 0 and the crease angle ≥ π/4 − limit).
- Rest/Stable `0133c5b0` + `012d8200` [D]: moving (v ≠ 0 or external force) clears both; otherwise grounded controller bodies
  get **Rest = 1** and Stable = no movable contact; not grounded → both 0; no controller → both 1. Rest bodies are not stepped
  until woken (`0133bd00(0)`: walk direction/jump/sidestep requests, impulses, attach).

### 2.5 SFWalkPhysicsController (ctor `012d7410`, vtbl `01611af0`, step `012d7d00`) [D]
- Fields: +0x08 Active, +0x30 dt (step), +0x34 → gravity, +0x38 moving, +0x3c PushDir (0,0,−1), +0x48 Jump, +0x49 Sidestep,
  +0x50 requesting, +0x58 request GUID, +0x64 JumpHeight 1.0, +0x68 FallSteeringAcceleration 2.5, +0x6c FallSteeringMaxVelocity
  2.0, +0x70 PitchSpeedStartAttenuateAngle 0.3, +0x74 PitchSpeedEndAttenuation 0.7, +0x78 LoosingControlVelocityFactor 1.2,
  +0x7c TimeFromZeroToMaxSpeed 0.3, +0x80 TimeFromMaxToZeroSpeed 0.3, +0x84 CanDoubleJump, +0x88 SidestepSpeed 6.0, +0x8c
  SidestepAngle 0.3, +0xb0 ramp, +0xb4 air-step counter (42 after attach), +0xb8 double jump used.
- Request 0x17e `013339b0` [G], mask → field by the `kzf` wire conditions (exact): 1 create (V: engine GUID), 2 delete,
  4 Active, 8 PushDir+moving, 0x10 Jump, 0x20..0x1000 the floats above, 0x2000 CanDoubleJump, 0x4000 Sidestep+PushDir+moving,
  0x8000 SidestepSpeed, 0x10000 SidestepAngle; not found → `(jse == 0) ? -1 : -5`.
- Step: ramp ± dt/time (clamped 0..1); push = normalize(PushDir) turned by the engine object's **yaw only** (`012d7730`,
  `0125e300`); external force → ramp 0, air steer only. Grounded: double-jump flag cleared; sidestep (velocity = SidestepSpeed ·
  push tilted up by SidestepAngle about cross(push, up), aligned to the most upward contact normal), else jump (`012d7c20`:
  v.y = √(−2·g.y·JumpHeight)), else walk force `012d7800` when ramp > 0. Airborne: double jump (`012d7c60`, posts **0x62f**
  `emp`) or air steer `012d7a80` (towards push·FallSteeringMaxVelocity, |force| ≤ FallSteeringAcceleration).
  Gravity and friction are added only when not walking and not jumping. Then `0136a120`.
- Walk force `012d7800`: ground direction = push constrained by the non-parallel contact planes (`012d7560` → `013d3f10`);
  requires push·g ≥ 0 and slope angle (π/2 − acos(up·g)) ≤ +0xac; target = MaxVelocity(+0xa8) · `013d4e40`(angle, limit,
  +0x70, +0x74) · `013d4ef0`(xz alignment); speed factor max(ramp, |v|/target) while moving, ramp otherwise; no control above
  LoosingControl·MaxVelocity; force = (g·target − v)/dt.

### 2.6 0x88 SFPhysicsModifyObject (`01332c50`) [G], mapping by the `igp` wire conditions
Not found −5, not a dynamics object −1. 4 force event (duQ · impulse scale, CapForceToXZPlane) [I: applied as one force at the
next step; the relative/position variants of `0136a9d0`/`0136abf0` are reported], 2 MaxVelocity clamped 0.1..25, 1 collision
enabled, 8 attach controller (iQX; `012e85d0`), 0x10 detach (`012e8df0`), 0x20 not recovered (reported), 0x40 force fields,
0x80 WaterContactState.

### 2.7 Receipts and responses
- Physics receipt `013326c0` [G]: **0xce `cdg` (Java 5376)**: ada = requesting, ckF = manager +0x28 (the GUID created by the
  request, else 0xffffffffffffffff — the manager resets it per request), pt = request GUID, cW = result; when awP, or jse and
  result ≠ 0. Java `iun` learns the engine controller GUID from it (create) and switches the controller on after the attach
  receipt [J]. (Before this chunk the engine sent 0xc1 `aig` [I]; replaced.)
- Sensors (manager `0130b960`) [G]: 0xa0 `diu` (Java 519; ess = mask 1 create / 2 delete, est stored, dzd object) and 0x244
  `ijh` (Java 527; iTW = 1 create / 2 delete / 4 dec / 8 inc / 0x10 reset counter; aJg = step offset). Receipt **0xd0 `fwe`**
  (`0130b860`, same rule, ckF = sensor GUID). Every step (`0133fa80` → `0133fb40`) each attached sensor emits:
  - 0xd5 `hyz` (Java 518, `013f6500`): Contact, ContactResourceTypes, DistanceFromWaterSurface, LadderContact,
    ObjectOriginDistanceFromWaterSurface, Rest, Stable, WaterContactResourceType, WaterContactState (names from the XML
    serializer `010d9130`, native offsets from `013f6500`).
  - 0x245 `bcq` (Java 527, `013f62b0`): vT = Stable, vS = step# − base + offset, apG = `eog` 16.16 position, Rotation.
- 0x57 global physics environment (`01318ce0`) [G]: mask 1 create, 4 Gravity, 8 Friction → simulation gravity / body friction
  **[I: the simulation-side reader of SFGlobalPhysicsEnvironment is not traced]**.
- Retire/remove (0x7e): the body leaves the simulation and its controller is detached (`012e8df0`, `0133bfd0`/`0133c4b0` [G]);
  remove also deletes its sensors. 0x7a mode 8 → reset (`012b19f0` [G]). Other 0x7a modes move the engine object; the physics
  picks the new position up at the next step (engine position ≠ body position → copied, `0133d9e0`).

### 2.8 Spawn placement additions (013de9d0)
Object collision now comes from the WorldCollision: segment/ray against props and terrain (liquids do not block sight [I]),
sphere query against props and simulated bodies (terrain excluded, as before [I]), contact sweep with the recovered
`01401340`; hits on liquid/river/waterfall are rejected, IgnorePhysicsObjectTypes masks hit types, slope from the shape
(70°). Mode 0x20 (`013dffc0` [G]): rays of 4R along −up (cone perturbed from try 2), a hit on an untyped/liquid/river surface
places the object at hit + up·Floating (+0x98) when the sphere there is free; WaterContactState 2 [I: the non-liquid tail of
013dffc0 not read]. AllowSpawnOnResourceTypes still reports a gap (resource-type mapping unknown).

### 2.9 World collision and streaming
Static objects: terrain tiles (catalog kind 0x0c over `.ter`) added lazily within 64 m of simulated bodies and around spawn
queries (kept resident); level props follow the level database: every frame `GameWorld::syncCollision()` adds the objects
inserted by `WorldLevelStreamer` (present flags) and removes the removed ones, before the physics step. Shapes per type id are
cached; 0x0c trees bind to the `.sfm`/`.ter` index buffer named by the scheme file ("<mesh>.static.…sfc", `.sfm`/`.ter`
appended when the name lacks it) [I binding by name]; 0x2c own geometry; sphere schemes. Placement rotation = the level
yaw/pitch/roll matrix (`placementMatrix`).

## 3. Proven vs inferred (summary)
- **Proven [D]:** step timing/catch-up, simulation defaults, dynamics defaults incl. slope limit 70° and MaxVelocity 4,
  integrator, clamps, collision loop, contact response arithmetic, swept-sphere face test, quadratic, ground stick, friction,
  grounded test, Rest/Stable, the whole walk controller (step, walk force, attenuation, alignment, jump, air steer, sidestep),
  controller per-frame flag reset, fixed-point helpers.
- **Decompile only [G]:** 013d3f10 constraint solver, broadphase selection, 012bb910 per-sphere tree query, contact refresh
  01392120, 0x17e/0x88/sensor handlers and their masks, receipts 0xce/0xd0, sensor responses, 013dffc0, 01318ce0.
- **Inferred / not original [I]:** edge/vertex details where the original reads an uninitialised projection; point-in-triangle
  as barycentric; closest-point region test; sphere-scheme sweep/refresh (closed form); contact sign convention (normals point
  to the moving body); the water state query (ray to the liquid surface, thresholds Touching/Surface/Submerged); LadderContact
  without the facing test; ContactResourceTypes = type ids; impulse variants; 0x57 consumer; GUID service stand-in; controller dt
  = step; uniform grid instead of sphere trees; terrain resident once touched; dynamic-vs-dynamic collision absent.

## 4. Remaining unhandled physics requests (static counts)
| Manager | Ids | Implemented | Accepted, no simulation | Reported (failure receipt when asked) |
| --- | --- | --- | --- | --- |
| SFPhysicsRequestManager `013327c0` | 24 | 2: 0x17e, 0x88 | 2: 0x202 swim, 0x224 ladder (create/update/delete/attach recorded) | 20: 0x87, 0x8b, 0x1a1, 0x203, 0x204, 0x221, 0x230, 0x236, 0x23d, 0x23e, 0x270, 0x294, 0x2f9, 0x313, 0x37c, 0x382, 0x43e, 0x4d3, 0x578, 0x59e |
| Sensor manager `0130b960` | 37 | 2: 0xa0, 0x244 | – | 35 (incl. 0x9e `fpk` line sweep for the crosshair, 0x9f positional report, 0x290 object life), no handler: counted as engine requests |
| Environment `01318ce0` (0x57) | 1 | gravity/friction forwarded [I] | – | – |
Physics internals not reproduced: force fields/volume modifiers (`0136a8a0`, `0133f810`, `0133f980`), elevators/platform
carry (`013402c0`), boats (`013d48b0`, `0133d640`), swim/ladder/mount-swim controllers, dynamic-vs-dynamic pairs (`01366bf0`),
`0133cbf0`/`0133cd40`/`0133e1a0` bookkeeping, 0x88 mask 0x20.

## 5. To verify later (test/fix phase)
- Run `dfgeometry_tests` (new `physicsChecks`) and the existing 13 tests; default captures must be unchanged.
- Standalone launch: Java controller life cycle (create → cdg ckF → attach → cdg → WV), walk/jump/double jump, falling,
  slopes > 70°, stairs/curbs (no step-up code: check climbing), ground stick downhill, Rest wake-up, 25 Hz hyz/bcq streams and
  the Java 20483 report built from bcq.
- Contact normal sign (01391ce0 flag), embedded-edge/vertex projection path, penetration response speed loss (original),
  constraint solver candidates vs 013d3f10 disassembly, friction default 3.0 vs 0x57 friction.
- The water query against 012e67c0 (thresholds, distances), WaterTransition field mapping, LadderContact facing test, swim and
  ladder controllers (needed before water/ladders work).
- 0x0c scheme ↔ `.sfm` index-buffer binding by name; prop rotation convention for collision; per-frame `syncCollision` cost
  and the synchronous shape loads; terrain residency growth.
- GUID service (`0120b1c0`) for controllers/sensors; 0xce ckF = 0xffffffffffffffff on non-create requests (proxy null?).
- Spawn mode 0x20 tail, AllowSpawnOnResourceTypes, sphere query excluding terrain, 0x7a/0x7e physics interplay.
