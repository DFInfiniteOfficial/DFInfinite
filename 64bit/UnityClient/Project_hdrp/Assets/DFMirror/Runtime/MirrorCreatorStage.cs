// 2026-10-31 HDRP character creator: the cinematic stage of the creator scene (Assets/DFMirror/Creator/ZZ_CHARCREATOR.unity; on
// the scene root, put there by DFMirrorDungeons.BuildCreator, so it lives exactly as long as the scene). Pass 2 (owner: "the first
// thing players see - make it show off"): the dusk courtyard of the six races (DFMirrorCreatorSet) lit like a film set.
// Active while MirrorWorldStreamer is in creator mode (client header bit7) and the eye is inside the creator page:
//  * MAIN LIGHT = the one sun: a low dusk sun behind the triumphal arch, shining at the camera through it - rim light on every
//    character, long shadows towards the camera, god rays in the volumetric fog. Neutral warm white, never orange.
//    The client's creator environment (its clock, sun, orange fog colours) does not drive it (MirrorEnvironment -> ApplySun).
//  * KEY: one soft-shadowed spot from 35 deg left of the camera and 38 deg up over the characters in view (faces readable);
//    a cool RIM spot behind the focused character (the one nearest the view centre: the selected race, the close-up);
//    a weak on-camera FILL. Fire glow: a small flickering point light in every brazier ("fire" markers), embers rising from it.
//  * Ambient VFX: drifting ground mist, dust motes floating in the light, the six race banners moving in the wind.
//  * Camera: depth of field that follows the focus (barely on the line-up, strong behind a close-up / the face), a subtle
//    breathing drift on the client's camera; fixed exposure for the key (EV100 = log2(lux / 2.5) + mood).
// Positions follow the mirrored actors and the camera (eased), so the creator steps and camera flights need no tuning here.
// Command line: -dfMirrorNoCreatorStage, -dfMirrorCreatorKeyLux <lux>, -dfMirrorCreatorMood <ev> (+ darker), -dfMirrorCreatorNoDof,
// -dfMirrorCreatorNoSway.
using System.Collections.Generic;
using DFMirror;
using UnityEngine;
#if DF_HDRP
using UnityEngine.Rendering;
using UnityEngine.Rendering.HighDefinition;
#endif

[DefaultExecutionOrder(1000)]
public class MirrorCreatorStage : MonoBehaviour
{
    // the creator flow's line-up (DfCharCreate.java: CX, CZ, FLOOR, SPACING; cameras look along +Z, models face -Z)
    public const float LineCX = -1872f, LineCZ = 1872f, LineFloor = 219.40f, LineSpacing = 1.6f;   // cc_lineup.properties spacing
    public static MirrorCreatorStage Active { get; private set; }
    [Tooltip("Key light illuminance (lux) on the characters.")] public float keyLux = 10000f;
    [Tooltip("The dusk sun (the one main light) behind the arch, lux.")] public float sunLux = 18000f;
    [Tooltip("Exposure offset (EV) on top of the key's own exposure: + darker, moodier.")] public float stageMood = 0.5f;
    [Tooltip("Key light: degrees to the left of the camera, and up.")] public float keyYaw = 35f, keyPitch = 38f;
    [Tooltip("Rim spot on the focused character, relative to the key.")] public float rimK = 1.4f;
    [Tooltip("On-camera fill, relative to the key.")] public float fillK = 0.14f;
    [Tooltip("Fog mean free path (m): the haze the far scene fades into.")] public float fogMfp = 260f;   // pass 5: clear air at the line-up, haze only with depth
    [Tooltip("Fog colour multiplier (sky-coloured fog).")] public float fogTint = 0.24f;
    [Tooltip("Characters further than this from the camera are not lit by the stage (m).")] public float actorRange = 30f;
    /// <summary>The sun's travel direction: from behind the arch (+Z), low, a little from the left, towards the camera.</summary>
    // pass 5: low (15 deg) from behind-RIGHT, 40 deg off the view axis (outside the overview frame): a crisp rim on every character's
    // right edge and long diagonal shadows, while the floor only gets a grazing light (the high back sun washed the floor out)
    public static readonly Vector3 SunTravel = new Vector3(-0.62f, -0.26f, -0.74f).normalized;   // ~30 deg high: just above the overview frame (pass 4: the disc / glow was a white blob behind the middle character)
    public static readonly Color SunColor = new Color(1f, 0.93f, 0.85f), KeyColor = new Color(1f, 0.97f, 0.93f), RimColor = new Color(0.86f, 0.92f, 1f),
        FireColor = new Color(1f, 0.83f, 0.64f), EmberColor = new Color(1f, 0.6f, 0.32f, 0.9f), MistColor = new Color(0.62f, 0.68f, 0.78f, 0.06f),
        MoteColor = new Color(1f, 0.98f, 0.94f, 0.55f);

