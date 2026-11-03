// MODERN OCEAN swimmer test (Project_hdrp, 2026-11-01): does the swimmer the client's physics floats on the server's wave
// formula sit ON the sea Unity draws? Only with -dfOceanModernTest <outDir> and a PRIVATE -dfMirrorName (editor play mode in
// batch: DFMirrorOceanModernTest.Run). A fake writer publishes a v1.6 header (ocean mode modern, seed, scale, wave time) and a
// swimming local player at open sea next to the B29 coast whose root follows the formula exactly like the native physics does
// (ocean_state.hpp / physics_ext.cpp oceanAdjust: root = sea + wave height - 1.5 m float depth), then per frame it compares the
// swimmer's float line (root + 1.5 m) with Crest's drawn surface at the swimmer (Crest collision query) and the formula at 4 more
// points, over time:
//   step "before": MirrorOcean switched off = the hdrp8..hdrp17 players (Crest's own FFT sea, nothing knows the formula);
//   step "calm" / "storm": MirrorOcean on (scale 1 / 2) = Crest drawn from the formula.
// Crest's query results lag 1-3 frames: each result is compared with the formula of the last 4 frames (best match = lag error,
// the raw same-frame error is logged too). Pass: calm / storm swimmer error RMS < 0.15 m, max < 0.45 m, bob range > 0.3 m.
// Output: <outDir>\ocean_modern_<step>.csv (time, float line, Crest surface, formula) + ocean_modern_summary.txt; exit 0 = pass.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;
using DFMirror;
using UnityEngine;
using WaveHarmonic.Crest;

[DefaultExecutionOrder(-2000)]
public class MirrorOceanModernTestDriver : MonoBehaviour
{
    const double Sea = 214.8376;
    const uint Seed = 20261028;   // the live server's seed (sfmiddleware64_client.log "[ocean] mode=modern seed=20261028")
    static readonly CultureInfo Inv = CultureInfo.InvariantCulture;

    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void Init()
    {
        if (MirrorArgs.Get("-dfOceanModernTest") == null || FindFirstObjectByType<MirrorOceanModernTestDriver>()) return;
        new GameObject("DFMirror Ocean Modern Test").AddComponent<MirrorOceanModernTestDriver>();
    }

    MirrorFakeWriter writer; string outDir, mapping;
    bool writing; double t, wave0; float scale = 1, storm;
    MirrorFakeWriter.FakeCharacter swimmer;
    double sx, sz;
    DFOceanWaves waves; readonly float[] ph = new float[DFOceanWaves.Components];
    int fails; readonly List<string> summary = new List<string>();

    void Awake()
    {
        outDir = MirrorArgs.Get("-dfOceanModernTest"); mapping = MirrorArgs.Get("-dfMirrorName");
        if (string.IsNullOrEmpty(mapping) || string.Equals(mapping, MirrorProtocol.MappingName, StringComparison.OrdinalIgnoreCase))
        { Debug.LogError("[DFMirror] OCEANMODERN refuses to run without a private -dfMirrorName"); Finish(2); enabled = false; return; }
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(mapping) { fov = 60, near = 0.1f, far = 4000, orbitSeconds = 1e9, minorVersion = 6 };
        writer.GroundY = (x, z) => Sea;
        wave0 = DFOceanWaves.WaveTime((long)(DateTime.UtcNow - DateTime.UnixEpoch).TotalMilliseconds);
        Debug.Log("[DFMirror] OCEANMODERN writer on " + mapping);
    }

    void Start() { if (writer != null) StartCoroutine(Run()); }
    void OnDestroy() { writer?.Dispose(); writer = null; }

    double WaveTimeNow => (wave0 + t) % DFOceanWaves.DaySeconds;

    void Update()
    {
        if (!writing || writer == null) return;
        t += Time.deltaTime;
        double wt = WaveTimeNow;
        if (waves == null || waves.scale != scale) waves = new DFOceanWaves(Seed, scale);
        waves.PhasesAt(wt, ph);
        // the native physics: the swimmer's root floats 1.5 m under the WAVE surface at its column
        swimmer.y = Sea + waves.HeightAt(ph, (float)sx, (float)sz) - 1.5;
        writer.oceanMode = 1; writer.oceanSeed = Seed; writer.oceanScale = scale; writer.oceanFlags = 1; writer.oceanWaveTime = wt;
        writer.waterSurfaceY = (float)(swimmer.y + 1.5);
        writer.waterFlags = MirrorProtocol.WaterSurfaceFound | MirrorProtocol.WaterLocalSwimming;
        writer.WriteFrame(t, 13, storm * 0.8f, 0, storm, storm > 0 ? 1 : 0.2f, 0);
    }

