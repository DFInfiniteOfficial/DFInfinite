"""Write bounded receipts and maintain only the owned phase-6 handoff section."""
from pathlib import Path
import hashlib
import json
from PIL import Image

HERE = Path(__file__).resolve().parent
PORT = HERE.parent
REPORTS = HERE / 'reports'


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def write(path, text):
    path.write_text(text, encoding='utf-8')


def comparison(a, b):
    assert len(a) == len(b) == 512 * 512 * 4
    differences = [abs(x-y) for x, y in zip(a, b)]
    return {'channels': len(a), 'different_channels': sum(d != 0 for d in differences),
            'max_channel_difference': max(differences), 'mean_channel_difference': sum(differences)/len(a),
            'channels_above_one': sum(d > 1 for d in differences)}


reference = (REPORTS / 'terrain_d3d9.bgra').read_bytes()
hardware = (REPORTS / 'terrain_hardware.bgra').read_bytes()
warp = (REPORTS / 'terrain_warp.bgra').read_bytes()
parity = {'hardware_vs_original_d3d9': comparison(hardware, reference),
          'warp_vs_original_d3d9': comparison(warp, reference),
          'hardware_vs_warp': comparison(hardware, warp),
          'scope': '512x512 S18 terrain-only top-down view, default diagnostic lighting; not interactive world parity',
          'sampling': 'legacySampleGrid: clip.x += clip.w/width; clip.y -= clip.w/height, once at render boundary'}
assert parity['hardware_vs_original_d3d9']['max_channel_difference'] <= 1
write(REPORTS / 'terrain_parity.json', json.dumps(parity, indent=2) + '\n')
for name, pixels in [('terrain_hardware', hardware), ('terrain_warp', warp), ('terrain_d3d9', reference)]:
    Image.frombytes('RGBA', (512, 512), pixels, 'raw', 'BGRA').convert('RGB').save(REPORTS / (name + '.png'))

current = json.loads((PORT/'reports/release_fix/regressions/regression_summary.json').read_text(encoding='utf-8'))
previous = json.loads((PORT/'reports/core_blockers/stream/render_regressions/regression_summary.json').read_text(encoding='utf-8'))
before = {entry['name']: entry for entry in previous}
assert len(current) == len(previous) == 13
regression = {'scripts': 13, 'all_pass': all(entry['exit'] == 0 for entry in current),
              'all_logs_identical_to_preceding_render_candidate': all(entry['sha256'] == before[entry['name']]['sha256'] for entry in current)}
assert all([regression['all_pass'], regression['all_logs_identical_to_preceding_render_candidate']])
write(PORT/'reports/release_fix/final_verification.json', json.dumps(regression, indent=2)+'\n')

identity = {str(path.relative_to(PORT)): digest(path) for path in sorted((HERE/'out/Release').glob('*.exe'))}
for path in [HERE/'out/Release/dfdx11.lib', PORT/'out/native/Release/SFMiddleWare.dll', PORT/'out/java_compat/jtq.class', PORT/'out/java_client/gze.class']:   # 2026-10-31: gze is in the one client set
    identity[str(path.relative_to(PORT))] = digest(path)
write(REPORTS/'checkpoint_hashes.json', json.dumps(identity, indent=2)+'\n')

