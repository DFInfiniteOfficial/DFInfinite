// Waterfalls, rivers and streams in the HDRP client (2026-10-31).
//
// WATERFALLS - the cause of the "tall, dark, jagged, stretched spikes": waterfalls are not mirrored actors; they are static level
// meshes inside the DFWorld tile scenes (World/Export placements category "water"; f19_waterfall_01, l23_waterfall_acid_01 ...).
// The world generator (DFWorldGen.ReadMaterials) gives EVERY material whose export row says water=1 the single still-water material
// DF_GaiaWater: HDRP Lit, dark teal (0.06, 0.16, 0.17), no texture, smoothness 0.96, a wave normal map tiled 40x. Lakes / rivers /
// the sea then become Crest water (their renderers are switched off), but the "keep" kind - waterfalls, fountains, tar / acid
// falls - keep drawing with it. On a tall vertical sheet that is a dark mirror with 40x-stretched wave normals: dark jagged spikes.
// The original texture (waterfall_b_001 ...), its two scrolling layers and its translucency were never carried over.
// Fix (no tile rebuild): when a tile scene loads, every enabled renderer slot that has DF_GaiaWater and whose original material
// (MirrorWaterAssets.table, from World/Export materials.csv) uses shaderwaterfall* gets DFMirror/HDRP/Waterfall with that
// texture; the scroll direction is measured on the mesh (water always falls). Waterfalls 3 m and taller also get spray and mist
// at their foot and a Crest foam input in the pool.
//
// RIVERS / STREAMS: the world chat already turns every Darkfall river mesh into Crest water at Darkfall's own height (clip +
// level input from the mesh; DFWorldWater). Here each river whose original shader scrolled (shaderwaterriver*: 0.07 + 0.25 uv/s,
// shaderwaterfall*: 1.0 + 1.47 uv/s) gets a Crest FLOW input built from a copy of its mesh: velocity = that uv speed / the mesh's
// metres per uv, direction = the way the original texture moved (checked against the slope), so Crest's normals and foam drift
// downstream; plus a foam input on the steeper reaches (rapids). Visual only: water heights, clip areas, swimming and all
// gameplay are untouched. Crest's flow simulation is switched on for the world water (zero flow everywhere else, so the sea
// renders the same).
//
// DUNGEONS / CHARACTER CREATOR (2026-11-01): the DFMirrorDungeons scenes (dungeon pages, ZZ_CHARCREATOR) give their water
// slots DF_GaiaWater too; the table also carries their own meshes (DFMirrorWaterSetup reads Tools\out\dungeons), so their
// waterfalls get the same treatment. They have no Crest, so their rivers get the waterfall shader at the original river speeds.
//
// DFMirrorVisuals.ini: hdrp_waterfalls, hdrp_waterfall_mist, hdrp_waterfall_foam, water_river_flow, water_river_flow_strength,
// water_river_foam (all default on / 1). HDRP only (MirrorVisuals.Install adds it when MirrorHd.On).
using System.Collections.Generic;
using System.Reflection;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.SceneManagement;
using WaveHarmonic.Crest;

public class MirrorHdWater : MonoBehaviour
{
    public const string StillWaterMaterial = "DF_GaiaWater";
    public const float MistMinHeight = 3f, FxRange = 240f;
    public const int MaxActiveFx = 12;

    public struct Row { public string tex, shader; }
    static Dictionary<string, Row> table;
    static readonly Dictionary<string, Material> fallMats = new Dictionary<string, Material>();
    static readonly HashSet<int> scanned = new HashSet<int>();
    static readonly List<Material> matScratch = new List<Material>();
    static readonly List<GameObject> rootScratch = new List<GameObject>();
    static readonly List<MeshRenderer> rendScratch = new List<MeshRenderer>();
    static readonly List<int> triScratch = new List<int>();
    static readonly List<Vector3> vScratch = new List<Vector3>();
    static readonly List<Vector2> uvScratch = new List<Vector2>();

    class Fall { public Renderer r; public GameObject fx; public float height; }
    static readonly List<Fall> falls = new List<Fall>();
    static Material sprayMat, mistMat;

    // ---- stats (logs, batch tests)
    public static int WaterfallSlots, WaterfallsWithFx, FlowRivers, FlowFlipped, FoamInputs, SignAgreesWithData, SignDisagrees, UnknownWaterSlots, StillRiverSlots;
    public static float LastRiverSpeed;
    public static readonly List<string> Report = new List<string>();

