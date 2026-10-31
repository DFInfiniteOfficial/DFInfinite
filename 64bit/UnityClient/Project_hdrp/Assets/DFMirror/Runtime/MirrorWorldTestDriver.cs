// Headless whole-world test (DFMirror_World): only with -dfMirrorWorldTest <outDir> (editor play mode in batch, or a
// -batchmode player). Publishes fake client frames on a PRIVATE mapping (-dfMirrorName, never Local\DF64UnityMirror_v1)
// at spread-out locations with teleports between them, waits for MirrorWorldStreamer, renders PNGs and checks:
//  - the cover was up on every frame between a jump and "ready" (no empty-world frame shown),
//  - Unity terrain height at the camera == Darkfall height (64bit\UnityClient\World\Export\<tile>\heights.f32, read-only),
//  - terrain present around the camera (ring samples), image not black / flat.
// AUDIT3 (2026-10-27): w14 = inside the N23 dungeon (2 km under N23; MirrorWorldStreamer streams Assets/DFMirror/Dungeons scenes):
// the dungeon scene must be loaded and the camera reported inside it; then header bit6 (client scene: 5 fps, streaming paused,
// camera hidden, resumed after) and the writer's no-planet sun (the last sun is kept) are checked; w15 = back on the surface.
using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using DFMirror;
using UnityEngine;

[DefaultExecutionOrder(-2000)]
public class MirrorWorldTestDriver : MonoBehaviour
{
    static string ExportRoot => DFPaths.WorldExport;

    struct Shot
    {
        public string name; public double x, z; public double t, radius, height; public float hours; public bool teleport;
        // Build7: absY = orbit centre height (Darkfall y) instead of the ground (caves, under water); waterY = the client's
        // water surface for the v1.5 water flags (NaN = none; camera below it -> CameraUnderwater)
        public double absY, waterY, lookH;
        // 2026-10-28 HDRP port: explicit eye / target (Darkfall coordinates; rel = heights above the exported ground), turned into
        // the writer's orbit in Aim (centre = target, radius / angle / height from the eye); extra = visual-only check
        public bool pose, rel, extra; public double ex, ey, ez, ax, ay, az;
        public static Shot Pose(string n, double ex, double ey, double ez, double ax, double ay, double az, float hours = 13, bool rel = false)
            => new Shot(n, ax, az, 0, 1, 1, hours) { pose = true, rel = rel, extra = true, ex = ex, ey = ey, ez = ez, ax = ax, ay = ay, az = az };
        public Shot(string n, double x, double z, double t, double r, double h, float hours = 13, bool teleport = true, double absY = double.NaN, double waterY = double.NaN, double lookH = 5)
        { name = n; this.x = x; this.z = z; this.t = t; radius = r; height = h; this.hours = hours; this.teleport = teleport; this.absY = absY; this.waterY = waterY; this.lookH = lookH; pose = rel = extra = false; ex = ey = ez = ax = ay = az = 0; }
    }

    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void Init()
    {
        if (MirrorArgs.Get("-dfMirrorWorldTest") == null || FindFirstObjectByType<MirrorWorldTestDriver>()) return;
        new GameObject("DFMirror World Test").AddComponent<MirrorWorldTestDriver>();
    }

    MirrorFakeWriter writer;
    string outDir, mapping;
    double wt;            // fake game time
    Shot cur; bool writing;
    int fails;
    readonly List<string> summary = new List<string>();

    void Awake()
    {
        outDir = MirrorArgs.Get("-dfMirrorWorldTest");
        mapping = MirrorArgs.Get("-dfMirrorName");
        if (string.IsNullOrEmpty(mapping) || string.Equals(mapping, MirrorProtocol.MappingName, StringComparison.OrdinalIgnoreCase))
        {
            Debug.LogError("[DFMirror] WORLDTEST refuses to run without a private -dfMirrorName (the live client owns " + MirrorProtocol.MappingName + ")");
            Finish(2); enabled = false; return;
        }
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(mapping) { fov = 60, near = 0.3f, far = 4000, orbitSeconds = 60 };
        writer.GroundY = (x, z) => { var g = UnityGround(x, z); return double.IsNaN(g) ? ExportGround(x, z) : g; };
        Debug.Log("[DFMirror] WORLDTEST writer on " + mapping);
    }

    void Start()
    {
        if (writer == null) return;
        var r = MirrorReader.Instance;
        if (r && r.mappingName != mapping) Debug.LogError("[DFMirror] WORLDTEST reader is on " + r.mappingName);
        StartCoroutine(Run());
    }

