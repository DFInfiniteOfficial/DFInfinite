// Enviro 3 bridge (2026-10-30 visuals pass). The Darkfall client stays the source of truth; Enviro only renders.
//  - Sun: the light direction MirrorEnvironment already chose (client planets table / header sun) is turned into Enviro's custom
//    calendar sun (time module simulate = false, customSunOffset / customSunRotation solved every frame so Enviro's sun object
//    points exactly where our light does). Enviro's own moon is off; MirrorSky's three moons are drawn over Enviro's sky by a moon
//    dome (layer 25, the "DFMirror Moons" Render Objects feature after the skybox, before Enviro's clouds and fog).
//  - Light / ambient / reflections stay with MirrorEnvironment + MirrorEnvProbe (Enviro's Lighting, Reflections, Audio, Aurora
//    modules are removed from the instance before it starts): one light source, neutral colours.
//  - Weather: the client's smoothed rain / snow / storm / cloud cover / fog distance (after MirrorEnvironment: dungeon,
//    regional snow) are mapped to WEIGHTS of Enviro weather types (clear, cloudy, overcast, foggy, rain, storm, snow, blizzard);
//    one live weather type = the weighted blend of every field is rebuilt 5x per second and is Enviro's target, so any mix
//    blends smoothly (Enviro then eases its modules towards it).
//  - Region: MirrorRegions at the camera: Niflheim -> blizzard weight; snow ground -> rain falls as snow; region haze colour and
//    density into the fog; the capitals' moods (MirrorAtmosphere does the grade and particles).
//  - No precipitation underground (dungeon pages) or under the terrain surface (caves): Enviro's effect emission goes to 0.
//  - Floating origin: Enviro's world anchor = the Darkfall origin in Unity space (-worldShift), so clouds and height fog stay put
//    when the world recentres.
//  - Fallback: no prefab / Enviro missing / enviro = 0 in DFMirrorVisuals.ini -> this component does nothing and the old sky runs.
#if ENVIRO_3
using System;
using System.Collections.Generic;
using System.Reflection;
using DFMirror;
using Enviro;
using UnityEngine;
using UnityEngine.Rendering.Universal;

[DefaultExecutionOrder(-700)]   // after MirrorEnvironment (-800) has applied the frame, before EnviroManager (0)
public class MirrorEnviro : MonoBehaviour
{
    public static MirrorEnviro Instance { get; private set; }
    public bool Running { get; private set; }
    public EnviroManager Manager { get; private set; }

    // weights of the weather types this frame (for logs / tests)
    public float wClearSky, wClear, wCloudy, wOvercast, wFog, wRain, wStorm, wSnow, wBlizzard;
    public RegionSample Region { get; private set; }
    public float Wind { get; private set; }          // 0..1
    public Vector3 WindDir { get; private set; } = new Vector3(0.92f, 0, 0.39f);
    public bool Covered { get; private set; }
    /// <summary>Tests: the visible moon nearest the zenith (direction) and a one-line state of the moon layer.</summary>
    public Vector3 HighestMoon { get; private set; }
    public string MoonState { get; private set; } = "-";

    MirrorEnvironment env;
    GameObject anchor, moonDome; Material moonMat;
    EnviroWeatherType tClearSky, tClear, tCloudy, tOvercast, tFog, tRain, tStorm, tSnow, tBlizzard, live;
    float nextBlend; bool configured;
    float blizzSmooth, coldSmooth, clearSkySmooth;
    double lastSampleX = double.NaN, lastSampleZ;
    // MirrorEnvironment's Unity fog of this frame (Enviro's fog module overwrites RenderSettings in its Update; restored in LateUpdate)
    bool fogOn; FogMode fogMode; float fogStart, fogEnd, fogDensity; Color fogColor; bool fogSaved;
    float flashBoost = 1;
    readonly Dictionary<ParticleSystem, Vector3> baseLocal = new Dictionary<ParticleSystem, Vector3>();
    readonly Dictionary<ParticleSystem, Vector2> baseStretch = new Dictionary<ParticleSystem, Vector2>();

    void Awake()
    {
        Instance = this;
        env = GetComponent<MirrorEnvironment>();
        var refs = MirrorVisualAssets.Get();
        if (!refs || !refs.enviroPrefab) { Debug.LogWarning("[DFMirror] enviro: no Enviro prefab in Resources/DFMirrorVisualAssets - classic sky stays"); enabled = false; return; }
        try { Spawn(refs); }
        catch (Exception e) { Debug.LogError("[DFMirror] enviro: start failed, classic sky stays: " + e); Cleanup(); enabled = false; }
    }

