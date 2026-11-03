// ROUND2 sky (2026-10-26): rain impact splashes around the camera. One ParticleSystem (no emission module; particles are
// emitted by hand on the ground) with Resources/DFMirrorSkyFx.mat and a small generated crown-splash texture. Ground =
// the terrain height under each point (Terrain.SampleHeight, cheap; the tile colliders are stripped so there is no
// raycast), or the water surface when the client reports one above the terrain there (v1.5 waterSurfaceY).
// Up to ~900 splashes/s at full rain inside 14 m, 0.3 s life (~270 alive). Snow has no splashes.
// Limit: no roofs (a splash can appear on the floor inside a building while it rains outside, like the Gaia rain itself).
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering;

public class MirrorRainSplash : MonoBehaviour
{
    public float splashesPerSecond = 900, radius = 14, minRadius = 1.2f, size = 0.55f, life = 0.3f, lift = 0.12f;
    ParticleSystem ps; Material mat;
    float carry; Terrain[] terrains = new Terrain[0]; int terrainFrame = -1;
    static bool terrainsDirty = true, hooked;
    static void MarkTerrainsDirty() { terrainsDirty = true; }
    static void Hook()
    {
        if (hooked) return; hooked = true;
        UnityEngine.SceneManagement.SceneManager.sceneLoaded += (s, m) => MarkTerrainsDirty();
        UnityEngine.SceneManagement.SceneManager.sceneUnloaded += s => MarkTerrainsDirty();
    }
    System.Random rng = new System.Random(5);
    public int Emitted { get; private set; }

    bool Init()
    {
        if (ps) return true;
        var tmpl = Resources.Load<Material>("DFMirrorSkyFx");
        if (!tmpl || !tmpl.shader || !tmpl.shader.isSupported) return false;
        mat = new Material(tmpl) { name = "Mirror rain splash" };
        mat.SetFloat("_SrcBlend", (float)BlendMode.SrcAlpha); mat.SetFloat("_DstBlend", (float)BlendMode.OneMinusSrcAlpha);
        mat.SetFloat("_Fog", 1);
        mat.SetTexture("_MainTex", SplashTexture());
        var go = new GameObject("Mirror Rain Splashes");
        ps = go.AddComponent<ParticleSystem>();
        ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var main = ps.main;
        main.loop = true; main.playOnAwake = false; main.simulationSpace = ParticleSystemSimulationSpace.World;
        main.startLifetime = life; main.startSpeed = 0; main.maxParticles = 1500; main.gravityModifier = 0;
        main.startSize = size;
        var em = ps.emission; em.enabled = false;
        var shape = ps.shape; shape.enabled = false;
        var sol = ps.sizeOverLifetime; sol.enabled = true;
        sol.size = new ParticleSystem.MinMaxCurve(1, new AnimationCurve(new Keyframe(0, 0.35f), new Keyframe(0.4f, 1f), new Keyframe(1, 1.15f)));
        var col = ps.colorOverLifetime; col.enabled = true;
        var g = new Gradient();
        g.SetKeys(new[] { new GradientColorKey(Color.white, 0), new GradientColorKey(Color.white, 1) },
                  new[] { new GradientAlphaKey(0.9f, 0), new GradientAlphaKey(0.7f, 0.45f), new GradientAlphaKey(0, 1) });
        col.color = g;
        var tsa = ps.textureSheetAnimation; tsa.enabled = true; tsa.numTilesX = 4; tsa.numTilesY = 1;
        tsa.animation = ParticleSystemAnimationType.WholeSheet; tsa.frameOverTime = new ParticleSystem.MinMaxCurve(1, AnimationCurve.Linear(0, 0, 1, 1));
        var r = ps.GetComponent<ParticleSystemRenderer>();
        r.sharedMaterial = mat; r.renderMode = ParticleSystemRenderMode.Billboard; r.alignment = ParticleSystemRenderSpace.View;
        r.shadowCastingMode = ShadowCastingMode.Off; r.receiveShadows = false; r.lightProbeUsage = LightProbeUsage.Off; r.reflectionProbeUsage = ReflectionProbeUsage.Off;
        r.pivot = new Vector3(0, 0.45f, 0);   // the crown's base on the ground
        r.maxParticleSize = 0.2f;
        ps.Play();
        return true;
    }

