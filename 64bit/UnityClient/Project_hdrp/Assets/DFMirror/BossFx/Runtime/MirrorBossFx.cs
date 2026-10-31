// Pirate captain boss effects in the HDRP client (2026-10-31): KriptoFX "Magic Effects Pack v5" #13 / #14 / #15 / #19, played
// from the server's "[pb]" event lines (Research/Notes/PIRATE_BOSS_ABILITIES.md "Client event contract"; Java hand-over:
// DfMirrorBossFx.java -> %TEMP%\DF64BossFx_<client pid>.log -> BossFxChannel). Game-ready prefabs:
// Assets/DFMirror/BossFx/Resources/DFBossFx (made by Editor/DFMirrorBossFxSetup.Build from the copied pack).
//   chains  (fx 13): orange hand fire on the captain during the wind-up; rift cracks open around the captain (`from`), the
//                    chains reach the target and follow him while the server drags him at impact.
//   reaper  (fx 14): violet hand fire; a pulsing danger ring of `radius` at `at` during the wind-up; the reaper rises there and
//                    slashes exactly at impact (his timeline is fitted to the wind-up). boss_fx_reaper_colour = abyssal: teal.
//   drowned (fx 15): hand fire + ghost sound; at each spawn spot the ground cracks and erupts as the crewmen rise (impact).
//   bomb    (fx 19): orange hand fire during the wind-up; the burning ground marker at `at` (the last 2 s before impact); the
//                    fire bomb flies `from` -> `at` on a ballistic arc in `flight` ms; the explosion at impact.
// Damage, knockback and the crewmen are the server's. Self-lit brightness follows MirrorLighting.Current (night gain), effect
// lights are scaled / capped and cast no shadows, camera shake is mild and optional (DFMirrorVisuals.ini boss_fx_*).
using System;
using System.Collections.Generic;
using DFMirror;
using MagicFX5;
using UnityEngine;
using UnityEngine.Rendering;

public sealed class MirrorBossFx : MonoBehaviour
{
    public static MirrorBossFx Instance { get; private set; }
    public BossFxDirector Director { get; private set; }
    BossFxChannel channel;
    readonly List<string> lines = new List<string>();
    float nextLog;

    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void AutoInstall()
    {
        if (!Application.isPlaying || MirrorArgs.Has("-dfMirrorOff") || MirrorArgs.Has("-dfNoBossFx")) return;
        if (GraphicsSettings.currentRenderPipeline == null || !(GraphicsSettings.currentRenderPipeline is UnityEngine.Rendering.HighDefinition.HDRenderPipelineAsset)) return;
        if (!BossFxSettings.On("boss_fx")) { Debug.Log("[DFMirror] boss fx off (boss_fx = 0)"); return; }
        if (Instance) return;
        var go = new GameObject("DFBossFx");
        DontDestroyOnLoad(go);
        go.AddComponent<MirrorBossFx>();
    }

    void Awake()
    {
        Instance = this;
        Director = new BossFxDirector(transform);
        Director.Configure();
        channel = new BossFxChannel(BossFxChannel.DefaultPath());
        Debug.Log("[DFMirror] boss fx ready, channel " + (channel.Path ?? "(no client pid)"));
        MagicFX5_CinemachineImpulseTrigger.Shake = BossFxShake.Add;
        RenderPipelineManager.beginCameraRendering += BossFxShake.Begin;
        RenderPipelineManager.endCameraRendering += BossFxShake.End;
        if (BossFxSettings.On("boss_fx_audio")) InstallListener();
    }

    // ---- sound: the game's audio is native and the Unity player otherwise plays none. One AudioListener (ours, following the
    // main camera) makes the boss effects' 3D sounds audible; every other AudioSource in the player is muted so nothing else
    // becomes audible by accident (Enviro / Gaia / scene sources). AudioListener.volume = boss_fx_volume (the game's own
    // effects volume is not reachable: the native mixer sends its streams straight to the master voice, see DfMusic.java).
    AudioListener listener; float nextAudioScan; int mutedOthers;

    void InstallListener()
    {
        foreach (var l in FindObjectsByType<AudioListener>(FindObjectsInactive.Include, FindObjectsSortMode.None))
            if (l) { l.enabled = false; Debug.Log("[DFMirror] boss fx: disabled the scene's AudioListener on " + l.name); }
        var go = new GameObject("BossFx Listener");
        go.transform.SetParent(transform, false);
        listener = go.AddComponent<AudioListener>();
        AudioListener.volume = Mathf.Clamp01(BossFxSettings.Float("boss_fx_volume"));
        Debug.Log($"[DFMirror] boss fx: audio listener on, volume {AudioListener.volume:F2}");
        GuardAudio();
        UnityEngine.SceneManagement.SceneManager.sceneLoaded += (s, m) => GuardAudio();   // tiles / dungeons: mute at once
    }