write(HERE/'IMPL.md', '''# DX11 backend implementation — 2026-10-25

Owner priority is DX11 now, DX12 later. Original gameplay/appearance and the D3D9 reference remain required. All new work is under rebuild64. The playable client still uses D3D9; no runtime selector or main renderer was changed by this module.

| Area | Current coverage | Remaining |
| --- | --- | --- |
| Device, offscreen targets, resize, readback | 18,276 checks each on RTX3090 and WARP | Swapchain, presentation/device-loss lifecycle |
| Existing render::DrawDevice utility adapter | 6,147 GPU checks each on both devices | Full original world routing; four blend modes implemented but not all GPU-accepted here |
| Original effect source and state separation | All449 .teq files preprocess; 847 referenced stage programs, 829 compile SM5, 18 compile failures | Recover failing legacy/assembly/source variants, sampler inheritance and runtime quality selection; compilation is not visual parity |
| API-neutral runtime material data | All449 effect.dfe packs decode;2,960 checks validate real bytecode/stage identities and retained semantics/states; terrain now consumes packed descriptions | 55/470 passes explicitly unavailable (missing/fixed/inherited or failed stages); execution of material state is separate |
| Original shader semantic binding | Reflection-driven stage-local constant buffers, original semantic names, defaults, float/vector, row/column-major4x4 matrices, explicit textures/samplers;16,395 real original terrain/pass-state GPU checks each device | Matrix arrays/skinning, integer/bool uniforms, resource arrays, all original types |
| Fixed-function compatibility wrappers | Original defaultshader/defaultshader_a and seven terrain SM1/2 effects wrapped;73,746 paired D3D9/DX11 checks per device match exactly across18 cases | Fractional-alpha quantization, table/range fog, SM3/MRT/other shader signatures remain unverified |
| Typed material pass state |420/470 authored pass descriptions resolve to typed depth/cull/blend/write-mask/fog/alpha requirements; DX11 mask/additive GPU checks pass each device |50 descriptions explicitly rejected (stencil/point/dither/ambiguous aliases etc); fog/alpha shader emulation pending |
| Authored geometry/textures | Float/normalized/half attributes, D3DCOLOR swizzle on upload copy, original index ranges, BGRA/BC1/BC2/BC3 authored mip/cube uploads | Raw integer-to-float and packed DEC3 conversion explicitly rejected; complete layout/format acceptance pending |
| Real S18 terrain | Original .ter, authored palette and material selection, all13 draws/61,486triangles,8textures; hardware differs from original D3D9 in only334 of1,048,576channels, maximum1 | Other terrain regions/lighting/fog and interactive routing |
| Static props/trees | Paired S18 diagnostic draws2,177 objects/6,799subsets/760,115triangles across9authored effects on RTX3090 and WARP; gaps reported | Hardware S18 tree-only image now exact; WARP forest mismatch, remaining materials/streaming and main routing pending |
| Actors/equipment, environment, effects, UI | Existing D3D9 fallback untouched | DX11 paths and original-reference checks |
| DX12 | API-independent mesh/texture/material data retained | Later backend; not implemented |

## Owner handoff checkpoint

The owner requested Claude to take over the next steps. Codex automation continue-darkfall-x64-roadmap is PAUSED. Read ../CLAUDE_DX11_HANDOFF.md first for exact state, boundaries, commands and prioritized next work. Current module build and targeted tests passed; all started diagnostics exited, no client/private server was launched, QA access0. The main playable game remains D3D9. Metals and animated texture routing is compiled/rendered; water, focused material/time validation, remaining engine paths and full client routing belong to Claude next. Main runtime unchanged; no commits.

## Current static-prop checkpoint

Paired actual S18 draw data renders2,177objects/6,799subsets/760,115triangles through9authored effects. Tree-only hardware comparison is now EXACT:821objects/2,150draws/219,656triangles, all1,048,576channels identical to original-source D3D9 HAL. Independent COLOR probes show original SM1 COLOR output saturation before interpolation (21hardware cases max0; WARP max1). Direct assembled ps_1_1 probes show literal +/-2 becomes +/-1, while ps_2_0 retains +/-2. The original tree shader's legacy assembly uses def c0=2 for its normal decode; its DX11 compatibility lowering now honors that constant range, narrowly gated to those verified ps_1_1 programs. The actual tree dot/texture/diffuse/COLOR probes isolate the path; hardware dot and tree output match exactly. These are original pipeline compatibility laws, not artistic replacements. Details STATIC_PROPS.md, reports/tree_compatibility_verification.json and legacy_constant_range.json.

Latest full selected hardware prop comparison has116channels above1/max255 after adding metals/texture animation; mean0.00197506. Focused metal and animation-over-time acceptance remains pending. WARP forest parity remains OPEN: tree-only mean0.932949/max255 and62coverage pixels differ, despite synthetic COLOR compatibility max1. Do not generalize exact RTX3090 frozen-wind/time tree acceptance to WARP, moving vegetation, other regions or a playable DX11 client. Only4 S18 subsets remain unrouted:3water_coast and1water_mud. New metal/cubemap and animated-texture paths render but still need focused/moving-time fidelity checks. Original material order, assets and main D3D9 fallback remain. Source/capture diagnostics with --color-probe/--texture-probe/--diffuse-probe/--dot-probe are evidence only, never selectable game materials. --vegetation-only captures actual original tree shading; --rigid-only captures4effect subset. Main rendering has not switched to DX11.

## Current fixed-function acceptance

The original SM1/2 defaultshader/defaultshader_a pixel entry points now have explicit wrapper fog/alpha execution; all seven terrain palette variants also compile with the wrapper, and the S18 diagnostic routes authored pass state through it without changing its D3D9 comparison.73,746 paired channel/coverage checks pass EXACTLY on both RTX3090 and WARP against the original-source D3D9 backend across18 cases. Tests include nonempty opaque/cutout coverage, fog disabled/0/.25/.5/1 and out-of-range saturation, source alpha0/127/128/255, NOTEQUAL refs255/0/15, GREATER25 and GREATEREQUAL8. Those source samples become binary alpha through the original authored shader; arbitrary fractional output-alpha quantization is NOT yet accepted. The D3D9 reference uses the same legacy-D3DX31 compiler option as existing prop rendering (the modern D3DX path rejected ps_1_x). Source assets/unwrapped packs are untouched. Wrapper source and actual CSO/reflection hashes live under out/fixed_function. Runtime program controls are explicit float4s, populated by PassState via OriginalProgram; unwrapped shaders continue to reject fog/alpha requirements before GPU mutation. SM3 fog, MRT signatures, range/table fog, stencil and complete prop routing remain unfinished. Detailed evidence FIXED_FUNCTION.md and reports/fixed_hardware.log/fixed_warp.log. Older statements below that fog/alpha are entirely pending describe the pre-wrapper baseline and are superseded for this tested subset.

## Evidence and structure

`compile_original_effects.py` preprocesses through D3DCompiler and copied includes, records authored techniques/passes/render-state assignments, uniform/texture semantics and sampler-state blocks, then compiles ORIGINAL entry points with SM5 backwards compatibility. It does not replace lighting calculations. Reflection verifies actual byte offsets, packing, bindings and stage signatures. The compiler maps original POSITION/COLOR stage semantics to SV_Position/SV_Target, confirmed by reflection and GPU execution. Original assets are never edited. Generated effect descriptions/CSOs live in out/original_effects; full coverage/failures in reports/original_effects.json. Some .teq files are libraries, so449 is not a count of runtime-ready materials.

`original_program.*` owns only DX11 shaders/constants and validates supported binding shapes; required missing textures/samplers fail before state mutation. It does not emulate a whole D3DX effect. `original_geometry.*` uploads API-independent asset data. `legacy_clip.hpp` converts original integer-centered pixel sampling at the rendering boundary; it must be applied once, never to gameplay/camera state. D3DCOLOR vertex data is swizzled BGRA->RGBA only in the uploaded copy, retaining authored CPU bytes.

`effect_data.*` is an API-neutral bounded binary description of original variable/texture semantics, sampler states, techniques, ordered passes, stage profiles and code/failures. There are no Windows/COM types in that contract. Compiler and native runtime preserve unavailable stages explicitly. All449 descriptions decode and829 real shader blobs pass D3D reflection/stage checks;55 of470 passes are explicitly unavailable. The real terrain fixture now selects original techniques/stage code and semantic bindings from this data rather than hardcoding shader-file indices or a semantic-name table. State execution/fog/alpha test are still pending. Runtime report: reports/effect_data_tests.log. Unused inherited/fixed-function passes are not silently considered shaders.

`terrain_scene.cpp` draws real S18 terrain with authored shaders/palettes/textures. `terrain_reference.cpp` uses the existing original-source D3D9 backend in a hidden diagnostic with the same assets, camera, lighting, dimensions and material order. It uses hardware vertex processing. `reports/terrain_parity.json` and PNG/BGRA captures quantify both APIs; this is a terrain-only default-lighting diagnostic, not full-world or FPS acceptance. The uncorrected pixel sampling comparison had mean channel error2.082/max255; the convention correction reduces hardware comparison to mean0.000319/max1. This is a raster convention correction, not a texture/material approximation.

`effect_state.*` resolves case-insensitive authored assignments over explicit inherited state, preserving absent assignments. Unknown states and ambiguous case-aliased duplicates are rejected:420/470 descriptions resolve,50 remain unavailable to this typed subset. `pass_state.*` creates DX11 rasterizer/depth/blend state, including original color-factor-to-alpha mapping, and refuses fog/alpha passes until shader emulation is explicit. GPU checks verify RED-only writes, additive RGB/alpha results and rejection before pipeline mutation, using the original terrain shader on both devices. SourceAlphaSaturate alpha maps to ONE. Stencil/point/dither/flat shading and fog/alpha shader emulation remain. Fresh defaults apply only to fresh-device diagnostics; runtime must inherit rather than reset every pass. This state layer has not been routed into the main game.

## Unimplemented semantics and approximations

No replacement lighting law or new artistic material was introduced. Fixed-function FogEnable and AlphaTestEnable states are retained as explicit emulation requirements, not silently considered implemented. Alpha test, nontrivial fog, render-state inheritance, transparency ordering, multipass material state, skin palettes and original effects still require recovery/reference checks. Terrain parity currently uses original default diagnostic fog density0, so it does not prove fog emulation. Cube/compressed uploads compile and are used where available; the terrain capture alone does not validate every format/mip/cube behavior. Utility sampler MaxLOD0 matches its old utility path; terrain separately uses original trilinear mip filtering and wrap. Other sampler curves/states need explicit mapping.

## Build and reproduce

Set TEMP/TMP to rebuild64\\tmp and MSBUILDDISABLENODEREUSE=1. Build root core libraries first (existing out/native/Release dfassets/dfrender_data; the reference additionally links dfbackend_d3d9). Configure this module with CMake -S rebuild64/dx11_dev -B rebuild64/dx11_dev/out -A x64, then --build rebuild64/dx11_dev/out --config Release. Strict x64 Release /W4 /WX and /MT. Run compile_original_effects.py with no arguments for all original effects; explicit filenames limit the run. Then run compile_fixed_function.py to generate sixteen compatibility effect packs (hardware tree parity verified; focused metal/animation and WARP forest checks remain); the terrain diagnostic now consumes those packs. Run dfdx11_fixed_tests for the paired original material checks. Run dfdx11_original_tests and dfdx11_terrain_scene with --hardware or --warp; dfdx11_terrain_reference produces the original D3D9 capture. Run update_checkpoint.py to write measured receipts. Do not claim failure-free shader coverage:18 stage compilation failures are listed in original_effects.json.

## Next concrete work

Recover/pass-map original material state (including fog and alpha test) with paired D3D9/DX11 fixtures; route static props through the original program/geometry boundary, then skin palettes/actors/equipment, original environment/effects/UI, swapchain and interactive world. Preserve draw order and authored semantics; no prop batching/instancing is authorized here. Keep D3D9 fallback until full original-scene and interactive acceptance. No server/client processes were launched for these DX11 diagnostics; hidden diagnostic processes have exited. Hashes: reports/checkpoint_hashes.json.
''')

