// DFWorld HDRP 17 hand-written lit mesh shaders, part 1 (before the surface function). Modelled on HDRP's
// TerrainLitTemplate.hlsl: HDRP Lit lighting model, our own GetSurfaceAndBuiltinData (see DFHDRock.hlsl).
// Usage per pass:  #define SHADERPASS ...  #include DFHDLitPre.hlsl  #include <surface>.hlsl  #include DFHDLitPost.hlsl
// DF_NEED_WEIGHTS: vertex colour + 4-component TEXCOORD1 (CavernGround ground weights).
// DF_NEED_UV2: TEXCOORD2 (CliffPatch: x = 1 on the terrain top surface).

#define _DISABLE_DECALS
#define _DEFERRED_CAPABLE_MATERIAL
#define SUPPORT_GLOBAL_MIP_BIAS

#include "Packages/com.unity.render-pipelines.core/ShaderLibrary/Common.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/ShaderPass/FragInputs.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/ShaderPass/ShaderPass.cs.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/ShaderLibrary/ShaderVariables.hlsl"
#ifdef DEBUG_DISPLAY
    #include "Packages/com.unity.render-pipelines.high-definition/Runtime/Debug/DebugDisplay.hlsl"
#endif
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/Material/Material.hlsl"

#if SHADERPASS == SHADERPASS_FORWARD
    #define HAS_LIGHTLOOP
    #include "Packages/com.unity.render-pipelines.high-definition/Runtime/Lighting/Lighting.hlsl"
    #include "Packages/com.unity.render-pipelines.high-definition/Runtime/Lighting/LightLoop/LightLoopDef.hlsl"
    #include "Packages/com.unity.render-pipelines.high-definition/Runtime/Material/Lit/Lit.hlsl"
    #include "Packages/com.unity.render-pipelines.high-definition/Runtime/Lighting/LightLoop/LightLoop.hlsl"
#else
    #include "Packages/com.unity.render-pipelines.high-definition/Runtime/Material/Lit/Lit.hlsl"
#endif

#define ATTRIBUTES_NEED_NORMAL
#define ATTRIBUTES_NEED_TANGENT
#define ATTRIBUTES_NEED_TEXCOORD0
#define VARYINGS_NEED_POSITION_WS
#define VARYINGS_NEED_TANGENT_TO_WORLD
#define VARYINGS_NEED_TEXCOORD0
#ifdef DF_NEED_WEIGHTS
    #define ATTRIBUTES_NEED_TEXCOORD1
    #define ATTRIBUTES_NEED_COLOR
    #define VARYINGS_NEED_TEXCOORD1
    #define VARYINGS_NEED_COLOR
#endif
#ifdef DF_NEED_UV2
    #define ATTRIBUTES_NEED_TEXCOORD2
    #define VARYINGS_NEED_TEXCOORD2
#endif

#include "Assets/DFWorld/Shaders/HDRP/DFHDVaryingMesh.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/Material/BuiltinUtilities.hlsl"

// ---- shared DFWorld helpers ----
// (DF_CLIFF_PATCH takes them from ../DFCliffRock.hlsl instead: same maths, the patch shares the terrain cliff rock)
#ifndef DF_CLIFF_PATCH
float DFHash(float2 p) { return frac(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }
float DFNoise(float2 p)
{
    float2 i = floor(p), f = frac(p); f = f * f * (3 - 2 * f);
    return lerp(lerp(DFHash(i), DFHash(i + float2(1, 0)), f.x), lerp(DFHash(i + float2(0, 1)), DFHash(i + float2(1, 1)), f.x), f.y);
}
float3 DFTri(TEXTURE2D_PARAM(tex, smp), float3 wp, float3 bw, float t)
{
    return SAMPLE_TEXTURE2D(tex, smp, wp.zy / t).rgb * bw.x + SAMPLE_TEXTURE2D(tex, smp, wp.xz / t).rgb * bw.y + SAMPLE_TEXTURE2D(tex, smp, wp.xy / t).rgb * bw.z;
}
// Triplanar normal, whiteout blend (same maths as the URP versions).
float3 DFTriNormal(TEXTURE2D_PARAM(tex, smp), float scale, float3 wp, float3 n, float3 bw, float t)
{
    float3 ax = UnpackNormalScale(SAMPLE_TEXTURE2D(tex, smp, wp.zy / t), scale);
    float3 ay = UnpackNormalScale(SAMPLE_TEXTURE2D(tex, smp, wp.xz / t), scale);
    float3 az = UnpackNormalScale(SAMPLE_TEXTURE2D(tex, smp, wp.xy / t), scale);
    float3 nx = float3(ax.xy + n.zy, n.x); float3 ny = float3(ay.xy + n.xz, n.y); float3 nz = float3(az.xy + n.xy, n.z);
    return normalize(nx.zyx * bw.x + ny.xzy * bw.y + nz.xyz * bw.z);
}
#endif

// Fill HDRP Lit SurfaceData / BuiltinData from a world-space result.
void DFFillSurface(FragInputs input, float3 V, inout PositionInputs posInput, float3 albedo, float3 normalWS, float smoothness, float metallic,
                   out SurfaceData surfaceData, out BuiltinData builtinData)
{
    ZERO_INITIALIZE(SurfaceData, surfaceData);
    float3 geomN = normalize(input.tangentToWorld[2]);
    surfaceData.baseColor = saturate(albedo);
    surfaceData.normalWS = normalWS;
    surfaceData.geomNormalWS = geomN;
    surfaceData.tangentWS = normalize(cross(normalWS, abs(normalWS.y) < 0.99 ? float3(0, 1, 0) : float3(1, 0, 0)));
    surfaceData.perceptualSmoothness = smoothness;
    surfaceData.metallic = metallic;
    surfaceData.ambientOcclusion = 1;
    surfaceData.specularOcclusion = 1;
    surfaceData.materialFeatures = MATERIALFEATUREFLAGS_LIT_STANDARD;
    surfaceData.thickness = 1;
    surfaceData.ior = 1;
    surfaceData.transmittanceColor = float3(1, 1, 1);
    surfaceData.atDistance = 1000000;
#if defined(DEBUG_DISPLAY)
    ApplyDebugToSurfaceData(input.tangentToWorld, surfaceData);
#endif
    InitBuiltinData(posInput, 1.0, normalWS, -geomN, input.texCoord1, input.texCoord2, builtinData);
    PostInitBuiltinData(V, posInput, surfaceData, builtinData);
}
