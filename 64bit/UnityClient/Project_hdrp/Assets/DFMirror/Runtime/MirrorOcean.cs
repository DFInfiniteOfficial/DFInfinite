// HDRP port 2026-11-01: Project_hdrp never had this component (it came from Project / URP, the modern ocean lived in
// Project_ocean only), so since the WAVES pointer moved to the HDRP player (Build_20261031_0242_hdrp8) Crest drew its own FFT
// sea while the client's physics floated swimmers / ships on the server's wave formula: swimmers looked like swimming above
// (or under) the swells. The MODERN path below (server ocean = modern, v1.6 header) is on by default again; the visual-only
// experiment for normal servers stays off in this project unless -dfOceanVisual is given (normal servers keep today's look).
//
// OCEAN experiment (Project_ocean, 2026-10-28): swimmers and ships ride Crest's real waves - VISUAL ONLY.
//
// Design (see reports\ocean\OCEAN_REPORT.md): gameplay water stays Darkfall's flat level meshes (client physics, server
// liquidAt, ship placement, fall rescue, breath). The client streams flat-plane positions, other clients and the server see the
// same flat-plane positions, so nothing can desync. This component only offsets the mirrored TRANSFORMS that Unity draws:
//  * swimmers (actor extras waterState 2, or 3 near the surface; mounts too): root y += (Crest height - flat level) under them,
//    so the head stays at the visible surface on crests and in troughs; eased in/out at the shore (wading = 0) and never pushed
//    into the sea bed (Unity terrain under the actor);
//  * ships (kind 5): 5 Crest probes over the hull footprint (bow / stern / port / starboard / centre, measured from the hull's
//    renderers), heave + pitch + roll fitted from them, a critically damped spring whose speed falls with hull length (small boats
//    snap to the waves, warships wallow), clamps per size, faded out when the hull is beached / in shallow water;
//  * riders: actors attached to a moved actor (attachParentId, the local mount) and players standing on a deck (inside the hull
//    footprint, deck height band) are carried by the same rigid motion (players stay upright, attached objects tilt with it);
//  * camera: the local player's visual lift is added to the camera (smoothed) and the camera is kept clear of the visible surface
//    (above it unless the client's character is diving / the eye is deep), so a swell crest never half-drowns the view;
//  * underwater: Crest's per-pixel underwater renderer is enabled whenever the eye is near the real surface (or the client says
//    under water), and CameraBelowSurface = eye under the visible wave surface (for fog / rain), not the flat plane;
//  * wave time = UTC seconds modulo the FFT loop period (TimeLoopLength set on every ShapeFFT), so every client with a sane clock
//    sees the same swell phase - the same visual bob for the same flat-plane position (cosmetic, nothing gameplay reads it).
// Crest queries: one owner per tracked object (Crest batches every owner into one compute dispatch + one async readback per frame);
// results lag 1-3 frames, invisible at swell periods of seconds. Cost is measured (OceanStats, logged every 10 s).
// Switches: -dfOceanOff (none of this; Crest water as in the normal build), -dfOceanNoCamera, -dfOceanNoSync, -dfOceanNoHull.
using System.Collections.Generic;
using DFMirror;
using UnityEngine;
using WaveHarmonic.Crest;

[DefaultExecutionOrder(-650)]   // after MirrorCamera (-900), MirrorEnvironment (-800), MirrorActors (-700); before effects (-600)
public class MirrorOcean : MonoBehaviour
{
    public static MirrorOcean Instance { get; private set; }
    public static bool Enabled => !MirrorArgs.Has("-dfOceanOff");
    /// <summary>True while this component drives Crest's underwater switch and the actor offsets.</summary>
    public static bool Active => Instance && Instance.isActiveAndEnabled && MirrorCrestWater.Active && (Instance.modernOn || VisualMode);
    /// <summary>HDRP: the visual-only experiment (Crest's own waves, offsets on normal servers) only with -dfOceanVisual.</summary>
    public static readonly bool VisualMode = MirrorArgs.Has("-dfOceanVisual");
    /// <summary>The eye is below the VISIBLE wave surface (valid while Active).</summary>
    public static bool CameraBelowSurface { get; private set; }
    /// <summary>Crest's underwater renderer should be on (eye near / under the real surface, or the client says under water).</summary>
    public static bool UnderwaterWanted { get; private set; }

    [Header("Swimmers")]
    [Tooltip("Max visual lift / drop of a swimmer (m).")] public float swimMaxUp = 4.5f, swimMaxDown = 4.5f;
    [Tooltip("Seconds to ease a swimmer's wave offset in / out (entering / leaving the water).")] public float swimEase = 0.6f;
    [Tooltip("Low-pass of the swimmer offset (1/s): hides readback steps, keeps the phase (high = tight to the surface).")] public float swimFollow = 14f;
    [Tooltip("Extra visual lift of a swimmer (m) on calm water / added in a full storm, so head and shoulders stay out of the chop (the flat-plane float depth leaves only 0.1-0.6 m of head above the plane).")]
    public float swimHeadroom = 0.12f, swimStormHeadroom = 0.3f;
    /// <summary>The headroom currently added to swimmers (m).</summary>
    public float SwimHeadroomNow => swimHeadroom + swimStormHeadroom * rough;
    float rough;
    [Header("Ships")]
    public float shipMaxHeave = 4f;
    [Tooltip("Max pitch / roll (deg) of a 10 m hull; longer hulls get less (x sqrt(10/L)).")] public float shipMaxPitch = 9f, shipMaxRoll = 12f;
    [Tooltip("Spring frequency (rad/s) of a 10 m hull; longer hulls are slower (x sqrt(10/L)).")] public float shipOmega = 4.5f;
    [Tooltip("Fraction of the spring's lag (2/omega) compensated by leading the wave target by its rate (0 = pure inertia).")] public float shipLead = 0.8f;
    [Tooltip("...but never slower than this (rad/s): a slower hull lagged the storm swell by > 1 m (player run 1, 50 m cog).")] public float shipOmegaMin = 2.6f;
    [Header("Camera")]
    public bool moveCamera = true;
    [Tooltip("Keep the eye this far above the visible surface (m) while not diving.")] public float cameraClearance = 0.45f;
    [Tooltip("...and this far below it while diving.")] public float cameraDiveClearance = 0.35f;
    [Header("Wave time")]
    [Tooltip("FFT loop period (s) and UTC wave clock: all clients see the same swell phase.")] public float waveLoopSeconds = 1200f;
    public bool syncWaveTime = true;
    public bool watertightHulls = true;
    [Tooltip("Log the cost every this many seconds (0 = never).")] public float logEverySeconds = 10f;

    /// <summary>Tests only: water state / attach parent for actors of a writer without v1.5 extras (the fake writer).</summary>
    public static readonly Dictionary<ulong, (int waterState, ulong parent)> TestOverrides = new Dictionary<ulong, (int, ulong)>();

