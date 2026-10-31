// Before/after water shots: one framed view per entry of Tools/ref/water_shots.json (tag, scene, eye, at).
// -executeMethod DFWaterShots.Run -dfTag before|after
using System;
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFWaterShots
{
    [Serializable] class Shot { public string tag, scene; public float[] eye, at; public float water_y; }
    [Serializable] class List { public Shot[] items; }

    // Play-mode variant (Crest needs the real frame loop): one shot per Unity run, run WITHOUT -quit, e.g.
    // -executeMethod DFWaterShots.RunPlay -dfTag after -dfOnly coast   (DFShotRunner exits the editor when done)
    public static void RunPlay()
    {
        var a = Environment.GetCommandLineArgs(); string suffix = "after", only = "", variant = "";
        for (int i = 0; i < a.Length - 1; i++) { if (a[i] == "-dfTag") suffix = a[i + 1]; if (a[i] == "-dfOnly") only = a[i + 1]; if (a[i] == "-dfVariant") variant = a[i + 1]; }
        var json = File.ReadAllText(DFPaths.Combine(DFPaths.WorldRef, "water_shots.json"));
        var s = JsonUtility.FromJson<List>("{\"items\":" + json + "}").items.First(x => x.tag == only);
        Directory.CreateDirectory(DFWorldGen.ShotRoot);
        EditorSceneManager.OpenScene(s.scene);
        if (variant != "noWater") { var w = DFWorldWater.PrepareShotScene(); if (w != null && w.TryGetComponent<DFUnderwater>(out var uw)) uw.logState = true; }
        var cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>();
        cam.farClipPlane = 4000; cam.fieldOfView = 60;
        cam.transform.position = new Vector3(s.eye[0], s.eye[1], s.eye[2]);
        cam.transform.LookAt(new Vector3(s.at[0], s.at[1], s.at[2]));
        var file = Path.Combine(DFWorldGen.ShotRoot, $"water_{s.tag}_{suffix}.png");
        // Return to the editor loop and let it tick: each tick runs the player loop (Crest's ExecuteAlways update)
        // and renders the camera, like the Scene view does in edit mode. Then shoot and exit.
        int ticks = 0; var started = EditorApplication.timeSinceStartup;
        var probe = new WaveHarmonic.Crest.SampleCollisionHelper(); float crestY = float.NaN; int samples = 0; double sum = 0;
        var at = new Vector3(s.at[0], s.at[1], s.at[2]);
        EditorApplication.update += () =>
        {
            ticks++;
            // Crest's own height query at the shot target (async GPU readback): mean surface height over the frames.
            if (ticks > 60 && probe.Sample(at, out var h)) { samples++; sum += h; crestY = (float)(sum / samples); }
            EditorApplication.QueuePlayerLoopUpdate();
            var rt = RenderTexture.GetTemporary(640, 360, 24); cam.targetTexture = rt; cam.Render(); cam.targetTexture = null; RenderTexture.ReleaseTemporary(rt);
            if (ticks < 200 && EditorApplication.timeSinceStartup - started < 240) return;
            DFWorldGen.RenderShot(cam, file);
            Debug.Log($"[DFWater] ticked shot {s.tag} {suffix} after {ticks} ticks, {EditorApplication.timeSinceStartup - started:F0}s");
            Debug.Log($"[DFWater] height check {s.tag}: Darkfall water {s.water_y:F3}, Crest mean surface {crestY:F3} over {samples} samples, diff {crestY - s.water_y:F3} m");
            EditorApplication.Exit(0);
        };
    }

    public static void Run()
    {
        var a = Environment.GetCommandLineArgs(); string suffix = "before", variant = "", only = "";
        for (int i = 0; i < a.Length - 1; i++) { if (a[i] == "-dfTag") suffix = a[i + 1]; if (a[i] == "-dfVariant") variant = a[i + 1]; if (a[i] == "-dfOnly") only = a[i + 1]; }
        var json = File.ReadAllText(DFPaths.Combine(DFPaths.WorldRef, "water_shots.json"));
        var shots = JsonUtility.FromJson<List>("{\"items\":" + json + "}").items;
        Directory.CreateDirectory(DFWorldGen.ShotRoot);
        foreach (var s in shots)
        {
            if (only != "" && s.tag != only) continue;
            EditorSceneManager.OpenScene(s.scene);
            var water = DFWorldWater.PrepareShotScene();   // adds the Crest water renderer the World scene normally provides
            if (water != null && variant == "noLevel") water.LevelLod.Enabled = false;
            if (water != null && variant == "noClip") water.ClipLod.DefaultClippingState = WaveHarmonic.Crest.DefaultClippingState.NothingClipped;
            var cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>();
            cam.farClipPlane = 4000; cam.fieldOfView = 60;
            cam.transform.position = new Vector3(s.eye[0], s.eye[1], s.eye[2]);
            cam.transform.LookAt(new Vector3(s.at[0], s.at[1], s.at[2]));
            DFWorldWater.WarmUp(cam);
            DFWorldGen.RenderShot(cam, Path.Combine(DFWorldGen.ShotRoot, $"water_{s.tag}_{suffix}.png"));
            Debug.Log($"[DFWater] shot {s.tag} {suffix}");
            if (water != null) UnityEngine.Object.DestroyImmediate(water.gameObject); // unregister before the next scene
        }
    }
}
