// v1.1 parts library (Resources/DFMirrorParts.asset, written by DFCharacterImport.ImportParts from Tools\out\parts\*.json):
// mesh key (lower-case file name incl. extension, e.g. hum_m_torso02.sfam, hum_m_hair_01.sfm) -> Mesh + default materials,
// and texture stem (lower-case file name without extension, e.g. k1_hum_m_torso) -> Texture2D for the per-part texture
// overrides the client sends. Runtime materials for overrides are cloned from two URP Lit templates (opaque / alpha-cut).
// Names the player cannot resolve are appended once to Tools\out\missing_parts.txt ("mesh <name>" / "texture <name>") so
// `convert_actors.py --parts-missing Tools\out\missing_parts.txt` + ImportParts can add them on demand.
// Round 2 (2026-10-26, chars): LAZY. With lazy = true the asset keeps only the index (entryKeys, textureKeys), the styles,
// shader table and templates; every Entry / texture sits behind its own Resources holder (Resources/DFMirrorLazy/p|t/...,
// MirrorLazyAsset) loaded with Resources.LoadAsync on first use. Find / FindTexture return null while loading (IsPending /
// Ready tell the caller to wait instead of reporting a missing part); edit mode loads synchronously.
using System;
using System.Collections.Generic;
using System.IO;
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering;

public class MirrorPartLibrary : ScriptableObject
{
    [Serializable]
    public class Entry
    {
        public string key;
        public Mesh mesh;
        public bool skinned;
        public int boneCount;
        public int[] materialIndex;   // per submesh: the mesh material index (the client's texture override slot)
        public Material[] materials;  // per submesh: default material (the mesh's / item xml's own texture)
        public Bounds localBounds;    // skinned: bounds in root-bone space (inches), generous for animation
        public string[] boneNames;    // skinned: the part's own reference skeleton (bound to the actor's bones by name)
        public int[] boneParents;
        public string[] textureNames; // per submesh: default texture stem ("" = untextured)
        public string shader;         // the mesh's / item xml's own Darkfall shader (used when the client sends none)
        public bool hasColors;        // vertex colours (sfx meshes: the alpha source of sfx_* shaders)
    }

    /// <summary>One Darkfall shader (xml/shader/NAME.xml -> its .teq), from Resources/DFMirrorShaderTable.txt
    /// (convert_actors.py --shader-table).</summary>
    public struct ShaderInfo { public bool known, alphaBlend, zWrite, alphaTest, cullNone; public int alphaSrc; public float scrollU, scrollV, rotY, alphaRef; public int atlas, ambMode; public string family; }
    public TextAsset shaderTable;
    public Material sfxTemplate;
    static Dictionary<string, ShaderInfo> shaderMap;

    public Entry[] entries = new Entry[0];            // empty when lazy
    public string[] textureKeys = new string[0];
    public Texture2D[] textures = new Texture2D[0];   // empty when lazy
    public bool lazy;
    public string[] entryKeys = new string[0];        // lazy: the mesh keys of the per-part holders
    static readonly MirrorLazyCache<Entry> entryCache = new MirrorLazyCache<Entry>(MirrorLazyAsset.PartPath, h => h.entry != null && h.entry.mesh ? h.entry : null);
    static readonly MirrorLazyCache<Texture2D> texCache = new MirrorLazyCache<Texture2D>(MirrorLazyAsset.TexturePath, h => h.texture ? h.texture : null);
    public Material opaqueTemplate, cutoutTemplate;
    /// <summary>Wave D (2026-10-26): texture stem -> material style (Tools\out\texture_styles.txt, convert_actors.py --styles),
    /// and one template material per style so a player build keeps every shader variant the runtime clones need.</summary>
    public string[] styleKeys = new string[0], styleValues = new string[0];
    public float[] styleCutoffs = new float[0];   // alpha-test threshold of cut / cut2 textures (0.5 ckey/armour, 0.02 faces)
    public string[] styleTemplateKeys = new string[0];
    public Material[] styleTemplates = new Material[0];
    public Material fadeTemplate;
    static Dictionary<string, string> styleMap;
    static Dictionary<string, float> cutoffMap;

