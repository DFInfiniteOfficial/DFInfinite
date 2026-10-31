// HDRP pass 7 / 8 check (2026-10-30): race-land atmosphere - numeric / structural proof, no screenshots.
//   Unity -batchmode -projectPath Project_hdrp -executeMethod DFMirrorRegionsTest.Run -quit
// 1. shaders: GroundFx (ground-box fix) and GlowVapour compile; makes Resources/DFMirrorGlowVapourHD.mat (keeps the glow
//    shader in the build); the shadow-distance recovery used by GroundFx against HDRP's own fade formula.
// 2. region air (MirrorRegionAir) at every capital for day / dusk / moonlit night, and along a line across a land border
//    (the blend), from the real region data.
// 3. world fields + haze volumes of each race land: a scratch terrain with ridges under each capital, the real
//    MirrorAtmosphere / MirrorHdWeather driven for 600 frames while the camera runs at 8 m/s; per new field: count, range,
//    screen coverage, anchoring; haze volumes per kind; script / simulation cost; acid vapour glow by day and night.
// 4. forge spots (MirrorPlacedEffects' dwarf forges) from the placed-effects data.
// Writes Logs/hdrp/regions_check.txt.
#if UNITY_EDITOR
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorRegionsTest
{
    static readonly StringBuilder log = new StringBuilder();
    static void L(string s) { log.AppendLine(s); Debug.Log("[RegionsTest] " + s); }
    static string F(float v) => v.ToString("0.###", CultureInfo.InvariantCulture);

    public static void Run()
    {
        try { RunInner(); }
        catch (System.Exception e) { L("EXCEPTION " + e); }
        var path = Path.Combine(Path.GetDirectoryName(Application.dataPath), "..", "Logs", "hdrp", "regions_check.txt");
        Directory.CreateDirectory(Path.GetDirectoryName(path));
        File.WriteAllText(path, log.ToString());
        Debug.Log("[RegionsTest] written " + Path.GetFullPath(path));
    }

    static void ShaderCheck(string name, string matPath)
    {
        var sh = Shader.Find(name);
        L($"shader {name}: {(sh ? "found" : "MISSING")}, supported {(sh && sh.isSupported)}, errors {(sh ? ShaderUtil.ShaderHasError(sh).ToString() : "-")}");
        if (!sh) return;
        foreach (var m in ShaderUtil.GetShaderMessages(sh)) L($"  shader message: {m.severity} {m.message} (line {m.line})");
        if (matPath != null)
        {
            if (!File.Exists(matPath)) { AssetDatabase.CreateAsset(new Material(sh) { name = Path.GetFileNameWithoutExtension(matPath) }, matPath); AssetDatabase.SaveAssets(); L("  created " + matPath); }
            else L("  " + matPath + " present");
        }
    }

    static void SetClock(float hour, float night, float moonLux)
    {
        var s = MirrorLighting.Current; s.clock = "test"; s.hour = hour; s.night = night; s.moonLux = moonLux; s.day = 1 - night; MirrorLighting.Current = s;
    }

    static void RunInner()
    {
        // ---- 1. shaders
        ShaderCheck("DFMirror/HDRP/GroundFx", null);
        ShaderCheck("DFMirror/HDRP/GlowVapour", "Assets/DFMirror/Resources/DFMirrorGlowVapourHD.mat");
        // GroundFx rebuilds the shadow distance from HDRP's fade data: alpha = d^2 * scale + bias, = 1 at maxShadowDistance^2
        foreach (var (maxD, border) in new[] { (400f, 0.15f), (1000f, 0.15f), (512f, 0f), (1500f, 0.3f) })
        {
            float fd = maxD * maxD, scale, bias;
            if (border < 0.0001f) { scale = 1000f; bias = -fd * 1000f; }
            else { float b = (1 - border) * (1 - border), near = b * fd; scale = 1f / (fd - near); bias = -near * scale; }
            float rec = Mathf.Sqrt(Mathf.Max(1, (1 - bias) / scale));
            L($"  shadow distance {F(maxD)} m (border {F(border)}): recovered {F(rec)} m; overlay shadow faded from {F(rec * 0.7f)} m to {F(rec * 0.97f)} m (HDRP's own last-cascade fade: from {F(maxD * (1 - border))} m)");
        }

        // ---- 2. region air
        L("");
        L("=== region air at the capitals (fogTint multiplies the HDRP fog scatter colour; density / lamp filter are published for the lighting controller)");
        foreach (var cap in MirrorRegions.Capitals)
        {
            var s = MirrorRegions.Sample(cap.x, cap.z);
            var c = MirrorWorldCells.At(cap.x, cap.z);
            L($"{cap.name} ({cap.race}) at ({F(cap.x)}, {F(cap.z)}): race human {F(s.race[0])} dwarf {F(s.race[1])} alfar {F(s.race[2])} mahirim {F(s.race[3])} mirdain {F(s.race[4])} ork {F(s.race[5])}; snow {F(c.snow)} forest {F(c.forest)} ash {F(c.ash)}");
            foreach (var (label, hour, night, moon) in new[] { ("day 13:00", 13f, 0f, 0f), ("dusk 18:20", 18.33f, 0.5f, 0.1f), ("moonlit night 01:00", 1f, 1f, 0.3f), ("dark night 03:00", 3f, 1f, 0.01f) })
            {
                SetClock(hour, night, moon);
                MirrorRegionAir.Update(s.race, 1f, 100f);   // converged
                L($"  {label}: {MirrorRegionAir.Current.Describe()}");
            }
        }
        // the blend across a border: Sanguine (human) -> Flaming Skull (ork), every 400 m
        L("");
        L("=== border blend Sanguine -> Flaming Skull (day): race shares and the fog tint every 400 m");
        SetClock(13f, 0, 0);
        var ca = MirrorRegions.Capitals[0]; var cb = System.Array.Find(MirrorRegions.Capitals, x => x.race == "ork");
        float len = Mathf.Sqrt((cb.x - ca.x) * (cb.x - ca.x) + (cb.z - ca.z) * (cb.z - ca.z));
        for (float d = 0; d <= len; d += 400f)
        {
            float t = d / len; var s = MirrorRegions.Sample(ca.x + (cb.x - ca.x) * t, ca.z + (cb.z - ca.z) * t);
            MirrorRegionAir.Update(s.race, 1f, 100f);
            var st = MirrorRegionAir.Current;
            L($"  {F(d)} m: human {F(s.race[0])} ork {F(s.race[5])} -> tint ({F(st.fogTint.r)},{F(st.fogTint.g)},{F(st.fogTint.b)}) density x{F(st.fogDensity)}");
        }
        // easing over time (a teleport into Ork land, 60 fps)
        {
            MirrorRegionAir.Update(new float[6] { 1, 0, 0, 0, 0, 0 }, 1f, 100f);
            var ork = new float[6] { 0, 0, 0, 0, 0, 1 }; var sb = new StringBuilder();
            for (int i = 0; i <= 600; i++) { MirrorRegionAir.Update(ork, 1f, 1f / 60f); if (i % 60 == 0) sb.Append(F(MirrorRegionAir.Current.ork)).Append(' '); }
            L($"  easing after crossing into Ork land, ork share once a second: {sb}");
        }

        // ---- 3. fields + haze
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        MirrorOrigin.Streamer = null; MirrorOrigin.X = MirrorOrigin.Y = MirrorOrigin.Z = 0;
        var td = new TerrainData { heightmapResolution = 513 };
        td.size = new Vector3(4096, 600, 4096);
        var hts = new float[513, 513];
        // rolling hills + sharp ridges (|noise| creases): crests for the peak snow, flats / valleys for the rest
        for (int y = 0; y < 513; y++) for (int x = 0; x < 513; x++)
            {
                float rdg = 1 - Mathf.Abs(Mathf.PerlinNoise(x * 0.012f + 3, y * 0.012f + 7) * 2 - 1);
                hts[y, x] = 0.40f + 0.05f * Mathf.PerlinNoise(x * 0.02f, y * 0.02f) + 0.12f * rdg * rdg * rdg;
            }
        td.SetHeights(0, 0, hts);
        var tgo = Terrain.CreateTerrainGameObject(td); var terrain = tgo.GetComponent<Terrain>();
        var camGo = new GameObject("test cam"); var cam = camGo.AddComponent<Camera>(); cam.tag = "MainCamera";
        cam.fieldOfView = 60; cam.farClipPlane = 2500; cam.aspect = 16f / 9f;
        var host = new GameObject("fx host");
        var hw = host.AddComponent<MirrorHdWeather>();
        var atm = host.AddComponent<MirrorAtmosphere>();
        var pe = host.AddComponent<MirrorPlacedEffects>();
        MirrorFx.TestDt = 1f / 60f;
        var newFields = new HashSet<string> { "ork embers", "ork ash dust", "mirdain pollen", "mirdain light motes", "mirdain low mist", "dwarf peak snow", "mahirim ground fog", "falling leaves", "acid vapour", "ash", "ash haze", "lava embers", "mahirim fog banks", "mirdain petals", "mirdain wisps", "dwarf summit clouds", "dwarf snow eddies", "snow near", "snow veils", "rain near", "spindrift", "snow mist" };
        foreach (var cap in MirrorRegions.Capitals)
        {
            Scenario(cap.name + " (day 13:00)", new Vector2(cap.x, cap.z), hw, atm, cam, terrain, 13f, 0f, newFields);
            Scenario(cap.name + " (evening 18:20)", new Vector2(cap.x, cap.z), hw, atm, cam, terrain, 18.33f, 0.5f, newFields);
            Scenario(cap.name + " (night 01:00)", new Vector2(cap.x, cap.z), hw, atm, cam, terrain, 1f, 1f, newFields);
        }
        MirrorFx.TestDt = 0;

        // ---- 4. forges
        pe.TestLoad();
        L("");
        L($"=== dwarf forges: {pe.ForgeSpots} placed fires within 2.2 km of Ymir's Tear in dwarf land get forge smoke + sparks (near 16 within 320 m, far tier to 1.8 km, cap 300)");
    }

    static IEnumerable<MirrorFxField> All(MirrorHdWeather hw, MirrorAtmosphere atm) { foreach (var f in hw.Fields) yield return f; foreach (var f in atm.WorldFields) yield return f; }

    static void Scenario(string name, Vector2 at, MirrorHdWeather hw, MirrorAtmosphere atm, Camera cam, Terrain terrain, float hour, float night, HashSet<string> show)
    {
        L("");
        L($"=== {name} at ({F(at.x)}, {F(at.y)})");
        SetClock(hour, night, 0.3f);
        foreach (var f in All(hw, atm)) if (f.ps) { f.ps.Clear(); f.ps.gameObject.SetActive(false); }
        terrain.transform.position = new Vector3(at.x - 2048, 0, at.y - 2048);
        terrain.Flush();
        var start = new Vector3(at.x - 40, 0, at.y);
        start.y = MirrorGround.Height(start.x, start.z, 0) + 1.8f;
        cam.transform.SetPositionAndRotation(start, Quaternion.Euler(8, 90, 0));
        var windDir = new Vector3(0.92f, 0, 0.39f).normalized;
        float wind = 0.5f, day = 1 - night;
        hw.SetTestWind(wind, windDir, 0);
        hw.SetRawWeather(0, 0, 0, 0);
        atm.TestBuild();
        const int frames = 600; const float dt = 1f / 60f; const float run = 8f;
        var swScript = new System.Diagnostics.Stopwatch(); var swSim = new System.Diagnostics.Stopwatch();
        var snap = new Dictionary<MirrorFxField, Dictionary<uint, Vector3>>();
        var buf = new ParticleSystem.Particle[30000];
        for (int i = 0; i < frames; i++)
        {
            var p = cam.transform.position; p += new Vector3(run * dt, 0, 0); p.y = MirrorGround.Height(p.x, p.z, p.y) + 1.8f; cam.transform.position = p;
            swScript.Start();
            hw.DriveWorld(cam, false, 0.5f, 1e9f);
            atm.TestDrive(cam, day, 0, 0, 0, 0, wind, windDir);
            swScript.Stop();
            swSim.Start();
            foreach (var f in All(hw, atm)) if (f.Active) f.ps.Simulate(dt, true, false, false);
            swSim.Stop();
            if (i == 300) foreach (var f in All(hw, atm)) { if (!f.Active || f.Count == 0) continue; int n = f.ps.GetParticles(buf); var d = new Dictionary<uint, Vector3>(); for (int k = 0; k < n; k++) d[buf[k].randomSeed] = buf[k].position; snap[f] = d; }
        }
        var cp = cam.transform.position;
        L($"script cost (weather + atmosphere fields + haze) avg {F((float)swScript.Elapsed.TotalMilliseconds / frames)} ms/frame, particle simulation (editor main thread) {F((float)swSim.Elapsed.TotalMilliseconds / frames)} ms/frame");
        L($"haze volumes: Alfar {atm.HazeVolumes}, race lands {(atm.RegionHaze != null ? atm.RegionHaze.Stat() : "-")}");
        L($"acid vapour night glow (pre-exposed rgb): ({F(atm.AcidGlow.r)},{F(atm.AcidGlow.g)},{F(atm.AcidGlow.b)})");
        var vp = cam.projectionMatrix * cam.worldToCameraMatrix; float tanHalf = Mathf.Tan(cam.fieldOfView * 0.5f * Mathf.Deg2Rad);
        int total = 0; float coverage = 0;
        foreach (var f in All(hw, atm))
        {
            if (!f.Active || f.Count == 0) { if (show.Contains(f.name) && f.LastK > 0.01f) L($"  {f.name}: 0 particles (k {F(f.LastK)})"); continue; }
            int n = f.ps.GetParticles(buf); total += n;
            float cov = 0, rMax = 0, maxSz = 0, drift = 0, resid = 0; int moved = 0;
            float maxSize = f.pr ? f.pr.maxParticleSize : 1;
            for (int k = 0; k < n; k++)
            {
                var q = buf[k].position; rMax = Mathf.Max(rMax, new Vector2(q.x - cp.x, q.z - cp.z).magnitude);
                var v = cam.worldToCameraMatrix.MultiplyPoint(q);
                if (-v.z > 0.3f)
                {
                    var s3 = buf[k].GetCurrentSize3D(f.ps);
                    float sz = Mathf.Min(Mathf.Max(s3.x, s3.y) / (2f * -v.z * tanHalf), maxSize); maxSz = Mathf.Max(maxSz, sz);
                    var c = vp.MultiplyPoint(q);
                    if (Mathf.Abs(c.x) < 1.1f && Mathf.Abs(c.y) < 1.1f) cov += sz * sz / (16f / 9f) * buf[k].GetCurrentColor(f.ps).a / 255f;
                }
                if (snap.TryGetValue(f, out var sn) && sn.TryGetValue(buf[k].randomSeed, out var p0))
                {
                    var dxz = new Vector2(q.x - p0.x, q.z - p0.z);
                    resid += (dxz - new Vector2(f.LastWind.x, f.LastWind.z) * ((frames - 1 - 300) * dt)).magnitude; drift += dxz.magnitude; moved++;
                }
            }
            coverage += cov;
            if (show.Contains(f.name))
                L($"  {f.Stat()}; max dist {F(rMax)} m; largest sprite {F(maxSz * 100)} % of the screen height; coverage {F(cov)} screens" +
                  (moved > 0 ? $"; anchoring: {moved} particles moved {F(drift / moved)} m in {F((frames - 1 - 300) * dt)} s, {F(resid / moved)} m off their wind drift, camera moved {F(run * (frames - 1 - 300) * dt)} m" : ""));
        }
        L($"  total atmosphere particles {total}, screen coverage {F(coverage)} (sum of alpha x area / screen)");
    }
}
#endif
