# 2D UI layer (PLAYABLE_DESIGN chunk D): implementation notes

Written 2026-10-25 (Claude, isolated UI agent). **Compile-only, NOT tested, NOT integrated**: nothing was run or
launched, no existing file was modified. Spec: `specs/requests/01_ui_2d.md` (addresses and [D]/[G]/[I] tags there).
Integration: `ui_dev/INTEGRATION.md`.

## 1. Files (`rebuild64/ui_dev`)

| File | Content |
|---|---|
| `src/ui_integration.hpp` | narrow interface: `Ui2DSystem` (handles/dispatch/render/deviceLost/deviceReset/windowActive/enabled), `setNewInputMethod` |
| `src/ui2d_backend.hpp` | graphics-API-independent renderer contract (`Backend`, `SpriteDraw`, `TextDraw`, `PolyLineDraw`, `FontDesc`, ids) |
| `src/ui2d_scene.hpp/.cpp` | SF2DScene: map A (drawables), map B (fonts), Z multimap, per-frame draw vector, object structs |
| `src/ui2d_system.cpp` | SF2DRequestManager (dispatcher 01314d00, 9 handlers, receipt 01314c00) + draw pass 01210be0 |
| `src/ui2d_d3d9.hpp/.cpp` | D3D9 + D3DX backend: ID3DXSprite, ID3DXFont cache, texture cache, scissor, line pass, cursor |
| `src/ui2d_linkcheck.cpp` | link-check executable (never run) |
| `tools/integrate.ps1` | applies INTEGRATION.md to copies (check) or the real files (`-Apply`) |
| `CMakeLists.txt` | isolated build: `dfui2d` static lib, `dfui2d_linkcheck`, `dfui2d_icheck` (patched-copy compile) |

Build (TEMP/TMP = `rebuild64\tmp`): `cmake -S rebuild64\ui_dev -B rebuild64\ui_dev\out -G "Visual Studio 17 2022" -A x64`
then `cmake --build rebuild64\ui_dev\out --config Release`. Result 2026-10-25: rc=0, no warnings under
`/W4 /WX /permissive- /guard:cf`; `dfui2d.lib`, `dfui2d_linkcheck.exe` (links against read-only copies of mw_core,
proxy_runtime, generated proxy tables/structs, texture/graphics/render_assets/asset_io) and the three patched
integration sources compiled.

## 2. Requests implemented

All go through `Ui2DSystem::dispatch`; every handler except 0x62d returns a result and gets the per-family receipt
**0xdb `ny`** (`ada` = request ada, `ckF` = created GUID or all-ones, `pt` = request GUID, `cW` = result) when Receipt
is set, or ConditionalReceipt and result != 0. Results 0 / -1 / -2 / -5 as in the spec.

| id | class | handler | implemented |
|---|---|---|---|
| 0x93 | ieg Font | 01316630 | create: height `-MulDiv(size, LOGPIXELSY, 72)`, `D3DXCreateFontA(h,0,weight,0,italic,0,0,0,pitch=0,face)`, descriptor-keyed refcounted cache; delete (-5 absent, -1 not a font) |
| 0x94 | aba Life | 01316280 | bit 1 remove + per-type destroy (texture/font release, cursor hide), bit 2 existence check |
| 0x95 | cld base | - | "Unknown 2D Request" log + Unimplemented, no receipt (same for any other id routed here) |
| 0x96 | hgg Scroll | 01315690 | stored, never drawn; create ignores AssignGUID/Visible/ZPos; modify returns -2 if no bit applied |
| 0x97 | hrt SpriteDC | 01316990 | blank (transparent) managed A8R8G8B8 texture W x H if both > 3, else -1; drawn like a sprite (Translation, clip as source rect); no browser host |
| 0x98 | gsw Sprite | 01315ae0 | create (texture `dds/<name>`, -1 + destroy on failure), delete bit 2, modify in handler order, 013e4b20 clip model, scissor mode under the new-GUI flag, scale / rotation transforms |
| 0x99 | eep Text | 01314f70 | create / modify in handler order, DisplayMethod -> DT_* mapping, UTF-8 -> UTF-16 (<= 0x1000), post-clip scissor; mask 0x800 only sets GroupID (no delete) as in the original |
| 0x9a | jk Cursor | 01316ff0 | GDI arrow, D3D hardware cursor (`SetCursorProperties` / `SetCursorPosition`), texture without `dds/` prefix |
| 0x461 | dmu PolyLine | 01317460 | stored; second pass after the sprite batch, identity transforms, FVF XYZ, lighting + ambient colour, LINESTRIP |
| 0x62d | jog TextureInfo | 01317a20 | typed reply **0x62e `imi`** (no receipt): bit 1 size, bit 2 bounds + LSB-first hit bitmap (alpha/255 >= cutoff) from a D3DX scratch A8R8G8B8 point-filtered copy; missing texture -> cW -5 |

Draw pass (`render()`): Z-ascending draw vector; text (alpha != 0, font from map B, missing font logged once), sprite
and spriteDC (alpha != 0), cursor update; scroll never drawn; then polylines on top regardless of Z. States:
ZENABLE/ZWRITEENABLE off, `ID3DXSprite::Begin(D3DXSPRITE_ALPHABLEND)`, sampler 0 ADDRESSU/V WRAP after Begin.
Colours: byte = f >= 1 ? 255 : f > 0 ? lrint(f*255 + 0.5) : 0, packed a<<24|r<<16|g<<8|b.

