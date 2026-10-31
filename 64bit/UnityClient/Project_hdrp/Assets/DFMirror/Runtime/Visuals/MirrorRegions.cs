// Region lookup for the world visuals pass (2026-10-30). Data: Resources/DFMirrorRegions.txt (Tools\visuals\make_regions.py,
// from World\Export: per tile biome shares of the terrain layers, tree count, coast, Niflheim weight). Sampling is bilinear
// between tile centres, so every regional effect blends smoothly over ~1 km at a border (no hard switch at a tile edge).
// On top of the biome mix, the six racial capitals (greater bindstone spots, Research\Notes\notes\recalls.md) each have their
// own mood that takes over inside ~900 m and fades out by ~1900 m: the city keeps its own character and is enhanced.
using System.Collections.Generic;
using System.Globalization;
using UnityEngine;

public struct RegionMood
{
    // grade (deltas on the neutral grade)
    public float temperature, tint, saturation, contrast, exposure;
    public Color haze;           // haze / fog tint (gamma), a = how much of it is used
    public float hazeDensity;    // multiplier on the height fog density (1 = as the weather says)
    // ambient particles 0..2
    public float dust, fireflies, embers, snowDrift, spray, mist, ash;
    public float godRays;        // multiplier on volumetric light

    public static RegionMood Neutral => new RegionMood { haze = new Color(0.72f, 0.77f, 0.84f, 0f), hazeDensity = 1, godRays = 1 };

    public static RegionMood Lerp(RegionMood a, RegionMood b, float t)
    {
        return new RegionMood
        {
            temperature = Mathf.Lerp(a.temperature, b.temperature, t), tint = Mathf.Lerp(a.tint, b.tint, t),
            saturation = Mathf.Lerp(a.saturation, b.saturation, t), contrast = Mathf.Lerp(a.contrast, b.contrast, t), exposure = Mathf.Lerp(a.exposure, b.exposure, t),
            haze = Color.Lerp(a.haze, b.haze, t), hazeDensity = Mathf.Lerp(a.hazeDensity, b.hazeDensity, t),
            dust = Mathf.Lerp(a.dust, b.dust, t), fireflies = Mathf.Lerp(a.fireflies, b.fireflies, t), embers = Mathf.Lerp(a.embers, b.embers, t),
            snowDrift = Mathf.Lerp(a.snowDrift, b.snowDrift, t), spray = Mathf.Lerp(a.spray, b.spray, t), mist = Mathf.Lerp(a.mist, b.mist, t),
            ash = Mathf.Lerp(a.ash, b.ash, t), godRays = Mathf.Lerp(a.godRays, b.godRays, t),
        };
    }

    public void AddWeighted(RegionMood m, float w)
    {
        temperature += m.temperature * w; tint += m.tint * w; saturation += m.saturation * w; contrast += m.contrast * w; exposure += m.exposure * w;
        haze += m.haze * w; hazeDensity += m.hazeDensity * w; dust += m.dust * w; fireflies += m.fireflies * w; embers += m.embers * w;
        snowDrift += m.snowDrift * w; spray += m.spray * w; mist += m.mist * w; ash += m.ash * w; godRays += m.godRays * w;
    }
}

public struct RegionSample
{
    public float snow, desert, volcanic, wasteland, jungle, swamp, autumn, temperate, alfar;
    public float forest;      // 0..1 from the tree count (~0 open land, 1 dense forest)
    public float coast, niflheim;
    public float[] race;      // 0..1 masks: human, dwarf, alfar, mahirim, mirdain, ork ("<Race> Land" music areas, env_music_settings.xml)
    public float ice, desertC, jungleC, wasteC, central;   // continents (music areas); ice = Niflheim's "Ice continent"
    public Color dataFogDay, dataFogNight;                 // the original per-tile weather area fog colours (env_weather_settings.xml)
    public float dataCloudCover;
    public string capital;    // the nearest capital whose influence is > 0 (null = none)
    public float capitalWeight;
    public RegionMood mood;
    public bool valid;
}

public static class MirrorRegions
{
    public const float SeaLevel = 214.8376f;   // World\Export meta.json sea_level of every ocean tile

