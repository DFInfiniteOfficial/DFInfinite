using DFMirror;
using UnityEngine;

/// <summary>In-process fake writer (player with -dfMirrorFake, or added by hand in play mode).</summary>
[DefaultExecutionOrder(-2000)]
public class MirrorFakeWriterBehaviour : MonoBehaviour
{
    public float dayLengthSeconds = 120;  // full 24 h cycle
    public float startHours = 7;
    MirrorFakeWriter writer;
    float t0;

    void OnEnable()
    {
        try { writer = new MirrorFakeWriter(MirrorArgs.Get("-dfMirrorName") ?? MirrorProtocol.MappingName); } catch (System.Exception e) { Debug.LogError("[DFMirror] fake writer: " + e.Message); enabled = false; return; }
        writer.GroundY = (x, z) =>
        {
            // terrain height (the mirror strips colliders and runs no physics, so no raycast)
            var p = MirrorOrigin.ToUnity(x, 0, z);
            float hit = 226f;
            foreach (var t in Terrain.activeTerrains)
            {
                var tp = t.transform.position; var size = t.terrainData.size;
                if (p.x >= tp.x && p.x <= tp.x + size.x && p.z >= tp.z && p.z <= tp.z + size.z) { hit = t.SampleHeight(new Vector3(p.x, 0, p.z)) + tp.y; break; }
            }
            return hit + (MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift.y : (float)MirrorOrigin.Y);
        };
        t0 = Time.time;
        Debug.Log("[DFMirror] fake writer running");
    }
    void OnDisable() { writer?.Dispose(); writer = null; }

    void Update()
    {
        if (writer == null) return;
        float t = Time.time - t0;
        float hours = (startHours + t / dayLengthSeconds * 24) % 24;
        float w = Mathf.Repeat(t / 40f, 1); // 40 s weather cycle: clear, rain, clear, snow
        float rain = w > 0.25f && w < 0.5f ? 1 : 0, snow = w > 0.75f ? 1 : 0;
        writer.WriteFrame(t, hours, rain, snow);
    }
}
