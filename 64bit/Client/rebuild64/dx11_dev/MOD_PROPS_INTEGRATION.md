# Non-water prop materials: integration note for world_stream11 (2026-10-25)

Scope: the non-water subsets world_stream11 still skips ("shader integration pending"): alphaglowmetal (35), sailshader (16),
armoursharp_cw (4), tarshader (2), plus the one shaderpropsckey subset with an empty authored texture. Water belongs to another agent.
Sources: `src/mod_props.{hpp,cpp}`, `src/mod_props_tests.cpp` (`dfdx11_mod_props_tests`, built in `out_mod_props`),
`compile_mod_props.py`. Images/metrics: `reports/mod_props/`. Packs: `out_mod_props/packs/<name>/effect.dfe`.
world_stream11 itself was NOT edited.

## Packs (all compile; DX11 hardware rendered)

| Authored effect | Pack to load in game | Kind | Laws / changes |
|---|---|---|---|
| alphaglowmetal.teq | `alphaglowmetal` | original program | vs COLOR saturate; ps fog/alpha wrapper. Legacy asm uses a real `mul_x4` modifier, so no constant lowering. |
| sailshader.teq | `sailshader_mod` | MODERN vertex motion, original pixel shader | wind-driven billow (see below); vs COLOR saturate; ps wrapper. `sailshader` (original) pack also exists for D3D9 comparison. |
| armoursharp_cw.teq | `armoursharp_cw` | original program | same laws as armoursharp: legacy ps asm byte-identical to armoursharp's (def c0=2 clamped to 1). |
| tarshader.teq | `tarshader` | original program | vs COLOR saturate (Diff = light + ambient is unsaturated in source); ps wrapper. Legacy D3DX binds Tex0 on stages 0 and 1 (`out_mod_props/asm/legacy_stages.json`), so the SM5 single `LinearSampler_2` resource is correct. nrand.bmp (Texture1 record) is never sampled. |

Regenerate: build `dfdx11_mod_props_tests`, run it with `--legacy-asm` (assembly evidence), then `python compile_mod_props.py`.

## Exact changes in `src/world_stream11.cpp` (PropWorld::Impl::draw)

1. `supported` set: add `"alphaglowmetal.teq","sailshader.teq","armoursharp_cw.teq","tarshader.teq"`.
2. `metal`: `file=="armoursharp.teq"||file=="prop_alphametal.teq"||file=="alphaglowmetal.teq"||file=="armoursharp_cw.teq"`.
   Both new metals author 2 texture records (SF_DEFAULT + skin_damage.dds), so the existing `textures.size()==2` metal contract accepts them.
3. `tex0Only`: add `file=="tarshader.teq"` (2 records: SF_DEFAULT + nrand.bmp; only Tex0 is sampled). sailshader has 1 record and passes the default contract.
4. `d.timeParams`: add `file=="alphaglowmetal.teq"||file=="armoursharp_cw.teq"||file=="sailshader.teq"||file=="tarshader.teq"`.
5. Wind for sails WITHOUT the bounds requirement: add `bool wind=false;` to `PropDraw` (world_stream11.hpp) and set
   `d.wind=file=="sailshader.teq";`. Do not route sails through `windBounds` (that path rejects objects without authored bounds; the sail needs none).

## Exact changes in the DX11 backend (`world_stream_scene.cpp` DX11World, and the same in the future DX11 WorldRenderer)

1. Pack roots: append `L"C:\\DFInfinite64\\rebuild64\\dx11_dev\\out_mod_props\\packs"` to the `packs` list.
2. Pack name: in `makeMaterial`, load `sailshader_mod` for `sailshader.teq`; every other effect keeps `stem(effect)`.
   (Equivalent: `modprops::effectInfo(effect)->pack` from `mod_props.hpp`.)
3. Per-draw binding (existing code already covers metals: `Environment_Sampler` cube + sampler, `REPViewMatrix`,
   `REPProjectionMatrix` (legacySampleGrid), `REEnvPlanetaryLightDir1`; and `REPTimeParams` when `d.timeParams`). Add:
   `if(d.wind){const auto w=render::windParams(lighting);const auto o=render::windDirectionObjectSpace(lighting,d.world);const auto dir=render::windDirection(lighting);program.floats("REEnvWindParams",w.data(),4);program.floats("REEnvWindDirectionObjectSpace",o.data(),3);program.floats("REEnvWindDirection",dir.data(),3);}`
