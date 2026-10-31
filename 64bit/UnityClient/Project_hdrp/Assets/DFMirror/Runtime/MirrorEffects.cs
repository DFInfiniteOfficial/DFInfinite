// v1.3 effects (MIRROR_PROTOCOL.md "## v1.3 effects"): draws the client's particles (quad emitters / explosion sprites /
// spherical-light glows), tracer ribbons, dynamic point lights and blood splats inside the Unity scene, so the scene depth
// occludes them (in mirror-only the client no longer draws them into its UI image).
//  * Particle batches -> one dynamic mesh per (texture, blend, fog) group, 4 vertices per particle; the billboard is expanded
//    in DFMirror/EffectParticle's vertex shader along the Unity camera's right/up (the original ViewMatrixTranspose law), so
//    the meshes only change when a new mirror frame arrives.
//  * Tracers -> triangle-list meshes from the client's camera-facing strips (vertex colour, white texture).
//  * Lights -> pooled URP point lights, the maxLights most important (radius^2 / distance^2) within maxLightDistance; no
//    shadows; intensity grows with the radius (the original brightens the whole sphere evenly, URP falls off with 1/d^2).
//  * Blood -> pooled cubes with DFMirror/BloodDecal (screen-space volume test against the depth texture). The volume meshes
//    (squirt_ball_04.x / _05.x) have radius ~0.5 in object units: cube scale = splat scale (before ROUND2 fx: 2x, i.e. 8x the
//    volume) and the palette colour goes in raw (SetVector; SetColor linearised the gamma colour twice -> black "shadow blobs").
//  * World flames (torches, braziers, campfires, candles, lanterns) light the scene through MirrorFlameLights (added here).
// Textures: Resources/DFMirrorFx/<stem>.png (Tools\convert_actors.py --effects / --effects-missing). Unknown names fall back to
// a soft dot and are appended once to Tools\out\missing_effects.txt ("texture <name>").
using System;
using System.Collections.Generic;
using System.IO;
using System.Runtime.InteropServices;
using DFMirror;
using UnityEngine;
using UnityEngine.Rendering;

[DefaultExecutionOrder(-600)]
public class MirrorEffects : MonoBehaviour
{
    [Tooltip("Point lights drawn at once (nearest to the camera); URP forward lights each object with at most 4 additional lights.")]
    public int maxLights = 8;
    [Tooltip("URP intensity of a spherical light at palette alpha 1 and outer radius 2.5 m (grows linearly with the radius up to 4x).")]
    public float lightIntensity = 4f;
    [Tooltip("Spherical lights farther than this (plus their radius) from the camera are not drawn.")]
    public float maxLightDistance = 120f;
    [Tooltip("Soft particles: fade over this many metres where a quad meets the scene (0 = hard).")]
    public float softFade = 0.35f;
    public bool drawParticles = true, drawTracers = true, drawLights = true, drawDecals = true;

    public int LastBatches { get; private set; }
    public int LastParticles { get; private set; }
    public int LastTracers { get; private set; }
    public int LastLights { get; private set; }
    public int LastDecals { get; private set; }
    public uint LastFlags { get; private set; }

