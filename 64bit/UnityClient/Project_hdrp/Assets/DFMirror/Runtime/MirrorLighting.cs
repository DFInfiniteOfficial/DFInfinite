// HDRP pass 6 (2026-10-30): THE lighting controller. Day and night come from Darkfall's clock, nothing else. This class decides
// in one place: the one lamp (sun by day, a moon by night, a short crossfade at dusk / dawn), its lux, colour, direction and
// shadow strength, the ambient level, the fog colour, the exposure curve and the night grade. MirrorEnvironment applies the
// result (Light, RenderSettings), MirrorHd its exposure, MirrorSky reads day / night share; every other system (clouds,
// particles, regions, weather) only READS MirrorLighting.Current or MirrorEnvironment.DayI and has no night logic of its own.
//
// The clock: Darkfall's sun does NOT run on a symmetric 6..18 orbit. The JAR's environment client (aqk.l, ported in
// native environment_driver.hpp celestialTick) turns the sun and the blue moon by an orbit phase that runs the night half of
// the orbit in 00:00..04:48 (phase = d * 2.5) and the day half in 04:48..24:00 (phase = 0.5 + (d - 0.2) * 0.625), d = hour / 24.
// The sun therefore rises at 04:48, is highest at 14:24 and sets at 24:00, while the lighting TIMELINE (the colours) goes to
// night at 18:20..18:40 and back to day at 05:10..05:30 (human_test.xml: env_test01_d StartTime 1100 min / 20 min, env_test01_g
// 310 min / 20 min). The sun planet's direction is an exact, unambiguous record of the clock: hour = inverse of that phase.
// The header's timeOfDayHours (old native writers) is NOT the clock: it is 6 + 12/pi * atan2 of the STRONGEST light, i.e. of a
// moon at night, on an assumed symmetric orbit - at midnight the blue moon and the sun both sit on the western horizon
// (phase 0), so it read exactly 18.00 all night.
using DFMirror;
using UnityEngine;

public static class MirrorLighting
{
    // ---------------------------------------------------------------- Darkfall's clock
    /// <summary>Orbit phase (0..1) of the sun / blue moon at a game hour (aqk.l).</summary>
    public static float PhaseFromHour(float hour)
    {
        float d = Mathf.Repeat(hour, 24f) / 24f;
        return d < 0.2f ? d * 2.5f : 0.5f + (d - 0.2f) * 0.625f;
    }
    /// <summary>Game hour from the sun planet's direction (towards the sun). Orbit angle in X/Y: 0 = rising at +X (phase 0.5),
    /// pi/2 = overhead, pi = setting at -X (phase 0 / 1); the 0.1 rad tilt only moves it in Z.</summary>
    public static float HourFromSunDir(Vector3 toSun)
    {
        float theta = Mathf.Atan2(toSun.y, toSun.x);
        float phase = 0.5f + theta / (2f * Mathf.PI); phase -= Mathf.Floor(phase);
        float d = phase < 0.5f ? phase / 2.5f : 0.2f + (phase - 0.5f) / 0.625f;
        float hr = d * 24f;
        return hr >= 24f ? hr - 24f : hr;
    }
    /// <summary>Direction towards the sun at a game hour (the native orbit, measured from the live planets table).</summary>
    public static Vector3 SunDirFromHour(float hour)
    {
        float th = (PhaseFromHour(hour) - 0.5f) * 2f * Mathf.PI, c = Mathf.Cos(th);
        return new Vector3(0.995f * c, Mathf.Sin(th), -0.0998f * c);
    }

