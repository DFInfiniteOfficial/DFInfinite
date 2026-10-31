// Offline visual captures for the visuals pass (2026-10-30): a -batchmode player (no window, no game client, no account)
// publishes fake client frames on a PRIVATE mapping at the listed places / hours / weather, lets the world stream in and the
// weather settle, renders PNGs and logs the frame time. Same law as MirrorWorldTestDriver (never the live mapping name).
//   DFMirror.exe -batchmode -dfMirrorShots <outDir> -dfMirrorShotList <csv> -dfMirrorName Local\DF64UnityMirror_v1_shots_<pid>
//     [-dfMirrorVisuals off]   (the "before" look)
// CSV: name,x,z,t,radius,height,hours,rain,snow,storm,cloud,settleSeconds[,lookHeight[,absY]]  (absY: orbit centre height, e.g. a city on a platform)   (# comments)
using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using DFMirror;
using UnityEngine;

[DefaultExecutionOrder(-2000)]
public class MirrorShotDriver : MonoBehaviour
{
    struct Shot { public string name; public double x, z, t, radius, height, look, absY; public float hours, rain, snow, storm, cloud, settle; }

    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void Init()
    {
        if (MirrorArgs.Get("-dfMirrorShots") == null || FindFirstObjectByType<MirrorShotDriver>()) return;
        new GameObject("DFMirror Shot Driver").AddComponent<MirrorShotDriver>();
    }

    MirrorFakeWriter writer; string outDir, mapping; Shot cur; bool writing; double wt;
    readonly List<string> summary = new List<string>();

    void Awake()
    {
        outDir = MirrorArgs.Get("-dfMirrorShots");
        MirrorHd.ShotMode = true;
        mapping = MirrorArgs.Get("-dfMirrorName");
        if (string.IsNullOrEmpty(mapping) || string.Equals(mapping, MirrorProtocol.MappingName, StringComparison.OrdinalIgnoreCase))
        { Debug.LogError("[DFMirror] SHOTS needs a private -dfMirrorName"); Quit(2); enabled = false; return; }
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(mapping) { fov = 65, near = 0.3f, far = 4000, orbitSeconds = 60, livePlanets = 1, minorVersion = 7 };   // minor >= 5: the planets table is read   // HDRP pass 4: the native writer's planets table / moon-as-header-sun at night
        writer.GroundY = (x, z) => { var g = Ground(x, z); return double.IsNaN(g) ? 250 : g; };
    }

    void Start() { if (writer != null) StartCoroutine(Run()); }
    void OnDestroy() { writer?.Dispose(); writer = null; }

    void Update()
    {
        if (!writing || writer == null) return;
        writer.WriteFrame(cur.t, cur.hours, cur.rain, cur.snow, cur.storm, cur.cloud, 0);
    }

