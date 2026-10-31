# Physics extension layer (swim_dev): swim, ladder, mounts, boats, platforms, remaining physics + sensor ids

Written 2026-10-25 (Claude, isolated agents; second pass extends the swim/ladder work of the first). **Compile only**:
`tools\compile.ps1` (integration check of every anchor + isolated CMake into `swim_dev\out`) rc 0, 0 warnings under
`/W4 /WX /permissive- /guard:cf`; the patched copies of `mw_physics.cpp`, `mw_engine.cpp`, `mw_combat.cpp` compile too.
Not linked into SFMiddleWare, nothing run: no test, no client, no JVM. Nothing outside `rebuild64\swim_dev` was
modified. Integration: `INTEGRATION.md`.

Evidence tags: **[D]** read from the disassembly of the unpatched `sfmiddleware_backup_pre_borderless.dll`
(`tools\disasm.py mw`, dumps in `evidence\*.asm`), **[G]** Ghidra decompile only, **[J]** Java (`Source\java_merged`),
**[I]** inference. Vtables found from RTTI with `tools\rtti.py` (read-only).

**Id correction:** 0x203 is PhysicsHoverControllerRequest (`eyf`, never sent by Java); the mount swim controller is
**0x23d** (`aeb`, Java 3342, sender `biv`). Dispatcher 013327c0 jump table [D]: 0x1a1 -> 01333e40, 0x203 -> 01336ca0,
0x23d -> 01338740, 0x270 -> 01338ec0.

## 1. Files

| File | Content |
| --- | --- |
| `src/physics_ext.hpp/.cpp` | Framework: `physext::Extensions` (owned by NativePhysics) = controller registry (`Entry`, `Controller` vtable slots), request `Module`s, Simulation hooks (step/post/rest/water/frame reset/step begin+end), boat water slot, unrotated-sphere slot. |
| `src/swim_physics.hpp`, `src/water_requests.cpp` | Swim 0x202 / ladder 0x224 controllers and the water query 012e67c0 (sections 2.2-2.7). |
| `src/mount_physics.hpp`, `src/mount_requests.cpp` | Horse 0x1a1 (riding), hover 0x203 (2.8, 2.9). |
| `src/mountswim_physics.hpp`, `src/mountswim_requests.cpp` | Mount swim 0x23d (2.10). |
| `src/tank_physics.hpp`, `src/tank_requests.cpp` | Tank 0x270 (warhulks) (2.11). |
| `src/boat_physics.hpp`, `src/boat_requests.cpp` | Boat 0x204, boat water query 012e6140, boat solver 013d48b0, pair filter 013d9160 (boat part), rotation sweep 0133d640 (2.12). |
| `src/platform_physics.hpp`, `src/platform_requests.cpp` | No ids: dynamic-vs-dynamic pairs (013d9160), platform carry 0133e1a0/0133e5a0, LadderContact facing 0125e940, 0x88 mask 0x20 (2.13). |
| `src/misc_physics.hpp`, `src/misc_requests.cpp` | 0x87, 0x8b, 0x221, 0x230 force fields, 0x23e, 0x294, 0x2f9, 0x313, 0x37c, 0x43e, 0x4d3, 0x578, 0x59e and the force stage 0136a8a0/0133f810 (2.14). |
| `src/sensor_physics.hpp`, `src/sensor_requests.cpp` | Sensor-manager ids nobody else handles (2.15). |
| `src/swim_header_check.cpp` | Compile-only TU instantiating the swim/ladder entry points against the patched `physics_sim.hpp`. |
| `tools/integrate.ps1` + `tools/edits_{boat,platform,sensor}.ps1` | INTEGRATION.md edits as exact anchored replacements; check mode -> `out\icheck`, `-Apply` -> real files. |
| `tools/compile.ps1`, `tools/syntax.ps1`, `CMakeLists.txt` | Check + isolated build (`dfswim` = the layer, `dfswim_icheck` = patched mw_physics/mw_engine/mw_combat copies); `syntax.ps1` = cl /Zs of one file. |
| `tools/rtti.py`, `evidence/*.asm` | Read-only RTTI/vtable finder; disassembly dumps of the functions used. |

## 2. Recovered pipeline

### 2.1 Classes and vtables [D]
| Class | Vtable | +0x08 | +0x14 attach | +0x18 rest change | +0x20 step | +0x24 post | +0x28 frame reset | +0x2c stable/rest | +0x30 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| SFWalkPhysicsController (reference) | 01611af0 | 00aa83f0 nop | 012d81d0 | 012d8270 | 012d7d00 | 012d8130 | 012d81c0 | 012d8200 | – |
| SFSwimPhysicsController | 01611bac | 00aa83f0 nop | 012dd470 (= +0x28) | 01261ba0 nop | 012dc7f0 | 013d5010 nop | 012dc900 | 012df840 | 012dc920 force |
| SFClimbLadderPhysicsController | 01611c6c | 012dec50 align | 012dee80 | 01261ba0 nop | 012de6f0 | 012deb50 | 012dec40 | 012deeb0 | – |
Further classes (horse 01611b2c, hover 01611bec, mount swim 01611cac, boat 01611c2c, tank 01611ce0): sections 2.8-2.12.

