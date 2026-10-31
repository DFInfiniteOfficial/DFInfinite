// DFMirror tree wind (2026-10-31, HDRP client): one vertex wind for the whole tree, so trunks bend WITH their needles / leaves.
// Gaia's foliage graph (PW_Foliage_ShaderGraph_HDRP: needles, leaves, branches, impostor cards) moves its vertices with
// WindCalculations (PW_GeneralWindHDRP.cginc): a trunk lean (height^2 x gust x flex.x), a branch flex and, on alpha-tested leaves,
// a fast flutter. The pine / spruce / sequoia / long-pine barks came over from URP as HDRP/Lit (no vertex stage), so the needles
// leaned metres downwind in a blizzard while the trunk stood still ("detached foliage").
// This file is that same Gaia function, used by BOTH sides with the same material wind values (_PW_WindTreeFlex / WidthHeight /
// Frequency, copied from the tree's foliage material onto its bark by DFMirrorHdrp.TreeWind) and the same globals
// (_PW_WindGlobals: direction xyz + strength w, _PW_WindGlobalsB.y: wind time, set by MirrorHd.Wind from the weather):
//  - the foliage graph calls it through the patched PW_GeneralWindHDRP.cginc (DFMirrorHdrp.TreeWind writes that stub),
//  - the bark shader DFMirror/HDRP/TreeBark (HDRP/Lit + this vertex bend, DFMTreeBark.hlsl) calls it without the leaf flutter.
// So trunk, branches and needles take exactly the same offset at the same point: low-frequency trunk sway + the leaf flutter.
// _DFM_TreeBend (MirrorHd.Wind, DFMirrorVisuals.ini): x = trunk sway scale (tree_trunk_bend_strength), y = max lean (horizontal
// offset / height above the tree's base, soft cap: tall trees bend, never whip; 0 = no cap), z = 1: barks bend (tree_trunk_bend),
// w = 1: set by the client. w = 0 (never set, or tree_trunk_bend = 0) = Gaia's original wind exactly, barks rigid.
// Vertices at or below the tree's origin never move (the base never slides). Visual only: colliders are not vertex-animated.
#ifndef DFM_TREE_WIND_INCLUDED
#define DFM_TREE_WIND_INCLUDED

float4 _DFM_TreeBend;

// Object-space position in -> bent object-space position out (wind globals and UNITY_MATRIX_M as in Gaia's function).
float3 DFM_PWWind(float3 i_vertexPos, float2 i_widthHeight, float3 i_flex, float3 i_frequency, bool leaf, bool billboard)
{
    float3 o_vertexPos = i_vertexPos;
    bool ctl = _DFM_TreeBend.w > 0.5;
    float trunkScale = ctl ? max(_DFM_TreeBend.x, 0.0) : 1.0;

    float3 worldOffset = UNITY_MATRIX_M._m03_m13_m23 + _WorldSpaceCameraPos;   // grab pos from matrix translation
    float3 nrmObjDistVector = (worldOffset - _WorldSpaceCameraPos) / _PW_WindGlobalsB.x;
    float nrmSqrdDist = 1 - saturate(dot(nrmObjDistVector, nrmObjDistVector));
    nrmSqrdDist *= nrmSqrdDist;

    if (nrmSqrdDist > 0.0f)
    {
        float3 windDir = _PW_WindGlobals.xyz;
        float windMain = _PW_WindGlobals.w;

        // curves for mixing flex by wind main
        float3 flex = i_flex * float3(saturate(windMain * 3), saturate(windMain * 2), 1 - windMain * windMain * 0.5) * windMain * nrmSqrdDist;

        // normalize effects by height scale and reduce effects when object is on its side
        float3 up = float3(0, 1, 0);
        float3 zScaleRotVec = mul((float3x3)UNITY_MATRIX_M, up);
        float3 zScaleRotVecNrm = normalize(zScaleRotVec);
        float xDot = max(dot(zScaleRotVec, zScaleRotVecNrm), 0.4f);
        float upDot = saturate(dot(zScaleRotVecNrm, up));
        i_widthHeight.xy = lerp(i_widthHeight.yy * float2(2, 2), i_widthHeight.xy, upDot * upDot) * xDot;
        flex *= xDot;
        i_frequency *= xDot;

        float3 localWorldPos = mul((float3x3)UNITY_MATRIX_M, i_vertexPos.xyz);
        float3 worldPos = localWorldPos + worldOffset;
        float windTime = -frac(_PW_WindGlobalsB.y * 6.0f) * 6.283185f;

        float3 normLocalWorldPos = localWorldPos / float3(i_widthHeight.x, i_widthHeight.y, i_widthHeight.x);
        float branchdist = dot(normLocalWorldPos.xz, normLocalWorldPos.xz);
        float stemheight = ctl ? max(normLocalWorldPos.y, 0.0) : normLocalWorldPos.y;   // roots / base below the origin stay put

        float lengthA = dot(localWorldPos, localWorldPos);

        // main wind force (low frequency: the wind time + _SinTime)
        float gust = ((sin(windTime + dot(i_frequency.xxx, worldOffset)) * 0.3 + windMain * 0.5) + (_SinTime.y * 0.4 + windMain) * windMain) * (_SinTime.w * 0.3 + 0.7);

        // trunk flex: smooth height^2 curve, zero at the base
        float3 flexTally = 0;
        flexTally.xz = windDir.xz * (stemheight * stemheight * gust * flex.x * trunkScale);

        gust = gust * 0.7 + 0.3;

        // branch flex
        if (!billboard)
            flexTally.xyz += windDir.xyz * stemheight * stemheight * (sin(windTime * 2 + dot(worldPos + flexTally * 0.25, float3(1, 1, 1)) * i_frequency.y) * branchdist * 0.7 + 0.3) * gust * flex.y;

        // soft cap on the lean: horizontal offset <= maxLean x height above the base (tall trees in a blizzard bend, not whip)
        if (ctl && _DFM_TreeBend.y > 0.0)
        {
            float maxD = _DFM_TreeBend.y * max(localWorldPos.y, 0.0);
            float2 h = flexTally.xz;
            flexTally.xz = h * rsqrt(1.0 + dot(h, h) / max(maxD * maxD, 1e-4));
        }

        // normalize flex to maintain tree volume
        float3 vertOffset = localWorldPos + flexTally;
        float flexNorm = saturate(lengthA / max(dot(vertOffset, vertOffset), 1e-6));
        flexTally = vertOffset * flexNorm;
        localWorldPos = flexTally;

        // leaf flutter (alpha-tested leaves / needles only)
        if (leaf && !billboard)
        {
            float leafTime = windTime * 5;
            float3 frequencyOffests = (worldPos + flexTally) * i_frequency.z;
            float3 leafBranchdist = float3(branchdist, branchdist * 0.75f, branchdist);
            float3 leafFlex = (sin(leafTime.xxx + frequencyOffests) * windDir.xyz + windDir.xyz) * leafBranchdist;
            localWorldPos += leafFlex * (stemheight * gust * flex.z) * (flexNorm + 0.5f);
        }

        o_vertexPos = mul((float3x3)UNITY_MATRIX_I_M, localWorldPos.xyz);
    }
    return o_vertexPos;
}

#endif // DFM_TREE_WIND_INCLUDED
