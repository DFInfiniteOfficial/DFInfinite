import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
p = str(dfi.UNITY_WORLD / "Project" / "Assets" / "DFWorld" / "Editor" / "DFWorldGen.cs")
s = open(p, encoding="utf-8").read()


def rep(a, b):
    global s
    assert a in s, a[:80]
    s = s.replace(a, b)


# --- shared Darkfall assets (meshes / materials / textures used by many tiles) -------------------------------
rep('''    static void BuildTile(string tile)
    {
        string src = Path.Combine(ExportRoot, tile);
        var meta = JsonUtility.FromJson<Meta>(File.ReadAllText(Path.Combine(src, "meta.json")));
        string dst = $"{AssetRoot}/{tile}";
        foreach (var d in new[] { AssetRoot, dst, dst + "/Textures", dst + "/Meshes", dst + "/Materials", dst + "/Prefabs", dst + "/Terrain", AssetRoot + "/Scenes", AssetRoot + "/Shared" })
            Directory.CreateDirectory(d);
        manifest = new List<string> { "darkfall_category,darkfall_mesh,unity_asset,count_or_note" };
        AsyncShaders(false);

        // 1. Darkfall textures into the project (only new / changed files).
        foreach (var f in Directory.GetFiles(Path.Combine(src, "textures"), "*.png"))
        {
            var to = Path.Combine(dst, "Textures", Path.GetFileName(f));
            if (!File.Exists(to) || new FileInfo(to).Length != new FileInfo(f).Length) File.Copy(f, to, true);
        }
        AssetDatabase.Refresh();
''', '''    // Darkfall meshes, materials and textures are shared by every tile (Export\\_shared -> Assets/DFWorld/DF).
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
''')
rep('''        var scenePath = $"{AssetRoot}/Scenes/{tile}.unity";
        EditorSceneManager.SaveScene(scene, scenePath);
        var list = EditorBuildSettings.scenes.Where(s => s.path != scenePath).ToList();
        list.Add(new EditorBuildSettingsScene(scenePath, true)); EditorBuildSettings.scenes = list.ToArray();''', '''        var scenePath = $"{AssetRoot}/Scenes/{tile}.unity";
        EditorSceneManager.SaveScene(scene, scenePath);
        if (!worldMode)
        {
            var list = EditorBuildSettings.scenes.Where(s => s.path != scenePath).ToList();
            list.Add(new EditorBuildSettingsScene(scenePath, true)); EditorBuildSettings.scenes = list.ToArray();
        }''')
rep('''        var mats = ReadMaterials(Path.Combine(src, "materials.csv"), dst);''', '''        var mats = ReadMaterials(Path.Combine(src, "materials.csv"));''')
rep('''                meshPrefabs[p.mesh] = prefab = MeshPrefab(src, dst, p.mesh, mats, p.cat == "building");''',
    '''                meshPrefabs[p.mesh] = prefab = MeshPrefab(p.mesh, mats, p.cat == "building");''')
rep('''            manifest.Add($"{g.Key},{dst}/Prefabs/{g.First().mesh}.prefab (Darkfall model),{g.Count()}");''',
    '''            manifest.Add($"{g.Key},{DFShared}/Prefabs/{g.First().mesh}.prefab (Darkfall model),{g.Count()}");''')
rep('''    static Dictionary<string, Material> ReadMaterials(string csv, string dst)''', '''    static Dictionary<string, Material> ReadMaterials(string csv)''')
rep('''            var path = $"{dst}/Materials/{name}.mat";
            var m = AssetDatabase.LoadAssetAtPath<Material>(path);
            bool create = m == null;''', '''            var path = $"{DFShared}/Materials/{name}.mat";
            var m = AssetDatabase.LoadAssetAtPath<Material>(path);
            if (m != null && !rebuildShared) { outp[name] = m; continue; }
            bool create = m == null;''')
rep('''AssetDatabase.LoadAssetAtPath<Texture2D>($"{dst}/Textures/{tex}")''', '''AssetDatabase.LoadAssetAtPath<Texture2D>($"{DFShared}/Textures/{tex}")''')
rep('''    static GameObject MeshPrefab(string src, string dst, string name, Dictionary<string, Material> mats, bool collider)
    {
        var objPath = Path.Combine(src, "meshes", name + ".obj");''', '''    static GameObject MeshPrefab(string name, Dictionary<string, Material> mats, bool collider)
    {
        var prefabPath = $"{DFShared}/Prefabs/{name}.prefab";
        if (!rebuildShared) { var existing = AssetDatabase.LoadAssetAtPath<GameObject>(prefabPath); if (existing != null) return existing; }
        var objPath = Path.Combine(SharedExport, "meshes", name + ".obj");''')
