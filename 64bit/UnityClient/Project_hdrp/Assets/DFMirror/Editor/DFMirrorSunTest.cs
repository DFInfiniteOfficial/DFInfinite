// Single-sun / neutral-light test (2026-10-26, owner: "I really don't like the multiple suns"). Batch, edit mode, private mapping.
// Feeds the S18 scene frames that look like the REAL client's (live mirror_dump of the owner's session, tod 12.4..12.8 h):
//  - planets table: sun radius 0.0275 rad; blue_moon exactly opposite the sun, radius 0.2008 rad, intensity 0.90, light (0,0,1);
//    red_moon radius 0.0686 / ghost_moon 0.0676 rad (positions from MirrorSky's derivation); all flags visible|active;
//  - header sunDirection = the STRONGEST planet (the blue moon once the sun is down), sunColor / ambient / fog = the game's
//    orange-heavy gamma values (noon sun 0.965 0.675 0.494, ambient 0.455 0.459 0.388, fog 0.620 0.471 0.337).
// 24 h clear cycle, cloudy / overcast / storm, nights with the moons; per hour a ground view and a wide sky survey. Logs every
// directional light, the count of sun-like blobs in the survey (connected pixels above a luminance threshold) and the mean
// colour cast (R-B) of the ground view. Captures: Screenshots\sun\<DFM_SUN_TAG or "after">\*.png
//   Unity.exe -batchmode -projectPath Project -executeMethod DFMirrorSunTest.Run -logFile ...
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using Debug = UnityEngine.Debug;

public static class DFMirrorSunTest
{
    static string Tag => string.IsNullOrEmpty(Environment.GetEnvironmentVariable("DFM_SUN_TAG")) ? "after" : Environment.GetEnvironmentVariable("DFM_SUN_TAG");
    static string ShotDir => DFPaths.Combine(DFPaths.Screenshots, "sun", Tag);

    public static void Run()
    {
        int f = 0;
        try { f = RunTest(); }
        catch (Exception e) { Debug.LogError("[DFMirror] SUN TEST exception: " + e); f = 99; }
        if (Application.isBatchMode) EditorApplication.Exit(f > 0 ? 2 : 0);
    }

    struct Shot { public string name; public float hours, cloud, rain, storm; public bool survey; }

    // the game's colours (gamma, as the client sends them), roughly by sun height
    static void GameColours(float elev, out Color sun, out Color amb, out Color fog)
    {
        float d = Mathf.Clamp01((elev + 0.05f) / 0.35f), low = Mathf.Clamp01(1 - Mathf.Abs(elev) / 0.3f);
        sun = Color.Lerp(new Color(0f, 0f, 0.9f), Color.Lerp(new Color(0.965f, 0.675f, 0.494f), new Color(0.99f, 0.5f, 0.2f), low), d);
        amb = Color.Lerp(new Color(0.10f, 0.12f, 0.20f), new Color(0.455f, 0.459f, 0.388f), d);
        fog = Color.Lerp(new Color(0.10f, 0.20f, 0.50f), Color.Lerp(new Color(0.62f, 0.471f, 0.337f), new Color(0.99f, 0.5f, 0.1f), low), d);
    }

