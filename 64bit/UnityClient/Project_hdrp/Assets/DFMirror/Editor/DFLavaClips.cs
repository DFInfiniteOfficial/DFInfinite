// Lava test CLIPS (2026-11-02, MirrorHdLava pass 2): short MP4s so the lava's motion can be judged (stills cannot show it).
// Batch, PRIVATE mapping only, hidden:
//   Unity.exe -batchmode -projectPath ...\Project_hdrp -executeMethod DFLavaClips.Run -dfMirrorName Local\DF64UnityMirror_v1_lavaclip_<n>
//       -dfLavaOut <dir> -dfLavaFfmpeg <ffmpeg.exe> [-dfLavaOnly a,b]      (no -quit: play mode, exits when done)
// Same pipeline as DFTrailerShots (fake client frames, Time.captureFramerate, a PostLateUpdate hook renders Camera.main and pipes
// the pixels into ffmpeg): 1920x1080, 30 fps, Ultra. A clip with `focus` re-anchors on that lava mesh once it is loaded: the
// triangle nearest the anchor, and the camera path is laid along / across the body's flow.
#if DF_HDRP
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.LowLevel;
using Debug = UnityEngine.Debug;

[InitializeOnLoad]
public static class DFLavaClips
{
    const string Flag = "DFLavaClips.run";
    const int W = 1920, H = 1080, Fps = 30, PreFrames = 150;

    static DFLavaClips()
    {
        EditorApplication.playModeStateChanged += st =>
        {
            if (st == PlayModeStateChange.EnteredPlayMode && SessionState.GetBool(Flag, false)) Begin();
        };
    }

