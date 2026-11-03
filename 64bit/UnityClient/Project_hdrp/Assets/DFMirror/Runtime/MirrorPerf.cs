// WAVE-B (2026-10-26) performance controls for the mirror player:
//  * MirrorQuality - -dfMirrorQuality low|medium|high|ultra (default high). Applied in memory to the active URP asset (the
//    pipeline is NOT swapped: swapping it reset the environment lighting - everything lavender-white; the editor gets the
//    original values back on exit, a player never saves) + the main camera's AA + lodBias + terrain (MirrorWorldStreamer.OnLoaded).
//      high  = the Build3/Build4 look minus waste: no double AA (SMAA High only, the 2x MSAA under it dropped), 4 x 4096
//              shadow cascades as before but never further than the camera far plane (the client's fogged far is ~380 m,
//              shadows to 512 m were drawn into fog / beyond the far plane), lodBias / soft shadows / HDR unchanged.
//      ultra = exactly the old settings (MSAA 2x + SMAA High, 512 m shadows regardless of the far plane).
//      medium / low = cheaper options (smaller / fewer cascades, shorter shadows, SMAA Medium / FXAA, lower lodBias, terrain).
//  * MirrorPerf - frame pacing: Unity runs at the client's world-frame rate (measured from frameIndex / gameTime), capped by
//    -dfMirrorFps (default: the monitor refresh, 30..240) instead of a free-running 120; 30 fps while the client publishes
//    nothing (paused / connecting). MirrorReader waits up to 3 ms for the next client frame when it is due, so a 60 Hz client
//    and a 60 Hz Unity do not drift into duplicate / skipped frames. -dfMirrorPace off = old behaviour (fixed target rate).
//    FPS readout: a log line every 10 s in Player.log ("[DFMirror] perf: ..."); -dfMirrorShowFps (or -dfMirrorFps-show) adds
//    a small corner text.
using System;
using System.Reflection;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.Universal;
using UnityEngine.UI;

public static class MirrorQuality
{
    public struct Preset
    {
        public string name;
        public int shadowRes, cascades, msaa; public float shadowDistance; public bool capShadowsToFar;
        public AntialiasingMode aa; public AntialiasingQuality aaQuality;
        public float lodBias; public int softShadowQuality; // 0 = keep the asset's, 1 low, 2 medium, 3 high; -1 = soft shadows off
        public float terrainPixelError, treeBillboardDistance, detailDistance; // 0 = keep the tile's value
        public bool probeRefresh;
    }

    public static readonly Preset Low = new Preset { name = "low", shadowRes = 1024, cascades = 2, msaa = 1, shadowDistance = 120, capShadowsToFar = true, aa = AntialiasingMode.FastApproximateAntialiasing, aaQuality = AntialiasingQuality.Low, lodBias = 1f, softShadowQuality = -1, terrainPixelError = 8, treeBillboardDistance = 150, detailDistance = 60, probeRefresh = false };
    public static readonly Preset Medium = new Preset { name = "medium", shadowRes = 2048, cascades = 3, msaa = 1, shadowDistance = 220, capShadowsToFar = true, aa = AntialiasingMode.SubpixelMorphologicalAntiAliasing, aaQuality = AntialiasingQuality.Medium, lodBias = 1.5f, softShadowQuality = 1, terrainPixelError = 5, treeBillboardDistance = 220, detailDistance = 90, probeRefresh = true };
    public static readonly Preset High = new Preset { name = "high", shadowRes = 4096, cascades = 4, msaa = 1, shadowDistance = 512, capShadowsToFar = true, aa = AntialiasingMode.SubpixelMorphologicalAntiAliasing, aaQuality = AntialiasingQuality.High, lodBias = 2f, softShadowQuality = 0, probeRefresh = true };
    public static readonly Preset Ultra = new Preset { name = "ultra", shadowRes = 4096, cascades = 4, msaa = 2, shadowDistance = 512, capShadowsToFar = false, aa = AntialiasingMode.SubpixelMorphologicalAntiAliasing, aaQuality = AntialiasingQuality.High, lodBias = 2f, softShadowQuality = 0, probeRefresh = true };

    public static Preset Active { get; private set; } = High;
    public static string Current => Active.name;
    static UniversalRenderPipelineAsset original, copy;
    static float appliedShadowDistance = -1;

    public static Preset Find(string name)
    {
        switch ((name ?? "").Trim().ToLowerInvariant())
        {
            case "low": case "0": return Low;
            case "medium": case "med": case "1": return Medium;
            case "ultra": case "3": return Ultra;
            default: return High;
        }
    }

