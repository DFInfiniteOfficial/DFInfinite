// Options > Graphics (HDRP) (2026-11-01): the in-game graphics settings of the HDRP mirror client, applied LIVE.
// The Java client (override_ui DfMirrorGraphics, Options > Graphics (HDRP), only with DF64_UNITY_MIRROR=1) persists them in
// its play folder (dfmirror_graphics.properties) and writes the whole set, atomically (temp file + rename), to
//     %TEMP%\DF64MirrorGraphics_<client pid>.ini      (key = value lines, '#' comments; MIRROR_PROTOCOL.md "Graphics settings channel")
// at the client's start and after every change. MirrorGraphicsChannel polls that file's time stamp / size twice a second,
// layers the values over DFMirrorVisuals.ini (MirrorVisualSettings.SetOverrides: every reader that queries the ini per frame
// follows at once) and applies the HDRP-level ones here: quality preset, render scale + upscaler (HDRP dynamic resolution:
// bicubic / FSR 1 / TAA upscale, and NVIDIA DLSS / AMD FSR 2 with their mode + sharpness), anti-aliasing, shadow quality / distance, volumetric fog + clouds, SSR / SSAO / contact
// shadows, view distance, terrain detail distance / density, effects intensity, motion blur, depth of field, vsync, FPS cap
// and the game's own Video Options gamma. No file (old Java client, editor tests) = nothing changes.
// -dfMirrorGraphicsFile <path> reads another file (tests); -dfNoMirrorGraphics ignores the channel.
// DLSS / FSR 2 (2026-11-01, Research/Notes/UPSCALING_DLSS_FSR_RESEARCH.md): the built-in modules com.unity.modules.nvidia / .amd,
// DF_HDRenderPipelineAsset advanced upscalers [DLSS, FSR2]; chosen per camera (HDAdditionalCameraData allow flags + custom
// quality / attributes), falling back DLSS -> FSR 2 -> TAA upscale (at the mode's scale) when the GPU cannot run it. Only HDRP
// types are used (no UnityEngine.NVIDIA / AMD), so this compiles without the modules too (both then report unsupported).
// The other way: %TEMP%\DF64MirrorGraphicsCaps_<client pid>.json (WriteCaps: dlss / fsr2 supported, GPU name) lets the Java
// window grey out what this GPU cannot run.
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using UnityEngine;
using UnityEngine.Rendering;
#if DF_HDRP
using UnityEngine.Rendering.HighDefinition;
#endif

public static class MirrorGraphics
{
    /// <summary>True once a settings file from the Java client was applied.</summary>
    public static bool Active { get; private set; }
    public static int Revision { get; private set; }
    /// <summary>0.5..1: share of the output resolution the world renders at (1 = native, dynamic resolution off).</summary>
    public static float RenderScale { get; private set; } = 1f;
    /// <summary>Camera far plane scale on the client's far plane (0.5..2).</summary>
    public static float ViewDistanceScale { get; private set; } = 1f;
    /// <summary>Scale on the ambient / regional particle effects (0..2).</summary>
    public static float EffectsScale { get; private set; } = 1f;
    public static float DetailDistanceScale { get; private set; } = 1f;
    public static float VegetationDensity { get; private set; } = 1f;
    /// <summary>The game's Video Options gamma (0.5..2, 1 = neutral).</summary>
    public static float Gamma { get; private set; } = 1f;
    /// <summary>-1 = the preset's, 0 low .. 3 ultra (sun shadow map resolution tier + cascades).</summary>
    public static int ShadowLevel { get; private set; } = -1;
    /// <summary>-1 = the preset's, else metres.</summary>
    public static float ShadowDistance { get; private set; } = -1;
    public static string Upscaler { get; private set; } = "taau";
    /// <summary>The upscaler really used after the fallback (dlss / fsr2 / taau / fsr1 / bicubic / cas).</summary>
    public static string UpscalerUsed { get; private set; } = "taau";
    /// <summary>The world's render share our (User slot) scaler returns: RenderScale, or the DLSS / FSR 2 mode's on the TAAU fallback.</summary>
    public static float EffectiveScale { get; private set; } = 1f;
    public static string AntiAliasing { get; private set; } = "";
    public static bool MotionBlur { get; private set; }
    public static bool DepthOfField { get; private set; } = true;
    static Dictionary<string, string> kv = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
    static bool scalerSet, partnerWasActive;
    static string lastUpscalerLog;