### 2.2 Swim request 0x202 (`kf`, Java 3335 `fim`) — handler 01336810 [G; -1 returns D]
Field names from the XML serializer 01000710 [G], masks -> controller offsets from the handler:

| Mask | Wire | Name | Ctrl | Default (ctor 012dc6f0 [G]) | Java create [J] |
| --- | --- | --- | --- | --- | --- |
| 1 | V | create / AssignGUID | – | – | yes |
| 2 | – | delete | – | – | `jM` |
| 4 | Active | Active | +0x08 | 0 | – |
| 8 / 0x10 / 0x20 / 0x40 / 0x80 / 0x100 | pW pX pY pZ qa qb | SwimForward / Backward / Left / Right / Down / Up | +0x60..+0x65 | 0 | `n(v)`: z>0 fwd, z<0 back, x<0 left, x>0 right, y<0 down, y>0 up |
| 0x200 | qc | JumpAngle | +0x68 | 1.0995574 | 1.0995574 |
| 0x400 | qd | JumpVelocity | +0x6c | 10 | 10 |
| 0x800 | qe | MinTimeBetweenJumps | +0x70 | 1 | 10 (`gg(f)` updates it) |
| 0x8000 | qf | MinTimeOnSurfaceBeforeJump | +0x74 | 1 | 2 |
| 0x1000 | qg | MaxRiseAcceleration | +0x78, gains +0x40 = (v, 3v, 3v, 0) | 4 | 4 |
| 0x2000 | qh | MaxSwimAcceleration | +0x7c, gains +0x50 = (v, 2v, v, 0) | 5 | 5 |
| 0x10000 | qi | MinWaterDriftingSpeed | +0x80 | 3.0 (DAT_0169bf7c) | 3 |
| 0x20000 | qj | MaxWaterDriftingSpeed | +0x84 | 8 | 8 |
| 0x4000 | qk | ForwardDirection (create only) | +0x88 | (0,0,-1) | (0,0,1) |

Create goes on into the update path with the new GUID (all fields apply). Not found / create failure -> **-1** whatever
`jse` is [D] (the walk handler's -5 does not apply). An update with any direction **value** true wakes the attached object.

### 2.3 Ladder request 0x224 (`kel`, Java 3339 `mu`) — handler 013375b0 [G; -1 returns D]
| Mask | Wire | Name | Ctrl | Default (ctor 012de640 [G]) |
| --- | --- | --- | --- | --- |
| 4 | Active | Active | +0x08 | 0 |
| 0x10 / 0x20 / 0x40 / 0x80 / 0x100 | knn kno knp knq knr | MoveUp / MoveDown / MoveLeft / MoveRight / MoveExit | +0x30 / +0x31 / +0x32 / +0x33 / +0x34 | 0 |
| 0x200 | kny | ForwardDir (also at create) | +0x50 | (0,0,-1) |
| 0x400 | kns | ExitLadderAcceleration | +0x5c | 50 |
| 0x800 | knt | SnapToLadderSurfaceDistance | +0x60 | 0.2 |
| 0x1000 | knu | AlignObjectWithContact | +0x64 | 0 |
| 0x2000 / 0x4000 | knv / knw | MinClimbAngle / MaxClimbAngle | +0x68 / +0x6c | 0.31415927 / 2.3561945 |
| 0x8000 | knx | ForwardVsSidewaysSpeedFraction | +0x70 | 0.7 |
| – | – | (alignment rate) | +0x38 | 3.0 |
Create applies ForwardDir only and returns. Any Move* **mask bit** wakes the attached object. Java [J]: create mask 1;
`n(v)` mask 0x1f0: z<0 MoveUp, z>0 MoveDown, x>0 MoveLeft, x<0 MoveRight, y>0 MoveExit.

### 2.4 Attach / transitions
0x88 mask 8 (012e85d0 / 012e8750 [D per PLAYABLE_C]) replaces the dynamics +0xdc controller, sets Active = 1 and the
object GUID, then vtbl+0x14: swim 012dd470 = input reset; ladder 012dee80 = input reset, MoveExit 0, pitch/target 0,
align time 0 [G]. Walk <-> swim <-> ladder transitions are Java's (it attaches the controller for the state it reads from
the 0xd5 sensor); natively a transition is an attach/detach. After a frame with steps every attached controller gets
vtbl+0x28 (0133bb20 [D]): swim clears all six directions, ladder the four Move* (MoveExit is cleared by its post step).

### 2.5 Swim step 012dc7f0 [D] and force 012dc920 [D]
dt = simulation step (+0x20, 0.04). d = DistanceFromWaterSurface (+0x68), ±FLT_MAX -> ±10. No gravity, no friction.
1. Surface time (+0x38, double) += dt while WaterContactState == 2, else 0.
2. **Jump** (SwimUp, state != 3, now − last jump (+0x30) > MinTimeBetweenJumps, surface time ≥ MinTimeOnSurface):
   dir = normalize(yaw · pitch(JumpAngle) · −ForwardDirection); force = 012e0170(dir, JumpVelocity, max 150); done.