    void OnDestroy() { writer?.Dispose(); writer = null; }

    void Update()
    {
        if (!writing || writer == null) return;
        wt += 1 / 60.0;
        bool storm = cur.name != null && cur.name.Contains("storm");
        writer.WriteFrame(cur.t, cur.hours, storm ? 0.8f : 0, 0, storm ? 1 : 0, storm ? 1 : -1, 6);
    }

    void Aim(Shot s)
    {
        if (s.pose)
        {
            double eyeY = s.rel ? ExportGround(s.ex, s.ez) + s.ey : s.ey, atY = s.rel ? ExportGround(s.ax, s.az) + s.ay : s.ay;
            double dx = s.ex - s.ax, dz = s.ez - s.az;
            s.radius = Math.Max(0.5, Math.Sqrt(dx * dx + dz * dz));
            s.t = Math.Atan2(dx, -dz) / (2 * Math.PI) * 60;   // writer: x = cx + sin(a) r, z = cz - cos(a) r, a = t / 60 * 2 pi
            s.absY = atY; s.height = eyeY - atY; s.lookH = 0; s.teleport = true;
        }
        cur = s;
        writer.centerX = s.x; writer.centerZ = s.z;
        double g = ExportGround(s.x, s.z);
        writer.centerY = !double.IsNaN(s.absY) ? s.absY : double.IsNaN(g) ? 250 : g;
        writer.radius = s.radius; writer.height = s.height; writer.lookHeight = s.lookH;
        // camera must not sit under the ground on its side of the orbit (except absolute shots: caves)
        writer.CameraPose(s.t, out double cx, out double cy, out double cz, out _, out _, out _, out _);
        double gc = ExportGround(cx, cz);
        if (double.IsNaN(s.absY) && !double.IsNaN(gc) && cy < gc + 2 && !s.name.Contains("dungeon")) { writer.height += gc + 2 - cy; cy = gc + 2; }
        bool under = !double.IsNaN(s.waterY) && cy < s.waterY;
        writer.minorVersion = double.IsNaN(s.waterY) ? MirrorProtocol.MinorVersion : 5u;   // v1.5 header carries the water fields
        writer.waterSurfaceY = double.IsNaN(s.waterY) ? 0 : (float)s.waterY;
        writer.waterFlags = double.IsNaN(s.waterY) ? 0u : MirrorProtocol.WaterSurfaceFound | (under ? MirrorProtocol.WaterCameraUnder : 0u);
        if (!double.IsNaN(s.waterY)) Debug.Log($"[DFMirror] WORLDTEST {s.name}: water surface {s.waterY:F2}, camera y {cy:F2}, underwater {under}");
        writing = true;
    }

