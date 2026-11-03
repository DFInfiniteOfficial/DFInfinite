// 2026-10-31 HDRP character creator (editor half; DFMirrorDungeons.BuildCreator calls it).
// The creator page zz_charcreator.lvl has its own terrain (terrain_a01.ter at -1872 0 1872, a standard 1024 m tile layout). The
// export (Tools\dungeons\export_creator.py) rasterizes it with the world exporter's TIN sampler into terrain/heights.f32 +
// splat_<id>.png + terrain.json (World/Export/<tile> conventions); this builds a Unity Terrain from it with the world's own ground
// layers (Assets/DFWorld/Shared/TL_DF_<id>_<name>.terrainlayer, read only) and the world's terrain material (DF_TerrainCliff.mat,
// shared, read only), so the creator ground looks like the HDRP world. Assets go to Assets/DFMirror/Creator (DFMirror-owned).
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEngine;

public static class DFMirrorCreatorBuild
{
    const string WorldShared = "Assets/DFWorld/Shared";

    [Serializable] class Layer { public int id; public string name; public string file; public float share; public float[] mean_rgb; }
    [Serializable] class Meta { public string tile; public float corner_x, corner_z, size, min_height, max_height; public int resolution; public Layer[] layers; }

    static TerrainLayer FindLayer(Layer l, List<string> report)
    {
        var exact = $"{WorldShared}/TL_DF_{l.id:00}_{l.name}.terrainlayer";
        var tl = AssetDatabase.LoadAssetAtPath<TerrainLayer>(exact);
        if (tl) return tl;
        // a ground type the world never used (terrain_snow_normal_01 = 21): the closest the world has
        var all = Directory.GetFiles(WorldShared, "TL_DF_*.terrainlayer").Select(p => p.Replace('\\', '/')).ToList();
        string pick = null;
        if (l.name.Contains("snow")) pick = all.FirstOrDefault(p => p.EndsWith("_snow.terrainlayer"));
        if (pick == null) pick = all.FirstOrDefault(p => p.Contains("rock_light")) ?? all.FirstOrDefault();
        report.Add($"{l.name} (id {l.id}) -> {(pick != null ? Path.GetFileNameWithoutExtension(pick) : "none")}");
        return pick != null ? AssetDatabase.LoadAssetAtPath<TerrainLayer>(pick) : null;
    }

