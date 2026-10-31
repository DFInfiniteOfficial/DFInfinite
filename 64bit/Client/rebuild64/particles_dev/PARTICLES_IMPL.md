# Particle and render-box implementation (isolated, 2026-10-25)

## Status — compile-only, partial implementation

Only `C:\DFInfinite64\rebuild64\particles_dev` was written. No main integration, game/client/server launch, tests, shader execution, deployment or commit. The static x64 Release library and generated **copies** of current middleware compile with MSVC `/W4 /WX /permissive-`, static CRT. This is not complete particle compatibility or validated visual fidelity.

Implemented: explicit quad/explosion field masks and receipt protocol; API-independent analytic reference equations; original launch-mesh layout, normals, corners, UVs and index winding; original-shader D3D9 adapter; render-box field updates; bounded, disabled-by-default rain/snow **preview**; integration check preparation. Missing: standard and Tri1 simulation/drawing, exact render-box simulation/drawing and camera relations, original global draw ordering, full HDR/depth/motion-blur integration. Do not mark those complete based on compilation.

## Architecture

- `src/particle_model.*`: no D3D/Win32 includes. Plain emitter parameters, analytic reference samples, original quad/explosion mesh data; separate render-box preview state, collision callback and geometry.
- `src/particle_system.*`: generated typed requests into persistent emitter parameters, GUID/engine-placement callbacks, atomic candidate parameter updates, `0xd9 cx` / `0xcb agy` receipts. Standard/Tri1 requests explicitly fail and report unsupported internals; no fake success.
- `src/particle_d3d9.*`: only backend-dependent part. Reuses `LegacyEffect`, original `.teq/.frag` files, catalog texture resolution, `readAsset/readTexture/uploadTexture`. Does not change assets or generate replacement shaders. Simulation can feed a later backend without importing D3D headers.
- `src/particle_random.hpp`: original CRT LCG and small-range helper, caller-selected seed. Seed parity remains unknown.
- `tools/integrate.*`: exact-anchor, source-hash guarded preparation of middleware/CMake copies; future `-Apply` exists but was not run.

## Original evidence and corrections to the starting spec

Original DLL: `Build/All/Bin/sfmiddleware_backup_pre_borderless.dll`, SHA-256 `910cec4b80c3ce8a73c43780b76662a7421e1d7961b4dd7e4c31eb3983557aed`. `tools/research.py` imports the original `rebuild64/tools/disasm.py` with bytecode writes disabled. Captured functions, vtables and constant values are in `evidence/`. Ghidra C in `Source/native/sfmiddleware/functions` is corroborating evidence, not proof of register arguments or missing fields. Shader/Java/XML hashes are in `evidence/assets.json`.

| Original evidence | Finding / port consequence |
|---|---|
| 0131c450 / 0131c320 | Particle dispatcher and conditional receipt law; response 0xd9, not generic environment response. |
| 0131d600 / 0131df90 | Quad/explosion create, move, modify and delete; ScaleY and texture are create-only for quads. Delete bit 2 takes precedence over modify (unless create bit 1). |
| 0134c220 | Quad parameter allocation, mesh pointer at +4, motion blur default 1, ScaleY default 1. Not a CPU Euler simulation. |
| 0134b730 | Shared quad mesh: normalized random xyz from a cube, random launch phase w; 40-byte stride with particle index; four corners ±0.5 and indices 0,1,2 / 0,2,3. |
| 0134bd90 | Explosion mesh: 20-byte XYZ/UV stride, same corner and UV layout/index winding. |
| quadparticle.teq, physics.frag | Shader simulates lifetime/trajectory/gravity/wind/pull analytically; gravity direction is fixed (0,-1,0), **not** the physics-world acceleration vector. Acceleration term is direction × acceleration × age, not age squared. |
| eparticle.teq | Clamped lifetime with 0.99999 at the end, scale/rotation linear, colour interpolation uses lifetime cubed; atlas frame floor(side² × lifetime). |
| 0124b880 / 014f497c | Two CRT draws per range call, second multiplied by 1/32767; remainder-based range helper. LCG multiplier 214013 and increment 2531011. Original seed/previous consumers not recovered. |
| 0134a390 / 0134a680 / 0134aaa0 | Pool allocation / texture assignment / pool removal respectively. Spec's label “restart/emit 0134a680” is misleading; do not build an emitter integrator from that label. Standard/Tri1 internals still need tracing. |
| 01304aa0 / 012ff950 / 012ff9c0 / 012ff9f0 / 012ff980 | Render-box modify bits 2 main colour, 4 impact start colour, 8 impact end colour, 0x1000 starting direction. **No texture modify bit.** |
| 0130522a..0130524a + constant 01624408 | Render-box swing update flags write fixed **32768.0f** to radius/frequency; create copies supplied fields normally. Disassembly corroborates Ghidra's surprising constant. Preserve, then investigate call-site impact in later visual verification. |
| 013dcff0 / 013ddaf0 / 013dd350 / 013dd930 | Render-box placement/wind changes produce newly exposed box strips; ray origins sample X/Z regions with Y=center+0.9×extentY; optional segment collision; not generic falling point particles. |
| 013c3010 / 013c32a0 / 013c45b0 | Original render-box main FVF XYZ|TEX1 stride20; impact XYZ|DIFFUSE|TEX1 stride24; quads, texture scroll, swing and periodic impacts; per-line and per-particle drawing variants. Preview is not a port of these whole functions. |
| 013c1230 / 013c21f0 | Original batched particle parameters/texture groups. Exact cross-effect transparent sort and HDR pass ordering not yet recovered. No claim of proven “no sorting”. |
| Java SFSpecialEffectParticleAtom / ExplosionParticleAtom | Java special-effect XML creates and updates requests; `cx` is consumed as Java response 5888; supply correct receipt on requested success/failure. No new particle-info query class was found in these entries. |
| Java SFSpecialEffectRenderboxAtom / age / kun | Render box follows camera using 0x235, amv=from camera, amw=to box; cleanup removes relation then 0x7e object. Camera relation remains a missing integration dependency. |

