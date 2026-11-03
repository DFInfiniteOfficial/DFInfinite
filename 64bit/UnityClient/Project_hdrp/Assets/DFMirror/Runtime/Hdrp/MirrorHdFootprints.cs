// HDRP pass 8 (2026-10-31): footprints in snow, mud, sand and rain-wet ground, made by every walking character.
//  - Foot contacts: the mirrored skeleton's ankle bones (every imported skeleton names them "...Ankle": 431 bipeds with 2,
//    49 quadrupeds with 4, 3 insects with 6; the toe bone "...AnkleDigit011" gives the sole's direction). A foot is planted
//    when its ankle is back at its own resting height over the terrain (running minimum, relaxes 2 cm/s) and it has stopped
//    moving horizontally; the print is placed ~50 ms into the stance (the foot is static then) under the sole centre, turned
//    with the foot. No print while the body stands still (idle shuffles), when the same foot did not move 0.3 m, in the air,
//    swimming, dead / downed, riding (attached actors) or in dungeons (no terrain). Players without a drawn body (the local
//    player in first person) fall back to a stride model from the mirrored position and speed (alternating L / R, +-0.1 m).
//  - Prints: one HDRP DecalProjector each (pooled, a ring buffer of footprint_max = 400, under the 512 decals-on-screen cap of
//    DF_HDRenderPipelineAsset). The projector looks down the terrain normal (follows the slope) with the sole along the foot's
//    direction. Generated atlas (4 cells: right boot, left boot, hoof, paw): height field -> normal map (recess walls + the
//    pushed-up rim + boot lugs), albedo alpha = depth (the shadowed bottom), mask map blue = coverage (normal / smoothness
//    opacity, nothing outside the print), mask alpha = smoothness. Decals write the DBuffer (albedo / normal / smoothness), so the
//    prints are lit by the scene's sun / moon / ambient like the ground under them: no self-light, they do not glow at night.
//  - Ground per print: the terrain layer under the foot (alphamap at that point x the layer's class from its name, the same name
//    rule as the snow of MirrorHdGroundFx.Info) - snow (deep, crisp, blue-grey shadow), mud (dark, glossy), sand (soft,
//    shallow), and rain-wet soil (grass / forest floor / dirt, only while MirrorHdWeather's ground wetness is up and not on cold
//    land); a Niflheim tile without a snow layer counts as snow from its region share (as the ground layer does).
//  - Fading: 60-120 s (footprint_lifetime, default 90) with a soft end; fresh snow fills them faster (x(1 + snowfall), a
//    blizzard x4), sand blows over in wind, wet-ground prints dry out with the ground. World-anchored: stored in Darkfall
//    coordinates and re-placed on every floating-origin shift (MirrorOrigin / MirrorWorldStreamer); nothing follows the camera.
// DFMirrorVisuals.ini: footprints (1), footprint_lifetime (90 s), footprint_max (400), footprint_distance (90 m, actors farther
// from the camera make none). One hook line in Hdrp/MirrorHd.cs ApplyEnvironment (next to MirrorHdFlames.Draw).
using System.Collections.Generic;
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering.HighDefinition;

public static class MirrorHdFootprints
{
    public enum Ground { None = 0, Snow = 1, Mud = 2, Sand = 3, Wet = 4 }
    public enum Shape { FootR = 0, FootL = 1, Hoof = 2, Paw = 3 }
    public struct LayerClass { public float snow, mud, sand, soil; public bool hard; }

    // ------------------------------------------------------------------ state
    struct Print
    {
        public double x, y, z;           // Darkfall coordinates of the ground point
        public Ground g; public Shape shape;
        public float strength, life, lifeScale, lastUpdate, lastFade;
        public FxCell cell;
        public bool live;
    }
    static Print[] prints = new Print[0];
    static DecalProjector[] projs = new DecalProjector[0];
    static int head, liveCount;
    static Transform root;
    static Material[] mats;
    static bool matTried, matOk;
    static float clock, nextLog, lastAir = 1f;
    static double lastOx = double.NaN, lastOy, lastOz;
    static int fadeCursor;

    sealed class FootState
    {
        public bool has, planted, pending, hasPrint;
        public Vector3 last, lastPrint, bodyAtPrint;
        public float baseline, speed, acc, plantedFor;
    }
    sealed class Rig { public Transform[] ankle, toe; public bool[] left; public bool biped, hooved; }
    sealed class Track
    {
        public ulong id; public int seen; public Transform go; public Rig rig; public FootState[] feet;
        public bool hasBody; public Vector3 lastBody, moveDir; public float bodySpeed, bodyAcc;
        public float strideAcc; public int strideSide;
    }
    static readonly Dictionary<ulong, Track> tracks = new Dictionary<ulong, Track>();
    static readonly Dictionary<ulong, Transform> goById = new Dictionary<ulong, Transform>();
    static readonly Dictionary<Transform, Rig> rigs = new Dictionary<Transform, Rig>();
    static readonly Dictionary<Transform, bool> hoovedByGo = new Dictionary<Transform, bool>();
    static readonly List<ulong> stale = new List<ulong>();
    static readonly Dictionary<TerrainData, (LayerClass[] cls, bool anySnow)> tileClass = new Dictionary<TerrainData, (LayerClass[], bool)>();
    static Transform actorsRoot; static int bindFrame = -100, bindChildren = -1, frameNo;

    // ------------------------------------------------------------------ diagnostics
    public static int Live => liveCount;
    public static int Capacity => prints.Length;
    public static int PrintsMade { get; private set; }
    public static int[] MadeByGround { get; } = new int[5];
    public static int TrackedActors => tracks.Count;
    public static int BoneActors { get; private set; }
    public static int StrideActors { get; private set; }
    public static double LastTickMs { get; private set; }
    public static string State { get; private set; } = "-";

