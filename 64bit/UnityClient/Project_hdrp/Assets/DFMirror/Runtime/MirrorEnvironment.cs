// Drives the scene's lighting from the client's environment: directional sun (direction/colour/intensity), a moon at night,
// the Gaia HDR sky exposure and ambient level, fog (linear start/end + colour), and Gaia's rain / snow particle prefabs.
// The Unity world (64bit\UnityClient\World) scenes use a plain Gaia-style setup (directional light, Skybox/Cubemap with the Gaia HDR, exponential fog,
// URP post volume, realtime reflection probe), not Gaia's runtime time-of-day system, so it is driven directly here.
// ROUND2 sky (2026-10-26): the visible sky is MirrorSky (sun disc, moving clouds, moons, stars, lightning), rain splashes
// MirrorRainSplash, the underwater view MirrorUnderwater; cloud cover is smoothed like the weather; sun -> moon light
// hand-over is continuous (the light fades to zero where it swaps direction); the night light comes from the moons.
// Round 2 glue (merge): the client's planets table gives the real sun direction (header sunDirection is the STRONGEST planet,
// a moon at night) and the moons; a lightning flash now lights the whole scene (ambient flash + a fill from above / behind the
// camera) instead of back-lighting everything from the bolt (night strikes left the buildings pitch black).
// SUN FIX + NEUTRAL LOOK (2026-10-26, owner: "I really don't like the multiple suns ... a more realistic looking environment, not
// that orange-toned world"): exactly ONE directional light (this.sun) - the sun by day, the brightest visible moon by night
// (soft cool white-blue, low), the existing zero-crossing hand-over; any other directional light (tile scenes, additive loads)
// is switched off. By default the client's gamma sunColor / ambient / fog colours are NOT used (they are orange-heavy): the sun
// colour is a colour temperature from its elevation (~1900 K at the horizon, ~5900 K from ~30 deg up), the ambient comes from
// the (neutral) sky, the fog colour follows the sky's horizon (neutral haze / storm grey / night blue-grey; the client's fog
// DISTANCES are kept), and the scene's Gaia post profile is replaced at runtime by a neutral ACES grade (no warm white
// balance, split toning, +15 saturation, lens dirt or bloom x4). -dfMirrorGameColours restores the old game colours + grade.
// GOD RAYS HOOK: MainLight (= RenderSettings.sun), ToSun and SunVisibility (0..1, sun up and not hidden by cloud) are what a
// later light-shaft pass needs; the sky shader's _SunDirV is the same single sun.
// HDRP pass 6 (2026-10-30): day / night are decided by MirrorLighting from Darkfall's clock (the sun planet's orbit phase), not
// guessed from planet angles or the game's colours; this component only gathers the inputs and applies the decision (the one
// lamp, ambient, fog colour; MirrorHd the exposure). The pass 4 "sun sinks after it left the table" and pass 5 "parked sun /
// dark sun colour = night" guesses are gone.
using System.Collections.Generic;
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.Universal;
using UnityEngine.SceneManagement;

[DefaultExecutionOrder(-800)]
public class MirrorEnvironment : MonoBehaviour
{
    public Light sun;
    [Header("Sun / sky")]
    public float sunIntensityDay = 2.0f;       // the scene generator's daylight value
    public float moonIntensity = 0.12f;
    public Color moonColor = new Color(0.55f, 0.65f, 0.9f);
    public float skyExposureDay = 1.0f, skyExposureNight = 0.06f;
    public float ambientDay = 1.0f, ambientNight = 0.12f;
    [Tooltip("ROUND2: multiplier on ambientNight and moonIntensity (the scenes serialize 0.12 for both, which left nights nearly black).")] public float nightLift = 1.7f;
    [Tooltip("How much cloud cover / storm dims the sun (0..1).")] public float cloudDimming = 0.6f;
    [Tooltip("Overcast (max of cloud cover and storm) at which sun shadows start fading / are gone.")] public float overcastStart = 0.3f, overcastFull = 0.85f;
    [Tooltip("Extra sun intensity factor at full overcast (on top of cloudDimming).")] public float overcastSunScale = 0.35f;
    [Tooltip("Ambient (sky) intensity factor at full overcast in daylight, so the scene does not go dark when the sun fades.")] public float overcastAmbientBoost = 1.3f;
    public float LastOvercast { get; private set; }
    /// <summary>visuals2: factor on the moon light on clear nights (MirrorAtmosphere sets it from DFMirrorVisuals.ini; 1 = old).</summary>
    public static float MoonlightBoost = 1f;
    Vector3 smoothMoonDir;
    [Header("Neutral look (default; -dfMirrorGameColours = the client's colours)")]
    [Tooltip("Night light colour (a soft cool white-blue, gamma).")] public Color moonColorNeutral = new Color(0.70f, 0.79f, 1.0f);
    [Tooltip("Daylight colour temperature (K) high in the sky and at the horizon.")] public float sunKelvinHigh = 5900f, sunKelvinHorizon = 1900f;
    [Tooltip("Daylight fog / horizon haze colour (gamma) for a clear sky.")] public Color hazeDay = new Color(0.70f, 0.76f, 0.84f);
    [Tooltip("Night horizon colour (gamma).")] public Color hazeNight = new Color(0.050f, 0.062f, 0.095f);
    [Tooltip("Overcast / storm horizon grey (gamma).")] public Color hazeOvercast = new Color(0.60f, 0.62f, 0.65f), hazeStorm = new Color(0.30f, 0.32f, 0.35f);
    /// <summary>Tests: force the old game colours (true) or the neutral look (false); null = the command line.</summary>
    public static bool? gameColoursOverride;
    public static bool GameColours => gameColoursOverride ?? MirrorArgs.Has("-dfMirrorGameColours");
    /// <summary>God rays hook: the one main light, the direction to the sun and how visible the sun is (0..1).</summary>
    public Light MainLight => sun;
    public Vector3 ToSun { get; private set; } = Vector3.up;
    public float SunVisibility { get; private set; }
    LightShadows sceneShadows = LightShadows.Soft; bool sceneShadowsKnown;
    [Header("Fog")]
    [Tooltip("Use the client's linear fog start/end and colour. Off: keep the scene's fog, only tint it with daylight.")]
    public bool applyGameFog = true;
    [Tooltip("Multiplier on the client's fog distances (the Gaia world is denser than Darkfall's; 1 = exact).")]
    public float fogDistanceScale = 1.0f;
    [Tooltip("Fog the sky near the horizon (FogDome shader, Resources/DFMirrorFogDome) so fully fogged distant trees blend into the sky.")]
    public bool horizonFog = true;
    [Header("Weather")]
    public GameObject rainPrefab, snowPrefab;
    [Tooltip("Particles at intensity 1, relative to the Gaia prefab's own emission rate.")] public float rainRateScale = 1.0f, snowRateScale = 1.0f;
    [Tooltip("Re-render the reflection probe / ambient when the time of day moved this many hours.")] public float probeRefreshHours = 0.25f;

