// HDRP path of the mirror (2026-10-28 HDRP player port, Project_hdrp). Everything HDRP-specific lives behind DF_HDRP (the
// scripting define of Project_hdrp) so the same DFMirror code compiles in the URP game project; MirrorHd.On is the runtime
// check (false in URP builds, false in an HDRP project whose active pipeline is not HDRP).
//  * Units: URP light intensities (sun 2.0 by day, moon ~0.37) -> lux (sun 100,000 lux, full moon 0.3 lux); point lights
//    (flames, spell lights) -> candela with the same URP->lux factor of the current time of day (LightScale), so their
//    brightness relative to the sun / moon is what URP showed.
//  * One runtime global volume (priority 100) on top of the scene's DF_HDRP_Day profile: the DFMirror sky as HDRP sky
//    (DFMirrorHdSky: clouds, sun disc, moons, stars, lightning; also the ambient probe + reflections), exposure (auto by day,
//    fixed dark night, opens a little in caves / dungeons), the client's fog distances as HDRP fog (sky colour), shadow
//    distance <= the far plane, and an indirect-light controller for caves.
//  * Caves: Covered (0..1) = the camera is under Darkfall's top surface (a terrain hole with the terrain surface above it, or
//    a cavern tile's top-surface map, Resources/DFMirrorCoverMap.bytes): the sky's ambient / reflections / fog in-scatter are
//    dimmed there, so a covered cavern is lit by what reaches it (sun only through openings, via shadows) instead of the sky.
using System;
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.Rendering;
#if DF_HDRP
using UnityEngine.Rendering.HighDefinition;
#endif

public static class MirrorHd
{
#if DF_HDRP
    public static bool On => GraphicsSettings.currentRenderPipeline is HDRenderPipelineAsset;
#else
    public static bool On => false;
#endif
    public const string LitShader = "DFMirror/HDLit";
    /// <summary>The base grade of the runtime volume (white balance, saturation); MirrorAtmosphere's region grade adds to it.</summary>
    public const float GradeTemperature = -7f, GradeSaturation = -10f;
    // physical scale
    public const float SunLux = 100000f, MoonLuxFull = 0.3f;
    // 2026-10-28 polish: night EV -0.25 -> -2.4 (x4.4: moonlit night dark but readable; U19 at 23:30 was nearly black)
    public const float NightSkyEV = -0.25f, NightEV = -2.4f, DayEVMin = 8.5f, DayEVMax = 14.5f, DayEVCentre = 13.3f, ExposureComp = 0.85f;   // +0.35 EV for ACES (darker mid-tones than neutral)
    public static float SunLuxPerUrp = SunLux / 2.0f, MoonLuxPerUrp = MoonLuxFull / 0.367f;
    /// <summary>URP light unit -> lux (directional) / candela (point) for the current time of day.</summary>
    public static float LightScale { get; private set; } = SunLux / 2.0f;
    /// <summary>0..1, eased: the camera is under Darkfall's top surface (cave / overhang cavern).</summary>
    public static float Covered { get; private set; }
    /// <summary>The daylight the flame / placed lights see (their day dimming): the clock's daylight outdoors, 0 in a cave
    /// (HDRP pass 7: under rock it is never "day" for a torch - placed lights used to switch off in caves by day).</summary>
    public static float Daylight { get; private set; } = 1;
    /// <summary>HDRP pass 7: 0..1 (eased) the camera is in a rock / sea-roofed cave (Covered, not a dungeon): the cave's own eye
    /// (exposure range independent of the clock), torch-scale point lights, a faint fill instead of the sky.</summary>
    public static float CaveT { get; private set; }
    /// <summary>Lamps pass (2026-11-01): 0..1 the camera is underground - a rock / sea-roofed cave (CaveT) OR a dungeon page
    /// (DFMirrorVisuals.ini underground_dungeons, default 1). Underground the lamps are the light: torch candela, the cave eye,
    /// no daylight dimming of the flames, the faint underground_ambient fill instead of the sky.</summary>
    public static float UndergroundT { get; private set; }
    /// <summary>Lamps pass: factor on the sky's brightness while the camera is in a cave (1 = outdoors).</summary>
    public static float SkyCaveDim { get; private set; } = 1f;
    /// <summary>Lamps pass: factor on the sun's volumetric in-scatter (MirrorHdWeather applies it). Under rock the sun through a
    /// roof opening drew a blown-out white column under the cave eye; DFMirrorVisuals.ini underground_sun_shaft = the share kept.</summary>
    public static float SunShaftK => Mathf.Lerp(1f, Mathf.Clamp(MirrorVisualSettings.Float("underground_sun_shaft", 0.06f), 0f, 1f), UndergroundT);
    /// <summary>DFMirrorVisuals.ini underground_ambient: the fill left underground, as a share of the cave eye's mid-grey
    /// (0.04 = ~-4.5 EV near the player: unlit rock stays dark, shapes just readable; the same at every hour).</summary>
    public static float UndergroundAmbient => Mathf.Clamp(MirrorVisualSettings.Float("underground_ambient", 0.04f), 0f, 1f);
    /// <summary>The cave eye (EV100): auto exposure between these, whatever the hour (DFMirrorVisuals.ini cave_brightness_ev shifts both).</summary>
    public const float CaveEVMin = 2.0f, CaveEVMax = 7.5f, CaveEVCentre = 3.5f;
    /// <summary>Torch / flame candela per URP unit in a cave (outdoors: the time-of-day scale capped at 1200). A fire of range 10 m
    /// (URP 4.8) = 168 cd: lit to ~+2 EV at 3 m, mid-grey at ~6 m, ~-2 EV at 12 m under the cave eye.</summary>
    public const float CaveCandelaPerUrp = 35f;
    /// <summary>Faint sky fill left in a cave, relative to the cave eye's mid-grey (bounce from the openings); the sun through a
    /// sea-roofed cavern's roof, same scale.</summary>
    public const float CaveSkyFill = 0.15f, CaveSunFill = 0.5f;
    /// <summary>Flame-sheet brightness parameter in a cave (MirrorHdFlames.SetBrightness 0 = night 2.2 nits .. 1 = day): ~25 nits,
    /// ~+6 EV over the cave eye's mid-grey.</summary>
    public const float CaveFlameT = 0.28f;
    /// <summary>The EV the sky (and so its ambient) is authored for this frame (night -0.25 .. day 13.3).</summary>
    public static float SkyEV { get; private set; } = DayEVCentre;
    /// <summary>One-line state for the live env log (cave, exposure, probe).</summary>
    public static string LightState { get; private set; } = "-";

