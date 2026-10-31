// DFWorld HDRP grass card with wind (polish 2026-10-28): the terrain-detail grass (DF_Grass_*.mat, crossed 1 m quads, normals
// up) on HDRP's Lit lighting via the DFHDLitPre / DFHDLitPost framework, plus vertex wind from the same globals as Gaia's
// foliage (_PW_WindGlobals: direction xyz + strength w, set every frame by MirrorHd.Wind): tips bend along the wind with a
// per-clump phase, roots stay put. HDRP's own Lit has no vertex animation, hence this small shader.
TEXTURE2D(_BaseColorMap); SAMPLER(sampler_BaseColorMap);
CBUFFER_START(UnityPerMaterial)
    float4 _BaseColor; float4 _BaseColorMap_ST; float _AlphaCutoff; float _WindAmount; float _Smoothness;
CBUFFER_END
float4 _PW_WindGlobals;

#define HAVE_MESH_MODIFICATION
AttributesMesh ApplyMeshModification(AttributesMesh input, float3 timeParameters)
{
    float h = saturate(input.positionOS.y);                                  // card height 0..1 (scaled by the instance)
    float3 originAbs = GetAbsolutePositionWS(TransformObjectToWorld(float3(0, 0, 0)));
    float s = _PW_WindGlobals.w * _WindAmount;
    float2 d = _PW_WindGlobals.xz; d = dot(d, d) > 1e-4 ? normalize(d) : float2(0.92, 0.39);
    float ph = dot(originAbs.xz, float2(0.11, 0.07)) * 6.2832 + timeParameters.x * (1.6 + 2.2 * s);
    float gust = sin(ph) * 0.55 + sin(ph * 2.37 + 1.3) * 0.25 + 0.45 + 0.3 * sin(dot(originAbs.xz, float2(0.021, 0.017)) + timeParameters.x * 0.35);
    float bend = h * h * s * gust * 0.45;
    float3 offWS = float3(d.x, 0, d.y) * bend;
    input.positionOS += mul((float3x3)GetWorldToObjectMatrix(), offWS);
    input.positionOS.y -= h * bend * bend * 0.6;                             // the tip dips a little as it bends
    return input;
}

void GetSurfaceAndBuiltinData(FragInputs input, float3 V, inout PositionInputs posInput, out SurfaceData surfaceData, out BuiltinData builtinData RAY_TRACING_OPTIONAL_PARAMETERS)
{
    float4 c = SAMPLE_TEXTURE2D(_BaseColorMap, sampler_BaseColorMap, input.texCoord0.xy * _BaseColorMap_ST.xy + _BaseColorMap_ST.zw) * _BaseColor;
    clip(c.a - _AlphaCutoff);
    float3 n = normalize(input.tangentToWorld[2]);
    DFFillSurface(input, V, posInput, c.rgb, n, _Smoothness, 0, surfaceData, builtinData);
}
