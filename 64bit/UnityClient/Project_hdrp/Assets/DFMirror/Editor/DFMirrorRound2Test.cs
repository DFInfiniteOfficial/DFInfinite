// ROUND2 merge test (batch, edit mode, private mappings only): the Unity glue for the native round-2 additions.
//  1. part extras shaderUse (+36): local diffuse only with bit0, object diffuse only with bit2, ambient never a colour, pain
//     factor / v offset roles; unresolved shaders keep the v1.5 rule (MirrorPartSet.MaterialTint on a hand-made extras buffer).
//  2. header bit6 clientScene decodes and a bit6 frame is accepted like any other.
//  3. lifeState: the native feed (dfunity_mirror_tests.exe --serve --v15 --dead) -> actor 1 dead, actor 2 downed, both still shown.
//  4. lightning at night lights the scene (render luminance with a strike vs without).
//   Unity.exe -batchmode -projectPath ... -executeMethod DFMirrorRound2Test.Run -logFile ...   (-dfRound2Serve <exe> to pick the feed)
using System;
using System.Diagnostics;
using System.IO;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using Debug = UnityEngine.Debug;

public static class DFMirrorRound2Test
{
    static string[] ServeExes => new[]
    {
        DFPaths.Combine(DFPaths.Rebuild64, "out", "native_unity6", "Release", "dfunity_mirror_tests.exe"),
        DFPaths.Combine(DFPaths.Rebuild64, "out", "native_unity_native", "Release", "dfunity_mirror_tests.exe"),
    };
    static string ShotDir => DFPaths.Combine(DFPaths.Screenshots, "round2_merge");

    public static void Run()
    {
        int f = 0;
        try { f = RunTest(); }
        catch (Exception e) { Debug.LogError("[DFMirror] ROUND2 TEST exception: " + e); f = 99; }
        if (Application.isBatchMode) EditorApplication.Exit(f > 0 ? 2 : 0);
    }

    static void Fail(ref int fails, string what) { Debug.LogError("[DFMirror] ROUND2 TEST: " + what); fails++; }

