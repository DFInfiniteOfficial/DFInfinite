// DFWorld HDRP surfaces (same looks as the URP shaders, see ../DFTriplanar.shader, ../DFCavernGround.shader,
// ../DFRockDetail.shader):
//   DF_ROCK_TRIPLANAR  world triplanar rock (two rocks by noise + fine detail + moss on flat faces)
//   DF_CAVERN_GROUND   + Darkfall ground types per vertex (colour RGBA + TEXCOORD1 xyzw = 8 weights)
//   DF_ROCK_DETAIL     Darkfall UV texture x triplanar Gaia rock detail albedo/normal, optional alpha clip
// Material properties: one UnityPerMaterial CBUFFER per shader (SRP batcher compatible).

#if defined(DF_ROCK_TRIPLANAR) || defined(DF_CAVERN_GROUND)
TEXTURE2D(_BaseMap); SAMPLER(sampler_BaseMap);
TEXTURE2D(_SecondMap); TEXTURE2D(_MossMap);
TEXTURE2D(_BumpMap); SAMPLER(sampler_BumpMap);
#ifdef DF_CAVERN_GROUND
TEXTURE2D(_G0); TEXTURE2D(_G1); TEXTURE2D(_G2); TEXTURE2D(_G3); TEXTURE2D(_G4); TEXTURE2D(_G5); TEXTURE2D(_G6); TEXTURE2D(_G7);
#endif
CBUFFER_START(UnityPerMaterial)
    float4 _BaseColor; float4 _Color2; float4 _MossColor; float _Tile; float _Smoothness; float _Metallic; float _BumpScale;
#ifdef DF_CAVERN_GROUND
    float4 _GTint0, _GTint1, _GTint2, _GTint3, _GTint4, _GTint5, _GTint6, _GTint7;
    float _GTile0, _GTile1, _GTile2, _GTile3, _GTile4, _GTile5, _GTile6, _GTile7;
#endif
CBUFFER_END

void GetSurfaceAndBuiltinData(FragInputs input, float3 V, inout PositionInputs posInput, out SurfaceData surfaceData, out BuiltinData builtinData RAY_TRACING_OPTIONAL_PARAMETERS)
{
    float3 wp = GetAbsolutePositionWS(input.positionRWS);
    float3 n = normalize(input.tangentToWorld[2]);
    float3 bw = pow(abs(n), 4); bw /= (bw.x + bw.y + bw.z);
    float blend = saturate(DFNoise(wp.xz * 0.012) * 1.5 - 0.25);
    float3 rock1 = DFTri(TEXTURE2D_ARGS(_BaseMap, sampler_BaseMap), wp, bw, _Tile) * _BaseColor.rgb;
    float3 rock2 = DFTri(TEXTURE2D_ARGS(_SecondMap, sampler_BaseMap), wp, bw, _Tile * 1.3) * _Color2.rgb;
    float3 macro = lerp(rock1, rock2, blend);
    float3 detail = DFTri(TEXTURE2D_ARGS(_BaseMap, sampler_BaseMap), wp, bw, _Tile * 0.19);
    float3 albedo = macro * 0.55 + macro * detail * 1.1;
    float moss = saturate(n.y * 1.3 - 0.35) * saturate(DFNoise(wp.xz * 0.03 + 11) * 1.6 - 0.3);
    float3 mossCol = DFTri(TEXTURE2D_ARGS(_MossMap, sampler_BaseMap), wp, bw, _Tile * 0.7) * _MossColor.rgb;
    albedo = lerp(albedo, mossCol, moss * 0.7);
    float3 nrm = DFTriNormal(TEXTURE2D_ARGS(_BumpMap, sampler_BumpMap), _BumpScale, wp, n, bw, _Tile * 0.19);
#ifdef DF_CAVERN_GROUND
    #define G(i, w) SAMPLE_TEXTURE2D(_G##i, sampler_BaseMap, wp.xz / _GTile##i).rgb * _GTint##i.rgb * (w)
    float4 w1 = input.color, w2 = input.texCoord1; float gs = dot(w1, 1) + dot(w2, 1);
    float3 ground = G(0, w1.x) + G(1, w1.y) + G(2, w1.z) + G(3, w1.w) + G(4, w2.x) + G(5, w2.y) + G(6, w2.z) + G(7, w2.w);
    ground /= max(gs, 1e-4);
    float gw = saturate(gs) * smoothstep(0.45, 0.75, n.y);
    albedo = lerp(albedo, ground, gw);
    nrm = normalize(lerp(nrm, n, gw * 0.7));
#endif
    DFFillSurface(input, V, posInput, albedo, nrm, _Smoothness, _Metallic, surfaceData, builtinData);
}
#endif

#ifdef DF_ROCK_DETAIL
TEXTURE2D(_BaseMap); SAMPLER(sampler_BaseMap);
TEXTURE2D(_DetailMap); SAMPLER(sampler_DetailMap);
TEXTURE2D(_DetailNormal); SAMPLER(sampler_DetailNormal);
CBUFFER_START(UnityPerMaterial)
    float4 _BaseMap_ST; float4 _BaseColor; float _DetailMean; float _DetailStrength; float _BumpScale; float _Tile; float _Smoothness; float _Cutoff;
CBUFFER_END

void GetSurfaceAndBuiltinData(FragInputs input, float3 V, inout PositionInputs posInput, out SurfaceData surfaceData, out BuiltinData builtinData RAY_TRACING_OPTIONAL_PARAMETERS)
{
    float4 df = SAMPLE_TEXTURE2D(_BaseMap, sampler_BaseMap, input.texCoord0.xy * _BaseMap_ST.xy + _BaseMap_ST.zw) * _BaseColor;
    clip(df.a - _Cutoff);
    float3 wp = GetAbsolutePositionWS(input.positionRWS);
    float3 n = normalize(input.tangentToWorld[2]);
    float3 bw = pow(abs(n), 4); bw /= (bw.x + bw.y + bw.z);
    float3 detail = DFTri(TEXTURE2D_ARGS(_DetailMap, sampler_DetailMap), wp, bw, _Tile) / max(_DetailMean, 0.05);
    float3 albedo = df.rgb * lerp(1, detail, _DetailStrength);
    float3 nrm = DFTriNormal(TEXTURE2D_ARGS(_DetailNormal, sampler_DetailNormal), _BumpScale, wp, n, bw, _Tile);
    DFFillSurface(input, V, posInput, albedo, nrm, _Smoothness, 0, surfaceData, builtinData);
}
#endif
