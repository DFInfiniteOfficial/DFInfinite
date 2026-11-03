// ROUND2 sky (2026-10-26): the visible sky for the mirror, layered over the world's Gaia sky without editing it.
//  - DFMirror/Sky (Resources/DFMirrorSky.mat) replaces the runtime skybox instance: same Gaia HDR cubemap / tint / exposure,
//    the sun baked into the HDR painted out, a sun disc + glare where the directional light is, a drifting cloud layer whose
//    coverage / darkness follow cloudCover + rain + storm, a night gradient, stars turning with the sun's orbit, and
//    Darkfall's moons (red, blue, ghost; their real textures) with phases lit from the sun direction.
//  - Lightning during storms: random strikes (seeded from the client clock), a flash on the clouds + the directional
//    light, and a jagged bolt ribbon (Resources/DFMirrorSkyFx.mat) for most strikes.
// Moons: the client does not send the moons yet (only the strongest planet light). Until it does, each moon follows the
// game's sun orbit (X/Y plane, rising at +X) at an elongation from the sun that advances with real UTC time
// (moonPeriodDays), so every player sees the same moons and phases; the phase is always the one the sun direction gives.
// What native should send is in reports\audit\ROUND2.md (NOTES, sky).
// Round 2 glue (merge): when the client sends the planets table (header 468..479, MirrorReader.Planets), each moon uses its real
// direction, angular size (clamped to a sane range), visibility and colours from it, and the sun disc its real size; without a
// table (older client, or a table that does not match the header sun - DF64_UNITY_MIRROR_HOUR) the derivation above is used.
// Off: -dfMirrorClassicSky keeps the plain Skybox/Cubemap (old behaviour), -dfMirrorNoLightning.
// SUN FIX (2026-10-26, owner: "I really don't like the multiple suns"): the HDR's baked sun is at +Z 71 deg up (measured: the
// brightest texel of GaiaSampleDay, DFMirrorSunTest), not +X - it was never painted out and stood in the sky as a second sun
// (HDR peak ~30) by day and still glowed at dusk; it is now painted out where it really is. Moons are visual only: the client's
// angular sizes (blue moon 11.5 deg radius) are scaled by moonSizeScale and capped, the halo is a thin subtle rim (was a glow
// spanning 8 radii), and they stay below the bloom threshold. The sun disc is capped near a real sun's size. The night light
// follows the brightest visible moon (weights^2, continuous), one light only (MirrorEnvironment).
using System;
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering;

[DefaultExecutionOrder(-790)]
public class MirrorSky : MonoBehaviour
{
    [Serializable]
    public class MoonDef
    {
        public string name; public string texture; public Color tint = Color.white; public float brightness = 1;
        [Tooltip("Angular radius (degrees).")] public float radiusDeg = 1;
        [Tooltip("Real days for one elongation cycle (new -> full -> new).")] public float periodDays = 7;
        public float phaseOffset; [Tooltip("Orbit tilt from the sun's plane (degrees).")] public float inclinationDeg;
        [Tooltip("How much this moon contributes to the night light.")] public float lightWeight = 1;
        public Color lightTint = Color.white;
    }

