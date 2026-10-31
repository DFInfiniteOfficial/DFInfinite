<!-- Assembled 2026-10-24 from read-only research (Claude, coordinator + six research forks). Nothing was built, run or launched. Index and implementation order: rebuild64\REQUEST_SPECS.md. -->

# Group 3: animation and actor-visual requests

Two parts: **3A** animation (3072), shader (3584), particle (2560); **3B** relations / attachments (768), object visuals (1024), lights (1536). Each part has its own "To verify later" list.

# 3A. Visual requests A: animation (3072), shader (3584), particle (2560) families

Written 2026-10-24 (fork VISUAL-A). Read-only research. Sources: unpatched `sfmiddleware_backup_pre_borderless.dll` (`mw`),
Ghidra `Source\native\sfmiddleware\functions`, Java `Source\java_1048debug`, `rebuild64\native`. Tags: **[D]** disassembly
re-read in this session, **[G]** Ghidra only, **[J]** Java, **[I]** inferred. Dispatch tables (request id -> handler) are
[D] for all three families (decoded from the dispatcher jump tables). Nothing here is implemented in rebuild64 yet;
`mw_engine.cpp` reports every id of these families as "no handler".

## Common model

**Native request header** (all families, [D] from the receipt functions): +0x08 RequestingObjectGUID (`ada`), +0x10
ConditionalReceipt (`jse`), +0x18 request GUID, +0x20 Receipt (`awP`), +0x22 u16 proxy id. The native struct is not the
proxy struct; the x64 port uses the generated `px::P<id>_<cls>` structs, the native offsets below only serve to read the
handlers.

**Native layout rule per family** (checked against handler reads):
- Animation `eoj` family and shader `cgd` family: +0x28 ObjectGUID (`bT`, header GUID), +0x30 SubsetID (`lh`), +0x34
  unused/unknown dword, own fields from +0x38. In practice native = skeleton "computed" offset **+4** until the next 8-byte
  aligned field absorbs the shift (e.g. `fn` mask +0x44, TrackNumber +0x70, TrackPosition +0x78; `emv` Track +0x6c; `iwt`
  ControllerGUID +0x38 unchanged) [D for fn/emv/hbg/kxf, G for the rest].
- Particle `lfg` family: +0x28 unknown 8 bytes, +0x30 AssignGUID (`V`), +0x38 particle-object GUID (`aYz`, header), own
  fields from +0x40. Native = skeleton computed offset **+0xc** (all 27 `euu` fields confirmed by the modify branch of
  0131d600) [G]. `lkp` (Java) is a 16-byte float RGBA/Vector4 inline, not a 4-byte pointer.

**Object lookup** (every handler, [D] for fn/hbg/emv/kxf): `0126f090(scene = mgr+0x1c, &req+0x28)` searches the active-object
map (scene+0x0c/+0x10 end) and then the second map (scene+0x38/+0x3c end, retired/all objects) -> node+0x10 = scene object;
scene object +0x08 = render object; `renderObject->vtbl[1]()` = type: **0x14 = SFAnimatedMeshObject**, 2 = static mesh,
0x1d = particle object. Animated object +0x118/+0x120 = animation local time (double, current/previous), +0x12c (300) =
animation container, container+0x60 = **SFAnimationController** (custom class, RTTI `.?AVSFAnimationController@@`; not
ID3DXAnimationController). Missing object -> -5; wrong type -> -1 (some handlers return -5, noted per request).

**Controller layout** (middleware copy; identical to the SF3DEngine copy that `rebuild64\native\actor_track_mixer.hpp`
already models) [D]: +0x40 global time (double), +0x48 previous time, +0x58 next event id, +0x64/+0x68 track vector (0x30
bytes per track), +0x70 MaxTracks, +0x78.. event multimaps (+0x7c/+0x88/+0x94 heads), +0xac/+0xb0 animation set vector,
+0xb8 epsilon float, +0x128 override set, +0x130 override time, +0x138 override enabled. Track: +0x00 set*, +0x04 speed,
+0x08 weight, +0x10 position (double), +0x18 enabled, +0x1c playback (0 Forward, 1 Backward, 2 PingPong), +0x24 priority
(0 low, 1 high). Animation set: +0x10 duration (double), name string at +0x2c.

**Receipts** (same rule in all three: Receipt -> always; ConditionalReceipt -> only when result != 0; result 0 ok):
- Animation `01322530` -> response **0xc2** `gku` (EngineGUID = mgr+0x28, set by create handlers; RequestGUID; Result).
- Shader `013202a0` -> response **0xd8** `cuz`. Particle `0131c320` -> response **0xd9** `cx`.
- Info requests (amk/hes/hpn/emv/ioa) build their own typed response and do **not** call the receipt function [D].
- Typed animation responses the Java `igg` (SFAnimatedMeshObjectClient) consumes: 5121 `hui` (proxy 0xc4), 5122 `jey`
  (0xc3), 5123 `fl` (0xc5), 5124 `cpq` (0x167) [J igg.java:1529].