    // ---------------------------------------------------------------------------------------------------------------------------
    sealed class Entry
    {
        public GameObject go; public Transform t;
        public ulong id, parent; public ActorKind kind; public string model;
        public int waterState; public bool hasState;
        public Vector3 basePos; public Quaternion baseRot; public int placedFrame;
        // query
        public int hash; public Vector3[] pts; public float[] hts; public bool gotHeights; public float lastQueryTime;
        // swimmer
        public float weight, dy, emaLevel = float.NaN;
        // ship
        public bool hullMeasured; public Vector3 hullCentreLocal; public Vector3 axisLong, axisSide; public float length, beam, deckTop, keel;
        public float heave, heaveV, pitch, pitchV, roll, rollV, shipWeight;
        public float lastHeaveT = float.NaN, lastPitchT, lastRollT, heaveTV, pitchTV, rollTV;   // target rates (lag compensation)
        public GameObject hullClip;
        public int wakeScan = -1000; public readonly List<(Renderer decal, MeshRenderer foam, Material mat)> wakes = new List<(Renderer, MeshRenderer, Material)>();
        public Vector3 lastBase; public float speed; public bool hasLast;
        // applied this frame (for riders / camera)
        public bool moved, wasMoved; public Vector3 appliedPos; public Quaternion deltaRot = Quaternion.identity; public Vector3 pivot;
    }

    readonly Dictionary<GameObject, Entry> entries = new Dictionary<GameObject, Entry>();
    readonly Dictionary<ulong, Entry> byId = new Dictionary<ulong, Entry>();
    readonly List<GameObject> drop = new List<GameObject>();
    readonly List<Entry> ships = new List<Entry>();
    static int nextHash = 0x0CEA0000;

    // camera
    int camHash; readonly Vector3[] camPt = new Vector3[1]; readonly float[] camHt = new float[1]; bool camGot; float camSurface = float.NaN;
    float camLift, camLiftV, camPush;
    UtcWaveTime waveTime; WaterRenderer timeOn;
    readonly HashSet<ShapeFFT> looped = new HashSet<ShapeFFT>();

    // MODERN OCEAN (2026-10-28): on a server with ocean = modern the client's physics already floats swimmers and ships on the
    // DF Ocean Wave Set v1 (v1.6 header: mode / seed / scale / wave time), so the mirrored poses are NOT offset; instead Crest's
    // sea is driven by the same formula (DFOceanGerstnerInput.shader as an Animated Waves input, phases from the mirrored wave
    // time) and the FFT sea components are switched off, so what Unity draws is what the ships float on.
    DFMirror.DFOceanWaves modernWaves; uint modernSeed; float modernScale = -1; bool modernOn;
    GameObject modernInput; Material modernMat; AnimatedWavesLodInput modernLod;
    readonly float[] modernPhases = new float[DFMirror.DFOceanWaves.Components];
    Vector4[] modernK, modernP; ShapeFFT[] seaFfts;
    public static bool Modern => Instance && Instance.modernOn;
    /// <summary>Wave height (m) above the flat sea at a DARKFALL column now (modern mode only; 0 otherwise).</summary>
    public static float ModernHeight(float x, float z) => Instance && Instance.modernOn && Instance.modernWaves != null ? Instance.modernWaves.HeightAt(Instance.modernPhases, x, z) : 0;

    // stats
    public struct Stats { public int swimmers, ships, riders, queryOwners, queryPoints; public double msAvg, msMax; public int frames; }
    public static Stats OceanStats;
    double msSum, msMax; int msFrames; float nextLog;
    readonly System.Diagnostics.Stopwatch sw = new System.Diagnostics.Stopwatch();

    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void Init()
    {
        if (!Enabled || MirrorArgs.Has("-dfMirrorOff")) return;
        var r = FindFirstObjectByType<MirrorReader>();
        if (r && !r.GetComponent<MirrorOcean>()) r.gameObject.AddComponent<MirrorOcean>();
    }

    void OnEnable()
    {
        Instance = this;
        MirrorActors.ActorPlaced += OnPlaced;
        moveCamera &= !MirrorArgs.Has("-dfOceanNoCamera");
        syncWaveTime &= !MirrorArgs.Has("-dfOceanNoSync");
        watertightHulls &= !MirrorArgs.Has("-dfOceanNoHull");
        camHash = nextHash++;
        Debug.Log($"[DFMirror] OCEAN on: modern ocean = Crest drawn from the server wave formula; visual-only mode {VisualMode}, camera {moveCamera}, UTC wave clock {syncWaveTime}, hulls {watertightHulls}");
    }

    void OnDisable()
    {
        MirrorActors.ActorPlaced -= OnPlaced;
        if (Instance == this) Instance = null;
        foreach (var e in entries.Values) if (e.hullClip) Destroy(e.hullClip);
        entries.Clear(); byId.Clear();
        if (timeOn && waveTime != null) { try { timeOn.TimeProviders.Pop(waveTime); } catch { } timeOn = null; }
    }

    /// <summary>MirrorActors hook: the raw mirrored pose was just written to this actor's transform.</summary>
    void OnPlaced(GameObject go, in MirrorActorState a)
    {
        if (a.FirstPersonLayer) return;
        if (!entries.TryGetValue(go, out var e)) { e = new Entry { go = go, t = go.transform, hash = nextHash++ }; entries[go] = e; }
        if (e.id != a.id || e.model != a.modelName) { ResetEntry(e); e.id = a.id; e.model = a.modelName; }
        e.kind = a.kind;
        e.basePos = e.t.position; e.baseRot = e.t.rotation; e.placedFrame = Time.frameCount;
        e.hasState = a.hasExtras; e.waterState = a.hasExtras ? a.waterState : -1; e.parent = a.hasExtras ? a.attachParentId : 0;
        if (!a.hasExtras && TestOverrides.TryGetValue(a.id, out var o)) { e.hasState = true; e.waterState = o.waterState; e.parent = o.parent; }
        if (a.hasExtras && e.waterState < 0 && (a.extraFlags & MirrorProtocol.ActorExtraSwimming) != 0) e.waterState = (a.extraFlags & MirrorProtocol.ActorExtraSubmerged) != 0 ? 3 : 2;
    }

    static void ResetEntry(Entry e)
    {
        e.weight = 0; e.dy = 0; e.emaLevel = float.NaN; e.gotHeights = false; e.hullMeasured = false;
        e.heave = e.heaveV = e.pitch = e.pitchV = e.roll = e.rollV = 0; e.shipWeight = 0;
        e.lastHeaveT = float.NaN; e.heaveTV = e.pitchTV = e.rollTV = 0;
        if (e.hullClip) { Destroy(e.hullClip); e.hullClip = null; }
        foreach (var w in e.wakes) { if (w.foam) Destroy(w.foam.gameObject); if (w.mat) Destroy(w.mat); }
        e.wakes.Clear(); e.wakeScan = -1000; e.hasLast = false; e.speed = 0;
    }

