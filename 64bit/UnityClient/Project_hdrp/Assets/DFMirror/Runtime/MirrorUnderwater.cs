// ROUND2 sky (2026-10-26): underwater view. A full-screen quad on the main camera with DFMirror/Underwater
// (Resources/DFMirrorUnderwater.mat), active only while the client reports a water surface (v1.5 waterFlags bit0) and the
// camera is within a metre above it or below it. The shader does the waterline per pixel, absorption / scattering by the
// distance the view ray runs under water, caustics on surfaces below the water and the surface seen from below; the URP
// fog stays the scene's (MirrorEnvironment no longer swaps it to a short murky fog when this is available).
// Colours follow the light: daylight / moonlight / overcast scale the scattered colour and the caustics.
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering;

public class MirrorUnderwater : MonoBehaviour
{
    public Color waterColor = new Color(0.07f, 0.22f, 0.24f);   // scattered colour at noon (sRGB)
    [Tooltip("Distance (m) at which the view is ~95% water colour.")] public float visibility = 26f;
    public bool Available => mat != null;
    public bool Active { get; private set; }
    public float Submerged { get; private set; }   // 0..1, eased

    Material mat; GameObject quad; Transform camT;
    float ease; double lastT = -1;

    public bool Init()
    {
        if (mat) return true;
        var tmpl = Resources.Load<Material>("DFMirrorUnderwater");
        if (!tmpl || !tmpl.shader || !tmpl.shader.isSupported) return false;
        mat = new Material(tmpl) { name = "Mirror underwater" };
        mat.SetTexture("_NoiseTex", MirrorSky.Noise);
        return true;
    }

    /// <param name="cam">main camera transform</param>
    public void Apply(in MirrorHeader h, Transform cam, float day, float overcast, Color sunColor, float sunIntensity, Color ambient)
    {
        if (!Init() || !cam) return;
        bool found = (h.waterFlags & MirrorProtocol.WaterSurfaceFound) != 0;
        float wy = found ? MirrorOrigin.ToUnity(0, h.waterSurfaceY, 0).y : float.NegativeInfinity;
        bool near = found && cam.position.y < wy + 1.0f;
        // eased in / out over ~0.12 s so a flag flicker never pops; the waterline itself is exact per pixel
        float dt = lastT < 0 || h.gameTime < lastT ? 1 : Mathf.Clamp((float)(h.gameTime - lastT), 0, 0.5f);
        lastT = h.gameTime;
        if (!Application.isPlaying) dt = 1;
        ease = Mathf.MoveTowards(ease, near ? 1 : 0, dt / 0.12f);
        Submerged = found && cam.position.y < wy ? ease : 0;
        Active = ease > 0.001f;
        EnsureQuad(cam);
        if (quad.activeSelf != Active) quad.SetActive(Active);
        if (!Active) return;

        float light = Mathf.Lerp(0.14f, 1f, day) * Mathf.Lerp(1f, 0.55f, overcast);
        Color scat = waterColor.linear * light + ambient.linear * 0.05f;
        // red is absorbed first: visibility per channel
        float k = 3f / Mathf.Max(2f, visibility);
        mat.SetVector("_Absorb", new Vector4(k * 2.4f, k * 1.05f, k * 0.95f, 0));
        mat.SetVector("_Scatter", scat);
        Color sky = Color.Lerp(new Color(0.02f, 0.035f, 0.05f), new Color(0.68f, 0.84f, 0.88f), day * Mathf.Lerp(1, 0.6f, overcast));
        float caust = 0.55f * day * (1 - overcast * 0.85f) * Mathf.Clamp01(sunIntensity / 1.5f);
        mat.SetVector("_SkyWindow", new Vector4(sky.linear.r, sky.linear.g, sky.linear.b, caust));
        Color deep = (waterColor * 0.5f).linear * light;
        mat.SetVector("_DeepCol", deep);
        mat.SetVector("_WaterParams", new Vector4(wy, (float)(h.gameTime % 3600.0), ease, visibility));
    }

    /// <summary>Build7: switched off while Crest's underwater effect is in charge (MirrorCrestWater).</summary>
    public void Off()
    {
        ease = 0; Submerged = 0; Active = false;
        if (quad && quad.activeSelf) quad.SetActive(false);
    }

    void EnsureQuad(Transform cam)
    {
        if (quad && camT == cam) return;
        if (!quad)
        {
            quad = GameObject.CreatePrimitive(PrimitiveType.Quad);
            quad.name = "Mirror Underwater";
            var col = quad.GetComponent<Collider>(); if (col) DestroyImmediate(col);
            var mr = quad.GetComponent<MeshRenderer>();
            mr.sharedMaterial = mat; mr.shadowCastingMode = ShadowCastingMode.Off; mr.receiveShadows = false;
            mr.lightProbeUsage = LightProbeUsage.Off; mr.reflectionProbeUsage = ReflectionProbeUsage.Off;
            // the vertex shader draws it full screen; the quad sits in front of the camera so it is never culled
            quad.SetActive(false);
        }
        camT = cam;
        var c = cam.GetComponent<Camera>();
        quad.transform.SetParent(cam, false);
        quad.transform.localPosition = new Vector3(0, 0, (c ? c.nearClipPlane : 0.3f) * 3 + 0.5f);
        quad.transform.localRotation = Quaternion.identity;
        quad.layer = cam.gameObject.layer;
    }
}
