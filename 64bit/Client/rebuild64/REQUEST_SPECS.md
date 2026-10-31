# Engine-request specs: index, implementation order, open points

Written 2026-10-24 (Claude). **Research only**: nothing was built, run or launched; no code, HANDOFF.md, build.ps1 or tests were touched. Scope: every request of the `jad` engine-request family (proxy root 78, 219 classes; PLAYABLE_AB.md section 7) that rebuild64 does not implement: 185 unhandled + 10 routed-but-reported. Physics requests (zc family 3328, walk 0x17e, swim/ladder, 0x88, physics sensors 0xa0/0x244) are listed only (physics agent). Audio resource requests 0xb2/0x138/0x139 (root 179) are added to the audio group because Java waits on them.

Spec files (one per group):

| File | Content | Requests specified |
|---|---|---|
| [specs/requests/01_ui_2d.md](specs/requests/01_ui_2d.md) | 2D subsystem (scene, Z/clip, D3DX fonts, textures, receipts, draw order) + the 10 2D requests | 10 |
| [specs/requests/02_audio.md](specs/requests/02_audio.md) | Audio subsystem (FMOD Ex usage, replacement formulas) + 9 audio requests + 3 audio resource classes | 9 + 3 (root 179) |
| [specs/requests/03_animation_actor_visual.md](specs/requests/03_animation_actor_visual.md) | 3A animation / shader / particle; 3B relations (attachments), object visuals, lights | 71 |
| [specs/requests/04_other.md](specs/requests/04_other.md) | 4A sensors / containment / camera info; 4B timers + missiles / system / terrain editor; 4C physics list | 76 |

Totals: 166 root-78 requests specified (28 physics listed only, 1 abstract root `jad` 0x4e, 24 already implemented). Confidence of the specified requests: 63 disassembly-proven [D], 100 Ghidra-only [G], 3 inferred [I] (audio resource appendix: 0 D / 3 G). Difficulty: 94 S, 52 M, 17 L, 3 XL.

## 1. Method and shared facts (apply to every group file)

- **Dispatch [D].** The ClientEngine scene request container holds one list per manager (container +0x50..+0x90, routed by `0127c100` to the per-manager wrappers `0127c2a0`..`0127c910`). Each manager dispatcher loops its list and switches on the u16 type at request +0x22. The id -> handler tables in the spec files were decoded by walking every dispatcher in the unpatched DLL for all ids 1..0x7ff (byte-index and dword jump tables followed); the Ghidra switches were wrong in several places (e.g. object 0x634/0x638, sensor 0x33a-0x33e, camera 0x282/0x4d5). Managers: 2D `01314d00`, Audio `0131a9e0`, Animation `01322630`, Object `012ffc30`, Relation `013071a0`, Sensor `0130b960`, Particle `0131c450`, Timer `0131ece0`, Shader `013203b0`, System `01325090`, TerrainEditor `01325d30` (if-chain), Containment `0132c880`, Physics `013327c0`, Camera `01311f90`, Light `012fe0c0`, Environment `013183f0`.
- **Original field names [G].** Every proxy class has a reflection serializer listing original names with proxy-struct offsets (e.g. `00ac61e0` for `eep`). Matching those offsets to `proxy_wire_fields.csv` gives the original name of every payload field (e.g. eep `bsK` = TheText, jog = SF2DTextureInfoRequest with AlphaCutoffValue/TextureName).
- **Native x86 request layout [I, confirmed per handler where stated].** +0x00 vtable, +0x08 RequestingObjectGUID (`ada`), +0x10 ConditionalReceipt (`jse`), +0x18 request GUID, +0x20 Receipt (`awP`), +0x22 u16 type; from +0x28 each class level in turn (base first): its extra header GUIDs, then its fields in proxy order, natural x86 alignment (GUID/long 8, std::string 0x1c, std::vector 0x10, SFVector3 12, RGBA 16). Some families deviate by a few bytes (animation/shader +4, particle +0xc, containment +4 after ContainmentPlace, two relation layouts); the group files give the handler-read offsets. The x64 rebuild uses the generated `px::P<id>_<cls>` structs; offsets are only for re-reading the handlers.
- **Receipts [D/G].** After a handler returns its int result the manager receipt function sends a response when Receipt is set (always) or ConditionalReceipt is set and result != 0: dwords [0,1] RequestingObjectGUID, [2,3] engine/object GUID (manager slot, -1 if unset), [4,5] request GUID, [6] result. The response class is per family: 2D 0xdb `ny`, environment 0xc1 `aig`, relation 0xdd `gbx`, object 0xcb `agy`, light 0xda `jng`, sensor 0xd0 `fwe`, timer 0xde `om`, system 0x2f1, containment 0xc6 `ili` (details in the group files). **rebuild64 currently sends 0xc1 for every family (mw_engine.cpp); this must become per-family.**
- **Typed responses** do not always carry the request id: e.g. kef 517 -> dit 516, fpk 518 -> bxg 517, jog 0x62d -> imi 0x62e, amk 0x61 -> 0xc4 (Java 5121), 0x138 -> ll 0x139. The note `Source\notes\native_services_impl.md` lists `imi` as the eep reply and `kqg` as the kwa reply; both are wrong (imi is the jog reply, 0x229 kqg is the spawn reply).
- Concrete classes with **no client dispatcher case** (logged "Unknown ... Request", no receipt): eke 0x5f, gqd 0x91, mt 0x151, gwd 0x325, fii 0x67c, hqo 0x682, gaw 0x565 (physics) and all abstract bases. Handled ids that are not in root 78 (e.g. 0x3b7, 0x398, 0x3af, 0x476, 0x48c, 0x48d, 0x5a9-0x5ac, 0x67e, 0x680, 0x685-0x687) belong to classes outside this family and are out of scope.

## 2. Index of all 219 requests (+ 3 audio resource classes)

Status = rebuild64 today. Conf/Diff = the spec's overall confidence ([D]/[G]/[I]) and difficulty (S/M/L/XL). Handler = the dispatcher target (first call; object-family handlers follow the `01216e30` lock).

