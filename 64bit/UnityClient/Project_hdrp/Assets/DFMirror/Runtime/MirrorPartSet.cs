// v1.1: builds an actor's equipment from the mirror's parts table (MIRROR_PROTOCOL.md "## v1.1 parts"): every mesh the
// client draws for that actor this frame - its own .sfam parts after mesh swaps (armour, helmets drawn on the skeleton)
// and the unskinned objects attached to it (hair, beards, helmets, shoulder pads, weapons, shields).
//  - skinned parts (flag bit1): SkinnedMeshRenderer under the actor root, bound to the actor's existing bone transforms
//    (MirrorSkeletonDriver.bones, same client order); the bind poses were baked from the same reference pose.
//  - rigid parts: MeshRenderer under bones[attachBone] (or the actor root for -1) with the mirrored local TRS (relative to
//    that bone transform, which carries the 0.0254 container scale, so a metre-authored mesh gets localScale ~39.37).
//  - textures: per mesh material the client's effective texture (override) if it differs from the mesh's own; else the
//    imported prefab's material of the same body part (race default skin) or the mesh's own default.
//  - as soon as the table carries skinned own parts for the actor AND every visible one of them was built, the prefab's
//    built-in base body renderers are hidden (the table is the full list); without parts (v1.0 writer) the base body stays.
//    2026-10-26 fix: before, ANY own skinned part hid the base body even when its mesh was not in the parts library
//    (servant_of_malaut / malaut_acolyte / malaut_beguiler .sfam), so the creature was drawn by nothing at all. Now a part
//    that cannot be built (mesh missing, skeleton mismatch) keeps the base body visible (logged once per actor model).
// Instances are cached per part key (attached object id + part index) and rebuilt only when mesh / textures / bone change.
// AUDIT3 (2026-10-27): L5-05 the style of every submesh follows ITS material's Darkfall shader (part extras +368 = shaders of
// materials 1..3) - a glow / ghost / sfx submesh on a standard-shader mesh (or the reverse) is drawn in its own style;
// U5 flame parts register their light after the mirrored scale is applied (were measured at scale 1, ~39x too small);
// L5-09 the prefab base body shown as fallback gets the object diffuse (fade / invisibility / tint) like the parts.
using System.Collections.Generic;
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering;

public class MirrorPartSet : MonoBehaviour, IMirrorActorVisual
{
    public MirrorSkeletonDriver driver;   // null for items (rigid parts on the root only)

    // what a part instance was built from (compared field by field; names are interned by MirrorProtocol.ReadName, so the string
    // compares are reference hits) - before 2026-10-26 a signature string was built per part per frame (GC garbage)
    class Inst
    {
        public GameObject go; public bool ok, built, waiting; public int seen;
        // v1.5 part extras state: the renderer, its built materials (+ lazily made fade twins), authored _BaseColor per submesh
        public Renderer renderer; public Material[] mats, fadeMats; public Color[] baseColors, lastTint; public int[] slots;
        public bool shadowAllowed, shadowOn = true, tinted, faded;
        // ROUND2 fx: sfx runtime material laws (MeshSfx _AmbMode): creation time (= OBJECT_CREATION_TIME), mesh y range, last block values
        public float born = float.NaN; public int ambMode; public Vector2 bboxY; public Vector4 lastAmb; public bool ambSet;
        // round 2 glue: drawn with MeshSfx; per-material base _BaseMap_ST and the last v offset (ambient role 3, sm_scroll)
        public bool sfx; public Vector4[] baseST; public float[] lastVOff;
        public bool flamePending;   // U5: register flame lights once the mirrored transform is in place
        public string mesh, shader, t0, t1, t2, t3; public int bone, texCount; public uint flags, m0, m1, m2, m3;
        public bool Same(in MirrorPartState p) => built && p.attachBone == bone && (p.flags & ~MirrorProtocol.PartVisible) == flags && p.textureCount == texCount
            && p.meshName == mesh && p.shaderName == shader
            && (texCount < 1 || (p.tex0Mat == m0 && p.tex0 == t0)) && (texCount < 2 || (p.tex1Mat == m1 && p.tex1 == t1))
            && (texCount < 3 || (p.tex2Mat == m2 && p.tex2 == t2)) && (texCount < 4 || (p.tex3Mat == m3 && p.tex3 == t3));
        public void Remember(in MirrorPartState p)
        {
            built = true; bone = p.attachBone; flags = p.flags & ~MirrorProtocol.PartVisible; texCount = p.textureCount; mesh = p.meshName; shader = p.shaderName;
            m0 = p.tex0Mat; t0 = p.tex0; m1 = p.tex1Mat; t1 = p.tex1; m2 = p.tex2Mat; t2 = p.tex2; m3 = p.tex3Mat; t3 = p.tex3;
        }
    }
    readonly Dictionary<ulong, Inst> live = new Dictionary<ulong, Inst>();
    readonly List<ulong> stale = new List<ulong>();
    Renderer[] baseRenderers;
    bool baseHidden;
    int generation;

