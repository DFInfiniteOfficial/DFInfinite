// Whole-world streaming for the mirror (DFMirror_World.unity = World.unity + the mirror rig).
// Replaces DFWorldStreamer's own loop (that component stays on the same object, disabled, as the holder of the tile list and
// of worldShift, which MirrorOrigin.ToUnity subtracts for the camera, actors, parts, effects and the first-person layer).
//
// - Follows the CLIENT camera (absolute Darkfall doubles from MirrorReader, in-world frames only), not a Unity transform,
//   so it runs before MirrorCamera (-900) and the camera / actors are placed with the shift of this frame.
// - Floating origin: when the camera is more than recentreDistance (horizontal) from the Unity origin, worldShift jumps to
//   the camera rounded to 1024 m and every loaded tile root moves by the same amount (y never shifts).
// - Loads tiles nearest-first, at most maxPendingLoads at a time (a teleport never waits behind stale far tiles), unloads
//   beyond unloadRadius. Tile cameras / suns / volumes / probes are deactivated the moment a tile arrives.
// - Cover: until every tile within readyRadius of the camera is loaded (and 2 frames old), a screen-space cover hides the
//   world: the last good frame (rendered once from the old pose when the camera jumps), or black before the first one.
//   It fades out over coverFadeSeconds. The client's UI overlay (sorting order 32767) stays above it.
//
// - ROUND2 perf (2026-10-26): load / unload radii follow the camera far plane (the client's fogged far is ~380 m; 1600 / 2600 m
//   kept up to ~30 tiles = ~60k renderers resident after some walking, the FPS decay after the 2nd area of the live session):
//   load = clamp(far + 650, 1000, 1600), unload = load + 450, unless given on the command line. Tiles arrive already stripped
//   by the build (MirrorTileInfo, DFMirrorSceneProcessor) so OnLoaded only shifts them.
//
// - AUDIT3 W4-A (2026-10-27): dungeon level pages (<tile>_dungeon1.lvl, ~2 km under their surface tile, no terrain) are
//   streamed as their own scenes (Assets/DFMirror/Dungeons/Scenes, built by DFMirrorDungeons from Tools\dungeons): registry
//   Resources/DFMirrorDungeons.txt = scene + Darkfall LevelBoundingSphere. Loaded when the camera is within dungeonLoadMargin of
//   the sphere (3D distance: the surface above never loads its dungeon), unloaded beyond dungeonUnloadMargin, required for
//   "ready" (and the cover) while the eye is inside the sphere. Jumps are measured in 3D (a dungeon portal is a 2 km drop).
// - AUDIT3 W4-A / U3: header flags bit6 (clientScene: the client draws this frame itself and hides the Unity window): no
//   streaming work at all while it is set (MirrorPerf drops to 5 fps meanwhile).
// - AUDIT3 U2: Recentre also moves the roots of tiles that are still being dismantled (no ghost tile after an origin shift).
//   U4: the scene reflection probe is re-rendered on "ready" only while it is enabled (MirrorEnvProbe disables it).
//
// Command line: -dfMirrorLoadRadius m, -dfMirrorUnloadRadius m, -dfMirrorReadyRadius m, -dfMirrorNoCover, -dfMirrorNoDungeons
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.SceneManagement;
using UnityEngine.UI;

[DefaultExecutionOrder(-950)]
[RequireComponent(typeof(DFWorldStreamer))]
public class MirrorWorldStreamer : MonoBehaviour
{
    public static MirrorWorldStreamer Instance { get; private set; }

    [Tooltip("Load tiles whose square is within this distance of the camera (m). Follows the far plane when autoRadius.")] public float loadRadius = 1000;
    [Tooltip("Unload tiles beyond this distance (m).")] public float unloadRadius = 1450;
    [Tooltip("Load radius = clamp(far plane + autoRadiusMargin, autoRadiusMin, autoRadiusMax); unload = load + autoUnloadExtra.")] public bool autoRadius = true;
    public float autoRadiusMargin = 650, autoRadiusMin = 1000, autoRadiusMax = 1600, autoUnloadExtra = 450;
    [Tooltip("Tiles within this distance must be loaded before the world is shown (m).")] public float readyRadius = 450;
    [Tooltip("Re-centre when the camera is this far from the Unity origin (m).")] public float recentreDistance = 2048;
    public int maxPendingLoads = 3;
    public float coverFadeSeconds = 0.35f;
    [Tooltip("Show the world anyway after this long without the required tiles (s).")] public float readyTimeoutSeconds = 30;
    public bool cover = true;
    [Tooltip("A camera move larger than this in one frame counts as a jump (m).")] public float jumpDistance = 250;