    IEnumerator Run()
    {
        var shots = new[]
        {
            new Shot("w01_u19_village", 4517, -2867, 0, 140, 55),                  // cold start: first camera ever
            new Shot("w02_u19_street", 4517, -2867, 22.5, 22, 2.5),               // eye height, same place (no jump)
            new Shot("w03_s18_keep", 2560, -1536, 0, 170, 70),                    // ~2.3 km hop
            new Shot("w04_coast_a14_west", -16150, 2560, 15, 650, 170),            // west map edge, looking west over the sea
            new Shot("w05_corner_dd03", 13824, 13824, 7.5, 220, 80),              // far NE corner, 42 km jump
            new Shot("w06_corner_b32", -14848, -15872, 45, 220, 80),              // opposite corner, 41 km jump
            new Shot("w07_back_u19_street", 4517, -2867, 22.5, 22, 2.5),         // back home
            // Build7: Crest water + the world chat's Shoal alpha-cut fix
            new Shot("w08_s18_river", 2449.5, -1551.4, 20, 95, 12, waterY: 228.472),          // world chat's s18_river view
            new Shot("w09_lake_s19", 2276, -2242, 50, 160, 60, absY: 199.002, waterY: 199.002),       // S19 lake (s19_lake_01, 199.0)
            new Shot("w10_coast_storm", -14875.8, -12668.3, 45, 95, 12, hours: 15, absY: 214.8376, waterY: 214.8376), // B29 coast, storm
            new Shot("w11_underwater_lake", 2276, -2242, 50, 30, -5, absY: 199.002, waterY: 199.002), // eye 5 m under the S19 lake
            new Shot("w12_shoal_cave", -2180, -6355, 45, 42, -2, absY: 158),  // Shoal cave under the sea: no client water flag, must stay dry
            new Shot("w13_shoal_pillars", -2556, -6916, 10, 45, 12),                           // Shoal pillars / garlands
            // AUDIT3 W4-A: inside n23_dungeon1 (sewer, floor -2008.2, ceiling -2000.4; spot from Tools\dungeons\find_view.py)
            new Shot("w14_dungeon_n23", -2498.3, -6589.6, 10, 3.5, 1.7, absY: -2008.0, lookH: 1.4),
            new Shot("w15_surface_after_dungeon", 4517, -2867, 22.5, 22, 2.5),                 // back on the surface: dungeon left
        };
        // -dfMirrorWorldExtra: + pose shots for the HDRP port review (cliff faces, ocean tile, sequoia / jungle forests, night, caves)
        if (MirrorArgs.Has("-dfMirrorWorldExtra"))
        {
            var extra = new[]
            {
                Shot.Pose("x01_u19_cliff_wall", 4517, 283, -3007, 4517, 233, -2867),
                Shot.Pose("x02_u19_cliff_close", 4545, 275, -2995, 4505, 255, -2950),
                Shot.Pose("x03_s18_cliff_a", 2490, 234, -1250, 2405, 262, -1245),
                Shot.Pose("x04_s18_cliff_b", 2392, 234, -1345, 2395, 258, -1265),
                Shot.Pose("x05_ocean_e02", -11740, 236, 14700, -11669.7, 216, 14759.1),
                Shot.Pose("x06_sequoia_w17", 6307.61 + 18, 1.8, -956.46 + 12, 6307.61 - 30, 14, -956.46 - 25, rel: true),
                Shot.Pose("x07_jungle_z06", 9529.14 + 18, 1.8, 10783.43 + 12, 9529.14 - 30, 14, 10783.43 - 25, rel: true),
                Shot.Pose("x08_forest_s18", 2117.82 + 18, 2.5, -1273.37 + 12, 2117.82 - 30, 6, -1273.37 - 25, rel: true),
                Shot.Pose("x09_night_s18", 2640, 75, -2090, 2813, 4, -1921, hours: 1.0f, rel: true),
                Shot.Pose("x10_night_u19", 4517, 283, -3007, 4517, 233, -2867, hours: 23.5f),
                Shot.Pose("x11_cave_n23", -2222, 157.5, -6352, -2172, 160, -6356),
                Shot.Pose("x12_cave_n23_noon_out", -2180, 160, -6355, -2240, 165, -6330),
                // 2026-10-28 HDRP polish review: pond / shore (S19 lake from its bank), forest floor (S18), mountain vista with fog (U19)
                Shot.Pose("x13_pond_shore_s19", 2214, 246.5, -2246, 2290, 199.5, -2235),
                Shot.Pose("x14_forest_floor_s18", 2117.82 + 6, 1.4, -1273.37 + 4, 2117.82 - 4, 0, -1273.37 - 6, rel: true),
                Shot.Pose("x15_vista_u19", 4545, 60, -2995, 5800, -10, -1800, hours: 9.5f, rel: true),
            };
            var all = new List<Shot>(shots); all.AddRange(extra); shots = all.ToArray();
        }
        // -dfMirrorWorldShots a,b : only these shots (quick checks on a few-tile build)
        var only = MirrorArgs.Get("-dfMirrorWorldShots");
        if (!string.IsNullOrEmpty(only)) { var set = new HashSet<string>(only.Split(',')); shots = Array.FindAll(shots, x => set.Contains(x.name)); }
        // first frame
        yield return null;
#if UNITY_EDITOR
        // editor only: the environment lighting (ambient / default reflection) of a freshly opened scene is generated by a
        // background job for a few seconds and lights everything lavender-white until it is done (players ship it baked)
        for (float w0 = Time.realtimeSinceStartup; Time.realtimeSinceStartup - w0 < 8;) yield return null;
#endif
        var ws = MirrorWorldStreamer.Instance;
        if (!ws) { Debug.LogError("[DFMirror] WORLDTEST no MirrorWorldStreamer in the scene"); Finish(3); yield break; }
        MirrorHd.InstantExposure(true);   // HDRP: shots never catch the exposure mid-adaptation after a teleport (no-op in URP)
        foreach (var s in shots)
        {
            Aim(s);
            float t0 = Time.realtimeSinceStartup; int frames = 0, uncovered = 0; bool sawNotReady = false;
            bool holdSaved = false;
            // wait for the reader to see the new camera
            while (MirrorReader.Instance == null || !MirrorReader.Instance.HasFrame || Math.Abs(MirrorReader.Instance.Current.camX - CamX()) > 0.01)
            {
                if (Time.realtimeSinceStartup - t0 > 180) { Debug.LogError("[DFMirror] WORLDTEST reader never saw the frame"); Finish(4); yield break; }
                yield return null;
            }
            t0 = Time.realtimeSinceStartup;
            // per-frame: until ready, the cover must be fully opaque
            while (true)
            {
                yield return null; frames++;
                if (!ws.Ready)
                {
                    sawNotReady = true;
                    if (ws.CoverAlpha < 0.999f) uncovered++;
                    if (!holdSaved && ws.HoldTexture) { SaveRT(ws.HoldTexture, Path.Combine(outDir, $"mirror_{s.name}_hold.png")); holdSaved = true; }
                }
                if (ws.Ready && ws.CoverAlpha <= 0) break;
                if (Time.realtimeSinceStartup - t0 > 120) { Debug.LogError("[DFMirror] WORLDTEST " + s.name + " not ready after 120 s"); fails++; break; }
            }
            float readyS = Time.realtimeSinceStartup - t0;
            // let async loads settle a little further out (not required for "ready"), then render
            for (int i = 0; i < 30; i++) yield return null;
            for (float w1 = Time.realtimeSinceStartup; ws.PendingCount > 0 && Time.realtimeSinceStartup - w1 < 20;) yield return null;
            for (int i = 0; i < 5; i++) yield return null;
            var cam = Camera.main;
            var file = Path.Combine(outDir, $"mirror_{s.name}.png");
            float lum = Render(cam, file, out float minL, out float maxL);
            // height check under the camera and at the look target
            var cp = cam.transform.position; var sh = ws ? MirrorOrigin.Streamer.worldShift : Vector3.zero;
            double dcx = cp.x + sh.x, dcz = cp.z + sh.z;
            double hu = UnityGround(dcx, dcz), he = ExportGround(dcx, dcz);
            double hu2 = UnityGround(s.x, s.z), he2 = ExportGround(s.x, s.z);
            double camErr = Math.Abs(MirrorReader.Instance.Current.camY - (cp.y + sh.y));
            // ring: terrain present 8 directions x 3 distances inside the map
            int ringIn = 0, ringOk = 0;
            foreach (float dist in new[] { 200f, 700f, 1300f })
                for (int k = 0; k < 8; k++)
                {
                    double a = k * Math.PI / 4, px = dcx + Math.Sin(a) * dist, pz = dcz + Math.Cos(a) * dist;
                    if (double.IsNaN(ExportGround(px, pz))) continue; // outside the map
                    ringIn++; if (!double.IsNaN(UnityGround(px, pz))) ringOk++;
                }
            bool hOk = (double.IsNaN(he) || (!double.IsNaN(hu) && Math.Abs(hu - he) < 0.25)) && (double.IsNaN(he2) || (!double.IsNaN(hu2) && Math.Abs(hu2 - he2) < 0.25));
            // cavern tiles (Shoal) have no Unity Terrain and caves are dark: visual-only checks there
            bool cavern = s.name.Contains("shoal") || s.extra;   // extra pose shots: visual-only (ocean / cave / night views)
            bool dungeon = s.name.Contains("dungeon_");
            if (cavern || dungeon) { hOk = true; ringIn = ringOk; }
            // dungeon: the scene is loaded, the camera is inside it, and the image shows geometry (not the fog / sky void)
            string expectDungeon = dungeon ? "N23_DUNGEON1" : null;
            bool dungeonOk = ws.InDungeon == expectDungeon && (!dungeon || (ws.IsLoaded(expectDungeon) && maxL - minL > 0.05f && lum > 0.04f));
            bool ok = uncovered == 0 && (sawNotReady || !s.teleport || frames < 3) && hOk && ringOk == ringIn && camErr < 0.01 && dungeonOk && (cavern || dungeon || (maxL - minL > 0.05f && lum > 0.03f))
                      && (!s.extra || (maxL - minL > 0.02f && lum > 0.003f));
            if (!ok) fails++;
            var line = $"{s.name}: cam ({dcx:F0},{cp.y + sh.y:F1},{dcz:F0}) ready {readyS:F1}s / {frames} frames, coverUncoveredFrames {uncovered}, hold {(holdSaved ? "saved" : "-")}, " +
                       $"tiles {ws.LoadedCount} (+{ws.PendingCount} pending), shift {sh}, recentres {ws.Recentres}, ground cam unity {hu:F2} export {he:F2}, target unity {hu2:F2} export {he2:F2}, camY err {camErr:F4}, " +
                       $"crest {(MirrorCrestWater.Active ? (MirrorCrestWater.Underwater ? "underwater" : "on") : "none")}, flatUnderwater {(FindFirstObjectByType<MirrorUnderwater>()?.Active ?? false)}, suns {CountSuns()}, " +
                       $"covered {MirrorHd.Covered:F2}, sun {(RenderSettings.sun ? RenderSettings.sun.intensity : 0):F3}, " +
                       $"ring {ringOk}/{ringIn}, actors {FindFirstObjectByType<MirrorActors>()?.LiveCount}, dungeon {ws.InDungeon ?? "-"} ({ws.Dungeons.Count} known), lum {lum:F3} [{minL:F3}..{maxL:F3}] -> {(ok ? "OK" : "FAIL")}";
            summary.Add(line);
            Debug.Log("[DFMirror] WORLDTEST " + line);
            if (dungeon) yield return ClientSceneAndSunChecks();
        }
        writing = false;
        Debug.Log("[DFMirror] WORLDTEST SUMMARY\n" + string.Join("\n", summary));
        Debug.Log($"[DFMirror] WORLDTEST done, {fails} failures");
        File.WriteAllText(Path.Combine(outDir, "world_test_summary.txt"), string.Join(Environment.NewLine, summary) + Environment.NewLine + $"failures {fails}" + Environment.NewLine);
        Finish(fails == 0 ? 0 : 1);
    }