    public int PartCount => live.Count;
    /// <summary>Bumped whenever a drawn mesh / material / visibility of this actor changes (2026-10-27 shell fur re-sync).</summary>
    public int VisualVersion { get; private set; }
    MirrorFur fur; bool furTried;
    /// <summary>False = the pre-2026-10-26 rule (any own skinned part hides the base body even if it failed to build); tests only.</summary>
    public static bool KeepBaseUntilBuilt = true;
    public bool BaseHidden => baseHidden;
    static readonly HashSet<string> keptBaseLogged = new HashSet<string>();
    public int EffectPartsShown { get { int n = 0; foreach (var i in live.Values) if (i.ok && i.go && i.go.activeSelf && i.go.GetComponent<MeshRenderer>() is MeshRenderer r && r.sharedMaterial && r.sharedMaterial.shader.name == "DFMirror/MeshSfx") n++; return n; } }
    public int PartsShown { get { int n = 0; foreach (var i in live.Values) if (i.ok && i.go && i.go.activeSelf) n++; return n; } }

    void Awake() { CaptureBase(); }
    void CaptureBase()
    {
        if (baseRenderers != null) return;
        var list = new List<Renderer>();
        foreach (var r in GetComponentsInChildren<Renderer>(true)) if (!r.name.StartsWith("part ")) list.Add(r); // captured before any part exists
        baseRenderers = list.ToArray();
        if (!driver) driver = GetComponent<MirrorSkeletonDriver>();
    }

    public void ApplyActor(in MirrorActorState state, MirrorReader reader) { } // pose: MirrorSkeletonDriver; parts: ApplyParts

    public void ApplyParts(List<MirrorPartState> parts)
    {
        CaptureBase();
        generation++;
        bool ownSkinned = false, ownFailed = false; string failedMesh = null;
        if (parts != null)
            foreach (var p in parts)
            {
                ulong key = p.Key;
                if (!live.TryGetValue(key, out var inst)) { inst = new Inst { born = ShaderTime }; live[key] = inst; }
                // round 2 lazy libraries: build only when the mesh and its textures are loaded (the old instance / the base body
                // stays meanwhile), so nothing is built with a fallback material or reported missing while still loading
                if (!inst.Same(p)) { inst.waiting = !MirrorPartLibrary.Ready(p); if (!inst.waiting) { Build(inst, p); inst.Remember(p); } }
                inst.seen = generation;
                if (p.sourceObjectId == 0 && p.Skinned)
                {
                    ownSkinned = true;
                    if (!inst.ok && (p.Visible || !KeepBaseUntilBuilt)) { ownFailed = true; if (!inst.waiting) failedMesh = p.meshName; }
                }
                if (!inst.go) continue;
                bool show = inst.ok && p.Visible;
                if (show && inst.renderer) ApplyExtras(inst, p);
                if (inst.go.activeSelf != show) { inst.go.SetActive(show); VisualVersion++; }
                if (!show) continue;
                var t = inst.go.transform;
                float qn = p.qx * p.qx + p.qy * p.qy + p.qz * p.qz + p.qw * p.qw;
                bool posOk = !float.IsNaN(p.px + p.py + p.pz) && !float.IsInfinity(p.px + p.py + p.pz), rotOk = qn > 1e-8f && !float.IsNaN(qn) && !float.IsInfinity(qn);
                if (posOk && rotOk) t.SetLocalPositionAndRotation(new Vector3(p.px, p.py, p.pz), Quaternion.Normalize(new Quaternion(p.qx, p.qy, p.qz, p.qw)));
                else if (posOk) t.localPosition = new Vector3(p.px, p.py, p.pz);
                else if (rotOk) t.localRotation = Quaternion.Normalize(new Quaternion(p.qx, p.qy, p.qz, p.qw));
                var sc = new Vector3(p.sx, p.sy, p.sz);
                t.localScale = sc.sqrMagnitude > 1e-12f && !float.IsNaN(sc.x) ? sc : Vector3.one;
                if (inst.flamePending) { inst.flamePending = false; MirrorFlameLights.RegisterRenderer(inst.renderer); }   // U5: size at the real scale
                if (baseExtras == null && p.sourceObjectId == 0 && p.HasExtras) baseExtras = p;   // L5-09: the body's own object state
            }
        ApplyBaseExtras(baseExtras);
        baseExtras = null;
        stale.Clear();
        foreach (var kv in live) if (kv.Value.seen != generation) stale.Add(kv.Key);
        foreach (var k in stale) { var i = live[k]; if (i.go) Kill(i.go); live.Remove(k); VisualVersion++; }
        bool hide = ownSkinned && !(KeepBaseUntilBuilt && ownFailed);
        if (ownFailed && failedMesh != null && KeepBaseUntilBuilt && baseRenderers.Length > 0)
        {
            string who = (driver ? driver.model : name) + " " + failedMesh;
            if (keptBaseLogged.Add(who)) Debug.LogWarning($"[DFMirror] parts: keeping the base body of {(driver ? driver.model : name)} - part '{failedMesh}' could not be built");
        }
        if (hide != baseHidden)
        {
            if (hide) ClearBaseTint();
            baseHidden = hide;
            foreach (var r in baseRenderers) if (r) r.enabled = !hide;
            VisualVersion++;
        }
        // 2026-10-27 shell fur (Runtime/Fur/MirrorFur.cs): models with a fur profile, re-synced when the drawn meshes change
        if (!furTried) { furTried = true; fur = MirrorFur.Attach(this); }
        if (fur) fur.Sync(VisualVersion);
    }