    void GuardAudio()
    {
        if (!listener) return;
        foreach (var l in FindObjectsByType<AudioListener>(FindObjectsInactive.Exclude, FindObjectsSortMode.None))
            if (l != listener && l.enabled) l.enabled = false;   // only one listener, ours
        foreach (var a in FindObjectsByType<AudioSource>(FindObjectsInactive.Exclude, FindObjectsSortMode.None))
            if (!a.mute && !a.transform.IsChildOf(transform)) { a.mute = true; if (mutedOthers++ < 20) Debug.Log("[DFMirror] boss fx: muted a non-boss AudioSource on " + a.name); }
    }

    void OnDestroy()
    {
        if (Instance == this) Instance = null;
        MagicFX5_CinemachineImpulseTrigger.Shake = null;
        RenderPipelineManager.beginCameraRendering -= BossFxShake.Begin;
        RenderPipelineManager.endCameraRendering -= BossFxShake.End;
        channel?.Dispose();
        Shader.SetGlobalFloat(BossFxDirector.GainId, 1f);
    }

    void Update()
    {
        double now = Time.unscaledTimeAsDouble;
        lines.Clear();
        channel.Poll(lines, (float)now);
        foreach (var l in lines)
        {
            var e = BossFxEvent.Parse(l);
            if (e != null) Director.Handle(e, now, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        }
        Director.Tick(now);
        if (now > nextLog && Director.EventsHandled > 0)
        {
            nextLog = (float)now + 30;
            Debug.Log("[DFMirror] boss fx: " + Director.Describe());
        }
    }

    void LateUpdate()
    {
        Director.LateTick(Time.unscaledTimeAsDouble);
        if (listener)
        {
            var cam = Camera.main;
            if (cam) listener.transform.SetPositionAndRotation(cam.transform.position, cam.transform.rotation);
            if (Time.unscaledTime >= nextAudioScan) { nextAudioScan = Time.unscaledTime + 1f; GuardAudio(); }
        }
    }
}

/// <summary>DFMirrorVisuals.ini keys of the boss effects (MirrorVisualSettings.Defaults has them; these are the fall-backs).</summary>
public static class BossFxSettings
{
    static readonly Dictionary<string, string> def = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase)
    {
        { "boss_fx", "1" }, { "boss_fx_reaper_colour", "original" }, { "boss_fx_shake", "1" }, { "boss_fx_shake_strength", "1.0" },
        { "boss_fx_day_gain", "1.0" }, { "boss_fx_night_gain", "0.35" }, { "boss_fx_light_day", "1.0" }, { "boss_fx_light_night", "0.02" },
        { "boss_fx_light_max_night", "400" }, { "boss_fx_target_burn", "1" }, { "boss_fx_audio", "1" }, { "boss_fx_volume", "0.6" }, { "boss_fx_max_distance", "320" },
    };
    static string Raw(string k) => MirrorVisualSettings.Str(k, def.TryGetValue(k, out var v) ? v : null);
    public static bool On(string k)
    {
        if (MirrorVisualSettings.AllOff && k == "boss_fx") return true;   // the boss effects are game feedback, not world visuals
        var v = (Raw(k) ?? "0").Trim().ToLowerInvariant();
        return v == "1" || v == "true" || v == "on" || v == "yes";
    }
    public static float Float(string k) => float.TryParse(Raw(k), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var f) ? f : 0f;
    public static string Str(string k) => Raw(k) ?? "";
}

/// <summary>Turns events into effect instances at the right time and place. Plain class (edit-mode tests drive it with a clock).</summary>
public sealed class BossFxDirector
{
    public static readonly int GainId = Shader.PropertyToID("_DFBossFxGain");
    public const string ResDir = "DFBossFx/";
    // prefab-internal moments (seconds after the instance turns on), from the pack's own timeline (Editor dump 2026-10-31)
    public const float ReaperSlashAt = 2.8f;      // Effect14 Root DelayActivation(SlashPortal) / TriggerAllCollisions
    public const float BombMarkerLead = 2.0f;     // Effect19 Explosion -> ShockWave DelayActivation (the ground "accumulation")
    public const float RiseLead = 0.4f;           // drowned: eruption shortly before the crewmen appear
    public const float RiftRootDrop = 1.5f;       // Effect13: the root goes to the captain's feet under `from` (chest height); the
                                                  // rift cracks open where the 5 chains start (sub-emitters of the rope births),
                                                  // 0..4.3 m above and 3-4 m around the root (the pack's layout)

    readonly Transform root;
    public Func<ulong, Vector3, int, BossFxActor> ResolveActor = BossFxActor.Resolve;   // (actor id, near position, kind hint)
    public Func<double, double, double, Vector3> ToUnity = MirrorOrigin.ToUnity;
    public Func<Vector3> CameraPos = () => Camera.main ? Camera.main.transform.position : Vector3.zero;
    public Func<string, GameObject> LoadPrefab = n => Resources.Load<GameObject>(ResDir + n);

