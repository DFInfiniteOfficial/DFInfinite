import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
p = str(dfi.UNITY_WORLD / "Project" / "Assets" / "DFWorld" / "Editor" / "DFWorldGen.cs")
s = open(p, encoding="utf-8").read()


def rep(a, b):
    global s
    assert a in s, a[:70]
    s = s.replace(a, b)


rep('[Serializable] public class Layer { public int id; public string name; public string file; public float share; }',
    '[Serializable] public class Layer { public int id; public string name; public string file; public float share; public float[] mean_rgb; }')
rep('class Placement { public string cat, mesh; public int type; public Vector3 pos; public Quaternion rot; public Vector3 bmin, bmax; public uint guid; }',
    'class Placement { public string cat, mesh; public int type; public Vector3 pos; public Quaternion rot; public Vector3 bmin, bmax; public uint guid; public Color color; }')
rep('guid = uint.Parse(f[17]),', '''guid = uint.Parse(f[17]),
                color = f.Length > 21 ? new Color(F(f[19]), F(f[20]), F(f[21])) : Color.clear,''')
rep('            var tl = GaiaLayer(rule.gaia, rule.tile);', '            var tl = GroundLayer(l, rule.gaia, rule.tile);')
rep('    static TerrainLayer GaiaLayer(string set, float tile)', '''    // Per Darkfall ground type: the Gaia/BEP texture set, tinted (TerrainLayer diffuse remap) towards the colour of
    // Darkfall's own ground texture: Darkfall's hue, brightness halfway between Darkfall's and Gaia's.
    static TerrainLayer GroundLayer(Layer l, string set, float tile)
    {
        var path = $"{AssetRoot}/Shared/TL_DF_{l.id:00}_{l.name}.terrainlayer";
        var tl = AssetDatabase.LoadAssetAtPath<TerrainLayer>(path);
        if (tl != null) return tl;
        var src = GaiaLayer(set, tile);
        tl = new TerrainLayer { diffuseTexture = src.diffuseTexture, normalMapTexture = src.normalMapTexture, tileSize = src.tileSize, normalScale = src.normalScale, smoothness = src.smoothness };
        if (l.mean_rgb != null && l.mean_rgb.Length == 3 && src.diffuseTexture != null)
        {
            var tint = MatchTint(MeanColor(src.diffuseTexture, false), new Color(l.mean_rgb[0], l.mean_rgb[1], l.mean_rgb[2]), 0.85f);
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

    // A copy of a Gaia vegetation prefab whose leaf materials are tinted to the Darkfall plant's leaf colour.
    static GameObject TintedVariant(GameObject prefab, Color dfLeaf)
    {
        if (prefab == null || dfLeaf.maxColorComponent <= 0) return prefab;
        var q = new Color(Mathf.Round(dfLeaf.r * 20) / 20, Mathf.Round(dfLeaf.g * 20) / 20, Mathf.Round(dfLeaf.b * 20) / 20);
        var key = $"{Mathf.RoundToInt(q.r * 100):00}{Mathf.RoundToInt(q.g * 100):00}{Mathf.RoundToInt(q.b * 100):00}";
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
                bool leaf = m.IsKeywordEnabled("_ALPHATEST_ON") || (m.HasProperty("_AlphaClip") && m.GetFloat("_AlphaClip") > 0.5f)
                    || System.Text.RegularExpressions.Regex.IsMatch(m.name, "Lea[fv]|Needle|Foliage|Branch", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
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
                        var tint = MatchTint(have, q, 0.8f);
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

    static TerrainLayer GaiaLayer(string set, float tile)''')
rep('            var prefab = Pick(p.cat == "tree" ? TreeRules : BushRules, p.mesh, p.guid, p.cat);',
    '            var prefab = TintedVariant(Pick(p.cat == "tree" ? TreeRules : BushRules, p.mesh, p.guid, p.cat), p.color);')
rep('float dens = grass * 1.0f + dirt * 0.2f;', 'float dens = grass * 1.0f + dirt * 0.06f;')
rep('                mat.SetColor("_BaseColor", new Color(0.82f, 0.9f, 0.75f));', '''                // Darkfall's grass_normal texture mean (inventory.json) as the target colour.
                var gt = MatchTint(MeanColor(tex, true), new Color(0.28f, 0.33f, 0.14f), 0.7f);
                mat.SetColor("_BaseColor", new Color(gt.r, gt.g, gt.b, 1));''')
open(p, "w", encoding="utf-8").write(s)
print("patched")
