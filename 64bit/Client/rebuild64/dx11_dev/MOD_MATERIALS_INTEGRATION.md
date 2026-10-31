# Last rejected actor materials + BMP loader: integration note (2026-10-25)

Scope: `hairshader.teq` (3 equipment uses, e.g. hum_f_hair01), `lavashadersoft.teq` (waw_signature_dwarf_01 subset 1), and
the BMP gap ("unreadable water layer texture/fresnel_water_linear.bmp: unsupported bitmap encoding", nrand.bmp).
Sources: `src/bmp_texture.{hpp,cpp}` (lib `dfdx11_bmp`, API-neutral), `src/mod_materials.{hpp,cpp}` (lib `dfdx11_mod_materials`),
`src/mod_materials_tests.cpp` (`dfdx11_mod_materials_tests`, build dir `out_mod_materials`), `compile_mod_materials.py`.
Nothing in native/, world_*, actor tests or the shared generators was edited.

Regenerate: build, run `dfdx11_mod_materials_tests --probe` (asm + hair probe evidence), `python compile_mod_materials.py`,
then `dfdx11_mod_materials_tests --bmp` and `dfdx11_mod_materials_tests` (fixtures). Reports: `reports/mod_materials/`.

## 1. BMP fallback (register first; it unblocks the world water layers too)

`bmp::decode(bytes)` -> `render::TextureData` (BGRA8, 1 level; `{true}` = box mip chain). `bmp::decodeLegacy(bytes)` ->
`df64::Texture` format 21, a drop-in for `readBmp24`. Verified byte-identical to D3DX (`D3DXCreateTextureFromFileInMemoryEx`,
A8R8G8B8) on all 2,764 BMPs in the data (`reports/mod_materials/bmp_scan.json`). Replace `readBmp24(bytes)` with
`bmp::decodeLegacy(bytes)` (keep the `bytes[0]=='B'&&bytes[1]=='M'` test) at:
- `src/world_stream11.cpp:181` (water layers; this removes the "unsupported bitmap encoding" gap), `src/prop_scene_data.cpp:31`,
  `src/env_sky.cpp:60`, `src/mod_props.cpp:42`, and the test copies if wanted.
- D3D9 parity: `native/region_objects.cpp:220` and `native/middleware/mw_world.cpp:159` (same one-line swap; link `dfdx11_bmp`
  or move bmp_texture.* into the native asset lib). Otherwise the DX11 and D3D9 stream counters diverge.
`modmaterials::loadTextureFile(path)` does BMP / TGA / DDS by content for new call sites.

## 2. Packs (root `C:\DFInfinite64\rebuild64\dx11_dev\out_mod_materials\packs`)

| Effect | Game pack (enhanced) | Exact pack (classic) | Notes |
|---|---|---|---|
| hairshader.teq | `hairshader_mod` | `hairshader` | exact = ps_1_1 law measured (below); modern = authored intent + strand lighting |
| lavashadersoft.teq | `lavashadersoft_mod` | `lavashadersoft` | exact = original program, laws only; modern = LavaPS intent with nrand.bmp |

`modmaterials::effectInfo(effect)` gives both names. Add the pack root to the actor/equipment pack list (the actor
renderer currently loads `out_actor/skin_effects`; the old `hairshader` pack there is the REJECTED one: it renders the
as-written literals, previous_vs_d3d9 max 18-34, xor 109-176). Remove both effects from the actor rejected list.

Per-draw binding: `modmaterials::bindDx11(program, inputs, frame, legacySampleGrid(viewProjection))` binds every value both
read: world, VP, ambient, planet light dir/colour, fog, `REPTimeParams {total,delta,total,sin}`, `REPMaterialDiffuse` (the
part material diffuse = hair colour), `REBBoundingBoxMin/Max` (object box), `REPLerpPositionDirection` (motion lag vector;
the fixture uses a near-rest {0,.01,0}; never pass exact zero, the original normalizes it), `REEnvWindParams`, `REEnvWindDirection`.
Textures: `LinearSampler_2` = SF_DEFAULT texture; lava also `NormalSampler` = shader XML Texture1 (`texture/nrand.bmp`,
via `bmp::decode`, mip chain recommended). Hair needs no eye position: the modern VS solves it from the VP.
Same rules for D3D9 (classic): the original effects run unchanged; bind REPTexture1 = nrand for lava (D3DX loads BMP).

## 3. Evidence

- Hair ps_1_1 probe (`out_mod_materials/probe/hair_ps11_probe.json`): original PS through legacy D3DX31 on the D3D9 HAL,
  1,024 known texels, raw RGBA readback. Literals as written: max error rgb 120 / alpha 51. Literals clamped to 1
  (def c2.w=5 -> 1, c3.w=1.25 -> 1): max rgb 1 / alpha 0. So the shipped hair used alpha = tex.a (85% opaque body) and a
  0..0.2 highlight blend, not the authored /0.8 and *5. Exact pack vs D3D9 on hum_f_hair01 (3 views): max 1, coverage XOR 0.
- Lava: ps_1_1 asm has no out-of-range literal (only 0.3; `mul_x2`/`mul_d2` modifiers). Exact pack vs D3D9, 3 times: max 1, XOR 0.
  The technique's PS1_1 never samples nrand.bmp (only the unused `LavaPS` does).

## 4. Modern packs (owner direction: look better, gameplay unchanged; render-only)

- `hairshader_mod`: original vertex motion statement for statement; restores the authored alpha (a/0.8, body opaque) and the
  untinted highlight band; Kajiya-Kay diffuse + two shifted specular lobes, strand direction from the texture's own fibres
  (mip-5 luminance gradient) in a screen-derivative tangent frame; view-facing normals for the two-sided cards; texels under
  alpha 0.4 are discarded (no depth written by invisible fringe). Same pass states (blend, ZWrite, cull none).
  Known limits: card facets still visible, strand ends cut harder than the soft original fringe, a thin dark rim at some edges.
- `lavashadersoft_mod`: 4-octave nrand fbm drives flow distortion of lava.dds; molten ridges (lava alpha) self-lit, crust lit
  by the original Diff; the original per-vertex |sin|^3 heat pulse kept but never black. Alpha output = PS1_1's (b.a*Diff.a/2).