    public bool Lit { get; private set; }
    public Vector3 Focus => focus;
    public int CharactersInView { get; private set; }
    public float FocusDistance { get; private set; }
    public int FireCount => fires.Count;
    public int BannerCount => banners.Count;
    public int AmbientCount => ambient.Count;
    Light key, rim, fill, shaft;
    Vector3 focus, centre, keyDir; float spread; bool haveTarget;
    float lastLog;
    struct Fire { public Light light; public ParticleSystem embers; public float size, phase; }
    readonly List<Fire> fires = new List<Fire>();
    readonly List<ParticleSystem> ambient = new List<ParticleSystem>();
    readonly List<ParticleSystem> flames = new List<ParticleSystem>();
    struct Banner { public Transform t; public float phase; public Quaternion baseRot; }
    readonly List<Banner> banners = new List<Banner>();
    bool noDof, noSway;
#if DF_HDRP
    Volume vol; VolumeProfile prof; Exposure ex; Fog fog; DepthOfField dof; IndirectLightingController ilc;
#endif

    void OnEnable()
    {
        if (MirrorArgs.Has("-dfMirrorNoCreatorStage")) { enabled = false; return; }
        keyLux = MirrorArgs.GetFloat("-dfMirrorCreatorKeyLux", keyLux);
        stageMood = MirrorArgs.GetFloat("-dfMirrorCreatorMood", stageMood);
        noDof = MirrorArgs.Has("-dfMirrorCreatorNoDof"); noSway = MirrorArgs.Has("-dfMirrorCreatorNoSway");
        Active = this;
        key = MakeSpot("DFMirror creator key", KeyColor, 60f, 0.25f, true);
        rim = MakeSpot("DFMirror creator rim", RimColor, 45f, 0.35f, false);
        fill = MakeSpot("DFMirror creator fill", KeyColor, 70f, 0.05f, false);
#if DF_HDRP
        if (MirrorHd.On)
        {
            var go = new GameObject("DFMirror creator volume"); go.transform.SetParent(transform, false);
            vol = go.AddComponent<Volume>(); vol.isGlobal = true; vol.priority = 300; vol.weight = 0;
            prof = ScriptableObject.CreateInstance<VolumeProfile>(); prof.name = "DFMirror creator stage";
            ex = prof.Add<Exposure>(true); ex.mode.Override(ExposureMode.Fixed); ex.compensation.Override(0f);
            fog = prof.Add<Fog>(true); fog.enabled.Override(true); fog.enableVolumetricFog.Override(true);
            fog.anisotropy.Override(0.3f); fog.depthExtent.Override(120f); fog.maxFogDistance.Override(2000f);
            dof = prof.Add<DepthOfField>(true); dof.focusMode.Override(DepthOfFieldMode.Manual); dof.quality.Override(1);
            // contrast: the open sky's ambient would flatten the set; the shadow sides belong to the key, the rim and the fires
            ilc = prof.Add<IndirectLightingController>(true); ilc.indirectDiffuseLightingMultiplier.Override(0.3f); ilc.reflectionLightingMultiplier.Override(0.5f);
            // pass 5: a cinematic vignette - the floor and the corners recede, the line-up in the middle pops
            var vg = prof.Add<Vignette>(true); vg.intensity.Override(0.38f); vg.smoothness.Override(0.55f); vg.roundness.Override(0.85f); vg.center.Override(new Vector2(0.5f, 0.56f));
            vol.sharedProfile = prof;
        }
#endif
        BuildFx();
        Debug.Log($"[DFMirror] creator stage ready: sun {sunLux:F0} lux behind the arch, key {keyLux:F0} lux (mood +{stageMood:F1} EV), rim x{rimK:F1}, fill x{fillK:F2}, fog {fogMfp:F0} m, {fires.Count} fires, {banners.Count} banners, {ambient.Count} ambient emitters");
    }

