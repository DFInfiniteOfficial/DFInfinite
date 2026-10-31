// HDRP conversion of the DFWorld project (pilot, Project_hdrp). Needs com.unity.render-pipelines.high-definition in
// Packages/manifest.json (URP stays installed: DFMirror code references it). Batch:
//   Unity.exe -batchmode -quit -projectPath ...\Project_hdrp -executeMethod DFHdrpConvert.Setup [-dfScenes S18,B29,...|all]
// Steps (each safe to re-run):
//   1. HDRP asset + global settings, assigned to Graphics + every quality level
//   2. HDRP built-in Standard material upgrader (Unity's own), then URP Lit / Simple Lit / Unlit -> HDRP Lit / Unlit
//      (Unity has no URP->HDRP converter) for Assets/DFWorld and Assets/_World Assets (Assets/DFMirror untouched)
//   3. Gaia: pipeline = HighDefinition + Gaia's shader mapping library (GaiaUtils.ProcessMaterialLibrary)
//   4. DFWorld terrain material -> DFWorld/HDRP/TerrainCliff; DFWorld mesh shaders carry an HDRP SubShader already
//   5. Volume profiles (day / night) and the lighting rig in the given scenes (one physical sun, physical sky,
//      exposure, volumetric fog), World.unity included
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;
using UnityEditor;
using UnityEditor.Rendering;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.HighDefinition;
using UnityEngine.SceneManagement;

public static class DFHdrpConvert
{
    public const string HdAssetPath = "Assets/Settings/HDRP/DF_HDRenderPipelineAsset.asset";
    public const string DayProfilePath = "Assets/DFWorld/Shared/HDRP/DF_HDRP_Day.asset";
    public const string NightProfilePath = "Assets/DFWorld/Shared/HDRP/DF_HDRP_Night.asset";
    public const float NightEV = -1.5f, ExposureComp = 0.5f, ExposureMinEV = 8.5f, ExposureMaxEV = 14.5f, SunLux = 100000f, SunKelvin = 5900f, MoonLux = 0.5f, MoonKelvin = 8000f;
    public static bool HD => GraphicsSettings.currentRenderPipeline is HDRenderPipelineAsset;

    public static void Setup()
    {
        var a = Environment.GetCommandLineArgs();
        int i = Array.IndexOf(a, "-dfScenes");
        string scenes = i >= 0 && i + 1 < a.Length ? a[i + 1] : "S18,B29,N23,Z23,A14,World";
        var t0 = DateTime.Now;
        PipelineAsset();
        ConvertMaterials();
        FixUps();
        Gaia();
        TerrainMaterial();
        Profiles();
        AssetDatabase.SaveAssets();
        var list = scenes == "all"
            ? Directory.GetFiles("Assets/DFWorld/Scenes", "*.unity").Select(p => p.Replace('\\', '/')).ToList()
            : scenes.Split(',').Select(s => $"Assets/DFWorld/Scenes/{s}.unity").ToList();
        foreach (var s in list) ConvertScene(s);
        AssetDatabase.SaveAssets();
        Debug.Log($"[HDRPConvert] setup done in {(DateTime.Now - t0).TotalMinutes:F1} min");
    }

    // -executeMethod DFHdrpConvert.ScenesOnly -dfScenes all  (lighting rig only, e.g. for every tile scene)
    public static void ScenesOnly()
    {
        var a = Environment.GetCommandLineArgs(); int i = Array.IndexOf(a, "-dfScenes");
        string scenes = i >= 0 && i + 1 < a.Length ? a[i + 1] : "all";
        Profiles();
        var list = scenes == "all" ? Directory.GetFiles("Assets/DFWorld/Scenes", "*.unity").Select(p => p.Replace('\\', '/')).ToList()
            : scenes.Split(',').Select(s => $"Assets/DFWorld/Scenes/{s}.unity").ToList();
        int n = 0; foreach (var s in list) { ConvertScene(s); if (++n % 50 == 0) Debug.Log($"[HDRPConvert] scenes {n}/{list.Count}"); }
    }

