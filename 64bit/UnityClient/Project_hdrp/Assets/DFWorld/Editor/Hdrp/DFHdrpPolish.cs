// HDRP visual polish pass (2026-10-28, Project_hdrp only). Batch entry points (each safe to re-run):
//   -executeMethod DFHdrpPolish.Block1   wind on every Gaia PW foliage / bark material, HDRP asset feature flags
// Runtime side: Assets/DFMirror/Runtime/Hdrp/MirrorHd.cs (volume: ACES, grade, bloom, AO, contact shadows, SSR, fog, cloud
// shadows, wind globals, night exposure). Only compiled with DF_HDRP.
#if DF_HDRP
using System;
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.HighDefinition;

public static partial class DFHdrpPolish
{
    public static void Block1()
    {
        Wind();
        AssetFlags();
        AssetDatabase.SaveAssets();
        Debug.Log("[DFPolish] block 1 done");
    }

    /// <summary>
    /// Water (Crest 5.9.4, HDRP target - kept: it already carries the clip / level inputs at Darkfall's exact water heights, the
    /// floating-origin follow and the underwater effect). Tuned towards the brief: clearer shallows / darker deep water
    /// (lower absorption, darker scattering), thin noise-broken shoreline foam that fades with depth (lower strength / max
    /// depth, sharper feather on the packed foam texture), SSS on wave crests, caustics focused for shallow edges, HDRP SSR
    /// on the transparent surface (sky + tree / shore reflections; _ReceivesSSRTransparent already on).
    /// </summary>
    public static void Block2()
    {
        var m = AssetDatabase.LoadAssetAtPath<Material>("Assets/DFWorld/Shared/DF_CrestWater.mat");
        m.SetVector("_Crest_Absorption", new Vector4(0.62f, 0.34f, 0.42f, 1f));        // was 1.02 / 0.61 / 0.74 per m: clearer at the edges
        m.SetColor("_Crest_AbsorptionColor", new Color(0.52f, 0.70f, 0.64f, 0.2f));
        m.SetColor("_Crest_Scattering", new Color(0.035f, 0.12f, 0.13f, 1f));          // darker deep body colour (was 0.08 / 0.21 / 0.19)
        m.SetFloat("_Crest_SSSEnabled", 1f); m.SetFloat("_Crest_SSSIntensity", 1.6f);
        m.SetFloat("_Crest_FoamFeather", 0.35f); m.SetFloat("_Crest_FoamIntensityAlbedo", 0.65f); m.SetFloat("_Crest_FoamScale", 3.5f);
        m.SetFloat("_Crest_CausticsStrength", 2.6f); m.SetFloat("_Crest_CausticsFocalDepth", 1.2f); m.SetFloat("_Crest_CausticsDepthOfField", 4f); m.SetFloat("_Crest_CausticsTextureScale", 30f);
        m.SetFloat("_Crest_Smoothness", 0.92f); m.SetFloat("_Crest_SmoothnessFar", 0.82f);
        m.SetFloat("_ReceivesSSRTransparent", 0f);   // HDRP SSR on the wavy Crest surface streaks (tested 2026-10-28)
        EditorUtility.SetDirty(m);
        var foam = AssetDatabase.LoadAssetAtPath<ScriptableObject>("Assets/DFWorld/Shared/DF_CrestFoam.asset");
        if (foam)
        {
            var so = new SerializedObject(foam);
            void F(string n, float v) { var p = so.FindProperty(n); if (p != null) p.floatValue = v; else Debug.LogWarning("[DFPolish] foam: no " + n); }
            F("_ShorelineFoamStrength", 0.75f);      // was 1.3: a thin broken line, not a solid ring
            F("_ShorelineFoamMaximumDepth", 0.32f);  // was 0.55 m: fades out quickly with depth
            F("_WaveFoamCoverage", 0.55f);    // (0.5 turned whole sea patches white = more foam; 0.55 was the authored value)
            so.ApplyModifiedPropertiesWithoutUndo(); EditorUtility.SetDirty(foam);
        }
        AssetDatabase.SaveAssets();
        Debug.Log("[DFPolish] block 2 (water) done");
    }

    // ------------------------------------------------------------------ block 3: terrain
    const string MaskDir = "Assets/DFWorld/Shared/TerrainMasks";

