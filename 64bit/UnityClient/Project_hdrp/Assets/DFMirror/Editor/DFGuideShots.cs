// Player-guide captures (2026-11-01, 64bit\Guide): actors in the real HDRP world look. Batch, PRIVATE mapping only:
//   Unity.exe -batchmode -projectPath ...\Project_hdrp -executeMethod DFGuideShots.Run -dfMirrorName Local\DF64UnityMirror_v1_guide_<n>
//       -dfGuideOut <dir> [-dfGuideOnly name1,name2]      (no -quit: the shots run in play mode, the editor exits when done)
// DFMirror_World enters play mode with the whole rig (sky, Crest, weather, effects); this script publishes fake client frames
// (fixed camera at centre + (0, h, -r) looking +Z, a set of actors) on the private mapping, waits for the world to stream in,
// lets it settle, then renders Camera.main at 1600x900 with the Ultra graphics settings -> <dir>\<name>.png.
#if DF_HDRP
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

[InitializeOnLoad]
public static class DFGuideShots
{
    const string Flag = "DFGuideShots.run";
    const double SeaLevel = 214.84;
    static DFGuideShots()
    {
        EditorApplication.playModeStateChanged += st =>
        {
            if (st == PlayModeStateChange.EnteredPlayMode && SessionState.GetBool(Flag, false)) Begin();
        };
    }