    // settings (Configure)
    public bool abyssal, shake, targetBurn, audio = true; public float shakeStrength = 1, dayGain = 1, nightGain = 0.35f, lightDay = 1, lightNight = 0.02f, lightMaxNight = 400, maxDistance = 320;
    public float CurrentGain { get; private set; } = 1;
    public int EventsHandled { get; private set; }
    public int Spawned { get; private set; }
    public string LastEvent { get; private set; } = "-";

    readonly Dictionary<string, Stack<GameObject>> pools = new Dictionary<string, Stack<GameObject>>();
    readonly Dictionary<string, GameObject> prefabs = new Dictionary<string, GameObject>();
    readonly Queue<string> prewarm = new Queue<string>();
    readonly Dictionary<int, Cast> casts = new Dictionary<int, Cast>();
    readonly List<int> finished = new List<int>();
    readonly List<Item> loose = new List<Item>();   // items that outlive their cast record
    readonly Stack<Transform> anchorPool = new Stack<Transform>();

    public BossFxDirector(Transform root) { this.root = root; }

    public void Configure()
    {
        abyssal = BossFxSettings.Str("boss_fx_reaper_colour").Trim().ToLowerInvariant().StartsWith("abyss");
        shake = BossFxSettings.On("boss_fx_shake"); shakeStrength = BossFxSettings.Float("boss_fx_shake_strength");
        dayGain = Mathf.Max(0.01f, BossFxSettings.Float("boss_fx_day_gain")); nightGain = Mathf.Max(0.01f, BossFxSettings.Float("boss_fx_night_gain"));
        lightDay = Mathf.Max(0.0001f, BossFxSettings.Float("boss_fx_light_day")); lightNight = Mathf.Max(0.0001f, BossFxSettings.Float("boss_fx_light_night"));
        lightMaxNight = BossFxSettings.Float("boss_fx_light_max_night"); targetBurn = BossFxSettings.On("boss_fx_target_burn");
        audio = BossFxSettings.On("boss_fx_audio"); maxDistance = BossFxSettings.Float("boss_fx_max_distance");
        BossFxShake.Strength = shake ? shakeStrength : 0;
    }

    public static string[] AllPrefabs => new[] { "BossFx13", "BossFx13_Hand", "BossFx14", "BossFx14_Hand", "BossFx14_Ring", "BossFx14_Abyssal", "BossFx14_Hand_Abyssal", "BossFx14_Ring_Abyssal", "BossFx15_Hand", "BossFx15_Rise", "BossFx19_Bomb", "BossFx19_Ground" };

    // ------------------------------------------------------------------ events
    sealed class Cast
    {
        public int id; public string ability; public double t0, windupT, impactT; public bool cancelled, impacted;
        public ulong caster; public Vector3 casterHint; public ulong target; public Vector3 targetHint;
        public BossFxEvent e; public readonly List<Item> items = new List<Item>(); public readonly List<Sched> pending = new List<Sched>();
    }
    struct Sched { public double at; public Action run; }
    sealed class Item
    {
        public string pool; public GameObject go; public double stopAt = double.MaxValue, releaseAt = double.MaxValue; public bool stopped;
        public Transform follow, extraAnchor; public Action<double> tick;
    }

    /// <summary>One event. now = the local clock (s); nowUnixMs = the wall clock to place the line's receive time on it.</summary>
    public void Handle(BossFxEvent e, double now, long nowUnixMs)
    {
        EventsHandled++; LastEvent = e.name + " " + e.Str("ability", "");
        double t0 = now;
        if (e.receivedUnixMs > 0) t0 = now - Math.Max(0, Math.Min(2000, nowUnixMs - e.receivedUnixMs)) / 1000.0;   // file latency
        switch (e.name)
        {
            case "appear": case "state": case "phase": QueuePrewarm(); break;
            case "cast": OnCast(e, t0, now); break;
            case "impact": { if (casts.TryGetValue(e.Int("id", -1), out var c)) { c.impacted = true; if (c.impactT > now + 0.05) c.impactT = Math.Max(now, c.t0); } break; }
            case "cancel": { if (casts.TryGetValue(e.Int("id", -1), out var c)) Cancel(c, now); break; }
            case "death": case "end": foreach (var c in casts.Values) Cancel(c, now); break;
        }
    }

    void QueuePrewarm() { if (prewarm.Count == 0 && pools.Count == 0) foreach (var n in AllPrefabs) prewarm.Enqueue(n); }

