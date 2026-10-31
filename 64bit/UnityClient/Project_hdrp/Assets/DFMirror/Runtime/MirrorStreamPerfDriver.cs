// ROUND2 perf: headless world-streaming soak test (DFMirror_World), only with -dfMirrorStreamTest <outDir> and a PRIVATE
// -dfMirrorName (never Local\DF64UnityMirror_v1). A fake client walks the camera (+Z, 8 m/s, eye-height chase camera, client
// far plane 380 m like the live fogged client) along a scripted ~10 minute path with long jumps between areas, then comes
// back to the first two areas and walks the SAME paths again: if anything accumulates (tiles, renderers, lights, terrains,
// memory) the revisit is slower than the first visit.
// Every Unity frame the main camera is rendered explicitly into a 1600x900 target and GPU-synced (1x1 ReadPixels), so the
// frame time = CPU + GPU of the mirror (batch mode has no screen); pacing off, targetFrameRate unlimited, client = 1 frame
// per Unity frame. Logs per 10 s window and per segment: fps, frame-time p50/p95/p99/max, hitches, loaded tiles, renderers,
// terrains, lights, memory. Output: <outDir>/stream_<label>.txt (+ the Player.log / editor log lines "[DFMirror] STREAMTEST").
using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Text;
using DFMirror;
using UnityEngine;
using UnityEngine.Profiling;

[DefaultExecutionOrder(-2000)]
public class MirrorStreamPerfDriver : MonoBehaviour
{
    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void Init()
    {
        if (MirrorArgs.Get("-dfMirrorStreamTest") == null || FindFirstObjectByType<MirrorStreamPerfDriver>()) return;
        new GameObject("DFMirror Stream Test").AddComponent<MirrorStreamPerfDriver>();
    }

    struct Seg { public string name; public double x, z; public float seconds; public Seg(string n, double x, double z, float s) { name = n; this.x = x; this.z = z; seconds = s; } }

    static string ExportRoot => DFPaths.WorldExport;   // read-only (Darkfall ground heights)
    const double Speed = 8;                                // m/s along +Z
    MirrorFakeWriter writer; string outDir, mapping, label;
    bool writing; double simT; Seg cur; double segStartT;
    readonly StringBuilder report = new StringBuilder();
    RenderTexture rt; Texture2D one; Camera cam;
    readonly List<float> segDt = new List<float>(), winDt = new List<float>(), steadyDt = new List<float>();
    float winStart; bool skipNext; float minutes; bool ablate, frozen;
    public static bool Rendering;

    void Awake()
    {
        outDir = MirrorArgs.Get("-dfMirrorStreamTest");
        mapping = MirrorArgs.Get("-dfMirrorName");
        label = MirrorArgs.Get("-dfMirrorPerfLabel") ?? "run";
        minutes = MirrorArgs.GetFloat("-dfMirrorStreamScale", 1);
        ablate = MirrorArgs.Has("-dfMirrorStreamAblate");
        if (string.IsNullOrEmpty(mapping) || string.Equals(mapping, MirrorProtocol.MappingName, StringComparison.OrdinalIgnoreCase))
        { Debug.LogError("[DFMirror] STREAMTEST needs a private -dfMirrorName"); Finish(2); enabled = false; return; }
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(mapping) { fov = 60, near = 0.3f, far = 380, orbitSeconds = 1e12, radius = 4.5, height = 2.2, lookHeight = 1.6, viewW = 1600, viewH = 900 };
        writer.GroundY = (x, z) => { var g = Ground(x, z); return double.IsNaN(g) ? 250 : g; };
    }

    void OnDestroy() { UnityEngine.Rendering.RenderPipelineManager.endCameraRendering -= OnEndCamera; writer?.Dispose(); writer = null; if (cam) cam.targetTexture = null; if (rt) { rt.Release(); Destroy(rt); } }
    void Start() { if (writer != null) StartCoroutine(Run()); }

