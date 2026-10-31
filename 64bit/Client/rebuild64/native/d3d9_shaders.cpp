#include "d3d9_shaders.hpp"
#include <d3dcompiler.h>
namespace df64 {
namespace {
struct Compiler {
    HMODULE module=LoadLibraryExW(L"d3dcompiler_47.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);
    Compiler(){if(!module) throw std::runtime_error("system shader compiler unavailable");}
    ~Compiler(){FreeLibrary(module);}
};
}
D3D9ShaderPair compileTexturedProgram(IDirect3DDevice9* device,render::ShaderProgram program) {
    // This is an explicit new utility program, not a replacement for original .teq effects.
    // Only this backend applies the D3D9 half-texel offset to clip-space coordinates.
    const char source[]=R"(
float4 pixelOffset : register(c0);
struct Input {float3 position:POSITION0;float2 uv:TEXCOORD0;};
struct Output {float4 position:POSITION0;float2 uv:TEXCOORD0;};
Output vertexMain(Input i) {Output o;o.position=float4(i.position,1);o.position.xy+=pixelOffset.xy;o.uv=i.uv;return o;}
row_major float4x4 worldViewProjection : register(c1);
Output worldMain(Input i) {Output o;o.position=mul(float4(i.position,1),worldViewProjection);o.position.xy+=pixelOffset.xy*o.position.w;o.uv=i.uv;return o;}
sampler2D colorTexture : register(s0);
float4 tint : register(c0);
float4 pixelMain(float2 uv:TEXCOORD0):COLOR0 {return tex2D(colorTexture,uv)*tint;}
)";
    Compiler compiler;auto address=GetProcAddress(compiler.module,"D3DCompile");
    if(!address) throw std::runtime_error("D3DCompile entry point missing");
    decltype(&D3DCompile) compile=nullptr;static_assert(sizeof(compile)==sizeof(address));std::memcpy(&compile,&address,sizeof(compile));
    auto code=[&](const char* entry,const char* profile) {
        ComPtr<ID3DBlob> result,errors;
        auto status=compile(source,sizeof(source)-1,"DF64 ClipSpaceTextured",nullptr,nullptr,entry,profile,D3DCOMPILE_ENABLE_BACKWARDS_COMPATIBILITY,0,&result,&errors);
        if(FAILED(status)) throw std::runtime_error(errors?std::string(static_cast<const char*>(errors->GetBufferPointer()),errors->GetBufferSize()):"shader compile failed");
        return result;
    };
    D3D9ShaderPair shaders;auto vertex=code(program==render::ShaderProgram::WorldTextured?"worldMain":"vertexMain","vs_3_0"),pixel=code("pixelMain","ps_3_0");
    graphicsCheck(device->CreateVertexShader(static_cast<const DWORD*>(vertex->GetBufferPointer()),&shaders.vertex),"Create utility vertex shader");
    graphicsCheck(device->CreatePixelShader(static_cast<const DWORD*>(pixel->GetBufferPointer()),&shaders.pixel),"Create utility pixel shader");
    return shaders;
}
}
