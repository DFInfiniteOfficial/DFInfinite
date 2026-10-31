// Headless check for the "invisible creatures with shadows" bug (2026-10-26): the live client sends the creature's own .sfam
// as a skinned part (servant_of_malaut.sfam, malaut_acolyte.sfam, ...). Before the fix MirrorPartSet hid the prefab body as
// soon as such a part existed, even when the part mesh was not in the parts library -> nothing drawn.
// Batch: -executeMethod DFMirrorMissingPartsTest.Run (ImportParts + captures) or RunOnly (captures only).
// Screenshots Screenshots\mirror_x01..x06_*.png; log lines "[DFMirror] MISSTEST ...".
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Xml;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorMissingPartsTest
{
    static string ShotDir => DFPaths.Screenshots;
    const string CharLib = "Assets/DFMirror/Resources/DFMirrorCharacters.asset";
    static string DfData => DFPaths.Combine(DFPaths.Data64, "dev", "dfdata");

    public static void Run() { DFCharacterImport.ImportParts(); RunOnly(); }

    /// <summary>The definition's own mesh parts (xml/animations/model.xml RenderInformation/FileName/Normal/Meshes) as the client names them.</summary>
    static List<string> OwnParts(string model)
    {
        var list = new List<string>();
        var doc = new XmlDocument(); doc.Load(Path.Combine(DfData, "xml", "animations", model + ".xml"));
        var meshes = doc.SelectSingleNode("/SFObject/RenderInformation/FileName/Normal/Meshes");
        if (meshes == null) return list;
        foreach (XmlNode n in meshes.ChildNodes)
            if (n.Name.StartsWith("Set")) { var s = n.SelectSingleNode("SFString"); if (s != null) list.Add("mesh/sfa/" + s.Attributes["Value"].Value.ToLowerInvariant()); }
        return list;
    }

    [MenuItem("Darkfall/Mirror/Test missing parts (screenshots)")]
    public static void RunOnly()
    {
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        MirrorCharacterLibrary.Reload(); MirrorPartLibrary.Reload();
        var lib = AssetDatabase.LoadAssetAtPath<MirrorCharacterLibrary>(CharLib);
        var byName = new Dictionary<string, GameObject>();
        for (int i = 0; i < lib.names.Length; i++) byName[lib.names[i]] = lib.PrefabAt(i);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        reader.mappingName = DFMirrorTools.TestMapping; // private: the live client owns Local\DF64UnityMirror_v1
        env.Init();
        string[] malaut = { "servant_of_malaut", "malaut_acolyte", "malaut_beguiler" };
        string[] others = { "servant_of_malaut_greater", "goblin_scout", "goblin_fighter", "goblin_shaman", "human_bandit_02", "human_bandit_03", "human_fighter_m_01" };
        int fails = 0;
        using (var w = new MirrorFakeWriter(DFMirrorTools.TestMapping))
        {
            w.GroundY = DFMirrorTools.TerrainY;
            w.orbitSeconds = 1e9;
            w.centerX = 3060.8; w.centerZ = -1583.1; w.centerY = DFMirrorTools.TerrainY(w.centerX, w.centerZ);
            // mode: 0 = real own part names (converted), 1 = a part name that is not in the library
            void Row(IList<string> models, double spacing, float yaw, int mode)
            {
                w.characters.Clear();
                for (int i = 0; i < models.Count; i++)
                {
                    if (!byName.TryGetValue(models[i], out var prefab)) { Debug.LogError("[DFMirror] MISSTEST no prefab " + models[i]); fails++; continue; }
                    var fc = DFCharacterImport.Fake(prefab, w.centerX + (i - (models.Count - 1) / 2.0) * spacing, w.centerZ, yaw, false, 3);
                    var names = mode == 1 ? new List<string> { "mesh/sfa/__mirror_missing_test.sfam" } : OwnParts(models[i]);
                    for (int k = 0; k < names.Count; k++)
                        fc.parts.Add(new MirrorPartState { meshName = names[k], shaderName = "ShaderAnim.xml", partIndex = (uint)k, attachBone = -1, materialCount = 1, qw = 1, sx = 1, sy = 1, sz = 1,
                                                           flags = MirrorProtocol.PartVisible | MirrorProtocol.PartSkinned });
                    w.characters.Add(fc);
                }
            }
            // (name, legacy rule, models, mode, spacing, yaw, radius, height, look, expectBase, expectParts)
            var shots = new List<(string name, bool legacy, string[] models, int mode, double sp, float yaw, double r, double h, double look, bool expectVisible)>
            {
                ("x01_legacy_missing_part", true, malaut, 1, 2.2, 0, 8, 2.0, 1.2, false),
                ("x02_fixed_missing_part", false, malaut, 1, 2.2, 0, 8, 2.0, 1.2, true),
                ("x03_converted_parts", false, malaut, 0, 2.2, 0, 8, 2.0, 1.2, true),
                ("x04_converted_close", false, malaut, 0, 1.8, 30, 4.5, 1.7, 1.2, true),
                ("x05_converted_back", false, malaut, 0, 2.2, 180, 8, 2.0, 1.2, true),
                ("x06_prev_missing_others", false, others, 0, 1.9, 0, 9, 2.0, 1.0, true),
            };
            foreach (var s in shots)
            {
                MirrorPartSet.KeepBaseUntilBuilt = !s.legacy;
                actors.Clear(); // fresh part sets per shot (signatures are cached per actor)
                Row(s.models, s.sp, s.yaw, s.mode);
                w.radius = s.r; w.height = s.h; w.lookHeight = s.look;
                w.WriteFrame(0, 11f, 0, 0, 0, -1, 0);
                if (!reader.Poll(true)) { Debug.LogError("[DFMirror] MISSTEST no frame for " + s.name); fails++; continue; }
                cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader);
                DFMirrorTools.Render(cam.GetComponent<Camera>(), Path.Combine(ShotDir, $"mirror_{s.name}.png"), out _, out _);
                var rootGo = GameObject.Find("Mirror Actors");
                var lines = new List<string>();
                foreach (Transform a in rootGo.transform)
                {
                    if (!a.gameObject.activeSelf) continue;
                    var drv = a.GetComponent<MirrorSkeletonDriver>(); var ps = a.GetComponent<MirrorPartSet>();
                    if (!drv || !ps) { lines.Add($"{a.name}: no driver/part set FAIL"); fails++; continue; }
                    int baseOn = 0, partOn = 0; var lo = Vector3.one * 1e9f; var hi = -lo; int blackMats = 0;
                    foreach (var smr in a.GetComponentsInChildren<SkinnedMeshRenderer>())
                    {
                        if (!smr.enabled || !smr.gameObject.activeInHierarchy) continue;
                        if (smr.name.StartsWith("part ")) partOn++; else baseOn++;
                        foreach (var m in smr.sharedMaterials) if (MirrorPartLibrary.Usable(m) != m) blackMats++;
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
                    bool visible = baseOn + partOn > 0;
                    float hgt = visible ? hi.y - lo.y : 0, feet = visible ? lo.y - (float)DFMirrorTools.TerrainY(a.position.x, a.position.z) : 0;
                    bool ok = visible == s.expectVisible && blackMats == 0;
                    if (visible) ok &= hgt > 0.5f && hgt < 8f && feet > -0.3f && feet < 0.5f;
                    if (s.expectVisible && s.mode == 0) ok &= partOn > 0 && baseOn == 0; // converted: drawn by its parts, base hidden
                    if (!ok) fails++;
                    lines.Add($"{drv.model}: base {baseOn} parts {partOn}/{ps.PartCount} h {hgt:F2} feet {feet:+0.00;-0.00} black {blackMats}{(ok ? "" : " FAIL")}");
                }
                Debug.Log($"[DFMirror] MISSTEST {s.name} (legacy {s.legacy}): " + string.Join(" | ", lines));
            }
            // ---- spell effect meshes (sfx_*.sfm attached to the caster like the live sfx_admin_01: flags visible|attached, bone -1,
            // local in inches, scale 39.37): must be MeshSfx (blended, no shadows), and gone the frame the client stops sending them
            MirrorPartSet.KeepBaseUntilBuilt = true;
            actors.Clear();
            var sfx = new (string mesh, string shader, string tex, float x, float y, float z)[]
            {
                ("mesh/sfx_lightning_blast_01.sfm", "shadersfx_meshexplotion.xml", "sfx_lightening_narrow_blast_01.tga", -40, 40, 0),
                ("mesh/sfx_lightning_circle_01.sfm", "shaderspellsfx_firemagic.xml", "sfx_lightening_narrow_blast_01.tga", 0, 5, 0),
                ("mesh/sfx_firemagic_01.sfm", "shadersfx_meshexplotion.xml", "sfx_fire_narrow_blast_01.tga", 40, 40, 0),
                ("mesh/sfx_fire_explotion_01.sfm", "shadersfx_meshexplotion_control.xml", "sfx_fire_explotion_01.tga", 0, 90, 30),
                ("mesh/sfx_admin_01.sfm", "shadermetalrotate.xml", null, 0, 0, 0),
            };
            void Caster(bool withSfx)
            {
                w.characters.Clear();
                var fc = DFCharacterImport.Fake(byName["hum_m"], w.centerX, w.centerZ, 0, false, 2);
                if (withSfx)
                    for (int k = 0; k < sfx.Length; k++)
                    {
                        var q = new MirrorPartState { meshName = sfx[k].mesh, shaderName = sfx[k].shader, sourceObjectId = 90000 + (ulong)k, attachBone = -1, materialCount = 1,
                                                      flags = MirrorProtocol.PartVisible | MirrorProtocol.PartAttachedObject, px = sfx[k].x, py = sfx[k].y, pz = sfx[k].z,
                                                      qw = 1, sx = 1 / 0.0254f, sy = 1 / 0.0254f, sz = 1 / 0.0254f };
                        if (sfx[k].tex != null) q.AddTexture(0, sfx[k].tex);
                        fc.parts.Add(q);
                    }
                w.characters.Add(fc);
            }
            foreach (var (shot, on, t) in new[] { ("x07_sfx_on", true, 0.0), ("x07b_sfx_on_later", true, 0.7), ("x08_sfx_gone", false, 1.0) })
            {
                Caster(on);
                w.radius = 5; w.height = 1.8; w.lookHeight = 1.2;
                w.WriteFrame(t, 11f, 0, 0, 0, -1, 0);
                if (!reader.Poll(true)) { Debug.LogError("[DFMirror] MISSTEST no frame for " + shot); fails++; continue; }
                cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader);
                DFMirrorTools.Render(cam.GetComponent<Camera>(), Path.Combine(ShotDir, $"mirror_{shot}.png"), out _, out _);
                var rootGo = GameObject.Find("Mirror Actors");
                int fx = 0, fxShadow = 0, opaqueSfx = 0, sfxShadow = 0, sfxObjects = 0;
                foreach (var mr in rootGo.GetComponentsInChildren<MeshRenderer>())
                {
                    if (!mr.name.StartsWith("part sfx_")) continue;
                    sfxObjects++;
                    bool isFx = mr.sharedMaterial && mr.sharedMaterial.shader.name == "DFMirror/MeshSfx";
                    if (isFx) { fx++; if (mr.shadowCastingMode != UnityEngine.Rendering.ShadowCastingMode.Off || mr.receiveShadows) fxShadow++; }
                    else { opaqueSfx++; if (mr.shadowCastingMode != UnityEngine.Rendering.ShadowCastingMode.Off) sfxShadow++; }
                }
                bool ok = on ? fx == 4 && opaqueSfx == 1 && fxShadow == 0 && sfxShadow == 0 : sfxObjects == 0;
                if (!ok) fails++;
                Debug.Log($"[DFMirror] MISSTEST {shot}: sfx parts {sfxObjects} (MeshSfx {fx}, opaque {opaqueSfx}), shadow casters {fxShadow + sfxShadow}{(ok ? "" : " FAIL")}");
            }
        }
        MirrorPartSet.KeepBaseUntilBuilt = true;
        actors.Clear();
        Debug.Log($"[DFMirror] MISSTEST done, {fails} failures");
    }
}
