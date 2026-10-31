// ROUND2 sky test (batch, edit mode, private mapping): a 24 h cycle, clear / cloudy / overcast / rain / storm (+ lightning) /
// snow, the moons close up, rain splashes close up, fog at dawn / dusk / night with the game's typical linear fog, and the
// underwater view (below, looking up at the surface, half in / half out) over a lake of the S18 scene. Captures go to
// Screenshots\sky\sky_*.png; a rough cost line compares the mirror sky with the classic Skybox/Cubemap.
//   Unity.exe -batchmode -projectPath <copy> -executeMethod DFMirrorSkyTest.Run -logFile ...
using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using Debug = UnityEngine.Debug;

public static class DFMirrorSkyTest
{
    const string Root = "Assets/DFMirror/Resources";
    static string ShotDir => DFPaths.Combine(DFPaths.Screenshots, "sky");

    [MenuItem("Darkfall/Mirror/Sky materials")]
    public static void EnsureMaterials()
    {
        foreach (var (file, shader) in new[] { ("DFMirrorSky", "DFMirror/Sky"), ("DFMirrorUnderwater", "DFMirror/Underwater"), ("DFMirrorSkyFx", "DFMirror/SkyFx") })
        {
            var path = $"{Root}/{file}.mat";
            if (AssetDatabase.LoadAssetAtPath<Material>(path)) continue;
            var sh = Shader.Find(shader);
            if (!sh) { Debug.LogError("[DFMirror] SKY shader missing: " + shader); continue; }
            AssetDatabase.CreateAsset(new Material(sh), path);
        }
        foreach (var moon in new[] { "moon_red", "moon_blue", "moon_ghost" })
        {
            var ti = AssetImporter.GetAtPath($"{Root}/DFMirrorSky/{moon}.png") as TextureImporter;
            if (ti && (ti.maxTextureSize != 256 || ti.wrapModeU != TextureWrapMode.Repeat || ti.wrapModeV != TextureWrapMode.Clamp))
            { ti.maxTextureSize = 256; ti.wrapModeU = TextureWrapMode.Repeat; ti.wrapModeV = TextureWrapMode.Clamp; ti.SaveAndReimport(); }
        }
        AssetDatabase.SaveAssets();
    }

    public static void Run()
    {
        int f = 0;
        try { f = RunTest(); }
        catch (Exception e) { Debug.LogError("[DFMirror] SKY TEST exception: " + e); f = 99; }
        if (Application.isBatchMode) EditorApplication.Exit(f > 0 ? 2 : 0);
    }

    struct Shot
    {
        public string name; public double t; public float hours, rain, snow, storm, cloud;
        public double rad, ht, look; public float fogStart, fogEnd; public bool strike;
        public string aim; // null = orbit camera; "moon0".."moon2"; "sun"
        public float fov; public Color fogColor;
    }

