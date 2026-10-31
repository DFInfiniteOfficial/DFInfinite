// Headless performance test of the mirror (DFMirror_World): only with -dfMirrorPerfTest <outDir> and a PRIVATE -dfMirrorName.
// Publishes a busy synthetic scene at a fixed 60 Hz "client" rate (realtime): ~120 skinned characters dressed from
// Tools\out\outfits.json (parts table), placeholder actors, and an effects block (particles, tracers, lights, blood), with a
// camera orbiting the crowd. Measures per Unity frame: frame time, main-thread script time, GC bytes allocated, GC count;
// then the render cost of the main camera (1600x900 offscreen, GPU-synced) per quality preset; saves captures.
// Uses only public APIs that existed before the 2026-10-26 performance pass, so the same driver measures "before" and "after".
using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Text;
using DFMirror;
using Unity.Profiling;
using UnityEngine;

[DefaultExecutionOrder(-2000)]
public class MirrorPerfTestDriver : MonoBehaviour
{
    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void Init()
    {
        if (MirrorArgs.Get("-dfMirrorPerfTest") == null || FindFirstObjectByType<MirrorPerfTestDriver>()) return;
        new GameObject("DFMirror Perf Test").AddComponent<MirrorPerfTestDriver>();
    }

    [Serializable] class TexJ { public int material; public string name; }
    [Serializable] class PartJ { public string mesh, shader; public int partIndex, bone; public bool attached; public float[] t, r; public TexJ[] textures; }
    [Serializable] class OutfitJ { public string model, name; public PartJ[] parts; }
    [Serializable] class OutfitsJ { public OutfitJ[] outfits; }

    const double CX = 4517, CZ = -2867;   // U19 village (also the world test's first shot)
    MirrorFakeWriter writer; MirrorSharedMemory fxShm;
    string outDir, mapping, label;
    bool writing; double nextPublish, simT; float hours = 13;
    readonly StringBuilder report = new StringBuilder();
    byte[] fx = new byte[256 * 1024];
    int characters = 120, placeholders = 40;
    long writerTicks, writerAlloc;   // the fake client's own cost (runs in this process; subtracted in the report)

    void Awake()
    {
        outDir = MirrorArgs.Get("-dfMirrorPerfTest");
        mapping = MirrorArgs.Get("-dfMirrorName");
        label = MirrorArgs.Get("-dfMirrorPerfLabel") ?? "run";
        characters = (int)MirrorArgs.GetFloat("-dfMirrorPerfCharacters", characters);
        if (string.IsNullOrEmpty(mapping) || string.Equals(mapping, MirrorProtocol.MappingName, StringComparison.OrdinalIgnoreCase))
        { Debug.LogError("[DFMirror] PERFTEST needs a private -dfMirrorName"); Finish(2); enabled = false; return; }
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(mapping) { fov = 60, near = 0.3f, far = 1500, orbitSeconds = 40, centerX = CX, centerZ = CZ, radius = 30, height = 9, viewW = 1600, viewH = 900 };
        writer.GroundY = (x, z) => { var g = Ground(x, z); return double.IsNaN(g) ? 250 : g; };
        fxShm = MirrorSharedMemory.Create(mapping);
    }

    void OnDestroy() { writer?.Dispose(); fxShm?.Dispose(); }

    void Start() { if (writer != null) StartCoroutine(Run()); }