    void OnDisable()
    {
        if (Active == this) Active = null;
        foreach (var l in new[] { key, rim, fill, shaft }) if (l) Destroy(l.gameObject);
        foreach (var f in fires) { if (f.light) Destroy(f.light.gameObject); if (f.embers) Destroy(f.embers.gameObject); }
        foreach (var p in ambient) if (p) Destroy(p.gameObject);
        foreach (var p in flames) if (p) Destroy(p.gameObject);
        flames.Clear();
        foreach (var b in banners) if (b.t) b.t.localRotation = b.baseRot;
        fires.Clear(); ambient.Clear(); banners.Clear();
#if DF_HDRP
        if (vol) Destroy(vol.gameObject);
        if (prof) Destroy(prof);
#endif
        Lit = false; haveTarget = false;
    }

    Light MakeSpot(string name, Color c, float angle, float volumetric, bool shadows)
    {
        var go = new GameObject(name); go.transform.SetParent(transform, false);
        var l = go.AddComponent<Light>(); l.type = LightType.Spot; l.color = c; l.spotAngle = angle; l.innerSpotAngle = angle * 0.45f;
        l.shadows = shadows ? LightShadows.Soft : LightShadows.None; l.renderMode = LightRenderMode.ForcePixel; l.enabled = false;
#if DF_HDRP
        if (MirrorHd.On)
        {
            var hd = go.GetComponent<HDAdditionalLightData>(); if (!hd) hd = go.AddComponent<HDAdditionalLightData>();
            hd.volumetricDimmer = volumetric; hd.affectsVolumetric = volumetric > 0;
            if (shadows) { hd.shadowNearPlane = 0.3f; hd.SetShadowResolutionOverride(true); hd.SetShadowResolution(1024); }
            l.lightUnit = LightUnit.Candela;
        }
#endif
        return l;
    }

