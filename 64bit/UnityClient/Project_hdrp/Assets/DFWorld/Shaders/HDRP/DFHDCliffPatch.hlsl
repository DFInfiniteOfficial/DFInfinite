// DFWorld HDRP surface for DFWorld/CliffPatch (port of ../DFCliffPatch.shader, 2026-10-28 world): Darkfall's ground types
// per vertex (colour RGBA + TEXCOORD1 xyzw = 8 weights), the terrain's own alphamaps where the patch is the terrain's top
// surface (TEXCOORD2.x), and on steep faces exactly the terrain's cliff rock (../DFCliffRock.hlsl, shared with
// DFWorld/HDRP/TerrainCliff). Every tile-map lookup (mask, colour map, alphamaps, ground uv) uses OBJECT space
// (= Darkfall space): the mirror player's floating origin moves the tile roots, so world space is km off there.
// Usage: #define DF_CLIFF_PATCH + DF_NEED_WEIGHTS + DF_NEED_UV2, DFHDLitPre.hlsl, this file, DFHDLitPost.hlsl.
#ifdef DF_CLIFF_PATCH
TEXTURE2D(_G0); TEXTURE2D(_G1); TEXTURE2D(_G2); TEXTURE2D(_G3); TEXTURE2D(_G4); TEXTURE2D(_G5); TEXTURE2D(_G6); TEXTURE2D(_G7);
TEXTURE2D(_GN0); TEXTURE2D(_GN1); TEXTURE2D(_GN2); TEXTURE2D(_GN3); TEXTURE2D(_GN4); TEXTURE2D(_GN5); TEXTURE2D(_GN6); TEXTURE2D(_GN7);
TEXTURE2D(_Control0); TEXTURE2D(_Control1); SAMPLER(sampler_Control0);
SAMPLER(sampler_G0);
CBUFFER_START(UnityPerMaterial)
    float _CliffTile, _CliffStart, _CliffEnd, _CliffGroundTint, _CliffNormalScale; float4 _CliffTint, _CliffTint2, _CliffSnowColor;
    float4 _CliffMapRect; float _Smoothness; float _GControl; float4 _Control0_TexelSize;
    float4 _GTint0, _GTint1, _GTint2, _GTint3, _GTint4, _GTint5, _GTint6, _GTint7;
    float _GTile0, _GTile1, _GTile2, _GTile3, _GTile4, _GTile5, _GTile6, _GTile7;
    float4 _GSurf0, _GSurf1, _GSurf2, _GSurf3, _GSurf4, _GSurf5, _GSurf6, _GSurf7;
CBUFFER_END
#define DF_CLIFF_PARAMS_IN_CBUFFER
#include "Assets/DFWorld/Shaders/DFCliffRock.hlsl"
#include "Assets/DFWorld/Shaders/HDRP/DFHDGroundPolish.hlsl"

void GetSurfaceAndBuiltinData(FragInputs input, float3 V, inout PositionInputs posInput, out SurfaceData surfaceData, out BuiltinData builtinData RAY_TRACING_OPTIONAL_PARAMETERS)
{
    float3 wp = GetAbsolutePositionWS(input.positionRWS);
    float3 n = normalize(input.tangentToWorld[2]);
    // Darkfall world XZ = object space (HDRP's world-to-object matrix takes camera-relative positions)
    float2 dfXZ = TransformWorldToObject(input.positionRWS).xz;
    float top = input.texCoord2.x * _GControl;
    float2 tuv = (dfXZ - _CliffMapRect.xy) / _CliffMapRect.z;
    float4 w1 = input.color, w2 = input.texCoord1;
    if (top > 0.001)
    {
        float2 suv = (tuv * (_Control0_TexelSize.zw - 1) + 0.5) * _Control0_TexelSize.xy;
        w1 = lerp(w1, SAMPLE_TEXTURE2D(_Control0, sampler_Control0, suv), top);
        w2 = lerp(w2, SAMPLE_TEXTURE2D(_Control1, sampler_Control0, suv), top);
    }
    float gs = dot(w1, 1) + dot(w2, 1);
    float3 ground = 0; float2 gn = 0; float gsm = 0;
    #define G(i, w) if ((w) > 0.004) { float2 guv = (dfXZ - _CliffMapRect.xy) / _GTile##i + _GSurf##i.zw; float4 a = SAMPLE_TEXTURE2D(_G##i, sampler_G0, guv); \
        ground += a.rgb * _GTint##i.rgb * (w); gsm += a.a * _GSurf##i.y * (w); \
        gn += UnpackNormalScale(SAMPLE_TEXTURE2D(_GN##i, sampler_G0, guv), _GSurf##i.x).xy * (w); }
    G(0, w1.x) G(1, w1.y) G(2, w1.z) G(3, w1.w) G(4, w2.x) G(5, w2.y) G(6, w2.z) G(7, w2.w)
    #undef G
    float4 wide = SAMPLE_TEXTURE2D(_CliffColorMap, sampler_CliffColorMap, tuv);
    float3 albedo = gs > 1e-3 ? ground / gs : wide.rgb;
    float smoothness = gs > 1e-3 ? gsm / gs : _Smoothness;
    float3 nrm = gs > 1e-3 ? normalize(n + float3(gn.x, 0, gn.y) / gs) : n;   // planar XZ tangent frame
    // the same cliff amount, rock, normal and smoothness blend as the terrain shader
    { half3 gc = albedo; DFGroundPolishColor(DFDarkfallPos(input.positionRWS), gc); albedo = gc; }   // polish: same macro variation as the terrain
    float c = max(DFCliffAmount(wp, n), DFCliffForce(tuv, n));
    if (c > 0.001)
    {
        half3 rock, rockNormal; half snow;
        DFCliffRock(wp, n, c, wide, rock, rockNormal, snow);
        rock = DFHDGradeRock(rock, snow);   // polish: same rock grade as the terrain
        albedo = lerp(albedo, rock, c);
        albedo = lerp(albedo, DFHDGradeRock(albedo, snow), saturate(c * 3));
        nrm = normalize(lerp(nrm, normalize(lerp(n, rockNormal, 1.0)), c));
        smoothness = lerp(smoothness, min(smoothness, lerp(0.05, 0.3, snow)), c);
    }
    DFFillSurface(input, V, posInput, albedo, nrm, smoothness, 0, surfaceData, builtinData);
}
#endif