## Coverage conventions

**implemented** below means code exists and compiled, NOT visually verified. **partial** means field/state exists but at least one required rendering/host behaviour remains incomplete. **missing** means not implemented. The table covers the particle/render-box/hit entries requested, plus their direct relation dependencies; unrelated animation/material/light requests belong to visual_dev.

| Request | Overall | Remaining |
|---|---|---|
| 0x83 lfg abstract base | implemented (no handler) | Original abstract dispatch remains unclaimed; no receipt fabricated. |
| 0x84 ces standard | missing | Concrete request rejected with -1 and 0xd9 when requested; entire emitter/simulation/draw path remains. |
| 0x85 nf Tri1 | missing | Concrete request rejected with -1 and 0xd9 when requested; authored vs1_1 parameter/tables/mesh path remains. |
| 0x129 euu quad | partial | All field masks, original analytic shader and geometry; seed, ordering, render passes and runtime fidelity unverified. |
| 0x27b izd explosion | partial | All field masks, original shader and geometry; depth selection law and HDR/motion targets require host integration. |
| 0x233 aqo render box | partial | All fields captured and recovered modify bits applied; exact simulation/draw missing. Preview is disabled. |
| 0x235 kun camera relation | missing | Main relation manager must support camera pose and shared object registry; this package does not steal unrelated relation requests. |
| 0x1f9 lkx bone-emitter relation | missing | Bone direction follow stage needs visual relation integration; shared object pose polling alone does not modify quad start direction. |
| 0x24d zh procedural hit | missing / deferred | Per-bone procedural response belongs after actor track sampling, outside particle simulation; do not fake a cosmetic hit with particles. |

## Field coverage

Common concrete request fields: `aYz`/`bT` target, `ada` recipient, `GUID` request GUID, `V` AssignGUID, `jse` ConditionalReceipt, `awP` Receipt. Implemented for quad/explosion/box through host callbacks. For standard/Tri1, only recipient/request GUID/receipt flags are used to report unsupported failure; target/AssignGUID and all effect fields are missing.

### 0x84 `ces`

| Field | Status | Detail |
|---|---|---|
| `aYz` | missing | See request summary. |
| `ada` | implemented | Used for explicit unsupported failure receipt only. |
| `cwI` | missing | See request summary. |
| `cwJ` | missing | See request summary. |
| `cwK` | missing | See request summary. |
| `V` | missing | See request summary. |
| `jse` | implemented | Used for explicit unsupported failure receipt only. |
| `ConstantSize` | missing | See request summary. |
| `cwy` | missing | See request summary. |
| `cwz` | missing | See request summary. |
| `aAE` | missing | See request summary. |
| `GUID` | implemented | Used for explicit unsupported failure receipt only. |
| `cww` | missing | See request summary. |
| `cwH` | missing | See request summary. |
| `cwB` | missing | See request summary. |
| `cwC` | missing | See request summary. |
| `cwG` | missing | See request summary. |
| `cwA` | missing | See request summary. |
| `Position` | missing | See request summary. |
| `awP` | implemented | Used for explicit unsupported failure receipt only. |
| `cwD` | missing | See request summary. |
| `cwE` | missing | See request summary. |
| `cwF` | missing | See request summary. |
| `dBv` | missing | See request summary. |
| `cwx` | missing | See request summary. |
| `TextureName` | missing | See request summary. |