    // ------------------------------------------------------------------ test hooks (Editor/DFMirrorFootprintsTest)
    public struct PrintRecord { public ulong id; public Vector3 pos, dir, up, normal; public Shape shape; public Ground g; public float strength, length; public bool stride; }
    public static List<PrintRecord> TestLog;
    public static Terrain[] TestTerrains;
    public static float TestWet = -1;

    static Terrain[] Terrains => TestTerrains ?? MirrorGround.Terrains;
    public static bool On => MirrorFx.OnOr("footprints", true);
    static float Lifetime => Mathf.Clamp(MirrorVisualSettings.Float("footprint_lifetime", 90f), 5f, 600f);
    static int MaxPrints => Mathf.Clamp((int)MirrorVisualSettings.Float("footprint_max", 400f), 16, 480);
    static float ActorDistance => Mathf.Clamp(MirrorVisualSettings.Float("footprint_distance", 90f), 10f, 250f);

    // ------------------------------------------------------------------ per frame
    /// <summary>Per frame (MirrorHd.ApplyEnvironment, play mode). dt = Time.deltaTime.</summary>
    public static void Tick(Camera cam, float dt)
    {
        if (!On) { if (liveCount > 0 || prints.Length > 0) ClearAll(); State = "off"; return; }
        if (!cam || dt <= 0) return;
        var sw = System.Diagnostics.Stopwatch.StartNew();
        dt = Mathf.Min(dt, 0.25f); frameNo++; clock += dt;
        if (!InitMaterials()) { State = "no decal shader"; return; }
        CheckOrigin();
        BoneActors = 0; StrideActors = 0;
        var r = MirrorReader.Instance;
        if (r && r.HasFrame && r.Current.InWorld)
        {
            Bind();
            var cp = cam.transform.position; float rr = ActorDistance * ActorDistance;
            var acts = r.Actors;
            for (int i = 0; i < acts.Count; i++)
            {
                var a = acts[i];
                if (!a.Visible || a.FirstPersonLayer || a.PartOfParent || a.Swimming || a.Dead || a.Downed) continue;
                if (a.kind != ActorKind.LocalPlayer && a.kind != ActorKind.OtherPlayer && a.kind != ActorKind.Npc && a.kind != ActorKind.Mount) continue;
                if (a.hasExtras && a.attachParentId != 0) continue;   // riding / carried
                var body = MirrorOrigin.ToUnity(a.x, a.y, a.z);
                if ((body - cp).sqrMagnitude > rr) continue;
                goById.TryGetValue(a.id, out var go);
                if (go && !go.gameObject.activeInHierarchy) go = null;
                Step(a.id, a.kind, body, go, dt);
            }
            Sweep();
        }
        UpdateFades(dt);
        LastTickMs = sw.Elapsed.TotalMilliseconds;
        State = $"footprints: {liveCount}/{prints.Length} live, {PrintsMade} made (snow {MadeByGround[1]}, mud {MadeByGround[2]}, sand {MadeByGround[3]}, wet {MadeByGround[4]}), {tracks.Count} actors ({BoneActors} by bones, {StrideActors} by stride), {LastTickMs:F3} ms";
        if (Time.unscaledTime >= nextLog) { nextLog = Time.unscaledTime + 15f; Debug.Log("[DFMirror] " + State); }
    }

    /// <summary>Test / tools: advance the fades without actors.</summary>
    public static void TestFades(float dt) => UpdateFades(dt);

    static void CheckOrigin()
    {
        MirrorOriginOffset.Get(out var ox, out var oy, out var oz);
        if (ox == lastOx && oy == lastOy && oz == lastOz) return;
        bool first = double.IsNaN(lastOx);
        lastOx = ox; lastOy = oy; lastOz = oz;
        if (first) return;
        // floating origin moved: re-place every print from its Darkfall point; foot trackers restart (Unity positions)
        if (root) root.position = Vector3.zero;
        for (int i = 0; i < prints.Length; i++)
            if (prints[i].live && projs[i]) projs[i].transform.position = new Vector3((float)(prints[i].x - ox), (float)(prints[i].y - oy), (float)(prints[i].z - oz));
        foreach (var t in tracks.Values) ResetTrack(t);
    }

    static void Bind()
    {
        if (!actorsRoot) { var g = GameObject.Find("Mirror Actors"); actorsRoot = g ? g.transform : null; if (!actorsRoot) return; }
        int n = actorsRoot.childCount;
        if (n == bindChildren && frameNo - bindFrame < 15) return;
        bindChildren = n; bindFrame = frameNo;
        goById.Clear();
        for (int i = 0; i < n; i++)
        {
            var c = actorsRoot.GetChild(i);
            if (!c.gameObject.activeSelf || c.gameObject.layer == MirrorActors.FirstPersonUnityLayer) continue;
            // "Actor {id} {kind} {model}" (MirrorActors.Acquire)
            var name = c.name;
            if (!name.StartsWith("Actor ")) continue;
            int sp = name.IndexOf(' ', 6); if (sp < 0) continue;
            if (!ulong.TryParse(name.Substring(6, sp - 6), out var id)) continue;
            goById[id] = c;
            if (!hoovedByGo.ContainsKey(c)) hoovedByGo[c] = Hooved(name);
        }
    }

    static bool Hooved(string name)
    {
        var n = name.ToLowerInvariant();
        foreach (var k in new[] { "horse", "deer", "moose", "bighorn", "battlehorn", "pig", "centaur", "cow", "goat", "elk", "bull", "ox_", "stag" }) if (n.Contains(k)) return true;
        return false;
    }

    static void Sweep()
    {
        if (frameNo % 60 != 0) return;
        stale.Clear();
        foreach (var kv in tracks) if (frameNo - kv.Value.seen > 120) stale.Add(kv.Key);
        foreach (var k in stale) tracks.Remove(k);
        if (rigs.Count > 600) { rigs.Clear(); hoovedByGo.Clear(); }
    }

