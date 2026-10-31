// ROUND2 fx (2026-10-26): torches, braziers, campfires, candles and lanterns as real lights.
// In Darkfall these are plain level props (e.g. building/other/sharjad/sharjad_torch_01.xml) whose flame is a submesh with an
// animated flame texture (particle_fire_16_f16, particle_candle_light_01_f16, particle_lantern_*_f16; shadersfx_textureanim_16f).
// The client sends no light for them (no spherical light, no actor: static props live in the DFWorld tiles), so village torches
// lit nothing at night. This component finds flame materials (texture name particle_* + fire / candle / lantern / flame) in
//   * every loaded scene (DFWorld tiles as MirrorWorldStreamer loads them, the fixed S18 scene) - scanned once per scene, and
//   * mirrored parts (server-spawned campfires, clan-city braziers, ... - MirrorPartSet.Build calls RegisterRenderer),
// and drives a small pool of URP point lights at the flames nearest to the camera: warm colour, soft flicker, no shadows,
// brighter at night (the sun dims them by day), range by flame type and size. -dfMirrorNoFlameLights disables it.
using System.Collections.Generic;
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.SceneManagement;

[DefaultExecutionOrder(-590)]
public class MirrorFlameLights : MonoBehaviour
{
    [Tooltip("Point lights at once (nearest flames). URP forward lights an object with at most 4 additional lights.")]
    public int maxLights = 6;
    [Tooltip("Flames farther than this from the camera give no light.")]
    public float maxDistance = 60f;
    [Tooltip("Overall intensity factor.")]
    public float intensityScale = 1f;
    [Tooltip("Intensity factor in full daylight (the flames' light hardly shows in sunshine).")]
    public float dayFactor = 0.3f;
    [Tooltip("HDRP pass 7: point lights at once while the camera is in a cave.")]
    public int caveMaxLights = 10;

    public enum Kind : byte { None, Fire, Lantern, Candle }
    struct Flame { public Renderer r; public Transform t; public Vector3 local; public Kind kind; public float size, phase; }

    static readonly List<Flame> flames = new List<Flame>();
    static readonly Dictionary<Material, Kind> kindOf = new Dictionary<Material, Kind>();
    static readonly HashSet<int> scannedScenes = new HashSet<int>();
    static readonly List<Material> matScratch = new List<Material>();
    static readonly List<MeshRenderer> rendererScratch = new List<MeshRenderer>();
    static readonly List<GameObject> rootScratch = new List<GameObject>();
    public static bool DisabledByArgs => MirrorArgs.Has("-dfMirrorNoFlameLights");
    public static int FlameCount => flames.Count;
    public int LastLights { get; private set; }
    public static string FlameName(int i) => i >= 0 && i < flames.Count && flames[i].r ? flames[i].r.name : null;
    /// <summary>World position / type of known flame i (tests).</summary>
    public static bool TryGetFlame(int i, out Vector3 pos, out Kind kind)
    {
        pos = default; kind = Kind.None;
        if (i < 0 || i >= flames.Count || !flames[i].r) return false;
        pos = flames[i].t.TransformPoint(flames[i].local); kind = flames[i].kind; return true;
    }

    readonly List<Light> pool = new List<Light>();
    readonly List<(float d2, int i)> near = new List<(float, int)>();
    Transform root;
    static readonly int BaseMapId = Shader.PropertyToID("_BaseMap"), MainTexId = Shader.PropertyToID("_MainTex"), BaseColorMapId = Shader.PropertyToID("_BaseColorMap");   // _BaseColorMap: HDRP/Lit (world tiles)

    /// <summary>Flame type of a material from its texture name (cached per material).</summary>
    public static Kind KindOf(Material m)
    {
        if (!m) return Kind.None;
        if (kindOf.TryGetValue(m, out var k)) return k;
        Texture t = m.HasProperty(BaseMapId) ? m.GetTexture(BaseMapId) : null;
        if (!t && m.HasProperty(MainTexId)) t = m.GetTexture(MainTexId);
        if (!t && m.HasProperty(BaseColorMapId)) t = m.GetTexture(BaseColorMapId);
        k = KindOfTexture(t ? t.name : null);
        kindOf[m] = k;
        return k;
    }

    public static Kind KindOfTexture(string name)
    {
        if (string.IsNullOrEmpty(name)) return Kind.None;
        var n = name.ToLowerInvariant();
        if (!n.StartsWith("particle_")) return Kind.None;
        if (n.Contains("candle")) return Kind.Candle;
        if (n.Contains("lantern")) return Kind.Lantern;
        if (n.Contains("fire") || n.Contains("flame")) return Kind.Fire;
        return Kind.None;
    }

