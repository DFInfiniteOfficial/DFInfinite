// Boss effects proof (no screenshots): -executeMethod DFMirrorBossFxTest.Run   (BuildAndRun = DFMirrorBossFxSetup.Build first)
//  1. every material of the copied pack + the abyssal copies: shader found, no error shader, ShaderHasError false, the HDRP
//     forward pass present and compiled (ShaderUtil.CompilePass, D3D11) without an error message
//  2. every game prefab instantiated in an empty scene: no missing script, no rigidbody / collider / ragdoll / physics force,
//     lights without shadows; particle systems simulated 3 s: instantiate / simulate CPU time, peak particles, lights (cost)
//  3. the event parser on the contract's example lines + edge cases, the Java envelope, the file channel (append / truncate)
//  4. the director in edit mode on a fake clock: what is live when for chains / reaper / drowned / bomb / cancel, the ring /
//     reaper timeline fit, the bomb's arc, the night / day gain
// Output: 64bit/UnityClient/Logs/hdrp/bossfx_test.txt; exit code 0 = all passed.
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Text;
using MagicFX5;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using Debug = UnityEngine.Debug;

public static class DFMirrorBossFxTest
{
    static readonly StringBuilder log = new StringBuilder();
    static int pass, fail;

    static void Check(bool ok, string what) { if (ok) pass++; else fail++; log.AppendLine((ok ? "PASS " : "FAIL ") + what); }
    static void Note(string s) => log.AppendLine("     " + s);

    public static void BuildAndRun() { DFMirrorBossFxSetup.Build(); Run(); }