    // ---------------------------------------------------------------------------------------------------------------------------
    void Update()
    {
        sw.Restart();
        var r = MirrorReader.Instance;
        var water = MirrorCrestWater.Water;
        bool live = r && r.HasFrame && r.Current.InWorld && !r.ClientSceneActive && MirrorCrestWater.Active && water;
        if (!live) { CameraBelowSurface = r && r.HasFrame && r.Current.CameraUnderwater; UnderwaterWanted = CameraBelowSurface; return; }
        var h = r.Current;
        if (syncWaveTime) SyncTime(water);
        var provider = water.CollisionProvider;
        float flatSea = MirrorOrigin.ToUnity(0, DFWaterWeather.SeaLevel, 0).y;
        float dt = Mathf.Clamp(Time.deltaTime, 1e-4f, 0.1f);
        float now = Time.unscaledTime;
        rough += (Mathf.Clamp01(Mathf.Max(h.storm, 0.6f * h.rain)) - rough) * (1 - Mathf.Exp(-dt / 3f));   // eases like the weather (2.5 s)

        // drop entries whose actor is gone / hidden (MirrorActors hides at once, releases after its grace period)
        drop.Clear();
        foreach (var kv in entries) if (!kv.Key || !kv.Key.activeInHierarchy || Time.frameCount - kv.Value.placedFrame > 600) drop.Add(kv.Key);
        foreach (var g in drop) { var e = entries[g]; ResetEntry(e); entries.Remove(g); }
        byId.Clear(); ships.Clear();
        foreach (var e in entries.Values) { e.wasMoved = e.moved && e.placedFrame != Time.frameCount; e.moved = false; e.deltaRot = Quaternion.identity; e.pivot = e.basePos; e.appliedPos = e.basePos; byId[e.id] = e; if (e.kind == ActorKind.Ship) ships.Add(e); }

        // MODERN OCEAN: the server's wave set replaces the visual-only experiment below
        {
            bool modern = h.OceanModern;
            if (modern != modernOn || (modern && h.oceanSeed != modernSeed)) SwitchModern(modern, h, water);
            else if (modern && h.oceanScale != modernScale) RescaleModern(h);   // [storm swells] the server's sea-state ramp: same seed, new scale quantum
            if (modernOn) { ModernFrame(h, flatSea, dt, now); return; }
        }
        if (!VisualMode)
        {
            // HDRP default on a normal server: nothing offset (flat-water gameplay drawn as mirrored), the client's own underwater flag
            foreach (var e in entries.Values) if (e.wasMoved) Restore(e);
            CameraBelowSurface = h.CameraUnderwater; UnderwaterWanted = CameraBelowSurface; return;
        }

        int swimmers = 0, nShips = 0, riders = 0, owners = 0, points = 0;
        // 1. ships
        foreach (var e in ships)
        {
            if (!e.hullMeasured) MeasureHull(e);
            if (!e.hullMeasured) { Restore(e); continue; }
            float level = LevelFor(e, flatSea, e.basePos.y, ship: true);
            // footprint probes in the (un-tilted) yaw frame of the base pose
            var fwd = e.baseRot * e.axisLong; fwd.y = 0; fwd = fwd.sqrMagnitude > 1e-6f ? fwd.normalized : Vector3.forward;
            var side = Vector3.Cross(Vector3.up, fwd);
            var c = e.basePos + e.baseRot * e.hullCentreLocal; c.y = level;
            float aL = 0.4f * e.length, aB = 0.4f * e.beam;
            if (e.pts == null || e.pts.Length != 5) { e.pts = new Vector3[5]; e.hts = new float[5]; }
            e.pts[0] = c; e.pts[1] = c + fwd * aL; e.pts[2] = c - fwd * aL; e.pts[3] = c - side * aB; e.pts[4] = c + side * aB;
            int st = provider.Query(e.hash, Mathf.Clamp(e.beam * 0.25f, 0.5f, 6f), e.pts, e.hts, null, null);
            owners++; points += 5;
            if ((st & 1) == 0) e.gotHeights = true;
            // fade: beached / shallow / the physics says dry or wading
            float depth = level - TerrainY(c, level - 50f);
            float wTarget = Smooth01((depth - 0.8f) / 2.5f);
            if (e.hasState && e.waterState >= 0 && e.waterState < 2 && e.waterState != -1) wTarget *= e.waterState == 1 ? 0.5f : 0f;
            if (Mathf.Abs(e.basePos.y - level) > 6f) wTarget = 0;   // a hull far off its water level (lifted, spawning, sinking)
            e.shipWeight = Mathf.MoveTowards(e.shipWeight, e.gotHeights ? wTarget : 0, dt / 1.5f);
            float k = Mathf.Sqrt(10f / Mathf.Max(4f, e.length));
            float heaveT = 0, pitchT = 0, rollT = 0;
            if (e.gotHeights)
            {
                float mean = 0.4f * e.hts[0] + 0.15f * (e.hts[1] + e.hts[2] + e.hts[3] + e.hts[4]);
                heaveT = Mathf.Clamp(mean - level, -shipMaxHeave, shipMaxHeave);
                pitchT = Mathf.Clamp(Mathf.Atan2(e.hts[1] - e.hts[2], 2 * aL) * Mathf.Rad2Deg, -shipMaxPitch * k, shipMaxPitch * k);   // bow up = +
                rollT = Mathf.Clamp(Mathf.Atan2(e.hts[3] - e.hts[4], 2 * aB) * Mathf.Rad2Deg, -shipMaxRoll * k, shipMaxRoll * k);      // port up = +
            }
            float w = Mathf.Max(shipOmegaMin, shipOmega * k);
            // a critically damped spring trails a ramp by 2/omega seconds: lead the target by its (smoothed) rate for most of
            // that, so the hull keeps the swell's phase (player run 2: a 50 m cog hung 1.4 m over a storm trough) while the
            // spring still removes the chop and the readback steps
            if (float.IsNaN(e.lastHeaveT)) { e.lastHeaveT = heaveT; e.lastPitchT = pitchT; e.lastRollT = rollT; }
            float a = 1 - Mathf.Exp(-dt * 4f);
            e.heaveTV += ((heaveT - e.lastHeaveT) / dt - e.heaveTV) * a; e.pitchTV += ((pitchT - e.lastPitchT) / dt - e.pitchTV) * a; e.rollTV += ((rollT - e.lastRollT) / dt - e.rollTV) * a;
            e.lastHeaveT = heaveT; e.lastPitchT = pitchT; e.lastRollT = rollT;
            float lead = shipLead * 2f / w;
            Spring(ref e.heave, ref e.heaveV, Mathf.Clamp(heaveT + Mathf.Clamp(e.heaveTV, -4f, 4f) * lead, -shipMaxHeave, shipMaxHeave) * e.shipWeight, w, dt);
            Spring(ref e.pitch, ref e.pitchV, Mathf.Clamp(pitchT + Mathf.Clamp(e.pitchTV, -20f, 20f) * lead, -shipMaxPitch * k, shipMaxPitch * k) * e.shipWeight, w * 1.1f, dt);
            Spring(ref e.roll, ref e.rollV, Mathf.Clamp(rollT + Mathf.Clamp(e.rollTV, -20f, 20f) * lead, -shipMaxRoll * k, shipMaxRoll * k) * e.shipWeight, w * 0.9f, dt);
            // apply: rotate about the hull centre at the waterline, then heave
            var pivot = c; pivot.y = e.basePos.y;
            var dq = Quaternion.AngleAxis(-e.pitch, side) * Quaternion.AngleAxis(-e.roll, fwd);   // Unity: +angle about right tips the probe-1 end down, +angle about forward lifts starboard
            e.deltaRot = dq; e.pivot = pivot;
            var pos = pivot + dq * (e.basePos - pivot) + Vector3.up * e.heave;
            e.t.SetPositionAndRotation(pos, dq * e.baseRot);
            e.appliedPos = pos; e.moved = true;
            if (watertightHulls) UpdateHull(e);
            UpdateWake(e, dt);
            nShips++;
        }

        // 2. swimmers (players, NPCs, swimming mounts)
        foreach (var e in entries.Values)
        {
            if (e.kind == ActorKind.Ship || e.kind == ActorKind.Item || e.kind == ActorKind.Unknown) continue;
            bool swim = e.hasState && e.waterState >= 2;
            float level = LevelFor(e, flatSea, e.basePos.y + 1.5f, ship: false);
            bool nearSea = !float.IsNaN(level);
            if (!swim && e.weight <= 0 && e.dy == 0) { if (e.pts != null) e.gotHeights = false; continue; }
            if (e.pts == null || e.pts.Length != 1) { e.pts = new Vector3[1]; e.hts = new float[1]; }
            e.pts[0] = new Vector3(e.basePos.x, level, e.basePos.z);
            int st = provider.Query(e.hash, 0f, e.pts, e.hts, null, null);
            owners++; points++;
            if ((st & 1) == 0) e.gotHeights = true;
            float target = 0;
            if (swim && e.gotHeights && nearSea)
            {
                // divers: full offset just under the surface, none 3 m further down (a deep diver is under every trough)
                float below = level - 1.5f - e.basePos.y;
                target = e.waterState >= 3 ? 1f - Smooth01(below / 3f) : 1f;
            }
            e.weight = Mathf.MoveTowards(e.weight, target, dt / Mathf.Max(0.05f, swimEase));
            float want = e.gotHeights ? Mathf.Clamp(e.hts[0] - level + SwimHeadroomNow, -swimMaxDown, swimMaxUp) * e.weight : 0;
            e.dy += (want - e.dy) * (1 - Mathf.Exp(-swimFollow * dt));
            if (Mathf.Abs(e.dy) < 1e-4f && e.weight <= 0) e.dy = 0;
            var p = e.basePos; p.y += e.dy;
            if (e.dy < 0) { float g = TerrainY(p, float.NegativeInfinity); if (p.y < g) p.y = Mathf.Min(e.basePos.y, g); }   // never into the sea bed
            e.t.position = p; e.appliedPos = p; e.moved = e.dy != 0;
            if (e.dy != 0) swimmers++;
        }

        // 3. riders: attached to a moved actor, the local character on its mount, players standing on a deck
        ulong localId = h.localCharacterId, localMount = h.localMountId;
        for (int pass = 0; pass < 2; pass++)
            foreach (var e in entries.Values)
            {
                if (e.moved || e.kind == ActorKind.Ship) continue;
                Entry host = null;
                if (e.parent != 0 && byId.TryGetValue(e.parent, out var par) && par.moved) host = par;
                else if (localMount != 0 && e.id == localId && byId.TryGetValue(localMount, out var mnt) && mnt.moved) host = mnt;
                else if (pass == 0 && e.kind != ActorKind.Item && !(e.hasState && e.waterState >= 2)) host = DeckUnder(e);
                if (host == null) continue;
                var hp = host.pivot + host.deltaRot * (e.basePos - host.pivot) + (host.appliedPos - (host.pivot + host.deltaRot * (host.basePos - host.pivot)));
                if (e.kind == ActorKind.Item) e.t.SetPositionAndRotation(hp, host.deltaRot * e.baseRot);   // cannons, flags: rigid with the hull
                else e.t.position = hp;                                                                   // people stay upright
                e.appliedPos = hp; e.deltaRot = host.deltaRot; e.pivot = host.pivot; e.moved = true; riders++;
            }

        // entries offset last frame but not this one (left the water / the deck, no new mirror frame since): back to the raw pose
        foreach (var e in entries.Values) if (e.wasMoved && !e.moved) Restore(e);

        // 4. camera
        UpdateCamera(h, provider, flatSea, dt, localId, ref owners, ref points);

        sw.Stop();
        double ms = sw.Elapsed.TotalMilliseconds; msSum += ms; msFrames++; if (ms > msMax) msMax = ms;
        OceanStats.swimmers = swimmers; OceanStats.ships = nShips; OceanStats.riders = riders; OceanStats.queryOwners = owners; OceanStats.queryPoints = points;
        if (logEverySeconds > 0 && now >= nextLog)
        {
            if (msFrames > 0) { OceanStats.msAvg = msSum / msFrames; OceanStats.msMax = msMax; OceanStats.frames = msFrames; }
            if (nextLog > 0 && (nShips > 0 || swimmers > 0 || riders > 0))
                Debug.Log($"[DFMirror] OCEAN perf: {OceanStats.msAvg:F3} ms/frame avg, {OceanStats.msMax:F3} max over {msFrames} frames; swimmers {swimmers}, ships {nShips}, riders {riders}, " +
                          $"Crest query owners {owners} / points {points}, camera lift {camLift:F2} push {camPush:F2}, eye under surface {CameraBelowSurface}, underwater fx {UnderwaterWanted}");
            msSum = 0; msMax = 0; msFrames = 0; nextLog = now + logEverySeconds;
        }
    }

