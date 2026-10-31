// Round 2 (chars, 2026-10-26): startup cost of the character / part libraries, measured in a FRESH batch editor process
// (nothing loaded yet): time + objects + memory for (1) the library start (MirrorCharacterLibrary.Find("") +
// MirrorPartLibrary.Instance, what MirrorWorldStreamer does under the world cover) and (2) a mixed crowd of 30 models with
// their default parts. Uses only the public Find / Instance API, so it ran unchanged on the eager (before) and lazy (after)
// libraries. Batch: Unity.exe -batchmode -quit -projectPath ...\Project_chars -executeMethod DFMirrorLazyTest.Measure -logFile ...
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using UnityEngine;
using UnityEngine.Profiling;
using Debug = UnityEngine.Debug;

public static class DFMirrorLazyTest
{
    public static readonly string[] Crowd =
    {
        "hum_m", "hum_f", "alfar_m", "alfar_f", "mirdain_m", "mirdain_f", "mahirim_m", "mahirim_f", "ork_m", "ork_f", "dwarf_m", "dwarf_f",
        "horse", "wolf", "goblin_fighter", "skeleton_warrior", "troll", "ogre", "npc_human_normal_m_01", "npc_ork_normal_m_01",
        "battlehorn", "eradan", "death_pig", "shulgan_drake", "dire_zombie", "zombie_01", "spider_giant", "bear_brown", "minotaur", "human_man_at_arms",
    };

    static string Snap(string label, Stopwatch sw)
    {
        var meshes = Resources.FindObjectsOfTypeAll<Mesh>(); var texs = Resources.FindObjectsOfTypeAll<Texture2D>();
        long mb = 1 << 20, meshBytes = meshes.Sum(m => Profiler.GetRuntimeMemorySizeLong(m)), texBytes = texs.Sum(t => Profiler.GetRuntimeMemorySizeLong(t));
        return $"{label}: {sw.ElapsedMilliseconds} ms, meshes {meshes.Length} ({meshBytes / mb} MB), textures {texs.Length} ({texBytes / mb} MB), " +
               $"materials {Resources.FindObjectsOfTypeAll<Material>().Length}, prefabs-in-memory {Resources.FindObjectsOfTypeAll<MirrorSkeletonDriver>().Length}, " +
               $"allocated {Profiler.GetTotalAllocatedMemoryLong() / mb} MB, reserved {Profiler.GetTotalReservedMemoryLong() / mb} MB";
    }

    /// <summary>Play mode (batch, no -quit): MirrorLazyTestDriver streams a 30-model crowd in and exits. Needs
    /// -dfMirrorLazyTest &lt;outDir&gt; and a PRIVATE -dfMirrorName.</summary>
    public static void PlayTest()
    {
        UnityEditor.SceneManagement.EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Debug.Log("[DFMirror] LAZYPLAY entering play mode");
        UnityEditor.EditorApplication.EnterPlaymode();
    }

    public static void Measure()
    {
        var lines = new List<string>();
        var sw = Stopwatch.StartNew(); sw.Stop();
        lines.Add(Snap("0 baseline", sw));
        sw.Restart();
        MirrorCharacterLibrary.Find("");
        var lib = MirrorPartLibrary.Instance;
        sw.Stop();
        lines.Add(Snap("1 library start (index)", sw));
        sw.Restart();
        int found = 0, parts = 0;
        foreach (var m in Crowd)
        {
            var p = MirrorCharacterLibrary.Find(m);
            if (!p) continue;
            found++;
            foreach (var smr in p.GetComponentsInChildren<SkinnedMeshRenderer>(true))
                if (smr.sharedMesh && MirrorPartLibrary.Find(smr.sharedMesh.name + ".sfam") != null) parts++;
        }
        sw.Stop();
        lines.Add(Snap($"2 crowd of {Crowd.Length} ({found} models, {parts} default parts)", sw));
        foreach (var l in lines) Debug.Log("[DFMirror] LAZYPERF " + l);
    }
}
