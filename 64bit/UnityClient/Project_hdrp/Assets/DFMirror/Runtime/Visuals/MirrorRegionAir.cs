// HDRP pass 7 (2026-10-30): each race's land has its own air. Owner: "prominent but never dominant", readable in PvP, part of the
// world (never spawned around the character), visible to the view distance, switchable in DFMirrorVisuals.ini.
//
// Two parts live here:
//  1. MirrorRegionAir.Current - the AIR of the land the camera is in, from MirrorRegions' race masks (the "<Race> Land" music
//     areas, bilinear between 1024 m tile centres: every value blends over ~1 km at a border, then eased over ~3 s):
//       fogTint     multiplier on the HDRP fog's scatter colour (MirrorHd.RegionFogTint, already read by the lighting
//                   controller's fog; the Alfar violet is multiplied in by MirrorAtmosphere);
//       fogDensity  multiplier on the fog density (1 = as the weather says, 1.3 = mean free path / 1.3). NOT applied yet: the
//                   lighting agent owns the fog (MirrorHd) - see the interface request in the pass 7 notes;
//       lampFilter  suggested colour filter on the one lamp (sun / moon) for the land (white = none). NOT applied by this file:
//                   global lighting stays the controller's; it may read it.
//       emberGlow   0..1 Ork night ember glow share (already inside fogTint).
//     Per land: Ork (Flaming Skull) smoke-filtered warm air - orange-grey by day, ember-red haze at night, denser; Human
//     (Sanguine) clean natural air, a touch clearer; Mirdain slightly golden; Dwarf crisp cold clear (thinner, cool); Mahirim
//     dark primal forest air with a deeper red / amber cast at dusk and on moonlit nights; Alfar unchanged here.
//  2. MirrorRegionHaze - world-cell local volumetric fog (as the pass 6 Alfar hollow haze): 512 m Darkfall cells within the range,
//     each volume on its own cell's ground, density from that cell's own race share, faded out at the range edge by HDRP:
//       ork smoke    a smoky layer ~150 m deep over the Ork lands, orange-grey albedo: the sun scatters warm and dim through
//                    it, sight is cut a little (mean free path >= 520 m: never blinding);
//       mirdain air  thin golden canopy air between the giant trees (~70 m): HDRP's volumetric shadows draw the sun shafts
//                    through the canopies; denser low down at morning and evening (the gentle mist between the trees).
// HDRP pass 8 (owner after hdrp7: "far too weak - each land as unique as Alfar"): every value below is stronger; the haze
// volumes got two more kinds (Mahirim forest fog, dwarf summit clouds), Ork smoke is dark grey / near-black, and the haze no
// longer fades out inside the game's view distance (live far plane 380 m: pass 7 faded it from 228 m).
using System.Collections.Generic;
using UnityEngine;

public static class MirrorRegionAir
{
    public struct State
    {
        public Color fogTint;       // linear multiplier on the fog scatter colour (1 = neutral)
        public float fogDensity;    // multiplier on the global fog density (1 = neutral; mean free path / this)
        public Color lampFilter;    // suggested multiplier on the sun / moon colour (1 = neutral) - for the lighting controller
        public float emberGlow;     // 0..1 Ork night ember glow share
        public float human, dwarf, alfar, mahirim, mirdain, ork;   // eased race shares at the camera
        public float morningEvening, dusk, moonlit;               // time weights the regions use (from the controller's clock)
        public string Describe() => $"air: fog tint ({fogTint.r:F2},{fogTint.g:F2},{fogTint.b:F2}) density x{fogDensity:F2} lamp filter ({lampFilter.r:F2},{lampFilter.g:F2},{lampFilter.b:F2}) ember {emberGlow:F2} | human {human:F2} dwarf {dwarf:F2} alfar {alfar:F2} mahirim {mahirim:F2} mirdain {mirdain:F2} ork {ork:F2} | morning/evening {morningEvening:F2} dusk {dusk:F2} moonlit {moonlit:F2}";
    }
    public static State Current = Neutral;
    public static State Neutral => new State { fogTint = Color.white, fogDensity = 1, lampFilter = Color.white };
    static float[] eased; static bool init;

