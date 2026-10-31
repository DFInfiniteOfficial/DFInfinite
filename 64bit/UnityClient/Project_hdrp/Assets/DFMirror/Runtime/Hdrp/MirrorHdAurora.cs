// Alfar ground auroras (HDRP pass 3, rebuilt in pass 6, spread out and recoloured in pass 7).
// Owner (pass 6): "a bit more 3D gas-like, not flat pillars, animated, moving and glimmering like the real things".
// Owner (pass 7, live hdrp6): only ONE aurora near Shoal in a long walk, only green. Wanted: many, prominent (never dominant),
// visible from a distance, real northern-light colours (green / purple / pink layers), snake-like flowing curtains.
//
// Why there were so few (pass 7 diagnosis, live Player.log of Build_20261030_2019_hdrp6):
//  - The live camera far plane is the GAME's view distance, 380 m ("far 380 m" in every perf line). Pass 6 capped the aurora
//    draw distance at 0.95 x the far plane = 361 m and faded the last 25 % (from 270 m): the 1500 m setting never applied.
//  - The live fog runs 38..376 m, so whatever was in range was also fogged to near nothing at 300 m.
//  - At most one aurora per 320 m cell (~60 % of the Alfar cells): ~2.4 in range on average, behind the camera half the time.
//  So the owner could only ever see the one he walked right up to.
//
// Pass 7 design:
//  - World cells of 256 m (Darkfall coordinates, the floating origin never moves them). Each cell holds up to two auroras
//    ("slots"): slot 0 with a chance of 0.7 x the Alfar share, slot 1 (a second, often longer curtain) 0.25 x. Whether an
//    aurora exists and its strength come from the region data at its OWN anchor point (not the cell centre), so the fringe
//    of the Alfar land thins out naturally. A fully Alfar area has ~0.9 auroras per cell: ~11 within 500 m, ~100 within 1.6 km.
//  - Draw distance alfar_aurora_distance (default 1600 m) regardless of the game's far plane: beyond 0.95 x the far plane the
//    vertex shader pulls each vertex in along its own view ray (screen position and size unchanged, only the depth shrinks),
//    and the renderer gets the matching pulled-in bounds so Unity does not cull it. Far ones are fogged as if at the far plane
//    and dimmed gently with distance, so they read as distant but stay visible.
//  - Ground: built from the loaded terrain; where the tile is not loaded yet (the game streams ~1 km) the aurora stands on the
//    camera's ground as a provisional build and is rebuilt on the real ground once its tile loads while still > 300 m away.
//  - Gas, not a sheet: a stack of 5 curtains spread over 6-14 m, 80-220 m long, 20-48 m high; the shader makes the colours
//    (green body, purple / violet upper part, pink-magenta lower fringe and red-pink top, mixed per layer and in patches along
//    the curtain, each aurora with its own hue bias) and the snake motion (travelling S-curves and folds rolling along the
//    whole stack, a quick ripple, rising flame pulses, shimmer).
//  - View distance LOD: from 300 m the 3 layers the far mesh lacks fade out while the 2 kept ones brighten by the same amount;
//    at 450 m the object switches to a 2-curtain half-resolution mesh of exactly those two layers. Fade in / out over 3 s.
//  - Light: emissive, additive, in nits from MirrorLighting.Current: ~1.5 x the metered mid-grey at night, 0.15 x by day.
//  - Environment: Drive's k is MirrorAtmosphere's underground x blizzard x roof factor (pass 6 world-effects agent), used as is.
//    (Pass 6 divided it by the camera's Alfar share - a leftover from when k still contained that share; it lifted roofed
//    scenes back to full.)
//  - Diagnostics: one "[DFMirror] aurora:" line every 15 s (built / live / drawn / on screen, cells, skip reasons, nits).
// DFMirrorVisuals.ini: alfar_aurora, alfar_aurora_strength, alfar_aurora_distance, alfar_aurora_density. HDRP only.
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.Rendering;

