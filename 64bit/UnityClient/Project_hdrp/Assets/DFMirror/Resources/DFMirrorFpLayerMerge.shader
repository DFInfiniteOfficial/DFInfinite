// First-person layer merge (HDRP, 2026-11-01, DLSS / FSR 2 pass): fullscreen helper passes of MirrorHdFpLayer. The hands /
// held weapon (layer 26) are drawn after a depth clear and mark their pixels with stencil UserBit0 (64); then
//   0 RestoreWorldDepth  - where the hands are NOT: the world depth back from the depth pyramid (_CameraDepthTexture), so
//                          DLSS / FSR 2 / TAA(U), fog, DOF and the after-post passes still see the world's depth there;
//   1 HandsAtNear        - where the hands are: depth = the near plane (the hands are always the nearest thing; their own
//                          near-0.01 depth is another encoding than the world's and would lose the upscalers' closest-depth
//                          dilation at their edges);
//   2 ZeroMotion         - where the hands are: motion vector 0 (they move with the camera), so the temporal upscalers do
//                          not reproject them with the world's camera motion (no smear / ghost when turning).
// In Resources so the player keeps it (Resources.Load<Shader>("DFMirrorFpLayerMerge")).
Shader "Hidden/DFMirror/HDRP/FpLayerMerge"
{
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" }
        HLSLINCLUDE
        #pragma target 4.5
        #pragma only_renderers d3d11 vulkan
        #include "Packages/com.unity.render-pipelines.high-definition/Runtime/RenderPipeline/RenderPass/CustomPass/CustomPassCommon.hlsl"
        float FragWorldDepth(Varyings v) : SV_Depth { return LoadCameraDepth(uint2(v.positionCS.xy)); }
        float FragNear(Varyings v) : SV_Depth { return UNITY_NEAR_CLIP_VALUE; }
        float4 FragZeroMotion(Varyings v) : SV_Target { return 0; }
        ENDHLSL
        Pass
        {
            Name "RestoreWorldDepth"
            Cull Off ZWrite On ZTest Always ColorMask 0
            Stencil { Ref 64 ReadMask 64 Comp NotEqual Pass Keep }
            HLSLPROGRAM
            #pragma vertex Vert
            #pragma fragment FragWorldDepth
            ENDHLSL
        }
        Pass
        {
            Name "HandsAtNear"
            Cull Off ZWrite On ZTest Always ColorMask 0
            Stencil { Ref 64 ReadMask 64 Comp Equal Pass Keep }
            HLSLPROGRAM
            #pragma vertex Vert
            #pragma fragment FragNear
            ENDHLSL
        }
        Pass
        {
            Name "ZeroMotion"
            Cull Off ZWrite Off ZTest Always
            Stencil { Ref 64 ReadMask 64 Comp Equal Pass Keep }
            HLSLPROGRAM
            #pragma vertex Vert
            #pragma fragment FragZeroMotion
            ENDHLSL
        }
    }
    FallBack Off
}
