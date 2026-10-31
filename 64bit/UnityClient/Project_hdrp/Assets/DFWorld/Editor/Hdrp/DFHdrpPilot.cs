// HDRP pilot: renders the same world spots in whatever pipeline is active (URP before conversion, HDRP after) with
// frame times, for side-by-side comparison. Pipeline neutral (compiles with or without HDRP); HDRP-only scene setup
// lives in DFHdrpConvert (looked up by reflection so this file also compiles before HDRP is installed).
//   Unity.exe -batchmode -quit -projectPath ...\Project_hdrp -executeMethod DFHdrpPilot.Run -dfMode urp|hdrp [-dfSpots forest,city]
// Output: 64bit\UnityClient\Screenshots\hdrp_pilot\raw\<spot>_<mode>.png + <spot>_<mode>.json (timings).
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Reflection;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;
using Debug = UnityEngine.Debug;

public static class DFHdrpPilot
{
    public static string OutRoot => DFPaths.Combine(DFPaths.Screenshots, "hdrp_pilot");
    const int W = 1920, H = 1080, Frames = 40;
    static readonly CultureInfo CI = CultureInfo.InvariantCulture;

    // eye/at: x,z world; y = metres above ground when rel (terrain / raycast), else absolute world height.
    public class Spot { public string name, scene; public Vector3 eye, at; public bool rel, water, night, building, forest; public string filter = ""; public float fov = 55; }

    public static readonly Spot[] Spots = {
        new Spot { name = "forest", scene = "S18", eye = new Vector3(2153, 2.5f, -1345), at = new Vector3(2153, 6, -1345), rel = true, forest = true },
        new Spot { name = "coast", scene = "B29", eye = new Vector3(-14970.8f, 228.5f, -12668.3f), at = new Vector3(-14800f, 214.8f, -12668.3f), water = true },
        new Spot { name = "cave", scene = "N23", eye = new Vector3(-2222, 157.5f, -6352), at = new Vector3(-2172, 160, -6356), fov = 62 },
        new Spot { name = "city", scene = "S18", eye = new Vector3(2290, 45, -1360), at = new Vector3(2400, 4, -1250), rel = true },
        new Spot { name = "night", scene = "S18", eye = new Vector3(2640, 75, -2090), at = new Vector3(2813, 4, -1921), rel = true, night = true },
        new Spot { name = "closeup", scene = "S18", eye = new Vector3(2305, 0, -1234), at = new Vector3(2305, 0, -1234), rel = true, building = true, filter = "tower", fov = 50 },
        new Spot { name = "island", scene = "Z23", eye = new Vector3(9590, 238, -6790), at = new Vector3(9680, 224, -6630), water = true },
        // 2026-10-28 world (Build_20261028_0518_world) checks: U19 / S18 cliff faces (Tools\cliff shot lists), ocean tile E02,
        // natural sequoia trees with trunks (W17 great-leaf / Z06 jungle clusters)
        new Spot { name = "u19wall", scene = "U19", eye = new Vector3(4517, 283, -3007), at = new Vector3(4517, 233, -2867), fov = 50 },
        new Spot { name = "u19close", scene = "U19", eye = new Vector3(4545, 275, -2995), at = new Vector3(4505, 255, -2950), fov = 50 },
        new Spot { name = "s18cliffa", scene = "S18", eye = new Vector3(2490, 225, -1250), at = new Vector3(2405, 262, -1245), fov = 50 },
        new Spot { name = "s18cliffb", scene = "S18", eye = new Vector3(2392, 227, -1345), at = new Vector3(2395, 258, -1265), fov = 50 },
        new Spot { name = "oceane02", scene = "E02", eye = new Vector3(-11740, 236, 14700), at = new Vector3(-11669.7f, 216, 14759.1f), water = true },
        new Spot { name = "junglew17", scene = "W17", eye = new Vector3(6307.6f, 1.8f, -956.5f), at = new Vector3(6307.6f, 14, -956.5f), rel = true, forest = true, filter = "tree_leafes_great" },
        new Spot { name = "junglez06", scene = "Z06", eye = new Vector3(9529.1f, 1.8f, 10783.4f), at = new Vector3(9529.1f, 14, 10783.4f), rel = true, forest = true, filter = "tree_jungle" },
    };