    /// <summary>Called by MirrorEnvironment each frame. HDRP pass 6: the intensity is already in lux (MirrorLighting decided the
    /// lamp, its lux and colour); this only sets the unit and the HDRP extras.</summary>
    public static void ApplySun(Light sun, bool sunLamp, float day)
    {
        if (!sun) return;
        Daylight = day * (1 - UndergroundT);   // lamps pass: dungeons too (a torch underground is never dimmed by the clock)
#if DF_HDRP
        lastSun = sun;
#endif
        LightScale = Mathf.Exp(Mathf.Lerp(Mathf.Log(MoonLuxPerUrp), Mathf.Log(SunLuxPerUrp), Mathf.SmoothStep(0, 1, day)));
#if DF_HDRP
        if (!On) return;
        sun.useColorTemperature = false;
        float lux = sun.intensity;
        if (sun.lightUnit != LightUnit.Lux) sun.lightUnit = LightUnit.Lux;
        sun.intensity = lux;
        // polish: under a sea-roofed cavern (no rock above to shadow it) only a little sun / moon light reaches the floor
        // HDRP pass 7: "a little" in the cave eye's units (x0.1 of the day sun = 10,000 lux blew out under the cave exposure):
        // x(0.5 x 2^(cave EV - sky EV)) = ~56 lux of the noon sun, x0.1 as before at night (the moon is far below it anyway)
        // lamps pass: DFMirrorVisuals.ini underground_daylight (default 0.15 = ~17 lux at noon, was 0.5 = 56 lux: Shoal's halls read
        // flat-lit at noon and pitch black at night; the lamps are the light underground)
        float cavernK = Mathf.Min(0.1f, Mathf.Clamp(MirrorVisualSettings.Float("underground_daylight", 0.15f), 0f, 1f) * Mathf.Pow(2f, CaveEVCentre - SkyEV));
        sun.intensity *= Mathf.Lerp(1f, cavernK, CavernCover);
        var hd = sun.GetComponent<HDAdditionalLightData>();
        if (hd)
        {
            hd.shadowDimmer = Mathf.Clamp01(sun.shadowStrength / 0.9f);
            // contact shadows (grounding of roots / rocks / grass) on medium+; the volume decides length and distance
            bool cs = MirrorQuality.Active.name != "low" && MirrorVisualSettings.On("hdrp_contact_shadows");
            if (!hd.useContactShadow.useOverride || hd.useContactShadow.@override != cs) { hd.useContactShadow.useOverride = true; hd.useContactShadow.@override = cs; }
            MirrorGraphics.ApplySun(hd);   // Options > Graphics (HDRP) shadow quality
        }
        CloudShadows(sun, hd);
        Wind();
#endif
    }

#if DF_HDRP
    // ------------------------------------------------------------------ cloud shadows (polish 2026-10-28)
    // The DFMirror sky's drifting cloud layer (MirrorSky: noise R/G, _CloudParams coverage, _CloudOffset drift) also shades the
    // ground: a tiling cookie on the one sun/moon light made from the same noise + coverage, moved with the same drift.
    // Cloud plane ~1200 m up: the sky shader's uv = dir.xz / dir.y, noise uv = uv * 0.2 + offset -> one noise tile = 6000 m.
    const float CloudTile = 6000f;
    static Texture2D cloudCookie; static float cookieCover = -1, cookieOpacity = -1; static Color32[] cookieSrc;
    static readonly int CloudParamsId = Shader.PropertyToID("_CloudParams"), CloudOffsetId = Shader.PropertyToID("_CloudOffset");
    public static bool CloudShadowsOn = true;
    static void CloudShadows(Light sun, HDAdditionalLightData hd)
    {
        var sky = MirrorSky.Active; var m = sky ? sky.SkyMaterial : null;
        if (!hd || !m || !CloudShadowsOn || MirrorQuality.Active.name == "low" || !m.HasProperty(CloudParamsId))
        {
            if (sun.cookie) { sun.cookie = null; try { if (hd) hd.SetCookie(null); } catch (NullReferenceException) { } }   // HDRP 17: SetCookie(null) can throw on a directional light; Light.cookie = null is what counts
            return;
        }
        var cp = m.GetVector(CloudParamsId); var off = m.GetVector(CloudOffsetId);
        float cover = cp.x, opacity = cp.z;
        if (!cloudCookie || Mathf.Abs(cover - cookieCover) > 0.03f || Mathf.Abs(opacity - cookieOpacity) > 0.05f)
        {
            cookieCover = cover; cookieOpacity = opacity;
            if (cookieSrc == null) { var nz = MirrorSky.MakeNoise(256); var rt = RenderTexture.GetTemporary(256, 256, 0, RenderTextureFormat.ARGB32, RenderTextureReadWrite.Linear); Graphics.Blit(nz, rt); var prev = RenderTexture.active; RenderTexture.active = rt; var rd = new Texture2D(256, 256, TextureFormat.RGBA32, false, true); rd.ReadPixels(new Rect(0, 0, 256, 256), 0, 0); rd.Apply(); RenderTexture.active = prev; RenderTexture.ReleaseTemporary(rt); cookieSrc = rd.GetPixels32(); UnityEngine.Object.DestroyImmediate(rd); UnityEngine.Object.DestroyImmediate(nz); }
            int n = 256;
            if (!cloudCookie) cloudCookie = new Texture2D(n, n, TextureFormat.RGBA32, true) { name = "DFMirror cloud shadow cookie", wrapMode = TextureWrapMode.Repeat, filterMode = FilterMode.Bilinear };
            var src = cookieSrc; var dst = new Color32[src.Length];
            float thr = Mathf.Lerp(0.8f, 0.16f, cover), soft = Mathf.Lerp(0.16f, 0.32f, cover);
            for (int i = 0; i < src.Length; i++)
            {
                float dens = src[i].r / 255f * 0.72f + src[i].g / 255f * 0.28f;
                float a = Mathf.Clamp01((dens - thr) / soft); a = a * (2 - a);
                byte v = (byte)Mathf.RoundToInt(255f * (1f - 0.72f * a * opacity));   // thick cloud lets ~25-30 % of the sun through (the sky ambient stays)
                dst[i] = new Color32(v, v, v, 255);
            }
            cloudCookie.SetPixels32(dst); cloudCookie.Apply(true);
        }
        if (sun.cookie != cloudCookie) hd.SetCookie(cloudCookie, new Vector2(CloudTile, CloudTile));
        // cookie origin in Darkfall space = -offset * tile, minus the floating origin's shift (the cookie must not jump on a recentre)
        var sh = MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift : Vector3.zero;
        sun.transform.position = new Vector3(-off.x * CloudTile - sh.x, 0, -off.y * CloudTile - sh.z);
    }

    // ------------------------------------------------------------------ wind (polish 2026-10-28)
    // Gaia foliage / bark / grass (PW graphs, _PW_SF_WIND_ON) read _PW_WindGlobals (dir xyz, strength w) and _PW_WindGlobalsB
    // (x = max distance, y = wind time). Direction = the sky's cloud drift; strength from the weather (calm .. storm).
    static float windTime; public static float WindStrength = 0.28f;
    static readonly int WindA = Shader.PropertyToID("_PW_WindGlobals"), WindB = Shader.PropertyToID("_PW_WindGlobalsB"), TreeBendId = Shader.PropertyToID("_DFM_TreeBend");
    static void Wind()
    {
        var sky = MirrorSky.Active;
        Vector2 d = sky ? sky.windDir.normalized : new Vector2(0.92f, 0.39f);
        float s = Mathf.Clamp(WindStrength + 0.6f * Weather, 0f, 1.1f);
        windTime += Time.deltaTime * Mathf.Pow(s * 0.5f + 0.5f, 3f) * 0.1f; if (windTime > 100f) windTime -= 100f;
        Shader.SetGlobalVector(WindA, new Vector4(d.x, -0.5f, d.y, s));
        Shader.SetGlobalVector(WindB, new Vector4(4000f, windTime, 0, 0));   // camera-relative HDRP: generous distance so all near foliage moves
        // trunks bend with their foliage (DFMTreeWind.hlsl: Gaia's foliage graph + the DFMirror/HDRP/TreeBark barks): x trunk sway scale,
        // y max lean (offset / height), z barks bend, w set; zero = Gaia's own wind with rigid trunks (tree_trunk_bend 0)
        Shader.SetGlobalVector(TreeBendId, MirrorVisualSettings.On("tree_trunk_bend")
            ? new Vector4(Mathf.Clamp(MirrorVisualSettings.Float("tree_trunk_bend_strength", 1f), 0f, 2f), Mathf.Clamp(MirrorVisualSettings.Float("tree_trunk_max_lean", 0.12f), 0f, 1f), 1f, 1f)
            : Vector4.zero);
    }
    /// <summary>0..1 storm / rain (from ApplyEnvironment's overcast) for the wind.</summary>
    static float Weather;
#endif

    /// <summary>A point light (flame / spell light) at URP intensity <paramref name="urpIntensity"/>.</summary>
    public static void PointLight(Light l, float urpIntensity)
    {
#if DF_HDRP
        if (On)
        {
            // HDRP pass 3: by day the URP->lux factor (50,000) made flame lights white-hot spots on the ground; a torch is a few
            // hundred candela at most, so the point-light scale is capped (night unchanged: the moon scale is far below the cap)
            // HDRP pass 7: in a cave the flames burn at torch candela whatever the hour (the outdoor scale is 0.8 cd per unit at
            // night, 1200 by day - in a cave under its own eye that was either a glimmer or, by day, a few metres of light)
            float outdoor = Mathf.Min(LightScale, PointCandelaPerUrpMax);
            float scale = UndergroundT > 0.001f ? Mathf.Exp(Mathf.Lerp(Mathf.Log(outdoor), Mathf.Log(CaveCandelaPerUrp * CaveTorchK), UndergroundT)) : outdoor;
            l.lightUnit = LightUnit.Candela; l.useColorTemperature = false; l.intensity = urpIntensity * scale;
            // flames light the fog only a little: many torches scattering at full strength in dense night fog washed the screen out
            var hd = l.GetComponent<HDAdditionalLightData>(); if (hd && hd.volumetricDimmer > PointVolumetric) hd.volumetricDimmer = PointVolumetric;
            return;
        }
#endif
        l.intensity = urpIntensity;
    }
    /// <summary>Lamps pass: a lamp light that has its own physical intensity underground - <paramref name="urpIntensity"/> is
    /// the outdoor value (URP units, as PointLight), <paramref name="undergroundCd"/> the candela underground; the two blend in
    /// the log domain with UndergroundT (cave mouth / dungeon fade).</summary>
    public static void PointLightCandela(Light l, float urpIntensity, float undergroundCd)
    {
#if DF_HDRP
        if (On)
        {
            float outdoor = urpIntensity * Mathf.Min(LightScale, PointCandelaPerUrpMax);
            float u = UndergroundT;
            float cd = u <= 0.001f ? outdoor : u >= 0.999f ? undergroundCd
                     : Mathf.Exp(Mathf.Lerp(Mathf.Log(Mathf.Max(outdoor, 1e-4f)), Mathf.Log(Mathf.Max(undergroundCd, 1e-4f)), u));
            l.lightUnit = LightUnit.Candela; l.useColorTemperature = false; l.intensity = cd;
            var hd = l.GetComponent<HDAdditionalLightData>(); if (hd && hd.volumetricDimmer > PointVolumetric) hd.volumetricDimmer = PointVolumetric;
            return;
        }
#endif
        l.intensity = urpIntensity;
    }
    /// <summary>Lamps pass: a fill light - no fog in-scatter, no specular highlight (the underground fill over the camera).</summary>
    public static void FillOnly(Light l)
    {
#if DF_HDRP
        if (!On) return;
        var hd = l.GetComponent<HDAdditionalLightData>(); if (!hd) hd = l.gameObject.AddComponent<HDAdditionalLightData>();
        if (hd.affectsVolumetric) hd.affectsVolumetric = false;
        if (hd.affectSpecular) hd.affectSpecular = false;
#endif
    }
    /// <summary>DFMirrorVisuals.ini cave_torch_strength (0.25..4, default 1).</summary>
    static float CaveTorchK => Mathf.Clamp(MirrorVisualSettings.Float("cave_torch_strength", 1f), 0.25f, 4f);