    /// <summary>AUDIT3 U3 / L5-02 while standing in the dungeon: header bit6 (client scene) -> 5 fps, streaming / camera paused,
    /// resumed after; then the writer's no-planet sun ((0,-1,0), tod -1) -> the sun keeps its last direction.</summary>
    IEnumerator ClientSceneAndSunChecks()
    {
        var ws = MirrorWorldStreamer.Instance; var cam = Camera.main; var mc = cam ? cam.GetComponent<MirrorCamera>() : null;
        int fpsBefore = Application.targetFrameRate;
        writer.extraFlags = MirrorProtocol.FlagClientScene;
        for (float w = Time.realtimeSinceStartup; Time.realtimeSinceStartup - w < 1.5f;) yield return null;
        int fpsIn = Application.targetFrameRate; bool idle = MirrorPerf.ClientSceneIdle, paused = ws.ClientScenePaused, hidden = mc && mc.HiddenForClientScene, maskZero = cam && cam.cullingMask == 0;
        writer.extraFlags = 0;
        for (float w = Time.realtimeSinceStartup; Time.realtimeSinceStartup - w < 1.5f;) yield return null;
        int fpsOut = Application.targetFrameRate; bool resumed = !MirrorPerf.ClientSceneIdle && !ws.ClientScenePaused && mc && !mc.HiddenForClientScene && cam.cullingMask != 0;
        bool csOk = fpsIn == 5 && idle && paused && hidden && maskZero && resumed && fpsOut != 5;
        if (!csOk) fails++;
        var l1 = $"client_scene_bit6: target fps before {fpsBefore} / during {fpsIn} / after {fpsOut}, perf idle {idle}, streaming paused {paused}, camera hidden {hidden} (mask 0 {maskZero}), resumed {resumed} -> {(csOk ? "OK" : "FAIL")}";
        summary.Add(l1); Debug.Log("[DFMirror] WORLDTEST " + l1);

        var env = FindFirstObjectByType<MirrorEnvironment>();
        var sunLight = RenderSettings.sun;
        Vector3 before = sunLight ? sunLight.transform.forward : Vector3.zero; float iBefore = sunLight ? sunLight.intensity : 0;
        writer.unknownSun = true;
        for (float w = Time.realtimeSinceStartup; Time.realtimeSinceStartup - w < 1.0f;) yield return null;
        Vector3 during = sunLight ? sunLight.transform.forward : Vector3.zero; bool unknown = env && env.SunUnknown;
        writer.unknownSun = false;
        for (int i = 0; i < 10; i++) yield return null;
        float ang = Vector3.Angle(before, during);
        bool sunOk = unknown && ang < 2f && !(env && env.SunUnknown);
        if (!sunOk) fails++;
        var l2 = $"unknown_sun (0,-1,0)/tod -1: reader unknown {unknown}, light direction change {ang:F2} deg (intensity {iBefore:F2} -> {(sunLight ? sunLight.intensity : 0):F2}), known again after {!(env && env.SunUnknown)} -> {(sunOk ? "OK" : "FAIL")}";
        summary.Add(l2); Debug.Log("[DFMirror] WORLDTEST " + l2);
    }

