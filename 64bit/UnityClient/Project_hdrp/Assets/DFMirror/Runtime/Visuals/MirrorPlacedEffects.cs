// Effects at the original placed spots (2026-10-30 night, visuals2). Data: Resources/DFMirrorPlacedFx.txt
// (Tools\visuals\make_placed_fx.py from xml-files\zones\dynamic_objects_effects.xml: chimney smoke, volcano / lava smoke, steam,
// torches, fires; insects / birds / fish are left to the ambient particles).
//  - Spatial index: 64 m grid cells of spot indices; the camera's neighbourhood is re-collected twice a second.
//  - Near caps: smoke plumes within 280 m (24 nearest), volcano smoke within 650 m (12), steam within 150 m (8) - far tier below; flicker lights
//    for torches / fires within 45 m (6 nearest that have no flame mesh of their own - MirrorFlameLights already lights those).
//  - Pools: a spot keeps its emitter while it stays in the set (no popping), freed emitters stop emitting and their smoke fades.
//  - Look: soft lit puffs (unlit material, colour from the daylight like the ambient particles), rising and bent by the wind.
//  The game client still draws its own small particles for these effects (v1.3 effects); these are the large atmospheric plumes
//  and the light, which the original never had.
// HDRP pass 6 (owner: effects are part of the world and seen to the view distance): two tiers per kind, cross-faded by distance.
//  - near: one emitter per spot (full plume, turbulence) within S 280 m / V 650 m / T 150 m; its rate eases out over the outer 40 %
//    of that range, so a plume never switches off at an edge; a spot that enters the set close by (load-in, teleport) is
//    pre-simulated (its plume is already standing, no growing column).
//  - far: one shared system per kind emits a few large, slow, long-lived puffs at every spot from ~60 % of the near range out to
//    the view distance (S 1800 m / V view / T 700 m, the nearest 400 / 200 / 80 spots), eased in where the near tier eases out;
//    pre-filled at random ages on load-in / teleport.
//  - the floating origin moves every live puff with the world. Colours are albedo: HDRP lights the puffs with the scene.
// DFMirrorVisuals.ini: placed_effects (master), placed_smoke, placed_steam, placed_lights.
// HDRP pass 7: forge smoke and sparks around Ymir's Tear - every placed fire ('B') in the dwarf land within 2.2 km of the city
// gets a forge spot ('G'): a dark, faster smoke column with sparks (near, 16 nearest within 320 m) and the far smoke tier to
// 1.8 km, so the city reads as a working forge town from the mountains around it. Switch: dwarf_forge_smoke.
using System.Collections.Generic;
using System.Globalization;
using UnityEngine;
using UnityEngine.Rendering;

[DefaultExecutionOrder(-540)]
public class MirrorPlacedEffects : MonoBehaviour
{
    public static MirrorPlacedEffects Instance { get; private set; }
    struct Spot { public char kind; public double x, y, z; }
    Spot[] spots = new Spot[0];
    readonly Dictionary<long, List<int>> grid = new Dictionary<long, List<int>>();
    const float Cell = 64f;
    MirrorEnvironment env;
    Material puffMat, farMat; Texture2D puffTex;

    class Emitter { public ParticleSystem ps, sparks; public int spot = -1; public char kind; public float baseRate, sparkRate; }
    Material sparkMat;
    public int ForgeSpots { get; private set; }
    readonly Dictionary<char, List<Emitter>> pools = new Dictionary<char, List<Emitter>>();
    readonly List<Light> lights = new List<Light>();
    readonly List<int> lightSpots = new List<int>();
    float nextScan;
    public int ActiveEmitters { get; private set; }
    public int ActiveLights { get; private set; }

    void Awake()
    {
        Instance = this;
        env = GetComponent<MirrorEnvironment>();
        Load();
        var refs = MirrorVisualAssets.Get();
        if (refs && refs.particleAlpha)
        {
            puffTex = MakePuff(128);
            puffMat = new Material(refs.particleAlpha) { name = "dfm placed smoke" }; MirrorAtmosphere.SetTex(puffMat, puffTex);
            farMat = new Material(refs.particleAlpha) { name = "dfm placed smoke far" }; MirrorAtmosphere.SetTex(farMat, puffTex); if (farMat.HasProperty("_SoftFade")) farMat.SetFloat("_SoftFade", 6f);
            if (puffMat.HasProperty("_SoftFade")) puffMat.SetFloat("_SoftFade", 1.5f);
        }
        if (refs && refs.particleAdditive) sparkMat = MirrorFx.Mat(refs.particleAdditive, "dfm forge sparks", MirrorFxTextures.Dot, 0.3f);
        Debug.Log($"[DFMirror] placed effects: {spots.Length} spots in {grid.Count} cells, smoke {MirrorVisualSettings.On("placed_smoke")}, steam {MirrorVisualSettings.On("placed_steam")}, lights {MirrorVisualSettings.On("placed_lights")}");
    }

