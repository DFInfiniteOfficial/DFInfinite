// Mirror underwater view (ROUND2 sky, 2026-10-26). A full-screen quad parented to the main camera (MirrorUnderwater.cs),
// enabled only while the camera is at / below the water surface the client reports (v1.5 waterSurfaceY + waterFlags).
// Per pixel, from the URP depth texture: the part of the view ray that runs under the surface gets per-channel absorption
// (red first), in-scattered water colour, caustics on surfaces below the water (two scrolling noise samples), and where the
// ray reaches the surface first, the surface seen from below (Snell's window of bright sky, total internal reflection
// outside it). The waterline is per pixel (the near-plane point vs the surface), so half-submerged views split cleanly.
// Pass 0 multiplies the scene by the transmittance, pass 1 adds scattered light + caustics + the surface.
Shader "DFMirror/Underwater"
{
    Properties
    {
        [NoScaleOffset] _NoiseTex ("Noise (tileable)", 2D) = "grey" {}
    }
    SubShader
    {
        Tags { "RenderType" = "Transparent" "Queue" = "Transparent-1" "RenderPipeline" = "UniversalPipeline" "IgnoreProjector" = "True" }
        ZWrite Off ZTest Always Cull Off
        Pass
        {
            Name "UnderwaterAbsorb"
            Tags { "LightMode" = "SRPDefaultUnlit" }
            Blend Zero SrcColor
            HLSLPROGRAM
        #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
        #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/DeclareDepthTexture.hlsl"
        #define DFM_UW_DEPTH(uv, px) SampleSceneDepth(uv)
        #define DFM_UW_WORLD(uv, d) ComputeWorldSpacePosition(uv, d, UNITY_MATRIX_I_VP)
        #define DFM_UW_CAM _WorldSpaceCameraPos
        #include "Assets/DFMirror/Shaders/Include/DFMUnderwater.hlsl"
            #pragma vertex vert
            #pragma fragment frag
            half4 frag(Varyings i) : SV_Target { float3 T, add; Water(i.uv, i.positionCS.xy, T, add); return half4(T, 1); }
            ENDHLSL
        }
        Pass
        {
            Name "UnderwaterScatter"
            Tags { "LightMode" = "UniversalForward" }
            Blend One One
            HLSLPROGRAM
        #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
        #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/DeclareDepthTexture.hlsl"
        #define DFM_UW_DEPTH(uv, px) SampleSceneDepth(uv)
        #define DFM_UW_WORLD(uv, d) ComputeWorldSpacePosition(uv, d, UNITY_MATRIX_I_VP)
        #define DFM_UW_CAM _WorldSpaceCameraPos
        #include "Assets/DFMirror/Shaders/Include/DFMUnderwater.hlsl"
            #pragma vertex vert
            #pragma fragment frag
            half4 frag(Varyings i) : SV_Target { float3 T, add; Water(i.uv, i.positionCS.xy, T, add); return half4(add, 0); }
            ENDHLSL
        }
    }
    // ---- HDRP 17 (2026-10-28 HDRP player port): same two passes (absorb x, then add scatter) as forward-only transparent passes
    // (HDRP draws ForwardOnly before SRPDefaultUnlit); depth from HDRP's depth pyramid, screen uv from the pixel position.
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent-1" "IgnoreProjector" = "True" }
        ZWrite Off ZTest Always Cull Off
        Pass
        {
            Name "UnderwaterAbsorbHD"
            Tags { "LightMode" = "ForwardOnly" }
            Blend Zero SrcColor
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment fragA
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #define SCREEN_SPACE_SHADOWS_OFF
            #define PUNCTUAL_SHADOW_MEDIUM
            #define DIRECTIONAL_SHADOW_MEDIUM
            #define AREA_SHADOW_MEDIUM
            #define USE_CLUSTERED_LIGHTLIST
            #define SHADERPASS SHADERPASS_FORWARD
            #include "Assets/DFMirror/Shaders/HDRP/DFMHD.hlsl"
            #define DFM_UW_DEPTH(uv, px) LoadCameraDepth(uint2(px))
            #define DFM_UW_WORLD(uv, d) GetAbsolutePositionWS(ComputeWorldSpacePosition(uv, d, UNITY_MATRIX_I_VP))
            #define DFM_UW_CAM GetAbsolutePositionWS(float3(0, 0, 0))
            #include "Assets/DFMirror/Shaders/Include/DFMUnderwater.hlsl"
            float4 fragA(Varyings i) : SV_Target { float3 T, add; Water(i.positionCS.xy * _ScreenSize.zw, i.positionCS.xy, T, add); return float4(T, 1); }
            ENDHLSL
        }
        Pass
        {
            Name "UnderwaterScatterHD"
            Tags { "LightMode" = "SRPDefaultUnlit" }
            Blend One One
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment fragS
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #define SCREEN_SPACE_SHADOWS_OFF
            #define PUNCTUAL_SHADOW_MEDIUM
            #define DIRECTIONAL_SHADOW_MEDIUM
            #define AREA_SHADOW_MEDIUM
            #define USE_CLUSTERED_LIGHTLIST
            #define SHADERPASS SHADERPASS_FORWARD
            #include "Assets/DFMirror/Shaders/HDRP/DFMHD.hlsl"
            #define DFM_UW_DEPTH(uv, px) LoadCameraDepth(uint2(px))
            #define DFM_UW_WORLD(uv, d) GetAbsolutePositionWS(ComputeWorldSpacePosition(uv, d, UNITY_MATRIX_I_VP))
            #define DFM_UW_CAM GetAbsolutePositionWS(float3(0, 0, 0))
            #include "Assets/DFMirror/Shaders/Include/DFMUnderwater.hlsl"
            float4 fragS(Varyings i) : SV_Target { float3 T, add; Water(i.positionCS.xy * _ScreenSize.zw, i.positionCS.xy, T, add); return float4(add, 0); }
            ENDHLSL
        }
    }
    Fallback Off
}