    static int RunTest()
    {
        DFMirrorSkyTest.EnsureMaterials();
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        var camera = cam.GetComponent<Camera>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        string mapping = @"Local\DF64UnityMirror_v1_sun_" + Process.GetCurrentProcess().Id;
        reader.mappingName = mapping;
        if (Environment.GetEnvironmentVariable("DFM_SUN_GAME") == "1") MirrorEnvironment.gameColoursOverride = true;
        env.Init();
        var sky = env.Sky;
        sky.utcOverride = new DateTime(2026, 10, 26, 20, 0, 0, DateTimeKind.Utc);
        int fails = 0;
        var dirLights = UnityEngine.Object.FindObjectsByType<Light>(FindObjectsInactive.Include, FindObjectsSortMode.None).Where(l => l.type == LightType.Directional).ToArray();
        foreach (var l in dirLights) Debug.Log($"[DFMirror] SUN directional light '{l.name}' active {l.gameObject.activeInHierarchy} enabled {l.enabled} I={l.intensity:F2} (env.sun = {(l == env.sun)})");

        var shots = new List<Shot>();
        bool ambExp = Environment.GetEnvironmentVariable("DFM_SUN_AMBEXP") == "1";
        foreach (var hr in new[] { 0f, 3f, 5.5f, 6.2f, 7f, 9f, 12f, 15f, 17.3f, 18.0f, 18.6f, 20f, 22f })
            shots.Add(new Shot { name = $"c_{hr:00.0}h", hours = hr, cloud = 0.62f, survey = true });
        shots.Add(new Shot { name = "w_cloudy_14h", hours = 14, cloud = 0.85f, survey = true });
        shots.Add(new Shot { name = "w_overcast_14h", hours = 14, cloud = 1f });
        shots.Add(new Shot { name = "w_storm_14h", hours = 14, cloud = 1f, rain = 1, storm = 1 });
        shots.Add(new Shot { name = "w_cloudy_night_23h", hours = 23, cloud = 0.85f });
        shots.Add(new Shot { name = "n_moons_23h", hours = 23, cloud = 0.5f, survey = true });
        shots.Add(new Shot { name = "n_moons_02h", hours = 2, cloud = 0.5f, survey = true });

        using (var w = new MirrorFakeWriter(mapping))
        {
            w.minorVersion = 5;
            w.GroundY = DFMirrorTools.TerrainY;
            w.centerY = DFMirrorTools.TerrainY(w.centerX, w.centerZ);
            double t = 100;
            foreach (var s in shots)
            {
                w.radius = 150; w.height = 22; w.lookHeight = 45; w.fov = 60;
                t += 1;
                if (!Frame(w, reader, cam, env, t, s)) { fails++; continue; }
                camera.fieldOfView = 60;
                var ground = Path.Combine(ShotDir, s.name + ".png");
                DFMirrorTools.Render(camera, ground, out _, out _);
                var cast = Cast(ground);
                var lit = dirLights.Where(l => l && l.enabled && l.gameObject.activeInHierarchy && l.intensity > 0.001f).ToArray();
                string lightInfo = string.Join("; ", lit.Select(l => $"{l.name} I={l.intensity:F2} col {Fmt(l.color)} fwd {l.transform.forward.ToString("F2")}"));
                string survey = "";
                if (s.survey)
                {
                    // the sky dome around the sun's side: pitched up 40 deg, 120 deg FOV, then the opposite side
                    var toSun = -env.sun.transform.forward; var hz = new Vector3(SunDirLast.x, 0, SunDirLast.z);
                    if (hz.sqrMagnitude < 1e-4f) hz = Vector3.forward;
                    int blobs = 0; string sizes = "";
                    foreach (var (side, sign) in new[] { ("a", 1f), ("b", -1f) })
                    {
                        var dir = (hz.normalized * sign * Mathf.Cos(40 * Mathf.Deg2Rad) + Vector3.up * Mathf.Sin(40 * Mathf.Deg2Rad)).normalized;
                        cam.transform.rotation = Quaternion.LookRotation(dir, Vector3.up); camera.fieldOfView = 110;
                        var file = Path.Combine(ShotDir, s.name + "_sky" + side + ".png");
                        DFMirrorTools.Render(camera, file, out _, out _);
                        var b = Blobs(file, 0.9f); blobs += b.Count; sizes += $" {side}[{string.Join(",", b.Take(6))}]";
                        // where each body is in this view (viewport x,y; only when in front and inside)
                        var bodies = new List<(string, Vector3)> { ("sun", -env.sun.transform.forward) };
                        foreach (var (pn, pl) in new[] { ("sunP", 0), ("blue", 1), ("red", 2), ("ghost", 3) }) { var p = env.planetOverride[pl]; bodies.Add((pn, new Vector3(p.dirX, p.dirY, p.dirZ))); }
                        bodies.Add(("baked", BakedWorld()));
                        foreach (var (bn, bd) in bodies)
                        {
                            var vp = camera.WorldToViewportPoint(camera.transform.position + bd * 1000);
                            if (vp.z > 0 && vp.x >= 0 && vp.x <= 1 && vp.y >= 0 && vp.y <= 1) sizes += $" {bn}@({vp.x * 1280:F0},{(1 - vp.y) * 720:F0})";
                        }
                    }
                    survey = $" sky blobs(lum>0.9) {blobs}{sizes}";
                    camera.fieldOfView = 60;
                }
                Debug.Log($"[DFMirror] SUN {s.name}: lit dir lights {lit.Length} [{lightInfo}] amb {RenderSettings.ambientIntensity:F2} mode {RenderSettings.ambientMode} fog {Fmt(RenderSettings.fogColor)} {RenderSettings.fogStartDistance:F0}-{RenderSettings.fogEndDistance:F0} ground mean {Fmt(cast)} R-B {(cast.r - cast.b):F3}{survey}");
                if (lit.Length > 1) { Debug.LogError($"[DFMirror] SUN more than one directional light lit at {s.name}"); fails++; }
            }
            if (ambExp)
            {
                // which ambient path reaches the render in this (edit mode, batch) setup?
                var s0 = new Shot { hours = 23, cloud = 0.5f };
                Frame(w, reader, cam, env, t + 1, s0); var f0 = Path.Combine(ShotDir, "amb_0.png"); DFMirrorTools.Render(camera, f0, out _, out _);
                var sh = RenderSettings.ambientProbe; sh.AddAmbientLight(Color.white * 0.5f); RenderSettings.ambientProbe = sh;
                var f1 = Path.Combine(ShotDir, "amb_probe.png"); DFMirrorTools.Render(camera, f1, out _, out _);
                bool same = RenderSettings.ambientProbe == sh;
                Frame(w, reader, cam, env, t + 1, s0); RenderSettings.ambientIntensity = 6; DynamicGI.UpdateEnvironment();
                var f2 = Path.Combine(ShotDir, "amb_intensity.png"); DFMirrorTools.Render(camera, f2, out _, out _);
                Debug.Log($"[DFMirror] SUN AMBEXP base {Fmt(Cast(f0))} probe+0.5 {Fmt(Cast(f1))} (probe kept {same}) intensity6 {Fmt(Cast(f2))}");
            }
            // close-ups: each moon at night (and the blue one by day), the sun at 10 h
            foreach (var (nm, hr, pi) in new[] { ("m_blue_23h", 23f, 1), ("m_red_20h", 20f, 2), ("m_ghost_03h", 3f, 3), ("m_blue_07h_day", 7.0f, 1), ("m_sun_10h", 10f, 0) })
            {
                Frame(w, reader, cam, env, t + 1, new Shot { hours = hr, cloud = 0.5f });
                var p = env.planetOverride[pi]; var d = new Vector3(p.dirX, p.dirY, p.dirZ);
                cam.transform.rotation = Quaternion.LookRotation(d, Vector3.up); camera.fieldOfView = 45;
                var file = Path.Combine(ShotDir, nm + ".png");
                DFMirrorTools.Render(camera, file, out _, out float mx);
                var m = RenderSettings.skybox;
                Debug.Log($"[DFMirror] SUN {nm}: dir {d.ToString("F2")} elev {Mathf.Asin(d.y) * Mathf.Rad2Deg:F0} max lum {mx:F2} blobs {Blobs(file, 0.9f).Count} MoonDirB {m.GetVector("_MoonDirB")} MoonColB {m.GetVector("_MoonColB")} MoonColA {m.GetVector("_MoonColA")} MoonColC {m.GetVector("_MoonColC")} SunCol {m.GetVector("_SunCol")} light {env.sun.intensity:F2} {Fmt(env.sun.color)}");
            }
            // the baked sun of the Gaia HDR: look exactly where it is now (cubemap rotation applied), sun far away (09 h)
            {
                var s = new Shot { name = "x_baked_sun_09h", hours = 9, cloud = 0.62f };
                Frame(w, reader, cam, env, t + 1, s);
                var m = RenderSettings.skybox; float rot = m && m.HasProperty("_Rotation") ? m.GetFloat("_Rotation") : 0;
                var baked = new Vector3(Mathf.Cos(71.6f * Mathf.Deg2Rad), Mathf.Sin(71.6f * Mathf.Deg2Rad), 0);
                // RotY(d, -rot) in the shader maps world -> cubemap, so world = RotY(cube, +rot)
                float a = rot * Mathf.Deg2Rad; var wd = new Vector3(Mathf.Cos(a) * baked.x - Mathf.Sin(a) * baked.z, baked.y, Mathf.Sin(a) * baked.x + Mathf.Cos(a) * baked.z);
                cam.transform.rotation = Quaternion.LookRotation(wd, Vector3.up); camera.fieldOfView = 50;
                var file = Path.Combine(ShotDir, s.name + ".png");
                DFMirrorTools.Render(camera, file, out _, out float mx);
                var b = Blobs(file, 0.9f);
                var hot0 = BrightestSky(camera, false, out float pk0); var hot1 = BrightestSky(camera, true, out float pk1);
                Debug.Log($"[DFMirror] SUN baked sun profile (lum by deg from {hot0.ToString("F3")}) without paint-out: {SkyProfile(camera, hot0, false)}");
                Debug.Log($"[DFMirror] SUN baked sun profile with paint-out: {SkyProfile(camera, hot0, true)}");
                Debug.Log($"[DFMirror] SUN baked sun (sky only, rotation 0): brightest without paint-out {hot0.ToString("F3")} peak {pk0:F2}; with paint-out {hot1.ToString("F3")} peak {pk1:F2}; MirrorSky assumes {((Vector3)RenderSettings.skybox.GetVector("_BakedSun")).ToString("F3")}");
                Debug.Log($"[DFMirror] SUN {s.name}: rotation {rot:F1} looking at {wd.ToString("F2")} max lum {mx:F2} blobs {b.Count} [{string.Join(",", b)}] (real sun at {(-env.sun.transform.forward).ToString("F2")})");
            }
            // light continuity over the night (moon hand-over must not pop)
            float worst = 0, worstH = 0; Vector3 prev = Vector3.zero; bool first = true;
            for (float hr = 16f; hr <= 32f; hr += 0.02f)
            {
                Frame(w, reader, cam, env, t + 2, new Shot { hours = hr % 24, cloud = 0.62f }, false);
                var v = env.sun.transform.forward * env.sun.intensity;
                if (!first) { float j = (v - prev).magnitude; if (j > worst) { worst = j; worstH = hr % 24; } }
                prev = v; first = false;
            }
            Debug.Log($"[DFMirror] SUN light continuity 16h..08h: largest step {worst:F3} at {worstH:F2} h");
            if (worst > 0.15f) { Debug.LogError("[DFMirror] SUN light pops"); fails++; }
        }
        Debug.Log($"[DFMirror] SUN TEST done ({Tag}), {fails} failures");
        return fails;
    }