    // From the game data (dfdata xml-files): server/environment/environment.xml CelestialBody records + the weather
    // objectspaces (objectspace/environment/weather/*.xml SFPlanet): blue_moon Rotation.X 0.73 rad, red_moon -0.65 rad,
    // ghost_moon 0 (orbit tilt); planets/*.xml mesh radius 40.7 (blue) / 20.6 (red) / 20.3 (ghost) at Distance 150 / 150 / 130
    // ("the blue moon is going to be quite large. The red moon will be smaller and will have a slower orbit");
    // LightColor blue (0,0,1) x 0.19, ghost white x 0.19, red none (0,0,0) x 0.25; textures moon_blue2 / moon_red2 / moon_ghost.
    // Angular sizes are the data's ratio, scaled down (the raw values give a 15 deg blue moon).
    public MoonDef[] moons =
    {
        new MoonDef { name = "red_moon",   texture = "DFMirrorSky/moon_red",   tint = new Color(1.0f, 0.45f, 0.25f), brightness = 1.1f, radiusDeg = 2.4f, periodDays = 9.3f, phaseOffset = 0.10f, inclinationDeg = -37.2f, lightWeight = 0.0f, lightTint = new Color(1f, 0.5f, 0.35f) },
        new MoonDef { name = "blue_moon",  texture = "DFMirrorSky/moon_blue",  tint = new Color(0.55f, 0.72f, 1.0f), brightness = 1.35f, radiusDeg = 4.6f, periodDays = 5.3f, phaseOffset = 0.55f, inclinationDeg = 41.8f, lightWeight = 1.0f, lightTint = new Color(0.45f, 0.6f, 1f) },
        new MoonDef { name = "ghost_moon", texture = "DFMirrorSky/moon_ghost", tint = new Color(0.6f, 0.9f, 0.9f), brightness = 0.55f, radiusDeg = 2.2f, periodDays = 13.7f, phaseOffset = 0.8f, inclinationDeg = 4f, lightWeight = 0.6f, lightTint = new Color(0.8f, 0.9f, 1f) },
    };
    [Tooltip("Lightning strikes per minute at full storm.")] public float strikesPerMinute = 7;
    public float cloudSpeed = 0.0016f;
    [Tooltip("Scale on the client's moon angular sizes (the blue moon is 11.5 deg radius in the game's data).")] public float moonSizeScale = 0.6f;
    [Tooltip("Largest moon angular radius (deg) after scaling.")] public float moonMaxRadiusDeg = 6f;
    [Tooltip("Moon disc brightness at night (linear; keep the discs below the bloom threshold so they never glare like a sun).")] public float moonGlow = 0.35f;
    [Tooltip("Sun disc angular radius (deg): default, and the cap on the client's value (the game's sun is 1.6 deg).")] public float sunRadiusDeg = 0.55f, sunMaxRadiusDeg = 0.8f;
    /// <summary>The Gaia HDR's baked sun (direction in cubemap space, measured) and the paint-out radius (deg).</summary>
    public Vector3 bakedSunDir = new Vector3(-0.004f, 0.945f, 0.328f); public float bakedSunRadiusDeg = 12f;
    public Vector2 windDir = new Vector2(0.92f, 0.39f);

    public Material SkyMaterial { get; private set; }
    /// <summary>The sky whose material the HDRP sky renderer draws (DFMirrorHdSky, HDRP only).</summary>
    public static MirrorSky Active { get; private set; }
    /// <summary>HDRP: scale on the flat cloud layer's opacity (MirrorHd turns it down while HDRP volumetric clouds draw the clouds).</summary>
    public static float CloudOpacityScale = 1f;
    public static Texture2D Noise => noise ? noise : (noise = MakeNoise(256));
    static Texture2D noise;
    readonly Texture2D[] moonTex = new Texture2D[3];
    static readonly string[] moonSlot = { "A", "B", "C" };
    // AUDIT3 U7: property ids per moon slot (was "_MoonDir" + slot / "_MoonCol" + slot = 6 strings + name hashing per frame)
    static readonly int[] MoonDirId = { Shader.PropertyToID("_MoonDirA"), Shader.PropertyToID("_MoonDirB"), Shader.PropertyToID("_MoonDirC") };
    static readonly int[] MoonColId = { Shader.PropertyToID("_MoonColA"), Shader.PropertyToID("_MoonColB"), Shader.PropertyToID("_MoonColC") };

    /// <summary>Night light from the moons: direction the light travels (to the world), colour, strength 0..1.</summary>
    public Vector3 MoonLightDir { get; private set; } = Vector3.down;
    public Color MoonLightColor { get; private set; } = new Color(0.55f, 0.65f, 0.9f);
    public float MoonLightStrength { get; private set; }
    /// <summary>Lightning flash 0..~1.5 this frame (MirrorEnvironment adds it to the light).</summary>
    public float Flash { get; private set; }
    public Vector3 FlashDir { get; private set; } = Vector3.down;
    public int Strikes { get; private set; }
    public bool BoltShown => bolt && bolt.activeSelf;
    public Vector3 BoltTop => boltTop;

    // lightning state
    double nextStrike = -1, strikeTime = -100, lastT = -1;
    System.Random rng = new System.Random(1234);
    GameObject bolt; Mesh boltMesh; Material boltMat;
    Vector3 boltTop;
    bool lightningOn = true;