    /// <summary>Morning (around 06:00) and evening (around 18:20) weights from Darkfall's clock (MirrorLighting's hour).</summary>
    public static float MorningEvening(float hour)
    {
        hour = Mathf.Repeat(hour, 24f);
        float m = 1 - Mathf.SmoothStep(0, 1, Mathf.Abs(hour - 6.3f) / 2.2f);
        float e = 1 - Mathf.SmoothStep(0, 1, Mathf.Abs(hour - 18.2f) / 1.8f);
        return Mathf.Max(m, e);
    }
    /// <summary>Dusk weight: the lighting timeline's evening (17:00 .. 19:15, peak at the 18:20 night fade).</summary>
    public static float Dusk(float hour)
    {
        hour = Mathf.Repeat(hour, 24f);
        return 1 - Mathf.SmoothStep(0, 1, Mathf.Abs(hour - 18.3f) / 1.1f);
    }

    static Color Mix(Color a, Color b, float t) => new Color(Mathf.Lerp(a.r, b.r, t), Mathf.Lerp(a.g, b.g, t), Mathf.Lerp(a.b, b.b, t), 1);
    static Color Mul(Color a, Color b) => new Color(a.r * b.r, a.g * b.g, a.b * b.b, 1);

    /// <summary>Per frame (MirrorAtmosphere). race = the camera's region race masks (human, dwarf, alfar, mahirim, mirdain, ork);
    /// weatherK = how much of the regional air survives the weather (storms / blizzard / caves wash it out).</summary>
    public static void Update(float[] race, float weatherK, float dt)
    {
        if (!MirrorFx.OnOr("region_air", true) || race == null || race.Length < 6) { Current = Neutral; init = false; return; }
        if (eased == null) eased = new float[6];
        float a = init ? 1 - Mathf.Exp(-dt / 3f) : 1; init = true;
        for (int i = 0; i < 6; i++) eased[i] = Mathf.Lerp(eased[i], Mathf.Clamp01(race[i]), a);
        var L = MirrorLighting.Current;
        float night = L.clock != null ? L.night : 0;
        float hour = L.clock != null ? L.hour : 12f;
        float me = MorningEvening(hour), dusk = Dusk(hour);
        float moonlit = night * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.03f, 0.22f, L.moonLux));
        float s = Mathf.Clamp(MirrorVisualSettings.Float("region_air_strength", 1f), 0f, 2f) * Mathf.Clamp01(weatherK);
        float wh = eased[0] * s, wd = eased[1] * s, wm = eased[3] * s, wi = eased[4] * s, wo = eased[5] * s;

        var st = new State { human = eased[0], dwarf = eased[1], alfar = eased[2], mahirim = eased[3], mirdain = eased[4], ork = eased[5], morningEvening = me, dusk = dusk, moonlit = moonlit };
        // ---- Ork (Flaming Skull): dark grey smoky air, a warm smoke-filtered sun; at night a dim ember glow in the haze
        Color orkTint = Mix(new Color(0.55f, 0.50f, 0.46f), new Color(1.05f, 0.62f, 0.42f), night);
        Color orkLamp = Mix(new Color(0.96f, 0.80f, 0.62f), new Color(1.00f, 0.78f, 0.62f), night);
        // ---- Human (Sanguine): the real-world baseline - neutral colour, a little clearer than average
        Color humanTint = Color.white;
        // ---- Mirdain (proposal): a slightly warm, golden enchanted-forest light
        Color elfTint = new Color(1.08f, 1.00f, 0.82f), elfLamp = Mix(new Color(1.00f, 0.93f, 0.76f), new Color(0.96f, 0.98f, 0.92f), night);
        // ---- Dwarf (Ymir's Tear): it must FEEL cold - a cooler, bluer sun, cold moonlight, cold blue-white air
        Color dwarfTint = Mix(new Color(0.84f, 0.94f, 1.14f), new Color(0.80f, 0.92f, 1.18f), night);
        Color dwarfLamp = Mix(new Color(0.86f, 0.94f, 1.10f), new Color(0.76f, 0.90f, 1.20f), night);
        // ---- Mahirim (Red Moon): dark primal forest air by day; a deep red / amber cast at dusk and all night (the red moon)
        float red = Mathf.Max(dusk, night * Mathf.Lerp(0.75f, 1f, moonlit));
        Color mahTint = Mix(new Color(0.74f, 0.72f, 0.66f), new Color(1.60f, 0.74f, 0.52f), red);
        Color mahLamp = Mix(new Color(0.88f, 0.85f, 0.78f), Mix(new Color(1.00f, 0.66f, 0.48f), new Color(1.00f, 0.62f, 0.52f), night), red);

        Color tint = Color.white, lamp = Color.white;
        tint = Mul(tint, Mix(Color.white, orkTint, wo)); lamp = Mul(lamp, Mix(Color.white, orkLamp, wo));
        tint = Mul(tint, Mix(Color.white, humanTint, wh));
        tint = Mul(tint, Mix(Color.white, elfTint, wi)); lamp = Mul(lamp, Mix(Color.white, elfLamp, wi));
        tint = Mul(tint, Mix(Color.white, dwarfTint, wd)); lamp = Mul(lamp, Mix(Color.white, dwarfLamp, wd));
        tint = Mul(tint, Mix(Color.white, mahTint, wm)); lamp = Mul(lamp, Mix(Color.white, mahLamp, wm));
        st.fogTint = tint; st.lampFilter = lamp;
        st.fogDensity = Mathf.Lerp(1, 1.60f, wo) * Mathf.Lerp(1, 0.90f, wh) * Mathf.Lerp(1, 1.10f, wi) * Mathf.Lerp(1, 0.85f, wd) * Mathf.Lerp(1, 1.45f, wm);
        st.emberGlow = wo * night;
        Current = st;
    }
}

