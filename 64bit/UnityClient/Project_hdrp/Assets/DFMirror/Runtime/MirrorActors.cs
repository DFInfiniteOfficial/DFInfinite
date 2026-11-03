// Pool of actor GameObjects keyed by actorId, positioned / rotated / scaled from the mirror's actor table each frame.
// Skinned Darkfall characters imported by DFCharacterImport (Tools\convert_actors.py) are used when the actor's model base
// name is in the character library; every other actor is a placeholder capsule (~1.8 m, coloured by kind).
//
// Hook for real models (Stage 2+):
//   MirrorActors.ModelResolver = (modelName, kind) => { ...return an instance (e.g. a skinned prefab) or null... };
//   The returned object may carry an IMirrorActorVisual; it then receives every frame's state plus access to the bone poses
//   (MirrorReader.TryGetBone: 40-byte local TRS per bone, in the client's .sfm skeleton order).
using System;
using System.Collections.Generic;
using DFMirror;
using UnityEngine;

/// <summary>Implement on a model's root to receive per-frame actor state and bone poses.</summary>
public interface IMirrorActorVisual
{
    void ApplyActor(in MirrorActorState state, MirrorReader reader);
}

// MirrorSkeletonDriver (the skinned IMirrorActorVisual) lives in MirrorSkeletonDriver.cs; the default resolver is
// MirrorCharacterLibrary.Resolve (imported prefabs in Resources/DFMirrorCharacters).

[DefaultExecutionOrder(-700)]
public class MirrorActors : MonoBehaviour
{
    public static Func<string, ActorKind, GameObject> ModelResolver;
    /// <summary>MirrorOcean (modern ocean): raised after an actor's raw mirrored pose is written to its root (ships: hull clip /
    /// wake foam on the formula waves; tests: the drawn actor of an id).</summary>
    public delegate void PlacedHandler(GameObject go, in MirrorActorState a);
    public static event PlacedHandler ActorPlaced;
    [Tooltip("Use the imported character prefabs (Resources/DFMirrorCharacters) when ModelResolver is not set.")] public bool useCharacterLibrary = true;

    public Material placeholderMaterial;
    public float placeholderHeight = 1.8f, placeholderRadius = 0.35f;
    [Tooltip("Hide the local player's body in the first-person VIEW (header flag bit1; v1.3 writers: only while visible camera-layer hands are near the eye).")] public bool hideLocalInFirstPerson = true;
    [Tooltip("Draw the client's first-person camera layer (hands, held weapon / staff / bow) with MirrorCamera's layer camera: same FOV / far, near 0.01, depth cleared (MIRROR_PROTOCOL.md v1.4). Off = skip those actors (pre-2026-10-26 behaviour).")] public bool drawFirstPersonLayer = true;
    /// <summary>Unity layer of the first-person camera-layer actors (drawn only by MirrorCamera's layer camera, which the main camera culls).</summary>
    public const int FirstPersonUnityLayer = 26;
    /// <summary>True when this frame's first-person layer has something to draw (MirrorCamera enables its layer camera).</summary>
    public static bool FirstPersonLayerActive;
    /// <summary>The first-person view decision of the last applied frame (local body hidden).</summary>
    public bool FirstPersonView { get; private set; }
    [Tooltip("Placeholder for unskinned objects (kind 6: weapons, items, projectiles) - small cubes instead of capsules.")] public float itemSize = 0.25f;
    [Tooltip("v1.1: dress actors from the parts table (hair, armour, helmets, weapons); items with parts draw their real mesh.")] public bool useParts = true;

