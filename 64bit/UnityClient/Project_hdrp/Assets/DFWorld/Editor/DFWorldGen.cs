// Darkfall Infinite -> Unity world generator.
// Builds one scene per tile from 64bit\UnityClient\World\Export\<TILE> (written by Tools\export.py):
// exact Darkfall terrain heights, Gaia ground layers from the Darkfall splats, Gaia trees / bushes / stones at
// Darkfall's placements, Darkfall's own building + prop meshes, Gaia water, sky, light, post, plus procedural detail.
// Menu: Darkfall > Build S18 (or Build tiles...).  Batch:
//   Unity.exe -batchmode -quit -projectPath 64bit\UnityClient\Project -executeMethod DFWorldGen.Batch -dfTiles S18,T18 [-dfShots]
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;

public static class DFWorldGen
{
    public static string ExportRoot => DFPaths.WorldExport;
    public static string ShotRoot => DFPaths.WorldScreenshots;
    const string AssetRoot = "Assets/DFWorld";
    static readonly CultureInfo CI = CultureInfo.InvariantCulture;

    // ---------- Darkfall -> Gaia replacement rules (first keyword match wins; edit freely, then re-run) ----------
    // Ground: Darkfall terrain material name keyword -> Gaia ground texture set (…_D diffuse, …_N normal), tile size m.
    static readonly (string key, string gaia, float tile)[] GroundRules = {
        ("grass_normal", "PWT_Grass_01", 12), ("grass_yellow", "PW_Grass_Mountain_02", 12), ("grass_autumn", "PW_Grass_Mountain_03", 12),
        ("grass_highlands", "PW_Grass_Mountain_01", 12), ("grass_jungle", "PWT_Grass_02", 12), ("forestfloor", "PWT_Ground_Forest_01_Heavy_Leaves", 10),
        ("snow", "PW_SnowCover", 12), // before "dirt": "snow_dirty" contains "dirt" and must stay snow, not forest floor
        ("dirt", "PW_Forest_Floor_Dense", 10), ("wasteland", "PWT_Dirt_01", 10), ("cropfield", "PWT_Dirt_01", 8), ("burned", "PW_Forest_Floor_Dense_Dark", 10),
        ("swamp", "PW_Ground_Forest_Sequia_02", 10), ("pebbles", "PWT_Stone_Riverbed_01", 6), ("sea_bottom", "PWT_Stone_Riverbed_01", 8),
        ("sand", "Sand_01_Dif|Sand_01_Nor", 8), ("stone_tiles", "Cobbles_Dif|Cobbles_Nor", 4), ("rock_dark", "PW_Stone_Grey_02_Cliff_Moss", 7),
        ("rock", "PW_Stone_Grey_01_Cliff", 7), ("lava", "PW_Stone_Grey_01_Cliff", 8), ("central", "PWT_Dirt_01", 10), // smaller rock tiling = less vertical smear on cliffs
    };
    // Reusable Gaia prefab sets (the per-plant leaf-colour tint handles season/biome colour, so these match SHAPE).
    static readonly string[] SPRUCE_HERO = { "PW_Tree_Spruce_07_Hero", "PW_Tree_Pine_03_Hero", "PW_Tree_Pine_02_Hero", "PW_Tree_Pine_02 Long" };
    static readonly string[] PINE_TALL = { "PW_Tree_Pine_01_Long", "PW_Tree_Pine_01_Hero", "PW_Tree_Pine_03_Hero" };
    static readonly string[] SPRUCE = { "PW_Tree_Spruce_01", "PW_Tree_Spruce_04", "PW_Tree_Spruce_06", "PW_Tree_Spruce_02" };
    static readonly string[] SPRUCE_SMALL = { "PW_Tree_Spruce_01", "PW_Tree_Spruce_04", "PW_Tree_Small_01" };
    static readonly string[] SEQUOIA = { "PW_Tree_Sequoia_01", "PW_Tree_Sequoia_02" };
    static readonly string[] OAK_BIG = { "PW_Tree_Oak_01", "PW_Tree_Oak_02", "PW_Tree_Oak_03" };
    static readonly string[] OAK = { "PW_Tree_Oak_01", "PW_Tree_Oak_02", "PW_Tree_Maple_01", "PW_Tree_Maple_02" };
    static readonly string[] BIRCH = { "PW_Tree_Birch_01", "PW_Tree_Birch_02", "PW_Tree_Maple_01" };
    static readonly string[] MAPLE = { "PW_Tree_Maple_01", "PW_Tree_Maple_02" };
    static readonly string[] SMALLTREE = { "PW_Tree_Small_01", "PW_Tree_Small_02", "PW_Tree_Oak_Small_01", "PW_Tree_Maple_Small_01" };
    static readonly string[] DEAD = { "PW_Tree_Dead_01", "PW_Tree_Dead_03", "PW_Tree_Dead_04", "PW_Tree_Dead_05", "PW_Tree_Dead_06" };
    static readonly string[] DEAD_SMALL = { "PW_Tree_Dead_02_01", "PW_Tree_Dead_02_04", "PW_Tree_Dead_02_02" };
    static readonly string[] DEAD_MOSS = { "PW_Tree_Dead_02", "PW_Tree_Dead_02_03", "PW_Tree_Dead_02_05" };
    static readonly string[] STUMP = { "PW_Tree_Stump_01", "PW_Tree_Stump_03", "PW_Tree_Stump_05" };

    // Darkfall tree family (first keyword in the mesh name wins) -> Gaia prefabs. Specific families before generic.
    static readonly (string key, string[] prefabs)[] TreeRules = {
        // conifers (pines / spruce) and frozen conifers
        ("pines_large", SPRUCE_HERO), ("pines_common_tall", PINE_TALL), ("pines_tall", PINE_TALL),
        ("pines_winter", SPRUCE), ("pines_small", SPRUCE_SMALL), ("pines", SPRUCE),
        ("frozen2", SPRUCE_HERO), ("frozen", SPRUCE_SMALL), ("ice_tree", SPRUCE_HERO),
        // palms, jungle giants and other tall columnar trees (sequoia = bare trunk + top canopy)
        ("palm02", SEQUOIA), ("palm01", SMALLTREE),
        ("jungle_tall", SEQUOIA), ("jungle_canopy", SEQUOIA), ("jungle_trunk", SEQUOIA),
        ("jungle_forest", SEQUOIA), ("jungle_bush", SMALLTREE), ("jungle", SEQUOIA),
        ("leafes_great", SEQUOIA),
        // dead / bare / burned / swamp / dark-elf
        ("dead_forest", DEAD), ("dead_a", DEAD_SMALL), ("burned", DEAD_SMALL), ("burning", DEAD),
        ("cactus", DEAD_SMALL), ("watchers", DEAD), ("wasteland", DEAD),
        ("swamp", DEAD_MOSS), ("alfar", OAK_BIG), ("dead", DEAD),
        // broadleaf by family
        ("acer", MAPLE), ("almond", SMALLTREE), ("fruit", SMALLTREE),
        ("mirdains_forest_large", OAK_BIG), ("mirdains_forest", OAK), ("mirdains", BIRCH),
        ("birch", BIRCH), ("central_large", OAK_BIG), ("central", OAK),
        ("leafes_tall2", OAK_BIG), ("leafes_big2", OAK_BIG), ("leafes_big", OAK_BIG),
        ("leafes_long", OAK), ("leafes_short2", SMALLTREE), ("leafes", OAK),
        ("leaves_forest_fall", MAPLE), ("leaves_forest", OAK), ("leaves_normal", SMALLTREE),
        ("autumn", MAPLE), ("lantern", SMALLTREE), ("base", STUMP), ("stump", STUMP),
        // big Darkfall bushes rerouted here, then generic leafy, then catch-all
        ("lea_small_", SMALLTREE), ("lea", OAK), ("", OAK),
    };
    static readonly (string key, string[] prefabs)[] BushRules = {
        ("bush_grass", new[] { "PW_Plant_Fern_Realistic_01", "PW_Plant_Fern_Realistic_02", "PW_Plant_Fern_01" }),
        ("leaves_small", new[] { "PW_Plant_Fern_01", "PW_Plant_Fern_02", "PW_Plant_Bush_02" }),
        ("pines", new[] { "PW_Plant_Bush_03", "PW_Plant_Bush_04", "PW_Plants_Bushes_02" }),
        ("thorn", new[] { "PW_Plant_Bush_05", "PW_Plant_Bush_06" }),
        ("dead", new[] { "PW_Plant_Bush_05", "PW_Plant_Bush_06" }),
        ("fall", new[] { "PW_Plants_Berry_Bushes_03", "PW_Plants_Berry_Bushes_04", "PW_Plant_Bush_02" }),
        ("autumn", new[] { "PW_Plants_Berry_Bushes_03", "PW_Plants_Berry_Bushes_04" }),
        ("", new[] { "PW_Plant_Bush_01", "PW_Plant_Bush_02", "PW_Plant_Bush_03", "PW_Plant_Bush_04", "PW_Plants_Bushes_02" }),
    };
    // Rocks (no leaf tint; chosen so the stone's own colour / moss fits the biome, plus a colour tint below).
    static readonly string[] STONE_GREY = { "PW_Stone_02", "PW_Stone_03", "PW_Stone_04", "PW_Stone_05", "PW_Stone_06" };
    static readonly string[] STONE_CLEAN = { "PW_Stone_Granite_03", "PW_Stone_Granite_03_01", "PW_Stone_04", "PW_Stone_05" };
    static readonly string[] STONE_MOSS = { "PW_Stone_02_Moss", "PW_Stone_Granite_03_Moss", "PW_Stone_01_ Moss", "PW_Stone_Granite_03_02_Moss" };
    static readonly string[] STONE_DARK = { "PW_Stone_02", "PW_Stone_06", "PW_Stone_02_Moss" };
    static readonly (string key, string[] prefabs)[] RockRules = {
        ("snow", STONE_CLEAN), ("desert", STONE_CLEAN), ("wasteland", STONE_CLEAN),
        ("obsidian", STONE_DARK), ("magma", STONE_DARK), ("alfar", STONE_DARK),
        ("sharp", STONE_DARK), ("cliff", STONE_CLEAN), ("moss", STONE_MOSS),
        ("dark", STONE_GREY), ("grey", STONE_GREY), ("lined", STONE_GREY), ("", STONE_GREY),
    };