**Rebuild64 mapping in general:** animation requests -> `ActorDispatch` (`native/actor_dispatch.hpp`, one handle per actor,
parts = subsets) + `ActorTrackMixer` (`native/actor_track_mixer.hpp`, track semantics already recovered from SF3DEngine
10177330 / 101787c0) driven from `mw_engine.cpp`; the Java client then replaces the stand-in `ActorAnimationStateMachine`
(`actor_animation_state.hpp`, a port of the Java state logic used by the fixtures). Shader requests -> per-object runtime
material/texture/shader overrides in front of `material_resolution.hpp` (`authoredSubsetShader`, `authoredTextureOverride`
say "runtime overrides are separate") and `ActorWorldRenderer`/`RegionRenderer`. Particles -> a new particle module
(none exists; the environment driver's rain/snow notes "particle requests not recovered").

---

## A. Animation family 3072 (SFAnimationRequestManager, dispatcher 01322630, receipt 01322530)

### 0x60 (96) `eoj` SFAnimationRequest base (Java id 3072)
- Status: unhandled (abstract). Dispatch: none (falls to "Unknown Animation Request: ", no receipt) [D].
- Fields: header bT ObjectGUID (+0x28); `lh` SubsetID I (+0x30).
- Maps to: base struct only. Confidence D. Difficulty S.

### 0x61 (97) `amk` AnimationSetInfoRequest (Java 3074)
- Status: unhandled. Dispatch: 01322630 -> **01322ec0** [D]; no receipt; always sends typed response **0xc4 `hui`**
  (Java 5121, SFAnimationSetInfoResponse).
- Sender: `igg.bEf()` once at object init (bT = ada = object GUID, jse=true) [J]. **Java needs this response**: `igg.a(hui)`
  builds its set table `iPp` (index, name, duration, type) and asserts every distance-timer set exists.
- Fields: bT, SubsetID (+0x30, unused by the handler).
- Handler: 1. alloc 0x58-byte response 0xc4, copy ada/request GUID, NumberOfAnimationSets = 0. 2. object lookup; missing or
  type != 0x14 -> Result -5, send, return -5. 3. Result 0; NumberOfAnimationSets = (ctrl+0xb0 - ctrl+0xac)/4; fill
  AnimationSetNames (0135c420), AnimationSetTypes (0135c4a0), DurationVector (0135c550: set+0x10 durations); send.
- Response 0xc4 `hui`: iAc AnimationSetNames String[], iAd AnimationSetTypes int[], iAb DurationVector double[], ckF
  EngineGUID, iAa NumberOfAnimationSets, pt RequestGUID, cW Result.
- Maps to: ActorClipLibrary of the actor (`actor_track_mixer.hpp`: clips in container order, names, `duration`). Set "type"
  values unknown (see verify).
- Confidence G (dispatch D). Difficulty S (M for the type field).

### 0x62 (98) `hbg` AnimationControlSetupRequest (Java 3077)
- Status: unhandled. Dispatch -> **01323120**, receipt 01322530 [D].
- Sender: `igg.bEd()`: mask `hRr`=2, GlobalTime = CurrentTime.TotalTime, MaxEvents/MaxTracks 0 [J].
- Fields: | 0 | hRt | AnimationControlSetupRequestType | I | mask | +0x38 | 1 = setup MaxEvents/MaxTracks, 2 = set time |
  | hRs | GlobalTime | D | 2 | +0x40 | seconds, Java game time | | aGN | MaxEvents | I | 1 | +0x48 | | | aGM | MaxTracks | I | 1 | +0x4c | |
- Handler [D]: lookup (missing -> -5, type != 0x14 -> -1). If mask & 2: obj+0x118 = obj+0x120 = GlobalTime; if a controller
  exists: ctrl+0x40 = 0, then `013ce1a0(GlobalTime)` = AdvanceTime (prev = time, time += GlobalTime, process due events
  013cd5d0/013cd850, advance enabled tracks). **Bit 1 is not tested at all** (MaxEvents/MaxTracks ignored; MaxTracks stays
  the controller default). Result 0.
- Maps to: `ActorTrackMixer::setTime` + `advanceTo` (controller clock synchronised to the Java absolute clock, so events
  keyed with GlobalStartTime line up). Confidence D. Difficulty S.

### 0x63 (99) `bbr` AnimationDistanceTimerRequest (Java 3079)
- Status: unhandled. Dispatch -> **01323870**, receipt 01322530 [D]; create sets mgr+0x28 = timer GUID (receipt EngineGUID).
- Sender: `acx` SFAnimationDistanceTimerManager [J]: create mask 1 (all fields, TimerGUID from `DT()`, bT = animated object),
  switch set 312 = 0x138 (8 Active|0x10 Type|0x20 DeltaTimePrUnit|0x100 SetName), deactivate 8, remove 4. `igg.nu()` turns the
  object's **auto timer off while a distance timer is active** (mutual exclusion done in Java).
- Fields (native [G]): mask bvS +0x38 (1 create, 2 ?, 4 remove, 8 Active, 0x10 AnimationDistanceType, 0x20 DeltaTimePrUnit,
  0x40 Track, 0x100 SetName); V AssignGUID +0x3c; jv TrackEnable +0x3d; bvU UseSetName +0x3e; Active +0x3f;
  bvT AnimationDistanceType I +0x40; bvV DeltaTimePrUnit D +0x48 (animation seconds per metre); SetName string +0x50;
  dt TimerGUID +0x70; bvW Track I +0x78.
- Handler [G]: bit 4: find timer in mgr+0x14 map (012e3b30) by TimerGUID (-5 if absent); unhook from object
  (0134c780/0134c7c0, 0125ff70), release GUID, delete (01278cb0). Else lookup object (-5 / -1 type). Bit 1: create
  SFAnimationDistanceTimer (01279360): GUID = AssignGUID ? new : TimerGUID; requesting ada; object GUID; Active; DeltaTimePrUnit;
  DistanceType; start position = object position (obj+0xc transform +0x14..0x1c, integer 16.16 copy); TrackEnable, Track,
  UseSetName, SetName; if TrackEnable && !UseSetName -> enable on track (0134c7c0(1)) else if UseSetName -> by set name
  (0134c750); append to object timer list (obj+0x38, 0125ff20); receipt GUID. Bit 2 without 1/4: nothing (result 0).
  Otherwise modify the existing timer (012603e0 lookup): 8 Active (re-hook), 0x20 DeltaTimePrUnit, 0x10 Type, 0x40 Track,
  0x100 SetName (rehook by name).
- Behaviour to implement: each frame, distance moved by the object (type 0/1 = 3D vs horizontal [I]) * DeltaTimePrUnit
  advances the animation time of the bound track/set instead of the wall clock (walk/run cycles locked to ground speed).
- Maps to: new `ActorDistanceTimer` next to `ActorDispatch`, fed by placements from `ActorObjectRequests` (0x7a).
- Confidence G (dispatch D). Difficulty M (the per-frame tick 0134c7xx is not recovered).

### 0x64 (100) `kxf` AnimationTimerRequest (Java 3073)
- Status: unhandled. Dispatch -> **01322ae0**, receipt 01322530 [D].
- Senders `igg`: create 16 (AutoUpdateTimerGUID = `DT()`, Active true, Time = now), toggle 64 (Active), remove 128 (cleanUp) [J].
- Fields (native [D]): kOR mask +0x38 (1 add Time, 4 set Time, 0x10 create auto timer, 0x40 set active, 0x80 remove); V
  AssignGUID +0x3c; hT Time D +0x40; Active +0x48; kOS AutoUpdateTimerGUID +0x50.
- Handler [D]: 0x80: find auto timer in scene map (+0x8c) by AutoUpdateTimerGUID (-5 if absent), release GUID, remove
  (0126aad0), result = min(r,0). Else lookup object (-5/-1). 1: obj+0x118 += Time. 4: obj+0x118 = Time. 0x10: new
  SFAnimationAutoTimer (0x30 bytes): GUID = AssignGUID ? new : +0x50, requesting ada, active (vtbl+0x18), target = bT;
  mgr+0x28 = timer GUID; register (0126a950). 0x40: set active (0126aa20(+0x50, Active)).
- Behaviour: an active auto timer advances the animated object's local time by the frame time every tick.
- Maps to: the existing "clips advance with the frame time" path of `ActorWorldRenderer`/`ActorDispatch` becomes gated by
  this timer (active flag per actor). Confidence D. Difficulty S.

### 0x65 (101) `emv` AnimationTrackEventRequest (Java 3078)
- Status: unhandled. Dispatch -> **01323520** [D]; no receipt call; always sends typed **0xc5 `fl`** (Java 5123: EventID, Result).
- Senders `igg`: blend `sendTrackBlendRequest` mask 128 (fsC) with TransitionType, Duration, GlobalStartTime = now + delay,
  NewWeight, Track 0; `removeActiveEvents` mask 32 (fsA) [J]. `igg.a(fl)` stores the returned EventID until the blend ends.
- Fields (native [D]): fsG mask +0x38; fsF TransitionType +0x3c (0 linear, 1 ease-in/out 3t^2-2t^3); Duration D +0x40;
  iW EventID +0x48; XB GlobalStartTime D +0x50; fsI LocalTime D +0x58; fsH NewEnable +0x60; fsJ NewSpeed F +0x64;
  fsK NewWeight F +0x68; bvW Track +0x6c.
- Handler [D]: response 0xc5 prepared; lookup (-5 / -1 -> Result, send). Bits, each returning the new event id:
  1 KeyTrackEnable(Track, NewEnable, GlobalStart) (event type 3); 2 KeyTrackPosition(Track, LocalTime, GlobalStart) (type 2);
  4 KeyTrackSpeed(Track, NewSpeed, GlobalStart, Duration) (type 0); 8 KeyTrackWeight(Track, NewWeight, GlobalStart, Duration)
  (type 1); 0x80 KeyPriorityBlend(TransitionType, NewWeight, GlobalStart, Duration) (type 4; id 0 -> Result -1);
  0x10 UnkeyEvent(EventID) (-5 if unknown; logs "Failed in Removeevent"); 0x20 and 0x40 both clear **all** event maps
  (013ce3e0). Response EventID = last keyed id, Result 0. Event ids come from ctrl+0x58 (incrementing).
- Maps to: `ActorTrackMixer::apply(ActorPriorityBlendEvent)` exists for 0x80 only; add track-keyed events (types 0-3),
  event ids, unkey, clear-all. Confidence D. Difficulty M.

### 0x66 (102) `fn` AnimationTrackRequest (Java 3076)
- Status: unhandled. Dispatch -> **013231e0**, receipt 01322530 [D].
- Sender: `igg.b(fyc,int)` per track (mask from the animation data, SetName lowercased, Track2 = relative track) [J].
- Fields (native [D]): jt AnimationSetNumber +0x38; js PlaybackType +0x3c (0 Forward, 1 BackWard, 2 PingPong, Java `jp`);
  jr PriorityType +0x40 (Java 1 low, 2 high); jq mask +0x44; ju Multiplier F +0x48; SetName string +0x4c; jA Track2 +0x68;
  jv TrackEnable +0x6c; jw TrackNumber +0x70; jx TrackPosition D +0x78; jy TrackSpeed F +0x80; jz TrackWeight F +0x84.
- Handler [D], in this order; any track index >= ctrl+0x70 (MaxTracks) -> -1: 0x20 set = sets[AnimationSetNumber] (-1 if out of
  range; position clamped to duration - epsilon); 0x400 set by SetName (013ce5a0 exact name match) then **result is
  forced to -5 even on success** (later bits overwrite it); 1 priority (1 -> 0, 2 -> 1, other -> 1 + log "Unknown
  trackpriority.Defaulting to high"); 2 speed = TrackSpeed; 4 weight = TrackWeight; 8 position = TrackPosition (0 if past
  duration); 0x10 enable; 0x80 speed(Track) = speed(Track2) * Multiplier; 0x100 position(Track) = Multiplier * position(Track2);
  0x800 position(Track) = position(Track2)/duration(Track2 set) * Multiplier * duration(Track set) (clamped; -1 if either set
  null); 0x200 playback = PlaybackType. **0x40 is not handled** by the middleware.
- Maps to: `ActorTrackMixer::apply(ActorTrackRequest)` (already recovered from SF3DEngine); fix to the middleware variant:
  implement 0x20 and 0x800, keep 0x40 a no-op, reproduce the 0x400 -5 quirk (visible only through ConditionalReceipt).
- Confidence D. Difficulty S (mostly done).

### 0x78 (120) `hes` AnimationFrameInfoRequest (Java 3075)
- Status: unhandled. Dispatch -> **01322cf0** [D]; no receipt; typed **0xc3 `jey`** (Java 5122: EngineGUID, FrameNames
  String[], RequestGUID, Result).
- Sender `igg.lY(bool)` (IncludeEmptyNames) [J]. Fields: hWg IncludeEmptyNames +0x38 [I], SubsetID.
- Handler [G]: lookup; missing or not 0x14 -> Result -5; else 0135c290 collects the skeleton frame (bone) names into FrameNames.
- Maps to: actor reference bones (`actor_reference_pose.hpp`, `StaticMesh::bones` names). Confidence G. Difficulty S.

### 0x165 (357) `fam` AnimationSetOverrideRequest (Java 3081)
- Status: unhandled. Dispatch -> **01323ba0**, receipt 01322530 [D].
- Senders `igg`: on 9 (set name + normalized pos 0.5), off 2, normalized position 8 (`bn(d*0.99)`), enable 16 / disable 32
  (`lW`, awP/jse false) [J].
- Fields: fTK mask +0x38; coQ AnimationSetName string +0x3c; fTL Position D +0x58.
- Handler [G]: lookup (-5 missing or wrong type). 1: ctrl+0x128 = set by name (-1 if none), ctrl+0x130 = 0. 4: override time =
  clamp(Position, 0, duration) (-1 if no override set). 8: override time = clamp01(Position) * duration (>= duration ->
  duration - 0.001). 2: clear the override set if its name equals AnimationSetName (-1 otherwise). 0x10 enable (ctrl+0x138=1),
  0x20 disable.
- Meaning: a full-body pose override sampled at a fixed time (e.g. aiming/hold poses) on top of the track mix.
- Maps to: new override slot in `ActorTrackMixer` (sampling one clip at a fixed time; how it combines with the mix must be read
  in the controller update, see verify). Confidence G. Difficulty M.

### 0x168 (360) `hpn` AnimationSetFrameInfoRequest (Java 3082)
- Status: unhandled. Dispatch -> **01323cd0** [D]; no receipt; typed **0x167 `cpq`** (Java 5124: SetName, FrameNames,
  EngineGUID, RequestGUID, Result).
- Sender `igg.nt(name)` only when `hip.iep` (debug) for every set from the SetInfo response [J].
- Handler [G]: response with SetName copied; lookup missing/not 0x14 -> -5; set by name (013ce5a0) missing -> Result -5
  and FrameNames ["ERROR"]; else set vtbl+0x14 fills the names of the frames the set animates.
- Maps to: `AnimationClip` bone-track names. Confidence G. Difficulty S. Low priority (debug only).

### 0x1d4 (468) `dks` AnimationEyeControllerRequest (Java 3083)
- Status: unhandled. Dispatch -> **01323f10**, receipt 01322530 [D].
- Sender `bnk` SFAnimationEyeController [J]: create 17 (1|0x10, IsRelation true, bT = new controller GUID, ada = owner, eye
  GUIDs + eye relation GUIDs), delete 2, mode 512 (ActiveMode 0..3), trigger 1024.
- Fields (native [G]): etT mask +0x38; etV ActiveMode +0x3c; etU IsRelation +0x40; el LeftEyeGUID +0x48; em
  LeftEyeRelationGUID +0x50; eo RightEyeGUID +0x58; ep RightEyeRelationGUID +0x60.
- Handler [G]: 1 create controller (01261ee0): eye object GUIDs, IsRelation; if IsRelation, look up both relation objects and copy
  their rotations (+0x70..+0x7c quaternions) as rest rotations, else identity; register in scene controller map (0126bd70).
  Other bits: find controller in scene map +0x1e4 by bT (-5 + log "Could not find this controller"); 2 delete (release GUID,
  0126bdc0); 4 enable, 8 disable, 0x10 IsRelation, 0x20 LeftEyeRelation, 0x40 RightEyeRelation, 0x80 LeftEye, 0x100 RightEye,
  0x200 ActiveMode, 0x400 force state 3 with timer -FLT_MAX if the mode's entry (+0x88 + mode*0x54) > 0 (immediate blink [I]).
- Behaviour: eyes are separate attached objects (relation family 768) rotated by a look/blink controller with 4 modes.
- Maps to: new eye controller over the attachment (relation) system; depends on relation requests (other fork).
- Confidence G. Difficulty L (controller tick/eye data 0x54-byte mode entries unrecovered).

### 0x24d (589) `zh` AnimationDynamicHitRequest (Java 3084)
- Status: unhandled. Dispatch -> **01324320**, receipt 01322530 [D].
- Sender `akf` SFSpecialEffectDynamicHitManager [J]: Active true, mask 3, HitDirection = attacker->target direction with a
  random yaw within +-90 degrees, normalised; HitScale 1.0; ConditionalReceipt false.
- Fields (native [G]): Active +0x38; Zp mask +0x3c (1 enable flag, 2 apply hit); Zq HitDirection +0x40; Zr HitScale +0x4c.
- Handler [G]: lookup (-5 "Could not find the COOB"); render object null / not 0x14 / no container / no controller -> -1 with
  log. 1: if ctrl+0x38 (pointer to the object's dynamic-hit enable byte) set it = Active. 2: direction into object space
  (inverse of object rotation, 0125e0b0), scale clamped to [0,1], `013ce710(ctrl, dir, scale)` starts a procedural hit
  reaction (per-bone data 0x98 bytes; only if enabled and no reaction is running).
- Maps to: new procedural bone offset stage after `ActorTrackMixer` sampling. Confidence G. Difficulty XL (013ce710 and its
  per-bone data are unrecovered; cosmetic, can be deferred).

### 0x385 (901) `lga` AnimationGlobalAttributesRequest (Java 3085)
- Status: unhandled. Dispatch: **inline in 01322630** [D]: if (mask +0x38 & 1) the **global** float 0169bf8c =
  ExternallyAnimatedBonesInfluence (+0x3c); receipt(0).
- Sender: `gpu` SFChatProxyRenderingEngine command 75 (admin/debug) [J].
- Maps to: a global weight for externally animated bones (dynamic hit / physics bones) in the pose stage. Default value of
  0169bf8c to read. Confidence D. Difficulty S.

### 0x56e (1390) `cg` AnimationAudioController "sets" request (Java 3086)
- Status: unhandled. Dispatch -> **01324540**, receipt 01322530 [D].
- Sender `dmi` (animation footstep audio, data `bhx` XML: StateGroup Left/Right/Left2/Right2/Probability/Type, Set names) [J];
  bT = audio controller GUID (`dmi.ewa`), sets = animation set names, Probability 100 unless random mode.
- Fields (native [G]): left +0x38, left2 +0x3c, probability +0x40, right +0x44, right2 +0x48, sets String[] +0x4c, type +0x5c.
- Handler [G]: controller map lookup (scene+0x1e4) by bT; missing -> log "AAC: Could not find the controller", -1; type
  != 4 -> "AAC: Wrong type of controller", -1; else 012cf430(ctrl, ...) registers a foot-contact rule: when one of `sets`
  plays, at normalized phases left/left2/right/right2 a sound of group `type` is triggered with `probability` %.
- Maps to: new AnimationAudioController (type 4) feeding the audio module (audio fork). Confidence G. Difficulty M.

### 0x571 (1393) `hdy` AnimationAudioController material sounds (Java 3087)
- Status: unhandled. Dispatch -> **013247a0**, receipt 01322530 [D].
- Sender `dmi.arn()` after all SFSpecialEffectAudio3DAtom resources assembled: material (texgroup material name), sounds =
  GUIDs of those 3D audio atoms, type [J].
- Fields: hVt material string +0x38; hVs sounds SFGUID[] +0x54; type +0x64 [G].
- Handler [G]: same controller lookup/type check; 012cf300(ctrl, sounds, &material, type, scene) maps (material, type) ->
  audio objects. Maps to: AAC + audio objects. Confidence G. Difficulty M.

### 0x575 (1397) `aus` AnimationAudioController remove (Java 3088)
- Dispatch -> **01324c70**, receipt [D]. Handler [G]: if the audio texgroup manager (mgr+0x34) exists and the controller is type
  4, release its texgroup (01290fa0(ctrl[0x1c])); remove controller (0126bdc0); result 0 always. Confidence G. Difficulty S.

### 0x576 (1398) `iwt` AnimationAudioController create (Java 3089)
- Dispatch -> **013249e0**, receipt [D]. Sender `dmi.c(guid,height)`: bT = animated object, wp = controller GUID, Height,
  TexgroupXML "texgroups/tg_config.xml" [J].
- Fields: wp ControllerGUID +0x38; bqB Height F +0x40; jkH TexgroupXML string +0x44 [G].
- Handler [G]: lookup animated object (missing -> "AAC: Could not find the animationobject", not 0x14 -> "...NOT an
  animatedobject", -1); create controller (01261e60, type 4), ctrl+0x60 = object GUID, +0x6c = Height (foot height for ground
  material probing [I]), +0x70 = texgroup config loaded by 01290630 (terrain texture group -> footstep material); register
  (0126bd70).
- Maps to: AAC needs terrain material lookup (`terrain_materials.hpp`) + audio. Confidence G. Difficulty M.

---

## B. Shader family 3584 (SFShaderRequestManager, dispatcher 013203b0, receipt 013202a0 -> 0xd8 `cuz`)

Object "subsets": render object vtbl+0x98 = "has subset objects" (multi-part actors). With subsets, the per-subset vtbl
variants take SubsetID (+0x30); without, the global ones are used. Shader cache 01225280(name,1); shader manager
(mgr+0x24)+0xa0 by id; texture load 0124ed80(name,1) (same DDS path as `material_resolution.hpp` ddsTextureRequest).

### 0xa2 (162) `cgd` SFShaderRequest base
- Abstract; no dispatcher case ("Unknown Shader Request") [D]. Fields: bT +0x28, lh SubsetID +0x30 (the skeleton's
  "Receipt" name for `lh` is a reflection-match error). Confidence D. Difficulty S.

### 0xa3 (163) `iqj` ModifyShaderRequest (Java 3585)
- Dispatch -> **013205b0**, receipt [D]. Senders `izh` (SFWorldMeshObject, from server message `ahp`), `bdf` [J].
- Fields (native [G]): axF EnableGlobalShader +0x38; dh MaterialID +0x3c; axC mask +0x40 (1 global by name, 2 material by
  name, 4 global by id, 8 material by id, 0x10 enable global); axD ShaderID +0x44; Hj ShaderName string +0x48.
- Handler [G]: lookup (-5). Resolve shader: bits 1|2 by name (fail -1), bits 4|8 by id from the shader manager map (refcount++;
  fail "Could not get new RenderShader!", -1). 1|4: replace the global shader (per subset when the object has subsets),
  releasing the old one. 2|8: MaterialID must be < material count (-1), replace that material's shader. 0x10: enable/disable
  the global shader (vtbl+0x48/+0x4c). Result 0.
- Maps to: runtime shader override table consulted before `authoredSubsetShader`. Confidence G. Difficulty M.

### 0xa4 (164) `inq` ModifyShaderTextureRequest (Java 3588)
- Dispatch -> **01320e70**, receipt [D]. Senders `izh.c()` (mask 2: IDKey + new name) and `izh.h()` (mask 1: old -> new name),
  `bdf` [J].
- Fields (native [G]): iXv mask +0x38; iXx NewTextureName string +0x3c; iXw IDKey +0x58; iXy OldTextureName string +0x5c.
- Handler [G]: lookup (-5). 1: scan the object's (or subset's) textures, case-insensitive match on OldTextureName, replace by
  NewTextureName. 2: texture slot IDKey (-1 if none); load NewTextureName (log "Could not find Newtexture") and replace.
- Maps to: `authoredTextureOverride` runtime layer (texture swap, e.g. banners, clan shields). Confidence G. Difficulty M.

### 0xa5 (165) `ot` ModifyShadowShaderRequest (Java 3587)
- Dispatch -> **01320ce0**, receipt [D]. Fields: Kb mask +0x38 (1), Kc ShadowCastingOnOff +0x3c.
- Handler [G]: lookup (-5 + log); if bit 1: render object +0x84 = ShadowCastingOnOff. No Java sender found (izh handles
  server message `azu` via `mA()`). Maps to: per-object shadow-caster flag. Confidence G. Difficulty S.

### 0xa6 (166) `ioa` ShaderInfoRequest (Java 3586)
- Dispatch -> **01320850** [D]; **no receipt**; typed response **0xd7 `mae`** (HasGlobalShader, NumberOfSubsets,
  ShaderNames, ShaderIDs, TextureNames, ErrorString, Result).
- Sender `izh.bMw()` mask 7 [J]. Fields: aem mask +0x38 (1 NumberOfSubsets, 2 ShaderNames, 4 ShaderIDs, 8 TextureNames);
  aen TextureNumber +0x3c (texture stage queried for mask 8).
- Handler [G]: lookup; response HasGlobalShader = vtbl+0x54; per bit, per subset/material: count, shader names, ids, texture
  names at stage TextureNumber. Maps to: `ObjectRenderBinding` materials. Confidence G. Difficulty S.

### 0xa7 (167) `li` ModifyShaderMaterialRequest (Java 3589)
- Dispatch -> **01321350**, receipt [D]. Senders: `izh` (global/subset material colours), `yg` first-person hands, `kvu`,
  `lcm`, `fey`, `bkm` [J] (frequent: fades/tints).
- Fields (native [G]): rO mask +0x38; rP SubsetMaterialID +0x3c; rQ Ambient RGBA +0x40; rR Diffuse RGBA +0x50; Power F +0x60.
- Handler [G]: lookup (-5). Global: 1 Diffuse -> obj+0x3c..0x48, 4 Ambient -> obj+0x2c..0x38, 2 Power -> obj+0x5c.
  Per material (subset SubsetID, material SubsetMaterialID; vtbl+0xb8/+0xbc; missing -> "Could not get Material!", -1):
  0x20 Ambient -> mat+0, 8 Diffuse -> mat+0x10, 0x10 Power -> mat+0x30.
- Maps to: per-object/per-material colour constants into the existing effect parameters (`legacy_effect.hpp`); needs the
  shader-side use of these constants. Confidence G. Difficulty M.

### 0x12c (300) `gwb` ModifyMeshMaterialRequest (Java 3590)
- Dispatch -> **013215c0**, receipt [D]. Sender `bkm`/`ecl` **worldbuilder** texture painting (mask 1 at cursor) and save
  (mask 2) [J].
- Fields: hKv MaterialModifyType +0x38; hKu mask +0x3c; erQ ScreenX +0x40; erR ScreenY +0x44; hKw SaveMeshName +0x48;
  TextureName +0x64 [G].
- Handler [G]: object must be a static mesh (type 2, else "NOT A MESH OBJECT!" -1). 1: needs the active camera (scene+0x19c,
  else -1); ray from screen coords; pick triangle (013597e0); if MaterialModifyType 0 assign TextureName to the hit (01359360).
  2: save the edited mesh (01359700). Editor only; not needed for the client. Confidence G. Difficulty L (skip).

### 0x28f (655) `lbw` ShaderAnimationSubsetMeshChangeRequest (Java 3591)
- Dispatch -> **01321910**, receipt [D]. Senders `izh.G(subset, mesh)` (mask 1, Inherit true) and `igg` (equipment) [J].
- Fields (native [G]): hhU InheritAnimationOptionsFromExisting +0x38; hhT NewMeshName string +0x3c; kUo mask +0x58.
- Handler [G]: object must be animated (0x14; "Not an animated object" -1); render object vtbl+0x98 decides. 1 (needs subsets,
  else "does NOT have subsetobjects" -1): SubsetID < subset count (-1), replace subset mesh by NewMeshName through the mesh
  manager (01346710; failure "Could not replace Mesh"). 2 (needs no subsets): replace the whole mesh, re-resolve every
  track's set by name (0135c230) and rebuild the controller (013cfe90).
- **Important for the client**: armour/weapon/body-part visuals. Maps to: `ActorDispatch` parts (replace part N's mesh,
  bones must match `checkParts`). Confidence G. Difficulty M.

### 0x6ed (1773) `gph` reload-shaders request (Java 3592)
- Dispatch -> **01321fc0**, receipt [D]. Sender `agp` minimap generator (worldbuilder) [J]. Handler [G]: for every static
  mesh object re-resolves its global/material shaders by name (01321e40). Editor tool; no-op acceptable. Confidence G.
  Difficulty S.

---

## C. Particle family 2560 (SFParticleRequestManager, dispatcher 0131c450, receipt 0131c320 -> 0xd9 `cx`)

All four create the same object stack [G]: SFRenderObject 0x100 (0122cc00), render holder 0x80, system render object
0x124/0x118 (01340e30), scene object 0x30; GUID = AssignGUID ? new : `aYz`; registered with 012695c0(obj,1); mgr+0x28 =
GUID for the receipt. Textures through the particle texture manager (mgr+0x30). Parameter values come from Java
special-effect XML (`data\dev\dfdata\xml-files\common\specialeffect\*.xml`, e.g. SFColorTurbulencePercent,
SFStartLifeTime) read by the atoms; the native side only simulates and draws. **No particle code exists in rebuild64.**

### 0x83 (131) `lfg` SFParticleRequest base
- Abstract; no case [D]. Fields: V AssignGUID +0x30, aYz particle-object GUID (header) +0x38. Confidence D. Difficulty S.

### 0x84 (132) `ces` StandardParticleSystemRequest (Java 2561)
- Dispatch -> **0131c600**, receipt [D]. Sender `bjs` SFWorldParticleSystemObject (world-placed emitters) [J].
- Fields (native = computed + 0xc [I]): AlphaOnlyBlend, AngleStart1/2, ConstantSize, EmitColor RGBA, FadeColor RGBA, FadeTime,
  Gravity V3, MaxNumberOfParticlesInAction, MaxSize, MinSize, NumberOfEmittingParticles, PointSize, Position V3, ScaleA/B/C,
  dBv mask (StandardParticleSystemRequestType), StartVelocity V3, TextureName. No present_if: every field is always on the wire.
- Handler [G]: 1 create (point-sprite style standard system, 0134a390). Else lookup (missing -> "Could not find this object",
  -5; type must be 0x1d). 2: stop (0134aaa0) and **retire** the object (0126a640, not delete) and release the GUID
  ("Unable to retire the particlesystem" on failure). 8: restart/emit (0134a680); bits 0x10..0x200000 update individual
  parameters (bit-to-field order to read in 0131c600 lines 267-338).
- Maps to: new particle module. Confidence G. Difficulty L.

### 0x85 (133) `nf` Tri1ParticleSystemRequest (Java 2562)
- Dispatch -> **0131ce90**, receipt [D]. Sender `arf` SFWorldTri1ParticleSystemObject [J].
- Fields: StartColor/EndColor (`lkp`, 16 bytes), Start/End_rotation, Start/End_scale, Gravity_acceleration/heading/pitch/
  scale, Launch_accel/speed, Lifetime, Magnet_distance/start_effect/end_effect/heading/pitch/strength, NumParticles,
  Origin V3, Position V3, TextureName, Wind_heading/pitch/scale/start_effect/end_effect; Gt mask at native +0xdc (computed
  0xb8 + 0x24 because of the two inline 16-byte colours) [G].
- Handler [G]: 1 create (system 0134a390 with texture from +0xc0); else lookup; 2 stop/remove (0134a430); otherwise 28 mask
  bits (0x4..0x10000000) each copy one parameter into the system. Catalog defect: `NumParticles` binding lost in
  proxy_table.csv (report catalog_defects) - generated struct is complete. Confidence G. Difficulty L.

### 0x129 (297) `euu` QuadParticleSystemRequest (SFParticleSystemMessage, Java 2563)
- Dispatch -> **0131d600**, receipt [D]. Sender SFSpecialEffectParticleAtom (spell/impact effects; most used) [J].
- Fields (native, all [G]-confirmed): fCk mask +0x40; AnimationFrequency +0x44 (0x800000); ColorTurbulencePercent +0x48
  (0x200000); EndColor RGBA +0x4c (0x40000); EndRotation +0x5c (0x10000); EndScale +0x60 (0x4000); GravityInfluence +0x64
  (0x400); MotionBlurMultiplier +0x68 (0x2000000); NumParticles +0x6c (0x400000); NumTextures +0x70 (0x1000);
  ParticleAcceleration +0x74 (0x20); ParticleLifeTime +0x78 (8); ParticleOffsetScale +0x7c (0x10); ParticlePosition V3 +0x80
  (4); ParticleStartDirection V3 +0x8c (0x80); ParticleStartSpeed +0x98 (0x40); PullAcceleration +0x9c (0x200); PullPoint V3
  +0xa0 (0x100); RotationTurbulencePercent +0xac (0x100000); ScaleTurbulencePercent +0xb0 (0x80000); ScaleY +0xb4 (create);
  StartColor RGBA +0xb8 (0x20000); StartRotation +0xc8 (0x8000); StartScale +0xcc (0x2000); TextureName +0xd0 (create);
  UseHDRParticles +0xec (0x1000000); WindInfluence +0xf0 (0x800).
- Handler [G]: 1 create: texture via particle manager (0134c220), copy all parameters, build the object stack, register.
  2 delete (0126a580; failure logs "FAILED in deleting the particleobject!"), release GUID. Otherwise lookup ("Could not find
  the (particle)complex", "NOT a particleobject", "particleobject does not contain quadparticlesystem" -> error); 4 moves the
  object (placement 012e5520 with ParticlePosition); every other bit copies its field.
- Maps to: new quad (camera-facing, texture-animated) particle system + world placement. Confidence G. Difficulty XL
  (simulation/draw of SFQuadParticleSystem unrecovered).

### 0x27b (635) `izd` ExplosionParticleSystemRequest (Java 2564)
- Dispatch -> **0131df90**, receipt [D]. Sender SFSpecialEffectExplosionParticleAtom [J].
- Fields (bits from present_if, confirmed by the modify branch): jpz mask; DepthModifier 0x2000; EndColor 0x400; EndRotation
  0x100; EndScale 0x40; MotionBlurMultiplier 0x4000; NumTextures 0x10; ParticleLifeTime 8; ParticlePosition 4 (move);
  StartColor 0x200; StartRotation 0x80; StartScale 0x20; StartTime 0x1000; TextureName (create); UseHDRParticles 0x800.
- Handler [G]: as `euu` (1 create, 2 delete, lookup + "does not contain explosionparticlesystem", per-bit copies).
- Maps to: particle module (explosion variant). Confidence G. Difficulty L.

---

## To verify later

1. eoj/cgd native gap at +0x34 (what it is) and the "+4 until aligned" rule for amk/hes/fam/dks/cg/hdy/inq/li/lbw by disassembly.
2. AnimationSetTypes values in `hui` (0135c4a0) and how Java uses them (`bfq.hr`).
3. Whether the middleware `SFAnimationController` update (013ce1a0 -> 013cd5d0/013cd850/013ce230) equals the SF3DEngine
   copy modelled in `actor_track_mixer.hpp` (track advance, event processing order, blend threshold 0.01).
4. `fn` 0x400 result -5 quirk effect on Java (only ConditionalReceipt observes it); hbg bit 1 really ignored (MaxTracks default).
5. Override set (fam) combination with the track mix and the 0x10 enable flag reader (ctrl+0x138).
6. Distance timer tick (0134c750/0134c780/0134c7c0, 01279360 object) and the DistanceType enum; auto timer tick.
7. Eye controller tick, mode table (+0x88 + mode*0x54), 0x400 semantics; dynamic hit 013ce710 per-bone 0x98-byte data and the
   global 0169bf8c default.
8. AnimationAudioController (type 4) argument order of 012cf430/012cf300, texgroup loader 01290630, Height use.
9. Shader: vtbl+0x98 "has subsets" equivalence with `ActorDispatch` parts; shader id map (mgr+0x24)+0xa0 contents; how
   li Ambient/Diffuse/Power reach the effects (constant names).
10. Particle simulation/draw code (0134a390/0134a430/0134a680/0134aaa0, 0134c220, 01340e30) and ces/nf bit-to-field mapping.
11. Receipt response classes 0xc2/0xd8/0xd9 field names (EngineGUID/RequestGUID/Result assumed like 0xc1).

---

# 3B. Visual group B: relations (768), object requests (1024), lights (1536)

Evidence tags: [D] disassembly of the unpatched `sfmiddleware_backup_pre_borderless.dll` (dispatch tables decoded by walking
the dispatcher code for every id 1..0x7ff; receipt ids and key field reads re-checked with `tools/disasm.py`), [G] Ghidra
pseudocode (`Source\native\sfmiddleware\functions`), [J] decompiled Java (`Source\java_1048debug`), [I] inference.
Field names come from the proxy reflection serialisers (original names, [G]). "native off" is the x86 engine-request
offset **as read by the handler** where the handler was read ([G]); otherwise the computed hierarchy layout ([I]).
Native offsets are only an aid for reading the original code: the x64 port consumes the generated typed proxy structs
(`px::P<id>_<cls>`), never the 32-bit layout.

Common engine-request header (all three families) [D]: +0x08 RequestingObjectGUID (`ada`), +0x10 ConditionalReceipt
(`jse`), +0x18 request GUID (`GUID`), +0x20 Receipt (`awP`), +0x22 u16 proxy id. Every dispatcher resets the manager's
"engine GUID" (`mgr+0x28/+0x2c`) to -1 before each request; handlers set it to the created/affected object GUID.

**Receipt rule (all three receipt functions, [D]):** Receipt set -> always send; else ConditionalReceipt set and
result != 0 -> send; else nothing. Payload = {ada, ckF = mgr+0x28 engine GUID, pt = request GUID, cW = result}.
The receipt class differs per family and **is not aig 0xc1**:

| Family | Dispatcher | Receipt fn | Receipt proxy (Java class) |
|---|---|---|---|
| Relation 768 | SFRelationRequestManager `013071a0` (manager = scene list +0x2c, wrapper `0127c2a0`) | `013070a0` | **0xdd `gbx`** (Java base response 768) |
| Object 1024 | SFObjectRequestManager `012ffc30` (+0x28, `0127c310`) | `012ffb30` | **0xcb `agy`** (1024) |
| Light 1536 | SFLightRequestManager `012fe0c0` (+0x24, `0127c380`) | `012fdfc0` | **0xda `jng`** (1536) |

Rebuild64 defect found: `mw_engine.cpp light()` posts light receipts as `px::P193_aig` (0xc1, the environment receipt);
the original sends 0xda `jng`. Same rule must be used for the new relation (0xdd) and object (0xcb) families.

Result codes used: 0 ok, -1 (0xffffffff) generic failure / wrong type / bad parameter, -2 (line mesh), -5 (0xfffffffb)
object or relation not found. The Object dispatcher wraps every handler in a profiler scope (`01216e30` = rdtsc
profile push, no semantics).

Unhandled ids in these families have no dispatcher case: the manager logs "Unknown X Request: " (with the request
dumped) and sends **no receipt** [D].

---

## 1. Relation family (SFRelationRequestManager)

Model [G]: a relation registry (`mgr+0x30`, `std::map<GUID, SFRelation*>`, lookup `012e3b30`, header node `+0x14`,
create by type `01279130/01279210/012791a0/01279280/012792e0/012793f0/01279480/012794f0/012795b0/01279630`, remove
`01278cb0`). A relation binds a "from" object (the anchor: object, animated object + frame, camera) to a "to" object
(the follower: object, camera, microphone, 3D audio object, particle system). Objects are looked up with `0126f090` in
the scene's active map (`scene+0x08`, end `+0x10`) and then the retired map (`+0x34`, end `+0x3c`): retired objects
can be anchors/followers. On attach the follower's dynamics-object controller (physics type 0x25, controller at
`+0xdc`) is detached (`012e8df0`) and its GUID stored in the relation (`+0x90` / `+0x60`), and the follower is
re-inserted into the sphere trees (`012e5780`) after the relation transform is applied (`013d9730`, `013d98d0`,
`012f6b00`). On removal the controller is re-attached (`012e85d0`, `0125e300`, `0125e5d0`) and the relation GUID is
released (GUID service `0120b1c0` vtbl[2]). Relation GUID: if AssignGUID, a fresh GUID from GUID service vtbl[1]
(seeded from the request's RelationGUID field), else the request's RelationGUID; written into the receipt `ckF`.

Relation transform flags (relation `+0x30`/`+0x34`/`+0x54` depending on type) are built from request mask bits the same
way in every create/modify handler [G]: bit 8 -> 1, 0x10 -> 2, 0x20 -> 4 (+ store DeltaPos), 0x40 -> 8 (+ store
DeltaRot quaternion), 0x80 -> 0x10 (+ DeltaPos) for the "create" layout; the modify-only `clc` uses the bits one
position lower (4 -> 1, 8 -> 2, 0x10 -> 4 + DeltaPos, 0x20 -> 8 + DeltaRot, 0x40 -> 0x10 + DeltaPos, gated by bit 2).
Meaning [I]: 1 = follow anchor position, 2 = follow anchor rotation, 4 = add DeltaPos, 8 = add DeltaRot, 0x10 = full
rigid offset (DeltaPos in the anchor frame plus DeltaRot). DeltaPos components must lie in [-32768, 32768] (out of range
-> zeroed on create, rejected on modify) and DeltaRot must pass the unit-quaternion check `0125e170` (else normalised on
create, ignored on modify) [G].

Field layout: two native layouts exist [G]. Types `bxk, kyl, ixf, fqy, hgf, lkx, clc, lcu` place RelationGUID at +0x48
after AssignGUID +0x30 / ObjectFromGUID +0x38 / ObjectToGUID +0x40, so their own fields start at +0x50 (computed
skeleton offsets +8). Types `coi, lln, kun` keep RelationGUID at +0x28 and match the computed skeleton offsets.

Maps to (new component for the whole family): `RelationManager` next to `ActorObjectRequests`
(`rebuild64\native\actor_object_requests.hpp`, which already owns the GUID->object registry with active/retired split),
evaluated each frame before `ActorWorldRenderer` draws (`rebuild64\native\actor_world.*`), with bone/frame matrices from
the actor animation state (`actor_animation.hpp`, `actor_track_mixer.hpp`) and the scene camera (`middleware\mw_camera.*`).

### 0x92 (146) `age` relation base (Java base 768)
- Status: unhandled (abstract; never sent). Dispatch: no case -> "Unknown Relation Request", no receipt [D].
- Fields: V AssignGUID (bool) +0x30; amv ObjectFromGUID +0x38; amw ObjectToGUID +0x40; header RelationGUID.
- Maps to: base struct of the RelationManager request decoding. Confidence D (dispatch). Difficulty S.

### 0x8c (140) `bxk` SFCameraObjectPositionalRelationRequest (Java 773)
- Status: unhandled. Dispatch: `013071a0` -> `01307ce0` [D]; receipt `013070a0` (0xdd).
- Senders [J]: `gqz` SFCamera, `lit` SFCameraManager (camera follows an object: third-person/mount views). Java masks
  seen: 1|0x40 / 1|0x80 (create with DeltaPos variants), 1|0x100|8|0x10, 32, 1024.
- Fields (native off [G]): mask `deb` CameraObjectPositionalRelationRequestType +0x58; ObjectFromGUID +0x78/+0x7c
  (object), ObjectToGUID +0x80 (camera); DeltaPos +0x5c (3 floats); DeltaRot as Euler +0x68/+0x6c/+0x70 (converted
  with D3DXQuaternionRotationYawPitchRoll(yaw=+0x6c, pitch=+0x68, roll=+0x70)); AxisBinding `ded` (int), AxisDistance
  `dec` (float); AssignGUID +0x30, RelationGUID +0x48.

  | # | Java | original | type | mask bit | meaning |
  |---|---|---|---|---|---|
  | - | deb | CameraObjectPositionalRelationRequestType | int | - | 1 create, 2 remove (other branch), 8/0x10 follow pos/rot, 0x40 DeltaPos, 0x80 DeltaRot (YPR), 0x100 DeltaPos alt, 0x400 axis binding [I for 0x400] |
  | - | ded | AxisBinding | int | 0x400 [I] | which axes the camera binds to |
  | - | dec | AxisDistance | float | 0x400 [I] | distance along the bound axis |
  | - | DeltaPos | DeltaPos | Vec3 | 0x40/0x100 | offset of the camera from the object |
  | - | dee | DeltaRot | Vec3 (Euler) | 0x80 | rotation offset |
  | - | amv / amw | ObjectFromGUID / ObjectToGUID | GUID | create | object, camera |
- Handler [G]: (1) bit 1: look up the camera (camera map `+0x68`) -> "Could not find camera" -1; create relation
  type via `01279210`; set flags; store from/to GUIDs and pointers; clears camera byte `+0x364` (camera "free" flag
  [I]); apply transform `013d98d0`. (2) otherwise look up the relation; "WRONG kind of relation!" -1; modify/remove
  (remove via `01278cb0`). Returns 0 / -1 / -5.
- Maps to: RelationManager + `CameraManager` in `middleware\mw_camera.cpp` (today the camera follows `hnx`/`ekt`
  targets itself; this relation is an alternative attach used by `gqz`). Confidence G (dispatch D). Difficulty M.

### 0x8d (141) `gkv` (Java 771) and 0x8e (142) `cmv` SFObjectLightRelationRequest (Java 769)
- Status: unhandled. Dispatch [D]: both cases call the receipt directly with result 0 (`01307241`, `01307253`): **no
  operation in the client middleware**, receipt 0xdd only if Receipt is set.
- Senders [J]: gkv `klx`; cmv `bkm` (object-to-light relation: light following an object, e.g. torches). cmv fields:
  ObjectFromGUID, ObjectToGUID, `dNr` ObjectLightRelationRequestType.
- Maps to: RelationManager stub returning 0. Confidence D. Difficulty S. Note: a light that should follow an object is
  therefore driven by Java re-sending light position modifies, not by this relation [I].

### 0x8f (143) `hgf` SFAttachPointRelationMessage = ObjectToAnimatedFramePositionalRelationRequest (Java 775)
- Status: unhandled. Dispatch: `01308700` [D]; receipt 0xdd.
- Senders [J]: SFSpecialEffectBoneAttachPointMesh / ...Particle / ...ExplosionParticle, SFSpecialEffectMeshAttachPoint,
  `bkm`, `ceg` and others: attaching weapons, shields, effect meshes and particles to a skeleton bone (frame) of an
  animated mesh. Java masks: 1 (create), 2 (remove), n2 from effect data.
- Fields (native off [G]):

  | Java | original | type | native | mask | meaning |
  |---|---|---|---|---|---|
  | hWN | ObjectToAnimatedFramePositionalRelationRequestType | int | +0x50 | - | 1 create, 2 remove, 4 update initial transform |
  | ll | AllowCollision | bool | +0x54 | 1 | if false the follower's collision flag (`obj+0x10 -> +0x2d`) is cleared while attached and restored on removal |
  | li | FrameName | string | +0x58 | 1 | bone/frame name in the anchor's skeleton (`0135c230` lookup) |
  | lk | InitialRotation | Vec3 | +0x74 [I] | 1/4 | rotation offset from the bone |
  | lj | InitialTranslation | Vec3 | +0x80 | 1/4 | translation offset, each component in [-32768,32768] else -1 |
  | bhH | Scale | Vec3 | +0x8c [I] | 1/4 | scale of the follower |
  | lh | SubsetID | int | +0x98 | 1 | subset of the anchor mesh (`0126a030` validates; selects relation flag +0x30) |
  | amv / amw | ObjectFromGUID / ObjectToGUID | GUID | +0x38/+0x40 | 1 | animated anchor, follower |
- Handler [G]: create: both objects must exist (-5); anchor render object must be animated (type 0x14) else "The object
  you are trying to attach to is not an animated object" -1; frame must exist else "Could not find the frame" -1;
  create relation `01279280`; store frame handle `+0x54`, frame name, offsets (`+0x80..+0x88` copied from req
  +0xa0..+0xa8 [G, field identity unsure]), anchor `+0x5c`, follower `+0x60`, follower visibility copy `+0x98`;
  detach follower physics controller; link into the anchor's child list (`0125ff20(anchor+0x38, rel)`), register
  (`01260020`). Remove (bit 2): unlink (`0125ff70`, `01260070`), restore collision flag, re-attach physics controller,
  `01278cb0`, release GUID; "Could not remove relation from RelationManager". Update (bit 4): bounds check `012e43f0`
  then recompute `012f45b0`.
- Per frame [I]: follower world = bone world matrix (animated pose at the current frame) * offset(InitialRotation,
  InitialTranslation, Scale). The visible flag of a parent propagates to children through kwa (0x7c bit 2).
- Maps to: RelationManager + `ActorWorldRenderer` bone palette (`actor_world.*`, `actor_animation_state.hpp`): needs a
  bone-name -> index map per skeleton and the evaluated bone matrices. Confidence G (dispatch D). Difficulty L
  (skeleton frame lookup, per-frame evaluation order: anchor animation first, then followers).

### 0x90 (144) `clc` ObjectToObjectPositionalRelation modify/remove (Java 778)
- Status: unhandled. Dispatch: `01307560` [D]; receipt 0xdd.
- Senders [J]: `aje`, `bkm`, `ecl`, `feg` SFBoatServer, `gqn`, `gvv` SFCameraControllerTypes +9. Java values: 1 (remove)
  in most call sites, 128 (DeltaPos update), 256 (DeltaRot update), `vi2.ot()`, `foh.ekm`.
- Fields (native off [D for +0x48/+0x50, G rest]): RelationGUID +0x48 (lookup key), `dIO` mask +0x50, DeltaPos +0x54
  (Vec3, present if mask & 0xd4), DeltaRot +0x60 (quaternion, present if mask & 0x168).
- Handler [G]: (1) look up relation -> -5; resolve anchor (`rel+0x10`) and follower (`rel+0x18`) objects in the active
  then retired maps. (2) bit 1: unlink, re-attach the follower's physics controller and re-insert it in the physics
  world, remove relation, release GUID, return 0. (3) bit 2: rebuild flags from bits 4/8/0x10/0x20/0x40 (see family
  intro). (4) bit 0x80: DeltaPos (bounded). (5) bit 0x100: DeltaRot if unit. (6) if both objects resolved and the anchor
  is active: apply transform `013d9730` and re-insert follower into the sphere tree, return 0. (7) bit 0x200 without
  objects: falls through to -5 [G: odd control flow, verify].
- Maps to: RelationManager. Confidence G (dispatch/lookup D). Difficulty M.

### 0x3b2 (946) `lcu` ObjectToObjectPositionalRelation create with Collider (Java 782)
- Status: unhandled. Dispatch: `013078f0` (called with the manager in EAX) [D]; receipt 0xdd.
- Senders [J]: `aje`, `ecl`, `feg` SFBoatServer, `gqn`, `gvv` SFCameraControllerTypes, `hgd`, `ihj`: **mounts, boats,
  camera rigs** (follower glued to anchor). Every sender uses `dIO = 64` with DeltaPos + DeltaRot, `fWp` Collider = true,
  V = true, awP = true (mounts) or all false (gvv).
- Fields (native off [G]): ObjectFromGUID +0x38 (anchor), ObjectToGUID +0x40 (follower), mask +0x50, DeltaPos +0x54,
  DeltaRot +0x60, RelationGUID seed +0x70 [G], AssignGUID +0x30, Collider (`fWp`) [I: copied into relation +0x30 from
  the follower's collision byte `obj+0x10 -> +0x2d`; field position not read].
- Handler [G]: both objects must exist else -5. DeltaPos out of +-32768 -> zero; DeltaRot not unit -> normalise.
  Create relation `01279130`, copy DeltaPos/DeltaRot, flags from bits 4/8/0x10/0x20/0x40 (64 -> flag 0x10 = rigid
  offset), store GUIDs/pointers, detach follower's controller (store controller GUID +0x60), link + register, apply
  transform `013d9730`, re-insert. Return 0. Related id 0x3b7 (not in root 78) wraps the same create and answers 0x3b8.
- Maps to: RelationManager; follower placement must override `ActorObjectRequests` placement and physics (chunk C owns
  the controller detach/re-attach). Confidence G (dispatch D). Difficulty M.

### 0x14c (332) `fqy` ObjectToObjectPositionalRelation create (Java 777)
- Status: unhandled. Dispatch: `01308340` [D]; receipt 0xdd.
- Senders [J]: `kli` SFObjectRelation (generic Java relation object). Fields: ObjectFromGUID +0x38, ObjectToGUID +0x40,
  RelationGUID +0x48, `gPA` mask +0x50, DeltaPos +0x54 (mask & 0x1a8), DeltaRot +0x60 (mask & 0x2d0) [G].
- Handler [G]: bit 1 create (`012791a0`): flags from 8/0x10/0x20(+DeltaPos)/0x40(+DeltaRot)/0x80(+DeltaPos); store
  from/to, apply `013d9a70`, `012eb2f0`. Other bits: look up, "Wrong kind of relation" -1, modify (same bit meanings) or
  remove (bit 2). -5 when objects or relation missing.
- Maps to: RelationManager. Confidence G. Difficulty M.

### 0x127 (295) `coi` SFTracerMessage = TracerToObjectPositionalRelationRequest (Java 779)
- Status: unhandled. Dispatch: `01308d20` [D]; receipt 0xdd.
- Senders [J]: SFSpecialEffectTracerAtom (weapon swing trails, missile trails).
- Fields (native off = computed [G-confirmed]):

  | Java | original | type | native | mask | meaning |
  |---|---|---|---|---|---|
  | TracerCreationType | TracerCreationType | int | +0x48 | create | how the two trace points are derived: 0 FirstPoint/SecondPoint in object space; other values offset along the anchor's bounding box axes (adds `+0xc0..+0xd4` of the anchor render object to Offset.x/y/z) [G] |
  | dRw | TracerToObjectPositionalRelationRequestType | int | +0x4c | - | 1 create, 2 remove, else modify by bits below |
  | Enabled | Enabled | bool | +0x50 | 4 | emit points |
  | FaceCamera | FaceCamera | bool | +0x51 | 0x2000 | billboard the ribbon |
  | FallOff | FallOff | bool | +0x52 | 0x20 | fade along length |
  | FirstPoint / SecondPoint | FirstPoint / SecondPoint | Vec3 | +0x54 / +0x84 | 0x40 | the two edge points |
  | LowerTransparencyEnd/Start | ... | float | +0x60 / +0x64 | 0x800 / 0x400 | alpha ramp lower edge |
  | MaxNumberOfTracePoints | MaxNumberOfTracePoints | int | +0x68 | 0x80 | ring buffer size (`012f4e70` resizes) |
  | MaxTracerPointLifeTime | MaxTracerPointLifeTime | float s | +0x6c | 0x8000 | point lifetime |
  | MinDistanceBetweenTracePoints | ... | float m | +0x70 | 0x4000 | spawn spacing; 0 -> flag off (`+0xf4`) |
  | Offset | Offset | Vec3 | +0x74 | 0x40 | added per creation type |
  | Scale | Scale | float | +0x80 | 0x40 | |
  | TracerColorEnd / Start | ... | RGBA | +0x90 / +0xa0 | 0x10 / 8 | colour ramp |
  | dRx | TracerToObjectPositionalRelationType | int | +0xb0 | 0x1000 | |
  | UpperTransparencyEnd/Start | ... | float | +0xb4 / +0xb8 | 0x200 / 0x100 | alpha ramp upper edge |
- Handler [G]: create `012793f0`: anchor object must exist ("Could not find the object for new tracerrelation") ->
  -5; copies all fields; registers. Modify: look up ("Could not find the tracerelation", "NOT a tracerrelation") -1/-5,
  applies the bits above. Remove: bit 2.
- Maps to: new `TracerRenderer` (ribbon of point pairs sampled each frame from the anchor transform, alpha/colour
  ramps, optional camera facing) fed by RelationManager. Confidence G (dispatch D). Difficulty L (new renderer; blending
  state not recovered).

### 0x128 (296) `kyl` MicrophoneToCameraPositionalRelationRequest (Java 774)
- Status: unhandled. Dispatch: `01309a10` [D]; receipt 0xdd.
- Senders [J]: `ezy` (audio listener setup). Fields [G]: mask `kPC` +0x50, Enabled +0x54, PosDelta +0x58 (Vec3, bit
  0x20), RotDelta +0x64 (quat, bit 0x20); ObjectFrom = camera, ObjectTo = microphone (listener).
- Handler [G]: create `01279480` (the `SFMicrophoneCameraPositionalRelation`): camera must exist ("Could not find
  FromCamera"), microphone must exist ("Could not find ToMicrophone"); stores enabled + deltas; modify bits 0x10/0x20
  (deltas), 4/8 [I: enable flags]; remove bit 2.
- Maps to: audio listener follows the camera: AudioModule listener (audio group) + `CameraManager`. Confidence G.
  Difficulty S (once the audio listener exists).

### 0x137 (311) `ixf` ObjectToAudioPositionalRelationRequest (Java 776)
- Status: unhandled. Dispatch: `01309e50` [D]; receipt 0xdd.
- Senders [J]: `fk` SFSpecialEffectAudio3DAtom, `kli`, `kvu`, `lcm`: a 3D sound follows an object.
- Fields [G]: ObjectFromGUID +0x38 (object), ObjectToGUID +0x40 (3D audio object), mask `jla` +0x50, ConstantVelocity
  `jlb` +0x54, DeltaPos +0x58, DeltaRot +0x64.
- Handler [G]: bit 1 create `012794f0`: the audio object must be 3D ("This audioobject is not a 3D Audioobject!") -1;
  flags from 8/0x10/0x20/0x40/0x80; apply `012f6b00` (sets the sound position and velocity from the object).
  Otherwise modify/remove. -5 when not found.
- Maps to: RelationManager + 3D audio voices (audio group). Confidence G. Difficulty S/M.

### 0x13d (317) `lln` CameraToObjectAttachRelationRequest (Java 772)
- Status: unhandled. Dispatch: `0130a390` [D]; receipt 0xdd.
- Senders [J]: `yg` SFFirstPersonViewManager (first-person arms/weapon attached to the camera).
- Fields (computed offsets confirmed [G]): RelationGUID +0x28, AssignGUID +0x30, ObjectFromGUID +0x38 (camera),
  ObjectToGUID +0x40 (object), Active +0x48, mask `lnr` +0x4c, DeltaPos +0x50, DeltaRot +0x5c (quat).
- Handler [G]: bit 1 create `012795b0`: camera (map +0x68) and object must exist; stores GUIDs, pointers, DeltaPos,
  DeltaRot, Active. Bit 2 remove ("WRONG kind of relation!" -1). Other bits modify. -5 / -1 on lookup failures.
- Per frame [I]: object world = camera world * (DeltaRot, DeltaPos); drawn with the camera (first-person hands).
- Maps to: RelationManager + `CameraManager` + actor renderer (first-person `yg` path, PLAYABLE_DESIGN 3.3).
  Confidence G. Difficulty M (draw order / near-plane for first-person meshes unknown).

### 0x1f9 (505) `lkx` SFAttachPointFrameRelationMessage = ParticleObjectToAnimatedFramePositionalRelationRequest (Java 780)
- Status: unhandled. Dispatch: `0130a870` [D]; receipt 0xdd.
- Senders [J]: SFSpecialEffectParticleAttachPoint (particle emitter on a bone).
- Fields [G]: ObjectFrom (animated object) +0x38, ObjectTo (particle system) +0x40 (subset check `0126a030(+0x40)`),
  RelationGUID +0x48, ModifyDirection +0x50, mask `lmX` +0x54, FrameName +0x58, InitialDirection +0x74, InitialTranslation
  +0x80 (bounded +-32768).
- Handler [G]: like `hgf` (animated anchor required, frame lookup `0135c230`), creates `012792e0`; stores frame,
  direction, translation, ModifyDirection (`+0x74`): emitter direction follows the bone. Bit 4 updates direction. Remove
  bit 2.
- Maps to: RelationManager + particle systems (visual group A, 0x84/0x129/0x27b). Confidence G. Difficulty M.

### 0x235 (565) `kun` SFObjectRelationTransformMessage = ObjectToCameraPositionalRelationRequest (Java 781)
- Status: unhandled. Dispatch: `0130ade0` [D]; receipt 0xdd.
- Senders [J]: SFSpecialEffectRenderboxAtom (a render box, e.g. rain/snow volume, follows the camera).
- Fields (computed confirmed [G]): RelationGUID +0x28, ObjectFrom +0x38 (camera), ObjectTo +0x40 (object), DeltaPos
  +0x48, DeltaRot +0x54 (quat), mask `kLc` +0x64.
- Handler [G]: create `01279630` (copy GUIDs/deltas, register); bit 2 remove; bit 4 DeltaPos; bit 8 DeltaRot; -5/-1.
- Maps to: RelationManager (object placed at camera * delta each frame). Confidence G. Difficulty S.

### 0x91 (145) `gqd` PositionalRelation (Java 770)
- Status: unhandled. Dispatch: **no case** -> "Unknown Relation Request", no receipt [D]. No Java sender found.
- Maps to: log + count only. Confidence D. Difficulty S.

### 0x52f (1327) `erk` (Java 783, CommandEngineRouter wrapper with `ddr`)
- Status: unhandled. Dispatch [D]: explicit case that does nothing (`cmp eax,0x52f; je` to the loop end): **no action,
  no receipt, no log**. Sender `ajt` SFCommandEngineRouter (admin/command path).
- Maps to: silent consume. Confidence D. Difficulty S.

---

## 2. Object family (SFObjectRequestManager), remaining ids

Model [G]: the scene object maps (`scene+0x08` active, `+0x34` retired) shared with 0x7a/0x7e (already in
`actor_object_requests.hpp`). Object struct: `+0x08` render/physics object, `+0x0c` transform block (16.16 position
`+0x14..+0x1c`, rotation quaternion `+0x04..+0x10`), `+0x10` collision info (`+0x2d` collision enabled), `+0x14` physics
dynamics object, `+0x20` GUID, `+0x30` scale, `+0x34` visible, `+0x38` child relation list, `+0xdc` object type.
Header layout: ObjectGUID `bT` +0x28 for requests without AssignGUID; requests with AssignGUID (`hnc`, `ayr`) use
ObjectGUID +0x30 and AssignGUID +0x38 [G].

### 0x7f (127) `cxd` object request base (Java 1024)
- Unhandled, abstract; no case -> "Unknown Object Request", no receipt [D]. Fields: header ObjectGUID only. Difficulty S.

### 0x5f (95) `eke` ObjectBillBoardRequest (Java 1034)
- Status: unhandled. Dispatch: **no case** in the client -> logged, no receipt [D]. Sender [J]: `bkm` (admin/test).
- Fields (computed [I]): AlphaBlend +0x30, ObjectBillBoardRequestType +0x34, Position +0x38, PreLoad +0x44, Rotation
  +0x48, Scale +0x54, Texture +0x58. Billboards are not implemented by this middleware build.
- Maps to: log + count. Confidence D. Difficulty S.

### 0x79 (121) `hnc` SFLineMeshMessage = ObjectLineMeshRequest (Java 1031)
- Status: unhandled. Dispatch: `01300c30` [D]; receipt 0xcb (typed Java response `kqr` 0x6bc is only produced by 0x6bb).
- Senders [J]: SFSpecialEffectLineMeshAtom, `dwv`, `eal` SFAISpawnpoint, `ibx`, `rr` (debug paths, lightning/beam
  lines, navmesh debug).
- Fields (native off [G]): ObjectGUID +0x30, AssignGUID +0x38, mask `iqd` +0x3c, AmbientColor (`lkp` = RGBA, w/x/y/z)
  +0x40, ConstantSize +0x50, GlobalColor +0x54, LineWidth +0x68, Rotation/transform +0x6c (`012b45d0`), PointList
  vector +0x70 (Vec3 x N, >= 2), Position +0x7c (bounded +-32768), ShaderName, TextureName +0xb4, TransformPoints
  +0xd0, UVScale +0xd4.

  | mask | effect |
  |---|---|
  | 1 | create: >= 2 points ("PointList has less than 2 points") and in-range Position else -1/-2; load texture ("Could not load texture") ; register object; GUID assign |
  | 2 | LineWidth (`obj+0x140`) |
  | 4 | ConstantSize (screen-space width, `+0x144`) |
  | 8 | replace PointList (+ transform, UVScale) |
  | 0x10 | GlobalColor (`+0x114`) |
  | 0x20 | TextureName ("Could not load this texture") |
  | 0x40 / 0x80 | Position / Rotation [I from present_if] |
  | 0x100 | remove: `0126a580`, release GUID ("Could not remove the object") |
- Lookup failures: "Could not find LineMeshObject" -5, "Not a linemesh!" -1.
- Maps to: new `LineMeshRenderer` (camera-facing quad strip per segment, width in world or pixels) registered in the
  object registry. Confidence G (dispatch D). Difficulty L.

### 0x7b (123) `bqd` ObjectPositionInfoRequest (Java 1027)
- Status: unhandled. Dispatch: `01300640` [D]; **always answers proxy 0xcc `bdj`** (typed response, not the receipt).
- Senders [J]: `gxk`, `izh` SFWorldMeshObject, `jdx` SFPlayerSessionManager; `cLh` = 1 or 3.
- Fields: `cLh` ObjectPositionInfoType +0x30 (bit 1 position, bit 2 rotation).
- Handler [G]: build 0xcc {ada, ckF = mgr engine GUID (= request ObjectGUID +0x28), pt = request GUID, cW}; find the object
  (active then retired); bit 1: Position = 16.16 integer position * (1/65536) (`DAT_016a95fc`); bit 2: Rotation
  quaternion; cW 0, post. Not found: logs "Could not find object", returns -5 (receipt rule then applies).
- Maps to: `ActorObjectRequests::placement()` (already 16.16). Confidence G (dispatch D). Difficulty S.

### 0x7c (124) `kwa` SFObjectPropertyMessage = ObjectPropertyRequest (Java 1028)
- Status: unhandled. Dispatch: `013009b0` [D]; receipt 0xcb. (The typed response `kqg` listed in the notes is the 0x229
  spawn response; this handler sends no typed response [G].)
- Senders [J]: SFSpecialEffectDecapitate, SFSpecialEffectHeadBash, SFSpecialEffectMeshAtom, `bdf` SFMeshObject, `ibx`,
  `izh` SFWorldMeshObject: hide/show actors and props, hide a subset (head after decapitation), scale.

  | Java | original | type | native | mask | meaning |
  |---|---|---|---|---|---|
  | jHi | ObjectPropertyRequestType | int | +0x30 | - | bits below |
  | Scale | Scale | float | +0x34 | 1 | uniform scale; if changed: set `obj+0x30` (`0122cf10`), re-insert into both sphere trees (`012e5340`, `012e5160`) |
  | kMQ | SubsetNumber | int | +0x38 | 4 | render object vtbl+0xc4(subset, visible): per-subset visibility |
  | Visible | Visible | bool | +0x3c | 2 or 4 | bit 2: object visible flag `+0x34` and every attached child (relation list `+0x38`, child `+0x98`) |
- Not found: "Could not find the object. PropertyRequest" -5.
- Maps to: `ActorObjectRequests` (scale + visible) and `ActorWorldRenderer` (per-subset draw mask) + RelationManager
  children. Confidence G (dispatch D). Difficulty M.

### 0x80 (128) `hve` ObjectRotateRequest (Java 1032)
- Status: unhandled. Dispatch: `01301810` [D]; receipt 0xcb.
- Sender [J]: `izh` SFWorldMeshObject (doors, rotating props).
- Fields (computed [I], matches reads): Angle +0x30, ObjectRotateRequestType +0x34, Quat +0x38, Rotation (Euler) +0x48,
  Vector +0x54.
- Handler [G]: first set bit selects the mode: rotation about axis `Vector` by `Angle` (D3DXQuaternionRotationAxis),
  multiply by `Quat`, Euler (D3DXQuaternionRotationYawPitchRoll(+0x4c, +0x48, +0x50)), with or without a pivot point
  (`Vector` as 16.16 point, `DAT_016a95e8` = 65536) that also moves the position; result composed with the current
  rotation (D3DXQuaternionMultiply) and placed with `012e5520`. Bits 1..0x80; none set -> 0. Not found -5.
- Maps to: `ActorObjectRequests` (same place path as 0x7a mode 0x40/0x80). Confidence G. Difficulty M.

### 0x81 (129) `ayr` ObjectShapeCreateRequest (Java 1033)
- Status: unhandled. Dispatch: `013020b0` [D]; receipt 0xcb.
- Senders [J]: `cnp` SFWorldShapeObject, `eal` SFAISpawnpoint, `ibx`, `lzi` SFAICombatController, `rr`: debug shapes.
- Fields (native off [G]): ObjectGUID +0x30, AssignGUID +0x38, Depth +0x3c, Height +0x40, type `bqy` +0x44, Position
  +0x48 (bounded), Radius +0x54, Radius2 +0x58, Rings +0x5c, Rotation, Sides +0x6c, Slices +0x70, Stacks +0x74, Width
  +0x78.
- Handler [G]: type switch -> D3DXCreateBox(W,H,D), Cylinder(R1,R2,H,slices,stacks), Sphere(R,slices,stacks),
  Polygon(length H, sides), Teapot, Torus(inner R, outer R2, sides, rings); unknown -> "Unknown shaperequest!" -1;
  bounding radius from the shape; material `ShaderShape.XML` ("Could not load Rendershader ShaderShape.XML" -1),
  SF_DYNAMIC pool; register object, GUID.
- Maps to: debug-shape renderer (x64 d3dx9 provides the same D3DXCreate* functions). Confidence G. Difficulty M (low
  priority: AI/debug only).

### 0x172 (370) `bft` SFObjectTypeUpdateMessage = ObjectTypeModifyRequest (Java 1035)
- MAIN2026-10-25: implemented,20targetedchecks pass; full/liveverificationpending. Original dispatch: `01304830` [D]; receipt 0xcb.
- Senders [J]: SFSpecialEffectMeshAtom, `bdf`, `izh`. Fields: ObjectType +0x30, ObjectTypeModifyRequestType `cpd`
  +0x34 (bit 1).
- Handler [G]: bit 1: find object ("SFObjectTypeModifyRequest: Could not find object with GUID" -1); `obj+0xdc` =
  ObjectType = resource identity (Java bdf.ResourceType; original0132d100resource filter/012e7020ground return read+dc). It is NOT the PhysicsObjectType category-bit mask. Returns 0.
- Maps to: `ActorObjectRequests::Object::resourceType` plus existing level-backed collision resourceType, consumed by real scene/sensor query replies; physics category bits preserved.
  Confidence G. Difficulty S.

### 0x1d5 (469) `dia` ObjectLevelRemoveRequest (Java 1036)
- Status: unhandled. Dispatch: `01304990` [D]; receipt 0xcb.
- Senders [J]: `agp`, `cep`, `lob` SFObject (level unload). Fields: LevelName (string) +0x30, ObjectLevelRemoveRequestType
  `esg` +0x4c (bit 1).
- Handler [G]: bit 1: find the level by name (`013fd9a0`; "Could not get this level" -5), remove it (`01264c70`) and
  its resources (`0128c330`). Returns 0.
- Maps to: `WorldLevelStreamer` / `world_level_database.hpp` (level unload). Confidence G. Difficulty M.

### 0x233 (563) `aqo` SFRenderBoxRequest = ObjectRenderBoxRequest (Java 1038)
- Status: unhandled. Dispatch: `01304aa0` [D]; receipt 0xcb.
- Senders [J]: SFSpecialEffectRenderboxAtom: a box of animated textured "rays"/particle lines (rain, snow, light beams)
  with optional ground impact sprites, usually attached to the camera with `kun` 0x235.
- Fields (computed offsets confirmed [G]): AssignGUID +0x30, ImpactEndColor +0x34, ImpactLifeTime +0x44,
  ImpactStartColor +0x48, ImpactTexture +0x58, ImpactTextureEndScale +0x74, ImpactTextureStartScale +0x7c, MainColor
  +0x84, MainTexture +0x94, MaxParticleSwingFrequency +0xb0, MaxParticleSwingRadius +0xb4, MaxWindLerp +0xb8,
  NumParticlesPerLine +0xbc, NumberOfRays +0xc0, mask `aPz` +0xc4, usage `aPA` +0xc8, OffsetValues +0xcc, Position
  +0xd8, StartingDirection +0xe4, TextureRepeat +0xf0, TextureScale +0xf8, TextureScrollSpeed +0x100,
  UpdateAllLinesEveryFrame +0x108, UseCollisionTest +0x109, UseImpact +0x10a, UseWindInfluence +0x10b.
- Modify bits [G]: 2/4/8 colours/textures [I], 0x10 NumberOfRays, 0x20 NumParticlesPerLine, 0x40 TextureRepeat,
  0x80 TextureScale, 0x100 TextureScrollSpeed, 0x200 ImpactTextureStartScale, 0x400 ImpactTextureEndScale, 0x800
  OffsetValues, 0x1000 [I], 0x2000 MaxWindLerp, 0x4000 ImpactLifeTime, 0x8000/0x10000 [I swing], 0x20000 UseImpact,
  0x40000 UseWindInfluence, 0x80000 UpdateAllLinesEveryFrame, 0x100000 UseCollisionTest. Create (bit 1) builds the
  render box object (`013dcf00`), quaternion normalise, registers; -1 on failure.
- Maps to: new `RenderBoxEffect` (needs wind from `EnvironmentState` duj 0x52 and, with UseCollisionTest, the collision
  world from chunk C). Confidence G. Difficulty XL (whole effect simulation and renderer unrecovered).

### 0x455 (1109) `dsh` ObjectTeleportPositionRequest (Java 1039, name [I])
- Status: unhandled. Dispatch: `013052c0` [D]; receipt 0xcb (result not set by the handler [G]).
- Sender [J]: `ley` SFSkillConstants (blink/teleport skills). Fields: IgnoreDynamicObjects +0x30, MaxTeleportDistance
  +0x34, NumTries +0x38.
- Handler [G]: queues `013e0ce0(mgr+0x50, ObjectGUID, NumTries, MaxTeleportDistance, IgnoreDynamic)` in the spawn /
  placement module (`013dexxx-013e1xxx`); the answer is produced later by that module [I: response class unrecovered].
- Maps to: `SpawnPlacementService` (`spawn_placement.hpp`). Confidence G/I. Difficulty M (needs collision; chunk C).

### 0x583 (1411) `bym` ObjectParkingRequest (Java 1040, name [I])
- Status: unhandled. Dispatch: `01305500` [D]; answers **0x584 `avr`** {ckF, blj, blm, blk position, bll rotation, pt,
  cW} [G].
- Senders [J]: `bdf` SFMeshObject, `hnd` SFSessionObjectPlayer, `jis` SFPersistentSessionObject (dismount/leave boat:
  find a place to park the character). Fields: OverWaterCharacterParkingDistance +0x30, SearchLength +0x34.
- Handler [G]: object lookup ("object not found" -5); physics type check ("invalid physics type for this operation");
  ray/sphere sweeps around the object (`01347c60`, `01393600`, `012e5e60`, `012b10a0` type bits) up to SearchLength,
  over water uses the parking distance; "failed to find parking place(1)/(2)" -> cW -1.
- Maps to: physics world queries (chunk C) + response. Confidence G. Difficulty L.

### 0x634 (1588) `jck` Object3DTextRequest (Java 1041, name [I])
- Status: unhandled. Dispatch: `01302740` [D]; receipt 0xcb.
- Senders [J]: `afd`, `dpr`, `kau` (3D world text, e.g. signs/debug labels).
- Fields (computed confirmed [G]): AssignGUID +0x30, Deviation +0x34, FontName +0x38 (std::string), Height +0x54,
  Italic +0x58, Position +0x5c, Rotation +0x68, ShaderName +0x78, Strikeout +0x94, Text +0x98, Underline +0xb4, Weight
  +0xb8, Width +0xbc, ZExtrusion +0xc0.
- Handler [G]: CreateFontA(Height, Width, 0, 0, Weight, Italic, Underline, Strikeout, ..., FontName) into a compatible
  DC; D3DXCreateTextA(device, dc, Text, Deviation, ZExtrusion) -> mesh; bounding box (`D3DXComputeBoundingBox`);
  shader `ShaderName` ("Could not load this Rendershader" -1); SF_DYNAMIC buffers; register object at
  Position/Rotation; GUID assign. Failures: "Could not create font/compatible DC/3d text", "Could not lock mesh" -1.
- Maps to: object registry + static-mesh draw path (`static_mesh.*`); x64 d3dx9 has D3DXCreateTextA. Confidence G.
  Difficulty M.

### 0x638 (1592) `dzf` ObjectFindGroundPositionRequest (Java 1042, name [I])
- Status: unhandled. Dispatch: `013de810` (spawn/placement module) [D]; answers **0x639 `jpz`** {jNQ found, ckF, pt, cW 0,
  jNR position} [G].
- Sender [J]: `jul` SFChatConstants (chat command, e.g. unstuck/goto). Fields (computed [I]): GroundRayTestLength +0x30,
  IgnorePhysicsObjectTypes +0x34, MaxTriAngle +0x38, NumWaterTests +0x3c, Position +0x40, Radius +0x4c,
  ValidObjectTypes +0x50 (int vector; handler reads +0x54/+0x58 = begin/end), WaterTestRayLength +0x60.
- Handler [G]: build candidate list (`013e1450`), ground ray tests (`013de0e0`), slope limit (`013de290`), water tests
  (`013de3f0`), final validation (`013de5c0`); jNQ = success.
- Maps to: `SpawnPlacementService` (same module as 0x1d6 `013de9d0`). Confidence G. Difficulty M.

### 0x6bb (1723) `cck` ObjectRoadRequest (Java 1043)
- Status: unhandled. Dispatch: `01303510` [D]; answers **0x6bc `kqr`** (ckF, pt, cW) [G].
- Sender [J]: `kzr` (world builder / road tool). Fields (computed [G-confirmed]): ControlPoints (Vec3 vector) +0x30
  (begin +0x34), ObjectRoadRequestType +0x40, Position +0x44 (bounded), RoadWidth +0x50, SnapToTerrain +0x54.
- Handler [G]: spline through the control points (`013dc8f0` with RoadWidth), optional terrain snap (calls the
  containment dispatcher `0132c880` for terrain height), builds vertex/index buffers, bounding sphere, registers an
  object; "Could not create mesh" -1.
- Maps to: world-builder only; low priority for the client. Confidence G. Difficulty L.

### 0x6e1 (1761) `ktn` ObjectComplexBoundsRequest (Java 1044, name [I])
- Status: unhandled. Dispatch: `013032a0` [D]; answers **0x6e2 `cuw`** {eax = fcx(min, max) AABB from render object
  +0xc0..+0xd4, eay = centre +0x88.., eaz radius, ckF, pt, cW} [G]; receipt fn also called.
- Sender [J]: `gox`. Fields: header ObjectGUID only.
- Handler [G]: object lookup ("error complex object with guid ... not found" / "... render object is NULL") -> -1.
- Maps to: `object_bounds.hpp` / actor bounds. Confidence G. Difficulty S.

### 0x6f3 (1779) `jtp` ObjectAudioOcclusionRequest (Java 1045, name [I])
- Status: unhandled. Dispatch: `01302e80` [D]; answers **0x6f4 `gx`** {lz int[], lA float[], lB float, ckF, pt, cW} [G].
- Sender [J]: `bmy` SFEnvironmentAudioObject2 (environment audio). Fields: Distances float[] +0x30, ObjectGuids GUID[]
  +0x40, Positions Vec3[] +0x50, TriangleIndices int[] +0x60.
- Handler [G]: for each object GUID ("Object with guid ... not found in object database"), evaluates distance/triangle
  data (`013608a0`) and fills the arrays [I: nearest-surface distances for audio emitters].
- Maps to: audio group (environment audio) + collision meshes. Confidence G/I. Difficulty M.

---

## 3. Light family (SFLightRequestManager), except 0x5d

Model [D/G]: lights are D3D9 fixed-function lights. Each SFLight embeds a `D3DLIGHT9` at `+0x10` (Type `+0x10`, Diffuse
`+0x14`, Specular `+0x24`, Ambient `+0x34`, Position `+0x44`, Direction `+0x50`, Range `+0x5c`, Falloff `+0x60`,
Attenuation0/1/2 `+0x64..+0x6c`, Theta `+0x70`, Phi `+0x74`), On `+0x80`, device light index `+0x84`, dirty `+0x8a`,
GUID `+0x90`. Creation `01279c60` calls `IDirect3DDevice9::SetLight(index, &light->D3DLIGHT9)` (vtbl +0xcc) and
`LightEnable(index, TRUE)` (vtbl +0xd4) on the device at `+0x158` [D]; indices come from a free list (`+0x3c/+0x40`, counter
`+0x58`) [G]. Registry: scene light map (`0126f090`, end `scene+0x16c`; `01269a30` find, `01269a60` delete,
`01266b90`/`012eb510` insert). Type ids (vtbl[1]): 4 directional, 5 point, 6 spot, 0x42 spherical, 0x44 splatter,
0x47 volumetric [G]. Colours are RGB with alpha forced to 0.

rebuild64 today: `LightRequestManager` (`rebuild64\native\environment_registry.hpp`) implements only 0x5d; 0x5a/0x5c/0x5e/
0x169/0x2ae return -1 with an "unrecovered" log, and the receipt is posted as 0xc1 `aig` instead of 0xda `jng`.
The D3D9 renderer (`render_device.hpp`, `d3d9_shaders.*`) is shader-based: the fixed-function light state has to be
mirrored into the shader constants the original effects read [I: which constants the original effects bind for
lights is not recovered here; see visual group A / shader specs].

### 0x59 (89) `emy` light base (Java 1536) and 0x5b (91) `dbf` (light-object base)
- Unhandled, abstract; no case -> "Unknown Light Request", no receipt [D]. Difficulty S.

### 0x5a (90) `cyi` LightCreateRequest (Java 1537)
- Status: **routed but reported** (mw_engine.cpp `light()`, result -1). Dispatch: `012fe2a0` -> `01279c60` [D];
  receipt 0xda.
- Senders [J]: `afc` SFPointLight, `brk` SFDirectionalLightObject, `hyj` SFSpotLightObject.
- Fields (native off [D for +0x90/+0x98/+0x9c, G rest]):

  | Java | original | type | native | meaning |
  |---|---|---|---|---|
  | emc | Ambient | Vec3 RGB | +0x30 | D3DLIGHT9.Ambient (a = 0) |
  | aoG | Attenuation | Vec3 | +0x3c | Attenuation0/1/2 |
  | emd | Diffuse | Vec3 RGB | +0x48 | Diffuse |
  | Direction | Direction | Vec3 | +0x54 | spot/directional direction |
  | aoH | Falloff | float | +0x60 | spot falloff |
  | Sk | On | bool | +0x64 | enabled flag `+0x80` |
  | eid | Penumbra | float rad | +0x68 | Phi (outer cone) |
  | Position | Position | Vec3 | +0x6c | point/spot position |
  | Range | Range | float | +0x78 | Range (directional: FLT_MAX) |
  | eme | Specular | Vec3 RGB | +0x7c | Specular |
  | eic | Umbra | float rad | +0x88 | Theta (inner cone) |
  | (hdr) LightGUID | LightGUID | GUID | +0x90 | requested GUID |
  | V | AssignGUID | bool | +0x98 | generate GUID from +0x90 |
  | egQ | LightType | int | +0x9c | **0 spot, 1 point, 2 directional** |
- Handler [D/G]: type switch on +0x9c (0: `01279f90`/`012f6e50` SFSpotLight, D3DLIGHT_SPOT 2; 1: `01279d70`/`012f6c50`
  SFPointLight, 1; 2: `01279e80`/`012f6d30` SFDirectionalLight, 3, range FLT_MAX); unknown type logs "Unknown light!" and returns null -> "Failed in creating the
  light" -1; SetLight + LightEnable; GUID; register; `mgr+0x28` = light GUID; counters. Returns 0.
- Maps to: `LightRequestManager` (add a light table) + renderer light constants. Confidence D/G. Difficulty M.

### 0x5c (92) `bbg` LightModifyRequest (Java 1538)
- Status: **routed but reported**. Dispatch: `012fe390` [D]; receipt 0xda.
- Senders: same as cyi. Fields: as cyi without AssignGUID/LightType; mask `buY` LightModifyRequestType **+0x90** [G].

  | bit | effect |
  |---|---|
  | 1 | must be directional (type 4) else -1; then 0x40 Direction |
  | 2 | must be spot (6) else -1; then 0x40 Direction, 0x80 Position (vtbl+8), 0x100 Range, 0x200 Attenuation, 0x400 Falloff, 0x800 Umbra, 0x1000 Penumbra |
  | 4 | must be point (5) else -1; then 0x80 Position, 0x200 Attenuation, 0x100 Range |
  | 8 | Ambient |
  | 0x10 | Diffuse |
  | 0x20 | Specular |
  | 0x2000 | On |
  | none of 1/2/4 | "Unknown modifylightrequest" logged (bits 8/0x10/0x20/0x2000 already applied) |
- Lookup failure "Could not get the light" -5. Dirty flag `+0x8a` -> re-upload next frame.
- Maps to: `LightRequestManager`. Confidence G (dispatch D). Difficulty S.

### 0x5e (94) `iny` SFSphericalLightMessage = SphericalLightRequest (Java 1539)
- Status: **routed but reported**. Dispatch: `012fe790` [D]; receipt 0xda.
- Senders [J]: SFSpecialEffectSphericalLightAtom, `lyr` SFSphericalLightObject, `uj` (torches, spell glows: inner and
  outer coloured spheres, not D3D lights).
- Fields (native off [G]): LightGUID +0x30, AssignGUID +0x38, mask `iZS` +0x3c [D], InnerColor RGBA +0x40, InnerIntensity
  +0x50, InnerOn +0x54, InnerRadius +0x58, On +0x5c, OuterColorNumber +0x60 (index into the 0x5d palette), OuterOn +0x64,
  OuterRadius +0x68, Position +0x6c, TextureName +0x78.

  | bit | effect |
  |---|---|
  | 1 | create SFSphericalLight (0x118 bytes, type 0x42) with all fields; GUID; register |
  | 2 | delete (`01269a60`; "Could not delete this spherical light") + release GUID |
  | 4 | On; 8 Position; 0x10 InnerRadius; 0x20 OuterRadius (ignored if not finite); 0x40 InnerIntensity; 0x80 InnerColor (`012fde90`); 0x100 TextureName; 0x200 OuterColorNumber; 0x400 OuterOn; 0x800 InnerOn |
- Lookup: "Could not find Light" / "Wrong type of light" -1.
- Maps to: `LightRequestManager` + a spherical-light shading path (point light with inner/outer radius and palette
  colour, LightPalette from 0x5d). Confidence G (dispatch D). Difficulty L (render use of inner/outer/texture unknown).

### 0x169 (361) `iob` SFSplatterLightMessage = SplatterLightRequest (Java 1541)
- Status: **routed but reported**. Dispatch: `012fee00` [D]; receipt 0xda.
- Senders [J]: SFSpecialEffectSplatterLightAtom, `kdq` SFSpecialEffectSplatterManager (light splats projected on
  geometry: fire glow, spell impacts).
- Fields (native off [G]): LightGUID +0x30, AssignGUID +0x38, mask `jaa` +0x3c, ColorNumber +0x40 (0..2), MeshName +0x44,
  On +0x60, Position +0x64, Radius +0x70, Rotation (quat) +0x74, Scale +0x84, StaticColor RGBA +0x90, StaticGeometryOnly
  +0xa0.

  | bit | effect |
  |---|---|
  | 1 | create (0x120 bytes, `013db350`, type 0x44): On, Position, Radius, Rotation, Scale, MeshName, ColorNumber, StaticGeometryOnly |
  | 2 | delete |
  | 0x200 | **global**: StaticColor -> splatter palette entry ColorNumber (globals `016a99b4`, `016a99c4`, `016a99d4`, RGBA each); ColorNumber outside 0..2 -> "ColorNumber MUST be between [0,2]" -1; needs no light |
  | 4 On; 8 Position; 0x10 Rotation; 0x20 ColorNumber; 0x40 Radius; 0x80 Scale; 0x100 StaticGeometryOnly | modify |
- Maps to: `LightRequestManager` + new splatter projector (mesh `MeshName` as projection volume onto static geometry
  only when StaticGeometryOnly). Confidence G. Difficulty L.

### 0x2ae (686) `hqu` VolumetricLightRequest (Java 1542)
- Status: **routed but reported**. Dispatch: `012ff330` [D]; receipt 0xda. No Java sender found [J].
- Fields (native off [G]): LightGUID +0x28, AssignGUID +0x30, HitTexture +0x34, On +0x50, Position +0x54, Rotation
  (quat) +0x60, Scale +0x70 (Vec3; bounding radius = max component), StaticGeometryOnly, VolumeTexture, mask `ivd` +0x9c.
- Bits: 1 create (0x130 bytes, `013db4b0`, type 0x47), 2 delete ("Could not delete this volumetric light"), 4 On,
  8 Position, 0x10 Rotation, 0x20 Scale (`013db4f0`).
- Maps to: `LightRequestManager`; render path unrecovered. Confidence G. Difficulty L (unused by the 1048 Java: can stay a
  stored-but-not-drawn object).

---

## To verify later

1. Relation native layouts: which classes put RelationGUID at +0x28 vs +0x48 (only clc +0x48 is disassembly-proven);
   `hgf` offsets +0x74/+0x8c and the `+0xa0..+0xa8` copy; `lcu` Collider position and the +0x70 GUID seed.
2. Relation flag meanings (1/2/4/8/0x10) and the transform functions `013d9730`, `013d98d0`, `013d9a70`, `012f6b00`
   (order: anchor*delta vs delta*anchor, DeltaPos in anchor or world space); per-frame update order of relations vs
   animation and physics.
3. `clc` bit 0x200 path returning -5; `bxk` bits 0x400 (AxisBinding) and the camera `+0x364` flag.
4. Bone/frame lookup `0135c230` semantics (frame name -> skeleton frame; subset check `0126a030`).
5. Tracer ribbon rendering (blend state, texture, camera facing) and `TracerCreationType` values.
6. `kwa` subset visibility vtbl+0xc4 on animated vs static meshes; Visible propagation to relation children.
7. `hve` mode bits 1..0x80 exact order and pivot handling.
8. `aqo` render box simulation (`013dcf00` and its update), bits 2/4/8/0x1000/0x8000/0x10000.
9. Responses: `bdj` 0xcc vs Java `bxe` expectation for `bqd`; `dsh` deferred answer class; `jtp`/`gx` array meaning;
   `bym` parking algorithm; `dzf` `jpz` fields.
10. Light shading in the shader renderer: how the original effects consume the D3D9 fixed-function lights
    (SetLight/LightEnable) and the spherical/splatter/volumetric light objects; light index allocation limits.
11. Light receipt class: switch rebuild64 `light()` from 0xc1 `aig` to 0xda `jng`; relation/object receipts 0xdd/0xcb.
12. LightType mapping 0 spot / 1 point / 2 directional against Java `afc`/`brk`/`hyj` constants.