    /// <summary>
    /// Every DFWorld terrain layer gets an HDRP mask map (R metallic 0, G cavity AO, B height = albedo relief, A smoothness)
    /// and, where it had none, a normal map from the same relief; terrain materials get height-based blending
    /// (DFTerrainSplatHD.hlsl forces it whenever mask maps exist; _HeightTransition 0.25). Shared assets only - the tiles'
    /// TerrainData reference the same TerrainLayer assets, so no tile rebuild is needed for this part.
    /// </summary>
    public static void Block3()
    {
        Directory.CreateDirectory(MaskDir);
        int masks = 0, normals = 0;
        var layers = AssetDatabase.FindAssets("t:TerrainLayer", new[] { "Assets/DFWorld" }).Select(g => AssetDatabase.LoadAssetAtPath<TerrainLayer>(AssetDatabase.GUIDToAssetPath(g))).Where(l => l && l.diffuseTexture).ToList();
        var made = new System.Collections.Generic.Dictionary<Texture2D, (Texture2D mask, Texture2D nrm)>();
        foreach (var tl in layers)
        {
            if (!made.TryGetValue(tl.diffuseTexture, out var pair))
            {
                pair = MakeMaskAndNormal(tl.diffuseTexture, tl.smoothness);
                made[tl.diffuseTexture] = pair;
            }
            if (tl.maskMapTexture != pair.mask) { tl.maskMapTexture = pair.mask; tl.maskMapRemapMin = Vector4.zero; tl.maskMapRemapMax = Vector4.one; masks++; }
            if (!tl.normalMapTexture && pair.nrm) { tl.normalMapTexture = pair.nrm; tl.normalScale = 0.8f; normals++; }
            EditorUtility.SetDirty(tl);
        }
        AssetDatabase.SaveAssets();
        // terrain materials: height blend on (the generator's CliffTerrainMaterial does the same for new tiles)
        int mats = 0;
        foreach (var g in AssetDatabase.FindAssets("TerrainCliff t:Material", new[] { "Assets/DFWorld" }))
        {
            var m = AssetDatabase.LoadAssetAtPath<Material>(AssetDatabase.GUIDToAssetPath(g));
            if (!m || !m.shader || m.shader.name != "DFWorld/HDRP/TerrainCliff") continue;
            m.SetFloat("_EnableHeightBlend", 1); m.SetFloat("_HeightTransition", 0.25f); m.EnableKeyword("_TERRAIN_BLEND_HEIGHT");
            EditorUtility.SetDirty(m); mats++;
        }
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFPolish] block 3: {layers.Count} terrain layers, {masks} mask maps set, {normals} normal maps added, {mats} terrain materials with height blend");
    }

    static (Texture2D mask, Texture2D nrm) MakeMaskAndNormal(Texture2D albedo, float baseSmooth)
    {
        const int N = 1024, B = 16;   // mask resolution; blur block (64 m^-1 ... ~1/16 of the texture)
        var rt = RenderTexture.GetTemporary(N, N, 0, RenderTextureFormat.ARGB32, RenderTextureReadWrite.Linear);
        Graphics.Blit(albedo, rt);
        var prev = RenderTexture.active; RenderTexture.active = rt;
        var rd = new Texture2D(N, N, TextureFormat.RGBA32, false, true); rd.ReadPixels(new Rect(0, 0, N, N), 0, 0); rd.Apply();
        RenderTexture.active = prev; RenderTexture.ReleaseTemporary(rt);
        var px = rd.GetPixels32(); UnityEngine.Object.DestroyImmediate(rd);
        var L = new float[N * N];
        for (int i = 0; i < L.Length; i++) L[i] = (0.3f * px[i].r + 0.59f * px[i].g + 0.11f * px[i].b) / 255f;
        int M = N / B; var big = new float[M * M];
        for (int z = 0; z < M; z++) for (int x = 0; x < M; x++) { float s = 0; for (int dz = 0; dz < B; dz++) for (int dx = 0; dx < B; dx++) s += L[(z * B + dz) * N + x * B + dx]; big[z * M + x] = s / (B * B); }
        float Big(int x, int z)   // bilinear, wrapping (tiling textures)
        {
            float fx = (x + 0.5f) / B - 0.5f, fz = (z + 0.5f) / B - 0.5f; int x0 = Mathf.FloorToInt(fx), z0 = Mathf.FloorToInt(fz); float tx = fx - x0, tz = fz - z0;
            float S(int a, int b) => big[(((b % M) + M) % M) * M + (((a % M) + M) % M)];
            return Mathf.Lerp(Mathf.Lerp(S(x0, z0), S(x0 + 1, z0), tx), Mathf.Lerp(S(x0, z0 + 1), S(x0 + 1, z0 + 1), tx), tz);
        }
        var H = new float[N * N]; var mask = new Color32[N * N];
        for (int z = 0; z < N; z++) for (int x = 0; x < N; x++)
        {
            int i = z * N + x; float lb = Big(x, z), d = L[i] - lb;
            float h = Mathf.Clamp01(0.5f + d * 3f) * 0.65f + L[i] * 0.35f;
            float ao = 1f - Mathf.Clamp01(-d * 2.2f) * 0.6f;
            float sm = Mathf.Clamp(baseSmooth * 0.7f + 0.1f * Mathf.Clamp01(0.5f + d * 3f), 0.02f, 0.32f);
            H[i] = h;
            mask[i] = new Color32(0, (byte)(ao * 255), (byte)(h * 255), (byte)(sm * 255));
        }
        string baseName = albedo.name.Replace(' ', '_');
        var maskPath = $"{MaskDir}/{baseName}_mask.png";
        var mt = new Texture2D(N, N, TextureFormat.RGBA32, false, true); mt.SetPixels32(mask); mt.Apply();
        File.WriteAllBytes(maskPath, mt.EncodeToPNG()); UnityEngine.Object.DestroyImmediate(mt);
        // normal from the relief (Sobel, wrapping), only used where the layer has none
        var nrm = new Color32[N * N];
        for (int z = 0; z < N; z++) for (int x = 0; x < N; x++)
        {
            float Hh(int a, int b) => H[(((b % N) + N) % N) * N + (((a % N) + N) % N)];
            float dx = (Hh(x + 1, z - 1) + 2 * Hh(x + 1, z) + Hh(x + 1, z + 1)) - (Hh(x - 1, z - 1) + 2 * Hh(x - 1, z) + Hh(x - 1, z + 1));
            float dz = (Hh(x - 1, z + 1) + 2 * Hh(x, z + 1) + Hh(x + 1, z + 1)) - (Hh(x - 1, z - 1) + 2 * Hh(x, z - 1) + Hh(x + 1, z - 1));
            var nv = new Vector3(-dx * 2.5f, -dz * 2.5f, 1).normalized;
            nrm[z * N + x] = new Color32((byte)((nv.x * 0.5f + 0.5f) * 255), (byte)((nv.y * 0.5f + 0.5f) * 255), (byte)((nv.z * 0.5f + 0.5f) * 255), 255);
        }
        var nrmPath = $"{MaskDir}/{baseName}_relief_n.png";
        var nt = new Texture2D(N, N, TextureFormat.RGBA32, false, true); nt.SetPixels32(nrm); nt.Apply();
        File.WriteAllBytes(nrmPath, nt.EncodeToPNG()); UnityEngine.Object.DestroyImmediate(nt);
        AssetDatabase.ImportAsset(maskPath); AssetDatabase.ImportAsset(nrmPath);
        var mi = (TextureImporter)AssetImporter.GetAtPath(maskPath); mi.sRGBTexture = false; mi.mipmapEnabled = true; mi.wrapMode = TextureWrapMode.Repeat; mi.textureCompression = TextureImporterCompression.CompressedHQ; mi.SaveAndReimport();
        var ni = (TextureImporter)AssetImporter.GetAtPath(nrmPath); ni.textureType = TextureImporterType.NormalMap; ni.wrapMode = TextureWrapMode.Repeat; ni.SaveAndReimport();
        return (AssetDatabase.LoadAssetAtPath<Texture2D>(maskPath), AssetDatabase.LoadAssetAtPath<Texture2D>(nrmPath));
    }

    // ------------------------------------------------------------------ block 4: vegetation (shared part)
    /// <summary>Terrain-detail grass -> DFWorld/HDRP/GrassWind (wind; same base map / tint / cutoff). Tile content (clumped
    /// ground cover, forest-floor dressing, per-tree tint shift, root-prop tints) comes from DFWorldGen on regeneration.</summary>
    public static void Block4()
    {
        var sh = Shader.Find("DFWorld/HDRP/GrassWind");
        if (!sh || !sh.isSupported) { Debug.LogError("[DFPolish] DFWorld/HDRP/GrassWind missing or unsupported"); return; }
        int n = 0;
        foreach (var g in AssetDatabase.FindAssets("DF_Grass_ t:Material", new[] { "Assets/DFWorld/Shared" }))
        {
            var p = AssetDatabase.GUIDToAssetPath(g); var m = AssetDatabase.LoadAssetAtPath<Material>(p);
            if (!m) continue;
            var tex = m.HasProperty("_BaseColorMap") ? m.GetTexture("_BaseColorMap") : null; if (!tex && m.HasProperty("_BaseMap")) tex = m.GetTexture("_BaseMap");
            var col = m.HasProperty("_BaseColor") ? m.GetColor("_BaseColor") : Color.white;
            float cut = m.HasProperty("_AlphaCutoff") ? m.GetFloat("_AlphaCutoff") : 0.45f;
            File.Copy(p, Path.Combine(DFPaths.WorldTools, "hdrp_backup_polish", Path.GetFileName(p)), true);
            m.shader = sh; m.SetTexture("_BaseColorMap", tex); m.SetColor("_BaseColor", col); m.SetFloat("_AlphaCutoff", cut); m.SetFloat("_WindAmount", 1f); m.SetFloat("_Smoothness", 0.12f);
            m.renderQueue = (int)RenderQueue.AlphaTest; m.enableInstancing = true;
            EditorUtility.SetDirty(m); n++;
        }
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFPolish] block 4: {n} grass materials on DFWorld/HDRP/GrassWind");
    }

    // ------------------------------------------------------------------ block 6: decals + ambient particles (shared part)
    public const string DecalDir = "Assets/DFWorld/Shared/Decals", FxDir = "Assets/DFWorld/Resources/DFPolishFx";
    const string GaiaGround = "Assets/_World Assets/Procedural Worlds/Gaia/Gaia Pro/Assets/Content Resources/Ground Textures/";

    /// <summary>
    /// HDRP decal materials (puddle, mud, moss, leaf litter: colour map with a ragged blob alpha + mask map) that DFWorldGen
    /// projects onto the tiles, and the ambient particle prefabs MirrorHd spawns around the camera (falling leaves in forests,
    /// insects and a light mist over water). Shared assets - made once here, before the tiles are rebuilt in copies.
    /// </summary>
    public static void Block6()
    {
        Directory.CreateDirectory(DecalDir); Directory.CreateDirectory(FxDir);
        var forest = AssetDatabase.LoadAssetAtPath<Texture2D>(GaiaGround + "PW_Forest_Floor_Dense_D.png");
        var forestDark = AssetDatabase.LoadAssetAtPath<Texture2D>(GaiaGround + "PW_Forest_Floor_Dense_Dark_D.png");
        var moss = AssetDatabase.LoadAssetAtPath<Texture2D>(GaiaGround + "PW_Moss_Tree_02_D.png");
        Decal("Puddle", null, new Color(0.055f, 0.06f, 0.065f), 0.8f, 0.93f, 1, false);   // (affect-normal variant rendered pink in the editor test)
        Decal("Mud", forestDark, new Color(0.42f, 0.36f, 0.3f), 0.9f, 0.4f, 2, false);
        Decal("Moss", moss, new Color(0.62f, 0.72f, 0.5f), 0.85f, 0.12f, 3, false);
        Decal("Leaves", forest, new Color(0.9f, 0.82f, 0.72f), 0.9f, 0.18f, 4, false);
        Fx();
        AssetDatabase.SaveAssets();
        Debug.Log("[DFPolish] block 6 shared assets done (4 decal materials, 3 ambient fx prefabs)");
    }

    static Color32[] Readback(Texture2D t, int n)
    {
        var rt = RenderTexture.GetTemporary(n, n, 0, RenderTextureFormat.ARGB32, RenderTextureReadWrite.sRGB);
        Graphics.Blit(t, rt); var prev = RenderTexture.active; RenderTexture.active = rt;
        var rd = new Texture2D(n, n, TextureFormat.RGBA32, false); rd.ReadPixels(new Rect(0, 0, n, n), 0, 0); rd.Apply();
        RenderTexture.active = prev; RenderTexture.ReleaseTemporary(rt);
        var px = rd.GetPixels32(); UnityEngine.Object.DestroyImmediate(rd); return px;
    }

    static float Blob(float u, float v, int seed)   // ragged round mask 0..1
    {
        float dx = u - 0.5f, dz = v - 0.5f, r = Mathf.Sqrt(dx * dx + dz * dz) * 2, a = Mathf.Atan2(dz, dx);
        float edge = 0.62f + 0.16f * Mathf.PerlinNoise(Mathf.Cos(a) * 1.7f + seed * 3.1f, Mathf.Sin(a) * 1.7f + seed) + 0.1f * Mathf.PerlinNoise(u * 9 + seed, v * 9);
        float m = Mathf.Clamp01((edge - r) / 0.2f);
        return m * m * (3 - 2 * m) * Mathf.Lerp(0.55f, 1f, Mathf.PerlinNoise(u * 5.3f + seed * 7, v * 5.3f));
    }

    static void Decal(string kind, Texture2D src, Color tint, float opacity, float smooth, int seed, bool flatNormal)
    {
        const int N = 512;
        var col = src ? Readback(src, N) : null;
        var cpx = new Color32[N * N]; var mpx = new Color32[N * N];
        for (int z = 0; z < N; z++) for (int x = 0; x < N; x++)
        {
            int i = z * N + x; float b = Blob((x + 0.5f) / N, (z + 0.5f) / N, seed) * opacity;
            Color c = col != null ? (Color)col[i] : Color.white; c *= tint;
            cpx[i] = new Color(c.r, c.g, c.b, b);
            mpx[i] = new Color(0, 1, b, smooth * (0.85f + 0.15f * b));
        }
        string cp = $"{DecalDir}/DF_Decal_{kind}_C.png", mp = $"{DecalDir}/DF_Decal_{kind}_M.png";
        var t = new Texture2D(N, N, TextureFormat.RGBA32, false); t.SetPixels32(cpx); t.Apply(); File.WriteAllBytes(cp, t.EncodeToPNG());
        t.SetPixels32(mpx); t.Apply(); File.WriteAllBytes(mp, t.EncodeToPNG()); UnityEngine.Object.DestroyImmediate(t);
        AssetDatabase.ImportAsset(cp); AssetDatabase.ImportAsset(mp);
        var ci = (TextureImporter)AssetImporter.GetAtPath(cp); ci.alphaIsTransparency = true; ci.wrapMode = TextureWrapMode.Clamp; ci.SaveAndReimport();
        var mi = (TextureImporter)AssetImporter.GetAtPath(mp); mi.sRGBTexture = false; mi.wrapMode = TextureWrapMode.Clamp; mi.SaveAndReimport();
        var path = $"{DecalDir}/DF_Decal_{kind}.mat";
        var m = AssetDatabase.LoadAssetAtPath<Material>(path);
        if (!m) { m = new Material(Shader.Find("HDRP/Decal")); AssetDatabase.CreateAsset(m, path); }
        m.SetTexture("_BaseColorMap", AssetDatabase.LoadAssetAtPath<Texture2D>(cp));
        m.SetTexture("_MaskMap", AssetDatabase.LoadAssetAtPath<Texture2D>(mp));
        m.SetColor("_BaseColor", Color.white);
        bool maskOn = Environment.GetCommandLineArgs().Contains("-dfDecalMask");   // mask-map (smoothness) decals rendered as pink boxes in the 1657 build: albedo-only by default
        if (!maskOn) m.SetTexture("_MaskMap", null);
        m.SetFloat("_AffectAlbedo", 1); m.SetFloat("_AffectSmoothness", maskOn ? 1 : 0); m.SetFloat("_AffectAO", 0); m.SetFloat("_AffectMetal", 0);
        m.SetFloat("_AffectNormal", flatNormal ? 1 : 0); m.SetFloat("_NormalBlendSrc", 1); m.SetFloat("_MaskBlendSrc", 1);
        m.SetFloat("_SmoothnessRemapMin", 0); m.SetFloat("_SmoothnessRemapMax", 1); m.SetFloat("_DecalBlend", 1);
        m.enableInstancing = true;
        HDMaterial.ValidateMaterial(m);
        EditorUtility.SetDirty(m);
    }

    static Material FxMat(string name, Color c, float smooth)
    {
        var path = $"{FxDir}/DF_Fx_{name}.mat";
        var m = AssetDatabase.LoadAssetAtPath<Material>(path);
        var sh = Shader.Find("DFWorld/HDRP/AmbientParticle");
        if (!m) { m = new Material(sh); AssetDatabase.CreateAsset(m, path); }
        m.shader = sh; m.SetTexture("_MainTex", AssetDatabase.LoadAssetAtPath<Texture2D>(SoftDot())); m.SetColor("_Tint", c);
        m.renderQueue = (int)RenderQueue.Transparent;
        EditorUtility.SetDirty(m); return m;
    }
    static string SoftDot()
    {
        var p = $"{FxDir}/DF_Fx_SoftDot.png";
        if (File.Exists(p)) return p;
        const int N = 64; var px = new Color32[N * N];
        for (int z = 0; z < N; z++) for (int x = 0; x < N; x++) { float dx = (x + 0.5f) / N - 0.5f, dz = (z + 0.5f) / N - 0.5f; float a = Mathf.Clamp01(1 - Mathf.Sqrt(dx * dx + dz * dz) * 2); a = a * a; px[z * N + x] = new Color(1, 1, 1, a); }
        var t = new Texture2D(N, N, TextureFormat.RGBA32, false); t.SetPixels32(px); t.Apply(); File.WriteAllBytes(p, t.EncodeToPNG()); UnityEngine.Object.DestroyImmediate(t);
        AssetDatabase.ImportAsset(p); var ti = (TextureImporter)AssetImporter.GetAtPath(p); ti.alphaIsTransparency = true; ti.wrapMode = TextureWrapMode.Clamp; ti.SaveAndReimport();
        return p;
    }

    static void Fx()
    {
        // falling leaves: Gaia's own particle prefab (HDRP materials from the Gaia library conversion)
        // (Gaia's "Falling Leaves" prefab uses the built-in Particles/Standard Unlit shader = pink under HDRP: own system instead)
        var lgo = new GameObject("FallingLeaves"); var lps = lgo.AddComponent<ParticleSystem>(); lps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var lm = lps.main; lm.loop = true; lm.startLifetime = new ParticleSystem.MinMaxCurve(7, 12); lm.startSpeed = 0.2f; lm.startSize = new ParticleSystem.MinMaxCurve(0.06f, 0.12f);
        lm.startRotation = new ParticleSystem.MinMaxCurve(0, Mathf.PI * 2); lm.gravityModifier = 0.03f; lm.maxParticles = 300; lm.simulationSpace = ParticleSystemSimulationSpace.World; lm.playOnAwake = true;
        lm.startColor = new ParticleSystem.MinMaxGradient(new Color(0.42f, 0.36f, 0.12f, 1), new Color(0.3f, 0.36f, 0.12f, 1));
        var le = lps.emission; le.rateOverTime = 18;
        var ls = lps.shape; ls.shapeType = ParticleSystemShapeType.Box; ls.scale = new Vector3(36, 4, 36);
        var ln = lps.noise; ln.enabled = true; ln.strength = 0.8f; ln.frequency = 0.4f;
        var lr = lps.rotationOverLifetime; lr.enabled = true; lr.z = new ParticleSystem.MinMaxCurve(-2f, 2f);
        lgo.GetComponent<ParticleSystemRenderer>().sharedMaterial = FxMat("Leaf", Color.white, 0.2f);
        if (File.Exists($"{FxDir}/FallingLeaves.prefab")) AssetDatabase.DeleteAsset($"{FxDir}/FallingLeaves.prefab");
        PrefabUtility.SaveAsPrefabAsset(lgo, $"{FxDir}/FallingLeaves.prefab"); UnityEngine.Object.DestroyImmediate(lgo);
        // insects: small dark specks drifting low over the water in loose swarms
        var go = new GameObject("Insects"); var ps = go.AddComponent<ParticleSystem>(); ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = ps.main; main.loop = true; main.startLifetime = new ParticleSystem.MinMaxCurve(4, 9); main.startSpeed = 0.4f; main.startSize = new ParticleSystem.MinMaxCurve(0.025f, 0.05f);
        main.startColor = new Color(0.08f, 0.08f, 0.07f, 1); main.maxParticles = 400; main.simulationSpace = ParticleSystemSimulationSpace.World; main.playOnAwake = true;
        var em = ps.emission; em.rateOverTime = 45;
        var sh = ps.shape; sh.shapeType = ParticleSystemShapeType.Box; sh.scale = new Vector3(40, 2.5f, 40);
        var no = ps.noise; no.enabled = true; no.strength = 1.4f; no.frequency = 0.9f; no.scrollSpeed = 0.6f;
        go.GetComponent<ParticleSystemRenderer>().sharedMaterial = FxMat("Insect", new Color(0.1f, 0.1f, 0.09f, 1), 0.4f);
        PrefabUtility.SaveAsPrefabAsset(go, $"{FxDir}/Insects.prefab"); UnityEngine.Object.DestroyImmediate(go);
        // mist: big, very faint, slow sheets just above the water
        go = new GameObject("WaterMist"); ps = go.AddComponent<ParticleSystem>(); ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        main = ps.main; main.loop = true; main.startLifetime = new ParticleSystem.MinMaxCurve(14, 22); main.startSpeed = 0.25f; main.startSize = new ParticleSystem.MinMaxCurve(9f, 16f);
        main.startRotation = new ParticleSystem.MinMaxCurve(0, Mathf.PI * 2); main.startColor = new Color(0.92f, 0.94f, 0.96f, 0.07f); main.maxParticles = 160;
        main.simulationSpace = ParticleSystemSimulationSpace.World; main.playOnAwake = true;
        em = ps.emission; em.rateOverTime = 7;
        sh = ps.shape; sh.shapeType = ParticleSystemShapeType.Box; sh.scale = new Vector3(90, 0.6f, 90);
        var col = ps.colorOverLifetime; col.enabled = true; var gr = new Gradient(); gr.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) }, new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 0.3f), new GradientAlphaKey(1, 0.7f), new GradientAlphaKey(0, 1) }); col.color = gr;
        go.GetComponent<ParticleSystemRenderer>().sharedMaterial = FxMat("Mist", new Color(0.92f, 0.94f, 0.96f, 1), 0.1f);
        PrefabUtility.SaveAsPrefabAsset(go, $"{FxDir}/WaterMist.prefab"); UnityEngine.Object.DestroyImmediate(go);
    }

    /// <summary>-dfTiles A,B: lists renderers / terrain prototypes / decals whose material is missing or whose shader is unsupported.</summary>
    public static void FindPink()
    {
        var a = Environment.GetCommandLineArgs(); int i = Array.IndexOf(a, "-dfTiles");
        foreach (var t in a[i + 1].Split(','))
        {
            var sc = UnityEditor.SceneManagement.EditorSceneManager.OpenScene($"Assets/DFWorld/Scenes/{t}.unity", UnityEditor.SceneManagement.OpenSceneMode.Single);
            var bad = new System.Collections.Generic.Dictionary<string, int>();
            void Bad(string k) { bad[k] = bad.TryGetValue(k, out var c) ? c + 1 : 1; }
            bool Ok(Material m) => m && m.shader && m.shader.isSupported && !m.shader.name.Contains("InternalError");
            foreach (var r in UnityEngine.Object.FindObjectsByType<Renderer>(FindObjectsInactive.Include, FindObjectsSortMode.None))
                foreach (var m in r.sharedMaterials) if (!Ok(m)) Bad($"renderer {r.name}: {(m ? m.name + " / " + (m.shader ? m.shader.name : "no shader") : "null material")}");
            foreach (var d in UnityEngine.Object.FindObjectsByType<DecalProjector>(FindObjectsInactive.Include, FindObjectsSortMode.None))
                if (!Ok(d.material)) Bad($"decal {d.name}: {(d.material ? d.material.name : "null")}");
            foreach (var te in UnityEngine.Object.FindObjectsByType<Terrain>(FindObjectsSortMode.None))
            {
                if (!Ok(te.materialTemplate)) Bad("terrain material " + (te.materialTemplate ? te.materialTemplate.name : "null"));
                foreach (var p in te.terrainData.treePrototypes) if (!p.prefab) Bad("tree proto null"); else foreach (var r in p.prefab.GetComponentsInChildren<Renderer>()) foreach (var m in r.sharedMaterials) if (!Ok(m)) Bad($"tree proto {p.prefab.name}: {(m ? m.name + " / " + m.shader.name : "null")}");
                foreach (var p in te.terrainData.detailPrototypes) if (p.prototype) foreach (var r in p.prototype.GetComponentsInChildren<Renderer>()) foreach (var m in r.sharedMaterials) if (!Ok(m)) Bad($"detail {p.prototype.name}: {(m ? m.name + " / " + m.shader.name : "null")}");
            }
            Debug.Log($"[DFPolish] PINK {t}: {bad.Count} kinds\n" + string.Join("\n", bad.Select(kv => $"  {kv.Value} x {kv.Key}")));
        }
    }

    public static void DumpWater()
    {
        var m = AssetDatabase.LoadAssetAtPath<Material>("Assets/DFWorld/Shared/DF_CrestWater.mat");
        var s = m.shader; var sb = new System.Text.StringBuilder($"[DFPolish] water material {m.name} shader {s.name} keywords [{string.Join(" ", m.shaderKeywords)}]\n");
        for (int i = 0; i < s.GetPropertyCount(); i++)
        {
            var n = s.GetPropertyName(i); var t = s.GetPropertyType(i);
            string v = t == UnityEngine.Rendering.ShaderPropertyType.Float || t == UnityEngine.Rendering.ShaderPropertyType.Range ? m.GetFloat(n).ToString("F3")
                : t == UnityEngine.Rendering.ShaderPropertyType.Color || t == UnityEngine.Rendering.ShaderPropertyType.Vector ? m.GetVector(n).ToString("F3")
                : t == UnityEngine.Rendering.ShaderPropertyType.Texture ? (m.GetTexture(n) ? m.GetTexture(n).name : "-") : "?";
            sb.Append($"  {n} = {v}\n");
        }
        Debug.Log(sb.ToString());
        var scene = UnityEditor.SceneManagement.EditorSceneManager.OpenScene("Assets/DFMirror/Scenes/DFMirror_World.unity", UnityEditor.SceneManagement.OpenSceneMode.Single);
        foreach (var w in UnityEngine.Object.FindObjectsByType<WaveHarmonic.Crest.WaterRenderer>(FindObjectsSortMode.None))
            Debug.Log("[DFPolish] water renderer " + w.name + ": " + EditorJsonUtility.ToJson(w, false).Substring(0, 6000));
    }

    /// <summary>Gaia PW graphs (_PW_WindToggle / _PW_SF_WIND_ON): on for every material that has it; MirrorHd sets the globals.</summary>
    public static void Wind()
    {
        int on = 0, seen = 0;
        foreach (var guid in AssetDatabase.FindAssets("t:Material", new[] { "Assets/DFWorld", "Assets/_World Assets" }))
        {
            var path = AssetDatabase.GUIDToAssetPath(guid);
            var m = AssetDatabase.LoadAssetAtPath<Material>(path);
            if (!m || !m.shader || !m.HasProperty("_PW_WindToggle")) continue;
            seen++;
            if (m.GetFloat("_PW_WindToggle") > 0.5f && m.IsKeywordEnabled("_PW_SF_WIND_ON")) continue;
            m.SetFloat("_PW_WindToggle", 1); m.EnableKeyword("_PW_SF_WIND_ON");
            EditorUtility.SetDirty(m); on++;
        }
        Debug.Log($"[DFPolish] wind: {on} of {seen} PW materials switched on");
    }

    /// <summary>HDRP asset: SSR on transparents (water), volumetric clouds / water off (not used), 4 cascades allowed.</summary>
    public static void AssetFlags()
    {
        var a = AssetDatabase.LoadAssetAtPath<HDRenderPipelineAsset>(DFHdrpConvert.HdAssetPath);
        if (!a) { Debug.LogError("[DFPolish] no HDRP asset"); return; }
        var so = new SerializedObject(a);
        void B(string p, bool v) { var sp = so.FindProperty(p); if (sp != null) sp.boolValue = v; else Debug.LogWarning("[DFPolish] no property " + p); }
        B("m_RenderPipelineSettings.supportSSR", true);
        B("m_RenderPipelineSettings.supportSSRTransparent", true);
        B("m_RenderPipelineSettings.supportSSAO", true);
        B("m_RenderPipelineSettings.supportDecals", true);
        B("m_RenderPipelineSettings.supportVolumetrics", true);
        B("m_RenderPipelineSettings.supportSSGI", true);   // ultra preset only (MirrorHd)
        so.ApplyModifiedPropertiesWithoutUndo();
        EditorUtility.SetDirty(a);
        Debug.Log("[DFPolish] HDRP asset flags set (SSR + transparent SSR, SSAO, decals, volumetrics)");
    }
}
#endif
