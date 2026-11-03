// Audit3 W4-A / L5-01 (2026-10-27, game chat): Darkfall dungeon level pages as Unity scenes for the mirror player.
// Darkfall dungeons are ordinary streamed level pages (<tile>_dungeon<n>.lvl, ~2 km under the surface tile, no terrain);
// the world chat's tile export (64bit\UnityClient\World\Tools\export.py) keeps only terrain pages, so the mirror had no dungeon
// to show (mirror-only = void + UI). This tool is DFMirror-owned and never writes into Assets/DFWorld or 64bit\UnityClient\World:
//   1. Tools\dungeons\export_dungeons.py (copy of the world exporter's mesh / texture writers) ->
//      Tools\out\dungeons\<PAGE>\placements.csv + meta.json, _shared\meshes\*.obj, _shared\textures\*.png
//   2. -executeMethod DFMirrorDungeons.Build [-dfDungeons N23_DUNGEON1,...] ->
//      Assets/DFMirror/Dungeons/Shared/{Textures,Materials,Meshes}  (only meshes the world chat has no prefab for)
//      Assets/DFMirror/Dungeons/Scenes/<PAGE>.unity                  (plain MeshFilter/MeshRenderer objects in Darkfall world
//                                                                     coordinates, no colliders, + MirrorTileInfo = pre-stripped)
//      Assets/DFMirror/Resources/DFMirrorDungeons.txt                (registry: scene, sphere centre, radius - MirrorWorldStreamer)
//   Meshes the world already has (Assets/DFWorld/DF/Prefabs/<mesh>.prefab) are REFERENCED (mesh + materials read from the prefab).
//   Skipped: mist_* planes (Darkfall draws them with an animated water-wave sfx shader; as Unity water they were solid sheets).
// DFMirrorWorld.Setup / Build add every scene of the registry to the build list.
// 2026-10-31 HDRP character creator: the creator page zz_charcreator.lvl goes the same way (Tools\dungeons\export_creator.py =
// export_dungeons.py zz_charcreator + the page's own terrain), built by -executeMethod DFMirrorDungeons.BuildCreator into
// Assets/DFMirror/Creator/ZZ_CHARCREATOR.unity (props + a Unity Terrain from the page's TIN with the world's TL_DF_* ground layers
// + MirrorCreatorStage, the studio light / fog rig) and Resources/DFMirrorCreator.txt. It is never a dungeon (Build skips it):
// MirrorWorldStreamer loads it only while the client's header bit7 says the eye is in the creator page.
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.SceneManagement;

public static class DFMirrorDungeons
{
    public static string ExportRoot => DFPaths.Combine(DFPaths.ToolsOut, "dungeons");
    const string Root = "Assets/DFMirror/Dungeons";
    const string Shared = Root + "/Shared";
    public const string SceneDir = Root + "/Scenes";
    public const string RegistryPath = "Assets/DFMirror/Resources/DFMirrorDungeons.txt";
    const string WorldPrefabs = "Assets/DFWorld/DF/Prefabs";
    const string WorldWater = "Assets/DFWorld/Shared/DF_GaiaWater.mat";
    static string DFShaderXml => DFPaths.Combine(DFPaths.Game32, "data", "dev", "dfdata", "xml", "shader");
    static string DFShaderTeq => DFPaths.Combine(DFPaths.Game32, "data", "dev", "dfdata", "xml-files", "shaders");

    static string Arg(string name)
    {
        var a = Environment.GetCommandLineArgs();
        for (int i = 0; i + 1 < a.Length; i++) if (a[i] == name) return a[i + 1];
        return null;
    }
    static float F(string s) => float.Parse(s, CultureInfo.InvariantCulture);

    /// <summary>Scene asset paths of every dungeon in the registry that exists (for the build list).</summary>
    public static string[] ScenePaths() => RegistryScenes(RegistryPath, SceneDir);

    public const string CreatorPage = "ZZ_CHARCREATOR";
    public const string CreatorSceneDir = "Assets/DFMirror/Creator";
    public const string CreatorRegistryPath = "Assets/DFMirror/Resources/DFMirrorCreator.txt";
    /// <summary>The creator scene (0 or 1 path) for the build list.</summary>
    public static string[] CreatorScenePaths() => RegistryScenes(CreatorRegistryPath, CreatorSceneDir);