    public static void Run()
    {
        var name = MirrorArgs.Get("-dfMirrorName");
        if (string.IsNullOrEmpty(name) || name == MirrorProtocol.MappingName)
        { Debug.LogError("[DFGuide] needs a private -dfMirrorName"); EditorApplication.Exit(2); return; }
        EditorSceneManager.OpenScene(DFMirrorWorld.MirrorWorldScene, OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        SessionState.SetBool(Flag, true);
        EditorApplication.EnterPlaymode();
    }

    class Shot
    {
        public string name; public double x, z, r, h, look, t; public float hours = 15f, cloud = 0.15f, fov = 50f; public double absY = double.NaN;
        public Action<MirrorFakeWriter, Shot> setup;
    }

    static MirrorFakeWriter writer; static List<Shot> shots; static int idx; static string outDir;
    static double phaseStart; static int phase; static double tAnim;

    static double Now => EditorApplication.timeSinceStartup;

    static void Begin()
    {
        outDir = MirrorArgs.Get("-dfGuideOut") ?? DFPaths.Combine(DFPaths.Screenshots, "guide");
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(MirrorArgs.Get("-dfMirrorName")) { fov = 50, near = 0.2f, far = 4000, orbitSeconds = 1e9, livePlanets = 1, minorVersion = 7 };
        writer.GroundY = (x, z) => { var g = Ground(x, z); return double.IsNaN(g) ? 226 : g; };
        shots = Build();
        var only = MirrorArgs.Get("-dfGuideOnly");
        if (!string.IsNullOrEmpty(only)) { var set = new HashSet<string>(only.Split(',')); shots = shots.Where(s => set.Contains(s.name)).ToList(); }
        idx = 0; phase = 0; phaseStart = Now;
        EditorApplication.update += Tick;
        Debug.Log($"[DFGuide] begin, {shots.Count} shots -> {outDir}");
    }

    static double Ground(double x, double z)
    {
        var p = MirrorOrigin.ToUnity(x, 0, z);
        var sh = MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift.y : 0;
        foreach (var t in Terrain.activeTerrains)
        {
            var tp = t.transform.position; var size = t.terrainData.size;
            if (p.x >= tp.x && p.x <= tp.x + size.x && p.z >= tp.z && p.z <= tp.z + size.z) return t.SampleHeight(new Vector3(p.x, 0, p.z)) + tp.y + sh;
        }
        return double.NaN;
    }

    // ---- actors
    static MirrorFakeWriter.FakeCharacter Char(string model, uint kind, double x, double z, float yaw, bool animate = false)
    {
        var p = MirrorCharacterLibrary.FindNow(model);
        if (!p) { Debug.LogError("[DFGuide] no prefab " + model); return null; }
        var fc = DFCharacterImport.Fake(p, x, z, yaw, animate, kind);
        fc.model = model;
        return fc;
    }

    static MirrorFakeWriter.FakeCharacter Item(string meshKey, double x, double z, float yaw, double y = double.NaN, ulong id = 0)
    {
        var fc = new MirrorFakeWriter.FakeCharacter { model = "item_" + Path.GetFileNameWithoutExtension(meshKey) + id, kind = 6, x = x, z = z, y = y, yawDegrees = yaw,
                                                      refPos = new float[0], refRot = new float[0], boneNames = new string[0] };
        fc.parts.Add(new MirrorPartState { meshName = "mesh/" + meshKey, partIndex = 0, attachBone = -1, materialCount = 1, flags = MirrorProtocol.PartVisible,
                                           qw = 1, sx = 1 / 0.0254f, sy = 1 / 0.0254f, sz = 1 / 0.0254f });
        return fc;
    }

    static void Ship(MirrorFakeWriter w, string key, double x, double z, float yaw, ulong id)
    {
        w.characters.Add(Item(key + ".sfm", x, z, yaw, SeaLevel, id));
        w.characters.Add(Item(key + "_sails.sfm", x, z, yaw, SeaLevel, id + 1));
    }

#pragma warning disable 0649
    [Serializable] class MountScene { public string mount, rider, frame; public float[] mountFlat, riderFlat, riderPos, riderRot; }
    [Serializable] class MountScenes { public MountScene[] scenes; }
#pragma warning restore 0649

    static List<Shot> Build()
    {
        var l = new List<Shot>();
        double vx = 3060.8, vz = -1583.1;     // open grass near the S18 village (earlier captures)
        string[] males = { "hum_m", "dwarf_m", "alfar_m", "mahirim_m", "mirdain_m", "ork_m" };
        string[] females = { "hum_f", "dwarf_f", "alfar_f", "mahirim_f", "mirdain_f", "ork_f" };
        void Lineup(MirrorFakeWriter w, string[] models, string outfit, bool anim)
        {
            w.characters.Clear();
            for (int i = 0; i < models.Length; i++)
            {
                var fc = Char(models[i], 2, vx - (i - (models.Length - 1) / 2.0) * 1.5, vz, 180, anim);
                if (fc == null) continue;
                if (outfit != null) fc.parts.AddRange(DFCharacterImport.OutfitPartsFor(models[i], outfit, 81000 + (ulong)i * 100));
                w.characters.Add(fc);
            }
        }
        // riders on mounts (real poses from Tools\out\mount_poses.json)
        var mp = DFPaths.Combine(DFPaths.ToolsOut, "mount_poses.json");
        var mounts = File.Exists(mp) ? JsonUtility.FromJson<MountScenes>(File.ReadAllText(mp)).scenes : new MountScene[0];
        foreach (var ms in mounts)
        {
            var m0 = ms;
            l.Add(new Shot { name = "mount_" + m0.mount, x = vx, z = vz, r = m0.mount == "shulgan_drake" ? 6.5 : 5.4, h = 1.6, look = 1.4, setup = (w, s) =>
            {
                w.characters.Clear();
                float yaw = 90; var q = Quaternion.Euler(0, yaw, 0);
                double gy = w.GroundY(vx, vz);
                var mount = Char(m0.mount, 4, vx, vz, yaw); var rider = Char(m0.rider, 1, vx, vz, yaw);
                if (mount == null || rider == null) return;
                void Pose(MirrorFakeWriter.FakeCharacter c, float[] flat)
                {
                    int n = Math.Min(flat.Length / 7, c.refPos.Length / 3);
                    for (int b = 0; b < n; b++) { for (int k = 0; k < 3; k++) c.refPos[3 * b + k] = flat[7 * b + k]; for (int k = 0; k < 4; k++) c.refRot[4 * b + k] = flat[7 * b + 3 + k]; }
                }
                Pose(mount, m0.mountFlat); Pose(rider, m0.riderFlat);
                mount.y = gy;
                var rp = q * new Vector3(m0.riderPos[0], m0.riderPos[1], m0.riderPos[2]);
                var rq = q * new Quaternion(m0.riderRot[0], m0.riderRot[1], m0.riderRot[2], m0.riderRot[3]);
                rider.x = vx + rp.x; rider.y = gy + rp.y; rider.z = vz + rp.z; rider.rotation = new[] { rq.x, rq.y, rq.z, rq.w };
                rider.parts.AddRange(DFCharacterImport.OutfitPartsFor(m0.rider, "plate", 72000));
                w.characters.Add(mount); w.characters.Add(rider);
            }});
        }
        void Row(MirrorFakeWriter w, string[] models, double spacing, float yaw)
        {
            w.characters.Clear();
            for (int i = 0; i < models.Length; i++) { var fc = Char(models[i], 3, vx + (i - (models.Length - 1) / 2.0) * spacing, vz, yaw); if (fc != null) w.characters.Add(fc); }
        }
        l.Add(new Shot { name = "dragons", x = vx, z = vz, r = 30, h = 5, look = 5, setup = (w, s) => Row(w, new[] { "fire_dragon", "dragon_ice" }, 15, 40) });
        l.Add(new Shot { name = "monsters_a", x = vx, z = vz, r = 9, h = 1.8, look = 1.2, setup = (w, s) => Row(w, new[] { "beastman", "akathar", "baradron", "sadayel_chief", "dire_zombie" }, 2.4, 15) });
        l.Add(new Shot { name = "monsters_b", x = vx, z = vz, r = 10, h = 2.0, look = 1.4, setup = (w, s) => Row(w, new[] { "ghost", "fire_elemental", "air_elemental", "ice_elemental", "zombie_01" }, 2.6, 0) });
        // ships off the Shoal coast (water ~8 m deep there)
        double sx = -2400, sz = -7150;
        l.Add(new Shot { name = "ships_fleet", x = sx, z = sz, r = 95, h = 14, look = 6, absY = SeaLevel, setup = (w, s) =>
        {
            w.characters.Clear();
            Ship(w, "all_boat_playercontrolled_medium_warship_03", sx - 30, sz + 10, 70, 501);
            Ship(w, "all_boat_playercontrolled_medium_junk_01", sx + 28, sz - 5, 100, 511);
            Ship(w, "all_boat_playercontrolled_01", sx + 5, sz - 30, 60, 521);
        }});
        l.Add(new Shot { name = "ship_warship", x = sx, z = sz, r = 60, h = 10, look = 8, absY = SeaLevel, setup = (w, s) =>
        { w.characters.Clear(); Ship(w, "all_boat_playercontrolled_medium_warship_01", sx, sz, 70, 531); }});
        // a clan-city corner and a player house
        l.Add(new Shot { name = "clan_city", x = vx, z = vz, r = 55, h = 12, look = 9, setup = (w, s) =>
        {
            w.characters.Clear();
            w.characters.Add(Item("clan_building_human_clan_keep_01.sfm", vx, vz + 18, 180, double.NaN, 601));
            w.characters.Add(Item("clan_building_human_house_01.sfm", vx - 24, vz + 4, 90, double.NaN, 602));
            w.characters.Add(Item("clan_building_human_wall_01_a.sfm", vx + 20, vz + 2, 0, double.NaN, 603));
        }});
        l.Add(new Shot { name = "player_house", x = vx, z = vz, r = 24, h = 6, look = 3, setup = (w, s) =>
        {
            w.characters.Clear();
            w.characters.Add(Item("playerhouse_base_03.sfm", vx, vz, 200, double.NaN, 701));
            w.characters.Add(Item("playerhouse_house_03.sfm", vx, vz, 200, double.NaN, 702));
        }});
        void PosedLineup(MirrorFakeWriter w, string[] models, string outfit, Vector3 axis, float ls, float rs, float deg)
        {
            Lineup(w, models, outfit, false);
            foreach (var c in w.characters)
            {
                if (c.boneNames == null) continue;
                if (c == w.characters[0]) Debug.Log("[DFGuide] bones " + c.model + ": " + string.Join(",", c.boneNames));
                for (int b = 0; b < c.boneNames.Length; b++)
                {
                    var bn = c.boneNames[b];
                    bool left = bn.EndsWith("LArm1"), right = bn.EndsWith("RArm1");
                    if (!left && !right) continue;
                    var q = new Quaternion(c.refRot[4 * b], c.refRot[4 * b + 1], c.refRot[4 * b + 2], c.refRot[4 * b + 3]);
                    q = q * Quaternion.AngleAxis(deg * (left ? ls : rs), axis);
                    c.refRot[4 * b] = q.x; c.refRot[4 * b + 1] = q.y; c.refRot[4 * b + 2] = q.z; c.refRot[4 * b + 3] = q.w;
                }
            }
        }
        var axes = new[] { ("x", Vector3.right), ("y", Vector3.up), ("z", Vector3.forward) };
        string[] mixA = { "hum_m", "dwarf_f", "alfar_m", "mahirim_f", "mirdain_m", "ork_f" };
        string[] mixB = { "hum_f", "dwarf_m", "alfar_f", "mahirim_m", "mirdain_f", "ork_m" };
        foreach (var (an, av) in axes)
            foreach (var (sn, ls, rs) in new[] { ("pm", 1f, -1f), ("pp", 1f, 1f) })
            {
                var av0 = av; float ls0 = ls, rs0 = rs;
                l.Add(new Shot { name = "racesA_" + an + sn, x = vx, z = vz, r = 7.5, h = 2.3, look = 0.9, hours = 14f, t = 5e8,
                                 setup = (w, s) => PosedLineup(w, mixA, "plate", av0, ls0, rs0, 70f) });
                l.Add(new Shot { name = "racesB_" + an + sn, x = vx, z = vz, r = 7.5, h = 2.3, look = 0.9, hours = 14f, t = 5e8,
                                 setup = (w, s) => PosedLineup(w, mixB, "banded", av0, ls0, rs0, 70f) });
            }
        return l;
    }

    static void Tick()
    {
        try
        {
            if (idx >= shots.Count) { Finish(0); return; }
            var s = shots[idx];
            tAnim += 1.0 / 60;
            var ws = MirrorWorldStreamer.Instance;
            if (phase == 0)
            {
                writer.centerX = s.x; writer.centerZ = s.z; writer.radius = s.r; writer.height = s.h; writer.lookHeight = s.look; writer.fov = s.fov;
                var g = Ground(s.x, s.z);
                writer.centerY = !double.IsNaN(s.absY) ? s.absY : double.IsNaN(g) ? 230 : g;
                s.setup(writer, s);
                phase = 1; phaseStart = Now;
                Debug.Log($"[DFGuide] {s.name}: {writer.characters.Count} actors");
            }
            writer.WriteFrame(s.t, s.hours, 0, 0, 0, s.cloud, 0);
            double el = Now - phaseStart;
            if (phase == 1)
            {
                bool ready = ws && ws.Ready && ws.CoverAlpha <= 0 && ws.PendingCount == 0;
                if (el > 4 && double.IsNaN(s.absY))
                {   // ground known now: re-centre on the real terrain (actors use GroundY)
                    var g = Ground(s.x, s.z); if (!double.IsNaN(g) && Math.Abs(g - writer.centerY) > 0.5) { writer.centerY = g; s.setup(writer, s); }
                }
                if ((ready && el > 8) || el > 120) { phase = 2; phaseStart = Now; ApplyUltra(); }
            }
            else if (phase == 2 && el > (idx == 0 ? 25 : 10))
            {
                Render(Camera.main, Path.Combine(outDir, s.name + ".png"));
                Debug.Log($"[DFGuide] SHOT {s.name} written");
                idx++; phase = 0;
            }
        }
        catch (Exception e) { Debug.LogException(e); idx++; phase = 0; }
    }

    static bool ultraDone;
    static void ApplyUltra()
    {
        if (ultraDone) return; ultraDone = true;
        var text = "hdrp_preset = ultra\nshadow_quality = ultra\nshadow_distance = 875\nvolumetric_fog = 1\nvolumetric_quality = high\nvolumetric_clouds = 1\n" +
                   "cloud_quality = quality\nssr = 1\nssao = 1\ncontact_shadows = 1\nview_distance = 200\ndetail_distance = 150\nvegetation_density = 30\n" +
                   "lod_bias = 4.0\neffects_intensity = 120\nground_weather_layer = 1\nfootprints = 1\ngod_rays = 1\nmotion_blur = 0\ndepth_of_field = 0\n" +
                   "upscaler = taau\nupscaler_quality = quality\nrender_scale = 100\naa = smaa";
        MirrorGraphics.Apply(MirrorGraphics.Parse(text));
    }

    static void Render(Camera cam, string file)
    {
        if (!cam) { Debug.LogError("[DFGuide] no camera"); return; }
        int w = 1600, h = 900;
        var rt = new RenderTexture(w, h, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1 };
        var prev = cam.targetTexture; cam.targetTexture = rt;
        for (int k = 0; k < 30; k++) cam.Render();
        RenderTexture.active = rt;
        var tex = new Texture2D(w, h, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, w, h), 0, 0); tex.Apply();
        File.WriteAllBytes(file, tex.EncodeToPNG());
        cam.targetTexture = prev; RenderTexture.active = null; UnityEngine.Object.DestroyImmediate(rt); UnityEngine.Object.DestroyImmediate(tex);
    }

    static void Finish(int code)
    {
        EditorApplication.update -= Tick; SessionState.EraseBool(Flag);
        writer?.Dispose(); writer = null;
        Debug.Log("[DFGuide] done");
        EditorApplication.Exit(code);
    }
}
#endif
