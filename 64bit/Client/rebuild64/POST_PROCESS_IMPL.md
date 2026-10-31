# Original post-process stage (glow/bloom, motion blur, SSAO): D3D9 playable client + DX11 port

Date: 2026-10-25. Starting evidence: `dx11_hdr_research/HDR_POSTPROCESS_REPORT.md`. Module disassembled:
`sfmiddleware_backup_pre_borderless.dll` (sha256 `910cec4b...`) through `tools/disasm.py`. Nothing was launched
(no client, no server); every fixture uses hidden windows. No commits. Hashes: `reports/integration/post_hashes.json`.

## 1. Open items, resolved from raw disassembly

| Item | Result | Evidence |
|---|---|---|
| Initial shader target / quality | Shader-manager ctor `01223a70` sets target (0,0) (`01223d09`/`01223d0f`) and quality 1 (`01223d15`). Device attach `01224300` -> `01224120` sees target 0 = auto -> `012240a0` reads caps PS version: <1.1 ->1, <2.0 ->4, <3.0 ->5, else 6. Quality (+0x194): <2 ->0, <5 ->1, <6 ->2, 6 ->3, >=7 ->4. **ps_3_0 hardware = quality 3** (CONFIRMED). Only the `TargetModel` request (`01287d60` mask 1, values 0..3 -> `01227300`) can change it; sender unknown. | asm cited |
| Quality name law | `01226e10`: q != 1 -> `<name minus .xml><q>.xml`; missing -> recurse q-1; q==1 or q==0-missing -> base. Q3 chain: shaderppdown3 -> **PP_Down4**, shaderppdown2x3 -> **PP_Down2**, shaderppbloom3 -> **PP_Bloom4**, shaderppfinalhdrl3 -> **PP_FinalHDRL_3**, shaderppaftercombiner3 -> PP_AfterCombiner (loaded, never drawn). | asm + XML |
| `01227a50` | Appends {name,value} to the shader manager's D3DXMACRO list (mgr+0x198, refuses duplicates "This macro already exists"), then (flag 1) `01227f10` **recompiles every loaded effect** and rebinds. `01224970` passes `[mgr+0x19c]` as `pDefines` to `D3DXCreateEffect` (flags 0x9800). Value string `0x15d0eb4` = `"1"`. So every effect (scene materials too) is compiled with `SSAO_ENABLE=1`, `SHADER_MB_ENABLE=1`. | `01227a50`, `01227f10`, `01224a1f..01224a6d` |
| Depth downscale (end of `013cba20`) | `StretchRect(ZBuffer L0, NULL, ZBufferScaled L0, NULL, D3DTEXF_LINEAR)` (`013cbbe4`, vtable 0x88); failure logs "Could not stretch rect!" and calls `013cbcc0(0)` (side targets + macros off). Before it: SetTexture(0..7,NULL), SetRenderTarget(1..3,NULL); after it RT1..3 NULL again. | `013cba30..013cbcab` |
| ERTM start (`013cb790`) | Publishes Effect/ZBuffer/ZBufferScaled/Sphere into ctx+0x5c8..0x5d4 (the S4 slots 0xf..0x12), **ColorFill(Effect, 0)** and **ColorFill(ZBuffer, 0)** (`012c8de0` = device vtable 0x8c), RT1 = Effect, RT2 = ZBuffer, RT3 = NULL. | `013cb825..013cb9a2` |
| Side-target formats/sizes | Effect G16R16F BBW x BBH, ZBuffer R32F BBW x BBH, ZBufferScaled R32F BBW/2 x BBH/2 (RT, DEFAULT pool); **Sphere4x4_16** = 4x4 A8R8G8B8 MANAGED, filled from CRT `rand()` (`013cb180`, `013dae90`, `013daf50`: random point in the unit ball, (v+1)/2, normalize, x255 truncated, A=0xff). | `013caae0`, `013cb180` |
| Readers of post+0x1d8 / +0x30c | **None.** Written only by the ctor (0.1 / 1.0) and `012c85d0` (masks 1/4). A whole-module scan of float accesses with displacement 0x1d8/0x30c finds only unrelated objects (particles `013c32a0`/`013c45b0`, stack slots). Dead parameters. | `tmp/post/scan_fields.py` |
| How scene materials feed velocity/depth | `stdio.frag`: `STD_PS_OUTPUT_3` / `PS_OUTPUT_DEPTH_3` write **COLOR1 = Effect** (velocity) always and **COLOR2 = Depth** under `DEPTH_WRITE_ENABLE` (defined by `SSAO_ENABLE` in shaderconfig.frag). Scan of all .teq: COLOR1 is `0` in 98 writers, distortion values for lava/ghost/particles/weapon swings (`RealEffect.xyxy`, `Input.Effect`, `MBlur`...); COLOR2 is `SSAO_getZVal(Input.ZPos)` (clip z, 59), `SSAO_NO_EFFECT` (-9999999 -> no occlusion, 48), 0, or `CAMERA_FAR_PLANE`. No shader changes COLOR0 under the macros. Previous-frame matrices only under `SHADER_MB_USE_VIEW` (off). | `tmp/post/mrt_scan.py`, `macro_scan.py` |
| **New: filter offsets are never applied** | `013aad10`/`013aaba0` read the value of **TexelCoordsFilter** (uninitialised = 0 in every pp_*.teq) and later SetValue the scaled copy into **PixelCoordsFilter**, which no shader reads. TexelCoordsFilter stays 0, so PP_Bloom4's five taps all sample the centre: **bloom = one bilinear tap** (weights sum 1.0). Fixture-confirmed (5-tap model is off by 47..112). | `013aac33..013aacff` |
| **New: sampler law** | `012c5fb0`/`012c6200`: samplers 0..MaxTextureBlendStages-1 = LINEAR; with MINFANISOTROPIC and PS >= 2.0: min (and mag if MAGFANISOTROPIC) = ANISOTROPIC, max anisotropy = caps clamped to 8 (ps_3_0) / 4. Effects never set filters. | asm |
| Other details | Begin uses `D3DXFX_DONOTSAVESTATE` (`01256790`); quad draw checks TestCooperativeLevel ("Device not ready!"); S4 camera vector = (near, far, 1/(far-near), far-near) (`013abc40..`); T_bloom/T_sq are ColorFilled 0 at creation (`013aab7f`/`013aaac1`), T_down is not. | asm |

