// World atmosphere (2026-10-30 visuals pass): per-region colour grade, ambient particles, wet surfaces in rain, grass wind.
// Works with or without Enviro (MirrorEnviro adds sky / clouds / fog / god rays; this adds the life in the air and the mood).
// Every part is switchable in DFMirrorVisuals.ini (MirrorVisualSettings); -dfMirrorVisuals off = none of it.
//  - Grade: a global URP Volume above the scene's (priority 50) with white balance + colour adjustments from MirrorRegions'
//    mood at the camera (biome mix, capitals take over inside ~900 m) and the weather (storm: darker, flatter; blizzard: white).
//    Deltas on MirrorEnvironment's neutral ACES grade, kept subtle so each area's own colours stay what they are.
//  - Particles (camera-following ParticleSystems, world space, unlit; colours follow daylight): dust motes / pollen by day,
//    fireflies / glow motes at night, embers from the nearest fires (MirrorFlameLights' flames), blowing snow on snow ground,
//    sea spray near sea level, low valley / swamp mist, rain mist in storms, ash in volcanic land.
//  - Wet: rain darkens and glosses URP/Lit materials and terrain layers (player only: never edits assets in the editor).
//  - Wind: terrain grass sway follows the weather's wind.
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.Rendering;
#if DF_HDRP
using UnityEngine.Rendering.HighDefinition;   // HDRP client: the grade is an HDRP volume (WhiteBalance / ColorAdjustments of HDRP)
#else
using UnityEngine.Rendering.Universal;
#endif
using UnityEngine.SceneManagement;

[DefaultExecutionOrder(-600)]
public class MirrorAtmosphere : MonoBehaviour
{
    public static MirrorAtmosphere Instance { get; private set; }
    MirrorEnvironment env;
    Volume gradeVolume; VolumeProfile gradeProfile; WhiteBalance wb; ColorAdjustments ca;
    public RegionSample Region { get; private set; }
    public float Wetness { get; private set; }
    double lastX = double.NaN, lastZ;
    RegionMood mood = RegionMood.Neutral; bool moodInit;

    class Fx
    {
        public string key; public ParticleSystem ps; public float baseRate; public bool on = true;
        public ParticleSystem.MainModule main; public ParticleSystem.EmissionModule em;
    }
    readonly List<Fx> fx = new List<Fx>();
    Fx dust, fireflies, snowDrift, spray, mist, rainMist, ash, blizzardStreaks, lavaEmbers, acidVapour, leaves, spores;
    /// <summary>HDRP client: scale on the regional effects (ash, embers, leaves, vapour) and on the Alfar lands' own.</summary>
    float regionK = 1f, alfarK = 1f;
    readonly List<Fx> embers = new List<Fx>();
    Material matAlpha, matAdd, matMist;
    Texture2D texDot, texPuff, texLeaf;
    Material matLeaf;

    void Awake()
    {
        Instance = this;
        env = GetComponent<MirrorEnvironment>();
        if (MirrorVisualSettings.On("region_grading") && !MirrorEnvironment.GameColours) MakeGrade();
        regionK = MirrorHd.On ? Mathf.Clamp(MirrorVisualSettings.Float("regional_effects_strength", 1.7f), 0f, 4f) : 1f;
        alfarK = MirrorHd.On ? Mathf.Clamp(MirrorVisualSettings.Float("alfar_effects_strength", 2.5f), 0f, 5f) : 1f;
        if (MirrorVisualSettings.On("particles"))
        {
#if DF_HDRP
            if (MirrorHd.On && MirrorFx.OnOr("world_effects", true)) MakeWorldFields(); else   // HDRP pass 6: world-anchored fields
#endif
            MakeParticles();
        }
        MirrorEnvironment.MoonlightBoost = MirrorVisualSettings.On("bright_moonlight") ? Mathf.Clamp(MirrorVisualSettings.Float("moonlight_strength", 1.9f), 0.5f, 4f) : 1f;
        if (MirrorVisualSettings.On("wet_surfaces") && !Application.isEditor) SceneManager.sceneLoaded += OnSceneLoaded;
        if ((MirrorVisualSettings.On("frost_rock_on_snow") || MirrorVisualSettings.On("soften_dark_ground")) && !Application.isEditor) SceneManager.sceneLoaded += FrostScene;
        Debug.Log($"[DFMirror] atmosphere: grade {(gradeVolume != null)}, particles {fx.Count + embers.Count}, wet {MirrorVisualSettings.On("wet_surfaces") && !Application.isEditor}, grass wind {MirrorVisualSettings.On("wind")}");
    }

    void OnDestroy() {
#if DF_HDRP
        aurora?.Destroy();
        regionHaze?.Destroy();
#endif
        SceneManager.sceneLoaded -= OnSceneLoaded; SceneManager.sceneLoaded -= FrostScene; MirrorEnvironment.MoonlightBoost = 1f; if (Instance == this) Instance = null; }

    // ------------------------------------------------------------------ grade
    void MakeGrade()
    {
        var go = new GameObject("Mirror Region Grade");
        go.transform.SetParent(transform, false);
        gradeVolume = go.AddComponent<Volume>();
        gradeVolume.isGlobal = true; gradeVolume.priority = MirrorHd.On ? 150 : 50;   // HDRP: above MirrorHd's runtime volume (100), which holds the base grade gradeVolume.weight = 1;
        gradeProfile = ScriptableObject.CreateInstance<VolumeProfile>(); gradeProfile.name = "Mirror region grade (runtime)";
        wb = gradeProfile.Add<WhiteBalance>(true);
        ca = gradeProfile.Add<ColorAdjustments>(true);
        ca.postExposure.overrideState = true; ca.contrast.overrideState = true; ca.saturation.overrideState = true;
        ca.colorFilter.overrideState = false; ca.hueShift.overrideState = false;
        wb.temperature.overrideState = true; wb.tint.overrideState = true;
        gradeVolume.sharedProfile = gradeProfile;
    }

    void UpdateGrade(float storm, float blizzard, float rain, float day)
    {
        if (!gradeVolume) return;
        float s = Mathf.Clamp(MirrorVisualSettings.Float("grading_strength", 1f), 0, 1.5f);
        float baseExp = MirrorHd.On ? 0 : env ? env.neutralExposure : 0.8f;   // HDRP: auto exposure; the grade only adds the mood
        // HDRP pass 3: at night the region's warm / cool cast is mostly dropped (Flaming Skull's +10 temperature read as sepia at
        // midnight; the moon is the same cool white everywhere) - region_grade_night = the share kept at night
        float nightKeep = MirrorHd.On ? MirrorLighting.Current.regionGradeKeep : 1f;   // HDRP pass 6: the lighting controller decides the night grade
        float t = mood.temperature * s * nightKeep, tint = mood.tint * s * nightKeep;
        float sat = mood.saturation * s * 0.8f, con = 6 + mood.contrast * s * 0.5f, exp = baseExp + mood.exposure * s;
        // weather: storm = darker, flatter, less colour; blizzard = bright, white, almost no colour; night = a little cooler
        sat -= 12 * storm + 30 * blizzard + 6 * rain;
        con -= 4 * storm + 6 * blizzard;
        exp += -0.15f * storm - 0.08f * blizzard;
        t = Mathf.Lerp(t, MirrorHd.On ? -2 : -6, blizzard) + (MirrorHd.On ? MirrorLighting.Current.nightTemperature : -3 * (1 - day));   // HDRP: the fog is already cool-white
        // visuals2: clear daylight keeps a little more contrast and colour (the haze must not wash the distance out)
        float clearDay = day * Mathf.Clamp01(1 - storm - rain - blizzard) * (env ? 1 - env.LastOvercast : 1);
        con += 4 * clearDay * s; sat += 4 * clearDay * s;
        if (MirrorHd.On) { t += MirrorHd.GradeTemperature; sat += MirrorHd.GradeSaturation; }   // HDRP: on top of MirrorHd's base grade
        wb.temperature.value = Mathf.Clamp(t, -40, 40); wb.tint.value = Mathf.Clamp(tint, -40, 40);
        if (MirrorHd.On) exp = Mathf.Clamp(exp, -0.8f, 0.25f);   // HDRP: the grade never pushes the exposure up much (auto exposure owns it)
        ca.saturation.value = Mathf.Clamp(sat, -60, 40); ca.contrast.value = Mathf.Clamp(con, -20, 40); ca.postExposure.value = exp;
    }

