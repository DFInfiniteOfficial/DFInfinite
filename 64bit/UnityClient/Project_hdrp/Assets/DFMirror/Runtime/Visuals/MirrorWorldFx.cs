// HDRP pass 6 (2026-10-30): world-anchored effect fields - "it shouldn't be spawning with the character, it should just be part of
// the living breathing world" and "all these visuals should be seen as far as the rest of the player's view distance".
//
// A field is ONE world-space ParticleSystem whose particles are born at world points, never in a box that rides on the camera:
//  - Where: every candidate point is weighted by the region of its own 64 m world cell (MirrorWorldCells: snow share, Niflheim,
//    volcanic land, Alfar land, autumn forest, coast, the region mood's mist / fireflies / ash ...), so an effect exists where it
//    belongs - the vapour lies over the Alfar marsh ahead whether or not the player stands in it, the blizzard stops at
//    Niflheim's shore, ash falls over the volcano you are walking towards.
//  - Height: each particle is born on the terrain under its own point (MirrorGround) + its band, falling ones die where they
//    meet the ground; ground-hugging sheets are re-seated on the terrain every frame (spindrift, spray).
//  - Streaming: points are drawn around the viewer with a radial density that is flat to nearR and eases to 0 at farR (no
//    bubble edge), importance-sampled (cheap) - the population is stationary in world space: walking or running only changes
//    which far cells get new particles; nothing moves with the camera. A far tier starts where the near tier fades (innerR).
//  - Level of detail: beyond sizeGrowStart the sprites grow (x sizeGrowFar at farR) while the density drops with 1/size^2: the
//    screen coverage stays even out to the view distance with few particles (near = many small, far = few large).
//  - No pop: a field that starts (load-in, teleport, a far arrival) is pre-filled with its whole standing population at random
//    ages; particles that leave the range live their life out and fade (colour-over-life fades in and out).
//  - Floating origin: when MirrorWorldStreamer moves the Unity origin, every live particle moves with the world.
//  - Light: the HDRP particle shaders light every sprite with the scene's ambient probe + the one sun / moon (DFMParticleLight);
//    colours given here are albedo, never day / night factors.
using System;
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.Rendering;

/// <summary>Region facts of one 64 m world cell (cached; the regions are static data).</summary>
public struct FxCell
{
    public float snow, niflheim, cold, blizzard, volcanic, ash, alfar, autumn, forest, coast, mist, fireflies;
    public float human, dwarf, mahirim, mirdain, ork;   // HDRP pass 7: race land shares ("<Race> Land" music areas, bilinear: ~1 km borders)
    public float mirdainCity;                           // HDRP pass 8: the Mirdain capital's influence (1 inside ~800 m, 0 by ~1.8 km)
    public bool valid;
}

/// <summary>64 m world-cell cache of MirrorRegions samples (Darkfall coordinates), with the weather-relevant derived values.</summary>
public static class MirrorWorldCells
{
    public const float Size = 64f;
    static readonly Dictionary<long, FxCell> cache = new Dictionary<long, FxCell>();
    public static int Count => cache.Count;
    static long Key(int x, int z) => ((long)x << 32) ^ (uint)z;

    /// <summary>HDRP pass 6: the region share is bilinear between 1024 m tile centres, so inside an island tile next to the sea
    /// it falls to ~0.94 at 64 m and ~0.5 at the tile edge; a linear rule let a few % of the rain through on Niflheim. The
    /// blizzard / cold share saturates instead: full from a share of 0.45, gone below 0.1 - the island is ALL blizzard, the
    /// border sits between the tiles.</summary>
    public static float NiflheimShare(float s) => Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.1f, 0.45f, s));
    /// <summary>0 open land .. 1 forest (from the tile's tree density).</summary>
    public static float ForestStep(float forest) => Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.1f, 0.5f, forest));

    public static FxCell At(double x, double z)
    {
        int ix = (int)Math.Floor(x / Size), iz = (int)Math.Floor(z / Size);
        long k = Key(ix, iz);
        if (cache.TryGetValue(k, out var c)) return c;
        if (cache.Count > 60000) cache.Clear();
        var s = MirrorRegions.Sample((ix + 0.5) * Size, (iz + 0.5) * Size);
        c = new FxCell { valid = s.valid };
        if (s.valid)
        {
            bool regionOn = MirrorVisualSettings.On("region_weather");
            c.snow = s.snow; c.niflheim = s.niflheim; c.volcanic = s.volcanic; c.alfar = Mathf.Clamp01(Mathf.Max(s.alfar * 1.5f, (s.race != null && s.race.Length > 2 ? s.race[2] : 0) * 0.8f));
            c.autumn = Mathf.Clamp01(s.autumn * 1.6f) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.1f, 0.5f, s.forest));
            c.forest = s.forest; c.coast = Mathf.Clamp01(s.coast);
            c.mist = s.mood.mist; c.fireflies = s.mood.fireflies; c.ash = s.mood.ash;
            c.blizzard = regionOn ? NiflheimShare(s.niflheim) * Mathf.Clamp01(MirrorVisualSettings.Float("niflheim_blizzard", 1f)) : 0;
            float coldRain = regionOn && MirrorVisualSettings.On("cold_rain_to_snow") ? Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.35f, 0.75f, s.snow)) : 0;
            c.cold = Mathf.Max(coldRain, c.blizzard);
            if (s.race != null && s.race.Length >= 6) { c.human = s.race[0]; c.dwarf = s.race[1]; c.mahirim = s.race[3]; c.mirdain = s.race[4]; c.ork = s.race[5]; }
            c.mirdainCity = s.capital == "Charybdis" ? s.capitalWeight : 0;
        }
        cache[k] = c;
        return c;
    }
}

