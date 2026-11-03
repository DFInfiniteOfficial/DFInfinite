// In-game recorder for trailer footage (2026-11-01). OFF unless the player is started with -dfMirrorRecord: no object, no
// cost, no effect for normal players. Frames come from the game's own final picture (ScreenCapture into a RenderTexture at the
// end of the frame, async GPU read-back) and are piped raw to ffmpeg (H.264, near-lossless CRF). The video runs on the wall
// clock at a fixed rate: each output frame slot (1/fps) gets the newest picture (repeated when the game renders slower, dropped
// when faster), because actors / weather come from the live client in real time.
//   DFMirror.exe ... -dfMirrorRecord <dir> -dfMirrorRecordFfmpeg <ffmpeg.exe>
//     [-dfMirrorRecordFps 60] [-dfMirrorRecordSize 1920x1080] [-dfMirrorRecordCrf 12]
//     [-dfMirrorRecordControl <file>]   polled 4x/s: takes start / stop and the camera changes without a restart
//     [-dfMirrorRecordNoUi 1]          no client HUD in the takes
//     [-dfMirrorCam "<spec>"]           initial camera spec (same keys as a control-file line)
//   Control file / spec: space separated key=value
//     rec=1|0          start (new take) / stop the take          take=<name>   file name of the next take (<dir>\<name>.mp4)
//     follow=client|id:<n>|model:<substring>|pos:<x>,<y>,<z>      camera target (Darkfall coordinates for pos); client = game camera
//     dist=<m> height=<m> look=<m above target> yaw=<deg> orbit=<deg/s> fov=<deg> smooth=<1/s>
//   The camera override only acts while a take is recording and follow is not "client".
// The player started by the game client (DF64_UNITY_PLAYER, -parentHWND) gets no extra arguments: the same options can come from
// the environment variable DFMIRROR_RECORD_ARGS ('|' separated tokens, e.g. "-dfMirrorRecord|D:/rec|-dfMirrorRecordControl|D:/rec/cam.txt"),
// set only by whoever starts that game client for a recording. The output is scaled to -dfMirrorRecordSize; the window size is only
// changed for a stand-alone player (no -parentHWND).
using System;
using System.Collections;
using System.Collections.Concurrent;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Threading;
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering;
using Debug = UnityEngine.Debug;

[DefaultExecutionOrder(31000)]
public class MirrorRecorder : MonoBehaviour
{
    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void Init()
    {
        if (Arg("-dfMirrorRecord") == null || FindFirstObjectByType<MirrorRecorder>()) return;
        var go = new GameObject("DFMirror Recorder"); DontDestroyOnLoad(go); go.AddComponent<MirrorRecorder>();
    }

    static string[] envArgs;
    static string Arg(string name)
    {
        var v = MirrorArgs.Get(name); if (v != null) return v;
        if (envArgs == null) { var e = Environment.GetEnvironmentVariable("DFMIRROR_RECORD_ARGS"); envArgs = string.IsNullOrEmpty(e) ? new string[0] : e.Split('|'); }
        for (int i = 0; i + 1 < envArgs.Length; i++) if (string.Equals(envArgs[i].Trim(), name, StringComparison.OrdinalIgnoreCase)) return envArgs[i + 1].Trim();
        return null;
    }
    static float ArgF(string name, float d) => Arg(name) is string v ? F(v, d) : d;

    string outDir, ffmpeg, control; int fps, outW, outH, crf; DateTime controlStamp;
    // take state
    Process proc; Thread writerThread; BlockingCollection<byte[]> queue; RenderTexture rt; int capW, capH;
    bool recording; double t0; long written; int pending; string takeName = "take"; int takeNo; long dupes, drops;
    // camera spec
    string follow = "client"; float dist = 8, height = 2.5f, look = 1.4f, yaw, orbit = 6, fov = 0, smooth = 3;
    Vector3 smoothPos; bool haveSmooth; Transform target; float nextFind; Camera cam;

    void Awake()
    {
        outDir = Arg("-dfMirrorRecord"); Directory.CreateDirectory(outDir);
        ffmpeg = Arg("-dfMirrorRecordFfmpeg") ?? "ffmpeg";
        control = Arg("-dfMirrorRecordControl");
        fps = Mathf.Clamp((int)ArgF("-dfMirrorRecordFps", 60), 10, 240);
        crf = Mathf.Clamp((int)ArgF("-dfMirrorRecordCrf", 12), 0, 30);
        noUi = Arg("-dfMirrorRecordNoUi") != null;   // value: 1 (any value; the env form needs one)
        var size = Arg("-dfMirrorRecordSize") ?? "1920x1080";
        var p = size.ToLowerInvariant().Split('x');
        if (p.Length != 2 || !int.TryParse(p[0], out outW) || !int.TryParse(p[1], out outH)) { outW = 1920; outH = 1080; }
        outW &= ~1; outH &= ~1;
        if (!MirrorArgs.Has("-parentHWND")) Screen.SetResolution(outW, outH, FullScreenMode.Windowed);
        var spec = Arg("-dfMirrorCam"); if (spec != null) ApplySpec(spec);
        Debug.Log($"[DFMirror] RECORD armed: dir {outDir}, {outW}x{outH} @ {fps} fps, crf {crf}, control {control ?? "-"}");
        StartCoroutine(EndOfFrame());
    }

