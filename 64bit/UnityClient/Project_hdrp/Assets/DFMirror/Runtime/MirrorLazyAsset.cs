// Round 2 lazy libraries (2026-10-26, chars): ONE small holder per character prefab / part mesh / texture under
// Resources/DFMirrorLazy/{c,p,t}/<name>.asset, written by DFCharacterImport. Loading a holder (Resources.LoadAsync) loads only
// that model and its own meshes / materials / textures, so the libraries no longer pull ~5,300 meshes and ~2,700 textures
// (about 1.6 GB) into memory at startup. Resources/DFMirrorCharacters.asset and DFMirrorParts.asset keep only the name
// index (+ styles, shader table, templates). File names: MirrorLazyAsset.FileName (lower case, '.' -> '_', other characters
// outside [a-z0-9_-] -> '~' + hex), so 'hum_m_torso02.sfam' -> p/hum_m_torso02_sfam.
using UnityEngine;

public class MirrorLazyAsset : ScriptableObject
{
    public GameObject prefab;                 // c/: character prefab
    public MirrorPartLibrary.Entry entry;     // p/: part mesh + default materials
    public Texture2D texture;                 // t/: texture for per-part overrides

    public const string Root = "DFMirrorLazy";

    public static string FileName(string key)
    {
        var sb = new System.Text.StringBuilder(key.Length + 8);
        foreach (char ch0 in key.ToLowerInvariant())
        {
            char ch = ch0;
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '_' || ch == '-') sb.Append(ch);
            else if (ch == '.') sb.Append('_');
            else sb.Append('~').Append(((int)ch).ToString("x2"));
        }
        return sb.ToString();
    }

    /// <summary>Tests only: in synchronous (edit-mode) loading, report every first request as pending for this many polls
    /// before loading it, so the placeholder -> real model swap of the asynchronous path can be exercised headless.</summary>
    public static int DebugDelayPolls;

    public static string CharacterPath(string name) => Root + "/c/" + FileName(name);
    public static string PartPath(string key) => Root + "/p/" + FileName(key);
    public static string TexturePath(string stem) => Root + "/t/" + FileName(stem);
}

/// <summary>Name -> lazily loaded library object (per-model Resources holder). Get never blocks in play mode: the first call
/// starts Resources.LoadAsync and returns null (pending = true) until the load is done; callers poll again next frame. In edit
/// mode (batch tests) or with ForceSync / sync it loads at once. Names outside the index are never requested (pending = false).</summary>
public sealed class MirrorLazyCache<T> where T : class
{
    enum State { Loading, Loaded, Missing }
    sealed class Item { public State state; public T value; public ResourceRequest req; public int delay; }
    readonly System.Collections.Generic.Dictionary<string, Item> items = new System.Collections.Generic.Dictionary<string, Item>(System.StringComparer.OrdinalIgnoreCase);
    readonly System.Collections.Generic.HashSet<string> index = new System.Collections.Generic.HashSet<string>(System.StringComparer.OrdinalIgnoreCase);
    readonly System.Func<string, string> pathOf;
    readonly System.Func<MirrorLazyAsset, T> pick;
    public int LoadedCount { get; private set; }
    public int PendingCount { get; private set; }
    public static bool Sync => !Application.isPlaying || ForceSync;
    /// <summary>Load synchronously even in play mode (tests / tools that need the object this frame).</summary>
    public static bool ForceSync;

    public MirrorLazyCache(System.Func<string, string> pathOf, System.Func<MirrorLazyAsset, T> pick) { this.pathOf = pathOf; this.pick = pick; }

    public void SetIndex(System.Collections.Generic.IEnumerable<string> keys) { index.Clear(); foreach (var k in keys) if (!string.IsNullOrEmpty(k)) index.Add(k); }
    public bool Has(string key) => !string.IsNullOrEmpty(key) && index.Contains(key);
    public int IndexCount => index.Count;
    public System.Collections.Generic.IEnumerable<string> Keys => index;

    /// <summary>The loaded object, or null (pending = still loading, or just requested).</summary>
    public T Get(string key, out bool pending, bool sync = false)
    {
        pending = false;
        if (!Has(key)) return null;
        if (!items.TryGetValue(key, out var it))
        {
            it = new Item();
            items[key] = it;
            if (Sync && !sync && MirrorLazyAsset.DebugDelayPolls > 0) { it.state = State.Loading; it.delay = MirrorLazyAsset.DebugDelayPolls; PendingCount++; pending = true; return null; }
            if (Sync || sync) { Finish(it, Resources.Load<MirrorLazyAsset>(pathOf(key)), key); return it.value; }
            it.state = State.Loading; it.req = Resources.LoadAsync<MirrorLazyAsset>(pathOf(key)); PendingCount++;
        }
        if (it.state == State.Loading)
        {
            if (it.req == null)   // simulated delay (DebugDelayPolls)
            {
                if (--it.delay > 0 && !sync) { pending = true; return null; }
                PendingCount--;
                Finish(it, Resources.Load<MirrorLazyAsset>(pathOf(key)), key);
                return it.value;
            }
            if (!it.req.isDone && !(Sync || sync)) { pending = true; return null; }
            PendingCount--;
            Finish(it, it.req.asset as MirrorLazyAsset, key);   // (.asset of an unfinished request completes it synchronously)
            it.req = null;
        }
        return it.value;
    }

    void Finish(Item it, MirrorLazyAsset holder, string key)
    {
        it.value = holder ? pick(holder) : null;   // pick returns a real null for a missing Unity object
        it.state = it.value != null ? State.Loaded : State.Missing;
        if (it.value != null) LoadedCount++;
        else Debug.LogWarning($"[DFMirror] lazy library: '{key}' is in the index but {pathOf(key)} did not load");
    }

    public bool IsPending(string key) { Get(key, out bool p); return p; }
    public void Clear() { items.Clear(); index.Clear(); LoadedCount = PendingCount = 0; }
}