    /// <summary>Night windows (game hours) = the lighting timeline's own: dusk 18:20 -> 18:40, dawn 05:10 -> 05:30.</summary>
    public static float DuskStart = 18f + 20f / 60f, DuskEnd = 18f + 40f / 60f, DawnStart = 5f + 10f / 60f, DawnEnd = 5.5f;
    /// <summary>0 = day .. 1 = night, from the clock alone (smooth crossfade inside the dusk / dawn windows).</summary>
    public static float NightShare(float hour)
    {
        hour = Mathf.Repeat(hour, 24f);
        if (hour >= DawnEnd && hour <= DuskStart) return 0f;
        if (hour > DuskStart && hour < DuskEnd) return Mathf.SmoothStep(0f, 1f, (hour - DuskStart) / (DuskEnd - DuskStart));
        if (hour > DawnStart && hour < DawnEnd) return 1f - Mathf.SmoothStep(0f, 1f, (hour - DawnStart) / (DawnEnd - DawnStart));
        return 1f;
    }

    // ---------------------------------------------------------------- outputs
    public struct State
    {
        public float hour; public string clock;     // game hour and where it came from ("sun orbit", "header", "kept")
        public float night;                          // 0 day .. 1 night (clock)
        public float day;                            // daylight 0..1 = (1 - night) x the sun's height (low dawn sun < 1)
        public float sunElevation;                   // sin; the real one by day, pushed below the horizon (-0.25) at night
        public bool sunLamp;                         // the lamp is the sun (false = the moon lamp)
        public float sunLux, moonLux;                // what each lamp would give now (lux in HDRP, URP units otherwise)
        public float lux; public Color color; public Vector3 dir; public float shadow;   // the ONE lamp (before flash / underground)
        public Color sunHue;                         // sun colour (gamma) for the sky / clouds
        public float ambient;                        // RenderSettings.ambientIntensity before cloud / dungeon terms
        public float evMin, evMax;                   // exposure curve (EV100), before caves / weather
        public float exposureT;                      // 0 night .. 1 day weight of the exposure curve and the sky brightness
        public float regionGradeKeep, nightTemperature;   // night grade: share of the region colour cast kept, white balance shift
        public float sunVisibility;                  // 0..1 sun up, lit and not hidden by cloud (god rays)
        public string Describe() => $"hour {hour:F2} ({clock}) night {night:F2} day {day:F2} lamp {(sunLamp ? "SUN" : "MOON")} {lux:F2} lux colour ({color.r:F2},{color.g:F2},{color.b:F2}) sun {sunLux:F0} moon {moonLux:F2} exposure {evMin:F2}..{evMax:F2} (t {exposureT:F2}) ambient {ambient:F2} grade keep {regionGradeKeep:F2} temp {nightTemperature:F1}";
    }
    /// <summary>This frame's decision (MirrorEnvironment.Apply). Read-only for everybody else.</summary>
    public static State Current;

    /// <summary>Lamp units: lux in HDRP (URP sun 2.0 = 100,000 lux, URP moon 0.367 = 0.3 lux), URP units otherwise.</summary>
    static float SunUnit => MirrorHd.On ? MirrorHd.SunLuxPerUrp : 1f;
    static float MoonUnit => MirrorHd.On ? MirrorHd.MoonLuxPerUrp : 1f;

    /// <summary>The decision. toWorldSun = the sun's light direction (sun -> world), the real one (it keeps rotating).
    /// moonDir / moonStrength / moonColor = MirrorSky's brightest-visible-moon light.</summary>
    public static State Decide(MirrorEnvironment e, float hour, string clock, Vector3 toWorldSun, float cloud, float overcast,
                               Vector3 moonDir, float moonStrength, Color moonColor, bool gameCols, in MirrorHeader h)
    {
        var s = new State { hour = hour, clock = clock };
        float realElev = -toWorldSun.y;
        s.night = NightShare(hour);
        float dayElev = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(-0.08f, 0.22f, realElev));   // the old daylight from the sun's height
        s.day = (1f - s.night) * dayElev;
        // exposure / sky weight = the clock only, the SAME weight as the lamp crossfade (log lux and EV move together: no flash or
        // black dip at the hand-over). Not the sun's height: a low sun (Darkfall's dawn, 05:10..06:20) under a half-night exposure
        // was 4..7 EV overexposed - the live 17.70 line (23:30, sun 0.07 up) got 49,498 lux at EV 3.35..7.13 that way.
        s.exposureT = 1f - s.night;
        s.sunElevation = Mathf.Lerp(realElev, Mathf.Min(realElev, -0.25f), s.night);
        float dim = 1 - e.cloudDimming * cloud;

