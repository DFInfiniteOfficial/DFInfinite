# Actor equipment and visuals layer — isolated continuation

2026-10-25. **Compile/link verification only.** No tests, generated executable, game client, server or main build was run. Nothing was applied to the middleware. All writes from this work remain under `C:\DFInfinite64\rebuild64\visual_dev`.

## Implemented in this continuation

- Physics-backed bone attachments and object relations now have a proposed NativePhysics bridge, compiled on copies. It retains the actual controller objects instead of recreating them by replaying requests. It detaches and restores controllers/collision flags and publishes follower transforms to both engine object and simulated body. Generic 0x14c relations do not detach controllers, matching that handler.
- Eye controller 0x1d4: creation/removal, object/relation GUID updates, rest rotations, all four recovered mode tables, look/blink state transitions, immediate trigger and per-frame eye/object/relation quaternion writes.
- Distance timer 0x63: create/modify/remove, fixed-point displacement, 3D/horizontal modes, lagged ten-sample averaging, minimum and maximum advance, direct-track/named-set/global-controller routing, clock interaction and receipts.
- Fixed material binding: **REPMaterialAmbient/Diffuse/Power always comes from the local material; REPGlobalMaterialAmbient/Diffuse/Power comes from object globals.** They are independent of global-shader selection. The previous implementation incorrectly selected one material block using the shader toggle; that would lose fades/tints on some shaders.
- The original ork face effect remains unchanged. ShaderAnimOrkFace.xml selects AnimOrkFace.teq, main texture and REPTexture1=skin_damage.dds. Ambient.x pain factor and original GUID-derived random offset are supplied.
- Active-object position/rotation query 0x7b now replies 0xcc; this was absent from the current middleware, despite older notes implying otherwise. Scale and part visibility are represented in visual state; collision scale is still incomplete.
- Query-only parking/ground/road/bounds/occlusion paths now return their typed **failure** responses. Their solvers are not implemented. This prevents indefinite Java waits without fabricating results.

The complete request and field coverage tables are generated at the end of this document. `tools/coverage.py` reads the spec and generated declarations read-only and updates only this file.

## Original evidence

`evidence/manifest.json` identifies the unpatched copied middleware DLL (SHA-256), saved instruction dumps and copied Java hashes. Disassembly is produced with `rebuild64/tools/disasm.py`, imported with bytecode writes disabled. Ghidra reconstructions under `Source/native/sfmiddleware/functions` were read alongside the instructions. Original assets and shaders are read-only.

- Mesh and shader state: 01321910, 01346710, 0135b480, 013205b0, 01320e70, 01321350. `JavaDump/izh.java::G` sends subset mesh changes with inherit=true. Handler 01321910 does not read hhU. Compatible bone IDs/names/parents/reference transforms are required; existing actor mixer is retained. Whole-mesh controller reconstruction remains different.
- **Material correction:** 012541d0 registers distinct local/global material semantics. **013a6670** binds local material ambient/diffuse/power independently of shader selection, and separate object globals at render object +0x2c/+0x3c/+0x5c. This is direct original evidence, not inferred from the shader's enabled flag.
- Ork face: copied `xml/shader/ShaderAnimOrkFace.xml`, `xml-files/shaders/AnimOrkFace.teq`, `JavaDump/ctf.java`. Damage = authored skin_damage texture multiplied by local ambient.x. 0124b920 supplies GUID randomness: low32(GUID*0x08088405+1), high32(low32*0x7fffffff), float conversion then binary float 2^-31. Original effect/pass selection is preserved; HLSL was not executed or visually checked here.
- Bone relations: 01308700, 012f45b0, 012f45f0. Offset translation is in metres, rotation uses yaw=Y/pitch=X/roll=Z, scale is independent of skeleton's 0.0254 basis conversion. Delta is rotated by anchor quaternion, not by its own offset quaternion. Native ignores a translation when all components are <=0.001 in absolute magnitude. Update bit 4 updates translation/rotation, not scale. GUID callback copies the seed.
- Object relations: 013078f0 / 01307560 / 01308340 and transforms 013d9730 / 013d9a70. Collider relation mask bits 4/8/16/32/64 map to internal 1/2/4/8/16; generic relation bits are shifted by one. Rigid and separate position/rotation offsets are preserved; generic local-position mode does not automatically compose delta rotation. Request fWp is not read by original collider create: it saves the follower collision byte.
- Physics controller handling: 012e85d0 / 012e8df0, plus attachment removal branches. `attachment_physics.hpp` supplies a small interface mixed into a **patched copy** of NativePhysics. It retains shared ownership of an attached walk controller; controller deletion while attached is respected by checking the current controller registry before restoration. Other existing controller records retain their original identity/attachment flags. Native unlink discards saved relation state. Restore follows original activation and 42-step initialization, without reconstructing controller parameters.
- **Eye modes:** 012d0040 constructor and 012cffe0 initializer provide all 84 mode floats in `eye_modes.hpp`. Tick chain **0126ba80 -> 012d07c0 -> 012d0df0 -> 012d0a20 / 012d0930**, with direction quaternion helper 0125e430. Original scene iteration calls every controller and the eye tick does not consult the stored +8 flag: request bits 4/8 store it here but do not suppress eye updates. Mode selects probability/timing tables, including the downward mode's sin/cos axis. State sequence includes target selection, pause, return, close/hold/open. Inter-eye offset is +/-0.07. The original quaternion helper uses cross(target, reference), so its direction order is retained. Rest quaternion multiplication and normalisation follow original. `JavaDump/bnk.java` sends create 17, mode 512 and trigger 1024, and waits for correlated 0xc2.
- Eye RNG: MSVC rand()/32767 and the original polar normal generator 0124b960, including ratio-of-normals target selection. No independent new random policy is seeded. The zero-radius normal-generator singularity is guarded. Stochastic call order in the new frame pipeline is not proven identical to the original.
- **Distance timer:** 01323870 and **012f4890 / 012f4960**. The deque is seeded with ten zero distances. Tick uses the previous observed displacement before storing the newest position (one observation lag), fixed 16.16 subtraction/length; type 0 is 3D and 1 zeroes Y. It pops one distance and appends one, sums in float, divides by count and multiplies by DeltaTimePrUnit. It clamps to minimum binary float 0.0001 and maximum 2*DeltaTimePrUnit. It is **not simply metres moved this frame**. 0135ba20 / 013ce640 / 013ce230 route advance to a track, enabled named-set tracks or controller time. `JavaDump/acx.java` switches/deactivates/removes timers; Java handles auto/distance mutual exclusion.
- The mixer adapter disables distance-owned tracks during ordinary clock advancement, restores enabled state and advances them with the recovered displacement and existing playback rules. It mutates only position/direction through the public Track view of the non-const mixer; native sources remain untouched. Pose publication is refreshed after the update. Global timers affect enabled tracks. Existing unsupported keyed-track events remain unsupported.
- Metadata/replies: 0134fcb0 reads a 152-byte set header; type is **+144**, duration +136. 0135c4a0 collects durations and 0135c550 types (older names were swapped). 0x61 always answers 0xc4, 0x78 always 0xc3, 0x168 always 0x167 with ERROR/-5 for a missing set. Original frame-info ignores subset and IncludeEmptyNames. 01320850 supplies shader info 0xd7; shader-fixed damage maps are not reported as mesh-owned texture stages. Shader IDs are process-local opaque IDs, not archive IDs.
- 01300640 supplies object pose 0xcc, including requested position/rotation. 01305500 / 013de810 / 01303510 / 013032a0 / 01302e80 establish the additional typed reply classes; current parking/ground/road/bounds/occlusion implementations answer explicit -1, not fictional success.
- Receipt conditions remain Receipt OR (ConditionalReceipt AND failure). Shader receipt EngineGUID remains zero; animation manager defaults to all-ones, with timer create returning the seed; relation create returns seed and modify/remove all-ones. Typed metadata replies preserve original zero EngineGUID. Requesting GUID, target GUID and request-correlation GUID stay separate.

