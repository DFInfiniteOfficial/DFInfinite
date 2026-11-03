// Shell fur on a character (2026-10-27, MIRROR_PROTOCOL.md "Shell fur"). Added by MirrorPartSet to actors whose model has
// a profile in Resources/DFMirrorFur/fur_profiles.json (mahirim_m for now) and re-synced from every ApplyParts:
//  - fur grows only on the visible naked body section meshes of the profile, and only on submeshes whose effective texture
//    is the bare race skin (painted armour / robes = no fur; swapped sections such as torso02 / robe torso are not body
//    meshes = no fur; a faded (invisible / dying) body = no fur);
//  - every other visible mesh of the actor (attached boots, gloves, helmets, pads, girdles ...; swapped skinned armour) is
//    armour: fur under it is cut to the free distance (MirrorFurMesh.Covered), hair / beards / weapons excepted;
//  - one child SkinnedMeshRenderer per furred submesh ("part fur ..." under the body part, same bones), one submesh drawn
//    once per shell material; distance LOD: near (< nearDistance) subdivided mesh + nearShells, mid (< midDistance)
//    lighter mesh + midShells, beyond = off. Never casts shadows (the body does).
// Off switch: -dfMirrorNoFur on the player command line (or MirrorFur.Enabled = false).
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.Rendering;

public class MirrorFur : MonoBehaviour
{
    static bool? enabled;
    public static bool Enabled
    {
        get
        {
            if (enabled == null)
            {
                // 2026-10-31 owner: Mahirim fur REMOVED - the Mahirim are drawn like every other race (their body mesh and texture
                // only), in the creator and the world. Off by default; -dfMirrorFur turns the old shells back on (tests only).
                enabled = false;
                foreach (var a in System.Environment.GetCommandLineArgs()) if (a == "-dfMirrorFur") enabled = true;
            }
            return enabled.Value;
        }
        set { enabled = value; }
    }

    /// <summary>Test hook: distance LOD from this point instead of the mirror camera (null = camera).</summary>
    public static Vector3? ViewOverride;
    /// <summary>Test hook: force an LOD level (0 near, 1 mid, 2 off), -1 = by distance.</summary>
    public static int ForceLod = -1;
    public static int FurRenderersLive, ShellDraws;

    public const string FurPrefix = "part fur ";
    const string ShaderName = "DFMirror/FurShell";

    MirrorFurProfile profile;
    MirrorPartSet parts;
    int syncedVersion = int.MinValue;

    class Fur
    {
        public SkinnedMeshRenderer src; public int sub; public Material srcMat; public Texture albedo; public Texture2D map;
        public GameObject go; public SkinnedMeshRenderer smr; public string occSig;
        public MirrorFurMesh[] lods = new MirrorFurMesh[2]; public Mesh[] covered = new Mesh[2]; public bool[] tried = new bool[2];
        public int lod = -1;
    }
    readonly List<Fur> furs = new List<Fur>();
    readonly List<MirrorFurMesh.Occluder> occ = new List<MirrorFurMesh.Occluder>();
    string occSig = "";
    static readonly List<Material> matScratch = new List<Material>();

    public int FurCount { get { int n = 0; foreach (var f in furs) if (f.smr && f.smr.enabled && f.go.activeInHierarchy) n++; return n; } }
    public int CurrentLod { get { foreach (var f in furs) if (f.lod >= 0) return f.lod; return -1; } }

    /// <summary>The fur component of a part set's actor, or null (no profile / fur off / not a character).</summary>
    public static MirrorFur Attach(MirrorPartSet ps)
    {
        if (!Enabled || !ps || !ps.driver) return null;
        var prof = MirrorFurProfiles.For(ps.driver.model);
        if (prof == null) return null;
        var f = ps.GetComponent<MirrorFur>();
        if (!f) f = ps.gameObject.AddComponent<MirrorFur>();
        f.profile = prof; f.parts = ps;
        return f;
    }

    /// <summary>Full fur rebuilds so far (tests: a weapon draw / part toggle that changes nothing fur-relevant must not add one).</summary>
    public int RebuildCount { get; private set; }
    string quickSig;
    static readonly System.Text.StringBuilder quickSb = new System.Text.StringBuilder();
    static readonly List<SkinnedMeshRenderer> smrScratch = new List<SkinnedMeshRenderer>();
    static readonly List<MeshRenderer> mrScratch = new List<MeshRenderer>();

