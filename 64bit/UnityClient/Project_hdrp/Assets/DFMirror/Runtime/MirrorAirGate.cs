// 2026-11-01 (owner: under water only the normal underwater look - no rain, snow, blizzard, mist, haze, aurora, wisps, embers,
// god rays, shafts, footprints, lightning ...): ONE gate for every air / weather / atmosphere effect of the mirror.
//  - The signal is the client's own (v1.5 waterFlags bit1 CameraUnderwater, MirrorHeader.CameraUnderwater) - the same flag that
//    switches Crest's underwater rendering (MirrorCrestWater) and the flat MirrorUnderwater pass, so the air effects go exactly
//    when the underwater look comes.
//  - Visible: 1 in the air .. 0 under water, eased over FadeSeconds (0.25 s) both ways: no pop at the surface crossing, all of it
//    back on surfacing. MirrorEnvironment.Apply steps it once per frame, before the sky / weather / atmosphere read it.
//  - Emitters multiply their strength by Visible (MirrorFxField.Tick does it for every world-anchored field). Particles already
//    in the air are faded too: renderers registered here get their tint alpha scaled by Visible (a property block, only while
//    fading; none at 1) and are switched off at 0 - re-enabled on surfacing (only the ones this gate switched off).
//  - Never registered: renderers that drive their own property block (aurora ribbons) - they fade through their k instead.
using System.Collections.Generic;
using UnityEngine;

public static class MirrorAirGate
{
    public const float FadeSeconds = 0.25f;
    /// <summary>1 = the camera is in the air (effects on), 0 = under water (effects off); eased over FadeSeconds.</summary>
    public static float Visible { get; private set; } = 1f;
    /// <summary>The raw signal of the last step (the client camera is below the water surface).</summary>
    public static bool Underwater { get; private set; }
    /// <summary>Visible moved this frame (throttled systems such as the haze volumes rescan now instead of in 0.5 s).</summary>
    public static bool Changing { get; private set; }
    public static int Registered => renderers.Count;
    public static int Hidden => hidden.Count;

    static readonly List<Renderer> renderers = new List<Renderer>();
    static readonly HashSet<Renderer> known = new HashSet<Renderer>();
    static readonly HashSet<Renderer> hidden = new HashSet<Renderer>();
    static readonly Dictionary<Material, (int id, Color col)> baseTint = new Dictionary<Material, (int, Color)>();
    static MaterialPropertyBlock mpb;
    static float applied = 1f; static bool dirty;
    static readonly int[] TintIds = { Shader.PropertyToID("_Tint"), Shader.PropertyToID("_TintColor"), Shader.PropertyToID("_BaseColor"), Shader.PropertyToID("_UnlitColor"), Shader.PropertyToID("_Color") };

    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.SubsystemRegistration)]
    static void ResetStatics() { Reset(); }

    /// <summary>Back to "in the air" with nothing registered (play start, tests).</summary>
    public static void Reset()
    {
        foreach (var r in hidden) if (r) r.enabled = true;
        foreach (var r in renderers) if (r) r.SetPropertyBlock(null);
        renderers.Clear(); known.Clear(); hidden.Clear(); baseTint.Clear();
        Visible = 1f; applied = 1f; Underwater = false; Changing = false; dirty = false;
    }

    /// <summary>Fade this renderer with the gate (air effect particles). Safe to call again for the same renderer.</summary>
    public static void Register(Renderer r)
    {
        if (!r || !known.Add(r)) return;
        renderers.Add(r);
        if (applied < 1f) dirty = true;
    }
    /// <summary>Register every renderer under root (a particle prefab instance).</summary>
    public static void RegisterTree(GameObject root)
    {
        if (!root) return;
        foreach (var r in root.GetComponentsInChildren<ParticleSystemRenderer>(true)) Register(r);
    }

    /// <summary>Once per frame (MirrorEnvironment.Apply). underwater = the client's CameraUnderwater flag; snap = no easing
    /// (edit mode captures, tests).</summary>
    public static void Step(bool underwater, float dt, bool snap = false)
    {
        Underwater = underwater;
        float want = underwater ? 0f : 1f, before = Visible;
        Visible = snap ? want : Mathf.MoveTowards(Visible, want, Mathf.Max(0f, dt) / FadeSeconds);
        Changing = Visible != before;
        if (Visible != applied || dirty) Apply();
    }

    /// <summary>Test hook: set the gate value directly.</summary>
    public static void Force(float visible)
    {
        float before = Visible; Visible = Mathf.Clamp01(visible); Underwater = Visible < 0.5f; Changing = Visible != before;
        Apply();
    }

    static void Apply()
    {
        float v = Visible; applied = v; dirty = false;
        if (mpb == null) mpb = new MaterialPropertyBlock();
        for (int i = renderers.Count - 1; i >= 0; i--)
        {
            var r = renderers[i];
            if (!r) { renderers.RemoveAt(i); continue; }
            if (v <= 0.001f)
            {
                if (r.enabled) { r.enabled = false; hidden.Add(r); }
                continue;
            }
            if (hidden.Remove(r)) r.enabled = true;
            if (v >= 0.999f) { r.SetPropertyBlock(null); continue; }
            var m = r.sharedMaterial;
            if (!m) continue;
            if (!baseTint.TryGetValue(m, out var bt))
            {
                bt = (-1, Color.white);
                foreach (var id in TintIds) if (m.HasProperty(id)) { bt = (id, m.GetColor(id)); break; }
                baseTint[m] = bt;
            }
            if (bt.id < 0) continue;
            mpb.Clear();
            var c = bt.col; mpb.SetColor(bt.id, new Color(c.r * v, c.g * v, c.b * v, c.a * v));   // alpha-blended and additive both fade
            r.SetPropertyBlock(mpb);
        }
        known.RemoveWhere(r => !r);
        hidden.RemoveWhere(r => !r);
    }

    public static string Describe() => $"air gate: visible {Visible:F2} (underwater {Underwater}), {renderers.Count} renderers, {hidden.Count} hidden";
}