public class MirrorHdAurora
{
    public const float CellSize = 256f;
    const int Slots = 2;
    const int Layers = 5;
    static readonly int[] FarLayers = { 1, 3 };       // the curtains the far mesh keeps (uv1.z = 1; KEPT = 2 in Aurora.shader)
    const float LodSwitch = 450f, LodHyst = 25f;      // mesh switch; the shader has faded the other layers out by 420 m
    const float FadeSeconds = 3f;
    const float MinWeight = 0.08f;

    class Aurora
    {
        public long key; public double ax, az; public float strength, seed, hue;
        public GameObject go; public MeshFilter mf; public MeshRenderer mr; public Mesh near, far; public bool usingFar;
        public float fade; public bool dying, provisional, boundsOverridden; public Bounds local;
        public int cx, cz, slot;
    }
    // per cell slot: does it hold an aurora (region share at its anchor x hash), and how strong
    struct SlotInfo { public bool has; public byte why; public float strength, w; }   // why: 0 has, 1 weight, 2 hash
    readonly Dictionary<long, SlotInfo> slotInfo = new Dictionary<long, SlotInfo>();
    readonly Dictionary<long, Aurora> live = new Dictionary<long, Aurora>();
    readonly List<long> scratch = new List<long>();
    readonly List<(float d, int x, int z, int s, SlotInfo si)> want = new List<(float, int, int, int, SlotInfo)>();
    readonly Transform parent; Material mat; bool tried; Texture3D noise3; MaterialPropertyBlock mpb;
    float nextScan, camW, nextLog; int lastCx = int.MinValue, lastCz = int.MinValue;
    // diagnostics (last scan + running totals)
    int dScanned, dAlfarCells, dWithAurora, dSkipWeight, dSkipHash, dSkipBudget, dProvisional, dRebuilt, totalBuilt, dBuiltSinceLog;
    static readonly int NitsId = Shader.PropertyToID("_DFAuroraNits"), MaxDistId = Shader.PropertyToID("_DFAuroraMaxDist"),
        FadeId = Shader.PropertyToID("_DFFade"), SeedId = Shader.PropertyToID("_DFSeed"), HueId = Shader.PropertyToID("_DFHue");
    public int Active { get; private set; }
    public int Visible { get; private set; }
    public int Live => live.Count;
    public float Nits { get; private set; }
    public static bool On => MirrorHd.On && MirrorVisualSettings.On("alfar_aurora");

    public MirrorHdAurora(Transform parent) { this.parent = parent; }

    static long Key(int x, int z, int s) => (((long)x << 32) ^ (uint)z) * 4 + s;
    static float Hash(int a, int b, int c) { uint h = (uint)(a * 374761393 + b * 668265263 + c * 2246822519u); h = (h ^ (h >> 13)) * 1274126177u; return (h ^ (h >> 16)) / 4294967296f; }

    /// <summary>Alfar weight of a region sample (the rule MirrorAtmosphere uses for its Alfar effects).</summary>
    static float AlfarWeight(in RegionSample s) => Mathf.Clamp01(Mathf.Max(s.alfar * 1.5f, (s.race != null && s.race.Length > 2 ? s.race[2] : 0) * 0.8f));

    /// <summary>Darkfall anchor (start of the path) of a cell slot.</summary>
    static void Anchor(int cx, int cz, int s, out double x, out double z)
    {
        int h = 20 * s;
        x = (cx + 0.12 + 0.76 * Hash(cx, cz, 6 + h)) * CellSize; z = (cz + 0.12 + 0.76 * Hash(cx, cz, 8 + h)) * CellSize;
    }

    /// <summary>The placement rule (Drive and WorldSummary): slot 0 at 0.7 x, slot 1 at 0.25 x the Alfar share (x density).</summary>
    static SlotInfo Rule(int cx, int cz, int s, float density)
    {
        Anchor(cx, cz, s, out double x, out double z);
        var rs = MirrorRegions.Sample(x, z);
        float w = rs.valid ? AlfarWeight(rs) : 0f;
        var si = new SlotInfo { w = w };
        if (w <= MinWeight) { si.why = 1; return si; }
        float p = (s == 0 ? 0.7f : 0.25f) * Mathf.Clamp01(w * 1.6f) * density;
        if (Hash(cx, cz, 7 + 20 * s) >= p) { si.why = 2; return si; }
        si.has = true; si.strength = Mathf.Lerp(0.45f, 1f, Mathf.SmoothStep(0, 1, Mathf.InverseLerp(MinWeight, 0.5f, w)));
        return si;
    }

