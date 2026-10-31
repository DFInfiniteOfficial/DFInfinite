// Diagnostics for the generated tile scenes (batch: -executeMethod DFWorldDebug.Dump).
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFWorldDebug
{
    public static void Dump()
    {
        EditorSceneManager.OpenScene("Assets/DFWorld/Scenes/S18.unity");
        var t = Object.FindFirstObjectByType<Terrain>(); var td = t.terrainData;
        Debug.Log($"[DFDBG] material {t.materialTemplate?.name} shader {t.materialTemplate?.shader?.name} layers {td.terrainLayers.Length} amr {td.alphamapResolution} details {td.detailPrototypes.Length} trees {td.treeInstanceCount}");
        var am = td.GetAlphamaps(0, 0, td.alphamapWidth, td.alphamapHeight);
        for (int k = 0; k < td.terrainLayers.Length; k++)
        {
            double s = 0; float mx = 0; for (int z = 0; z < td.alphamapHeight; z += 4) for (int x = 0; x < td.alphamapWidth; x += 4) { s += am[z, x, k]; mx = Mathf.Max(mx, am[z, x, k]); }
            var l = td.terrainLayers[k];
            Debug.Log($"[DFDBG] layer {k} {l?.name} diffuse {l?.diffuseTexture?.name} {l?.diffuseTexture?.width} mean {s / (256.0 * 256):F3} max {mx:F2}");
        }
        for (int i = 0; i < td.detailPrototypes.Length; i++) Debug.Log($"[DFDBG] detail {i} total {td.GetDetailLayer(0, 0, td.detailWidth, td.detailHeight, i).Cast<int>().Sum()}");
        var tex = new Texture2D(2, 2); tex.LoadImage(File.ReadAllBytes(DFPaths.Combine(DFPaths.WorldExport, "S18", "splat_07.png")));
        Debug.Log($"[DFDBG] splat format {tex.format} {tex.width} sample {tex.GetPixels32()[500 * tex.width + 500]}");
    }
}

public static class DFWorldKeepCheck
{
    // Compares Unity terrain height under every Darkfall building with the exported exact heights, and renders the keep.
    public static void Run()
    {
        EditorSceneManager.OpenScene("Assets/DFWorld/Scenes/S18.unity");
        var t = Object.FindFirstObjectByType<Terrain>();
        var raw = File.ReadAllBytes(DFPaths.Combine(DFPaths.WorldExport, "S18", "heights.f32"));
        float worst = 0; int n = 0;
        foreach (var line in File.ReadAllLines(DFPaths.Combine(DFPaths.WorldExport, "S18", "placements.csv")).Skip(1))
        {
            var f = line.Split(','); if (f[0] != "building") continue;
            float x = float.Parse(f[3], System.Globalization.CultureInfo.InvariantCulture), z = float.Parse(f[5], System.Globalization.CultureInfo.InvariantCulture);
            int i = Mathf.RoundToInt(x - 2048), j = Mathf.RoundToInt(z + 2048); if (i < 0 || j < 0 || i > 1024 || j > 1024) continue;
            float exact = System.BitConverter.ToSingle(raw, (j * 1025 + i) * 4);
            float unity = t.SampleHeight(new Vector3(i + 2048, 0, j - 2048)) + t.transform.position.y;
            worst = Mathf.Max(worst, Mathf.Abs(exact - unity)); n++;
        }
        Debug.Log($"[DFDBG] buildings {n}, worst |unity terrain - darkfall exact| = {worst:F4} m");
        var keep = new Vector3(2702, 0, -1640);
        var b = Object.FindObjectsByType<MeshRenderer>(FindObjectsSortMode.None).Where(r => r.name.StartsWith("human_keep")).Select(r => r.bounds).ToList();
        if (b.Count > 0) { var bb = b[0]; foreach (var x in b) bb.Encapsulate(x); keep = bb.center; Debug.Log($"[DFDBG] keep bounds {bb.center} size {bb.size}"); }
        var cam = Camera.main;
        int k = 0;
        foreach (var dir in new[] { Vector3.forward, Vector3.right, Vector3.back, Vector3.left })
        {
            var eye = keep - dir * 140; eye.y = t.SampleHeight(eye) + t.transform.position.y + 2;
            var at = keep; at.y = eye.y + 10;
            cam.transform.position = eye; cam.transform.LookAt(at);
            DFWorldGen.RenderShot(cam, DFPaths.Combine(DFPaths.EnsureDir(DFPaths.WorldScreenshots), $"S18_keep_check_{++k}.png"));
        }
    }
}