| id | class | original name | group | status | manager | handler | conf | diff | summary | spec |
|---|---|---|---|---|---|---|---|---|---|---|
| 0x4c (76) | `khk` | EnvironmentGlobalAtmosphereRequest | - | implemented | Environment | 013190e0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x4d (77) | `bbp` | EnvironmentGlobalEnvironmentMapRequest | - | implemented | Environment | 01319da0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x4e (78) | `jad` | SFRequestBase | base | unhandled | none | - | - | - | abstract base, never dispatched | - |
| 0x4f (79) | `dmd` | EnvironmentGlobalHazeRequest | - | implemented | Environment | 0131a090 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x50 (80) | `nj` | EnvironmentGlobalHemisphereRequest | - | implemented | Environment | 013193a0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x51 (81) | `aub` | EnvironmentGlobalPlanetRequest | - | implemented | Environment | 01319820 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x52 (82) | `duj` | EnvironmentGlobalWindRequest | - | implemented | Environment | 01319580 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x53 (83) | `lyx` | SFEnvironmentRequestBase (lyx) | other | unhandled | none | none | D | S | abstract environment base; unknown-request log, no receipt | specs/requests/04_other.md |
| 0x56 (86) | `bxs` | GlobalLinearFogRequest | - | implemented | Environment | 01318690 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x57 (87) | `krc` | GlobalPhysicsEnvironmentRequest | - | implemented | Environment | 01318ce0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x58 (88) | `ktg` | GlobalRenderObjectRequest | - | implemented | Environment | 01318eb0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x59 (89) | `emy` | SFLightRequestBase | visual | unhandled | none | none | D | S | abstract light base; unknown if sent | specs/requests/03_animation_actor_visual.md |
| 0x5a (90) | `cyi` | LightCreateRequest | visual | routed | Light | 012fe2a0 | D | M | create D3D9 spot/point/directional light | specs/requests/03_animation_actor_visual.md |
| 0x5b (91) | `dbf` | LightObjectRequestBase | visual | unhandled | none | none | D | S | abstract light-object base; unknown if sent | specs/requests/03_animation_actor_visual.md |
| 0x5c (92) | `bbg` | LightModifyRequest | visual | routed | Light | 012fe390 | G | S | modify D3D9 light parameters by mask | specs/requests/03_animation_actor_visual.md |
| 0x5d (93) | `kyj` | LightManagerSetupRequest | - | implemented | Light | 012fec30 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x5e (94) | `iny` | SphericalLightRequest | visual | routed | Light | 012fe790 | G | L | inner/outer sphere light with palette colour | specs/requests/03_animation_actor_visual.md |
| 0x5f (95) | `eke` | ObjectBillBoardRequest | visual | unhandled | none | none | D | S | no client case: billboards unsupported, logged | specs/requests/03_animation_actor_visual.md |
| 0x60 (96) | `eoj` | SFAnimationRequest | visual | unhandled | none | - | D | S | Abstract animation request base, no handler | specs/requests/03_animation_actor_visual.md |
| 0x61 (97) | `amk` | AnimationSetInfoRequest | visual | unhandled | Animation | 01322ec0 | G | S | Returns set names, types, durations (response 0xc4 hui) | specs/requests/03_animation_actor_visual.md |
| 0x62 (98) | `hbg` | AnimationControlSetupRequest | visual | unhandled | Animation | 01323120 | D | S | Sync controller clock to Java GlobalTime; bit1 ignored | specs/requests/03_animation_actor_visual.md |
| 0x63 (99) | `bbr` | AnimationDistanceTimerRequest | visual | unhandled | Animation | 01323870 | G | M | Animation time driven by distance moved | specs/requests/03_animation_actor_visual.md |
| 0x64 (100) | `kxf` | AnimationTimerRequest | visual | unhandled | Animation | 01322ae0 | D | S | Auto timer advancing animation time; add/set time | specs/requests/03_animation_actor_visual.md |
| 0x65 (101) | `emv` | AnimationTrackEventRequest | visual | unhandled | Animation | 01323520 | D | M | Keyed track/priority-blend events; response 0xc5 EventID | specs/requests/03_animation_actor_visual.md |
| 0x66 (102) | `fn` | AnimationTrackRequest | visual | unhandled | Animation | 013231e0 | D | S | Set track set/speed/weight/position/enable/priority/playback | specs/requests/03_animation_actor_visual.md |
| 0x68 (104) | `dcl` | SF3DAudioRequest | audio | unhandled | Audio | 0131add0 | D | M | 3D sound min/max, cone, position, rolloff; Mode/velocity unused | specs/requests/02_audio.md |
| 0x69 (105) | `aec` | SFAudioPlayRequest | audio | unhandled | Audio | 0131ad40 | G | S | Play/stop/restart/loop bits; 3D starts late when hearable | specs/requests/02_audio.md |
| 0x6a (106) | `hrv` | SFAudioRequest (base) | audio | unhandled | none | none (Unknown Audio Request) | D | S | Abstract base, never sent, logged without receipt | specs/requests/02_audio.md |
| 0x6b (107) | `ixq` | MicrophoneModifyRequest | audio | unhandled | Audio | 0131b4c0 | D | S | Master volume, listen radius, position, cumulative yaw rotation | specs/requests/02_audio.md |
| 0x6c (108) | `ifu` | OggAudioRequest | audio | unhandled | Audio | 0131b080 | G | M | Looping Ogg music streams with linear volume fades | specs/requests/02_audio.md |
| 0x6d (109) | `aeq` | SFCameraRequestBase (aeq) | other | unhandled | none | none | D | S | abstract camera base; unknown-request log, no receipt | specs/requests/04_other.md |
| 0x6e (110) | `hnx` | ThirdPersonCameraControllerRequest | - | implemented | Camera | 01312880 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x6f (111) | `kfx` | SFCameraInfoRequest | other | routed | Camera | 01312350 | G | S | camera info request -> cwr; rebuild returns -1 today | specs/requests/04_other.md |
| 0x70 (112) | `fhv` |  | - | implemented | Camera | 013121e0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x71 (113) | `bjn` | CameraCreateRequest | - | implemented | Camera | 013126d0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x72 (114) | `gcc` | SFContainmentRequestBase (gcc) | other | unhandled | none | none | D | S | abstract containment base; unknown-request log, no receipt | specs/requests/04_other.md |
| 0x73 (115) | `lou` | SFDiscContainmentRequest | other | unhandled | Containment | 0132f570 | G | M | SFDiscContainmentRequest: server jvv / ksp only | specs/requests/04_other.md |
| 0x74 (116) | `dho` | SFLineContainmentRequest | other | unhandled | Containment | 0132ddc0 | G | L | SFLineContainmentRequest: many client users: targeting line, 2D flash, kme ground probes, spell | specs/requests/04_other.md |
| 0x75 (117) | `gej` | SFRayContainmentRequest | other | unhandled | Containment | 0132cc20 | G | S | SFRayContainmentRequest: no 1048 sender | specs/requests/04_other.md |
| 0x76 (118) | `dkg` | SFRayObjectContainmentRequest | other | unhandled | Containment | 0132ed40 | G | M | SFRayObjectContainmentRequest: client: izh/bkm/gqn snap objects to a height object, epl, jpx, jxm | specs/requests/04_other.md |
| 0x77 (119) | `czo` | SFSphereContainmentRequest | other | unhandled | Containment | 0132d100 | G | M | SFSphereContainmentRequest: client: bap SFAreaInstantEffectFO, cbb, ccs SFChatManager, enb, kr, mcg | specs/requests/04_other.md |
| 0x78 (120) | `hes` | AnimationFrameInfoRequest | visual | unhandled | Animation | 01322cf0 | G | S | Returns skeleton frame names (response 0xc3) | specs/requests/03_animation_actor_visual.md |
| 0x79 (121) | `hnc` | ObjectLineMeshRequest | visual | unhandled | Object | 01300c30 | G | L | create/modify/remove textured line meshes | specs/requests/03_animation_actor_visual.md |
| 0x7a (122) | `bog` | SFObjectMovementMessage | - | implemented | Object | 01300200 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x7b (123) | `bqd` | ObjectPositionInfoRequest | visual | unhandled | Object | 01300640 | G | S | query object position/rotation, answer 0xcc bdj | specs/requests/03_animation_actor_visual.md |
| 0x7c (124) | `kwa` | ObjectPropertyRequest | visual | unhandled | Object | 013009b0 | G | M | scale, visibility (with children), subset visibility | specs/requests/03_animation_actor_visual.md |
| 0x7e (126) | `dyu` | ObjectRemoveRequest | - | implemented | Object | 013008f0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x7f (127) | `cxd` | SFObjectRequestBase | visual | unhandled | none | none | D | S | abstract object base; unknown if sent | specs/requests/03_animation_actor_visual.md |
| 0x80 (128) | `hve` | ObjectRotateRequest | visual | unhandled | Object | 01301810 | G | M | rotate object: axis-angle, quat, Euler, pivot | specs/requests/03_animation_actor_visual.md |
| 0x81 (129) | `ayr` | ObjectShapeCreateRequest | visual | unhandled | Object | 013020b0 | G | M | debug box/sphere/cylinder/torus/teapot shapes | specs/requests/03_animation_actor_visual.md |
| 0x83 (131) | `lfg` | SFParticleRequest | visual | unhandled | none | - | D | S | Abstract particle request base, no handler | specs/requests/03_animation_actor_visual.md |
| 0x84 (132) | `ces` | StandardParticleSystemRequest | visual | unhandled | Particle | 0131c600 | G | L | World emitter create/retire/modify | specs/requests/03_animation_actor_visual.md |
| 0x85 (133) | `nf` | Tri1ParticleSystemRequest | visual | unhandled | Particle | 0131ce90 | G | L | Tri1 particle system create/delete/modify | specs/requests/03_animation_actor_visual.md |
| 0x87 (135) | `dmf` | PhysicsModifyObjectRelativeRequest | physics | unhandled | Physics | 01333140 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x88 (136) | `igp` | PhysicsModifyObjectRequest | physics | routed | Physics | 01332c50 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x8a (138) | `zc` |  | physics | unhandled | none | - | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x8b (139) | `gfn` | PhysicsSystemModifyRequest | physics | unhandled | Physics | 01333520 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x8c (140) | `bxk` | CameraObjectPositionalRelationRequest | visual | unhandled | Relation | 01307ce0 | G | M | camera follows object with offset | specs/requests/03_animation_actor_visual.md |
| 0x8d (141) | `gkv` | PositionalRelation771 | visual | unhandled | Relation | 013070a0 | D | S | no-op, receipt result 0 | specs/requests/03_animation_actor_visual.md |
| 0x8e (142) | `cmv` | ObjectLightRelationRequest | visual | unhandled | Relation | 013070a0 | D | S | no-op in client, receipt result 0 | specs/requests/03_animation_actor_visual.md |
| 0x8f (143) | `hgf` | ObjectToAnimatedFramePositionalRelationRequest | visual | unhandled | Relation | 01308700 | G | L | attach object to animated bone frame | specs/requests/03_animation_actor_visual.md |
| 0x90 (144) | `clc` | ObjectToObjectPositionalRelationRequest | visual | unhandled | Relation | 01307560 | G | M | modify/remove object-to-object relation | specs/requests/03_animation_actor_visual.md |
| 0x91 (145) | `gqd` | PositionalRelation770 | visual | unhandled | none | none | D | S | no client case; unknown relation logged | specs/requests/03_animation_actor_visual.md |
| 0x92 (146) | `age` | SFObjectRelationRequestBase | visual | unhandled | none | none | D | S | abstract relation base; unknown if sent | specs/requests/03_animation_actor_visual.md |
| 0x93 (147) | `ieg` | SF2DFontRequest | UI | unhandled | 2D | 01316630 | D | S | Create/delete ID3DXFont; height = -MulDiv(size, dpiY, 72) | specs/requests/01_ui_2d.md |
| 0x94 (148) | `aba` | SF2DLifeRequest | UI | unhandled | 2D | 01316280 | D | S | Delete any 2D object or font by ObjectGUID; -5 if absent | specs/requests/01_ui_2d.md |
| 0x95 (149) | `cld` | SF2DRequest (base) | UI | unhandled | none | none (Unknown 2D Request) | D | S | Abstract base, never sent; native logs unknown, no receipt | specs/requests/01_ui_2d.md |
| 0x96 (150) | `hgg` | SF2DScrollRequest | UI | unhandled | 2D | 01315690 | G | S | Worldbuilder ticker text; stored but never drawn natively | specs/requests/01_ui_2d.md |
| 0x97 (151) | `hrt` | SF2DSpriteDCRequest | UI | unhandled | 2D | 01316990 | G | M | Browser-buffer sprite; no sender in 1048 JAR | specs/requests/01_ui_2d.md |
| 0x98 (152) | `gsw` | SF2DSpriteRequest | UI | unhandled | 2D | 01315ae0 | D | M | GUI/effect sprites: texture, tint, scale, rotation, clip, Z | specs/requests/01_ui_2d.md |
| 0x99 (153) | `eep` | SF2DTextRequest | UI | unhandled | 2D | 01314f70 | D | M | GUI text: RECT Position..RectStop, DT flags, scissor post-clip | specs/requests/01_ui_2d.md |
| 0x9a (154) | `jk` | SF2DCursorRequest | UI | unhandled | 2D | 01316ff0 | G | S | D3D hardware cursor; no Java sender | specs/requests/01_ui_2d.md |
| 0x9b (155) | `v` | SFSensorRequestBase (v) | other | unhandled | none | none | D | S | abstract sensor base; unknown-request log, no receipt | specs/requests/04_other.md |
| 0x9c (156) | `eqr` | SFCollisionSensorRequest | other | unhandled | Sensor | 0130d0c0 | G | M | collision sensor create/delete; hit notifications 0xd2 ky | specs/requests/04_other.md |
| 0x9d (157) | `iga` | SFHeavyCollisionSensorRequest | other | unhandled | Sensor | 0130d4d0 | G | S | heavy collision sensor; no 1048 sender | specs/requests/04_other.md |
| 0x9e (158) | `fpk` | SFLineSweepSensorRequest | other | unhandled | Sensor | 0130e2a0 | G | L | SFLineSweepSensorRequest: needed for crosshair target info and third-person aim/shoulder walls | specs/requests/04_other.md |
| 0x9f (159) | `kef` | SFPositionalReportSensorRequest | other | unhandled | Sensor | 0130da10 | G | M | SFPositionalReportSensorRequest: camera, own mesh object and particle effects use it | specs/requests/04_other.md |
| 0xa0 (160) | `diu` | PhysicsStateSensorRequest | physics | unhandled | Sensor | 0130e6c0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0xa1 (161) | `jgd` | SFPhysicsMotionStateSensorRequest | other | unhandled | Sensor | 0130ea40 | G | M | SFPhysicsMotionStateSensorRequest: physics-dependent | specs/requests/04_other.md |
| 0xa2 (162) | `cgd` | SFShaderRequest | visual | unhandled | none | - | D | S | Abstract shader request base, no handler | specs/requests/03_animation_actor_visual.md |
| 0xa3 (163) | `iqj` | ModifyShaderRequest | visual | unhandled | Shader | 013205b0 | G | M | Replace global or material shader by name/id | specs/requests/03_animation_actor_visual.md |
| 0xa4 (164) | `inq` | ModifyShaderTextureRequest | visual | unhandled | Shader | 01320e70 | G | M | Swap texture by old name or slot | specs/requests/03_animation_actor_visual.md |
| 0xa5 (165) | `ot` | ModifyShadowShaderRequest | visual | unhandled | Shader | 01320ce0 | G | S | Toggle object shadow casting | specs/requests/03_animation_actor_visual.md |
| 0xa6 (166) | `ioa` | ShaderInfoRequest | visual | unhandled | Shader | 01320850 | G | S | Report subsets, shaders, textures (response 0xd7) | specs/requests/03_animation_actor_visual.md |
| 0xa7 (167) | `li` | ModifyShaderMaterialRequest | visual | unhandled | Shader | 01321350 | G | M | Set ambient/diffuse/power globally or per material | specs/requests/03_animation_actor_visual.md |
| 0xa8 (168) | `fpt` | PositionInterpolatingTimerRequest | other | unhandled | Timer | 0131ef30 | G | M | interpolates remote object position/rotation between updates | specs/requests/04_other.md |
| 0xa9 (169) | `kgr` | SFTimerRequestBase | other | unhandled | none | none (abstract) | D | S | abstract timer base; AssignGUID, AutoUpdate, TimerGUID | specs/requests/04_other.md |
| 0xaa (170) | `jdj` | SFCreateVelocityAutoTimerRequest | other | unhandled | Timer | 0131f5d0 | G | L | straight missile timer; hit/max-distance result 0xdf anr | specs/requests/04_other.md |
| 0x126 (294) | `kge` | MicrophoneCreateRequest | audio | unhandled | Audio | 0131b6a0 | G | S | Creates listener; Active becomes scene listener | specs/requests/02_audio.md |
| 0x127 (295) | `coi` | TracerToObjectPositionalRelationRequest | visual | unhandled | Relation | 01308d20 | G | L | weapon/missile ribbon trail attached to object | specs/requests/03_animation_actor_visual.md |
| 0x128 (296) | `kyl` | MicrophoneToCameraPositionalRelationRequest | visual | unhandled | Relation | 01309a10 | G | S | audio listener follows camera | specs/requests/03_animation_actor_visual.md |
| 0x129 (297) | `euu` | QuadParticleSystemRequest | visual | unhandled | Particle | 0131d600 | G | XL | Spell/impact quad particles create/delete/modify | specs/requests/03_animation_actor_visual.md |
| 0x12c (300) | `gwb` | ModifyMeshMaterialRequest | visual | unhandled | Shader | 013215c0 | G | L | Editor texture painting by screen pick, save mesh | specs/requests/03_animation_actor_visual.md |
| 0x135 (309) | `awh` | SFAudioLifeRequest | audio | unhandled | Audio | 0131bd20 | G | S | Deletes audio object, stops channel, releases GUID | specs/requests/02_audio.md |
| 0x136 (310) | `hsw` | SF2DAudioRequest | audio | unhandled | Audio | 0131b850 | D | S | 2D frequency/pan/volume stored, never applied; no Java sender | specs/requests/02_audio.md |
| 0x137 (311) | `ixf` | ObjectToAudioPositionalRelationRequest | visual | unhandled | Relation | 01309e50 | G | M | 3D sound follows object | specs/requests/03_animation_actor_visual.md |
| 0x13b (315) | `dc` | SFCreatePhysicsVelocityAutoTimerRequest | other | unhandled | Timer | 0131f840 | G | L | ballistic missile timer (arrows); result 0x13a ecr with normal | specs/requests/04_other.md |
| 0x13d (317) | `lln` | CameraToObjectAttachRelationRequest | visual | unhandled | Relation | 0130a390 | G | M | first-person object attached to camera | specs/requests/03_animation_actor_visual.md |
| 0x14c (332) | `fqy` | ObjectToObjectPositionalRelationRequest777 | visual | unhandled | Relation | 01308340 | G | M | create/modify object-to-object relation (kli) | specs/requests/03_animation_actor_visual.md |
| 0x14f (335) | `btv` | AnimationAudioControllerRequest | audio | unhandled | Audio | G:inline: logs "SFAnimationAudioControllerRequest is DEPRECATED!", receipt(0) | G | S | Deprecated; logged, receipt result 0 | specs/requests/02_audio.md |
| 0x151 (337) | `mt` | SFSphereSensorRequestBase (mt) | other | unhandled | none | none | D | S | abstract sphere-sensor base; no client case | specs/requests/04_other.md |
| 0x165 (357) | `fam` | AnimationSetOverrideRequest | visual | unhandled | Animation | 01323ba0 | G | M | Fixed-time pose override set, enable/disable | specs/requests/03_animation_actor_visual.md |
| 0x168 (360) | `hpn` | AnimationSetFrameInfoRequest | visual | unhandled | Animation | 01323cd0 | G | S | Frames animated by a set (debug, response 0x167) | specs/requests/03_animation_actor_visual.md |
| 0x169 (361) | `iob` | SplatterLightRequest | visual | routed | Light | 012fee00 | G | L | projected light splat, global splatter palette | specs/requests/03_animation_actor_visual.md |
| 0x172 (370) | `bft` | ObjectTypeModifyRequest | visual | unhandled | Object | 01304830 | G | S | set object type bits (obj+0xdc) | specs/requests/03_animation_actor_visual.md |
| 0x179 (377) | `ela` | SFObjectLoadSensorRequest | other | unhandled | Sensor | 0130b860 | G | S | SFObjectLoadSensorRequest: needed: lob level loader tracks per-object load state | specs/requests/04_other.md |
| 0x17e (382) | `kzf` | PhysicsWalkControllerRequest | physics | routed | Physics | 013339b0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x180 (384) | `fai` | SFPhysicsContactAngleSensorRequest | other | unhandled | Sensor | 0130ef90 | G | S | SFPhysicsContactAngleSensorRequest: physics-dependent; no 1048 sender | specs/requests/04_other.md |
| 0x1a1 (417) | `dba` | PhysicsHorseControllerRequest | physics | unhandled | Physics | 01333e40 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x1a4 (420) | `pd` | SFAreaLoadSensorRequest | other | unhandled | Sensor | 0130f4c0 | G | M | SFAreaLoadSensorRequest: lob waits for AllLoaded before ending the load screen | specs/requests/04_other.md |
| 0x1d4 (468) | `dks` | AnimationEyeControllerRequest | visual | unhandled | Animation | 01323f10 | G | L | Eye look/blink controller create/modify/delete | specs/requests/03_animation_actor_visual.md |
| 0x1d5 (469) | `dia` | ObjectLevelRemoveRequest | visual | unhandled | Object | 01304990 | G | M | unload level by name | specs/requests/03_animation_actor_visual.md |
| 0x1d6 (470) | `gng` |  | - | implemented | Object | 013de9d0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x1f9 (505) | `lkx` | ParticleObjectToAnimatedFramePositionalRelationRequest | visual | unhandled | Relation | 0130a870 | G | M | particle emitter attached to bone frame | specs/requests/03_animation_actor_visual.md |
| 0x202 (514) | `kf` | PhysicsSwimControllerRequest | physics | routed | Physics | 01336810 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x203 (515) | `eyf` | PhysicsHoverControllerRequest | physics | unhandled | Physics | 01336ca0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x204 (516) | `fea` | PhysicsBoatControllerRequest | physics | unhandled | Physics | 013370e0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x209 (521) | `gxv` | SFCameraSensorRequest | other | unhandled | Sensor | 0130f750 | G | M | SFCameraSensorRequest: water-distance for the camera: underwater effects | specs/requests/04_other.md |
| 0x20c (524) | `jmi` | SFPhysicsAnimatedContactSensorRequest | other | unhandled | Sensor | 0130fa90 | G | S | SFPhysicsAnimatedContactSensorRequest: physics-dependent; no 1048 sender | specs/requests/04_other.md |
| 0x221 (545) | `mad` |  | physics | unhandled | Physics | 01335ea0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x224 (548) | `kel` | PhysicsClimbLadderControllerRequest | physics | routed | Physics | 013375b0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x230 (560) | `eoc` | PhysicsForceFieldRequest | physics | unhandled | Physics | 013379f0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x233 (563) | `aqo` | ObjectRenderBoxRequest | visual | unhandled | Object | 01304aa0 | G | XL | rain/snow/ray render box effect | specs/requests/03_animation_actor_visual.md |
| 0x234 (564) | `fci` | EnvironmentGlobalSkyObjectRequest | - | implemented | Environment | 0131a260 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x235 (565) | `kun` | ObjectToCameraPositionalRelationRequest | visual | unhandled | Relation | 0130ade0 | G | S | object follows camera with offset | specs/requests/03_animation_actor_visual.md |
| 0x236 (566) | `afq` |  | physics | unhandled | Physics | 01336400 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x23a (570) | `ibq` | SFGUIDContainmentRequest | other | unhandled | Containment | 0132ff60 | G | S | SFGUIDContainmentRequest: client: hba chat proxy, jhk action handler "list objects" admin/debug | specs/requests/04_other.md |
| 0x23d (573) | `aeb` | PhysicsMountSwimControllerRequest | physics | unhandled | Physics | 01338740 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x23e (574) | `ivs` | PhysicsObjectInfoRequest | physics | unhandled | Physics | 01338c40 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x244 (580) | `ijh` | PhysicsMovementSensorRequest | physics | unhandled | Sensor | 0130ffc0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x24d (589) | `zh` | AnimationDynamicHitRequest | visual | unhandled | Animation | 01324320 | G | XL | Procedural hit reaction on animated object | specs/requests/03_animation_actor_visual.md |
| 0x252 (594) | `gup` | AnimatedCameraControllerRequest | - | implemented | Camera | 01312bd0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x25c (604) | `cxg` | CameraModifyRequest | - | implemented | Camera | 01313440 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x270 (624) | `hxj` | PhysicsTankControllerRequest | physics | unhandled | Physics | 01338ec0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x278 (632) | `ekt` | HemisphericalCameraControllerRequest | - | implemented | Camera | 013137e0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x27b (635) | `izd` | ExplosionParticleSystemRequest | visual | unhandled | Particle | 0131df90 | G | L | Explosion particle system create/delete/modify | specs/requests/03_animation_actor_visual.md |
| 0x282 (642) | `dcf` | FirstPersonCameraControllerRequest | - | implemented | Camera | 01313a50 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x283 (643) | `jwh` | CameraControllerCommonRequest | - | implemented | Camera | 01313ec0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x28f (655) | `lbw` | ShaderAnimationSubsetMeshChangeRequest | visual | unhandled | Shader | 01321910 | G | M | Replace actor subset or whole mesh (equipment) | specs/requests/03_animation_actor_visual.md |
| 0x290 (656) | `jbm` | SFObjectLifeSensorRequest | other | unhandled | Sensor | 013104a0 | G | S | SFObjectLifeSensorRequest: no 1048 sender | specs/requests/04_other.md |
| 0x294 (660) | `kwh` | PhysicsAnimatedInfluenceRequest | physics | unhandled | Physics | 013393d0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x29f (671) | `cyx` | SFCollisionImpactSensorRequest | other | unhandled | Sensor | 01310790 | G | S | SFCollisionImpactSensorRequest: physics-dependent; no 1048 sender | specs/requests/04_other.md |
| 0x2ae (686) | `hqu` | VolumetricLightRequest | visual | routed | Light | 012ff330 | G | L | volumetric light object (no 1048 sender) | specs/requests/03_animation_actor_visual.md |
| 0x2cb (715) | `aqs` | TerrainEditorRequestBase | other | unhandled | none | none (abstract) | D | S | abstract terrain-editor base | specs/requests/04_other.md |
| 0x2cc (716) | `izi` | SFTerrainEditorSetBrushRequest | other | unhandled | TerrainEditor | 01325d30 inline | D | S | sets terrain brush state (editor) | specs/requests/04_other.md |
| 0x2cd (717) | `ekv` | TerrainEditor mouse input | other | unhandled | TerrainEditor | 01325d30 inline | D | S | mouse brush application and sampling (bkm worldbuilder) | specs/requests/04_other.md |
| 0x2ce (718) | `cah` | TerrainEditor undo/redo | other | unhandled | TerrainEditor | 01325d30 inline | D | S | undo or redo terrain edit | specs/requests/04_other.md |
| 0x2cf (719) | `eix` | TerrainEditor recreate mesh | other | unhandled | TerrainEditor | 01325d30 inline | D | S | rebuild terrain mesh of object (inferred) | specs/requests/04_other.md |
| 0x2d0 (720) | `iai` | TerrainEditor commit | other | unhandled | TerrainEditor | 01325d30 inline | D | S | editor commit/save (inferred) | specs/requests/04_other.md |
| 0x2d1 (721) | `lo` | TerrainEditor wireframe | other | unhandled | TerrainEditor | 01325d30 inline | D | S | toggle wireframe | specs/requests/04_other.md |
| 0x2f0 (752) | `kex` | SystemRequestBase | other | unhandled | none | none (abstract) | D | S | abstract system request base | specs/requests/04_other.md |
| 0x2f5 (757) | `hzi` | SystemIProfRequest | other | unhandled | System | 013252b0 | D | S | admin profiler control flags; no gameplay effect | specs/requests/04_other.md |
| 0x2f9 (761) | `jki` | PhysicsVolumeModifierRequest | physics | unhandled | Physics | 01339a60 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x30a (778) | `gmb` | SFMultipleLineContainmentRequest | other | unhandled | Containment | 01330220 | G | M | SFMultipleLineContainmentRequest: server AI: eip SFGuardTowerKOSPolicy, fzn SFAILocalTargetManagerComplex | specs/requests/04_other.md |
| 0x313 (787) | `kev` |  | physics | unhandled | Physics | 0133a570 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x315 (789) | `ion` | SimpleAnimatedCameraControllerRequest | - | implemented | Camera | 01312ff0 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x325 (805) | `gwd` | SFAreaOfInterestSensorRequestBase (gwd) | other | unhandled | none | none | D | S | abstract AOI sensor base; no client case | specs/requests/04_other.md |
| 0x33a (826) | `fkv` | SFStaticSphereSensorRequest | other | unhandled | Sensor | 0130c800 | G | M | SFStaticSphereSensorRequest: server AI/GL senders; client rarely | specs/requests/04_other.md |
| 0x33b (827) | `elo` | SFObjectAttachedSphereSensorRequest | other | unhandled | Sensor | 0130c4d0 | G | M | SFObjectAttachedSphereSensorRequest: server AI/GL senders; client rarely | specs/requests/04_other.md |
| 0x33c (828) | `agc` | SFDeleteSensorRequest | other | unhandled | Sensor | 01310b30 | G | S | SFDeleteSensorRequest: used by client area sensors cdd/fob too | specs/requests/04_other.md |
| 0x33d (829) | `geb` | SFStaticAreaOfInterestSensorRequest | other | unhandled | Sensor | 0130c380 | G | M | SFStaticAreaOfInterestSensorRequest: server: idi SFEngineAOI; not needed for the offline client | specs/requests/04_other.md |
| 0x33e (830) | `eij` | SFObjectAttachedAreaOfInterestSensorRequest | other | unhandled | Sensor | 0130c120 | G | M | SFObjectAttachedAreaOfInterestSensorRequest: server: idi SFEngineAOI; not needed for the offline client | specs/requests/04_other.md |
| 0x34c (844) | `vj` | TerrainEditor export info | other | unhandled | TerrainEditor | 01325d30 inline | D | S | editor info query with response (inferred) | specs/requests/04_other.md |
| 0x34d (845) | `alv` | TerrainEditor materials | other | unhandled | TerrainEditor | 01325d30 inline | D | S | set material list | specs/requests/04_other.md |
| 0x34e (846) | `lhr` | TerrainEditor road fit | other | unhandled | TerrainEditor | 01325d30 inline | D | S | fit terrain to road mesh | specs/requests/04_other.md |
| 0x37c (892) | `emh` | PhysicsAnimationSimpleStreamControllerRequest | physics | unhandled | Physics | 0133a860 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x382 (898) | `gag` |  | physics | unhandled | Physics | 0133af20 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x384 (900) | `fzm` | SystemPhysicsDebugInfoRequest | other | unhandled | System | 01325390 | G | S | physics debug dump; produces no output in this build | specs/requests/04_other.md |
| 0x385 (901) | `lga` | AnimationGlobalAttributesRequest | visual | unhandled | Animation | 01322530 | D | S | Sets global externally-animated-bones influence | specs/requests/03_animation_actor_visual.md |
| 0x388 (904) | `gda` | SystemDebugInfoRequest | other | unhandled | System | 01325540 | G | S | scene/manager debug dump to debugger or 0x389 report strings | specs/requests/04_other.md |
| 0x39c (924) | `jlc` | SFMoveStaticPositionSensorRequest | other | unhandled | Sensor | 01310df0 | G | S | move a static sensor; -5 for attached kinds | specs/requests/04_other.md |
| 0x3b2 (946) | `lcu` | ObjectToObjectPositionalRelationRequest782 | visual | unhandled | Relation | 013078f0 | G | M | create rigid object relation: mounts, boats | specs/requests/03_animation_actor_visual.md |
| 0x3bd (957) | `hbv` | SFObjectVisibilityContainmentRequest (hbv) | other | unhandled | Containment | 01330ab0 | G | M | SFObjectVisibilityContainmentRequest: no 1048 sender | specs/requests/04_other.md |
| 0x3bf (959) | `lge` | MeshChannelsRequest | other | unhandled | TerrainEditor | 01325d30 inline | D | S | mesh channel edit | specs/requests/04_other.md |
| 0x3c1 (961) | `dgo` | TerrainEditor channel ids | other | unhandled | TerrainEditor | 01325d30 inline | D | S | mesh channel id list | specs/requests/04_other.md |
| 0x43e (1086) | `byv` | PhysicsAnimationDragonControllerRequest | physics | unhandled | Physics | 0133b0a0 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x455 (1109) | `dsh` | ObjectTeleportPositionRequest | visual | unhandled | Object | 013052c0 | I | M | queued teleport position search (blink) | specs/requests/03_animation_actor_visual.md |
| 0x461 (1121) | `dmu` | SF2DPolyLineRequest | UI | unhandled | 2D | 01317460 | D | S | Worldbuilder clip-space line strip, ambient-colour lit, always on top | specs/requests/01_ui_2d.md |
| 0x48f (1167) | `fsi` | SFLevelSensorRequest | other | unhandled | Sensor | 013115b0 | I | S | SFLevelSensorRequest: debug/render report | specs/requests/04_other.md |
| 0x493 (1171) | `eqo` | SystemLevelManagementRequest | other | unhandled | System | 01324f80 | D | S | level amortizer settings; native ignores them, receipt 0 | specs/requests/04_other.md |
| 0x4d3 (1235) | `khc` | PhysicsModifyPhysicsObjectTypeRequest | physics | unhandled | Physics | 0133a310 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x4d5 (1237) | `ms` | TankCameraControllerRequest | - | implemented | Camera | 01313f70 | - | - | implemented in rebuild64 | PLAYABLE_AB.md / ENVIRONMENT_DESIGN.md |
| 0x513 (1299) | `czw` | SystemDebugInfoRequest (routed, ddr) | other | unhandled | System | 01325540 | G | S | routed debug dump with NodeID header | specs/requests/04_other.md |
| 0x519 (1305) | `knh` | SystemDebugPrint (Text) | other | unhandled | System | ind | D | S | prints server-supplied text to the debugger | specs/requests/04_other.md |
| 0x521 (1313) | `bww` | SystemIProfRequest (routed, ddr) | other | unhandled | System | 013252b0 | D | S | routed profiler control; same handler as hzi | specs/requests/04_other.md |
| 0x52b (1323) | `hsf` | SystemIProfDisplayRequest | other | unhandled | System | 01325920 | D | S | stores profiler texts/zone history for overlay | specs/requests/04_other.md |
| 0x52c (1324) | `fbi` | SFCommandEngineRouterSensorRequest (fbi) | other | unhandled | Sensor | none | G | S | command-router sensor; original no-op, no receipt | specs/requests/04_other.md |
| 0x52d (1325) | `crg` | SFDistributionReportContainmentRequest (crg) | other | unhandled | Containment | none | D | S | command-router containment; original no-op, no receipt | specs/requests/04_other.md |
| 0x52e (1326) | `dzt` | routed delete timer (DestinationGUID) | other | unhandled | Timer | none (case drops it) | D | S | admin-routed timer delete; client drops it, no receipt | specs/requests/04_other.md |
| 0x52f (1327) | `erk` | CommandEngineRouterRelation | visual | unhandled | Relation | inline no-op | D | S | ignored: no action, no receipt | specs/requests/03_animation_actor_visual.md |
| 0x534 (1332) | `gxa` | SFDeleteAutoTimerRequest | other | unhandled | Timer | 0131fc80 | D | S | deletes interpolating/velocity/physics timer; -5 unknown, -1 type | specs/requests/04_other.md |
| 0x565 (1381) | `gaw` | PhysicsSystemModifyRequest | physics | unhandled | none | - | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x56e (1390) | `cg` | AnimationAudioController sets | visual | unhandled | Animation | 01324540 | G | M | Footstep phase rules per animation set | specs/requests/03_animation_actor_visual.md |
| 0x571 (1393) | `hdy` | AnimationAudioController sounds | visual | unhandled | Animation | 013247a0 | G | M | Material+type to footstep sound GUIDs | specs/requests/03_animation_actor_visual.md |
| 0x575 (1397) | `aus` | AnimationAudioController remove | visual | unhandled | Animation | 01324c70 | G | S | Remove footstep audio controller | specs/requests/03_animation_actor_visual.md |
| 0x576 (1398) | `iwt` | AnimationAudioController create | visual | unhandled | Animation | 013249e0 | G | M | Create footstep controller with texgroup config | specs/requests/03_animation_actor_visual.md |
| 0x578 (1400) | `hal` |  | physics | unhandled | Physics | 01335990 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x57e (1406) | `fdh` | SFMultipleSphereSweepContainmentRequest (fdh) | other | unhandled | Containment | 01331440 | G | M | SFMultipleSphereSweepContainmentRequest: no 1048 sender | specs/requests/04_other.md |
| 0x583 (1411) | `bym` | ObjectParkingRequest | visual | unhandled | Object | 01305500 | G | L | find character parking place, answer 0x584 avr | specs/requests/03_animation_actor_visual.md |
| 0x588 (1416) | `gtf` | SFBoxGridContainmentRequest (gtf) | other | unhandled | Containment | 01331810 | G | M | SFBoxGridContainmentRequest: navmesh generator lpa / rr, server/tool | specs/requests/04_other.md |
| 0x59e (1438) | `ado` |  | physics | unhandled | Physics | 01334390 | - | - | physics agent | specs/requests/04_other.md (4C list) |
| 0x5ba (1466) | `hqy` | SFModifyRadiusSensorRequest | other | unhandled | Sensor | 013117d0 | G | S | modify sensor inner/outer radius | specs/requests/04_other.md |
| 0x62d (1581) | `jog` | SF2DTextureInfoRequest | UI | unhandled | 2D | 01317a20 | G | M | Texture size, alpha bounds, hit bitmap; reply imi 0x62e; gates old GUI | specs/requests/01_ui_2d.md |
| 0x634 (1588) | `jck` | Object3DTextRequest | visual | unhandled | Object | 01302740 | G | M | 3D extruded text mesh | specs/requests/03_animation_actor_visual.md |
| 0x638 (1592) | `dzf` | ObjectFindGroundPositionRequest | visual | unhandled | Object | 013de810 | G | M | find valid ground position, answer 0x639 jpz | specs/requests/03_animation_actor_visual.md |
| 0x67c (1660) | `fii` | SFAreaOfEffectSensorRequestBase (fii) | other | unhandled | none | none | D | S | abstract AOE sensor base; no client case | specs/requests/04_other.md |
| 0x67d (1661) | `ick` | SFObjectAttachedAreaOfEffectSensorRequest | other | unhandled | Sensor | 0130c990 | G | M | SFObjectAttachedAreaOfEffectSensorRequest: client area spells / area effects | specs/requests/04_other.md |
| 0x67f (1663) | `fzb` | SFStaticAreaOfEffectSensorRequest | other | unhandled | Sensor | 0130cbc0 | G | M | SFStaticAreaOfEffectSensorRequest: client area spells / area effects | specs/requests/04_other.md |
| 0x682 (1666) | `hqo` | SFDistanceOfInterestSensorRequestBase (hqo) | other | unhandled | none | none | D | S | abstract distance-of-interest base; no client case | specs/requests/04_other.md |
| 0x684 (1668) | `jnp` | SFObjectAttachedDistanceOfInterestSensorRequest | other | unhandled | Sensor | 0130cc90 | G | M | SFObjectAttachedDistanceOfInterestSensorRequest: no 1048 sender | specs/requests/04_other.md |
| 0x6bb (1723) | `cck` | ObjectRoadRequest | visual | unhandled | Object | 01303510 | G | L | build road mesh from spline, answer 0x6bc | specs/requests/03_animation_actor_visual.md |
| 0x6e1 (1761) | `ktn` | ObjectComplexBoundsRequest | visual | unhandled | Object | 013032a0 | G | S | query object AABB/sphere, answer 0x6e2 cuw | specs/requests/03_animation_actor_visual.md |
| 0x6e9 (1769) | `imy` | TerrainEditor vegetation export | other | unhandled | TerrainEditor | 01325d30 inline | D | S | vegetation export (bqz level converter) | specs/requests/04_other.md |
| 0x6ea (1770) | `ise` | TerrainEditor bitmap convert | other | unhandled | TerrainEditor | 01325d30 inline | D | S | bitmap to SFTM conversion (inferred) | specs/requests/04_other.md |
| 0x6eb (1771) | `ikn` | TerrainEditor terrain xml export | other | unhandled | TerrainEditor | 01325d30 inline | D | S | terrain xml export (bqz) | specs/requests/04_other.md |
| 0x6ec (1772) | `jkc` | TerrainEditor modified meshes | other | unhandled | TerrainEditor | 01325d30 inline | D | S | save modified terrain meshes (bqz) | specs/requests/04_other.md |
| 0x6ed (1773) | `gph` | ShaderReloadRequest | visual | unhandled | Shader | 01321fc0 | G | S | Re-resolve shaders of all mesh objects | specs/requests/03_animation_actor_visual.md |
| 0x6f0 (1776) | `nb` | TerrainEditor channel dissipation | other | unhandled | TerrainEditor | 01325d30 inline | D | S | channel dissipation (inferred) | specs/requests/04_other.md |
| 0x6f3 (1779) | `jtp` | ObjectAudioOcclusionRequest | visual | unhandled | Object | 01302e80 | I | M | environment audio distance query, answer 0x6f4 gx | specs/requests/03_animation_actor_visual.md |
| 0xb2 (178) | `aci` | SFResourceRequest (audio) | audio (root 179) | unhandled | resource | none (Unknown RenderResourceRequest) | G | S | Debug-only sender mz; no native case | specs/requests/02_audio.md |
| 0x138 (312) | `byn` | SFResourceAudioAssembleRequest | audio (root 179) | unhandled | resource | 01235c90 (resource dispatcher 01234590) | G | L | XML 2D/3D sound create, preload, answer ll with length | specs/requests/02_audio.md |
| 0x139 (313) | `ll` | SFResourceAudioAssembleResponse | audio (root 179) | unhandled | resource | posted by 01235c90 | G | S | Result, length ms, error text; Java waits for it | specs/requests/02_audio.md |