    class Group
    {
        public GameObject go; public Mesh mesh; public Material mat; public MeshRenderer renderer;
        public readonly List<Vector3> pos = new List<Vector3>(); public readonly List<Vector2> uv = new List<Vector2>();
        public readonly List<Vector4> corner = new List<Vector4>(); public readonly List<Color32> col = new List<Color32>();
        public readonly List<int> idx = new List<int>(); public Vector3 min, max; public int unused; public string key;
        public void Clear() { pos.Clear(); uv.Clear(); corner.Clear(); col.Clear(); idx.Clear(); min = Vector3.positiveInfinity; max = Vector3.negativeInfinity; }
        public void Grow(Vector3 p, float r) { min = Vector3.Min(min, p - new Vector3(r, r, r)); max = Vector3.Max(max, p + new Vector3(r, r, r)); }
    }
    readonly Dictionary<string, Group> groups = new Dictionary<string, Group>();
    // (texture name as sent, blend, fog) -> group: names are interned by MirrorProtocol.ReadName, so this lookup builds no strings
    // (before 2026-10-26: Stem() + key concatenation per batch per frame)
    readonly Dictionary<(string, uint, bool), Group> groupByName = new Dictionary<(string, uint, bool), Group>();
    readonly List<string> dead = new List<string>();
    readonly List<(string, uint, bool)> deadNames = new List<(string, uint, bool)>();
    readonly List<Light> lights = new List<Light>();
    readonly List<GameObject> decals = new List<GameObject>();
    readonly List<MeshRenderer> decalRenderers = new List<MeshRenderer>();
    Transform root;
    Material particleTemplate, bloodTemplate;
    MaterialPropertyBlock mpb;
    struct LightPick { public Vector3 p; public Color c; public float range, d2; }
    readonly List<LightPick> picks = new List<LightPick>();

    void OnDisable() { foreach (var g in groups.Values) if (g.renderer) g.renderer.enabled = false; foreach (var l in lights) if (l) l.enabled = false; foreach (var d in decals) if (d) d.SetActive(false); }

    void Update()
    {
        var r = MirrorReader.Instance;
        if (r && r.ClientSceneActive) return;   // AUDIT3 U3: bit6 - the client draws this frame, our window is hidden
        if (r && r.HasFrame && r.NewFrameThisUpdate && !(r.HeaderOnlyThisUpdate && r.Current.InWorld)) Apply(r, Camera.main);
    }

    Camera depthCamera;
    void Init()
    {
        if (root) return;
        root = new GameObject("DFMirrorEffects").transform; root.SetParent(transform, false);
        if (!GetComponent<MirrorFlameLights>() && !MirrorFlameLights.DisabledByArgs) gameObject.AddComponent<MirrorFlameLights>();
        particleTemplate = Resources.Load<Material>("DFMirrorEffect");
        if (!particleTemplate) { var sh = Shader.Find("DFMirror/EffectParticle"); if (sh) particleTemplate = new Material(sh); }
        bloodTemplate = Resources.Load<Material>("DFMirrorBlood");
        if (!bloodTemplate) { var sh = Shader.Find("DFMirror/BloodDecal"); if (sh) bloodTemplate = new Material(sh); }
        if (!particleTemplate) Debug.LogWarning("[DFMirror] effects: DFMirror/EffectParticle shader missing - particles not drawn");
        mpb = new MaterialPropertyBlock();
    }

    /// <summary>Show / hide everything this component draws (tests compare the scene with and without effects).</summary>
    public void SetVisible(bool on) { Init(); root.gameObject.SetActive(on); }

    /// <summary>Rebuild every effect from the reader's last frame. Public for the batch tests.</summary>
    public void Apply(MirrorReader r, Camera cam) => ApplyBlock(r.Current.InWorld, r.Current.eventTableOffset, r.EffectsData, r.EffectsBytes, cam);

