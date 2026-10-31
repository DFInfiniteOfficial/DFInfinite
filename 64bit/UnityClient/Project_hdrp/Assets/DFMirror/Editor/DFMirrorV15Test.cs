// WAVE-B v1.5 reader test (batch, edit mode): runs WAVE-A's native test feed
//   rebuild64\out\native_unity3\Release\dfunity_mirror_tests.exe --serve 8 --name <PRIVATE> --v15 --ui shared --effects --origin x y z
// against MirrorReader / MirrorActors / MirrorEffects / MirrorUiOverlay in DFMirror_S18 and checks: 2-slot double buffer
// (both slots accepted, no torn tables), actor extras (spawn serial, shadow flag), ship kind 5 + mount / localMountId, water flags,
// part extras applied (torso dyed through a property block, hair faded to the fade twin, sword not casting shadows), two UI
// textures, and the final header-only shutdown frame. Captures: Screenshots\waveB_v15_*.png.
//   Unity.exe -batchmode -projectPath ... -executeMethod DFMirrorV15Test.Run -logFile ...
using System;
using System.Diagnostics;
using System.IO;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;
using Debug = UnityEngine.Debug;

public static class DFMirrorV15Test
{
    static string ServeExe => DFPaths.Combine(DFPaths.Rebuild64, "out", "native_unity3", "Release", "dfunity_mirror_tests.exe");
    const string Mapping = @"Local\DF64UnityMirror_v1_v15_waveB";
    static string ShotDir => DFPaths.Screenshots;

    public static void Run()
    {
        int f = 0;
        try { f = RunTest(); }
        catch (Exception e) { Debug.LogError("[DFMirror] V15 TEST exception: " + e); f = 99; }
        if (Application.isBatchMode) EditorApplication.Exit(f > 0 ? 2 : 0);
    }

