# misc_dev — cloud layer + remaining "other" engine requests

Claude, 2026-10-25. **Compile-only, isolated, NOT integrated, never run.** Own CMake (`misc_dev/out`, `/W4 /WX`),
`tools/compile.ps1` rc=0 (dfmisc.lib, never-executed dfmisc_linkcheck.exe, and the patched `mw_engine.cpp` /
`mw_world.cpp` copies compiled as objects). No existing file was modified. Evidence: `evidence/*.txt` (capstone
disassembly of the unpatched `sfmiddleware_backup_pre_borderless.dll`, `python -I rebuild64/tools/disasm.py mw ...`).
Tags: [D] disassembly, [G] Ghidra only, [I] inferred.

Files: `src/cloud_params.hpp` (API-free cloud/planet math), `src/cloud_layer.cpp` (D3D9 adapter),
`src/misc_requests.cpp` (requests), `src/misc_integration.hpp` (public surface), `src/d3dx_runtime.hpp` (original
d3dx9_32 entry points), `tools/integrate.py|.ps1`, `tools/compile.ps1`, `tools/pe_peek.py` (read-only PE helper).

## 1. Cloud layer (SFGlobalHemisphere)

The x64 client drew stardome/sun/moons but reported `cloud hemisphere draw (100dd530/103bace0) not reconstructed`
(2416 frames in `reports/sfmiddleware64_unimplemented.json`). The runtime is the middleware's statically linked
engine, not SF3DEngine.dll; the mw equivalents were located and disassembled.

### 1.1 REEnvCloudParams producer — recovered [D]
`013a4f50` (render-context per-frame reset, called by `012c6340` **before** the collection `013c5550`):

| ctx field | value | source |
|---|---|---|
| +0x568 (.x) | CloudCover | atmosphere (ctx+0x478) +0x20 |
| +0x56c (.y) | RelativeCloudCover | hemisphere (ctx+0x47c) +0x88 |
| +0x570 (.z) | CloudThickness | atmosphere +0x24 |
| +0x574 (.w) | never written | ctx is `operator new(0x5d8)` without clear (013a4b10) → 0 here [I] |

Upload: `013a6b70` slot 21, `SetVector(ctx+0x568)` [D]. Shader use (`clouds.frag`): x CLOUD_COVER, y RELATIVE_CLOUD_COVER,
z CLOUD_THICKNESS. Because 013a4f50 runs before the collection, it uses the previous frame's object pointers: nothing is
written before the first collection, and .y lags one frame behind the 0136d1d0 selection. `CloudParamsState` reproduces
that lag. The same function zeroes the 4 planet light-dir/colour slots every frame (see 1.5).