    static Vector3 SunDirLast;

    /// <summary>The baked sun of the Gaia HDR in world space for the current sky rotation (as MirrorSky assumes it).</summary>
    static Vector3 BakedWorld()
    {
        var m = RenderSettings.skybox; float rot = m && m.HasProperty("_Rotation") ? m.GetFloat("_Rotation") : 0;
        var bs = m && m.HasProperty("_BakedSun") ? (Vector3)m.GetVector("_BakedSun") : new Vector3(Mathf.Cos(71.6f * Mathf.Deg2Rad), Mathf.Sin(71.6f * Mathf.Deg2Rad), 0);
        float a = rot * Mathf.Deg2Rad;
        return new Vector3(Mathf.Cos(a) * bs.x - Mathf.Sin(a) * bs.z, bs.y, Mathf.Sin(a) * bs.x + Mathf.Cos(a) * bs.z);
    }

    /// <summary>Sky only (no geometry, clouds, sun disc, moons, stars, overcast, night): renders the 6 cube faces and returns the
    /// direction of the brightest pixel; paintOut false disables the baked-sun paint-out.</summary>
    static Vector3 BrightestSky(Camera camera, bool paintOut, out float peak) => SkyOnly(camera, paintOut, out peak, null);

    /// <summary>Luminance (sky only, no post) along a line through dir, at 0..40 deg from it (rotation 0).</summary>
    static string SkyProfile(Camera camera, Vector3 dir, bool paintOut) { string r = ""; SkyOnly(camera, paintOut, out _, dir, s => r = s); return r; }

