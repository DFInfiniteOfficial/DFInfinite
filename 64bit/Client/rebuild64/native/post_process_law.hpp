#pragma once
// API-neutral laws of the original post-process graph (SFPostProcessManager 013aa330..013ad0a0 and the effect side
// targets 013ca130..013cbcc0). Shared by the D3D9 path (post_process_d3d9.*) and DX11 (dx11_dev/src/post11_*).
// No graphics-API types. POST_PROCESS_IMPL.md has the recovery.
#include <array>
#include <cstdint>
#include <string>
namespace df64 {class ShaderDefinitions;namespace render {struct EnvironmentLighting;}}
namespace df64::post {
// Private switches (not original: the original has no shipped key that turns post off). Default = original (all on).
struct Settings {bool enabled=true,motionBlur=true,ssao=true;};

// ---- recovered laws (pure, API-neutral) ----
// 013ac440: W8/H8 = size rounded down to a multiple of 8; post+0x344 = 4.
struct Sizes {uint32_t sceneW=0,sceneH=0,cropW=0,cropH=0,cropX=0,cropY=0,downW=0,downH=0,square=0,bloomW=0,bloomH=0,depthW=0,depthH=0;};
Sizes sizesFor(uint32_t backBufferWidth,uint32_t backBufferHeight);
// 012240a0 (auto shader target from caps PS version) + 01224120 (target -> quality +0x194). ctor 01223a70 leaves the
// target at (0,0) = auto, so on ps_3_0 hardware the quality is 3.
int shaderTargetFromPixelShaderVersion(uint32_t ps);   // 1,4,5,6
int qualityFromShaderTarget(int target);               // 0..4
// 01226e10: "<base minus .xml><q>.xml" for q != 1, falling back q-1 .. 1 (= base) when absent; q==0 missing -> base.
std::string qualityShaderName(const ShaderDefinitions& definitions,const std::string& base,int quality);
// 013ab090 (DirectX-sample GetTextureCoords): UV rect of srcRect in src mapped so that dstRect of dst is covered.
// Integer pixel rectangle (Win32 RECT layout).
struct Rect {int32_t left=0,top=0,right=0,bottom=0;};
struct UvRect {float u0=0,v0=0,u1=1,v1=1;};
UvRect textureCoords(uint32_t srcW,uint32_t srcH,const Rect* src,uint32_t dstW,uint32_t dstH,const Rect* dst);
// 013abfd0: four XYZRHW|TEX4 vertices (x,y,z=.5,rhw=1, 4 x the same uv) covering the whole current target at -0.5.
struct QuadVertex {float x,y,z,rhw;float uv[8];};
std::array<QuadVertex,4> quad(uint32_t targetW,uint32_t targetH,const UvRect& uv);
// 013aa330 constants.
struct Constants {
    float dirtRemove=0.2f;                                   // post+0x24c (S2 DirtRemove; InvDirtRemove = 1/(1-x))
    std::array<float,4> ssao{0.99f,0.0f,0.8f,3.0f};          // post+0x310 REPSSAO_Parameters
    std::array<float,4> ssao2{100.0f,90.0f,200.0f,0.55f};    // post+0x320 REPSSAO_Parameters_2
    float ssaoFactor=0.15f;                                  // post+0x330 REPSSAO_Factor
    std::array<float,4> finalPassColor{0,0,0,0};             // post+0x334 REEnvFinalPassColor
};
// 013cb180: Sphere4x4_16 rotation texels (ARGB, A=0xff), from CRT rand() (013dae90/013daf50). The original seed state of
// the render thread is unknown: the port uses a private MSVC rand() sequence seeded 1 (documented limitation).
std::array<uint32_t,16> sphereTexels(uint32_t seed=1);
struct Frame {float nearPlane=1,farPlane=500;double totalTime=0,frameTime=0;const render::EnvironmentLighting* lighting=nullptr;};
}
