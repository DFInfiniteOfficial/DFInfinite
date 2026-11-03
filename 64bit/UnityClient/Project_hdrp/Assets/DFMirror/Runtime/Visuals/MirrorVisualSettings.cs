// World visuals settings (2026-10-30, Enviro / atmosphere pass). Every effect of the visuals pass is switchable here.
// File: DFMirrorVisuals.ini next to DFMirror.exe in a player build (copied there by DFMirrorEnviroSetup.Build), or in the
// project root in the editor; -dfMirrorVisuals <path> picks another file; -dfMirrorVisuals off = every effect of this pass
// off (the client looks as it did before the pass: classic MirrorSky, Gaia rain / snow, linear game fog).
// Format: key = value, '#' comments; booleans 1/0/true/false/on/off; unknown keys are ignored; a missing key = the default
// below. The file is read once at start; Reload() re-reads it (tests).
// 2026-11-01 Options > Graphics (HDRP): the Java client's in-game graphics settings arrive LIVE through
// MirrorGraphicsChannel (MIRROR_PROTOCOL.md "Graphics settings channel") and are layered OVER this file with SetOverrides();
// Reload() keeps them. Readers that query On / Float / Str every frame follow them at once.
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using UnityEngine;

public static class MirrorVisualSettings
{
    public const string FileName = "DFMirrorVisuals.ini";