    static MirrorPartLibrary loaded;
    static Dictionary<string, Entry> meshMap;
    static Dictionary<string, Texture2D> texMap;
    static readonly Dictionary<string, Material> runtimeMats = new Dictionary<string, Material>();
    static readonly HashSet<string> reported = new HashSet<string>();
    static bool tried;

    public static MirrorPartLibrary Instance { get { Load(); return loaded; } }

    public static void Reload() { tried = false; loaded = null; meshMap = null; texMap = null; entryCache.Clear(); texCache.Clear(); shaderMap = null; styleMap = null; cutoffMap = null; runtimeMats.Clear(); reported.Clear(); fadeMats.Clear(); }

    public static ShaderInfo ShaderOf(string name)
    {
        Load();
        if (shaderMap == null)
        {
            shaderMap = new Dictionary<string, ShaderInfo>(StringComparer.OrdinalIgnoreCase);
            var txt = loaded && loaded.shaderTable ? loaded.shaderTable.text : (Resources.Load<TextAsset>("DFMirrorShaderTable")?.text ?? "");
            var inv = System.Globalization.CultureInfo.InvariantCulture;
            foreach (var line in txt.Split('\n'))
            {
                var f = line.Trim().Split(' ');
                if (f.Length < 7) continue;
                shaderMap[f[0]] = new ShaderInfo { known = true, alphaBlend = f[1] == "1", zWrite = f[2] == "1", alphaSrc = int.Parse(f[3]),
                    scrollU = float.Parse(f[4], inv), scrollV = float.Parse(f[5], inv), rotY = float.Parse(f[6], inv),
                    alphaTest = f.Length > 7 && f[7] == "1", cullNone = f.Length > 8 && f[8] == "1", family = f.Length > 9 ? f[9] : "-",
                    alphaRef = f.Length > 10 ? float.Parse(f[10], inv) : 0.5f, atlas = f.Length > 11 ? int.Parse(f[11]) : 0, ambMode = f.Length > 12 ? int.Parse(f[12]) : 0 };
            }
        }
        if (string.IsNullOrEmpty(name)) return default;
        var key = Path.GetFileName(name.Replace('\\', '/')).ToLowerInvariant();
        return shaderMap.TryGetValue(key, out var si) ? si : default;
    }

    /// <summary>True for spell / special-effect shaders: drawn with DFMirror/MeshSfx (unlit, blended, no z-write, no shadows).</summary>
    public static bool IsEffectShader(string name, out ShaderInfo info)
    {
        info = ShaderOf(name);
        string n = (name ?? "").ToLowerInvariant();
        bool sfxName = n.Contains("shadersfx") || n.Contains("shaderspellsfx");
        if (sfxName && !info.known) info = new ShaderInfo { known = true, alphaBlend = true, alphaSrc = 0 };
        return sfxName || (info.known && info.alphaBlend && !info.zWrite);
    }