    static void ResetTrack(Track t)
    {
        t.hasBody = false; t.strideAcc = 0;
        if (t.feet != null) foreach (var f in t.feet) { f.has = false; f.hasPrint = false; f.pending = false; }
    }

    // ------------------------------------------------------------------ one actor
    /// <summary>One actor this frame (Tick; tests call it directly). body = the actor's root (feet) in Unity space; go = its drawn
    /// model (null: none / hidden - stride model for players).</summary>
    public static void Step(ulong id, ActorKind kind, Vector3 body, Transform go, float dt)
    {
        if (!tracks.TryGetValue(id, out var t)) { t = new Track { id = id }; tracks[id] = t; }
        t.seen = frameNo;
        if (go != t.go) { t.go = go; t.rig = go ? RigFor(go) : null; t.feet = null; t.strideAcc = 0; }
        // body speed from the mirrored position (mirror frames repeat: measure over the time between changes)
        if (!t.hasBody) { t.hasBody = true; t.lastBody = body; t.bodySpeed = 0; t.bodyAcc = 0; }
        else
        {
            var d = body - t.lastBody; d.y = 0; float dist = d.magnitude;
            t.bodyAcc += dt;
            if (dist > 8f) { ResetTrack(t); t.hasBody = true; t.lastBody = body; return; }   // teleport / respawn
            if (dist > 1e-4f) { t.bodySpeed = Mathf.Lerp(t.bodySpeed, dist / Mathf.Max(t.bodyAcc, 1e-3f), 0.5f); t.moveDir = d / dist; t.bodyAcc = 0; t.lastBody = body; if (t.go == null) StrideStep(t, kind, body, dist); }
            else if (t.bodyAcc > 0.4f) t.bodySpeed = 0;
        }
        if (t.rig != null) { BoneStep(t, body, dt); BoneActors++; }
        else if (t.go == null && (kind == ActorKind.LocalPlayer || kind == ActorKind.OtherPlayer)) StrideActors++;
    }

    static Rig RigFor(Transform go)
    {
        if (rigs.TryGetValue(go, out var rig)) return rig;
        Transform[] bones;
        var drv = go.GetComponent<MirrorSkeletonDriver>();
        bones = drv && drv.bones != null && drv.bones.Length > 0 ? drv.bones : go.GetComponentsInChildren<Transform>(true);
        var ank = new List<Transform>();
        foreach (var b in bones) if (b && b.name.EndsWith("Ankle", System.StringComparison.OrdinalIgnoreCase)) ank.Add(b);
        if (ank.Count < 2) { rigs[go] = null; return null; }
        rig = new Rig { ankle = ank.ToArray(), toe = new Transform[ank.Count], left = new bool[ank.Count], biped = ank.Count == 2 };
        for (int i = 0; i < ank.Count; i++)
        {
            var a = ank[i];
            for (int c = 0; c < a.childCount; c++) { var ch = a.GetChild(c); if (ch.name.IndexOf("Digit", System.StringComparison.OrdinalIgnoreCase) >= 0) { rig.toe[i] = ch; break; } }
            string n = a.name;
            bool? side = n.Contains("LLeg") || n.Contains("LFront") || n.Contains("LBack") || n.Contains("LHind") ? true
                       : n.Contains("RLeg") || n.Contains("RFront") || n.Contains("RBack") || n.Contains("RHind") ? false : (bool?)null;
            rig.left[i] = side ?? go.InverseTransformPoint(a.position).x < 0;
        }
        rig.hooved = hoovedByGo.TryGetValue(go, out var h) ? h : Hooved(go.name);
        rigs[go] = rig;
        return rig;
    }

    static void BoneStep(Track t, Vector3 body, float dt)
    {
        var rig = t.rig;
        int n = rig.ankle.Length;
        if (t.feet == null || t.feet.Length != n) { t.feet = new FootState[n]; for (int i = 0; i < n; i++) t.feet[i] = new FootState(); }
        float s = Mathf.Clamp(t.go.lossyScale.y / 0.0254f, 0.3f, 6f);
        for (int i = 0; i < n; i++)
        {
            var ak = rig.ankle[i]; if (!ak) continue;
            var f = t.feet[i];
            var p = ak.position;
            if (!GroundAt(p, out _, out float gy, out _)) { f.has = false; continue; }
            Vector3 toe = rig.toe[i] ? rig.toe[i].position : p;
            float footLen = rig.biped && rig.toe[i] ? Mathf.Clamp(2f * Vector3.Distance(toe, p), 0.15f, 1.2f) : 0.27f * s;
            float tol = rig.biped ? footLen / 0.27f : s;
            if (!Contact(f, p, p.y - gy, body, t.bodySpeed, dt, tol)) continue;
            Vector3 center, dir;
            if (rig.biped)
            {
                var ft = toe - p; ft.y = 0;
                center = rig.toe[i] ? p + 0.5f * ft : p;
                dir = ft.sqrMagnitude > 1e-4f ? ft.normalized : (t.moveDir.sqrMagnitude > 0.5f ? t.moveDir : t.go.forward);
                AddPrint(t.id, center, dir, rig.left[i] ? Shape.FootL : Shape.FootR, footLen, false);
            }
            else
            {
                center = rig.toe[i] ? Vector3.Lerp(p, toe, 0.5f) : p;
                dir = t.moveDir.sqrMagnitude > 0.5f ? t.moveDir : t.go.forward;
                float d = (rig.hooved ? 0.14f : 0.12f) * s;
                AddPrint(t.id, center, dir, rig.hooved ? Shape.Hoof : Shape.Paw, Mathf.Clamp(d, 0.05f, 0.7f) / 0.4f, false);
            }
        }
    }