## Replies and Java waits

| Request | Reply | Current result |
| --- | --- | --- |
| 0x61 | 0xc4 hui | Complete clip table or typed failure; never gated on Receipt. |
| 0x78 | 0xc3 jey | Reference names or -5. |
| 0x168 | 0x167 cpq | Named clip names, or ERROR/-5. |
| 0xa6 | 0xd7 mae | Query vectors or typed failure; failure clears count/vectors together. |
| 0x7b | 0xcc bdj | Active object pose or -5; retired access still missing from host. |
| 0x63 / 0x1d4 / 0x165 | 0xc2 gku | Correlated timer/eye/override receipt according to flags. |
| 0x8f / 0x90 / 0x14c / 0x3b2 | 0xdd gbx | Correlated relation receipts, including failures. |
| 0xa3..0xa5 / 0xa7 / 0x28f | 0xd8 cuz | Correlated shader receipts. |
| 0x65 | 0xc5 fl | Existing middleware replies; keyed event implementations remain partial. |
| 0x583 / 0x638 / 0x6bb / 0x6e1 / 0x6f3 | 0x584 / 0x639 / 0x6bc / 0x6e2 / 0x6f4 | Explicit unsupported failures; respective solver remains missing. |

The 0x455 deferred teleport answer remains unrecovered in the spec. No response class was invented. Missing non-query controller/light/visual operations are not silently accepted. Audio controller/occlusion semantics still require coordination with their owner.

## Integration, verification and remaining limits

`tools/integrate.ps1` default/check mode patches copies only under `out/icheck`. It now also prepares `mw_physics.cpp` for the optional AttachmentPhysics mixin. Check compiles engine, world and physics copies with /W4 /WX. `-Apply` is supplied for a later coordinator and was **not run**. Main HANDOFF.md was not edited, per the explicit isolation boundary; `visual_dev/HANDOFF.md` is the continuation entry point.

An external actor-summary change altered the draw-block anchor during this session. Check mode correctly failed before writing. The script now recognises both original compact and expanded draw forms, preserves actor summary logic and refuses unknown/ambiguous forms. It checks source hashes before writing and before any later Apply.

Known remaining functional gaps (not closed by a passing build):

1. Runtime parity of eye ordering, attachment/physics update order and distance timers must be checked later. Existing frame order runs physics before world animation; followers publish after poses update. Retired-object lookup, late changes to controllers already detached, and collision broad-phase ordering require an original comparison. Non-uniform relation scale does not rescale shared physics collision geometry.
2. Whole-mesh controller reconstruction and strict pre-priority aim override placement remain incomplete. Mesh swaps preserve the original reference skeleton and live mixer. Part visibility is implemented; uniform visual scale does not mirror the original collision scale/spatial reinsertion callback (0122cf10).
3. Multi-part root ShaderInfo semantics and generic texture layouts beyond the recovered material-main-texture path need further comparison. The core ork face/damage and all six colour bits are implemented independently of these query limits.
4. Parking, ground, road, authored complex bounds and occlusion solvers are missing; failure replies are only transport coverage. Other missing fields/requests are exhaustively listed below, including adjacent audio/camera/light/worldbuilder families.
5. Shared shadow rendering, device reset and texture/effect residency remain absent. Immutable reference-pose/GPU mesh caches avoid repeated skeleton inversion; texture/effect caches retain resources for renderer lifetime.

**Out of scope:** particles/trails, rain/snow render-box and procedural hit reactions / external-bone hit influence. No particle or hit substitute was introduced. No assets, authored shader sources, gameplay protocol or AI rules were changed.

Build status and identities: `BUILD_STATUS.md`, `configure.log`, `build.log`, `out/build_manifest.json`, `out/icheck/manifest.json`. Compile success is not runtime proof or a playable-client milestone.

<!-- GENERATED COVERAGE -->

## Request coverage

Status refers to code coverage, not runtime verification. All new code is compile-only. Existing middleware behaviour is explicitly distinguished. Every one of the 71 spec headings/IDs is listed. Out-of-scope requests remain listed.

