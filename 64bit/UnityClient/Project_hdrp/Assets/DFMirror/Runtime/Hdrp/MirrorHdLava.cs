// Lava in the HDRP client (2026-11-02, owner: "missing lava is also true in the game + the lava we do have is unanimated").
//
// WHY: Darkfall's lava lakes, rivers and pools are static level meshes (World/Export placements category "water" / "prop":
// v13_lava_lake_01, q11_lava_river_02, lava_plain_150x150 ...; dungeon pages: lava_plain_01..07, v26_lava_stream_02, the lava
// slot of central_dungeon_big_chamber_03; the creator's lava river) drawn by the original LavaShader.teq / LavaShaderSoft.teq:
// lava.png / lava_02.png self-lit, two scrolling layers, nrand noise distortion, a pulse. All of them ARE in the HDRP tile and
// dungeon scenes, but the world generator gave them URP Lit with a dark brown base colour (0.5, 0.2, 0.08) and an emission the
// URP->HDRP conversion dropped (_EMISSION was off on the converted assets: _EmissiveColor 0), and the dungeon copies (HDLit)
// have _EMISSION off too. So lava drew as dark brown, unlit, motionless mud - at night or in a dungeon simply "not there".
//
// FIX (no tile rebuild): when a tile / dungeon / creator scene loads, every enabled renderer slot whose albedo texture is the
// original lava.png / lava_02.png gets DFMirror/HDRP/Lava (drifting basalt crust, glowing cracks, molten pools, the original
// texture as detail; flow measured on the mesh: rivers run downhill, lakes churn slowly). Plus, per lava body:
//   * light: anchor points ~14 m apart on the surface; the lava_light_count nearest within 160 m get a pooled, shadowless,
//     flickering orange point light (MirrorHd.PointLightCandela: outdoor URP scale, physical candela underground);
//   * embers and heat shimmer (low smoke optional: lava_smoke) (DFMirror/HDRP/LavaHeat: distortion only) on the 8 nearest bodies within 260 m.
// Visual only: collision, lava damage and every server rule are untouched.
// DFMirrorVisuals.ini: hdrp_lava, lava_glow, lava_lights, lava_light_count, lava_light_intensity, lava_fx.
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.SceneManagement;

public class MirrorHdLava : MonoBehaviour
{
    public const float LightRange = 18f, LightDistance = 160f, AnchorSpacing = 14f, FxRange = 260f;
    public const int MaxActiveFx = 8, MaxAnchorsPerBody = 48;

    // runtime only (not serializable): identical layout in editor and player
    class Body
    {
        public Renderer r; public Transform root; public Vector3 centerLocal; public Vector3 sizeLocal; public float area;
        public bool river; public GameObject fx; public float phase;
        public MeshRenderer mr; public Material mat; public bool meshShape;
    }
    struct Anchor { public Body b; public Vector3 local; public float phase; }

    static readonly List<Body> bodies = new List<Body>();
    static readonly List<Anchor> anchors = new List<Anchor>();
    static readonly HashSet<int> scanned = new HashSet<int>();
    static readonly Dictionary<Texture, Material> baseMats = new Dictionary<Texture, Material>();
    static readonly List<Material> matScratch = new List<Material>();
    static readonly List<GameObject> rootScratch = new List<GameObject>();
    static readonly List<MeshRenderer> rendScratch = new List<MeshRenderer>();
    static readonly List<int> triScratch = new List<int>();
    static readonly List<Vector3> vScratch = new List<Vector3>();
    static Material emberMat, smokeMat, heatMat;

    // ---- stats (logs, batch tests)
    public static int LavaSlots, LavaBodies, RiverBodies, Anchors, LightsLit, FxActive;
    public static readonly List<string> Report = new List<string>();

    static bool LavaOn => MirrorFx.OnOr("hdrp_lava", true);
    static bool LightsOn => MirrorFx.OnOr("lava_lights", true);
    static bool FxOn => MirrorFx.OnOr("lava_fx", true);
    // own smoke off by default: the original volcano / lava smoke plumes (MirrorPlacedEffects) already stand over the craters,
    // and a low smoke layer over every body read as black blots in the test frames
    static bool SmokeOn => MirrorFx.OnOr("lava_smoke", false);
    static bool RocksOn => MirrorFx.OnOr("lava_rocks", true);
    public static int Rocks;
    static float Glow => Mathf.Clamp(MirrorVisualSettings.Float("lava_glow", 1f), 0.25f, 3f);

    public static void ResetAll()
    {
        bodies.Clear(); anchors.Clear(); scanned.Clear(); baseMats.Clear(); Report.Clear();
        LavaSlots = LavaBodies = RiverBodies = Anchors = LightsLit = FxActive = 0;
    }

    /// <summary>The original lava textures (lava.png, lava_02.png).</summary>
    public static bool IsLavaTexture(Texture t)
    {
        if (!t) return false;
        var n = t.name;
        return string.Equals(n, "lava", System.StringComparison.OrdinalIgnoreCase) || string.Equals(n, "lava_02", System.StringComparison.OrdinalIgnoreCase);
    }
    static Texture AlbedoOf(Material m)
    {
        if (!m) return null;
        if (m.HasProperty("_BaseColorMap") && m.GetTexture("_BaseColorMap")) return m.GetTexture("_BaseColorMap");
        if (m.HasProperty("_BaseMap") && m.GetTexture("_BaseMap")) return m.GetTexture("_BaseMap");
        if (m.HasProperty("_MainTex")) return m.GetTexture("_MainTex");
        return null;
    }