    void Spawn(MirrorVisualAssets refs)
    {
        // instantiate under an inactive holder so the instance can be trimmed before its OnEnable starts the modules
        var holder = new GameObject("Enviro holder"); holder.SetActive(false);
        var go = Instantiate(refs.enviroPrefab, holder.transform);
        go.name = "Enviro 3 (mirror)";
        var m = go.GetComponent<EnviroManager>();
        if (!m) throw new Exception("prefab has no EnviroManager");
        // play mode does not run Enviro's LoadConfiguration (edit mode only): take the modules from the configuration here
        var cfg = m.configuration;
        if (cfg)
        {
            m.Time = cfg.timeModule; m.Sky = cfg.Sky; m.Lighting = cfg.lightingModule; m.Reflections = cfg.reflectionsModule;
            m.VolumetricClouds = cfg.volumetricCloudModule; m.FlatClouds = cfg.flatCloudModule; m.Fog = cfg.fogModule; m.Weather = cfg.Weather;
            m.Aurora = cfg.Aurora; m.Environment = cfg.Environment; m.Audio = cfg.Audio; m.Effects = cfg.Effects; m.Lightning = cfg.Lightning; m.Quality = cfg.Quality;
        }
        else Debug.LogWarning("[DFMirror] enviro: the prefab has no configuration");
        // light / ambient / reflections stay ours; no Enviro audio (the game client plays its own), no aurora
        m.Lighting = null; m.Reflections = null; m.Audio = null; m.Aurora = null;
        if (!MirrorVisualSettings.On("volumetric_clouds")) m.VolumetricClouds = null;
        if (!MirrorVisualSettings.On("flat_clouds")) m.FlatClouds = null;
        if (!MirrorVisualSettings.On("height_fog")) m.Fog = null;
        if (!MirrorVisualSettings.On("enviro_rain_snow")) m.Effects = null;
        m.Lightning = null;   // lightning: the mirror's deterministic strikes (MirrorSky), seen by every player alike
        var sunLight = env && env.sun ? env.sun : RenderSettings.sun;
        m.Objects.directionalLight = sunLight;
        anchor = new GameObject("Enviro World Anchor (Darkfall origin)");
        m.Objects.worldAnchor = anchor;
        var cam = Camera.main;
        if (cam) m.Camera = cam;
        m.dontDestroyOnLoad = false;
        go.transform.SetParent(null, false);
        Destroy(holder);
        Manager = m;
        MirrorEnvironment.ExternalSky = true;
        MirrorEnvironment.ExternalPrecip = m.Effects != null;
        if (cam)
        {
            var d = cam.GetUniversalAdditionalCameraData();
            d.requiresDepthOption = CameraOverrideOption.On;   // clouds / fog need the depth texture
        }
        if (MirrorVisualSettings.On("moons") && refs.moonsMaterial) MakeMoonDome(refs.moonsMaterial);
        Running = true;
        Debug.Log($"[DFMirror] enviro: {m.version} running (clouds {(m.VolumetricClouds != null)}, flat {(m.FlatClouds != null)}, fog {(m.Fog != null)}, rain/snow {(m.Effects != null)}, moons {(moonDome != null)}), settings {MirrorVisualSettings.LoadedFrom}");
    }

    void MakeMoonDome(Material template)
    {
        moonMat = new Material(template) { name = "DFMirror moons (live)" };
        moonDome = GameObject.CreatePrimitive(PrimitiveType.Sphere);
        moonDome.name = "Mirror Moon Dome";
        var col = moonDome.GetComponent<Collider>(); if (col) Destroy(col);
        moonDome.layer = MirrorVisualAssets.MoonLayer;
        var mr = moonDome.GetComponent<MeshRenderer>();
        mr.sharedMaterial = moonMat; mr.shadowCastingMode = UnityEngine.Rendering.ShadowCastingMode.Off; mr.receiveShadows = false;
        mr.lightProbeUsage = UnityEngine.Rendering.LightProbeUsage.Off; mr.reflectionProbeUsage = UnityEngine.Rendering.ReflectionProbeUsage.Off;
    }

    void OnDestroy()
    {
        Cleanup();
        if (Instance == this) Instance = null;
    }

    void Cleanup()
    {
        MirrorEnvironment.ExternalSky = false; MirrorEnvironment.ExternalPrecip = false;
        MirrorEnvironment.RegionSnow = 0; MirrorEnvironment.RegionStorm = 0; MirrorEnvironment.ColdRegion = 0; MirrorEnvironment.FogDistanceMul = 1;
        if (Manager) Destroy(Manager.gameObject);
        if (anchor) Destroy(anchor);
        if (moonDome) Destroy(moonDome);
    }

