// Pirate crew import (2026-10-31): 64bit\Art\pirate_crew\work\<NN_name>\<mesh>.mirror.json (+ textures) -> prefabs in
// Assets/DFMirror/PirateCrew/Resources/DFPirateCrew/<key>.prefab, the same structure DFCharacterImport.Build makes
// (MirrorSkeletonDriver on the root, donor reference skeleton, SkinnedMeshRenderer, inches below the root), with
// DFMirror/HDLit materials that also take the Meshy normal map and metallic / smoothness map.
// Writes ONLY under Assets/DFMirror/PirateCrew. Batch: -executeMethod PirateCrewImport.ImportAndTest
//   ImportAll : textures, materials, meshes, prefabs
//   Test      : every key through MirrorActors.ModelResolver (the registration hook), skeleton / mesh checks, three donor
//               poses per model applied the way MirrorSkeletonDriver applies the mirror feed, and an HDRP line-up render
//               -> 64bit\Art\pirate_crew\work\unity_lineup_<pose>.png
using System;
using System.Collections.Generic;
using System.IO;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;

public static class PirateCrewImport
{
    const string Dir = "Assets/DFMirror/PirateCrew";
    const string TexDir = Dir + "/Textures", MatDir = Dir + "/Materials", MeshDir = Dir + "/Meshes", PrefabDir = Dir + "/Resources/" + PirateCrewModels.Root;
    static string WorkDir => DFPaths.Combine(DFPaths.Root, "64bit", "Art", "pirate_crew", "work");
    // key (render definition) -> pipeline folder
    static readonly Dictionary<string, string> Folder = new Dictionary<string, string>
    {
        { "pirate_deckhand", "01_deckhand" }, { "pirate_boarder", "02_boarder" }, { "pirate_rigger", "03_rigger" },
        { "pirate_sea_witch", "04_sea_witch" }, { "pirate_quartermaster", "05_quartermaster" }, { "pirate_captain", "06_boss_captain" },
        { "drowned_crewman", "07_drowned_crewman" },
    };

    [Serializable] class BoneJ { public string name; public int parent; public float[] pos, rot; }
    [Serializable] class SubJ { public int material; public string texture, authored, shader; public int[] indices; }
    [Serializable] class PartJ { public string name; public int vertexCount; public float[] positions, normals, uvs, weight0, weight1; public int[] bone0, bone1; public SubJ[] submeshes; }
    [Serializable] class CharJ { public string model; public BoneJ[] bones; public PartJ[] parts; }
    [Serializable] class ClipJ { public string name; public float[] pose; }
    [Serializable] class PosesJ { public ClipJ[] clips; }

    static void EnsureFolder(string path)
    {
        if (AssetDatabase.IsValidFolder(path)) return;
        EnsureFolder(Path.GetDirectoryName(path).Replace('\\', '/'));
        AssetDatabase.CreateFolder(Path.GetDirectoryName(path).Replace('\\', '/'), Path.GetFileName(path));
    }

    static string MeshName(string folder) => "pirate_crew_" + folder.Substring(folder.IndexOf('_') + 1);

    static Texture2D Tex(string folder, string suffix, bool normal, bool linear)
    {
        string mesh = MeshName(folder), file = $"{mesh}_01{suffix}.png", src = Path.Combine(WorkDir, folder, file), dst = $"{TexDir}/{file}";
        if (!File.Exists(src)) { Debug.LogWarning($"[PirateCrew] missing {src}"); return null; }
        File.Copy(src, dst, true);
        AssetDatabase.ImportAsset(dst, ImportAssetOptions.ForceUpdate);
        var ti = (TextureImporter)AssetImporter.GetAtPath(dst);
        ti.textureType = normal ? TextureImporterType.NormalMap : TextureImporterType.Default;
        ti.sRGBTexture = !linear && !normal; ti.mipmapEnabled = true; ti.maxTextureSize = 2048;
        ti.textureCompression = TextureImporterCompression.CompressedHQ; ti.alphaSource = linear ? TextureImporterAlphaSource.FromInput : TextureImporterAlphaSource.None;
        ti.SaveAndReimport();
        return AssetDatabase.LoadAssetAtPath<Texture2D>(dst);
    }

