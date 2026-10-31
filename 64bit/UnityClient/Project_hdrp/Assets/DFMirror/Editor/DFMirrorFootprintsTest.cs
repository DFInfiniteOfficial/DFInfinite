// HDRP pass 8: footprints - writes the decal template material (keeps the HDRP/Decal variants in the build) and runs the
// numeric / structural checks (no screenshots).   -executeMethod DFMirrorFootprintsTest.Run   -> Logs/hdrp/footprints_check.txt
// Synthetic walkers on a sloped test terrain (snow / sand / swamp / grass strips): a biped walking and running, an idle biped,
// a horse, a body-less player (stride model); then contact accuracy, orientation, slope, ground mapping, ring buffer, fading,
// floating-origin shift and the per-frame cost of 64 walkers.
#if DF_HDRP
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using DFMirror;
using UnityEditor;
using UnityEngine;
using UnityEngine.Rendering.HighDefinition;

public static class DFMirrorFootprintsTest
{
    const string MatPath = "Assets/DFMirror/Resources/DFMirrorFootprintDecalHD.mat";
    static readonly StringBuilder sb = new StringBuilder();
    static int fails;
    static void L(string s) { sb.AppendLine(s); Debug.Log("[FOOTPRINTS] " + s); }
    static void Check(bool ok, string what) { if (!ok) fails++; L((ok ? "PASS " : "FAIL ") + what); }

    [MenuItem("DFMirror/HDRP/Footprints check")]
    public static void Run()
    {
        sb.Clear(); fails = 0;
        L("footprints check " + System.DateTime.Now.ToString("yyyy-MM-dd HH:mm"));
        MakeMaterial();
        Atlas();
        Mapping();
        Terrain terrain = null;
        try
        {
            terrain = MakeTerrain();
            MirrorHdFootprints.TestTerrains = new[] { terrain };
            Walks(terrain);
            Perf(terrain);
        }
        finally
        {
            MirrorHdFootprints.ResetForTest();
            MirrorHdFootprints.TestTerrains = null; MirrorHdFootprints.TestLog = null; MirrorHdFootprints.TestWet = -1;
            if (terrain) Object.DestroyImmediate(terrain.gameObject);
            foreach (var g in Object.FindObjectsByType<GameObject>(FindObjectsInactive.Include, FindObjectsSortMode.None)) if (g && (g.name == "Mirror footprints" || g.name.StartsWith("test walker"))) Object.DestroyImmediate(g);
        }
        L(fails == 0 ? "ALL PASS" : $"{fails} FAIL");
        var dir = Path.Combine(Path.GetDirectoryName(Path.GetDirectoryName(Application.dataPath)), "Logs", "hdrp");
        Directory.CreateDirectory(dir);
        File.WriteAllText(Path.Combine(dir, "footprints_check.txt"), sb.ToString());
    }