    void Update()
    {
        if (!writing) return;
        simT += Time.unscaledDeltaTime;
        if (frozen) { writer.WriteFrame(simT, 13, 0, 0, 0, 0.3f, 6); return; }
        double along = (simT - segStartT) * Speed;
        writer.centerX = cur.x; writer.centerZ = cur.z + along;
        double g = Ground(writer.centerX, writer.centerZ);
        writer.centerY = double.IsNaN(g) ? 250 : g;
        double gc = Ground(writer.centerX, writer.centerZ - writer.radius);
        writer.height = 2.2 + (double.IsNaN(gc) ? 0 : Math.Max(0, gc + 1.5 - (writer.centerY + 2.2)));
        writer.WriteFrame(simT, 13, 0, 0, 0, 0.3f, 6);
    }

    // after everything else (MirrorPerf 1100, camera, actors, effects): render + GPU sync = one mirror frame
    // The camera stays ENABLED (Camera.main must keep working: shadow distance cap, fog, effects use it). If the engine renders it
    // by itself (player in batch mode), only the GPU sync is added; otherwise it is rendered here once per frame.
    bool autoRender; int autoCount;
    void OnEndCamera(UnityEngine.Rendering.ScriptableRenderContext c, Camera k) { if (k == cam && !Rendering) autoCount++; }
    public void RenderNow()
    {
        if (!cam || !rt) return;
        Rendering = true;
        cam.targetTexture = rt;
        if (!autoRender) cam.Render();
        RenderTexture.active = rt; one.ReadPixels(new Rect(0, 0, 1, 1), 0, 0, false); RenderTexture.active = null;
        Rendering = false;
    }

    int lastLoadFrame = -100, lastShiftFrame = -100; string lastLoadName; Vector3 lastShift;
    readonly List<string> hitches = new List<string>();
    void OnSceneLoaded(UnityEngine.SceneManagement.Scene sc, UnityEngine.SceneManagement.LoadSceneMode m) { lastLoadFrame = Time.frameCount; lastLoadName = sc.name; }
    void Sample(bool steady)
    {
        var w = MirrorOrigin.Streamer; if (w && w.worldShift != lastShift) { lastShift = w.worldShift; lastShiftFrame = Time.frameCount; }
        if (skipNext) { skipNext = false; return; }
        float ms = Time.unscaledDeltaTime * 1000f;
        if (ms > 50 && hitches.Count < 40)
            hitches.Add($"{ms:F0}ms@{simT - segStartT:F0}s{(steady ? "" : "(cover/settling)")}{(Time.frameCount - lastLoadFrame <= 2 ? " tile " + lastLoadName : "")}{(Time.frameCount - lastShiftFrame <= 2 ? " shift" : "")}");
        segDt.Add(ms); winDt.Add(ms); if (steady) steadyDt.Add(ms);
    }

    static string Stats(List<float> v, float seconds)
    {
        if (v.Count == 0) return "no frames";
        var s = new List<float>(v); s.Sort(); double sum = 0; int h33 = 0, h50 = 0, h100 = 0;
        foreach (var x in s) { sum += x; if (x > 33) h33++; if (x > 50) h50++; if (x > 100) h100++; }
        float P(double q) => s[Math.Min(s.Count - 1, (int)(q * s.Count))];
        return $"fps {(seconds > 0 ? v.Count / seconds : 1000.0 * v.Count / sum):F1} avg {sum / s.Count:F2} p50 {P(.5):F2} p95 {P(.95):F2} p99 {P(.99):F2} max {s[s.Count - 1]:F1} ms, >33ms {h33} >50ms {h50} >100ms {h100}";
    }

    string World()
    {
        var ws = MirrorWorldStreamer.Instance;
        int rend = 0, renOn = 0; foreach (var r in FindObjectsByType<Renderer>(FindObjectsSortMode.None)) { rend++; if (r.enabled && r.gameObject.activeInHierarchy) renOn++; }
        int lights = FindObjectsByType<Light>(FindObjectsSortMode.None).Length;
        int terr = Terrain.activeTerrains.Length, probes = FindObjectsByType<ReflectionProbe>(FindObjectsSortMode.None).Length;
        int cols = FindObjectsByType<Collider>(FindObjectsSortMode.None).Length;
        int scenes = UnityEngine.SceneManagement.SceneManager.sceneCount;
        return $"tiles {(ws ? ws.LoadedCount : -1)}+{(ws ? ws.PendingCount : -1)} scenes {scenes} terrains {terr} renderers {rend} (active {renOn}) lights {lights} probes {probes} colliders {cols} | " +
               $"mem alloc {Profiler.GetTotalAllocatedMemoryLong() >> 20} MB reserved {Profiler.GetTotalReservedMemoryLong() >> 20} MB gfx {Profiler.GetAllocatedMemoryForGraphicsDriver() >> 20} MB mono {GC.GetTotalMemory(false) >> 20} MB";
    }