/// <summary>Terrain height under a Unity-space point; the active terrain list is fetched once per frame.</summary>
public static class MirrorGround
{
    static Terrain[] terrains = new Terrain[0]; static int frame = -1; static int last;
    public static Terrain[] Terrains { get { Refresh(); return terrains; } }
    static void Refresh() { if (frame == Time.frameCount) return; frame = Time.frameCount; terrains = Terrain.activeTerrains; }

    /// <summary>Ground height at (x, z) in Unity space, or <paramref name="fallback"/> where no terrain is loaded.</summary>
    public static float Height(float x, float z, float fallback)
    {
        Refresh();
        int n = terrains.Length;
        for (int j = 0; j < n; j++)
        {
            int i = (last + j) % n;   // the previous hit first (neighbouring points share a tile)
            var t = terrains[i];
            if (!t) continue;
            var d = t.terrainData; if (!d) continue;
            var tp = t.GetPosition(); var size = d.size;
            if (x < tp.x || x > tp.x + size.x || z < tp.z || z > tp.z + size.z) continue;
            last = i;
            return t.SampleHeight(new Vector3(x, 0, z)) + tp.y;
        }
        return fallback;
    }
}

/// <summary>Unity origin offset (Darkfall = Unity + offset), from the world streamer or the fixed-scene origin.</summary>
public static class MirrorOriginOffset
{
    public static Vector3 Get(out double ox, out double oy, out double oz)
    {
        if (MirrorOrigin.Streamer) { var s = MirrorOrigin.Streamer.worldShift; ox = s.x; oy = s.y; oz = s.z; }
        else { ox = MirrorOrigin.X; oy = MirrorOrigin.Y; oz = MirrorOrigin.Z; }
        return new Vector3((float)ox, (float)oy, (float)oz);
    }
}

/// <summary>Per-frame inputs of every field.</summary>
public struct FxCtx
{
    public Vector3 cam;          // Unity space
    public double ox, oy, oz;    // origin offset (Darkfall = Unity + offset)
    public float dt;
    public Vector3 wind;         // horizontal wind velocity (m/s), Unity space
    public float viewDistance;   // the player's view distance (camera far plane, the client's own)
    public float seaLevelY;      // sea level in Unity space
    public float quality;        // count scale of the quality preset
}

public sealed class MirrorFxField
{
    public enum HeightMode { Band, Fall, Sea }

    // ---- spec (set once by the owner)
    public string name;
    public float innerR = 0, innerFull = 0;          // far tiers: no particles inside innerR, full density from innerFull
    public float nearR = 30, farR = 60;              // full density to nearR, eased to 0 at farR
    public float sizeGrowStart = 1e9f, sizeGrowFar = 1f;
    public float density = 0.01f;                    // standing particles per m^2 at weight 1 (inside nearR, before growth)
    public float wMax = 1f;                          // largest weight the weight function returns (rejection sampling)
    public float life0 = 2, life1 = 3;
    public float size0 = 0.1f, size1 = 0.2f;
    public float aspect = 0;                         // > 0: 3D size, height = width * aspect (vertical sheets)
    public float liftBySize = 0;                     // centre lifted by this share of the sprite height (sheets stand on the ground)
    public HeightMode height = HeightMode.Band; public float h0 = 0, h1 = 2;
    public float fall0 = 0, fall1 = 0;               // own downward speed (Fall: lifetime = time to the ground)
    public float rise0 = 0, rise1 = 0;               // own upward speed
    public float spread = 0;                         // random horizontal start speed (m/s)
    public bool groundFollow; public float hover0 = 0.15f, hover1 = 0.6f;
    public float upwindLead = 0.5f;                  // sampling centre moved upwind by wind x life x lead (the steady-state field centres on the viewer)
    public bool randomRotation = true;
    public bool checkDownwind;                       // also weigh the cell the particle will have drifted to by the end of its life (rain never blows into Niflheim)
    public float alphaJitter = 0;                    // per particle alpha x (1 - jitter .. 1)
    public bool useAltColor; public Color altColor;  // per particle colour between the Tick colour and this one
    public int maxParticles = 1000;
    public int maxEmitPerFrame = 2500;
    public Func<FxCell, float> weight;               // region (and weather) weight of a world cell, 0..wMax
    public Func<float, float> groundWeight;          // optional: weight from the ground's height above the sea (m)
    public Func<float, float, float, float> pointWeight;   // HDRP pass 7, optional: weight from the spot itself (Unity x, z, ground y) - ridges / peaks