    // ------------------------------------------------------------------ lifecycle
    void OnEnable()
    {
        SceneManager.sceneLoaded += OnLoaded;
        SceneManager.sceneUnloaded += OnUnloaded;
        for (int i = 0; i < SceneManager.sceneCount; i++) ScanScene(SceneManager.GetSceneAt(i));
    }
    void OnDisable()
    {
        SceneManager.sceneLoaded -= OnLoaded; SceneManager.sceneUnloaded -= OnUnloaded;
        foreach (var l in pool) if (l) l.enabled = false;
    }
    void OnLoaded(Scene s, LoadSceneMode m)
    {
        int before = LavaSlots;
        ScanScene(s);
        if (LavaSlots != before) Debug.Log($"[DFMirror] lava: {s.name}: {LavaSlots - before} lava slots ({LavaBodies} bodies, {Anchors} light anchors total)");
    }
    void OnUnloaded(Scene s)
    {
        scanned.Remove(s.handle);
        bodies.RemoveAll(b => !b.r);
        anchors.RemoveAll(a => a.b == null || !a.b.r);
    }

    /// <summary>Root of a scene that holds Darkfall level meshes (a DFWorld tile / area, a dungeon page, the creator).</summary>
    static bool IsLevelRoot(GameObject go) =>
        go && (go.name.StartsWith("DFWorld_", System.StringComparison.Ordinal) || MirrorHdWater.IsDungeonOrCreatorRoot(go));

    public static void ScanScene(Scene s)
    {
        if (!s.isLoaded || !scanned.Add(s.handle)) return;
        if (!MirrorHd.On || !LavaOn) return;
        s.GetRootGameObjects(rootScratch);
        foreach (var go in rootScratch)
        {
            if (!IsLevelRoot(go)) continue;
            go.GetComponentsInChildren(true, rendScratch);
            foreach (var r in rendScratch) FixRenderer(r);
        }
    }

    static void FixRenderer(MeshRenderer r)
    {
        if (!r || !r.enabled) return;
        r.GetSharedMaterials(matScratch);
        var mf = r.GetComponent<MeshFilter>(); var mesh = mf ? mf.sharedMesh : null;
        Body body = null; bool any = false;
        for (int i = 0; i < matScratch.Count; i++)
        {
            var m = matScratch[i];
            var tex = AlbedoOf(m);
            if (!IsLavaTexture(tex)) continue;
            if (body == null) body = Measure(r, mesh, i);
            var lm = LavaMaterial(tex, body);
            if (!lm) continue;
            matScratch[i] = lm; any = true; LavaSlots++; body.mat = lm;
            if (Report.Count < 300) Report.Add($"lava {r.name} slot {i} tex {tex.name} {(body.river ? "river" : "lake")} area {body.area:F0} m2 flow ({lm.GetVector("_Flow").x:F2}, {lm.GetVector("_Flow").y:F2})");
        }
        if (!any) return;
        r.sharedMaterials = matScratch.ToArray();
        r.shadowCastingMode = ShadowCastingMode.Off;
        bodies.Add(body); LavaBodies++; if (body.river) RiverBodies++;
        if (FxOn) AddFx(body);
    }

    // ------------------------------------------------------------------ measure: flow, area, light anchors
    static Vector2 lastFlow; static float lastChurn;
    static Body Measure(MeshRenderer r, Mesh mesh, int slot)
    {
        var root = r.transform.root;
        var b = new Body { r = r, mr = r, root = root, phase = Random.value * 100f };
        b.meshShape = mesh && mesh.isReadable && !r.isPartOfStaticBatch;
        var wb = r.bounds;
        b.centerLocal = root.InverseTransformPoint(wb.center); b.sizeLocal = wb.size;
        lastFlow = Vector2.zero; lastChurn = 1f;
        int sub = r.isPartOfStaticBatch ? r.subMeshStartIndex + slot : slot;
        if (!mesh || !mesh.isReadable || sub >= mesh.subMeshCount)
        {
            b.area = wb.size.x * wb.size.z;
            AddAnchorsFromBounds(b, wb);
            DriftFor(b, r.name, Vector2.zero); return b;
        }
        mesh.GetVertices(vScratch); mesh.GetTriangles(triScratch, sub);
        var M = r.isPartOfStaticBatch ? Matrix4x4.identity : r.transform.localToWorldMatrix;
        // least squares y = a x + b z + c over the triangle corners (root space), and the area / anchors
        double sx = 0, sz = 0, sy = 0, sxx = 0, szz = 0, sxz = 0, sxy = 0, szy = 0; int n = 0; float area = 0;
        var cells = new HashSet<long>(); Vector3 lo = new Vector3(float.MaxValue, float.MaxValue, float.MaxValue), hi = -lo;
        for (int t = 0; t + 2 < triScratch.Count; t += 3)
        {
            var p0 = root.InverseTransformPoint(M.MultiplyPoint3x4(vScratch[triScratch[t]]));
            var p1 = root.InverseTransformPoint(M.MultiplyPoint3x4(vScratch[triScratch[t + 1]]));
            var p2 = root.InverseTransformPoint(M.MultiplyPoint3x4(vScratch[triScratch[t + 2]]));
            float a = Vector3.Cross(p1 - p0, p2 - p0).magnitude * 0.5f; area += a;
            foreach (var p in new[] { p0, p1, p2 })
            {
                sx += p.x; sz += p.z; sy += p.y; sxx += p.x * p.x; szz += p.z * p.z; sxz += p.x * p.z; sxy += p.x * p.y; szy += p.z * p.y; n++;
                lo = Vector3.Min(lo, p); hi = Vector3.Max(hi, p);
            }
            var c = (p0 + p1 + p2) / 3f;
            long key = ((long)Mathf.FloorToInt(c.x / AnchorSpacing) << 32) ^ (uint)Mathf.FloorToInt(c.z / AnchorSpacing);
            if (a > 0.5f && cells.Add(key) && cells.Count <= MaxAnchorsPerBody)
                anchors.Add(new Anchor { b = b, local = c + Vector3.up * 2.5f, phase = Random.value * 50f });
        }
        b.area = area; Anchors = anchors.Count;
        if (n > 0) { b.centerLocal = (lo + hi) * 0.5f; b.sizeLocal = hi - lo; }
        Vector2 grad = Vector2.zero;
        if (n >= 3)
        {
            // normal equations for (a, b) with the mean removed
            double mx = sx / n, mz = sz / n, my = sy / n;
            double cxx = sxx / n - mx * mx, czz = szz / n - mz * mz, cxz = sxz / n - mx * mz, cxy = sxy / n - mx * my, czy = szy / n - mz * my;
            double det = cxx * czz - cxz * cxz;
            if (System.Math.Abs(det) > 1e-6) grad = new Vector2((float)((cxy * czz - czy * cxz) / det), (float)((czy * cxx - cxy * cxz) / det));
        }
        DriftFor(b, r.name, grad);
        if (RocksOn) Shore(b, M, root);
        return b;
    }

