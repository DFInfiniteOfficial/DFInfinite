#pragma once
// D3DX9-compatible text for the DX11 2D UI (API-neutral: GDI + Uniscribe only, no D3D types).
// Reproduces what ID3DXFont (d3dx9_39, the runtime the live UI loads) does, as measured by dfui11_probe
// (reports/ui11/d3dx_probe.json):
//   - font: CreateFontIndirectW with the D3DXCreateFontA arguments; D3DX turns quality 0 (DEFAULT) into 4
//     (ANTIALIASED_QUALITY) [probe: D3DXFONT_DESC.Quality and the DC's LOGFONTW both read 4];
//   - glyph image: ExtTextOutW(ETO_GLYPH_INDEX) of the single glyph, white on black, antialiased grey -> alpha,
//     RGB white [probe: ETO matches GetGlyphData texels; GGO_GRAY8 levels do not (GDI text gamma)];
//   - glyph box: the ink bounding box (alpha != 0) of the rendered glyph, ink left of the pen / above the line top
//     dropped, grown by one empty pixel per side; GetGlyphData cell offset = box origin relative to (pen, line top)
//     [probe column-0 evidence + dfui11_tests: GGO black-box sizes are off by one for ~3% of glyphs];
//   - pens: hinted advances without kerning, line height tmHeight, no '&' prefix processing, clipping of glyph
//     quads to the layout rectangle unless DT_NOCLIP [probe: logged ID3DXSprite::Draw calls of DrawTextW].
#include "ui2d_backend.hpp"
#include <windows.h>
#include <usp10.h>
#include <cstdint>
#include <map>
#include <memory>
#include <string>
#include <vector>
namespace df64::ui11 {
struct GlyphImage {
    int32_t cellX=0,cellY=0;          // offset of the image from (pen x, line top)
    int32_t width=0,height=0;         // image size incl. D3DX's 1-pixel empty border
    std::vector<uint8_t> alpha;       // width*height, row-major
    bool empty=true;                  // no non-zero texel (never drawn)
};
// One glyph quad of a laid-out text: screen rectangle [x,x+src.right-src.left) x [y,...) showing image texels src.
constexpr uint32_t kFallbackBit=0x80000000u;   // GlyphQuad::glyph of a font-linked (fallback) character cluster
struct GlyphQuad {uint32_t glyph=0;int32_t x=0,y=0;ui2d::RectI src{};};

class GdiFont {
public:
    explicit GdiFont(const ui2d::FontDesc& desc);   // throws std::runtime_error when GDI refuses the font
    ~GdiFont();
    GdiFont(const GdiFont&)=delete;GdiFont& operator=(const GdiFont&)=delete;
    const GlyphImage& glyph(uint32_t index);
    int32_t lineHeight()const{return metrics_.tmHeight;}
    int32_t ascent()const{return metrics_.tmAscent;}
    const LOGFONTW& logFont()const{return logFont_;}
    // ID3DXFont::DrawTextW layout of text (stops at the first NUL like DrawTextW(..., -1, ...)) in rect with DT_* format.
    // Returns the text height (D3DX return value); textWidth = widest line (DT_CALCRECT width).
    int32_t layout(const std::wstring& text,const ui2d::RectI& rect,uint32_t format,std::vector<GlyphQuad>& out,int32_t* textWidth=nullptr);
private:
    struct Shaped {std::vector<uint32_t> glyphs;std::vector<int> advances;std::vector<GOFFSET> offsets;std::vector<int> charOfGlyph;std::vector<SCRIPT_LOGATTR> attrs;};
    void shape(const std::wstring& s,Shaped& out);
    LOGFONTW logFont_{};HFONT font_=nullptr;HDC dc_=nullptr;HGDIOBJ oldFont_=nullptr;TEXTMETRICW metrics_{};void* cache_=nullptr;
    std::map<uint32_t,GlyphImage> glyphs_;
    // Characters the font has no glyph for: drawn as text (GDI font linking) under ids kFallbackBit | n.
    std::map<std::wstring,uint32_t> fallbackIds_;std::vector<std::wstring> fallbackText_;
};
// D3DXCreateFontA argument mapping (FontDesc -> LOGFONTW) used by GdiFont; exposed for the tests.
LOGFONTW d3dxLogFont(const ui2d::FontDesc& desc);
}
