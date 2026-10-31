// Play-mode screenshot helper for batch runs: lets the scene run (Crest water simulates, LODs settle), renders the
// camera to a PNG, then quits the editor. Added by DFWaterShots.RunPlay; not part of the world scenes.
using System.Collections;
using System.IO;
using UnityEngine;

public class DFShotRunner : MonoBehaviour
{
    public Vector3 eye, at;
    public string file;
    public int warmupFrames = 240;
    public int width = 1920, height = 1080;

    IEnumerator Start()
    {
        var cam = Camera.main;
        cam.farClipPlane = 4000; cam.fieldOfView = 60;
        cam.transform.position = eye; cam.transform.LookAt(at);
        for (int i = 0; i < warmupFrames; i++) yield return null;
        yield return new WaitForEndOfFrame();
        var rt = new RenderTexture(width, height, 24, RenderTextureFormat.ARGB32);
        cam.targetTexture = rt; cam.Render();
        RenderTexture.active = rt;
        var tex = new Texture2D(width, height, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, width, height), 0, 0); tex.Apply();
        File.WriteAllBytes(file, tex.EncodeToPNG());
        cam.targetTexture = null; RenderTexture.active = null;
        Debug.Log("[DFWater] play shot " + file);
#if UNITY_EDITOR
        UnityEditor.EditorApplication.Exit(0);
#endif
    }
}
