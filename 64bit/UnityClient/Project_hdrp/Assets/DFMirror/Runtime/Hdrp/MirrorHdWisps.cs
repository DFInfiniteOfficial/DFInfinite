// Alfar wisps, world-anchored (HDRP pass 7). Owner: bring the faint wisps back next to the auroras, part of the world, not a
// box around the player. The pass 3 auroras had switched the old wisps off (alfar_wisps = 0); those were a particle box that
// followed the camera (MirrorAtmosphere.DriveWisps).
//  - One MirrorFxField (the world-effects agent's world-anchored field, Visuals/MirrorWorldFx.cs, used as a library): particles
//    are born at world points around the viewer (full density to 45 m, eased out by 90 m), kept only where their OWN 64 m
//    world cell is Alfar land (MirrorWorldCells alfar share), hover 0.4-2.4 m over the terrain under them (re-seated every
//    frame), drift slowly with the wind plus a soft wander (noise), and move with the floating origin. Nothing follows the camera.
//  - Look: thin faintly glowing ribbons (per-particle trails, the heads shrink to nothing), green to violet, additive with a
//    small self-glow floor so they stay visible at night (the HDRP particle shader lights them with the scene too).
//  - The old camera box: when alfar_wisps is on, MirrorAtmosphere.DriveWisps builds it once ("Mirror Alfar wisps") - this
//    class removes that object so only the world-anchored wisps remain (MirrorAtmosphere is the effects agent's file; one
//    hook line there calls Drive).
// DFMirrorVisuals.ini: alfar_wisps (default 1), alfar_wisps_strength (default 1). HDRP only.
using UnityEngine;

public static class MirrorHdWisps
{
    static MirrorFxField field; static bool tried; static Transform builtFor; static float nextLog;
    public static int Count => field != null ? field.Count : 0;
    public static bool On => MirrorHd.On && MirrorVisualSettings.On("alfar_wisps");

    /// <summary>Per frame (MirrorAtmosphere, next to the aurora call). env = not underground x no blizzard x open sky;
    /// wind = the wind velocity the wisps drift with (Unity space); day 0..1.</summary>
    public static void Drive(Transform parent, Camera cam, float env, Vector3 wind, float day)
    {
        if (!On || !parent || !cam) { if (field != null && field.ps) field.Tick(MirrorFx.Context(cam, Vector3.zero), 0f, Color.clear); return; }
        if (builtFor != parent || field == null || !field.ps) { tried = false; field = null; builtFor = parent; }
        if (!tried) { tried = true; Build(parent); }
        // the old camera-following wisp box (MirrorAtmosphere.DriveWisps) - the world-anchored field replaces it
        var old = parent.Find("Mirror Alfar wisps"); if (old) Object.Destroy(old.gameObject);
        if (field == null) return;
        float k = Mathf.Clamp(MirrorVisualSettings.Float("alfar_wisps_strength", 1f), 0f, 4f) * Mathf.Clamp01(env) * Mathf.Lerp(1.25f, 0.8f, day);
        var c = MirrorFx.Context(cam, wind);
        field.Tick(c, k, new Color(0.50f, 1.0f, 0.62f, 0.5f), 0.02f);
        if (Time.unscaledTime >= nextLog) { nextLog = Time.unscaledTime + 15f; Debug.Log($"[DFMirror] wisps: {field.Stat()}, k {k:F2}"); }
    }

    static void Build(Transform parent)
    {
        var refs = MirrorVisualAssets.Get();
        if (!refs || !refs.particleAdditive) { Debug.LogWarning("[DFMirror] wisps: additive particle material missing (Resources/DFMirrorVisualAssets)"); return; }
        var m = MirrorFx.Mat(refs.particleAdditive, "dfm alfar wisps", MirrorFxTextures.Dot, 0.5f, 0.12f);
        var f = new MirrorFxField
        {
            name = "alfar wisps", nearR = 45, farR = 90, density = 0.012f, h0 = 0.4f, h1 = 2.4f, life0 = 5, life1 = 9,
            size0 = 0.35f, size1 = 0.9f, groundFollow = true, hover0 = 0.4f, hover1 = 2.4f, spread = 0.25f,
            maxParticles = 600, maxEmitPerFrame = 60, useAltColor = true, altColor = new Color(0.76f, 0.55f, 1f, 0.5f),
            weight = cell => cell.alfar,
        }.Build(parent, m);
        var ps = f.ps;
        var tr = ps.trails; tr.enabled = true; tr.mode = ParticleSystemTrailMode.PerParticle; tr.ratio = 1f; tr.lifetime = new ParticleSystem.MinMaxCurve(0.9f, 1.6f);
        tr.minVertexDistance = 0.25f; tr.worldSpace = true; tr.dieWithParticles = true; tr.inheritParticleColor = true; tr.sizeAffectsWidth = true;
        tr.widthOverTrail = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.EaseInOut(0, 1, 1, 0));
        f.pr.trailMaterial = m; f.pr.maxParticleSize = 0.0005f;   // ribbons only: the heads shrink to nothing on screen
        var n = ps.noise; n.enabled = true; n.strength = 0.8f; n.frequency = 0.3f; n.scrollSpeed = 0.35f; n.quality = ParticleSystemNoiseQuality.Low;
        field = f;
        Debug.Log("[DFMirror] wisps: world-anchored Alfar wisps (45-90 m, own 64 m Alfar cells, hover 0.4-2.4 m)");
    }
}