## 3. Recommended implementation order (two large chunks)

Owner rule stays: build first, test later. Each step names the request ids; details are in the group files.

### Chunk 1: UI (2D renderer + its Java gates)

1. **Shared request plumbing** (`mw_engine.cpp`): per-family receipt classes instead of 0xc1 for everything (2D 0xdb `ny`,
   relation 0xdd, object 0xcb, light 0xda, sensor 0xd0, timer 0xde, system 0x2f1, containment 0xc6); keep "Unknown ... Request"
   logging without receipt for ids the original does not handle. Also fixes the light receipts already sent today.
2. **`mw_2d` scene** (new, D3D9 + D3DX for parity in this phase): GUID registry (AssignGUID through the GUID generator), types
   font / text / sprite / polyline / scroll / browser sprite, ZPos ordering of visible objects, GroupID, per-primitive clip.
3. **0x93 `ieg` font** (ID3DXFont cache; height = -MulDiv(FontSize, LOGPIXELSY, 72)) -> **0x99 `eep` text** (RECT from Position
   .. RectStop, DisplayMethod = DT_* flags, post-clip rectangle as scissor) -> **0x98 `gsw` sprite** (texture cache under
   `texture/dds/`, tint, scaling, rotation centre, clip, Z) -> **0x62d `jog` texture info** with its reply **0x62e `imi`**
   (size, alpha bounds, hit bitmap: the old GUI creates widgets only after this reply) -> **0x94 `aba` delete**.
