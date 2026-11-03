// Editor render test of the HDRP upscalers (2026-11-01, DLSS "magnified world" bug). Dynamic resolution only runs in play
// mode, so both entries enter play mode in batch (no -quit) and render one frame per editor update:
//   -executeMethod DFMirrorUpscaleTest.Run -dfMirrorOff      a bare scene (red sphere on a grey plane)
//   -executeMethod DFMirrorUpscaleTest.RunWorld -dfMirrorFake -dfNoMirrorGraphics -dfMirrorName Local\DF64UnityMirror_v1_<private>
//       [-dfUpscaleBisect]  DFMirror_World with the whole rig on a fake client, the owner's settings (ultra ...), 2560x1440,
//       frozen camera, a red marker 6 m in front of it; -dfUpscaleBisect applies the owner's settings one key at a time
// Steps: native 100 %, TAAU 67 %, DLSS / FSR 2 quality (switched like the owner did, first-person pass on / off). The marker is
// found as the difference between the frame with and without it; its centre / size must stay the same for every upscaler
// -> "[DFMirrorUpscale] ..." log lines + Screenshots\hdrp_player\upscale_[world_]<step>.png.
#if DF_HDRP
using System.Collections.Generic;
using System.IO;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering.HighDefinition;

[InitializeOnLoad]
public static class DFMirrorUpscaleTest
{
    static string Out => DFPaths.Combine(DFPaths.Screenshots, "hdrp_player");
    static int W = 1920, H = 1080;
    const string Flag = "DFMirrorUpscaleTest.run", WorldFlag = "DFMirrorUpscaleTest.world";
    static DFMirrorUpscaleTest() { EditorApplication.playModeStateChanged += st => { if (st == PlayModeStateChange.EnteredPlayMode && SessionState.GetBool(Flag, false)) { tick = 0; EditorApplication.update += Tick; } }; }

    /// <summary>Batch entry (no -quit): DRS (and so DLSS / FSR 2 / TAAU at scale) only runs in play mode, so the renders are
    /// done there, one camera render per editor update.</summary>
    public static void Run()
    {
        Directory.CreateDirectory(Out);
        EditorSettings.asyncShaderCompilation = false; ShaderUtil.allowAsyncCompilation = false;
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        SessionState.SetBool(Flag, true); SessionState.SetBool(WorldFlag, false);
        EditorApplication.EnterPlaymode();
    }

