// ROUND2 perf: world-streaming soak test entry (batch): opens DFMirror_World and enters play mode; MirrorStreamPerfDriver
// walks / jumps a fake client camera for ~10 minutes, logs frame-time percentiles + memory, and exits.
//   Unity.exe -batchmode -projectPath ... -executeMethod DFMirrorStreamTest.Run -dfMirrorStreamTest <outDir>
//             -dfMirrorName Local\DF64UnityMirror_v1_stream_<x> [-dfMirrorPerfLabel before|after] [-dfMirrorStreamScale 1]
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorStreamTest
{
    public static void Run()
    {
        var name = MirrorArgs.Get("-dfMirrorName");
        if (MirrorArgs.Get("-dfMirrorStreamTest") == null || string.IsNullOrEmpty(name) || name == DFMirror.MirrorProtocol.MappingName)
        { Debug.LogError("[DFMirror] STREAMTEST needs -dfMirrorStreamTest <dir> and a private -dfMirrorName"); EditorApplication.Exit(2); return; }
        EditorSceneManager.OpenScene(DFMirrorWorld.MirrorWorldScene, OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        Debug.Log("[DFMirror] STREAMTEST entering play mode");
        EditorApplication.EnterPlaymode();
    }
}