4. `REPTimeParams` must be the real runtime value `{total, delta, total, sin(total)}` (region_objects.cpp layout). The
   stream fixture currently passes zeros: at t=0 the glow pulse, the armour rotation and the tar shimmer are frozen and the
   sail only shows its wind push. Reference binding of every value: `modprops::bindDx11` in `src/mod_props.cpp`.

## D3D9 runtime parity warning

`dfdx11_world_stream` requires the DX11 model's counters to equal the native `RegionRenderer` (region_objects.cpp) every frame.
Enabling these four effects only in world_stream11 will make the subset/texture/effect counters diverge from the D3D9 runtime.
Either make the same supported-set/flag change in `native/region_objects.cpp` (all four ORIGINAL effects compile and draw under
legacy D3DX; the D3D9 sail uses the original program without wind) or relax that gate for these effects. Owner rule: the
arena/main client get the same fix.

## Modern sail (sailshader_mod)

Why: the original sail displacement `sin(TOTAL_TIME*(x+y+z)*0.2)` puts time into the spatial frequency, so neighbouring vertices
drift out of phase as uptime grows (sails crumple into noise after hours of server/client time), and it ignores wind.
Replacement (vertex only, pixel shader untouched): authored freedom mask kept (`saturate(1 - vertex colour green)`, pinned edges
stay still); steady down-wind push growing with `REEnvWindParams.x` Strength; slow gust swell (`.z` GustSpeed); travelling flutter
wave with phase `space*k - time*w` whose speed follows `.w` Speed and amplitude `.y` Turbidity (stable at any uptime); a small
idle breathing in calm air. Same lighting law as the original (two-sided diffuse + 0.3, bump light quaternion). Gameplay unaffected
(render-only; collision unchanged).

## shaderpropsckey empty texture (authored intent + fallback)

Evidence (`reports/mod_props/mod_props_hardware.json` "empty_textures"): 6 placements in the scanned pages, not 1. These are
shelf_books_desk_collection_01 subset 11 (t18 x1, t19 x2), arcanist_01 subset 11 (t19, u19) and shelf_misc_desk_collection_01
subset 9 (u19). All use the global ShaderPropsCKey.xml (defaultshader_a). The object XML has an explicit `<Texture0><SFString Value=""/>`
record, and the .sfm material has NO embedded texture name. Authored intent from the geometry: subset 11 is a 4.7 cm piece
inside the inkwell (between the inkwell body, subset 9, and the quill, subset 10), i.e. the INK. There is no hidden texture to
recover; the data really is empty.
Fallback (evidence-gated, not invented): in D3D9 the original effect with a NULL stage samples (0,0,0,1), so the ink renders
opaque black (alpha 1 passes the alpha test). The DX11 fixture binds a 1x1 BGRA (0,0,0,255) texture for these subsets. Close
views match D3D9-with-NULL with coverage XOR 0 and identical ink pixels (`shaderpropsckey_*_close_*` PNGs; the remaining deltas
come from context props). Black ink is also the plausible art intent.
Integration: in world_stream11, replace the `"empty or missing explicit texture"` gap with this, ONLY when the override
record exists with an empty name: use a shared resident 1x1 (0,0,0,1) texture id (e.g. a reserved id 0xFFFFFFFF uploaded once)
and draw the subset. The same change is needed in region_objects.cpp for D3D9 parity (bind NULL there).
Not proven: whether the original engine binds NULL or skips the subset for an empty name. Either way the result is a 5 cm black blob.

## Fixture results (RTX 3090, `reports/mod_props/`)

- Placements found exactly as the gap logs: alphaglowmetal 35, sailshader 16, armoursharp_cw 4, tarshader 2.
- Original packs vs D3D9 original source (whole frame incl. context props): mean 0.0008-0.12, coverage XOR <= 49 at t=0/4.37,
  apart from sail object views at t=4.37 (XOR 166 from the original's position-dependent wave) and one context-heavy shelf view.
  No exactness gate was applied (owner: speed first).
- Motion (game packs, mean channel delta per 0.5 s): armoursharp_cw smelter fan 3.0 (spins), alphaglowmetal 1.1 (glow pulse
  in alpha + colour), tar 0.011 (slow shimmer), sail 0.03 at authored wind. Sail wind response: calm->authored 0.12,
  authored->strong 0.26 (visible billow in `sailshader_fightersguild_medium_02_wind_calm_authored_strong.png`).
- DX11 GPU time of the target subsets per frame: <= 0.0055 ms (tar lake largest).