    /// <summary>Defaults (also written as the shipped file by the build). Costs: rough GPU figures from the 2026-10-30 player captures.</summary>
    public static readonly (string key, string value, string comment)[] Defaults =
    {
        ("enviro", "1", "Enviro 3 sky, volumetric clouds, height fog, rain / snow / lightning / wind. 0 = the old MirrorSky + Gaia weather."),
        ("enviro_quality", "high", "Enviro quality preset: low | medium | high | ultra (clouds raymarch steps, volumetric light). ~1.5-3 ms GPU at high."),
        ("volumetric_clouds", "1", "Raymarched volumetric clouds (the largest single cost, ~1-2 ms)."),
        ("flat_clouds", "1", "Cirrus / flat cloud layer above the volumetric clouds (cheap)."),
        ("cloud_shadows", "1", "Clouds shade the ground (~0.2 ms)."),
        ("height_fog", "1", "Enviro height fog (valleys fill first, sky blends at the horizon)."),
        ("god_rays", "1", "Volumetric light: sun shafts through forest canopies, mist and fog (~0.6-1.2 ms)."),
        ("god_rays_strength", "1.2", "Scale on the volumetric light scattering (sun shafts through canopies, haze glow). 1 = Enviro stock."),
        ("enviro_rain_snow", "1", "Enviro rain / snow particles (replace the Gaia ones)."),
        ("lightning", "1", "Lightning in storms (the mirror's deterministic strikes; Enviro clouds flash with them)."),
        ("moons", "1", "Darkfall's three moons drawn over the Enviro sky, hidden behind clouds."),
        ("moon_brightness", "2.2", "Brightness of the three moon discs at night (1 = the old sky's)."),
        ("original_sky_tint", "1", "Tint the haze and sky with the original per-tile sky colours (weather areas), blended between tiles."),
        ("original_sky_tint_strength", "0.35", "How much of the original hue is kept (0 = neutral grey haze, 1 = the full old palette)."),
        ("wind", "1", "Wind from the weather: clouds, rain / snow slant, terrain grass sway, WindZone for trees."),
        ("tree_trunk_bend", "1", "HDRP client: tree trunks bend with the wind together with their needles / leaves (same wind, gusts and direction; base fixed, top moves most). Visual only, colliders unchanged. 0 = trunks rigid (the old look)."),
        ("tree_trunk_bend_strength", "1.0", "HDRP client: scale on the low-frequency trunk sway of every tree and its foliage (0..2; 1 = Gaia's own amount)."),
        ("tree_trunk_max_lean", "0.12", "HDRP client: soft cap on how far a tree leans: sideways offset / height above the base (0.12 = ~7 degrees; tall trees in a blizzard bend, never whip). 0 = no cap."),
        ("region_weather", "1", "Regional weather: Niflheim blizzard, rain falls as snow in cold regions."),
        ("niflheim_blizzard", "1.0", "Blizzard strength on Niflheim (0..1). 1 = heavy wind-driven snow, near whiteout."),
        ("cold_rain_to_snow", "1", "Rain from the game falls as snow where the ground is snow."),
        ("region_grading", "1", "Per-region / per-capital colour grading and mood (post volume)."),
        ("grading_strength", "1.0", "Scale on every region grade (0..1.5)."),
        ("haze", "1", "Aerial perspective: distance haze tinted per region."),
        ("particles", "1", "Ambient particles master switch (each kind below as well). ~0.1-0.3 ms."),
        ("dust_motes", "1", "Dust motes / pollen catching the light by day (temperate, forest, desert dust)."),
        ("fireflies", "1", "Fireflies / glow motes at night in forests and swamps (Shoal, Charybdis)."),
        ("embers", "1", "Embers rising from braziers, forges, fireplaces and beacons near the camera."),
        ("snow_drift", "1", "Blowing snow close to the ground in snow regions."),
        ("sea_spray", "1", "Sea spray at the shore and on deck, stronger in storms."),
        ("valley_mist", "1", "Low mist banks in swamps, valleys and at dawn / dusk."),
        ("ash", "1", "Falling ash in volcanic regions (Flaming Skull)."),
        ("wet_surfaces", "1", "Rain wets the world: darker, glossier ground and buildings (material tweak, no extra pass)."),
        ("wet_strength", "1.0", "Scale on the wet look."),
        // ---- visuals2 (2026-10-30 night)
        ("light_shafts", "1", "Screen-space light shafts (god rays) from the sun through tree canopies, roofs and city walls; strongest with a low sun, none under cloud (~0.3-0.5 ms at 1080p)."),
        ("light_shafts_strength", "1.0", "Brightness of the light shafts (0..3)."),
        ("light_shafts_threshold", "0.35", "Sky brightness below which the sky gives no shafts (higher = only the brightest sky near the sun)."),
        ("light_shafts_length", "0.9", "How far the shafts reach from the sun (0..1 of the way across the screen to the sun)."),
        ("haze_cap", "1", "Cap the height fog's opacity by weather (clear air keeps contrast and colour in the far distance; storms ~0.9)."),
        ("haze_cap_clear", "0.8", "Highest fog opacity in clear weather (0..1; 1 = Enviro stock, a milky far distance)."),
        ("rain_gusts", "1", "Rain slant changes with gusts."),
        ("rain_slant_degrees", "34", "Rain slant from the vertical at full storm wind (degrees)."),
        ("heat_haze", "1", "Heat shimmer over lava and fires in volcanic land (one full-screen pass there only, ~0.2 ms)."),
        ("heat_haze_strength", "1.0", "Strength of the heat shimmer (0..3)."),
        ("lava_embers", "1", "Glowing embers rising from the ground in volcanic land (Ork lands, lava fields)."),
        ("acid_vapour", "1", "Pale acid vapour drifting low over the Alfar lands."),
        ("falling_leaves", "1", "Falling leaves in autumn forests (Mahirim)."),
        ("placed_effects", "1", "Effects at the original placed spots (zones/dynamic_objects_effects.xml): master switch for the three below."),
        ("placed_smoke", "1", "Chimney / forge smoke plumes (within 320 m) and volcano / lava smoke (within 700 m)."),
        ("placed_steam", "1", "Steam vents and waterfall steam (within 160 m)."),
        ("placed_lights", "1", "Flickering light at placed torches / fires near the camera that have no flame mesh of their own (6 lights within 45 m)."),
        ("frost_rock_on_snow", "1", "On mostly-snow tiles the dark rock ground layer is brightened to frosted rock (the original's soft rock blobs read as dirty smudges in snow / blizzards)."),
        ("bright_moonlight", "1", "Brighter moonlight on clear nights (the moons that are up cast the light)."),
        ("moonlight_strength", "1.9", "Moonlight factor on a clear night (1 = before visuals2)."),
        // ---- HDRP client (2026-10-30)
        ("soften_dark_ground", "1", "HDRP client: the dark mossy rock / dense dark forest floor blobs of the original terrain are lifted towards their surroundings (they read as dark-brown smudges)."),
        ("soften_dark_ground_strength", "1.45", "How much those dark ground layers are brightened (1 = off, up to 2.5)."),
        ("hdrp_contact_shadows", "0", "HDRP client: contact shadows (fine grounding shadows; on alpha-cut plants they drew dark hatched patches - off by default)."),
        ("regional_effects_strength", "1.7", "HDRP client: scale on the regional effects - ash, lava embers, fire embers, falling leaves, placed smoke / steam (1 = the URP amount)."),
        ("alfar_effects_strength", "2.5", "HDRP client: scale on the Alfar lands' acid vapour, spores and hollow haze."),
        ("alfar_spores", "1", "HDRP client: drifting pale spores in the Alfar lands."),
        ("alfar_haze", "1", "HDRP client: low violet haze in the Alfar hollows (ground level only, players stay readable) and a violet tint on the air."),
        ("blizzard_ground_drift", "1", "HDRP client: Niflheim spindrift - low fast sheets of blown snow streaming over the ground with the wind."),
        ("blizzard_snow_mist", "1", "HDRP client: Niflheim blowing snow mist - fine snow whipped around in gusting swirls (with gust pulses in the fog)."),
        ("alfar_wisps", "1", "HDRP client: faint glowing wisp ribbons gliding low over the Alfar ground, fixed in the world (pass 7: world-anchored, next to the auroras)."),
        ("alfar_wisps_strength", "1.0", "HDRP client: amount of Alfar wisps (0..4)."),
        ("rain_mist_hdrp", "1", "HDRP client: wind-blown water mist and low spray sheets in rain storms (scales with rain / storm)."),
        ("hdrp_canopy_leaves", "0", "HDRP client: the 10-28 polish's falling leaves under trees (dark dots against the sky - off)."),
        ("hdrp_rain", "1", "HDRP client: rain streaks drawn by the client itself (Gaia's rain shaders do not render in HDRP)."),
        // ---- HDRP pass 3 (2026-10-30)
        ("hdrp_flames", "1", "HDRP client: the original flame submeshes (torches, braziers, campfires, burning trees) play their 16-frame atlas as self-lit flame sheets (were static checkered cards)."),
        ("hdrp_flame_brightness", "1.0", "Scale on the flame sheets' brightness (0.1..5)."),
        ("lod_bias", "3.0", "HDRP client: LOD distance scale for trees, bushes, rocks and buildings (Unity default 1, the old client 2; higher = full meshes farther out, more GPU)."),
        ("tree_billboard_distance", "900", "HDRP client: distance (m) to which terrain trees stay meshes instead of billboards (medium quality: half)."),
        ("tree_full_lod_count", "2000", "HDRP client: how many terrain trees may be drawn at full LOD at once (Unity default 50 turned mid-distance forests into billboards)."),
        ("alfar_aurora", "1", "HDRP client: ground auroras all over the Alfar lands - layered, gas-like curtains that wind like snakes, pulse and glimmer; green, purple and pink like the real northern lights; fixed in the world."),
        ("alfar_aurora_strength", "1.0", "Brightness of the auroras (0..4; 1 = ~1.5 x the night scene's mid-grey, a faint trace by day)."),
        ("alfar_aurora_density", "1.0", "HDRP client: how many auroras (0..2; 1 = up to two per 256 m of Alfar land, ~11 within 500 m)."),
        ("alfar_aurora_distance", "1600", "HDRP client: how far away auroras are drawn (m; also beyond the game's own view distance; fewer layers beyond ~450 m)."),
        ("footprints", "1", "HDRP client: footprints of every walking character on snow, mud, sand and rain-wet ground (pass 8)."),
        ("footprint_lifetime", "90", "HDRP client: seconds a fresh footprint lasts (shorter in a blizzard, rain, wind, or once wet ground dries)."),
        ("footprint_max", "400", "HDRP client: maximum footprints kept at once (decals; the oldest go first)."),
        ("footprint_distance", "90", "HDRP client: only characters within this distance (m) of the camera leave footprints."),
        ("night_brightness_ev", "0", "HDRP client: shift of the night exposure in EV (+1 = twice as bright nights, -1 = half)."),
        ("night_exposure_latitude", "1.3", "HDRP client: unused since pass 6 (the night exposure is one fixed EV from the lighting controller; night_brightness_ev shifts it)."),
        ("region_grade_night", "0.35", "HDRP client: share of the region's warm / cool colour cast kept at night (0 = neutral moonlight everywhere, 1 = full day cast; Flaming Skull's warm grade read as sepia at midnight)."),
        // ---- lamps pass (2026-11-01): underground (caves, Shoal's halls, dungeons) the lamps are the light
        ("underground_lamp_intensity", "0.7", "HDRP client: brightness of torches, lanterns, braziers and candles underground (0..8; 1 = a torch lights the floor to ~+1.5 EV at its foot; 0.7 since the owner's Shoal look 2026-11-01: too intense)."),
        ("underground_lamp_range", "2.2", "HDRP client: scale on the reach of underground lamps (0.25..3; 1 = lantern 3-6 m, torch 6-10 m, brazier 8-14 m by size; 2.2 since 2026-11-01: the light spreads over the halls instead of a small hot pool)."),
        ("underground_lamp_count", "48", "HDRP client: lamps lit at once underground - the nearest / biggest within 110 m, faded in and out (4..64)."),
        ("underground_ambient", "0.04", "HDRP client: the faint fill left underground between the lamps, as a share of a mid-grey - a wide shadowless fill over the camera (0 = pitch black, 0.04 = shapes just readable; the same at every hour)."),
        ("underground_daylight", "0.15", "HDRP client: daylight that reaches a sea-roofed cavern's floor (Shoal), relative to the cave eye (0.15 = ~17 lux at noon; was 0.5)."),
        ("underground_haze", "0.3", "HDRP client: share of the Alfar acid vapour / valley mist kept underground (it washed over the lamp pools)."),
        ("underground_sun_shaft", "0.06", "HDRP client: share of the sun's volumetric in-scatter kept under rock (a shaft through a roof opening was a blown-out white column)."),
        ("underground_dungeons", "1", "HDRP client: dungeons use the underground lighting too (cave eye, lamp candela, underground_ambient fill); 0 = the old dungeon look."),
        ("cave_torch_strength", "1.0", "HDRP client: scale on spell / spherical lights in caves (0.25..4)."),
        ("cave_torch_shadows", "2", "HDRP client: how many of the nearest underground lamps cast soft shadows (0..4; high / ultra only)."),
        ("cave_brightness_ev", "0", "HDRP client: shift of the underground eye in EV (+1 = twice as bright caves, -1 = half)."),
        // ---- pirate captain boss effects (KriptoFX pack, Assets/DFMirror/BossFx, 2026-10-31)
        ("boss_fx", "1", "HDRP client: the pirate captain's spell effects (chains rift, reaper, drowned summon, fire bomb), played from the server's boss events. Costs only while one plays (the Reaper's slash bursts ~10k particles for ~2 s; the others < 100 particles, 1-2 lights without shadows); nothing otherwise."),
        ("boss_fx_reaper_colour", "original", "Colour of the Reaper's Toll effect: original (red / violet) or abyssal (teal / sea-green)."),
        ("boss_fx_shake", "1", "Mild camera shake from the boss effects' impacts (a few tenths of a degree, ~0.35 s, only within ~45 m). 0 = none."),
        ("boss_fx_shake_strength", "1.0", "Scale on that shake (0..2)."),
        ("boss_fx_day_gain", "1.0", "Brightness of the boss effects' self-lit fire / glow by day (1 = the pack's look)."),
        ("boss_fx_night_gain", "0.35", "Brightness of the self-lit fire / glow at night and underground (the night exposure would otherwise make them glare)."),
        ("boss_fx_light_day", "1.0", "Scale on the effects' point lights by day (the pack's values)."),
        ("boss_fx_light_night", "0.02", "Scale on the effects' point lights at night (the pack's lights are thousands of candela; the night exposure is ~EV -2.4)."),
        ("boss_fx_light_max_night", "400", "Cap on one effect light at night (candela). 0 = no cap."),
        ("boss_fx_target_burn", "1", "Fire particles on the player the chains grab (particles only; the player's own materials are never changed)."),
        ("boss_fx_audio", "1", "The effects' own 3D sounds: the HDRP client adds one audio listener at the camera for them (every other Unity sound stays muted; the game's own audio is native)."),
        ("boss_fx_volume", "0.6", "Volume of those sounds (0..1). The game's effects volume does not reach the Unity player, so set it here to match."),
        ("boss_fx_max_distance", "320", "Boss effects farther than this from the camera (m) are not played."),
        // ---- waterfalls, rivers, streams (Hdrp/MirrorHdWater.cs, 2026-10-31)
        ("hdrp_waterfalls", "1", "HDRP client: waterfalls, fountains and tar / acid falls drawn with their original texture, two scrolling layers and translucency (were dark untextured still-water sheets)."),
        ("hdrp_waterfall_mist", "1", "HDRP client: spray and mist at the foot of waterfalls 3 m and taller (the 12 nearest within 240 m)."),
        ("hdrp_waterfall_foam", "1", "HDRP client: white churn (Crest foam) in the pool under a waterfall."),
        ("water_river_flow", "1", "HDRP client: rivers and streams flow (Crest flow from the original river scroll, direction and speed per river). Visual only: water heights unchanged."),
        ("water_river_flow_strength", "1.0", "HDRP client: scale on the river flow speed (0..3)."),
        ("water_river_foam", "1", "HDRP client: foam on the steeper reaches of rivers and streams (rapids)."),
        // ---- lava (Hdrp/MirrorHdLava.cs, 2026-11-02)
        ("hdrp_lava", "1", "HDRP client: lava lakes, rivers and pools move and glow (drifting crust, glowing cracks, the original lava texture). Off = the old flat brown material."),
        ("lava_glow", "1.0", "HDRP client: lava glow strength (0.25..3)."),
        ("lava_lights", "1", "HDRP client: lava lights its surroundings (point lights on the nearest lava, no shadows)."),
        ("lava_light_count", "8", "HDRP client: lava point lights at once (nearest, within 160 m; 2..32)."),
        ("lava_light_intensity", "1.0", "HDRP client: lava light strength (0..4)."),
        ("lava_fx", "1", "HDRP client: embers and heat shimmer over the nearest lava (8 bodies within 260 m)."),
        ("lava_smoke", "0", "HDRP client: a low smoke layer over the nearest lava too (the original volcano smoke plumes stay either way)."),
    };

