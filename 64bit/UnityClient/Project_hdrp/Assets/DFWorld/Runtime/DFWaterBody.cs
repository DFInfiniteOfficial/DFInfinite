// Marks one Darkfall water body (sea plane, lake, river) in a tile scene. Kept in a static list so the underwater
// switch can test the camera against the loaded bodies only (tiles stream in and out).
using System.Collections.Generic;
using UnityEngine;

[ExecuteAlways]
public class DFWaterBody : MonoBehaviour
{
    public enum Kind { Sea, Lake, River }
    public Kind kind;
    [Tooltip("Bounds of the Darkfall water mesh relative to the tile root (= Darkfall world coords at build time).")]
    public Bounds bounds;

    public static readonly List<DFWaterBody> Loaded = new List<DFWaterBody>();
    void OnEnable() { Loaded.Add(this); }
    void OnDisable() { Loaded.Remove(this); }

    // The streamer moves tile roots (floating origin), so test in the tile root's space.
    public bool ContainsXZ(Vector3 world)
    {
        var p = transform.root.InverseTransformPoint(world);
        return p.x >= bounds.min.x && p.x <= bounds.max.x && p.z >= bounds.min.z && p.z <= bounds.max.z;
    }
}