    class Slot { public GameObject go; public Renderer[] renderers; public IMirrorActorVisual visual; public MirrorPartSet parts; public string model; public ActorKind kind; public int seen; public bool item, partsOnly; public int layer; public float lastSeen; public uint spawn; public string pendingModel; }
    [Tooltip("Seconds an actor id may be missing from the table before its model is released (hidden meanwhile); load screens release at once.")] public float releaseGraceSeconds = 0.5f;
    [Tooltip("Released character models kept per model name for reuse (no Instantiate / material fix-up / part rebuild when actors stream in and out).")] public int poolPerModel = 16;
    public int maxPooledModels = 256;
    // resolver-made character models, reusable per (model name, kind)
    readonly Dictionary<(string, ActorKind), Stack<Slot>> modelPool = new Dictionary<(string, ActorKind), Stack<Slot>>();
    int pooledModels;
    public int PooledModels => pooledModels;
    public int ModelsInstantiated { get; private set; }
    // v1.1 parts of the current frame grouped by actor index (lists reused)
    readonly Dictionary<int, List<MirrorPartState>> partsByActor = new Dictionary<int, List<MirrorPartState>>();
    readonly Stack<List<MirrorPartState>> partLists = new Stack<List<MirrorPartState>>();
    // keyed by (actorId, first-person camera layer): the client keys drawn objects by (handle, firstPerson), so one id can be in
    // the world list and the camera-layer list at once (before 2026-10-26 the second entry replaced the first every frame)
    readonly Dictionary<(ulong, bool), Slot> live = new Dictionary<(ulong, bool), Slot>();
    readonly Stack<Slot> pool = new Stack<Slot>(), itemPool = new Stack<Slot>();
    readonly List<(ulong, bool)> stale = new List<(ulong, bool)>();
    Transform root;
    int generation;
    MaterialPropertyBlock mpb;

    public int LiveCount => live.Count;
    /// <summary>AUDIT3 L5-04: placeholder capsules (model still loading / unknown) and item cubes are drawn only in the editor
    /// (tests count them) or with -dfMirrorPlaceholders; a player keeps such slots inactive, so the first mob of a type no longer
    /// pops up as a coloured capsule and an unconverted item is no longer a yellow box.</summary>
    public static bool ShowPlaceholders
    {
        get { if (showPlaceholders < 0) showPlaceholders = Application.isEditor || MirrorArgs.Has("-dfMirrorPlaceholders") ? 1 : 0; return showPlaceholders == 1; }
        set { showPlaceholders = value ? 1 : 0; }
    }
    static int showPlaceholders = -1;
    /// <summary>Placeholder / item-cube slots kept hidden in the last applied frame (player builds).</summary>
    public int PlaceholdersHidden { get; private set; }

    static Color KindColor(ActorKind k)
    {
        switch (k)
        {
            case ActorKind.LocalPlayer: return new Color(0.2f, 0.55f, 1f);
            case ActorKind.OtherPlayer: return new Color(0.2f, 0.85f, 0.3f);
            case ActorKind.Npc: return new Color(0.9f, 0.2f, 0.15f);
            case ActorKind.Mount: return new Color(0.75f, 0.5f, 0.2f);
            case ActorKind.Ship: return new Color(0.55f, 0.35f, 0.2f);
            case ActorKind.Item: return new Color(1f, 0.85f, 0.2f);
            default: return new Color(0.7f, 0.7f, 0.7f);
        }
    }

    void Update()
    {
        var r = MirrorReader.Instance;
        if (r && r.ClientSceneActive) return;   // AUDIT3 U3: bit6 - the client draws this frame, our window is hidden
        if (r && r.HasFrame && r.NewFrameThisUpdate) Apply(r);
    }

    static bool Finite(double v) => !double.IsNaN(v) && !double.IsInfinity(v);