    Material skyInstance;
    float baseSkyExposure = 1;
    ReflectionProbe probe;
    float lastProbeHours = -100;
    WeatherFx rain, snow;
    /// <summary>HDRP weather (MirrorHdWeather): the Gaia rain / snow emitter roots (null = none / not made yet).</summary>
    public GameObject RainFx => rain?.go;
    public GameObject SnowFx => snow?.go;
    Color sceneFogColor; FogMode sceneFogMode; float sceneFogDensity;
    GameObject fogDome; Material fogDomeMat;
    MirrorSky sky; MirrorUnderwater underwater; MirrorRainSplash splash;
    public MirrorSky Sky => sky;
    public MirrorUnderwater Underwater => underwater;
    public MirrorRainSplash Splash => splash;

    class WeatherFx
    {
        public GameObject go;
        public readonly List<ParticleSystem> systems = new List<ParticleSystem>();
        public readonly List<float> baseRates = new List<float>();
        public float intensity = -1;
    }

    public float LastDaylight { get; private set; }

    // ---- 2026-10-30 visuals pass (MirrorEnviro / MirrorAtmosphere). All neutral by default: without them nothing changes.
    /// <summary>Enviro 3 owns the visible sky, clouds, height fog and the rain / snow particles (MirrorEnviro sets it while it runs):
    /// the horizon fog dome and the Gaia rain / snow emitters are off then. The light, ambient, Unity fog (transparents), water,
    /// dungeons and lightning stay here.</summary>
    public static bool ExternalSky;
    /// <summary>Enviro draws the rain / snow particles (the Gaia emitters stay off).</summary>
    public static bool ExternalPrecip;
    /// <summary>Regional weather on top of the client's: snow / storm floors (Niflheim blizzard), cold = share of rain that falls as
    /// snow, and a multiplier on the fog distances (blizzard whiteout). Set by MirrorEnviro from MirrorRegions.</summary>
    public static float RegionSnow, RegionStorm, ColdRegion, FogDistanceMul = 1f;
    /// <summary>This frame's final weather after smoothing, dungeon and region (0..1), for the visuals pass.</summary>
    public float RainI { get; private set; }
    public float SnowI { get; private set; }
    public float StormI { get; private set; }
    public float CloudI { get; private set; }
    public float DayI { get; private set; }
    public float SunElevation { get; private set; }

    void Awake() { Init(); dungeonAmbient = MirrorArgs.GetFloat("-dfMirrorDungeonAmbient", dungeonAmbient); }