#if DF_HDRP
/// <summary>World-cell local volumetric fog per race land (see the file header). One volume per 512 m Darkfall cell and kind.</summary>
public sealed class MirrorRegionHaze
{
    public const float Cell = 512f;
    sealed class Kind
    {
        public string name, key; public float range, sizeY, centreAbove; public bool lowest, summit;
        public Vector3 posFade, negFade; public System.Func<FxCell, float> weight;
        public readonly Dictionary<long, UnityEngine.Rendering.HighDefinition.LocalVolumetricFog> vols = new Dictionary<long, UnityEngine.Rendering.HighDefinition.LocalVolumetricFog>();
    }
    readonly List<Kind> kinds = new List<Kind>();
    readonly Stack<UnityEngine.Rendering.HighDefinition.LocalVolumetricFog> pool = new Stack<UnityEngine.Rendering.HighDefinition.LocalVolumetricFog>();
    readonly HashSet<long> want = new HashSet<long>(); readonly List<long> drop = new List<long>();
    readonly Transform parent; float nextScan;
    public int Volumes { get { int n = 0; foreach (var k in kinds) n += k.vols.Count; return n; } }
    public string Stat() { var sb = new System.Text.StringBuilder(); foreach (var k in kinds) sb.Append(k.name).Append(' ').Append(k.vols.Count).Append("  "); return sb.ToString(); }