    void UpdateCamera(in MirrorHeader h, ICollisionProvider provider, float flatSea, float dt, ulong localId, ref int owners, ref int points)
    {
        var cam = Camera.main; if (!cam) return;
        var t = cam.transform;
        var basePos = t.position;   // MirrorCamera wrote the client's eye this frame
        // lift of the local character (swimming, on a deck, on a swimming mount)
        float lift = 0;
        Entry local = null;
        if (localId != 0) byId.TryGetValue(localId, out local);
        if (local == null) foreach (var e in entries.Values) if (e.kind == ActorKind.LocalPlayer) { local = e; break; }
        if (local != null && local.moved) lift = local.appliedPos.y - local.basePos.y;
        // first person: the eye IS the character - follow tightly; third person: a little softer
        float w = h.FirstPerson ? 30f : 9f;
        Spring(ref camLift, ref camLiftV, moveCamera ? lift : 0, w, dt);
        var p = basePos; p.y += camLift;

        camPt[0] = new Vector3(p.x, flatSea, p.z);
        int st = provider.Query(camHash, 0f, camPt, camHt, null, null);
        owners++; points++;
        if ((st & 1) == 0) camGot = true;
        camSurface = camGot ? camHt[0] : float.NaN;
        bool seaNear = camGot && Mathf.Abs(basePos.y - flatSea) < 8f && TerrainY(p, flatSea - 50f) < flatSea - 0.15f;
        bool diving = (h.waterFlags & MirrorProtocol.WaterLocalSubmerged) != 0 || basePos.y < flatSea - 3f;
        float push = 0;
        if (moveCamera && seaNear)
        {
            if (!diving && p.y < camSurface + cameraClearance) push = camSurface + cameraClearance - p.y;
            else if (diving && p.y > camSurface - cameraDiveClearance) push = camSurface - cameraDiveClearance - p.y;
        }
        // ease the push so a wave rolling past lifts the view smoothly (fast up, slower down)
        float rate = push > camPush ? 16f : 5f;
        camPush += (push - camPush) * (1 - Mathf.Exp(-rate * dt));
        if (!seaNear && Mathf.Abs(camPush) < 0.01f) camPush = 0;
        p.y += camPush;
        if (moveCamera) t.position = p;
        bool below = camGot && seaNear ? p.y < camSurface : h.CameraUnderwater;
        CameraBelowSurface = below;
        // Crest's underwater renderer only while the eye is (about to be) under the visible surface: enabled above water in a
        // storm trough it drew the surface's underside over the whole view (run1 storm_swimmer_2); the camera guard keeps the
        // eye >= cameraClearance above / cameraDiveClearance below, so this switches only on real dives
        UnderwaterWanted = camGot && seaNear ? p.y < camSurface + 0.1f : h.CameraUnderwater;
    }