    // ------------------------------------------------------------------ template material
    static void MakeMaterial()
    {
        var sh = Shader.Find("HDRP/Decal");
        Check(sh && sh.isSupported, "HDRP/Decal shader found");
        if (!sh) return;
        var old = AssetDatabase.LoadAssetAtPath<Material>(MatPath);
        if (old) AssetDatabase.DeleteAsset(MatPath);
        var m = new Material(sh) { name = "DFMirrorFootprintDecalHD" };
        // tiny placeholders: the runtime puts its generated atlas on its own copies; these only keep the keyword set
        Texture2D T(string n, Color c, bool lin) { var t = new Texture2D(4, 4, TextureFormat.RGBA32, false, lin) { name = n }; t.SetPixels(Enumerable.Repeat(c, 16).ToArray()); t.Apply(); return t; }
        var a = T("footprint albedo (placeholder)", new Color(1, 1, 1, 0), false);
        var nm = T("footprint normal (placeholder)", new Color(0.5f, 0.5f, 1, 1), true);
        var mk = T("footprint mask (placeholder)", new Color(0, 1, 0, 1), true);
        MirrorHdFootprints.Configure(m, a, nm, mk, MirrorHdFootprints.LookOf(MirrorHdFootprints.Ground.Snow));
        AssetDatabase.CreateAsset(m, MatPath);
        AssetDatabase.AddObjectToAsset(a, m); AssetDatabase.AddObjectToAsset(nm, m); AssetDatabase.AddObjectToAsset(mk, m);
        MirrorHdFootprints.Configure(m, a, nm, mk, MirrorHdFootprints.LookOf(MirrorHdFootprints.Ground.Snow));   // again, now that the textures are persistent
        EditorUtility.SetDirty(m); AssetDatabase.SaveAssets(); AssetDatabase.ImportAsset(MatPath);
        var back = AssetDatabase.LoadAssetAtPath<Material>(MatPath);
        var kw = back ? string.Join(" ", back.shaderKeywords.OrderBy(k => k)) : "-";
        L($"template {MatPath}: keywords [{kw}]");
        foreach (var k in new[] { "_COLORMAP", "_NORMALMAP", "_MASKMAP", "_MATERIAL_AFFECTS_ALBEDO", "_MATERIAL_AFFECTS_NORMAL", "_MATERIAL_AFFECTS_MASKMAP" })
            Check(back && back.IsKeywordEnabled(k), "template keyword " + k);
        Check(back && !back.IsKeywordEnabled("_EMISSIVEMAP") && back.GetFloat("_AffectEmission") == 0, "no emission (lit by the scene only)");
        if (back)
        {
            string passes = "";
            for (int i = 0; i < back.passCount; i++) passes += $"{back.GetPassName(i)}={(back.GetShaderPassEnabled(back.GetPassName(i)) ? 1 : 0)} ";
            L("template passes: " + passes);
            Check(back.GetShaderPassEnabled("DBufferProjector"), "DBufferProjector pass on");
            L($"colour masks {back.GetInt("_DecalColorMask0")} / {back.GetInt("_DecalColorMask1")} / {back.GetInt("_DecalColorMask2")} / {back.GetInt("_DecalColorMask3")} (albedo / normal / mask: metal-AO-smooth)");
        }
    }

    // ------------------------------------------------------------------ atlas
    static void Atlas()
    {
        var c = MirrorHdFootprints.BuildAtlas(true); var s = MirrorHdFootprints.BuildAtlas(false);
        string[] cells = { "boot R", "boot L", "hoof", "paw" };
        L($"atlas {c.albedo.width}x{c.albedo.height} RGBA32 + mips, cells {MirrorHdFootprints.CellW}x{MirrorHdFootprints.CellH}: albedo (alpha = depth), normal, mask (B coverage)");
        L($"crisp (snow / mud): depth {c.depthL:F3} sole lengths (= {c.depthL * 0.28f * 100:F1} cm on a 28 cm boot), max wall slope {c.maxSlopeDeg:F0} deg; soft (sand / wet): depth {s.depthL:F3} (= {s.depthL * 0.28f * 100:F1} cm), max slope {s.maxSlopeDeg:F0} deg");
        L("deep area per cell (crisp): " + string.Join(", ", cells.Select((n, i) => $"{n} {c.coverage[i]:P0}")));
        Check(c.maxSlopeDeg > s.maxSlopeDeg + 15 && c.depthL > 2 * s.depthL, "snow / mud prints deeper and crisper than sand / wet");
        // left boot = mirror of right boot (albedo alpha), so L / R are real mirror images, normals computed per cell
        var px = c.albedo.GetPixels32(); int W = c.albedo.width; int diff = 0, total = 0;
        for (int y = 0; y < c.albedo.height; y++) for (int x = 0; x < 128; x++) { total++; if (Mathf.Abs(px[y * W + x].a - px[y * W + 128 + 127 - x].a) > 2) diff++; }
        Check(diff < total / 200, $"left boot = mirrored right boot ({diff} of {total} texels differ)");
        int outside = 0; var mk = c.mask.GetPixels32();
        for (int i = 0; i < mk.Length; i++) { int x = i % W, y = i / W, lx = x % 128; if ((lx < 2 || lx > 125 || y < 2 || y > 253) && mk[i].b > 0) outside++; }
        Check(outside == 0, $"cell borders untouched (mask coverage 0 on the border texels, {outside} set)");
        foreach (MirrorHdFootprints.Ground g in new[] { MirrorHdFootprints.Ground.Snow, MirrorHdFootprints.Ground.Mud, MirrorHdFootprints.Ground.Sand, MirrorHdFootprints.Ground.Wet })
        {
            var lk = MirrorHdFootprints.LookOf(g);
            L($"look {g}: colour {lk.color.r:F2} {lk.color.g:F2} {lk.color.b:F2} opacity {lk.color.a:F2}, normal opacity {lk.normalScale:F2}, smoothness {lk.smoothness:F2}, {(lk.crisp ? "crisp" : "soft")}, life x{MirrorHdFootprints.LifeScale(g):F2}");
        }
    }