    static string[] RegistryScenes(string registry, string dir)
    {
        if (!File.Exists(registry)) return new string[0];
        return File.ReadAllLines(registry).Where(l => l.Length > 0 && l[0] != '#').Select(l => $"{dir}/{l.Split(' ')[0]}.unity").Where(File.Exists).ToArray();
    }

    [Serializable] class Meta { public string page, scene; public float[] center; public float radius; public int objects; }
    [Serializable] class MatInfo { public string texture, shader; public bool alpha, water; }

    struct Placement { public string source, mesh, shader; public Vector3 pos; public Quaternion rot; }

    static List<Placement> ReadPlacements(string csv)
    {
        var outp = new List<Placement>();
        foreach (var line in File.ReadAllLines(csv).Skip(1))
        {
            var f = line.Split(',');
            if (f.Length < 12) continue;
            outp.Add(new Placement
            {
                source = f[0], mesh = f[1], shader = f[11],
                pos = new Vector3(F(f[3]), F(f[4]), F(f[5])),
                rot = new Quaternion(F(f[6]), F(f[7]), F(f[8]), F(f[9])),
            });
        }
        return outp;
    }

    [MenuItem("Darkfall/Mirror/Dungeons: build scenes")]
    public static void Build()
    {
        var only = Arg("-dfDungeons");
        var set = only == null ? null : new HashSet<string>(only.Split(',').Select(x => x.Trim().ToUpperInvariant()));
        if (set != null) set.Remove(CreatorPage);
        BuildPages(set, SceneDir, RegistryPath, false);
    }

    [MenuItem("Darkfall/Mirror/Creator: build scene")]
    public static void BuildCreator()
    {
        if (!File.Exists(Path.Combine(ExportRoot, CreatorPage, "meta.json"))) throw new Exception("no creator export - run Tools\\dungeons\\export_creator.py");
        BuildPages(new HashSet<string> { CreatorPage }, CreatorSceneDir, CreatorRegistryPath, true);
    }

