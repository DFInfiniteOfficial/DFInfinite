// ROUND2 fx look test (batch, no window, no native process): builds v1.3 effects blocks IN MEMORY (MirrorEffects.ApplyBlock) and
// renders the S18 scene with the private fake writer (DFMirrorTools.TestMapping, header only: time of day / fog / camera):
//   fx_blood_flat_{base,on}.png    blood splats (squirt volumes 2.4..3.8, palette 0.275,0,0,0.5) on flat ground + a body capsule
//   fx_blood_slope_{base,on}.png   the same on a terrain slope
//   fx_blood_night.png             blood at night next to a spell light
//   fx_fire_{base,on}.png          dusk: fire emitter, explosion sprite, blood spray, glow, spell light and the sfx_fire_explotion_01
//                                  mesh (shadersfx_meshexplotion_control, v1.5 objectAmbient 0, 0.25 s, 0 -> 0.5 through MirrorPartSet)
//   fx_torch_{off,on}.png          night at the S18 flame cluster: MirrorFlameLights off / on
// Checks: blood pixels are red and not black, the explosion mesh is visible, the flame lights brighten the torch surroundings.
// Batch: Unity.exe -batchmode -quit -projectPath <Project_fx> -executeMethod DFMirrorFxLookTest.Run -logFile <log>
using System;
using System.Collections.Generic;
using System.IO;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.SceneManagement;
using Debug = UnityEngine.Debug;

public static class DFMirrorFxLookTest
{
    static string ShotDir => DFPaths.Combine(DFPaths.Screenshots, "round2_fx");
    const int W = 1280, H = 720;

    public static void Run() { int f = RunTest(); if (f > 0 && Application.isBatchMode) EditorApplication.Exit(2); }