    /// <summary>The same steps in DFMirror_World with the whole mirror rig (sky, Crest, weather, effects, custom passes) on a
    /// fake client (needs -dfMirrorFake and a PRIVATE -dfMirrorName); a red marker sphere hangs 6 m in front of the camera.</summary>
    public static void RunWorld()
    {
        var name = MirrorArgs.Get("-dfMirrorName");
        if (!MirrorArgs.Has("-dfMirrorFake") || string.IsNullOrEmpty(name) || name == DFMirror.MirrorProtocol.MappingName)
        { Debug.LogError("[DFMirrorUpscale] RunWorld needs -dfMirrorFake and a private -dfMirrorName"); EditorApplication.Exit(2); return; }
        Directory.CreateDirectory(Out);
        EditorSceneManager.OpenScene(DFMirrorWorld.MirrorWorldScene, OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        SessionState.SetBool(Flag, true); SessionState.SetBool(WorldFlag, true);
        EditorApplication.EnterPlaymode();
    }
    const int WorldWarmup = 900;
    const string OwnerSettings = "hdrp_preset = ultra|shadow_quality = ultra|shadow_distance = 875|volumetric_fog = 1|volumetric_quality = high|" +
        "volumetric_clouds = 1|cloud_quality = quality|ssr = 1|ssao = 1|contact_shadows = 0|view_distance = 200|detail_distance = 150|" +
        "vegetation_density = 100|lod_bias = 4.0|effects_intensity = 120|ground_weather_layer = 1|footprints = 1|god_rays = 1|motion_blur = 0|" +
        "depth_of_field = 1|vsync = 0|fps_cap = 0|gamma = 1.0|upscaler_sharpness = 52";
    static readonly (string name, string up, int scale)[] Steps =
    {
        ("native", "taau", 100), ("taau67", "taau", 67), ("native2", "taau", 100),
        ("dlss", "dlss", 100), ("fsr2", "fsr2", 100), ("fsr1_100", "fsr1", 100), ("taau100", "taau", 100), ("dlss_again", "dlss", 100),
        ("fsr2_again", "fsr2", 100), ("taau67_again", "taau", 67), ("native_end", "taau", 100),
    };
    // world run: the owner's settings (ultra, view x2, SMAA ...) and the first-person layer custom pass on / off
    static readonly (string name, string up, int scale)[] WorldSteps =
    {
        ("native", "taau", 100), ("dlss", "dlss", 100), ("dlss_fp", "dlss", 100), ("native_fp", "taau", 100), ("taau67_fp", "taau", 67),
        ("fsr2_fp", "fsr2", 100), ("dlss_fp2", "dlss", 100), ("dlss_nofp", "dlss", 100), ("taau67", "taau", 67), ("native_end", "taau", 100),
    };
    const int FramesPerStep = 52, MarkerOffAt = 36;
    static (string name, string up, int scale)[] bisect;
    static (string name, string up, int scale)[] BisectSteps()
    {
        if (bisect != null) return bisect;
        var l = new List<(string, string, int)> { ("native_none", "taau", 100), ("dlss_none", "dlss", 100) };
        foreach (var kv in MirrorGraphics.Parse(OwnerSettings.Replace('|', (char)10))) if (kv.Key != "hdrp_preset") l.Add(("dlss_only_" + kv.Key, "dlss", 100));
        l.Add(("dlss_only_hdrp_preset", "dlss", 100)); l.Add(("dlss_all", "dlss", 100));
        return bisect = l.ToArray();
    }
    static int tick; static Camera cam; static RenderTexture rt; static GameObject marker; static Color32[] withMarker;

    static void Tick()
    {
        try
        {
            bool world = SessionState.GetBool(WorldFlag, false);
            if (world && tick < WorldWarmup) { if (tick == WorldWarmup - 1) BuildWorld(); tick++; return; }
            if (!world && tick == 0) Build();
            int t = world ? tick - WorldWarmup : tick;
            int step = t / FramesPerStep, f = t % FramesPerStep;
            var steps = world ? (MirrorArgs.Has("-dfUpscaleBisect") ? BisectSteps() : WorldSteps) : Steps;
            if (step >= steps.Length) { Finish(0); return; }
            var st = steps[step];
            if (f == 0)
            {
                var set = new Dictionary<string, string>(System.StringComparer.OrdinalIgnoreCase);
                if (world) foreach (var kv in MirrorGraphics.Parse(OwnerSettings.Replace('|', (char)10)))
                    if (!MirrorArgs.Has("-dfUpscaleBisect") || st.name == "dlss_all" || st.name == "dlss_only_" + kv.Key) set[kv.Key] = kv.Value;
                set["upscaler"] = st.up; set["upscaler_quality"] = "quality"; set["render_scale"] = st.scale.ToString(); set["aa"] = "smaa";
                MirrorGraphics.Apply(set);
            }
            if (world) MirrorHdFpLayer.SetActive(st.name.Contains("_fp"));
            if (marker) marker.SetActive(f < MarkerOffAt);
            cam.Render();
            if (f == MarkerOffAt - 1) withMarker = Grab(st.name);
            if (f == FramesPerStep - 1) Measure(st.name, st.up, st.scale);
            tick++;
        }
        catch (System.Exception e) { Debug.LogException(e); Finish(1); }
    }

    static void Finish(int code)
    {
        EditorApplication.update -= Tick; SessionState.EraseBool(Flag); SessionState.EraseBool(WorldFlag);
        Debug.Log("[DFMirrorUpscale] done");
        EditorApplication.Exit(code);
    }

    static void BuildWorld()
    {
        cam = Camera.main;
        if (!cam) throw new System.Exception("no main camera after the warm-up");
        W = 2560; H = 1440;
        var blue = new Material(Shader.Find("HDRP/Unlit")); blue.SetColor("_UnlitColor", new Color(0f, 0.2f, 4f));
        var fp = GameObject.CreatePrimitive(PrimitiveType.Cube); Object.DestroyImmediate(fp.GetComponent<Collider>());
        fp.layer = MirrorActors.FirstPersonUnityLayer; fp.transform.SetParent(cam.transform, false);
        fp.transform.localPosition = new Vector3(0.6f, -0.35f, 1.2f); fp.transform.localScale = Vector3.one * 0.15f; fp.GetComponent<Renderer>().sharedMaterial = blue;
        var em = new Material(Shader.Find("HDRP/Unlit")); em.SetColor("_UnlitColor", new Color(1.5f, 0f, 0f));
        var s = GameObject.CreatePrimitive(PrimitiveType.Sphere); Object.DestroyImmediate(s.GetComponent<Collider>());
        s.transform.SetParent(cam.transform, false); s.transform.localPosition = new Vector3(0, 0, 6); s.transform.localScale = Vector3.one * 1.2f;
        s.GetComponent<Renderer>().sharedMaterial = em; marker = s;
        var mc = cam.GetComponent<MirrorCamera>(); if (mc) mc.enabled = false;   // frozen pose: the marker on / off difference is the marker only
        rt = new RenderTexture(W, H, 24, RenderTextureFormat.ARGB32);
        cam.targetTexture = rt;
        Debug.Log($"[DFMirrorUpscale] world camera {cam.name} at {cam.transform.position}, fov {cam.fieldOfView:F1}, near {cam.nearClipPlane:F2}");
    }

    static void Build()
    {
        var sunGo = new GameObject("sun"); var sun = sunGo.AddComponent<Light>(); sun.type = LightType.Directional; sunGo.AddComponent<HDAdditionalLightData>();
        sunGo.transform.rotation = Quaternion.Euler(50, 30, 0);
        var camGo = new GameObject("cam") { tag = "MainCamera" }; cam = camGo.AddComponent<Camera>(); camGo.AddComponent<HDAdditionalCameraData>();
        cam.transform.position = new Vector3(0, 1, -8); cam.transform.LookAt(new Vector3(0, 1, 0)); cam.fieldOfView = 55; cam.farClipPlane = 1000;
        var ground = GameObject.CreatePrimitive(PrimitiveType.Plane); ground.transform.localScale = Vector3.one * 6;
        var gm = new Material(Shader.Find("HDRP/Lit")); gm.SetColor("_BaseColor", new Color(0.3f, 0.3f, 0.3f)); ground.GetComponent<Renderer>().sharedMaterial = gm;
        var em = new Material(Shader.Find("HDRP/Unlit")); em.SetColor("_UnlitColor", new Color(1f, 0f, 0f));
        var s = GameObject.CreatePrimitive(PrimitiveType.Sphere); s.transform.position = new Vector3(0, 1, 0); s.transform.localScale = Vector3.one * 2;
        s.GetComponent<Renderer>().sharedMaterial = em; marker = s;
        rt = new RenderTexture(W, H, 24, RenderTextureFormat.ARGB32);
        cam.targetTexture = rt;
        if (MirrorArgs.Has("-dfUpscaleFlip")) camGo.GetComponent<HDAdditionalCameraData>().flipYMode = HDAdditionalCameraData.FlipYMode.ForceFlipY;
    }

    static Color32[] Grab(string name)
    {
        var prev = RenderTexture.active; RenderTexture.active = rt;
        var tex = new Texture2D(W, H, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, W, H), 0, 0); tex.Apply();
        RenderTexture.active = prev;
        if (name != null) File.WriteAllBytes(Path.Combine(Out, $"upscale_{(SessionState.GetBool(WorldFlag, false) ? "world_" : "")}{name}.png"), tex.EncodeToPNG());
        var px = tex.GetPixels32(); Object.DestroyImmediate(tex); return px;
    }

    /// <summary>The marker's screen box = where the frame with the marker differs strongly from the same frame without it.</summary>
    static void Measure(string name, string up, int scale)
    {
        var without = Grab(null); int x0 = W, x1 = -1, y0 = H, y1 = -1, n = 0;
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++)
        {
            int i = y * W + x; var a = withMarker[i]; var b = without[i];
            if (a.r - b.r < 90 || a.r < a.g + 60 || a.r < a.b + 60) continue;   // the red marker is there, not in the frame without it
            n++; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
        }
        var hd = HDCamera.GetOrCreate(cam);
        Debug.Log($"[DFMirrorUpscale] {name}: {up} {scale} % (used {MirrorGraphics.UpscalerUsed}), render {hd.actualWidth}x{hd.actualHeight} of {W}x{H}: marker centre ({(x0 + x1) / 2f:F0}, {H - 1 - (y0 + y1) / 2f:F0}) size {x1 - x0 + 1}x{y1 - y0 + 1} ({n} px; expected centre ({W / 2}, {H / 2}))");
    }
}
#endif