### 1.2 Fill `0129c460` [G, strings D]
Shader `ShaderSkyWind.XML` (→ `SkyShaderWind.teq`, technique 0; compiles only with the legacy D3DX9_31 path, as
`reports/shader_compile_legacy.jsonl` shows), mesh `skydome4.x` (binary .x, no .sfm exists), each hemisphere texture via
the texture manager (a failed one is logged "Could not get this texture" and skipped). Mesh load `0127fd40` [D]:
`D3DXLoadMeshFromXInMemory(data, size, 0x220 = D3DXMESH_MANAGED, device, ...)`; the rebuild calls the same export of
the x64 system d3dx9_32.dll that LegacyEffect uses. Assets load lazily on the first draw (not in the 0x50 handler; the
main registry's `fillHemisphere` hook stays unset, so a fill failure does not produce the original -1 receipt).

### 1.3 Draw `013c5ec0` [D]
Pass order `012c6340` [D]: sky before planets 13c6150, planets 13c5820, sky after 13c61e0, hemisphere 13c5ec0 (same as
the engine DLL's 100dca50). World = `Scaling(s,s,s) * RotationQuaternion(+0x34) * Translation(+0x28 + camera position)`
(the camera is not added when render-context byte ctx+0 is set; [I] clear in the client). Effect setup through the normal
upload `013a58d0`; `SetTechnique` + `Begin(&passes, 1)` (`01256790`), for each pass every mesh subset `DrawSubset`
(mesh+0x48 vtbl+0xc), `EndPass`, `End`.

### 1.4 Layer textures `0136d1d0` [D] and `013a6230` [G]
REPTexture0 = shader texture-map slot 0 = `textures[a']`, REPTexture1 = slot 1 = `textures[b']`, REPCurrentCloudTexture
(slot 8) = hemisphere +0x60 = `textures[b']`, where a'/b' are the floor/ceil sides after the parity swap. Example 8
textures, cover .62: slot0 = 5, slot1 = 4, relative .66 → `lerp(tex5, tex4, .66)`. In the main feed `layer0` is +0x60
(= slot 1) and `layer1` is slot 0 (consistent with its comment, easy to misread). Constants 01624378 = 1e-4,
016246c4 = .999, 016246c8 = .9999 [D]; index conversion uses fistp under control word |0xc00 (chop) [D]. The selection
runs on the textures actually loaded (the main one uses the name count).

### 1.5 Planet slots for the sky shader [D] — **discrepancy with the main feed**
`013a54f0` and the 013a6b70 position upload walk the Intensity map with `0136f000`, which is the **decrement** iterator
(isnil → +8 rightmost; else left subtree max / climb): slot 0 = **highest** Intensity. The main `EnvironmentRenderFeed`
iterates ascending and keeps inactive slots across frames, while 013a4f50 zeroes the 4 dir/colour slots each frame. The
cloud layer uploads its own values for its effect only (REEnvPlanetaryLightDir1-4, LightColor1-4, LightColorAveraged);
**the main feed is unchanged and probably needs the same fix for terrain/props/actors** (Codex/coordinator decision).

REEnvPlanetPosition1-4 (planet+0xc0, previously "producer unrecovered") is computed in the planet draw `013c5820` for every
planet (no Visible/Active test before it): `TransformCoord(0, Rot(LocalRotation +0x84) * T(0, LogicalDistance +0x94, 0) *
Rot(PlanetRotation +0x74) * T(camera))` [D], uploaded while count > i. Float evaluation order of the matrix chain [I].

### 1.6 Other constants
REPTimeParams = ctx+0x558 written by `01248260` [D]: {float(clock+8), float(clock+0x10), float(clock+8), sinf(clock+8)}
(`00a788e0` = fsin). x/z/w match the main sky path's {total, frame, total, sin(total)}; y = frame time is [I]. Wind, sky
colour, view/projection come from the main `environmentLighting` and scene camera.

### 1.7 Deviations (explicit)
- `Begin(&passes, 0)` (save/restore states) instead of `D3DXFX_DONOTSAVESTATE`: the rebuild's later passes do not re-set
  every state the original's do. Pixels of the cloud pass itself are the same.
- Subset count = max(material count, attribute table size) [I] (original: mesh object +0x20).
- No device-loss handling (managed mesh; LegacyEffect has none either). Retired hemisphere objects / several hemispheres:
  the last in creation order is drawn, as 013c5550 keeps the last.

## 2. Requests

### 0x6f `kfx` SFCameraInfoRequest → 0xbf `cwr` (`01312350` [D])
Always posts cwr (no receipt). cW -5 when the camera is not in the camera map ("Could not find the camera for
camerainfo!."). Bit 1: Position, Rotation, Active and four matrices. The native cwr fields are alphabetical
(+0x24 InverseProjection, +0x34 InverseView, +0x44 Position, +0x50 Projection, +0x60 RayDirection, +0x6c RayOrigin,
+0x78 Rotation, +0x88 View), which resolves the spec's open item: camera+0x140 → ViewMatrix (`efm`), +0x180 →
InverseViewMatrix (`efn`), +0x1c0 → ProjectionMatrix (`efo`), D3DXMatrixInverse(+0x1c0) → InverseProjectionMatrix
(`efp`); proxy names from reflection `00b22440`. Matrices are straight row-major copies (`0125e010`). Bit 2: ContainsRayInfo,
RayOrigin = row 3 of +0x180, RayDirection = ndc.y*row1 + ndc.x*row0 + row2 (unnormalised), ndc.x = (2X/vpW-1)/P._11,
ndc.y = (2Y/vpH-1)*(-1/P._22) (constants 2.0 / -1.0 / 1.0 [D]). The rebuild builds view/projection with the renderer's
own formulas (copied from mw_world.cpp) and the back-buffer size as viewport; the inverse view comes from D3DXMatrixInverse
[I: the original's +0x180 producer].

### 0xa8 `fpt` PositionInterpolatingTimerRequest (`0131ef30` [G], `012ef680` [D], receipt `0131ebe0` [D])
Create (1): object must exist (-5), GUID new (AssignGUID) or TimerGUID, From from the object when StartPosFromObject,
To from the request, current = From time. Modify (2): object and timer must exist (-5); bits 0x1000/0x2000/0x800/0x400/8/0x10
as recovered. 0x8000 (alone): delete (`0131fc80`, -5 when missing). Euler → quaternion with the original
`D3DXQuaternionRotationYawPitchRoll(y, x, z)`. Per frame after request dispatch: `current = float(dt + current)`; at/after
To: To pose, else `t = (cur-From)/(To-From)`, linear position, `D3DXQuaternionSlerp`; the object is placed with 0x7a
absolute set. Receipt 0xde `om`: **ckF = manager +0x28, set only by creates and never reset per request [D]** (a modify
or delete receipt carries the last created timer's GUID).

### System family 3840 → receipt 0x2f1 `hsx` (ckF 0)
0x2f5/0x521 iProf (state stored; no profiler, no 0x522 data), 0x384 (receipt; -1 without a scene), 0x388/0x513 (receipt;
the debug text dump/0x389 `ezs` is not reproduced and reported), 0x493 (receipt only [D]), 0x519 (`OutputDebugStringA`
+ middleware log, [D]), 0x52b (overlay state stored, not drawn).

### Silent ids [D]: 0x52e `dzt` (timer case without action/receipt), 0x52d `crg` (containment, no handler/receipt).
### Terrain editor 4096 (16 ids): world-builder only, no game-client sender; logged once per id, no receipt [I].

## 3. Coverage of the 76 "other" requests (04_other.md)

Owner: **misc** = this package; combat = mw_combat.cpp (Codex, main); main = mw_engine.cpp; sensor = sensor/physics owner
(skipped here by instruction); hitq = containment hit query (Codex, skipped); base = abstract, main default branch
(log/report, no receipt) already equals the original. "Play" = seen in a test-phase run log (`first request` lines).

| id | cls | owner / status | play |
|---|---|---|---|
| 0x53 | lyx | base | |
| 0x6d | aeq | base | |
| 0x6f | kfx | **misc: implemented** (cwr) [D] | yes |
| 0x72 | gcc | base | |
| 0x73 | lou | combat | |
| 0x74 | dho | combat | yes |
| 0x75 | gej | hitq: unhandled (no 1048 sender) | |
| 0x76 | dkg | combat | |
| 0x77 | czo | combat | |
| 0x23a | ibq | unhandled: needs a scene-object enumeration API (admin "list objects"/chat) | |
| 0x30a | gmb | hitq: unhandled (server AI) | |
| 0x3bd | hbv | hitq: unhandled (no sender) | |
| 0x52d | crg | **misc: silent drop** [D] | |
| 0x57e | fdh | hitq: unhandled (no sender) | |
| 0x588 | gtf | hitq: unhandled (navmesh tool) | |
| 0x9b | v | base | |
| 0x9c | eqr | sensor: unhandled | |
| 0x9d | iga | sensor: unhandled | |
| 0x9e | fpk | combat | yes |
| 0x9f | kef | combat | yes |
| 0xa1 | jgd | sensor: unhandled (physics motion state) | **yes** |
| 0x151 | mt | base | |
| 0x179 | ela | main | yes |
| 0x180 | fai | sensor: unhandled | |
| 0x1a4 | pd | main | yes |
| 0x209 | gxv | sensor: unhandled (camera water distance) | **yes** |
| 0x20c | jmi | sensor: unhandled | |
| 0x290 | jbm | sensor: unhandled | |
| 0x29f | cyx | sensor: unhandled | |
| 0x325 | gwd | base | |
| 0x33a | fkv | sensor: unhandled | |
| 0x33b | elo | sensor: unhandled | |
| 0x33c | agc | combat (area sensors only) | |
| 0x33d | geb | sensor: unhandled | |
| 0x33e | eij | sensor: unhandled (object AOI) | **yes** |
| 0x39c | jlc | combat | |
| 0x48f | fsi | sensor: unhandled | |
| 0x52c | fbi | sensor: unhandled (original no-op) | |
| 0x5ba | hqy | sensor: unhandled | |
| 0x67c | fii | base | |
| 0x67d | ick | combat | |
| 0x67f | fzb | combat | |
| 0x682 | hqo | base | |
| 0x684 | jnp | sensor: unhandled | |
| 0xa8 | fpt | **misc: implemented** (timer + per-frame driver) [D/G] | |
| 0xa9 | kgr | base | |
| 0xaa | jdj | combat | |
| 0x13b | dc | combat | |
| 0x534 | gxa | combat (missile timers only) | |
| 0x52e | dzt | **misc: silent drop** [D] | |
| 0x2f0 | kex | base | |
| 0x2f5 | hzi | **misc: receipt + state** | |
| 0x521 | bww | **misc: receipt + state** | |
| 0x384 | fzm | **misc: receipt** | |
| 0x388 | gda | **misc: receipt, dump not reproduced** | |
| 0x513 | czw | **misc: receipt, dump not reproduced** | |
| 0x493 | eqo | **misc: receipt** [D] | |
| 0x519 | knh | **misc: implemented** [D] | |
| 0x52b | hsf | **misc: receipt + state** | |
| 0x2cb | aqs | base | |
| 0x2cc 0x2cd 0x2ce 0x2cf 0x2d0 0x2d1 0x34c 0x34d 0x34e 0x3bf 0x3c1 0x6e9 0x6ea 0x6eb 0x6ec 0x6f0 | izi ekv cah eix iai lo vj alv lhr lge dgo imy ise ikn jkc nb | **misc: log once, no receipt** (worldbuilder only) [I] | |

Totals: misc 28 (12 + 16 terrain editor), combat 13, main 2, base 11, sensor 16 unhandled, containment 6 unhandled.

## 4. To verify (first live run)
- Clouds visible over the lavender sky; layers move with WIND_SPEED/WIND_DIR; blend changes with atmosphere CloudCover;
  cloud log line "cloud dome skydome4.x: N faces ..." and no `cloud layer` entries in the unimplemented report.
- D3DX x64 `D3DXLoadMeshFromXInMemory` FVF (expect POSITION|NORMAL|TEX1) and subset count of skydome4.x.
- Planet order: with the moons/sun of `human_test.xml`, check that the brightest planet lights the clouds (slot 0) and
  decide on the main-feed fix (ascending → descending, per-frame zeroing).
- REEnvCloudParams one-frame lag and .w = 0; TimeParams.y meaning (clock+0x10).
- kfx: compare RayDirection with the combat line pick for the same pixel; Active flag for a non-active camera.
- fpt: only reachable when the server switches an izh object to interpolation (`handleObjectInterpolationMessage`);
  check movement smoothness and the stale-ckF receipts; interaction with physics-driven or stream-driven objects; retired
  objects are not found (original searches the retired map too).
- Shared timer manager: the original manager +0x28 is also set by missile creates (combat module) — not shared here.
