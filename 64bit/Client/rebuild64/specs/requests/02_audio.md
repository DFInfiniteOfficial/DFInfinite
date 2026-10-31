<!-- Assembled 2026-10-24 from read-only research (Claude, coordinator + six research forks). Nothing was built, run or launched. Index and implementation order: rebuild64\REQUEST_SPECS.md. -->

# Group 2: audio requests (engine family 1280 + audio resource requests)

Written 2026-10-24 (Claude, research only, nothing executed). Evidence tags: **[D]** disassembly of the unpatched
`Build\All\Bin\sfmiddleware_backup_pre_borderless.dll` (`mw`, base 0x00A30000) via `rebuild64/tools/disasm.py`;
**[G]** Ghidra pseudocode `Source\native\sfmiddleware\functions`; **[J]** decompiled Java `Source\java_1048debug`;
**[F]** FMOD Ex 4.24 documented/public-header behaviour (not proven in this binary); **[I]** inferred.

FMOD wrapper identities (`FUN_0144xxxx`, the statically linked FMOD C API) are assigned from argument shapes, call
order (the init sequence is the stock FMOD Ex sample sequence) and the error strings around them: **[I, high]**. The
values passed to them are [D]/[G].

## Audio subsystem

### A. Objects (native, all owned by the scene, keyed by the request header GUID `fVT` = original `AudioGUID`)

| Object | vtbl / type id (vtbl[1]) | Size | Created by | Key fields (x86 offsets, for reading the binary only) |
|---|---|---|---|---|
| SFAudioRenderSound (cached sample) | 0160e734 | 0x50 | resource cache `01299d20`/`01299e90` -> `01299790` (2D) / `012998f0` (3D) | +0x0c refcount, +0x34 FMOD `Sound*`, +0x38 default frequency (read by 2D relative-frequency) |
| SF2DAudio | 0161f4fc / **0x19** | 0xa8 | XML `ObjectType="2DAUDIO"` via 0x138 (`0129a4a0`, ctor `0136cd70`) | common audio part (below) + +0x90/+0x91/+0x92 EnableModifyFrequency/Pan/Volume, +0x94 modify mask (4 freq, 2 pan, 1 vol), +0x98 Frequency, +0x9c Pan, +0xa0 Volume |
| SF3DAudio | 0160e720 / **0x1a** | ? | XML `3DAUDIO` via 0x138 (`0129a510`) | +0x44 sphere-tree node, +0x94 MaxDistance, +0x98 MinDistance, +0x9c..+0xa4 Position, +0xa8 InsideConeAngle (int deg), +0xac OutsideConeAngle, +0xb0..+0xb8 ConeOrientation, +0xbc ConeOutsideVolume (int %), +0xc0..+0xc8 Velocity, +0xcc change mask (1 max/rolloff, 2 min, 4 pos, 8 cone angles, 0x10 cone orient, 0x20 cone vol, 0x40 vel, 0x80 rolloff), +0xd4 RollOffType |
| SFOggAudio | 0161f510 / **0x1b** | 0xd0 | 0x6c `ifu` bit 1 (ctor `0136ceb0`) | +0x80 AudioGUID, +0x90 ResourceName, +0xac name-set flag, +0xb0 FadeTargetVolume, +0xb4 FadeTime, +0xb8 fade start time (s), +0xbc fade start volume, +0xc0/+0xc1 fade-pending flags, +0xc8 FMOD stream `Sound*`, +0xcc `Channel*` |
| SFMicrophone (listener) | 0160964c | 0x118 | 0x126 `kge` bit 1 (ctor `0127ca90`) | +0x84 Active, +0x88 GUID, +0x90 Muted, +0x94 MinDeltaPosChange, +0x98..+0xa0 position, +0xa4 ListenRadius, +0xa8 MaxNumberOfSounds, +0xbc Velocity, +0xc8 OrientationFront, +0xd4 OrientationTop, +0xe0 DistanceFactor, +0xe4 RollOffFactor, +0xe8 DopplerFactor, +0xec volume-dirty, +0xf0 MicrophoneVolume (default 1.0), +0xf4 change mask |

Common audio-object part (SFAudioObject, `01232a70`): +0x10 dirty, +0x48 FMOD `Channel*`, +0x4c identity token
(stored as channel user data; a channel is "ours" only while `getUserData` returns it, `01232c40`), +0x50 name,
+0x6c SFAudioRenderSound*, +0x74 play-request time (game clock seconds, `DAT_019a0d78+8`), +0x78 command-pending,
+0x79 Play, +0x7a Stop, +0x7b Restart, +0x88 Loop. vtbl[2] `01232ca0` clears +0x10/+0x78/+0x79/+0x7a/+0x7b after
each render. [D for the offsets used in the handlers below, G for the rest]

### B. Lifecycle

