// DFMirror HDRP 17 helpers for the hand-written forward-only passes (2026-10-28 HDRP player port, Project_hdrp).
// Usage in a pass:  #define SHADERPASS SHADERPASS_FORWARD  #include "Assets/DFMirror/Shaders/HDRP/DFMHD.hlsl"  then own vert/frag.
// Same include chain as DFWorld's DFHDLitPre.hlsl (HDRP Lit lighting, light loop, shadows), without the mesh varyings.
// Colour conventions: HDRP's colour buffer is PRE-EXPOSED, so an unlit value 1 here = what URP showed as 1 (same look as the URP
// shaders, independent of the camera exposure); lights / ambient come in physical units and are multiplied by the exposure.
#ifndef DFM_HD_INCLUDED
#define DFM_HD_INCLUDED

#define _DISABLE_DECALS
#define SUPPORT_GLOBAL_MIP_BIAS

#include "Packages/com.unity.render-pipelines.core/ShaderLibrary/Common.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/ShaderPass/FragInputs.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/ShaderPass/ShaderPass.cs.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/ShaderLibrary/ShaderVariables.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/Material/Material.hlsl"
#define HAS_LIGHTLOOP
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/Lighting/Lighting.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/Lighting/LightLoop/LightLoopDef.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/Material/Lit/Lit.hlsl"
#include "Packages/com.unity.render-pipelines.high-definition/Runtime/Lighting/LightLoop/LightLoop.hlsl"

// Position inputs of a rasterised fragment (positionCS = SV_POSITION in the fragment stage).
PositionInputs DFMPosInput(float4 positionCS)
{
    return GetPositionInput(positionCS.xy, _ScreenSize.zw, positionCS.z, UNITY_MATRIX_I_VP, UNITY_MATRIX_V);
}

// Camera-relative world position -> absolute (Darkfall / Unity world) position.
float3 DFMAbs(float3 positionRWS) { return GetAbsolutePositionWS(positionRWS); }

// HDRP fog (height + volumetric) on a non-premultiplied colour: alpha blend fogs towards the fog colour, additive towards black.
float3 DFMFog(PositionInputs posInput, float3 rgb, bool additive)
{
    float3 V = GetWorldSpaceNormalizeViewDir(posInput.positionWS);
    float3 fogCol, fogOp;
    EvaluateAtmosphericScattering(posInput, V, fogCol, fogOp);
    return additive ? rgb * (1 - fogOp) : rgb * (1 - fogOp) + fogCol;
}

// The one directional light (sun by day, moon by night): direction TO the light, colour in exposed units (lux * exposure),
// shadow attenuation from HDRP's cascades. 0 light when the scene has none.
float DFMSun(PositionInputs posInput, float3 normalWS, out float3 L, out float3 col)
{
    L = float3(0, 1, 0); col = 0;
    if (_DirectionalLightCount <= 0) return 1;
    int idx = _DirectionalShadowIndex >= 0 ? _DirectionalShadowIndex : 0;
    DirectionalLightData light = _DirectionalLightDatas[idx];
    L = -light.forward;
    col = light.color * light.diffuseDimmer * GetCurrentExposureMultiplier();
    float sh = 1;
    if (_DirectionalShadowIndex >= 0 && light.shadowIndex >= 0)
    {
        HDShadowContext ctx = InitShadowContext();
        sh = GetDirectionalShadowAttenuation(ctx, posInput.positionSS, posInput.positionWS, normalWS, light.shadowIndex, L);
    }
    return sh;
}

// Sky ambient (HDRP ambient probe, already divided by pi: albedo * this = outgoing radiance), exposed, with the volume's
// indirect diffuse multiplier (caves / dungeons dim it).
float3 DFMAmbient(float3 normalWS)
{
    return max(0, SampleSH9(_AmbientProbeData, normalWS)) * GetIndirectDiffuseMultiplier(0xFFFFFFFFu) * GetCurrentExposureMultiplier();
}

// Light on a mist / dust / vapour particle (HDRP pass 3): the sky ambient (both hemispheres, so the puff is lit like the
// air around it: dim at night, grey under cloud, dark in caves) plus the one sun / moon light without shadows (forward
// scattering, ~0.4 of lambert). Exposed. Replaces the old single scalar (_DFFxLux), which did not follow the exposure
// and let night vapour blow out.
float _DFParticleLightMode;   // diagnostics (MirrorHd, shot flags): 1 = ambient without the exposure factor, 2 = sun without it, 4 = no sun, 8 = no ambient
float3 DFMParticleLight()
{
    float mode = _DFParticleLightMode;
    float3 amb = (max(0, SampleSH9(_AmbientProbeData, float3(0, 1, 0))) * 0.6 + max(0, SampleSH9(_AmbientProbeData, float3(0, -1, 0))) * 0.4) * GetIndirectDiffuseMultiplier(0xFFFFFFFFu);
    if (mode < 0.5 || mode > 1.5) amb *= GetCurrentExposureMultiplier();
    if (mode >= 7.5) amb = 0;
    float3 sun = 0;
    if (_DirectionalLightCount > 0 && !(mode >= 3.5 && mode < 7.5))
    {
        DirectionalLightData l = _DirectionalLightDatas[0];
        sun = l.color * l.diffuseDimmer * INV_PI * 0.4;
        if (!(mode >= 1.5 && mode < 2.5)) sun *= GetCurrentExposureMultiplier();
    }
    return amb + sun;
}

// URP-style "light colour" (what URP's Light.color * intensity was: a lambert term without 1/pi) from the HDRP sun.
float3 DFMSunUrpScale(float3 colExposed) { return colExposed * INV_PI; }

// Sky reflection (HDRP sky cubemap, exposed) for a direction and perceptual roughness.
float3 DFMSkyReflection(float3 R, float perceptualRoughness)
{
    float mip = PerceptualRoughnessToMipmapLevel(perceptualRoughness);
    return SampleSkyTexture(R, mip, 0).rgb * GetCurrentExposureMultiplier();
}

#endif