    /// <summary>HDRP pass 7: soft shadows on a flame point light (the nearest flames in a cave). The near plane skips the torch's
    /// own bowl / bracket (a brazier would otherwise shadow the whole floor around it).
    /// Lamps pass: <paramref name="nearPlane"/> - a lantern's glass housing needs ~0.6 m (it shadowed its own light).</summary>
    public static void PointShadows(Light l, bool on, float nearPlane = 0.35f)
    {
        var want = on ? LightShadows.Soft : LightShadows.None;
#if DF_HDRP
        if (On && on)
        {
            var hd = l.GetComponent<HDAdditionalLightData>(); if (!hd) hd = l.gameObject.AddComponent<HDAdditionalLightData>();
            if (hd.shadowNearPlane != nearPlane) hd.shadowNearPlane = nearPlane;
        }
#endif
        if (l.shadows == want) return;
        l.shadows = want;
#if DF_HDRP
        if (!On || !on) return;
        var hd2 = l.GetComponent<HDAdditionalLightData>();
        hd2.SetShadowResolutionOverride(true); hd2.SetShadowResolution(MirrorQuality.Active.name == "ultra" ? 1024 : 512);
#endif
    }

    // ------------------------------------------------------------------ materials
    /// <summary>The lit shader for runtime / converted materials of this pipeline (URP Lit or its HDRP twin with the same properties).</summary>
    public static string Lit => On ? LitShader : "Universal Render Pipeline/Lit";
    public static bool IsLit(Shader s) => s && (s.name == "Universal Render Pipeline/Lit" || s.name == LitShader);

    // ------------------------------------------------------------------ environment volume
#if DF_HDRP
    static GameObject volGo; static Volume vol; static VolumeProfile prof;
    static VisualEnvironment ve; static DFMirrorHdSky sky; static Exposure ex; static Fog fog; static IndirectLightingController ilc;
    static HDShadowSettings shadows; static Tonemapping tm; static float lastSkyBump = -10;
    static ColorAdjustments ca; static WhiteBalance wb; static ColorCurves curves; static Bloom bloom;
    static VolumetricClouds vc;
    static LiftGammaGain lgg; static MotionBlur mblur;   // 2026-11-01 Options > Graphics (HDRP): the game's gamma, motion blur (MirrorGraphics)
    static ScreenSpaceAmbientOcclusion ao; static ContactShadows contact; static ScreenSpaceReflection ssr; static GlobalIllumination ssgi;
    static string appliedPreset; static float presetShadowDistance = 1000f; static Light lastSun;
    static readonly int WorldShiftId = Shader.PropertyToID("_DFWorldShift");

    /// <summary>Costly features per MirrorQuality preset (low / medium / high / ultra); re-run when the preset changes.</summary>
    static void ApplyQuality()
    {
        var q = MirrorQuality.Active.name; appliedPreset = q;
        bool low = q == "low", med = q == "medium", ultra = q == "ultra";
        ao.active = !low;
        // 2026-10-30: contact shadows off by default - on alpha-cut foliage they drew dark hatched rectangles on the ground around
        // plants (the owner's close-up ferns); SSAO keeps the grounding. DFMirrorVisuals.ini hdrp_contact_shadows = 1 brings them back.
        contact.active = !low && MirrorVisualSettings.On("hdrp_contact_shadows"); contact.maxDistance.Override(med ? 35f : 70f);
        ssr.active = !low && !med && !MirrorArgs.Has("-dfMirrorNoSSR");   // SSR (wet / smooth surfaces): high + ultra
        bloom.active = !low;
        if (MirrorArgs.Has("-dfMirrorNoVolFog")) fog.enableVolumetricFog.Override(false);
        fog.enableVolumetricFog.Override(!low && !med);   // volumetric near-field fog (sun shafts): high + ultra
        fog.depthExtent.Override(ultra ? 260f : 160f);
        if (MirrorArgs.Has("-dfMirrorNoVolFog")) fog.enableVolumetricFog.Override(false);
        ssgi.enable.Override(ultra && !MirrorArgs.Has("-dfMirrorNoSSGI")); ssgi.active = ultra;
        presetShadowDistance = low ? 150f : med ? 400f : ultra ? 1500f : 1000f;
        shadows.cascadeShadowSplitCount.Override(low ? 2 : med ? 3 : 4);
        MirrorGraphics.ApplyVolume(ao, ssr, contact, fog, vc, shadows, lgg, ref presetShadowDistance);   // in-game settings on top of the preset
        Debug.Log($"[DFMirror] HDRP polish preset '{q}': AO {ao.active}, contact shadows {contact.active}, SSR {ssr.active}, volumetric fog {fog.enableVolumetricFog.value}, shadows {shadows.cascadeShadowSplitCount.value} cascades to {presetShadowDistance} m, ACES, bloom {bloom.active}, cloud shadows {!low}, wind on");
    }
    static void EnsureVolume()
    {
        if (vol) return;
        volGo = new GameObject("DFMirror HDRP environment (runtime)");
        if (Application.isPlaying) UnityEngine.Object.DontDestroyOnLoad(volGo);
        vol = volGo.AddComponent<Volume>(); vol.isGlobal = true; vol.priority = 100;
        prof = ScriptableObject.CreateInstance<VolumeProfile>(); prof.name = "DFMirror HDRP runtime"; vol.sharedProfile = prof;
        ve = prof.Add<VisualEnvironment>(true); ve.skyType.Override(DFMirrorHdSky.UniqueId); ve.skyAmbientMode.Override(SkyAmbientMode.Dynamic);
        ve.cloudType.Override(0);
        sky = prof.Add<DFMirrorHdSky>(true);
        sky.skyIntensityMode.Override(SkyIntensityMode.Multiplier);
        sky.updateMode.Override(EnvironmentUpdateMode.OnChanged);   // re-baked when the hash changes: multiplier or DFMirrorHdSkyRenderer.Version (bumped every 0.5 s)
        ex = prof.Add<Exposure>(true);
        ex.mode.Override(ExposureMode.AutomaticHistogram); ex.compensation.Override(ExposureComp);
        ex.adaptationMode.Override(AdaptationMode.Progressive); ex.adaptationSpeedDarkToLight.Override(2.5f); ex.adaptationSpeedLightToDark.Override(1.5f);
        // HDRP pass 3: the histogram ignores the brightest 15 % (torches, lava, moon discs) and the darkest 30 %, so a few bright
        // things in a dark scene no longer drive the exposure down (the "sepia blow-out" / crushed-night pair)
        ex.histogramPercentages.Override(new Vector2(30f, 85f));
        fog = prof.Add<Fog>(true);
        fog.enabled.Override(true); fog.colorMode.Override(FogColorMode.SkyColor); fog.tint.Override(Color.white);
        fog.maxFogDistance.Override(4000f); fog.mipFogMaxMip.Override(0.6f);
        ilc = prof.Add<IndirectLightingController>(true);
        shadows = prof.Add<HDShadowSettings>(true);
        // polish 2026-10-28: ACES filmic tonemapping, a cooler / less red-brown grade, subtle bloom, grounded AO + contact shadows,
        // SSR on wet / smooth surfaces, 4 shadow cascades; per-preset costs in ApplyQuality
        tm = prof.Add<Tonemapping>(true); tm.mode.Override(TonemappingMode.ACES);
        ca = prof.Add<ColorAdjustments>(true); ca.saturation.Override(GradeSaturation); ca.contrast.Override(6f); ca.postExposure.Override(0f);
        wb = prof.Add<WhiteBalance>(true); wb.temperature.Override(GradeTemperature); wb.tint.Override(0f);
        curves = prof.Add<ColorCurves>(true);
        // hue vs saturation (0.5 = unchanged): red-orange-brown hues (the Darkfall ground) a further ~-15 % -> ~-25 % in total
        curves.hueVsSat.Override(new TextureCurve(new[] { new Keyframe(0f, 0.45f), new Keyframe(0.04f, 0.41f), new Keyframe(0.09f, 0.41f), new Keyframe(0.15f, 0.48f), new Keyframe(0.22f, 0.5f), new Keyframe(0.92f, 0.5f) }, 0.5f, true, new Vector2(0f, 1f)));
        bloom = prof.Add<Bloom>(true); bloom.intensity.Override(0.06f); bloom.threshold.Override(1.1f); bloom.scatter.Override(0.55f); bloom.anamorphic.Override(false);
        ao = prof.Add<ScreenSpaceAmbientOcclusion>(true); ao.intensity.Override(1.6f); ao.radius.Override(1.6f); ao.directLightingStrength.Override(0.3f); ao.specularOcclusion.Override(0.6f);
        contact = prof.Add<ContactShadows>(true); contact.enable.Override(true); contact.length.Override(0.35f); contact.opacity.Override(0.9f);
        contact.distanceScaleFactor.Override(0.6f); contact.maxDistance.Override(70f); contact.fadeDistance.Override(15f); contact.thicknessScale.Override(0.3f);
        ssr = prof.Add<ScreenSpaceReflection>(true); ssr.enabled.Override(true); ssr.enabledTransparent.Override(false);   // SSR on the Crest surface streaks / whites out (tested): water reflects sky + Crest planar reflections (ultra) ssr.reflectSky.Override(true);
        ssr.usedAlgorithm.Override(ScreenSpaceReflectionAlgorithm.PBRAccumulation); ssr.screenFadeDistance.Override(0.12f); ssr.depthBufferThickness.Override(0.05f);   // (Approximation whitened sea beds seen through Crest - tested)
        ssgi = prof.Add<GlobalIllumination>(true); ssgi.enable.Override(false); ssgi.fullResolutionSS.Override(false);   // screen-space bounce light: ultra only (ApplyQuality)
        shadows.cascadeShadowSplitCount.Override(4);
        shadows.cascadeShadowSplit0.Override(0.04f); shadows.cascadeShadowSplit1.Override(0.12f); shadows.cascadeShadowSplit2.Override(0.32f);
        shadows.cascadeShadowBorder3.Override(0.15f);
        // fog: distance haze from the sky colour + height layers (valleys denser than the peaks); volumetric near field on high+
        fog.anisotropy.Override(0.55f); fog.depthExtent.Override(160f); fog.albedo.Override(new Color(0.92f, 0.94f, 0.96f));
        fog.mipFogNear.Override(60f); fog.mipFogFar.Override(2500f); fog.mipFogMaxMip.Override(0.7f);
        // 2026-10-30 HDRP client: HDRP volumetric clouds (raymarched, lit by the one sun / moon light, cast shadows), weather-driven
        // in Clouds(); the DFMirror sky stays the backdrop (gradient, sun disc, the three moons, stars, lightning) with its flat
        // cloud layer turned down to a thin high veil while the volumetric clouds run
        vc = prof.Add<VolumetricClouds>(true); vc.enable.Override(false);
        vc.cloudControl.Override(VolumetricClouds.CloudControl.Simple); vc.cloudSimpleMode.Override(VolumetricClouds.CloudSimpleMode.Quality);
        vc.cloudPreset = VolumetricClouds.CloudPresets.Custom;
        vc.shadows.Override(true); vc.shadowDistance.Override(8000f); vc.ghostingReduction.Override(true); vc.temporalAccumulationFactor.Override(0.95f);
        vc.microErosion.Override(true); vc.microErosionFactor.Override(0.6f); vc.microErosionScale.Override(150f);
        vc.powderEffectIntensity.Override(0.35f); vc.multiScattering.Override(0.55f); vc.erosionScale.Override(110f);
        vc.fadeInMode.Override(VolumetricClouds.CloudFadeInMode.Automatic);
        // Options > Graphics (HDRP): gamma (inactive at 1) and a mild camera motion blur (drawn only when the camera's
        // MotionBlur frame setting is on: MirrorGraphics, motion_blur = 1)
        lgg = prof.Add<LiftGammaGain>(true); lgg.active = false;
        mblur = prof.Add<MotionBlur>(true); mblur.intensity.Override(0.35f); mblur.maximumVelocity.Override(160f); mblur.cameraMotionBlur.Override(true);
        ApplyQuality();
        Debug.Log($"[DFMirror] HDRP environment volume: DFMirror sky (id {DFMirrorHdSky.UniqueId}), exposure curve (MirrorLighting): auto EV {DayEVMin}..{DayEVMax} by day / fixed {NightEV} at night, sun {SunLux} lux, full moon {MoonLuxFull} lux");
    }
#endif