    void OnDestroy() { if (Instance == this) Instance = null; }
    /// <summary>Batch test hook (DFMirrorRegionsTest): load the spots without Awake.</summary>
    public void TestLoad() { if (spots.Length == 0) Load(); }

    static long Key(int x, int z) => ((long)x << 32) ^ (uint)z;

    void Load()
    {
        var ta = Resources.Load<TextAsset>("DFMirrorPlacedFx");
        if (!ta) { Debug.LogWarning("[DFMirror] placed effects: Resources/DFMirrorPlacedFx.txt missing"); return; }
        var list = new List<Spot>();
        foreach (var raw in ta.text.Split('\n'))
        {
            var line = raw.Trim(); if (line.Length == 0 || line[0] == '#') continue;
            var p = line.Split(' '); if (p.Length < 4) continue;
            var s = new Spot { kind = p[0][0], x = double.Parse(p[1], CultureInfo.InvariantCulture), y = double.Parse(p[2], CultureInfo.InvariantCulture), z = double.Parse(p[3], CultureInfo.InvariantCulture) };
            int i = list.Count; list.Add(s);
            long k = Key(Mathf.FloorToInt((float)(s.x / Cell)), Mathf.FloorToInt((float)(s.z / Cell)));
            if (!grid.TryGetValue(k, out var l)) grid[k] = l = new List<int>();
            l.Add(i);
        }
        // HDRP pass 7: forges = the placed fires of the dwarf land around Ymir's Tear (one extra spot of kind 'G' each)
        if (MirrorHd.On && MirrorFx.OnOr("dwarf_forge_smoke", true))
        {
            var ymir = System.Array.Find(MirrorRegions.Capitals, c => c.race == "dwarf");
            int n0 = list.Count;
            for (int i = 0; i < n0; i++)
            {
                var b = list[i]; if (b.kind != 'B') continue;
                double dx = b.x - ymir.x, dz = b.z - ymir.z; if (dx * dx + dz * dz > 2200.0 * 2200.0) continue;
                if (MirrorWorldCells.At(b.x, b.z).dwarf < 0.35f) continue;
                var g = new Spot { kind = 'G', x = b.x, y = b.y, z = b.z };
                int gi = list.Count; list.Add(g); ForgeSpots++;
                long k = Key(Mathf.FloorToInt((float)(g.x / Cell)), Mathf.FloorToInt((float)(g.z / Cell)));
                grid[k].Add(gi);
            }
        }
        spots = list.ToArray();
    }
    static double Lift(char kind) => kind == 'S' ? 0.5 : kind == 'G' ? 1.5 : 0;