    // Procedural decoration (no Darkfall counterpart): forest-floor props scattered off roads / footprints / cliffs.
    static readonly string[] FernPrefabs = { "PW_Plant_Fern_Realistic_01", "PW_Plant_Fern_Realistic_02", "PW_Plant_Fern_Realistic_03", "PW_Plant_Fern_01", "PW_Plant_Fern_02" };
    static readonly string[] FlowerPrefabs = { "PW_Flower_Cluster_02", "PW_Flower_Cluster_05", "PW_Plants_Flower_Field_01", "PW_Plants_Flower_Field_02" };
    static readonly string[] SmallBushPrefabs = { "PW_Plants_Bushes_02", "PW_Plants_Berry_Bushes_04", "PW_Plant_Bush_02" };
    static readonly string[] LogPrefabs = { "PW_Tree_Log_01_01", "PW_Tree_Log_02", "PW_Tree_Stump_01", "PW_Tree_Stump_03", "PW_Tree_Stump_05" };
    static readonly string[] RiverRockPrefabs = { "PW_Stone_03", "PW_Stone_05", "PW_Stone_06", "PW_Stone_02_Moss" };
    // polish 2026-10-28: forest-floor dressing (clustered): mushrooms, pebbles, twigs (Gaia logs at stick size)
    static readonly string[] MushroomPrefabs = { "PW_Plant_Mushroom_01", "PW_Plant_Mushroom_02", "PW_Plant_Mushroom_03", "PW_Plant_Mushroom_04", "PW_Plant_Mushroom_05", "PW_Plant_Mushroom_06", "PW_Plant_Mushroom_07", "PW_Plant_Mushroom_08" };
    static readonly string[] PebblePrefabs = { "PW_Stone_03", "PW_Stone_05", "PW_Stone_06", "PW_Stone_01_ Moss", "PW_Stone_02_Moss" };
    static readonly string[] TwigPrefabs = { "PW_Tree_Log_01_01", "PW_Tree_Log_02" };
    // Per-tree colour shift (polish): every Gaia tree / bush picks one of three leaf tints around Darkfall's colour by its
    // guid (one quantum of VegKey's 0.05 grid: yellower-lighter / as is / cooler-darker), so stands don't look cloned.
    // PrepareShared creates the same variants (shared assets, one GUID).
    static Color ShiftLeaf(Color c, uint guid)
    {
        if (c.maxColorComponent <= 0) return c;
        switch (Hash(guid ^ 0x5bd1e995u) % 3)
        {
            case 1: return new Color(Mathf.Clamp01(c.r + 0.05f), Mathf.Clamp01(c.g + 0.05f), c.b);
            case 2: return new Color(Mathf.Clamp01(c.r - 0.05f), c.g, Mathf.Clamp01(c.b + 0.05f));
            default: return c;
        }
    }
    // Darkfall root props (burrows_prop_roots_*): repeated dressing, but their placement / shape is the game's collision,
    // so only the colour varies - two tinted material copies picked by guid (no scale / rotation / mesh swap).
    static bool IsRootProp(string mesh) => mesh.StartsWith("burrows_prop_roots", StringComparison.OrdinalIgnoreCase);
    static GameObject RootTint(GameObject prefab, int k)
    {
        if (prefab == null || k == 0) return prefab;
        var path = $"{DFShared}/Prefabs/{prefab.name}_tint{k}.prefab";
        var existing = AssetDatabase.LoadAssetAtPath<GameObject>(path); if (existing != null) return existing;
        var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab);
        PrefabUtility.UnpackPrefabInstance(go, PrefabUnpackMode.Completely, InteractionMode.AutomatedAction);
        var f = k == 1 ? new Color(1.08f, 1.04f, 0.94f) : new Color(0.86f, 0.9f, 0.88f);
        foreach (var r in go.GetComponentsInChildren<Renderer>())
        {
            var mats = r.sharedMaterials;
            for (int i = 0; i < mats.Length; i++)
            {
                var m = mats[i]; if (m == null) continue;
                var mp = $"{DFShared}/Materials/{m.name}_tint{k}.mat";
                var tm = AssetDatabase.LoadAssetAtPath<Material>(mp);
                if (tm == null)
                {
                    tm = new Material(m);
                    foreach (var p in new[] { "_BaseColor", "_Color" }) if (tm.HasProperty(p)) { var c = tm.GetColor(p); tm.SetColor(p, new Color(c.r * f.r, c.g * f.g, c.b * f.b, c.a)); }
                    AssetDatabase.CreateAsset(tm, mp);
                }
                mats[i] = tm;
            }
            r.sharedMaterials = mats;
        }
        var saved = PrefabUtility.SaveAsPrefabAsset(go, path); UnityEngine.Object.DestroyImmediate(go);
        return saved;
    }
    static int RootTintIndex(uint guid) => (int)(Hash(guid ^ 0x27d4eb2fu) % 3);
    static readonly (string tex, float w, float h)[] GrassDetails = {
        ("PW_Grass_Patch_01", 1.0f, 0.9f), ("PW_Grass_Patch_02", 1.0f, 0.8f), ("PW_Grass_Dactylis_Glomerata", 0.8f, 1.1f),
        ("PW_Grass_Phleum_Pratense", 0.7f, 1.0f), ("PW_Grass_White_Flower_01", 0.6f, 0.6f), ("PW_Grass_Yellow_Flower_01", 0.6f, 0.6f), ("PW_Grass_Blue_Flower", 0.6f, 0.6f),
    };
    const string WaterMaterialPath = "Assets/_World Assets/Procedural Worlds/Gaia/Water/Content Resources/Material/Gaia Ocean.mat";
    const string TerrainMaterialPath = "Assets/_World Assets/Procedural Worlds/Gaia/Lighting/Content Resources/Materials/Pipeline Terrain Material UP.mat";
    const string SkyHdrPath = "Assets/_World Assets/Procedural Worlds/Gaia/Lighting/Content Resources/Skyboxes/GaiaSampleDay.hdr";
    const string PostProfilePath = "Assets/_World Assets/Procedural Worlds/Gaia/Lighting/Content Resources/Universal Pipeline/Default Profiles/URP Global Post Processing Profile.asset";

    public static IEnumerable<string> AllReplacementPrefabNames() =>
        TreeRules.Concat(BushRules).Concat(RockRules).SelectMany(r => r.prefabs)
            .Concat(FernPrefabs).Concat(FlowerPrefabs).Concat(LogPrefabs).Concat(RiverRockPrefabs).Concat(SmallBushPrefabs).Distinct();
    public static GameObject FindPrefab(string name) => Prefab(name);

    [Serializable] public class Layer { public int id; public string name; public string file; public float share; public float[] mean_rgb; }
    [Serializable] public class Meta { public string tile; public float origin_x, origin_z, size, corner_x, corner_z, min_height, max_height, sea_level; public int resolution; public bool cavern, ocean; public Layer[] layers; }
    class Placement { public string cat, mesh; public int type; public Vector3 pos; public Quaternion rot; public Vector3 bmin, bmax; public uint guid; public Color color; }

    [MenuItem("Darkfall/Build S18")] static void MenuS18() { Build(new[] { "S18" }, true); }
    [MenuItem("Darkfall/Build S18 + neighbours (R18 T18 S17 S19)")] static void MenuS18N() { Build(new[] { "S18", "R18", "T18", "S17", "S19" }, false); }
    [MenuItem("Darkfall/Re-stitch area scene (no rebuild)")] static void MenuArea() { BuildArea(new[] { "S18", "R18", "T18", "S17", "S19" }, false); }
    [MenuItem("Darkfall/Render screenshots of open scene")] static void MenuShots() { Screenshots(EditorSceneManager.GetActiveScene().name); }

    public static void Batch()
    {
        var args = Environment.GetCommandLineArgs();
        string tiles = "S18"; bool shots = false; worldMode = args.Contains("-dfWorldMode"); // world mode: leave build settings alone
        for (int i = 0; i < args.Length; i++) { if (args[i] == "-dfTiles" && i + 1 < args.Length) tiles = args[i + 1]; if (args[i] == "-dfShots") shots = true; }
        Build(tiles.Split(',').Select(t => t.Trim().ToUpperInvariant()).Where(t => t.Length > 0).ToArray(), shots);
    }

    // Whole world: every exported tile (Export\<TILE>\meta.json), resumable: a tile whose scene is newer than its
    // export is skipped. -dfWorldWorker k -dfWorldWorkers n builds every n-th tile starting at k (parallel copies).
    // Progress: 64bit\UnityClient\World\Logs\world_build_<k>.txt
    public static void BatchWorld()
    {
        var args = Environment.GetCommandLineArgs();
        int worker = 0, workers = 1;
        for (int i = 0; i < args.Length - 1; i++)
        {
            if (args[i] == "-dfWorldWorker") worker = int.Parse(args[i + 1]);
            if (args[i] == "-dfWorldWorkers") workers = int.Parse(args[i + 1]);
        }
        rebuildShared = args.Contains("-dfRebuildShared"); worldMode = true;
        var tiles = Directory.GetDirectories(ExportRoot).Select(Path.GetFileName).Where(t => File.Exists(Path.Combine(ExportRoot, t, "meta.json"))).OrderBy(t => t).ToList();
        var log = DFPaths.Combine(DFPaths.EnsureDir(DFPaths.WorldLogs), $"world_build_{worker}.txt");
        for (int i = worker; i < tiles.Count; i += workers)
        {
            var t = tiles[i];
            var scene = $"{AssetRoot}/Scenes/{t}.unity";
            // Skip only if the scene is newer than BOTH the tile export and the generator source (so rule changes rebuild).
            var genTime = new[] { "DFWorldGen.cs", "DFWorldWater.cs" }.Max(f => File.GetLastWriteTimeUtc(Path.Combine(Application.dataPath, "DFWorld", "Editor", f))); // generator or its water module changed -> rebuild
            var exportTime = File.GetLastWriteTimeUtc(Path.Combine(ExportRoot, t, "meta.json"));
            if (File.Exists(scene) && File.GetLastWriteTimeUtc(scene) > exportTime && File.GetLastWriteTimeUtc(scene) > genTime) continue;
            var t0 = DateTime.Now;
            try { BuildTile(t); File.AppendAllText(log, $"{DateTime.Now:HH:mm:ss} {t} ok {(DateTime.Now - t0).TotalSeconds:F0}s\n"); }
            catch (Exception e) { File.AppendAllText(log, $"{DateTime.Now:HH:mm:ss} {t} FAILED {e.GetType().Name}: {e.Message}\n"); Debug.LogException(e); }
            EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
            EditorUtility.UnloadUnusedAssetsImmediate(); GC.Collect();
        }
        File.AppendAllText(log, $"{DateTime.Now:HH:mm:ss} worker {worker} finished\n");
    }

    // Creates every asset that tiles share (Darkfall textures / materials / mesh prefabs, tinted Gaia vegetation
    // variants, ground layers, grass) for all exported tiles, so tile builds only add their own terrain + scene.
    // Needed before building tiles in parallel project copies (shared assets must have one GUID).
    public static void PrepareShared()
    {
        // -dfWorldWorker k -dfWorldWorkers n: this copy creates only the shared assets whose name hashes to k, so
        // n project copies can work in parallel and every asset is still created exactly once (one GUID).
        var args = Environment.GetCommandLineArgs();
        int worker = 0, workers = 1;
        for (int i = 0; i < args.Length - 1; i++)
        {
            if (args[i] == "-dfWorldWorker") worker = int.Parse(args[i + 1]);
            if (args[i] == "-dfWorldWorkers") workers = int.Parse(args[i + 1]);
        }
        bool Mine(string key) => StableHash(key) % (uint)workers == (uint)worker;
        prepareFilter = workers > 1 ? Mine : (Func<string, bool>)null;
        worldMode = true; AsyncShaders(false);
        manifest = new List<string>();
        foreach (var d in new[] { AssetRoot + "/Shared", DFShared + "/Textures", DFShared + "/Meshes", DFShared + "/Materials", DFShared + "/Prefabs" }) Directory.CreateDirectory(d);
        var tiles = Directory.GetDirectories(ExportRoot).Select(Path.GetFileName).Where(t => File.Exists(Path.Combine(ExportRoot, t, "meta.json"))).OrderBy(t => t).ToList();
        var texSet = new HashSet<string>();
        foreach (var t in tiles)
            foreach (var line in File.ReadAllLines(Path.Combine(ExportRoot, t, "materials.csv")).Skip(1)) { var tex = line.Split(',')[1]; if (tex.Length > 0) texSet.Add(tex); }
        foreach (var tex in texSet)
        {
            var from = Path.Combine(SharedExport, "textures", tex); var to = Path.Combine(DFShared, "Textures", tex);
            if (File.Exists(from) && !File.Exists(to)) File.Copy(from, to);
        }
        AssetDatabase.Refresh();
        int n = 0;
        var done = new HashSet<string>();
        foreach (var t in tiles)
        {
            var src = Path.Combine(ExportRoot, t);
            var meta = JsonUtility.FromJson<Meta>(File.ReadAllText(Path.Combine(src, "meta.json")));
            {
                var mats = ReadMaterials(Path.Combine(src, "materials.csv"));
                foreach (var p in ReadPlacements(Path.Combine(src, "placements.csv")))
                {
                    if (p.cat == "building" || p.cat == "prop" || p.cat == "water" || p.cat == "other")
                    {
                        if (Mine(p.mesh) && done.Add(p.mesh))
                            try { var mp0 = MeshPrefab(p.mesh, mats, p.cat == "building"); if (p.cat == "prop" && IsRootProp(p.mesh)) { RootTint(mp0, 1); RootTint(mp0, 2); } } catch (Exception e) { Debug.LogError($"[DFWorld] mesh {p.mesh} failed: {e.Message}"); }
                    }
                    else if (p.cat == "tree" && UsesDarkfallModel(p.mesh)) { if (Mine(p.mesh) && done.Add(p.mesh)) try { MeshPrefab(p.mesh, mats, false); } catch (Exception e) { Debug.LogError($"[DFWorld] tree model {p.mesh} failed: {e.Message}"); } }
                    else if (p.cat == "tree" || p.cat == "bush")
                    {
                        var pf = PickVeg(p, out bool tree); var nat = tree ? NaturalTree(p.mesh) : null; if (nat != null) pf = nat;
                        if (pf != null && Mine(pf.name + VegKey(ShiftLeaf(p.color, p.guid)))) TintedVariant(pf, ShiftLeaf(p.color, p.guid));   // polish: per-tree tint shift
                    }
                    else if (p.cat == "rock" && worker == 0 && done.Add("rock:" + p.mesh)) RockPrefab(p.mesh, RockMaterials());
                }
                if (worker == 0) foreach (var l in meta.layers)
                {
                    var rule = GroundRuleFor(meta.tile, l);
                    GroundLayer(l, rule.gaia, rule.tileSize, rule.forcedSnow);
                }
            }
            if (++n % 25 == 0) { AssetDatabase.SaveAssets(); EditorUtility.UnloadUnusedAssetsImmediate(); Debug.Log($"[DFWorld] prepared {n}/{tiles.Count}"); }
        }
        if (worker == 0) { WaterMaterial(); CrossQuad(); CavernMaterial(); CliffTerrainMaterial(); }
        prepareFilter = null;
        AssetDatabase.SaveAssets(); AssetDatabase.Refresh();
        Debug.Log($"[DFWorld] shared assets ready for {tiles.Count} tiles, {done.Count} Darkfall meshes");
    }

    public static void Build(string[] tiles, bool shots)
    {
        foreach (var t in tiles)
        {
            var t0 = DateTime.Now;
            BuildTile(t);
            Debug.Log($"[DFWorld] {t} built in {(DateTime.Now - t0).TotalSeconds:F0}s");
            if (shots) Screenshots(t);
        }
        if (tiles.Length > 1) BuildArea(tiles, shots);
    }

    // One scene holding several tile scenes merged together (one sun / sky / camera), terrains stitched as neighbours.
    public static void BuildArea(string[] tiles, bool shots)
    {
        var areaName = "Area_" + string.Join("_", tiles);
        var main = EditorSceneManager.OpenScene($"{AssetRoot}/Scenes/{tiles[0]}.unity", OpenSceneMode.Single);
        for (int i = 1; i < tiles.Length; i++)
        {
            var add = EditorSceneManager.OpenScene($"{AssetRoot}/Scenes/{tiles[i]}.unity", OpenSceneMode.Additive);
            foreach (var go in add.GetRootGameObjects())
                foreach (Transform c in go.transform.Cast<Transform>().ToList())
                    if (c.GetComponent<Light>() || c.GetComponent<Camera>() || c.GetComponent<Volume>() || c.GetComponent<ReflectionProbe>()) UnityEngine.Object.DestroyImmediate(c.gameObject);
            EditorSceneManager.MergeScenes(add, main);
        }
        var terrains = UnityEngine.Object.FindObjectsByType<Terrain>(FindObjectsSortMode.None);
        foreach (var t in terrains)
        {
            var p = t.transform.position; float s = t.terrainData.size.x;
            // Neighbour lookup ignores height (each tile has its own base height).
            Terrain N(float dx, float dz) => terrains.FirstOrDefault(o => Mathf.Abs(o.transform.position.x - (p.x + dx)) < 1 && Mathf.Abs(o.transform.position.z - (p.z + dz)) < 1);
            t.SetNeighbors(N(-s, 0), N(0, s), N(s, 0), N(0, -s));
            t.groupingID = 1; t.allowAutoConnect = true;
        }
        var path = $"{AssetRoot}/Scenes/{areaName}.unity";
        EditorSceneManager.SaveScene(main, path);
        var list = EditorBuildSettings.scenes.Where(x => x.path != path).ToList();
        list.Insert(0, new EditorBuildSettingsScene(path, true)); EditorBuildSettings.scenes = list.ToArray();
        Debug.Log("[DFWorld] area scene " + path);
        if (shots) AreaScreenshots(areaName, tiles);
    }

    // ------------------------------------------------------------------------------------------------------
    static List<string> manifest;
    static Dictionary<string, GameObject> prefabCache = new Dictionary<string, GameObject>();
    static Dictionary<GameObject, Bounds> boundsCache = new Dictionary<GameObject, Bounds>();

    // Darkfall meshes, materials and textures are shared by every tile (Export\_shared -> Assets/DFWorld/DF).
    const string DFShared = AssetRoot + "/DF";
    static string SharedExport => Path.Combine(ExportRoot, "_shared");
    static bool rebuildShared = false; // -dfRebuildShared: recreate Darkfall mesh prefabs / materials from the export
    static bool worldMode = false;     // whole-world batch: no per-tile build-settings edits

    static void BuildTile(string tile)
    {
        string src = Path.Combine(ExportRoot, tile);
        var meta = JsonUtility.FromJson<Meta>(File.ReadAllText(Path.Combine(src, "meta.json")));
        string dst = $"{AssetRoot}/{tile}";
        foreach (var d in new[] { AssetRoot, dst, dst + "/Terrain", AssetRoot + "/Scenes", AssetRoot + "/Shared", DFShared + "/Textures", DFShared + "/Meshes", DFShared + "/Materials", DFShared + "/Prefabs" })
            Directory.CreateDirectory(d);
        manifest = new List<string> { "darkfall_category,darkfall_mesh,unity_asset,count_or_note" };
        AsyncShaders(false);

        // 1. The Darkfall textures this tile uses, into the shared folder (only missing ones).
        bool copied = false;
        foreach (var line in File.ReadAllLines(Path.Combine(src, "materials.csv")).Skip(1))
        {
            var tex = line.Split(',')[1]; if (tex.Length == 0) continue;
            var from = Path.Combine(SharedExport, "textures", tex); var to = Path.Combine(DFShared, "Textures", tex);
            if (File.Exists(from) && !File.Exists(to)) { File.Copy(from, to); copied = true; }
        }
        if (copied) AssetDatabase.Refresh();

        var scene = EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        var root = new GameObject("DFWorld_" + tile);
        var placements = ReadPlacements(Path.Combine(src, "placements.csv"));

        // 2. Terrain. Cavern/overhang tiles (alfar cities) can't be a heightmap - use Darkfall's exact .ter mesh.
        // Ocean tiles have none: Darkfall's sea floor (underwater_tile_01) and sea surface are water meshes below.
        var terrain = meta.cavern || meta.ocean ? null : BuildTerrain(tile, src, dst, meta, root.transform);
        if (meta.cavern) CavernTerrain(tile, src, dst, meta, root.transform, ReadPlacements(Path.Combine(src, "placements.csv")));
        else TerrainPatch(tile, src, dst, meta, terrain, root.transform);

        // 3. Darkfall buildings / props / water meshes.
        var mats = ReadMaterials(Path.Combine(src, "materials.csv"));
        var dfParent = new GameObject("Darkfall Buildings + Props").transform; dfParent.SetParent(root.transform, false);
        var waterParent = new GameObject("Water").transform; waterParent.SetParent(root.transform, false);
        var meshPrefabs = new Dictionary<string, GameObject>();
        foreach (var p in placements.Where(p => p.cat == "building" || p.cat == "prop" || p.cat == "water" || p.cat == "other"))
        {
            if (!meshPrefabs.TryGetValue(p.mesh, out var prefab))
                meshPrefabs[p.mesh] = prefab = MeshPrefab(p.mesh, mats, p.cat == "building");
            if (prefab == null) continue;
            if (p.cat == "prop" && IsRootProp(p.mesh)) prefab = RootTint(prefab, RootTintIndex(p.guid));   // polish: colour-only variation
            var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab, p.cat == "water" || p.cat == "other" ? waterParent : dfParent);
            go.transform.SetPositionAndRotation(p.mesh.StartsWith("puddle") ? p.pos + new Vector3(0, 0.04f, 0) : p.pos, p.rot);   // puddles: no flicker on the terrain
        }
        foreach (var g in placements.Where(p => p.cat == "building" || p.cat == "prop" || p.cat == "water" || p.cat == "other").GroupBy(p => p.cat + "," + p.mesh))
            manifest.Add($"{g.Key},{DFShared}/Prefabs/{g.First().mesh}.prefab (Darkfall model),{g.Count()}");

        DFWorldWater.ConvertTileWater(waterParent); // Crest: Darkfall water meshes -> clip + level inputs
        if (terrain != null) WetMap(tile, dst, meta, terrain, waterParent);   // polish 2026-10-28: wet shoreline band

        // 4. Unique trees (Tools\ref\tree_keep.txt: tentacle, alfar, frozen, Mirdain, lantern, palms, stumps, logs ...)
        // keep Darkfall's own model and collision; every other tree is a natural Gaia tree (new collision: data_trees_v1).
        PlaceDarkfallTrees(placements, mats, root.transform);
        // Gaia trees + bushes at Darkfall's exact positions.
        var footprints = placements.Where(p => p.cat == "building" || p.cat == "prop" || p.cat == "rock").ToList();
        if (terrain == null) PlaceVegetationMesh(placements, root.transform);  // no terrain to host tree instances
        else PlaceVegetation(terrain, meta, placements);

        // 5. Rocks: Darkfall's own rock models at Darkfall's exact placement. Their shape is the game's collision, so what
        // you see is what you stand on / bump into (Gaia boulders fitted to the bounds never matched, and skipped big
        // cavern rocks became invisible walls). Gaia rock detail comes from the DFWorld/RockDetail shader.
        var rockParent = new GameObject("Rocks (Darkfall models)").transform; rockParent.SetParent(root.transform, false);
        var rockMats = RockMaterials();
        foreach (var p in placements.Where(p => p.cat == "rock"))
        {
            var prefab = RockPrefab(p.mesh, rockMats);
            if (prefab == null) { Debug.LogWarning($"[DFWorld] no Darkfall rock model {p.mesh}"); continue; }
            var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab, rockParent);
            go.transform.SetPositionAndRotation(p.pos, p.rot);
        }
        foreach (var g in placements.Where(p => p.cat == "rock").GroupBy(p => p.mesh))
            manifest.Add($"rock,{g.Key},{DFShared}/Prefabs/{g.Key}.prefab (Darkfall model, RockDetail shader),{g.Count()}");

        // 6. Procedural detail: grass, flowers, ferns, logs, river rocks (kept off roads, footprints, cliffs).
        if (terrain != null) PaintDetails(terrain, meta, src, placements, footprints, root.transform);

        // 7. Light, sky, fog, post.
        SetupLighting(root.transform);

        var scenePath = $"{AssetRoot}/Scenes/{tile}.unity";
        EditorSceneManager.SaveScene(scene, scenePath);
        if (!worldMode)
        {
            var list = EditorBuildSettings.scenes.Where(s => s.path != scenePath).ToList();
            list.Add(new EditorBuildSettingsScene(scenePath, true)); EditorBuildSettings.scenes = list.ToArray();
        }
        File.WriteAllLines(Path.Combine(src, "manifest.csv"), manifest);
        File.WriteAllLines($"{dst}/manifest.csv", manifest);
        AssetDatabase.SaveAssets(); AssetDatabase.Refresh();
    }

    // Wet shoreline band (polish 2026-10-28): Darkfall's water meshes (sea / lake / river / swamp kinds, not lava etc.)
    // rasterised to a 2 m grid of water heights, spread ~6 m, then per cell the terrain's height above that water:
    // wet from ~0.3 m under the surface to ~1 m above it. Stored per tile (<T>/Terrain/<T>_wet.asset, r) and set as the tile
    // terrain material's _DFWetMap (DFWorld/HDRP/TerrainCliff darkens + smooths there; URP ignores it). Heights untouched.
    static Color32[] lastWet;   // 512x512 wet band of the tile being built (decals use it), null = no water
    static void WetMap(string tile, string dst, Meta meta, Terrain terrain, Transform waterParent)
    {
        int n = 512; float cell = meta.size / (float)n;
        var wy = new float[n, n]; for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) wy[z, x] = float.NegativeInfinity;
        bool any = false;
        foreach (var f in waterParent.GetComponentsInChildren<MeshFilter>(true))
        {
            if (f.sharedMesh == null) continue;
            var body = f.transform; while (body.parent != null && body.parent != waterParent) body = body.parent;
            var kind = DFWorldWater.KindOf(body.name);
            if (kind == "keep" || kind == "surf") continue;
            var mesh = f.sharedMesh; if (!mesh.isReadable) continue;
            var v = mesh.vertices; var tr = mesh.triangles; var M = f.transform.localToWorldMatrix;
            for (int i = 0; i + 2 < tr.Length; i += 3)
            {
                Vector3 a = M.MultiplyPoint3x4(v[tr[i]]), b = M.MultiplyPoint3x4(v[tr[i + 1]]), c = M.MultiplyPoint3x4(v[tr[i + 2]]);
                float ax = (a.x - meta.corner_x) / cell, az = (a.z - meta.corner_z) / cell, bx = (b.x - meta.corner_x) / cell, bz = (b.z - meta.corner_z) / cell, cx = (c.x - meta.corner_x) / cell, cz = (c.z - meta.corner_z) / cell;
                int x0 = Mathf.Max(0, Mathf.FloorToInt(Mathf.Min(ax, Mathf.Min(bx, cx)))), x1 = Mathf.Min(n - 1, Mathf.CeilToInt(Mathf.Max(ax, Mathf.Max(bx, cx))));
                int z0 = Mathf.Max(0, Mathf.FloorToInt(Mathf.Min(az, Mathf.Min(bz, cz)))), z1 = Mathf.Min(n - 1, Mathf.CeilToInt(Mathf.Max(az, Mathf.Max(bz, cz))));
                float den = (bz - cz) * (ax - cx) + (cx - bx) * (az - cz); if (Mathf.Abs(den) < 1e-6f) continue;
                for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++)
                {
                    float px = x + 0.5f, pz = z + 0.5f;
                    float l1 = ((bz - cz) * (px - cx) + (cx - bx) * (pz - cz)) / den, l2 = ((cz - az) * (px - cx) + (ax - cx) * (pz - cz)) / den, l3 = 1 - l1 - l2;
                    if (l1 < -0.02f || l2 < -0.02f || l3 < -0.02f) continue;
                    float y = l1 * a.y + l2 * b.y + l3 * c.y;
                    if (y > wy[z, x]) { wy[z, x] = y; any = true; }
                }
            }
        }
        lastWet = null;
        if (!any) return;
        for (int pass = 0; pass < 3; pass++)   // spread the water height ~6 m onto the land around it
        {
            var nw = (float[,])wy.Clone();
            for (int z = 0; z < n; z++) for (int x = 0; x < n; x++)
            {
                if (!float.IsNegativeInfinity(wy[z, x])) continue;
                float best = float.NegativeInfinity;
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) { int xx = x + dx, zz = z + dz; if (xx >= 0 && zz >= 0 && xx < n && zz < n && wy[zz, xx] > best) best = wy[zz, xx]; }
                nw[z, x] = best;
            }
            wy = nw;
        }
        var px32 = new Color32[n * n]; int wetCells = 0;
        var tp = terrain.transform.position;
        for (int z = 0; z < n; z++) for (int x = 0; x < n; x++)
        {
            if (float.IsNegativeInfinity(wy[z, x])) continue;
            float ht = terrain.SampleHeight(new Vector3(meta.corner_x + (x + 0.5f) * cell, 0, meta.corner_z + (z + 0.5f) * cell)) + tp.y;
            float d = ht - wy[z, x];
            float w = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(1.1f, 0.2f, d)) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(-1.2f, -0.3f, d));
            if (w <= 0.01f) continue;
            byte b8 = (byte)Mathf.RoundToInt(w * 255); px32[z * n + x] = new Color32(b8, b8, b8, 255); wetCells++;
        }
        if (wetCells == 0) return;
        lastWet = px32;
        var tex = new Texture2D(n, n, TextureFormat.R8, true, true) { wrapMode = TextureWrapMode.Clamp, filterMode = FilterMode.Bilinear, name = tile + "_wet" };
        tex.SetPixels32(px32); tex.Apply(true);
        var path = $"{dst}/Terrain/{tile}_wet.asset";
        AssetDatabase.DeleteAsset(path); AssetDatabase.CreateAsset(tex, path);
        var m = terrain.materialTemplate;
        if (m != null && m.HasProperty("_DFWetMap"))
        {
            if (m == CliffTerrainMaterial())
            {
                var mpath = $"{dst}/Terrain/{tile}_TerrainCliff.mat"; AssetDatabase.DeleteAsset(mpath);
                m = new Material(m); AssetDatabase.CreateAsset(m, mpath); terrain.materialTemplate = m;
            }
            m.SetTexture("_DFWetMap", tex); EditorUtility.SetDirty(m);
        }
        manifest.Add($"procedural,wet shoreline band,{path},{wetCells} cells");
    }

    // ---------------- cavern tiles (alfar cities on overhang terrain) ----------------
    // Darkfall's exact .ter geometry as a mesh (terrain_mesh.obj), with a world-triplanar rock material and a
    // MeshCollider. A Unity heightmap can't hold caverns/spires, so these tiles skip the heightmap entirely.
    static Material cavernMat;
    static Material CavernMaterial()
    {
        if (cavernMat != null) return cavernMat;
        var path = $"{AssetRoot}/Shared/DF_CavernRock.mat";
        cavernMat = AssetDatabase.LoadAssetAtPath<Material>(path);
        if (cavernMat != null) return cavernMat;
        cavernMat = new Material(Shader.Find("DFWorld/Triplanar"));
        var alb = FindAsset<Texture2D>("PW_Stone_Grey_01_Cliff_D"); var nrm = FindAsset<Texture2D>("PW_Stone_Grey_01_Cliff_N");
        var alb2 = FindAsset<Texture2D>("PW_Stone_02_D"); var moss = FindAsset<Texture2D>("PW_Stone_Grey_02_Cliff_Moss_D");
        if (alb != null) cavernMat.SetTexture("_BaseMap", alb);
        if (alb2 != null) cavernMat.SetTexture("_SecondMap", alb2);
        if (moss != null) cavernMat.SetTexture("_MossMap", moss);
        if (nrm != null) { EnsureNormalMap(nrm); cavernMat.SetTexture("_BumpMap", nrm); cavernMat.SetFloat("_BumpScale", 1.3f); }
        // Two rock tints (warm neutral grey + warm brown) blended by noise, green moss on flat faces: breaks up the flat bluish grey.
        cavernMat.SetColor("_BaseColor", new Color(0.56f, 0.53f, 0.48f)); cavernMat.SetColor("_Color2", new Color(0.52f, 0.43f, 0.35f));
        cavernMat.SetColor("_MossColor", new Color(0.40f, 0.48f, 0.30f));
        cavernMat.SetFloat("_Tile", 10f); cavernMat.SetFloat("_Smoothness", 0.1f);
        AssetDatabase.CreateAsset(cavernMat, path);
        return cavernMat;
    }

    // ---------------- rocks ----------------
    // One DFWorld/RockDetail material per Darkfall rock sub-material (Export/_shared/rock_materials.csv, export_rocks.py).
    static Dictionary<string, Material> rockMatCache;
    static Dictionary<string, Material> RockMaterials()
    {
        if (rockMatCache != null) return rockMatCache;
        var outp = new Dictionary<string, Material>();
        var csv = Path.Combine(SharedExport, "rock_materials.csv");
        if (!File.Exists(csv)) { Debug.LogError("[DFWorld] missing " + csv + " - run Tools/export_rocks.py"); return rockMatCache = outp; }
        var shader = Shader.Find("DFWorld/RockDetail");
        var detail = FindAsset<Texture2D>("PW_Stone_Grey_01_Cliff_D"); var detailN = FindAsset<Texture2D>("PW_Stone_Grey_01_Cliff_N");
        if (detailN != null) EnsureNormalMap(detailN);
        float detailMean = detail != null ? Mathf.Max(0.1f, MeanColor(detail, false).grayscale) : 0.45f;
        Directory.CreateDirectory($"{DFShared}/RockMaterials");
        bool copied = false;
        var lines = File.ReadAllLines(csv).Skip(1).Select(l => l.Split(',')).Where(f => f.Length >= 5).ToList();
        foreach (var f in lines)
        {
            var from = Path.Combine(SharedExport, "textures", f[1]); var to = Path.Combine(DFShared, "Textures", f[1]);
            if (f[1].Length > 0 && File.Exists(from) && !File.Exists(to)) { File.Copy(from, to); copied = true; }
        }
        if (copied) AssetDatabase.Refresh();
        foreach (var f in lines)
        {
            string name = f[0], tex = f[1], shaderXml = f[4]; bool alpha = f[2] == "1";
            var path = $"{DFShared}/RockMaterials/{name}.mat";
            var m = AssetDatabase.LoadAssetAtPath<Material>(path);
            if (m != null && !rebuildShared) { outp[name] = m; continue; }
            bool create = m == null;
            if (create) m = new Material(shader); else m.shader = shader;
            var t = tex.Length > 0 ? AssetDatabase.LoadAssetAtPath<Texture2D>($"{DFShared}/Textures/{tex}") : null;
            if (t != null) m.SetTexture("_BaseMap", t);
            if (detail != null) m.SetTexture("_DetailMap", detail);
            if (detailN != null) m.SetTexture("_DetailNormal", detailN);
            m.SetFloat("_DetailMean", detailMean); m.SetFloat("_DetailStrength", 0.6f); m.SetFloat("_Tile", 3f); m.SetFloat("_BumpScale", 1f);
            var imp = t != null ? AssetImporter.GetAtPath(AssetDatabase.GetAssetPath(t)) as TextureImporter : null;
            m.SetFloat("_Cutoff", alpha && imp != null && imp.DoesSourceTextureHaveAlpha() && DarkfallAlphaTest(shaderXml) ? 0.5f : 0f);
            if (create) AssetDatabase.CreateAsset(m, path); else EditorUtility.SetDirty(m);
            outp[name] = m;
        }
        return rockMatCache = outp;
    }
    static GameObject RockPrefab(string mesh, Dictionary<string, Material> mats)
    {
        var existing = AssetDatabase.LoadAssetAtPath<GameObject>($"{DFShared}/Prefabs/{mesh}.prefab");
        if (existing != null && !rebuildShared) return existing;
        return MeshPrefab(mesh, mats, true);
    }

    // Darkfall's own per-vertex ground types on the cavern mesh: non-rock types grouped by their Gaia set (same tinted
    // layers as the normal terrain), the 8 largest as vertex colour + uv1 weights; rock types stay the triplanar rock.
    static Material CavernGround(string tile, string src, string dst, Meta meta, Mesh mesh, int nv, string weights = "terrain_weights.f32", string matName = "cavern_ground", bool rockAsGround = false, string shader = "DFWorld/CavernGround")
    {
        var wPath = Path.Combine(src, weights); int nl = meta.layers.Length;
        if (!File.Exists(wPath)) { Debug.LogWarning($"[DFWorld] no {weights} for {tile}, rock only"); return null; }
        var raw = File.ReadAllBytes(wPath);
        if (raw.Length != nv * nl * 4) { Debug.LogError($"[DFWorld] {tile}: {weights} size mismatch"); return null; }
        var sets = new List<TerrainLayer>(); var setShare = new List<float>(); var chan = new int[nl];
        for (int k = 0; k < nl; k++)
        {
            var l = meta.layers[k]; var rule = GroundRuleFor(tile, l);
            // Darkfall rock -> triplanar rock; patches use the terrain's own layer for it, so they match the terrain around them
            if (rule.gaia.Contains("Cliff") && !rockAsGround) { chan[k] = -1; continue; }
            var tl = GroundLayer(l, rule.gaia, rule.tileSize, rule.forcedSnow);
            chan[k] = sets.IndexOf(tl); if (chan[k] < 0) { chan[k] = sets.Count; sets.Add(tl); setShare.Add(0); }
            setShare[chan[k]] += l.share;
        }
        var order = Enumerable.Range(0, sets.Count).OrderByDescending(i => setShare[i]).ToList();
        // patches: sets are built in the same order as BuildTerrain's layers, so keep it (slot = terrain alphamap channel)
        bool terrainOrder = rockAsGround && sets.Count <= 8;
        if (terrainOrder) order = Enumerable.Range(0, sets.Count).ToList();
        var slot = new int[sets.Count]; for (int r = 0; r < order.Count; r++) slot[order[r]] = r < 8 ? r : 0; // past 8: largest set
        var cols = new Color[nv]; var w2 = new List<Vector4>(nv);
        var acc = new float[8];
        for (int i = 0; i < nv; i++)
        {
            Array.Clear(acc, 0, 8);
            for (int k = 0; k < nl; k++) if (chan[k] >= 0) acc[slot[chan[k]]] += BitConverter.ToSingle(raw, (i * nl + k) * 4);
            cols[i] = new Color(acc[0], acc[1], acc[2], acc[3]); w2.Add(new Vector4(acc[4], acc[5], acc[6], acc[7]));
        }
        mesh.colors = cols; mesh.SetUVs(1, w2);
        var mat = new Material(Shader.Find(shader)); var rock = CavernMaterial();
        foreach (var n in new[] { "_BaseMap", "_SecondMap", "_MossMap", "_BumpMap" }) mat.SetTexture(n, rock.GetTexture(n));
        foreach (var n in new[] { "_BaseColor", "_Color2", "_MossColor" }) mat.SetColor(n, rock.GetColor(n));
        foreach (var n in new[] { "_BumpScale", "_Tile", "_Smoothness", "_Metallic" }) mat.SetFloat(n, rock.GetFloat(n));
        for (int r = 0; r < Mathf.Min(8, order.Count); r++)
        {
            var tl = sets[order[r]];
            mat.SetTexture("_G" + r, tl.diffuseTexture);
            var t = tl.diffuseRemapMax; mat.SetColor("_GTint" + r, new Color(t.x == 0 ? 1 : t.x, t.y == 0 ? 1 : t.y, t.z == 0 ? 1 : t.z));
            mat.SetFloat("_GTile" + r, tl.tileSize.x);
            // normal map + smoothness as the terrain layer (used by DFWorld/CliffPatch, ignored by CavernGround)
            if (tl.normalMapTexture != null) mat.SetTexture("_GN" + r, tl.normalMapTexture);
            // zw: the terrain layer's uv offset (URP terrain: tileOffset / tileSize from the tile corner)
            mat.SetVector("_GSurf" + r, new Vector4(tl.normalMapTexture != null ? tl.normalScale : 0, tl.smoothness, tl.tileOffset.x / tl.tileSize.x, tl.tileOffset.y / tl.tileSize.y));
        }
        mat.SetFloat("_GControl", terrainOrder ? 1 : 0);
        var mp = $"{dst}/Terrain/{tile}_{matName}.mat"; AssetDatabase.DeleteAsset(mp); AssetDatabase.CreateAsset(mat, mp);
        Debug.Log($"[DFWorld] {tile}: cavern ground sets " + string.Join(", ", order.Select(i => $"{sets[i].diffuseTexture?.name} {setShare[i]:P0}")));
        return mat;
    }

    static void CavernTerrain(string tile, string src, string dst, Meta meta, Transform parent, List<Placement> placements)
    {
        var objPath = Path.Combine(src, "terrain_mesh.obj");
        if (!File.Exists(objPath)) { Debug.LogError("[DFWorld] cavern tile without terrain_mesh.obj: " + tile); return; }
        var v = new List<Vector3>(); var vn = new List<Vector3>(); var tris = new List<int>();
        foreach (var line in File.ReadLines(objPath))
        {
            if (line.StartsWith("v ")) { var s = line.Split(' '); v.Add(new Vector3(-F(s[1]), F(s[2]), F(s[3]))); }         // undo OBJ -X
            else if (line.StartsWith("vn ")) { var s = line.Split(' '); vn.Add(new Vector3(-F(s[1]), F(s[2]), F(s[3]))); }
            else if (line.StartsWith("f "))
            {
                var s = line.Split(' ');
                int a = int.Parse(s[1].Split('/')[0]) - 1, b = int.Parse(s[2].Split('/')[0]) - 1, c = int.Parse(s[3].Split('/')[0]) - 1;
                tris.Add(a); tris.Add(c); tris.Add(b);  // undo OBJ winding flip
            }
        }
        // Carve the cave floor flat under building footprints so the city sits on levelled ground and entrances stay
        // clear (Darkfall authors buildings into the terrain and carves walkable ground; the raw .ter has lumps). Only
        // up-facing (floor) vertices move: ceilings and walls stay, or tunnels behind a gate get pressed shut. At most
        // 2.5 m and never below the building's ground line (sunk foundations), or the carve digs trenches.
        var foot = placements.Where(p => p.cat == "building").Select(p =>
            new { c = p.pos + p.rot * ((p.bmin + p.bmax) * 0.5f), e = (p.bmax - p.bmin) * 0.5f + new Vector3(1.5f, 0, 1.5f), inv = Quaternion.Inverse(p.rot), floor = p.pos.y + Mathf.Max(0, p.bmin.y), rot = p.rot }).ToList();
        for (int i = 0; i < v.Count; i++)
        {
            var w = v[i];
            foreach (var f in foot)
            {
                if (f.e.x * f.e.z > 4000) continue; // skip huge bases (whole-area slabs)
                var rel = f.inv * (w - f.c); // position in the footprint's local frame
                if (Mathf.Abs(rel.x) <= f.e.x && Mathf.Abs(rel.z) <= f.e.z && w.y > f.floor + 0.3f && w.y < f.floor + 2.5f && vn[i].y > 0.3f)
                { v[i] = new Vector3(w.x, f.floor, w.z); break; }
            }
        }
        var mesh = new Mesh { name = "terrain_" + tile, indexFormat = IndexFormat.UInt32 };
        mesh.SetVertices(v);
        mesh.SetTriangles(tris, 0);
        var groundMat = CavernGround(tile, src, dst, meta, mesh, v.Count);
        mesh.RecalculateNormals();  // carving moved vertices, so recompute (triplanar normal map adds the fine detail)
        mesh.RecalculateBounds();
        var mp = $"{dst}/Terrain/{tile}_cavern.asset"; AssetDatabase.DeleteAsset(mp); AssetDatabase.CreateAsset(mesh, mp);
        var go = new GameObject("Terrain mesh " + tile + " (Darkfall .ter)"); go.transform.SetParent(parent, false);
        go.AddComponent<MeshFilter>().sharedMesh = mesh;
        go.AddComponent<MeshRenderer>().sharedMaterial = groundMat ?? CavernMaterial();
        go.AddComponent<MeshCollider>().sharedMesh = mesh;
        manifest.Add($"terrain,{tile} (cavern/overhang),{mp} (exact Darkfall .ter mesh + triplanar rock),1");
    }

    // Overhangs, arches and cave mouths: Darkfall's terrain has two layers there, which a heightmap can't hold (it keeps the
    // top surface). export.py overhang_patch marks those terrain quads (patch_holes.u8) and exports Darkfall's own
    // triangles for them (terrain_patch.obj + patch_weights.f32): the quads become terrain holes and the exact mesh fills
    // them, so you walk under rock bridges and into cave mouths as in the game. Ground textures as on cavern tiles.
    // Steep cliff walls get the same treatment (export_cliffpatch.py steep_quads): resampled on the 1 m grid they turn
    // into stair-step teeth (saw-tooth rims, vertical shadow stripes); Darkfall's own triangles keep the real wall.
    static void TerrainPatch(string tile, string src, string dst, Meta meta, Terrain terrain, Transform parent)
    {
        var mp = $"{dst}/Terrain/{tile}_patch.asset";
        var holesPath = Path.Combine(src, "patch_holes.u8"); var objPath = Path.Combine(src, "terrain_patch.obj");
        if (terrain == null || !File.Exists(holesPath) || !File.Exists(objPath)) { AssetDatabase.DeleteAsset(mp); return; }
        var td = terrain.terrainData; int n = td.holesResolution;
        var raw = File.ReadAllBytes(holesPath);
        if (raw.Length != n * n) { Debug.LogError($"[DFWorld] {tile}: patch_holes.u8 is {raw.Length} bytes, terrain holes {n}x{n}"); return; }
        var solid = new bool[n, n]; int holes = 0;
        for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) { solid[z, x] = raw[z * n + x] == 0; if (!solid[z, x]) holes++; }
        td.SetHoles(0, 0, solid); EditorUtility.SetDirty(td);

        var v = new List<Vector3>(); var vn = new List<Vector3>(); var tris = new List<int>();
        foreach (var line in File.ReadLines(objPath))
        {
            if (line.StartsWith("v ")) { var q = line.Split(' '); v.Add(new Vector3(-F(q[1]), F(q[2]), F(q[3]))); }         // undo OBJ -X
            else if (line.StartsWith("vn ")) { var q = line.Split(' '); vn.Add(new Vector3(-F(q[1]), F(q[2]), F(q[3]))); }
            else if (line.StartsWith("f "))
            {
                var q = line.Split(' ');
                tris.Add(int.Parse(q[1].Split('/')[0]) - 1); tris.Add(int.Parse(q[3].Split('/')[0]) - 1); tris.Add(int.Parse(q[2].Split('/')[0]) - 1); // undo OBJ winding flip
            }
        }
        // Patch triangles reach past the hole onto terrain that draws the same surface: vertices outside the holes sink
        // a little, so the terrain wins there instead of the two flickering (z-fighting) in triangle shapes.
        // top (uv2.x) = 1 where the vertex lies on the heightmap's surface (cliff walls, hole rims; not arch undersides or
        // cave floors): there DFWorld/CliffPatch shows the terrain's own alphamap ground, identical across the hole edge.
        // (tolerance grows with the quad's height range: between grid samples on a wall the bilinear height is only rough)
        var top = new List<Vector2>(v.Count); var tpos = terrain.transform.position;
        int hr = td.heightmapResolution; var hs = td.GetHeights(0, 0, hr, hr);
        for (int i = 0; i < v.Count; i++)
        {
            int qx = Mathf.FloorToInt(v[i].x - meta.corner_x), qz = Mathf.FloorToInt(v[i].z - meta.corner_z);
            bool hole = qx >= 0 && qz >= 0 && qx < n && qz < n && !solid[qz, qx];
            float hy = td.GetInterpolatedHeight((v[i].x - tpos.x) / td.size.x, (v[i].z - tpos.z) / td.size.z) + tpos.y;
            int cx = Mathf.Clamp(qx, 0, hr - 2), cz = Mathf.Clamp(qz, 0, hr - 2);
            float lo = Mathf.Min(Mathf.Min(hs[cz, cx], hs[cz + 1, cx]), Mathf.Min(hs[cz, cx + 1], hs[cz + 1, cx + 1]));
            float hi = Mathf.Max(Mathf.Max(hs[cz, cx], hs[cz + 1, cx]), Mathf.Max(hs[cz, cx + 1], hs[cz + 1, cx + 1]));
            float tol = 0.3f + Mathf.Min(2f, (hi - lo) * td.size.y * 0.5f);
            top.Add(new Vector2(Mathf.Abs(v[i].y - hy) < tol ? 1 : 0, 0));
            if (!hole) v[i] -= new Vector3(0, 0.12f, 0);
        }
        var mesh = new Mesh { name = "patch_" + tile, indexFormat = IndexFormat.UInt32 };
        mesh.SetVertices(v); mesh.SetTriangles(tris, 0); mesh.SetUVs(2, top);
        mesh.RecalculateNormals();   // the .ter normals point up even on overhang faces (terrain lighting normals)
        WeldNormals(mesh);           // Darkfall repeats some vertices: shared positions get one smooth normal, no hard facet edges
        mesh.RecalculateBounds();
        var groundMat = CavernGround(tile, src, dst, meta, mesh, v.Count, "patch_weights.f32", "patch_ground", true, "DFWorld/CliffPatch");
        if (groundMat != null)
        {
            // exactly the terrain's cliff rock (DFWorld/CliffPatch shares DFCliffRock.hlsl with DFWorld/TerrainCliff: same
            // textures, slope thresholds, wide-area ground colour and snow), so the patch doesn't show as a darker, flatter
            // sheet with saw-tooth edges where it meets the heightmap cliffs; Darkfall's ground types on its flat parts
            var tm = terrain.materialTemplate;
            CopyCliffSettings(tm, groundMat);
            groundMat.SetTexture("_CliffColorMap", tm.GetTexture("_CliffColorMap"));
            groundMat.SetVector("_CliffMapRect", new Vector4(meta.corner_x, meta.corner_z, meta.size, 0));
            groundMat.SetFloat("_Smoothness", 0.1f);
            var am = td.alphamapTextures;
            if (am.Length > 0) groundMat.SetTexture("_Control0", am[0]);
            if (am.Length > 1) groundMat.SetTexture("_Control1", am[1]);
            if (td.alphamapLayers > 8) groundMat.SetFloat("_GControl", 0);
            EditorUtility.SetDirty(groundMat);
        }
        var wallMask = CliffHoleMask(tile, dst, raw, n);
        terrain.materialTemplate.SetTexture("_CliffMaskMap", wallMask); EditorUtility.SetDirty(terrain.materialTemplate);
        if (groundMat != null) groundMat.SetTexture("_CliffMaskMap", wallMask);
        AssetDatabase.DeleteAsset(mp); AssetDatabase.CreateAsset(mesh, mp);
        var go = new GameObject("Terrain patch " + tile + " (Darkfall overhangs / arches)"); go.transform.SetParent(parent, false);
        go.AddComponent<MeshFilter>().sharedMesh = mesh;
        go.AddComponent<MeshRenderer>().sharedMaterial = groundMat ?? CavernMaterial();
        go.AddComponent<MeshCollider>().sharedMesh = mesh;
        var skirt = PatchSkirt(tile, dst, meta, td, tpos, hs, solid, n);
        if (skirt != null)
        {
            var sg = new GameObject("Patch skirt " + tile + " (hole edges, render only)"); sg.transform.SetParent(go.transform, false);
            sg.AddComponent<MeshFilter>().sharedMesh = skirt;
            sg.AddComponent<MeshRenderer>().sharedMaterial = groundMat ?? CavernMaterial();
        }
        manifest.Add($"terrain,{tile} overhang patch,{mp} ({holes} terrain quads cut; {tris.Count / 3} Darkfall triangles),1");
    }

    // Patch-edge mask (512x512 = 2 m per texel, r): the patch holes grown 3 m and softened. Terrain and patch shaders force
    // cliff rock there on sloped ground (flat rims, arch tops and cave floors keep their ground, which is the same on both
    // sides), so a 1 m stair-step hole edge on a slope sits inside one continuous rock and the change to ground happens on
    // the terrain a few metres away, smooth, instead of along the stair edge (grass terrain against rock patch).
    static Texture2D CliffHoleMask(string tile, string dst, byte[] holes, int n)
    {
        var m = new bool[n, n];
        for (int z = 0; z < n; z++) for (int x = 0; x < n; x++)
        {
            if (holes[z * n + x] == 0) continue;
            for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++)
            { int zz = z + dz, xx = x + dx; if (zz >= 0 && xx >= 0 && zz < n && xx < n) m[zz, xx] = true; }
        }
        int mr = n / 2; var f = new float[mr, mr];
        for (int z = 0; z < mr; z++) for (int x = 0; x < mr; x++)
            f[z, x] = m[2 * z, 2 * x] || m[2 * z + 1, 2 * x] || m[2 * z, 2 * x + 1] || m[2 * z + 1, 2 * x + 1] ? 1 : 0;
        var px = new Color32[mr * mr];
        for (int z = 0; z < mr; z++) for (int x = 0; x < mr; x++)
        {
            float s = 0; int k = 0;
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++)
            { int zz = Mathf.Clamp(z + dz, 0, mr - 1), xx = Mathf.Clamp(x + dx, 0, mr - 1); s += f[zz, xx]; k++; }
            px[z * mr + x] = new Color32((byte)Mathf.RoundToInt(255 * Mathf.Max(f[z, x], s / k)), 0, 0, 255);
        }
        var tex = new Texture2D(mr, mr, TextureFormat.RGBA32, false, true) { wrapMode = TextureWrapMode.Clamp, filterMode = FilterMode.Bilinear, name = tile + "_cliffmask" };
        tex.SetPixels32(px); tex.Apply();
        var path = $"{dst}/Terrain/{tile}_cliffmask.asset";
        AssetDatabase.DeleteAsset(path); AssetDatabase.CreateAsset(tex, path);
        return tex;
    }

    // Skirts under the hole edges on slopes: along a wall the terrain's edge (straight between two exact Darkfall samples)
    // can stand above Darkfall's own surface in the hole, leaving a see-through crack that showed as a dark stair-step
    // line. A strip hangs from each such edge (exact terrain edge heights) down into the ground, both sides, with the
    // terrain's normals and alphamap ground (top = 1), so the crack is filled with what the terrain shows there. Only
    // edges next to a steep quad (corners > 2 m apart): arch / cave-mouth rims would get strips hanging into the air.
    static Mesh PatchSkirt(string tile, string dst, Meta meta, TerrainData td, Vector3 tpos, float[,] hs, bool[,] solid, int n)
    {
        var path = $"{dst}/Terrain/{tile}_patchskirt.asset";
        float sy = td.size.y;
        float Range(int z, int x)
        {
            if (z < 0 || x < 0 || z >= n || x >= n) return 0;
            float a = hs[z, x], b = hs[z + 1, x], c = hs[z, x + 1], d = hs[z + 1, x + 1];
            return (Mathf.Max(Mathf.Max(a, b), Mathf.Max(c, d)) - Mathf.Min(Mathf.Min(a, b), Mathf.Min(c, d))) * sy;
        }
        var v = new List<Vector3>(); var nr = new List<Vector3>(); var tri = new List<int>();
        Vector3 Node(int z, int x) => new Vector3(meta.corner_x + x, tpos.y + hs[z, x] * sy, meta.corner_z + z);
        // the wall's outward direction, mostly horizontal: the strip is vertical, so the triplanar rock projects onto it like
        // onto the wall around it (the terrain normal itself smeared the rock down the strip)
        Vector3 Nrm(int z, int x)
        {
            var t = td.GetInterpolatedNormal(x / (float)n, z / (float)n); var hz = new Vector3(t.x, 0, t.z);
            return hz.magnitude > 0.1f ? (hz.normalized + Vector3.up * t.y * 0.3f).normalized : t;
        }
        void Edge(int z0, int x0, int z1, int x1, float depth)
        {
            int b = v.Count; Vector3 a = Node(z0, x0), c = Node(z1, x1), down = new Vector3(0, -depth, 0);
            v.Add(a); v.Add(c); v.Add(a + down); v.Add(c + down);
            nr.Add(Nrm(z0, x0)); nr.Add(Nrm(z1, x1)); nr.Add(Nrm(z0, x0)); nr.Add(Nrm(z1, x1));
            tri.AddRange(new[] { b, b + 1, b + 2, b + 1, b + 3, b + 2, b, b + 2, b + 1, b + 1, b + 2, b + 3 });   // both sides
        }
        for (int z = 0; z < n; z++) for (int x = 0; x < n; x++)
        {
            if (solid[z, x]) continue;
            float r = Mathf.Max(Range(z, x), Mathf.Max(Mathf.Max(Range(z - 1, x), Range(z + 1, x)), Mathf.Max(Range(z, x - 1), Range(z, x + 1))));
            if (r <= 2f) continue;
            float depth = Mathf.Min(4f, 0.5f + r * 0.5f);
            if (x > 0 && solid[z, x - 1]) Edge(z, x, z + 1, x, depth);
            if (x < n - 1 && solid[z, x + 1]) Edge(z, x + 1, z + 1, x + 1, depth);
            if (z > 0 && solid[z - 1, x]) Edge(z, x, z, x + 1, depth);
            if (z < n - 1 && solid[z + 1, x]) Edge(z + 1, x, z + 1, x + 1, depth);
        }
        AssetDatabase.DeleteAsset(path);
        if (v.Count == 0) return null;
        var mesh = new Mesh { name = "patchskirt_" + tile, indexFormat = IndexFormat.UInt32 };
        mesh.SetVertices(v); mesh.SetNormals(nr); mesh.SetTriangles(tri, 0);
        mesh.SetColors(Enumerable.Repeat(new Color(0, 0, 0, 0), v.Count).ToList());          // no Darkfall vertex weights:
        mesh.SetUVs(1, Enumerable.Repeat(Vector4.zero, v.Count).ToList());                    // the terrain's alphamaps
        mesh.SetUVs(2, Enumerable.Repeat(new Vector2(1, 0), v.Count).ToList());              // (top = 1)
        mesh.RecalculateBounds();
        AssetDatabase.CreateAsset(mesh, path);
        return mesh;
    }

    // Average the normals of vertices at the same position (duplicated Darkfall vertices would shade as hard edges).
    static void WeldNormals(Mesh mesh)
    {
        var v = mesh.vertices; var n = mesh.normals; var sum = new Dictionary<Vector3Int, Vector3>();
        Vector3Int K(Vector3 p) => new Vector3Int(Mathf.RoundToInt(p.x * 100), Mathf.RoundToInt(p.y * 100), Mathf.RoundToInt(p.z * 100));
        for (int i = 0; i < v.Length; i++) { var k = K(v[i]); sum[k] = (sum.TryGetValue(k, out var s) ? s : Vector3.zero) + n[i]; }
        for (int i = 0; i < v.Length; i++) n[i] = sum[K(v[i])].normalized;
        mesh.normals = n;
    }

    // Trees/bushes as real GameObjects (cavern tiles have no terrain to host tree instances), at exact Darkfall placement.
    static void PlaceVegetationMesh(List<Placement> placements, Transform parent)
    {
        var veg = new GameObject("Vegetation (Gaia)").transform; veg.SetParent(parent, false);
        foreach (var p in placements.Where(p => p.cat == "tree" || p.cat == "bush"))
        {
            float dfH = p.bmax.y - p.bmin.y;
            var rules = p.cat == "tree" || dfH > 8 ? TreeRules : BushRules;
            var prefab = TintedVariant(Pick(rules, p.cat == "bush" && dfH > 8 ? "lea_small_" + p.mesh : p.mesh, p.guid, p.cat), ShiftLeaf(p.color, p.guid));
            if (prefab == null || dfTreeModels.Contains(p.mesh)) continue;   // unique trees: Darkfall's own model (PlaceDarkfallTrees)
            float hs, ws; var natural = rules == TreeRules ? NaturalTree(p.mesh) : null;
            if (natural != null) { prefab = TintedVariant(natural, ShiftLeaf(p.color, p.guid)); hs = ws = NaturalScale(natural, p.bmax.y - p.bmin.y); }
            else VegScale(prefab, p, out hs, out ws);   // shrubs / tall Darkfall bushes: no trunk fattening any more (2026-10-28)
            var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab, veg);
            go.transform.SetPositionAndRotation(p.pos, Quaternion.Euler(0, p.rot.eulerAngles.y, 0));
            go.transform.localScale = new Vector3(ws, hs, ws);
        }
    }

    // ---------------- terrain ----------------
    static Terrain BuildTerrain(string tile, string src, string dst, Meta meta, Transform parent)
    {
        int res = meta.resolution;
        // heights.f32 = exact float samples of Darkfall's terrain mesh (heightmap.r16 is the 16-bit copy for other tools).
        var raw = File.ReadAllBytes(Path.Combine(src, "heights.f32"));
        float span = Mathf.Max(1, meta.max_height - meta.min_height);
        var h = new float[res, res];
        for (int z = 0; z < res; z++) for (int x = 0; x < res; x++) h[z, x] = (BitConverter.ToSingle(raw, (z * res + x) * 4) - meta.min_height) / span;
        var td = new TerrainData { heightmapResolution = res };
        // Create the asset first: alphamaps painted before CreateAsset are not persisted as sub-assets.
        var tdPath = $"{dst}/Terrain/{tile}_TerrainData.asset";
        AssetDatabase.DeleteAsset(tdPath); AssetDatabase.CreateAsset(td, tdPath);
        td.size = new Vector3(meta.size, Mathf.Max(1, meta.max_height - meta.min_height), meta.size);
        td.SetHeights(0, 0, h);

        // One Unity layer per distinct replacement set; Darkfall ground types that share a set are summed
        // (a TerrainLayer used twice in one terrain breaks the layer <-> alphamap channel mapping).
        var layers = new List<TerrainLayer>(); var channel = new int[meta.layers.Length];
        for (int k = 0; k < meta.layers.Length; k++)
        {
            var l = meta.layers[k];
            var rule = GroundRuleFor(meta.tile, l);
            var tl = GroundLayer(l, rule.gaia, rule.tileSize, rule.forcedSnow);
            channel[k] = layers.IndexOf(tl); if (channel[k] < 0) { channel[k] = layers.Count; layers.Add(tl); }
            manifest.Add($"ground,{l.name},{rule.gaia},{l.share:P1} of tile");
        }
        td.terrainLayers = layers.ToArray(); layerChannel = channel;
        int amr = 1024; td.alphamapResolution = amr;
        var am = new float[amr, amr, layers.Count];
        for (int k = 0; k < meta.layers.Length; k++)
        {
            int ch = channel[k];
            var tex = new Texture2D(2, 2); tex.LoadImage(File.ReadAllBytes(Path.Combine(src, meta.layers[k].file)));
            var px = tex.GetPixels32(); int w = tex.width; // PNG row 0 (top) = Darkfall z row 0; LoadImage flips: pixel row y = file row (h-1-y)
            bool alpha8 = tex.format == TextureFormat.Alpha8; // grayscale PNGs load as Alpha8 (r=g=b=255)
            for (int z = 0; z < amr; z++)
            {
                int fz = Mathf.Min(res - 1, Mathf.RoundToInt(z * (res - 1) / (float)(amr - 1)));
                int py = tex.height - 1 - fz;
                for (int x = 0; x < amr; x++)
                {
                    int fx = Mathf.Min(res - 1, Mathf.RoundToInt(x * (res - 1) / (float)(amr - 1)));
                    var c = px[py * w + fx]; am[z, x, ch] += (alpha8 ? c.a : c.r) / 255f;
                }
            }
            UnityEngine.Object.DestroyImmediate(tex);
        }
        for (int z = 0; z < amr; z++) for (int x = 0; x < amr; x++)
        {
            float s = 0; for (int k = 0; k < layers.Count; k++) s += am[z, x, k];
            if (s <= 0) { am[z, x, 0] = 1; continue; }
            for (int k = 0; k < layers.Count; k++) am[z, x, k] /= s;
        }
        td.SetAlphamaps(0, 0, am);
        EditorUtility.SetDirty(td);
        var cliffColor = CliffColorMap(tile, dst, meta, h, span, layers, channel, am);

        var go = Terrain.CreateTerrainGameObject(td); go.name = "Terrain " + tile;
        go.transform.SetParent(parent, false);
        go.transform.position = new Vector3(meta.corner_x, meta.min_height, meta.corner_z);
        var t = go.GetComponent<Terrain>();
        t.materialTemplate = TileCliffMaterial(tile, dst, cliffColor);
        // basemapDistance: beyond it Unity draws a pre-baked base map without the cliff rock, so keep it far.
        t.heightmapPixelError = 3; t.basemapDistance = 1500; t.treeDistance = 2000; t.treeBillboardDistance = 300; t.detailObjectDistance = 120; t.detailObjectDensity = 1;
        t.drawInstanced = true;
        return t;
    }

    // Terrain material: Gaia's URP terrain settings on DFWorld/TerrainCliff (URP terrain + side-projected cliff rock on
    // steep slopes, so cliff faces show rock instead of ground textures stretched down the wall). Heights untouched.
    static Material cliffTerrainMat;
    static Material CliffTerrainMaterial()
    {
        if (cliffTerrainMat != null) return cliffTerrainMat;
        var path = $"{AssetRoot}/Shared/DF_TerrainCliff.mat";
        cliffTerrainMat = AssetDatabase.LoadAssetAtPath<Material>(path);   // settings re-applied every run (cheap, one asset)
        var shader = Shader.Find(DFHdrpConvert.HD ? DFHdrpConvert.CliffShaderHD : "DFWorld/TerrainCliff");   // HDRP pilot: HDRP twin, same properties
        if (shader == null || !shader.isSupported) { Debug.LogError("[DFWorld] DFWorld/TerrainCliff missing - plain terrain"); return cliffTerrainMat = new Material(Shader.Find(DFHdrpConvert.HD ? "HDRP/TerrainLit" : "Universal Render Pipeline/Terrain/Lit")); }
        bool create = cliffTerrainMat == null;
        var m = create ? new Material(shader) : cliffTerrainMat;
        var gaia = AssetDatabase.LoadAssetAtPath<Material>(TerrainMaterialPath);
        if (create && gaia != null) { m.shader = gaia.shader; m.CopyPropertiesFromMaterial(gaia); }
        m.shader = shader;   // after the copy: CopyPropertiesFromMaterial would wipe the cliff properties
        var alb = FindAsset<Texture2D>("PW_Stone_Grey_01_Cliff_D"); var alb2 = FindAsset<Texture2D>("PW_Stone_Grey_02_Cliff_Moss_D"); var nrm = FindAsset<Texture2D>("PW_Stone_Grey_01_Cliff_N");
        if (alb != null) m.SetTexture("_CliffMap", alb);
        // Second layer = the same grey cliff rock at another scale: a different texture (moss / brown rock) showed up
        // as large dark blobs under the game's lighting where the noise blends between the two.
        m.SetTexture("_CliffMap2", alb);
        if (nrm != null) { EnsureNormalMap(nrm); m.SetTexture("_CliffNormal", nrm); }
        m.SetFloat("_CliffTile", 9f); m.SetFloat("_CliffStart", 0.36f); m.SetFloat("_CliffEnd", 0.52f);
        m.SetFloat("_CliffGroundTint", 0.5f); m.SetFloat("_CliffNormalScale", 0.9f);
        m.SetColor("_CliffTint", new Color(0.66f, 0.62f, 0.56f)); m.SetColor("_CliffTint2", new Color(0.64f, 0.61f, 0.56f));
        m.SetColor("_CliffSnowColor", new Color(0.86f, 0.88f, 0.92f));
        m.SetTexture("_CliffColorMap", NeutralCliffColor());   // tiles get their own map (TileCliffMaterial)
        if (DFHdrpConvert.HD) { m.SetFloat("_EnableHeightBlend", 1); m.SetFloat("_HeightTransition", 0.25f); m.EnableKeyword("_TERRAIN_BLEND_HEIGHT"); }   // polish: height-based layer blend (mask maps: DFHdrpPolish.Block3)
        if (create) AssetDatabase.CreateAsset(m, path); else EditorUtility.SetDirty(m);
        return cliffTerrainMat = m;
    }

    // Grey ground, no snow: the shared material's _CliffColorMap (tiles built before per-tile maps keep working).
    static Texture2D NeutralCliffColor()
    {
        var path = $"{AssetRoot}/Shared/DF_CliffColorNeutral.asset";
        var t = AssetDatabase.LoadAssetAtPath<Texture2D>(path);
        if (t != null) return t;
        t = new Texture2D(1, 1, TextureFormat.RGBA32, false, false);
        t.SetPixel(0, 0, new Color(0.45f, 0.43f, 0.40f, 0)); t.Apply();
        AssetDatabase.CreateAsset(t, path);
        return t;
    }

    // Each tile's terrain: a copy of DF_TerrainCliff.mat with that tile's _CliffColorMap.
    static Material TileCliffMaterial(string tile, string dst, Texture2D colorMap)
    {
        var shared = CliffTerrainMaterial();
        if (colorMap == null) return shared;
        var path = $"{dst}/Terrain/{tile}_TerrainCliff.mat";
        AssetDatabase.DeleteAsset(path);
        var m = new Material(shared); m.SetTexture("_CliffColorMap", colorMap);
        AssetDatabase.CreateAsset(m, path);
        return m;
    }

    // The cliff rock's tint: Darkfall ground colour averaged over ~25 m of the flat ground around each point (rgb,
    // snow layers left out, linear colour stored sRGB) and the snow share there (a), 256x256 = 4 m per texel. The
    // terrain shader tints cliff rock with it instead of the per-metre splat, which a 50 m wall stretches into
    // vertical stripes. Flat ground counts most (the cliff face's own splat is what got stretched); tile edges clamp.
    static Texture2D CliffColorMap(string tile, string dst, Meta meta, float[,] h, float span, List<TerrainLayer> layers, int[] channel, float[,,] am)
    {
        int amr = am.GetLength(0), nl = layers.Count, res = h.GetLength(0), cr = 256, blk = amr / cr;
        var col = new Color[nl]; var snow = new bool[nl];
        for (int k = 0; k < nl; k++)
        {
            var tl = layers[k];
            var mean = tl.diffuseTexture != null ? MeanColor(tl.diffuseTexture, false).linear : new Color(0.2f, 0.2f, 0.2f);
            var r = tl.diffuseRemapMax; if (r.x == 0 && r.y == 0 && r.z == 0) r = Vector4.one;
            col[k] = new Color(mean.r * r.x, mean.g * r.y, mean.b * r.z);
        }
        for (int d = 0; d < meta.layers.Length; d++)
        {
            var n = meta.layers[d].name; var rule = GroundRuleFor(tile, meta.layers[d]);
            if (rule.forcedSnow || n.Contains("snow") || n.Contains("glacier") || n.Contains("_ice")) snow[channel[d]] = true;
        }
        // per 4 m block: flatness-weighted colour (non-snow layers), snow share, weights
        var acc = new float[5][,]; for (int c = 0; c < 5; c++) acc[c] = new float[cr, cr];   // r, g, b, colour weight, snow
        var wsum = new float[cr, cr];
        for (int z = 0; z < amr; z++) for (int x = 0; x < amr; x++)
        {
            int hz = Mathf.Min(res - 2, z * (res - 1) / (amr - 1)), hx = Mathf.Min(res - 2, x * (res - 1) / (amr - 1));
            float dx = (h[hz, hx + 1] - h[hz, hx]) * span, dz = (h[hz + 1, hx] - h[hz, hx]) * span;   // metres per 1 m
            float ny = 1f / Mathf.Sqrt(1 + dx * dx + dz * dz);
            float w = 0.03f + Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.6f, 0.9f, ny));
            int bz = Mathf.Min(cr - 1, z / blk), bx = Mathf.Min(cr - 1, x / blk);
            for (int k = 0; k < nl; k++)
            {
                float a = am[z, x, k] * w; if (a <= 0) continue;
                if (snow[k]) { acc[4][bz, bx] += a; continue; }
                acc[0][bz, bx] += a * col[k].r; acc[1][bz, bx] += a * col[k].g; acc[2][bz, bx] += a * col[k].b; acc[3][bz, bx] += a;
            }
            wsum[bz, bx] += w;
        }
        // ~25 m wide blur: three box passes (radius 3 blocks) per axis, on every channel and the weights
        var tmp = new float[cr];
        foreach (var b in acc.Append(wsum))
            for (int pass = 0; pass < 6; pass++)
            {
                bool alongX = pass % 2 == 0;
                for (int line = 0; line < cr; line++)
                {
                    for (int i = 0; i < cr; i++)
                    {
                        float sum = 0;
                        for (int o = -3; o <= 3; o++) { int j = Mathf.Clamp(i + o, 0, cr - 1); sum += alongX ? b[line, j] : b[j, line]; }
                        tmp[i] = sum / 7;
                    }
                    for (int i = 0; i < cr; i++) { if (alongX) b[line, i] = tmp[i]; else b[i, line] = tmp[i]; }
                }
            }
        var px = new Color[cr * cr];
        var fallback = new Color(0.45f, 0.43f, 0.40f).linear;
        for (int z = 0; z < cr; z++) for (int x = 0; x < cr; x++)
        {
            float cw = acc[3][z, x], all = Mathf.Max(1e-4f, wsum[z, x]);
            var c = cw > 1e-4f ? new Color(acc[0][z, x] / cw, acc[1][z, x] / cw, acc[2][z, x] / cw) : fallback;
            c = Color.Lerp(fallback, c, Mathf.Clamp01(cw / all * 4));   // (almost) all snow around: neutral grey rock
            c = c.gamma; c.a = Mathf.Clamp01(acc[4][z, x] / all); px[z * cr + x] = c;
        }
        var tex = new Texture2D(cr, cr, TextureFormat.RGBA32, false, false) { wrapMode = TextureWrapMode.Clamp, filterMode = FilterMode.Bilinear, name = tile + "_cliffcolor" };
        tex.SetPixels(px); tex.Apply();
        var path = $"{dst}/Terrain/{tile}_cliffcolor.asset";
        AssetDatabase.DeleteAsset(path); AssetDatabase.CreateAsset(tex, path);
        return tex;
    }

    // -executeMethod DFWorldGen.UpdateCliffMaterial: re-apply the cliff settings to the shared terrain material (every
    // tile's terrain uses that one asset, so no tile rebuild is needed).
    public static void UpdateCliffMaterial()
    {
        var shared = CliffTerrainMaterial();
        foreach (var guid in AssetDatabase.FindAssets("_TerrainCliff t:Material", new[] { AssetRoot }))   // per-tile copies
        {
            var m = AssetDatabase.LoadAssetAtPath<Material>(AssetDatabase.GUIDToAssetPath(guid));
            if (m == null || m == shared || m.shader != shared.shader) continue;
            var map = m.GetTexture("_CliffColorMap"); var wet = m.HasProperty("_DFWetMap") ? m.GetTexture("_DFWetMap") : null;
            m.CopyPropertiesFromMaterial(shared); m.SetTexture("_CliffColorMap", map); if (wet) m.SetTexture("_DFWetMap", wet);
            EditorUtility.SetDirty(m);
        }
        foreach (var guid in AssetDatabase.FindAssets("_patch_ground t:Material", new[] { AssetRoot }))   // overhang patches
        {
            var m = AssetDatabase.LoadAssetAtPath<Material>(AssetDatabase.GUIDToAssetPath(guid));
            if (m != null && m.shader.name == "DFWorld/CliffPatch") { CopyCliffSettings(shared, m); EditorUtility.SetDirty(m); }
        }
        AssetDatabase.SaveAssets(); Debug.Log("[DFWorld] cliff material updated");
    }

    // The terrain's cliff rock settings onto a DFWorld/CliffPatch material (not the colour map: that is per tile).
    static void CopyCliffSettings(Material from, Material to)
    {
        foreach (var n in new[] { "_CliffMap", "_CliffMap2", "_CliffNormal" }) to.SetTexture(n, from.GetTexture(n));
        foreach (var n in new[] { "_CliffTile", "_CliffStart", "_CliffEnd", "_CliffGroundTint", "_CliffNormalScale" }) to.SetFloat(n, from.GetFloat(n));
        foreach (var n in new[] { "_CliffTint", "_CliffTint2", "_CliffSnowColor" }) to.SetColor(n, from.GetColor(n));
    }

    // Per Darkfall ground type: the Gaia/BEP texture set, tinted (TerrainLayer diffuse remap) towards the colour of
    // Darkfall's own ground texture: Darkfall's hue, brightness halfway between Darkfall's and Gaia's.
    static TerrainLayer GroundLayer(Layer l, string set, float tile, bool forcedSnow = false)
    {
        var path = $"{AssetRoot}/Shared/TL_DF_{l.id:00}_{l.name}{(forcedSnow ? "_snow" : "")}.terrainlayer";
        var tl = AssetDatabase.LoadAssetAtPath<TerrainLayer>(path);
        if (tl != null) return tl;
        var src = GaiaLayer(set, tile);
        tl = new TerrainLayer { diffuseTexture = src.diffuseTexture, normalMapTexture = src.normalMapTexture, tileSize = src.tileSize, normalScale = src.normalScale, smoothness = src.smoothness };
        var target = forcedSnow ? new Color(0.9f, 0.92f, 0.95f) : (l.mean_rgb != null && l.mean_rgb.Length == 3 ? new Color(l.mean_rgb[0], l.mean_rgb[1], l.mean_rgb[2]) : (Color?)null);
        if (target.HasValue && src.diffuseTexture != null)
        {
            var tint = TameTint(MatchTint(MeanColor(src.diffuseTexture, false), target.Value, forcedSnow ? 0.3f : 0.5f), 0.7f, 1.4f, 0.5f);
            tl.diffuseRemapMin = Vector4.zero; tl.diffuseRemapMax = new Vector4(tint.r, tint.g, tint.b, 1);
        }
        AssetDatabase.CreateAsset(tl, path);
        return tl;
    }

    // Mean sRGB colour of a texture (any import settings), optionally only over alpha-tested (opaque) texels.
    static Dictionary<Texture, Color> meanCache = new Dictionary<Texture, Color>();
    static Color MeanColor(Texture t, bool alphaOnly)
    {
        if (meanCache.TryGetValue(t, out var c)) return c;
        var rt = RenderTexture.GetTemporary(64, 64, 0, RenderTextureFormat.ARGB32, RenderTextureReadWrite.sRGB);
        Graphics.Blit(t, rt); var prev = RenderTexture.active; RenderTexture.active = rt;
        var tex = new Texture2D(64, 64, TextureFormat.RGBA32, false, false); tex.ReadPixels(new Rect(0, 0, 64, 64), 0, 0); tex.Apply();
        RenderTexture.active = prev; RenderTexture.ReleaseTemporary(rt);
        double r = 0, g = 0, b = 0; int n = 0;
        foreach (var p in tex.GetPixels32()) { if (alphaOnly && p.a < 128) continue; r += p.r; g += p.g; b += p.b; n++; }
        UnityEngine.Object.DestroyImmediate(tex);
        c = n == 0 ? Color.gray : new Color((float)(r / n / 255), (float)(g / n / 255), (float)(b / n / 255));
        meanCache[t] = c; return c;
    }

    // Linear-space multiplier that turns a texture of mean colour `have` (sRGB) into Darkfall's mean colour `want`
    // (sRGB) in hue/saturation, with brightness at the geometric mean of the two. strength 0..1 blends from no change.
    static Color MatchTint(Color have, Color want, float strength)
    {
        float Lum(Color c) => 0.2126f * c.r + 0.7152f * c.g + 0.0722f * c.b;
        float lh = Mathf.Max(0.02f, Lum(have)), lw = Mathf.Max(0.02f, Lum(want));
        float target = Mathf.Sqrt(lh * lw);
        var w = want * (target / lw);
        float Ch(float h, float x) => Mathf.Clamp(Mathf.Pow(Mathf.Max(0.005f, x) / Mathf.Max(0.02f, h), 2.2f), 0.25f, 3f);
        var t = new Color(Ch(have.r, w.r), Ch(have.g, w.g), Ch(have.b, w.b));
        return Color.Lerp(Color.white, t, strength);
    }

    // Clamp a per-channel tint multiplier into [lo,hi] and pull it part-way toward neutral grey (its own mean), so a
    // strong Darkfall colour nudges the Gaia texture's hue without blowing a channel out to purple / cyan / lime.
    static Color TameTint(Color t, float lo, float hi, float desat)
    {
        float m = (t.r + t.g + t.b) / 3f;
        Color c = Color.Lerp(t, new Color(m, m, m), desat);
        return new Color(Mathf.Clamp(c.r, lo, hi), Mathf.Clamp(c.g, lo, hi), Mathf.Clamp(c.b, lo, hi));
    }

    // A copy of a Gaia vegetation prefab whose leaf materials are tinted to the Darkfall plant's leaf colour.
    static Func<string, bool> prepareFilter;
    static uint StableHash(string s) { uint h = 2166136261; foreach (char c in s) { h ^= c; h *= 16777619; } return h; }
    static string VegKey(Color dfLeaf)
    {
        var q = new Color(Mathf.Round(dfLeaf.r * 20) / 20, Mathf.Round(dfLeaf.g * 20) / 20, Mathf.Round(dfLeaf.b * 20) / 20);
        return $"_{Mathf.RoundToInt(q.r * 100):00}{Mathf.RoundToInt(q.g * 100):00}{Mathf.RoundToInt(q.b * 100):00}";
    }

    static GameObject TintedVariant(GameObject prefab, Color dfLeaf)
    {
        if (prefab == null || dfLeaf.maxColorComponent <= 0) return prefab;
        var q = new Color(Mathf.Round(dfLeaf.r * 20) / 20, Mathf.Round(dfLeaf.g * 20) / 20, Mathf.Round(dfLeaf.b * 20) / 20);
        var key = VegKey(dfLeaf).Substring(1);
        Directory.CreateDirectory($"{AssetRoot}/Shared/Veg");
        var path = $"{AssetRoot}/Shared/Veg/{prefab.name}_{key}.prefab";
        var existing = AssetDatabase.LoadAssetAtPath<GameObject>(path);
        if (existing != null) return existing;
        var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab);
        PrefabUtility.UnpackPrefabInstance(go, PrefabUnpackMode.Completely, InteractionMode.AutomatedAction);
        foreach (var r in go.GetComponentsInChildren<Renderer>())
        {
            if (r is BillboardRenderer) continue;
            var mats = r.sharedMaterials;
            for (int i = 0; i < mats.Length; i++)
            {
                var m = mats[i]; if (m == null) continue;
                // Bark is never a leaf and never cut out: Gaia's sequoia barks have alpha clipping on over a texture whose
                // alpha is something else, so 80-90 % of the trunk vanished and only the ivy wrap floated (2026-10-28).
                if (BarkName.IsMatch(m.name))
                {
                    if (m.IsKeywordEnabled("_ALPHATEST_ON") || (m.HasProperty("_AlphaClip") && m.GetFloat("_AlphaClip") > 0.5f) || DFHdrpConvert.IsCutout(m))
                    {
                        var bp = $"{AssetRoot}/Shared/Veg/{m.name}_solid.mat";
                        var bm = AssetDatabase.LoadAssetAtPath<Material>(bp);
                        if (bm == null) { bm = new Material(m); bm.SetFloat("_AlphaClip", 0); bm.DisableKeyword("_ALPHATEST_ON"); if (DFHdrpConvert.HD) DFHdrpConvert.Solid(bm); AssetDatabase.CreateAsset(bm, bp); }   // HDRP pilot: opaque HDRP
                        mats[i] = bm;
                    }
                    continue;
                }
                bool leaf = m.IsKeywordEnabled("_ALPHATEST_ON") || (m.HasProperty("_AlphaClip") && m.GetFloat("_AlphaClip") > 0.5f)
                    || System.Text.RegularExpressions.Regex.IsMatch(m.name, "Lea[fv]|Needle|Foliage", System.Text.RegularExpressions.RegexOptions.IgnoreCase); // not "Branch"/bark: tinting trunks white
                if (!leaf) continue;
                var mp = $"{AssetRoot}/Shared/Veg/{m.name}_{key}.mat";
                var tm = AssetDatabase.LoadAssetAtPath<Material>(mp);
                if (tm == null)
                {
                    tm = new Material(m);
                    var tex = m.HasProperty("_BaseMap") ? m.GetTexture("_BaseMap") : m.mainTexture;
                    if (tex != null)
                    {
                        var baseCol = m.HasProperty("_BaseColor") ? m.GetColor("_BaseColor") : Color.white;
                        var have = MeanColor(tex, true) * baseCol;
                        // Leaves: keep Gaia's own colour variation, only shift the hue part-way (full matching of green
                        // leaves to Darkfall's autumn browns over-boosts red/blue into pink), and never brighten.
                        var tint = MatchTint(have, q, 0.55f);
                        float mx = Mathf.Max(tint.r, Mathf.Max(tint.g, tint.b)); if (mx > 1.15f) tint /= mx / 1.15f;
                        tint.b = Mathf.Min(tint.b, Mathf.Min(tint.r, tint.g));
                        float lum = 0.2126f * tint.r + 0.7152f * tint.g + 0.0722f * tint.b; // keep >= 75% of Gaia's brightness
                        if (lum < 0.75f) tint *= 0.75f / Mathf.Max(0.05f, lum);
                        if (tm.HasProperty("_BaseColor")) tm.SetColor("_BaseColor", baseCol * tint);
                        if (tm.HasProperty("_Color")) tm.SetColor("_Color", baseCol * tint);
                    }
                    AssetDatabase.CreateAsset(tm, mp);
                }
                mats[i] = tm;
            }
            r.sharedMaterials = mats;
        }
        var saved = PrefabUtility.SaveAsPrefabAsset(go, path);
        UnityEngine.Object.DestroyImmediate(go);
        return saved;
    }

    // Darkfall "bushes" reach 25 m: anything over 8 m is a small tree in Unity terms, not a scaled-up shrub.
    static GameObject PickVeg(Placement p, out bool tree)
    {
        float dfTall = p.bmax.y - p.bmin.y;
        tree = p.cat == "tree" || dfTall > 8;
        return Pick(tree ? TreeRules : BushRules, p.cat == "bush" && dfTall > 8 ? "lea_small_" + p.mesh : p.mesh, p.guid, p.cat);
    }

    // Match Darkfall's own height and canopy width (Darkfall trees reach 130 m; Gaia's are 15-30 m), so trunks,
    // canopies and collision cover the same space as in the game.
    // Trees may grow up to 10x (Darkfall's giants); shrubs and ferns at most 4x so leaves stay leaf-sized.
    static void VegScale(GameObject prefab, Placement p, out float hs, out float ws)
    {
        var b = PrefabBounds(prefab);
        float dfH = p.bmax.y - p.bmin.y, dfW = Mathf.Max(p.bmax.x - p.bmin.x, p.bmax.z - p.bmin.z);
        hs = dfH > 0.1f ? Mathf.Clamp(dfH / Mathf.Max(0.1f, b.size.y), 0.3f, b.size.y > 6 ? 10f : 4f) : 1;
        ws = dfW > 0.1f ? Mathf.Clamp(dfW / Mathf.Max(0.1f, Mathf.Max(b.size.x, b.size.z)), hs * 0.6f, hs * 1.6f) : hs;
    }

    // ---------------- fat trunks ----------------
    // Darkfall's trunk collision (client movement, the server's arrows / spells / line of sight) is 2-6x thicker than
    // a Gaia trunk, so players bumped into air beside the bark. Collision stays Darkfall's; instead each Gaia tree that
    // stands in for a Darkfall type gets its trunk widened to that type's collision profile (Tools/export_tree_trunks.py
    // -> ref/tree_profiles.txt, trunk centre + radius every metre): every vertex moves onto the Darkfall trunk centre
    // and out from the trunk axis by the missing radius at its height, so the trunk fills the collision and flares like
    // an old tree while branches and leaves stay attached. Darkfall instances are never scaled and each type's bounds
    // are fixed, so one variant per (Gaia prefab, Darkfall type) fits every instance.
    static string TrunkProfilePath => DFPaths.Combine(DFPaths.WorldRef, "tree_profiles.txt");
    static Dictionary<string, Vector4[]> trunkProfiles;
    static readonly Dictionary<string, GameObject> fatCache = new Dictionary<string, GameObject>();
    // bark / root-footing materials (Gaia's maple, dead trees and stumps use the plain tree name; _xxxxxx = tint suffix)
    static readonly Regex BarkName = new Regex(@"Bark|Trunk|Wood|Stem|Footing|^PW_Tree_(Maple|Dead_0\d|Stump_0\d)(_\d{6})?$", RegexOptions.IgnoreCase);
    static readonly Regex NotUpright = new Regex("log|platform|bridge", RegexOptions.IgnoreCase); // lying logs, walkways

    static Vector4[] TrunkProfile(string mesh)
    {
        if (trunkProfiles == null)
        {
            trunkProfiles = new Dictionary<string, Vector4[]>();
            if (File.Exists(TrunkProfilePath))
                foreach (var line in File.ReadAllLines(TrunkProfilePath))
                {
                    var f = line.Split(' '); if (f.Length < 2) continue;
                    var rows = f.Skip(1).Select(c => c.Split(',')).Select(c => new Vector4(F(c[0]), F(c[1]), F(c[2]), F(c[3]))).ToArray();
                    // past 3 m the trunk only narrows (a wider slice up there is the crown's main branches)
                    for (int i = 1; i < rows.Length; i++) if (rows[i].x > 3) rows[i].w = Mathf.Min(rows[i].w, rows[i - 1].w);
                    trunkProfiles[f[0]] = rows;
                }
            else Debug.LogWarning("[DFWorld] no trunk profiles (" + TrunkProfilePath + "): trees keep Gaia's trunks");
        }
        return trunkProfiles.TryGetValue(mesh, out var p) ? p : null;
    }

    public static bool IsBark(string material) => BarkName.IsMatch(material);
    public static Vector4[] TrunkProfilePublic(string mesh) => TrunkProfile(mesh);

    // ---------------- natural trees (2026-10-28, pilot approved by the owner) ----------------
    // Gaia trees in their own proportions (uniform scale toward Darkfall's height, 0.75-1.5x, no trunk fattening). The
    // GAME gets new collision made from these trunks (DFTreeTrunks.Export -> 64bit\UnityClient\Tools\trees\make_tree_collision.py
    // -> 64bit\Client\data_trees_v1), so it is one Gaia prefab per Darkfall TYPE (collision is per type); variety comes
    // from the many types per family. Among a family's prefabs the one whose own height is closest to the Darkfall tree's
    // wins (ties: by type name), so small Darkfall trees get small Gaia trees. First matching key wins.
    static readonly string[] N_PINE = { "PW_Tree_Pine_01_Hero", "PW_Tree_Pine_02_Hero", "PW_Tree_Pine_03_Hero", "PW_Tree_Spruce_01", "PW_Tree_Spruce_02", "PW_Tree_Spruce_04", "PW_Tree_Spruce_06", "PW_Tree_Small_01" };
    static readonly string[] N_SPRUCE = { "PW_Tree_Spruce_01", "PW_Tree_Spruce_02", "PW_Tree_Spruce_04", "PW_Tree_Spruce_05", "PW_Tree_Spruce_06", "PW_Tree_Spruce_07_Hero" };
    static readonly string[] N_BIRCH = { "PW_Tree_Birch_01", "PW_Tree_Birch_02" };
    static readonly string[] N_AUTUMN = { "PW_Tree_Maple_01", "PW_Tree_Maple_02", "PW_Tree_Oak_01", "PW_Tree_Oak_02", "PW_Tree_Maple_Small_01" };
    static readonly string[] N_BROAD = { "PW_Tree_Oak_01", "PW_Tree_Oak_02", "PW_Tree_Oak_03", "PW_Tree_Maple_01", "PW_Tree_Maple_02", "PW_Tree_Oak_Small_01", "PW_Tree_Small_02" };
    static readonly string[] N_SMALL = { "PW_Tree_Small_01", "PW_Tree_Small_02", "PW_Tree_Oak_Small_01", "PW_Tree_Maple_Small_01" };
    static readonly string[] N_TALL = { "PW_Tree_Sequoia_01", "PW_Tree_Sequoia_02", "PW_Tree_Oak_03" };
    static readonly string[] N_DEAD = { "PW_Tree_Dead_01", "PW_Tree_Dead_03", "PW_Tree_Dead_04", "PW_Tree_Dead_05", "PW_Tree_Dead_06", "PW_Tree_Dead_02_01", "PW_Tree_Dead_02_04", "PW_Tree_Dead_02_02" };
    static readonly string[] N_DEADMOSS = { "PW_Tree_Dead_02", "PW_Tree_Dead_02_03", "PW_Tree_Dead_02_05", "PW_Tree_Dead_01" };
    static readonly (string key, string[] prefabs)[] NaturalRules = {
        ("tree_pines_winter", N_SPRUCE), ("tree_pines", N_PINE), ("tree_cypress", N_SPRUCE),
        ("tree_birch_green", N_BIRCH), ("tree_mirdains_forest", N_BROAD), ("tree_mirdains", N_BIRCH),
        ("tree_leaves_forest_fall", N_AUTUMN), ("tree_birch_autumn", N_AUTUMN), ("tree_autumn", N_AUTUMN), ("tree_acer", N_AUTUMN),
        ("tree_jungle_bush", N_SMALL), ("tree_jungle", N_TALL), ("tree_leafes_great", N_TALL),
        ("tree_dead", N_DEAD), ("tree_burned", N_DEAD), ("tree_wasteland", N_DEAD), ("tree_swamp", N_DEADMOSS),
        ("tree_almond", N_SMALL), ("tree_fruit", N_SMALL), ("tree_leafes_short", N_SMALL), ("tree_leafes_small", N_SMALL),
        ("tree_leaves_normal", N_BROAD), ("tree_leaves_forest", N_BROAD), ("tree_leafes", N_BROAD), ("tree_central", N_BROAD), ("tree_willow", N_BROAD),
    };
    static string[] keepPrefixes;
    // Unique trees keep Darkfall's own model + original collision (Tools\ref\tree_keep.txt, one name prefix per line).
    public static bool KeepDarkfallTree(string mesh)
    {
        if (keepPrefixes == null)
        {
            var path = DFPaths.Combine(DFPaths.WorldRef, "tree_keep.txt");
            keepPrefixes = File.Exists(path) ? File.ReadAllLines(path).Select(l => l.Trim()).Where(l => l.Length > 0 && !l.StartsWith("#")).ToArray() : new string[0];
        }
        return keepPrefixes.Any(k => mesh.StartsWith(k));
    }
    // Darkfall's own model: the unique trees, and any tree type no natural rule covers (its collision stays the original,
    // so a Gaia tree there would not match it).
    public static bool UsesDarkfallModel(string mesh) => KeepDarkfallTree(mesh) || NaturalTree(mesh) == null;
    public static GameObject NaturalTree(string mesh)
    {
        if (KeepDarkfallTree(mesh)) return null;
        foreach (var r in NaturalRules)
        {
            if (!mesh.StartsWith(r.key)) continue;
            var found = r.prefabs.Select(Prefab).Where(x => x != null).ToList();
            if (found.Count == 0) return null;
            float dfH = Mathf.Max(1, TypeHeight(mesh));
            float Err(GameObject x) => Mathf.Abs(Mathf.Log(dfH / Mathf.Max(1, PrefabBounds(x).size.y)));
            float best = found.Min(Err);
            // among the prefabs within 25 % of the best fit, pick by type name so neighbouring types differ
            var near = found.Where(x => Err(x) <= best + 0.25f).ToList();
            return near[(int)(Hash(StableHash(mesh)) % (uint)near.Count)];
        }
        return null;
    }
    // Uniform scale toward Darkfall's height, kept within what still looks like the Gaia tree's own size.
    public static float NaturalScale(GameObject prefab, float dfH) => Mathf.Clamp(dfH / Mathf.Max(1, PrefabBounds(prefab).size.y), 0.75f, 1.5f);
    static Dictionary<string, float> typeHeights;
    static float TypeHeight(string mesh)
    {
        if (typeHeights == null)
        {
            typeHeights = new Dictionary<string, float>();
            foreach (var dir in Directory.GetDirectories(ExportRoot))
            {
                var csv = Path.Combine(dir, "placements.csv"); if (!File.Exists(csv)) continue;
                foreach (var line in File.ReadLines(csv).Skip(1))
                {
                    var f = line.Split(','); if (f.Length < 17 || (f[0] != "tree" && f[0] != "bush") || typeHeights.ContainsKey(f[1])) continue;
                    typeHeights[f[1]] = F(f[15]) - F(f[12]);
                }
            }
        }
        return typeHeights.TryGetValue(mesh, out var h) ? h : 10;
    }

    // Darkfall's own models for the unique trees, at Darkfall's exact placement (their collision is the original).
    // A tree whose model failed to export falls back to a Gaia tree in PlaceVegetation.
    static readonly HashSet<string> dfTreeModels = new HashSet<string>();
    static void PlaceDarkfallTrees(List<Placement> placements, Dictionary<string, Material> mats, Transform parent)
    {
        dfTreeModels.Clear();
        Transform holder = null; var prefabs = new Dictionary<string, GameObject>();
        foreach (var p in placements.Where(p => p.cat == "tree" && UsesDarkfallModel(p.mesh)))
        {
            if (!prefabs.TryGetValue(p.mesh, out var prefab)) prefabs[p.mesh] = prefab = MeshPrefab(p.mesh, mats, false);
            if (prefab == null) continue;
            if (holder == null) { holder = new GameObject("Trees (Darkfall models)").transform; holder.SetParent(parent, false); }
            var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab, holder);
            go.transform.SetPositionAndRotation(p.pos, p.rot);
            dfTreeModels.Add(p.mesh);
        }
        foreach (var g in placements.Where(p => p.cat == "tree" && dfTreeModels.Contains(p.mesh)).GroupBy(p => p.mesh))
            manifest.Add($"tree,{g.Key},{DFShared}/Prefabs/{g.Key}.prefab (Darkfall model, original collision),{g.Count()}");
    }

    static string SafeName(string s) => Regex.Replace(s, @"[^\w\-]+", "_");

    static GameObject FatTrunk(GameObject prefab, Placement p, float hs, float ws)
    {
        if (prefab == null || NotUpright.IsMatch(p.mesh)) return prefab;
        var prof = TrunkProfile(p.mesh);
        if (prof == null || prof.Length == 0 || prof[0].w > 8) return prefab; // no trunk, or a root mass / cluster no single trunk can fill
        var path = $"{AssetRoot}/Shared/Fat/{prefab.name}__{SafeName(p.mesh)}.prefab";
        if (fatCache.TryGetValue(path, out var cached)) return cached;
        var existing = AssetDatabase.LoadAssetAtPath<GameObject>(path);
        if (existing != null) return fatCache[path] = existing;
        Directory.CreateDirectory($"{AssetRoot}/Shared/Fat/Mesh");

        // work in instance space: the tree at the origin, scaled as the terrain will scale it, so metres are world metres
        var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab);
        PrefabUtility.UnpackPrefabInstance(go, PrefabUnpackMode.Completely, InteractionMode.AutomatedAction);
        var rootScale = go.transform.localScale;
        go.transform.SetPositionAndRotation(Vector3.zero, Quaternion.identity);
        go.transform.localScale = Vector3.Scale(rootScale, new Vector3(ws, hs, ws));
        // vertex-poor meshes are billboards / impostor cards: bending those would only warp the card
        var filters = go.GetComponentsInChildren<MeshFilter>().Where(f => f.sharedMesh != null && f.GetComponent<MeshRenderer>() && f.sharedMesh.vertexCount >= 64).ToList();

        // Gaia's trunk axis (bark at 0.3-2.5 m) and its radius per metre of height (median: branches don't widen it much)
        var barkW = new List<Vector3>();
        foreach (var f in filters)
        {
            var mats = f.GetComponent<MeshRenderer>().sharedMaterials; var m = f.sharedMesh; var v = m.vertices;
            for (int s = 0; s < m.subMeshCount && s < mats.Length; s++)
            {
                if (mats[s] == null || !BarkName.IsMatch(mats[s].name)) continue;
                foreach (int idx in m.GetIndices(s).Distinct()) barkW.Add(f.transform.TransformPoint(v[idx]));
            }
        }
        var axisPts = barkW.Where(w => w.y > 0.3f && w.y < 2.5f).ToList();
        if (axisPts.Count == 0) { UnityEngine.Object.DestroyImmediate(go); Debug.Log($"[DFWorld] fat trunk: no bark near the ground on {prefab.name}"); return fatCache[path] = prefab; }
        var axis = new Vector2(axisPts.Average(q => q.x), axisPts.Average(q => q.z));
        var buckets = new Dictionary<int, List<float>>();
        foreach (var w in barkW)
        {
            int k = Mathf.FloorToInt(w.y); if (k < 0) continue;
            if (!buckets.TryGetValue(k, out var l)) buckets[k] = l = new List<float>();
            l.Add((new Vector2(w.x, w.z) - axis).magnitude);
        }
        var gaiaR = buckets.ToDictionary(kv => kv.Key, kv => { var o = kv.Value.OrderBy(x => x).ToList(); return o[o.Count / 2]; });
        float Gaia(float h) { int k = Mathf.Max(0, Mathf.FloorToInt(h)); for (int d = 0; d < 6; d++) { if (gaiaR.TryGetValue(k - d, out var r)) return r; if (gaiaR.TryGetValue(k + d, out r)) return r; } return 0; }
        // Darkfall trunk centre (x, z) + radius at height h, held below the first slice and above the last
        Vector3 Df(float h)
        {
            if (h <= prof[0].x) return new Vector3(prof[0].y, prof[0].z, prof[0].w);
            for (int i = 1; i < prof.Length; i++)
                if (h <= prof[i].x) { var a = Vector4.Lerp(prof[i - 1], prof[i], (h - prof[i - 1].x) / Mathf.Max(0.001f, prof[i].x - prof[i - 1].x)); return new Vector3(a.y, a.z, a.w); }
            var t = prof[prof.Length - 1]; return new Vector3(t.y, t.z, t.w);
        }
        float top = prof[prof.Length - 1].x;
        float Push(float h) // the missing radius; above the last slice it fades out over 4 m, no step in the bark
        {
            h = Mathf.Max(0.5f, h);
            var c = Df(Mathf.Min(h, top)); float d = Mathf.Max(0, c.z - Gaia(Mathf.Min(h, top)));
            return h <= top ? d : d * Mathf.Clamp01(1 - (h - top) / 4f);
        }
        Vector2 Shift(float h) { var c = Df(Mathf.Max(0.5f, h)); return Vector2.ClampMagnitude(new Vector2(c.x, c.y) - axis, 4f); }
        float maxPush = 0, maxShift = 0;
        for (float h = 0.5f; h <= top; h += 1) { maxPush = Mathf.Max(maxPush, Push(h)); maxShift = Mathf.Max(maxShift, Shift(h).magnitude); }
        if (maxPush < 0.2f && maxShift < 0.3f) { UnityEngine.Object.DestroyImmediate(go); return fatCache[path] = prefab; } // Gaia's trunk already fills it

        foreach (var f in filters)
        {
            var src = f.sharedMesh;
            var mp = $"{AssetRoot}/Shared/Fat/Mesh/{SafeName(src.name)}__{SafeName(p.mesh)}_{hs:F2}x{ws:F2}.asset";
            var m = AssetDatabase.LoadAssetAtPath<Mesh>(mp);
            if (m == null)
            {
                m = UnityEngine.Object.Instantiate(src); m.name = Path.GetFileNameWithoutExtension(mp);
                var v = m.vertices;
                for (int i = 0; i < v.Length; i++)
                {
                    var w = f.transform.TransformPoint(v[i]);
                    var r = new Vector2(w.x, w.z) - axis; float d = Push(w.y);
                    var o = Shift(w.y) + (r.sqrMagnitude > 1e-6f ? r.normalized * d : Vector2.zero);
                    w.x += o.x; w.z += o.y; v[i] = f.transform.InverseTransformPoint(w);
                }
                m.vertices = v; m.RecalculateBounds();
                MeshUtility.SetMeshCompression(m, ModelImporterMeshCompression.Low);
                AssetDatabase.CreateAsset(m, mp);
            }
            f.sharedMesh = m;
        }
        go.transform.localScale = rootScale;
        foreach (var g in go.GetComponentsInChildren<LODGroup>()) g.RecalculateBounds();
        var saved = PrefabUtility.SaveAsPrefabAsset(go, path);
        UnityEngine.Object.DestroyImmediate(go);
        manifest?.Add($"fat trunk,{p.mesh},{prefab.name},push {maxPush:F2} m shift {maxShift:F2} m");
        return fatCache[path] = saved;
    }

    // Fat-trunk variants, after every copy has all tinted variants (world_build.ps1 "fat" step): copy k makes the ones
    // whose Gaia prefab + Darkfall type hashes to k (tint-independent), so each bent mesh asset is created exactly once.
    public static void PrepareFat()
    {
        Debug.Log("[DFWorld] fat trunks retired 2026-10-28 (natural trees + new game collision instead) - nothing to prepare");
        if (!Environment.GetCommandLineArgs().Contains("-dfForceFat")) return;
        var args = Environment.GetCommandLineArgs();
        int worker = 0, workers = 1;
        for (int i = 0; i < args.Length - 1; i++)
        {
            if (args[i] == "-dfWorldWorker") worker = int.Parse(args[i + 1]);
            if (args[i] == "-dfWorldWorkers") workers = int.Parse(args[i + 1]);
        }
        worldMode = true; AsyncShaders(false);
        manifest = new List<string>();
        var tiles = Directory.GetDirectories(ExportRoot).Select(Path.GetFileName).Where(t => File.Exists(Path.Combine(ExportRoot, t, "meta.json"))).OrderBy(t => t).ToList();
        var done = new HashSet<string>(); int n = 0;
        foreach (var t in tiles)
        {
            foreach (var p in ReadPlacements(Path.Combine(ExportRoot, t, "placements.csv")))
            {
                if (p.cat != "tree" && p.cat != "bush") continue;
                var pf = PickVeg(p, out bool tree);
                if (pf == null || !tree || StableHash(pf.name + "__" + p.mesh) % (uint)workers != (uint)worker) continue;
                var tinted = TintedVariant(pf, p.color);
                if (!done.Add(tinted.name + "__" + p.mesh)) continue;
                VegScale(tinted, p, out float hs, out float ws);
                try { FatTrunk(tinted, p, hs, ws); } catch (Exception e) { Debug.LogError($"[DFWorld] fat trunk {tinted.name} / {p.mesh} failed: {e.Message}"); }
            }
            if (++n % 50 == 0) { AssetDatabase.SaveAssets(); EditorUtility.UnloadUnusedAssetsImmediate(); Debug.Log($"[DFWorld] fat trunks: {n}/{tiles.Count} tiles, {manifest.Count} variants"); }
        }
        AssetDatabase.SaveAssets(); AssetDatabase.Refresh();
        File.WriteAllLines(DFPaths.Combine(DFPaths.EnsureDir(DFPaths.WorldLogs), $"fat_trunks_{worker}.csv"), manifest);
        Debug.Log($"[DFWorld] fat trunks ready: {manifest.Count} variants from {done.Count} tree / type pairs");
    }

    // True when a Darkfall rock colour is plainly off neutral-grey (snow = light, desert = warm, obsidian = near-black,
    // magma = orange); only those are worth tinting. The bulk grey / dark rocks already match Gaia granite.
    static bool RockNeedsTint(Color c)
    {
        float lum = 0.2126f * c.r + 0.7152f * c.g + 0.0722f * c.b;
        float chroma = c.maxColorComponent - Mathf.Min(c.r, Mathf.Min(c.g, c.b));
        return lum > 0.5f || lum < 0.12f || chroma > 0.12f;
    }

    // A copy of a Gaia stone prefab tinted toward a Darkfall rock colour (whole stone, not just leaves). Returns the
    // base prefab unchanged for ordinary grey rocks, so most rocks make no new asset.
    static GameObject TintedRock(GameObject prefab, Color dfRock)
    {
        if (prefab == null || dfRock.maxColorComponent <= 0 || !RockNeedsTint(dfRock)) return prefab;
        var key = VegKey(dfRock).Substring(1);
        Directory.CreateDirectory($"{AssetRoot}/Shared/Rock");
        var path = $"{AssetRoot}/Shared/Rock/{prefab.name}_{key}.prefab";
        var existing = AssetDatabase.LoadAssetAtPath<GameObject>(path);
        if (existing != null) return existing;
        var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab);
        PrefabUtility.UnpackPrefabInstance(go, PrefabUnpackMode.Completely, InteractionMode.AutomatedAction);
        foreach (var r in go.GetComponentsInChildren<Renderer>())
        {
            var mats = r.sharedMaterials;
            for (int i = 0; i < mats.Length; i++)
            {
                var m = mats[i]; if (m == null) continue;
                var mp = $"{AssetRoot}/Shared/Rock/{m.name}_{key}.mat";
                var tm = AssetDatabase.LoadAssetAtPath<Material>(mp);
                if (tm == null)
                {
                    tm = new Material(m);
                    var tex = m.HasProperty("_BaseMap") ? m.GetTexture("_BaseMap") : m.mainTexture;
                    var baseCol = m.HasProperty("_BaseColor") ? m.GetColor("_BaseColor") : Color.white;
                    var have = tex != null ? MeanColor(tex, false) * baseCol : baseCol;
                    var tint = TameTint(MatchTint(have, new Color(dfRock.r, dfRock.g, dfRock.b), 0.55f), 0.6f, 1.7f, 0.5f);
                    if (tm.HasProperty("_BaseColor")) tm.SetColor("_BaseColor", baseCol * tint);
                    if (tm.HasProperty("_Color")) tm.SetColor("_Color", baseCol * tint);
                    AssetDatabase.CreateAsset(tm, mp);
                }
                mats[i] = tm;
            }
            r.sharedMaterials = mats;
        }
        var saved = PrefabUtility.SaveAsPrefabAsset(go, path);
        UnityEngine.Object.DestroyImmediate(go);
        return saved;
    }

    // Tiles that make up the snow island (ref/snow_island.json): their sand / dirt / beach ground is forced to snow so
    // the whole island reads as snow, matching Darkfall's intent.
    static HashSet<string> snowIsland;
    static bool IsSnowIsland(string tile)
    {
        if (snowIsland == null)
        {
            snowIsland = new HashSet<string>();
            var p = DFPaths.Combine(DFPaths.WorldRef, "snow_island.json");
            if (File.Exists(p)) foreach (System.Text.RegularExpressions.Match m in System.Text.RegularExpressions.Regex.Matches(File.ReadAllText(p), "\"([A-Z]+[0-9]+)\"")) snowIsland.Add(m.Groups[1].Value);
        }
        return snowIsland.Contains(tile.ToUpperInvariant());
    }

    // Gaia ground set for a Darkfall ground layer on a given tile (with the snow-island override).
    static (string gaia, float tileSize, bool forcedSnow) GroundRuleFor(string tile, Layer l)
    {
        var name = l.name.ToLowerInvariant();
        if (IsSnowIsland(tile) && !name.Contains("rock") && !name.Contains("snow") && !name.Contains("stone_tiles") && !name.Contains("lava"))
            return ("PW_SnowCover", 12, true);  // sand / dirt / beach / grass on the snow island -> snow
        var rule = GroundRules.FirstOrDefault(r => l.name.Contains(r.key));
        return rule.gaia == null ? ("PW_Forest_Floor_Dense", 10, false) : (rule.gaia, rule.tile, false);
    }

    static TerrainLayer GaiaLayer(string set, float tile)
    {
        var parts = set.Split('|'); // "Diffuse|Normal" for non-Gaia naming (BIG Environment Pack)
        var path = $"{AssetRoot}/Shared/TL_{parts[0]}.terrainlayer";
        var tl = AssetDatabase.LoadAssetAtPath<TerrainLayer>(path);
        if (tl != null) return tl;
        tl = parts.Length == 2
            ? new TerrainLayer { diffuseTexture = FindAsset<Texture2D>(parts[0]), normalMapTexture = FindAsset<Texture2D>(parts[1]), tileSize = new Vector2(tile, tile) }
            : new TerrainLayer { diffuseTexture = FindAsset<Texture2D>(set + "_D"), normalMapTexture = FindAsset<Texture2D>(set + "_N"), tileSize = new Vector2(tile, tile) };
        if (tl.diffuseTexture == null) Debug.LogWarning("[DFWorld] ground texture not found: " + set);
        if (tl.normalMapTexture != null) EnsureNormalMap(tl.normalMapTexture);
        tl.normalScale = 1; tl.smoothness = 0.1f;
        AssetDatabase.CreateAsset(tl, path);
        return tl;
    }

    static void EnsureNormalMap(Texture2D t)
    {
        var imp = AssetImporter.GetAtPath(AssetDatabase.GetAssetPath(t)) as TextureImporter;
        if (imp != null && imp.textureType != TextureImporterType.NormalMap) { imp.textureType = TextureImporterType.NormalMap; imp.SaveAndReimport(); }
    }

    // ---------------- vegetation ----------------
    static void PlaceVegetation(Terrain terrain, Meta meta, List<Placement> placements)
    {
        var td = terrain.terrainData;
        var protos = new List<TreePrototype>(); var protoIndex = new Dictionary<GameObject, int>();
        var inst = new List<TreeInstance>(); var counts = new Dictionary<string, int>();
        int Proto(GameObject prefab)
        {
            if (!protoIndex.TryGetValue(prefab, out int i)) { i = protos.Count; protos.Add(new TreePrototype { prefab = prefab }); protoIndex[prefab] = i; }
            return i;
        }
        foreach (var p in placements.Where(p => p.cat == "tree" || p.cat == "bush"))
        {
            // Darkfall "bushes" reach 25 m: anything over 8 m is a small tree in Unity terms, not a scaled-up shrub.
            float dfTall = p.bmax.y - p.bmin.y;
            var rules = p.cat == "tree" || dfTall > 8 ? TreeRules : BushRules;
            var prefab = TintedVariant(Pick(rules, p.cat == "bush" && dfTall > 8 ? "lea_small_" + p.mesh : p.mesh, p.guid, p.cat), ShiftLeaf(p.color, p.guid));
            if (prefab == null || dfTreeModels.Contains(p.mesh)) continue;   // unique trees: Darkfall's own model (PlaceDarkfallTrees)
            float hs, ws; var natural = rules == TreeRules ? NaturalTree(p.mesh) : null;
            if (natural != null) { prefab = TintedVariant(natural, ShiftLeaf(p.color, p.guid)); hs = ws = NaturalScale(natural, p.bmax.y - p.bmin.y); }
            else VegScale(prefab, p, out hs, out ws);   // shrubs / tall Darkfall bushes: no trunk fattening any more (2026-10-28)
            var basePos = p.pos;
            float ground = terrain.SampleHeight(p.pos) + terrain.transform.position.y;
            basePos.y = Mathf.Clamp(ground - 0.15f, p.pos.y + Mathf.Min(0, p.bmin.y), p.pos.y + 0.5f);
            var local = basePos - terrain.transform.position;
            inst.Add(new TreeInstance
            {
                prototypeIndex = Proto(prefab),
                position = new Vector3(local.x / td.size.x, local.y / td.size.y, local.z / td.size.z),
                heightScale = hs, widthScale = ws, rotation = p.rot.eulerAngles.y * Mathf.Deg2Rad,
                color = Color.white, lightmapColor = Color.white,
            });
            var key = $"{p.cat},{p.mesh},{prefab.name} (Gaia; height x{hs:F2})";
            counts[key] = counts.TryGetValue(key, out int c) ? c + 1 : 1;
        }
        foreach (var kv in counts) manifest.Add($"{kv.Key},{kv.Value}");
        td.treePrototypes = protos.ToArray();
        td.SetTreeInstances(inst.ToArray(), false);
        decoProtoBase = protos.Count; decoProtos = protos; decoInstances = inst;
    }
    static int[] layerChannel; // Darkfall ground type index -> Unity terrain layer channel (set by BuildTerrain)
    static int decoProtoBase; static List<TreePrototype> decoProtos; static List<TreeInstance> decoInstances;

    static GameObject Pick((string key, string[] prefabs)[] rules, string mesh, uint guid, string what)
    {
        foreach (var r in rules)
        {
            if (!mesh.Contains(r.key)) continue;
            var found = r.prefabs.Select(Prefab).Where(x => x != null).ToArray();
            if (found.Length == 0) continue;
            return found[(int)(Hash(guid) % (uint)found.Length)];
        }
        Debug.LogWarning($"[DFWorld] no {what} prefab for {mesh}");
        return null;
    }

    static GameObject Prefab(string name)
    {
        if (prefabCache.TryGetValue(name, out var go)) return go;
        go = null;
        foreach (var g in AssetDatabase.FindAssets(name + " t:Prefab"))
        {
            var path = AssetDatabase.GUIDToAssetPath(g);
            if (Path.GetFileNameWithoutExtension(path) == name) { go = AssetDatabase.LoadAssetAtPath<GameObject>(path); break; }
        }
        if (go == null) Debug.LogWarning("[DFWorld] Gaia prefab not found: " + name);
        prefabCache[name] = go; return go;
    }

    static T FindAsset<T>(string name) where T : UnityEngine.Object
    {
        foreach (var g in AssetDatabase.FindAssets(name + " t:" + typeof(T).Name))
        {
            var path = AssetDatabase.GUIDToAssetPath(g);
            if (Path.GetFileNameWithoutExtension(path) == name) return AssetDatabase.LoadAssetAtPath<T>(path);
        }
        return null;
    }

    static Bounds PrefabBounds(GameObject prefab)
    {
        if (boundsCache.TryGetValue(prefab, out var b)) return b;
        var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab);
        go.transform.SetPositionAndRotation(Vector3.zero, Quaternion.identity); go.transform.localScale = Vector3.one;
        var rs = go.GetComponentsInChildren<Renderer>();
        b = rs.Length > 0 ? rs[0].bounds : new Bounds(Vector3.zero, Vector3.one);
        foreach (var r in rs) b.Encapsulate(r.bounds);
        UnityEngine.Object.DestroyImmediate(go);
        boundsCache[prefab] = b; return b;
    }

    // Scale a replacement so its bounds match the Darkfall object's bounds (anisotropy limited), centred the same way.
    static void FitToBounds(GameObject go, GameObject prefab, Placement p, float minAniso, float maxAniso)
    {
        var b = PrefabBounds(prefab);
        var dfSize = p.bmax - p.bmin; var dfCenter = (p.bmax + p.bmin) * 0.5f;
        var s = new Vector3(dfSize.x / Mathf.Max(0.05f, b.size.x), dfSize.y / Mathf.Max(0.05f, b.size.y), dfSize.z / Mathf.Max(0.05f, b.size.z));
        float u = Mathf.Pow(Mathf.Max(1e-4f, s.x * s.y * s.z), 1f / 3f);
        s = new Vector3(Mathf.Clamp(s.x, u * minAniso, u * maxAniso), Mathf.Clamp(s.y, u * minAniso, u * maxAniso), Mathf.Clamp(s.z, u * minAniso, u * maxAniso));
        go.transform.localScale = s;
        var offset = dfCenter - Vector3.Scale(b.center, s);
        go.transform.SetPositionAndRotation(p.pos + p.rot * offset, p.rot);
        manifest.Add($"rock,{p.mesh},{prefab.name} (Gaia; scale {s.x:F1}/{s.y:F1}/{s.z:F1}),1");
    }

    // ---------------- Darkfall meshes ----------------
    static Dictionary<string, Material> ReadMaterials(string csv)
    {
        var water = WaterMaterial();
        var outp = new Dictionary<string, Material>();
        var lit = Shader.Find("Universal Render Pipeline/Lit");
        foreach (var line in File.ReadAllLines(csv).Skip(1))
        {
            var f = line.Split(',');
            string name = f[0], tex = f[1]; bool alpha = f[2] == "1", isWater = f[3] == "1"; string shader = f.Length > 4 ? f[4].ToLowerInvariant() : "";
            if (shader.Contains("treepine")) foliageMats.Add(name);
            if (isWater && water != null) { outp[name] = water; continue; }
            if (prepareFilter != null && !prepareFilter(name.Substring(0, Math.Max(0, name.LastIndexOf("_m"))))) continue;
            var path = $"{DFShared}/Materials/{name}.mat";
            var m = AssetDatabase.LoadAssetAtPath<Material>(path);
            if (m != null && !rebuildShared) { FixCutout(m, shader); outp[name] = m; continue; }
            bool create = m == null;
            if (create) m = new Material(lit); else if (DFHdrpConvert.HD) m.shader = lit;   // HDRP pilot: rebuild from URP Lit, converted below
            Texture2D t = tex.Length > 0 ? AssetDatabase.LoadAssetAtPath<Texture2D>($"{DFShared}/Textures/{tex}") : null;
            if (t != null) { m.SetTexture("_BaseMap", t); m.SetTexture("_MainTex", t); }
            m.SetFloat("_Smoothness", 0.15f);
            // Lava / magma: self-lit so it glows like molten rock instead of a flat red plane.
            if ((shader.Contains("lava") || shader.Contains("magma") || tex.Contains("lava") || tex.Contains("magma")) && t != null)
            {
                m.SetTexture("_EmissionMap", t); m.SetColor("_EmissionColor", new Color(1.6f, 0.5f, 0.12f)); m.EnableKeyword("_EMISSION");
                m.SetColor("_BaseColor", new Color(0.5f, 0.2f, 0.08f)); m.SetFloat("_Smoothness", 0.4f);
            }
            if (shader.Contains("textureanim_16f") && t != null)
            {
                // 4x4 flipbook (window glow): show one frame, softly self-lit like the original.
                m.SetTextureScale("_BaseMap", new Vector2(0.25f, 0.25f)); m.SetTextureScale("_EmissionMap", new Vector2(0.25f, 0.25f));
                m.SetTexture("_EmissionMap", t); m.SetColor("_EmissionColor", new Color(0.55f, 0.4f, 0.22f)); m.EnableKeyword("_EMISSION");
                m.SetColor("_BaseColor", new Color(0.35f, 0.3f, 0.25f));
            }
            var imp = t != null ? AssetImporter.GetAtPath(AssetDatabase.GetAssetPath(t)) as TextureImporter : null;
            if (alpha && imp != null && imp.DoesSourceTextureHaveAlpha() && DarkfallAlphaTest(shader))
            {
                m.SetFloat("_AlphaClip", 1); m.SetFloat("_Cutoff", 0.5f); m.EnableKeyword("_ALPHATEST_ON"); m.SetFloat("_Cull", 0);
                m.renderQueue = (int)RenderQueue.AlphaTest;
            }
            else if (alpha && imp != null && imp.DoesSourceTextureHaveAlpha()) MaskSmoothness(m);
            if (DFHdrpConvert.HD) DFHdrpConvert.ConvertMaterial(m);   // HDRP pilot: URP Lit -> HDRP Lit
            if (create) AssetDatabase.CreateAsset(m, path); else EditorUtility.SetDirty(m);
            outp[name] = m;
        }
        return outp;
    }

    // Darkfall only cuts holes where the shader's technique has AlphaTestEnable = true (CKey props, tents, pines).
    // prop_alphametal / alphaglow keep a shine or glow mask in the texture alpha and are solid: clipping them shredded
    // the statues. Read straight from the original shader XML -> .teq.
    static readonly Dictionary<string, bool> alphaTestCache = new Dictionary<string, bool>();
    static string DFShaderXml => DFPaths.Combine(DFPaths.Game32, "data", "dev", "dfdata", "xml", "shader");
    static string DFShaderTeq => DFPaths.Combine(DFPaths.Game32, "data", "dev", "dfdata", "xml-files", "shaders");
    static bool DarkfallAlphaTest(string shaderXml)
    {
        shaderXml = shaderXml.ToLowerInvariant();
        if (alphaTestCache.TryGetValue(shaderXml, out var hit)) return hit;
        bool test = true; // unknown shader: keep the old behaviour
        var xml = Directory.Exists(DFShaderXml) ? Directory.GetFiles(DFShaderXml).FirstOrDefault(f => Path.GetFileName(f).ToLowerInvariant() == shaderXml) : null;
        if (xml != null)
        {
            var teq = Regex.Match(File.ReadAllText(xml), @"Value=""([^""]+\.teq)""", RegexOptions.IgnoreCase);
            var teqPath = teq.Success ? Directory.GetFiles(DFShaderTeq).FirstOrDefault(f => Path.GetFileName(f).ToLowerInvariant() == teq.Groups[1].Value.ToLowerInvariant()) : null;
            if (teqPath != null) test = Regex.IsMatch(File.ReadAllText(teqPath), @"AlphaTestEnable\s*=\s*true", RegexOptions.IgnoreCase);
        }
        return alphaTestCache[shaderXml] = test;
    }
    // Existing shared materials (not rebuilt): drop a wrong cut-out.
    static void FixCutout(Material m, string shader)
    {
        if (shader.Length == 0 || DarkfallAlphaTest(shader) || !m.IsKeywordEnabled("_ALPHATEST_ON")) return;
        m.SetFloat("_AlphaClip", 0); m.DisableKeyword("_ALPHATEST_ON"); m.SetFloat("_Cull", 2);
        m.renderQueue = (int)RenderQueue.Geometry; MaskSmoothness(m); EditorUtility.SetDirty(m);
    }
    // Solid Darkfall materials whose texture alpha is a metal / shine mask (prop_alphametal, alphaglow): use it as
    // URP smoothness so metal trims and polished stone catch the light where Darkfall's shader made them shine.
    static void MaskSmoothness(Material m)
    {
        m.SetFloat("_SmoothnessTextureChannel", 1); m.EnableKeyword("_SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A");
        m.SetFloat("_Smoothness", 0.6f); m.SetFloat("_Metallic", 0f);
    }

    // URP stamps a version block into every material the first time it imports it; builds / play mode then re-save
    // the generator's materials. Import + save them here once so the project stays clean.
    // -executeMethod DFWorldGen.StampMaterials
    public static void StampMaterials()
    {
        var mats = AssetDatabase.FindAssets("t:Material", new[] { AssetRoot }).Select(AssetDatabase.GUIDToAssetPath)
            .Where(pth => !File.ReadAllText(pth).Contains("  version: ")).ToList();
        foreach (var pth in mats) AssetDatabase.ImportAsset(pth, ImportAssetOptions.ForceUpdate);
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFWorld] stamped {mats.Count} materials");
    }
    // One-off repair of the shared Darkfall materials (cut-out only for real alpha-test shaders) without a rebuild.
    // -executeMethod DFWorldGen.FixMaterialAlpha
    public static void FixMaterialAlpha()
    {
        int n = 0;
        foreach (var csv in Directory.GetFiles(ExportRoot, "materials.csv", SearchOption.AllDirectories))
            foreach (var line in File.ReadAllLines(csv).Skip(1))
            {
                var f = line.Split(','); if (f.Length < 5) continue;
                var m = AssetDatabase.LoadAssetAtPath<Material>($"{DFShared}/Materials/{f[0]}.mat");
                if (m == null || !m.IsKeywordEnabled("_ALPHATEST_ON") || DarkfallAlphaTest(f[4])) continue;
                FixCutout(m, f[4]); n++;
            }
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFWorld] FixMaterialAlpha: {n} materials made solid (texture alpha -> smoothness)");
        StampMaterials();
    }

    // Gaia's own ocean shader (Gaia Ocean.mat) needs Gaia's runtime water system (PWS_WaterSystem) and renders white
    // without it, so Darkfall's lakes / rivers get a URP transparent water using Gaia's wave normal maps.
    static Material WaterMaterial()
    {
        var path = $"{AssetRoot}/Shared/DF_GaiaWater.mat";
        var m = AssetDatabase.LoadAssetAtPath<Material>(path);
        if (m != null) return m;
        m = new Material(Shader.Find("Universal Render Pipeline/Lit"));
        m.SetFloat("_Surface", 1); m.SetFloat("_Blend", 0); m.SetFloat("_ZWrite", 0);
        m.SetFloat("_SrcBlend", (float)BlendMode.SrcAlpha); m.SetFloat("_DstBlend", (float)BlendMode.OneMinusSrcAlpha);
        m.EnableKeyword("_SURFACE_TYPE_TRANSPARENT"); m.renderQueue = (int)RenderQueue.Transparent; m.SetOverrideTag("RenderType", "Transparent");
        m.SetColor("_BaseColor", new Color(0.06f, 0.16f, 0.17f, 0.82f)); m.SetFloat("_Smoothness", 0.96f); m.SetFloat("_Metallic", 0f);
        var n = FindAsset<Texture2D>("Noise_WaterWave_Med_01_N") ?? FindAsset<Texture2D>("Noise_WaterWave_Large_01_N");
        if (n != null) { EnsureNormalMap(n); m.SetTexture("_BumpMap", n); m.SetTextureScale("_BumpMap", new Vector2(40, 40)); m.SetFloat("_BumpScale", 0.35f); m.EnableKeyword("_NORMALMAP"); }
        if (DFHdrpConvert.HD) DFHdrpConvert.ConvertMaterial(m);   // HDRP pilot
        AssetDatabase.CreateAsset(m, path);
        manifest.Add($"water,lake/river/swamp surfaces,{path} (URP + Gaia wave normals),Gaia Ocean shader needs Gaia runtime");
        return m;
    }

    // Darkfall lights foliage cards (treepine*.teq) softly from both sides. URP Lit with culling off lights a card's
    // back with its front normal, so leaves facing away from the sun go almost black. Foliage subsets therefore get
    // normals bent mostly upwards (like grass cards): even, soft lighting from every side.
    static readonly HashSet<string> foliageMats = new HashSet<string>();
    static void SoftenFoliageNormals(Mesh mesh, IList<string> subMats)
    {
        var n = new List<Vector3>(); mesh.GetNormals(n);
        if (n.Count != mesh.vertexCount) { mesh.RecalculateNormals(); mesh.GetNormals(n); }
        bool changed = false;
        for (int i = 0; i < subMats.Count && i < mesh.subMeshCount; i++)
        {
            if (!foliageMats.Contains(subMats[i])) continue;
            foreach (var v in mesh.GetTriangles(i)) { n[v] = Vector3.Normalize(Vector3.Lerp(n[v], Vector3.up, 0.8f)); }
            changed = true;
        }
        if (changed) { mesh.SetNormals(n); mesh.RecalculateTangents(); }
    }

    // Fixes the foliage normals of the Darkfall meshes already imported, in place (asset GUIDs and every tile scene
    // that uses them stay valid). Batch: -executeMethod DFWorldGen.FixFoliageMeshes
    // Makes already-imported lava / magma Darkfall materials self-lit, in place (GUIDs and prefab refs stay valid).
    public static void FixLavaMaterials()
    {
        int n = 0;
        foreach (var guid in AssetDatabase.FindAssets("t:Material", new[] { DFShared + "/Materials" }))
        {
            var path = AssetDatabase.GUIDToAssetPath(guid);
            var m = AssetDatabase.LoadAssetAtPath<Material>(path);
            var tex = m != null && m.HasProperty("_BaseMap") ? m.GetTexture("_BaseMap") : null;
            if (tex == null) continue;
            var nm = tex.name.ToLowerInvariant();
            if (!nm.Contains("lava") && !nm.Contains("magma")) continue;
            m.SetTexture("_EmissionMap", tex); m.SetColor("_EmissionColor", new Color(1.6f, 0.5f, 0.12f)); m.EnableKeyword("_EMISSION");
            m.SetColor("_BaseColor", new Color(0.5f, 0.2f, 0.08f)); m.SetFloat("_Smoothness", 0.4f); EditorUtility.SetDirty(m); n++;
        }
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFWorld] lava/magma materials made emissive: {n}");
    }

    public static void FixFoliageMeshes()
    {
        foreach (var dir in Directory.GetDirectories(ExportRoot))
        {
            var csv = Path.Combine(dir, "materials.csv"); if (!File.Exists(csv)) continue;
            foreach (var line in File.ReadAllLines(csv).Skip(1)) { var f = line.Split(','); if (f.Length > 4 && f[4].ToLowerInvariant().Contains("treepine")) foliageMats.Add(f[0]); }
        }
        var meshes = foliageMats.Select(m => m.Substring(0, m.LastIndexOf("_m"))).Distinct().ToList();
        int done = 0;
        foreach (var name in meshes)
        {
            var mesh = AssetDatabase.LoadAssetAtPath<Mesh>($"{DFShared}/Meshes/{name}.asset");
            if (mesh == null) continue;
            var subMats = Enumerable.Range(0, mesh.subMeshCount).Select(i => $"{name}_m{i}").ToList();
            SoftenFoliageNormals(mesh, subMats); EditorUtility.SetDirty(mesh); done++;
        }
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFWorld] softened foliage normals on {done} Darkfall meshes");
    }

    // Parses the OBJ written by export.py (shared v/vt/vn index, one usemtl per subset) into a Mesh asset + prefab.
    static GameObject MeshPrefab(string name, Dictionary<string, Material> mats, bool collider)
    {
        var prefabPath = $"{DFShared}/Prefabs/{name}.prefab";
        if (!rebuildShared) { var existing = AssetDatabase.LoadAssetAtPath<GameObject>(prefabPath); if (existing != null) return existing; }
        var objPath = Path.Combine(SharedExport, "meshes", name + ".obj");
        if (!File.Exists(objPath)) return null;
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
                subs[subs.Count - 1].Add(a); subs[subs.Count - 1].Add(c); subs[subs.Count - 1].Add(b); // undo the OBJ winding flip
            }
        }
        var mesh = new Mesh { name = name, indexFormat = v.Count > 65000 ? IndexFormat.UInt32 : IndexFormat.UInt16 };
        mesh.SetVertices(v);
        if (vt.Count == v.Count) mesh.SetUVs(0, vt);
        mesh.subMeshCount = subs.Count;
        for (int i = 0; i < subs.Count; i++) mesh.SetTriangles(subs[i], i);
        if (vn.Count == v.Count) mesh.SetNormals(vn); else mesh.RecalculateNormals();
        mesh.RecalculateBounds(); mesh.RecalculateTangents();
        SoftenFoliageNormals(mesh, subMats);
        var meshPath = $"{DFShared}/Meshes/{name}.asset";
        AssetDatabase.DeleteAsset(meshPath); AssetDatabase.CreateAsset(mesh, meshPath);
        var go = new GameObject(name);
        go.AddComponent<MeshFilter>().sharedMesh = mesh;
        var mr = go.AddComponent<MeshRenderer>();
        mr.sharedMaterials = subMats.Select(n => mats.TryGetValue(n, out var m) ? m : null).ToArray();
        if (collider && mesh.vertexCount > 3) go.AddComponent<MeshCollider>().sharedMesh = mesh;
        var prefab = PrefabUtility.SaveAsPrefabAsset(go, prefabPath);
        UnityEngine.Object.DestroyImmediate(go);
        return prefab;
    }

    // ---------------- procedural detail ----------------
    static void PaintDetails(Terrain terrain, Meta meta, string src, List<Placement> all, List<Placement> footprints, Transform root)
    {
        var td = terrain.terrainData; int R = 1024; var rnd = new System.Random(1234);
        // Masks on a 1 m grid: blocked = footprints (+1.5 m), roads (stone tiles / sand / pebbles), slope > 32 deg.
        var blocked = new bool[R, R];
        foreach (var p in footprints)
        {
            bool rock = p.cat == "rock";   // rocks are round: an oval with a small ragged margin, not a box + 1.5 m
            var c = (p.bmin + p.bmax) * 0.5f; var e = (p.bmax - p.bmin) * 0.5f + (rock ? new Vector3(0.3f, 0, 0.3f) : new Vector3(1.5f, 0, 1.5f));
            if (e.x * e.z > 250000) continue; // tile-sized meshes (water, decals) don't block
            float r = Mathf.Sqrt(e.x * e.x + e.z * e.z);
            var wc = p.pos + p.rot * c;
            int x0 = Mathf.FloorToInt(wc.x - r - meta.corner_x), x1 = Mathf.CeilToInt(wc.x + r - meta.corner_x);
            int z0 = Mathf.FloorToInt(wc.z - r - meta.corner_z), z1 = Mathf.CeilToInt(wc.z + r - meta.corner_z);
            var inv = Quaternion.Inverse(p.rot);
            for (int z = Mathf.Max(0, z0); z <= Mathf.Min(R - 1, z1); z++)
                for (int x = Mathf.Max(0, x0); x <= Mathf.Min(R - 1, x1); x++)
                {
                    var l = inv * (new Vector3(x + meta.corner_x + 0.5f, wc.y, z + meta.corner_z + 0.5f) - p.pos);
                    if (rock)
                    {
                        float dx = (l.x - c.x) / Mathf.Max(0.1f, e.x), dz = (l.z - c.z) / Mathf.Max(0.1f, e.z);
                        if (dx * dx + dz * dz <= 1f - (Hash((uint)(x * 73856093) ^ (uint)(z * 19349663)) % 1000) / 3000f) blocked[z, x] = true;
                    }
                    else if (Mathf.Abs(l.x - c.x) <= e.x && Mathf.Abs(l.z - c.z) <= e.z) blocked[z, x] = true;
                }
        }
        var am = td.GetAlphamaps(0, 0, td.alphamapWidth, td.alphamapHeight);
        // Weight of the Unity layer channels that hold any of the given Darkfall ground types (each channel counted once).
        var chanCache = new Dictionary<string, int[]>();
        float W(int z, int x, params string[] keys)
        {
            var id = string.Join("|", keys);
            if (!chanCache.TryGetValue(id, out var ch))
                chanCache[id] = ch = Enumerable.Range(0, meta.layers.Length).Where(k => keys.Any(key => meta.layers[k].name.Contains(key))).Select(k => layerChannel[k]).Distinct().ToArray();
            float s = 0; foreach (var c in ch) s += am[z, x, c]; return s;
        }
        // Slope in degrees from the 1 m height grid (same samples Unity uses).
        var hs = td.GetHeights(0, 0, td.heightmapResolution, td.heightmapResolution); float hy = td.size.y;
        var steep = new float[R, R];
        for (int z = 0; z < R; z++) for (int x = 0; x < R; x++)
        {
            float dx = (hs[z, x + 1] - hs[z, x] + hs[z + 1, x + 1] - hs[z + 1, x]) * 0.5f * hy;
            float dz = (hs[z + 1, x] - hs[z, x] + hs[z + 1, x + 1] - hs[z, x + 1]) * 0.5f * hy;
            steep[z, x] = Mathf.Atan(Mathf.Sqrt(dx * dx + dz * dz)) * Mathf.Rad2Deg;
        }
        // Ground-type weights used below, computed once per cell.
        var wGrass = new float[R, R]; var wDirt = new float[R, R]; var wRoad = new float[R, R]; var wPath = new float[R, R]; var wWet = new float[R, R]; var wBarren = new float[R, R];
        for (int z = 0; z < R; z++) for (int x = 0; x < R; x++)
        {
            wGrass[z, x] = W(z, x, "grass"); wDirt[z, x] = W(z, x, "dirt", "swamp", "forestfloor");
            wRoad[z, x] = W(z, x, "stone_tiles", "sand", "pebbles", "rock"); wPath[z, x] = W(z, x, "stone_tiles", "sand"); wWet[z, x] = W(z, x, "swamp", "pebbles");
            wBarren[z, x] = W(z, x, "snow", "lava", "volcanic", "burned"); // ground where lush green detail does not belong
        }
        // Distance-to-tree field (coarse) so ferns / logs cluster in the forest.
        var near = new bool[R / 4, R / 4];
        foreach (var p in all.Where(p => p.cat == "tree" || p.cat == "bush"))
        {
            int cx = (int)((p.pos.x - meta.corner_x) / 4), cz = (int)((p.pos.z - meta.corner_z) / 4);
            for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++)
            { int x = cx + dx, z = cz + dz; if (x >= 0 && z >= 0 && x < R / 4 && z < R / 4) near[z, x] = true; }
        }
        // Water surfaces: low swamp / lake rim -> river rocks.
        float lakeLevel = float.MaxValue;
        var waterMeshes = all.Where(p => p.cat == "water").ToList();

        // Grass + flower detail layers (terrain details, Gaia grass cards).
        var dps = new List<DetailPrototype>();
        foreach (var g in GrassDetails)
        {
            // Gaia grass card texture on a crossed-quad mesh, drawn as GPU-instanced terrain detail. (Gaia's Flora detail
            // materials need Flora's runtime and render black without it.)
            var tex = FindAsset<Texture2D>(g.tex); if (tex == null) continue;
            var quad = CrossQuad();
            var matPath = $"{AssetRoot}/Shared/DF_Grass_{g.tex}.mat";
            var mat = AssetDatabase.LoadAssetAtPath<Material>(matPath);
            if (mat == null)
            {
                mat = new Material(Shader.Find("Universal Render Pipeline/Simple Lit"));
                mat.SetTexture("_BaseMap", tex); mat.SetFloat("_AlphaClip", 1); mat.SetFloat("_Cutoff", 0.45f); mat.EnableKeyword("_ALPHATEST_ON");
                mat.SetFloat("_Cull", 0); mat.renderQueue = (int)RenderQueue.AlphaTest; mat.enableInstancing = true;
                // Darkfall's grass_normal texture mean (inventory.json) as the target colour.
                var gt = MatchTint(MeanColor(tex, true), new Color(0.28f, 0.33f, 0.14f), 0.7f);
                mat.SetColor("_BaseColor", new Color(gt.r, gt.g, gt.b, 1));
                if (DFHdrpConvert.HD) DFHdrpConvert.ConvertMaterial(mat);   // HDRP pilot
                AssetDatabase.CreateAsset(mat, matPath);
            }
            var pfPath = $"{AssetRoot}/Shared/Detail_{g.tex}.prefab";
            var pf = AssetDatabase.LoadAssetAtPath<GameObject>(pfPath);
            if (pf == null)
            {
                var tmp = new GameObject("Detail_" + g.tex); tmp.AddComponent<MeshFilter>().sharedMesh = quad; tmp.AddComponent<MeshRenderer>().sharedMaterial = mat;
                pf = PrefabUtility.SaveAsPrefabAsset(tmp, pfPath); UnityEngine.Object.DestroyImmediate(tmp);
            }
            dps.Add(new DetailPrototype
            {
                prototype = pf, renderMode = DetailRenderMode.VertexLit, usePrototypeMesh = true, useInstancing = true,
                minWidth = g.w * 0.7f, maxWidth = g.w * 1.3f, minHeight = g.h * 0.7f, maxHeight = g.h * 1.3f,
                healthyColor = new Color(0.85f, 0.95f, 0.8f), dryColor = new Color(0.8f, 0.75f, 0.55f), noiseSpread = 0.3f,
            });
            manifest.Add($"procedural,grass detail,{g.tex} (Gaia terrain detail),density from Darkfall grass/dirt splat");
        }
        td.SetDetailScatterMode(DetailScatterMode.InstanceCountMode); // Unity 6 default is coverage (0-255); we paint instance counts
        td.SetDetailScatterMode(DetailScatterMode.InstanceCountMode); // Unity 6 default is coverage (0-255); we paint instance counts
        td.SetDetailResolution(R, 32); td.detailPrototypes = dps.ToArray();
        var layers = new int[dps.Count][,]; for (int i = 0; i < dps.Count; i++) layers[i] = new int[R, R];
        for (int z = 0; z < R; z++) for (int x = 0; x < R; x++)
        {
            if (blocked[z, x] || steep[z, x] > 32 || wBarren[z, x] > 0.4f) continue; // no green grass on snow / lava / burned
            float grass = wGrass[z, x], dirt = wDirt[z, x], road = wRoad[z, x];
            if (road > 0.2f) continue;
            float dens = (grass * 1.3f + dirt * 0.06f) * (1 - wBarren[z, x]); dens *= 1 - road;
            // polish 2026-10-28: clumped, not even - dense tufts (~10 m) with thinner gaps, a little denser on average
            float clump = Mathf.PerlinNoise(x * 0.09f + 11.3f, z * 0.09f + 7.1f) * 0.7f + Mathf.PerlinNoise(x * 0.31f + 3.7f, z * 0.31f + 1.9f) * 0.3f;
            dens *= Mathf.Lerp(0.35f, 1.95f, Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.28f, 0.72f, clump))) * 1.15f;
            float n = Mathf.PerlinNoise(x * 0.05f, z * 0.05f);
            if (dens <= 0.05f) continue;
            if (dps.Count > 0) layers[0][z, x] = Mathf.RoundToInt(dens * 7 * (0.5f + n));
            if (dps.Count > 1) layers[1][z, x] = Mathf.RoundToInt(dens * 4 * (1.2f - n));
            if (dps.Count > 2) layers[2][z, x] = Mathf.RoundToInt(dens * 2 * n);
            if (dps.Count > 3) layers[3][z, x] = Mathf.RoundToInt(dens * 2 * (1 - n));
            float flowers = grass * Mathf.Clamp01(Mathf.PerlinNoise(x * 0.02f + 50, z * 0.02f) * 2 - 0.9f);
            for (int i = 4; i < dps.Count; i++) layers[i][z, x] = rnd.NextDouble() < flowers * 0.35 ? 1 : 0;
        }
        for (int i = 0; i < dps.Count; i++) td.SetDetailLayer(0, 0, i, layers[i]);

        // Ferns / flowers / logs / river rocks as extra terrain tree instances (no Darkfall counterpart).
        var protos = decoProtos; var inst = decoInstances;
        int AddProto(string n) { var pf = Prefab(n); if (pf == null) return -1; int i = protos.FindIndex(pp => pp.prefab == pf); if (i >= 0) return i; protos.Add(new TreePrototype { prefab = pf }); return protos.Count - 1; }
        var fern = FernPrefabs.Select(AddProto).Where(i => i >= 0).ToArray();
        var flower = FlowerPrefabs.Select(AddProto).Where(i => i >= 0).ToArray();
        var logs = LogPrefabs.Select(AddProto).Where(i => i >= 0).ToArray();
        var rrock = RiverRockPrefabs.Select(AddProto).Where(i => i >= 0).ToArray();
        var smallBush = SmallBushPrefabs.Select(AddProto).Where(i => i >= 0).ToArray();
        var mush = MushroomPrefabs.Select(AddProto).Where(i => i >= 0).ToArray();
        var pebble = PebblePrefabs.Select(AddProto).Where(i => i >= 0).ToArray();
        var twig = TwigPrefabs.Select(AddProto).Where(i => i >= 0).ToArray();
        int nf = 0, nfl = 0, nl = 0, nr = 0, nb = 0, nm = 0, np = 0, nt = 0;
        // polish 2026-10-28: random scale / rotation / slight tint (instance colour) on every piece of procedural dressing
        void Add(int proto, int x, int z, float s, bool lying = false)
        {
            float jx = (float)rnd.NextDouble(), jz = (float)rnd.NextDouble();
            float u = (x + jx) / R, v = (z + jz) / R;
            float tint = 0.88f + (float)rnd.NextDouble() * 0.2f, warm = ((float)rnd.NextDouble() - 0.5f) * 0.08f;
            float ws = s * (0.85f + (float)rnd.NextDouble() * 0.3f);   // slightly anisotropic
            inst.Add(new TreeInstance
            {
                prototypeIndex = proto, position = new Vector3(u, td.GetInterpolatedHeight(u, v) / td.size.y, v),
                heightScale = lying ? ws : s, widthScale = ws, rotation = (float)rnd.NextDouble() * Mathf.PI * 2,
                color = new Color(Mathf.Clamp01(tint + warm), tint, Mathf.Clamp01(tint - warm), 1), lightmapColor = Color.white,
            });
        }
        // clustered fields (~15-40 m blobs): each kind grows in its own patches instead of an even sprinkle
        float Field(int x, int z, float f, float ox, float oz) => Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.42f, 0.78f, Mathf.PerlinNoise(x * f + ox, z * f + oz)));
        for (int z = 0; z < R; z += 2) for (int x = 0; x < R; x += 2)
        {
            if (blocked[z, x] || steep[z, x] > 30 || wBarren[z, x] > 0.4f) continue; // no ferns / flowers / green bushes on snow / lava / burned
            float road = wPath[z, x]; if (road > 0.3f) continue;
            bool forest = near[z / 4, x / 4];
            float grass = wGrass[z, x], wet = wWet[z, x];
            double r = rnd.NextDouble();
            float fernP = 0.03f + 0.34f * Field(x, z, 0.055f, 3.1f, 9.4f);          // ~0.14 on average, in clumps
            if (forest && fern.Length > 0 && r < fernP) { Add(fern[rnd.Next(fern.Length)], x, z, 0.75f + (float)rnd.NextDouble() * 0.7f); nf++; }
            else if (forest && smallBush.Length > 0 && r < fernP + 0.03) { Add(smallBush[rnd.Next(smallBush.Length)], x, z, 0.6f + (float)rnd.NextDouble() * 0.5f); nb++; }
            else if (!forest && flower.Length > 0 && r < 0.02 * grass * Field(x, z, 0.04f, 41.2f, 7.7f) * 2) { Add(flower[rnd.Next(flower.Length)], x, z, 0.8f + (float)rnd.NextDouble() * 0.5f); nfl++; }
            else if (forest && logs.Length > 0 && r > 0.9975) { Add(logs[rnd.Next(logs.Length)], x, z, 0.8f + (float)rnd.NextDouble() * 0.5f, true); nl++; }
            else if (wet > 0.3f && rrock.Length > 0 && r > 1 - 0.03 * wet) { Add(rrock[rnd.Next(rrock.Length)], x, z, 0.15f + (float)rnd.NextDouble() * 0.35f); nr++; }
            // forest floor: mushrooms, pebbles and twigs, each in its own patches (independent draws)
            if (!forest) continue;
            if (mush.Length > 0 && rnd.NextDouble() < 0.025 * Field(x, z, 0.08f, 17.7f, 2.2f)) { int k = rnd.Next(mush.Length); int c = 1 + rnd.Next(3); for (int i = 0; i < c; i++) Add(mush[k], x, z, 0.6f + (float)rnd.NextDouble() * 0.6f); nm += c; }
            if (pebble.Length > 0 && rnd.NextDouble() < 0.03 * Field(x, z, 0.07f, 5.5f, 23.1f)) { Add(pebble[rnd.Next(pebble.Length)], x, z, 0.06f + (float)rnd.NextDouble() * 0.14f); np++; }
            if (twig.Length > 0 && rnd.NextDouble() < 0.035 * Field(x, z, 0.06f, 29.3f, 13.6f)) { Add(twig[rnd.Next(twig.Length)], x, z, 0.07f + (float)rnd.NextDouble() * 0.08f, true); nt++; }
        }