    static Vector3 SkyOnly(Camera camera, bool paintOut, out float peak, Vector3? profileDir, Action<string> profile = null)
    {
        var m = RenderSettings.skybox;
        var keep = new Dictionary<string, Vector4>();
        foreach (var p in new[] { "_CloudParams", "_SunCol", "_MoonColA", "_MoonColB", "_MoonColC", "_StarParams", "_Overcast", "_NightCol", "_BakedSun" }) keep[p] = m.GetVector(p);
        float rot = m.GetFloat("_Rotation"), exp = m.GetFloat("_Exposure");
        foreach (var p in keep.Keys) if (p != "_BakedSun") m.SetVector(p, Vector4.zero);
        if (!paintOut) { var b = keep["_BakedSun"]; b.w = 2; m.SetVector("_BakedSun", b); }
        m.SetFloat("_Rotation", 0);
        int mask = camera.cullingMask; float fov = camera.fieldOfView; var rotC = camera.transform.rotation;
        camera.cullingMask = 0; camera.fieldOfView = 90;
        var acd = camera.GetComponent<UnityEngine.Rendering.Universal.UniversalAdditionalCameraData>(); bool post = acd && acd.renderPostProcessing; if (acd) acd.renderPostProcessing = false;
        var best = Vector3.up; peak = -1;
        var rt = new RenderTexture(256, 256, 24, RenderTextureFormat.ARGBHalf);
        var tex = new Texture2D(256, 256, TextureFormat.RGBAHalf, false);
        var faces = profileDir.HasValue ? new[] { profileDir.Value.normalized } : new[] { Vector3.right, Vector3.left, Vector3.up, Vector3.down, Vector3.forward, Vector3.back };
        foreach (var fwd in faces)
        {
            camera.transform.rotation = Quaternion.LookRotation(fwd, Mathf.Abs(fwd.y) > 0.5f ? Vector3.forward : Vector3.up);
            camera.targetTexture = rt; camera.Render(); RenderTexture.active = rt;
            tex.ReadPixels(new Rect(0, 0, 256, 256), 0, 0); tex.Apply();
            var px = tex.GetPixels();
            if (profileDir.HasValue)
            {
                // along the image's horizontal centre line (camera right = horizontal): angle = atan(u * tan 45)
                var sb = new System.Text.StringBuilder();
                for (int ad = 0; ad <= 40; ad += 2)
                {
                    float u = Mathf.Tan(ad * Mathf.Deg2Rad); int x = Mathf.Clamp(128 + Mathf.RoundToInt(u * 128), 0, 255);
                    var c = px[128 * 256 + x]; sb.Append($"{ad}:{c.r * 0.2126f + c.g * 0.7152f + c.b * 0.0722f:F2} ");
                }
                profile?.Invoke(sb.ToString());
            }
            for (int i = 0; i < px.Length; i++)
            {
                float l = px[i].r * 0.2126f + px[i].g * 0.7152f + px[i].b * 0.0722f;
                if (l > peak) { peak = l; best = camera.ViewportPointToRay(new Vector3((i % 256 + 0.5f) / 256f, (i / 256 + 0.5f) / 256f, 0)).direction; }
            }
        }
        camera.targetTexture = null; RenderTexture.active = null; UnityEngine.Object.DestroyImmediate(rt); UnityEngine.Object.DestroyImmediate(tex);
        camera.cullingMask = mask; camera.fieldOfView = fov; camera.transform.rotation = rotC; if (acd) acd.renderPostProcessing = post;
        foreach (var kv in keep) m.SetVector(kv.Key, kv.Value);
        m.SetFloat("_Rotation", rot); m.SetFloat("_Exposure", exp);
        return best;
    }

