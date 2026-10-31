// DFWorld cliff rock, shared by the terrain (DFTerrainCliffPasses.hlsl) and the overhang patch mesh (DFCliffPatch.shader),
// so heightmap cliffs and Darkfall's patch triangles get the same look where they meet.
// The rock is NOT tinted by the per-metre ground splat (a 50 m wall spans ~1 splat texel horizontally, so splat
// borders became vertical stripes / "curtains" with stair-step edges): _CliffColorMap holds the ground colour averaged
// over ~25 m of flat ground around the cliff (rgb, snow excluded) and the snow share there (a), per tile, built by
// DFWorldGen.CliffColorMap. One continuous rock everywhere on a wall; snow only settles on ledges of snowy tiles.
#ifndef DF_CLIFF_ROCK_INCLUDED
#define DF_CLIFF_ROCK_INCLUDED

TEXTURE2D(_CliffMap); SAMPLER(sampler_CliffMap); TEXTURE2D(_CliffMap2);
TEXTURE2D(_CliffNormal); SAMPLER(sampler_CliffNormal);
TEXTURE2D(_CliffColorMap); SAMPLER(sampler_CliffColorMap);
// Steep-wall mask (r, 2 m per texel, per tile; DFWorldGen.CliffWallMask): 1 on and a few metres around the cliff-wall
// patch holes. Terrain and patch both force full rock there, so the 1 m stair-step hole edge never separates rock
// (patch) from slope-dependent ground (terrain); the rock -> ground change happens on the terrain, smooth and off the edge.
TEXTURE2D(_CliffMaskMap);
#ifndef DF_CLIFF_PARAMS_IN_CBUFFER   // the patch shader declares these in its UnityPerMaterial cbuffer
float _CliffTile, _CliffStart, _CliffEnd, _CliffGroundTint, _CliffNormalScale; float4 _CliffTint, _CliffTint2, _CliffSnowColor;
#endif

