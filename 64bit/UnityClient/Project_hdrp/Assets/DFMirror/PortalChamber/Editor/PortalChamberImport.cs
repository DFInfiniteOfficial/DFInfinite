// Portal chamber import (2026-11-01): 64bit\Art\portal_chamber\work\chamber\portal_chamber.mirror.json (+ textures, from
// tools\build_chamber.py) -> Assets/DFMirror/PortalChamber/Resources/DFPortalChamber/portal_chamber.prefab, the market stand's
// structure (MirrorSkeletonDriver on the root, the donor NPC's reference skeleton, SkinnedMeshRenderer, inches below the root;
// every vertex on bone 0, so the chamber is rigid) with a DFMirror/HDLit material that also takes the Meshy normal map, metallic /
// smoothness map and an emission map (the blue runes and the floor rune disc glow softly, screen-referred like every DFMirror glow).
// Writes ONLY under Assets/DFMirror/PortalChamber. Batch: -executeMethod PortalChamberImport.ImportAndTest
//   ImportAll : textures, material, mesh, prefab
//   Test      : resolves through MirrorActors.ModelResolver (the registration hook), skeleton / mesh / size checks (against
//               build_report.json), and an HDRP render with a 1.75 m player capsule -> work\chamber\unity_chamber.png
using System;
using System.IO;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;

public static class PortalChamberImport
{
    const string Dir = "Assets/DFMirror/PortalChamber";
    const string TexDir = Dir + "/Textures", MatDir = Dir + "/Materials", MeshDir = Dir + "/Meshes", PrefabDir = Dir + "/Resources/" + PortalChamberModels.Root;
    const string Key = PortalChamberModels.Key;
    static string WorkDir => DFPaths.Combine(DFPaths.Root, "64bit", "Art", "portal_chamber", "work", "chamber");

    const float GlowStrength = 0.9f;
    [Serializable] class ReportJ { public float[] size_m; public float height_m; }

    [Serializable] class BoneJ { public string name; public int parent; public float[] pos, rot; }
    [Serializable] class SubJ { public int material; public string texture, authored, shader; public int[] indices; }
    [Serializable] class PartJ { public string name; public int vertexCount; public float[] positions, normals, uvs, weight0, weight1; public int[] bone0, bone1; public SubJ[] submeshes; }
    [Serializable] class CharJ { public string model; public BoneJ[] bones; public PartJ[] parts; }

    static void EnsureFolder(string path)
    {
        if (AssetDatabase.IsValidFolder(path)) return;
        EnsureFolder(Path.GetDirectoryName(path).Replace('\\', '/'));
        AssetDatabase.CreateFolder(Path.GetDirectoryName(path).Replace('\\', '/'), Path.GetFileName(path));
    }

    static Texture2D Tex(string suffix, bool normal, bool linear)
    {
        string file = $"{Key}_01{suffix}.png", src = Path.Combine(WorkDir, file), dst = $"{TexDir}/{file}";
        if (!File.Exists(src)) { Debug.LogWarning($"[PortalChamber] missing {src}"); return null; }
        File.Copy(src, dst, true);
        AssetDatabase.ImportAsset(dst, ImportAssetOptions.ForceUpdate);
        var ti = (TextureImporter)AssetImporter.GetAtPath(dst);
        ti.textureType = normal ? TextureImporterType.NormalMap : TextureImporterType.Default;
        ti.sRGBTexture = !linear && !normal; ti.mipmapEnabled = true; ti.maxTextureSize = 2048;
        ti.textureCompression = TextureImporterCompression.CompressedHQ; ti.alphaSource = linear ? TextureImporterAlphaSource.FromInput : TextureImporterAlphaSource.None;
        ti.SaveAndReimport();
        return AssetDatabase.LoadAssetAtPath<Texture2D>(dst);
    }

    static Material Mat()
    {
        var albedo = Tex("", false, false); var nrm = Tex("_normal", true, true); var metal = Tex("_metal", false, true);
        var glow = Tex("_emissive", false, false);
        string path = $"{MatDir}/{Key}.mat";
        var m = AssetDatabase.LoadAssetAtPath<Material>(path); bool create = !m;
        if (create) m = new Material(Shader.Find(MirrorPartLibrary.LitShader));
        MirrorPartLibrary.ApplyStyle(m, MirrorPartLibrary.Opaque, albedo, null, MirrorPartLibrary.ShaderOf("shaderanim.xml"));
        if (nrm && m.HasProperty("_BumpMap")) { m.SetTexture("_BumpMap", nrm); m.SetFloat("_BumpScale", 1f); m.EnableKeyword("_NORMALMAP"); }
        if (metal && m.HasProperty("_MetallicGlossMap"))
        {
            m.SetTexture("_MetallicGlossMap", metal); m.SetFloat("_Metallic", 1f); m.SetFloat("_GlossMapScale", 1f); m.SetFloat("_Smoothness", 1f);
            m.SetFloat("_SmoothnessTextureChannel", 0); m.DisableKeyword("_SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A"); m.EnableKeyword("_METALLICSPECGLOSSMAP");
        }
        if (glow && m.HasProperty("_EmissionMap"))   // the runes / floor disc: their own colour from the map, softly (screen-referred)
        {
            m.SetTexture("_EmissionMap", glow); m.SetColor("_EmissionColor", new Color(GlowStrength, GlowStrength, GlowStrength, 1f));
            m.EnableKeyword("_EMISSION"); m.globalIlluminationFlags = MaterialGlobalIlluminationFlags.RealtimeEmissive;
        }
        if (create) AssetDatabase.CreateAsset(m, path); else EditorUtility.SetDirty(m);
        return m;
    }

