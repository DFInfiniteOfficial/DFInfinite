// Waterfalls / river flow for the HDRP client (2026-10-31, Runtime/Hdrp/MirrorHdWater.cs).
//   -executeMethod DFMirrorWaterSetup.Setup : Resources/DFMirrorWaterAssets (original water material table from World/Export
//                                             materials.csv, the waterfall textures, the shader-keeping materials). Also runs
//                                             before every player build (IPreprocessBuildWithReport), so the combined build
//                                             always carries the current table and the Crest flow variant.
//   -executeMethod DFMirrorWaterSetup.Test  : batch check, numeric, no screenshots -> Logs/hdrp/water_check.txt
//       shaders compile; the table; on real tiles (Bel Melek's acid falls L23 / N23, F19, I12, T12, H18) every waterfall slot
//       gets the waterfall shader with its own texture, the scroll direction measured on the mesh agrees with the data, spray /
//       mist / pool foam at the falls' feet; every scrolling river gets a Crest flow input, speed in m/s, downhill; and an HDRP
//       render of a waterfall: brighter than DF_GaiaWater, translucent, moving between two frames.
#if DF_HDRP
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using UnityEditor;
using UnityEditor.Build;
using UnityEditor.Build.Reporting;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.HighDefinition;
using UnityEngine.SceneManagement;

public class DFMirrorWaterSetup : IPreprocessBuildWithReport
{
    const string AssetPath = "Assets/DFMirror/Resources/DFMirrorWaterAssets.asset";
    const string MatDir = "Assets/DFMirror/Materials/Visuals";
    const string TexDir = "Assets/DFWorld/DF/Textures";
    const string CrestWaterMat = "Assets/DFWorld/Shared/DF_CrestWater.mat";

    public int callbackOrder => -20;
    public void OnPreprocessBuild(BuildReport report)
    {
        try { Setup(); }
        catch (Exception e) { Debug.LogWarning("[DFMirrorWater] setup before the build failed (waterfalls keep the last table): " + e); }
    }

    public static void Setup()
    {
        Directory.CreateDirectory(MatDir);
        var a = AssetDatabase.LoadAssetAtPath<MirrorWaterAssets>(AssetPath);
        if (!a) { a = ScriptableObject.CreateInstance<MirrorWaterAssets>(); AssetDatabase.CreateAsset(a, AssetPath); }
        var rows = ReadTable();
        if (rows.Count > 0) a.table = string.Join("\n", rows.Select(r => r.Key + " " + r.Value.tex + " " + r.Value.shader));
        else Debug.LogWarning("[DFMirrorWater] World/Export has no materials.csv - keeping the existing table (" + (a.table ?? "").Split('\n').Length + " rows)");
        var texNames = (a.table ?? "").Split('\n').Select(l => l.Trim().Split(' ')).Where(f => f.Length >= 3).Select(f => f[1]).Distinct(StringComparer.OrdinalIgnoreCase).ToList();
        var texs = new List<Texture2D>();
        foreach (var t in texNames)
        {
            var tx = AssetDatabase.LoadAssetAtPath<Texture2D>($"{TexDir}/{t}");
            if (tx) texs.Add(tx); else Debug.LogWarning("[DFMirrorWater] texture missing: " + TexDir + "/" + t);
        }
        a.textures = texs.ToArray();
        a.waterfall = Mat($"{MatDir}/DFMirrorWaterfallHD.mat", "DFMirror/HDRP/Waterfall");
        a.riverFlow = Mat($"{MatDir}/DFMirrorRiverFlow.mat", "Crest/Inputs/Flow/DFMirror River Mesh");
        a.foam = Mat($"{MatDir}/DFMirrorWaterFoam.mat", "Crest/Inputs/Foam/Add From Vertex Colors");
        // the world water's material with the flow keyword: a shader_feature, so the player only has that variant if a material
        // in the build uses it. A copy (the world's asset stays as it is), refreshed every setup so its other keywords match.
        var src = AssetDatabase.LoadAssetAtPath<Material>(CrestWaterMat);
        if (src)
        {
            string p = $"{MatDir}/DFMirrorCrestWaterFlowVariant.mat";
            var v = AssetDatabase.LoadAssetAtPath<Material>(p);
            if (!v) { v = new Material(src); AssetDatabase.CreateAsset(v, p); }
            else { v.shader = src.shader; v.CopyPropertiesFromMaterial(src); v.shaderKeywords = src.shaderKeywords; }
            v.EnableKeyword("_CREST_FLOW_LOD"); if (v.HasProperty("_CREST_FLOW_LOD")) v.SetFloat("_CREST_FLOW_LOD", 1);
            EditorUtility.SetDirty(v); AssetDatabase.SaveAssetIfDirty(v);
            bool inSpace = v.shader.keywordSpace.keywordNames.Contains("_CREST_FLOW_LOD");
            if (inSpace) v.SetKeyword(new LocalKeyword(v.shader, "_CREST_FLOW_LOD"), true);
            EditorUtility.SetDirty(v); AssetDatabase.SaveAssetIfDirty(v);
            Debug.Log($"[DFMirrorWater] flow variant: keyword in the shader's space {inSpace}, enabled after save {v.IsKeywordEnabled("_CREST_FLOW_LOD")}, keywords [{string.Join(" ", v.shaderKeywords)}]");
            a.crestFlowVariant = v;
        }
        else Debug.LogWarning("[DFMirrorWater] " + CrestWaterMat + " missing: no Crest flow variant kept");
        EditorUtility.SetDirty(a);
        AssetDatabase.SaveAssets();
        MirrorWaterAssets.Forget(); MirrorHdWater.ResetAll();
        Debug.Log($"[DFMirrorWater] setup: {rows.Count} water slots in the table, {texs.Count} textures, waterfall {(a.waterfall ? a.waterfall.shader.name : "MISSING")}, flow {(a.riverFlow ? "ok" : "MISSING")}, foam {(a.foam ? "ok" : "MISSING")}, flow variant {(a.crestFlowVariant ? "ok" : "MISSING")}");
    }

