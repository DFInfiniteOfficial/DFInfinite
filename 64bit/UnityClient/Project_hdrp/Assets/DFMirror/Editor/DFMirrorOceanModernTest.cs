// MODERN OCEAN swimmer test (Project_hdrp, 2026-11-01): editor batch entry for MirrorOceanModernTestDriver in the mirror world.
//   Unity.exe -batchmode -projectPath ...\Project_hdrp -executeMethod DFMirrorOceanModernTest.Run -dfOceanModernTest <dir>
//             -dfMirrorName Local\<private> -logFile ...      (no -quit: the driver exits the editor; exit 0 = pass)
// Also makes sure the two ocean materials exist in Resources (players include their shaders).
using System;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorOceanModernTest
{
    const string WakeFoamPath = "Assets/DFMirror/Resources/DFOceanWakeFoam.mat";
    const string GerstnerInputPath = "Assets/DFMirror/Resources/DFOceanGerstnerInput.mat";

    /// <summary>Resources/DFOceanGerstnerInput.mat (the shared-formula Crest input) and DFOceanWakeFoam.mat (wake foam).</summary>
    public static void EnsureAssets()
    {
        if (!AssetDatabase.LoadAssetAtPath<Material>(GerstnerInputPath))
        {
            var gs = Shader.Find("DF/Ocean Gerstner Input");
            if (!gs) Debug.LogError("[DFMirror] OCEAN: DF/Ocean Gerstner Input shader not found");
            else { AssetDatabase.CreateAsset(new Material(gs) { name = "DFOceanGerstnerInput" }, GerstnerInputPath); AssetDatabase.SaveAssets(); }
        }
        if (!AssetDatabase.LoadAssetAtPath<Material>(WakeFoamPath))
        {
            var sh = Shader.Find("Crest/Inputs/Foam/Add From Texture");
            if (!sh) { Debug.LogError("[DFMirror] OCEAN: Crest foam input shader not found"); return; }
            var m = new Material(sh) { name = "DFOceanWakeFoam" }; m.SetFloat("_Crest_Strength", 1);
            AssetDatabase.CreateAsset(m, WakeFoamPath); AssetDatabase.SaveAssets();
        }
    }

    public static void Run()
    {
        var a = Environment.GetCommandLineArgs();
        string Arg(string n) { for (int i = 0; i + 1 < a.Length; i++) if (a[i] == n) return a[i + 1]; return null; }
        if (Arg("-dfOceanModernTest") == null || Arg("-dfMirrorName") == null || Arg("-dfMirrorName") == DFMirror.MirrorProtocol.MappingName)
        { Debug.LogError("[DFMirror] DFMirrorOceanModernTest.Run needs -dfOceanModernTest <dir> and a private -dfMirrorName"); EditorApplication.Exit(2); return; }
        EnsureAssets();
        var mat = AssetDatabase.LoadAssetAtPath<Material>(GerstnerInputPath);
        Debug.Log($"[DFMirror] OCEANMODERN input material {(mat ? mat.shader.name + (mat.shader.isSupported ? "" : " UNSUPPORTED") : "MISSING")}");
        EditorSceneManager.OpenScene(DFMirrorWorld.MirrorWorldScene, OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        Debug.Log("[DFMirror] OCEANMODERN entering play mode");
        EditorApplication.EnterPlaymode();
    }
}