    /// <summary>Apply a preset by name (bootstrap, tests). Unknown names = high.</summary>
    public static void Apply(string name) => Apply(Find(name));

    public static void Apply(Preset p)
    {
        Active = p;
        var active = QualitySettings.renderPipeline as UniversalRenderPipelineAsset ?? GraphicsSettings.defaultRenderPipeline as UniversalRenderPipelineAsset;
        if (active && active != copy)
        {
            copy = active;                                   // modified in place
            original = UnityEngine.Object.Instantiate(active); // snapshot of the authored values (restore + reference)
            original.name = active.name + " (authored values)";
        }
        if (copy)
        {
            copy.mainLightShadowmapResolution = p.shadowRes;
            copy.shadowCascadeCount = p.cascades;
            if (p.cascades == 2) copy.cascade2Split = 0.25f;
            if (p.cascades == 3) copy.cascade3Split = new Vector2(0.1f, 0.3f);
            if (p.cascades == 4) copy.cascade4Split = original.cascade4Split;
            copy.msaaSampleCount = p.msaa;
            copy.additionalLightsShadowmapResolution = Mathf.Min(original.additionalLightsShadowmapResolution, 2048); // effect lights cast no shadows
            SetField(copy, "m_SoftShadowsSupported", p.softShadowQuality >= 0 ? GetField(original, "m_SoftShadowsSupported") : false);
            if (p.softShadowQuality > 0) SetEnum(copy, "m_SoftShadowQuality", p.softShadowQuality);
            else if (p.softShadowQuality == 0) SetField(copy, "m_SoftShadowQuality", GetField(original, "m_SoftShadowQuality"));
            appliedShadowDistance = -1;
            UpdateShadowDistance(Camera.main ? Camera.main.farClipPlane : p.shadowDistance);
        }
        QualitySettings.lodBias = p.lodBias;
        ApplyCamera(Camera.main);
        Debug.Log($"[DFMirror] quality preset '{p.name}': shadows {p.cascades}x{p.shadowRes} to {(p.capShadowsToFar ? "min(" + p.shadowDistance + " m, far plane)" : p.shadowDistance + " m")}, MSAA {p.msaa}x, camera AA {p.aa} {p.aaQuality}, lodBias {p.lodBias}");
    }

    public static void ApplyCamera(Camera cam)
    {
        if (!cam) return;
        if (MirrorHd.On) { MirrorHd.SetupCamera(cam, Active.aaQuality == AntialiasingQuality.High ? 2 : Active.aaQuality == AntialiasingQuality.Medium ? 1 : 0); return; }
        var d = cam.GetUniversalAdditionalCameraData();
        d.antialiasing = Active.aa; d.antialiasingQuality = Active.aaQuality;
        cam.allowMSAA = Active.msaa > 1;
    }

    /// <summary>Shadows only as far as the camera can see (the client's far plane), re-applied when it changes by more than 5%.</summary>
    public static void UpdateShadowDistance(float farPlane)
    {
        if (!copy) return;
        float d = Active.capShadowsToFar && farPlane > 1 ? Mathf.Min(Active.shadowDistance, farPlane) : Active.shadowDistance;
        if (appliedShadowDistance > 0 && Mathf.Abs(d - appliedShadowDistance) < appliedShadowDistance * 0.05f) return;
        appliedShadowDistance = d; copy.shadowDistance = d;
    }

    /// <summary>Editor play mode / tests: put the project's own pipeline asset back (the copy is never saved).</summary>
    public static void RestoreForEditor()
    {
        if (copy && original)
        {
            copy.mainLightShadowmapResolution = original.mainLightShadowmapResolution; copy.shadowCascadeCount = original.shadowCascadeCount;
            copy.cascade2Split = original.cascade2Split; copy.cascade3Split = original.cascade3Split; copy.cascade4Split = original.cascade4Split;
            copy.msaaSampleCount = original.msaaSampleCount; copy.additionalLightsShadowmapResolution = original.additionalLightsShadowmapResolution;
            copy.shadowDistance = original.shadowDistance;
            SetField(copy, "m_SoftShadowsSupported", GetField(original, "m_SoftShadowsSupported"));
            SetField(copy, "m_SoftShadowQuality", GetField(original, "m_SoftShadowQuality"));
        }
        copy = null; original = null;
    }

