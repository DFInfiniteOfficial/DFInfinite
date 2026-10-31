// DFMirror sky as an HDRP sky type (2026-10-28 HDRP player port). HDRP renders it for the camera background AND for its sky
// cubemap (ambient probe, sky reflections, sky-coloured fog), so the mirror's clouds, sun disc, moons, stars and lightning
// light the scene the way they look. Material = MirrorSky's DFMirror/Sky instance (MirrorSky.SkyMaterial, driven every frame
// by MirrorSky.Apply); its HDRP SubShader has the baking (0) and camera (1) passes. Intensity = the volume's multiplier
// (nits per unit of the URP look, MirrorHd.ApplyEnvironment). Only compiled with DF_HDRP.
#if DF_HDRP
using System;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.HighDefinition;

[VolumeComponentMenu("Sky/DFMirror Sky")]
[SupportedOnRenderPipeline(typeof(HDRenderPipelineAsset))]
[SkyUniqueID(UniqueId)]
public class DFMirrorHdSky : SkySettings
{
    public const int UniqueId = 731;
    public override Type GetSkyRendererType() => typeof(DFMirrorHdSkyRenderer);
    public override int GetHashCode()
    {
        // MirrorSky changes the material every frame (clouds drift, moons, flash); the cubemap follows on updatePeriod (Realtime)
        unchecked { return base.GetHashCode() * 23 + DFMirrorHdSkyRenderer.Version; }
    }
}

public class DFMirrorHdSkyRenderer : SkyRenderer
{
    /// <summary>Bumped by MirrorSky when the sky changed a lot (weather / time jump) so HDRP re-bakes the ambient at once.</summary>
    public static int Version;
    Material fallback;
    readonly MaterialPropertyBlock mpb = new MaterialPropertyBlock();
    static readonly int PixelCoordToViewDirWS = Shader.PropertyToID("_PixelCoordToViewDirWS");
    static readonly int SkyIntensity = Shader.PropertyToID("_SkyIntensity");

    public DFMirrorHdSkyRenderer() { SupportDynamicSunLight = false; }

    public override void Build()
    {
        var tmpl = Resources.Load<Material>("DFMirrorSky");
        fallback = tmpl ? new Material(tmpl) { name = "DFMirror HDRP sky (fallback)" } : null;
        if (fallback) fallback.SetTexture("_NoiseTex", MirrorSky.Noise);
    }

    public override void Cleanup() { if (fallback) CoreUtils.Destroy(fallback); fallback = null; }

    public override void RenderSky(BuiltinSkyParameters builtinParams, bool renderForCubemap, bool renderSunDisk)
    {
        var env = MirrorSky.Active;
        var m = env && env.SkyMaterial ? env.SkyMaterial : fallback;
        if (!m) return;
        m.SetFloat(SkyIntensity, GetSkyIntensity(builtinParams.skySettings, builtinParams.debugSettings));
        mpb.SetMatrix(PixelCoordToViewDirWS, builtinParams.pixelCoordToViewDirMatrix);
        CoreUtils.DrawFullScreen(builtinParams.commandBuffer, m, mpb, renderForCubemap ? 0 : 1);
    }
}
#endif