    // ---------------- 1. pipeline asset ----------------
    static void PipelineAsset()
    {
        Directory.CreateDirectory(Path.GetDirectoryName(HdAssetPath));
        var asset = AssetDatabase.LoadAssetAtPath<HDRenderPipelineAsset>(HdAssetPath);
        if (asset == null) { asset = ScriptableObject.CreateInstance<HDRenderPipelineAsset>(); AssetDatabase.CreateAsset(asset, HdAssetPath); }
        var so = new SerializedObject(asset);
        void B(string p, bool v) { var sp = so.FindProperty("m_RenderPipelineSettings." + p); if (sp != null) sp.boolValue = v; else Debug.LogWarning("[HDRPConvert] no setting " + p); }
        void I(string p, int v) { var sp = so.FindProperty("m_RenderPipelineSettings." + p); if (sp != null) sp.intValue = v; else Debug.LogWarning("[HDRPConvert] no setting " + p); }
        B("supportTerrainHole", true);         // TerrainPatch overhang holes
        B("supportVolumetrics", true);         // volumetric fog / light shafts
        B("supportSSAO", true);
        B("supportSSR", true);
        B("supportDecals", true);
        B("supportMotionVectors", true);
        I("hdShadowInitParams.maxDirectionalShadowMapResolution", 4096);
        I("hdShadowInitParams.directionalShadowMapDepthBits", 32);
        so.ApplyModifiedPropertiesWithoutUndo();
        EditorUtility.SetDirty(asset);
        GraphicsSettings.defaultRenderPipeline = asset;
        int q = QualitySettings.GetQualityLevel();
        for (int l = 0; l < QualitySettings.names.Length; l++) { QualitySettings.SetQualityLevel(l, false); QualitySettings.renderPipeline = asset; }
        QualitySettings.SetQualityLevel(q, false);
        // HDRP global settings (normally created by the HDRP wizard): HDRenderPipelineGlobalSettings.Ensure is internal
        var gs = typeof(HDRenderPipelineAsset).Assembly.GetType("UnityEngine.Rendering.HighDefinition.HDRenderPipelineGlobalSettings");
        var ensure = gs?.GetMethod("Ensure", BindingFlags.Static | BindingFlags.NonPublic | BindingFlags.Public);
        var g = ensure?.Invoke(null, new object[] { true }) as UnityEngine.Object;
        Debug.Log($"[HDRPConvert] HDRP asset {HdAssetPath}; global settings {(g ? AssetDatabase.GetAssetPath(g) : "NOT CREATED")}; lights use colour temperature {GraphicsSettings.lightsUseColorTemperature}");
        GraphicsSettings.lightsUseLinearIntensity = true; GraphicsSettings.lightsUseColorTemperature = true;
    }

    // ---------------- 2. materials ----------------
    static readonly string[] MatRoots = { "Assets/DFWorld", "Assets/_World Assets" };

    static void ConvertMaterials()
    {
        // Unity's own built-in (Standard / legacy) -> HDRP upgrader, restricted to our folders
        var ups = typeof(HDRenderPipelineAsset).Assembly; // runtime asm; the upgrader lives in the editor asm
        var upType = AppDomain.CurrentDomain.GetAssemblies().Select(x => x.GetType("UnityEditor.Rendering.HighDefinition.UpgradeStandardShaderMaterials")).FirstOrDefault(x => x != null);
        var upgraders = upType?.GetMethod("GetHDUpgraders", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic)?.Invoke(null, null) as List<MaterialUpgrader>;
        var guids = AssetDatabase.FindAssets("t:Material", MatRoots);
        int builtin = 0, urp = 0, other = 0; var otherShaders = new Dictionary<string, int>();
        AssetDatabase.StartAssetEditing();
        try
        {
            foreach (var g in guids)
            {
                var path = AssetDatabase.GUIDToAssetPath(g);
                if (!path.EndsWith(".mat")) continue;
                var m = AssetDatabase.LoadAssetAtPath<Material>(path); if (m == null || m.shader == null) continue;
                var sn = m.shader.name;
                if (ConvertMaterial(m)) { urp++; EditorUtility.SetDirty(m); continue; }
                if (upgraders != null && upgraders.Any(u => OldShader(u) == sn))
                {
                    MaterialUpgrader.Upgrade(m, upgraders, MaterialUpgrader.UpgradeFlags.LogMessageWhenNoUpgraderFound);
                    builtin++; EditorUtility.SetDirty(m); continue;
                }
                other++; otherShaders[sn] = otherShaders.TryGetValue(sn, out var c) ? c + 1 : 1;
            }
        }
        finally { AssetDatabase.StopAssetEditing(); }
        AssetDatabase.SaveAssets();
        Debug.Log($"[HDRPConvert] materials: URP->HDRP {urp}, built-in->HDRP {builtin} (upgraders {(upgraders == null ? "NOT FOUND" : upgraders.Count.ToString())}), untouched {other}: " +
            string.Join("; ", otherShaders.OrderByDescending(k => k.Value).Take(40).Select(k => $"{k.Key} x{k.Value}")));
    }

