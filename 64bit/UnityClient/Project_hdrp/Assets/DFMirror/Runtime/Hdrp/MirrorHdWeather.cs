// HDRP weather bridge (2026-10-30 HDRP client). The URP client's MirrorEnviro feeds Enviro; in HDRP the same server-driven
// weather drives HDRP's own volumetric clouds and fog (MirrorHd) and the client's own precipitation:
//  - Region (MirrorRegions, same rules and DFMirrorVisuals.ini keys as URP): Niflheim = blizzard (snow + storm floors), snow
//    ground turns rain into snow.
//  - Blizzard: hard-to-see fog with gust pulses (mean free path ~150..55 m), heavy wind-driven snow.
//  - Rain storms: heavier rain slanted by the wind with gusts, murkier fog.
//  - HDRP pass 6 (owner: "it shouldn't be spawning with the character, it should just be part of the living breathing world";
//    "all these visuals should be seen as far as the rest of the player's view distance"): rain, snow, spindrift, snow mist,
//    rain mist and spray are world-anchored fields (MirrorWorldFx): born at world points weighted by their OWN cell's region
//    (Niflheim's blizzard stops at its shore, the cold land's rain is snow, Niflheim never rains), on the terrain under them,
//    stationary as the player runs; near = full detail, far = curtains of rain / snow (flipbook sheets) and large mist to the
//    view distance; on the ground the GroundFx layer (MirrorHdGroundFx) blows snow over every snow slope and wets the ground.
//    Gaia's camera-following rain / snow emitters are off in HDRP.
// Everything here is HDRP-only at runtime (MirrorHd.On); MirrorVisuals.Install adds it.
using System;
using System.Collections.Generic;
using UnityEngine;

[DefaultExecutionOrder(-700)]   // after MirrorEnvironment (-800)
public class MirrorHdWeather : MonoBehaviour
{
    public static MirrorHdWeather Instance { get; private set; }
    public RegionSample Region { get; private set; }
    public float Blizzard { get; private set; }
    public float Wind { get; private set; }
    public Vector3 WindDir { get; private set; } = new Vector3(0.92f, 0, 0.39f);
    public bool Covered { get; private set; }
    public string State { get; private set; } = "-";

    MirrorEnvironment env;
    float blizzSmooth, coldSmooth, baseStrikes = -1;
    double lastX = double.NaN, lastZ;
    float baseRainScale = 1, baseSnowScale = 1;
    readonly Dictionary<ParticleSystem, Vector3> baseLocal = new Dictionary<ParticleSystem, Vector3>();
    readonly Dictionary<ParticleSystem, Vector2> baseStretch = new Dictionary<ParticleSystem, Vector2>();

    void Awake()
    {
        Instance = this;
        env = GetComponent<MirrorEnvironment>();
        if (env) { baseRainScale = env.rainRateScale; baseSnowScale = env.snowRateScale; }
        Debug.Log("[DFMirror] HDRP weather: volumetric clouds + fog, region weather " + MirrorVisualSettings.On("region_weather"));
    }

    void OnDestroy()
    {
        MirrorEnvironment.RegionSnow = 0; MirrorEnvironment.RegionStorm = 0; MirrorEnvironment.ColdRegion = 0; MirrorEnvironment.FogDistanceMul = 1;
        MirrorHd.WeatherFogMfp = float.MaxValue; MirrorHd.WeatherFogHeight = 0; MirrorHd.WeatherBlizzard = 0;
        groundFx?.Destroy();
        if (Instance == this) Instance = null;
    }