    /// <summary>Rebuild every effect from a raw effects block (bytes from the header's eventTableOffset = baseOff). Public for tests
    /// that build a block in memory (DFMirrorFxLookTest).</summary>
    public void ApplyBlock(bool inWorld, uint baseOff, byte[] buf, int bytes, Camera cam)
    {
        Init();
        // vertices / lights / decals are written in Unity WORLD coordinates: keep the root at the world origin even when
        // MirrorOrigin.Recentre shifted the rig (unity_audit m7: particles were off by the shift in fixed-scene builds)
        if (root.position != Vector3.zero || root.rotation != Quaternion.identity) root.SetPositionAndRotation(Vector3.zero, Quaternion.identity);
        if (cam && cam != depthCamera)
        {   // blood + soft particles read the scene depth: request it even when the pipeline asset does not (High/Medium/Low)
            depthCamera = cam;
            var cd = MirrorHd.On ? null : cam.GetComponent<UnityEngine.Rendering.Universal.UniversalAdditionalCameraData>();   // HDRP: depth is always there
            if (cd) cd.requiresDepthOption = UnityEngine.Rendering.Universal.CameraOverrideOption.On;
        }
        foreach (var g in groups.Values) g.Clear();
        picks.Clear();
        int nb = 0, np = 0, nt = 0, nd = 0; uint flags = 0;
        bool ok = inWorld && bytes >= MirrorProtocol.EffectsHeaderBytes && buf != null && BitConverter.ToUInt32(buf, MirrorProtocol.FX_Magic) == MirrorProtocol.EffectsMagic;
        if (ok)
        {
            flags = U(buf, MirrorProtocol.FX_Flags);
            bool Table(int countAt, int offAt, int size, out int count, out int off)
            {
                count = (int)U(buf, countAt); long o = (long)U(buf, offAt) - baseOff; off = (int)o;
                return count == 0 || (o >= MirrorProtocol.EffectsHeaderBytes && o + (long)count * size <= bytes);
            }
            ok = Table(MirrorProtocol.FX_BatchCount, MirrorProtocol.FX_BatchOffset, MirrorProtocol.EffectBatchBytes, out int bc, out int bo)
               & Table(MirrorProtocol.FX_ParticleCount, MirrorProtocol.FX_ParticleOffset, MirrorProtocol.EffectParticleBytes, out int pc, out int po)
               & Table(MirrorProtocol.FX_LightCount, MirrorProtocol.FX_LightOffset, MirrorProtocol.EffectLightBytes, out int lc, out int lo)
               & Table(MirrorProtocol.FX_TracerCount, MirrorProtocol.FX_TracerOffset, MirrorProtocol.EffectTracerBytes, out int tc, out int to)
               & Table(MirrorProtocol.FX_VertexCount, MirrorProtocol.FX_VertexOffset, MirrorProtocol.EffectTracerVertexBytes, out int vc, out int vo)
               & Table(MirrorProtocol.FX_DecalCount, MirrorProtocol.FX_DecalOffset, MirrorProtocol.EffectDecalBytes, out int dc, out int dO);
            if (ok)
            {
                if (drawParticles && particleTemplate) { var parts = MemoryMarshal.Cast<byte, float>(new ReadOnlySpan<byte>(buf, po, pc * MirrorProtocol.EffectParticleBytes)); nb = Batches(buf, bo, bc, parts, pc, ref np); }
                if (drawTracers && particleTemplate) nt = Tracers(buf, to, tc, vo, vc);
                if (drawLights) Lights(buf, lo, lc, cam);
                if (drawDecals && bloodTemplate) nd = Decals(buf, dO, dc);
            }
        }
        if (!ok || !drawDecals) nd = Decals(buf, 0, 0);
        if (!ok || !drawLights) picks.Clear();
        PlaceLights();
        dead.Clear();
        foreach (var kv in groups)
        {
            var g = kv.Value;
            if (g.pos.Count == 0) { g.mesh.Clear(); g.renderer.enabled = false; if (++g.unused > 600) dead.Add(kv.Key); continue; }
            g.unused = 0; g.mesh.Clear();
            var fmt = g.pos.Count > 65000 ? IndexFormat.UInt32 : IndexFormat.UInt16;
            if (g.mesh.indexFormat != fmt) g.mesh.indexFormat = fmt;
            g.mesh.SetVertices(g.pos); g.mesh.SetUVs(0, g.uv); g.mesh.SetUVs(1, g.corner); g.mesh.SetColors(g.col); g.mesh.SetTriangles(g.idx, 0, false);
            g.mesh.bounds = new Bounds((g.min + g.max) * 0.5f, g.max - g.min);
            g.renderer.enabled = true;
        }
        if (dead.Count > 0)
        {
            deadNames.Clear();
            foreach (var kv in groupByName) if (dead.Contains(kv.Value.key)) deadNames.Add(kv.Key);
            foreach (var k in deadNames) groupByName.Remove(k);
            foreach (var k in dead) { var g = groups[k]; Destroy(g.go); Destroy(g.mesh); Destroy(g.mat); groups.Remove(k); }
        }
        LastBatches = nb; LastParticles = np; LastTracers = nt; LastLights = picks.Count; LastDecals = nd; LastFlags = flags;
    }

