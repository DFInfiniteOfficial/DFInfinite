// v1.3 effects: projected blood (the client's projected lights / splatterlight.teq). The original counts, per pixel, whether the
// visible surface lies inside the splat volume mesh (stencil ZFail DECR/INCR; squirt_ball_04.x / _05.x = blobs of radius ~0.5 in
// object units, scaled 2..4 by the Java side) and alpha-blends the flat palette colour there (0.275, 0, 0, 0.5 = dark red, 50 %).
// Here the volume is the object's sphere of radius 0.5 (the default cube mesh, scale = the splat scale): a box drawn with
// front-face culling, the scene depth reconstructed to a world point, that point tested against the sphere.
// ROUND2 fx (2026-10-26, owner: "blood just creates shadow blobs"): the colour arrives through SetVector (raw gamma; SetColor
// linearised it once more, so 0.275 red became ~0.005 = black), the cube was twice the volume size, and the flat translucent
// colour read as a shadow. Now: an irregular splatter (3D noise edge in object space, so it cuts slopes, walls and bodies like the
// volume does), satellite droplets, a darker thick pool, lit by the main light (+ shadow), ambient and the additional (spell /
// torch) lights, a wet specular highlight from the reconstructed surface normal, and fog.
// Needs the URP depth texture (MirrorEffects requests it on the camera).
// AUDIT3 L5-07 (2026-10-27): static-only splats (decal flag bit0) - the client draws them BEFORE the actors, so they never colour a
// body. The scene depth here includes the actors, so MirrorEffects passes the bounds of the actors near such a splat
// (_ActorMin / _ActorMax, world space, min.y raised a few cm above the feet) and those pixels are skipped (the floor under them stays).
Shader "DFMirror/BloodDecal"
{
    Properties
    {
        _Color ("Colour (rgba, gamma - set with SetVector)", Vector) = (0.275, 0, 0, 0.5)
        _Seed ("Pattern seed", Float) = 0
        _Fresh ("Freshness 0..1 (gloss)", Float) = 1
    }
    SubShader
    {
        Tags { "RenderType" = "Transparent" "Queue" = "Transparent-10" "RenderPipeline" = "UniversalPipeline" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFMirrorBlood"
            Tags { "LightMode" = "UniversalForward" }
            Cull Front ZWrite Off ZTest Always
            Blend SrcAlpha OneMinusSrcAlpha
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment frag
            #pragma multi_compile _ _MAIN_LIGHT_SHADOWS _MAIN_LIGHT_SHADOWS_CASCADE _MAIN_LIGHT_SHADOWS_SCREEN
            #pragma multi_compile _ _ADDITIONAL_LIGHTS_VERTEX _ADDITIONAL_LIGHTS
            #pragma multi_compile_fragment _ _SHADOWS_SOFT _SHADOWS_SOFT_LOW _SHADOWS_SOFT_MEDIUM _SHADOWS_SOFT_HIGH
            #pragma multi_compile _ _FORWARD_PLUS
            #pragma multi_compile_fog
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
            #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/Color.hlsl"
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Lighting.hlsl"
            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/DeclareDepthTexture.hlsl"
            CBUFFER_START(UnityPerMaterial)
                float4 _Color;
                float _Seed, _Fresh;
            CBUFFER_END
            // per renderer (property block), outside the per-material buffer: static-only splats skip actor pixels
            float _ActorCount;
            float4 _ActorMin[4], _ActorMax[4];
            struct Attributes { float3 positionOS : POSITION; };
            struct Varyings { float4 positionCS : SV_POSITION; float4 screen : TEXCOORD0; };
            Varyings vert(Attributes i)
            {
                Varyings o;
                o.positionCS = TransformObjectToHClip(i.positionOS);
                o.screen = ComputeScreenPos(o.positionCS);
                return o;
            }
            float Hash13(float3 p) { p = frac(p * 0.1031); p += dot(p, p.zyx + 31.32); return frac((p.x + p.y) * p.z); }
            float3 Hash33(float3 p) { p = frac(p * float3(0.1031, 0.1030, 0.0973)); p += dot(p, p.yxz + 33.33); return frac((p.xxy + p.yxx) * p.zyx); }
            float Noise(float3 x)
            {
                float3 i = floor(x), f = frac(x); f = f * f * (3 - 2 * f);
                return lerp(lerp(lerp(Hash13(i), Hash13(i + float3(1, 0, 0)), f.x), lerp(Hash13(i + float3(0, 1, 0)), Hash13(i + float3(1, 1, 0)), f.x), f.y),
                            lerp(lerp(Hash13(i + float3(0, 0, 1)), Hash13(i + float3(1, 0, 1)), f.x), lerp(Hash13(i + float3(0, 1, 1)), Hash13(i + float3(1, 1, 1)), f.x), f.y), f.z);
            }
            float Fbm(float3 x) { return 0.5 * Noise(x) + 0.3 * Noise(x * 2.13 + 7.31) + 0.2 * Noise(x * 4.71 + 1.77); }
            // one droplet per cell (own cell only: centre kept 0.3..0.7, radius <= 0.28, so a drop never crosses its cell)
            float Drop(float3 q, float freq, float density)
            {
                float3 c = floor(q * freq), h = Hash33(c + _Seed * 1.37);
                float d = length(q * freq - (c + 0.3 + 0.4 * h));
                float rad = lerp(0.1, 0.28, frac(h.x * 7.13 + h.z));
                return frac(h.y * 13.7 + h.z * 3.1) < density ? (rad - d) : -1;
            }
            half4 frag(Varyings i) : SV_Target
            {
                float2 uv = i.screen.xy / i.screen.w;
                float depth = SampleSceneDepth(uv);
                #if !UNITY_REVERSED_Z
                depth = lerp(UNITY_NEAR_CLIP_VALUE, 1, depth);
                #endif
                float3 world = ComputeWorldSpacePosition(uv, depth, UNITY_MATRIX_I_VP);
                for (int k = 0; k < 4; k++)
                    if (k < (int)_ActorCount && all(world >= _ActorMin[k].xyz) && all(world <= _ActorMax[k].xyz)) clip(-1);
                float3 q = TransformWorldToObject(world) * 2;   // cube +-0.5 -> the volume sphere = |q| <= 1
                float r = length(q);
                clip(1.02 - r);
                float3 s = q + _Seed * float3(3.17, 5.71, 1.93);
                // surface normal from the reconstructed positions (facing the camera)
                float3 n = normalize(cross(ddy(world), ddx(world)));
                float3 v = normalize(GetCameraPositionWS() - world);
                if (dot(n, v) < 0) n = -n;
                // liquid pools on floors; walls, bodies and grass blades (steep normals) keep only the splat core, broken up, and drops
                float up = saturate((n.y - 0.15) / 0.4);
                // main splat: irregular, lobed edge (radius 0.35 .. 0.95 of the volume), sharp like a liquid edge
                float edge = 0.56 + 0.62 * (Fbm(s * 1.9) - 0.5) + 0.08 * (Noise(s * 7.3) - 0.5);
                // breakup inside the splat (gaps where the spray did not land), stronger towards the rim
                float holes = saturate((0.42 - Fbm(s * 3.7 + 17.0)) * 4) * (0.12 + 0.3 * saturate(r / max(edge, 0.05)));
                float body = edge - r - holes;
                body = lerp(body - 0.2 - 0.25 * saturate((0.5 - Fbm(s * 5.3 + 3.0)) * 3), body, up);
                // satellite droplets around the rim (everywhere on steep surfaces), finer specks further out
                float drops = max(Drop(q, 5.5, (r > edge * 0.85 || up < 0.5) ? 0.55 : 0) * 0.18, Drop(q + 11.3, 11, (r > edge * 0.9 || up < 0.5) ? 0.4 : 0) * 0.09);
                float field = max(body, drops);
                float aa = max(fwidth(field), 1e-4) * 1.2;
                float cover = saturate(field / aa + 0.5) * saturate((1 - r) * 12);
                clip(cover - 0.002);
                float th = saturate(body / 0.3);   // 0 at the edge / in drops .. 1 in the thick middle of the pool

                // colour: the client's palette colour (gamma) as the blood albedo, brighter thin film, darker thick pool
                float3 c = saturate(_Color.rgb * 1.35 + float3(0.03, 0.006, 0.006));
                c *= lerp(1.0, 0.55, th) * lerp(0.9, 1.1, Noise(s * 13.1));
                float3 albedo = SRGBToLinear(c);
                float4 sc = TransformWorldToShadowCoord(world);
                Light ml = GetMainLight(sc);
                float sh = ml.shadowAttenuation * ml.distanceAttenuation;
                float3 lit = ml.color * saturate(dot(n, ml.direction)) * sh + SampleSH(n);
                float3 h = normalize(ml.direction + v);
                // wet highlight only on smooth pools (thick, floor-facing): on grass / bodies the depth normals are noise -> orange specks
                float gloss = th * th * up * 0.6 * _Fresh;
                float3 spec = ml.color * sh * pow(saturate(dot(n, h)), 120) * gloss;
                #if defined(_ADDITIONAL_LIGHTS)
                InputData inputData = (InputData)0; inputData.positionWS = world; inputData.normalizedScreenSpaceUV = uv;
                uint lightCount = GetAdditionalLightsCount();
                LIGHT_LOOP_BEGIN(lightCount)
                    Light al = GetAdditionalLight(lightIndex, world);
                    float3 alc = al.color * al.distanceAttenuation;
                    lit += alc * saturate(dot(n, al.direction));
                    spec += alc * pow(saturate(dot(n, normalize(al.direction + v))), 120) * gloss;
                LIGHT_LOOP_END
                #endif
                float3 rgb = albedo * lit + spec;
                // nearly opaque like real blood (the classic 50 % over the scene read as a shadow); the palette alpha still scales it
                float a = cover * lerp(saturate(_Color.a * 1.75), 0.97, th);
                rgb = MixFog(rgb, ComputeFogFactor(TransformWorldToHClip(world).z));
                return half4(rgb, a);
            }
            ENDHLSL
        }
    }
    // ---- HDRP 17 (2026-10-28 HDRP player port): depth-reconstructed splat lit by the HDRP sun (+ shadow) and sky ambient, HDRP fog; no point lights
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent-10" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFMirrorBloodHD"
            Tags { "LightMode" = "ForwardOnly" }
            Cull Front ZWrite Off ZTest Always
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
            CBUFFER_START(UnityPerMaterial)
                float4 _Color;
                float _Seed, _Fresh;
            CBUFFER_END
            float _ActorCount;
            float4 _ActorMin[4], _ActorMax[4];
            struct Attributes { float3 positionOS : POSITION; };
            struct Varyings { float4 positionCS : SV_POSITION; };
            Varyings vert(Attributes i) { Varyings o; o.positionCS = TransformObjectToHClip(i.positionOS); return o; }
            float Hash13(float3 p) { p = frac(p * 0.1031); p += dot(p, p.zyx + 31.32); return frac((p.x + p.y) * p.z); }
            float3 Hash33(float3 p) { p = frac(p * float3(0.1031, 0.1030, 0.0973)); p += dot(p, p.yxz + 33.33); return frac((p.xxy + p.yxx) * p.zyx); }
            float Noise(float3 x)
            {
                float3 i = floor(x), f = frac(x); f = f * f * (3 - 2 * f);
                return lerp(lerp(lerp(Hash13(i), Hash13(i + float3(1, 0, 0)), f.x), lerp(Hash13(i + float3(0, 1, 0)), Hash13(i + float3(1, 1, 0)), f.x), f.y),
                            lerp(lerp(Hash13(i + float3(0, 0, 1)), Hash13(i + float3(1, 0, 1)), f.x), lerp(Hash13(i + float3(0, 1, 1)), Hash13(i + float3(1, 1, 1)), f.x), f.y), f.z);
            }
            float Fbm(float3 x) { return 0.5 * Noise(x) + 0.3 * Noise(x * 2.13 + 7.31) + 0.2 * Noise(x * 4.71 + 1.77); }
            float Drop(float3 q, float freq, float density)
            {
                float3 c = floor(q * freq), h = Hash33(c + _Seed * 1.37);
                float d = length(q * freq - (c + 0.3 + 0.4 * h));
                float rad = lerp(0.1, 0.28, frac(h.x * 7.13 + h.z));
                return frac(h.y * 13.7 + h.z * 3.1) < density ? (rad - d) : -1;
            }
            float4 frag(Varyings i) : SV_Target
            {
                float depth = LoadCameraDepth(uint2(i.positionCS.xy));
                PositionInputs pi = GetPositionInput(i.positionCS.xy, _ScreenSize.zw, depth, UNITY_MATRIX_I_VP, UNITY_MATRIX_V);
                float3 world = pi.positionWS;                       // camera-relative
                float3 absW = GetAbsolutePositionWS(world);
                for (int k = 0; k < 4; k++)
                    if (k < (int)_ActorCount && all(absW >= _ActorMin[k].xyz) && all(absW <= _ActorMax[k].xyz)) clip(-1);
                float3 q = TransformWorldToObject(world) * 2;
                float r = length(q);
                clip(1.02 - r);
                float3 s = q + _Seed * float3(3.17, 5.71, 1.93);
                float3 n = normalize(cross(ddy(world), ddx(world)));
                float3 v = normalize(-world);
                if (dot(n, v) < 0) n = -n;
                float up = saturate((n.y - 0.15) / 0.4);
                float edge = 0.56 + 0.62 * (Fbm(s * 1.9) - 0.5) + 0.08 * (Noise(s * 7.3) - 0.5);
                float holes = saturate((0.42 - Fbm(s * 3.7 + 17.0)) * 4) * (0.12 + 0.3 * saturate(r / max(edge, 0.05)));
                float body = edge - r - holes;
                body = lerp(body - 0.2 - 0.25 * saturate((0.5 - Fbm(s * 5.3 + 3.0)) * 3), body, up);
                float drops = max(Drop(q, 5.5, (r > edge * 0.85 || up < 0.5) ? 0.55 : 0) * 0.18, Drop(q + 11.3, 11, (r > edge * 0.9 || up < 0.5) ? 0.4 : 0) * 0.09);
                float field = max(body, drops);
                float aa = max(fwidth(field), 1e-4) * 1.2;
                float cover = saturate(field / aa + 0.5) * saturate((1 - r) * 12);
                clip(cover - 0.002);
                float th = saturate(body / 0.3);
                float3 c = saturate(_Color.rgb * 1.35 + float3(0.03, 0.006, 0.006));
                c *= lerp(1.0, 0.55, th) * lerp(0.9, 1.1, Noise(s * 13.1));
                float3 albedo = SRGBToLinear(c);
                float3 L, sunCol;
                float sh = DFMSun(pi, n, L, sunCol);
                sunCol *= INV_PI;                                   // URP light units (lambert without 1/pi)
                float3 lit = sunCol * saturate(dot(n, L)) * sh + DFMAmbient(n);
                float3 h = normalize(L + v);
                float gloss = th * th * up * 0.6 * _Fresh;
                float3 spec = sunCol * sh * pow(saturate(dot(n, h)), 120) * gloss;
                float3 rgb = albedo * lit + spec;
                float a = cover * lerp(saturate(_Color.a * 1.75), 0.97, th);
                rgb = DFMFog(pi, rgb, false);
                return float4(rgb, a);
            }
            ENDHLSL
        }
    }
}