    static readonly FieldInfo oldShaderField = typeof(MaterialUpgrader).GetField("m_OldShader", BindingFlags.Instance | BindingFlags.NonPublic);
    static string OldShader(MaterialUpgrader u) => oldShaderField?.GetValue(u) as string;

    // URP Lit / Simple Lit / Complex Lit / Baked Lit -> HDRP/Lit, URP Unlit -> HDRP/Unlit. Returns false if not a URP material.
    public static bool ConvertMaterial(Material m)
    {
        var sn = m.shader.name;
        bool lit = sn == "Universal Render Pipeline/Lit" || sn == "Universal Render Pipeline/Simple Lit" || sn == "Universal Render Pipeline/Complex Lit" || sn == "Universal Render Pipeline/Baked Lit";
        bool unlit = sn == "Universal Render Pipeline/Unlit";
        if (!lit && !unlit) return false;
        Texture Tex(string p) => m.HasProperty(p) ? m.GetTexture(p) : null;
        float Flt(string p, float d) => m.HasProperty(p) ? m.GetFloat(p) : d;
        Color Col(string p, Color d) => m.HasProperty(p) ? m.GetColor(p) : d;
        var baseMap = Tex("_BaseMap") ?? Tex("_MainTex"); var st = m.HasProperty("_BaseMap") ? new Vector4(m.GetTextureScale("_BaseMap").x, m.GetTextureScale("_BaseMap").y, m.GetTextureOffset("_BaseMap").x, m.GetTextureOffset("_BaseMap").y) : new Vector4(1, 1, 0, 0);
        var baseCol = Col("_BaseColor", Color.white); var bump = Tex("_BumpMap"); float bumpScale = Flt("_BumpScale", 1);
        bool clip = Flt("_AlphaClip", 0) > 0.5f || m.IsKeywordEnabled("_ALPHATEST_ON"); float cutoff = Flt("_Cutoff", 0.5f);
        bool transparent = Flt("_Surface", 0) > 0.5f; bool twoSided = Flt("_Cull", 2) < 0.5f;
        float smooth = Flt("_Smoothness", 0.5f), metal = Flt("_Metallic", 0);
        bool smoothFromAlbedoA = Flt("_SmoothnessTextureChannel", 0) > 0.5f;
        // URP Simple Lit without its specular keywords has no specular at all: keep it matte in HDRP (grass cards went sky-blue)
        if (sn == "Universal Render Pipeline/Simple Lit" && !m.IsKeywordEnabled("_SPECULAR_COLOR") && !m.IsKeywordEnabled("_SPECGLOSSMAP")) smooth = 0.1f;
        var emisMap = Tex("_EmissionMap"); var emisCol = Col("_EmissionColor", Color.black); bool emis = m.IsKeywordEnabled("_EMISSION");
        int queue = m.renderQueue; bool instancing = m.enableInstancing;

        m.shader = Shader.Find(unlit ? "HDRP/Unlit" : "HDRP/Lit");
        if (unlit)
        {
            m.SetTexture("_UnlitColorMap", baseMap); m.SetColor("_UnlitColor", baseCol);
            m.SetTextureScale("_UnlitColorMap", new Vector2(st.x, st.y)); m.SetTextureOffset("_UnlitColorMap", new Vector2(st.z, st.w));
        }
        else
        {
            m.SetTexture("_BaseColorMap", baseMap); m.SetColor("_BaseColor", baseCol);
            m.SetTextureScale("_BaseColorMap", new Vector2(st.x, st.y)); m.SetTextureOffset("_BaseColorMap", new Vector2(st.z, st.w));
            if (bump != null) { m.SetTexture("_NormalMap", bump); m.SetFloat("_NormalScale", bumpScale); }
            m.SetFloat("_Metallic", metal);
            // HDRP Lit has no "smoothness from albedo alpha": the shine mask is dropped, a middle smoothness instead
            m.SetFloat("_Smoothness", smoothFromAlbedoA ? Mathf.Min(smooth, 0.35f) : smooth);
            if (emis && (emisMap != null || emisCol.maxColorComponent > 0))
            {
                // URP emission (LDR-ish colour) -> HDRP nits; exposure weight 0.6 keeps the glow visible by day and at night
                if (emisMap != null) m.SetTexture("_EmissiveColorMap", emisMap);
                m.SetColor("_EmissiveColorLDR", emisCol); m.SetFloat("_EmissiveIntensity", 2000f); m.SetFloat("_EmissiveIntensityUnit", 0); m.SetFloat("_UseEmissiveIntensity", 1);
                m.SetColor("_EmissiveColor", emisCol.linear * 2000f); m.SetFloat("_EmissiveExposureWeight", 0.6f);
            }
        }
        if (clip) { m.SetFloat("_AlphaCutoffEnable", 1); m.SetFloat("_AlphaCutoff", cutoff); }
        else m.SetFloat("_AlphaCutoffEnable", 0);   // URP materials can carry a stale _AlphaCutoffEnable 1 (Gaia sequoia bark copies: trunks vanished)
        if (twoSided) { m.SetFloat("_DoubleSidedEnable", 1); m.SetFloat("_DoubleSidedNormalMode", 2); } // None: keep the generator's bent foliage normals
        HDMaterial.SetSurfaceType(m, transparent);
        if (transparent) { m.SetFloat("_BlendMode", 0); }
        m.enableInstancing = instancing;
        HDMaterial.ValidateMaterial(m);
        return true;
    }