1. **2D/3D sound** (all Java users): Java sends resource request **0x138 `byn`** (XMLFilename relative to
   `dfdata/xml/`, e.g. `audio/...xml`; RequestType 1, ActionType 2, Preload true, ObjectGUID = its own GUID) [J].
   Native parses `<SoundInformation ObjectType="2DAUDIO|3DAUDIO" FileName=...>`, creates the object, copies the
   3D parameters, preloads the sample, answers **0x139 `ll`** (cW, rY = length in ms) and hands the object to the scene
   [G `01235c90`]. Java (`SFSpecialEffectAudioAtom.receiveResourceResponse`) on `ll` with result 0 forwards
   `rY/1000` s as the effect duration and, when `AutoStartPlayWhenAssembled` (default true), sends **0x69 `aec`**
   Play [J]. Later changes: **0x68 `dcl`** (3D params), **0x69 `aec`** (play/stop/restart/loop), **0x135 `awh`**
   delete. 0x136 `hsw` (2D freq/pan/vol) exists but has no Java sender [J grep].
2. **Ogg stream** (music/ambience/weather): **0x6c `ifu`** creates (bit 1), starts (bit 2), fades (bit 8), stops
   (bit 4); deleted by **0x135 `awh`** [J `aih`, `bmy`, `mz`].
3. **Listener**: **0x126 `kge`** creates the microphone (Java `ezy`: Active, Doppler 0.0, RollOff 1.0, Distance 1.0,
   Top (0,1,0), Front (0,0,1), Velocity 0, MaxNumberOfSounds 128, ListenRadius 150, MinDeltaPosChange 1.0) [J],
   then `ezy` sends relation **0x128 `kyl`** (MicrophoneToCameraPositionalRelation, relation type 0xb, DeltaPos
   (0,0.2,-0.2), identity rotation) so the listener follows the camera (relation group, `01309a10` [G]).
   **0x6b `ixq`** changes it (master volume from `laj` bit 0x400, max sounds 8..512 bit 0x80; admin chat commands
   `audio_dopplerfactor/rollofffactor/distancefactor/max_number_of_sounds/listen_radius/min_deltapos_change` in
   `fxm` with defaults 0/1/1/256/350/1) [J].
4. Unhandled/unused: base `hrv` 0x6a (logged "Unknown Audio Request"), `btv` 0x14f (deprecated, logged, receipt
   result 0), `aci` 0xb2 (no case in the resource dispatcher `01234590` -> "Unknown RenderResourceRequest!", no
   response) [G].

### C. FMOD initialisation (`0124a2f0`, SFDSRender.cpp) [D args via G, F identities]

| Step | Call | Values |
|---|---|---|
| 1 | Memory_Initialize | custom alloc/realloc/free callbacks, all types |
| 2 | System_Create | -> `DAT_019a0d84+0xc` on success |
| 3 | setFileSystem | open/close/read/seek callbacks (archive/dfdata reader), blockalign **0x200000** |
| 4 | getVersion | must be **>= 0x00042408** ("FMOD VERSION WRONG!") |
| 5 | getNumDrivers | 0 -> setOutput(**2 = NOSOUND**) |
| 6 | getDriverCaps(0) -> setSpeakerMode(driver mode); caps & 2 (HARDWARE_EMULATED) -> setDSPBufferSize(1024, 10) |
| 7 | getDriverInfo(0); name contains "SigmaTel" -> setSoftwareFormat(48000, PCMFLOAT, 0, 0, LINEAR) |
| 8 | `01446a20(sys, 64)` (setSoftwareChannels(64) [I]); setDSPBufferSize(**1536, 6**) (overrides step 6) |
| 9 | init(**1000** virtual channels, flags **0x80** (=FMOD_INIT_VOL0_BECOMES_VIRTUAL [F]), 0); on 0x3a (ERR_OUTPUT_CREATEBUFFER) setSpeakerMode(STEREO) and init again |
| 10 | set3DSettings(doppler **1.0**, distance factor **1.0**, rolloff scale **1.0**) - the **only** call; never changed later |

Sound creation modes [D constants]: 2D sample `createSound(name, 0x2000008)` = FMOD_2D | IGNORETAGS; 3D sample
`createSound(name, 0x2000050)` = FMOD_3D | SOFTWARE | IGNORETAGS (default log rolloff); Ogg
`createStream("audio/"+ResourceName, 0x202008a)` = LOOP_NORMAL | 2D | CREATESTREAM | UNIQUE | IGNORETAGS. Samples
are fully decoded/loaded (no streaming) and cached by file name with a refcount (`01299d20`). Paths are relative to
dfdata (`audio/...`); a literal "c:\dfdata\audio\" string exists (cache prefix [I]).

Channel groups (`012cac10`): "3D LYDER" (all 3D channels) and "2D LYDER" (all 2D channels), created lazily on the
first render frame. Ogg channels are in **no** group (master group).

### D. Per-frame render (`012cac10`, called per scene audio frame from `0121b1f0`; frame data built in `01232020`)

Precondition: an active microphone exists (`scene+0x1a0`) and its Muted byte (+0x90) is 0; otherwise nothing is
rendered **and System::update is not called** [G].

1. **Listener** (`012cae10`): `set3DListenerAttributes(0, pos = mic position (vtbl+0x10), vel = NULL, forward =
   OrientationFront, up = OrientationTop)`. Listener velocity is never passed [D/G]. If the volume-dirty byte is
   set: `ChannelGroup::setVolume(2D group, MicrophoneVolume)` and the same for the 3D group; clear dirty.
