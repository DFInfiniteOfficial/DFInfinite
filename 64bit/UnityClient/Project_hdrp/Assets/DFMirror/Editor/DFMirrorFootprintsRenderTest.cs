// Footprints render proof (2026-11-01): do the runtime footprint decals actually change the pixels of a snow terrain?
//   hdrp_unity.ps1 -What "footprints render" -Log footprints_render -UArgs "-executeMethod DFMirrorFootprintsRenderTest.Run"
// Empty scene, a sun, a 64 m snow terrain tile with the live terrain material (DF_TerrainCliff.mat, DFWorld/HDRP/TerrainCliff),
// the camera 2.5 m over it looking down 60 deg with the live frame settings (decals on, decal layers off, as MirrorHd sets).
// Frames: no decal (reference), a solid red control decal, then real prints placed through MirrorHdFootprints (the same code
// path as the live client). Per frame: pixels that differ from the reference. Numeric only, no screenshots.
// Writes Logs/hdrp/footprints_render.txt.
#if DF_HDRP
using System.Globalization;
using System.IO;
using System.Text;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering.HighDefinition;

public static class DFMirrorFootprintsRenderTest
{
    static readonly StringBuilder log = new StringBuilder();
    static void L(string s) { log.AppendLine(s); Debug.Log("[FootprintsRender] " + s); }
    static string F(float v) => v.ToString("0.###", CultureInfo.InvariantCulture);
    const int W = 640, H = 360;
    static string shotDir;
    static void Save(Texture2D t, string n) { File.WriteAllBytes(Path.Combine(shotDir, n + ".png"), t.EncodeToPNG()); }

    public static void Run()
    {
        try { RunInner(); }
        catch (System.Exception e) { L("EXCEPTION " + e); }
        MirrorHdFootprints.ResetForTest(); MirrorHdFootprints.TestTerrains = null; MirrorHdFootprints.TestLog = null;
        var path = Path.Combine(Path.GetDirectoryName(Application.dataPath), "..", "Logs", "hdrp", "footprints_render.txt");
        Directory.CreateDirectory(Path.GetDirectoryName(path));
        File.WriteAllText(path, log.ToString());
        Debug.Log("[FootprintsRender] written " + Path.GetFullPath(path));
    }

    static void RunInner()
    {
        shotDir = Path.GetFullPath(Path.Combine(Path.GetDirectoryName(Application.dataPath), "..", "Logs", "hdrp", "footprints_render")); Directory.CreateDirectory(shotDir);
        EditorSettings.asyncShaderCompilation = false; ShaderUtil.allowAsyncCompilation = false;
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        MirrorOrigin.Streamer = null; MirrorOrigin.X = MirrorOrigin.Y = MirrorOrigin.Z = 0;
        var sunGo = new GameObject("sun"); var sun = sunGo.AddComponent<Light>(); sun.type = LightType.Directional; sunGo.AddComponent<HDAdditionalLightData>();
        sunGo.transform.rotation = Quaternion.Euler(50, 30, 0);

        var asset = UnityEngine.Rendering.GraphicsSettings.currentRenderPipeline as HDRenderPipelineAsset;
        L($"HDRP asset {(asset ? asset.name : "none")}: supportDecals {(asset ? asset.currentPlatformRenderPipelineSettings.supportDecals : false)}, decal layers {(asset ? asset.currentPlatformRenderPipelineSettings.supportDecalLayers : false)}");

        // terrain: 64 m, gentle bumps, one snow layer
        const int res = 129;
        var td = new TerrainData { heightmapResolution = res };
        td.size = new Vector3(64, 20, 64);
        var hts = new float[res, res];
        for (int y = 0; y < res; y++) for (int x = 0; x < res; x++) hts[y, x] = 0.3f + 0.02f * Mathf.PerlinNoise(x * 0.05f, y * 0.05f);
        td.SetHeights(0, 0, hts);
        var snowTex = new Texture2D(4, 4, TextureFormat.RGBA32, true); var px = new Color[16]; for (int i = 0; i < 16; i++) px[i] = new Color(0.8f, 0.82f, 0.86f, 1); snowTex.SetPixels(px); snowTex.Apply();
        var lSnow = new TerrainLayer { name = "TL_DF_21_terrain_snow_normal_01", diffuseTexture = snowTex, tileSize = new Vector2(4, 4) };
        td.terrainLayers = new[] { lSnow }; td.alphamapResolution = 32;
        var am = new float[32, 32, 1]; for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) am[y, x, 0] = 1;
        td.SetAlphamaps(0, 0, am);
        var tgo = Terrain.CreateTerrainGameObject(td); var terrain = tgo.GetComponent<Terrain>();
        terrain.heightmapPixelError = 1; terrain.drawInstanced = true;
        terrain.transform.position = Vector3.zero;
        var liveMat = AssetDatabase.LoadAssetAtPath<Material>("Assets/DFWorld/Shared/DF_TerrainCliff.mat");
        L($"terrain material DF_TerrainCliff.mat: {(liveMat ? liveMat.shader.name : "MISSING")}, _DISABLE_DECALS {(liveMat && liveMat.IsKeywordEnabled("_DISABLE_DECALS"))}, _SupportDecals {(liveMat && liveMat.HasProperty("_SupportDecals") ? liveMat.GetFloat("_SupportDecals") : -1)}");
        terrain.Flush();
        MirrorHdFootprints.TestTerrains = new[] { terrain };