    static void AddAnchorsFromBounds(Body b, Bounds wb)
    {
        int nx = Mathf.Clamp(Mathf.CeilToInt(wb.size.x / AnchorSpacing), 1, 7), nz = Mathf.Clamp(Mathf.CeilToInt(wb.size.z / AnchorSpacing), 1, 7);
        for (int i = 0; i < nx; i++) for (int j = 0; j < nz; j++)
        {
            var p = new Vector3(wb.min.x + (i + 0.5f) * wb.size.x / nx, wb.max.y + 2.5f, wb.min.z + (j + 0.5f) * wb.size.z / nz);
            anchors.Add(new Anchor { b = b, local = b.root.InverseTransformPoint(p), phase = Random.value * 50f });
        }
        Anchors = anchors.Count;
    }

    // ------------------------------------------------------------------ volcanic dressing (Meshy rocks along the shore)
    static readonly Dictionary<long, int> edgeCount = new Dictionary<long, int>();
    static readonly Dictionary<long, (Vector3 a, Vector3 b, Vector3 c)> edgeTri = new Dictionary<long, (Vector3, Vector3, Vector3)>();
    static long Q(Vector3 p) => ((long)Mathf.RoundToInt(p.x * 20) * 73856093) ^ ((long)Mathf.RoundToInt(p.y * 20) * 19349663) ^ ((long)Mathf.RoundToInt(p.z * 20) * 83492791);
    static long EdgeKey(Vector3 a, Vector3 b) { long x = Q(a), y = Q(b); return x < y ? x * 31 + y : y * 31 + x; }

    /// <summary>Visual-only volcanic rocks (Resources/DFMirrorWaterAssets lavaRocks: Meshy crust boulders, basalt, bank slabs,
    /// rubble) every ~8 m along the open edge of the lava mesh, pushed out onto the bank and sunk a little. No colliders.</summary>
    static void Shore(Body b, Matrix4x4 M, Transform root)
    {
        var a = MirrorWaterAssets.Get();
        if (!a || a.lavaRocks == null || a.lavaRocks.Length == 0) return;
        edgeCount.Clear(); edgeTri.Clear();
        for (int t = 0; t + 2 < triScratch.Count; t += 3)
        {
            var p0 = root.InverseTransformPoint(M.MultiplyPoint3x4(vScratch[triScratch[t]]));
            var p1 = root.InverseTransformPoint(M.MultiplyPoint3x4(vScratch[triScratch[t + 1]]));
            var p2 = root.InverseTransformPoint(M.MultiplyPoint3x4(vScratch[triScratch[t + 2]]));
            foreach (var (u, v, w) in new[] { (p0, p1, p2), (p1, p2, p0), (p2, p0, p1) })
            {
                long k = EdgeKey(u, v);
                edgeCount[k] = edgeCount.TryGetValue(k, out int c) ? c + 1 : 1;
                edgeTri[k] = (u, v, w);
            }
        }
        bool dungeon = MirrorHdWater.IsDungeonOrCreatorRoot(root.gameObject);
        float spacing = dungeon ? 14f : 8f; float carry = Random.value * spacing;
        int placed = 0, cap = dungeon ? 16 : 48;
        var parent = new GameObject("DFMirror lava rocks").transform; parent.SetParent(root, false);
        foreach (var kv in edgeCount)
        {
            if (kv.Value != 1) continue;
            var (u, v, w) = edgeTri[kv.Key];
            var e = v - u; float len = e.magnitude; if (len < 0.01f) continue;
            var dir = e / len;
            var outN = Vector3.Cross(Vector3.up, dir); if (Vector3.Dot(outN, w - u) > 0) outN = -outN;   // away from the lava
            for (carry -= len; carry < 0; carry += spacing * Random.Range(0.7f, 1.3f))
            {
                if (placed >= cap) break;
                var p = u + dir * (len + carry);
                int pick = Random.Range(0, a.lavaRocks.Length);
                var pf = a.lavaRocks[pick]; if (!pf) continue;
                bool slab = pf.name.Contains("slab");
                float size = slab ? Random.Range(2.5f, 4.5f) : Random.Range(1.2f, 3.6f);
                var go = Object.Instantiate(pf, parent);
                go.name = pf.name;
                var rot = slab ? Quaternion.LookRotation(dir) * Quaternion.Euler(0, 90 + Random.Range(-15f, 15f), 0) : Quaternion.Euler(0, Random.Range(0f, 360f), 0);
                go.transform.localRotation = rot * Quaternion.Euler(Random.Range(-6f, 6f), 0, Random.Range(-6f, 6f));
                go.transform.localScale = Vector3.one * size * Random.Range(0.85f, 1.15f);
                go.transform.localPosition = p + outN * (size * 0.15f) - Vector3.up * (size * 0.06f);
                foreach (var rr in go.GetComponentsInChildren<Renderer>()) rr.shadowCastingMode = ShadowCastingMode.On;
                placed++; Rocks++;
            }
            if (placed >= cap) break;
        }
    }