    // ---------------------------------------------------------------------------------------------------------------------------
    /// <summary>The flat water level the actor's gameplay pose refers to: the sea (214.8376) when near it, else a slow running
    /// mean of Crest's own height there (lakes / rivers: Crest's level = Darkfall's mesh). NaN for swimmers far from any water.</summary>
    float LevelFor(Entry e, float flatSea, float surfaceGuess, bool ship)
    {
        if (Mathf.Abs(surfaceGuess - flatSea) < (ship ? 6f : 3f)) return flatSea;
        if (e.gotHeights && e.hts != null && e.hts.Length > 0)
        {
            float hNow = e.hts[0];
            e.emaLevel = float.IsNaN(e.emaLevel) ? hNow : e.emaLevel + (hNow - e.emaLevel) * Mathf.Clamp01(Time.deltaTime / 8f);
            return e.emaLevel;
        }
        return surfaceGuess;
    }

    /// <summary>Hull footprint from the ship's renderers (axis-aligned in the hull's own frame): long axis, beam, deck, keel.</summary>
    void MeasureHull(Entry e)
    {
        var rs = e.go.GetComponentsInChildren<Renderer>(false);
        if (rs.Length == 0) return;
        bool any = false; Bounds b = default;
        var inv = Matrix4x4.TRS(e.t.position, e.t.rotation, Vector3.one).inverse;   // unscaled hull frame (metres)
        foreach (var rr in rs)
        {
            if (!rr.enabled || rr is ParticleSystemRenderer) continue;
            string n = rr.name.ToLowerInvariant();
            if (!n.StartsWith("part ")) continue;                          // only the real part meshes (never a loading placeholder)
            if (n.Contains("_water_") || n.Contains("sail")) continue;    // wake decals and sails are not the hull
            var lb = rr.localBounds; var m = inv * rr.localToWorldMatrix;
            for (int c = 0; c < 8; c++)
            {
                var v = m.MultiplyPoint3x4(lb.center + Vector3.Scale(lb.extents, new Vector3((c & 1) == 0 ? -1 : 1, (c & 2) == 0 ? -1 : 1, (c & 4) == 0 ? -1 : 1)));
                if (!any) { b = new Bounds(v, Vector3.zero); any = true; } else b.Encapsulate(v);
            }
        }
        if (!any || b.size.x < 0.5f || b.size.z < 0.5f) return;
        bool alongZ = b.size.z >= b.size.x;
        e.axisLong = alongZ ? Vector3.forward : Vector3.right; e.axisSide = alongZ ? Vector3.right : Vector3.forward;
        e.length = alongZ ? b.size.z : b.size.x; e.beam = alongZ ? b.size.x : b.size.z;
        e.hullCentreLocal = new Vector3(b.center.x, 0, b.center.z);
        e.deckTop = b.max.y; e.keel = b.min.y;
        e.hullMeasured = true;
        Debug.Log($"[DFMirror] OCEAN hull {e.model}: length {e.length:F1} m, beam {e.beam:F1} m, keel {e.keel:F1} .. top {e.deckTop:F1} m (hull frame), long axis {(alongZ ? "Z" : "X")}");
    }

    /// <summary>A ship whose deck footprint contains this actor (feet within the deck height band).</summary>
    Entry DeckUnder(Entry e)
    {
        foreach (var s in ships)
        {
            if (!s.moved || !s.hullMeasured) continue;
            var local = Quaternion.Inverse(s.baseRot) * (e.basePos - s.basePos) - s.hullCentreLocal;
            float along = Vector3.Dot(local, s.axisLong), across = Vector3.Dot(local, s.axisSide);
            if (Mathf.Abs(along) > s.length * 0.5f || Mathf.Abs(across) > s.beam * 0.5f) continue;
            if (local.y < s.keel - 0.5f || local.y > s.deckTop + 1.0f) continue;
            return s;
        }
        return null;
    }

    /// <summary>Crest WatertightHull (clip mode): a convex prism of the hull footprint at the waterline, carried with the visual
    /// hull, so the sea does not show inside the boat on a crest.</summary>
    void UpdateHull(Entry e)
    {
        if (!e.hullClip)
        {
            var mesh = HullPrism(e.length * 0.86f, e.beam * 0.78f, Mathf.Max(0.3f, -e.keel + 0.2f), 0.6f + Mathf.Max(0, Mathf.Min(e.deckTop, 6f)));
            e.hullClip = new GameObject($"Ocean hull clip {e.model}");
            e.hullClip.transform.SetParent(transform, false);
            e.hullClip.SetActive(false);
            var hull = e.hullClip.AddComponent<WatertightHull>();
            hull.Mesh = mesh; hull.Mode = WatertightHullMode.Clip;
            e.hullClip.SetActive(true);
        }
        var rot = e.deltaRot * e.baseRot;
        var centre = e.appliedPos + rot * e.hullCentreLocal;
        var look = rot * e.axisLong;
        e.hullClip.transform.SetPositionAndRotation(centre, Quaternion.LookRotation(look, rot * Vector3.up));
        bool on = e.shipWeight > 0.05f;
        if (e.hullClip.activeSelf != on) e.hullClip.SetActive(on);
    }