    /// <param name="rain">smoothed rain (incl. storm) 0..1</param>
    public void Apply(in MirrorHeader h, Transform cam, float rain, float daylight, float dt)
    {
        if (rain < 0.02f || !cam) { carry = 0; return; }
        if (!Init()) return;
        // AUDIT3 U7: Terrain.activeTerrains allocates a new array: refreshed only when a scene was loaded / unloaded (and in edit mode)
        Hook();
        if (terrainsDirty || !Application.isPlaying) { terrains = Terrain.activeTerrains; terrainsDirty = false; terrainFrame = Time.frameCount; }
        bool water = (h.waterFlags & MirrorProtocol.WaterSurfaceFound) != 0;
        float wy = water ? MirrorOrigin.ToUnity(0, h.waterSurfaceY, 0).y : float.NegativeInfinity;
        if (MirrorOcean.Active ? MirrorOcean.CameraBelowSurface : h.CameraUnderwater) return;   // modern ocean: the visible surface
        // brightness follows the light (white-grey by day, faint blue-grey at night)
        var c = Color.Lerp(new Color(0.22f, 0.25f, 0.3f, 1), new Color(0.85f, 0.88f, 0.92f, 1), daylight);
        mat.SetColor("_Color", new Color(c.r, c.g, c.b, Mathf.Lerp(0.5f, 0.95f, rain)));
        carry += splashesPerSecond * rain * Mathf.Clamp(dt, 0, 0.1f);
        int n = Mathf.Min((int)carry, 120); carry -= n;
        var ep = new ParticleSystem.EmitParams();
        var p0 = cam.position;
        for (int i = 0; i < n; i++)
        {
            // uniform over the disc, denser near the camera where splashes are visible
            float a = (float)rng.NextDouble() * Mathf.PI * 2, rr = Mathf.Lerp(minRadius, radius, Mathf.Pow((float)rng.NextDouble(), 0.75f));
            float x = p0.x + Mathf.Cos(a) * rr, z = p0.z + Mathf.Sin(a) * rr;
            if (!Ground(x, z, out float y)) continue;
            if (y < wy) { if (MirrorOcean.Active) continue; y = wy; }   // modern ocean: no rings on the flat plane under / over the waves
            if (y > p0.y + 3) continue;                  // above the camera: a cliff top / roof line, skip
            ep.position = new Vector3(x, y + lift, z);  // a little above the ground so short grass does not hide every splash
            ep.startSize = size * (0.7f + 0.6f * (float)rng.NextDouble());
            ep.startLifetime = life * (0.8f + 0.4f * (float)rng.NextDouble());
            ps.Emit(ep, 1);
            Emitted++;
        }
    }

    /// <summary>Edit-mode tests: advance the splashes (play mode simulates them itself).</summary>
    public void Simulate(float seconds) { if (ps) ps.Simulate(seconds, false, false, false); }

    bool Ground(float x, float z, out float y)
    {
        foreach (var t in terrains)
        {
            if (!t) continue;
            var p = t.transform.position; var s = t.terrainData.size;
            if (x >= p.x && x <= p.x + s.x && z >= p.z && z <= p.z + s.z) { y = t.SampleHeight(new Vector3(x, 0, z)) + p.y; return true; }
        }
        y = 0; return false;
    }

    /// <summary>4 frames of a crown splash (droplets thrown up and out, then falling), white with alpha.</summary>
    static Texture2D SplashTexture()
    {
        const int W = 64, H = 64, F = 4;
        var tex = new Texture2D(W * F, H, TextureFormat.RGBA32, true) { wrapMode = TextureWrapMode.Clamp, name = "rain splash" };
        var px = new Color32[W * F * H];
        var r = new System.Random(3);
        var drops = new Vector3[9];
        for (int i = 0; i < drops.Length; i++) drops[i] = new Vector3((float)r.NextDouble() * 2 - 1, 0.5f + (float)r.NextDouble() * 0.5f, 0.7f + (float)r.NextDouble() * 0.6f);
        for (int f = 0; f < F; f++)
        {
            float t = (f + 0.5f) / F;
            for (int y = 0; y < H; y++)
                for (int x = 0; x < W; x++)
                {
                    float u = (x + 0.5f) / W * 2 - 1, v = (y + 0.5f) / H;          // v = 0 bottom
                    float a = 0;
                    // ring on the ground (flattened ellipse) growing
                    float ring = Mathf.Abs(Mathf.Sqrt(u * u + Mathf.Pow((v - 0.08f) / 0.12f, 2)) - (0.25f + 0.55f * t));
                    a = Mathf.Max(a, Mathf.Clamp01(1 - ring / 0.08f) * (1 - t) * 0.8f);
                    // droplets on ballistic arcs
                    foreach (var d in drops)
                    {
                        float dx = d.x * 0.75f * t, dy = 0.08f + d.y * (1.6f * t - 1.5f * t * t) * d.z;
                        float rr = Mathf.Sqrt((u - dx) * (u - dx) * 0.6f + (v - dy) * (v - dy) * 2.5f);
                        a = Mathf.Max(a, Mathf.Clamp01(1 - rr / 0.07f) * (1 - t * 0.6f));
                    }
                    // the column in the middle at the start
                    if (f == 0) a = Mathf.Max(a, Mathf.Clamp01(1 - Mathf.Abs(u) / 0.08f) * Mathf.Clamp01(1 - v / 0.45f));
                    px[y * W * F + f * W + x] = new Color32(255, 255, 255, (byte)(Mathf.Clamp01(a) * 255));
                }
        }
        tex.SetPixels32(px); tex.Apply(true);
        return tex;
    }
}