4. **Frame integration**: 2D pass last, right before EndScene, depth off, sprite batch with text inside; **0x461 `dmu`**
   polylines after the batch (always on top).
5. **`setNewInputMethod`** must also set the global that switches sprite clipping to the screen-space scissor (original
   global 0198ddb3; `n_setNewInputMethod` in `mw_natives.cpp` only updates the HID today).
6. Log-only / minimal: 0x95 `cld` (abstract), 0x96 `hgg` (stored, never drawn), 0x97 `hrt` (browser buffer: blank), 0x9a `jk`
   (no Java sender). Then the text-delete gap (mask 0x800 only sets GroupID; texts stay) reproduced as in the original.
7. First check with the original GUI, then with `Source\override_ui` on the class path (no new requests; same 2D set).

### Chunk 2: audio + animation + everything else

1. **Java-gating responses first (all S/M, no renderer needed):** 0x1a4 `pd` area-load sensor -> `jna` AllLoaded (the level
   loader `lob` waits for it before ending loading), 0x179 `ela` -> `im`, 0x61 `amk` -> 0xc4 animation-set info (Java builds its
   set table from it), 0x78 `hes` -> 0xc3 frame names, 0x138 `byn` -> 0x139 `ll` (result + length in ms; a stub reading real
   WAV/OGG lengths keeps effect durations right before any mixer exists), 0x7b `bqd` / 0x6e1 `ktn` object queries, 0xa8 `fpt`
   interpolating timer (remote object smoothing; only needs the object registry and placement), 0x9f `kef` positional reports.
