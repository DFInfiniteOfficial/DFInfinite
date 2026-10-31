// Renders every replacement prefab alone (sun + sky, grey ground) and logs how much of it is near-white,
// to catch materials that do not render in URP.  Batch: -executeMethod DFWorldPrefabTest.Run
using System.IO;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFWorldPrefabTest
{
    public static void Run()
    {
        EditorSceneManager.NewScene(NewSceneSetup.DefaultGameObjects, NewSceneMode.Single);
        EditorSettings.asyncShaderCompilation = false; ShaderUtil.allowAsyncCompilation = false;
        var cam = Camera.main; cam.clearFlags = CameraClearFlags.SolidColor; cam.backgroundColor = new Color(0.2f, 0.3f, 0.5f);
        var dir = DFPaths.Combine(DFPaths.WorldScreenshots, "prefab_test"); Directory.CreateDirectory(dir);
        var rt = new RenderTexture(256, 256, 24); var tex = new Texture2D(256, 256, TextureFormat.RGB24, false);
        foreach (var name in DFWorldGen.AllReplacementPrefabNames())
        {
            var pf = DFWorldGen.FindPrefab(name); if (pf == null) { Debug.Log($"[PT] {name} MISSING"); continue; }
            var go = (GameObject)PrefabUtility.InstantiatePrefab(pf);
            var rs = go.GetComponentsInChildren<Renderer>(); var b = rs[0].bounds; foreach (var r in rs) b.Encapsulate(r.bounds);
            float d = b.extents.magnitude * 2.2f;
            cam.transform.position = b.center + new Vector3(0, b.extents.y * 0.3f, -d); cam.transform.LookAt(b.center); cam.farClipPlane = d * 4;
            cam.targetTexture = rt; cam.Render(); cam.Render(); RenderTexture.active = rt;
            tex.ReadPixels(new Rect(0, 0, 256, 256), 0, 0); tex.Apply();
            int white = 0, obj = 0; foreach (var c in tex.GetPixels32()) { bool bg = c.b > 100 && c.r < 70; if (!bg) { obj++; if (c.r > 235 && c.g > 235 && c.b > 235) white++; } }
            File.WriteAllBytes(Path.Combine(dir, name + ".png"), tex.EncodeToPNG());
            Debug.Log($"[PT] {name} pixels {obj} white {(obj > 0 ? 100f * white / obj : 0):F0}%");
            cam.targetTexture = null; Object.DestroyImmediate(go);
        }
    }
}
