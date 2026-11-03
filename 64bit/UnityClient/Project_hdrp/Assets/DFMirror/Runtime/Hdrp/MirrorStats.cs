// Performance readout (2026-11-01): the HDRP mirror draws the 3D world, the native client only the UI - so the client's own
// FPS counter (and overlays hooked into its present) only see the UI. This reports the 3D world's real numbers to the Java
// HUD (override_ui DfUiPerfHud, Options > Graphics (HDRP) "Performance readout"):
//     %TEMP%\DF64MirrorStats_<client pid>.json   (MIRROR_PROTOCOL.md "Performance stats channel")
//     {"version": 1, "seq": n, "fps": 112.4, "frame_ms": 8.9, "cpu_ms": 7.1, "gpu_ms": 6.0, "out_w": 2560, "out_h": 1440,
//      "render_w": 1707, "render_h": 960, "scale": 0.667, "upscaler": "dlss", "mode": "quality", "aa": "smaa",
//      "client_scene": false, "unity_pid": n}
// rewritten (temp file + rename) twice a second; fps / frame_ms are averaged over that half second (unscaled frame times),
// cpu_ms / gpu_ms are FrameTimingManager averages (main-thread CPU time, GPU time; -1 = not available on this GPU / driver /
// build - needs Player Settings "Frame Timing Stats", set by the build). Not written while the readout is off
// (graphics channel perf_hud = off), without a client pid, or with -dfNoMirrorStats. With -dfMirrorGraphicsFile: <that file>.stats.json.
using System;
using System.Globalization;
using System.IO;
using System.Text;
using UnityEngine;
using UnityEngine.Rendering;

public class MirrorStats : MonoBehaviour
{
    public const float Interval = 0.5f;
    readonly FrameTiming[] timing = new FrameTiming[1];
    float windowStart = -1, nextWrite;
    int frames; double dtSum, cpuSum, gpuSum; int cpuN, gpuN;
    int seq;
    string path;
    readonly StringBuilder sb = new StringBuilder(384);
    static readonly UTF8Encoding Utf8 = new UTF8Encoding(false);

    public static void Install(GameObject rig)
    {
        if (MirrorArgs.Has("-dfNoMirrorStats") || !rig || rig.GetComponent<MirrorStats>()) return;
        rig.AddComponent<MirrorStats>();
    }

    public static string StatsPath(string channelPath)
    {
        if (string.IsNullOrEmpty(channelPath)) return null;
        int pid = BossFxChannel.ClientPid();
        return pid > 0 && string.IsNullOrEmpty(MirrorArgs.Get("-dfMirrorGraphicsFile"))
            ? Path.Combine(Path.GetDirectoryName(channelPath), "DF64MirrorStats_" + pid + ".json")
            : channelPath + ".stats.json";
    }

    void Start()
    {
        path = StatsPath(MirrorGraphicsChannel.DefaultPath());
        Debug.Log("[DFMirror] performance stats channel: " + (path ?? "no client pid (off)"));
        if (path == null) enabled = false;
    }

    void LateUpdate()
    {
        float now = Time.realtimeSinceStartup;
        if (windowStart < 0) { windowStart = now; nextWrite = now + Interval; return; }
        frames++;
        dtSum += Time.unscaledDeltaTime;
        // FrameTimingManager: capture once per frame; the latest complete frame's timings (a few frames behind, which is fine)
        FrameTimingManager.CaptureFrameTimings();
        if (FrameTimingManager.GetLatestTimings(1, timing) > 0)
        {
            double cpu = timing[0].cpuMainThreadFrameTime > 0 ? timing[0].cpuMainThreadFrameTime : timing[0].cpuFrameTime;
            if (cpu > 0 && cpu < 1000) { cpuSum += cpu; cpuN++; }
            double gpu = timing[0].gpuFrameTime;
            if (gpu > 0 && gpu < 1000) { gpuSum += gpu; gpuN++; }
        }
        if (now < nextWrite) return;
        float el = now - windowStart;
        bool off = string.Equals(MirrorGraphics.Get("perf_hud", "simple").Trim(), "off", StringComparison.OrdinalIgnoreCase);
        if (!off && frames > 0 && el > 0.05f) Write(frames / el, (float)(dtSum / frames * 1000.0), cpuN > 0 ? (float)(cpuSum / cpuN) : -1f, gpuN > 0 ? (float)(gpuSum / gpuN) : -1f);
        windowStart = now; nextWrite = now + Interval;
        frames = 0; dtSum = cpuSum = gpuSum = 0; cpuN = gpuN = 0;
    }

    static string F(float v, string f) => v.ToString(f, CultureInfo.InvariantCulture);

    void Write(float fps, float frameMs, float cpuMs, float gpuMs)
    {
        int outW = Screen.width, outH = Screen.height;
        string up = MirrorGraphics.UpscalerUsed ?? "taau";
        bool partner = up == "dlss" || up == "fsr2";
        float scale = MirrorGraphics.EffectiveScale;
        try
        {
            var h = DynamicResolutionHandler.instance;   // DLSS / FSR 2 drive the handler's scale through their own scaler slot
            if (h != null && h.DynamicResolutionEnabled()) scale = h.GetCurrentScale();
            else if (!partner) scale = 1f;
        }
        catch (Exception) { }
        scale = Mathf.Clamp(scale, 0.1f, 1f);
        if (!partner && scale > 0.995f) up = "native";
        string mode = partner ? MirrorGraphics.Get("upscaler_quality", "quality").Trim().ToLowerInvariant() : "";
        sb.Length = 0;
        sb.Append("{\"version\": 1, \"seq\": ").Append(++seq)
          .Append(", \"fps\": ").Append(F(fps, "F1"))
          .Append(", \"frame_ms\": ").Append(F(frameMs, "F2"))
          .Append(", \"cpu_ms\": ").Append(F(cpuMs, "F2"))
          .Append(", \"gpu_ms\": ").Append(F(gpuMs, "F2"))
          .Append(", \"out_w\": ").Append(outW).Append(", \"out_h\": ").Append(outH)
          .Append(", \"render_w\": ").Append(Mathf.RoundToInt(outW * scale)).Append(", \"render_h\": ").Append(Mathf.RoundToInt(outH * scale))
          .Append(", \"scale\": ").Append(F(scale, "F3"))
          .Append(", \"upscaler\": \"").Append(up).Append("\", \"mode\": \"").Append(mode)
          .Append("\", \"aa\": \"").Append(partner ? up : MirrorGraphics.AntiAliasing.Length > 0 ? MirrorGraphics.AntiAliasing : "preset")
          .Append("\", \"client_scene\": ").Append(MirrorPerf.ClientSceneIdle ? "true" : "false")
          .Append(", \"unity_pid\": ").Append(Pid()).Append("}\n");
        try
        {
            var tmp = path + ".tmp";
            File.WriteAllText(tmp, sb.ToString(), Utf8);
            if (File.Exists(path)) File.Delete(path);
            File.Move(tmp, path);
        }
        catch (Exception e)
        {
            if (seq <= 1 || seq % 120 == 0) Debug.LogWarning("[DFMirror] performance stats: " + e.Message);
        }
    }

    static int pid;
    static int Pid()
    {
        if (pid == 0) { try { pid = System.Diagnostics.Process.GetCurrentProcess().Id; } catch (Exception) { pid = -1; } }
        return pid;
    }

    void OnDestroy()
    {
        try { if (!string.IsNullOrEmpty(path) && File.Exists(path)) File.Delete(path); } catch (Exception) { }
    }
}