    static double Ground(double x, double z)
    {
        var p = MirrorOrigin.ToUnity(x, 0, z);
        var sh = MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift.y : 0;
        foreach (var t in Terrain.activeTerrains)
        {
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x >= tp.x && p.x <= tp.x + size.x && p.z >= tp.z && p.z <= tp.z + size.z) return t.SampleHeight(new Vector3(p.x, 0, p.z)) + tp.y + sh;
        }
        return double.NaN;
    }

    List<Shot> Load()
    {
        var list = new List<Shot>();
        var file = MirrorArgs.Get("-dfMirrorShotList");
        if (file == null || !File.Exists(file)) { Debug.LogError("[DFMirror] SHOTS: -dfMirrorShotList missing"); return list; }
        foreach (var raw in File.ReadAllLines(file))
        {
            var line = raw.Trim(); if (line.Length == 0 || line[0] == '#') continue;
            var p = line.Split(',');
            if (p.Length < 12) continue;
            double D(int i) => double.Parse(p[i].Trim(), CultureInfo.InvariantCulture);
            float F(int i) => float.Parse(p[i].Trim(), CultureInfo.InvariantCulture);
            list.Add(new Shot { name = p[0].Trim(), x = D(1), z = D(2), t = D(3), radius = D(4), height = D(5), hours = F(6), rain = F(7), snow = F(8), storm = F(9), cloud = F(10), settle = F(11), look = p.Length > 12 ? D(12) : 4, absY = p.Length > 13 ? D(13) : double.NaN });
        }
        return list;
    }

    IEnumerator Run()
    {
        var shots = Load();
        yield return null;
        var ws = MirrorWorldStreamer.Instance;
        foreach (var s in shots)
        {
            cur = s; writer.livePlanets = s.name.Contains("_clocksun") ? 0 : 1;
            // HDRP pass 5: "_replay" shots feed the Player.log env line from -dfMirrorEnvReplay <file> (the live client's values)
            var rp = MirrorArgs.Get("-dfMirrorEnvReplay"); writer.replayEnv = s.name.Contains("_replay") && rp != null && File.Exists(rp) ? File.ReadAllText(rp).Trim() : null;
            writer.centerX = s.x; writer.centerZ = s.z; writer.radius = s.radius; writer.height = s.height; writer.lookHeight = s.look;
            writer.centerY = 250;
            writing = true;
            float t0 = Time.realtimeSinceStartup;
            // wait for the world, then fix the orbit centre on the real ground (and keep the camera above it)
            while (ws && (!ws.Ready || ws.CoverAlpha > 0) && Time.realtimeSinceStartup - t0 < 150) yield return null;
            for (int i = 0; i < 20; i++) yield return null;
            var g = Ground(s.x, s.z); if (!double.IsNaN(s.absY)) writer.centerY = s.absY; else if (!double.IsNaN(g)) writer.centerY = g;
            writer.CameraPose(s.t, out double cx, out double cy, out double cz, out _, out _, out _, out _);
            var gc = Ground(cx, cz); if (!double.IsNaN(gc) && cy < gc + 2) writer.height += gc + 2 - cy;
            for (float w = Time.realtimeSinceStartup; ws && ws.PendingCount > 0 && Time.realtimeSinceStartup - w < 30;) yield return null;
            // "_towardsun": turn the orbit so the camera looks towards the sun (light-shaft review)
            var envT = FindFirstObjectByType<MirrorEnvironment>();
            if (s.name.Contains("_towardsun") && envT)
            {
                for (int i = 0; i < 10; i++) yield return null;
                var d = envT.ToSun; var h2 = new Vector2(d.x, d.z);
                if (h2.sqrMagnitude > 1e-4f) { h2.Normalize(); double a = Math.Atan2(-h2.x, h2.y); if (a < 0) a += 2 * Math.PI; cur.t = a / (2 * Math.PI) * 60.0; }
            }
            // settle: weather blends, clouds accumulate, particles fill; measure the frame time meanwhile
            MirrorHd.DebugNoClouds = s.name.Contains("+novolclouds"); MirrorHd.DebugFlags = s.name;
            float ts = Time.realtimeSinceStartup; int frames = 0; double sumMs = 0, maxMs = 0;
            while (Time.realtimeSinceStartup - ts < s.settle) { yield return null; frames++; double ms = Time.unscaledDeltaTime * 1000; sumMs += ms; if (ms > maxMs) maxMs = ms; }
            var file = Path.Combine(outDir, s.name + ".png");
            string extra = "";
#if ENVIRO_3
            var me = MirrorEnviro.Instance;
            // "_moon" shots look at the highest visible moon
            if (s.name.EndsWith("_moon") && me && Camera.main && me.HighestMoon.sqrMagnitude > 0.5f) Camera.main.transform.rotation = Quaternion.LookRotation(me.HighestMoon);
            if (me) extra += " moons " + me.MoonState + ";";
#endif
            // diagnostics (visuals2): "+nofoliage" (terrain trees + details off), "+nomesh" (every MeshRenderer off), "+noparticles"
            var undo = new List<Action>();
            if (s.name.Contains("+notrans"))
                foreach (var t in Terrain.activeTerrains) foreach (var tp in t.terrainData.treePrototypes) if (tp.prefab) foreach (var rr in tp.prefab.GetComponentsInChildren<Renderer>(true)) foreach (var m in rr.sharedMaterials)
                    if (m && m.HasProperty("_TransmissionEnable") && m.IsKeywordEnabled("_MATERIAL_FEATURE_TRANSMISSION")) { var mm = m; float was = mm.GetFloat("_TransmissionEnable"); mm.SetFloat("_TransmissionEnable", 0); mm.DisableKeyword("_MATERIAL_FEATURE_TRANSMISSION"); undo.Add(() => { mm.SetFloat("_TransmissionEnable", was); mm.EnableKeyword("_MATERIAL_FEATURE_TRANSMISSION"); }); }
            if (s.name.Contains("+nofoliage")) foreach (var t in Terrain.activeTerrains) { var tt = t; bool was = tt.drawTreesAndFoliage; tt.drawTreesAndFoliage = false; undo.Add(() => tt.drawTreesAndFoliage = was); }
            if (s.name.Contains("+nomesh")) foreach (var mr in FindObjectsByType<MeshRenderer>(FindObjectsSortMode.None)) if (mr.enabled && mr.gameObject.layer != MirrorVisualAssets.MoonLayer) { var m = mr; m.enabled = false; undo.Add(() => m.enabled = true); }
            if (s.name.Contains("+noparticles")) foreach (var pr in FindObjectsByType<ParticleSystemRenderer>(FindObjectsSortMode.None)) if (pr.enabled) { var m = pr; m.enabled = false; undo.Add(() => m.enabled = true); }
            // "_toflame": the camera steps to the nearest fire flame (4 m away, looking at it) - flame-sheet review
            if (s.name.Contains("_toflame") && Camera.main)
            {
                var eye = Camera.main.transform.position; int best = -1; float bd = 60f * 60f; Vector3 bp = default;
                for (int fi = 0; fi < MirrorFlameLights.FlameCount; fi++)
                    if (MirrorFlameLights.TryGetFlame(fi, out var fp, out var fk) && fk == MirrorFlameLights.Kind.Fire) { float d2 = (fp - eye).sqrMagnitude; if (d2 < bd) { bd = d2; best = fi; bp = fp; } }
                if (best >= 0)
                {
                    var dir = eye - bp; dir.y = 0; if (dir.sqrMagnitude < 0.01f) dir = Vector3.forward; dir.Normalize();
                    Camera.main.transform.position = bp + dir * 4f + Vector3.up * 0.8f; Camera.main.transform.LookAt(bp);
                    extra += $" toflame {MirrorFlameLights.FlameName(best)} at {bp};";
                }
                else extra += " toflame none;";
            }
            float renderMs = Render(Camera.main, file);
            foreach (var u in undo) u();
#if ENVIRO_3
            if (me && me.Running) extra += $" enviro clear {me.wClear:F2} cloudy {me.wCloudy:F2} overcast {me.wOvercast:F2} fog {me.wFog:F2} rain {me.wRain:F2} storm {me.wStorm:F2} snow {me.wSnow:F2} blizzard {me.wBlizzard:F2} covered {me.Covered}";
#endif
            var gr = MirrorGodRays.Instance; if (gr) extra += " godrays " + gr.State + ";";
            var hw = MirrorHdWeather.Instance; if (hw) extra += $" hdrp {hw.State}; shafts {hw.ShaftK:F2};";
            var pe = MirrorPlacedEffects.Instance; if (pe) extra += $" placed emitters {pe.ActiveEmitters} lights {pe.ActiveLights};";
#if DF_HDRP
            foreach (var lf in FindObjectsByType<UnityEngine.Rendering.HighDefinition.LocalVolumetricFog>(FindObjectsSortMode.None))
                if (lf.isActiveAndEnabled) { var lp = lf.parameters; extra += $" localfog '{lf.name}' at {lf.transform.position} size {lp.size} mfp {lp.meanFreePath:F0} albedo {lp.albedo};"; }
#endif
            if (envT) extra += $" sun: day {envT.DayI:F2} elev {envT.SunElevation:F2} light {(envT.sun ? envT.sun.intensity : 0):F2} exp {MirrorHd.LastExposureLimits} lighting {MirrorLighting.Current.Describe()};";
            extra += $" flame sheets {MirrorHdFlames.Swapped} drawn {MirrorHdFlames.Drawn} flames known {MirrorFlameLights.FlameCount}; lodBias {QualitySettings.lodBias:F1};";
#if DF_HDRP
            { var atA = MirrorAtmosphere.Instance; if (atA) extra += $" aurora {atA.AuroraActive};"; }
#endif
            var at = MirrorAtmosphere.Instance;
            var reg = at ? at.Region : default;
            var line = $"{s.name}: ({s.x:F0},{s.z:F0}) {s.hours:F1}h render {renderMs:F2} ms (1600x900, synced) frame {sumMs / Math.Max(1, frames):F2} ms avg, {maxMs:F1} max over {frames} frames; region capital {reg.capital ?? "-"} snow {reg.snow:F2} nifl {reg.niflheim:F2} forest {reg.forest:F2};{extra}";
            summary.Add(line); Debug.Log("[DFMirror] SHOTS " + line);
        }
        writing = false;
        File.WriteAllText(Path.Combine(outDir, "shots_summary.txt"), $"visuals: {MirrorVisualSettings.LoadedFrom}\n" + string.Join("\n", summary) + "\n");
        Quit(0);
    }

    /// <returns>ms per camera render (CPU + GPU: 20 renders, then a 1-pixel read-back waits for the GPU)</returns>
    static float Render(Camera cam, string file)
    {
        if (!cam) return 0;
        int w = 1600, h = 900;
        var rt = new RenderTexture(w, h, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 };
        var prev = cam.targetTexture; cam.targetTexture = rt;
        for (int k = 0; k < 6; k++) cam.Render();     // temporal cloud reprojection settles
        var px = new Texture2D(1, 1, TextureFormat.RGB24, false);
        RenderTexture.active = rt; px.ReadPixels(new Rect(0, 0, 1, 1), 0, 0); px.Apply();
        var sw = System.Diagnostics.Stopwatch.StartNew();
        for (int k = 0; k < 20; k++) cam.Render();
        RenderTexture.active = rt; px.ReadPixels(new Rect(0, 0, 1, 1), 0, 0); px.Apply();
        float ms = (float)sw.Elapsed.TotalMilliseconds / 20f;
        Destroy(px);
        RenderTexture.active = rt;
        var tex = new Texture2D(w, h, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, w, h), 0, 0); tex.Apply();
        File.WriteAllBytes(file, tex.EncodeToPNG());
        cam.targetTexture = prev; RenderTexture.active = null; Destroy(rt); Destroy(tex);
        return ms;
    }

    static void Quit(int code)
    {
#if UNITY_EDITOR
        UnityEditor.EditorApplication.Exit(code);
#else
        Application.Quit(code);
#endif
    }
}
