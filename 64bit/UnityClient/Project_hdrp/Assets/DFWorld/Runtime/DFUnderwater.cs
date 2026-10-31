// Turns Crest's underwater effect on only when the camera is really in Darkfall water: inside a loaded water body's
// area, below the water surface there, and with nothing solid between the camera and the surface. That last test
// keeps caves under the sea (Shoal) and anything under piers / roofs dry.
using UnityEngine;
using WaveHarmonic.Crest;

[ExecuteAlways]
[RequireComponent(typeof(WaterRenderer))]
public class DFUnderwater : MonoBehaviour
{
    WaterRenderer water;
    readonly SampleCollisionHelper probe = new SampleCollisionHelper();
    float surfaceY = float.NaN;
    public bool IsUnderwater { get; private set; }
    [Tooltip("Log the underwater decision every 30 frames (debugging).")] public bool logState;

    void OnEnable() { water = GetComponent<WaterRenderer>(); SetUnderwater(false); }

    void LateUpdate()
    {
        var cam = water.Viewer; if (cam == null) return;
        var pos = cam.transform.position;
        if (probe.Sample(pos, out var h)) surfaceY = h;   // Crest's displaced surface height at the camera (async)

        bool under = false;
        if (!float.IsNaN(surfaceY) && pos.y < surfaceY - 0.05f)
        {
            foreach (var b in DFWaterBody.Loaded)
                if (b.isActiveAndEnabled && b.ContainsXZ(pos)) { under = true; break; }
            // Rock, terrain mesh or a roof between the camera and the surface: not in the water (cave / interior).
            if (under && Physics.Raycast(pos, Vector3.up, surfaceY - pos.y, ~(1 << water.Surface.Layer), QueryTriggerInteraction.Ignore))
                under = false;
        }
        if (under != IsUnderwater) SetUnderwater(under);
        if (logState && Time.frameCount % 30 == 0)
        {
            bool inBody = false; foreach (var b in DFWaterBody.Loaded) if (b.isActiveAndEnabled && b.ContainsXZ(pos)) inBody = true;
            Debug.Log($"[DFWater] underwater={IsUnderwater} cam={pos} surface={surfaceY} bodies={DFWaterBody.Loaded.Count} inBody={inBody} " +
                $"blocked={(!float.IsNaN(surfaceY) && surfaceY > pos.y && Physics.Raycast(pos, Vector3.up, surfaceY - pos.y, ~(1 << water.Surface.Layer), QueryTriggerInteraction.Ignore))}");
        }
    }

    void SetUnderwater(bool on) { IsUnderwater = on; if (water != null) water.Underwater.Enabled = on; }
}