        var camGo = new GameObject("cam") { tag = "MainCamera" }; var cam = camGo.AddComponent<Camera>(); var hd = camGo.AddComponent<HDAdditionalCameraData>();
        cam.fieldOfView = 60; cam.nearClipPlane = 0.1f; cam.farClipPlane = 300; cam.aspect = (float)W / H;
        hd.customRenderingSettings = true;
        foreach (var f in new[] { FrameSettingsField.Decals, FrameSettingsField.DecalLayers, FrameSettingsField.Postprocess })
            hd.renderingPathCustomFrameSettingsOverrideMask.mask[(uint)f] = true;
        hd.renderingPathCustomFrameSettings.SetEnabled(FrameSettingsField.Decals, true);
        hd.renderingPathCustomFrameSettings.SetEnabled(FrameSettingsField.DecalLayers, false);
        hd.renderingPathCustomFrameSettings.SetEnabled(FrameSettingsField.Postprocess, false);
        hd.antialiasing = HDAdditionalCameraData.AntialiasingMode.None;
        var rt = new RenderTexture(W, H, 24, RenderTextureFormat.ARGB32); cam.targetTexture = rt;
        var tex = new Texture2D(W, H, TextureFormat.RGBA32, false);
        var ground = new Vector3(32, terrain.SampleHeight(new Vector3(32, 0, 32)), 32);
        cam.transform.SetPositionAndRotation(ground + new Vector3(0, 2.5f, -1.4f), Quaternion.Euler(60, 0, 0));