    static bool Finite(double v) => !double.IsNaN(v) && !double.IsInfinity(v);
    static uint U(byte[] b, int o) => BitConverter.ToUInt32(b, o);
    static float F(byte[] b, int o) => BitConverter.ToSingle(b, o);
    static double D(byte[] b, int o) => BitConverter.ToDouble(b, o);

    int Batches(byte[] buf, int bo, int bc, ReadOnlySpan<float> p, int pc, ref int drawn)
    {
        int n = 0;
        for (int i = 0; i < bc; i++)
        {
            int b = bo + i * MirrorProtocol.EffectBatchBytes;
            uint kind = U(buf, b + 8), blend = U(buf, b + 12), first = U(buf, b + 16), count = U(buf, b + 20), bflags = U(buf, b + 24);
            if (count == 0 || (long)first + count > pc) continue;
            double bx = D(buf, b + 32), by = D(buf, b + 40), bz = D(buf, b + 48);
            if (!Finite(bx + by + bz)) continue;
            var origin = MirrorOrigin.ToUnity(bx, by, bz);
            string tex = MirrorProtocol.ReadName(buf, b + 56, MirrorProtocol.EffectTextureBytes);
            // AUDIT3 L5-07: batch flag bit0 = the client's HDR technique (colours above 1): its own group, colour x hdrScale
            var g = GroupFor(tex, blend | ((bflags & MirrorProtocol.EffectBatchHdr) != 0 ? HdrBlendBit : 0u), (bflags & MirrorProtocol.EffectBatchFog) != 0);
            for (uint k = 0; k < count; k++)
            {
                int f = (int)(first + k) * 12;   // 48 bytes = 12 floats: pos3 size rot rgba uv2 uvScale
                var c = origin + new Vector3(p[f], p[f + 1], p[f + 2]);
                float size = p[f + 3], rot = p[f + 4], ox = p[f + 9], oy = p[f + 10], s = p[f + 11];
                var col = new Color32(B(p[f + 5]), B(p[f + 6]), B(p[f + 7]), B(p[f + 8]));
                if (col.a == 0 || !(size > 0) || float.IsNaN(c.x + c.y + c.z)) continue;
                int v = g.pos.Count;
                // corners as the original launch / explosion mesh: (-.5,-.5) uv(0,1), (-.5,.5) uv(0,0), (.5,.5) uv(1,0), (.5,-.5) uv(1,1); D3D v -> Unity 1-v
                Corner(g, c, -.5f, -.5f, size, rot, ox, 1 - (oy + s), col);
                Corner(g, c, -.5f, .5f, size, rot, ox, 1 - oy, col);
                Corner(g, c, .5f, .5f, size, rot, ox + s, 1 - oy, col);
                Corner(g, c, .5f, -.5f, size, rot, ox + s, 1 - (oy + s), col);
                g.idx.Add(v); g.idx.Add(v + 1); g.idx.Add(v + 2); g.idx.Add(v); g.idx.Add(v + 2); g.idx.Add(v + 3);
                g.Grow(c, size);
                drawn++;
            }
            n++;
        }
        return n;
    }
    static byte B(float x) => (byte)Mathf.Clamp(Mathf.RoundToInt(x * 255f), 0, 255);
    static void Corner(Group g, Vector3 c, float x, float y, float size, float rot, float u, float v, Color32 col)
    {
        g.pos.Add(c); g.uv.Add(new Vector2(u, v)); g.corner.Add(new Vector4(x, y, size, rot)); g.col.Add(col);
    }