    public void Sync(int partsVersion)
    {
        if (!Enabled) { if (furs.Count > 0) ClearFur(); return; }
        // AUDIT3 L5-08: VisualVersion bumps on every part show / hide (weapon draw, helmet toggle); a full Rebuild copies every
        // mesh's vertices. Rebuild only when what fur depends on changed: the furrable body renderers / their materials, or the
        // set of occluding (armour) renderers and their attach bones - a cheap signature, no vertex copies.
        bool rebuild = NeedsRebuild();
        if (partsVersion != syncedVersion)
        {
            syncedVersion = partsVersion;
            var q = QuickSignature();
            if (q != quickSig) { quickSig = q; rebuild = true; }
        }
        else if (rebuild) quickSig = QuickSignature();
        if (rebuild) { Rebuild(); RebuildCount++; }
        UpdateLod();
    }

    /// <summary>Identity of everything Rebuild reads, without touching mesh data: skinned renderers (enabled, materials) and the
    /// occluding rigid pieces (mesh, attach bone, rounded local pose) Rebuild would use.</summary>
    string QuickSignature()
    {
        var sb = quickSb; sb.Clear();
        GetComponentsInChildren(true, smrScratch);
        foreach (var r in smrScratch)
        {
            if (IsFurObject(r) || !r.sharedMesh) continue;
            bool on = r.enabled && r.gameObject.activeInHierarchy;
            sb.Append(r.GetInstanceID()).Append(on ? '+' : '-').Append(r.sharedMesh.GetInstanceID());
            if (on) { r.GetSharedMaterials(matScratch); foreach (var m in matScratch) sb.Append(',').Append(m ? m.GetInstanceID() : 0); }
            sb.Append(';');
        }
        GetComponentsInChildren(false, mrScratch);
        foreach (var mr in mrScratch)
        {
            if (!mr.enabled || IsFurObject(mr)) continue;
            var mf = mr.GetComponent<MeshFilter>(); var mesh = mf ? mf.sharedMesh : null;
            if (!mesh || profile.Ignored(mesh.name) || profile.Ignored(mr.name)) continue;
            var sm = mr.sharedMaterial;
            if (sm && sm.shader && (sm.shader.name.StartsWith("DFMirror/MeshSfx") || sm.shader.name.StartsWith("DFMirror/ActorFx"))) continue;
            var lp = mr.transform.localPosition; var lr = mr.transform.localRotation;
            sb.Append('R').Append(mesh.GetInstanceID()).Append('@').Append(mr.transform.parent ? mr.transform.parent.GetInstanceID() : 0).Append(':')
              .Append(Mathf.RoundToInt(lp.x * 20)).Append(',').Append(Mathf.RoundToInt(lp.y * 20)).Append(',').Append(Mathf.RoundToInt(lp.z * 20)).Append(',')
              .Append(Mathf.RoundToInt(lr.x * 200)).Append(',').Append(Mathf.RoundToInt(lr.y * 200)).Append(',').Append(Mathf.RoundToInt(lr.z * 200)).Append(';');
        }
        return sb.ToString();
    }

    bool NeedsRebuild()
    {
        foreach (var f in furs)
        {
            if (!f.go || !f.src || !f.src.enabled) return true;
            f.src.GetSharedMaterials(matScratch);
            if (f.sub < matScratch.Count && matScratch[f.sub] != f.srcMat) return true;
        }
        return false;
    }

    static bool IsFurObject(Component c) => c.name.StartsWith(FurPrefix);

    static bool Faded(Material m) => m.renderQueue >= (int)RenderQueue.Transparent || m.name.EndsWith("|fade");