    public static string Get(string key, string def) => kv.TryGetValue(key, out var v) ? v : def;
    public static bool Has(string key) => kv.ContainsKey(key);
    static float F(string key, float def, float lo, float hi)
    {
        return kv.TryGetValue(key, out var v) && float.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out var f) && !float.IsNaN(f) ? Mathf.Clamp(f, lo, hi) : def;
    }
    static bool B(string key, bool def)
    {
        if (!kv.TryGetValue(key, out var v)) return def;
        v = v.Trim().ToLowerInvariant();
        return v == "1" || v == "true" || v == "on" || v == "yes";
    }
    static int Level(string v, int def)
    {
        switch ((v ?? "").Trim().ToLowerInvariant()) { case "low": return 0; case "medium": return 1; case "high": return 2; case "ultra": return 3; default: return def; }
    }

    /// <summary>Parse key = value text (the channel file).</summary>
    public static Dictionary<string, string> Parse(string text)
    {
        var d = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var raw in (text ?? "").Split('\n'))
        {
            var line = raw; int c = line.IndexOf('#'); if (c >= 0) line = line.Substring(0, c);
            int eq = line.IndexOf('='); if (eq <= 0) continue;
            var k = line.Substring(0, eq).Trim(); var val = line.Substring(eq + 1).Trim();
            if (k.Length > 0) d[k] = val;
        }
        return d;
    }

    /// <summary>Apply a full settings set (the channel, tests). Keys not in the set fall back to the ini / defaults.</summary>
    public static void Apply(Dictionary<string, string> set)
    {
        kv = set ?? new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        Active = true; Revision++;
        // keys that ARE DFMirrorVisuals.ini keys go straight into it (live for every per-frame reader)
        var ini = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var p in kv) if (Array.Exists(MirrorVisualSettings.Defaults, d => string.Equals(d.key, p.Key, StringComparison.OrdinalIgnoreCase))) ini[p.Key] = p.Value;
        if (kv.TryGetValue("contact_shadows", out var cs)) ini["hdrp_contact_shadows"] = cs;
        if (kv.TryGetValue("god_rays", out var gr)) ini["light_shafts"] = gr;
        if (kv.TryGetValue("ground_weather_layer", out var gw)) ini["ground_weather_layer"] = gw;
        MirrorVisualSettings.SetOverrides(ini);

        RenderScale = F("render_scale", 100f, 50f, 100f) / 100f;
        Upscaler = Get("upscaler", "taau").Trim().ToLowerInvariant();
        AntiAliasing = Get("aa", "").Trim().ToLowerInvariant();
        ViewDistanceScale = F("view_distance", 100f, 50f, 200f) / 100f;
        DetailDistanceScale = F("detail_distance", 100f, 25f, 250f) / 100f;
        VegetationDensity = F("vegetation_density", 100f, 0f, 100f) / 100f;
        EffectsScale = F("effects_intensity", 100f, 0f, 200f) / 100f;
        Gamma = F("gamma", 1f, 0.5f, 2f);
        ShadowLevel = Level(Get("shadow_quality", ""), -1);
        ShadowDistance = Has("shadow_distance") ? F("shadow_distance", 1000f, 50f, 2000f) : -1;
        MotionBlur = B("motion_blur", false);
        DepthOfField = B("depth_of_field", true);

        // quality preset (MirrorQuality / MirrorHd.ApplyQuality); the per-feature settings are applied on top of it
        var preset = Get("hdrp_preset", null);
        if (!string.IsNullOrEmpty(preset) && MirrorQuality.Find(preset).name != MirrorQuality.Active.name) MirrorQuality.Apply(preset);
        MirrorHd.RefreshQuality();
        MirrorHd.SetupCamera(Camera.main, MirrorQuality.Active.aaQuality == UnityEngine.Rendering.Universal.AntialiasingQuality.High ? 2 : MirrorQuality.Active.aaQuality == UnityEngine.Rendering.Universal.AntialiasingQuality.Medium ? 1 : 0);
        foreach (var t in Terrain.activeTerrains) ApplyTerrain(t);
        if (MirrorAtmosphere.Instance) MirrorAtmosphere.Instance.RefreshStrengths();
        MirrorPerf.SetUser(Has("vsync") ? B("vsync", false) : (bool?)null, Has("fps_cap") ? Mathf.RoundToInt(F("fps_cap", 0f, 0f, 1000f)) : -1);
        Debug.Log($"[DFMirror] graphics settings rev {Revision}: preset {MirrorQuality.Active.name}, scale {RenderScale:P0} ({Upscaler}), AA {(AntiAliasing.Length > 0 ? AntiAliasing : "preset")}, shadows {(ShadowLevel < 0 ? "preset" : ShadowLevel.ToString())} to {(ShadowDistance < 0 ? "preset" : ShadowDistance + " m")}, " +
                  $"vol fog {Get("volumetric_fog", "-")}/{Get("volumetric_quality", "-")}, clouds {Get("volumetric_clouds", "-")}/{Get("cloud_quality", "-")}, SSR {Get("ssr", "-")}, SSAO {Get("ssao", "-")}, contact {Get("contact_shadows", "-")}, view x{ViewDistanceScale:F2}, detail x{DetailDistanceScale:F2} density {VegetationDensity:P0}, lodBias {Get("lod_bias", "-")}, " +
                  $"effects x{EffectsScale:F2}, motion blur {MotionBlur}, DOF {DepthOfField}, vsync {Get("vsync", "-")}, fps cap {Get("fps_cap", "-")}, gamma {Gamma:F2}");
    }

    // ---- terrain detail (per loaded tile: MirrorQuality.ApplyTerrain, and live for the loaded ones)
    static readonly Dictionary<int, float> tileDetail = new Dictionary<int, float>();
    public static void ApplyTerrain(Terrain t)
    {
        if (!t || !Active) return;
        int id = t.GetInstanceID();
        if (!tileDetail.TryGetValue(id, out var baseDist)) { baseDist = t.detailObjectDistance; tileDetail[id] = baseDist; }
        t.detailObjectDistance = Mathf.Clamp(baseDist * DetailDistanceScale, 10f, 250f);
        t.detailObjectDensity = VegetationDensity;
    }