    public static void Run()
    {
        var name = MirrorArgs.Get("-dfMirrorName");
        if (string.IsNullOrEmpty(name) || name == MirrorProtocol.MappingName)
        { Debug.LogError("[DFLavaClip] needs a private -dfMirrorName"); EditorApplication.Exit(2); return; }
        DFMirrorWaterSetup.SetupLava();
        EditorSceneManager.OpenScene(DFMirrorWorld.MirrorWorldScene, OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        SessionState.SetBool(Flag, true);
        EditorApplication.EnterPlaymode();
    }

    class Clip
    {
        public string name, focus; public double x, z, absY = double.NaN; public float dur = 7f, hours = 15f, cloud = 0.2f, fov = 50, settle = 3;
        public Vector3 p0, p1, l0, l1;          // camera / look-at offsets from the anchor (start -> end); with focus: in flow frame (x along, y up, z across)
    }

    static List<Clip> Build() => new List<Clip>
    {
        new Clip { name = "o25_crater", x = -1667.7, z = -8659.1, absY = 386.0, hours = 16.5f,
                   p0 = new Vector3(-18, 9, -26), p1 = new Vector3(-6, 7, -24), l0 = new Vector3(0, 0, 4), l1 = new Vector3(4, 0, 4) },
        new Clip { name = "o25_bubbles_close", x = -1667.7, z = -8659.1, absY = 386.0, hours = 16.5f, dur = 8f,
                   p0 = new Vector3(-5, 3.2f, -14), p1 = new Vector3(-3, 2.8f, -13), l0 = new Vector3(0, 0, -5), l1 = new Vector3(1, 0, -5) },
        new Clip { name = "o25_crater_night", x = -1667.7, z = -8659.1, absY = 386.0, hours = 21.5f,
                   p0 = new Vector3(14, 6, -18), p1 = new Vector3(6, 5, -17), l0 = new Vector3(0, 0, 4), l1 = new Vector3(-3, 0, 4) },
        new Clip { name = "o25_river", focus = "o25_river_lava_02", x = -1647.0, z = -8553.8, hours = 17.5f,
                   p0 = new Vector3(-10, 16, 14), p1 = new Vector3(2, 15, 13), l0 = new Vector3(-4, 0, 0), l1 = new Vector3(6, -1, 0) },
        new Clip { name = "v13_river", focus = "v13_lava_stream_01", x = 5660.2, z = 3378.6, hours = 17.5f,
                   p0 = new Vector3(-16, 7, 11), p1 = new Vector3(-9, 6, 10), l0 = new Vector3(4, 0, 0), l1 = new Vector3(9, 0, 0) },
        new Clip { name = "o17_dungeon", x = -1440.18, z = -498.23, absY = -1976.96,
                   p0 = new Vector3(-4, 5, -20), p1 = new Vector3(3, 4.5f, -18), l0 = new Vector3(0, 0, 0), l1 = new Vector3(1, 0, 2) },
    };

    static MirrorFakeWriter writer; static List<Clip> clips; static int idx; static string outDir, ffmpegExe;
    static int phase, phaseFrames; static double ax, ay, az; static Vector3 fAlong = Vector3.right, fAcross = Vector3.forward;
    static RenderTexture rt; static Texture2D tex; static Process ff; static Stream ffIn; static int recorded; static double startReal;

    static void Begin()
    {
        outDir = MirrorArgs.Get("-dfLavaOut") ?? DFPaths.Combine(DFPaths.Screenshots, "lava_clips");
        ffmpegExe = MirrorArgs.Get("-dfLavaFfmpeg");
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(MirrorArgs.Get("-dfMirrorName")) { fov = 50, near = 0.2f, far = 4000, orbitSeconds = 2 * Math.PI, livePlanets = 1, minorVersion = 7 };
        writer.GroundY = (x, z) => { var g = Ground(x, z); return double.IsNaN(g) ? 226 : g; };
        clips = Build();
        var only = MirrorArgs.Get("-dfLavaOnly");
        if (!string.IsNullOrEmpty(only)) { var set = new HashSet<string>(only.Split(',')); clips = clips.Where(c => set.Contains(c.name)).ToList(); }
        idx = 0; phase = 0; phaseFrames = 0;
        Time.captureFramerate = Fps;
        rt = new RenderTexture(W, H, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1, name = "lava clip" };
        tex = new Texture2D(W, H, TextureFormat.RGB24, false);
        Hook(true);
        Debug.Log($"[DFLavaClip] begin, {clips.Count} clips -> {outDir}");
    }

    struct LavaClipFrame { }
    static void Hook(bool on)
    {
        var loop = PlayerLoop.GetCurrentPlayerLoop();
        for (int i = 0; i < loop.subSystemList.Length; i++)
        {
            if (loop.subSystemList[i].type != typeof(UnityEngine.PlayerLoop.PostLateUpdate)) continue;
            var subs = loop.subSystemList[i].subSystemList.Where(s => s.type != typeof(LavaClipFrame)).ToList();
            if (on) subs.Insert(0, new PlayerLoopSystem { type = typeof(LavaClipFrame), updateDelegate = OnFrame });
            loop.subSystemList[i].subSystemList = subs.ToArray();
        }
        PlayerLoop.SetPlayerLoop(loop);
    }

    static double Ground(double x, double z)
    {
        var p = MirrorOrigin.ToUnity(x, 0, z);
        var sh = MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift.y : 0;
        foreach (var t in Terrain.activeTerrains)
        {
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x >= tp.x && p.x <= tp.x + size.x && p.z >= tp.z && p.z <= tp.z + size.z) return t.SampleHeight(new Vector3(p.x, 0, p.z)) + tp.y + sh;
        }
        return double.NaN;
    }

    static Vector3 Shift() => MirrorOrigin.Streamer ? (Vector3)MirrorOrigin.Streamer.worldShift : new Vector3((float)MirrorOrigin.X, (float)MirrorOrigin.Y, (float)MirrorOrigin.Z);

    /// <summary>Re-anchor on the named lava mesh: its triangle centroid nearest the anchor (xz); the flow frame from its material.</summary>
    static bool Focus(Clip c)
    {
        var target = MirrorOrigin.ToUnity(c.x, 0, c.z);
        foreach (var r in UnityEngine.Object.FindObjectsByType<MeshRenderer>(FindObjectsSortMode.None))
        {
            if (!r.name.StartsWith(c.focus, StringComparison.OrdinalIgnoreCase)) continue;
            var mf = r.GetComponent<MeshFilter>(); var m = mf ? mf.sharedMesh : null; if (!m || !m.isReadable) continue;
            var v = m.vertices; var tri = m.triangles; var M = r.transform.localToWorldMatrix;
            float best = float.MaxValue; Vector3 bp = Vector3.zero;
            for (int i = 0; i + 2 < tri.Length; i += 3)
            {
                var cc = M.MultiplyPoint3x4((v[tri[i]] + v[tri[i + 1]] + v[tri[i + 2]]) / 3f);
                float d = (cc.x - target.x) * (cc.x - target.x) + (cc.z - target.z) * (cc.z - target.z);
                if (d < best) { best = d; bp = cc; }
            }
            var s = Shift();
            ax = bp.x + s.x; ay = bp.y + s.y; az = bp.z + s.z;
            var mat = r.sharedMaterial; var f = mat && mat.HasProperty("_Flow") ? mat.GetVector("_Flow") : new Vector4(1, 0, 0, 0);
            var dir = new Vector3(f.x, 0, f.y); if (dir.sqrMagnitude < 1e-6f) dir = Vector3.right; dir.Normalize();
            fAlong = dir; fAcross = Vector3.Cross(Vector3.up, dir);
            Debug.Log($"[DFLavaClip] {c.name}: focus {r.name} at ({ax:F1}, {ay:F1}, {az:F1}), flow ({f.x:F2}, {f.y:F2}), shader {(mat ? mat.shader.name : "-")}");
            return true;
        }
        return false;
    }