    /// <summary>Effect material: the MeshSfx template with this texture / shader's scroll, rotation and alpha source. Textures
    /// without an alpha channel (DXT1 glow on black) blend additively. Cached per texture + shader + vertex colours.</summary>
    public static Material SfxMaterial(Texture tex, string shaderName, in ShaderInfo info, bool hasColors)
    {
        string key = "sfx|" + (tex ? tex.name : "-") + "|" + shaderName + "|" + hasColors;
        if (runtimeMats.TryGetValue(key, out var m) && m) return m;
        var lib = Instance;
        var template = lib && lib.sfxTemplate ? lib.sfxTemplate : null;
        if (!template) { var sh = UnityEngine.Shader.Find("DFMirror/MeshSfx"); if (sh) template = new Material(sh); }
        if (!template) return null;
        m = new Material(template) { name = key };
        m.SetTexture("_BaseMap", tex ? tex : Texture2D.whiteTexture);
        bool alpha = tex && UnityEngine.Experimental.Rendering.GraphicsFormatUtility.HasAlphaChannel(tex.graphicsFormat);
        m.SetFloat("_SrcBlend", (float)BlendMode.SrcAlpha);
        m.SetFloat("_DstBlend", alpha ? (float)BlendMode.OneMinusSrcAlpha : (float)BlendMode.One);
        m.SetFloat("_FogToBlack", alpha ? 0 : 1);
        m.SetFloat("_AlphaSrc", hasColors ? info.alphaSrc : 0);
        m.SetFloat("_HasVColor", hasColors ? 1 : 0);
        m.SetVector("_Scroll", new Vector4(info.scrollU, info.scrollV, 0, 0));
        m.SetFloat("_RotY", info.rotY);
        m.SetFloat("_Atlas", info.atlas);
        m.SetFloat("_AmbMode", info.ambMode);   // per-object values (_Amb, _Born, _BBoxY) come from MirrorPartSet's property block
        m.renderQueue = (int)RenderQueue.Transparent;
        runtimeMats[key] = m;
        return m;
    }

    static void Load()
    {
        if (tried) return;
        tried = true;
        loaded = Resources.Load<MirrorPartLibrary>("DFMirrorParts");
        meshMap = new Dictionary<string, Entry>(StringComparer.OrdinalIgnoreCase);
        texMap = new Dictionary<string, Texture2D>(StringComparer.OrdinalIgnoreCase);
        if (!loaded) { Debug.LogWarning("[DFMirror] parts library (Resources/DFMirrorParts) missing - characters keep their base body"); return; }
        if (loaded.lazy)
        {
            meshMap = null; texMap = null;
            entryCache.SetIndex(loaded.entryKeys); texCache.SetIndex(loaded.textureKeys);
            Debug.Log($"[DFMirror] parts library: {entryCache.IndexCount} meshes, {texCache.IndexCount} textures (lazy, loaded on first use)");
            return;
        }
        foreach (var e in loaded.entries) if (e != null && e.mesh && !string.IsNullOrEmpty(e.key)) meshMap[e.key] = e;
        for (int i = 0; i < loaded.textureKeys.Length && i < loaded.textures.Length; i++) if (loaded.textures[i]) texMap[loaded.textureKeys[i]] = loaded.textures[i];
        Debug.Log($"[DFMirror] parts library: {meshMap.Count} meshes, {texMap.Count} textures");
    }

    /// <summary>The part, or null (not in the library, or lazily loading: see IsPending). Never blocks in play mode.</summary>
    public static Entry Find(string meshKey)
    {
        Load();
        if (meshMap == null) return string.IsNullOrEmpty(meshKey) ? null : entryCache.Get(meshKey, out _);
        return !string.IsNullOrEmpty(meshKey) && meshMap.TryGetValue(meshKey, out var e) ? e : null;
    }

    /// <summary>As Find, loading synchronously when needed (tools / tests).</summary>
    public static Entry FindNow(string meshKey)
    {
        Load();
        if (meshMap == null) return string.IsNullOrEmpty(meshKey) ? null : entryCache.Get(meshKey, out _, true);
        return Find(meshKey);
    }

    /// <summary>True while a part known to the library is still loading.</summary>
    public static bool IsPending(string meshKey) { Load(); return meshMap == null && !string.IsNullOrEmpty(meshKey) && entryCache.IsPending(meshKey); }

    static bool TexturePending(string name)
    {
        if (string.IsNullOrEmpty(name)) return false;
        var stem = TextureStem(name);
        texCache.Get(stem, out bool p1);
        texCache.Get(stem + "_glowmask", out bool p2);   // MaterialFor's glow style reads it
        return p1 || p2;
    }