    void Rebuild()
    {
        var smrs = GetComponentsInChildren<SkinnedMeshRenderer>(true);
        var want = new List<(SkinnedMeshRenderer smr, int sub, Material mat, Texture tex, Texture2D map)>();
        occ.Clear();
        var sig = new System.Text.StringBuilder();
        var bodyMeshes = new List<Mesh>();
        foreach (var r in smrs)
        {
            if (IsFurObject(r) || !r.sharedMesh) continue;
            string stem = MirrorFurMesh.Stem(r.sharedMesh.name);
            bool body = profile.IsBodyMesh(stem);
            if (body) bodyMeshes.Add(r.sharedMesh);
            if (!r.enabled || !r.gameObject.activeInHierarchy) continue;
            if (!body)
            {
                // a swapped skinned section (torso02, robe torso / legs, dragon torso, full helmet): armour in the same mesh space
                if (r.sharedMesh.isReadable) { occ.Add(new MirrorFurMesh.Occluder { v = r.sharedMesh.vertices, t = r.sharedMesh.triangles, b = r.sharedMesh.bounds }); sig.Append("S:").Append(stem).Append(';'); }
                continue;
            }
            var mats = r.sharedMaterials;
            for (int s = 0; s < mats.Length && s < r.sharedMesh.subMeshCount; s++)
            {
                var m = mats[s];
                if (!m || Faded(m) || !m.HasProperty("_BaseMap")) continue;
                var tex = m.GetTexture("_BaseMap");
                if (!tex || !profile.IsSkin(tex.name.ToLowerInvariant())) continue;
                var map = profile.FurMap(tex.name.ToLowerInvariant());
                if (!map) continue;
                want.Add((r, s, m, tex, map));
            }
        }
        // rigid attached pieces (bone-attached armour), in the body's bind space through their attach bone
        Transform[] refBones = want.Count > 0 ? want[0].smr.bones : null;
        Matrix4x4[] bind = want.Count > 0 ? want[0].smr.sharedMesh.bindposes : null;
        foreach (var mr in GetComponentsInChildren<MeshRenderer>(false))
        {
            if (!mr.enabled || IsFurObject(mr)) continue;
            var mf = mr.GetComponent<MeshFilter>(); var mesh = mf ? mf.sharedMesh : null;
            if (!mesh || profile.Ignored(mesh.name) || profile.Ignored(mr.name)) continue;
            var sm = mr.sharedMaterial;
            if (sm && sm.shader && (sm.shader.name.StartsWith("DFMirror/MeshSfx") || sm.shader.name.StartsWith("DFMirror/ActorFx"))) continue;
            if (refBones == null || bind == null) continue;
            int bi = System.Array.IndexOf(refBones, mr.transform.parent);
            if (bi < 0 && mr.transform.parent) for (int i = 0; i < refBones.Length; i++) if (refBones[i] && refBones[i].name == mr.transform.parent.name) { bi = i; break; }
            if (bi < 0 || bi >= bind.Length) continue;
            var rel = mr.transform.parent.worldToLocalMatrix * mr.transform.localToWorldMatrix;
            var toMesh = bind[bi].inverse * rel;
            var o = new MirrorFurMesh.Occluder { attachBone = bi };
            if (mesh.isReadable)
            {
                var v = mesh.vertices;
                for (int i = 0; i < v.Length; i++) v[i] = toMesh.MultiplyPoint3x4(v[i]);
                o.v = v; o.t = mesh.triangles;
                var b = new Bounds(v.Length > 0 ? v[0] : Vector3.zero, Vector3.zero);
                for (int i = 1; i < v.Length; i++) b.Encapsulate(v[i]);
                o.b = b;
            }
            occ.Add(o);
            var lp = mr.transform.localPosition; var lr = mr.transform.localRotation; var ls = mr.transform.localScale;
            sig.Append("R:").Append(mesh.name).Append('@').Append(bi).Append(':')
               .Append(Mathf.RoundToInt(lp.x * 20)).Append(',').Append(Mathf.RoundToInt(lp.y * 20)).Append(',').Append(Mathf.RoundToInt(lp.z * 20)).Append(',')
               .Append(Mathf.RoundToInt(lr.x * 200)).Append(',').Append(Mathf.RoundToInt(lr.y * 200)).Append(',').Append(Mathf.RoundToInt(lr.z * 200)).Append(',').Append(Mathf.RoundToInt(lr.w * 200)).Append(',')
               .Append(Mathf.RoundToInt(ls.x * 10)).Append(';');
        }
        string newSig = sig.ToString();
        var weld = MirrorFurMesh.WeldFor(profile.model, bodyMeshes);

        // keep / create / drop fur renderers
        var next = new List<Fur>();
        foreach (var w in want)
        {
            Fur f = furs.Find(x => x.src == w.smr && x.sub == w.sub && x.srcMat == w.mat && x.go);
            if (f != null) furs.Remove(f);
            else f = Create(w.smr, w.sub, w.mat, w.tex, w.map);
            if (f.occSig != newSig) { f.occSig = newSig; f.covered[0] = f.covered[1] = null; f.lod = -1; }
            next.Add(f);
        }
        foreach (var f in furs) if (f.go) Kill(f.go);
        furs.Clear(); furs.AddRange(next);
        occSig = newSig;
        currentWeld = weld;
    }