status = '''**CURRENT 2026-10-25: owner explicitly pivoted to DX11 after authorizing agent release testing. The two Java release fixes passed the actual GUI action/server respawn path; full build/graphics and all13 regressions passed, all13 logs identical to preceding render candidate. QA clients/private servers stopped after normal quit and71.91s fresh-save wait; QA account access0. Physical hardware-keyboard acceptance remains an owner check (automation emits scan0; the real GUI router was verified with original scan57 events). Earlier active-session/blocked-release notes below are HISTORICAL.**

**DX11 ACTIVE:** dx11_dev now contains hardware/WARP device, portable draw adapter and original SM5 shader/semantic/resource implementation. All449 effect sources preprocess,829/847 referenced stages compile;18 recorded failures. Real S18 terrain renders13draws/61,486triangles with8authoredtextures on both devices. RTX3090 versus original-source D3D9 terrain differs in only334/1,048,576channels, max1, after render-only pixel-grid conversion.8,201 original terrain shader GPU checks pass each hardware/WARP. This is terrain-only diagnostic acceptance, NOT a playable DX11 client. Props/actors/environment/effects/UI, fog/alpha-test state, presentation and main runtime routing remain. Main playable D3D9 fallback unchanged. See dx11_dev/IMPL.md, reports/terrain_parity.json and DX11_ROADMAP.md. No FPS claim.**

'''
path = PORT/'HANDOFF.md'
raw = path.read_bytes()
start = raw.index(b'## Test phase 6 ')
end = raw.index(b'\n## ', start+1)
heading_end = raw.index(b'\n', start)+1
marker = b'**CURRENT 2026-10-25: owner explicitly pivoted to DX11'
body = raw[heading_end:end]
if marker not in body:
    updated = raw[:heading_end] + b'\n' + status.encode('utf-8') + body + raw[end:]
    assert updated[:start] == raw[:start] and updated.endswith(raw[end:])
    path.write_bytes(updated)