    public bool Ready { get; private set; }
    public float CoverAlpha { get; private set; } = 1;
    public int LoadedCount => loaded.Count;
    public int PendingCount => pending.Count;
    public int RequiredCount { get; private set; }
    public int RequiredLoaded { get; private set; }
    public bool HasCamera => havePos;
    public double CamX => camX;
    public double CamZ => camZ;
    /// <summary>The held frame shown under the cover (null = black). Exposed for tests.</summary>
    public RenderTexture HoldTexture => hold;
    public int Recentres { get; private set; }
    public float LastReadySeconds { get; private set; }

    DFWorldStreamer world;
    readonly Dictionary<string, Scene> loaded = new Dictionary<string, Scene>();
    readonly Dictionary<string, int> loadedFrame = new Dictionary<string, int>();
    readonly HashSet<string> pending = new HashSet<string>();
    readonly List<(float d, string scene)> candidates = new List<(float, string)>();
    bool havePos; double camX, camY, camZ;

    // ---- W4-A dungeons --------------------------------------------------------------------------------------------
    public struct Dungeon { public string scene; public double cx, cy, cz; public float radius; public bool creator; }
    readonly List<Dungeon> dungeons = new List<Dungeon>();
    [Tooltip("Load a dungeon scene when the camera is this close to its bounding sphere (m, 3D).")] public float dungeonLoadMargin = 150;
    [Tooltip("Unload a dungeon scene beyond this distance from its sphere (m, 3D).")] public float dungeonUnloadMargin = 400;
    [Tooltip("The dungeon is required for 'ready' (cover) while the eye is this close to / inside its sphere (m).")] public float dungeonReadyMargin = 25;
    public IReadOnlyList<Dungeon> Dungeons => dungeons;
    /// <summary>Scene name of the dungeon whose sphere holds the camera (null = none).</summary>
    public string InDungeon { get; private set; }
    // ---- 2026-10-31 HDRP character creator ----------------------------------------------------------------------------
    // The creator page (zz_charcreator.lvl) is its own scene (Assets/DFMirror/Creator, DFMirrorDungeons.BuildCreator; registry
    // Resources/DFMirrorCreator.txt, same format). It sits INSIDE the world (-1872 284 1872, r 729) on its own terrain below the
    // world tile's ground (O15 is flat at ~226 m there, the creator stage at ~219 m), so it never loads by distance: only while
    // the client's header bit7 (creatorScene) says the eye is in the creator page. Meanwhile no world tile is loaded or required.
    // The client only stops drawing the creator itself (bit6) when this build declares it (DFMirrorScenes.txt next to the exe).
    /// <summary>Header bit7 and this build has the creator scene: world tiles are off, the creator scene is the ground.</summary>
    public bool CreatorMode { get; private set; }
    /// <summary>Scene name of the creator scene while the eye is inside its sphere in creator mode (null = none).</summary>
    public string InCreator { get; private set; }
    public bool HasCreatorScene { get; private set; }
    public bool IsLoaded(string scene) => loaded.ContainsKey(scene);
    public double CamY => camY;
    /// <summary>bit6 client scene seen in the last Update (streaming paused).</summary>
    public bool ClientScenePaused { get; private set; }

    void LoadDungeonRegistry()
    {
        dungeons.Clear(); HasCreatorScene = false;
        if (!MirrorArgs.Has("-dfMirrorNoCreator")) LoadRegistry("DFMirrorCreator", true);
        if (MirrorArgs.Has("-dfMirrorNoDungeons")) return;
        LoadRegistry("DFMirrorDungeons", false);
    }