#if DF_HDRP
    /// <summary>Per camera setup (MirrorHd.SetupCamera): AA, frame settings, dynamic resolution.</summary>
    public static void ApplyCamera(Camera cam, HDAdditionalCameraData hc)
    {
        if (!Active || !cam || hc == null) return;
        switch (AntiAliasing)
        {
            case "off": case "none": hc.antialiasing = HDAdditionalCameraData.AntialiasingMode.None; break;
            case "fxaa": hc.antialiasing = HDAdditionalCameraData.AntialiasingMode.FastApproximateAntialiasing; break;
            case "smaa": hc.antialiasing = HDAdditionalCameraData.AntialiasingMode.SubpixelMorphologicalAntiAliasing; break;
            case "taa": hc.antialiasing = HDAdditionalCameraData.AntialiasingMode.TemporalAntialiasing; hc.TAAQuality = HDAdditionalCameraData.TAAQualityLevel.High; break;
        }
        Frame(hc, FrameSettingsField.MotionBlur, MotionBlur);
        Frame(hc, FrameSettingsField.DepthOfField, DepthOfField);
        if (Has("ssr")) { Frame(hc, FrameSettingsField.SSR, B("ssr", true)); }
        if (Has("ssao")) Frame(hc, FrameSettingsField.SSAO, B("ssao", true));
        if (Has("contact_shadows")) Frame(hc, FrameSettingsField.ContactShadows, B("contact_shadows", false));
        if (Has("volumetric_fog")) Frame(hc, FrameSettingsField.Volumetrics, B("volumetric_fog", true));
        if (Has("volumetric_clouds")) Frame(hc, FrameSettingsField.VolumetricClouds, B("volumetric_clouds", true));
        // upscaler: NVIDIA DLSS / AMD FSR 2 (HDRP advanced upscalers; the asset's list is [DLSS, FSR2], each camera takes the
        // first one it allows and the GPU supports) with the fallback DLSS -> FSR 2 -> TAA upscale, else the software path
        bool dlssOk = HDDynamicResolutionPlatformCapabilities.DLSSDetected, fsr2Ok = HDDynamicResolutionPlatformCapabilities.FSR2Detected;
        string use = Upscaler;
        if (use == "dlss" && !dlssOk) use = fsr2Ok ? "fsr2" : "taau_mode";
        if (use == "fsr2" && !fsr2Ok) use = "taau_mode";
        bool partner = use == "dlss" || use == "fsr2";
        string mode = Get("upscaler_quality", "quality").Trim().ToLowerInvariant().Replace(" ", "_");
        bool ultra = mode == "ultra_performance" || mode == "ultraperformance";
        // the modes' render shares (DLSS / FSR 2 optimal settings): Quality 1/1.5, Balanced 1/1.7, Performance 1/2, Ultra 1/3
        float modeScale = mode == "balanced" ? 1f / 1.7f : mode == "performance" ? 0.5f : ultra ? 1f / 3f : 1f / 1.5f;
        float sharp = F("upscaler_sharpness", use == "fsr2" ? 0f : 50f, 0f, 100f) / 100f;
        hc.allowDeepLearningSuperSampling = use == "dlss";
        hc.allowFidelityFX2SuperResolution = use == "fsr2";
        if (use == "dlss")
        {
            // UnityEngine.NVIDIA.DLSSQuality: MaximumPerformance 0, Balanced 1, MaximumQuality 2, UltraPerformance 3
            hc.deepLearningSuperSamplingUseCustomQualitySettings = true;
            hc.deepLearningSuperSamplingQuality = mode == "balanced" ? 1u : mode == "performance" ? 0u : ultra ? 3u : 2u;
            hc.deepLearningSuperSamplingUseCustomAttributes = true;
            hc.deepLearningSuperSamplingUseOptimalSettings = true;
            hc.deepLearningSuperSamplingSharpening = sharp;
        }
        else if (use == "fsr2")
        {
            // UnityEngine.AMD.FSR2Quality: Quality 0, Balanced 1, Performance 2, UltraPerformance 3. HDRP 17.0.3 quirk: FSR2Pass
            // reads the camera's quality only with UseCustomAttributes (HDRenderPipeline reads the optimal-settings flag with
            // UseCustomQualitySettings; Unity issue "FSR2 mode override does not change the FSR2 mode...") - so both are set
            hc.fidelityFX2SuperResolutionUseCustomQualitySettings = true;
            hc.fidelityFX2SuperResolutionUseCustomAttributes = true;
            hc.fidelityFX2SuperResolutionQuality = mode == "balanced" ? 1u : mode == "performance" ? 2u : ultra ? 3u : 0u;
            hc.fidelityFX2SuperResolutionUseOptimalSettings = true;
            hc.fidelityFX2SuperResolutionEnableSharpening = sharp > 0.001f;
            hc.fidelityFX2SuperResolutionSharpening = sharp;
        }
        // render scale: HDRP software dynamic resolution (enabled in DF_HDRenderPipelineAsset, 33..100 %; off at 100 % without
        // DLSS / FSR 2). DLSS / FSR 2 install their own (System slot) scaler for their mode; leaving them, ours (User) is put back.
        EffectiveScale = use == "taau_mode" ? modeScale : RenderScale;
        bool drs = partner || EffectiveScale < 0.995f;
        hc.allowDynamicResolution = drs;
        if (!scalerSet) { DynamicResolutionHandler.SetDynamicResScaler(() => EffectiveScale * 100f, DynamicResScalePolicyType.ReturnsPercentage); scalerSet = true; }
        if (!partner && partnerWasActive) DynamicResolutionHandler.SetActiveDynamicScalerSlot(DynamicResScalerSlot.User);
        partnerWasActive = partner;
        if (use == "taau_mode") use = "taau";
        UpscalerUsed = use;
        var filter = use == "fsr" || use == "fsr1" ? DynamicResUpscaleFilter.EdgeAdaptiveScalingUpres
                   : use == "bicubic" || use == "catmullrom" ? DynamicResUpscaleFilter.CatmullRom
                   : use == "cas" ? DynamicResUpscaleFilter.ContrastAdaptiveSharpen
                   : DynamicResUpscaleFilter.TAAU;
        DynamicResolutionHandler.SetUpscaleFilter(cam, filter);
        string detail = partner ? mode + ", sharpness " + sharp.ToString("F2", CultureInfo.InvariantCulture) : "scale " + Mathf.RoundToInt(EffectiveScale * 100f) + " %";
        string log = $"[DFMirror] upscaler: requested {Upscaler}, using {use} ({detail}; dlss={(dlssOk ? 1 : 0)}, fsr2={(fsr2Ok ? 1 : 0)})";
        if (log != lastUpscalerLog) { lastUpscalerLog = log; Debug.Log(log); }
    }

    static void Frame(HDAdditionalCameraData hc, FrameSettingsField f, bool on)
    {
        hc.customRenderingSettings = true;
        hc.renderingPathCustomFrameSettingsOverrideMask.mask[(uint)f] = true;
        hc.renderingPathCustomFrameSettings.SetEnabled(f, on);
    }

    /// <summary>The volume-level settings, on top of the preset (MirrorHd.ApplyQuality calls this last).</summary>
    public static void ApplyVolume(ScreenSpaceAmbientOcclusion ao, ScreenSpaceReflection ssr, ContactShadows contact, Fog fog, VolumetricClouds vc, HDShadowSettings shadows, LiftGammaGain lgg, ref float shadowDistance)
    {
        if (!Active) return;
        if (Has("ssao") && ao) ao.active = B("ssao", true);
        if (Has("ssr") && ssr) ssr.active = B("ssr", true);
        if (Has("contact_shadows") && contact) contact.active = B("contact_shadows", false);
        if (fog)
        {
            if (Has("volumetric_fog")) fog.enableVolumetricFog.Override(B("volumetric_fog", true) && !MirrorArgs.Has("-dfMirrorNoVolFog"));
            int q = Level(Get("volumetric_quality", ""), -1);
            if (q >= 0) fog.quality.Override(Mathf.Min(q, 2));
        }
        if (vc)
        {
            var cq = Get("cloud_quality", "").Trim().ToLowerInvariant();
            if (cq == "low" || cq == "performance") vc.cloudSimpleMode.Override(VolumetricClouds.CloudSimpleMode.Performance);
            else if (cq.Length > 0) vc.cloudSimpleMode.Override(VolumetricClouds.CloudSimpleMode.Quality);
        }
        if (shadows && ShadowLevel >= 0) shadows.cascadeShadowSplitCount.Override(ShadowLevel == 0 ? 2 : ShadowLevel == 1 ? 3 : 4);
        if (ShadowDistance > 0) shadowDistance = ShadowDistance;
        if (lgg)
        {
            // the game's gamma (pow(c, 1/g) in the DX11 client): HDRP's gamma offset, brighter mid tones above 1
            float w = Mathf.Clamp((Gamma - 1f) * 0.6f, -0.6f, 0.6f);
            lgg.active = Mathf.Abs(w) > 0.001f;
            lgg.gamma.Override(new Vector4(1f, 1f, 1f, w));
        }
    }

    /// <summary>Sun shadow map resolution tier (MirrorHd.ApplySun).</summary>
    public static void ApplySun(HDAdditionalLightData hd)
    {
        if (!Active || !hd || ShadowLevel < 0) return;
        hd.SetShadowResolutionOverride(false);
        hd.SetShadowResolutionLevel(ShadowLevel);
    }
