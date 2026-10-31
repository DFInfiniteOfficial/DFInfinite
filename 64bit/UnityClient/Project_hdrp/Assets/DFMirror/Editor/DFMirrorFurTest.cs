// 2026-10-27 shell fur (Runtime/Fur): import settings for the fur maps, the FurShell material asset, headless fur-off /
// fur-on captures of mahirim_m (naked, painted armour, swapped torso, robe, attached pieces, full banded / plate, walking,
// mid LOD) and a render-cost measurement (1 and 30 furred actors, fur off / LOD / all near).
// Batch: Unity.exe -batchmode -quit -projectPath ...\Project -executeMethod DFMirrorFurTest.Run [-dfFurShots <dir>]
//        -executeMethod DFMirrorFurTest.Perf          (log lines "[DFMirror] FURPERF ...")
//        -executeMethod DFMirrorFurTest.RunAndBuild   (captures + perf + world player build, -dfMirrorBuildExe <exe>)
// Shots: <dir>\<shot>_off.png / <shot>_on.png; log lines "[DFMirror] FURTEST ...".
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public class DFMirrorFurImport : AssetPostprocessor
{
    void OnPreprocessTexture()
    {
        if (!assetPath.Contains("/Resources/" + MirrorFurProfiles.Root + "/")) return;
        var ti = (TextureImporter)assetImporter;
        ti.textureType = TextureImporterType.Default; ti.sRGBTexture = false; ti.isReadable = true;
        ti.mipmapEnabled = true; ti.wrapMode = TextureWrapMode.Clamp; ti.maxTextureSize = 512; ti.anisoLevel = 2;
        ti.alphaSource = TextureImporterAlphaSource.None;
        ti.textureCompression = TextureImporterCompression.Uncompressed;
    }
}

public static class DFMirrorFurTest
{
    static string DefaultDir => DFPaths.Combine(DFPaths.UnityClient, "Project", "Screenshots", "fur");
    const string MatPath = "Assets/DFMirror/Runtime/Fur/Resources/DFMirrorFur/FurShell.mat";
    const string Model = "mahirim_m";

    static string Arg(string name)
    {
        var a = Environment.GetCommandLineArgs();
        for (int i = 0; i + 1 < a.Length; i++) if (a[i] == name) return a[i + 1];
        return null;
    }

    public static void EnsureAssets()
    {
        AssetDatabase.Refresh();
        foreach (var g in AssetDatabase.FindAssets("t:Texture2D", new[] { "Assets/DFMirror/Runtime/Fur" }))
        {
            var ti = AssetImporter.GetAtPath(AssetDatabase.GUIDToAssetPath(g)) as TextureImporter;
            if (ti && (!ti.isReadable || ti.sRGBTexture || ti.maxTextureSize != 512)) AssetDatabase.ImportAsset(ti.assetPath, ImportAssetOptions.ForceUpdate);
        }
        var sh = Shader.Find("DFMirror/FurShell");
        if (!sh) throw new Exception("DFMirror/FurShell shader missing / not compiled");
        var m = AssetDatabase.LoadAssetAtPath<Material>(MatPath);
        if (!m) { m = new Material(sh) { name = "FurShell" }; AssetDatabase.CreateAsset(m, MatPath); }
        else if (m.shader != sh) { m.shader = sh; EditorUtility.SetDirty(m); }
        AssetDatabase.SaveAssets();
    }

    public static void RunAndBuild() { Run(); Perf(); DFMirrorWorld.Build(); }
    public static void RunAndPerf() { Run(); Perf(); }
    public static void PerfAndBuild() { Perf(); DFMirrorWorld.Build(); }

    // ---------------------------------------------------------------- outfits
    static MirrorPartState Skinned(string mesh, uint index, string shader, params (uint mat, string tex)[] tex)
    {
        var q = new MirrorPartState { meshName = "mesh/" + mesh, shaderName = shader, materialCount = (uint)Math.Max(1, tex.Length), qw = 1, sx = 1, sy = 1, sz = 1,
                                      partIndex = index, attachBone = -1, flags = MirrorProtocol.PartVisible | MirrorProtocol.PartSkinned };
        foreach (var t in tex) q.AddTexture(t.mat, t.tex);
        return q;
    }
    static MirrorPartState Head() => Skinned("mahirim_m_head.sfam", 0, "ShaderAnimOrkFace.xml", (0, "dds\\a1_mhm_m_head.dds"));
    static MirrorPartState Torso() => Skinned("mahirim_m_torso.sfam", 1, "shaderanimalphametal.xml", (0, "dds\\a1_mhm_m_torso.dds"));
    static MirrorPartState Arms(string arm = "dds\\a1_mhm_u_arm.dds") => Skinned("mahirim_m_arms.sfam", 2, "shaderanimalphametal.xml", (0, arm), (1, "dds\\a1_mhm_u_hand.dds"));
    static MirrorPartState Legs() => Skinned("mahirim_m_legs.sfam", 3, "shaderanimalphametal.xml", (0, "dds\\a1_mhm_u_leg.dds"), (1, "a1_mhm_u_foot.dds"));