    public void Init()
    {
        if (!sun) sun = RenderSettings.sun;
        if (!sun) foreach (var l in FindObjectsByType<Light>(FindObjectsSortMode.None)) if (l.type == LightType.Directional) { sun = l; break; }
        if (sun) RenderSettings.sun = sun;
        if (sun && !sceneShadowsKnown) { sceneShadows = sun.shadows == LightShadows.None ? LightShadows.Soft : sun.shadows; sceneShadowsKnown = true; }
        if (!sky) { sky = GetComponent<MirrorSky>(); if (!sky) sky = gameObject.AddComponent<MirrorSky>(); }
        if (!underwater) { underwater = GetComponent<MirrorUnderwater>(); if (!underwater) underwater = gameObject.AddComponent<MirrorUnderwater>(); }
        if (!splash) { splash = GetComponent<MirrorRainSplash>(); if (!splash) splash = gameObject.AddComponent<MirrorRainSplash>(); }
        if (RenderSettings.skybox && skyInstance == null)
        {
            // never edit the asset: DFMirror/Sky with the same cubemap (MirrorSky), else a copy of the original
            skyInstance = sky.MakeSkyMaterial(RenderSettings.skybox) ?? new Material(RenderSettings.skybox) { name = RenderSettings.skybox.name + " (mirror)" };
            if (skyInstance.HasProperty("_Exposure")) baseSkyExposure = skyInstance.GetFloat("_Exposure");
            RenderSettings.skybox = skyInstance;
        }
        if (!probe) probe = FindFirstObjectByType<ReflectionProbe>();
        if (probe && Application.isPlaying) probe.timeSlicingMode = ReflectionProbeTimeSlicingMode.IndividualFaces; // no 6-face spike
        sceneFogColor = RenderSettings.fogColor; sceneFogMode = RenderSettings.fogMode; sceneFogDensity = RenderSettings.fogDensity;
        if (MirrorArgs.Has("-dfMirrorSceneFog")) applyGameFog = false;
        fogDistanceScale = MirrorArgs.GetFloat("-dfMirrorFogScale", fogDistanceScale);
        if (MirrorHd.On) horizonFog = false;   // HDRP's fog fogs the sky itself (FogDome only needed for URP's unfogged skybox)
        if (horizonFog && !fogDome)
        {
            var m = Resources.Load<Material>("DFMirrorFogDome");
            if (m && m.shader && m.shader.isSupported)
            {
                fogDomeMat = new Material(m);
                fogDome = GameObject.CreatePrimitive(PrimitiveType.Sphere);
                fogDome.name = "Mirror Fog Dome";
                var col = fogDome.GetComponent<Collider>(); if (col) DestroyImmediate(col);
                var mr = fogDome.GetComponent<MeshRenderer>();
                mr.sharedMaterial = fogDomeMat; mr.shadowCastingMode = ShadowCastingMode.Off; mr.receiveShadows = false;
                mr.lightProbeUsage = LightProbeUsage.Off; mr.reflectionProbeUsage = ReflectionProbeUsage.Off;
                fogDome.SetActive(false);
            }
        }
        SingleSun();
        if (!sceneHooked && Application.isPlaying) { SceneManager.sceneLoaded += OnSceneLoaded; sceneHooked = true; }
        if (!GameColours && !MirrorHd.On) NeutralGrade();   // HDRP: neutral tonemapping comes from the DF HDRP profiles / MirrorHd volume
        if (rain == null && rainPrefab) rain = MakeFx(rainPrefab);
        if (snow == null && snowPrefab) snow = MakeFx(snowPrefab);
    }

    bool sceneHooked;
    void OnDestroy() { if (sceneHooked) SceneManager.sceneLoaded -= OnSceneLoaded; }
    void OnSceneLoaded(Scene s, LoadSceneMode mode) => SingleSun();

    /// <summary>Exactly one directional light: every directional light other than this.sun is switched off (tile scenes'
    /// own suns are also stripped by the streamer / scene processor; this catches anything else).</summary>
    public int SingleSun()
    {
        int off = 0;
        foreach (var l in FindObjectsByType<Light>(FindObjectsInactive.Exclude, FindObjectsSortMode.None))
            if (l && l != sun && l.type == LightType.Directional && l.enabled) { l.enabled = false; off++; }
        if (off > 0) Debug.Log($"[DFMirror] sun: switched off {off} extra directional light(s)");
        return off;
    }

    VolumeProfile neutralProfile;
    /// <summary>A neutral filmic grade on a runtime copy of the scene's global post profile (the asset is never edited).</summary>
    void NeutralGrade()
    {
        if (neutralProfile) return;
        Volume vol = null;
        foreach (var v in FindObjectsByType<Volume>(FindObjectsSortMode.None)) if (v.isGlobal && v.sharedProfile) { vol = v; break; }
        if (!vol) return;
        neutralProfile = Instantiate(vol.sharedProfile); neutralProfile.name = vol.sharedProfile.name + " (mirror neutral)";
        vol.sharedProfile = neutralProfile;
        var p = neutralProfile;
        if (p.TryGet<Tonemapping>(out var tm)) { tm.active = true; tm.mode.Override(TonemappingMode.ACES); }
        else p.Add<Tonemapping>(true).mode.Override(TonemappingMode.ACES);
        if (p.TryGet<WhiteBalance>(out var wb)) wb.active = false;                       // was +2 warm
        if (p.TryGet<SplitToning>(out var st)) st.active = false;
        if (p.TryGet<ShadowsMidtonesHighlights>(out var smh)) smh.active = false;
        if (p.TryGet<ColorAdjustments>(out var ca))
        {
            ca.postExposure.Override(neutralExposure); ca.contrast.Override(6f); ca.saturation.Override(0f);
            ca.colorFilter.Override(Color.white); ca.hueShift.Override(0f);
        }
        if (p.TryGet<Bloom>(out var bl))                                                 // was intensity 4, scatter 0.9, threshold 3, lens dirt
        {
            bl.intensity.Override(0.35f); bl.threshold.Override(1.1f); bl.scatter.Override(0.65f);
            bl.dirtIntensity.Override(0f); bl.tint.Override(Color.white);
        }
        if (p.TryGet<Vignette>(out var vg)) vg.intensity.Override(Mathf.Min(vg.intensity.value, 0.2f));
    }
    [Tooltip("Neutral grade: post exposure (EV) with ACES.")] public float neutralExposure = 0.8f;
    [Tooltip("Neutral look: multiplier on the night (moon) light, so nights stay readable without the old grade.")] public float neutralNightBoost = 1.8f;
    [Tooltip("Neutral look: multiplier on the night ambient (the night sky the ambient is taken from is near black; x14 = ~2.9, a dim blue-grey sky light).")] public float neutralNightAmbient = 14f;