    // mirror Update cost: from the end of this Update (order -2000, after the fake client wrote) to MirrorPerfProbeEnd (order 900:
    // after reader, streamer, camera, actors, effects, environment, UI); includes the reader's pacing wait when pacing is on
    public static long probeStart;
    public static readonly List<double> appliedMs = new List<double>(), idleMs = new List<double>();
    public static bool probing;
    void Update()
    {
        UpdateWriter();
        probeStart = System.Diagnostics.Stopwatch.GetTimestamp();
    }
    void UpdateWriter()
    {
        if (!writing) return;
        double now = Time.realtimeSinceStartupAsDouble;
        if (now < nextPublish) return;                         // a 60 Hz client
        nextPublish = Math.Max(nextPublish + 1 / 60.0, now - 0.05);
        simT += 1 / 60.0;
        long a0 = GC.GetAllocatedBytesForCurrentThread(); long c0 = System.Diagnostics.Stopwatch.GetTimestamp();
        writer.WriteFrame(simT, hours, 0, 0, 0, 0.3f, placeholders);
        WriteEffects(simT);
        writerTicks += System.Diagnostics.Stopwatch.GetTimestamp() - c0; writerAlloc += GC.GetAllocatedBytesForCurrentThread() - a0;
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

    static Quaternion YawPitchRoll(float rx, float ry, float rz)
    {
        float x = rx * .5f, y = ry * .5f, z = rz * .5f;
        float sx = Mathf.Sin(x), cx = Mathf.Cos(x), sy = Mathf.Sin(y), cy = Mathf.Cos(y), sz = Mathf.Sin(z), cz = Mathf.Cos(z);
        return Quaternion.Normalize(new Quaternion(cy * sx * cz + sy * cx * sz, sy * cx * cz - cy * sx * sz, cy * cx * sz - sy * sx * cz, cy * cx * cz + sy * sx * sz));
    }

    void BuildCrowd()
    {
        var path = DFPaths.Combine(DFPaths.ToolsOut, "outfits.json");
        var outfits = File.Exists(path) ? JsonUtility.FromJson<OutfitsJ>(File.ReadAllText(path)).outfits : new OutfitJ[0];
        var usable = new List<(OutfitJ o, MirrorSkeletonDriver d)>();
        foreach (var o in outfits)
        {
            var prefab = MirrorCharacterLibrary.FindNow(o.model);
            var d = prefab ? prefab.GetComponent<MirrorSkeletonDriver>() : null;
            if (d && d.bones != null && d.refPos != null) usable.Add((o, d));
        }
        if (usable.Count == 0) { Debug.LogError("[DFMirror] PERFTEST no usable outfits / characters"); return; }
        int side = Mathf.CeilToInt(Mathf.Sqrt(characters));
        const float inch = 1 / 0.0254f;
        for (int i = 0; i < characters; i++)
        {
            var (o, d) = usable[i % usable.Count];
            int nb = d.bones.Length;
            var fc = new MirrorFakeWriter.FakeCharacter { model = d.model, kind = 2, x = CX + (i % side - side / 2.0) * 2.6, z = CZ + (i / side - side / 2.0) * 2.6, yawDegrees = i * 37 % 360, animate = true };
            fc.refPos = new float[nb * 3]; fc.refRot = new float[nb * 4]; fc.boneNames = new string[nb];
            for (int b = 0; b < nb; b++)
            {
                fc.refPos[3 * b] = d.refPos[b].x; fc.refPos[3 * b + 1] = d.refPos[b].y; fc.refPos[3 * b + 2] = d.refPos[b].z;
                fc.refRot[4 * b] = d.refRot[b].x; fc.refRot[4 * b + 1] = d.refRot[b].y; fc.refRot[4 * b + 2] = d.refRot[b].z; fc.refRot[4 * b + 3] = d.refRot[b].w;
                fc.boneNames[b] = d.bones[b] ? d.bones[b].name : "";
            }
            ulong attachedBase = 70000 + (ulong)i * 100;
            for (int k = 0; k < o.parts.Length; k++)
            {
                var p = o.parts[k];
                var q = new MirrorPartState { meshName = "mesh/" + p.mesh, shaderName = p.shader, materialCount = 1, qw = 1, sx = 1, sy = 1, sz = 1 };
                if (p.attached)
                {
                    var r = YawPitchRoll(p.r[0], p.r[1], p.r[2]);
                    q.sourceObjectId = attachedBase + (ulong)k; q.attachBone = p.bone;
                    q.flags = MirrorProtocol.PartVisible | MirrorProtocol.PartAttachedObject | MirrorProtocol.PartBoneAttached;
                    q.px = p.t[0] * inch; q.py = p.t[1] * inch; q.pz = p.t[2] * inch; q.qx = r.x; q.qy = r.y; q.qz = r.z; q.qw = r.w; q.sx = q.sy = q.sz = inch;
                }
                else { q.partIndex = (uint)p.partIndex; q.attachBone = -1; q.flags = MirrorProtocol.PartVisible | MirrorProtocol.PartSkinned; }
                if (p.textures != null) foreach (var t in p.textures) q.AddTexture((uint)t.material, t.name);
                fc.parts.Add(q);
            }
            writer.characters.Add(fc);
        }
    }

    // ---- effects block (MIRROR_PROTOCOL.md v1.3), written under its own seqlock bump right after the fake writer's frame ----
    static readonly byte[][] FxTexBytes = Array.ConvertAll(new[] { "sfx_ball_32x32_01.dds", "sfx_baseglow_01.dds", "particle_explosion_01_f16.dds" }, x => Encoding.ASCII.GetBytes(x));
    static readonly string[] FxTex = { "sfx_ball_32x32_01.dds", "sfx_baseglow_01.dds", "particle_explosion_01_f16.dds" };
    void P32(int o, uint v) { BitConverter.TryWriteBytes(new Span<byte>(fx, o, 4), v); }
    void PF(int o, float v) { BitConverter.TryWriteBytes(new Span<byte>(fx, o, 4), v); }
    void PD(int o, double v) { BitConverter.TryWriteBytes(new Span<byte>(fx, o, 8), v); }
    void WriteEffects(double t)
    {
        const int batches = 30, perBatch = 120, lightsN = 16, tracersN = 8, vertsPer = 24, decalsN = 20;
        int bo = 64, po = bo + batches * 128, lo = po + batches * perBatch * 48, to = lo + lightsN * 64, vo = to + tracersN * 64, dof = vo + tracersN * vertsPer * 16, end = dof + decalsN * 128;
        if (fx.Length < end) fx = new byte[end];
        Array.Clear(fx, 0, end);
        uint baseOff = MirrorProtocol.DefaultEffectsOffset;
        P32(0, MirrorProtocol.EffectsMagic); P32(4, 1); P32(8, (uint)end); P32(12, 0);
        P32(16, batches); P32(20, baseOff + (uint)bo); P32(24, batches * perBatch); P32(28, baseOff + (uint)po);
        P32(32, lightsN); P32(36, baseOff + (uint)lo); P32(40, tracersN); P32(44, baseOff + (uint)to);
        P32(48, tracersN * vertsPer); P32(52, baseOff + (uint)vo); P32(56, decalsN); P32(60, baseOff + (uint)dof);
        for (int b = 0; b < batches; b++)
        {
            int o = bo + b * 128; double a = b * 0.7, ox = CX + Math.Sin(a) * 14, oz = CZ + Math.Cos(a) * 14, oy = writer.GroundY(ox, oz) + 1;
            P32(o + 8, 1); P32(o + 12, (uint)(b % 2)); P32(o + 16, (uint)(b * perBatch)); P32(o + 20, perBatch); P32(o + 24, MirrorProtocol.EffectBatchFog);
            PD(o + 32, ox); PD(o + 40, oy); PD(o + 48, oz);
            var name = FxTexBytes[b % FxTex.Length]; Buffer.BlockCopy(name, 0, fx, o + 56, name.Length);
            for (int k = 0; k < perBatch; k++)
            {
                int p = po + (b * perBatch + k) * 48; double ph = t * 2 + k * 0.37;
                PF(p, (float)(Math.Sin(ph) * 0.8)); PF(p + 4, (float)((k % 20) * 0.1 + (t % 1))); PF(p + 8, (float)(Math.Cos(ph) * 0.8));
                PF(p + 12, 0.4f); PF(p + 16, (float)ph); PF(p + 20, 1); PF(p + 24, 0.6f); PF(p + 28, 0.3f); PF(p + 32, 0.8f);
                PF(p + 36, 0); PF(p + 40, 0); PF(p + 44, 1);
            }
        }
        for (int l = 0; l < lightsN; l++)
        {
            int o = lo + l * 64; double a = l * 0.4; double x = CX + Math.Sin(a) * 10, z = CZ + Math.Cos(a) * 10;
            PD(o + 8, x); PD(o + 16, writer.GroundY(x, z) + 2); PD(o + 24, z); PF(o + 32, 1); PF(o + 36, 0.6f); PF(o + 40, 0.2f); PF(o + 44, 1); PF(o + 48, 6); P32(o + 60, MirrorProtocol.EffectLightOuter);
        }
        for (int r = 0; r < tracersN; r++)
        {
            int o = to + r * 64; double x = CX + r * 2 - 8, z = CZ - 6;
            P32(o + 16, (uint)(r * vertsPer)); P32(o + 20, vertsPer); P32(o + 28, 1); PD(o + 32, x); PD(o + 40, writer.GroundY(x, z) + 1.5); PD(o + 48, z);
            for (int v = 0; v < vertsPer; v++)
            {
                int q = vo + (r * vertsPer + v) * 16; PF(q, (v / 2) * 0.5f); PF(q + 4, (v % 2) * 0.1f); PF(q + 8, (float)Math.Sin(t + v * 0.2)); fx[q + 12] = 255; fx[q + 13] = 200; fx[q + 14] = 80; fx[q + 15] = 200;
            }
        }
        for (int d = 0; d < decalsN; d++)
        {
            int o = dof + d * 128; double x = CX + (d % 5) * 3 - 6, z = CZ + (d / 5) * 3 - 6;
            PD(o + 8, x); PD(o + 16, writer.GroundY(x, z)); PD(o + 24, z); PF(o + 44, 1); PF(o + 48, 0.5f); PF(o + 52, 0.3f); PF(o + 56, 0.5f); PF(o + 60, 0.5f); PF(o + 72, 1);
        }
        var v0 = fxShm.View;
        long seq = System.Runtime.InteropServices.Marshal.ReadInt64(v0, MirrorProtocol.O_Seq);
        System.Runtime.InteropServices.Marshal.WriteInt64(v0, MirrorProtocol.O_Seq, seq + 1);
        System.Threading.Thread.MemoryBarrier();
        System.Runtime.InteropServices.Marshal.Copy(fx, 0, v0 + MirrorProtocol.DefaultEffectsOffset, end);
        System.Runtime.InteropServices.Marshal.WriteInt32(v0, MirrorProtocol.O_EventCount, end);
        System.Runtime.InteropServices.Marshal.WriteInt32(v0, MirrorProtocol.O_EventTableOffset, MirrorProtocol.DefaultEffectsOffset);
        System.Threading.Thread.MemoryBarrier();
        System.Runtime.InteropServices.Marshal.WriteInt64(v0, MirrorProtocol.O_Seq, seq + 2);
    }

    // ---- measurement -------------------------------------------------------------------------------------------------
    struct Stats { public double avgMs, p50, p95, p99, maxMs, fps, mainMs, scriptMs, allocKBPerFrame, allocKBPerSec; public int gcCount, frames; public double writerMs; public string applied, idle; public int appliedN; }

    IEnumerator Measure(float seconds, Action<Stats> done)
    {
        var s = new Stats();
        var mainRec = ProfilerRecorder.StartNew(ProfilerCategory.Internal, "Main Thread", 1);
        var allocRec = ProfilerRecorder.StartNew(ProfilerCategory.Memory, "GC Allocated In Frame", 1);
        var updRec = ProfilerRecorder.StartNew(ProfilerCategory.Scripts, "BehaviourUpdate", 1);
        var lateRec = ProfilerRecorder.StartNew(ProfilerCategory.Scripts, "LateBehaviourUpdate", 1);
        var dts = new List<double>(); double main = 0, script = 0, alloc = 0; int gc0 = GC.CollectionCount(0);
        appliedMs.Clear(); idleMs.Clear(); probing = true;
        writerTicks = 0; writerAlloc = 0;
        float t0 = Time.realtimeSinceStartup;
        yield return null;
        while (Time.realtimeSinceStartup - t0 < seconds)
        {
            yield return null;
            dts.Add(Time.unscaledDeltaTime * 1000.0);
            main += mainRec.LastValue / 1e6; script += (updRec.LastValue + lateRec.LastValue) / 1e6; alloc += allocRec.LastValue;
        }
        float el = Time.realtimeSinceStartup - t0;
        probing = false;
        s.applied = Summ(appliedMs); s.idle = Summ(idleMs); s.appliedN = appliedMs.Count;
        mainRec.Dispose(); allocRec.Dispose(); updRec.Dispose(); lateRec.Dispose();
        s.frames = dts.Count; s.gcCount = GC.CollectionCount(0) - gc0;
        double sum = 0; foreach (var d in dts) sum += d;
        dts.Sort();
        s.avgMs = sum / Math.Max(1, dts.Count); s.fps = dts.Count / el;
        double Pct(double q) => dts.Count == 0 ? 0 : dts[Math.Min(dts.Count - 1, (int)(q * dts.Count))];
        s.p50 = Pct(0.5); s.p95 = Pct(0.95); s.p99 = Pct(0.99); s.maxMs = dts.Count > 0 ? dts[dts.Count - 1] : 0;
        s.mainMs = main / Math.Max(1, dts.Count); s.scriptMs = script / Math.Max(1, dts.Count);
        s.writerMs = writerTicks * 1000.0 / System.Diagnostics.Stopwatch.Frequency / Math.Max(1, dts.Count);
        s.allocKBPerFrame = alloc / 1024.0 / Math.Max(1, dts.Count); s.allocKBPerSec = alloc / 1024.0 / el;
        done(s);
    }

    static string Summ(List<double> v)
    {
        if (v.Count == 0) return "-";
        v.Sort(); double sum = 0; foreach (var x in v) sum += x;
        return $"avg {sum / v.Count:F2} p50 {v[v.Count / 2]:F2} p95 {v[Math.Min(v.Count - 1, (int)(v.Count * 0.95))]:F2} max {v[v.Count - 1]:F2} ms";
    }
    void Line(string s) { report.AppendLine(s); Debug.Log("[DFMirror] PERFTEST " + s); }
    static string Fmt(Stats s) => $"frames {s.frames} fps {s.fps:F1} frame avg {s.avgMs:F2} ms p50 {s.p50:F2} p95 {s.p95:F2} p99 {s.p99:F2} max {s.maxMs:F1} | main thread {s.mainMs:F2} ms, scripts (Update+LateUpdate) {s.scriptMs:F2} ms of which fake client {s.writerMs:F2} ms -> mirror reader side {s.scriptMs - s.writerMs:F2} ms | GC alloc (fake client is allocation-free) {s.allocKBPerFrame:F1} KB/frame = {s.allocKBPerSec:F0} KB/s, gen0 collections {s.gcCount} |" +
        $"    mirror Update work per Unity frame WITH a new client frame ({s.appliedN}): {s.applied}; without: {s.idle}";

    /// <summary>Main camera render cost at 1600x900, GPU-synced (1x1 ReadPixels after each render).</summary>
    double RenderCost(Camera cam, int n, string png)
    {
        var rt = new RenderTexture(1600, 900, 24, RenderTextureFormat.ARGB32);
        var one = new Texture2D(1, 1, TextureFormat.RGBA32, false);
        var prev = cam.targetTexture; cam.targetTexture = rt;
        RenderTexture.active = rt;
        cam.Render(); one.ReadPixels(new Rect(0, 0, 1, 1), 0, 0); one.Apply();   // warm
        var sw = System.Diagnostics.Stopwatch.StartNew();
        for (int i = 0; i < n; i++) { cam.Render(); one.ReadPixels(new Rect(0, 0, 1, 1), 0, 0); one.Apply(); }
        double ms = sw.Elapsed.TotalMilliseconds / n;
        if (png != null)
        {
            var tex = new Texture2D(1600, 900, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, 1600, 900), 0, 0); tex.Apply();
            File.WriteAllBytes(Path.Combine(outDir, png), tex.EncodeToPNG()); Destroy(tex);
        }
        cam.targetTexture = prev; RenderTexture.active = null; rt.Release(); Destroy(rt); Destroy(one);
        return ms;
    }