3. f = yaw · ForwardDirection projected on the surface plane (normal n = dynamics +0x70), side = cross(n, f).
   horizontal = (fwd≠back)||(left≠right); vertical = up≠down; speed = body MaxVelocity (+0xa8), ×√2 when both.
   drift = Min + (Max − Min)·deg(acos n.y)/70.
4. Horizontal: no input and no flow (+0x7c): brake the in-plane velocity with approach(+0x50 gains, x 0, |v_t|, 0);
   else target = dir·speed + flow·drift, force = 012e0170(target, from v_t, max MaxSwimAcceleration); if the motion slides
   along a contact (012e02a0 = 013d3f10 over contacts opposing it) upwards out of the water: SwimUp = 1, SwimDown = 0,
   "climb out" (next step jumps when allowed).
5. Vertical along n: Down only -> approach(+0x40, 0, v_n, −speed) (clamped ±MaxRise with contacts, skipped when v_n ≤
   −speed); off the surface with (up&&down) or (no vertical input but horizontal) -> hold depth approach(+0x40, 0, v_n, 0)
   clamped ±3·MaxRise; otherwise (idle/up/at surface, when speed > v_n or d ≥ −0.2) -> float to the Floating depth
   approach(+0x40, −d, v_n, 0) (rise at `speed` when submerged; climb-out uses −FLT_MAX / speed literally as decoded).
6. Force zeroed when touching something, moving with it and |v| > MaxVelocity. Then 0136a120; when |d| < 0.001 with no
   input and |v| < 0.001 the next velocity is zeroed; force accumulator cleared.
- 013d7d40 / 013d7c70 [D]: trapezoid "move x with v towards vt" profile (accel/reverse/brake/scale gains) with the
  one-step overshoot replacement (vt − v)/dt.
- Rest/Stable 012df840 [D]: state 2, |d| ≤ 0.01 and base velocity (+0x20) ≈ 0 -> Rest = 1, Stable = no movable contact.

### 2.6 Ladder step 012de6f0 [D], climb 012deef0 [D], brake 012df350 [D], post 012deb50 [D], align 012dec50 [D]
- No ladder contact (0125f0d0: normalized sum of contact normals with type 0x20) -> gravity. MoveExit -> N·ExitAcc.
- Else: moving = (up≠down)||(left≠right); dir = yaw·ForwardDir (negated for MoveDown). Standing on something else
  (0125eb70) and dir·N ≥ 0 -> N·ExitAcc/2; angle(up,N) > MaxClimbAngle -> gravity; moving -> climb force: up/down ·
  fraction (mirrored when ForwardDir·N > 0, i.e. not facing the ladder) + sideways (cross(N, up)) · (1 − fraction),
  projected on the ladder plane, target speed = body MaxVelocity, force = (target − v)/dt; idle -> brake (−2v̂ − v)/dt,
  |f| ≤ 10, or v = 0 below 1e-4. Then 0136a120, force cleared. No gravity while on the ladder.
- Post: unless MoveExit, with contacts and Min ≤ angle ≤ Max: 0133e8c0 sweep along −N by SnapToLadderSurfaceDistance
  (`Simulation::stickAlong`, added by the integration; keeps the original slope-limit test on the hit). MoveExit = 0.
- Rest/Stable 012deeb0: contacts -> Rest 1, Stable 0; else 0/0.
- Alignment 012dec50 (AlignObjectWithContact): target pitch = clamp(angle, Min, Max) − π/2 (0 off the ladder), slewed
  at 3.0 rad/s × clamp(|v|/MaxVelocity, 0.5, 1); engine rotation = YPR(yaw, pitch, roll) written back via `setPose`.

### 2.7 Water query 0133ca80 -> 012e67c0 [D] (every `waterRate` steps, bodies with collision and not CollideLiquids)
Outputs: +0x68 distance, +0x6c origin distance, +0x60 state, +0x64 resource, +0x70 surface normal, +0x7c flow.
1. Boats (0x400/0x8000) -> 012e6140 (section 2.12). Start: normal = up, flow = 0; state 0 -> FLT_MAX
   distances, state 3 -> −FLT_MAX.
2. R = max(|Touching|, |Submerged|, MaxVelocity·MaxCatchUp·step) + 1. Ray up (static only, ignore mask 0xfffffffe) -> t0
   (or R); top = p + up·t0·0.9999; ray down (static only) length t0 + R -> t1.
3. Five rays down from top + {0, ±0.1 z, ±0.1 x} (table 019c6660), length t1, static + liquid + river (mask
   0xfffffff5): first hit whose normal is within 70° of up is the surface (normal from 01391210; river flow from the
   triangle texture coordinates: along increasing v).
4. Ray down for waterfalls (mask 0xfffffffb): a hit makes the body dry (state 0, FLT_MAX, resource −1) unless a surface was
   found and the waterfall face is steeper than 45°.