    // Corrections to already converted materials (safe to re-run): matte grass detail cards.
    public static void FixUps()
    {
        int n = 0;
        foreach (var g in AssetDatabase.FindAssets("DF_Grass_ t:Material", new[] { "Assets/DFWorld/Shared" }))
        {
            var m = AssetDatabase.LoadAssetAtPath<Material>(AssetDatabase.GUIDToAssetPath(g));
            if (m == null || m.shader.name != "HDRP/Lit") continue;
            m.SetFloat("_Smoothness", 0.1f); EditorUtility.SetDirty(m); n++;
        }
        AssetDatabase.SaveAssets();
        Debug.Log($"[HDRPConvert] fix-ups: {n} grass materials matte");
    }
    public static void Refresh() { FixUps(); Profiles(); }

    // ---------------- 3. Gaia ----------------
    static void Gaia()
    {
        try
        {
            var settings = Gaia_GetSettings();
            if (settings == null) { Debug.LogWarning("[HDRPConvert] Gaia settings not found"); return; }
            var t = settings.GetType();
            var renderer = t.GetField("m_currentRenderer");
            var enumType = renderer.FieldType;
            renderer.SetValue(settings, Enum.Parse(enumType, "HighDefinition"));
            var prof = t.GetField("m_pipelineProfile").GetValue(settings) as ScriptableObject;
            var utils = AppDomain.CurrentDomain.GetAssemblies().Select(x => x.GetType("Gaia.GaiaUtils")).First(x => x != null);
            var changed = (bool)utils.GetMethod("ProcessMaterialLibrary").Invoke(null, new object[] { null });
            if (prof != null) { prof.GetType().GetField("m_activePipelineInstalled").SetValue(prof, Enum.Parse(enumType, "HighDefinition")); EditorUtility.SetDirty(prof); }
            EditorUtility.SetDirty(settings as UnityEngine.Object);
            Debug.Log($"[HDRPConvert] Gaia: renderer HighDefinition, ProcessMaterialLibrary changed={changed}");
        }
        catch (Exception e) { Debug.LogError("[HDRPConvert] Gaia switch failed: " + e); }
    }
    static object Gaia_GetSettings()
    {
        var utils = AppDomain.CurrentDomain.GetAssemblies().Select(x => x.GetType("Gaia.GaiaUtils")).FirstOrDefault(x => x != null);
        return utils?.GetMethod("GetGaiaSettings", BindingFlags.Static | BindingFlags.Public)?.Invoke(null, null);
    }

