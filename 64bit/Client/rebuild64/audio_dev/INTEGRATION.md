# Audio integration: current isolated check

Updated 2026-10-25. No real middleware/CMake/world/camera source was modified. Everything is under audio_dev;
-Apply is supplied for the coordinator, not executed here. Compile-only; no tests or clients launched.

## Exact scripted edits

`tools/integrate.ps1 -Check` (also the default mode) reads current originals, validates anchors and source hashes,
then writes patched copies under `audio_dev/out/icheck`. It does not build or run the client. `-Apply` requires a
prior check manifest and identical original hashes; if another agent changed a file, rerun Check and review first.

The current script includes these exact edits:

1. **rebuild64/CMakeLists.txt**, after
   `target_sources(SFMiddleWare64 PRIVATE native/region_objects.cpp native/actor_world.cpp)`:

```cmake
set(DF64_AUDIO_LINK_CHECK OFF CACHE BOOL "Audio standalone link check" FORCE)
add_subdirectory(audio_dev "${CMAKE_CURRENT_BINARY_DIR}/audio_dev")
target_link_libraries(SFMiddleWare64 PRIVATE dfaudio)
```

This links the static audio library and its static Vorbis decoder plus xaudio2/ole32. The existing dfproxy resolves
Record/generated proxy symbols. The embedded build excludes the isolated linkcheck and copied-source check.
No build.ps1 or proxy generation edit is required.

2. **native/middleware/mw_camera.hpp**: after `const Camera* active()const;`, add the read-only lookup:

```cpp
const Camera* audioLookup(uint64_t id)const{
    const auto found=cameras_.find(id);
    return found==cameras_.end()?nullptr:&found->second;
}
```

3. **native/middleware/mw_engine.hpp**: include audio_integration.hpp after mw_physics.hpp; add public
   `audio::AudioSystem* audio(){return audio_.get();}` after world(); add private unique_ptr<AudioSystem> audio_
   immediately after world_, so its worker/voices are destroyed before its world callbacks become invalid.

4. **native/middleware/mw_engine.cpp**, before Ui2DSystem construction: construct AudioSystem with:

- post -> `app_.java->post(record)` if Java exists;
- newGuid -> `AudioSystem::originalGuid` (copies the Java-supplied seed, proved0120d910);
- releaseGuid -> `AudioSystem::originalReleaseGuid` (no-op RET4, proved0125cd30);
- removeRelations -> `audio_->removeRelations(id)` (audio-owned incoming/outgoing link registry);
- objectPose -> `world_->objectPose(id, position, rotation)`, converts arrays into AudioSystem::Pose;
- cameraPose -> `cameras_.audioLookup(id)->view`, converts camera arrays into AudioSystem::Pose.

The literal callback bodies live in the script and compile in the copied middleware target. All callbacks now
have a concrete implementation. The GUID service's deliberate no-op release is original behavior, not a TODO.
Call initializeOutput after construction; failure leaves resource duration service available in NOSOUND mode.

Before the first switch in dispatch (scoped to its function signature):

```cpp
if(audio_ && audio_->tryDispatch(r,clockTotal_))return;
```

This handles engine audio, resource audio, microphone/object audio relations and audio-only configuration flag
65536. Mixed configuration requests leave other bits with the existing router. No generic engine receipt is added.

In tick, replace `if(!world_)return;` with an audio tick followed by return. Immediately after cameras_.evaluate:

```cpp
if(audio_)audio_->tick(clock.totalTime);
```

This evaluates live camera/object attachments before no-camera/minimized rendering returns. No active-camera
fallback is installed: listener movement follows the actual relation and target GUID, or explicit microphone
requests. Existing camera-controller/world-pose limitations belong to those services, not this audio module.

At the start of shutdown: `if(audio_)audio_->shutdown();`.

5. **native/middleware/mw_world.hpp**: no edit. The unchanged header is copied into icheck so both engine/world
   resolve the same patched mw_camera.hpp during the copied-source compile (avoids two class definitions).

## Interface and ownership

Public API is src/audio_integration.hpp. Caller-thread only, including initialization/destruction for balanced COM.
AudioSystem owns sound, microphone and audio-relation maps; XAudio2 backend owns the stream worker/physical voices.
`dispatch(record,seconds)` handles a known audio request; `tryDispatch` also observes shared resource configuration.
`tick(seconds)` applies attachments and evaluates audio once per frame. Both use the same engine game clock.
`removeRelations(id)` releases a relation or links whose parent/follower matches id. It is used by audio life
cleanup and exposed for future non-audio relation manager interoperation. The internal tick also removes links
whose source/follower no longer exists in host pose services. Explicit listenerPose/emitterPose remain available
for an eventual unified relation manager; do not run two managers on the same audio relation ids.

`cameraFallback` and explicit useAudioCache remain optional operator APIs; neither is called by the scripted
integration. Java's cache flag65536 is a native no-op in01287cd0 and must not be wired into a real cache toggle.

Outputs: receipts0xdc for audio,0xdd for its relations, resource response0x139 rooted at0xba with real duration-ms.
Queue post callback preserves generated proxy headers/fields. Unknown bases0x6a/0xb2 deliberately have no response.

## Build/check commands

```powershell
Set-Location C:\DFInfinite64
$env:TEMP='C:\DFInfinite64\rebuild64\tmp'
$env:TMP=$env:TEMP
& rebuild64\audio_dev\tools\integrate.ps1 -Check
$cmake='C:\Program Files (x86)\Microsoft Visual Studio\2022\BuildTools\Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin\cmake.exe'
& $cmake -S rebuild64\audio_dev -B rebuild64\audio_dev\out -G 'Visual Studio 17 2022' -A x64
& $cmake --build rebuild64\audio_dev\out --config Release --parallel 4
```

Our C++ and copied engine compile /W4 /WX /permissive- /guard:cf, x64Release; third-party decoder uses separate/W0.
Artifacts are out/Release/dfaudio.lib, dfvorbis_audio.lib and dfaudio_linkcheck.exe (linked but never run).
dfaudio_icheck compiles copied mw_engine.cpp with copied headers. Check source hashes/build hashes are recorded
in BUILD_STATUS.json and out/icheck/original-sha256.json. Run the check again if other agents change middleware.

## Coordinator handoff

Merge this library using the checked edits; copy AUDIO_IMPL.md's coverage/verification backlog into the main
HANDOFF only when coordinating integration. This isolated task intentionally does not update the main handoff.
Request/field coverage is implemented, but listening, JNI integration and precise panning/device parity remain
unverified. No test, game or main build was run by this task.