    public static void ImportAll()
    {
        foreach (var d in new[] { TexDir, MatDir, MeshDir, PrefabDir }) EnsureFolder(d);
        string json = Path.Combine(WorkDir, Key + ".mirror.json");
        if (!File.Exists(json)) { Debug.LogError($"[PortalChamber] missing {json} (run 64bit\\Art\\portal_chamber\\tools\\build_chamber.py)"); return; }
        Build(JsonUtility.FromJson<CharJ>(File.ReadAllText(json)), Mat());
        AssetDatabase.SaveAssets();
        Debug.Log($"[PortalChamber] IMPORT {Key} -> {PrefabDir}");
    }

    static void Build(CharJ c, Material mat)
    {
        int nb = c.bones.Length;
        var root = new GameObject(Key);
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
        drv.model = Key; drv.bones = bones; drv.parents = parents; drv.refPos = refPos; drv.refRot = refRot;
        foreach (var p in c.parts)
        {
            var go = new GameObject(Key + "_mesh"); go.transform.SetParent(root.transform, false);
            int nv = p.vertexCount;
            var mesh = new Mesh { name = Key };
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
            string meshPath = $"{MeshDir}/{Key}.asset";
            if (AssetDatabase.LoadAssetAtPath<Mesh>(meshPath)) AssetDatabase.DeleteAsset(meshPath);
            AssetDatabase.CreateAsset(mesh, meshPath);
            var smr = go.AddComponent<SkinnedMeshRenderer>();
            smr.sharedMesh = mesh; smr.bones = bones; smr.rootBone = bones[0]; smr.sharedMaterials = mats;
            smr.quality = SkinQuality.Bone1; smr.updateWhenOffscreen = false; smr.skinnedMotionVectors = false;
            smr.shadowCastingMode = ShadowCastingMode.On; smr.receiveShadows = true;
            var toRoot = bones[0].worldToLocalMatrix * go.transform.localToWorldMatrix;
            var bb = new Bounds(toRoot.MultiplyPoint3x4(v[0]), Vector3.zero);
            for (int i = 1; i < nv; i++) bb.Encapsulate(toRoot.MultiplyPoint3x4(v[i]));
            bb.Expand(Mathf.Max(bb.size.x, bb.size.y, bb.size.z) * 0.2f);
            smr.localBounds = bb;
        }
        PrefabUtility.SaveAsPrefabAsset(root, $"{PrefabDir}/{Key}.prefab");
        UnityEngine.Object.DestroyImmediate(root);
    }

    // ------------------------------------------------------------------ headless check
    public static void ImportAndTest() { ImportAll(); Test(); }