    /// <summary>Daylight colour (gamma) for a sun elevation (sin): a colour temperature, warm only near the horizon.</summary>
    public Color SunColorPhysical(float elev)
    {
        float t = Mathf.Clamp01((elev + 0.03f) / 0.5f);
        float k = Mathf.Lerp(sunKelvinHorizon, sunKelvinHigh, 1 - Mathf.Pow(1 - t, 2.4f));
        var c = Mathf.CorrelatedColorTemperatureToRGB(k);
        float m = Mathf.Max(c.r, Mathf.Max(c.g, c.b));
        c = m > 1e-4f ? c / m : Color.white; c.a = 1;
        return c.gamma;
    }

    WeatherFx MakeFx(GameObject prefab)
    {
        var fx = new WeatherFx { go = Instantiate(prefab) };
        fx.go.name = prefab.name + " (mirror)";
        foreach (var ps in fx.go.GetComponentsInChildren<ParticleSystem>(true))
        {
            var em = ps.emission;
            float rate = em.rateOverTimeMultiplier;
            // Gaia's weather script drives some emitters at runtime (prefab rate 0): derive a full rate from the particle budget
            if (rate <= 0) rate = ps.main.maxParticles / Mathf.Max(0.5f, ps.main.startLifetime.constantMax);
            em.rateOverTime = new ParticleSystem.MinMaxCurve(rate); // constant, multiplier scales it
            fx.systems.Add(ps); fx.baseRates.Add(rate); // constant mode: multiplier == the rate
        }
        fx.go.SetActive(false);
        MirrorAirGate.RegisterTree(fx.go);   // 2026-11-01: rain / snow fade out under water
        return fx;
    }

    void Update()
    {
        var r = MirrorReader.Instance;
        if (r && r.HasFrame && r.Current.InWorld) Apply(r.Current, Camera.main ? Camera.main.transform : null);
    }

    // The client sends Darkfall's raw authored (gamma-space) shader constants, which is what Unity colour properties expect,
    // so no conversion; values may exceed 1, callers normalise or clamp.
    static Color Srgb(float r, float g, float b) => new Color(Mathf.Clamp01(r), Mathf.Clamp01(g), Mathf.Clamp01(b));

    [Tooltip("v1.5: fog end distance (m) while the client camera is under water.")] public float underwaterVisibility = 28f;
    [Tooltip("Seconds to ease rain / snow / storm changes (the client's values jump when weather boxes appear).")]
    public float weatherSmoothing = 2.5f;
    float sRain, sSnow, sStorm, sCloud; bool weatherInit;
    [Tooltip("Seconds for the sun -> moon light hand-over to never pop (both fade to zero where the direction swaps).")]
    public float lightSwapSoftness = 1f;

    [Tooltip("AUDIT3 W4-A: ambient intensity while the camera is inside a dungeon page (no sun / sky / weather underground).")]
    public float dungeonAmbient = 2.2f;
    /// <summary>0..1: the camera is inside a dungeon (MirrorWorldStreamer.InDungeon), eased over 0.5 s.</summary>
    public float Underground { get; private set; }
    /// <summary>L5-02: the last applied header had no usable sun (kept the last one).</summary>
    public bool SunUnknown { get; private set; }
    Vector3 lastSun; bool haveLastSun;
    float lastHour = -1;
    /// <summary>HDRP pass 6: 0 = day .. 1 = night from the game clock (MirrorLighting.Current.night).</summary>
    public float Night { get; private set; }
    /// <summary>Sun direction (light -> world) from a clock: rises east 06:00, sets west 18:00.</summary>
    static Vector3 ClockSun(float hours)
    {
        float a = (hours - 6) / 12f * Mathf.PI;
        return -new Vector3(Mathf.Cos(a), Mathf.Sin(a) * 0.85f, -0.35f * Mathf.Max(0, Mathf.Sin(a)) - 0.1f);
    }

