// Imports the neutral character JSON written by 64bit\UnityClient\Tools\convert_actors.py into Unity assets:
//   Assets/DFMirror/Characters/<model>/<model>.prefab   (root = actor object, MirrorSkeletonDriver, bone hierarchy in inches,
//                                                         one SkinnedMeshRenderer per .sfam part, shared skeleton)
//   Assets/DFMirror/Characters/<model>/<part>.asset      (Mesh: positions/normals/uv, 2 bone weights, bind poses, submesh/material)
//   Assets/DFMirror/Characters/_Materials/*.mat          (URP Lit, one per texture; hair/beard shaders -> alpha-clipped, two-sided)
//   Assets/DFMirror/Resources/DFMirrorCharacters.asset   (MirrorCharacterLibrary: name -> prefab, the runtime resolver)
// Batch:  Unity.exe -batchmode -quit -projectPath ...\Project -executeMethod DFCharacterImport.ImportAndTest -logFile ...
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;

public static class DFCharacterImport
{
    static string JsonDir => DFPaths.Combine(DFPaths.ToolsOut, "characters");
    const string CharRoot = "Assets/DFMirror/Characters";
    const string TexDir = CharRoot + "/_Textures";
    const string MatDir = CharRoot + "/_Materials";
    const string LibPath = "Assets/DFMirror/Resources/DFMirrorCharacters.asset";
    static string ShotDir => DFPaths.Screenshots;

#pragma warning disable 0649
    [Serializable] class BoneJ { public string name; public int parent; public float[] pos; public float[] rot; }
    [Serializable] class SubJ { public int material; public string texture; public string authored; public string shader; public int[] indices; }
    [Serializable] class PartJ { public string name; public int vertexCount; public float[] positions, normals, uvs, weight0, weight1, weight2, weight3; public int[] bone0, bone1, bone2, bone3; public SubJ[] submeshes; }

    /// <summary>Bone weights from the converter: two influences, or four when the json carries bone2/3 (dire_zombie & co.).</summary>
    static BoneWeight[] Weights(int nv, int[] b0, int[] b1, int[] b2, int[] b3, float[] w0, float[] w1, float[] w2, float[] w3, out bool four)
    {
        four = b2 != null && b2.Length == nv && w2 != null && w2.Length == nv;
        var bw = new BoneWeight[nv];
        for (int i = 0; i < nv; i++)
        {
            bw[i] = new BoneWeight { boneIndex0 = b0[i], weight0 = w0[i], boneIndex1 = b1[i], weight1 = w1[i] };
            if (four) { bw[i].boneIndex2 = b2[i]; bw[i].weight2 = w2[i]; bw[i].boneIndex3 = b3[i]; bw[i].weight3 = w3[i]; }
        }
        return bw;
    }
    [Serializable] class CharJ { public string model, resourceType; public BoneJ[] bones; public PartJ[] parts; public float[] boundsMin, boundsMax; }
#pragma warning restore 0649

    static void EnsureFolder(string path)
    {
        if (AssetDatabase.IsValidFolder(path)) return;
        var parent = Path.GetDirectoryName(path).Replace('\\', '/');
        EnsureFolder(parent);
        AssetDatabase.CreateFolder(parent, Path.GetFileName(path));
    }

    [MenuItem("Darkfall/Mirror/Import characters")]
    public static void ImportAll()
    {
        AssetDatabase.Refresh(ImportAssetOptions.ForceSynchronousImport);
        EnsureFolder(TexDir); EnsureFolder(MatDir); EnsureFolder("Assets/DFMirror/Resources");
        ConfigureTextures();
        PrepareStyles();
        var names = new List<string>(); var prefabs = new List<GameObject>();
        var files = Directory.Exists(JsonDir) ? Directory.GetFiles(JsonDir, "*.json").OrderBy(f => f).ToArray() : new string[0];
        foreach (var f in files)
        {
            try
            {
                var c = JsonUtility.FromJson<CharJ>(File.ReadAllText(f));
                var p = Build(c);
                names.Add(c.model); prefabs.Add(p);
            }
            catch (Exception e) { Debug.LogError($"[DFMirror] IMPORT {Path.GetFileName(f)} failed: {e}"); }
        }
        var lib = AssetDatabase.LoadAssetAtPath<MirrorCharacterLibrary>(LibPath);
        if (!lib) { lib = ScriptableObject.CreateInstance<MirrorCharacterLibrary>(); AssetDatabase.CreateAsset(lib, LibPath); }
        // round 2: lazy library - the asset keeps the names, each prefab gets its own Resources holder (MirrorLazyAsset)
        WriteHolders("c", names, (h, i) => { h.prefab = prefabs[i]; h.entry = null; h.texture = null; });
        lib.names = names.ToArray(); lib.prefabs = new GameObject[0]; lib.lazy = true;
        EditorUtility.SetDirty(lib);
        AssetDatabase.SaveAssets();
        MirrorCharacterLibrary.Reload();
        Debug.Log($"[DFMirror] IMPORT done: {names.Count}/{files.Length} characters -> {LibPath}");
    }

    const string LazyDir = "Assets/DFMirror/Resources/" + MirrorLazyAsset.Root;

