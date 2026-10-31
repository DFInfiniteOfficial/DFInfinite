// HDRP grass card with vertex wind (DFHDGrass.hlsl), for the terrain-detail grass materials DF_Grass_*.mat (polish 2026-10-28).
// Same property names as HDRP Lit's base map / colour / cutoff, so a shader swap keeps the material values. HDRP only.
Shader "DFWorld/HDRP/GrassWind"
{
    Properties
    {
        _BaseColorMap("Base map", 2D) = "white" {}
        _BaseColor("Tint", Color) = (1,1,1,1)
        _AlphaCutoff("Alpha cutoff", Range(0,1)) = 0.45
        _WindAmount("Wind amount", Range(0,2)) = 1
        _Smoothness("Smoothness", Range(0,1)) = 0.12
        [HideInInspector] _ZClip("ZClip", Float) = 1
    }
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline"="HDRenderPipeline" "RenderType"="TransparentCutout" "Queue"="AlphaTest" }
        Pass
        {
            Name "GBuffer"
            Tags { "LightMode"="GBuffer" }
            Cull Off
            ZTest LEqual
            Stencil { WriteMask 14 Ref 10 Comp Always Pass Replace }
            HLSLPROGRAM
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #pragma multi_compile _ DEBUG_DISPLAY
            #pragma multi_compile_fragment _ PROBE_VOLUMES_L1 PROBE_VOLUMES_L2
            #pragma multi_compile_fragment _ RENDERING_LAYERS
            #define SHADERPASS SHADERPASS_GBUFFER
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDGrass.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPost.hlsl"
            ENDHLSL
        }
        Pass
        {
            Name "ShadowCaster"
            Tags { "LightMode"="ShadowCaster" }
            Cull Off
            ZClip [_ZClip]
            ZWrite On
            ZTest LEqual
            ColorMask 0
            HLSLPROGRAM
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #define SHADERPASS SHADERPASS_SHADOWS
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDGrass.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPost.hlsl"
            ENDHLSL
        }
        Pass
        {
            Name "DepthOnly"
            Tags { "LightMode"="DepthOnly" }
            Cull Off
            ZWrite On
            Stencil { WriteMask 8 Ref 8 Comp Always Pass Replace }
            HLSLPROGRAM
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #pragma multi_compile _ WRITE_NORMAL_BUFFER
            #pragma multi_compile _ WRITE_DECAL_BUFFER WRITE_RENDERING_LAYER
            #pragma multi_compile _ WRITE_MSAA_DEPTH
            #define SHADERPASS SHADERPASS_DEPTH_ONLY
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDGrass.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPost.hlsl"
            ENDHLSL
        }
        Pass
        {
            Name "Forward"
            Tags { "LightMode"="Forward" }
            Cull Off
            Stencil { WriteMask 6 Ref 0 Comp Always Pass Replace }
            ZTest Equal
            ZWrite Off
            HLSLPROGRAM
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #pragma multi_compile _ DEBUG_DISPLAY
            #pragma multi_compile_fragment _ PROBE_VOLUMES_L1 PROBE_VOLUMES_L2
            #pragma multi_compile_fragment SCREEN_SPACE_SHADOWS_OFF SCREEN_SPACE_SHADOWS_ON
            #pragma multi_compile_fragment PUNCTUAL_SHADOW_LOW PUNCTUAL_SHADOW_MEDIUM PUNCTUAL_SHADOW_HIGH
            #pragma multi_compile_fragment DIRECTIONAL_SHADOW_LOW DIRECTIONAL_SHADOW_MEDIUM DIRECTIONAL_SHADOW_HIGH
            #pragma multi_compile_fragment AREA_SHADOW_MEDIUM AREA_SHADOW_HIGH
            #pragma multi_compile USE_FPTL_LIGHTLIST USE_CLUSTERED_LIGHTLIST
            #define SHADERPASS SHADERPASS_FORWARD
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDGrass.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPost.hlsl"
            ENDHLSL
        }
    }
    FallBack Off
}