    static readonly int BaseColorId = Shader.PropertyToID("_BaseColor");
    static MaterialPropertyBlock tintBlock;

    // ---- L5-09: base body fallback (v1.0 writer, or a body part missing from the library) ------------------------------
    MirrorPartState? baseExtras;
    Material[][] baseMats, baseFadeMats; Color[][] baseColorsOf; Color baseLastOd = Color.white; bool baseTinted, baseFaded;
    /// <summary>The object diffuse currently applied to the visible base body (white = none). Tests.</summary>
    public Color BaseTint => baseTinted ? baseLastOd : Color.white;

    /// <summary>Apply the object diffuse of the actor's own parts (rgb tint, alpha = fade / invisibility) to the prefab's base body
    /// renderers while they are visible. Per-material dyes have no mapping onto the prefab's materials (not applied).</summary>
    void ApplyBaseExtras(MirrorPartState? src)
    {
        if (baseHidden || baseRenderers == null || baseRenderers.Length == 0) return;
        var od = Color.white;
        if (src.HasValue) { var p = src.Value; od = new Color(p.odR, p.odG, p.odB, p.odA); if (!(od.a >= 0) || float.IsNaN(od.r + od.g + od.b)) od = Color.white; }
        od.a = Mathf.Clamp01(od.a);
        bool white = Mathf.Abs(od.r - 1) <= 0.004f && Mathf.Abs(od.g - 1) <= 0.004f && Mathf.Abs(od.b - 1) <= 0.004f && od.a >= 0.996f;
        if (white) { if (baseTinted) ClearBaseTint(); return; }
        if (baseTinted && od == baseLastOd) return;
        if (baseMats == null)
        {
            baseMats = new Material[baseRenderers.Length][]; baseColorsOf = new Color[baseRenderers.Length][];
            for (int k = 0; k < baseRenderers.Length; k++)
            {
                var r = baseRenderers[k]; if (!r) continue;
                baseMats[k] = r.sharedMaterials; baseColorsOf[k] = new Color[baseMats[k].Length];
                for (int i = 0; i < baseMats[k].Length; i++) baseColorsOf[k][i] = baseMats[k][i] && baseMats[k][i].HasProperty(BaseColorId) ? baseMats[k][i].GetColor(BaseColorId) : Color.white;
            }
        }
        bool fade = od.a < 0.996f;
        if (fade != baseFaded)
        {
            if (fade && baseFadeMats == null)
            {
                baseFadeMats = new Material[baseRenderers.Length][];
                for (int k = 0; k < baseRenderers.Length; k++)
                {
                    if (baseMats[k] == null) continue;
                    baseFadeMats[k] = new Material[baseMats[k].Length];
                    for (int i = 0; i < baseMats[k].Length; i++) baseFadeMats[k][i] = baseMats[k][i] ? MirrorPartLibrary.FadeVariant(baseMats[k][i]) : null;
                }
            }
            for (int k = 0; k < baseRenderers.Length; k++) if (baseRenderers[k] && baseMats[k] != null) baseRenderers[k].sharedMaterials = fade ? baseFadeMats[k] : baseMats[k];
            baseFaded = fade; VisualVersion++;
        }
        if (tintBlock == null) tintBlock = new MaterialPropertyBlock();
        for (int k = 0; k < baseRenderers.Length; k++)
        {
            var r = baseRenderers[k]; if (!r || baseColorsOf[k] == null) continue;
            for (int i = 0; i < baseColorsOf[k].Length; i++) { tintBlock.Clear(); tintBlock.SetColor(BaseColorId, baseColorsOf[k][i] * od); r.SetPropertyBlock(tintBlock, i); }
        }
        baseLastOd = od; baseTinted = true;
    }