    // ---- in-memory effects block (MIRROR_PROTOCOL.md "## v1.3 effects"), offsets relative to the block (baseOff 0) ----
    sealed class Block
    {
        public readonly List<byte[]> batches = new List<byte[]>(), particles = new List<byte[]>(), lights = new List<byte[]>(), decals = new List<byte[]>();
        static void Name(byte[] b, int o, int n, string s) { var a = System.Text.Encoding.ASCII.GetBytes(s); Array.Copy(a, 0, b, o, Math.Min(a.Length, n - 1)); }
        static void F(byte[] b, int o, float v) => BitConverter.GetBytes(v).CopyTo(b, o);
        static void D(byte[] b, int o, double v) => BitConverter.GetBytes(v).CopyTo(b, o);
        static void U(byte[] b, int o, uint v) => BitConverter.GetBytes(v).CopyTo(b, o);
        static void L(byte[] b, int o, ulong v) => BitConverter.GetBytes(v).CopyTo(b, o);
        static Vector3d W(Vector3 u) => new Vector3d(u.x + MirrorOrigin.X, u.y + MirrorOrigin.Y, u.z + MirrorOrigin.Z);
        public struct Vector3d { public double x, y, z; public Vector3d(double a, double b, double c) { x = a; y = b; z = c; } }
        public struct P { public Vector3 pos; public float size, rot; public Color col; public Vector2 uv0; public float uvs; }
        public void Batch(ulong id, uint kind, uint blend, uint flags, int atlas, Vector3 origin, string tex, List<P> ps)
        {
            var b = new byte[MirrorProtocol.EffectBatchBytes];
            L(b, 0, id); U(b, 8, kind); U(b, 12, blend); U(b, 16, (uint)particles.Count); U(b, 20, (uint)ps.Count); U(b, 24, flags); U(b, 28, (uint)atlas);
            var o = W(origin); D(b, 32, o.x); D(b, 40, o.y); D(b, 48, o.z); Name(b, 56, 72, tex);
            batches.Add(b);
            foreach (var p in ps)
            {
                var q = new byte[MirrorProtocol.EffectParticleBytes];
                F(q, 0, p.pos.x); F(q, 4, p.pos.y); F(q, 8, p.pos.z); F(q, 12, p.size); F(q, 16, p.rot);
                F(q, 20, p.col.r); F(q, 24, p.col.g); F(q, 28, p.col.b); F(q, 32, p.col.a); F(q, 36, p.uv0.x); F(q, 40, p.uv0.y); F(q, 44, p.uvs);
                particles.Add(q);
            }
        }
        public void Light(ulong id, Vector3 pos, Color c, float radius)
        {
            var b = new byte[MirrorProtocol.EffectLightBytes]; var w = W(pos);
            L(b, 0, id); D(b, 8, w.x); D(b, 16, w.y); D(b, 24, w.z); F(b, 32, c.r); F(b, 36, c.g); F(b, 40, c.b); F(b, 44, c.a);
            F(b, 48, radius); F(b, 52, radius * 0.3f); F(b, 56, 1); U(b, 60, MirrorProtocol.EffectLightOuter);
            lights.Add(b);
        }
        public void Decal(ulong id, Vector3 pos, Quaternion rot, Vector3 scale, Color c, string mesh)
        {
            var b = new byte[MirrorProtocol.EffectDecalBytes]; var w = W(pos);
            L(b, 0, id); D(b, 8, w.x); D(b, 16, w.y); D(b, 24, w.z); F(b, 32, rot.x); F(b, 36, rot.y); F(b, 40, rot.z); F(b, 44, rot.w);
            F(b, 48, scale.x); F(b, 52, scale.y); F(b, 56, scale.z); F(b, 60, c.r); F(b, 64, c.g); F(b, 68, c.b); F(b, 72, c.a);
            F(b, 76, Mathf.Max(scale.x, Mathf.Max(scale.y, scale.z))); Name(b, 84, 40, mesh);
            decals.Add(b);
        }
        public byte[] Build(out int bytes)
        {
            int o = MirrorProtocol.EffectsHeaderBytes;
            int bo = o; o += batches.Count * MirrorProtocol.EffectBatchBytes;
            int po = o; o += particles.Count * MirrorProtocol.EffectParticleBytes;
            int lo = o; o += lights.Count * MirrorProtocol.EffectLightBytes;
            int dO = o; o += decals.Count * MirrorProtocol.EffectDecalBytes;
            var b = new byte[o]; bytes = o;
            U(b, 0, MirrorProtocol.EffectsMagic); U(b, 4, 1); U(b, 8, (uint)o); U(b, 12, MirrorProtocol.EffectsClientDoesNotDraw);
            U(b, 16, (uint)batches.Count); U(b, 20, (uint)bo); U(b, 24, (uint)particles.Count); U(b, 28, (uint)po);
            U(b, 32, (uint)lights.Count); U(b, 36, (uint)lo); U(b, 40, 0); U(b, 44, 0); U(b, 48, 0); U(b, 52, 0);
            U(b, 56, (uint)decals.Count); U(b, 60, (uint)dO);
            for (int i = 0; i < batches.Count; i++) batches[i].CopyTo(b, bo + i * MirrorProtocol.EffectBatchBytes);
            for (int i = 0; i < particles.Count; i++) particles[i].CopyTo(b, po + i * MirrorProtocol.EffectParticleBytes);
            for (int i = 0; i < lights.Count; i++) lights[i].CopyTo(b, lo + i * MirrorProtocol.EffectLightBytes);
            for (int i = 0; i < decals.Count; i++) decals[i].CopyTo(b, dO + i * MirrorProtocol.EffectDecalBytes);
            return b;
        }
    }

    static readonly Color BloodPalette = new Color(0.275f, 0f, 0f, 0.5f);   // kdq.initialize: projected-light palette slot 0
    static System.Random rng;
    static float R(float a, float b) => a + (float)rng.NextDouble() * (b - a);
    static Quaternion RandomRot() => Quaternion.Euler(R(0, 180), R(0, 180), R(0, 180));   // kdq.bXn: random Euler 0..pi

    // ground = the first surface below 600 m (scene colliders), else the terrain sample
    static float GroundAt(float x, float z)
    {
        if (Physics.Raycast(new Vector3(x, 600, z), Vector3.down, out var hit, 1200f, ~0, QueryTriggerInteraction.Ignore)) return hit.point.y;
        return (float)DFMirrorTools.TerrainY(x, z);
    }
    static float Ground(Vector3 p) => GroundAt(p.x, p.z);
    static Vector3 OnGround(float x, float z, float up = 0) => new Vector3(x, GroundAt(x, z) + up, z);