    // ---- runtime
    public ParticleSystem ps; public ParticleSystemRenderer pr;
    public int Emitted { get; private set; }
    public float Standing { get; private set; }      // expected standing population at the current k
    public float LastK { get; private set; }
    public Vector3 LastWind { get; private set; }
    public float EffectiveFarR { get; private set; }
    public int Prefills { get; private set; }
    public int OriginShifts { get; private set; }
    bool primed; float acc;
    Vector3d lastCamD; bool hasCam;
    double sOx = double.NaN, sOy, sOz;
    readonly float[] cdf = new float[65]; float integral = 0, cdfFar = -1, cdfInner = -1, cdfNear = -1, cdfInnerFull = -1;
    ParticleSystem.Particle[] buf;
    static uint rng = 0x9E3779B9u;
    static float Rnd() { rng ^= rng << 13; rng ^= rng >> 17; rng ^= rng << 5; return (rng & 0xFFFFFF) / 16777216f; }

    struct Vector3d { public double x, y, z; }

    public bool Active => ps && ps.gameObject.activeSelf;
    public int Count => ps ? ps.particleCount : 0;

    /// <summary>Make the particle system (world space, no own emission; velocity over lifetime = the wind).</summary>
    public MirrorFxField Build(Transform parent, Material mat, Gradient alphaOverLife = null)
    {
        var go = new GameObject("DFMirror world fx " + name); go.transform.SetParent(parent, false);
        ps = go.AddComponent<ParticleSystem>(); ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = ps.main; main.loop = true; main.playOnAwake = false; main.duration = 10; main.simulationSpace = ParticleSystemSimulationSpace.World;
        main.startSpeed = 0; main.maxParticles = maxParticles; main.scalingMode = ParticleSystemScalingMode.Hierarchy;
        main.startSize3D = aspect > 0; main.cullingMode = ParticleSystemCullingMode.AlwaysSimulate;
        var em = ps.emission; em.enabled = false;
        var sh = ps.shape; sh.enabled = false;
        var vel = ps.velocityOverLifetime; vel.enabled = true; vel.space = ParticleSystemSimulationSpace.World; vel.x = 0; vel.y = 0; vel.z = 0;
        var col = ps.colorOverLifetime; col.enabled = true;
        if (alphaOverLife == null)
        {
            alphaOverLife = new Gradient();
            alphaOverLife.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) },
                                  new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 0.2f), new GradientAlphaKey(1, 0.75f), new GradientAlphaKey(0, 1) });
        }
        col.color = alphaOverLife;
        pr = go.GetComponent<ParticleSystemRenderer>();
        pr.sharedMaterial = mat; pr.shadowCastingMode = ShadowCastingMode.Off; pr.receiveShadows = false;
        pr.lightProbeUsage = LightProbeUsage.Off; pr.reflectionProbeUsage = ReflectionProbeUsage.Off;
        pr.renderMode = aspect > 0 ? ParticleSystemRenderMode.VerticalBillboard : ParticleSystemRenderMode.Billboard;
        pr.maxParticleSize = 0.5f;
        pr.allowRoll = false;
        go.SetActive(false);
        MirrorAirGate.Register(pr);   // 2026-11-01: every world-anchored air field fades out under water
        return this;
    }

    // radial density profile (per unit radius) and its CDF over [innerR, farR]
    float Fade(float r)
    {
        float a = innerFull > innerR ? Mathf.SmoothStep(0, 1, Mathf.InverseLerp(innerR, innerFull, r)) : (r >= innerR ? 1 : 0);
        float b = 1 - Mathf.SmoothStep(0, 1, Mathf.InverseLerp(nearR, EffectiveFarR, r));
        return a * b;
    }
    public float Grow(float r) => 1f + (sizeGrowFar - 1f) * Mathf.Clamp01((r - sizeGrowStart) / Mathf.Max(1f, EffectiveFarR - sizeGrowStart));
    /// <summary>Relative standing density at distance r (1 = full near density): fade / grow^2.</summary>
    public float DensityAt(float r) { float g = Grow(r); return Fade(r) / (g * g); }

    void BuildCdf()
    {
        cdfFar = EffectiveFarR; cdfInner = innerR; cdfNear = nearR; cdfInnerFull = innerFull;
        float r0 = innerR, r1 = EffectiveFarR, dr = (r1 - r0) / 64f; cdf[0] = 0;
        for (int i = 0; i < 64; i++) { float r = r0 + (i + 0.5f) * dr; cdf[i + 1] = cdf[i] + r * DensityAt(r) * dr; }
        integral = cdf[64];
    }
    float SampleR()
    {
        float u = Rnd() * integral; int lo = 0, hi = 64;
        while (hi - lo > 1) { int m = (lo + hi) >> 1; if (cdf[m] <= u) lo = m; else hi = m; }
        float seg = cdf[lo + 1] - cdf[lo], f = seg > 1e-9f ? (u - cdf[lo]) / seg : Rnd();
        return innerR + (lo + f) * (EffectiveFarR - innerR) / 64f;
    }

    /// <summary>One frame. k = global strength (weather x setting x quality); col = albedo + alpha; rise = extra common upward drift.</summary>
    public void Tick(in FxCtx c, float k, Color col, float riseCommon = 0)
    {
        if (!ps) return;
        k *= MirrorAirGate.Visible;   // 2026-11-01: no air effects under water (the renderer's alpha fades with the gate too)
        LastK = k; LastWind = c.wind;
        bool want = k > 0.002f && weight != null;
        bool alive = ps.particleCount > 0;
        if (!want && !alive) { if (ps.gameObject.activeSelf) ps.gameObject.SetActive(false); primed = false; return; }
        if (!ps.gameObject.activeSelf) { ps.gameObject.SetActive(true); ps.Play(); }

        // floating origin: the world moved under the particles - move them with it
        if (double.IsNaN(sOx)) { sOx = c.ox; sOy = c.oy; sOz = c.oz; }
        if (c.ox != sOx || c.oy != sOy || c.oz != sOz)
        {
            var d = new Vector3((float)(c.ox - sOx), (float)(c.oy - sOy), (float)(c.oz - sOz));
            sOx = c.ox; sOy = c.oy; sOz = c.oz;
            ShiftAll(d); OriginShifts++;
        }
        // teleport / load-in: the viewer jumped (Darkfall coordinates, so an origin shift is not a jump)
        var camD = new Vector3d { x = c.cam.x + c.ox, y = c.cam.y + c.oy, z = c.cam.z + c.oz };
        if (hasCam)
        {
            double jx = camD.x - lastCamD.x, jz = camD.z - lastCamD.z;
            if (jx * jx + jz * jz > 150.0 * 150.0) primed = false;
        }
        lastCamD = camD; hasCam = true;

        var vel = ps.velocityOverLifetime; vel.x = c.wind.x; vel.y = riseCommon; vel.z = c.wind.z;
        if (groundFollow) Reseat(c);
        if (!want) { primed = false; return; }

        EffectiveFarR = Mathf.Max(nearR + 1f, Mathf.Min(farR, c.viewDistance));
        if (Mathf.Abs(cdfFar - EffectiveFarR) > 0.04f * EffectiveFarR || cdfInner != innerR || cdfInnerFull != innerFull || Mathf.Abs(cdfNear - nearR) > 0.04f * nearR) BuildCdf();
        float lifeAvg = LifeAvg();
        Standing = k * density * c.quality * 2f * Mathf.PI * integral;   // at weight 1 everywhere
        if (!primed)
        {
            primed = true;
            if (Prefill(c, Mathf.Min(Standing, maxParticles * 0.9f), col)) Prefills++;
            acc = 0;
            return;
        }
        acc += Standing / Mathf.Max(0.05f, lifeAvg) * c.dt;
        int n = Mathf.Min((int)acc, maxEmitPerFrame); acc -= n; if (acc > maxEmitPerFrame) acc = 0;
        var ep = new ParticleSystem.EmitParams();
        for (int i = 0; i < n; i++)
        {
            if (!Candidate(c, col, out var p, out var v, out float life, out float size, out float sy)) continue;
            ep.position = p; ep.velocity = v; ep.startLifetime = life; ep.startColor = Jit(col);
            if (aspect > 0) ep.startSize3D = new Vector3(size, sy, size); else ep.startSize = size;
            ep.rotation = randomRotation ? Rnd() * 360f : 0f;
            ep.randomSeed = (uint)(Rnd() * 4.2e9f);
            ps.Emit(ep, 1); Emitted++;
        }
    }

    Color Jit(Color c) { if (useAltColor) c = Color.Lerp(c, altColor, Rnd()); if (alphaJitter > 0) c.a *= 1 - alphaJitter * Rnd(); return c; }

    float LifeAvg()
    {
        if (height == HeightMode.Fall && fall1 > 0) return Mathf.Clamp(0.5f * (h0 + h1) / (0.5f * (fall0 + fall1)), 0.3f, life1);
        return 0.5f * (life0 + life1);
    }

    /// <summary>Draw one candidate point (world-anchored rejection by its cell's weight).</summary>
    bool Candidate(in FxCtx c, Color col, out Vector3 p, out Vector3 v, out float life, out float size, out float sy)
    {
        p = default; v = default; life = 0; size = 0; sy = 0;
        float r = SampleR(), a = Rnd() * 6.2831853f;
        float lead = upwindLead * LifeAvg();
        float x = c.cam.x + r * Mathf.Cos(a) - c.wind.x * lead, z = c.cam.z + r * Mathf.Sin(a) - c.wind.z * lead;
        var cell = MirrorWorldCells.At(x + c.ox, z + c.oz);
        float w = weight(cell);
        if (checkDownwind && w > 0) { float lf = life1 * 1.1f; w = Mathf.Min(w, weight(MirrorWorldCells.At(x + c.wind.x * lf + c.ox, z + c.wind.z * lf + c.oz))); }
        if (w <= 0 || Rnd() * wMax >= w) return false;
        float g = MirrorGround.Height(x, z, float.NaN);
        if (float.IsNaN(g)) g = MirrorGround.Height(c.cam.x, c.cam.z, c.cam.y - 1.7f);   // tile not loaded: the viewer's ground
        if (groundWeight != null) { float gw = groundWeight(g - c.seaLevelY); if (gw <= 0 || Rnd() >= gw) return false; }
        if (pointWeight != null) { float pw = pointWeight(x, z, g); if (pw <= 0 || Rnd() >= pw) return false; }
        float grow = Grow(r);
        size = Mathf.Lerp(size0, size1, Rnd()) * grow;
        sy = aspect > 0 ? size * aspect : size;
        float y;
        switch (height)
        {
            case HeightMode.Sea: y = Mathf.Max(g, c.seaLevelY) + Mathf.Lerp(h0, h1, Rnd()); break;
            default: y = g + Mathf.Lerp(h0, h1, Rnd()) * (height == HeightMode.Fall ? 1 : Mathf.Lerp(1f, grow, 0.5f)); break;
        }
        y += sy * liftBySize;
        float fall = Mathf.Lerp(fall0, fall1, Rnd()), rise = Mathf.Lerp(rise0, rise1, Rnd());
        life = Mathf.Lerp(life0, life1, Rnd());
        if (height == HeightMode.Fall && fall > 0.05f) life = Mathf.Clamp((y - g) / fall, 0.25f, life1);
        float sa = Rnd() * 6.2831853f, ss = spread * Rnd();
        v = new Vector3(Mathf.Cos(sa) * ss, rise - fall, Mathf.Sin(sa) * ss);
        p = new Vector3(x, y, z);
        return true;
    }

    /// <summary>Fill the standing population at random ages (load-in, teleport, a field that starts): no pop-in, no growing bubble.</summary>
    bool Prefill(in FxCtx c, float count, Color col)
    {
        int want = Mathf.Min((int)count, maxParticles - ps.particleCount);
        if (want <= 0) return false;
        int have = ps.particleCount;
        if (buf == null || buf.Length < maxParticles) buf = new ParticleSystem.Particle[maxParticles];
        int n = ps.GetParticles(buf, have);
        int tries = want * (pointWeight != null ? 30 : 4), added = 0;   // pass 8: spot-tested fields (crests, summits) accept few candidates
        var wind = c.wind;
        while (added < want && tries-- > 0)
        {
            if (!Candidate(c, col, out var p, out var v, out float life, out float size, out float sy)) continue;
            float age = Rnd() * life * 0.95f;
            var q = new ParticleSystem.Particle
            {
                position = p + (v + new Vector3(wind.x, 0, wind.z)) * age,
                velocity = v,
                startLifetime = life,
                remainingLifetime = life - age,
                startColor = Jit(col),
                rotation = randomRotation ? Rnd() * 360f : 0f,
                randomSeed = (uint)(Rnd() * 4.2e9f),
            };
            if (aspect > 0) q.startSize3D = new Vector3(size, sy, size); else q.startSize = size;
            buf[n + added] = q; added++;
        }
        ps.SetParticles(buf, n + added);
        Emitted += added;
        return added > 0;
    }

    void ShiftAll(Vector3 d)
    {
        int n = ps.particleCount; if (n == 0) return;
        if (buf == null || buf.Length < maxParticles) buf = new ParticleSystem.Particle[maxParticles];
        n = ps.GetParticles(buf);
        for (int i = 0; i < n; i++) buf[i].position -= d;
        ps.SetParticles(buf, n);
    }

    void Reseat(in FxCtx c)
    {
        int n = ps.particleCount; if (n == 0) return;
        if (buf == null || buf.Length < maxParticles) buf = new ParticleSystem.Particle[maxParticles];
        n = ps.GetParticles(buf);
        for (int i = 0; i < n; i++)
        {
            var pos = buf[i].position;
            float g = MirrorGround.Height(pos.x, pos.z, pos.y - 0.3f);
            float hv = hover0 + (hover1 - hover0) * (buf[i].randomSeed % 97) / 97f;
            if (height == HeightMode.Sea) g = Mathf.Max(g, c.seaLevelY);
            pos.y = g + hv; buf[i].position = pos;
            var v = buf[i].velocity; v.y = 0; buf[i].velocity = v;
        }
        ps.SetParticles(buf, n);
    }

    public string Stat() => $"{name}: {Count}/{maxParticles} (standing {Standing:F0}, R {innerR:F0}-{nearR:F0}-{EffectiveFarR:F0} m, x{sizeGrowFar:F1} from {Mathf.Min(sizeGrowStart, 99999):F0} m)";
}

