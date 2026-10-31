import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
p = str(dfi.UNITY_WORLD / "Project" / "Assets" / "DFWorld" / "Editor" / "DFWorldGen.cs")
s = open(p, encoding="utf-8").read()


def rep(a, b):
    global s
    assert a in s, a[:80]
    s = s.replace(a, b)


rep('''    public static void PrepareShared()
    {
        worldMode = true; AsyncShaders(false);''', '''    public static void PrepareShared()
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
        worldMode = true; AsyncShaders(false);''')
rep('''                    if (p.cat == "building" || p.cat == "prop" || p.cat == "water" || p.cat == "other") { if (done.Add(p.mesh)) MeshPrefab(p.mesh, mats, p.cat == "building"); }
                    else if (p.cat == "tree" || p.cat == "bush") TintedVariant(Pick(p.cat == "tree" ? TreeRules : BushRules, p.mesh, p.guid, p.cat), p.color);''',
    '''                    if (p.cat == "building" || p.cat == "prop" || p.cat == "water" || p.cat == "other") { if (Mine(p.mesh) && done.Add(p.mesh)) MeshPrefab(p.mesh, mats, p.cat == "building"); }
                    else if (p.cat == "tree" || p.cat == "bush") { var pf = Pick(p.cat == "tree" ? TreeRules : BushRules, p.mesh, p.guid, p.cat); if (pf != null && Mine(pf.name + VegKey(p.color))) TintedVariant(pf, p.color); }''')
rep('''                foreach (var l in meta.layers)
                {''', '''                if (worker == 0) foreach (var l in meta.layers)
                {''')
rep('''        WaterMaterial(); CrossQuad();
        AssetDatabase.SaveAssets(); AssetDatabase.Refresh();''', '''        if (worker == 0) { WaterMaterial(); CrossQuad(); }
        prepareFilter = null;
        AssetDatabase.SaveAssets(); AssetDatabase.Refresh();''')
# materials: only the worker that owns the mesh (material name = <mesh>_m<N>) creates them
rep('''            if (isWater && water != null) { outp[name] = water; continue; }''', '''            if (isWater && water != null) { outp[name] = water; continue; }
            if (prepareFilter != null && !prepareFilter(name.Substring(0, Math.Max(0, name.LastIndexOf("_m"))))) continue;''')
rep('''    static GameObject TintedVariant(GameObject prefab, Color dfLeaf)
    {
        if (prefab == null || dfLeaf.maxColorComponent <= 0) return prefab;
        var q = new Color(Mathf.Round(dfLeaf.r * 20) / 20, Mathf.Round(dfLeaf.g * 20) / 20, Mathf.Round(dfLeaf.b * 20) / 20);
        var key = $"{Mathf.RoundToInt(q.r * 100):00}{Mathf.RoundToInt(q.g * 100):00}{Mathf.RoundToInt(q.b * 100):00}";''',
    '''    static Func<string, bool> prepareFilter;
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
        var key = VegKey(dfLeaf).Substring(1);''')
open(p, "w", encoding="utf-8").write(s)
print("ok")