2. **Animation onto the existing `ActorTrackMixer`:** 0x66 `fn` (add set-by-index 0x20 and normalized-phase sync 0x800;
   set-by-name returns -5 as the original), 0x62 `hbg`, 0x64 `kxf`, 0x63 `bbr`, 0x65 `emv` (+ 0xc5 events), 0x165 `fam`,
   0x385 `lga`, 0x168 `hpn`; then object visuals 0x28f `lbw` (equipment sub-mesh swap), 0x7c `kwa`, 0x172 `bft`, 0x80 `hve`,
   shader overrides 0xa3 `iqj`, 0xa4 `inq`, 0xa7 `li`, 0xa5 `ot`.
3. **Relations / attachments:** 0x8f `hgf` (bone frame attach), 0x14c `fqy` / 0x90 `clc` / 0x3b2 `lcu` (object-object, mounts and
   boats), 0x13d `lln` (first-person objects on the camera), 0x8c `bxk` / 0x235 `kun` (camera relations), 0x128 `kyl` (listener
   follows camera), 0x137 `ixf` (sound follows object), 0x1f9 `lkx` (emitter on a bone). 0x8d / 0x8e: receipt only; 0x52f: ignored.
4. **Lights:** 0x5a `cyi` / 0x5c `bbg` (D3D9 fixed-function D3DLIGHT9 + SetLight/LightEnable; type 0 spot, 1 point,
   2 directional), then 0x5e `iny`, 0x169 `iob` (splatter palette), 0x2ae `hqu`.
