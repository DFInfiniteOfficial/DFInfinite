# Real-client DX11 integration, slices 2 + 3 (+ actors and tracers from 4/5) and three quick wins

Date: 2026-10-25. Scope: the playable client (SFMiddleWare.dll). Owner direction: modernize, keep gameplay original,
D3D9 stays the default and fallback. Builds on INTEGRATION_SLICE1.md (the RenderBackend / WorldRenderer seam).

## Quick wins (D3D9 and DX11; every default = previous behaviour unless the private config opts in)

| Switch | Config (rebuild64\config\*.xml) | Env (test control) | Default | Effect |
|---|---|---|---|---|
| Anisotropic filtering | `<TextureAnisotropy Value="16"/>` | `DF64_ANISO=1..16` | absent = 1 (linear, as before). **The private client.xml / standalone.xml now set 16.** | D3D9: samplers 0..6 MIN=ANISOTROPIC + MAXANISOTROPY (clamped to caps) in beginWorldFrame, and every LegacyEffect gets a D3DX state manager that turns effect `MinFilter=LINEAR` into ANISOTROPIC (POINT stays POINT, MIP stays LINEAR). DX11: world/actor sampler D3D11_FILTER_ANISOTROPIC. Log: `texture filtering: anisotropic xN`. |
| VSync | `<WaitForVSync>` or persisted VideoOptions (unchanged) | `DF64_VSYNC=0/1` | original false | overrides config + persisted preference |
| Present interval | `<PresentInterval Value="0..4"/>` | `DF64_PRESENT_INTERVAL` | absent = from VSync (ONE / IMMEDIATE) | D3D9 PresentationInterval (TWO+ only if the caps allow); DX11 Present(interval). DX11 interval 0 uses ALLOW_TEARING when supported (VRR friendly). |
| Frame cap | `<MaxFPS Value="N"/>` or `Value="refresh"` | `DF64_MAX_FPS=N|refresh` | 0 = no cap | "refresh" = the window monitor's current refresh rate. The limiter now waits on a high-resolution waitable timer (+ short spin) instead of Sleep (which overslept by up to a timer tick). |
| Frozen frame | - | `DF64_FREEZE_FRAME=<seconds>` | off | after N s of world frames the clock fed to rendering / animation / environment / shaders and the render camera freeze (level streaming keeps the real clock and the frozen eye, so pages settle); gameplay, physics, network, combat, audio, sensors keep the live camera/clock. FrameProbe then captures `freeze_<backend>_a` (+3 s) and `freeze_<backend>_b` (+4 s) to rebuild64\reports\overnight\live_render (*.bgra + *.json); a and b should be byte-identical. No DF64_FRAME_PROBE needed for these two. |

Recommended for the owner's shimmer at ~95 FPS on a 143 Hz monitor with VSync off: **VSync on** (`<WaitForVSync><SFBool Value="TRUE"/></WaitForVSync>`
or the in-game VSync option, which is persisted). On DX11, VSync off + a VRR (G-Sync/FreeSync) monitor is also smooth
(flip model + tearing). `MaxFPS="refresh"` alone reduces but does not remove judder/tearing. Code default not changed.

## Slice 2: DX11 RenderBackend (native/middleware/world_renderer_dx11.cpp)

- `createRenderBackend(DX11)` -> `DX11Backend`: dx11_dev `dx11::Device` (hardware) + `dx11::Swapchain` on the game window
  (FLIP_DISCARD, 2 buffers, B8G8R8A8, D24S8, configured logical size with DXGI_SCALING_STRETCH = the D3D9 behaviour of
  presenting a fixed back buffer scaled). Present: Ok/Occluded = presented, DXGI device removed = lost (frames stop, as the
  D3D9 stub), other failures raise. `resize()` is transactional (Swapchain::resize) but, as on D3D9, nothing calls it.
- UI: `RenderBackend::createUiBackend` -> `ui11::createDX11Backend` (exact D3DX-equivalent sprites/text) behind the
  unchanged ui2d request/scene layer, so every UI reply/receipt path is the same code; overlay (no-camera loading) frame =
  bind + black clear + UI + present.
- FrameProbe: `readBack()` copies the swap-chain buffer before Present; same request file / tags / output files.
- ClientEngine no longer refuses dx11; it logs `render backend dx11 (from <source>)` (d3d9 default logs nothing new).
- Startup log: `presentation: dx11 flip-model swapchain WxH WaitForVSync=.. interval=N tearing=yes|no adapter ...`,
  `dx11 world renderer: ...`, `post process: dx11 post11 ...`, and one `dx11: pending subsystems: ...` line.

## Slice 3: DX11 WorldRenderer

- Terrain + props + water: `stream11::TerrainWorld` (evict > 3 unseen frames from frame 1, as GameWorld) and
  `stream11::PropWorld` (game options: warm LRU, 512 MiB budget, 128 effects) fed by GameWorld's own WorldLevelStreamer
  pages each frame; draws through OriginalProgram + PassState from the SM5 packs (dx11_dev/out/fixed_function,
  out_world/stream_effects/fixed_function); real REPTimeParams; gaps in reports\game_world_unsupported_dx11.jsonl.