    /// <summary>Foot-contact detector: true once per stance, ~50 ms after touch-down (or at lift-off) when the foot moved since
    /// its previous print. h = ankle height over the terrain, tol = size scale (1 = a human foot).</summary>
    static bool Contact(FootState f, Vector3 foot, float h, Vector3 body, float bodySpeed, float dt, float tol)
    {
        if (!f.has) { f.has = true; f.last = foot; f.baseline = h; f.planted = true; f.pending = false; f.speed = 0; f.acc = 0; return false; }
        f.acc += dt;
        var d = foot - f.last; d.y = 0;
        if ((foot - f.last).sqrMagnitude > 1e-10f) { f.speed = d.magnitude / Mathf.Max(f.acc, 1e-3f); f.acc = 0; f.last = foot; }
        else if (f.acc > 0.06f) f.speed = 0;   // the pose stayed put for more than a mirror frame: standing
        // resting height: the lowest the ankle gets, slowly relaxed (slopes, a different animation)
        f.baseline = h < f.baseline ? h : Mathf.Min(f.baseline + 0.02f * tol * dt, h);
        float above = h - f.baseline;
        bool emit = false;
        if (f.planted)
        {
            f.plantedFor += dt;
            bool lift = above > 0.08f * tol || f.speed > Mathf.Max(0.7f * tol, 0.8f * bodySpeed);
            if (f.pending && (f.plantedFor >= 0.05f || lift)) { f.pending = false; emit = f.hasPrint ? Moved(f, foot, body, tol) : bodySpeed > 0.3f * tol; }
            if (lift) f.planted = false;
        }
        else if (above < 0.045f * tol && h < 0.45f * tol && f.speed < Mathf.Max(0.35f * tol, 0.45f * bodySpeed))
        {
            f.planted = true; f.pending = true; f.plantedFor = 0;
        }
        if (emit) { f.hasPrint = true; f.lastPrint = foot; f.bodyAtPrint = body; }
        return emit;
    }

    static bool Moved(FootState f, Vector3 foot, Vector3 body, float tol)
    {
        var a = foot - f.lastPrint; a.y = 0; var b = body - f.bodyAtPrint; b.y = 0;
        return a.magnitude > 0.3f * tol && b.magnitude > 0.2f * tol;
    }

    /// <summary>Stride model for a player without a drawn body: one print per step length along the mirrored path.</summary>
    static void StrideStep(Track t, ActorKind kind, Vector3 body, float dist)
    {
        if (kind != ActorKind.LocalPlayer && kind != ActorKind.OtherPlayer) return;
        if (!GroundAt(body, out _, out float gy, out _) || Mathf.Abs(body.y - gy) > 0.3f) { t.strideAcc = 0; return; }   // jumping / riding / water
        if (t.bodySpeed < 0.3f) return;
        float step = Mathf.Clamp(0.45f + 0.15f * t.bodySpeed, 0.55f, 1.2f);
        t.strideAcc += dist;
        while (t.strideAcc >= step)
        {
            t.strideAcc -= step;
            var at = body - t.moveDir * t.strideAcc;
            var side = new Vector3(t.moveDir.z, 0, -t.moveDir.x);   // right of the walking direction
            bool left = (t.strideSide++ & 1) == 0;
            AddPrint(t.id, at + side * (left ? -0.1f : 0.1f), t.moveDir, left ? Shape.FootL : Shape.FootR, 0.28f, true);
        }
    }

    // ------------------------------------------------------------------ ground
    static bool GroundAt(Vector3 p, out Terrain terrain, out float y, out Vector3 normal)
    {
        var ts = Terrains; terrain = null; y = 0; normal = Vector3.up;
        if (ts == null) return false;
        for (int i = 0; i < ts.Length; i++)
        {
            var t = ts[i]; if (!t || !t.drawHeightmap) continue;
            var d = t.terrainData; if (!d) continue;
            var tp = t.GetPosition(); var size = d.size;
            if (p.x < tp.x || p.x > tp.x + size.x || p.z < tp.z || p.z > tp.z + size.z) continue;
            terrain = t; y = t.SampleHeight(p) + tp.y;
            normal = d.GetInterpolatedNormal((p.x - tp.x) / size.x, (p.z - tp.z) / size.z);
            return true;
        }
        return false;
    }

    /// <summary>A terrain layer's footprint class from its texture / layer name (same snow rule as MirrorHdGroundFx.Info).</summary>
    public static LayerClass Classify(string name)
    {
        var n = (name ?? "").ToLowerInvariant();
        var c = new LayerClass();
        if (n.Contains("(frost)")) { c.hard = true; return c; }
        if (n.Contains("snow")) { c.snow = n.Contains("tiles") || n.Contains("stone") ? 0.6f : 1f; return c; }
        if (n.Contains("glacier")) { c.snow = 0.55f; return c; }
        if (n.Contains("ice")) { c.snow = 0.5f; return c; }
        foreach (var k in new[] { "rock", "stone", "cliff", "cobble", "tiles", "lava", "pebble", "riverbed", "gravel", "road", "ruins", "paving" }) if (n.Contains(k)) { c.hard = true; return c; }
        if (n.Contains("sand") || n.Contains("beach") || n.Contains("desert") || n.Contains("dune")) { c.sand = n.Contains("volcanic") ? 0.8f : 1f; return c; }
        if (n.Contains("sea_bottom") || n.Contains("seabed")) { c.sand = 0.6f; return c; }
        if (n.Contains("swamp") || n.Contains("mud") || n.Contains("bog") || n.Contains("marsh")) { c.mud = 1f; return c; }
        if (n.Contains("dirt")) { c.mud = 0.7f; c.soil = 1f; return c; }
        if (n.Contains("cropfield") || n.Contains("field")) { c.mud = 0.55f; c.soil = 1f; return c; }
        if (n.Contains("path")) { c.mud = 0.45f; c.soil = 1f; return c; }
        foreach (var k in new[] { "grass", "forest", "floor", "ground", "leaves", "wasteland", "burned", "central", "moss", "meadow", "soil", "earth" }) if (n.Contains(k)) { c.soil = 1f; return c; }
        c.soil = 0.5f;
        return c;
    }

