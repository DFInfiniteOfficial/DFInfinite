// HDRP twin of MirrorCamera's URP overlay camera for the v1.4 first-person layer (hands / held weapon), 2026-10-28 HDRP port.
// HDRP has no camera stacking: a global CustomPassVolume (before post-processing) draws only the layer from the (disabled)
// layer camera's view - same pose, FOV and far plane, near 0.01 - into the main camera's buffers, after a depth clear, so the
// hands never clip into walls and get the same post-processing as the world. Stubs without DF_HDRP.
// 2026-11-01 (DLSS / FSR 2): the pass runs before the temporal upscalers (DLSS, FSR 2, TAA upscale, TAA), which read depth,
// motion vectors and the camera jitter, so it now
//   - draws the hands with the MAIN camera's jitter (the layer camera's near-0.01 projection, offset by the main camera's TAA /
//     upscaler jitter of this frame): the hands accumulate like the world instead of shimmering against it;
//   - marks the hand pixels with stencil UserBit0 and, after them, restores the world depth everywhere else (from the depth
//     pyramid; the depth clear no longer leaves far-plane depth around the hands), puts the hand pixels at the near plane and
//     writes motion vector 0 for them (they move with the camera) - Resources/DFMirrorFpLayerMerge.shader. No smear / ghost
//     on the hands when the view turns. Without the shader (old build) it falls back to the old clear + draw.
using UnityEngine;
#if DF_HDRP
using UnityEngine.Rendering;
using UnityEngine.Rendering.HighDefinition;
#endif

public static class MirrorHdFpLayer
{
#if DF_HDRP
    class Pass : CustomPass
    {
        public Camera main, view; public int mask;
        Material merge; bool mergeTried;
        protected override bool executeInSceneView => false;

        protected override void Execute(CustomPassContext ctx)
        {
            if (!view || !main || ctx.hdCamera.camera != main) return;
            if (!mergeTried)
            {
                mergeTried = true;
                var sh = Resources.Load<Shader>("DFMirrorFpLayerMerge");
                if (sh && sh.isSupported) merge = CoreUtils.CreateEngineMaterial(sh);
                Debug.Log("[DFMirror] first-person layer: " + (merge ? "world depth kept, main camera jitter, motion vectors 0 (DLSS / FSR 2 / TAA safe)" : "merge shader missing - plain depth clear"));
            }
            var cmd = ctx.cmd;
            CoreUtils.SetRenderTarget(cmd, ctx.cameraColorBuffer, ctx.cameraDepthBuffer);
            cmd.ClearRenderTarget(RTClearFlags.Depth, Color.clear, 1f, 0);   // depth only: HDRP's stencil bits stay
            JitterView(ctx.hdCamera);
            try
            {
                var state = new RenderStateBlock(RenderStateMask.Nothing);
                if (merge)
                {
                    state.mask = RenderStateMask.Stencil;
                    state.stencilReference = (int)UserStencilUsage.UserBit0;
                    state.stencilState = new StencilState(true, 0, (byte)UserStencilUsage.UserBit0, CompareFunction.Always, StencilOp.Replace, StencilOp.Keep, StencilOp.Keep);
                }
                CustomPassUtils.RenderFromCamera(ctx, view, ctx.cameraColorBuffer, ctx.cameraDepthBuffer, ClearFlag.None, mask, overrideRenderState: state);
            }
            finally { view.ResetProjectionMatrix(); }
            if (!merge) return;
            CoreUtils.SetRenderTarget(cmd, ctx.cameraColorBuffer, ctx.cameraDepthBuffer);   // passes 0 / 1: ColorMask 0
            cmd.DrawProcedural(Matrix4x4.identity, merge, 0, MeshTopology.Triangles, 3, 1);   // world depth where no hands
            cmd.DrawProcedural(Matrix4x4.identity, merge, 1, MeshTopology.Triangles, 3, 1);   // hands at the near plane
            if (ctx.cameraMotionVectorsBuffer != null)
            {
                CoreUtils.SetRenderTarget(cmd, ctx.cameraMotionVectorsBuffer, ctx.cameraDepthBuffer);
                cmd.DrawProcedural(Matrix4x4.identity, merge, 2, MeshTopology.Triangles, 3, 1);   // hands: motion vector 0
            }
            CoreUtils.SetRenderTarget(cmd, ctx.cameraColorBuffer, ctx.cameraDepthBuffer);
        }

        /// <summary>The layer camera's own projection (near 0.01, the main camera's FOV / aspect) shifted by the main
        /// camera's jitter of this frame, the same way HDCamera.GetJitteredProjectionMatrix shifts the world's.</summary>
        void JitterView(HDCamera hd)
        {
            view.ResetProjectionMatrix();
            view.aspect = main.aspect;
            var j = hd.taaJitter;
            if ((j.x == 0 && j.y == 0) || hd.actualWidth <= 0 || hd.actualHeight <= 0) return;
            var planes = view.projectionMatrix.decomposeProjection;
            float vert = Mathf.Abs(planes.top) + Mathf.Abs(planes.bottom), horiz = Mathf.Abs(planes.left) + Mathf.Abs(planes.right);
            float dx = j.x * horiz / hd.actualWidth, dy = j.y * vert / hd.actualHeight;
            planes.left += dx; planes.right += dx; planes.top += dy; planes.bottom += dy;
            if (float.IsInfinity(planes.zFar)) planes.zFar = view.farClipPlane;
            view.projectionMatrix = Matrix4x4.Frustum(planes);
        }

        protected override void Cleanup() { CoreUtils.Destroy(merge); merge = null; mergeTried = false; }
    }
    static CustomPassVolume volume; static Pass pass;

    public static void Install(Camera main, Camera layerCam, int layerBit)
    {
        if (!volume)
        {
            var go = new GameObject("DFMirror first-person layer (HDRP custom pass)");
            if (Application.isPlaying) Object.DontDestroyOnLoad(go);
            volume = go.AddComponent<CustomPassVolume>();
            volume.isGlobal = true; volume.injectionPoint = CustomPassInjectionPoint.BeforePostProcess;
            pass = (Pass)volume.AddPassOfType(typeof(Pass));
            pass.name = "First-person layer";
        }
        pass.main = main; pass.view = layerCam; pass.mask = layerBit;
        layerCam.enabled = false;
        // a view only: never its own jitter, dynamic resolution or DLSS / FSR 2 (HDAdditionalCameraData allows them by default)
        var hc = layerCam.GetComponent<HDAdditionalCameraData>() ?? layerCam.gameObject.AddComponent<HDAdditionalCameraData>();
        hc.antialiasing = HDAdditionalCameraData.AntialiasingMode.None;
        hc.allowDynamicResolution = false;
        hc.allowDeepLearningSuperSampling = false;
        hc.allowFidelityFX2SuperResolution = false;
        SetActive(false);
    }
    public static void SetActive(bool on) { if (pass != null) pass.enabled = on; }
    public static bool Active => pass != null && pass.enabled;
#else
    public static void Install(Camera main, Camera layerCam, int layerBit) { }
    public static void SetActive(bool on) { }
    public static bool Active => false;
#endif
}