    static bool WaterfallsOn => MirrorFx.OnOr("hdrp_waterfalls", true);
    static bool MistOn => MirrorFx.OnOr("hdrp_waterfall_mist", true);
    static bool FallFoamOn => MirrorFx.OnOr("hdrp_waterfall_foam", true);
    static bool FlowOn => MirrorFx.OnOr("water_river_flow", true);
    static bool RiverFoamOn => MirrorFx.OnOr("water_river_foam", true);

    public static void ResetAll()
    {
        table = null; fallMats.Clear(); scanned.Clear(); falls.Clear(); Report.Clear();
        WaterfallSlots = WaterfallsWithFx = FlowRivers = FlowFlipped = FoamInputs = SignAgreesWithData = SignDisagrees = UnknownWaterSlots = StillRiverSlots = 0;
        flowReady = false; MirrorWaterAssets.Forget();
    }

    // ------------------------------------------------------------------ lifecycle
    void OnEnable()
    {
        SceneManager.sceneLoaded += OnLoaded;
        SceneManager.sceneUnloaded += OnUnloaded;
        for (int i = 0; i < SceneManager.sceneCount; i++) ScanScene(SceneManager.GetSceneAt(i));
    }
    void OnDisable() { SceneManager.sceneLoaded -= OnLoaded; SceneManager.sceneUnloaded -= OnUnloaded; }
    void OnLoaded(Scene s, LoadSceneMode m)
    {
        int before = WaterfallSlots, rb = FlowRivers;
        ScanScene(s);
        if (WaterfallSlots != before || FlowRivers != rb) Debug.Log($"[DFMirror] water: {s.name}: {WaterfallSlots - before} waterfall slots, {FlowRivers - rb} river flow inputs ({WaterfallSlots} / {FlowRivers} total)");
    }
    void OnUnloaded(Scene s) { scanned.Remove(s.handle); falls.RemoveAll(f => !f.r); }

    float nextCull;
    void Update()
    {
        if (Time.unscaledTime < nextCull) return;
        nextCull = Time.unscaledTime + 0.3f;
        CullFx(Camera.main ? Camera.main.transform.position : Vector3.zero);
    }

    static readonly List<(float d, Fall f)> nearScratch = new List<(float, Fall)>();
    /// <summary>Spray / mist only on the nearest waterfalls within FxRange (public for the batch test).</summary>
    public static int CullFx(Vector3 eye)
    {
        nearScratch.Clear(); bool dead = false;
        foreach (var f in falls)
        {
            if (!f.r || !f.fx) { dead = true; continue; }
            float d = (f.r.bounds.ClosestPoint(eye) - eye).sqrMagnitude;
            if (d < FxRange * FxRange && f.r.enabled && f.r.gameObject.activeInHierarchy) nearScratch.Add((d, f)); else if (f.fx.activeSelf) f.fx.SetActive(false);
        }
        if (dead) falls.RemoveAll(f => !f.r || !f.fx);
        nearScratch.Sort((a, b) => a.d.CompareTo(b.d));
        for (int i = 0; i < nearScratch.Count; i++) { bool on = i < MaxActiveFx; if (nearScratch[i].f.fx.activeSelf != on) nearScratch[i].f.fx.SetActive(on); }
        return Mathf.Min(nearScratch.Count, MaxActiveFx);
    }

    // ------------------------------------------------------------------ table
    public static bool TryRow(string key, out Row row)
    {
        if (table == null)
        {
            table = new Dictionary<string, Row>(System.StringComparer.OrdinalIgnoreCase);
            var a = MirrorWaterAssets.Get();
            if (a && !string.IsNullOrEmpty(a.table))
                foreach (var line in a.table.Split('\n'))
                {
                    var f = line.Trim().Split(' ');
                    if (f.Length >= 3) table[f[0]] = new Row { tex = f[1], shader = f[2].ToLowerInvariant() };
                }
        }
        return table.TryGetValue(key, out row);
    }

    static string StripInstance(string n)
    {
        int p = n.IndexOf(" (", System.StringComparison.Ordinal);
        return p > 0 ? n.Substring(0, p) : n;
    }

    /// <summary>Original material row for a renderer's slot (mesh name, then the prefab instance name).</summary>
    static bool RowFor(Renderer r, Mesh mesh, int slot, out Row row)
    {
        string suffix = "_m" + slot;
        if (mesh && TryRow(mesh.name + suffix, out row)) return true;
        return TryRow(StripInstance(r.gameObject.name) + suffix, out row);
    }