    static (LayerClass[] cls, bool anySnow) TileClasses(TerrainData d)
    {
        if (tileClass.TryGetValue(d, out var v)) return v;
        var layers = d.terrainLayers; var cls = new LayerClass[layers.Length]; bool any = false;
        for (int i = 0; i < layers.Length; i++)
        {
            var l = layers[i]; if (!l) { cls[i].hard = true; continue; }
            cls[i] = Classify((l.diffuseTexture ? l.diffuseTexture.name : "") + " " + l.name);
            any |= cls[i].snow > 0;
        }
        if (tileClass.Count > 400) tileClass.Clear();
        return tileClass[d] = (cls, any);
    }

    /// <summary>The print's ground and strength at a Unity point (alphamap there x the layer classes).</summary>
    static Ground Classify(Terrain t, Vector3 p, in FxCell cell, out float strength)
    {
        strength = 0;
        var d = t.terrainData; var (cls, anySnow) = TileClasses(d);
        float sn = 0, mu = 0, sa = 0, so = 0, hard = 0;
        int L = Mathf.Min(cls.Length, d.alphamapLayers);
        if (L > 0)
        {
            var tp = t.GetPosition(); var size = d.size;
            int ax = Mathf.Clamp(Mathf.RoundToInt((p.x - tp.x) / size.x * (d.alphamapWidth - 1)), 0, d.alphamapWidth - 1);
            int az = Mathf.Clamp(Mathf.RoundToInt((p.z - tp.z) / size.z * (d.alphamapHeight - 1)), 0, d.alphamapHeight - 1);
            float[,,] a;
            try { a = d.GetAlphamaps(ax, az, 1, 1); } catch { a = null; }
            if (a != null)
                for (int i = 0; i < L; i++)
                {
                    float w = a[0, 0, i]; var c = cls[i];
                    sn += w * c.snow; mu += w * c.mud; sa += w * c.sand; so += w * c.soil; if (c.hard) hard += w;
                }
        }
        // a Niflheim tile with no snow layer named as such is snow ground all the same (as MirrorHdGroundFx)
        if (!anySnow && cell.valid) sn = Mathf.Max(sn, Mathf.Max(cell.blizzard, Mathf.InverseLerp(0.5f, 0.9f, cell.snow)) * (1 - hard));
        float wet = TestWet >= 0 ? TestWet : (MirrorHdWeather.Instance ? MirrorHdWeather.Instance.GroundWetness : 0);
        wet *= 1 - Mathf.Clamp01(cell.cold);
        float vMud = mu * Mathf.Lerp(0.85f, 1.15f, wet), vSand = sa * Mathf.Lerp(0.9f, 1.15f, wet), vWet = so * Mathf.InverseLerp(0.2f, 0.8f, wet) * 0.8f;
        Ground g = Ground.None; float best = 0.3f;
        if (sn > best) { best = sn; g = Ground.Snow; }
        if (vMud > best) { best = vMud; g = Ground.Mud; }
        if (vSand > best) { best = vSand; g = Ground.Sand; }
        if (vWet > best) { best = vWet; g = Ground.Wet; }
        strength = Mathf.Clamp01(best);
        return g;
    }

    // ------------------------------------------------------------------ prints
    static void AddPrint(ulong id, Vector3 pos, Vector3 dir, Shape shape, float length, bool stride)
    {
        if (!GroundAt(pos, out var t, out float gy, out var n)) return;
        MirrorOriginOffset.Get(out var ox, out var oy, out var oz);
        var cell = MirrorWorldCells.At(pos.x + ox, pos.z + oz);
        var g = Classify(t, pos, cell, out float strength);
        if (g == Ground.None) return;
        int max = MaxPrints;
        if (prints.Length != max) Resize(max);
        int i = head; head = (head + 1) % prints.Length;
        if (!prints[i].live) liveCount++;
        var gp = new Vector3(pos.x, gy, pos.z);
        prints[i] = new Print { x = gp.x + ox, y = gp.y + oy, z = gp.z + oz, g = g, shape = shape, strength = strength, life = 0, lifeScale = LifeScale(g), lastUpdate = clock, lastFade = strength * MirrorAirGate.Visible, cell = cell, live = true };
        var fwd = Vector3.ProjectOnPlane(dir, n); if (fwd.sqrMagnitude < 1e-6f) fwd = Vector3.ProjectOnPlane(Vector3.forward, n);
        var rot = Quaternion.LookRotation(-n, fwd.normalized);   // projects down the terrain normal, texture v along the foot
        var pr = projs[i];
        if (!pr)
        {
            if (!root) root = new GameObject("Mirror footprints").transform;
            var go = new GameObject("footprint");
            go.SetActive(false);   // material first: an enabled DecalProjector without one logs "null Material" (Player.log spam)
            go.transform.SetParent(root, false);
            pr = go.AddComponent<DecalProjector>();
            pr.pivot = Vector3.zero; pr.drawDistance = 70f; pr.fadeScale = 0.85f; pr.startAngleFade = 50f; pr.endAngleFade = 75f;
            projs[i] = pr;
        }
        pr.transform.SetPositionAndRotation(gp, rot);
        // box depth: the rendered terrain is a LOD mesh (pixel error 3..8) that can sit 10+ cm off SampleHeight a few tens of
        // metres away; the old 0.12 + 0.25 L (+-9 cm) missed it there. Characters / props do not receive decals (_DISABLE_DECALS).
        pr.size = new Vector3(0.5f * length, length, 0.5f + 0.25f * length);
        pr.uvScale = new Vector2(1f / Cells, 1f); pr.uvBias = new Vector2((int)shape / (float)Cells, 0f);
        pr.material = mats[(int)g];
        pr.fadeFactor = strength * MirrorAirGate.Visible;
        if (!pr.gameObject.activeSelf) pr.gameObject.SetActive(true);
        PrintsMade++; MadeByGround[(int)g]++;
        TestLog?.Add(new PrintRecord { id = id, pos = gp, dir = fwd.normalized, up = pr.transform.up, normal = -pr.transform.forward, shape = shape, g = g, strength = strength, length = length, stride = stride });
    }