2. **2D list** (`012caf20`, scene+0x130): see 0x69 below. Play: if not playing -> `playSound(FREE, sound,
   paused=false)`, setUserData(token), setChannelGroup(2D); if playing -> `setPosition(0, MS)` (restart).
   Then loop count: Loop -> setLoopCount(-1) if not already -1; not Loop -> setLoopCount(0) if not 0. Stop ->
   `Channel::stop`. Restart (bit 4) while playing -> setPosition(0, MS). Not dirty: poll `isPlaying`; finished ->
   drop the channel handle.
3. **Ogg list** (`012cb580`, scene+0x13c): fades and (re)starts, see 0x6c.
4. **Hearable 3D vector** (`012cb130`): built by `0126a4c0` = sphere-tree query (world+0x154) with the sphere
   (microphone position, **ListenRadius**). Only these 3D objects are rendered this frame; see 0x68/0x69.
   No code consuming MaxNumberOfSounds or MinDeltaPosChange was found [I: unused].
5. `System::update()`.

**3D start rule** (`012cb130`) [D for the arithmetic]: on a pending Play, `getMode(sound)`; not Loop:
`offsetMs = int((now - playRequestTime) * 1000.0)`, `offsetMs < 200 -> 0`; sound mode loop bit is forced to
LOOP_OFF / LOOP_NORMAL to match Loop. The channel is started only if `Loop || offsetMs < lengthMs`; start =
`playSound(FREE, paused=false)`, setUserData, setChannelGroup(3D), `set3DAttributes(pos, vel=NULL)`,
`setPosition(offsetMs, MS)` and the change mask is OR-ed with 0xc7 so all 3D parameters are re-applied. A Play
on an already playing channel only does `setPosition(offsetMs)`. **A 3D sound outside the listen sphere keeps its
Play pending; when it becomes hearable it starts late at the elapsed offset (or is skipped if already over).**
Channels of objects that leave the sphere are not stopped [I: no stop path found].

**3D parameter application** (only while the channel is ours, then mask := 0):
- mask & 0x80: RollOffType 0 -> `Channel::setMode(FMOD_3D_LOGROLLOFF 0x100000)`, 1 -> `setMode(FMOD_3D_LINEARROLLOFF
  0x200000)`, other values -> no change; then mask |= 1.
- mask & 3: `set3DMinMaxDistance(min = MinDistance, max)` with `max = (RollOffType == 1) ? (MaxDistance == min ?
  min + 1 : MaxDistance) : 10000.0` (0x461c4000). **MaxDistance is ignored for log rolloff.**
- mask & 0x38: `set3DConeSettings(inside = float(InsideConeAngle), outside = float(OutsideConeAngle), outsideVolume
  = ConeOutsideVolume * 0.01)` and `set3DConeOrientation(ConeOrientation)`.
- Position changes go straight to `set3DAttributes(pos, NULL)` (`0129bde0`) and move the sphere-tree node.
- Velocity (mask 0x40) is stored but never passed to FMOD -> **no Doppler anywhere** (listener and channel
  velocities stay 0, so the global doppler 1.0 has no effect) [D].
- The microphone's DistanceFactor/RollOffFactor/DopplerFactor are stored but **never applied** (set3DSettings is
  only called at init) [D: single call site of `01446bd0`].

### E. What a non-FMOD x64 replacement must reproduce (e.g. XAudio2 + X3DAudio-free custom panning + stb_vorbis)

Gain model (all linear amplitude, FMOD volume 0..1):
- `outGain = channelVolume(1.0 for 2D/3D samples; fade value for Ogg) * groupVolume (MicrophoneVolume for 2D/3D;
  1.0 for Ogg) * distanceGain(3D) * coneGain(3D)`.
- **Log rolloff** (RollOffType 0, default, rolloff scale 1) [F]: `d <= min -> 1`; `d > min -> min / (min + 1.0*(d -
  min))` = `min/d`, evaluated with d clamped to max = 10000 (so effectively `min/d` everywhere audible).
- **Linear rolloff** (RollOffType 1) [F]: `d <= min -> 1`; `d >= max -> 0`; else `(max - d)/(max - min)`.
- **Cone** [F]: angle = angle between ConeOrientation (in the sound's frame; FMOD treats it as world-space for
  3D channels) and the direction sound->listener; `a <= inside/2 -> 1`; `a >= outside/2 -> outsideVolume`; linear
  in between. Inside 0 / outside 360 / outsideVolume 1 = omni (defaults [F]).
- **Panning** [F]: FMOD software 3D panning by the listener-relative direction to the driver speaker mode (stereo:
  constant-power pan from the azimuth; FMOD Ex also applies no HRTF here since FMOD_INIT_SOFTWARE_HRTF is not set).
  Left-handed coordinates (FMOD default; FMOD_INIT_3D_RIGHTHANDED not set) - the same convention as the D3D9 scene.