/// <summary>Procedural textures shared by the world effects (made once).</summary>
public static class MirrorFxTextures
{
    static Texture2D puff, puffStretch, dot, streak, rainVeil, snowVeil, leaf, ground;

    public static Texture2D Puff => puff ? puff : puff = MirrorHdWeather.MakePuff(128, 1f);
    public static Texture2D PuffStretched => puffStretch ? puffStretch : puffStretch = MirrorHdWeather.MakePuff(64, 2.2f);

    public static Texture2D Dot
    {
        get
        {
            if (dot) return dot;
            const int n = 32; dot = new Texture2D(n, n, TextureFormat.RGBA32, true) { name = "dfm fx dot", wrapMode = TextureWrapMode.Clamp };
            var px = new Color32[n * n];
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
                {
                    float dx = (x + 0.5f) / n * 2 - 1, dy = (y + 0.5f) / n * 2 - 1, r = Mathf.Sqrt(dx * dx + dy * dy);
                    float a = Mathf.Pow(Mathf.Clamp01(1 - r), 1.6f);
                    px[y * n + x] = new Color32(255, 255, 255, (byte)(a * 255));
                }
            dot.SetPixels32(px); dot.Apply(true, true); return dot;
        }
    }

    public static Texture2D Streak
    {
        get
        {
            if (streak) return streak;
            streak = new Texture2D(8, 64, TextureFormat.RGBA32, true) { name = "dfm rain streak", wrapMode = TextureWrapMode.Clamp };
            var px = new Color32[8 * 64];
            for (int y = 0; y < 64; y++) for (int x = 0; x < 8; x++)
                {
                    float u = (x + 0.5f) / 8f * 2 - 1, v = (y + 0.5f) / 64f;
                    float a = Mathf.Exp(-u * u * 4f) * Mathf.SmoothStep(0, 1, v * 4f) * Mathf.SmoothStep(0, 1, (1 - v) * 3f);
                    px[y * 8 + x] = new Color32(255, 255, 255, (byte)(a * 255));
                }
            streak.SetPixels32(px); streak.Apply(true, true); return streak;
        }
    }