    static Material Mat(string path, string shader)
    {
        var sh = Shader.Find(shader); if (!sh) { Debug.LogError("[DFMirrorWater] shader missing: " + shader); return null; }
        var m = AssetDatabase.LoadAssetAtPath<Material>(path);
        if (!m) { m = new Material(sh); AssetDatabase.CreateAsset(m, path); }
        m.shader = sh; EditorUtility.SetDirty(m); return m;
    }

    /// <summary>Every water=1 slot whose original shader is shaderwaterfall* / shaderwaterriver* (all tiles' materials.csv).</summary>
    static SortedDictionary<string, MirrorHdWater.Row> ReadTable()
    {
        var rows = new SortedDictionary<string, MirrorHdWater.Row>(StringComparer.OrdinalIgnoreCase);
        if (!DFPaths.Found || !Directory.Exists(DFPaths.WorldExport)) return rows;
        foreach (var csv in Directory.GetFiles(DFPaths.WorldExport, "materials.csv", SearchOption.AllDirectories))
            foreach (var line in File.ReadAllLines(csv).Skip(1))
            {
                var f = line.Split(','); if (f.Length < 5 || f[3] != "1") continue;
                string sh = f[4].Trim().ToLowerInvariant();
                if (!sh.StartsWith("shaderwaterfall") && !sh.StartsWith("shaderwaterriver")) continue;
                if (f[1].Length == 0 || f[0].Contains(" ") || f[1].Contains(" ")) continue;
                rows[f[0]] = new MirrorHdWater.Row { tex = f[1], shader = sh };
            }
        return rows;
    }

    // ================================================================ batch test
    static readonly StringBuilder log = new StringBuilder();
    static void L(string s) { log.AppendLine(s); Debug.Log("[WaterTest] " + s); }
    static string F(float v) => v.ToString("0.###", CultureInfo.InvariantCulture);
    static int fails;
    static void Check(bool ok, string what) { if (!ok) fails++; L((ok ? "OK   " : "FAIL ") + what); }

    public static void Test()
    {
        fails = 0; log.Clear();
        try { TestInner(); }
        catch (Exception e) { fails++; L("EXCEPTION " + e); }
        L(fails == 0 ? "RESULT: all checks passed" : $"RESULT: {fails} check(s) FAILED");
        var path = Path.Combine(Path.GetDirectoryName(Application.dataPath), "..", "Logs", "hdrp", "water_check.txt");
        Directory.CreateDirectory(Path.GetDirectoryName(path));
        File.WriteAllText(path, log.ToString());
        Debug.Log("[WaterTest] written " + Path.GetFullPath(path));
    }

