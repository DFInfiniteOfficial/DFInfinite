// Auction House stand model (2026-10-31, 64bit\Art\market_stall): the trade kiosk that replaced the "Auctioneer of <city>" NPC.
// The game sends it as an actor with the render definition xml/animations/auction_stand.xml (resource tree: r_Auction Stand); the
// prefab (the Auctioneer NPC's skeleton + the rigid kiosk mesh on bone 0, built by MarketStandImport from the pipeline's
// .mirror.json) lives in Resources/DFMarketStand/auction_stand.prefab, outside the shared character library.
//
// REGISTRATION HOOK (the only one): Register() runs once at player / play-mode start and puts a resolver in front of
// MirrorActors.ModelResolver: "auction_stand" resolves here, every other name goes on to the resolver that was there before
// (the pirate crew's, or none = MirrorCharacterLibrary.Resolve).
using System;
using DFMirror;
using UnityEngine;

public static class MarketStandModels
{
    public const string Root = "DFMarketStand";
    public const string Key = "auction_stand";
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
        Debug.Log("[DFMirror] market stand: model registered");
    }

    public static bool Has(string baseName) => string.Equals(baseName, Key, StringComparison.OrdinalIgnoreCase);

    public static GameObject Prefab()
    {
        if (!loaded)
        {
            loaded = true;
            prefab = Resources.Load<GameObject>($"{Root}/{Key}");
            if (!prefab) Debug.LogWarning($"[DFMirror] market stand: no prefab Resources/{Root}/{Key} (run MarketStandImport.ImportAll)");
        }
        return prefab;
    }

    /// <summary>An instance of the stand for "auction_stand", else null.</summary>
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