    void Line(string s) { report.AppendLine(s); Debug.Log("[DFMirror] STREAMTEST " + s); }

    IEnumerator Run()
    {
        yield return null;
#if UNITY_EDITOR
        for (float w0 = Time.realtimeSinceStartup; Time.realtimeSinceStartup - w0 < 8;) yield return null;   // editor environment lighting job
#endif
        MirrorPerf.PacingEnabled = false; Application.targetFrameRate = -1; QualitySettings.vSyncCount = 0;
        cam = Camera.main;
        UnityEngine.SceneManagement.SceneManager.sceneLoaded += OnSceneLoaded;
        rt = new RenderTexture(1600, 900, 24, RenderTextureFormat.ARGB32) { name = "stream test target" };
        one = new Texture2D(1, 1, TextureFormat.RGBA32, false);
        cam.targetTexture = rt;
        UnityEngine.Rendering.RenderPipelineManager.endCameraRendering += OnEndCamera;
        for (int i = 0; i < 30; i++) yield return null;
        autoRender = autoCount >= 20;
        Line($"main camera rendered by the engine in {autoCount} of 30 frames -> {(autoRender ? "engine render + GPU sync" : "explicit render + GPU sync")}");
        new GameObject("DFMirror Stream Test Render").AddComponent<MirrorStreamPerfRender>().driver = this;

        float k = minutes;
        var segs = new[]
        {
            new Seg("A1_start_N23", -2561, -6540, 90 * k),     // the live session's start
            new Seg("B1_S18", 2529, -1567, 120 * k),           // the live session's 2nd area (FPS fell here)
            new Seg("C_U19_village", 4517, -2867, 60 * k),
            new Seg("D_NE_corner", 13824, 12800, 45 * k),
            new Seg("E_SW_corner", -14848, -15872, 45 * k),
            new Seg("F_west_A14", -15600, 2300, 45 * k),
            new Seg("B2_S18_again", 2529, -1567, 90 * k),       // same path as B1 (first 90 s)
            new Seg("A2_start_again", -2561, -6540, 90 * k),    // same path as A1
        };
        Line($"label {label}: unity {Application.unityVersion}, editor {Application.isEditor}, quality {MirrorQuality.Current}, far 380 m, walk {Speed} m/s +Z, 1600x900 GPU-synced explicit render per frame");
        Line("start: " + World());
        var ws = MirrorWorldStreamer.Instance;
        var all = new List<float>();
        var segSummary = new List<string>();
        var steadyBy = new Dictionary<string, List<float>>();
        float total0 = Time.realtimeSinceStartup;
        foreach (var s in segs)
        {
            cur = s; segStartT = simT; writing = true;
            segDt.Clear(); steadyDt.Clear(); winDt.Clear(); hitches.Clear();
            float t0 = Time.realtimeSinceStartup; winStart = t0; float readyAt = -1;
            yield return null; skipNext = true;
            while (Time.realtimeSinceStartup - t0 < s.seconds)
            {
                yield return null;
                if (readyAt < 0 && ws && ws.Ready && ws.CoverAlpha <= 0) readyAt = Time.realtimeSinceStartup - t0;
                bool steady = readyAt >= 0 && Time.realtimeSinceStartup - t0 > readyAt + 10;
                Sample(steady);
                if (Time.realtimeSinceStartup - winStart >= 10)
                {
                    float el = Time.realtimeSinceStartup - winStart;
                    Line($"  {s.name} t+{Time.realtimeSinceStartup - t0:F0}s: {Stats(winDt, el)} | {World()}");
                    winDt.Clear(); winStart = Time.realtimeSinceStartup; skipNext = true;   // the census above costs a frame
                }
            }
            all.AddRange(segDt);
            steadyBy[s.name] = new List<float>(steadyDt);
            if (ablate) yield return Ablate(s.name);
            var line = $"{s.name}: ready after {readyAt:F1}s | all {Stats(segDt, 0)} | steady {Stats(steadyDt, 0)} | {World()}";
            segSummary.Add(line); Line("SEG " + line);
            Line($"HITCHES {s.name}: {(hitches.Count == 0 ? "none" : string.Join(", ", hitches))}");
        }
        writing = false;
        Line($"TOTAL {(Time.realtimeSinceStartup - total0) / 60:F1} min: {Stats(all, 0)}");
        // revisit comparison over the same walked path (steady part)
        foreach (var (a, b) in new[] { ("A1_start_N23", "A2_start_again"), ("B1_S18", "B2_S18_again") })
            Line($"REVISIT {a} -> {b}: {Stats(steadyBy[a], 0)}  ==>  {Stats(steadyBy[b], 0)}");
        // fixed-pose render cost at the final pose (30 renders)
        var sw = System.Diagnostics.Stopwatch.StartNew(); for (int i = 0; i < 30; i++) RenderNow();
        Line($"final pose render {sw.Elapsed.TotalMilliseconds / 30:F2} ms/frame");
        try
        {
            var tex = new Texture2D(1600, 900, TextureFormat.RGB24, false); RenderTexture.active = rt; tex.ReadPixels(new Rect(0, 0, 1600, 900), 0, 0); tex.Apply(); RenderTexture.active = null;
            File.WriteAllBytes(Path.Combine(outDir, $"stream_{label}_final.png"), tex.EncodeToPNG()); Destroy(tex);
        }
        catch (Exception e) { Debug.LogWarning(e.Message); }
        File.WriteAllText(Path.Combine(outDir, $"stream_{label}.txt"), report.ToString());
        Debug.Log("[DFMirror] STREAMTEST done");
        if (Application.isEditor) MirrorQuality.RestoreForEditor();
        Finish(0);
    }

