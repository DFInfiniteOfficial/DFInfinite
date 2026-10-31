// Opens the streaming World scene and starts Play mode, so you can fly around right away.
// Menu: Darkfall > Fly around the world.  Launch: Unity.exe -projectPath 64bit\UnityClient\Project -executeMethod DFWorldPlay.Open
using UnityEngine;
using UnityEditor;
using UnityEditor.SceneManagement;

public static class DFWorldPlay
{
    [MenuItem("Darkfall/Fly around the world")]
    public static void Open()
    {
        EditorSceneManager.OpenScene("Assets/DFWorld/Scenes/World.unity");
        EditorApplication.isPlaying = true;
    }

    // Start the streaming world at the Shoal alfar cavern city so you fly straight into the caves.
    [MenuItem("Darkfall/Fly the caves (Shoal)")]
    public static void OpenShoal() { StartAt(new Vector3(-2222, 0, -6352), 156, 95); } // lower level, inside the gate, facing the ramp tunnel

    static void StartAt(Vector3 darkfallXZ, float eyeY, float yaw = 45)
    {
        EditorSceneManager.OpenScene("Assets/DFWorld/Scenes/World.unity");
        var streamer = UnityEngine.Object.FindFirstObjectByType<DFWorldStreamer>();
        var cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>();
        if (streamer != null && cam != null)
        {
            streamer.worldShift = new Vector3(darkfallXZ.x, 0, darkfallXZ.z);
            cam.transform.position = new Vector3(0, eyeY, 0);
            cam.transform.rotation = Quaternion.Euler(5, yaw, 0);
        }
        EditorApplication.isPlaying = true;
    }
}