    int Tracers(byte[] buf, int to, int tc, int vo, int vc)
    {
        int n = 0;
        for (int i = 0; i < tc; i++)
        {
            int t = to + i * MirrorProtocol.EffectTracerBytes;
            uint first = U(buf, t + 16), count = U(buf, t + 20), blend = U(buf, t + 28), tflags = U(buf, t + 56);
            if (count < 3 || (long)first + count > vc) continue;
            double ox = D(buf, t + 32), oy = D(buf, t + 40), oz = D(buf, t + 48);
            if (!Finite(ox + oy + oz)) continue;
            var origin = MirrorOrigin.ToUnity(ox, oy, oz);
            var g = GroupFor("", blend, (tflags & 1) != 0);
            int v0 = g.pos.Count;
            for (uint k = 0; k < count; k++)
            {
                int o = vo + (int)(first + k) * MirrorProtocol.EffectTracerVertexBytes;
                var p = origin + new Vector3(F(buf, o), F(buf, o + 4), F(buf, o + 8));
                g.pos.Add(p); g.uv.Add(new Vector2(.5f, .5f)); g.corner.Add(Vector4.zero); g.col.Add(new Color32(buf[o + 12], buf[o + 13], buf[o + 14], buf[o + 15]));
                g.Grow(p, 0.01f);
            }
            for (int k = 0; k + 2 < count; k++) { g.idx.Add(v0 + k); g.idx.Add(v0 + k + 1); g.idx.Add(v0 + k + 2); }   // strip -> list (cull off)
            n++;
        }
        return n;
    }

    void Lights(byte[] buf, int lo, int lc, Camera cam)
    {
        var eye = cam ? cam.transform.position : Vector3.zero;
        for (int i = 0; i < lc; i++)
        {
            int l = lo + i * MirrorProtocol.EffectLightBytes;
            uint lf = U(buf, l + 60);
            float radius = F(buf, l + 48);
            if ((lf & MirrorProtocol.EffectLightOuter) == 0 || !(radius > 0)) continue;
            double lx = D(buf, l + 8), ly = D(buf, l + 16), lz = D(buf, l + 24);
            if (!Finite(lx + ly + lz)) continue;
            var p = MirrorOrigin.ToUnity(lx, ly, lz);
            var c = new Color(F(buf, l + 32), F(buf, l + 36), F(buf, l + 40), F(buf, l + 44));
            if (float.IsNaN(c.r + c.g + c.b + c.a)) continue;
            float d2 = (p - eye).sqrMagnitude, reach = maxLightDistance + radius;
            if (d2 > reach * reach) continue;
            // importance: how much of the view the light can brighten (radius^2 / distance^2) times its colour strength
            float w = Mathf.Max(c.r, Mathf.Max(c.g, c.b)) * radius * radius / Mathf.Max(d2, 1f);
            picks.Add(new LightPick { p = p, c = c, range = radius, d2 = -w });
        }
        picks.Sort((a, b) => a.d2.CompareTo(b.d2));
        if (picks.Count > maxLights) picks.RemoveRange(maxLights, picks.Count - maxLights);
    }

    void PlaceLights()
    {
        while (lights.Count < picks.Count)
        {
            var go = new GameObject("DFMirrorLight"); go.transform.SetParent(root, false);
            var l = go.AddComponent<Light>(); l.type = LightType.Point; l.shadows = LightShadows.None; l.renderMode = LightRenderMode.ForcePixel;
            lights.Add(l);
        }
        for (int i = 0; i < lights.Count; i++)
        {
            var l = lights[i];
            if (i >= picks.Count) { l.enabled = false; continue; }
            var k = picks[i];
            // The original outer light brightens EVERY pixel inside its sphere (out = c*c + dst*(1-c)); a URP point light falls off
            // with 1/d^2 inside its range, so a large sphere was bright only at its centre: intensity grows with the radius (x1 at
            // 2.5 m .. x4 at 10 m+), range a little beyond the sphere (URP's smooth range window ends at the range).
            l.transform.position = k.p; l.range = k.range * 1.15f; l.color = new Color(Mathf.Clamp01(k.c.r), Mathf.Clamp01(k.c.g), Mathf.Clamp01(k.c.b), 1);
            MirrorHd.PointLight(l, lightIntensity * Mathf.Clamp(k.c.a, 0.25f, 1f) * Mathf.Clamp(k.range / 2.5f, 1f, 4f)); l.enabled = true;
        }
    }

