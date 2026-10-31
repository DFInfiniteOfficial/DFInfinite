// Runtime water control for the Darkfall world (Crest 5): one component on the Crest water object.
// Weather scripts call SetWeather(strength, windDirection) / SetSwell(strength, direction) or set the fields;
// changes apply on the next frame.
//   waveStrength 0 = glassy calm, 0.35 = normal day, 1 = storm (open sea). Inland water stays much calmer.
//   windDirection = degrees, 0 = waves travel towards +Z (north), 90 = towards +X.
//   swellStrength 0 = no swell, 1 = big ocean rollers; swellDirection = where the swell travels (same convention).
//   Swell = long smooth waves from distant storms; it ignores the local wind and only affects the sea.
// The water's mean height is Darkfall's: sea at SeaLevel, lakes/rivers from Darkfall's water meshes (Crest level
// inputs); waves move the surface around that height.
using UnityEngine;
using WaveHarmonic.Crest;

[ExecuteAlways]
public class DFWaterWeather : MonoBehaviour
{
    public const float SeaLevel = 214.8376f; // Darkfall's sea (terrain_*_waterplain_coast surface height)

    public static DFWaterWeather Instance { get; private set; }

    [Range(0, 1)] public float waveStrength = 0.35f;
    [Range(0, 360)] public float windDirection = 225;
    [Tooltip("How much of the weather reaches lakes and rivers (0 = always glassy, 1 = same as the sea).")]
    [Range(0, 1)] public float inlandFactor = 0.25f;

    [Range(0, 1)] public float swellStrength = 0.5f;
    [Range(0, 360)] public float swellDirection = 200;

    [Header("Crest (set by the world generator)")]
    public WaterRenderer water;
    public ShapeFFT oceanWaves;   // Sea Level Only: open-sea wind waves
    public ShapeFFT inlandWaves;  // small ripples everywhere (lakes, rivers, and chop on the sea)
    public ShapeFFT swellWaves;   // Sea Level Only: distant-storm swell, own direction

    float appliedStrength = -1, appliedDirection = -1, appliedInland = -1, appliedSwell = -1, appliedSwellDirection = -1;

    public void SetWeather(float strength, float directionDegrees)
    {
        waveStrength = Mathf.Clamp01(strength); windDirection = Mathf.Repeat(directionDegrees, 360);
    }

    public void SetSwell(float strength, float directionDegrees)
    {
        swellStrength = Mathf.Clamp01(strength); swellDirection = Mathf.Repeat(directionDegrees, 360);
    }

    // Open-sea wind (km/h) for a given strength: ~5 calm, ~25 normal, ~75 storm.
    public static float SeaWind(float strength) => Mathf.Lerp(5f, 75f, strength * strength * 0.6f + strength * 0.4f);

    void OnEnable() { Instance = this; appliedStrength = -1; appliedSwell = -1; }
    void OnDisable() { if (Instance == this) Instance = null; }

    void Update()
    {
        if (water == null) return;
        if (swellWaves != null && (!Mathf.Approximately(swellStrength, appliedSwell) || !Mathf.Approximately(swellDirection, appliedSwellDirection)))
        {
            appliedSwell = swellStrength; appliedSwellDirection = swellDirection;
            swellWaves.Weight = swellStrength;
            swellWaves.OverrideGlobalWindDirection = true;
            swellWaves.WaveDirectionHeadingAngle = swellDirection;
        }
        if (Mathf.Approximately(waveStrength, appliedStrength) && Mathf.Approximately(windDirection, appliedDirection) && Mathf.Approximately(inlandFactor, appliedInland)) return;
        appliedStrength = waveStrength; appliedDirection = windDirection; appliedInland = inlandFactor;

        water.WindSpeed = SeaWind(waveStrength);
        water.WindDirection = windDirection;
        if (inlandWaves != null)
        {
            inlandWaves.OverrideGlobalWindSpeed = true;
            inlandWaves.WindSpeed = Mathf.Lerp(2f, 22f, waveStrength * inlandFactor * 2f);
        }
        var foam = water.FoamLod.Settings;
        if (foam != null) foam.WaveFoamStrength = Mathf.Lerp(0.3f, 1.6f, waveStrength);
    }
}
