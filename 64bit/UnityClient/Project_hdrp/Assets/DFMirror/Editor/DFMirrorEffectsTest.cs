// v1.3 effects test (batch): runs the native fake client (rebuild64 dfunity_mirror_tests --serve --effects --time 1.3 --origin ...,
// no window): a 48-particle fire emitter (sfx_ball_32x32_01), an ADDITIVE glow (sfx_baseglow_01), an explosion sprite on a 4x4
// atlas (particle_explosion_01_f16), two point lights, a tracer arc and a blood splat, 3.5 m in front of a point of the S18 scene.
// Renders the Unity camera with and without the effects, then again with an opaque wall between the camera and the fire, and
// checks pixels:
//   * fire / explosion / tracer change the picture where they project;
//   * the additive glow only brightens (never darkens) and adds blue;
//   * the blood splat reddens the ground;
//   * behind the wall the fire is gone (depth test against the scene), while the glow beside the wall still shows.
// Screenshots\mirror_fx_base.png / mirror_fx_on.png / mirror_fx_wall_on.png / mirror_fx_wall_off.png / mirror_fx_close.png.
// Batch: Unity.exe -batchmode -quit -projectPath ... -executeMethod DFMirrorEffectsTest.Run   (RunAndBuild = Run + DFMirrorTools.Build)
using System;
using System.Diagnostics;
using System.IO;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using Debug = UnityEngine.Debug;

public static class DFMirrorEffectsTest
{
    static string ServeExe => DFPaths.Combine(DFPaths.Rebuild64, "out", "native_unity", "Release", "dfunity_mirror_tests.exe");
    static string ShotDir => DFPaths.Screenshots;
    const int W = 1280, H = 720;

    /// <summary>Resources/DFMirrorEffect.mat + DFMirrorBlood.mat (so both shaders are in the player).</summary>
    public static void EnsureMaterials()
    {
        foreach (var (path, shader) in new[] { ("Assets/DFMirror/Resources/DFMirrorEffect.mat", "DFMirror/EffectParticle"), ("Assets/DFMirror/Resources/DFMirrorBlood.mat", "DFMirror/BloodDecal") })
        {
            if (AssetDatabase.LoadAssetAtPath<Material>(path)) continue;
            var sh = Shader.Find(shader);
            if (!sh) { Debug.LogError("[DFMirror] shader missing: " + shader); continue; }
            AssetDatabase.CreateAsset(new Material(sh), path);
        }
        AssetDatabase.SaveAssets();
    }

    public static void RunAndBuild() { int f = RunTest(); DFMirrorTools.Build(); if (f > 0 && Application.isBatchMode) EditorApplication.Exit(2); }
    public static void Run() { int f = RunTest(); if (f > 0 && Application.isBatchMode) EditorApplication.Exit(2); }