    // ------------------------------------------------------------------ configuration (once, after Enviro's Start)
    void Configure()
    {
        var m = Manager;
        if (m.Time != null)
        {
            m.Time.Settings.simulate = false;
            m.Time.Settings.calenderType = EnviroTime.CalenderType.Custom;
        }
        if (m.Sky != null) { m.Sky.Settings.moonMode = EnviroSky.MoonMode.Off; }
        if (m.Weather != null)
        {
            m.Weather.globalAutoWeatherChange = false;
            var list = m.Weather.Settings.weatherTypes;
            EnviroWeatherType Find(string n) { foreach (var t in list) if (t && t.name.StartsWith(n, StringComparison.OrdinalIgnoreCase)) return t; return null; }
            var clear = Find("Clear"); var c2 = Find("Cloudy 2") ?? Find("Cloudy"); var c4 = Find("Cloudy 4") ?? c2; var fog = Find("Foggy") ?? c4;
            var rain = Find("Rain") ?? c4; var storm = Find("Storm") ?? rain; var snow = Find("Snow") ?? c4;
            tClear = Copy(Find("Cloudy 1") ?? clear ?? c2, "DF Clear (fair-weather clouds)"); tClearSky = Copy(clear ?? Find("Cloudy 1") ?? c2, "DF Clear sky"); tCloudy = Copy(c2, "DF Cloudy"); tOvercast = Copy(c4, "DF Overcast"); tFog = Copy(fog, "DF Fog");
            tRain = Copy(rain, "DF Rain"); tStorm = Copy(storm, "DF Storm"); tSnow = Copy(snow, "DF Snow"); tBlizzard = Copy(snow, "DF Blizzard");
            TuneTypes();
            live = Copy(tClear, "DF Live");
            m.Weather.ChangeWeatherInstant(live);
 string Fx(EnviroWeatherType t) => t.effectsOverride == null ? "-" : string.Join("/", t.effectsOverride.effectsOverride.ConvertAll(e => e.name + "=" + e.emission.ToString("F0")));
            Debug.Log($"[DFMirror] enviro: effects storm {Fx(tStorm)}, blizzard {Fx(tBlizzard)}, rain {Fx(tRain)}; fog density clear {tClear.fogOverride.fogDensity:F4} storm {tStorm.fogOverride.fogDensity:F4} blizzard {tBlizzard.fogOverride.fogDensity:F4}");
            Debug.Log("[DFMirror] enviro: weather types " + string.Join(", ", list.ConvertAll(t => t ? t.name : "null")));
        }
        if (m.Quality != null)
        {
            string want = MirrorVisualSettings.Str("enviro_quality", "high");
            foreach (var q in m.Quality.Settings.Qualities)
                if (q && q.name.Equals(want, StringComparison.OrdinalIgnoreCase)) { m.Quality.Settings.defaultQuality = q; break; }
            Debug.Log("[DFMirror] enviro: quality " + (m.Quality.Settings.defaultQuality ? m.Quality.Settings.defaultQuality.name : "?"));
        }
        if (m.VolumetricClouds != null) m.VolumetricClouds.settingsGlobal.cloudShadows = MirrorVisualSettings.On("cloud_shadows");
        if (m.Fog != null)
        {
            m.Fog.Settings.volumetrics = MirrorVisualSettings.On("god_rays");
            m.Fog.Settings.unityFog = false;
            // Darkfall's ground is ~200-700 m above y 0 (sea 214.8): the height fog starts just under sea level, so valleys and coasts
            // fill first and the high capitals (Ymir's Tear, Niflheim plateaus) stay clearer
            m.Fog.Settings.globalFogHeight = MirrorRegions.SeaLevel - 15f;
        }
        configured = true;
    }

    static EnviroWeatherType Copy(EnviroWeatherType src, string name)
    {
        var t = src ? Instantiate(src) : ScriptableObject.CreateInstance<EnviroWeatherType>();
        t.name = name;
        return t;
    }

    static void ScaleEffect(EnviroWeatherType t, string contains, float k)
    {
        if (t.effectsOverride == null) return;
        foreach (var e in t.effectsOverride.effectsOverride) if (e.name != null && e.name.IndexOf(contains, StringComparison.OrdinalIgnoreCase) >= 0) e.emission *= k;
    }