    public MirrorRegionHaze(Transform parent)
    {
        this.parent = parent;
        kinds.Add(new Kind { name = "ork smoke", key = "ork_smoke_haze", range = 1400f, sizeY = 120f, centreAbove = 45f, lowest = true,
            posFade = new Vector3(0.2f, 0.8f, 0.2f), negFade = new Vector3(0.2f, 0.04f, 0.2f), weight = c => c.ork });
        kinds.Add(new Kind { name = "mirdain air", key = "mirdain_canopy_air", range = 1000f, sizeY = 72f, centreAbove = 24f, lowest = false,
            posFade = new Vector3(0.2f, 0.9f, 0.2f), negFade = new Vector3(0.2f, 0.06f, 0.2f), weight = c => c.mirdain * MirrorWorldCells.ForestStep(c.forest) });
        // pass 8: thick ground fog among the wolf-forest trees (26 m deep over the cell's mean ground, densest at the bottom)
        kinds.Add(new Kind { name = "mahirim forest fog", key = "mahirim_forest_fog", range = 1000f, sizeY = 26f, centreAbove = 9f, lowest = false,
            posFade = new Vector3(0.2f, 0.75f, 0.2f), negFade = new Vector3(0.2f, 0.05f, 0.2f), weight = c => c.mahirim * Mathf.Max(0.35f, MirrorWorldCells.ForestStep(c.forest)) });
        // pass 8: low clouds hugging the dwarf summits - one rounded cloud volume on each cell's highest point that stands
        // clearly above the rest of the cell (25 samples)
        kinds.Add(new Kind { name = "dwarf summit cloud", key = "dwarf_summit_clouds", range = 1600f, sizeY = 70f, centreAbove = 4f, summit = true,
            posFade = new Vector3(0.45f, 0.6f, 0.45f), negFade = new Vector3(0.45f, 0.35f, 0.45f), weight = c => c.dwarf });
    }
    public static float SeaY;   // sea level in Unity space (set by the owner every update)