    /// <summary>Requests everything a part needs (mesh, its default textures, the client's texture overrides) and returns true
    /// once nothing of it is still loading (present or definitively absent). MirrorPartSet builds a part only when Ready, so a
    /// part is never built with a fallback material or reported missing just because its holder is still on the way.</summary>
    public static bool Ready(in MirrorPartState p)
    {
        Load();
        if (meshMap != null) return true;
        bool pending = false;
        var e = entryCache.Get(p.MeshKey, out bool pm);
        pending |= pm;
        if (e != null && e.textureNames != null) foreach (var t in e.textureNames) pending |= TexturePending(t);
        if (p.textureCount > 0) pending |= TexturePending(p.tex0);
        if (p.textureCount > 1) pending |= TexturePending(p.tex1);
        if (p.textureCount > 2) pending |= TexturePending(p.tex2);
        if (p.textureCount > 3) pending |= TexturePending(p.tex3);
        return !pending;
    }

    public static int LoadedParts { get { Load(); return meshMap != null ? meshMap.Count : entryCache.LoadedCount; } }
    public static int LoadedTextures { get { Load(); return texMap != null ? texMap.Count : texCache.LoadedCount; } }
    public static int PendingLoads { get { Load(); return meshMap != null ? 0 : entryCache.PendingCount + texCache.PendingCount; } }
    public static IEnumerable<string> MeshKeys { get { Load(); return meshMap != null ? (IEnumerable<string>)meshMap.Keys : entryCache.Keys; } }

    /// <summary>Authored texture name (any folder / extension: dds\x.dds, x.tga, texture/dds/x.dds) -> library stem.</summary>
    public static string TextureStem(string name)
    {
        if (string.IsNullOrEmpty(name)) return "";
        int s = Math.Max(name.LastIndexOf('/'), name.LastIndexOf('\\'));
        var b = s >= 0 ? name.Substring(s + 1) : name;
        int d = b.LastIndexOf('.');
        return (d > 0 ? b.Substring(0, d) : b).ToLowerInvariant();
    }

    public static Texture2D FindTexture(string name)
    {
        Load();
        var stem = TextureStem(name);
        if (texMap == null) return string.IsNullOrEmpty(stem) ? null : texCache.Get(stem, out _);
        return texMap.TryGetValue(stem, out var t) ? t : null;
    }

    /// <summary>Runtime material for a texture override (cached per texture + style); null when the texture is unknown.
    /// The texture's own style (texture_styles.txt: alpha-test cut, metal shine, glow, translucent ghost / elemental /
    /// lightning ...) wins; otherwise <paramref name="cutout"/> (hair, or the part's default material is cut out) gives the
    /// two-sided alpha-clip, else opaque Lit.</summary>
    public static Material MaterialFor(string textureName, bool cutout) => MaterialFor(textureName, cutout, null);

    /// <summary>As MaterialFor(name, cutout), with the material's Darkfall shader when known (v1.5 part extras give the
    /// shaders of materials 1..3): the shader family then decides the style (StyleFor), sfx shaders excepted.</summary>
    public static Material MaterialFor(string textureName, bool cutout, string shaderName)
    {
        var tex = FindTexture(textureName);
        if (!tex) { ReportMissing("texture", textureName); return null; }
        string stem = TextureStem(textureName);
        string style = StyleOfTexture(stem);
        if (!string.IsNullOrEmpty(shaderName)) { var s2 = StyleFor(stem, shaderName); if (s2 != Sfx) style = s2; }
        if (style == Opaque && cutout) style = Cut2;
        float cutoff = string.IsNullOrEmpty(shaderName) ? CutoffOfTexture(stem) : CutoffFor(stem, shaderName);
        string key = stem + "|" + style + (style == Cut || style == Cut2 ? "|" + cutoff.ToString("0.###", System.Globalization.CultureInfo.InvariantCulture) : "");
        if (runtimeMats.TryGetValue(key, out var m) && m) return m;
        var lib = Instance;
        var template = StyleTemplate(style) ?? (lib ? (cutout ? lib.cutoutTemplate : lib.opaqueTemplate) : null);
        m = template ? new Material(template) : new Material(Shader.Find(IsFxStyle(style) ? ActorFxShader : LitShader));
        m.name = key;
        ApplyStyle(m, style, tex, FindTexture(stem + "_glowmask"), default, cutoff);
        runtimeMats[key] = m;
        return m;
    }