    /// <summary>Add the flame submeshes of a renderer (no-op for anything else). Safe to call for every rigid part / prop.</summary>
    public static void RegisterRenderer(Renderer r)
    {
        if (!r) return;
        r.GetSharedMaterials(matScratch);
        Mesh mesh = null; bool meshLooked = false;
        for (int i = 0; i < matScratch.Count; i++)
        {
            var kind = KindOf(matScratch[i]);
            if (kind == Kind.None) continue;
            MirrorHdFlames.Apply(r, matScratch, i, kind);   // HDRP pass 3: the flame submesh plays its atlas (no-op in URP / off)
            if (!meshLooked) { meshLooked = true; var mf = r.GetComponent<MeshFilter>(); mesh = mf ? mf.sharedMesh : null; }
            // flame centre = the flame submesh's bounds (world space for statically batched renderers), else the renderer's bounds
            Vector3 c; float size;
            int sub = r.isPartOfStaticBatch && r is MeshRenderer smr ? smr.subMeshStartIndex + i : i;
            if (mesh && sub < mesh.subMeshCount)
            {
                var b = mesh.GetSubMesh(sub).bounds;
                if (r.isPartOfStaticBatch) { c = b.center; size = b.size.magnitude; }
                else { c = r.transform.TransformPoint(b.center); size = r.transform.TransformVector(b.size).magnitude; }
            }
            else { c = r.bounds.center; size = r.bounds.size.magnitude * 0.5f; }
            if (float.IsNaN(c.x + c.y + c.z) || float.IsInfinity(size)) continue;
            if (flames.Count > 8192) Prune();
            flames.Add(new Flame { r = r, t = r.transform, local = r.transform.InverseTransformPoint(c), kind = kind, size = size, phase = (c.x * 12.9898f + c.z * 78.233f) % 100f });
        }
    }

    /// <summary>Scan a loaded scene once (all MeshRenderers, also inactive ones).</summary>
    public static int ScanScene(Scene s)
    {
        if (!s.isLoaded || !scannedScenes.Add(s.handle)) return 0;
        int before = flames.Count;
        s.GetRootGameObjects(rootScratch);
        foreach (var go in rootScratch)
        {
            if (!go || go.GetComponent<MirrorFlameLights>() || go.name == "DFMirrorEffects") continue;
            go.GetComponentsInChildren(true, rendererScratch);
            foreach (var r in rendererScratch) RegisterRenderer(r);
        }
        return flames.Count - before;
    }

    static void Prune() { flames.RemoveAll(f => !f.r); }

    void OnEnable()
    {
        SceneManager.sceneLoaded += OnSceneLoaded;
        SceneManager.sceneUnloaded += OnSceneUnloaded;
        for (int i = 0; i < SceneManager.sceneCount; i++) ScanScene(SceneManager.GetSceneAt(i));
    }
    void OnDisable()
    {
        SceneManager.sceneLoaded -= OnSceneLoaded;
        SceneManager.sceneUnloaded -= OnSceneUnloaded;
        foreach (var l in pool) if (l) l.enabled = false;
    }
    void OnSceneLoaded(Scene s, LoadSceneMode mode)
    {
        int n = ScanScene(s);
        if (n > 0) Debug.Log($"[DFMirror] flame lights: {n} flames in {s.name} ({flames.Count} known)");
    }
    void OnSceneUnloaded(Scene s) { scannedScenes.Remove(s.handle); Prune(); }

    /// <summary>Forget everything (tests).</summary>
    public static void ResetRegistry() { flames.Clear(); kindOf.Clear(); scannedScenes.Clear(); }

    void LateUpdate() { Place(Camera.main, Application.isPlaying ? Time.time : Time.realtimeSinceStartup); }