    // v: 0-8 snow desert volcanic wasteland jungle swamp autumn temperate alfar, 9 trees, 10 coast, 11 nifl,
    //    12-17 race one-hot, 18-22 ice desertC jungleC wasteC central, 23-25 day fog rgb, 26-28 night fog rgb, 29 cloud cover
    struct Tile { public float cx, cz; public float[] v; }
    static Dictionary<long, Tile> tiles;
    const int NV = 30;

    public struct Capital { public string name, race; public float x, z, inner, outer; public RegionMood mood; }

    // Arrival spots of the greater bindstones (recalls.md section 3). Moods: subtle, true to each city's own look.
    public static readonly Capital[] Capitals =
    {
        // Human, Sanguine (U19): green temperate farmland, stone keep - clean bright air, a touch of warmth, pollen, sun shafts
        new Capital { name = "Sanguine", race = "human", x = 4777f, z = -2654f, inner = 800, outer = 1800,
            mood = new RegionMood { temperature = 3, tint = 0, saturation = 6, contrast = 8, haze = new Color(0.74f, 0.79f, 0.86f, 0.5f), hazeDensity = 0.85f, dust = 0.8f, fireflies = 0.3f, embers = 0.8f, mist = 0.2f, godRays = 1.2f } },
        // Dwarf, Ymir's Tear (P09): snowy mountain hold, forges - cold crisp blue air, glowing forge embers, blown snow
        new Capital { name = "Ymir's Tear", race = "dwarf", x = -514.6f, z = 7306.8f, inner = 800, outer = 1800,
            mood = new RegionMood { temperature = -8, tint = 0, saturation = -6, contrast = 12, haze = new Color(0.78f, 0.84f, 0.93f, 0.7f), hazeDensity = 1.1f, embers = 1.6f, snowDrift = 0.9f, mist = 0.3f, godRays = 1.0f } },
        // Alfar, Shoal (N23): dark rock pillars over the sea, underground halls - cool teal-violet gloom, glow motes, sea mist
        new Capital { name = "Shoal", race = "alfar", x = -2545.9f, z = -7001f, inner = 800, outer = 1800,
            mood = new RegionMood { temperature = -6, tint = 6, saturation = -8, contrast = 14, exposure = -0.1f, haze = new Color(0.55f, 0.62f, 0.72f, 0.8f), hazeDensity = 1.4f, fireflies = 1.5f, mist = 1.0f, spray = 0.6f, embers = 0.6f, godRays = 1.3f } },
        // Mahirim, Red Moon (J12): autumn forest and rock - amber leaves, low forest mist, moody
        new Capital { name = "Red Moon", race = "mahirim", x = -6381.5f, z = 4888f, inner = 800, outer = 1800,
            mood = new RegionMood { temperature = 4, tint = 2, saturation = -4, contrast = 10, haze = new Color(0.70f, 0.71f, 0.72f, 0.6f), hazeDensity = 1.25f, dust = 0.5f, fireflies = 0.6f, mist = 0.9f, embers = 0.6f, godRays = 1.4f } },
        // Mirdain, Charybdis (H18): elven highland forest, the Tree of All Seeds - lush, luminous, pollen in sun shafts
        new Capital { name = "Charybdis", race = "mirdain", x = -8472.9f, z = -1495.3f, inner = 800, outer = 1800,
            mood = new RegionMood { temperature = 1, tint = -2, saturation = 12, contrast = 8, haze = new Color(0.70f, 0.80f, 0.80f, 0.6f), hazeDensity = 1.1f, dust = 1.3f, fireflies = 1.2f, mist = 0.5f, godRays = 1.7f } },
        // Ork, Flaming Skull (V13): lava crust, burned ground - hot harsh light, ash and embers, heavy brown haze
        new Capital { name = "Flaming Skull", race = "ork", x = 5951.9f, z = 3617.1f, inner = 800, outer = 1800,
            mood = new RegionMood { temperature = 10, tint = 3, saturation = -10, contrast = 16, haze = new Color(0.62f, 0.55f, 0.50f, 0.8f), hazeDensity = 1.4f, embers = 2.0f, ash = 1.0f, dust = 0.6f, godRays = 1.1f } },
    };

