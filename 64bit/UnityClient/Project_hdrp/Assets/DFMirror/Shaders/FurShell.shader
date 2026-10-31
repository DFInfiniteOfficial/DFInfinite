// Shell + fin fur (2026-10-27, MirrorFur.cs). The fur renderer (a SkinnedMeshRenderer sharing the body part's bones) has two
// submeshes: 0 = fins (strand cards along the edges, one draw, Cull Off), 1 = shells (drawn once per shell material, the
// "more materials than submeshes" rule: one skinning pass, N cheap draws).
//   uv0 = body texture uv, uv1.x = length factor (bone regions * mask taper), uv1.y = armour coverage (0 under a piece),
//   uv2 = fin (x along the edge in metres, y = height 0 / 0.5 / 1, z = 1 for fin vertices), tangent.xyz = comb direction.
//   _FurMap R = density mask (0 = no fur), G = length multiplier.
// Strand shape at height h (0 root .. 1 tip): p = root + L * (n h + comb * _Comb h^2 + down * _Gravity h^2), L lengthened
// where the surface is seen edge-on (_RimBoost). Shells: Voronoi clumps (locks) in body uv, each a cone tapering to its tip,
// broken up by finer strands, a solid undercoat at the roots; fins: clumped strand cards, shown only near the silhouette
// (dithered fade, no popping). Alpha tested (opaque queue, z-write): no sorting, no halo.
// Lighting: wrapped diffuse + SH like URP Lit's diffuse, Kajiya-Kay highlights along the strand (white primary, albedo-tinted
// secondary), back-light transmission through the tips, rim; _Gain matches the furless body's brightness. Receives the sun's
// shadow; casts none (the body casts).
Shader "DFMirror/FurShell"
{
    Properties
    {
        _BaseMap ("Body albedo", 2D) = "white" {}
        _FurMap ("Fur map (R density, G length)", 2D) = "white" {}
        _BaseColor ("Tint", Color) = (1,1,1,1)
        _ShellH ("Shell height 0..1", Float) = 0.5
        _FurLength ("Fur length (m)", Float) = 0.045
        _Density ("Clumps per uv unit (x, y)", Vector) = (60, 60, 0, 0)
        _FinDensity ("Fin clumps per metre", Float) = 90
        _Thickness ("Clump radius at the root (cell units)", Float) = 0.75
        _Gravity ("Droop", Float) = 0.35
        _Comb ("Comb along the body", Float) = 0.6
        _RootDark ("Root brightness", Float) = 0.88
        _TipLight ("Tip lightening", Float) = 0.15
        _Wrap ("Diffuse wrap", Float) = 0.35
        _RimBoost ("Extra length at grazing view (silhouette)", Float) = 0.6
        _Gain ("Sun brightness gain (match the furless body)", Float) = 1
        _AmbGain ("Ambient brightness gain", Float) = 1
        _Spec ("Strand highlight", Float) = 0.25
        _Trans ("Back-light transmission", Float) = 0.6
        [Enum(UnityEngine.Rendering.CullMode)] _Cull ("Cull (fins: Off)", Float) = 2
    }


    SubShader
    {
        Tags { "RenderType" = "TransparentCutout" "Queue" = "AlphaTest+20" "RenderPipeline" = "UniversalPipeline" "IgnoreProjector" = "True" }

        Pass
        {
            Name "FurShell"
            Tags { "LightMode" = "UniversalForward" }
            Cull [_Cull] ZWrite On ZTest LEqual
            HLSLPROGRAM
        #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
        #define DFM_FUR_FOG(z) ComputeFogFactor(z)
        #include "Assets/DFMirror/Shaders/Include/DFMFur.hlsl"
            #pragma vertex FurVert
            #pragma fragment frag
            #pragma multi_compile _ _MAIN_LIGHT_SHADOWS _MAIN_LIGHT_SHADOWS_CASCADE
            #pragma multi_compile _ _ADDITIONAL_LIGHTS_VERTEX _ADDITIONAL_LIGHTS
            #pragma multi_compile_fragment _ _SHADOWS_SOFT _SHADOWS_SOFT_LOW _SHADOWS_SOFT_MEDIUM _SHADOWS_SOFT_HIGH
            #pragma multi_compile_fog
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Lighting.hlsl"

            half StrandSpec(float3 T, float3 H, float e) { float th = dot(T, H); return pow(saturate(sqrt(saturate(1 - th * th))), e); }

            half4 frag(Varyings i) : SV_Target
            {
                float jitter;
                clip(FurAlpha(i, jitter) - 0.5);
                float h = Height(i);
                float3 n = normalize(i.normalWS);
                float3 T = normalize(i.strandWS);
                float3 V = GetWorldSpaceNormalizeViewDir(i.positionWS);
                half3 albedo = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, i.uv).rgb * _BaseColor.rgb;
                albedo *= jitter * lerp(_RootDark, 1, h);
                albedo += _TipLight * h * h * albedo;
                Light sun = GetMainLight(TransformWorldToShadowCoord(i.positionWS));
                half atten = sun.shadowAttenuation * sun.distanceAttenuation;
                half diff = saturate((dot(n, sun.direction) + _Wrap) / (1 + _Wrap));
                half ndv = saturate(abs(dot(n, V)));
                half3 amb = SampleSH(n);
                half3 col = albedo * (amb * _AmbGain + sun.color * (diff * atten * _Gain));
                // Kajiya-Kay: white primary shifted to the root side, albedo-tinted secondary towards the tip
                float3 H = normalize(sun.direction + V);
                half s1 = StrandSpec(normalize(T + n * 0.12), H, 90);
                half s2 = StrandSpec(normalize(T - n * 0.2), H, 22);
                col += (s1 + s2 * albedo * 1.5) * _Spec * h * sun.color * (atten * saturate(diff * 1.5));
                // back light through the strand tips (sun behind the fur) and a soft sky rim
                half back = pow(saturate(dot(V, -sun.direction)), 4) * (0.4 + 0.6 * (1 - ndv));
                col += albedo * sun.color * (back * _Trans * h * atten);
                col += albedo * amb * (pow(1 - ndv, 3) * 0.2 * h);
                #if defined(_ADDITIONAL_LIGHTS) || defined(_ADDITIONAL_LIGHTS_VERTEX)
                uint count = GetAdditionalLightsCount();
                for (uint li = 0; li < count; li++)
                {
                    Light a = GetAdditionalLight(li, i.positionWS, half4(1, 1, 1, 1));
                    half d = saturate((dot(n, a.direction) + _Wrap) / (1 + _Wrap));
                    col += albedo * a.color * (d * a.distanceAttenuation * a.shadowAttenuation * _Gain);
                }
                #endif
                col = MixFog(col, i.fog);
                return half4(col, 1);
            }
            ENDHLSL
        }

        Pass
        {
            Name "DepthOnly"
            Tags { "LightMode" = "DepthOnly" }
            Cull [_Cull] ZWrite On ColorMask R
            HLSLPROGRAM
        #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
        #define DFM_FUR_FOG(z) ComputeFogFactor(z)
        #include "Assets/DFMirror/Shaders/Include/DFMFur.hlsl"
            #pragma vertex FurVert
            #pragma fragment frag
            half4 frag(Varyings i) : SV_Target { float j; clip(FurAlpha(i, j) - 0.5); return i.positionCS.z; }
            ENDHLSL
        }

        Pass
        {
            Name "DepthNormals"
            Tags { "LightMode" = "DepthNormals" }
            Cull [_Cull] ZWrite On
            HLSLPROGRAM
        #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
        #define DFM_FUR_FOG(z) ComputeFogFactor(z)
        #include "Assets/DFMirror/Shaders/Include/DFMFur.hlsl"
            #pragma vertex FurVert
            #pragma fragment frag
            #pragma multi_compile_fragment _ _GBUFFER_NORMALS_OCT
            half4 frag(Varyings i) : SV_Target
            {
                float j; clip(FurAlpha(i, j) - 0.5);
                float3 n = normalize(i.normalWS);
                #if defined(_GBUFFER_NORMALS_OCT)
                float2 o = PackNormalOctQuadEncode(n);
                return half4(PackFloat2To888(saturate(o * 0.5 + 0.5)), 0);
                #else
                return half4(n, 0);
                #endif
            }
            ENDHLSL
        }
    }
    // ---- HDRP 17 (2026-10-28 HDRP player port): forward-only, same strand lighting (wrapped diffuse + Kajiya-Kay + back light) from the HDRP sun
    // (+ its cascade shadow) and sky ambient, HDRP fog; no point lights. Opaque alpha-tested queue, z-write.
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "TransparentCutout" "Queue" = "AlphaTest+20" "IgnoreProjector" = "True" }
        Pass
        {
            Name "FurShellHD"
            Tags { "LightMode" = "ForwardOnly" }
            Cull [_Cull] ZWrite On ZTest LEqual
            HLSLPROGRAM
            #pragma vertex FurVert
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
            #define DFM_FUR_FOG(z) 0
            #include "Assets/DFMirror/Shaders/Include/DFMFur.hlsl"
            float StrandSpec(float3 T, float3 H, float e) { float th = dot(T, H); return pow(saturate(sqrt(saturate(1 - th * th))), e); }
            float4 frag(Varyings i) : SV_Target
            {
                float jitter;
                clip(FurAlpha(i, jitter) - 0.5);
                float h = Height(i);
                float3 n = normalize(i.normalWS);
                float3 T = normalize(i.strandWS);
                float3 V = GetWorldSpaceNormalizeViewDir(i.positionWS);
                float3 albedo = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, i.uv).rgb * _BaseColor.rgb;
                albedo *= jitter * lerp(_RootDark, 1, h);
                albedo += _TipLight * h * h * albedo;
                PositionInputs pi = DFMPosInput(i.positionCS);
                float3 L, sunCol;
                float atten = DFMSun(pi, n, L, sunCol);
                sunCol *= INV_PI;                                   // URP light units (lambert without 1/pi)
                float diff = saturate((dot(n, L) + _Wrap) / (1 + _Wrap));
                float ndv = saturate(abs(dot(n, V)));
                float3 amb = DFMAmbient(n);
                float3 col = albedo * (amb * _AmbGain + sunCol * (diff * atten * _Gain));
                float3 H = normalize(L + V);
                float s1 = StrandSpec(normalize(T + n * 0.12), H, 90);
                float s2 = StrandSpec(normalize(T - n * 0.2), H, 22);
                col += (s1 + s2 * albedo * 1.5) * _Spec * h * sunCol * (atten * saturate(diff * 1.5));
                float back = pow(saturate(dot(V, -L)), 4) * (0.4 + 0.6 * (1 - ndv));
                col += albedo * sunCol * (back * _Trans * h * atten);
                col += albedo * amb * (pow(1 - ndv, 3) * 0.2 * h);
                col = DFMFog(pi, col, false);
                return float4(col, 1);
            }
            ENDHLSL
        }
    }
}