    void ClearBaseTint()
    {
        if (!baseTinted && !baseFaded) return;
        for (int k = 0; baseRenderers != null && k < baseRenderers.Length; k++)
        {
            var r = baseRenderers[k]; if (!r) continue;
            int n = baseMats != null && baseMats[k] != null ? baseMats[k].Length : r.sharedMaterials.Length;
            for (int i = 0; i < n; i++) r.SetPropertyBlock(null, i);
            if (baseFaded && baseMats != null && baseMats[k] != null) r.sharedMaterials = baseMats[k];
        }
        if (baseFaded) VisualVersion++;
        baseTinted = baseFaded = false; baseLastOd = Color.white;
    }
    static Color[] tintScratch = new Color[16];

    /// <summary>v1.5 part extras: the object's shadow flag and its colour / alpha (dye = per-material diffuse, fade /
    /// invisibility = object diffuse alpha). Colour = authored _BaseColor * materialDiffuse * objectDiffuse per submesh through a
    /// per-material property block (only while it differs from white: blocks take renderers out of the SRP batcher); alpha &lt; 1
    /// swaps URP Lit materials to MirrorPartLibrary.FadeVariant (WAVE-CD). Without extras (older writers) nothing changes.</summary>
    void ApplyExtras(Inst inst, in MirrorPartState p)
    {
        if (inst.ambMode == 0 && inst.sfx && p.HasExtras && SfxScrollRole(p)) inst.ambMode = 5;   // round 2: line / scroll meshes with runtime speeds
        if (inst.ambMode != 0) { ApplySfxRuntime(inst, p); return; }
        if (!p.HasExtras) { if (inst.tinted) ClearTint(inst); if (!inst.shadowOn && inst.shadowAllowed) SetShadow(inst, true); return; }
        bool sh = inst.shadowAllowed && p.CastsShadow;
        if (sh != inst.shadowOn) SetShadow(inst, sh);
        var reader = MirrorReader.Instance;
        int n = inst.mats.Length;
        if (tintScratch.Length < n) tintScratch = new Color[n];
        if (vOffScratch.Length < n) vOffScratch = new float[n];
        var od = new Color(p.odR, p.odG, p.odB, p.odA);
        if (!(od.a >= 0) || float.IsNaN(od.r + od.g + od.b)) od = Color.white;   // no / broken object state
        bool white = true; float minA = 1;
        for (int i = 0; i < n; i++)
        {
            tintScratch[i] = MaterialTint(reader, p, inst.slots[i], od, out vOffScratch[i]);
            var c = tintScratch[i];
            if (Mathf.Abs(c.r - 1) > 0.004f || Mathf.Abs(c.g - 1) > 0.004f || Mathf.Abs(c.b - 1) > 0.004f || c.a < 0.996f || vOffScratch[i] != 0) white = false;
            minA = Mathf.Min(minA, c.a);
        }
        if (white) { if (inst.tinted) ClearTint(inst); return; }
        if (inst.tinted && inst.lastTint != null)
        {
            bool same = true;
            for (int i = 0; i < n && same; i++) same = inst.lastTint[i] == tintScratch[i] && (inst.lastVOff == null ? vOffScratch[i] == 0 : inst.lastVOff[i] == vOffScratch[i]);
            if (same) return;
        }
        if (inst.lastTint == null || inst.lastTint.Length != n) inst.lastTint = new Color[n];
        bool fade = minA < 0.996f;
        if (fade != inst.faded)
        {
            if (fade)
            {
                if (inst.fadeMats == null) { inst.fadeMats = new Material[n]; for (int i = 0; i < n; i++) inst.fadeMats[i] = inst.mats[i] ? MirrorPartLibrary.FadeVariant(inst.mats[i]) : null; }
                inst.renderer.sharedMaterials = inst.fadeMats;
            }
            else inst.renderer.sharedMaterials = inst.mats;
            inst.faded = fade; VisualVersion++;
        }
        if (tintBlock == null) tintBlock = new MaterialPropertyBlock();
        for (int i = 0; i < n; i++)
        {
            inst.lastTint[i] = tintScratch[i];
            tintBlock.Clear(); tintBlock.SetColor(BaseColorId, inst.baseColors[i] * tintScratch[i]);
            if (vOffScratch[i] != 0 || (inst.lastVOff != null && inst.lastVOff[i] != 0))
            {
                // ambient role 3 (sm_scroll): v += local ambient.x; the Unity v axis is flipped, so the offset goes the other way
                if (inst.lastVOff == null) inst.lastVOff = new float[n];
                inst.lastVOff[i] = vOffScratch[i];
                var st = inst.baseST != null && i < inst.baseST.Length ? inst.baseST[i] : new Vector4(1, 1, 0, 0);
                st.w -= vOffScratch[i] - Mathf.Floor(vOffScratch[i]);
                tintBlock.SetVector(BaseMapSTId, st);
            }
            inst.renderer.SetPropertyBlock(tintBlock, i);
        }
        inst.tinted = true;
    }