    void LoadRegistry(string resource, bool creator)
    {
        var ta = Resources.Load<TextAsset>(resource);
        if (!ta) return;
        var inv = System.Globalization.CultureInfo.InvariantCulture;
        int missing = 0;
        foreach (var raw in ta.text.Split('\n'))
        {
            var line = raw.Trim();
            if (line.Length == 0 || line[0] == '#') continue;
            var f = line.Split(' ');
            if (f.Length < 5) continue;
            if (!Application.CanStreamedLevelBeLoaded(f[0])) { missing++; continue; }   // scene not in this build
            dungeons.Add(new Dungeon { scene = f[0], cx = double.Parse(f[1], inv), cy = double.Parse(f[2], inv), cz = double.Parse(f[3], inv), radius = float.Parse(f[4], inv), creator = creator });
            if (creator) HasCreatorScene = true;
        }
        Resources.UnloadAsset(ta);
        int n = 0; foreach (var d in dungeons) if (d.creator == creator) n++;
        Debug.Log($"[DFMirror] world: {n} {(creator ? "creator" : "dungeon")} scenes in this build{(missing > 0 ? $" ({missing} registered but not built)" : "")}");
    }

    float DungeonDistance(in Dungeon d)
    {
        if (d.creator && !CreatorMode) return float.MaxValue;   // the creator scene only exists while the client is in the creator
        double dx = camX - d.cx, dy = camY - d.cy, dz = camZ - d.cz;
        return Mathf.Max(0, (float)System.Math.Sqrt(dx * dx + dy * dy + dz * dz) - d.radius);
    }
    float notReadySince;
    int unloadsSinceCleanup;
    bool librariesWarm;
    public int CollidersStripped { get; private set; }
    /// <summary>Frame / name of the last tile activation (MirrorPerf names it in its hitch lines).</summary>
    public int LastActivationFrame { get; private set; } = -100;
    public string LastActivation { get; private set; }
    public int LastRecentreFrame { get; private set; } = -100;
    Canvas coverCanvas; RawImage coverImage; RenderTexture hold;
    ReflectionProbe probe;

    void Awake()
    {
        Instance = this;
        world = GetComponent<DFWorldStreamer>();
        world.enabled = false;               // its Update/Start must not run: we own loading and the shift
        MirrorOrigin.Streamer = world;
        if (MirrorArgs.Get("-dfMirrorLoadRadius") != null) autoRadius = false;
        loadRadius = MirrorArgs.GetFloat("-dfMirrorLoadRadius", loadRadius);
        unloadRadius = Mathf.Max(MirrorArgs.GetFloat("-dfMirrorUnloadRadius", loadRadius + autoUnloadExtra), loadRadius + 300);
        readyRadius = MirrorArgs.GetFloat("-dfMirrorReadyRadius", readyRadius);
        if (MirrorArgs.Has("-dfMirrorNoCover")) cover = false;
        SceneManager.sceneLoaded += OnLoaded;
        probe = FindFirstObjectByType<ReflectionProbe>();
        // time-sliced re-render (one face per frame) instead of all six faces + mips in one frame (audit M6)
        if (probe) probe.timeSlicingMode = UnityEngine.Rendering.ReflectionProbeTimeSlicingMode.IndividualFaces;
        notReadySince = Time.unscaledTime;
        Application.backgroundLoadingPriority = ThreadPriority.High;
        LoadDungeonRegistry();
    }

    void OnDestroy()
    {
        SceneManager.sceneLoaded -= OnLoaded;
        if (Instance == this) Instance = null;
        if (hold) { hold.Release(); Destroy(hold); }
        if (coverCanvas) Destroy(coverCanvas.gameObject);
    }

    static float Distance(double px, double pz, DFWorldStreamer.Tile t)
    {
        double dx = System.Math.Max(System.Math.Max(t.corner.x - px, 0), px - (t.corner.x + 1024));
        double dz = System.Math.Max(System.Math.Max(t.corner.z - pz, 0), pz - (t.corner.z + 1024));
        return (float)System.Math.Sqrt(dx * dx + dz * dz);
    }

