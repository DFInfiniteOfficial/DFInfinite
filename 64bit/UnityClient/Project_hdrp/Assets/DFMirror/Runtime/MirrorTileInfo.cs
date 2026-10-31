// ROUND2 perf (2026-10-26). Data written into the scenes by DFMirrorSceneProcessor (Editor) when the player is built (and when
// a scene loads in editor play mode) - the DFWorld assets themselves are never edited:
//  * MirrorTileInfo  : one per tile scene. Says the tile was already stripped of everything the mirror never uses (tile camera,
//                      directional sun, post volume, reflection probe, audio listener, every Collider incl. the TerrainCollider)
//                      and lists its terrains, so MirrorWorldStreamer.OnLoaded does no hierarchy scans on the main thread.
//                      Removing the TerrainCollider also removes its heightfield / tree-collider cooking from tile activation
//                      and the 242 "TerrainCollider: MeshCollider is not supported on terrain" warnings (stump tree prototypes
//                      carry MeshColliders).
using UnityEngine;

public class MirrorTileInfo : MonoBehaviour
{
    public Terrain[] terrains;
    public int strippedColliders, strippedObjects;
}
