// Name -> imported character prefab (Resources/DFMirrorCharacters.asset, written by DFCharacterImport).
// MirrorActors uses MirrorCharacterLibrary.Resolve as its default ModelResolver: the actor's modelName base name
// (xml/animations/hum_m.xml -> hum_m) selects the prefab; unknown names keep the placeholder capsule.
// Round 2 (2026-10-26, chars): LAZY. The library asset holds only the name index (lazy = true); each prefab sits behind its
// own Resources holder (Resources/DFMirrorLazy/c/<name>, MirrorLazyAsset) and is loaded with Resources.LoadAsync the first
// time an actor of that model appears. Until then Find returns null and IsPending is true (MirrorActors keeps the capsule and
// swaps the real model in when it is ready). Edit mode (batch tests) and FindNow load synchronously. A library asset still
// carrying prefabs (lazy = false, older imports) works as before.
using System.Collections.Generic;
using DFMirror;
using UnityEngine;

public class MirrorCharacterLibrary : ScriptableObject
{
    public string[] names = new string[0];
    public GameObject[] prefabs = new GameObject[0];   // empty when lazy
    public bool lazy;

    static MirrorCharacterLibrary loaded;
    static Dictionary<string, GameObject> map;          // eager libraries only
    static readonly MirrorLazyCache<GameObject> cache = new MirrorLazyCache<GameObject>(MirrorLazyAsset.CharacterPath, h => h.prefab ? h.prefab : null);
    static bool tried;

    public static void Reload() { tried = false; map = null; loaded = null; cache.Clear(); }

    static readonly Dictionary<string, string> Aliases = new Dictionary<string, string>(System.StringComparer.OrdinalIgnoreCase)
    {
        { "npc_hum_m_guard", "npc_hum_m_normal_01" },
        { "npc_mahirim_f_trader_01", "npc_mahirim_f_normal_01" },
        { "npc_mahirim_m_trader_01", "npc_mahirim_m_normal_01" },
    };

    /// <summary>Models requested at library start (play mode) so the first players / mounts on screen are not capsules.</summary>
    static readonly string[] Prefetch = { "hum_m", "hum_f", "alfar_m", "alfar_f", "mirdain_m", "mirdain_f", "mahirim_m", "mahirim_f", "ork_m", "ork_f", "dwarf_m", "dwarf_f", "horse" };

    static void Load()
    {
        if (tried) return;
        tried = true;
        loaded = Resources.Load<MirrorCharacterLibrary>("DFMirrorCharacters");
        map = null;
        if (loaded && !loaded.lazy)
        {
            map = new Dictionary<string, GameObject>(System.StringComparer.OrdinalIgnoreCase);
            for (int i = 0; i < loaded.names.Length && i < loaded.prefabs.Length; i++) if (loaded.prefabs[i]) map[loaded.names[i]] = loaded.prefabs[i];
            Debug.Log($"[DFMirror] character library: {map.Count} models (eager)");
            return;
        }
        if (loaded) cache.SetIndex(loaded.names);
        Debug.Log($"[DFMirror] character library: {cache.IndexCount} models (lazy, loaded on first use)");
        if (Application.isPlaying) foreach (var n in Prefetch) cache.Get(n, out _);
    }

    static bool Known(string n) => map != null ? map.ContainsKey(n) : cache.Has(n);

    /// <summary>The library name an actor model resolves to (aliases applied), or null when the library has no such model.</summary>
    public static string Canonical(string baseName)
    {
        Load();
        if (string.IsNullOrEmpty(baseName)) return null;
        if (Known(baseName)) return baseName;
        if (baseName.StartsWith("orc_", System.StringComparison.OrdinalIgnoreCase) && Known("ork_" + baseName.Substring(4))) return "ork_" + baseName.Substring(4);
        // <race>_<sex>_crouch: same meshes / shader as the standing definition (xml/animations, verified 2026-10-26)
        if (baseName.EndsWith("_crouch", System.StringComparison.OrdinalIgnoreCase) && Known(baseName.Substring(0, baseName.Length - 7))) return baseName.Substring(0, baseName.Length - 7);
        // definitions whose .sfam is absent from the data: nearest existing NPC body instead of a capsule
        if (Aliases.TryGetValue(baseName, out var alias) && Known(alias)) return alias;
        // numbered variants of a definition the data has only once (e.g. horse_01 / horse_02 of the native v1.5 test feed -> horse)
        int u = baseName.LastIndexOf('_');
        if (u > 0 && u < baseName.Length - 1)
        {
            bool digits = true;
            for (int i = u + 1; i < baseName.Length && digits; i++) digits = char.IsDigit(baseName[i]);
            if (digits && Known(baseName.Substring(0, u))) return baseName.Substring(0, u);
        }
        return null;
    }

    /// <summary>The prefab, or null (unknown model, or lazily loading: see IsPending). Never blocks in play mode.</summary>
    public static GameObject Find(string baseName)
    {
        var n = Canonical(baseName);
        if (n == null) return null;
        if (map != null) return map.TryGetValue(n, out var p) ? p : null;
        return cache.Get(n, out _);
    }

    /// <summary>As Find, but loads the prefab synchronously when it is not loaded yet (tools / tests).</summary>
    public static GameObject FindNow(string baseName)
    {
        var n = Canonical(baseName);
        if (n == null) return null;
        if (map != null) return map.TryGetValue(n, out var p) ? p : null;
        return cache.Get(n, out _, true);
    }

    /// <summary>True while the model is known to the library but still loading (the caller shows its placeholder meanwhile).</summary>
    public static bool IsPending(string baseName)
    {
        var n = Canonical(baseName);
        return n != null && map == null && cache.IsPending(n);
    }

    public static int LoadedModels { get { Load(); return map != null ? map.Count : cache.LoadedCount; } }
    public static int PendingModels { get { Load(); return map != null ? 0 : cache.PendingCount; } }

    /// <summary>Prefab i of the index (eager array, else loaded synchronously): editor tests.</summary>
    public GameObject PrefabAt(int i)
    {
        if (i < 0 || i >= names.Length) return null;
        if (!lazy && i < prefabs.Length) return prefabs[i];
        var h = Resources.Load<MirrorLazyAsset>(MirrorLazyAsset.CharacterPath(names[i]));
        return h ? h.prefab : null;
    }

    /// <summary>Default MirrorActors.ModelResolver: instantiate the imported prefab, or null (placeholder; see IsPending).</summary>
    public static GameObject Resolve(string baseName, ActorKind kind)
    {
        var prefab = Find(baseName);
        if (!prefab) return null;
        var go = Object.Instantiate(prefab);
        go.name = prefab.name;
        MirrorPartLibrary.FixMaterials(go); // never a black / invisible body from a missing material
        MirrorRetexture.ApplyTo(go);        // 2026-10-27 body retextures (Resources/DFMirrorRetex, -dfMirrorClassicAlfar = original)
        return go;
    }
}
