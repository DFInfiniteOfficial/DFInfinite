// ROUND2 perf (2026-10-26): build-time processing of the scenes that go into the mirror player (also runs for every scene loaded
// in editor play mode, so editor tests see the same scenes). Edits only the scene COPY being built / loaded - never the
// assets under Assets/DFWorld.
//  * tile scenes (Assets/DFWorld/Scenes/<tile>.unity): remove what MirrorWorldStreamer.OnLoaded used to strip at runtime
//    (tile camera, directional sun, post volume, reflection probe, audio listener, every Collider incl. the TerrainCollider) and
//    add a MirrorTileInfo with the tile's terrains. Saves the per-tile hierarchy scans + collider creation / cooking /
//    destruction on the main thread at activation, and the TerrainCollider "MeshCollider is not supported on terrain" warnings.
//  * DFMirror_World.unity: add a MirrorTreeFix referencing every Assets/DFWorld/Shared/Veg prefab whose LODGroup has a
//    missing / non-mesh renderer (repaired in memory at runtime, so terrain can GPU-instance those trees).
using System.Collections.Generic;
using System.IO;
using UnityEditor;
using UnityEditor.Build;
using UnityEditor.Build.Reporting;
using UnityEngine;
using UnityEngine.SceneManagement;

public class DFMirrorSceneProcessor : IProcessSceneWithReport
{
    public int callbackOrder => 0;
    const string TileDir = "Assets/DFWorld/Scenes/";
    const string VegDir = "Assets/DFWorld/Shared/Veg";

    public void OnProcessScene(Scene scene, BuildReport report)
    {
        var path = scene.path.Replace('\\', '/');
        if (path == DFMirrorWorld.MirrorWorldScene) { AddTreeFix(scene); return; }
        if (!path.StartsWith(TileDir) || Path.GetFileNameWithoutExtension(path) == "World") return;
        StripTile(scene);
    }

    static void StripTile(Scene scene)
    {
        int cols = 0, objs = 0;
        var terrains = new List<Terrain>();
        GameObject first = null;
        foreach (var root in scene.GetRootGameObjects())
        {
            if (root.GetComponent<MirrorTileInfo>()) return;   // already processed
            if (!first) first = root;
            foreach (var c in root.GetComponentsInChildren<Camera>(true)) if (c) { Object.DestroyImmediate(c.gameObject); objs++; }
            foreach (var l in root.GetComponentsInChildren<Light>(true)) if (l && l.type == LightType.Directional) { Object.DestroyImmediate(l.gameObject); objs++; }
            foreach (var v in root.GetComponentsInChildren<UnityEngine.Rendering.Volume>(true)) if (v) { Object.DestroyImmediate(v.gameObject); objs++; }
            foreach (var p in root.GetComponentsInChildren<ReflectionProbe>(true)) if (p) { Object.DestroyImmediate(p.gameObject); objs++; }
            foreach (var a in root.GetComponentsInChildren<AudioListener>(true)) if (a) { Object.DestroyImmediate(a); objs++; }
            foreach (var c in root.GetComponentsInChildren<Collider>(true)) if (c) { Object.DestroyImmediate(c); cols++; }
            terrains.AddRange(root.GetComponentsInChildren<Terrain>(true));
        }
        var go = new GameObject("DFMirror tile info");
        SceneManager.MoveGameObjectToScene(go, scene);
        var info = go.AddComponent<MirrorTileInfo>();
        info.terrains = terrains.ToArray(); info.strippedColliders = cols; info.strippedObjects = objs;
    }

    static GameObject[] brokenTrees;
    static void AddTreeFix(Scene scene)
    {
        foreach (var root in scene.GetRootGameObjects()) if (root.GetComponent<MirrorTreeFix>()) return;
        if (brokenTrees == null)
        {
            var list = new List<GameObject>();
            if (Directory.Exists(VegDir))
                foreach (var file in Directory.GetFiles(VegDir, "*.prefab"))
                {
                    // cheap text test first (1700+ prefabs), then the real check on the loaded prefab
                    var text = File.ReadAllText(file);
                    if (!text.Contains("LODGroup:") || !text.Contains("renderer: {fileID: 0}")) continue;
                    var go = AssetDatabase.LoadAssetAtPath<GameObject>(file.Replace('\\', '/'));
                    var g = go ? go.GetComponent<LODGroup>() : null;
                    if (!g) continue;
                    bool bad = false;
                    foreach (var lod in g.GetLODs()) foreach (var r in lod.renderers) if (!(r is MeshRenderer) && !(r is BillboardRenderer)) bad = true;
                    if (bad) list.Add(go);
                }
            brokenTrees = list.ToArray();
            Debug.Log($"[DFMirror] scene processor: {brokenTrees.Length} tree prefabs with a missing LOD renderer will be repaired at runtime");
        }
        if (brokenTrees.Length == 0) return;
        var fix = new GameObject("DFMirror tree fix");
        SceneManager.MoveGameObjectToScene(fix, scene);
        fix.AddComponent<MirrorTreeFix>().prefabs = brokenTrees;
    }
}