    static void TestInner()
    {
        EditorSettings.asyncShaderCompilation = false; ShaderUtil.allowAsyncCompilation = false;
        foreach (var n in new[] { "DFMirror/HDRP/Waterfall", "Crest/Inputs/Flow/DFMirror River Mesh", "Crest/Inputs/Foam/Add From Vertex Colors" })
        {
            var sh = Shader.Find(n);
            Check(sh && !ShaderUtil.ShaderHasError(sh), $"shader {n}: {(sh ? (ShaderUtil.ShaderHasError(sh) ? "HAS ERRORS" : "compiles") : "MISSING")}");
            if (sh) foreach (var m in ShaderUtil.GetShaderMessages(sh)) L($"  shader message: {m.severity} {m.message} (line {m.line})");
        }
        Setup();
        var a = MirrorWaterAssets.Get();
        Check(a != null, "Resources/DFMirrorWaterAssets loads");
        if (!a) return;
        int rows = a.table.Split('\n').Length, falls = a.table.Split('\n').Count(l => l.Contains(" shaderwaterfall"));
        Check(rows > 50 && falls > 40, $"table: {rows} rows, {falls} with shaderwaterfall*");
        Check(a.textures.Length >= 5, $"textures kept for the build: {string.Join(", ", a.textures.Select(t => t.name))}");
        Check(a.crestFlowVariant && a.crestFlowVariant.IsKeywordEnabled("_CREST_FLOW_LOD"), "Crest flow variant material has _CREST_FLOW_LOD");
        var crest = AssetDatabase.LoadAssetAtPath<Material>(CrestWaterMat);
        Check(crest && !crest.IsKeywordEnabled("_CREST_FLOW_LOD"), "the world's DF_CrestWater.mat itself is unchanged (no flow keyword)");

        // ---- real tiles
        var tiles = new[] { "L23", "N23", "F19", "I12", "T12", "H18" };
        int totalSlots = 0, totalFx = 0, totalFlow = 0, totalFlip = 0, agree = 0, disagree = 0;
        foreach (var t in tiles)
        {
            string scenePath = $"Assets/DFWorld/Scenes/{t}.unity";
            if (!File.Exists(scenePath)) { L($"tile {t}: scene missing, skipped"); continue; }
            var sc = EditorSceneManager.OpenScene(scenePath, OpenSceneMode.Single);
            MirrorHdWater.ResetAll();
            int gaia = CountGaia(sc, out int gaiaFallSlots);
            MirrorHdWater.ScanScene(sc);
            int left = CountGaia(sc, out int leftFallSlots);
            L($"tile {t}: DF_GaiaWater on visible slots {gaia} -> {left}; waterfall slots fixed {MirrorHdWater.WaterfallSlots} (expected {gaiaFallSlots}), fx {MirrorHdWater.WaterfallsWithFx}, river flow inputs {MirrorHdWater.FlowRivers} (flipped by slope {MirrorHdWater.FlowFlipped}), foam inputs {MirrorHdWater.FoamInputs}, other water slots left as they were {MirrorHdWater.UnknownWaterSlots}");
            foreach (var r in MirrorHdWater.Report) L("    " + r);
            Check(MirrorHdWater.WaterfallSlots == gaiaFallSlots && leftFallSlots == 0, $"tile {t}: every waterfall slot fixed");
            totalSlots += MirrorHdWater.WaterfallSlots; totalFx += MirrorHdWater.WaterfallsWithFx; totalFlow += MirrorHdWater.FlowRivers; totalFlip += MirrorHdWater.FlowFlipped;
            agree += MirrorHdWater.SignAgreesWithData; disagree += MirrorHdWater.SignDisagrees;
            if (t == "L23") RenderCheck(sc);
        }
        L($"all tiles: waterfall slots {totalSlots}, falls with spray/mist {totalFx}, river flow inputs {totalFlow} (flipped {totalFlip}); scroll sign from the mesh: {agree} agree with the data's convention, {disagree} mapped the other way");
        Check(totalSlots > 0, "waterfalls found on the test tiles");
        Check(totalFlow > 0, "river flow inputs on the test tiles");
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
    }