    public void Apply(in MirrorHeader h, Transform follow)
    {
        if (!sun) Init();
        // 2026-11-01: under water only the underwater look - every air / weather effect fades with this gate (0.25 s)
        MirrorAirGate.Step(h.CameraUnderwater, Time.unscaledDeltaTime, !Application.isPlaying);
        float air = MirrorAirGate.Visible;
        float rawCloud = h.cloud < 0 ? 0 : Mathf.Max(0, h.cloud - 0.62f) / 0.38f;
        if (!weatherInit || !Application.isPlaying) { sRain = h.rain; sSnow = h.snow; sStorm = h.storm; sCloud = rawCloud; weatherInit = true; }
        else
        {
            float k = 1 - Mathf.Exp(-Time.unscaledDeltaTime / Mathf.Max(0.01f, weatherSmoothing));
            sRain += (h.rain - sRain) * k; sSnow += (h.snow - sSnow) * k; sStorm += (h.storm - sStorm) * k;
            float kc = 1 - Mathf.Exp(-Time.unscaledDeltaTime / Mathf.Max(0.01f, weatherSmoothing * 2)); // clouds roll in slower
            sCloud += (rawCloud - sCloud) * kc;
        }
        // AUDIT3 W4-A: underground (a dungeon page ~2 km under the surface): the outdoor sun, rain and snow do not reach it
        var wsd = MirrorWorldStreamer.Instance;
        float ugWant = wsd && wsd.InDungeon != null ? 1 : 0;
        Underground = Application.isPlaying ? Mathf.MoveTowards(Underground, ugWant, Time.unscaledDeltaTime / 0.5f) : ugWant;
        float above = 1 - Underground;
        float rainI = Mathf.Clamp01(sRain) * above, snowI = Mathf.Clamp01(sSnow) * above, stormI = Mathf.Clamp01(sStorm) * above;
        if (ColdRegion > 0) { float c = Mathf.Clamp01(ColdRegion); snowI = Mathf.Max(snowI, rainI * c); rainI *= 1 - c; }
        snowI = Mathf.Max(snowI, Mathf.Clamp01(RegionSnow) * above); stormI = Mathf.Max(stormI, Mathf.Clamp01(RegionStorm) * above);
        RainI = rainI; SnowI = snowI; StormI = stormI;
        var toWorld = new Vector3(h.sunDirX, h.sunDirY, h.sunDirZ);
        // AUDIT3 W4-D / L5-02: "unknown sun" = all zero / non-finite with no clock, or the writer's no-planet default (0,-1,0) with
        // timeOfDay -1 (the client has no planetary light: dungeon / interior pages, first frames). It used to light the world with
        // a noon sun straight overhead at any hour; now the last known sun stays (or a mid-afternoon sun before the first one).
        bool broken = float.IsNaN(toWorld.x + toWorld.y + toWorld.z) || float.IsInfinity(toWorld.x + toWorld.y + toWorld.z);   // U4: every component
        bool zero = broken || toWorld.sqrMagnitude < 1e-6f;
        bool noPlanetDefault = h.timeOfDay < 0 && Mathf.Abs(h.sunDirX) < 1e-4f && Mathf.Abs(h.sunDirZ) < 1e-4f && h.sunDirY < -0.9999f;
        bool unknown = noPlanetDefault || (zero && !(h.timeOfDay >= 0 && h.timeOfDay <= 24));
        SunUnknown = unknown;
        if (unknown) toWorld = haveLastSun ? lastSun : ClockSun(15);
        else if (zero) toWorld = ClockSun(h.timeOfDay);   // documented: all zero -> the reader derives the sun from timeOfDayHours
        toWorld.Normalize();
        int sunPlanet = PickPlanets(toWorld, out var planets, out int planetCount);
        // HDRP pass 6: THE CLOCK. The sun planet's direction is Darkfall's clock (MirrorLighting header comment): the hour is the
        // inverse of the game's sun orbit phase. Without a sun in a trusted table the header hour is used (a writer that sends
        // the real clock, DF64_UNITY_MIRROR_HOUR, the fake writer's clock sun); without either the last hour stays.
        float hour; string clock;
        if (sunPlanet >= 0)
        {
            var toSunP = new Vector3(planets[sunPlanet].dirX, planets[sunPlanet].dirY, planets[sunPlanet].dirZ).normalized;
            toWorld = -toSunP; hour = MirrorLighting.HourFromSunDir(toSunP); clock = "sun orbit";
        }
        else if (!unknown && h.timeOfDay >= 0 && h.timeOfDay <= 24)
        {
            hour = h.timeOfDay; clock = "header";
            if (planetCount > 0) toWorld = -MirrorLighting.SunDirFromHour(hour);   // trusted table without a sun: the sun from the clock
            else if (-toWorld.y > 0.05f && MirrorLighting.NightShare(hour) > 0.99f && Mathf.Sin((hour - 6) / 12f * Mathf.PI) < -0.15f)
                toWorld = ClockSun(hour).normalized;   // no table and the header "sun" is up in the middle of the night: it is a moon
        }
        else { hour = lastHour >= 0 ? lastHour : 15f; clock = "kept"; }
        lastHour = hour;
        if (sky) sky.SetPlanets(sunPlanet >= 0 || planetCount > 0 ? planets : null, planetCount, sunPlanet);
        if (!unknown || sunPlanet >= 0) { lastSun = toWorld; haveLastSun = true; }
        float cloud = Mathf.Clamp01(Mathf.Max(sCloud, stormI, rainI * 0.9f, snowI * 0.7f)); // ROUND2: rain / snow come from an overcast sky (was 0.7 / 0.5)
        float dim = 1 - cloudDimming * cloud;
        // Overcast / storm: the sun disc is hidden, so direct light and its shadows fade out (soft, then none) instead of
        // staying hard-edged on the grass; the sky (ambient) carries the light.
        float overcast = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(overcastStart, overcastFull, Mathf.Max(cloud, stormI)));
        LastOvercast = overcast;
        bool gameCols = GameColours;

