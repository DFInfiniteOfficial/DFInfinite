// Editor render test of the DFMirror HDRP shaders (2026-10-28 HDRP port): a temporary scene with one object per DFMirror
// material kind under the DFMirror HDRP sky, rendered by an HDRP camera -> Screenshots\hdrp_player\editor_<day|night>.png.
// HDRP compiles the HDRP SubShaders here, so "Shader error in 'DFMirror/..." lines in the log are the real HDRP errors.
//   -executeMethod DFMirrorHdrpRenderTest.Run
#if DF_HDRP
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.HighDefinition;

public static class DFMirrorHdrpRenderTest
{
    static string Out => DFPaths.Combine(DFPaths.Screenshots, "hdrp_player");

    public static void Run()
    {
        Directory.CreateDirectory(Out);
        EditorSettings.asyncShaderCompilation = false; ShaderUtil.allowAsyncCompilation = false;
        foreach (bool night in new[] { false, true }) Shot(night, "");
        MirrorHd.DebugNoFog = true; Shot(true, "_nofog"); MirrorHd.DebugNoFog = false;
        MirrorHd.DebugIndirect = 0; Shot(true, "_noindirect"); MirrorHd.DebugIndirect = -1;
        Debug.Log("[DFMirrorHDRP] render test done");
    }

    static Material Mat(string resOrShader)
    {
        var r = Resources.Load<Material>(resOrShader);
        return r ? new Material(r) : new Material(Shader.Find(resOrShader));
    }