    void OnCast(BossFxEvent e, double t0, double now)
    {
        string ability = e.Str("ability", "");
        int fx = e.Int("fx", 0);
        if (fx == 0) fx = ability == "chains" ? 13 : ability == "reaper" ? 14 : ability == "drowned" ? 15 : ability == "bomb" ? 19 : 0;
        if (fx == 0) return;   // allhands / grog: no effect of this pack
        var c = new Cast { id = e.Int("id", -1), ability = ability, t0 = t0, e = e };
        c.windupT = t0 + Math.Max(0, e.Int("windup", 0)) / 1000.0;
        c.impactT = t0 + Math.Max(0, e.Int("impact", e.Int("windup", 0))) / 1000.0;
        c.caster = e.Guid("caster_actor"); if (c.caster == 0) c.caster = e.Guid("boss_actor");
        c.target = e.Guid("target_actor");
        if (e.Pos("from", out var fx0, out var fy0, out var fz0)) c.casterHint = ToUnity(fx0, fy0, fz0);
        else if (e.Pos("at", out var ax0, out var ay0, out var az0)) c.casterHint = ToUnity(ax0, ay0, az0);
        if (e.Pos("at", out var tx, out var ty, out var tz)) c.targetHint = ToUnity(tx, ty, tz);
        if (maxDistance > 0 && (c.casterHint - CameraPos()).sqrMagnitude > maxDistance * maxDistance && (c.targetHint - CameraPos()).sqrMagnitude > maxDistance * maxDistance) return;
        if (casts.TryGetValue(c.id, out var old)) Cancel(old, now);
        casts[c.id] = c;
        QueuePrewarm();
        switch (fx)
        {
            case 13: PlanChains(c); break;
            case 14: PlanReaper(c); break;
            case 15: PlanDrowned(c); break;
            case 19: PlanBomb(c); break;
        }
        RunDue(c, now);
    }

    // ---- per ability
    void HandFire(Cast c, string pool, double until)
    {
        var hand = Anchor(c.caster, c.casterHint, 1, BossFxActor.Part.Hand);
        var it = Spawn(c, pool, hand.position, Quaternion.identity);
        if (it == null) { ReleaseAnchor(hand); return; }
        it.follow = hand; it.stopAt = until; it.releaseAt = until + 1.4;
    }

    void PlanChains(Cast c)
    {
        HandFire(c, "BossFx13_Hand", c.impactT + 0.25);
        var tgt = Anchor(c.target, c.targetHint, 2, BossFxActor.Part.Chest);
        Vector3 from = c.casterHint;
        var rot = YawTowards(from, tgt.position);
        var it = Spawn(c, "BossFx13", from - Vector3.up * BossFxDirector.RiftRootDrop, rot, go =>
        {
            var s = go.GetComponent<MagicFX5_EffectSettings>();
            if (s) { s.Targets = new[] { tgt }; s.UseSkinMeshImpactEffects = targetBurn; s.UseCameraShakeCinemachine = shake; }
            var ch = go.GetComponentInChildren<MagicFX5_ChainEffect>(true);
            if (ch) { float life = (float)(c.impactT - c.t0) + 1.6f; ch.Duration = life; ch.DestroyTime = life + 0.5f; ch.OverrideStartPositionToChainCenter = true; }
        });
        if (it == null) { ReleaseAnchor(tgt); return; }
        it.stopAt = c.impactT + 1.6; it.releaseAt = c.t0 + 6.5;
        AttachAnchor(it, tgt);   // the chains follow the target anchor (updated in LateTick)
        // the burning particles on the grabbed player's own skinned mesh (particles only, never his materials)
        if (targetBurn)
            Later(c, c.t0 + 0.25, () =>
            {
                var who = ResolveActor(c.target, c.targetHint, 2);
                var hit = it.go ? it.go.GetComponentInChildren<MagicFX5_CollisionImpactEffect>(true) : null;
                if (who.found && who.model && hit && who.model.GetComponentInChildren<SkinnedMeshRenderer>())
                    hit.OnSkinImpactActivated(new MagicFX5_EffectSettings.EffectCollisionHit { Target = who.model, Position = who.position, Normal = Vector3.up });
            });
    }