| ID | Request | Status | Evidence / limitation |
| --- | --- | --- | --- |
| `0x60` | 0x60 (96) `eoj` SFAnimationRequest base (Java id 3072) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x61` | 0x61 (97) `amk` AnimationSetInfoRequest (Java 3074) | implemented | 0xc4 clip names/types/durations/count; type recovered at SFAS +144. |
| `0x62` | 0x62 (98) `hbg` AnimationControlSetupRequest (Java 3077) | partial | Existing middleware setup; original time advancement differs. |
| `0x63` | 0x63 (99) `bbr` AnimationDistanceTimerRequest (Java 3079) | implemented | Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x64` | 0x64 (100) `kxf` AnimationTimerRequest (Java 3073) | partial | Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x65` | 0x65 (101) `emv` AnimationTrackEventRequest (Java 3078) | partial | Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x66` | 0x66 (102) `fn` AnimationTrackRequest (Java 3076) | partial | Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x78` | 0x78 (120) `hes` AnimationFrameInfoRequest (Java 3075) | implemented | 0xc3 reference frame names; original ignores IncludeEmptyNames and subset. |
| `0x165` | 0x165 (357) `fam` AnimationSetOverrideRequest (Java 3081) | partial | Fixed-time rotational override implemented post-mix; original per-priority placement remains different. |
| `0x168` | 0x168 (360) `hpn` AnimationSetFrameInfoRequest (Java 3082) | implemented | 0x167 named set frame names; ERROR/-5 missing set. |
| `0x1d4` | 0x1d4 (468) `dks` AnimationEyeControllerRequest (Java 3083) | implemented | Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x24d` | 0x24d (589) `zh` AnimationDynamicHitRequest (Java 3084) | out of scope | Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x385` | 0x385 (901) `lga` AnimationGlobalAttributesRequest (Java 3085) | out of scope | Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x56e` | 0x56e (1390) `cg` AnimationAudioController "sets" request (Java 3086) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x571` | 0x571 (1393) `hdy` AnimationAudioController material sounds (Java 3087) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x575` | 0x575 (1397) `aus` AnimationAudioController remove (Java 3088) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x576` | 0x576 (1398) `iwt` AnimationAudioController create (Java 3089) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0xa2` | 0xa2 (162) `cgd` SFShaderRequest base | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0xa3` | 0xa3 (163) `iqj` ModifyShaderRequest (Java 3585) | implemented | Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa4` | 0xa4 (164) `inq` ModifyShaderTextureRequest (Java 3588) | partial | Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa5` | 0xa5 (165) `ot` ModifyShadowShaderRequest (Java 3587) | partial | Flag stored; shared renderer has no shadow-casting pass. |
| `0xa6` | 0xa6 (166) `ioa` ShaderInfoRequest (Java 3586) | partial | Typed 0xd7; names/IDs/count and material texture stage query; multi-part root shader layout needs comparison. |
| `0xa7` | 0xa7 (167) `li` ModifyShaderMaterialRequest (Java 3589) | implemented | All six local/global colour and power changes; distinct REPGlobalMaterial and REPMaterial semantics. |
| `0x12c` | 0x12c (300) `gwb` ModifyMeshMaterialRequest (Java 3590) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x28f` | 0x28f (655) `lbw` ShaderAnimationSubsetMeshChangeRequest (Java 3591) | partial | Compatible skeleton mesh swaps; whole-mesh controller rebuild differs from original. |
| `0x6ed` | 0x6ed (1773) `gph` reload-shaders request (Java 3592) | implemented | Explicit editor reload no-op, allowed by spec. |
| `0x83` | 0x83 (131) `lfg` SFParticleRequest base | out of scope | Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | 0x84 (132) `ces` StandardParticleSystemRequest (Java 2561) | out of scope | Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | 0x85 (133) `nf` Tri1ParticleSystemRequest (Java 2562) | out of scope | Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | 0x129 (297) `euu` QuadParticleSystemRequest (SFParticleSystemMessage, Java 2563) | out of scope | Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | 0x27b (635) `izd` ExplosionParticleSystemRequest (Java 2564) | out of scope | Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x92` | 0x92 (146) `age` relation base (Java base 768) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | 0x8c (140) `bxk` SFCameraObjectPositionalRelationRequest (Java 773) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8d` | 0x8d (141) `gkv` (Java 771) and 0x8e (142) `cmv` SFObjectLightRelationRequest (Java 769) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8e` | 0x8d (141) `gkv` (Java 771) and 0x8e (142) `cmv` SFObjectLightRelationRequest (Java 769) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8f` | 0x8f (143) `hgf` SFAttachPointRelationMessage = ObjectToAnimatedFramePositionalRelationRequest (Java 775) | partial | Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x90` | 0x90 (144) `clc` ObjectToObjectPositionalRelation modify/remove (Java 778) | partial | Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x3b2` | 0x3b2 (946) `lcu` ObjectToObjectPositionalRelation create with Collider (Java 782) | partial | Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x14c` | 0x14c (332) `fqy` ObjectToObjectPositionalRelation create (Java 777) | partial | Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x127` | 0x127 (295) `coi` SFTracerMessage = TracerToObjectPositionalRelationRequest (Java 779) | out of scope | Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x128` | 0x128 (296) `kyl` MicrophoneToCameraPositionalRelationRequest (Java 774) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | 0x137 (311) `ixf` ObjectToAudioPositionalRelationRequest (Java 776) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | 0x13d (317) `lln` CameraToObjectAttachRelationRequest (Java 772) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x1f9` | 0x1f9 (505) `lkx` SFAttachPointFrameRelationMessage = ParticleObjectToAnimatedFramePositionalRelationRequest (Java 780) | out of scope | Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x235` | 0x235 (565) `kun` SFObjectRelationTransformMessage = ObjectToCameraPositionalRelationRequest (Java 781) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | 0x91 (145) `gqd` PositionalRelation (Java 770) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x52f` | 0x52f (1327) `erk` (Java 783, CommandEngineRouter wrapper with `ddr`) | implemented | Exact silent no-op wrapper. |
| `0x7f` | 0x7f (127) `cxd` object request base (Java 1024) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | 0x5f (95) `eke` ObjectBillBoardRequest (Java 1034) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | 0x79 (121) `hnc` SFLineMeshMessage = ObjectLineMeshRequest (Java 1031) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x7b` | 0x7b (123) `bqd` ObjectPositionInfoRequest (Java 1027) | partial | Typed 0xcc position/rotation implemented for active engine objects; retired lookup unavailable through host. |
| `0x7c` | 0x7c (124) `kwa` SFObjectPropertyMessage = ObjectPropertyRequest (Java 1028) | partial | Uniform visual scale, whole visibility and part visibility; collision scale/spatial reinsertion not mirrored. |
| `0x80` | 0x80 (128) `hve` ObjectRotateRequest (Java 1032) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | 0x81 (129) `ayr` ObjectShapeCreateRequest (Java 1033) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x172` | 0x172 (370) `bft` SFObjectTypeUpdateMessage = ObjectTypeModifyRequest (Java 1035) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x1d5` | 0x1d5 (469) `dia` ObjectLevelRemoveRequest (Java 1036) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x233` | 0x233 (563) `aqo` SFRenderBoxRequest = ObjectRenderBoxRequest (Java 1038) | out of scope | Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x455` | 0x455 (1109) `dsh` ObjectTeleportPositionRequest (Java 1039, name [I]) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x583` | 0x583 (1411) `bym` ObjectParkingRequest (Java 1040, name [I]) | partial | Typed 0x584 failure response implemented; parking solver missing. |
| `0x634` | 0x634 (1588) `jck` Object3DTextRequest (Java 1041, name [I]) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x638` | 0x638 (1592) `dzf` ObjectFindGroundPositionRequest (Java 1042, name [I]) | partial | Typed 0x639 failure response implemented; ground solver missing. |
| `0x6bb` | 0x6bb (1723) `cck` ObjectRoadRequest (Java 1043) | partial | Typed 0x6bc failure response implemented; road generator missing. |
| `0x6e1` | 0x6e1 (1761) `ktn` ObjectComplexBoundsRequest (Java 1044, name [I]) | partial | Typed 0x6e2 failure response implemented; original authored bounds query missing. |
| `0x6f3` | 0x6f3 (1779) `jtp` ObjectAudioOcclusionRequest (Java 1045, name [I]) | partial | Typed 0x6f4 failure response implemented; audio occlusion solver missing. |
| `0x59` | 0x59 (89) `emy` light base (Java 1536) and 0x5b (91) `dbf` (light-object base) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | 0x59 (89) `emy` light base (Java 1536) and 0x5b (91) `dbf` (light-object base) | missing | Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5a` | 0x5a (90) `cyi` LightCreateRequest (Java 1537) | partial | Existing light router produces failure receipts; light creation missing. |
| `0x5c` | 0x5c (92) `bbg` LightModifyRequest (Java 1538) | partial | Existing light router produces failure receipts; light modify missing. |
| `0x5e` | 0x5e (94) `iny` SFSphericalLightMessage = SphericalLightRequest (Java 1539) | partial | Existing light router produces failure receipts; spherical rendering missing. |
| `0x169` | 0x169 (361) `iob` SFSplatterLightMessage = SplatterLightRequest (Java 1541) | partial | Existing light router produces failure receipts; splatter rendering missing. |
| `0x2ae` | 0x2ae (686) `hqu` VolumetricLightRequest (Java 1542) | partial | Existing light router produces failure receipts; volumetric rendering missing. |