        // the night light's direction comes from the sky's moons (computed in sky.Apply below from the same sun / planets);
        // MirrorLighting decides everything else
        Vector3 moonDir = sky ? sky.MoonLightDir : Vector3.down;
        var L = MirrorLighting.Decide(this, hour, clock, toWorld, cloud, overcast, moonDir, sky ? sky.MoonLightStrength : 1, sky ? sky.MoonLightColor : moonColor, gameCols, h);
        float day = L.day, elev = L.sunElevation;
        LastDaylight = day * dim;
        CloudI = cloud; DayI = day; SunElevation = elev; Night = L.night;
        Color sunHueForSky = L.sunHue;
        if (sky)
        {
            sky.Apply(h, toWorld, day, cloud, overcast, rainI, snowI, stormI, sunHueForSky, follow, L.night);
            // the moon light of THIS frame (the sky just placed the moons); in play its direction is eased (a moon setting /
            // another becoming the brightest never snaps the shadows)
            moonDir = sky.MoonLightDir;
            if (Application.isPlaying && smoothMoonDir.sqrMagnitude > 0.5f)
                moonDir = Vector3.Slerp(smoothMoonDir, moonDir, 1 - Mathf.Exp(-Time.unscaledDeltaTime / 1.5f)).normalized;
            smoothMoonDir = moonDir;
            L = MirrorLighting.Decide(this, hour, clock, toWorld, cloud, overcast, moonDir, sky.MoonLightStrength, sky.MoonLightColor, gameCols, h);
        }
        else { moonDir = -toWorld; if (moonDir.y > -0.25f) moonDir.y = -0.25f; moonDir.Normalize(); L = MirrorLighting.Decide(this, hour, clock, toWorld, cloud, overcast, moonDir, 1, moonColor, gameCols, h); }
        MirrorLighting.Current = L;
        ToSun = -toWorld; SunVisibility = L.sunVisibility;
        if (sun)
        {
            // the ONE lamp, as decided: the sun by day, a moon by night, a log-domain crossfade (dark at the hand-over) at dusk / dawn
            sun.transform.rotation = Quaternion.LookRotation(L.dir, Vector3.up);
            sun.color = L.color;
            sun.intensity = L.lux;
            // lightning: the whole sky flashes, so the scene is lit from above and from the camera's side (a light from the bolt,
            // which is placed in front of the camera, only back-lit the buildings - night strikes left them pitch black)
            if (sky && sky.Flash > 0.03f)
            {
                float f = Mathf.Min(1.3f, sky.Flash), flashLux = f * flashLight * (L.sunLamp ? (MirrorHd.On ? MirrorHd.SunLuxPerUrp : 1f) : (MirrorHd.On ? MirrorHd.MoonLuxPerUrp : 1f));
                Vector3 fwd = follow ? follow.forward : Vector3.forward; fwd.y = 0;
                if (fwd.sqrMagnitude < 1e-4f) fwd = Vector3.forward;
                var fill = (Vector3.down * 1.0f + fwd.normalized * 0.75f + sky.FlashDir * 0.25f).normalized;
                if (f > 0.15f && sun.intensity < flashLux) sun.transform.rotation = Quaternion.LookRotation(fill, Vector3.up);
                sun.color = Color.Lerp(sun.color, new Color(0.78f, 0.84f, 1f), Mathf.Clamp01(f * 1.5f));
                sun.intensity = Mathf.Max(sun.intensity, flashLux);
            }
            sun.intensity *= above;
            sun.shadowStrength = L.shadow * above;
            MirrorHd.ApplySun(sun, L.sunLamp, day);   // HDRP: lux unit, cavern dimming, contact / cloud shadows (intensity is already lux)
            var wantShadows = sun.shadowStrength < 0.02f ? LightShadows.None : overcast > 0.05f ? LightShadows.Soft : sceneShadows;
            if (sun.shadows != wantShadows) sun.shadows = wantShadows;
            MirrorCreatorStage.ApplySun(sun);   // 2026-10-31: in the HDRP character creator the one lamp is the stage key
        }

        if (skyInstance && skyInstance.HasProperty("_Exposure"))
            skyInstance.SetFloat("_Exposure", baseSkyExposure * Mathf.Lerp(skyExposureNight, skyExposureDay, day) * Mathf.Lerp(1, 0.7f, cloud));
        if (skyInstance && skyInstance.HasProperty("_Tint"))
        {
            // neutral 0.5 grey (Skybox/Cubemap default) -> warm near the horizon at sunrise/sunset -> flat grey under cloud
            var amb = new Color(h.ambR, h.ambG, h.ambB);
            float am = Mathf.Max(amb.r, Mathf.Max(amb.g, amb.b));
            Color tint = gameCols && am > 1e-4f ? Color.Lerp(Color.white, Srgb(amb.r / am, amb.g / am, amb.b / am), 0.3f) : Color.white;
            float low = Mathf.Clamp01(1 - Mathf.Abs(elev) / 0.25f);           // 1 at the horizon
            if (gameCols)
            {
                Color sunHue = sun ? sun.color : Color.white;
                tint = Color.Lerp(tint, Color.Lerp(new Color(1f, 0.62f, 0.45f), sunHue, 0.5f), low * 0.6f);
            }
            else tint = Color.Lerp(tint, sunHueForSky, low * 0.35f * day);       // a little of the low sun's warmth, daylight only
            var grey = new Color(0.62f, 0.66f, 0.72f);
            tint = Color.Lerp(tint, grey, cloud * 0.85f);
            skyInstance.SetColor("_Tint", tint * 0.5f);
        }
        // neutral: the ambient follows the sky (taken from it) but the night term is lifted; the lift is spread by the sky's own
        // exposure so the effective ambient (exposure x intensity) goes smoothly from the night level to the day level (a plain
        // lerp of the intensity left ~2x ambient at dawn / dusk while the sky was already bright)
        float ambBase = L.ambient;   // MirrorLighting (sqrt: twilight stays brighter than moonlight)
        RenderSettings.ambientIntensity = Mathf.Lerp(ambBase * Mathf.Lerp(1, 0.75f, cloud) * Mathf.Lerp(1, overcastAmbientBoost, overcast * day), dungeonAmbient, Underground);
        RenderSettings.reflectionIntensity = Mathf.Lerp(Mathf.Lerp(0.2f, 1f, day), 0.25f, Underground);