#endif
}

/// <summary>Polls the Java client's graphics settings file and applies it (see MirrorGraphics).</summary>
public class MirrorGraphicsChannel : MonoBehaviour
{
    public static MirrorGraphicsChannel Instance { get; private set; }
    public string Path { get; private set; }
    DateTime lastWrite; long lastLen = -1; float nextPoll;

    public static void Install(GameObject rig)
    {
        if (MirrorArgs.Has("-dfNoMirrorGraphics") || !rig || rig.GetComponent<MirrorGraphicsChannel>()) return;
        rig.AddComponent<MirrorGraphicsChannel>();
    }

    public static string DefaultPath()
    {
        var arg = MirrorArgs.Get("-dfMirrorGraphicsFile");
        if (!string.IsNullOrEmpty(arg)) return arg;
        int pid = BossFxChannel.ClientPid();
        if (pid <= 0) return null;
        string tmp = Environment.GetEnvironmentVariable("TEMP");
        if (string.IsNullOrEmpty(tmp)) tmp = System.IO.Path.GetTempPath();
        return System.IO.Path.Combine(tmp, "DF64MirrorGraphics_" + pid + ".ini");
    }

    void Awake()
    {
        Instance = this;
        Path = DefaultPath();
        Debug.Log("[DFMirror] graphics settings channel: " + (Path ?? "no client pid (off)"));
    }