    /// <summary>Per frame from MirrorEnvironment.Apply. fogStart/End = the client's (0 = keep), day 0..1, underground 0..1.</summary>
    public static void ApplyEnvironment(Camera cam, float day, float fogEnd, bool fogOn, float underground, float overcast, float cloud = -1, float rain = 0, float snow = 0, float storm = 0)
    {
#if DF_HDRP
        if (!On) return;
        EnsureVolume();
        if (appliedPreset != MirrorQuality.Active.name) ApplyQuality();
        Weather = Mathf.Clamp01(overcast);
        // terrain polish shaders (DFHDGroundPolish.hlsl): Darkfall = Unity + shift, for noise continuous across tiles / recentres
        Shader.SetGlobalVector(WorldShiftId, MirrorOrigin.Streamer ? (Vector4)MirrorOrigin.Streamer.worldShift : Vector4.zero);
        Covered = cam ? Mathf.MoveTowards(Covered, CoverAt(cam.transform.position), Time.unscaledDeltaTime / 0.8f) : 0;
        if (!Application.isPlaying && cam) Covered = CoverAt(cam.transform.position);
        float dayC = MirrorLighting.Current.clock != null ? MirrorLighting.Current.exposureT : Mathf.SmoothStep(0, 1, day);   // HDRP pass 6: the controller's exposure weight
        // the sky is authored for URP's display range: nits per unit follow the exposure the scene is expected to settle at
        float evT = Mathf.Lerp(NightSkyEV, DayEVCentre, dayC);   // polish: the night sky keeps its 1434 nits; only the exposure opens (NightEV)
        SkyEV = evT;
        // lamps pass: the sky seen from a cave (a sea-roofed cavern's gaps, a cave mouth) at most ~+3 EV over the cave eye's
        // mid-grey - at the day sky's 13 EV it was a blown-out white sheet / shaft under the cave eye (EV 2..7.5)
        float caveBias0 = Mathf.Clamp(MirrorVisualSettings.Float("cave_brightness_ev", 0f), -3f, 3f);
        SkyCaveDim = Mathf.Lerp(1f, Mathf.Min(1f, Mathf.Pow(2f, CaveEVCentre + 3f - caveBias0 - evT)), CaveT);
        sky.multiplier.Override(1.2f * Mathf.Pow(2f, evT) * SkyCaveDim);
        CavernCover = Mathf.MoveTowards(CavernCover, Covered > 0.01f ? lastCoverCavern : 0, Time.unscaledDeltaTime / 0.8f);
        if (!Application.isPlaying) CavernCover = Covered > 0.01f ? lastCoverCavern : 0;
        if (DebugCover >= 0) { Covered = DebugCover; CavernCover = DebugCavern ? DebugCover : 0; }   // proofs: a cave without the cave
        // HDRP pass 7: caves (rock overhangs and sea-roofed caverns; not the client's underground dungeons) have their own eye
        float cov = Covered * (1 - underground);
        CaveT = Mathf.SmoothStep(0, 1, cov);
        float ugDungeon = Mathf.Clamp01(underground) * Mathf.Clamp01(MirrorVisualSettings.Float("underground_dungeons", 1f));
        UndergroundT = Mathf.Max(CaveT, Mathf.SmoothStep(0, 1, ugDungeon));
        float ugCov = Mathf.Max(cov, ugDungeon);   // the sky's share removed underground (caves and, by default, dungeons)
        var L = MirrorLighting.Current;
        // HDRP pass 7: a lighting jump (admin time change, dusk / dawn hand-over, cave in / out, teleport) refreshes the sky's
        // ambient probe and reflection at once and re-renders the camera reflection probe (it kept the day cubemap up to 45 s)
        LightingChange(cam, L, lastSun ? lastSun.intensity : 0f);
        // clouds drift / moons move: re-bake the sky cubemap (ambient, reflections, sky-coloured fog) twice a second
        if (!Application.isPlaying || Time.realtimeSinceStartup - lastSkyBump > 0.5f) { lastSkyBump = Time.realtimeSinceStartup; DFMirrorHdSkyRenderer.Version++; }
        CameraProbe(cam, Covered);
        AmbientFx(cam, day, lastSun, underground);
        MirrorHdFlames.SetBrightness(Mathf.Lerp(day, CaveFlameT, CaveT));   // pass 7: in a cave the flames glow for the cave eye
        if (Application.isPlaying) MirrorHdFlames.Draw(cam);
        if (Application.isPlaying) MirrorHdFootprints.Tick(cam, Time.deltaTime);   // HDRP pass 8: footprints (Hdrp/MirrorHdFootprints.cs)
        VegetationLod();
        // HDRP pass 6: the curve comes from MirrorLighting (day: the auto range as before; night: ONE fixed EV, min == max, so
        // torches / lava cannot meter the night bright); dungeons (underground) and weather widen it here.
        // HDRP pass 7: in a cave the eye adapts on its own range (CaveEVMin..CaveEVMax, auto, the same at every hour: the fixed
        // night EV and the day range do not apply under rock); the progressive adaptation is the eye getting used to the dark.
        float outMin = L.evMin - underground * 4.5f - WeatherExposure * (1 - CaveT);   // blizzard / storm: the eye may open further
        float outMax = Mathf.Max(L.evMax, outMin);
        float caveBias = Mathf.Clamp(MirrorVisualSettings.Float("cave_brightness_ev", 0f), -3f, 3f);
        // lamps pass: dungeons get the cave eye too (they had the clock's range - 4.5 EV: -6.9..-2.4 at night, 4..14.5 by day)
        float lmin = Mathf.Lerp(outMin, CaveEVMin - caveBias, UndergroundT);
        ex.limitMin.Override(lmin);
        ex.limitMax.Override(Mathf.Max(Mathf.Lerp(outMax, CaveEVMax - caveBias, UndergroundT), lmin));
        // caves: no sky ambient / reflections / fog in-scatter under the rock (underground dungeons keep URP's lift).
        // HDRP pass 7: what is left of the sky is a faint fill in the CAVE eye's units (x0.03 of a 13 EV day sky was a lit grey
        // cave under a 3 EV eye): CaveSkyFill x 2^(cave EV - sky EV), at most the old x0.03 (night: x0.03 as before)
        float skyToCave = Mathf.Pow(2f, CaveEVCentre - caveBias - evT);
        // lamps pass (2026-11-01): the sky probe is a poor fill - black at night (the night sky's ambient is < 1e-4 of the
        // day's under the same eye: Shoal at night was pitch black between the lamps) - so the fill underground is
        // MirrorFlameLights' hour-independent underground_ambient light; the sky keeps a quarter of that by day (bounce
        // through openings), compensated for the cave's sky dimming, at most the old x0.03
        float caveInd = Mathf.Min(0.03f, 0.25f * UndergroundAmbient * skyToCave / Mathf.Max(1e-4f, SkyCaveDim)), caveFog = Mathf.Min(0.02f, 0.5f * caveInd);
        ilc.indirectDiffuseLightingMultiplier.Override(Mathf.Lerp(1f, caveInd, ugCov));
        ilc.reflectionLightingMultiplier.Override(Mathf.Lerp(1f, caveInd, ugCov));
        fog.globalLightProbeDimmer.Override(Mathf.Lerp(1f, caveFog, ugCov));
        // the fog colour is the SKY's (sky-colour mode): under rock / in a dungeon there is no sky to scatter, so the haze goes dark
        float noSky = Mathf.Max(cov, underground);
        fog.tint.Override(Color.Lerp(Color.white, new Color(2.45f, 2.35f, 2.15f), WeatherBlizzard) * RegionFogTint * Mathf.Lerp(1f, 0.04f, noSky));   // blizzard: snow-lit white air
        ex.compensation.Override(ExposureComp + WeatherExposure * (1 - noSky));   // whiteout reads bright (snow-blind), not grey
        // the client's fog distances (linear start..end) -> HDRP exponential height fog (~80% at the client's end distance)
        bool f = fogOn && fogEnd > 1;
        fog.enabled.Override(f);
        if (f && cam)
        {
            // polish 2026-10-28: less overall haze (mean free path fogEnd/1.8 -> /1.15) and layered height fog: full density
            // up to ~25 m above the ground below the camera, then an exponential fall-off over ~260 m, so valleys / the
            // horizon keep aerial depth while ridges and peaks rise out of it instead of turning into flat grey cut-outs
            // 2026-10-30: clear air ~1.8x thinner than before (the far hills kept their contrast in URP; HDRP read milky)
            // HDRP pass 3: clear air another 1.3x thinner (the far hills read milky); storms unchanged
            // HDRP pass 7 (regions agent's interface): the region's air density (MirrorRegionAir: 1 = neutral, Ork x1.3 smoky, dwarf x0.78 clear)
            float airDensity = Mathf.Clamp(MirrorRegionAir.Current.fogDensity > 0 ? MirrorRegionAir.Current.fogDensity : 1f, 0.25f, 4f);
            fog.meanFreePath.Override(Mathf.Clamp(Mathf.Min(fogEnd / Mathf.Lerp(0.5f, 1.15f, Weather), WeatherFogMfp) / airDensity, 12f, 50000f));
            float y = cam.transform.position.y, g = GroundBelow(cam.transform.position);
            float baseY = Mathf.Min(y, g + 25f);
            fog.baseHeight.Override(baseY); fog.maximumHeight.Override(baseY + Mathf.Lerp(260f, 2200f, WeatherFogHeight));
            fog.albedo.Override(Color.Lerp(new Color(0.92f, 0.94f, 0.96f), new Color(0.97f, 0.98f, 1f), WeatherFogHeight));
            fog.maxFogDistance.Override(Mathf.Max(500f, cam.farClipPlane));
        }
        Clouds(cam, day, underground, cloud, rain, snow, storm);
        if (cam) shadows.maxShadowDistance.Override(Mathf.Min(presetShadowDistance, Mathf.Max(100f, cam.farClipPlane)));
        if (DebugNoFog) fog.enabled.Override(false);
        if (DebugIndirect >= 0) { ilc.indirectDiffuseLightingMultiplier.Override(DebugIndirect); ilc.reflectionLightingMultiplier.Override(DebugIndirect); }
        if (!float.IsNaN(DebugFixedEV)) { ex.limitMin.Override(DebugFixedEV); ex.limitMax.Override(DebugFixedEV); }
        LastExposureLimits = new Vector2(ex.limitMin.value, ex.limitMax.value);
        LightState = $"cave {CaveT:F2} underground {UndergroundT:F2} (cover {Covered:F2} cavern {CavernCover:F2}) indirect x{ilc.indirectDiffuseLightingMultiplier.value:G3} torch {Mathf.Exp(Mathf.Lerp(Mathf.Log(Mathf.Min(LightScale, PointCandelaPerUrpMax)), Mathf.Log(CaveCandelaPerUrp * CaveTorchK), UndergroundT)):F1} cd/unit flame-day {Daylight:F2} probe renders {ProbeRenders} ({ProbeLastReason}) jumps {LightingJumps} ({LastJump})";
#endif
    }
#if DF_HDRP
    // ------------------------------------------------------------------ volumetric clouds (2026-10-30 HDRP client)
    public static string CloudState { get; private set; } = "-";
    static void Clouds(Camera cam, float day, float underground, float cloud, float rain, float snow, float storm)
    {
        bool on = !DebugNoClouds && cam && MirrorQuality.Active.name != "low" && underground < 0.5f && !MirrorArgs.Has("-dfMirrorNoVolClouds") && MirrorVisualSettings.On("volumetric_clouds");
        vc.enable.Override(on);
        MirrorSky.CloudOpacityScale = on ? 0f : 1f;   // the flat layer showed as grey streaks under the volumetric clouds
        CloudShadowsOn = !on || !MirrorVisualSettings.On("cloud_shadows");   // the cookie only without volumetric clouds (they shade the ground themselves)
        if (!on) { CloudState = "off"; return; }
        float c = cloud >= 0 ? Mathf.Clamp01(cloud) : 0.3f;
        float wet = Mathf.Clamp01(Mathf.Max(storm, rain * 0.8f, snow * 0.7f, WeatherBlizzard));
        float cover = Mathf.Clamp01(0.06f + 0.7f * c + 0.45f * wet);
        // coverage: shapeFactor (lower = more sky covered); density: thicker, darker storm decks
        vc.shapeFactor.Override(Mathf.Lerp(0.97f, 0.45f, Mathf.Pow(cover, 1.5f)));   // fair weather: scattered cumulus; overcast / storm: a full deck
        vc.densityMultiplier.Override(Mathf.Lerp(0.2f, 0.6f, Mathf.Max(cover * 0.5f, wet)));
        vc.multiScattering.Override(Mathf.Lerp(0.85f, 0.45f, wet)); vc.powderEffectIntensity.Override(Mathf.Lerp(0.15f, 0.4f, wet));
        vc.ambientLightProbeDimmer.Override(1f); vc.erosionOcclusion.Override(Mathf.Lerp(0.05f, 0.15f, wet));
        vc.shapeScale.Override(Mathf.Lerp(5.2f, 3.4f, wet));
        vc.erosionFactor.Override(Mathf.Lerp(0.82f, 0.55f, wet));
        float sea = MirrorOrigin.ToUnity(0, DFWaterWeather.SeaLevel, 0).y;
        vc.bottomAltitude.Override(Mathf.Max(50f, sea + Mathf.Lerp(1500f, 650f, wet)));
        vc.altitudeRange.Override(Mathf.Lerp(900f, 3000f, Mathf.Max(wet, Mathf.InverseLerp(0.3f, 1f, cover))));   // fair weather: flatter cumulus, not towers
        vc.scatteringTint.Override(Color.Lerp(Color.black, new Color(0.42f, 0.42f, 0.40f), wet));
        vc.sunLightDimmer.Override(Mathf.Lerp(1f, 0.55f, wet));
        vc.shadowOpacity.Override(Mathf.Lerp(0.55f, 0.95f, cover) * Mathf.Lerp(1f, 0.5f, WeatherBlizzard));
        vc.numPrimarySteps.Override(MirrorQuality.Active.name == "ultra" ? 96 : 64);
        vc.numLightSteps.Override(MirrorQuality.Active.name == "ultra" ? 8 : 6);
        // wind: the sky's cloud drift direction, faster in storms (VisualEnvironment's global wind feeds the clouds)
        var sky = MirrorSky.Active; Vector2 d = sky ? sky.windDir.normalized : new Vector2(0.92f, 0.39f);
        float orient = (Mathf.Atan2(d.x, d.y) * Mathf.Rad2Deg + 360f) % 360f;
        ve.windOrientation.Override(orient); ve.windSpeed.Override(Mathf.Lerp(25f, 140f, Mathf.Max(wet, WeatherBlizzard)));
        // temporal accumulation: offline shots render one camera into a texture in a burst (no motion vectors between the
        // renders): the clouds' history then smeared a haze over the ground and a grid on the water; shots render without it
        vc.temporalAccumulationFactor.Override(ShotMode ? 0f : 0.6f); vc.ghostingReduction.Override(!ShotMode);
        // the white grid on rivers / lakes: the clouds' perceptual blending onto transparent surfaces (Crest water) - off
        vc.perceptualBlending.Override(0f);
        // diagnostics: shot-name flags (MirrorShotDriver sets DebugFlags)
        var df = DebugFlags ?? "";
        if (df.Contains("+pb0")) vc.perceptualBlending.Override(0f);
        if (df.Contains("+noghost")) vc.ghostingReduction.Override(false);
        if (df.Contains("+notemporal")) vc.temporalAccumulationFactor.Override(0f);
        if (df.Contains("+fogtint")) fog.tint.Override(fog.tint.value * 0.75f);
        if (df.Contains("+noao")) ao.active = false;
        if (df.Contains("+densefog")) fog.meanFreePath.Override(45f);
        if (df.Contains("+nobloom")) bloom.active = false;
        if (df.Contains("+nocontact")) contact.active = false;
        if (df.Contains("+nossr")) ssr.active = false;
        if (df.Contains("+aoblur")) ao.temporalAccumulation.Override(false);
        if (df.Contains("+novolfog")) fog.enableVolumetricFog.Override(false);
        Shader.SetGlobalFloat("_DFFlameDebug", df.Contains("+flamedebug6") ? 6 : df.Contains("+flamedebug5") ? 5 : df.Contains("+flamedebug4") ? 4 : df.Contains("+flamedebug3") ? 3 : df.Contains("+flamedebug2") ? 2 : df.Contains("+flamedebug") ? 1 : 0);
        Shader.SetGlobalFloat("_DFParticleLightMode", df.Contains("+ambnoexp") ? 1 : df.Contains("+sunnoexp") ? 2 : df.Contains("+nosunlight") ? 4 : df.Contains("+noamblight") ? 8 : 0);
        CloudState = $"cover {cover:F2} wet {wet:F2} shape {vc.shapeFactor.value:F2} density {vc.densityMultiplier.value:F2} base {vc.bottomAltitude.value:F0}";
    }
#endif
    /// <summary>HDRP weather (MirrorHdWeather): cap on the fog's mean free path (m; blizzard whiteout, storm murk), 0..1 how far up
    /// the fog reaches (0 = valley layer, 1 = everywhere, blizzard), blizzard strength 0..1.</summary>
    public static float WeatherFogMfp = float.MaxValue, WeatherFogHeight, WeatherBlizzard, WeatherExposure;
    /// <summary>Diagnostics (shot names "+novolclouds"): volumetric clouds off.</summary>
    /// <summary>Volumetric fog share of the flame / spell point lights (HDRP).</summary>
    public const float PointVolumetric = 0.15f;
    /// <summary>Cap on the URP-unit -> candela scale of flame / spell point lights (HDRP pass 3).</summary>
    public const float PointCandelaPerUrpMax = 1200f;
    /// <summary>Regional tint on the fog / air (MirrorAtmosphere: violet in the Alfar lands); white = none.</summary>
    public static Color RegionFogTint = Color.white;
    public static bool DebugNoClouds, ShotMode; public static string DebugFlags;