### 0x85 `nf`

| Field | Status | Detail |
|---|---|---|
| `aYz` | missing | See request summary. |
| `ada` | implemented | Used for explicit unsupported failure receipt only. |
| `V` | missing | See request summary. |
| `jse` | implemented | Used for explicit unsupported failure receipt only. |
| `GR` | missing | See request summary. |
| `GA` | missing | See request summary. |
| `Gy` | missing | See request summary. |
| `GUID` | implemented | Used for explicit unsupported failure receipt only. |
| `GJ` | missing | See request summary. |
| `GG` | missing | See request summary. |
| `GH` | missing | See request summary. |
| `GI` | missing | See request summary. |
| `Gw` | missing | See request summary. |
| `Gv` | missing | See request summary. |
| `Gu` | missing | See request summary. |
| `GM` | missing | See request summary. |
| `GP` | missing | See request summary. |
| `GK` | missing | See request summary. |
| `GL` | missing | See request summary. |
| `GO` | missing | See request summary. |
| `GN` | missing | See request summary. |
| `NumParticles` | missing | See request summary. |
| `GS` | missing | See request summary. |
| `Position` | missing | See request summary. |
| `awP` | implemented | Used for explicit unsupported failure receipt only. |
| `GQ` | missing | See request summary. |
| `Gz` | missing | See request summary. |
| `Gx` | missing | See request summary. |
| `TextureName` | missing | See request summary. |
| `Gt` | missing | See request summary. |
| `GF` | missing | See request summary. |
| `GB` | missing | See request summary. |
| `GC` | missing | See request summary. |
| `GD` | missing | See request summary. |
| `GE` | missing | See request summary. |

### 0x129 `euu`

| Field | Status | Detail |
|---|---|---|
| `aYz` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `ada` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `V` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `jse` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `GUID` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `fCk` | implemented | Create/delete/move/modify; unknown bits ignored as in original. |
| `awP` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `AnimationFrequency` | implemented | Mask decoded to parameter and bound by original shader. |
| `ColorTurbulencePercent` | implemented | Mask decoded to parameter and bound by original shader. |
| `EndColor` | implemented | Mask decoded to parameter and bound by original shader. |
| `EndRotation` | implemented | Mask decoded to parameter and bound by original shader. |
| `EndScale` | implemented | Mask decoded to parameter and bound by original shader. |
| `GravityInfluence` | implemented | Mask decoded to parameter and bound by original shader. |
| `fCr` | partial | Stored; requires host original HDR/motion pass; unsupported pass is reported. |
| `NumParticles` | partial | Mapped and draws requested count; bounded to 16383; shared pool capacity/seed parity unresolved. |
| `NumTextures` | implemented | Mask decoded to parameter and bound by original shader. |
| `ParticleAcceleration` | implemented | Mask decoded to parameter and bound by original shader. |
| `ParticleLifeTime` | implemented | Mask decoded to parameter and bound by original shader. |
| `fCm` | implemented | Mask decoded to parameter and bound by original shader. |
| `fCl` | implemented | Mask decoded to parameter and bound by original shader. |
| `fCo` | implemented | Mask decoded to parameter and bound by original shader. |
| `fCn` | implemented | Mask decoded to parameter and bound by original shader. |
| `PullAcceleration` | implemented | Mask decoded to parameter and bound by original shader. |
| `fCp` | implemented | Mask decoded to parameter and bound by original shader. |
| `RotationTurbulencePercent` | implemented | Mask decoded to parameter and bound by original shader. |
| `ScaleTurbulencePercent` | implemented | Mask decoded to parameter and bound by original shader. |
| `ScaleY` | implemented | Mask decoded to parameter and bound by original shader. |
| `StartColor` | implemented | Mask decoded to parameter and bound by original shader. |
| `StartRotation` | implemented | Mask decoded to parameter and bound by original shader. |
| `StartScale` | implemented | Mask decoded to parameter and bound by original shader. |
| `TextureName` | implemented | Create-only catalog/texture import; not synthesized. |
| `fCq` | partial | Stored; requires host original HDR/motion pass; unsupported pass is reported. |
| `WindInfluence` | implemented | Mask decoded to parameter and bound by original shader. |