5. Surface found: depth = t_hit − t0; distance = Floating (+0x98) + depth; origin distance = bound centre y + distance;
   resource = hit object +0xdc; state 0 (depth > −Touching, resource −1) / 1 (> −Surface) / 2 (> −Submerged) / 3.
   Not found: states 1/2 -> 0, FLT_MAX, resource −1.
The 0xd5 sensor (`hyz`, existing NativePhysics code) reports these Body fields unchanged: WaterContactState, Distance /
ObjectOriginDistanceFromWaterSurface, WaterContactResourceType, LadderContact, Contact, Rest, Stable.

### 2.8 Horse 0x1a1 (`dba`, Java 3334, sender `cja`) — handler 01333e40 [D], SFHorsePhysicsController 01611b2c [D]
Ctor 012d8370; vtbl +0x08 012d88c0, +0x14 012d8940, +0x20 012d8570, +0x24 012d87e0, +0x28 012d88a0, +0x2c 012d8980;
+0x1c type 6. Mask -> wire -> XML name (serializer 00ff2c00) -> ctrl offset (ctor default | Java create value):
1 V AssignGUID | 2 delete | 4 Active +0x08 | 8 elI Forward +0x78 | 0x10 elJ Backward +0x79 | 0x20 elK Right +0x7a |
0x40 elL Left +0x7b | 0x80 amE Jump +0x7c | 0x100 dqr TurnRadius +0x44 (2.0|2.25) | 0x200 elM YawOrientation +0x40 (0|0)
| 0x400 elN LeanAngle +0x48 (0.25|0.15) | 0x800 elO JumpHeight +0x4c (1|2) | 0x1000 elP FallSteeringAcceleration +0x50 |
0x2000 elQ FallSteeringMaxVelocity +0x54 | 0x4000 elR PitchSpeedStartAttenuateAngle +0x58 | 0x8000 elS
PitchSpeedEndAttenuationFactorOfMaxSpeed +0x5c (0.7|0.6) | 0x10000 elT LoosingControlVelocityFactorOfMaxSpeed +0x60 |
0x20000 elU TimeFromZeroToMaxSpeed +0x64 (0.6) | 0x40000 elV TimeFromMaxToZeroSpeed +0x68 (0.4) | 0x80000 elW
TimeToMaxTurnRate +0x6c (0.2|0.3) | 0x100000 elX MaxYawSlideAngle +0x70 (no reader) | 0x200000 elY TurnAttenuationFactor +0x74.
Java [J]: create mask 1|0x100..0x200000 (V = 1) from `doTick`; mount `je` = mask 4 Active 1 then 0x88 mask 8 attach;
dismount `jf` = mask 4 Active 0 (no detach, no delete); input mask 0x78 (z<-0.5 Forward, z>0.5 Backward, x<-0.5 Right,
x>0.5 Left), jump mask 0x80. Create continues into the update path; not found -1; bits 8..0x80 wake.
Step 012d8570 (Active only): throttle ±dt/TimeFromZeroToMax (grounded, reset on reversal; idle decays), turn rate 012d97d0
(dyaw = 2 asin(min(max(|v|,2|r|)e, R)/2R)·r, negated in reverse), lean/pitch 012d9220/012d9060 (pitch from the ground slope
along the heading, lean ±LeanAngle while galloping), rotation YPR written to the engine; grounded+Jump: v.y = √(−2 g.y
JumpHeight) (012d8e50); grounded: drive 012d92e0 = walk ground direction 012d7560, V = MaxVel·013d4e40·013d4ef0·(1 −
|r|·TurnAtt)·|throttle|, force (g·V − v)/dt; air: steer 012d9550 (as 012d7a80). Gravity + friction only when not driven
and no jump; 0136a120. Post 012d87e0: no Jump, contacts -> 0133e8c0 stick 0.25 m down. Rest 012d8980: grounded and no
throttle/turn -> Rest 1, Stable = no movable contact. vtbl+8: turn + lean with the frame time.
Mount/dismount, rider side [J]: `ltk` 0x88 mask 1 collision off/on for rider + its object; `gvv` 0x3b2 relation (rider
on mount, DeltaPos (0,2,0)) / 0x90 removal; MaxVelocity to the mount via 0x88 mask 2. Rider body: visual_dev
AttachmentPhysicsState (already present). Water: Java swaps to mount swim 0x23d (`biv`) and back.

### 2.9 Hover 0x203 (`eyf`, Java 3336, never sent) — 01336ca0 [D], SFHoverPhysicsController 01611bec [D]
4 Active +0x08 | 8 Orientation +0x48 | 0x10..0x200 Hover Forward/Backward/Left/Right/Down/Up +0x54..+0x59 | 0x400
YawTurnFromLeftRight +0x38 | 0x800 YawTurnRate +0x5c (1.5) | 0x1000 MaxHoverAcceleration +0x60 (10) | 0x2000
MaxHoverVelocity +0x64 (10) | 0x4000 FloatDownwards +0x68 (1) | 0x8000 ForwardDirection +0x3c (create only). Create
returns 0 without the update path. Force 012dd780: turn 012dd620, input dir -> (dir·MaxVel − v)/dt capped at MaxAcc;
idle -> −up (FloatDownwards) or −v̂; no gravity. vtbl+0x2c nop (Stable/Rest 1/1).