    /// <summary>Twice a second. k = global strength (weather / caves), day 0..1, me = morning / evening weight.</summary>
    public void Update(in FxCtx c, float k, float day, float me, float night)
    {
        if (Time.unscaledTime < nextScan && Application.isPlaying && !MirrorAirGate.Changing) return;   // 2026-11-01: the surface crossing rescans every frame
        nextScan = Time.unscaledTime + 0.5f;
        float strength = Mathf.Clamp(MirrorVisualSettings.Float("region_haze_strength", 1f), 0f, 3f);
        foreach (var kd in kinds)
        {
            want.Clear();
            bool on = MirrorFx.OnOr(kd.key, true) && k * strength > 0.02f;
            float range = Mathf.Min(kd.range, c.viewDistance);
            if (on)
            {
                double dx = c.cam.x + c.ox, dz = c.cam.z + c.oz;
                int r = Mathf.CeilToInt(range / Cell), gx = (int)System.Math.Floor(dx / Cell), gz = (int)System.Math.Floor(dz / Cell);
                for (int ix = gx - r; ix <= gx + r; ix++)
                    for (int iz = gz - r; iz <= gz + r; iz++)
                    {
                        double cx = (ix + 0.5) * Cell, cz = (iz + 0.5) * Cell;
                        float d = (float)System.Math.Sqrt((cx - dx) * (cx - dx) + (cz - dz) * (cz - dz));
                        if (d > range + Cell * 0.7f) continue;
                        float w = kd.weight(MirrorWorldCells.At(cx, cz)) * k * strength;
                        if (w < 0.05f) continue;
                        float lo = float.MaxValue, hi = float.MinValue, sum = 0; int n = 0; float hx = 0, hz = 0;
                        int sr = kd.summit ? 2 : 1; float step = kd.summit ? Cell * 0.2f : Cell * 0.4f;
                        for (int sx = -sr; sx <= sr; sx++) for (int sz = -sr; sz <= sr; sz++)
                            {
                                float px = (float)(cx - c.ox) + sx * step, pz = (float)(cz - c.oz) + sz * step;
                                float h = MirrorGround.Height(px, pz, float.NaN);
                                if (float.IsNaN(h)) continue;
                                lo = Mathf.Min(lo, h); sum += h; n++;
                                if (h > hi) { hi = h; hx = px; hz = pz; }
                            }
                        if (n == 0) continue;   // terrain not loaded yet
                        float g = kd.lowest ? lo : Mathf.Max(lo, sum / n - 8f);
                        float prominence = 0;
                        if (kd.summit)
                        {
                            // a summit: the highest point stands >= 25 m above the cell's mean and is high ground
                            prominence = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(25f, 90f, hi - sum / n)) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(40f, 160f, hi - SeaY));
                            if (prominence * w < 0.05f) continue;
                            g = hi;
                        }
                        long key = ((long)ix << 32) ^ (uint)iz; want.Add(key);
                        if (!kd.vols.TryGetValue(key, out var v))
                        {
                            v = pool.Count > 0 ? pool.Pop() : null;
                            if (!v) { var go = new GameObject("Mirror region haze cell"); go.transform.SetParent(parent, false); v = go.AddComponent<UnityEngine.Rendering.HighDefinition.LocalVolumetricFog>(); }
                            v.gameObject.name = "Mirror region haze " + kd.name;
                            v.gameObject.SetActive(true); kd.vols[key] = v;
                        }
                        var p = v.parameters;
                        p.size = kd.summit ? new Vector3(Cell * 0.55f, kd.sizeY, Cell * 0.55f) : new Vector3(Cell * 1.25f, kd.sizeY, Cell * 1.25f);
                        p.positiveFade = kd.posFade; p.negativeFade = kd.negFade;
                        float wc = Mathf.Clamp01(w);
                        switch (kd.name)
                        {
                            case "ork smoke":
                                // clearly hazy, dark grey / near-black smoke; at the full share 260 m mean free path (a player at
                                // 80 m keeps ~74 % of his contrast from this layer): readable at PvP range
                                p.meanFreePath = Mathf.Lerp(2600f, 260f, wc);
                                p.albedo = Color.Lerp(new Color(0.12f, 0.10f, 0.09f), new Color(0.22f, 0.21f, 0.20f), day);
                                break;
                            case "mahirim forest fog":
                                // thick ground fog among the trees; thickest at dusk / night / dawn
                                p.meanFreePath = Mathf.Lerp(2600f, 170f, wc * Mathf.Lerp(0.6f, 1f, Mathf.Max(me, night)));
                                p.albedo = Color.Lerp(new Color(0.30f, 0.30f, 0.32f), new Color(0.46f, 0.48f, 0.44f), day);
                                break;
                            case "dwarf summit cloud":
                                // a dense low cloud on the summit (white-grey, lit by the sun / moon)
                                p.meanFreePath = Mathf.Lerp(900f, 40f, Mathf.Clamp01(wc * prominence));
                                p.albedo = new Color(0.88f, 0.90f, 0.94f);
                                break;
                            default:
                                // Mirdain: golden canopy air by day (sun shafts through the giant trees), a denser low mist at
                                // morning / evening, thin at night
                                float dayMfp = Mathf.Lerp(3200f, 600f, wc * day);
                                float mistMfp = Mathf.Lerp(3200f, 300f, wc * me);
                                p.meanFreePath = Mathf.Max(260f, Mathf.Min(dayMfp, mistMfp, Mathf.Lerp(3200f, 1200f, wc * night)));
                                p.albedo = Color.Lerp(new Color(0.70f, 0.72f, 0.70f), new Color(0.96f, 0.88f, 0.66f), day);
                                break;
                        }
                        // pass 8: no fade inside the view distance (pass 7 faded from 0.6 x: at the live 380 m far plane the
                        // haze was gone beyond 228 m)
                        p.distanceFadeStart = Mathf.Max(range, 400f) * 0.95f; p.distanceFadeEnd = Mathf.Max(range, 400f) * 1.3f;
                        v.parameters = p;
                        v.transform.position = kd.summit ? new Vector3(hx, g + kd.centreAbove, hz) : new Vector3((float)(cx - c.ox), g + kd.centreAbove, (float)(cz - c.oz));
                    }
            }
            drop.Clear();
            foreach (var kv in kd.vols) if (!want.Contains(kv.Key)) drop.Add(kv.Key);
            foreach (var key in drop) { var v = kd.vols[key]; kd.vols.Remove(key); if (v) { v.gameObject.SetActive(false); pool.Push(v); } }
        }
    }

    public void Destroy()
    {
        foreach (var k in kinds) { foreach (var v in k.vols.Values) if (v) Kill(v.gameObject); k.vols.Clear(); }
        while (pool.Count > 0) { var v = pool.Pop(); if (v) Kill(v.gameObject); }
    }
    static void Kill(GameObject g) { if (Application.isPlaying) Object.Destroy(g); else Object.DestroyImmediate(g); }
}
#endif
