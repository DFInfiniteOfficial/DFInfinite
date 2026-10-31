// DFMirror/HDLit (2026-10-28 HDRP player port): HDRP twin of "Universal Render Pipeline/Lit" with URP Lit's property names and
// keywords, so the DFMirror character / gear / building / dungeon materials (and the runtime material code that configures
// URP Lit: MirrorPartLibrary.ApplyStyle, FadeVariant, MirrorRetexture ...) switch pipelines by swapping the shader only.
// HDRP Lit lighting model through DFMHDLitPass.hlsl (GBuffer / shadows / depth / transparent forward). Keywords are
// multi_compile_local (every combination is in the player: runtime materials can flip them freely).
// In a URP project the HDRP SubShader is skipped (PackageRequirements) and URP Lit is used (Fallback).
Shader "DFMirror/HDLit"
{
    Properties
    {
        _BaseMap ("Albedo", 2D) = "white" {}
        _BaseColor ("Colour", Color) = (1,1,1,1)
        _Cutoff ("Alpha cutoff", Range(0, 1)) = 0.5
        _Smoothness ("Smoothness", Range(0, 1)) = 0.5
        _GlossMapScale ("Gloss map scale", Range(0, 1)) = 1
        _SmoothnessTextureChannel ("Smoothness channel", Float) = 0
        _Metallic ("Metallic", Range(0, 1)) = 0
        _MetallicGlossMap ("Metallic", 2D) = "white" {}
        _BumpScale ("Normal scale", Float) = 1
        [Normal] _BumpMap ("Normal map", 2D) = "bump" {}
        _EmissionColor ("Emission colour", Color) = (0,0,0,1)
        _EmissionMap ("Emission", 2D) = "white" {}
        _Surface ("__surface", Float) = 0
        _Blend ("__blend", Float) = 0
        _AlphaClip ("__clip", Float) = 0
        _SrcBlend ("__src", Float) = 1
        _DstBlend ("__dst", Float) = 0
        _ZWrite ("__zw", Float) = 1
        _Cull ("__cull", Float) = 2
        _BlendMode ("HDRP blend mode (0 alpha)", Float) = 0
        _EnvironmentReflections ("__env", Float) = 1
        _SpecularHighlights ("__spec", Float) = 1
        [HideInInspector] _MainTex ("BaseMap (legacy)", 2D) = "white" {}
        [HideInInspector] _Color ("Base colour (legacy)", Color) = (1,1,1,1)
    }

    HLSLINCLUDE
    #pragma target 4.5
    #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
    #define DFM_LIT
    ENDHLSL

    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline"="HDRenderPipeline" "RenderType"="Opaque" }
        Pass
        {
            Name "GBuffer"
            Tags { "LightMode"="GBuffer" }
            Cull [_Cull]
            ZTest LEqual
            Stencil { WriteMask 14 Ref 10 Comp Always Pass Replace }
            HLSLPROGRAM
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #pragma multi_compile_local _ _ALPHATEST_ON
            #pragma multi_compile_local _ _NORMALMAP
            #pragma multi_compile_local _ _EMISSION
            #pragma multi_compile_local _ _SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A _METALLICSPECGLOSSMAP
            #define SHADERPASS SHADERPASS_GBUFFER
            #include "Assets/DFMirror/Shaders/HDRP/DFMHDLitPass.hlsl"
            ENDHLSL
        }
        Pass
        {
            Name "ShadowCaster"
            Tags { "LightMode"="ShadowCaster" }
            Cull [_Cull]
            ZClip [_ZClip]
            ZWrite On
            ZTest LEqual
            ColorMask 0
            HLSLPROGRAM
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #pragma multi_compile_local _ _ALPHATEST_ON
            #define SHADERPASS SHADERPASS_SHADOWS
            #include "Assets/DFMirror/Shaders/HDRP/DFMHDLitPass.hlsl"
            ENDHLSL
        }
        Pass
        {
            Name "DepthOnly"
            Tags { "LightMode"="DepthOnly" }
            Cull [_Cull]
            ZWrite On
            Stencil { WriteMask 8 Ref 8 Comp Always Pass Replace }
            HLSLPROGRAM
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #pragma multi_compile_local _ _ALPHATEST_ON
            #pragma multi_compile_local _ _NORMALMAP
            #pragma multi_compile _ WRITE_NORMAL_BUFFER
            #define SHADERPASS SHADERPASS_DEPTH_ONLY
            #include "Assets/DFMirror/Shaders/HDRP/DFMHDLitPass.hlsl"
            ENDHLSL
        }
        Pass
        {
            // transparent (URP fade / alpha-blended surface): premultiplied output of HDRP's forward pass
            Name "Forward"
            Tags { "LightMode"="Forward" }
            Stencil { WriteMask 6 Ref 0 Comp Always Pass Replace }
            Blend One OneMinusSrcAlpha, One OneMinusSrcAlpha
            ZWrite [_ZWrite]
            ZTest LEqual
            Cull [_Cull]
            HLSLPROGRAM
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #pragma multi_compile_local _ _ALPHATEST_ON
            #pragma multi_compile_local _ _NORMALMAP
            #pragma multi_compile_local _ _EMISSION
            #pragma multi_compile_local _ _SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A _METALLICSPECGLOSSMAP
            // only transparent materials use this pass (the asset is deferred-only): fixed shadow quality, clustered light list
            #define _SURFACE_TYPE_TRANSPARENT
            #define SCREEN_SPACE_SHADOWS_OFF
            #define PUNCTUAL_SHADOW_MEDIUM
            #define DIRECTIONAL_SHADOW_MEDIUM
            #define AREA_SHADOW_MEDIUM
            #define USE_CLUSTERED_LIGHTLIST
            #define SHADERPASS SHADERPASS_FORWARD
            #include "Assets/DFMirror/Shaders/HDRP/DFMHDLitPass.hlsl"
            ENDHLSL
        }
    }
    FallBack "Universal Render Pipeline/Lit"
}