### 2.10 Mount swim 0x23d (`aeb`, Java 3342, sender `biv`) — 01338740 [D], SFMountSwimPhysicsController 01611cac [D]
Ctor 012df510, vtbl +0x08 012df7e0, +0x14 012df820, +0x20 012df690, +0x28 012df7b0, +0x2c 012df840 (swim Rest).
| Mask | Wire | Name | Ctrl | Default |
| --- | --- | --- | --- | --- |
| 4 / 8 | Active / Orientation | Active / Orientation (no reader) | +0x08 / +0x78 | 0 |
| 0x10..0x100 | pW pX pY pZ amE | SwimForward/Backward/Left/Right/Jump | +0x84..+0x88 | 0 |
| 0x200 / 0x400 / 0x800 / 0x1000 | qc qd qe qf | JumpAngle / JumpVelocity / MinTimeBetweenJumps / MinTimeOnSurfaceBeforeJump | +0x8c..+0x98 | 1.0995574 / 10 / 1 / 1 |
| 0x2000 / 0x4000 | qi qj | Min/MaxWaterDriftingSpeed | +0x9c / +0xa0 | 3 / 8 |
| 0x8000 | amF | YawTurnRate | +0xa4 | 1.0471976 |
| 0x10000 / 0x20000 | qg qh | MaxRise / MaxSwimAcceleration (gains +0x58 / +0x68) | +0xa8 / +0xac | 4 / 5 |
| 0x40000 / 0x80000 | amG qk | MaxSwimVelocity / ForwardDirection (also create) | +0xb0 / +0xb4 | 3 / (0,0,-1) |
Java [J]: create 0x7FE01 (MaxSwimAcc 15, MaxSwimVelocity 3.5 "r_Bluetail Runner" else 3.0), Active mask 4 (mount state
10 on / 2 off), input 0x1F0 (Right x<-0.5, Left x>0.5, Jump y>0.5, Forward z<0.5, Backward z>-0.5 as decompiled).
Wake on true values. Step 012df690: turn 012e0420/012e00d0 (yaw ± YawTurnRate·min(now−last, 0.08), mirrored reversing),
force 012df8e0 = reduced swim force (speed MaxSwimVelocity, jump along +ForwardDirection, horizontal only Forward≠Backward,
brake in still water, contact slide skips the vertical force, float approach(+0x58, −d, v_n, state 3 ? speed : 0)),
0136a120, surface settle, force cleared.

### 2.11 Tank 0x270 (`hxj`, Java 3344, sender `kwb` = warhulk land vehicles) — 01338ec0 [D], SFTankPhysicsController 01611ce0
Ctor 012e0600. Masks: 8/0x10/0x20/0x40 Forward/Backward/Right/Left +0xfc..+0xff (wake on mask bits 0x78); 0x80 TurnRadius
(1); 0x100 YawOrientation (0); 0x200 Accel (2); 0x400 Decel (3); 0x800 RollToRestDecel (3); 0x1000 BackwardSpeedMult (.75);
0x2000 VelMultThresholdAngle (.4); 0x4000 VelMultBoost (.3); 0x8000/0x10000 MaxPitch/RollRockAngle (π/4); 0x20000
MinObjectCollisionRadius (3, no reader); 0x40000/0x80000 TurnAccel/TurnDecel (.95/.55). Java create 0xFFF81 from
landvehicleinfolist.xml. Step 012e0820: water state 2/3 -> stop; turn 012e17a0, tilt 012e18e0 (13 down rays 012e72f0),
drive 012e15f0 (ground direction 013d3f10 eps .02, speed 012e1070, slope factor 012e0f30), else gravity; 0136a120.
Post 012e09a0: snap 0.25 m down. Rest 012e0bd0. vtbl+8 012e0a60: turn + rocking spring 013d7ec0 (k 25, c 6).

