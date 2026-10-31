// HDRP pass 6 proof: replays logged "[DFMirror] env: ..." Player.log lines (the live client's values: header + planets table)
// and synthetic frames on Darkfall's real orbit through MirrorEnvironment.Apply -> MirrorLighting, and prints the decision:
// clock, day / night, lamp, lux, colour, exposure, ambient, fog. No rendering, no screenshots.
//   -executeMethod DFMirrorLightingProof.Run -dfLightingLines <file with env lines>
#if DF_HDRP
using System.IO;
using DFMirror;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering.HighDefinition;

public static class DFMirrorLightingProof
{
    public static void Run()
    {
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        var rig = new GameObject("rig");
        var sunGo = new GameObject("sun"); var sun = sunGo.AddComponent<Light>(); sun.type = LightType.Directional; if (!sunGo.GetComponent<HDAdditionalLightData>()) sunGo.AddComponent<HDAdditionalLightData>();
        RenderSettings.sun = sun;
        var env = rig.AddComponent<MirrorEnvironment>(); env.sun = sun;
        var camGo = new GameObject("cam") { tag = "MainCamera" }; var cam = camGo.AddComponent<Camera>(); camGo.AddComponent<HDAdditionalCameraData>();
        cam.farClipPlane = 4000; cam.transform.position = new Vector3(0, 50, 0);
        env.Init();

        void Case(string label, MirrorHeader h, int n)
        {
            env.planetOverride = n > 0 ? planets : null; env.planetOverrideCount = n;
            for (int i = 0; i < 3; i++) env.Apply(h, cam.transform);
            var L = MirrorLighting.Current;
            var ex = MirrorHd.LastExposureLimits;
            Debug.Log($"[DFLightProof] {label,-34} | {L.Describe()} | light {sun.intensity:F2} lux rgb ({sun.color.r:F2},{sun.color.g:F2},{sun.color.b:F2}) dir.y {sun.transform.forward.y:F2} shadow {sun.shadowStrength:F2} | exposure limits {ex.x:F2}..{ex.y:F2} | ambient {RenderSettings.ambientIntensity:F2} fog ({RenderSettings.fogColor.r:F2},{RenderSettings.fogColor.g:F2},{RenderSettings.fogColor.b:F2}) elev {env.SunElevation:F2}");
        }

        // 1) the live lines
        var file = MirrorArgs.Get("-dfLightingLines");
        if (file != null && File.Exists(file))
            foreach (var line in File.ReadAllLines(file))
            {
                var h = new MirrorHeader();
                if (!MirrorFakeWriter.ParseEnvLine(line, ref h, planets, out int n)) continue;
                int arrow = line.IndexOf(" -> ");
                Debug.Log($"[DFLightProof] LIVE line tod {h.timeOfDay:F2} sun rgb ({h.sunR:F2},{h.sunG:F2},{h.sunB:F2}) rain {h.rain:F2} cloud {h.cloud:F2}; logged result then:{(arrow > 0 ? line.Substring(arrow + 3) : " -")}");
                Case($"live tod {h.timeOfDay:F2}", h, n);
            }
        else Debug.Log("[DFLightProof] no -dfLightingLines file");

        // 2) synthetic frames on Darkfall's real orbit (the pass 6 fake writer layout): a day, the dusk and dawn crossfades, night
        foreach (float hr in new[] { 12f, 15f, 18.0f, 18.30f, 18.40f, 18.50f, 18.55f, 18.60f, 18.75f, 21f, 0f, 3f, 5.10f, 5.25f, 5.33f, 5.40f, 5.60f, 6.0f, 7f })
        {
            MirrorFakeWriter.DarkfallSun(hr, out double sx, out double sy, out double sz);
            bool nightHalf = hr / 24f < 0.2f;
            planets[0] = new MirrorPlanet { dirX = (float)sx, dirY = (float)sy, dirZ = (float)sz, angularRadius = 0.26f, colR = 1, colG = 1, colB = 1, colA = 1, lightR = 1, lightG = 1, lightB = 1, intensity = nightHalf ? 0.9f : 1f, flags = 7, kind = MirrorProtocol.PlanetKindSun };
            planets[1] = new MirrorPlanet { dirX = (float)sx, dirY = -(float)sy, dirZ = -(float)sz, angularRadius = 0.27f, colR = 1, colG = 1, colB = 1, colA = 1, lightR = 1, lightG = 1, lightB = 1, intensity = nightHalf ? 1f : 0.9f, flags = 3, kind = MirrorProtocol.PlanetKindBlueMoon };
            if (nightHalf) (planets[0], planets[1]) = (planets[1], planets[0]);   // strongest first
            var s0 = planets[0];
            var h = new MirrorHeader { timeOfDay = hr, sunDirX = -s0.dirX, sunDirY = -s0.dirY, sunDirZ = -s0.dirZ, sunR = 1, sunG = 0.9f, sunB = 0.8f, ambR = 0.4f, ambG = 0.4f, ambB = 0.45f, fogR = 0.6f, fogG = 0.65f, fogB = 0.8f, fogStart = 38, fogEnd = 376, cloud = 0.05f };
            Case($"orbit {hr:F2} h (sun elev {sy:F2})", h, 2);
        }
        // 3) HDRP pass 7: caves - the cave eye, the torch scale, the fill; a fire light (range 10 m) seen at 3 / 6 / 12 m on a
        // 0.3-albedo wall facing it, in EV over the mid-grey of the darkest exposure the auto range allows (a dark cave meters there)
        var torchGo = new GameObject("torch"); var torch = torchGo.AddComponent<Light>(); torch.type = LightType.Point; torchGo.AddComponent<HDAdditionalLightData>();
        var flames = rig.AddComponent<MirrorFlameLights>();
        void Cave(string label, float hr, float cover, bool cavern)
        {
            MirrorHd.DebugCover = cover; MirrorHd.DebugCavern = cavern;
            Orbit(hr, out var h); Case($"{label} {hr:F1} h", h, 2);
            MirrorFlameLights.Params(MirrorFlameLights.Kind.Fire, 1.0f, out _, out float range, out float urp, out _);
            float k = flames.intensityScale * Mathf.Lerp(1f, flames.dayFactor, MirrorHd.Daylight);
            MirrorHd.PointLight(torch, urp * k);
            var ex = MirrorHd.LastExposureLimits;
            float mid = 0.18f * 1.2f * Mathf.Pow(2f, ex.x - MirrorHd.ExposureComp);   // luminance that lands on mid-grey at the lowest EV
            string at = "";
            foreach (float d in new[] { 3f, 6f, 12f }) at += $" {d:F0} m {Mathf.Log(torch.intensity / (d * d) * 0.3f / Mathf.PI / mid, 2f):+0.0;-0.0} EV";
            float sunL = sun.intensity * 0.3f / Mathf.PI;
            Debug.Log($"[DFLightProof] CAVE {label} {hr:F1} h | exposure {ex.x:F2}..{ex.y:F2} | fire {torch.intensity:F1} cd (range {range:F0} m):{at} | lamp through roof {sun.intensity:F2} lux = {Mathf.Log(Mathf.Max(sunL, 1e-6f) / mid, 2f):+0.0;-0.0} EV | {MirrorHd.LightState}");
        }
        foreach (float hr in new[] { 12f, 0f })
        {
            Cave("outdoors", hr, 0f, false);
            Cave("rock cave", hr, 1f, false);
            Cave("sea-roofed cavern", hr, 1f, true);
        }
        MirrorHd.DebugCover = -1;

        // 4) HDRP pass 7: lighting jumps and the camera reflection probe (the admin 06:00 -> 00:00 jump; a dusk crossfade)
        void Frames(float hr, int n, int sleepMs = 0)
        {
            Orbit(hr, out var h); env.planetOverride = planets; env.planetOverrideCount = 2;
            for (int i = 0; i < n; i++) { env.Apply(h, cam.transform); if (sleepMs > 0) System.Threading.Thread.Sleep(sleepMs); }
        }
        void ProbeLog(string label) => Debug.Log($"[DFLightProof] PROBE {label,-40} | night {MirrorLighting.Current.night:F2} lamp {sun.intensity:F2} lux exposure {MirrorHd.LastExposureLimits.x:F2}..{MirrorHd.LastExposureLimits.y:F2} | sun lux published {MirrorLighting.Current.sunLux:F0} | jumps {MirrorHd.LightingJumps} last ({MirrorHd.LastJump}) | probe renders {MirrorHd.ProbeRenders} last ({MirrorHd.ProbeLastReason})");
        Frames(6f, 5, 50); ProbeLog("06:00 settled");
        Frames(6f, 3, 500); ProbeLog("06:00 +1.5 s (no change: no render)");
        Frames(0f, 1); ProbeLog("admin jump to 00:00, first frame");
        Frames(0f, 4, 200); ProbeLog("00:00 +0.8 s (follow-up +0.6 s)");
        Frames(0f, 8, 250); ProbeLog("00:00 +2.8 s (follow-up +2 s)");
        Frames(15f, 1); ProbeLog("admin jump to 15:00, first frame");
        Frames(15f, 10, 300);
        int before = MirrorHd.ProbeRenders;
        for (float hr = 18.30f; hr <= 18.701f; hr += 0.02f) { Frames(hr, 3, 150); }
        ProbeLog($"dusk 18:18 -> 18:42 in 9 s: {MirrorHd.ProbeRenders - before} renders");
        Debug.Log("[DFLightProof] done");
    }

