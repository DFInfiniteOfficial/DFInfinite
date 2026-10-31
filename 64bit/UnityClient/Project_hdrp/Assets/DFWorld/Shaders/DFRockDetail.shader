// Darkfall rock models with their exact shape (= the game's collision). Colour, moss and markings come from Darkfall's
// own UV texture; a world-space triplanar Gaia rock albedo + normal adds the fine surface detail Darkfall's low-res
// textures lack, without stretching on steep faces. Optional alpha clip for the few CKey (alpha-test) rock materials.
Shader "DFWorld/RockDetail"
{
    Properties
    {
        _BaseMap ("Darkfall texture", 2D) = "white" {}
        _BaseColor ("Tint", Color) = (1,1,1,1)
        _DetailMap ("Detail albedo (Gaia rock)", 2D) = "grey" {}
        _DetailNormal ("Detail normal", 2D) = "bump" {}
        _DetailMean ("Detail mean brightness", Float) = 0.45
        _DetailStrength ("Detail strength", Range(0,1)) = 0.6
        _BumpScale ("Normal strength", Float) = 1
        _Tile ("Detail tiling (metres)", Float) = 3
        _Smoothness ("Smoothness", Range(0,1)) = 0.12
        _Cutoff ("Alpha cutoff (0 = solid)", Range(0,1)) = 0
    }
    SubShader
    {
        Tags { "RenderType"="Opaque" "RenderPipeline"="UniversalPipeline" }
        LOD 200

        Pass
        {
            Name "ForwardLit"
            Tags { "LightMode"="UniversalForward" }
            Cull Back
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment frag
            #pragma multi_compile _ _MAIN_LIGHT_SHADOWS _MAIN_LIGHT_SHADOWS_CASCADE
            #pragma multi_compile _ _ADDITIONAL_LIGHTS_VERTEX _ADDITIONAL_LIGHTS
            #pragma multi_compile _ _SHADOWS_SOFT
            #pragma multi_compile_fog
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Lighting.hlsl"

            TEXTURE2D(_BaseMap); SAMPLER(sampler_BaseMap);
            TEXTURE2D(_DetailMap); SAMPLER(sampler_DetailMap);
            TEXTURE2D(_DetailNormal); SAMPLER(sampler_DetailNormal);
            CBUFFER_START(UnityPerMaterial)
                float4 _BaseMap_ST; float4 _BaseColor; float _DetailMean; float _DetailStrength; float _BumpScale; float _Tile; float _Smoothness; float _Cutoff;
            CBUFFER_END

            struct Attributes { float4 positionOS:POSITION; float3 normalOS:NORMAL; float2 uv:TEXCOORD0; };
            struct Varyings { float4 positionHCS:SV_POSITION; float3 positionWS:TEXCOORD0; float3 normalWS:TEXCOORD1; float2 uv:TEXCOORD2; float fogCoord:TEXCOORD3; };

            Varyings vert(Attributes IN)
            {
                Varyings OUT;
                VertexPositionInputs p = GetVertexPositionInputs(IN.positionOS.xyz);
                OUT.positionHCS = p.positionCS; OUT.positionWS = p.positionWS;
                OUT.normalWS = TransformObjectToWorldNormal(IN.normalOS);
                OUT.uv = TRANSFORM_TEX(IN.uv, _BaseMap);
                OUT.fogCoord = ComputeFogFactor(p.positionCS.z);
                return OUT;
            }

            float3 TriAlbedo(float3 wp, float3 bw, float t)
            {
                return SAMPLE_TEXTURE2D(_DetailMap, sampler_DetailMap, wp.zy / t).rgb * bw.x
                     + SAMPLE_TEXTURE2D(_DetailMap, sampler_DetailMap, wp.xz / t).rgb * bw.y
                     + SAMPLE_TEXTURE2D(_DetailMap, sampler_DetailMap, wp.xy / t).rgb * bw.z;
            }
            // Triplanar normal, whiteout blend.
            float3 TriNormal(float3 wp, float3 n, float3 bw, float t)
            {
                float3 ax = UnpackNormalScale(SAMPLE_TEXTURE2D(_DetailNormal, sampler_DetailNormal, wp.zy / t), _BumpScale);
                float3 ay = UnpackNormalScale(SAMPLE_TEXTURE2D(_DetailNormal, sampler_DetailNormal, wp.xz / t), _BumpScale);
                float3 az = UnpackNormalScale(SAMPLE_TEXTURE2D(_DetailNormal, sampler_DetailNormal, wp.xy / t), _BumpScale);
                float3 nx = float3(ax.xy + n.zy, n.x); float3 ny = float3(ay.xy + n.xz, n.y); float3 nz = float3(az.xy + n.xy, n.z);
                return normalize(nx.zyx * bw.x + ny.xzy * bw.y + nz.xyz * bw.z);
            }

            half4 frag(Varyings IN) : SV_Target
            {
                float4 df = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, IN.uv) * _BaseColor;
                clip(df.a - _Cutoff);
                float3 wp = IN.positionWS;
                float3 n = normalize(IN.normalWS);
                float3 bw = pow(abs(n), 4); bw /= (bw.x + bw.y + bw.z);
                // Darkfall colour, modulated by the detail texture's relative brightness (keeps the average colour).
                float3 detail = TriAlbedo(wp, bw, _Tile) / max(_DetailMean, 0.05);
                float3 albedo = df.rgb * lerp(1, detail, _DetailStrength);
                float3 nrm = TriNormal(wp, n, bw, _Tile);

                SurfaceData s = (SurfaceData)0;
                s.albedo = saturate(albedo); s.metallic = 0; s.smoothness = _Smoothness; s.occlusion = 1; s.alpha = 1;
                InputData d = (InputData)0;
                d.positionWS = wp; d.normalWS = nrm;
                d.viewDirectionWS = GetWorldSpaceNormalizeViewDir(wp);
                d.shadowCoord = TransformWorldToShadowCoord(wp);
                d.fogCoord = IN.fogCoord;
                d.bakedGI = SampleSH(nrm);
                half4 color = UniversalFragmentPBR(d, s);
                color.rgb = MixFog(color.rgb, IN.fogCoord);
                return color;
            }
            ENDHLSL
        }

        UsePass "Universal Render Pipeline/Lit/ShadowCaster"
        UsePass "Universal Render Pipeline/Lit/DepthOnly"
    }

    // ---- HDRP 17 (DFWorld HDRP pilot): same look through HDRP's Lit lighting model (DFWorld/Shaders/HDRP/*.hlsl) ----
    SubShader
    {
        Tags { "RenderPipeline"="HDRenderPipeline" "RenderType"="Opaque" }
        Pass
        {
            Name "GBuffer"
            Tags { "LightMode"="GBuffer" }
            Cull Back
            ZTest LEqual
            Stencil { WriteMask 14 Ref 10 Comp Always Pass Replace }
            HLSLPROGRAM
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #define DF_ROCK_DETAIL
            #pragma multi_compile _ DEBUG_DISPLAY
            #pragma multi_compile_fragment _ PROBE_VOLUMES_L1 PROBE_VOLUMES_L2
            #pragma multi_compile_fragment _ RENDERING_LAYERS
            #define SHADERPASS SHADERPASS_GBUFFER
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDRock.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPost.hlsl"
            ENDHLSL
        }
        Pass
        {
            Name "ShadowCaster"
            Tags { "LightMode"="ShadowCaster" }
            Cull Back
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
            #define DF_ROCK_DETAIL
            #define SHADERPASS SHADERPASS_SHADOWS
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDRock.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPost.hlsl"
            ENDHLSL
        }
        Pass
        {
            Name "DepthOnly"
            Tags { "LightMode"="DepthOnly" }
            Cull Back
            ZWrite On
            Stencil { WriteMask 8 Ref 8 Comp Always Pass Replace }
            HLSLPROGRAM
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #define DF_ROCK_DETAIL
            #pragma multi_compile _ WRITE_NORMAL_BUFFER
            #pragma multi_compile _ WRITE_DECAL_BUFFER WRITE_RENDERING_LAYER
            #pragma multi_compile _ WRITE_MSAA_DEPTH
            #define SHADERPASS SHADERPASS_DEPTH_ONLY
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDRock.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPost.hlsl"
            ENDHLSL
        }
        Pass
        {
            Name "Forward"
            Tags { "LightMode"="Forward" }
            Stencil { WriteMask 6 Ref 0 Comp Always Pass Replace }
            ZTest Equal
            ZWrite Off
            Cull Back
            HLSLPROGRAM
            #pragma target 4.5
            #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #define DF_ROCK_DETAIL
            #pragma multi_compile _ DEBUG_DISPLAY
            #pragma multi_compile_fragment _ PROBE_VOLUMES_L1 PROBE_VOLUMES_L2
            #pragma multi_compile_fragment SCREEN_SPACE_SHADOWS_OFF SCREEN_SPACE_SHADOWS_ON
            #pragma multi_compile_fragment PUNCTUAL_SHADOW_LOW PUNCTUAL_SHADOW_MEDIUM PUNCTUAL_SHADOW_HIGH
            #pragma multi_compile_fragment DIRECTIONAL_SHADOW_LOW DIRECTIONAL_SHADOW_MEDIUM DIRECTIONAL_SHADOW_HIGH
            #pragma multi_compile_fragment AREA_SHADOW_MEDIUM AREA_SHADOW_HIGH
            #pragma multi_compile USE_FPTL_LIGHTLIST USE_CLUSTERED_LIGHTLIST
            #define SHADERPASS SHADERPASS_FORWARD
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDRock.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPost.hlsl"
            ENDHLSL
        }
    }
    FallBack "Universal Render Pipeline/Lit"
}
