// HDRP pass 6 (2026-10-30): weather on the terrain surface itself, out to the view distance (MirrorHdGroundFx).
// HDRP pass 8: drawn once per visible terrain tile as a SCREEN-SPACE rectangle (the tile box's projection, the whole screen
// when the camera is in or next to the box), built in the vertex shader at a fixed clip depth - no world geometry, so no
// near / far plane can clip it. (Pass 6 drew the back faces of the ~1 km tile box: every face part farther than the game's
// 380 m far plane was clipped, which cut a camera-following, box-shaped hole in the layer - see DFMirrorGroundFxTest.)
// Every pixel reads the scene depth, rebuilds its world position and keeps only pixels that lie ON this tile's terrain
// (height from the tile's own heightmap texture, tolerance grows with distance for the terrain LOD), so it follows every slope
// and never touches walls, trees or characters above the ground. On those pixels:
//  - blowing snow: wind-aligned streaks of blown snow (tileable noise in a frame turned to the wind, scrolled downwind), with
//    slow gust bands; only on the tile's snow layers (alphamaps); far away the noise's mips average the streaks into a soft
//    moving sheen, so there is no distance where it stops. Lit by the scene: HDRP ambient probe + the one sun / moon with its
//    shadows (DFMSun), fogged like the scene.
//  - wet ground: darker ground and a sky reflection with fresnel, stronger in flat puddle patches; never on snow layers.
// Output is premultiplied: rgb = snow (lit, fogged) + reflection, alpha = what is kept of the ground below (Blend One SrcAlpha).
Shader "DFMirror/HDRP/GroundFx"
{
    Properties
    {
        _Noise ("Noise (R wisps, G streaks, B patches, A gusts)", 2D) = "gray" {}
        [Enum(UnityEngine.Rendering.CullMode)] _DFGfxCull ("Cull (Off; Front only for the test's pass-6 box)", Float) = 0
    }
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent-340" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFGroundFx"
            Tags { "LightMode" = "ForwardOnly" }
            Cull [_DFGfxCull] ZWrite Off ZTest Always
            Blend One SrcAlpha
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

            TEXTURE2D(_Noise); SAMPLER(sampler_Noise);
            TEXTURE2D(_HeightTex); float4 _HeightTex_TexelSize;
            TEXTURE2D(_Ctrl0); TEXTURE2D(_Ctrl1);
            CBUFFER_START(UnityPerMaterial)
                float4 _Noise_ST;
                float _DFGfxCull;
            CBUFFER_END
            // per tile (MaterialPropertyBlock)
            float4 _TileBoxMin, _TileBoxMax;   // xyz = the tile's box (absolute Unity world), clamped to the camera's view range
            float4 _TileOrigin;   // xyz = terrain position (Unity, absolute), w = height scale (size.y / kMaxHeight)
            float4 _TileSize;     // xyz = terrain size, w = sea level (Unity y)
            float4 _SnowW0, _SnowW1;   // which alphamap channels are snow (0..1 each)
            float4 _TileFx;       // x = drift strength, y = wetness, z = 1 if the tile has a second control map, w = snow share fallback
            // global (MirrorHdGroundFx)
            float4 _DFGfxWindA;   // xy = axis of direction layer A, z = its downwind offset (m, wrapped), w = layer B weight
            float4 _DFGfxWindB;   // xy = axis of direction layer B, z = its offset, w = gust 0..1
            float4 _DFGfxShift;   // xyz = Unity origin offset (Darkfall = Unity + offset) - keeps the noise on the world, not on the origin
            float4 _DFGfxDebug;   // DFMirrorGroundFxTest only (0 live): x = 1 mask output, y = vertex mode (0 screen rect, 1 pass-6 box, 2 pass-6 box pulled in)

            struct Attributes { float3 positionOS : POSITION; };
            struct Varyings { float4 positionCS : SV_POSITION; };
            // positionOS = a unit quad corner (0..1, 0..1). The rectangle covers the screen projection of the tile box; a box
            // corner at or behind the eye plane makes it the whole screen. The fragment test (pixel on this tile's terrain) does
            // the exact cut, the rectangle only saves fill. Clip depth fixed mid-range: nothing to clip, ZTest Always.
            Varyings vert(Attributes i)
            {
                Varyings o;
                if (_DFGfxDebug.y > 0.5)   // test only: the pass-6 tile box (cube mesh), optionally with the reverted far-plane pull
                {
                    float3 p = TransformObjectToWorld(i.positionOS);
                    if (_DFGfxDebug.y > 1.5) { float dd = length(p), maxD = _ProjectionParams.z * 0.9; if (dd > maxD) p *= maxD / dd; }
                    o.positionCS = TransformWorldToHClip(p);
                    return o;
                }
                float2 lo = 1e9, hi = -1e9; bool full = false;
                [unroll] for (int k = 0; k < 8; k++)
                {
                    float3 c = float3((k & 1) ? _TileBoxMax.x : _TileBoxMin.x, (k & 2) ? _TileBoxMax.y : _TileBoxMin.y, (k & 4) ? _TileBoxMax.z : _TileBoxMin.z);
                    float4 h = TransformWorldToHClip(GetCameraRelativePositionWS(c));
                    if (h.w < 1e-4) full = true;
                    else { float2 n = h.xy / h.w; lo = min(lo, n); hi = max(hi, n); }
                }
                float2 pad = 4 * _ScreenSize.zw;   // 2 pixels (NDC spans 2), covers TAA jitter
                lo = full ? -1 : clamp(lo - pad, -1, 1);
                hi = full ? 1 : clamp(hi + pad, -1, 1);
                o.positionCS = float4(lerp(lo, hi, i.positionOS.xy), 0.5, 1);
                return o;
            }

            float Height01(float2 uv)
            {
                float2 res = _HeightTex_TexelSize.zw;
                float2 huv = (uv * (res - 1) + 0.5) / res;
                return SAMPLE_TEXTURE2D_LOD(_HeightTex, s_linear_clamp_sampler, huv, 0).r;
            }

            // blowing snow of one wind-direction layer: streaks elongated along the wind, scrolled downwind
            float Drift(float2 p, float2 axis, float off)
            {
                float along = dot(p, axis) - off, across = dot(p, float2(-axis.y, axis.x));
                float w = SAMPLE_TEXTURE2D(_Noise, sampler_Noise, float2(across / 14.0, along / 70.0)).r;
                float s = SAMPLE_TEXTURE2D(_Noise, sampler_Noise, float2(across / 41.0 + 0.37, (along * 1.0 + off * 0.35) / 160.0)).g;
                float g = SAMPLE_TEXTURE2D(_Noise, sampler_Noise, float2(across / 420.0 + 0.11, (along + off * 0.6) / 640.0)).a;
                return (w * 0.55 + s * 0.45) * lerp(0.55, 1.35, g);
            }

            // HDRP pass 7: the sun / moon on the ground layer, shadowed EXACTLY as HDRP shades the terrain under it.
            // The pass-6 box on the Niflheim snow was DFMSun's raw cascade lookup: (a) it ignored the light's shadowDimmer
            // (MirrorHd sets it from the lamp's shadowStrength, which the blizzard / overcast nearly zeroes), so inside the
            // cascades the overlay snow was fully shadowed while the terrain under it was not; (b) the cascades are spheres strung
            // along the view direction, so the region where that happened was a frustum-shaped patch following the camera, cut
            // off hard where the last cascade ends (outside it the lookup returns 1). Now: the light's shadow dimmer as the
            // terrain gets it, and the shadow faded to 1 towards the shadow distance (from HDRP's own fade data, wider than the
            // last cascade's border), so there is no edge anywhere.
            float GroundSun(PositionInputs pi, float3 n, out float3 L, out float3 col)
            {
                L = float3(0, 1, 0); col = 0;
                if (_DirectionalLightCount <= 0) return 1;
                int idx = _DirectionalShadowIndex >= 0 ? _DirectionalShadowIndex : 0;
                DirectionalLightData light = _DirectionalLightDatas[idx];
                L = -light.forward;
                col = light.color * light.diffuseDimmer * GetCurrentExposureMultiplier();
                if (_DirectionalShadowIndex < 0 || light.shadowIndex < 0 || light.shadowDimmer <= 0) return 1;
                HDShadowContext ctx = InitShadowContext();
                float sh = GetDirectionalShadowAttenuation(ctx, pi.positionSS, pi.positionWS, n, light.shadowIndex, L);
                // shadow distance from HDRP's linear fade (alpha = d^2 * scale + bias reaches 1 at maxShadowDistance^2)
                HDDirectionalShadowData dsd = ctx.directionalShadowData;
                float maxD = dsd.fadeScale > 1e-12 ? sqrt(max(1, (1 - dsd.fadeBias) / dsd.fadeScale)) : 1e6;
                float dist = length(pi.positionWS);   // camera-relative
                sh = lerp(sh, 1, smoothstep(maxD * 0.7, maxD * 0.97, dist));
                return lerp(1, sh, light.shadowDimmer);
            }

            float4 frag(Varyings i) : SV_Target
            {
                float depth = LoadCameraDepth(uint2(i.positionCS.xy));
                #if UNITY_REVERSED_Z
                    if (depth <= 1e-7) discard;
                #else
                    if (depth >= 1 - 1e-7) discard;
                #endif
                PositionInputs pi = GetPositionInput(i.positionCS.xy, _ScreenSize.zw, depth, UNITY_MATRIX_I_VP, UNITY_MATRIX_V);
                float3 absPos = GetAbsolutePositionWS(pi.positionWS);
                float2 uv = (absPos.xz - _TileOrigin.xz) / _TileSize.xz;
                if (any(uv < 0) || any(uv > 1)) discard;

                // on this tile's terrain surface only (the terrain mesh's LOD may sit a little off the heightmap far away)
                float dist = length(pi.positionWS);
                float ht = _TileOrigin.y + Height01(uv) * _TileOrigin.w;
                float tol = 0.3 + dist * 0.006;
                float onGround = 1 - smoothstep(tol * 0.55, tol, abs(absPos.y - ht));
                if (onGround <= 0) discard;
                if (absPos.y < _TileSize.w + 0.15) discard;   // seabed under the water: neither snow nor wet
                if (_DFGfxDebug.x > 0.5) return float4(0, 1, 0, 0);   // test mask (pure green): every pixel this tile's layer covers

                // terrain normal from the heightmap
                float2 du = _HeightTex_TexelSize.xy;
                float hl = Height01(uv - float2(du.x, 0)), hr = Height01(uv + float2(du.x, 0));
                float hd = Height01(uv - float2(0, du.y)), hu = Height01(uv + float2(0, du.y));
                float2 step = _TileSize.xz * du * 2;
                float3 n = normalize(float3(-(hr - hl) * _TileOrigin.w / step.x, 1, -(hu - hd) * _TileOrigin.w / step.y));

                float4 c0 = SAMPLE_TEXTURE2D_LOD(_Ctrl0, s_linear_clamp_sampler, uv, 0);
                float4 c1 = _TileFx.z > 0.5 ? SAMPLE_TEXTURE2D_LOD(_Ctrl1, s_linear_clamp_sampler, uv, 0) : 0;
                float snowMask = saturate(dot(c0, _SnowW0) + dot(c1, _SnowW1) + _TileFx.w);

                float3 V = GetWorldSpaceNormalizeViewDir(pi.positionWS);
                float3 fogCol, fogOp;
                EvaluateAtmosphericScattering(pi, V, fogCol, fogOp);
                float fogK = 1 - saturate(dot(fogOp, 1.0 / 3.0));

                float2 wp = absPos.xz + _DFGfxShift.xz;   // Darkfall coordinates: the pattern stays on the world
                float3 rgb = 0; float keep = 1;
                // texture reads outside the branches (screen derivatives stay valid; the mips are the far level of detail)
                float d = lerp(Drift(wp, _DFGfxWindA.xy, _DFGfxWindA.z), Drift(wp, _DFGfxWindB.xy, _DFGfxWindB.z), _DFGfxWindA.w);
                float patch = SAMPLE_TEXTURE2D(_Noise, sampler_Noise, wp / 37.0).b;

                // ---- blowing snow
                float drift = _TileFx.x * snowMask * onGround;
                if (drift > 0.002)
                {
                    float gust = _DFGfxWindB.w;
                    float thr = lerp(0.78, 0.38, saturate(drift * (0.6 + 0.6 * gust)));
                    float a = saturate((d - thr) * 2.6) * drift;
                    a *= saturate(n.y * 2.2 - 0.6);              // steep rock faces hold no drifting snow
                    a = min(a, 0.62);
                    if (a > 0.001)
                    {
                        float3 L, sunCol; float sh = GroundSun(pi, n, L, sunCol);
                        float3 lit = 0.9 * (DFMAmbient(n) + sunCol * saturate(dot(n, L)) * sh * INV_PI);
                        lit = lit * (1 - fogOp) + fogCol;
                        rgb += lit * a; keep *= 1 - a;
                    }
                }
                // ---- wet ground
                float wet = _TileFx.y * (1 - snowMask) * onGround;
                if (wet > 0.002)
                {
                    float flat = smoothstep(0.93, 0.995, n.y);
                    float puddle = saturate((patch - 0.52) * 5.0) * flat;
                    float w = wet * (0.55 + 0.45 * puddle);
                    float NdotV = saturate(dot(n, V));
                    float F = 0.04 + 0.96 * pow(1 - NdotV, 5);
                    float3 R = reflect(-V, n);
                    float3 sky = DFMSkyReflection(R, lerp(0.35, 0.08, puddle));
                    rgb += sky * F * w * (0.35 + 0.65 * puddle) * fogK * keep;
                    keep *= 1 - 0.30 * w * fogK;               // darker wet ground (not the fog in front of it)
                }
                if (keep > 0.999 && all(rgb < 1e-5)) discard;
                return float4(rgb, keep);
            }
            ENDHLSL
        }
    }
    FallBack Off
}