    void Update()
    {
        var r = MirrorReader.Instance;
        // W4-A / U3: the client draws this frame itself (bit6) and hides our window - no streaming work meanwhile
        bool clientScene = r && r.ClientSceneActive;
        if (clientScene != ClientScenePaused) { ClientScenePaused = clientScene; Debug.Log($"[DFMirror] world: client scene {(clientScene ? "on - streaming paused" : "off - streaming resumed")}"); }
        if (clientScene) { UpdateCover(); return; }
        double jump = 0;
        if (r && r.HasFrame && r.Current.InWorld)
        {
            if (!havePos) notReadySince = Time.unscaledTime;
            else { double jx = r.Current.camX - camX, jy = r.Current.camY - camY, jz = r.Current.camZ - camZ; jump = System.Math.Sqrt(jx * jx + jy * jy + jz * jz); }
            camX = r.Current.camX; camY = r.Current.camY; camZ = r.Current.camZ; havePos = true;
        }
        if (!havePos) { UpdateCover(); return; }
        bool creatorMode = HasCreatorScene && r && r.HasFrame && r.Current.CreatorScene;
        if (creatorMode != CreatorMode)
        {
            CreatorMode = creatorMode;
            // a switch is always a jump (login / character list -> creator, creator -> starting town): cover with the last frame and
            // take the old ground down at once (DismantleStep is not time-sliced while not Ready)
            if (Ready) { Ready = false; notReadySince = Time.unscaledTime; HoldPreviousFrame(); Application.backgroundLoadingPriority = ThreadPriority.High; }
            Debug.Log($"[DFMirror] world: creator mode {(creatorMode ? "on - world tiles off, creator scene on" : "off - world tiles back")} at ({camX:F0}, {camY:F0}, {camZ:F0})");
        }
        if (autoRadius) FollowFarPlane();
        // the character / parts libraries reference every imported prefab, mesh and texture and load synchronously on first use
        // (a long stall mid-play on the first actor): load them now, while the cover still hides the world (WAVE-B 2026-10-26)
        if (!librariesWarm && !Ready)
        {
            librariesWarm = true;
            var sw = System.Diagnostics.Stopwatch.StartNew();
            MirrorCharacterLibrary.Find("");
            var lib = MirrorPartLibrary.Instance;
            Debug.Log($"[DFMirror] world: character / part libraries loaded under the cover in {sw.ElapsedMilliseconds} ms");
        }

        // tiles the camera needs right now (checked before anything moves, so a jump can still render the old view)
        int req = 0, reqOk = 0; bool underMissing = false;
        foreach (var t in world.tiles)
        {
            float d = CreatorMode ? float.MaxValue : Distance(camX, camZ, t);
            if (d > readyRadius) continue;
            req++;
            if (loadedFrame.TryGetValue(t.scene, out int f) && Time.frameCount - f >= 2) reqOk++;
            else if (d <= 0) underMissing = true;
        }
        string inDungeon = null, inCreator = null;
        foreach (var dg in dungeons)
        {
            float d = DungeonDistance(dg);
            if (d > dungeonReadyMargin) continue;
            if (d <= 0) { if (dg.creator) inCreator = dg.scene; else inDungeon = dg.scene; }
            req++;
            if (loadedFrame.TryGetValue(dg.scene, out int f) && Time.frameCount - f >= 2) reqOk++;
            else underMissing = true;   // the dungeon around the eye is missing: cover, like missing ground
        }
        if (inCreator != InCreator) { InCreator = inCreator; Debug.Log($"[DFMirror] world: camera {(inCreator != null ? "entered creator scene " + inCreator : "left the creator scene")} at ({camX:F0}, {camY:F0}, {camZ:F0})"); }
        if (inDungeon != InDungeon) { InDungeon = inDungeon; Debug.Log($"[DFMirror] world: camera {(inDungeon != null ? "entered dungeon " + inDungeon : "left the dungeon")} at ({camX:F0}, {camY:F0}, {camZ:F0})"); }
        RequiredCount = req; RequiredLoaded = reqOk;
        bool ok = reqOk == req;
        // cover again only for a jump (teleport / respawn) or when the ground under the camera is missing - never for a
        // nearby tile that is still loading while walking
        if (!ok && Ready && (jump > jumpDistance || underMissing))
        {
            Ready = false; notReadySince = Time.unscaledTime;
            HoldPreviousFrame();
            Application.backgroundLoadingPriority = ThreadPriority.High;
            Debug.Log($"[DFMirror] world: camera jumped to ({camX:F0}, {camZ:F0}), {req - reqOk} of {req} nearby tiles missing - holding the last frame");
        }

        // floating origin
        var s = world.worldShift;
        double ux = camX - s.x, uz = camZ - s.z;
        if (ux * ux + uz * uz > (double)recentreDistance * recentreDistance)
            Recentre(new Vector3((float)(System.Math.Round(ux / 1024) * 1024), 0, (float)(System.Math.Round(uz / 1024) * 1024)));

        // unload far, load near (nearest first)
        candidates.Clear();
        foreach (var t in world.tiles)
        {
            float d = CreatorMode ? float.MaxValue : Distance(camX, camZ, t);
            if (d < loadRadius) { if (!loaded.ContainsKey(t.scene) && !pending.Contains(t.scene)) candidates.Add((d, t.scene)); }
            else if (d > unloadRadius && loaded.TryGetValue(t.scene, out var sc))
            {
                loaded.Remove(t.scene); loadedFrame.Remove(t.scene);
                Dismantle(sc);
                unloadsSinceCleanup++;
            }
        }
        foreach (var dg in dungeons)
        {
            float d = DungeonDistance(dg);
            // the dungeon around the eye sorts before every tile (it is the ground under the camera)
            if (d < dungeonLoadMargin) { if (!loaded.ContainsKey(dg.scene) && !pending.Contains(dg.scene)) candidates.Add((d <= 0 ? -1 : d, dg.scene)); }
            else if (d > dungeonUnloadMargin && loaded.TryGetValue(dg.scene, out var sc))
            {
                loaded.Remove(dg.scene); loadedFrame.Remove(dg.scene);
                Dismantle(sc);
                unloadsSinceCleanup++;
            }
        }
        DismantleStep();
        if (candidates.Count > 0 && pending.Count < maxPendingLoads)
        {
            candidates.Sort((a, b) => a.d.CompareTo(b.d));
            for (int i = 0; i < candidates.Count && pending.Count < maxPendingLoads; i++)
            {
                pending.Add(candidates[i].scene);
                SceneManager.LoadSceneAsync(candidates[i].scene, LoadSceneMode.Additive);
            }
        }

        if (!Ready && (ok || Time.unscaledTime - notReadySince > readyTimeoutSeconds))
        {
            Ready = true;
            LastReadySeconds = Time.unscaledTime - notReadySince;
            Application.backgroundLoadingPriority = ThreadPriority.BelowNormal;
            if (probe && probe.isActiveAndEnabled)   // U4: MirrorEnvProbe disables the scene probe (it renders its own)
            {
                var c = Camera.main;
                probe.transform.position = MirrorOrigin.ToUnity(camX, c ? c.transform.position.y : 300, camZ);
                if (probe.mode == UnityEngine.Rendering.ReflectionProbeMode.Realtime) probe.RenderProbe();
            }
            Debug.Log($"[DFMirror] world ready at ({camX:F0}, {camY:F0}, {camZ:F0}){(InDungeon != null ? " in dungeon " + InDungeon : "")} after {LastReadySeconds:F1}s{(ok ? "" : " (TIMEOUT)")}: {loaded.Count} tiles loaded, {pending.Count} pending, shift {world.worldShift}");
            if (unloadsSinceCleanup > 0) { unloadsSinceCleanup = 0; Resources.UnloadUnusedAssets(); }   // the cover is still opaque this frame
        }
        // Asset housekeeping never during normal play (a 45+ ms hitch that grows with play time): only while a client load
        // screen is up, or as a last resort after very many tile unloads (WAVE-B 2026-10-26; was every 24 unloads)
        else if (Ready && unloadsSinceCleanup > 0 && ((r && r.HasFrame && !r.Current.InWorld && unloadsSinceCleanup >= 8) || unloadsSinceCleanup >= 400))
        { Debug.Log($"[DFMirror] world: releasing unused assets after {unloadsSinceCleanup} tile unloads"); unloadsSinceCleanup = 0; Resources.UnloadUnusedAssets(); }
        UpdateCover();
    }