    static int RunTest()
    {
        AssetDatabase.Refresh();
        EnsureMaterials();
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        var ui = reader.GetComponent<MirrorUiOverlay>(); if (ui) ui.enabled = false;
        var fx = reader.GetComponent<MirrorEffects>(); if (!fx) fx = reader.gameObject.AddComponent<MirrorEffects>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        env.Init();
        double ox = 3060.8, oz = -1583.1, oy = DFMirrorTools.TerrainY(ox, oz);
        int fails = 0;
        var psi = new ProcessStartInfo(ServeExe, string.Format(System.Globalization.CultureInfo.InvariantCulture, "--serve 60 --effects --time 1.3 --origin {0:F3} {1:F3} {2:F3}", ox, oy, oz))
        { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, WindowStyle = ProcessWindowStyle.Hidden };
        GameObject wall = null; RenderTexture target = null; Camera usedCamera = null;
        using (var serve = Process.Start(psi))
        {
            try
            {
                var sw = Stopwatch.StartNew(); bool got = false;
                while (sw.Elapsed.TotalSeconds < 15)
                {
                    if (reader.Poll(true) && reader.EffectsBytes > 0) { got = true; break; }
                    System.Threading.Thread.Sleep(100);
                }
                if (!got) { Debug.LogError($"[DFMirror] FX TEST: no effects frame (serve exited={serve.HasExited})"); return 1; }
                var camera = cam.GetComponent<Camera>();
                target = new RenderTexture(W, H, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 };
                camera.targetTexture = target;   // kept for the whole test, so WorldToScreenPoint uses the capture size / aspect
                usedCamera = camera;
                cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader); env.SimulateWeather(1);
                fx.Apply(reader, camera);
                Debug.Log($"[DFMirror] FX TEST frame {reader.Current.frameIndex} minor {reader.Current.minorVersion}: {reader.EffectsBytes} bytes, batches {fx.LastBatches} particles {fx.LastParticles} tracers {fx.LastTracers} lights {fx.LastLights} decals {fx.LastDecals} flags 0x{fx.LastFlags:X}");
                if (fx.LastBatches != 3 || fx.LastParticles < 40 || fx.LastTracers != 1 || fx.LastLights != 2 || fx.LastDecals != 1) { Debug.LogError("[DFMirror] FX TEST: unexpected effect counts"); fails++; }
                foreach (var t in new[] { "sfx_ball_32x32_01.dds", "sfx_baseglow_01.dds", "particle_explosion_01_f16.dds" })
                    if (!MirrorEffects.Library.Has(t)) { Debug.LogError("[DFMirror] FX TEST: texture not converted/imported: " + t); fails++; }

                var o = MirrorOrigin.ToUnity(ox, oy, oz);
                var fire = o + new Vector3(0.5f, 0.9f, 3.5f); var glow = o + new Vector3(3.0f, 1.5f, 3.5f); var boom = o + new Vector3(-2.0f, 1.2f, 3.5f);
                var tracer = o + new Vector3(0.5f, 1.4f, 5.0f); var blood = o + new Vector3(1.5f, 0f, 5.5f);
                blood.y = (float)DFMirrorTools.TerrainY(ox + 1.5, oz + 5.5) - (float)MirrorOrigin.Y;

                fx.SetVisible(false); var baseImg = Shot(camera, "mirror_fx_base.png");
                fx.SetVisible(true); var onImg = Shot(camera, "mirror_fx_on.png");
                fails += Changed("fire particles visible", baseImg, onImg, camera, fire, 40, 150);
                fails += Changed("explosion sprite visible", baseImg, onImg, camera, boom, 40, 60);
                fails += Changed("tracer ribbon visible", baseImg, onImg, camera, tracer, 50, 40);
                fails += Additive("additive glow brightens + adds blue", baseImg, onImg, camera, glow, 30);
                fails += Reddened("blood splat reddens the ground", baseImg, onImg, camera, blood, 12);

                // An opaque wall half-way between the camera and the fire: the fire must vanish (depth), the glow beside it must not.
                // Point lights off for these two shots: they would light the wall itself, which is not what is measured here.
                fx.drawLights = false; fx.Apply(reader, camera);
                var shader = Shader.Find("Universal Render Pipeline/Lit");
                wall = GameObject.CreatePrimitive(PrimitiveType.Cube); wall.name = "FX test wall";
                var wm = new Material(shader); wm.color = new Color(0.35f, 0.3f, 0.28f); wall.GetComponent<MeshRenderer>().sharedMaterial = wm;
                var eye = camera.transform.position; var mid = Vector3.Lerp(eye, fire, 0.5f);
                wall.transform.position = mid; wall.transform.rotation = Quaternion.LookRotation(fire - eye); wall.transform.localScale = new Vector3(1.3f, 1.5f, 0.1f);
                var wallOn = Shot(camera, "mirror_fx_wall_on.png");
                fx.SetVisible(false); var wallOff = Shot(camera, "mirror_fx_wall_off.png"); fx.SetVisible(true);
                fails += Unchanged("fire hidden behind the wall (depth test)", wallOff, wallOn, camera, fire, 30);
                fails += Changed("glow beside the wall still drawn", wallOff, wallOn, camera, glow, 30, 60);

                fx.drawLights = true; fx.Apply(reader, camera);
                // Close-up from the side at the fire height (soft particles where quads cross the ground; visual check only).
                UnityEngine.Object.DestroyImmediate(wall); wall = null;
                camera.transform.position = fire + new Vector3(4.2f, 0.4f, -3.2f); camera.transform.LookAt(fire + new Vector3(0.6f, 0, 0));
                UnityEngine.Object.DestroyImmediate(Shot(camera, "mirror_fx_close.png"));
                UnityEngine.Object.DestroyImmediate(baseImg); UnityEngine.Object.DestroyImmediate(onImg); UnityEngine.Object.DestroyImmediate(wallOn); UnityEngine.Object.DestroyImmediate(wallOff);
            }
            finally
            {
                if (wall) UnityEngine.Object.DestroyImmediate(wall);
                if (usedCamera) usedCamera.targetTexture = null;
                if (target) UnityEngine.Object.DestroyImmediate(target);
                try { if (!serve.HasExited) serve.Kill(); } catch (Exception) { }
            }
        }
        actors.Clear();
        Debug.Log($"[DFMirror] FX TEST done, {fails} failures");
        return fails;
    }

    static Texture2D Shot(Camera camera, string name)
    {
        var rt = camera.targetTexture;
        for (int k = 0; k < 3; k++) camera.Render();
        RenderTexture.active = rt; var t = new Texture2D(W, H, TextureFormat.RGB24, false); t.ReadPixels(new Rect(0, 0, W, H), 0, 0); t.Apply(); RenderTexture.active = null;
        File.WriteAllBytes(Path.Combine(ShotDir, name), t.EncodeToPNG());
        return t;
    }

    // Pixels within a square of half-size r around the projected point (ReadPixels rows are bottom-up = screen y).
    static bool Box(Camera c, Vector3 world, int r, out int x0, out int y0, out int x1, out int y1)
    {
        var s = c.WorldToScreenPoint(world); x0 = y0 = x1 = y1 = 0;
        if (s.z <= 0) return false;
        int cx = Mathf.RoundToInt(s.x), cy = Mathf.RoundToInt(s.y);
        x0 = Mathf.Max(0, cx - r); y0 = Mathf.Max(0, cy - r); x1 = Mathf.Min(W - 1, cx + r); y1 = Mathf.Min(H - 1, cy + r);
        return x1 > x0 && y1 > y0;
    }
    static int Diff(Color32 a, Color32 b) => Math.Abs(a.r - b.r) + Math.Abs(a.g - b.g) + Math.Abs(a.b - b.b);

    static int Changed(string what, Texture2D a, Texture2D b, Camera c, Vector3 at, int r, int minPixels)
    {
        if (!Box(c, at, r, out int x0, out int y0, out int x1, out int y1)) { Debug.LogError($"[DFMirror] FX TEST {what}: point off screen"); return 1; }
        int n = 0; for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) if (Diff(a.GetPixel(x, y), b.GetPixel(x, y)) > 24) n++;
        bool ok = n >= minPixels;
        Debug.Log($"[DFMirror] FX TEST {what}: {n} changed pixels around ({(x0 + x1) / 2},{(y0 + y1) / 2}) (need >= {minPixels}) -> {(ok ? "OK" : "FAIL")}");
        return ok ? 0 : 1;
    }
    static int Unchanged(string what, Texture2D a, Texture2D b, Camera c, Vector3 at, int r)
    {
        if (!Box(c, at, r, out int x0, out int y0, out int x1, out int y1)) { Debug.LogError($"[DFMirror] FX TEST {what}: point off screen"); return 1; }
        int n = 0, total = 0; for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) { total++; if (Diff(a.GetPixel(x, y), b.GetPixel(x, y)) > 24) n++; }
        bool ok = n <= total / 100;
        Debug.Log($"[DFMirror] FX TEST {what}: {n}/{total} changed pixels (allow <= 1 %) -> {(ok ? "OK" : "FAIL")}");
        return ok ? 0 : 1;
    }
    static int Additive(string what, Texture2D a, Texture2D b, Camera c, Vector3 at, int r)
    {
        if (!Box(c, at, r, out int x0, out int y0, out int x1, out int y1)) { Debug.LogError($"[DFMirror] FX TEST {what}: point off screen"); return 1; }
        int darker = 0, brighter = 0; long blue = 0, red = 0;
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++)
        {
            Color32 p = a.GetPixel(x, y), q = b.GetPixel(x, y);
            if (q.r < p.r - 3 || q.g < p.g - 3 || q.b < p.b - 3) darker++;
            if (Diff(p, q) > 24) brighter++;
            blue += q.b - p.b; red += q.r - p.r;
        }
        bool ok = darker * 50 <= (x1 - x0 + 1) * (y1 - y0 + 1) && brighter > 100 && blue > red;   // overlapping alpha particles may darken a few pixels
        Debug.Log($"[DFMirror] FX TEST {what}: brighter {brighter}, darker {darker}, added blue {blue} vs red {red} -> {(ok ? "OK" : "FAIL")}");
        return ok ? 0 : 1;
    }
    static int Reddened(string what, Texture2D a, Texture2D b, Camera c, Vector3 at, int r)
    {
        if (!Box(c, at, r, out int x0, out int y0, out int x1, out int y1)) { Debug.LogError($"[DFMirror] FX TEST {what}: point off screen"); return 1; }
        double before = 0, after = 0; int n = 0;
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) { Color32 p = a.GetPixel(x, y), q = b.GetPixel(x, y); before += p.r - (p.g + p.b) * .5; after += q.r - (q.g + q.b) * .5; n++; }
        before /= n; after /= n; bool ok = after > before + 10;
        Debug.Log($"[DFMirror] FX TEST {what}: red excess {before:F1} -> {after:F1} -> {(ok ? "OK" : "FAIL")}");
        return ok ? 0 : 1;
    }
}
