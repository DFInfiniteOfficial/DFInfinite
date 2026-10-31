// Overhang / arch patch mesh (Darkfall's own triangles filling the terrain holes, DFWorldGen.TerrainPatch): Darkfall's
// ground types per vertex like DFWorld/CavernGround (vertex colour RGBA + TEXCOORD1 xyzw = weights of up to 8 ground
// sets), and on steep faces exactly the terrain's cliff rock (DFCliffRock.hlsl, same textures, slope thresholds,
// wide-area ground colour and snow), so patches and heightmap cliffs read as one rock where they meet.
Shader "DFWorld/CliffPatch"
{
    Properties
    {
        _CliffMap("Cliff rock", 2D) = "grey" {}
        _CliffMap2("Cliff rock 2", 2D) = "grey" {}
        _CliffNormal("Cliff normal", 2D) = "bump" {}
        _CliffTile("Cliff tiling (metres)", Float) = 8
        _CliffTint("Cliff tint", Color) = (1,1,1,1)
        _CliffTint2("Cliff tint 2", Color) = (1,1,1,1)
        _CliffStart("Cliff starts at slope (1 - normal.y)", Float) = 0.26
        _CliffEnd("Full cliff at slope", Float) = 0.42
        _CliffGroundTint("How much the ground colour tints the cliff", Range(0,1)) = 0.3
        _CliffNormalScale("Cliff normal strength", Float) = 1.2
        _CliffColorMap("Wide-area ground colour (rgb) + snow share (a), per tile", 2D) = "grey" {}
        _CliffSnowColor("Snow on cliff ledges", Color) = (0.86,0.88,0.92,1)
        _CliffMapRect("Tile corner x, z, size (world -> _CliffColorMap uv)", Vector) = (0,0,1024,0)
        _CliffMaskMap("Steep-wall mask (r), per tile", 2D) = "black" {}
        _Control0("Terrain alphamap 0 (layers 0-3)", 2D) = "black" {}
        _Control1("Terrain alphamap 1 (layers 4-7)", 2D) = "black" {}
        _GControl("1 = ground sets are the terrain layers in terrain order (alphamaps usable)", Float) = 0
        _Smoothness ("Smoothness", Range(0,1)) = 0.1
        _G0 ("Ground 0", 2D) = "white" {}
        _GTint0 ("Ground 0 tint", Color) = (1,1,1,1)
        _GTile0 ("Ground 0 tiling (m)", Float) = 10
        _GN0 ("Ground 0 normal", 2D) = "bump" {}
        _GSurf0 ("Ground 0 normal scale (x), smoothness (y), tile offset / tile size (zw)", Vector) = (0,0,0,0)
        _G1 ("Ground 1", 2D) = "white" {}
        _GTint1 ("Ground 1 tint", Color) = (1,1,1,1)
        _GTile1 ("Ground 1 tiling (m)", Float) = 10
        _GN1 ("Ground 1 normal", 2D) = "bump" {}
        _GSurf1 ("Ground 1 normal scale (x), smoothness (y), tile offset / tile size (zw)", Vector) = (0,0,0,0)
        _G2 ("Ground 2", 2D) = "white" {}
        _GTint2 ("Ground 2 tint", Color) = (1,1,1,1)
        _GTile2 ("Ground 2 tiling (m)", Float) = 10
        _GN2 ("Ground 2 normal", 2D) = "bump" {}
        _GSurf2 ("Ground 2 normal scale (x), smoothness (y), tile offset / tile size (zw)", Vector) = (0,0,0,0)
        _G3 ("Ground 3", 2D) = "white" {}
        _GTint3 ("Ground 3 tint", Color) = (1,1,1,1)
        _GTile3 ("Ground 3 tiling (m)", Float) = 10
        _GN3 ("Ground 3 normal", 2D) = "bump" {}
        _GSurf3 ("Ground 3 normal scale (x), smoothness (y), tile offset / tile size (zw)", Vector) = (0,0,0,0)
        _G4 ("Ground 4", 2D) = "white" {}
        _GTint4 ("Ground 4 tint", Color) = (1,1,1,1)
        _GTile4 ("Ground 4 tiling (m)", Float) = 10
        _GN4 ("Ground 4 normal", 2D) = "bump" {}
        _GSurf4 ("Ground 4 normal scale (x), smoothness (y), tile offset / tile size (zw)", Vector) = (0,0,0,0)
        _G5 ("Ground 5", 2D) = "white" {}
        _GTint5 ("Ground 5 tint", Color) = (1,1,1,1)
        _GTile5 ("Ground 5 tiling (m)", Float) = 10
        _GN5 ("Ground 5 normal", 2D) = "bump" {}
        _GSurf5 ("Ground 5 normal scale (x), smoothness (y), tile offset / tile size (zw)", Vector) = (0,0,0,0)
        _G6 ("Ground 6", 2D) = "white" {}
        _GTint6 ("Ground 6 tint", Color) = (1,1,1,1)
        _GTile6 ("Ground 6 tiling (m)", Float) = 10
        _GN6 ("Ground 6 normal", 2D) = "bump" {}
        _GSurf6 ("Ground 6 normal scale (x), smoothness (y), tile offset / tile size (zw)", Vector) = (0,0,0,0)
        _G7 ("Ground 7", 2D) = "white" {}
        _GTint7 ("Ground 7 tint", Color) = (1,1,1,1)
        _GTile7 ("Ground 7 tiling (m)", Float) = 10
        _GN7 ("Ground 7 normal", 2D) = "bump" {}
        _GSurf7 ("Ground 7 normal scale (x), smoothness (y), tile offset / tile size (zw)", Vector) = (0,0,0,0)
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
            #pragma multi_compile _ _MAIN_LIGHT_SHADOWS _MAIN_LIGHT_SHADOWS_CASCADE _MAIN_LIGHT_SHADOWS_SCREEN
            #pragma multi_compile _ _ADDITIONAL_LIGHTS_VERTEX _ADDITIONAL_LIGHTS
            #pragma multi_compile _ _FORWARD_PLUS
            #pragma multi_compile_fragment _ _SHADOWS_SOFT _SHADOWS_SOFT_LOW _SHADOWS_SOFT_MEDIUM _SHADOWS_SOFT_HIGH
            #pragma multi_compile_fragment _ _SCREEN_SPACE_OCCLUSION
            #pragma multi_compile_fog
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Lighting.hlsl"

            TEXTURE2D(_G0); TEXTURE2D(_G1); TEXTURE2D(_G2); TEXTURE2D(_G3); TEXTURE2D(_G4); TEXTURE2D(_G5); TEXTURE2D(_G6); TEXTURE2D(_G7);
            TEXTURE2D(_GN0); TEXTURE2D(_GN1); TEXTURE2D(_GN2); TEXTURE2D(_GN3); TEXTURE2D(_GN4); TEXTURE2D(_GN5); TEXTURE2D(_GN6); TEXTURE2D(_GN7);
            TEXTURE2D(_Control0); TEXTURE2D(_Control1); SAMPLER(sampler_Control0);
            SAMPLER(sampler_G0);
            CBUFFER_START(UnityPerMaterial)
                float _CliffTile, _CliffStart, _CliffEnd, _CliffGroundTint, _CliffNormalScale; float4 _CliffTint, _CliffTint2, _CliffSnowColor;
                float4 _CliffMapRect; float _Smoothness; float _GControl; float4 _Control0_TexelSize;
                float4 _GTint0, _GTint1, _GTint2, _GTint3, _GTint4, _GTint5, _GTint6, _GTint7;
                float _GTile0, _GTile1, _GTile2, _GTile3, _GTile4, _GTile5, _GTile6, _GTile7;
                float4 _GSurf0, _GSurf1, _GSurf2, _GSurf3, _GSurf4, _GSurf5, _GSurf6, _GSurf7;
            CBUFFER_END
            #define DF_CLIFF_PARAMS_IN_CBUFFER
            #include "DFCliffRock.hlsl"

            // TEXCOORD2.x = 1 where the vertex lies on the heightmap's (top) surface: there the terrain's own alphamaps apply
            struct Attributes { float4 positionOS:POSITION; float3 normalOS:NORMAL; float4 color:COLOR; float4 w2:TEXCOORD1; float2 top:TEXCOORD2; };
            struct Varyings { float4 positionHCS:SV_POSITION; float3 positionWS:TEXCOORD0; float3 normalWS:TEXCOORD1; float fogCoord:TEXCOORD2; float4 w1:TEXCOORD3; float4 w2:TEXCOORD4; float top:TEXCOORD5; float2 dfXZ:TEXCOORD6; };

            Varyings vert(Attributes IN)
            {
                Varyings OUT;
                VertexPositionInputs p = GetVertexPositionInputs(IN.positionOS.xyz);
                OUT.positionHCS = p.positionCS; OUT.positionWS = p.positionWS;
                OUT.normalWS = TransformObjectToWorldNormal(IN.normalOS);
                OUT.fogCoord = ComputeFogFactor(p.positionCS.z);
                OUT.w1 = IN.color; OUT.w2 = IN.w2; OUT.top = IN.top.x * _GControl;
                // Darkfall world XZ = object space: the mirror player's floating origin moves the tile roots (world space
                // shifts by multiples of 1024 m), so every tile-map lookup (mask, colour, alphamaps, layer uv) uses this
                OUT.dfXZ = IN.positionOS.xz;
                return OUT;
            }

            half4 frag(Varyings IN) : SV_Target
            {
                float3 wp = IN.positionWS;
                half3 n = normalize(IN.normalWS);
                // Darkfall ground types (planar world XZ like the terrain layers, with their normal maps and smoothness =
                // albedo alpha x layer smoothness, as URP terrain does), so patch ground matches the terrain ground
                // Where the patch is the terrain's top surface (cliff walls, the rims of every hole) it takes the terrain's own
                // per-metre alphamaps, sampled like URP terrain does, instead of Darkfall's vertex weights interpolated over
                // big triangles: the ground is then the same on both sides of the 1 m hole edge. Elsewhere (under arches,
                // cave floors) the vertex weights; IN.top fades between them over the triangles at the edge of the top surface.
                float2 tuv = (IN.dfXZ - _CliffMapRect.xy) / _CliffMapRect.z;
                float4 w1 = IN.w1, w2 = IN.w2;
                if (IN.top > 0.001)
                {
                    float2 suv = (tuv * (_Control0_TexelSize.zw - 1) + 0.5) * _Control0_TexelSize.xy;
                    w1 = lerp(w1, SAMPLE_TEXTURE2D(_Control0, sampler_Control0, suv), IN.top);
                    w2 = lerp(w2, SAMPLE_TEXTURE2D(_Control1, sampler_Control0, suv), IN.top);
                }
                float gs = dot(w1, 1) + dot(w2, 1);
                half3 ground = 0; half2 gn = 0; half gsm = 0;
                #define G(i, w) if ((w) > 0.004) { float2 uv = (IN.dfXZ - _CliffMapRect.xy) / _GTile##i + _GSurf##i.zw; half4 a = SAMPLE_TEXTURE2D(_G##i, sampler_G0, uv); \
                    ground += a.rgb * _GTint##i.rgb * (w); gsm += a.a * _GSurf##i.y * (w); \
                    gn += UnpackNormalScale(SAMPLE_TEXTURE2D(_GN##i, sampler_G0, uv), _GSurf##i.x).xy * (w); }
                G(0, w1.x) G(1, w1.y) G(2, w1.z) G(3, w1.w) G(4, w2.x) G(5, w2.y) G(6, w2.z) G(7, w2.w)
                half4 wide = SAMPLE_TEXTURE2D(_CliffColorMap, sampler_CliffColorMap, tuv);
                half3 albedo = gs > 1e-3 ? ground / gs : wide.rgb;
                half smoothness = gs > 1e-3 ? gsm / gs : _Smoothness;
                half3 nrm = gs > 1e-3 ? normalize(n + half3(gn.x, 0, gn.y) / gs) : n;   // planar XZ tangent frame
                // the same cliff amount, rock, normal and smoothness blend as the terrain shader (DFTerrainCliffPasses DFCliff)
                float c = max(DFCliffAmount(wp, n), DFCliffForce(tuv, n));
                if (c > 0.001)
                {
                    half3 rock, rockNormal; half snow;
                    DFCliffRock(wp, n, c, wide, rock, rockNormal, snow);
                    albedo = lerp(albedo, rock, c);
                    nrm = normalize(lerp(nrm, normalize(lerp(n, rockNormal, 0.6)), c));
                    smoothness = lerp(smoothness, min(smoothness, lerp(0.2, 0.35, snow)), c);
                }

                SurfaceData s = (SurfaceData)0;
                s.albedo = albedo; s.metallic = 0; s.smoothness = smoothness; s.occlusion = 1; s.alpha = 1;
                InputData d = (InputData)0;
                d.positionWS = IN.positionWS;
                d.positionCS = IN.positionHCS;
                d.normalWS = nrm;
                d.viewDirectionWS = GetWorldSpaceNormalizeViewDir(IN.positionWS);
                d.shadowCoord = TransformWorldToShadowCoord(IN.positionWS);
                d.fogCoord = IN.fogCoord;
                d.bakedGI = SampleSH(nrm);
                d.normalizedScreenSpaceUV = GetNormalizedScreenSpaceUV(IN.positionHCS);
                d.shadowMask = half4(1, 1, 1, 1);
                half4 color = UniversalFragmentPBR(d, s);
                color.rgb = MixFog(color.rgb, IN.fogCoord);
                return color;
            }
            ENDHLSL
        }

        // Reuse URP Lit's shadow / depth / depth-normals passes (position + vertex normal; correct for any opaque mesh;
        // depth-normals so screen-space AO treats the patch like the terrain around it).
        UsePass "Universal Render Pipeline/Lit/ShadowCaster"
        UsePass "Universal Render Pipeline/Lit/DepthOnly"
        UsePass "Universal Render Pipeline/Lit/DepthNormals"
    }
    // ---- HDRP 17 (DFWorld HDRP pilot): same look through HDRP's Lit lighting model (DFWorld/Shaders/HDRP/DFHDCliffPatch.hlsl, object-space tile lookups) ----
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
            #define DF_CLIFF_PATCH
            #define DF_NEED_WEIGHTS
            #define DF_NEED_UV2
            #pragma multi_compile _ DEBUG_DISPLAY
            #pragma multi_compile_fragment _ PROBE_VOLUMES_L1 PROBE_VOLUMES_L2
            #pragma multi_compile_fragment _ RENDERING_LAYERS
            #define SHADERPASS SHADERPASS_GBUFFER
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDCliffPatch.hlsl"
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
            #define DF_CLIFF_PATCH
            #define DF_NEED_WEIGHTS
            #define DF_NEED_UV2
            #define SHADERPASS SHADERPASS_SHADOWS
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDCliffPatch.hlsl"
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
            #define DF_CLIFF_PATCH
            #define DF_NEED_WEIGHTS
            #define DF_NEED_UV2
            #pragma multi_compile _ WRITE_NORMAL_BUFFER
            #pragma multi_compile _ WRITE_DECAL_BUFFER WRITE_RENDERING_LAYER
            #pragma multi_compile _ WRITE_MSAA_DEPTH
            #define SHADERPASS SHADERPASS_DEPTH_ONLY
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDCliffPatch.hlsl"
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
            #define DF_CLIFF_PATCH
            #define DF_NEED_WEIGHTS
            #define DF_NEED_UV2
            #pragma multi_compile _ DEBUG_DISPLAY
            #pragma multi_compile_fragment _ PROBE_VOLUMES_L1 PROBE_VOLUMES_L2
            #pragma multi_compile_fragment SCREEN_SPACE_SHADOWS_OFF SCREEN_SPACE_SHADOWS_ON
            #pragma multi_compile_fragment PUNCTUAL_SHADOW_LOW PUNCTUAL_SHADOW_MEDIUM PUNCTUAL_SHADOW_HIGH
            #pragma multi_compile_fragment DIRECTIONAL_SHADOW_LOW DIRECTIONAL_SHADOW_MEDIUM DIRECTIONAL_SHADOW_HIGH
            #pragma multi_compile_fragment AREA_SHADOW_MEDIUM AREA_SHADOW_HIGH
            #pragma multi_compile USE_FPTL_LIGHTLIST USE_CLUSTERED_LIGHTLIST
            #define SHADERPASS SHADERPASS_FORWARD
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPre.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDCliffPatch.hlsl"
            #include "Assets/DFWorld/Shaders/HDRP/DFHDLitPost.hlsl"
            ENDHLSL
        }
    }
    FallBack "Universal Render Pipeline/Lit"
}