    public static bool Enabled => !MirrorArgs.Has("-dfMirrorClassicSky");

    // round 2 planets table (set by MirrorEnvironment each Apply; null / 0 = derive)
    MirrorPlanet[] planets; int planetCount; int sunPlanet = -1;
    /// <summary>True while the last Apply used the client's planets table for the moons.</summary>
    public bool UsingPlanets { get; private set; }
    public void SetPlanets(MirrorPlanet[] table, int count, int sunIndex) { planets = table; planetCount = table == null ? 0 : System.Math.Min(count, table.Length); sunPlanet = sunIndex; }
    static uint KindOf(string moonName) => moonName == "red_moon" ? MirrorProtocol.PlanetKindRedMoon : moonName == "blue_moon" ? MirrorProtocol.PlanetKindBlueMoon
        : moonName == "ghost_moon" ? MirrorProtocol.PlanetKindGhostMoon : 99u;
    int PlanetOf(uint kind)
    {
        for (int k = 0; k < planetCount; k++) if (planets[k].kind == kind && planets[k].Valid) return k;
        return -1;
    }
    static Color Normalized(float r, float g, float b, Color fallback)
    {
        float m = Mathf.Max(r, Mathf.Max(g, b));
        if (!(m > 0.02f) || float.IsInfinity(m)) return fallback;
        return new Color(Mathf.Max(0, r / m), Mathf.Max(0, g / m), Mathf.Max(0, b / m));
    }

    /// <summary>A DFMirror/Sky instance carrying the original Skybox/Cubemap's cubemap, tint, exposure, rotation; null when
    /// the scene's sky is not a cubemap skybox or the shader is unavailable.</summary>
    public Material MakeSkyMaterial(Material original)
    {
        if (!Enabled || !original || !original.HasProperty("_Tex") || !(original.GetTexture("_Tex") is Cubemap)) return null;
        var tmpl = Resources.Load<Material>("DFMirrorSky");
        if (!tmpl || !tmpl.shader || !tmpl.shader.isSupported) { Debug.LogWarning("[DFMirror] sky: DFMirrorSky material/shader unavailable, keeping the classic skybox"); return null; }
        var m = new Material(tmpl) { name = original.name + " (mirror sky)" };
        m.SetTexture("_Tex", original.GetTexture("_Tex"));
        foreach (var p in new[] { "_Exposure", "_Rotation" }) if (original.HasProperty(p)) m.SetFloat(p, original.GetFloat(p));
        if (original.HasProperty("_Rotation")) baseRotation = original.GetFloat("_Rotation");
        if (original.HasProperty("_Tint")) m.SetColor("_Tint", original.GetColor("_Tint"));
        m.SetTexture("_NoiseTex", Noise);
        // the sun in GaiaSampleDay.hdr: +Z, 70.9 deg up (the brightest texel, measured by DFMirrorSunTest; was assumed +X)
        var baked = bakedSunDir.normalized;
        m.SetVector("_BakedSun", new Vector4(baked.x, baked.y, baked.z, Mathf.Cos(bakedSunRadiusDeg * Mathf.Deg2Rad)));
        for (int i = 0; i < moons.Length && i < 3; i++)
        {
            moonTex[i] = Resources.Load<Texture2D>(moons[i].texture);
            if (moonTex[i]) m.SetTexture("_MoonTex" + moonSlot[i], moonTex[i]);
        }
        lightningOn = !MirrorArgs.Has("-dfMirrorNoLightning");
        SkyMaterial = m; Active = this;
        return m;
    }

    static float Frac(double v) => (float)(v - Math.Floor(v));

    static Vector3 RotZ(Vector3 v, float a) { float s = Mathf.Sin(a), c = Mathf.Cos(a); return new Vector3(c * v.x - s * v.y, s * v.x + c * v.y, v.z); }
    static Vector3 RotX(Vector3 v, float a) { float s = Mathf.Sin(a), c = Mathf.Cos(a); return new Vector3(v.x, c * v.y - s * v.z, s * v.y + c * v.z); }