    static List<MirrorPartState> Outfit(string what)
    {
        switch (what)
        {
            case null: case "naked": return new List<MirrorPartState> { Head(), Torso(), Arms(), Legs() };
            case "painted": return new List<MirrorPartState> { Head(), Torso(), Arms("dds\\k1_mhm_u_arm.dds"), Legs() };
            case "torso02": return new List<MirrorPartState> { Head(), Skinned("mahirim_m_torso02.sfam", 1, "shaderanimalphametal.xml", (0, "dds/k1_mhm_m_torso.dds")), Arms(), Legs() };
            case "robe": return new List<MirrorPartState> { Head(), Skinned("mahirim_m_robe_torso.sfam", 1, "ShaderAnimClothArmor.xml", (0, "dds/robe_torso_acolyte.dds")), Arms("dds\\robe_arm_acolyte.dds"), Legs() };
            case "attached":
            {
                var l = new List<MirrorPartState> { Head(), Torso(), Arms(), Legs() };
                foreach (var p in DFCharacterImport.OutfitPartsFor(Model, "plate", 91000))
                    if ((p.flags & MirrorProtocol.PartAttachedObject) != 0 && (p.meshName.Contains("boot") || p.meshName.Contains("glove") || p.meshName.Contains("elbow") || p.meshName.Contains("shoulder") || p.meshName.Contains("helmet")))
                        l.Add(p);
                return l;
            }
            case "girdles":
            {
                var l = new List<MirrorPartState> { Head(), Torso(), Arms(), Legs() };
                foreach (var p in DFCharacterImport.OutfitPartsFor(Model, "plate", 92000))
                    if ((p.flags & MirrorProtocol.PartAttachedObject) != 0 && (p.meshName.Contains("girdle") || p.meshName.Contains("greave"))) l.Add(p);
                return l;
            }
            default: return DFCharacterImport.OutfitPartsFor(Model, what, 93000);   // banded / plate (full outfits)
        }
    }

    class Rig { public MirrorReader reader; public MirrorEnvironment env; public MirrorActors actors; public MirrorCamera cam; }

    static Rig Open()
    {
        EnsureAssets();
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        var rig = new Rig();
        rig.reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        rig.env = rig.reader.GetComponent<MirrorEnvironment>();
        rig.actors = rig.reader.GetComponent<MirrorActors>();
        rig.cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(rig.reader, null);
        rig.reader.mappingName = DFMirrorTools.TestMapping;   // private mapping, never Local\DF64UnityMirror_v1
        rig.env.Init();
        MirrorCharacterLibrary.Reload(); MirrorPartLibrary.Reload(); MirrorFur.ClearCaches();
        return rig;
    }