    static float[] vOffScratch = new float[16];
    static readonly int BaseMapSTId = Shader.PropertyToID("_BaseMap_ST"), AmbModeId = Shader.PropertyToID("_AmbMode");

    /// <summary>Round 2 (MIRROR_PROTOCOL "Part extras, per material +36"): the colour factor of material slot m. With a resolved
    /// shaderUse: local diffuse only when the shader binds it (bit0), object diffuse only when it binds it (bit2), ambient never as
    /// a colour - only its role: 1 pain / blood factor (faces: base * (1 - painTex * x); there is no pain texture here, so the
    /// face is reddened by x), 3 v offset (returned in vOff). Unresolved / pre-round-2 (shaderUse 0): the v1.5 rule (object
    /// diffuse always, local diffuse while the materialState flag is set).</summary>
    public static Color MaterialTint(MirrorReader reader, in MirrorPartState p, int slot, Color od, out float vOff)
    {
        vOff = 0;
        bool matState = (p.extraFlags & MirrorProtocol.PartExtraMaterialState) != 0;
        Color md = Color.white; Vector4 ma = Vector4.zero; uint su = 0;
        bool have = reader && reader.TryGetPartMaterial(p.ExtraIndex, slot, out md, out ma, out su);
        if (have && float.IsNaN(md.r + md.g + md.b + md.a)) md = Color.white;
        if (have && float.IsNaN(ma.x + ma.y + ma.z + ma.w)) ma = Vector4.zero;
        Color c;
        if (have && (su & MirrorProtocol.UseResolved) != 0)
        {
            c = (su & MirrorProtocol.UseObjectDiffuse) != 0 ? od : Color.white;
            if (matState && (su & MirrorProtocol.UseLocalDiffuse) != 0) c *= md;
            if (matState)
                switch (MirrorProtocol.AmbientRole(su))
                {
                    case MirrorProtocol.RolePainFactor:
                        float x = Mathf.Clamp01(ma.x);
                        c.r *= 1 - 0.1f * x; c.g *= 1 - 0.55f * x; c.b *= 1 - 0.6f * x;
                        break;
                    case MirrorProtocol.RoleVOffset:
                        if (!float.IsInfinity(ma.x) && Mathf.Abs(ma.x) < 1e6f) vOff = ma.x;
                        break;
                }
        }
        else
        {
            c = od;
            if (matState && have) c *= md;
        }
        c.r = Mathf.Max(0, c.r); c.g = Mathf.Max(0, c.g); c.b = Mathf.Max(0, c.b); c.a = Mathf.Clamp01(c.a);
        return c;
    }

    /// <summary>Round 2: an sfx part whose table law is "none" but whose shader's ambient role is 2 (uvScroll: shaderlinemesh*,
    /// sfx_meshtexturescroll*) and whose object ambient carries scroll speeds -> MeshSfx law 5 (uv += frac(t * amb.xy)).</summary>
    static bool SfxScrollRole(in MirrorPartState p)
    {
        if (!(Mathf.Abs(p.oaR) > 1e-6f || Mathf.Abs(p.oaG) > 1e-6f) || float.IsNaN(p.oaR + p.oaG)) return false;
        var reader = MirrorReader.Instance;
        return reader && reader.TryGetPartMaterial(p.ExtraIndex, 0, out _, out _, out uint su) && (su & MirrorProtocol.UseResolved) != 0
            && MirrorProtocol.AmbientRole(su) == MirrorProtocol.RoleUvScroll;
    }

    /// <summary>The shader clock (_Time.y): time since the (non-additive) level load in play mode, realtime in edit mode.</summary>
    public static float ShaderTime => Application.isPlaying ? Time.timeSinceLevelLoad : Time.realtimeSinceStartup;
    static readonly int AmbId = Shader.PropertyToID("_Amb"), BornId = Shader.PropertyToID("_Born"), BBoxYId = Shader.PropertyToID("_BBoxY");

    /// <summary>Runtime values of an sfx part whose shader reads REPGlobalMaterialAmbient (MeshSfx _AmbMode 1..4): v1.5 objectAmbient
    /// (UV Scroller start time / duration / start / end, timed-explosion life + scroll, spell scroll speeds), else a default that
    /// shows the effect: control = the common UV Scroller (0, 0.25 s, 0 -> 0.5), timed = 1 s life.</summary>
    public static Vector4 SfxAmbient(int mode, in MirrorPartState p)
    {
        var a = p.HasExtras ? new Vector4(p.oaR, p.oaG, p.oaB, p.oaA) : Vector4.zero;
        if (float.IsNaN(a.x + a.y + a.z + a.w) || float.IsInfinity(a.x + a.y + a.z + a.w)) a = Vector4.zero;
        if (a == Vector4.zero) a = mode == 2 ? new Vector4(0, 0.25f, 0, 0.5f) : mode >= 3 ? new Vector4(1, 0, 0, 1) : Vector4.zero;
        return a;
    }