    // batchmode editor: no game view repaints, so no camera renders by itself and Crest (which updates its LODs, inputs and
    // query readbacks from the camera's render) never runs - render the main camera into a small target every frame
    RenderTexture rt;
    void LateUpdate()
    {
        if (!writing || !Application.isBatchMode) return;
        var cam = Camera.main; if (!cam) return;
        if (!rt) rt = new RenderTexture(640, 360, 24) { name = "ocean modern test" };
        var prev = cam.targetTexture; cam.targetTexture = rt;
        try { cam.Render(); } finally { cam.targetTexture = prev; }
    }

    static MirrorFakeWriter.FakeCharacter Char(string model, uint kind, double x, double y, double z, float yaw)
    {
        var p = MirrorCharacterLibrary.FindNow(model);
        var d = p ? p.GetComponent<MirrorSkeletonDriver>() : null;
        var fc = new MirrorFakeWriter.FakeCharacter { model = model, kind = kind, x = x, y = y, z = z, yawDegrees = yaw };
        int nb = d && d.bones != null ? d.bones.Length : 0;
        fc.refPos = new float[nb * 3]; fc.refRot = new float[nb * 4]; fc.boneNames = new string[nb];
        for (int i = 0; i < nb; i++)
        {
            fc.refPos[3 * i] = d.refPos[i].x; fc.refPos[3 * i + 1] = d.refPos[i].y; fc.refPos[3 * i + 2] = d.refPos[i].z;
            fc.refRot[4 * i] = d.refRot[i].x; fc.refRot[4 * i + 1] = d.refRot[i].y; fc.refRot[4 * i + 2] = d.refRot[i].z; fc.refRot[4 * i + 3] = d.refRot[i].w;
            fc.boneNames[i] = d.bones[i] ? d.bones[i].name : "";
        }
        fc.animate = nb > 0;
        return fc;
    }

    void Cam(double cx, double cz, double r, double hgt, double look)
    {
        writer.centerX = cx; writer.centerY = Sea; writer.centerZ = cz; writer.radius = r; writer.height = hgt; writer.lookHeight = look;
    }

    IEnumerator Run()
    {
        yield return null;
#if UNITY_EDITOR
        for (float w0 = Time.realtimeSinceStartup; Time.realtimeSinceStartup - w0 < 8;) yield return null;
#endif
        var ocean = MirrorOcean.Instance;
        if (!ocean) { Fail("MirrorOcean not in the scene (Init did not add it)"); Finish(5); yield break; }
        ocean.enabled = false;   // step "before" first: the hdrp17 player (no MirrorOcean at all)
        var ws = MirrorWorldStreamer.Instance;
        if (!ws) { Fail("no MirrorWorldStreamer in the scene"); Finish(3); yield break; }
        double ax = ParseArg("-dfOceanX", -14875.8), az = ParseArg("-dfOceanZ", -12668.3);
        sx = ax; sz = az;
        swimmer = Char("hum_m", 1, sx, Sea - 1.5, sz, 30);
        writer.characters.Clear(); writer.characters.Add(swimmer);
        Cam(ax, az, 60, 40, 0);
        writing = true;
        yield return WaitReady(ws, "coast");
        bool found = false;
        for (int r = 0; r <= 900 && !found; r += 30)
            for (int a = 0; a < 360 && !found; a += 12)
            {
                double x = ax + r * Math.Sin(a * Math.PI / 180), z = az + r * Math.Cos(a * Math.PI / 180);
                bool deep = true;
                for (int k = -2; k <= 2 && deep; k++) for (int m = -2; m <= 2 && deep; m++) { var g = Ground(x + k * 15, z + m * 15); deep = !double.IsNaN(g) && g < Sea - 7; }
                if (deep) { sx = x; sz = z; found = true; }
            }
        Log($"open sea at ({sx:F0}, {sz:F0}) {(found ? "" : "NOT FOUND - using the coast point")}");
        if (!found) fails++;
        swimmer.x = sx; swimmer.z = sz;
        Cam(sx, sz, 6, 1.5, 0.2);
        yield return WaitReady(ws, "sea");
        for (int i = 0; i < 60; i++) yield return null;

        yield return Measure("before", 8f, expectMatch: false);
        ocean.enabled = true;
        for (float w = Time.realtimeSinceStartup; Time.realtimeSinceStartup - w < 3;) yield return null;   // modern switch, Crest re-sims
        if (!MirrorOcean.Modern) Fail("MirrorOcean did not switch to the modern ocean from the v1.6 header");
        yield return Measure("calm", 8f, expectMatch: true);
        scale = 2f; storm = 1f;
        for (float w = Time.realtimeSinceStartup; Time.realtimeSinceStartup - w < 3;) yield return null;
        yield return Measure("storm", 8f, expectMatch: true);

        summary.Insert(0, fails == 0 ? "PASS" : $"FAIL ({fails})");
        File.WriteAllText(Path.Combine(outDir, "ocean_modern_summary.txt"), string.Join("\n", summary) + "\n");
        Log("summary:\n" + string.Join("\n", summary));
        Finish(fails == 0 ? 0 : 1);
    }

