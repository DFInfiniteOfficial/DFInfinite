// Cavern-tile terrain mesh: the triplanar rock of DFWorld/Triplanar plus Darkfall's own ground types per vertex.
// Vertex colour RGBA + TEXCOORD1 xyzw = weights of up to 8 ground sets (_G0.._G7, planar world XZ, tinted like the
// terrain layers); whatever weight is left (Darkfall rock types) and steep faces show the rock.
Shader "DFWorld/CavernGround"
{
    Properties
    {
        _BaseMap ("Albedo", 2D) = "white" {}
        _SecondMap ("Albedo 2 (warm/dark rock)", 2D) = "white" {}
        _MossMap ("Moss (flat faces)", 2D) = "white" {}
        _BaseColor ("Tint", Color) = (1,1,1,1)
        _Color2 ("Tint 2", Color) = (1,1,1,1)
        _MossColor ("Moss tint", Color) = (0.5,0.6,0.4,1)
        _BumpMap ("Normal", 2D) = "bump" {}
        _BumpScale ("Normal scale", Float) = 1
        _Tile ("World tiling (metres)", Float) = 6
        _Smoothness ("Smoothness", Range(0,1)) = 0.15
        _Metallic ("Metallic", Range(0,1)) = 0
        _G0 ("Ground 0", 2D) = "white" {}
        _GTint0 ("Ground 0 tint", Color) = (1,1,1,1)
        _GTile0 ("Ground 0 tiling (m)", Float) = 10
        _G1 ("Ground 1", 2D) = "white" {}
        _GTint1 ("Ground 1 tint", Color) = (1,1,1,1)
        _GTile1 ("Ground 1 tiling (m)", Float) = 10
        _G2 ("Ground 2", 2D) = "white" {}
        _GTint2 ("Ground 2 tint", Color) = (1,1,1,1)
        _GTile2 ("Ground 2 tiling (m)", Float) = 10
        _G3 ("Ground 3", 2D) = "white" {}
        _GTint3 ("Ground 3 tint", Color) = (1,1,1,1)
        _GTile3 ("Ground 3 tiling (m)", Float) = 10
        _G4 ("Ground 4", 2D) = "white" {}
        _GTint4 ("Ground 4 tint", Color) = (1,1,1,1)
        _GTile4 ("Ground 4 tiling (m)", Float) = 10
        _G5 ("Ground 5", 2D) = "white" {}
        _GTint5 ("Ground 5 tint", Color) = (1,1,1,1)
        _GTile5 ("Ground 5 tiling (m)", Float) = 10
        _G6 ("Ground 6", 2D) = "white" {}
        _GTint6 ("Ground 6 tint", Color) = (1,1,1,1)
        _GTile6 ("Ground 6 tiling (m)", Float) = 10
        _G7 ("Ground 7", 2D) = "white" {}
        _GTint7 ("Ground 7 tint", Color) = (1,1,1,1)
        _GTile7 ("Ground 7 tiling (m)", Float) = 10
    }
    SubShader
    {
        Tags { "RenderType"="Opaque" "RenderPipeline"="UniversalPipeline" }
        LOD 200

        Pass
        {
            Name "ForwardLit"
            Tags { "LightMode"="UniversalForward" }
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
            TEXTURE2D(_SecondMap); TEXTURE2D(_MossMap);
            TEXTURE2D(_BumpMap); SAMPLER(sampler_BumpMap);
            TEXTURE2D(_G0); TEXTURE2D(_G1); TEXTURE2D(_G2); TEXTURE2D(_G3); TEXTURE2D(_G4); TEXTURE2D(_G5); TEXTURE2D(_G6); TEXTURE2D(_G7);
            CBUFFER_START(UnityPerMaterial)
                float4 _BaseColor; float4 _Color2; float4 _MossColor; float _Tile; float _Smoothness; float _Metallic; float _BumpScale;
                float4 _GTint0, _GTint1, _GTint2, _GTint3, _GTint4, _GTint5, _GTint6, _GTint7;
                float _GTile0, _GTile1, _GTile2, _GTile3, _GTile4, _GTile5, _GTile6, _GTile7;
            CBUFFER_END

            // Cheap value noise from world XZ for large-scale colour/texture variation.
            float Hash2(float2 p) { return frac(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }
            float Noise2(float2 p)
            {
                float2 i = floor(p), f = frac(p); f = f * f * (3 - 2 * f);
                return lerp(lerp(Hash2(i), Hash2(i + float2(1, 0)), f.x), lerp(Hash2(i + float2(0, 1)), Hash2(i + float2(1, 1)), f.x), f.y);
            }
            float3 TriTex(TEXTURE2D_PARAM(tex, smp), float3 wp, float3 bw, float t)
            {
                return SAMPLE_TEXTURE2D(tex, smp, wp.zy / t).rgb * bw.x + SAMPLE_TEXTURE2D(tex, smp, wp.xz / t).rgb * bw.y + SAMPLE_TEXTURE2D(tex, smp, wp.xy / t).rgb * bw.z;
            }

            struct Attributes { float4 positionOS:POSITION; float3 normalOS:NORMAL; float4 color:COLOR; float4 w2:TEXCOORD1; };
            struct Varyings { float4 positionHCS:SV_POSITION; float3 positionWS:TEXCOORD0; float3 normalWS:TEXCOORD1; float fogCoord:TEXCOORD2; float4 w1:TEXCOORD3; float4 w2:TEXCOORD4; };

            Varyings vert(Attributes IN)
            {
                Varyings OUT;
                VertexPositionInputs p = GetVertexPositionInputs(IN.positionOS.xyz);
                OUT.positionHCS = p.positionCS; OUT.positionWS = p.positionWS;
                OUT.normalWS = TransformObjectToWorldNormal(IN.normalOS);
                OUT.fogCoord = ComputeFogFactor(p.positionCS.z);
                OUT.w1 = IN.color; OUT.w2 = IN.w2;
                return OUT;
            }

            // Albedo at two world scales (macro + ~5x detail) so large smooth forms get fine rock texture, not flat grey.
            float3 TriAlbedo(float3 wp, float3 bw, float t)
            {
                float2 uvX = wp.zy / t, uvY = wp.xz / t, uvZ = wp.xy / t;
                float3 x = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, uvX).rgb;
                float3 y = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, uvY).rgb;
                float3 z = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, uvZ).rgb;
                return x * bw.x + y * bw.y + z * bw.z;
            }
            // Triplanar normal (whiteout blend) so steep rock shows real surface relief.
            float3 TriNormal(float3 wp, float3 n, float3 bw, float t)
            {
                float3 ax = UnpackNormalScale(SAMPLE_TEXTURE2D(_BumpMap, sampler_BumpMap, wp.zy / t), _BumpScale);
                float3 ay = UnpackNormalScale(SAMPLE_TEXTURE2D(_BumpMap, sampler_BumpMap, wp.xz / t), _BumpScale);
                float3 az = UnpackNormalScale(SAMPLE_TEXTURE2D(_BumpMap, sampler_BumpMap, wp.xy / t), _BumpScale);
                float3 nx = float3(ax.xy + n.zy, n.x); float3 ny = float3(ay.xy + n.xz, n.y); float3 nz = float3(az.xy + n.xy, n.z);
                return normalize(nx.zyx * bw.x + ny.xzy * bw.y + nz.xyz * bw.z);
            }

            half4 frag(Varyings IN) : SV_Target
            {
                float3 wp = IN.positionWS;
                float3 n = normalize(IN.normalWS);
                float3 bw = pow(abs(n), 4); bw /= (bw.x + bw.y + bw.z);
                // Two rock textures (grey cliff + warm/dark rock) blended by large-scale noise, plus fine detail.
                float blend = saturate(Noise2(wp.xz * 0.012) * 1.5 - 0.25);
                float3 rock1 = TriTex(TEXTURE2D_ARGS(_BaseMap, sampler_BaseMap), wp, bw, _Tile) * _BaseColor.rgb;
                float3 rock2 = TriTex(TEXTURE2D_ARGS(_SecondMap, sampler_BaseMap), wp, bw, _Tile * 1.3) * _Color2.rgb;
                float3 macro = lerp(rock1, rock2, blend);
                float3 detail = TriAlbedo(wp, bw, _Tile * 0.19);
                float3 albedo = macro * 0.55 + macro * detail * 1.1; // keep macro colour, modulate by fine detail
                // Moss on up-facing, lower, wetter faces for green variation.
                float moss = saturate(n.y * 1.3 - 0.35) * saturate(Noise2(wp.xz * 0.03 + 11) * 1.6 - 0.3);
                float3 mossCol = TriTex(TEXTURE2D_ARGS(_MossMap, sampler_BaseMap), wp, bw, _Tile * 0.7) * _MossColor.rgb;
                albedo = lerp(albedo, mossCol, moss * 0.7);
                float3 nrm = TriNormal(wp, n, bw, _Tile * 0.19);

                // Darkfall ground types (planar, they only show on gentle slopes; steep faces stay rock).
                #define G(i, w) SAMPLE_TEXTURE2D(_G##i, sampler_BaseMap, wp.xz / _GTile##i).rgb * _GTint##i.rgb * (w)
                float4 w1 = IN.w1, w2 = IN.w2; float gs = dot(w1, 1) + dot(w2, 1);
                float3 ground = G(0, w1.x) + G(1, w1.y) + G(2, w1.z) + G(3, w1.w) + G(4, w2.x) + G(5, w2.y) + G(6, w2.z) + G(7, w2.w);
                ground /= max(gs, 1e-4);
                float gw = saturate(gs) * smoothstep(0.45, 0.75, n.y);
                albedo = lerp(albedo, ground, gw);
                nrm = normalize(lerp(nrm, n, gw * 0.7));

                SurfaceData s = (SurfaceData)0;
                s.albedo = albedo; s.metallic = _Metallic; s.smoothness = _Smoothness; s.occlusion = 1; s.alpha = 1;
                InputData d = (InputData)0;
                d.positionWS = IN.positionWS;
                d.normalWS = nrm;
                d.viewDirectionWS = GetWorldSpaceNormalizeViewDir(IN.positionWS);
                d.shadowCoord = TransformWorldToShadowCoord(IN.positionWS);
                d.fogCoord = IN.fogCoord;
                d.bakedGI = SampleSH(nrm);
                half4 color = UniversalFragmentPBR(d, s);
                color.rgb = MixFog(color.rgb, IN.fogCoord);
                return color;
            }
            ENDHLSL
        }

        // Reuse URP Lit's shadow + depth passes (position-only; correct for any opaque mesh).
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
            #define DF_CAVERN_GROUND
            #define DF_NEED_WEIGHTS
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
            #define DF_CAVERN_GROUND
            #define DF_NEED_WEIGHTS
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
            #define DF_CAVERN_GROUND
            #define DF_NEED_WEIGHTS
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
            #define DF_CAVERN_GROUND
            #define DF_NEED_WEIGHTS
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