    static void Splats(Block b, Vector3 g, ulong id0)
    {
        // kdq.cN: hit position (on the body, ~1 m up), scale 2..4 (the Y grows from 0 in 0.2 s - here grown), squirt_ball_05 70 % / _04
        b.Decal(id0 + 1, g + new Vector3(0, 1.0f, 0), RandomRot(), Vector3.one * 3.2f, BloodPalette, "squirt_ball_05.x");
        b.Decal(id0 + 2, OnGround(g.x + 1.8f, g.z + 0.6f, 0.35f), RandomRot(), Vector3.one * 2.4f, BloodPalette, "squirt_ball_04.x");
        b.Decal(id0 + 3, OnGround(g.x - 1.7f, g.z - 0.9f, 0.9f), RandomRot(), Vector3.one * 3.8f, BloodPalette, "squirt_ball_05.x");
        b.Decal(id0 + 4, OnGround(g.x + 0.4f, g.z + 2.3f, 0.6f), RandomRot(), Vector3.one * 2.0f, BloodPalette, "squirt_ball_05.x");
    }

    static void BloodSpray(Block b, Vector3 at, ulong id)
    {
        var ps = new List<Block.P>();
        for (int i = 0; i < 40; i++)
        {
            float t = R(0, 1); var dir = new Vector3(R(-1, 1), R(0.2f, 1), R(-1, 1)).normalized;
            var pos = dir * (0.2f + 1.3f * t) + new Vector3(0, -0.9f * t * t, 0);
            int f = rng.Next(16);
            ps.Add(new Block.P { pos = pos, size = R(0.15f, 0.4f), rot = R(0, 6.28f), col = new Color(0.55f, 0.03f, 0.03f, 0.9f * (1 - 0.6f * t)), uv0 = new Vector2((f % 4) * 0.25f, (f / 4) * 0.25f), uvs = 0.25f });
        }
        b.Batch(id, MirrorProtocol.EffectKindQuad, MirrorProtocol.EffectBlendAlpha, MirrorProtocol.EffectBatchFog | MirrorProtocol.EffectBatchAlphaTest, 4, at, "particle_blood_10_f16.dds", ps);
    }