    // Biome moods (weighted by the terrain-layer shares)
    static readonly RegionMood Snow = new RegionMood { temperature = -9, saturation = -12, contrast = 6, haze = new Color(0.80f, 0.85f, 0.93f, 0.7f), hazeDensity = 1.1f, snowDrift = 1.0f, godRays = 0.9f };
    static readonly RegionMood Desert = new RegionMood { temperature = 7, saturation = -6, contrast = 12, haze = new Color(0.80f, 0.76f, 0.68f, 0.6f), hazeDensity = 1.0f, dust = 1.2f, godRays = 0.8f };
    static readonly RegionMood Volcanic = new RegionMood { temperature = 8, tint = 2, saturation = -18, contrast = 14, haze = new Color(0.60f, 0.56f, 0.53f, 0.8f), hazeDensity = 1.4f, ash = 0.8f, embers = 0.6f, dust = 0.4f, godRays = 1.0f };
    static readonly RegionMood Wasteland = new RegionMood { temperature = 3, saturation = -22, contrast = 10, haze = new Color(0.66f, 0.64f, 0.60f, 0.7f), hazeDensity = 1.2f, dust = 0.9f, godRays = 0.9f };
    static readonly RegionMood Jungle = new RegionMood { temperature = 2, tint = -3, saturation = 10, contrast = 6, haze = new Color(0.68f, 0.76f, 0.72f, 0.7f), hazeDensity = 1.3f, mist = 0.7f, fireflies = 1.0f, dust = 0.5f, godRays = 1.5f };
    static readonly RegionMood Swamp = new RegionMood { temperature = -2, tint = -6, saturation = -10, contrast = 8, haze = new Color(0.60f, 0.66f, 0.60f, 0.8f), hazeDensity = 1.5f, mist = 1.3f, fireflies = 1.2f, godRays = 1.2f };
    static readonly RegionMood Autumn = new RegionMood { temperature = 4, tint = 2, saturation = 2, contrast = 8, haze = new Color(0.72f, 0.72f, 0.72f, 0.5f), hazeDensity = 1.1f, dust = 0.6f, mist = 0.5f, godRays = 1.3f };
    static readonly RegionMood Temperate = new RegionMood { temperature = 0, saturation = 4, contrast = 6, haze = new Color(0.72f, 0.78f, 0.86f, 0.4f), hazeDensity = 1.0f, dust = 0.6f, fireflies = 0.4f, mist = 0.3f, godRays = 1.2f };
    static readonly RegionMood Alfar = new RegionMood { temperature = -5, tint = 5, saturation = -6, contrast = 12, haze = new Color(0.56f, 0.62f, 0.72f, 0.7f), hazeDensity = 1.3f, mist = 0.8f, fireflies = 1.0f, godRays = 1.2f };

    public static bool Loaded => tiles != null && tiles.Count > 0;

    static long Key(int ix, int iz) => ((long)ix << 32) ^ (uint)iz;

    static void Load()
    {
        tiles = new Dictionary<long, Tile>();
        var ta = Resources.Load<TextAsset>("DFMirrorRegions");
        if (!ta) { Debug.LogWarning("[DFMirror] regions: Resources/DFMirrorRegions.txt missing - regional visuals use the neutral mood"); return; }
        foreach (var line in ta.text.Split('\n'))
        {
            if (line.Length == 0 || line[0] == '#') continue;
            var p = line.Trim().Split(' ');
            if (p.Length < 33) continue;
            float cx = F(p[1]) + 512, cz = F(p[2]) + 512;
            var v = new float[NV];
            for (int i = 0; i < 12; i++) v[i] = F(p[3 + i]);
            int race = (int)F(p[17]); if (race >= 1 && race <= 6) v[11 + race] = 1;
            string reg = p[18];
            v[18] = reg == "ice" ? 1 : 0; v[19] = reg == "desertc" ? 1 : 0; v[20] = reg == "junglec" ? 1 : 0; v[21] = reg == "wastec" ? 1 : 0; v[22] = reg == "central" ? 1 : 0;
            v[23] = F(p[19]); v[24] = F(p[20]); v[25] = F(p[21]);
            v[26] = F(p[29]); v[27] = F(p[30]); v[28] = F(p[31]); v[29] = F(p[25]);
            v[9] = Mathf.Clamp01(v[9] / 1200f);   // trees per tile -> forest density (~1200 trees / km2 = dense forest)
            tiles[Key(Mathf.FloorToInt(cx / 1024f), Mathf.FloorToInt(cz / 1024f))] = new Tile { cx = cx, cz = cz, v = v };
        }
        Debug.Log($"[DFMirror] regions: {tiles.Count} tiles");
    }
    static float F(string s) => float.Parse(s, CultureInfo.InvariantCulture);

