// Cinematic full-res shots around a cavern city: an eye-level orbit, up-looks at the cavern roof, a close wall, and an
// aerial. -executeMethod DFWorldCave.Run -dfScene <path> -dfPos cx,cy,cz -dfTag <name>
using System;
using System.Globalization;
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFWorldCave
{
    public static void Run()
    {
        var a = Environment.GetCommandLineArgs();
        string scene = "Assets/DFWorld/Scenes/N23.unity"; Vector3 c = Vector3.zero; string tag = "cave";
        for (int i = 0; i < a.Length - 1; i++)
        {
            if (a[i] == "-dfScene") scene = a[i + 1];
            if (a[i] == "-dfTag") tag = a[i + 1];
            if (a[i] == "-dfPos") { var p = a[i + 1].Split(','); c = new Vector3(float.Parse(p[0], CultureInfo.InvariantCulture), float.Parse(p[1], CultureInfo.InvariantCulture), float.Parse(p[2], CultureInfo.InvariantCulture)); }
        }
        EditorSceneManager.OpenScene(scene);
        var cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>();
        cam.farClipPlane = 3500; cam.fieldOfView = 62;
        Directory.CreateDirectory(DFWorldGen.ShotRoot);
        int i2 = 0;
        void Shot(Vector3 eye, Vector3 at) { cam.transform.position = eye; cam.transform.LookAt(at); DFWorldGen.RenderShot(cam, Path.Combine(DFWorldGen.ShotRoot, $"{tag}_{++i2:00}.png")); }

        // eye-level orbit around the city centre (6 directions), looking slightly up across the centre
        for (int k = 0; k < 6; k++)
        {
            float ang = k * 60 * Mathf.Deg2Rad;
            var eye = c + new Vector3(Mathf.Cos(ang) * 95, 6, Mathf.Sin(ang) * 95);
            Shot(eye, c + new Vector3(0, 12, 0));
        }
        // two up-looks at the cavern roof / arches
        Shot(c + new Vector3(30, 2, 20), c + new Vector3(30, 120, 20));
        Shot(c + new Vector3(-40, 2, -30), c + new Vector3(-40, 120, -30));
        // close look at a cavern wall for rock texture/colour
        Shot(c + new Vector3(60, 10, 0), c + new Vector3(160, 30, 0));
        // aerial looking down into the cavern
        Shot(c + new Vector3(-140, 180, -140), c + new Vector3(0, 0, 0));
        Debug.Log($"[DFWorld] cave shots: {i2} for {tag}");
    }
}