    /// <summary>0..1: the camera is under a cover-map cavern (sea-roofed caves: no rock above to cast the sun's shadow).</summary>
    public static float CavernCover { get; private set; }
    static float lastCoverCavern;

#if DF_HDRP
    // ------------------------------------------------------------------ probes (polish 2026-10-28)
    // One realtime HDRP reflection probe that follows the camera (box ~320 m), re-rendered on demand: after the camera moved
    // ~120 m (high) / 60 m (ultra), on a cover change (cave in / out) and on a teleport. Local reflections (water, wet ground,
    // metal) then show the surroundings instead of only the sky, and go dark in caves. Off on low / medium.
    static GameObject probeGo; static ReflectionProbe probe; static HDAdditionalReflectionData probeHd;
    static Vector3 probeAt; static float probeCover = -1, probeTime = -100;
    public static int ProbeRenders { get; private set; }
    /// <summary>HDRP keeps the probe's culling mask in its own ProbeSettings.cameraSettings.culling (the legacy ReflectionProbe
    /// mask is not what it renders with); the struct is private, so it is set by reflection.</summary>
    static void ProbeCulling(HDAdditionalReflectionData hd, int mask)
    {
        try
        {
            const System.Reflection.BindingFlags bf = System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Public;
            var f = typeof(HDProbe).GetField("m_ProbeSettings", bf); if (f == null) { Debug.LogWarning("[DFMirror] probe culling: m_ProbeSettings not found"); return; }
            object ps = f.GetValue(hd);
            var csF = ps.GetType().GetField("cameraSettings", bf); object cs = csF.GetValue(ps);
            var culF = cs.GetType().GetField("culling", bf); object cul = culF.GetValue(cs);
            var maskF = cul.GetType().GetField("cullingMask", bf); maskF.SetValue(cul, (LayerMask)mask);
            culF.SetValue(cs, cul); csF.SetValue(ps, cs); f.SetValue(hd, ps);
            Debug.Log($"[DFMirror] camera reflection probe culling mask set (flame layer {MirrorHdFlames.FlameLayer} excluded)");
        }
        catch (Exception e) { Debug.LogWarning("[DFMirror] probe culling: " + e.Message); }
    }
    static void CameraProbe(Camera cam, float covered)
    {
        var q = MirrorQuality.Active.name;
        bool want = cam && (q == "high" || q == "ultra") && !MirrorArgs.Has("-dfMirrorNoCamProbe") && !(DebugFlags != null && DebugFlags.Contains("+nocamprobe"));
        if (!want) { if (probeGo && probeGo.activeSelf) probeGo.SetActive(false); return; }
        if (!probeGo)
        {
            probeGo = new GameObject("DFMirror camera reflection probe (runtime)");
            if (Application.isPlaying) UnityEngine.Object.DontDestroyOnLoad(probeGo);
            probe = probeGo.AddComponent<ReflectionProbe>();
            probeHd = probeGo.GetComponent<HDAdditionalReflectionData>() ?? probeGo.AddComponent<HDAdditionalReflectionData>();
            probe.mode = UnityEngine.Rendering.ReflectionProbeMode.Realtime;
            probe.cullingMask = ~(1 << MirrorHdFlames.FlameLayer);   // HDRP pass 3: flame sheets / auroras whited the probe's cubemap out (their nits under the probe's exposure)
            ProbeCulling(probeHd, ~(1 << MirrorHdFlames.FlameLayer));
            probeHd.mode = ProbeSettings.Mode.Realtime; probeHd.realtimeMode = ProbeSettings.RealtimeMode.OnDemand;
            probeHd.influenceVolume.shape = InfluenceShape.Box; probeHd.influenceVolume.boxSize = new Vector3(320, 200, 320);
            probeHd.influenceVolume.boxBlendDistancePositive = probeHd.influenceVolume.boxBlendDistanceNegative = new Vector3(60, 40, 60);
        }
        if (!probeGo.activeSelf) probeGo.SetActive(true);
        var p = cam.transform.position;
        float step = q == "ultra" ? 60f : 120f, now = Time.realtimeSinceStartup;
        bool moved = (p - probeAt).sqrMagnitude > step * step, coverChanged = Mathf.Abs(covered - probeCover) > 0.35f;
        bool stale = now - probeTime > (q == "ultra" ? 20f : 45f);   // weather drift
        // HDRP pass 7: the cubemap is re-rendered as soon as the light it was rendered under no longer matches (the day cubemap
        // under the night exposure was every shiny surface going white for up to 45 s after an admin 06:00 -> 00:00 jump):
        // a jump (LightingChange) and its follow-ups, or a drift of the night share / lamp lux / exposure since the last render,
        // and every 1 s (ultra) / 2 s (high) while a dusk / dawn crossfade runs
        float n = MirrorLighting.Current.night;
        bool lightDrift = Mathf.Abs(n - probeNight) > 0.08f || Mathf.Abs(sigLogLuxNow - probeLogLux) > 1f || Mathf.Abs(sigEvNow - probeEv) > 1f;
        bool fading = n > 0.001f && n < 0.999f && now - probeTime > (q == "ultra" ? 1f : 2f);
        bool due = probeDue >= 0 && now >= probeDue;
        if (moved || coverChanged || stale || due || ((lightDrift || fading) && now - probeTime > 0.4f))
        {
            ProbeLastReason = moved ? "moved" : coverChanged ? "cover" : due ? "jump" : lightDrift ? "light" : fading ? "crossfade" : "stale";
            probeAt = p; probeCover = covered; probeTime = now;
            probeNight = n; probeLogLux = sigLogLuxNow; probeEv = sigEvNow;
            if (due) { probeDue = probeFollow.Count > 0 ? probeFollow.Dequeue() : -1; }
            probeGo.transform.position = p + Vector3.up * 1.5f;
            probeHd.RequestRenderNextUpdate(); ProbeRenders++;
        }
    }
    static float probeNight = -1, probeLogLux, probeEv, probeDue = -1;
    static readonly Queue<float> probeFollow = new Queue<float>();
    public static string ProbeLastReason { get; private set; } = "-";