    /// <summary>Per-material property block of an sfx part with runtime laws: colour (authored * material * object diffuse, as
    /// ApplyExtras) plus _Amb / _Born / _BBoxY; rewritten only when a value changed.</summary>
    void ApplySfxRuntime(Inst inst, in MirrorPartState p)
    {
        var amb = SfxAmbient(inst.ambMode, p);
        var reader = MirrorReader.Instance;
        int n = inst.mats.Length;
        if (tintScratch.Length < n) tintScratch = new Color[n];
        var od = p.HasExtras ? new Color(p.odR, p.odG, p.odB, p.odA) : Color.white;
        if (!(od.a >= 0) || float.IsNaN(od.r + od.g + od.b)) od = Color.white;
        bool same = inst.ambSet && inst.lastAmb == amb && inst.lastTint != null && inst.lastTint.Length == n;
        for (int i = 0; i < n; i++)
        {
            Color c = p.HasExtras ? MaterialTint(reader, p, inst.slots[i], od, out _) : od;
            tintScratch[i] = c;
            if (same && inst.lastTint[i] != c) same = false;
        }
        if (same) return;
        if (inst.lastTint == null || inst.lastTint.Length != n) inst.lastTint = new Color[n];
        if (tintBlock == null) tintBlock = new MaterialPropertyBlock();
        for (int i = 0; i < n; i++)
        {
            inst.lastTint[i] = tintScratch[i];
            tintBlock.Clear(); tintBlock.SetColor(BaseColorId, inst.baseColors[i] * tintScratch[i]);
            tintBlock.SetVector(AmbId, amb); tintBlock.SetFloat(BornId, inst.born); tintBlock.SetFloat(AmbModeId, inst.ambMode); tintBlock.SetVector(BBoxYId, new Vector4(inst.bboxY.x, inst.bboxY.y, 0, 0));
            inst.renderer.SetPropertyBlock(tintBlock, i);
        }
        inst.lastAmb = amb; inst.ambSet = true; inst.tinted = true;
    }

    static void ClearTint(Inst inst)
    {
        for (int i = 0; i < inst.mats.Length; i++) inst.renderer.SetPropertyBlock(null, i);
        if (inst.faded) { inst.renderer.sharedMaterials = inst.mats; inst.faded = false; }
        inst.tinted = false;
    }

    static void SetShadow(Inst inst, bool on)
    {
        inst.shadowOn = on;
        inst.renderer.shadowCastingMode = on ? ShadowCastingMode.On : ShadowCastingMode.Off;
    }

    bool baseShadowsOff;
    /// <summary>v1.5 actor shadow flag for the prefab's own base body renderers (parts follow their own part flag).</summary>
    public void SetBaseShadows(bool on)
    {
        CaptureBase();
        if (baseShadowsOff == !on) return;
        baseShadowsOff = !on;
        foreach (var r in baseRenderers) if (r) r.shadowCastingMode = on ? ShadowCastingMode.On : ShadowCastingMode.Off;
    }

    static void Kill(GameObject go) { if (Application.isPlaying) Destroy(go); else DestroyImmediate(go); }
    static string[] subShader = new string[8]; static bool[] subFx = new bool[8]; static MirrorPartLibrary.ShaderInfo[] subInfo = new MirrorPartLibrary.ShaderInfo[8];

    Material BaseMaterial(string meshStem, int submesh)
    {
        foreach (var r in baseRenderers)
        {
            if (!r) continue;
            Mesh m = r is SkinnedMeshRenderer s ? s.sharedMesh : r.GetComponent<MeshFilter>()?.sharedMesh;
            if (m && string.Equals(m.name, meshStem, System.StringComparison.OrdinalIgnoreCase))
            {
                var mats = r.sharedMaterials;
                return submesh < mats.Length ? mats[submesh] : null;
            }
        }
        return null;
    }

