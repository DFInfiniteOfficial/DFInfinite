// Lamps pass (2026-11-01) test, underground lamps (owner on Shoal: "almost pitch black, the lamps barely light anything").
//  1. Shoal survey: opens the N23 tile scene, counts the lamps the flame lights find (by kind and prop; double flame submeshes
//     merged), places the lights for a camera in a lit street with Shoal's cavern eye forced and logs each light (candela,
//     range - the hanging height found by the ground probe shows in both).
//  2. Lamp stage: a flat 0.3-albedo floor with Shoal's real lamp materials - a post lantern (3 m up), a torch (2 m), a brazier
//     (1.2 m), 20 m apart - under the cave eye at midnight and noon; measures the floor luminance at each lamp's foot, 3 / 6 /
//     9 m out and midway between lamps, in EV against mid-grey output, with the eye fixed at EV 3.5 and with the auto eye.
// Offline renders do not match live lighting: Screenshots\hdrp_player\lamps_*.png are a layout check only.
//   -executeMethod DFMirrorLampsTest.Run
#if DF_HDRP
using System.Collections.Generic;
using System.IO;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering.HighDefinition;

public static class DFMirrorLampsTest
{
    const string Scene = "Assets/DFWorld/Scenes/N23.unity";
    const string Mats = "Assets/DFWorld/DF/Materials/";
    static string Out => DFPaths.Combine(DFPaths.Screenshots, "hdrp_player");

    public static void Run()
    {
        Directory.CreateDirectory(Out);
        EditorSettings.asyncShaderCompilation = false; ShaderUtil.allowAsyncCompilation = false;
        Survey();
        Stage();
        MirrorHd.DebugCover = -1; MirrorHd.DebugFixedEV = float.NaN; MirrorHd.InstantExposure(false);
        foreach (var (k, sz, label) in new[] { (MirrorFlameLights.Kind.Candle, 0.3f, "candle"), (MirrorFlameLights.Kind.Lantern, 0.4f, "small lantern"), (MirrorFlameLights.Kind.Lantern, 1.2f, "big lantern"), (MirrorFlameLights.Kind.Fire, 0.6f, "torch"), (MirrorFlameLights.Kind.Fire, 2f, "brazier"), (MirrorFlameLights.Kind.Fire, 4f, "bonfire") })
        {
            MirrorFlameLights.UndergroundParams(k, sz, out float r, out float cd);
            Debug.Log($"[DFLamps] table {label,-13} size {sz:F1}: range {r:F1} m, {cd:F0} cd");
        }
        Debug.Log("[DFLamps] done");
    }

    static (Light sun, MirrorEnvironment env, Camera cam, MirrorFlameLights flames) Rig()
    {
        var rig = new GameObject("rig");
        var sunGo = new GameObject("sun"); var sun = sunGo.AddComponent<Light>(); sun.type = LightType.Directional; if (!sunGo.GetComponent<HDAdditionalLightData>()) sunGo.AddComponent<HDAdditionalLightData>();
        sun.shadows = LightShadows.Soft; RenderSettings.sun = sun;
        var env = rig.AddComponent<MirrorEnvironment>(); env.sun = sun;
        var camGo = new GameObject("cam") { tag = "MainCamera" }; var cam = camGo.AddComponent<Camera>(); camGo.AddComponent<HDAdditionalCameraData>();
        cam.fieldOfView = 60; cam.farClipPlane = 2000; cam.nearClipPlane = 0.1f;
        env.Init();
        return (sun, env, cam, rig.AddComponent<MirrorFlameLights>());
    }

    static void LogLights(string label, Vector3 from)
    {
        foreach (var l in Object.FindObjectsByType<Light>(FindObjectsInactive.Exclude, FindObjectsSortMode.None))
            if (l.type == LightType.Point && l.enabled)
                Debug.Log($"[DFLamps] {label} light {l.name} {(l.transform.position - from).magnitude:F1} m from the camera at y {l.transform.position.y:F1}: {l.intensity:F0} {l.lightUnit} range {l.range:F1} shadows {l.shadows}");
    }