    /// <summary>Moon i's direction (towards the moon) for the sun direction toSun and a UTC time.</summary>
    public Vector3 MoonDir(int i, Vector3 toSun, DateTime utc)
    {
        var md = moons[i];
        double days = (utc - new DateTime(2026, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalDays;
        float elong = (Frac(days / Math.Max(0.1, md.periodDays) + md.phaseOffset)) * 2 * Mathf.PI;
        // the sun's orbit plane is X/Y; put the moon on it, elong after the sun, then tilt it out of the plane
        var d = RotZ(toSun, Mathf.PI + elong);
        d = RotX(d, md.inclinationDeg * Mathf.Deg2Rad);
        return d.normalized;
    }

    /// <summary>Clock for tests (UTC); null = DateTime.UtcNow.</summary>
    public DateTime? utcOverride;

    /// <param name="toWorld">sun light direction (from the sun towards the world)</param>
    /// <param name="clockNight">HDRP pass 6: MirrorLighting's night share (0 day .. 1 night from the game clock; -1 = from the sun's
    /// height as before). Darkfall's night starts while the sun is still high (it sets at 24:00): the sun disc fades out and the
    /// stars come out with the clock, the sun keeps its real place in the sky.</param>
    public void Apply(in MirrorHeader h, Vector3 toWorld, float day, float cloud, float overcast, float rain, float snow, float storm, Color sunColor, Transform cam, float clockNight = -1)
    {
        var m = SkyMaterial;
        Vector3 toSun = -toWorld;
        double t = h.gameTime;
        var utc = utcOverride ?? DateTime.UtcNow;
        float elev = toSun.y;

        float night = 1 - day;
        // moons + their light
        Vector3 lightSum = Vector3.zero; Color colSum = Color.black; float wSum = 0, wMax = 0;
        bool usedTable = false;
        for (int i = 0; i < 3; i++)
        {
            if (i >= moons.Length) { if (m) m.SetVector(MoonColId[2], Vector4.zero); continue; }
            var md = moons[i];
            var dir = MoonDir(i, toSun, utc);
            float radius = md.radiusDeg * Mathf.Deg2Rad, shown = 1, lightW = md.lightWeight;
            Color tint = md.tint, lightTint = md.lightTint;
            int pk = PlanetOf(KindOf(md.name));
            if (pk >= 0)
            {
                // round 2: the client's planet (direction verbatim; size verbatim within 0.15..15 deg; colours mixed with ours)
                var pl = planets[pk];
                dir = new Vector3(pl.dirX, pl.dirY, pl.dirZ).normalized;
                if (pl.angularRadius > 0 && !float.IsNaN(pl.angularRadius)) radius = Mathf.Clamp(pl.angularRadius * moonSizeScale, 0.3f * Mathf.Deg2Rad, moonMaxRadiusDeg * Mathf.Deg2Rad);
                shown = pl.Visible ? 1 : 0;
                tint = Color.Lerp(md.tint, Normalized(pl.colR, pl.colG, pl.colB, md.tint), 0.5f);
                bool emits = pl.Active && pl.intensity > 1e-4f && Mathf.Max(pl.lightR, Mathf.Max(pl.lightG, pl.lightB)) > 1e-4f;
                lightW = emits ? Mathf.Max(md.lightWeight, 0.5f) * Mathf.Clamp(pl.intensity / 0.19f, 0.25f, 2f) : 0;
                if (emits) lightTint = Color.Lerp(md.lightTint, Normalized(pl.lightR, pl.lightG, pl.lightB, md.lightTint), 0.5f);
                usedTable = true;
            }
            float litFrac = Mathf.Clamp01(0.5f - 0.5f * Vector3.Dot(dir, toSun));
            float w = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.0f, 0.3f, dir.y)) * litFrac * lightW * shown;
            float wq = w * w;                            // the brightest moon dominates the direction (continuous, no pop)
            lightSum += -dir * wq; colSum += lightTint * w; wSum += w; if (w > wMax) wMax = w;
            if (m)
            {
                float vis = Mathf.Lerp(0.3f, 1f, 1 - day);
                Color c = Color.Lerp(Color.white, tint, 0.6f).linear * (moonGlow * md.brightness * vis * shown);
                m.SetVector(MoonDirId[i], new Vector4(dir.x, dir.y, dir.z, radius));
                float occl = night * night; occl *= occl;     // the unlit part hides the sky only once it is really dark (twilight air is in front of it)
                m.SetVector(MoonColId[i], new Vector4(c.r, c.g, c.b, occl * shown)); // by day: added only, never a dark disc
            }
        }
        UsingPlanets = usedTable;
        var fallback = toWorld; fallback.y = -Mathf.Max(0.5f, Mathf.Abs(fallback.y)); // opposite the sun, high, travelling down
        fallback.x = -fallback.x; fallback.z = -fallback.z;
        var ld = lightSum + fallback.normalized * 0.06f * 0.06f;
        MoonLightDir = ld.sqrMagnitude > 1e-6f ? ld.normalized : Vector3.down;
        if (MoonLightDir.y > -0.25f) { var v = MoonLightDir; v.y = -0.25f; MoonLightDir = v.normalized; } // never grazing
        MoonLightStrength = 0.6f + 0.4f * Mathf.Clamp01(wMax);
        MoonLightColor = wSum > 1e-3f ? Color.Lerp(new Color(0.55f, 0.65f, 0.9f), colSum / wSum, 0.3f * Mathf.Clamp01(wSum * 2)) : new Color(0.55f, 0.65f, 0.9f);

        Lightning(t, storm, cam);
        if (!m) return;

        // sun disc: HDR colour from the light colour, reddened and dimmed near the horizon
        float m3 = Mathf.Max(sunColor.r, Mathf.Max(sunColor.g, sunColor.b));
        Color sc = m3 > 1e-4f ? sunColor / m3 : Color.white;
        float sunUp = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(-0.06f, 0.05f, elev)) * (clockNight >= 0 ? 1 - clockNight : 1);
        Color disc = sc.linear * (Mathf.Lerp(6f, 22f, Mathf.Clamp01(elev * 3)) * sunUp);
        float sunRadius = sunRadiusDeg * Mathf.Deg2Rad;
        if (sunPlanet >= 0 && sunPlanet < planetCount && planets[sunPlanet].angularRadius > 0) sunRadius = Mathf.Clamp(planets[sunPlanet].angularRadius * 0.5f, 0.3f * Mathf.Deg2Rad, sunMaxRadiusDeg * Mathf.Deg2Rad);
        m.SetVector("_SunDirV", new Vector4(toSun.x, toSun.y, toSun.z, sunRadius));
        m.SetVector("_SunCol", new Vector4(disc.r, disc.g, disc.b, 1));