    void Build(Inst inst, in MirrorPartState p)
    {
        VisualVersion++;
        if (inst.go) Kill(inst.go);
        inst.go = null; inst.ok = false; inst.renderer = null; inst.mats = inst.fadeMats = null; inst.lastTint = null; inst.tinted = inst.faded = false; inst.shadowOn = true;
        inst.ambMode = 0; inst.ambSet = false; inst.sfx = false; inst.baseST = null; inst.lastVOff = null;
        var e = MirrorPartLibrary.Find(p.MeshKey);
        if (e == null) { MirrorPartLibrary.ReportMissing("mesh", p.meshName); return; }
        var bones = driver ? driver.bones : null;
        Transform[] skin = null;
        if (e.skinned)
        {
            skin = BindBones(e, bones);
            if (skin == null)
            {
                MirrorPartLibrary.ReportMissing("skeleton", $"{p.meshName} ({e.boneCount} bones) on {(driver ? driver.model : name)} ({(bones == null ? 0 : bones.Length)} bones)");
                return;
            }
        }
        Transform parent = transform;
        if (!e.skinned && p.attachBone >= 0 && bones != null && p.attachBone < bones.Length && bones[p.attachBone]) parent = bones[p.attachBone];
        var go = new GameObject("part " + e.key);
        go.layer = gameObject.layer; // v1.4: first-person camera-layer actors draw on MirrorActors.FirstPersonUnityLayer
        go.transform.SetParent(parent, false);
        string stem = System.IO.Path.GetFileNameWithoutExtension(e.key);
        var mats = new Material[e.materials.Length];
        // spell / special-effect meshes (sfx_*.sfm with shadersfx_* / shaderspellsfx* / other blended no-z-write shaders):
        // unlit, blended, uv scroll / Y rotation like the .teq, never in the shadow pass (2026-10-26: they were drawn as
        // opaque lit chunks hanging around the player).
        string shaderName = string.IsNullOrEmpty(p.shaderName) ? e.shader : p.shaderName;
        // L5-05: the effective shader of each submesh = its client material's shader (part extras +368 for materials 1..3)
        var reader = MirrorReader.Instance;
        int nm = mats.Length;
        if (subShader.Length < nm) { subShader = new string[nm]; subFx = new bool[nm]; subInfo = new MirrorPartLibrary.ShaderInfo[nm]; }
        MirrorPartLibrary.ShaderInfo fxInfo = default; bool haveFxInfo = false;
        for (int i = 0; i < nm; i++)
        {
            uint slot = i < e.materialIndex.Length ? (uint)e.materialIndex[i] : (uint)i;
            string s = reader && slot > 0 ? reader.PartMaterialShader(p, (int)slot) : p.shaderName;
            if (string.IsNullOrEmpty(s)) s = shaderName;
            // 2026-10-28 warships: a material whose own shader the writer did not send (v1.5: materials above 3) never inherits an
            // EFFECT shader from material 0 (a lantern-fire material 0 turned whole hulls into additive, see-through, flickering
            // sfx); it is drawn by its texture's style instead. v1.7 writers send every material's shader.
            if (slot > 0 && !(reader && reader.HasOwnMaterialShader(p, (int)slot)) && MirrorPartLibrary.IsEffectShader(s, out _)) s = "";
            subShader[i] = s;
            subInfo[i] = default;
            subFx[i] = !e.skinned && MirrorPartLibrary.IsEffectShader(subShader[i], out subInfo[i]);
        }
        bool sfxMesh = e.key.StartsWith("sfx_");
        for (int i = 0; i < nm; i++)
        {
            if (!subFx[i]) continue;
            uint slot = i < e.materialIndex.Length ? (uint)e.materialIndex[i] : (uint)i;
            Texture tex = p.TryGetTexture(slot, out var tn) ? MirrorPartLibrary.FindTexture(tn) : null;
            if (!tex && e.textureNames != null && i < e.textureNames.Length && e.textureNames[i] != "") tex = MirrorPartLibrary.FindTexture(e.textureNames[i]);
            if (!tex && e.materials[i] && e.materials[i].HasProperty("_BaseMap")) tex = e.materials[i].GetTexture("_BaseMap");
            mats[i] = MirrorPartLibrary.SfxMaterial(tex, subShader[i], subInfo[i], e.hasColors);
            if (!mats[i]) { subFx[i] = false; continue; }   // no sfx material: this submesh is drawn lit (the others keep theirs)
            if (!haveFxInfo || (fxInfo.ambMode == 0 && subInfo[i].ambMode != 0)) { fxInfo = subInfo[i]; haveFxInfo = true; }
        }
        bool fx = false, allFx = nm > 0;
        for (int i = 0; i < nm; i++)
        {
            if (subFx[i]) { fx = true; continue; }
            allFx = false;
            var def = e.materials[i];
            bool cut = MirrorPartLibrary.IsCutout(def) || subShader[i].ToLowerInvariant().Contains("hair");
            Material m = null;
            uint slot = i < e.materialIndex.Length ? (uint)e.materialIndex[i] : (uint)i;
            if (p.TryGetTexture(slot, out var tn))
            {
                string tl = tn.ToLowerInvariant();
                // material 0 / same shader as material 0: the texture-style rule as before; a material with its own shader: its family
                bool own = slot > 0 && !string.Equals(subShader[i], shaderName, System.StringComparison.OrdinalIgnoreCase);
                // hair: always the effective shader, so a colour-key hair shader's own clip (25/255) is used (2026-10-31)
                bool hairShader = subShader[i].ToLowerInvariant().Contains("hair");
                m = MirrorPartLibrary.MaterialFor(tn, cut || tl.Contains("hair") || tl.Contains("beard"), own || hairShader ? subShader[i] : null);
            }
            if (!m && p.sourceObjectId == 0) m = BaseMaterial(stem, i);
            mats[i] = MirrorPartLibrary.Usable(m ? m : def);
            if (e.skinned && p.sourceObjectId == 0) mats[i] = MirrorRetexture.Upgrade(stem, mats[i]);   // 2026-10-27 body retextures
        }
        if (e.skinned)
        {
            var smr = go.AddComponent<SkinnedMeshRenderer>();
            smr.sharedMesh = e.mesh; smr.bones = skin; smr.rootBone = skin[0]; smr.sharedMaterials = mats;
            smr.quality = SkinQuality.Bone2; smr.updateWhenOffscreen = false; smr.skinnedMotionVectors = false;
            smr.localBounds = e.localBounds;
            smr.shadowCastingMode = ShadowCastingMode.On; smr.receiveShadows = true;
            inst.renderer = smr; inst.shadowAllowed = true;
        }
        else
        {
            go.AddComponent<MeshFilter>().sharedMesh = e.mesh;
            var mr = go.AddComponent<MeshRenderer>();
            // all-sfx mesh: no shadows / probes (as before); mixed (e.g. solid hilt + glow blade): the solid submeshes cast
            bool shadows = !allFx && !sfxMesh;
            mr.sharedMaterials = mats; mr.shadowCastingMode = shadows ? ShadowCastingMode.On : ShadowCastingMode.Off; mr.receiveShadows = shadows;
            if (allFx) { mr.lightProbeUsage = LightProbeUsage.Off; mr.reflectionProbeUsage = ReflectionProbeUsage.Off; }
            if (fx && fxInfo.ambMode != 0 && e.mesh) { inst.ambMode = fxInfo.ambMode; var b = e.mesh.bounds; inst.bboxY = new Vector2(b.min.y, b.max.y); }
            inst.sfx = fx;
            inst.flamePending = true;   // ROUND2 fx: flame materials become lights - registered in ApplyParts once placed (U5)
            inst.renderer = mr; inst.shadowAllowed = shadows; inst.shadowOn = shadows;
        }
        inst.mats = mats; inst.baseColors = new Color[mats.Length]; inst.slots = new int[mats.Length];
        for (int i = 0; i < mats.Length; i++)
        {
            inst.baseColors[i] = mats[i] && mats[i].HasProperty(BaseColorId) ? mats[i].GetColor(BaseColorId) : Color.white;
            inst.slots[i] = i < e.materialIndex.Length ? e.materialIndex[i] : i;
        }
        inst.baseST = new Vector4[mats.Length];
        for (int i = 0; i < mats.Length; i++) inst.baseST[i] = mats[i] && mats[i].HasProperty(BaseMapSTId) ? mats[i].GetVector(BaseMapSTId) : new Vector4(1, 1, 0, 0);
        inst.go = go; inst.ok = true;
    }