    void OnDestroy() { if (Instance == this) Instance = null; }

    // ---- the other way: what this GPU can run, for the Java window (it greys out unsupported upscalers)
    //   %TEMP%\DF64MirrorGraphicsCaps_<client pid>.json  {"version": 1, "dlss": bool, "fsr2": bool, "gpu": "...", "vendor": "...",
    //   "api": "Direct3D11", "unity_pid": n}; written (temp file + rename) once HDRP is up, again only if a value changes.
    //   With -dfMirrorGraphicsFile: <that file>.caps.json.
    string capsWritten;
    public static string CapsPath(string channelPath)
    {
        if (string.IsNullOrEmpty(channelPath)) return null;
        int pid = BossFxChannel.ClientPid();
        return pid > 0 && string.IsNullOrEmpty(MirrorArgs.Get("-dfMirrorGraphicsFile"))
            ? System.IO.Path.Combine(System.IO.Path.GetDirectoryName(channelPath), "DF64MirrorGraphicsCaps_" + pid + ".json")
            : channelPath + ".caps.json";
    }

    static string Json(string s)
    {
        var sb = new System.Text.StringBuilder("\"");
        foreach (var ch in s ?? "") { if (ch == '"' || ch == '\\') sb.Append('\\'); if (ch >= ' ') sb.Append(ch); }
        return sb.Append('"').ToString();
    }