    static int RunTest()
    {
        AssetDatabase.Refresh();
        DFMirrorEffectsTest.EnsureMaterials();
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        rng = new System.Random(1234);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        var ui = reader.GetComponent<MirrorUiOverlay>(); if (ui) ui.enabled = false;
        var fx = reader.GetComponent<MirrorEffects>(); if (!fx) fx = reader.gameObject.AddComponent<MirrorEffects>();
        reader.mappingName = DFMirrorTools.TestMapping;
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        reader.mappingName = DFMirrorTools.TestMapping;
        env.Init();
        MirrorFlameLights.ResetRegistry();
        int fails = 0;
        var camera = cam.GetComponent<Camera>();
        var target = new RenderTexture(W, H, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 };
        camera.targetTexture = target;
        var made = new List<UnityEngine.Object>();
        double ox = 3060.8, oz = -1583.1;
        using (var w = new MirrorFakeWriter(DFMirrorTools.TestMapping) { GroundY = DFMirrorTools.TerrainY, centerX = ox, centerZ = oz, centerY = DFMirrorTools.TerrainY(ox, oz) })
        {
            try
            {
                void Frame(float hours, Vector3 eye, Vector3 look)
                {
                    w.WriteFrame(1.0, hours, actorCount: 0);
                    if (!reader.Poll(true)) Debug.LogWarning("[DFMirror] FXLOOK: no header from the fake writer");
                    cam.Apply(reader.Current);
                    camera.transform.position = eye; camera.transform.LookAt(look);
                    env.Apply(reader.Current, cam.transform); env.SimulateWeather(1);
                }
                var lit = Shader.Find("Universal Render Pipeline/Lit");
                GameObject Capsule(Vector3 feet)
                {
                    var c = GameObject.CreatePrimitive(PrimitiveType.Capsule); c.name = "FX look body"; made.Add(c); UnityEngine.Object.DestroyImmediate(c.GetComponent<Collider>());
                    var m = new Material(lit) { color = new Color(0.55f, 0.5f, 0.45f) }; made.Add(m);
                    c.GetComponent<MeshRenderer>().sharedMaterial = m; c.transform.position = feet + new Vector3(0, 1, 0); c.transform.localScale = new Vector3(0.7f, 1f, 0.7f);
                    return c;
                }

                // ---------- 1. blood on flat ground (day) ----------
                var g = OnGround((float)ox, (float)oz);
                Capsule(g);
                var blk = new Block(); Splats(blk, g, 100);
                var eye1 = g + new Vector3(5.5f, 3.0f, -4.5f); var look1 = g + new Vector3(0, 0.5f, 0.4f);
                Frame(14f, eye1, look1);
                var bytes = blk.Build(out int n); fx.ApplyBlock(true, 0, bytes, n, camera);
                Debug.Log($"[DFMirror] FXLOOK blood: decals {fx.LastDecals}");
                fx.SetVisible(false); var baseImg = Shot(camera, "fx_blood_flat_base.png");
                fx.SetVisible(true); var onImg = Shot(camera, "fx_blood_flat_on.png");
                fails += BloodCheck("flat ground splat", baseImg, onImg, camera, OnGround(g.x + 1.8f, g.z + 0.6f), 60);
                fails += BloodCheck("body splat", baseImg, onImg, camera, g + new Vector3(0, 1.0f, 0), 45);
                UnityEngine.Object.DestroyImmediate(baseImg); UnityEngine.Object.DestroyImmediate(onImg);

                // ---------- 2. blood on a slope ----------
                Vector3 s = g; float best = 0;
                Debug.Log($"[DFMirror] FXLOOK terrains {Terrain.activeTerrains.Length}, ground at the origin {Ground(g):F2} (terrain {DFMirrorTools.TerrainY(ox, oz):F2})");
                for (float dx = -300; dx <= 300; dx += 10) for (float dz = -300; dz <= 300; dz += 10)
                {
                    // terrain slope with nothing standing on it (scene ground == terrain at the point and 6 m around)
                    float px = (float)ox + dx, pz = (float)oz + dz;
                    var p = new Vector3(px, (float)DFMirrorTools.TerrainY(px, pz), pz);
                    float gx = (float)(DFMirrorTools.TerrainY(px + 1, pz) - DFMirrorTools.TerrainY(px - 1, pz)) * 0.5f, gz = (float)(DFMirrorTools.TerrainY(px, pz + 1) - DFMirrorTools.TerrainY(px, pz - 1)) * 0.5f;
                    float sl = Mathf.Sqrt(gx * gx + gz * gz);
                    if (!(sl > 0.3f && sl < 0.8f) || !(best == 0 || (p - g).sqrMagnitude < (s - g).sqrMagnitude)) continue;
                    bool clear = true;
                    for (int k = 0; k < 9 && clear; k++) { float ax = px + (k % 3 - 1) * 6, az = pz + (k / 3 - 1) * 6; clear = Mathf.Abs(GroundAt(ax, az) - (float)DFMirrorTools.TerrainY(ax, az)) < 0.4f; }
                    if (clear) { s = p; best = sl; }
                }
                Debug.Log($"[DFMirror] FXLOOK slope point {s} gradient {best:F2} ({Mathf.Atan(best) * Mathf.Rad2Deg:F0} deg)");
                {
                    float gx = (float)(DFMirrorTools.TerrainY(s.x + 1, s.z) - DFMirrorTools.TerrainY(s.x - 1, s.z)) * 0.5f, gz = (float)(DFMirrorTools.TerrainY(s.x, s.z + 1) - DFMirrorTools.TerrainY(s.x, s.z - 1)) * 0.5f;
                    var down = new Vector3(-gx, 0, -gz).normalized; if (down == Vector3.zero) down = Vector3.forward;
                    var side = Vector3.Cross(Vector3.up, down);
                    var eye = s + down * 6f + side * 2.5f; eye.y = Ground(eye) + 2.5f;
                    var b2 = new Block();
                    b2.Decal(201, s + new Vector3(0, 0.6f, 0), RandomRot(), Vector3.one * 3.0f, BloodPalette, "squirt_ball_05.x");
                    b2.Decal(202, OnGround(s.x + side.x * 1.6f, s.z + side.z * 1.6f, 0.3f), RandomRot(), Vector3.one * 2.6f, BloodPalette, "squirt_ball_04.x");
                    b2.Decal(203, OnGround(s.x - down.x * 1.8f, s.z - down.z * 1.8f, 0.8f), RandomRot(), Vector3.one * 3.6f, BloodPalette, "squirt_ball_05.x");
                    Frame(14f, eye, s + new Vector3(0, 0.3f, 0));
                    bytes = b2.Build(out n); fx.ApplyBlock(true, 0, bytes, n, camera);
                    fx.SetVisible(false); baseImg = Shot(camera, "fx_blood_slope_base.png");
                    fx.SetVisible(true); onImg = Shot(camera, "fx_blood_slope_on.png");
                    fails += BloodCheck("slope splat", baseImg, onImg, camera, s, 60);
                    UnityEngine.Object.DestroyImmediate(baseImg); UnityEngine.Object.DestroyImmediate(onImg);
                }

                // ---------- 3. blood at night next to a spell light ----------
                blk.Light(901, g + new Vector3(-1.2f, 1.6f, 1.0f), new Color(1f, 0.55f, 0.25f, 0.9f), 6f);
                Frame(23f, eye1, look1);
                bytes = blk.Build(out n); fx.ApplyBlock(true, 0, bytes, n, camera);
                UnityEngine.Object.DestroyImmediate(Shot(camera, "fx_blood_night.png"));

                // ---------- 4. fire / explosion / spray / glow / sfx mesh (dusk) ----------
                var e = OnGround((float)ox + 9f, (float)oz + 6f);
                var b4 = new Block();
                var fire = new List<Block.P>();
                for (int i = 0; i < 48; i++)
                {
                    float y = R(0, 1.6f), k = y / 1.6f; int f = rng.Next(16);
                    fire.Add(new Block.P { pos = new Vector3(R(-0.35f, 0.35f) * (1 - k), y, R(-0.35f, 0.35f) * (1 - k)), size = 0.5f + 0.6f * (1 - k), rot = R(0, 6.28f),
                        col = new Color(1f, 0.75f - 0.35f * k, 0.35f - 0.2f * k, 0.95f * (1 - k * 0.8f)), uv0 = new Vector2((f % 4) * 0.25f, (f / 4) * 0.25f), uvs = 0.25f });
                }
                b4.Batch(401, MirrorProtocol.EffectKindQuad, MirrorProtocol.EffectBlendAlpha, MirrorProtocol.EffectBatchFog | MirrorProtocol.EffectBatchAlphaTest, 4, e, "particle_fire_16_f16.dds", fire);
                b4.Batch(402, MirrorProtocol.EffectKindExplosion, MirrorProtocol.EffectBlendAlpha, MirrorProtocol.EffectBatchFog, 4, e + new Vector3(-3.5f, 1.8f, 0.5f), "particle_explosion_01_f16.dds",
                    new List<Block.P> { new Block.P { pos = Vector3.zero, size = 3.5f, rot = 0.4f, col = new Color(1, 1, 1, 0.95f), uv0 = new Vector2(0.25f, 0.25f), uvs = 0.25f } });
                BloodSpray(b4, e + new Vector3(3.2f, 1.2f, -0.5f), 403);
                b4.Batch(404, MirrorProtocol.EffectKindGlow, MirrorProtocol.EffectBlendAlpha, 0, 1, e + new Vector3(0, 1.0f, 0), "sfx_baseglow_01.dds",
                    new List<Block.P> { new Block.P { pos = Vector3.zero, size = 2.2f, rot = 0.785f, col = new Color(1f, 0.7f, 0.4f, 0.8f), uv0 = Vector2.zero, uvs = 1 } });
                b4.Light(405, e + new Vector3(0, 1.0f, 0), new Color(1f, 0.6f, 0.3f, 1f), 7f);
                Splats(b4, e + new Vector3(3.2f, 0, -0.5f), 410);
                // the sfx mesh through the real part path (MirrorPartSet + library + MeshSfx), as the client sends it
                var actorGo = new GameObject("FX look sfx actor"); made.Add(actorGo);
                var meshAt = e + new Vector3(-1.5f, 0, 5.5f);
                actorGo.transform.position = meshAt;
                var set = actorGo.AddComponent<MirrorPartSet>();
                var part = new MirrorPartState
                {
                    meshName = "mesh/sfx_fire_explotion_01.sfm", shaderName = "shadersfx_meshexplotion_control.xml", flags = MirrorProtocol.PartVisible, attachBone = -1,
                    qw = 1, sx = 1f, sy = 1f, sz = 1f, extraSlot = 1, oaR = 0, oaG = 0.25f, oaB = 0, oaA = 0.5f, odR = 0.8f, odG = 1, odB = 1, odA = 1
                };
                set.ApplyParts(new List<MirrorPartState> { part });
                Debug.Log($"[DFMirror] FXLOOK sfx parts shown {set.EffectPartsShown} (ShaderTime {MirrorPartSet.ShaderTime:F2})");
                System.Threading.Thread.Sleep(600);
                var eye4 = e + new Vector3(2f, 3.2f, -9f); eye4.y = Ground(eye4) + 3.2f;
                Frame(19.6f, eye4, e + new Vector3(0, 1.4f, 1.5f));
                bytes = b4.Build(out n); fx.ApplyBlock(true, 0, bytes, n, camera);
                Debug.Log($"[DFMirror] FXLOOK fire: batches {fx.LastBatches} particles {fx.LastParticles} lights {fx.LastLights} decals {fx.LastDecals}");
                fx.SetVisible(false); actorGo.SetActive(false); baseImg = Shot(camera, "fx_fire_base.png");
                fx.SetVisible(true); actorGo.SetActive(true); onImg = Shot(camera, "fx_fire_on.png");
                Debug.Log($"[DFMirror] FXLOOK shader _Time.y after render {Shader.GetGlobalVector("_Time").y:F2} vs ShaderTime {MirrorPartSet.ShaderTime:F2}");
                fails += Changed("sfx_fire_explotion_01 mesh visible", baseImg, onImg, camera, meshAt + new Vector3(0, 1.6f, 0), 90, 800);
                fails += Changed("fire emitter visible", baseImg, onImg, camera, e + new Vector3(0, 0.8f, 0), 40, 200);
                // the control law is live: with the creation time in the future (age < 0 -> scroll start value 0) the mesh samples the
                // transparent top half of sfx_fire_explotion_01.tga again, i.e. what every frame looked like before (no runtime values)
                var sfxR = actorGo.GetComponentInChildren<MeshRenderer>();
                var mpb = new MaterialPropertyBlock(); sfxR.GetPropertyBlock(mpb, 0); float born = mpb.GetFloat("_Born");
                mpb.SetFloat("_Born", 1e6f); sfxR.SetPropertyBlock(mpb, 0);
                var early = Shot(camera, "fx_fire_sfx_before_scroll.png");
                int vis = CountChanged(onImg, early, camera, meshAt + new Vector3(0, 1.6f, 0), 90);   // only the mesh differs
                bool lawOk = vis >= 800;
                Debug.Log($"[DFMirror] FXLOOK sfx control law (age < 0 -> scroll 0 -> the mesh vanishes): {vis} pixels differ from the scrolled frame (need >= 800) -> {(lawOk ? "OK" : "FAIL")}");
                if (!lawOk) fails++;
                mpb.SetFloat("_Born", born); sfxR.SetPropertyBlock(mpb, 0);
                UnityEngine.Object.DestroyImmediate(early);
                UnityEngine.Object.DestroyImmediate(baseImg); UnityEngine.Object.DestroyImmediate(onImg);
                actorGo.SetActive(false);
                // load screen (header not in world): everything cleared
                fx.ApplyBlock(false, 0, bytes, n, camera);
                bool cleared = fx.LastBatches == 0 && fx.LastLights == 0 && fx.LastDecals == 0;
                Debug.Log($"[DFMirror] FXLOOK load screen clears effects: batches {fx.LastBatches} lights {fx.LastLights} decals {fx.LastDecals} -> {(cleared ? "OK" : "FAIL")}");
                if (!cleared) fails++;
                fx.ApplyBlock(true, 0, null, 0, camera);   // clear

                // ---------- 5. torch-lit night at the densest S18 flame cluster ----------
                var flames = reader.GetComponent<MirrorFlameLights>(); if (!flames) flames = reader.gameObject.AddComponent<MirrorFlameLights>();
                int found = MirrorFlameLights.ScanScene(SceneManager.GetActiveScene());
                Debug.Log($"[DFMirror] FXLOOK flames found in the scene: {found}");
                // flames by cluster size (fires / lanterns within 20 m), first one with a clear camera spot: 12..16 m away, ground of
                // the scene ~ terrain (not a roof), 3.5 m up, free line of sight to the pole's foot, nothing above the eye (no canopy)
                var order = new List<(int n, int i)>();
                for (int i = 0; i < MirrorFlameLights.FlameCount; i++)
                {
                    if (!MirrorFlameLights.TryGetFlame(i, out var p, out var kd) || kd != MirrorFlameLights.Kind.Fire && kd != MirrorFlameLights.Kind.Lantern) continue;
                    int cnt = 0;
                    for (int j = 0; j < MirrorFlameLights.FlameCount; j++) if (MirrorFlameLights.TryGetFlame(j, out var q, out _) && (q - p).sqrMagnitude < 400) cnt++;
                    order.Add((-cnt, i));
                }
                order.Sort();
                int bestI = -1, bestN = 0; Vector3 tp = default, eye5 = default, look5 = default;
                foreach (var (negN, i) in order)
                {
                    MirrorFlameLights.TryGetFlame(i, out var p, out _);
                    var lk = new Vector3(p.x, GroundAt(p.x, p.z) + 1.0f, p.z);
                    for (int k = 0; k < 48 && bestI < 0; k++)
                    {
                        float ang = k * Mathf.PI / 8, dist = 12 + (k / 16) * 2; var c5 = p + new Vector3(Mathf.Cos(ang) * dist, 0, Mathf.Sin(ang) * dist);
                        float gy = GroundAt(c5.x, c5.z); c5.y = gy + 3.5f;
                        if (Mathf.Abs(gy - (float)DFMirrorTools.TerrainY(c5.x, c5.z)) > 1.5f || Physics.Linecast(c5, lk + (c5 - lk).normalized * 0.5f) || Physics.Raycast(c5, Vector3.up, 30f)) continue;
                        bestI = i; bestN = -negN; tp = p; eye5 = c5; look5 = lk;
                    }
                    if (bestI >= 0) break;
                }
                if (bestI < 0) { Debug.LogError("[DFMirror] FXLOOK: no fire / lantern flame with a clear view in S18"); fails++; }
                else
                {
                    MirrorFlameLights.TryGetFlame(bestI, out _, out var tk);
                    Debug.Log($"[DFMirror] FXLOOK torch cluster at {tp} ({tk}, {MirrorFlameLights.FlameName(bestI)}), {bestN} flames within 20 m");
                    Frame(23.5f, eye5, look5);
                    flames.Place(camera, 10f); flames.enabled = false; foreach (var l in UnityEngine.Object.FindObjectsByType<Light>(FindObjectsSortMode.None)) if (l.name == "DFMirrorFlameLight") l.enabled = false;
                    var off = Shot(camera, "fx_torch_off.png");
                    flames.enabled = true; flames.Place(camera, 10f);
                    Debug.Log($"[DFMirror] FXLOOK flame lights placed: {flames.LastLights}; eye {eye5} look {look5} ground at flame {Ground(tp):F2}");
                    foreach (var l in UnityEngine.Object.FindObjectsByType<Light>(FindObjectsSortMode.None))
                        if (l.name == "DFMirrorFlameLight" && l.enabled) Debug.Log($"[DFMirror] FXLOOK   light {l.transform.position} range {l.range:F1} intensity {l.intensity:F2} colour {l.color}");
                    for (int j = 0; j < MirrorFlameLights.FlameCount && j < 400; j++)
                        if (MirrorFlameLights.TryGetFlame(j, out var fp, out var fk) && (fp - tp).sqrMagnitude < 900) Debug.Log($"[DFMirror] FXLOOK   flame {j} {fk} at {fp} ({MirrorFlameLights.FlameName(j)})");
                    var on = Shot(camera, "fx_torch_on.png");
                    fails += Brighter("flame lights brighten the torch surroundings", off, on, camera, look5, 160, 1.15f);
                    UnityEngine.Object.DestroyImmediate(off); UnityEngine.Object.DestroyImmediate(on);
                    flames.maxLights = 0; flames.Place(camera, 10f);
                }
            }
            finally
            {
                camera.targetTexture = null;
                UnityEngine.Object.DestroyImmediate(target);
                foreach (var o in made) if (o) UnityEngine.Object.DestroyImmediate(o);
            }
        }
        Debug.Log($"[DFMirror] FXLOOK TEST done, {fails} failures");
        return fails;
    }