    /// <summary>Per frame. k = MirrorAtmosphere's environment factor at the camera (not underground x no blizzard x open sky).
    /// day is unused (MirrorLighting decides day / night), ground is unused (the auroras sample the loaded terrain).</summary>
    public void Drive(Vector3 cp, float k, float day, System.Func<Vector3, float> ground)
    {
        if (!tried)
        {
            tried = true;
            var refs = MirrorVisualAssets.Get();
            var sh = refs && refs.aurora ? refs.aurora.shader : Shader.Find("DFMirror/HDRP/Aurora");
            if (sh)
            {
                noise3 = MakeNoise3D(32);
                mat = new Material(sh) { name = "dfm aurora" };
                mat.SetTexture("_NoiseTex", MirrorSky.Noise); mat.SetTexture("_Noise3D", noise3);
                mpb = new MaterialPropertyBlock();
            }
            else Debug.LogWarning("[DFMirror] aurora: shader DFMirror/HDRP/Aurora missing");
            nextLog = Time.unscaledTime + 5f;
        }
        var shift = MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift : Vector3.zero;   // Darkfall = Unity + shift
        double dx0 = cp.x + shift.x, dz0 = cp.z + shift.z;
        int cx = Mathf.FloorToInt((float)(dx0 / CellSize)), cz = Mathf.FloorToInt((float)(dz0 / CellSize));
        bool scan = Time.unscaledTime >= nextScan || cx != lastCx || cz != lastCz;
        if (scan) { var cs = MirrorRegions.Sample(dx0, dz0); camW = cs.valid ? AlfarWeight(cs) : 0f; }

        float env = Mathf.Clamp01(k);
        float strength = Mathf.Clamp(MirrorVisualSettings.Float("alfar_aurora_strength", 1f), 0f, 4f) * env;

        // brightness from the lighting controller: a fraction of the metered mid-grey, ~1.5 at night, a 0.15 trace by day
        var L = MirrorLighting.Current;
        float night = Mathf.Clamp01(L.night), ev;
        bool decided = !string.IsNullOrEmpty(L.clock) || L.evMin != 0f || L.evMax != 0f;   // at night evMin == evMax (one fixed EV)
        if (decided) ev = Mathf.Lerp(0.5f * (L.evMin + L.evMax), L.evMin, night);
        else ev = Mathf.Lerp(MirrorHd.DayEVCentre, MirrorHd.NightEV, night);   // controller not decided yet (first frames)
        float nits = 1.2f * Mathf.Pow(2f, ev) * Mathf.Lerp(0.15f, 1.5f, night) * strength;
        bool on = mat && strength > 0.02f;
        Nits = on ? nits : 0f;
        Shader.SetGlobalFloat(NitsId, Nits);

        var cam = Camera.main;
        float farPlane = cam ? cam.farClipPlane : 4000f;
        float drawDist = Mathf.Clamp(MirrorVisualSettings.Float("alfar_aurora_distance", 1600f), 200f, 6000f);
        float maxD = Mathf.Max(60f, farPlane * 0.95f);   // beyond this the shader pulls the vertices in along their view rays
        Shader.SetGlobalFloat(MaxDistId, maxD);
        if (Time.unscaledTime >= nextLog) { nextLog = Time.unscaledTime + 15f; Log(dx0, dz0, env, night, ev, drawDist, farPlane, maxD, on); }
        if (!on) { Hide(); return; }
        float density = Mathf.Clamp(MirrorVisualSettings.Float("alfar_aurora_density", 1f), 0f, 2f);

        // which cell slots keep a live aurora (rescanned 4x a second and whenever the camera enters another cell)
        if (scan)
        {
            nextScan = Time.unscaledTime + 0.25f; lastCx = cx; lastCz = cz;
            int r = Mathf.CeilToInt(drawDist / CellSize) + 1;
            double keep = drawDist + CellSize, keep2 = keep * keep;
            dScanned = dAlfarCells = dWithAurora = dSkipWeight = dSkipHash = dSkipBudget = 0; want.Clear();
            for (int z = cz - r; z <= cz + r; z++)
                for (int x = cx - r; x <= cx + r; x++)
                {
                    double ccx = (x + 0.5) * CellSize, ccz = (z + 0.5) * CellSize;
                    double dd2 = (ccx - dx0) * (ccx - dx0) + (ccz - dz0) * (ccz - dz0);
                    if (dd2 > keep2) continue;
                    dScanned++; bool alfar = false, any = false;
                    for (int s = 0; s < Slots; s++)
                    {
                        long key = Key(x, z, s);
                        if (!slotInfo.TryGetValue(key, out var si)) { si = Rule(x, z, s, density); slotInfo[key] = si; }
                        if (si.w > MinWeight) alfar = true;
                        if (!si.has) { if (s == 0) { if (si.why == 1) dSkipWeight++; else dSkipHash++; } continue; }
                        any = true;
                        if (live.TryGetValue(key, out var have)) { have.dying = false; continue; }
                        want.Add(((float)System.Math.Sqrt(dd2), x, z, s, si));
                    }
                    if (alfar) dAlfarCells++;
                    if (any) dWithAurora++;
                }
            // nearest first, a few per scan (no hitch when the region comes into view; the 3 s fade-in hides the order)
            want.Sort((a, b) => a.d.CompareTo(b.d));
            int built = 0;
            foreach (var c in want)
            {
                if (built >= 6) { dSkipBudget++; continue; }
                var a = Build(c.x, c.z, c.s, c.si.strength, shift, dx0, dz0, cp.y + shift.y);
                if (a != null) { live[a.key] = a; built++; totalBuilt++; dBuiltSinceLog++; }
            }
            dProvisional = 0;
            foreach (var kv in live)
            {
                var a = kv.Value;
                double ddx = a.ax - dx0, ddz = a.az - dz0;
                if (ddx * ddx + ddz * ddz > keep2 * 1.1) a.dying = true;   // fades out, then released
                if (a.provisional) dProvisional++;
            }
            // provisional builds (no terrain under them when built): rebuild on the real ground once it is loaded, while far away
            scratch.Clear();
            foreach (var kv in live)
            {
                var a = kv.Value;
                if (!a.provisional || a.dying) continue;
                double ddx = a.ax - dx0, ddz = a.az - dz0;
                if (ddx * ddx + ddz * ddz < 300.0 * 300.0) continue;
                if (float.IsNaN(GroundAt(a.ax, a.az, shift))) continue;
                scratch.Add(kv.Key);
            }
            foreach (var key in scratch)
            {
                var old = live[key];
                var a = Build(old.cx, old.cz, old.slot, old.strength, shift, dx0, dz0, cp.y + shift.y);
                if (a == null || a.provisional) { if (a != null) Release(a); continue; }
                a.fade = old.fade; Release(old); live[key] = a; dRebuilt++;
            }
        }

        // per frame: position under the floating origin, LOD mesh, far pull-in bounds, fades
        float dt = Time.unscaledDeltaTime; int n = 0, vis = 0; scratch.Clear();
        foreach (var kv in live)
        {
            var a = kv.Value;
            a.go.transform.position = new Vector3((float)(a.ax - shift.x), -shift.y, (float)(a.az - shift.z));
            if (!a.go.activeSelf) a.go.SetActive(true);
            a.fade = Mathf.MoveTowards(a.fade, a.dying ? 0f : 1f, dt / FadeSeconds);
            if (a.dying && a.fade <= 0f) { scratch.Add(kv.Key); continue; }
            var wb = new Bounds(a.go.transform.position + a.local.center, a.local.size);
            float d = Mathf.Sqrt(wb.SqrDistance(cp));
            float distFade = 1f - Mathf.SmoothStep(0f, 1f, Mathf.InverseLerp(drawDist * 0.8f, drawDist, d));
            distFade *= Mathf.Lerp(1f, 0.6f, Mathf.InverseLerp(maxD, drawDist, d));   // far ones read as distant
            float centreD = Vector3.Distance(cp, wb.center);
            bool wantFar = a.usingFar ? centreD > LodSwitch - LodHyst : centreD > LodSwitch + LodHyst;
            if (wantFar != a.usingFar) { a.usingFar = wantFar; a.mf.sharedMesh = wantFar ? a.far : a.near; }
            // beyond the far plane: the culling box the shader's pulled-in vertices need
            float farthest = Vector3.Distance(cp, wb.center) + wb.extents.magnitude;
            if (farthest > maxD) { a.mr.bounds = PulledIn(wb, cp, maxD); a.boundsOverridden = true; }
            else if (a.boundsOverridden) { a.mr.ResetBounds(); a.boundsOverridden = false; }
            mpb.SetFloat(FadeId, a.fade * distFade * a.strength);
            mpb.SetFloat(SeedId, a.seed);
            mpb.SetFloat(HueId, a.hue);
            a.mr.SetPropertyBlock(mpb);
            n++; if (a.mr.isVisible && distFade > 0.01f) vis++;
        }
        foreach (var key in scratch) { Release(live[key]); live.Remove(key); }
        Active = n; Visible = vis;
    }