    // ---------------- 4. terrain ----------------
    public const string CliffShaderHD = "DFWorld/HDRP/TerrainCliff";
    // The shared DF_TerrainCliff.mat and every tile's <T>/Terrain/<T>_TerrainCliff.mat (copies with the tile's cliff colour
    // map + hole-edge mask, 2026-10-28 world) -> the HDRP twin. Patch materials (<T>_patch_ground.mat, DFWorld/CliffPatch)
    // and cavern grounds keep their shader: those files carry an HDRP SubShader.
    static void TerrainMaterial()
    {
        var sh = Shader.Find(CliffShaderHD);
        if (sh == null) { Debug.LogError("[HDRPConvert] terrain shader missing " + CliffShaderHD); return; }
        var paths = new List<string> { "Assets/DFWorld/Shared/DF_TerrainCliff.mat" };
        paths.AddRange(AssetDatabase.FindAssets("_TerrainCliff t:Material", new[] { "Assets/DFWorld" }).Select(AssetDatabase.GUIDToAssetPath).Where(p => p.EndsWith("_TerrainCliff.mat")));
        int n = 0, missingMap = 0;
        foreach (var p in paths.Distinct())
        {
            var m = AssetDatabase.LoadAssetAtPath<Material>(p); if (m == null) continue;
            if (m.shader != sh)
            {
                // same _CliffXxx property names as the URP shader; textures re-set after the switch so nothing is dropped
                var keep = new[] { "_CliffMap", "_CliffMap2", "_CliffNormal", "_CliffColorMap", "_CliffMaskMap" }.ToDictionary(k => k, k => m.HasProperty(k) ? m.GetTexture(k) : null);
                m.shader = sh;
                foreach (var kv in keep) if (kv.Value != null) m.SetTexture(kv.Key, kv.Value);
            }
            m.SetFloat("_EnableInstancedPerPixelNormal", 1);
            if (p.Contains("/Terrain/") && m.GetTexture("_CliffColorMap") == null) missingMap++;
            EditorUtility.SetDirty(m); n++;
        }
        Debug.Log($"[HDRPConvert] terrain materials -> {sh.name}: {n} (supported={sh.isSupported}, per-tile without colour map {missingMap})");
    }

    // ---------------- 4b. bark (2026-10-28 sequoia fix) ----------------
    // Gaia's sequoia barks had alpha clipping over a bark texture whose alpha is no cut-out mask (trunks vanished, floating
    // leaf columns). URP fix: _AlphaClip 0 / _ALPHATEST_ON off. HDRP shader graph: _AlphaCutoffEnable 0 + keywords re-validated.
    public static bool IsCutout(Material m) => HD && m != null && m.HasProperty("_AlphaCutoffEnable") && m.GetFloat("_AlphaCutoffEnable") > 0.5f;
    // the URP source was not cut out (its _AlphaClip 0 stays saved in the converted material), so URP draws it solid too
    static bool UrpSolid(Material m) => m.HasFloat("_AlphaClip") ? m.GetFloat("_AlphaClip") < 0.5f : SavedFloat(m, "_AlphaClip") == 0;
    static float SavedFloat(Material m, string n) { var sp = new SerializedObject(m).FindProperty("m_SavedProperties.m_Floats"); for (int i = 0; sp != null && i < sp.arraySize; i++) { var e = sp.GetArrayElementAtIndex(i); if (e.FindPropertyRelative("first").stringValue == n) return e.FindPropertyRelative("second").floatValue; } return -1; }
    public static void Solid(Material m)
    {
        if (m.HasProperty("_AlphaCutoffEnable")) m.SetFloat("_AlphaCutoffEnable", 0);
        if (m.HasProperty("_AlphaClip")) m.SetFloat("_AlphaClip", 0);
        m.DisableKeyword("_ALPHATEST_ON");
        if (m.renderQueue == (int)RenderQueue.AlphaTest) m.renderQueue = -1;
        try { HDMaterial.ValidateMaterial(m); } catch (Exception e) { Debug.LogWarning($"[HDRPConvert] validate {m.name}: {e.Message}"); }
        m.DisableKeyword("_ALPHATEST_ON");
        EditorUtility.SetDirty(m);
    }
    const string SequoiaDir = "Assets/_World Assets/Procedural Worlds/Gaia/Gaia Pro/Assets/Content Resources/Trees/PW_Tree_Sequoia";
    public static void Barks()
    {
        var list = new List<string> { $"{SequoiaDir}/PW_Tree_Sequoia_01_Bark.mat", $"{SequoiaDir}/PW_Tree_Sequoia_02_Bark.mat" };
        list.AddRange(AssetDatabase.FindAssets("_solid t:Material", new[] { "Assets/DFWorld/Shared/Veg" }).Select(AssetDatabase.GUIDToAssetPath).Where(p => p.EndsWith("_solid.mat")));
        // bark copies in Shared/Veg (bark guard: bark is never cut out) that came over cut out (stale flag, see ConvertMaterial)
        list.AddRange(AssetDatabase.FindAssets("t:Material", new[] { "Assets/DFWorld/Shared/Veg" }).Select(AssetDatabase.GUIDToAssetPath)
            .Where(p => DFWorldGen.IsBark(Path.GetFileNameWithoutExtension(p)) && IsCutout(AssetDatabase.LoadAssetAtPath<Material>(p)) && UrpSolid(AssetDatabase.LoadAssetAtPath<Material>(p))));
        foreach (var p in list)
        {
            var m = AssetDatabase.LoadAssetAtPath<Material>(p);
            if (m == null) { Debug.LogWarning("[HDRPConvert] no bark material " + p); continue; }
            Solid(m);
            Debug.Log($"[HDRPConvert] bark solid {p}: shader {m.shader.name} cutoff {(m.HasProperty("_AlphaCutoffEnable") ? m.GetFloat("_AlphaCutoffEnable") : -1)} alphatest {m.IsKeywordEnabled("_ALPHATEST_ON")} queue {m.renderQueue}");
        }
    }