- No Doppler, no reverb, no occlusion (FMOD_INIT_SOFTWARE_OCCLUSION not set; geometry API unused) [D: no calls].
- Voice limit: 1000 virtual / 64 real software channels [I], VOL0_BECOMES_VIRTUAL: inaudible voices are culled
  (keep their position/time). A replacement may simply cap at 64 real voices by audibility.
- Ogg fade: per frame `if now < start + T: f = clamp((start + T - now) / T, 0, 1); vol = (startVol - target) * f +
  target` else set target if different. FadeTime 0 = immediate.
- Sample formats to decode (5,965 `.wav` under `dfdata\audio`): PCM 16-bit mono 44.1 kHz (4,497), 22.05 kHz (576),
  32 kHz (356), 48 kHz (148), 11.025 kHz (143), 16 kHz (68); 16-bit stereo 44.1 kHz (127), 8 kHz (1); **24-bit mono
  48 kHz (38)**; 8-bit mono 22.05/11.025/16 kHz (10); one file unparsable. 107 `.ogg` (ambience 89, dfui\loading 7,
  environmental 6, weather 5). 396 descriptors `xml\audio\*.xml`: 373 `SoundInformation` (367 `3DAUDIO`, 6 `2DAUDIO`),
  attributes only `ObjectType` and `FileName` (no volume/distance in the XML: all 3D parameters come from requests).
- Frequency for 2D: FMOD's per-sound default (file sample rate) - only matters for `hsw`, which is never applied.

### F. Receipt rule (all audio requests, `0131a8e0`) [G]

- Receipt (`awP`, header +0x20) set -> always send response **0xdc** (Java `eht`, family 1280 base response):
  `ada` = RequestingObjectGUID, **`ckF` = 0** (the audio manager never sets an engine GUID), `pt` = request GUID,
  `cW` = handler result.
- Else ConditionalReceipt (`jse`, +0x10) and result != 0 -> same response.
- Else nothing. All Java audio senders leave both flags false (`ey(false)`, `mP(false)`) [J], so receipts do not
  occur in practice.
- Unknown ids (0x6a) and dispatch failures are logged without a receipt.

Rebuild target: new `native\middleware\mw_audio.hpp/.cpp` (AudioModule: objects, request handlers, receipts,
per-frame render), `native\middleware\audio_backend_xaudio2.*` (device, voices, submix "2D"/"3D" groups,
3D gain/pan math of section E), an Ogg decoder (stb_vorbis or libvorbisfile, vendored under rebuild64) and a WAV
reader (PCM 8/16/24). Inputs from `mw_engine.cpp` (ids 0x68/0x69/0x6b/0x6c/0x126/0x135/0x136/0x14f and the
resource id 0x138), the listener pose from the relation module (0x128 kyl) or, until relations exist, the scene
camera. Document it as a behavioural substitute for FMOD Ex 4.24.

---

### 0x68 (104) `dcl` SF3DAudioRequest (Java id 1283, Java name SFAudio3DRequestMessage)
- Status in rebuild64: unhandled (counted per id). Dispatch: `0131a9e0` -> `0131add0(mgr, req)` [D]; receipt
  `0131a8e0`; response 0xdc only per section F.
- Sender: `SFSpecialEffectAudio3DAtom.updateObject` with its ChangeFlags as the mask (1 max, 2 min, 4 position, 8
  cone angles, 0x10 cone orientation, 0x20 cone outside volume, 0x40 velocity, 0x80 Mode, 0x100 RollOffType); the
  creation values go through 0x138 instead [J].
- Fields (native offsets proven by the handler disassembly [D]):

| # | Java | original name | type | mask bit | native off | meaning |
|---|---|---|---|---|---|---|
| h | fVT | AudioGUID | SFGUID (header) | - | +0x28 | target 3D audio object |
| 3 | eop | SF3DAudioRequestType | int | - | +0x30 | modify mask |
| 4 | ConeOrientation | ConeOrientation | Vec3 | 0x10 | +0x34 | cone axis -> obj+0xb0, mask 0x10 |
| 5 | ConeOutsideVolume | ConeOutsideVolume | long (int64) | 0x20 | +0x40 | percent; clamped: <0 -> 0, >100 -> 100 (`0129bf70`), -> obj+0xbc; applied as value*0.01 |
| 6 | InsideConeAngle | InsideConeAngle | int | 8 | +0x48 | degrees, clamped 0..360 (`0129bef0`) |
| 7 | MaxDistance | MaxDistance | float | 1 | +0x4c | metres; stored only (no dirty/mask bit!) - used at the next min/rolloff change and only for linear rolloff |
| 8 | MinDistance | MinDistance | float | 2 | +0x50 | metres; mask 2 -> set3DMinMaxDistance |
| 9 | eoq | Mode | long | 0x80 | +0x58 | **ignored by the handler** |
| 10 | OutsideConeAngle | OutsideConeAngle | int | 8 | +0x60 | degrees, clamped 0..360 |
| 11 | Position | Position | Vec3 | 4 | +0x64 | world position: immediate set3DAttributes + sphere-tree move (`012eb4a0`) |
| 12 | ctA | RollOffType | int | 0x100 | +0x70 | 0 log, 1 linear, else unchanged; obj mask 0x80 |
| 13 | Vt | Velocity | Vec3 | 0x40 | +0x74 | stored (obj+0xc0), never sent to the mixer |