    // the far plane the camera gets THIS frame (MirrorCamera runs after us): the client's far, or -dfMirrorMinFar when larger
    static readonly float minFar = MirrorArgs.GetFloat("-dfMirrorMinFar", 0);
    void FollowFarPlane()
    {
        var r = MirrorReader.Instance;
        float far = r && r.HasFrame && r.Current.far > r.Current.near && r.Current.near > 0 ? Mathf.Max(r.Current.far, minFar) : (Camera.main ? Camera.main.farClipPlane : autoRadiusMax);
        float want = Mathf.Clamp(far + autoRadiusMargin, autoRadiusMin, autoRadiusMax);
        if (Mathf.Abs(want - loadRadius) < 50) return;
        loadRadius = want; unloadRadius = want + autoUnloadExtra;
        Debug.Log($"[DFMirror] world: far plane {far:F0} m -> load radius {loadRadius:F0} m, unload {unloadRadius:F0} m");
    }

    // ROUND2 perf: a tile leaving the unload radius (beyond the far plane, invisible) is taken apart a few root objects per frame
    // and only then unloaded; UnloadSceneAsync alone destroys its ~1400 objects + terrain in one frame (50-90 ms hitches while
    // walking in the 2026-10-26 soak test). During a jump (cover up) everything goes at once.
    [Tooltip("Root objects of an unloading tile destroyed per frame while the world is shown.")] public int dismantleRootsPerFrame = 12;
    readonly List<(Scene scene, GameObject[] roots, int next)> dismantling = new List<(Scene, GameObject[], int)>();
    public int UnloadingCount => dismantling.Count;
    public int LastUnloadFrame { get; private set; } = -100;

