// Whole-world mirror player: Assets/DFMirror/Scenes/DFMirror_World.unity = DFWorld's World.unity (streamer + sun + sky +
// post) + the mirror rig + MirrorWorldStreamer, and every tile scene in the build.
//   Setup : (re)creates DFMirror_World.unity from Assets/DFWorld/Scenes/World.unity and sets the editor build list
//   Test  : enters play mode (batch) with MirrorWorldTestDriver on a PRIVATE mapping; needs on the editor command line
//           -dfMirrorWorldTest <outDir> -dfMirrorName Local\DF64UnityMirror_v1_worldtest   (no -quit: the driver exits)
//   Build : Windows x64 player, default 64bit\UnityClient\Builds\Build3\DFMirror.exe (-dfMirrorBuildExe overrides),
//           all tiles (or -dfMirrorWorldTiles A,B,C to restrict the region), LZ4 compressed.
//   AUDIT3 W4-A: + every dungeon scene of Assets/DFMirror/Resources/DFMirrorDungeons.txt (DFMirrorDungeons.Build), unless
//           -dfMirrorNoDungeons; -dfMirrorWorldTiles also restricts the dungeons (a dungeon's name starts with its tile, e.g. N23_DUNGEON1).
using System;
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorWorld
{
    const string WorldScene = "Assets/DFWorld/Scenes/World.unity";
    public const string MirrorWorldScene = "Assets/DFMirror/Scenes/DFMirror_World.unity";
    const string AssetsPath = "Assets/DFMirror/Resources/DFMirrorAssets.asset";
    static string DefaultExe => DFPaths.Combine(DFPaths.Builds, "Build3", "DFMirror.exe");

    static string Arg(string name)
    {
        var a = Environment.GetCommandLineArgs();
        for (int i = 0; i + 1 < a.Length; i++) if (a[i] == name) return a[i + 1];
        return null;
    }

    static string[] TileScenes(DFWorldStreamer s)
    {
        var only = Arg("-dfMirrorWorldTiles");
        var set = only == null ? null : new System.Collections.Generic.HashSet<string>(only.Split(',').Select(x => x.Trim()), StringComparer.OrdinalIgnoreCase);
        var tiles = s.tiles.Where(t => set == null || set.Contains(t.scene)).Select(t => $"Assets/DFWorld/Scenes/{t.scene}.unity").Where(File.Exists);
        // 2026-10-31 HDRP creator: the creator scene (DFMirrorDungeons.BuildCreator) goes into every build that has it
        if (!Environment.GetCommandLineArgs().Contains("-dfMirrorNoCreator")) tiles = tiles.Concat(DFMirrorDungeons.CreatorScenePaths());
        if (Environment.GetCommandLineArgs().Contains("-dfMirrorNoDungeons")) return tiles.ToArray();
        var dungeons = DFMirrorDungeons.ScenePaths().Where(p => set == null || set.Contains(Path.GetFileNameWithoutExtension(p).Split('_')[0]));
        return tiles.Concat(dungeons).ToArray();
    }

    [MenuItem("Darkfall/Mirror/World: setup scene")]
    public static void Setup()
    {
        if (!File.Exists(AssetsPath)) DFMirrorTools.Setup();
        DFMirrorTools.EnsureFogDomeMaterial();
        var assets = AssetDatabase.LoadAssetAtPath<MirrorAssets>(AssetsPath);
        if (File.Exists(MirrorWorldScene)) AssetDatabase.DeleteAsset(MirrorWorldScene);
        if (!AssetDatabase.CopyAsset(WorldScene, MirrorWorldScene)) throw new Exception("copy World.unity failed");
        var scene = EditorSceneManager.OpenScene(MirrorWorldScene, OpenSceneMode.Single);
        var rig = MirrorBootstrap.Ensure(assets);
        var env = rig.GetComponent<MirrorEnvironment>(); env.rainPrefab = assets.rainPrefab; env.snowPrefab = assets.snowPrefab;
        rig.GetComponent<MirrorActors>().placeholderMaterial = assets.placeholderMaterial;
        var streamer = UnityEngine.Object.FindFirstObjectByType<DFWorldStreamer>();
        if (!streamer) throw new Exception("World.unity has no DFWorldStreamer");
        streamer.enabled = false;
        if (!streamer.GetComponent<MirrorWorldStreamer>()) streamer.gameObject.AddComponent<MirrorWorldStreamer>();
        var cam = Camera.main;
        if (cam) cam.farClipPlane = 4000;
        EditorSceneManager.MarkSceneDirty(scene);
        EditorSceneManager.SaveScene(scene);
        var tiles = TileScenes(streamer);
        EditorBuildSettings.scenes = new[] { new EditorBuildSettingsScene(MirrorWorldScene, true) }
            .Concat(tiles.Select(p => new EditorBuildSettingsScene(p, true))).ToArray();
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFMirror] world setup done: {MirrorWorldScene}, {streamer.tiles.Count} tiles in the streamer, {tiles.Length} tile scenes in the build list, shift {streamer.worldShift}");
    }

    /// <summary>Batch: setup, then play mode with the test driver (the driver calls EditorApplication.Exit).</summary>
    public static void Test()
    {
        if (Arg("-dfMirrorWorldTest") == null || Arg("-dfMirrorName") == null || Arg("-dfMirrorName") == DFMirror.MirrorProtocol.MappingName)
        { Debug.LogError("[DFMirror] World.Test needs -dfMirrorWorldTest <dir> and a private -dfMirrorName"); EditorApplication.Exit(2); return; }
        if (Arg("-dfMirrorSkipSetup") == null || !File.Exists(MirrorWorldScene)) Setup();
        else EditorSceneManager.OpenScene(MirrorWorldScene, OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        Debug.Log("[DFMirror] WORLDTEST entering play mode");
        EditorApplication.EnterPlaymode();
    }

    [MenuItem("Darkfall/Mirror/World: build player")]
    public static void Build()
    {
        if (Arg("-dfMirrorSkipSetup") == null || !File.Exists(MirrorWorldScene)) Setup();
        EditorSceneManager.OpenScene(MirrorWorldScene, OpenSceneMode.Single);
        var streamer = UnityEngine.Object.FindFirstObjectByType<DFWorldStreamer>();
        var scenes = new[] { MirrorWorldScene }.Concat(TileScenes(streamer)).ToArray();
        var exe = Arg("-dfMirrorBuildExe") ?? DefaultExe;
        Debug.Log($"[DFMirror] WORLD BUILD start: {scenes.Length} scenes -> {exe}");
        var t0 = DateTime.Now;
        // -dfStrictVariants: diagnostic build that logs every missing shader variant in the player (setting restored after)
        bool strict = Environment.GetCommandLineArgs().Contains("-dfStrictVariants"), wasStrict = PlayerSettings.strictShaderVariantMatching;
        if (strict) PlayerSettings.strictShaderVariantMatching = true;
        UnityEditor.Build.Reporting.BuildReport report;
        try { report = DFMirrorTools.BuildScenes(scenes, exe, BuildOptions.CompressWithLz4); }
        finally { if (strict) PlayerSettings.strictShaderVariantMatching = wasStrict; }
        Debug.Log($"[DFMirror] WORLD BUILD {report.summary.result} in {(DateTime.Now - t0).TotalMinutes:F1} min, {report.summary.totalSize / (1024 * 1024)} MB reported");
        WriteSceneDeclaration(exe, scenes);
    }

    /// <summary>2026-10-31 HDRP creator: DFMirrorScenes.txt next to the exe names the client pages this player draws itself
    /// (native_unity30+: they leave the client's default client-scene list, so the client stops drawing them and shows Unity).
    /// Written only when the build really holds the scene; no file = the client keeps drawing the creator (fallback).</summary>
    public const string SceneDeclarationFile = "DFMirrorScenes.txt";
    static void WriteSceneDeclaration(string exe, string[] scenes)
    {
        var dir = Path.GetDirectoryName(exe);
        if (string.IsNullOrEmpty(dir) || !File.Exists(exe)) return;
        var path = Path.Combine(dir, SceneDeclarationFile);
        bool creator = scenes.Any(p => string.Equals(Path.GetFileNameWithoutExtension(p), DFMirrorDungeons.CreatorPage, StringComparison.OrdinalIgnoreCase));
        if (!creator) { if (File.Exists(path)) File.Delete(path); Debug.Log("[DFMirror] no creator scene in this build: no " + SceneDeclarationFile + " (the client draws the creator)"); return; }
        File.WriteAllText(path, "# Client level pages this DFMirror player draws itself (DFMirrorWorld.Build " + DateTime.Now.ToString("yyyy-MM-dd HH:mm") + ")\r\n# one page-name pattern per line; the client (native_unity30+) leaves them out of its default client scenes\r\ncharcreator\r\n");
        Debug.Log("[DFMirror] " + SceneDeclarationFile + ": charcreator (the creator scene " + DFMirrorDungeons.CreatorPage + " is in the build)");
    }
}
