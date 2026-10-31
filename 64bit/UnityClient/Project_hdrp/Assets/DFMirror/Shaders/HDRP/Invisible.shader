// Draws nothing (HDRP pass 3): the flame submeshes of the world props keep their renderer but are drawn separately by
// MirrorHdFlames (Graphics.RenderMesh on the flame layer), so the prop's own submesh gets this material - every vertex is
// clipped away in the vertex stage, no fragments are rasterised.
Shader "DFMirror/HDRP/Invisible"
{
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" "RenderType" = "Transparent" "Queue" = "Transparent" }
        Pass
        {
            Name "DFInvisible"
            Tags { "LightMode" = "ForwardOnly" }
            Cull Off ZWrite Off ZTest Always ColorMask 0
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment frag
            #pragma target 4.5
            float4 vert(float3 positionOS : POSITION) : SV_POSITION { return float4(0, 0, -2, 1); }   // outside the clip volume
            float4 frag() : SV_Target { return 0; }
            ENDHLSL
        }
    }
    FallBack Off
}
