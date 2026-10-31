// Alfar ground auroras (HDRP pass 3; layered gas in pass 6; colours, snake motion and far drawing in pass 7). Mesh
// (MirrorHdAurora): a stack of 5 curtains along one wandering path. uv0 = (metres along / 10, height 0..1); uv1 = (fraction
// along, layer 0..1, kept by the far LOD mesh, layer phase); normal = across the curtain (the fold direction). Per renderer
// (MaterialPropertyBlock): _DFFade (spawn / distance fade x region strength), _DFSeed, _DFHue (this aurora's colour bias).
//  Vertex - the snake: the whole stack winds along its length like a real curtain in the sky: a long S-curve travelling along
//    it (~70 m wavelength, ~6 m/s), folds rolling the other way (~26 m, ~3.5 m/s) whose size swells and fades as they go, and
//    a quick ripple; the top lags the base a little (the curtain twists), the sheets lag each other slightly (thickness) but
//    move as one body. The normal follows the bent curve (edge-on fading stays right in the folds). Far LOD: beyond
//    _LodFadeStart the layers not kept by the far mesh fade out and the kept ones brighten by the same amount. Beyond
//    _DFAuroraMaxDist (0.95 x the far plane) each vertex is pulled in along its own view ray: same screen position and size,
//    drawn inside the far plane (the game's far plane is 380 m live).
//  Fragment: 3D gas density (billows rising slowly), vertical rays scrolling along the curtain (the shimmer), brightness pulses
//    running along it, rising flame pulses, a fast glimmer, a bright lower border fading upwards, soft ends, sheets seen
//    edge-on fade, soft depth fade, no sheet at the lens, fogged.
//    Colours as in the real sky: green body (557.7 nm oxygen), purple / violet above it (nitrogen blue + oxygen red), a red-pink
//    top, a pink-magenta lower fringe; mixed per layer and in patches drifting along the curtain, each aurora with its own bias.
//  Light: additive, in nits (_DFAuroraNits, MirrorHdAurora: from MirrorLighting's exposure curve and night share).
Shader "DFMirror/HDRP/Aurora"
{
    Properties
    {
        _NoiseTex ("Tiling noise (rays)", 2D) = "gray" {}
        _Noise3D ("Gas noise (3D)", 3D) = "gray" {}
        _ColorLow ("Green body", Color) = (0.20, 1.0, 0.42, 1)
        _ColorHigh ("Purple upper part", Color) = (0.58, 0.30, 1.0, 1)
        _ColorTop ("Red-pink top", Color) = (1.0, 0.28, 0.50, 1)
        _ColorFringe ("Pink lower fringe", Color) = (1.0, 0.32, 0.72, 1)
        _ColorPulse ("Colour of the pulses", Color) = (0.80, 1.0, 0.88, 1)
        _Alpha ("Overall strength", Float) = 1
        _SoftFade ("Soft fade (m)", Float) = 6
        _Fold ("Fold / ripple amplitude (m)", Float) = 2.0
        _Snake ("Snake S-curve amplitude (m)", Float) = 7.0
        _GasScale ("Gas noise scale (1/m)", Float) = 0.03
        _LodFadeStart ("Far LOD fade start (m)", Float) = 300
        _LodFadeEnd ("Far LOD fade end (m)", Float) = 420
    }
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent+5" "IgnoreProjector" = "True" }
        Pass
        {
            Name "DFAurora"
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
            TEXTURE2D(_NoiseTex); SAMPLER(sampler_NoiseTex);
            TEXTURE3D(_Noise3D); SAMPLER(sampler_Noise3D);
            CBUFFER_START(UnityPerMaterial)
                float4 _NoiseTex_ST, _ColorLow, _ColorHigh, _ColorTop, _ColorFringe, _ColorPulse; float _Alpha, _SoftFade, _Fold, _Snake, _GasScale, _LodFadeStart, _LodFadeEnd;
            CBUFFER_END
            float _DFAuroraNits, _DFAuroraMaxDist;   // global (MirrorHdAurora)
            float _DFFade, _DFSeed, _DFHue;          // per renderer (MaterialPropertyBlock)
            #define LAYERS 5.0
            #define KEPT 2.0
            struct Attributes { float3 positionOS : POSITION; float3 normalOS : NORMAL; float2 uv : TEXCOORD0; float4 uv1 : TEXCOORD1; };
            struct Varyings
            {
                float4 positionCS : SV_POSITION;
                float4 uvA : TEXCOORD0;      // metres along / 10, height 0..1, fraction along, layer 0..1
                float4 gas : TEXCOORD1;      // gas noise coordinates, layer weight (far LOD)
                float3 normalWS : TEXCOORD2;
                float3 posRWS : TEXCOORD3;
                float2 eyeZPhase : TEXCOORD4;
            };
            Varyings vert(Attributes i)
            {
                Varyings o;
                float t = _Time.y, seed = _DFSeed * 37.0, x = i.uv.x, h = i.uv.y, ph = i.uv1.w * 6.2832, lt = i.uv1.y;
                // the snake: x is metres / 10. Phase lags: the top behind the base (twist), each sheet a little behind the last.
                float lag = h * 0.55 + lt * 0.45;
                float k1 = 0.90, w1 = 0.54;                // ~70 m S-curve travelling at ~6 m/s
                float k2 = 2.40, w2 = -0.84;               // ~26 m folds rolling the other way at ~3.5 m/s
                float k3 = 5.50, w3 = 2.2;                 // quick ripple
                float a1 = _Snake * (0.8 + 0.3 * h);
                float env2 = 0.55 + 0.45 * sin(x * 0.31 - t * 0.17 + seed * 1.3);    // folds swell and fade as they roll
                float a2 = _Fold * 1.3 * env2 * (0.6 + 0.6 * h);
                float a3 = _Fold * 0.35 * (0.3 + h);
                float p1 = k1 * x - w1 * t + seed - lag, p2 = k2 * x - w2 * t + seed * 1.7 - lag * 1.3 + ph * 0.25, p3 = k3 * x - w3 * t + ph;
                float d = a1 * sin(p1) + a2 * sin(p2) + a3 * sin(p3);
                // slope of the displacement along the curtain (per metre) -> the bent curve's normal
                float dd = (a1 * k1 * cos(p1) + a2 * k2 * cos(p2) + a3 * k3 * cos(p3)) * 0.1;
                float3 N = i.normalOS;
                float3 T = float3(N.z, 0, -N.x);   // along the curtain (the path direction)
                float3 nB = normalize(N - T * dd);
                float3 p = i.positionOS + N * d;
                // the top of a curtain lifts and sinks a little along the wind of the solar storm (slow, small)
                p.y += sin(t * 0.07 + x * 0.9 + seed) * 0.8 * h;
                float3 rws = TransformObjectToWorld(p);
                float dist = length(rws);
                // far LOD: the layers the far mesh lacks fade out, the kept ones take over their share
                float lodT = saturate((dist - _LodFadeStart) / max(1.0, _LodFadeEnd - _LodFadeStart));
                float lw = i.uv1.z > 0.5 ? lerp(1.0, LAYERS / KEPT, lodT) : 1.0 - lodT;
                // beyond the far plane: pulled in along the view ray (same pixel, nearer depth)
                if (_DFAuroraMaxDist > 1.0 && dist > _DFAuroraMaxDist) rws *= _DFAuroraMaxDist / dist;
                o.positionCS = TransformWorldToHClip(rws);
                o.posRWS = rws;
                o.normalWS = TransformObjectToWorldNormal(nB);
                o.uvA = float4(i.uv, i.uv1.x, i.uv1.y);
                o.gas = float4(p * _GasScale + float3(seed * 0.13, 0, seed * 0.07), lw);
                o.eyeZPhase = float2(-TransformWorldToView(rws).z, i.uv1.w);
                return o;
            }
            float4 frag(Varyings i) : SV_Target
            {
                float t = _Time.y, x = i.uvA.x, h = saturate(i.uvA.y), along = i.uvA.z, layer = i.uvA.w, seed = _DFSeed * 37.0, ph = i.eyeZPhase.y;
                // gas: 3D noise in the aurora's own space, two octaves, billowing upwards and drifting along
                float3 q = i.gas.xyz + float3(t * 0.004, -t * 0.012, t * 0.003);
                float g = SAMPLE_TEXTURE3D(_Noise3D, sampler_Noise3D, q).r * 0.62 + SAMPLE_TEXTURE3D(_Noise3D, sampler_Noise3D, q * 2.6 + 0.37 + float3(0, -t * 0.02, 0)).r * 0.38;
                float gas = smoothstep(0.28, 0.76, g);
                // rays: noise that varies along the curtain and barely with height, scrolling along it (the shimmer)
                float s1 = SAMPLE_TEXTURE2D(_NoiseTex, sampler_NoiseTex, float2(x * 0.9 + t * 0.010 + seed + ph, h * 0.03 + seed * 0.3)).r;
                float s2 = SAMPLE_TEXTURE2D(_NoiseTex, sampler_NoiseTex, float2(x * 3.2 - t * 0.030 + seed * 0.5 + ph * 0.7, h * 0.06 + t * 0.008)).g;
                float rays = saturate(s1 * 1.35 - 0.25) * (0.35 + 0.65 * saturate(s2 * 1.6 - 0.3));
                // brightness pulses running along the curtain, flame pulses rising up the rays, and a fast glimmer
                float pulseWave = saturate(0.5 + 0.5 * sin(x * 0.55 - t * 0.42 + seed * 2.0));
                float pulse = pulseWave * pulseWave * pulseWave;
                float flameW = saturate(0.5 + 0.5 * sin(h * 8.0 - t * 2.3 + x * 0.6 + seed));
                float flame = flameW * flameW * flameW * flameW * saturate(sin(x * 0.21 + t * 0.11 + seed * 0.7) * 1.5 - 0.3);
                float glim = SAMPLE_TEXTURE2D(_NoiseTex, sampler_NoiseTex, float2(x * 1.7 - t * 0.55, t * 0.05 + seed + layer)).b;
                float bright = (0.55 + 0.9 * pulse + 0.45 * flame) * (0.75 + 0.5 * glim);
                // vertical profile: soft bottom, a bright lower border, long fade to nothing at the top
                float prof = smoothstep(0.0, 0.08, h) * pow(1.0 - h, 1.4) * (0.6 + 0.9 * exp(-h * 7.0));
                float ends = smoothstep(0.0, 0.12, along) * smoothstep(1.0, 0.88, along);
                // sheets seen edge-on fade (the stack reads as a volume, never as lines)
                float3 V = normalize(-i.posRWS);
                float edge = smoothstep(0.06, 0.40, abs(dot(normalize(i.normalWS), V)));
                float dens = gas * (0.45 + 0.75 * rays);
                float a = prof * ends * edge * dens * bright * i.gas.w * (2.0 / LAYERS) * _DFFade * _Alpha;

                // colour: this aurora's bias, the sheet's own tint and patches drifting along the curtain
                float patch = SAMPLE_TEXTURE2D(_NoiseTex, sampler_NoiseTex, float2(x * 0.12 + t * 0.006 + seed * 0.21, seed * 0.13 + 0.5)).r;
                float patchP = smoothstep(0.42, 0.78, patch);                                         // purple / pink patches
                float sheet = frac(ph * 1.618 + _DFHue * 0.7);                                        // per layer
                float purple = saturate(_DFHue * 0.55 + smoothstep(0.55, 0.95, sheet) * 0.5 + patchP * 0.55);
                float hh = h + 0.22 * (g - 0.5);
                float turn = lerp(0.58, 0.26, purple);                                                // where green turns purple
                float3 col = lerp(_ColorLow.rgb, _ColorHigh.rgb, smoothstep(turn - 0.14, turn + 0.22, hh));
                col = lerp(col, _ColorTop.rgb, smoothstep(0.72, 1.0, hh) * (0.35 + 0.65 * purple));
                float fringe = (1.0 - smoothstep(0.02, 0.13, h)) * saturate(0.25 + 0.55 * purple + 0.6 * pulse);
                col = lerp(col, _ColorFringe.rgb, fringe);
                col = lerp(col, _ColorPulse.rgb, (pulse * 0.22 + flame * 0.15) * (1.0 - h));
                float4 o = float4(col * _DFAuroraNits * GetCurrentExposureMultiplier(), a);
                if (_SoftFade > 0)
                {
                    float scene = LinearEyeDepth(LoadCameraDepth(uint2(i.positionCS.xy)), _ZBufferParams);
                    o.a *= saturate((scene - i.eyeZPhase.x) / _SoftFade);
                }
                o.a *= saturate((i.eyeZPhase.x - 2.0) / 6.0);   // never a bright sheet right at the lens
                clip(o.a - 0.001);
                o.rgb = DFMFog(DFMPosInput(i.positionCS), o.rgb, true);
                return o;
            }
            ENDHLSL
        }
    }
    FallBack Off
}