float DFHash(float2 p) { return frac(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }
float DFNoise(float2 p)
{
    float2 i = floor(p), f = frac(p); f = f * f * (3 - 2 * f);
    return lerp(lerp(DFHash(i), DFHash(i + float2(1, 0)), f.x), lerp(DFHash(i + float2(0, 1)), DFHash(i + float2(1, 1)), f.x), f.y);
}
float DFNoise3(float3 p) { return DFNoise(p.xz + p.y * 0.37) * 0.5 + DFNoise(p.zy * 1.7 + 13.1) * 0.3 + DFNoise(p.xy * 3.1 + 7.7) * 0.2; }
half3 DFTri(TEXTURE2D_PARAM(tex, smp), float3 wp, float3 bw, float t)
{
    return SAMPLE_TEXTURE2D(tex, smp, wp.zy / t).rgb * bw.x + SAMPLE_TEXTURE2D(tex, smp, wp.xz / t).rgb * bw.y + SAMPLE_TEXTURE2D(tex, smp, wp.xy / t).rgb * bw.z;
}
half3 DFTriNormal(float3 wp, half3 n, float3 bw, float t, float scale)
{
    half3 ax = UnpackNormalScale(SAMPLE_TEXTURE2D(_CliffNormal, sampler_CliffNormal, wp.zy / t), scale);
    half3 ay = UnpackNormalScale(SAMPLE_TEXTURE2D(_CliffNormal, sampler_CliffNormal, wp.xz / t), scale);
    half3 az = UnpackNormalScale(SAMPLE_TEXTURE2D(_CliffNormal, sampler_CliffNormal, wp.xy / t), scale);
    half3 nx = half3(ax.xy + n.zy, n.x); half3 ny = half3(ay.xy + n.xz, n.y); half3 nz = half3(az.xy + n.xy, n.z);
    return normalize(nx.zyx * bw.x + ny.xzy * bw.y + nz.xyz * bw.z);
}
half DFLum(half3 c) { return max(dot(c, half3(0.3, 0.59, 0.11)), 0.02); }

// How much cliff rock (0..1) for a surface normal: natural, broken edge (noise shifts the threshold, so ground creeps
// over lips and fills ledges). Faces pointing down (overhang undersides) are always rock.
float DFCliffAmount(float3 wp, half3 n)
{
    float edgeNoise = DFNoise3(wp * 0.11) - 0.5;
    return smoothstep(_CliffStart, _CliffEnd, 1 - n.y + edgeNoise * 0.08);
}

// Forced rock from the patch-edge mask at terrain uv; only on sloped ground (beyond ~15-25 deg; flat rims and feet keep their ground,
// which is identical on both sides of a hole edge).
float DFCliffForce(float2 uv, half3 n)
{
    return saturate(SAMPLE_TEXTURE2D(_CliffMaskMap, sampler_CliffColorMap, uv).r * 1.5) * smoothstep(0.03, 0.12, 1 - n.y);
}

// Cliff rock albedo / normal / smoothness for cliff amount c; ground = the wide-area sample of _CliffColorMap.
void DFCliffRock(float3 wp, half3 n, float c, half4 ground, out half3 rock, out half3 rockNormal, out half snow)
{
    float3 bw = pow(abs(n), 6); bw /= (bw.x + bw.y + bw.z);
    // Two scales of the grey rock blended by large-scale noise + broad brightness variation, so long walls aren't one sheet.
    float big = DFNoise(wp.xz * 0.008 + wp.y * 0.004);
    half3 r1 = DFTri(TEXTURE2D_ARGS(_CliffMap, sampler_CliffMap), wp, bw, _CliffTile) * _CliffTint.rgb;
    half3 r2 = DFTri(TEXTURE2D_ARGS(_CliffMap2, sampler_CliffMap), wp, bw, _CliffTile * 1.37) * _CliffTint2.rgb;
    rock = lerp(r1, r2, saturate(big * 1.6 - 0.3));
    rock *= lerp(0.82, 1.12, DFNoise(wp.xz * 0.03 + wp.y * 0.05));
    // Fine detail (4x smaller) on top: cracks and grain instead of a smooth plaster-like face.
    half3 fine = DFTri(TEXTURE2D_ARGS(_CliffMap, sampler_CliffMap), wp, bw, _CliffTile * 0.23);
    rock = rock * 0.55 + rock * fine * 0.9;
    // Macro texture (~4x larger) and warped horizontal strata: big flat Darkfall faces get structure that still
    // reads under a low, dim sun, instead of one smooth dark-grey sheet.
    half macro = DFLum(DFTri(TEXTURE2D_ARGS(_CliffMap, sampler_CliffMap), wp, bw, _CliffTile * 4.1));
    half macroMean = DFLum(SAMPLE_TEXTURE2D_LOD(_CliffMap, sampler_CliffMap, float2(0.5, 0.5), 12).rgb);
    rock *= clamp(pow(macro / macroMean, 1.5), 0.55, 1.5);
    float strata = DFNoise(float2(wp.y * 0.42 + DFNoise(wp.xz * 0.013) * 5, 3.7)) * 0.6 + DFNoise(float2(wp.y * 1.3 + DFNoise(wp.xz * 0.05) * 3, 9.1)) * 0.4;
    rock *= lerp(0.72, 1.15, strata);
    // Faint vertical weathering streaks (run-off stains), so shaded walls still read as rock under ambient light only.
    float along = wp.z * bw.x + wp.x * bw.z + (wp.x + wp.z) * bw.y;   // horizontal position along the wall
    rock *= lerp(0.84, 1.08, DFNoise(float2(along * 0.35, wp.y * 0.025)));
    // Brightness and hue of the ground around the cliff (wide average, so it never follows the per-metre splat):
    // light rock in light country, darker in dark soil; rock keeps a third of its own brightness so dark-soil
    // cliffs don't turn into black walls.
    half lum = DFLum(ground.rgb), rockLum = DFLum(rock);
    rock *= clamp(lerp(lum, rockLum, 0.35) / rockLum, 0.6, 1.8);
    rockLum = DFLum(rock);
    rock = lerp(rock, ground.rgb / lum * rockLum, _CliffGroundTint);
    // Worn, darker band where the slope starts (cliff foot / under lips).
    rock *= lerp(0.82, 1.0, smoothstep(0.0, 0.6, c));
    // Rock relief: detail normals plus a weaker macro layer for the large forms; at most 60 % (stronger relief
    // shaded the cliffs into dark patches under a low game sun).
    rockNormal = DFTriNormal(wp, n, bw, _CliffTile * 0.5, _CliffNormalScale);
    rockNormal = normalize(rockNormal + DFTriNormal(wp, n, bw, _CliffTile * 3.0, _CliffNormalScale * 0.8) - n);
    // Snow tiles: snow settles on ledges and gentler parts of the wall (by the rock normal, so it follows the relief),
    // bare rock on the steep faces.
    float snowEdge = DFNoise3(wp * 0.23) - 0.5;
    snow = ground.a * smoothstep(0.35, 0.65, rockNormal.y + snowEdge * 0.3);
    snow = max(snow, ground.a * 0.12 * fine.g);   // light dusting in the cracks
    rock = lerp(rock, _CliffSnowColor.rgb * lerp(0.85, 1.0, fine.g), snow);
}
#endif
