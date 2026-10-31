// HDRP pass 7 (2026-10-30): the Alfar acid vapour - DFWorld/HDRP/AmbientParticle (scene-lit albedo puff: sky ambient + the one
// sun / moon, soft particles, scene fog) plus a faint self-glow at night: a sickly green shimmer that keeps the vapour readable
// under the moon without becoming the old glowing blobs.
//  - _GlowColor.rgb = the glow in PRE-EXPOSED units (a share of the metered mid-grey, ~0.18 = mid-grey), so the night's fixed EV
//    does not change how faint it is; MirrorAtmosphere sets it x the controller's night share (MirrorLighting.Current.night),
//    0 by day, so the day look is unchanged.
//  - the glow follows the puff's own alpha (texture x vertex alpha x soft fade): it lies IN the vapour, never a disc.
//  - shimmer: two slow sine waves over world position and time (0.45..1), so the glow breathes and crawls through the bank.
//  - fogged like the scene (distance haze swallows it as it does the puff).
Shader "DFMirror/HDRP/GlowVapour"
{
    Properties
    {
        _MainTex ("Texture", 2D) = "white" {}
        _Tint ("Tint", Color) = (1,1,1,1)
        _SoftFade ("Soft particle fade (m)", Float) = 2
        _GlowColor ("Night glow (pre-exposed, rgb)", Color) = (0,0,0,0)
    }
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFGlowVapour"
            Tags { "LightMode" = "ForwardOnly" }
            Cull Off ZWrite Off ZTest LEqual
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
            TEXTURE2D(_MainTex); SAMPLER(sampler_MainTex);
            CBUFFER_START(UnityPerMaterial)
                float4 _MainTex_ST; float4 _Tint; float _SoftFade; float4 _GlowColor;
            CBUFFER_END
            struct Attributes { float3 positionOS : POSITION; float4 color : COLOR; float2 uv : TEXCOORD0; };
            struct Varyings { float4 positionCS : SV_POSITION; float4 color : COLOR; float2 uv : TEXCOORD0; float eyeZ : TEXCOORD1; float3 absPos : TEXCOORD2; };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float3 w = TransformObjectToWorld(i.positionOS);   // Shuriken billboards come in world (camera-relative) already expanded
                o.positionCS = TransformWorldToHClip(w);
                o.color = float4(SRGBToLinear(saturate(i.color.rgb)), saturate(i.color.a)) * _Tint;
                o.uv = TRANSFORM_TEX(i.uv, _MainTex);
                o.eyeZ = -TransformWorldToView(w).z;
                o.absPos = GetAbsolutePositionWS(w);
                return o;
            }
            float4 frag(Varyings i) : SV_Target
            {
                float4 tex = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, i.uv);
                float4 col = tex * i.color;
                col.rgb *= DFMParticleLight();
                if (_SoftFade > 0)
                {
                    float scene = LinearEyeDepth(LoadCameraDepth(uint2(i.positionCS.xy)), _ZBufferParams);
                    col.a *= saturate((scene - i.eyeZ) / _SoftFade);
                }
                clip(col.a - 0.002);
                // night shimmer: the glow is carried by the blend (rgb x alpha), so it is a tint of light inside the vapour
                float t = _Time.y;
                float3 p = i.absPos;
                float sh = 0.5 + 0.5 * sin(t * 0.9 + p.x * 0.21 + p.z * 0.13) * sin(t * 0.55 + p.z * 0.17 - p.y * 0.4);
                sh = lerp(0.45, 1.0, sh);
                col.rgb += _GlowColor.rgb * sh * (0.6 + 0.4 * tex.a);
                col.rgb = DFMFog(DFMPosInput(i.positionCS), col.rgb, false);
                return col;
            }
            ENDHLSL
        }
    }
    FallBack Off
}