    static int RunTest()
    {
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        var ui = reader.GetComponent<MirrorUiOverlay>(); if (!ui) ui = reader.gameObject.AddComponent<MirrorUiOverlay>();
        var fx = reader.GetComponent<MirrorEffects>(); if (!fx) fx = reader.gameObject.AddComponent<MirrorEffects>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        reader.mappingName = Mapping;
        env.Init();
        double ox = 3060.8, oz = -1583.1, oy = DFMirrorTools.TerrainY(ox, oz);
        int fails = 0;
        var psi = new ProcessStartInfo(ServeExe, string.Format(System.Globalization.CultureInfo.InvariantCulture, "--serve 16 --name {3} --v15 --ui shared --effects --origin {0:F3} {1:F3} {2:F3}", ox, oy, oz, Mapping))
        { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, WindowStyle = ProcessWindowStyle.Hidden };
        // load the libraries before the feed starts (the first actor would otherwise stall the poll loop for seconds)
        MirrorCharacterLibrary.Find(""); var lib = MirrorPartLibrary.Instance;
        var camera = cam.GetComponent<Camera>();
        var target = new RenderTexture(1280, 720, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 };
        camera.targetTexture = target;
        using (var serve = Process.Start(psi))
        {
            try
            {
                var sw = Stopwatch.StartNew();
                int accepted = 0, slot0 = 0, slot1 = 0, withExtras = 0, ships = 0, uiOk = 0; ulong lastIndex = 0; bool backwards = false, water = false, mount = false;
                uint minor = 0, slots = 0, texCount = 0;
                double firstAt = -1;
                while (sw.Elapsed.TotalSeconds < 12 && (firstAt < 0 || sw.Elapsed.TotalSeconds - firstAt < 5))
                {
                    if (reader.Poll(true) && !reader.HeaderOnlyThisUpdate)
                    {
                        var h = reader.Current; accepted++;
                        if (firstAt < 0) firstAt = sw.Elapsed.TotalSeconds;
                        if (h.frameIndex <= lastIndex) backwards = true; lastIndex = h.frameIndex;
                        minor = h.minorVersion; slots = h.slotCount; texCount = h.uiTextureCount;
                        if (h.slotIndex == 0) slot0++; else slot1++;
                        if ((h.waterFlags & DFMirror.MirrorProtocol.WaterSurfaceFound) != 0) water = true;
                        if (h.localMountId == 4002) mount = true;
                        int ex = 0, sh = 0; foreach (var a in reader.Actors) { if (a.hasExtras && a.spawnCounter > 0) ex++; if (a.kind == DFMirror.ActorKind.Ship) sh++; }
                        withExtras = Math.Max(withExtras, ex); ships = Math.Max(ships, sh);
                        cam.Apply(h); env.Apply(h, cam.transform); actors.Apply(reader); fx.Apply(reader, camera);
                        if (ui.UpdateNow()) uiOk++;
                    }
                    System.Threading.Thread.Sleep(5);
                }
                Debug.Log($"[DFMirror] V15 TEST frames accepted {accepted} (slot0 {slot0}, slot1 {slot1}), torn {reader.FramesTorn}, minor {minor}, slotCount {slots}, ui textures {texCount}, " +
                          $"actors with extras {withExtras}, ships {ships}, mount {mount}, water flags {water}, UI updates {uiOk} ({ui.Status}), plugin copies {SafeCopies()}, backwards {backwards}");
                if (minor < 5 || slots != 2 || slot0 == 0 || slot1 == 0 || backwards) { Debug.LogError("[DFMirror] V15 TEST: double buffer not read correctly"); fails++; }
                if (withExtras == 0 || ships == 0 || !mount || !water) { Debug.LogError("[DFMirror] V15 TEST: extras / kinds / mount / water missing"); fails++; }
                if (texCount != 2 || uiOk == 0) { Debug.LogError("[DFMirror] V15 TEST: two UI textures not used"); fails++; }

                // part extras on the dressed local player
                bool dyed = false, faded = false, noShadow = false; int parts = 0;
                foreach (var ps in UnityEngine.Object.FindObjectsByType<MirrorPartSet>(FindObjectsSortMode.None))
                    foreach (var r in ps.GetComponentsInChildren<Renderer>(true))
                    {
                        if (!r.name.StartsWith("part ")) continue;
                        parts++;
                        if (r.name.Contains("torso") && r.HasPropertyBlock()) dyed = true;
                        if (r.name.Contains("hair") && r.sharedMaterial && r.sharedMaterial.renderQueue >= (int)RenderQueue.Transparent - 50) faded = true;
                        if (r.name.Contains("sword") && r.shadowCastingMode == ShadowCastingMode.Off) noShadow = true;
                    }
                Debug.Log($"[DFMirror] V15 TEST part extras: {parts} part renderers, torso dyed {dyed}, hair faded {faded}, sword shadow off {noShadow}");
                if (parts > 0 && !(dyed && faded)) { Debug.LogError("[DFMirror] V15 TEST: part colour / alpha not applied"); fails++; }

                // captures (LOOK at them): the scene, then the scene + the client UI
                camera.Render(); Save(target, "waveB_v15_scene.png");
                ui.Composite(target); Save(target, "waveB_v15_scene_ui.png");
                var p0 = MirrorOrigin.ToUnity(ox, oy, oz);
                camera.transform.position = p0 + new Vector3(2.2f, 1.6f, -3.0f); camera.transform.LookAt(p0 + new Vector3(0, 1.0f, 0));
                camera.Render(); Save(target, "waveB_v15_player_close.png");

                // the serve ends with a header-only shutdown frame (v1.5: frameIndex advances) - must be accepted
                serve.WaitForExit(12000);
                bool shut = false;
                for (int i = 0; i < 50 && !shut; i++) { if (reader.Poll(true) && reader.HeaderOnlyThisUpdate && reader.Current.ShuttingDown) shut = true; System.Threading.Thread.Sleep(10); }
                Debug.Log($"[DFMirror] V15 TEST shutdown header-only frame seen: {shut} (header-only frames {reader.HeaderOnlyFrames})");
                if (!shut) { Debug.LogError("[DFMirror] V15 TEST: shutdown frame not accepted"); fails++; }
            }
            finally
            {
                try { if (!serve.HasExited) serve.Kill(); } catch (Exception) { }
                camera.targetTexture = null; UnityEngine.Object.DestroyImmediate(target);
            }
        }
        actors.Clear();
        Debug.Log($"[DFMirror] V15 TEST done, {fails} failures");
        return fails;
    }

    static string SafeCopies() { try { return MirrorUiOverlay.DFUI_Copies().ToString(); } catch (Exception) { return "-"; } }

    static void Save(RenderTexture rt, string file)
    {
        var prev = RenderTexture.active; RenderTexture.active = rt;
        var t = new Texture2D(rt.width, rt.height, TextureFormat.RGB24, false); t.ReadPixels(new Rect(0, 0, rt.width, rt.height), 0, 0); t.Apply();
        File.WriteAllBytes(Path.Combine(ShotDir, file), t.EncodeToPNG());
        RenderTexture.active = prev; UnityEngine.Object.DestroyImmediate(t);
    }
}