5. **Audio backend** (behavioural substitute for FMOD Ex, e.g. XAudio2 + an Ogg decoder, documented as such): 0x126 `kge` /
   0x6b `ixq` listener and master volume, 0x68 `dcl` 3D and 0x69 `aec` play, 0x6c `ifu` Ogg music with fades, 0x135 `awh` delete;
   0x136 / 0x14f stubs; then the footstep controller 0x576 `iwt`, 0x56e `cg`, 0x571 `hdy`, 0x575 `aus`.
6. **Effects:** particles 0x84 `ces`, 0x85 `nf`, 0x129 `euu` (XL), 0x27b `izd`; tracer 0x127 `coi`; line meshes 0x79 `hnc`; render box
   0x233 `aqo` (XL); 3D text 0x634 `jck`; debug shapes 0x81 `ayr`.
7. **Physics-dependent queries** (after the physics agent provides a scene/collision query; until then answer empty hit lists):
   0x9e `fpk` line sweep (crosshair / third-person aim), 0x74 `dho`, 0x76 `dkg`, 0x77 `czo`, area-of-effect 0x67d `ick` / 0x67f
   `fzb`, missiles 0xaa `jdj` -> 0xdf `anr` and 0x13b `dc` -> 0x13a `ecr`, 0x534 `gxa`, 0x638 `dzf`, 0x583 `bym`, 0x455 `dsh`, 0x209
   `gxv` (camera water distance).
