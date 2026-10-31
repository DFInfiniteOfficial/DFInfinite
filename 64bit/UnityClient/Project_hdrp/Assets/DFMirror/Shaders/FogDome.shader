// Horizon fog over the skybox. URP does not fog the skybox, so under dense fog the fully-fogged distant trees / terrain
// turned into light silhouettes against a darker, unfogged sky ("white blotches"). This camera-centred inside-out sphere
// (radius just inside the far plane, transparent, depth-tested) only covers sky pixels and blends them towards the fog
// colour near the horizon, the way the classic client fogs its sky dome. Driven by MirrorEnvironment.
Shader "DFMirror/FogDome"
{
    Properties
    {
        _FogColor ("Fog colour", Color) = (0.5, 0.5, 0.5, 1)
        _Height ("Horizon band (sin elevation)", Float) = 0.2
        _Strength ("Strength", Float) = 1
    }
    SubShader
    {
        Tags { "RenderType" = "Transparent" "Queue" = "Transparent-400" "RenderPipeline" = "UniversalPipeline" "IgnoreProjector" = "True" "PreviewType" = "Sphere" }
        Pass
        {
            Name "FogDome"
            Tags { "LightMode" = "UniversalForward" }
            Cull Front ZWrite Off ZTest LEqual
            Blend SrcAlpha OneMinusSrcAlpha
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment frag
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
            CBUFFER_START(UnityPerMaterial)
                half4 _FogColor;
                float _Height;
                float _Strength;
            CBUFFER_END
            struct Attributes { float4 positionOS : POSITION; };
            struct Varyings { float4 positionCS : SV_POSITION; float3 dirWS : TEXCOORD0; };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float3 w = TransformObjectToWorld(i.positionOS.xyz);
                o.positionCS = TransformWorldToHClip(w);
                o.dirWS = w - _WorldSpaceCameraPos;
                return o;
            }
            half4 frag(Varyings i) : SV_Target
            {
                float y = normalize(i.dirWS).y;
                float a = 1 - smoothstep(-0.03, max(_Height, 0.01), y);
                return half4(_FogColor.rgb, saturate(a * _Strength));
            }
            ENDHLSL
        }
    }
    // ---- HDRP 17 (2026-10-28 HDRP player port): unused by default (HDRP's fog already fogs the sky; MirrorEnvironment keeps the dome off), kept for parity
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent-400" "IgnoreProjector" = "True" }
        Pass
        {
            Name "FogDomeHD"
            Tags { "LightMode" = "ForwardOnly" }
            Cull Front ZWrite Off ZTest LEqual
            Blend SrcAlpha OneMinusSrcAlpha
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment frag
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #define SCREEN_SPACE_SHADOWS_OFF
            #define PUNCTUAL_SHADOW_MEDIUM
            #define DIRECTIONAL_SHADOW_MEDIUM
            #define AREA_SHADOW_MEDIUM
            #define USE_CLUSTERED_LIGHTLIST
            #define SHADERPASS SHADERPASS_FORWARD
            #include "Assets/DFMirror/Shaders/HDRP/DFMHD.hlsl"
            CBUFFER_START(UnityPerMaterial)
                float4 _DomeColor;   // HDRP declares a global _FogColor
                float _Height;
                float _Strength;
            CBUFFER_END
            struct Attributes { float4 positionOS : POSITION; };
            struct Varyings { float4 positionCS : SV_POSITION; float3 dirWS : TEXCOORD0; };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float3 w = TransformObjectToWorld(i.positionOS.xyz);   // camera-relative = direction from the camera
                o.positionCS = TransformWorldToHClip(w);
                o.dirWS = w;
                return o;
            }
            float4 frag(Varyings i) : SV_Target
            {
                float y = normalize(i.dirWS).y;
                float a = 1 - smoothstep(-0.03, max(_Height, 0.01), y);
                return float4(_DomeColor.rgb, saturate(a * _Strength));
            }
            ENDHLSL
        }
    }
}