## 2. Phase 1: D3D9 playable client

Files: `native/post_process_law.{hpp,cpp}` (API-neutral laws: sizes, quality, name law, GetTextureCoords, quad,
constants, sphere texels), `native/post_process_d3d9.{hpp,cpp}` (D3D9 graph), `native/legacy_effect.*` (process-wide
macro list = mgr+0x198, empty by default), seam in `native/middleware/world_renderer.hpp` / `world_renderer_d3d9.cpp`,
`mw_world.cpp` (2 calls), `mw_core.*`/`mw_engine.cpp` (switches).

Frame flow (D3D9Backend, post active): viewport/sRGB/samplers/fog as before -> backbuffer `Clear(ZBUFFER|STENCIL, fog)`
(012c681a, flags 6) -> `enter` (save RT0, RT0 = T_scene, COLORWRITEENABLE 0xF, Clear TARGET with fog & 0xFFFFFF = alpha 0)
-> `beginSideTargets` (ColorFill 0, RT1 velocity, RT2 depth) -> BeginScene -> world, particles, first person (depth-only
clear keeps MRTs) -> **`runPostStage`** (ERTM end + StretchRect, then FOG off, MSAA state off, original sampler law,
S1..S4 each followed by SetTexture(0..7,NULL), RT1..3 NULL, MSAA restored, RT0 = backbuffer) -> UI -> EndScene.
Post off: exactly the previous path (Clear TARGET|ZBUFFER, no redirect). GameWorld calls `createPostStage` right after
loading the shader data and before any renderer exists, so every effect compiled afterwards gets the macros.
Seam: `RenderBackend::createPostStage / postStageActive / runPostStage` + `PostProcessSettings` / `PostFrame` (no API
types); 1 extra virtual call per world frame. Exception path: `abortScene` restores RT0 and unbinds RT1..3.

Switches (private, default = original ON): client.xml / standalone.xml `<PostProcess><SFBool Value="false"/></PostProcess>`,
`<PostProcessMotionBlur>`, `<PostProcessSSAO>`; env `DF64_POST`, `DF64_POST_MOTION_BLUR`, `DF64_POST_SSAO` = 0|1|true|false
(env wins; invalid values reject the config). MB/SSAO off removes that macro (both off = no side targets, no MRT).
The log gets one line: `post process: on quality 3 (shaderppfinalhdrl3.xml -> PP_FinalHDRL_3.teq) samplers anisotropic x8
side targets on SSAO_ENABLE=1 SHADER_MB_ENABLE=1`.

Deviations (deliberate, documented): (1) the pre-post device state is re-applied after the stage (state block) instead of
leaking DONOTSAVESTATE states into the UI/next frame; (2) the port compiles with its existing LegacyEffect laws
(d3dx9_32, 0x800) not 0x9800/d3dx9_39; (3) the sphere texture uses a private rand() sequence seeded 1 (the render thread's
CRT state is unknown); (4) a StretchRect failure turns the side targets off but cannot recompile the loaded effects (the
composite then samples NULL = no blur/occlusion, same output); (5) device loss: parity with the existing stub (frames stop;
DEFAULT-pool post targets are never reset).

