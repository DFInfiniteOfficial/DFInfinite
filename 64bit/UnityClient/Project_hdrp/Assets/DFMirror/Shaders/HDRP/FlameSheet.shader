// Darkfall flame sheets in HDRP (2026-10-30 HDRP pass 3). The original props (torches, braziers, campfires, burning trees)
// carry their flame as a submesh with a 4x4 texture-animation atlas (particle_fire_16_f16 ..., shader_textureanim_16f: 16
// frames). The world generator showed one static frame on an HDRP/Lit material, which read as a flat orange checkered card.
// This shader plays the atlas (frame blending, ~16 fps, a per-object phase so neighbouring fires are out of step), adds a
// soft flicker, is self-lit in nits (_DFFlameNits, set by MirrorHd per frame: dim at night so the flame keeps its orange
// edges, bright by day so it still reads in sunshine), soft-fades against geometry and fogs like the scene. HDRP only.
Shader "DFMirror/HDRP/FlameSheet"
{
    Properties
    {
        _MainTex ("Atlas", 2D) = "white" {}
        _Tint ("Tint", Color) = (1,1,1,1)
        _Frames ("Frames per side", Float) = 4
        _Fps ("Frames per second", Float) = 16
        _SoftFade ("Soft fade (m)", Float) = 0.12
        _Flicker ("Flicker amount", Float) = 0.12
    }
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent+10" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFFlameSheet"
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
                float4 _MainTex_ST; float4 _Tint; float _Frames, _Fps, _SoftFade, _Flicker;
            CBUFFER_END
            float _DFFlameNits, _DFFlameDebug;
            float _UvMode;   // per draw (MaterialPropertyBlock): 0 = the quad maps one atlas cell (offset per frame), 1 = the quad maps the whole atlas (scale + offset)
            struct Attributes { float3 positionOS : POSITION; float2 uv : TEXCOORD0; };
            struct Varyings { float4 positionCS : SV_POSITION; float2 uv0 : TEXCOORD0; float2 uv1 : TEXCOORD1; float3 blendZ : TEXCOORD2; };
            float2 FrameUv(float2 uv, float frame, float n)
            {
                float col = fmod(frame, n), row = floor(frame / n);
                // Unity's v runs up; the atlas rows run top to bottom
                // no frac() here: the quads' u / v run 0..1 edge to edge (frac(1) = 0 at a vertex collapsed the whole quad onto
                // the atlas' left column - p3k); mode 0 wraps per pixel in the fragment stage instead
                if (_UvMode > 0.5) return (uv + float2(col, n - 1 - row)) / n;
                return uv + float2(col, n - 1 - row) / n;
            }
            Varyings vert(Attributes i)
            {
                Varyings o;
                float3 w = TransformObjectToWorld(i.positionOS);
                o.positionCS = TransformWorldToHClip(w);
                float n = max(1, _Frames), count = n * n;
                // per-object phase from the object's position (absolute world: stable across recentres)
                float3 origin = GetAbsolutePositionWS(TransformObjectToWorld(float3(0, 0, 0)));
                float phase = frac(dot(origin, float3(0.1031, 0.1130, 0.0973)) * 43758.5453) * count;
                float t = _Time.y * _Fps + phase;
                float f0 = fmod(floor(t), count), f1 = fmod(f0 + 1, count);
                o.uv0 = FrameUv(i.uv, f0, n); o.uv1 = FrameUv(i.uv, f1, n);
                float flick = 1 + _Flicker * (sin(_Time.y * 11.3 + phase) * 0.6 + sin(_Time.y * 27.1 + phase * 2.3) * 0.4);
                o.blendZ = float3(frac(t), -TransformWorldToView(w).z, flick);
                return o;
            }
            float4 frag(Varyings i) : SV_Target
            {
                float2 uvA = _UvMode > 0.5 ? i.uv0 : frac(i.uv0), uvB = _UvMode > 0.5 ? i.uv1 : frac(i.uv1);
                float4 a = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, uvA), b = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, uvB);
                float4 col = lerp(a, b, i.blendZ.x) * _Tint;
                // atlases without an alpha channel: the black background adds nothing (additive), the brightness is the alpha
                float lum = dot(col.rgb, float3(0.3, 0.59, 0.11));
                col.a = col.a * saturate(lum * 2.5);   // the atlas: RGB = a near-solid flame colour, alpha = the flame shape
                if (_DFFlameDebug > 5.5) { float a6 = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, float2(0.53, 0.47)).a; return float4(a6, a6, a6, 1); }   // alpha at a fixed texel
                if (_DFFlameDebug > 4.5) { return float4(frac(i.uv0), 0, 1); }   // the frame uv
                if (_DFFlameDebug > 3.5) { return float4(a.rgb, 1); }   // diagnostics: raw frame rgb
                if (_DFFlameDebug > 2.5) { float ra = SAMPLE_TEXTURE2D(_MainTex, sampler_MainTex, i.uv0).a; return float4(ra, ra, ra, 1); }   // raw frame alpha
                if (_DFFlameDebug > 1.5) { return float4(col.a, col.a, col.a, 1); }   // diagnostics: the alpha channel as grey
                if (_DFFlameDebug > 0.5) { col = float4(1, 0.4, 0.05, 1); }
                col.rgb *= _DFFlameNits * i.blendZ.z * GetCurrentExposureMultiplier();
                col.rgb = min(col.rgb, 8.0);   // reflection probes / planar reflections render with another exposure: never a white-out there
                if (_SoftFade > 0 && _DFFlameDebug < 0.5)
                {
                    float scene = LinearEyeDepth(LoadCameraDepth(uint2(i.positionCS.xy)), _ZBufferParams);
                    col.a *= saturate((scene - i.blendZ.y) / _SoftFade);
                }
                clip(col.a - 0.003);
                col.rgb = DFMFog(DFMPosInput(i.positionCS), col.rgb, true);
                return col;
            }
            ENDHLSL
        }
    }
    FallBack Off
}
