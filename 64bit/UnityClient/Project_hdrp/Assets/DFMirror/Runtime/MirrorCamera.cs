// Applies the client's camera (absolute world doubles) to this Unity camera every frame, with a floating origin.
// Darkfall world == Unity world, so the tile scenes are in Darkfall coordinates. Two cases:
//  - World.unity (DFWorldStreamer present): the streamer owns the origin shift (worldShift, multiples of 1024 m) and
//    re-centres itself; we just subtract its current shift and make this camera its viewer.
//  - a fixed scene (S18 area etc.): positions are used as-is until the camera is more than recentreDistance from the
//    Unity origin, then every loaded root object is shifted by a multiple of 1024 m (MirrorOrigin) to keep floats precise.
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering.Universal;
using UnityEngine.SceneManagement;

/// <summary>Current Unity-origin offset in Darkfall world coordinates (Unity = Darkfall - Offset).</summary>
public static class MirrorOrigin
{
    public static double X, Y, Z;
    public static DFWorldStreamer Streamer;

    public static Vector3 ToUnity(double x, double y, double z)
    {
        if (Streamer) { var s = Streamer.worldShift; return new Vector3((float)(x - s.x), (float)(y - s.y), (float)(z - s.z)); }
        return new Vector3((float)(x - X), (float)(y - Y), (float)(z - Z));
    }

    /// <summary>Shift every root object of every loaded scene by -(dx,0,dz) and add it to the origin.</summary>
    public static void Recentre(double dx, double dz)
    {
        if (dx == 0 && dz == 0) return;
        var d = new Vector3((float)dx, 0, (float)dz);
        for (int i = 0; i < SceneManager.sceneCount; i++)
        {
            var s = SceneManager.GetSceneAt(i);
            if (!s.isLoaded) continue;
            foreach (var root in s.GetRootGameObjects()) root.transform.position -= d;
        }
        X += dx; Z += dz;
        Debug.Log($"[DFMirror] floating origin now ({X:F0}, {Z:F0})");
    }
}

[DefaultExecutionOrder(-900)]
[RequireComponent(typeof(Camera))]
public class MirrorCamera : MonoBehaviour
{
    [Tooltip("Re-centre the scene when the camera is this far (m, horizontal) from the Unity origin. Ignored when DFWorldStreamer runs.")]
    public float recentreDistance = 8192;
    [Tooltip("Apply the client's near/far planes (otherwise keep the scene's).")]
    public bool applyClipPlanes = true;
    [Tooltip("Never draw less far than this (m); Darkfall's own far plane can be short for its fog. 0 = exact.")]
    public float minFarPlane = 0;

    [Tooltip("v1.4: draw the client's first-person camera layer (hands / held weapon) with a URP overlay camera: same pose, FOV and far plane, near 0.01, depth cleared, so the hands never clip into walls.")]
    public bool firstPersonLayerCamera = true;

    Camera cam, layerCam;

    /// <summary>The first-person camera-layer overlay camera (null until the first Apply).</summary>
    public Camera LayerCamera => layerCam;

    void Awake()
    {
        cam = GetComponent<Camera>();
        if (!MirrorOrigin.Streamer) MirrorOrigin.Streamer = FindFirstObjectByType<DFWorldStreamer>();
        if (MirrorOrigin.Streamer) MirrorOrigin.Streamer.viewer = transform;
        minFarPlane = MirrorArgs.GetFloat("-dfMirrorMinFar", minFarPlane);
    }

    void Update()
    {
        var r = MirrorReader.Instance;
        // AUDIT3 W4-A / U3: header bit6 (client scene) - the client draws this frame and hides our window; the world camera
        // draws nothing meanwhile (culling mask 0, black clear) instead of rendering the hidden world at 5 fps
        bool hide = r && r.ClientSceneActive;
        if (hide != hiddenForClientScene)
        {
            hiddenForClientScene = hide;
            if (hide) { savedMask = cam.cullingMask; savedClear = cam.clearFlags; cam.cullingMask = 0; cam.clearFlags = CameraClearFlags.SolidColor; cam.backgroundColor = Color.black; if (layerCam) SetLayerOn(false); }
            else { cam.cullingMask = savedMask; cam.clearFlags = savedClear; }
        }
        if (hide) return;
        if (r && r.HasFrame && r.Current.InWorld) Apply(r.Current); // flags bit0 clear = load screen, no scene camera
    }
    bool hiddenForClientScene; int savedMask; CameraClearFlags savedClear;
    public bool HiddenForClientScene => hiddenForClientScene;

