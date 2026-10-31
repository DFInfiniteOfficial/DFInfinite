// Spell / special-effect MESHES (v1.1 parts whose Darkfall shader is an sfx_* / spell / transparent effect, 2026-10-26).
// The originals (xml-files/shaders/sfx_meshexplotion.teq, sfx_spell.teq, sfx_firemagic*.teq, sfx_meshtexturescroll.teq, ...)
// are unlit: colour = texture * material diffuse, alpha = texture alpha * a VERTEX COLOUR channel (Input.Diff.g for most,
// 1 - Input.Diff.r for sfx_spell), SrcAlpha/InvSrcAlpha, z-test on, no z-write, cull none, uv scrolled with
// frac(TOTAL_TIME * speed), some rotate about the object Y axis (SFVectorRotateY(pos, TOTAL_TIME * speed)).
// _AlphaSrc: 0 = texture alpha only, 1 = * vertex green, 2 = * (1 - vertex red). _Scroll.xy = uv/s. _RotY = rad/s.
// _SrcBlend/_DstBlend: alpha (5,10) or additive (5,1) for textures without an alpha channel (black-background glow).
// Never casts / receives shadows (no ShadowCaster pass).
// Runtime material laws (2026-10-26 ROUND2 fx): the .teq reads REPGlobalMaterialAmbient (= v1.5 part extras objectAmbient, set by
// the Java effect components: UV Scroller, TimedMeshExplosion, MeshSpell) and OBJECT_CREATION_TIME (= _Born, the time Unity first
// saw the part). _AmbMode (shader table column 13): 1 sfx_spell (uv * (1 + vcol.g * sin t) + frac(t * amb.xy)), 2
// sfx_meshexplotion_control (uv.y + lerp(amb.z, amb.w, saturate((age - amb.x) / amb.y))), 3 / 4 sfx_timed(_reverse)_explosion
// (amb.x = life: rise / fall scale + alpha, uv scroll amb.yz; _BBoxY = the mesh's object-space y range for getYMin), 5 (round 2,
// set per renderer by MirrorPartSet from the native shaderUse ambient role 2) uv scroll speeds amb.xy replace _Scroll.
Shader "DFMirror/MeshSfx"
{
    Properties
    {
        _BaseMap ("Texture", 2D) = "white" {}
        _BaseColor ("Colour", Color) = (1,1,1,1)
        _Scroll ("UV scroll (u, v per second)", Vector) = (0,0,0,0)
        _RotY ("Rotation about object Y (rad/s)", Float) = 0
        _AlphaSrc ("Alpha source (0 tex, 1 *vcol.g, 2 *(1-vcol.r))", Float) = 0
        _HasVColor ("Mesh has vertex colours", Float) = 0
        _Intensity ("Intensity", Float) = 1
        [Enum(UnityEngine.Rendering.BlendMode)] _SrcBlend ("Src blend", Float) = 5
        [Enum(UnityEngine.Rendering.BlendMode)] _DstBlend ("Dst blend", Float) = 10
        _FogToBlack ("Fog towards black (additive)", Float) = 0
        _Atlas ("Texture-animation atlas frames per side (0 = none; 16f = 4, 64f = 8; 30 fps)", Float) = 0
        _AmbMode ("Ambient law (0 none, 1 spell, 2 control, 3 timed, 4 timed reverse, 5 runtime scroll)", Float) = 0
        _Amb ("Object ambient (runtime material values)", Vector) = (0,0,0,0)
        _Born ("Object creation time (_Time.y)", Float) = 0
        _BBoxY ("Mesh object-space y min / max", Vector) = (0,1,0,0)
    }
    SubShader
    {
        Tags { "RenderType" = "Transparent" "Queue" = "Transparent" "RenderPipeline" = "UniversalPipeline" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFMirrorMeshSfx"
            Tags { "LightMode" = "UniversalForward" }
            Cull Off ZWrite Off ZTest LEqual
            Blend [_SrcBlend] [_DstBlend]
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment frag
            #pragma multi_compile_fog
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
            TEXTURE2D(_BaseMap); SAMPLER(sampler_BaseMap);
            CBUFFER_START(UnityPerMaterial)
                float4 _BaseMap_ST, _BaseColor, _Scroll;
                float4 _Amb, _BBoxY;
                float _RotY, _AlphaSrc, _HasVColor, _Intensity, _SrcBlend, _DstBlend, _FogToBlack, _Atlas, _AmbMode, _Born;
            CBUFFER_END
            struct Attributes { float3 positionOS : POSITION; float2 uv : TEXCOORD0; half4 color : COLOR; };
            struct Varyings { float4 positionCS : SV_POSITION; float2 uv : TEXCOORD0; half4 color : COLOR; float fog : TEXCOORD1; half fade : TEXCOORD2; };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float3 p = i.positionOS;
                if (_RotY != 0) { float s, c; sincos(_Time.y * _RotY, s, c); p = float3(p.x * c + p.z * s, p.y, p.z * c - p.x * s); }
                // Unity uv v is flipped (v' = 1 - v), so a +v offset / scroll in Darkfall is -v here
                float2 duv = float2(frac(_Time.y * _Scroll.x), -frac(_Time.y * _Scroll.y)), uv = i.uv;
                o.fade = 1;
                float age = _Time.y - _Born;
                if (_AmbMode > 0.5 && _AmbMode < 1.5)
                {   // sfx_spell: Scale = 1 + vcol.g * SIN_TIME around the D3D origin (v' = 1 - v)
                    float k = 1 + (_HasVColor > 0 ? i.color.g : 0) * sin(_Time.y);
                    uv = float2(uv.x * k, 1 - (1 - uv.y) * k);
                    duv += float2(frac(_Time.y * _Amb.x), -frac(_Time.y * _Amb.y));
                }
                else if (_AmbMode > 1.5 && _AmbMode < 2.5)
                {   // control: duration 0 = the end value (the original's saturate(+inf))
                    float d = _Amb.y > 1e-5 ? saturate((age - _Amb.x) / _Amb.y) : 1;
                    duv.y -= lerp(_Amb.z, _Amb.w, d);
                }
                else if (_AmbMode > 4.5)
                {   // round 2 law 5: ambient role uvScroll on a line / scroll mesh: the runtime speeds replace the static scroll
                    duv = float2(frac(_Time.y * _Amb.x), -frac(_Time.y * _Amb.y));
                }
                else if (_AmbMode > 2.5)
                {   // timed explosion (reverse: both multipliers inverted)
                    float t = _Amb.x > 1e-5 ? saturate(age / _Amb.x) : 1;
                    float rise = pow(1 - t, 10), fall = t * t;
                    if (_AmbMode > 3.5) { rise = 1 - rise; fall = 1 - fall; }
                    p *= saturate(1 - rise + 0.5);
                    float ymin = (i.positionOS.y - _BBoxY.x) / max(_BBoxY.y - _BBoxY.x, 1e-4);
                    p.y *= (1 - fall) * ymin;
                    o.fade = (1 - fall) * (1 - fall);
                    duv += float2(frac(_Time.y * _Amb.y), -frac(_Time.y * _Amb.z));
                }
                o.positionCS = TransformObjectToHClip(p);
                o.uv = uv + duv;
                if (_Atlas > 0.5)
                {
                    // SFGetTextureAnimation: frame = floor(N*N * frac(t / (N*N/30))), (X, Y) row-major from the top-left;
                    // Unity v' = 1 - v, so row Y sits at N-1-Y from the bottom
                    float n = _Atlas, f = floor(n * n * frac(_Time.y * 30 / (n * n)));
                    float fy = floor(f / n), fx = f - fy * n;
                    o.uv = float2((fx + o.uv.x) / n, (n - 1 - fy + o.uv.y) / n);
                }
                o.color = _HasVColor > 0 ? i.color : half4(1, 1, 1, 1);
                o.fog = ComputeFogFactor(o.positionCS.z);
                return o;
            }
            half4 frag(Varyings i) : SV_Target
            {
                half4 t = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, i.uv);
                half a = t.a * (_AmbMode > 2.5 && _AmbMode < 4.5 ? i.fade : _BaseColor.a);   // timed explosion: Diff.w = vcol.g * (1 - fall)^2 (no material alpha)
                if (_AlphaSrc > 1.5) a *= 1 - i.color.r; else if (_AlphaSrc > 0.5) a *= i.color.g;
                half4 col = half4(t.rgb * _BaseColor.rgb * _Intensity, saturate(a));
                clip(col.a - 0.003);
                col.rgb = _FogToBlack > 0 ? MixFogColor(col.rgb, half3(0, 0, 0), i.fog) : MixFog(col.rgb, i.fog);
                return col;
            }
            ENDHLSL
        }
    }
    // ---- HDRP 17 (2026-10-28 HDRP player port): unlit forward-only spell / sfx meshes, HDRP fog
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFMirrorMeshSfxHD"
            Tags { "LightMode" = "ForwardOnly" }
            Cull Off ZWrite Off ZTest LEqual
            Blend [_SrcBlend] [_DstBlend]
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
            TEXTURE2D(_BaseMap); SAMPLER(sampler_BaseMap);
            CBUFFER_START(UnityPerMaterial)
                float4 _BaseMap_ST, _BaseColor, _Scroll;
                float4 _Amb, _BBoxY;
                float _RotY, _AlphaSrc, _HasVColor, _Intensity, _SrcBlend, _DstBlend, _FogToBlack, _Atlas, _AmbMode, _Born;
            CBUFFER_END
            struct Attributes { float3 positionOS : POSITION; float2 uv : TEXCOORD0; float4 color : COLOR; };
            struct Varyings { float4 positionCS : SV_POSITION; float2 uv : TEXCOORD0; float4 color : COLOR; float fade : TEXCOORD2; };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float3 p = i.positionOS;
                if (_RotY != 0) { float s, c; sincos(_Time.y * _RotY, s, c); p = float3(p.x * c + p.z * s, p.y, p.z * c - p.x * s); }
                float2 duv = float2(frac(_Time.y * _Scroll.x), -frac(_Time.y * _Scroll.y)), uv = i.uv;
                o.fade = 1;
                float age = _Time.y - _Born;
                if (_AmbMode > 0.5 && _AmbMode < 1.5)
                {
                    float k = 1 + (_HasVColor > 0 ? i.color.g : 0) * sin(_Time.y);
                    uv = float2(uv.x * k, 1 - (1 - uv.y) * k);
                    duv += float2(frac(_Time.y * _Amb.x), -frac(_Time.y * _Amb.y));
                }
                else if (_AmbMode > 1.5 && _AmbMode < 2.5)
                {
                    float d = _Amb.y > 1e-5 ? saturate((age - _Amb.x) / _Amb.y) : 1;
                    duv.y -= lerp(_Amb.z, _Amb.w, d);
                }
                else if (_AmbMode > 4.5)
                {
                    duv = float2(frac(_Time.y * _Amb.x), -frac(_Time.y * _Amb.y));
                }
                else if (_AmbMode > 2.5)
                {
                    float t = _Amb.x > 1e-5 ? saturate(age / _Amb.x) : 1;
                    float rise = pow(1 - t, 10), fall = t * t;
                    if (_AmbMode > 3.5) { rise = 1 - rise; fall = 1 - fall; }
                    p *= saturate(1 - rise + 0.5);
                    float ymin = (i.positionOS.y - _BBoxY.x) / max(_BBoxY.y - _BBoxY.x, 1e-4);
                    p.y *= (1 - fall) * ymin;
                    o.fade = (1 - fall) * (1 - fall);
                    duv += float2(frac(_Time.y * _Amb.y), -frac(_Time.y * _Amb.z));
                }
                o.positionCS = TransformObjectToHClip(p);
                o.uv = uv + duv;
                if (_Atlas > 0.5)
                {
                    float n = _Atlas, f = floor(n * n * frac(_Time.y * 30 / (n * n)));
                    float fy = floor(f / n), fx = f - fy * n;
                    o.uv = float2((fx + o.uv.x) / n, (n - 1 - fy + o.uv.y) / n);
                }
                o.color = _HasVColor > 0 ? i.color : float4(1, 1, 1, 1);
                return o;
            }
            float4 frag(Varyings i) : SV_Target
            {
                float4 t = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, i.uv);
                float a = t.a * (_AmbMode > 2.5 && _AmbMode < 4.5 ? i.fade : _BaseColor.a);
                if (_AlphaSrc > 1.5) a *= 1 - i.color.r; else if (_AlphaSrc > 0.5) a *= i.color.g;
                float4 col = float4(t.rgb * _BaseColor.rgb * _Intensity, saturate(a));
                clip(col.a - 0.003);
                col.rgb = DFMFog(DFMPosInput(i.positionCS), col.rgb, _FogToBlack > 0);
                return col;
            }
            ENDHLSL
        }
    }
}
