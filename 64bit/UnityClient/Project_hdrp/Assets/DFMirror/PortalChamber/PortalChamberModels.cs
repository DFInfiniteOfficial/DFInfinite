// Portal chamber model (2026-11-01, 64bit\Art\portal_chamber): the ring of runed standing stones that marks a portal-network
// gate (one per racial capital + 8 world portals, Research\Notes\PORTAL_NETWORK_DESIGN.md). The game sends it as an actor with the
// render definition xml/animations/portal_chamber.xml; the prefab (a donor NPC skeleton + the rigid chamber mesh on bone 0, built
// by PortalChamberImport from the pipeline's .mirror.json, emissive runes) lives in Resources/DFPortalChamber/portal_chamber.prefab.
//
// REGISTRATION HOOK (same pattern as MarketStandModels): Register() runs once at player / play-mode start and puts a resolver in
// front of MirrorActors.ModelResolver: "portal_chamber" resolves here, every other name goes on to the resolver that was there
// before (the market stand's, the pirate crew's, or none = MirrorCharacterLibrary.Resolve).
using System;
using DFMirror;
using UnityEngine;

public static class PortalChamberModels
{
    public const string Root = "DFPortalChamber";
    public const string Key = "portal_chamber";
    static GameObject prefab;
    static bool registered, loaded;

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
        Debug.Log("[DFMirror] portal chamber: model registered");
    }

    public static bool Has(string baseName) => string.Equals(baseName, Key, StringComparison.OrdinalIgnoreCase);

    public static GameObject Prefab()
    {
        if (!loaded)
        {
            loaded = true;
            prefab = Resources.Load<GameObject>($"{Root}/{Key}");
            if (!prefab) Debug.LogWarning($"[DFMirror] portal chamber: no prefab Resources/{Root}/{Key} (run PortalChamberImport.ImportAll)");
        }
        return prefab;
    }

    /// <summary>An instance of the chamber for "portal_chamber", else null.</summary>
    public static GameObject Resolve(string baseName, ActorKind kind)
    {
        if (!Has(baseName)) return null;
        var p = Prefab();
        if (!p) return null;
        var go = UnityEngine.Object.Instantiate(p);
        go.name = p.name;
        MirrorPartLibrary.FixMaterials(go);
        return go;
    }
}