    /// <summary>The hull's flat wake decals (*_water_back / *_water_sides: SFWaterVesselInfo water FX at the gameplay plane) show
    /// as pale flat sheets on Crest's waves (run1): hidden, and their meshes + textures become Crest FOAM inputs instead, so the
    /// wake is foam ON the moving surface. Foam strength follows the hull's speed (none at rest).</summary>
    void UpdateWake(Entry e, float dt)
    {
        // speed from the raw mirrored positions (the client streams the helm's simulation)
        if (e.hasLast) { var d = e.basePos - e.lastBase; d.y = 0; float v = d.magnitude / dt; if (v < 60f) e.speed += (v - e.speed) * (1 - Mathf.Exp(-dt * 1.5f)); }
        e.lastBase = e.basePos; e.hasLast = true;
        if (Time.frameCount - e.wakeScan >= 120)
        {
            e.wakeScan = Time.frameCount;
            foreach (var rr in e.go.GetComponentsInChildren<Renderer>(true))
            {
                if (!rr || !rr.name.StartsWith("part ") || !rr.name.ToLowerInvariant().Contains("_water_")) continue;
                if (rr.enabled) rr.enabled = false;   // re-applied after a part rebuild
                bool known = false; foreach (var w in e.wakes) if (w.decal == rr) { known = true; break; }
                if (known || !WakeFoamMaterial) continue;
                var mf = rr.GetComponent<MeshFilter>(); if (!mf || !mf.sharedMesh) continue;
                var go = new GameObject("Ocean wake foam"); go.transform.SetParent(rr.transform, false);
                go.SetActive(false);
                go.AddComponent<MeshFilter>().sharedMesh = mf.sharedMesh;
                var mr = go.AddComponent<MeshRenderer>();
                var m = new Material(WakeFoamMaterial) { name = "Ocean wake foam " + rr.name };
                var tex = rr.sharedMaterial ? rr.sharedMaterial.mainTexture : null;
                if (tex) m.SetTexture("_Crest_Texture", tex);
                mr.sharedMaterial = m;
                var fi = go.AddComponent<FoamLodInput>();
                SetRenderer(fi, mr);
                e.wakes.Add((rr, mr, m));   // activated below while the hull is moving
            }
        }
        // a hull speed the decals were made for (~ a few m/s) gives full foam
        float strength = Mathf.Clamp01((e.speed - 0.5f) / 5f) * e.shipWeight;
        foreach (var w in e.wakes)
        {
            if (!w.mat) continue;
            w.mat.SetFloat("_Crest_Strength", strength * wakeFoamStrength);
            bool on = strength > 0.01f;
            if (w.foam && w.foam.gameObject.activeSelf != on) w.foam.gameObject.SetActive(on);
        }
    }
    [Tooltip("Foam added by a hull's wake meshes at full speed (Crest foam units per second).")] public float wakeFoamStrength = 1.2f;   // 6 painted the decal shape as a solid white sheet (player run 1)
    /// <summary>Tests: wake foam inputs of a ship (0 = none) and its measured speed.</summary>
    public int WakeInputs(ulong id, out float speed) { speed = 0; foreach (var e in entries.Values) if (e.id == id) { speed = e.speed; int n = 0; foreach (var w in e.wakes) if (w.foam && w.foam.gameObject.activeSelf) n++; return n; } return 0; }

    static Material wakeFoamMaterial; static bool wakeFoamTried;
    /// <summary>Resources/DFOceanWakeFoam (Crest/Inputs/Foam/Add From Texture, made by DFMirrorOcean.EnsureAssets so the player includes the shader).</summary>
    static Material WakeFoamMaterial
    {
        get
        {
            if (!wakeFoamTried)
            {
                wakeFoamTried = true; wakeFoamMaterial = Resources.Load<Material>("DFOceanWakeFoam");
                if (!wakeFoamMaterial || !wakeFoamMaterial.shader || !wakeFoamMaterial.shader.isSupported) { Debug.LogWarning("[DFMirror] OCEAN no wake foam material (Resources/DFOceanWakeFoam) - wake decals hidden, no foam"); wakeFoamMaterial = null; }
            }
            return wakeFoamMaterial;
        }
    }

    /// <summary>Make a (disabled) FoamLodInput drive foam from our renderer: Renderer mode with a FoamRendererLodInputData. Crest
    /// builds that data only in the editor (LodInput.ChangeMode uses TypeCache), so it is set up here by hand; the go is
    /// activated by the caller afterwards so OnEnable registers the input with its data.</summary>
    static void SetRenderer(FoamLodInput input, Renderer r)
    {
        const System.Reflection.BindingFlags F = System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Public;
        var data = new FoamRendererLodInputData();
        typeof(LodInputData).GetField("_Input", F)?.SetValue(data, input);
        typeof(LodInput).GetField("_Mode", F)?.SetValue(input, LodInputMode.Renderer);
        typeof(LodInput).GetField("_Data", F)?.SetValue(input, data);
        data.Renderer = r; data.DisableRenderer = true; data.CheckShaderName = false; data.CheckShaderPasses = false;
    }

    static Mesh HullPrism(float length, float beam, float below, float above)
    {
        // a 10-sided convex footprint tapered at both ends (the long axis does not say which end is the bow), extruded from
        // -below to +above; z = long axis
        var outline = new[] { new Vector2(0, 0.5f), new Vector2(0.3f, 0.33f), new Vector2(0.5f, 0.1f), new Vector2(0.5f, -0.1f), new Vector2(0.3f, -0.33f),
                              new Vector2(0, -0.5f), new Vector2(-0.3f, -0.33f), new Vector2(-0.5f, -0.1f), new Vector2(-0.5f, 0.1f), new Vector2(-0.3f, 0.33f) };
        int n = outline.Length; var v = new Vector3[n * 2]; var tri = new List<int>();
        for (int i = 0; i < n; i++)
        {
            v[i] = new Vector3(outline[i].x * beam, -below, outline[i].y * length);
            v[i + n] = new Vector3(outline[i].x * beam, above, outline[i].y * length);
        }
        for (int i = 1; i < n - 1; i++) { tri.Add(0); tri.Add(i); tri.Add(i + 1); tri.Add(n); tri.Add(n + i + 1); tri.Add(n + i); }
        for (int i = 0; i < n; i++) { int j = (i + 1) % n; tri.Add(i); tri.Add(i + n); tri.Add(j); tri.Add(j); tri.Add(i + n); tri.Add(j + n); }
        var mesh = new Mesh { name = "Ocean hull prism", vertices = v, triangles = tri.ToArray() };
        mesh.RecalculateNormals(); mesh.RecalculateBounds();
        return mesh;
    }

    static void Restore(Entry e) { e.t.SetPositionAndRotation(e.basePos, e.baseRot); e.appliedPos = e.basePos; }