    [MenuItem("Darkfall/Mirror/Fur captures (off vs on)")]
    public static void Run()
    {
        string dir = Arg("-dfFurShots") ?? DefaultDir;
        Directory.CreateDirectory(dir);
        var rig = Open();
        int fails = 0;
        var prefab = MirrorCharacterLibrary.FindNow(Model);
        if (!prefab) { Debug.LogError("[DFMirror] FURTEST no prefab " + Model); return; }
        const float tall = 85.15f * 0.0254f, headY = tall * 0.91f;
        double vx = 3060.8, vz = -1583.1;
        using (var w = new MirrorFakeWriter(DFMirrorTools.TestMapping))
        {
            w.GroundY = DFMirrorTools.TerrainY;
            w.orbitSeconds = 1e9;
            w.centerX = vx; w.centerZ = vz; w.centerY = DFMirrorTools.TerrainY(vx, vz);
            // (name, outfit, yaw, anim, t, radius, height, look, fov, hours, min fur renderers, max fur renderers, forceLod)
            var shots = new (string name, string outfit, float yaw, bool anim, double t, double r, double h, double look, float fov, float hours, int minFur, int maxFur, int lod)[]
            {
                ("a01_naked_front", "naked", 0, false, 0, tall * 1.25, tall * 0.62, tall * 0.55, 60, 14f, 6, 6, -1),
                ("a02_naked_back", "naked", 180, false, 0, tall * 1.25, tall * 0.62, tall * 0.55, 60, 14f, 6, 6, -1),
                ("a03_naked_side", "naked", 90, false, 0, tall * 1.25, tall * 0.62, tall * 0.55, 60, 14f, 6, 6, -1),
                ("a04_naked_face", "naked", 25, false, 0, 0.75, headY, headY - 0.05, 35, 14f, 6, 6, -1),
                ("a05_naked_shoulder_back", "naked", 150, false, 0, 0.9, tall * 0.8, tall * 0.75, 40, 14f, 6, 6, -1),
                ("a06_naked_walk", "naked", 60, true, 0.35, tall * 1.25, tall * 0.62, tall * 0.55, 60, 14f, 6, 6, -1),
                ("a07_naked_hips", "naked", 20, false, 0, 0.95, tall * 0.55, tall * 0.48, 40, 14f, 6, 6, -1),
                ("a08_naked_hand", "naked", 0, false, 0, 1.0, 1.35, 1.2, 40, 14f, 6, 6, -1),
                ("b01_painted_arms", "painted", 20, false, 0, tall * 1.1, tall * 0.62, tall * 0.6, 55, 14f, 5, 5, -1),
                ("b02_painted_arms_close", "painted", 90, false, 0, 1.6, 1.3, 1.05, 45, 14f, 5, 5, -1),
                ("c01_torso02", "torso02", 20, false, 0, tall * 1.1, tall * 0.62, tall * 0.6, 55, 14f, 5, 5, -1),
                ("c02_torso02_close", "torso02", 40, false, 0, 0.95, tall * 0.78, tall * 0.72, 40, 14f, 5, 5, -1),
                ("c03_robe", "robe", 20, false, 0, tall * 1.1, tall * 0.62, tall * 0.55, 55, 14f, 4, 4, -1),
                ("d01_attached_front", "attached", 20, false, 0, tall * 1.25, tall * 0.62, tall * 0.55, 60, 14f, 6, 6, -1),
                ("d02_attached_back", "attached", 200, false, 0, tall * 1.25, tall * 0.62, tall * 0.55, 60, 14f, 6, 6, -1),
                ("d03_attached_feet", "attached", 30, false, 0, 0.9, 0.45, 0.3, 40, 14f, 6, 6, -1),
                ("d04_attached_hand", "attached", 0, false, 0, 1.0, 1.35, 1.2, 40, 14f, 6, 6, -1),
                ("d05_attached_shoulder", "attached", 45, false, 0, 0.9, tall * 0.85, tall * 0.76, 40, 14f, 6, 6, -1),
                ("d06_attached_head", "attached", 30, false, 0, 0.8, headY + 0.05, headY - 0.02, 35, 14f, 6, 6, -1),
                ("d07_attached_walk", "attached", 70, true, 0.35, tall * 1.25, tall * 0.62, tall * 0.55, 60, 14f, 6, 6, -1),
                ("e01_girdles_greaves", "girdles", 30, false, 0, tall * 1.1, tall * 0.5, tall * 0.4, 55, 14f, 6, 6, -1),
                ("f01_banded_full", "banded", 20, false, 0, tall * 1.25, tall * 0.62, tall * 0.55, 60, 14f, 2, 4, -1),
                ("f02_plate_full", "plate", 20, false, 0, tall * 1.25, tall * 0.62, tall * 0.55, 60, 14f, 0, 2, -1),
                ("g01_naked_mid_lod", "naked", 20, false, 0, tall * 1.25, tall * 0.62, tall * 0.55, 60, 14f, 6, 6, 1),
                ("h01_naked_3m", "naked", 20, false, 0, 3.0, 1.5, 1.1, 50, 14f, 6, 6, -1),
                ("h02_naked_6m", "naked", 20, false, 0, 6.0, 1.7, 1.1, 50, 14f, 6, 6, -1),
                ("h03_naked_10m", "naked", 20, false, 0, 10.0, 1.9, 1.1, 50, 14f, 6, 6, -1),
                ("h04_attached_6m", "attached", 20, false, 0, 6.0, 1.7, 1.1, 50, 14f, 6, 6, -1),
                ("h05_walk_6m_back", "naked", 160, true, 0.35, 6.0, 1.7, 1.1, 50, 14f, 6, 6, -1),
                ("h06_sky_silhouette", "naked", 90, false, 1.0, 2.4, 0.9, tall * 1.2, 60, 14f, 6, 6, -1),
                ("h07_sky_backlit_dusk", "naked", 120, false, 1.0, 2.4, 0.9, tall * 1.2, 60, 18.3f, 6, 6, -1),
                ("g02_naked_dusk", "naked", 30, false, 0, tall * 1.25, tall * 0.62, tall * 0.55, 60, 18.6f, 6, 6, -1),
            };
            foreach (var s in shots)
            {
                foreach (int mode in new[] { -1, 0, 1 })   // -1 = background only (character mask for the luminance check), 0 = no fur, 1 = fur
                {
                    bool fur = mode == 1;
                    MirrorFur.Enabled = fur; MirrorFur.ForceLod = s.lod;
                    rig.actors.Clear();
                    var fc = DFCharacterImport.Fake(MirrorCharacterLibrary.FindNow(Model), vx + (s.name.EndsWith("_hand") ? 0.98 : 0), vz, s.yaw, s.anim, 2);   // hand shots: the right hand on the camera axis
                    fc.model = Model;
                    fc.parts.AddRange(Outfit(s.outfit));
                    w.characters.Clear(); if (mode >= 0) w.characters.Add(fc);
                    w.radius = s.r; w.height = s.h; w.lookHeight = s.look; w.fov = s.fov;
                    w.orbitSeconds = s.name.Contains("_sky_") ? 2 * Math.PI : 1e9;   // sky shots: camera swung round (t = 1 rad) towards open sky
                    bool ok = true;
                    var t0 = System.Diagnostics.Stopwatch.StartNew();
                    for (int f = 0; f < 3 && ok; f++)
                    {
                        w.WriteFrame(s.t + f * 0.001, s.hours, 0, 0, 0, 0.2f, 0);
                        if (!rig.reader.Poll(true)) { Debug.LogError("[DFMirror] FURTEST no frame " + s.name); fails++; ok = false; break; }
                        rig.cam.Apply(rig.reader.Current); rig.env.Apply(rig.reader.Current, rig.cam.transform); rig.actors.Apply(rig.reader);
                    }
                    double applyMs = t0.Elapsed.TotalMilliseconds;
                    if (!ok) continue;
                    DFMirrorTools.Render(rig.cam.GetComponent<Camera>(), Path.Combine(dir, $"{s.name}_{(mode < 0 ? "bg" : fur ? "on" : "off")}.png"), out _, out _);
                    if (!fur) continue;
                    // checks: fur renderers on the expected sections, armour coverage on the attached-piece regions
                    var root = GameObject.Find("Mirror Actors");
                    var furR = root.GetComponentsInChildren<SkinnedMeshRenderer>().Where(r => r.name.StartsWith(MirrorFur.FurPrefix) && r.enabled).ToList();
                    var lines = new List<string>();
                    int cutTotal = 0;
                    foreach (var r in furR)
                    {
                        var uv1 = new List<Vector2>(); r.sharedMesh.GetUVs(1, uv1);
                        int cut = uv1.Count(u => u.y < 0.3f); cutTotal += cut;
                        lines.Add($"{r.name.Substring(MirrorFur.FurPrefix.Length)}[{r.sharedMesh.vertexCount}v {r.sharedMaterials.Length}sh cut {cut}]");
                    }
                    bool good = furR.Count >= s.minFur && furR.Count <= s.maxFur;
                    if (s.outfit == "attached" || s.outfit == "girdles") good &= cutTotal > 50;
                    if (s.outfit == "naked") good &= cutTotal == 0;
                    if (s.outfit == "painted") good &= !furR.Any(r => r.name.EndsWith("arms 0"));
                    if (s.outfit == "torso02" || s.outfit == "robe") good &= !furR.Any(r => r.name.Contains("torso"));
                    if (!good) fails++;
                    Debug.Log($"[DFMirror] FURTEST {s.name}: fur renderers {furR.Count} cut vertices {cutTotal} apply {applyMs:F1} ms | {string.Join(" ", lines)}{(good ? "" : " FAIL")}");
                }
            }
        }
        MirrorFur.Enabled = true; MirrorFur.ForceLod = -1;
        rig.actors.Clear();
        Debug.Log($"[DFMirror] FURTEST mesh builds {MirrorFurMesh.BuildMs:F0} ms, coverage {MirrorFurMesh.CoverageBuilds} builds {MirrorFurMesh.CoverageMs:F0} ms ({MirrorFurMesh.CoverageRays} rays)");
        Debug.Log($"[DFMirror] FURTEST done, {fails} failures");
    }

