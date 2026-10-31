// v1.3 effects (MIRROR_PROTOCOL.md "## v1.3 effects"): camera-facing particle quads, tracer ribbons and glow sprites as the
// client draws them (quadparticle.teq / eparticle.teq / tracershader.teq / spherelight.teq: texture * vertex colour, alpha
// blended, z-test on, no z-write), but inside the Unity scene so walls / trees / terrain occlude them.
// Vertex layout (MirrorEffects): POSITION = particle centre (Unity world), TEXCOORD0 = atlas uv (Unity convention, v up),
// TEXCOORD1 = (corner x, corner y, size, rotation) - corner in {-.5,.5}, rotated by the original SFVectorRotateZ
// (x' = x cos + y sin, y' = y cos - x sin), scaled and laid along the camera right / up axes (the original
// ViewMatrixTranspose billboard). Tracers send corner/size 0 (their strip is already in world space).
// COLOR = the client's saturated vertex colour in gamma space (converted to linear here; the project is linear).
// _SrcBlend/_DstBlend: alpha (SrcAlpha, OneMinusSrcAlpha) or additive (SrcAlpha, One). Additive fogs towards black.
// Soft particles: fades where the quad meets scene depth over _SoftFade metres (0 = off).
Shader "DFMirror/EffectParticle"
{
    Properties
    {
        _MainTex ("Texture", 2D) = "white" {}
        [Enum(UnityEngine.Rendering.BlendMode)] _SrcBlend ("Src blend", Float) = 5
        [Enum(UnityEngine.Rendering.BlendMode)] _DstBlend ("Dst blend", Float) = 10
        _SoftFade ("Soft particle fade (m)", Float) = 0.35
        _FogToBlack ("Fog towards black (additive)", Float) = 0
        _Fogged ("Fogged", Float) = 1
        _Hdr ("HDR colour scale (batch flag bit0, AUDIT3 L5-07)", Float) = 1
    }
    SubShader
    {
        Tags { "RenderType" = "Transparent" "Queue" = "Transparent" "RenderPipeline" = "UniversalPipeline" "IgnoreProjector" = "True" "PreviewType" = "Plane" }
        Pass
        {
            Name "DFMirrorEffect"
            Tags { "LightMode" = "UniversalForward" }
            Cull Off ZWrite Off ZTest LEqual
            Blend [_SrcBlend] [_DstBlend]
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment frag
            #pragma multi_compile_fog
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
            #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/Color.hlsl"
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/DeclareDepthTexture.hlsl"
            TEXTURE2D(_MainTex); SAMPLER(sampler_MainTex);
            CBUFFER_START(UnityPerMaterial)
                float4 _MainTex_ST;
                float _SrcBlend, _DstBlend, _SoftFade, _FogToBlack, _Fogged, _Hdr;
            CBUFFER_END
            struct Attributes { float3 positionOS : POSITION; float2 uv : TEXCOORD0; float4 corner : TEXCOORD1; half4 color : COLOR; };
            struct Varyings { float4 positionCS : SV_POSITION; float2 uv : TEXCOORD0; half4 color : COLOR; float4 screen : TEXCOORD1; float eyeZ : TEXCOORD2; float fog : TEXCOORD3; };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float s, c; sincos(i.corner.w, s, c);
                float2 k = float2(i.corner.x * c + i.corner.y * s, i.corner.y * c - i.corner.x * s) * i.corner.z;
                float3 right = UNITY_MATRIX_V[0].xyz, up = UNITY_MATRIX_V[1].xyz;
                float3 w = TransformObjectToWorld(i.positionOS) + right * k.x + up * k.y;
                o.positionCS = TransformWorldToHClip(w);
                o.uv = i.uv;
                o.color = half4(SRGBToLinear(saturate(i.color.rgb)), saturate(i.color.a));
                o.screen = ComputeScreenPos(o.positionCS);
                o.eyeZ = -TransformWorldToView(w).z;
                o.fog = ComputeFogFactor(o.positionCS.z);
                return o;
            }
            half4 frag(Varyings i) : SV_Target
            {
                half4 col = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, i.uv) * i.color;
                col.rgb *= _Hdr;   // the client's HDR technique (batch flag bit0) draws these particles brighter than 1
                if (_SoftFade > 0)
                {
                    float2 suv = i.screen.xy / i.screen.w;
                    float scene = LinearEyeDepth(SampleSceneDepth(suv), _ZBufferParams);
                    col.a *= saturate((scene - i.eyeZ) / _SoftFade);
                }
                clip(col.a - 0.002);
                if (_Fogged > 0) col.rgb = _FogToBlack > 0 ? MixFogColor(col.rgb, half3(0, 0, 0), i.fog) : MixFog(col.rgb, i.fog);
                return col;
            }
            ENDHLSL
        }
    }
    // ---- HDRP 17 (2026-10-28 HDRP player port): unlit forward-only, soft particles from HDRP's depth, HDRP fog
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFMirrorEffectHD"
            Tags { "LightMode" = "ForwardOnly" }
            Cull Off ZWrite Off ZTest LEqual
            Blend [_SrcBlend] [_DstBlend]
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
            TEXTURE2D(_MainTex); SAMPLER(sampler_MainTex);
            CBUFFER_START(UnityPerMaterial)
                float4 _MainTex_ST;
                float _SrcBlend, _DstBlend, _SoftFade, _FogToBlack, _Fogged, _Hdr;
            CBUFFER_END
            struct Attributes { float3 positionOS : POSITION; float2 uv : TEXCOORD0; float4 corner : TEXCOORD1; float4 color : COLOR; };
            struct Varyings { float4 positionCS : SV_POSITION; float2 uv : TEXCOORD0; float4 color : COLOR; float eyeZ : TEXCOORD2; };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float s, c; sincos(i.corner.w, s, c);
                float2 k = float2(i.corner.x * c + i.corner.y * s, i.corner.y * c - i.corner.x * s) * i.corner.z;
                float3 right = UNITY_MATRIX_V[0].xyz, up = UNITY_MATRIX_V[1].xyz;
                float3 w = TransformObjectToWorld(i.positionOS) + right * k.x + up * k.y;   // camera-relative
                o.positionCS = TransformWorldToHClip(w);
                o.uv = i.uv;
                o.color = float4(SRGBToLinear(saturate(i.color.rgb)), saturate(i.color.a));
                o.eyeZ = -TransformWorldToView(w).z;
                return o;
            }
            float4 frag(Varyings i) : SV_Target
            {
                float4 col = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, i.uv) * i.color;
                col.rgb *= _Hdr;
                if (_SoftFade > 0)
                {
                    float scene = LinearEyeDepth(LoadCameraDepth(uint2(i.positionCS.xy)), _ZBufferParams);
                    col.a *= saturate((scene - i.eyeZ) / _SoftFade);
                }
                clip(col.a - 0.002);
                if (_Fogged > 0) col.rgb = DFMFog(DFMPosInput(i.positionCS), col.rgb, _FogToBlack > 0);
                return col;
            }
            ENDHLSL
        }
    }
}
