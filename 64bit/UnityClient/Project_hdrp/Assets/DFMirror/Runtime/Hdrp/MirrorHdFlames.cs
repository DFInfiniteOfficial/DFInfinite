// Darkfall flame submeshes as animated flame sheets in the HDRP client (2026-10-30 HDRP pass 3).
// Root cause of the owner's "flat orange checkered rectangles" on the burning trees (and every torch / brazier / campfire of
// the world tiles): the props' flame submesh carries a 4x4 texture-animation atlas (particle_fire_16_f16, shader
// shader_textureanim_16f); the world generator put one static frame on an HDRP/Lit material (window-glow treatment), and the
// HDRP conversion dropped the frame scale, so the whole 16-frame atlas showed as a checkered card. MirrorFlameLights already
// finds every flame submesh (texture name particle_* + fire / candle / lantern / flame) in the loaded tiles and mirrored
// parts. Here that submesh gets an invisible material on the prop and is drawn again each frame with Graphics.RenderMesh on
// the flame layer with DFMirror/HDRP/FlameSheet (atlas playback with frame blending, self-lit in nits that follow the
// daylight, additive, soft-faded, fogged). Why a separate draw on its own layer: the camera-following reflection probe
// (MirrorHd.CameraProbe) renders with another exposure, and the sheets' nits whited its cubemap out - lakes and the sea
// reflected a white sky (p3b/p3c shots). The probe skips the flame layer.
// DFMirrorVisuals.ini: hdrp_flames (switch), hdrp_flame_brightness (scale). HDRP only.
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.Rendering;

public static class MirrorHdFlames
{
    /// <summary>Layer of the flame sheets and auroras: drawn by the main camera, skipped by the camera reflection probe.</summary>
    public const int FlameLayer = 26;
    public const float DrawDistance = 260f;
    struct Entry { public Renderer r; public MeshFilter mf; public int sub; public Material mat; public MirrorFlameLights.Kind kind; public MaterialPropertyBlock props; }
    static readonly int UvModeId = Shader.PropertyToID("_UvMode");
    static readonly List<Entry> entries = new List<Entry>();
    static readonly Dictionary<Material, Material> flameOf = new Dictionary<Material, Material>();
    static Shader shader, invisibleShader; static Material invisible; static bool tried; static bool? on;
    static readonly int NitsId = Shader.PropertyToID("_DFFlameNits");
    static readonly int[] TexIds = { Shader.PropertyToID("_BaseColorMap"), Shader.PropertyToID("_BaseMap"), Shader.PropertyToID("_MainTex"), Shader.PropertyToID("_UnlitColorMap"), Shader.PropertyToID("_EmissiveColorMap") };
    static readonly HashSet<string> logged = new HashSet<string>();
    public static int Swapped { get; private set; }
    public static int Drawn { get; private set; }

    public static bool On
    {
        get
        {
            if (on == null) on = MirrorHd.On && MirrorVisualSettings.On("hdrp_flames") && !MirrorArgs.Has("-dfMirrorNoFlameSheets");
            return on.Value;
        }
    }

    static void Ensure()
    {
        if (tried) return; tried = true;
        var refs = MirrorVisualAssets.Get();
        shader = refs && refs.flameSheet ? refs.flameSheet.shader : Shader.Find("DFMirror/HDRP/FlameSheet"); if (!shader) Debug.LogWarning("[DFMirror] flame sheets: shader DFMirror/HDRP/FlameSheet missing");
        invisibleShader = refs && refs.invisible ? refs.invisible.shader : Shader.Find("DFMirror/HDRP/Invisible"); if (invisibleShader) invisible = new Material(invisibleShader) { name = "dfm invisible (flame submesh)" };
    }

    /// <summary>The flame-sheet material for a Darkfall flame material (null = none: no texture / shader missing).</summary>
    public static Material For(Material src, MirrorFlameLights.Kind kind)
    {
        if (!src) return null;
        if (flameOf.TryGetValue(src, out var m)) return m;
        Ensure();
        Texture t = null;
        foreach (var id in TexIds) if (src.HasProperty(id)) { t = src.GetTexture(id); if (t) break; }
        if (!shader || !t) { flameOf[src] = null; return null; }
        m = new Material(shader) { name = src.name + " (flame sheet)" };
        m.SetTexture("_MainTex", t);
        // atlas: <tex>_f16 = 4x4 (16 frames), _f64 = 8x8, _f4 = 2x2; Darkfall plays them at ~16 fps
        string n = t.name.ToLowerInvariant();
        float side = n.EndsWith("_f64") || n.Contains("_f64_") ? 8 : n.EndsWith("_f4") || n.Contains("_f4_") ? 2 : 4;
        m.SetFloat("_Frames", side); m.SetFloat("_Fps", side == 2 ? 8 : 16);
        m.SetFloat("_Flicker", kind == MirrorFlameLights.Kind.Fire ? 0.12f : 0.05f);
        m.SetFloat("_SoftFade", kind == MirrorFlameLights.Kind.Fire ? 0.12f : 0.04f);
        flameOf[src] = m;
        return m;
    }