    /// <summary>World bounds of a box whose corners are pulled in along their rays from the camera to at most maxD.</summary>
    static Bounds PulledIn(Bounds b, Vector3 cp, float maxD)
    {
        var mn = b.min; var mx = b.max; Bounds o = default; bool first = true;
        for (int i = 0; i < 8; i++)
        {
            var c = new Vector3((i & 1) != 0 ? mx.x : mn.x, (i & 2) != 0 ? mx.y : mn.y, (i & 4) != 0 ? mx.z : mn.z);
            var v = c - cp; float l = v.magnitude; if (l > maxD) c = cp + v * (maxD / l);
            if (first) { o = new Bounds(c, Vector3.zero); first = false; } else o.Encapsulate(c);
        }
        o.Expand(2f);
        return o;
    }

    void Log(double dx0, double dz0, float env, float night, float ev, float drawDist, float farPlane, float maxD, bool on)
    {
        Debug.Log($"[DFMirror] aurora: {(on ? "on" : "off")} at ({dx0:F0}, {dz0:F0}) cam Alfar {camW:F2}, env {env:F2}, night {night:F2}, EV {ev:F2}, nits {Nits:F3}; " +
                  $"built {dBuiltSinceLog} (total {totalBuilt}), live {live.Count}, drawn {Active}, on screen {Visible}, provisional {dProvisional}, rebuilt on terrain {dRebuilt}; " +
                  $"cells scanned {dScanned} ({CellSize:F0} m, {Slots} slots), Alfar cells {dAlfarCells}, with aurora {dWithAurora}, skipped: weight {dSkipWeight}, chance {dSkipHash}, build budget {dSkipBudget}; " +
                  $"draw {drawDist:F0} m, far plane {farPlane:F0} m, pulled in beyond {maxD:F0} m");
        dBuiltSinceLog = 0;
    }

