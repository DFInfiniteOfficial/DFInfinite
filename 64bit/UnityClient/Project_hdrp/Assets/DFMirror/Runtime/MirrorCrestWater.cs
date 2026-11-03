// Build7 (2026-10-26): the world chat's Crest 5 water (World.unity "Crest Water (Darkfall sea level)": WaterRenderer +
// DFUnderwater + DFWaterWeather) driven by the mirror. Called from MirrorEnvironment.Apply every frame.
//  * Viewer: Crest renders / simulates only for its viewer camera (MultipleViewpoints off) - pinned to the mirror's main
//    camera (the client-driven one), never the first-person overlay camera or a tile camera.
//  * Underwater: the client's own flag (v1.5 waterFlags bit1 CameraUnderwater) switches Crest's underwater effect. DFUnderwater
//    is disabled here: its cave test raycasts against tile colliders, which the mirror strips (DFMirrorSceneProcessor), so in
//    the mirror it would turn Shoal's sea caves into deep water. The client knows when the eye is really in water.
//    While Crest is active MirrorEnvironment switches off our flat MirrorUnderwater pass and its murky fog (no double effect);
//    scenes without a Crest water keep MirrorUnderwater as before.
//  * Weather: DFWaterWeather.SetWeather from the mirrored storm / rain / cloud (0.35 normal day .. 1 storm), quantized so
//    Crest's FFT spectra are not rebuilt every frame while the values ease.
//  * Reflections: Crest's chunks use only the DEFAULT reflection (ReflectionProbeUsage.Off), which the player never generated
//    (black sea in the first Build7) - MirrorEnvProbe now renders it from our sky.
//  * Floating origin: the water object sits at (0, SeaLevel, 0) and Crest follows its viewer, so MirrorWorldStreamer's
//    horizontal 1024 m re-centres need nothing; Crest's teleport detection re-warms its sims on the jump.
using DFMirror;
using UnityEngine;
using WaveHarmonic.Crest;

public static class MirrorCrestWater
{
    static WaterRenderer water; static DFUnderwater dfUnder; static DFWaterWeather weather;
    static bool searched; static int searchFrame = -1000;
    static float appliedStrength = -1;
    static float appliedSwell = -1;
    static bool hooked;
    public static float underwaterExtinction = 0.3f;
    public static bool Active => water && water.isActiveAndEnabled;
    public static bool Underwater { get; private set; }
    public static WaterRenderer Water => water;

    static void Find()
    {
        if (water && searched) return;
        if (searched && Time.frameCount - searchFrame < 120) return;   // none in this scene: look again every ~2 s at most
        searched = true; searchFrame = Time.frameCount;
        water = Object.FindFirstObjectByType<WaterRenderer>();
        dfUnder = water ? water.GetComponent<DFUnderwater>() : null;
        weather = water ? water.GetComponent<DFWaterWeather>() : null;
        appliedStrength = -1; appliedSwell = -1;
        if (water && !hooked)
        {
            // Underwater fog: the world chat's DF_CrestWater absorption (~1/m red, 0.6/m green) blacks out a lake 5 m down
            // (their README: "underwater fog tuning (too dense)"). Thin only the underwater VOLUME (Crest's extinction
            // multiplier on the underwater material, set after Crest copies the surface material into it every frame); the
            // surface look stays the world chat's. -dfCrestUnderwaterExtinction <0..1> (default 0.3).
            hooked = true;
            float ext = float.TryParse(MirrorArgs.Get("-dfCrestUnderwaterExtinction"), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var e) ? e : underwaterExtinction;
            int id = Shader.PropertyToID("_Crest_ExtinctionMultiplier");
            UnderwaterRenderer.AfterCopyMaterial += (w, m) => { if (m && m.HasProperty(id)) m.SetFloat(id, ext); };
            Debug.Log($"[DFMirror] Crest underwater extinction x{ext}");
        }
        if (water)
        {
            // diagnostics (player builds): -dfCrestOff depth,clip,level,foam
            var off = MirrorArgs.Get("-dfCrestOff") ?? "";
            if (off.Contains("depth")) water.DepthLod.Enabled = false;
            if (off.Contains("clip")) water.ClipLod.Enabled = false;
            if (off.Contains("level")) water.LevelLod.Enabled = false;
            if (off.Contains("foam")) water.FoamLod.Enabled = false;
            if (off.Contains("weather") && weather) weather.enabled = false;
            var m = water.Material;
            Debug.Log($"[DFMirror] Crest water found: {water.name} at y {water.transform.position.y:F2}, weather {(weather ? "yes" : "no")}, " +
                $"material {(m ? m.name + " / " + (m.shader ? m.shader.name + (m.shader.isSupported ? "" : " UNSUPPORTED") : "no shader") + " keywords [" + string.Join(" ", m.shaderKeywords) + "]" : "none")}, " +
                $"lods {water.LodLevels}, depth {water.DepthLod.Enabled}, foam {water.FoamLod.Enabled}, clip {water.ClipLod.Enabled}, level {water.LevelLod.Enabled}, " +
                $"opaqueTex {(UnityEngine.Rendering.GraphicsSettings.currentRenderPipeline as UnityEngine.Rendering.Universal.UniversalRenderPipelineAsset)?.supportsCameraOpaqueTexture}, quality {QualitySettings.names[QualitySettings.GetQualityLevel()]}");
        }
    }