    static Texture2D Shot(Camera camera, string name)
    {
        var rt = camera.targetTexture;
        for (int k = 0; k < 3; k++) camera.Render();
        RenderTexture.active = rt; var t = new Texture2D(W, H, TextureFormat.RGB24, false); t.ReadPixels(new Rect(0, 0, W, H), 0, 0); t.Apply(); RenderTexture.active = null;
        File.WriteAllBytes(Path.Combine(ShotDir, name), t.EncodeToPNG());
        return t;
    }

    static bool Box(Camera c, Vector3 world, int r, out int x0, out int y0, out int x1, out int y1)
    {
        var s = c.WorldToScreenPoint(world); x0 = y0 = x1 = y1 = 0;
        if (s.z <= 0) return false;
        int cx = Mathf.RoundToInt(s.x), cy = Mathf.RoundToInt(s.y);
        x0 = Mathf.Max(0, cx - r); y0 = Mathf.Max(0, cy - r); x1 = Mathf.Min(W - 1, cx + r); y1 = Mathf.Min(H - 1, cy + r);
        return x1 > x0 && y1 > y0;
    }
    static int Diff(Color32 a, Color32 b) => Math.Abs(a.r - b.r) + Math.Abs(a.g - b.g) + Math.Abs(a.b - b.b);