    public void Apply(MirrorReader r)
    {
        if (!root) { root = new GameObject("Mirror Actors").transform; }
        if (mpb == null) mpb = new MaterialPropertyBlock();
        bool inWorld = r.Current.InWorld; // load screen: header-only frames, the actor table is stale -> remove everything
        if (r.HeaderOnlyThisUpdate && inWorld) return; // header-only frame in the world: the actor table did not change
        generation++;
        bool fp = FirstPersonViewOf(r);
        FirstPersonView = fp;
        bool fpLayer = false;
        float now = Time.unscaledTime;
        int hiddenPh = 0; bool showPh = ShowPlaceholders;
        foreach (var l in partsByActor.Values) { l.Clear(); partLists.Push(l); }
        partsByActor.Clear();
        bool partsTable = useParts && r.Parts.Count > 0;
        if (partsTable)
            foreach (var p in r.Parts)
            {
                if (!partsByActor.TryGetValue((int)p.actorIndex, out var l)) { l = partLists.Count > 0 ? partLists.Pop() : new List<MirrorPartState>(); partsByActor[(int)p.actorIndex] = l; }
                l.Add(p);
            }
        for (int index = 0; index < r.Actors.Count && inWorld; index++)
        {
            var a = r.Actors[index];
            if (!drawFirstPersonLayer && a.FirstPersonLayer) continue;
            if (partsTable && a.PartOfParent) continue; // drawn through its parent's parts
            partsByActor.TryGetValue(index, out var actorParts);
            // items and (v1.5) player ships are drawn by their parts when the library has their meshes
            bool partsOnly = (a.kind == ActorKind.Item || a.kind == ActorKind.Ship) && actorParts != null && actorParts.Count > 0 && HasLibraryMesh(actorParts);
            var key = (a.id, a.FirstPersonLayer);
            // (round 2 lazy libraries: a placeholder whose model was still loading is replaced as soon as the model is ready)
            if (!live.TryGetValue(key, out var slot) || slot.model != a.modelName || slot.kind != a.kind || slot.partsOnly != partsOnly || slot.spawn != a.spawnCounter
                || (slot.pendingModel != null && !MirrorCharacterLibrary.IsPending(slot.pendingModel)))
            {
                if (slot != null) Release(key, slot);
                slot = Acquire(a, partsOnly);
                slot.spawn = a.spawnCounter;   // v1.5: a reused id with a new spawn counter is a new object
                live[key] = slot;
            }
            slot.seen = generation; slot.lastSeen = now;
            int layer = a.FirstPersonLayer ? FirstPersonUnityLayer : 0;
            if (slot.layer != layer) { SetLayer(slot.go.transform, layer); slot.layer = layer; } // parts built later copy the root's layer
            bool finite = Finite(a.x) && Finite(a.y) && Finite(a.z);   // a broken client position must not poison culling bounds
            bool show = finite && a.Visible && !(hideLocalInFirstPerson && fp && a.kind == ActorKind.LocalPlayer);
            if (show && slot.renderers != null && !showPh) { show = false; hiddenPh++; }   // L5-04: placeholder / item cube
            if (slot.go.activeSelf != show) slot.go.SetActive(show);
            if (!show) continue;
            if (a.FirstPersonLayer) fpLayer = true;
            var t = slot.go.transform;
            var q = new Quaternion(a.qx, a.qy, a.qz, a.qw);
            float qn = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w;
            if (qn > 1e-6f && !float.IsNaN(qn) && !float.IsInfinity(qn)) t.SetPositionAndRotation(MirrorOrigin.ToUnity(a.x, a.y, a.z), Quaternion.Normalize(q));
            else t.position = MirrorOrigin.ToUnity(a.x, a.y, a.z);
            var sc = new Vector3(a.sx, a.sy, a.sz);
            float sn = sc.sqrMagnitude;
            // Real models: the client's scale (skinned actors include the 0.0254 inch->metre factor; bones are children).
            // Placeholders are authored in metres, so they ignore it.
            t.localScale = slot.visual != null && sn > 1e-12f && !float.IsNaN(sn) && !float.IsInfinity(sn) ? sc : Vector3.one;
            if (slot.visual != null) slot.visual.ApplyActor(a, r);
            else if (a.Dead || a.Downed) t.rotation *= Quaternion.Euler(90, 0, 0); // placeholder: lie down
            // Round 2 lifeState (actor extras +20, Java bridge): a dead / downed actor stays exactly as the client draws it - real
            // models already carry the death / knocked-down pose in their bones, and nothing here hides a corpse (only the
            // client's visible flag or the actor leaving the table removes it).
            if (slot.parts)
            {
                slot.parts.ApplyParts(partsTable ? actorParts : null);
                if (a.hasExtras) slot.parts.SetBaseShadows(a.CastsShadow);   // v1.5 object shadow flag (0xa5) for the body
            }
            ActorPlaced?.Invoke(slot.go, a);
        }
        // ids missing this frame are hidden at once and released after the grace period (an id that comes back keeps its
        // model); everything is released at once on a load screen
        stale.Clear();
        foreach (var kv in live)
        {
            var sl = kv.Value;
            if (sl.seen == generation) continue;
            if (!inWorld || now - sl.lastSeen > releaseGraceSeconds || !Application.isPlaying) stale.Add(kv.Key);
            else if (sl.go.activeSelf) sl.go.SetActive(false);
        }
        foreach (var id in stale) Release(id, live[id]);
        FirstPersonLayerActive = fpLayer;
        PlaceholdersHidden = hiddenPh;
    }