    void Update()
    {
        var r = MirrorReader.Instance;
        if (!env || !(r && r.HasFrame && r.Current.InWorld)) return;
        var h = r.Current;
        var cam = Camera.main;
        if (double.IsNaN(lastX) || Math.Abs(h.camX - lastX) + Math.Abs(h.camZ - lastZ) > 8)
        { Region = MirrorRegions.Sample(h.camX, h.camZ); lastX = h.camX; lastZ = h.camZ; }
        var reg = Region;
        float dt = Time.unscaledDeltaTime;
        bool regionOn = MirrorVisualSettings.On("region_weather");
        float blizzWant = regionOn ? MirrorWorldCells.NiflheimShare(reg.niflheim) * Mathf.Clamp01(MirrorVisualSettings.Float("niflheim_blizzard", 1f)) : 0;
        float coldWant = regionOn && MirrorVisualSettings.On("cold_rain_to_snow") ? Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.35f, 0.75f, reg.snow)) : 0;
        float k = 1 - Mathf.Exp(-dt / 3f);
        blizzSmooth += (blizzWant - blizzSmooth) * k; coldSmooth += (coldWant - coldSmooth) * k;
        MirrorEnvironment.RegionSnow = blizzSmooth;
        MirrorEnvironment.RegionStorm = blizzSmooth * 0.9f;
        MirrorEnvironment.ColdRegion = Mathf.Max(coldSmooth, blizzSmooth);
        // owner's rule (2026-10-30): Niflheim has ONE weather, a blizzard 24/7 through every server weather stage; never a thunder
        // storm there - no lightning on the island (strikes fade out with the blizzard share at the border); the wind stays strong
        var skyL = env.Sky;
        if (skyL) { if (baseStrikes < 0) baseStrikes = skyL.strikesPerMinute; skyL.strikesPerMinute = baseStrikes * Mathf.Clamp01(1f - blizzSmooth * 1.5f); }

        Covered = env.Underground > 0.5f || UnderTerrain(cam) || MirrorHd.Covered > 0.5f;
        float storm = env.StormI, rain = env.RainI, snow = env.SnowI, cold = MirrorEnvironment.ColdRegion;
        Blizzard = Mathf.Clamp01(Mathf.Max(blizzSmooth, storm * cold));
        float wStorm = storm * (1 - cold);
        bool windOn = MirrorVisualSettings.On("wind");
        Wind = windOn ? Mathf.Clamp01(Mathf.Max(0.12f + 0.25f * rain + 0.2f * snow + 0.75f * wStorm, Blizzard)) : 0.05f;
        var sky = env.Sky; var wd = sky ? sky.windDir.normalized : new Vector2(0.92f, 0.39f);
        WindDir = new Vector3(wd.x, 0, wd.y);
        MirrorHd.WindStrength = Mathf.Lerp(0.2f, 0.75f, Wind);

        // fog: blizzard near whiteout (fog everywhere, not only the valleys); storms murky; rain a little
        float bl = Mathf.SmoothStep(0, 1, Blizzard);
        float mfp = float.MaxValue;
        // blizzard: hard to see far, not a full whiteout; gust pulses cut the visibility for a few seconds
        float gustB = Mathf.Clamp01(Mathf.PerlinNoise(Time.time * 0.22f, 1.3f) * 1.3f - 0.15f);
        if (bl > 0.01f) mfp = Mathf.Min(mfp, Mathf.Lerp(2500f, Mathf.Lerp(150f, 55f, gustB), bl));
        if (wStorm > 0.01f) mfp = Mathf.Min(mfp, Mathf.Lerp(3000f, 320f, wStorm));
        if (rain > 0.01f) mfp = Mathf.Min(mfp, Mathf.Lerp(4000f, 900f, rain));
        if (snow > 0.01f) mfp = Mathf.Min(mfp, Mathf.Lerp(4000f, 600f, snow));
        // 2026-11-01: under water the weather fog fades out with the air gate (0.25 s) instead of snapping (Crest's underwater
        // look owns the view there)
        float air = MirrorAirGate.Visible;
        if (env.Underground > 0.5f || air <= 0.001f) mfp = float.MaxValue;
        else if (air < 1f && mfp < 1e6f) mfp = Mathf.Min(1e7f, mfp / air);
        MirrorHd.WeatherFogMfp = mfp;
        MirrorHd.WeatherFogHeight = Mathf.Max(bl, 0.35f * wStorm) * air;
        MirrorHd.WeatherBlizzard = bl * air;
        MirrorEnvironment.FogDistanceMul = Mathf.Lerp(1f, 0.3f, bl * air);   // transparents' Unity fog follows

        // precipitation (HDRP pass 6): world-anchored fields; Gaia's camera-following emitters stay off
        bool world = MirrorFx.OnOr("world_precip", true);
        env.rainRateScale = world || Covered ? 0 : baseRainScale * (1 + 2.2f * wStorm);
        env.snowRateScale = world || Covered ? 0 : baseSnowScale * (1 + 5f * bl);
        if (!rainSwapped && env.RainFx) { rainSwapped = true; HdPrecipMaterials(env.RainFx, false); }
        if (!snowSwapped && env.SnowFx) { snowSwapped = true; HdPrecipMaterials(env.SnowFx, true); }
        ShaftFog(cam, Mathf.Clamp01(rain + snow + wStorm));
        RawWeather(h, dt);
        DriveWorld(cam, h.CameraUnderwater, gustB, mfp);
        MirrorHd.WeatherExposure = (0.9f * bl + 0.45f * wStorm) * air;   // HDRP pass 3: +2 EV blew a full-cloud blizzard (server rain stage on Niflheim) out to pure white
        State = $"world precip: rain {Cnt(rainNear)}+{Cnt(rainVeil)} veils, snow {Cnt(snowNear)}+{Cnt(snowVeil)} veils, drift {Cnt(drift)}, snow mist {Cnt(snowMist)}, rain mist {Cnt(rainMist)}, spray {Cnt(spray)}; {(groundFx != null ? groundFx.State : "-")}; blizzard {Blizzard:F2} storm {wStorm:F2} rain {rain:F2} snow {snow:F2} wind {Wind:F2} covered {Covered} fog mfp {(mfp > 1e6f ? -1 : mfp):F0}; clouds {MirrorHd.CloudState}";
    }


    // ------------------------------------------------------------------ light shafts (HDRP volumetric light)
    // HDRP's volumetric fog already scatters the shadowed sun, but the client's clear-day haze is far too thin to show shafts.
    // A camera-following local volumetric fog adds a light forest haze when the sun is low and the air is dry: the sun's
    // shadow map then carves real god rays through canopies, roofs and walls (any direction, on and off screen).
    UnityEngine.Rendering.HighDefinition.LocalVolumetricFog shaftFog;
    public float ShaftK { get; private set; }
    void ShaftFog(Camera cam, float precip)
    {
        string q = MirrorQuality.Active.name;
        bool allowed = cam && MirrorVisualSettings.On("light_shafts") && q != "low" && q != "medium" && !MirrorArgs.Has("-dfMirrorNoVolFog") && !(MirrorHd.DebugFlags != null && MirrorHd.DebugFlags.Contains("+noshaftfog"));
        float k = 0;
        if (allowed)
        {
            var atm = MirrorAtmosphere.Instance;
            float forest = atm && atm.Region.valid ? atm.Region.forest : 0.3f;
            float elev = env.SunElevation;   // sin of the sun's elevation
            float low = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.8f, 0.12f, elev)) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(-0.02f, 0.06f, elev));
            float dry = Mathf.Clamp01(1 - precip * 2f) * Mathf.Clamp01(1 - env.LastOvercast * 1.3f) * (1 - Blizzard);
            k = Mathf.Clamp(MirrorVisualSettings.Float("light_shafts_strength", 1f), 0, 3) * dry * (0.5f + 0.5f * low) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.3f, 0.75f, forest));   // forests only
            if (Covered || env.Underground > 0.5f) k = 0;
            k *= MirrorAirGate.Visible;   // 2026-11-01: no forest light-shaft haze under water
        }
        ShaftK = k;
        // the one sun scatters more in the volumetric fog while shafts are wanted (light through the canopy reads as rays)
        var sunHd = env.sun ? env.sun.GetComponent<UnityEngine.Rendering.HighDefinition.HDAdditionalLightData>() : null;
        if (sunHd) sunHd.volumetricDimmer = Mathf.Lerp(1f, 3.5f, Mathf.Clamp01(k)) * MirrorHd.SunShaftK;   // lamps pass: little sun in-scatter underground
        if (k < 0.02f) { if (shaftFog && shaftFog.gameObject.activeSelf) shaftFog.gameObject.SetActive(false); return; }
        if (!shaftFog)
        {
            var go = new GameObject("DFMirror HDRP light-shaft haze (runtime)"); go.transform.SetParent(transform, false);
            shaftFog = go.AddComponent<UnityEngine.Rendering.HighDefinition.LocalVolumetricFog>();
        }
        if (!shaftFog.gameObject.activeSelf) shaftFog.gameObject.SetActive(true);
        var p = shaftFog.parameters;
        p.size = new Vector3(180, 70, 180);
        p.positiveFade = new Vector3(0.3f, 0.45f, 0.3f); p.negativeFade = new Vector3(0.3f, 0.15f, 0.3f);
        p.meanFreePath = Mathf.Lerp(2400f, 520f, Mathf.Clamp01(k));   // thin: the contrast comes from the sun's volumetric boost + canopy shadows
        p.albedo = new Color(0.96f, 0.96f, 0.94f);
        p.distanceFadeStart = 2000; p.distanceFadeEnd = 2500;
        p.blendingMode = UnityEngine.Rendering.HighDefinition.LocalVolumetricFogBlendingMode.Additive;
        shaftFog.parameters = p;
        shaftFog.transform.position = cam.transform.position + Vector3.up * 18f;
    }

    // ------------------------------------------------------------------ rain / snow materials
    // The Gaia rain / snow prefabs were converted to HDRP/Unlit (DFMirrorHdrp.Convert): unlit colour ~1 is a few nits, so
    // under the daylight exposure the rain vanished. They get the exposure-aware ambient particle shader (lit by the sun /
    // sky illuminance like everything else): visible grey-white streaks by day, dim at night.
    bool rainSwapped, snowSwapped;
    void HdPrecipMaterials(GameObject root, bool snowy)
    {
        var refs = MirrorVisualAssets.Get(); if (!root || !refs || !refs.particleAlpha || !refs.particleAdditive) return;
        int n = 0;
        foreach (var r in root.GetComponentsInChildren<ParticleSystemRenderer>(true))
        {
            // HDRP pass 4 (owner, Angfrost load-in: a purple block haze full of red / green speckle, left standing at the load
            // spot): Gaia's "SnowFall_Far" system - 5 m sheets, 12 s life, world-space simulation (they stay where they were born)
            // whose only texture is a channel-packed noise MASK (PW_VFX_Snow_02_mask); the HDRP swap used it as the colour map, so the
            // sheets drew the mask's channels as coloured speckle. Those far sheets are never drawn in HDRP: the blizzard snow mist
            // and spindrift (DriveBlizzard) are the HDRP far snow.
            if (snowy && (r.name.IndexOf("Far", StringComparison.OrdinalIgnoreCase) >= 0 || r.name.IndexOf("Middle", StringComparison.OrdinalIgnoreCase) >= 0 || (r.sharedMaterial && r.sharedMaterial.mainTexture && r.sharedMaterial.mainTexture.name.IndexOf("mask", StringComparison.OrdinalIgnoreCase) >= 0)))
            { r.enabled = false; var psOff = r.GetComponent<ParticleSystem>(); if (psOff) { var emOff = psOff.emission; emOff.enabled = false; } Debug.Log($"[DFMirror] HDRP weather: {r.name} (far snow sheets with a mask texture) disabled"); n++; continue; }
            var mats = r.sharedMaterials; bool ch = false;
            for (int i = 0; i < mats.Length; i++)
            {
                var m = mats[i]; if (!m || !m.shader) continue;
                string sn = m.shader.name;
                // Gaia's PW_VFX_Rain / snow are built-in pipeline shaders (no HDRP pass: never drawn in HDRP); HDRP/Unlit is not
                // exposure-aware. Both get the HDRP ambient particle shader.
                bool unlit = sn == "HDRP/Unlit", builtin = !sn.StartsWith("HDRP/") && !sn.StartsWith("DFWorld/HDRP") && !sn.StartsWith("DFMirror/") && !sn.StartsWith("Shader Graphs/");
                if (!unlit && !builtin) continue;
                bool add = unlit ? m.HasProperty("_BlendMode") && Mathf.RoundToInt(m.GetFloat("_BlendMode")) == 1 : !snowy;
                var nm = new Material(add ? refs.particleAdditive : refs.particleAlpha) { name = m.name + " (HDRP lux)" };
                Texture t = null;
                foreach (var tp in m.GetTexturePropertyNames()) { var tx = m.GetTexture(tp); if (tx) { t = tx; break; } }
                if (t) nm.SetTexture("_MainTex", t);
                var c = m.HasProperty("_UnlitColor") ? m.GetColor("_UnlitColor") : m.HasProperty("_TintColor") ? m.GetColor("_TintColor") * 2f : m.HasProperty("_Color") ? m.GetColor("_Color") : Color.white;
                float lum = Mathf.Max(0.6f, Mathf.Max(c.r, Mathf.Max(c.g, c.b)));
                nm.SetColor("_Tint", new Color(c.r / lum, c.g / lum, c.b / lum, Mathf.Clamp01(c.a * (snowy ? 1.3f : 0.75f))));
                nm.SetFloat("_SoftFade", 0.3f); if (add) nm.SetFloat("_GlowFloor", 0.03f);
                Debug.Log($"[DFMirror] HDRP weather: {r.name} material {m.name} ({sn}) -> {nm.shader.name}, texture {(t ? t.name : "none")}");
                mats[i] = nm; ch = true; n++;
            }
            if (ch) r.sharedMaterials = mats;
        }
        Debug.Log($"[DFMirror] HDRP weather: {(snowy ? "snow" : "rain")} particles -> exposure-aware HDRP particle shader ({n} materials)");
    }


    // ------------------------------------------------------------------ world-anchored precipitation (HDRP pass 6)
    MirrorFxField rainNear, rainVeil, snowNear, snowVeil, drift, snowMist, rainMist, spray; bool worldTried;
    MirrorHdGroundFx groundFx;
    float gRain, gSnow, gStorm, gWet; bool gInit;
    public float GroundWetness => gWet;
    public MirrorHdGroundFx GroundFx => groundFx;
    static int Cnt(MirrorFxField f) => f != null ? f.Count : 0;
    public IEnumerable<MirrorFxField> Fields { get { foreach (var f in new[] { rainNear, rainVeil, snowNear, snowVeil, drift, snowMist, rainMist, spray }) if (f != null) yield return f; } }

    /// <summary>The server's weather without the camera-region conversion (each world cell converts for itself), smoothed like
    /// MirrorEnvironment's (2.5 s) and gone underground.</summary>
    void RawWeather(in DFMirror.MirrorHeader h, float dt)
    {
        float above = 1 - env.Underground;
        float k = gInit ? 1 - Mathf.Exp(-dt / 2.5f) : 1; gInit = true;
        gRain += (Mathf.Clamp01(h.rain) * above - gRain) * k; gSnow += (Mathf.Clamp01(h.snow) * above - gSnow) * k; gStorm += (Mathf.Clamp01(h.storm) * above - gStorm) * k;
        // ground wetness: wets up in ~20 s of rain, dries in ~2 min (per tile: never on cold / snow land)
        float want = Mathf.Clamp01(gRain + gStorm);
        gWet += (want - gWet) * (1 - Mathf.Exp(-dt / (want > gWet ? 20f : 120f)));
    }

    /// <summary>Test hook (DFMirrorWorldFxTest): set the raw weather directly.</summary>
    public void SetRawWeather(float rainV, float snowV, float stormV, float wetV) { gRain = rainV; gSnow = snowV; gStorm = stormV; gWet = wetV; gInit = true; }

    // per cell (FxCell): the cell's own region decides rain / snow / blizzard
    public float CellBlizzard(in FxCell c) => Mathf.Clamp01(Mathf.Max(c.blizzard, gStorm * c.cold));
    public float CellRain(in FxCell c) => Mathf.Clamp01(0.5f * gRain + 0.75f * gStorm) * (1 - Mathf.Clamp01(c.cold));   // Niflheim: cold = 1 -> never rain
    public float CellSnow(in FxCell c) => Mathf.Clamp01(Mathf.Max(Mathf.Max(gSnow, Mathf.Max(gRain, gStorm) * c.cold, c.blizzard), RegionSnow(c))) * (1 + 2f * CellBlizzard(c));
    /// <summary>HDRP pass 8: steady light-to-moderate snowfall over the dwarf lands, whatever the server weather (never where it
    /// rains on warm ground, none of Niflheim's blizzard: the blizzard factor of CellSnow stays 0 there). dwarf_snowfall /
    /// dwarf_snowfall_strength (0..1 of the weather's full snowfall; default 0.5).</summary>
    float regionSnowK = -1;
    public float RegionSnow(in FxCell c) => regionSnowK <= 0 ? 0 : regionSnowK * c.dwarf * (1 - c.blizzard) * (1 - Mathf.Clamp01(Mathf.Max(gRain, gStorm) * (1 - c.cold)));
    public float CellRainMist(in FxCell c) => Mathf.Clamp01(0.3f * gRain + gStorm) * (1 - Mathf.Clamp01(c.cold * 1.5f));

    static Gradient Grad(float fadeIn, float fadeOut)
    {
        var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) },
                  new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, fadeIn), new GradientAlphaKey(1, fadeOut), new GradientAlphaKey(0, 1) });
        return g;
    }
    static void Stretch(MirrorFxField f, float velocityScale, float lengthScale, float maxSize)
    {
        if (f == null || !f.pr) return;
        f.pr.renderMode = ParticleSystemRenderMode.Stretch; f.pr.velocityScale = velocityScale; f.pr.lengthScale = lengthScale; f.pr.cameraVelocityScale = 0; f.pr.maxParticleSize = maxSize;
    }
    static void Noise(MirrorFxField f, float strength, float freq)
    {
        if (f == null || !f.ps) return;
        var n = f.ps.noise; n.enabled = true; n.strength = strength; n.frequency = freq; n.scrollSpeed = 0.8f; n.quality = ParticleSystemNoiseQuality.Medium; n.octaveCount = 2;
    }

    void BuildWorld()
    {
        worldTried = true;
        var refs = MirrorVisualAssets.Get(); if (!refs || !refs.particleAlpha) return;
        var A = refs.particleAlpha;
        if (MirrorVisualSettings.On("hdrp_rain"))
        {
            // near: thin streaks born 8..20 m above their own ground, dying where they reach it
            rainNear = new MirrorFxField { name = "rain near", nearR = 18, farR = 34, density = 5.5f, height = MirrorFxField.HeightMode.Fall, h0 = 8, h1 = 20, fall0 = 11, fall1 = 19, life0 = 0.4f, life1 = 2.2f,
                size0 = 0.006f, size1 = 0.014f, maxParticles = 24000, maxEmitPerFrame = 1500, randomRotation = false, alphaJitter = 0.7f, checkDownwind = true, weight = c => CellRain(c) }
                .Build(transform, MirrorFx.Mat(A, "dfm rain near", MirrorFxTextures.Streak, 0.2f), Grad(0.06f, 0.97f));
            Stretch(rainNear, 0.045f, 1f, 0.0035f);
            // far: rain curtains (falling-streak flipbook sheets standing on the ground) from ~15 m out to the view distance
            rainVeil = new MirrorFxField { name = "rain veils", innerR = 14, innerFull = 40, nearR = 600, farR = 6000, sizeGrowStart = 120, sizeGrowFar = 3.5f, density = 1f / 1100f,
                aspect = 2.6f, liftBySize = 0.42f, h0 = 0, h1 = 0, life0 = 5, life1 = 9, size0 = 7, size1 = 13, maxParticles = 5000, maxEmitPerFrame = 400, upwindLead = 0.3f, randomRotation = false, alphaJitter = 0.4f, checkDownwind = true,
                weight = c => CellRain(c) }.Build(transform, MirrorFx.Mat(A, "dfm rain veil", MirrorFxTextures.RainVeil, 3f), Grad(0.25f, 0.75f));
            MirrorFx.Flipbook(rainVeil.ps, 4, 6); rainVeil.pr.maxParticleSize = 0.6f;
        }
        // snow: near flakes through a 0.5..20 m band (round when calm, blizzard streaks in the wind) + far snow curtains
        snowNear = new MirrorFxField { name = "snow near", nearR = 22, farR = 42, density = 1.1f, wMax = 3f, height = MirrorFxField.HeightMode.Fall, h0 = 0.5f, h1 = 20, fall0 = 0.8f, fall1 = 1.6f, life0 = 2, life1 = 14,
            size0 = 0.018f, size1 = 0.04f, maxParticles = 14000, maxEmitPerFrame = 1200, alphaJitter = 0.5f, weight = c => CellSnow(c) }
            .Build(transform, MirrorFx.Mat(A, "dfm snow near", MirrorFxTextures.Dot, 0.3f), Grad(0.1f, 0.9f));
        Stretch(snowNear, 0.015f, 1f, 0.012f);
        snowVeil = new MirrorFxField { name = "snow veils", innerR = 16, innerFull = 45, nearR = 600, farR = 6000, sizeGrowStart = 120, sizeGrowFar = 3.5f, density = 1f / 1300f, wMax = 3f,
            aspect = 2.2f, liftBySize = 0.42f, life0 = 6, life1 = 10, size0 = 8, size1 = 15, maxParticles = 6000, maxEmitPerFrame = 400, upwindLead = 0.3f, randomRotation = false, alphaJitter = 0.4f,
            weight = c => CellSnow(c) }.Build(transform, MirrorFx.Mat(A, "dfm snow veil", MirrorFxTextures.SnowVeil, 3f), Grad(0.25f, 0.75f));
        MirrorFx.Flipbook(snowVeil.ps, 4, 2); snowVeil.pr.maxParticleSize = 0.6f;
        if (MirrorVisualSettings.On("blizzard_ground_drift"))
        {
            // spindrift: low sheets re-seated on the terrain every frame; owner: too intense -> ~45 % of pass 4's coverage
            drift = new MirrorFxField { name = "spindrift", nearR = 40, farR = 75, density = 0.10f, wMax = 1f, h0 = 0.15f, h1 = 0.6f, life0 = 1.5f, life1 = 3f, size0 = 0.5f, size1 = 1.3f,
                groundFollow = true, hover0 = 0.15f, hover1 = 0.6f, maxParticles = 3000, maxEmitPerFrame = 800, upwindLead = 0.5f,
                weight = c => CellBlizzard(c) }.Build(transform, MirrorFx.Mat(A, "dfm spindrift", MirrorFxTextures.PuffStretched, 1.2f));
            Stretch(drift, 0.12f, 1.5f, 0.5f);
        }
        if (MirrorVisualSettings.On("blizzard_snow_mist"))
        {
            snowMist = new MirrorFxField { name = "snow mist", nearR = 110, farR = 450, sizeGrowStart = 60, sizeGrowFar = 3.5f, density = 0.018f, h0 = 2, h1 = 14, life0 = 3.5f, life1 = 6f,
                size0 = 8, size1 = 18, maxParticles = 2600, maxEmitPerFrame = 500, upwindLead = 0.5f, weight = c => CellBlizzard(c) }
                .Build(transform, MirrorFx.Mat(A, "dfm snow mist", MirrorFxTextures.Puff, 5f));
            Stretch(snowMist, 0.3f, 1f, 0.5f); Noise(snowMist, 4.5f, 0.12f);
        }
        if (MirrorVisualSettings.On("rain_mist_hdrp"))
        {
            rainMist = new MirrorFxField { name = "rain mist", nearR = 100, farR = 380, sizeGrowStart = 60, sizeGrowFar = 3f, density = 0.012f, h0 = 1, h1 = 8, life0 = 4f, life1 = 6.5f,
                size0 = 7, size1 = 16, maxParticles = 1800, maxEmitPerFrame = 400, upwindLead = 0.5f, checkDownwind = true, weight = c => CellRainMist(c) }
                .Build(transform, MirrorFx.Mat(A, "dfm rain mist", MirrorFxTextures.Puff, 5f));
            Stretch(rainMist, 0.25f, 1f, 0.5f); Noise(rainMist, 3.5f, 0.1f);
            spray = new MirrorFxField { name = "rain spray", nearR = 30, farR = 55, density = 0.12f, h0 = 0.2f, h1 = 0.9f, life0 = 1.8f, life1 = 3.2f, size0 = 0.8f, size1 = 2.2f,
                groundFollow = true, hover0 = 0.2f, hover1 = 0.9f, maxParticles = 1600, maxEmitPerFrame = 500, upwindLead = 0.5f, checkDownwind = true, weight = c => CellRainMist(c) }
                .Build(transform, MirrorFx.Mat(A, "dfm rain spray", MirrorFxTextures.PuffStretched, 1.2f));
            Stretch(spray, 0.12f, 1.5f, 0.4f);
        }
        var names = new List<string>(); foreach (var f in Fields) names.Add(f.name);
        Debug.Log("[DFMirror] HDRP weather: world-anchored precipitation fields (" + string.Join(", ", names) + ")");
    }

    /// <summary>Drive every precipitation field and the ground layer (also called by DFMirrorWorldFxTest with a fixed wind).</summary>
    public void DriveWorld(Camera cam, bool underwater, float gust, float mfp)
    {
        if (!worldTried) BuildWorld();
        if (groundFx == null) groundFx = new MirrorHdGroundFx();
        if (!cam) return;
        bool world = MirrorFx.OnOr("world_precip", true);
        regionSnowK = MirrorFx.OnOr("dwarf_snowfall", true) ? Mathf.Clamp01(MirrorVisualSettings.Float("dwarf_snowfall_strength", 0.5f)) : 0;
        float off = world && !underwater && (!env || env.Underground < 0.5f) ? 1f : 0f;
        float offGround = off * MirrorAirGate.Visible;   // the fields fade through MirrorFxField.Tick; the ground layer here
        float t = Time.time;
        // the view distance, but no particles where the weather fog hides them anyway (~4 mean free paths = 98 % extinction)
        var ctx = MirrorFx.Context(cam, Vector3.zero);
        if (mfp < 1e6f) ctx.viewDistance = Mathf.Min(ctx.viewDistance, Mathf.Max(250f, mfp * 4f));
        bool windOn = MirrorVisualSettings.On("wind");
        float g = MirrorVisualSettings.On("rain_gusts") ? Mathf.Clamp(0.6f + 0.75f * Mathf.PerlinNoise(t * 0.32f, 3.7f) + 0.25f * (Mathf.PerlinNoise(t * 1.9f, 9.1f) - 0.5f), 0.45f, 1.4f) : 1f;
        float slant = windOn ? MirrorVisualSettings.Float("rain_slant_degrees", 28f) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.15f, 0.9f, Wind)) * g : 0;
        float hz = 15f * Mathf.Tan(slant * Mathf.Deg2Rad);
        var c = ctx;
        // rain under a roof / in a cave mouth: none within a few metres of the viewer (it still falls outside)
        float inner = Covered ? 7f : 0f;
        if (rainNear != null)
        {
            rainNear.innerR = inner; rainNear.innerFull = inner * 1.8f;
            rainNear.size1 = Mathf.Lerp(0.011f, 0.016f, gStorm);
            c.wind = WindDir * hz; rainNear.Tick(c, off, new Color(0.90f, 0.92f, 0.96f, 0.34f));
            c.wind = WindDir * hz * 0.6f; rainVeil?.Tick(c, off, new Color(0.86f, 0.89f, 0.93f, Mathf.Lerp(0.10f, 0.16f, gStorm)));
        }
        float ws = windOn ? Mathf.Lerp(0.5f, 1f, Wind) * Wind : 0;
        float snowWind = Mathf.Lerp(10f, 22f, Blizzard) * ws * g;
        if (snowNear != null)
        {
            snowNear.innerR = inner; snowNear.innerFull = inner * 1.8f;
            snowNear.life1 = Mathf.Clamp(70f / Mathf.Max(1f, snowWind), 2.5f, 14f);   // blizzard flakes fly ~70 m, not 300 m, before they die
            c.wind = WindDir * snowWind; snowNear.Tick(c, off, new Color(0.97f, 0.98f, 1f, 0.85f), -Blizzard * 2f);
            c.wind = WindDir * snowWind * 0.7f; snowVeil?.Tick(c, off, new Color(0.95f, 0.96f, 0.98f, Mathf.Lerp(0.08f, 0.18f, Blizzard)));
        }
        float speed = Mathf.Lerp(9f, 24f, Wind) * Mathf.Lerp(0.75f, 1.35f, gust);
        c.wind = WindDir * speed;
        drift?.Tick(c, off, new Color(0.97f, 0.98f, 1f, 0.18f * Mathf.Lerp(0.8f, 1.15f, gust)));
        snowMist?.Tick(c, off, new Color(0.97f, 0.98f, 1f, Mathf.Lerp(0.035f, 0.085f, gust)), -0.3f);
        float rs = Mathf.Lerp(4f, 16f, Wind) * Mathf.Lerp(0.7f, 1.4f, gust);
        c.wind = WindDir * rs;
        rainMist?.Tick(c, off, new Color(0.78f, 0.80f, 0.84f, Mathf.Lerp(0.03f, 0.075f, gust)), -0.2f);
        spray?.Tick(c, off, new Color(0.78f, 0.80f, 0.84f, 0.14f), 0.1f);

        // the ground itself: blowing snow over every snow slope (per tile: Niflheim, storms over cold land, strong wind over snow), wet ground
        float windDrift = (Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.35f, 0.8f, Wind)) * 0.55f + gSnow * Wind * 0.35f) * offGround;
        groundFx.Draw(cam, windDrift, offGround, gStorm * offGround, MirrorVisualSettings.On("wet_surfaces") ? gWet * offGround * Mathf.Clamp(MirrorVisualSettings.Float("wet_strength", 1f), 0, 1.5f) : 0,
            Wind, WindDir, gust, Time.deltaTime, Covered);
    }

    /// <summary>Test hook: wind for DriveWorld without a server frame.</summary>
    public void SetTestWind(float wind, Vector3 dir, float blizzard) { Wind = wind; WindDir = dir.normalized; Blizzard = blizzard; }

    // ------------------------------------------------------------------ shared particle helpers (MirrorAtmosphere uses them too)
    public static Texture2D MakePuff(int n, float stretchY)
    {
        var t = new Texture2D(n, n, TextureFormat.RGBA32, true) { name = "dfm soft puff", wrapMode = TextureWrapMode.Clamp };
        var px = new Color32[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
            {
                float u = (x + 0.5f) / n, v = (y + 0.5f) / n, dx = (u * 2 - 1), dy = (v * 2 - 1) * stretchY, r = Mathf.Sqrt(dx * dx + dy * dy);
                float noise = 0, amp = 0.5f, f = 3;
                for (int o = 0; o < 4; o++) { noise += Mathf.PerlinNoise(u * f + 5.3f * o, v * f * stretchY + 2.1f * o) * amp; amp *= 0.5f; f *= 2; }
                float a = Mathf.Clamp01(1 - r); a = a * a * (3 - 2 * a) * Mathf.Clamp01(noise * 1.7f - 0.2f);
                px[y * n + x] = new Color32(255, 255, 255, (byte)(a * 255));
            }
        t.SetPixels32(px); t.Apply(true, true); return t;
    }
    public static ParticleSystem MakeSystem(Transform parent, string name, Material mat, float life, Vector2 size, int max, Vector3 box, float noise, float noiseFreq, bool stretch)
    {
        var go = new GameObject(name); go.transform.SetParent(parent, false);
        var ps = go.AddComponent<ParticleSystem>(); ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = ps.main; main.loop = true; main.playOnAwake = false; main.duration = 5; main.startLifetime = new ParticleSystem.MinMaxCurve(life * 0.7f, life * 1.3f);
        main.startSpeed = 0; main.startSize = new ParticleSystem.MinMaxCurve(size.x, size.y); main.maxParticles = max; main.simulationSpace = ParticleSystemSimulationSpace.World;
        main.startRotation = new ParticleSystem.MinMaxCurve(0, Mathf.PI * 2);
        var sh = ps.shape; sh.enabled = true; sh.shapeType = ParticleSystemShapeType.Box; sh.scale = box;
        var vel = ps.velocityOverLifetime; vel.enabled = true; vel.space = ParticleSystemSimulationSpace.World; vel.x = 0; vel.y = 0; vel.z = 0;
        var n = ps.noise; n.enabled = noise > 0; n.strength = noise; n.frequency = noiseFreq; n.scrollSpeed = 0.8f; n.quality = ParticleSystemNoiseQuality.Medium; n.octaveCount = 2;
        var col = ps.colorOverLifetime; col.enabled = true; var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) }, new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 0.25f), new GradientAlphaKey(1, 0.7f), new GradientAlphaKey(0, 1) });
        col.color = g;
        var r = go.GetComponent<ParticleSystemRenderer>(); r.sharedMaterial = mat; r.shadowCastingMode = UnityEngine.Rendering.ShadowCastingMode.Off; r.receiveShadows = false;
        if (stretch) { r.renderMode = ParticleSystemRenderMode.Stretch; r.velocityScale = 0.12f; r.lengthScale = 1.5f; r.cameraVelocityScale = 0; }
        else r.renderMode = ParticleSystemRenderMode.Billboard;
        r.maxParticleSize = stretch ? 0.6f : 0.9f;
        go.SetActive(false);
        MirrorAirGate.Register(r);   // 2026-11-01: air particles fade out under water
        return ps;
    }
    public static float Ground(Vector3 p)
    {
        foreach (var t in Terrain.activeTerrains)
        {
            if (!t || !t.terrainData) continue;
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x < tp.x || p.x > tp.x + size.x || p.z < tp.z || p.z > tp.z + size.z) continue;
            return t.SampleHeight(p) + tp.y;
        }
        return p.y - 1.7f;
    }

    static bool UnderTerrain(Camera cam)
    {
        if (!cam) return false;
        var p = cam.transform.position;
        foreach (var t in Terrain.activeTerrains)
        {
            if (!t || !t.terrainData) continue;
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x < tp.x || p.x > tp.x + size.x || p.z < tp.z || p.z > tp.z + size.z) continue;
            return p.y < t.SampleHeight(p) + tp.y - 1.5f;
        }
        return false;
    }
}
