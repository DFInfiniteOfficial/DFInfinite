// Editor / batch tools for the DF64 Unity scene mirror.
//   Setup : creates Assets/DFMirror/Scenes/DFMirror_S18.unity (copy of the Area_S18 scene + mirror rig) and Resources/DFMirrorAssets.
//   Test  : runs the reader against the in-process fake writer for N frames and renders PNGs to 64bit\UnityClient\Screenshots.
//   Build : Windows x64 player -> 64bit\UnityClient\Builds\Build\DFMirror.exe
// Batch:  Unity.exe -batchmode -quit -projectPath 64bit\UnityClient\Project -executeMethod DFMirrorTools.Test -logFile ...
using System;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorTools
{
    const string Root = "Assets/DFMirror";
    const string SourceScene = "Assets/DFWorld/Scenes/Area_S18_R18_T18_S17_S19.unity";
    public const string MirrorScene = Root + "/Scenes/DFMirror_S18.unity";
    const string AssetsPath = Root + "/Resources/DFMirrorAssets.asset";
    const string RainPrefab = "Assets/_World Assets/Procedural Worlds/Gaia/Gaia Pro/Weather/VFX/Prefabs/PW_VFX_Rain.prefab";
    const string SnowPrefab = "Assets/_World Assets/Procedural Worlds/Gaia/Gaia Pro/Weather/VFX/Prefabs/PW_VFX_Snow.prefab";
    static string ShotDir => DFPaths.Screenshots;
    /// <summary>Private mapping for the edit-mode tests: never Local\DF64UnityMirror_v1 (a running client owns it).</summary>
    public static readonly string TestMapping = @"Local\DF64UnityMirror_v1_test_" + System.Diagnostics.Process.GetCurrentProcess().Id;
    static string DefaultBuildExe => DFPaths.Combine(DFPaths.Builds, "Build", "DFMirror.exe");
    /// <summary>Player output: -dfMirrorBuildExe &lt;path&gt; on the editor command line (e.g. Build2 while Build is in use), else Build\DFMirror.exe.</summary>
    static string BuildExe
    {
        get
        {
            var args = Environment.GetCommandLineArgs();
            for (int i = 0; i + 1 < args.Length; i++) if (args[i] == "-dfMirrorBuildExe") return args[i + 1];
            return DefaultBuildExe;
        }
    }

    [MenuItem("Darkfall/Mirror/Setup mirror scene")]
    public static void Setup()
    {
        foreach (var d in new[] { "Resources", "Materials", "Scenes" })
            if (!AssetDatabase.IsValidFolder($"{Root}/{d}")) AssetDatabase.CreateFolder(Root, d);

        var matPath = Root + "/Materials/ActorPlaceholder.mat";
        var mat = AssetDatabase.LoadAssetAtPath<Material>(matPath);
        if (!mat)
        {
            mat = new Material(Shader.Find(MirrorHd.Lit));
            mat.SetFloat("_Smoothness", 0.3f);
            AssetDatabase.CreateAsset(mat, matPath);
        }
        EnsureFogDomeMaterial();
        var assets = AssetDatabase.LoadAssetAtPath<MirrorAssets>(AssetsPath);
        if (!assets) { assets = ScriptableObject.CreateInstance<MirrorAssets>(); AssetDatabase.CreateAsset(assets, AssetsPath); }
        assets.rainPrefab = AssetDatabase.LoadAssetAtPath<GameObject>(RainPrefab);
        assets.snowPrefab = AssetDatabase.LoadAssetAtPath<GameObject>(SnowPrefab);
        assets.placeholderMaterial = mat;
        EditorUtility.SetDirty(assets);
        Debug.Log($"[DFMirror] assets: rain {(assets.rainPrefab ? "ok" : "MISSING")}, snow {(assets.snowPrefab ? "ok" : "MISSING")}");

        if (!File.Exists(MirrorScene)) { if (!AssetDatabase.CopyAsset(SourceScene, MirrorScene)) throw new Exception("copy scene failed"); }
        var scene = EditorSceneManager.OpenScene(MirrorScene);
        var rig = MirrorBootstrap.Ensure(assets);
        var env = rig.GetComponent<MirrorEnvironment>(); env.rainPrefab = assets.rainPrefab; env.snowPrefab = assets.snowPrefab;
        rig.GetComponent<MirrorActors>().placeholderMaterial = mat;
        EditorSceneManager.MarkSceneDirty(scene);
        EditorSceneManager.SaveScene(scene);
        AssetDatabase.SaveAssets();
        Debug.Log("[DFMirror] setup done: " + MirrorScene);
    }

    /// <summary>Resources/DFMirrorFogDome.mat (FogDome shader) for MirrorEnvironment's horizon fog; referenced from Resources so
    /// the shader is included in the player.</summary>
    public static void EnsureFogDomeMaterial()
    {
        const string path = Root + "/Resources/DFMirrorFogDome.mat";
        if (AssetDatabase.LoadAssetAtPath<Material>(path)) return;
        var sh = Shader.Find("DFMirror/FogDome");
        if (!sh) { Debug.LogError("[DFMirror] FogDome shader missing"); return; }
        AssetDatabase.CreateAsset(new Material(sh), path);
        AssetDatabase.SaveAssets();
    }

    internal static void AsyncShaders(bool on) { EditorSettings.asyncShaderCompilation = on; ShaderUtil.allowAsyncCompilation = on; }

    internal static double TerrainY(double x, double z)
    {
        foreach (var t in Terrain.activeTerrains)
        {
            var p = t.transform.position; var s = t.terrainData.size;
            if (x >= p.x && x <= p.x + s.x && z >= p.z && z <= p.z + s.z) return t.SampleHeight(new Vector3((float)x, 0, (float)z)) + p.y;
        }
        return 226;
    }

    [MenuItem("Darkfall/Mirror/Test with fake writer (screenshots)")]
    public static void Test()
    {
        if (!File.Exists(MirrorScene) || !File.Exists(AssetsPath)) Setup();
        EnsureFogDomeMaterial();
        EditorSceneManager.OpenScene(MirrorScene);
        AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        // Edit mode: OnEnable / Awake did not run, so initialise what play mode would
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        reader.mappingName = DFMirrorTools.TestMapping; // private: the live client owns Local\DF64UnityMirror_v1
        env.Init();
        int fails = 0;
        using (var w = new MirrorFakeWriter(DFMirrorTools.TestMapping))
        {
            w.GroundY = TerrainY;
            w.centerY = TerrainY(w.centerX, w.centerZ);
            // (orbit time s, hours, rain, snow, storm, radius, height, name)
            var frames = new (double t, float h, float rain, float snow, float storm, double rad, double ht, string name)[]
            {
                (0.0,  7.0f, 0, 0, 0, 160, 90, "00_t00_0700"),
                (7.5,  9.0f, 0, 0, 0, 160, 70, "01_t07_0900"),
                (15.0, 12.0f, 0, 0, 0, 160, 70, "02_t15_1200"),
                (22.5, 15.0f, 0, 0, 0, 160, 70, "03_t22_1500"),
                (30.0, 17.6f, 0, 0, 0, 160, 70, "04_t30_1736_dusk"),
                (37.5, 19.0f, 0, 0, 0, 160, 70, "05_t37_1900_twilight"),
                (45.0, 23.0f, 0, 0, 0, 160, 70, "06_t45_2300_night"),
                (52.5, 13.0f, 1, 0, 0.6f, 160, 70, "07_t52_1300_rain"),
                (52.5, 13.0f, 0, 1, 0, 160, 70, "08_t52_1300_snow"),
                (10.0, 11.0f, 0, 0, 0, 14, 8, "09_closeup_actors"),
                (10.0, 13.0f, 0, 1, 0, 14, 8, "10_closeup_snow"),
                (10.0, 14.0f, 1, 0, 1, 14, 8, "11_closeup_rain_storm"),
                (10.0, 18.2f, 0, 0, 0, 14, 8, "12_closeup_sunset"),
            };
            foreach (var f in frames)
            {
                w.radius = f.rad; w.height = f.ht;
                if (f.name.Contains("closeup")) { w.centerX = 3060.8; w.centerZ = -1583.1; } // open flat ground east of the settlement
                w.centerY = TerrainY(w.centerX, w.centerZ);
                w.WriteFrame(f.t, f.h, f.rain, f.snow, f.storm, -1, 6);
                if (!reader.Poll(true)) { Debug.LogError("[DFMirror] TEST no frame accepted for " + f.name); fails++; continue; }
                cam.Apply(reader.Current);
                env.Apply(reader.Current, cam.transform);
                actors.Apply(reader);
                env.SimulateWeather(4);
                w.CameraPose(f.t, out double ex, out double ey, out double ez, out float qx, out float qy, out float qz, out float qw);
                float posErr = Vector3.Distance(cam.transform.position, MirrorOrigin.ToUnity(ex, ey, ez));
                float rotErr = Quaternion.Angle(cam.transform.rotation, new Quaternion(qx, qy, qz, qw));
                var file = Path.Combine(ShotDir, $"mirror_{f.name}.png");
                float lum = Render(cam.GetComponent<Camera>(), file, out float minLum, out float maxLum);
                bool ok = posErr < 0.01f && rotErr < 0.1f && maxLum - minLum > 0.05f;
                if (!ok) fails++;
                Debug.Log($"[DFMirror] TEST {f.name}: frame {reader.Current.frameIndex} cam {cam.transform.position} posErr {posErr:F4} rotErr {rotErr:F3} " +
                          $"sun {env.sun.transform.forward} I={env.sun.intensity:F2} daylight {env.LastDaylight:F2} fog {RenderSettings.fogMode} {RenderSettings.fogStartDistance:F0}-{RenderSettings.fogEndDistance:F0} " +
                          $"actors {actors.LiveCount} lum mean {lum:F3} min {minLum:F3} max {maxLum:F3} -> {(ok ? "OK" : "FAIL")}");
            }
            // seqlock: a torn (odd) sequence must be rejected
            Debug.Log($"[DFMirror] TEST frames accepted {reader.FramesAccepted}, torn {reader.FramesTorn}");
        }
        actors.Clear();
        Debug.Log($"[DFMirror] TEST done, {fails} failures");
    }

    internal static float Render(Camera cam, string file, out float minLum, out float maxLum)
    {
        int w = 1280, h = 720;
        var rt = new RenderTexture(w, h, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 };
        cam.targetTexture = rt;
        for (int k = 0; k < 3; k++) cam.Render();
        RenderTexture.active = rt;
        var tex = new Texture2D(w, h, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, w, h), 0, 0); tex.Apply();
        File.WriteAllBytes(file, tex.EncodeToPNG());
        var px = tex.GetPixels32();
        double sum = 0; minLum = 1; maxLum = 0;
        for (int i = 0; i < px.Length; i += 37)
        {
            float l = (0.2126f * px[i].r + 0.7152f * px[i].g + 0.0722f * px[i].b) / 255f;
            sum += l; if (l < minLum) minLum = l; if (l > maxLum) maxLum = l;
        }
        cam.targetTexture = null; RenderTexture.active = null; UnityEngine.Object.DestroyImmediate(rt); UnityEngine.Object.DestroyImmediate(tex);
        return (float)(sum / Math.Ceiling(px.Length / 37.0));
    }

    [MenuItem("Darkfall/Mirror/Build player")]
    public static void Build()
    {
        if (!File.Exists(MirrorScene) || !File.Exists(AssetsPath)) Setup();
        BuildScenes(new[] { MirrorScene }, BuildExe, BuildOptions.None);
    }

    /// <summary>The player settings every mirror player uses + BuildPipeline.BuildPlayer (also used by DFMirrorWorld.Build).</summary>
    public static UnityEditor.Build.Reporting.BuildReport BuildScenes(string[] scenes, string exe, BuildOptions buildOptions)
    {
        PlayerSettings.productName = "DFMirror";
        PlayerSettings.companyName = "Darkfall Infinite";
        PlayerSettings.runInBackground = true;
        PlayerSettings.visibleInBackground = true;
        PlayerSettings.fullScreenMode = FullScreenMode.Windowed;
        PlayerSettings.defaultScreenWidth = 1280; PlayerSettings.defaultScreenHeight = 720;
        PlayerSettings.resizableWindow = true;
        PlayerSettings.forceSingleInstance = false;
        PlayerSettings.usePlayerLog = true;
        PlayerSettings.enableFrameTimingStats = true;   // MirrorStats: CPU / GPU frame times for the performance readout
        // v1.2 UI overlay: the shared UI texture is opened on Unity's D3D11 device (DFMirrorUI plugin), so the player runs D3D11.
        PlayerSettings.SetUseDefaultGraphicsAPIs(BuildTarget.StandaloneWindows64, false);
        PlayerSettings.SetGraphicsAPIs(BuildTarget.StandaloneWindows64, new[] { UnityEngine.Rendering.GraphicsDeviceType.Direct3D11 });
        DFMirrorUiTest.EnsurePlugin(); DFMirrorUiTest.EnsureMaterial();
        try { PlayerSettings.SplashScreen.show = false; PlayerSettings.SplashScreen.showUnityLogo = false; } catch (Exception e) { Debug.LogWarning("[DFMirror] splash: " + e.Message); }
        Directory.CreateDirectory(Path.GetDirectoryName(exe));
        var opts = new BuildPlayerOptions
        {
            scenes = scenes,
            locationPathName = exe,
            target = BuildTarget.StandaloneWindows64,
            targetGroup = BuildTargetGroup.Standalone,
            options = buildOptions,
        };
        var report = BuildPipeline.BuildPlayer(opts);
        var s = report.summary;
        Debug.Log($"[DFMirror] BUILD {s.result}: {s.outputPath} {s.totalSize / (1024 * 1024)} MB, {s.totalErrors} errors, {s.totalTime}");
        if (s.result != UnityEditor.Build.Reporting.BuildResult.Succeeded && Application.isBatchMode) EditorApplication.Exit(1);
        return report;
    }

    /// <summary>Batch: setup + test + build in one editor session.</summary>
    public static void All() { Setup(); Test(); Build(); }
}