    // per frame: the float line (root + 1.5 m) of the drawn swimmer, Crest's height there and at 4 more points
    IEnumerator Measure(string step, float seconds, bool expectMatch)
    {
        var water = MirrorCrestWater.Water;
        if (!water) { Fail(step + ": no Crest water"); yield break; }
        var provider = water.CollisionProvider;
        int hash = 0x0CEA7E57 + step.GetHashCode() % 1000;
        var pts = new Vector3[5]; var hts = new float[5];
        var offs = new[] { Vector2.zero, new Vector2(25, 0), new Vector2(-25, 0), new Vector2(0, 25), new Vector2(0, -25) };
        var hist = new List<float[]>();   // the formula (Unity y) at the 5 points, last frames
        var lines = new List<float>();    // the swimmer's float line, last frames
        var csv = new StringBuilder("t,float_line,crest_at_swimmer,formula_at_swimmer,lag_err,raw_err\n");
        double sum2 = 0, sumP2 = 0, maxE = 0, rawSum2 = 0; int n = 0, nP = 0; float minY = float.MaxValue, maxY = float.MinValue;
        var go = FindSwimmer(); int drawn = 0, notReady = 0;
        float end = Time.realtimeSinceStartup + seconds;
        while (Time.realtimeSinceStartup < end)
        {
            yield return null;
            if (!go) go = FindSwimmer();
            if (waves == null) continue;
            float flat = MirrorOrigin.ToUnity(0, Sea, 0).y;
            var off = -MirrorOrigin.ToUnity(0, 0, 0);
            // the drawn root: MirrorActors writes MirrorOrigin.ToUnity(actor pose) to the actor's transform; a placeholder actor (no
            // character prefab in this test) is hidden and never reported, so fall back to the same mapping of the published pose
            var root = go ? go.transform.position : MirrorOrigin.ToUnity(swimmer.x, swimmer.y, swimmer.z);
            if (go) drawn++;
            var f = new float[5];
            for (int i = 0; i < 5; i++)
            {
                pts[i] = new Vector3(root.x + offs[i].x, flat, root.z + offs[i].y);
                f[i] = flat + waves.HeightAt(ph, pts[i].x + off.x, pts[i].z + off.z);
            }
            float line = root.y + 1.5f;
            hist.Add(f); if (hist.Count > 5) hist.RemoveAt(0);
            lines.Add(line); if (lines.Count > 5) lines.RemoveAt(0);
            int st = provider.Query(hash, 0f, pts, hts, null, null);
            if ((st & 1) != 0) { notReady++; continue; }
            if (hist.Count < 5) continue;
            minY = Mathf.Min(minY, line); maxY = Mathf.Max(maxY, line);
            // the drawn swimmer vs the drawn sea (lag: Crest's result belongs to one of the last frames' surfaces)
            float lagErr = float.MaxValue;
            for (int k = 0; k < lines.Count; k++) { float e = hts[0] - lines[k]; if (Mathf.Abs(e) < Mathf.Abs(lagErr)) lagErr = e; }
            float swimErr = hts[0] - line;
            sum2 += lagErr * lagErr; rawSum2 += swimErr * swimErr; maxE = Math.Max(maxE, Math.Abs(lagErr)); n++;
            for (int i = 1; i < 5; i++)
            {
                float bp = float.MaxValue;
                for (int k = 0; k < hist.Count; k++) { float e = hts[i] - hist[k][i]; if (Mathf.Abs(e) < Mathf.Abs(bp)) bp = e; }
                sumP2 += bp * bp; nP++;
            }
            csv.Append(string.Format(Inv, "{0:F3},{1:F3},{2:F3},{3:F3},{4:F3},{5:F3}\n", t, line, hts[0], f[0], lagErr, swimErr));
        }
        File.WriteAllText(Path.Combine(outDir, $"ocean_modern_{step}.csv"), csv.ToString());
        Log($"{step}: drawn swimmer frames {drawn}, Crest query not ready {notReady}");
        if (n == 0) { Fail(step + ": no Crest query results"); yield break; }
        double rms = Math.Sqrt(sum2 / n), rawRms = Math.Sqrt(rawSum2 / n), pRms = nP > 0 ? Math.Sqrt(sumP2 / nP) : double.NaN;
        string line2 = string.Format(Inv, "{0}: {1} frames, swimmer float line vs drawn sea RMS {2:F3} m (max {3:F3}, same-frame RMS {4:F3}), formula vs drawn sea at 4 points RMS {5:F3} m, swimmer bob range {6:F2} m, modern {7}",
            step, n, rms, maxE, rawRms, pRms, maxY - minY, MirrorOcean.Modern);
        bool ok = !expectMatch || (rms < 0.15 && maxE < 0.45 && maxY - minY > 0.3f);
        summary.Add((ok ? "ok   " : "FAIL ") + line2);
        if (!ok) fails++;
        Log(line2);
    }