    // ---- ablation at a frozen pose: what the frame time is made of (CPU submit vs GPU-synced; each feature off in turn) ----
    double Cost(int n, bool sync)
    {
        var sw = System.Diagnostics.Stopwatch.StartNew();
        for (int i = 0; i < n; i++)
        {
            cam.targetTexture = rt; cam.Render();
            if (sync) { RenderTexture.active = rt; one.ReadPixels(new Rect(0, 0, 1, 1), 0, 0, false); RenderTexture.active = null; }
        }
        double ms = sw.Elapsed.TotalMilliseconds / n;
        if (!sync) { RenderTexture.active = rt; one.ReadPixels(new Rect(0, 0, 1, 1), 0, 0, false); RenderTexture.active = null; }
        return ms;
    }

    IEnumerator Ablate(string seg)
    {
        frozen = true;
        for (int i = 0; i < 10; i++) yield return null;
        var data = cam.GetComponent<UnityEngine.Rendering.Universal.UniversalAdditionalCameraData>();
        var terrains = Terrain.activeTerrains;
        var tileRenderers = new List<Renderer>(); var water = new List<Renderer>();
        var world = UnityEngine.SceneManagement.SceneManager.GetActiveScene();
        foreach (var r in FindObjectsByType<Renderer>(FindObjectsSortMode.None))
        {
            if (!r.enabled || r.gameObject.scene == world || r.gameObject.scene.name == "DontDestroyOnLoad") continue;
            var m = r.sharedMaterial;
            if ((m && m.shader && m.shader.name.IndexOf("water", StringComparison.OrdinalIgnoreCase) >= 0) || r.name.IndexOf("water", StringComparison.OrdinalIgnoreCase) >= 0) water.Add(r); else tileRenderers.Add(r);
        }
        double baseSync = Cost(20, true), baseCpu = Cost(20, false);
        var sb = new StringBuilder($"ABLATE {seg}: base {baseSync:F2} ms synced, {baseCpu:F2} ms CPU submit; {terrains.Length} terrains, {tileRenderers.Count} tile renderers, {water.Count} water renderers;");
        void Try(string what, Action off, Action on) { off(); Cost(2, true); double a = Cost(20, true), c = Cost(20, false); on(); sb.Append($" | -{what}: {a:F2} / cpu {c:F2}"); }
        var shDist = new float[0];
        if (data)
        {
        Try("shadows", () => data.renderShadows = false, () => data.renderShadows = true);
        Try("post", () => data.renderPostProcessing = false, () => data.renderPostProcessing = true);
        var aa = data.antialiasing; Try("AA", () => data.antialiasing = UnityEngine.Rendering.Universal.AntialiasingMode.None, () => data.antialiasing = aa);
        }
        var dd = new float[terrains.Length]; for (int i = 0; i < terrains.Length; i++) dd[i] = terrains[i].detailObjectDistance;
        Try("terrain details", () => { foreach (var t in terrains) t.detailObjectDistance = 0; }, () => { for (int i = 0; i < terrains.Length; i++) terrains[i].detailObjectDistance = dd[i]; });
        Try("terrain trees", () => { foreach (var t in terrains) t.treeDistance = 0; }, () => { foreach (var t in terrains) t.treeDistance = 2000; });
        var td = new float[terrains.Length]; for (int i = 0; i < terrains.Length; i++) td[i] = terrains[i].treeDistance;
        Try("trees beyond far+50", () => { foreach (var t in terrains) t.treeDistance = Mathf.Min(t.treeDistance, cam.farClipPlane + 50); }, () => { for (int i = 0; i < terrains.Length; i++) terrains[i].treeDistance = td[i]; });
        // detail prototypes: what kind (CPU-batched patches vs GPU instanced)
        int dp = 0, dpMesh = 0, dpInst = 0, dpGrass = 0, trees = 0, treeProtos = 0;
        foreach (var t in terrains)
        {
            var d = t.terrainData; trees += d.treeInstanceCount; treeProtos += d.treePrototypes.Length;
            foreach (var x in d.detailPrototypes) { dp++; if (x.usePrototypeMesh) dpMesh++; if (x.useInstancing) dpInst++; if (x.renderMode == DetailRenderMode.GrassBillboard || x.renderMode == DetailRenderMode.Grass) dpGrass++; }
        }
        sb.Append($" | trees {trees} ({treeProtos} protos), detail protos {dp}: mesh {dpMesh} instanced {dpInst} grass {dpGrass}, treeDist {(terrains.Length > 0 ? terrains[0].treeDistance : 0)} billboard {(terrains.Length > 0 ? terrains[0].treeBillboardDistance : 0)} detailDist {(terrains.Length > 0 ? terrains[0].detailObjectDistance : 0)} detailDensity {(terrains.Length > 0 ? terrains[0].detailObjectDensity : 0)}");
        Try("mip streaming", () => QualitySettings.streamingMipmapsActive = false, () => QualitySettings.streamingMipmapsActive = true);
        Try("terrain heightmap", () => { foreach (var t in terrains) t.drawHeightmap = false; }, () => { foreach (var t in terrains) t.drawHeightmap = true; });
        Try("tile objects", () => { foreach (var r in tileRenderers) r.enabled = false; }, () => { foreach (var r in tileRenderers) r.enabled = true; });
        Try("water", () => { foreach (var r in water) r.enabled = false; }, () => { foreach (var r in water) r.enabled = true; });
        Line(sb.ToString());
        if (Application.isEditor || Debug.isDebugBuild) yield return Markers(seg);
        try
        {
            var tex = new Texture2D(1600, 900, TextureFormat.RGB24, false); Cost(1, true); RenderTexture.active = rt; tex.ReadPixels(new Rect(0, 0, 1600, 900), 0, 0); tex.Apply(); RenderTexture.active = null;
            File.WriteAllBytes(Path.Combine(outDir, $"stream_{label}_{seg}.png"), tex.EncodeToPNG()); Destroy(tex);
        }
        catch (Exception e) { Debug.LogWarning(e.Message); }
        frozen = false; skipNext = true;
    }