- Handler: (1) look up `fVT` in the scene object map; missing or no object -> log "could not find the 3DAudio", -5.
  (2) type != 0x1a -> log "...not a 3D audio!", -5. (3) apply the bits above, set obj dirty and obj change mask.
  (4) return 0. The audible effect happens in the render (section D).
- Maps to `mw_audio` Audio3D::modify + render. Confidence **D** (handler fully disassembled; FMOD meaning F).
  Difficulty **M** (needs the 3D gain/pan model and the hearable sphere).

### 0x69 (105) `aec` SFAudioPlayRequest (Java id 1281)
- Status: unhandled. Dispatch `0131a9e0` -> `0131ad40` (req in EDI) [D]; receipt `0131a8e0`.
- Senders: `SFSpecialEffectAudioAtom` (play 1, stop 2, stopAndReset 2, 2D replay 5), `mz` (1, loop false), `hxx`,
  `ljp` [J]. AudioPlayRequestType bits: 1 Play, 2 Stop, 4 Restart, 8 SetLoop.

| # | Java | original name | type | mask bit | native off | meaning |
|---|---|---|---|---|---|---|
| h | fVT | AudioGUID | SFGUID | - | +0x28 | 2D or 3D audio object (any audio type; not type-checked) |
| 0 | amL | AudioPlayRequestType | int | - | +0x30 | command bits |
| 4 | amM | Loop | bool | 8 | +0x34 | new Loop value (obj+0x88) |

- Handler [G]: lookup (missing -> -5). Bit 1: playRequestTime = game clock now, pending=1, Play=1, Stop=0,
  dirty. Bit 2: pending, Play=0, Stop=1. Bit 4: pending, Restart=1. Bit 8: pending, Loop = amM. Returns 0. The
  render executes it (2D immediately; 3D when hearable, with the late-start rule). Ogg objects accept the bits but
  their render ignores them [I].
- Maps to `mw_audio` AudioObject::command. Confidence **G** (simple, consistent with the renders [D]). Difficulty **S**.

### 0x6a (106) `hrv` SFAudioRequest base (Java id 1280)
- Abstract base: header `fVT` AudioGUID, payload jse/GUID/awP only (the skeleton's reflection names for this class
  are wrong). No case in `0131a9e0` -> "Unknown Audio Request: " log, no receipt [D]. Never sent [J: no sender].
- Maps to: log + count. Confidence D. Difficulty S.

### 0x6b (107) `ixq` MicrophoneModifyRequest (Java id 1284)
- Status: unhandled. Dispatch -> `0131b4c0` (req in ECX) [D].
- Senders: `ezy.i()` (mask 0x18 position + rotation), `laj` (0x400 master volume 0..1 = setting/100; 0x80 max
  sounds 8..512), `fxm` admin commands (1/2/4/0x80/0x200/0x100), `hmw`; `fxm/hmw/laj` address the well-known GUID
  `bvd.cWZ` [J].

| # | Java | original name | type | mask bit | native off | meaning |
|---|---|---|---|---|---|---|
| h | fVT | AudioGUID | SFGUID | - | +0x28 | microphone GUID |
| 2 | jlH | MicrophoneModifyRequestType | int | - | +0x30 | mask |
| 3 | jlI | MicrophoneVolume | float | 0x400 (unconditional on the wire) | +0x34 | master volume 0..1; applied only if different -> group volumes |
| 5 | fTk | DistanceFactor | float | 4 | +0x38 | stored, unused |
| 6 | fTi | DopplerFactor | float | 1 | +0x3c | stored, unused |
| 7 | fTn | MaxNumberOfSounds | int | 0x80 | +0x40 | stored, no consumer found |
| 8 | fTo | MicrophoneListenRadius | float | 0x200 | +0x44 | radius of the hearable sphere query |
| 9 | fTp | MinDeltaPosChange | float | 0x100 | +0x48 | stored, no consumer found |
| 10 | Position | Position | Vec3 | 0x10 | +0x4c | via mic vtbl+0xc (SFPositionObject set) |
| 11 | fTj | RollOffFactor | float | 2 | +0x58 | stored, unused |
| 12 | Rotation | Rotation | Vec3 (euler) | 8 | +0x5c | **front := TransformNormal(front, RotationY(Rotation.y))** - cumulative yaw on the current front vector [D] |
| 13 | Vt | Velocity | Vec3 | 0x20 | +0x68 | stored, unused |

- Handler [D/G]: target = active microphone (scene+0x1a0); if none, or its GUID differs from `fVT`, look `fVT` up
  (missing -> -5, logged "Could not find the microphone.ACtive != thisguid." in the second case). Apply bits; return 0.
- Maps to `mw_audio` Microphone::modify. Confidence **D** (volume/rotation disassembled), unused-field claims I.
  Difficulty **S**.