    // ------------------------------------------------------------------ lighting jumps (HDRP pass 7)
    // Per frame: the light the scene is under (night share, the lamp's log2 lux, the exposure centre, the cave share) and the
    // camera position. A jump in one frame - an admin time change, a teleport, the lamp hand-over, entering / leaving a cave -
    // re-bakes the sky now (its ambient probe = the ambient of every lit surface, its reflection, the sky-coloured fog: HDRP
    // RequestSkyEnvironmentUpdate + a new sky version) and re-renders the camera reflection probe now and again 0.6 s / 2 s later
    // (after the re-baked sky and the streamed tiles are in it).
    static float sigNight = -1, sigLogLux, sigEv, sigCave; static Vector3 sigCam; static bool sigInit;
    public static int LightingJumps { get; private set; }
    public static string LastJump { get; private set; } = "-";
    static void LightingChange(Camera cam, in MirrorLighting.State L, float lampLux)
    {
        float logLux = Mathf.Log(Mathf.Max(lampLux, 1e-4f), 2f), ev = 0.5f * (L.evMin + L.evMax), cave = CaveT;
        Vector3 cp = cam ? cam.transform.position + (MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift : Vector3.zero) : Vector3.zero;
        string why = null;
        if (sigInit)
        {
            if (Mathf.Abs(L.night - sigNight) > 0.1f) why = $"night {sigNight:F2}->{L.night:F2}";
            else if (Mathf.Abs(logLux - sigLogLux) > 1.5f) why = $"lamp {Mathf.Pow(2f, sigLogLux):F2}->{lampLux:F2} lux";
            else if (Mathf.Abs(ev - sigEv) > 1.5f) why = $"exposure {sigEv:F1}->{ev:F1} EV";
            else if (Mathf.Abs(cave - sigCave) > 0.3f) why = $"cave {sigCave:F2}->{cave:F2}";
            else if (cam && (cp - sigCam).sqrMagnitude > 150f * 150f) why = $"teleport {(cp - sigCam).magnitude:F0} m";
        }
        bool jump = why != null;
        // a slow crossfade must not re-arm every frame: the reference moves only on a jump or once it drifted far enough
        if (!sigInit || jump || Mathf.Abs(L.night - sigNight) > 0.1f || Mathf.Abs(logLux - sigLogLux) > 1.5f || Mathf.Abs(ev - sigEv) > 1.5f || Mathf.Abs(cave - sigCave) > 0.3f)
        { sigNight = L.night; sigLogLux = logLux; sigEv = ev; sigCave = cave; }
        sigCam = cp; sigInit = true;
        // the probe compares against THIS frame's light (not the jump reference)
        sigLogLuxNow = logLux; sigEvNow = ev;
        if (!jump) return;
        LightingJumps++; LastJump = why;
        DFMirrorHdSkyRenderer.Version++; lastSkyBump = Time.realtimeSinceStartup;
        if (RenderPipelineManager.currentPipeline is HDRenderPipeline hp) hp.RequestSkyEnvironmentUpdate();
        float now = Time.realtimeSinceStartup;
        probeFollow.Clear(); probeDue = now; probeFollow.Enqueue(now + 0.6f); probeFollow.Enqueue(now + 2f);
        if (Application.isPlaying) Debug.Log($"[DFMirror] lighting jump ({why}): sky ambient / reflection re-baked, camera reflection probe re-rendered now, +0.6 s, +2 s");
    }
    static float sigLogLuxNow, sigEvNow;
#endif

#if DF_HDRP
    // ------------------------------------------------------------------ ambient particles (polish 2026-10-28)
    // Around the camera, from Resources/DFPolishFx (DFHdrpPolish.Block6): falling leaves under trees, insects + a light mist
    // over water (the client's water surface when it reports one, else Darkfall's sea level when the camera is near it).
    // Medium+ only, off in caves / dungeons; insects by day, mist strongest at dawn / dusk / night.
    static GameObject fxRoot; static ParticleSystem fxLeaves, fxInsects, fxMist; static float fxCheck = -10, fxWaterY = float.NaN; static bool fxForest;
    static readonly int FxLuxId = Shader.PropertyToID("_DFFxLux");
    public static string FxState { get; private set; } = "-";
    static ParticleSystem FxSpawn(string name)
    {
        var pf = Resources.Load<GameObject>("DFPolishFx/" + name); if (!pf) return null;
        foreach (var pr in pf.GetComponentsInChildren<ParticleSystemRenderer>(true))
            foreach (var m in pr.sharedMaterials) if (!m || !m.shader || !m.shader.isSupported || !m.shader.name.StartsWith("DFWorld/HDRP")) { Debug.LogWarning($"[DFMirror] ambient fx {name}: material {(m ? m.name : "null")} not an HDRP particle shader - skipped"); return null; }
        var go = UnityEngine.Object.Instantiate(pf, fxRoot.transform); go.name = name;
        MirrorAirGate.RegisterTree(go);   // 2026-11-01: leaves / insects / water mist fade out under water
        var ps = go.GetComponentInChildren<ParticleSystem>(); if (ps) { var e = ps.emission; e.enabled = false; }
        return ps;
    }
    static void FxEmit(ParticleSystem ps, bool on, Vector3 at)
    {
        if (!ps) return;
        ps.transform.position = at;
        var e = ps.emission; if (e.enabled != on) e.enabled = on;
        if (on && !ps.isPlaying) ps.Play(true);
    }
    static void AmbientFx(Camera cam, float day, Light sun, float underground)
    {
        Shader.SetGlobalFloat(FxLuxId, sun ? sun.intensity * (0.35f + 0.65f * Mathf.Clamp01(-sun.transform.forward.y)) + 0.15f * SunLux * day * (1 - Covered) + 0.05f : 1f);
        bool allowed = Application.isPlaying && cam && MirrorQuality.Active.name != "low" && !MirrorArgs.Has("-dfMirrorNoAmbientFx");
        if (!allowed) { if (fxRoot && fxRoot.activeSelf) fxRoot.SetActive(false); return; }
        if (!fxRoot)
        {
            fxRoot = new GameObject("DFMirror ambient fx (runtime)"); UnityEngine.Object.DontDestroyOnLoad(fxRoot);
            fxLeaves = MirrorVisualSettings.On("hdrp_canopy_leaves") ? FxSpawn("FallingLeaves") : null;   // dark dots against the sky fxInsects = FxSpawn("Insects"); fxMist = FxSpawn("WaterMist");
        }
        if (!fxRoot.activeSelf) fxRoot.SetActive(true);
        var p = cam.transform.position;
        if (Time.realtimeSinceStartup - fxCheck > 2f)
        {
            fxCheck = Time.realtimeSinceStartup;
            fxForest = TreesNear(p, 30f) >= 6;
            var r = MirrorReader.Instance; fxWaterY = float.NaN;
            if (r && r.HasFrame && (r.Current.waterFlags & DFMirror.MirrorProtocol.WaterSurfaceFound) != 0) fxWaterY = r.Current.waterSurfaceY;
            else if (Mathf.Abs(p.y - DFWaterWeather.SeaLevel) < 30f && GroundBelow(p) < DFWaterWeather.SeaLevel + 0.5f) fxWaterY = DFWaterWeather.SeaLevel;
        }
        bool open = Covered < 0.5f && underground < 0.5f && MirrorAirGate.Visible > 0.5f;   // 2026-11-01: none under water (renderers fade with the gate)
        bool water = !float.IsNaN(fxWaterY) && Mathf.Abs(p.y - fxWaterY) < 25f && open;
        FxEmit(fxLeaves, fxForest && open && day > 0.15f, p + Vector3.up * 9f);
        FxEmit(fxInsects, water && day > 0.3f, new Vector3(p.x, (water ? fxWaterY : p.y) + 1.4f, p.z));
        FxEmit(fxMist, water && (day < 0.75f || Weather > 0.5f), new Vector3(p.x, (water ? fxWaterY : p.y) + 0.5f, p.z));
        FxState = $"leaves {fxForest && open}, water {(water ? fxWaterY.ToString("F1") : "-")}";
    }
    // trees per 16 m cell, built once per terrain (the instance list is copied only once, not every check)
    static readonly Dictionary<TerrainData, byte[]> treeGrid = new Dictionary<TerrainData, byte[]>();
    static int TreesNear(Vector3 p, float radius)
    {
        int n = 0;
        foreach (var t in Terrain.activeTerrains)
        {
            if (!t || !t.terrainData) continue;
            var td = t.terrainData; var tp = t.transform.position; var size = td.size;
            if (p.x < tp.x - radius || p.x > tp.x + size.x + radius || p.z < tp.z - radius || p.z > tp.z + size.z + radius) continue;
            const int G = 64;
            if (!treeGrid.TryGetValue(td, out var grid))
            {
                grid = new byte[G * G]; var protos = td.treePrototypes;
                foreach (var ti in td.treeInstances)
                {
                    var pf = ti.prototypeIndex < protos.Length ? protos[ti.prototypeIndex].prefab : null;
                    if (!pf || ti.heightScale < 0.5f || !pf.name.Contains("Tree") || pf.name.Contains("Log") || pf.name.Contains("Stump")) continue;
                    int gx = Mathf.Clamp((int)(ti.position.x * G), 0, G - 1), gz = Mathf.Clamp((int)(ti.position.z * G), 0, G - 1);
                    if (grid[gz * G + gx] < 255) grid[gz * G + gx]++;
                }
                if (treeGrid.Count > 64) treeGrid.Clear();
                treeGrid[td] = grid;
            }
            float cell = size.x / G; int r = Mathf.CeilToInt(radius / cell);
            int cx = (int)((p.x - tp.x) / cell), cz = (int)((p.z - tp.z) / cell);
            for (int z = cz - r; z <= cz + r; z++) for (int x = cx - r; x <= cx + r; x++)
                if (x >= 0 && z >= 0 && x < G && z < G) n += grid[z * G + x];
        }
        return n;
    }
#endif