    void Hide()
    {
        foreach (var kv in live) if (kv.Value.go && kv.Value.go.activeSelf) kv.Value.go.SetActive(false);
        Active = 0; Visible = 0;
    }

    static void Release(Aurora a)
    {
        if (a.go) Object.Destroy(a.go);
        if (a.near) Object.Destroy(a.near);
        if (a.far) Object.Destroy(a.far);
    }

    /// <summary>Darkfall ground height at a Darkfall (x, z) from the loaded terrain tiles; NaN where no tile is loaded.</summary>
    static float GroundAt(double x, double z, Vector3 shift)
    {
        float g = MirrorGround.Height((float)(x - shift.x), (float)(z - shift.z), float.NaN);
        return float.IsNaN(g) ? g : g + shift.y;
    }

    Aurora Build(int cx, int cz, int slot, float strength, Vector3 shift, double camX, double camZ, float camGroundY)
    {
        int h = 20 * slot;
        float len = Mathf.Lerp(80f, slot == 1 ? 220f : 170f, Hash(cx, cz, 1 + h)), height = Mathf.Lerp(20f, 48f, Hash(cx, cz, 2 + h));
        float depth = Mathf.Lerp(6f, 14f, Hash(cx, cz, 3 + h));
        float ang = Hash(cx, cz, 4 + h) * Mathf.PI * 2, bend = (Hash(cx, cz, 5 + h) - 0.5f) * 2.2f;
        Anchor(cx, cz, slot, out double x, out double z);
        int segs = Mathf.Clamp(Mathf.RoundToInt(len / 2.5f), 16, 88) & ~1;   // even: the far mesh takes every 2nd point
        var px = new double[segs + 1]; var pz = new double[segs + 1]; var gy = new float[segs + 1]; var side = new Vector3[segs + 1];
        float a = ang; int known = 0;
        for (int s = 0; s <= segs; s++)
        {
            var dir = new Vector3(Mathf.Cos(a), 0, Mathf.Sin(a));
            px[s] = x; pz[s] = z; side[s] = new Vector3(-dir.z, 0, dir.x);
            gy[s] = GroundAt(x, z, shift); if (!float.IsNaN(gy[s])) known++;
            a += bend / segs + (Hash(cx, cz, 100 + s + h * 7) - 0.5f) * 0.2f;
            x += dir.x * (len / segs); z += dir.z * (len / segs);
        }
        // no terrain under it yet (far away, tile not streamed): provisional, on the camera's ground; rebuilt once it loads
        bool provisional = known < segs / 2 + 1;
        if (known == 0) for (int s = 0; s <= segs; s++) gy[s] = camGroundY - 2f;
        else
        {
            float first = float.NaN; for (int s = 0; s <= segs && float.IsNaN(first); s++) first = gy[s];
            for (int s = 0; s <= segs; s++) if (float.IsNaN(gy[s])) gy[s] = s == 0 ? first : gy[s - 1];
        }
        // the curtain hangs over the ground: a smoothed base line, never below the ground under it
        var gs = new float[segs + 1];
        for (int s = 0; s <= segs; s++) { float sum = 0, wsum = 0; for (int j = -3; j <= 3; j++) { int q = Mathf.Clamp(s + j, 0, segs); float w = 4 - Mathf.Abs(j); sum += gy[q] * w; wsum += w; } gs[s] = Mathf.Max(sum / wsum, gy[s]); }
        double ax = px[segs / 2], az = pz[segs / 2];   // anchor: vertices are small offsets from it
        int lseed = Mathf.FloorToInt(Hash(cx, cz, 9 + h) * 100000f);
        var nearMesh = MakeMesh(px, pz, gs, side, segs, 1, ax, az, height, depth, len, lseed, null, "dfm aurora near");
        var farMesh = MakeMesh(px, pz, gs, side, segs, 2, ax, az, height, depth, len, lseed, FarLayers, "dfm aurora far");
        var go = new GameObject($"Mirror aurora {cx},{cz}.{slot}") { layer = MirrorHdFlames.FlameLayer };   // skipped by the reflection probe
        go.transform.SetParent(parent, false);
        go.transform.position = new Vector3((float)(ax - shift.x), -shift.y, (float)(az - shift.z));
        var mf = go.AddComponent<MeshFilter>(); mf.sharedMesh = nearMesh;
        var mr = go.AddComponent<MeshRenderer>(); mr.sharedMaterial = mat;
        mr.shadowCastingMode = ShadowCastingMode.Off; mr.receiveShadows = false; mr.motionVectorGenerationMode = MotionVectorGenerationMode.ForceNoMotion;
        mr.lightProbeUsage = LightProbeUsage.Off; mr.reflectionProbeUsage = ReflectionProbeUsage.Off;
        return new Aurora
        {
            key = Key(cx, cz, slot), cx = cx, cz = cz, slot = slot, ax = ax, az = az, strength = strength,
            seed = Hash(cx, cz, 10 + h), hue = Hash(cx, cz, 11 + h), go = go, mf = mf, mr = mr, near = nearMesh, far = farMesh,
            local = nearMesh.bounds, provisional = provisional,
        };
    }