### 0x6c (108) `ifu` OggAudioRequest (Java id 1282)
- Status: unhandled. Dispatch -> `0131b080(mgr, req)` [D].
- Senders: `aih` SFAmbienceSound (create+start 3 with target = musicVolume/100 (default 20 -> 0.2), FadeTime 3.0 s;
  later 8 fade / 4 stop / 2 start; track change = awh delete + new create), `bmy` SFEnvironmentAudioObject2
  (11 = create+start+fade, then 8 fades with FadeTime 0.1 s, steps limited to +-0.08 per update), `mz` (1 only) [J].
  OggAudioRequestType bits: 1 Create, 2 Start (fade in from 0), 4 Stop (fade to 0), 8 Fade.

| # | Java | original name | type | mask bit | native off | meaning |
|---|---|---|---|---|---|---|
| h | fVT | AudioGUID | SFGUID | - | +0x28 | new/target Ogg object GUID |
| 2 | iOs | OggAudioRequestType | int | - | +0x30 | command bits |
| 4 | iOt | FadeTargetVolume | float | 2/8 | +0x34 | 0..1 |
| 5 | aAE | FadeTime | float | 2/4/8 | +0x38 | seconds |
| 6 | ResourceName | ResourceName | string | 1 | +0x3c | path under `dfdata/audio/` (e.g. `ambience/adagio fairissisimo.ogg`) |

- Handler [D create part, G rest]: (1) bit 1: new SFOggAudio, GUID = fVT, ResourceName copied (+0x90 and the
  common name), register in the scene Ogg list (`0126a060`); no file is opened yet. (2) look `fVT` up: missing ->
  -5; type != 0x1b -> "Not an OggAudio object", -2. (3) bits 2 and 4 together -> "Attempted to Start and Stop", -2.
  (4) bit 2: target = FadeTargetVolume, time = FadeTime, fade-pending, Play pending (time stamp). (5) bit 8:
  target/time only. (6) bit 4: target 0, time = FadeTime, Stop pending. (7) return 0.
- Render (`012cb580`) [G]: Play -> release any previous stream/channel, `createStream("audio/"+name, LOOP_NORMAL|2D|
  CREATESTREAM|UNIQUE|IGNORETAGS)`, `playSound(FREE, paused=false)`, `014462d0(ch, 0)` (setPaused(false) [I]),
  `setVolume(0)`; fade start = now, start volume = current (0). Stop -> fade start/now, start volume = current, target
  0; **the channel keeps streaming at volume 0 until 0x135 deletes the object** (dtor `0136d030` stops channel,
  releases the stream). Fade -> restart the fade from the current volume. Not dirty -> fade formula (section E).
  Ogg streams always loop; they bypass the 2D/3D groups (master volume does not apply; Java scales the target).
- Maps to `mw_audio` OggStream (decoder thread or chunked decode). Confidence **G/D**. Difficulty **M**.

### 0x126 (294) `kge` MicrophoneCreateRequest (Java id 1285)
- Status: unhandled. Dispatch -> `0131b6a0` (req in ECX) [D].
- Sender: `ezy.aLv()` with RequestType 1 and the defaults listed in B.3 [J].

| # | Java | original name | type | native off | meaning |
|---|---|---|---|---|---|
| h | fVT | AudioGUID | SFGUID | +0x28 | microphone GUID |
| 0 | Active | Active | bool | +0x30 | true -> becomes the active listener (scene+0x1a0) |
| 2 | fTk | DistanceFactor | float | +0x34 | stored |
| 3 | fTi | DopplerFactor | float | +0x38 | stored |
| 5 | fTn | MaxNumberOfSounds | int | +0x3c | stored |
| 6 | kqJ | MicrophoneCreateRequestType | int | +0x40 | bit 1 = create (only bit) |
| 7 | fTo | MicrophoneListenRadius | float | +0x44 | hearable radius (m) |
| 8 | fTp | MinDeltaPosChange | float | +0x48 | stored |
| 9 | fTm | OrientationFront | Vec3 | +0x4c | listener forward |
| 10 | fTl | OrientationTop | Vec3 | +0x58 | listener up |
| 11 | Position | Position | Vec3 | +0x64 | via vtbl+0xc |
| 13 | fTj | RollOffFactor | float | +0x70 | stored |
| 14 | Vt | Velocity | Vec3 | +0x74 | stored |

- Handler [G]: bit 1 -> new SFMicrophone (0x118), copy all fields (MicrophoneVolume stays 1.0, not dirty), insert
  into the scene map by GUID (`0126ed30`), Active -> scene+0x1a0 = it. Always returns 0 (no duplicate check).
- Maps to `mw_audio` Microphone. Confidence **G** (offsets agree with the [I] layout and the 0x6b handler [D]).
  Difficulty **S**.

### 0x135 (309) `awh` SFAudioLifeRequest (Java id 1287)
- Status: unhandled. Dispatch -> `0131bd20(mgr, req)` [D].
- Senders: audio atoms `cleanUp` (only if ResourceAssembledOK), `aih`, `bmy`, `lob`; always type 1 [J].

