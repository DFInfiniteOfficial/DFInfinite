// HDRP twin of MirrorCamera's URP overlay camera for the v1.4 first-person layer (hands / held weapon), 2026-10-28 HDRP port.
// HDRP has no camera stacking: a global CustomPassVolume (before post-processing) clears the depth buffer and draws only the
// layer from the (disabled) layer camera's view - same pose, FOV and far plane, near 0.01 - into the main camera's buffers,
// so the hands never clip into walls and get the same post-processing as the world. Stubs without DF_HDRP.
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
        protected override bool executeInSceneView => false;
        protected override void Execute(CustomPassContext ctx)
        {
            if (!view || !main || ctx.hdCamera.camera != main) return;
            CoreUtils.SetRenderTarget(ctx.cmd, ctx.cameraColorBuffer, ctx.cameraDepthBuffer, ClearFlag.Depth);
            CustomPassUtils.RenderFromCamera(ctx, view, ctx.cameraColorBuffer, ctx.cameraDepthBuffer, ClearFlag.None, mask);
        }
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