    static Vector3 Off(Clip c, Vector3 o) => c.focus == null ? o : fAlong * o.x + Vector3.up * o.y + fAcross * o.z;

    static void Publish(Clip c, double u)
    {
        float e = Mathf.SmoothStep(0, 1, (float)u);
        var p = Off(c, Vector3.Lerp(c.p0, c.p1, e)); var l = Off(c, Vector3.Lerp(c.l0, c.l1, e));
        double px = ax + p.x, py = ay + p.y, pz = az + p.z, lx = ax + l.x, ly = ay + l.y, lz = az + l.z;
        if (ay > -500) { var g = Ground(px, pz); if (!double.IsNaN(g) && py < g + 2.5) py = g + 2.5; }
        double dx = px - lx, dz = pz - lz, r = Math.Sqrt(dx * dx + dz * dz); if (r < 0.01) { r = 0.01; dz = -0.01; }
        writer.centerX = lx; writer.centerY = ly; writer.centerZ = lz; writer.lookHeight = 0; writer.height = py - ly; writer.radius = r; writer.fov = c.fov;
        writerT = Math.Atan2(dx, -dz);
        writer.WriteFrame(writerT, c.hours, 0, 0, 0, c.cloud, 0);
    }
    static double writerT;

    static void PoseCamera(Camera cam)
    {
        writer.CameraPose(writerT, out double x, out double y, out double z, out float qx, out float qy, out float qz, out float qw);
        cam.transform.SetPositionAndRotation(MirrorOrigin.ToUnity(x, y, z), new Quaternion(qx, qy, qz, qw));
        cam.fieldOfView = writer.fov;
    }

    static void OnFrame()
    {
        if (!EditorApplication.isPlaying) return;
        try
        {
            if (idx >= clips.Count) { Finish(0); return; }
            var c = clips[idx]; var ws = MirrorWorldStreamer.Instance; var cam = Camera.main;
            phaseFrames++;
            int recFrames = Mathf.RoundToInt(c.dur * Fps);
            double u = 0;
            switch (phase)
            {
                case 0:
                    ax = c.x; az = c.z; ay = !double.IsNaN(c.absY) ? c.absY : 260; fAlong = Vector3.right; fAcross = Vector3.forward;
                    phase = 1; phaseFrames = 0; startReal = EditorApplication.timeSinceStartup;
                    break;
                case 1:
                {
                    bool ready = ws && ws.Ready && ws.CoverAlpha <= 0 && ws.PendingCount == 0;
                    double el = EditorApplication.timeSinceStartup - startReal;
                    if (double.IsNaN(c.absY) && c.focus == null && phaseFrames % 30 == 0) { var g = Ground(c.x, c.z); if (!double.IsNaN(g)) ay = g; }
                    if ((ready && phaseFrames > 90) || el > 150)
                    {
                        if (c.focus != null && !Focus(c)) Debug.LogWarning($"[DFLavaClip] {c.name}: focus {c.focus} not found");
                        ApplyUltra(); phase = 2; phaseFrames = 0;
                    }
                    break;
                }
                case 2:
                    u = Math.Min(1, phaseFrames / (double)PreFrames);
                    if (phaseFrames >= PreFrames && (!ws || ws.PendingCount == 0 || phaseFrames > PreFrames + 900)) { phase = 3; phaseFrames = 0; }
                    break;
                case 3:
                    if (phaseFrames >= (int)(c.settle * Fps)) { phase = 4; phaseFrames = 0; recorded = 0; OpenFfmpeg(c.name); }
                    break;
                case 4:
                    u = Math.Min(1, (phaseFrames - 1) / (double)(recFrames - 1));
                    break;
            }
            if (cam)
            {
                if (phase >= 2) PoseCamera(cam);
                cam.targetTexture = rt; cam.Render();
                if (phase == 4)
                {
                    RenderTexture.active = rt; tex.ReadPixels(new Rect(0, 0, W, H), 0, 0); tex.Apply(false); RenderTexture.active = null;
                    var raw = tex.GetRawTextureData<byte>().ToArray();
                    ffIn.Write(raw, 0, raw.Length); recorded++;
                    if (recorded == 1 || recorded == recFrames / 2) File.WriteAllBytes(Path.Combine(outDir, c.name + (recorded == 1 ? "_first.jpg" : "_mid.jpg")), FlipJpg());
                    if (recorded >= recFrames + 2)
                    {
                        CloseFfmpeg();
                        Debug.Log($"[DFLavaClip] CLIP {c.name} written ({recorded} frames): rocks {MirrorHdLava.Rocks}, lava slots {MirrorHdLava.LavaSlots}, lights {MirrorHdLava.LightsLit}, fx {MirrorHdLava.FxActive}, dungeon {(ws ? ws.InDungeon : "-")}");
                        idx++; phase = 0; phaseFrames = 0; return;
                    }
                }
            }
            if (phase == 4) u = Math.Min(1, phaseFrames / (double)(recFrames - 1));
            else if (phase == 2) u = Math.Min(1, (phaseFrames + 1) / (double)PreFrames);
            else if (phase == 3) u = 0;
            if (phase >= 1) Publish(c, phase == 2 ? u : phase == 4 ? u : 0);
        }
        catch (Exception e) { Debug.LogException(e); CloseFfmpeg(); idx++; phase = 0; phaseFrames = 0; }
    }