## Field coverage

Every declared field for those requests is enumerated below, including inherited routing/correlation fields and fields ignored by the original handler. Generated declarations are a field-name inventory, not proof of original semantics. Names and operation masks are cross-referenced in the evidence notes above. Missing-operation replies are marked partial transport and missing operation fields, never implemented solvers.

| Request | Field | Status | Detail |
| --- | --- | --- | --- |
| `0x60` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x60` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x60` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x60` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x60` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x60` | `lh` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x61` | `bT` | implemented | Same request status; 0xc4 clip names/types/durations/count; type recovered at SFAS +144. |
| `0x61` | `ada` | implemented | Same request status; 0xc4 clip names/types/durations/count; type recovered at SFAS +144. |
| `0x61` | `jse` | implemented | Same request status; 0xc4 clip names/types/durations/count; type recovered at SFAS +144. |
| `0x61` | `GUID` | implemented | Same request status; 0xc4 clip names/types/durations/count; type recovered at SFAS +144. |
| `0x61` | `awP` | implemented | Same request status; 0xc4 clip names/types/durations/count; type recovered at SFAS +144. |
| `0x61` | `lh` | implemented | Ignored by original metadata handlers. |
| `0x62` | `bT` | partial | Same request status; Existing middleware setup; original time advancement differs. |
| `0x62` | `ada` | partial | Same request status; Existing middleware setup; original time advancement differs. |
| `0x62` | `hRt` | partial | Same request status; Existing middleware setup; original time advancement differs. |
| `0x62` | `jse` | partial | Same request status; Existing middleware setup; original time advancement differs. |
| `0x62` | `GUID` | partial | Same request status; Existing middleware setup; original time advancement differs. |
| `0x62` | `awP` | partial | Same request status; Existing middleware setup; original time advancement differs. |
| `0x62` | `lh` | partial | Same request status; Existing middleware setup; original time advancement differs. |
| `0x62` | `hRs` | partial | Same request status; Existing middleware setup; original time advancement differs. |
| `0x62` | `aGN` | partial | Same request status; Existing middleware setup; original time advancement differs. |
| `0x62` | `aGM` | partial | Same request status; Existing middleware setup; original time advancement differs. |
| `0x63` | `bT` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `ada` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `bvS` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `V` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `jse` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `GUID` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `awP` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `lh` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `jv` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `bvU` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `Active` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `bvT` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `bvV` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `SetName` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x63` | `dt` | implemented | Timer seed/lookup GUID; generated proxy optionality is retained, not rewritten outside visual_dev. |
| `0x63` | `bvW` | implemented | Same request status; Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle. |
| `0x64` | `bT` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x64` | `ada` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x64` | `kOR` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x64` | `V` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x64` | `jse` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x64` | `GUID` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x64` | `awP` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x64` | `lh` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x64` | `hT` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x64` | `Active` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x64` | `kOS` | partial | Same request status; Existing middleware auto-timer handling; other timer operations incomplete. |
| `0x65` | `bT` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `ada` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `fsG` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `fsF` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `jse` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `Duration` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `iW` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `GUID` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `XB` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `fsI` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `fsH` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `fsJ` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `fsK` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `awP` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `lh` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x65` | `bvW` | partial | Same request status; Existing middleware typed 0xc5 and priority blend; other keyed events incomplete. |
| `0x66` | `bT` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `ada` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `jt` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `js` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `jr` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `jq` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `jse` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `GUID` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `ju` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `awP` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `SetName` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `lh` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `jA` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `jv` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `jw` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `jx` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `jy` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x66` | `jz` | partial | Same request status; Existing middleware tracks; set-index/relative-normalised fields incomplete. |
| `0x78` | `bT` | implemented | Same request status; 0xc3 reference frame names; original ignores IncludeEmptyNames and subset. |
| `0x78` | `ada` | implemented | Same request status; 0xc3 reference frame names; original ignores IncludeEmptyNames and subset. |
| `0x78` | `jse` | implemented | Same request status; 0xc3 reference frame names; original ignores IncludeEmptyNames and subset. |
| `0x78` | `GUID` | implemented | Same request status; 0xc3 reference frame names; original ignores IncludeEmptyNames and subset. |
| `0x78` | `hWg` | implemented | Ignored by original 01322cf0 / 0135c290; names including empty ones retained. |
| `0x78` | `awP` | implemented | Same request status; 0xc3 reference frame names; original ignores IncludeEmptyNames and subset. |
| `0x78` | `lh` | implemented | Ignored by original metadata handlers. |
| `0x165` | `bT` | partial | Same request status; Fixed-time rotational override implemented post-mix; original per-priority placement remains different. |
| `0x165` | `ada` | partial | Same request status; Fixed-time rotational override implemented post-mix; original per-priority placement remains different. |
| `0x165` | `fTK` | partial | Same request status; Fixed-time rotational override implemented post-mix; original per-priority placement remains different. |
| `0x165` | `jse` | partial | Same request status; Fixed-time rotational override implemented post-mix; original per-priority placement remains different. |
| `0x165` | `GUID` | partial | Same request status; Fixed-time rotational override implemented post-mix; original per-priority placement remains different. |
| `0x165` | `awP` | partial | Same request status; Fixed-time rotational override implemented post-mix; original per-priority placement remains different. |
| `0x165` | `lh` | partial | Same request status; Fixed-time rotational override implemented post-mix; original per-priority placement remains different. |
| `0x165` | `coQ` | partial | Same request status; Fixed-time rotational override implemented post-mix; original per-priority placement remains different. |
| `0x165` | `fTL` | partial | Same request status; Fixed-time rotational override implemented post-mix; original per-priority placement remains different. |
| `0x168` | `bT` | implemented | Same request status; 0x167 named set frame names; ERROR/-5 missing set. |
| `0x168` | `ada` | implemented | Same request status; 0x167 named set frame names; ERROR/-5 missing set. |
| `0x168` | `jse` | implemented | Same request status; 0x167 named set frame names; ERROR/-5 missing set. |
| `0x168` | `GUID` | implemented | Same request status; 0x167 named set frame names; ERROR/-5 missing set. |
| `0x168` | `awP` | implemented | Same request status; 0x167 named set frame names; ERROR/-5 missing set. |
| `0x168` | `SetName` | implemented | Same request status; 0x167 named set frame names; ERROR/-5 missing set. |
| `0x168` | `lh` | implemented | Ignored by original metadata handlers. |
| `0x1d4` | `bT` | implemented | Same request status; Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x1d4` | `ada` | implemented | Same request status; Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x1d4` | `etT` | implemented | All create/remove/modify/mode/trigger bits; 4/8 store +8, which original scene/eye tick does not read. |
| `0x1d4` | `jse` | implemented | Same request status; Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x1d4` | `GUID` | implemented | Same request status; Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x1d4` | `awP` | implemented | Same request status; Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x1d4` | `lh` | implemented | lh ignored by original; create relation mode comes from mask 0x10, later etU replaces it. |
| `0x1d4` | `etV` | implemented | Same request status; Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x1d4` | `etU` | implemented | lh ignored by original; create relation mode comes from mask 0x10, later etU replaces it. |
| `0x1d4` | `el` | implemented | Same request status; Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x1d4` | `em` | implemented | Same request status; Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x1d4` | `eo` | implemented | Same request status; Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x1d4` | `ep` | implemented | Same request status; Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle. |
| `0x24d` | `bT` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x24d` | `ada` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x24d` | `Active` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x24d` | `Zp` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x24d` | `jse` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x24d` | `GUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x24d` | `awP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x24d` | `lh` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x24d` | `Zq` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x24d` | `Zr` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x385` | `bT` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x385` | `ada` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x385` | `lhZ` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x385` | `jse` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x385` | `lia` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x385` | `GUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x385` | `awP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x385` | `lh` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x56e` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `lh` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `dm` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `dp` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `do_` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `dn` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `dq` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `dl` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x56e` | `type` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x571` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x571` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x571` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x571` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x571` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x571` | `lh` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x571` | `hVt` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x571` | `hVs` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x571` | `type` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x575` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x575` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x575` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x575` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x575` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x575` | `lh` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x576` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x576` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x576` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x576` | `wp` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x576` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x576` | `bqB` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x576` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x576` | `lh` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x576` | `jkH` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0xa2` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0xa2` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0xa2` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0xa2` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0xa2` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0xa2` | `lh` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0xa3` | `bT` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa3` | `ada` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa3` | `jse` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa3` | `axF` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa3` | `GUID` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa3` | `dh` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa3` | `axC` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa3` | `awP` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa3` | `axD` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa3` | `Hj` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa3` | `lh` | implemented | Same request status; Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture. |
| `0xa4` | `bT` | partial | Same request status; Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa4` | `ada` | partial | Same request status; Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa4` | `jse` | partial | Same request status; Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa4` | `GUID` | partial | Same request status; Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa4` | `iXv` | partial | Same request status; Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa4` | `iXx` | partial | Same request status; Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa4` | `awP` | partial | Same request status; Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa4` | `lh` | partial | Same request status; Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa4` | `iXw` | partial | Same request status; Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa4` | `iXy` | partial | Same request status; Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison. |
| `0xa5` | `bT` | partial | Same request status; Flag stored; shared renderer has no shadow-casting pass. |
| `0xa5` | `ada` | partial | Same request status; Flag stored; shared renderer has no shadow-casting pass. |
| `0xa5` | `jse` | partial | Same request status; Flag stored; shared renderer has no shadow-casting pass. |
| `0xa5` | `GUID` | partial | Same request status; Flag stored; shared renderer has no shadow-casting pass. |
| `0xa5` | `Kb` | partial | Same request status; Flag stored; shared renderer has no shadow-casting pass. |
| `0xa5` | `awP` | partial | Same request status; Flag stored; shared renderer has no shadow-casting pass. |
| `0xa5` | `Kc` | partial | Same request status; Flag stored; shared renderer has no shadow-casting pass. |
| `0xa5` | `lh` | partial | Same request status; Flag stored; shared renderer has no shadow-casting pass. |
| `0xa6` | `bT` | partial | Same request status; Typed 0xd7; names/IDs/count and material texture stage query; multi-part root shader layout needs comparison. |
| `0xa6` | `ada` | partial | Same request status; Typed 0xd7; names/IDs/count and material texture stage query; multi-part root shader layout needs comparison. |
| `0xa6` | `jse` | partial | Same request status; Typed 0xd7; names/IDs/count and material texture stage query; multi-part root shader layout needs comparison. |
| `0xa6` | `GUID` | partial | Same request status; Typed 0xd7; names/IDs/count and material texture stage query; multi-part root shader layout needs comparison. |
| `0xa6` | `awP` | partial | Same request status; Typed 0xd7; names/IDs/count and material texture stage query; multi-part root shader layout needs comparison. |
| `0xa6` | `aem` | partial | Same request status; Typed 0xd7; names/IDs/count and material texture stage query; multi-part root shader layout needs comparison. |
| `0xa6` | `lh` | partial | Same request status; Typed 0xd7; names/IDs/count and material texture stage query; multi-part root shader layout needs comparison. |
| `0xa6` | `aen` | partial | Queries object-owned texture stage; never returns a shader-fixed damage map as a mesh texture. |
| `0xa7` | `bT` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0xa7` | `ada` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0xa7` | `jse` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0xa7` | `GUID` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0xa7` | `rO` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0xa7` | `awP` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0xa7` | `lh` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0xa7` | `rP` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0xa7` | `rQ` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0xa7` | `rR` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0xa7` | `Power` | implemented | Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection. |
| `0x12c` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `hKv` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `hKu` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `erQ` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `erR` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `lh` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `hKw` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x12c` | `TextureName` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x28f` | `bT` | partial | Same request status; Compatible skeleton mesh swaps; whole-mesh controller rebuild differs from original. |
| `0x28f` | `ada` | partial | Same request status; Compatible skeleton mesh swaps; whole-mesh controller rebuild differs from original. |
| `0x28f` | `jse` | partial | Same request status; Compatible skeleton mesh swaps; whole-mesh controller rebuild differs from original. |
| `0x28f` | `GUID` | partial | Same request status; Compatible skeleton mesh swaps; whole-mesh controller rebuild differs from original. |
| `0x28f` | `hhU` | partial | Handler 01321910 does not read this field; accepted/ignored as original. |
| `0x28f` | `hhT` | partial | Same request status; Compatible skeleton mesh swaps; whole-mesh controller rebuild differs from original. |
| `0x28f` | `awP` | partial | Same request status; Compatible skeleton mesh swaps; whole-mesh controller rebuild differs from original. |
| `0x28f` | `kUo` | partial | Same request status; Compatible skeleton mesh swaps; whole-mesh controller rebuild differs from original. |
| `0x28f` | `lh` | partial | Same request status; Compatible skeleton mesh swaps; whole-mesh controller rebuild differs from original. |
| `0x6ed` | `bT` | implemented | Same request status; Explicit editor reload no-op, allowed by spec. |
| `0x6ed` | `ada` | implemented | Same request status; Explicit editor reload no-op, allowed by spec. |
| `0x6ed` | `jse` | implemented | Same request status; Explicit editor reload no-op, allowed by spec. |
| `0x6ed` | `GUID` | implemented | Same request status; Explicit editor reload no-op, allowed by spec. |
| `0x6ed` | `awP` | implemented | Same request status; Explicit editor reload no-op, allowed by spec. |
| `0x6ed` | `lh` | implemented | Same request status; Explicit editor reload no-op, allowed by spec. |
| `0x83` | `aYz` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x83` | `ada` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x83` | `V` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x83` | `jse` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x83` | `GUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x83` | `awP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `aYz` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `ada` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwI` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwJ` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwK` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `V` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `jse` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `ConstantSize` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwy` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwz` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `aAE` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `GUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cww` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwH` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwB` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwC` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwG` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwA` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `Position` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `awP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwD` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwE` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwF` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `dBv` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `cwx` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x84` | `TextureName` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `aYz` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `ada` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `V` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `jse` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GR` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GA` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `Gy` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GJ` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GG` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GH` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GI` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `Gw` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `Gv` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `Gu` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GM` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GK` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GL` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GO` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GN` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `NumParticles` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GS` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `Position` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `awP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GQ` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `Gz` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `Gx` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `TextureName` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `Gt` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GF` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GB` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GC` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GD` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x85` | `GE` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `aYz` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `ada` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `V` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `jse` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `GUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `fCk` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `awP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `AnimationFrequency` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `ColorTurbulencePercent` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `EndColor` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `EndRotation` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `EndScale` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `GravityInfluence` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `fCr` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `NumParticles` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `NumTextures` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `ParticleAcceleration` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `ParticleLifeTime` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `fCm` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `fCl` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `fCo` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `fCn` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `PullAcceleration` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `fCp` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `RotationTurbulencePercent` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `ScaleTurbulencePercent` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `ScaleY` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `StartColor` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `StartRotation` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `StartScale` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `TextureName` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `fCq` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x129` | `WindInfluence` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `aYz` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `ada` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `V` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `jse` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `jpz` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `GUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `awP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `DepthModifier` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `EndColor` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `EndRotation` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `EndScale` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `fCr` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `NumTextures` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `ParticleLifeTime` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `fCl` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `StartColor` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `StartRotation` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `StartScale` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `StartTime` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `TextureName` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x27b` | `fCq` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x92` | `RelationGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x92` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x92` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x92` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x92` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x92` | `amv` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x92` | `amw` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x92` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `RelationGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `ded` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `dec` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `deb` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `DeltaPos` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `dee` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `amv` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8c` | `amw` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8d` | `RelationGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8d` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8d` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8d` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8d` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8d` | `amv` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8d` | `amw` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8d` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8e` | `RelationGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8e` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8e` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8e` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8e` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8e` | `amv` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8e` | `dNr` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8e` | `amw` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8e` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x8f` | `RelationGUID` | implemented | Original client GUID callback copies supplied seed; no new numeric GUID policy invented. |
| `0x8f` | `ada` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `V` | implemented | Original client GUID callback copies supplied seed; no new numeric GUID policy invented. |
| `0x8f` | `jse` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `GUID` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `hWN` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `awP` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `ll` | implemented | Suppress collision only when requested; restore saved original flag on detach. |
| `0x8f` | `li` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `lk` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `lj` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `amv` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `amw` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `bhH` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x8f` | `lh` | partial | Same request status; Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits. |
| `0x90` | `RelationGUID` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x90` | `ada` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x90` | `V` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x90` | `jse` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x90` | `GUID` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x90` | `amv` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x90` | `amw` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x90` | `dIO` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x90` | `awP` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x90` | `DeltaPos` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x90` | `DeltaRot` | partial | Same request status; Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits. |
| `0x3b2` | `RelationGUID` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x3b2` | `ada` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x3b2` | `V` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x3b2` | `fWp` | partial | Original create stores follower collision byte; request field is not read on recovered path. Preserve collision. |
| `0x3b2` | `jse` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x3b2` | `GUID` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x3b2` | `amv` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x3b2` | `amw` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x3b2` | `dIO` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x3b2` | `awP` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x3b2` | `DeltaPos` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x3b2` | `DeltaRot` | partial | Same request status; Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified. |
| `0x14c` | `RelationGUID` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x14c` | `ada` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x14c` | `V` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x14c` | `jse` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x14c` | `GUID` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x14c` | `amv` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x14c` | `amw` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x14c` | `gPA` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x14c` | `awP` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x14c` | `DeltaPos` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x14c` | `DeltaRot` | partial | Same request status; Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path. |
| `0x127` | `RelationGUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `ada` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `V` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `jse` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `GUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `amv` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `amw` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `awP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `TracerCreationType` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `dRw` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `Enabled` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `FaceCamera` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `FallOff` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `FirstPoint` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `LowerTransparencyEnd` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `LowerTransparencyStart` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `MaxNumberOfTracePoints` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `MaxTracerPointLifeTime` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `MinDistanceBetweenTracePoints` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `Offset` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `Scale` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `SecondPoint` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `TracerColorEnd` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `TracerColorStart` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `dRx` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `UpperTransparencyEnd` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x127` | `UpperTransparencyStart` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x128` | `RelationGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `kPC` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `amv` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `amw` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `Enabled` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `kPD` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x128` | `kPE` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `RelationGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `amv` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `jla` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `amw` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `jlb` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `DeltaPos` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x137` | `DeltaRot` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `RelationGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `Active` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `lnr` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `DeltaPos` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `DeltaRot` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `amv` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `amw` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x13d` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x1f9` | `RelationGUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `ada` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `V` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `jse` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `GUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `ModifyDirection` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `amv` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `amw` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `lmX` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `awP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `li` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `lmY` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x1f9` | `lj` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x235` | `RelationGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x235` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x235` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x235` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x235` | `DeltaPos` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x235` | `DeltaRot` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x235` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x235` | `amv` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x235` | `kLc` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x235` | `amw` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x235` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | `RelationGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | `amv` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | `amw` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | `Position` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | `hAC` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x91` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x52f` | `ddr` | implemented | Same request status; Exact silent no-op wrapper. |
| `0x52f` | `ada` | implemented | Same request status; Exact silent no-op wrapper. |
| `0x52f` | `V` | implemented | Same request status; Exact silent no-op wrapper. |
| `0x52f` | `jse` | implemented | Same request status; Exact silent no-op wrapper. |
| `0x52f` | `GUID` | implemented | Same request status; Exact silent no-op wrapper. |
| `0x52f` | `amv` | implemented | Same request status; Exact silent no-op wrapper. |
| `0x52f` | `amw` | implemented | Same request status; Exact silent no-op wrapper. |
| `0x52f` | `awP` | implemented | Same request status; Exact silent no-op wrapper. |
| `0x52f` | `RelationGUID` | implemented | Same request status; Exact silent no-op wrapper. |
| `0x7f` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x7f` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x7f` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x7f` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x7f` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `fqb` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `fqa` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `Position` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `fqc` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `Rotation` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `Scale` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5f` | `Texture` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `iqd` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `iqf` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `ConstantSize` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `GlobalColor` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `HasTexture` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `LineWidth` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `iqe` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `Position` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `Rotation` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `Hj` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `TextureName` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `TransformPoints` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x79` | `iqg` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x7b` | `bT` | partial | Same request status; Typed 0xcc position/rotation implemented for active engine objects; retired lookup unavailable through host. |
| `0x7b` | `ada` | partial | Same request status; Typed 0xcc position/rotation implemented for active engine objects; retired lookup unavailable through host. |
| `0x7b` | `jse` | partial | Same request status; Typed 0xcc position/rotation implemented for active engine objects; retired lookup unavailable through host. |
| `0x7b` | `GUID` | partial | Same request status; Typed 0xcc position/rotation implemented for active engine objects; retired lookup unavailable through host. |
| `0x7b` | `cLh` | partial | Same request status; Typed 0xcc position/rotation implemented for active engine objects; retired lookup unavailable through host. |
| `0x7b` | `awP` | partial | Same request status; Typed 0xcc position/rotation implemented for active engine objects; retired lookup unavailable through host. |
| `0x7c` | `bT` | partial | Same request status; Uniform visual scale, whole visibility and part visibility; collision scale/spatial reinsertion not mirrored. |
| `0x7c` | `ada` | partial | Same request status; Uniform visual scale, whole visibility and part visibility; collision scale/spatial reinsertion not mirrored. |
| `0x7c` | `jse` | partial | Same request status; Uniform visual scale, whole visibility and part visibility; collision scale/spatial reinsertion not mirrored. |
| `0x7c` | `GUID` | partial | Same request status; Uniform visual scale, whole visibility and part visibility; collision scale/spatial reinsertion not mirrored. |
| `0x7c` | `jHi` | partial | Same request status; Uniform visual scale, whole visibility and part visibility; collision scale/spatial reinsertion not mirrored. |
| `0x7c` | `awP` | partial | Same request status; Uniform visual scale, whole visibility and part visibility; collision scale/spatial reinsertion not mirrored. |
| `0x7c` | `Scale` | partial | Uniform rendering scale only; original collision scaling callback / spatial reinsertion still missing. |
| `0x7c` | `kMQ` | partial | Same request status; Uniform visual scale, whole visibility and part visibility; collision scale/spatial reinsertion not mirrored. |
| `0x7c` | `Visible` | partial | Same request status; Uniform visual scale, whole visibility and part visibility; collision scale/spatial reinsertion not mirrored. |
| `0x80` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x80` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x80` | `dsl` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x80` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x80` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x80` | `iBz` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x80` | `dsk` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x80` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x80` | `Rotation` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x80` | `dsj` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `bqC` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `bqB` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `bqy` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `Position` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `Radius` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `bqz` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `bqG` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `Rotation` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `bqF` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `bqD` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `bqE` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x81` | `bqA` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x172` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x172` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x172` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x172` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x172` | `ObjectType` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x172` | `cpd` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x172` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x1d5` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x1d5` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x1d5` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x1d5` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x1d5` | `dYt` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x1d5` | `esg` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x1d5` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x233` | `bT` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `ada` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `V` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `jse` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `GUID` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `ImpactEndColor` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `ImpactLifeTime` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `ImpactStartColor` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `ImpactTexture` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `ImpactTextureEndScale` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `ImpactTextureStartScale` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `MainColor` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `MainTexture` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `MaxParticleSwingFrequency` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `MaxParticleSwingRadius` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `MaxWindLerp` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `NumParticlesPerLine` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `NumberOfRays` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `aPz` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `aPA` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `OffsetValues` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `Position` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `awP` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `StartingDirection` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `TextureRepeat` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `TextureScale` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `TextureScrollSpeed` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `UpdateAllLinesEveryFrame` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `UseCollisionTest` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `UseImpact` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x233` | `UseWindInfluence` | out of scope | Same request status; Particles/trails, render-box rain/snow or procedural hit / external-bone reactions. |
| `0x455` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x455` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x455` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x455` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x455` | `eCD` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x455` | `eCF` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x455` | `eCE` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x455` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x583` | `bT` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x583` | `ada` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x583` | `jse` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x583` | `GUID` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x583` | `dps` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x583` | `awP` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x583` | `dpr` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x634` | `bT` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `V` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `jvN` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `dJC` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `bE` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `erd` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `Position` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `Rotation` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `Hj` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `jvQ` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `bD` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `jvP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `erc` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `hFm` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x634` | `jvO` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x638` | `bT` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `ada` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `jse` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `GUID` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `eLh` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `fe` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `eLk` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `eLi` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `Position` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `Radius` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `awP` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `eLg` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x638` | `eLj` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6bb` | `bT` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6bb` | `ada` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6bb` | `jse` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6bb` | `dxN` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6bb` | `GUID` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6bb` | `dxM` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6bb` | `Position` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6bb` | `awP` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6bb` | `dxO` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6bb` | `dxP` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6e1` | `bT` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6e1` | `ada` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6e1` | `jse` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6e1` | `GUID` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6e1` | `awP` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6f3` | `bT` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6f3` | `ada` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6f3` | `jse` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6f3` | `cKr` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6f3` | `GUID` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6f3` | `jQq` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6f3` | `cKs` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6f3` | `awP` | partial | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x6f3` | `jQr` | missing | Failure reply uses routing/correlation only; solver does not consume this operation field. |
| `0x59` | `LightGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x59` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x59` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x59` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x59` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `LightGUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `ada` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `emc` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `aoG` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `jse` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `emd` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `Direction` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `aoH` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `GUID` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `Sk` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `eid` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `Position` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `Range` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `awP` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `eme` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5b` | `eic` | missing | Same request status; Not intercepted by this package. Original behaviour not claimed; see spec and existing owner. |
| `0x5a` | `LightGUID` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `ada` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `emc` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `V` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `aoG` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `jse` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `emd` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `Direction` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `aoH` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `GUID` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `egQ` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `Sk` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `eid` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `Position` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `Range` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `awP` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `eme` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5a` | `eic` | partial | Same request status; Existing light router produces failure receipts; light creation missing. |
| `0x5c` | `LightGUID` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `ada` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `emc` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `aoG` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `jse` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `emd` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `Direction` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `aoH` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `GUID` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `buY` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `Sk` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `eid` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `Position` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `Range` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `awP` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `eme` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5c` | `eic` | partial | Same request status; Existing light router produces failure receipts; light modify missing. |
| `0x5e` | `LightGUID` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `ada` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `V` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `jse` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `GUID` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `awP` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `iZS` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `InnerColor` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `InnerIntensity` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `InnerOn` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `InnerRadius` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `Sk` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `OuterColorNumber` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `OuterOn` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `OuterRadius` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `Position` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x5e` | `TextureName` | partial | Same request status; Existing light router produces failure receipts; spherical rendering missing. |
| `0x169` | `LightGUID` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `ada` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `V` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `jse` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `GUID` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `awP` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `jaa` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `jab` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `afr` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `Sk` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `Position` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `Radius` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `Rotation` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `bhH` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `jac` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x169` | `ivg` | partial | Same request status; Existing light router produces failure receipts; splatter rendering missing. |
| `0x2ae` | `LightGUID` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `ada` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `V` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `jse` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `GUID` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `ive` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `Sk` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `Position` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `awP` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `Rotation` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `bhH` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `ivg` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `ivf` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
| `0x2ae` | `ivd` | partial | Same request status; Existing light router produces failure receipts; volumetric rendering missing. |
