// DFMirror/Underwater shared code, split out of Underwater.shader 2026-10-28 (HDRP port). The including pass provides the
// pipeline's core includes and DFM_UW_DEPTH(uv, pixel) / DFM_UW_WORLD(uv, rawDepth) (absolute world) / DFM_UW_CAM.
#ifndef DFM_UW_INCLUDED
#define DFM_UW_INCLUDED
TEXTURE2D(_NoiseTex); SAMPLER(sampler_NoiseTex);
float4 _WaterParams;   // x = surface Y (Unity), y = time (s), z = overall strength 0..1, w = visibility (m)
float4 _Absorb;        // rgb = absorption per metre (linear)
float4 _Scatter;       // rgb = in-scattered water colour at the surface (linear, lit)
float4 _SkyWindow;     // rgb = sky seen through the surface from below, a = caustics strength
float4 _DeepCol;       // rgb = colour of the total-internal-reflection band / deep water

struct Attributes { float4 positionOS : POSITION; };
struct Varyings { float4 positionCS : SV_POSITION; float2 uv : TEXCOORD0; };

Varyings vert(Attributes i)
{
    Varyings o;
    float2 p = i.positionOS.xy * 2;                 // Unity quad: +-0.5
    o.positionCS = float4(p, UNITY_NEAR_CLIP_VALUE, 1);
    o.uv = p * 0.5 + 0.5;
    #if UNITY_UV_STARTS_AT_TOP
    if (_ProjectionParams.x < 0) o.uv.y = 1 - o.uv.y;
    #endif
    return o;
}

// out: T = transmittance (rgb), add = light added (rgb)
void Water(float2 uv, float2 screenPos, out float3 T, out float3 add)
{
    T = 1; add = 0;
    float raw = DFM_UW_DEPTH(uv, screenPos);
    #if UNITY_REVERSED_Z
    bool sky = raw <= 1e-7;
    #else
    bool sky = raw >= 1 - 1e-7;
    raw = lerp(UNITY_NEAR_CLIP_VALUE, 1, raw);
    #endif
    float3 world = DFM_UW_WORLD(uv, raw);
    float3 cam = DFM_UW_CAM;
    float3 v = world - cam; float dist = length(v); v /= max(dist, 1e-5);
    if (sky) dist = 1e5;
    float t = _WaterParams.y, wy = _WaterParams.x;
    // waterline: the near-plane point of this pixel against a gently moving surface
    float3 nearP = DFM_UW_WORLD(uv, UNITY_NEAR_CLIP_VALUE);
    float wave = sin(nearP.x * 1.7 + t * 1.9) * 0.025 + sin(nearP.z * 2.3 - t * 1.4) * 0.02;
    if (nearP.y > wy + wave) return;
    float strength = _WaterParams.z;

    // the ray reaches the surface before the scene: surface seen from below
    float tS = v.y > 1e-4 ? (wy - nearP.y) / v.y : 1e6;
    bool surface = tS < dist;
    float d = surface ? tS : dist;
    T = exp(-_Absorb.rgb * d);
    float depthBelow = max(0, wy - (surface ? wy : world.y));
    float3 scatter = _Scatter.rgb * exp(-0.035 * max(0, wy - cam.y));
    add = scatter * (1 - T);
    if (surface)
    {
        float3 hit = nearP + v * tS;
        float n = SAMPLE_TEXTURE2D(_NoiseTex, sampler_NoiseTex, hit.xz * 0.21 + t * 0.021).g;
        float n2 = SAMPLE_TEXTURE2D(_NoiseTex, sampler_NoiseTex, hit.xz * 0.53 - t * 0.033).r;
        float ripple = (n - 0.5) * 0.035 + (n2 - 0.5) * 0.02;
        float window = smoothstep(0.58, 0.74, v.y + ripple);          // cos(48.6 deg) = 0.66
        float3 s = lerp(_DeepCol.rgb, _SkyWindow.rgb * (0.85 + 0.6 * n2), window);
        s += _SkyWindow.rgb * 0.6 * smoothstep(0.05, 0.0, abs(v.y + ripple - 0.66)) ; // bright rim of the window
        add += s * T;
        T = 0;                                                         // the surface replaces what is behind it
    }
    else if (!sky)
    {
        // caustics on the lit, upward-facing parts of what lies under the water
        float3 nrm = normalize(cross(ddy(world), ddx(world)));
        float upF = saturate(nrm.y * 0.8 + 0.2);
        float2 cp = world.xz * 0.33;
        float c1 = SAMPLE_TEXTURE2D(_NoiseTex, sampler_NoiseTex, cp + float2(t * 0.031, t * 0.017)).r;
        float c2 = SAMPLE_TEXTURE2D(_NoiseTex, sampler_NoiseTex, cp * 1.37 - float2(t * 0.022, -t * 0.027)).r;
        float ridge = saturate(1 - abs(c1 - c2) * 7);
        float caust = ridge * ridge * ridge;
        add += _SkyWindow.a * caust * upF * exp(-0.12 * depthBelow) * T;
    }
    T = lerp(1, T, strength); add *= strength;
}
#endif
