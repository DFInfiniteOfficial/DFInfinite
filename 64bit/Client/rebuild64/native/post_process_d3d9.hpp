#pragma once
// Original SFPostProcessManager (sfmiddleware 013aa330..013ad0a0) and the SFEffectRenderTargetManager side targets
// (013ca130..013cbcc0), D3D9 path of the playable client. POST_PROCESS_IMPL.md has the address-by-address recovery.
// Graph: scene -> T_scene (BBW x BBH A8R8G8B8, backbuffer depth) ; S1 013ab390 down (centred W8 x H8 crop -> W8/4 x H8/4)
// ; S2 013ab550 alpha bright pass -> square (W8/4+2)^2, 1-px shrunk rects + scissor ; S3 013ab810 bloom -> W8/4 x H8/4,
// 1-px shrunk + scissor ; S4 013aba80 composite (scene, bloom, velocity G16R16F, depth R32F, half depth R32F, 4x4 sphere)
// -> the saved backbuffer. All draws: XYZRHW|TEX4 strip at -0.5, four identical texcoord sets (013abfd0).
#include "graphics.hpp"
#include "legacy_effect.hpp"
#include "post_process_law.hpp"
#include <array>
#include <cstdint>
#include <memory>
#include <string>
#include <vector>
namespace df64::post {
// 013caa90 side-target caps gate.
bool sideTargetCaps(const D3DCAPS9& caps);
// 012c5fb0 + 012c6200: global sampler law for samplers 0..MaxTextureBlendStages-1. min/mag/mip LINEAR, max anisotropy 0;
// with MINFANISOTROPIC caps and PS >= 2.0: max anisotropy = caps (clamped to 8 on ps_3_0, 4 below), min = ANISOTROPIC,
// mag = ANISOTROPIC when MAGFANISOTROPIC. The port's world frame keeps its own LINEAR law (beginWorldFrame).
struct SamplerLaw {D3DTEXTUREFILTERTYPE min=D3DTEXF_LINEAR,mag=D3DTEXF_LINEAR,mip=D3DTEXF_LINEAR;DWORD maxAnisotropy=0,stages=8;};
SamplerLaw originalSamplerLaw(const D3DCAPS9& caps);


class D3D9PostProcess {
public:
    // Builds side targets (when enabled and the caps pass) and sets the process-wide effect macros BEFORE compiling the
    // post effects, then the post targets/effects (013ac440 order). Failures leave the stage inactive (logged by caller).
    D3D9PostProcess(IDirect3DDevice9* device,const render::ShaderSources& sources,const ShaderDefinitions& definitions,
                    uint32_t backBufferWidth,uint32_t backBufferHeight,const Settings& settings);
    ~D3D9PostProcess();
    D3D9PostProcess(const D3D9PostProcess&)=delete;D3D9PostProcess& operator=(const D3D9PostProcess&)=delete;
    bool active()const;          // post+0x24
    bool sideTargets()const;     // ERTM+8
    int quality()const;
    const Sizes& sizes()const;
    const std::string& status()const;   // one-line description / failure reason
    std::vector<std::string> effectFiles()const;   // S1,S2,S3,S4,aftercombiner .teq actually compiled
    // 013aa8c0 EnterPrePostProcess: save RT0, RT0 = T_scene, COLORWRITEENABLE 0xF, Clear(TARGET, color & 0xFFFFFF, 1, 0).
    void enter(D3DCOLOR clearColor);
    // 013cb790 ERTM start: ColorFill(Effect, 0), ColorFill(ZBuffer, 0), RT1 = Effect, RT2 = ZBuffer, RT3 = NULL.
    void beginSideTargets();
    // 013cba20 ERTM end: SetTexture(0..7, NULL), RT1..3 = NULL, StretchRect(ZBuffer -> ZBufferScaled, LINEAR).
    void endSideTargets();
    // 013aa980 -> 013ac4c0: FOGENABLE 0, MSAA state off, S1..S4 (SetTexture 0..7 NULL after each), RT1..3 NULL, MSAA
    // restored. Ends with RT0 = the surface saved by enter(). The pre-post device state is re-applied afterwards
    // (state block; deviation: the original's DONOTSAVESTATE leftovers do not leak into the UI/next frame).
    void run(const Frame& frame);
    // Exception path: restore RT0 saved by enter() and RT1..3 = NULL (no draws).
    void abandon();
    // Sampler filters the post stages inherit. Default = the original global law (012c5fb0 + 012c6200, applied to the
    // post stage only); a fixture may force one filter type for samplers 0..7 to isolate the recovered maths.
    void forceSamplerFilter(D3DTEXTUREFILTERTYPE filter);
    // Fixture access (hidden tests only).
    IDirect3DTexture9* scene()const;IDirect3DTexture9* down()const;IDirect3DTexture9* square()const;IDirect3DTexture9* bloom()const;
    IDirect3DTexture9* velocity()const;IDirect3DTexture9* depth()const;IDirect3DTexture9* depthScaled()const;IDirect3DTexture9* sphere()const;
    Constants& constants();
private:
    struct Impl;std::unique_ptr<Impl> impl_;
};
}