        // night gradient + stars
        Color nightZen = new Color(0.006f, 0.010f, 0.024f);
        m.SetVector("_NightCol", new Vector4(nightZen.r, nightZen.g, nightZen.b, night));
        float starVis = Mathf.Max(Mathf.SmoothStep(0, 1, Mathf.InverseLerp(-0.03f, -0.22f, elev)), clockNight) * (1 - overcast);
        float starRot = Mathf.Atan2(toSun.y, toSun.x);
        m.SetVector("_StarParams", new Vector4(starVis, Frac(t / 3600.0) * 3600f, starRot, 0.984f));

        // clouds: coverage follows cloudCover / rain / storm; drift with the client clock
        float cover = Mathf.Lerp(0.12f, 1f, cloud);
        float dark = Mathf.Clamp01(Mathf.Max(storm, rain * 0.6f, snow * 0.3f));
        float opacity = Mathf.Lerp(0.6f, 0.97f, cloud) * CloudOpacityScale;
        m.SetVector("_CloudParams", new Vector4(cover, dark, opacity, Flash));
        double speed = cloudSpeed * (1 + 2.5 * storm + 0.8 * rain);
        var w2 = windDir.normalized;
        // integrate the drift (speed changes must not jump the layer)
        if (lastCloudT < 0 || t < lastCloudT || t - lastCloudT > 5) lastCloudT = t;
        cloudPhase += (t - lastCloudT) * speed; lastCloudT = t;
        if (cloudPhase > 1000) cloudPhase -= 1000;
        m.SetVector("_CloudOffset", new Vector4(Frac(cloudPhase * w2.x), Frac(cloudPhase * w2.y), Frac(cloudPhase * 1.7 * w2.x + 0.37), Frac(cloudPhase * 1.7 * w2.y + 0.61)));
        // cloud colours (linear): daylight white with the sun's hue low in the sky, grey bases, moonlit at night
        float low = Mathf.Clamp01(1 - Mathf.Abs(elev) / 0.3f);
        Color dayLit = Color.Lerp(new Color(0.95f, 0.95f, 0.97f), Color.Lerp(Color.white, sc, 0.7f) * 1.05f, low * day);
        Color nightLit = new Color(0.030f, 0.036f, 0.055f);
        Color lit = Color.Lerp(nightLit, dayLit * Mathf.Lerp(1f, 0.55f, dark), day);
        Color shade = Color.Lerp(new Color(0.010f, 0.012f, 0.020f), Color.Lerp(new Color(0.58f, 0.6f, 0.66f), new Color(0.16f, 0.17f, 0.2f), dark), day);
        m.SetVector("_CloudLit", lit.linear); m.SetVector("_CloudShade", shade.linear);
        // overcast sky behind the layer (hides the pictured clouds under heavy cover)
        Color oc = Color.Lerp(new Color(0.03f, 0.035f, 0.05f), Color.Lerp(new Color(0.66f, 0.69f, 0.74f), new Color(0.30f, 0.32f, 0.36f), dark), day);
        var ocl = oc.linear;
        m.SetVector("_Overcast", new Vector4(ocl.r, ocl.g, ocl.b, overcast * 0.9f));
        // drift the pictured clouds too: turn the cubemap slowly (the baked sun is painted out, so nothing else moves)
        if (m.HasProperty("_Rotation")) m.SetFloat("_Rotation", (float)((baseRotation + cloudPhase * 120.0) % 360.0));
    }
    double cloudPhase, lastCloudT = -1; float baseRotation;

    // ---------------------------------------------------------------- lightning
    void Lightning(double t, float storm, Transform cam)
    {
        if (lastT >= 0 && t < lastT - 1) { nextStrike = -1; strikeTime = -100; } // client clock restarted
        lastT = t;
        bool active = lightningOn && storm > 0.3f;
        if (!active) nextStrike = -1;
        else
        {
            float perMin = strikesPerMinute * Mathf.InverseLerp(0.3f, 1f, storm);
            if (nextStrike < 0) nextStrike = t + Exp(60.0 / Math.Max(0.5, perMin)) * 0.5;
            if (t >= nextStrike) { Strike(t, cam); nextStrike = t + 1.5 + Exp(60.0 / Math.Max(0.5, perMin)); }
        }
        // flash envelope: a main pulse and one or two re-strikes
        double a = t - strikeTime;
        float f = 0;
        if (a >= 0 && a < 1.2)
        {
            f += Pulse(a, 0, 0.09f, 1.0f);
            f += Pulse(a, pulse2, 0.07f, 0.75f);
            if (pulse3 > 0) f += Pulse(a, pulse3, 0.06f, 0.5f);
        }
        f *= MirrorAirGate.Visible;   // 2026-11-01: no lightning flash / bolt under water (fades with the surface crossing)
        Flash = f;
        if (bolt)
        {
            bool on = f > 0.04f && boltVisible;
            if (bolt.activeSelf != on) bolt.SetActive(on);
            if (on) boltMat.SetColor("_Color", new Color(3.2f, 3.5f, 4.6f, 1) * Mathf.Min(1.2f, f));
        }
    }
    float pulse2, pulse3; bool boltVisible;

    static float Pulse(double a, float start, float decay, float k) => a < start ? 0 : k * Mathf.Exp(-(float)(a - start) / decay);
    double Exp(double mean) => -Math.Log(1 - rng.NextDouble() * 0.999) * mean;

    /// <summary>Start a strike now (tests).</summary>
    public void Strike(double t, Transform cam)
    {
        Strikes++;
        strikeTime = t;
        pulse2 = 0.12f + (float)rng.NextDouble() * 0.15f;
        pulse3 = rng.NextDouble() < 0.5 ? pulse2 + 0.1f + (float)rng.NextDouble() * 0.2f : 0;
        if (!cam) { boltVisible = false; return; }
        var c = cam.GetComponent<Camera>();
        float far = c ? c.farClipPlane : 1000;
        float dist = Mathf.Clamp(far * 0.7f, 180, 1400) * (0.7f + 0.3f * (float)rng.NextDouble());
        // mostly in front of the camera so the owner actually sees some bolts
        float yaw = cam.eulerAngles.y + ((float)rng.NextDouble() * 2 - 1) * 70;
        var dirH = Quaternion.Euler(0, yaw, 0) * Vector3.forward;
        var basePos = cam.position + dirH * dist;
        float ground = basePos.y - 40;
        foreach (var tr in Terrain.activeTerrains) { var p = tr.transform.position; var s = tr.terrainData.size; if (basePos.x >= p.x && basePos.x <= p.x + s.x && basePos.z >= p.z && basePos.z <= p.z + s.z) { ground = tr.SampleHeight(basePos) + p.y; break; } }
        float top = Mathf.Max(ground, cam.position.y) + Mathf.Lerp(260, 420, (float)rng.NextDouble());
        boltTop = new Vector3(basePos.x, top, basePos.z);
        FlashDir = (new Vector3(cam.position.x, ground, cam.position.z) - boltTop).normalized;
        boltVisible = rng.NextDouble() < 0.75;
        if (boltVisible) BuildBolt(boltTop, new Vector3(basePos.x, ground, basePos.z), cam.position, dist);
    }

    void BuildBolt(Vector3 top, Vector3 bottom, Vector3 eye, float dist)
    {
        if (!bolt)
        {
            var tmpl = Resources.Load<Material>("DFMirrorSkyFx");
            if (!tmpl || !tmpl.shader || !tmpl.shader.isSupported) return;
            boltMat = new Material(tmpl) { name = "Mirror lightning" };
            boltMat.SetFloat("_SrcBlend", (float)BlendMode.SrcAlpha); boltMat.SetFloat("_DstBlend", (float)BlendMode.One);
            boltMat.SetFloat("_Fog", 0.25f);
            boltMat.SetTexture("_MainTex", BoltTexture());
            bolt = new GameObject("Mirror Lightning");
            boltMesh = new Mesh { name = "bolt" }; boltMesh.MarkDynamic();
            bolt.AddComponent<MeshFilter>().sharedMesh = boltMesh;
            var mr = bolt.AddComponent<MeshRenderer>(); mr.sharedMaterial = boltMat;
            mr.shadowCastingMode = ShadowCastingMode.Off; mr.receiveShadows = false; mr.lightProbeUsage = LightProbeUsage.Off; mr.reflectionProbeUsage = ReflectionProbeUsage.Off;
        }
        var verts = new System.Collections.Generic.List<Vector3>(); var uvs = new System.Collections.Generic.List<Vector2>(); var tris = new System.Collections.Generic.List<int>();
        float width = Mathf.Max(1.2f, dist * 0.006f);
        void Strand(Vector3 a, Vector3 b, int segs, float jag, float w)
        {
            var pts = new Vector3[segs + 1];
            var side = Vector3.Cross(b - a, eye - a).normalized; var fwd = Vector3.Cross(side, (b - a).normalized);
            for (int i = 0; i <= segs; i++)
            {
                float k = i / (float)segs;
                pts[i] = Vector3.Lerp(a, b, k);
                if (i > 0 && i < segs) pts[i] += (side * ((float)rng.NextDouble() * 2 - 1) + fwd * ((float)rng.NextDouble() * 2 - 1) * 0.5f) * jag * (b - a).magnitude / segs;
            }
            for (int i = 0; i < segs; i++)
            {
                var p0 = pts[i]; var p1 = pts[i + 1];
                var s = Vector3.Cross(p1 - p0, eye - p0).normalized * (w * 0.5f * Mathf.Lerp(1, 0.6f, i / (float)segs));
                int o = verts.Count;
                verts.Add(p0 - s); verts.Add(p0 + s); verts.Add(p1 - s); verts.Add(p1 + s);
                uvs.Add(new Vector2(0, 0)); uvs.Add(new Vector2(1, 0)); uvs.Add(new Vector2(0, 1)); uvs.Add(new Vector2(1, 1));
                tris.Add(o); tris.Add(o + 2); tris.Add(o + 1); tris.Add(o + 1); tris.Add(o + 2); tris.Add(o + 3);
            }
            return;
        }
        Strand(top, bottom, 22, 0.9f, width);
        int branches = 1 + rng.Next(3);
        for (int b = 0; b < branches; b++)
        {
            float k = 0.15f + 0.5f * (float)rng.NextDouble();
            var a = Vector3.Lerp(top, bottom, k);
            var end = a + new Vector3(((float)rng.NextDouble() * 2 - 1) * 90, -(top.y - bottom.y) * (0.2f + 0.25f * (float)rng.NextDouble()), ((float)rng.NextDouble() * 2 - 1) * 90);
            Strand(a, end, 9, 1.0f, width * 0.5f);
        }
        boltMesh.Clear();
        boltMesh.SetVertices(verts); boltMesh.SetUVs(0, uvs); boltMesh.SetTriangles(tris, 0);
        boltMesh.RecalculateBounds();
        var colors = new Color32[verts.Count]; for (int i = 0; i < colors.Length; i++) colors[i] = new Color32(255, 255, 255, 255);
        boltMesh.colors32 = colors;
    }

    static Texture2D BoltTexture()
    {
        var tex = new Texture2D(32, 4, TextureFormat.RGBA32, false) { wrapMode = TextureWrapMode.Clamp, name = "bolt" };
        for (int x = 0; x < 32; x++)
        {
            float u = Mathf.Abs(x / 31f * 2 - 1);
            float a = Mathf.Clamp01(Mathf.Exp(-u * u * 9) + Mathf.Exp(-u * u * 1.5f) * 0.25f);
            for (int y = 0; y < 4; y++) tex.SetPixel(x, y, new Color(1, 1, 1, a));
        }
        tex.Apply();
        return tex;
    }

    // ---------------------------------------------------------------- shared tileable noise
    /// <summary>Tileable value-noise fbm: R = broad (cloud masses), G = detail. Deterministic.</summary>
    public static Texture2D MakeNoise(int n)
    {
        var tex = new Texture2D(n, n, TextureFormat.RGBA32, true, true) { wrapMode = TextureWrapMode.Repeat, filterMode = FilterMode.Trilinear, anisoLevel = 2, name = "DFMirror sky noise" };
        var px = new Color32[n * n];
        var lat = new float[64 * 64];
        var r = new System.Random(77);
        for (int i = 0; i < lat.Length; i++) lat[i] = (float)r.NextDouble();
        float Value(float x, float y, int period)
        {
            int x0 = Mathf.FloorToInt(x), y0 = Mathf.FloorToInt(y);
            float fx = x - x0, fy = y - y0; fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy);
            int X0 = ((x0 % period) + period) % period, Y0 = ((y0 % period) + period) % period, X1 = (X0 + 1) % period, Y1 = (Y0 + 1) % period;
            float a = lat[Y0 * 64 + X0], b = lat[Y0 * 64 + X1], c = lat[Y1 * 64 + X0], d = lat[Y1 * 64 + X1];
            return Mathf.Lerp(Mathf.Lerp(a, b, fx), Mathf.Lerp(c, d, fx), fy);
        }
        float Fbm(float u, float v, int basePeriod, int oct)
        {
            float s = 0, amp = 0.5f, norm = 0; int p = basePeriod;
            for (int o = 0; o < oct && p <= 64; o++) { s += Value(u * p, v * p, p) * amp; norm += amp; amp *= 0.5f; p *= 2; }
            return s / norm;
        }
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++)
            {
                float u = x / (float)n, v = y / (float)n;
                float a = Fbm(u, v, 4, 5), b = Fbm(u + 0.37f, v + 0.11f, 8, 4);
                a = Mathf.Clamp01((a - 0.5f) * 1.9f + 0.5f); b = Mathf.Clamp01((b - 0.5f) * 1.9f + 0.5f);
                px[y * n + x] = new Color32((byte)(a * 255), (byte)(b * 255), 128, 255);
            }
        tex.SetPixels32(px); tex.Apply(true, true);
        return tex;
    }
}