    /// <summary>Terrain cost knobs for a freshly loaded tile (0 in the preset = keep the tile's own value).</summary>
    public static void ApplyTerrain(Terrain t)
    {
        var p = Active;
        if (p.terrainPixelError > 0) t.heightmapPixelError = Mathf.Max(t.heightmapPixelError, p.terrainPixelError);
        if (p.treeBillboardDistance > 0) t.treeBillboardDistance = Mathf.Min(t.treeBillboardDistance, p.treeBillboardDistance);
        if (p.detailDistance > 0) t.detailObjectDistance = Mathf.Min(t.detailObjectDistance, p.detailDistance);
        MirrorHd.ApplyTerrainLod(t);   // HDRP pass 3: trees stay meshes farther out (no-op in URP)
        MirrorGraphics.ApplyTerrain(t);   // Options > Graphics (HDRP): grass detail distance / density
    }

    static FieldInfo Field(object o, string n) => o.GetType().GetField(n, BindingFlags.Instance | BindingFlags.NonPublic | BindingFlags.Public);
    static object GetField(object o, string n) => Field(o, n)?.GetValue(o);
    static void SetField(object o, string n, object v) { var f = Field(o, n); if (f != null && v != null) f.SetValue(o, v); }
    static void SetEnum(object o, string n, int v) { var f = Field(o, n); if (f != null && f.FieldType.IsEnum) f.SetValue(o, Enum.ToObject(f.FieldType, v)); }
}

[DefaultExecutionOrder(1100)]
public class MirrorPerf : MonoBehaviour
{
    public static MirrorPerf Instance { get; private set; }
    /// <summary>Adapt Unity's frame rate to the client (tests switch it off to measure unpaced cost).</summary>
    public static bool PacingEnabled = true;
    public static int Cap { get; private set; } = 144;
    public static int Target { get; private set; }
    /// <summary>Client world frames per second (frameIndex / gameTime), 0 = unknown / not publishing.</summary>
    public static float ClientHz { get; private set; }
    /// <summary>Expected seconds between client frames (MirrorReader waits for the next one when it is due).</summary>
    public static double ClientInterval => ClientHz > 1 ? 1.0 / ClientHz : 0;
    /// <summary>Header bit6 (client scene) seen: Unity idles at 5 fps.</summary>
    public static bool ClientSceneIdle { get; private set; }

    ulong rateFrame; double rateTime = -1; float rateWall, lastNewFrameWall;
    // 10 s statistics
    float statStart; int statFrames, statApplied, statDup; float statMaxDt; int gc0;
    Text fpsText; float nextText, nextHitchLog;

    public static void Install(GameObject rig)
    {
        if (!rig.GetComponent<MirrorPerf>()) rig.AddComponent<MirrorPerf>();
    }

    void Awake()
    {
        Instance = this;
        if (string.Equals(MirrorArgs.Get("-dfMirrorPace"), "off", StringComparison.OrdinalIgnoreCase)) PacingEnabled = false;
        int refresh = 0;
        try { refresh = (int)Math.Round(Screen.currentResolution.refreshRateRatio.value); } catch (Exception) { }
        float arg = MirrorArgs.GetFloat("-dfMirrorFps", -1);
        Cap = arg > 0 ? (int)arg : arg == 0 ? 1000 : Mathf.Clamp(refresh > 0 ? refresh : 144, 30, 240);
        DefaultCap = Cap;
        QualitySettings.vSyncCount = 0;
        SetTarget(PacingEnabled ? Mathf.Min(60, Cap) : Cap);
        statStart = Time.realtimeSinceStartup; gc0 = GC.CollectionCount(0);
        if (MirrorArgs.Has("-dfMirrorShowFps") || MirrorArgs.Has("-dfMirrorFps-show")) MakeText();
        Debug.Log($"[DFMirror] frame pacing {(PacingEnabled ? "to the client" : "off")}, cap {Cap} fps (monitor {refresh} Hz)");
    }

    void OnDestroy()
    {
        if (Instance == this) Instance = null;
        if (fpsText) Destroy(fpsText.canvas.gameObject);
        if (Application.isEditor) MirrorQuality.RestoreForEditor();   // never leave the runtime copy in the editor's quality settings
    }

    static int DefaultCap = 144;
    /// <summary>Options > Graphics (HDRP) (MirrorGraphics): vsync (null = keep) and an FPS cap (-1 = keep, 0 = the default:
    /// -dfMirrorFps or the monitor refresh). With vsync on Unity presents on the vblank (targetFrameRate is then ignored).</summary>
    public static void SetUser(bool? vsync, int cap)
    {
        if (vsync.HasValue) QualitySettings.vSyncCount = vsync.Value ? 1 : 0;
        if (cap >= 0) Cap = cap == 0 ? DefaultCap : Mathf.Clamp(cap, 20, 1000);
        Target = 0;   // re-target on the next LateUpdate
        SetTarget(PacingEnabled ? Mathf.Min(60, Cap) : Cap);
    }