    static readonly MirrorPlanet[] orbitPlanets = new MirrorPlanet[MirrorProtocol.MaxPlanets];
    static MirrorPlanet[] planets => orbitPlanets;
    /// <summary>A frame on Darkfall's real orbit (sun + blue moon, strongest first) at a game hour into the shared planets table.</summary>
    static void Orbit(float hr, out MirrorHeader h)
    {
        MirrorFakeWriter.DarkfallSun(hr, out double sx, out double sy, out double sz);
        bool nightHalf = hr / 24f < 0.2f;
        orbitPlanets[0] = new MirrorPlanet { dirX = (float)sx, dirY = (float)sy, dirZ = (float)sz, angularRadius = 0.26f, colR = 1, colG = 1, colB = 1, colA = 1, lightR = 1, lightG = 1, lightB = 1, intensity = nightHalf ? 0.9f : 1f, flags = 7, kind = MirrorProtocol.PlanetKindSun };
        orbitPlanets[1] = new MirrorPlanet { dirX = (float)sx, dirY = -(float)sy, dirZ = -(float)sz, angularRadius = 0.27f, colR = 1, colG = 1, colB = 1, colA = 1, lightR = 1, lightG = 1, lightB = 1, intensity = nightHalf ? 1f : 0.9f, flags = 3, kind = MirrorProtocol.PlanetKindBlueMoon };
        if (nightHalf) (orbitPlanets[0], orbitPlanets[1]) = (orbitPlanets[1], orbitPlanets[0]);
        var s0 = orbitPlanets[0];
        h = new MirrorHeader { timeOfDay = hr, sunDirX = -s0.dirX, sunDirY = -s0.dirY, sunDirZ = -s0.dirZ, sunR = 1, sunG = 0.9f, sunB = 0.8f, ambR = 0.4f, ambG = 0.4f, ambB = 0.45f, fogR = 0.6f, fogG = 0.65f, fogB = 0.8f, fogStart = 38, fogEnd = 376, cloud = 0.05f };
    }
}
#endif
