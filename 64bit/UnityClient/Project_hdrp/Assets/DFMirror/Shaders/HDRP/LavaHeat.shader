// Heat shimmer over lava (2026-11-02, MirrorHdLava): soft particle sprites that only write HDRP's distortion buffer (pixel
// offsets, DistortionVectors pass), so the air over a lava pool wobbles. Nothing is drawn into the colour buffer. The URP
// heat haze (MirrorGodRaysFeature) never ran in the HDRP player. Strength = particle colour alpha * _Strength (pixels).
Shader "DFMirror/HDRP/LavaHeat"
{
    Properties
    {
        _Strength ("Strength (pixels)", Float) = 3
        _Scale ("Ripple scale", Float) = 3
        _Speed ("Ripple speed", Float) = 1.2
    }
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline"="HDRenderPipeline" "RenderType"="Transparent" "Queue"="Transparent" "IgnoreProjector"="True" }
        Pass
        {
            Name "DistortionVectors"
            Tags { "LightMode"="DistortionVectors" }
            Stencil { WriteMask 2 Ref 2 Comp Always Pass Replace }
            Blend One One, One One
            BlendOp Add, Max
            ZTest LEqual
            ZWrite Off
            Cull Off
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment frag
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/Common.hlsl"
            #include "Packages/com.unity.render-pipelines.high-definition/Runtime/ShaderLibrary/ShaderVariables.hlsl"
            #include "Packages/com.unity.render-pipelines.high-definition/Runtime/Material/Builtin/BuiltinData.hlsl"
            CBUFFER_START(UnityPerMaterial)
                float _Strength, _Scale, _Speed;
            CBUFFER_END
            struct Attributes { float3 positionOS : POSITION; float4 color : COLOR; float2 uv : TEXCOORD0; };
            struct Varyings { float4 positionCS : SV_POSITION; float4 color : COLOR; float2 uv : TEXCOORD0; float2 seed : TEXCOORD1; };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float3 w = TransformObjectToWorld(i.positionOS);   // particles: already world (camera-relative) vertices
                o.positionCS = TransformWorldToHClip(w);
                o.color = i.color; o.uv = i.uv;
                o.seed = frac(i.color.rg * 7.31 + i.positionOS.xz * 0.013);
                return o;
            }
            float H(float2 p) { return frac(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }
            float N(float2 p) { float2 i = floor(p), f = frac(p); float2 u = f * f * (3 - 2 * f);
                return lerp(lerp(H(i), H(i + float2(1, 0)), u.x), lerp(H(i + float2(0, 1)), H(i + 1), u.x), u.y); }
            float4 frag(Varyings i) : SV_Target
            {
                float2 c = i.uv * 2 - 1;
                float fade = saturate(1 - dot(c, c)); fade *= fade;
                float t = _Time.y * _Speed;
                float2 p = i.uv * _Scale + i.seed * 10;
                // rising ripples: noise scrolling up the sprite, two octaves
                float2 d = float2(N(p + float2(0, -t)) - 0.5, N(p * 1.9 + float2(3.1, -t * 1.6)) - 0.5);
                d += 0.5 * float2(N(p * 3.7 + float2(-t, 7)) - 0.5, N(p * 3.3 + float2(5, -t * 2.1)) - 0.5);
                float2 dist = d * 2 * _Strength * fade * i.color.a;
                float4 outBuffer;
                EncodeDistortion(dist, 0, true, outBuffer);
                return outBuffer;
            }
            ENDHLSL
        }
    }
    FallBack Off
}