    void Dismantle(Scene sc)
    {
        if (!sc.isLoaded) { SceneManager.UnloadSceneAsync(sc); return; }
        dismantling.Add((sc, sc.GetRootGameObjects(), 0));
    }

    void DismantleStep()
    {
        if (dismantling.Count == 0) return;
        bool fast = !Ready || CoverAlpha > 0;
        var (sc, roots, next) = dismantling[0];
        int end = fast ? roots.Length : Mathf.Min(roots.Length, next + Mathf.Max(1, dismantleRootsPerFrame));
        for (int i = next; i < end; i++) if (roots[i]) Destroy(roots[i]);
        LastUnloadFrame = Time.frameCount;
        if (end < roots.Length) { dismantling[0] = (sc, roots, end); return; }
        dismantling.RemoveAt(0);
        if (sc.isLoaded) SceneManager.UnloadSceneAsync(sc);
    }

    void Recentre(Vector3 shift)
    {
        world.worldShift += shift;
        foreach (var sc in loaded.Values)
            if (sc.isLoaded) foreach (var root in sc.GetRootGameObjects()) root.transform.position -= shift;
        // U2: a tile being taken apart keeps its not-yet-destroyed roots in the old frame otherwise (ghost tile near the camera)
        int ghosts = 0;
        foreach (var (_, roots, next) in dismantling)
            for (int i = next; i < roots.Length; i++) if (roots[i]) { roots[i].transform.position -= shift; ghosts++; }
        if (ghosts > 0) Debug.Log($"[DFMirror] world: origin shift also moved {ghosts} roots of {dismantling.Count} unloading tile(s)");
        Recentres++; LastRecentreFrame = Time.frameCount;
        Debug.Log($"[DFMirror] world: floating origin now {world.worldShift}");
    }