    // ------------------------------------------------------------------ ground mapping
    static void Mapping()
    {
        var guids = AssetDatabase.FindAssets("t:TerrainLayer");
        var names = new SortedSet<string>();
        foreach (var gd in guids) { var tl = AssetDatabase.LoadAssetAtPath<TerrainLayer>(AssetDatabase.GUIDToAssetPath(gd)); if (tl) names.Add((tl.diffuseTexture ? tl.diffuseTexture.name : "") + " | " + tl.name); }
        L($"ground mapping of the project's {names.Count} terrain layers (snow / mud / sand / soil-when-wet / hard):");
        int sn = 0, mu = 0, sa = 0, so = 0, ha = 0;
        foreach (var n in names)
        {
            var c = MirrorHdFootprints.Classify(n.Replace(" | ", " "));
            string k = c.snow > 0 ? $"snow {c.snow:F2}" : c.hard ? "hard (none)" : c.sand > 0 ? $"sand {c.sand:F2}" : c.mud > 0 ? $"mud {c.mud:F2}{(c.soil > 0 ? " + wet soil" : "")}" : $"wet soil {c.soil:F2}";
            if (c.snow > 0) sn++; else if (c.hard) ha++; else if (c.sand > 0) sa++; else if (c.mud > 0) mu++; else so++;
            L($"  {n,-80} -> {k}");
        }
        L($"  totals: snow {sn}, mud {mu}, sand {sa}, wet-only soil {so}, hard {ha}");
        Check(MirrorHdFootprints.Classify("TL_DF_21_terrain_snow_normal_01").snow == 1 && MirrorHdFootprints.Classify("TL_DF_03_terrain_sand_01_dt_snow").snow == 1
              && MirrorHdFootprints.Classify("TL_DF_02_terrain_swamp_01_dt").mud == 1 && MirrorHdFootprints.Classify("TL_DF_03_terrain_sand_01_dt").sand == 1
              && MirrorHdFootprints.Classify("TL_DF_15_terrain_rock_dark_01").hard && MirrorHdFootprints.Classify("TL_DF_07_terrain_grass_normal_01_dt").soil == 1, "mapping rules (snow / snow-covered sand / swamp / sand / rock / grass)");
    }

