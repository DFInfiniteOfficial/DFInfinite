# Native audio implementation and coverage

Updated 2026-10-25. **Compile-only, not runtime verified and not integrated.** All changes and evidence are under
`C:\DFInfinite64\rebuild64\audio_dev`. No tests, audio executables, client, server or build.ps1 were run. Main
HANDOFF.md and all existing sources outside audio_dev remain untouched under the owner's isolation rule.

This is the current document; it supersedes the initial audio implementation notes. Main spec:
`../specs/requests/02_audio.md`. Original evidence: 64 function disassemblies in `evidence/`, produced with the
existing read-only `tools/disasm.py` against the copied UNPATCHED middleware DLL. `evidence/manifest.json` records
its hash. Ghidra evidence comes from Source/native/sfmiddleware/functions; Java evidence is listed below.

## What changed in this continuation

- Implemented 0x128 microphone-to-camera and 0x137 object-to-audio relation lifecycle, GUIDs, per-frame transforms
  and **0xdd relation receipts**. Host callbacks now resolve real world objects and cameras; no scene-camera
  fallback is installed by the integration script. Source/target removal unlinks relations. A camera read-only
  lookup is supplied in patched copies, so it can resolve the requested GUID rather than whichever camera is active.
- Recovered SFGUIDClientServer: allocation is seed-copy (0120d910), release is no-op RET4 (0125cd30). Scripted
  callbacks use those exact functions, replacing the guessed world-local allocator and empty placeholders.
- Corrected MinDeltaPosChange: audible position is immediate, hearing-query position has a strict movement
  threshold (0127cd00). Corrected hearability to overlap microphone and emitter spheres; emitter radius is the
  MaxDistance at insertion (012eb380). Max-only later writes do not update it (012eca60 only moves center).
- Implemented common 0x69 Play/Stop for Ogg after direct proof in 012cb580; Restart/Loop remain unused by its
  render. Fades start on the dirty command frame and evaluate on subsequent clean frames with float arithmetic.
- Recovered the FMOD distance/cone evaluation in 01447190 and argument validation in 01449d70/01448b80/01448c00:
  invalid min/max ranges retain the previous mixer state; cone vectors remain raw, not silently normalized.
- Traced the allegedly unpause wrapper: 014462d0 calls 0144ba90, which bounds a priority 0..256; 0144b930 uses
  priority*1001-audibility*1000+1000 for scheduling. Music's priority0 is real, not a guessed special case.
- Traced cache writer 0x125: Java sends afq65536, but 01287cd0 has no such branch. It is a deliberate native no-op;
  tryDispatch consumes only the audio-only flag and leaves unrelated configuration bits for other managers.

## Coverage: every specified request and field

**Implemented** means there is an explicit original-compatible request/field path, including deliberately stored
or ignored fields. **Partial** would mean a specified handler/field is absent or replaced by a TODO. **Missing**
would mean no path. No specified request/field remains partial or missing after this pass. Mixer substitutions and
unproved whole-system behavior are separately marked below; a coverage row is not a claim of acoustic equivalence.
The old brief had incorrect/inferred details, corrected by binary evidence in this document.

| Request/class | Status | Implementation and evidence |
|---|---|---|
| 0x68 | Implemented | modify3D; 0131add0, 0129bde0, 012cb130 |
| 0x69 | Implemented | command + sample/Ogg render; 0131ad40, 012caf20, 012cb130, 012cb580 |
| 0x6a | Implemented | unknown base: no response; 0131a9e0 |
| 0x6b | Implemented | modifyMic + microphonePosition; 0131b4c0, 0127cd00 |
| 0x6c | Implemented | ogg + float fade render; 0131b080, 012cb580 |
| 0x126 | Implemented | createMic; 0131b6a0 |
| 0x135 | Implemented | life + relation/GUID unlink; 0131bd20, 0126a3c0 |
| 0x136 | Implemented | modify2D, store-only as original; 0131b850 |
| 0x14f | Implemented | deprecated log/result 0, payload ignored; 0131a9e0 |
| 0xb2 | Implemented | unknown resource base: no response; 01234590 |
| 0x138 | Implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x139 | Implemented | actual preloaded duration in outgoing response; 01235c90 / Java DurationWaiter |

Common receipt fields are repeated where applicable. Header AudioGUID=fVT, requesting GUID=ada.