### 2.12 Boat 0x204 (`fea`, Java 3337, sender `fby`) — 013370e0 [G; returns D], SFBoatPhysicsController 01611c2c
Ctor 012ddc70. 4 Active +0x08 | 8/0x10/0x20/0x40 elI elJ elL elK Forward/Backward/Left/Right +0x48..+0x4b | 0x800 qk
ForwardDirection +0x3c | 0x80 amF YawTurnRate +0x4c (0.4) | 0x100 fVG MaxAcceleration +0x50 (1) | 0x200 fYi
MaxForwardVelocity +0x54 (3) | 0x400 fYj MaxBackwardVelocity +0x58 | 0x1000 fYk MaxDistFromSurface +0x5c (10) | 0x2000/
0x4000 fVI fYl TurnAcceleration / TurnDecelerationRate (0.75/0.35) | 0x8000 fVK ZeroVelocityTurnFraction (0) | 0x10000 fYm
MinObjectCollisionRadius (create only, 10). Create returns 0 without the update path; -1 failures; true values wake.
Java [J]: create 0xe781, Active 4, input 0x78 (Forward z>-0.5, Backward z<0.5, Right x>-0.5, Left x<0.5).
Step 012ddd30/012ddea0 by water state: 0 gravity; 2 with Forward≠Backward thrust along the yawed ForwardDirection minus
up·d, |f| ≤ MaxAcc (forward-only thrust uses MaxBackwardVelocity as decoded); 2 idle brake; 1/3 rise/sink towards the
surface. Steering 012de340 -> next rotation; 0133f460 runs the rotation sweep 0133d640 (spheres swept between rotations,
slerp(toi·0.999) on a hit) for 0x400/0x8000 only, then the engine rotation write. Collision response uses 013d48b0 for
boats (crease candidates cross(up,n)+…, eps 1e-5) instead of 013d3f10. Pair filter 013d9160 (boat part): skips
static/spawnable objects smaller than MinObjectCollisionRadius and ladder/character/mount/smallboat/elevator types.
Water query 012e6140 (0x400/0x8000): 13 unrotated probes from pos + (0,R,0) down 2R against liquid/river/waterfall,
hits with n.y ≥ 0.5 averaged; distance = Floating + avg; states by Touching/Surface/Submerged as 012e67c0.

### 2.13 Platforms, dynamic pairs, LadderContact facing, 0x88 mask 0x20 (platform module, no request ids)
- Collision detector (world +0x15c, 012e4890 [D]: flag 0, mask 0x10010); pair filter 013d9160 [D] for every candidate:
  skip when (type & 0x1ebfc0) && !(type & 0x9e20), or type & 0x10010. **Characters, mounts, small boats, wildlife and
  monsters never block anyone (no player-vs-player / player-vs-mount collision in the original)**; blocking dynamic
  types: tank 0x200, large boat 0x400, elevator 0x800, spawnable 0x1000, medium boat 0x8000; tombstones (0x10) and
  targetable non-colliders (0x10000) never block. Port: such bodies are offered to the sweep as sphere collections at
  their pose (StaticScheme spheres [I], no DynamicScheme), contacts marked otherDynamic and refreshed against the body.
- Carry 0133e1a0/0133e5a0 [D math]: platform = animation-type controller (ping-pong/key-frame/dragon/stream); rider types
  0x40/0x80/0x100 (+0x8000 on 0x400): target = Δp + rotate(inv(q0)·q1, rider − p0), moved when > 0.0001 m, swept with
  ignore 0xc00c0 and the platform excluded; rider rotation unchanged. Port [I]: rider = body in contact with the
  platform (AnimatedInfluence volumes not compiled), Δ = the platform body's pose change since the last step.
- LadderContact 0125e940 [D]: f = yaw-only(rotation)·(0,0,−1); ladder normal = triangle plane normal turned by the
  ladder (contact normal for non-mesh); true if π/4 (0125e760) > acos(clamp(−f·n)).
- 0x88 mask 0x20 012e9250 [D]: no controller -> −1; else response 0x387 `ffs` gbg = 1. Not sent by Java.

### 2.14 Remaining physics-manager ids (misc module)
Receipt 0xce for all except 0x59e (dispatcher skips it) [D]; 0x565 `gaw` has no case (logged, no receipt) [D].
- Force stage of 0133f460 [D]: 0136a8a0 applies the +0xcc force-event list (ApplyIfInContact / ApplyIfNotInContact,
  force·(1/dt), CapForceInXZPlane) and force fields 0133f810 (only controller types 1/2/3/6/7, acc 013f5d20 ·
  impulse scale); ExternalForce = force ≠ 0. Port: stepBegin rewrites Body::impulses (0x88 events become Δv/dt as
  0136aa50), stepEnd empties the queues (0133bd40).
- 0x230 `eoc` force field 013379f0: shapes 0x10 OBB / 0x28 sphere / 0x40 cylinder-as-OBB; types directional / radial
  (k = clamp(1−|d|/R) or clamp(|d|/R) by sign) / cylinder; −1 without shape or type; Active ignored.
- 0x87 `dmf` 01333140: relative force event, rotated by type 1/2/4/8/16; −5 not found, 1 static; Java sends a zero force
  with duV = true (+0xbc list, never applied) -> only a wake.
- 0x8b `gfn` 01333520: Gravity, step, MaxSimulationStepsPerFrame, WaterCheckEveryNthFrame, MaxNonContactSpeed,
  RepulsiveSpeed into the Simulation settings; other flags stored and reported (0x100 parking 0x583 not done).
- 0x23e `ivs` -> 0x23f `gij` (bound sphere / CanWalkOnWater); 0x59e `ado` -> 0x59f `lpc` (scheme spheres/box);
  0x578 `hal` -> 0x579 `oc` (scheme swap not applied: no scheme loader); 0x4d3 `khc` -> 0x4d4 / set type;
  0x294 `kwh` -> 0x295 (no influence objects).