    // Runs inside the editor loop (start Unity WITHOUT -quit): every tick queues a player-loop update so Crest
    // (ExecuteAlways) simulates like in the Scene view; exits the editor when all spots are done.
    static Queue<Spot> queue; static Spot cur; static int tick, warm; static string mode, raw, variant = ""; static Camera cam; static RenderTexture rt;
    static readonly Stopwatch sw = new Stopwatch(); static double warmStart;
    static List<double> cpu, frame, gpuFtm;

    public static void Run()
    {
        var a = Environment.GetCommandLineArgs();
        variant = Arg(a, "-dfVariant") ?? "";
        if (a.Contains("-dfProfiles")) Type.GetType("DFHdrpConvert")?.GetMethod("Refresh").Invoke(null, null);
        mode = Arg(a, "-dfMode") ?? (GraphicsSettings.currentRenderPipeline != null && GraphicsSettings.currentRenderPipeline.GetType().Name.StartsWith("HD") ? "hdrp" : "urp");
        if (a.Contains("-dfProbe")) Probe();
        var only = Arg(a, "-dfSpots")?.Split(',');
        var sub = Arg(a, "-dfOut");   // e.g. hdrp_0518: Screenshots\hdrp_0518\raw instead of hdrp_pilot\raw
        raw = sub != null ? Path.Combine(Path.GetDirectoryName(OutRoot), sub, "raw") : Path.Combine(OutRoot, "raw"); Directory.CreateDirectory(raw);
        EditorSettings.asyncShaderCompilation = false; ShaderUtil.allowAsyncCompilation = false;
        Debug.Log($"[HDRPPilot] mode={mode} pipeline={GraphicsSettings.currentRenderPipeline?.GetType().Name} gpu={SystemInfo.graphicsDeviceName} api={SystemInfo.graphicsDeviceType}");
        queue = new Queue<Spot>(Spots.Where(s => only == null || only.Contains(s.name)));
        sw.Start();
        EditorApplication.update += Tick;
    }

    static void Tick()
    {
        try
        {
            if (cur == null)
            {
                if (queue.Count == 0) { EditorApplication.update -= Tick; Debug.Log("[HDRPPilot] done"); EditorApplication.Exit(0); return; }
                cur = queue.Dequeue(); Begin(cur); return;
            }
            EditorApplication.QueuePlayerLoopUpdate();
            tick++;
            if (tick <= warm) { cam.Render(); if (tick == warm) Sync(rt); return; }
            var t0 = sw.Elapsed.TotalMilliseconds;
            cam.Render();
            var t1 = sw.Elapsed.TotalMilliseconds;
            Sync(rt);
            var t2 = sw.Elapsed.TotalMilliseconds;
            cpu.Add(t1 - t0); frame.Add(t2 - t0);
            FrameTimingManager.CaptureFrameTimings();
            var ft = new FrameTiming[1];
            if (FrameTimingManager.GetLatestTimings(1, ft) > 0 && ft[0].gpuFrameTime > 0) gpuFtm.Add(ft[0].gpuFrameTime);
            if (cpu.Count >= Frames) { Finish(cur); cur = null; }
        }
        catch (Exception e) { Debug.LogError($"[HDRPPilot] {cur?.name}: {e}"); cur = null; }
    }