    /// <summary>Darkfall-specific tuning of the stock types (owner targets: blizzard near whiteout, heavy wind-driven rain storms,
    /// realistic clouds and fog, no orange cast).</summary>
    void TuneTypes()
    {
        // heavier rain storm: more rain, strong wind, darker, denser low mist
        ScaleEffect(tStorm, "rain", 4.5f); ScaleEffect(tRain, "rain", 1.8f);   // visuals2: heavier storm rain (was 3.0)
        tStorm.environmentOverride.windSpeed = Mathf.Max(tStorm.environmentOverride.windSpeed, 0.85f);
        tStorm.environmentOverride.windTurbulence = Mathf.Max(tStorm.environmentOverride.windTurbulence, 0.7f);
        tStorm.environmentOverride.wetnessTarget = 1;
        // visuals2: 1.25 (was 1.8): moody, but the near and mid buildings stay readable
        tStorm.fogOverride.fogDensity *= 1.25f; tStorm.fogOverride.fogDensity2 *= 1.25f;
        tStorm.lightingOverride.directLightIntensityModifier = Mathf.Min(tStorm.lightingOverride.directLightIntensityModifier, 0.35f);
        tStorm.skyOverride.skyColorTint = Color.Lerp(tStorm.skyOverride.skyColorTint, new Color(0.55f, 0.58f, 0.62f), 0.5f);
        tRain.environmentOverride.windSpeed = Mathf.Max(tRain.environmentOverride.windSpeed, 0.45f);
        tRain.environmentOverride.wetnessTarget = 1;
        // blizzard: the snow type, far more snow, gale, near-whiteout fog (not quite), dim flat light
        ScaleEffect(tBlizzard, "snow", 6.0f);
        var bo = tBlizzard.environmentOverride; bo.windSpeed = 1f; bo.windTurbulence = 0.9f; bo.snowTarget = 1; bo.temperatureWeatherMod = -15;
        var bf = tBlizzard.fogOverride;
        bf.fogDensity = Mathf.Max(bf.fogDensity * 3f, 0.055f); bf.fogDensity2 = Mathf.Max(bf.fogDensity2 * 3f, 0.035f);
        bf.fogHeightFalloff = Mathf.Min(bf.fogHeightFalloff, 0.004f); bf.fogHeightFalloff2 = Mathf.Min(bf.fogHeightFalloff2, 0.002f);
        bf.fogColorMod = new Color(0.74f, 0.78f, 0.84f); bf.scattering = Mathf.Max(bf.scattering, 0.03f);
        tBlizzard.cloudsOverride.coverage = Mathf.Max(tBlizzard.cloudsOverride.coverage, tStorm.cloudsOverride.coverage);
        tBlizzard.cloudsOverride.density = Mathf.Max(tBlizzard.cloudsOverride.density, tStorm.cloudsOverride.density);
        tBlizzard.lightingOverride.directLightIntensityModifier = 0.25f;
        tBlizzard.skyOverride.skyColorTint = new Color(0.82f, 0.86f, 0.92f);
        // fair weather: light aerial haze only (the stock clear / cloudy fog washed the mid-distance out at Darkfall's 200-700 m heights)
        // visuals2: 0.38 (was 0.5) and less in-scattering: the clear distance read milky / washed out (Sanguine)
        foreach (var t in new[] { tClearSky, tClear, tCloudy })
        { t.fogOverride.fogDensity *= 0.38f; t.fogOverride.fogDensity2 *= 0.38f; t.fogOverride.scattering *= 0.6f; }
        tOvercast.fogOverride.fogDensity *= 0.75f; tOvercast.fogOverride.fogDensity2 *= 0.75f;
        tSnow.environmentOverride.windSpeed = Mathf.Max(tSnow.environmentOverride.windSpeed, 0.3f);
        foreach (var t in new[] { tClearSky, tClear, tCloudy, tOvercast, tFog, tRain, tStorm, tSnow, tBlizzard })
        {
            t.lightningOverride.lightningStorm = false;
            float gr = MirrorVisualSettings.Float("god_rays_strength", 1.2f);
            t.fogOverride.scattering *= gr;
        }
    }

    // ------------------------------------------------------------------ generic weighted blend of weather types
    struct FieldPath { public FieldInfo outer, inner; }
    static List<FieldPath> blendFields;
    static void BuildFields()
    {
        blendFields = new List<FieldPath>();
        foreach (var of in typeof(EnviroWeatherType).GetFields(BindingFlags.Public | BindingFlags.Instance))
        {
            var ot = of.FieldType;
            if (!ot.IsClass || ot == typeof(string) || ot.Namespace == "System.Collections.Generic") continue;
            if (ot == typeof(EnviroWeatherTypeEffectsOverride) || ot == typeof(EnviroWeatherTypeAudioOverride)) continue;
            foreach (var inf in ot.GetFields(BindingFlags.Public | BindingFlags.Instance))
            {
                var t = inf.FieldType;
                if (t == typeof(float) || t == typeof(Color) || t == typeof(int) || t == typeof(bool)) blendFields.Add(new FieldPath { outer = of, inner = inf });
            }
        }
    }

    static readonly List<(EnviroWeatherType t, float w)> mix = new List<(EnviroWeatherType, float)>();
    static readonly Dictionary<string, float> effectSum = new Dictionary<string, float>();

    void Blend(EnviroWeatherType dst)
    {
        if (blendFields == null) BuildFields();
        float total = 0; foreach (var e in mix) total += e.w;
        if (total <= 1e-5f) return;
        (EnviroWeatherType t, float w) top = mix[0]; foreach (var e in mix) if (e.w > top.w) top = e;
        foreach (var f in blendFields)
        {
            var dOuter = f.outer.GetValue(dst); if (dOuter == null) continue;
            var ft = f.inner.FieldType;
            if (ft == typeof(float))
            {
                float v = 0; foreach (var e in mix) { var o = f.outer.GetValue(e.t); if (o != null) v += (float)f.inner.GetValue(o) * e.w; }
                f.inner.SetValue(dOuter, v / total);
            }
            else if (ft == typeof(Color))
            {
                Color v = Color.clear; foreach (var e in mix) { var o = f.outer.GetValue(e.t); if (o != null) v += (Color)f.inner.GetValue(o) * e.w; }
                f.inner.SetValue(dOuter, v / total);
            }
            else if (ft == typeof(int))
            {
                float v = 0; foreach (var e in mix) { var o = f.outer.GetValue(e.t); if (o != null) v += (int)f.inner.GetValue(o) * e.w; }
                f.inner.SetValue(dOuter, Mathf.RoundToInt(v / total));
            }
            else
            {
                var o = f.outer.GetValue(top.t); if (o != null) f.inner.SetValue(dOuter, f.inner.GetValue(o));
            }
        }
        // effects: emission per effect name, weighted (missing in a type = 0)
        effectSum.Clear();
        foreach (var e in mix)
            if (e.t.effectsOverride != null)
                foreach (var eo in e.t.effectsOverride.effectsOverride)
                    if (eo.name != null) effectSum[eo.name] = (effectSum.TryGetValue(eo.name, out var s) ? s : 0) + eo.emission * e.w / total;
        if (dst.effectsOverride == null) dst.effectsOverride = new EnviroWeatherTypeEffectsOverride();
        var lst = dst.effectsOverride.effectsOverride; lst.Clear();
        foreach (var kv in effectSum) lst.Add(new EnviroEffectsOverrideType { name = kv.Key, emission = kv.Value });
    }