    void PlanReaper(Cast c)
    {
        string sfx = abyssal ? "_Abyssal" : "";
        HandFire(c, "BossFx14_Hand" + sfx, c.impactT + 0.2);
        Vector3 at = c.targetHint;
        float radius = Mathf.Max(1f, c.e.Float("radius", 15));
        float lead = (float)Math.Max(0.3, c.impactT - c.t0);
        var face = ResolveActor(c.caster, c.casterHint, 1);
        Quaternion rot = face.found ? Quaternion.Euler(0, face.rotation.eulerAngles.y, 0) : YawTowards(CameraPos(), at);
        // the danger ring: a pulse at the full radius every 0.8 s during the wind-up
        var ring = Spawn(c, "BossFx14_Ring" + sfx, at, Quaternion.identity, go => ScaleRing(go.transform, radius));
        if (ring != null)
        {
            double next = c.t0 + 0.8; var r = ring;
            ring.tick = t => { if (t >= next && t < c.impactT - 0.3 && !r.stopped) { next += 0.8; foreach (var ps in r.go.GetComponentsInChildren<ParticleSystem>()) { ps.Stop(true, ParticleSystemStopBehavior.StopEmitting); ps.Play(true); } } };
            ring.stopAt = c.impactT; ring.releaseAt = c.impactT + 1.5;
        }
        var it = Spawn(c, "BossFx14" + sfx, at, rot, go =>
        {
            var s = go.GetComponent<MagicFX5_EffectSettings>(); if (s) { s.Targets = Array.Empty<Transform>(); s.UseCameraShakeCinemachine = shake; }
            // fit the pack's 2.8 s timeline to the server's wind-up: slash exactly at impact
            foreach (var d in go.GetComponentsInChildren<MagicFX5_DelayActivation>(true)) if (d.GameObject && d.GameObject.name == "SlashPortal") d.Delay = lead;
            foreach (var a in go.GetComponentsInChildren<Animator>(true)) a.speed = Mathf.Clamp(BossFxDirector.ReaperSlashAt / lead, 0.5f, 2f);
            foreach (var tr in go.GetComponentsInChildren<Transform>(true)) if (tr.name == "WaveDecal") tr.localScale = tr.localScale * (radius / NativeRingRadius(tr, 15f));
        });
        if (it != null) { it.releaseAt = c.impactT + 3.2; }
    }

    void PlanDrowned(Cast c)
    {
        HandFire(c, "BossFx15_Hand", c.impactT + 0.3);
        var spots = c.e.PosList("at");
        for (int i = 0; i < spots.Count && i < 12; i++)
        {
            var p = ToUnity(spots[i].x, spots[i].y, spots[i].z);
            double when = Math.Max(c.t0, c.impactT - RiseLead + i * 0.12);
            Later(c, when, () =>
            {
                var it = Spawn(c, "BossFx15_Rise", p, Quaternion.Euler(0, UnityEngine.Random.Range(0f, 360f), 0), go => { var s = go.GetComponent<MagicFX5_EffectSettings>(); if (s) s.UseCameraShakeCinemachine = shake; });
                if (it != null) it.releaseAt = when + 5.0;
            });
        }
    }

    void PlanBomb(Cast c)
    {
        HandFire(c, "BossFx13_Hand", c.windupT + 0.1);
        Vector3 at = c.targetHint;
        double groundT = Math.Max(c.t0, c.impactT - BombMarkerLead);
        Later(c, groundT, () =>
        {
            float lead = (float)Math.Max(0.05, c.impactT - groundT);
            var g = Spawn(c, "BossFx19_Ground", at, Quaternion.identity, go =>
            {
                var s = go.GetComponent<MagicFX5_EffectSettings>(); if (s) { s.Targets = Array.Empty<Transform>(); s.UseCameraShakeCinemachine = shake; }
                foreach (var d in go.GetComponentsInChildren<MagicFX5_DelayActivation>(true))
                    if (d.GameObject && d.GameObject.name == "ShockWave") d.Delay = lead;
                    else if (d.GameObject && d.GameObject.name.StartsWith("CinemachineCameraShake")) d.Delay = Mathf.Min(d.Delay, lead);
            });
            if (g != null) g.releaseAt = c.impactT + 7.5;
        });
        float flight = Mathf.Max(0.05f, (float)(c.impactT - c.windupT));
        Later(c, c.windupT, () =>
        {
            var hand = ResolveActor(c.caster, c.casterHint, 1);
            Vector3 p0 = hand.found ? hand.HandPosition() : c.casterHint;
            Vector3 p1 = at;
            // ballistic arc (g = 9.81) through both ends in `flight` s
            const float G = 9.81f;
            var v0 = new Vector3((p1.x - p0.x) / flight, (p1.y - p0.y + 0.5f * G * flight * flight) / flight, (p1.z - p0.z) / flight);
            var b = Spawn(c, "BossFx19_Bomb", p0, Quaternion.LookRotation(new Vector3(v0.x, 0, v0.z).sqrMagnitude > 1e-4f ? new Vector3(v0.x, 0, v0.z) : Vector3.forward));
            if (b == null) return;
            double launch = c.windupT; var bi = b;
            b.tick = t =>
            {
                double end = Math.Min(c.impactT, launch + flight);
                float k = (float)(t - launch);
                if (t >= end || c.impacted && t >= c.impactT) { bi.go.transform.position = p1; if (!bi.stopped) { StopEmit(bi); bi.releaseAt = t + 0.9; } return; }
                var pos = p0 + v0 * k + 0.5f * G * k * k * Vector3.down;
                var vel = v0 + G * k * Vector3.down;
                bi.go.transform.SetPositionAndRotation(pos, Quaternion.LookRotation(vel.sqrMagnitude > 1e-4f ? vel : Vector3.forward));
            };
            b.releaseAt = c.impactT + 2.0;
        });
    }

    // ------------------------------------------------------------------ helpers
    static Quaternion YawTowards(Vector3 a, Vector3 b) { var d = b - a; d.y = 0; return d.sqrMagnitude > 1e-4f ? Quaternion.LookRotation(d) : Quaternion.identity; }