    static Dictionary<string, string> values;
    static readonly Dictionary<string, string> overrides = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
    /// <summary>+1 per SetOverrides call that changed something (readers that cache a value compare it).</summary>
    public static int OverrideVersion { get; private set; }

    /// <summary>The in-game settings (Java Options > Graphics (HDRP)) on top of the ini; null / empty = none.</summary>
    public static void SetOverrides(IDictionary<string, string> kv)
    {
        Ensure();
        bool changed = false;
        foreach (var k in new List<string>(overrides.Keys))
            if (kv == null || !kv.ContainsKey(k)) { overrides.Remove(k); changed = true; }
        if (kv != null)
            foreach (var p in kv)
            {
                if (overrides.TryGetValue(p.Key, out var old) && old == p.Value) continue;
                overrides[p.Key] = p.Value; changed = true;
            }
        if (!changed) return;
        Reload();   // the ini again (a removed override falls back to it), then the overrides on top
        OverrideVersion++;
    }

    /// <summary>True when the in-game settings set this key.</summary>
    public static bool Overridden(string key) => overrides.ContainsKey(key);
    public static string LoadedFrom { get; private set; }
    static bool allOff;
    public static bool AllOff { get { Ensure(); return allOff; } }

    static void Ensure() { if (values == null) Reload(); }

