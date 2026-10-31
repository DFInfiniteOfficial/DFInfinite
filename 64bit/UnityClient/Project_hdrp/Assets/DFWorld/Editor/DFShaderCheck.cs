// Prints compiler messages (errors counted: "[DFShader] errors N") and properties for the DFWorld shaders (batch: -executeMethod DFShaderCheck.Run).
using UnityEditor;
using UnityEngine;

public static class DFShaderCheck
{
    public static void Run()
    {
        int errors = 0;
        foreach (var name in new[] { "DFWorld/Triplanar", "DFWorld/CavernGround", "DFWorld/RockDetail", "DFWorld/TerrainCliff", "Hidden/DFWorld/TerrainCliff (Add Pass)", "DFWorld/CliffPatch", "DFWorld/HDRP/TerrainCliff" })   // HDRP pilot: + HDRP terrain twin
        {
            AssetDatabase.ImportAsset("Assets/DFWorld/Shaders/DFTerrainCliffAdd.shader", ImportAssetOptions.ForceUpdate);
            AssetDatabase.ImportAsset("Assets/DFWorld/Shaders/DFTerrainCliff.shader", ImportAssetOptions.ForceUpdate);
            var s = Shader.Find(name);
            if (s == null) { Debug.Log("[DFShader] missing " + name); continue; }
            foreach (var m in ShaderUtil.GetShaderMessages(s)) { if (m.severity == UnityEditor.Rendering.ShaderCompilerMessageSeverity.Error) errors++; Debug.Log($"[DFShader] {name}: {m.severity} line {m.line}: {m.message} {m.messageDetails}"); }
            Debug.Log($"[DFShader] {name} supported={s.isSupported} props={s.GetPropertyCount()} path={AssetDatabase.GetAssetPath(s)} hasCliff={new Material(s).HasProperty("_CliffMap")}");
        }
        Debug.Log($"[DFShader] errors {errors}");
        var mat = AssetDatabase.LoadAssetAtPath<Material>("Assets/DFWorld/N23/Terrain/N23_cavern_ground.mat");
        if (mat != null) Debug.Log($"[DFShader] N23 mat shader={mat.shader.name} G0={mat.GetTexture("_G0")}");
    }
}