    static readonly int ColorId = Shader.PropertyToID("_Color"), SeedId = Shader.PropertyToID("_Seed"),
        ActorCountId = Shader.PropertyToID("_ActorCount"), ActorMinId = Shader.PropertyToID("_ActorMin"), ActorMaxId = Shader.PropertyToID("_ActorMax");
    readonly Vector4[] boxMin = new Vector4[4], boxMax = new Vector4[4];
    readonly List<Bounds> actorBoxes = new List<Bounds>();
    readonly List<Renderer> rendScratch = new List<Renderer>();
    int actorBoxFrame = -1;
    /// <summary>Actor boxes handed to static-only splats in the last applied frame (tests).</summary>
    public int LastStaticOnlyExcluded { get; private set; }

    /// <summary>World bounds of up to 4 visible actors overlapping a static-only splat (min.y raised 6 cm so the floor under the
    /// feet keeps the blood); written to boxMin / boxMax. Actor bounds are collected once per frame, only when such a splat exists.</summary>
    int ActorBoxesNear(Vector3 centre, float radius)
    {
        if (actorBoxFrame != Time.frameCount)
        {
            actorBoxFrame = Time.frameCount; actorBoxes.Clear();
            var actorsRoot = GameObject.Find("Mirror Actors");
            if (actorsRoot)
                foreach (Transform a in actorsRoot.transform)
                {
                    if (!a.gameObject.activeInHierarchy) continue;
                    a.GetComponentsInChildren(false, rendScratch);
                    bool any = false; var b = new Bounds();
                    foreach (var r in rendScratch) { if (!r.enabled) continue; if (!any) { b = r.bounds; any = true; } else b.Encapsulate(r.bounds); }
                    if (any) actorBoxes.Add(b);
                }
        }
        int k = 0;
        var area = new Bounds(centre, Vector3.one * radius * 2);
        foreach (var b in actorBoxes)
        {
            if (k >= 4) break;
            if (!b.Intersects(area)) continue;
            boxMin[k] = new Vector4(b.min.x, b.min.y + 0.06f, b.min.z, 0); boxMax[k] = new Vector4(b.max.x, b.max.y, b.max.z, 0); k++;
        }
        return k;
    }