    /// <summary>The actor bones a skinned part binds to: the actor's own array when the skeletons match; otherwise mapped by
    /// bone name (some armour .sfam carry an extra bone, e.g. hum_m_torso02 has hum_fLArmIKTarg at 35 and the rest
    /// shifted - the client swaps such meshes without a skeleton check); unmatched bones follow their nearest matched
    /// parent. Null when the root does not match (a different skeleton).</summary>
    static Transform[] BindBones(MirrorPartLibrary.Entry e, Transform[] bones)
    {
        if (bones == null || bones.Length == 0) return null;
        var names = e.boneNames;
        bool same = bones.Length == e.boneCount;
        if (same && names != null && names.Length == bones.Length)
            for (int i = 0; i < names.Length && same; i++) same = bones[i] && bones[i].name == names[i];
        if (same) return bones;
        if (names == null || names.Length != e.boneCount) return bones.Length == e.boneCount ? bones : null;
        var byName = new Dictionary<string, Transform>();
        foreach (var b in bones) if (b && !byName.ContainsKey(b.name)) byName[b.name] = b;
        var map = new Transform[names.Length];
        for (int i = 0; i < names.Length; i++)
        {
            byName.TryGetValue(names[i], out map[i]);
            if (!map[i])
            {
                if (i == 0) return null;
                int par = e.boneParents != null && i < e.boneParents.Length ? e.boneParents[i] : 0;
                map[i] = par >= 0 && par < i && map[par] ? map[par] : map[0];
            }
        }
        return map;
    }

    public void ClearParts()
    {
        foreach (var i in live.Values) if (i.go) Kill(i.go);
        live.Clear(); VisualVersion++;
        ClearBaseTint();
        if (baseHidden && baseRenderers != null) foreach (var r in baseRenderers) if (r) r.enabled = true;
        baseHidden = false;
    }
}