    static Material Mat(string key, string folder)
    {
        var albedo = Tex(folder, "", false, false); var nrm = Tex(folder, "_normal", true, true); var metal = Tex(folder, "_metal", false, true);
        string path = $"{MatDir}/{key}.mat";
        var m = AssetDatabase.LoadAssetAtPath<Material>(path); bool create = !m;
        if (create) m = new Material(Shader.Find(MirrorPartLibrary.LitShader));
        MirrorPartLibrary.ApplyStyle(m, MirrorPartLibrary.Opaque, albedo, null, MirrorPartLibrary.ShaderOf("shaderanimckey.xml"));
        if (nrm && m.HasProperty("_BumpMap")) { m.SetTexture("_BumpMap", nrm); m.SetFloat("_BumpScale", 1f); m.EnableKeyword("_NORMALMAP"); }
        if (metal && m.HasProperty("_MetallicGlossMap"))
        {
            m.SetTexture("_MetallicGlossMap", metal); m.SetFloat("_Metallic", 1f); m.SetFloat("_GlossMapScale", 1f); m.SetFloat("_Smoothness", 1f);
            m.SetFloat("_SmoothnessTextureChannel", 0); m.DisableKeyword("_SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A"); m.EnableKeyword("_METALLICSPECGLOSSMAP");
        }
        if (create) AssetDatabase.CreateAsset(m, path); else EditorUtility.SetDirty(m);
        return m;
    }

    public static void ImportAll()
    {
        foreach (var d in new[] { TexDir, MatDir, MeshDir, PrefabDir }) EnsureFolder(d);
        int n = 0;
        foreach (var kv in Folder)
        {
            string key = kv.Key, folder = kv.Value, json = Path.Combine(WorkDir, folder, MeshName(folder) + ".mirror.json");
            if (!File.Exists(json)) { Debug.LogError($"[PirateCrew] missing {json}"); continue; }
            var c = JsonUtility.FromJson<CharJ>(File.ReadAllText(json));
            Build(key, c, Mat(key, folder)); n++;
        }
        AssetDatabase.SaveAssets();
        Debug.Log($"[PirateCrew] IMPORT {n}/{Folder.Count} prefabs -> {PrefabDir}");
    }

    static void Build(string key, CharJ c, Material mat)
    {
        int nb = c.bones.Length;
        var root = new GameObject(key);
        var bones = new Transform[nb]; var refPos = new Vector3[nb]; var refRot = new Quaternion[nb]; var parents = new int[nb];
        for (int i = 0; i < nb; i++)
        {
            var b = c.bones[i];
            bones[i] = new GameObject(b.name).transform; parents[i] = i == 0 ? -1 : b.parent;
            refPos[i] = new Vector3(b.pos[0], b.pos[1], b.pos[2]);
            var q = Quaternion.Normalize(new Quaternion(b.rot[0], b.rot[1], b.rot[2], b.rot[3]));
            refRot[i] = i == 0 ? Quaternion.Inverse(q) : q;   // SF3DEngine: the root uses the inverse authored quaternion
        }
        for (int i = 0; i < nb; i++) bones[i].SetParent(i == 0 ? root.transform : bones[parents[i]], false);
        for (int i = 0; i < nb; i++) { bones[i].localPosition = refPos[i]; bones[i].localRotation = refRot[i]; bones[i].localScale = Vector3.one; }
        var drv = root.AddComponent<MirrorSkeletonDriver>();
        drv.model = key; drv.bones = bones; drv.parents = parents; drv.refPos = refPos; drv.refRot = refRot;
        foreach (var p in c.parts)
        {
            var go = new GameObject(key + "_mesh"); go.transform.SetParent(root.transform, false);
            int nv = p.vertexCount;
            var mesh = new Mesh { name = key };
            if (nv > 65535) mesh.indexFormat = IndexFormat.UInt32;
            var v = new Vector3[nv]; var nn = new Vector3[nv]; var uv = new Vector2[nv]; var bw = new BoneWeight[nv];
            for (int i = 0; i < nv; i++)
            {
                v[i] = new Vector3(p.positions[3 * i], p.positions[3 * i + 1], p.positions[3 * i + 2]);
                nn[i] = new Vector3(p.normals[3 * i], p.normals[3 * i + 1], p.normals[3 * i + 2]).normalized;
                uv[i] = new Vector2(p.uvs[2 * i], p.uvs[2 * i + 1]);
                bw[i] = new BoneWeight { boneIndex0 = p.bone0[i], weight0 = p.weight0[i], boneIndex1 = p.bone1[i], weight1 = p.weight1[i] };
            }
            mesh.vertices = v; mesh.normals = nn; mesh.uv = uv; mesh.boneWeights = bw;
            var bind = new Matrix4x4[nb];
            for (int i = 0; i < nb; i++) bind[i] = bones[i].worldToLocalMatrix * go.transform.localToWorldMatrix;
            mesh.bindposes = bind;
            mesh.subMeshCount = p.submeshes.Length;
            var mats = new Material[p.submeshes.Length];
            for (int s = 0; s < p.submeshes.Length; s++) { mesh.SetTriangles(p.submeshes[s].indices, s, false); mats[s] = mat; }
            mesh.RecalculateBounds(); mesh.RecalculateTangents();
            string meshPath = $"{MeshDir}/{key}.asset";
            if (AssetDatabase.LoadAssetAtPath<Mesh>(meshPath)) AssetDatabase.DeleteAsset(meshPath);
            AssetDatabase.CreateAsset(mesh, meshPath);
            var smr = go.AddComponent<SkinnedMeshRenderer>();
            smr.sharedMesh = mesh; smr.bones = bones; smr.rootBone = bones[0]; smr.sharedMaterials = mats;
            smr.quality = SkinQuality.Bone2; smr.updateWhenOffscreen = false; smr.skinnedMotionVectors = false;
            smr.shadowCastingMode = ShadowCastingMode.On; smr.receiveShadows = true;
            var toRoot = bones[0].worldToLocalMatrix * go.transform.localToWorldMatrix;
            var bb = new Bounds(toRoot.MultiplyPoint3x4(v[0]), Vector3.zero);
            for (int i = 1; i < nv; i++) bb.Encapsulate(toRoot.MultiplyPoint3x4(v[i]));
            bb.Expand(Mathf.Max(bb.size.x, bb.size.y, bb.size.z) * 0.6f);
            smr.localBounds = bb;
        }
        PrefabUtility.SaveAsPrefabAsset(root, $"{PrefabDir}/{key}.prefab");
        UnityEngine.Object.DestroyImmediate(root);
    }