    /// <summary>Far rain curtain: a 4 x 4 flipbook (each cell 64 x 128) of thin streaks that loops falling one cell height per
    /// cycle; soft side and top / bottom edges (the sheet has no card edge).</summary>
    public static Texture2D RainVeil => rainVeil ? rainVeil : rainVeil = Veil("dfm rain veil", false);
    /// <summary>Far snow curtain: soft flakes drifting down with a little sway (4 x 4 flipbook).</summary>
    public static Texture2D SnowVeil => snowVeil ? snowVeil : snowVeil = Veil("dfm snow veil", true);

    static Texture2D Veil(string name, bool snow)
    {
        const int cw = 64, ch = 128, cols = 4, rows = 4;
        var t = new Texture2D(cw * cols, ch * rows, TextureFormat.RGBA32, true) { name = name, wrapMode = TextureWrapMode.Clamp };
        var px = new Color32[cw * cols * ch * rows];
        var rnd = new System.Random(snow ? 71 : 37);
        int count = snow ? 150 : 70;
        var sx = new float[count]; var sy = new float[count]; var sl = new float[count]; var sa = new float[count]; var ph = new float[count];
        for (int i = 0; i < count; i++) { sx[i] = (float)rnd.NextDouble(); sy[i] = (float)rnd.NextDouble(); sl[i] = snow ? 0.012f + 0.02f * (float)rnd.NextDouble() : 0.06f + 0.1f * (float)rnd.NextDouble(); sa[i] = 0.35f + 0.65f * (float)rnd.NextDouble(); ph[i] = (float)rnd.NextDouble() * 6.283f; }
        var acc = new float[cw * ch];
        for (int f = 0; f < 16; f++)
        {
            Array.Clear(acc, 0, acc.Length);
            float shift = f / 16f;   // one cell height per loop: seamless
            for (int i = 0; i < count; i++)
            {
                float y0 = Frac(sy[i] - shift);   // falling: v goes down (texture v up = sheet top)
                float x0 = sx[i] + (snow ? 0.02f * Mathf.Sin(ph[i] + shift * 6.283f) : 0);
                for (int y = 0; y < ch; y++)
                {
                    float v = (y + 0.5f) / ch;
                    float dv = Mathf.Abs(Frac(v - y0 + 0.5f) - 0.5f);
                    if (dv > sl[i]) continue;
                    float along = snow ? Mathf.Clamp01(1 - dv / sl[i]) : Mathf.Clamp01(1 - dv / sl[i]) * 0.8f + 0.2f;
                    float wpx = snow ? sl[i] * ch * 0.5f : 0.7f;
                    int xc = Mathf.FloorToInt(Frac(x0) * cw), win = Mathf.CeilToInt(wpx * 2.5f) + 2;   // only the pixels near the streak / flake
                    for (int xi = xc - win; xi <= xc + win; xi++)
                    {
                        int x = ((xi % cw) + cw) % cw;
                        float u = (x + 0.5f) / cw;
                        float du = Mathf.Abs(Frac(u - x0 + 0.5f) - 0.5f) * cw;
                        float a = Mathf.Exp(-du * du / (wpx * wpx + 0.25f)) * along * sa[i];
                        if (snow) { float r2 = (du / wpx) * (du / wpx) + (dv / sl[i]) * (dv / sl[i]); a = Mathf.Clamp01(1 - r2) * sa[i]; }
                        acc[y * cw + x] = Mathf.Max(acc[y * cw + x], a);
                    }
                }
            }
            int fx = f % cols, fy = rows - 1 - f / cols;   // Shuriken flipbook: frame 0 = top-left
            for (int y = 0; y < ch; y++)
            {
                float v = (y + 0.5f) / ch;
                float edgeV = Mathf.SmoothStep(0, 1, v / 0.25f) * Mathf.SmoothStep(0, 1, (1 - v) / 0.18f);
                for (int x = 0; x < cw; x++)
                {
                    float u = (x + 0.5f) / cw;
                    float edgeU = Mathf.SmoothStep(0, 1, Mathf.Min(u, 1 - u) / 0.3f);
                    float a = acc[y * cw + x] * edgeU * edgeV;
                    px[(fy * ch + y) * cw * cols + fx * cw + x] = new Color32(255, 255, 255, (byte)(Mathf.Clamp01(a) * 255));
                }
            }
        }
        t.SetPixels32(px); t.Apply(true, true); return t;
    }
    static float Frac(float v) => v - Mathf.Floor(v);