    // ------------------------------------------------------------------ 1. Shoal survey
    static void Survey()
    {
        var scene = EditorSceneManager.OpenScene(Scene, OpenSceneMode.Single);
        MirrorFlameLights.ResetRegistry();
        int found = MirrorFlameLights.ScanScene(scene);
        var byKind = new Dictionary<MirrorFlameLights.Kind, int>(); var names = new Dictionary<string, int>(); var pos = new List<Vector3>();
        for (int i = 0; i < MirrorFlameLights.FlameCount; i++)
        {
            if (!MirrorFlameLights.TryGetFlame(i, out var p, out var k)) continue;
            byKind[k] = byKind.TryGetValue(k, out int c) ? c + 1 : 1;
            string n = MirrorFlameLights.FlameName(i) ?? "?"; names[n] = names.TryGetValue(n, out int c2) ? c2 + 1 : 1;
            pos.Add(p);
        }
        Debug.Log($"[DFLamps] N23: {found} lamps (flame submeshes within 1 m merged) | " + string.Join(", ", System.Linq.Enumerable.Select(byKind, kv => $"{kv.Key} {kv.Value}")));
        foreach (var kv in names) Debug.Log($"[DFLamps]   {kv.Key}: {kv.Value}");
        if (pos.Count == 0) { Debug.LogError("[DFLamps] FAIL: no lamps found in N23"); return; }
        int best = 0, bestN = -1;
        for (int i = 0; i < pos.Count; i++) { int n = 0; foreach (var q in pos) if ((q - pos[i]).sqrMagnitude < 625) n++; if (n > bestN) { bestN = n; best = i; } }
        var lamp = pos[best];
        // colliders for the hanging-height probe (in memory; the scene is never saved)
        foreach (var mf in Object.FindObjectsByType<MeshFilter>(FindObjectsInactive.Exclude, FindObjectsSortMode.None))
            if (mf.sharedMesh && (mf.transform.position - lamp).sqrMagnitude < 200f * 200f && !mf.GetComponent<Collider>()) mf.gameObject.AddComponent<MeshCollider>().sharedMesh = mf.sharedMesh;
        Physics.SyncTransforms();
        var (sun, env, cam, flames) = Rig();
        cam.transform.position = lamp + new Vector3(0, -6f, 8f); cam.transform.LookAt(lamp);
        MirrorHd.DebugCover = 1f; MirrorHd.DebugCavern = true;
        Orbit(0f, out var h); env.planetOverride = orbitPlanets; env.planetOverrideCount = 2;
        for (int i = 0; i < 3; i++) { env.Apply(h, cam.transform); flames.Place(cam, i * 0.05f); }
        Debug.Log($"[DFLamps] Shoal street lamp at {lamp} ({bestN} lamps within 25 m): {flames.LastLights} lights placed (cap {MirrorFlameLights.UndergroundCount}) | {MirrorHd.LightState}");
        LogLights("Shoal", cam.transform.position);
        MirrorHd.DebugCover = -1;
    }

