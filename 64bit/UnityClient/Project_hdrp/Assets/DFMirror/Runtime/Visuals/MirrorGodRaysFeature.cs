// URP renderer feature for the screen-space light shafts and heat shimmer (2026-10-30 night, visuals2).
// Added to every renderer by DFMirrorEnviroSetup.Setup ("DFMirror God Rays"); does nothing until MirrorGodRays (the per-frame
// driver on the mirror rig) says so, so editor scenes, the classic look (-dfMirrorVisuals off) and dungeons cost nothing.
// Render graph (URP 17): quarter-res mask -> two radial blurs -> additive composite onto the camera colour, before post.
// Heat: a full-res copy with a shimmer offset, then the copy becomes the camera colour (only while heat > 0).
using UnityEngine;
using UnityEngine.Experimental.Rendering;
using UnityEngine.Rendering;
using UnityEngine.Rendering.RenderGraphModule;
using UnityEngine.Rendering.Universal;

public class MirrorGodRaysFeature : ScriptableRendererFeature
{
    /// <summary>Set by MirrorGodRays every frame.</summary>
    public static bool RaysOn, HeatOn;
    /// <summary>Per blur pass: x ray length (0..1 of the way to the sun), y decay.</summary>
    public static Vector4 Blur1 = new Vector4(0.9f, 0.96f, 0, 0), Blur2 = new Vector4(0.25f, 0.9f, 0, 0);
    public static Material Mat;

    Pass pass;

    public override void Create()
    {
        pass = new Pass { renderPassEvent = RenderPassEvent.BeforeRenderingPostProcessing };
    }

    public override void AddRenderPasses(ScriptableRenderer renderer, ref RenderingData renderingData)
    {
        if (!Mat || !(RaysOn || HeatOn)) return;
        var ct = renderingData.cameraData.cameraType;
        if (ct != CameraType.Game) return;
        if (renderingData.cameraData.renderType != CameraRenderType.Base) return;
        pass.ConfigureInput(ScriptableRenderPassInput.Depth);
        renderer.EnqueuePass(pass);
    }

    class Pass : ScriptableRenderPass
    {
        class Data { public TextureHandle src, extra; public Material mat; public int pass; }
        static readonly MaterialPropertyBlock[] blocks = { new MaterialPropertyBlock(), new MaterialPropertyBlock(), new MaterialPropertyBlock(), new MaterialPropertyBlock(), new MaterialPropertyBlock() };
        static readonly int BlitTex = Shader.PropertyToID("_BlitTexture"), BlitSB = Shader.PropertyToID("_BlitScaleBias"), BlurId = Shader.PropertyToID("_DFGR_Blur");
        static readonly ProfilingSampler sampler = new ProfilingSampler("DFMirror God Rays");

        void Draw(RenderGraph rg, string name, TextureHandle src, TextureHandle dst, int shaderPass, int block, TextureHandle depth, Vector4 blur = default)
        {
            using (var b = rg.AddRasterRenderPass<Data>(name, out var d, sampler))
            {
                d.src = src; d.mat = Mat; d.pass = shaderPass; d.extra = TextureHandle.nullHandle;
                b.UseTexture(src, AccessFlags.Read);
                if (depth.IsValid()) b.UseTexture(depth, AccessFlags.Read);
                b.SetRenderAttachment(dst, 0, AccessFlags.Write);
                var mpb = blocks[block];
                b.SetRenderFunc((Data data, RasterGraphContext ctx) =>
                {
                    mpb.Clear();
                    mpb.SetTexture(BlitTex, data.src);
                    mpb.SetVector(BlitSB, new Vector4(1, 1, 0, 0));
                    if (blur.x > 0) mpb.SetVector(BlurId, blur);
                    ctx.cmd.DrawProcedural(Matrix4x4.identity, data.mat, data.pass, MeshTopology.Triangles, 3, 1, mpb);
                });
            }
        }

        public override void RecordRenderGraph(RenderGraph rg, ContextContainer frameData)
        {
            var res = frameData.Get<UniversalResourceData>();
            if (res.isActiveTargetBackBuffer || !res.cameraColor.IsValid()) return;
            var depth = res.cameraDepthTexture;
            if (!depth.IsValid()) return;
            var full = rg.GetTextureDesc(res.cameraColor);

            if (HeatOn)
            {
                var d = full; d.name = "DFMirror heat"; d.clearBuffer = false; d.msaaSamples = MSAASamples.None;
                var dst = rg.CreateTexture(d);
                Draw(rg, "DFMirror Heat", res.activeColorTexture, dst, 3, 4, depth);
                res.cameraColor = dst;
            }
            if (RaysOn)
            {
                var q = full;
                q.width = Mathf.Max(8, full.width / 4); q.height = Mathf.Max(8, full.height / 4);
                q.sizeMode = TextureSizeMode.Explicit;
                q.msaaSamples = MSAASamples.None; q.format = GraphicsFormat.R16_SFloat; q.filterMode = FilterMode.Bilinear;
                q.wrapMode = TextureWrapMode.Clamp; q.clearBuffer = false; q.useMipMap = false;
                q.name = "DFMirror rays A"; var a = rg.CreateTexture(q);
                q.name = "DFMirror rays B"; var bt = rg.CreateTexture(q);
                Draw(rg, "DFMirror Rays Mask", res.activeColorTexture, a, 0, 0, depth);
                Draw(rg, "DFMirror Rays Blur 1", a, bt, 1, 1, TextureHandle.nullHandle, Blur1);   // long
                Draw(rg, "DFMirror Rays Blur 2", bt, a, 1, 2, TextureHandle.nullHandle, Blur2);   // short: smooths the steps
                Draw(rg, "DFMirror Rays Composite", a, res.activeColorTexture, 2, 3, depth);
            }
        }
    }
}
