// ROUND2 perf (2026-10-26). Written into DFMirror_World by DFMirrorSceneProcessor (Editor) when the player is built (and when the
// scene loads in editor play mode) - the DFWorld assets themselves are never edited:
//  * MirrorTreeFix   : one in DFMirror_World. References the tree prototype prefabs whose LODGroup lists a missing (null)
//                      renderer (PW_Tree_Dead_05_*: LOD2 = {fileID: 0}), so terrain refuses to GPU-instance them ("couldn't
//                      be instanced because one of its LODs contains renderer of type other than MeshRenderer"). Being
//                      referenced by the world scene they load before any tile and stay loaded; Awake repairs their LODs in
//                      memory (the LOD's own child MeshRenderer, else the empty slot is dropped) before the first tile terrain
//                      reads them. PLAYER ONLY (memory, never saved). Never in the editor: there the prefabs are the project's
//                      assets and a modified LODGroup is written back to Assets/DFWorld on exit (seen 2026-10-26 in a private copy).
//                      -dfMirrorNoTreeFix skips it (then those trees draw as before: not instanced, LOD2 empty).
using System.Collections.Generic;
using UnityEngine;

[DefaultExecutionOrder(-3000)]
public class MirrorTreeFix : MonoBehaviour
{
    public GameObject[] prefabs;
    public static int Fixed { get; private set; }

    void Awake()
    {
        if (Application.isEditor || prefabs == null || MirrorArgs.Has("-dfMirrorNoTreeFix")) return;
        var names = new List<string>();
        foreach (var p in prefabs)
        {
            var g = p ? p.GetComponent<LODGroup>() : null;
            if (!g) continue;
            var lods = g.GetLODs(); bool changed = false;
            for (int i = 0; i < lods.Length; i++)
            {
                var rs = lods[i].renderers; if (rs == null) continue;
                var keep = new List<Renderer>(rs.Length); bool bad = false;
                foreach (var r in rs) { if (r is MeshRenderer || r is BillboardRenderer) keep.Add(r); else bad = true; }
                if (!bad) continue;
                if (keep.Count == 0)
                {
                    // the LOD's own object: a direct child named *_LOD<i> with a MeshRenderer (how the prefab was authored)
                    foreach (Transform c in p.transform)
                        if (c.name.EndsWith("_LOD" + i) && c.TryGetComponent<MeshRenderer>(out var mr)) { keep.Add(mr); break; }
                }
                lods[i].renderers = keep.ToArray(); changed = true;
            }
            if (!changed) continue;
            g.SetLODs(lods); Fixed++; names.Add(p.name);
        }
        if (names.Count > 0) Debug.Log($"[DFMirror] tree prototypes repaired for terrain instancing: {string.Join(", ", names)}");
    }
}