    public static bool IsWaterfallShader(string s) => !string.IsNullOrEmpty(s) && s.StartsWith("shaderwaterfall");
    public static bool IsRiverShader(string s) => !string.IsNullOrEmpty(s) && s.StartsWith("shaderwaterriver");
    public static float ScrollOf(string shader) => IsWaterfallShader(shader) ? 1.2f : shader != null && shader.StartsWith("shaderwaterriver") ? 0.16f : 0f;   // mean of the two layers (uv/s)

    // ------------------------------------------------------------------ scan
    /// <summary>Fix one loaded scene once (tile scenes; anything else has no DF_GaiaWater / DFWaterBody and costs one pass).</summary>
    public static void ScanScene(Scene s)
    {
        if (!s.isLoaded || !scanned.Add(s.handle)) return;
        if (!MirrorHd.On) return;
        s.GetRootGameObjects(rootScratch);
        foreach (var go in rootScratch)
        {
            if (!go) continue;
            // dungeon pages / the character creator (DFMirrorDungeons): no Crest there, so their river meshes still draw with
            // DF_GaiaWater; they get the scrolling water shader at the original river speed instead of a Crest flow input
            bool noCrest = IsDungeonOrCreatorRoot(go);
            if (WaterfallsOn)
            {
                go.GetComponentsInChildren(true, rendScratch);
                foreach (var r in rendScratch) FixRenderer(r, noCrest && FlowOn);
            }
            if (FlowOn || RiverFoamOn)
                foreach (var wb in go.GetComponentsInChildren<DFWaterBody>(true))
                    if (wb.kind == DFWaterBody.Kind.River) AddRiver(wb);
        }
    }

    /// <summary>Root of a DFMirrorDungeons scene (a dungeon page or ZZ_CHARCREATOR).</summary>
    public static bool IsDungeonOrCreatorRoot(GameObject go) =>
        go && (go.name.StartsWith("DFMirror dungeon ", System.StringComparison.Ordinal) || go.name.StartsWith("DFMirror creator ", System.StringComparison.Ordinal));

    static void FixRenderer(MeshRenderer r, bool stillRivers)
    {
        if (!r || !r.enabled) return;   // Crest-drawn bodies have their renderer off
        r.GetSharedMaterials(matScratch);
        bool any = false; int fallSlot = -1;
        var mf = r.GetComponent<MeshFilter>(); var mesh = mf ? mf.sharedMesh : null;
        for (int i = 0; i < matScratch.Count; i++)
        {
            var m = matScratch[i];
            if (!m || m.name != StillWaterMaterial) continue;
            if (!RowFor(r, mesh, i, out var row)) { UnknownWaterSlots++; continue; }
            int sub = r.isPartOfStaticBatch ? r.subMeshStartIndex + i : i;
            if (stillRivers && IsRiverShader(row.shader))
            {
                var rm = RiverMaterial(row.tex, FlowSign(r, mesh, sub, out _));
                if (!rm) continue;
                matScratch[i] = rm; any = true; StillRiverSlots++;
                if (Report.Count < 400) Report.Add($"river (no Crest) {r.name} slot {i} tex {row.tex}");
                continue;
            }
            if (!IsWaterfallShader(row.shader)) { UnknownWaterSlots++; continue; }
            float sign = FlowSign(r, mesh, sub, out bool known);
            if (known) { if (sign > 0) SignAgreesWithData++; else SignDisagrees++; }
            var fm = FallMaterial(row.tex, sign);
            if (!fm) continue;
            matScratch[i] = fm; any = true; fallSlot = sub; WaterfallSlots++;
            if (Report.Count < 400) Report.Add($"waterfall {r.name} slot {i} tex {row.tex} sign {(sign > 0 ? "+" : "-")}{(known ? "" : " (default)")}");
        }
        if (!any) return;
        r.sharedMaterials = matScratch.ToArray();
        r.shadowCastingMode = ShadowCastingMode.Off;
        if (fallSlot >= 0 && mesh) AddFallFx(r, mesh, fallSlot);
    }