### 0x27b `izd`

| Field | Status | Detail |
|---|---|---|
| `aYz` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `ada` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `V` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `jse` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `jpz` | implemented | Create/delete/move/modify. |
| `GUID` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `awP` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `DepthModifier` | partial | Stored; host render targets/selection parity missing, absent target explicitly reported. |
| `EndColor` | implemented | Mask decoded and original shader uniform supplied. |
| `EndRotation` | implemented | Mask decoded and original shader uniform supplied. |
| `EndScale` | implemented | Mask decoded and original shader uniform supplied. |
| `fCr` | partial | Stored; host render targets/selection parity missing, absent target explicitly reported. |
| `NumTextures` | implemented | Mask decoded and original shader uniform supplied. |
| `ParticleLifeTime` | implemented | Mask decoded and original shader uniform supplied. |
| `fCl` | implemented | Mask decoded and original shader uniform supplied. |
| `StartColor` | implemented | Mask decoded and original shader uniform supplied. |
| `StartRotation` | implemented | Mask decoded and original shader uniform supplied. |
| `StartScale` | implemented | Mask decoded and original shader uniform supplied. |
| `StartTime` | implemented | Mask decoded and original shader uniform supplied. |
| `TextureName` | implemented | Create-only original texture import. |
| `fCq` | partial | Stored; host render targets/selection parity missing, absent target explicitly reported. |

### 0x233 `aqo`

| Field | Status | Detail |
|---|---|---|
| `bT` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `ada` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `V` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `jse` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `GUID` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `ImpactEndColor` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `ImpactLifeTime` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `ImpactStartColor` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `ImpactTexture` | partial | Create-only in original handler; captured. Movement uses engine object requests. |
| `ImpactTextureEndScale` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `ImpactTextureStartScale` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `MainColor` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `MainTexture` | partial | Create-only in original handler; captured. Movement uses engine object requests. |
| `MaxParticleSwingFrequency` | partial | Create copies field; modify writes recovered fixed 32768.0f quirk. |
| `MaxParticleSwingRadius` | partial | Create copies field; modify writes recovered fixed 32768.0f quirk. |
| `MaxWindLerp` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `NumParticlesPerLine` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `NumberOfRays` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `aPz` | implemented | Recovered mask mapping including colour and direction corrections. |
| `aPA` | partial | Create-only in original handler; captured. Movement uses engine object requests. |
| `OffsetValues` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `Position` | partial | Create-only in original handler; captured. Movement uses engine object requests. |
| `awP` | implemented | Target / GUID service / conditional family receipt; integration callbacks required. |
| `StartingDirection` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `TextureRepeat` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `TextureScale` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `TextureScrollSpeed` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `UpdateAllLinesEveryFrame` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `UseCollisionTest` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `UseImpact` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |
| `UseWindInfluence` | partial | Stored/masked; exact render-box simulation/draw still missing; preview disabled. |

### 0x235 `kun`

| Field | Status | Detail |
|---|---|---|
| `RelationGUID` | missing | See request summary. |
| `ada` | missing | See request summary. |
| `V` | missing | See request summary. |
| `jse` | missing | See request summary. |
| `DeltaPos` | missing | See request summary. |
| `DeltaRot` | missing | See request summary. |
| `GUID` | missing | See request summary. |
| `amv` | missing | See request summary. |
| `kLc` | missing | See request summary. |
| `amw` | missing | See request summary. |
| `awP` | missing | See request summary. |

### 0x1f9 `lkx`

| Field | Status | Detail |
|---|---|---|
| `RelationGUID` | missing | See request summary. |
| `ada` | missing | See request summary. |
| `V` | missing | See request summary. |
| `jse` | missing | See request summary. |
| `GUID` | missing | See request summary. |
| `ModifyDirection` | missing | See request summary. |
| `amv` | missing | See request summary. |
| `amw` | missing | See request summary. |
| `lmX` | missing | See request summary. |
| `awP` | missing | See request summary. |
| `li` | missing | See request summary. |
| `lmY` | missing | See request summary. |
| `lj` | missing | See request summary. |

### 0x24d `zh`

| Field | Status | Detail |
|---|---|---|
| `bT` | missing | See request summary. |
| `ada` | missing | See request summary. |
| `Active` | missing | See request summary. |
| `Zp` | missing | See request summary. |
| `jse` | missing | See request summary. |
| `GUID` | missing | See request summary. |
| `awP` | missing | See request summary. |
| `lh` | missing | See request summary. |
| `Zq` | missing | See request summary. |
| `Zr` | missing | See request summary. |