    static void BuildPages(HashSet<string> set, string sceneDir, string registryPath, bool creator)
    {
        var t0 = DateTime.Now;
        if (!Directory.Exists(ExportRoot)) throw new Exception("no dungeon export - run Tools\\dungeons\\export_dungeons.py");
        foreach (var d in new[] { Root, Shared, Shared + "/Textures", Shared + "/Materials", Shared + "/Meshes", sceneDir }) Directory.CreateDirectory(d);
        var pages = Directory.GetDirectories(ExportRoot).Select(Path.GetFileName).Where(n => !n.StartsWith("_") && File.Exists(Path.Combine(ExportRoot, n, "meta.json")))
            .Where(n => creator || n.ToUpperInvariant() != CreatorPage)   // the creator page is never a dungeon
            .Where(n => set == null || set.Contains(n.ToUpperInvariant())).OrderBy(n => n).ToList();
        // 1. textures of the meshes this tool owns
        var placements = pages.ToDictionary(p => p, p => ReadPlacements(Path.Combine(ExportRoot, p, "placements.csv")));
        var mine = new HashSet<string>(placements.Values.SelectMany(x => x).Where(p => p.source == "mirror" && !Skip(p.mesh)).Select(p => p.mesh));
        var matInfo = new Dictionary<string, MatInfo>();
        foreach (var m in mine)
        {
            var mj = Path.Combine(ExportRoot, "_shared", "meshes", m + ".mat.json");
            if (!File.Exists(mj)) continue;
            foreach (var kv in ParseMatJson(File.ReadAllText(mj))) matInfo[kv.Key] = kv.Value;
        }
        bool copied = false;
        foreach (var tex in matInfo.Values.Select(v => v.texture).Where(t => !string.IsNullOrEmpty(t)).Distinct())
        {
            var from = Path.Combine(ExportRoot, "_shared", "textures", tex); var to = Path.Combine(Shared, "Textures", tex);
            if (File.Exists(from) && !File.Exists(to)) { File.Copy(from, to); copied = true; }
        }
        if (copied) AssetDatabase.Refresh();
        // 2. materials + meshes
        var mats = new Dictionary<string, Material>();
        foreach (var kv in matInfo) mats[kv.Key] = MakeMaterial(kv.Key, kv.Value);
        var meshes = new Dictionary<string, (Mesh mesh, Material[] mats)>();
        foreach (var m in mine) { var r = MakeMesh(m, mats); if (r.mesh) meshes[m] = r; }
        AssetDatabase.SaveAssets();
        // 3. one scene per page
        var registry = new List<string> { "# scene centreX centreY centreZ radius objects  (DFMirrorDungeons." + (creator ? "BuildCreator " : "Build ") + DateTime.Now.ToString("yyyy-MM-dd HH:mm") + ")" };
        if (set != null && File.Exists(registryPath))   // partial rebuild keeps the other entries
            registry.AddRange(File.ReadAllLines(registryPath).Where(l => l.Length > 0 && l[0] != '#' && !set.Contains(l.Split(' ')[0])));
        var worldCache = new Dictionary<string, (Mesh, Material[])>();
        int totalObjs = 0, totalSkipped = 0;
        foreach (var page in pages)
        {
            var meta = JsonUtility.FromJson<Meta>(File.ReadAllText(Path.Combine(ExportRoot, page, "meta.json")));
            var scene = EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
            var root = new GameObject((creator ? "DFMirror creator " : "DFMirror dungeon ") + page);
            int n = 0, skipped = 0;
            var parents = new Dictionary<string, Transform>();
            foreach (var p in placements[page])
            {
                if (Skip(p.mesh)) { skipped++; continue; }
                if (creator && DFMirrorCreatorSet.Clears(p.pos, p.mesh)) { skipped++; continue; }   // pass 2: the set replaces them
                (Mesh mesh, Material[] mm) src;
                if (p.source == "world")
                {
                    if (!worldCache.TryGetValue(p.mesh, out src))
                    {
                        var pf = AssetDatabase.LoadAssetAtPath<GameObject>($"{WorldPrefabs}/{p.mesh}.prefab");
                        var mf = pf ? pf.GetComponent<MeshFilter>() : null; var mr = pf ? pf.GetComponent<MeshRenderer>() : null;
                        src = mf && mr && mf.sharedMesh ? (mf.sharedMesh, mr.sharedMaterials) : ((Mesh)null, (Material[])null);
                        worldCache[p.mesh] = src;
                    }
                }
                else if (!meshes.TryGetValue(p.mesh, out src)) src = ((Mesh)null, (Material[])null);
                if (!src.mesh) { skipped++; continue; }
                if (!parents.TryGetValue(p.source, out var parent))
                {
                    parent = new GameObject(p.source == "world" ? "Darkfall models (world chat prefabs)" : "Darkfall models (dungeon export)").transform;
                    parent.SetParent(root.transform, false); parents[p.source] = parent;
                }
                var go = new GameObject(p.mesh);
                go.transform.SetParent(parent, false);
                go.transform.SetPositionAndRotation(p.pos, p.rot);
                go.AddComponent<MeshFilter>().sharedMesh = src.mesh;
                var r = go.AddComponent<MeshRenderer>(); r.sharedMaterials = src.mm;
                r.shadowCastingMode = ShadowCastingMode.On; r.receiveShadows = true;
                n++;
            }
            var info = root.AddComponent<MirrorTileInfo>();
            info.terrains = new Terrain[0]; info.strippedColliders = 0; info.strippedObjects = 0;
            if (creator)
            {
                var terrain = DFMirrorCreatorBuild.Terrain(Path.Combine(ExportRoot, page, "terrain"), sceneDir, page.ToUpperInvariant(), root.transform);
                if (terrain) info.terrains = new[] { terrain };
                DFMirrorCreatorSet.Build(root.transform, sceneDir);
                root.AddComponent<MirrorCreatorStage>();
            }
            var path = $"{sceneDir}/{page.ToUpperInvariant()}.unity";
            EditorSceneManager.SaveScene(scene, path);
            registry.Add(string.Format(CultureInfo.InvariantCulture, "{0} {1:F2} {2:F2} {3:F2} {4:F2} {5}", page.ToUpperInvariant(), meta.center[0], meta.center[1], meta.center[2], meta.radius, n));
            totalObjs += n; totalSkipped += skipped;
            Debug.Log($"[DFMirror] dungeon {page}: {n} objects, {skipped} skipped, centre ({meta.center[0]:F0},{meta.center[1]:F0},{meta.center[2]:F0}) r {meta.radius:F0} -> {path}");
        }
        File.WriteAllText(registryPath, string.Join("\n", registry) + "\n");
        AssetDatabase.ImportAsset(registryPath);
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFMirror] {(creator ? "CREATOR" : "DUNGEONS")} built: {pages.Count} scenes, {totalObjs} objects ({totalSkipped} skipped), {meshes.Count} meshes / {mats.Count} materials owned by DFMirror, {(DateTime.Now - t0).TotalMinutes:F1} min");
    }

    static bool Skip(string mesh) => mesh.StartsWith("mist_", StringComparison.OrdinalIgnoreCase);

    // tiny parser for {"name": {"texture": "x.png"|null, "shader": "...", "alpha": bool, "water": bool}, ...}
    static Dictionary<string, MatInfo> ParseMatJson(string json)
    {
        var outp = new Dictionary<string, MatInfo>();
        foreach (Match m in Regex.Matches(json, "\"([^\"]+)\":\\s*\\{([^}]*)\\}"))
        {
            var body = m.Groups[2].Value;
            string S(string k) { var x = Regex.Match(body, "\"" + k + "\":\\s*\"([^\"]*)\""); return x.Success ? x.Groups[1].Value : null; }
            bool B(string k) => Regex.IsMatch(body, "\"" + k + "\":\\s*true");
            outp[m.Groups[1].Value] = new MatInfo { texture = S("texture"), shader = S("shader") ?? "", alpha = B("alpha"), water = B("water") };
        }
        return outp;
    }

    static readonly Dictionary<string, bool> alphaTestCache = new Dictionary<string, bool>();
    // copy of DFWorldGen.DarkfallAlphaTest: Darkfall cuts holes only where the shader's technique has AlphaTestEnable = true
    static bool DarkfallAlphaTest(string shaderXml)
    {
        shaderXml = shaderXml.ToLowerInvariant();
        if (alphaTestCache.TryGetValue(shaderXml, out var hit)) return hit;
        bool test = true;
        var xml = Directory.Exists(DFShaderXml) ? Directory.GetFiles(DFShaderXml).FirstOrDefault(f => Path.GetFileName(f).ToLowerInvariant() == shaderXml) : null;
        if (xml != null)
        {
            var teq = Regex.Match(File.ReadAllText(xml), @"Value=""([^""]+\.teq)""", RegexOptions.IgnoreCase);
            var teqPath = teq.Success ? Directory.GetFiles(DFShaderTeq).FirstOrDefault(f => Path.GetFileName(f).ToLowerInvariant() == teq.Groups[1].Value.ToLowerInvariant()) : null;
            if (teqPath != null) test = Regex.IsMatch(File.ReadAllText(teqPath), @"AlphaTestEnable\s*=\s*true", RegexOptions.IgnoreCase);
        }
        return alphaTestCache[shaderXml] = test;
    }

    static Material MakeMaterial(string name, MatInfo info)
    {
        var shader = (info.shader ?? "").ToLowerInvariant(); var tex = info.texture ?? "";
        if (info.water)
        {
            var w = AssetDatabase.LoadAssetAtPath<Material>(WorldWater);   // the world chat's lake / river material (read only)
            if (w) return w;
        }
        var path = $"{Shared}/Materials/{name}.mat";
        var m = AssetDatabase.LoadAssetAtPath<Material>(path);
        bool create = m == null;
        if (create) m = new Material(Shader.Find(MirrorHd.Lit));
        var t = tex.Length > 0 ? AssetDatabase.LoadAssetAtPath<Texture2D>($"{Shared}/Textures/{tex}") : null;
        if (t) { m.SetTexture("_BaseMap", t); m.SetTexture("_MainTex", t); }
        m.SetFloat("_Smoothness", 0.15f);
        var imp = t ? AssetImporter.GetAtPath(AssetDatabase.GetAssetPath(t)) as TextureImporter : null;
        bool texAlpha = imp != null && imp.DoesSourceTextureHaveAlpha();
        if (shader.Contains("textureanim_16f") && t)
        {
            m.SetTextureScale("_BaseMap", new Vector2(0.25f, 0.25f)); m.SetTextureScale("_EmissionMap", new Vector2(0.25f, 0.25f));
            m.SetTexture("_EmissionMap", t); m.SetColor("_EmissionColor", new Color(0.55f, 0.4f, 0.22f)); m.EnableKeyword("_EMISSION");
            m.SetColor("_BaseColor", new Color(0.35f, 0.3f, 0.25f));
        }
        if ((shader.Contains("lava") || shader.Contains("magma") || tex.Contains("lava") || tex.Contains("magma")) && t)
        {
            m.SetTexture("_EmissionMap", t); m.SetColor("_EmissionColor", new Color(1.6f, 0.5f, 0.12f)); m.EnableKeyword("_EMISSION");
            m.SetColor("_BaseColor", new Color(0.5f, 0.2f, 0.08f)); m.SetFloat("_Smoothness", 0.4f);
        }
        if (shader.Contains("transparent") && texAlpha)
        {
            // decals / webs / blood markings: alpha blended, no depth write
            m.SetFloat("_Surface", 1); m.SetFloat("_Blend", 0); m.SetFloat("_ZWrite", 0); m.SetFloat("_Cull", 0);
            m.SetFloat("_SrcBlend", (float)BlendMode.SrcAlpha); m.SetFloat("_DstBlend", (float)BlendMode.OneMinusSrcAlpha);
            m.EnableKeyword("_SURFACE_TYPE_TRANSPARENT"); m.renderQueue = (int)RenderQueue.Transparent; m.SetOverrideTag("RenderType", "Transparent");
        }
        else if (info.alpha && texAlpha && DarkfallAlphaTest(shader))
        {
            m.SetFloat("_AlphaClip", 1); m.SetFloat("_Cutoff", 0.5f); m.EnableKeyword("_ALPHATEST_ON"); m.SetFloat("_Cull", 0);
            m.renderQueue = (int)RenderQueue.AlphaTest;
        }
        else if (info.alpha && texAlpha)
        {
            m.SetFloat("_SmoothnessTextureChannel", 1); m.EnableKeyword("_SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A");
            m.SetFloat("_Smoothness", 0.6f); m.SetFloat("_Metallic", 0f);
        }
        if (create) AssetDatabase.CreateAsset(m, path); else EditorUtility.SetDirty(m);
        return m;
    }

    // copy of DFWorldGen.MeshPrefab's OBJ reader (OBJ = -X + flipped winding; undone here), stored as a mesh asset only
    static (Mesh mesh, Material[] mats) MakeMesh(string name, Dictionary<string, Material> mats)
    {
        var objPath = Path.Combine(ExportRoot, "_shared", "meshes", name + ".obj");
        if (!File.Exists(objPath)) return (null, null);
        var meshPath = $"{Shared}/Meshes/{name}.asset";
        var v = new List<Vector3>(); var vt = new List<Vector2>(); var vn = new List<Vector3>();
        var subs = new List<List<int>>(); var subMats = new List<string>();
        foreach (var line in File.ReadLines(objPath))
        {
            if (line.StartsWith("v ")) { var s = line.Split(' '); v.Add(new Vector3(-F(s[1]), F(s[2]), F(s[3]))); }
            else if (line.StartsWith("vt ")) { var s = line.Split(' '); vt.Add(new Vector2(F(s[1]), F(s[2]))); }
            else if (line.StartsWith("vn ")) { var s = line.Split(' '); vn.Add(new Vector3(-F(s[1]), F(s[2]), F(s[3]))); }
            else if (line.StartsWith("usemtl ")) { subMats.Add(line.Substring(7).Trim()); subs.Add(new List<int>()); }
            else if (line.StartsWith("f "))
            {
                var s = line.Split(' ');
                int a = int.Parse(s[1].Split('/')[0]) - 1, b = int.Parse(s[2].Split('/')[0]) - 1, c = int.Parse(s[3].Split('/')[0]) - 1;
                subs[subs.Count - 1].Add(a); subs[subs.Count - 1].Add(c); subs[subs.Count - 1].Add(b);
            }
        }
        if (v.Count == 0 || subs.Count == 0) return (null, null);
        var mesh = AssetDatabase.LoadAssetAtPath<Mesh>(meshPath);
        bool create = mesh == null;
        if (create) mesh = new Mesh(); else mesh.Clear();
        mesh.name = name; mesh.indexFormat = v.Count > 65000 ? IndexFormat.UInt32 : IndexFormat.UInt16;
        mesh.SetVertices(v);
        if (vt.Count == v.Count) mesh.SetUVs(0, vt);
        mesh.subMeshCount = subs.Count;
        for (int i = 0; i < subs.Count; i++) mesh.SetTriangles(subs[i], i);
        if (vn.Count == v.Count) mesh.SetNormals(vn); else mesh.RecalculateNormals();
        mesh.RecalculateBounds(); mesh.RecalculateTangents();
        if (create) AssetDatabase.CreateAsset(mesh, meshPath); else EditorUtility.SetDirty(mesh);
        return (mesh, subMats.Select(n => mats.TryGetValue(n, out var m) ? m : null).ToArray());
    }
}
