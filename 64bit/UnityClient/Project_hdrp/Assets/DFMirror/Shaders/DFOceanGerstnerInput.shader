// DF Ocean Wave Set v1 as a Crest "Animated Waves" input (modern ocean, 2026-10-28): a large quad at the sea level, rendered by
// Crest's top-down LOD camera into its displacement data; every texel gets the shared formula's displacement (x, y, z) at the
// texel's DARKFALL column (Unity world xz + the floating-origin offset). The 16 components (k*dx, k*dz, amp, chop) and the
// per-frame phases (phase0 = phase - omega t mod 2pi, computed on the CPU in double from the mirrored wave time) come from
// MirrorOcean. Own shader; only the input contract (Blend One One, _Crest_Weight) follows Crest's "Add From Texture" input.
Shader "DF/Ocean Gerstner Input"
{
    Properties
    {
        [HideInInspector] _Crest_Version("Version", Integer) = 0
    }
    SubShader
    {
        Blend One One
        ZTest Always
        ZWrite Off
        Cull Off
        Pass
        {
            CGPROGRAM
            #pragma vertex Vert
            #pragma fragment Frag
            #include "UnityCG.cginc"

            CBUFFER_START(CrestPerWaterInput)
            float _Crest_Weight;
            float3 _Crest_DisplacementAtInputPosition;
            CBUFFER_END
            float4 _DFO_K[16];      // k*dx, k*dz, amp, chop
            float4 _DFO_P[16];      // phase0, dx, dz, k
            float4 _DFO_Offset;     // xy = Darkfall - Unity (floating origin) ; z = enabled (1)

            struct Attributes { float3 positionOS : POSITION; };
            struct Varyings { float4 positionCS : SV_POSITION; float2 world : TEXCOORD0; };

            Varyings Vert(Attributes input)
            {
                Varyings o;
                float3 worldPos = mul(unity_ObjectToWorld, float4(input.positionOS, 1.0)).xyz;
                o.positionCS = mul(UNITY_MATRIX_VP, float4(worldPos, 1.0));
                o.world = worldPos.xz;
                return o;
            }

            half4 Frag(Varyings input) : SV_Target
            {
                float2 p = input.world + _DFO_Offset.xy;   // Darkfall column
                float3 d = 0;
                [unroll] for (int i = 0; i < 16; ++i)
                {
                    float th = _DFO_K[i].x * p.x + _DFO_K[i].y * p.y + _DFO_P[i].x;
                    float s, c; sincos(th, s, c);
                    d.y += _DFO_K[i].z * c;
                    d.x -= _DFO_K[i].w * _DFO_P[i].y * s;
                    d.z -= _DFO_K[i].w * _DFO_P[i].z * s;
                }
                return _Crest_Weight * _DFO_Offset.z * half4(d, 0.0);
            }
            ENDCG
        }
    }
}