    // ------------------------------------------------------------------ vegetation LOD (HDRP pass 3)
    // Owner: LODs and impostors kicked in far too close (the Gaia tree LODGroups hold LOD0 only to 65 % of the screen height and
    // show the impostor below 25 %; DFMirrorHdrp.TreeLodFix rewrote those thresholds). On top: a global lodBias from
    // DFMirrorVisuals.ini (lod_bias, 1 = Unity default; the perf preset's own 1.5-2 stays the floor) and terrain tree settings
    // per tile (ApplyTerrainLod): full-LOD tree count, billboard distance, cross-fade length.
    static float lastLodBias = -1;
    static void VegetationLod()
    {
        var q = MirrorQuality.Active;
        float want = Mathf.Max(q.lodBias, q.name == "low" ? 1f : Mathf.Clamp(MirrorVisualSettings.Float("lod_bias", 3f), 0.5f, 8f) * (q.name == "medium" ? 0.6f : 1f));
        if (DebugFlags != null && DebugFlags.Contains("+lodbias1")) want = 1f;   // shot diagnostics
        if (Mathf.Abs(want - lastLodBias) > 0.01f || Mathf.Abs(QualitySettings.lodBias - want) > 0.01f) { QualitySettings.lodBias = want; lastLodBias = want; }
    }
    /// <summary>Per loaded tile (MirrorQuality.ApplyTerrain): trees stay full meshes much farther out.</summary>
    public static void ApplyTerrainLod(Terrain t)
    {
        if (!On || !t) return;
        var q = MirrorQuality.Active.name; if (q == "low") return;
        float bb = Mathf.Clamp(MirrorVisualSettings.Float("tree_billboard_distance", 900f), 100f, 3000f) * (q == "medium" ? 0.5f : 1f);
        t.treeBillboardDistance = Mathf.Max(t.treeBillboardDistance, bb);
        t.treeDistance = Mathf.Max(t.treeDistance, Mathf.Max(2000f, bb + 400f));
        t.treeMaximumFullLODCount = Mathf.Max(t.treeMaximumFullLODCount, Mathf.Clamp(Mathf.RoundToInt(MirrorVisualSettings.Float("tree_full_lod_count", 2000f)), 50, 20000));
        t.treeCrossFadeLength = Mathf.Max(t.treeCrossFadeLength, 40f);
    }