    // ---------------------------------------------------------------- Wave D material styles (2026-10-26)
    // Darkfall shader families -> Unity: alpha test (AlphaTestEnable: kept where alpha > 127/255 = clip at 0.5), cull from
    // the .teq, translucent bodies / lightning weapons / metal rotate in DFMirror/ActorFx, env metal shine (smoothness from
    // the albedo alpha mask) and alpha-glow emission (rgb * alpha mask) on URP Lit.
    public const string Opaque = "opaque", Cut = "cut", Cut2 = "cut2", Metal = "metal", Glow = "glow", Transparent = "transparent",
        Elemental = "elemental", Ghost = "ghost", Lightning = "lightning", MetalRotate = "metalrotate", Sfx = "sfx";
    public static readonly string[] AllStyles = { Opaque, Cut, Cut2, Metal, Glow, Transparent, Elemental, Ghost, Lightning, MetalRotate };
    public const string ActorFxShader = "DFMirror/ActorFx";
    /// <summary>URP Lit, or in HDRP its twin DFMirror/HDLit (same property names / keywords, MirrorHd.Lit).</summary>
    public static string LitShader => MirrorHd.Lit;
    public static bool IsFxStyle(string s) => s == Transparent || s == Elemental || s == Ghost || s == Lightning || s == MetalRotate;

    /// <summary>Style of a library texture (stem) from texture_styles.txt; Opaque when it has none.</summary>
    public static string StyleOfTexture(string stem)
    {
        Load();
        if (styleMap == null)
        {
            styleMap = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            cutoffMap = new Dictionary<string, float>(StringComparer.OrdinalIgnoreCase);
            if (loaded)
                for (int i = 0; i < loaded.styleKeys.Length && i < loaded.styleValues.Length; i++)
                {
                    styleMap[loaded.styleKeys[i]] = loaded.styleValues[i];
                    if (loaded.styleCutoffs != null && i < loaded.styleCutoffs.Length) cutoffMap[loaded.styleKeys[i]] = loaded.styleCutoffs[i];
                }
        }
        return !string.IsNullOrEmpty(stem) && styleMap.TryGetValue(stem, out var s) ? s : Opaque;
    }

    /// <summary>Alpha-test threshold of a texture's own cut style (0.5 when unknown).</summary>
    public static float CutoffOfTexture(string stem)
    {
        StyleOfTexture(stem);
        return !string.IsNullOrEmpty(stem) && cutoffMap != null && cutoffMap.TryGetValue(stem, out var c) ? c : 0.5f;
    }

    /// <summary>Alpha-test threshold for a (texture, shader) pair: the shader's (table field 11) when it alpha-tests, else the
    /// texture's own.</summary>
    public static float CutoffFor(string textureStem, string shaderName)
    {
        var info = ShaderOf(shaderName);
        // hair: the blended originals (shaderhair*, shaderhair_volume*) keep the established 0.5 clip; the alpha-TESTED colour-key
        // hair (shaderhairckey / shaderhair_volumeckey: ALPHAREF 25, GREATER, no blend) clips at its own 25/255 (2026-10-31:
        // the *_1bit / PC_hairdo_alt01 hair sheets keep almost all their alpha below 128 - alfar_hair_03_1bit peaks at 71 - so
        // a 0.5 clip cut those styles away: human m 16/18-21, ork 13/18-21, ... looked bald or broken in the creator).
        if (info.family == "hair") return info.known && info.alphaTest && info.alphaRef > 0 ? info.alphaRef : 0.5f;
        return info.known && info.alphaTest && info.alphaRef > 0 ? info.alphaRef : CutoffOfTexture(textureStem);
    }

