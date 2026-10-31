// Build7 (2026-10-26): environment lighting from OUR sky in the player.
// DFMirror_World.unity has no baked lighting data, and DynamicGI.UpdateEnvironment() does nothing in a player without it:
// Build7's player kept Unity's built-in Default-Skybox-Cubemap as the default reflection and a dull ambient probe (0.07), so
// Crest's water (which uses only the default reflection) rendered black and the whole world was darker than in the editor
// tests (where the editor regenerates the environment from the skybox).
// This renders the current skybox (MirrorSky's DFMirror/Sky: sun disc <= 0.8 deg, baked Gaia sun painted out, clouds, night)
// into a cubemap with a sky-only camera (6 x 90-degree renders), sets it as the custom default reflection, and projects it
// to the ambient SH probe (RenderSettings.ambientProbe; MirrorEnvironment.ComposeAmbient adds lightning on top).
// Refreshed on Request() (time of day moved, MirrorEnvironment) and every refreshSeconds (clouds, weather). In the editor
// it replaces DynamicGI.UpdateEnvironment too, so editor tests show what the player shows. -dfMirrorUnityEnv = old path.
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.Universal;

public class MirrorEnvProbe : MonoBehaviour
{
    public static MirrorEnvProbe Instance { get; private set; }
    public static bool Enabled => !MirrorArgs.Has("-dfMirrorUnityEnv") && !MirrorHd.On;   // HDRP: the DFMirror HDRP sky gives ambient + reflections
    [Tooltip("Seconds between refreshes (moving clouds / weather).")] public float refreshSeconds = 4f;
    public int faceSize = 64, readSize = 8;

    Camera cam; RenderTexture face, cube, small; Cubemap cubeTex; float next; bool requested = true;
    static readonly Vector3[] fwd = { Vector3.right, Vector3.left, Vector3.up, Vector3.down, Vector3.forward, Vector3.back };
    static readonly Vector3[] up = { Vector3.down, Vector3.down, Vector3.forward, Vector3.back, Vector3.down, Vector3.down };
    readonly Color[][] faceData = new Color[6][]; int pendingReads; bool logged;

    public static void Request()
    {
        if (MirrorHd.On) return;
        if (!Enabled || !Application.isPlaying) { DynamicGI.UpdateEnvironment(); return; }
        if (!Instance) new GameObject("Mirror Env Probe") { hideFlags = HideFlags.DontSave }.AddComponent<MirrorEnvProbe>();
        Instance.requested = true;
    }

    void Awake() { Instance = this; }
    void OnDestroy() { if (Instance == this) Instance = null; if (face) face.Release(); if (cube) cube.Release(); if (small) small.Release(); if (cubeTex) Destroy(cubeTex); }

    void LateUpdate()
    {
        var mr = MirrorReader.Instance;
        if (mr && mr.ClientSceneActive) return;   // AUDIT3 U3: bit6 - nothing of ours is visible
        if (!requested && Time.unscaledTime < next) return;
        if (pendingReads > 0) return;
        requested = false; next = Time.unscaledTime + refreshSeconds;
        Render();
    }