    static int RunTest()
    {
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        var camera = cam.GetComponent<Camera>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        env.Init();
        int fails = 0;

        // ---- 1. shaderUse rules
        {
            var buf = new byte[MirrorProtocol.PartExtraBytes];
            void U(int o, uint v) => BitConverter.TryWriteBytes(new Span<byte>(buf, o, 4), v);
            void F(int o, float v) => BitConverter.TryWriteBytes(new Span<byte>(buf, o, 4), v);
            U(0, MirrorProtocol.PartExtraMaterialState); U(4, 5);
            int M(int m) => MirrorProtocol.PX_Materials + m * MirrorProtocol.PartExtraMaterialBytes;
            for (int m = 0; m < 5; m++) { F(M(m) + 16, 1); F(M(m) + 20, 0.3f); F(M(m) + 24, 0.3f); F(M(m) + 28, 1); F(M(m), 0.8f); }   // red-ish local diffuse, ambient.x 0.8
            U(M(0) + 36, MirrorProtocol.UseResolved | MirrorProtocol.UseObjectDiffuse);                                       // standard actor shader: local diffuse unused
            U(M(1) + 36, MirrorProtocol.UseResolved | MirrorProtocol.UseLocalDiffuse | MirrorProtocol.UseObjectDiffuse);      // dye shader
            U(M(2) + 36, MirrorProtocol.UseResolved | MirrorProtocol.UseLocalAmbient | MirrorProtocol.UseObjectDiffuse | (MirrorProtocol.RolePainFactor << 8)); // animface
            U(M(3) + 36, MirrorProtocol.UseResolved | MirrorProtocol.UseLocalAmbient | (MirrorProtocol.RoleVOffset << 8));    // sm_scroll
            U(M(4) + 36, 0);                                                                                                  // unresolved / old writer
            reader.SetPartExtrasForTest(buf, buf.Length);
            var p = new MirrorPartState { extraSlot = 1, extraFlags = MirrorProtocol.PartExtraMaterialState, odR = 1, odG = 1, odB = 1, odA = 0.5f };
            var od = new Color(1, 1, 1, 0.5f);
            Color c0 = MirrorPartSet.MaterialTint(reader, p, 0, od, out float v0);
            Color c1 = MirrorPartSet.MaterialTint(reader, p, 1, od, out _);
            Color c2 = MirrorPartSet.MaterialTint(reader, p, 2, od, out _);
            Color c3 = MirrorPartSet.MaterialTint(reader, p, 3, od, out float v3);
            Color c4 = MirrorPartSet.MaterialTint(reader, p, 4, od, out _);
            Debug.Log($"[DFMirror] ROUND2 shaderUse: std {c0} dye {c1} face {c2} scroll {c3} v {v3} unresolved {c4}");
            if (Mathf.Abs(c0.g - 1) > 1e-3f || Mathf.Abs(c0.a - 0.5f) > 1e-3f || v0 != 0) Fail(ref fails, "standard shader took the local diffuse (or lost the object fade)");
            if (Mathf.Abs(c1.g - 0.3f) > 1e-3f || Mathf.Abs(c1.a - 0.5f) > 1e-3f) Fail(ref fails, "dye shader did not take the local diffuse");
            if (!(c2.g < 0.7f && c2.r > 0.85f) || c2.r > 1.001f) Fail(ref fails, "pain factor not applied as a reddening (or ambient added as a colour)");
            if (Mathf.Abs(c3.a - 1) > 1e-3f || Mathf.Abs(c3.g - 1) > 1e-3f || Mathf.Abs(v3 - 0.8f) > 1e-4f) Fail(ref fails, "v offset role wrong (object diffuse must be unused, v = ambient.x)");
            if (Mathf.Abs(c4.g - 0.3f) > 1e-3f || Mathf.Abs(c4.a - 0.5f) > 1e-3f) Fail(ref fails, "unresolved shader lost the v1.5 rule");
            reader.SetPartExtrasForTest(new byte[64 * MirrorProtocol.PartExtraBytes], 0);
        }

        // ---- 2. clientScene bit6
        {
            var hb = new byte[MirrorProtocol.HeaderBytes];
            BitConverter.TryWriteBytes(new Span<byte>(hb, MirrorProtocol.O_Flags, 4), MirrorProtocol.FlagInWorld | MirrorProtocol.FlagClientScene);
            BitConverter.TryWriteBytes(new Span<byte>(hb, MirrorProtocol.O_MinorVersion, 4), 5u);
            var h = MirrorHeader.Decode(hb);
            if (!h.ClientScene || !h.InWorld) Fail(ref fails, "clientScene bit6 not decoded");
        }

        // ---- 3. lifeState through the native feed
        string exe = MirrorArgs.Get("-dfRound2Serve");
        if (string.IsNullOrEmpty(exe)) foreach (var e in ServeExes) if (File.Exists(e)) { exe = e; break; }
        if (string.IsNullOrEmpty(exe) || !File.Exists(exe)) Fail(ref fails, "no round-2 native feed found");
        else
        {
            string mapping = @"Local\DF64UnityMirror_v1_round2_merge_" + Process.GetCurrentProcess().Id;
            reader.mappingName = mapping;
            double ox = 3060.8, oz = -1583.1, oy = DFMirrorTools.TerrainY(ox, oz);
            var psi = new ProcessStartInfo(exe, string.Format(System.Globalization.CultureInfo.InvariantCulture, "--serve 10 --name {3} --v15 --dead --origin {0:F3} {1:F3} {2:F3}", ox, oy, oz, mapping))
            { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, WindowStyle = ProcessWindowStyle.Hidden };
            MirrorCharacterLibrary.Find(""); var lib = MirrorPartLibrary.Instance;
            using (var serve = Process.Start(psi))
            {
                try
                {
                    var sw = Stopwatch.StartNew();
                    bool got = false, clientSceneSeen = false; uint life1 = 0, life2 = 0, life0 = 0; bool dead1 = false, downed2 = false;
                    while (sw.Elapsed.TotalSeconds < 8)
                    {
                        if (reader.Poll(true) && !reader.HeaderOnlyThisUpdate && reader.Actors.Count > 2)
                        {
                            got = true; clientSceneSeen |= reader.Current.ClientScene;
                            life0 = reader.Actors[0].lifeState; life1 = reader.Actors[1].lifeState; life2 = reader.Actors[2].lifeState;
                            dead1 = reader.Actors[1].Dead; downed2 = reader.Actors[2].Downed;
                            cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader);
                            if (sw.Elapsed.TotalSeconds > 3) break;
                        }
                        System.Threading.Thread.Sleep(15);
                    }
                    Debug.Log($"[DFMirror] ROUND2 feed {Path.GetFileName(Path.GetDirectoryName(Path.GetDirectoryName(exe)))}: frames {got} lifeState {life0}/{life1}/{life2} dead1 {dead1} downed2 {downed2} clientScene {clientSceneSeen}");
                    if (!got) Fail(ref fails, "no frame from the native feed");
                    else
                    {
                        if (life0 != MirrorProtocol.LifeAlive || life1 != MirrorProtocol.LifeDead || !dead1 || life2 != MirrorProtocol.LifeDowned || !downed2) Fail(ref fails, "lifeState / dead / downed not decoded");
                        // dead and downed actors stay visible
                        int shown = 0;
                        foreach (var t in UnityEngine.Object.FindObjectsByType<Transform>(FindObjectsInactive.Include, FindObjectsSortMode.None))
                            if (t.parent && t.parent.name == "Mirror Actors" && t.gameObject.activeSelf) shown++;
                        Debug.Log($"[DFMirror] ROUND2 actors shown {shown} of {reader.Actors.Count}");
                        if (shown < 3) Fail(ref fails, "dead / downed actors hidden");
                        float lum = DFMirrorTools.Render(camera, Path.Combine(ShotDir, "r2_dead_downed.png"), out _, out _);
                        Debug.Log($"[DFMirror] ROUND2 dead/downed capture lum {lum:F3}");
                    }
                }
                finally { try { if (!serve.HasExited) serve.Kill(); } catch (Exception) { } }
            }
            typeof(MirrorReader).GetMethod("OnDisable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        }

        // ---- 4. night lightning lights the scene
        {
            string mapping = @"Local\DF64UnityMirror_v1_round2_flash_" + Process.GetCurrentProcess().Id;
            typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
            reader.mappingName = mapping;
            using (var w = new MirrorFakeWriter(mapping))
            {
                w.minorVersion = 5; w.GroundY = DFMirrorTools.TerrainY;
                w.centerY = DFMirrorTools.TerrainY(w.centerX, w.centerZ); w.radius = 150; w.height = 22; w.lookHeight = 55;
                float Shot(string name, bool strike)
                {
                    w.WriteFrame(34.5, 23, 1, 0, 1, 1f, 2);
                    reader.Poll(true);
                    var h = reader.Current; h.fogStart = 50; h.fogEnd = 700;
                    cam.Apply(h); env.Apply(h, cam.transform);
                    if (strike) { env.Sky.Strike(34.5 - 0.03, cam.transform); env.Apply(h, cam.transform); }
                    float l = DFMirrorTools.Render(camera, Path.Combine(ShotDir, name + ".png"), out _, out _);
                    Debug.Log($"[DFMirror] ROUND2 {name}: flash {env.Sky.Flash:F2} light I={env.sun.intensity:F2} fwd {env.sun.transform.forward} ambient probe {RenderSettings.ambientProbe[0, 0]:F3} lum {l:F3}");
                    return l;
                }
                float dark = Shot("r2_night_storm", false);
                float lit = Shot("r2_night_storm_strike", true);
                env.Sky.Strike(-100, null);   // end the flash (restores the ambient probe on the next Apply)
                Debug.Log($"[DFMirror] ROUND2 night strike luminance {dark:F3} -> {lit:F3} (x{lit / Mathf.Max(1e-4f, dark):F2})");
                if (!(lit > dark * 1.6f)) Fail(ref fails, "a night lightning strike does not light the scene");
            }
        }
        Debug.Log($"[DFMirror] ROUND2 TEST done, {fails} failures");
        return fails;
    }
}