    static bool Frame(MirrorFakeWriter w, MirrorReader reader, MirrorCamera cam, MirrorEnvironment env, double t, Shot s, bool weatherSim = true)
    {
        w.WriteFrame(t, s.hours, s.rain, 0, s.storm, s.cloud, 2);
        if (!reader.Poll(true)) { Debug.LogError("[DFMirror] SUN no frame"); return false; }
        var h = reader.Current;
        var toSun = -new Vector3(h.sunDirX, h.sunDirY, h.sunDirZ).normalized;
        SunDirLast = toSun;
        var sky = env.Sky;
        var red = sky.MoonDir(0, toSun, sky.utcOverride.Value); var ghost = sky.MoonDir(2, toSun, sky.utcOverride.Value);
        var blue = -toSun;
        var sunP = new MirrorPlanet { dirX = toSun.x, dirY = toSun.y, dirZ = toSun.z, angularRadius = 0.0275f, colR = 1, colG = 1, colB = 1, colA = 1, lightR = 0.965f, lightG = 0.675f, lightB = 0.494f, intensity = 1, flags = MirrorProtocol.PlanetVisible | MirrorProtocol.PlanetActive | MirrorProtocol.PlanetSun, kind = MirrorProtocol.PlanetKindSun };
        var blueP = new MirrorPlanet { dirX = blue.x, dirY = blue.y, dirZ = blue.z, angularRadius = 0.2008f, colR = 1, colG = 1, colB = 1, colA = 1, lightR = 0, lightG = 0, lightB = 1, intensity = 0.9f, flags = MirrorProtocol.PlanetVisible | MirrorProtocol.PlanetActive, kind = MirrorProtocol.PlanetKindBlueMoon };
        var redP = new MirrorPlanet { dirX = red.x, dirY = red.y, dirZ = red.z, angularRadius = 0.0686f, colR = 1, colG = 1, colB = 1, colA = 1, intensity = 0.25f, flags = MirrorProtocol.PlanetVisible | MirrorProtocol.PlanetActive, kind = MirrorProtocol.PlanetKindRedMoon };
        var ghostP = new MirrorPlanet { dirX = ghost.x, dirY = ghost.y, dirZ = ghost.z, angularRadius = 0.0676f, colR = 1, colG = 1, colB = 1, colA = 1, lightR = 1, lightG = 1, lightB = 1, intensity = 0.19f, flags = MirrorProtocol.PlanetVisible | MirrorProtocol.PlanetActive, kind = MirrorProtocol.PlanetKindGhostMoon };
        env.planetOverride = new[] { sunP, blueP, redP, ghostP }; env.planetOverrideCount = 4;
        // the client's header: strongest planet (the blue moon once the sun is below the horizon), the game's gamma colours
        GameColours(toSun.y, out var sc, out var ac, out var fc);
        if (toSun.y < 0) { h.sunDirX = -blue.x; h.sunDirY = -blue.y; h.sunDirZ = -blue.z; }
        h.sunR = sc.r; h.sunG = sc.g; h.sunB = sc.b; h.ambR = ac.r; h.ambG = ac.g; h.ambB = ac.b; h.fogR = fc.r; h.fogG = fc.g; h.fogB = fc.b;
        h.fogStart = 150; h.fogEnd = 342;
        cam.Apply(h);
        env.Apply(h, cam.transform);
        if (weatherSim) env.SimulateWeather(3);
        return true;
    }