    // -executeMethod DFHdrpConvert.Materials0518: material side of the 2026-10-28 world port (tile assets synced from the
    // URP project): URP Lit -> HDRP Lit, grass fix-ups, Gaia shader mapping (Shared/Veg copies of Gaia materials), terrain
    // materials incl. per-tile cliff copies, barks solid, volume profiles. Scenes separately: ScenesOnly -dfScenes all.
    public static void Materials0518()
    {
        var t0 = DateTime.Now;
        ConvertMaterials();
        FixUps();
        Gaia();
        TerrainMaterial();
        Barks();
        Profiles();
        AssetDatabase.SaveAssets();
        Report();
        Debug.Log($"[HDRPConvert] materials 0518 done in {(DateTime.Now - t0).TotalMinutes:F1} min");
    }

    // Materials under our roots whose shader is URP-only / broken in HDRP (would render pink), by shader.
    public static void Report()
    {
        var bad = new Dictionary<string, List<string>>(); int all = 0;
        foreach (var g in AssetDatabase.FindAssets("t:Material", MatRoots))
        {
            var p = AssetDatabase.GUIDToAssetPath(g); if (!p.EndsWith(".mat")) continue;
            var m = AssetDatabase.LoadAssetAtPath<Material>(p); if (m == null) continue; all++;
            var s = m.shader;
            bool ok = s != null && s.isSupported && !ShaderUtil.ShaderHasError(s) && s.name != "Hidden/InternalErrorShader";
            if (ok) continue;
            var k = s == null ? "(none)" : s.name;
            if (!bad.TryGetValue(k, out var l)) bad[k] = l = new List<string>();
            l.Add(p);
        }
        Debug.Log($"[HDRPReport] materials {all}, unsupported {bad.Values.Sum(l => l.Count)}");
        foreach (var kv in bad.OrderByDescending(k => k.Value.Count)) Debug.Log($"[HDRPReport] '{kv.Key}' x{kv.Value.Count} e.g. {string.Join(" | ", kv.Value.Take(3))}");
    }

    // ---------------- 5. lighting ----------------
    // Components of a profile asset must be sub-assets, or they are lost when the profile is reloaded.
    static T Comp<T>(VolumeProfile p) where T : VolumeComponent
    {
        if (!p.TryGet<T>(out var c)) c = p.Add<T>(true);
        if (AssetDatabase.Contains(p) && !AssetDatabase.Contains(c)) { c.hideFlags = HideFlags.HideInInspector | HideFlags.HideInHierarchy; AssetDatabase.AddObjectToAsset(c, p); }
        c.active = true; EditorUtility.SetDirty(c); return c;
    }