    // ------------------------------------------------------------------ set effects (markers from DFMirrorCreatorSet)
    void BuildFx()
    {
        var set = transform.Find("Creator set");
        if (!set) return;
        var refs = MirrorVisualAssets.Get();
        Material add = refs && refs.particleAdditive ? MirrorFx.Mat(refs.particleAdditive, "dfm creator embers", MirrorFxTextures.Dot, 0.2f, 0.9f) : null;
        Material flame = refs && refs.particleAdditive ? MirrorFx.Mat(refs.particleAdditive, "dfm creator flame", MirrorFxTextures.PuffStretched, 0.15f, 1.6f) : null;
        Material mist = refs && refs.particleAlpha ? MirrorFx.Mat(refs.particleAlpha, "dfm creator mist", MirrorFxTextures.Puff, 2.5f) : null;
        Material mote = refs && refs.particleAlpha ? MirrorFx.Mat(refs.particleAlpha, "dfm creator motes", MirrorFxTextures.Dot, 0.1f, 0.06f) : null;
        int k = 0;
        foreach (var t in set.GetComponentsInChildren<Transform>(true))
        {
            if (t.name == "fire")
            {
                float size = t.lossyScale.x;
                var lg = new GameObject("DFMirror creator fire light"); lg.transform.SetParent(t, false);
                var l = lg.AddComponent<Light>(); l.type = LightType.Point; l.color = FireColor; l.shadows = LightShadows.None; l.range = 10f * size + 3f; l.enabled = false;
#if DF_HDRP
                if (MirrorHd.On) { var hd = lg.GetComponent<HDAdditionalLightData>(); if (!hd) hd = lg.AddComponent<HDAdditionalLightData>(); hd.volumetricDimmer = 0.4f; l.lightUnit = LightUnit.Candela; }
#endif
                fires.Add(new Fire { light = l, embers = add ? Embers(t, add, size) : null, size = size, phase = k++ * 1.37f });
                if (flame) flames.Add(Flame(t, flame, size));
            }
            else if (t.name == "shaft")
            {
                // the sun's shaft through the arch (pass 4): a wide, soft, sun-coloured spot from high behind the arch DOWN onto the
                // floor between the arch and the banner wall - seen from the side as rays in the fog, never shining into the lens
                // (pass 3 aimed it at the line-up: a blown-out white spot behind the middle character's head)
                shaft = MakeSpot("DFMirror creator shaft", SunColor, 30f, 1.6f, false); shaft.transform.SetParent(t, false);
                var tgt = transform.TransformPoint(new Vector3(LineCX + 1.5f, LineFloor, LineCZ + 9f)) - t.position;   // root space = Darkfall coordinates
                shaft.transform.rotation = Quaternion.LookRotation(tgt.normalized, Vector3.up); shaft.range = tgt.magnitude + 10f;
                shaft.innerSpotAngle = 6f;
                shaft.intensity = MirrorHd.On ? sunLux * 0.12f * tgt.sqrMagnitude : 0.3f;
            }
            else if (t.name == "mist" && mist) ambient.Add(Volumetric(t, mist, true));
            else if (t.name == "motes" && mote) ambient.Add(Volumetric(t, mote, false));
            else if (t.name.StartsWith("banner ") && t.TryGetComponent(out MeshFilter mf) && mf.sharedMesh)
            {
                // pass 6: the banner swings as ONE piece about its hanging point (the mesh's top, y = 0). The pass 2-5 per-vertex wave
                // made the cloth's sections (separate vertex strips, normals recalculated per strip) shift and relight independently:
                // the live "three bands" bug. The mesh is no longer copied or touched.
                banners.Add(new Banner { t = t, phase = banners.Count * 0.9f, baseRot = t.localRotation });
            }
        }
    }

    static ParticleSystem NewSystem(Transform parent, string name, Material m, int max)
    {
        var go = new GameObject(name); go.transform.SetParent(parent, false);
        var ps = go.AddComponent<ParticleSystem>(); ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = ps.main; main.simulationSpace = ParticleSystemSimulationSpace.Local; main.maxParticles = max; main.playOnAwake = true; main.loop = true;
        main.scalingMode = ParticleSystemScalingMode.Shape;
        var pr = go.GetComponent<ParticleSystemRenderer>(); pr.sharedMaterial = m; pr.shadowCastingMode = UnityEngine.Rendering.ShadowCastingMode.Off; pr.receiveShadows = false;
        return ps;
    }