        // fog
        // MirrorLighting: neutral haze / grey / night blue-grey; ROUND2 cap: the game's night fog is a bright blue (server
        // environment.xml midnight 0.10,0.20,0.50) - its brightness is capped to what the light allows (night ~0.08)
        Color fogCol = MirrorLighting.FogColor(this, L, overcast, Mathf.Clamp01(Mathf.Max(stormI, rainI * 0.6f, snowI * 0.3f)), gameCols, h, sceneFogColor);
        if (applyGameFog && h.fogEnd > h.fogStart && h.fogEnd > 1)
        {
            RenderSettings.fog = true;
            RenderSettings.fogMode = FogMode.Linear;
            RenderSettings.fogStartDistance = Mathf.Max(0, h.fogStart) * fogDistanceScale * FogDistanceMul;
            RenderSettings.fogEndDistance = h.fogEnd * fogDistanceScale * FogDistanceMul;
        }
        else
        {
            RenderSettings.fogMode = sceneFogMode;
            RenderSettings.fogDensity = sceneFogDensity * (1 + 3 * cloud);
        }
        // Build7: Crest water (world chat) owns the underwater view when present; MirrorUnderwater is the fallback
        bool crest = MirrorCrestWater.Apply(h, follow, cloud, rainI, stormI);
        if (underwater) { if (crest) underwater.Off(); else underwater.Apply(h, follow, day, overcast, sun ? sun.color : Color.white, sun ? sun.intensity : 1, new Color(h.ambR, h.ambG, h.ambB)); }
        if (h.CameraUnderwater && !crest && !(underwater && underwater.Available))
        {
            // v1.5 waterFlags bit1: the eye is below the water surface - short murky fog (the client's own underwater look is
            // not mirrored yet; this keeps Unity from showing clear air under water)
            fogCol = Color.Lerp(new Color(0.03f, 0.12f, 0.15f), fogCol, 0.25f);
            RenderSettings.fog = true; RenderSettings.fogMode = FogMode.Linear;
            RenderSettings.fogStartDistance = 0; RenderSettings.fogEndDistance = Mathf.Min(underwaterVisibility, RenderSettings.fogEndDistance > 0 ? RenderSettings.fogEndDistance : underwaterVisibility);
        }
        RenderSettings.fogColor = fogCol;
        UpdateFogDome(follow, fogCol);

        // weather
        if (MirrorHd.On)
        {
            // HDRP: sky / exposure / fog / cave light from one runtime volume (MirrorHd); the fog colour is the sky's own
            float fogEndHd = !RenderSettings.fog ? 0 : RenderSettings.fogMode == FogMode.Linear ? RenderSettings.fogEndDistance : 3f / Mathf.Max(1e-5f, RenderSettings.fogDensity);
            var hdCam = follow ? follow.GetComponent<Camera>() : Camera.main;
            MirrorHd.ApplyEnvironment(hdCam, day, fogEndHd, RenderSettings.fog, Underground, overcast, CloudI, RainI, SnowI, StormI);
        }
        // HDRP pass 3 (owner: it RAINED on Niflheim): the regional storm floor (blizzard) drove the rain emitter through stormI;
        // in a cold region the storm share is snow, so only the warm share of the storm counts as rain
        float warmStorm = stormI * (1 - Mathf.Clamp01(ColdRegion));
        SetFx(rain, ExternalPrecip ? 0 : Mathf.Max(rainI, warmStorm) * rainRateScale * air, follow);
        SetFx(snow, ExternalPrecip ? 0 : snowI * snowRateScale * air, follow);
        if (splash) splash.Apply(h, follow, Mathf.Max(rainI, warmStorm) * (1 - snowI) * air, day * dim, Application.isPlaying ? Time.deltaTime : 0.3f);