    static void SetTarget(int fps)
    {
        if (fps == Target && fps != 0) return;
        Target = fps;
        Application.targetFrameRate = fps >= 1000 ? -1 : fps;
    }

    void LateUpdate()
    {
        var r = MirrorReader.Instance;
        float now = Time.realtimeSinceStartup;
        statFrames++; statMaxDt = Mathf.Max(statMaxDt, Time.unscaledDeltaTime);
        // ROUND2 perf: name what was going on in a visible hitch (world shown, > 60 ms), at most one line per 2 s
        if (Time.unscaledDeltaTime > 0.06f && now >= nextHitchLog && Time.frameCount > 10)
        {
            var ws = MirrorWorldStreamer.Instance;
            if (ws && ws.Ready && ws.CoverAlpha <= 0)
            {
                nextHitchLog = now + 2;
                int ago = Time.frameCount - ws.LastActivationFrame;
                Debug.Log($"[DFMirror] hitch {Time.unscaledDeltaTime * 1000:F0} ms at ({ws.CamX:F0}, {ws.CamZ:F0}), tiles {ws.LoadedCount}+{ws.PendingCount}" +
                          (ago <= 2 ? $", tile {ws.LastActivation} activated {ago} frame(s) ago" : "") + (Time.frameCount - ws.LastRecentreFrame <= 2 ? ", floating-origin shift" : "") + (Time.frameCount - ws.LastUnloadFrame <= 2 ? ", tile unloading" : "") + $", gen0 GCs so far {GC.CollectionCount(0)}");
            }
        }
        if (r && r.NewFrameThisUpdate) { statApplied++; lastNewFrameWall = now; } else if (r && r.HasFrame) statDup++;
        // client rate from its own clock (frameIndex / gameTime), windows of >= 0.5 s WALL time (AUDIT3 U1 / L5-06: a gameTime
        // window never closed while the client clock stood still, and after a stall Unity sat at the 30 fps floor), capped by the
        // writer's publish cap (header publishHz, v1.5): frameIndex follows the client's RENDER counter (1000-3000 frames/s
        // measured), but at most publishHz frames per second are published.
        if (r && r.HasFrame)
        {
            var h = r.Current;
            if (rateTime < 0 || h.frameIndex < rateFrame || h.gameTime < rateTime) { rateFrame = h.frameIndex; rateTime = h.gameTime; rateWall = now; }
            else if (now - rateWall >= 0.5f)
            {
                double dt = h.gameTime - rateTime;
                if (dt > 0.05)   // the client clock moved (load screens keep gameTime: keep the last rate, restart the window)
                {
                    float hz = (float)((h.frameIndex - rateFrame) / dt);
                    if (h.publishHz > 0) hz = Mathf.Min(hz, h.publishHz);
                    ClientHz = hz;
                }
                rateFrame = h.frameIndex; rateTime = h.gameTime; rateWall = now;
            }
            if (now - lastNewFrameWall > 1f) ClientHz = 0;   // client paused / gone
        }
        if (Camera.main) MirrorQuality.UpdateShadowDistance(Camera.main.farClipPlane);
        // AUDIT3 W4-A / U3: bit6 client scene - the client draws itself and our window is hidden: idle at 5 fps
        bool clientScene = r && r.ClientSceneActive;
        if (clientScene != ClientSceneIdle)
        {
            ClientSceneIdle = clientScene;
            Debug.Log(clientScene ? "[DFMirror] perf: client scene (header bit6) - Unity idles at 5 fps, world / actors / effects paused"
                                  : "[DFMirror] perf: client scene over - pacing to the client again");
            if (clientScene) SetTarget(5); else Target = 0;   // Target 0 = re-evaluate below
        }
        if (!clientScene && PacingEnabled)
        {
            int want = ClientHz > 1 ? Mathf.Clamp(Mathf.RoundToInt(ClientHz * 1.02f + 0.5f), 20, Cap) : Mathf.Min(30, Cap);
            if (Target <= 0 || Mathf.Abs(want - Target) > Mathf.Max(2, Target * 0.05f)) SetTarget(want);
        }
        else if (!clientScene && Target != Cap) SetTarget(Cap);

        // v1.5 flags bit5: the client lost its graphics device and sends no more world frames - say so instead of a frozen world
        bool lost = r && r.RenderLost;
        if (lost && !lostText) MakeLostText();
        if (lostText && lostText.canvas.enabled != lost) lostText.canvas.enabled = lost;

        if (fpsText && now >= nextText)
        {
            nextText = now + 0.5f;
            fpsText.text = $"Unity {1f / Mathf.Max(1e-4f, Time.smoothDeltaTime):F0} fps | client {ClientHz:F0} | {MirrorQuality.Current}";
        }
        if (now - statStart >= 10)
        {
            float el = now - statStart;
            Debug.Log($"[DFMirror] perf: unity {statFrames / el:F1} fps (worst frame {statMaxDt * 1000:F1} ms), client {ClientHz:F1} frames/s, mirror frames applied {statApplied / el:F1}/s, " +
                      $"Unity frames without a new client frame {(statFrames > 0 ? 100f * statDup / statFrames : 0):F0}%, target {(Target >= 1000 ? "unlimited" : Target.ToString())} (cap {Cap}), gen0 GCs {GC.CollectionCount(0) - gc0}, quality {MirrorQuality.Current}" + WorldText());
            statStart = now; statFrames = statApplied = statDup = 0; statMaxDt = 0; gc0 = GC.CollectionCount(0);
        }
    }

