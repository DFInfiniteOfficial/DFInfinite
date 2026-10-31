// Crest 5 flow input for the Darkfall rivers (2026-10-31, MirrorHdWater). Drawn by a Crest FlowLodInput (Renderer mode) from a
// copy of a river's own water mesh: TEXCOORD1 = the horizontal flow velocity in world x / z (m/s), measured from the original
// river shader's scroll (Water_river.teq: v - frac(TOTAL_TIME * 0.07); waterfall.teq: 1.0 uv/s) and the mesh's uv layout, so the
// water moves the way and at the speed the original texture moved. COLOR.a = feather (0 at the banks, 1 inside). Writes
// velocity only: no water height, no waves, no gameplay effect. Same input layout as Crest's own "Fixed Direction" flow input.
Shader "Crest/Inputs/Flow/DFMirror River Mesh"
{
    Properties
    {
        _Crest_Strength("Strength", Float) = 1.0

        [HideInInspector]
        _Crest_Version("Version", Integer) = 0
    }

    SubShader
    {
        ZTest Always
        ZWrite Off

        Pass
        {
            CGPROGRAM
            #pragma vertex Vert
            #pragma fragment Frag

            #include "UnityCG.cginc"

            CBUFFER_START(CrestPerWaterInput)
            float _Crest_Strength;
            float3 _Crest_DisplacementAtInputPosition;
            half _Crest_Weight;
            CBUFFER_END

            struct Attributes
            {
                float3 positionOS : POSITION;
                float2 flow : TEXCOORD1;
                float4 col : COLOR0;
            };

            struct Varyings
            {
                float4 positionCS : SV_POSITION;
                float2 vel : TEXCOORD0;
            };

            Varyings Vert(Attributes input)
            {
                Varyings o;
                float3 worldPos = mul(unity_ObjectToWorld, float4(input.positionOS, 1.0)).xyz;
                worldPos.xz -= _Crest_DisplacementAtInputPosition.xz;
                o.positionCS = mul(UNITY_MATRIX_VP, float4(worldPos, 1.0));
                o.vel = input.flow * _Crest_Strength * input.col.a;
                return o;
            }

            float4 Frag(Varyings input) : SV_Target
            {
                return float4(input.vel * _Crest_Weight, 0.0, 0.0);
            }
            ENDCG
        }
    }
}