    void Render()
    {
        if (!RenderSettings.skybox) return;
        // World.unity's single realtime "Reflection Probe" sits at y 0 (under the terrain) with a 2 km box around the Unity
        // origin: it gave the water near the origin a black reflection in the player. The sky cubemap replaces it everywhere.
        foreach (var p in FindObjectsByType<ReflectionProbe>(FindObjectsSortMode.None)) if (p.enabled) { p.enabled = false; Debug.Log($"[DFMirror] env probe: scene reflection probe '{p.name}' at {p.transform.position} disabled"); }
        if (!cam)
        {
            var go = new GameObject("Mirror Env Probe Camera") { hideFlags = HideFlags.HideAndDontSave };
            go.transform.SetParent(transform, false);
            cam = go.AddComponent<Camera>();
            cam.enabled = false; cam.cullingMask = 0; cam.clearFlags = CameraClearFlags.Skybox;
            cam.fieldOfView = 90; cam.aspect = 1; cam.nearClipPlane = 0.1f; cam.farClipPlane = 10f;
            cam.allowMSAA = false; cam.allowHDR = true; cam.useOcclusionCulling = false;
            var d = cam.GetUniversalAdditionalCameraData();
            d.renderPostProcessing = false; d.renderShadows = false; d.requiresColorOption = CameraOverrideOption.Off; d.requiresDepthOption = CameraOverrideOption.Off;
        }
        if (!face) { face = new RenderTexture(faceSize, faceSize, 16, RenderTextureFormat.ARGBHalf) { name = "Mirror env face" }; face.Create(); }
        if (!small) { small = new RenderTexture(readSize, readSize, 0, RenderTextureFormat.ARGBHalf) { name = "Mirror env small" }; small.Create(); }
        if (!cube)
        {
            cube = new RenderTexture(faceSize, faceSize, 0, RenderTextureFormat.ARGBHalf) { dimension = TextureDimension.Cube, useMipMap = true, autoGenerateMips = false, name = "Mirror sky reflection" };
            cube.Create();
        }
        var main = Camera.main;
        cam.transform.position = main ? main.transform.position : Vector3.zero;
        cam.targetTexture = face;
        for (int f = 0; f < 6; f++)
        {
            cam.transform.rotation = Quaternion.LookRotation(fwd[f], up[f]);
            cam.Render();
            Graphics.CopyTexture(face, 0, 0, cube, f, 0);
            Graphics.Blit(face, small);
            int fi = f; pendingReads++;
            AsyncGPUReadback.Request(small, 0, r =>
            {
                pendingReads--;
                if (!r.hasError) faceData[fi] = ToColors(r.GetData<ushort>());
                if (pendingReads == 0) ApplyAmbient();
            });
        }
        cam.targetTexture = null;
        cube.GenerateMips();
        // the default reflection only takes a Cubemap (a cube RenderTexture was ignored in the player): GPU copy into one
        if (!cubeTex) cubeTex = new Cubemap(faceSize, TextureFormat.RGBAHalf, true) { name = "Mirror sky reflection" };
        Graphics.CopyTexture(cube, cubeTex);
        RenderSettings.defaultReflectionMode = DefaultReflectionMode.Custom;
        RenderSettings.customReflectionTexture = cubeTex;
    }

    Color[] ToColors(Unity.Collections.NativeArray<ushort> half)
    {
        var c = new Color[half.Length / 4];
        for (int i = 0; i < c.Length; i++)
            c[i] = new Color(Mathf.HalfToFloat(half[i * 4]), Mathf.HalfToFloat(half[i * 4 + 1]), Mathf.HalfToFloat(half[i * 4 + 2]), 1);
        return c;
    }

    // radiance -> Unity ambient SH: every texel as a directional light weighted by its solid angle / pi
    void ApplyAmbient()
    {
        var sh = new SphericalHarmonicsL2();
        int n = readSize; float total = 0;
        for (int f = 0; f < 6; f++)
        {
            var data = faceData[f]; if (data == null || data.Length < n * n) return;
            var rot = Quaternion.LookRotation(fwd[f], up[f]);
            for (int y = 0; y < n; y++)
                for (int x = 0; x < n; x++)
                {
                    float u = (x + 0.5f) / n * 2 - 1, v = (y + 0.5f) / n * 2 - 1;
                    // render textures are read bottom-up: row y = +v (camera up)
                    var local = new Vector3(u, v, 1);
                    float len2 = local.sqrMagnitude, dw = (4f / (n * n)) / (len2 * Mathf.Sqrt(len2)); // texel solid angle
                    var dir = rot * local.normalized;
                    var col = data[y * n + x];
                    if (float.IsNaN(col.r) || float.IsInfinity(col.r)) continue;
                    sh.AddDirectionalLight(dir, col, dw / Mathf.PI);
                    total += dw;
                }
        }
        RenderSettings.ambientMode = AmbientMode.Skybox;
        RenderSettings.ambientProbe = sh;
        if (!logged)
        {
            logged = true;
            var outCols = new Color[2]; sh.Evaluate(new[] { Vector3.up, Vector3.down }, outCols);
            var dt = ReflectionProbe.defaultTexture;
            Debug.Log($"[DFMirror] env probe: default reflection now {(dt ? dt.name + " " + dt.GetType().Name : "null")}, decode {ReflectionProbe.defaultTextureHDRDecodeValues}, intensity {RenderSettings.reflectionIntensity}, bounces {RenderSettings.reflectionBounces}");
            Debug.Log($"[DFMirror] env probe: sky cubemap {faceSize}px as default reflection + ambient SH (solid angle {total:F2}, up {outCols[0]}, down {outCols[1]})");
        }
    }
}