    // ------------------------------------------------------------------ particles
    static Texture2D MakeDot(int n, float hard)
    {
        var t = new Texture2D(n, n, TextureFormat.RGBA32, true) { name = "dfm soft dot", wrapMode = TextureWrapMode.Clamp };
        var px = new Color32[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
            {
                float dx = (x + 0.5f) / n * 2 - 1, dy = (y + 0.5f) / n * 2 - 1, r = Mathf.Sqrt(dx * dx + dy * dy);
                float a = Mathf.Clamp01(1 - r); a = Mathf.Pow(a, hard);
                px[y * n + x] = new Color32(255, 255, 255, (byte)(a * 255));
            }
        t.SetPixels32(px); t.Apply(true, true); return t;
    }

    static Texture2D MakePuff(int n)
    {
        var t = new Texture2D(n, n, TextureFormat.RGBA32, true) { name = "dfm mist puff", wrapMode = TextureWrapMode.Clamp };
        var px = new Color32[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
            {
                float u = (x + 0.5f) / n, v = (y + 0.5f) / n, dx = u * 2 - 1, dy = v * 2 - 1, r = Mathf.Sqrt(dx * dx + dy * dy);
                float noise = 0, amp = 0.5f, f = 3;
                for (int o = 0; o < 4; o++) { noise += Mathf.PerlinNoise(u * f + 13.1f * o, v * f + 7.7f * o) * amp; amp *= 0.5f; f *= 2; }
                float a = Mathf.Clamp01(1 - r); a = a * a * (3 - 2 * a) * Mathf.Clamp01(noise * 1.6f - 0.15f);
                px[y * n + x] = new Color32(255, 255, 255, (byte)(a * 255));
            }
        t.SetPixels32(px); t.Apply(true, true); return t;
    }

    /// <summary>A small leaf: pointed ellipse with a midrib, white (tinted per particle), alpha cut-out edge.</summary>
    static Texture2D MakeLeaf(int n)
    {
        var t = new Texture2D(n, n, TextureFormat.RGBA32, true) { name = "dfm leaf", wrapMode = TextureWrapMode.Clamp };
        var px = new Color32[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
            {
                float u = (x + 0.5f) / n * 2 - 1, v = (y + 0.5f) / n * 2 - 1;
                float w = 0.48f * Mathf.Sqrt(Mathf.Max(0, 1 - v * v)) * (1 - 0.25f * v);    // wider at the stem end
                float e = Mathf.Abs(u) / Mathf.Max(1e-3f, w);
                float a = Mathf.Clamp01((1 - e) * 6f) * (Mathf.Abs(v) < 0.95f ? 1 : 0);
                float rib = Mathf.Abs(u) < 0.035f ? 0.72f : 1f;
                float shade = Mathf.Lerp(0.82f, 1f, Mathf.PerlinNoise(u * 4 + 3, v * 4 + 7)) * rib;
                byte c = (byte)(255 * shade);
                px[y * n + x] = new Color32(c, c, c, (byte)(a * 255));
            }
        t.SetPixels32(px); t.Apply(true, true); return t;
    }

    void MakeParticles()
    {
        var refs = MirrorVisualAssets.Get();
        if (!refs || !refs.particleAlpha || !refs.particleAdditive) { Debug.LogWarning("[DFMirror] atmosphere: particle materials missing (Resources/DFMirrorVisualAssets)"); return; }
        texDot = MakeDot(64, 1.6f); texPuff = MakePuff(128);
        matAlpha = new Material(refs.particleAlpha) { name = "dfm particles alpha" }; SetTex(matAlpha, texDot);
        matAdd = new Material(refs.particleAdditive) { name = "dfm particles add" }; SetTex(matAdd, texDot);
        matMist = new Material(refs.particleAlpha) { name = "dfm particles mist" }; SetTex(matMist, texPuff);
        if (MirrorHd.On) { matMist.SetFloat("_SoftFade", 4f); matAlpha.SetFloat("_SoftFade", 0.3f); }   // HDRP pass 3: big puffs fade over metres against walls / ground (owner: hard-edged mist cards)
        texLeaf = MakeLeaf(32);
        matLeaf = new Material(refs.particleAlpha) { name = "dfm particles leaves" }; SetTex(matLeaf, texLeaf);

        if (MirrorVisualSettings.On("dust_motes") && !MirrorHd.On)   // HDRP: the motes read as dark dots against the bright sky
            dust = Make("dust", MirrorHd.On ? matAdd : matAlpha,   // HDRP: lit alpha motes read as dark dots against the sky; additive glints instead
                rate: 60, life: 9, size: (0.015f, 0.04f), box: new Vector3(26, 10, 26), max: 700, noise: 0.25f, speed: 0.05f);
        if (MirrorVisualSettings.On("fireflies"))
            fireflies = Make("fireflies", matAdd, rate: 14, life: 7, size: (0.05f, 0.09f), box: new Vector3(36, 4, 36), max: 160, noise: 0.6f, speed: 0.1f, blink: true);
        if (MirrorVisualSettings.On("snow_drift"))
            snowDrift = Make("snow drift", matAlpha, rate: 220, life: 2.6f, size: (0.05f, 0.14f), box: new Vector3(40, 1.6f, 40), max: 1400, noise: 0.8f, speed: 0f, stretch: 3.5f);
        if (MirrorVisualSettings.On("sea_spray"))
            spray = Make("sea spray", matMist, rate: 10, life: 5, size: (2.5f, 6f), box: new Vector3(60, 2, 60), max: 120, noise: 0.5f, speed: 0.4f);
        if (MirrorVisualSettings.On("valley_mist"))
            mist = Make("valley mist", matMist, rate: 7, life: 22, size: MirrorHd.On ? (9f, 20f) : (14f, 28f), box: new Vector3(140, 6, 140), max: 220, noise: 0.15f, speed: 0.05f);
        if (mist != null && MirrorHd.On) mist.ps.GetComponent<ParticleSystemRenderer>().maxParticleSize = 0.6f;
        if (MirrorVisualSettings.On("enviro_rain_snow") || MirrorVisualSettings.On("valley_mist"))
            rainMist = Make("rain mist", matMist, rate: 16, life: 6, size: (8f, 18f), box: new Vector3(80, 18, 80), max: 160, noise: 0.4f, speed: 0f);
        if (MirrorVisualSettings.On("snow_drift"))
            blizzardStreaks = Make("blizzard streaks", matAlpha, rate: 3200, life: 1.4f, size: MirrorHd.On ? (0.012f, 0.03f) : (0.03f, 0.075f),   // HDRP: finer streaks (big soft ovals at the lens)
                box: new Vector3(34, 16, 34), max: 5000, noise: 1.2f, speed: 0f, stretch: 6f);
        if (MirrorVisualSettings.On("ash"))
            ash = Make("ash", matAlpha, rate: 90, life: 10, size: (0.02f, 0.06f), box: new Vector3(40, 14, 40), max: 900, noise: 0.5f, speed: 0f);
        if (MirrorVisualSettings.On("lava_embers"))
            lavaEmbers = Make("lava embers", matAdd, rate: 70, life: 4.5f, size: (0.025f, 0.06f), box: new Vector3(70, 1.5f, 70), max: 500, noise: 0.9f, speed: 0.6f, up: true);
        if (lavaEmbers != null) { var ls = lavaEmbers.ps.shape; ls.shapeType = ParticleSystemShapeType.Box; ls.scale = new Vector3(70, 1.5f, 70); ls.rotation = Vector3.zero; }
        if (MirrorVisualSettings.On("acid_vapour"))
            acidVapour = Make("acid vapour", matMist, rate: 6, life: 14, size: MirrorHd.On ? (3f, 7f) : (6f, 14f), box: new Vector3(90, 2, 90), max: 140, noise: 0.25f, speed: 0.15f);
        if (acidVapour != null && MirrorHd.On) { acidVapour.ps.GetComponent<ParticleSystemRenderer>().maxParticleSize = 0.18f; var am = acidVapour.main; am.maxParticles = 400; }   // HDRP pass 3: smaller, denser puffs that never fill the lens (owner: huge glowing blobs)
        if (MirrorVisualSettings.On("falling_leaves") && matLeaf)
        {
            leaves = Make("falling leaves", matLeaf, rate: 40, life: 9, size: (0.07f, 0.13f), box: new Vector3(40, 3, 40), max: 420, noise: 0.9f, speed: 0f);
            var lr = leaves.ps.GetComponent<ParticleSystemRenderer>(); lr.maxParticleSize = 0.03f;
            var rot = leaves.ps.rotationOverLifetime; rot.enabled = true; rot.z = new ParticleSystem.MinMaxCurve(-3f, 3f);
            var ln = leaves.ps.noise; ln.frequency = 0.6f; ln.scrollSpeed = 0.5f;
        }
        if (MirrorHd.On && MirrorVisualSettings.On("alfar_spores"))   // HDRP client: drifting pale spores in the Alfar lands
            spores = Make("alfar spores", matAlpha, rate: 140, life: 10, size: (0.025f, 0.06f), box: new Vector3(44, 12, 44), max: 1600, noise: 0.7f, speed: 0.05f);
        if (MirrorVisualSettings.On("embers"))
            for (int i = 0; i < 6; i++)
                embers.Add(Make("embers " + i, matAdd, rate: 9, life: 2.4f, size: (0.02f, 0.05f), box: new Vector3(0.6f, 0.2f, 0.6f), max: 60, noise: 0.9f, speed: 1.2f, up: true));
    }

    /// <summary>URP particle shaders read _BaseMap, the HDRP ambient particle shaders _MainTex.</summary>
    public static void SetTex(Material m, Texture t) { if (m.HasProperty("_BaseMap")) m.SetTexture("_BaseMap", t); if (m.HasProperty("_MainTex")) m.SetTexture("_MainTex", t); }

    Fx Make(string key, Material mat, float rate, float life, (float a, float b) size, Vector3 box, int max, float noise, float speed, bool blink = false, float stretch = 0, bool up = false)
    {
        var go = new GameObject("Mirror Atmosphere " + key);
        go.transform.SetParent(transform, false);
        var ps = go.AddComponent<ParticleSystem>();
        ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = ps.main;
        main.loop = true; main.playOnAwake = false; main.duration = 10;
        main.startLifetime = new ParticleSystem.MinMaxCurve(life * 0.7f, life * 1.3f);
        main.startSpeed = new ParticleSystem.MinMaxCurve(0, speed);
        main.startSize = new ParticleSystem.MinMaxCurve(size.a, size.b);
        main.maxParticles = max; main.simulationSpace = ParticleSystemSimulationSpace.World;
        main.scalingMode = ParticleSystemScalingMode.Hierarchy;
        main.startRotation = new ParticleSystem.MinMaxCurve(0, Mathf.PI * 2);
        var em = ps.emission; em.rateOverTime = rate;
        var sh = ps.shape; sh.enabled = true; sh.shapeType = ParticleSystemShapeType.Box; sh.scale = box;
        if (up) { sh.shapeType = ParticleSystemShapeType.Cone; sh.angle = 12; sh.radius = 0.3f; sh.rotation = new Vector3(-90, 0, 0); }
        var n = ps.noise; n.enabled = noise > 0; n.strength = noise; n.frequency = 0.35f; n.scrollSpeed = 0.2f; n.quality = ParticleSystemNoiseQuality.Low;
        var col = ps.colorOverLifetime; col.enabled = true;
        var g = new Gradient();
        if (blink)
            g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) },
                      new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 0.15f), new GradientAlphaKey(0.1f, 0.35f), new GradientAlphaKey(1, 0.55f), new GradientAlphaKey(0.2f, 0.8f), new GradientAlphaKey(0, 1) });
        else if (up)
            g.SetKeys(new[] { new GradientColorKey(new Color(1f, 0.85f, 0.55f), 0), new GradientColorKey(new Color(1f, 0.35f, 0.08f), 0.6f), new GradientColorKey(new Color(0.4f, 0.05f, 0f), 1) },
                      new[] { new GradientAlphaKey(1, 0), new GradientAlphaKey(0.9f, 0.5f), new GradientAlphaKey(0, 1) });
        else
            g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) },
                      new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 0.2f), new GradientAlphaKey(1, 0.75f), new GradientAlphaKey(0, 1) });
        col.color = g;
        var vel = ps.velocityOverLifetime; vel.enabled = true; vel.space = ParticleSystemSimulationSpace.World;
        vel.x = 0; vel.y = 0; vel.z = 0;
        if (up) { var lim = ps.limitVelocityOverLifetime; lim.enabled = true; lim.limit = 2.2f; lim.dampen = 0.15f; }
        var r = ps.GetComponent<ParticleSystemRenderer>();
        r.sharedMaterial = mat; r.shadowCastingMode = ShadowCastingMode.Off; r.receiveShadows = false;
        r.lightProbeUsage = LightProbeUsage.Off; r.reflectionProbeUsage = ReflectionProbeUsage.Off;
        if (stretch > 0) { r.renderMode = ParticleSystemRenderMode.Stretch; r.velocityScale = 0; r.lengthScale = stretch; }
        else r.renderMode = ParticleSystemRenderMode.Billboard;
        r.maxParticleSize = size.b < 0.2f ? 0.012f : 3f;   // small flakes / motes never grow into blobs right at the lens
        MirrorAirGate.Register(r);   // 2026-11-01: fades out under water
        var f = new Fx { key = key, ps = ps, baseRate = rate, main = main, em = em };
        go.SetActive(false); f.on = false;
        fx.Add(f);
        return f;
    }

    void Drive(Fx f, float k, Vector3 pos, Color c, Vector3 wind, float windY = 0)
    {
        if (f == null) return;
        if (MirrorHd.DebugFlags != null && MirrorHd.DebugFlags.Contains("+no" + f.key.Replace(" ", ""))) k = 0;   // shot diagnostics: "+novalleymist", "+noseaspray", "+noacidvapour", ...
        bool on = k > 0.01f;
        if (on != f.on) { f.on = on; f.ps.gameObject.SetActive(on); if (on) f.ps.Play(); }
        if (!on) return;
        f.ps.transform.position = pos;
        f.em.rateOverTimeMultiplier = f.baseRate * Mathf.Min(k, 6f);
        f.main.startColor = c;
        var v = f.ps.velocityOverLifetime; v.x = wind.x; v.y = windY; v.z = wind.z;
    }

    // ------------------------------------------------------------------ wet surfaces
    struct WetMat { public float smooth; public Color col; public bool hasCol; }
    readonly Dictionary<Material, WetMat> wetMats = new Dictionary<Material, WetMat>();
    readonly Dictionary<TerrainLayer, float> wetLayers = new Dictionary<TerrainLayer, float>();
    float appliedWet = -1; bool wetDirty;
    static readonly int SmoothId = Shader.PropertyToID("_Smoothness"), BaseColId = Shader.PropertyToID("_BaseColor"), SurfaceId = Shader.PropertyToID("_Surface");

    void OnSceneLoaded(Scene s, LoadSceneMode m) { CollectWet(s); wetDirty = true; }

    void CollectWet(Scene s)
    {
        if (!s.isLoaded) return;
        foreach (var root in s.GetRootGameObjects())
        {
            foreach (var r in root.GetComponentsInChildren<MeshRenderer>(true))
                foreach (var mat in r.sharedMaterials)
                {
                    if (!mat || wetMats.ContainsKey(mat) || !mat.shader || !MirrorHd.IsLit(mat.shader)) continue;   // URP Lit or its HDRP twin DFMirror/HDLit
                    if (mat.HasProperty(SurfaceId) && mat.GetFloat(SurfaceId) > 0.5f) continue;   // transparent: leave
                    if (!mat.HasProperty(SmoothId)) continue;
                    wetMats[mat] = new WetMat { smooth = mat.GetFloat(SmoothId), hasCol = mat.HasProperty(BaseColId), col = mat.HasProperty(BaseColId) ? mat.GetColor(BaseColId) : Color.white };
                }
            foreach (var t in root.GetComponentsInChildren<Terrain>(true))
                if (t.terrainData) foreach (var l in t.terrainData.terrainLayers) if (l && !wetLayers.ContainsKey(l)) wetLayers[l] = l.smoothness;
        }
    }

    void ApplyWet(float w)
    {
        float s = Mathf.Clamp(MirrorVisualSettings.Float("wet_strength", 1f), 0, 1.5f) * w;
        foreach (var kv in wetMats)
        {
            if (!kv.Key) continue;
            kv.Key.SetFloat(SmoothId, Mathf.Lerp(kv.Value.smooth, Mathf.Max(kv.Value.smooth, 0.78f), s * 0.85f));
            if (kv.Value.hasCol) { var c = kv.Value.col; float d = Mathf.Lerp(1, 0.7f, s); kv.Key.SetColor(BaseColId, new Color(c.r * d, c.g * d, c.b * d, c.a)); }
        }
        foreach (var kv in wetLayers) if (kv.Key) kv.Key.smoothness = Mathf.Lerp(kv.Value, Mathf.Max(kv.Value, 0.6f), s * 0.8f);
        Shader.SetGlobalFloat("_DFWetness", s);
        appliedWet = w;
    }

    // ------------------------------------------------------------------ frosted rock on snow tiles (visuals2)
    // The original snow tiles paint their dark mossy rock layer (terrain_rock_dark_01 -> PW_Stone_Grey_02_Cliff_Moss) in wide soft
    // blobs on gentle snow slopes; in Unity these read as dirty smudges, most of all in a whiteout (the Niflheim blizzard
    // "blotch"). On tiles that are mostly snow, every non-snow layer gets a per-tile copy brightened towards a frosted grey
    // (diffuse remap scale; the original layer asset and the other tiles are untouched). Player only, memory only.
    readonly HashSet<int> frosted = new HashSet<int>();
    void FrostScene(Scene sc, LoadSceneMode m)
    {
        if (!sc.isLoaded) return;
        var shift = MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift : Vector3.zero;
        foreach (var root in sc.GetRootGameObjects())
            foreach (var t in root.GetComponentsInChildren<Terrain>(true))
            {
                if (!t || !t.terrainData || !frosted.Add(t.GetInstanceID())) continue;
                var d = t.terrainData;
                Vector3 c = t.transform.position + d.size * 0.5f + shift;
                var rs = MirrorRegions.Sample(c.x, c.z);
                if (!rs.valid) continue;
                if (rs.snow < 0.6f || !MirrorVisualSettings.On("frost_rock_on_snow"))
                {
                    // HDRP client: the original's dark mossy rock / dense dark forest floor layers are painted in soft blobs; under
                    // HDRP's light they read as dark-brown smudges on the grey hills. A per-tile copy is lifted towards its neighbours.
                    if (MirrorVisualSettings.On("soften_dark_ground")) SoftenDark(t, d);
                    continue;
                }
                var layers = d.terrainLayers; bool changed = false;
                for (int i = 0; i < layers.Length; i++)
                {
                    var l = layers[i];
                    if (!l || !l.diffuseTexture) continue;
                    string n = l.diffuseTexture.name.ToLowerInvariant() + " " + l.name.ToLowerInvariant();
                    if (n.Contains("snow") || n.Contains("ice") || n.Contains("glacier")) continue;
                    var f = new TerrainLayer
                    {
                        name = l.name + " (frost)", diffuseTexture = l.diffuseTexture, normalMapTexture = l.normalMapTexture, maskMapTexture = l.maskMapTexture,
                        tileSize = l.tileSize, tileOffset = l.tileOffset, metallic = l.metallic, smoothness = l.smoothness, normalScale = l.normalScale,
                        specular = l.specular, diffuseRemapMin = l.diffuseRemapMin, maskMapRemapMin = l.maskMapRemapMin, maskMapRemapMax = l.maskMapRemapMax,
                    };
                    var mx = l.diffuseRemapMax; float k = Mathf.Lerp(1f, 1.75f, Mathf.InverseLerp(0.6f, 0.9f, rs.snow));
                    f.diffuseRemapMax = new Vector4(mx.x * k * 0.97f, mx.y * k, mx.z * k * 1.06f, mx.w);
                    layers[i] = f; changed = true;
                }
                if (changed) { d.terrainLayers = layers; Debug.Log($"[DFMirror] atmosphere: frosted rock layers on {t.name} (snow {rs.snow:F2})"); }
            }
    }

    static readonly string[] darkLayerNames = { "cliff_moss", "rock_dark", "dense_dark", "burned_ground" };
    void SoftenDark(Terrain t, TerrainData d)
    {
        var layers = d.terrainLayers; bool changed = false;
        float k = Mathf.Clamp(MirrorVisualSettings.Float("soften_dark_ground_strength", 1.45f), 1f, 2.5f);
        for (int i = 0; i < layers.Length; i++)
        {
            var l = layers[i]; if (!l || !l.diffuseTexture) continue;
            string n = (l.diffuseTexture.name + " " + l.name).ToLowerInvariant();
            bool dark = false; foreach (var dn in darkLayerNames) if (n.Contains(dn)) dark = true;
            if (!dark) continue;
            var f = new TerrainLayer
            {
                name = l.name + " (softened)", diffuseTexture = l.diffuseTexture, normalMapTexture = l.normalMapTexture, maskMapTexture = l.maskMapTexture,
                tileSize = l.tileSize, tileOffset = l.tileOffset, metallic = l.metallic, smoothness = l.smoothness, normalScale = l.normalScale,
                specular = l.specular, diffuseRemapMin = l.diffuseRemapMin, maskMapRemapMin = l.maskMapRemapMin, maskMapRemapMax = l.maskMapRemapMax,
            };
            var mx = l.diffuseRemapMax; f.diffuseRemapMax = new Vector4(mx.x * k * 0.97f, mx.y * k * 0.97f, mx.z * k * 1.04f, mx.w);   // a touch less brown
            layers[i] = f; changed = true;
        }
        if (changed) { d.terrainLayers = layers; Debug.Log($"[DFMirror] atmosphere: softened dark ground layers on {t.name}"); }
    }

    // ------------------------------------------------------------------ grass wind
    float appliedGrassWind = -1;
    void ApplyGrassWind(float wind)
    {
        if (Application.isEditor || Mathf.Abs(wind - appliedGrassWind) < 0.05f) return;
        appliedGrassWind = wind;
        foreach (var t in Terrain.activeTerrains)
        {
            if (!t || !t.terrainData) continue;
            var d = t.terrainData;
            d.wavingGrassStrength = Mathf.Lerp(0.25f, 1f, wind); d.wavingGrassSpeed = Mathf.Lerp(0.25f, 0.9f, wind); d.wavingGrassAmount = Mathf.Lerp(0.2f, 1f, wind);
        }
    }

    // ------------------------------------------------------------------ per frame
    float nextFireScan; readonly List<Vector3> fires = new List<Vector3>();
    float nextWetScan;

    void LateUpdate()
    {
        var r = MirrorReader.Instance;
        if (!(r && r.HasFrame && r.Current.InWorld) || !env) return;
        var h = r.Current;
        var cam = Camera.main; if (!cam) return;
        if (r.ClientSceneActive) return;

        if (double.IsNaN(lastX) || System.Math.Abs(h.camX - lastX) + System.Math.Abs(h.camZ - lastZ) > 8)
        { Region = MirrorRegions.Sample(h.camX, h.camZ); lastX = h.camX; lastZ = h.camZ; }
        var target = Region.valid ? Region.mood : RegionMood.Neutral;
        if (!moodInit) { mood = target; moodInit = true; }
        else mood = RegionMood.Lerp(mood, target, 1 - Mathf.Exp(-Time.unscaledDeltaTime / 2f));

        // 2026-11-01: under water counts as "under" too (MirrorAirGate, eased 0.25 s): no mist, motes, ash, embers, vapour,
        // aurora, wisps, haze or region air while the camera is submerged - only the underwater look
        float day = env.DayI, rain = env.RainI, snow = env.SnowI, storm = env.StormI, under = Mathf.Max(env.Underground, 1f - MirrorAirGate.Visible);
        float blizzard = 0, wind = Mathf.Clamp01(0.15f + 0.6f * storm + 0.3f * rain + 0.25f * snow);
        Vector3 windDir = new Vector3(0.92f, 0, 0.39f); bool covered = under > 0.5f;
#if ENVIRO_3
        var me = MirrorEnviro.Instance;
        if (me && me.Running) { blizzard = me.wBlizzard; wind = Mathf.Clamp01(me.Wind); windDir = me.WindDir; covered |= me.Covered; }
#endif
        var hw = MirrorHdWeather.Instance;   // HDRP client
        if (hw) { blizzard = hw.Blizzard; wind = Mathf.Clamp01(hw.Wind); windDir = hw.WindDir; covered |= hw.Covered; }
        if (!MirrorVisualSettings.On("wind")) wind = 0.1f;
        UpdateGrade(storm, blizzard, rain, day);

        // light level for the unlit particles (gamma-ish)
        float light = Mathf.Lerp(0.07f, 1f, day) * Mathf.Lerp(1, 0.6f, env.LastOvercast);
        if (MirrorHd.On) light = 1f;   // HDRP pass 3: the particle shaders are lit by the sky ambient + sun themselves (colours below are albedo)
        Color sunTint = env.sun ? Color.Lerp(Color.white, env.sun.color, 0.4f) : Color.white;
        var cp = cam.transform.position;
        float ground = GroundUnder(cp);
        float gy = float.IsNaN(ground) ? cp.y - 2f : ground;
        float camAboveSea = (float)h.camY - MirrorRegions.SeaLevel;
        Vector3 wv = windDir.normalized;
        float precip = Mathf.Clamp01(rain + storm + snow);
        float notUnder = 1 - under;

        if (fx.Count > 0)
        {
            // dust motes / pollen: by day, dry air; drift with the wind
            Drive(dust, mood.dust * day * (1 - precip) * notUnder * (covered ? 0.4f : 1), new Vector3(cp.x, cp.y + 1, cp.z), sunTint * new Color(1f, 0.97f, 0.9f, 0.38f) * light, wv * (0.2f + wind * 1.5f), 0.02f);
            // fireflies / glow motes: night, low to the ground, calm dry air; Shoal (cool, tinted) glows teal
            bool cool = mood.temperature < -2 && mood.tint > 2;
            Color ff = cool ? new Color(0.45f, 0.95f, 1f, 0.9f) : new Color(0.85f, 1f, 0.35f, 0.9f);
            Drive(fireflies, mood.fireflies * (1 - day) * (1 - precip) * (1 - wind * 0.7f) * notUnder * (snow > 0.2f ? 0 : 1), new Vector3(cp.x, gy + 1.5f, cp.z), ff, wv * 0.2f);
            // blowing snow: on snow ground, needs wind (Niflheim blizzard: a lot)
            float drift = (mood.snowDrift * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.25f, 0.7f, wind)) * Mathf.Clamp01(snow * 2f) * 1.5f + blizzard * 2f) * notUnder * (covered ? 0 : 1);
            Color snowCol = new Color(0.95f, 0.97f, 1f, 0.75f) * Mathf.Lerp(0.15f, 1f, day);
            // (visuals2) streaks only in a real blizzard / snow storm: a 1 % blizzard weight leaking into a rain storm drew white ovals
            Drive(blizzardStreaks, (Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.15f, 0.6f, blizzard)) * 2.5f + (snow > 0.25f ? snow * storm : 0)) * notUnder * (covered ? 0 : 1), new Vector3(cp.x, cp.y + 2f, cp.z), new Color(1f, 1f, 1f, 1f) * Mathf.Lerp(0.2f, 1.15f, day), wv * Mathf.Lerp(8f, 18f, wind), -3f);
            Drive(snowDrift, drift, new Vector3(cp.x, gy + 0.6f, cp.z), snowCol, wv * Mathf.Lerp(3f, 16f, wind), -0.2f);
            // sea spray: near sea level on the coast, more in storms
            float sp = camAboveSea < 30 ? Mathf.Clamp01(Region.coast) * Mathf.InverseLerp(30, 5, camAboveSea) * (0.25f + 1.5f * storm + 0.5f * wind) : 0;
            sp *= Mathf.Clamp01(1 - 2f * Mathf.Max(snow, blizzard));   // (visuals2) frozen sea / blizzard: no grey spray puffs
            Drive(spray, sp * (MirrorVisualSettings.On("sea_spray") ? 1 : 0) * notUnder, new Vector3(cp.x, MirrorOrigin.ToUnity(0, MirrorRegions.SeaLevel, 0).y + 1f, cp.z), new Color(0.92f, 0.95f, 1f, 0.22f) * light, wv * Mathf.Lerp(1f, 9f, wind), 0.3f);
            // valley mist: low banks; thicker at dawn / dusk / night and in swamps / forests, thinned by wind and midday sun
            float twilight = 1 - Mathf.Abs(day * 2 - 1);
            float mk = mood.mist * Mathf.Lerp(0.35f, 1f, Mathf.Max(twilight, 1 - day)) * (1 - wind * 0.6f) * notUnder * (1 - blizzard);
            Color fogC = MirrorHd.On ? new Color(0.86f, 0.89f, 0.93f) : RenderSettings.fogColor; fogC.a = MirrorHd.On ? 0.13f : 0.16f;
            Drive(mist, mk, new Vector3(cp.x, gy + 2f, cp.z), fogC, wv * (0.3f + wind));
            // rain mist / spray in the air: storms and heavy rain
            // (visuals2) rain only (snow / blizzard: none - its dark puffs stood out as blotches on bright snow); lit grey, not the
            // Unity fog colour (darker than Enviro's fog it sits in)
            float rm = (storm * 0.8f + rain * 0.35f) * notUnder * (covered ? 0 : 1) * Mathf.Clamp01(1 - 2f * Mathf.Max(snow, blizzard));
            Color rmC = new Color(0.62f, 0.65f, 0.70f, 0.10f) * light; rmC.a = 0.10f;
            Drive(rainMist, rm, new Vector3(cp.x, cp.y + 4f, cp.z), rmC, wv * Mathf.Lerp(4f, 14f, wind), -1.5f);
            // ash: volcanic land, slow fall
            Drive(ash, mood.ash * regionK * notUnder * (1 - rain), new Vector3(cp.x, cp.y + 6, cp.z), new Color(0.35f, 0.33f, 0.32f, 0.8f) * Mathf.Lerp(0.3f, 1f, day), wv * (0.3f + wind * 2), -0.6f);
            // (visuals2) volcanic land: embers rising from the ground (the lava glow), acid vapour in the Alfar lands, autumn leaves
            float volc = Mathf.Clamp01(Mathf.Max(Region.volcanic * 1.5f, mood.ash));
            Drive(lavaEmbers, volc * regionK * notUnder * (1 - rain) * (covered ? 0.3f : 1) * Mathf.Lerp(0.6f, 1.3f, 1 - day), new Vector3(cp.x, gy + 0.5f, cp.z), new Color(1f, 0.55f, 0.2f, 1f), wv * wind * 2f, 0.5f);
            float alfarLand = Region.race != null && Region.race.Length > 2 ? Region.race[2] : 0;
            float acid = Mathf.Clamp01(Mathf.Max(Region.alfar * 1.5f, alfarLand * 0.8f)) * Mathf.Lerp(0.5f, 1f, Mathf.InverseLerp(60, 5, camAboveSea)) * (1 - wind * 0.6f);
            Color acidC = new Color(0.70f, 0.78f, 0.52f, 0.11f) * Mathf.Max(light, 0.15f); acidC.a = 0.11f;
            if (MirrorHd.On) { acidC = new Color(0.60f, 0.76f, 0.40f); acidC.a = Mathf.Lerp(0.07f, 0.13f, Mathf.Clamp01((alfarK - 1) / 2f)); }   // HDRP pass 3: sickly green-yellow albedo, lit by the scene (never self-glowing)
            Drive(acidVapour, acid * alfarK * notUnder * (1 - blizzard), new Vector3(cp.x, gy + 1.2f, cp.z), acidC, wv * (0.2f + wind), 0.12f);
            float autumn = Mathf.Clamp01(Region.autumn * 1.6f) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.1f, 0.5f, Region.forest));
            if (leaves != null)
            {
                Drive(leaves, autumn * regionK * notUnder * (covered ? 0 : 1) * (1 - snow) * Mathf.Lerp(1f, 2f, wind), new Vector3(cp.x, cp.y + 6f, cp.z), Color.white, wv * Mathf.Lerp(0.4f, 4f, wind), -0.9f);
                // autumn colours (rust, copper, amber, a few still green), lit by the daylight
                leaves.main.startColor = new ParticleSystem.MinMaxGradient(new Color(0.62f, 0.25f, 0.10f, 1) * Mathf.Max(light, 0.1f), new Color(0.80f, 0.55f, 0.18f, 1) * Mathf.Max(light, 0.1f));
            }
            // embers at the nearest fires (MirrorFlameLights' flames, rescanned twice a second)
            if (embers.Count > 0)
            {
                if (Time.unscaledTime > nextFireScan) { nextFireScan = Time.unscaledTime + 0.5f; ScanFires(cp); }
                float ek = Mathf.Max(0.6f, mood.embers) * Mathf.Lerp(1f, 0.5f, rain);
                for (int i = 0; i < embers.Count; i++)
                {
                    bool has = i < fires.Count;
                    Drive(embers[i], has ? ek * regionK * notUnder : 0, has ? fires[i] : cp, new Color(1f, 0.6f, 0.25f, 1f), wv * wind * 1.5f, 0.6f);
                }
            }
        }

        // wet surfaces: wet up in ~20 s of rain, dry in ~2 min
        if (MirrorVisualSettings.On("wet_surfaces") && !Application.isEditor)
        {
            float want = covered ? Wetness : Mathf.Clamp01(rain + storm) * (1 - Mathf.Clamp01(snow * 1.5f));
            float tau = want > Wetness ? 20f : 120f;
            Wetness += (want - Wetness) * (1 - Mathf.Exp(-Time.unscaledDeltaTime / tau));
            if (Time.unscaledTime > nextWetScan) { nextWetScan = Time.unscaledTime + 15f; for (int i = 0; i < SceneManager.sceneCount; i++) CollectWet(SceneManager.GetSceneAt(i)); wetDirty = true; }
            if (Mathf.Abs(Wetness - appliedWet) > 0.04f || (wetDirty && Wetness > 0.02f)) { ApplyWet(Wetness); wetDirty = false; }
        }
