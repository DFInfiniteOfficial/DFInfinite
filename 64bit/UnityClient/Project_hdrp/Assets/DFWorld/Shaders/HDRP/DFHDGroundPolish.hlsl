// DFWorld HDRP ground / rock polish (2026-10-28), used by DFWorld/HDRP/TerrainCliff (DFTerrainCliffHDData.hlsl) and the
// HDRP CliffPatch surface (DFHDCliffPatch.hlsl). Needs DFCliffRock.hlsl first (DFNoise, DFLum, sampler_CliffColorMap).
//  * Darkfall-space position: Unity world + _DFWorldShift (the mirror's floating-origin shift, a global set by MirrorHd;
//    0 in the editor where tiles sit at Darkfall coordinates), so noise is continuous across tiles and never jumps on a
//    recentre. Tile-map lookups stay in terrain uv / object space.
//  * g_DFTileMix: anti-tiling mix weight for DFTerrainSplatHD.hlsl (second, rotated sample of every layer).
//  * Macro variation: broad brightness / saturation / warm-cool drift (60 - 170 m) over the splat.
//  * Wet shoreline: _DFWetMap (per tile, DFWorldGen.WetMap) darkens + smooths the ground where land meets water.
//  * DFHDGradeRock: greyer, highlight-compressed cliff rock (no pale summit patches) for HDRP's physical sun + exposure.
#ifndef DF_HD_GROUND_POLISH
#define DF_HD_GROUND_POLISH

TEXTURE2D(_DFWetMap);
float4 _DFWorldShift;
static float g_DFTileMix = 0;

float3 DFDarkfallPos(float3 positionRWS) { return GetAbsolutePositionWS(positionRWS) + _DFWorldShift.xyz; }

float DFTileMix(float3 p)
{
    float n = DFNoise(p.xz * 0.045) * 0.65 + DFNoise(p.xz * 0.13 + 17.3) * 0.35;
    return saturate((n - 0.28) * 2.2);
}

void DFGroundPolishColor(float3 p, inout half3 c)
{
    float m1 = DFNoise(p.xz * 0.006), m2 = DFNoise(p.xz * 0.021 + 31.7), m3 = DFNoise(p.xz * 0.07 + 5.1);
    float v = m1 * 0.55 + m2 * 0.3 + m3 * 0.15;
    c *= lerp(0.86, 1.1, v);
    half l = DFLum(c);
    c = lerp(l.xxx, c, lerp(0.86, 1.06, m2));                               // saturation drift
    c *= lerp(half3(1.03, 1.0, 0.96), half3(0.97, 1.0, 1.03), m1);          // warm / cool drift
}

void DFGroundPolish(float3 p, float2 uv, inout SurfaceData sd)
{
    half3 c = sd.baseColor;
    DFGroundPolishColor(p, c);
    float wet = SAMPLE_TEXTURE2D(_DFWetMap, sampler_CliffColorMap, uv).r;
    wet *= saturate(0.55 + 0.8 * DFNoise(p.xz * 0.35));                       // broken, uneven band edge
    c *= lerp(1.0, 0.56, wet);
    sd.perceptualSmoothness = lerp(sd.perceptualSmoothness, 0.6, wet);
    sd.baseColor = saturate(c);
}

half3 DFHDGradeRock(half3 rock, half snow)
{
    half l = DFLum(rock);
    half3 g = lerp(rock, l * half3(0.97, 0.99, 1.03), 0.5 * (1 - snow));   // half of the ground's brown hue goes
    half lc = DFLum(g);
    half target = lc > 0.3 ? 0.3 + (lc - 0.3) * 0.25 : lc;               // compress pale highlights
    g *= lerp(1.0, target / lc, 1 - snow);
    return g;
}
#endif