    /// <summary>Rivers (sloped meshes) run downhill at 0.35..1.3 m/s; still lakes ooze ~6 cm/s and churn.</summary>
    static void DriftFor(Body b, string name, Vector2 grad)
    {
        float slope = grad.magnitude;
        string nm = name.ToLowerInvariant();
        bool named = nm.Contains("river") || nm.Contains("stream");
        if (slope > 0.03f)
        {
            b.river = true;
            lastFlow = -grad / slope * Mathf.Clamp(0.35f + slope * 2.5f, 0.35f, 1.3f); lastChurn = 0.1f;
        }
        else if (named && (b.sizeLocal.x > 2 * b.sizeLocal.z || b.sizeLocal.z > 2 * b.sizeLocal.x))
        {
            b.river = true;   // a flat stream: along its long side, slowly
            lastFlow = (b.sizeLocal.x > b.sizeLocal.z ? Vector2.right : Vector2.up) * 0.3f; lastChurn = 0.35f;
        }
        else
        {
            float ang = (b.centerLocal.x * 0.013f + b.centerLocal.z * 0.007f) * 6.2831f;
            lastFlow = new Vector2(Mathf.Cos(ang), Mathf.Sin(ang)) * 0.06f; lastChurn = 1f;
        }
    }

    static Material LavaMaterial(Texture tex, Body b)
    {
        var a = MirrorWaterAssets.Get();
        if (!baseMats.TryGetValue(tex, out var template))
        {
            Shader sh = a && a.lava ? a.lava.shader : Shader.Find("DFMirror/HDRP/Lava");
            if (!sh) { Debug.LogWarning("[DFMirror] lava: shader DFMirror/HDRP/Lava missing (Resources/DFMirrorWaterAssets: run DFMirrorWaterSetup.SetupLava)"); baseMats[tex] = null; return null; }
            template = a && a.lava ? new Material(a.lava) : new Material(sh);
            template.name = "dfm lava " + tex.name;
            // pass 2: the ambientCG textures come with the template (DFMirrorWaterSetup.SetupLava); lava_02 bodies a bit more crusted
            template.SetFloat("_Glow", Glow);
            template.SetFloat("_CrustAmount", tex.name.EndsWith("_02") ? 0.55f : 0.45f);
            baseMats[tex] = template;
        }
        if (!template) return null;
        var m = new Material(template) { name = template.name + (b.river ? " river" : " lake") };
        m.SetVector("_Flow", new Vector4(lastFlow.x, lastFlow.y, lastChurn, b.phase));
        m.SetFloat("_Tile", b.river ? 7f : 11f);
        if (!b.river) m.SetFloat("_CrustAmount", template.GetFloat("_CrustAmount") + 0.12f);
        m.SetFloat("_Boil", b.river ? 0.1f : 0.25f);
        return m;
    }

    // ------------------------------------------------------------------ embers / smoke / heat shimmer
    static void EnsureFxMats()
    {
        if (emberMat && smokeMat) return;
        var refs = MirrorVisualAssets.Get();
        if (!refs) return;
        if (refs.particleAdditive && !emberMat) emberMat = MirrorFx.Mat(refs.particleAdditive, "dfm lava embers (local)", MirrorFxTextures.Dot, 0.3f);
        if (refs.particleAlpha && !smokeMat) smokeMat = MirrorFx.Mat(refs.particleAlpha, "dfm lava smoke", MirrorFxTextures.Puff, 2f);
        var a = MirrorWaterAssets.Get();
        if (!heatMat) heatMat = a && a.lavaHeat ? a.lavaHeat : null;
    }

    static ParticleSystem NewSystem(Transform parent, string name, Material mat)
    {
        var go = new GameObject(name); go.transform.SetParent(parent, false);
        var ps = go.AddComponent<ParticleSystem>(); ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = ps.main; main.loop = true; main.playOnAwake = true; main.simulationSpace = ParticleSystemSimulationSpace.Local;   // rides the 1024 m re-centres
        main.startRotation = new ParticleSystem.MinMaxCurve(0, Mathf.PI * 2); main.cullingMode = ParticleSystemCullingMode.Pause;
        var rr = go.GetComponent<ParticleSystemRenderer>();
        rr.sharedMaterial = mat; rr.shadowCastingMode = ShadowCastingMode.Off; rr.receiveShadows = false;
        rr.lightProbeUsage = LightProbeUsage.Off; rr.reflectionProbeUsage = ReflectionProbeUsage.Off; rr.renderMode = ParticleSystemRenderMode.Billboard;
        return ps;
    }