    public static Texture2D Leaf
    {
        get
        {
            if (leaf) return leaf;
            const int n = 32; leaf = new Texture2D(n, n, TextureFormat.RGBA32, true) { name = "dfm fx leaf", wrapMode = TextureWrapMode.Clamp };
            var px = new Color32[n * n];
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
                {
                    float u = (x + 0.5f) / n * 2 - 1, v = (y + 0.5f) / n * 2 - 1;
                    float w = 0.48f * Mathf.Sqrt(Mathf.Max(0, 1 - v * v)) * (1 - 0.25f * v);
                    float e = Mathf.Abs(u) / Mathf.Max(1e-3f, w);
                    float a = Mathf.Clamp01((1 - e) * 6f) * (Mathf.Abs(v) < 0.95f ? 1 : 0);
                    float rib = Mathf.Abs(u) < 0.035f ? 0.72f : 1f;
                    byte cc = (byte)(255 * Mathf.Lerp(0.82f, 1f, Mathf.PerlinNoise(u * 4 + 3, v * 4 + 7)) * rib);
                    px[y * n + x] = new Color32(cc, cc, cc, (byte)(a * 255));
                }
            leaf.SetPixels32(px); leaf.Apply(true, true); return leaf;
        }
    }

    /// <summary>Tileable 256 x 256 noise for the ground layer: R = fine wisps, G = mid streaks, B = puddle / patch noise,
    /// A = gust bands. Periodic, so the wind offset can wrap without a seam; its mips are the far level of detail.</summary>
    public static Texture2D GroundNoise
    {
        get
        {
            if (ground) return ground;
            const int n = 256;
            ground = new Texture2D(n, n, TextureFormat.RGBA32, true, true) { name = "dfm ground fx noise", wrapMode = TextureWrapMode.Repeat, filterMode = FilterMode.Trilinear, anisoLevel = 8 };
            var px = new Color32[n * n];
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
                {
                    float u = x / (float)n, v = y / (float)n;
                    float r = Fbm(u, v, 8, 4, 11), g = Fbm(u, v, 4, 4, 23), b = Fbm(u, v, 3, 3, 37), a = Fbm(u, v, 2, 3, 53);
                    px[y * n + x] = new Color32((byte)(r * 255), (byte)(g * 255), (byte)(b * 255), (byte)(a * 255));
                }
            ground.SetPixels32(px); ground.Apply(true, true); return ground;
        }
    }
    // periodic value-noise fBm on the unit square (period 1), base frequency f (integer), o octaves
    static float Fbm(float u, float v, int f, int o, int seed)
    {
        float s = 0, amp = 0.5f, norm = 0;
        for (int i = 0; i < o; i++) { s += amp * VNoise(u * f, v * f, f, seed + i * 7); norm += amp; amp *= 0.5f; f *= 2; }
        return Mathf.Clamp01(s / norm);
    }
    static float VNoise(float x, float y, int period, int seed)
    {
        int ix = Mathf.FloorToInt(x), iy = Mathf.FloorToInt(y); float fx = x - ix, fy = y - iy;
        fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy);
        float H(int a, int b) { a = ((a % period) + period) % period; b = ((b % period) + period) % period; uint h = (uint)(a * 374761393 + b * 668265263 + seed * 1442695041); h = (h ^ (h >> 13)) * 1274126177u; return ((h ^ (h >> 16)) & 0xFFFF) / 65535f; }
        return Mathf.Lerp(Mathf.Lerp(H(ix, iy), H(ix + 1, iy), fx), Mathf.Lerp(H(ix, iy + 1), H(ix + 1, iy + 1), fx), fy);
    }
}