    // ------------------------------------------------------------------ per frame
    void Update()
    {
        if (!Running || !Manager) return;
        if (!configured) Configure();
        var r = MirrorReader.Instance;
        if (!(r && r.HasFrame && r.Current.InWorld) || !env) return;
        var h = r.Current;
        var cam = Camera.main;
        fogOn = RenderSettings.fog; fogMode = RenderSettings.fogMode; fogStart = RenderSettings.fogStartDistance; fogEnd = RenderSettings.fogEndDistance;
        fogDensity = RenderSettings.fogDensity; fogColor = RenderSettings.fogColor; fogSaved = true;
        if (flashBoost != 1 && Manager.VolumetricClouds != null) { Manager.VolumetricClouds.settingsVolume.exposure /= flashBoost; flashBoost = 1; }

        // floating origin: the Darkfall origin in Unity space
        if (anchor) anchor.transform.position = MirrorOrigin.ToUnity(0, 0, 0);
        if (cam && Manager.Camera != cam) Manager.ChangeCamera(cam);

        // region (re-sampled when the camera moved > 8 m)
        if (double.IsNaN(lastSampleX) || Math.Abs(h.camX - lastSampleX) + Math.Abs(h.camZ - lastSampleZ) > 8)
        { Region = MirrorRegions.Sample(h.camX, h.camZ); lastSampleX = h.camX; lastSampleZ = h.camZ; }
        var reg = Region;
        float dt = Application.isPlaying ? Time.unscaledDeltaTime : 1;
        bool regionOn = MirrorVisualSettings.On("region_weather");
        float blizzWant = regionOn ? reg.niflheim * Mathf.Clamp01(MirrorVisualSettings.Float("niflheim_blizzard", 1f)) : 0;
        float coldWant = regionOn && MirrorVisualSettings.On("cold_rain_to_snow") ? Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.35f, 0.75f, reg.snow)) : 0;
        float k = 1 - Mathf.Exp(-dt / 3f);
        blizzSmooth += (blizzWant - blizzSmooth) * k; coldSmooth += (coldWant - coldSmooth) * k;
        // feed MirrorEnvironment next frame: Niflheim is a blizzard (snow + storm floors), cold ground turns rain to snow, whiteout fog
        MirrorEnvironment.RegionSnow = blizzSmooth;
        MirrorEnvironment.RegionStorm = blizzSmooth * 0.9f;
        MirrorEnvironment.ColdRegion = Mathf.Max(coldSmooth, blizzSmooth);
        // owner's rule (2026-10-30): Niflheim has ONE weather, a blizzard day and night through every server weather stage; it is
        // never a thunder storm there - no lightning on the island (strikes fade out with the blizzard share at the border)
        NoLightningInBlizzard(env.Sky, blizzSmooth);

        // covered: under the terrain surface (caves) or in a dungeon page -> no rain / snow
        Covered = env.Underground > 0.5f || UnderTerrain(cam);

        // weights
        float storm = env.StormI, rain = env.RainI, snow = env.SnowI, cloud = env.CloudI, cold = MirrorEnvironment.ColdRegion;
        wBlizzard = Mathf.Clamp01(Mathf.Max(blizzSmooth, storm * cold));
        float rem = 1 - wBlizzard;
        wStorm = Mathf.Min(rem, storm * (1 - cold)); rem -= wStorm;
        wRain = Mathf.Min(rem, rain); rem -= wRain;
        wSnow = Mathf.Min(rem, snow); rem -= wSnow;
        float fogginess = h.fogEnd > h.fogStart && h.fogEnd > 1 ? Mathf.InverseLerp(1500f, 350f, h.fogEnd) : 0;
        wFog = Mathf.Min(rem, fogginess); rem -= wFog;
        wOvercast = Mathf.Min(rem, Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.55f, 0.95f, cloud))); rem -= wOvercast;
        wCloudy = Mathf.Min(rem, Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.12f, 0.6f, cloud))); rem -= wCloudy;
        wClear = Mathf.Max(0, rem);
        // visuals2: a game cloud cover near 0 (a truly clear day) shows a clear sky; the fair-weather clouds stay for the usual ~0.6
        // cover and for "unknown" (-1 -> the game default 0.62)
        // (the game's raw cover: 0.62 is its ordinary default, which MirrorEnvironment maps to CloudI 0; only a cover the game
        // reports below ~0.25 is a clear sky; -1 = unknown keeps the clouds)
        float clearWant = h.cloud >= 0 ? Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.3f, 0.1f, h.cloud)) : 0;
        clearSkySmooth += (clearWant - clearSkySmooth) * k;
        wClearSky = wClear * clearSkySmooth; wClear -= wClearSky;

        // Unity fog (transparents; opaques get Enviro's height fog too): lighter than the game's when Enviro fogs, whiteout in a blizzard
        MirrorEnvironment.FogDistanceMul = Manager.Fog != null ? Mathf.Lerp(1.6f, 0.22f, wBlizzard) * Mathf.Lerp(1f, 0.9f, wStorm) : Mathf.Lerp(1f, 0.3f, wBlizzard);
        // visuals2: cap the height fog's opacity by weather: clear air keeps contrast and colour in the far distance (the stock cap
        // of 1 turned far hills into flat milk); storms ~0.9 (mid distance still reads), a blizzard near whiteout
        if (Manager.Fog != null && MirrorVisualSettings.On("haze_cap"))
        {
            float thick = Mathf.Max(wStorm, wFog, wRain * 0.8f, wSnow * 0.7f, wBlizzard);
            Manager.Fog.Settings.fogMaxOpacity = Mathf.Clamp01(MirrorVisualSettings.Float("haze_cap_clear", 0.8f) + (0.9f - MirrorVisualSettings.Float("haze_cap_clear", 0.8f)) * thick + 0.07f * wBlizzard);
        }

        // sun -> Enviro custom calendar (simulate off): solve offset / rotation so Enviro's sun points along our light
        DriveSun(h);

        if (live != null && Time.unscaledTime >= nextBlend)
        {
            nextBlend = Time.unscaledTime + 0.2f;
            mix.Clear();
            void Add(EnviroWeatherType t, float w) { if (t && w > 0.001f) mix.Add((t, w)); }
            Add(tClearSky, wClearSky); Add(tClear, wClear); Add(tCloudy, wCloudy); Add(tOvercast, wOvercast); Add(tFog, wFog);
            Add(tRain, wRain); Add(tStorm, wStorm); Add(tSnow, wSnow); Add(tBlizzard, wBlizzard);
            if (mix.Count == 0) Add(tClear, 1);
            Blend(live);
            ApplyRegionAndState(live, reg, h);
            if (Manager.Weather != null && Manager.Weather.targetWeatherType != live) Manager.Weather.ChangeWeather(live);
        }
    }

    float baseStrikes = -1;
    void NoLightningInBlizzard(MirrorSky sky, float blizzard)
    {
        if (!sky) return;
        if (baseStrikes < 0) baseStrikes = sky.strikesPerMinute;
        sky.strikesPerMinute = baseStrikes * Mathf.Clamp01(1f - blizzard * 1.5f);
    }

    bool UnderTerrain(Camera cam)
    {
        if (!cam) return false;
        var p = cam.transform.position;
        foreach (var t in Terrain.activeTerrains)
        {
            if (!t || !t.terrainData) continue;
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x < tp.x || p.x > tp.x + size.x || p.z < tp.z || p.z > tp.z + size.z) continue;
            float hgt = t.SampleHeight(p) + tp.y;
            return p.y < hgt - 1.5f;
        }
        return false;
    }

    void ApplyRegionAndState(EnviroWeatherType t, RegionSample reg, in MirrorHeader h)
    {
        var mood = reg.valid ? reg.mood : RegionMood.Neutral;
        if (MirrorVisualSettings.On("haze"))
        {
            float a = Mathf.Clamp01(mood.haze.a) * 0.7f * (1 - wBlizzard);
            // the haze colour as a multiplier around the neutral haze (0.78 average): dark regions (Shoal, Flaming Skull) get darker air
            var tint = new Color(mood.haze.r, mood.haze.g, mood.haze.b) / 0.78f;
            t.fogOverride.fogColorMod = Color.Lerp(t.fogOverride.fogColorMod, t.fogOverride.fogColorMod * tint, a);
            float dens = Mathf.Lerp(1, mood.hazeDensity, 0.5f * (1 - wBlizzard));
            t.fogOverride.fogDensity *= dens; t.fogOverride.fogDensity2 *= dens;
        }
        t.fogOverride.scattering *= Mathf.Lerp(1, mood.godRays, 0.6f);
        // the original per-tile sky (env_weather_settings.xml weather areas, blended between tile centres): its fog hue tints the haze
        // and the sky, desaturated to keep the owner's neutral look (the old palette is strongly orange / lilac)
        if (reg.valid && MirrorVisualSettings.On("original_sky_tint"))
        {
            float day = env.DayI;
            Color data = Color.Lerp(reg.dataFogNight, reg.dataFogDay, day);
            float mx = Mathf.Max(0.01f, Mathf.Max(data.r, Mathf.Max(data.g, data.b)));
            Color hue = data / mx; float lum = hue.r * 0.3f + hue.g * 0.59f + hue.b * 0.11f;
            float keep = Mathf.Clamp01(MirrorVisualSettings.Float("original_sky_tint_strength", 0.35f));
            Color tint = Color.Lerp(new Color(lum, lum, lum), hue, keep); tint /= Mathf.Max(0.01f, Mathf.Max(tint.r, Mathf.Max(tint.g, tint.b)));
            t.fogOverride.fogColorMod = Color.Lerp(t.fogOverride.fogColorMod, t.fogOverride.fogColorMod * tint, 0.8f * (1 - wBlizzard));
            t.skyOverride.skyColorTint = Color.Lerp(t.skyOverride.skyColorTint, t.skyOverride.skyColorTint * Color.Lerp(Color.white, tint, 0.35f), 1 - wBlizzard);
        }
        // volcanic land (Flaming Skull, lava fields): brown smoke-dimmed sky, darker clouds, ash-brown air
        float volc = Mathf.Clamp01(mood.ash) * (1 - wBlizzard);
        if (volc > 0.01f)
        {
            t.skyOverride.skyColorTint *= Color.Lerp(Color.white, new Color(0.86f, 0.72f, 0.62f), volc * 0.7f);
            t.fogOverride.fogColorMod *= Color.Lerp(Color.white, new Color(0.82f, 0.66f, 0.56f), volc * 0.6f);
            t.cloudsOverride.exposure *= Mathf.Lerp(1f, 0.6f, volc);
            t.fogOverride.fogDensity *= 1 + 0.6f * volc; t.fogOverride.fogDensity2 *= 1 + 0.6f * volc;
        }
        // underwater (Crest owns the look) / dungeons: no height fog over it
        if (h.CameraUnderwater || env.Underground > 0.5f) { t.fogOverride.fogDensity *= 0.05f; t.fogOverride.fogDensity2 *= 0.05f; }
        // no rain / snow under cover
        if (Covered && t.effectsOverride != null) foreach (var e in t.effectsOverride.effectsOverride) e.emission = 0;
        // wind direction (the mirror sky's wind, so clouds, rain slant and the old cloud layer agree)
        var sky = env.Sky; var wd = sky ? sky.windDir.normalized : new Vector2(0.92f, 0.39f);
        t.environmentOverride.windDirectionX = wd.x; t.environmentOverride.windDirectionY = wd.y;
        if (!MirrorVisualSettings.On("wind")) { t.environmentOverride.windSpeed = 0.05f; t.environmentOverride.windTurbulence = 0.05f; }
        Wind = t.environmentOverride.windSpeed;
        WindDir = new Vector3(wd.x, 0, wd.y);
    }

    void DriveSun(in MirrorHeader h)
    {
        var m = Manager; if (m.Time == null) return;
        var light = env.sun; if (!light) return;
        // the sun's real direction (MirrorEnvironment.ToSun), not the night light's (moon) direction
        Vector3 f = -env.ToSun;                         // light travel direction = Enviro sun object's forward
        if (f.sqrMagnitude < 1e-6f) return;
        f.Normalize();
        float x = Mathf.Asin(Mathf.Clamp(-f.y, -1, 1)) * Mathf.Rad2Deg;
        float y = Mathf.Atan2(f.x, f.z) * Mathf.Rad2Deg;
        float tod = h.timeOfDay >= 0 && h.timeOfDay <= 24 ? h.timeOfDay : 12;
        m.Time.Settings.simulate = false;
        m.Time.SetTimeOfDay(tod);
        float actual = m.Time.Settings.timeOfDay;
        float rx = x < 0 ? 360 + x : x;
        m.Time.Settings.customSunOffset = rx / 15f - actual;
        m.Time.Settings.customSunRotation = y;
    }

    void LateUpdate()
    {
        if (!Running || !Manager || !env) return;
        var sky = env.Sky;
        // moon dome: MirrorSky's moon vectors (it keeps computing them on its own material while Enviro owns the skybox)
        if (moonDome)
        {
            var cam = Camera.main; var sm = sky ? sky.SkyMaterial : null;
            bool on = cam && sm && env.Underground < 0.5f;
            if (moonDome.activeSelf != on) moonDome.SetActive(on);
            if (on)
            {
                float r = cam.farClipPlane * 0.9f;
                moonDome.transform.SetPositionAndRotation(cam.transform.position, Quaternion.identity);
                moonDome.transform.localScale = Vector3.one * (2 * r);
                foreach (var n in new[] { "_MoonDirA", "_MoonColA", "_MoonDirB", "_MoonColB", "_MoonDirC", "_MoonColC", "_SunDirV" }) moonMat.SetVector(n, sm.GetVector(n));
                foreach (var n in new[] { "_MoonTexA", "_MoonTexB", "_MoonTexC" }) { var tx = sm.GetTexture(n); if (tx) moonMat.SetTexture(n, tx); }
                // hidden by overcast / blizzard / thick fog (the clouds composite over the moons anyway)
 moonMat.SetFloat("_Boost", MirrorVisualSettings.Float("moon_brightness", 2.2f));
                float fade = Mathf.Clamp01(1 - env.LastOvercast * 1.1f) * (1 - wBlizzard);
                moonMat.SetFloat("_Fade", fade);
                float bestY = -2; var sb = new System.Text.StringBuilder();
                foreach (var n in new[] { "A", "B", "C" })
                {
                    var d = sm.GetVector("_MoonDir" + n); var c = sm.GetVector("_MoonCol" + n);
                    if (d.y > bestY && c.w > 0.01f) { bestY = d.y; HighestMoon = new Vector3(d.x, d.y, d.z); }
                    sb.Append($"{n} y {d.y:F2} r {d.w * Mathf.Rad2Deg:F1} vis {c.w:F2}; ");
                }
                MoonState = sb.ToString() + $"fade {fade:F2}";
            }
        }
        // lightning: the clouds flash with the mirror's strikes
        if (sky && Manager.VolumetricClouds != null && sky.Flash > 0.03f && flashBoost == 1)
        { flashBoost = 1 + Mathf.Min(1.5f, sky.Flash) * 2f; Manager.VolumetricClouds.settingsVolume.exposure *= flashBoost; }
        if (Manager.Objects.effects)
        {
            // visuals2: rain slants with the wind and gusts. Enviro's rain falls at ~200 m/s (that speed x the renderer's velocity
            // scale is the streak length), so a few m/s of wind gave no visible slant: the horizontal push is now fall speed x
            // tan(slant angle) (storm ~28 deg, gusting 0.6-1.35x), and the emitter is moved upwind by the drift it gets on the way
            // down, so the rain still lands around the camera. Storm streaks are longer and a bit wider (heavy rain).
            bool windOn = MirrorVisualSettings.On("wind");
            float ws = windOn ? Mathf.Lerp(0.5f, 1f, Wind) * Wind : 0;
            float t = Time.time;
            float gust = MirrorVisualSettings.On("rain_gusts") ? Mathf.Clamp(0.6f + 0.75f * Mathf.PerlinNoise(t * 0.32f, 3.7f) + 0.25f * (Mathf.PerlinNoise(t * 1.9f, 9.1f) - 0.5f), 0.45f, 1.4f) : 1f;
            float slantDeg = MirrorVisualSettings.Float("rain_slant_degrees", 28f) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.15f, 0.9f, Wind)) * gust;
            float heavy = Mathf.Clamp01(wStorm + 0.5f * wRain);
            foreach (var ps in Manager.Objects.effects.GetComponentsInChildren<ParticleSystem>())
            {
                string n = ps.name;
                if (n.IndexOf("splash", StringComparison.OrdinalIgnoreCase) >= 0) continue;
                bool snowy = n.IndexOf("snow", StringComparison.OrdinalIgnoreCase) >= 0;
                var v = ps.velocityOverLifetime; v.enabled = true; v.space = ParticleSystemSimulationSpace.World;
                if (!baseLocal.TryGetValue(ps, out var bl)) { bl = ps.transform.localPosition; baseLocal[ps] = bl; }
                if (snowy || !windOn)
                {
                    float k = (snowy ? 16f : 9f) * ws;
                    v.x = WindDir.x * k; v.z = WindDir.z * k; v.y = 0;
                    ps.transform.localPosition = bl;
                    continue;
                }
                var main = ps.main;
                float fall = Mathf.Max(5f, Mathf.Abs(main.startSpeedMultiplier));
                float hz = fall * Mathf.Tan(slantDeg * Mathf.Deg2Rad);
                v.x = WindDir.x * hz; v.z = WindDir.z * hz; v.y = 0;
                float drop = Mathf.Max(0, bl.y);                       // emitter height above the camera
                ps.transform.localPosition = bl - WindDir * (hz * drop / fall);
                var r = ps.GetComponent<ParticleSystemRenderer>();
                if (r && r.renderMode == ParticleSystemRenderMode.Stretch)
                {
                    if (!baseStretch.TryGetValue(ps, out var bs)) { bs = new Vector2(r.velocityScale, r.maxParticleSize); baseStretch[ps] = bs; }
                    r.velocityScale = bs.x * Mathf.Lerp(1f, 1.5f, heavy);
                    r.maxParticleSize = bs.y * Mathf.Lerp(1f, 1.35f, heavy);
                }
            }
        }
        // visuals2: no stars / galaxy in daylight (Enviro's curves over its solar time left stars in a clear morning sky)
        var skyMat = RenderSettings.skybox;
        if (skyMat && skyMat.HasProperty("_StarIntensity"))
        {
            float night = (1 - env.DayI) * (1 - env.DayI);
            skyMat.SetFloat("_StarIntensity", skyMat.GetFloat("_StarIntensity") * night);
            if (skyMat.HasProperty("_GalaxyIntensity")) skyMat.SetFloat("_GalaxyIntensity", skyMat.GetFloat("_GalaxyIntensity") * night);
        }
        // Enviro's fog module writes RenderSettings fog every frame; the Unity fog is MirrorEnvironment's (re-applied here)
        if (fogSaved)
        {
            RenderSettings.fog = fogOn; RenderSettings.fogMode = fogMode; RenderSettings.fogStartDistance = fogStart; RenderSettings.fogEndDistance = fogEnd;
            RenderSettings.fogDensity = fogDensity; RenderSettings.fogColor = fogColor;
        }
    }
}
#endif
