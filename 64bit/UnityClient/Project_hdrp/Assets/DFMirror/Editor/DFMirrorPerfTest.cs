// WAVE-B performance test entry (batch): opens DFMirror_World and enters play mode; MirrorPerfTestDriver does the work and exits.
//   Unity.exe -batchmode -projectPath ... -executeMethod DFMirrorPerfTest.Run -dfMirrorPerfTest <outDir>
//             -dfMirrorName Local\DF64UnityMirror_v1_perf_<x> [-dfMirrorPerfLabel before|after] [-dfMirrorQuality high]
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorPerfTest
{
    public static void Run()
    {
        var name = MirrorArgs.Get("-dfMirrorName");
        if (MirrorArgs.Get("-dfMirrorPerfTest") == null || string.IsNullOrEmpty(name) || name == DFMirror.MirrorProtocol.MappingName)
        { Debug.LogError("[DFMirror] PERFTEST needs -dfMirrorPerfTest <dir> and a private -dfMirrorName"); EditorApplication.Exit(2); return; }
        EditorSceneManager.OpenScene(DFMirrorWorld.MirrorWorldScene, OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        Debug.Log("[DFMirror] PERFTEST entering play mode");
        EditorApplication.EnterPlaymode();
    }
}