    void OnDestroy() => StopTake();
    void OnApplicationQuit() => StopTake();

    void Update()
    {
        if (control == null || Time.unscaledTime < nextPoll) return;
        nextPoll = Time.unscaledTime + 0.25f;
        try
        {
            if (!File.Exists(control)) return;
            var st = File.GetLastWriteTimeUtc(control); if (st == controlStamp) return;
            controlStamp = st; ApplySpec(File.ReadAllText(control));
        }
        catch (Exception e) { Debug.LogWarning("[DFMirror] RECORD control: " + e.Message); }
    }
    float nextPoll;

    void ApplySpec(string s)
    {
        bool? rec = null;
        foreach (var tok in s.Split(new[] { ' ', '\t', '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
        {
            int eq = tok.IndexOf('='); if (eq <= 0) continue;
            string k = tok.Substring(0, eq).ToLowerInvariant(), v = tok.Substring(eq + 1);
            switch (k)
            {
                case "rec": rec = v == "1" || v == "on"; break;
                case "take": takeName = MakeSafe(v); break;
                case "follow": if (v != follow) { follow = v; target = null; haveSmooth = false; nextFind = 0; } break;
                case "dist": dist = F(v, dist); break;
                case "height": height = F(v, height); break;
                case "look": look = F(v, look); break;
                case "yaw": yaw = F(v, yaw); break;
                case "orbit": orbit = F(v, orbit); break;
                case "fov": fov = F(v, fov); break;
                case "smooth": smooth = F(v, smooth); break;
            }
        }
        Debug.Log($"[DFMirror] RECORD spec: {s.Trim()}");
        if (rec == true) { StopTake(); StartTake(); } else if (rec == false) StopTake();
    }
    static float F(string v, float d) => float.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out var f) ? f : d;
    static string MakeSafe(string n) { foreach (var c in Path.GetInvalidFileNameChars()) n = n.Replace(c, '_'); return n.Length == 0 ? "take" : n; }

    void StartTake()
    {
        capW = Screen.width & ~1; capH = Screen.height & ~1;
        rt = new RenderTexture(capW, capH, 0, RenderTextureFormat.ARGB32);
        string file = Path.Combine(outDir, $"{takeName}_{++takeNo:00}.mp4");
        // ScreenCapture.CaptureScreenshotIntoRenderTexture + read-back already gives top-down rows here (checked on Build_20261101_2233_hdrp20, which still flipped: its takes need -vf vflip)
        string vf = (capW != outW || capH != outH ? $"scale={outW}:{outH}:flags=lanczos," : "") + "format=yuv420p";
        var psi = new ProcessStartInfo(ffmpeg,
            $"-y -loglevel error -nostats -f rawvideo -pix_fmt rgba -s {capW}x{capH} -r {fps} -i - -vf {vf} -c:v libx264 -preset veryfast -crf {crf} -profile:v high -r {fps} -movflags +faststart \"{file}\"")
        { UseShellExecute = false, CreateNoWindow = true, RedirectStandardInput = true };
        try { proc = Process.Start(psi); }
        catch (Exception e) { Debug.LogError("[DFMirror] RECORD ffmpeg start failed: " + e.Message); Destroy(rt); rt = null; return; }
        queue = new BlockingCollection<byte[]>(12);
        var q = queue; var stdin = proc.StandardInput.BaseStream;
        writerThread = new Thread(() => { try { foreach (var b in q.GetConsumingEnumerable()) stdin.Write(b, 0, b.Length); stdin.Flush(); stdin.Close(); } catch (Exception e) { Debug.LogWarning("[DFMirror] RECORD write: " + e.Message); } }) { IsBackground = true };
        writerThread.Start();
        recording = true; written = 0; dupes = drops = 0; t0 = -1; haveSmooth = false;
        Debug.Log($"[DFMirror] RECORD start {file} ({capW}x{capH} -> {outW}x{outH})");
    }

    void StopTake()
    {
        if (!recording) return;
        recording = false;
        // wait (bounded) for the read-backs in flight, then close ffmpeg's stdin and let it finish the file
        var sw = Stopwatch.StartNew(); while (pending > 0 && sw.ElapsedMilliseconds < 1000) { AsyncGPUReadback.WaitAllRequests(); }
        queue?.CompleteAdding(); writerThread?.Join(10000);
        if (proc != null) { if (!proc.WaitForExit(30000)) proc.Kill(); Debug.Log($"[DFMirror] RECORD stop: {written} frames ({written / (double)fps:F1} s), {dupes} repeated, {drops} dropped, ffmpeg exit {proc.ExitCode}"); proc.Dispose(); }
        proc = null; writerThread = null; queue = null;
        if (rt) { Destroy(rt); rt = null; }
    }

    IEnumerator EndOfFrame()
    {
        var eof = new WaitForEndOfFrame();
        while (true)
        {
            yield return eof;
            if (!recording || !rt) continue;
            if ((Screen.width & ~1) != capW || (Screen.height & ~1) != capH) continue; // size changed mid-take: skip
            double now = Time.realtimeSinceStartupAsDouble;
            if (t0 < 0) t0 = now;
            ScreenCapture.CaptureScreenshotIntoRenderTexture(rt);
            pending++;
            AsyncGPUReadback.Request(rt, 0, TextureFormat.RGBA32, req =>
            {
                pending--;
                if (!recording || req.hasError || queue == null) return;
                long due = (long)Math.Floor((now - t0) * fps) + 1;    // frame slots that have started by this picture's time
                if (due <= written) { drops++; return; }
                var bytes = req.GetData<byte>().ToArray();
                dupes += due - written - 1;
                while (written < due) { if (!queue.TryAdd(bytes, 2000)) { drops++; break; } written++; }
            });
        }
    }

    // camera override, after MirrorCamera (Update -900, LateUpdate) and the actors (-700): the picture this frame uses this pose
    void LateUpdate()
    {
        if (!recording || follow == "client") return;
        if (!cam) { var mc = FindFirstObjectByType<MirrorCamera>(); cam = mc ? mc.GetComponent<Camera>() : Camera.main; if (!cam) return; }
        Vector3 tp;
        if (follow.StartsWith("pos:"))
        {
            var c = follow.Substring(4).Split(',');
            if (c.Length != 3) return;
            tp = MirrorOrigin.ToUnity(F(c[0], 0), F(c[1], 0), F(c[2], 0));
        }
        else
        {
            if (!target && Time.unscaledTime >= nextFind) { nextFind = Time.unscaledTime + 0.5f; target = FindTarget(); }
            if (!target) return;
            tp = target.position;
        }
        if (!haveSmooth || smooth <= 0) { smoothPos = tp; haveSmooth = true; }
        else smoothPos = Vector3.Lerp(smoothPos, tp, 1f - Mathf.Exp(-smooth * Time.unscaledDeltaTime));
        float a = (yaw + orbit * (float)(Time.realtimeSinceStartupAsDouble - Math.Max(t0, 0))) * Mathf.Deg2Rad;
        var pos = smoothPos + new Vector3(Mathf.Sin(a) * dist, height, Mathf.Cos(a) * dist);
        var t = cam.transform;
        t.position = pos;
        t.rotation = Quaternion.LookRotation(smoothPos + Vector3.up * look - pos, Vector3.up);
        if (fov > 1) cam.fieldOfView = fov;
        MirrorHdFpLayer.SetActive(false);   // no first-person hands of the observer in a third-person shot
    }

    // -dfMirrorRecordNoUi: the client UI overlay (MirrorUiOverlay's screen-space canvas, sorting order 32767) is switched off while a take
    // records, so the takes carry no HUD; switched back on when the take stops
    bool noUi, uiHidden;
    void HideUi(bool hide)
    {
        if (hide == uiHidden && (!hide || Time.frameCount % 30 != 0)) return;   // re-checked twice a second while hidden (canvas re-made)
        foreach (var c in FindObjectsByType<Canvas>(FindObjectsSortMode.None))
            if (c.renderMode == RenderMode.ScreenSpaceOverlay && c.sortingOrder == 32767) c.enabled = !hide;
        uiHidden = hide;
    }

    Transform FindTarget()
    {
        var root = GameObject.Find("Mirror Actors"); if (!root) return null;
        Transform best = null; float bestD = float.MaxValue; var from = cam ? cam.transform.position : Vector3.zero;
        string want = follow.StartsWith("id:") ? $"Actor {follow.Substring(3)} " : null;
        string model = follow.StartsWith("model:") ? follow.Substring(6).ToLowerInvariant() : null;
        foreach (Transform c in root.transform)
        {
            if (!c.gameObject.activeInHierarchy) continue;
            string n = c.name;
            bool ok = want != null ? n.StartsWith(want) : model != null && n.StartsWith("Actor ") && n.ToLowerInvariant().Contains(model);
            if (!ok) continue;
            float d = (c.position - from).sqrMagnitude;
            if (d < bestD) { bestD = d; best = c; }
        }
        if (best) Debug.Log($"[DFMirror] RECORD camera follows {best.name}");
        return best;
    }
}