    /// <summary>Blood must change the picture, be clearly red (r > 1.8 g and > 1.8 b) and not near-black (mean r >= 40).</summary>
    static int BloodCheck(string what, Texture2D a, Texture2D b, Camera c, Vector3 at, int r)
    {
        if (!Box(c, at, r, out int x0, out int y0, out int x1, out int y1)) { Debug.LogError($"[DFMirror] FXLOOK {what}: point off screen"); return 1; }
        // changed pixels; "blood" = clearly red ones (r > 1.8 g, r > 1.8 b); grass blades in front / partial cover give mixed pixels
        int n = 0, red = 0; double sr = 0, sg = 0, sb = 0, br = 0, bg = 0, bb = 0;
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++)
        {
            Color32 p = a.GetPixel(x, y), q = b.GetPixel(x, y);
            if (Diff(p, q) <= 24) continue;
            n++;
            if (q.r > 1.8f * q.g && q.r > 1.8f * q.b) { red++; sr += q.r; sg += q.g; sb += q.b; br += p.r; bg += p.g; bb += p.b; }
        }
        if (red == 0) { Debug.LogError($"[DFMirror] FXLOOK {what}: no red pixels ({n} changed) -> FAIL"); return 1; }
        sr /= red; sg /= red; sb /= red; br /= red; bg /= red; bb /= red;
        bool ok = red >= 150 && red * 4 >= n && sr >= 40;   // red, plenty, and not black (the old "shadow blob": r ~ 0)
        Debug.Log($"[DFMirror] FXLOOK {what}: {n} changed, {red} red pixels, mean red rgb ({sr:F0},{sg:F0},{sb:F0}) over ground ({br:F0},{bg:F0},{bb:F0}) -> {(ok ? "OK" : "FAIL")}");
        return ok ? 0 : 1;
    }

    static int Changed(string what, Texture2D a, Texture2D b, Camera c, Vector3 at, int r, int minPixels)
    {
        if (!Box(c, at, r, out int x0, out int y0, out int x1, out int y1)) { Debug.LogError($"[DFMirror] FXLOOK {what}: point off screen"); return 1; }
        int n = 0; for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) if (Diff(a.GetPixel(x, y), b.GetPixel(x, y)) > 24) n++;
        bool ok = n >= minPixels;
        Debug.Log($"[DFMirror] FXLOOK {what}: {n} changed pixels (need >= {minPixels}) -> {(ok ? "OK" : "FAIL")}");
        return ok ? 0 : 1;
    }

    static int CountChanged(Texture2D a, Texture2D b, Camera c, Vector3 at, int r)
    {
        if (!Box(c, at, r, out int x0, out int y0, out int x1, out int y1)) return -1;
        int n = 0; for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) if (Diff(a.GetPixel(x, y), b.GetPixel(x, y)) > 24) n++;
        return n;
    }

    static int Brighter(string what, Texture2D a, Texture2D b, Camera c, Vector3 at, int r, float factor)
    {
        if (!Box(c, at, r, out int x0, out int y0, out int x1, out int y1)) { Debug.LogError($"[DFMirror] FXLOOK {what}: point off screen"); return 1; }
        double la = 0, lb = 0; int n = 0;
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) { Color32 p = a.GetPixel(x, y), q = b.GetPixel(x, y); la += p.r + p.g + p.b; lb += q.r + q.g + q.b; n++; }
        la /= 3 * n; lb /= 3 * n;
        bool ok = lb > la * factor && lb > la + 3;
        Debug.Log($"[DFMirror] FXLOOK {what}: mean {la:F1} -> {lb:F1} (need x{factor}) -> {(ok ? "OK" : "FAIL")}");
        return ok ? 0 : 1;
    }
}
