#pragma once
// API-neutral Windows bitmap (.bmp) decoder for the original texture data (no D3D / Windows headers).
// The original client loads every texture through D3DX, which reads all of these; the x64 port only had
// native/bitmap.hpp readBmp24 (24-bit BI_RGB), so 8-bit palettized water LUTs (fresnel_water_linear*.bmp) and the
// 32-bit noise maps (nrand / nmaxangle / nmaxdev) failed with "unsupported bitmap encoding".
// Encodings found in 64bit\Client\data\dev\dfdata (2026-10-25 scan, 2,764 files, all BITMAPINFOHEADER, bottom-up,
// uncompressed): 1-bit palettized 2,619; 24-bit 137; 8-bit palettized 5; 32-bit 3. Supported here: those, plus 4-bit
// palettized, 16-bit (BI_RGB 5:5:5 and BI_BITFIELDS), 32-bit BI_BITFIELDS, top-down rows, BITMAPCOREHEADER /
// V4 / V5 headers. RLE4/RLE8 (absent from the data) are rejected with an explicit error.
// Output = byte-exact D3DX D3DFMT_A8R8G8B8 decode (verified by dfdx11_mod_materials_tests --bmp against
// D3DXCreateTextureFromFileInMemoryEx, every file in the data): BGRA rows top-down, palette alpha 255, 32-bit BI_RGB
// keeps its 4th byte (D3DX loads those files as A8R8G8B8), 16-bit 5:5:5 alpha 255.
#include "render_data.hpp"
#include "texture.hpp"
#include <cstdint>
#include <string>
#include <vector>
namespace df64::bmp {
struct Info {
 uint32_t fileSize=0,pixelOffset=0,headerSize=0,width=0,height=0,compression=0,paletteEntries=0;
 uint16_t bitCount=0;bool topDown=false;
 std::string encoding()const;   // e.g. "8-bit palettized (256 entries) bottom-up"
};
bool isBmp(const std::vector<uint8_t>& bytes);
// Header only; throws std::runtime_error on anything malformed or unsupported.
Info inspect(const std::vector<uint8_t>& bytes);
struct Options {
 bool mipChain=false;   // false: 1 level (as readBmp24). true: full 2x2 box-filtered chain down to 1x1 (D3DX default mip count).
};
// BGRA8 (render::PixelFormat::Bgra8Unorm), straight alpha, colour encoding unspecified (legacy bytes).
render::TextureData decode(const std::vector<uint8_t>& bytes,const Options& options={});
// Drop-in for native readBmp24 at existing call sites: df64::Texture with format 21 (A8R8G8B8), one level,
// so `prepareTexture(bmp::decodeLegacy(bytes))` replaces `prepareTexture(readBmp24(bytes))`. Same bytes as readBmp24
// for 24-bit files (alpha 255).
Texture decodeLegacy(const std::vector<uint8_t>& bytes);
}