    IEnumerator Markers(string seg)
    {
        var handles = new List<Unity.Profiling.LowLevel.Unsafe.ProfilerRecorderHandle>();
        Unity.Profiling.LowLevel.Unsafe.ProfilerRecorderHandle.GetAvailable(handles);
        var recs = new List<(string n, Unity.Profiling.ProfilerRecorder r)>();
        foreach (var h in handles)
        {
            var d = Unity.Profiling.LowLevel.Unsafe.ProfilerRecorderHandle.GetDescription(h);
            if (d.UnitType != Unity.Profiling.ProfilerMarkerDataUnit.TimeNanoseconds) continue;
            var cat = d.Category.Name;
            if (cat != "Render" && cat != "Scripts" && cat != "Internal" && cat != "Physics" && cat != "Loading" && cat != "Gui" && cat != "Other" && cat != "Lighting" && cat != "Animation") continue;
            recs.Add((d.Name, Unity.Profiling.ProfilerRecorder.StartNew(d.Category, d.Name, 30)));
            if (recs.Count >= 1500) break;
        }
        yield return null;
        var sums = new double[recs.Count]; int frames = 0;
        for (int f = 0; f < 20; f++)
        {
            yield return null; frames++;
            for (int i = 0; i < recs.Count; i++) sums[i] += recs[i].r.LastValue / 1e6;
        }
        var order = new List<int>(); for (int i = 0; i < recs.Count; i++) order.Add(i);
        order.Sort((a, b) => sums[b].CompareTo(sums[a]));
        var sb = new StringBuilder($"MARKERS {seg} ({recs.Count} markers, avg ms per frame over {frames} frames):");
        for (int k = 0; k < Math.Min(45, order.Count); k++) sb.Append($" | {recs[order[k]].n} {sums[order[k]] / frames:F2}");
        foreach (var x in recs) x.r.Dispose();
        Line(sb.ToString());
    }