    /// <summary>Style for a (texture, Darkfall shader) pair: an explicit shader decides (translucent family, metal rotate, metal,
    /// glow, alpha test, plain); without a shader (or an unknown one) the texture's own style. Hair / beard is always the
    /// two-sided cut. Alpha-test / glow fall back to opaque when the texture has no alpha (no cut / mask in the style file).</summary>
    public static string StyleFor(string textureStem, string shaderName)
    {
        string sh = (shaderName ?? "").ToLowerInvariant(), tl = (textureStem ?? "").ToLowerInvariant();
        string tex = StyleOfTexture(textureStem);
        if (sh.Contains("hair") || tl.Contains("hair") || tl.Contains("beard")) return Cut2;
        var info = ShaderOf(shaderName);
        if (!info.known) return tex;
        if (IsEffectShader(shaderName, out _)) return Sfx;
        switch (info.family)
        {
            case Ghost: case Elemental: case Lightning: case Transparent: case MetalRotate: return info.family;
            case Metal: return Metal;
            case Glow: return tex == Glow ? Glow : Opaque;
        }
        if (info.alphaTest) return tex == Cut || tex == Cut2 ? (info.cullNone ? Cut2 : Cut) : Opaque;
        if (info.alphaBlend && info.zWrite) return Transparent; // any other blended + z-writing shader (crystal, water props ...)
        return Opaque;
    }

    /// <summary>The library's template material for a style (null when the library has none).</summary>
    public static Material StyleTemplate(string style)
    {
        var lib = Instance;
        if (!lib || lib.styleTemplateKeys == null) return null;
        for (int i = 0; i < lib.styleTemplateKeys.Length && i < lib.styleTemplates.Length; i++)
            if (lib.styleTemplateKeys[i] == style && lib.styleTemplates[i]) return lib.styleTemplates[i];
        return null;
    }

    static void Kw(Material m, string k, bool on) { if (on) m.EnableKeyword(k); else m.DisableKeyword(k); }