rep('''        var meshPath = $"{dst}/Meshes/{name}.asset";''', '''        var meshPath = $"{DFShared}/Meshes/{name}.asset";''')
rep('''        var prefab = PrefabUtility.SaveAsPrefabAsset(go, $"{dst}/Prefabs/{name}.prefab");''', '''        var prefab = PrefabUtility.SaveAsPrefabAsset(go, prefabPath);''')

# --- faster detail painting: slope from the height grid, ground weights precomputed once ----------------------
rep('''        var steep = new float[R, R]; var hgt = new float[R, R];
        for (int z = 0; z < R; z++) for (int x = 0; x < R; x++)
        {
            steep[z, x] = td.GetSteepness((x + 0.5f) / R, (z + 0.5f) / R);
            hgt[z, x] = td.GetInterpolatedHeight((x + 0.5f) / R, (z + 0.5f) / R) + meta.min_height;
        }''', '''        // Slope in degrees from the 1 m height grid (same samples Unity uses).
        var hs = td.GetHeights(0, 0, td.heightmapResolution, td.heightmapResolution); float hy = td.size.y;
        var steep = new float[R, R];
        for (int z = 0; z < R; z++) for (int x = 0; x < R; x++)
        {
            float dx = (hs[z, x + 1] - hs[z, x] + hs[z + 1, x + 1] - hs[z + 1, x]) * 0.5f * hy;
            float dz = (hs[z + 1, x] - hs[z, x] + hs[z + 1, x + 1] - hs[z, x + 1]) * 0.5f * hy;
            steep[z, x] = Mathf.Atan(Mathf.Sqrt(dx * dx + dz * dz)) * Mathf.Rad2Deg;
        }
        // Ground-type weights used below, computed once per cell.
        var wGrass = new float[R, R]; var wDirt = new float[R, R]; var wRoad = new float[R, R]; var wPath = new float[R, R]; var wWet = new float[R, R];
        for (int z = 0; z < R; z++) for (int x = 0; x < R; x++)
        {
            wGrass[z, x] = W(z, x, "grass"); wDirt[z, x] = W(z, x, "dirt", "swamp", "forestfloor");
            wRoad[z, x] = W(z, x, "stone_tiles", "sand", "pebbles", "rock"); wPath[z, x] = W(z, x, "stone_tiles", "sand"); wWet[z, x] = W(z, x, "swamp", "pebbles");
        }''')
rep('''            float grass = W(z, x, "grass"), dirt = W(z, x, "dirt", "swamp", "forestfloor"), road = W(z, x, "stone_tiles", "sand", "pebbles", "rock");''',
    '''            float grass = wGrass[z, x], dirt = wDirt[z, x], road = wRoad[z, x];''')
rep('''            float road = W(z, x, "stone_tiles", "sand"); if (road > 0.3f) continue;''', '''            float road = wPath[z, x]; if (road > 0.3f) continue;''')
rep('''            float grass = W(z, x, "grass"), wet = W(z, x, "swamp", "pebbles");''', '''            float grass = wGrass[z, x], wet = wWet[z, x];''')

# --- whole-world batch -----------------------------------------------------------------------------------
rep('''    public static void Build(string[] tiles, bool shots)''', '''    // Whole world: every exported tile (Export\\<TILE>\\meta.json), resumable: a tile whose scene is newer than its
    // export is skipped. -dfWorldWorker k -dfWorldWorkers n builds every n-th tile starting at k (parallel copies).
    // Progress: <workspace>\\64bit\\UnityClient\\World\\Logs\\world_build_<k>.txt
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
        var log = Path.Combine(DFPaths.EnsureDir(DFPaths.WorldLogs), $"world_build_{worker}.txt");
        for (int i = worker; i < tiles.Count; i += workers)
        {
            var t = tiles[i];
            var scene = $"{AssetRoot}/Scenes/{t}.unity";
            if (File.Exists(scene) && File.GetLastWriteTimeUtc(scene) > File.GetLastWriteTimeUtc(Path.Combine(ExportRoot, t, "meta.json"))) continue;
            var t0 = DateTime.Now;
            try { BuildTile(t); File.AppendAllText(log, $"{DateTime.Now:HH:mm:ss} {t} ok {(DateTime.Now - t0).TotalSeconds:F0}s\\n"); }
            catch (Exception e) { File.AppendAllText(log, $"{DateTime.Now:HH:mm:ss} {t} FAILED {e.GetType().Name}: {e.Message}\\n"); Debug.LogException(e); }
            EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
            EditorUtility.UnloadUnusedAssetsImmediate(); GC.Collect();
        }
        File.AppendAllText(log, $"{DateTime.Now:HH:mm:ss} worker {worker} finished\\n");
    }

    public static void Build(string[] tiles, bool shots)''')
open(p, "w", encoding="utf-8").write(s)
print("patched")