    static readonly float[] acc = new float[NV];

    /// <summary>Region mix at a Darkfall world position (x, z): bilinear between tile centres, capitals on top.</summary>
    public static RegionSample Sample(double x, double z)
    {
        if (tiles == null) Load();
        var s = new RegionSample();
        System.Array.Clear(acc, 0, NV);
        float gx = (float)(x / 1024.0 - 0.5), gz = (float)(z / 1024.0 - 0.5);
        int ix = Mathf.FloorToInt(gx), iz = Mathf.FloorToInt(gz); float fx = gx - ix, fz = gz - iz;
        float wsum = 0;
        for (int dz = 0; dz < 2; dz++)
            for (int dx = 0; dx < 2; dx++)
            {
                if (!tiles.TryGetValue(Key(ix + dx, iz + dz), out var t)) continue;
                float w = (dx == 0 ? 1 - fx : fx) * (dz == 0 ? 1 - fz : fz);
                for (int i = 0; i < NV; i++) acc[i] += t.v[i] * w;
                wsum += w;
            }
        if (wsum > 1e-4f) { for (int i = 0; i < NV; i++) acc[i] /= wsum; s.valid = true; }
        s.snow = acc[0]; s.desert = acc[1]; s.volcanic = acc[2]; s.wasteland = acc[3]; s.jungle = acc[4]; s.swamp = acc[5];
        s.autumn = acc[6]; s.temperate = acc[7]; s.alfar = acc[8]; s.forest = acc[9]; s.coast = acc[10]; s.niflheim = acc[11];
        s.race = new float[6]; for (int i = 0; i < 6; i++) s.race[i] = acc[12 + i];
        s.ice = acc[18]; s.desertC = acc[19]; s.jungleC = acc[20]; s.wasteC = acc[21]; s.central = acc[22];
        s.dataFogDay = s.valid ? new Color(acc[23], acc[24], acc[25]) : new Color(0.7f, 0.75f, 0.8f);
        s.dataFogNight = s.valid ? new Color(acc[26], acc[27], acc[28]) : new Color(0.03f, 0.04f, 0.07f);
        s.dataCloudCover = acc[29];

        // biome mood = share-weighted average (the shares of these categories; rock-only land counts as temperate-neutral)
        var m = new RegionMood();
        float total = 0;
        void Add(RegionMood b, float w) { if (w <= 0) return; m.AddWeighted(b, w); total += w; }
        Add(Snow, s.snow); Add(Desert, s.desert); Add(Volcanic, s.volcanic); Add(Wasteland, s.wasteland); Add(Jungle, s.jungle);
        Add(Swamp, s.swamp); Add(Autumn, s.autumn); Add(Temperate, s.temperate); Add(Alfar, s.alfar);
        float rest = Mathf.Max(0, 1 - total); Add(RegionMood.Neutral, rest);
        if (total > 1e-4f)
        {
            float inv = 1f / Mathf.Max(1e-4f, total);
            var n = new RegionMood(); n.AddWeighted(m, inv); m = n;
        }
        else m = RegionMood.Neutral;
        // forests: more light shafts and (by night) fireflies; open ground: less
        m.godRays *= Mathf.Lerp(0.8f, 1.4f, s.forest);
        m.fireflies *= Mathf.Lerp(0.4f, 1.2f, s.forest);
        m.spray = Mathf.Max(m.spray, s.coast);

        // race lands (the music areas): the race's mood over its whole land, softer than in the capital itself
        for (int i = 0; i < 6 && i < Capitals.Length; i++) if (s.race[i] > 0.01f) m = RegionMood.Lerp(m, Capitals[i].mood, s.race[i] * 0.55f);
        // capitals
        float best = 0;
        foreach (var c in Capitals)
        {
            float d = Mathf.Sqrt((float)((x - c.x) * (x - c.x) + (z - c.z) * (z - c.z)));
            float w = 1 - Mathf.SmoothStep(0, 1, Mathf.InverseLerp(c.inner, c.outer, d));
            if (w <= 0) continue;
            m = RegionMood.Lerp(m, c.mood, w);
            if (w > best) { best = w; s.capital = c.name; s.capitalWeight = w; }
        }
        s.mood = m;
        return s;
    }
}