    /// <summary>One aurora mesh: per layer a ribbon along the path, offset across it. uv0 = (metres along / 10, height 0..1),
    /// uv1 = (fraction along, layer 0..1, kept by the far mesh 0/1, layer phase 0..1), normal = across the curtain.</summary>
    static Mesh MakeMesh(double[] px, double[] pz, float[] gs, Vector3[] side, int segs, int step, double ax, double az,
                         float height, float depth, float len, int lseed, int[] onlyLayers, string name)
    {
        var verts = new List<Vector3>(); var norms = new List<Vector3>(); var uv0 = new List<Vector2>(); var uv1 = new List<Vector4>(); var tris = new List<int>();
        for (int l = 0; l < Layers; l++)
        {
            if (onlyLayers != null && System.Array.IndexOf(onlyLayers, l) < 0) continue;
            bool kept = System.Array.IndexOf(FarLayers, l) >= 0;
            float lt = (float)l / (Layers - 1);                      // 0..1 across the stack
            float off = (lt - 0.5f) * depth * Mathf.Lerp(0.8f, 1.2f, Hash(l, lseed, 14));
            float hl = height * (0.75f + 0.45f * (1f - Mathf.Abs(lt - 0.5f) * 2f)) * Mathf.Lerp(0.9f, 1.1f, Hash(l, lseed, 11));   // inner sheets taller
            float lift = 0.4f + 1.4f * Hash(l, lseed, 12);
            float phase = Hash(l, lseed, 13);
            int b0 = verts.Count;
            for (int s = 0; s <= segs; s += step)
            {
                float u = (float)s / segs;
                var o = side[s] * off;
                var p = new Vector3((float)(px[s] - ax) + o.x, gs[s] + lift, (float)(pz[s] - az) + o.z);
                verts.Add(p); verts.Add(p + Vector3.up * hl);
                norms.Add(side[s]); norms.Add(side[s]);
                uv0.Add(new Vector2(u * len / 10f, 0)); uv0.Add(new Vector2(u * len / 10f, 1));
                var w1 = new Vector4(u, lt, kept ? 1 : 0, phase); uv1.Add(w1); uv1.Add(w1);
            }
            int cols = segs / step + 1;
            for (int c = 1; c < cols; c++) { int b = b0 + (c - 1) * 2; tris.Add(b); tris.Add(b + 1); tris.Add(b + 2); tris.Add(b + 1); tris.Add(b + 3); tris.Add(b + 2); }
        }
        var mesh = new Mesh { name = name };
        mesh.SetVertices(verts); mesh.SetNormals(norms); mesh.SetUVs(0, uv0); mesh.SetUVs(1, uv1); mesh.SetTriangles(tris, 0);
        mesh.RecalculateBounds(); var bb = mesh.bounds; bb.Expand(new Vector3(30, 6, 30)); mesh.bounds = bb;   // room for the snake waves (~13 m each side)
        mesh.UploadMeshData(true);
        return mesh;
    }