    /// <summary>+1 when the water must move towards decreasing v (v grows upwards on the sheet: the data's convention - the
    /// original v - frac(t) with the exporter's v flip), -1 when the mesh is mapped the other way round.</summary>
    static float FlowSign(Renderer r, Mesh mesh, int sub, out bool known)
    {
        known = false;
        if (!mesh || !mesh.isReadable || sub >= mesh.subMeshCount) return 1;
        mesh.GetVertices(vScratch); mesh.GetUVs(0, uvScratch); mesh.GetTriangles(triScratch, sub);
        if (uvScratch.Count != vScratch.Count || triScratch.Count == 0) return 1;
        var M = r.isPartOfStaticBatch ? Matrix4x4.identity : r.transform.localToWorldMatrix;
        double sy = 0, sv = 0, syy = 0, syv = 0; int n = 0;
        foreach (var t in triScratch)
        {
            double y = M.MultiplyPoint3x4(vScratch[t]).y, v = uvScratch[t].y;
            sy += y; sv += v; syy += y * y; syv += y * v; n++;
        }
        double vy = syy - sy * sy / n, cyv = syv - sy * sv / n;
        if (vy < 1e-6 || System.Math.Abs(cyv) < 1e-9) return 1;
        known = true;
        return cyv > 0 ? 1 : -1;
    }

    static Material FallMaterial(string texFile, float sign)
    {
        string key = texFile + (sign > 0 ? "+" : "-");
        if (fallMats.TryGetValue(key, out var m)) return m;
        var a = MirrorWaterAssets.Get();
        var tex = a ? a.Texture(texFile) : null;
        Shader sh = a && a.waterfall ? a.waterfall.shader : Shader.Find("DFMirror/HDRP/Waterfall");
        if (!sh || !tex) { Debug.LogWarning($"[DFMirror] water: waterfall {(sh ? "texture " + texFile : "shader")} missing (Resources/DFMirrorWaterAssets: run DFMirrorWaterSetup.Setup)"); fallMats[key] = null; return null; }
        m = a && a.waterfall ? new Material(a.waterfall) : new Material(sh);
        m.name = "dfm waterfall " + key;
        m.SetTexture("_MainTex", tex);
        m.SetFloat("_FlowSign", sign);
        string t = texFile.ToLowerInvariant();
        // tar falls: thick and dark (the texture is), acid: a touch of self glow so the green reads at night like the original's
        if (t.Contains("tar")) { m.SetFloat("_Opacity", 1f); m.SetFloat("_Foam", 0.08f); m.SetFloat("_Reflect", 0.25f); }
        else if (t.Contains("acid")) { m.SetFloat("_Foam", 0.2f); }
        else if (t.Contains("fountain")) { m.SetFloat("_SoftFade", 0.15f); }
        m.renderQueue = (int)RenderQueue.Transparent;
        fallMats[key] = m;
        return m;
    }

    /// <summary>A river / stream with no Crest under it (dungeons, the creator): the waterfall shader at the original
    /// shaderwaterriver speeds (two layers 0.07 / 0.25 uv/s along v), less white water, a little more sheen, opaque-ish.</summary>
    static Material RiverMaterial(string texFile, float sign)
    {
        string key = "river " + texFile + (sign > 0 ? "+" : "-");
        if (fallMats.TryGetValue(key, out var m)) return m;
        var fm = FallMaterial(texFile, sign);
        if (!fm) { fallMats[key] = null; return null; }
        m = new Material(fm) { name = "dfm river " + texFile + (sign > 0 ? "+" : "-") };
        m.SetVector("_Speed", new Vector4(0.07f, 0.25f, 0.3f, 0));
        m.SetFloat("_Foam", 0.08f); m.SetFloat("_Opacity", 0.95f); m.SetFloat("_Reflect", 0.3f); m.SetFloat("_SoftFade", 0.4f);
        fallMats[key] = m;
        return m;
    }