    // ROUND2 perf: where / how much world was loaded during the window (the live FPS decay could not be tied to a place before)
    static MirrorActors actors;
    static string WorldText()
    {
        var ws = MirrorWorldStreamer.Instance; var cam = Camera.main; if (!actors) actors = UnityEngine.Object.FindFirstObjectByType<MirrorActors>(); var act = actors;
        string w = ws && ws.HasCamera ? $", at ({ws.CamX:F0}, {ws.CamZ:F0}) tiles {ws.LoadedCount}+{ws.PendingCount} (load {ws.loadRadius:F0} m)" : "";
        string a = act ? $", actors {act.LiveCount}" : "";
        string f = cam ? $", far {cam.farClipPlane:F0} m" : "";
        return w + a + f + $", mem {UnityEngine.Profiling.Profiler.GetTotalAllocatedMemoryLong() >> 20} MB";
    }

    Text lostText;
    void MakeLostText()
    {
        var go = new GameObject("DFMirror render lost");
        var c = go.AddComponent<Canvas>(); c.renderMode = RenderMode.ScreenSpaceOverlay; c.sortingOrder = 32766;
        var bg = new GameObject("Shade", typeof(RectTransform)); bg.transform.SetParent(go.transform, false);
        var brt = (RectTransform)bg.transform; brt.anchorMin = Vector2.zero; brt.anchorMax = Vector2.one; brt.offsetMin = brt.offsetMax = Vector2.zero;
        var img = bg.AddComponent<Image>(); img.color = new Color(0, 0, 0, 0.6f); img.raycastTarget = false;
        var t = new GameObject("Text", typeof(RectTransform)); t.transform.SetParent(go.transform, false);
        var rt = (RectTransform)t.transform; rt.anchorMin = Vector2.zero; rt.anchorMax = Vector2.one; rt.offsetMin = rt.offsetMax = Vector2.zero;
        lostText = t.AddComponent<Text>(); lostText.alignment = TextAnchor.MiddleCenter; lostText.fontSize = 22; lostText.raycastTarget = false;
        lostText.font = Resources.GetBuiltinResource<Font>("LegacyRuntime.ttf"); lostText.color = Color.white;
        lostText.text = "The game client lost its graphics device - the world view is frozen." + System.Environment.NewLine + "Restart the client.";
    }

    void MakeText()
    {
        var go = new GameObject("DFMirror FPS");
        DontDestroyOnLoad(go);
        var c = go.AddComponent<Canvas>(); c.renderMode = RenderMode.ScreenSpaceOverlay; c.sortingOrder = 32767;
        var t = new GameObject("Text", typeof(RectTransform)); t.transform.SetParent(go.transform, false);
        var rt = (RectTransform)t.transform; rt.anchorMin = rt.anchorMax = rt.pivot = new Vector2(1, 1); rt.anchoredPosition = new Vector2(-6, -4); rt.sizeDelta = new Vector2(320, 18);
        fpsText = t.AddComponent<Text>(); fpsText.raycastTarget = false; fpsText.alignment = TextAnchor.UpperRight; fpsText.fontSize = 12;
        fpsText.font = Resources.GetBuiltinResource<Font>("LegacyRuntime.ttf"); fpsText.color = new Color(1, 1, 1, 0.75f);
        var sh = t.AddComponent<Shadow>(); sh.effectColor = new Color(0, 0, 0, 0.8f);
    }
}
