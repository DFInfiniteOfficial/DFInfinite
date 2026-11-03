// ROUND2 fx (2026-10-26): torches, braziers, campfires, candles and lanterns as real lights.
// In Darkfall these are plain level props (e.g. building/other/sharjad/sharjad_torch_01.xml) whose flame is a submesh with an
// animated flame texture (particle_fire_16_f16, particle_candle_light_01_f16, particle_lantern_*_f16; shadersfx_textureanim_16f).
// The client sends no light for them (no spherical light, no actor: static props live in the DFWorld tiles), so village torches
// lit nothing at night. This component finds flame materials (texture name particle_* + fire / candle / lantern / flame) in
//   * every loaded scene (DFWorld tiles as MirrorWorldStreamer loads them, the fixed S18 scene) - scanned once per scene, and
//   * mirrored parts (server-spawned campfires, clan-city braziers, ... - MirrorPartSet.Build calls RegisterRenderer),
// and drives a small pool of URP point lights at the flames nearest to the camera: warm colour, soft flicker, no shadows,
// brighter at night (the sun dims them by day), range by flame type and size. -dfMirrorNoFlameLights disables it.
// Lamps pass (2026-11-01, owner on Shoal: "almost pitch black, the lamps barely light anything"): underground (a cave or a
// dungeon, MirrorHd.UndergroundT) every lamp is a light source of its own in physical units - candela and range by type and
// size (lantern 3-6 m, torch 6-10 m, brazier 8-14 m), the nearest / most important underground_lamp_count (28) at once within
// 70 m, faded in and out (no popping at the cap), soft shadows on the nearest few (cave_torch_shadows), flicker only on open
// flames (torches, braziers, candles; lanterns burn steady behind glass). Two flame submeshes of one prop within 1 m (Shoal's
// lightpoles: flame + glow sheet) are one lamp - they used to take two of the ten cave lights.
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
    [Tooltip("Lamps pass: seconds a lamp light takes to fade in / out when it enters / leaves the nearest set.")]
    public float fadeSeconds = 0.6f;
    /// <summary>Lamps pass: lamps lit at once underground (DFMirrorVisuals.ini underground_lamp_count).</summary>
    public static int UndergroundCount => Mathf.Clamp(Mathf.RoundToInt(MirrorVisualSettings.Float("underground_lamp_count", 48f)), 4, 64);
    /// <summary>Lamps pass: how far underground lamps still light (m).</summary>
    public const float UndergroundDistance = 110f;   // 70 m: Shoal's lamps only lit up once the player was close (2026-11-01)

    public enum Kind : byte { None, Fire, Lantern, Candle }
    struct Flame { public Renderer r; public Transform t; public Vector3 local; public Kind kind; public float size, phase, height; public int id, merged; public bool probed; }
    static int nextId = 1;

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
    // lamps pass: each pooled light follows one flame (by id) and fades in / out; a slot is free again once faded out
    struct Slot { public int id; public float fade; public bool want; }
    readonly List<Slot> slots = new List<Slot>();
    readonly Dictionary<int, int> slotOf = new Dictionary<int, int>();      // flame id -> slot index
    readonly Dictionary<int, int> wantedIdx = new Dictionary<int, int>();   // flame id -> flames index (this frame's wanted set)
    readonly List<(float d2, int i)> near = new List<(float, int)>();
    float lastPlaceTime = -1;
    static readonly RaycastHit[] hits = new RaycastHit[16];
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
            var local = r.transform.InverseTransformPoint(c);
            // lamps pass: a second flame submesh of the same prop within 1 m is the same lamp (one light, a little brighter)
            bool same = false;
            for (int j = flames.Count - 1; j >= 0 && flames[j].r == r; j--)
            {
                var o = flames[j];
                if ((r.transform.TransformPoint(o.local) - c).sqrMagnitude > 1f) continue;
                o.kind = (Kind)Mathf.Min((int)kind, (int)o.kind);   // the bigger flame type wins (Fire < Lantern < Candle)
                o.size = Mathf.Max(o.size, size); o.height = Mathf.Max(o.height, PostHeight(r, c, kind)); o.merged++; flames[j] = o; same = true; break;
            }
            if (same) continue;
            flames.Add(new Flame { r = r, t = r.transform, local = local, kind = kind, size = size, phase = (c.x * 12.9898f + c.z * 78.233f) % 100f, id = nextId++,
                height = PostHeight(r, c, kind) });   // flame above a lamp post's foot (Shoal: 6 / 12 m)
        }
    }

    /// <summary>Lamps pass: how high a lantern / fire sits on a slim prop (a lamp post, a tall brazier stand: footprint under
    /// 4 m) above the prop's foot; 0 for buildings (their candles are indoors on some floor) and candles.</summary>
    static float PostHeight(Renderer r, Vector3 flame, Kind kind)
    {
        if (kind == Kind.Candle) return 0f;
        var b = r.bounds;
        return b.size.x < 4f && b.size.z < 4f ? Mathf.Max(0f, flame.y - b.min.y) : 0f;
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
        float ug = MirrorHd.On ? MirrorHd.UndergroundT : 0f;
        bool under = ug > 0.5f;
        int cap = under ? Mathf.Max(maxLights, Mathf.Max(caveMaxLights, UndergroundCount)) : maxLights;
        if (maxLights <= 0) cap = 0;   // tests: lights off
        float dist = under ? Mathf.Max(maxDistance, UndergroundDistance) : maxDistance;
        near.Clear();
        Vector3 eye = cam ? cam.transform.position : Vector3.zero;
        if (cam)
        {
            float max2 = dist * dist; bool dead = false;
            // AUDIT3 r2: drop destroyed flames (unloaded tiles / dungeons) BEFORE collecting indices - pruning after the loop
            // left stale indices in `near` (ArgumentOutOfRangeException at the flames[near[i].i] lookup below)
            for (int i = 0; i < flames.Count && !dead; i++) if (!flames[i].r) dead = true;
            if (dead) Prune();
            for (int i = 0; i < flames.Count; i++)
            {
                var f = flames[i];
                if (!f.r.enabled || !f.r.gameObject.activeInHierarchy) continue;
                float d2 = (f.t.TransformPoint(f.local) - eye).sqrMagnitude;
                if (d2 < max2) near.Add((d2 / Weight(f.kind, f.size), i));   // importance: bigger flames win over nearer candles
            }
            near.Sort((a, b) => a.d2.CompareTo(b.d2));
            if (near.Count > cap) near.RemoveRange(cap, near.Count - cap);
        }
        wantedIdx.Clear();
        foreach (var n in near)
        {
            wantedIdx[flames[n.i].id] = n.i;
            // lamps pass: once per lamp, how high it hangs over the ground below (Shoal hangs lanterns 12 m over the halls'
            // floors from the cave roof and bridges); no collider below = the post height from the prop's own bounds
            var f = flames[n.i];
            if (!f.probed && f.kind != Kind.Candle)
            {
                f.probed = true;
                var p = f.t.TransformPoint(f.local);
                int n2 = Physics.RaycastNonAlloc(p + Vector3.down * 0.4f, Vector3.down, hits, 30f, ~0, QueryTriggerInteraction.Ignore);
                float dGround = float.MaxValue;
                for (int h = 0; h < n2; h++)   // the lamp's own post / housing is not the ground
                    if (hits[h].distance < dGround && !hits[h].collider.transform.IsChildOf(f.t)) dGround = hits[h].distance;
                if (dGround < float.MaxValue) f.height = Mathf.Max(f.height, dGround + 0.4f);
                flames[n.i] = f;
            }
        }

        // lamps pass: fades - in play mode over fadeSeconds, in the batch tests at once
        bool playing = Application.isPlaying;
        float dt = playing ? (lastPlaceTime < 0 ? 1f : Mathf.Clamp(time - lastPlaceTime, 0f, 0.5f)) : 1f;
        lastPlaceTime = time;
        float step = playing ? dt / Mathf.Max(0.05f, fadeSeconds) : 1f;
        for (int s = 0; s < slots.Count; s++)
        {
            var sl = slots[s];
            if (sl.id == 0) continue;
            sl.want = wantedIdx.ContainsKey(sl.id);
            bool alive = sl.want || FlameIndex(sl.id) >= 0;
            sl.fade = alive ? Mathf.MoveTowards(sl.fade, sl.want ? 1f : 0f, step) : 0f;
            if (sl.fade <= 0f && !sl.want) { slotOf.Remove(sl.id); sl.id = 0; }
            slots[s] = sl;
        }
        foreach (var kv in wantedIdx)
        {
            if (slotOf.ContainsKey(kv.Key)) continue;
            int free = -1;
            for (int s = 0; s < slots.Count; s++) if (slots[s].id == 0) { free = s; break; }
            if (free < 0 && slots.Count < cap + 12) { free = slots.Count; slots.Add(default); }
            if (free < 0)   // steal the most faded-out leaving slot
            {
                float lo = 2f;
                for (int s = 0; s < slots.Count; s++) if (!slots[s].want && slots[s].fade < lo) { lo = slots[s].fade; free = s; }
                if (free < 0) continue;
                slotOf.Remove(slots[free].id);
            }
            slots[free] = new Slot { id = kv.Key, fade = playing ? Mathf.Min(1f, step) : 1f, want = true };
            slotOf[kv.Key] = free;
        }

        // the sun dims the flames by day (RenderSettings.sun = MirrorEnvironment's directional light); HDRP: never underground
        string q = MirrorQuality.Active.name;
        bool caveShadows = MirrorHd.On && under && q != "low" && q != "medium" && MirrorVisualSettings.Float("cave_torch_shadows", 2f) > 0;
        int shadowN = caveShadows ? Mathf.Clamp(Mathf.RoundToInt(MirrorVisualSettings.Float("cave_torch_shadows", 2f)), 0, 4) : 0;
        // soft shadows on the shadowN NEAREST lamps (real distance, not the importance order), fully faded in, not candles
        shadowPick.Clear();
        if (shadowN > 0)
        {
            for (int s = 0; s < slots.Count; s++)
            {
                var sl = slots[s];
                if (sl.id == 0 || !sl.want || sl.fade < 0.99f || !wantedIdx.TryGetValue(sl.id, out int fi) || flames[fi].kind == Kind.Candle) continue;
                shadowPick.Add(((flames[fi].t.TransformPoint(flames[fi].local) - eye).sqrMagnitude, s));
            }
            shadowPick.Sort((a, b) => a.d2.CompareTo(b.d2));
            if (shadowPick.Count > shadowN) shadowPick.RemoveRange(shadowN, shadowPick.Count - shadowN);
        }
        var sun = RenderSettings.sun;
        float day = MirrorHd.On ? MirrorHd.Daylight   // HDRP: the sun is in lux, take MirrorEnvironment's daylight
                  : sun && sun.enabled ? Mathf.Clamp01(sun.intensity * Mathf.Max(sun.color.r, Mathf.Max(sun.color.g, sun.color.b)) / 1.5f) : 0;
        float k = intensityScale * Mathf.Lerp(1f, dayFactor, day);
        float ugK = Mathf.Clamp(MirrorVisualSettings.Float("underground_lamp_intensity", 0.7f), 0f, 8f);
        float ugRangeK = Mathf.Clamp(MirrorVisualSettings.Float("underground_lamp_range", 2.2f), 0.25f, 3f);
        while (pool.Count < slots.Count)
        {
            var go = new GameObject("DFMirrorFlameLight"); go.transform.SetParent(root, false);
            var l = go.AddComponent<Light>(); l.type = LightType.Point; l.shadows = LightShadows.None; l.renderMode = LightRenderMode.ForcePixel;
            pool.Add(l);
        }
        int lit = 0;
        for (int i = 0; i < pool.Count; i++)
        {
            var l = pool[i];
            int fi = -1;
            if (i < slots.Count && slots[i].id != 0 && slots[i].fade > 0f) fi = wantedIdx.TryGetValue(slots[i].id, out int w) ? w : FlameIndex(slots[i].id);
            if (fi < 0) { if (l.enabled) l.enabled = false; MirrorHd.PointShadows(l, false); continue; }
            var f = flames[fi];
            Params(f.kind, f.size, out var color, out float range, out float intensity, out float lift);
            Elevated(f.height, ref range, ref intensity);
            // flicker: two noise octaves on open flames (fire, candles); lanterns burn steady behind their glass
            float amount = f.kind == Kind.Fire ? 0.16f : f.kind == Kind.Candle ? 0.1f : 0f;
            float fl = amount <= 0f ? 1f : 1 + amount * ((Mathf.PerlinNoise(time * 6.3f + f.phase, f.phase) - 0.5f) * 1.4f + (Mathf.PerlinNoise(time * 17f, f.phase + 3.1f) - 0.5f) * 0.6f);
            // HDRP pass 7: shadowed fires also sway a few cm (the shadows breathe with the flame, as a real torch does)
            bool shadowed = false; foreach (var sp in shadowPick) if (sp.slot == i) { shadowed = true; break; }
            Vector3 sway = shadowed && f.kind == Kind.Fire ? new Vector3(Mathf.PerlinNoise(time * 2.3f, f.phase) - 0.5f, (Mathf.PerlinNoise(time * 3.1f, f.phase + 7f) - 0.5f) * 0.6f, Mathf.PerlinNoise(f.phase + 2f, time * 2.7f) - 0.5f) * 0.07f : Vector3.zero;
            l.transform.position = f.t.TransformPoint(f.local) + new Vector3(0, lift, 0) + sway;
            l.color = color;
            float merged = 1f + 0.4f * Mathf.Min(f.merged, 3);
            float fade = slots[i].fade; fade = fade * fade * (3f - 2f * fade);
            if (MirrorHd.On && ug > 0.001f)
            {
                UndergroundParams(f.kind, f.size, out float ugRange, out float cd);
                ElevatedUnderground(f.height, ref ugRange, ref cd);
                l.range = Mathf.Lerp(range, ugRange * ugRangeK, ug);
                MirrorHd.PointLightCandela(l, intensity * k * fl * merged * fade, cd * UndergroundCalib * ugK * fl * merged * fade);
            }
            else { l.range = range; MirrorHd.PointLight(l, intensity * k * fl * merged * fade); }
            MirrorHd.PointShadows(l, shadowed, f.kind == Kind.Lantern ? 0.6f : 0.35f); l.enabled = true; lit++;
        }
        LastLights = lit;
        Fill(cam, ug);
    }

    // lamps pass: the faint fill underground (DFMirrorVisuals.ini underground_ambient, a share of the cave eye's mid-grey).
    // HDRP's sky probe cannot give it (black at night, a lit grey by day), so one wide, shadowless, neutral point light hangs
    // 12 m over the camera: ~underground_ambient x mid-grey on the ground around the player, fading out over ~60 m - unlit
    // halls stay dark but readable, the same at every hour; the lamps make the pools.
    Light fill;
    void Fill(Camera cam, float ug)
    {
        float amb = MirrorHd.On && cam ? MirrorHd.UndergroundAmbient * ug : 0f;
        if (amb <= 1e-4f) { if (fill && fill.enabled) fill.enabled = false; return; }
        if (!fill)
        {
            var go = new GameObject("DFMirrorUndergroundFill"); go.transform.SetParent(root, false);
            fill = go.AddComponent<Light>(); fill.type = LightType.Point; fill.shadows = LightShadows.None; fill.renderMode = LightRenderMode.ForcePixel;
            fill.color = new Color(0.86f, 0.9f, 1f);
        }
        const float up = 12f;
        fill.transform.position = cam.transform.position + Vector3.up * up;
        fill.range = 70f;
        // a 0.3-albedo floor is mid-grey at ~14 lux under the cave eye (EV 3.5): E below = amb x 14 lux
        MirrorHd.PointLightCandela(fill, 0f, amb * 14f * up * up * UndergroundCalib);
        MirrorHd.FillOnly(fill);
        fill.enabled = true;
    }
    readonly List<(float d2, int slot)> shadowPick = new List<(float, int)>();

    /// <summary>Index of the flame with this id (-1 = gone).</summary>
    static int FlameIndex(int id)
    {
        for (int i = 0; i < flames.Count; i++) if (flames[i].id == id) return flames[i].r ? i : -1;
        return -1;
    }

    /// <summary>Lamps pass: a lamp high on a post (Shoal's lightpoles carry their lanterns 6 / 12 m up) must still reach the
    /// street: range at least the height + a pool, intensity grown with the range^2 (URP units, the outdoor path).</summary>
    public static void Elevated(float height, ref float range, ref float intensity)
    {
        if (height < 2.5f) return;
        height = Mathf.Min(height, 14f);
        float r = Mathf.Min(Mathf.Max(range, height * 1.3f + 2f), 22f);
        intensity *= r * r / (range * range); range = r;
    }
    /// <summary>Lamps pass, underground: a post lamp lights the ground under it to ~+1 EV over the cave eye's mid-grey
    /// (~25 lux at the foot) and a pool of ~0.8 x its height around it.</summary>
    public static void ElevatedUnderground(float height, ref float range, ref float candela)
    {
        if (height < 2.5f) return;
        height = Mathf.Min(height, 14f);
        range = Mathf.Min(Mathf.Max(range, height * 1.5f + 3f), 24f);
        candela = Mathf.Max(candela, 25f * height * height);
    }

    /// <summary>Lamps pass: measured calibration of the candela figures below (DFMirrorLampsTest's lamp stage, 2026-11-01): under
    /// the cave eye a lit 0.3-albedo floor renders ~5 EV darker than the photometric estimate (E x 0.3 / pi against the EV100's
    /// mid-grey) - the cavern sun's 17 lux floor too - so the cave was designed ~5 EV too dark and every torch read as a
    /// glimmer. The lamps and the fill are scaled by 2^5 here; the cave eye itself (and what it does to the sky, the flame
    /// sheets and spells) is left as tuned.</summary>
    public const float UndergroundCalib = 32f;

    /// <summary>Lamps pass: a lamp underground in physical units - range (m) and luminous intensity (cd) by type and size.
    /// Under the cave eye (EV 2..7.5, centre 3.5) a 0.3-albedo wall is mid-grey at ~14 lux: a lantern (100 cd at 5 m range) is
    /// mid-grey at ~2.7 m, a torch (250 cd / 8 m) at ~4 m, a brazier (550 cd / 11 m) at ~6 m, a candle (20 cd / 2.5 m) at
    /// ~1.2 m; ~+2 EV right beside the flame, dark again at the range. Intensity grows with range^2 so the pool scales with size.</summary>
    public static void UndergroundParams(Kind kind, float size, out float range, out float candela)
    {
        float r0, c0;
        switch (kind)
        {
            case Kind.Candle: r0 = 2.5f; c0 = 20f; range = Mathf.Clamp(2f + size * 1.5f, 2f, 3.5f); break;
            case Kind.Lantern: r0 = 5f; c0 = 100f; range = Mathf.Clamp(3.5f + size * 2f, 3f, 6f); break;
            default:
                if (size < 1.2f) { r0 = 8f; c0 = 250f; range = Mathf.Clamp(6f + size * 3f, 6f, 10f); }      // torch
                else { r0 = 11f; c0 = 550f; range = Mathf.Clamp(6.5f + size * 2.5f, 8f, 14f); }               // brazier / campfire
                break;
        }
        candela = c0 * (range * range) / (r0 * r0);
    }

    static float Weight(Kind k, float size) => k == Kind.Fire ? (size >= 1.2f ? 6f : 4f) : k == Kind.Lantern ? 2f : 1f;   // bigger flames win over nearer candles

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