8. **Last:** server/AI sensors for standalone mode (0x33a-0x33e, 0x5ba, 0x39c, ...), system requests (receipt 0x2f1 stubs; 0x519
   OutputDebugString), terrain editor (worldbuilder only: log once), 0x1d4 `dks` eye controller, 0x24d `zh` hit reaction (XL),
   worldbuilder-only 0x12c `gwb`, 0x6ed `gph`.

## 4. To verify later

Cross-cutting (affect several groups):
- The native-layout rule (section 1) for every family not re-read by a handler; the per-family deviations (+4, +0xc, two
  relation layouts).
- Receipt class per family and the manager GUID slot that fills `ckF`; whether the rebuild's queue routing (root of the response
  class) delivers each typed response to the Java receive queue the original uses (render vs. responses queue).
- Request processing order inside a frame (manager list order in `0127c100`: system, object, camera, light, audio, particle,
  relation, sensor, environment, 2D, timer, containment, physics, animation, shader, terrain editor) and whether responses
  posted by one manager are visible to Java in the same tick.
- Which "no 1048 sender" classes really never arrive (only static Java search was done).
- SFColorRGBA wire order versus native r,g,b,a (2D, lights, particles).
- Every [I] item and every "To verify later" list in the four group files.

Per request (from the group specs; the full lists with context are at the end of each group file):
- [UI] 0x93 `ieg`: FontPitch overwritten before D3DXCreateFontA?
- [UI] 0x93 `ieg`: descriptor slot order
- [UI] 0x94 `aba`: NewGUID never read
- [UI] 0x96 `hgg`: no draw path for type 0x17
- [UI] 0x97 `hrt`: CallID registry 012ebd70
- [UI] 0x97 `hrt`: browser interface DAT_019a0d4c slots
- [UI] 0x98 `gsw`: matrix order scale+rotation
- [UI] 0x98 `gsw`: new-GUI scissor flag 0198ddb3
- [UI] 0x98 `gsw`: texture load sync/async
- [UI] 0x99 `eep`: dpi delete mask 0x800 only sets GroupID
- [UI] 0x99 `eep`: font metric parity with SFJNIUtils
- [UI] 0x62d `jog`: bitmap stride when width%8 != 0
- [UI] 0x62d `jog`: synchronous texture load
- [UI] 0x62d `jog`: ckF left 0
- [audio] 0x68 `dcl`: FMOD log/linear rolloff and cone law
- [audio] 0x68 `dcl`: sphere radius of 3D audio nodes
- [audio] 0x69 `aec`: game clock DAT_019a0d78+8 vs SFGameTime
- [audio] 0x6b `ixq`: consumers of MaxNumberOfSounds/MinDeltaPosChange
- [audio] 0x6c `ifu`: 014462d0 meaning
- [audio] 0x6c `ifu`: stream path resolution via file callbacks
- [audio] 0x126 `kge`: listener pose source (relation 0x128)
- [audio] 0x138 `byn`: ActionType 1 semantics
- [audio] 0x138 `byn`: lazy load path absent
- [visual] 0x61 `amk`: AnimationSetTypes values
- [visual] 0x63 `bbr`: distance timer tick
- [visual] 0x63 `bbr`: DistanceType enum
- [visual] 0x64 `kxf`: auto timer tick
- [visual] 0x65 `emv`: event processing order vs SF3DEngine
- [visual] 0x66 `fn`: 0x400 -5 quirk
- [visual] 0x78 `hes`: IncludeEmptyNames offset
- [visual] 0x165 `fam`: override combination with mix
- [visual] 0x1d4 `dks`: eye controller tick
- [visual] 0x1d4 `dks`: mode table
- [visual] 0x24d `zh`: 013ce710 per-bone data
- [visual] 0x385 `lga`: 0169bf8c default
- [visual] 0x56e `cg`: 012cf430 argument order
- [visual] 0x571 `hdy`: 012cf300 arguments
- [visual] 0x576 `iwt`: texgroup loader 01290630
- [visual] 0x576 `iwt`: Height use
- [visual] 0xa3 `iqj`: shader id map
- [visual] 0xa7 `li`: constant use in shaders
- [visual] 0x28f `lbw`: subsets vs ActorDispatch parts
- [visual] 0x84 `ces`: bit-to-field map
- [visual] 0x84 `ces`: simulation code
- [visual] 0x85 `nf`: simulation code
- [visual] 0x129 `euu`: SFQuadParticleSystem simulation/draw
- [visual] 0x27b `izd`: simulation code
- [visual] 0x8c `bxk`: bit 0x400 AxisBinding
- [visual] 0x8c `bxk`: camera +0x364 flag
- [visual] 0x8f `hgf`: offsets +0x74/+0x8c/+0xa0
- [visual] 0x8f `hgf`: 0135c230 frame lookup
- [visual] 0x90 `clc`: bit 0x200 path
- [visual] 0x90 `clc`: transform 013d9730
- [visual] 0x127 `coi`: TracerCreationType values
- [visual] 0x127 `coi`: blend state
- [visual] 0x128 `kyl`: bits 4/8
- [visual] 0x137 `ixf`: 012f6b00 velocity
- [visual] 0x13d `lln`: first-person draw order
- [visual] 0x1f9 `lkx`: ModifyDirection use
- [visual] 0x3b2 `lcu`: Collider field position
- [visual] 0x3b2 `lcu`: +0x70 GUID seed
- [visual] 0x79 `hnc`: bits 0x40/0x80
- [visual] 0x7b `bqd`: bdj vs Java bxe
- [visual] 0x7c `kwa`: vtbl+0xc4 subset
- [visual] 0x80 `hve`: mode bit order
- [visual] 0x233 `aqo`: 013dcf00 simulation
- [visual] 0x233 `aqo`: unknown bits
- [visual] 0x455 `dsh`: deferred response class
- [visual] 0x583 `bym`: algorithm
- [visual] 0x638 `dzf`: jpz fields
- [visual] 0x6f3 `jtp`: array meaning
- [visual] 0x5a `cyi`: shader light constants
- [visual] 0x5a `cyi`: LightType mapping
- [visual] 0x5e `iny`: render use
- [visual] 0x169 `iob`: projection render
- [visual] 0x2ae `hqu`: render path
- [other] 0x6f `kfx`: which camera offset is view vs inverse-view in the response array order (FUN_0125e010 targets)
- [other] 0x6f `kfx`: Rotation format (quaternion x,y,z,w)
- [other] 0x73 `lou`: ray reachability rule
- [other] 0x74 `dho`: FUN_012efac0 / 012efdc0 hit-location computation
- [other] 0x74 `dho`: scheme vtbl+0x54 semantics (t vs distance)
- [other] 0x74 `dho`: sphere mode distance formula
- [other] 0x74 `dho`: native +4 offset shift of the gcc family (verified only in this handler and czo)
- [other] 0x75 `gej`: what is reported
- [other] 0x76 `dkg`: ray origin offset/length, upward hits
- [other] 0x76 `dkg`: meaning of ett and WorldCoordinates=false
- [other] 0x77 `czo`: reachability ray count/pattern
- [other] 0x23a `ibq`: bit 1 vs 2
- [other] 0x30a `gmb`: bit meanings
- [other] 0x9c `eqr`: ky vs ees selection and fwA bit meaning (0130d0c0, 01275910, 012757b0)
- [other] 0x9d `iga`: whether any override_ui / 1048 path sends 516
- [other] 0x9e `fpk`: evaluation period (every frame vs every N ms) in the 012762xx caller
- [other] 0x9e `fpk`: distance = from line start (DfAim assumes camera)
- [other] 0x9e `fpk`: glQ 64 meaning
- [other] 0x9e `fpk`: LineSensorPlace values
- [other] 0x9f `kef`: camera/microphone GUID offset (+0x38) vs dzd
- [other] 0x9f `kef`: TimeDelta path 012f2120
- [other] 0x9f `kef`: rotation delta metric
- [other] 0xa1 `jgd`: report trigger rule in 013f63d0
- [other] 0x179 `ela`: which objects carry obj+0x68 (assemble flag?)
- [other] 0x179 `ela`: whether a level reload re-sends Loaded
- [other] 0x1a4 `pd`: counts: which objects are in the sphere tree (terrain? props? actors?) and what "loaded" means
- [other] 0x1a4 `pd`: never answering AllLoaded=true with 0/0 (Java ignores it) - a world with no objects would hang the load screen
- [other] 0x209 `gxv`: report rule (only on change / every run) in 012f27a0
- [other] 0x29f `cyx`: dcx producer
- [other] 0x33a `fkv`: wD/wE/wF/wG semantics
- [other] 0x33a `fkv`: leave hysteresis (native none?)
- [other] 0x33b `elo`: wD/wE/wF/wG semantics
- [other] 0x33b `elo`: leave hysteresis (native none?)
- [other] 0x33c `agc`: cxy vs kqf for sphere sensors on delete
- [other] 0x33d `geb`: hKE/hKF mask semantics
- [other] 0x33e `eij`: hKE/hKF mask semantics
- [other] 0x39c `jlc`: NewRotation use
- [other] 0x48f `fsi`: doy producer -> sensor link
- [other] 0x52c `fbi`: disassembly of the 0x52c branch
- [other] 0x67d `ick`: ray pattern and pass rule (0140bd80)
- [other] 0x67f `fzb`: ray pattern and pass rule (0140bd80)
- [other] 0x684 `jnp`: semantics of DOI
- [other] 0xa8 `fpt`: per-frame order vs 0x7a
- [other] 0xa8 `fpt`: frame delta source
- [other] 0xaa `jdj`: collision candidate sets
- [other] 0xaa `jdj`: HitLocation convention
- [other] 0xaa `jdj`: node GUID/owner/ResourceType fields
- [other] 0x13b `dc`: 012f0620 formula
- [other] 0x13b `dc`: gravity constant
- [other] 0x13b `dc`: expiry flag +0x7c
- [other] 0x2f5 `hzi`: 0x522 sender 01215030
- [other] 0x52b `hsf`: overlay reader