## Approximations and limits (do not hide these)

1. Rain/snow preview regenerates a full volume after movement, uses a simple wind-direction adjustment, conventional billboards, sine displacement and collision-time impact births. Original uses exposed strips, retained lines, its own wind lerp and per-ray random swing, periodic impacts and two drawing variants. Preview output is intentionally **opt-in false** in both API and prepared integration. It is not faithful weather and must not be enabled as a completion shortcut.
2. Original RNG law is reproduced for small ranges; check integration chooses independent seed 1. The original shared CRT state/seed and consumers are unknown, so exact launch directions/phases differ. Host may supply its original stream instead.
3. D3D9 draws one emitter at a time in GUID map order with DrawIndexedPrimitiveUP, unlike original manager batching. No claim of original sort order, culling or particle-pool capacity parity. The CPU analytic helper is not used to replace authored shader simulation.
4. Technique 0 is selected. HDR/motion blur requests without a host-selected pass report unsupported, rather than using an arbitrary substitute. `DepthModifier != 0` currently selects depth-aware explosion shader and requires sceneDepth; this **selection rule is inferred**, not recovered. Original texture/depth coordinate space and depth encoding remain unverified. Shader files are loaded at runtime; compile-only did not run D3DX or validate the techniques on a device.
5. Prepared GameWorld integration feeds the same total clock into total and accurate time; original time wrapping/epoch parity needs recovery. Float precision follows current host conventions, not a proof of time parity.
6. Allocation defenses reject nonfinite parameters, invalid time/atlas divisors, unsupported negative power bases, more than 1024 emitters, more than 16383 quads/emitter, more than 65536 preview instances, and texture-cache growth beyond 128 entries. Those are explicit port resource limits, not recovered gameplay rules. No distance-based quality reduction is introduced.
7. Texture decoding/upload and legacy D3DX compiler are reused read-only; they are not audited by this task. Device state is captured/restored around draws; adapter references are dropped on device loss. Full device reset, HDR targets and blend-order behaviour still need coordinator work.
8. Shared engine registry makes 0x7a movement/0x7e remove work for prepared quad/explosion objects and permits externally integrated object/bone relations to move them. Camera/bone emitter relation implementations are not added here, and missing relation behaviour must not be called supported.
9. No new weather is inferred from environment percentages alone. Java's authored render-box requests and the native environment driver's placeholder weather fields remain distinct until explicit integration.

## To verify later / next implementation work

- Trace 0134ab40 and the standard/Tri1 manager constructors/update/draw paths; reconcile actual ces native mask offset (+0xac in unpatched disassembly) with stale inferred offsets in spec. Read triparticle.teq's vs1_1 constant arrays, SinTable/UVTable, lifetime/emission pool behaviour before implementing either family.
- Port 013ddaf0 exposed-strip retention, 013dd830/013ddf90 line recycling, full 013dcff0 wind law, 013dd350/013dd730 collision semantics. Then port both 013c32a0 and 013c45b0 builders and original render state/draw selection. Replace preview, don't merely enable it.
- Integrate 0x235 camera and 0x1f9 bone-emitter relations with visual_dev, GUID allocation/release, object lifecycle and original per-frame ordering; no double-dispatch or duplicate receipts.
- Recover whole-manager sorting/batching, group pool caps and shader variant selection; connect original HDR/motion/depth frame targets. Restore render targets if a future selectPass hook changes them (current hook contract is validation-only).
- Compile/link in the coordinated middleware only when isolation is lifted. The current isolated library compile and copied middleware object compile do not prove whole-DLL linking or runtime correctness.
- When owner authorizes tests later: receipt wire roundtrips and failure cases; shader compilation; spell atlas/lifetime/rotation/colour comparisons; stationary/moving camera rain and snow; wind changes; collision roofs/terrain impacts; bone following; cleanup/retire/reactivation; lost/reset device; resource/performance stress. No tests were run in this task.

## Recorded build result

- Latest compile UTC: `2026-10-25T06:18:42.042023+00:00`.
- `out/Release/dfparticles.lib` SHA-256: `4d4baa288f6c5457d3560e0a98c523a6ea28c9d4aebb70f89bf23a28b57007ba`.
- Three compiled particle objects have AMD64 COFF machine 0x8664. Copied mw_engine.cpp and mw_world.cpp also compiled under /W4 /WX.
- `out/compile.log`, `out/compile_report.json` and `out/icheck/manifest.json` preserve build/source provenance. This is compilation evidence only, not link/runtime or appearance verification.
- No compiler process remains active from this task.
