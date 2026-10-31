// 2026-10-27 race body retextures (MirrorRetexture, Resources/DFMirrorRetex/<model>/): import settings + headless old-vs-new
// captures on a PRIVATE mapping. Each shot is rendered twice (classic, retextured) into <dir>\<model>_<shot>_old/new.png:
//   front / back / face at noon, face + front at dusk, banded + plate outfits (armour fit), banded walking pose.
// Batch: Unity.exe -batchmode -quit -projectPath ...\Project -executeMethod DFMirrorRetexTest.Run
//        [-dfRetexShots <dir>] [-dfRetexModels alfar_m,mahirim_m]   (default: every model folder under DFMirrorRetex)
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public class DFMirrorRetexImport : AssetPostprocessor
{
    void OnPreprocessTexture()
    {
        if (!assetPath.Contains("/Resources/" + MirrorRetexture.Root + "/")) return;
        var ti = (TextureImporter)assetImporter;
        string n = Path.GetFileNameWithoutExtension(assetPath);
        ti.mipmapEnabled = true; ti.wrapMode = TextureWrapMode.Clamp; ti.maxTextureSize = 2048; ti.anisoLevel = 4;
        ti.textureCompression = TextureImporterCompression.CompressedHQ;
        if (n.EndsWith("_n")) { ti.textureType = TextureImporterType.NormalMap; ti.sRGBTexture = false; }
        else if (n.EndsWith("_mask")) { ti.maxTextureSize = 1024; ti.textureType = TextureImporterType.Default; ti.sRGBTexture = false; ti.alphaSource = TextureImporterAlphaSource.FromInput; }
        else { ti.textureType = TextureImporterType.Default; ti.sRGBTexture = true; ti.alphaSource = TextureImporterAlphaSource.FromInput; ti.alphaIsTransparency = false; }
    }
}

public static class DFMirrorRetexTest
{
    static string DefaultDir => DFPaths.Combine(DFPaths.Screenshots, "retexture");

    static string Arg(string name)
    {
        var a = Environment.GetCommandLineArgs();
        for (int i = 0; i + 1 < a.Length; i++) if (a[i] == name) return a[i + 1];
        return null;
    }

    /// <summary>Batch: captures (-dfRetexModels) then the world player build (DFMirrorWorld.Build, -dfMirrorBuildExe).</summary>
    public static void RunAndBuild() { Run(); DFMirrorWorld.Build(); }