    int Decals(byte[] buf, int dO, int dc)
    {
        int n = 0;
        LastStaticOnlyExcluded = 0;
        for (int i = 0; i < dc; i++)
        {
            int d = dO + i * MirrorProtocol.EffectDecalBytes;
            double dx = D(buf, d + 8), dy = D(buf, d + 16), dz = D(buf, d + 24);
            if (!Finite(dx + dy + dz)) continue;
            var p = MirrorOrigin.ToUnity(dx, dy, dz);
            var q = new Quaternion(F(buf, d + 32), F(buf, d + 36), F(buf, d + 40), F(buf, d + 44));
            var s = new Vector3(F(buf, d + 48), F(buf, d + 52), F(buf, d + 56));
            var c = new Color(F(buf, d + 60), F(buf, d + 64), F(buf, d + 68), F(buf, d + 72));
            if (!(s.x > 0 && s.y > 0 && s.z > 0)) continue;
            float qn = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w;
            if (!(qn > 1e-8f) || float.IsInfinity(qn) || float.IsInfinity(s.x + s.y + s.z)) q = Quaternion.identity;
            if (float.IsInfinity(s.x + s.y + s.z)) continue;
            if (n >= decals.Count)
            {
                var go = GameObject.CreatePrimitive(PrimitiveType.Cube); go.name = "DFMirrorBlood";
                var col = go.GetComponent<Collider>(); if (col) DestroyImmediate(col);
                go.transform.SetParent(root, false);
                var mr = go.GetComponent<MeshRenderer>(); mr.sharedMaterial = bloodTemplate; mr.shadowCastingMode = ShadowCastingMode.Off; mr.receiveShadows = false;
                decals.Add(go); decalRenderers.Add(mr);
            }
            var o = decals[n++];
            // Splat volume = the squirt_ball mesh (radius ~0.5 in object units, measured: _04 0.50..0.54, _05 0.50..0.62) scaled by
            // the splat scale = the unit cube scaled by the splat scale (the shader's sphere |2 local| <= 1).
            o.transform.SetPositionAndRotation(p, Quaternion.Normalize(q)); o.transform.localScale = s;
            // raw gamma colour (SetColor would linearise it; the shader converts once); the id seeds the splatter pattern
            ulong id = BitConverter.ToUInt64(buf, d);
            mpb.SetVector(ColorId, new Vector4(c.r, c.g, c.b, c.a)); mpb.SetFloat(SeedId, (float)((id * 2654435761UL) % 997UL));
            // AUDIT3 L5-07: static-only splats (flag word +80 bit0) never colour actors (the client draws them before the actors)
            int ac = (U(buf, d + 80) & MirrorProtocol.EffectDecalStaticOnly) != 0 ? ActorBoxesNear(p, s.magnitude * 0.5f + 0.5f) : 0;
            mpb.SetFloat(ActorCountId, ac);
            if (ac > 0) { mpb.SetVectorArray(ActorMinId, boxMin); mpb.SetVectorArray(ActorMaxId, boxMax); }
            if (ac > 0) LastStaticOnlyExcluded += ac;
            decalRenderers[n - 1].SetPropertyBlock(mpb);
            o.SetActive(true);
        }
        for (int i = n; i < decals.Count; i++) decals[i].SetActive(false);
        return n;
    }

    static readonly int SrcBlend = Shader.PropertyToID("_SrcBlend"), DstBlend = Shader.PropertyToID("_DstBlend"), MainTex = Shader.PropertyToID("_MainTex"),
        SoftFade = Shader.PropertyToID("_SoftFade"), FogToBlack = Shader.PropertyToID("_FogToBlack"), Fogged = Shader.PropertyToID("_Fogged");
    /// <summary>GroupFor blend bit: the batch uses the HDR technique (EffectBatchHdr).</summary>
    const uint HdrBlendBit = 0x80000000u;
    [Tooltip("Colour factor of HDR-technique particle batches (batch flag bit0).")] public float hdrScale = 2f;
    static readonly int HdrId = Shader.PropertyToID("_Hdr");
    Group GroupFor(string texture, uint blendAndHdr, bool fog)
    {
        if (groupByName.TryGetValue((texture, blendAndHdr, fog), out var g)) return g;
        bool hdr = (blendAndHdr & HdrBlendBit) != 0; uint blend = blendAndHdr & ~HdrBlendBit;
        string stem = Library.Stem(texture);
        string key = stem + "|" + blend + "|" + (fog ? 1 : 0) + (hdr ? "|hdr" : "");
        if (groups.TryGetValue(key, out g)) { groupByName[(texture, blend, fog)] = g; return g; }
        g = new Group { key = key };
        g.go = new GameObject("DFMirrorFx " + key); g.go.transform.SetParent(root, false);
        g.mesh = new Mesh { name = key }; g.mesh.MarkDynamic();
        g.go.AddComponent<MeshFilter>().sharedMesh = g.mesh;
        g.renderer = g.go.AddComponent<MeshRenderer>(); g.renderer.shadowCastingMode = ShadowCastingMode.Off; g.renderer.receiveShadows = false;
        g.renderer.lightProbeUsage = LightProbeUsage.Off; g.renderer.reflectionProbeUsage = ReflectionProbeUsage.Off;
        g.mat = new Material(particleTemplate) { name = key };
        g.mat.SetTexture(MainTex, stem.Length == 0 ? Texture2D.whiteTexture : Library.Get(texture));
        bool additive = blend == MirrorProtocol.EffectBlendAdditive;
        g.mat.SetFloat(SrcBlend, blend == MirrorProtocol.EffectBlendPremultiplied ? (float)BlendMode.One : (float)BlendMode.SrcAlpha);
        g.mat.SetFloat(DstBlend, additive ? (float)BlendMode.One : (float)BlendMode.OneMinusSrcAlpha);
        g.mat.SetFloat(SoftFade, stem.Length == 0 ? 0 : softFade); g.mat.SetFloat(FogToBlack, additive ? 1 : 0); g.mat.SetFloat(Fogged, fog ? 1 : 0);
        g.mat.renderQueue = (int)RenderQueue.Transparent + (additive ? 1 : 0);
        g.mat.SetFloat(HdrId, hdr ? hdrScale : 1f);
        g.renderer.sharedMaterial = g.mat;
        g.Clear();
        groups[key] = g; groupByName[(texture, blendAndHdr, fog)] = g;
        return g;
    }