    static int RunTest()
    {
        EnsureMaterials();
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        var camera = cam.GetComponent<Camera>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        string mapping = @"Local\DF64UnityMirror_v1_sky_" + Process.GetCurrentProcess().Id;
        reader.mappingName = mapping;
        env.Init();
        var sky = env.Sky;
        sky.utcOverride = new DateTime(2026, 10, 26, 20, 0, 0, DateTimeKind.Utc);
        Debug.Log($"[DFMirror] SKY material {RenderSettings.skybox?.shader?.name}");
        int fails = 0;
        if (RenderSettings.skybox == null || RenderSettings.skybox.shader.name != "DFMirror/Sky") { Debug.LogError("[DFMirror] SKY mirror sky not active"); fails++; }

        // the lake for the underwater shots: the biggest renderer named Water
        var water = UnityEngine.Object.FindObjectsByType<Transform>(FindObjectsSortMode.None).Where(t => t.name.ToLowerInvariant().Contains("water"))
            .SelectMany(t => t.GetComponentsInChildren<Renderer>()).Where(r => r.bounds.size.y < 2)
            .OrderByDescending(r => r.bounds.size.x * r.bounds.size.z).FirstOrDefault();
        Debug.Log(water ? $"[DFMirror] SKY water {water.name} {water.bounds} mat {water.sharedMaterial?.shader?.name}" : "[DFMirror] SKY no water renderer");

        using (var w = new MirrorFakeWriter(mapping))
        {
            w.minorVersion = 5;
            w.GroundY = DFMirrorTools.TerrainY;
            double cx0 = w.centerX, cz0 = w.centerZ;
            var shots = new System.Collections.Generic.List<Shot>();
            // 24 h, clear (cloudCover = JAR default 0.62), camera low, looking a little up over the town
            foreach (var hr in new[] { 0f, 4f, 5.6f, 6.3f, 8f, 12f, 16f, 17.7f, 18.4f, 19.2f, 21f })
                shots.Add(new Shot { name = $"cycle_{hr:00.0}h", t = 20 + hr, hours = hr, cloud = 0.62f, rad = 150, ht = 22, look = 55, fogStart = 150, fogEnd = 2600 });
            // weather at 14:00 and at night
            shots.Add(new Shot { name = "w1_cloudy_14h", t = 32, hours = 14, cloud = 0.85f, rad = 150, ht = 22, look = 55, fogStart = 120, fogEnd = 1800 });
            shots.Add(new Shot { name = "w2_overcast_14h", t = 32.5, hours = 14, cloud = 1f, rad = 150, ht = 22, look = 55, fogStart = 100, fogEnd = 1400 });
            shots.Add(new Shot { name = "w3_rain_14h", t = 33, hours = 14, cloud = 0.8f, rain = 0.8f, rad = 150, ht = 22, look = 55, fogStart = 80, fogEnd = 900 });
            shots.Add(new Shot { name = "w4_storm_14h", t = 33.5, hours = 14, cloud = 1f, rain = 1, storm = 1, rad = 150, ht = 22, look = 55, fogStart = 50, fogEnd = 700 });
            shots.Add(new Shot { name = "w5_storm_strike_14h", t = 34, hours = 14, cloud = 1f, rain = 1, storm = 1, rad = 150, ht = 22, look = 55, fogStart = 50, fogEnd = 700, strike = true });
            shots.Add(new Shot { name = "w6_storm_strike_night", t = 34.5, hours = 23, cloud = 1f, rain = 1, storm = 1, rad = 150, ht = 22, look = 55, fogStart = 50, fogEnd = 700, strike = true });
            shots.Add(new Shot { name = "w9_bolt_aimed", t = 34.2, hours = 15, cloud = 1f, rain = 1, storm = 1, rad = 150, ht = 22, look = 55, fogStart = 50, fogEnd = 700, strike = true, aim = "bolt", fov = 60 });
            shots.Add(new Shot { name = "w7_snow_11h", t = 35, hours = 11, cloud = 0.8f, snow = 1, rad = 150, ht = 22, look = 55, fogStart = 80, fogEnd = 1000 });
            shots.Add(new Shot { name = "w8_cloudy_night", t = 35.5, hours = 23, cloud = 0.8f, rad = 150, ht = 22, look = 55, fogStart = 150, fogEnd = 2000 });
            // the game's own typical linear fog (environment objectspaces: start 250 / end 400) at dawn / dusk / night / noon
            // fog colours from server/environment.xml GlobalRecords (midnight 0.10,0.20,0.50 / sunrise 0.99,0.50,0.10 / noon 0.40,0.60,0.80)
            var fogCols = new System.Collections.Generic.Dictionary<float, Color> { { 6.2f, new Color(0.99f, 0.5f, 0.1f) }, { 12f, new Color(0.4f, 0.6f, 0.8f) }, { 18.3f, new Color(0.99f, 0.5f, 0.1f) }, { 23f, new Color(0.1f, 0.2f, 0.5f) } };
            foreach (var hr in new[] { 6.2f, 12f, 18.3f, 23f })
                shots.Add(new Shot { name = $"fog_game_{hr:00.0}h", t = 28 + hr * 0.1, hours = hr, cloud = 0.62f, rad = 150, ht = 22, look = 30, fogStart = 250, fogEnd = 400, fogColor = fogCols[hr] });
            // close-ups: moons, sun disc vs light, splashes
            shots.Add(new Shot { name = "m0_red_moon", t = 60, hours = 23, cloud = 0.62f, rad = 150, ht = 22, aim = "moon0", fov = 25, fogStart = 150, fogEnd = 2600 });
            shots.Add(new Shot { name = "m1_blue_moon", t = 60, hours = 23, cloud = 0.62f, rad = 150, ht = 22, aim = "moon1", fov = 25, fogStart = 150, fogEnd = 2600 });
            shots.Add(new Shot { name = "m2_ghost_moon", t = 60, hours = 23, cloud = 0.62f, rad = 150, ht = 22, aim = "moon2", fov = 25, fogStart = 150, fogEnd = 2600 });
            shots.Add(new Shot { name = "m3_sky_overhead_night", t = 60, hours = 1, cloud = 0.62f, rad = 150, ht = 22, aim = "up", fov = 80, fogStart = 150, fogEnd = 2600 });
            shots.Add(new Shot { name = "s0_sun_10h", t = 61, hours = 10, cloud = 0.62f, rad = 150, ht = 22, aim = "sun", fov = 60, fogStart = 150, fogEnd = 2600 });
            shots.Add(new Shot { name = "s2_sun_12h_clear", t = 61.5, hours = 12, cloud = 0.5f, rad = 150, ht = 22, aim = "sun", fov = 40, fogStart = 150, fogEnd = 2600 });
            shots.Add(new Shot { name = "s3_sun_disc_only_12h", t = 61.5, hours = 12, cloud = 0.5f, rad = 150, ht = 22, aim = "sun", fov = 40, fogStart = 150, fogEnd = 2600 });
            shots.Add(new Shot { name = "s1_sun_17h", t = 62, hours = 17.5f, cloud = 0.62f, rad = 150, ht = 22, aim = "sun", fov = 60, fogStart = 150, fogEnd = 2600 });
            shots.Add(new Shot { name = "r0_splash_close", t = 63, hours = 13, cloud = 0.8f, rain = 1, rad = 9, ht = 2.2, look = 0, fogStart = 60, fogEnd = 700 });

            foreach (var s in shots)
            {
                w.centerX = s.name.StartsWith("r0") ? 3060.8 : cx0; w.centerZ = s.name.StartsWith("r0") ? -1583.1 : cz0;
                w.centerY = DFMirrorTools.TerrainY(w.centerX, w.centerZ);
                w.radius = s.rad; w.height = s.ht; w.lookHeight = s.look; w.fov = s.fov > 0 ? s.fov : 60;
                w.waterFlags = 0;
                if (!Frame(w, reader, cam, env, s.t, s.hours, s.rain, s.snow, s.storm, s.cloud, s.fogStart, s.fogEnd, s.fogColor)) { fails++; continue; }
                if (s.strike) { sky.Strike(s.t - 0.03, cam.transform); Frame(w, reader, cam, env, s.t, s.hours, s.rain, s.snow, s.storm, s.cloud, s.fogStart, s.fogEnd); }
                if (s.aim != null)
                {
                    if (s.aim == "bolt") { for (int k = 0; k < 20 && !sky.BoltShown; k++) { sky.Strike(s.t - 0.03, cam.transform); Frame(w, reader, cam, env, s.t, s.hours, s.rain, s.snow, s.storm, s.cloud, s.fogStart, s.fogEnd); } Debug.Log($"[DFMirror] SKY bolt shown {sky.BoltShown} top {sky.BoltTop} strikes {sky.Strikes}"); }
                    Vector3 dir = s.aim == "bolt" ? (sky.BoltTop + Vector3.down * 150 - cam.transform.position) : s.aim == "up" ? new Vector3(0.05f, 1, 0.1f) : s.aim == "sun" ? SunDir(reader.Current) : sky.MoonDir(s.aim[4] - '0', SunDir(reader.Current), sky.utcOverride.Value);
                    cam.transform.rotation = Quaternion.LookRotation(dir.normalized, Vector3.up);
                    camera.fieldOfView = s.fov;
                    if (s.aim.StartsWith("moon")) Debug.Log($"[DFMirror] SKY {s.name}: moon dir {dir} elevation {Mathf.Asin(dir.y) * Mathf.Rad2Deg:F1} deg, phase lit {Mathf.Clamp01(0.5f - 0.5f * Vector3.Dot(dir, SunDir(reader.Current))):F2}");
                }
                if (s.name.Contains("disc_only")) { RenderSettings.skybox.SetFloat("_Exposure", 0); RenderSettings.skybox.SetVector("_Overcast", Vector4.zero); RenderSettings.skybox.SetVector("_NightCol", Vector4.zero); }
                if (s.rain > 0) for (int k = 0; k < 6; k++) { env.Splash.Apply(reader.Current, cam.transform, s.rain, 1, 0.05f); env.Splash.Simulate(0.05f); }
                float lum = DFMirrorTools.Render(camera, Path.Combine(ShotDir, $"sky_{s.name}.png"), out float mn, out float mx);
                Debug.Log($"[DFMirror] SKY {s.name}: light {env.sun.color} I={env.sun.intensity:F2} fwd {env.sun.transform.forward} amb {RenderSettings.ambientIntensity:F2} fog {RenderSettings.fogStartDistance:F0}-{RenderSettings.fogEndDistance:F0} {RenderSettings.fogColor} flash {sky.Flash:F2} lum {lum:F3} [{mn:F3},{mx:F3}] splashes {env.Splash.Emitted}");
                if (mx - mn < 0.02f) { Debug.LogError("[DFMirror] SKY flat image " + s.name); fails++; }
            }

            // round 2 merge: the client's planets table (header 468..479) drives the moons: a table whose sun matches the header,
            // the blue moon placed 35 deg up in front of the camera, big; the ghost moon flagged invisible
            {
                w.centerX = cx0; w.centerZ = cz0; w.centerY = DFMirrorTools.TerrainY(cx0, cz0); w.radius = 150; w.height = 22; w.lookHeight = 55; w.fov = 40;
                Frame(w, reader, cam, env, 90, 23, 0, 0, 0, 0.62f, 150, 2600);
                var toSun = SunDir(reader.Current);
                var fwd = cam.transform.forward; fwd.y = 0; fwd.Normalize();
                var blue = (fwd * Mathf.Cos(35 * Mathf.Deg2Rad) + Vector3.up * Mathf.Sin(35 * Mathf.Deg2Rad)).normalized;
                var red = Quaternion.AngleAxis(25, Vector3.up) * blue;
                env.planetOverride = new[]
                {
                    new MirrorPlanet { dirX = toSun.x, dirY = toSun.y, dirZ = toSun.z, angularRadius = 0.01f, colR = 1, colG = 1, colB = 1, colA = 1, lightR = 1, lightG = 0.95f, lightB = 0.9f, intensity = 1, flags = MirrorProtocol.PlanetVisible | MirrorProtocol.PlanetActive | MirrorProtocol.PlanetSun, kind = MirrorProtocol.PlanetKindSun },
                    new MirrorPlanet { dirX = blue.x, dirY = blue.y, dirZ = blue.z, angularRadius = 0.06f, colR = 0.6f, colG = 0.75f, colB = 1, colA = 1, lightR = 0, lightG = 0, lightB = 1, intensity = 0.19f, flags = MirrorProtocol.PlanetVisible | MirrorProtocol.PlanetActive, kind = MirrorProtocol.PlanetKindBlueMoon },
                    new MirrorPlanet { dirX = red.x, dirY = red.y, dirZ = red.z, angularRadius = 0.03f, colR = 1, colG = 0.5f, colB = 0.3f, colA = 1, intensity = 0.25f, flags = MirrorProtocol.PlanetVisible | MirrorProtocol.PlanetActive, kind = MirrorProtocol.PlanetKindRedMoon },
                    new MirrorPlanet { dirX = -blue.x, dirY = blue.y, dirZ = -blue.z, angularRadius = 0.03f, colR = 1, colG = 1, colB = 1, colA = 1, intensity = 0.19f, flags = 0, kind = MirrorProtocol.PlanetKindGhostMoon },
                };
                env.planetOverrideCount = 4;
                Frame(w, reader, cam, env, 90, 23, 0, 0, 0, 0.62f, 150, 2600);
                cam.transform.rotation = Quaternion.LookRotation((blue + red) * 0.5f, Vector3.up); camera.fieldOfView = 40;
                float lum = DFMirrorTools.Render(camera, Path.Combine(ShotDir, "sky_p0_planets_table.png"), out float mn, out float mx);
                Debug.Log($"[DFMirror] SKY p0_planets_table: using planets {sky.UsingPlanets} moon light {sky.MoonLightDir} I={env.sun.intensity:F2} lum {lum:F3} [{mn:F3},{mx:F3}]");
                if (!sky.UsingPlanets) { Debug.LogError("[DFMirror] SKY planets table not used"); fails++; }
                // a table that does not contain the header sun (forced hour) must be ignored
                var bad = (MirrorPlanet[])env.planetOverride.Clone(); bad[0].dirX = -toSun.x; bad[0].dirY = -toSun.y; bad[0].dirZ = -toSun.z;
                bad[1].dirX = 0; bad[1].dirY = 1; bad[1].dirZ = 0; bad[2] = bad[1]; bad[3] = bad[1];
                env.planetOverride = bad;
                Frame(w, reader, cam, env, 90, 23, 0, 0, 0, 0.62f, 150, 2600);
                Debug.Log($"[DFMirror] SKY p1 mismatched table: using planets {sky.UsingPlanets}");
                if (sky.UsingPlanets) { Debug.LogError("[DFMirror] SKY a table without the header sun was used"); fails++; }
                env.planetOverride = null; env.planetOverrideCount = 0;
                Frame(w, reader, cam, env, 90, 23, 0, 0, 0, 0.62f, 150, 2600);
            }

            // underwater over the lake
            if (water)
            {
                var b = water.bounds; float wy = b.center.y;
                // a spot 3..7 m deep inside the lake bounds
                double px = b.center.x, pz = b.center.z; float best = 1e9f;
                for (float gx = b.min.x; gx <= b.max.x; gx += 12) for (float gz = b.min.z; gz <= b.max.z; gz += 12)
                {
                    float depth = wy - (float)DFMirrorTools.TerrainY(gx, gz);
                    float score = Mathf.Abs(depth - 5) + 0.002f * Vector2.Distance(new Vector2(gx, gz), new Vector2(b.center.x, b.center.z));
                    if (depth > 3 && depth < 7 && score < best) { best = score; px = gx; pz = gz; }
                }
                Debug.Log($"[DFMirror] SKY underwater spot ({px:F0}, {pz:F0}) depth {wy - DFMirrorTools.TerrainY(px, pz):F1} m");
                w.centerX = px; w.centerZ = pz; w.centerY = wy; w.fov = 60;
                var under = new[] { ("u0_under_level", -1.6, -1.5), ("u1_under_look_up", -2.5, 6.0), ("u2_waterline", -0.02, 0.4), ("u3_above_surface", 1.5, 0.0), ("u4_under_night", -1.6, 0.3) };
                foreach (var (name, dy, look) in under)
                {
                    w.radius = 6; w.height = dy; w.lookHeight = look + dy; // look roughly level (or up)
                    bool below = dy < 0;
                    w.waterSurfaceY = wy; w.waterFlags = MirrorProtocol.WaterSurfaceFound | (below ? MirrorProtocol.WaterCameraUnder | MirrorProtocol.WaterLocalSwimming : 0);
                    float hours = name.Contains("night") ? 23 : 13;
                    if (!Frame(w, reader, cam, env, 70, hours, 0, 0, 0, 0.62f, 150, 2600)) { fails++; continue; }
                    float lum = DFMirrorTools.Render(camera, Path.Combine(ShotDir, $"sky_{name}.png"), out float mn, out float mx);
                    Debug.Log($"[DFMirror] SKY {name}: cam y {cam.transform.position.y:F2} water {wy:F2} underwater active {env.Underwater.Active} submerged {env.Underwater.Submerged:F2} lum {lum:F3} [{mn:F3},{mx:F3}]");
                    if (below && !env.Underwater.Active) { Debug.LogError("[DFMirror] SKY underwater overlay not active for " + name); fails++; }
                }
                w.waterFlags = 0;
            }
            else { Debug.LogError("[DFMirror] SKY no lake for the underwater test"); fails++; }

            // rough cost: mirror sky vs classic Skybox/Cubemap (the same view, 40 renders each, 1280x720)
            w.centerX = cx0; w.centerZ = cz0; w.centerY = DFMirrorTools.TerrainY(cx0, cz0); w.radius = 150; w.height = 22; w.lookHeight = 55; w.fov = 60;
            Frame(w, reader, cam, env, 80, 14, 0, 0, 0, 0.85f, 150, 2600);
            var mirrorSky = RenderSettings.skybox;
            var classic = AssetDatabase.LoadAssetAtPath<Material>("Assets/DFWorld/Shared/DF_GaiaSky.mat");
            // alternate 7 rounds x 20 renders, take the median of each (the editor timing is noisy)
            var ms = new System.Collections.Generic.List<double>(); var cs = new System.Collections.Generic.List<double>();
            TimeRenders(camera, 5);
            for (int round = 0; round < 7 && classic; round++)
            {
                RenderSettings.skybox = mirrorSky; ms.Add(TimeRenders(camera, 20));
                RenderSettings.skybox = classic; cs.Add(TimeRenders(camera, 20));
            }
            RenderSettings.skybox = mirrorSky;
            ms.Sort(); cs.Sort();
            if (ms.Count > 0) Debug.Log($"[DFMirror] SKY cost (editor 1280x720, CPU wall incl. GPU sync, median of 7x20): mirror sky {ms[ms.Count / 2]:F2} ms/render, classic Skybox/Cubemap {cs[cs.Count / 2]:F2} ms/render");
            // day/night continuity: the light must never jump (direction swap only at ~0 intensity)
            float worst = 0, worstH = 0; Vector3 prevD = Vector3.zero; float prevI = -1;
            for (float hr = 16f; hr <= 32f; hr += 0.02f)
            {
                float hh = hr % 24;
                Frame(w, reader, cam, env, 80, hh, 0, 0, 0, 0.62f, 150, 2600);
                var dI = env.sun.transform.forward * env.sun.intensity;
                if (prevI >= 0) { float jump = (dI - prevD).magnitude; if (jump > worst) { worst = jump; worstH = hh; } }
                prevD = dI; prevI = env.sun.intensity;
            }
            Debug.Log($"[DFMirror] SKY light continuity 16h..08h step 0.02 h: largest change of (direction x intensity) per step {worst:F3} at {worstH:F2} h");
            if (worst > 0.15f) { Debug.LogError("[DFMirror] SKY light pops"); fails++; }
            var sw = Stopwatch.StartNew();
            for (int i = 0; i < 200; i++) env.Apply(reader.Current, cam.transform);
            Debug.Log($"[DFMirror] SKY MirrorEnvironment.Apply {sw.Elapsed.TotalMilliseconds / 200:F3} ms/call (incl. sky, splashes, underwater)");
        }
        Debug.Log($"[DFMirror] SKY TEST done, {fails} failures");
        return fails;
    }