    // the fake writer's first character is actor id 5000: MirrorActors reports the GameObject it drew it with
    GameObject swimmerGo;
    void OnEnable() { MirrorActors.ActorPlaced += Placed; }
    void OnDisable() { MirrorActors.ActorPlaced -= Placed; }
    void Placed(GameObject go, in MirrorActorState a) { if (a.id == 5000) swimmerGo = go; }
    GameObject FindSwimmer() => swimmerGo;

    IEnumerator WaitReady(MirrorWorldStreamer ws, string what)
    {
        float t0 = Time.realtimeSinceStartup;
        while (MirrorReader.Instance == null || !MirrorReader.Instance.HasFrame) { if (Time.realtimeSinceStartup - t0 > 120) { Fail("reader never saw a frame"); yield break; } yield return null; }
        for (int i = 0; i < 10; i++) yield return null;
        while (!(ws.Ready && ws.CoverAlpha <= 0)) { if (Time.realtimeSinceStartup - t0 > 240) { Fail(what + " not ready after 240 s"); yield break; } yield return null; }
        for (float w = Time.realtimeSinceStartup; ws.PendingCount > 0 && Time.realtimeSinceStartup - w < 30;) yield return null;
        for (int i = 0; i < 20; i++) yield return null;
    }

    static double ParseArg(string n, double def) => double.TryParse(MirrorArgs.Get(n), NumberStyles.Float, Inv, out var v) ? v : def;

    static double Ground(double x, double z)
    {
        var p = MirrorOrigin.ToUnity(x, 0, z);
        var sh = MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift.y : 0;
        foreach (var tr in Terrain.activeTerrains)
        {
            var tp = tr.transform.position; var size = tr.terrainData.size;
            if (p.x >= tp.x && p.x <= tp.x + size.x && p.z >= tp.z && p.z <= tp.z + size.z) return tr.SampleHeight(new Vector3(p.x, 0, p.z)) + tp.y + sh;
        }
        return double.NaN;
    }

    void Fail(string msg) { fails++; summary.Add("FAIL " + msg); Debug.LogError("[DFMirror] OCEANMODERN " + msg); }
    static void Log(string msg) => Debug.Log("[DFMirror] OCEANMODERN " + msg);
    static void Finish(int code)
    {
#if UNITY_EDITOR
        UnityEditor.EditorApplication.Exit(code);
#else
        Application.Quit(code);
#endif
    }
}