| # | Java | original name | type | native off | meaning |
|---|---|---|---|---|---|
| h | fVT | AudioGUID | SFGUID | +0x28 | object to delete |
| 0 | bmG | AudioLifeRequestType | int | +0x30 | bit 1 = delete |

- Handler [G]: bit 1 -> `0126a3c0(scene, guid)`: missing -> -1 (logged "Could not delete this audioobject", returned);
  else remove from its list (2D/Ogg list; 3D: sphere tree + hearable bookkeeping, release the sample ref, stop
  channel), remove positional relations of the object (`01278d10`), drop the resource cache reference, erase from
  the map, destroy (Ogg dtor stops/releases its stream). Then release the GUID in the GUID service (vtbl+8). 0.
  Microphones are scene objects too, but no Java sender deletes them [J].
- Maps to `mw_audio` destroy. Confidence **G**. Difficulty **S**.

### 0x136 (310) `hsw` SF2DAudioRequest (Java id 1280 per the request table)
- Status: unhandled. Dispatch -> `0131b850(mgr, req)` [D]. **No Java sender** [J].

| # | Java | original name | type | mask bit | native off | meaning |
|---|---|---|---|---|---|---|
| h | fVT | AudioGUID | SFGUID | - | +0x28 | 2D object |
| 3 | iyK | SF2DAudioRequestType | int | - | +0x30 | 1 set frequency, 2 frequency relative to the sample's default, 4 pan, 8 volume, 0x10 reset frequency, 0x40 reset pan, 0x20 reset volume |
| 4 | Frequency | Frequency | int | 1/2 | +0x34 | Hz (absolute, or delta added to SFAudioRenderSound+0x38) |
| 5 | iyL | PanDecibel | long | 4 | +0x38 | low 32 bits stored |
| 6 | iyM | VolumeDecibel | long | 8 | +0x40 | low 32 bits stored |

- Handler [D]: lookup (missing -> -5), type != 0x19 -> -1, a bit whose Enable flag was not set at creation -> -3.
  Values go to obj+0x98/+0x9c/+0xa0 with modify bits 4/2/1. **No FMOD setFrequency/setPan/setVolume call exists in
  the client** (none of those wrappers is referenced by SF code), so the values are never heard [D by absence].
- Maps to `mw_audio` store-only (keep the result codes). Confidence **D**. Difficulty **S**.

### 0x14f (335) `btv` AnimationAudioControllerRequest (Java id 1288)
- Status: unhandled. Dispatch: inline case in `0131a9e0` [G]: logs "SFAnimationAudioControllerRequest is DEPRECATED!"
  and calls the receipt with result 0 (receipt only if Receipt is set). Sender `SFSpecialEffectAnimationAudio_todel`
  (dead) [J]. Fields (Subset, ASPVector `fcg[]`, Active, AnimatedObjectGUID) are ignored.
- Maps to: log + receipt(0). Confidence G. Difficulty S.

---

## Appendix: audio resource requests (root 179) and the response Java waits for

### 0x138 (312) `byn` SFResourceAudioAssembleRequest (Java resource request type 14)
- Status: unhandled (resource family; reported). Dispatch: resource dispatcher `01234590` case 0x138 ->
  `01235c90(module, req)` [G]. Response **0x139 `ll`** always for action types 1/2/4 (also on failure).
- Senders: `SFSpecialEffectAudio2DAtom/3DAtom.initialize`, `lob` (object ambient emitters: Play true, Loop true,
  Min/Max from the object's emitter, cones, RollOffType), `bmy` (random one-shots 50 m around the camera: Play true,
  Max 50, Min 50*f, cones 0/360, RollOffType 0), `gqy` factory [J]. Java always uses RequestType 1, ActionType 2,
  Preload true.

| Java | original name | type | native off [G] | meaning |
|---|---|---|---|---|
| ada | RequestingObjectGUID | SFGUID | +0x00 | echoed in the response |
| ConeOrientation | ConeOrientation | Vec3 | +0x3c | 3D only |
| ConeOutsideVolume | ConeOutsideVolume | long | +0x48 | percent, clamped 0..100 |
| EnableModifyFrequency / Pan / Volume | same | bool x3 | +0x50/+0x51/+0x52 | 2D only (gate `hsw`) |
| InsideConeAngle | InsideConeAngle | int | +0x54 | 3D, not clamped at creation |
| amM | Loop | bool | +0x58 | obj Loop |
| MaxDistance | MaxDistance | float | +0x5c | 3D |
| MinDistance | MinDistance | float | +0x60 | 3D |
| ND | Mode | int | +0x64 | ignored |
| bT | ObjectGUID | SFGUID | +0x68 | audio object GUID (= later `fVT`) |
| OutsideConeAngle | OutsideConeAngle | int | +0x70 | 3D |
| dpx | Play | bool | +0x74 | start immediately (pending Play with time stamp) |
| Position | Position | Vec3 | +0x78 | 3D |
| ajt | Preload | bool | +0x84 | load the sample now; response rY = length ms |
| dpw | ResourceAudioAssembleRequestActionType | int | +0x88 | 1 assemble only, 2 add to scene with ObjectGUID, 4 add with a fresh GUID (returned in `ll.bT`); other -> **no response** |
| dpv | ResourceAudioAssembleRequestType | int | +0x8c | 1 (only value used) |
| ctA | RollOffType | int | +0x90 | 3D |
| Vt | Velocity | Vec3 | +0x94 | 3D (unused by the mixer) |
| aeI | XMLFilename | string | +0xa0 | relative to `dfdata/xml/` |

