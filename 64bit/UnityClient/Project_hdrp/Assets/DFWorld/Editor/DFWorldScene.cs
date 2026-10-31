// Builds Assets/DFWorld/Scenes/World.unity: one sun / sky / post volume, a fly camera and a DFWorldStreamer
// that streams every built tile scene. Registers all tile scenes in Build Settings (needed for runtime loading).
// Menu: Darkfall > Build World streaming scene.  Batch: -executeMethod DFWorldScene.Build
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFWorldScene
{
    [MenuItem("Darkfall/Build World streaming scene")]
    public static void Build()
    {
        const string scenes = "Assets/DFWorld/Scenes";
        var tiles = Directory.GetFiles(scenes, "*.unity").Select(Path.GetFileNameWithoutExtension)
            .Where(n => n != "World" && !n.StartsWith("Area_") && File.Exists(Path.Combine(DFWorldGen.ExportRoot, n, "meta.json"))).OrderBy(n => n).ToList();
        var scene = EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        var root = new GameObject("DFWorld");
        DFWorldGen.SetupLightingPublic(root.transform);
        DFWorldWater.CreateWater(root.transform, Camera.main); // Crest water at Darkfall sea level + weather API
        var cam = Camera.main;
        var streamer = new GameObject("World Streamer").AddComponent<DFWorldStreamer>();
        streamer.viewer = cam.transform;
        foreach (var t in tiles)
        {
            var meta = JsonUtility.FromJson<DFWorldGen.Meta>(File.ReadAllText(Path.Combine(DFWorldGen.ExportRoot, t, "meta.json")));
            streamer.tiles.Add(new DFWorldStreamer.Tile { scene = t, corner = new Vector3(meta.corner_x, 0, meta.corner_z) });
        }
        // Start at the S18 settlement, viewed from the south-west. The camera starts at the origin of the shifted world.
        var start = new Vector3(2813, 0, -1921);
        var s18 = Path.Combine(DFWorldGen.ExportRoot, "S18", "meta.json");
        float y = File.Exists(s18) ? JsonUtility.FromJson<DFWorldGen.Meta>(File.ReadAllText(s18)).max_height + 40 : 300;
        streamer.worldShift = new Vector3(start.x, 0, start.z);
        cam.transform.position = new Vector3(0, y, 0);
        cam.transform.LookAt(new Vector3(2933 - start.x, y - 60, -1801 - start.z));
        cam.gameObject.AddComponent<DFFlyCamera>();
        var path = $"{scenes}/World.unity";
        EditorSceneManager.SaveScene(scene, path);
        EditorBuildSettings.scenes = new[] { new EditorBuildSettingsScene(path, true) }
            .Concat(tiles.Select(t => new EditorBuildSettingsScene($"{scenes}/{t}.unity", true))).ToArray();
        Debug.Log($"[DFWorld] World scene with {tiles.Count} tiles: {path}");
    }
}
