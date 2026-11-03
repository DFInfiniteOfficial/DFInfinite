// Light shafts ("god rays") and heat shimmer driver (2026-10-30 night, visuals2). The pass itself is MirrorGodRaysFeature.
// God rays: screen-space radial shafts from the ONE sun (MirrorEnvironment.ToSun): sky pixels near the sun, cut by whatever stands
// in front of the sky (tree canopies, roofs, city walls, cliffs), smeared towards the sun.
//   strength = setting x time of day (strongest with a low sun - morning / evening - weaker at noon, none below the horizon)
//            x sun visibility (MirrorEnvironment.SunVisibility: 0 when overcast) x clear weather (Enviro weights: rain / storm /
//              snow / blizzard / fog = none) x region (forests a little more, each capital's own godRays mood)
//            x on-screen fade (the sun must be in or near the view; it fades out over half a screen outside it).
//   Colour: the sun light's own colour, pulled 40 % to white (neutral, the owner's one-light rule: no orange palette).
// Heat: volcanic land (region volcanic / ash mood): shimmer above lava- and fire-coloured pixels, faint elsewhere there.
// DFMirrorVisuals.ini: light_shafts, light_shafts_strength, heat_haze, heat_haze_strength.
using UnityEngine;

[DefaultExecutionOrder(-550)]
public class MirrorGodRays : MonoBehaviour
{
    public static MirrorGodRays Instance { get; private set; }
    public float Strength { get; private set; }
    public float Heat { get; private set; }
    public string State { get; private set; } = "-";
    MirrorEnvironment env;
    float smooth, heatSmooth;
    static readonly int SunId = Shader.PropertyToID("_DFGR_Sun"), ParamsId = Shader.PropertyToID("_DFGR_Params"),
        ColorId = Shader.PropertyToID("_DFGR_Color"), HeatId = Shader.PropertyToID("_DFHeat");

    void Awake()
    {
        Instance = this;
        env = GetComponent<MirrorEnvironment>();
        var refs = MirrorVisualAssets.Get();
        MirrorGodRaysFeature.Mat = refs ? refs.godRaysMaterial : null;
        if (!MirrorGodRaysFeature.Mat) Debug.LogWarning("[DFMirror] god rays: no material (Resources/DFMirrorVisualAssets godRaysMaterial) - off");
        Debug.Log($"[DFMirror] god rays: shafts {MirrorVisualSettings.On("light_shafts")}, heat haze {MirrorVisualSettings.On("heat_haze")}");
    }

    void OnDestroy()
    {
        MirrorGodRaysFeature.RaysOn = MirrorGodRaysFeature.HeatOn = false;
        if (Instance == this) Instance = null;
    }