    // ------------------------------------------------------------------ spray / mist / pool foam
    static void AddFallFx(Renderer r, Mesh mesh, int sub)
    {
        if (!mesh.isReadable) return;
        mesh.GetVertices(vScratch); mesh.GetTriangles(triScratch, sub);
        if (triScratch.Count == 0) return;
        var M = r.isPartOfStaticBatch ? Matrix4x4.identity : r.transform.localToWorldMatrix;
        float y0 = float.MaxValue, y1 = float.MinValue;
        foreach (var t in triScratch) { float y = M.MultiplyPoint3x4(vScratch[t]).y; y0 = Mathf.Min(y0, y); y1 = Mathf.Max(y1, y); }
        float h = y1 - y0;
        if (h < MistMinHeight) return;
        float band = Mathf.Max(1.2f, h * 0.12f);
        Vector3 lo = new Vector3(float.MaxValue, 0, float.MaxValue), hi = new Vector3(float.MinValue, 0, float.MinValue); int nb = 0;
        foreach (var t in triScratch)
        {
            var p = M.MultiplyPoint3x4(vScratch[t]); if (p.y > y0 + band) continue;
            lo = Vector3.Min(lo, p); hi = Vector3.Max(hi, p); nb++;
        }
        if (nb == 0) return;
        var basePos = new Vector3((lo.x + hi.x) * 0.5f, y0, (lo.z + hi.z) * 0.5f);
        var size = new Vector3(Mathf.Max(1f, hi.x - lo.x), 0.6f, Mathf.Max(1f, hi.z - lo.z));
        float width = Mathf.Max(size.x, size.z);

        var fx = new GameObject("DFMirror waterfall fx");
        fx.transform.SetParent(r.transform, false);
        fx.transform.position = basePos; fx.transform.rotation = Quaternion.identity;
        if (MistOn) { Spray(fx.transform, size, width, h); Mist(fx.transform, size, width, h); }
        if (FallFoamOn) PoolFoam(fx.transform, width);
        fx.SetActive(false);   // CullFx turns the nearest on
        falls.Add(new Fall { r = r, fx = fx, height = h });
        WaterfallsWithFx++;
    }

    static void EnsureParticleMats()
    {
        if (sprayMat && mistMat) return;
        var refs = MirrorVisualAssets.Get();
        if (!refs || !refs.particleAlpha) return;
        sprayMat = MirrorFx.Mat(refs.particleAlpha, "dfm waterfall spray", MirrorFxTextures.Puff, 0.4f);
        mistMat = MirrorFx.Mat(refs.particleAlpha, "dfm waterfall mist", MirrorFxTextures.Puff, 2.5f);
    }

    static ParticleSystem NewSystem(Transform parent, string name, Material mat)
    {
        var go = new GameObject(name); go.transform.SetParent(parent, false);
        var ps = go.AddComponent<ParticleSystem>(); ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = ps.main; main.loop = true; main.playOnAwake = true; main.simulationSpace = ParticleSystemSimulationSpace.Local;   // local: rides along on the 1024 m re-centres
        main.startRotation = new ParticleSystem.MinMaxCurve(0, Mathf.PI * 2); main.cullingMode = ParticleSystemCullingMode.Pause;
        var rr = go.GetComponent<ParticleSystemRenderer>();
        rr.sharedMaterial = mat; rr.shadowCastingMode = ShadowCastingMode.Off; rr.receiveShadows = false;
        rr.lightProbeUsage = LightProbeUsage.Off; rr.reflectionProbeUsage = ReflectionProbeUsage.Off; rr.renderMode = ParticleSystemRenderMode.Billboard;
        return ps;
    }