    // ------------------------------------------------------------------ 2. lamp stage
    static void Stage()
    {
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        MirrorFlameLights.ResetRegistry();
        var floor = GameObject.CreatePrimitive(PrimitiveType.Plane); floor.transform.localScale = Vector3.one * 20;   // 200 m
        var floorMat = new Material(Shader.Find("HDRP/Lit"));
        floorMat.SetColor("_BaseColor", new Color(0.3f, 0.3f, 0.3f)); floorMat.SetFloat("_Metallic", 0f); floorMat.SetFloat("_Smoothness", 0.25f);   // 0.3 albedo stone grey
        HDMaterial.ValidateMaterial(floorMat);
        floor.GetComponent<Renderer>().sharedMaterial = floorMat;
        var lamps = new[] { (new Vector3(-20, 3f, 0), "post lantern 3 m", "lightpole_alfar_01_m2", 0.5f), (new Vector3(0, 2f, 0), "torch 2 m", "smelter_01_m8", 0.5f), (new Vector3(20, 1.2f, 0), "brazier 1.2 m", "smelter_01_m8", 1.6f) };
        foreach (var l in lamps)
        {
            var q = GameObject.CreatePrimitive(PrimitiveType.Quad); Object.DestroyImmediate(q.GetComponent<Collider>());
            q.name = l.Item2; q.transform.position = l.Item1; q.transform.localScale = Vector3.one * l.Item4;
            q.GetComponent<Renderer>().sharedMaterial = AssetDatabase.LoadAssetAtPath<Material>(Mats + l.Item3 + ".mat");
            var post = GameObject.CreatePrimitive(PrimitiveType.Cube); Object.DestroyImmediate(post.GetComponent<Collider>());
            post.transform.position = new Vector3(l.Item1.x, (l.Item1.y - 0.5f) * 0.5f, l.Item1.z + 0.3f); post.transform.localScale = new Vector3(0.15f, Mathf.Max(0.1f, l.Item1.y - 0.5f), 0.15f);
            post.GetComponent<Renderer>().sharedMaterial = floorMat;
        }
        Physics.SyncTransforms();
        int reg = MirrorFlameLights.ScanScene(UnityEngine.SceneManagement.SceneManager.GetActiveScene());
        Debug.Log($"[DFLamps] stage: {reg} lamps registered");
        var (sun, env, cam, flames) = Rig();
        cam.transform.position = new Vector3(0, 1.7f, -24f); cam.transform.LookAt(new Vector3(0, 0, 2f)); cam.fieldOfView = 75;
        MirrorHd.DebugCover = 1f; MirrorHd.DebugCavern = true;
        MirrorHd.InstantExposure(true);
        var rt = new RenderTexture(1280, 720, 24, RenderTextureFormat.ARGB32); var tex = new Texture2D(1280, 720, TextureFormat.RGB24, false);
        float Lum(Vector3 w)
        {
            var sp = cam.WorldToScreenPoint(w); int cx = Mathf.RoundToInt(sp.x * 1280f / cam.pixelWidth), cy = Mathf.RoundToInt(sp.y * 720f / cam.pixelHeight);
            double s = 0; int n = 0;
            for (int y = cy - 4; y <= cy + 4; y++) for (int x = cx - 4; x <= cx + 4; x++)
                {
                    if (x < 0 || y < 0 || x >= 1280 || y >= 720) continue;
                    var c = tex.GetPixel(x, y).linear; s += 0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b; n++;
                }
            return n > 0 ? (float)(s / n) : -1;
        }
        string EV(float v) => v <= 0 ? " black" : $"{Mathf.Log(v / 0.18f, 2f):+0.0;-0.0} EV";   // vs mid-grey output (0.18 linear)
        foreach (float fixedEv in new[] { MirrorHd.CaveEVCentre, float.NaN })
            foreach (float hr in new[] { 0f, 12f })
            {
                MirrorHd.DebugFixedEV = fixedEv;
                Orbit(hr, out var h); env.planetOverride = orbitPlanets; env.planetOverrideCount = 2;
                cam.targetTexture = rt;
                for (int i = 0; i < 12; i++) { env.Apply(h, cam.transform); flames.Place(cam, i * 0.05f); cam.Render(); }
                RenderTexture.active = rt; tex.ReadPixels(new Rect(0, 0, 1280, 720), 0, 0); tex.Apply();
                string tag = $"lamps_stage_{(hr < 6 ? "night" : "noon")}{(float.IsNaN(fixedEv) ? "_auto" : "_ev" + fixedEv.ToString("F1"))}";
                File.WriteAllBytes(Path.Combine(Out, tag + ".png"), tex.EncodeToPNG());
                var ex = MirrorHd.LastExposureLimits;
                Debug.Log($"[DFLamps] {tag}: {flames.LastLights} lamp lights, exposure {ex.x:F2}..{ex.y:F2}, sun {sun.intensity:F2} lux | {MirrorHd.LightState}");
                foreach (var l in lamps)
                {
                    var f = new Vector3(l.Item1.x, 0, l.Item1.z - 0.6f);   // in front of the post, towards the camera
                    Debug.Log($"[DFLamps]   {l.Item2,-17} foot {EV(Lum(f))} | 3 m {EV(Lum(f + new Vector3(0, 0, -3)))} | 6 m {EV(Lum(f + new Vector3(0, 0, -6)))} | 9 m {EV(Lum(f + new Vector3(0, 0, -9)))}");
                }
                Debug.Log($"[DFLamps]   between the lamps (10 m from both, 6 m out) {EV(Lum(new Vector3(-10, 0, -6)))} / {EV(Lum(new Vector3(10, 0, -6)))}");
                if (hr < 6 && !float.IsNaN(fixedEv)) LogLights("stage", cam.transform.position);
            }
        cam.targetTexture = null; RenderTexture.active = null;
    }

    static readonly MirrorPlanet[] orbitPlanets = new MirrorPlanet[MirrorProtocol.MaxPlanets];
    /// <summary>A frame on Darkfall's real orbit (as DFMirrorLightingProof.Orbit).</summary>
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