    /// <summary>Configures a material (URP Lit for opaque / cut / metal / glow, DFMirror/ActorFx for the translucent families
    /// and metal rotate; the caller picks the shader, e.g. via StyleTemplate) for a style. Works in the editor and at runtime.</summary>
    public static void ApplyStyle(Material m, string style, Texture tex, Texture glowMask, in ShaderInfo info, float cutoff = 0.5f)
    {
        m.SetTexture("_BaseMap", tex); if (m.HasProperty("_MainTex")) m.SetTexture("_MainTex", tex);
        var col = tex ? Color.white : new Color(0.6f, 0.58f, 0.55f);
        m.SetColor("_BaseColor", col); if (m.HasProperty("_Color")) m.SetColor("_Color", col);
        m.enableInstancing = true;
        if (IsFxStyle(style))
        {
            float mode = style == Ghost ? 1 : style == Lightning ? 2 : style == MetalRotate ? 3 : 0;
            m.SetFloat("_Mode", mode);
            var scroll = info.known && (info.scrollU != 0 || info.scrollV != 0) ? new Vector4(info.scrollU, info.scrollV, 0, 0)
                       : style == Elemental ? new Vector4(0, 0.4f, 0, 0) : style == Lightning ? new Vector4(0, -1, 0, 0) : Vector4.zero;
            m.SetVector("_Scroll", scroll);
            m.SetFloat("_RotY", info.known && info.rotY != 0 ? info.rotY : style == MetalRotate ? 1f : 0f);
            m.SetFloat("_MinLight", style == Elemental ? 0.3f : 0f);
            m.SetFloat("_EnvStrength", 2f);
            bool opaque = style == MetalRotate;
            m.SetFloat("_SrcBlend", opaque ? (float)BlendMode.One : (float)BlendMode.SrcAlpha);
            m.SetFloat("_DstBlend", opaque ? (float)BlendMode.Zero : (float)BlendMode.OneMinusSrcAlpha);
            m.SetFloat("_ZWrite", 1);
            m.SetFloat("_Cull", info.known && info.cullNone ? (float)CullMode.Off : (float)CullMode.Back);
            m.SetOverrideTag("RenderType", opaque ? "Opaque" : "Transparent");
            m.renderQueue = opaque ? (int)RenderQueue.Geometry : (int)RenderQueue.Transparent;
            return;
        }
        bool cut = style == Cut || style == Cut2, metal = style == Metal, glow = style == Glow && glowMask;
        m.SetFloat("_Surface", 0); Kw(m, "_SURFACE_TYPE_TRANSPARENT", false);
        m.SetFloat("_AlphaClip", cut ? 1 : 0); m.SetFloat("_Cutoff", Mathf.Clamp(cutoff, 0.004f, 0.99f)); Kw(m, "_ALPHATEST_ON", cut);
        m.SetFloat("_Cull", style == Cut2 ? (float)CullMode.Off : (float)CullMode.Back);
        m.SetOverrideTag("RenderType", cut ? "TransparentCutout" : "Opaque");
        m.renderQueue = cut ? (int)RenderQueue.AlphaTest : -1;
        // metal: Darkfall lerps to an environment-mapped colour by the texture alpha -> URP smoothness from the albedo alpha,
        // a little metallic, reflections on. Everything else keeps the old matte look (smoothness 0.18, no reflections).
        m.SetFloat("_Metallic", metal ? 0.3f : 0f);
        m.SetFloat("_Smoothness", metal ? 0.6f : 0.18f);
        m.SetFloat("_SmoothnessTextureChannel", metal ? 1 : 0); Kw(m, "_SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A", metal);
        m.SetFloat("_EnvironmentReflections", metal ? 1 : 0); Kw(m, "_ENVIRONMENTREFLECTIONS_OFF", !metal);
        m.SetTexture("_EmissionMap", glow ? glowMask : null);
        m.SetColor("_EmissionColor", glow ? new Color(0.45f, 0.45f, 0.45f) : Color.black);
        Kw(m, "_EMISSION", glow);
        m.globalIlluminationFlags = glow ? MaterialGlobalIlluminationFlags.RealtimeEmissive : MaterialGlobalIlluminationFlags.EmissiveIsBlack;
    }

    static readonly Dictionary<Material, Material> fadeMats = new Dictionary<Material, Material>();
    /// <summary>Protocol v1.5 per-part colour / alpha (dye, fade, invisibility shimmer): a cached alpha-blended twin of a part
    /// material. Tint / alpha go into _BaseColor (MaterialPropertyBlock on the renderer is fine for every DFMirror material:
    /// URP Lit, DFMirror/ActorFx and DFMirror/MeshSfx all multiply by _BaseColor, alpha included). Opaque / cut URP Lit only
    /// blends when the material is transparent, so swap to FadeVariant(m) while alpha &lt; 1 and back at 1.
    /// ActorFx / MeshSfx materials are already blended and are returned unchanged.</summary>
    public static Material FadeVariant(Material m)
    {
        if (!m || m.shader == null || !MirrorHd.IsLit(m.shader)) return m;
        if (fadeMats.TryGetValue(m, out var f) && f) return f;
        var lib = Instance;
        f = lib && lib.fadeTemplate ? new Material(lib.fadeTemplate) : new Material(m.shader);
        f.CopyPropertiesFromMaterial(m);
        f.name = m.name + "|fade";
        MakeLitTransparent(f);
        fadeMats[m] = f;
        return f;
    }

