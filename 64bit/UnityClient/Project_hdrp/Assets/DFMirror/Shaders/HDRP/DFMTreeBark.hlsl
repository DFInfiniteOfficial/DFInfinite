// DFMirror/HDRP/TreeBark vertex stage (2026-10-31): HDRP/Lit's own vertex modification (vertex displacement), then the tree
// wind bend of DFMTreeWind.hlsl with the bark's copy of its foliage's wind values, so the trunk leans with its needles.
// Included right after HDRP's LitData.hlsl in every pass of TreeBark.shader; TreeBark.shader renames HDRP's
// ApplyVertexModification to DFM_LitApplyVertexModification before LitData, this file puts the real name back (VertMesh.hlsl
// and the motion-vector pass call it afterwards). Every pass (GBuffer, forward, depth, shadows, motion vectors, picking) moves.
#ifndef DFM_TREE_BARK_INCLUDED
#define DFM_TREE_BARK_INCLUDED

#undef ApplyVertexModification
#if !defined(SHADER_STAGE_RAY_TRACING)   // ray tracing has no vertex stage (LitData leaves the mesh modification out there)
float4 _PW_WindGlobals;
float4 _PW_WindGlobalsB;
#include "Assets/DFMirror/Shaders/HDRP/DFMTreeWind.hlsl"

void ApplyVertexModification(AttributesMesh input, float3 normalWS, inout float3 positionRWS, float3 timeParameters)
{
    DFM_LitApplyVertexModification(input, normalWS, positionRWS, timeParameters);
    if (_DFM_TreeBend.w > 0.5 && _DFM_TreeBend.z > 0.5)
    {
        float3 bent = DFM_PWWind(input.positionOS, _PW_WindTreeWidthHeight.xy, _PW_WindTreeFlex.xyz, _PW_WindTreeFrequency.xyz, false, false);
        positionRWS += TransformObjectToWorldDir(bent - input.positionOS, false);
    }
}
#endif

#endif // DFM_TREE_BARK_INCLUDED