    /// <summary>Terrain GameObject (child of parent) from the creator terrain export, or null when there is none.</summary>
    public static Terrain Terrain(string src, string dstDir, string page, Transform parent)
    {
        var metaPath = Path.Combine(src, "terrain.json");
        if (!File.Exists(metaPath)) { Debug.LogWarning("[DFMirror] creator: no terrain export (" + metaPath + ") - props only"); return null; }
        var meta = JsonUtility.FromJson<Meta>(File.ReadAllText(metaPath));
        int res = meta.resolution;
        var raw = File.ReadAllBytes(Path.Combine(src, "heights.f32"));
        if (raw.Length != res * res * 4) throw new Exception($"creator heights.f32: {raw.Length} bytes, expected {res * res * 4}");
        float span = Mathf.Max(1, meta.max_height - meta.min_height);
        var h = new float[res, res];
        for (int z = 0; z < res; z++) for (int x = 0; x < res; x++) h[z, x] = (BitConverter.ToSingle(raw, (z * res + x) * 4) - meta.min_height) / span;
        var td = new TerrainData { heightmapResolution = res };
        var tdPath = $"{dstDir}/{page}_TerrainData.asset";
        AssetDatabase.DeleteAsset(tdPath); AssetDatabase.CreateAsset(td, tdPath);   // first: alphamaps painted before CreateAsset are lost
        td.size = new Vector3(meta.size, span, meta.size);
        td.SetHeights(0, 0, h);
        // one Unity layer per distinct TerrainLayer (two ground types on one layer are summed, as DFWorldGen does)
        var report = new List<string>();
        var layers = new List<TerrainLayer>(); var channel = new int[meta.layers.Length];
        for (int k = 0; k < meta.layers.Length; k++)
        {
            var tl = FindLayer(meta.layers[k], report);
            if (!tl) { channel[k] = -1; continue; }
            channel[k] = layers.IndexOf(tl); if (channel[k] < 0) { channel[k] = layers.Count; layers.Add(tl); }
        }
        if (layers.Count == 0) throw new Exception("creator terrain: no TL_DF_* terrain layers in " + WorldShared);
        td.terrainLayers = layers.ToArray();
        int amr = 1024; td.alphamapResolution = amr;
        var am = new float[amr, amr, layers.Count];
        for (int k = 0; k < meta.layers.Length; k++)
        {
            int ch = channel[k]; if (ch < 0) continue;
            var tex = new Texture2D(2, 2); tex.LoadImage(File.ReadAllBytes(Path.Combine(src, meta.layers[k].file)));
            var px = tex.GetPixels32(); int w = tex.width; bool alpha8 = tex.format == TextureFormat.Alpha8;
            for (int z = 0; z < amr; z++)
            {
                int fz = Mathf.Min(res - 1, Mathf.RoundToInt(z * (res - 1) / (float)(amr - 1)));
                int py = tex.height - 1 - fz;   // PNG row 0 = z row 0; LoadImage flips
                for (int x = 0; x < amr; x++)
                {
                    int fx = Mathf.Min(res - 1, Mathf.RoundToInt(x * (res - 1) / (float)(amr - 1)));
                    var c = px[py * w + fx]; am[z, x, ch] += (alpha8 ? c.a : c.r) / 255f;
                }
            }
            UnityEngine.Object.DestroyImmediate(tex);
        }
        for (int z = 0; z < amr; z++) for (int x = 0; x < amr; x++)
        {
            float s = 0; for (int k = 0; k < layers.Count; k++) s += am[z, x, k];
            if (s <= 0) { am[z, x, 0] = 1; continue; }
            for (int k = 0; k < layers.Count; k++) am[z, x, k] /= s;
        }
        td.SetAlphamaps(0, 0, am);
        EditorUtility.SetDirty(td);
        var go = UnityEngine.Terrain.CreateTerrainGameObject(td); go.name = "Terrain " + page;
        foreach (var c in go.GetComponents<Collider>()) UnityEngine.Object.DestroyImmediate(c);   // the mirror uses no physics
        go.transform.SetParent(parent, false);
        go.transform.position = new Vector3(meta.corner_x, meta.min_height, meta.corner_z);
        var t = go.GetComponent<Terrain>();
        var mat = AssetDatabase.LoadAssetAtPath<Material>($"{WorldShared}/DF_TerrainCliff.mat");
        if (mat) t.materialTemplate = mat; else Debug.LogWarning("[DFMirror] creator: DF_TerrainCliff.mat missing - default terrain material");
        t.heightmapPixelError = 2; t.basemapDistance = 1500; t.drawInstanced = true; t.groupingID = 2; t.allowAutoConnect = false;
        t.drawTreesAndFoliage = false;
        Debug.Log($"[DFMirror] creator terrain {page}: {res}x{res}, heights {meta.min_height:F1}..{meta.max_height:F1}, corner ({meta.corner_x:F0}, {meta.corner_z:F0}), " +
                  $"{layers.Count} layers [{string.Join(", ", layers.Select(l => l.name))}]{(report.Count > 0 ? "; substituted: " + string.Join("; ", report) : "")}");
        return t;
    }
}

/// <summary>Batch: the headless creator check (MirrorCreatorTestDriver). -executeMethod DFMirrorCreatorTest.Run
/// -dfMirrorCreatorTest &lt;outDir&gt; -dfMirrorName Local\&lt;private&gt;. Adds the creator scene to the build list (as
/// DFMirrorWorld.Setup does) and enters play mode in DFMirror_World; the driver exits the editor with 0 = all OK.</summary>
public static class DFMirrorCreatorTest
{
    public static void Run()
    {
        var scenes = EditorBuildSettings.scenes.ToList();
        foreach (var p in DFMirrorDungeons.CreatorScenePaths())
            if (!scenes.Any(s => s.path == p)) scenes.Add(new EditorBuildSettingsScene(p, true));
        EditorBuildSettings.scenes = scenes.ToArray();
        UnityEditor.SceneManagement.EditorSceneManager.OpenScene(DFMirrorWorld.MirrorWorldScene, UnityEditor.SceneManagement.OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        Debug.Log("[DFMirror] CREATORTEST entering play mode");
        EditorApplication.EnterPlaymode();
    }
}