    /// <summary>World radius (m) of a ring particle system at its current scale; fallback when unknown.</summary>
    public static float NativeRingRadius(Transform t, float fallback)
    {
        var ps = t.GetComponent<ParticleSystem>();
        if (!ps) return fallback;
        float r = ps.main.startSize.constantMax * Mathf.Abs(t.lossyScale.x) * 0.5f;
        return r > 0.01f ? r : fallback;
    }

    void ScaleRing(Transform t, float radius)
    {
        foreach (var ps in t.GetComponentsInChildren<ParticleSystem>(true))
        {
            var tr = ps.transform; tr.localScale = Vector3.one;
            float r = NativeRingRadius(tr, radius);
            tr.localScale = Vector3.one * (radius / r);
        }
    }

    void Later(Cast c, double at, Action run) => c.pending.Add(new Sched { at = at, run = run });

    void RunDue(Cast c, double now)
    {
        for (int i = 0; i < c.pending.Count; i++)
            if (c.pending[i].at <= now) { var r = c.pending[i].run; c.pending.RemoveAt(i--); if (!c.cancelled) r(); }
    }

    Item Spawn(Cast c, string pool, Vector3 pos, Quaternion rot, Action<GameObject> setup = null)
    {
        var go = Get(pool);
        if (!go) return null;
        go.transform.SetPositionAndRotation(pos, rot);
        setup?.Invoke(go);
        foreach (var a in go.GetComponentsInChildren<AudioSource>(true)) a.mute = !audio;
        go.SetActive(true);
        foreach (var tr in go.GetComponentsInChildren<TrailRenderer>(true)) { tr.Clear(); tr.emitting = true; }
        Spawned++;
        var it = new Item { pool = pool, go = go };
        if (c != null) c.items.Add(it); else loose.Add(it);
        return it;
    }

    GameObject Get(string pool)
    {
        if (pools.TryGetValue(pool, out var st) && st.Count > 0) { var g = st.Pop(); if (g) return g; }
        if (!prefabs.TryGetValue(pool, out var pf)) { pf = LoadPrefab(pool); prefabs[pool] = pf; if (!pf) Debug.LogWarning("[DFMirror] boss fx: missing prefab " + ResDir + pool); }
        if (!pf) return null;
        var inst = UnityEngine.Object.Instantiate(pf, root);
        inst.SetActive(false);
        inst.name = pool;
        return inst;
    }

    void Release(Item it)
    {
        if (!it.go) return;
        it.go.SetActive(false);
        // instances the pack's scripts parented under the effect (skin fire particles) must not come back with the next use
        for (int i = it.go.transform.childCount - 1; i >= 0; i--)
        {
            var ch = it.go.transform.GetChild(i);
            if (ch.name.EndsWith("(Clone)")) { if (Application.isPlaying) UnityEngine.Object.Destroy(ch.gameObject); else UnityEngine.Object.DestroyImmediate(ch.gameObject); }
        }
        it.go.transform.SetParent(root, false);
        if (!pools.TryGetValue(it.pool, out var st)) pools[it.pool] = st = new Stack<GameObject>();
        st.Push(it.go);
        it.go = null;
        if (it.follow) { ReleaseAnchor(it.follow); it.follow = null; }
        if (it.extraAnchor) { ReleaseAnchor(it.extraAnchor); it.extraAnchor = null; }
    }

    static void StopEmit(Item it)
    {
        it.stopped = true;
        if (!it.go) return;
        foreach (var ps in it.go.GetComponentsInChildren<ParticleSystem>()) ps.Stop(true, ParticleSystemStopBehavior.StopEmitting);
        foreach (var tr in it.go.GetComponentsInChildren<TrailRenderer>()) tr.emitting = false;
    }

    void Cancel(Cast c, double now)
    {
        if (c.cancelled) return;
        c.cancelled = true; c.pending.Clear();
        foreach (var it in c.items) { if (!it.stopped) StopEmit(it); it.releaseAt = Math.Min(it.releaseAt, now + 0.8); it.stopAt = now; }
    }

    // anchors: small transforms that follow an actor (hand / chest) or stay at a position
    Transform Anchor(ulong actor, Vector3 hint, int kind, BossFxActor.Part part)
    {
        var t = anchorPool.Count > 0 ? anchorPool.Pop() : new GameObject("anchor").transform;
        t.SetParent(root, false);
        var a = t.GetComponent<BossFxAnchor>(); if (!a) a = t.gameObject.AddComponent<BossFxAnchor>();
        a.actor = actor; a.hint = hint; a.kind = kind; a.part = part; a.resolve = ResolveActor;
        a.Refresh();
        return t;
    }
    void ReleaseAnchor(Transform t) { if (!t) return; t.GetComponent<BossFxAnchor>().actor = 0; anchorPool.Push(t); }
    static void AttachAnchor(Item it, Transform t) { it.extraAnchor = t; }