    static void Begin(Spot s)
    {
        foreach (var w in UnityEngine.Object.FindObjectsByType<WaveHarmonic.Crest.WaterRenderer>(FindObjectsSortMode.None)) UnityEngine.Object.DestroyImmediate(w.gameObject);
        EditorSceneManager.OpenScene($"Assets/DFWorld/Scenes/{s.scene}.unity");
        cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>();
        Frame(s, cam);
        if (s.water) DFWorldWater.PrepareShotScene();
        // HDRP: scene conversion is saved in the tile scenes (DFHdrpConvert.ConvertScene); night / per-spot tweaks here
        var hd = Type.GetType("DFHdrpConvert");
        if (mode == "hdrp" && hd != null) hd.GetMethod("PrepareShot", new[] { typeof(Camera), typeof(bool), typeof(string) }).Invoke(null, new object[] { cam, s.night, variant });
        else if (s.night) UrpNight();
        if (rt == null) { rt = new RenderTexture(W, H, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 }; rt.Create(); }
        cam.targetTexture = rt;
        tick = 0; warm = s.water ? 200 : 20; warmStart = sw.Elapsed.TotalMilliseconds;
        cpu = new List<double>(); frame = new List<double>(); gpuFtm = new List<double>();
    }

    static void Finish(Spot s)
    {
        RenderTexture.active = rt;
        var tex = new Texture2D(W, H, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, W, H), 0, 0); tex.Apply();
        File.WriteAllBytes(Path.Combine(raw, $"{s.name}_{mode}{(variant != "" ? "_" + variant : "")}.png"), tex.EncodeToPNG());
        RenderTexture.active = null; UnityEngine.Object.DestroyImmediate(tex);
        double Med(List<double> l) { var o = l.OrderBy(x => x).ToList(); return o.Count == 0 ? 0 : o[o.Count / 2]; }
        var json = string.Format(CI, "{{\"spot\":\"{0}\",\"mode\":\"{1}\",\"w\":{2},\"h\":{3},\"frames\":{4},\"cpu_avg\":{5:F2},\"cpu_med\":{6:F2},\"frame_avg\":{7:F2},\"frame_med\":{8:F2},\"gpu_ftm\":{9:F2},\"warmup_ms\":{10:F0},\"gpu\":\"{11}\",\"cam\":\"{12}\"}}",
            s.name, mode, W, H, Frames, cpu.Average(), Med(cpu), frame.Average(), Med(frame), gpuFtm.Count > 0 ? gpuFtm.Average() : 0, sw.Elapsed.TotalMilliseconds - warmStart,
            SystemInfo.graphicsDeviceName, $"{cam.transform.position} -> {cam.transform.forward}");
        File.WriteAllText(Path.Combine(raw, $"{s.name}_{mode}{(variant != "" ? "_" + variant : "")}.json"), json);
        Debug.Log("[HDRPPilot] " + json);
        foreach (var l in UnityEngine.Object.FindObjectsByType<Light>(FindObjectsSortMode.None)) Debug.Log($"[HDRPPilot] light {l.name} {l.type} {l.intensity} {l.lightUnit}");
        cam.targetTexture = null;
    }

    static string Arg(string[] a, string k) { int i = Array.IndexOf(a, k); return i >= 0 && i + 1 < a.Length ? a[i + 1] : null; }

    static float Ground(Vector3 p)
    {
        foreach (var t in Terrain.activeTerrains)
        {
            var o = t.transform.position; var sz = t.terrainData.size;
            if (p.x >= o.x && p.z >= o.z && p.x < o.x + sz.x && p.z < o.z + sz.z) return t.SampleHeight(p) + o.y;
        }
        if (Physics.Raycast(new Vector3(p.x, 2000, p.z), Vector3.down, out var hit, 4000)) return hit.point.y;
        return 214.84f;
    }

    static void Frame(Spot s, Camera cam)
    {
        Vector3 eye = s.eye, at = s.at;
        if (s.building)
        {
            // nearest big Darkfall building to the given point (Export placements, read only)
            var csv = Path.Combine(DFWorldGen.ExportRoot, s.scene, "placements.csv");
            var best = File.ReadLines(csv).Skip(1).Select(l => l.Split(',')).Where(f => f[0] == "building" && f[1].Contains(s.filter))
                .Select(f => (pos: new Vector3(F(f[3]), F(f[4]), F(f[5])), size: new Vector3(F(f[14]) - F(f[11]), F(f[15]) - F(f[12]), F(f[16]) - F(f[13]))))
                .Where(b => b.size.x * b.size.z > 60 && b.size.y > 6)
                .OrderBy(b => (new Vector2(b.pos.x, b.pos.z) - new Vector2(s.eye.x, s.eye.z)).sqrMagnitude).First();
            float r = Mathf.Max(best.size.x, best.size.z) * 0.5f;
            at = best.pos; at.y = Ground(best.pos) + Mathf.Min(best.size.y * 0.35f, 9f);
            var trees = Terrain.activeTerrains.SelectMany(t => t.terrainData.treeInstances.Select(ti => Vector3.Scale(ti.position, t.terrainData.size) + t.transform.position)).ToList();
            int Blocking(Vector3 e) => trees.Count(tp => DistToSegment(new Vector2(tp.x, tp.z), new Vector2(e.x, e.z), new Vector2(best.pos.x, best.pos.z)) < 7f);
            var dirs = Enumerable.Range(0, 8).Select(k => new Vector3(Mathf.Cos(k * Mathf.PI / 4), 0, Mathf.Sin(k * Mathf.PI / 4)));
            eye = dirs.Select(d => best.pos + d * (r + 9f)).OrderBy(e => (Mathf.Abs(Ground(e) - best.pos.y) > 5 ? 1000 : 0) + Blocking(e)).First();
            eye.y = Ground(eye) + 1.8f;
            Debug.Log($"[HDRPPilot] closeup building at {best.pos} size {best.size}");
        }
        else if (s.forest)
        {
            // densest Darkfall tree cluster within 400 m of the hint, viewed from its edge at eye height
            var csv = Path.Combine(DFWorldGen.ExportRoot, s.scene, "placements.csv");
            var trees = File.ReadLines(csv).Skip(1).Select(l => l.Split(',')).Where(f => f[0] == "tree" && f[1].Contains(s.filter)).Select(f => new Vector3(F(f[3]), F(f[4]), F(f[5])))
                .Where(p => (new Vector2(p.x, p.z) - new Vector2(s.eye.x, s.eye.z)).sqrMagnitude < 400 * 400).ToList();
            var c = trees.OrderByDescending(a => trees.Count(b => (a - b).sqrMagnitude < 40 * 40)).First();
            eye = c + new Vector3(18, 0, 12); at = c + new Vector3(-30, 0, -25);
            eye.y = Ground(eye) + s.eye.y; at.y = Ground(at) + s.at.y;
            Debug.Log($"[HDRPPilot] forest cluster at {c}");
        }
        else if (s.rel) { eye.y += Ground(eye); at.y += Ground(at); }
        cam.transform.position = eye; cam.transform.LookAt(at); cam.fieldOfView = s.fov;
        cam.nearClipPlane = 0.3f; cam.farClipPlane = 4000;
    }

    static float DistToSegment(Vector2 p, Vector2 a, Vector2 b)
    {
        var ab = b - a; float t = Mathf.Clamp01(Vector2.Dot(p - a, ab) / Mathf.Max(ab.sqrMagnitude, 1e-4f));
        return (a + ab * t - p).magnitude;
    }

    static float F(string x) => float.Parse(x, CI);

    static void Sync(RenderTexture rt)
    {
        var req = AsyncGPUReadback.Request(rt, 0, 0, 1, 0, 1, 0, 1);
        req.WaitForCompletion();
    }

    // URP reference night: the one directional light becomes dim cool moonlight, sky and ambient turned down.
    static void UrpNight()
    {
        var sun = RenderSettings.sun ?? UnityEngine.Object.FindObjectsByType<Light>(FindObjectsSortMode.None).FirstOrDefault(l => l.type == LightType.Directional);
        if (sun) { sun.intensity = 0.12f; sun.color = new Color(0.72f, 0.8f, 1f); sun.transform.rotation = Quaternion.Euler(35, 140, 0); }
        if (RenderSettings.skybox) { var m = new Material(RenderSettings.skybox); if (m.HasProperty("_Exposure")) m.SetFloat("_Exposure", 0.05f); if (m.HasProperty("_Tint")) m.SetColor("_Tint", new Color(0.35f, 0.4f, 0.55f)); RenderSettings.skybox = m; }
        RenderSettings.ambientIntensity = 0.12f; RenderSettings.fogColor = new Color(0.04f, 0.05f, 0.07f);
        DynamicGI.UpdateEnvironment();
    }

    // -executeMethod DFHdrpPilot.Diag -dfScenes S18,B29: every material in use (renderers, terrain trees, details),
    // grouped by shader with error / supported state - finds pink (error shader) materials.
    public static void Diag()
    {
        var a = Environment.GetCommandLineArgs();
        foreach (var sc in (Arg(a, "-dfScenes") ?? "S18").Split(','))
        {
            EditorSceneManager.OpenScene($"Assets/DFWorld/Scenes/{sc}.unity");
            var mats = new List<(Material m, string src)>();
            foreach (var r in UnityEngine.Object.FindObjectsByType<Renderer>(FindObjectsSortMode.None)) foreach (var m in r.sharedMaterials) if (m) mats.Add((m, "renderer"));
            foreach (var t in Terrain.activeTerrains)
            {
                foreach (var tp in t.terrainData.treePrototypes) if (tp.prefab) foreach (var r in tp.prefab.GetComponentsInChildren<Renderer>(true)) foreach (var m in r.sharedMaterials) if (m) mats.Add((m, "tree"));
                foreach (var dp in t.terrainData.detailPrototypes) if (dp.prototype) foreach (var r in dp.prototype.GetComponentsInChildren<Renderer>(true)) foreach (var m in r.sharedMaterials) if (m) mats.Add((m, "detail"));
                if (t.materialTemplate) mats.Add((t.materialTemplate, "terrain"));
            }
            foreach (var g in mats.GroupBy(x => (x.m.shader.name, x.src)).OrderBy(g => g.Key.name))
            {
                var sh = g.First().m.shader;
                Debug.Log($"[HDRPDiag] {sc} {g.Key.src} '{g.Key.name}' x{g.Select(x => x.m).Distinct().Count()} supported={sh.isSupported} error={ShaderUtil.ShaderHasError(sh)} e.g. {AssetDatabase.GetAssetPath(g.First().m)}");
            }
            foreach (var l in UnityEngine.Object.FindObjectsByType<Light>(FindObjectsSortMode.None)) Debug.Log($"[HDRPDiag] {sc} light {l.name} {l.type} {l.intensity} {l.lightUnit} {l.colorTemperature}K active={l.isActiveAndEnabled}");
        }
    }

    // Diagnostics: terrain layer counts, shader usage in the pilot tiles.
    public static void Probe()
    {
        foreach (var sc in Spots.Select(s => s.scene).Distinct())
        {
            EditorSceneManager.OpenScene($"Assets/DFWorld/Scenes/{sc}.unity");
            foreach (var t in Terrain.activeTerrains)
                Debug.Log($"[HDRPPilot] {sc} terrain {t.name}: layers {t.terrainData.terrainLayers.Length}, mat {t.materialTemplate?.shader?.name}, holes {t.terrainData.enableHolesTextureCompression}, details {t.terrainData.detailPrototypes.Length}, trees {t.terrainData.treePrototypes.Length}");
            var shaders = UnityEngine.Object.FindObjectsByType<Renderer>(FindObjectsSortMode.None).SelectMany(r => r.sharedMaterials).Where(m => m).Select(m => m.shader.name).GroupBy(x => x).OrderByDescending(g => g.Count());
            Debug.Log($"[HDRPPilot] {sc} shaders: " + string.Join("; ", shaders.Select(g => $"{g.Key} x{g.Count()}")));
            foreach (var l in UnityEngine.Object.FindObjectsByType<Light>(FindObjectsSortMode.None)) Debug.Log($"[HDRPPilot] {sc} light {l.name} {l.type} {l.intensity}");
        }
    }
}