    /// <summary>Tileable 3D value-noise fbm (R8, 32^3, 3 octaves): the gas density of the curtains.</summary>
    static Texture3D MakeNoise3D(int n)
    {
        var t = new Texture3D(n, n, n, TextureFormat.R8, false) { name = "dfm aurora gas noise", wrapMode = TextureWrapMode.Repeat, filterMode = FilterMode.Bilinear };
        var px = new byte[n * n * n];
        float Lattice(int x, int y, int z, int p) { x = ((x % p) + p) % p; y = ((y % p) + p) % p; z = ((z % p) + p) % p; return Hash(x * 7 + 1, y * 13 + 3, z * 29 + p); }
        float Value(float x, float y, float z, int p)
        {
            int x0 = Mathf.FloorToInt(x), y0 = Mathf.FloorToInt(y), z0 = Mathf.FloorToInt(z);
            float fx = x - x0, fy = y - y0, fz = z - z0; fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy); fz = fz * fz * (3 - 2 * fz);
            float c00 = Mathf.Lerp(Lattice(x0, y0, z0, p), Lattice(x0 + 1, y0, z0, p), fx), c10 = Mathf.Lerp(Lattice(x0, y0 + 1, z0, p), Lattice(x0 + 1, y0 + 1, z0, p), fx);
            float c01 = Mathf.Lerp(Lattice(x0, y0, z0 + 1, p), Lattice(x0 + 1, y0, z0 + 1, p), fx), c11 = Mathf.Lerp(Lattice(x0, y0 + 1, z0 + 1, p), Lattice(x0 + 1, y0 + 1, z0 + 1, p), fx);
            return Mathf.Lerp(Mathf.Lerp(c00, c10, fy), Mathf.Lerp(c01, c11, fy), fz);
        }
        for (int z = 0; z < n; z++)
            for (int y = 0; y < n; y++)
                for (int x = 0; x < n; x++)
                {
                    float v = 0, amp = 0.55f, sum = 0; int p = 4;
                    for (int o = 0; o < 3; o++) { v += Value(x * p / (float)n, y * p / (float)n, z * p / (float)n, p) * amp; sum += amp; amp *= 0.5f; p *= 2; }
                    px[(z * n + y) * n + x] = (byte)Mathf.Clamp(Mathf.RoundToInt(v / sum * 255f), 0, 255);
                }
        t.SetPixelData(px, 0); t.Apply(false, true);
        return t;
    }

    /// <summary>Diagnostics: the whole map's aurora slots (same rule as Drive). Cells with any Alfar share, auroras, mean
    /// strength, and the Darkfall bounding box of the auroras.</summary>
    public static string WorldSummary()
    {
        int alfarCells = 0, auroras = 0; float sumS = 0; double x0 = 1e9, x1 = -1e9, z0 = 1e9, z1 = -1e9;
        int n = Mathf.CeilToInt(16384f / CellSize);
        float density = Mathf.Clamp(MirrorVisualSettings.Float("alfar_aurora_density", 1f), 0f, 2f);
        for (int z = -n; z < n; z++)
            for (int x = -n; x < n; x++)
            {
                bool alfar = false;
                for (int s = 0; s < Slots; s++)
                {
                    var si = Rule(x, z, s, density);
                    if (si.w > MinWeight) alfar = true;
                    if (!si.has) continue;
                    auroras++; sumS += si.strength;
                    x0 = System.Math.Min(x0, x * CellSize); x1 = System.Math.Max(x1, (x + 1) * CellSize); z0 = System.Math.Min(z0, z * CellSize); z1 = System.Math.Max(z1, (z + 1) * CellSize);
                }
                if (alfar) alfarCells++;
            }
        return $"{alfarCells} Alfar cells of {CellSize} m, {auroras} auroras (mean strength {(auroras > 0 ? sumS / auroras : 0):F2}), Darkfall x {x0:F0}..{x1:F0}, z {z0:F0}..{z1:F0}";
    }

    /// <summary>Diagnostics: auroras (rule only, no terrain) around a Darkfall point: within r1, within r2.</summary>
    public static void CountAround(double px, double pz, float r1, float r2, out int n1, out int n2)
    {
        n1 = n2 = 0;
        float density = Mathf.Clamp(MirrorVisualSettings.Float("alfar_aurora_density", 1f), 0f, 2f);
        int cx = Mathf.FloorToInt((float)(px / CellSize)), cz = Mathf.FloorToInt((float)(pz / CellSize)), r = Mathf.CeilToInt(r2 / CellSize) + 1;
        for (int z = cz - r; z <= cz + r; z++)
            for (int x = cx - r; x <= cx + r; x++)
                for (int s = 0; s < Slots; s++)
                {
                    if (!Rule(x, z, s, density).has) continue;
                    Anchor(x, z, s, out double ax, out double az);
                    double d = System.Math.Sqrt((ax - px) * (ax - px) + (az - pz) * (az - pz));
                    if (d <= r1) n1++;
                    if (d <= r2) n2++;
                }
    }

    public void Destroy()
    {
        foreach (var kv in live) Release(kv.Value);
        live.Clear(); slotInfo.Clear();
        if (noise3) Object.Destroy(noise3);
    }
}