    static string Fmt(Color c) => $"({c.r:F2},{c.g:F2},{c.b:F2})";

    static Color Cast(string file)
    {
        var tex = new Texture2D(2, 2); tex.LoadImage(File.ReadAllBytes(file));
        var px = tex.GetPixels32(); double r = 0, g = 0, b = 0; int n = 0;
        for (int i = 0; i < px.Length / 2; i += 13) { r += px[i].r; g += px[i].g; b += px[i].b; n++; } // lower half (row 0 = bottom): the ground
        UnityEngine.Object.DestroyImmediate(tex);
        return new Color((float)(r / n / 255), (float)(g / n / 255), (float)(b / n / 255));
    }

    /// <summary>Connected bright regions (sizes in px, >= 25 px) above lum in an image.</summary>
    static List<int> Blobs(string file, float lum)
    {
        var tex = new Texture2D(2, 2); tex.LoadImage(File.ReadAllBytes(file));
        int W = tex.width, H = tex.height; var px = tex.GetPixels32(); UnityEngine.Object.DestroyImmediate(tex);
        var on = new bool[W * H];
        for (int i = 0; i < px.Length; i++) on[i] = (0.2126f * px[i].r + 0.7152f * px[i].g + 0.0722f * px[i].b) / 255f > lum;
        var res = new List<int>(); var stack = new Stack<int>();
        for (int i = 0; i < on.Length; i++)
        {
            if (!on[i]) continue;
            int size = 0; on[i] = false; stack.Push(i);
            while (stack.Count > 0)
            {
                int p = stack.Pop(); size++; int x = p % W, y = p / W;
                if (x > 0 && on[p - 1]) { on[p - 1] = false; stack.Push(p - 1); }
                if (x < W - 1 && on[p + 1]) { on[p + 1] = false; stack.Push(p + 1); }
                if (y > 0 && on[p - W]) { on[p - W] = false; stack.Push(p - W); }
                if (y < H - 1 && on[p + W]) { on[p + W] = false; stack.Push(p + W); }
            }
            if (size >= 25) res.Add(size);
        }
        res.Sort((a, b) => b.CompareTo(a));
        return res;
    }
}