        Material[] mats = { liveMat, null };   // null = Unity's default terrain material for this pipeline
        string[] names = { "DF_TerrainCliff (live)", "default HDRP terrain" };
        for (int mi = 0; mi < mats.Length; mi++)
        {
            terrain.materialTemplate = mats[mi];
            if (mi == 1) terrain.materialTemplate = asset ? asset.defaultTerrainMaterial : null;
            L($"--- receiver: {names[mi]} ({(terrain.materialTemplate ? terrain.materialTemplate.shader.name : "built-in default")})");
            Color32[] refPx = null;
            for (int i = 0; i < 4; i++) refPx = Grab(cam, rt, tex);   // warm-up
            var ref2 = Grab(cam, rt, tex); Save(tex, mi + "_reference");
            L($"reference: mean {Mean(refPx)}, noise frame-to-frame {Diff(refPx, ref2)} pixels");

            // control: a solid red HDRP/Decal, 1 m box straight down
            var cm = new Material(Shader.Find("HDRP/Decal")) { name = "control red decal" };
            cm.SetColor("_BaseColor", new Color(1, 0, 0, 1)); cm.SetFloat("_AffectAlbedo", 1); cm.SetFloat("_AffectNormal", 0); cm.SetFloat("_DecalBlend", 1);
            HDMaterial.ValidateMaterial(cm);
            var cgo = new GameObject("control decal"); cgo.SetActive(false);
            var cp = cgo.AddComponent<DecalProjector>(); cp.material = cm; cp.size = new Vector3(1, 1, 1); cp.pivot = Vector3.zero;
            cgo.transform.SetPositionAndRotation(ground, Quaternion.LookRotation(Vector3.down, Vector3.forward)); cgo.SetActive(true);
            Grab(cam, rt, tex); var c = Grab(cam, rt, tex);
            Save(tex, mi + "_control"); L($"control red decal: {Diff(refPx, c)} pixels changed, mean {Mean(c)}");
            Object.DestroyImmediate(cgo);

            // the real path: MirrorHdFootprints.AddPrint through the stride model of a walking player is heavy to fake here;
            // use the public test step with a body-less local player walking across the view
            MirrorHdFootprints.ResetForTest();
            Check(MirrorHdFootprints.InitMaterials(), "runtime decal materials built");
            var m1 = MirrorHdFootprints.Materials != null ? MirrorHdFootprints.Materials[1] : null;
            L($"snow material: {(m1 ? m1.name + " / " + m1.shader.name + " keywords [" + string.Join(" ", m1.shaderKeywords) + "]" : "NULL")}, base map {(m1 && m1.GetTexture("_BaseColorMap") ? m1.GetTexture("_BaseColorMap").name : "none")}");
            for (int s = 0; s < 120; s++)
            {
                var body = ground + new Vector3(-0.3f, 0, -3f + s * (6f / 120f)); body.y = terrain.SampleHeight(body);
                MirrorHdFootprints.TestFrame(1f / 30f);
                MirrorHdFootprints.Step(1, ActorKind.LocalPlayer, body, null, 1f / 30f);
            }
            MirrorHdFootprints.TestFrame(0.001f);
            L($"prints placed: {MirrorHdFootprints.Live} live, {MirrorHdFootprints.PrintsMade} made");
            var root = GameObject.Find("Mirror footprints");
            if (root)
            {
                int k = 0;
                foreach (var pr in root.GetComponentsInChildren<DecalProjector>(true))
                {
                    if (k++ < 3) L($"  print {pr.transform.position} fwd {pr.transform.forward} size {pr.size} pivot {pr.pivot} fade {F(pr.fadeFactor)} draw {F(pr.drawDistance)} mat {(pr.material ? pr.material.name : "NULL")} valid {pr.IsValid()} active {pr.isActiveAndEnabled}");
                }
            }
            Grab(cam, rt, tex); var p = Grab(cam, rt, tex);
            int d = Diff(refPx, p); Save(tex, mi + "_prints");
            float dark = Darkest(refPx, p);
            L($"footprints: {d} pixels changed, mean {Mean(p)}, deepest point {F(100 * dark)} % darker than the snow next to it");
            Check(d > 300 && dark > 0.2f, $"footprints visible on {names[mi]} (pass 8 look: ~4 % darker = invisible in game)");
            MirrorHdFootprints.ResetForTest();
            foreach (var g in Object.FindObjectsByType<GameObject>(FindObjectsInactive.Include, FindObjectsSortMode.None)) if (g && g.name == "Mirror footprints") Object.DestroyImmediate(g);
        }
        Object.DestroyImmediate(rt);
    }

    static void Check(bool ok, string what) => L((ok ? "PASS " : "FAIL ") + what);

    static Color32[] Grab(Camera cam, RenderTexture rt, Texture2D tex)
    {
        cam.Render();
        RenderTexture.active = rt; tex.ReadPixels(new Rect(0, 0, W, H), 0, 0); tex.Apply(); RenderTexture.active = null;
        return tex.GetPixels32();
    }

    static int Diff(Color32[] a, Color32[] b)
    {
        int n = 0;
        for (int i = 0; i < a.Length; i++) if (Mathf.Abs(a[i].r - b[i].r) + Mathf.Abs(a[i].g - b[i].g) + Mathf.Abs(a[i].b - b[i].b) > 6) n++;
        return n;
    }

    static float Darkest(Color32[] a, Color32[] b)
    {
        float best = 0;
        for (int i = 0; i < a.Length; i++)
        {
            float la = a[i].r + a[i].g + a[i].b, lb = b[i].r + b[i].g + b[i].b;
            if (la > 30) best = Mathf.Max(best, (la - lb) / la);
        }
        return best;
    }

    static string Mean(Color32[] a)
    {
        long r = 0, g = 0, b = 0; foreach (var c in a) { r += c.r; g += c.g; b += c.b; }
        int n = Mathf.Max(1, a.Length); return $"({r / n}, {g / n}, {b / n})";
    }
}
#endif