write(PORT/'DX11_ROADMAP.md', '''# DX11 migration — active owner priority

Release correction has passed actual Java GUI action/server respawn testing; owner authorized DX11 next and DX12 later. Preserve original appearance/gameplay and D3D9 fallback. Write only rebuild64; localhost only; excluded agent directories/main build/VPS remain off-limits.

Implemented in dx11_dev: explicit hardware/WARP device, offscreen/readback, portable DrawDevice utility adapter, original-effect preprocessing/state inventory/SM5 compilation, reflection-driven semantic constants/resources, original geometry/texture upload and real S18 terrain. GPU checks:18,276 device,6,147 utility,8,201 original shader checks per device.829 of847 referenced shader stages compile;18 failures are recorded. The real terrain comparison matches D3D9 within1 channel level (334 channels differ out of1,048,576). See dx11_dev/IMPL.md for exact scope and limitations.

Next: original material pass state/fog/alpha-test and paired image tests; static props; skinned actors/equipment; environment/effects/weather/UI/first-person; swapchain/lifecycle; main DX11 routing and interactive streaming/combat/HP/death/respawn acceptance. Keep shaders, material data and draw descriptions independent of COM for later DX12. Do not simplify authored visuals to accelerate the migration. No prop batching/instancing yet.

The playable game remains D3D9. Current DX11 checks are hidden diagnostics, not full-world/client acceptance or performance benchmarks. Original32bit~500FPS versusx64~100FPS is an unmatched historical report. Preserve reports/core_blockers/stream/performance_owner_baseline.json; profile the real DX11 client when available. No promise of500FPS from changing API alone. All QA processes stopped; account access0; no native game/runtime rebuild in this DX11 checkpoint. Continue from dx11_dev/IMPL.md.
''')

print(json.dumps({'parity': parity, 'release_regressions': regression, 'hashes': len(identity)}))