- Handler [G]: (1) create the `ll` response (ada, bT = ObjectGUID). (2) load the XML (`01259200`); missing -> cW -5,
  rX "Could not find the XMLFile :<name>". (3) `0129a170`: `SoundInformation/@ObjectType` "2DAUDIO" -> SF2DAudio,
  "3DAUDIO" -> SF3DAudio, `@FileName` -> sound file; failure -> cW -5. (4) copy GUID/ada; Play -> pending play
  with the current time; Loop; type fields (2D enable flags; 3D cone/min/max/position/velocity/rolloff with change
  bits). (5) Preload -> load/cached sample (`01299d20`/`01299e90` -> createSound); failure -> object destroyed,
  cW -1, rX message; success -> rY = `Sound::getLength(MS)`. (6) action 2/4 -> hand the object to the scene (4 with a
  new GUID); cW 0; post `ll`.
- Maps to `mw_audio` ResourceAudio::assemble + an XML reader on the dfdata archive (`SFResourceBridge64` logic).
  **Interim value without a mixer:** answering `ll` with cW 0 and the true WAV/OGG length (rY) keeps Java's effect
  durations (`DurationWaiter.receiveAudioDuration`) correct. Confidence **G**. Difficulty **L** (XML, cache, durations,
  object hand-over).

### 0x139 (313) `ll` SFResourceAudioAssembleResponse (resource response type 6, queue root 0xba)
- Fields: header `bT` (ObjectGUID), `ada`; `rY` int = sample length in ms (0 if not preloaded); `rX` string = error
  text; `cW` result (0 ok, -5 XML missing/not assemblable, -1 preload failed) [G `01235c90`, J `SFSpecialEffectAudioAtom`,
  `lob`, `bmy`]. Java: result 0 -> duration = rY/1000 s, optional auto Play (0x69 bit 1). Confidence G. Difficulty S.

### 0xb2 (178) `aci` SFResourceRequest (audio, Java resource type 8)
- Base of `byn` (ObjectGUID, XMLFilename). Sent directly only by `mz` (debug/ambient test path guarded by
  `hip.bqA()/bqz()/bqE()`) [J]. **No case in the resource dispatcher** -> "Unknown RenderResourceRequest!", no
  response [G]. Maps to: log + count (no response). Confidence G. Difficulty S.

Related, owned by other groups: 0x128 `kyl` MicrophoneToCameraPositionalRelation (listener follows the camera,
handler `01309a10`), ObjectToAudioPositionalRelation (3D sound follows an object), `acp` 0x125 configuration bit
65536 UseAudioCache (`fxm` command 6).

## To verify later

1. FMOD wrapper identities `0144xxxx` (setVolume/getVolume/setPaused/setPosition/setChannelGroup/setMode/
   setLoopCount/getLoopCount/setUserData/getUserData/set3DAttributes/set3DMinMaxDistance/set3DConeSettings/
   set3DConeOrientation/createSound/createStream/playSound/createChannelGroup/ChannelGroup::setVolume/
   set3DListenerAttributes/update) against the FMOD Ex 4.24 C API thunk layout; `01446a20` = setSoftwareChannels(64)?;
   `014462d0(ch,0)` meaning; INIT flag 0x80 meaning.
2. Where the 3D audio sphere-tree node radius comes from (MaxDistance? a constant?) and whether channels of 3D
   objects leaving the listen sphere are ever stopped (`0126a4c0`, `012ecb80`, PrevHearAble list).
3. Consumers of MaxNumberOfSounds (+0xa8) and MinDeltaPosChange (+0x94); who sets the microphone Muted byte (+0x90).
4. The per-frame application of the 0x128 MicrophoneToCameraPositionalRelation (listener = camera pose * (DeltaPos,
   DeltaRot)) and of ObjectToAudioPositionalRelation; listener pose when no relation exists.
5. Exact FMOD Ex 4.24 software panning law, cone angle reference frame and log-rolloff evaluation beyond max distance
   (compare by recording the original client only if the owner allows a run).
6. 0x138 ActionType 1 (object assembled but never inserted: leak or deliberate preload?), and how a non-preloaded
   sample is ever loaded (no lazy load path found).
7. Game clock source `DAT_019a0d78+8` (seconds, double) = the same clock as SFGameTime for the late-start rule.
8. Whether the Ogg render's stream path is resolved by the FMOD file callbacks against the packed archive or the
   unpacked `data\dev\dfdata\audio` (callbacks `0124a010..0124a250`).
9. 24-bit WAV support in FMOD's software mixer path (38 files) and the one unparsable WAV.