    /// <summary>URP Lit surface = transparent, alpha blend, z-write on (used for the fade template and FadeVariant).</summary>
    public static void MakeLitTransparent(Material f)
    {
        f.SetFloat("_Surface", 1); f.SetFloat("_Blend", 0); Kw(f, "_SURFACE_TYPE_TRANSPARENT", true);
        f.SetFloat("_SrcBlend", (float)BlendMode.SrcAlpha); f.SetFloat("_DstBlend", (float)BlendMode.OneMinusSrcAlpha);
        if (f.HasProperty("_SrcBlendAlpha")) { f.SetFloat("_SrcBlendAlpha", (float)BlendMode.One); f.SetFloat("_DstBlendAlpha", (float)BlendMode.OneMinusSrcAlpha); }
        f.SetFloat("_ZWrite", 1); // alpha clip (cut materials) is kept
        f.SetOverrideTag("RenderType", "Transparent"); f.renderQueue = (int)RenderQueue.Transparent;
    }

    static Material fallback;
    /// <summary>A material that will actually draw something visible: null / shader-less / error-shader materials and untextured
    /// near-black ones become a neutral grey URP Lit default (2026-10-26: missing materials must never leave a black or
    /// invisible actor).</summary>
    public static Material Usable(Material m)
    {
        if (m && m.shader && m.shader.isSupported && m.shader.name != "Hidden/InternalErrorShader")
        {
            bool tex = (m.HasProperty("_BaseMap") && m.GetTexture("_BaseMap")) || (m.HasProperty("_MainTex") && m.GetTexture("_MainTex"));
            var c = m.HasProperty("_BaseColor") ? m.GetColor("_BaseColor") : m.HasProperty("_Color") ? m.GetColor("_Color") : Color.white;
            if (tex || c.maxColorComponent > 0.05f) return m;
        }
        if (!fallback)
        {
            var lib = Instance;
            fallback = lib && lib.opaqueTemplate ? new Material(lib.opaqueTemplate) : new Material(Shader.Find(LitShader));
            fallback.name = "DFMirror fallback grey";
            fallback.SetTexture("_BaseMap", Texture2D.whiteTexture); fallback.SetTexture("_MainTex", Texture2D.whiteTexture);
            var g = new Color(0.62f, 0.6f, 0.57f); fallback.SetColor("_BaseColor", g); fallback.SetColor("_Color", g);
        }
        return fallback;
    }

    /// <summary>Replaces unusable materials (see Usable) on an instantiated model's renderers.</summary>
    public static void FixMaterials(GameObject go)
    {
        foreach (var r in go.GetComponentsInChildren<Renderer>(true))
        {
            var mats = r.sharedMaterials; bool changed = false;
            for (int i = 0; i < mats.Length; i++) { var u = Usable(mats[i]); if (u != mats[i]) { mats[i] = u; changed = true; } }
            if (changed) { r.sharedMaterials = mats; Debug.LogWarning($"[DFMirror] {go.name}: unusable material on {r.name} replaced by the grey default"); }
        }
    }

    public static bool IsCutout(Material m) => m && (m.renderQueue == (int)RenderQueue.AlphaTest || m.IsKeywordEnabled("_ALPHATEST_ON"));

    public static string MissingFile => (DFPaths.Found ? DFPaths.Combine(DFPaths.ToolsOut, "missing_parts.txt") : "(no workspace)");

    /// <summary>Logs (once) and appends a name the library cannot resolve, for convert_actors.py --parts-missing.</summary>
    public static void ReportMissing(string kind, string name)
    {
        if (string.IsNullOrEmpty(name) || !reported.Add(kind + " " + name)) return;
        Debug.LogWarning($"[DFMirror] parts: {kind} '{name}' not in the library (added to {MissingFile})");
        try { Directory.CreateDirectory(Path.GetDirectoryName(MissingFile)); File.AppendAllText(MissingFile, kind + " " + name + "\n"); } catch { }
    }
}