    /// <summary>Effect textures: Resources/DFMirrorFx/&lt;stem&gt;.png; misses logged to Tools\out\missing_effects.txt.</summary>
    public static class Library
    {
        static readonly Dictionary<string, Texture2D> map = new Dictionary<string, Texture2D>();
        static readonly HashSet<string> reported = new HashSet<string>();
        static Texture2D fallback;
        public static string MissingFile => (DFPaths.Found ? DFPaths.Combine(DFPaths.ToolsOut, "missing_effects.txt") : "(no workspace)");
        public static string Stem(string name)
        {
            if (string.IsNullOrEmpty(name)) return "";
            var n = name.Replace('\\', '/'); int s = n.LastIndexOf('/'); if (s >= 0) n = n.Substring(s + 1);
            int d = n.LastIndexOf('.'); if (d > 0) n = n.Substring(0, d);
            return n.ToLowerInvariant();
        }
        public static Texture2D Get(string name)
        {
            var stem = Stem(name);
            if (map.TryGetValue(stem, out var t) && t) return t;
            t = Resources.Load<Texture2D>("DFMirrorFx/" + stem);
            if (!t)
            {
                if (reported.Add(stem))
                {
                    Debug.LogWarning($"[DFMirror] effects: texture '{name}' not converted (added to {MissingFile})");
                    try { Directory.CreateDirectory(Path.GetDirectoryName(MissingFile)); File.AppendAllText(MissingFile, "texture " + name + "\n"); } catch { }
                }
                t = Fallback();
            }
            map[stem] = t; return t;
        }
        public static bool Has(string name) => Resources.Load<Texture2D>("DFMirrorFx/" + Stem(name)) != null;
        static Texture2D Fallback()
        {
            if (fallback) return fallback;
            const int n = 64; fallback = new Texture2D(n, n, TextureFormat.RGBA32, true) { name = "DFMirrorFxFallback", wrapMode = TextureWrapMode.Clamp };
            var px = new Color32[n * n];
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
            {
                float dx = (x + .5f) / n * 2 - 1, dy = (y + .5f) / n * 2 - 1, a = Mathf.Clamp01(1 - Mathf.Sqrt(dx * dx + dy * dy)); a *= a;
                px[y * n + x] = new Color32(255, 255, 255, (byte)(a * 255));
            }
            fallback.SetPixels32(px); fallback.Apply(true); return fallback;
        }
    }
}