    public static void Test()
    {
        int fails = 0;
        void Check(string what, bool ok) { if (!ok) fails++; Debug.Log($"[PortalChamber] {(ok ? "PASS" : "FAIL")} {what}"); }
        PortalChamberModels.Register();
        Check("registration hook installed (MirrorActors.ModelResolver)", MirrorActors.ModelResolver != null);
        var go = MirrorActors.ModelResolver(Key, ActorKind.Npc);
        Check($"{Key}: resolves through the hook", go != null);
        Check("another name still goes on (market stand / pirate crew / character library), not to the chamber",
              MirrorActors.ModelResolver("npc_human_elder_m_01", ActorKind.Npc) is var other && (other == null || other.name != Key));
        if (go)
        {
            var d = go.GetComponent<MirrorSkeletonDriver>(); var smr = go.GetComponentInChildren<SkinnedMeshRenderer>();
            var json = JsonUtility.FromJson<CharJ>(File.ReadAllText(Path.Combine(WorkDir, Key + ".mirror.json")));
            Check($"{Key}: skeleton {d.bones.Length} bones = donor {json.bones.Length}", d && d.bones.Length == json.bones.Length);
            Check($"{Key}: mesh {smr.sharedMesh.vertexCount} vertices, {smr.sharedMesh.triangles.Length / 3} triangles, material {smr.sharedMaterial.shader.name}",
                  smr.sharedMesh.vertexCount == json.parts[0].vertexCount && smr.sharedMaterial && smr.sharedMaterial.shader.isSupported);
            var baked = new Mesh(); smr.BakeMesh(baked);
            var rep = JsonUtility.FromJson<ReportJ>(File.ReadAllText(Path.Combine(WorkDir, "build_report.json")));
            float ex = rep.size_m[0] * 39.37f, ey = rep.size_m[1] * 39.37f, ez = rep.size_m[2] * 39.37f;
            Check($"{Key}: bind pose bakes, {baked.bounds.size.x:F0} x {baked.bounds.size.y:F0} x {baked.bounds.size.z:F0} in (build_report {ex:F0} x {ey:F0} x {ez:F0})",
                  Mathf.Abs(baked.bounds.size.x - ex) < 0.03f * ex && Mathf.Abs(baked.bounds.size.y - ey) < 0.03f * ey && Mathf.Abs(baked.bounds.size.z - ez) < 0.03f * ez);
            UnityEngine.Object.DestroyImmediate(go);
#if DF_HDRP
            Render();   // a new scene: its own instance
#endif
        }
        Debug.Log($"[PortalChamber] TEST {(fails == 0 ? "ALL PASS" : fails + " FAILURE(S)")}");
    }

#if DF_HDRP
    static void Render()
    {
        EditorSettings.asyncShaderCompilation = false; ShaderUtil.allowAsyncCompilation = false;
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        var rig = new GameObject("rig");
        var sunGo = new GameObject("sun"); var sun = sunGo.AddComponent<Light>(); sun.type = LightType.Directional;
        sunGo.AddComponent<UnityEngine.Rendering.HighDefinition.HDAdditionalLightData>(); sun.shadows = LightShadows.Soft; RenderSettings.sun = sun;
        var env = rig.AddComponent<MirrorEnvironment>(); env.sun = sun;
        var camGo = new GameObject("cam") { tag = "MainCamera" }; var cam = camGo.AddComponent<Camera>();
        camGo.AddComponent<UnityEngine.Rendering.HighDefinition.HDAdditionalCameraData>();
        cam.transform.position = new Vector3(9.5f, 5.0f, -15.5f); cam.transform.LookAt(new Vector3(0, 2.4f, 0)); cam.fieldOfView = 40; cam.farClipPlane = 2000;
        env.Init();
        var ground = GameObject.CreatePrimitive(PrimitiveType.Plane); ground.transform.localScale = Vector3.one * 6;
        var lib = MirrorPartLibrary.Instance;
        var gm = lib && lib.opaqueTemplate ? new Material(lib.opaqueTemplate) : new Material(Shader.Find(MirrorHd.LitShader));
        gm.SetColor("_BaseColor", new Color(0.35f, 0.33f, 0.3f)); ground.GetComponent<Renderer>().sharedMaterial = gm;
        var man = GameObject.CreatePrimitive(PrimitiveType.Capsule);   // size reference: a 1.75 m player (hum_m.sfam) in the middle
        man.transform.position = new Vector3(0f, 0.875f, 0f); man.transform.localScale = new Vector3(0.5f, 0.875f, 0.5f);
        var mm = new Material(gm); mm.SetColor("_BaseColor", new Color(0.25f, 0.35f, 0.7f)); man.GetComponent<Renderer>().sharedMaterial = mm;
        var go = MirrorActors.ModelResolver(Key, ActorKind.Npc);
        go.transform.position = Vector3.zero; go.transform.rotation = Quaternion.identity;   // the open front (the steps) faces -Z, towards this camera
        go.transform.localScale = Vector3.one * 0.0254f;   // what MirrorActors gives skinned actors (inches -> metres)
        var h = new MirrorHeader(); double a = (15.0 - 6) / 12.0 * Math.PI;
        var tw = new Vector3(-(float)Math.Cos(a), -(float)(Math.Sin(a) * 0.85), (float)(0.35 * Math.Max(0, Math.Sin(a)) + 0.1)).normalized;
        h.sunDirX = tw.x; h.sunDirY = tw.y; h.sunDirZ = tw.z; h.timeOfDay = 15; h.fogStart = 150; h.fogEnd = 3000; h.cloud = -1;
        for (int k = 0; k < 4; k++) env.Apply(h, cam.transform);
        MirrorHd.InstantExposure(true);
        var rt = new RenderTexture(1280, 960, 24, RenderTextureFormat.ARGB32); cam.targetTexture = rt;
        for (int k = 0; k < 12; k++) { env.Apply(h, cam.transform); cam.Render(); }
        RenderTexture.active = rt; var tex = new Texture2D(1280, 960, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, 1280, 960), 0, 0); tex.Apply();
        var file = Path.Combine(WorkDir, "unity_chamber.png");
        File.WriteAllBytes(file, tex.EncodeToPNG());
        Debug.Log($"[PortalChamber] render {file}");
        cam.targetTexture = null; RenderTexture.active = null;
        UnityEngine.Object.DestroyImmediate(go);
    }
#endif
}
