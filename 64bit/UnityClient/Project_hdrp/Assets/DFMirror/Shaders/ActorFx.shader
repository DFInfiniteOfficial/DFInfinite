// Character / gear / building materials whose Darkfall shader is not a plain lit or alpha-tested one (Wave D, 2026-10-26).
// Chosen by MirrorPartLibrary.ApplyStyle from the shader table family (convert_actors.py --shader-table, field 10):
//   _Mode 0  translucent lit   animationelemental.teq / standardanimationtransparent / ShaderTransparent / crystal ...:
//            colour = tex * (ambient + sun) (+ ELEMENTAL_MINIMUM_LIGHT_ADDITION 0.3 for elementals = _MinLight), alpha = tex.a,
//            SrcAlpha/InvSrcAlpha with z-write (as the .teq), uv scroll (elementals v += 0.4/s)
//   _Mode 1  ghost             animationghost.teq: unlit texture rgb, alpha = tex.a * |sin((t + frac(x+y+z) * 1.5) * 0.3)|
//   _Mode 2  lightning weapon  WeaponLightning.teq: tex * environment * 2, alpha = tex.a, v scrolled by -1/s
//   _Mode 3  metal rotate      metalrotate.teq (opaque): mesh spun about its own Y (_RotY rad/s),
//            lerp(tex, tex * env * 4 + blink * a, a) lit
// _BaseColor.rgb / .a = per-part tint / fade (protocol v1.5 per-part colour, set by MaterialPropertyBlock or a clone).
// Environment = the URP reflection probe / sky cubemap. No shadow caster (translucent / spell meshes).
Shader "DFMirror/ActorFx"
{
    Properties
    {
        _BlendMode ("HDRP blend mode (0 alpha)", Float) = 0
        _BaseMap ("Texture", 2D) = "white" {}
        _BaseColor ("Colour (rgb tint, a fade)", Color) = (1,1,1,1)
        _Mode ("Mode (0 translucent lit, 1 ghost, 2 lightning, 3 metal rotate)", Float) = 0
        _Scroll ("UV scroll (u, v per second, Darkfall convention)", Vector) = (0,0,0,0)
        _RotY ("Rotation about object Y (rad/s)", Float) = 0
        _MinLight ("Minimum light addition", Float) = 0
        _EnvStrength ("Environment strength", Float) = 2
        [Enum(UnityEngine.Rendering.BlendMode)] _SrcBlend ("Src blend", Float) = 5
        [Enum(UnityEngine.Rendering.BlendMode)] _DstBlend ("Dst blend", Float) = 10
        [Enum(Off, 0, On, 1)] _ZWrite ("Z write", Float) = 1
        [Enum(UnityEngine.Rendering.CullMode)] _Cull ("Cull", Float) = 2
    }
    SubShader
    {
        Tags { "RenderType" = "Transparent" "Queue" = "Transparent" "RenderPipeline" = "UniversalPipeline" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFMirrorActorFx"
            Tags { "LightMode" = "UniversalForward" }
            Cull [_Cull] ZWrite [_ZWrite] ZTest LEqual
            Blend [_SrcBlend] [_DstBlend]
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment frag
            #pragma multi_compile_fog
            #pragma multi_compile_instancing
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Lighting.hlsl"
            TEXTURE2D(_BaseMap); SAMPLER(sampler_BaseMap);
            CBUFFER_START(UnityPerMaterial)
                float4 _BaseMap_ST, _BaseColor, _Scroll;
                float _Mode, _RotY, _MinLight, _EnvStrength, _SrcBlend, _DstBlend, _ZWrite, _Cull;
            CBUFFER_END
            struct Attributes { float3 positionOS : POSITION; float3 normalOS : NORMAL; float2 uv : TEXCOORD0; UNITY_VERTEX_INPUT_INSTANCE_ID };
            struct Varyings
            {
                float4 positionCS : SV_POSITION; float2 uv : TEXCOORD0; float3 normalWS : TEXCOORD1; float3 positionWS : TEXCOORD2;
                float fog : TEXCOORD3; float pulse : TEXCOORD4;
            };
            Varyings vert(Attributes i)
            {
                UNITY_SETUP_INSTANCE_ID(i);
                Varyings o;
                float3 p = i.positionOS, n = i.normalOS;
                if (_RotY != 0)
                {
                    float s, c; sincos(_Time.y * _RotY, s, c);
                    p = float3(p.x * c + p.z * s, p.y, p.z * c - p.x * s);
                    n = float3(n.x * c + n.z * s, n.y, n.z * c - n.x * s);
                }
                o.positionWS = TransformObjectToWorld(p);
                o.positionCS = TransformWorldToHClip(o.positionWS);
                o.normalWS = TransformObjectToWorldNormal(n);
                // Unity uv v is flipped (v' = 1 - v): a +v scroll in Darkfall is -v here
                o.uv = i.uv + float2(frac(_Time.y * _Scroll.x), -frac(_Time.y * _Scroll.y));
                o.fog = ComputeFogFactor(o.positionCS.z);
                float g = frac(i.positionOS.x + i.positionOS.y + i.positionOS.z) * 1.5;
                o.pulse = _Mode > 2.5 ? abs(sin(_Time.y + i.positionOS.x + i.positionOS.y + i.positionOS.z) * 0.45) : abs(sin((_Time.y + g) * 0.3));
                return o;
            }
            half4 frag(Varyings i, half facing : VFACE) : SV_Target
            {
                half4 t = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, i.uv);
                float3 nrm = normalize(i.normalWS) * (facing >= 0 ? 1 : -1);
                Light sun = GetMainLight();
                half3 lit = SampleSH(nrm) + sun.color * saturate(dot(nrm, sun.direction));
                float3 v = GetWorldSpaceNormalizeViewDir(i.positionWS);
                half3 env = GlossyEnvironmentReflection(reflect(-v, nrm), 0.15h, 1.0h);
                half4 col;
                if (_Mode < 0.5)      col = half4(t.rgb * lit + _MinLight * t.rgb, t.a);
                else if (_Mode < 1.5) col = half4(t.rgb, t.a * i.pulse);
                else if (_Mode < 2.5) col = half4(t.rgb * env * _EnvStrength, t.a);
                else
                {
                    half3 m = t.rgb * env * 4 + i.pulse * t.a;
                    col = half4(lerp(t.rgb, m, t.a) * lit, 1);
                }
                col *= _BaseColor;
                col.a = saturate(col.a);
                clip(col.a - 0.003);
                col.rgb = MixFog(col.rgb, i.fog);
                return col;
            }
            ENDHLSL
        }
    }
    // ---- HDRP 17 (2026-10-28 HDRP player port): HDRP Lit lighting (DFMHDLitPass.hlsl DFM_ACTORFX): opaque metal rotate deferred, the translucent families forward
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent" "IgnoreProjector" = "True" }
        Pass
        {
            // metal rotate (_Mode 3) is opaque: deferred like HDRP Lit
            Name "GBuffer"
            Tags { "LightMode" = "GBuffer" }
            Cull [_Cull]
            ZTest LEqual
            Stencil { WriteMask 14 Ref 10 Comp Always Pass Replace }
            HLSLPROGRAM
        #pragma target 4.5
        #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
        #define DFM_ACTORFX
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #define SHADERPASS SHADERPASS_GBUFFER
            #include "Assets/DFMirror/Shaders/HDRP/DFMHDLitPass.hlsl"
            ENDHLSL
        }
        Pass
        {
            Name "DepthOnly"
            Tags { "LightMode" = "DepthOnly" }
            Cull [_Cull]
            ZWrite On
            Stencil { WriteMask 8 Ref 8 Comp Always Pass Replace }
            HLSLPROGRAM
        #pragma target 4.5
        #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
        #define DFM_ACTORFX
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #pragma multi_compile _ WRITE_NORMAL_BUFFER
            #define SHADERPASS SHADERPASS_DEPTH_ONLY
            #include "Assets/DFMirror/Shaders/HDRP/DFMHDLitPass.hlsl"
            ENDHLSL
        }
        Pass
        {
            // translucent lit / ghost / lightning weapon (transparent queue): HDRP forward lighting, premultiplied blend
            Name "Forward"
            Tags { "LightMode" = "Forward" }
            Stencil { WriteMask 6 Ref 0 Comp Always Pass Replace }
            Blend One OneMinusSrcAlpha, One OneMinusSrcAlpha
            ZWrite [_ZWrite]
            ZTest LEqual
            Cull [_Cull]
            HLSLPROGRAM
        #pragma target 4.5
        #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
        #define DFM_ACTORFX
            #pragma vertex Vert
            #pragma fragment Frag
            #pragma multi_compile_instancing
            #define _SURFACE_TYPE_TRANSPARENT
            #define SCREEN_SPACE_SHADOWS_OFF
            #define PUNCTUAL_SHADOW_MEDIUM
            #define DIRECTIONAL_SHADOW_MEDIUM
            #define AREA_SHADOW_MEDIUM
            #define USE_CLUSTERED_LIGHTLIST
            #define SHADERPASS SHADERPASS_FORWARD
            #include "Assets/DFMirror/Shaders/HDRP/DFMHDLitPass.hlsl"
            ENDHLSL
        }
    }
}
