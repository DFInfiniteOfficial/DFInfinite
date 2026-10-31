// Additive glow particles (2026-10-30 HDRP client: embers, fireflies, lava embers) - the alpha twin of DFAmbientParticleHD
// stream (position, colour, uv), alpha blended, vertex colour x texture, lit by one scalar the runtime sets every frame
// (_DFFxLux = sun / moon + sky illuminance in lux, MirrorHd) and HDRP's current exposure, fogged like the scene. HDRP only.
Shader "DFWorld/HDRP/AmbientParticleAdd"
{
    Properties
    {
        _MainTex ("Texture", 2D) = "white" {}
        _Tint ("Tint", Color) = (1,1,1,1)
        _SoftFade ("Soft particle fade (m)", Float) = 0.6
        _GlowFloor ("Glow floor (lux / pi): stays visible at night", Float) = 0.5
    }
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFAmbientParticleAdd"
            Tags { "LightMode" = "ForwardOnly" }
            Cull Off ZWrite Off ZTest LEqual
            Blend SrcAlpha One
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
                float4 _MainTex_ST; float4 _Tint; float _SoftFade; float _GlowFloor;
            CBUFFER_END
            float _DFFxLux;
            struct Attributes { float3 positionOS : POSITION; float4 color : COLOR; float2 uv : TEXCOORD0; };
            struct Varyings { float4 positionCS : SV_POSITION; float4 color : COLOR; float2 uv : TEXCOORD0; float eyeZ : TEXCOORD1; };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float3 w = TransformObjectToWorld(i.positionOS);   // Shuriken billboards come in world (camera-relative) already expanded
                o.positionCS = TransformWorldToHClip(w);
                o.color = float4(SRGBToLinear(saturate(i.color.rgb)), saturate(i.color.a)) * _Tint;
                o.uv = TRANSFORM_TEX(i.uv, _MainTex);
                o.eyeZ = -TransformWorldToView(w).z;
                return o;
            }
            float4 frag(Varyings i) : SV_Target
            {
                float4 col = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, i.uv) * i.color;
                // HDRP pass 3: scene light (sky + sun) or the glow floor (nits, exposed) - whichever is brighter
                col.rgb *= max(DFMParticleLight() * 0.6, _GlowFloor * GetCurrentExposureMultiplier());
                if (_SoftFade > 0)
                {
                    float scene = LinearEyeDepth(LoadCameraDepth(uint2(i.positionCS.xy)), _ZBufferParams);
                    col.a *= saturate((scene - i.eyeZ) / _SoftFade);
                }
                clip(col.a - 0.002);
                col.rgb = DFMFog(DFMPosInput(i.positionCS), col.rgb, false);
                return col;
            }
            ENDHLSL
        }
    }
    FallBack Off
}