    /// <summary>Unity terrain height under p (the mirror strips colliders; terrains stay). fallback when no terrain covers it.</summary>
    static float TerrainY(Vector3 p, float fallback)
    {
        foreach (var t in Terrain.activeTerrains)
        {
            if (!t || !t.terrainData) continue;
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x >= tp.x && p.x <= tp.x + size.x && p.z >= tp.z && p.z <= tp.z + size.z) return t.SampleHeight(p) + tp.y;
        }
        return fallback;
    }

    static float Smooth01(float x) { x = Mathf.Clamp01(x); return x * x * (3 - 2 * x); }

    /// <summary>Critically damped spring towards target (semi-implicit, stable for any dt here).</summary>
    static void Spring(ref float x, ref float v, float target, float omega, float dt)
    {
        float f = 1 + 2 * dt * omega, oo = omega * omega, hoo = dt * oo, hhoo = dt * hoo;
        float detInv = 1 / (f + hhoo);
        float dx = f * x + dt * v + hhoo * target, dv = v + hoo * (target - x);
        x = dx * detInv; v = dv * detInv;
    }

    // ---------------------------------------------------------------------------------------------------------------------------
    // MODERN OCEAN
    void SwitchModern(bool on, in MirrorHeader h, WaterRenderer water)
    {
        if (on)
        {
            modernSeed = h.oceanSeed; modernScale = h.oceanScale;
            modernWaves = new DFMirror.DFOceanWaves(h.oceanSeed, h.oceanScale);
            if (!EnsureModernInput()) { Debug.LogWarning("[DFMirror] OCEAN modern: no formula input material - Crest keeps its own waves (visuals will not match the physics)"); }
            if (modernK == null) { modernK = new Vector4[DFMirror.DFOceanWaves.Components]; modernP = new Vector4[DFMirror.DFOceanWaves.Components]; }
            for (int i = 0; i < DFMirror.DFOceanWaves.Components; i++) { var c = modernWaves.c[i]; modernK[i] = new Vector4(c.kdx, c.kdz, c.amp, c.chop); }
            if (modernMat) modernMat.SetVectorArray("_DFO_K", modernK);
            if (modernLod) { modernLod.MaximumDisplacementVertical = modernWaves.AmplitudeSum; modernLod.MaximumDisplacementHorizontal = 0.6f * modernWaves.AmplitudeSum; }
            if (seaFfts == null) { var all = FindObjectsByType<ShapeFFT>(FindObjectsSortMode.None); var l = new List<ShapeFFT>(); foreach (var f in all) if (f.SeaLevelOnly) l.Add(f); seaFfts = l.ToArray(); }
            foreach (var f in seaFfts) if (f && f.enabled) f.enabled = false;
            foreach (var e in entries.Values) { if (e.moved || e.dy != 0 || e.shipWeight > 0) Restore(e); e.dy = 0; e.weight = 0; e.heave = e.pitch = e.roll = 0; e.moved = false; }
            camLift = camLiftV = 0;
            Debug.Log($"[DFMirror] OCEAN MODERN: server wave set seed {modernSeed} scale {modernScale:F2} (amplitude sum {modernWaves.AmplitudeSum:F2} m), formula input {(modernInput ? "on" : "MISSING")}, {seaFfts.Length} FFT sea component(s) off, wave time {h.oceanWaveTime:F1} s");
        }
        else
        {
            if (modernInput) modernInput.SetActive(false);
            if (seaFfts != null) foreach (var f in seaFfts) if (f && !f.enabled) f.enabled = true;
            Debug.Log("[DFMirror] OCEAN modern off: Crest's own waves (visual-only mode)");
        }
        modernOn = on;
    }

    // [storm swells 2026-10-28] the server ramps the wave scale with its sea weather (quanta of 1/256, the header's oceanScale is the
    // client's value for this frame's wave time): rebuild the components only - no actor reset, no camera reset, a log every 10 s
    float rescaleLogAt;
    void RescaleModern(in MirrorHeader h)
    {
        modernScale = h.oceanScale;
        modernWaves = new DFMirror.DFOceanWaves(h.oceanSeed, h.oceanScale);
        for (int i = 0; i < DFMirror.DFOceanWaves.Components; i++) { var c = modernWaves.c[i]; modernK[i] = new Vector4(c.kdx, c.kdz, c.amp, c.chop); }
        if (modernMat) modernMat.SetVectorArray("_DFO_K", modernK);
        if (modernLod) { modernLod.MaximumDisplacementVertical = modernWaves.AmplitudeSum; modernLod.MaximumDisplacementHorizontal = 0.6f * modernWaves.AmplitudeSum; }
        if (Time.unscaledTime >= rescaleLogAt) { rescaleLogAt = Time.unscaledTime + 10f; Debug.Log($"[DFMirror] OCEAN sea state: wave scale {modernScale:F3} (amplitude sum {modernWaves.AmplitudeSum:F2} m), storm {h.storm:F2}, rain {h.rain:F2}"); }
    }

    /// <summary>The wave surface (Unity y) at a Unity xz this frame, modern mode only (rain ripples on the swell).</summary>
    public static bool SurfaceAt(float x, float z, out float y)
    {
        y = 0;
        var o = Instance;
        if (!o || !o.modernOn || o.modernWaves == null || o.modernPhases == null) return false;
        var off = -MirrorOrigin.ToUnity(0, 0, 0);
        y = MirrorOrigin.ToUnity(0, DFWaterWeather.SeaLevel, 0).y + o.modernWaves.HeightAt(o.modernPhases, x + off.x, z + off.z);
        return true;
    }

    /// <summary>The Crest Animated Waves input (Renderer mode, DFOceanGerstnerInput.shader on a 16 km quad at the sea level).</summary>
    bool EnsureModernInput()
    {
        if (modernInput) { modernInput.SetActive(true); return modernMat; }
        var src = Resources.Load<Material>("DFOceanGerstnerInput");
        if (!src || !src.shader || !src.shader.isSupported) { modernMat = null; return false; }
        modernMat = new Material(src) { name = "DF ocean formula input" };
        var go = new GameObject("DF ocean waves (shared formula)");
        go.transform.SetParent(transform, false);
        go.SetActive(false);
        const float R = 8192f;
        var mesh = new Mesh { name = "DF ocean input quad", vertices = new[] { new Vector3(-R, 0, -R), new Vector3(R, 0, -R), new Vector3(R, 0, R), new Vector3(-R, 0, R) }, triangles = new[] { 0, 2, 1, 0, 3, 2 } };
        mesh.RecalculateBounds();
        go.AddComponent<MeshFilter>().sharedMesh = mesh;
        var mr = go.AddComponent<MeshRenderer>(); mr.sharedMaterial = modernMat; mr.shadowCastingMode = UnityEngine.Rendering.ShadowCastingMode.Off; mr.receiveShadows = false;
        mr.forceRenderingOff = true;   // HDRP: only Crest draws it (into its displacement data), never a scene camera
        var inp = go.AddComponent<AnimatedWavesLodInput>();
        const System.Reflection.BindingFlags F = System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Public;
        var data = new AnimatedWavesRendererLodInputData();
        typeof(LodInputData).GetField("_Input", F)?.SetValue(data, inp);
        typeof(LodInput).GetField("_Mode", F)?.SetValue(inp, LodInputMode.Renderer);
        typeof(LodInput).GetField("_Data", F)?.SetValue(inp, data);
        typeof(LodInput).GetField("_FollowHorizontalWaveMotion", F)?.SetValue(inp, false);
        data.Renderer = mr; data.DisableRenderer = true; data.CheckShaderName = false; data.CheckShaderPasses = false;
        modernLod = inp; modernInput = go;
        go.SetActive(true);
        return true;
    }

    void ModernFrame(in MirrorHeader h, float flatSea, float dt, float now)
    {
        // phases of this frame from the mirrored wave clock (the client's physics used the same clock); the floating origin offset
        // turns Unity xz into Darkfall columns inside the shader
        modernWaves.PhasesAt(h.oceanWaveTime, modernPhases);
        var off = -MirrorOrigin.ToUnity(0, 0, 0);
        if (modernMat)
        {
            for (int i = 0; i < DFMirror.DFOceanWaves.Components; i++) modernP[i] = new Vector4(modernPhases[i], modernWaves.c[i].dx, modernWaves.c[i].dz, modernWaves.c[i].k);
            modernMat.SetVectorArray("_DFO_P", modernP);
            modernMat.SetVector("_DFO_Offset", new Vector4(off.x, off.z, 1, 0));
        }
        var cam = Camera.main;
        if (modernInput && cam) modernInput.transform.position = new Vector3(cam.transform.position.x, flatSea, cam.transform.position.z);
        int nShips = 0;
        foreach (var e in ships)
        {
            if (!e.hullMeasured) MeasureHull(e);
            if (!e.hullMeasured) continue;
            var c = e.basePos + e.baseRot * e.hullCentreLocal;
            float depth = flatSea - TerrainY(c, flatSea - 50f);
            float wTarget = Mathf.Abs(e.basePos.y - flatSea) > 8f ? 0 : Smooth01((depth - 0.8f) / 2.5f);
            e.shipWeight = Mathf.MoveTowards(e.shipWeight, wTarget, dt / 1.5f);
            e.moved = false; e.deltaRot = Quaternion.identity; e.pivot = e.basePos; e.appliedPos = e.basePos;
            if (watertightHulls) UpdateHull(e);
            UpdateWake(e, dt);
            nShips++;
        }
        // camera: the eye clear of the visible crest (formula at the eye column, no readback lag)
        if (cam)
        {
            var t = cam.transform; var basePos = t.position;
            float surface = flatSea + modernWaves.HeightAt(modernPhases, basePos.x + off.x, basePos.z + off.z);
            camSurface = surface;
            bool seaNear = Mathf.Abs(basePos.y - flatSea) < 8f && TerrainY(basePos, flatSea - 50f) < flatSea - 0.15f;
            bool diving = (h.waterFlags & MirrorProtocol.WaterLocalSubmerged) != 0 || basePos.y < flatSea - 3f;
            // [round 7] aboard a hull (oceanFlags bit1: the client's local character stands on / is attached to a ship) the client's
            // camera already rides the drawn, wobbling deck: never push it, never switch to the underwater look from a crest at the rail
            bool aboard = (h.oceanFlags & 2) != 0;
            float push = 0;
            if (moveCamera && seaNear && !aboard)
            {
                if (!diving && basePos.y < surface + cameraClearance) push = surface + cameraClearance - basePos.y;
                else if (diving && basePos.y > surface - cameraDiveClearance) push = surface - cameraDiveClearance - basePos.y;
            }
            float rate = push > camPush ? 16f : 5f;
            camPush += (push - camPush) * (1 - Mathf.Exp(-rate * dt));
            if (!seaNear && Mathf.Abs(camPush) < 0.01f) camPush = 0;
            var p = basePos; p.y += camPush;
            if (moveCamera) t.position = p;
            CameraBelowSurface = aboard ? false : seaNear ? p.y < surface : h.CameraUnderwater;
            UnderwaterWanted = aboard ? false : seaNear ? p.y < surface + 0.1f : h.CameraUnderwater;
        }
        sw.Stop();
        double ms = sw.Elapsed.TotalMilliseconds; msSum += ms; msFrames++; if (ms > msMax) msMax = ms;
        OceanStats.swimmers = 0; OceanStats.ships = nShips; OceanStats.riders = 0; OceanStats.queryOwners = 0; OceanStats.queryPoints = 0;
        if (logEverySeconds > 0 && now >= nextLog)
        {
            if (msFrames > 0) { OceanStats.msAvg = msSum / msFrames; OceanStats.msMax = msMax; OceanStats.frames = msFrames; }
            if (nextLog > 0) Debug.Log($"[DFMirror] OCEAN modern: {OceanStats.msAvg:F3} ms/frame avg over {msFrames} frames; ships {nShips}, wave time {h.oceanWaveTime:F1} s, eye surface {camSurface:F2} push {camPush:F2}, eye under surface {CameraBelowSurface}, underwater fx {UnderwaterWanted}");
            msSum = 0; msMax = 0; msFrames = 0; nextLog = now + logEverySeconds;
        }
    }

    void SyncTime(WaterRenderer water)
    {
        foreach (var s in FindObjectsByType<ShapeFFT>(FindObjectsSortMode.None))
            if (looped.Add(s) && float.IsInfinity(s.TimeLoopLength)) s.TimeLoopLength = waveLoopSeconds;
        if (timeOn == water) return;
        waveTime ??= new UtcWaveTime(waveLoopSeconds);
        water.TimeProviders.Push(waveTime);
        timeOn = water;
        Debug.Log($"[DFMirror] OCEAN wave clock: UTC modulo {waveLoopSeconds:F0} s (FFT loop period), phase now {waveTime.Time:F1} s");
    }

    /// <summary>Crest time = UTC seconds modulo the FFT loop period (seamless wrap: every ShapeFFT loops with that period).</summary>
    sealed class UtcWaveTime : ITimeProvider
    {
        readonly double period;
        public UtcWaveTime(float period) { this.period = period; }
        public float Time
        {
            get
            {
                double s = (System.DateTime.UtcNow - System.DateTime.UnixEpoch).TotalSeconds + (OverrideOffset ?? 0);
                return (float)(s - System.Math.Floor(s / period) * period);
            }
        }
        public float Delta => UnityEngine.Time.deltaTime;
    }
    /// <summary>Tests / diagnostics: the state of one actor this frame.</summary>
    public struct ActorDebug { public bool tracked, moved, gotHeights; public int waterState; public float surface, level, dy, weight, heave, pitch, roll, shipWeight, length, beam, keel, top; public Vector3 basePos, appliedPos; }
    public bool TryGetDebug(ulong id, out ActorDebug d)
    {
        d = default;
        Entry e = null;
        foreach (var x in entries.Values) if (x.id == id) { e = x; break; }
        if (e == null) return false;
        d.tracked = true; d.moved = e.moved; d.gotHeights = e.gotHeights; d.waterState = e.waterState;
        d.surface = e.gotHeights && e.hts != null && e.hts.Length > 0 ? (e.kind == ActorKind.Ship ? 0.4f * e.hts[0] + 0.15f * (e.hts[1] + e.hts[2] + e.hts[3] + e.hts[4]) : e.hts[0]) : float.NaN;
        d.level = MirrorOrigin.ToUnity(0, DFWaterWeather.SeaLevel, 0).y;
        d.dy = e.dy; d.weight = e.weight; d.heave = e.heave; d.pitch = e.pitch; d.roll = e.roll; d.shipWeight = e.shipWeight;
        d.length = e.length; d.beam = e.beam; d.keel = e.keel; d.top = e.deckTop; d.basePos = e.basePos; d.appliedPos = e.appliedPos;
        return true;
    }
    /// <summary>Crest height at the eye (last query; NaN = none yet) and the camera's lift / push this frame.</summary>
    public float CameraSurface => camSurface;
    public float CameraLift => camLift;
    public float CameraPush => camPush;

    /// <summary>Tests: shift the wave clock (seconds) to step through a swell deterministically.</summary>
    public static double? OverrideOffset;
}
