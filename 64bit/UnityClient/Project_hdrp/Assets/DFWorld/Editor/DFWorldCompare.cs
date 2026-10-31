// Renders the Unity scene from every camera in 64bit\UnityClient\World\Reference\camera.json (Darkfall reference renders),
// so the two can be compared side by side.  Batch: -executeMethod DFWorldCompare.Run [-dfScene <scene path>]
using System;
using System.IO;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFWorldCompare
{
    [Serializable] public class Shot { public string name, file; public float[] eye, target; public float fov_vertical_deg; }
    [Serializable] public class Cams { public Shot[] shots; public float near, far; }

    [MenuItem("Darkfall/Render reference cameras (camera.json)")]
    public static void Run()
    {
        var scene = "Assets/DFWorld/Scenes/Area_S18_R18_T18_S17_S19.unity";
        var args = Environment.GetCommandLineArgs();
        for (int i = 0; i < args.Length - 1; i++) if (args[i] == "-dfScene") scene = args[i + 1];
        EditorSceneManager.OpenScene(scene);
        var cams = JsonUtility.FromJson<Cams>(File.ReadAllText(DFPaths.Combine(DFPaths.WorldReference, "camera.json")));
        var outDir = DFPaths.Combine(DFPaths.WorldScreenshots, "compare"); Directory.CreateDirectory(outDir);
        var cam = Camera.main;
        cam.nearClipPlane = cams.near > 0 ? cams.near : 0.3f; cam.farClipPlane = cams.far > 0 ? Mathf.Max(cams.far, 2000) : 2000;
        foreach (var s in cams.shots)
        {
            if (s.name.EndsWith("_nofog")) continue;
            cam.fieldOfView = s.fov_vertical_deg;
            cam.transform.position = new Vector3(s.eye[0], s.eye[1], s.eye[2]);
            var tgt = new Vector3(s.target[0], s.target[1], s.target[2]); var dir = (tgt - cam.transform.position).normalized;
            cam.transform.LookAt(tgt, Mathf.Abs(dir.y) > 0.99f ? Vector3.forward : Vector3.up);
            DFWorldGen.RenderShot(cam, Path.Combine(outDir, "unity_" + s.file));
        }
    }
}