    public static void Profiles()
    {
        Directory.CreateDirectory(Path.GetDirectoryName(DayProfilePath));
        VolumeProfile Load(string path)
        {
            var p = AssetDatabase.LoadAssetAtPath<VolumeProfile>(path);
            if (p == null) { p = ScriptableObject.CreateInstance<VolumeProfile>(); AssetDatabase.CreateAsset(p, path); }
            p.components.RemoveAll(x => x == null);   // components lost by an earlier unsaved run
            return p;
        }
        var day = Load(DayProfilePath);
        var ve = Comp<VisualEnvironment>(day); ve.skyType.Override((int)SkyType.PhysicallyBased); ve.skyAmbientMode.Override(SkyAmbientMode.Dynamic);
        Comp<PhysicallyBasedSky>(day);                                    // Earth defaults: physical sun + sky colours
        var ex = Comp<Exposure>(day);                                     // physical: auto exposure, sunny-16 cap, caves may open up
        ex.mode.Override(ExposureMode.AutomaticHistogram); ex.limitMin.Override(ExposureMinEV); ex.limitMax.Override(ExposureMaxEV);
        ex.compensation.Override(ExposureComp); ex.adaptationMode.Override(AdaptationMode.Progressive);
        var fog = Comp<Fog>(day);                                         // moderate haze + volumetric light shafts
        fog.enabled.Override(true); fog.meanFreePath.Override(2500f); fog.baseHeight.Override(215f); fog.maximumHeight.Override(650f);
        fog.enableVolumetricFog.Override(true); fog.albedo.Override(Color.white); fog.anisotropy.Override(0.65f); fog.depthExtent.Override(200f);
        var tm = Comp<Tonemapping>(day); tm.mode.Override(TonemappingMode.Neutral);   // neutral grade: no hue shift, no crushed blue sky (ACES toe)
        var bl = Comp<Bloom>(day); bl.intensity.Override(0.08f);
        var ao = Comp<ScreenSpaceAmbientOcclusion>(day); ao.intensity.Override(0.6f);
        var sh = Comp<HDShadowSettings>(day); sh.maxShadowDistance.Override(800f); sh.cascadeShadowSplitCount.Override(4);
        // Gaia foliage uses HDRP transmission / SSS diffusion profiles: HDRP draws them pink unless they are listed
        var dps = AssetDatabase.FindAssets("t:DiffusionProfileSettings").Select(g => AssetDatabase.LoadAssetAtPath<DiffusionProfileSettings>(AssetDatabase.GUIDToAssetPath(g)))
            .Where(d => d != null).Take(15).ToArray();
        var dpl = Comp<DiffusionProfileList>(day); dpl.diffusionProfiles.Override(dps);
        Debug.Log("[HDRPConvert] diffusion profiles: " + string.Join(", ", dps.Select(d => d.name)));
        EditorUtility.SetDirty(day);

        // Night overrides only exposure (fixed, dark) - sky, fog, grade come from the day profile
        var night = Load(NightProfilePath);
        var nex = Comp<Exposure>(night); nex.mode.Override(ExposureMode.Fixed); nex.fixedExposure.Override(NightEV);
        EditorUtility.SetDirty(night);
        AssetDatabase.SaveAssets();
    }

    // Lighting rig on a tile / world scene: the one sun (physical lux), HDRP camera, day volume; old URP-only bits off.
    public static void ApplyLighting(Scene scene)
    {
        foreach (var root in scene.GetRootGameObjects())
        {
            foreach (var l in root.GetComponentsInChildren<Light>(true).Where(l => l.type == LightType.Directional))
            {
                var hd = l.GetComponent<HDAdditionalLightData>() ?? l.gameObject.AddComponent<HDAdditionalLightData>();
                l.lightUnit = LightUnit.Lux; l.intensity = SunLux;
                l.useColorTemperature = true; l.colorTemperature = SunKelvin; l.color = Color.white;
                l.shadows = LightShadows.Soft;
                hd.angularDiameter = 0.53f; hd.volumetricDimmer = 1f; hd.SetShadowResolutionLevel(3);
                l.name = "Sun (HDRP physical, 100000 lux)";
            }
            foreach (var c in root.GetComponentsInChildren<Camera>(true))
            {
                var hc = c.GetComponent<HDAdditionalCameraData>() ?? c.gameObject.AddComponent<HDAdditionalCameraData>();
                hc.antialiasing = HDAdditionalCameraData.AntialiasingMode.SubpixelMorphologicalAntiAliasing;
                hc.volumeLayerMask = -1;
            }
            foreach (var v in root.GetComponentsInChildren<Volume>(true).Where(v => v.isGlobal))
            {
                v.sharedProfile = AssetDatabase.LoadAssetAtPath<VolumeProfile>(DayProfilePath);
                v.name = "Global Volume (DF HDRP day)";
            }
            // 2 km realtime URP probe: HDRP takes reflections from the physical sky; a probe this size would re-render the world
            foreach (var p in root.GetComponentsInChildren<ReflectionProbe>(true)) p.gameObject.SetActive(false);
        }
        RenderSettings.fog = false; // HDRP uses the volume fog
    }