| Request | Field | Status | Behavior / evidence |
|---|---|---|---|
| 0x68 | `fVT` | implemented | Target GUID lookup; missing/wrong-type result follows this request family. |
| 0x68 | `eop` | implemented | modify3D; 0131add0, 0129bde0, 012cb130 |
| 0x68 | `ConeOrientation` | implemented | modify3D; 0131add0, 0129bde0, 012cb130 |
| 0x68 | `ConeOutsideVolume` | implemented | modify3D; 0131add0, 0129bde0, 012cb130 |
| 0x68 | `InsideConeAngle` | implemented | modify3D; 0131add0, 0129bde0, 012cb130 |
| 0x68 | `MaxDistance` | implemented | Stored only; initial value also supplies sphere-node radius. Later max-only writes do not change node radius or mixer range. |
| 0x68 | `MinDistance` | implemented | modify3D; 0131add0, 0129bde0, 012cb130 |
| 0x68 | `eoq` | implemented | Mode intentionally ignored by original handler. |
| 0x68 | `OutsideConeAngle` | implemented | modify3D; 0131add0, 0129bde0, 012cb130 |
| 0x68 | `Position` | implemented | modify3D; 0131add0, 0129bde0, 012cb130 |
| 0x68 | `ctA` | implemented | Any value is stored; 0/1 change mode, other values retain mixer mode but use non-linear max=10000 selection. |
| 0x68 | `Vt` | implemented | Stored only; never supplies mixer Doppler. |
| 0x68 | `ada (RequestingObjectGUID)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x68 | `GUID (request identity)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x68 | `jse (ConditionalReceipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x68 | `awP (Receipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x69 | `fVT` | implemented | Target GUID lookup; missing/wrong-type result follows this request family. |
| 0x69 | `amL` | implemented | Play/Stop/Restart/SetLoop; common Play and Stop also drive Ogg, proved 012cb6e2/012cb723. |
| 0x69 | `amM` | implemented | Desired loop stored; latched on a hearable sample frame; Ogg always loops. |
| 0x69 | `ada (RequestingObjectGUID)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x69 | `GUID (request identity)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x69 | `jse (ConditionalReceipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x69 | `awP (Receipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x6a | `fVT` | implemented | Deliberately ignored: original dispatcher has no concrete handler; log/count and no receipt/response. |
| 0x6a | `jse` | implemented | Deliberately ignored: original dispatcher has no concrete handler; log/count and no receipt/response. |
| 0x6a | `GUID` | implemented | Deliberately ignored: original dispatcher has no concrete handler; log/count and no receipt/response. |
| 0x6a | `awP` | implemented | Deliberately ignored: original dispatcher has no concrete handler; log/count and no receipt/response. |
| 0x6a | `ada (RequestingObjectGUID)` | implemented | Deliberately ignored: original dispatcher has no concrete handler; log/count and no receipt/response. |
| 0x6b | `fVT` | implemented | Target GUID lookup; missing/wrong-type result follows this request family. |
| 0x6b | `jlH` | implemented | modifyMic + microphonePosition; 0131b4c0, 0127cd00 |
| 0x6b | `jlI` | implemented | modifyMic + microphonePosition; 0131b4c0, 0127cd00 |
| 0x6b | `fTk` | implemented | Stored by native request, no mixer consumer in traced client; do not invent a Doppler/factor/channel-limit writer. |
| 0x6b | `fTi` | implemented | Stored by native request, no mixer consumer in traced client; do not invent a Doppler/factor/channel-limit writer. |
| 0x6b | `fTn` | implemented | Stored by native request, no mixer consumer in traced client; do not invent a Doppler/factor/channel-limit writer. |
| 0x6b | `fTo` | implemented | modifyMic + microphonePosition; 0131b4c0, 0127cd00 |
| 0x6b | `fTp` | implemented | Consumed by actual position setter: query center only changes when movement exceeds MinDeltaPosChange. |
| 0x6b | `Position` | implemented | Audible listener pose updates immediately; query center uses strict distance > minDelta. |
| 0x6b | `fTj` | implemented | Stored by native request, no mixer consumer in traced client; do not invent a Doppler/factor/channel-limit writer. |
| 0x6b | `Rotation` | implemented | Cumulative yaw of front only, not pitch/roll. |
| 0x6b | `Vt` | implemented | Stored by native request, no mixer consumer in traced client; do not invent a Doppler/factor/channel-limit writer. |
| 0x6b | `ada (RequestingObjectGUID)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x6b | `GUID (request identity)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x6b | `jse (ConditionalReceipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x6b | `awP (Receipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x6c | `fVT` | implemented | Target GUID lookup; missing/wrong-type result follows this request family. |
| 0x6c | `iOs` | implemented | ogg + float fade render; 0131b080, 012cb580 |
| 0x6c | `iOt` | implemented | ogg + float fade render; 0131b080, 012cb580 |
| 0x6c | `aAE` | implemented | Float seconds; dirty command frame records fade, next clean frame evaluates it. |
| 0x6c | `ResourceName` | implemented | ogg + float fade render; 0131b080, 012cb580 |
| 0x6c | `ada (RequestingObjectGUID)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x6c | `GUID (request identity)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x6c | `jse (ConditionalReceipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x6c | `awP (Receipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x126 | `fVT` | implemented | Target GUID lookup; missing/wrong-type result follows this request family. |
| 0x126 | `Active` | implemented | createMic; 0131b6a0 |
| 0x126 | `fTk` | implemented | Stored by native request, no mixer consumer in traced client; do not invent a Doppler/factor/channel-limit writer. |
| 0x126 | `fTi` | implemented | Stored by native request, no mixer consumer in traced client; do not invent a Doppler/factor/channel-limit writer. |
| 0x126 | `fTn` | implemented | Stored by native request, no mixer consumer in traced client; do not invent a Doppler/factor/channel-limit writer. |
| 0x126 | `kqJ` | implemented | createMic; 0131b6a0 |
| 0x126 | `fTo` | implemented | createMic; 0131b6a0 |
| 0x126 | `fTp` | implemented | Initial query threshold; later position writes use it. |
| 0x126 | `fTm` | implemented | createMic; 0131b6a0 |
| 0x126 | `fTl` | implemented | createMic; 0131b6a0 |
| 0x126 | `Position` | implemented | createMic; 0131b6a0 |
| 0x126 | `fTj` | implemented | Stored by native request, no mixer consumer in traced client; do not invent a Doppler/factor/channel-limit writer. |
| 0x126 | `Vt` | implemented | Stored by native request, no mixer consumer in traced client; do not invent a Doppler/factor/channel-limit writer. |
| 0x126 | `ada (RequestingObjectGUID)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x126 | `GUID (request identity)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x126 | `jse (ConditionalReceipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x126 | `awP (Receipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x135 | `fVT` | implemented | Target GUID lookup; missing/wrong-type result follows this request family. |
| 0x135 | `bmG` | implemented | Bit1 destroys sound/listener, backend voice and both incoming/outgoing audio relations; GUID release service called. |
| 0x135 | `ada (RequestingObjectGUID)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x135 | `GUID (request identity)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x135 | `jse (ConditionalReceipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x135 | `awP (Receipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x136 | `fVT` | implemented | Target GUID lookup; missing/wrong-type result follows this request family. |
| 0x136 | `iyK` | implemented | modify2D, store-only as original; 0131b850 |
| 0x136 | `Frequency` | implemented | Enable-gated storage/reset; no audible setter in original. Partial mutation before later disabled setter error is preserved. |
| 0x136 | `iyL` | implemented | Enable-gated storage/reset; no audible setter in original. Partial mutation before later disabled setter error is preserved. |
| 0x136 | `iyM` | implemented | Enable-gated storage/reset; no audible setter in original. Partial mutation before later disabled setter error is preserved. |
| 0x136 | `ada (RequestingObjectGUID)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x136 | `GUID (request identity)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x136 | `jse (ConditionalReceipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x136 | `awP (Receipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x14f | `Subset` | implemented | Deliberately ignored by deprecated native case; result0 with normal receipt rule. |
| 0x14f | `ASPVector (fcg[])` | implemented | Deliberately ignored by deprecated native case; result0 with normal receipt rule. |
| 0x14f | `Active` | implemented | Deliberately ignored by deprecated native case; result0 with normal receipt rule. |
| 0x14f | `AnimatedObjectGUID` | implemented | Deliberately ignored by deprecated native case; result0 with normal receipt rule. |
| 0x14f | `ada (RequestingObjectGUID)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x14f | `GUID (request identity)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x14f | `jse (ConditionalReceipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x14f | `awP (Receipt)` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x138 | `ada` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x138 | `ConeOrientation` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `ConeOutsideVolume` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `InsideConeAngle` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `amM` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `MaxDistance` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `MinDistance` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `ND` | implemented | Mode deliberately ignored. |
| 0x138 | `bT` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `OutsideConeAngle` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `dpx` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `Position` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `ajt` | implemented | True decodes/preloads and returns duration. False returns zero without opening sample, as original. |
| 0x138 | `dpw` | implemented | 1 temporary assembly, 2 scene insertion, 4 client GUID service (copies seed). Other actions: no response. |
| 0x138 | `dpv` | implemented | ResourceAudioAssembleRequestType is carried by proxy; native handler does not branch on it. |
| 0x138 | `ctA` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `Vt` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `aeI` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `EnableModifyFrequency` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `EnableModifyPan` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x138 | `EnableModifyVolume` | implemented | assemble; 01235c90, 0129a170, original GUID service |
| 0x139 | `bT` | implemented | actual preloaded duration in outgoing response; 01235c90 / Java DurationWaiter |
| 0x139 | `ada` | implemented | Common identity/receipt contract; audio0xdc, conditional only on failure. Unknown bases intentionally do not receipt. |
| 0x139 | `rY` | implemented | PCM frame count *1000/sampleRate, integer ms; Java divides by1000. Device-independent. |
| 0x139 | `rX` | implemented | actual preloaded duration in outgoing response; 01235c90 / Java DurationWaiter |
| 0x139 | `cW` | implemented | actual preloaded duration in outgoing response; 01235c90 / Java DurationWaiter |
| 0xb2 | `ObjectGUID` | implemented | Deliberately ignored: original dispatcher has no concrete handler; log/count and no receipt/response. |
| 0xb2 | `XMLFilename` | implemented | Deliberately ignored: original dispatcher has no concrete handler; log/count and no receipt/response. |

| 0x14f | `fVT` | implemented | Deprecated case ignores its base target GUID. |
| 0xb2 | `ada` | implemented | Unknown base resource request: no response. |

The three EnableModify flags in the resource spec's combined row are listed separately. Base 0x6a, deprecated
0x14f, base resource 0xb2 and outgoing 0x139 fields described only in prose are included. Machine-readable coverage:
`evidence/coverage.json`.

## Related services and formerly unimplemented writers

| Service/field | Before | Current | Original evidence / integration |
|---|---|---|---|
| Camera -> listener 0x128, RelationGUID, V, amv/amw, kPC, Enabled, kPD/kPE | Missing | Implemented | 01309a10 / 013cc360; delta/mode updates, removal, receipts0xdd; generated presence rules retained |
| Object -> audio 0x137, RelationGUID, V, amv/amw, jla, jlb, DeltaPos/DeltaRot | Missing | Implemented | 01309e50 / 012f6b00 / 012e7ce0; flags and fixed-point position precedence; ConstantVelocity stored, no Doppler |
| GUID allocate/release | Partial guessed allocator / empty hooks | Implemented | Client service vtable015fe33c ->0120d910 copies seed /0125cd30 returns without work |
| Relation unlink on sound/parent destruction | Empty callback | Implemented | Audio-owned map erasure, immediate voice release; vanished host objects remove links on next tick |
| MinDeltaPosChange fTp | Incorrectly store-only | Implemented | 0127cd00; actual position vs query center, strict > comparison; setter after threshold change in 0131b4c0 |
| Query emitter radius | Guessed point | Implemented | 012eb380 inserts with initialMaxDistance,012eca60 changes only center; 16.16 query positions |
| Cache flag 0x125 afq65536 / afx | Unconnected hook | Implemented as original no-op | fxm.java case6 vs01287cd0: no native 0x10000 branch. Do not toggle cache just because Java names it UseAudioCache |
| Mic Muted (+0x90) | Unidentified writer | Known path implemented; unknown writers remain unproved | Constructor0127ca90 initializes false; render012cac83 reads. No identified request/vtable setter writes it; no invented mute request. Candidate scan in evidence/mute_writer_candidates.txt is NOT proof of absence |
| 2D freq/pan/dB setters | Spec warned no audible consumers | Implemented store-only | 0131b850 + native setter call-site evidence. Reset flags silently gate; unlike writes they do not return -3 when disabled |
| Doppler/Distance/RollOff factors and velocities | Store-only | Implemented store-only | 0124a2f0 sets global1/1/1 once;012cae10/012cb130 pass NULL velocity. No extra factor writer invented |
| Java resource duration waiter | Implemented | Preserved, device-independent | Original01235c90; Java SFSpecialEffectAudioAtom.receiveResourceResponse checks result0 and rY/1000 |

Listener relation modes are binary-backed: mode1 copies camera position/quaternion; mode2 adds an **unrotated**
world delta and uses D3DXQuaternionMultiply(anchor,delta)=delta*anchor. Enabled is copied at creation; modify0x10
updates deltas and0x20 gates mode updates with bits4/8. No enabled-bit behavior is invented from the misleading
spec inference. The object relation applies rotated-delta flag0x10, then direct-delta flag4, then copy-position
flag1; later results override earlier ones, exactly as012f6b00. DeltaRot is stored/multiplied but does not change
its position output. Float offsets truncate to16.16 with defined overflow behavior. Host pose lookup inherits
whatever active/retired world-object coverage the coordinator's current world service provides.

## FMOD behavior recheck and remaining approximations

| Area | Recovered behavior now implemented | Remaining approximation / status |
|---|---|---|
| Rolloff | 01447190 clamps d to[min,max]; log=min/max(d,1e-6); linear=(max-d)/(max-min), nonpositive denominator returns1; result clamped0..1. Caller max=10000 for non-linear, min+1 for equal linear endpoints. Invalid ranges rejected retaining prior values (01449d70) | Law recovered, not solely public FMOD docs. Different x87/SSE/transcendental rounding and device gain interpolation remain unverified |
| Cones | 0144740f..01447486 normalizes displacement only; raw cone dot clamped[-1,1], fullAngle=2*acos(dot)*57.295776; amplitude interpolated from1 tooutside%. Outside<inside rejects cone-settings update; orientation still updates independently | std::acos replaces original CRT acos; numeric rounding can differ. No normalized-axis or zero-axis fallback is substituted |
| Listener | Mic position/front/up, cumulative yaw, query hysteresis; relation-driven transforms each frame | Coordinator's camera-controller approximation is external; the integration no longer guesses an active-camera-only fallback |
| Groups | Samples route to separate2D/3D submixes; changed microphone volume reaches both; Ogg bypasses them | Windows/XAudio2 gain scheduling/device clock differs from FMOD processing quantum |
| Streams | Unique chunk decoder per object, always loop, zero on start, dirty-frame capture then float fades; stop fades without releasing until0x135; common0x69 play/stop supported | XAudio2 buffer scheduler and seek rounding/loop seam differ; no recording or runtime check performed |
| Priority / virtualization | Ogg priority0; sample default128 (01447840); top64 physical, up to1000 virtual, zero sample voices virtualize preserving time | Priority ordering is now evidenced. Exact FMOD tie order, scheduling quantization and zero-volume threshold remain partial acoustic/backend parity |
| Panning / speakers | Explicit stereo constant power L=cos((pan+1)*pi/4), R=sin(...), pan=listener-right dot direction; mono2D copied to both channels; spatial stereo averaged | **Partial original mixer parity**: driver speaker-mode handling, precise stereo coefficients, front/back/elevation response and resampling not reconstructed; forced48kHz stereo is deliberate |
| Clock / seek | Original float play/fade stamps, 200ms late threshold, missing/expired one-shots, loop change latched only when hearable | Virtual clock uses game seconds vs physical device clock; restart/loop changes rebuild sample voices; no drift feedback/sample-accurate scheduling |
| Device | XAudio2 explicit initialization; NOSOUND fallback preserves duration replies; channel failures isolated, worker joined on shutdown | Default device only; automatic endpoint migration and FMOD-specific1536x6 buffering/SigmaTel workaround omitted |

These backend approximations are retained explicitly rather than falsely marking acoustic parity complete. The
requested no-test phase prevents claiming their audible correctness. At more than64 simultaneous streams some
become virtual; exact FMOD extreme-load allocation remains a substitution. Nonfinite inputs and corrupt assets
fail safely, rather than reproducing crashes/undefined conversions.

## Assets, storage and lifetimes

- Original loose dfdata/xml SoundInformation descriptors and dfdata/audio assets; path traversal/absolute/root
  escapes rejected. Unique basename fallback rejects ambiguity. No packed-only bridge or substitute sound assets.
- WAV PCM8/16/24, mono/stereo; full Vorbis sample decoding and streamed Vorbis with three4096-frame buffers,
  10ms worker polling, retained buffers until consumption. Limits:256MiB encoded sample,512MiB decoded sample,
  Vorbis file <=2GiB. No total sample-cache byte budget. Initial decode/open can block the caller.
- Samples share immutable PCM by filename with weak cache entries. Explicit useAudioCache API remains an operator
  control; it is not automatically mapped onto Java's ineffective0x125 flag.
- Non-preloaded0x138 reports duration0; original playback has no lazy-load path in012caf20/012cb130 (sample-null
  is rejected). This port logs and skips instead of dereferencing missing samples. Action1 releases its temporary
  assembly after replying, rather than reproducing a potential original leak. Duplicate GUIDs reject safely.
- XAudio2 source voices die before submix/master and PCM. Caller-thread API/COM initialization/destruction;
  worker owns streaming decode under backend mutex. No tests or sound output were run.

## Build and integration

`CMakeLists.txt` builds x64Release static dfaudio + pinned dfvorbis_audio, /W4 /WX /permissive- /guard:cf on our
C++ and patched middleware. Vendor C uses isolated/W0. StaticCRT. Include paths read native/middleware/generated
headers without writing there. Artifacts and patched copies are only under audio_dev/out; TEMP/TMP=rebuild64/tmp.
`dfaudio_linkcheck.exe` is linked, never run. See build_pass2.log and BUILD_STATUS.json for final compile evidence.

`tools/integrate.ps1 -Check` prepares copies of current CMake, mw_engine.hpp/.cpp, mw_camera.hpp and mw_world.hpp.
Only the first four receive edits; mw_world.hpp is copied unchanged so the copied engine and world include the same
camera declaration. The new camera lookup is inline/read-only; no world-layout or render edit. -Apply requires
matching check hashes and was never invoked. Exact coordinator edits and commands: INTEGRATION.md.

Vendor: stb_vorbis pinned commit f0569113c93ad095470c54bf34a17b36646bbbb5, SHA256
4c7cb2ff1f7011e9d67950446b7eb9ca044f2e464d76bfbb0b84dd2e23e65636. Its complete dual MIT/public-domain license
is embedded at the end of vendor/stb_vorbis.c. XAudio2 graph lifetime/matrices follow Microsoft documentation:
https://learn.microsoft.com/en-us/windows/win32/api/xaudio2/nf-xaudio2-ixaudio2-createsubmixvoice
https://learn.microsoft.com/en-us/windows/win32/api/xaudio2/nf-xaudio2-ixaudio2voice-setoutputmatrix

## To verify later

1. Runtime/JNI routing and generated conditional-field presence; receipts0xdc vs0xdd; resource0x139 success/failure
   and real duration-ms rounding with Java's waiter. Java evidence: Source/java_1048debug/ezy.java, fxm.java,
   spenefett/gamelogic/framework/object/specialeffect/atoms/SFSpecialEffectAudioAtom.java (lines81..99).
2. Moving/rotating game objects with attached sounds; camera relation modes and listener threshold; relation
   create/modify/delete, retired-parent lifetime, sound/parent cleanup and receipt-GUID ownership.
3. Actual audible comparison of 3D distance/cones/pan, all volume groups, music fades/stops, commonOgg commands,
   late one-shots, toggled loops, more than64 sounds, no mic, minimized window and no audio device.
4. All original WAV/Vorbis assets, stream underruns/seams, cache memory and concurrent preloads; corruption,
   device removal/retry, COM apartment and repeated shutdown. No decoder or listening tests have been run.
5. Any additional microphone mute writer remains unproved beyond constructor/default-false and render gate.
   Candidate scan is not a complete dataflow proof; do not invent a Java request or window-focus mute policy.
6. Precise FMOD speaker/mix coefficients, hardware/resampling timing and priority ties remain explicit backend
   approximations, not missing request fields. A complete playable-client integration is the coordinator's work.


## Main coordinator runtime correction: virtual audio root

See ../AUDIO_RESOURCE_PATHS.md. The isolated implementation rejected a leading slash in SoundInformation FileName, although5,043 original descriptors use that virtual-resource convention. Main coordinator added native/audio_resource_name.hpp and switched sample/stream resource normalization; XML names retain strict validation.18 targeted main checks pass including actual original sample assembly and310ms0x139 duration. Full/live newer verification pending; prior compile-only notes are historical, not runtime parity proof. Excluded misc_dev/particles_dev/swim_dev remain untouched.