#if DF_HDRP
        // polish 2026-10-28: HDRP decal projectors (DFHdrpPolish.Block6 materials): puddles on flat paths / dirt and at the wet
        // shore, mud along the shore and on dirt, moss patches on the forest floor near rocks / trees, leaf litter under trees.
        // Visual only (no collision), children of the tile root (they move with the floating origin).
        if (DFHdrpConvert.HD)
        {
            Material DM(string k) => AssetDatabase.LoadAssetAtPath<Material>($"{AssetRoot}/Shared/Decals/DF_Decal_{k}.mat");
            var dPuddle = DM("Puddle"); var dMud = DM("Mud"); var dMoss = DM("Moss"); var dLeaves = DM("Leaves");
            var decals = new GameObject("Decals (HDRP)").transform; decals.SetParent(root, false);
            int nd = 0;
            void Decal(Material m, int x, int z, float size)
            {
                if (m == null || nd >= 700) return;
                float u = (x + (float)rnd.NextDouble()) / R, v = (z + (float)rnd.NextDouble()) / R;
                var wpos = terrain.transform.position + new Vector3(u * td.size.x, td.GetInterpolatedHeight(u, v), v * td.size.z);
                var go = new GameObject(m.name); go.transform.SetParent(decals, false);
                go.transform.SetPositionAndRotation(wpos + Vector3.up * 1.2f, Quaternion.LookRotation(Vector3.down, Quaternion.Euler(0, (float)rnd.NextDouble() * 360, 0) * Vector3.forward));
                var dp = go.AddComponent<UnityEngine.Rendering.HighDefinition.DecalProjector>();
                dp.material = m; float a = size * (0.8f + 0.4f * (float)rnd.NextDouble());
                dp.size = new Vector3(a, size * (0.8f + 0.4f * (float)rnd.NextDouble()), 3f); dp.pivot = new Vector3(0, 0, 1.5f);
                dp.drawDistance = 90f; dp.fadeScale = 0.85f; dp.startAngleFade = 40f; dp.endAngleFade = 65f; dp.fadeFactor = 1f;
                nd++;
            }
            for (int z = 2; z < R - 2; z += 4) for (int x = 2; x < R - 2; x += 4)
            {
                if (blocked[z, x] || steep[z, x] > 12 || wBarren[z, x] > 0.4f) continue;
                float wet = lastWet != null ? lastWet[(z / 2) * 512 + x / 2].r / 255f : 0f;
                bool forest = near[z / 4, x / 4];
                double r = rnd.NextDouble();
                float flat = steep[z, x] < 5 ? 1f : 0.3f;
                if (r < (0.0035 * (wPath[z, x] + wDirt[z, x]) + 0.02 * wet) * flat) Decal(dPuddle, x, z, 1.6f + 2.2f * (float)rnd.NextDouble());
                else if (r < 0.006 * wDirt[z, x] + 0.03 * wet) Decal(dMud, x, z, 2.5f + 3f * (float)rnd.NextDouble());
                else if (forest && r < 0.012 + 0.006 * wGrass[z, x]) Decal(dLeaves, x, z, 3f + 4f * (float)rnd.NextDouble());
                else if (forest && r < 0.02 + 0.006 * wGrass[z, x]) Decal(dMoss, x, z, 2f + 3f * (float)rnd.NextDouble());
            }
            manifest.Add($"procedural,HDRP decals (puddle / mud / leaves / moss),Shared/Decals,{nd}");
        }
