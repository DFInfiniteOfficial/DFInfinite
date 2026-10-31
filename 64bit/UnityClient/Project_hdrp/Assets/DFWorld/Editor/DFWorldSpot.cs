// Render a scene from a given Darkfall world position, four compass directions. Debug helper for locating objects.
// -executeMethod DFWorldSpot.Run -dfScene <path> -dfPos x,y,z [-dfAt x,y,z] [-dfSun pitch,yaw[,intensity]]
// -executeMethod DFWorldSpot.Run -dfShotList <file>: several framed shots in one run, one per line
//   "<scene path> <tag> px,py,pz ax,ay,az [pitch,yaw[,intensity]]" (# = comment); before/after comparisons of one spot.
using System;
using System.Globalization;
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFWorldSpot
{
    public static void Run()
    {
        var a = Environment.GetCommandLineArgs();
        string scene = "Assets/DFWorld/Scenes/N23.unity"; Vector3 pos = Vector3.zero; Vector3? at = null; string tag = "spot";
        string sun = null;
        for (int i = 0; i < a.Length - 1; i++)
        {
            if (a[i] == "-dfShotList") { ShotList(a[i + 1]); return; }
            if (a[i] == "-dfSun") sun = a[i + 1];
            if (a[i] == "-dfScene") scene = a[i + 1];
            if (a[i] == "-dfPos") { var p = a[i + 1].Split(','); pos = new Vector3(float.Parse(p[0], CultureInfo.InvariantCulture), float.Parse(p[1], CultureInfo.InvariantCulture), float.Parse(p[2], CultureInfo.InvariantCulture)); }
            if (a[i] == "-dfTag") tag = a[i + 1];
            if (a[i] == "-dfAt") { var p = a[i + 1].Split(','); at = new Vector3(float.Parse(p[0], CultureInfo.InvariantCulture), float.Parse(p[1], CultureInfo.InvariantCulture), float.Parse(p[2], CultureInfo.InvariantCulture)); }
        }
        EditorSceneManager.OpenScene(scene);
        if (sun != null) SetSun(sun);
        if (a.Contains("-dfNoCliff")) // debug: terrains without the cliff layer (in-memory copy, nothing saved)
            foreach (var t in UnityEngine.Object.FindObjectsByType<Terrain>(FindObjectsSortMode.None))
            { var m = new Material(t.materialTemplate); m.SetFloat("_CliffStart", 5); m.SetFloat("_CliffEnd", 6); t.materialTemplate = m; }
        var cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>();
        cam.farClipPlane = 3000;
        Directory.CreateDirectory(DFWorldGen.ShotRoot);
        if (at.HasValue) // -dfAt x,y,z: one framed shot from pos looking at that point
        {
            cam.transform.position = pos; cam.transform.LookAt(at.Value); cam.fieldOfView = 50;
            DFWorldGen.RenderShot(cam, Path.Combine(DFWorldGen.ShotRoot, $"{tag}.png"));
            return;
        }
        for (int d = 0; d < 4; d++)
        {
            cam.transform.position = pos;
            cam.transform.rotation = Quaternion.Euler(8, d * 90, 0);
            DFWorldGen.RenderShot(cam, Path.Combine(DFWorldGen.ShotRoot, $"{tag}_{d * 90:000}.png"));
        }
        // one elevated look-down
        cam.transform.position = pos + new Vector3(0, 120, -120);
        cam.transform.LookAt(pos);
        DFWorldGen.RenderShot(cam, Path.Combine(DFWorldGen.ShotRoot, $"{tag}_top.png"));
    }

    static Vector3 V(string s) { var p = s.Split(','); return new Vector3(float.Parse(p[0], CultureInfo.InvariantCulture), float.Parse(p[1], CultureInfo.InvariantCulture), float.Parse(p[2], CultureInfo.InvariantCulture)); }

    // Sun direction (and intensity) for judging a spot under the game's lower, darker sun: "pitch,yaw[,intensity]".
    static void SetSun(string s)
    {
        var p = s.Split(',').Select(x => float.Parse(x, CultureInfo.InvariantCulture)).ToArray();
        var sun = UnityEngine.Object.FindObjectsByType<Light>(FindObjectsSortMode.None).FirstOrDefault(l => l.type == LightType.Directional);
        if (sun == null) return;
        sun.transform.rotation = Quaternion.Euler(p[0], p[1], 0);
        if (p.Length > 2) sun.intensity = p[2];
    }

    static void ShotList(string file)
    {
        Directory.CreateDirectory(DFWorldGen.ShotRoot);
        string open = null; Quaternion sunRot = Quaternion.identity; float sunI = 0; Light sunL = null; Camera cam = null;
        foreach (var raw in File.ReadAllLines(file))
        {
            var f = raw.Split(new[] { ' ', '	' }, StringSplitOptions.RemoveEmptyEntries);
            if (f.Length < 4 || f[0].StartsWith("#")) continue;
            if (f[0] != open)
            {
                EditorSceneManager.OpenScene(f[0]); open = f[0];
                if (Environment.GetCommandLineArgs().Contains("-dfNoPatch"))   // debug: hide the overhang / wall patches (shows the holes)
                    foreach (var r in UnityEngine.Object.FindObjectsByType<MeshRenderer>(FindObjectsSortMode.None)) if (r.name.StartsWith("Terrain patch") || r.name.StartsWith("Patch skirt")) r.enabled = false;
                sunL = UnityEngine.Object.FindObjectsByType<Light>(FindObjectsSortMode.None).FirstOrDefault(l => l.type == LightType.Directional);
                if (sunL != null) { sunRot = sunL.transform.rotation; sunI = sunL.intensity; }
                cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>(); cam.farClipPlane = 3000;
            }
            if (sunL != null) { sunL.transform.rotation = sunRot; sunL.intensity = sunI; }   // scene default unless the line sets one
            if (f.Length > 4) SetSun(f[4]);
            cam.transform.position = V(f[2]); cam.transform.LookAt(V(f[3])); cam.fieldOfView = 50;
            DFWorldGen.RenderShot(cam, Path.Combine(DFWorldGen.ShotRoot, f[1] + ".png"));
        }
    }
}