    /// <summary>Round 2 lazy libraries: one MirrorLazyAsset per key under Resources/DFMirrorLazy/&lt;sub&gt;/ (created or updated
    /// in place, so GUIDs stay stable); holders whose key is gone are deleted.</summary>
    static void WriteHolders(string sub, IList<string> keys, Action<MirrorLazyAsset, int> fill)
    {
        var sw = System.Diagnostics.Stopwatch.StartNew();
        string dir = $"{LazyDir}/{sub}";
        EnsureFolder(dir);
        var want = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        int created = 0, updated = 0, removed = 0;
        AssetDatabase.StartAssetEditing();
        try
        {
            for (int i = 0; i < keys.Count; i++)
            {
                string file = MirrorLazyAsset.FileName(keys[i]);
                if (!want.Add(file)) { Debug.LogWarning($"[DFMirror] lazy holder name clash: {keys[i]} -> {file}"); continue; }
                string path = $"{dir}/{file}.asset";
                var h = AssetDatabase.LoadAssetAtPath<MirrorLazyAsset>(path);
                bool create = !h;
                if (create) h = ScriptableObject.CreateInstance<MirrorLazyAsset>();
                fill(h, i);
                if (create) { AssetDatabase.CreateAsset(h, path); created++; } else { EditorUtility.SetDirty(h); updated++; }
            }
            foreach (var g in AssetDatabase.FindAssets("t:MirrorLazyAsset", new[] { dir }))
            {
                var path = AssetDatabase.GUIDToAssetPath(g);
                if (!want.Contains(Path.GetFileNameWithoutExtension(path))) { AssetDatabase.DeleteAsset(path); removed++; }
            }
        }
        finally { AssetDatabase.StopAssetEditing(); }
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFMirror] lazy holders {sub}: {keys.Count} ({created} new, {updated} updated, {removed} removed) in {sw.ElapsedMilliseconds} ms");
    }

    static void ConfigureTextures()
    {
        var guids = AssetDatabase.FindAssets("t:Texture2D", new[] { TexDir });
        int changed = 0;
        AssetDatabase.StartAssetEditing();
        try
        {
            foreach (var g in guids)
            {
                var path = AssetDatabase.GUIDToAssetPath(g);
                var ti = AssetImporter.GetAtPath(path) as TextureImporter;
                if (!ti) continue;
                float cutoff = DFMirrorTexturePostprocessor.Cutoff(path); bool cut = cutoff > 0;
                if (ti.maxTextureSize == 1024 && ti.anisoLevel == 4 && ti.mipmapEnabled && ti.sRGBTexture && ti.alphaIsTransparency == cut &&
                    ti.mipMapsPreserveCoverage == cut && (!cut || Mathf.Abs(ti.alphaTestReferenceValue - Mathf.Clamp(cutoff, 0.01f, 0.99f)) < 0.001f) &&
                    ti.textureCompression == TextureImporterCompression.Compressed) continue;
                DFMirrorTexturePostprocessor.Configure(ti, cut, cutoff);
                ti.SaveAndReimport(); changed++;
            }
        }
        finally { AssetDatabase.StopAssetEditing(); }
        Debug.Log($"[DFMirror] IMPORT textures: {guids.Length} ({changed} reconfigured)");
    }

    static readonly Dictionary<string, Material> matCache = new Dictionary<string, Material>();
    // Wave D (2026-10-26): the material follows the Darkfall shader family (MirrorPartLibrary.StyleFor: shader table + the
    // texture's own style from Tools\out\texture_styles.txt). Keys: <tex> opaque, <tex>_cut two-sided clip (hair, sails),
    // <tex>_clip one-sided clip (ckey / armoursharp / fullplate ...), <tex>_metal, <tex>_glow, <tex>_<family> (ActorFx),
    // <tex>_sfx_<shader>[_vc] (MeshSfx submeshes of rigid meshes, e.g. building flames).
    static string StyleSuffix(string style) => style == MirrorPartLibrary.Opaque ? "" : style == MirrorPartLibrary.Cut2 ? "_cut" : style == MirrorPartLibrary.Cut ? "_clip" : "_" + style;

    static Material GetMaterial(string texture, string shader, bool hasColors = false)
    {
        string stem = string.IsNullOrEmpty(texture) ? "" : Path.GetFileNameWithoutExtension(texture).ToLowerInvariant();
        string style = MirrorPartLibrary.StyleFor(stem, shader);
        var info = MirrorPartLibrary.ShaderOf(shader);
        float cutoff = MirrorPartLibrary.CutoffFor(stem, shader);
        bool cut = style == MirrorPartLibrary.Cut || style == MirrorPartLibrary.Cut2;
        string key = (stem == "" ? "untextured" : stem) + (style == MirrorPartLibrary.Sfx
            ? "_sfx_" + Path.GetFileNameWithoutExtension((shader ?? "").Replace('\\', '/')).ToLowerInvariant() + (hasColors ? "_vc" : "")
            : StyleSuffix(style) + (cut && Mathf.Abs(cutoff - 0.5f) > 0.001f ? "_a" + Mathf.RoundToInt(cutoff * 1000) : ""));
        if (matCache.TryGetValue(key, out var m) && m) return m;
        string path = $"{MatDir}/{key}.mat";
        m = AssetDatabase.LoadAssetAtPath<Material>(path);
        var tex = string.IsNullOrEmpty(texture) ? null : AssetDatabase.LoadAssetAtPath<Texture2D>($"{TexDir}/{texture}");
        string shaderName = style == MirrorPartLibrary.Sfx ? "DFMirror/MeshSfx" : MirrorPartLibrary.IsFxStyle(style) ? MirrorPartLibrary.ActorFxShader : MirrorPartLibrary.LitShader;
        bool create = !m;
        if (create) m = new Material(Shader.Find(shaderName));
        else if (m.shader == null || m.shader.name != shaderName) m.shader = Shader.Find(shaderName);
        if (style == MirrorPartLibrary.Sfx)
        {
            // same settings as MirrorPartLibrary.SfxMaterial (runtime path for whole sfx parts)
            m.SetTexture("_BaseMap", tex ? tex : Texture2D.whiteTexture);
            bool alpha = tex && UnityEngine.Experimental.Rendering.GraphicsFormatUtility.HasAlphaChannel(tex.graphicsFormat);
            m.SetFloat("_SrcBlend", (float)BlendMode.SrcAlpha); m.SetFloat("_DstBlend", alpha ? (float)BlendMode.OneMinusSrcAlpha : (float)BlendMode.One);
            m.SetFloat("_FogToBlack", alpha ? 0 : 1); m.SetFloat("_AlphaSrc", hasColors ? info.alphaSrc : 0); m.SetFloat("_HasVColor", hasColors ? 1 : 0);
            m.SetVector("_Scroll", new Vector4(info.scrollU, info.scrollV, 0, 0)); m.SetFloat("_RotY", info.rotY);
            m.SetFloat("_Atlas", info.atlas);
            m.renderQueue = (int)RenderQueue.Transparent;
        }
        else
        {
            var glow = stem == "" ? null : AssetDatabase.LoadAssetAtPath<Texture2D>($"{TexDir}/{stem}_glowmask.png");
            MirrorPartLibrary.ApplyStyle(m, style, tex, glow, info, cutoff);
            if (m.HasProperty("_MainTex")) m.SetTexture("_MainTex", tex);
        }
        if (create) AssetDatabase.CreateAsset(m, path); else EditorUtility.SetDirty(m);
        matCache[key] = m;
        return m;
    }

    static string StylesFile => DFPaths.Combine(DFPaths.ToolsOut, "texture_styles.txt");

    /// <summary>Puts texture_styles.txt + the shader table into the parts library BEFORE any material is made (StyleFor reads
    /// them through the library), creates the per-style template materials, and reloads the runtime caches.</summary>
    static MirrorPartLibrary PrepareStyles()
    {
        EnsureFolder(PartsDir); EnsureFolder("Assets/DFMirror/Resources");
        var lib = AssetDatabase.LoadAssetAtPath<MirrorPartLibrary>(PartsLibPath);
        if (!lib) { lib = ScriptableObject.CreateInstance<MirrorPartLibrary>(); AssetDatabase.CreateAsset(lib, PartsLibPath); }
        var keys = new List<string>(); var vals = new List<string>(); var cuts = new List<float>();
        if (File.Exists(StylesFile))
            foreach (var line in File.ReadAllLines(StylesFile))
            {
                var f = line.Trim().Split('	');
                if (f.Length >= 2)
                {
                    keys.Add(f[0].ToLowerInvariant()); vals.Add(f[1]);
                    cuts.Add(f.Length > 2 && float.TryParse(f[2], System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var c) ? c : 0.5f);
                }
            }
        lib.styleKeys = keys.ToArray(); lib.styleValues = vals.ToArray(); lib.styleCutoffs = cuts.ToArray();
        lib.shaderTable = AssetDatabase.LoadAssetAtPath<TextAsset>("Assets/DFMirror/Resources/DFMirrorShaderTable.txt");
        var tk = new List<string>(); var tm = new List<Material>();
        foreach (var style in MirrorPartLibrary.AllStyles)
        {
            string path = $"{PartsDir}/_template_style_{style}.mat";
            string shaderName = MirrorPartLibrary.IsFxStyle(style) ? MirrorPartLibrary.ActorFxShader : MirrorPartLibrary.LitShader;
            var m = AssetDatabase.LoadAssetAtPath<Material>(path);
            bool create = !m;
            if (create) m = new Material(Shader.Find(shaderName));
            // a white texture (and glow mask) so the template carries the same keywords as real materials of the style
            MirrorPartLibrary.ApplyStyle(m, style, null, null, default);
            if (style == MirrorPartLibrary.Glow) { m.EnableKeyword("_EMISSION"); m.SetColor("_EmissionColor", new Color(0.45f, 0.45f, 0.45f)); }
            if (create) AssetDatabase.CreateAsset(m, path); else EditorUtility.SetDirty(m);
            tk.Add(style); tm.Add(m);
        }
        lib.styleTemplateKeys = tk.ToArray(); lib.styleTemplates = tm.ToArray();
        {
            string path = $"{PartsDir}/_template_fade.mat";
            var m = AssetDatabase.LoadAssetAtPath<Material>(path);
            bool create = !m;
            if (create) m = new Material(Shader.Find(MirrorPartLibrary.LitShader));
            MirrorPartLibrary.ApplyStyle(m, MirrorPartLibrary.Opaque, null, null, default);
            MirrorPartLibrary.MakeLitTransparent(m);
            if (create) AssetDatabase.CreateAsset(m, path); else EditorUtility.SetDirty(m);
            lib.fadeTemplate = m;
        }
        EditorUtility.SetDirty(lib);
        AssetDatabase.SaveAssets();
        MirrorPartLibrary.Reload();
        matCache.Clear();
        Debug.Log($"[DFMirror] styles: {keys.Count} styled textures, {tk.Count} style templates");
        return lib;
    }

    static GameObject Build(CharJ c)
    {
        string dir = $"{CharRoot}/{c.model}";
        EnsureFolder(dir);
        int nb = c.bones.Length;
        var root = new GameObject(c.model);
        var bones = new Transform[nb];
        var refPos = new Vector3[nb]; var refRot = new Quaternion[nb]; var parents = new int[nb];
        for (int i = 0; i < nb; i++)
        {
            var b = c.bones[i];
            bones[i] = new GameObject(b.name).transform;
            parents[i] = i == 0 ? -1 : b.parent;
            refPos[i] = new Vector3(b.pos[0], b.pos[1], b.pos[2]);
            var q = Quaternion.Normalize(new Quaternion(b.rot[0], b.rot[1], b.rot[2], b.rot[3]));
            refRot[i] = i == 0 ? Quaternion.Inverse(q) : q; // SF3DEngine 10326c90: the root uses the inverse authored quaternion
        }
        for (int i = 0; i < nb; i++)
        {
            bones[i].SetParent(i == 0 ? root.transform : bones[parents[i]], false);
        }
        for (int i = 0; i < nb; i++) { bones[i].localPosition = refPos[i]; bones[i].localRotation = refRot[i]; bones[i].localScale = Vector3.one; }

        var drv = root.AddComponent<MirrorSkeletonDriver>();
        drv.model = c.model; drv.bones = bones; drv.parents = parents; drv.refPos = refPos; drv.refRot = refRot;

        foreach (var p in c.parts)
        {
            var go = new GameObject(p.name);
            go.transform.SetParent(root.transform, false);
            int nv = p.vertexCount;
            var mesh = new Mesh { name = p.name };
            if (nv > 65535) mesh.indexFormat = IndexFormat.UInt32;
            var v = new Vector3[nv]; var n = new Vector3[nv]; var uv = new Vector2[nv];
            var bw = Weights(nv, p.bone0, p.bone1, p.bone2, p.bone3, p.weight0, p.weight1, p.weight2, p.weight3, out bool four);
            for (int i = 0; i < nv; i++)
            {
                v[i] = new Vector3(p.positions[3 * i], p.positions[3 * i + 1], p.positions[3 * i + 2]);
                n[i] = new Vector3(p.normals[3 * i], p.normals[3 * i + 1], p.normals[3 * i + 2]).normalized;
                uv[i] = new Vector2(p.uvs[2 * i], p.uvs[2 * i + 1]);
            }
            mesh.vertices = v; mesh.normals = n; mesh.uv = uv; mesh.boneWeights = bw;
            var bind = new Matrix4x4[nb];
            for (int i = 0; i < nb; i++) bind[i] = bones[i].worldToLocalMatrix * go.transform.localToWorldMatrix;
            mesh.bindposes = bind;
            mesh.subMeshCount = p.submeshes.Length;
            var mats = new Material[p.submeshes.Length];
            for (int s = 0; s < p.submeshes.Length; s++)
            {
                mesh.SetTriangles(p.submeshes[s].indices, s, false);
                mats[s] = GetMaterial(p.submeshes[s].texture, p.submeshes[s].shader);
            }
            mesh.RecalculateBounds();
            mesh.RecalculateTangents();
            string meshPath = $"{dir}/{p.name}.asset";
            // (re-import: replace the asset; CopySerialized onto an existing Mesh left it empty)
            if (AssetDatabase.LoadAssetAtPath<Mesh>(meshPath)) AssetDatabase.DeleteAsset(meshPath);
            AssetDatabase.CreateAsset(mesh, meshPath);

            var smr = go.AddComponent<SkinnedMeshRenderer>();
            smr.sharedMesh = mesh; smr.bones = bones; smr.rootBone = bones[0]; smr.sharedMaterials = mats;
            smr.quality = four ? SkinQuality.Bone4 : SkinQuality.Bone2; smr.updateWhenOffscreen = false; smr.skinnedMotionVectors = false;
            smr.shadowCastingMode = ShadowCastingMode.On; smr.receiveShadows = true;
            // bounds in root-bone space (inches), generous for animation
            var toRoot = bones[0].worldToLocalMatrix * go.transform.localToWorldMatrix;
            var bb = new Bounds(toRoot.MultiplyPoint3x4(v[0]), Vector3.zero);
            for (int i = 1; i < nv; i++) bb.Encapsulate(toRoot.MultiplyPoint3x4(v[i]));
            bb.Expand(Mathf.Max(bb.size.x, bb.size.y, bb.size.z) * 0.6f);
            smr.localBounds = bb;
        }
        string prefabPath = $"{dir}/{c.model}.prefab";
        var prefab = PrefabUtility.SaveAsPrefabAsset(root, prefabPath);
        UnityEngine.Object.DestroyImmediate(root);
        return prefab;
    }

    // ---------------------------------------------------------------- headless verification

    internal static MirrorFakeWriter.FakeCharacter Fake(GameObject prefab, double x, double z, float yaw, bool animate, uint kind)
    {
        var d = prefab.GetComponent<MirrorSkeletonDriver>();
        var fc = new MirrorFakeWriter.FakeCharacter { model = d.model, kind = kind, x = x, z = z, yawDegrees = yaw, animate = animate };
        int nb = d.bones.Length;
        fc.refPos = new float[nb * 3]; fc.refRot = new float[nb * 4]; fc.boneNames = new string[nb];
        for (int i = 0; i < nb; i++)
        {
            fc.refPos[3 * i] = d.refPos[i].x; fc.refPos[3 * i + 1] = d.refPos[i].y; fc.refPos[3 * i + 2] = d.refPos[i].z;
            fc.refRot[4 * i] = d.refRot[i].x; fc.refRot[4 * i + 1] = d.refRot[i].y; fc.refRot[4 * i + 2] = d.refRot[i].z; fc.refRot[4 * i + 3] = d.refRot[i].w;
            fc.boneNames[i] = d.bones[i].name;
        }
        return fc;
    }

    public static void ImportAndTest() { ImportAll(); Test(); }
    public static void ImportTestWorld() { ImportAll(); Test(); DFMirrorTools.Test(); }

    [MenuItem("Darkfall/Mirror/Test characters (screenshots)")]
    public static void Test()
    {
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        MirrorCharacterLibrary.Reload();
        var lib = AssetDatabase.LoadAssetAtPath<MirrorCharacterLibrary>(LibPath);
        var byName = new Dictionary<string, GameObject>();
        for (int i = 0; i < lib.names.Length; i++) byName[lib.names[i]] = lib.PrefabAt(i);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        reader.mappingName = DFMirrorTools.TestMapping; // private: the live client owns Local\DF64UnityMirror_v1
        env.Init();
        string[] races = { "hum_m", "hum_f", "alfar_m", "alfar_f", "mirdain_m", "mirdain_f", "mahirim_m", "mahirim_f", "ork_m", "ork_f", "dwarf_m", "dwarf_f" };
        var monsters = lib.names.Where(nm => !races.Contains(nm)).ToArray();
        int fails = 0;
        using (var w = new MirrorFakeWriter(DFMirrorTools.TestMapping))
        {
            w.GroundY = DFMirrorTools.TerrainY;
            w.orbitSeconds = 1e9; // camera fixed at orbit angle 0: at centre + (0, h, -r), looking +Z
            w.centerX = 3060.8; w.centerZ = -1583.1; w.centerY = DFMirrorTools.TerrainY(w.centerX, w.centerZ);
            void Row(IList<string> models, double spacing, float yaw, bool anim, uint kind)
            {
                w.characters.Clear();
                for (int i = 0; i < models.Count; i++)
                    if (byName.TryGetValue(models[i], out var p))
                        w.characters.Add(Fake(p, w.centerX + (i - (models.Count - 1) / 2.0) * spacing, w.centerZ, yaw, anim, kind));
            }
            var shots = new List<(string name, Action setup, double r, double h, double look, double t)>
            {
                ("c01_races_yaw0", () => Row(races, 1.3, 0, false, 2), 10, 1.6, 1.0, 0),
                ("c02_races_yaw180", () => Row(races, 1.3, 180, false, 2), 10, 1.6, 1.0, 0),
                ("c03_races_yaw90", () => Row(races, 1.3, 90, false, 2), 10, 1.6, 1.0, 0),
                ("c04_races_anim", () => Row(races, 1.3, 0, true, 2), 10, 1.6, 1.0, 0.5),
                ("c05_monsters_goblins", () => Row(new[] { "goblin_fighter", "goblin_shaman", "goblin_king", "hobgoblin", "ork_soldier", "human_man_at_arms" }, 1.5, 0, false, 3), 6, 1.5, 0.9, 0),
                ("c06_monsters_big", () => Row(new[] { "skeleton_warrior", "troll", "ogre", "minotaur", "bear_brown" }, 2.6, 0, false, 3), 9, 2.2, 1.4, 0),
                ("c06b_monsters_beasts", () => Row(new[] { "wolf", "horse", "spider_giant", "centaur_warrior", "zombie_01" }, 2.6, 0, false, 3), 9, 2.2, 1.0, 0),
                ("c07_closeup", () => Row(new[] { "hum_m", "alfar_f", "goblin_fighter", "dwarf_m" }, 1.1, 0, true, 2), 4.2, 1.5, 0.95, 0.3),
                ("c08_closeup_yaw90", () => Row(new[] { "hum_m", "alfar_f", "goblin_fighter", "dwarf_m" }, 1.1, 90, true, 2), 4.2, 1.5, 0.95, 0.3),
                ("c09_closeup_face", () => Row(new[] { "hum_f", "ork_m", "mahirim_m" }, 0.9, 0, false, 2), 2.2, 1.6, 1.45, 0),
            };
            foreach (var s in shots)
            {
                s.setup();
                w.radius = s.r; w.height = s.h; w.lookHeight = s.look;
                w.WriteFrame(s.t, 11f, 0, 0, 0, -1, 0);
                if (!reader.Poll(true)) { Debug.LogError("[DFMirror] CHARTEST no frame for " + s.name); fails++; continue; }
                cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader);
                var file = Path.Combine(ShotDir, $"mirror_{s.name}.png");
                DFMirrorTools.Render(cam.GetComponent<Camera>(), file, out _, out _);
                // geometric checks on the skinned result
                var rootGo = GameObject.Find("Mirror Actors");
                var lines = new List<string>(); int skinned = 0;
                foreach (Transform a in rootGo.transform)
                {
                    if (!a.gameObject.activeSelf) continue;
                    var drv = a.GetComponent<MirrorSkeletonDriver>();
                    if (!drv) continue;
                    skinned++;
                    // CPU skinning exactly like Unity's: world = sum_w bone.localToWorld * bindpose * v
                    var lo = Vector3.one * 1e9f; var hi = -lo;
                    foreach (var smr in a.GetComponentsInChildren<SkinnedMeshRenderer>())
                    {
                        var mesh = smr.sharedMesh; var bp = mesh.bindposes; var bw = mesh.boneWeights; var vs = mesh.vertices; var bt = smr.bones;
                        var skin = new Matrix4x4[bt.Length];
                        for (int k = 0; k < bt.Length; k++) skin[k] = bt[k].localToWorldMatrix * bp[k];
                        for (int k = 0; k < vs.Length; k++)
                        {
                            var wt = bw[k];
                            var wv = skin[wt.boneIndex0].MultiplyPoint3x4(vs[k]) * wt.weight0 + skin[wt.boneIndex1].MultiplyPoint3x4(vs[k]) * wt.weight1;
                            lo = Vector3.Min(lo, wv); hi = Vector3.Max(hi, wv);
                        }
                    }
                    float ground = (float)DFMirrorTools.TerrainY(a.position.x, a.position.z);
                    var ctr = (lo + hi) * 0.5f;
                    float hgt = hi.y - lo.y, feet = lo.y - ground, off = new Vector2(ctr.x - a.position.x, ctr.z - a.position.z).magnitude;
                    bool race = races.Contains(drv.model);
                    bool ok = drv.framesApplied > 0 && (race ? hgt > 1.3f && hgt < 2.4f : hgt > 0.3f && hgt < 9f) && feet > -0.2f && feet < 0.3f && off < 1.5f && (hi - lo).x < 9f && (hi - lo).z < 9f;
                    if (!ok) fails++;
                    lines.Add($"{drv.model}: h {hgt:F2} feet {feet:+0.00;-0.00} size {(hi - lo).x:F2}x{(hi - lo).z:F2} off {off:F2} applied {drv.framesApplied} rej {drv.framesRejected}{(ok ? "" : " FAIL")}");
                }
                Debug.Log($"[DFMirror] CHARTEST {s.name}: {skinned} skinned actors | " + string.Join(" | ", lines));
            }
        }
        actors.Clear();
        Debug.Log($"[DFMirror] CHARTEST done, {fails} failures");
    }

    // ---------------------------------------------------------------- v1.1 parts (equipment / hair / weapons)
    // Tools\convert_actors.py --parts-standard | --parts NAME... | --parts-missing FILE  ->  Tools\out\parts\<key>.json
    // ImportParts -> Assets/DFMirror/Parts/<key>.asset meshes (skinned: bone weights + bind poses baked from the part's own
    // reference skeleton with the same root-inverse rule as the prefabs; rigid: metres), default materials (shared with the
    // characters, _Materials), and Resources/DFMirrorParts.asset (MirrorPartLibrary: meshes + every _Textures texture).
    static string PartsJsonDir => DFPaths.Combine(DFPaths.ToolsOut, "parts");
    static string OutfitsJson => DFPaths.Combine(DFPaths.ToolsOut, "outfits.json");
    const string PartsDir = "Assets/DFMirror/Parts";
    const string PartsLibPath = "Assets/DFMirror/Resources/DFMirrorParts.asset";