#if DF_HDRP
        if (worldFx.Count > 0) DriveWorldFields(cam, day, rain, snow, storm, blizzard, wind, wv, notUnder, covered);
#endif
        // HDRP client: the Alfar lands - drifting spores, a low violet haze in the hollows, violet-tinted air (one sun)
        if (spores != null) Drive(spores, Mathf.Clamp01(Mathf.Max(Region.alfar * 1.5f, (Region.race != null && Region.race.Length > 2 ? Region.race[2] : 0) * 0.8f)) * alfarK * 0.6f * notUnder * (covered ? 0.4f : 1) * (1 - blizzard),
            new Vector3(cp.x, gy + 4f, cp.z), new Color(0.80f, 0.92f, 0.62f, 0.55f) * Mathf.Max(light, 0.25f), wv * (0.15f + wind * 0.8f), 0.05f);
#if DF_HDRP
        float alfarK0 = Mathf.Clamp01(Mathf.Max(Region.alfar * 1.5f, (Region.race != null && Region.race.Length > 2 ? Region.race[2] : 0) * 0.8f)) * notUnder * (1 - blizzard) * (covered ? 0.3f : 1);
        // HDRP pass 3: ground auroras (owner: real northern lights brought down to the ground) replace the wisp ribbons
        if (MirrorHdAurora.On) { if (aurora == null) aurora = new MirrorHdAurora(transform); aurora.Drive(cp, notUnder * (1 - blizzard) * (covered ? 0.3f : 1), day, p => { var g = GroundUnder(p); return float.IsNaN(g) ? gy : g; }); AuroraActive = aurora.Active; }
        MirrorHdWisps.Drive(transform, cam, notUnder * (1 - blizzard) * (covered ? 0.3f : 1), wv * Mathf.Lerp(0.6f, 2.5f, wind), day);   // HDRP pass 7 (aurora agent): world-anchored Alfar wisps
        DriveWisps(cp, gy, alfarK0, wv, wind);
        if (MirrorFx.OnOr("world_effects", true)) AlfarHazeCells(cam, notUnder * (1 - blizzard) * (1 - wind * 0.5f), day); else
        AlfarHaze(cp, gy,Mathf.Clamp01(Mathf.Max(Region.alfar * 1.5f, (Region.race != null && Region.race.Length > 2 ? Region.race[2] : 0) * 0.8f)) * notUnder * (1 - blizzard) * (1 - wind * 0.5f), day);
        // HDRP pass 7: the race land's own air (fog scatter tint; density / lamp filter published for the lighting controller)
        MirrorRegionAir.Update(Region.valid ? Region.race : null, notUnder * (covered ? 0.3f : 1f) * (1 - 0.7f * Mathf.Max(storm, blizzard)), Time.unscaledDeltaTime);
        MirrorHd.RegionFogTint *= MirrorRegionAir.Current.fogTint;