    static float GroundBelow(Vector3 p)
    {
        foreach (var t in Terrain.activeTerrains)
        {
            if (!t || !t.terrainData) continue;
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x < tp.x || p.x > tp.x + size.x || p.z < tp.z || p.z > tp.z + size.z) continue;
            return t.SampleHeight(p) + tp.y;
        }
        return p.y - 2f;
    }

    /// <summary>Editor render-test diagnostics.</summary>
    public static bool DebugNoFog; public static float DebugIndirect = -1; public static Vector2 LastExposureLimits;
    /// <summary>Proofs (HDRP pass 7): force the cave share (-1 = off) and whether it is a sea-roofed cavern.</summary>
    public static float DebugCover = -1; public static bool DebugCavern;
    /// <summary>Tests (lamps pass): pin the exposure to one EV100 (NaN = off) so luminance readings compare across hours.</summary>
    public static float DebugFixedEV = float.NaN;

    /// <summary>Tests / shots: exposure adapts at once (fixed adaptation) instead of over a few seconds.</summary>
    public static void InstantExposure(bool on)
    {
#if DF_HDRP
        if (!On) return; EnsureVolume();
        ex.adaptationMode.Override(on ? AdaptationMode.Fixed : AdaptationMode.Progressive);
#endif
    }

    /// <summary>HDRP camera setup for the main camera (AA from the quality preset).</summary>
    public static void SetupCamera(Camera cam, int aaQuality)
    {
#if DF_HDRP
        if (!On || !cam) return;
        var hc = cam.GetComponent<HDAdditionalCameraData>() ?? cam.gameObject.AddComponent<HDAdditionalCameraData>();
        hc.antialiasing = aaQuality <= 0 ? HDAdditionalCameraData.AntialiasingMode.FastApproximateAntialiasing : HDAdditionalCameraData.AntialiasingMode.SubpixelMorphologicalAntiAliasing;
        hc.SMAAQuality = aaQuality >= 2 ? HDAdditionalCameraData.SMAAQualityLevel.High : aaQuality == 1 ? HDAdditionalCameraData.SMAAQualityLevel.Medium : HDAdditionalCameraData.SMAAQualityLevel.Low;
        hc.volumeLayerMask = -1;
        // polish: make sure the frame settings let the volume's grounding / reflection features run (the volume + preset decide)
        hc.customRenderingSettings = true;
        foreach (var f in new[] { FrameSettingsField.ContactShadows, FrameSettingsField.SSAO, FrameSettingsField.SSR, FrameSettingsField.TransparentSSR, FrameSettingsField.Volumetrics, FrameSettingsField.Decals, FrameSettingsField.DecalLayers, FrameSettingsField.SSGI, FrameSettingsField.VolumetricClouds })
        {
            hc.renderingPathCustomFrameSettingsOverrideMask.mask[(uint)f] = true;
            hc.renderingPathCustomFrameSettings.SetEnabled(f, f != FrameSettingsField.DecalLayers && !(f == FrameSettingsField.Decals && MirrorArgs.Has("-dfMirrorNoDecals")));
        }
        MirrorGraphics.ApplyCamera(cam, hc);   // Options > Graphics (HDRP): AA, frame settings, render scale (no-op without settings)
#endif
    }

    /// <summary>Options > Graphics (HDRP) changed: re-run the preset's volume settings (and the in-game ones on top) next frame.</summary>
    public static void RefreshQuality()
    {
#if DF_HDRP
        appliedPreset = null;
#endif
    }

    // ------------------------------------------------------------------ cover (caves)
    struct CoverTile { public double cx, cz; public int n; public float step; public ushort[] h; public float min, max; }
    static Dictionary<string, CoverTile> coverTiles; static List<CoverTile> coverList;
    static void LoadCover()
    {
        if (coverList != null) return;
        coverList = new List<CoverTile>();
        var ta = Resources.Load<TextAsset>("DFMirrorCoverMap");
        if (!ta) return;
        try
        {
            using (var r = new System.IO.BinaryReader(new System.IO.MemoryStream(ta.bytes)))
            {
                int count = r.ReadInt32();
                for (int k = 0; k < count; k++)
                {
                    var t = new CoverTile { cx = r.ReadDouble(), cz = r.ReadDouble(), n = r.ReadInt32(), step = r.ReadSingle(), min = r.ReadSingle(), max = r.ReadSingle() };
                    t.h = new ushort[t.n * t.n]; for (int i = 0; i < t.h.Length; i++) t.h[i] = r.ReadUInt16();
                    coverList.Add(t);
                }
            }
            Debug.Log($"[DFMirror] HDRP cover map: {coverList.Count} cavern tiles");
        }
        catch (Exception e) { Debug.LogWarning("[DFMirror] cover map unreadable: " + e.Message); coverList.Clear(); }
    }

    static float CoverTop(CoverTile t, double x, double z)
    {
        double gx = Math.Max(0, Math.Min(t.n - 1.001, (x - t.cx) / t.step)), gz = Math.Max(0, Math.Min(t.n - 1.001, (z - t.cz) / t.step));
        int ix = (int)gx, iz = (int)gz; float fx = (float)(gx - ix), fz = (float)(gz - iz);
        float H(int a, int b) => t.min + t.h[b * t.n + a] / 65535f * (t.max - t.min);
        return Mathf.Lerp(Mathf.Lerp(H(ix, iz), H(ix + 1, iz), fx), Mathf.Lerp(H(ix, iz + 1), H(ix + 1, iz + 1), fx), fz);
    }

    static readonly Vector2[] ring = { new Vector2(0, 0), new Vector2(6, 0), new Vector2(-6, 0), new Vector2(0, 6), new Vector2(0, -6) };
    /// <summary>1 when every sample of Darkfall's top surface around the camera is well above it (under rock), else 0.</summary>
    public static float CoverAt(Vector3 p)
    {
        // terrain tiles: the camera over a terrain hole (overhang / cavern patch) with the terrain's top surface above it
        foreach (var t in Terrain.activeTerrains)
        {
            if (!t || !t.terrainData) continue;
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x < tp.x || p.x > tp.x + size.x || p.z < tp.z || p.z > tp.z + size.z) continue;
            var td = t.terrainData;
            int hr = td.holesResolution;
            int hx = Mathf.Clamp((int)((p.x - tp.x) / size.x * hr), 0, hr - 1), hz = Mathf.Clamp((int)((p.z - tp.z) / size.z * hr), 0, hr - 1);
            bool hole = !td.GetHoles(hx, hz, 1, 1)[0, 0];   // GetHoles: true = solid surface
            lastCoverCavern = 0;
            if (!hole) return 0;
            float minTop = float.MaxValue;
            foreach (var o in ring) minTop = Mathf.Min(minTop, t.SampleHeight(new Vector3(p.x + o.x, 0, p.z + o.y)) + tp.y);
            return Mathf.Clamp01((minTop - p.y - 2f) / 4f);
        }
        // cavern tiles (no terrain): the baked top-surface map
        LoadCover();
        if (coverList.Count == 0) return 0;
        var sh = MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift : new Vector3((float)MirrorOrigin.X, (float)MirrorOrigin.Y, (float)MirrorOrigin.Z);
        double dx = p.x + sh.x, dz = p.z + sh.z, dy = p.y + sh.y;
        foreach (var c in coverList)
        {
            if (dx < c.cx || dx > c.cx + c.step * (c.n - 1) || dz < c.cz || dz > c.cz + c.step * (c.n - 1)) continue;
            float minTop = float.MaxValue;
            foreach (var o in ring) minTop = Mathf.Min(minTop, CoverTop(c, dx + o.x * 1.5, dz + o.y * 1.5));
            lastCoverCavern = 1;
            return Mathf.Clamp01((float)((minTop - dy - 3) / 5));
        }
        return 0;
    }
}