    public static void Reload()
    {
        values = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var d in Defaults) values[d.key] = d.value;
        allOff = false; LoadedFrom = "defaults";
        var arg = MirrorArgs.Get("-dfMirrorVisuals");
        if (arg != null && (arg.Equals("off", StringComparison.OrdinalIgnoreCase) || arg == "0"))
        {
            allOff = true; LoadedFrom = "-dfMirrorVisuals off";
            Debug.Log("[DFMirror] visuals: every effect of the visuals pass OFF (-dfMirrorVisuals off)");
            return;
        }
        string path = arg;
        if (string.IsNullOrEmpty(path))
        {
            // player: next to the exe (dataPath = <build>\DFMirror_Data); editor: the project folder (dataPath = Assets)
            path = Path.Combine(Path.GetDirectoryName(Application.dataPath) ?? ".", FileName);
        }
        try
        {
            if (File.Exists(path))
            {
                foreach (var raw in File.ReadAllLines(path))
                {
                    var line = raw; int c = line.IndexOf('#'); if (c >= 0) line = line.Substring(0, c);
                    int eq = line.IndexOf('='); if (eq <= 0) continue;
                    var k = line.Substring(0, eq).Trim(); var v = line.Substring(eq + 1).Trim();
                    if (k.Length > 0) values[k] = v;
                }
                LoadedFrom = path;
            }
        }
        catch (Exception e) { Debug.LogWarning("[DFMirror] visuals: cannot read " + path + ": " + e.Message); }
        foreach (var p in overrides) values[p.Key] = p.Value;
        Debug.Log("[DFMirror] visuals settings from " + LoadedFrom);
    }

    public static bool On(string key)
    {
        Ensure();
        if (allOff) return false;
        if (!values.TryGetValue(key, out var v)) return false;
        v = v.Trim().ToLowerInvariant();
        return v == "1" || v == "true" || v == "on" || v == "yes";
    }

    public static float Float(string key, float def)
    {
        Ensure();
        return values.TryGetValue(key, out var v) && float.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out var f) ? f : def;
    }

    public static string Str(string key, string def) { Ensure(); return values.TryGetValue(key, out var v) ? v : def; }

    /// <summary>The default file's text (the build writes it next to the exe).</summary>
    public static string DefaultFileText()
    {
        var sb = new System.Text.StringBuilder();
        sb.AppendLine("# Darkfall Infinite Modern client - world visuals (Enviro sky / weather, atmosphere, particles).");
        sb.AppendLine("# 1 = on, 0 = off. Delete a line to get the default. Start the player with -dfMirrorVisuals off to turn the whole pass off.");
        sb.AppendLine();
        foreach (var d in Defaults) { sb.AppendLine("# " + d.comment); sb.AppendLine(d.key + " = " + d.value); sb.AppendLine(); }
        return sb.ToString();
    }
}