    public void Tick(double now)
    {
        // prewarm one prefab per frame (the first instantiate of each costs a few ms)
        if (prewarm.Count > 0)
        {
            var n = prewarm.Dequeue();
            if (!pools.ContainsKey(n)) { var g = Get(n); if (g) { if (!pools.TryGetValue(n, out var st)) pools[n] = st = new Stack<GameObject>(); st.Push(g); } }
        }
        finished.Clear();
        foreach (var kv in casts)
        {
            var c = kv.Value;
            RunDue(c, now);
            for (int i = 0; i < c.items.Count; i++)
            {
                var it = c.items[i];
                if (it.go == null) { c.items.RemoveAt(i--); continue; }
                it.tick?.Invoke(now);
                if (!it.stopped && now >= it.stopAt) StopEmit(it);
                if (now >= it.releaseAt) { Release(it); c.items.RemoveAt(i--); }
            }
            if (c.items.Count == 0 && c.pending.Count == 0 && now > c.impactT) finished.Add(kv.Key);
        }
        foreach (var id in finished) casts.Remove(id);
        // the light / brightness rule: one log-space blend between the night and the day values on the lighting controller's
        // exposure weight (0 night .. 1 day); caves count as night
        float t = Mathf.Clamp01(MirrorLighting.Current.exposureT * (1f - MirrorHd.CaveT));
        CurrentGain = Mathf.Exp(Mathf.Lerp(Mathf.Log(nightGain), Mathf.Log(dayGain), t));
        Shader.SetGlobalFloat(GainId, CurrentGain);
        MagicFX5_Light.GlobalScale = Mathf.Exp(Mathf.Lerp(Mathf.Log(lightNight), Mathf.Log(lightDay), t));
        MagicFX5_Light.MaxIntensity = lightMaxNight > 0 ? Mathf.Lerp(lightMaxNight, 1e7f, t * t) : float.MaxValue;
        MagicFX5_CollisionImpactEffect.AllowSkinMaterial = false;
    }

    public void LateTick(double now)
    {
        foreach (var c in casts.Values)
            foreach (var it in c.items)
            {
                if (it.extraAnchor) it.extraAnchor.GetComponent<BossFxAnchor>().Refresh();
                if (it.follow && it.go) { it.follow.GetComponent<BossFxAnchor>().Refresh(); it.go.transform.position = it.follow.position; }
            }
    }

    public int ActiveCasts => casts.Count;
    public int LiveItems { get { int n = 0; foreach (var c in casts.Values) n += c.items.Count; return n; } }
    public string Describe() => $"events {EventsHandled} (last {LastEvent}), casts {casts.Count}, live {LiveItems}, spawned {Spawned}, gain {CurrentGain:F2}, light x{MagicFX5_Light.GlobalScale:F3} cap {MagicFX5_Light.MaxIntensity:F0}, colour {(abyssal ? "abyssal" : "original")}, shake {(shake ? shakeStrength : 0):F2}";

    /// <summary>Tests: the live instances of a cast (pool name, active).</summary>
    public List<(string pool, GameObject go)> ItemsOf(int castId)
    {
        var l = new List<(string, GameObject)>();
        if (casts.TryGetValue(castId, out var c)) foreach (var it in c.items) if (it.go) l.Add((it.pool, it.go));
        return l;
    }
}

/// <summary>A mirror actor as the effects see it (from MirrorReader's actor table and the actor's drawn model).</summary>
public struct BossFxActor
{
    public enum Part { Root, Hand, Chest }
    public bool found; public Vector3 position; public Quaternion rotation; public Transform model, hand;

    public Vector3 HandPosition()
    {
        if (hand) return hand.position;
        return position + Vector3.up * 1.35f + rotation * new Vector3(0.28f, 0, 0.35f);
    }

    static MirrorReader reader; static Transform actorsRoot;
    static readonly Dictionary<ulong, (Transform model, Transform hand)> models = new Dictionary<ulong, (Transform, Transform)>();

    /// <summary>By actor id (the Java side's *_actor keys); else the nearest NPC (kind 1) / player (kind 2) within 4 m of the hint.</summary>
    public static BossFxActor Resolve(ulong id, Vector3 hint, int kind)
    {
        var r = new BossFxActor { position = hint, rotation = Quaternion.identity };
        if (!reader) reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        if (!reader || reader.Actors == null) return r;
        int best = -1; float bestD = 16f;
        for (int i = 0; i < reader.Actors.Count; i++)
        {
            var a = reader.Actors[i];
            if (a.FirstPersonLayer || a.PartOfParent) continue;
            if (id != 0 && a.id == id) { best = i; break; }
            if (id != 0) continue;
            bool kindOk = kind == 1 ? a.kind == ActorKind.Npc : kind == 2 ? (a.kind == ActorKind.LocalPlayer || a.kind == ActorKind.OtherPlayer) : true;
            if (!kindOk) continue;
            float d = (MirrorOrigin.ToUnity(a.x, a.y, a.z) - hint).sqrMagnitude;
            if (d < bestD) { bestD = d; best = i; }
        }
        if (best < 0 && id != 0) return Resolve(0, hint, kind);
        if (best < 0) return r;
        var s = reader.Actors[best];
        r.found = true;
        r.position = MirrorOrigin.ToUnity(s.x, s.y, s.z);
        var q = new Quaternion(s.qx, s.qy, s.qz, s.qw);
        r.rotation = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w > 1e-6f ? Quaternion.Normalize(q) : Quaternion.identity;
        var m = Model(s.id);
        r.model = m.model; r.hand = m.hand;
        return r;
    }