    // ---------------------------------------------------------------- cost
    [MenuItem("Darkfall/Mirror/Fur render cost")]
    public static void Perf()
    {
        var rig = Open();
        var cam = rig.cam.GetComponent<Camera>();
        double vx = 3060.8, vz = -1583.1;
        var rt = new RenderTexture(1920, 1080, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 };
        var px = new Texture2D(1, 1, TextureFormat.RGBA32, false);
        using (var w = new MirrorFakeWriter(DFMirrorTools.TestMapping))
        {
            w.GroundY = DFMirrorTools.TerrainY;
            w.orbitSeconds = 1e9;
            w.centerX = vx; w.centerZ = vz; w.centerY = DFMirrorTools.TerrainY(vx, vz);
            w.radius = 3.2; w.height = 1.6; w.lookHeight = 1.2; w.fov = 60;
            // camera at (vx, vz - 3.2) looking +z: one actor 3.2 m away, or a 6 x 5 crowd 2.5 .. 26 m away
            foreach (int count in new[] { 1, 30 })
                foreach (var mode in new[] { "off", "lod", "near" })
                {
                    MirrorFur.Enabled = mode != "off"; MirrorFur.ForceLod = mode == "near" ? 0 : -1;
                    rig.actors.Clear(); MirrorFurMesh.CoverageMs = 0;
                    w.characters.Clear();
                    for (int i = 0; i < count; i++)
                    {
                        double x = count == 1 ? vx : vx + (i % 6 - 2.5) * 1.6, z = count == 1 ? vz : vz + (i / 6) * 4.8 - 0.7;
                        var fc = DFCharacterImport.Fake(MirrorCharacterLibrary.FindNow(Model), x, z, (i * 37) % 360, true, 2);
                        fc.model = Model;
                        fc.parts.AddRange(Outfit(i % 3 == 2 ? "attached" : i % 3 == 1 ? "painted" : "naked"));
                        w.characters.Add(fc);
                    }
                    cam.targetTexture = rt;
                    double apply = 0, render = 0; int frames = 0;
                    for (int f = 0; f < 70; f++)
                    {
                        var sw = System.Diagnostics.Stopwatch.StartNew();
                        w.WriteFrame(0.02 * f, 14f, 0, 0, 0, 0.2f, 0);
                        rig.reader.Poll(true);
                        rig.cam.Apply(rig.reader.Current); rig.env.Apply(rig.reader.Current, rig.cam.transform); rig.actors.Apply(rig.reader);
                        double a = sw.Elapsed.TotalMilliseconds;
                        sw.Restart();
                        cam.Render();
                        RenderTexture.active = rt; px.ReadPixels(new Rect(960, 540, 1, 1), 0, 0); px.Apply(); RenderTexture.active = null;   // waits for the GPU
                        double r = sw.Elapsed.TotalMilliseconds;
                        if (f >= 10) { apply += a; render += r; frames++; }   // first frames: mesh builds / coverage / shader warm-up
                    }
                    cam.targetTexture = null;
                    var root = GameObject.Find("Mirror Actors");
                    var furR = root ? root.GetComponentsInChildren<SkinnedMeshRenderer>().Where(r => r.name.StartsWith(MirrorFur.FurPrefix) && r.enabled).ToList() : new List<SkinnedMeshRenderer>();
                    int draws = furR.Sum(r => r.sharedMaterials.Length), near = furR.Count(r => r.sharedMaterials.Length > 12);
                    long tris = furR.Sum(r => (long)r.sharedMesh.GetIndexCount(0) / 3 * r.sharedMaterials.Length);
                    Debug.Log($"[DFMirror] FURPERF actors {count} fur {mode}: frame (render + GPU wait, 1920x1080) {render / frames:F2} ms, apply (CPU) {apply / frames:F2} ms | fur renderers {furR.Count} ({near} near), shell draws {draws}, shell triangles {tris / 1000}k");
                }
        }
        MirrorFur.Enabled = true; MirrorFur.ForceLod = -1;
        rig.actors.Clear();
        UnityEngine.Object.DestroyImmediate(rt); UnityEngine.Object.DestroyImmediate(px);
        Debug.Log("[DFMirror] FURPERF done");
    }
}