    static void Resize(int max)
    {
        foreach (var p in projs) if (p) Object.Destroy(p.gameObject);
        prints = new Print[max]; projs = new DecalProjector[max]; head = 0; liveCount = 0; fadeCursor = 0;
    }

    static void ClearAll()
    {
        foreach (var p in projs) if (p) { if (Application.isPlaying) Object.Destroy(p.gameObject); else Object.DestroyImmediate(p.gameObject); }
        prints = new Print[0]; projs = new DecalProjector[0]; head = 0; liveCount = 0; tracks.Clear();
    }

    /// <summary>Lifetime share per ground (snow / mud keep the full lifetime, sand and wet soil less).</summary>
    public static float LifeScale(Ground g) => g == Ground.Sand ? 0.75f : g == Ground.Wet ? 0.6f : 1f;

    /// <summary>How much faster than normal a print fills in: fresh snow (CellSnow 0..3, a blizzard ~3) fills snow prints, rain
    /// softens mud, wind blows sand over, drying ground takes the wet-soil prints.</summary>
    public static float AgingRate(Ground g, float snowfall, float rain, float wind, float wet)
    {
        switch (g)
        {
            case Ground.Snow: return 1f + Mathf.Clamp(snowfall, 0, 3);
            case Ground.Mud: return 1f + 0.4f * Mathf.Clamp01(rain);
            case Ground.Sand: return 1f + 1.2f * Mathf.Clamp01(wind);
            case Ground.Wet: return 1f + 2f * (1 - Mathf.Clamp01(wet));
            default: return 1f;
        }
    }