#endif
        if (MirrorVisualSettings.On("wind")) ApplyGrassWind(wind);
    }

#if DF_HDRP
    // ------------------------------------------------------------------ HDRP pass 6: world-anchored regional effects
    // Every regional effect is a MirrorFxField: born at world points weighted by its own 64 m cell's region (MirrorWorldCells), on
    // the terrain under that point, stationary as the player moves, fading out with distance with growing sprites (far LOD).
    // Ash also has a far ash haze; the Alfar hollow haze is world-cell local volumetric fog (AlfarHazeCells). Colours are albedo:
    // the HDRP particle shaders light them with the scene (ambient + the one sun / moon); embers and fireflies glow by themselves.
    readonly List<MirrorFxField> worldFx = new List<MirrorFxField>();
    MirrorFxField wAsh, wAshHaze, wLava, wLeaves, wAcid, wSpores, wMist, wSpray, wFireflies;
    // HDRP pass 7: race lands (see MirrorRegionAir.cs for the air / haze half)
    MirrorFxField wOrkEmbers, wOrkAsh, wPollen, wMotes, wElfMist, wPeakSnow, wForestFog;
    MirrorFxField wFogBanks, wPetals, wElfWisps, wSummitClouds, wEddies;   // HDRP pass 8
    MirrorRegionHaze regionHaze; Material acidMat; float peakSeaY;
    public MirrorRegionHaze RegionHaze => regionHaze;
    /// <summary>The acid vapour's night glow this frame (pre-exposed rgb; 0 by day).</summary>
    public Color AcidGlow { get; private set; }
    ParticleSystem fireEmbers; readonly List<(Vector3 p, float w)> fireSpots = new List<(Vector3, float)>();
    public IReadOnlyList<MirrorFxField> WorldFields => worldFx;
    public int FireEmberSpots => fireSpots.Count;
    float gRainA, snowA;

    MirrorFxField Add(MirrorFxField f) { worldFx.Add(f); return f; }

    /// <summary>Batch test hooks (DFMirrorWorldFxTest): build / drive the world fields without a server frame.</summary>
    /// <summary>Options > Graphics (HDRP) changed (MirrorGraphics): the regional / Alfar strengths again, times the effects intensity.</summary>
    public void RefreshStrengths()
    {
        regionK = MirrorHd.On ? Mathf.Clamp(MirrorVisualSettings.Float("regional_effects_strength", 1.7f), 0f, 4f) * MirrorGraphics.EffectsScale : 1f;
        alfarK = MirrorHd.On ? Mathf.Clamp(MirrorVisualSettings.Float("alfar_effects_strength", 2.5f), 0f, 5f) * MirrorGraphics.EffectsScale : 1f;
    }

    public void TestBuild() { regionK = Mathf.Clamp(MirrorVisualSettings.Float("regional_effects_strength", 1.7f), 0f, 4f); alfarK = Mathf.Clamp(MirrorVisualSettings.Float("alfar_effects_strength", 2.5f), 0f, 5f); if (worldFx.Count == 0) MakeWorldFields(); nextHazeScan = 0; }
    public void TestDrive(Camera cam, float day, float rain, float snow, float storm, float blizzard, float wind, Vector3 wv) { DriveWorldFields(cam, day, rain, snow, storm, blizzard, wind, wv, 1f, false); AlfarHazeCells(cam, 1f, day); }

    void MakeWorldFields()
    {
        var refs = MirrorVisualAssets.Get();
        if (!refs || !refs.particleAlpha || !refs.particleAdditive) { Debug.LogWarning("[DFMirror] atmosphere: particle materials missing (Resources/DFMirrorVisualAssets)"); return; }
        var A = refs.particleAlpha; var Ad = refs.particleAdditive;
        if (MirrorVisualSettings.On("ash"))
        {
            wAsh = Add(new MirrorFxField { name = "ash", nearR = 35, farR = 70, density = 0.3f, h0 = 1, h1 = 26, life0 = 7, life1 = 13, size0 = 0.02f, size1 = 0.06f,
                maxParticles = 6000, maxEmitPerFrame = 600, weight = c => c.ash }.Build(transform, MirrorFx.Mat(A, "dfm ash", MirrorFxTextures.Dot, 0.3f)));
            wAsh.pr.maxParticleSize = 0.012f; Turb(wAsh, 0.5f, 0.35f);
            // far: ash haze over the volcanic land (large soft dark puffs high in the air) to the view distance
            wAshHaze = Add(new MirrorFxField { name = "ash haze", innerR = 40, innerFull = 120, nearR = 500, farR = 1600, sizeGrowStart = 150, sizeGrowFar = 2.5f, density = 1f / 2600f,
                h0 = 6, h1 = 40, life0 = 18, life1 = 30, size0 = 22, size1 = 45, maxParticles = 1500, maxEmitPerFrame = 120, weight = c => c.ash }
                .Build(transform, MirrorFx.Mat(A, "dfm ash haze", MirrorFxTextures.Puff, 6f)));
            wAshHaze.pr.maxParticleSize = 0.45f;
        }
        if (MirrorVisualSettings.On("lava_embers"))
        {
            wLava = Add(new MirrorFxField { name = "lava embers", nearR = 50, farR = 180, sizeGrowStart = 40, sizeGrowFar = 3f, density = 0.02f, h0 = 0, h1 = 1.5f, rise0 = 0.5f, rise1 = 2.2f, spread = 0.4f,
                life0 = 3.2f, life1 = 5.8f, size0 = 0.025f, size1 = 0.06f, maxParticles = 2500, maxEmitPerFrame = 300, weight = c => Mathf.Clamp01(Mathf.Max(c.volcanic * 1.5f, c.ash)) }
                .Build(transform, MirrorFx.Mat(Ad, "dfm lava embers", MirrorFxTextures.Dot, 0.3f), EmberGradient()));
            wLava.pr.maxParticleSize = 0.012f; Turb(wLava, 0.9f, 0.35f);
        }
        if (MirrorVisualSettings.On("falling_leaves"))
        {
            wLeaves = Add(new MirrorFxField { name = "falling leaves", nearR = 35, farR = 70, density = 0.12f, h0 = 3, h1 = 14, life0 = 6, life1 = 12, size0 = 0.07f, size1 = 0.13f,
                maxParticles = 5000, maxEmitPerFrame = 400, useAltColor = true, altColor = new Color(0.80f, 0.55f, 0.18f, 1), weight = c => Mathf.Max(c.autumn, c.mahirim * Mathf.Max(0.5f, MirrorWorldCells.ForestStep(c.forest))) * (1 - Mathf.Clamp01(Mathf.Max(snowA, c.cold))) }
                .Build(transform, MirrorFx.Mat(A, "dfm leaves", MirrorFxTextures.Leaf, 0.3f)));
            wLeaves.pr.maxParticleSize = 0.03f; Turb(wLeaves, 0.9f, 0.6f);
            var rot = wLeaves.ps.rotationOverLifetime; rot.enabled = true; rot.z = new ParticleSystem.MinMaxCurve(-3f, 3f);
        }
        if (MirrorVisualSettings.On("acid_vapour"))
        {
            wAcid = Add(new MirrorFxField { name = "acid vapour", nearR = 70, farR = 320, sizeGrowStart = 60, sizeGrowFar = 3f, density = 0.012f, h0 = 0.4f, h1 = 3f, rise0 = 0f, rise1 = 0.15f,
                life0 = 10, life1 = 18, size0 = 3, size1 = 7, maxParticles = 2500, maxEmitPerFrame = 200, weight = c => c.alfar,
                groundWeight = above => Mathf.Lerp(0.5f, 1f, Mathf.InverseLerp(60f, 5f, above)) }
                .Build(transform, acidMat = AcidMaterial(A)));
            wAcid.pr.maxParticleSize = 0.18f; Turb(wAcid, 0.25f, 0.35f);   // never fills the lens (owner: huge glowing blobs)
        }
        if (MirrorVisualSettings.On("alfar_spores"))
        {
            wSpores = Add(new MirrorFxField { name = "alfar spores", nearR = 40, farR = 70, density = 0.25f, h0 = 1, h1 = 12, life0 = 7, life1 = 13, size0 = 0.025f, size1 = 0.06f,
                maxParticles = 6000, maxEmitPerFrame = 500, weight = c => c.alfar }.Build(transform, MirrorFx.Mat(A, "dfm spores", MirrorFxTextures.Dot, 0.3f)));
            wSpores.pr.maxParticleSize = 0.012f; Turb(wSpores, 0.7f, 0.35f);
        }
        if (MirrorVisualSettings.On("valley_mist"))
        {
            wMist = Add(new MirrorFxField { name = "valley mist", nearR = 120, farR = 420, sizeGrowStart = 60, sizeGrowFar = 3f, density = 0.006f, h0 = 0.5f, h1 = 5f, life0 = 16, life1 = 28,
                size0 = 9, size1 = 20, maxParticles = 2200, maxEmitPerFrame = 150, weight = c => c.mist }.Build(transform, MirrorFx.Mat(A, "dfm valley mist", MirrorFxTextures.Puff, 4f)));
            wMist.pr.maxParticleSize = 0.6f; Turb(wMist, 0.15f, 0.35f);
        }
        if (MirrorVisualSettings.On("sea_spray"))
        {
            wSpray = Add(new MirrorFxField { name = "sea spray", height = MirrorFxField.HeightMode.Sea, nearR = 60, farR = 220, sizeGrowStart = 50, sizeGrowFar = 2f, density = 0.004f, h0 = 0.5f, h1 = 3f,
                life0 = 3.5f, life1 = 6.5f, size0 = 2.5f, size1 = 6f, rise0 = 0f, rise1 = 0.4f, maxParticles = 1500, maxEmitPerFrame = 150, weight = c => c.coast,
                groundWeight = above => Mathf.InverseLerp(4f, -1f, above) }.Build(transform, MirrorFx.Mat(A, "dfm sea spray", MirrorFxTextures.Puff, 1.2f)));
            wSpray.pr.maxParticleSize = 0.5f; Turb(wSpray, 0.5f, 0.35f);
        }
        if (MirrorVisualSettings.On("fireflies"))
        {
            wFireflies = Add(new MirrorFxField { name = "fireflies", nearR = 30, farR = 55, density = 0.02f, h0 = 0.3f, h1 = 3f, life0 = 5, life1 = 9, size0 = 0.05f, size1 = 0.09f,
                maxParticles = 600, maxEmitPerFrame = 60, weight = c => Mathf.Clamp01(c.fireflies) }.Build(transform, MirrorFx.Mat(Ad, "dfm fireflies", MirrorFxTextures.Dot, 0.3f), BlinkGradient()));
            wFireflies.pr.maxParticleSize = 0.012f; Turb(wFireflies, 0.6f, 0.35f);
        }
        MakeRaceFields(A, Ad);
        MakeRaceFields8(A, Ad);
        regionHaze = new MirrorRegionHaze(transform);
        if (MirrorVisualSettings.On("embers")) MakeFireEmbers(Ad);
        Debug.Log($"[DFMirror] atmosphere: {worldFx.Count} world-anchored effect fields{(fireEmbers ? " + fire embers at every fire within 90 m" : "")}");
    }

    // ------------------------------------------------------------------ HDRP pass 7: the race lands' own effects
    // Weighted by each 64 m cell's race-land share (MirrorWorldCells, bilinear: ~1 km blends at a border), born at world points
    // with the near / far level of detail of every field. Small motes stay < 1 % of the screen height; mists / plumes are faint
    // (alpha <= 0.2) so players stay readable. Switches (DFMirrorVisuals.ini, default on): ork_embers, ork_ash, mirdain_pollen,
    // mirdain_motes, mirdain_mist, dwarf_peak_snow, mahirim_ground_fog (+ dwarf_forge_smoke in MirrorPlacedEffects,
    // ork_smoke_haze / mirdain_canopy_air in MirrorRegionHaze, region_air for the fog tint).
    void MakeRaceFields(Material A, Material Ad)
    {
        if (MirrorFx.OnOr("ork_embers", true))
        {
            // drifting embers over the Ork lands (self-lit glints; far ones are a sparse sparkle in the smoke)
            // pass 8: ~5x denser (owner: clearly noticeable, never blocking sight - each ember stays < 1 % of the screen height)
            wOrkEmbers = Add(new MirrorFxField { name = "ork embers", nearR = 90, farR = 380, sizeGrowStart = 60, sizeGrowFar = 2.5f, density = 0.03f, h0 = 0.3f, h1 = 24f,
                rise0 = 0.1f, rise1 = 0.7f, spread = 0.35f, life0 = 6, life1 = 11, size0 = 0.03f, size1 = 0.07f, maxParticles = 9000, maxEmitPerFrame = 700, weight = c => c.ork }
                .Build(transform, MirrorFx.Mat(Ad, "dfm ork embers", MirrorFxTextures.Dot, 0.3f), EmberGradient()));
            wOrkEmbers.pr.maxParticleSize = 0.01f; Turb(wOrkEmbers, 0.8f, 0.25f);
        }
        if (MirrorFx.OnOr("ork_ash", true))
        {
            // black ash dust hanging in the air (slowly sinking flecks)
            wOrkAsh = Add(new MirrorFxField { name = "ork ash dust", nearR = 40, farR = 80, density = 0.12f, h0 = 0.5f, h1 = 18f, life0 = 8, life1 = 14, size0 = 0.02f, size1 = 0.05f,
                maxParticles = 5000, maxEmitPerFrame = 450, weight = c => c.ork }.Build(transform, MirrorFx.Mat(A, "dfm ork ash", MirrorFxTextures.Dot, 0.3f)));
            wOrkAsh.pr.maxParticleSize = 0.01f; Turb(wOrkAsh, 0.6f, 0.3f);
        }
        System.Func<FxCell, float> elf = c => c.mirdain * MirrorWorldCells.ForestStep(c.forest);
        if (MirrorFx.OnOr("mirdain_pollen", true))
        {
            // pollen catching the sun between the giant trees (additive, lit by the scene: glints by day, nothing at night)
            wPollen = Add(new MirrorFxField { name = "mirdain pollen", nearR = 40, farR = 80, density = 0.16f, h0 = 0.5f, h1 = 14f, life0 = 8, life1 = 14, size0 = 0.02f, size1 = 0.045f,
                maxParticles = 7000, maxEmitPerFrame = 500, weight = elf }.Build(transform, MirrorFx.Mat(Ad, "dfm mirdain pollen", MirrorFxTextures.Dot, 0.3f, 0f)));
            wPollen.pr.maxParticleSize = 0.008f; Turb(wPollen, 0.4f, 0.25f);
        }
        if (MirrorFx.OnOr("mirdain_motes", true))
        {
            // slow golden light motes (a faint glow of their own, strongest at dusk / night)
            wMotes = Add(new MirrorFxField { name = "mirdain light motes", nearR = 35, farR = 70, density = 0.035f, h0 = 0.5f, h1 = 10f, life0 = 6, life1 = 10, size0 = 0.04f, size1 = 0.07f,
                maxParticles = 2500, maxEmitPerFrame = 150, weight = elf }.Build(transform, MirrorFx.Mat(Ad, "dfm mirdain motes", MirrorFxTextures.Dot, 0.3f, 0.35f), BlinkGradient()));
            wMotes.pr.maxParticleSize = 0.01f; Turb(wMotes, 0.35f, 0.2f);
        }
        if (MirrorFx.OnOr("mirdain_mist", true))
        {
            // gentle low mist between the giant trees at morning and evening (the canopy air volume carries it beyond 380 m)
            wElfMist = Add(new MirrorFxField { name = "mirdain low mist", nearR = 100, farR = 380, sizeGrowStart = 60, sizeGrowFar = 3f, density = 0.009f, h0 = 0.2f, h1 = 2.2f, life0 = 18, life1 = 30,
                size0 = 6, size1 = 14, maxParticles = 3500, maxEmitPerFrame = 200, weight = elf }.Build(transform, MirrorFx.Mat(A, "dfm mirdain mist", MirrorFxTextures.Puff, 4f)));
            wElfMist.pr.maxParticleSize = 0.35f; Turb(wElfMist, 0.12f, 0.3f);
        }
        if (MirrorFx.OnOr("dwarf_peak_snow", true))
        {
            // snow blowing off the peaks and ridges of the dwarf mountains: only on crests (the spot higher than the ground
            // 22 m around it), streaming downwind and lifting off; to 1.6 km with growing sprites
            wPeakSnow = Add(new MirrorFxField { name = "dwarf peak snow", nearR = 200, farR = 1600, sizeGrowStart = 150, sizeGrowFar = 3f, density = 0.04f, h0 = 0.5f, h1 = 3f,
                rise0 = 0.3f, rise1 = 1.2f, life0 = 3.5f, life1 = 6.5f, size0 = 3f, size1 = 7f, randomRotation = false, alphaJitter = 0.4f, maxParticles = 3000, maxEmitPerFrame = 400,
                weight = c => c.dwarf * Mathf.Lerp(0.3f, 1f, Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.1f, 0.5f, c.snow))), pointWeight = Crest }
                .Build(transform, MirrorFx.Mat(A, "dfm dwarf peak snow", MirrorFxTextures.PuffStretched, 2f)));
            wPeakSnow.pr.maxParticleSize = 0.15f; Turb(wPeakSnow, 0.6f, 0.4f);
        }
        if (MirrorFx.OnOr("mahirim_ground_fog", true))
        {
            // ground fog among the trees of the wolf forests: low, grey-green, thicker at dusk / night / dawn
            wForestFog = Add(new MirrorFxField { name = "mahirim ground fog", nearR = 120, farR = 400, sizeGrowStart = 60, sizeGrowFar = 3f, density = 0.016f, h0 = 0.2f, h1 = 3f, life0 = 18, life1 = 30,
                size0 = 7, size1 = 16, maxParticles = 6000, maxEmitPerFrame = 400, weight = c => c.mahirim * Mathf.Max(0.35f, MirrorWorldCells.ForestStep(c.forest)) }
                .Build(transform, MirrorFx.Mat(A, "dfm mahirim ground fog", MirrorFxTextures.Puff, 4f)));
            wForestFog.pr.maxParticleSize = 0.35f; Turb(wForestFog, 0.12f, 0.3f);
        }
    }

    // ------------------------------------------------------------------ HDRP pass 8: more of each land (owner: as unique as Alfar)
    // Switches (default on): mahirim_fog_banks, mirdain_petals, mirdain_wisps, dwarf_summit_cloud_puffs, dwarf_snow_eddies
    // (+ mahirim_forest_fog / dwarf_summit_clouds volumes in MirrorRegionHaze, dwarf_snowfall in MirrorHdWeather).
    void MakeRaceFields8(Material A, Material Ad)
    {
        System.Func<FxCell, float> elf = c => c.mirdain * MirrorWorldCells.ForestStep(c.forest);
        if (MirrorFx.OnOr("mahirim_fog_banks", true))
        {
            // large, slow fog banks drifting between the trees (scene-lit grey-green), to the view distance
            wFogBanks = Add(new MirrorFxField { name = "mahirim fog banks", nearR = 120, farR = 400, sizeGrowStart = 80, sizeGrowFar = 2f, density = 0.0016f, h0 = 1.5f, h1 = 9f, life0 = 40, life1 = 65,
                size0 = 22, size1 = 42, maxParticles = 1200, maxEmitPerFrame = 60, weight = c => c.mahirim * Mathf.Max(0.35f, MirrorWorldCells.ForestStep(c.forest)) }
                .Build(transform, MirrorFx.Mat(A, "dfm mahirim fog banks", MirrorFxTextures.Puff, 6f)));
            wFogBanks.pr.maxParticleSize = 0.45f; Turb(wFogBanks, 0.08f, 0.15f);
        }
        if (MirrorFx.OnOr("mirdain_petals", true))
        {
            // slowly falling golden / white petals under the giant trees (scene-lit, tumbling)
            wPetals = Add(new MirrorFxField { name = "mirdain petals", nearR = 35, farR = 70, density = 0.05f, h0 = 3, h1 = 20, life0 = 10, life1 = 18, size0 = 0.05f, size1 = 0.09f,
                maxParticles = 2500, maxEmitPerFrame = 200, useAltColor = true, altColor = new Color(0.97f, 0.96f, 0.90f, 1), weight = elf }
                .Build(transform, MirrorFx.Mat(A, "dfm mirdain petals", MirrorFxTextures.Leaf, 0.3f)));
            wPetals.pr.maxParticleSize = 0.025f; Turb(wPetals, 0.7f, 0.4f);
            var rot = wPetals.ps.rotationOverLifetime; rot.enabled = true; rot.z = new ParticleSystem.MinMaxCurve(-1.5f, 1.5f);
        }
        if (MirrorFx.OnOr("mirdain_wisps", true))
        {
            // night: faint bioluminescent wisps drifting around the tree city (self-lit, soft, slow)
            wElfWisps = Add(new MirrorFxField { name = "mirdain wisps", nearR = 45, farR = 110, density = 0.01f, h0 = 0.6f, h1 = 7f, life0 = 9, life1 = 15, size0 = 0.14f, size1 = 0.26f,
                maxParticles = 1200, maxEmitPerFrame = 60, weight = c => c.mirdain * Mathf.Max(0.3f, c.mirdainCity) * Mathf.Max(0.4f, MirrorWorldCells.ForestStep(c.forest)) }
                .Build(transform, MirrorFx.Mat(Ad, "dfm mirdain wisps", MirrorFxTextures.Dot, 0.5f, 0.6f)));
            wElfWisps.pr.maxParticleSize = 0.015f; Turb(wElfWisps, 0.5f, 0.15f);
        }
        if (MirrorFx.OnOr("dwarf_summit_cloud_puffs", true))
        {
            // cloud puffs hugging the summits (only on spots that stand above the ground 90 m around them, on high ground);
            // the summit cloud volumes (MirrorRegionHaze) hold the dense core
            wSummitClouds = Add(new MirrorFxField { name = "dwarf summit clouds", nearR = 150, farR = 1200, sizeGrowStart = 150, sizeGrowFar = 2f, density = 0.012f, h0 = 3f, h1 = 26f,
                rise0 = 0f, rise1 = 0.3f, life0 = 40, life1 = 70, size0 = 18, size1 = 40, randomRotation = true, alphaJitter = 0.4f, maxParticles = 1600, maxEmitPerFrame = 120,
                weight = c => c.dwarf, pointWeight = Summit }.Build(transform, MirrorFx.Mat(A, "dfm dwarf summit clouds", MirrorFxTextures.Puff, 8f)));
            wSummitClouds.pr.maxParticleSize = 0.45f; Turb(wSummitClouds, 0.1f, 0.1f);
        }
        if (MirrorFx.OnOr("dwarf_snow_eddies", true))
        {
            // whirling snow: small gusts lift snow off the ground in swirls (strong turbulence, short life)
            wEddies = Add(new MirrorFxField { name = "dwarf snow eddies", nearR = 50, farR = 150, sizeGrowStart = 50, sizeGrowFar = 2f, density = 0.03f, h0 = 0f, h1 = 1.2f,
                rise0 = 0.3f, rise1 = 1.4f, life0 = 2.5f, life1 = 4.5f, size0 = 0.8f, size1 = 2.4f, maxParticles = 3000, maxEmitPerFrame = 300,
                weight = c => c.dwarf * Mathf.Lerp(0.35f, 1f, Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.1f, 0.5f, c.snow))) * (1 - c.blizzard) }
                .Build(transform, MirrorFx.Mat(A, "dfm dwarf snow eddies", MirrorFxTextures.PuffStretched, 1f)));
            wEddies.pr.maxParticleSize = 0.25f; Turb(wEddies, 2.6f, 0.7f);
        }
    }

    /// <summary>Summit weight of a spot: how much it stands above the ground 90 m around it (0 below 4 m, 1 at 20 m), x high ground.</summary>
    float Summit(float x, float z, float g)
    {
        const float d = 90f;
        float a = MirrorGround.Height(x + d, z, float.NaN), b = MirrorGround.Height(x - d, z, float.NaN), e = MirrorGround.Height(x, z + d, float.NaN), f = MirrorGround.Height(x, z - d, float.NaN);
        if (float.IsNaN(a) || float.IsNaN(b) || float.IsNaN(e) || float.IsNaN(f)) return 0;
        float top = g - 0.25f * (a + b + e + f);
        return Mathf.SmoothStep(0, 1, Mathf.InverseLerp(4f, 20f, top)) * Mathf.Lerp(0.2f, 1f, Mathf.InverseLerp(30f, 150f, g - peakSeaY));
    }

    /// <summary>Crest weight of a spot (Unity x, z, its ground y): how much higher it is than the ground 22 m around it
    /// (0 on slopes and flats, 1 on a ridge / peak 5 m proud), more on high ground. No neighbour terrain = 0.</summary>
    float Crest(float x, float z, float g)
    {
        const float d = 22f;
        float a = MirrorGround.Height(x + d, z, float.NaN), b = MirrorGround.Height(x - d, z, float.NaN), e = MirrorGround.Height(x, z + d, float.NaN), f = MirrorGround.Height(x, z - d, float.NaN);
        if (float.IsNaN(a) || float.IsNaN(b) || float.IsNaN(e) || float.IsNaN(f)) return 0;
        float crest = g - 0.25f * (a + b + e + f);
        return Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.6f, 5f, crest)) * Mathf.Lerp(0.3f, 1f, Mathf.InverseLerp(15f, 110f, g - peakSeaY));
    }

    /// <summary>Acid vapour material: DFMirror/HDRP/GlowVapour (scene-lit + a faint green night glow), kept in the build by
    /// Resources/DFMirrorGlowVapourHD.mat; the plain particle material if the shader is missing.</summary>
    static Material AcidMaterial(Material fallback)
    {
        var tmpl = Resources.Load<Material>("DFMirrorGlowVapourHD");
        var sh = tmpl ? tmpl.shader : Shader.Find("DFMirror/HDRP/GlowVapour");
        if (!sh || !sh.isSupported) { Debug.LogWarning("[DFMirror] atmosphere: DFMirror/HDRP/GlowVapour missing - acid vapour without its night glow"); return MirrorFx.Mat(fallback, "dfm acid vapour", MirrorFxTextures.Puff, 2f); }
        var m = new Material(sh) { name = "dfm acid vapour (glow)" };
        SetTex(m, MirrorFxTextures.Puff); m.SetFloat("_SoftFade", 2f); m.SetColor("_GlowColor", Color.black);
        return m;
    }

    static void Turb(MirrorFxField f, float strength, float freq)
    {
        var n = f.ps.noise; n.enabled = true; n.strength = strength; n.frequency = freq; n.scrollSpeed = 0.2f; n.quality = ParticleSystemNoiseQuality.Low;
    }
    static Gradient EmberGradient()
    {
        var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(new Color(1f, 0.85f, 0.55f), 0), new GradientColorKey(new Color(1f, 0.35f, 0.08f), 0.6f), new GradientColorKey(new Color(0.4f, 0.05f, 0f), 1) },
                  new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 0.08f), new GradientAlphaKey(0.9f, 0.5f), new GradientAlphaKey(0, 1) });
        return g;
    }
    static Gradient BlinkGradient()
    {
        var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) },
                  new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 0.15f), new GradientAlphaKey(0.1f, 0.35f), new GradientAlphaKey(1, 0.55f), new GradientAlphaKey(0.2f, 0.8f), new GradientAlphaKey(0, 1) });
        return g;
    }

    void MakeFireEmbers(Material additive)
    {
        var go = new GameObject("DFMirror world fx fire embers"); go.transform.SetParent(transform, false);
        fireEmbers = go.AddComponent<ParticleSystem>(); fireEmbers.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = fireEmbers.main; main.loop = true; main.playOnAwake = false; main.simulationSpace = ParticleSystemSimulationSpace.World; main.maxParticles = 1500; main.startSpeed = 0;
        var em = fireEmbers.emission; em.enabled = false; var sh = fireEmbers.shape; sh.enabled = false;
        var col = fireEmbers.colorOverLifetime; col.enabled = true; col.color = EmberGradient();
        var lim = fireEmbers.limitVelocityOverLifetime; lim.enabled = true; lim.limit = 2.2f; lim.dampen = 0.15f;
        var vel = fireEmbers.velocityOverLifetime; vel.enabled = true; vel.space = ParticleSystemSimulationSpace.World; vel.x = 0; vel.y = 0; vel.z = 0;
        var n = fireEmbers.noise; n.enabled = true; n.strength = 0.9f; n.frequency = 0.35f; n.scrollSpeed = 0.2f; n.quality = ParticleSystemNoiseQuality.Low;
        var r = go.GetComponent<ParticleSystemRenderer>(); r.sharedMaterial = MirrorFx.Mat(additive, "dfm fire embers", MirrorFxTextures.Dot, 0.3f);
        r.shadowCastingMode = ShadowCastingMode.Off; r.receiveShadows = false; r.maxParticleSize = 0.012f;
        r.lightProbeUsage = LightProbeUsage.Off; r.reflectionProbeUsage = ReflectionProbeUsage.Off;
        go.SetActive(false);
        MirrorAirGate.Register(r);   // 2026-11-01: fades out under water
    }

    float nextFireScanW; float emberAcc; Vector3 emberShift; bool emberShiftInit;
    void DriveFireEmbers(Vector3 cp, float k, Vector3 wind, in FxCtx c)
    {
        if (!fireEmbers) return;
        // origin shift: move the embers with the world
        var sh = new Vector3((float)c.ox, (float)c.oy, (float)c.oz);
        if (!emberShiftInit) { emberShift = sh; emberShiftInit = true; }
        if (sh != emberShift && fireEmbers.particleCount > 0)
        {
            var d = sh - emberShift; var b = new ParticleSystem.Particle[fireEmbers.particleCount]; int m = fireEmbers.GetParticles(b);
            for (int i = 0; i < m; i++) b[i].position -= d; fireEmbers.SetParticles(b, m);
        }
        emberShift = sh;
        if (Time.unscaledTime > nextFireScanW)
        {
            nextFireScanW = Time.unscaledTime + 0.5f;
            fireSpots.Clear();
            int nf = MirrorFlameLights.FlameCount;
            for (int i = 0; i < nf && fireSpots.Count < 48; i++)
            {
                if (!MirrorFlameLights.TryGetFlame(i, out var p, out var kind) || kind != MirrorFlameLights.Kind.Fire) continue;
                float dd = Vector3.Distance(p, cp); if (dd > 90f) continue;
                fireSpots.Add((p, 1f - Mathf.SmoothStep(0, 1, Mathf.InverseLerp(55f, 90f, dd))));   // fades out with distance, no edge
            }
        }
        bool on = k > 0.01f && fireSpots.Count > 0;
        if (!on && fireEmbers.particleCount == 0) { if (fireEmbers.gameObject.activeSelf) fireEmbers.gameObject.SetActive(false); return; }
        if (!fireEmbers.gameObject.activeSelf) { fireEmbers.gameObject.SetActive(true); fireEmbers.Play(); }
        var v = fireEmbers.velocityOverLifetime; v.x = wind.x; v.y = 0.6f; v.z = wind.z;
        if (!on) return;
        var ep = new ParticleSystem.EmitParams();
        foreach (var (p, w) in fireSpots)
        {
            emberAcc += 9f * k * w * c.dt;
            while (emberAcc >= 1f)
            {
                emberAcc -= 1f;
                var rnd = Random.insideUnitCircle * 0.3f;
                ep.position = p + new Vector3(rnd.x, 0.1f, rnd.y);
                ep.velocity = new Vector3(Random.Range(-0.25f, 0.25f), Random.Range(0.6f, 1.2f), Random.Range(-0.25f, 0.25f));
                ep.startLifetime = Random.Range(1.7f, 3.1f); ep.startSize = Random.Range(0.02f, 0.05f); ep.startColor = new Color(1f, 0.6f, 0.25f, 1f);
                fireEmbers.Emit(ep, 1);
            }
        }
    }

    void DriveWorldFields(Camera cam, float day, float rain, float snow, float storm, float blizzard, float wind, Vector3 wv, float notUnder, bool covered)
    {
        var c = MirrorFx.Context(cam, Vector3.zero);
        var cp = c.cam;
        float precip = Mathf.Clamp01(rain + storm + snow);
        gRainA = Mathf.Clamp01(rain + storm);
        void Run(MirrorFxField f, float k, Color col, Vector3 w, float rise = 0)
        {
            if (f == null) return;
            if (MirrorHd.DebugFlags != null && MirrorHd.DebugFlags.Contains("+no" + f.name.Replace(" ", ""))) k = 0;   // shot diagnostics: "+noacidvapour", ...
            c.wind = w; f.Tick(c, k, col, rise);
        }
        // ash: slow fall over volcanic land, the far ash haze above it
        Run(wAsh, regionK * notUnder * (1 - rain), new Color(0.35f, 0.33f, 0.32f, 0.8f), wv * (0.3f + wind * 2), -0.6f);
        Run(wAshHaze, regionK * notUnder * (1 - rain), new Color(0.42f, 0.40f, 0.39f, 0.07f), wv * (0.5f + wind * 3), -0.1f);
        // lava embers rising from the volcanic ground (self-lit glow)
        Run(wLava, regionK * notUnder * (1 - rain) * (covered ? 0.3f : 1), new Color(1f, 0.55f, 0.2f, 1f), wv * wind * 2f, 0.5f);
        // autumn leaves under the canopies (rust / copper / amber)
        snowA = snow;
        Run(wLeaves, regionK * notUnder * Mathf.Lerp(1f, 2f, wind), new Color(0.62f, 0.25f, 0.10f, 1), wv * Mathf.Lerp(0.4f, 4f, wind), -0.9f);
        // Alfar lands: sickly green-yellow acid vapour low over the ground, pale spores in the air
        float acidA = Mathf.Lerp(0.07f, 0.13f, Mathf.Clamp01((alfarK - 1) / 2f));
        // lamps pass (2026-11-01): underground (Shoal's halls) the vapour and its green glow washed over the lamp pools - thin
        // it there (DFMirrorVisuals.ini underground_haze = the share kept, default 0.3)
        float ugHaze = Mathf.Lerp(1f, Mathf.Clamp01(MirrorVisualSettings.Float("underground_haze", 0.3f)), MirrorHd.UndergroundT);
        Run(wAcid, alfarK * ugHaze * notUnder * (1 - blizzard) * (1 - wind * 0.6f), new Color(0.60f, 0.76f, 0.40f, acidA), wv * (0.2f + wind), 0.0f);
        // HDRP pass 7: at night the scene-lit vapour all but vanished; a faint sickly green self-glow shimmers in it (owner's
        // choice), x the controller's night share - the day look is unchanged. acid_vapour_night_glow scales it (0 = off).
        var Lc = MirrorLighting.Current;
        float night = Lc.clock != null ? Lc.night : 1 - day;
        AcidGlow = new Color(0.16f, 0.46f, 0.12f) * (Mathf.Clamp(MirrorVisualSettings.Float("acid_vapour_night_glow", 1f), 0f, 3f) * night * notUnder * (1 - blizzard) * (covered ? 0.5f : 1) * ugHaze);
        if (acidMat && acidMat.HasProperty("_GlowColor")) acidMat.SetColor("_GlowColor", AcidGlow);
        Run(wSpores, alfarK * 0.6f * notUnder * (1 - blizzard), new Color(0.80f, 0.92f, 0.62f, 0.55f), wv * (0.15f + wind * 0.8f), 0.05f);
        // valley mist: thicker at dawn / dusk / night, thinned by wind
        float twilight = 1 - Mathf.Abs(day * 2 - 1);
        Run(wMist, Mathf.Lerp(0.35f, 1f, Mathf.Max(twilight, 1 - day)) * (1 - wind * 0.6f) * ugHaze * notUnder * (1 - blizzard), new Color(0.86f, 0.89f, 0.93f, 0.13f), wv * (0.3f + wind));
        // sea spray along the shores (ground at / below the sea), more in storms; never over a frozen sea / in a blizzard
        Run(wSpray, (0.25f + 1.5f * storm + 0.5f * wind) * Mathf.Clamp01(1 - 2f * Mathf.Max(snow, blizzard)) * notUnder, new Color(0.92f, 0.95f, 1f, 0.22f), wv * Mathf.Lerp(1f, 9f, wind), 0.3f);
        // fireflies at night in calm, dry air
        Run(wFireflies, (1 - day) * (1 - precip) * (1 - wind * 0.7f) * notUnder * (snow > 0.2f ? 0 : 1), mood.temperature < -2 && mood.tint > 2 ? new Color(0.45f, 0.95f, 1f, 0.9f) : new Color(0.85f, 1f, 0.35f, 0.9f), wv * 0.2f);
        if (MirrorVisualSettings.On("embers")) DriveFireEmbers(cp, Mathf.Max(0.6f, mood.embers) * Mathf.Lerp(1f, 0.5f, rain) * regionK * notUnder, wv * wind * 1.5f, c);

        // ---- HDRP pass 7: race lands
        float me = MirrorRegionAir.MorningEvening(Lc.clock != null ? Lc.hour : Mathf.Lerp(22f, 12f, day));
        float dry = 1 - rain;
        // Ork: drifting embers (more readable at night: self-lit), black ash dust
        Run(wOrkEmbers, regionK * notUnder * Mathf.Lerp(1f, 0.4f, rain) * (covered ? 0.3f : 1) * Mathf.Lerp(0.8f, 1.2f, night), new Color(1f, 0.55f, 0.2f, 1f), wv * (0.4f + wind * 2.5f), 0.15f);
        Run(wOrkAsh, regionK * notUnder * dry, new Color(0.07f, 0.065f, 0.06f, 0.85f), wv * (0.3f + wind * 2f), -0.35f);
        // Mirdain: pollen in the sun by day, golden light motes (dusk / night), low mist at morning and evening
        Run(wPollen, regionK * day * (1 - precip) * notUnder * (covered ? 0.4f : 1), new Color(1f, 0.92f, 0.68f, 0.55f), wv * (0.15f + wind), 0.03f);
        Run(wMotes, regionK * Mathf.Lerp(0.5f, 1f, 1 - day) * (1 - precip) * (1 - wind * 0.6f) * notUnder, new Color(1f, 0.85f, 0.45f, 0.7f), wv * 0.15f, 0.02f);
        // pass 8: gentle mist at the roots of the great trees all day, fuller at morning / evening
        Run(wElfMist, Mathf.Lerp(0.45f, 1f, me) * (1 - wind * 0.6f) * notUnder * (1 - precip * 0.5f) * (1 - blizzard), new Color(0.95f, 0.92f, 0.84f, 0.13f), wv * (0.2f + wind * 0.8f));
        // pass 8: slowly falling golden / white petals; at night faint bioluminescent wisps around the tree city
        Run(wPetals, regionK * notUnder * (1 - precip) * (covered ? 0 : 1), new Color(0.98f, 0.84f, 0.42f, 1f), wv * Mathf.Lerp(0.3f, 2.5f, wind), -0.45f);
        Run(wElfWisps, regionK * night * (1 - precip) * (1 - wind * 0.5f) * notUnder, new Color(0.70f, 1f, 0.82f, 0.6f), wv * 0.25f, 0.03f);
        // Dwarf: snow streaming off the crests with the wind (more with more wind; never in rain)
        peakSeaY = c.seaLevelY;
        Run(wPeakSnow, regionK * notUnder * (1 - rain) * Mathf.Lerp(0.5f, 1f, wind), new Color(0.95f, 0.97f, 1f, 0.2f), wv * Mathf.Lerp(6f, 15f, wind), 0.2f);
        // Mahirim: ground fog among the trees, thicker at dusk / night / dawn
        Run(wForestFog, Mathf.Lerp(0.7f, 1f, Mathf.Max(me, night)) * (1 - wind * 0.5f) * notUnder * (1 - blizzard), new Color(0.56f, 0.58f, 0.55f, 0.17f), wv * (0.25f + wind * 0.8f));
        // pass 8: drifting fog banks through the wolf forests
        Run(wFogBanks, Mathf.Lerp(0.6f, 1f, Mathf.Max(me, night)) * (1 - wind * 0.4f) * notUnder * (1 - blizzard), new Color(0.55f, 0.57f, 0.55f, 0.13f), wv * (0.6f + wind * 1.5f));
        // pass 8 dwarf: low clouds hugging the summits (slow), whirling snow eddies lifted by the gusts
        float gustD = Mathf.Clamp01(0.35f + 0.65f * Mathf.PerlinNoise(Time.time * 0.25f, 5.3f) + 0.3f * (Mathf.PerlinNoise(Time.time * 1.3f, 1.7f) - 0.5f));
        Run(wSummitClouds, notUnder * (1 - 0.5f * rain), new Color(0.92f, 0.93f, 0.96f, 0.18f), wv * (0.4f + wind * 2f), 0.05f);
        Run(wEddies, regionK * notUnder * (1 - rain) * (covered ? 0 : 1) * Mathf.Lerp(0.25f, 1f, gustD) * Mathf.Lerp(0.6f, 1f, wind), new Color(0.96f, 0.97f, 1f, 0.2f), wv * Mathf.Lerp(2f, 7f, wind) * Mathf.Lerp(0.7f, 1.3f, gustD), 0.4f);
        // world-cell haze volumes (Ork smoke, Mirdain canopy air)
        MirrorRegionHaze.SeaY = c.seaLevelY;
        regionHaze?.Update(c, notUnder * (covered ? 0 : 1) * (1 - 0.6f * Mathf.Max(storm, blizzard)) * (1 - 0.3f * rain), day, me, night);
    }

    // ------------------------------------------------------------------ HDRP pass 6: Alfar hollow haze as world-cell local fog
    // 512 m Darkfall cells within ~1.4 km (and the view distance): each cell's volume sits on the LOWEST ground of its cell (9
    // samples), 36 m deep with a soft top, so the violet haze pools in the hollows and stays put while the player moves; its
    // density comes from that cell's own Alfar share. Volumes enter at the range edge fully faded (HDRP distance fade).
    const float HazeCell = 512f;
    readonly Dictionary<long, UnityEngine.Rendering.HighDefinition.LocalVolumetricFog> hazeVols = new Dictionary<long, UnityEngine.Rendering.HighDefinition.LocalVolumetricFog>();
    readonly Stack<UnityEngine.Rendering.HighDefinition.LocalVolumetricFog> hazePool = new Stack<UnityEngine.Rendering.HighDefinition.LocalVolumetricFog>();
    readonly HashSet<long> hazeWant = new HashSet<long>(); readonly List<long> hazeDrop = new List<long>();
    public int HazeVolumes => hazeVols.Count;
    float nextHazeScan;
    void AlfarHazeCells(Camera cam, float kGlobal, float day)
    {
        bool on = MirrorVisualSettings.On("alfar_haze");
        float camK = on ? Mathf.Clamp01(Mathf.Max(Region.alfar * 1.5f, (Region.race != null && Region.race.Length > 2 ? Region.race[2] : 0) * 0.8f)) * kGlobal : 0;
        MirrorHd.RegionFogTint = Color.Lerp(Color.white, new Color(0.80f, 0.70f, 1.0f), Mathf.Clamp01(camK * Mathf.Min(alfarK, 2f) * 0.6f));
        if (alfarFog && alfarFog.gameObject.activeSelf) alfarFog.gameObject.SetActive(false);   // the old camera-following box
        if (Time.unscaledTime < nextHazeScan && !MirrorAirGate.Changing) return;   // the surface crossing rescans every frame (fade, no 0.5 s lag)
        nextHazeScan = Time.unscaledTime + 0.5f;
        var c = MirrorFx.Context(cam, Vector3.zero);
        float range = Mathf.Min(1400f, c.viewDistance);
        hazeWant.Clear();
        if (on && kGlobal > 0.02f)
        {
            double dx = c.cam.x + c.ox, dz = c.cam.z + c.oz;
            int r = Mathf.CeilToInt(range / HazeCell), gx = (int)System.Math.Floor(dx / HazeCell), gz = (int)System.Math.Floor(dz / HazeCell);
            for (int ix = gx - r; ix <= gx + r; ix++)
                for (int iz = gz - r; iz <= gz + r; iz++)
                {
                    double cx = (ix + 0.5) * HazeCell, cz = (iz + 0.5) * HazeCell;
                    float d = (float)System.Math.Sqrt((cx - dx) * (cx - dx) + (cz - dz) * (cz - dz));
                    if (d > range + HazeCell * 0.7f) continue;
                    float a = MirrorWorldCells.At(cx, cz).alfar;
                    if (a < 0.05f) continue;
                    // lowest loaded ground of the cell (9 samples); no terrain yet = not placed yet
                    float lo = float.MaxValue;
                    for (int sx = -1; sx <= 1; sx++) for (int sz = -1; sz <= 1; sz++)
                        {
                            float h = MirrorGround.Height((float)(cx - c.ox) + sx * HazeCell * 0.4f, (float)(cz - c.oz) + sz * HazeCell * 0.4f, float.NaN);
                            if (!float.IsNaN(h)) lo = Mathf.Min(lo, h);
                        }
                    if (lo == float.MaxValue) continue;
                    long key = ((long)ix << 32) ^ (uint)iz; hazeWant.Add(key);
                    if (!hazeVols.TryGetValue(key, out var v))
                    {
                        v = hazePool.Count > 0 ? hazePool.Pop() : null;
                        if (!v) { var go = new GameObject("Mirror Alfar hollow haze cell"); go.transform.SetParent(transform, false); v = go.AddComponent<UnityEngine.Rendering.HighDefinition.LocalVolumetricFog>(); }
                        v.gameObject.SetActive(true); hazeVols[key] = v;
                    }
                    var p = v.parameters;
                    p.size = new Vector3(HazeCell * 1.25f, 36f, HazeCell * 1.25f);
                    p.positiveFade = new Vector3(0.2f, 0.75f, 0.2f); p.negativeFade = new Vector3(0.2f, 0.05f, 0.2f);
                    p.meanFreePath = Mathf.Max(150f, Mathf.Lerp(900f, 150f, Mathf.Clamp01(a * kGlobal * alfarK / 2f)));
                    p.albedo = Color.Lerp(new Color(0.30f, 0.24f, 0.46f), new Color(0.40f, 0.33f, 0.55f), day);   // dark violet, never a white wash
                    p.distanceFadeStart = range * 0.6f; p.distanceFadeEnd = range;
                    v.parameters = p;
                    v.transform.position = new Vector3((float)(cx - c.ox), lo + 14f, (float)(cz - c.oz));
                }
        }
        hazeDrop.Clear();
        foreach (var kv in hazeVols) if (!hazeWant.Contains(kv.Key)) hazeDrop.Add(kv.Key);
        foreach (var key in hazeDrop) { var v = hazeVols[key]; hazeVols.Remove(key); if (v) { v.gameObject.SetActive(false); hazePool.Push(v); } }
    }

    // Alfar aura wisps: slow, faintly glowing ribbons of energy / vapour gliding low over the ground with the wind (particle
    // trails, additive glow that stays visible at night, low and thin so players stay readable)
    ParticleSystem wisps; bool wispsTried;
    MirrorHdAurora aurora; public int AuroraActive { get; private set; }
    void DriveWisps(Vector3 cp, float gy, float k, Vector3 wv, float wind)
    {
        if (!wispsTried)
        {
            wispsTried = true;
            var refs = MirrorVisualAssets.Get();
            if (refs && refs.particleAdditive && MirrorVisualSettings.On("alfar_wisps"))
            {
                var m = new Material(refs.particleAdditive) { name = "dfm alfar wisps" }; SetTex(m, texDot ? texDot : MakeDot(64, 1.6f)); m.SetFloat("_GlowFloor", 0.12f); m.SetFloat("_SoftFade", 0.5f);
                wisps = MirrorHdWeather.MakeSystem(transform, "Mirror Alfar wisps", m, 7f, new Vector2(0.35f, 0.9f), 260, new Vector3(80, 0.8f, 80), 0.6f, 0.15f, false);
                var tr = wisps.trails; tr.enabled = true; tr.mode = ParticleSystemTrailMode.PerParticle; tr.ratio = 1f; tr.lifetime = new ParticleSystem.MinMaxCurve(0.9f, 1.6f);
                tr.minVertexDistance = 0.25f; tr.worldSpace = true; tr.dieWithParticles = true; tr.inheritParticleColor = true; tr.sizeAffectsWidth = true;
                tr.widthOverTrail = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.EaseInOut(0, 1, 1, 0));
                var r = wisps.GetComponent<ParticleSystemRenderer>(); r.trailMaterial = m; r.maxParticleSize = 0.0005f;   // ribbons only: the heads shrink to nothing on screen (they read as lens-flare blobs)
                var n = wisps.noise; n.scrollSpeed = 0.35f;
            }
        }
        if (!wisps) return;
        bool on = k > 0.02f;
        if (wisps.gameObject.activeSelf != on) { wisps.gameObject.SetActive(on); if (on) wisps.Play(); }
        if (!on) return;
        wisps.transform.position = new Vector3(cp.x, gy + 0.6f, cp.z);
        var em = wisps.emission; em.rateOverTime = 40f * Mathf.Min(k * alfarK, 6f);
        var v = wisps.velocityOverLifetime; var d = wv * Mathf.Lerp(2.5f, 6f, wind); v.x = d.x; v.z = d.z; v.y = 0.02f;
        var main = wisps.main; main.startColor = new ParticleSystem.MinMaxGradient(new Color(0.55f, 1f, 0.55f, 0.55f), new Color(0.75f, 0.55f, 1f, 0.55f));
    }