    static byte[] FlipJpg()
    {
        var px = tex.GetPixels32(); var f = new Color32[px.Length];
        for (int y = 0; y < H; y++) Array.Copy(px, y * W, f, (H - 1 - y) * W, W);
        var t2 = new Texture2D(W, H, TextureFormat.RGB24, false); t2.SetPixels32(f); t2.Apply(false);
        var b = t2.EncodeToJPG(90); UnityEngine.Object.DestroyImmediate(t2);
        return b;
    }

    static void OpenFfmpeg(string name)
    {
        var mp4 = Path.Combine(outDir, name + ".mp4");
        var psi = new ProcessStartInfo(ffmpegExe,
            $"-y -loglevel error -f rawvideo -pix_fmt rgb24 -s {W}x{H} -framerate {Fps} -i - -vf vflip -c:v libx264 -preset medium -crf 16 -pix_fmt yuv420p \"{mp4}\"")
        { UseShellExecute = false, RedirectStandardInput = true, CreateNoWindow = true };
        ff = Process.Start(psi); ffIn = ff.StandardInput.BaseStream;
    }
    static void CloseFfmpeg()
    {
        try { ffIn?.Flush(); ffIn?.Close(); ff?.WaitForExit(60000); } catch (Exception e) { Debug.LogException(e); }
        ffIn = null; ff = null;
    }

    static bool ultraDone;
    static void ApplyUltra()
    {
        if (ultraDone) return; ultraDone = true;
        var text = "hdrp_preset = ultra\nshadow_quality = ultra\nshadow_distance = 875\nvolumetric_fog = 1\nvolumetric_quality = high\nvolumetric_clouds = 1\n" +
                   "cloud_quality = quality\nssr = 1\nssao = 1\ncontact_shadows = 1\nview_distance = 200\ndetail_distance = 150\nvegetation_density = 30\n" +
                   "lod_bias = 4.0\neffects_intensity = 120\nground_weather_layer = 1\nfootprints = 1\ngod_rays = 1\nmotion_blur = 0\ndepth_of_field = 0\n" +
                   "upscaler = taau\nupscaler_quality = quality\nrender_scale = 100\naa = smaa";
        MirrorGraphics.Apply(MirrorGraphics.Parse(text));
    }

    static void Finish(int code)
    {
        Hook(false); Time.captureFramerate = 0; CloseFfmpeg();
        SessionState.EraseBool(Flag);
        writer?.WriteShutdown(); writer?.Dispose(); writer = null;
        foreach (var line in MirrorHdLava.Report.Take(60)) Debug.Log("[DFLavaClip] " + line);
        Debug.Log("[DFLavaClip] done");
        EditorApplication.Exit(code);
    }
}
#endif