        // sun colour: a colour temperature from the real elevation (unchanged day look), or the game's colours
        if (!gameCols) s.sunHue = Color.Lerp(e.SunColorPhysical(realElev), Color.white, 0.6f * overcast);
        else
        {
            float m = Mathf.Max(h.sunR, Mathf.Max(h.sunG, h.sunB));
            s.sunHue = m > 1e-4f ? new Color(Mathf.Clamp01(h.sunR / m), Mathf.Clamp01(h.sunG / m), Mathf.Clamp01(h.sunB / m))
                                 : Color.Lerp(new Color(1f, 0.55f, 0.3f), new Color(1f, 0.95f, 0.86f), Mathf.InverseLerp(0, 0.4f, realElev));
        }

        // the two lamps (the day formula is the one the owner likes, untouched; the moon one has no elevation gate any more)
        float gm = Mathf.Max(h.sunR, Mathf.Max(h.sunG, h.sunB));
        float mag = !gameCols ? Mathf.Lerp(0.6f, 1f, Mathf.Clamp01(realElev / 0.45f)) : gm > 1e-4f ? Mathf.Clamp(gm, 0.2f, 1.5f) : 1;
        s.sunLux = e.sunIntensityDay * mag * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(-0.02f, 0.12f, realElev)) * dim * Mathf.Lerp(1, e.overcastSunScale, overcast) * SunUnit;
        float moonUrp = e.moonIntensity * e.nightLift * (gameCols ? 1 : e.neutralNightBoost) * moonStrength * (1 - 0.8f * cloud);
        if (!gameCols) moonUrp *= Mathf.Lerp(1f, MirrorEnvironment.MoonlightBoost, Mathf.Clamp01(1 - cloud * 1.4f));
        s.moonLux = moonUrp * MoonUnit;

        // one lamp: the sun while night < 0.5, then the moon; brightness crossfades in the log domain (the eye's scale, the
        // exposure crossfades with it) and goes out around the hand-over, so the shadows never jump to the other body
        s.sunLamp = s.night < 0.5f;
        float lux = s.night <= 0f ? s.sunLux : s.night >= 1f ? s.moonLux
                  : Mathf.Exp(Mathf.Lerp(Mathf.Log(Mathf.Max(s.sunLux, 1e-5f)), Mathf.Log(Mathf.Max(s.moonLux, 1e-5f)), s.night));
        float notch = Mathf.SmoothStep(0, 1, Mathf.Abs(s.night - 0.5f) / 0.12f);
        s.lux = lux * notch;
        s.dir = s.sunLamp ? toWorldSun : moonDir;
        s.color = s.sunLamp ? s.sunHue : !gameCols ? e.moonColorNeutral : moonColor;
        // HDRP pass 7 (regions agent's interface): the region's lamp filter (MirrorRegionAir; white = neutral): Ork orange-grey, Mirdain gold
        { var lf = MirrorRegionAir.Current.lampFilter; if (lf.maxColorComponent > 1e-3f) s.color = new Color(s.color.r * lf.r, s.color.g * lf.g, s.color.b * lf.b, s.color.a); }
        s.shadow = Mathf.Lerp(0.5f, 0.9f, s.day * dim) * (1 - overcast) * notch;
        s.sunVisibility = Mathf.Clamp01(s.sunLux / Mathf.Max(1e-4f, e.sunIntensityDay * SunUnit)) * (1 - overcast) * (1 - s.night);
        // HDRP pass 7: once the moon is the lamp the sun gives NO light. Darkfall's sun is still ~50 deg up until 24:00, so the raw
        // formula above kept 535..3,325 lux all night; only the crossfade above may use it, nothing reads a night sun value.
        if (!s.sunLamp) s.sunLux = 0;

        // ambient (follows the sky; the night term lifted and spread by the sky's own exposure, as before)
        float ambNight = e.ambientNight * e.nightLift * (gameCols ? 1 : e.neutralNightAmbient);
        float d = s.day;
        s.ambient = gameCols ? Mathf.Lerp(ambNight, e.ambientDay, d)
            : Mathf.Lerp(e.skyExposureNight * ambNight, e.skyExposureDay * e.ambientDay, Mathf.Sqrt(d)) / Mathf.Max(0.01f, Mathf.Lerp(e.skyExposureNight, e.skyExposureDay, d));

        // exposure curve: by day the auto-exposure range the owner likes (DayEVMin..DayEVMax), at night ONE fixed EV
        // (min == max: torches, lava, moon discs cannot meter the night up or down), crossfading with the daylight
        float dayC = s.exposureT;
        float nightEv = MirrorHd.NightEV + Mathf.Clamp(MirrorVisualSettings.Float("night_brightness_ev", 0f), -2f, 2f);
        s.evMin = Mathf.Lerp(nightEv, MirrorHd.DayEVMin, dayC);
        s.evMax = Mathf.Lerp(nightEv, MirrorHd.DayEVMax, dayC);

        // night grade: the region's colour cast mostly dropped at night (the moon is the same cool white everywhere), a little cooler
        s.regionGradeKeep = Mathf.Lerp(Mathf.Clamp01(MirrorVisualSettings.Float("region_grade_night", 0.35f)), 1f, d);
        s.nightTemperature = -3f * (1f - d);
        return s;
    }

    /// <summary>Fog colour (gamma) from the controller's state: clear haze by day, the low sun's warmth at dawn, grey under
    /// overcast (darker in storms), blue-grey at night; brightness capped by the light.</summary>
    public static Color FogColor(MirrorEnvironment e, in State s, float overcast, float dark, bool gameCols, in MirrorHeader h, Color sceneFog)
    {
        float elev = s.sunElevation, day = s.day;
        Color c;
        if (!gameCols)
        {
            float low = Mathf.Clamp01(1 - Mathf.Abs(elev) / 0.25f);
            Color sunHue = s.sunHue;
            Color clear = Color.Lerp(e.hazeDay, new Color(e.hazeDay.r * sunHue.r, e.hazeDay.g * sunHue.g, e.hazeDay.b * sunHue.b) * 1.1f, low * 0.45f);
            Color grey = Color.Lerp(e.hazeOvercast, e.hazeStorm, dark);
            Color dayCol = Color.Lerp(clear, grey, overcast);
            float lum = Mathf.Lerp(1f, 0.75f, Mathf.Clamp01(1 - elev / 0.2f) * day);
            c = Color.Lerp(e.hazeNight * Mathf.Lerp(1f, 0.7f, overcast), dayCol * lum, day);
        }
        else c = (h.fogR + h.fogG + h.fogB) > 1e-4f ? new Color(Mathf.Clamp01(h.fogR), Mathf.Clamp01(h.fogG), Mathf.Clamp01(h.fogB)) : sceneFog * Mathf.Lerp(0.08f, 1, day);
        // the game's night fog is a bright blue: keep the hue, cap the brightness to what the light allows (night ~0.08)
        float fl = c.r * 0.2126f + c.g * 0.7152f + c.b * 0.0722f;
        float cap = Mathf.Lerp(0.075f, 0.9f, day) * Mathf.Lerp(1, 0.8f, overcast * (1 - day));
        if (fl > cap) c *= cap / fl;
        c.a = 1;
        return c;
    }
}
