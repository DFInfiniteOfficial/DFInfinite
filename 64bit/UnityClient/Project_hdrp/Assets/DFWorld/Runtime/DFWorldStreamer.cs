// Streams the generated Darkfall tile scenes around a viewer and keeps the active area near the origin.
// Tile scenes stay in Darkfall coordinates on disk (exact data); at runtime everything loaded is shifted by
// -worldShift, so the camera never works at 20+ km from 0 (floating origin).
using System;
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.SceneManagement;

public class DFWorldStreamer : MonoBehaviour
{
    [Serializable] public class Tile { public string scene; public Vector3 corner; }

    public Transform viewer;
    public List<Tile> tiles = new List<Tile>();
    [Tooltip("Load tiles whose square is within this distance of the viewer (m).")] public float loadRadius = 1600;
    [Tooltip("Unload tiles beyond this distance (m).")] public float unloadRadius = 2600;
    [Tooltip("Re-centre the world when the viewer is this far from the origin (m).")] public float recentreDistance = 2048;
    [Tooltip("Darkfall world position subtracted from everything loaded.")] public Vector3 worldShift;

    readonly Dictionary<string, Scene> loaded = new Dictionary<string, Scene>();
    readonly HashSet<string> pending = new HashSet<string>();

    /// <summary>Viewer position in Darkfall world coordinates.</summary>
    public Vector3 DarkfallPosition => viewer ? viewer.position + worldShift : worldShift;

    void Start()
    {
        if (!viewer && Camera.main) viewer = Camera.main.transform;
        SceneManager.sceneLoaded += OnLoaded;
    }

    void OnDestroy() { SceneManager.sceneLoaded -= OnLoaded; }

    static float Distance(Vector3 p, Tile t)
    {
        float dx = Mathf.Max(t.corner.x - p.x, 0, p.x - (t.corner.x + 1024));
        float dz = Mathf.Max(t.corner.z - p.z, 0, p.z - (t.corner.z + 1024));
        return Mathf.Sqrt(dx * dx + dz * dz);
    }

    void Update()
    {
        if (!viewer) return;
        var p = DarkfallPosition;
        foreach (var t in tiles)
        {
            float d = Distance(p, t);
            if (d < loadRadius && !loaded.ContainsKey(t.scene) && !pending.Contains(t.scene))
            {
                pending.Add(t.scene);
                SceneManager.LoadSceneAsync(t.scene, LoadSceneMode.Additive);
            }
            else if (d > unloadRadius && loaded.TryGetValue(t.scene, out var s))
            {
                loaded.Remove(t.scene);
                SceneManager.UnloadSceneAsync(s);
            }
        }
        var flat = new Vector3(viewer.position.x, 0, viewer.position.z);
        if (flat.magnitude > recentreDistance) Recentre(new Vector3(Mathf.Round(flat.x / 1024) * 1024, 0, Mathf.Round(flat.z / 1024) * 1024));
    }

    void OnLoaded(Scene s, LoadSceneMode mode)
    {
        if (!pending.Remove(s.name)) return;
        loaded[s.name] = s;
        Debug.Log($"[DFWorld] streamed in {s.name} ({loaded.Count} tiles loaded)");
        foreach (var root in s.GetRootGameObjects())
        {
            // Each tile scene carries its own sun / camera / post volume for standalone viewing; the world scene has one.
            foreach (var c in root.GetComponentsInChildren<Camera>(true)) Destroy(c.gameObject);
            foreach (var l in root.GetComponentsInChildren<Light>(true)) if (l.type == LightType.Directional) Destroy(l.gameObject);
            foreach (var v in root.GetComponentsInChildren<UnityEngine.Rendering.Volume>(true)) Destroy(v.gameObject);
            foreach (var r in root.GetComponentsInChildren<ReflectionProbe>(true)) Destroy(r.gameObject);
            foreach (var t in root.GetComponentsInChildren<Terrain>(true)) { t.groupingID = 1; t.allowAutoConnect = true; }
            root.transform.position -= worldShift;
        }
    }

    void Recentre(Vector3 shift)
    {
        worldShift += shift;
        viewer.position -= shift;
        foreach (var s in loaded.Values)
            foreach (var root in s.GetRootGameObjects()) root.transform.position -= shift;
    }
}