#pragma warning disable 0649
    [Serializable] class PartFileJ { public string key, name; public bool skinned; public int vertexCount, materialCount; public BoneJ[] bones; public float[] positions, normals, uvs, weight0, weight1, weight2, weight3, colors; public int[] bone0, bone1, bone2, bone3; public SubJ[] submeshes; }
    [Serializable] class TexJ { public int material; public string name; }
    [Serializable] class OutfitPartJ { public string mesh, item, attachPoint, shader; public int partIndex, bone; public bool attached; public float[] t, r; public TexJ[] textures; }
    [Serializable] class OutfitJ { public string model, name; public OutfitPartJ[] parts; }
    [Serializable] class OutfitsJ { public OutfitJ[] outfits; }
#pragma warning restore 0649

    static Material SfxTemplate()
    {
        const string path = "Assets/DFMirror/Resources/DFMirrorSfxMesh.mat";
        var m = AssetDatabase.LoadAssetAtPath<Material>(path);
        if (m) return m;
        m = new Material(Shader.Find("DFMirror/MeshSfx")) { name = "DFMirrorSfxMesh" };
        AssetDatabase.CreateAsset(m, path);
        return m;
    }

    static Material Template(bool cut)
    {
        string path = $"{PartsDir}/_template_{(cut ? "cutout" : "opaque")}.mat";
        var m = AssetDatabase.LoadAssetAtPath<Material>(path);
        bool create = !m;
        if (create) m = new Material(Shader.Find(MirrorHd.Lit));
        m.SetColor("_BaseColor", Color.white); m.SetFloat("_Smoothness", 0.18f); m.SetFloat("_Metallic", 0f); m.SetFloat("_EnvironmentReflections", 0f);
        if (cut)
        {
            m.SetFloat("_AlphaClip", 1); m.SetFloat("_Cutoff", 0.5f); m.EnableKeyword("_ALPHATEST_ON");
            m.SetFloat("_Cull", (float)CullMode.Off); m.SetOverrideTag("RenderType", "TransparentCutout"); m.renderQueue = (int)RenderQueue.AlphaTest;
        }
        m.enableInstancing = true;
        if (create) AssetDatabase.CreateAsset(m, path); else EditorUtility.SetDirty(m);
        return m;
    }

    [MenuItem("Darkfall/Mirror/Import equipment parts")]
    public static void ImportParts()
    {
        var sw = System.Diagnostics.Stopwatch.StartNew();
        AssetDatabase.Refresh(ImportAssetOptions.ForceSynchronousImport);
        EnsureFolder(PartsDir); EnsureFolder(MatDir); EnsureFolder("Assets/DFMirror/Resources");
        ConfigureTextures();
        PrepareStyles();
        var entries = new List<MirrorPartLibrary.Entry>();
        var files = Directory.Exists(PartsJsonDir) ? Directory.GetFiles(PartsJsonDir, "*.json").OrderBy(f => f).ToArray() : new string[0];
        int built = 0, reused = 0, failed = 0;
        var newMeshes = new List<(Mesh mesh, string path)>();
        foreach (var f in files)
        {
            try
            {
                var p = JsonUtility.FromJson<PartFileJ>(File.ReadAllText(f));
                if (string.IsNullOrEmpty(p.key)) continue;
                string meshPath = $"{PartsDir}/{p.key}.asset";
                var e = new MirrorPartLibrary.Entry { key = p.key, skinned = p.skinned, boneCount = p.skinned && p.bones != null ? p.bones.Length : 0 };
                if (p.skinned && p.bones != null) { e.boneNames = p.bones.Select(b => b.name).ToArray(); e.boneParents = p.bones.Select((b, i) => i == 0 ? -1 : b.parent).ToArray(); }
                e.materialIndex = p.submeshes.Select(s => s.material).ToArray();
                bool vcol = p.colors != null && p.colors.Length == p.vertexCount * 4;
                e.materials = p.submeshes.Select(s => GetMaterial(s.texture, s.shader, vcol)).ToArray();
                e.textureNames = p.submeshes.Select(s => string.IsNullOrEmpty(s.texture) ? "" : Path.GetFileNameWithoutExtension(s.texture).ToLowerInvariant()).ToArray();
                e.shader = p.submeshes.Select(s => s.shader).FirstOrDefault(x => !string.IsNullOrEmpty(x)) ?? "";
                e.hasColors = p.colors != null && p.colors.Length == p.vertexCount * 4;
                var existing = AssetDatabase.LoadAssetAtPath<Mesh>(meshPath);
                bool fresh = existing && File.GetLastWriteTimeUtc(meshPath) >= File.GetLastWriteTimeUtc(f) && existing.vertexCount == p.vertexCount;
                Mesh mesh; Bounds bounds;
                if (fresh) { mesh = existing; reused++; bounds = SkinBounds(p, null); }
                else
                {
                    mesh = BuildPartMesh(p, out bounds);
                    if (existing) AssetDatabase.DeleteAsset(meshPath);
                    newMeshes.Add((mesh, meshPath)); built++;
                }
                e.mesh = mesh; e.localBounds = bounds;
                entries.Add(e);
            }
            catch (Exception ex) { failed++; Debug.LogError($"[DFMirror] PARTS {Path.GetFileName(f)} failed: {ex.Message}"); }
        }
        AssetDatabase.StartAssetEditing();
        try { foreach (var (mesh, path) in newMeshes) AssetDatabase.CreateAsset(mesh, path); }
        finally { AssetDatabase.StopAssetEditing(); }
        AssetDatabase.SaveAssets();
        // re-bind freshly created meshes (CreateAsset keeps the same object, but be safe across the asset-editing batch)
        foreach (var e in entries) if (!e.mesh) e.mesh = AssetDatabase.LoadAssetAtPath<Mesh>($"{PartsDir}/{e.key}.asset");
        var texKeys = new List<string>(); var texs = new List<Texture2D>();
        foreach (var g in AssetDatabase.FindAssets("t:Texture2D", new[] { TexDir }))
        {
            var path = AssetDatabase.GUIDToAssetPath(g);
            var t = AssetDatabase.LoadAssetAtPath<Texture2D>(path);
            if (t) { texKeys.Add(Path.GetFileNameWithoutExtension(path).ToLowerInvariant()); texs.Add(t); }
        }
        var lib = AssetDatabase.LoadAssetAtPath<MirrorPartLibrary>(PartsLibPath);
        if (!lib) { lib = ScriptableObject.CreateInstance<MirrorPartLibrary>(); AssetDatabase.CreateAsset(lib, PartsLibPath); }
        // round 2: lazy library - index only; one Resources holder per part and per texture (MirrorLazyAsset)
        WriteHolders("p", entries.Select(e => e.key).ToList(), (h, i) => { h.entry = entries[i]; h.prefab = null; h.texture = null; });
        WriteHolders("t", texKeys, (h, i) => { h.texture = texs[i]; h.prefab = null; h.entry = null; });
        lib.entries = new MirrorPartLibrary.Entry[0]; lib.entryKeys = entries.Select(e => e.key).ToArray(); lib.lazy = true;
        lib.textureKeys = texKeys.ToArray(); lib.textures = new Texture2D[0];
        lib.opaqueTemplate = Template(false); lib.cutoutTemplate = Template(true);
        lib.sfxTemplate = SfxTemplate();
        lib.shaderTable = AssetDatabase.LoadAssetAtPath<TextAsset>("Assets/DFMirror/Resources/DFMirrorShaderTable.txt");
        EditorUtility.SetDirty(lib);
        AssetDatabase.SaveAssets();
        MirrorPartLibrary.Reload();
        Debug.Log($"[DFMirror] PARTS import done: {entries.Count} parts ({built} built, {reused} reused, {failed} failed, {entries.Count(x => x.skinned)} skinned), {texs.Count} textures -> {PartsLibPath} in {sw.Elapsed.TotalSeconds:F0} s");
    }

    // Reference skeleton of a skinned part, exactly as DFCharacterImport.Build lays out the prefab bones (root inverse).
    static Transform[] RefSkeleton(BoneJ[] bj, out GameObject root)
    {
        root = new GameObject("_partref");
        int nb = bj.Length; var bones = new Transform[nb];
        for (int i = 0; i < nb; i++) bones[i] = new GameObject(bj[i].name).transform;
        for (int i = 0; i < nb; i++) bones[i].SetParent(i == 0 ? root.transform : bones[bj[i].parent], false);
        for (int i = 0; i < nb; i++)
        {
            var q = Quaternion.Normalize(new Quaternion(bj[i].rot[0], bj[i].rot[1], bj[i].rot[2], bj[i].rot[3]));
            bones[i].localPosition = new Vector3(bj[i].pos[0], bj[i].pos[1], bj[i].pos[2]);
            bones[i].localRotation = i == 0 ? Quaternion.Inverse(q) : q; bones[i].localScale = Vector3.one;
        }
        return bones;
    }

    static Bounds SkinBounds(PartFileJ p, Transform[] bonesOrNull)
    {
        if (!p.skinned || p.bones == null || p.bones.Length == 0) return default;
        GameObject root = null;
        var bones = bonesOrNull ?? RefSkeleton(p.bones, out root);
        var toRoot = bones[0].worldToLocalMatrix;
        var bb = new Bounds(toRoot.MultiplyPoint3x4(new Vector3(p.positions[0], p.positions[1], p.positions[2])), Vector3.zero);
        for (int i = 1; i < p.vertexCount; i++) bb.Encapsulate(toRoot.MultiplyPoint3x4(new Vector3(p.positions[3 * i], p.positions[3 * i + 1], p.positions[3 * i + 2])));
        bb.Expand(Mathf.Max(bb.size.x, bb.size.y, bb.size.z) * 0.6f);
        if (root) UnityEngine.Object.DestroyImmediate(root);
        return bb;
    }

    static Mesh BuildPartMesh(PartFileJ p, out Bounds bounds)
    {
        int nv = p.vertexCount;
        var mesh = new Mesh { name = p.key };
        if (nv > 65535) mesh.indexFormat = IndexFormat.UInt32;
        var v = new Vector3[nv]; var n = new Vector3[nv]; var uv = new Vector2[nv];
        for (int i = 0; i < nv; i++)
        {
            v[i] = new Vector3(p.positions[3 * i], p.positions[3 * i + 1], p.positions[3 * i + 2]);
            var nn = new Vector3(p.normals[3 * i], p.normals[3 * i + 1], p.normals[3 * i + 2]);
            n[i] = nn.sqrMagnitude > 1e-12f ? nn.normalized : Vector3.up;
            uv[i] = new Vector2(p.uvs[2 * i], p.uvs[2 * i + 1]);
        }
        mesh.vertices = v; mesh.normals = n; mesh.uv = uv;
        if (p.colors != null && p.colors.Length == nv * 4) // sfx meshes: the D3DCOLOR the sfx_* shaders take their alpha from
        {
            var c = new Color[nv];
            for (int i = 0; i < nv; i++) c[i] = new Color(p.colors[4 * i], p.colors[4 * i + 1], p.colors[4 * i + 2], p.colors[4 * i + 3]);
            mesh.colors = c;
        }
        bounds = default;
        if (p.skinned)
        {
            mesh.boneWeights = Weights(nv, p.bone0, p.bone1, p.bone2, p.bone3, p.weight0, p.weight1, p.weight2, p.weight3, out _);
            var bones = RefSkeleton(p.bones, out var root);
            var bind = new Matrix4x4[bones.Length];
            for (int i = 0; i < bones.Length; i++) bind[i] = bones[i].worldToLocalMatrix * root.transform.localToWorldMatrix;
            mesh.bindposes = bind;
            bounds = SkinBounds(p, bones);
            UnityEngine.Object.DestroyImmediate(root);
        }
        mesh.subMeshCount = p.submeshes.Length;
        for (int s = 0; s < p.submeshes.Length; s++) mesh.SetTriangles(p.submeshes[s].indices, s, false);
        mesh.RecalculateBounds();
        mesh.RecalculateTangents();
        return mesh;
    }

    static Quaternion YawPitchRoll(float rx, float ry, float rz)
    {
        // VisualSystem attach offset law (D3DXQuaternionRotationYawPitchRoll(yaw=ry, pitch=rx, roll=rz)), as the native writer
        float x = rx * .5f, y = ry * .5f, z = rz * .5f;
        float sx = Mathf.Sin(x), cx = Mathf.Cos(x), sy = Mathf.Sin(y), cy = Mathf.Cos(y), sz = Mathf.Sin(z), cz = Mathf.Cos(z);
        return Quaternion.Normalize(new Quaternion(cy * sx * cz + sy * cx * sz, sy * cx * cz - cy * sx * sz, cy * cx * sz - sy * sx * cz, cy * cx * cz + sy * sx * sz));
    }

    /// <summary>The parts the client would publish for an outfit (MirrorPartState, actor fields filled by the fake writer).</summary>
    static List<MirrorPartState> OutfitParts(OutfitJ o, ulong attachedBase)
    {
        var list = new List<MirrorPartState>(); const float inch = 1 / 0.0254f;
        for (int i = 0; i < o.parts.Length; i++)
        {
            var p = o.parts[i];
            var q = new MirrorPartState { meshName = "mesh/" + p.mesh, shaderName = p.shader, materialCount = 1, qw = 1, sx = 1, sy = 1, sz = 1 };
            if (p.attached)
            {
                var r = YawPitchRoll(p.r[0], p.r[1], p.r[2]);
                q.sourceObjectId = attachedBase + (ulong)i; q.partIndex = 0; q.attachBone = p.bone;
                q.flags = MirrorProtocol.PartVisible | MirrorProtocol.PartAttachedObject | MirrorProtocol.PartBoneAttached;
                q.px = p.t[0] * inch; q.py = p.t[1] * inch; q.pz = p.t[2] * inch; q.qx = r.x; q.qy = r.y; q.qz = r.z; q.qw = r.w; q.sx = q.sy = q.sz = inch;
            }
            else { q.partIndex = (uint)p.partIndex; q.attachBone = -1; q.flags = MirrorProtocol.PartVisible | MirrorProtocol.PartSkinned; }
            if (p.textures != null) foreach (var t in p.textures) q.AddTexture((uint)t.material, t.name);
            list.Add(q);
        }
        return list;
    }

    /// <summary>Round 2 (chars): the test outfit parts (Tools/out/outfits.json, convert_actors.py --outfits) of a race and set
    /// ("banded" / "plate"), as the client would publish them; empty when the outfit is absent.</summary>
    public static List<MirrorPartState> OutfitPartsFor(string model, string set, ulong attachedBase)
    {
        if (!File.Exists(OutfitsJson)) return new List<MirrorPartState>();
        var o = JsonUtility.FromJson<OutfitsJ>(File.ReadAllText(OutfitsJson)).outfits.FirstOrDefault(x => x.model == model && x.name == set);
        return o != null ? OutfitParts(o, attachedBase) : new List<MirrorPartState>();
    }

    public static void ImportPartsAndTest() { ImportParts(); TestParts(); }
    /// <summary>Batch: parts import + equipment captures + the environment captures (storm shadows) in one session.</summary>
    public static void PartsAll() { ImportParts(); TestParts(); DFMirrorTools.Test(); }

    [MenuItem("Darkfall/Mirror/Test equipment parts (screenshots)")]
    public static void TestParts()
    {
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        MirrorCharacterLibrary.Reload(); MirrorPartLibrary.Reload();
        var lib = AssetDatabase.LoadAssetAtPath<MirrorCharacterLibrary>(LibPath);
        var byName = new Dictionary<string, GameObject>();
        for (int i = 0; i < lib.names.Length; i++) byName[lib.names[i]] = lib.PrefabAt(i);
        var outfits = JsonUtility.FromJson<OutfitsJ>(File.ReadAllText(OutfitsJson)).outfits;
        OutfitJ Outfit(string model, string set) => outfits.FirstOrDefault(o => o.model == model && o.name == set);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        reader.mappingName = DFMirrorTools.TestMapping; // private: the live client owns Local\DF64UnityMirror_v1
        env.Init();
        string[] races = { "hum_m", "hum_f", "alfar_m", "alfar_f", "mirdain_m", "mirdain_f", "mahirim_m", "mahirim_f", "ork_m", "ork_f", "dwarf_m", "dwarf_f" };
        int fails = 0;
        using (var w = new MirrorFakeWriter(DFMirrorTools.TestMapping))
        {
            w.GroundY = DFMirrorTools.TerrainY;
            w.orbitSeconds = 1e9;
            w.centerX = 3060.8; w.centerZ = -1583.1; w.centerY = DFMirrorTools.TerrainY(w.centerX, w.centerZ);
            void Row(IList<string> models, string set, double spacing, float yaw, bool anim)
            {
                w.characters.Clear();
                for (int i = 0; i < models.Count; i++)
                {
                    if (!byName.TryGetValue(models[i], out var p)) continue;
                    var fc = Fake(p, w.centerX + (i - (models.Count - 1) / 2.0) * spacing, w.centerZ, yaw, anim, 2);
                    var o = Outfit(models[i], set);
                    if (o != null) fc.parts.AddRange(OutfitParts(o, 70000 + (ulong)i * 100));
                    w.characters.Add(fc);
                }
            }
            var shots = new List<(string name, Action setup, double r, double h, double look, double t)>
            {
                ("p01_races_banded", () => Row(races, "banded", 1.3, 0, false), 10, 1.6, 1.0, 0),
                ("p02_races_plate", () => Row(races, "plate", 1.3, 0, false), 10, 1.6, 1.0, 0),
                ("p03_races_banded_back", () => Row(races, "banded", 1.3, 180, false), 10, 1.6, 1.0, 0),
                ("p04_closeup_banded", () => Row(new[] { "hum_m", "alfar_f", "mahirim_m", "dwarf_m" }, "banded", 1.1, 0, true), 4.2, 1.5, 0.95, 0.3),
                ("p05_closeup_side", () => Row(new[] { "hum_m", "alfar_f", "mahirim_m", "dwarf_m" }, "banded", 1.1, 90, true), 4.2, 1.5, 0.95, 0.3),
                ("p06_closeup_plate", () => Row(new[] { "hum_f", "ork_m", "mirdain_m" }, "plate", 1.1, 25, false), 3.2, 1.5, 1.0, 0),
                ("p07_closeup_heads", () => Row(new[] { "hum_m", "ork_m", "dwarf_m" }, "banded", 0.9, 0, false), 2.2, 1.6, 1.45, 0),
            };
            foreach (var s in shots)
            {
                s.setup();
                w.radius = s.r; w.height = s.h; w.lookHeight = s.look;
                w.WriteFrame(s.t, 11f, 0, 0, 0, -1, 0);
                if (!reader.Poll(true)) { Debug.LogError("[DFMirror] PARTTEST no frame for " + s.name); fails++; continue; }
                cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader);
                var file = Path.Combine(ShotDir, $"mirror_{s.name}.png");
                DFMirrorTools.Render(cam.GetComponent<Camera>(), file, out _, out _);
                var rootGo = GameObject.Find("Mirror Actors");
                var lines = new List<string>(); int dressed = 0, items = 0;
                foreach (Transform a in rootGo.transform)
                {
                    if (!a.gameObject.activeSelf) continue;
                    var drv = a.GetComponent<MirrorSkeletonDriver>(); var ps = a.GetComponent<MirrorPartSet>();
                    if (!drv) { items++; continue; }
                    if (!ps) { fails++; lines.Add($"{drv.model}: NO PART SET FAIL"); continue; }
                    dressed++;
                    int expected = w.characters.FirstOrDefault(c => c.model == drv.model)?.parts.Count ?? 0;
                    // geometry: the hair / helmet near the head bone, the weapon near the right palm, base body hidden
                    Transform head = drv.bones.FirstOrDefault(b => b.name.EndsWith("Head")), palm = drv.bones.FirstOrDefault(b => b.name.EndsWith("RArmPalm"));
                    string geo = "";
                    bool ok = ps.PartsShown == expected;
                    foreach (Transform part in a.GetComponentsInChildren<Transform>())
                    {
                        if (!part.name.StartsWith("part ")) continue;
                        var mr = part.GetComponent<MeshRenderer>(); if (!mr) continue;
                        var c = mr.bounds.center; string k = part.name.Substring(5);
                        Transform near = k.Contains("hair") || k.Contains("helmet") || k.Contains("chin") || k.Contains("beard") ? head : k.Contains("sword") ? palm : null;
                        if (!near) continue;
                        float d = Vector3.Distance(c, near.position), size = mr.bounds.size.magnitude;
                        bool good = d < (k.Contains("sword") ? 0.75f : 0.25f) && size > 0.01f && size < 2.5f;
                        if (!good) ok = false;
                        geo += $" {k}@{near.name.Substring(near.name.Length - 4)} d={d:F2} size={size:F2}{(good ? "" : "!")}";
                    }
                    int baseOn = a.GetComponentsInChildren<SkinnedMeshRenderer>().Count(r => r.enabled && !r.name.StartsWith("part "));
                    if (baseOn != 0) ok = false;
                    if (!ok) fails++;
                    lines.Add($"{drv.model}: parts {ps.PartsShown}/{expected} baseOn {baseOn}{geo}{(ok ? "" : " FAIL")}");
                }
                Debug.Log($"[DFMirror] PARTTEST {s.name}: {dressed} dressed, {items} item actors | " + string.Join(" | ", lines));
            }
        }
        actors.Clear();
        Debug.Log($"[DFMirror] PARTTEST done, {fails} failures");
    }
}