    public static void Run()
    {
        log.Clear(); pass = fail = 0;
        log.AppendLine("Boss effects test " + DateTime.Now.ToString("yyyy-MM-dd HH:mm") + ", pipeline " + (UnityEngine.Rendering.GraphicsSettings.currentRenderPipeline ? UnityEngine.Rendering.GraphicsSettings.currentRenderPipeline.name : "none"));
        try { Shaders(); } catch (Exception e) { Check(false, "shaders: " + e); }
        try { Prefabs(); } catch (Exception e) { Check(false, "prefabs: " + e); }
        try { Parser(); } catch (Exception e) { Check(false, "parser: " + e); }
        try { Channel(); } catch (Exception e) { Check(false, "channel: " + e); }
        try { DirectorTests(); } catch (Exception e) { Check(false, "director: " + e); }
        log.AppendLine($"RESULT {pass} passed, {fail} failed");
        var outDir = Path.GetFullPath(Path.Combine(Application.dataPath, "../../Logs/hdrp"));
        Directory.CreateDirectory(outDir);
        File.WriteAllText(Path.Combine(outDir, "bossfx_test.txt"), log.ToString());
        Debug.Log("[BossFxTest]\n" + log);
        if (Application.isBatchMode) EditorApplication.Exit(fail == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ 1 shaders
    static void Shaders()
    {
        var mats = AssetDatabase.FindAssets("t:Material", new[] { "Assets/DFMirror/BossFx" }).Select(g => AssetDatabase.LoadAssetAtPath<Material>(AssetDatabase.GUIDToAssetPath(g))).Where(m => m).ToList();
        // only what the game prefabs use is shipped; the rest of the copied materials are checked too (same shaders)
        var shaders = new HashSet<Shader>();
        foreach (var m in mats) if (m.shader) ShaderUtil.ClearShaderMessages(m.shader);
        int compiled = 0, bad = 0;
        foreach (var m in mats)
        {
            var s = m.shader;
            if (!s || s.name == "Hidden/InternalErrorShader") { Check(false, "material " + m.name + " has no / the error shader"); bad++; continue; }
            shaders.Add(s);
            // the HDRP sub-shader (tag RenderPipeline = HDRenderPipeline) and its forward pass (LightMode Forward / ForwardOnly)
            var sd = ShaderUtil.GetShaderData(s);
            int hdSub = -1, fwd = -1;
            for (int si = 0; si < sd.SubshaderCount && hdSub < 0; si++)
            {
                var sub = sd.GetSubshader(si);
                if (sub.FindTagValue(new UnityEngine.Rendering.ShaderTagId("RenderPipeline")).name != "HDRenderPipeline") continue;
                for (int pi = 0; pi < sub.PassCount; pi++)
                {
                    var lm = sub.GetPass(pi).FindTagValue(new UnityEngine.Rendering.ShaderTagId("LightMode")).name;
                    if (lm == "ForwardOnly" || lm == "Forward") { hdSub = si; fwd = pi; break; }
                }
            }
            if (fwd < 0)
            {
                Check(false, $"material {m.name} ({s.name}) has no HDRP forward pass (sub-shaders {sd.SubshaderCount}, active {sd.ActiveSubshaderIndex})");
                bad++; continue;
            }
            // (ShaderData.ActiveSubshaderIndex is not the HDRP one in a batch editor that has rendered nothing: the pipeline
            // tag is only set when HDRP renders; the player picks the first sub-shader whose RenderPipeline tag matches = this one)
            var pass = sd.GetSubshader(hdSub).GetPass(fwd);
            // the material's keywords + one of each of HDRP's shadow-quality multi_compiles (the pipeline sets one at run time)
            var kw = m.shaderKeywords.Concat(new[] { "PUNCTUAL_SHADOW_MEDIUM", "DIRECTIONAL_SHADOW_MEDIUM", "AREA_SHADOW_MEDIUM" }).ToArray();
            var res = pass.CompileVariant(UnityEditor.Rendering.ShaderType.Fragment, kw, UnityEditor.Rendering.ShaderCompilerPlatform.D3D, UnityEditor.BuildTarget.StandaloneWindows64, true);
            if (!res.Success) { Check(false, $"material {m.name} ({s.name}): HDRP forward fragment does not compile: " + (res.Messages.Length > 0 ? res.Messages[0].message : "?")); bad++; }
            var resv = pass.CompileVariant(UnityEditor.Rendering.ShaderType.Vertex, kw, UnityEditor.Rendering.ShaderCompilerPlatform.D3D, UnityEditor.BuildTarget.StandaloneWindows64, true);
            if (!resv.Success) { Check(false, $"material {m.name} ({s.name}): HDRP forward vertex does not compile: " + (resv.Messages.Length > 0 ? resv.Messages[0].message : "?")); bad++; }
            compiled++;
        }
        foreach (var s in shaders)
        {
            bool err = ShaderUtil.ShaderHasError(s);
            var msgs = ShaderUtil.GetShaderMessages(s).Where(x => x.severity == UnityEditor.Rendering.ShaderCompilerMessageSeverity.Error).ToList();
            Check(!err && msgs.Count == 0 && s.isSupported, $"shader {s.name}: errors {msgs.Count} supported {s.isSupported}" + (msgs.Count > 0 ? " first: " + msgs[0].message + " @" + msgs[0].file + ":" + msgs[0].line : ""));
        }
        Check(bad == 0, $"{mats.Count} materials, {shaders.Count} shaders, {compiled} materials' HDRP forward pass (vertex + fragment, their keywords, D3D11) compiled");
        var gain = File.ReadAllText("Assets/DFMirror/BossFx/KriptoFX/EffectResources/Shaders/ParticlesUnlit.shadergraph");
        Check(gain.Contains("DFBossFxGain"), "ParticlesUnlit graph carries the DFBossFxGain node");
    }

    // ------------------------------------------------------------------ 2 prefabs + cost
    static void Prefabs()
    {
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        foreach (var name in BossFxDirector.AllPrefabs)
        {
            var pf = Resources.Load<GameObject>(BossFxDirector.ResDir + name);
            Check(pf, "prefab " + name + " exists");
            if (!pf) continue;
            var sw = Stopwatch.StartNew();
            var go = UnityEngine.Object.Instantiate(pf);
            double inst = sw.Elapsed.TotalMilliseconds;
            int missing = go.GetComponentsInChildren<Transform>(true).Sum(t => GameObjectUtility.GetMonoBehavioursWithMissingScriptCount(t.gameObject));
            int phys = go.GetComponentsInChildren<Rigidbody>(true).Length + go.GetComponentsInChildren<Collider>(true).Length + go.GetComponentsInChildren<MagicFX5_RagdollTrigger>(true).Length + go.GetComponentsInChildren<MagicFX5_PhysicsForce>(true).Length;
            var lights = go.GetComponentsInChildren<Light>(true);
            int shadowLights = lights.Count(l => l.shadows != LightShadows.None);
            var pss = go.GetComponentsInChildren<ParticleSystem>(true);
            var rends = go.GetComponentsInChildren<Renderer>(true);
            int badMat = rends.Sum(r => r.sharedMaterials.Select((m, i) => (m, i)).Count(x => x.m ? (!x.m.shader || x.m.shader.name == "Hidden/InternalErrorShader") : (x.i == 0 && !(r is ParticleSystemRenderer psr && psr.renderMode == ParticleSystemRenderMode.None))));
            int skinned = go.GetComponentsInChildren<SkinnedMeshRenderer>(true).Length;
            sw.Restart();
            int peak = 0;
            for (int step = 1; step <= 30; step++)
            {
                foreach (var ps in pss) if (ps.transform.parent == null || !ps.transform.parent.GetComponentInParent<ParticleSystem>()) ps.Simulate(0.1f, true, step == 1, true);
                peak = Math.Max(peak, pss.Sum(p => p.particleCount));
            }
            double sim = sw.Elapsed.TotalMilliseconds;
            Check(missing == 0 && phys == 0 && shadowLights == 0 && badMat == 0, $"{name}: missing scripts {missing}, physics comps {phys}, shadow lights {shadowLights}, bad materials {badMat}");
            Note($"{name}: instantiate {inst:F1} ms, {pss.Length} particle systems (max {pss.Sum(p => p.main.maxParticles)}), peak {peak} live particles in 3 s, simulate 3 s in {sim:F1} ms ({sim / 30:F2} ms per 0.1 s step), {rends.Length} renderers ({skinned} skinned), {lights.Length} lights (max {(lights.Length > 0 ? lights.Max(l => l.intensity) : 0):F0} cd, range {(lights.Length > 0 ? lights.Max(l => l.range) : 0):F0} m), audio {go.GetComponentsInChildren<AudioSource>(true).Length}");
            UnityEngine.Object.DestroyImmediate(go);
        }
        var ring = Resources.Load<GameObject>(BossFxDirector.ResDir + "BossFx14_Ring");
        if (ring)
        {
            var w = ring.transform.Find("WaveDecal");
            Note($"ring native radius {BossFxDirector.NativeRingRadius(w, -1):F2} m at scale 1 (the reaper's own WaveDecal: see the director test)");
        }
    }

    // ------------------------------------------------------------------ 3 parser / channel
    const string LCast13 = "[pb] cast ship=1 boss=0x01900452000c0001 t=915.020 ability=chains fx=13 id=7 caster=0x01900452000c0001 target=0x04010003acc00002 from=5120.40,222.90,-5402.75 at=5141.00,221.80,-5390.10 radius=0 windup=1800 impact=1800 shout=Chains%20of%20the%20deep%2C%20come%20here!";
    const string LImpact13 = "[pb] impact ship=1 boss=0x01900452000c0001 t=916.820 ability=chains id=7 at=5141.00,221.80,-5390.10 radius=0 hits=1 victims=0x04010003acc00002";
    const string LCast19 = "[pb] cast ship=1 boss=0x01900452000c0001 t=990.000 ability=bomb fx=19 id=9 caster=0x01900452000c0001 target=0x04010003acc00002 from=5120.40,223.00,-5402.75 at=5131.20,221.30,-5395.00 radius=5 windup=1500 flight=740 impact=2240 shout=Powder%20keg%2C%20lads!";
    const string LDeath = "[pb] death ship=1 boss=0x01900452000c0001 t=1302.700 at=5119.80,221.30,-5401.10 killers=Aren%20Vale,Mira%20Stone top=Aren%20Vale";
    const string LCast14 = "[pb] cast ship=1 boss=0x01900452000c0001 t=1000.000 ability=reaper fx=14 id=11 caster=0x01900452000c0001 target=- from=5120.00,221.30,-5400.00 at=5120.00,221.30,-5400.00 radius=15 windup=2500 impact=2500 shout=x";
    const string LCast15 = "[pb] cast ship=1 boss=0x01900452000c0001 t=1010.000 ability=drowned fx=15 id=12 caster=0x01900452000c0001 target=- at=5121.00,221.30,-5400.00;5124.00,221.30,-5401.00;5118.50,221.40,-5397.25 radius=4 windup=2000 impact=2000 count=3 shout=Rise!";

    static void Parser()
    {
        var e = BossFxEvent.Parse(LCast13);
        Check(e != null && e.name == "cast" && e.Str("ability") == "chains" && e.Int("fx") == 13 && e.Int("id") == 7, "cast line: name / ability / fx / id");
        Check(e.Guid("caster") == 0x01900452000c0001UL && e.Guid("target") == 0x04010003acc00002UL, "guids 0x + 16 hex");
        Check(e.Pos("from", out var x, out var y, out var z) && Math.Abs(x - 5120.40) < 1e-9 && Math.Abs(y - 222.90) < 1e-9 && Math.Abs(z + 5402.75) < 1e-9, "position x,y,z");
        Check(e.Int("windup") == 1800 && e.Int("impact") == 1800 && e.Double("t") == 915.020, "ms / t");
        Check(e.Text("shout") == "Chains of the deep, come here!", "percent-decoded shout: " + e.Text("shout"));
        var d = BossFxEvent.Parse(LDeath);
        Check(d.Text("killers") == "Aren Vale,Mira Stone" && d.Text("top") == "Aren Vale", "death killers / top");
        var b = BossFxEvent.Parse(LCast19);
        Check(b.Int("flight") == 740 && b.Int("impact") == 2240 && b.Int("radius") == 5, "bomb flight / impact / radius");
        var dr = BossFxEvent.Parse(LCast15);
        var spots = dr.PosList("at");
        Check(spots.Count == 3 && Math.Abs(spots[2].x - 5118.5) < 1e-9 && Math.Abs(spots[2].z + 5397.25) < 1e-9, "drowned spawn spot list (;)");
        Check(dr.Guid("target") == 0 && dr.PosList("nope").Count == 0, "'-' guid = 0, missing list = empty");
        var env = BossFxEvent.Parse("DFPB1 1761900000123 " + LCast13 + " caster_actor=0x1a2b target_actor=0xffffffffffffffff");
        Check(env != null && env.receivedUnixMs == 1761900000123L && env.Guid("caster_actor") == 0x1a2bUL && env.Guid("target_actor") == ulong.MaxValue && env.Int("id") == 7, "Java envelope DFPB1 <ms> + *_actor keys");
        Check(BossFxEvent.Parse("[ah] list x=1") == null && BossFxEvent.Parse("") == null && BossFxEvent.Parse("DFPB1 nope [pb] cast") == null && BossFxEvent.Parse("[pb] ") == null && BossFxEvent.Parse("[pb] a=b") == null, "non-boss / malformed lines refused");
        var u = BossFxEvent.Parse("[pb] cast  id=3   future_key=7 ability=reaper at=1,2 broken");
        Check(u != null && u.Int("id") == 3 && u.Str("future_key") == "7" && !u.Pos("at", out _, out _, out _), "extra spaces, unknown keys kept, malformed position refused");
        Check(BossFxEvent.Decode("a%25b%20c%2Cd%3De%3Bf%7Cg") == "a%b c,d=e;f|g", "all contract escapes");
        Check(BossFxEvent.Parse(LImpact13).Str("victims") == "0x04010003acc00002" && BossFxEvent.Parse(LImpact13).Int("hits") == 1, "impact victims / hits");
    }

    static void Channel()
    {
        var f = Path.Combine(Path.GetTempPath(), "DF64BossFx_test_" + Guid.NewGuid().ToString("N") + ".log");
        try
        {
            var ch = new BossFxChannel(f);
            var got = new List<string>();
            ch.Poll(got, 0); Check(got.Count == 0, "channel: no file yet = nothing");
            using (var w = new FileStream(f, FileMode.Create, FileAccess.Write, FileShare.ReadWrite))
            {
                var b = Encoding.UTF8.GetBytes("DFPB1 1 " + LCast13 + "\nDFPB1 2 " + LImpact13 + "\nDFPB1 3 [pb] cast id=5 nam");
                w.Write(b, 0, b.Length); w.Flush();
                ch.Poll(got, 10);
                Check(got.Count == 2 && BossFxEvent.Parse(got[1]).name == "impact", "channel: 2 complete lines, the partial one waits");
                b = Encoding.UTF8.GetBytes("e=Café\n"); w.Write(b, 0, b.Length); w.Flush();
                ch.Poll(got, 11);
                Check(got.Count == 3 && got[2].EndsWith("name=Café"), "channel: the partial line completes (UTF-8)");
            }
            File.WriteAllText(f, "DFPB1 9 " + LDeath + "\n");   // a new client run truncates the file
            ch.Poll(got, 12);
            Check(got.Count == 4 && BossFxEvent.Parse(got[3]).name == "death", "channel: truncated file read from the start");
            ch.Dispose();
        }
        finally { try { File.Delete(f); } catch (Exception) { } }
    }

    // ------------------------------------------------------------------ 4 director on a fake clock
    static void DirectorTests()
    {
        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        var root = new GameObject("DFBossFxTest").transform;
        var captain = new Vector3(0, 0, 0); var player = new Vector3(20, 0, 12);
        BossFxDirector Make(bool abyssal)
        {
            var d = new BossFxDirector(root)
            {
                ToUnity = (x, y, z) => new Vector3((float)(x - 5120.0), (float)(y - 221.3), (float)(z + 5402.75)),
                CameraPos = () => new Vector3(5, 2, 5),
                ResolveActor = (id, hint, kind) => new BossFxActor { found = kind == 1 || kind == 2, position = kind == 1 ? captain : player, rotation = Quaternion.identity },
            };
            d.abyssal = abyssal; d.shake = false; d.nightGain = 0.35f; d.dayGain = 1; d.lightNight = 0.02f; d.lightDay = 1; d.lightMaxNight = 400; d.maxDistance = 320;
            return d;
        }
        long wall = 1761900000000L;
        BossFxEvent Ev(string l) { var e = BossFxEvent.Parse("DFPB1 " + wall + " " + l); return e; }
        bool Live(BossFxDirector d, int id, string pool) => d.ItemsOf(id).Any(i => i.pool == pool && i.go && i.go.activeSelf);

        // chains
        var dir = Make(false);
        double t = 100;
        dir.Handle(Ev(LCast13), t, wall);
        dir.Tick(t); dir.LateTick(t);
        Check(Live(dir, 7, "BossFx13_Hand") && Live(dir, 7, "BossFx13"), "chains: hand fire + rift / chains live at cast");
        var main13 = dir.ItemsOf(7).First(i => i.pool == "BossFx13").go;
        var es = main13.GetComponent<MagicFX5_EffectSettings>();
        Check(es.Targets.Length == 1 && es.Targets[0] && Vector3.Distance(es.Targets[0].position, player + Vector3.up * 1.15f) < 0.01f, "chains: target = the grabbed player's chest");
        Vector3 from = new Vector3(0.4f, 1.6f, 0);   // ToUnity(from)
        Check(Vector3.Distance(main13.transform.position, from - Vector3.up * BossFxDirector.RiftRootDrop) < 0.01f, $"chains: the rift / chain origin at the captain under `from` ({main13.transform.position})");
        Check(main13.GetComponentInChildren<MagicFX5_ChainEffect>(true).OverrideStartPositionToChainCenter, "chains: the chains start at the rift");
        var hand13 = dir.ItemsOf(7).First(i => i.pool == "BossFx13_Hand").go;
        Check(Vector3.Distance(hand13.transform.position, new BossFxActor { position = captain, rotation = Quaternion.identity }.HandPosition()) < 0.01f, "chains: hand fire at the captain's hand");
        dir.Handle(Ev(LImpact13), t + 1.8, wall + 1800); dir.Tick(t + 2.2);
        Check(dir.ItemsOf(7).Count == 2, "chains: still live just after impact (the drag)");
        dir.Tick(t + 7.0);
        Check(dir.ItemsOf(7).Count == 0, "chains: everything released 7 s after the cast");

        // cancel
        dir.Handle(Ev(LCast13.Replace("id=7", "id=8")), 200, wall);
        dir.Tick(200.2);
        dir.Handle(Ev("[pb] cancel ship=1 boss=0x01900452000c0001 t=1 ability=chains id=8 reason=target_lost"), 200.5, wall);
        dir.Tick(200.6);
        Check(dir.ItemsOf(8).All(i => !i.go.GetComponentsInChildren<ParticleSystem>().Any(p => p.isEmitting)), "cancel: emission stopped at once");
        dir.Tick(201.4);
        Check(dir.ItemsOf(8).Count == 0, "cancel: released within 0.8 s");

        // reaper
        foreach (var ab in new[] { false, true })
        {
            var dr = Make(ab); string sfx = ab ? "_Abyssal" : "";
            dr.Handle(Ev(LCast14), 300, wall); dr.Tick(300);
            Check(Live(dr, 11, "BossFx14" + sfx) && Live(dr, 11, "BossFx14_Ring" + sfx) && Live(dr, 11, "BossFx14_Hand" + sfx), $"reaper{sfx}: reaper + danger ring + hand fire live at cast");
            var g14 = dr.ItemsOf(11).First(i => i.pool == "BossFx14" + sfx).go;
            var slash = g14.GetComponentsInChildren<MagicFX5_DelayActivation>(true).First(x => x.GameObject && x.GameObject.name == "SlashPortal");
            var an = g14.GetComponentInChildren<Animator>(true);
            Check(Mathf.Abs(slash.Delay - 2.5f) < 1e-3f && Mathf.Abs(an.speed - 2.8f / 2.5f) < 1e-3f, $"reaper{sfx}: slash fitted to impact (delay {slash.Delay:F2} s, animator x{an.speed:F2})");
            var wd = g14.GetComponentsInChildren<Transform>(true).First(x => x.name == "WaveDecal");
            Note($"reaper{sfx}: impact ring radius {BossFxDirector.NativeRingRadius(wd, -1):F2} m for radius=15");
            var ringGo = dr.ItemsOf(11).First(i => i.pool == "BossFx14_Ring" + sfx).go;
            float rr = BossFxDirector.NativeRingRadius(ringGo.GetComponentInChildren<ParticleSystem>().transform, -1);
            Check(Mathf.Abs(rr - 15f) < 0.05f, $"reaper{sfx}: danger ring radius {rr:F2} m = radius");
            Check(Vector3.Distance(g14.transform.position, new Vector3(0, 0, 2.75f)) < 0.01f, "reaper: at `at`");
            dr.Tick(300 + 2.6);
            Check(dr.ItemsOf(11).Any(i => i.pool == "BossFx14" + sfx), "reaper: the reaper stays for the slash");
            dr.Tick(300 + 6.0);
            Check(dr.ItemsOf(11).Count == 0, "reaper: released after the slash");
            if (ab)
            {
                var r0 = g14.GetComponentsInChildren<Renderer>(true).SelectMany(r => r.sharedMaterials).Where(m => m).ToList();
                Check(r0.Count > 0 && r0.All(m => m.name.EndsWith("_Abyssal")), "reaper abyssal: every material is an abyssal copy");
            }
        }

        // drowned
        var dd = Make(false);
        dd.Handle(Ev(LCast15), 400, wall); dd.Tick(400);
        Check(Live(dd, 12, "BossFx15_Hand") && !dd.ItemsOf(12).Any(i => i.pool == "BossFx15_Rise"), "drowned: hand fire at cast, no rise yet");
        dd.Tick(400 + 1.61);
        Check(dd.ItemsOf(12).Count(i => i.pool == "BossFx15_Rise") == 1, "drowned: first spot erupts 0.4 s before impact");
        dd.Tick(400 + 2.0);
        var rises = dd.ItemsOf(12).Where(i => i.pool == "BossFx15_Rise").ToList();
        Check(rises.Count == 3 && Vector3.Distance(rises[2].go.transform.position, new Vector3(-1.5f, 0.1f, 5.5f)) < 0.02f, "drowned: all 3 spots erupt by impact, at their spots");
        Check(rises.All(r => r.go.GetComponentsInChildren<SkinnedMeshRenderer>(true).Length == 0), "drowned: no demo skeleton (the server spawns the crewmen)");

        // bomb
        var db = Make(false);
        db.Handle(Ev(LCast19), 500, wall); db.Tick(500);
        Check(Live(db, 9, "BossFx13_Hand") && !db.ItemsOf(9).Any(i => i.pool == "BossFx19_Bomb" || i.pool == "BossFx19_Ground"), "bomb: hand fire at cast");
        db.Tick(500.25);
        var ground = db.ItemsOf(9).FirstOrDefault(i => i.pool == "BossFx19_Ground").go;
        Check(ground && ground.GetComponentsInChildren<MagicFX5_DelayActivation>(true).Any(x => x.GameObject && x.GameObject.name == "ShockWave" && Mathf.Abs(x.Delay - 2.0f) < 0.02f), "bomb: ground marker 2 s before impact, explosion delay = impact");
        db.Tick(501.5);
        var bomb = db.ItemsOf(9).FirstOrDefault(i => i.pool == "BossFx19_Bomb").go;
        Check(bomb, "bomb: launched at the end of the wind-up");
        Vector3 p0 = new BossFxActor { position = captain, rotation = Quaternion.identity }.HandPosition(), p1 = new Vector3(11.2f, 0, 7.75f);
        db.Tick(501.5 + 0.37);
        float k = 0.37f, T = 0.74f; var v0 = new Vector3((p1.x - p0.x) / T, (p1.y - p0.y + 0.5f * 9.81f * T * T) / T, (p1.z - p0.z) / T);
        var expect = p0 + v0 * k + 0.5f * 9.81f * k * k * Vector3.down;
        Check(bomb && Vector3.Distance(bomb.transform.position, expect) < 0.05f && bomb.transform.position.y > Mathf.Lerp(p0.y, p1.y, 0.5f), $"bomb: mid-flight on the ballistic arc ({bomb.transform.position} vs {expect})");
        db.Tick(502.25);
        Check(bomb && Vector3.Distance(bomb.transform.position, p1) < 0.01f, "bomb: lands on `at` at impact");
        db.Handle(Ev(LDeath), 503, wall); db.Tick(504);
        Check(db.ItemsOf(9).Count == 0, "death: every effect of the fight released");

        // light rule
        var lt = Make(false);
        var save = MirrorLighting.Current;
        MirrorLighting.Current.exposureT = 0; lt.Tick(600); float night = Shader.GetGlobalFloat(BossFxDirector.GainId); float ln = MagicFX5_Light.GlobalScale, cap = MagicFX5_Light.MaxIntensity;
        MirrorLighting.Current.exposureT = 1; lt.Tick(601); float day = Shader.GetGlobalFloat(BossFxDirector.GainId); float ld = MagicFX5_Light.GlobalScale;
        MirrorLighting.Current.exposureT = 0.5f; lt.Tick(602); float dusk = Shader.GetGlobalFloat(BossFxDirector.GainId);
        MirrorLighting.Current = save;
        Check(Mathf.Abs(night - 0.35f) < 1e-3f && Mathf.Abs(day - 1f) < 1e-3f && Mathf.Abs(dusk - Mathf.Sqrt(0.35f)) < 1e-3f, $"gain night {night:F2} / dusk {dusk:F2} / day {day:F2}");
        Check(Mathf.Abs(ln - 0.02f) < 1e-4f && Mathf.Abs(ld - 1f) < 1e-4f && Mathf.Abs(cap - 400f) < 1e-2f, $"lights night x{ln:F3} (cap {cap:F0} cd) / day x{ld:F2}");
        Shader.SetGlobalFloat(BossFxDirector.GainId, 1);
        UnityEngine.Object.DestroyImmediate(root.gameObject);
    }
}