    static Vector3 SunDir(in MirrorHeader h) => -new Vector3(h.sunDirX, h.sunDirY, h.sunDirZ).normalized;

    static bool Frame(MirrorFakeWriter w, MirrorReader reader, MirrorCamera cam, MirrorEnvironment env, double t, float hours, float rain, float snow, float storm, float cloud, float fogStart, float fogEnd, Color fogColor = default)
    {
        w.WriteFrame(t, hours, rain, snow, storm, cloud, 2);
        // the game's fog distances for this shot
        if (!reader.Poll(true)) { Debug.LogError("[DFMirror] SKY no frame"); return false; }
        var h = reader.Current; h.fogStart = fogStart; h.fogEnd = fogEnd;
        if (fogColor.maxColorComponent > 0) { h.fogR = fogColor.r; h.fogG = fogColor.g; h.fogB = fogColor.b; }
        cam.Apply(h);
        env.Apply(h, cam.transform);
        env.SimulateWeather(3);
        return true;
    }

    static double TimeRenders(Camera cam, int n)
    {
        var rt = new RenderTexture(1280, 720, 24, RenderTextureFormat.ARGB32);
        cam.targetTexture = rt;
        cam.Render();
        var tex = new Texture2D(4, 4, TextureFormat.RGBA32, false);
        RenderTexture.active = rt; tex.ReadPixels(new Rect(0, 0, 4, 4), 0, 0); // sync
        var sw = Stopwatch.StartNew();
        for (int i = 0; i < n; i++) cam.Render();
        tex.ReadPixels(new Rect(0, 0, 4, 4), 0, 0); tex.Apply();
        double ms = sw.Elapsed.TotalMilliseconds / n;
        cam.targetTexture = null; RenderTexture.active = null; UnityEngine.Object.DestroyImmediate(rt); UnityEngine.Object.DestroyImmediate(tex);
        return ms;
    }
}