#endif
        td.treePrototypes = protos.ToArray();
        td.SetTreeInstances(inst.ToArray(), true);
        manifest.Add($"procedural,ferns,{string.Join("|", FernPrefabs)},{nf}");
        manifest.Add($"procedural,undergrowth bushes,{string.Join("|", SmallBushPrefabs)},{nb}");
        manifest.Add($"procedural,flowers,{string.Join("|", FlowerPrefabs)},{nfl}");
        manifest.Add($"procedural,logs+stumps,{string.Join("|", LogPrefabs)},{nl}");
        manifest.Add($"procedural,river/swamp rocks,{string.Join("|", RiverRockPrefabs)},{nr}");
        manifest.Add($"procedural,mushrooms,{string.Join("|", MushroomPrefabs)},{nm}");
        manifest.Add($"procedural,forest pebbles,{string.Join("|", PebblePrefabs)},{np}");
        manifest.Add($"procedural,twigs,{string.Join("|", TwigPrefabs)},{nt}");
        terrain.Flush();
    }

    // Two crossed 1x1 m quads, pivot at the bottom, normals pointing up (soft grass lighting).
    static Mesh CrossQuad()
    {
        var path = $"{AssetRoot}/Shared/DF_GrassCross.asset";
        var m = AssetDatabase.LoadAssetAtPath<Mesh>(path);
        if (m != null) return m;
        m = new Mesh { name = "DF_GrassCross" };
        var v = new List<Vector3>(); var uv = new List<Vector2>(); var tri = new List<int>();
        for (int q = 0; q < 2; q++)
        {
            var d = q == 0 ? new Vector3(0.5f, 0, 0) : new Vector3(0, 0, 0.5f); int b = v.Count;
            v.AddRange(new[] { -d, d, d + Vector3.up, -d + Vector3.up }); uv.AddRange(new[] { new Vector2(0, 0), new Vector2(1, 0), new Vector2(1, 1), new Vector2(0, 1) });
            tri.AddRange(new[] { b, b + 2, b + 1, b, b + 3, b + 2 });
        }
        m.SetVertices(v); m.SetUVs(0, uv); m.SetTriangles(tri, 0); m.SetNormals(Enumerable.Repeat(Vector3.up, v.Count).ToList()); m.RecalculateBounds();
        AssetDatabase.CreateAsset(m, path);
        return m;
    }

    public static void SetupLightingPublic(Transform root) => SetupLighting(root);

    // ---------------- lighting ----------------
    static void SetupLighting(Transform root)
    {
        var sunGo = new GameObject("Sun (Gaia-style daylight)"); sunGo.transform.SetParent(root, false);
        var sun = sunGo.AddComponent<Light>(); sun.type = LightType.Directional; sun.intensity = 2.0f; sun.color = new Color(1f, 0.95f, 0.86f);
        sun.shadows = LightShadows.Soft; sun.shadowStrength = 0.9f;
        sunGo.transform.rotation = Quaternion.Euler(38, -35, 0);
        RenderSettings.sun = sun;

        var skyPath = $"{AssetRoot}/Shared/DF_GaiaSky.mat";
        var sky = AssetDatabase.LoadAssetAtPath<Material>(skyPath);
        if (sky == null)
        {
            var hdr = AssetDatabase.LoadAssetAtPath<Cubemap>(SkyHdrPath); // Gaia imports its sky HDRs as cubemaps
            sky = new Material(Shader.Find("Skybox/Cubemap")); sky.SetTexture("_Tex", hdr); sky.SetFloat("_Exposure", 1.0f);
            AssetDatabase.CreateAsset(sky, skyPath);
        }
        RenderSettings.skybox = sky;
        RenderSettings.ambientMode = AmbientMode.Skybox; RenderSettings.ambientIntensity = 1.0f;
        RenderSettings.defaultReflectionMode = DefaultReflectionMode.Skybox;
        RenderSettings.fog = true; RenderSettings.fogMode = FogMode.ExponentialSquared; RenderSettings.fogDensity = 0.0006f;
        RenderSettings.fogColor = new Color(0.62f, 0.72f, 0.80f);
        DynamicGI.UpdateEnvironment();

        var volGo = new GameObject("Global Volume (Gaia URP post)"); volGo.transform.SetParent(root, false);
        var vol = volGo.AddComponent<Volume>(); vol.isGlobal = true;
        vol.sharedProfile = AssetDatabase.LoadAssetAtPath<VolumeProfile>(PostProfilePath);

        var camGo = new GameObject("Main Camera"); camGo.tag = "MainCamera"; camGo.transform.SetParent(root, false);
        var cam = camGo.AddComponent<Camera>(); cam.farClipPlane = 4000; cam.nearClipPlane = 0.3f; cam.fieldOfView = 60;
        var urp = camGo.AddComponent<UnityEngine.Rendering.Universal.UniversalAdditionalCameraData>();
        urp.renderPostProcessing = true; urp.antialiasing = UnityEngine.Rendering.Universal.AntialiasingMode.SubpixelMorphologicalAntiAliasing;
        var rp = new GameObject("Reflection Probe"); rp.transform.SetParent(root, false);
        var probe = rp.AddComponent<ReflectionProbe>(); probe.mode = ReflectionProbeMode.Realtime; probe.size = new Vector3(2000, 1000, 2000);
        probe.refreshMode = ReflectionProbeRefreshMode.OnAwake; probe.clearFlags = ReflectionProbeClearFlags.Skybox;
        if (DFHdrpConvert.HD) DFHdrpConvert.ApplyLighting(root.gameObject.scene);   // HDRP pilot: physical sun, HDRP camera + volume
    }

    // ---------------- screenshots ----------------
    public static void Screenshots(string tile)
    {
        var scenePath = $"{AssetRoot}/Scenes/{tile}.unity";
        EditorSceneManager.OpenScene(scenePath); // always reload from disk so the shots show what was saved
        AsyncShaders(false);
        var src = Path.Combine(ExportRoot, tile);
        var meta = JsonUtility.FromJson<Meta>(File.ReadAllText(Path.Combine(src, "meta.json")));
        var pl = ReadPlacements(Path.Combine(src, "placements.csv"));
        var terrain = UnityEngine.Object.FindFirstObjectByType<Terrain>();
        var cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>();
        Directory.CreateDirectory(ShotRoot);
        // Cavern tiles have no heightmap Terrain: raycast the mesh for ground height, falling back to Darkfall placements.
        float meanY = pl.Count > 0 ? pl.Average(p => p.pos.y) : meta.min_height;
        float H(Vector3 p)
        {
            if (terrain != null) return terrain.SampleHeight(p) + terrain.transform.position.y;
            if (Physics.Raycast(new Vector3(p.x, meta.max_height + 500, p.z), Vector3.down, out var hit, 4000)) return hit.point.y;
            return meanY;
        }
        Vector3 Centroid(IEnumerable<Placement> ps) { var l = ps.ToList(); return l.Count == 0 ? new Vector3(meta.origin_x, 0, meta.origin_z) : l.Aggregate(Vector3.zero, (a, p) => a + p.pos) / l.Count; }
        var village = Centroid(pl.Where(p => p.cat == "building"));
        var mill = pl.FirstOrDefault(p => p.mesh.Contains("watermill"))?.pos ?? village;
        var trees = pl.Where(p => p.cat == "tree").ToList();
        var forest = trees.Count > 0 ? DensestCluster(trees, 60) : village;
        var shots = new List<(string name, Vector3 eye, Vector3 at)>();
        shots.Add(("overview", village + new Vector3(-260, 0, -260), village));
        shots.Add(("village", village + new Vector3(-45, 0, -55), village));
        shots.Add(("mill_water", mill + new Vector3(30, 0, -35), mill));
        shots.Add(("forest", forest + new Vector3(18, 0, 12), forest + new Vector3(-30, 0, -25)));
        int i = 0;
        foreach (var s in shots)
        {
            var eye = s.eye; eye.y = H(eye) + (s.name == "overview" ? 160 : s.name == "forest" ? 3.0f : 14);
            var at = s.at; at.y = H(at) + (s.name == "forest" ? 4 : 2);
            cam.transform.position = eye; cam.transform.LookAt(at);
            RenderShot(cam, Path.Combine(ShotRoot, $"{tile}_{++i:00}_{s.name}.png"));
        }
    }

    static void AreaScreenshots(string areaName, string[] tiles)
    {
        var src = Path.Combine(ExportRoot, tiles[0]);
        var meta = JsonUtility.FromJson<Meta>(File.ReadAllText(Path.Combine(src, "meta.json")));
        var cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>();
        var c = new Vector3(meta.origin_x, 0, meta.origin_z);
        float H(Vector3 p) { var t = UnityEngine.Object.FindObjectsByType<Terrain>(FindObjectsSortMode.None).FirstOrDefault(o => p.x >= o.transform.position.x && p.z >= o.transform.position.z && p.x < o.transform.position.x + o.terrainData.size.x && p.z < o.transform.position.z + o.terrainData.size.z); return t ? t.SampleHeight(p) + t.transform.position.y : 250; }
        var shots = new[] { ("area_high", c + new Vector3(-900, 0, -900), c, 550f), ("area_seam_S18_T18", c + new Vector3(420, 0, -150), c + new Vector3(650, 0, 120), 40f) };
        foreach (var (name, e, a, up) in shots)
        {
            var eye = e; eye.y = H(e) + up; var at = a; at.y = H(a);
            cam.transform.position = eye; cam.transform.LookAt(at);
            RenderShot(cam, Path.Combine(ShotRoot, $"{areaName}_{name}.png"));
        }
    }

    static Vector3 DensestCluster(List<Placement> ps, float radius)
    {
        Vector3 best = ps.Count > 0 ? ps[0].pos : Vector3.zero; int bestN = -1;
        foreach (var a in ps)
        {
            int n = ps.Count(b => (b.pos - a.pos).sqrMagnitude < radius * radius);
            if (n > bestN) { bestN = n; best = a.pos; }
        }
        return best;
    }

    public static void RenderShot(Camera cam, string file)
    {
        int w = 1920, h = 1080;
        var rt = new RenderTexture(w, h, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 };
        var terrain = UnityEngine.Object.FindFirstObjectByType<Terrain>();
        cam.targetTexture = rt;
        for (int k = 0; k < 3; k++) cam.Render(); // warm-up frames (shader compile, terrain LOD)
        RenderTexture.active = rt;
        var tex = new Texture2D(w, h, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, w, h), 0, 0); tex.Apply();
        File.WriteAllBytes(file, tex.EncodeToPNG());
        cam.targetTexture = null; RenderTexture.active = null; UnityEngine.Object.DestroyImmediate(rt); UnityEngine.Object.DestroyImmediate(tex);
        Debug.Log("[DFWorld] screenshot " + file);
    }

    // ---------------- helpers ----------------
    static void AsyncShaders(bool on) { EditorSettings.asyncShaderCompilation = on; ShaderUtil.allowAsyncCompilation = on; }
    // Some Darkfall meshes contain NaN/inf normals or UVs: read those as 0 (normals are then recalculated).
    static float F(string s) => float.TryParse(s, NumberStyles.Float, CI, out var v) && !float.IsNaN(v) && !float.IsInfinity(v) ? v : 0f;
    static uint Hash(uint x) { x ^= x >> 16; x *= 0x7feb352d; x ^= x >> 15; x *= 0x846ca68b; x ^= x >> 16; return x; }

    static List<Placement> ReadPlacements(string csv)
    {
        var l = new List<Placement>();
        foreach (var line in File.ReadAllLines(csv).Skip(1))
        {
            var f = line.Split(',');
            l.Add(new Placement
            {
                cat = f[0], mesh = f[1], type = int.Parse(f[2]), pos = new Vector3(F(f[3]), F(f[4]), F(f[5])),
                rot = new Quaternion(F(f[6]), F(f[7]), F(f[8]), F(f[9])),
                bmin = new Vector3(F(f[11]), F(f[12]), F(f[13])), bmax = new Vector3(F(f[14]), F(f[15]), F(f[16])), guid = uint.Parse(f[17]),
                color = f.Length > 21 ? new Color(F(f[19]), F(f[20]), F(f[21])) : Color.clear,
            });
        }
        return l;
    }
}