    /// <summary>Print opacity at life 0..1 (sharp for the first ~45 %, then a soft fade).</summary>
    public static float Fade(float strength, float life) => strength * (1 - Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.45f, 1f, life)));

    static void UpdateFades(float dt)
    {
        int n = prints.Length; if (n == 0 || liveCount == 0) return;
        int per = Mathf.Max(8, (n + 9) / 10);   // every print every ~10 frames
        // 2026-11-01: under water no footprints (MirrorAirGate): while the gate moves every print is refreshed each frame
        float air = MirrorAirGate.Visible;
        if (MirrorAirGate.Changing || air != lastAir) per = n;
        lastAir = air;
        var w = MirrorHdWeather.Instance;
        float life = Lifetime;
        for (int k = 0; k < per; k++)
        {
            int i = fadeCursor; fadeCursor = (fadeCursor + 1) % n;
            ref var p = ref prints[i];
            if (!p.live) continue;
            float el = clock - p.lastUpdate; p.lastUpdate = clock;
            float wet = (TestWet >= 0 ? TestWet : (w ? w.GroundWetness : 0)) * (1 - Mathf.Clamp01(p.cell.cold));
            float rate = AgingRate(p.g, w ? w.CellSnow(in p.cell) : 0, w ? w.CellRain(in p.cell) : 0, w ? w.Wind : 0, wet);
            p.life += el * rate / (life * p.lifeScale);
            var pr = projs[i];
            if (p.life >= 1f) { p.live = false; liveCount--; if (pr) pr.gameObject.SetActive(false); continue; }
            float f = Fade(p.strength, p.life) * air;
            if (pr && (Mathf.Abs(f - p.lastFade) > 0.01f || (f == 0 && p.lastFade != 0))) { pr.fadeFactor = f; p.lastFade = f; }
        }
    }

    // ------------------------------------------------------------------ materials + generated atlas
    public const int CellW = 128, CellH = 256, Cells = 4;
    public struct Look { public Color color; public float normalScale, smoothness; public bool crisp; }
    /// <summary>Per ground: albedo tint (alpha = colour opacity in the deepest part), normal / smoothness opacity, smoothness, profile.</summary>
    public static Look LookOf(Ground g)
    {
        switch (g)
        {
            // 2026-11-01: much stronger than pass 8 (snow was 0.66/0.72/0.84 at 0.50: at most ~4 % darker than the snow, invisible
            // in game - DFMirrorFootprintsRenderTest). The DBuffer has no AO channel here (3 RT), so the dent's shadow is albedo.
            case Ground.Snow: return new Look { color = new Color(0.40f, 0.47f, 0.60f, 0.85f), normalScale = 1.0f, smoothness = 0.30f, crisp = true };
            case Ground.Mud: return new Look { color = new Color(0.09f, 0.07f, 0.05f, 0.85f), normalScale = 1.0f, smoothness = 0.85f, crisp = true };
            case Ground.Sand: return new Look { color = new Color(0.40f, 0.33f, 0.24f, 0.55f), normalScale = 0.8f, smoothness = 0.10f, crisp = false };
            default: return new Look { color = new Color(0.07f, 0.06f, 0.05f, 0.65f), normalScale = 0.8f, smoothness = 0.78f, crisp = false };
        }
    }

    public static Material[] Materials => mats;

    public static bool InitMaterials()
    {
        if (matTried) return matOk;
        matTried = true;
        var tmpl = Resources.Load<Material>("DFMirrorFootprintDecalHD");
        var sh = tmpl ? tmpl.shader : Shader.Find("HDRP/Decal");
        if (!sh || !sh.isSupported) { Debug.LogWarning("[DFMirror] footprints: HDRP/Decal shader missing - no footprints"); return matOk = false; }
        var crisp = BuildAtlas(true); var soft = BuildAtlas(false);
        mats = new Material[5];
        for (int g = 1; g <= 4; g++)
        {
            var lk = LookOf((Ground)g); var at = lk.crisp ? crisp : soft;
            var m = tmpl ? new Material(tmpl) : new Material(sh);
            m.name = "dfm footprint " + (Ground)g;
            Configure(m, at.albedo, at.normal, at.mask, lk);
            mats[g] = m;
        }
        mats[0] = mats[1];
        Debug.Log($"[DFMirror] footprints: HDRP decal prints on snow / mud / sand / wet ground (atlas {CellW * Cells}x{CellH}, template {(tmpl ? tmpl.name : "none - Shader.Find")})");
        return matOk = true;
    }

    /// <summary>Decal material setup (also used by the editor tool that writes Resources/DFMirrorFootprintDecalHD.mat).</summary>
    public static void Configure(Material m, Texture albedo, Texture normal, Texture mask, Look lk)
    {
        m.SetTexture("_BaseColorMap", albedo); m.SetTexture("_NormalMap", normal); m.SetTexture("_MaskMap", mask);
        m.SetColor("_BaseColor", lk.color);
        m.SetFloat("_AffectAlbedo", 1); m.SetFloat("_AffectNormal", 1); m.SetFloat("_AffectSmoothness", 1);
        m.SetFloat("_AffectMetal", 0); m.SetFloat("_AffectAO", 0); m.SetFloat("_AffectEmission", 0);
        m.SetFloat("_NormalBlendSrc", 1); m.SetFloat("_MaskBlendSrc", 1);   // normal / smoothness opacity = mask blue (the print's coverage)
        m.SetFloat("_DecalMaskMapBlueScale", lk.normalScale);
        m.SetFloat("_SmoothnessRemapMin", lk.smoothness); m.SetFloat("_SmoothnessRemapMax", lk.smoothness);
        m.SetFloat("_DecalBlend", 1); m.SetFloat("_DrawOrder", 0);
        HDMaterial.ValidateMaterial(m);
    }

    public struct Atlas { public Texture2D albedo, normal, mask; public float maxSlopeDeg, depthL; public float[] coverage; }
    public static Atlas LastCrisp, LastSoft;

    struct Profile { public float D, e, R, rw, tread; }
    static Profile Prof(bool crisp) => crisp ? new Profile { D = 0.12f, e = 0.010f, R = 0.030f, rw = 0.025f, tread = 0.18f }
                                             : new Profile { D = 0.05f, e = 0.035f, R = 0.012f, rw = 0.05f, tread = 0f };

    static float Ell(float x, float y, float cx, float cy, float rx, float ry) { float qx = (x - cx) / rx, qy = (y - cy) / ry; return (Mathf.Sqrt(qx * qx + qy * qy) - 1f) * Mathf.Min(rx, ry); }
    static float Cap(float x, float y, float ax, float ay, float bx, float by, float r)
    {
        float px = x - ax, py = y - ay, dx = bx - ax, dy = by - ay; float h = Mathf.Clamp01((px * dx + py * dy) / (dx * dx + dy * dy));
        px -= dx * h; py -= dy * h; return Mathf.Sqrt(px * px + py * py) - r;
    }
    static float SMin(float a, float b, float k) { float h = Mathf.Clamp01(0.5f + 0.5f * (b - a) / k); return Mathf.Lerp(b, a, h) - k * h * (1 - h); }

    /// <summary>Right boot sole in cell units (x right -0.25..0.25, y toe-wards -0.5..0.5; 1 = the sole length).</summary>
    static float FootSdf(float x, float y)
    {
        float heel = Ell(x, y, 0.01f, -0.29f, 0.13f, 0.17f);
        float fore = Ell(x, y, -0.015f, 0.15f, 0.17f, 0.27f);
        float band = Cap(x, y, 0.06f, -0.26f, 0.05f, 0.05f, 0.09f);   // outer edge; the arch gap is on the inner (left) side
        return SMin(SMin(heel, fore, 0.04f), band, 0.04f);
    }
    static float PawSdf(float x, float y)
    {
        float d = Ell(x, y, 0f, -0.06f, 0.12f, 0.09f);
        d = Mathf.Min(d, Ell(x, y, -0.105f, 0.085f, 0.04f, 0.05f)); d = Mathf.Min(d, Ell(x, y, 0.105f, 0.085f, 0.04f, 0.05f));
        d = Mathf.Min(d, Ell(x, y, -0.037f, 0.145f, 0.042f, 0.052f)); d = Mathf.Min(d, Ell(x, y, 0.037f, 0.145f, 0.042f, 0.052f));
        return d;
    }

    static float CellHeight(int cell, float x, float y, in Profile pf)
    {
        float d, shape = 1f;
        switch (cell)
        {
            case 0: d = FootSdf(x, y); shape = y < -0.2f ? 1.08f : 1f; break;   // heel strikes a bit deeper
            case 1: d = FootSdf(-x, y); shape = y < -0.2f ? 1.08f : 1f; break;
            case 2:
            {
                float r = Mathf.Sqrt(x * x + y * y); d = r - 0.19f;
                float wall = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.10f, 0.135f, r));
                float gap = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.02f, -0.06f, y)) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.09f, 0.05f, Mathf.Abs(x)));
                shape = Mathf.Lerp(0.5f, 1f, wall * (1 - gap)); break;   // horseshoe wall deepest, frog / sole shallower, heels open
            }
            default: d = PawSdf(x, y); break;
        }
        float s = Mathf.SmoothStep(0, 1, Mathf.InverseLerp(pf.e, -pf.e, d));
        float h = -pf.D * shape * s;
        if (pf.tread > 0 && cell < 2)
        {
            float lug = Mathf.Clamp(Mathf.Sin(y * Mathf.PI * 2f * 16f) * 4f, -1f, 1f);
            h += pf.tread * pf.D * 0.5f * (lug + 1f) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.6f, 1f, s)) * (Mathf.Abs(y + 0.08f) > 0.08f ? 1f : 0f);
        }
        if (d > 0) { float q = (d - pf.rw) / pf.rw; h += pf.R * Mathf.Exp(-q * q) * (1 - s); }   // pushed-up rim
        // flat at the cell border (no bleeding into the next cell, nothing at the projector box edge)
        return h * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.24f, 0.20f, Mathf.Abs(x))) * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.49f, 0.45f, Mathf.Abs(y)));
    }

    /// <summary>Generate one atlas (4 cells). crisp = snow / mud (deep, sharp walls, boot lugs), else sand / wet soil (shallow, soft).</summary>
    public static Atlas BuildAtlas(bool crisp)
    {
        var pf = Prof(crisp);
        int W = CellW * Cells, H = CellH;
        var hs = new float[W * H];
        for (int c = 0; c < Cells; c++)
            for (int py = 0; py < H; py++)
                for (int px = 0; px < CellW; px++)
                    hs[py * W + c * CellW + px] = CellHeight(c, ((px + 0.5f) / CellW - 0.5f) * 0.5f, (py + 0.5f) / H - 0.5f, pf);
        if (!crisp) { Blur(hs, W, H, 3); Blur(hs, W, H, 3); }
        var alb = new Color32[W * H]; var nrm = new Color32[W * H]; var msk = new Color32[W * H];
        float step = 1f / H;   // pixel spacing in sole lengths (both axes)
        float maxSlope = 0; var cov = new float[Cells];
        for (int py = 0; py < H; py++)
            for (int x = 0; x < W; x++)
            {
                int c = x / CellW, lx = x - c * CellW, i = py * W + x;
                float h = hs[i];
                float hl = hs[py * W + c * CellW + Mathf.Max(lx - 1, 0)], hr = hs[py * W + c * CellW + Mathf.Min(lx + 1, CellW - 1)];
                float hd = hs[Mathf.Max(py - 1, 0) * W + x], hu = hs[Mathf.Min(py + 1, H - 1) * W + x];
                float dx = (hr - hl) / (2 * step), dy = (hu - hd) / (2 * step);
                var n = new Vector3(-dx, -dy, 1f).normalized;
                maxSlope = Mathf.Max(maxSlope, Vector3.Angle(n, Vector3.forward));
                float depth = Mathf.Clamp01(-h / pf.D);
                float coverage = Mathf.Clamp01(depth * 1.6f + Mathf.Max(0, h) / Mathf.Max(pf.R, 1e-4f) * 0.5f);
                if (depth > 0.5f) cov[c] += 1f / (CellW * H);
                alb[i] = new Color32(255, 255, 255, (byte)Mathf.RoundToInt(Mathf.Pow(depth, 0.55f) * 255));
                nrm[i] = new Color32((byte)Mathf.RoundToInt((n.x * 0.5f + 0.5f) * 255), (byte)Mathf.RoundToInt((n.y * 0.5f + 0.5f) * 255), 255, 255);
                msk[i] = new Color32(0, 255, (byte)Mathf.RoundToInt(coverage * 255), 255);
            }
        var at = new Atlas { maxSlopeDeg = maxSlope, depthL = pf.D, coverage = cov };
        at.albedo = Tex("dfm footprint albedo " + (crisp ? "crisp" : "soft"), W, H, alb, false);
        at.normal = Tex("dfm footprint normal " + (crisp ? "crisp" : "soft"), W, H, nrm, true);
        at.mask = Tex("dfm footprint mask " + (crisp ? "crisp" : "soft"), W, H, msk, true);
        if (crisp) LastCrisp = at; else LastSoft = at;
        return at;
    }

    static Texture2D Tex(string name, int w, int h, Color32[] px, bool linear)
    {
        var t = new Texture2D(w, h, TextureFormat.RGBA32, true, linear) { name = name, wrapMode = TextureWrapMode.Clamp, filterMode = FilterMode.Trilinear, anisoLevel = 4 };
        t.SetPixels32(px);
        t.Apply(true, Application.isPlaying);   // GPU only in the player (tests read them back)
        return t;
    }

    static void Blur(float[] a, int W, int H, int r)
    {
        var tmp = new float[a.Length];
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++)
            {
                int c0 = x / CellW * CellW; float s = 0; int n = 0;
                for (int k = -r; k <= r; k++) { int xx = x + k; if (xx < c0 || xx >= c0 + CellW) continue; s += a[y * W + xx]; n++; }
                tmp[y * W + x] = s / n;
            }
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++)
            {
                float s = 0; int n = 0;
                for (int k = -r; k <= r; k++) { int yy = y + k; if (yy < 0 || yy >= H) continue; s += tmp[yy * W + x]; n++; }
                a[y * W + x] = s / n;
            }
    }

    /// <summary>Tests: forget everything (prints, actors, materials stay).</summary>
    public static void ResetForTest()
    {
        ClearAll(); PrintsMade = 0; System.Array.Clear(MadeByGround, 0, 5); rigs.Clear(); hoovedByGo.Clear(); tileClass.Clear(); clock = 0; frameNo = 0;
        lastOx = double.NaN;
    }
    /// <summary>Tests: the frame counter / clock that Tick advances.</summary>
    public static void TestFrame(float dt) { frameNo++; clock += dt; CheckOrigin(); }
}