    static Gradient Fade(float a0, float peakAt, float a1)
    {
        var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) },
                  new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(a0, peakAt), new GradientAlphaKey(a1, 0.6f), new GradientAlphaKey(0, 1) });
        return g;
    }

    // white spray thrown up and out where the water hits the pool
    static void Spray(Transform parent, Vector3 size, float width, float h)
    {
        EnsureParticleMats(); if (!sprayMat) return;
        var ps = NewSystem(parent, "spray", sprayMat);
        var main = ps.main;
        float k = Mathf.Clamp(Mathf.Sqrt(h / 10f), 0.6f, 2.2f);
        main.startLifetime = new ParticleSystem.MinMaxCurve(0.9f, 1.8f);
        main.startSpeed = new ParticleSystem.MinMaxCurve(1.5f * k, 4.5f * k);
        main.startSize = new ParticleSystem.MinMaxCurve(0.6f * k, 1.6f * k);
        main.startColor = new Color(0.92f, 0.95f, 0.97f, 0.42f);
        main.gravityModifier = 0.45f;
        main.maxParticles = 220;
        var sh = ps.shape; sh.enabled = true; sh.shapeType = ParticleSystemShapeType.Box; sh.scale = size;
        sh.rotation = Vector3.zero; sh.randomDirectionAmount = 0.55f;
        var em = ps.emission; em.rateOverTime = Mathf.Clamp(width * k * 7f, 12f, 150f);
        var vel = ps.velocityOverLifetime; vel.enabled = true; vel.space = ParticleSystemSimulationSpace.World; vel.y = new ParticleSystem.MinMaxCurve(1.2f * k, 2.6f * k); vel.x = 0; vel.z = 0;
        var sz = ps.sizeOverLifetime; sz.enabled = true; sz.size = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.Linear(0, 0.7f, 1, 2.2f));
        var col = ps.colorOverLifetime; col.enabled = true; col.color = Fade(1f, 0.1f, 0.55f);
        var rot = ps.rotationOverLifetime; rot.enabled = true; rot.z = new ParticleSystem.MinMaxCurve(-0.8f, 0.8f);
        ps.GetComponent<ParticleSystemRenderer>().maxParticleSize = 1.5f;
    }

    // a slow cloud of fine mist rolling off the pool and drifting up the face
    static void Mist(Transform parent, Vector3 size, float width, float h)
    {
        EnsureParticleMats(); if (!mistMat) return;
        var ps = NewSystem(parent, "mist", mistMat);
        var main = ps.main;
        float k = Mathf.Clamp(Mathf.Sqrt(h / 10f), 0.6f, 2.5f);
        main.startLifetime = new ParticleSystem.MinMaxCurve(4f, 7.5f);
        main.startSpeed = new ParticleSystem.MinMaxCurve(0.3f, 1.2f);
        main.startSize = new ParticleSystem.MinMaxCurve(2.5f * k, 5f * k);
        main.startColor = new Color(0.9f, 0.93f, 0.95f, 0.2f);
        main.gravityModifier = -0.02f;
        main.maxParticles = 120;
        var sh = ps.shape; sh.enabled = true; sh.shapeType = ParticleSystemShapeType.Box; sh.scale = size + new Vector3(2, 0.5f, 2); sh.randomDirectionAmount = 1f;
        var em = ps.emission; em.rateOverTime = Mathf.Clamp(width * k * 0.9f, 3f, 22f);
        var sz = ps.sizeOverLifetime; sz.enabled = true; sz.size = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.Linear(0, 0.6f, 1, 2.6f));
        var col = ps.colorOverLifetime; col.enabled = true; col.color = Fade(1f, 0.2f, 0.6f);
        var n = ps.noise; n.enabled = true; n.strength = 0.5f; n.frequency = 0.25f; n.scrollSpeed = 0.2f; n.quality = ParticleSystemNoiseQuality.Low;
        var rot = ps.rotationOverLifetime; rot.enabled = true; rot.z = new ParticleSystem.MinMaxCurve(-0.15f, 0.15f);
        ps.GetComponent<ParticleSystemRenderer>().maxParticleSize = 3f;
    }

    // Crest foam in the pool under the fall (white churn that drifts off with the flow); Crest shows it only where water is
    static void PoolFoam(Transform parent, float width)
    {
        var a = MirrorWaterAssets.Get(); if (!a || !a.foam) return;
        const int seg = 20; float rad = width * 0.6f + 2.5f;
        var v = new Vector3[seg + 1]; var c = new Color[seg + 1]; var tri = new int[seg * 3];
        v[0] = Vector3.zero; c[0] = new Color(1, 0, 0, 1);
        for (int i = 0; i < seg; i++)
        {
            float ang = i * Mathf.PI * 2 / seg; v[i + 1] = new Vector3(Mathf.Cos(ang) * rad, 0, Mathf.Sin(ang) * rad); c[i + 1] = new Color(0, 0, 0, 1);
            tri[i * 3] = 0; tri[i * 3 + 1] = 1 + (i + 1) % seg; tri[i * 3 + 2] = 1 + i;
        }
        var mesh = new Mesh { name = "dfm waterfall pool foam", vertices = v, colors = c, triangles = tri };
        mesh.RecalculateBounds();
        var go = new GameObject("pool foam (Crest)"); go.SetActive(false); go.transform.SetParent(parent, false);
        var mat = new Material(a.foam) { name = "dfm waterfall foam" }; mat.SetFloat("_Crest_Strength", 6f);
        if (AddRendererInput<FoamLodInput>(go, mesh, mat)) FoamInputs++;
        go.SetActive(true);
    }

    // ------------------------------------------------------------------ rivers
    static bool flowReady;
    /// <summary>Crest's flow simulation on the world water (and the water material's flow variant, as an instance, so the asset
    /// material is never changed). Zero flow outside the river inputs: the sea renders as before.</summary>
    public static bool EnsureFlowSim()
    {
        if (flowReady) return true;
        var w = MirrorCrestWater.Water ? MirrorCrestWater.Water : FindFirstObjectByType<WaterRenderer>();
        if (!w) return false;
        if (!w.FlowLod.Enabled) w.FlowLod.Enabled = true;
        var m = w.Material;
        if (m && !m.IsKeywordEnabled("_CREST_FLOW_LOD"))
        {
            var inst = new Material(m) { name = m.name + " (river flow)" };
            inst.EnableKeyword("_CREST_FLOW_LOD"); if (inst.HasProperty("_CREST_FLOW_LOD")) inst.SetFloat("_CREST_FLOW_LOD", 1);
            w.Material = inst;
        }
        flowReady = true;
        Debug.Log($"[DFMirror] water: Crest flow simulation on ({w.name}), river flow inputs: {FlowRivers}");
        return true;
    }

    static void AddRiver(DFWaterBody wb)
    {
        var body = wb.transform.parent; if (!body) return;
        var mf = body.GetComponent<MeshFilter>(); var mesh = mf ? mf.sharedMesh : null;
        if (!mesh || !mesh.isReadable) return;
        Transform named = body; while (named.parent && named.parent.name != "Water") named = named.parent;
        string shader = null;
        if (TryRow(mesh.name + "_m0", out var row) || TryRow(StripInstance(named.name) + "_m0", out row)) shader = row.shader;
        float uvRate = ScrollOf(shader);
        var flowMesh = BuildFlowMesh(body, mesh, uvRate, out float speed, out bool flipped, out float foamy, out float uphill);
        if (!flowMesh) return;
        var a = MirrorWaterAssets.Get(); if (!a) return;
        if (FlowOn && uvRate > 0 && a.riverFlow && speed > 0.05f)
        {
            var go = new GameObject("DFMirror river flow (Crest)"); go.SetActive(false); go.transform.SetParent(body, false);
            var mat = new Material(a.riverFlow) { name = "dfm river flow" };
            mat.SetFloat("_Crest_Strength", Mathf.Clamp(MirrorVisualSettings.Float("water_river_flow_strength", 1f), 0f, 3f));
            if (AddRendererInput<FlowLodInput>(go, flowMesh, mat)) { FlowRivers++; if (flipped) FlowFlipped++; LastRiverSpeed = speed; }
            go.SetActive(true);
            if (Application.isPlaying) EnsureFlowSim();
        }
        if (RiverFoamOn && a.foam && foamy > 0.02f)
        {
            var go = new GameObject("DFMirror river foam (Crest)"); go.SetActive(false); go.transform.SetParent(body, false);
            var mat = new Material(a.foam) { name = "dfm river foam" }; mat.SetFloat("_Crest_Strength", 2.5f);
            if (AddRendererInput<FoamLodInput>(go, flowMesh, mat)) FoamInputs++;
            go.SetActive(true);
        }
        if (Report.Count < 400) Report.Add($"river {named.name} ({mesh.name}) shader {shader ?? "?"} uv/s {uvRate:0.##} speed {speed:0.00} m/s uphill {uphill:0.00}{(flipped ? " FLIPPED (slope)" : "")} foamy {foamy:0.00}");
    }

    /// <summary>Copy of a river mesh with uv1 = horizontal flow (world x / z, m/s) and colour = (foam, 0, 0, feather): direction
    /// from the uv layout (the original texture moved towards decreasing v), speed = uv/s over the metres per uv, flipped as a
    /// whole when it runs clearly uphill. Body-local positions (the input sits on the river's own transform).</summary>
    public static Mesh BuildFlowMesh(Transform body, Mesh src, float uvRate, out float meanSpeed, out bool flipped, out float foamy, out float uphill)
    {
        meanSpeed = 0; flipped = false; foamy = 0; uphill = 0;
        var v = src.vertices; var uv = src.uv; var tri = src.triangles;
        if (v.Length == 0 || uv.Length != v.Length || tri.Length < 3) return null;
        var M = body.localToWorldMatrix;
        var w = new Vector3[v.Length]; for (int i = 0; i < v.Length; i++) w[i] = M.MultiplyVector(v[i]);   // translation does not matter for gradients
        var flow = new Vector2[v.Length]; var wsum = new float[v.Length]; var foam = new float[v.Length];
        double up = 0, slopeArea = 0, area = 0, spd = 0;
        for (int t = 0; t + 2 < tri.Length; t += 3)
        {
            int i0 = tri[t], i1 = tri[t + 1], i2 = tri[t + 2];
            Vector3 e1 = w[i1] - w[i0], e2 = w[i2] - w[i0];
            float det = e1.x * e2.z - e1.z * e2.x; if (Mathf.Abs(det) < 1e-5f) continue;
            float dv1 = uv[i1].y - uv[i0].y, dv2 = uv[i2].y - uv[i0].y;
            var gv = new Vector2((dv1 * e2.z - dv2 * e1.z) / det, (e1.x * dv2 - e2.x * dv1) / det);   // dv/dx, dv/dz
            float dy1 = e1.y, dy2 = e2.y;
            var gy = new Vector2((dy1 * e2.z - dy2 * e1.z) / det, (e1.x * dy2 - e2.x * dy1) / det);   // surface slope
            float a = Mathf.Abs(det) * 0.5f; area += a;
            float gl = gv.magnitude;
            Vector2 f = Vector2.zero;
            if (gl > 1e-5f && uvRate > 0) { float s = Mathf.Clamp(uvRate / gl, 0f, 6f); f = -gv / gl * s; spd += s * a; }
            float slope = gy.magnitude;
            up += Vector2.Dot(f.normalized, gy) * a; slopeArea += slope * a;   // up / slopeArea = -1 (all downhill) .. 1 (all uphill)
            float fo = Mathf.Clamp01((slope - 0.04f) / 0.12f);
            flow[i0] += f * a; wsum[i0] += a; foam[i0] += fo * a;
            flow[i1] += f * a; wsum[i1] += a; foam[i1] += fo * a;
            flow[i2] += f * a; wsum[i2] += a; foam[i2] += fo * a;
        }
        if (area <= 0) return null;
        meanSpeed = (float)(spd / area);
        // the original moved the texture downstream; if the measured direction climbs a clearly sloped river, the mesh is mapped
        // the other way round: flip it
        uphill = slopeArea > 0 ? (float)(up / slopeArea) : 0;
        if (slopeArea / area > 0.01 && uphill > 0.2f) flipped = true;
        // no bank feather: many rivers are strips one quad wide (every vertex on the border), and the flow area is exactly the
        // clip area Crest draws water in anyway
        var cols = new Color[v.Length]; double fsum = 0;
        for (int i = 0; i < v.Length; i++)
        {
            if (wsum[i] > 0) { flow[i] /= wsum[i]; foam[i] /= wsum[i]; }
            if (flipped) flow[i] = -flow[i];
            cols[i] = new Color(foam[i], 0, 0, 1);
            fsum += foam[i];
        }
        foamy = (float)(fsum / v.Length);
        var m = new Mesh { name = src.name + " (dfm flow)", indexFormat = src.indexFormat };
        m.vertices = v; m.triangles = tri; m.SetUVs(1, flow); m.colors = cols;
        m.bounds = src.bounds;
        return m;
    }

    // ------------------------------------------------------------------ Crest input in Renderer mode, made at runtime
    // (LodInput.ChangeMode is editor-only in Crest 5.9; the serialized fields it sets are filled the same way here)
    static readonly BindingFlags NP = BindingFlags.Instance | BindingFlags.NonPublic | BindingFlags.Public;
    public static bool AddRendererInput<T>(GameObject go, Mesh mesh, Material mat) where T : LodInput
    {
        try
        {
            go.AddComponent<MeshFilter>().sharedMesh = mesh;
            var mr = go.AddComponent<MeshRenderer>(); mr.sharedMaterial = mat;
            mr.shadowCastingMode = ShadowCastingMode.Off; mr.receiveShadows = false; mr.lightProbeUsage = LightProbeUsage.Off; mr.reflectionProbeUsage = ReflectionProbeUsage.Off;
            mr.forceRenderingOff = true;   // only Crest draws it (into its data)
            var input = go.AddComponent<T>();
            LodInputData data = typeof(T) == typeof(FlowLodInput) ? new FlowRendererLodInputData() : typeof(T) == typeof(FoamLodInput) ? new FoamRendererLodInputData() : null;
            if (data == null) return false;
            typeof(LodInputData).GetField("_Input", NP).SetValue(data, input);
            typeof(RendererLodInputData).GetField("_Renderer", NP).SetValue(data, mr);
            typeof(LodInput).GetField("_Mode", NP).SetValue(input, LodInputMode.Renderer);
            typeof(LodInput).GetField("_Data", NP).SetValue(input, data);
            return true;
        }
        catch (System.Exception e) { Debug.LogWarning("[DFMirror] water: Crest input " + typeof(T).Name + ": " + e.Message); return false; }
    }
}