        if (h.timeOfDay >= 0 && Mathf.Abs(Mathf.DeltaAngle(h.timeOfDay * 15, lastProbeHours * 15)) / 15 > probeRefreshHours)
        {
            lastProbeHours = h.timeOfDay;
            MirrorEnvProbe.Request();   // Build7: our own sky cubemap + ambient SH (UpdateEnvironment does nothing in the player)
            if (probe && probe.isActiveAndEnabled && probe.mode == ReflectionProbeMode.Realtime && (MirrorQuality.Active.probeRefresh || !Application.isPlaying)) probe.RenderProbe();
        }
        // after the environment refresh above (it replaces the ambient probe with the sky's)
        ComposeAmbient(sky ? sky.Flash : 0, day);
    }

    [Tooltip("Lightning: directional fill intensity at a full flash.")] public float flashLight = 2.6f;
    [Tooltip("Lightning: flat ambient added at a full flash (linear, scaled down by daylight).")] public float flashAmbient = 0.55f;
    SphericalHarmonicsL2 skyProbe, lastSetProbe; bool probeInit, probeModified;
    /// <summary>Ambient = the sky's probe (Unity's, refreshed by DynamicGI.UpdateEnvironment) + a lightning flash
    /// (a flat bluish ambient so walls the fill light misses still show for a moment; strong at night, little by day). The sky's
    /// probe is re-taken whenever Unity replaced the one set here.</summary>
    void ComposeAmbient(float flash, float day)
    {
        var cur = RenderSettings.ambientProbe;
        if (!probeInit || !probeModified || cur != lastSetProbe) { skyProbe = cur; probeInit = true; }
        bool flashOn = flash > 0.03f;
        if (!flashOn)
        {
            if (probeModified) { RenderSettings.ambientProbe = skyProbe; probeModified = false; }
            return;
        }
        var sh = skyProbe;
        if (flashOn) sh.AddAmbientLight(new Color(0.62f, 0.68f, 0.85f) * (flashAmbient * Mathf.Min(1.3f, flash) * Mathf.Lerp(1f, 0.25f, day)));
        RenderSettings.ambientProbe = sh; lastSetProbe = sh; probeModified = true;
    }

    /// <summary>Tests: a planets table to use instead of MirrorReader's (null = the reader's).</summary>
    public MirrorPlanet[] planetOverride; public int planetOverrideCount;
    /// <summary>The planets table for this frame and the index of the sun in it (-1 = none / not trusted). The table is trusted
    /// only when the header sunDirection matches one of its planets (the strongest one); a forced hour
    /// (DF64_UNITY_MIRROR_HOUR) moves only the header sun, so the derivation is kept then.</summary>
    int PickPlanets(Vector3 headerToWorld, out MirrorPlanet[] table, out int count)
    {
        var r = MirrorReader.Instance;
        table = planetOverride ?? (r ? r.Planets : null);
        count = planetOverride != null ? Mathf.Min(planetOverrideCount > 0 ? planetOverrideCount : planetOverride.Length, planetOverride.Length) : r ? r.PlanetCount : 0;
        if (table == null || count <= 0) { count = 0; return -1; }
        bool matches = false; int sunIdx = -1;
        for (int k = 0; k < count; k++)
        {
            var p = table[k];
            if (!p.Valid) continue;
            var d = new Vector3(p.dirX, p.dirY, p.dirZ).normalized;
            if (Vector3.Dot(d, -headerToWorld) > 0.97f) matches = true;
            if (sunIdx < 0 && p.IsSun) sunIdx = k;
        }
        if (!matches) { count = 0; return -1; }
        return sunIdx;
    }

    void UpdateFogDome(Transform follow, Color fogCol)
    {
        if (!fogDome || !follow) return;
        var cam = follow.GetComponent<Camera>();
        float far = cam ? cam.farClipPlane : 4000;
        // distance at which the scene is fully fogged (linear: fogEnd; exponential: ~99%)
        float full = !RenderSettings.fog ? float.MaxValue
                   : RenderSettings.fogMode == FogMode.Linear ? RenderSettings.fogEndDistance
                   : RenderSettings.fogMode == FogMode.Exponential ? 4.6f / Mathf.Max(1e-6f, RenderSettings.fogDensity)
                   : 2.15f / Mathf.Max(1e-6f, RenderSettings.fogDensity);
        float k = Mathf.Clamp01(Mathf.InverseLerp(far * 1.2f, far * 0.2f, full)); // 0 = horizon not fogged, 1 = dense fog
        bool on = horizonFog && !ExternalSky && k > 0.01f;
        if (fogDome.activeSelf != on) fogDome.SetActive(on);
        if (!on) return;
        float r = far * 0.92f;
        fogDome.transform.SetPositionAndRotation(follow.position, Quaternion.identity);
        fogDome.transform.localScale = Vector3.one * (2 * r);
        fogDomeMat.SetColor("_FogColor", fogCol);
        fogDomeMat.SetFloat("_Strength", Mathf.Clamp01(k * 1.5f));
        fogDomeMat.SetFloat("_Height", Mathf.Lerp(0.04f, 0.5f, k * k));
    }

    void SetFx(WeatherFx fx, float k, Transform follow)
    {
        if (fx == null) return;
        if (follow) fx.go.transform.SetPositionAndRotation(follow.position, Quaternion.identity);
        bool on = k > 0.01f;
        if (on != fx.go.activeSelf) fx.go.SetActive(on);
        if (!on || Mathf.Abs(k - fx.intensity) < 0.01f) return;
        fx.intensity = k;
        for (int i = 0; i < fx.systems.Count; i++) { var em = fx.systems[i].emission; em.rateOverTimeMultiplier = fx.baseRates[i] * k; }
    }

    /// <summary>Edit-mode capture helper: advance the weather particles so a single render shows them.</summary>
    public void SimulateWeather(float seconds)
    {
        foreach (var fx in new[] { rain, snow })
            if (fx != null && fx.go.activeSelf)
                foreach (var ps in fx.systems) ps.Simulate(seconds, false, true, false);
    }
}