    IEnumerator Run()
    {
        yield return null;
#if UNITY_EDITOR
        for (float w0 = Time.realtimeSinceStartup; Time.realtimeSinceStartup - w0 < 8;) yield return null;   // editor environment lighting job
#endif
        var ws = MirrorWorldStreamer.Instance;
        writing = true; nextPublish = Time.realtimeSinceStartupAsDouble;
        // wait for the world around the crowd, then add the crowd (ground heights need the terrain)
        float t0 = Time.realtimeSinceStartup;
        while (ws && (!ws.Ready || ws.CoverAlpha > 0 || ws.PendingCount > 0) && Time.realtimeSinceStartup - t0 < 180) yield return null;
        BuildCrowd();
        Line($"label {label}: {writer.characters.Count} characters, {placeholders} placeholder actors, effects 30x120 particles / 16 lights / 8 tracers / 20 decals, client 60 Hz, unity {Application.unityVersion}, editor {Application.isEditor}, " +
             $"targetFrameRate {Application.targetFrameRate}, vSync {QualitySettings.vSyncCount}, quality '{QualitySettings.names[QualitySettings.GetQualityLevel()]}'");
        for (float w = Time.realtimeSinceStartup; Time.realtimeSinceStartup - w < 6;) yield return null;   // build every model / part / effect group
        var actors = FindFirstObjectByType<MirrorActors>(); var fxc = FindFirstObjectByType<MirrorEffects>();
        Line($"scene: live actors {(actors ? actors.LiveCount : -1)}, parts {CountParts()}, effect batches {(fxc ? fxc.LastBatches : -1)} particles {(fxc ? fxc.LastParticles : -1)} lights {(fxc ? fxc.LastLights : -1)} decals {(fxc ? fxc.LastDecals : -1)}");

        // 1) as configured by the bootstrap (pacing, quality preset of this build)
        Stats s = default;
        yield return Measure(10, x => s = x); Line("as configured:   " + Fmt(s));
        // 2) unpaced (targetFrameRate -1) to compare CPU cost per frame with the old code
        int keepFps = Application.targetFrameRate; Application.targetFrameRate = -1;
        var pacer = Type.GetType("MirrorPerf"); var pacerOff = pacer?.GetField("PacingEnabled");
        pacerOff?.SetValue(null, false);
        yield return Measure(10, x => s = x); Line("unpaced:         " + Fmt(s));
        pacerOff?.SetValue(null, true); Application.targetFrameRate = keepFps;

        // 3) render cost per quality preset (the scene stays the same; writer paused so every render sees one frame)
        writing = false;
        for (int i = 0; i < 5; i++) yield return null;
        var cam = Camera.main;
        var presets = Type.GetType("MirrorQuality");
        var apply = presets?.GetMethod("Apply", new[] { typeof(string) });
        if (apply == null) Line($"render 1600x900 (current settings): {RenderCost(cam, 30, $"perf_{label}_current.png"):F2} ms/frame");
        else
        {
            string current = (string)presets.GetProperty("Current").GetValue(null);
            foreach (var q in new[] { "low", "medium", "high", "ultra" })
            {
                apply.Invoke(null, new object[] { q });
                yield return null; yield return null;
                Line($"render 1600x900 preset {q}: {RenderCost(cam, 30, $"perf_{label}_{q}.png"):F2} ms/frame");
            }
            apply.Invoke(null, new object[] { current });
        }
        // close-up of the crowd (captures to LOOK at)
        writer.radius = 7; writer.height = 2.2; writer.lookHeight = 1.4; writer.orbitSeconds = 1e9; simT = 0; writing = true;
        for (int i = 0; i < 20; i++) yield return null;
        writing = false; yield return null; yield return null;
        RenderCost(cam, 1, $"perf_{label}_closeup.png");
        File.WriteAllText(Path.Combine(outDir, $"perf_{label}.txt"), report.ToString());
        Debug.Log("[DFMirror] PERFTEST done");
        var restore = presets?.GetMethod("RestoreForEditor"); restore?.Invoke(null, null);
        Finish(0);
    }

    static int CountParts() { int n = 0; foreach (var p in FindObjectsByType<MirrorPartSet>(FindObjectsSortMode.None)) n += p.PartCount; return n; }

    static void Finish(int code)
    {
#if UNITY_EDITOR
        UnityEditor.EditorApplication.Exit(code);
#else
        Application.Quit(code);
#endif
    }
}

[DefaultExecutionOrder(900)]
public class MirrorPerfProbeEnd : MonoBehaviour
{
    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void Init()
    {
        if (MirrorArgs.Get("-dfMirrorPerfTest") == null) return;
        new GameObject("DFMirror Perf Probe").AddComponent<MirrorPerfProbeEnd>();
    }
    void Update()
    {
        if (!MirrorPerfTestDriver.probing) return;
        double ms = (System.Diagnostics.Stopwatch.GetTimestamp() - MirrorPerfTestDriver.probeStart) * 1000.0 / System.Diagnostics.Stopwatch.Frequency;
        var r = MirrorReader.Instance;
        (r && r.NewFrameThisUpdate ? MirrorPerfTestDriver.appliedMs : MirrorPerfTestDriver.idleMs).Add(ms);
    }
}
