// v1.2 UI overlay test (batch): runs the native fake client (rebuild64 dfunity_mirror_tests --serve --ui shared|cpu --origin ...,
// no window) against the real mirror mapping, takes its world frame (camera orbiting a point of the S18 scene) and its test HUD,
// renders the Unity camera, composites the UI with MirrorUiOverlay's material and writes
//   Screenshots\mirror_ui_<mode>_world.png (Unity only) and mirror_ui_<mode>.png (with the overlay),
// plus pixel checks: opaque bar / crosshair = the client's bytes, transparent area = unchanged world, 50 % chat box =
// world * 0.5 in gamma space (the client's blend).
// Batch: Unity.exe -batchmode -quit -projectPath ... -executeMethod DFMirrorUiTest.Run   (UiAndBuild = Run + DFMirrorTools.Build)
using System;
using System.Diagnostics;
using System.IO;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using Debug = UnityEngine.Debug;

public static class DFMirrorUiTest
{
    static string ServeExe => DFPaths.Combine(DFPaths.Rebuild64, "out", "native_unity", "Release", "dfunity_mirror_tests.exe");
    static string ShotDir => DFPaths.Screenshots;
    const string MaterialPath = "Assets/DFMirror/Resources/DFMirrorUIOverlay.mat";

    /// <summary>Resources/DFMirrorUIOverlay.mat (DFMirror/UIOverlay), loaded by MirrorUiOverlay and so included in the player.</summary>
    public static Material EnsureMaterial()
    {
        var m = AssetDatabase.LoadAssetAtPath<Material>(MaterialPath);
        if (m) return m;
        var sh = Shader.Find("DFMirror/UIOverlay");
        if (!sh) { Debug.LogError("[DFMirror] UIOverlay shader missing"); return null; }
        m = new Material(sh); AssetDatabase.CreateAsset(m, MaterialPath); AssetDatabase.SaveAssets();
        return m;
    }

    /// <summary>DFMirrorUI.dll: Editor + Windows x64 player, preloaded so UnityPluginLoad hands it Unity's D3D11 device.</summary>
    public static void EnsurePlugin()
    {
        var pi = AssetImporter.GetAtPath("Assets/Plugins/x86_64/DFMirrorUI.dll") as PluginImporter;
        if (!pi) { Debug.LogError("[DFMirror] Assets/Plugins/x86_64/DFMirrorUI.dll missing (Tools/plugin/build_plugin.cmd)"); return; }
        if (pi.isPreloaded && pi.GetCompatibleWithEditor() && pi.GetCompatibleWithPlatform(BuildTarget.StandaloneWindows64)) return;
        pi.SetCompatibleWithAnyPlatform(false); pi.SetCompatibleWithEditor(true); pi.SetEditorData("CPU", "x86_64"); pi.SetEditorData("OS", "Windows");
        pi.SetCompatibleWithPlatform(BuildTarget.StandaloneWindows64, true); pi.SetPlatformData(BuildTarget.StandaloneWindows64, "CPU", "x86_64");
        pi.isPreloaded = true; pi.SaveAndReimport();
        Debug.Log("[DFMirror] DFMirrorUI.dll import settings: Editor + Win64, preloaded");
    }

    public static void UiAndBuild() { int f = RunTests(); DFMirrorTools.Build(); if (f > 0 && Application.isBatchMode) EditorApplication.Exit(2); }
    public static void Run() { int f = RunTests(); if (f > 0 && Application.isBatchMode) EditorApplication.Exit(2); }

    static int RunTests()
    {
        EnsurePlugin();
        var mat = EnsureMaterial();
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        var overlay = reader.GetComponent<MirrorUiOverlay>(); if (!overlay) overlay = reader.gameObject.AddComponent<MirrorUiOverlay>();
        overlay.overlayMaterial = mat;
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        env.Init();
        double ox = 3060.8, oz = -1583.1, oy = DFMirrorTools.TerrainY(ox, oz);
        int fails = 0;
        foreach (var mode in new[] { "shared", "cpu" }) fails += RunMode(mode, ox, oy, oz, reader, env, actors, cam, overlay);
        actors.Clear();
        Debug.Log($"[DFMirror] UI TEST done, {fails} failures");
        return fails;
    }

