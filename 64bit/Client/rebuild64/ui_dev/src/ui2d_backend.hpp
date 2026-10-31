#pragma once
// 2D UI layer (specs/requests/01_ui_2d.md): graphics-API-independent contract between the SF2DRequestManager /
// SF2DScene model (ui2d_scene.hpp) and a renderer. No COM objects, device pointers or D3D types cross this boundary;
// the D3D9 + D3DX implementation is ui2d_d3d9.hpp (createD3D9Backend). A later modern-DirectX backend implements the
// same interface.
#include <array>
#include <cstdint>
#include <string>
#include <vector>
namespace df64::ui2d {
using FontId=uint32_t;      // 0 = none
using TextureId=uint32_t;   // 0 = none
struct RectI {int32_t left=0,top=0,right=0,bottom=0;};

// D3DXCreateFontA arguments (01250d10 -> 01250df0 descriptor; SFRenderFont cache key = these ints + face) [D].
struct FontDesc {
    int32_t height=0,width=0,weight=0,mipLevels=0;bool italic=false;
    uint32_t charSet=0,outputPrecision=0,quality=0,pitchAndFamily=0;std::string face;
    bool operator==(const FontDesc& o)const{return height==o.height && width==o.width && weight==o.weight && mipLevels==o.mipLevels && italic==o.italic
        && charSet==o.charSet && outputPrecision==o.outputPrecision && quality==o.quality && pitchAndFamily==o.pitchAndFamily && face==o.face;}
};
struct TextureSize {uint32_t width=0,height=0;};
// Level-0 alpha channel of a texture as the D3DX scratch A8R8G8B8 copy reads it (01317a20) [G].
struct AlphaImage {uint32_t width=0,height=0;std::vector<uint8_t> alpha;};
enum class AlphaResult {ok,missing,failed};

// One sprite draw (012113b0 / 01211830). Coordinates are back-buffer pixels, origin top-left.
struct SpriteDraw {
    TextureId texture=0;
    bool useSource=false;RectI source{};          // old-GUI clip model: source rectangle in texels
    bool scissor=false;RectI scissorRect{};       // new-GUI clip model (DAT_0198ddb3): screen-space scissor
    float x=0,y=0;                                // draw position (top-left of the source rectangle)
    enum class Transform {none,scale,rotate} transform=Transform::none;
    float scaleX=1,scaleY=1;bool rotateScales=false;   // rotate: T(-centre) * Rz(rotation) [* S] * T(position)
    float rotation=0;std::array<float,3> centre{};
    uint32_t color=0xffffffff;                    // packed D3DCOLOR a<<24|r<<16|g<<8|b
};
// One text draw (01211060): ID3DXFont::DrawTextW(sprite, text, -1, &rect, format, color) inside the sprite batch.
struct TextDraw {
    FontId font=0;const std::wstring* text=nullptr;RectI rect{};uint32_t format=0;uint32_t color=0;
    bool scissor=false;RectI scissorRect{};       // UsePostClippingRectangle
};
// Hardware cursor update (01211c90).
struct CursorUpdate {TextureId texture=0;int32_t hotX=0,hotY=0,x=0,y=0;bool properties=false,position=false;};
// Second pass after the sprite batch (01211d90): identity WORLD/VIEW/PROJECTION, points in clip space.
struct PolyLineDraw {const std::vector<std::array<float,3>>* points=nullptr;uint32_t color=0;};

class Backend {
public:
    virtual ~Backend()=default;
    // 01210be0 draws only when TestCooperativeLevel()==D3D_OK.
    virtual bool ready()=0;
    virtual int32_t logPixelsY()=0;                       // GetDeviceCaps(GetDC(NULL), LOGPIXELSY)
    virtual FontId acquireFont(const FontDesc& desc)=0;   // find-or-create, refcounted; 0 = failure
    virtual void releaseFont(FontId font)=0;
    // Name relative to the texture root (callers add "dds/"). Name-keyed, refcounted; 0 = failure.
    // cursorFormat: load as A8R8G8B8 (IDirect3DDevice9::SetCursorProperties requires it).
    virtual TextureId acquireTexture(const std::string& name,TextureSize& size,bool cursorFormat)=0;
    virtual void releaseTexture(TextureId texture)=0;
    virtual AlphaResult readAlpha(const std::string& name,AlphaImage& out,std::string& error)=0;
    // SF2DSpriteDC surface (0124e270): a dynamic texture of the browser buffer size; exactSize = device kept the size.
    virtual TextureId createSurfaceTexture(int32_t width,int32_t height,bool& exactSize)=0;
    // [2026-10-28] copy BGRA pixels into a surface texture: rect in texels (clamped to the texture), src points at texel (0,0)
    // of a source with srcStride bytes per row (00d13400 LockRect + row copy). Default: nothing (blank surface).
    virtual void updateSurfaceTexture(TextureId,const uint8_t* /*src*/,uint32_t /*srcStride*/,const RectI& /*rect*/){}
    // Windows cursor: SetCursor(gdi ? LoadCursor(IDC_ARROW) : NULL).
    virtual void gdiCursor(bool arrow)=0;
    virtual void updateCursor(const CursorUpdate& update)=0;
    virtual void removeCursor()=0;                        // ShowCursor(FALSE) + SetCursorProperties(0,0,NULL)
    // One frame: begin() .. draws .. end(), then polyLine() calls, then finish(); all inside BeginScene/EndScene.
    virtual void begin()=0;
    virtual void draw(const SpriteDraw& sprite)=0;
    virtual void draw(const TextDraw& text)=0;
    virtual void end()=0;
    virtual void polyLine(const PolyLineDraw& line)=0;
    virtual void finish()=0;                              // restores the Z states changed by begin() (port deviation)
    virtual void lostDevice()=0;                          // ID3DXSprite/ID3DXFont OnLostDevice
    virtual void resetDevice()=0;                         // OnResetDevice
};
}