    static void Shot(bool night, string tag)
    {
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        var rig = new GameObject("rig");
        var sunGo = new GameObject("sun"); var sun = sunGo.AddComponent<Light>(); sun.type = LightType.Directional; sunGo.AddComponent<HDAdditionalLightData>();
        sun.shadows = LightShadows.Soft; RenderSettings.sun = sun;
        var env = rig.AddComponent<MirrorEnvironment>(); env.sun = sun;
        RenderSettings.skybox = AssetDatabase.LoadAssetAtPath<Material>("Assets/DFWorld/Shared/DF_GaiaSky.mat");
        var camGo = new GameObject("cam") { tag = "MainCamera" }; var cam = camGo.AddComponent<Camera>(); camGo.AddComponent<HDAdditionalCameraData>();
        cam.transform.position = new Vector3(0, 2.2f, -9); cam.transform.LookAt(new Vector3(0, 1.4f, 0)); cam.fieldOfView = 55; cam.farClipPlane = 4000;
        env.Init();
        // ground + objects
        var lib = MirrorPartLibrary.Instance;
        var ground = GameObject.CreatePrimitive(PrimitiveType.Plane); ground.transform.localScale = Vector3.one * 6;
        ground.GetComponent<Renderer>().sharedMaterial = lib && lib.opaqueTemplate ? new Material(lib.opaqueTemplate) : Mat(MirrorHd.LitShader);
        ground.GetComponent<Renderer>().sharedMaterial.SetColor("_BaseColor", new Color(0.35f, 0.33f, 0.3f));
        void Obj(PrimitiveType t, Vector3 p, Material m, string label)
        {
            var g = GameObject.CreatePrimitive(t); g.name = label; g.transform.position = p;
            var c = g.GetComponent<Collider>(); if (c) Object.DestroyImmediate(c);
            g.GetComponent<Renderer>().sharedMaterial = m;
            Debug.Log($"[DFMirrorHDRP] test object {label}: {(m ? m.shader.name + " q" + m.renderQueue + " supported " + m.shader.isSupported : "no material")}");
        }
        var opaque = lib && lib.opaqueTemplate ? new Material(lib.opaqueTemplate) : Mat(MirrorHd.LitShader); opaque.SetColor("_BaseColor", new Color(0.7f, 0.2f, 0.15f));
        var fade = MirrorPartLibrary.FadeVariant(opaque); var fadeI = new Material(fade); fadeI.SetColor("_BaseColor", new Color(0.2f, 0.4f, 0.8f, 0.5f));
        var metal = lib && lib.opaqueTemplate ? new Material(lib.opaqueTemplate) : Mat(MirrorHd.LitShader);
        MirrorPartLibrary.ApplyStyle(metal, MirrorPartLibrary.Metal, Texture2D.whiteTexture, null, default);
        var glow = new Material(opaque); MirrorPartLibrary.ApplyStyle(glow, MirrorPartLibrary.Glow, Texture2D.whiteTexture, Texture2D.whiteTexture, default);
        var fx0 = Mat("DFMirror/ActorFx"); MirrorPartLibrary.ApplyStyle(fx0, MirrorPartLibrary.Transparent, Texture2D.whiteTexture, null, default);
        var fx3 = Mat("DFMirror/ActorFx"); MirrorPartLibrary.ApplyStyle(fx3, MirrorPartLibrary.MetalRotate, Texture2D.whiteTexture, null, default);
        var sfx = Mat("DFMirrorSfxMesh"); sfx.SetTexture("_BaseMap", Texture2D.whiteTexture); sfx.SetColor("_BaseColor", new Color(1, 0.5f, 0.1f, 0.8f));
        var blood = Mat("DFMirrorBlood"); blood.SetVector("_Color", new Vector4(0.275f, 0, 0, 0.5f));
        var fur = Resources.Load<Material>(MirrorFurProfiles.Root + "/FurShell"); var furM = fur ? new Material(fur) : Mat("DFMirror/FurShell");
        furM.SetTexture("_BaseMap", Texture2D.whiteTexture); furM.SetFloat("_ShellH", 0.1f);
        Obj(PrimitiveType.Sphere, new Vector3(-4.5f, 1, 0), opaque, "HDLit opaque");
        Obj(PrimitiveType.Sphere, new Vector3(-3, 1, 0), fadeI, "HDLit fade");
        Obj(PrimitiveType.Sphere, new Vector3(-1.5f, 1, 0), metal, "HDLit metal");
        Obj(PrimitiveType.Sphere, new Vector3(0, 1, 0), glow, "HDLit glow");
        Obj(PrimitiveType.Sphere, new Vector3(1.5f, 1, 0), fx0, "ActorFx translucent");
        Obj(PrimitiveType.Sphere, new Vector3(3, 1, 0), fx3, "ActorFx metal rotate");
        Obj(PrimitiveType.Cube, new Vector3(4.5f, 1, 0), sfx, "MeshSfx");
        Obj(PrimitiveType.Cube, new Vector3(-2, 0, -2.5f), blood, "Blood");
        Obj(PrimitiveType.Sphere, new Vector3(2, 0.6f, -3), furM, "FurShell (one shell, no fur mesh)");
        var skyfx = Mat("DFMirrorSkyFx"); Obj(PrimitiveType.Quad, new Vector3(0, 3, 1), skyfx, "SkyFx");
        // drive the environment with a header-like call: hours 15 or 23.5
        float hours = night ? 23.5f : 15f;
        var h = new DFMirror.MirrorHeader();
        double a = (hours - 6) / 12.0 * System.Math.PI;
        var tw = new Vector3(-(float)System.Math.Cos(a), -(float)(System.Math.Sin(a) * 0.85), (float)(0.35 * System.Math.Max(0, System.Math.Sin(a)) + 0.1)).normalized;
        h.sunDirX = tw.x; h.sunDirY = tw.y; h.sunDirZ = tw.z; h.timeOfDay = hours; h.fogStart = 150; h.fogEnd = 3000; h.cloud = -1;
        for (int i = 0; i < 4; i++) env.Apply(h, cam.transform);
        MirrorHd.InstantExposure(true);
        var rt = new RenderTexture(1280, 720, 24, RenderTextureFormat.ARGB32);
        cam.targetTexture = rt;
        for (int i = 0; i < 12; i++) { env.Apply(h, cam.transform); cam.Render(); }
        RenderTexture.active = rt; var tex = new Texture2D(1280, 720, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, 1280, 720), 0, 0); tex.Apply();
        var file = Path.Combine(Out, $"editor_{(night ? "night" : "day")}{tag}.png"); File.WriteAllBytes(file, tex.EncodeToPNG());
        var px = tex.GetPixels32(); double sum = 0; foreach (var c in px) sum += (0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b) / 255.0;
        Debug.Log($"[DFMirrorHDRP] render test {(night ? "night" : "day")}: {file}, mean lum {sum / px.Length:F3}, sun {sun.intensity:F3} lux colour {sun.color}, light scale {MirrorHd.LightScale:F1}, exposure limits {MirrorHd.LastExposureLimits}, covered {MirrorHd.Covered:F2}");
        cam.targetTexture = null; RenderTexture.active = null;
    }
}
#endif