    void WriteCaps()
    {
        if (Time.frameCount < 3) return;   // HDRP detects DLSS / FSR 2 when the pipeline is created
        bool dlss = false, fsr2 = false;
#if DF_HDRP
        dlss = UnityEngine.Rendering.HighDefinition.HDDynamicResolutionPlatformCapabilities.DLSSDetected;
        fsr2 = UnityEngine.Rendering.HighDefinition.HDDynamicResolutionPlatformCapabilities.FSR2Detected;
#endif
        string text = "{\"version\": 1, \"dlss\": " + (dlss ? "true" : "false") + ", \"fsr2\": " + (fsr2 ? "true" : "false") +
                      ", \"gpu\": " + Json(SystemInfo.graphicsDeviceName) + ", \"vendor\": " + Json(SystemInfo.graphicsDeviceVendor) +
                      ", \"api\": " + Json(SystemInfo.graphicsDeviceType.ToString()) + ", \"unity_pid\": " + System.Diagnostics.Process.GetCurrentProcess().Id + "}\n";
        if (text == capsWritten) return;
        capsWritten = text;
        var path = CapsPath(Path);
        if (path == null) return;
        try
        {
            var tmp = path + ".tmp";
            File.WriteAllText(tmp, text, new System.Text.UTF8Encoding(false));
            if (File.Exists(path)) File.Delete(path);
            File.Move(tmp, path);
            Debug.Log("[DFMirror] graphics caps -> " + path + ": dlss=" + (dlss ? 1 : 0) + ", fsr2=" + (fsr2 ? 1 : 0) + ", gpu " + SystemInfo.graphicsDeviceName);
        }
        catch (Exception e) { Debug.LogWarning("[DFMirror] graphics caps: " + e.Message); }
    }

    void Update()
    {
        float now = Time.realtimeSinceStartup;
        if (string.IsNullOrEmpty(Path) || now < nextPoll) return;
        nextPoll = now + 0.5f;
        WriteCaps();
        try
        {
            var fi = new FileInfo(Path);
            if (!fi.Exists) return;
            if (fi.LastWriteTimeUtc == lastWrite && fi.Length == lastLen) return;
            string text;
            using (var fs = new FileStream(Path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete))
            using (var rd = new StreamReader(fs)) text = rd.ReadToEnd();
            lastWrite = fi.LastWriteTimeUtc; lastLen = fi.Length;
            MirrorGraphics.Apply(MirrorGraphics.Parse(text));
        }
        catch (Exception e) { Debug.LogWarning("[DFMirror] graphics settings: " + e.Message); nextPoll = now + 2f; }
    }
}