    [MenuItem("Darkfall/Mirror/Retexture old vs new captures")]
    public static void Run()
    {
        string dir = Arg("-dfRetexShots") ?? DefaultDir;
        Directory.CreateDirectory(dir);
        string root = "Assets/DFMirror/Characters";
        var models = (Arg("-dfRetexModels")?.Split(',') ?? Directory.GetDirectories(Path.Combine(Application.dataPath, "DFMirror/Characters"), MirrorRetexture.Root, SearchOption.AllDirectories)
            .SelectMany(d => Directory.GetDirectories(d)).Select(Path.GetFileName).ToArray()).Distinct().ToArray();
        AssetDatabase.Refresh();
        // re-import with DFMirrorRetexImport's settings (files first imported by another session got the defaults)
        foreach (var g in AssetDatabase.FindAssets("t:Texture2D", new[] { "Assets/DFMirror/Characters/_Retex" }))
        {
            var ti = AssetImporter.GetAtPath(AssetDatabase.GUIDToAssetPath(g)) as TextureImporter;
            string n = ti ? Path.GetFileNameWithoutExtension(ti.assetPath) : "";
            bool want = ti && (n.EndsWith("_n") ? ti.textureType == TextureImporterType.NormalMap : n.EndsWith("_mask") ? !ti.sRGBTexture && ti.maxTextureSize == 1024 : ti.maxTextureSize == 2048 && ti.wrapMode == TextureWrapMode.Clamp);
            if (ti && !want) AssetDatabase.ImportAsset(ti.assetPath, ImportAssetOptions.ForceUpdate);
        }
        Debug.Log($"[DFMirror] RETEX models: {string.Join(",", models)} (root {root})");

        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        reader.mappingName = DFMirrorTools.TestMapping;   // private mapping, never Local\DF64UnityMirror_v1
        env.Init();
        int fails = 0;
        using (var w = new MirrorFakeWriter(DFMirrorTools.TestMapping))
        {
            w.GroundY = DFMirrorTools.TerrainY;
            w.orbitSeconds = 1e9;
            double vx = 3060.8, vz = -1583.1;
            w.centerX = vx; w.centerZ = vz; w.centerY = DFMirrorTools.TerrainY(vx, vz);
            foreach (var model in models)
            {
                var prefab = MirrorCharacterLibrary.FindNow(model);
                if (!prefab) { Debug.LogError("[DFMirror] RETEX no prefab " + model); fails++; continue; }
                // standing height from the converter's bind-pose bounds (inches, Y up)
                float tall = 1.8f;
                var jf = DFPaths.Combine(DFPaths.ToolsOut, "characters", model + ".json");
                if (File.Exists(jf))
                {
                    var mm = System.Text.RegularExpressions.Regex.Match(File.ReadAllText(jf), @"""boundsMax""\s*:\s*\[\s*[-0-9.eE]+\s*,\s*([-0-9.eE]+)");
                    if (mm.Success) tall = float.Parse(mm.Groups[1].Value, System.Globalization.CultureInfo.InvariantCulture) * 0.0254f;
                }
                float headY = tall * 0.91f;
                // body-only parts (the client's own naked parts with the race default textures) vs outfits
                List<MirrorPartState> Outfit(string set) => DFCharacterImport.OutfitPartsFor(model, set, 90000);
                var shots = new (string name, float yaw, string set, bool anim, double t, double r, double h, double look, float hours, float fov)[]
                {
                    ("front_noon", 0, null, false, 0, tall * 1.55, tall * 0.62, tall * 0.52, 12f, 60),
                    ("back_noon", 180, null, false, 0, tall * 1.55, tall * 0.62, tall * 0.52, 12f, 60),
                    ("face_noon", 0, null, false, 0, 0.7, headY, headY, 12f, 35),
                    ("face34_noon", 35, null, false, 0, 0.7, headY, headY, 12f, 35),
                    ("face_dusk", 0, null, false, 0, 0.7, headY, headY, 18.6f, 35),
                    ("mid_noon", 0, null, false, 0, tall * 0.62, tall * 0.74, tall * 0.72, 12f, 45),
                    ("front_dusk", 25, null, false, 0, tall * 1.55, tall * 0.62, tall * 0.52, 18.6f, 60),
                    ("banded_noon", 20, "banded", false, 0, tall * 1.55, tall * 0.62, tall * 0.52, 12f, 60),
                    ("plate_noon", 20, "plate", false, 0, tall * 1.55, tall * 0.62, tall * 0.52, 12f, 60),
                    ("banded_walk", 60, "banded", true, 0.35, tall * 1.55, tall * 0.62, tall * 0.52, 15f, 60),
                };
                foreach (var s in shots)
                    foreach (bool retex in new[] { false, true })
                    {
                        MirrorRetexture.Enabled = retex;
                        actors.Clear(); MirrorCharacterLibrary.Reload(); MirrorPartLibrary.Reload();
                        var p = MirrorCharacterLibrary.FindNow(model);
                        var fc = DFCharacterImport.Fake(p, vx, vz, s.yaw, s.anim, 2);
                        fc.model = model;
                        if (s.set != null) fc.parts.AddRange(Outfit(s.set));
                        w.characters.Clear(); w.characters.Add(fc);
                        w.radius = s.r; w.height = s.h; w.lookHeight = s.look; w.fov = s.fov;
                        bool ok = true;
                        for (int f = 0; f < 3 && ok; f++)
                        {
                            w.WriteFrame(s.t + f * 0.001, s.hours, 0, 0, 0, 0.2f, 0);
                            if (!reader.Poll(true)) { Debug.LogError("[DFMirror] RETEX no frame " + s.name); fails++; ok = false; break; }
                            cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader);
                        }
                        if (!ok) continue;
                        string file = Path.Combine(dir, $"{model}_{s.name}_{(retex ? "new" : "old")}.png");
                        DFMirrorTools.Render(cam.GetComponent<Camera>(), file, out _, out _);
                        var rootGo = GameObject.Find("Mirror Actors");
                        int rt = 0, total = 0, grey = 0;
                        foreach (var r in rootGo.GetComponentsInChildren<Renderer>())
                        {
                            if (!r.enabled) continue;
                            foreach (var m in r.sharedMaterials)
                            {
                                if (!m) continue; total++;
                                if (m.name.EndsWith("(retex)")) rt++;
                                if (m.name == "DFMirror fallback grey") grey++;
                            }
                        }
                        bool good = grey == 0 && (retex ? rt > 0 : rt == 0);
                        if (!good) fails++;
                        Debug.Log($"[DFMirror] RETEX {model} {s.name} {(retex ? "new" : "old")}: materials {total}, retextured {rt}, grey {grey}{(good ? "" : " FAIL")}");
                    }
            }
        }
        MirrorRetexture.Enabled = true;
        actors.Clear();
        Debug.Log($"[DFMirror] RETEX done, {fails} failures");
    }
}
