// Darkfall lava in the HDRP client (2026-11-02, MirrorHdLava). The original shaderlava / shaderlavalake / shaderlava_soft
// (LavaShader.teq, LavaShaderSoft.teq) drew lava.png / lava_02.png self-lit, scrolling and noise-distorted. The world generator
// turned those materials into HDRP Lit with a dark brown base colour and lost the emission in the URP->HDRP conversion (and
// the dungeon pages' HDLit copies had _EMISSION off), so lava read as flat brown mud: "missing" by night, static by day.
// This shader (pass 2): flowmap-driven molten lava from ambientCG CC0 textures, drifting crust, boiling (DFMLava.hlsl), deferred
// (GBuffer: lit crust, SSAO / SSR / fog as any opaque), emission screen-referred like every DFMirror glow.
Shader "DFMirror/HDRP/Lava"
{
    Properties
    {
        _CrustAlb ("Crust colour (ambientCG Lava001)", 2D) = "black" {}
        _CrustEmi ("Crust emission (Lava001)", 2D) = "black" {}
        [Normal] _CrustNrm ("Crust normal GL (Lava001)", 2D) = "bump" {}
        _CrustHgt ("Crust height (Lava001)", 2D) = "gray" {}
        _MoltenAlb ("Molten colour (ambientCG Lava004)", 2D) = "black" {}
        _MoltenEmi ("Molten emission (Lava004)", 2D) = "black" {}
        [Normal] _MoltenNrm ("Molten normal GL (Lava004)", 2D) = "bump" {}
        _Flow ("Flow (xy m/s world xz, z churn 0 river..1 lake, w time offset)", Vector) = (0.3, 0, 0, 0)
        _Glow ("Glow (screen-referred)", Float) = 1
        _Tile ("Texture repeat (m)", Float) = 9
        _CrustAmount ("Crust amount (0 open .. 1 crusted)", Range(0, 1)) = 0.5
        _Dome ("Bubble dome", Float) = 0
        _Boil ("Boiling cells share (0..1)", Range(0, 1)) = 0.25
    }

    HLSLINCLUDE
    #pragma target 4.5
    #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
    #define DFM_LAVA
    ENDHLSL

    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline"="HDRenderPipeline" "RenderType"="Opaque" }
        Pass
        {
            Name "GBuffer"
            Tags { "LightMode"="GBuffer" }
            Cull Off
            ZTest LEqual
            Stencil { WriteMask 14 Ref 10 Comp Always Pass Replace }
            HLSLPROGRAM
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #define SHADERPASS SHADERPASS_GBUFFER
            #include "Assets/DFMirror/Shaders/HDRP/DFMHDLitPass.hlsl"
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
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #pragma multi_compile _ WRITE_NORMAL_BUFFER
            #define SHADERPASS SHADERPASS_DEPTH_ONLY
            #include "Assets/DFMirror/Shaders/HDRP/DFMHDLitPass.hlsl"
            ENDHLSL
        }
    }
    FallBack Off
}