    static Texture2D MakePuff(int n)
    {
        var t = new Texture2D(n, n, TextureFormat.RGBA32, true) { name = "dfm smoke puff", wrapMode = TextureWrapMode.Clamp };
        var px = new Color32[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
            {
                float u = (x + 0.5f) / n, v = (y + 0.5f) / n, dx = u * 2 - 1, dy = v * 2 - 1, r = Mathf.Sqrt(dx * dx + dy * dy);
                float noise = 0, amp = 0.5f, f = 2.5f;
                for (int o = 0; o < 4; o++) { noise += Mathf.PerlinNoise(u * f + 31.7f * o, v * f + 11.3f * o) * amp; amp *= 0.5f; f *= 2; }
                float a = Mathf.Clamp01(1 - r); a = a * a * (3 - 2 * a) * Mathf.Clamp01(noise * 1.7f - 0.2f);
                float shade = Mathf.Lerp(0.78f, 1f, Mathf.Clamp01(0.5f + dy * 0.5f));   // lighter top, darker underside
                byte c = (byte)(255 * shade);
                px[y * n + x] = new Color32(c, c, c, (byte)(a * 255));
            }
        t.SetPixels32(px); t.Apply(true, true); return t;
    }

    Emitter MakeEmitter(char kind)
    {
        var go = new GameObject("Mirror Placed " + kind);
        go.transform.SetParent(transform, false);
        var ps = go.AddComponent<ParticleSystem>();
        ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = ps.main; main.loop = true; main.playOnAwake = false; main.simulationSpace = ParticleSystemSimulationSpace.World;
        main.startRotation = new ParticleSystem.MinMaxCurve(0, Mathf.PI * 2);
        var sh = ps.shape; sh.enabled = true; sh.shapeType = ParticleSystemShapeType.Sphere;
        var em = ps.emission;
        float rate, life, s0, s1, up, maxN; Color c0, c1;
        switch (kind)
        {
            case 'V': rate = 1.6f; life = 26; s0 = 6; s1 = 34; up = 2.6f; maxN = 60; sh.radius = 4f; c0 = new Color(0.36f, 0.33f, 0.31f, 0.5f); c1 = new Color(0.42f, 0.40f, 0.39f, 0f); break;
            case 'T': rate = 7f; life = 4.5f; s0 = 0.6f; s1 = 4.5f; up = 2.2f; maxN = 40; sh.radius = 0.5f; c0 = new Color(0.95f, 0.96f, 0.98f, 0.45f); c1 = new Color(1f, 1f, 1f, 0f); break;
            case 'G': rate = 2.6f; life = 15; s0 = 1.0f; s1 = 8.5f; up = 2.0f; maxN = 50; sh.radius = 0.5f; c0 = new Color(0.30f, 0.29f, 0.28f, 0.42f); c1 = new Color(0.40f, 0.40f, 0.40f, 0f); break;   // forge: darker, faster
            default: rate = 2.4f; life = 14; s0 = 0.9f; s1 = 7.5f; up = 1.3f; maxN = 45; sh.radius = 0.35f; c0 = new Color(0.50f, 0.49f, 0.48f, 0.42f); c1 = new Color(0.62f, 0.62f, 0.62f, 0f); break;
        }
        if (MirrorHd.On) { float rk = Mathf.Clamp(MirrorVisualSettings.Float("regional_effects_strength", 1.7f), 0f, 4f); rate *= rk; maxN *= rk; s1 *= Mathf.Lerp(1f, 1.35f, Mathf.Clamp01(rk - 1)); }   // HDRP client: denser, larger plumes
        em.rateOverTime = rate;
        main.startLifetime = new ParticleSystem.MinMaxCurve(life * 0.8f, life * 1.2f);
        main.startSpeed = new ParticleSystem.MinMaxCurve(up * 0.6f, up);
        main.startSize = new ParticleSystem.MinMaxCurve(s0 * 0.8f, s0 * 1.2f);
        main.maxParticles = (int)maxN;
        sh.rotation = new Vector3(-90, 0, 0); sh.shapeType = ParticleSystemShapeType.Cone; sh.angle = 8;
        var sz = ps.sizeOverLifetime; sz.enabled = true; sz.size = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.Linear(0, 1, 1, s1 / s0));
        var col = ps.colorOverLifetime; col.enabled = true;
        var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) },
                  new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 0.08f), new GradientAlphaKey(0.7f, 0.5f), new GradientAlphaKey(0, 1) });
        col.color = g;
        main.startColor = c0;
        var rot = ps.rotationOverLifetime; rot.enabled = true; rot.z = new ParticleSystem.MinMaxCurve(-0.25f, 0.25f);
        var vel = ps.velocityOverLifetime; vel.enabled = true; vel.space = ParticleSystemSimulationSpace.World; vel.x = 0; vel.y = 0; vel.z = 0;
        var lim = ps.limitVelocityOverLifetime; lim.enabled = true; lim.limit = up * 1.6f; lim.dampen = 0.05f;
        var n = ps.noise; n.enabled = true; n.strength = kind == 'T' ? 0.4f : 0.6f; n.frequency = 0.2f; n.scrollSpeed = 0.15f; n.quality = ParticleSystemNoiseQuality.Low;
        var r = ps.GetComponent<ParticleSystemRenderer>();
        r.sharedMaterial = puffMat; r.shadowCastingMode = ShadowCastingMode.Off; r.receiveShadows = false;
        r.lightProbeUsage = LightProbeUsage.Off; r.reflectionProbeUsage = ReflectionProbeUsage.Off;
        r.renderMode = ParticleSystemRenderMode.Billboard; r.maxParticleSize = 2f; r.sortingFudge = 10;
        ParticleSystem sparks = null; float sparkRate = 0;
        if (kind == 'G' && sparkMat)
        {
            // forge sparks: short-lived glowing flecks thrown up out of the fire (self-lit)
            var sgo = new GameObject("sparks"); sgo.transform.SetParent(go.transform, false);
            sparks = sgo.AddComponent<ParticleSystem>(); sparks.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
            var sm = sparks.main; sm.loop = true; sm.playOnAwake = false; sm.simulationSpace = ParticleSystemSimulationSpace.World; sm.maxParticles = 80;
            sm.startLifetime = new ParticleSystem.MinMaxCurve(1.2f, 2.6f); sm.startSpeed = new ParticleSystem.MinMaxCurve(1.5f, 3.5f); sm.startSize = new ParticleSystem.MinMaxCurve(0.025f, 0.055f);
            sm.startColor = new Color(1f, 0.62f, 0.25f, 1f); sm.gravityModifier = 0.25f;
            var ssh = sparks.shape; ssh.enabled = true; ssh.shapeType = ParticleSystemShapeType.Cone; ssh.angle = 22; ssh.radius = 0.4f; ssh.rotation = new Vector3(-90, 0, 0);
            var sem = sparks.emission; sparkRate = 14f; sem.rateOverTime = sparkRate;
            var scol = sparks.colorOverLifetime; scol.enabled = true; var sg = new Gradient();
            sg.SetKeys(new[] { new GradientColorKey(new Color(1f, 0.85f, 0.55f), 0), new GradientColorKey(new Color(1f, 0.35f, 0.08f), 0.6f), new GradientColorKey(new Color(0.4f, 0.05f, 0f), 1) },
                       new[] { new GradientAlphaKey(1, 0), new GradientAlphaKey(0.9f, 0.5f), new GradientAlphaKey(0, 1) });
            scol.color = sg;
            var sn = sparks.noise; sn.enabled = true; sn.strength = 0.8f; sn.frequency = 0.6f; sn.quality = ParticleSystemNoiseQuality.Low;
            var sr = sparks.GetComponent<ParticleSystemRenderer>(); sr.sharedMaterial = sparkMat; sr.shadowCastingMode = ShadowCastingMode.Off; sr.receiveShadows = false;
            sr.lightProbeUsage = LightProbeUsage.Off; sr.reflectionProbeUsage = ReflectionProbeUsage.Off; sr.maxParticleSize = 0.01f;
        }
        go.SetActive(false);
        return new Emitter { ps = ps, sparks = sparks, kind = kind, baseRate = rate, sparkRate = sparkRate };
    }

    // ------------------------------------------------------------------ far tier (HDRP pass 6)
    class Far { public ParticleSystem ps; public char kind; public float rate, life, size0, size1, up; public readonly List<(int spot, float w)> spots = new List<(int, float)>(); public float acc; public bool primed; }
    readonly Dictionary<char, Far> far = new Dictionary<char, Far>();
    public int FarSpots { get { int n = 0; foreach (var f in far.Values) n += f.spots.Count; return n; } }
    public int FarParticles { get { int n = 0; foreach (var f in far.Values) if (f.ps) n += f.ps.particleCount; return n; } }
    public int NearParticles { get { int n = 0; foreach (var pl in pools.Values) foreach (var e in pl) if (e.ps) n += e.ps.particleCount; return n; } }
    public int Prewarmed { get; private set; }
    Vector3 lastShift; bool shiftInit; Vector3 lastCamD; bool camInit;
    ParticleSystem.Particle[] shiftBuf;

    static float NearRange(char kind) => kind == 'V' ? 650f : kind == 'T' ? 150f : kind == 'G' ? 320f : 280f;
    static float FarRange(char kind, float view) => kind == 'V' ? view : kind == 'T' ? Mathf.Min(700f, view) : Mathf.Min(1800f, view);

    Far MakeFar(char kind)
    {
        var f = new Far { kind = kind };
        switch (kind)
        {
            case 'V': f.rate = 0.12f; f.life = 45f; f.size0 = 14f; f.size1 = 60f; f.up = 2.0f; break;
            case 'T': f.rate = 0.6f; f.life = 7f; f.size0 = 1.5f; f.size1 = 8f; f.up = 1.6f; break;
            case 'G': f.rate = 0.3f; f.life = 20f; f.size0 = 3f; f.size1 = 15f; f.up = 1.5f; break;
            default: f.rate = 0.25f; f.life = 22f; f.size0 = 3f; f.size1 = 16f; f.up = 1.0f; break;
        }
        var go = new GameObject("Mirror Placed far " + kind); go.transform.SetParent(transform, false);
        var ps = go.AddComponent<ParticleSystem>(); ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = ps.main; main.loop = true; main.playOnAwake = false; main.simulationSpace = ParticleSystemSimulationSpace.World; main.startSpeed = 0;
        main.maxParticles = kind == 'S' ? 4000 : kind == 'V' ? 3500 : kind == 'G' ? 2500 : 1200; main.cullingMode = ParticleSystemCullingMode.AlwaysSimulate;
        var em = ps.emission; em.enabled = false; var sh = ps.shape; sh.enabled = false;
        var sz = ps.sizeOverLifetime; sz.enabled = true; sz.size = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.Linear(0, 1, 1, f.size1 / f.size0));
        var col = ps.colorOverLifetime; col.enabled = true;
        var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) },
                  new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 0.1f), new GradientAlphaKey(0.6f, 0.5f), new GradientAlphaKey(0, 1) });
        col.color = g;
        var vel = ps.velocityOverLifetime; vel.enabled = true; vel.space = ParticleSystemSimulationSpace.World; vel.x = 0; vel.y = 0; vel.z = 0;
        var rot = ps.rotationOverLifetime; rot.enabled = true; rot.z = new ParticleSystem.MinMaxCurve(-0.1f, 0.1f);
        var r = ps.GetComponent<ParticleSystemRenderer>();
        r.sharedMaterial = farMat ? farMat : puffMat; r.shadowCastingMode = ShadowCastingMode.Off; r.receiveShadows = false;
        r.lightProbeUsage = LightProbeUsage.Off; r.reflectionProbeUsage = ReflectionProbeUsage.Off;
        r.renderMode = ParticleSystemRenderMode.Billboard; r.maxParticleSize = 0.5f; r.sortingFudge = 20;
        go.SetActive(false);
        f.ps = ps;
        return f;
    }

    /// <summary>Spots of one kind for the far tier, weighted by the cross-fade (refreshed with the near set, twice a second).</summary>
    void CollectFar(char kind, double cx, double cz, float view, int max, bool allowed)
    {
        if (!far.TryGetValue(kind, out var f)) far[kind] = f = MakeFar(kind);
        f.spots.Clear();
        if (!allowed) return;
        float rn = NearRange(kind), rf = FarRange(kind, view);
        if (rf <= rn * 0.6f) return;
        // spots that have a near emitter ease from it into the far tier; spots beyond the near cap (a dense volcano field) get the far tier at full
        var near = new HashSet<int>(); if (pools.TryGetValue(kind, out var pl)) foreach (var e in pl) if (e.spot >= 0) near.Add(e.spot);
        Collect(cx, cz, rf, kind.ToString(), max + near.Count, found);
        foreach (var (d2, i) in found)
        {
            float d = Mathf.Sqrt(d2);
            float w = (near.Contains(i) ? Mathf.SmoothStep(0, 1, Mathf.InverseLerp(rn * 0.6f, rn, d)) : 1f) * (1 - Mathf.SmoothStep(0, 1, Mathf.InverseLerp(rf * 0.85f, rf, d)));
            if (w > 0.01f) f.spots.Add((i, w));
        }
    }

    void TickFar(Far f, Color tint, Vector3 wind, float dt, bool teleported)
    {
        if (!f.ps) return;
        bool want = f.spots.Count > 0;
        if (!want && f.ps.particleCount == 0) { if (f.ps.gameObject.activeSelf) f.ps.gameObject.SetActive(false); f.primed = false; return; }
        if (!f.ps.gameObject.activeSelf) { f.ps.gameObject.SetActive(true); f.ps.Play(); }
        var vel = f.ps.velocityOverLifetime; vel.x = wind.x; vel.z = wind.z;
        if (!want) return;
        var ep = new ParticleSystem.EmitParams();
        float rk = MirrorHd.On ? Mathf.Clamp(MirrorVisualSettings.Float("regional_effects_strength", 1.7f), 0f, 4f) : 1f;
        if (!f.primed || teleported)
        {
            // load-in / teleport: the far plumes are already standing (random ages), not growing from nothing
            f.primed = true; Prewarmed++;
            int max = f.ps.main.maxParticles, have = f.ps.particleCount;
            if (shiftBuf == null || shiftBuf.Length < max) shiftBuf = new ParticleSystem.Particle[max];
            int n = f.ps.GetParticles(shiftBuf);
            foreach (var (spot, w) in f.spots)
            {
                int count = Mathf.RoundToInt(f.rate * rk * w * f.life * 0.8f);
                for (int j = 0; j < count && n < max; j++)
                {
                    float life = f.life * Random.Range(0.8f, 1.2f), age = Random.value * life * 0.95f;
                    var s = spots[spot];
                    var up = new Vector3(Random.Range(-0.15f, 0.15f), f.up * Random.Range(0.6f, 1f), Random.Range(-0.15f, 0.15f));
                    var q = new ParticleSystem.Particle
                    {
                        position = MirrorOrigin.ToUnity(s.x, s.y + Lift(f.kind), s.z) + (up + wind) * age,
                        velocity = up, startLifetime = life, remainingLifetime = life - age,
                        startSize = f.size0 * Random.Range(0.8f, 1.2f), startColor = tint, rotation = Random.value * 360f, randomSeed = (uint)Random.Range(1, int.MaxValue),
                    };
                    shiftBuf[n++] = q;
                }
            }
            f.ps.SetParticles(shiftBuf, n);
            return;
        }
        foreach (var (spot, w) in f.spots)
        {
            f.acc += f.rate * rk * w * dt;
            while (f.acc >= 1f)
            {
                f.acc -= 1f;
                var s = spots[spot];
                ep.position = MirrorOrigin.ToUnity(s.x, s.y + Lift(f.kind), s.z) + Random.insideUnitSphere * (f.kind == 'V' ? 3f : 0.4f);
                ep.velocity = new Vector3(Random.Range(-0.15f, 0.15f), f.up * Random.Range(0.6f, 1f), Random.Range(-0.15f, 0.15f));
                ep.startLifetime = f.life * Random.Range(0.8f, 1.2f); ep.startSize = f.size0 * Random.Range(0.8f, 1.2f);
                ep.startColor = tint; ep.rotation = Random.value * 360f;
                f.ps.Emit(ep, 1);
            }
        }
    }

    void ShiftParticles(ParticleSystem ps, Vector3 d)
    {
        if (!ps || ps.particleCount == 0) return;
        int max = ps.main.maxParticles;
        if (shiftBuf == null || shiftBuf.Length < max) shiftBuf = new ParticleSystem.Particle[max];
        int n = ps.GetParticles(shiftBuf);
        for (int i = 0; i < n; i++) shiftBuf[i].position -= d;
        ps.SetParticles(shiftBuf, n);
    }

    // per-kind colours of the last scan (the far tier emits every frame)
    readonly Dictionary<char, Color> farTint = new Dictionary<char, Color>(); readonly Dictionary<char, Vector3> farWind = new Dictionary<char, Vector3>();
    bool teleportPending;

    readonly List<(float d, int i)> found = new List<(float, int)>();

    void Collect(double cx, double cz, float radius, string kinds, int max, List<(float d, int i)> outList)
    {
        outList.Clear();
        int r = Mathf.CeilToInt(radius / Cell);
        int gx = Mathf.FloorToInt((float)(cx / Cell)), gz = Mathf.FloorToInt((float)(cz / Cell));
        float r2 = radius * radius;
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++)
            {
                if (!grid.TryGetValue(Key(gx + dx, gz + dz), out var l)) continue;
                foreach (var i in l)
                {
                    var s = spots[i];
                    if (kinds.IndexOf(s.kind) < 0) continue;
                    float d = (float)((s.x - cx) * (s.x - cx) + (s.z - cz) * (s.z - cz));
                    if (d < r2) outList.Add((d, i));
                }
            }
        if (outList.Count > max) { outList.Sort((a, b) => a.d.CompareTo(b.d)); outList.RemoveRange(max, outList.Count - max); }
    }

    void Assign(char kind, List<(float d, int i)> want, Color tint, Vector3 wind)
    {
        float rn = NearRange(kind);
        if (!pools.TryGetValue(kind, out var pool)) pools[kind] = pool = new List<Emitter>();
        var wanted = new HashSet<int>(); foreach (var w in want) wanted.Add(w.i);
        // free emitters whose spot left the set
        foreach (var e in pool) if (e.spot >= 0 && !wanted.Contains(e.spot)) { e.spot = -1; var em = e.ps.emission; em.enabled = false; if (e.sparks) { var se = e.sparks.emission; se.enabled = false; } }
        var have = new HashSet<int>(); foreach (var e in pool) if (e.spot >= 0) have.Add(e.spot);
        foreach (var w in want)
        {
            if (have.Contains(w.i)) continue;
            Emitter free = null;
            foreach (var e in pool) if (e.spot < 0 && e.ps.particleCount == 0) { free = e; break; }
            if (free == null) { free = MakeEmitter(kind); pool.Add(free); }
            free.spot = w.i;
            var s = spots[w.i];
            free.ps.transform.position = MirrorOrigin.ToUnity(s.x, s.y + Lift(kind), s.z);
            free.ps.gameObject.SetActive(true);
            var em = free.ps.emission; em.enabled = true;
            if (free.sparks) { var se = free.sparks.emission; se.enabled = true; }
            free.ps.Play();
            // a plume that appears close by (load-in, teleport, a new tile) is already standing: pre-simulate its life
            if (Mathf.Sqrt(w.d) < rn * 0.6f) { var m0 = free.ps.main; free.ps.Simulate(m0.startLifetime.constantMax * 0.9f, true, false, false); free.ps.Play(); Prewarmed++; }
        }
        var dist = new Dictionary<int, float>(); foreach (var w in want) dist[w.i] = Mathf.Sqrt(w.d);
        int active = 0;
        foreach (var e in pool)
        {
            if (e.spot < 0 && e.ps.particleCount == 0 && (!e.sparks || e.sparks.particleCount == 0)) { if (e.ps.gameObject.activeSelf) e.ps.gameObject.SetActive(false); continue; }
            active++;
            if (e.spot >= 0) { var s = spots[e.spot]; e.ps.transform.position = MirrorOrigin.ToUnity(s.x, s.y + Lift(kind), s.z); }
            var m = e.ps.main; var c = m.startColor.color; m.startColor = new Color(tint.r, tint.g, tint.b, c.a);
            // near rate eases out over the outer 40 % of the near range (the far tier eases in there)
            if (e.spot >= 0 && dist.TryGetValue(e.spot, out float dd))
            {
                float ease = 1 - Mathf.SmoothStep(0, 1, Mathf.InverseLerp(rn * 0.6f, rn, dd));
                var emr = e.ps.emission; emr.rateOverTimeMultiplier = e.baseRate * ease;
                if (e.sparks) { var se = e.sparks.emission; se.rateOverTimeMultiplier = e.sparkRate * (1 - Mathf.SmoothStep(0, 1, Mathf.InverseLerp(60f, 140f, dd))); }   // sparks are small: near only
            }
            var v = e.ps.velocityOverLifetime; v.x = wind.x; v.z = wind.z;
        }
        ActiveEmitters += active;
    }

    void LateUpdate()
    {
        var r = MirrorReader.Instance;
        var cam = Camera.main;
        if (!env || !cam || spots.Length == 0 || !(r && r.HasFrame && r.Current.InWorld)) return;
        // floating origin: every live puff moves with the world; a teleport re-fills the far tier
        var sh = MirrorOriginOffset.Get(out _, out _, out _);
        if (!shiftInit) { lastShift = sh; shiftInit = true; }
        if (sh != lastShift)
        {
            var d = sh - lastShift; lastShift = sh;
            foreach (var pl in pools.Values) foreach (var e in pl) { ShiftParticles(e.ps, d); if (e.sparks) ShiftParticles(e.sparks, d); }
            foreach (var f in far.Values) ShiftParticles(f.ps, d);
        }
        var camD = cam.transform.position + sh;
        if (camInit && (camD - lastCamD).sqrMagnitude > 150f * 150f) { teleportPending = true; nextScan = 0; }
        lastCamD = camD; camInit = true;
        float dtF = Mathf.Min(Time.deltaTime, 0.1f);
        if (Time.unscaledTime < nextScan)
        {
            foreach (var f in far.Values) TickFar(f, farTint.TryGetValue(f.kind, out var ft) ? ft : Color.gray, farWind.TryGetValue(f.kind, out var fw) ? fw : Vector3.zero, dtF, false);
            UpdateLights(cam); return;
        }
        nextScan = Time.unscaledTime + 0.5f;
        var h = r.Current;
        bool under = env.Underground > 0.5f || r.ClientSceneActive;
        float day = env.DayI;
        float light = Mathf.Lerp(0.09f, 1f, day) * Mathf.Lerp(1, 0.65f, env.LastOvercast);
        Vector3 windDir = new Vector3(0.92f, 0, 0.39f); float wind = Mathf.Clamp01(0.2f + 0.6f * env.StormI + 0.3f * env.RainI);
#if ENVIRO_3
        var me = MirrorEnviro.Instance; if (me && me.Running) { windDir = me.WindDir.normalized; wind = Mathf.Clamp01(me.Wind); }
#endif
        var hw = MirrorHdWeather.Instance; if (hw) { windDir = hw.WindDir.normalized; wind = Mathf.Clamp01(hw.Wind); }
        if (!MirrorVisualSettings.On("wind")) wind = 0.1f;
        ActiveEmitters = 0;
        var tmp = found;
        float view = Mathf.Clamp(cam.farClipPlane, 200f, 6000f);
        bool hd = MirrorHd.On;
        // HDRP: albedo only - the particle shader lights the smoke with the scene (no own day / night factor)
        Color sC = hd ? new Color(0.62f, 0.61f, 0.60f) : new Color(0.62f, 0.61f, 0.60f) * Mathf.Lerp(0.5f, 1f, day) * light;
        Color vC = hd ? new Color(0.46f, 0.42f, 0.40f) : new Color(0.46f, 0.42f, 0.40f) * Mathf.Max(light, 0.18f);
        Color tC = hd ? new Color(0.9f, 0.92f, 0.95f) : new Color(0.9f, 0.92f, 0.95f) * Mathf.Max(light, 0.12f);
        Vector3 sW = windDir * Mathf.Lerp(0.4f, 5f, wind), vW = windDir * Mathf.Lerp(0.6f, 6f, wind), tW = windDir * Mathf.Lerp(0.3f, 3f, wind);
        bool smokeOn = puffMat && MirrorVisualSettings.On("placed_smoke") && !under, steamOn = puffMat && MirrorVisualSettings.On("placed_steam") && !under;
        if (smokeOn)
        {
            Collect(h.camX, h.camZ, NearRange('S'), "S", 24, tmp); Assign('S', tmp, sC, sW);
            Collect(h.camX, h.camZ, NearRange('V'), "V", 12, tmp); Assign('V', tmp, vC, vW);
        }
        else { tmp.Clear(); Assign('S', tmp, Color.white, Vector3.zero); Assign('V', tmp, Color.white, Vector3.zero); }
        if (steamOn) { Collect(h.camX, h.camZ, NearRange('T'), "T", 8, tmp); Assign('T', tmp, tC, tW); }
        else { tmp.Clear(); Assign('T', tmp, Color.white, Vector3.zero); }
        // HDRP pass 7: forge smoke + sparks (dwarf city)
        Color gC = new Color(0.34f, 0.33f, 0.32f); Vector3 gW = windDir * Mathf.Lerp(0.5f, 5.5f, wind);
        bool forgeOn = smokeOn && ForgeSpots > 0;
        if (forgeOn) { Collect(h.camX, h.camZ, NearRange('G'), "G", 16, tmp); Assign('G', tmp, gC, gW); }
        else { tmp.Clear(); Assign('G', tmp, Color.white, Vector3.zero); }
        bool farOn = MirrorFx.OnOr("placed_far", true);
        CollectFar('S', h.camX, h.camZ, view, 400, smokeOn && farOn); CollectFar('V', h.camX, h.camZ, view, 200, smokeOn && farOn); CollectFar('T', h.camX, h.camZ, view, 80, steamOn && farOn);
        if (ForgeSpots > 0) CollectFar('G', h.camX, h.camZ, view, 300, forgeOn && farOn);
        farTint['S'] = new Color(sC.r, sC.g, sC.b, 0.40f); farTint['V'] = new Color(vC.r, vC.g, vC.b, 0.45f); farTint['T'] = new Color(tC.r, tC.g, tC.b, 0.35f); farTint['G'] = new Color(gC.r, gC.g, gC.b, 0.40f);
        farWind['S'] = sW; farWind['V'] = vW; farWind['T'] = tW; farWind['G'] = gW;
        foreach (var f in far.Values) TickFar(f, farTint[f.kind], farWind[f.kind], dtF, teleportPending);
        teleportPending = false;

        // flicker lights at torches / fires without a flame mesh of their own
        lightSpots.Clear();
        if (MirrorVisualSettings.On("placed_lights") && !under)
        {
            Collect(h.camX, h.camZ, 45, "FB", 16, tmp);
            tmp.Sort((a, b) => a.d.CompareTo(b.d));
            foreach (var t in tmp)
            {
                if (lightSpots.Count >= 6) break;
                var s = spots[t.i];
                var p = MirrorOrigin.ToUnity(s.x, s.y, s.z);
                if (Mathf.Abs((float)(s.y - h.camY)) > 60) continue;
                if (HasFlameNear(p, 2.5f)) continue;
                lightSpots.Add(t.i);
            }
        }
        UpdateLights(cam);
    }

    static bool HasFlameNear(Vector3 p, float r)
    {
        int n = MirrorFlameLights.FlameCount; float r2 = r * r;
        for (int i = 0; i < n; i++) if (MirrorFlameLights.TryGetFlame(i, out var fp, out _) && (fp - p).sqrMagnitude < r2) return true;
        return false;
    }

    void UpdateLights(Camera cam)
    {
        while (lights.Count < lightSpots.Count)
        {
            var go = new GameObject("Mirror Placed Flame Light"); go.transform.SetParent(transform, false);
            var l = go.AddComponent<Light>(); l.type = LightType.Point; l.shadows = LightShadows.None; l.renderMode = LightRenderMode.ForcePixel;
            lights.Add(l);
        }
        var sun = RenderSettings.sun;
        float day = MirrorHd.On ? MirrorHd.Daylight : sun && sun.enabled ? Mathf.Clamp01(sun.intensity * Mathf.Max(sun.color.r, Mathf.Max(sun.color.g, sun.color.b)) / 1.5f) : 0;
        float k = Mathf.Lerp(1f, 0.3f, day);
        // HDRP: a flame-less placed light in daylight became a white-hot spot on the ground (candela from the daylight light scale
        // at a few dm from the surface); in HDRP these lights only burn from dusk to dawn
        if (MirrorHd.On) k *= Mathf.Clamp01(1f - day * 2.5f);
        float time = Time.time;
        int on = 0;
        for (int i = 0; i < lights.Count; i++)
        {
            var l = lights[i];
            if (i >= lightSpots.Count) { if (l.enabled) l.enabled = false; continue; }
            var s = spots[lightSpots[i]];
            bool torch = s.kind == 'F';
            float phase = (float)((s.x * 12.9898 + s.z * 78.233) % 100.0);
            float fl = 1 + (torch ? 0.18f : 0.24f) * ((Mathf.PerlinNoise(time * 6.3f + phase, phase) - 0.5f) * 1.4f + (Mathf.PerlinNoise(time * 17f, phase + 3.1f) - 0.5f) * 0.6f);
            MirrorFlameLights.Params(MirrorFlameLights.Kind.Fire, torch ? 0.6f : 1.4f, out var color, out float range, out float intensity, out float lift);
            l.transform.position = MirrorOrigin.ToUnity(s.x, s.y, s.z) + new Vector3(0, lift + (torch ? 0.3f : 0.4f), 0);
            // lamps pass: underground (caves, dungeons) the same physical torch / fire as MirrorFlameLights' lamps
            MirrorFlameLights.UndergroundParams(MirrorFlameLights.Kind.Fire, torch ? 0.6f : 1.4f, out float ugRange, out float ugCd);
            float ug = MirrorHd.On ? MirrorHd.UndergroundT : 0f;
            l.color = color; l.range = Mathf.Lerp(range, ugRange * Mathf.Clamp(MirrorVisualSettings.Float("underground_lamp_range", 2.2f), 0.25f, 3f), ug);
            MirrorHd.PointLightCandela(l, intensity * k * fl, ugCd * MirrorFlameLights.UndergroundCalib * Mathf.Clamp(MirrorVisualSettings.Float("underground_lamp_intensity", 0.7f), 0f, 8f) * fl);
            l.enabled = k > 0.001f; if (l.enabled) on++;
        }
        ActiveLights = on;
    }
}