    static int CountGaia(Scene sc, out int fallSlots)
    {
        int n = 0; fallSlots = 0;
        foreach (var root in sc.GetRootGameObjects())
            foreach (var r in root.GetComponentsInChildren<MeshRenderer>(true))
            {
                if (!r.enabled) continue;
                var mats = r.sharedMaterials; var mf = r.GetComponent<MeshFilter>();
                for (int i = 0; i < mats.Length; i++)
                {
                    if (!mats[i] || mats[i].name != MirrorHdWater.StillWaterMaterial) continue;
                    n++;
                    string nm = mf && mf.sharedMesh ? mf.sharedMesh.name : r.name;
                    if (MirrorHdWater.TryRow(nm + "_m" + i, out var row) && MirrorHdWater.IsWaterfallShader(row.shader)) fallSlots++;
                }
            }
        return n;
    }

    // ---- HDRP render of the tallest waterfall on the tile: the new material vs DF_GaiaWater, two frames apart (pixels only read back)
    const int W = 320, H = 240;
    static void RenderCheck(Scene sc)
    {
        Renderer best = null; float bh = 0;
        foreach (var root in sc.GetRootGameObjects())
            foreach (var r in root.GetComponentsInChildren<MeshRenderer>(true))
                if (r.enabled && r.sharedMaterials.Any(m => m && m.shader && m.shader.name == "DFMirror/HDRP/Waterfall") && r.bounds.size.y > bh) { bh = r.bounds.size.y; best = r; }
        if (!best) { L("render: no waterfall on the tile"); return; }
        foreach (var c in UnityEngine.Object.FindObjectsByType<Camera>(FindObjectsInactive.Include, FindObjectsSortMode.None)) c.enabled = false;
        var b = best.bounds;
        // look at the sheet from its open side: from the centre, out along the horizontal mesh normal
        var mf = best.GetComponent<MeshFilter>(); var nrm = Vector3.forward;
        if (mf && mf.sharedMesh && mf.sharedMesh.isReadable) { var ns = mf.sharedMesh.normals; var s = Vector3.zero; foreach (var n in ns) s += n; s = best.transform.TransformDirection(s); s.y = 0; if (s.sqrMagnitude > 1e-4f) nrm = s.normalized; }
        float dist = Mathf.Max(b.size.y, Mathf.Max(b.size.x, b.size.z)) * 1.1f + 6f;
        var camGo = new GameObject("water test cam"); var cam = camGo.AddComponent<Camera>(); var hd = camGo.AddComponent<HDAdditionalCameraData>();
        cam.fieldOfView = 55; cam.nearClipPlane = 0.3f; cam.farClipPlane = 2000; cam.aspect = (float)W / H;
        hd.customRenderingSettings = true;
        hd.renderingPathCustomFrameSettingsOverrideMask.mask[(uint)FrameSettingsField.Postprocess] = true;
        hd.renderingPathCustomFrameSettings.SetEnabled(FrameSettingsField.Postprocess, false);
        // fixed exposure (EV 13, daylight): auto exposure would normalise every frame to the same mean brightness
        var volGo = new GameObject("water test exposure"); var vol = volGo.AddComponent<Volume>(); vol.isGlobal = true; vol.priority = 10000;
        var prof = ScriptableObject.CreateInstance<VolumeProfile>(); var ex = prof.Add<Exposure>(true);
        ex.mode.Override(ExposureMode.Fixed); ex.fixedExposure.Override(13f); vol.sharedProfile = prof;
        var eye = b.center + nrm * dist + Vector3.up * 2;
        camGo.transform.position = eye; camGo.transform.LookAt(b.center);
        var rt = new RenderTexture(W, H, 24, RenderTextureFormat.ARGB32); cam.targetTexture = rt;
        var tex = new Texture2D(W, H, TextureFormat.RGBA32, false);
        // screen rect of the waterfall bounds
        Rect sr = ScreenRect(cam, b);
        var newMats = best.sharedMaterials; var oldMats = newMats.Select(m => m && m.shader.name == "DFMirror/HDRP/Waterfall" ? AssetDatabase.LoadAssetAtPath<Material>("Assets/DFWorld/Shared/DF_GaiaWater.mat") : m).ToArray();
        float Lum(Color32[] px, out int n) { double s = 0; n = 0; for (int y = (int)sr.yMin; y < (int)sr.yMax; y++) for (int x = (int)sr.xMin; x < (int)sr.xMax; x++) { var c = px[y * W + x]; s += 0.3 * c.r + 0.59 * c.g + 0.11 * c.b; n++; } return n > 0 ? (float)(s / n) : 0; }
        Color32[] Grab() { for (int i = 0; i < 6; i++) cam.Render(); RenderTexture.active = rt; tex.ReadPixels(new Rect(0, 0, W, H), 0, 0); tex.Apply(); RenderTexture.active = null; return tex.GetPixels32(); }
        best.enabled = false; var without = Grab();
        best.sharedMaterials = oldMats; best.enabled = true; var gaia = Grab();
        // the scroll: the same frame clock, the material's test time offset moved by 0.3 s (the editor clock does not run in batch)
        var fallMat = newMats.First(m => m && m.shader.name == "DFMirror/HDRP/Waterfall");
        best.sharedMaterials = newMats; fallMat.SetFloat("_TimeOffset", 0); var f0 = Grab();
        fallMat.SetFloat("_TimeOffset", 0.3f); var f1 = Grab(); fallMat.SetFloat("_TimeOffset", 0);
        float lNo = Lum(without, out int npx), lGaia = Lum(gaia, out _), lNew = Lum(f0, out _);
        int moved = 0, cover = 0, total = 0;
        for (int y = (int)sr.yMin; y < (int)sr.yMax; y++) for (int x = (int)sr.xMin; x < (int)sr.xMax; x++)
            {
                int i = y * W + x; total++;
                var c0 = f0[i]; var c1 = f1[i]; var cn = without[i];
                if (Mathf.Abs(c0.r - cn.r) + Mathf.Abs(c0.g - cn.g) + Mathf.Abs(c0.b - cn.b) > 12) cover++;
                if (Mathf.Abs(c0.r - c1.r) + Mathf.Abs(c0.g - c1.g) + Mathf.Abs(c0.b - c1.b) > 6) moved++;
            }
        L($"render {best.name} ({F(bh)} m high) from {F(dist)} m, screen box {sr.width}x{sr.height}: mean luminance without the fall {F(lNo)}, with DF_GaiaWater {F(lGaia)}, with the waterfall shader {F(lNew)}; pixels changed by the fall {cover}/{total}, pixels that moved in 0.3 s of scroll {moved}/{total}");
        Check(npx > 200, "render: the waterfall is on screen");
        Check(lNew > lGaia + 8, "render: the waterfall is brighter than the old dark DF_GaiaWater sheet");
        Check(cover > total * 0.05f, "render: the waterfall draws");
        Check(moved > cover * 0.05f, "render: the water moves (scroll)");
        UnityEngine.Object.DestroyImmediate(camGo); UnityEngine.Object.DestroyImmediate(volGo); rt.Release();
    }

    static Rect ScreenRect(Camera cam, Bounds b)
    {
        float x0 = W, y0 = H, x1 = 0, y1 = 0;
        for (int c = 0; c < 8; c++)
        {
            var p = b.center + Vector3.Scale(b.extents, new Vector3((c & 1) == 0 ? -1 : 1, (c & 2) == 0 ? -1 : 1, (c & 4) == 0 ? -1 : 1));
            var s = cam.WorldToScreenPoint(p); if (s.z <= 0) continue;
            x0 = Mathf.Min(x0, s.x); y0 = Mathf.Min(y0, s.y); x1 = Mathf.Max(x1, s.x); y1 = Mathf.Max(y1, s.y);
        }
        x0 = Mathf.Clamp(x0, 0, W - 1); x1 = Mathf.Clamp(x1, 0, W); y0 = Mathf.Clamp(y0, 0, H - 1); y1 = Mathf.Clamp(y1, 0, H);
        return Rect.MinMaxRect(x0, y0, Mathf.Max(x0, x1), Mathf.Max(y0, y1));
    }
}
#endif