    static Gradient Fade(Color c0, Color c1, float a0, float peakAt, float a1)
    {
        var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(c0, 0), new GradientColorKey(c1, 1) },
                  new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(a0, peakAt), new GradientAlphaKey(a1, 0.6f), new GradientAlphaKey(0, 1) });
        return g;
    }

    static void AddFx(Body b)
    {
        EnsureFxMats();
        var fx = new GameObject("DFMirror lava fx");
        fx.transform.SetParent(b.root, false);
        fx.transform.localPosition = b.centerLocal + Vector3.up * (b.sizeLocal.y * 0.5f + 0.2f); fx.transform.rotation = Quaternion.identity;
        var size = new Vector3(Mathf.Clamp(b.sizeLocal.x * 0.9f, 1f, 160f), 0.4f, Mathf.Clamp(b.sizeLocal.z * 0.9f, 1f, 160f));
        float areaK = Mathf.Clamp(b.area > 0 ? b.area : size.x * size.z, 4f, 20000f);
        if (emberMat)
        {
            var ps = NewSystem(fx.transform, "embers", emberMat);
            var main = ps.main;
            main.startLifetime = new ParticleSystem.MinMaxCurve(2.5f, 5f);
            main.startSpeed = new ParticleSystem.MinMaxCurve(0.4f, 1.6f);
            main.startSize = new ParticleSystem.MinMaxCurve(0.03f, 0.09f);
            main.startColor = new ParticleSystem.MinMaxGradient(new Color(1f, 0.55f, 0.15f, 1f), new Color(1f, 0.8f, 0.35f, 1f));
            main.gravityModifier = -0.05f; main.maxParticles = 400;
            var sh = ps.shape; sh.enabled = true; sh.shapeType = ParticleSystemShapeType.Box; sh.scale = size; sh.randomDirectionAmount = 0.3f;
            sh.rotation = new Vector3(-90, 0, 0); sh.scale = new Vector3(size.x, size.z, size.y);   // box emits along its +z: turned to rise
            var em = ps.emission; em.rateOverTime = Mathf.Clamp(Mathf.Sqrt(areaK) * 2.2f, 6f, 120f);
            var n = ps.noise; n.enabled = true; n.strength = 0.6f; n.frequency = 0.5f; n.scrollSpeed = 0.4f; n.quality = ParticleSystemNoiseQuality.Medium;
            var col = ps.colorOverLifetime; col.enabled = true; col.color = Fade(Color.white, new Color(1f, 0.3f, 0.1f), 1f, 0.08f, 0.7f);
            var sz = ps.sizeOverLifetime; sz.enabled = true; sz.size = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.Linear(0, 1f, 1, 0.4f));
            ps.GetComponent<ParticleSystemRenderer>().maxParticleSize = 0.02f;
        }
        if (smokeMat && SmokeOn)
        {
            var ps = NewSystem(fx.transform, "smoke", smokeMat);
            var main = ps.main;
            main.startLifetime = new ParticleSystem.MinMaxCurve(6f, 11f);
            main.startSpeed = new ParticleSystem.MinMaxCurve(0.2f, 0.7f);
            main.startSize = new ParticleSystem.MinMaxCurve(3f, 7f);
            main.startColor = new Color(0.42f, 0.38f, 0.35f, 0.12f);
            main.gravityModifier = -0.015f; main.maxParticles = 160;
            var sh = ps.shape; sh.enabled = true; sh.shapeType = ParticleSystemShapeType.Box; sh.rotation = new Vector3(-90, 0, 0); sh.scale = new Vector3(size.x, size.z, 0.5f); sh.randomDirectionAmount = 0.6f;
            var em = ps.emission; em.rateOverTime = Mathf.Clamp(Mathf.Sqrt(areaK) * 0.18f, 0.8f, 14f);
            var n = ps.noise; n.enabled = true; n.strength = 0.4f; n.frequency = 0.15f; n.scrollSpeed = 0.1f; n.quality = ParticleSystemNoiseQuality.Low;
            var col = ps.colorOverLifetime; col.enabled = true; col.color = Fade(new Color(1f, 0.7f, 0.5f), new Color(0.6f, 0.6f, 0.6f), 0.9f, 0.15f, 0.5f);   // lit warm from below at first
            var sz = ps.sizeOverLifetime; sz.enabled = true; sz.size = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.Linear(0, 0.6f, 1, 2.4f));
            var rot = ps.rotationOverLifetime; rot.enabled = true; rot.z = new ParticleSystem.MinMaxCurve(-0.12f, 0.12f);
            ps.GetComponent<ParticleSystemRenderer>().maxParticleSize = 3f;
        }
        if (b.mat) Bubbles(fx.transform, b, areaK);
        if (heatMat)
        {
            var ps = NewSystem(fx.transform, "heat shimmer", heatMat);
            var main = ps.main;
            main.startLifetime = new ParticleSystem.MinMaxCurve(2.5f, 4f);
            main.startSpeed = new ParticleSystem.MinMaxCurve(0.4f, 0.9f);
            main.startSize = new ParticleSystem.MinMaxCurve(3f, 6f);
            main.startColor = new Color(1, 1, 1, 0.8f);
            main.maxParticles = 120;
            var sh = ps.shape; sh.enabled = true; sh.shapeType = ParticleSystemShapeType.Box; sh.rotation = new Vector3(-90, 0, 0); sh.scale = new Vector3(size.x, size.z, 0.5f); sh.randomDirectionAmount = 0.2f;
            var em = ps.emission; em.rateOverTime = Mathf.Clamp(Mathf.Sqrt(areaK) * 0.6f, 2f, 30f);
            var col = ps.colorOverLifetime; col.enabled = true; col.color = Fade(Color.white, Color.white, 1f, 0.25f, 0.6f);
            ps.GetComponent<ParticleSystemRenderer>().maxParticleSize = 2f;
        }
        fx.SetActive(false);   // CullFx turns the nearest on
        b.fx = fx;
    }

    // ------------------------------------------------------------------ bubbles: domes that swell and pop, splashes, spurts
    static Mesh domeMesh;
    static Mesh Dome()
    {
        if (domeMesh) return domeMesh;
        const int seg = 18, rings = 7;
        var v = new List<Vector3>(); var n = new List<Vector3>(); var uv = new List<Vector2>(); var tri = new List<int>();
        for (int j = 0; j <= rings; j++)
        {
            float a = j / (float)rings * Mathf.PI * 0.5f;    // 0 = base, pi/2 = top
            for (int i = 0; i <= seg; i++)
            {
                float b = i / (float)seg * Mathf.PI * 2;
                var dir = new Vector3(Mathf.Cos(a) * Mathf.Cos(b), Mathf.Sin(a), Mathf.Cos(a) * Mathf.Sin(b));
                v.Add(new Vector3(dir.x * 0.5f, dir.y * 0.55f - 0.06f, dir.z * 0.5f)); n.Add(new Vector3(dir.x, dir.y * 1.5f, dir.z).normalized);
                uv.Add(new Vector2(i / (float)seg, j / (float)rings));
            }
        }
        for (int j = 0; j < rings; j++) for (int i = 0; i < seg; i++)
        {
            int k = j * (seg + 1) + i;
            tri.Add(k); tri.Add(k + seg + 1); tri.Add(k + 1); tri.Add(k + 1); tri.Add(k + seg + 1); tri.Add(k + seg + 2);
        }
        domeMesh = new Mesh { name = "dfm lava bubble dome" };
        domeMesh.SetVertices(v); domeMesh.SetNormals(n); domeMesh.SetUVs(0, uv); domeMesh.SetTriangles(tri, 0); domeMesh.RecalculateTangents(); domeMesh.RecalculateBounds();
        return domeMesh;
    }

    static void SurfaceShape(ParticleSystem ps, Body b, Vector3 size)
    {
        var sh = ps.shape; sh.enabled = true;
        if (b.meshShape) { sh.shapeType = ParticleSystemShapeType.MeshRenderer; sh.meshRenderer = b.mr; sh.meshShapeType = ParticleSystemMeshShapeType.Triangle; sh.normalOffset = 0; sh.alignToDirection = false; }
        else { sh.shapeType = ParticleSystemShapeType.Box; sh.rotation = new Vector3(-90, 0, 0); sh.scale = new Vector3(size.x, size.z, 0.05f); }
    }

    static void Bubbles(Transform parent, Body b, float areaK)
    {
        var size = new Vector3(Mathf.Clamp(b.sizeLocal.x * 0.9f, 1f, 160f), 0.4f, Mathf.Clamp(b.sizeLocal.z * 0.9f, 1f, 160f));
        var dm = new Material(b.mat) { name = "dfm lava bubble" }; dm.SetFloat("_Dome", 1); dm.SetFloat("_Boil", 0);
        float s0 = b.river ? 0.4f : 0.7f, s1 = b.river ? 1.4f : 3.0f;
        var ps = DomeSystem(parent, "bubbles", dm, b, s0, s1, 1.4f, 4.0f);
        SurfaceShape(ps, b, size);
        var em = ps.emission; em.rateOverTime = Mathf.Clamp(areaK * (b.river ? 0.0025f : 0.01f), 2f, b.river ? 15f : 45f);
        // clusters: a big bubble often has a few small ones beside it
        var cluster = DomeSystem(ps.transform, "bubble cluster", dm, b, s0 * 0.4f, s1 * 0.45f, 0.8f, 2.6f);
        var cm = cluster.main; cm.loop = false; cm.playOnAwake = false;
        var cem = cluster.emission; cem.rateOverTime = 0; cem.SetBursts(new[] { new ParticleSystem.Burst(0f, 1, 4) });
        var csh = cluster.shape; csh.enabled = true; csh.shapeType = ParticleSystemShapeType.Circle; csh.radius = s1 * 0.7f; csh.rotation = new Vector3(90, 0, 0); csh.radiusThickness = 0.3f;
        var subs = ps.subEmitters; subs.enabled = true;
        subs.AddSubEmitter(cluster, ParticleSystemSubEmitterType.Birth, ParticleSystemSubEmitterProperties.InheritNothing, b.river ? 0.25f : 0.55f);
    }

    /// <summary>Domes of lava skin that swell out of the surface and burst: size curve up to ~1.1, then 0 in the last frames;
    /// the particle colour alpha carries the age to the shader (skin thins and glows); on death: glowing blobs thrown up and
    /// falling back (trails), a puff of smoke, now and then a spurt.</summary>
    static ParticleSystem DomeSystem(Transform parent, string name, Material dm, Body b, float s0, float s1, float l0, float l1)
    {
        var ps = NewSystem(parent, name, dm);
        var main = ps.main;
        main.simulationSpace = b.meshShape ? ParticleSystemSimulationSpace.World : ParticleSystemSimulationSpace.Local;
        main.startLifetime = new ParticleSystem.MinMaxCurve(l0, l1);
        main.startSpeed = 0; main.gravityModifier = 0;
        main.startRotation3D = true; main.startRotationX = 0; main.startRotationZ = 0; main.startRotationY = new ParticleSystem.MinMaxCurve(0, Mathf.PI * 2);
        main.startSize = new ParticleSystem.MinMaxCurve(s0, s1);
        main.maxParticles = 300;
        // a slow swell, a bulge just before it goes, then gone in ~2 frames
        var curve = new AnimationCurve(new Keyframe(0, 0.05f), new Keyframe(0.5f, 0.6f), new Keyframe(0.88f, 1f), new Keyframe(0.965f, 1.12f), new Keyframe(1f, 0f));
        var sz = ps.sizeOverLifetime; sz.enabled = true; sz.size = new ParticleSystem.MinMaxCurve(1f, curve);
        var col = ps.colorOverLifetime; col.enabled = true;
        var g = new Gradient(); g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) }, new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 1) });
        col.color = g;   // alpha = age (read by DFMLava.hlsl), not transparency: the lava shader is opaque
        var rr = ps.GetComponent<ParticleSystemRenderer>();
        rr.renderMode = ParticleSystemRenderMode.Mesh; rr.mesh = Dome(); rr.alignment = ParticleSystemRenderSpace.World;
        rr.shadowCastingMode = ShadowCastingMode.Off;
        rr.SetActiveVertexStreams(new List<ParticleSystemVertexStream> { ParticleSystemVertexStream.Position, ParticleSystemVertexStream.Normal, ParticleSystemVertexStream.Color, ParticleSystemVertexStream.UV, ParticleSystemVertexStream.Tangent });
        if (b.river)
        {
            var vel = ps.velocityOverLifetime; vel.enabled = true; vel.space = ParticleSystemSimulationSpace.World; var f = b.mat.GetVector("_Flow");
            vel.x = new ParticleSystem.MinMaxCurve(f.x * 0.8f); vel.y = new ParticleSystem.MinMaxCurve(0f); vel.z = new ParticleSystem.MinMaxCurve(f.y * 0.8f);
        }
        if (!emberMat) return ps;
        var subs = ps.subEmitters; subs.enabled = true;
        subs.AddSubEmitter(Splash(ps.transform, name + " splash", 16, 30, 1.8f, 4.2f, 0.08f, 0.24f, 40f, 0.5f), ParticleSystemSubEmitterType.Death, ParticleSystemSubEmitterProperties.InheritSize, 1f);
        subs.AddSubEmitter(Splash(ps.transform, name + " spurt", 25, 45, 3.5f, 8f, 0.1f, 0.28f, 16f, 0.8f), ParticleSystemSubEmitterType.Death, ParticleSystemSubEmitterProperties.InheritSize, b.river ? 0.08f : 0.2f);
        if (smokeMat && SmokeOn) subs.AddSubEmitter(Puff(ps.transform, name + " puff"), ParticleSystemSubEmitterType.Death, ParticleSystemSubEmitterProperties.InheritSize, 0.7f);
        return ps;
    }

    static ParticleSystem Puff(Transform parent, string name)
    {
        var ps = NewSystem(parent, name, smokeMat);
        var main = ps.main; main.loop = false; main.playOnAwake = false; main.simulationSpace = ParticleSystemSimulationSpace.World;
        main.startLifetime = new ParticleSystem.MinMaxCurve(1.5f, 3f);
        main.startSpeed = new ParticleSystem.MinMaxCurve(0.4f, 1.0f);
        main.startSize = new ParticleSystem.MinMaxCurve(0.8f, 1.8f);
        main.startColor = new Color(0.55f, 0.5f, 0.47f, 0.28f);
        main.gravityModifier = -0.03f; main.maxParticles = 200;
        var em = ps.emission; em.rateOverTime = 0; em.SetBursts(new[] { new ParticleSystem.Burst(0f, 2, 4) });
        var sh = ps.shape; sh.enabled = true; sh.shapeType = ParticleSystemShapeType.Sphere; sh.radius = 0.3f;
        var col = ps.colorOverLifetime; col.enabled = true; col.color = Fade(new Color(1f, 0.75f, 0.55f), new Color(0.6f, 0.6f, 0.6f), 1f, 0.1f, 0.5f);
        var sz = ps.sizeOverLifetime; sz.enabled = true; sz.size = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.Linear(0, 0.5f, 1, 2.2f));
        ps.GetComponent<ParticleSystemRenderer>().maxParticleSize = 1.5f;
        return ps;
    }

    static ParticleSystem Splash(Transform parent, string name, int n0, int n1, float v0, float v1, float s0, float s1, float cone, float radius)
    {
        var ps = NewSystem(parent, name, emberMat);
        var main = ps.main; main.loop = false; main.playOnAwake = false; main.simulationSpace = ParticleSystemSimulationSpace.World;
        main.startLifetime = new ParticleSystem.MinMaxCurve(0.6f, 1.4f);
        main.startSpeed = new ParticleSystem.MinMaxCurve(v0, v1);
        main.startSize = new ParticleSystem.MinMaxCurve(s0, s1);
        main.startColor = new ParticleSystem.MinMaxGradient(new Color(1f, 0.42f, 0.06f, 1f), new Color(1f, 0.62f, 0.16f, 1f));
        main.gravityModifier = 1.4f; main.maxParticles = 800;
        var em = ps.emission; em.rateOverTime = 0; em.SetBursts(new[] { new ParticleSystem.Burst(0f, (short)n0, (short)n1) });
        var sh = ps.shape; sh.enabled = true; sh.shapeType = ParticleSystemShapeType.Cone; sh.angle = cone; sh.radius = radius; sh.radiusThickness = 0.4f; sh.rotation = new Vector3(-90, 0, 0);
        // hot orange -> deep red as they cool in the air; they fall back into the melt
        var col = ps.colorOverLifetime; col.enabled = true; col.color = Fade(Color.white, new Color(0.5f, 0.06f, 0.01f), 1f, 0.02f, 0.85f);
        var sz = ps.sizeOverLifetime; sz.enabled = true; sz.size = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.Linear(0, 1f, 1, 0.6f));
        var tr = ps.trails; tr.enabled = true; tr.lifetime = new ParticleSystem.MinMaxCurve(0.12f); tr.widthOverTrail = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.Linear(0, 1f, 1, 0f)); tr.dieWithParticles = true; tr.inheritParticleColor = true;
        var rr = ps.GetComponent<ParticleSystemRenderer>(); rr.renderMode = ParticleSystemRenderMode.Billboard; rr.maxParticleSize = 0.08f; rr.trailMaterial = emberMat;
        return ps;
    }

    // ------------------------------------------------------------------ per frame: lights + fx culling
    static readonly List<Light> pool = new List<Light>();
    static readonly List<(float d2, int i)> near = new List<(float, int)>();
    static readonly List<(float d2, Body b)> nearFx = new List<(float, Body)>();
    [System.NonSerialized] float nextPick; [System.NonSerialized] readonly List<int> picked = new List<int>();   // runtime only: nothing of this component is serialized

    void Update()
    {
        var cam = Camera.main; if (!cam || anchors.Count == 0 && bodies.Count == 0) { LightsLit = 0; return; }
        var eye = cam.transform.position;
        if (Time.unscaledTime >= nextPick)
        {
            nextPick = Time.unscaledTime + 0.25f;
            CullFx(eye);
            picked.Clear(); near.Clear();
            if (LightsOn)
            {
                for (int i = 0; i < anchors.Count; i++)
                {
                    var a = anchors[i]; if (a.b == null || !a.b.r || !a.b.r.enabled || !a.b.r.gameObject.activeInHierarchy) continue;
                    float d2 = (a.b.root.TransformPoint(a.local) - eye).sqrMagnitude;
                    if (d2 < LightDistance * LightDistance) near.Add((d2, i));
                }
                near.Sort((x, y) => x.d2.CompareTo(y.d2));
                int count = Mathf.Clamp(Mathf.RoundToInt(MirrorVisualSettings.Float("lava_light_count", 8f)), 2, 32);
                for (int k = 0; k < near.Count && k < count; k++) picked.Add(near[k].i);
            }
        }
        while (pool.Count < picked.Count)
        {
            var go = new GameObject("DFMirrorLavaLight"); go.transform.SetParent(transform, false);
            var l = go.AddComponent<Light>(); l.type = LightType.Point; l.shadows = LightShadows.None; l.renderMode = LightRenderMode.ForcePixel;
            l.color = new Color(1f, 0.36f, 0.08f); pool.Add(l);
        }
        float time = Time.time, k0 = Mathf.Clamp(MirrorVisualSettings.Float("lava_light_intensity", 1f), 0f, 4f) * Glow;
        float day = MirrorHd.Daylight;
        int lit = 0;
        for (int i = 0; i < pool.Count; i++)
        {
            var l = pool[i];
            if (i >= picked.Count || picked[i] >= anchors.Count) { if (l.enabled) l.enabled = false; continue; }
            var a = anchors[picked[i]];
            if (a.b == null || !a.b.r) { if (l.enabled) l.enabled = false; continue; }
            l.transform.position = a.b.root.TransformPoint(a.local);
            // slow breathing + a little flicker: molten rock glows steadily, it does not flicker like a torch
            float fl = 1f + 0.18f * (Mathf.PerlinNoise(time * 0.35f + a.phase, a.phase) - 0.5f) * 2f + 0.05f * (Mathf.PerlinNoise(time * 2.1f, a.phase + 3f) - 0.5f);
            l.range = LightRange;
            MirrorHd.PointLightCandela(l, 0.5f * k0 * fl * Mathf.Lerp(1f, 0.4f, day), 60f * MirrorFlameLights.UndergroundCalib * k0 * fl);
            l.enabled = true; lit++;
        }
        LightsLit = lit;
    }

    /// <summary>Embers / smoke / shimmer only on the nearest lava bodies within FxRange (public for the batch test).</summary>
    public static int CullFx(Vector3 eye)
    {
        nearFx.Clear(); int on = 0;
        foreach (var b in bodies)
        {
            if (b == null || !b.fx || !b.r) continue;
            float d = (b.r.bounds.ClosestPoint(eye) - eye).sqrMagnitude;
            if (d < FxRange * FxRange && b.r.enabled && b.r.gameObject.activeInHierarchy) nearFx.Add((d, b)); else if (b.fx.activeSelf) b.fx.SetActive(false);
        }
        nearFx.Sort((x, y) => x.d2.CompareTo(y.d2));
        for (int i = 0; i < nearFx.Count; i++) { bool want = i < MaxActiveFx; if (nearFx[i].b.fx.activeSelf != want) nearFx[i].b.fx.SetActive(want); if (want) on++; }
        FxActive = on;
        return on;
    }
}