/// <summary>Helpers shared by the effect owners.</summary>
public static class MirrorFx
{
    /// <summary>Count scale of the quality preset.</summary>
    public static float QualityScale
    {
        get
        {
            float k;   // Options > Graphics (HDRP) effects intensity on top (MirrorGraphics.EffectsScale, 1 = unchanged)
            switch (MirrorQuality.Active.name) { case "low": k = 0.4f; break; case "medium": k = 0.7f; break; case "ultra": k = 1.25f; break; default: k = 1f; break; }
            return k * MirrorGraphics.EffectsScale;
        }
    }

    /// <summary>A visuals-ini switch that may be missing from older ini files (then the default applies).</summary>
    public static bool OnOr(string key, bool def)
    {
        if (MirrorVisualSettings.AllOff) return false;
        var v = MirrorVisualSettings.Str(key, null);
        return v == null ? def : MirrorVisualSettings.On(key);
    }

    /// <summary>Batch tests (DFMirrorWorldFxTest): fixed frame time instead of Time.deltaTime.</summary>
    public static float TestDt;

    /// <summary>Viewer context for this frame. View distance = the client's camera far plane (its own view distance).</summary>
    public static FxCtx Context(Camera cam, Vector3 wind)
    {
        var c = new FxCtx();
        c.cam = cam ? cam.transform.position : Vector3.zero;
        MirrorOriginOffset.Get(out c.ox, out c.oy, out c.oz);
        c.dt = TestDt > 0 ? TestDt : Mathf.Min(Time.deltaTime, 0.1f);
        c.wind = new Vector3(wind.x, 0, wind.z);
        c.viewDistance = cam ? Mathf.Clamp(cam.farClipPlane, 200f, 6000f) : 1500f;
        c.seaLevelY = (float)(MirrorRegions.SeaLevel - c.oy);
        c.quality = QualityScale;
        return c;
    }

    /// <summary>Flipbook playback on a field's system (tiles x tiles frames, cycles per life).</summary>
    public static void Flipbook(ParticleSystem ps, int tiles, float cycles)
    {
        var tsa = ps.textureSheetAnimation; tsa.enabled = true; tsa.mode = ParticleSystemAnimationMode.Grid;
        tsa.numTilesX = tiles; tsa.numTilesY = tiles; tsa.animation = ParticleSystemAnimationType.WholeSheet;
        tsa.frameOverTime = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.Linear(0, 0, 1, 1)); tsa.cycleCount = Mathf.Max(1, Mathf.RoundToInt(cycles));
        tsa.startFrame = new ParticleSystem.MinMaxCurve(0, tiles * tiles - 1);
    }

    public static Material Mat(Material template, string name, Texture tex, float softFade, float glow = -1)
    {
        var m = new Material(template) { name = name };
        MirrorAtmosphere.SetTex(m, tex);
        if (m.HasProperty("_SoftFade")) m.SetFloat("_SoftFade", softFade);
        if (glow >= 0 && m.HasProperty("_GlowFloor")) m.SetFloat("_GlowFloor", glow);
        return m;
    }
}