    public void Apply(in MirrorHeader h)
    {
        if (!cam) cam = GetComponent<Camera>();
        if (!MirrorOrigin.Streamer)
        {
            double fx = h.camX - MirrorOrigin.X, fz = h.camZ - MirrorOrigin.Z;
            if (fx * fx + fz * fz > (double)recentreDistance * recentreDistance)
                MirrorOrigin.Recentre(System.Math.Round(fx / 1024) * 1024, System.Math.Round(fz / 1024) * 1024);
        }
        if (double.IsNaN(h.camX + h.camY + h.camZ) || double.IsInfinity(h.camX + h.camY + h.camZ)) return; // broken client camera: keep the last pose
        transform.position = MirrorOrigin.ToUnity(h.camX, h.camY, h.camZ);
        var q = new Quaternion(h.qx, h.qy, h.qz, h.qw);
        float n2 = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w;
        if (n2 > 1e-6f && !float.IsNaN(n2)) { float inv = 1f / Mathf.Sqrt(n2); transform.rotation = new Quaternion(q.x * inv, q.y * inv, q.z * inv, q.w * inv); }
        if (h.fov > 1 && h.fov < 170) cam.fieldOfView = h.fov;
        if (applyClipPlanes && h.near > 0 && h.far > h.near)
        {
            cam.nearClipPlane = h.near;
            cam.farClipPlane = Mathf.Max(h.far * MirrorGraphics.ViewDistanceScale, minFarPlane);   // Options > Graphics (HDRP) view distance (1 = the client's)
        }
        ApplyLayerCamera(h);
    }

    // v1.4 first-person camera layer (the client's 012c6340 Clear(depth) + 0122c430 near .01 pass, camera_layers.hpp): the
    // main camera culls MirrorActors.FirstPersonUnityLayer; an overlay camera in its URP stack draws only that layer after the
    // world with a cleared depth buffer and the client's layer projection (same FOV / aspect / far, near = header 360 or 0.01).
    void ApplyLayerCamera(in MirrorHeader h)
    {
        int bit = 1 << MirrorActors.FirstPersonUnityLayer;
        if (!firstPersonLayerCamera) { if (layerCam) layerCam.enabled = false; return; }
        cam.cullingMask &= ~bit;
        if (!layerCam)
        {
            var go = new GameObject("Mirror First-Person Layer Camera");
            go.transform.SetParent(transform, false);
            layerCam = go.AddComponent<Camera>();
            layerCam.clearFlags = CameraClearFlags.Depth;
            layerCam.cullingMask = bit;
            layerCam.useOcclusionCulling = false;
            if (MirrorHd.On) MirrorHdFpLayer.Install(cam, layerCam, bit);   // HDRP: a custom pass draws the layer (no camera stack)
            else {
            var data = layerCam.GetUniversalAdditionalCameraData();
            data.renderType = CameraRenderType.Overlay;
            // clearDepth: URP default (m_ClearDepth = true) - the layer never consumes world depth, like the client
            data.renderShadows = false;
            data.renderPostProcessing = false;
            var baseData = cam.GetUniversalAdditionalCameraData();
            if (baseData.renderType != CameraRenderType.Base) baseData.renderType = CameraRenderType.Base;
            if (!baseData.cameraStack.Contains(layerCam)) baseData.cameraStack.Add(layerCam);
            }
        }
        layerCam.transform.localPosition = Vector3.zero; layerCam.transform.localRotation = Quaternion.identity;
        layerCam.fieldOfView = cam.fieldOfView;
        layerCam.nearClipPlane = h.cameraLayerNear > 0 ? h.cameraLayerNear : MirrorProtocol.CameraLayerNear;
        layerCam.farClipPlane = Mathf.Max(cam.farClipPlane, layerCam.nearClipPlane + 1);
        SetLayerOn(MirrorActors.FirstPersonLayerActive);   // edit-mode tests call Apply after MirrorActors.Apply
        // live: re-decided in LateUpdate: MirrorActors (order -700) decides FirstPersonLayerActive after this Update (-900) - reading it
        // here lagged one frame (hands missing for a frame on entering first person, an extra overlay pass on leaving)
    }

    void LateUpdate()
    {
        if (layerCam) SetLayerOn(firstPersonLayerCamera && MirrorActors.FirstPersonLayerActive && !hiddenForClientScene);
        var r = MirrorReader.Instance;
        if (r && r.HasFrame && !r.Current.InWorld && layerCam) SetLayerOn(false);
    }

    /// <summary>URP: the overlay camera; HDRP: the layer camera stays disabled (a view only) and the custom pass is switched.</summary>
    void SetLayerOn(bool on)
    {
        if (!layerCam) return;
        if (MirrorHd.On) { layerCam.enabled = false; MirrorHdFpLayer.SetActive(on); }
        else layerCam.enabled = on;
    }
    /// <summary>The first-person layer is drawn this frame (URP overlay camera or HDRP custom pass).</summary>
    public bool LayerOn => layerCam && (MirrorHd.On ? MirrorHdFpLayer.Active : layerCam.enabled);
}