    Dictionary<Vector3Int, Vector3> currentWeld;

    Fur Create(SkinnedMeshRenderer src, int sub, Material mat, Texture tex, Texture2D map)
    {
        var f = new Fur { src = src, sub = sub, srcMat = mat, albedo = tex, map = map };
        f.go = new GameObject($"{FurPrefix}{MirrorFurMesh.Stem(src.sharedMesh.name)} {sub}");
        f.go.layer = src.gameObject.layer;
        f.go.transform.SetParent(src.transform, false);
        var smr = f.go.AddComponent<SkinnedMeshRenderer>();
        smr.bones = src.bones; smr.rootBone = src.rootBone;
        smr.quality = SkinQuality.Bone4; smr.updateWhenOffscreen = false; smr.skinnedMotionVectors = false;
        smr.shadowCastingMode = ShadowCastingMode.Off; smr.receiveShadows = true;
        smr.lightProbeUsage = src.lightProbeUsage; smr.reflectionProbeUsage = ReflectionProbeUsage.Off;
        var lb = src.localBounds; lb.Expand(LengthMesh * 3 * (1 + profile.rimBoost)); smr.localBounds = lb;
        smr.enabled = false;
        f.smr = smr;
        return f;
    }

    float RootScale { get { float s = Mathf.Abs(transform.lossyScale.x); return s > 1e-6f ? s : 0.0254f; } }
    float LengthMesh => profile.lengthMetres / RootScale;

    static Transform view; static float viewSearchTime = -1000;
    static Vector3? ViewPoint()
    {
        if (ViewOverride.HasValue) return ViewOverride;
        if (!view && Time.realtimeSinceStartup - viewSearchTime > 1f)   // at most one search per second while there is no camera
        {
            viewSearchTime = Time.realtimeSinceStartup;
            var mc = FindFirstObjectByType<MirrorCamera>();
            view = mc ? mc.transform : Camera.main ? Camera.main.transform : null;
        }
        return view ? view.position : (Vector3?)null;
    }

    void UpdateLod()
    {
        if (furs.Count == 0) return;
        int want;
        if (ForceLod >= 0) want = ForceLod;
        else
        {
            var vp = ViewPoint();
            float d = vp.HasValue ? Vector3.Distance(vp.Value, transform.position) : 0;
            int cur = CurrentLod;
            float h = 1.0f;   // hysteresis (m): no flicker at a threshold
            float near = profile.nearDistance + (cur == 0 ? h : -h), mid = profile.midDistance + (cur == 1 || cur == 0 ? h : -h);
            want = d < near ? 0 : d < mid ? 1 : 2;
        }
        foreach (var f in furs)
        {
            if (!f.smr) continue;
            if (f.lod == want && (want == 2 || f.smr.sharedMesh)) continue;
            f.lod = want;
            if (want == 2) { f.smr.enabled = false; continue; }
            var mesh = MeshFor(f, want);
            if (!mesh) { f.smr.enabled = false; continue; }
            f.smr.sharedMesh = mesh;
            f.smr.sharedMaterials = Shells(f, want);
            f.smr.enabled = true;
        }
    }

