// HDRP conversion of Assets/DFMirror (2026-10-28 HDRP player port, Project_hdrp only; compiled with DF_HDRP).
//   -executeMethod DFMirrorHdrp.Convert   : URP Lit materials -> DFMirror/HDLit (same properties, shader swap only), URP particle
//                                           materials used by the mirror -> HDRP/Unlit, cavern cover map, shader check, report
//   -executeMethod DFMirrorHdrp.Setup     : Convert + DFMirrorWorld.Setup (DFMirror_World.unity from the HDRP World.unity) + report
//   -executeMethod DFMirrorHdrp.Report    : materials the mirror uses whose shader does not work in HDRP
//   -executeMethod DFMirrorHdrp.ShaderCheck
#if DF_HDRP
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.HighDefinition;

public static class DFMirrorHdrp
{
    const string Root = "Assets/DFMirror";
    static string ExportRoot => DFPaths.WorldExport;
    public const string CoverMapPath = "Assets/DFMirror/Resources/DFMirrorCoverMap.bytes";

    // ---------------------------------------------------------------- 2026-10-30 HDRP client (visuals pass, HDRP side)
    const string VisualAssetsPath = "Assets/DFMirror/Resources/DFMirrorVisualAssets.asset", VisualMatDir = "Assets/DFMirror/Materials/Visuals";
    /// <summary>Resources/DFMirrorVisualAssets with HDRP particle materials (DFWorld/HDRP/AmbientParticle, ...Add) and the default
    /// DFMirrorVisuals.ini in the project folder. No Enviro, no URP features: HDRP draws clouds / fog / light shafts itself.</summary>
    public static void VisualsSetup()
    {
        Directory.CreateDirectory(VisualMatDir);
        var refs = AssetDatabase.LoadAssetAtPath<MirrorVisualAssets>(VisualAssetsPath);
        if (!refs) { refs = ScriptableObject.CreateInstance<MirrorVisualAssets>(); AssetDatabase.CreateAsset(refs, VisualAssetsPath); }
        refs.particleAlpha = HdParticleMat(VisualMatDir + "/DFMirrorParticleAlphaHD.mat", "DFWorld/HDRP/AmbientParticle", 1.5f);
        refs.particleAdditive = HdParticleMat(VisualMatDir + "/DFMirrorParticleAddHD.mat", "DFWorld/HDRP/AmbientParticleAdd", 0.3f);
        refs.enviroPrefab = null; refs.moonsMaterial = null; refs.godRaysMaterial = null;
        // HDRP pass 3: nothing in the scenes references these shaders, so the player stripped them (live log: "shader
        // DFMirror/HDRP/Aurora missing", "FlameSheet missing"); a material in Resources keeps each one in the build
        refs.flameSheet = HdPlainMat(VisualMatDir + "/DFMirrorFlameSheetHD.mat", "DFMirror/HDRP/FlameSheet");
        refs.aurora = HdPlainMat(VisualMatDir + "/DFMirrorAuroraHD.mat", "DFMirror/HDRP/Aurora");
        refs.invisible = HdPlainMat(VisualMatDir + "/DFMirrorInvisibleHD.mat", "DFMirror/HDRP/Invisible");
        EditorUtility.SetDirty(refs);
        var ini = Path.Combine(Path.GetDirectoryName(Application.dataPath), MirrorVisualSettings.FileName);
        if (!File.Exists(ini)) File.WriteAllText(ini, MirrorVisualSettings.DefaultFileText());
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFMirrorHDRP] visuals setup: particles {(refs.particleAlpha ? refs.particleAlpha.shader.name : "MISSING")} / {(refs.particleAdditive ? refs.particleAdditive.shader.name : "MISSING")}");
    }

    static Material HdPlainMat(string path, string shader)
    {
        var sh = Shader.Find(shader); if (!sh) { Debug.LogError("[DFMirrorHDRP] shader missing: " + shader); return null; }
        var m = AssetDatabase.LoadAssetAtPath<Material>(path);
        if (!m) { m = new Material(sh); AssetDatabase.CreateAsset(m, path); }
        m.shader = sh; EditorUtility.SetDirty(m); return m;
    }

    static Material HdParticleMat(string path, string shader, float soft)
    {
        var sh = Shader.Find(shader); if (!sh) { Debug.LogError("[DFMirrorHDRP] shader missing: " + shader); return null; }
        var m = AssetDatabase.LoadAssetAtPath<Material>(path);
        if (!m) { m = new Material(sh); AssetDatabase.CreateAsset(m, path); }
        m.shader = sh; m.SetFloat("_SoftFade", soft); m.renderQueue = (int)RenderQueue.Transparent;
        EditorUtility.SetDirty(m); return m;
    }

    /// <summary>Batch (no -quit, no -nographics): editor play mode in DFMirror_World with MirrorShotDriver (-dfMirrorShots <dir>
    /// -dfMirrorShotList <csv> -dfMirrorName <private>); the driver exits the editor. Quick look tuning without a player build.</summary>
    public static void Shots()
    {
        VisualsSetup();
        VegFix();
        UnityEditor.SceneManagement.EditorSceneManager.OpenScene(DFMirrorWorld.MirrorWorldScene, UnityEditor.SceneManagement.OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        Debug.Log("[DFMirrorHDRP] SHOTS entering play mode");
        EditorApplication.EnterPlaymode();
    }

    /// <summary>Batch: VisualsSetup + the world player (DFMirrorWorld.Build, -dfMirrorBuildExe new folder) + DFMirrorVisuals.ini next to it.</summary>
    public static void BuildPlayer()
    {
        var args = Environment.GetCommandLineArgs(); string exe = null;
        for (int i = 0; i < args.Length - 1; i++) if (args[i] == "-dfMirrorBuildExe") exe = args[i + 1];
        if (exe == null || File.Exists(exe)) { Debug.LogError("[DFMirrorHDRP] BuildPlayer needs a NEW -dfMirrorBuildExe: " + exe); EditorApplication.Exit(2); return; }
        VisualsSetup();
        VegFix();
        DFMirrorWorld.Build();
        File.WriteAllText(Path.Combine(Path.GetDirectoryName(exe), MirrorVisualSettings.FileName), MirrorVisualSettings.DefaultFileText());
        File.WriteAllText(Path.Combine(Path.GetDirectoryName(exe), "THIRD_PARTY_NOTICES.txt"), UpscalerNotices);
        // DLSS / FSR 2 (com.unity.modules.nvidia / .amd): Unity copies their native plugins next to the exe
        foreach (var dll in new[] { "nvngx_dlss.dll", "NVUnityPlugin.dll", "AMDUnityPlugin.dll" })
        {
            if (File.Exists(Path.Combine(Path.GetDirectoryName(exe), dll))) Debug.Log("[DFMirrorHDRP] upscaler plugin in the build: " + dll);
            else Debug.LogError("[DFMirrorHDRP] upscaler plugin MISSING from the build: " + dll + " (Packages/manifest.json com.unity.modules.nvidia / com.unity.modules.amd)");
        }
        Debug.Log("[DFMirrorHDRP] HDRP client player + " + MirrorVisualSettings.FileName + " + THIRD_PARTY_NOTICES.txt -> " + Path.GetDirectoryName(exe));
    }

    /// <summary>The upscalers' attribution (NVIDIA RTX SDKs licence: attribute DLSS in the credits / about; AMD FSR 2: MIT
    /// notice), written next to every player build. The same credit lines: Java Options > Graphics (HDRP), launcher Settings.</summary>
    public const string UpscalerNotices =
        "Darkfall Infinite - Modern (HDRP) client: third-party notices\r\n" +
        "==============================================================\r\n\r\n" +
        "NVIDIA DLSS\r\n" +
        "This software uses NVIDIA DLSS (Deep Learning Super Sampling), shipped through the Unity NVIDIA module\r\n" +
        "(nvngx_dlss.dll, NVUnityPlugin.dll) under the NVIDIA RTX SDKs License.\r\n" +
        "NVIDIA, the NVIDIA logo and NVIDIA DLSS are trademarks and/or registered trademarks of NVIDIA Corporation\r\n" +
        "in the U.S. and other countries. Copyright (c) NVIDIA Corporation. All rights reserved.\r\n\r\n" +
        "AMD FidelityFX Super Resolution 2 (FSR 2)\r\n" +
        "This software uses AMD FidelityFX Super Resolution 2, shipped through the Unity AMD module (AMDUnityPlugin.dll).\r\n" +
        "Copyright (c) 2022-2023 Advanced Micro Devices, Inc. All rights reserved.\r\n\r\n" +
        "Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated\r\n" +
        "documentation files (the \"Software\"), to deal in the Software without restriction, including without limitation\r\n" +
        "the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and\r\n" +
        "to permit persons to whom the Software is furnished to do so, subject to the following conditions:\r\n\r\n" +
        "The above copyright notice and this permission notice shall be included in all copies or substantial portions\r\n" +
        "of the Software.\r\n\r\n" +
        "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO\r\n" +
        "THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE\r\n" +
        "AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF\r\n" +
        "CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS\r\n" +
        "IN THE SOFTWARE.\r\n";

    public static void Setup()
    {
        Convert();
        DFMirrorWorld.Setup();
        AssetDatabase.SaveAssets();
        Report();
    }

    public static void Convert()
    {
        var t0 = DateTime.Now;
        var lit = Shader.Find(MirrorHd.LitShader);
        if (!lit) throw new Exception("DFMirror/HDLit missing");
        int n = 0, particles = 0;
        AssetDatabase.StartAssetEditing();
        try
        {
            foreach (var g in AssetDatabase.FindAssets("t:Material", new[] { Root }))
            {
                var p = AssetDatabase.GUIDToAssetPath(g); if (!p.EndsWith(".mat")) continue;
                var m = AssetDatabase.LoadAssetAtPath<Material>(p); if (!m || !m.shader) continue;
                if (m.shader.name == "Universal Render Pipeline/Lit" || m.shader.name == "Universal Render Pipeline/Simple Lit")
                {
                    int q = m.renderQueue; var kw = m.shaderKeywords;
                    m.shader = lit; m.renderQueue = q; m.shaderKeywords = kw;   // same property names: nothing else to move
                    EditorUtility.SetDirty(m); n++;
                }
            }
        }
        finally { AssetDatabase.StopAssetEditing(); }
        // URP particle / unlit materials the mirror instantiates (Gaia rain / snow prefabs, placeholder ...)
        foreach (var m in UsedMaterials())
            if (m.shader && m.shader.name.StartsWith("Universal Render Pipeline/Particles") || m.shader && m.shader.name == "Universal Render Pipeline/Unlit")
            { if (ParticleToHd(m)) particles++; }
        AssetDatabase.SaveAssets();
        BuildCoverMap();
        Debug.Log($"[DFMirrorHDRP] materials -> {lit.name}: {n}, URP particle/unlit -> HDRP/Unlit: {particles} ({(DateTime.Now - t0).TotalSeconds:F0} s)");
        ShaderCheck();
    }

    // URP Particles/Unlit (alpha / additive) -> HDRP/Unlit transparent with the same texture / colour / blend
    static bool ParticleToHd(Material m)
    {
        var sh = Shader.Find("HDRP/Unlit"); if (!sh) return false;
        Texture tex = m.HasProperty("_BaseMap") ? m.GetTexture("_BaseMap") : m.HasProperty("_MainTex") ? m.GetTexture("_MainTex") : null;
        Color col = m.HasProperty("_BaseColor") ? m.GetColor("_BaseColor") : m.HasProperty("_Color") ? m.GetColor("_Color") : Color.white;
        bool transparent = !m.HasProperty("_Surface") || m.GetFloat("_Surface") > 0.5f || m.shader.name.Contains("Particles");
        int blend = m.HasProperty("_Blend") ? (int)m.GetFloat("_Blend") : 0;   // URP: 0 alpha, 1 premultiply, 2 additive, 3 multiply
        var src = AssetDatabase.GetAssetPath(m);
        try { var bk = Path.Combine(DFPaths.WorldTools, "hdrp_backup_player", "particles", src.Replace('/', '_')); Directory.CreateDirectory(Path.GetDirectoryName(bk)); if (!File.Exists(bk)) File.Copy(src, bk); } catch (Exception e) { Debug.LogWarning("[DFMirrorHDRP] backup " + src + ": " + e.Message); return false; }
        Debug.Log($"[DFMirrorHDRP] particle material {src} ({m.shader.name}, blend {blend}) -> HDRP/Unlit");
        m.shader = sh;
        m.SetTexture("_UnlitColorMap", tex); m.SetColor("_UnlitColor", col);
        HDMaterial.SetSurfaceType(m, transparent);
        if (transparent) m.SetFloat("_BlendMode", blend == 2 ? 1 : blend == 1 ? 4 : 0);   // HDRP: 0 alpha, 1 additive, 4 premultiply
        m.SetFloat("_DoubleSidedEnable", 1);
        HDMaterial.ValidateMaterial(m);
        EditorUtility.SetDirty(m);
        return true;
    }

    /// <summary>Materials the mirror player uses outside the tile scenes (the world scene + every Resources asset of DFMirror).</summary>
    static IEnumerable<Material> UsedMaterials()
    {
        var roots = new List<string>();
        if (File.Exists(DFMirrorWorld.MirrorWorldScene)) roots.Add(DFMirrorWorld.MirrorWorldScene);
        roots.AddRange(AssetDatabase.FindAssets("", new[] { Root + "/Resources" }).Select(AssetDatabase.GUIDToAssetPath).Where(p => !AssetDatabase.IsValidFolder(p)).Distinct());
        foreach (var p in AssetDatabase.GetDependencies(roots.ToArray(), true).Where(p => p.EndsWith(".mat")).Distinct())
        {
            var m = AssetDatabase.LoadAssetAtPath<Material>(p);
            if (m) yield return m;
        }
    }

    public static void Report()
    {
        int all = 0; var bad = new Dictionary<string, List<string>>();
        foreach (var m in UsedMaterials().Concat(AssetDatabase.FindAssets("t:Material", new[] { Root }).Select(g => AssetDatabase.LoadAssetAtPath<Material>(AssetDatabase.GUIDToAssetPath(g)))).Where(m => m).Distinct())
        {
            all++;
            var s = m.shader;
            bool ok = s && s.isSupported && !ShaderUtil.ShaderHasError(s) && s.name != "Hidden/InternalErrorShader" && !s.name.StartsWith("Universal Render Pipeline/");
            if (ok) continue;
            var k = s ? s.name : "(none)";
            if (!bad.TryGetValue(k, out var l)) bad[k] = l = new List<string>();
            l.Add(AssetDatabase.GetAssetPath(m));
        }
        Debug.Log($"[DFMirrorHDRP] report: {all} materials used by / in DFMirror, {bad.Values.Sum(l => l.Count)} not HDRP-ready");
        foreach (var kv in bad.OrderByDescending(k => k.Value.Count)) Debug.Log($"[DFMirrorHDRP] report '{kv.Key}' x{kv.Value.Count} e.g. {string.Join(" | ", kv.Value.Take(4))}");
    }

    public static void ShaderCheck()
    {
        int errors = 0;
        foreach (var g in AssetDatabase.FindAssets("t:Shader", new[] { Root }))
        {
            var p = AssetDatabase.GUIDToAssetPath(g);
            var s = AssetDatabase.LoadAssetAtPath<Shader>(p); if (!s) continue;
            var tmp = new Material(s);
            var passes = new List<string>();
            for (int i = 0; i < s.passCount; i++) { passes.Add(s.FindPassTagValue(i, new ShaderTagId("LightMode")).name); try { ShaderUtil.CompilePass(tmp, i, true); } catch (Exception ex) { Debug.LogWarning("[DFMirrorHDRP] compile " + s.name + " pass " + i + ": " + ex.Message); } }
            UnityEngine.Object.DestroyImmediate(tmp);
            Debug.Log($"[DFMirrorHDRP] shader {s.name}: subshaders {s.subshaderCount}, active passes [{string.Join(", ", passes)}]");
            var msgs = ShaderUtil.GetShaderMessages(s).Where(x => x.severity == UnityEditor.Rendering.ShaderCompilerMessageSeverity.Error).ToArray();
            int e = msgs.Count(x => x.severity == UnityEditor.Rendering.ShaderCompilerMessageSeverity.Error);
            errors += e;
            Debug.Log($"[DFMirrorHDRP] shader {s.name}: supported {s.isSupported}, hasError {ShaderUtil.ShaderHasError(s)}, errors {e}, passes {s.passCount}");
            foreach (var x in msgs.Take(12)) Debug.Log($"[DFMirrorHDRP]   {x.severity} {x.platform} {x.file}:{x.line} {x.message} {x.messageDetails}".Replace("\n", " "));
        }
        Debug.Log($"[DFMirrorHDRP] shader check: errors {errors}");
    }

    // ---------------------------------------------------------------- cavern cover map
    [Serializable] class Meta { public string tile; public double corner_x, corner_z; public bool cavern; public int resolution; }
    /// <summary>Resources/DFMirrorCoverMap.bytes: Darkfall's top surface (Export heights.f32, read-only) of every cavern tile
    /// (no Unity terrain) on an 8 m grid, uint16 between the tile's min / max. Format: int count; per tile double cornerX,
    /// cornerZ, int n, float step, float min, float max, ushort[n*n] rows +Z.</summary>
    public static void BuildCoverMap()
    {
        if (!Directory.Exists(ExportRoot)) { Debug.LogWarning("[DFMirrorHDRP] no export folder, cover map kept"); return; }
        const int N = 129; const float Step = 8f;
        var tiles = new List<(Meta m, ushort[] h, float min, float max)>();
        foreach (var dir in Directory.GetDirectories(ExportRoot))
        {
            string mp = Path.Combine(dir, "meta.json"), hp = Path.Combine(dir, "heights.f32");
            if (!File.Exists(mp) || !File.Exists(hp)) continue;
            var m = JsonUtility.FromJson<Meta>(File.ReadAllText(mp));
            if (m == null || !m.cavern) continue;
            var b = File.ReadAllBytes(hp); var f = new float[b.Length / 4]; Buffer.BlockCopy(b, 0, f, 0, f.Length * 4);
            int res = m.resolution > 0 ? m.resolution : 1025; float step = 1024f / (res - 1);
            var top = new float[N * N]; float mn = float.MaxValue, mx = float.MinValue;
            for (int z = 0; z < N; z++)
                for (int x = 0; x < N; x++)
                {
                    int ix = Mathf.Clamp(Mathf.RoundToInt(x * Step / step), 0, res - 1), iz = Mathf.Clamp(Mathf.RoundToInt(z * Step / step), 0, res - 1);
                    float v = f[iz * res + ix]; top[z * N + x] = v; mn = Mathf.Min(mn, v); mx = Mathf.Max(mx, v);
                }
            var h = top.Select(v => (ushort)Mathf.Clamp(Mathf.RoundToInt((v - mn) / Mathf.Max(1e-3f, mx - mn) * 65535f), 0, 65535)).ToArray();
            tiles.Add((m, h, mn, mx));
        }
        using (var w = new BinaryWriter(File.Create(CoverMapPath)))
        {
            w.Write(tiles.Count);
            foreach (var t in tiles)
            {
                w.Write(t.m.corner_x); w.Write(t.m.corner_z); w.Write(N); w.Write(Step); w.Write(t.min); w.Write(t.max);
                foreach (var v in t.h) w.Write(v);
            }
        }
        AssetDatabase.ImportAsset(CoverMapPath);
        Debug.Log($"[DFMirrorHDRP] cover map: {tiles.Count} cavern tiles -> {CoverMapPath}");
    }

    // ---------------------------------------------------------------- HDRP pass 3 (2026-10-30): vegetation materials + tree LODs
    // (1) Gaia's HDRP foliage-graph materials (PW_Foliage_ShaderGraph_HDRP: bark, branches, impostor LOD3 cards, some leaves)
    //     ship with an HDR "_Color" multiplier of 2-5.3x (PW_Tree_Maple bark 3.78, PW_Plant_Bushes_Bark 5.34, oak trunk 3.03) on
    //     top of a Translucent material type. Lit from behind, thin branches then glowed white (owner's "glowing white
    //     streaks up the branches" on the Red Moon bushes - the near LOD, whose branch mesh is thin). The multiplier is
    //     normalised to <= 1 (hue kept) on every material of that graph (Gaia originals + the DFWorld/Shared/Veg tinted copies).
    // (2) The Gaia tree LODGroups hold LOD0 only while the tree is > 65 % of the screen height, LOD1 to 25 % and show the impostor
    //     card below that (a 15 m tree at ~60 m with the old lodBias 2): the owner's "blurry billboards at mid distance". New
    //     thresholds: LOD0 22 %, LOD1 8-9 %, LOD2 3.5 %, impostor to 1.2 %, cross-faded; with lod_bias 3 a 15 m tree keeps LOD0
    //     to ~160 m, a mesh to ~500 m and the impostor to ~3 km.
    // Idempotent; a marker in Library skips the (slow) prefab pass on later runs. Backups in hdrp_backup_player\veg.
    // HDRP pass 7 safety rules (owner: a magenta plant + "couldn't be instanced because one of the materials is missing" on 8
    // tinted vegetation prefabs): VegFix only edits assets IN PLACE (material properties, LODGroups) - it never creates,
    // deletes, moves or re-creates an asset, so no GUID can change. Every run first checks and repairs the material links of
    // every vegetation prefab (VegLinks), the LOD pass never saves a prefab with an empty material slot, and the run ends with
    // the link check again (an error line if anything is still broken). The broken links were NOT made by VegFix (the pass 3
    // backups already had them): DFWorldGen.PrepareShared ran as parallel project copies split by prefab + tint key, but the
    // tinted leaf copies ({material}_{key}.mat) and the solid bark copies ({material}_solid.mat) are shared by several prefabs
    // (PW_Plant_Bush_01 / 02 share PW_Plant_Bush_01_02_Leaves, every Spruce_05 tint shares PW_Tree_Spruce_05_Bark_solid), so
    // two copies each created the same material with their own GUID and the merge kept one: the other copy's prefabs pointed
    // at a GUID that no longer exists.
    static readonly System.Text.RegularExpressions.Regex VegBarkName = new System.Text.RegularExpressions.Regex(@"Bark|Trunk|Wood|Stem|Footing|^PW_Tree_(Maple|Dead_0\d|Stump_0\d)(_\d{6})?$", System.Text.RegularExpressions.RegexOptions.IgnoreCase);   // = DFWorldGen.BarkName
    static readonly System.Text.RegularExpressions.Regex MatBlock = new System.Text.RegularExpressions.Regex(@"m_Materials:\s*\n((?:\s*- \{[^\n]*\n)*)");
    static readonly System.Text.RegularExpressions.Regex GuidRef = new System.Text.RegularExpressions.Regex(@"guid: ([0-9a-f]{32})");

    /// <summary>Every vegetation prefab: Shared/Veg, Gaia PW_Tree / PW_Plant / PW_Bush prefabs, and every prefab a tile's
    /// TerrainData uses as a tree / detail prototype.</summary>
    static List<string> VegPrefabs()
    {
        var set = new HashSet<string>();
        foreach (var p in AssetDatabase.FindAssets("t:Prefab", new[] { "Assets/DFWorld/Shared", "Assets/_World Assets/Procedural Worlds" }).Select(AssetDatabase.GUIDToAssetPath))
        {
            var n = Path.GetFileName(p);
            if (p.StartsWith("Assets/DFWorld/Shared/") || n.StartsWith("PW_Tree") || n.StartsWith("PW_Plant") || n.StartsWith("PW_Bush")) set.Add(p);
        }
        foreach (var td in AssetDatabase.FindAssets("t:TerrainData", new[] { "Assets/DFWorld" }).Select(AssetDatabase.GUIDToAssetPath))
            foreach (var d in AssetDatabase.GetDependencies(td, false)) if (d.EndsWith(".prefab")) set.Add(d);
        return set.OrderBy(p => p).ToList();
    }

    /// <summary>Material GUIDs of a prefab that resolve to no material asset (text scan, no loading).</summary>
    static List<string> MissingMaterialGuids(string prefabPath)
    {
        var bad = new List<string>();
        string txt; try { txt = File.ReadAllText(prefabPath); } catch { return bad; }
        foreach (System.Text.RegularExpressions.Match m in MatBlock.Matches(txt))
            foreach (System.Text.RegularExpressions.Match g in GuidRef.Matches(m.Groups[1].Value))
            {
                var ap = AssetDatabase.GUIDToAssetPath(g.Groups[1].Value);
                if (string.IsNullOrEmpty(ap) || !File.Exists(ap) || !ap.EndsWith(".mat")) { if (!bad.Contains(g.Groups[1].Value)) bad.Add(g.Groups[1].Value); }
            }
        return bad;
    }

    static string RelPath(Transform t, Transform root) { var s = new List<string>(); for (; t && t != root; t = t.parent) s.Insert(0, t.name); return string.Join("/", s); }

    /// <summary>The material a tinted Shared/Veg variant should have in a slot, from its Gaia source prefab (DFWorldGen
    /// TintedVariant's rule, existing assets only): bark -> {bark}_solid if that copy exists; leaves -> {leaf}_{key} if that
    /// tinted copy exists, else the Gaia leaf (untinted); anything else -> the Gaia material.</summary>
    static Material VegSlotSource(string variantPath, string rendererPath, int slot, Dictionary<string, string> gaiaPrefabs, out string why)
    {
        why = null;
        var name = Path.GetFileNameWithoutExtension(variantPath);
        var mk = System.Text.RegularExpressions.Regex.Match(name, @"^(.*)_(\d{6})$");
        if (!mk.Success) { why = "not a tinted variant"; return null; }
        string baseName = mk.Groups[1].Value, key = mk.Groups[2].Value;
        if (!gaiaPrefabs.TryGetValue(baseName, out var src)) { why = "no Gaia source prefab " + baseName; return null; }
        var sgo = AssetDatabase.LoadAssetAtPath<GameObject>(src); if (!sgo) { why = "source not loadable"; return null; }
        var st = string.IsNullOrEmpty(rendererPath) ? sgo.transform : sgo.transform.Find(rendererPath);
        var sr = st ? st.GetComponent<Renderer>() : null;
        if (!sr || slot >= sr.sharedMaterials.Length || !sr.sharedMaterials[slot]) { why = $"source has no material at {rendererPath}[{slot}]"; return null; }
        var m = sr.sharedMaterials[slot];
        if (VegBarkName.IsMatch(m.name))
        {
            var solid = AssetDatabase.LoadAssetAtPath<Material>($"Assets/DFWorld/Shared/Veg/{m.name}_solid.mat");
            why = solid ? "bark (solid copy)" : "bark (Gaia original)"; return solid ? solid : m;
        }
        bool leaf = m.IsKeywordEnabled("_ALPHATEST_ON") || (m.HasProperty("_AlphaClip") && m.GetFloat("_AlphaClip") > 0.5f)
            || System.Text.RegularExpressions.Regex.IsMatch(m.name, "Lea[fv]|Needle|Foliage", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
        if (leaf)
        {
            var tinted = AssetDatabase.LoadAssetAtPath<Material>($"Assets/DFWorld/Shared/Veg/{m.name}_{key}.mat");
            why = tinted ? "leaf (tinted copy)" : "leaf (Gaia original, no tinted copy)"; return tinted ? tinted : m;
        }
        why = "Gaia original"; return m;
    }

    static bool BadVegShader(Shader s) => !s || s.name == "Hidden/InternalErrorShader" || !s.isSupported || ShaderUtil.ShaderHasError(s)
        || s.name.StartsWith("Universal Render Pipeline/") || s.name.StartsWith("Legacy Shaders/") || s.name == "Standard" || s.name.StartsWith("Nature/");

    /// <summary>HDRP pass 7: check (and repair) every vegetation prefab's material links and every vegetation material's
    /// shader. Returns the number of links still broken. In place only (no asset is created or deleted).</summary>
    public static int VegLinks(bool repair, Action<string> backup)
    {
        var t0 = DateTime.Now;
        var prefabs = VegPrefabs();
        var gaia = AssetDatabase.FindAssets("t:Prefab", new[] { "Assets/_World Assets" }).Select(AssetDatabase.GUIDToAssetPath)
            .GroupBy(p => Path.GetFileNameWithoutExtension(p)).ToDictionary(g => g.Key, g => g.First());
        int broken = 0, fixedSlots = 0, still = 0, badShaders = 0, shaderFixed = 0;
        var usedMats = new HashSet<string>();
        foreach (var p in prefabs)
        {
            foreach (var d in AssetDatabase.GetDependencies(p, false)) if (d.EndsWith(".mat")) usedMats.Add(d);
            var miss = MissingMaterialGuids(p);
            if (miss.Count == 0) continue;
            broken++;
            Debug.LogWarning($"[DFMirrorHDRP] veg links: {p} references {miss.Count} missing material(s) {string.Join(",", miss)}");
            if (!repair) { still += miss.Count; continue; }
            GameObject root;
            try { root = PrefabUtility.LoadPrefabContents(p); } catch (Exception e) { Debug.LogError("[DFMirrorHDRP] veg links: cannot open " + p + ": " + e.Message); still += miss.Count; continue; }
            bool changed = false; int left = 0;
            foreach (var r in root.GetComponentsInChildren<Renderer>(true))
            {
                if (r is BillboardRenderer) continue;
                var mats = r.sharedMaterials; bool rch = false;
                for (int i = 0; i < mats.Length; i++)
                {
                    if (mats[i]) continue;
                    var rp = RelPath(r.transform, root.transform);
                    var m = VegSlotSource(p, rp, i, gaia, out var why);
                    if (!m) { left++; Debug.LogError($"[DFMirrorHDRP] veg links: {p} {rp}[{i}] empty, no source: {why}"); continue; }
                    mats[i] = m; rch = true; fixedSlots++;
                    Debug.Log($"[DFMirrorHDRP] veg links: {p} {rp}[{i}] -> {AssetDatabase.GetAssetPath(m)} ({why})");
                }
                if (rch) { r.sharedMaterials = mats; changed = true; }
            }
            if (changed && left == 0) { backup(p); PrefabUtility.SaveAsPrefabAsset(root, p); }
            else if (left > 0) still += left;
            PrefabUtility.UnloadPrefabContents(root);
            int after = MissingMaterialGuids(p).Count;
            if (after > 0) { Debug.LogError($"[DFMirrorHDRP] veg links: {p} still has {after} missing material(s)"); still = Math.Max(still, 1); }
        }
        // shaders: a vegetation material on a missing / error / non-HDRP shader renders magenta
        var gaiaMats = AssetDatabase.FindAssets("t:Material", new[] { "Assets/_World Assets" }).Select(AssetDatabase.GUIDToAssetPath)
            .GroupBy(p => Path.GetFileNameWithoutExtension(p)).ToDictionary(g => g.Key, g => g.First());
        foreach (var mp in usedMats.Concat(AssetDatabase.FindAssets("t:Material", new[] { "Assets/DFWorld/Shared/Veg" }).Select(AssetDatabase.GUIDToAssetPath)).Distinct())
        {
            var m = AssetDatabase.LoadAssetAtPath<Material>(mp); if (!m) continue;
            if (!BadVegShader(m.shader)) continue;
            badShaders++;
            var baseName = System.Text.RegularExpressions.Regex.Replace(Path.GetFileNameWithoutExtension(mp), @"(_\d{6})?(_solid)?$", "");
            Material g = gaiaMats.TryGetValue(baseName, out var gp) ? AssetDatabase.LoadAssetAtPath<Material>(gp) : null;
            if (repair && g && g != m && !BadVegShader(g.shader))
            {
                backup(mp); int q = m.renderQueue; m.shader = g.shader; m.renderQueue = q; EditorUtility.SetDirty(m); shaderFixed++;
                Debug.Log($"[DFMirrorHDRP] veg shader: {mp} -> {g.shader.name} (from {gp})");
            }
            else Debug.LogError($"[DFMirrorHDRP] veg shader: {mp} uses {(m.shader ? m.shader.name : "(none)")} - not HDRP, no Gaia source to copy from");
        }
        if (shaderFixed > 0) AssetDatabase.SaveAssets();
        Debug.Log($"[DFMirrorHDRP] veg links: {prefabs.Count} vegetation prefabs, {usedMats.Count} materials; {broken} prefabs with missing materials, {fixedSlots} slots repaired, {still} still broken; " +
                  $"{badShaders} materials on a non-HDRP / error shader, {shaderFixed} fixed ({(DateTime.Now - t0).TotalSeconds:F0} s)");
        return still + (badShaders - shaderFixed);
    }

    const string VegMarker = "Library/DFMirrorVegFix_v1.txt";
    public static void VegFix()
    {
        var marker = Path.Combine(Path.GetDirectoryName(Application.dataPath), VegMarker);
        bool prefabsDone = File.Exists(marker);
        var t0 = DateTime.Now;
        void Backup(string src) { try { var bk = Path.Combine(DFPaths.WorldTools, "hdrp_backup_player", "veg", src.Replace('/', '_')); Directory.CreateDirectory(Path.GetDirectoryName(bk)); if (!File.Exists(bk)) File.Copy(src, bk); } catch (Exception e) { Debug.LogWarning("[DFMirrorHDRP] backup " + src + ": " + e.Message); } }
        // (0) HDRP pass 7: material links + shaders first (in place; repairs empty slots from the Gaia source prefab)
        VegLinks(true, Backup);
        // (0b) 2026-10-31: trunks bend with their foliage (Gaia wind stub + barks on DFMirror/HDRP/TreeBark)
        TreeWind(Backup);
        // (1) materials
        int mats = 0, emissive = 0;
        AssetDatabase.StartAssetEditing();
        try
        {
            foreach (var p in AssetDatabase.FindAssets("t:Material", new[] { "Assets/_World Assets", "Assets/DFWorld/Shared" }).Select(AssetDatabase.GUIDToAssetPath).Distinct())
            {
                var m = AssetDatabase.LoadAssetAtPath<Material>(p); if (!m || !m.shader) continue;
                var n = Path.GetFileName(p);
                if (!(n.StartsWith("PW_") || p.StartsWith("Assets/DFWorld/Shared/Veg"))) continue;   // vegetation only (Gaia PW_* + the tinted copies)
                bool ch = false;
                // the PW foliage graph reads _Color, HDRP/Lit reads _BaseColor: Gaia ships both with 2-5.3x HDR multipliers
                // (the bush bark on HDRP/Lit: _BaseColor 5.34 = white glowing stems, no lighting needed)
                foreach (var prop in new[] { "_Color", "_BaseColor" })
                {
                    if (!m.HasProperty(prop)) continue;
                    var c = m.GetColor(prop); float mx = Mathf.Max(c.r, Mathf.Max(c.g, c.b));
                    if (mx <= 1.001f) continue;
                    if (!ch) Backup(p);
                    m.SetColor(prop, new Color(c.r / mx, c.g / mx, c.b / mx, c.a)); ch = true;
                }
                // HDRP pass 6 (the glowing Niflheim bush): the HDRP material upgrade turned Gaia's unused URP _EmissionColor
                // (white) into an HDRP/Lit _EmissiveColor of 2000 nits (white x _EmissiveIntensity 2000) on the bush bark
                // (PW_Plant_Bush_Bark + its Shared/Veg tinted copies) and the berry-bush leaves. HDRP/Lit adds _EmissiveColor with
                // no keyword, so the stems glowed: a trace by day, white streaks + bloom under the night exposure. Pass 3 fixed
                // the same material's _BaseColor 5.34 but not this. No vegetation is meant to glow: emission off (GeNa's road
                // props / traffic lights are not vegetation and are left alone).
                if (!p.Contains("/GeNa/") && m.HasProperty("_EmissiveColor") && m.GetColor("_EmissiveColor").maxColorComponent > 0f)
                {
                    if (!ch) Backup(p);
                    m.SetColor("_EmissiveColor", Color.black);
                    if (m.HasProperty("_EmissiveColorLDR")) m.SetColor("_EmissiveColorLDR", Color.black);
                    if (m.HasProperty("_EmissionColor")) m.SetColor("_EmissionColor", Color.black);
                    m.DisableKeyword("_EMISSIVE_COLOR_MAP"); ch = true; emissive++;
                }
                if (ch) { EditorUtility.SetDirty(m); mats++; }
            }
        }
        finally { AssetDatabase.StopAssetEditing(); }
        AssetDatabase.SaveAssets();
        // (1b) the flame atlases: alpha = the flame shape (RGB is a near-solid colour) - make sure the importer keeps it
        int atlases = 0;
        foreach (var p in AssetDatabase.FindAssets("particle_ t:Texture2D", new[] { "Assets/DFWorld/DF/Textures", "Assets/DFMirror/Resources/DFMirrorFx" }).Select(AssetDatabase.GUIDToAssetPath).Distinct())
        {
            var n = Path.GetFileNameWithoutExtension(p).ToLowerInvariant();
            if (!n.StartsWith("particle_") || !(n.Contains("_f16") || n.Contains("_f64") || n.Contains("_f4"))) continue;
            var ti = AssetImporter.GetAtPath(p) as TextureImporter; if (!ti) continue;
            bool ch = false;
            if (ti.alphaSource != TextureImporterAlphaSource.FromInput) { ti.alphaSource = TextureImporterAlphaSource.FromInput; ch = true; }
            if (!ti.alphaIsTransparency) { ti.alphaIsTransparency = true; ch = true; }
            if (ti.textureCompression != TextureImporterCompression.CompressedHQ) { ti.textureCompression = TextureImporterCompression.CompressedHQ; ch = true; }
            if (ti.DoesSourceTextureHaveAlpha() == false) Debug.LogWarning("[DFMirrorHDRP] flame atlas without source alpha: " + p);
            if (ch) { ti.SaveAndReimport(); atlases++; }
            var tx = AssetDatabase.LoadAssetAtPath<Texture2D>(p); if (tx) Debug.Log($"[DFMirrorHDRP] flame atlas {p}: {tx.format} {tx.graphicsFormat} alphaSource {ti.alphaSource} sourceAlpha {ti.DoesSourceTextureHaveAlpha()}{(ch ? " (reimported)" : "")}");
        }
        // (2) tree / bush LODGroups
        int groups = 0, prefabs = 0;
        Debug.Log($"[DFMirrorHDRP] veg fix: {emissive} vegetation materials had an emissive colour (now off)");
        if (prefabsDone) { Debug.Log($"[DFMirrorHDRP] veg fix: {mats} materials normalised, {atlases} flame atlases reimported; LOD groups already rewritten ({VegMarker})"); VegLinksFinal(); return; }
        foreach (var p in AssetDatabase.FindAssets("t:Prefab", new[] { "Assets/_World Assets/Procedural Worlds", "Assets/DFWorld/Shared" }).Select(AssetDatabase.GUIDToAssetPath).Distinct())
        {
            var n = Path.GetFileName(p);
            if (!(n.StartsWith("PW_Tree") || n.StartsWith("PW_Plant") || n.StartsWith("PW_Bush"))) continue;
            GameObject root;
            try { root = PrefabUtility.LoadPrefabContents(p); } catch (Exception e) { Debug.LogWarning("[DFMirrorHDRP] prefab " + p + ": " + e.Message); continue; }
            bool changed = false;
            // pass 7: never save a prefab with an empty material slot (it would freeze a broken link into the file)
            if (root.GetComponentsInChildren<Renderer>(true).Any(r => !(r is BillboardRenderer) && r.sharedMaterials.Any(m => !m)))
            { Debug.LogError("[DFMirrorHDRP] veg fix: " + p + " has an empty material slot - LOD pass skipped for it (see the veg links lines)"); PrefabUtility.UnloadPrefabContents(root); continue; }
            foreach (var lg in root.GetComponentsInChildren<LODGroup>(true))
            {
                var lods = lg.GetLODs(); int k = lods.Length; if (k < 2) continue;
                float[] h = k == 2 ? new[] { 0.14f, 0.012f } : k == 3 ? new[] { 0.22f, 0.07f, 0.012f } : k == 4 ? new[] { 0.22f, 0.09f, 0.035f, 0.012f } : null;
                if (h == null) { h = new float[k]; for (int i = 0; i < k; i++) h[i] = Mathf.Lerp(0.22f, 0.012f, Mathf.Pow((float)i / (k - 1), 0.6f)); }
                for (int i = 0; i < k; i++) { lods[i].screenRelativeTransitionHeight = h[i]; lods[i].fadeTransitionWidth = 0.25f; }
                lg.fadeMode = LODFadeMode.CrossFade; lg.animateCrossFading = true; lg.SetLODs(lods); groups++; changed = true;
            }
            if (changed) { Backup(p); PrefabUtility.SaveAsPrefabAsset(root, p); prefabs++; }
            PrefabUtility.UnloadPrefabContents(root);
        }
        AssetDatabase.SaveAssets();
        File.WriteAllText(marker, $"{DateTime.Now:yyyy-MM-dd HH:mm} materials {mats} prefabs {prefabs} lod groups {groups}\n");
        Debug.Log($"[DFMirrorHDRP] veg fix: {mats} PW foliage materials with an HDR _Color normalised, {groups} LOD groups in {prefabs} vegetation prefabs rewritten ({(DateTime.Now - t0).TotalSeconds:F0} s)");
        VegLinksFinal();
    }

    /// <summary>End of VegFix: the link check once more, check only; an error line if anything is still broken.</summary>
    static void VegLinksFinal()
    {
        int left = VegLinks(false, _ => { });
        if (left > 0) Debug.LogError($"[DFMirrorHDRP] veg fix: {left} vegetation material links / shaders still broken - those trees will not draw or draw magenta");
        else Debug.Log("[DFMirrorHDRP] veg fix: all vegetation material links and shaders OK");
    }

    // ---------------------------------------------------------------- tree wind: trunks bend with their foliage (2026-10-31)
    // Live, the Niflheim pines' needles leaned metres downwind in the blizzard while the trunk stood still: Gaia's foliage graph
    // moves needles / leaves / branches with its WindCalculations (trunk lean + branch flex + leaf flutter), but the pine /
    // spruce / sequoia / long-pine barks came over from URP as HDRP/Lit, which has no vertex wind. Two in-place edits:
    //  (1) Gaia's PW_GeneralWindHDRP.cginc (the foliage graph's custom function file) becomes a stub that calls DFMTreeWind.hlsl
    //      (Gaia's own math + the ini controls via _DFM_TreeBend: trunk scale, lean cap, fixed base). Unset = Gaia's behaviour.
    //  (2) every HDRP/Lit bark of a vegetation prefab whose renderer also holds a wind-on foliage-graph material swaps to
    //      DFMirror/HDRP/TreeBark (HDRP/Lit + the same bend; same properties, so it looks the same) and gets that foliage
    //      material's _PW_WindTreeFlex / WidthHeight / Frequency, so trunk and needles take the same offset at the same point.
    // Idempotent, in place only (no asset is created / deleted / moved; GUIDs unchanged), backups in hdrp_backup_player\veg.
    // Visual only: colliders and the terrain's tree collision are not vertex-animated.
    const string GaiaWindGuid = "2d2e843d3f0b9c245bf4ca007eb1f192";   // PW_GeneralWindHDRP.cginc
    public const string TreeBarkShader = "DFMirror/HDRP/TreeBark";
    const string TreeWindStubMarker = "DFMirror tree wind stub";
    static readonly string TreeWindStub =
        "#ifndef PW_GENERALWINDHDRP\n#define PW_GENERALWINDHDRP\n" +
        "// " + TreeWindStubMarker + " (DFMirrorHdrp.TreeWind, 2026-10-31): Gaia's WindCalculations now lives in\n" +
        "// Assets/DFMirror/Shaders/HDRP/DFMTreeWind.hlsl (same math + trunk bend controls), shared with the tree bark shader.\n" +
        "// The original file is in World/Tools/hdrp_backup_player/veg.\n" +
        "#include \"Assets/DFMirror/Shaders/HDRP/DFMTreeWind.hlsl\"\n\n" +
        "inline void WindCalculations_float ( in float3 i_vertexPos, in float2 i_widthHeight, in float3 i_flex, in float3 i_frequency, out float3 o_vertexPos )\n{\n" +
        "#ifdef _PW_SF_WIND_ON\n\tbool leaf = false, billboard = false;\n" +
        "\t#ifdef _ALPHATEST_ON\n\tleaf = true;\n\t#endif\n" +
        "\t#ifdef _PW_SF_BILLBOARD_ON\n\tbillboard = true;\n\t#endif\n" +
        "\to_vertexPos = DFM_PWWind(i_vertexPos, i_widthHeight, i_flex, i_frequency, leaf, billboard);\n" +
        "#else\n\to_vertexPos = i_vertexPos;\n#endif\n}\n\n#endif // PW_GENERALWINDHDRP\n";

    static readonly System.Text.RegularExpressions.Regex TreeLeafName = new System.Text.RegularExpressions.Regex(@"Needle|Lea[fv]|Foliage", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
    static bool IsFoliageGraph(Shader s) => s && AssetDatabase.GetAssetPath(s).EndsWith("/PW_Foliage_ShaderGraph_HDRP.shadergraph");

    /// <summary>Batch: the tree wind pass alone (-executeMethod DFMirrorHdrp.TreeWindSetup).</summary>
    public static void TreeWindSetup()
    {
        void Backup(string src) { try { var bk = Path.Combine(DFPaths.WorldTools, "hdrp_backup_player", "veg", src.Replace('/', '_')); Directory.CreateDirectory(Path.GetDirectoryName(bk)); if (!File.Exists(bk)) File.Copy(src, bk); } catch (Exception e) { Debug.LogWarning("[DFMirrorHDRP] backup " + src + ": " + e.Message); } }
        TreeWind(Backup);
    }

    public static void TreeWind(Action<string> backup)
    {
        var t0 = DateTime.Now;
        // (1) the Gaia wind function file -> stub
        var cg = AssetDatabase.GUIDToAssetPath(GaiaWindGuid);
        if (string.IsNullOrEmpty(cg) || !File.Exists(cg)) Debug.LogError("[DFMirrorHDRP] tree wind: Gaia PW_GeneralWindHDRP.cginc not found (guid " + GaiaWindGuid + ") - foliage keeps Gaia's own wind");
        else if (File.ReadAllText(cg).Contains(TreeWindStubMarker)) Debug.Log("[DFMirrorHDRP] tree wind: " + cg + " already the DFMirror stub");
        else
        {
            backup(cg);
            File.WriteAllText(cg, TreeWindStub, new System.Text.UTF8Encoding(false));
            AssetDatabase.ImportAsset(cg, ImportAssetOptions.ForceUpdate);
            Debug.Log("[DFMirrorHDRP] tree wind: " + cg + " -> DFMirror stub (DFMTreeWind.hlsl); foliage graphs reimport");
        }
        // (2) barks next to wind-on foliage -> TreeBark with the foliage's wind values
        var bark = Shader.Find(TreeBarkShader);
        if (!bark || !bark.isSupported) { Debug.LogError("[DFMirrorHDRP] tree wind: shader " + TreeBarkShader + " missing or has errors - barks stay rigid"); return; }
        var src = new Dictionary<Material, Material>();   // bark -> its foliage material
        int conflicts = 0;
        foreach (var p in VegPrefabs())
        {
            var go = AssetDatabase.LoadAssetAtPath<GameObject>(p); if (!go) continue;
            foreach (var r in go.GetComponentsInChildren<Renderer>(true))
            {
                if (r is BillboardRenderer) continue;
                var mats = r.sharedMaterials;
                // the renderer's own needles / leaves decide (same mesh as the bark). Not the branch-tip "Ending" or the sequoia's
                // trunk mushrooms (other wind values), never an impostor card; leaves that do not sway (sequoia, small tree, the
                // bushes' Lit leaves) keep their bark rigid too.
                var leaves = mats.Where(m => m && !VegBarkName.IsMatch(m.name) && TreeLeafName.IsMatch(m.name) && !m.IsKeywordEnabled("_PW_SF_BILLBOARD_ON")).ToList();
                var foliage = leaves.FirstOrDefault(m => IsFoliageGraph(m.shader) && m.IsKeywordEnabled("_PW_SF_WIND_ON"));
                if (!foliage) continue;
                foreach (var m in mats)
                {
                    if (!m || !VegBarkName.IsMatch(m.name) || !m.shader || !(m.shader.name == "HDRP/Lit" || m.shader == bark)) continue;
                    if (src.TryGetValue(m, out var had)) { if (had != foliage && WindKey(had) != WindKey(foliage)) conflicts++; continue; }
                    src[m] = foliage;
                }
            }
        }
        int swapped = 0, updated = 0, reverted = 0;
        AssetDatabase.StartAssetEditing();
        try
        {
            // barks on TreeBark that no longer qualify (rule changed, prefab changed) go back to HDRP/Lit (same properties)
            var lit = Shader.Find("HDRP/Lit");
            foreach (var mp in AssetDatabase.FindAssets("t:Material", new[] { "Assets/_World Assets", "Assets/DFWorld/Shared" }).Select(AssetDatabase.GUIDToAssetPath).Distinct())
            {
                var m = AssetDatabase.LoadAssetAtPath<Material>(mp);
                if (!m || m.shader != bark || src.ContainsKey(m) || !lit) continue;
                int q = m.renderQueue; m.shader = lit; m.renderQueue = q; EditorUtility.SetDirty(m); reverted++;
                Debug.Log($"[DFMirrorHDRP] tree wind: {mp} back to HDRP/Lit (its leaves do not sway)");
            }
            foreach (var kv in src)
            {
                var m = kv.Key; var f = kv.Value; var mp = AssetDatabase.GetAssetPath(m);
                bool swap = m.shader != bark;
                if (!swap && WindKey(m) == WindKey(f)) continue;
                backup(mp);
                if (swap) { int q = m.renderQueue; m.shader = bark; m.renderQueue = q; swapped++; } else updated++;
                foreach (var prop in new[] { "_PW_WindTreeFlex", "_PW_WindTreeWidthHeight", "_PW_WindTreeFrequency" })
                    if (f.HasProperty(prop)) m.SetVector(prop, f.GetVector(prop));
                EditorUtility.SetDirty(m);
                Debug.Log($"[DFMirrorHDRP] tree wind: {mp} -> {TreeBarkShader}, wind from {f.name} ({WindKey(m)})");
            }
        }
        finally { AssetDatabase.StopAssetEditing(); }
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFMirrorHDRP] tree wind: {src.Count} barks next to swaying foliage, {swapped} swapped to {TreeBarkShader}, {updated} wind values updated, {src.Count - swapped - updated} already done, {reverted} back to HDRP/Lit; {conflicts} barks shared by foliage with different wind (first kept) ({(DateTime.Now - t0).TotalSeconds:F0} s)");
    }

    /// <summary>Batch: TreeWindSetup, then compile every vertex / fragment pass of the bark shader and the foliage graph for D3D11
    /// with real materials' keywords (a converted bark, a needle material); errors listed, exit code 1 on any.</summary>
    public static void TreeWindCheck()
    {
        // fresh import first: clears shader messages cached from earlier partial-keyword compiles
        foreach (var sp in new[] { "Assets/DFMirror/Shaders/HDRP/TreeBark.shader", "Assets/_World Assets/Procedural Worlds/Gaia/Shaders/PW General/PW_Foliage_ShaderGraph_HDRP.shadergraph" })
            if (File.Exists(sp)) AssetDatabase.ImportAsset(sp, ImportAssetOptions.ForceUpdate);
        TreeWindSetup();
        AssetDatabase.Refresh();
        int errors = 0, ok = 0;
        void Check(Material m)
        {
            if (!m) return;
            var sd = ShaderUtil.GetShaderData(m.shader);
            // + the shadow-quality multi_compiles the pipeline sets globally (without one, the forward passes stop at #error)
            var kw = m.shaderKeywords.Concat(new[] { "PUNCTUAL_SHADOW_MEDIUM", "DIRECTIONAL_SHADOW_MEDIUM", "AREA_SHADOW_MEDIUM" }).ToArray();
            for (int s = 0; s < sd.SubshaderCount; s++)
            {
                var sub = sd.GetSubshader(s);
                for (int p = 0; p < sub.PassCount; p++)
                {
                    var pass = sub.GetPass(p);
                    if (pass.Name.EndsWith("DXR") || pass.Name == "META") continue;
                    foreach (var st in new[] { UnityEditor.Rendering.ShaderType.Vertex, UnityEditor.Rendering.ShaderType.Fragment })
                    {
                        if (!pass.HasShaderStage(st)) continue;
                        var r = pass.CompileVariant(st, kw, UnityEditor.Rendering.ShaderCompilerPlatform.D3D, BuildTarget.StandaloneWindows64);
                        if (r.Success) { ok++; continue; }
                        errors++;
                        foreach (var msg in r.Messages) if (msg.severity == UnityEditor.Rendering.ShaderCompilerMessageSeverity.Error)
                            Debug.LogError($"[DFMirrorHDRP] tree wind check: {m.shader.name} pass {pass.Name} {st} ({m.name}): {msg.message} {msg.file}:{msg.line}");
                    }
                }
            }
        }
        var barkMats = AssetDatabase.FindAssets("t:Material", new[] { "Assets/_World Assets", "Assets/DFWorld/Shared/Veg" }).Select(AssetDatabase.GUIDToAssetPath)
            .Select(AssetDatabase.LoadAssetAtPath<Material>).Where(m => m && m.shader && m.shader.name == TreeBarkShader).ToList();
        Debug.Log($"[DFMirrorHDRP] tree wind check: {barkMats.Count} materials on {TreeBarkShader}: {string.Join(", ", barkMats.Select(m => m.name).Take(40))}");
        Check(barkMats.FirstOrDefault(m => !m.IsKeywordEnabled("_ALPHATEST_ON")));
        Check(barkMats.FirstOrDefault(m => m.IsKeywordEnabled("_ALPHATEST_ON")));
        var needle = AssetDatabase.FindAssets("PW_Tree_Pine_01_Needles t:Material").Select(AssetDatabase.GUIDToAssetPath).Select(AssetDatabase.LoadAssetAtPath<Material>).FirstOrDefault(m => m && IsFoliageGraph(m.shader));
        Check(needle);
        var bb = AssetDatabase.FindAssets("t:Material", new[] { "Assets/DFWorld/Shared/Veg" }).Select(AssetDatabase.GUIDToAssetPath).Where(p => p.Contains("LOD3"))
            .Select(AssetDatabase.LoadAssetAtPath<Material>).FirstOrDefault(m => m && IsFoliageGraph(m.shader) && m.IsKeywordEnabled("_PW_SF_WIND_ON"));
        Check(bb);
        foreach (var sh in new[] { Shader.Find(TreeBarkShader), needle ? needle.shader : null })
            if (sh) foreach (var msg in ShaderUtil.GetShaderMessages(sh)) if (msg.severity == UnityEditor.Rendering.ShaderCompilerMessageSeverity.Error) Debug.LogWarning($"[DFMirrorHDRP] tree wind check: (editor shader messages, any variant) {sh.name}: {msg.message} {msg.file}:{msg.line}");
        Debug.Log($"[DFMirrorHDRP] tree wind check: {ok} pass stages compiled, {errors} errors (bark {(barkMats.Count > 0 ? barkMats[0].name : "-")}, needle {(needle ? needle.name : "-")}, impostor {(bb ? bb.name : "-")})");
        if (Application.isBatchMode) EditorApplication.Exit(errors > 0 ? 1 : 0);
    }

    static string WindKey(Material m)
    {
        string V(string n) { if (!m.HasProperty(n)) return "-"; var v = m.GetVector(n); return $"{v.x:0.###},{v.y:0.###},{v.z:0.###}"; }
        return $"flex {V("_PW_WindTreeFlex")} wh {V("_PW_WindTreeWidthHeight")} freq {V("_PW_WindTreeFrequency")}";
    }

    /// <summary>Batch: the vegetation link / shader check alone (no changes).</summary>
    public static void VegCheck() { VegLinks(false, _ => { }); }

    /// <summary>FoliageFix + Setup + the editor render test (one batch run).</summary>
    public static void All() { FoliageFix(); Setup(); DFMirrorHdrpRenderTest.Run(); }

    // ---------------------------------------------------------------- HDRP leaf / bark look (2026-10-28)
    // Leaves: Gaia's leaf materials carry smoothness 0.5 (no mask map) - in HDRP that is a white sheen over every needle
    // ("pale, frosty"). Matte leaves: smoothness <= 0.18. Bark: the tinted Shared/Veg bark copies took the foliage tint
    // (green, e.g. PW_Tree_Sequoia_01_Bark_253515 = 0.45, 0.65, 0.27); DFWorldGen's rule is "bark is never tinted": the
    // copies get the Gaia original's colour back. Files are backed up to hdrp_backup_player\foliage first.
    public static void FoliageFix()
    {
        int leaves = 0, barks = 0;
        var gaia = AssetDatabase.FindAssets("t:Material", new[] { "Assets/_World Assets" }).Select(AssetDatabase.GUIDToAssetPath)
            .GroupBy(p => Path.GetFileNameWithoutExtension(p)).ToDictionary(g => g.Key, g => g.First());
        void Backup(string src) { var bk = Path.Combine(DFPaths.WorldTools, "hdrp_backup_player", "foliage", src.Replace('/', '_')); Directory.CreateDirectory(Path.GetDirectoryName(bk)); if (!File.Exists(bk)) File.Copy(src, bk); }
        foreach (var p in AssetDatabase.FindAssets("t:Material", new[] { "Assets/_World Assets", "Assets/DFWorld/Shared/Veg" }).Select(AssetDatabase.GUIDToAssetPath).Distinct())
        {
            var m = AssetDatabase.LoadAssetAtPath<Material>(p); if (!m || !m.shader) continue;
            var n = Path.GetFileNameWithoutExtension(p); var nl = n.ToLowerInvariant();
            bool hd = m.shader.name.StartsWith("HDRP/") || m.shader.name.Contains("Gaia") || m.shader.name.Contains("PW");
            if (!hd || !m.HasProperty("_Smoothness")) continue;
            if ((nl.Contains("leaves") || nl.Contains("leaf") || nl.Contains("needle") || nl.Contains("foliage") || nl.Contains("branch")) && m.GetFloat("_Smoothness") > 0.18f)
            { Backup(p); m.SetFloat("_Smoothness", 0.18f); if (m.HasProperty("_SmoothnessRemapMax")) m.SetFloat("_SmoothnessRemapMax", Mathf.Min(m.GetFloat("_SmoothnessRemapMax"), 0.3f)); EditorUtility.SetDirty(m); leaves++; }
            if (p.StartsWith("Assets/DFWorld/Shared/Veg") && nl.Contains("_bark"))
            {
                var baseName = System.Text.RegularExpressions.Regex.Replace(n, @"(_\d{6})?(_solid)?$", "");
                if (baseName != n && gaia.TryGetValue(baseName, out var gp))
                {
                    var g = AssetDatabase.LoadAssetAtPath<Material>(gp);
                    if (g && g.HasProperty("_BaseColor") && m.GetColor("_BaseColor") != g.GetColor("_BaseColor"))
                    { Backup(p); m.SetColor("_BaseColor", g.GetColor("_BaseColor")); if (m.HasProperty("_Color")) m.SetColor("_Color", g.GetColor("_BaseColor")); EditorUtility.SetDirty(m); barks++; }
                }
            }
        }
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFMirrorHDRP] foliage fix: {leaves} leaf materials matte (smoothness <= 0.18), {barks} tinted bark copies back to the Gaia bark colour");
    }
}
#endif