    static void Finish(int code)
    {
#if UNITY_EDITOR
        UnityEditor.EditorApplication.Exit(code);
#else
        Application.Quit(code);
#endif
    }

    static double Ground(double x, double z)
    {
        var p = MirrorOrigin.ToUnity(x, 0, z);
        foreach (var t in Terrain.activeTerrains)
        {
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x >= tp.x && p.x <= tp.x + size.x && p.z >= tp.z && p.z <= tp.z + size.z) return t.SampleHeight(new Vector3(p.x, 0, p.z)) + tp.y;
        }
        return ExportGround(x, z);
    }

    static readonly Dictionary<string, (float[] h, double cx, double cz)> heights = new Dictionary<string, (float[], double, double)>();
    static double ExportGround(double x, double z)
    {
        var world = MirrorOrigin.Streamer; if (!world) return double.NaN;
        foreach (var t in world.tiles)
        {
            if (x < t.corner.x - 0.01 || x > t.corner.x + 1024.01 || z < t.corner.z - 0.01 || z > t.corner.z + 1024.01) continue;
            if (!heights.TryGetValue(t.scene, out var e))
            {
                var path = Path.Combine(ExportRoot, t.scene, "heights.f32"); var meta = Path.Combine(ExportRoot, t.scene, "meta.json");
                if (!File.Exists(path) || !File.Exists(meta)) heights[t.scene] = e = (null, 0, 0);
                else
                {
                    var b = File.ReadAllBytes(path); var f = new float[b.Length / 4]; Buffer.BlockCopy(b, 0, f, 0, f.Length * 4);
                    var m = JsonUtility.FromJson<Meta>(File.ReadAllText(meta)); heights[t.scene] = e = (f, m.corner_x, m.corner_z);
                }
            }
            if (e.h == null) return double.NaN;
            double gx = Math.Max(0, Math.Min(1024, x - e.cx)), gz = Math.Max(0, Math.Min(1024, z - e.cz));
            int ix = Math.Min(1023, (int)gx), iz = Math.Min(1023, (int)gz); double fx = gx - ix, fz = gz - iz;
            float H(int cx, int cz) => e.h[cz * 1025 + cx];
            return (H(ix, iz) * (1 - fx) + H(ix + 1, iz) * fx) * (1 - fz) + (H(ix, iz + 1) * (1 - fx) + H(ix + 1, iz + 1) * fx) * fz;
        }
        return double.NaN;
    }
    [Serializable] class Meta { public double corner_x, corner_z; }
}

[DefaultExecutionOrder(32000)]
public class MirrorStreamPerfRender : MonoBehaviour
{
    public MirrorStreamPerfDriver driver;
    void LateUpdate() { if (driver) driver.RenderNow(); }
}