- 0x37c `emh` SimpleStream controller 0133a860 (012d6690/012d6860/012d6710): kinematic sample stream, separate from
  Codex's 0x236/0x382.
- Records only (attachable, original −1 returns, no motion): 0x221 `mad` ping-pong (Java `dwv` **elevators**: masks
  8 positions, 0x10 rotations, 0x20 speed, 0x40 acceleration, 0x80 wait, 0x100 looping; step 012ce080 [G] not
  implemented), 0x313 key-frame, 0x43e dragon (no `ced` responses), 0x2f9 volume modifier (no effect).

### 2.15 Remaining sensor-manager ids (sensor module; receipt 0xd0 `fwe` posted by the module, ckF reset per request)
- 0xa1 `jgd` motion state 0130ea40 / report 013f63d0 [D/G]: per step (stepEnd), window/counter (mask 4 --, 8 ++, 0x10 = 0),
  report 0xd6 `wo` (velocity, counter) when due, v changed and |Δv| ≥ Delta. Senders `izh`, `blg`.
- 0x209 `gxv` camera water 0130f750 / 012f27a0 / 012e7020 [D]: once per frame, ray from eye + (0,20,0) down 40 m against
  liquid/river -> 0x20a `eiq` fnB = t − 20, fnC = resource. Sender `jfd` (underwater effect). Eye from the engine hook.
- 0x33a/0x33b sphere, 0x33d/0x33e AOI (kqf / fif / joe) [G/I], 0x33c delete for these kinds, 0x5ba modify radius [G]:
  senders are server-side or `kcp` (warhulk gun) — not in normal client play.
- Bookkeeping + reported: 0x9c (sender `dqh` never instantiated), 0x9d, 0x180, 0x20c, 0x29f, 0x290 (`iby` on removal [I]),
  0x48f (debug overlay `kaa`), 0x684; 0x52c consumed without receipt (no native handler).

## 3. Coverage

Status: **impl** = implemented (compile only), **partial**, **records** = request bookkeeping / responses with the
original return codes but no simulation, **elsewhere** = handled by existing main-tree code. Java = sent by the
1048 Java client in normal play [J].

### 3.1 SFPhysicsRequestManager 013327c0 (24 ids)
| Id | Class | Java sender | Status | Where | Evidence |
| --- | --- | --- | --- | --- | --- |
| 0x87 | dmf relative modify | izh (zero force) | impl | misc | D |
| 0x88 | igp modify object | many | elsewhere (NativePhysics); mask 0x20 added | platform edit | D |
| 0x8b | gfn system modify | kjn (0xe8), fwx admin | partial (settings; flags stored, parking 0x583 not done) | misc | D |
| 0x17e | kzf walk | aix fei | elsewhere (NativePhysics) | – | D |
| 0x1a1 | dba horse | cja | impl | mount | D |
| 0x202 | kf swim | fim | impl | water | D/G |
| 0x203 | eyf hover | none | impl | mount | D |
| 0x204 | fea boat | fby | impl | boat | G (returns D), step D |
| 0x221 | mad ping-pong (elevators) | dwv | records (no motion) | misc | G |
| 0x224 | kel ladder | mu | impl | water | D/G |
| 0x230 | eoc force field | SFSpecialEffectPhysicsForceFieldAtom | impl | misc | D |
| 0x236 | afq stream controller | bvi ctw izh | elsewhere (Codex) | – | – |
| 0x23d | aeb mount swim | biv | impl | mountswim | D |
| 0x23e | ivs object info | kfz (bkm unused) | impl | misc | D |
| 0x270 | hxj tank | kwb | impl (rocking/ray cull partial) | tank | D |
| 0x294 | kwh animated influence | khe (never called) | records (0x295, no influence objects) | misc | G |
| 0x2f9 | jki volume modifier | none | records (no effect) | misc | G |
| 0x313 | kev key-frame | none | records | misc | D |
| 0x37c | emh simple stream | ajq bvi (client), emt (server) | impl | misc | D/G |
| 0x382 | gag stream sample | ajq ctw emt | elsewhere (Codex) | – | – |
| 0x43e | byv dragon | alp enj | records (no flight, no `ced`) | misc | D |
| 0x4d3 | khc physics object type | none | impl | misc | D |
| 0x578 | hal scheme swap | ber gop kso | partial (0x579 answer, swap not applied) | misc | G |
| 0x59e | ado scheme query | kcp kfz | impl (0x59f, no receipt as original) | misc | D |
Not dispatched: 0x565 `gaw` (no case: logged, no receipt; no Java sender), 0x8a `zc` (abstract base).