    Mesh MeshFor(Fur f, int lod)
    {
        if (f.covered[lod]) return f.covered[lod];
        if (f.tried[lod] && f.lods[lod] == null) return null;
        f.tried[lod] = true;
        int subdiv = lod == 0 ? profile.nearSubdivisions : profile.midSubdivisions;
        f.lods[lod] = MirrorFurMesh.Get(f.src.sharedMesh, f.sub, f.map, profile, f.src.bones, currentWeld, subdiv);
        if (f.lods[lod] == null) return null;
        f.covered[lod] = f.lods[lod].Covered(occ, occSig, LengthMesh * (1 + Mathf.Max(0, profile.rimBoost)), f.src.bones);   // armour cut for the longest (edge-on) strands
        return f.covered[lod];
    }

    // shell materials, shared by every actor with the same body texture / map / shell count / strand scale
    static readonly Dictionary<string, Material[]> shellCache = new Dictionary<string, Material[]>();
    static Material template;

    Material[] Shells(Fur f, int lod)
    {
        int count = Mathf.Max(1, lod == 0 ? profile.nearShells : profile.midShells);
        var fm = f.lods[lod];
        float metresPerUv = (fm != null ? fm.meshUnitsPerUv : 50) * RootScale;
        float density = Mathf.Round(metresPerUv / Mathf.Max(0.0003f, profile.strandSpacingMm * 0.001f));
        string key = $"{f.albedo.GetInstanceID()}|{f.map.GetInstanceID()}|{count}|{density}|{profile.model}";
        if (shellCache.TryGetValue(key, out var arr) && arr != null && arr.Length > 0 && arr[0]) return arr;
        if (!template) template = Resources.Load<Material>(MirrorFurProfiles.Root + "/FurShell");
        // [0] = fins (submesh 0, two-sided), [1..count] = shells (all drawn on the last submesh)
        arr = new Material[count + 1];
        for (int k = 0; k <= count; k++)
        {
            var m = template ? new Material(template) : new Material(Shader.Find(ShaderName));
            m.name = k == 0 ? $"fur {f.albedo.name} fins" : $"fur {f.albedo.name} {k}/{count}";
            m.SetTexture("_BaseMap", f.albedo); m.SetTexture("_FurMap", f.map);
            if (f.srcMat.HasProperty("_BaseColor")) { var c = f.srcMat.GetColor("_BaseColor"); c.a = 1; m.SetColor("_BaseColor", c); }
            m.SetFloat("_ShellH", k == 0 ? 0.5f : (float)k / count);
            m.SetFloat("_Cull", k == 0 ? 0 : 2);
            m.SetFloat("_FurLength", profile.lengthMetres);
            m.SetVector("_Density", new Vector4(density, density, 0, 0));
            m.SetFloat("_FinDensity", 1000f / Mathf.Max(1, profile.finClumpMm));
            m.SetFloat("_Thickness", profile.thickness); m.SetFloat("_Gravity", profile.gravity); m.SetFloat("_Comb", profile.comb);
            m.SetFloat("_RootDark", profile.rootDark); m.SetFloat("_TipLight", profile.tipLight); m.SetFloat("_Wrap", profile.wrap);
            m.SetFloat("_RimBoost", profile.rimBoost); m.SetFloat("_Gain", profile.brightness); m.SetFloat("_AmbGain", profile.ambientBrightness);
            m.SetFloat("_Spec", profile.spec); m.SetFloat("_Trans", profile.transmission);
            m.renderQueue = (int)RenderQueue.AlphaTest + 20;
            m.enableInstancing = false;
            arr[k] = m;
        }
        shellCache[key] = arr;
        return arr;
    }

    public void ClearFur()
    {
        foreach (var f in furs) if (f.go) Kill(f.go);
        furs.Clear();
        syncedVersion = int.MinValue; quickSig = null;
    }

    /// <summary>Drops every cached fur mesh / material (tests switching settings).</summary>
    public static void ClearCaches()
    {
        MirrorFurMesh.ClearCache();
        foreach (var a in shellCache.Values) if (a != null) foreach (var m in a) if (m) Kill(m);
        shellCache.Clear();
        MirrorFurProfiles.Reload();
    }

    static void Kill(Object o) { if (Application.isPlaying) Destroy(o); else DestroyImmediate(o); }

    void OnDestroy() { furs.Clear(); }
}