    // ------------------------------------------------------------------ headless check
    public static void ImportAndTest() { ImportAll(); Test(); }

    static void Pose(MirrorSkeletonDriver d, float[] pose)
    {
        for (int i = 0; i < d.bones.Length; i++)
        {
            d.bones[i].localPosition = new Vector3(pose[7 * i], pose[7 * i + 1], pose[7 * i + 2]);
            d.bones[i].localRotation = new Quaternion(pose[7 * i + 3], pose[7 * i + 4], pose[7 * i + 5], pose[7 * i + 6]);
        }
    }

    public static void Test()
    {
        int fails = 0;
        void Check(string what, bool ok) { if (!ok) fails++; Debug.Log($"[PirateCrew] {(ok ? "PASS" : "FAIL")} {what}"); }
        PirateCrewModels.Register();
        Check("registration hook installed (MirrorActors.ModelResolver)", MirrorActors.ModelResolver != null);
        var poses = new Dictionary<string, List<KeyValuePair<string, float[]>>>();
        foreach (var kv in Folder)
        {
            string key = kv.Key, folder = kv.Value;
            var go = MirrorActors.ModelResolver(key, ActorKind.Npc);
            Check($"{key}: resolves through the hook", go != null);
            if (!go) continue;
            var d = go.GetComponent<MirrorSkeletonDriver>(); var smr = go.GetComponentInChildren<SkinnedMeshRenderer>();
            var json = JsonUtility.FromJson<CharJ>(File.ReadAllText(Path.Combine(WorkDir, folder, MeshName(folder) + ".mirror.json")));
            Check($"{key}: skeleton {d.bones.Length} bones = donor {json.bones.Length}", d && d.bones.Length == json.bones.Length && d.bones.Length >= 40);
            Check($"{key}: mesh {smr.sharedMesh.vertexCount} vertices, {smr.sharedMesh.triangles.Length / 3} triangles, material {smr.sharedMaterial.shader.name}",
                  smr.sharedMesh.vertexCount == json.parts[0].vertexCount && smr.sharedMaterial && smr.sharedMaterial.shader.isSupported);
            var baked = new Mesh(); smr.BakeMesh(baked);
            bool finite = true; foreach (var p in baked.vertices) finite &= !float.IsNaN(p.x) && !float.IsInfinity(p.x);
            Check($"{key}: bind pose bakes finite, height {baked.bounds.size.y:F1} in", finite && baked.bounds.size.y > 60 && baked.bounds.size.y < 80);
            var pj = Path.Combine(WorkDir, folder, MeshName(folder) + ".poses.json");
            var list = new List<KeyValuePair<string, float[]>>();
            if (File.Exists(pj))
            {
                var pf = JsonUtility.FromJson<PosesJ>(File.ReadAllText(pj));
                foreach (var cl in pf.clips) list.Add(new KeyValuePair<string, float[]>(cl.name, cl.pose));
            }
            poses[key] = list;
            Check($"{key}: {list.Count} donor poses", list.Count >= 2);
            UnityEngine.Object.DestroyImmediate(go);
        }
#if DF_HDRP
        foreach (var poseName in new[] { "", "normal_idle", "neutral_run_forward", "singlehand_attack_01" }) Lineup(poseName, poses);
#endif
        Debug.Log($"[PirateCrew] TEST {(fails == 0 ? "ALL PASS" : fails + " FAILURE(S)")}");
    }

#if DF_HDRP
    static void Lineup(string poseName, Dictionary<string, List<KeyValuePair<string, float[]>>> poses)
    {
        EditorSettings.asyncShaderCompilation = false; ShaderUtil.allowAsyncCompilation = false;
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        var rig = new GameObject("rig");
        var sunGo = new GameObject("sun"); var sun = sunGo.AddComponent<Light>(); sun.type = LightType.Directional;
        sunGo.AddComponent<UnityEngine.Rendering.HighDefinition.HDAdditionalLightData>(); sun.shadows = LightShadows.Soft; RenderSettings.sun = sun;
        var env = rig.AddComponent<MirrorEnvironment>(); env.sun = sun;
        var camGo = new GameObject("cam") { tag = "MainCamera" }; var cam = camGo.AddComponent<Camera>();
        camGo.AddComponent<UnityEngine.Rendering.HighDefinition.HDAdditionalCameraData>();
        cam.transform.position = new Vector3(0, 1.2f, -6.2f); cam.transform.LookAt(new Vector3(0, 0.95f, 0)); cam.fieldOfView = 42; cam.farClipPlane = 2000;
        env.Init();
        var ground = GameObject.CreatePrimitive(PrimitiveType.Plane); ground.transform.localScale = Vector3.one * 4;
        var lib = MirrorPartLibrary.Instance;
        var gm = lib && lib.opaqueTemplate ? new Material(lib.opaqueTemplate) : new Material(Shader.Find(MirrorHd.LitShader));
        gm.SetColor("_BaseColor", new Color(0.35f, 0.33f, 0.3f)); ground.GetComponent<Renderer>().sharedMaterial = gm;
        int i = 0, n = Folder.Count;
        foreach (var key in Folder.Keys)
        {
            var go = MirrorActors.ModelResolver(key, ActorKind.Npc);
            go.transform.position = new Vector3((i - (n - 1) / 2f) * 1.25f, 0, 0); go.transform.rotation = Quaternion.Euler(0, 20, 0);   // Darkfall models face -Z (towards this camera)
            go.transform.localScale = Vector3.one * 0.0254f;   // what MirrorActors gives skinned actors (inches -> metres)
            if (poseName != "")
                foreach (var kv in poses[key]) if (kv.Key == poseName) Pose(go.GetComponent<MirrorSkeletonDriver>(), kv.Value);
            i++;
        }
        var h = new MirrorHeader(); double a = (15.0 - 6) / 12.0 * Math.PI;
        var tw = new Vector3(-(float)Math.Cos(a), -(float)(Math.Sin(a) * 0.85), (float)(0.35 * Math.Max(0, Math.Sin(a)) + 0.1)).normalized;
        h.sunDirX = tw.x; h.sunDirY = tw.y; h.sunDirZ = tw.z; h.timeOfDay = 15; h.fogStart = 150; h.fogEnd = 3000; h.cloud = -1;
        for (int k = 0; k < 4; k++) env.Apply(h, cam.transform);
        MirrorHd.InstantExposure(true);
        var rt = new RenderTexture(1600, 640, 24, RenderTextureFormat.ARGB32); cam.targetTexture = rt;
        for (int k = 0; k < 12; k++) { env.Apply(h, cam.transform); cam.Render(); }
        RenderTexture.active = rt; var tex = new Texture2D(1600, 640, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, 1600, 640), 0, 0); tex.Apply();
        var file = Path.Combine(WorkDir, $"unity_lineup_{(poseName == "" ? "bind" : poseName)}.png");
        File.WriteAllBytes(file, tex.EncodeToPNG());
        Debug.Log($"[PirateCrew] render {file}");
        cam.targetTexture = null; RenderTexture.active = null;
    }
#endif
}