    // ------------------------------------------------------------------ test terrain: 256 m, 10 % slope along z, strips along x
    static readonly string[] Strips = { "TL_DF_21_terrain_snow_normal_01", "TL_DF_03_terrain_sand_01_dt", "TL_DF_02_terrain_swamp_01_dt", "TL_DF_07_terrain_grass_normal_01_dt" };
    static readonly float[] StripEnd = { 80, 140, 190, 256 };
    static Terrain MakeTerrain()
    {
        var d = new TerrainData { heightmapResolution = 129, alphamapResolution = 64 };
        d.size = new Vector3(256, 50, 256);
        var hs = new float[129, 129];
        for (int z = 0; z < 129; z++) for (int x = 0; x < 129; x++) hs[z, x] = 0.1f * (z * 2f) / 50f;
        d.SetHeights(0, 0, hs);
        d.terrainLayers = Strips.Select(n => new TerrainLayer { name = n }).ToArray();
        var am = new float[64, 64, 4];
        for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++) { float wx = (x + 0.5f) * 4f; int k = 0; while (wx > StripEnd[k]) k++; am[z, x, k] = 1; }
        d.SetAlphamaps(0, 0, am);
        var go = Terrain.CreateTerrainGameObject(d); go.name = "test walker terrain";
        return go.GetComponent<Terrain>();
    }

    static float GY(Terrain t, float x, float z) => t.SampleHeight(new Vector3(x, 0, z)) + t.GetPosition().y;

    // ------------------------------------------------------------------ walkers
    sealed class Walker
    {
        public Transform root; public Transform[] ankle, toe; public float[] phase, lateral; public bool[] front;
        public Vector3 start, dir; public float speed, stride, stance, lift;
        public List<Vector3> plants = new List<Vector3>();
    }

    static Walker Make(string name, string[] ankles, float[] phases, float[] lateral, bool[] front, float toeM)
    {
        var w = new Walker { phase = phases, lateral = lateral, front = front };
        w.root = new GameObject(name).transform; w.root.localScale = Vector3.one * 0.0254f;   // skinned actors: scale carries inch -> m
        w.ankle = new Transform[ankles.Length]; w.toe = new Transform[ankles.Length];
        for (int i = 0; i < ankles.Length; i++)
        {
            w.ankle[i] = new GameObject(ankles[i]).transform; w.ankle[i].SetParent(w.root, false);
            w.toe[i] = new GameObject(ankles[i] + "Digit011").transform; w.toe[i].SetParent(w.ankle[i], false);
            w.toe[i].localPosition = new Vector3(0, 0, toeM / 0.0254f);
        }
        return w;
    }

    /// <summary>Foot k at time t: stance at plant j, then a lifted swing to plant j+1 (stride = one foot cycle).</summary>
    static Vector3 FootAt(Walker w, Terrain tr, int k, float t, float bodyOff, out bool stanceStart, ref int lastJ)
    {
        float cyc = w.stride / Mathf.Max(w.speed, 1e-3f);
        float u = t / cyc + w.phase[k]; int j = Mathf.FloorToInt(u); float ph = u - j;
        var side = new Vector3(w.dir.z, 0, -w.dir.x) * w.lateral[k];
        Vector3 Plant(int jj) => w.start + w.dir * ((jj + 0.5f) * w.stride - w.phase[k] * w.stride + bodyOff) + side;
        Vector3 p; float h = 0.09f;
        if (ph < w.stance) p = Plant(j);
        else { float s = (ph - w.stance) / (1 - w.stance); p = Vector3.Lerp(Plant(j), Plant(j + 1), Mathf.SmoothStep(0, 1, s)); h += w.lift * Mathf.Sin(Mathf.PI * s); }
        stanceStart = j != lastJ; lastJ = j;
        p.y = GY(tr, p.x, p.z) + h;
        return p;
    }

    struct Res { public int made, expected; public float posErr, yawErr, normErr; public int sideOk, sideN, byGround0, byGround1, byGround2, byGround3, byGround4; public string shapes; }

    static Res Simulate(Terrain tr, Walker w, ulong id, ActorKind kind, float seconds, bool bones = true, float idleSway = 0)
    {
        MirrorHdFootprints.TestLog = new List<MirrorHdFootprints.PrintRecord>();
        const float dt = 1f / 60f; int n = Mathf.RoundToInt(seconds / dt);
        var lastJ = new int[w.ankle.Length]; for (int i = 0; i < lastJ.Length; i++) lastJ[i] = int.MinValue;
        var truth = new List<(Vector3 p, int foot)>();
        Vector3 body = w.start;
        for (int f = 0; f < n; f++)
        {
            float t = f * dt;
            MirrorHdFootprints.TestFrame(dt);
            if ((f & 1) == 0)   // the mirror publishes at ~30 Hz: poses repeat every other frame
            {
                body = w.start + w.dir * (w.speed * t); body.y = GY(tr, body.x, body.z);
                w.root.SetPositionAndRotation(body, Quaternion.LookRotation(w.dir));
                for (int k = 0; k < w.ankle.Length; k++)
                {
                    Vector3 p;
                    if (idleSway > 0) { p = w.start + new Vector3(w.dir.z, 0, -w.dir.x) * w.lateral[k] + w.dir * (w.front[k] ? 0.6f : 0) + new Vector3(Mathf.Sin(t * 1.3f + k) * idleSway, 0, Mathf.Cos(t * 0.9f + k) * idleSway); p.y = GY(tr, p.x, p.z) + 0.09f + Mathf.Abs(Mathf.Sin(t * 0.7f + k)) * idleSway * 0.5f; }
                    else
                    {
                        p = FootAt(w, tr, k, t, w.front[k] ? 0.6f : 0f, out bool ss, ref lastJ[k]);
                        if (ss && f > 0) { var c = p; c.y = 0; truth.Add((c + w.dir * (bones ? 0.07f : 0f), k)); }
                    }
                    w.ankle[k].SetPositionAndRotation(p, Quaternion.LookRotation(w.dir));
                }
            }
            MirrorHdFootprints.Step(id, kind, body, bones ? w.root : null, dt);
        }
        var log = MirrorHdFootprints.TestLog.Where(r => r.id == id).ToList();
        var res = new Res { made = log.Count, expected = truth.Count };
        float pe = 0, ye = 0, ne = 0;
        foreach (var r in log)
        {
            var q = r.pos; q.y = 0;
            float best = float.MaxValue; foreach (var tp in truth) best = Mathf.Min(best, (tp.p - q).magnitude);
            pe = Mathf.Max(pe, best);
            ye = Mathf.Max(ye, Vector3.Angle(Vector3.ProjectOnPlane(r.dir, Vector3.up), w.dir));
            var tn = tr.terrainData.GetInterpolatedNormal((r.pos.x - tr.GetPosition().x) / 256f, (r.pos.z - tr.GetPosition().z) / 256f);
            ne = Mathf.Max(ne, Vector3.Angle(r.normal, tn));
            if (r.shape == MirrorHdFootprints.Shape.FootL || r.shape == MirrorHdFootprints.Shape.FootR)
            {
                float lat = Vector3.Dot(r.pos - w.start, new Vector3(w.dir.z, 0, -w.dir.x));
                res.sideN++; if ((lat < 0) == (r.shape == MirrorHdFootprints.Shape.FootL)) res.sideOk++;
            }
            switch (r.g) { case MirrorHdFootprints.Ground.Snow: res.byGround1++; break; case MirrorHdFootprints.Ground.Mud: res.byGround2++; break; case MirrorHdFootprints.Ground.Sand: res.byGround3++; break; case MirrorHdFootprints.Ground.Wet: res.byGround4++; break; }
        }
        res.posErr = pe; res.yawErr = ye; res.normErr = ne;
        res.shapes = string.Join(" ", log.GroupBy(r => r.shape).Select(g => $"{g.Key} {g.Count()}"));
        return res;
    }

    static void Walks(Terrain tr)
    {
        MirrorHdFootprints.ResetForTest();
        MirrorHdFootprints.TestWet = 0;
        Check(MirrorHdFootprints.InitMaterials(), "runtime decal materials built");
        var mats = MirrorHdFootprints.Materials;
        if (mats != null) for (int g = 1; g <= 4; g++) L($"runtime material {mats[g].name}: keywords [{string.Join(" ", mats[g].shaderKeywords.OrderBy(k => k))}]");

        string[] bip = { "hum_fLLegAnkle", "hum_fRLegAnkle" };
        // 1) walk 1.5 m/s across snow -> sand -> swamp -> grass (dry): 0.7 m steps
        var w = Make("test walker biped", bip, new[] { 0f, 0.5f }, new[] { -0.1f, 0.1f }, new[] { false, false }, 0.14f);
        w.start = new Vector3(10, 0, 128); w.dir = Vector3.right; w.speed = 1.5f; w.stride = 1.4f; w.stance = 0.6f; w.lift = 0.14f;
        var r = Simulate(tr, w, 1, ActorKind.OtherPlayer, 150f);
        L($"walk 1.5 m/s, 225 m over snow / sand / swamp / dry grass: {r.made} prints (snow {r.byGround1}, sand {r.byGround3}, mud {r.byGround2}, wet {r.byGround4}); plants on printable ground ~{(190 - 10) / 0.7f:F0}; shapes {r.shapes}");
        L($"  contact position error max {r.posErr * 100:F1} cm, direction error max {r.yawErr:F1} deg, slope (normal) error max {r.normErr:F2} deg, L/R side right {r.sideOk}/{r.sideN}");
        Check(r.byGround1 > 0.9f * 70 / 0.7f && r.byGround3 > 0.9f * 60 / 0.7f && r.byGround2 > 0.9f * 50 / 0.7f && r.byGround4 == 0, "walk: prints on snow, sand and mud at every step, none on dry grass");
        Check(r.posErr < 0.03f && r.yawErr < 2f && r.normErr < 1f && r.sideOk == r.sideN, "walk: at the foot contacts (< 3 cm), along the feet, on the slope, left / right right");
        int liveAfterWalk = MirrorHdFootprints.Live;
        Check(liveAfterWalk <= MirrorHdFootprints.Capacity && MirrorHdFootprints.Capacity == 400, $"ring buffer: {liveAfterWalk} live of capacity {MirrorHdFootprints.Capacity} after {MirrorHdFootprints.PrintsMade} made");
        Object.DestroyImmediate(w.root.gameObject);

        // 2) run 6 m/s on snow
        w = Make("test walker runner", bip, new[] { 0f, 0.5f }, new[] { -0.1f, 0.1f }, new[] { false, false }, 0.14f);
        w.start = new Vector3(4, 0, 100); w.dir = new Vector3(1, 0, 0.25f).normalized; w.speed = 6f; w.stride = 3.2f; w.stance = 0.35f; w.lift = 0.25f;
        r = Simulate(tr, w, 2, ActorKind.Npc, 11f);
        L($"run 6 m/s on snow (diagonal, up the slope): {r.made} prints of {r.expected} plants, pos err {r.posErr * 100:F1} cm, dir err {r.yawErr:F1} deg, normal err {r.normErr:F2} deg, sides {r.sideOk}/{r.sideN}");
        Check(r.made >= r.expected - 2 && r.made <= r.expected && r.posErr < 0.05f && r.sideOk == r.sideN, "run: one print per plant");
        Object.DestroyImmediate(w.root.gameObject);

        // 3) idle (feet sway 1 cm) -> nothing
        w = Make("test walker idle", bip, new[] { 0f, 0.5f }, new[] { -0.1f, 0.1f }, new[] { false, false }, 0.14f);
        w.start = new Vector3(40, 0, 60); w.dir = Vector3.forward; w.speed = 0;
        r = Simulate(tr, w, 3, ActorKind.Npc, 20f, true, 0.01f);
        Check(r.made == 0, $"idle 20 s (feet sway 1 cm): {r.made} prints");
        Object.DestroyImmediate(w.root.gameObject);

        // 4) horse 2 m/s on snow (4 ankles, hooved by name)
        w = Make("Actor 77 Mount xml/animations/horse.xml", new[] { "HorseLFrontLeg0Ankle", "HorseRFrontLeg1Ankle", "HorseLLeg0Ankle", "HorseRLeg1Ankle" },
            new[] { 0f, 0.5f, 0.25f, 0.75f }, new[] { -0.15f, 0.15f, -0.15f, 0.15f }, new[] { true, true, false, false }, 0.04f);
        w.start = new Vector3(10, 0, 30); w.dir = Vector3.right; w.speed = 2f; w.stride = 1.8f; w.stance = 0.6f; w.lift = 0.18f;
        r = Simulate(tr, w, 4, ActorKind.Mount, 25f);
        L($"horse 2 m/s on snow: {r.made} prints of {r.expected} plants ({r.shapes}), pos err {r.posErr * 100:F1} cm (hoof centre = ankle..digit), normal err {r.normErr:F2} deg");
        Check(r.made >= r.expected - 4 && r.shapes.StartsWith("Hoof") && !r.shapes.Contains("Foot"), "horse: hoof prints at each hoof plant");
        Object.DestroyImmediate(w.root.gameObject);

        // 5) body-less player (first person): stride model on snow
        w = Make("test walker fp", bip, new[] { 0f, 0.5f }, new[] { -0.1f, 0.1f }, new[] { false, false }, 0.14f);
        w.start = new Vector3(10, 0, 200); w.dir = Vector3.right; w.speed = 1.5f; w.stride = 1.4f; w.stance = 0.6f; w.lift = 0.14f;
        r = Simulate(tr, w, 5, ActorKind.LocalPlayer, 40f, false);
        float expStride = 60f / Mathf.Clamp(0.45f + 0.15f * 1.5f, 0.55f, 1.2f);
        L($"first-person player (no body) 1.5 m/s, 60 m: {r.made} stride prints (expected ~{expStride:F0}, 0.675 m steps), sides {r.sideOk}/{r.sideN}");
        Check(Mathf.Abs(r.made - expStride) <= 3 && r.sideOk == r.sideN, "stride model: one print per step, alternating");
        Object.DestroyImmediate(w.root.gameObject);

        // 6) rain-wet grass: prints appear on wet soil only
        MirrorHdFootprints.TestWet = 0.9f;
        w = Make("test walker wet", bip, new[] { 0f, 0.5f }, new[] { -0.1f, 0.1f }, new[] { false, false }, 0.14f);
        w.start = new Vector3(196, 0, 140); w.dir = Vector3.right; w.speed = 1.5f; w.stride = 1.4f; w.stance = 0.6f; w.lift = 0.14f;
        r = Simulate(tr, w, 6, ActorKind.OtherPlayer, 30f);
        L($"walk on rain-wet grass (wetness 0.9): {r.made} prints, wet {r.byGround4}");
        Check(r.byGround4 >= 50, "wet ground: prints on wet grass");
        Object.DestroyImmediate(w.root.gameObject);
        MirrorHdFootprints.TestWet = 0;

        // 7) floating origin: prints keep their Darkfall point
        var root = GameObject.Find("Mirror footprints");
        var any = root ? root.GetComponentsInChildren<DecalProjector>(false).FirstOrDefault() : null;
        if (any)
        {
            var before = any.transform.position; double ox = MirrorOrigin.X, oz = MirrorOrigin.Z;
            MirrorOrigin.X += 1024; MirrorOrigin.Z -= 2048;
            MirrorHdFootprints.TestFrame(1f / 60f);
            var after = any.transform.position;
            MirrorOrigin.X = ox; MirrorOrigin.Z = oz; MirrorHdFootprints.TestFrame(1f / 60f);
            var moved = after - before;
            L($"origin shift +1024 / -2048: print moved {moved.x:F3}, {moved.y:F3}, {moved.z:F3} in Unity space (expected -1024, 0, +2048); back {(any.transform.position - before).magnitude:F4} m");
            Check(Mathf.Abs(moved.x + 1024) < 0.01f && Mathf.Abs(moved.z - 2048) < 0.01f && (any.transform.position - before).magnitude < 0.01f, "world-anchored across origin shifts");
        }
        else Check(false, "origin shift: no live print to test");

        // 8) fading: lifetimes by weather (formula) + fresh snow prints ageing out (a 5 s walk made just before)
        w = Make("test walker fade", bip, new[] { 0f, 0.5f }, new[] { -0.1f, 0.1f }, new[] { false, false }, 0.14f);
        w.start = new Vector3(20, 0, 170); w.dir = Vector3.right; w.speed = 1.5f; w.stride = 1.4f; w.stance = 0.6f; w.lift = 0.14f;
        r = Simulate(tr, w, 8, ActorKind.OtherPlayer, 5f);
        Object.DestroyImmediate(w.root.gameObject);
        float life = 90f;
        float T(MirrorHdFootprints.Ground g, float snow, float rain, float wind, float wet) => life * MirrorHdFootprints.LifeScale(g) / MirrorHdFootprints.AgingRate(g, snow, rain, wind, wet);
        L($"lifetimes (footprint_lifetime 90): snow clear {T(MirrorHdFootprints.Ground.Snow, 0, 0, 0, 0):F0} s, light snowfall {T(MirrorHdFootprints.Ground.Snow, 1, 0, 0, 0):F0} s, blizzard {T(MirrorHdFootprints.Ground.Snow, 3, 0, 0, 0):F1} s; mud {T(MirrorHdFootprints.Ground.Mud, 0, 0, 0, 0):F0} s / in rain {T(MirrorHdFootprints.Ground.Mud, 0, 1, 0, 0):F0} s; sand calm {T(MirrorHdFootprints.Ground.Sand, 0, 0, 0, 0):F1} s / wind {T(MirrorHdFootprints.Ground.Sand, 0, 0, 1, 0):F1} s; wet soil raining {T(MirrorHdFootprints.Ground.Wet, 0, 0, 0, 1):F0} s / dried {T(MirrorHdFootprints.Ground.Wet, 0, 0, 0, 0):F0} s");
        L($"opacity over life: 0 {MirrorHdFootprints.Fade(1, 0):F2}, 0.25 {MirrorHdFootprints.Fade(1, 0.25f):F2}, 0.5 {MirrorHdFootprints.Fade(1, 0.5f):F2}, 0.75 {MirrorHdFootprints.Fade(1, 0.75f):F2}, 0.9 {MirrorHdFootprints.Fade(1, 0.9f):F2}, 1 {MirrorHdFootprints.Fade(1, 1f):F2}");
        Check(T(MirrorHdFootprints.Ground.Snow, 3, 0, 0, 0) < 30 && T(MirrorHdFootprints.Ground.Snow, 0, 0, 0, 0) == 90, "blizzard fills prints ~4x faster");
        int liveStart = MirrorHdFootprints.Live; int at60 = -1, at85 = -1, at95 = -1;
        for (int f = 1; f <= 95 * 60; f++)
        {
            MirrorHdFootprints.TestFrame(1f / 60f); MirrorHdFootprints.TestFades(1f / 60f);
            if (f == 60 * 60) at60 = MirrorHdFootprints.Live; if (f == 85 * 60) at85 = MirrorHdFootprints.Live; if (f == 95 * 60) at95 = MirrorHdFootprints.Live;
        }
        L($"ageing with no weather ({r.made} snow prints made 0-5 s before, {liveStart} live in all incl. older / drying wet ones): {at60} live after 60 s, {at85} after 85 s, {at95} after 95 s");
        Check(at60 >= r.made - 1 && at85 >= r.made - 1 && at95 == 0, "snow prints live the full 90 s lifetime, then age out");
    }

    // ------------------------------------------------------------------ cost
    static void Perf(Terrain tr)
    {
        MirrorHdFootprints.ResetForTest(); MirrorHdFootprints.TestLog = null; MirrorHdFootprints.TestWet = 0;
        MirrorHdFootprints.InitMaterials();
        string[] bip = { "hum_fLLegAnkle", "hum_fRLegAnkle" };
        var ws = new List<Walker>(); var rnd = new System.Random(7);
        for (int i = 0; i < 64; i++)
        {
            var w = Make("test walker perf " + i, bip, new[] { 0f, 0.5f }, new[] { -0.1f, 0.1f }, new[] { false, false }, 0.14f);
            w.start = new Vector3(20 + (float)rnd.NextDouble() * 40, 0, 40 + (float)rnd.NextDouble() * 170);
            float a = (float)rnd.NextDouble() * Mathf.PI * 2; w.dir = new Vector3(Mathf.Cos(a) * 0.3f, 0, Mathf.Sin(a)).normalized;
            w.speed = 1.2f + (float)rnd.NextDouble() * 4.5f; w.stride = 1.2f + w.speed * 0.35f; w.stance = Mathf.Lerp(0.62f, 0.35f, (w.speed - 1.2f) / 4.5f); w.lift = 0.15f;
            ws.Add(w);
        }
        var lastJ = new int[64, 2];
        const float dt = 1f / 60f; int frames = 900; double total = 0, maxMs = 0;
        var sw = new System.Diagnostics.Stopwatch();
        for (int f = 0; f < frames; f++)
        {
            float t = f * dt;
            MirrorHdFootprints.TestFrame(dt);
            if ((f & 1) == 0)
                for (int i = 0; i < 64; i++)
                {
                    var w = ws[i]; var body = w.start + w.dir * (w.speed * t); body.y = GY(tr, body.x, body.z);
                    w.root.SetPositionAndRotation(body, Quaternion.LookRotation(w.dir));
                    for (int k = 0; k < 2; k++) { int lj = lastJ[i, k]; var p = FootAt(w, tr, k, t, 0, out _, ref lj); lastJ[i, k] = lj; w.ankle[k].SetPositionAndRotation(p, Quaternion.LookRotation(w.dir)); }
                }
            sw.Restart();
            for (int i = 0; i < 64; i++) { var w = ws[i]; MirrorHdFootprints.Step(1000 + (ulong)i, ActorKind.Npc, w.root.position, w.root, dt); }
            MirrorHdFootprints.TestFades(dt);
            sw.Stop();
            double ms = sw.Elapsed.TotalMilliseconds; if (f > 10) { total += ms; maxMs = System.Math.Max(maxMs, ms); }
        }
        double avg = total / (frames - 11);
        L($"cost, 64 walkers (1.2-5.7 m/s) for 15 s at 60 fps (editor, CPU): {avg:F3} ms / frame avg, {maxMs:F2} ms max; {MirrorHdFootprints.PrintsMade} prints made ({MirrorHdFootprints.PrintsMade / 15f:F0} / s), {MirrorHdFootprints.Live} live decals (cap {MirrorHdFootprints.Capacity})");
        Check(avg < 0.5, "CPU cost under 0.5 ms / frame with 64 walkers");
        foreach (var w in ws) Object.DestroyImmediate(w.root.gameObject);
    }
}
#endif