Verification: `build.ps1 -Test -GraphicsTest` exit 0 (geometry 2427, native boundary 1024, resource boundary 815,
graphics test, launcher classpath PASS); x86 oracle builds; **13/13 HANDOFF regression logs byte-identical** to
`reports/integration/regressions` (they run dfclient64, not GameWorld; dfclient64/dfbackend_d3d9 unchanged by the final
rebuild); dfproxy 1716/1716, dfgeometry 2427, dfnet 22, dfstream 52, dfphysics_extension 45, assembled collision, scene
query, camera, presentation startup, projected light: all pass (`reports/post/verify/`).
Fixture `dfpost_process_tests` (119 PASS, `reports/post/`): 1280x720, 1366x768, **1023x575**; quality 3 and effect files
asserted; sizes T_down W8/4 x H8/4, T_sq (W8/4+2)^2, T_bloom, side-target formats; sentinel-filled borders never written;
alpha 0 -> final == scene **exactly** (with the original zero borders); S1 one tap (max 1 vs CPU model), S2 rgb*a*2 (max 3:
GPU 8-bit filter weights x2), S3 one centre tap (max 2; 5-tap model max 47..112), S4 4-tap velocity blur + bloom (max 2),
SSAO darkening on a depth ramp max 32/255 <= SSAO_Factor. Original aniso law vs linear: bloom differs by up to 47 (T_sq ->
T_bloom is a 1.8x vertical minification). `--macro-sweep`: all 449 .teq x 2 compiler laws (898) compile identically with
and without the macros.

## 3. Phase 2: DX11 (`dx11_dev`, build dir `out_post`)

`compile_post_effects.py` (imports compile_original_effects; copies .frag + .teq with `#define` macro lines; variants
mb_ssao/mb/ssao/plain; 16 effect compiles, 0 failures, `reports/post_effects.json`). `src/post11_graph.{hpp,cpp}`:
OriginalProgram with the ORIGINAL SM5 pixel programs; quad VS ordered by the PS input signature (S4's vs_3_0 is bypassed
in D3D9 by the XYZRHW FVF); D3D9 -0.5 quad converted once (+0.5, legacySampleGrid law); B8G8R8A8_UNORM targets (no sRGB,
exact alpha), R16G16_FLOAT / R32_FLOAT side targets, square intermediate, rects + scissor, borders cleared 0 at creation;
samplers ANISOTROPIC x8 (original law) with the effects' Clamp/Wrap. **New lowering (measured):** StretchRect R32F LINEAR
= explicit bilinear with the sub-texel position truncated to 1/256 (D3D9 HAL measurement; the D3D11 sampler rounds).
`src/post11_tests.cpp` (`dfdx11_post_tests [--warp]`): the production D3D9 path vs DX11 on identical inputs, 3 sizes x 5
cases x {original law, forced linear}.

| Device | S1 | S2 | S3 | half depth | final |
|---|---|---|---|---|---|
| RTX 3090 (gated, 186 checks PASS) | exact | exact | exact | even: 1 ulp on <0.6% texels; 1023x575: one 1/256 step on 0.9% | exact in 28/30, max 1 (one channel) |
| WARP (report only) | max 1 | max 3 | max 7 (aniso) / 3 (linear) | same as hardware | max 8 |

PNGs (`dx11_dev/out_post/captures/<device>/`): hardware D3D9 and DX11 identical. Defects visible in BOTH (original
behaviour, not port bugs): a 1-4 px unbloomed/dark frame edge from the never-written zero border of T_bloom/T_sq, a
brighter top line in the SSAO case, SSAO darkening only at depth discontinuities. WARP diff: low-level noise everywhere
(anisotropic/filter precision).

## 4. Alpha writes (glow mask) — differences found, not changed

- Cleared to alpha 0 and COLORWRITEENABLE 0xF: as original. Projected-light composite (RGB-only writes) and spherical
  lights restore state with state blocks; d3d9_uploader is a utility path.
- **Quality selection:** the port renders the BASE (quality-1-named) material XMLs; the original on ps_3_0 hardware renders
  quality-3 variants. 160 base/Q3 pairs differ in .teq; **109 differ in their alpha expressions** (e.g. shaderalphaglow:
  alphaglow.teq vs alphaglow_instancing.teq, shaderanim*: standardanimation vs standardanimation3, terrain_new vs
  terrain_new3); list in `reports/post/alpha_audit.json`. Glow strength will differ until the port selects Q3 materials.
- **State inheritance:** 189 passes write RGB only (hair, ghost, crystal, glass, eparticle...); the original's
  DONOTSAVESTATE leaks that mask into the next effects that never set ColorWriteEnable (34 such effects), while every port
  renderer uses Begin(0) (restore). Alpha may therefore be written where the original kept the previous value.
- The world draws use the port's LINEAR sampler law; the original uses anisotropic x8 for everything (not changed here).

## 5. Risks and live check

Risks: GameWorld path verified by build + fixtures only (regressions do not run it); live look depends on materials
(sections 4); MRT + alpha-blended particles blend velocity/depth as the original would; odd sizes rely on the measured
NVIDIA StretchRect law; the sphere randomness differs from the unknown original seed.
Live check (owner): frame looks less flat (soft glow on alpha-glow/metal/lava materials, not a uniform haze), UI NOT
bloomed, first-person hands ARE bloomed, no frame-edge artifacts beyond a thin dark rim, no motion smear when standing
still, SSAO only as faint darkening at contact edges within fog range; then `DF64_POST=0` for A/B (must equal the
previous client), and `DF64_POST_MOTION_BLUR=0` / `DF64_POST_SSAO=0`; watch FPS and the `post process:` log line.
