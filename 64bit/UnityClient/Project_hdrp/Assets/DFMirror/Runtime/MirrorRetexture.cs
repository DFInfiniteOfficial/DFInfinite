// 2026-10-27 race body retextures (Meshy.ai retexture on the ORIGINAL UVs, same meshes / skeleton / weights).
// A retextured body texture lives in Resources/DFMirrorRetex/<model>/<texture stem>.png (+ <stem>_n.png tangent-space normal,
// + <stem>_mask.png URP metallic/smoothness: R metallic, A smoothness), where <model> is the race body prefix of the mesh
// (alfar_m for alfar_m_head / alfar_m_torso / alfar_m_arms / alfar_m_legs), so a texture shared with another body (the
// unisex a1_alf_u_arm / a1_alf_u_foot / a1_alf_m_hand also used by alfar_f) is only replaced on that model.
// Upgrade() swaps a body material for a cached clone with the new maps (same style / cut-out / cull as the original); any
// texture without a retexture (armour sheets, the other 19 faces, clothing) keeps its original material.
// Fallback: -dfMirrorClassicAlfar (this model only) or -dfMirrorClassicSkins (all retextures) on the player command line,
// or MirrorRetexture.Enabled = false before the first actor is built.
using System.Collections.Generic;
using UnityEngine;

public static class MirrorRetexture
{
    public const string Root = "DFMirrorRetex";
    static bool? enabled;
    static readonly HashSet<string> classicModels = new HashSet<string>(System.StringComparer.OrdinalIgnoreCase);
    static readonly Dictionary<string, Material> cache = new Dictionary<string, Material>();
    static readonly HashSet<Material> upgraded = new HashSet<Material>();

    public static bool Enabled
    {
        get
        {
            if (enabled == null)
            {
                // 2026-10-31 owner: original race skins by default; -dfMirrorRetexSkins turns the retextures back on
                enabled = false;
                foreach (var a in System.Environment.GetCommandLineArgs())
                {
                    if (a == "-dfMirrorRetexSkins") enabled = true;
                    if (a == "-dfMirrorClassicSkins") enabled = false;
                    if (a == "-dfMirrorClassicAlfar") { classicModels.Add("alfar_m"); classicModels.Add("alfar_f"); }
                }
            }
            return enabled.Value;
        }
        set { enabled = value; cache.Clear(); upgraded.Clear(); }
    }

    public static void Clear() { cache.Clear(); upgraded.Clear(); }

    /// <summary>Race body prefix of a mesh stem (alfar_m_arms -> alfar_m), null for anything else.</summary>
    static string ModelOf(string meshStem)
    {
        if (string.IsNullOrEmpty(meshStem)) return null;
        int a = meshStem.IndexOf('_'); if (a <= 0) return null;
        int b = meshStem.IndexOf('_', a + 1); if (b <= a + 1) return null;
        return meshStem.Substring(0, b).ToLowerInvariant();
    }

    /// <summary>The retextured twin of a body material (or the material itself when there is no retexture / disabled).</summary>
    public static Material Upgrade(string meshStem, Material m)
    {
        if (!m || !Enabled || upgraded.Contains(m) || !m.HasProperty("_BaseMap")) return m;
        var tex = m.GetTexture("_BaseMap");
        string model = ModelOf(meshStem);
        if (!tex || model == null || classicModels.Contains(model)) return m;
        string stem = tex.name.ToLowerInvariant();
        string key = model + "|" + stem + "|" + m.name;
        if (cache.TryGetValue(key, out var hit)) return hit ? hit : m;
        string path = Root + "/" + model + "/" + stem;
        var albedo = Resources.Load<Texture2D>(path);
        if (!albedo) { cache[key] = null; return m; }
        var n = Resources.Load<Texture2D>(path + "_n");
        var mask = Resources.Load<Texture2D>(path + "_mask");
        var u = new Material(m) { name = m.name + " (retex)" };
        u.SetTexture("_BaseMap", albedo); if (u.HasProperty("_MainTex")) u.SetTexture("_MainTex", albedo);
        if (n && u.HasProperty("_BumpMap")) { u.SetTexture("_BumpMap", n); u.SetFloat("_BumpScale", 1f); u.EnableKeyword("_NORMALMAP"); }
        if (mask && u.HasProperty("_MetallicGlossMap"))
        {
            u.SetTexture("_MetallicGlossMap", mask); u.EnableKeyword("_METALLICSPECGLOSSMAP");
            u.SetFloat("_SmoothnessTextureChannel", 0); u.DisableKeyword("_SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A");
            u.SetFloat("_Smoothness", 1f); u.SetFloat("_Metallic", 0f);
        }
        else if (u.HasProperty("_Smoothness")) u.SetFloat("_Smoothness", 0.35f);
        // soft image-based reflections so skin reads as skin (sheen at grazing angles) instead of matte clay
        if (u.HasProperty("_EnvironmentReflections")) { u.SetFloat("_EnvironmentReflections", 1); u.DisableKeyword("_ENVIRONMENTREFLECTIONS_OFF"); }
        if (u.HasProperty("_SpecularHighlights")) { u.SetFloat("_SpecularHighlights", 1); u.DisableKeyword("_SPECULARHIGHLIGHTS_OFF"); }
        cache[key] = u; upgraded.Add(u);
        return u;
    }

    /// <summary>Upgrades every body renderer of an instantiated character prefab (mesh name = body part stem).</summary>
    public static void ApplyTo(GameObject go)
    {
        if (!go || !Enabled) return;
        foreach (var r in go.GetComponentsInChildren<Renderer>(true))
        {
            Mesh mesh = r is SkinnedMeshRenderer s ? s.sharedMesh : r.GetComponent<MeshFilter>()?.sharedMesh;
            if (!mesh) continue;
            var mats = r.sharedMaterials; bool changed = false;
            for (int i = 0; i < mats.Length; i++) { var u = Upgrade(mesh.name, mats[i]); if (u != mats[i]) { mats[i] = u; changed = true; } }
            if (changed) r.sharedMaterials = mats;
        }
    }
}
