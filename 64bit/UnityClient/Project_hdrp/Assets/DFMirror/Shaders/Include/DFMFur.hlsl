// DFMirror/FurShell shared code (strand shape, vertex expansion, coverage), split out of FurShell.shader 2026-10-28 (HDRP port).
// The including pass provides the pipeline's core includes and DFM_FUR_FOG(z).
#ifndef DFM_FUR_INCLUDED
#define DFM_FUR_INCLUDED

TEXTURE2D(_BaseMap); SAMPLER(sampler_BaseMap);
TEXTURE2D(_FurMap); SAMPLER(sampler_FurMap);
CBUFFER_START(UnityPerMaterial)
    float4 _BaseMap_ST, _FurMap_ST, _BaseColor, _Density;
    float _ShellH, _FurLength, _FinDensity, _Thickness, _Gravity, _Comb, _RootDark, _TipLight, _Wrap, _RimBoost, _Gain, _AmbGain, _Spec, _Trans, _Cull;
CBUFFER_END

struct Attributes
{
    float3 positionOS : POSITION; float3 normalOS : NORMAL; float4 tangentOS : TANGENT;
    float2 uv : TEXCOORD0; float2 fur : TEXCOORD1; float3 fin : TEXCOORD2;
};
struct Varyings
{
    float4 positionCS : SV_POSITION; float2 uv : TEXCOORD0; float3 normalWS : TEXCOORD1; float3 positionWS : TEXCOORD2;
    float fog : TEXCOORD3; float len : TEXCOORD4; float3 strandWS : TEXCOORD5; float3 fin : TEXCOORD6;
};

float3 Hash32(float2 p)
{
    float3 q = frac(float3(p.xyx) * float3(0.1031, 0.1030, 0.0973));
    q += dot(q, q.yxz + 33.33);
    return frac((q.xxy + q.yzz) * q.zyx);
}

float Height(Varyings i) { return i.fin.z > 0.5 ? i.fin.y : _ShellH; }

Varyings FurVert(Attributes v)
{
    Varyings o;
    float3 pw = TransformObjectToWorld(v.positionOS);
    float3 nw = normalize(TransformObjectToWorldNormal(v.normalOS));
    float3 cw = TransformObjectToWorldDir(v.tangentOS.xyz);
    cw = cw - nw * dot(cw, nw);
    cw = dot(cw, cw) > 1e-6 ? normalize(cw) : float3(0, 0, 0);
    float lenMap = SAMPLE_TEXTURE2D_LOD(_FurMap, sampler_FurMap, v.uv, 2).g;
    float L = _FurLength * v.fur.x * v.fur.y * lenMap;
    bool fin = v.fin.z > 0.5;
    float h = fin ? v.fin.y : _ShellH;
    // silhouette: surfaces seen edge-on get longer strands, so the outline reads as shaggy
    float rim = 1 - saturate(abs(dot(nw, normalize(GetCameraPositionWS() - pw))));
    L *= 1 + _RimBoost * rim * rim;
    float3 down = float3(0, -1, 0);
    pw += (nw * h + (cw * _Comb + down * _Gravity) * (h * h)) * L;
    o.positionWS = pw;
    o.positionCS = TransformWorldToHClip(pw);
    o.normalWS = nw;
    o.strandWS = nw + (cw * _Comb + down * _Gravity) * (2 * h);   // d p / d h
    o.uv = v.uv;
    o.len = L;
    o.fin = v.fin;
    o.fog = DFM_FUR_FOG(o.positionCS.z);
    return o;
}

float InterleavedNoise(float2 p) { return frac(52.9829189 * frac(dot(p, float2(0.06711056, 0.00583715)))); }

// coverage of this fragment (0 / 1) and the strand's colour jitter
float FurAlpha(Varyings i, out float jitter)
{
    jitter = 1;
    float2 c = i.uv * _Density.xy;
    float px = max(length(ddx(c)), length(ddy(c)));   // before any branch (derivatives)
    if (i.len < 1e-4) return 0;                      // covered by armour / masked: nothing
    float mask = SAMPLE_TEXTURE2D(_FurMap, sampler_FurMap, i.uv).r;
    float h = Height(i);
    if (i.fin.z > 0.5)
    {
        // fin card: clumped strands along the edge, faded in only where the surface turns away from the view
        float3 V = normalize(GetCameraPositionWS() - i.positionWS);
        float ndv = abs(dot(normalize(i.normalWS), V));
        float fade = saturate((0.55 - ndv) / 0.3);
        if (fade <= InterleavedNoise(i.positionCS.xy)) return 0;
        float u = i.fin.x * _FinDensity;
        float id = floor(u);
        float3 r = Hash32(float2(id, 7.13));
        float clen = lerp(0.6, 1.0, r.z) * mask;
        float x = frac(u) - (0.3 + 0.4 * r.x) - (r.y - 0.5) * 0.6 * h;   // tips sway inside the clump
        float w = 0.42 * pow(saturate(1 - h / max(clen, 1e-3)), 0.7);
        // finer strand breakup inside the card
        float fine = Hash32(float2(floor(u * 6), 3.7)).x;
        jitter = lerp(0.88, 1.12, r.x);
        return (h < clen && abs(x) < w * lerp(0.7, 1.1, fine)) ? 1 : 0;
    }
    if (h < 0.18 * mask) { jitter = 0.97; return 1; }   // undercoat: solid roots, no see-through to the skin
    // clump LOD: cells never smaller than ~1.5 px (power-of-two steps) so distant fur stays visible locks, not noise
    c /= exp2(max(0, ceil(log2(px / 0.66))));
    // Voronoi clumps: nearest lock centre of the 3x3 neighbourhood
    float2 id = floor(c);
    float best = 9; float3 rb = 0;
    [unroll] for (int y = -1; y <= 1; y++)
    [unroll] for (int x = -1; x <= 1; x++)
    {
        float2 cell = id + float2(x, y);
        float3 r = Hash32(cell);
        float2 d = c - (cell + 0.15 + 0.7 * r.xy);
        float d2 = dot(d, d);
        if (d2 < best) { best = d2; rb = r; }
    }
    float clen = lerp(0.5, 1.0, rb.z) * mask;
    float taper = pow(saturate(1 - h / max(clen, 1e-3)), 0.6);
    float fine = Hash32(floor(c * 7.0) + 11.0).x;            // single strands fraying the lock's edge
    float dist = sqrt(best) + (fine - 0.5) * 0.15 * h;
    jitter = lerp(0.86, 1.14, rb.x);
    return (h < clen && dist < _Thickness * taper) ? 1 : 0;
}
#endif
