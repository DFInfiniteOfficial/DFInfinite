// Darkfall waterfalls in the HDRP client (2026-10-31, MirrorHdWater). The original shaderwaterfall.xml -> waterfall.teq draws the
// waterfall mesh with ONE texture (waterfall_b_001 / _tar_01 / _acid_01 / _fountain_a_001) sampled twice, both layers scrolling
// down the mesh's v axis (frac(TOTAL_TIME) and frac(TOTAL_TIME * 1.47)), averaged, lit by |N.L| + the ambient, alpha blended,
// two-sided, no alpha test. The world generator gave every "water" material (lakes, rivers, waterfalls alike) the one still-water
// material DF_GaiaWater (dark teal, no texture, mirror smooth, a 40x tiled wave normal map): on the tall vertical waterfall
// sheets that read as dark, jagged, stretched spikes. This shader restores the original: the texture, its two scrolling layers
// (plus a third, faster and coarser streak layer for the falling look), translucency from the texture alpha, the sun / moon and
// sky ambient as on HDRP Lit, a little sky reflection at grazing angles, soft fade where the sheet meets rock or the pool, HDRP fog.
// _FlowSign (+1 / -1, per material: MirrorHdWater measures on the mesh which way along v is down) keeps the water falling.
Shader "DFMirror/HDRP/Waterfall"
{
    Properties
    {
        _MainTex ("Waterfall texture", 2D) = "white" {}
        _Tint ("Tint", Color) = (1,1,1,1)
        _Speed ("Scroll speeds (uv / s): layer 1, layer 2, streaks", Vector) = (1, 1.47, 1.9, 0)
        _FlowSign ("Flow sign along v", Float) = 1
        _Opacity ("Opacity", Float) = 0.92
        _Foam ("White water streaks", Float) = 0.35
        _SoftFade ("Soft fade against geometry (m)", Float) = 0.8
        _Brightness ("Brightness", Float) = 1
        _Reflect ("Sky reflection", Float) = 0.12
        [HideInInspector] _TimeOffset ("Time offset (s, tests)", Float) = 0
    }
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFWaterfall"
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
                float4 _MainTex_ST; float4 _Tint; float4 _Speed; float _FlowSign, _Opacity, _Foam, _SoftFade, _Brightness, _Reflect, _TimeOffset;
            CBUFFER_END
            struct Attributes { float3 positionOS : POSITION; float3 normalOS : NORMAL; float2 uv : TEXCOORD0; };
            struct Varyings
            {
                float4 positionCS : SV_POSITION;
                float4 uv01 : TEXCOORD0;      // layer 1 (xy), layer 2 (zw)
                float3 uv2z : TEXCOORD1;      // streak layer (xy), view depth (z)
                float3 normalWS : TEXCOORD2;
            };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float3 w = TransformObjectToWorld(i.positionOS);
                o.positionCS = TransformWorldToHClip(w);
                o.normalWS = TransformObjectToWorldNormal(i.normalOS);
                float t = _Time.y + _TimeOffset, s = _FlowSign;
                // frac() on the time only: the jump at the wrap is a whole texture repeat (the textures wrap), never visible
                o.uv01.xy = i.uv + float2(0, s * frac(t * _Speed.x));
                o.uv01.zw = i.uv + float2(0.5, s * frac(t * _Speed.y));
                o.uv2z.xy = i.uv * float2(1.7, 0.55) + float2(0.31, s * frac(t * _Speed.z * 0.55));
                o.uv2z.z = -TransformWorldToView(w).z;
                return o;
            }
            float4 frag(Varyings i, bool front : SV_IsFrontFace) : SV_Target
            {
                float4 a = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, i.uv01.xy);
                float4 b = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, i.uv01.zw);
                float4 c = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, i.uv2z.xy);
                float4 col = (a + b) * 0.5;                       // the original: BaseTex * 0.5 + BaseTex2 * 0.5
                float streak = saturate(c.a * 1.4 - 0.35);        // fast coarse streaks: white water racing down the sheet
                col.rgb = lerp(col.rgb, max(col.rgb, dot(col.rgb, 1.0 / 3.0) * 1.25), _Foam * streak);
                float alpha = saturate((col.a * 0.8 + streak * 0.25) * _Opacity);

                PositionInputs pi = DFMPosInput(i.positionCS);
                float3 n = normalize(i.normalWS) * (front ? 1 : -1);
                float3 V = GetWorldSpaceNormalizeViewDir(pi.positionWS);
                // light: the sun / moon on both faces (a thin sheet of water; the original lit |N.L| plus the light's height) and the
                // sky ambient half from the face, half from above, as HDRP Lit would light albedo
                float3 L, sunCol; float sh = DFMSun(pi, n, L, sunCol);
                float lam = saturate(abs(dot(n, L)) * 0.65 + saturate(L.y) * 0.35);
                float3 lit = sunCol * lam * sh * INV_PI + DFMAmbient(n) * 0.5 + DFMAmbient(float3(0, 1, 0)) * 0.5;
                float3 rgb = col.rgb * _Tint.rgb * lit * _Brightness;
                // grazing sky reflection (water sheen), weighted by the coverage so thin edges do not turn into mirrors
                float fres = pow(1 - saturate(abs(dot(n, V))), 4);
                rgb += DFMSkyReflection(reflect(-V, n), 0.35) * _Reflect * fres;
                // soft contact with rock / the pool / the terrain under the sheet
                if (_SoftFade > 0)
                {
                    float scene = LinearEyeDepth(LoadCameraDepth(uint2(i.positionCS.xy)), _ZBufferParams);
                    alpha *= saturate((scene - i.uv2z.z) / _SoftFade);
                }
                alpha *= _Tint.a;
                clip(alpha - 0.004);
                rgb = min(rgb, 64.0);
                rgb = DFMFog(pi, rgb, false);
                return float4(rgb, alpha);
            }
            ENDHLSL
        }
    }
    FallBack Off
}