    /// <summary>Register a flame submesh (called by MirrorFlameLights.RegisterRenderer, HDRP only): the prop's submesh goes
    /// invisible, the sheet is drawn by Draw().</summary>
    public static void Apply(Renderer r, List<Material> mats, int index, MirrorFlameLights.Kind kind)
    {
        if (!On || !r || index < 0 || index >= mats.Count) return;
        var src = mats[index]; if (!src || src == invisible) return;
        var mr = r as MeshRenderer; var mf = r.GetComponent<MeshFilter>();
        if (!mr || !mf || !mf.sharedMesh) return;
        var fm = For(src, kind); if (!fm || !invisible) return;
        var arr = r.sharedMaterials; if (index >= arr.Length) return;
        int sub = r.isPartOfStaticBatch ? mr.subMeshStartIndex + index : index;
        if (sub >= mf.sharedMesh.subMeshCount) return;
        arr[index] = invisible; r.sharedMaterials = arr; mats[index] = invisible;
        // the flame quads' UVs: most props map each quad to ONE atlas cell (the original shader adds the frame offset, uv
        // mode 0); some map the whole atlas onto the quad (mode 1: scale to a cell, then offset). Readable world meshes tell.
        float ext = 0.25f;
        try
        {
            var mesh = mf.sharedMesh;
            if (mesh.isReadable) { var uv = mesh.uv; var tri = mesh.GetTriangles(sub); float u0 = 9, u1 = -9, v0 = 9, v1 = -9; foreach (var ti in tri) if (ti < uv.Length) { u0 = Mathf.Min(u0, uv[ti].x); u1 = Mathf.Max(u1, uv[ti].x); v0 = Mathf.Min(v0, uv[ti].y); v1 = Mathf.Max(v1, uv[ti].y); } ext = Mathf.Max(u1 - u0, v1 - v0); }
        }
        catch (System.Exception) { }
        var props = new MaterialPropertyBlock(); props.SetFloat(UvModeId, ext > 0.6f ? 1f : 0f);
        entries.Add(new Entry { r = r, mf = mf, sub = sub, mat = fm, kind = kind, props = props });
        Swapped++;
        string key = src.name + "|" + (fm.GetTexture("_MainTex") ? fm.GetTexture("_MainTex").name : "?");
        if (logged.Count < 40 && logged.Add(key)) { var tx = fm.GetTexture("_MainTex") as Texture2D; Debug.Log($"[DFMirror] flame sheet: {r.name} sub {sub} uv extent {ext:F2} {key} ({(r.isPartOfStaticBatch ? "static batch" : "own")}, {mf.sharedMesh.subMeshCount} submeshes) texture {(tx ? tx.format.ToString() + " " + tx.graphicsFormat + " " + tx.width + "x" + tx.height + " mips " + tx.mipmapCount + " readable " + tx.isReadable + " cpuAlpha(0.53,0.47) " + CpuAlpha(tx) : "?")}"); }
    }

    /// <summary>Per frame (MirrorHd.ApplyEnvironment): flame brightness in nits (night: a few nits so the flame keeps its orange
    /// edges under the night exposure, the core blooms a little; day: thousands, it reads in sunshine; log-interpolated).</summary>
    public static void SetBrightness(float daylight)
    {
        float k = Mathf.Clamp(MirrorVisualSettings.Float("hdrp_flame_brightness", 1f), 0.1f, 5f);
        float nits = Mathf.Exp(Mathf.Lerp(Mathf.Log(2.2f), Mathf.Log(14000f), Mathf.Clamp01(daylight))) * k;
        if (MirrorHd.DebugFlags != null && MirrorHd.DebugFlags.Contains("+noflames")) nits = 0;   // shot diagnostics
        Shader.SetGlobalFloat(NitsId, nits);
    }

    /// <summary>Per frame: the sheets near the camera are drawn on the flame layer (one RenderMesh per flame submesh).</summary>
    public static void Draw(Camera cam)
    {
        Drawn = 0;
        if (!On || !cam || entries.Count == 0) return;
        if ((cam.cullingMask & (1 << FlameLayer)) == 0) cam.cullingMask |= 1 << FlameLayer;
        var eye = cam.transform.position; float max2 = DrawDistance * DrawDistance; bool dead = false;
        for (int i = 0; i < entries.Count; i++)
        {
            var e = entries[i];
            if (!e.r || !e.mf) { dead = true; continue; }
            if (!e.r.enabled || !e.r.gameObject.activeInHierarchy) continue;
            var b = e.r.bounds;
            if ((b.ClosestPoint(eye) - eye).sqrMagnitude > max2) continue;
            var mesh = e.mf.sharedMesh; if (!mesh) continue;
            var rp = new RenderParams(e.mat) { layer = FlameLayer, shadowCastingMode = ShadowCastingMode.Off, receiveShadows = false, worldBounds = b, lightProbeUsage = LightProbeUsage.Off, reflectionProbeUsage = ReflectionProbeUsage.Off, renderingLayerMask = uint.MaxValue, matProps = e.props };
            Graphics.RenderMesh(rp, mesh, e.sub, e.r.isPartOfStaticBatch ? Matrix4x4.identity : e.r.localToWorldMatrix);
            Drawn++;
        }
        if (dead) entries.RemoveAll(x => !x.r || !x.mf);
    }

    static string CpuAlpha(Texture2D t) { try { var c = t.GetPixelBilinear(0.53f, 0.47f); return $"{c.a:F2} rgb {c.r:F2},{c.g:F2},{c.b:F2}"; } catch (System.Exception e) { return "n/a " + e.GetType().Name; } }
    public static void Reset() { flameOf.Clear(); entries.Clear(); Swapped = 0; on = null; }
}