    static int CountSuns() { int n = 0; foreach (var l in FindObjectsByType<Light>(FindObjectsSortMode.None)) if (l.type == LightType.Directional && l.isActiveAndEnabled && l.intensity > 0) n++; return n; }

    double CamX() { writer.CameraPose(cur.t, out double x, out _, out _, out _, out _, out _, out _); return x; }

    static void Finish(int code)
    {
#if UNITY_EDITOR
        UnityEditor.EditorApplication.Exit(code);
#else
        Application.Quit(code);
#endif
    }

    /// <summary>Unity terrain height (Darkfall y) at a Darkfall x/z, NaN when no loaded terrain covers it.</summary>
    static double UnityGround(double x, double z)
    {
        var p = MirrorOrigin.ToUnity(x, 0, z);
        var sh = MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift.y : 0;
        foreach (var t in Terrain.activeTerrains)
        {
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x >= tp.x && p.x <= tp.x + size.x && p.z >= tp.z && p.z <= tp.z + size.z)
                return t.SampleHeight(new Vector3(p.x, 0, p.z)) + tp.y + sh;
        }
        return double.NaN;
    }

    static readonly Dictionary<string, (float[] h, double cx, double cz)> heights = new Dictionary<string, (float[], double, double)>();

    /// <summary>Darkfall's exact ground height (exported TIN samples, bilinear), NaN outside the map.</summary>
    static double ExportGround(double x, double z)
    {
        var world = MirrorOrigin.Streamer; if (!world) return double.NaN;
        foreach (var t in world.tiles)
        {
            if (x < t.corner.x - 0.01 || x > t.corner.x + 1024.01 || z < t.corner.z - 0.01 || z > t.corner.z + 1024.01) continue;
            if (!heights.TryGetValue(t.scene, out var e))
            {
                var path = Path.Combine(ExportRoot, t.scene, "heights.f32");
                var meta = Path.Combine(ExportRoot, t.scene, "meta.json");
                if (!File.Exists(path) || !File.Exists(meta)) { heights[t.scene] = e = (null, 0, 0); }
                else
                {
                    var b = File.ReadAllBytes(path); var f = new float[b.Length / 4]; Buffer.BlockCopy(b, 0, f, 0, f.Length * 4);
                    var m = JsonUtility.FromJson<Meta>(File.ReadAllText(meta));
                    heights[t.scene] = e = (f, m.corner_x, m.corner_z);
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

    static void SaveRT(RenderTexture rt, string file)
    {
        var prev = RenderTexture.active; RenderTexture.active = rt;
        var tex = new Texture2D(rt.width, rt.height, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, rt.width, rt.height), 0, 0); tex.Apply();
        File.WriteAllBytes(file, tex.EncodeToPNG());
        RenderTexture.active = prev; Destroy(tex);
    }

    static float Render(Camera cam, string file, out float minLum, out float maxLum)
    {
        int w = 1280, h = 720;
        var rt = new RenderTexture(w, h, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 };
        var prevT = cam.targetTexture;
        cam.targetTexture = rt;
        for (int k = 0; k < (MirrorHd.On ? 8 : 3); k++) cam.Render();   // HDRP: exposure / history settle on the shot target
        RenderTexture.active = rt;
        var tex = new Texture2D(w, h, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, w, h), 0, 0); tex.Apply();
        File.WriteAllBytes(file, tex.EncodeToPNG());
        var px = tex.GetPixels32();
        double sum = 0; minLum = 1; maxLum = 0;
        for (int i = 0; i < px.Length; i += 37)
        {
            float l = (0.2126f * px[i].r + 0.7152f * px[i].g + 0.0722f * px[i].b) / 255f;
            sum += l; if (l < minLum) minLum = l; if (l > maxLum) maxLum = l;
        }
        cam.targetTexture = prevT; RenderTexture.active = null; Destroy(rt); Destroy(tex);
        return (float)(sum / Math.Ceiling(px.Length / 37.0));
    }
}