    static (Transform model, Transform hand) Model(ulong id)
    {
        if (models.TryGetValue(id, out var m) && m.model) return m;
        if (!actorsRoot) { var go = GameObject.Find("Mirror Actors"); actorsRoot = go ? go.transform : null; }
        if (!actorsRoot) return (null, null);
        string prefix = "Actor " + id + " ";
        foreach (Transform ch in actorsRoot)
        {
            if (!ch.name.StartsWith(prefix, StringComparison.Ordinal)) continue;
            Transform hand = null;
            foreach (var t in ch.GetComponentsInChildren<Transform>(true))
            {
                var n = t.name.ToLowerInvariant();
                if (!n.Contains("hand") || n.Contains("finger") || n.Contains("thumb") || n.Contains("index") || n.Contains("pinky")) continue;
                bool right = n.Contains("right") || n.Contains(" r ") || n.Contains("_r") || n.Contains("r_") || n.StartsWith("r ") || n.EndsWith(" r") || n.Contains(".r");
                if (right) { hand = t; break; }
                if (!hand) hand = t;
            }
            m = (ch, hand);
            models[id] = m;
            if (models.Count > 64) models.Clear();
            return m;
        }
        return (null, null);
    }
}

/// <summary>A transform that follows an actor's hand / chest (or stays at its hint when the actor is not drawn).</summary>
public sealed class BossFxAnchor : MonoBehaviour
{
    public ulong actor; public Vector3 hint; public int kind; public BossFxActor.Part part;
    public Func<ulong, Vector3, int, BossFxActor> resolve;
    bool everFound;

    public void Refresh()
    {
        var a = resolve != null ? resolve(actor, everFound ? transform.position : hint, kind) : default;
        if (!a.found) { if (!everFound) transform.position = hint; return; }
        everFound = true;
        switch (part)
        {
            case BossFxActor.Part.Hand: transform.position = a.HandPosition(); break;
            case BossFxActor.Part.Chest: transform.position = a.position + Vector3.up * 1.15f; break;
            default: transform.position = a.position; break;
        }
        transform.rotation = a.rotation;
    }

    void OnDisable() { everFound = false; }
}

/// <summary>Mild PvP-friendly camera shake: a few tenths of a degree, ~0.35 s, full within 10 m, none beyond 45 m. Applied for
/// the main camera's render only (begin/end camera rendering), so the game's camera pose is never changed.</summary>
public static class BossFxShake
{
    public static float Strength = 1f;
    static float amp; static double until; static Vector3 src; static Quaternion saved; static Camera shaken;
    const float MaxDegrees = 0.55f, Duration = 0.35f;

    public static void Add(Vector3 pos, float relative)
    {
        if (Strength <= 0) return;
        var cam = Camera.main; if (!cam) return;
        float d = Vector3.Distance(cam.transform.position, pos);
        float k = Mathf.Clamp01(1f - (d - 10f) / 35f) * Mathf.Clamp(relative, 0, 2) * Strength;
        if (k <= 0.01f) return;
        double now = Time.unscaledTimeAsDouble;
        float left = now < until ? amp * (float)((until - now) / Duration) : 0;
        amp = Mathf.Min(1.5f, Mathf.Max(left, k)); until = now + Duration; src = pos;
    }

    public static void Begin(ScriptableRenderContext ctx, Camera cam)
    {
        shaken = null;
        if (amp <= 0 || cam != Camera.main) return;
        double now = Time.unscaledTimeAsDouble;
        if (now >= until) { amp = 0; return; }
        float left = (float)((until - now) / Duration);
        float a = amp * left * left * MaxDegrees;
        float tt = (float)now * 31f;
        var off = Quaternion.Euler((Mathf.PerlinNoise(tt, 0.3f) - 0.5f) * 2f * a, (Mathf.PerlinNoise(0.7f, tt) - 0.5f) * 2f * a, 0);
        saved = cam.transform.localRotation; shaken = cam;
        cam.transform.localRotation = saved * off;
    }

    public static void End(ScriptableRenderContext ctx, Camera cam)
    {
        if (shaken && cam == shaken) { cam.transform.localRotation = saved; shaken = null; }
    }
}
