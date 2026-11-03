// DFMirror HDRP 17 lit mesh passes (2026-10-28 HDRP player port, Project_hdrp). One file per pass: define SHADERPASS
// (GBUFFER / SHADOWS / DEPTH_ONLY / FORWARD) and the surface (DFM_LIT or DFM_ACTORFX), then include this file.
// Modelled on DFWorld's DFHDLitPre/Post (HDRP's TerrainLitTemplate): HDRP Lit lighting model, own GetSurfaceAndBuiltinData.
//   DFM_LIT     = URP Lit's material interface (same property names: _BaseMap, _BaseColor, _Cutoff, _Smoothness, _Metallic,
//                 _BumpMap, _EmissionMap, _MetallicGlossMap ...; keywords _ALPHATEST_ON, _NORMALMAP, _EMISSION,
//                 _SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A, _METALLICSPECGLOSSMAP, _SURFACE_TYPE_TRANSPARENT), so every
//                 DFMirror material / runtime material code made for URP Lit works by swapping the shader only.
//   DFM_ACTORFX = DFMirror/ActorFx (translucent lit, ghost, lightning weapon, metal rotate; _RotY spin in the vertex stage).
// Emission is screen-referred like URP (divided by the exposure, so a glow looks the same by day and at night).

#define _DISABLE_DECALS
#define _DEFERRED_CAPABLE_MATERIAL
#define SUPPORT_GLOBAL_MIP_BIAS
#ifdef _SURFACE_TYPE_TRANSPARENT
    #define _ENABLE_FOG_ON_TRANSPARENT
    #define _BLENDMODE_ALPHA
#endif

#include "Packages/com.unity.render-pipelines.core/ShaderLibrary/Common.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/ShaderPass/FragInputs.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/ShaderPass/ShaderPass.cs.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/ShaderLibrary/ShaderVariables.hlsl"
#ifdef DEBUG_DISPLAY
    #include "Packages/com.unity.render-pipelines.high-definition/Runtime/Debug/DebugDisplay.hlsl"
#endif

// ---- material properties (one UnityPerMaterial CBUFFER per shader) ----
#ifdef DFM_LIT
TEXTURE2D(_BaseMap); SAMPLER(sampler_BaseMap);
TEXTURE2D(_BumpMap); SAMPLER(sampler_BumpMap);
TEXTURE2D(_EmissionMap);
TEXTURE2D(_MetallicGlossMap);
CBUFFER_START(UnityPerMaterial)
    float4 _BaseMap_ST; float4 _BaseColor; float4 _EmissionColor;
    float _Cutoff, _Smoothness, _Metallic, _BumpScale, _GlossMapScale, _Surface, _AlphaClip, _Cull, _ZWrite, _SrcBlend, _DstBlend, _BlendMode;
CBUFFER_END
#endif
#ifdef DFM_ACTORFX
TEXTURE2D(_BaseMap); SAMPLER(sampler_BaseMap);
CBUFFER_START(UnityPerMaterial)
    float4 _BaseMap_ST, _BaseColor, _Scroll;
    float _Mode, _RotY, _MinLight, _EnvStrength, _SrcBlend, _DstBlend, _ZWrite, _Cull, _BlendMode;
CBUFFER_END
#endif

#ifdef DFM_LAVA
// lava pass 2 (2026-11-02): ambientCG CC0 Lava001 (crust) / Lava004 (molten) sets, see DFMLava.hlsl
TEXTURE2D(_CrustAlb); SAMPLER(sampler_CrustAlb);
TEXTURE2D(_CrustEmi); TEXTURE2D(_CrustNrm); TEXTURE2D(_CrustHgt);
TEXTURE2D(_MoltenAlb); TEXTURE2D(_MoltenEmi); TEXTURE2D(_MoltenNrm);
CBUFFER_START(UnityPerMaterial)
    float4 _Flow;            // xy: mean flow (m/s, world xz), z: churn (0 river .. 1 lake), w: time offset (s, per body)
    float _Glow, _Tile, _CrustAmount, _Dome, _Boil;
CBUFFER_END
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
#define VARYINGS_NEED_CULLFACE
#ifdef DFM_LAVA
    #define ATTRIBUTES_NEED_COLOR
    #define VARYINGS_NEED_COLOR
#endif
#ifdef DFM_ACTORFX
    #define ATTRIBUTES_NEED_TEXCOORD1
    #define VARYINGS_NEED_TEXCOORD1
    #define HAVE_MESH_MODIFICATION
#endif
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/ShaderPass/VaryingMesh.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/Material/BuiltinUtilities.hlsl"

#ifdef DFM_ACTORFX
// metal rotate / spun meshes: rotation about the object's Y; the ghost pulse phase goes through uv1 (object position hash)
AttributesMesh ApplyMeshModification(AttributesMesh input, float3 timeParameters)
{
    float3 o = input.positionOS;
    if (_RotY != 0)
    {
        float s, c; sincos(timeParameters.x * _RotY, s, c);
        input.positionOS = float3(o.x * c + o.z * s, o.y, o.z * c - o.x * s);
        float3 n = input.normalOS; input.normalOS = float3(n.x * c + n.z * s, n.y, n.z * c - n.x * s);
    }
    #ifdef ATTRIBUTES_NEED_TEXCOORD1
    input.uv1 = float2(frac(o.x + o.y + o.z) * 1.5, o.x + o.y + o.z);
    #endif
    return input;
}
#endif