- Environment: `beginEnvironment` = EnvironmentFrameBuilder::build (the frame's single EnvironmentState::beginFrame), then
  clear with the fog colour, `drawSky` = SkyRenderer11 (sky objects, planets, cloud dome) before terrain. skydome4.x is
  decoded once with the original D3DX loader on a NULLREF D3D9 device in system memory (loader only, nothing drawn on D3D9).
- Fog/lighting: `SkyRenderer11::bindEnvironment` (013a6b70 rule) on every terrain/prop/actor draw; pass states resolved
  against the frame's inherited fog enable (cached per fog state).
- Post: post11 PostGraph11 (bloom/composite). Motion blur + SSAO are forced off on DX11 because the DX11 world packs do
  not write the velocity/depth side targets yet (listed in the pending line).

## Slice 4 (actors) and 5 (tracers) - wired in this run

- Actors: `WorldRenderer::drawActors` = the D3D9 VisualRenderer::draw loop (same VisualSystem state, texture choice,
  materials, GUID hash, 26-entry palettes `inverse reference * pose * world`) on dx11_dev/out_actor/skin_effects packs
  (static/equipment effects fall back to the world packs), input layouts per (mesh, VS input signature), sampler names
  from the pack's preprocessed source + stage-texture claims. First person: same list split, depth-only clear, near .01
  camera-layer projection.
- Tracers: `drawTracers` = legacy_tracer_d3d9.cpp loop on fx_tracer11 (dx11_dev/out_fx/fx_effects) + TransientRing.
- Still pending on DX11 (not drawn, never drawn through D3D9): projected lights (splats), spherical lights (stencil
  volumes), particles/weather (simulation lives in the D3D9 particles::ForwardRenderer), post motion blur/SSAO.

## Not done / known gaps

- MOD_PROPS_INTEGRATION.md (alphaglowmetal, sailshader_mod, armoursharp_cw, tarshader, ink fallback) needs world_stream11.cpp
  edits (supported set + flags) and a D3D9-parity decision; not applied in this run.
- mod_image enhanced pipeline (DF64_IMAGE) not wired; classic post11 is used.
- Window resize: stretch only (D3D9 parity); swapchain resize implemented but not driven by WM_SIZE.
- DX11 particle/weather: needs the particle simulation split from particles::ForwardRenderer.
- Actor/first-person/tracer DX11 paths are compiled and wired but verified only in the dx11_dev fixtures; the hidden smoke
  has no actors. The live session is their first real check.

## Verification

Sequential, no client/server launch:
- (a) `build.ps1 -Test -GraphicsTest`: exit 0 twice (after slices 2/3, and final with actors + tracers);
  reports\integration\slice23_build.log / slice23_build_final.log. x86 oracle `out\shader_x86`: exit 0.
- (a) 13 HANDOFF regressions (`tools/run_world_polish_regressions.py --report-dir reports/integration/slice23_regressions`):
  13/13 exit 0, all 13 logs BYTE-IDENTICAL to reports\postegressions. The final build left the regression binaries
  (dfclient64.exe etc.) byte-identical to those used for that run.
- (b) D3D9 default: no new code runs unless a switch is set (aniso 1, interval -1, no cap, no freeze); the only change
  that reaches the default D3D9 frame is the opt-in `<TextureAnisotropy Value="16"/>` now in the private configs
  (set `DF64_ANISO=1` or remove the element for the previous filtering). A live D3D9 FrameProbe A/B was not run (no client launch).
- (c) Hidden smoke `out
ative\Release\dfdx11_client_smoke.exe` (never-shown window, same backend code as the DLL):
  loading frame (UI pass, black) + S18 world: 3 terrain tiles drawn / 611 culled, 5 pages, 756 prop instances, 3819
  subsets (21 unsupported = the reported gaps), water, post11 active, aniso x16, cloud dome decoded; one goblin_fighter
  through the real ActorSpawner + VisualSystem drawn skinned (3 subsets, 0 unsupported). Sky is black in the smoke
  because it has no environment registry objects (the server supplies them in a session).
  Images: reports\integration\dx11_smoke\world_s18.png, actor_goblin.png.
- (d) reports\integration\slice23_hashes.json: Release binaries, x86 oracle, touched sources, regression logs, smoke images.

Live DX11 session (orchestrator + owner; not started by this agent):
`$env:DF64_RENDER_BACKEND='dx11'; & C:\DFInfinite64ebuild64	ools\launch_client64.ps1 -Mode Client` (or `-Mode Standalone`),
optional `$env:DF64_VSYNC='1'`, `$env:DF64_FREEZE_FRAME='20'` for an automatic frozen A/B capture pair. Remove the variable
(or set d3d9) to go back to the default renderer.