    static Gradient Fade(Color end, float a0, float a1)
    {
        var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(end, 1) },
            new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, a0), new GradientAlphaKey(1, a1), new GradientAlphaKey(0, 1) });
        return g;
    }

    // the brazier's fire: soft additive tongues rising from the bowl, bright yellow-white at the base to deep orange, gone in a
    // second (the bowls of Darkfall's braziers carry no flame of their own)
    ParticleSystem Flame(Transform at, Material m, float size)
    {
        var ps = NewSystem(at, "DFMirror creator flame", m, 60);
        var main = ps.main; main.startLifetime = new ParticleSystem.MinMaxCurve(0.45f, 0.85f); main.startSpeed = new ParticleSystem.MinMaxCurve(0.5f, 1.1f);
        main.startSize = new ParticleSystem.MinMaxCurve(0.38f * size, 0.65f * size); main.startRotation = new ParticleSystem.MinMaxCurve(-0.3f, 0.3f);
        main.startColor = new Color(1f, 0.82f, 0.55f, 1f);
        var em = ps.emission; em.rateOverTime = 50f;
        var sh = ps.shape; sh.shapeType = ParticleSystemShapeType.Circle; sh.radius = 0.22f * size; sh.rotation = new Vector3(-90, 0, 0);
        var sz = ps.sizeOverLifetime; sz.enabled = true; sz.size = new ParticleSystem.MinMaxCurve(1f, AnimationCurve.EaseInOut(0, 1f, 1, 0.25f));
        var n = ps.noise; n.enabled = true; n.strength = 0.35f; n.frequency = 1.6f; n.scrollSpeed = 1.2f; n.quality = ParticleSystemNoiseQuality.Low;
        var col = ps.colorOverLifetime; col.enabled = true;
        var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(new Color(1f, 0.95f, 0.8f), 0), new GradientColorKey(new Color(1f, 0.62f, 0.25f), 0.45f), new GradientColorKey(new Color(0.7f, 0.25f, 0.08f), 1) },
            new[] { new GradientAlphaKey(0, 0), new GradientAlphaKey(1, 0.12f), new GradientAlphaKey(0.6f, 0.55f), new GradientAlphaKey(0, 1) });
        col.color = g;
        var pr = ps.GetComponent<ParticleSystemRenderer>(); pr.renderMode = ParticleSystemRenderMode.Billboard; pr.sortingFudge = -2;
        ps.Play();
        return ps;
    }

    ParticleSystem Embers(Transform at, Material m, float size)
    {
        var ps = NewSystem(at, "DFMirror creator embers", m, 80);
        var main = ps.main; main.startLifetime = new ParticleSystem.MinMaxCurve(1.6f, 3.4f); main.startSpeed = new ParticleSystem.MinMaxCurve(0.4f, 1.3f);
        main.startSize = new ParticleSystem.MinMaxCurve(0.02f, 0.05f); main.startColor = EmberColor; main.gravityModifier = -0.05f;
        var em = ps.emission; em.rateOverTime = 16f * size + 4f;
        var sh = ps.shape; sh.shapeType = ParticleSystemShapeType.Cone; sh.angle = 18f; sh.radius = 0.25f; sh.rotation = new Vector3(-90, 0, 0);
        var n = ps.noise; n.enabled = true; n.strength = 0.6f; n.frequency = 0.9f; n.scrollSpeed = 0.5f; n.quality = ParticleSystemNoiseQuality.Low;
        var col = ps.colorOverLifetime; col.enabled = true; col.color = Fade(new Color(1f, 0.55f, 0.35f), 0.12f, 0.6f);
        ps.Play();
        return ps;
    }

    // ground mist (large soft puffs drifting across the floor) or dust motes (tiny dots in the light), in the marker's box
    ParticleSystem Volumetric(Transform at, Material m, bool isMist)
    {
        var ps = NewSystem(at, isMist ? "DFMirror creator mist" : "DFMirror creator motes", m, isMist ? 90 : 400);
        ps.transform.localScale = new Vector3(1f / at.lossyScale.x, 1f / at.lossyScale.y, 1f / at.lossyScale.z);   // particles in metres
        var main = ps.main; main.prewarm = true;
        var sh = ps.shape; sh.shapeType = ParticleSystemShapeType.Box; sh.scale = at.lossyScale;   // the marker's size is the box
        var col = ps.colorOverLifetime; col.enabled = true;
        if (isMist)
        {
            main.startLifetime = new ParticleSystem.MinMaxCurve(14f, 22f); main.startSpeed = 0f;
            main.startSize = new ParticleSystem.MinMaxCurve(3.5f, 7f); main.startColor = MistColor; main.startRotation = new ParticleSystem.MinMaxCurve(0, 6.28f);
            var em = ps.emission; em.rateOverTime = 4.5f;
            var vel = ps.velocityOverLifetime; vel.enabled = true; vel.space = ParticleSystemSimulationSpace.Local;
            vel.x = new ParticleSystem.MinMaxCurve(0.15f, 0.35f); vel.y = new ParticleSystem.MinMaxCurve(-0.01f, 0.02f); vel.z = new ParticleSystem.MinMaxCurve(-0.12f, 0.05f);
            var rot = ps.rotationOverLifetime; rot.enabled = true; rot.z = new ParticleSystem.MinMaxCurve(-0.05f, 0.05f);
            col.color = Fade(Color.white, 0.3f, 0.7f);
        }
        else
        {
            main.startLifetime = new ParticleSystem.MinMaxCurve(8f, 14f); main.startSpeed = new ParticleSystem.MinMaxCurve(0f, 0.04f);
            main.startSize = new ParticleSystem.MinMaxCurve(0.008f, 0.022f); main.startColor = MoteColor;
            var em = ps.emission; em.rateOverTime = 30f;
            var n = ps.noise; n.enabled = true; n.strength = 0.12f; n.frequency = 0.25f; n.scrollSpeed = 0.08f; n.quality = ParticleSystemNoiseQuality.Medium;
            col.color = Fade(Color.white, 0.2f, 0.8f);
        }
        ps.Play();
        return ps;
    }

    // ------------------------------------------------------------------ per frame
    bool StageOn()
    {
        var ws = MirrorWorldStreamer.Instance;
        var r = MirrorReader.Instance;
        return ws && ws.CreatorMode && ws.InCreator != null && r && r.HasFrame && !r.ClientSceneActive;
    }

    void LateUpdate()
    {
        var cam = Camera.main;
        bool on = StageOn() && cam;
        if (on) FindTargets(cam);
        Lit = on;
#if DF_HDRP
        if (vol) vol.weight = on ? 1f : 0f;
#endif
        foreach (var f in fires) if (f.light) f.light.enabled = on;
        if (shaft) shaft.enabled = on;
        if (!on) { foreach (var l in new[] { key, rim, fill }) if (l) l.enabled = false; return; }
        float time = Time.time;
        var up = Vector3.up;
        Vector3 cp = cam.transform.position;
        Vector3 flat = centre - cp; flat.y = 0; if (flat.sqrMagnitude < 1e-4f) flat = cam.transform.forward; flat.y = 0; flat.Normalize();
        // key: from the camera's left and above, over the group
        Vector3 h = Quaternion.AngleAxis(keyYaw, up) * flat;
        keyDir = (h * Mathf.Cos(keyPitch * Mathf.Deg2Rad) + Vector3.down * Mathf.Sin(keyPitch * Mathf.Deg2Rad)).normalized;
        float keyDist = Mathf.Clamp((centre - cp).magnitude * 0.8f + 3f, 4f, 12f);
        Place(key, centre - keyDir * keyDist, centre, keyLux);
        key.spotAngle = Mathf.Clamp(2f * Mathf.Atan2(spread + 2.8f, keyDist) * Mathf.Rad2Deg, 25f, 110f); key.innerSpotAngle = key.spotAngle * 0.5f;
        // rim: behind the focused character as seen from the camera, to the right and above
        Vector3 toF = focus - cp; toF.y = 0; if (toF.sqrMagnitude < 1e-4f) toF = flat; toF.Normalize();
        Vector3 right = Vector3.Cross(up, toF).normalized;
        Place(rim, focus + toF * 2.8f + right * 1.4f + up * 2.4f, focus, keyLux * rimK);
        // fill: from the camera
        Vector3 fillPos = cp + up * 0.4f;
        Place(fill, fillPos, centre, keyLux * fillK);
        fill.spotAngle = Mathf.Clamp(2f * Mathf.Atan2(spread + 2.5f, Mathf.Max(1f, (centre - fillPos).magnitude)) * Mathf.Rad2Deg, 25f, 100f);
        fill.innerSpotAngle = fill.spotAngle * 0.3f;
        // fires: flicker (two noise octaves), a few percent of the key at 3 m
        foreach (var f in fires)
        {
            if (!f.light) continue;
            float fl = 1f + 0.22f * ((Mathf.PerlinNoise(time * 6.1f + f.phase, f.phase) - 0.5f) * 1.5f + (Mathf.PerlinNoise(time * 15f, f.phase + 3f) - 0.5f) * 0.6f);
            float lux3 = keyLux * 0.4f * f.size;   // pass 5: warm pools of light on the floor and the nearest characters
            f.light.intensity = MirrorHd.On ? lux3 * 9f * fl : 1.2f * f.size * fl;
        }
        Wind(time);
        float d = FocusDistance = Vector3.Distance(cp, focus);
#if DF_HDRP
        if (ex != null)
        {
            ex.fixedExposure.Override(Mathf.Log(Mathf.Max(1f, keyLux) / 2.5f, 2f) + stageMood);
            fog.meanFreePath.Override(fogMfp);
            fog.baseHeight.Override(LineFloor - 1f); fog.maximumHeight.Override(LineFloor + 28f);
            fog.tint.Override(new Color(fogTint * 0.9f, fogTint * 0.97f, fogTint * 1.15f));   // a cool dusk haze
            fog.albedo.Override(new Color(0.9f, 0.92f, 0.95f));
            // depth of field: on the line-up only the far vista softens; in a close-up the set behind melts away
            float close = Mathf.InverseLerp(4.5f, 1.6f, d);
            dof.active = !noDof;
            dof.nearFocusStart.Override(0f); dof.nearFocusEnd.Override(close > 0.01f ? Mathf.Max(0.05f, d * 0.25f * close) : 0f);
            float fs = d + Mathf.Lerp(7f, 0.6f, close);
            dof.farFocusStart.Override(fs); dof.farFocusEnd.Override(fs + Mathf.Lerp(45f, 5f, close));
            dof.farMaxBlur = Mathf.Lerp(4f, 8f, close); dof.nearMaxBlur = 4f;
        }
#endif
        // the camera breathes: centimetres and a tenth of a degree (MirrorCamera re-applies the client's pose every frame before
        // this runs, so nothing accumulates)
        if (!noSway)
        {
            float s = Mathf.Lerp(0.6f, 1f, Mathf.InverseLerp(1.5f, 6f, d));
            Vector3 off = cam.transform.right * ((Mathf.PerlinNoise(time * 0.23f, 1.7f) - 0.5f) * 0.03f) + up * ((Mathf.PerlinNoise(4.1f, time * 0.19f) - 0.5f) * 0.02f);
            cam.transform.position += off * s;
            cam.transform.rotation *= Quaternion.Euler((Mathf.PerlinNoise(time * 0.17f, 8.3f) - 0.5f) * 0.25f * s, (Mathf.PerlinNoise(2.9f, time * 0.15f) - 0.5f) * 0.3f * s, 0);
        }
        ApplySun(RenderSettings.sun);   // again after MirrorEnvironment / MirrorHdWeather (volumetric dimmer, any update order)
        if (Time.unscaledTime - lastLog > 10f)
        {
            lastLog = Time.unscaledTime;
            Debug.Log($"[DFMirror] creator stage: {CharactersInView} character(s) in view, focus {focus:F1} at {d:F1} m, group spread {spread:F1} m, key dir {keyDir:F2}");
        }
    }

    void Wind(float time)
    {
        for (int i = 0; i < banners.Count; i++)
        {
            var b = banners[i];
            if (!b.t) continue;
            float gust = 0.6f + 0.4f * Mathf.PerlinNoise(time * 0.21f, b.phase);
            // a slow swing towards / away from the camera plus a slight sideways drift, no twist (the back face would show)
            b.t.localRotation = b.baseRot * Quaternion.Euler(Mathf.Sin(time * 0.62f + b.phase) * 2.2f * gust, 0, Mathf.Sin(time * 0.41f + b.phase * 1.7f) * 0.6f * gust);
        }
    }

    static void Place(Light l, Vector3 pos, Vector3 target, float lux)
    {
        if (!l) return;
        l.transform.position = pos;
        var d = target - pos; if (d.sqrMagnitude < 1e-4f) d = Vector3.down;
        l.transform.rotation = Quaternion.LookRotation(d.normalized, Vector3.up);
        l.range = d.magnitude + 10f;
        l.intensity = MirrorHd.On ? lux * d.sqrMagnitude : Mathf.Clamp(lux / 9000f, 0f, 3f);   // candela = lux at the target x d^2
        l.enabled = true;
    }

    static bool IsCharacter(in MirrorActorState a) => a.Visible && a.Skinned && !a.FirstPersonLayer && !a.PartOfParent
        && a.kind != ActorKind.Item && a.kind != ActorKind.Ship && a.kind != ActorKind.Mount;

    // the characters the camera looks at; the one nearest the view centre = focus. None in view: the line-up's centre.
    void FindTargets(Camera cam)
    {
        var r = MirrorReader.Instance;
        Vector3 cp = cam.transform.position, fw = cam.transform.forward;
        int n = 0; float best = float.MaxValue; Vector3 bestP = Vector3.zero;
        var acts = r.Actors;
        for (int i = 0; i < acts.Count; i++)
        {
            var a = acts[i];
            if (!IsCharacter(a)) continue;
            var p = MirrorOrigin.ToUnity(a.x, a.y, a.z);
            float hk = Mathf.Clamp(a.sy > 0 ? a.sy : 1f, 0.5f, 2f);
            var d = p + Vector3.up * 1.2f * hk - cp;
            float dist = d.magnitude; if (dist > actorRange || dist < 0.05f) continue;
            float ang = Vector3.Angle(fw, d); if (ang > 70f) continue;
            n++;
            float score = ang + dist * 0.5f;
            if (score < best) { best = score; bestP = p + Vector3.up * 1.3f * hk; }
        }
        CharactersInView = n;
        Vector3 c; float spr = 0;
        if (n == 0) { bestP = MirrorOrigin.ToUnity(LineCX, LineFloor + 1.3f, LineCZ); c = bestP; spr = 3f * LineSpacing; }
        else
        {
            Vector3 sum = Vector3.zero; int g = 0;
            for (int i = 0; i < acts.Count; i++)
            {
                var a = acts[i]; if (!IsCharacter(a)) continue;
                var p = MirrorOrigin.ToUnity(a.x, a.y, a.z) + Vector3.up * 1.0f;
                if ((p - bestP).sqrMagnitude > 100f || (p - cp).magnitude > actorRange) continue;
                sum += p; g++;
            }
            c = g > 0 ? sum / g : bestP;
            for (int i = 0; i < acts.Count; i++)
            {
                var a = acts[i]; if (!IsCharacter(a)) continue;
                var p = MirrorOrigin.ToUnity(a.x, a.y, a.z) + Vector3.up; if ((p - bestP).sqrMagnitude > 100f) continue;
                var q = p - c; q.y = 0; spr = Mathf.Max(spr, q.magnitude);
            }
        }
        float k = haveTarget ? 1f - Mathf.Exp(-Time.unscaledDeltaTime * 3f) : 1f;
        focus = Vector3.Lerp(focus, bestP, k); centre = Vector3.Lerp(centre, c, k); spread = Mathf.Lerp(spread, spr, k);
        haveTarget = true;
    }

    /// <summary>MirrorEnvironment, right after its own sun / moon decision: in the creator the one lamp is the dusk sun behind the arch.</summary>
    public static void ApplySun(Light sun)
    {
        var s = Active;
        if (!s || !s.Lit || !sun) return;
        sun.transform.rotation = Quaternion.LookRotation(SunTravel, Vector3.up);
        sun.color = SunColor;
        sun.intensity = MirrorHd.On ? s.sunLux : 1.4f;
        sun.shadowStrength = 0.95f;
        if (sun.shadows == LightShadows.None) sun.shadows = LightShadows.Soft;
#if DF_HDRP
        var hd = sun.GetComponent<HDAdditionalLightData>(); if (hd) hd.volumetricDimmer = 0.8f;   // pass 5: the sun's in-scatter was the milky wash
#endif
    }
}