    void OnLoaded(Scene s, LoadSceneMode mode)
    {
        if (!pending.Remove(s.name)) return;
        LastActivationFrame = Time.frameCount; LastActivation = s.name;
        var roots = s.GetRootGameObjects();
        MirrorTileInfo info = null;
        foreach (var root in roots) if (root.TryGetComponent(out info)) break;
        if (info)
        {
            // stripped at build time (DFMirrorSceneProcessor): only terrain settings + the floating-origin shift
            CollidersStripped += info.strippedColliders;
            if (info.terrains != null) foreach (var t in info.terrains) if (t) { t.groupingID = 1; t.allowAutoConnect = true; MirrorQuality.ApplyTerrain(t); }
            foreach (var root in roots) root.transform.position -= world.worldShift;
            loaded[s.name] = s;
            loadedFrame[s.name] = Time.frameCount;
            return;
        }
        foreach (var root in roots)
        {
            // each tile carries its own camera / sun / post volume / probe for standalone viewing: switch them off NOW
            // (Destroy is deferred to the end of the frame, a tile camera would otherwise render this frame)
            foreach (var c in root.GetComponentsInChildren<Camera>(true)) { c.enabled = false; c.gameObject.SetActive(false); Destroy(c.gameObject); }
            foreach (var l in root.GetComponentsInChildren<Light>(true)) if (l.type == LightType.Directional) { l.enabled = false; l.gameObject.SetActive(false); Destroy(l.gameObject); }
            foreach (var v in root.GetComponentsInChildren<UnityEngine.Rendering.Volume>(true)) { v.enabled = false; Destroy(v.gameObject); }
            foreach (var p in root.GetComponentsInChildren<ReflectionProbe>(true)) { p.enabled = false; Destroy(p.gameObject); }
            foreach (var a in root.GetComponentsInChildren<AudioListener>(true)) Destroy(a);
            foreach (var t in root.GetComponentsInChildren<Terrain>(true)) { t.groupingID = 1; t.allowAutoConnect = true; MirrorQuality.ApplyTerrain(t); }
            // the mirror uses no physics: tile colliders only cost cooking on load and broadphase re-insertion on every
            // floating-origin shift (audit M7; 240 "TerrainCollider: MeshCollider is not supported" warnings in Build3)
            foreach (var c in root.GetComponentsInChildren<Collider>(true)) { c.enabled = false; Destroy(c); CollidersStripped++; }
            root.transform.position -= world.worldShift;
        }
        loaded[s.name] = s;
        loadedFrame[s.name] = Time.frameCount;
    }

    // ---- cover -----------------------------------------------------------------------------------------------------
    void EnsureCover()
    {
        if (coverCanvas) return;
        var go = new GameObject("DFMirror World Cover");
        DontDestroyOnLoad(go);
        coverCanvas = go.AddComponent<Canvas>();
        coverCanvas.renderMode = RenderMode.ScreenSpaceOverlay;
        coverCanvas.sortingOrder = 32000; // below MirrorUiOverlay (32767): the client's UI / load screen stays visible
        var img = new GameObject("Image"); img.transform.SetParent(go.transform, false);
        coverImage = img.AddComponent<RawImage>();
        coverImage.raycastTarget = false;
        var rt = coverImage.rectTransform; rt.anchorMin = Vector2.zero; rt.anchorMax = Vector2.one; rt.offsetMin = rt.offsetMax = Vector2.zero;
    }

    /// <summary>Render the main camera once from its current (old) pose into the hold texture.</summary>
    void HoldPreviousFrame()
    {
        if (!cover) return;
        if (CoverAlpha > 0.01f) return; // already covering: keep the current hold image
        var cam = Camera.main;
        if (!cam) { DropHold(); return; }
        int w = Mathf.Max(64, Screen.width), h = Mathf.Max(64, Screen.height);
        if (!hold || hold.width != w || hold.height != h)
        {
            DropHold();
            hold = new RenderTexture(w, h, 24, RenderTextureFormat.ARGB32) { name = "DFMirror hold frame" };
        }
        var prev = cam.targetTexture;
        try { cam.targetTexture = hold; cam.Render(); }
        catch (System.Exception e) { Debug.LogWarning("[DFMirror] hold frame: " + e.Message); DropHold(); }
        finally { cam.targetTexture = prev; }
    }

    void DropHold() { if (hold) { hold.Release(); Destroy(hold); } hold = null; }

    void UpdateCover()
    {
        float target = (!cover || Ready) ? 0 : 1;
        CoverAlpha = target >= CoverAlpha ? target : Mathf.MoveTowards(CoverAlpha, target, Time.unscaledDeltaTime / Mathf.Max(0.01f, coverFadeSeconds));
        if (CoverAlpha <= 0) { if (coverCanvas && coverCanvas.enabled) coverCanvas.enabled = false; return; }
        EnsureCover();
        coverCanvas.enabled = true;
        coverImage.texture = hold;
        coverImage.color = hold ? new Color(1, 1, 1, CoverAlpha) : new Color(0, 0, 0, CoverAlpha);
    }
}