#endif

#if DF_HDRP
    UnityEngine.Rendering.HighDefinition.LocalVolumetricFog alfarFog;
    /// <summary>HDRP: a low violet haze lying in the Alfar hollows (a 16 m deep box of local volumetric fog around the camera, near
    /// the ground only, so the air at head height stays readable: mean free path >= 110 m) and a violet tint on the air.</summary>
    void AlfarHaze(Vector3 cp, float gy, float k, float day)
    {
        bool on = MirrorVisualSettings.On("alfar_haze") && k > 0.02f;
        MirrorHd.RegionFogTint = Color.Lerp(Color.white, new Color(0.80f, 0.70f, 1.0f), on ? Mathf.Clamp01(k * Mathf.Min(alfarK, 2f) * 0.6f) : 0);
        if (!on) { if (alfarFog && alfarFog.gameObject.activeSelf) alfarFog.gameObject.SetActive(false); return; }
        if (!alfarFog)
        {
            var go = new GameObject("Mirror Alfar hollow haze"); go.transform.SetParent(transform, false);
            alfarFog = go.AddComponent<UnityEngine.Rendering.HighDefinition.LocalVolumetricFog>();
        }
        if (!alfarFog.gameObject.activeSelf) alfarFog.gameObject.SetActive(true);
        var p = alfarFog.parameters;
        p.size = new Vector3(260, 16, 260); p.positiveFade = new Vector3(0.3f, 0.7f, 0.3f); p.negativeFade = new Vector3(0.3f, 0.05f, 0.3f);
        p.meanFreePath = Mathf.Max(150f, Mathf.Lerp(900f, 150f, Mathf.Clamp01(k * alfarK / 2f)));
        p.albedo = Color.Lerp(new Color(0.30f, 0.24f, 0.46f), new Color(0.40f, 0.33f, 0.55f), day);   // dark violet, never a white wash
        p.distanceFadeStart = 2000; p.distanceFadeEnd = 2500;
        alfarFog.parameters = p;
        alfarFog.transform.position = new Vector3(cp.x, gy + 5f, cp.z);
    }
#endif

    void ScanFires(Vector3 cp)
    {
        fires.Clear();
        int n = MirrorFlameLights.FlameCount;
        // the 6 nearest "fire" flames within 35 m (torches give no embers: lanterns / candles are skipped too)
        var best = new List<(float d, Vector3 p)>();
        for (int i = 0; i < n; i++)
        {
            if (!MirrorFlameLights.TryGetFlame(i, out var p, out var kind) || kind != MirrorFlameLights.Kind.Fire) continue;
            float d = (p - cp).sqrMagnitude; if (d > 35 * 35) continue;
            best.Add((d, p));
        }
        best.Sort((a, b) => a.d.CompareTo(b.d));
        for (int i = 0; i < best.Count && fires.Count < embers.Count; i++) fires.Add(best[i].p);
    }

    static float GroundUnder(Vector3 p)
    {
        foreach (var t in Terrain.activeTerrains)
        {
            if (!t || !t.terrainData) continue;
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x < tp.x || p.x > tp.x + size.x || p.z < tp.z || p.z > tp.z + size.z) continue;
            return t.SampleHeight(p) + tp.y;
        }
        return float.NaN;
    }
}
