// v1.2 UI overlay: the client's UI image (premultiplied alpha, gamma-space colour, rows top-down = flipped for Unity UVs)
// composited over the final Unity picture. Used by MirrorUiOverlay's screen-space-overlay RawImage and by the edit-mode test
// (Graphics.Blit onto the rendered frame). In a linear-space project it reproduces the client's gamma-space blending (see frag),
// so opaque UI pixels end up with exactly the client's bytes and translucent panels darken the world as in the classic client.
Shader "DFMirror/UIOverlay"
{
    Properties
    {
        _MainTex ("Client UI (premultiplied BGRA)", 2D) = "black" {}
        _FlipY ("Flip Y (rows top-down)", Float) = 1
    }
    SubShader
    {
        Tags { "Queue" = "Overlay" "RenderType" = "Transparent" "IgnoreProjector" = "True" "PreviewType" = "Plane" }
        Pass
        {
            Cull Off ZWrite Off ZTest Always
            Blend One OneMinusSrcAlpha
            CGPROGRAM
            #pragma vertex vert
            #pragma fragment frag
            #include "UnityCG.cginc"
            sampler2D _MainTex;
            float _FlipY;
            struct appdata { float4 vertex : POSITION; float2 uv : TEXCOORD0; float4 color : COLOR; };
            struct v2f { float4 pos : SV_POSITION; float2 uv : TEXCOORD0; };
            v2f vert(appdata v)
            {
                v2f o;
                o.pos = UnityObjectToClipPos(v.vertex);
                o.uv = float2(v.uv.x, _FlipY > 0.5 ? 1 - v.uv.y : v.uv.y);
                return o;
            }
            float4 frag(v2f i) : SV_Target
            {
                float4 c = tex2D(_MainTex, i.uv);
                float3 rgb = c.rgb;
                float a = c.a;
            #ifndef UNITY_COLORSPACE_GAMMA
                // The client blends its UI in gamma space; the back buffer blends in linear light. Matching the classic look:
                // colour term = linear(premultiplied gamma colour) (exact over black), and the world is attenuated by
                // (1-a)^2.2 (exact for a black panel: linear(w*(1-a)) = linear(w)*(1-a)^2.2). Opaque / transparent pixels are exact.
                rgb = GammaToLinearSpace(saturate(rgb));
                a = 1 - pow(saturate(1 - a), 2.2);
            #endif
                return float4(rgb, a);
            }
            ENDCG
        }
    }
}