    static int RunMode(string mode, double ox, double oy, double oz, MirrorReader reader, MirrorEnvironment env, MirrorActors actors, MirrorCamera cam, MirrorUiOverlay overlay)
    {
        var psi = new ProcessStartInfo(ServeExe, string.Format(System.Globalization.CultureInfo.InvariantCulture, "--serve 60 --ui {0} --origin {1:F3} {2:F3} {3:F3}", mode, ox, oy, oz))
        { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, WindowStyle = ProcessWindowStyle.Hidden };
        using var serve = Process.Start(psi);
        try
        {
            uint want = mode == "shared" ? MirrorProtocol.UiModeSharedTexture : MirrorProtocol.UiModeCpu;
            var sw = Stopwatch.StartNew(); bool ui = false;
            while (sw.Elapsed.TotalSeconds < 15)
            {
                reader.Poll(true);
                if (reader.HasFrame && overlay.UpdateNow() && overlay.Mode == want && overlay.UiFrameIndex >= 2) { ui = true; break; }
                System.Threading.Thread.Sleep(100);
            }
            if (!ui) { Debug.LogError($"[DFMirror] UI TEST {mode}: no UI image ({overlay.Status}), serve exited={serve.HasExited}"); return 1; }
            System.Threading.Thread.Sleep(100);
            reader.Poll(true); overlay.UpdateNow();
            cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader); env.SimulateWeather(1);
            var camera = cam.GetComponent<Camera>();
            int w = 1280, h = 720;
            var rt = new RenderTexture(w, h, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 };
            camera.targetTexture = rt; for (int k = 0; k < 3; k++) camera.Render(); camera.targetTexture = null;
            var world = Read(rt, w, h); Save(world, Path.Combine(ShotDir, $"mirror_ui_{mode}_world.png"));
            bool composed = overlay.Composite(rt);
            var comp = Read(rt, w, h); Save(comp, Path.Combine(ShotDir, $"mirror_ui_{mode}.png"));
            UnityEngine.Object.DestroyImmediate(rt);
            int fails = composed ? 0 : 1;
            // UI coordinates are top-down; ReadPixels rows are bottom-up.
            Color32 W(int x, int y) => world.GetPixel(x, h - 1 - y);
            Color32 C(int x, int y) => comp.GetPixel(x, h - 1 - y);
            fails += Expect(mode, "health bar (opaque red 208,32,32)", C(100, 30), new Color32(208, 32, 32, 255), 3);
            fails += Expect(mode, "crosshair (opaque white)", C(634, 360), new Color32(255, 255, 255, 255), 3);
            fails += Expect(mode, "transparent area = world", C(900, 300), W(900, 300), 2);
            fails += Expect(mode, "transparent area 2 = world", C(200, 400), W(200, 400), 2);
            var under = W(450, 535);
            fails += Expect(mode, "chat box 50 % black (gamma-space blend, as the client)", C(450, 535), Half(under), 6);   // 2.2 power vs the sRGB curve: <= 5/255 darker in the dark range
            Debug.Log($"[DFMirror] UI TEST {mode}: {overlay.Status}, ui frame {overlay.UiFrameIndex}, plugin copies {(mode == "shared" ? MirrorUiOverlay.DFUI_Copies().ToString() : "-")}, cam {cam.transform.position}, world under chat {under}");
            UnityEngine.Object.DestroyImmediate(world); UnityEngine.Object.DestroyImmediate(comp);
            return fails;
        }
        finally
        {
            try { if (!serve.HasExited) serve.Kill(); } catch (Exception) { }
            System.Threading.Thread.Sleep(300);
            overlay.UpdateNow(); // closes the texture once the header says shutting down / the next mode differs
        }
    }

    static Color32 Half(Color32 c)
    {
        byte f(byte v) => (byte)Mathf.RoundToInt(v * 0.5f);
        return new Color32(f(c.r), f(c.g), f(c.b), 255);
    }
    static int Expect(string mode, string what, Color32 got, Color32 want, int tol)
    {
        bool ok = Math.Abs(got.r - want.r) <= tol && Math.Abs(got.g - want.g) <= tol && Math.Abs(got.b - want.b) <= tol;
        Debug.Log($"[DFMirror] UI TEST {mode} {what}: got ({got.r},{got.g},{got.b}) want ({want.r},{want.g},{want.b}) -> {(ok ? "OK" : "FAIL")}");
        return ok ? 0 : 1;
    }
    static Texture2D Read(RenderTexture rt, int w, int h)
    {
        RenderTexture.active = rt;
        var t = new Texture2D(w, h, TextureFormat.RGB24, false); t.ReadPixels(new Rect(0, 0, w, h), 0, 0); t.Apply();
        RenderTexture.active = null; return t;
    }
    static void Save(Texture2D t, string file) => File.WriteAllBytes(file, t.EncodeToPNG());
}
