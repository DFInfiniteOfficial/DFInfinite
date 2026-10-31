#pragma once
// DX11 port of the original post-process graph (POST_PROCESS_IMPL.md; D3D9 reference native/post_process_d3d9.*).
// Same targets, sizes, order, effects (original pp_*.teq compiled to SM5 by compile_post_effects.py with the original
// SSAO_ENABLE / SHADER_MB_ENABLE macros), parameters, UV law, square intermediate, 1-px shrunk rects + scissor and
// never-written borders (cleared 0 at creation, as 013aaac1/013aab7f). Conventions: OriginalProgram for the original
// pixel programs, no sRGB anywhere (B8G8R8A8_UNORM targets, exact alpha), the D3D9 -0.5 quad converted ONCE to the
// DX11 pixel-centre grid (legacySampleGrid law: x+0.5, y+0.5).
#include "device.hpp"
#include "post_process_law.hpp"
#include <filesystem>
#include <memory>
#include "../../native/df64_paths.hpp"
namespace df64::dx11::post11 {
struct Options {
    post::Settings settings;
    // Sampler filter law the stages inherit: original 012c5fb0/012c6200 = anisotropic min/mag, linear mip, max aniso 8
    // on ps_3_0 hardware. linearFilter forces MIN_MAG_MIP_LINEAR (fixture isolation only).
    bool linearFilter=false;UINT maxAnisotropy=8;
    std::filesystem::path packs=df64path::port()/L"dx11_dev/out_post/post_effects";
};
class PostGraph11 {
public:
    PostGraph11(Device& device,uint32_t width,uint32_t height,const Options& options);
    ~PostGraph11();
    PostGraph11(const PostGraph11&)=delete;PostGraph11& operator=(const PostGraph11&)=delete;
    bool active()const;bool sideTargets()const;const post::Sizes& sizes()const;post::Constants& constants();
    // 013aa8c0 + 013cb790: RT0 = scene cleared to clearColor & 0xFFFFFF (alpha 0), RT1 velocity / RT2 depth cleared 0,
    // the caller's depth-stencil kept (shared depth).
    void begin(ID3D11DeviceContext* context,uint32_t clearColor,ID3D11DepthStencilView* depth);
    // 013cba20: unbind RT1..2 and SRVs, depth -> half-size depth (StretchRect LINEAR lowering, measured by post11_tests).
    void endSideTargets(ID3D11DeviceContext* context);
    // 013ac4c0: S1..S4; S4 into `backBuffer` (width x height).
    void run(ID3D11DeviceContext* context,const post::Frame& frame,ID3D11RenderTargetView* backBuffer);
    // Fixture access.
    ID3D11Texture2D* scene()const;ID3D11Texture2D* down()const;ID3D11Texture2D* square()const;ID3D11Texture2D* bloom()const;
    ID3D11Texture2D* velocity()const;ID3D11Texture2D* depth()const;ID3D11Texture2D* depthScaled()const;
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
}