void DFMFill(FragInputs input, float3 V, inout PositionInputs posInput, float3 albedo, float alpha, float3 normalWS, float3 geomN,
             float smoothness, float metallic, float3 emissionScreen, out SurfaceData surfaceData, out BuiltinData builtinData)
{
    ZERO_INITIALIZE(SurfaceData, surfaceData);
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
    InitBuiltinData(posInput, alpha, normalWS, -geomN, input.texCoord1, input.texCoord2, builtinData);
    // screen-referred emission (URP look): HDRP multiplies emissive by the exposure, so divide it out here
    builtinData.emissiveColor = emissionScreen * GetInverseCurrentExposureMultiplier();
    PostInitBuiltinData(V, posInput, surfaceData, builtinData);
}

#ifdef DFM_LIT
void GetSurfaceAndBuiltinData(FragInputs input, float3 V, inout PositionInputs posInput, out SurfaceData surfaceData, out BuiltinData builtinData RAY_TRACING_OPTIONAL_PARAMETERS)
{
    float2 uv = input.texCoord0.xy * _BaseMap_ST.xy + _BaseMap_ST.zw;
    float4 c = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, uv) * _BaseColor;
#ifdef _ALPHATEST_ON
    clip(c.a - _Cutoff);
#endif
    float flip = input.isFrontFace ? 1 : -1;            // two-sided materials (hair, cut2): back faces lit from their side
    float3 geomN = normalize(input.tangentToWorld[2]) * flip;
    float3 n = geomN;
#ifdef _NORMALMAP
    float3 tn = UnpackNormalScale(SAMPLE_TEXTURE2D(_BumpMap, sampler_BumpMap, uv), _BumpScale);
    float3x3 t2w = input.tangentToWorld; t2w[2] *= flip;
    n = normalize(TransformTangentToWorld(tn, t2w));
#endif
    float smooth = _Smoothness, metal = _Metallic;
#ifdef _SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A
    smooth *= SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, uv).a;   // URP: smoothness = albedo alpha * _Smoothness
#endif
#ifdef _METALLICSPECGLOSSMAP
    float4 mg = SAMPLE_TEXTURE2D(_MetallicGlossMap, sampler_BaseMap, uv);
    metal = mg.r; smooth = mg.a * _Smoothness;
#endif
    float3 e = 0;
#ifdef _EMISSION
    e = SAMPLE_TEXTURE2D(_EmissionMap, sampler_BaseMap, uv).rgb * _EmissionColor.rgb;
#endif
#ifdef _SURFACE_TYPE_TRANSPARENT
    float a = _Surface > 0.5 ? saturate(c.a) : 1;   // opaque materials drawn by the forward pass (first-person layer custom pass)
#else
    float a = 1;
#endif
    DFMFill(input, V, posInput, c.rgb, a, n, geomN, smooth, metal, e, surfaceData, builtinData);
}
#endif

#ifdef DFM_ACTORFX
void GetSurfaceAndBuiltinData(FragInputs input, float3 V, inout PositionInputs posInput, out SurfaceData surfaceData, out BuiltinData builtinData RAY_TRACING_OPTIONAL_PARAMETERS)
{
    // Unity uv v is flipped (v' = 1 - v): a +v scroll in Darkfall is -v here
    float2 uv = input.texCoord0.xy + float2(frac(_TimeParameters.x * _Scroll.x), -frac(_TimeParameters.x * _Scroll.y));
    float4 t = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, uv);
    float flip = input.isFrontFace ? 1 : -1;
    float3 n = normalize(input.tangentToWorld[2]) * flip;
    float g = input.texCoord1.x, hsum = input.texCoord1.y;
    float pulse = _Mode > 2.5 ? abs(sin(_TimeParameters.x + hsum) * 0.45) : abs(sin((_TimeParameters.x + g) * 0.3));
    float3 albedo = t.rgb, e = 0; float a = t.a, smooth = 0.1, metal = 0;
    if (_Mode < 0.5) { e = _MinLight * t.rgb * 0.25; }                            // translucent lit (+ elemental minimum light)
    else if (_Mode < 1.5) { albedo = 0; e = t.rgb; a = t.a * pulse; }               // ghost: unlit, pulsing
    else if (_Mode < 2.5) { albedo = 0; e = t.rgb * _EnvStrength * 0.5; }           // lightning weapon: glowing env-tinted
    else { a = 1; metal = 0.6 * t.a; smooth = lerp(0.3, 0.85, t.a); e = pulse * t.a * 0.25 * t.rgb; } // metal rotate (opaque)
    albedo *= _BaseColor.rgb; e *= _BaseColor.rgb;
    a = saturate(a * _BaseColor.a);
    clip(a - 0.003);
#ifndef _SURFACE_TYPE_TRANSPARENT
    a = 1;
#endif
    DFMFill(input, V, posInput, albedo, a, n, n, smooth, metal, e, surfaceData, builtinData);
}
#endif

#ifdef DFM_LAVA
#include "Assets/DFMirror/Shaders/HDRP/DFMLava.hlsl"
#endif

#if SHADERPASS == SHADERPASS_GBUFFER
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/ShaderPass/ShaderPassGBuffer.hlsl"
#elif SHADERPASS == SHADERPASS_SHADOWS || SHADERPASS == SHADERPASS_DEPTH_ONLY
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/ShaderPass/ShaderPassDepthOnly.hlsl"
#elif SHADERPASS == SHADERPASS_FORWARD
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/ShaderPass/ShaderPassForward.hlsl"
#endif