    // polish 2026-10-28: Crest planar reflections (trees / shore mirrored on calm water) on the ultra preset only (one extra
    // reflection camera). Crest exposes the switch only internally: _Enabled + SetEnabled(previous, current) by reflection.
    static bool planarApplied, planarWanted;
    static void PlanarReflections(bool on)
    {
        if (planarApplied && planarWanted == on) return;
        planarApplied = true; planarWanted = on;
        try
        {
            var r = water.Reflections; if (r == null) return;
            var t = r.GetType(); const System.Reflection.BindingFlags bf = System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Public;
            var f = t.GetField("_Enabled", bf); var set = t.GetMethod("SetEnabled", bf);
            if (f == null || set == null) { Debug.LogWarning("[DFMirror] Crest planar reflections: switch not found"); return; }
            bool prev = (bool)f.GetValue(r); if (prev == on) return;
            if (on) NonRecursive(r, t, bf);
            f.SetValue(r, on); set.Invoke(r, new object[] { prev, on });
            var m = water.Material;
            if (m && m.HasProperty("_Crest_PlanarReflectionsEnabled"))
            {
                m.SetFloat("_Crest_PlanarReflectionsEnabled", on ? 1 : 0);   // the asset material (editor: put back to 0 on quit so the asset stays as authored)
                if (on && Application.isEditor) Application.quitting += () => { if (m) m.SetFloat("_Crest_PlanarReflectionsEnabled", 0); };
            }
            Debug.Log($"[DFMirror] Crest planar reflections {(on ? "on" : "off")} (preset {MirrorQuality.Current})");
        }
        catch (System.Exception e) { Debug.LogWarning("[DFMirror] Crest planar reflections: " + e.Message); }
    }

    // 2026-11-01 DLSS fix: by default (Unity 6) Crest renders the reflection camera RECURSIVELY, from beginCameraRendering of
    // the main camera - which HDRP raises inside its culling of the main camera, after the main camera's dynamic resolution
    // was set up. That nested HDRP frame breaks the main camera's dynamic-resolution state, so with any render scale below
    // 100 % (DLSS, FSR 2, TAA upscale at a scale) the screen showed the low-res frame's corner blown up to full size: the world
    // ~1.5x too big and pushed right / down (offline repro, Editor/DFMirrorUpscaleTest.RunWorld: marker 250 px at the centre
    // natively, 375 px off-centre with DLSS / FSR 2 / TAAU 67 % on ultra; correct with -dfCrestNoPlanar). Crest's own
    // "Disable Recursive Rendering" debug switch renders the reflection in LateUpdate instead (its own frame, before the main
    // camera; Crest: "one-frame delay" at most). -dfCrestRecursive keeps Crest's default.
    static void NonRecursive(object r, System.Type t, System.Reflection.BindingFlags bf)
    {
        if (MirrorArgs.Has("-dfCrestRecursive")) return;
        var dbg = t.GetField("_Debug", bf)?.GetValue(r);
        var nr = dbg?.GetType().GetField("_DisableRecursiveRendering", bf);
        if (nr == null) { Debug.LogWarning("[DFMirror] Crest planar reflections: recursive-rendering switch not found (DLSS / FSR 2 / render scale < 100 % will zoom the world)"); return; }
        nr.SetValue(dbg, true);
        Debug.Log("[DFMirror] Crest planar reflections: rendered in LateUpdate (not recursively inside the main camera: keeps DLSS / FSR 2 / TAAU at the right size)");
    }

    /// <returns>true when a Crest water drives the scene (MirrorUnderwater must stay off)</returns>
    public static bool Apply(in MirrorHeader h, Transform follow, float cloud, float rain, float storm)
    {
        Find();
        if (!Active) { Underwater = false; return false; }
        var cam = follow ? follow.GetComponent<Camera>() : null;
        if (cam && water.Viewer != cam) water.Viewer = cam;
        if (dfUnder && dfUnder.enabled) dfUnder.enabled = false;

        PlanarReflections(MirrorQuality.Current == "ultra" && !MirrorArgs.Has("-dfCrestNoPlanar"));
        // modern ocean: MirrorOcean decides from the formula surface at the (pushed) eye; otherwise the client's own flag
        bool under = MirrorOcean.Active ? MirrorOcean.UnderwaterWanted : h.CameraUnderwater;
        if (under != Underwater || water.Underwater.Enabled != under) { Underwater = under; water.Underwater.Enabled = under; }

        if (weather)
        {
            float s = Mathf.Clamp01(Mathf.Max(0.35f + 0.15f * cloud, 0.35f + 0.3f * rain, Mathf.Lerp(0.35f, 1f, storm)));
            s = Mathf.Round(s * 50f) / 50f;
            if (!Mathf.Approximately(s, appliedStrength)) { appliedStrength = s; weather.SetWeather(s, weather.windDirection); }
            // Swell (long sea rollers) rises with the storm: default 0.5, maxed in a full storm (owner request).
            float sw = Mathf.Round(Mathf.Lerp(0.5f, 1f, Mathf.Clamp01(storm)) * 50f) / 50f;
            if (!Mathf.Approximately(sw, appliedSwell)) { appliedSwell = sw; weather.SetSwell(sw, weather.swellDirection); }
        }
        return true;
    }
}
