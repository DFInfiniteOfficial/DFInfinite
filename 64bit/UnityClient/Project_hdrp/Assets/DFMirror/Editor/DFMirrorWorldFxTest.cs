// HDRP pass 6 check (2026-10-30): world-anchored effects - numeric / structural proof without screenshots.
//   Unity -batchmode -projectPath Project_hdrp -executeMethod DFMirrorWorldFxTest.Run -quit
// Builds a scratch scene (one heightmap terrain moved under each test place, a 1920x1080 camera with a 2500 m view distance),
// drives the real MirrorHdWeather / MirrorAtmosphere fields with fixed weather while the camera runs at 8 m/s, steps the
// particle systems by hand and logs per field: counts, radial range / density profile (no bubble edge), anchoring (a particle's
// motion = wind only, not the camera's), region rules (Niflheim never rains, its blizzard stays on the island), prefill at
// load-in, floating-origin shift, CPU cost of the field scripts and of the particle simulation, and a fill-cost proxy (screen
// coverage). Also makes Resources/DFMirrorGroundFxHD.mat (keeps the ground layer shader in the build) and checks the shader.
// Writes Logs/hdrp/worldfx_check.txt next to the editor log.
#if UNITY_EDITOR
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorWorldFxTest
{
    static readonly StringBuilder log = new StringBuilder();
    static void L(string s) { log.AppendLine(s); Debug.Log("[WorldFxTest] " + s); }
    static string F(float v) => v.ToString("0.###", CultureInfo.InvariantCulture);

    public static void Run()
    {
        try { RunInner(); }
        catch (System.Exception e) { L("EXCEPTION " + e); }
        var path = Path.Combine(Path.GetDirectoryName(Application.dataPath), "..", "Logs", "hdrp", "worldfx_check.txt");
        Directory.CreateDirectory(Path.GetDirectoryName(path));
        File.WriteAllText(path, log.ToString());
        Debug.Log("[WorldFxTest] written " + Path.GetFullPath(path));
    }

    static void RunInner()
    {
        // ---- the ground layer shader + its Resources material
        var sh = Shader.Find("DFMirror/HDRP/GroundFx");
        L($"ground fx shader: {(sh ? "found" : "MISSING")}, supported {(sh && sh.isSupported)}, errors {(sh ? ShaderUtil.ShaderHasError(sh).ToString() : "-")}");
        if (sh)
        {
            foreach (var m in ShaderUtil.GetShaderMessages(sh)) L($"  shader message: {m.severity} {m.message} (line {m.line})");
            const string matPath = "Assets/DFMirror/Resources/DFMirrorGroundFxHD.mat";
            if (!File.Exists(matPath)) { AssetDatabase.CreateAsset(new Material(sh) { name = "DFMirrorGroundFxHD" }, matPath); AssetDatabase.SaveAssets(); L("created " + matPath); }
            else L(matPath + " present");
        }
        var asm = Shader.Find("DFWorld/HDRP/AmbientParticle"); L($"particle shader DFWorld/HDRP/AmbientParticle: {(asm ? "ok" : "MISSING")}; visual assets {(MirrorVisualAssets.Get() ? "ok" : "MISSING")}");

        // ---- test places from the region data
        Vector2 nif = default, alf = default, volc = default, warm = default, shore = default, autumn = default; float bn = 0, ba = 0, bv = 0, bw = -1, bs = -1, bau = 0;
        var ta = Resources.Load<TextAsset>("DFMirrorRegions");
        var centres = new List<Vector2>();
        foreach (var line in ta.text.Split('\n'))
        {
            if (line.Length == 0 || line[0] == '#') continue;
            var p = line.Trim().Split(' '); if (p.Length < 33) continue;
            centres.Add(new Vector2(float.Parse(p[1], CultureInfo.InvariantCulture) + 512, float.Parse(p[2], CultureInfo.InvariantCulture) + 512));
        }
        foreach (var c in centres)
        {
            var s = MirrorRegions.Sample(c.x, c.y);
            if (s.niflheim > bn) { bn = s.niflheim; nif = c; }
            if (s.alfar > ba) { ba = s.alfar; alf = c; }
            if (s.mood.ash > bv) { bv = s.mood.ash; volc = c; }
            if (s.autumn * s.forest > bau) { bau = s.autumn * s.forest; autumn = c; }
            float w = s.temperate * (1 - s.snow) * (1 - s.niflheim); if (w > bw) { bw = w; warm = c; }
        }
        // Niflheim shore: a point 0..1500 m off the island centre where the share crosses 0.5
        foreach (var dir in new[] { Vector2.right, Vector2.left, Vector2.up, Vector2.down })
            for (int dx = 0; dx <= 12000 && bs < 0; dx += 64)
            {
                var q = nif + dir * dx; var s = MirrorRegions.Sample(q.x, q.y);
                if (!s.valid) break;
                if (s.niflheim < 0.3f) { shore = q; bs = s.niflheim; }
            }
        L($"places: niflheim {nif} ({F(bn)}), shore {shore} ({F(bs)}), alfar {alf} ({F(ba)}), volcanic {volc} (ash {F(bv)}), autumn {autumn} ({F(bau)}), temperate {warm} ({F(bw)}); {centres.Count} region tiles");

        // ---- scratch scene
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        MirrorOrigin.Streamer = null; MirrorOrigin.X = MirrorOrigin.Y = MirrorOrigin.Z = 0;
        var td = new TerrainData { heightmapResolution = 257 };
        td.size = new Vector3(4096, 400, 4096);
        var hts = new float[257, 257];
        for (int y = 0; y < 257; y++) for (int x = 0; x < 257; x++) hts[y, x] = 0.55f + 0.08f * Mathf.PerlinNoise(x * 0.03f, y * 0.03f) + 0.02f * Mathf.PerlinNoise(x * 0.17f, y * 0.17f);
        td.SetHeights(0, 0, hts);
        var lSnow = new TerrainLayer { name = "test snow", diffuseTexture = Texture2D.whiteTexture }; var lGrass = new TerrainLayer { name = "test grass", diffuseTexture = Texture2D.grayTexture };
        td.terrainLayers = new[] { lSnow, lGrass }; td.alphamapResolution = 64;
        var am = new float[64, 64, 2]; for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) { float sn = x < 32 ? 1 : 0; am[y, x, 0] = sn; am[y, x, 1] = 1 - sn; }
        td.SetAlphamaps(0, 0, am);
        var tgo = Terrain.CreateTerrainGameObject(td); var terrain = tgo.GetComponent<Terrain>();
        var camGo = new GameObject("test cam"); var cam = camGo.AddComponent<Camera>(); cam.tag = "MainCamera";
        cam.fieldOfView = 60; cam.farClipPlane = 2500; cam.aspect = 16f / 9f;
        var host = new GameObject("fx host");
        var hw = host.AddComponent<MirrorHdWeather>();
        var atm = host.AddComponent<MirrorAtmosphere>();
        MirrorFx.TestDt = 1f / 60f;

        Scenario("temperate rain storm", warm, hw, atm, cam, terrain, rain: 1, snow: 0, storm: 0.7f, wind: 0.8f, blizzard: 0, day: 0.8f, checkNoRain: false);
        Scenario("Niflheim (server rain + storm stage)", nif, hw, atm, cam, terrain, rain: 1, snow: 0, storm: 0.8f, wind: 1f, blizzard: 1, day: 0.8f, checkNoRain: true);
        Scenario("Niflheim shore (blizzard border, server rain)", shore, hw, atm, cam, terrain, rain: 1, snow: 0, storm: 0.3f, wind: 0.9f, blizzard: 0.5f, day: 0.8f, checkNoRain: false, border: true);
        Scenario("Alfar lands (clear)", alf, hw, atm, cam, terrain, rain: 0, snow: 0, storm: 0, wind: 0.2f, blizzard: 0, day: 0.6f, checkNoRain: false);
        Scenario("volcanic (clear)", volc, hw, atm, cam, terrain, rain: 0, snow: 0, storm: 0, wind: 0.3f, blizzard: 0, day: 0.6f, checkNoRain: false);
        Scenario("autumn forest (clear)", autumn, hw, atm, cam, terrain, rain: 0, snow: 0, storm: 0, wind: 0.5f, blizzard: 0, day: 0.6f, checkNoRain: false);
        PlacedStats();
        MirrorFx.TestDt = 0;
    }

    static IEnumerable<MirrorFxField> All(MirrorHdWeather hw, MirrorAtmosphere atm)
    {
        foreach (var f in hw.Fields) yield return f;
        foreach (var f in atm.WorldFields) yield return f;
    }

    static void Scenario(string name, Vector2 at, MirrorHdWeather hw, MirrorAtmosphere atm, Camera cam, Terrain terrain,
        float rain, float snow, float storm, float wind, float blizzard, float day, bool checkNoRain, bool border = false)
    {
        L("");
        L($"=== {name} at ({F(at.x)}, {F(at.y)})");
        { var c0 = MirrorWorldCells.At(at.x, at.y); L($"cell: niflheim {F(c0.niflheim)} blizzard {F(c0.blizzard)} cold {F(c0.cold)} snow {F(c0.snow)} alfar {F(c0.alfar)} ash {F(c0.ash)} autumn {F(c0.autumn)} mist {F(c0.mist)}"); }
        // clear every field (a scenario is a fresh load-in)
        foreach (var f in All(hw, atm)) if (f.ps) { f.ps.Clear(); f.ps.gameObject.SetActive(false); }
        terrain.transform.position = new Vector3(at.x - 2048, 0, at.y - 2048);
        terrain.Flush();
        var start = new Vector3(at.x - 40, 0, at.y);
        start.y = MirrorGround.Height(start.x, start.z, 0) + 1.8f;
        cam.transform.SetPositionAndRotation(start, Quaternion.Euler(8, 90, 0));
        var windDir = new Vector3(0.92f, 0, 0.39f).normalized;
        hw.SetTestWind(wind, windDir, blizzard);
        hw.SetRawWeather(rain, snow, storm, Mathf.Clamp01(rain + storm));
        atm.TestBuild(); hw.GroundFx?.ResetCache();
        const int frames = 600; const float dt = 1f / 60f; const float run = 8f;
        var swScript = new System.Diagnostics.Stopwatch(); var swSim = new System.Diagnostics.Stopwatch();
        var snap = new Dictionary<MirrorFxField, Dictionary<uint, Vector3>>();
        var first = new Dictionary<MirrorFxField, int>();
        ParticleSystem.Particle[] buf = new ParticleSystem.Particle[30000];
        float maxFrameScript = 0;
        for (int i = 0; i < frames; i++)
        {
            var p = cam.transform.position; p += new Vector3(run * dt, 0, 0); p.y = MirrorGround.Height(p.x, p.z, p.y) + 1.8f; cam.transform.position = p;
            if (i == 420)
            {
                // floating origin: the world moves by -1024 m in x (as MirrorWorldStreamer.Recentre does)
                MirrorOrigin.X += 1024; terrain.transform.position -= new Vector3(1024, 0, 0); cam.transform.position -= new Vector3(1024, 0, 0);
            }
            long t0 = swScript.ElapsedTicks; swScript.Start();
            hw.DriveWorld(cam, false, 0.5f, 1e9f);
            atm.TestDrive(cam, day, rain * (1 - (checkNoRain ? 1 : 0)), snow, storm, blizzard, wind, windDir);
            swScript.Stop();
            maxFrameScript = Mathf.Max(maxFrameScript, (swScript.ElapsedTicks - t0) * 1000f / System.Diagnostics.Stopwatch.Frequency);
            swSim.Start();
            foreach (var f in All(hw, atm)) if (f.Active) f.ps.Simulate(dt, true, false, false);
            swSim.Stop();
            if (i == 0) foreach (var f in All(hw, atm)) first[f] = f.Count;
            if (i == 300 || i == 400)
            {
                foreach (var f in All(hw, atm))
                {
                    if (!f.Active || f.Count == 0) continue;
                    int n = f.ps.GetParticles(buf);
                    if (i == 300) { var d = new Dictionary<uint, Vector3>(); for (int k = 0; k < n; k++) d[buf[k].randomSeed] = buf[k].position + new Vector3((float)MirrorOrigin.X, 0, 0); snap[f] = d; }
                }
            }
        }
        var cp = cam.transform.position;
        L($"camera ran {F(run * frames * dt)} m at {F(run)} m/s; origin shift at frame 420 (x +1024); script cost avg {F((float)swScript.Elapsed.TotalMilliseconds / frames)} ms/frame (max {F(maxFrameScript)}), particle simulation (editor, main thread; jobs in the player) {F((float)swSim.Elapsed.TotalMilliseconds / frames)} ms/frame");
        var gfx = hw.GroundFx; L($"ground layer: {(gfx != null ? gfx.State : "-")}");
        L($"Alfar haze volumes: {atm.HazeVolumes}");
        int total = 0; float coverage = 0;
        var vp = cam.projectionMatrix * cam.worldToCameraMatrix;
        float tanHalf = Mathf.Tan(cam.fieldOfView * 0.5f * Mathf.Deg2Rad);
        foreach (var f in All(hw, atm))
        {
            if (!f.Active || f.Count == 0) { if (f.LastK > 0.01f) L($"  {f.name}: 0 particles (k {F(f.LastK)})"); continue; }
            int n = f.ps.GetParticles(buf); total += n;
            // radial profile around the camera (horizontal), normalised density per ring
            float R = f.EffectiveFarR; const int B = 10; var cnt = new float[B];
            float rMax = 0, cov = 0; int moved = 0, beyond = 0; float resid = 0, drift = 0, camMove = 0;
            float maxSize = f.pr ? f.pr.maxParticleSize : 1;
            for (int k = 0; k < n; k++)
            {
                var q = buf[k].position; float r = new Vector2(q.x - cp.x, q.z - cp.z).magnitude; rMax = Mathf.Max(rMax, r);
                if (r >= R) beyond++; else cnt[(int)(r / R * B)] += 1;
                // screen coverage proxy: (projected size / screen height)^2 x aspect share, capped by maxParticleSize
                var v = cam.worldToCameraMatrix.MultiplyPoint(q);
                if (-v.z > 0.3f)
                {
                    var s3 = buf[k].GetCurrentSize3D(f.ps);
                    float sz = Mathf.Min(Mathf.Max(s3.x, s3.y) / (2f * -v.z * tanHalf), maxSize);
                    var c = vp.MultiplyPoint(q);
                    if (Mathf.Abs(c.x) < 1.1f && Mathf.Abs(c.y) < 1.1f) { float w = sz, hgt = f.aspect > 0 ? sz : sz; cov += w * hgt / (16f / 9f) * buf[k].GetCurrentColor(f.ps).a / 255f; }
                }
                if (snap.TryGetValue(f, out var sn) && sn.TryGetValue(buf[k].randomSeed, out var p0))
                {
                    // world anchoring: motion since frame 300 in Darkfall coordinates vs the wind drift (100 frames = 1.67 s)
                    var p1 = q + new Vector3((float)MirrorOrigin.X, 0, 0);
                    var dxz = new Vector2(p1.x - p0.x, p1.z - p0.z);
                    resid += (dxz - new Vector2(f.LastWind.x, f.LastWind.z) * ((frames - 1 - 300) * dt)).magnitude; drift += dxz.magnitude; moved++;
                }
            }
            camMove = run * (frames - 1 - 300) * dt;
            var prof = new StringBuilder();
            float inner = cnt[0] / Mathf.Max(1e-3f, (1 * 1) * Mathf.PI * (R / B) * (R / B));
            for (int b = 0; b < B; b++) { float area = Mathf.PI * (R / B) * (R / B) * ((b + 1) * (b + 1) - b * b); prof.Append(F(cnt[b] / area / Mathf.Max(1e-6f, inner))).Append(b < B - 1 ? " " : ""); }
            coverage += cov;
            first.TryGetValue(f, out int f0);
            L($"  {f.Stat()}; first frame {f0} (prefill), max dist {F(rMax)} m; density per ring (0..R, 1 = inner): {prof}; coverage {F(cov)} screens; " +
              $"beyond R (left behind / blown out, fading): {beyond}; " + (moved > 0 ? $"anchoring over {F((frames - 1 - 300) * dt)} s: {moved} particles moved {F(drift / moved)} m avg, {F(resid / moved)} m off their wind drift (wind {F(new Vector2(f.LastWind.x, f.LastWind.z).magnitude)} m/s; turbulence / gusts), while the camera moved {F(camMove)} m; " : "") + $"origin shifts handled {f.OriginShifts}");
        }
        L($"  total particles {total}, total screen coverage {F(coverage)} (sum of alpha x area / screen)");
        if (checkNoRain || border)
        {
            int rainIn = 0, rainAll = 0;
            foreach (var f in hw.Fields)
            {
                if (!f.name.StartsWith("rain") || !f.Active) continue;
                int n = f.ps.GetParticles(buf);
                for (int k = 0; k < n; k++) { var q = buf[k].position; var c = MirrorWorldCells.At(q.x + MirrorOrigin.X, q.z + MirrorOrigin.Z); rainAll++; if (c.niflheim > 0.5f) rainIn++; }
            }
            L($"  REGION RULE: rain particles {rainAll}, of them over Niflheim cells (share > 0.5): {rainIn} {(rainIn == 0 ? "OK" : "FAIL")}");
        }
        MirrorOrigin.X = 0;
    }

    static void PlacedStats()
    {
        L("");
        L("=== placed effects (Resources/DFMirrorPlacedFx.txt): spots per kind within the tier ranges around the densest spot");
        var ta = Resources.Load<TextAsset>("DFMirrorPlacedFx"); if (!ta) { L("missing"); return; }
        var list = new List<(char k, float x, float z)>();
        foreach (var raw in ta.text.Split('\n'))
        {
            var line = raw.Trim(); if (line.Length == 0 || line[0] == '#') continue;
            var p = line.Split(' '); if (p.Length < 4) continue;
            list.Add((p[0][0], float.Parse(p[1], CultureInfo.InvariantCulture), float.Parse(p[3], CultureInfo.InvariantCulture)));
        }
        foreach (var (kind, nearR, farR, cap) in new[] { ('S', 280f, 1800f, 400), ('V', 650f, 2500f, 200), ('T', 150f, 700f, 80) })
        {
            int best = 0, bestNear = 0; int count = 0;
            foreach (var a in list) if (a.k == kind) count++;
            int step = 0;
            foreach (var a in list)
            {
                if (a.k != kind || (step++ % 7) != 0) continue;
                int nf = 0, nn = 0;
                foreach (var b in list) { if (b.k != kind) continue; float d2 = (a.x - b.x) * (a.x - b.x) + (a.z - b.z) * (a.z - b.z); if (d2 < farR * farR) nf++; if (d2 < nearR * nearR) nn++; }
                best = Mathf.Max(best, nf); bestNear = Mathf.Max(bestNear, nn);
            }
            L($"  {kind}: {count} spots; densest place: {bestNear} within the near range {F(nearR)} m, {best} within the far range {F(farR)} m (far tier cap {cap})");
        }
    }
}
#endif