    /// <summary>First-person VIEW (local body hidden). v1.4 writers: header bit1 (the first-person controller is active or a
    /// visible camera-layer actor is near the eye). Older writers set bit1 whenever a camera->hands relation exists - DfAim keeps
    /// that relation in third person (hands parked ~700 m away, sent invisible), which hid the body for good after the first
    /// switch to first person - so for them bit1 only counts while a visible camera-layer actor is within 16 m of the eye.</summary>
    public static bool FirstPersonViewOf(MirrorReader r)
    {
        var h = r.Current;
        if (!h.FirstPerson) return false;
        if (h.minorVersion >= 4) return true;
        foreach (var a in r.Actors)
        {
            if (!a.FirstPersonLayer || !a.Visible) continue;
            double dx = a.x - h.camX, dy = a.y - h.camY, dz = a.z - h.camZ;
            if (dx * dx + dy * dy + dz * dz <= MirrorProtocol.CameraLayerInViewMetres * MirrorProtocol.CameraLayerInViewMetres) return true;
        }
        return false;
    }

    static void SetLayer(Transform t, int layer)
    {
        t.gameObject.layer = layer;
        for (int i = 0; i < t.childCount; i++) SetLayer(t.GetChild(i), layer);
    }

    static bool HasLibraryMesh(List<MirrorPartState> parts)
    {
        foreach (var p in parts) if (MirrorPartLibrary.Find(p.MeshKey) != null) return true;
        return false;
    }

    Slot Acquire(in MirrorActorState a, bool partsOnly = false)
    {
        var resolver = ModelResolver ?? (useCharacterLibrary ? MirrorCharacterLibrary.Resolve : (Func<string, ActorKind, GameObject>)null);
        Slot s = null;
        if (!partsOnly && a.kind != ActorKind.Item && modelPool.TryGetValue((a.modelName, a.kind), out var reuse) && reuse.Count > 0)
        {
            s = reuse.Pop(); pooledModels--;   // a released character model of the same name: no Instantiate / FixMaterials
        }
        GameObject model = s != null || a.kind == ActorKind.Item ? null : resolver?.Invoke(a.ModelBaseName, a.kind);
        if (s != null) { }
        else if (partsOnly)
        {
            // v1.1 item with real meshes (dropped weapon, projectile, unattached prop): an empty root dressed by its parts
            var go = new GameObject("Item");
            var ps = go.AddComponent<MirrorPartSet>();
            s = new Slot { go = go, visual = ps, parts = ps, partsOnly = true };
        }
        else if (model)
        {
            ModelsInstantiated++;
            s = new Slot { go = model, visual = model.GetComponentInChildren<IMirrorActorVisual>() };
            if (useParts)
            {
                s.parts = model.GetComponent<MirrorPartSet>();
                if (!s.parts) { s.parts = model.AddComponent<MirrorPartSet>(); s.parts.driver = model.GetComponent<MirrorSkeletonDriver>(); }
            }
        }
        else
        {
            bool item = a.kind == ActorKind.Item;
            s = item ? (itemPool.Count > 0 ? itemPool.Pop() : MakeItem()) : (pool.Count > 0 ? pool.Pop() : MakePlaceholder());
            mpb.SetColor("_BaseColor", KindColor(a.kind)); mpb.SetColor("_Color", KindColor(a.kind));
            foreach (var rr in s.renderers) rr.SetPropertyBlock(mpb);
        }
        s.model = a.modelName; s.kind = a.kind;
        s.pendingModel = model == null && s.visual == null && !partsOnly && a.kind != ActorKind.Item && MirrorCharacterLibrary.IsPending(a.ModelBaseName) ? a.ModelBaseName : null;
        s.go.name = $"Actor {a.id} {a.kind} {a.modelName}";
        s.go.transform.SetParent(root, false);
        s.layer = -1; // MirrorActors.Apply sets the layer (world 0 / first-person camera layer)
        s.go.SetActive(s.renderers == null || ShowPlaceholders);   // L5-04: a placeholder is never shown for a frame in a player
        return s;
    }