`setNewInputMethod(bool)`: process-global flag (original global 0198ddb3). When set, a clipped sprite is drawn whole
at its base position with a screen-space scissor of its clip rect (Flush / scissor on / draw / Flush / off); otherwise
the old source-rectangle model.

## 3. Graphics-API separation

`ui2d_scene` + `ui2d_system` contain no D3D types; they produce `SpriteDraw`/`TextDraw`/`PolyLineDraw`/`CursorUpdate`
for a `Backend`. The D3D9 backend reuses the existing DDS reader + uploader (`readTexture`/`uploadTexture`,
`native/texture.cpp`, `graphics.cpp`) and falls back to `D3DXCreateTextureFromFileInMemoryEx` (from-file size/format/
mips, managed pool) for formats `readTexture` does not support. A future modern-DirectX backend implements `Backend`;
text would then need an ID3DXFont-metric-compatible rasterizer (Java measures with GDI via SFJNIUtils).

## 4. Assumptions (port decisions, not original evidence)

- D3DX runtime chosen at run time: System32 `d3dx9_39.dll` (the version the original middleware imports), then
  `D3DX9_43.dll` beside SFMiddleWare.dll (private copy from the toolchain, copied by the CMake post-build line), then
  System32 `d3dx9_43.dll`. ID3DXSprite/ID3DXFont interfaces are taken as identical across 9_39/9_43 (header 9.29).
- Texture root `dfdata\texture\` + `dds/<name>`; cache key = lower-case, `\` -> `/` [I]. Textures are loaded
  synchronously and released at refcount 0 (no placeholder texture: an id without a loaded texture is not drawn).
- Z states are restored after the 2D pass (`Backend::finish`); the original leaves ZENABLE/ZWRITEENABLE off. The line
  pass also restores material/ambient/shaders/FVF/declaration (original: lighting + transforms only).
- Scissor rectangles are clamped to the viewport; an empty/inverted one skips the draw.
- Duplicate ObjectGUID create: the previous object is kept as an owned orphan and stays drawn while visible (mirrors
  the 01266b90 leak [G]).
- AssignGUID uses the host's GUID stand-in (`GameWorld::newLocalGuid`); GUID release (0120b1c0 vtbl[2]) not modelled.
- Rotation matrix `T(-centre) * Rz * [S] * T(position)` (row vectors), as in the spec [G, garbled in Ghidra].
- Cursor texture bit: 8 (Java constant) although the wire condition for TextureName is `(Type & 0x81)`.
- SpriteDC: Clipping applies only at create (spec [G]); CallID stored, no browser registry; texture stays blank.
- TextureInfo: size from the loaded texture (file size via the existing reader), bitmap from a separate scratch decode
  of the same file (original decodes from the cached texture's level 0).
- Focus: the only native 2D focus behaviour modelled is re-applying hardware cursor properties after re-activation;
  widget focus is Java-side.
- No 2D frame before a scene camera exists unless the INTEGRATION.md `overlayFrame()` edit is applied (load screen).

## 5. To verify later (test/fix phase)

- First launch with the integration: old GUI (`dpi`) sprites/texts appear, every dpi request gets exactly one `ny`
  (no "No pending request" errors in Java), `buc` gets `imi` for every jog and widgets then create their sprites;
  font receipts arrive only when Receipt is set (buc does not set it).
- Z order direction (0127d250 ascending) and sprite (layer/1000*0.5+0.1) vs text (layer/10000) layering on screen.
- Text metrics vs Java SFJNIUtils measurements (truncation/wrapping), DT mapping, post-clip scissor; whether FontPitch
  reaches D3DXCreateFontA (two stores to `[esp+0x40]` in 01316630); LOGPIXELSY under DPI awareness of java.exe.
- Clip model: old-GUI source-rect path vs `UseNewGUI` (config `hip.ika`) scissor path; float->int conversions of
  text RECT and clip (truncation assumed).
- Matrix order with UseScaling + UseRotation (re-read 012113b0 disassembly).
- SFColorRGBA field mapping (generated struct a,b,g,r by name) on real requests.
- Wire/JNI presence: UseScaling is present only for `(hEY & 0x9)` in the generated table; if the JNI conversion
  honours that, a lone bit-4 UseScaling change reads false. Same check for other conditional gsw/eep fields.
- Old-GUI text deletion leaves texts (mask 0x800 only sets GroupID): confirm against the original or find the other
  cleanup path (GroupID consumers).
- 2D enable byte (+0x08) writer and `setLoadScreenVisible` readers; the load screen before any camera.
- TextureInfo bitmap for widths not multiple of 8 (Java stride (w+7)/8); textures whose original load size differs
  from the file (pow2 rounding in 0124f9f0?); synchronous load cost on first GUI open.
- Hardware cursor: no Java sender expected; check it does not fight mw_window's HCURSOR table.
- Device lost/reset: OnLostDevice/OnResetDevice once GameWorld implements reset.
- Polyline pass with the port's 3D state (worldbuilder only).
- x86 oracle: not affected (no x86 build of the 2D layer).