### 3.2 SFSensorRequestManager 0130b960
| Id | Class | Java sender | Status | Where |
| --- | --- | --- | --- | --- |
| 0x9c | eqr collision | dqh (never instantiated) | records (no ky/ees hits) | sensor |
| 0x9d | iga heavy collision | none | records | sensor |
| 0x9e | fpk line sweep | many | elsewhere (Codex, mw_combat) | – |
| 0x9f | kef positional report | many | elsewhere (Codex, mw_combat) | – |
| 0xa0 | diu physics state -> 0xd5 | izh blg | elsewhere (NativePhysics); LadderContact facing added | platform edit |
| 0xa1 | jgd motion state -> 0xd6 | izh blg | impl | sensor |
| 0x179 | ela object load | lob | elsewhere (mw_engine; 0x17a notifications missing) | – |
| 0x180 | fai contact angle | none | records | sensor |
| 0x1a4 | pd area load | lob agp cep | elsewhere (mw_engine) | – |
| 0x209 | gxv camera water -> 0x20a | jfd | impl (needs the mw_engine camera hook) | sensor |
| 0x20c | jmi animated contact | none | records | sensor |
| 0x244 | ijh movement -> 0x245 | izh blg | elsewhere (NativePhysics) | – |
| 0x290 | jbm object life | none | records (`iby` on removal [I]) | sensor |
| 0x29f | cyx collision impact | none | records | sensor |
| 0x33a / 0x33b | fkv / elo sphere | server (ahv eal ibv emw), kcp | impl [G/I] | sensor |
| 0x33c | agc delete | many | Codex areas; other GUIDs fall through to the sensor module (mw_combat edit) | both |
| 0x33d / 0x33e | geb / eij AOI | server (idi jvv eka) | impl [G/I] | sensor |
| 0x39c | jlc move static position | eal hsl | elsewhere (Codex areas only) | – |
| 0x48f | fsi level | kaa (debug overlay) | records (no `doy`) | sensor |
| 0x52c | fbi router | ajt (server) | consumed, no receipt (no native case) | sensor |
| 0x5ba | hqy modify radius | eal idi (server) | impl | sensor |
| 0x67d / 0x67f | ick / fzb AOE | cdd fob | elsewhere (Codex) | – |
| 0x684 | jnp DOI | none | records | sensor |
| 0x5a9..0x5ac, 0x67e, 0x680, 0x685..0x687, 0x398, 0x3af | aliases / native-internal | none (no Java proxy) | not routed (never arrive from Java) | – |

### 3.3 Physics internals
| Item | Status | Evidence |
| --- | --- | --- |
| Water query 012e67c0 (rays, thresholds, waterfall, resource, normal) | impl | D |
| River flow direction | code present, **no data** (no UVs in the x64 collision catalog) | D |
| Boat water query 012e6140, boat solver 013d48b0, rotation sweep 0133d640 | impl | D (per-pair rotation sweep I) |
| Dynamic-vs-dynamic pairs (013d9160 type filter) | impl; other bodies as StaticScheme spheres, treated static during the sweep | D filter, I shapes |
| Player-vs-player / player-vs-mount collision | none **in the original** (filter) | D |
| Platform carry 0133e1a0/0133e5a0 | partial (riders by contact, no AnimatedInfluence volumes) | D math, I support |
| Elevator motion (ping-pong 0x221 step 012ce080) | not implemented; elevator props have no Body in this port (ensureBody fails) | G |
| Force-event list / force fields (0136a8a0, 0133f810) | impl | D |
| Volume modifiers (0133f980) | not applied | G |
| LadderContact facing test 0125e940 | impl (edit of the 0xd5 sensor) | D |
| Ray face culling (012ea330 modes) | both faces hit | I |
| SFPhysicsController +0x20 base velocity, dynamics +0xcc platform list, +0xa0 list | kept 0 / empty | I |
| Per-frame vtbl+0x08 call site | once per engine frame after Simulation::run | I |

## 4. To verify (test phase)
- Java life cycles with receipts: create -> 0xce ckF -> 0x88 attach for swim/ladder, horse (mount `je`/dismount `jf`,
  rider collision off/on, 0x3b2 relation), mount swim (water switch), boat, tank; 0xa1/0x209 sensors with their
  acknowledge loops (window 10).
- Inputs are cleared after every frame with steps (vtbl+0x28): check that Java resends held directions each frame
  (horse, mount swim, boat, tank); mount swim/boat Java input with no key sets opposite directions (as decompiled).
- Horse: gallop speed vs 0x88 mask 2 MaxVelocity, turn radius, lean/pitch, jump, 0.25 m stick; engine pose writes
  (setPose) from inside the step.
- Boat: forward thrust limit (MaxBackwardVelocity as decoded), turning, rotation sweep against docks, the
  MinObjectCollisionRadius filter vs terrain tiles/docks; standing on a deck (friction, carry is not applied to boats).
- Dynamic pairs: no collisions among players/mounts/monsters; tombstones no longer block (static behaviour change);
  tanks/boats/elevators/spawnables block.
- Misc: 0x88 force events now Δv/dt (0136aa50) instead of the previous force (catapult); knockback/vortex fields.
- 0x209: camera key used by `jfd` vs `audioLookup`, underwater detection; 0xa1 report order vs 0xd5/0x245.
- Previous swim/ladder items: floating depth/Rest, dive/rise, climb-out, jump timers, ladder props (type 0x20), snap,
  alignment; ray sidedness; probe-length object; river flow needs UVs (`Host::riverUv`).