    /// <summary>Put the pooled lights on the nearest visible flames. Public for the batch tests.</summary>
    public void Place(Camera cam, float time)
    {
        if (!root) { root = new GameObject("DFMirrorFlameLights").transform; }
        near.Clear();
        if (cam)
        {
            var eye = cam.transform.position; float max2 = maxDistance * maxDistance; bool dead = false;
            // AUDIT3 r2: drop destroyed flames (unloaded tiles / dungeons) BEFORE collecting indices - pruning after the loop
            // left stale indices in `near` (ArgumentOutOfRangeException at the flames[near[i].i] lookup below)
            for (int i = 0; i < flames.Count && !dead; i++) if (!flames[i].r) dead = true;
            if (dead) { Prune(); dead = false; }
            for (int i = 0; i < flames.Count; i++)
            {
                var f = flames[i];
                if (!f.r) { dead = true; continue; }
                if (!f.r.enabled || !f.r.gameObject.activeInHierarchy) continue;
                float d2 = (f.t.TransformPoint(f.local) - eye).sqrMagnitude;
                if (d2 < max2) near.Add((d2 / Weight(f.kind), i));
            }
            if (dead) Prune();
            // HDRP pass 7: in a cave more flames light at once (they are the only light there), nearest first (the shadowed ones)
            int cap = MirrorHd.On && MirrorHd.CaveT > 0.5f ? Mathf.Max(maxLights, caveMaxLights) : maxLights;
            near.Sort((a, b) => a.d2.CompareTo(b.d2));
            if (near.Count > cap) near.RemoveRange(cap, near.Count - cap);
        }
        // the sun dims the flames by day (RenderSettings.sun = MirrorEnvironment's directional light); HDRP: never in a cave
        bool caveShadows = MirrorHd.On && MirrorHd.CaveT > 0.5f && MirrorQuality.Active.name != "low" && MirrorQuality.Active.name != "medium" && MirrorVisualSettings.Float("cave_torch_shadows", 2f) > 0;
        int shadowN = caveShadows ? Mathf.Clamp(Mathf.RoundToInt(MirrorVisualSettings.Float("cave_torch_shadows", 2f)), 0, 4) : 0;
        var sun = RenderSettings.sun;
        float day = MirrorHd.On ? MirrorHd.Daylight   // HDRP: the sun is in lux, take MirrorEnvironment's daylight
                  : sun && sun.enabled ? Mathf.Clamp01(sun.intensity * Mathf.Max(sun.color.r, Mathf.Max(sun.color.g, sun.color.b)) / 1.5f) : 0;
        float k = intensityScale * Mathf.Lerp(1f, dayFactor, day);
        while (pool.Count < near.Count)
        {
            var go = new GameObject("DFMirrorFlameLight"); go.transform.SetParent(root, false);
            var l = go.AddComponent<Light>(); l.type = LightType.Point; l.shadows = LightShadows.None; l.renderMode = LightRenderMode.ForcePixel;
            pool.Add(l);
        }
        for (int i = 0; i < pool.Count; i++)
        {
            var l = pool[i];
            if (i >= near.Count) { if (l.enabled) l.enabled = false; MirrorHd.PointShadows(l, false); continue; }
            var f = flames[near[i].i];
            Params(f.kind, f.size, out var color, out float range, out float intensity, out float lift);
            // flicker: two noise octaves, fires more than lanterns / candles
            float amount = f.kind == Kind.Fire ? 0.22f : 0.1f;
            float fl = 1 + amount * ((Mathf.PerlinNoise(time * 6.3f + f.phase, f.phase) - 0.5f) * 1.4f + (Mathf.PerlinNoise(time * 17f, f.phase + 3.1f) - 0.5f) * 0.6f);
            // HDRP pass 7: shadowed cave flames also sway a few cm (the shadows breathe with the flame, as a real torch does)
            bool shadowed = i < shadowN && f.kind != Kind.Candle;
            Vector3 sway = shadowed ? new Vector3(Mathf.PerlinNoise(time * 2.3f, f.phase) - 0.5f, (Mathf.PerlinNoise(time * 3.1f, f.phase + 7f) - 0.5f) * 0.6f, Mathf.PerlinNoise(f.phase + 2f, time * 2.7f) - 0.5f) * (f.kind == Kind.Fire ? 0.07f : 0.03f) : Vector3.zero;
            l.transform.position = f.t.TransformPoint(f.local) + new Vector3(0, lift, 0) + sway;
            l.color = color; l.range = range; MirrorHd.PointLight(l, intensity * k * fl); MirrorHd.PointShadows(l, shadowed); l.enabled = true;
        }
        LastLights = near.Count;
    }

    static float Weight(Kind k) => k == Kind.Fire ? 4f : k == Kind.Lantern ? 2f : 1f;   // bigger flames win over nearer candles

    /// <summary>Light of a flame: warm colour, range from the type and the flame's size, small lift above the flame centre.</summary>
    public static void Params(Kind kind, float size, out Color color, out float range, out float intensity, out float lift)
    {
        switch (kind)
        {
            case Kind.Candle: color = new Color(1f, 0.72f, 0.42f); range = Mathf.Clamp(2.5f + size * 2, 2.5f, 5f); intensity = 0.6f; lift = 0.05f; break;
            case Kind.Lantern: color = new Color(1f, 0.68f, 0.38f); range = Mathf.Clamp(5f + size * 3, 5f, 9f); intensity = 0.9f; lift = 0.1f; break;
            default: color = new Color(1f, 0.58f, 0.28f); range = Mathf.Clamp(6f + size * 4, 7f, 16f); intensity = 1.2f; lift = Mathf.Clamp(size * 0.3f, 0.1f, 0.6f); break;
        }
        // URP falls off with 1/d^2: keep the light at the edge of its range comparable for big and small flames
        intensity *= range * range / 25f;
    }
}
