// Pirate crew models (2026-10-31, 64bit\Art\pirate_crew): the new Meshy-based crew of the pirate warships.
// The game sends these actors with the render definitions xml/animations/<key>.xml (resource tree: r_Pirate Deckhand ...);
// the prefabs (donor skeleton + the new skinned mesh, built by PirateCrewImport from the pipeline's .mirror.json) live in
// Resources/DFPirateCrew/<key>.prefab, outside the shared character library (DFMirrorCharacters.asset is not touched).
//
// REGISTRATION HOOK (the only one): Register() below runs once at player / play-mode start and puts a resolver in front
// of MirrorActors.ModelResolver: a pirate crew key resolves here, every other name goes on to the resolver that was there
// before (normally none, i.e. MirrorCharacterLibrary.Resolve, the MirrorActors default).
using System;
using System.Collections.Generic;
using DFMirror;
using UnityEngine;

public static class PirateCrewModels
{
    public const string Root = "DFPirateCrew";
    /// <summary>Render-definition base names (xml/animations/&lt;key&gt;.xml) of the pirate crew identities.</summary>
    public static readonly string[] Keys = { "pirate_deckhand", "pirate_boarder", "pirate_rigger", "pirate_sea_witch",
                                             "pirate_quartermaster", "pirate_captain", "drowned_crewman" };
    static readonly HashSet<string> keys = new HashSet<string>(Keys, StringComparer.OrdinalIgnoreCase);
    static readonly Dictionary<string, GameObject> prefabs = new Dictionary<string, GameObject>(StringComparer.OrdinalIgnoreCase);
    static bool registered;

    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.BeforeSceneLoad)]
    public static void Register()
    {
        if (registered) return;
        registered = true;
        var previous = MirrorActors.ModelResolver;
        MirrorActors.ModelResolver = (name, kind) =>
        {
            var go = Resolve(name, kind);
            if (go) return go;
            return previous != null ? previous(name, kind) : MirrorCharacterLibrary.Resolve(name, kind);
        };
        Debug.Log($"[DFMirror] pirate crew: {Keys.Length} models registered");
    }

    public static bool Has(string baseName) => !string.IsNullOrEmpty(baseName) && keys.Contains(baseName);

    /// <summary>The prefab for a crew key (loaded once, synchronously - seven small prefabs), else null.</summary>
    public static GameObject Prefab(string baseName)
    {
        if (!Has(baseName)) return null;
        if (!prefabs.TryGetValue(baseName, out var p))
        {
            p = Resources.Load<GameObject>($"{Root}/{baseName.ToLowerInvariant()}");
            prefabs[baseName] = p;
            if (!p) Debug.LogWarning($"[DFMirror] pirate crew: no prefab Resources/{Root}/{baseName} (run PirateCrewImport.ImportAll)");
        }
        return p;
    }

    /// <summary>An instance of the crew model, or null for any other name.</summary>
    public static GameObject Resolve(string baseName, ActorKind kind)
    {
        var p = Prefab(baseName);
        if (!p) return null;
        var go = UnityEngine.Object.Instantiate(p);
        go.name = p.name;
        MirrorPartLibrary.FixMaterials(go);
        return go;
    }
}