    void Release((ulong, bool) id, Slot s)
    {
        live.Remove(id);
        if (s.visual != null || s.renderers == null)
        {
            // resolver-made character models go to a per-model pool (parts stay built; the next owner's ApplyParts diffs them)
            if (Application.isPlaying && !s.partsOnly && s.go && s.kind != ActorKind.Item && pooledModels < maxPooledModels)
            {
                var k = (s.model, s.kind);
                if (!modelPool.TryGetValue(k, out var st)) modelPool[k] = st = new Stack<Slot>();
                if (st.Count < poolPerModel)
                {
                    s.go.SetActive(false);
                    var drv = s.go.GetComponent<MirrorSkeletonDriver>(); if (drv) drv.ResetPose();
                    st.Push(s); pooledModels++;
                    return;
                }
            }
            if (Application.isPlaying) Destroy(s.go); else DestroyImmediate(s.go);
            return;
        }
        s.go.SetActive(false);
        (s.item ? itemPool : pool).Push(s);
    }

    Slot MakePlaceholder()
    {
        var go = new GameObject("Actor");
        var body = GameObject.CreatePrimitive(PrimitiveType.Capsule);
        var col = body.GetComponent<Collider>(); if (col) DestroyImmediate(col);
        body.transform.SetParent(go.transform, false);
        // Unity capsule: 2 m tall, 0.5 radius, centred -> feet at the actor's root position
        body.transform.localScale = new Vector3(placeholderRadius * 2, placeholderHeight / 2, placeholderRadius * 2);
        body.transform.localPosition = new Vector3(0, placeholderHeight / 2, 0);
        // a nose so the facing (+Z) is visible
        var nose = GameObject.CreatePrimitive(PrimitiveType.Cube);
        var nc = nose.GetComponent<Collider>(); if (nc) DestroyImmediate(nc);
        nose.transform.SetParent(go.transform, false);
        nose.transform.localScale = new Vector3(0.15f, 0.15f, 0.35f);
        nose.transform.localPosition = new Vector3(0, placeholderHeight * 0.85f, placeholderRadius + 0.1f);
        var rs = go.GetComponentsInChildren<Renderer>();
        if (placeholderMaterial) foreach (var rr in rs) rr.sharedMaterial = placeholderMaterial;
        return new Slot { go = go, renderers = rs };
    }

    Slot MakeItem()
    {
        var go = new GameObject("Item");
        var c = GameObject.CreatePrimitive(PrimitiveType.Cube);
        var col = c.GetComponent<Collider>(); if (col) DestroyImmediate(col);
        c.transform.SetParent(go.transform, false);
        c.transform.localScale = new Vector3(itemSize * 0.4f, itemSize * 0.4f, itemSize);
        var rs = go.GetComponentsInChildren<Renderer>();
        if (placeholderMaterial) foreach (var rr in rs) rr.sharedMaterial = placeholderMaterial;
        return new Slot { go = go, renderers = rs, item = true };
    }

    public void Clear()
    {
        foreach (var s in live.Values) if (s.go) DestroyImmediate(s.go);
        foreach (var s in pool) if (s.go) DestroyImmediate(s.go);
        foreach (var s in itemPool) if (s.go) DestroyImmediate(s.go);
        foreach (var st in modelPool.Values) foreach (var s in st) if (s.go) DestroyImmediate(s.go);
        live.Clear(); pool.Clear(); itemPool.Clear(); modelPool.Clear(); pooledModels = 0;
        if (root) DestroyImmediate(root.gameObject);
    }
}