    void LateUpdate()
    {
        MirrorGodRaysFeature.RaysOn = MirrorGodRaysFeature.HeatOn = false;
        var r = MirrorReader.Instance;
        var cam = Camera.main;
        if (!env || !cam || !MirrorGodRaysFeature.Mat || !(r && r.HasFrame && r.Current.InWorld) || r.ClientSceneActive) { State = "off"; return; }
        var h = r.Current;
        float dt = Mathf.Min(0.25f, Time.unscaledDeltaTime);
        bool covered = env.Underground > 0.5f || h.CameraUnderwater;
        float air = MirrorAirGate.Visible;   // 2026-11-01: the eased underwater gate - shafts / heat haze fade at the surface, not over ~1 s
        var at = MirrorAtmosphere.Instance;
        var reg = at ? at.Region : default;

        // ---- light shafts
        float want = 0; Vector3 vp = Vector3.zero;
        if (MirrorVisualSettings.On("light_shafts") && !covered)
        {
            Vector3 toSun = env.ToSun.normalized;
            float elev = Mathf.Asin(Mathf.Clamp(toSun.y, -1, 1)) * Mathf.Rad2Deg;
            float tod = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(-0.5f, 5f, elev)) * Mathf.Lerp(1f, 0.5f, Mathf.SmoothStep(0, 1, Mathf.InverseLerp(18f, 55f, elev)));
            float clearW = 1;
#if ENVIRO_3
            var me = MirrorEnviro.Instance;
            if (me && me.Running) clearW = Mathf.Clamp01(1 - (me.wRain + me.wStorm + me.wSnow + me.wBlizzard + me.wFog + 0.7f * me.wOvercast) * 1.5f);
#endif
            clearW *= Mathf.Clamp01(1 - 1.5f * Mathf.Max(env.RainI, env.SnowI, env.StormI));
            float vis = Mathf.Clamp01(env.SunVisibility * 1.6f);
            var mood = reg.valid ? reg.mood : RegionMood.Neutral;
            float region = Mathf.Max(0.5f, mood.godRays) * (0.85f + 0.5f * Mathf.Clamp01(reg.forest));
            vp = cam.WorldToViewportPoint(cam.transform.position + toSun * 1000f);
            float screen = 0;
            if (vp.z > 0)
            {
                float ox = Mathf.Max(0, Mathf.Max(-vp.x, vp.x - 1)), oy = Mathf.Max(0, Mathf.Max(-vp.y, vp.y - 1));
                screen = Mathf.Clamp01(1 - Mathf.Sqrt(ox * ox + oy * oy) / 0.55f);
                // looking straight at the sun: the shafts read best a little off-centre; facing away = none
            }
            want = Mathf.Clamp(MirrorVisualSettings.Float("light_shafts_strength", 1f), 0, 3) * tod * clearW * vis * region * screen;
        }
        smooth += (want - smooth) * (1 - Mathf.Exp(-dt / 0.4f));
        if (covered) smooth = Mathf.Min(smooth, air);   // under water: no shafts left to ease out
        Strength = smooth * air;
        if (smooth * air > 0.01f)
        {
            Color sc = env.sun ? env.sun.color : Color.white;
            sc = Color.Lerp(sc, Color.white, 0.4f);
            float k = 1.1f * smooth * air;
            Shader.SetGlobalVector(SunId, new Vector4(vp.x, vp.y, cam.aspect, 1));
            Shader.SetGlobalVector(ParamsId, new Vector4(MirrorVisualSettings.Float("light_shafts_threshold", 0.35f), 1.2f, 0.8f, 0));
            Shader.SetGlobalVector(ColorId, new Vector4(sc.r * k, sc.g * k, sc.b * k, 0));
            MirrorGodRaysFeature.Blur1 = new Vector4(MirrorVisualSettings.Float("light_shafts_length", 0.9f), 0.975f, 0, 0);
            MirrorGodRaysFeature.Blur2 = new Vector4(0.22f, 0.92f, 0, 0);
            MirrorGodRaysFeature.RaysOn = true;
        }

        // ---- heat shimmer (volcanic land; strongest over lava / fire colours)
        float heatWant = 0;
        if (MirrorVisualSettings.On("heat_haze") && !covered)
        {
            float volc = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.15f, 0.55f, Mathf.Max(reg.volcanic * 1.6f, reg.valid ? reg.mood.ash : 0)));
            heatWant = Mathf.Clamp(MirrorVisualSettings.Float("heat_haze_strength", 1f), 0, 3) * volc * Mathf.Clamp01(1 - env.RainI - env.StormI);
        }
        heatSmooth += (heatWant - heatSmooth) * (1 - Mathf.Exp(-dt / 1.5f));
        if (covered) heatSmooth = Mathf.Min(heatSmooth, air);
        Heat = heatSmooth * air;
        if (heatSmooth * air > 0.02f)
        {
            Shader.SetGlobalVector(HeatId, new Vector4(heatSmooth * air, Time.unscaledTime, 1, 0));
            MirrorGodRaysFeature.HeatOn = true;
        }
        State = $"shafts {smooth:F2} sun ({vp.x:F2},{vp.y:F2},{vp.z:F0}) heat {heatSmooth:F2}";
    }
}
