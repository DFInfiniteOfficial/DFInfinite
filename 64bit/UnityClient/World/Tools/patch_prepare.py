import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
p = str(dfi.UNITY_WORLD / "Project" / "Assets" / "DFWorld" / "Editor" / "DFWorldGen.cs")
s = open(p, encoding="utf-8").read()


def rep(a, b):
    global s
    assert a in s, a[:80]
    s = s.replace(a, b)


rep('''    public static void Build(string[] tiles, bool shots)''', '''    // Creates every asset that tiles share (Darkfall textures / materials / mesh prefabs, tinted Gaia vegetation
    // variants, ground layers, grass) for all exported tiles, so tile builds only add their own terrain + scene.
    // Needed before building tiles in parallel project copies (shared assets must have one GUID).
    public static void PrepareShared()
    {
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
            AssetDatabase.StartAssetEditing();
            try
            {
                var mats = ReadMaterials(Path.Combine(src, "materials.csv"));
                foreach (var p in ReadPlacements(Path.Combine(src, "placements.csv")))
                {
                    if (p.cat == "building" || p.cat == "prop" || p.cat == "water" || p.cat == "other") { if (done.Add(p.mesh)) MeshPrefab(p.mesh, mats, p.cat == "building"); }
                    else if (p.cat == "tree" || p.cat == "bush") TintedVariant(Pick(p.cat == "tree" ? TreeRules : BushRules, p.mesh, p.guid, p.cat), p.color);
                    else if (p.cat == "rock") Pick(RockRules, p.mesh, p.guid, "rock");
                }
                foreach (var l in meta.layers)
                {
                    var rule = GroundRules.FirstOrDefault(r => l.name.Contains(r.key));
                    if (rule.gaia == null) rule = ("", "PW_Forest_Floor_Dense", 10);
                    GroundLayer(l, rule.gaia, rule.tile);
                }
            }
            finally { AssetDatabase.StopAssetEditing(); }
            if (++n % 25 == 0) { AssetDatabase.SaveAssets(); EditorUtility.UnloadUnusedAssetsImmediate(); Debug.Log($"[DFWorld] prepared {n}/{tiles.Count}"); }
        }
        WaterMaterial(); CrossQuad();
        AssetDatabase.SaveAssets(); AssetDatabase.Refresh();
        Debug.Log($"[DFWorld] shared assets ready for {tiles.Count} tiles, {done.Count} Darkfall meshes");
    }

    public static void Build(string[] tiles, bool shots)''')
open(p, "w", encoding="utf-8").write(s)
print("ok")