    public static void ConvertScene(string path)
    {
        if (!File.Exists(path)) { Debug.LogWarning("[HDRPConvert] no scene " + path); return; }
        var scene = EditorSceneManager.OpenScene(path, OpenSceneMode.Single);
        ApplyLighting(scene);
        EditorSceneManager.MarkSceneDirty(scene);
        EditorSceneManager.SaveScene(scene);
        Debug.Log("[HDRPConvert] scene " + path);
    }

    // Pilot shots (called by DFHdrpPilot by reflection): fixed adaptation so the few warm-up frames settle exposure;
    // night = the one directional light becomes dim cool moonlight (moons themselves are visual only) + night exposure.
    public static void PrepareShot(Camera cam, bool night) => PrepareShot(cam, night, "");
    public static void PrepareShot(Camera cam, bool night, string variant)
    {
        var hc = cam.GetComponent<HDAdditionalCameraData>() ?? cam.gameObject.AddComponent<HDAdditionalCameraData>();
        hc.antialiasing = HDAdditionalCameraData.AntialiasingMode.SubpixelMorphologicalAntiAliasing;
        var go = new GameObject("Pilot shot volume"); var v = go.AddComponent<Volume>(); v.isGlobal = true; v.priority = 50;
        var p = ScriptableObject.CreateInstance<VolumeProfile>(); v.sharedProfile = p;
        var ex = p.Add<Exposure>(true);
        if (night) { ex.mode.Override(ExposureMode.Fixed); ex.fixedExposure.Override(NightEV); }
        else { ex.mode.Override(ExposureMode.AutomaticHistogram); ex.limitMin.Override(ExposureMinEV); ex.limitMax.Override(ExposureMaxEV); ex.compensation.Override(ExposureComp); ex.adaptationMode.Override(AdaptationMode.Fixed); }
        if (variant == "aces") { var t = p.Add<Tonemapping>(true); t.mode.Override(TonemappingMode.ACES); }
        if (variant == "comp1") ex.compensation.Override(1f);
        if (variant == "nosss" || variant == "lean")
        {
            hc.customRenderingSettings = true;
            hc.renderingPathCustomFrameSettingsOverrideMask.mask[(uint)FrameSettingsField.SubsurfaceScattering] = true;
            hc.renderingPathCustomFrameSettingsOverrideMask.mask[(uint)FrameSettingsField.Transmission] = true;
            hc.renderingPathCustomFrameSettings.SetEnabled(FrameSettingsField.SubsurfaceScattering, false);
            hc.renderingPathCustomFrameSettings.SetEnabled(FrameSettingsField.Transmission, false);
        }
        if (variant == "noao" || variant == "lean") { var ao = p.Add<ScreenSpaceAmbientOcclusion>(true); ao.intensity.Override(0f); ao.active = false; }
        if (variant == "lean") { var f = p.Add<Fog>(false); f.enableVolumetricFog.Override(false); }
        if (variant == "nofog") { var f = p.Add<Fog>(true); f.enabled.Override(false); }
        if (variant == "fogiso") { var f = p.Add<Fog>(false); f.anisotropy.Override(0f); f.meanFreePath.Override(6000f); }
        if (variant == "novol") { var f = p.Add<Fog>(false); f.enableVolumetricFog.Override(false); }
        if (!night) return;
        foreach (var l in UnityEngine.Object.FindObjectsByType<Light>(FindObjectsSortMode.None).Where(l => l.type == LightType.Directional))
        {
            l.lightUnit = LightUnit.Lux; l.intensity = MoonLux; l.useColorTemperature = true; l.colorTemperature = MoonKelvin;
            l.transform.rotation = Quaternion.Euler(35, 140, 0);
        }
    }
}
