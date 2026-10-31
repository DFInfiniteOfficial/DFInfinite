// Round 2 (chars, 2026-10-26) headless visual checks, fake writer on the PRIVATE test mapping (DFMirrorTools.TestMapping):
//   r2c00_lazy_swap        lazy libraries: first frames draw capsules while the models "load" (MirrorLazyAsset.DebugDelayPolls),
//                          then the real models replace them (MirrorActors re-acquires; MirrorPartSet waits for its parts)
//   r2c01_ship_*           player ships (kind 5, hull + sails as parts) seen from outside
//   r2c02_clan_city        clan-city keep / walls / tower / house
//   r2c03_player_house     player house base + house
//   r2c04_mount_<mount>    a rider (kind 1, char_horse_idle) on each of the 5 mount definitions (kind 4, mount_idle), real
//                          animation frames from Tools\out\mount_poses.json (convert_actors.py --mount-poses)
//   r2c05_former_grey_npcs the 10 legacy NPC defs that had only texture_of_doom placeholders + NPC outfit texture overrides
//   r2c06_dire_zombie      close-up next to zombie_01
//   r2c07_crowd30          30 mixed races in banded / plate outfits
// Screenshots: 64bit\UnityClient\Screenshots\round2_chars. Batch:
//   Unity.exe -batchmode -quit -projectPath ...\Project_chars -executeMethod DFMirrorCharsTest.ImportAndTest -logFile ...
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorCharsTest
{
    static string ShotDir => DFPaths.Combine(DFPaths.Screenshots, "round2_chars");
    static string MountPoses => DFPaths.Combine(DFPaths.ToolsOut, "mount_poses.json");
    const double SeaLevel = 214.84;

#pragma warning disable 0649
    [Serializable] class MountScene { public string mount, rider, frame; public float[] mountFlat, riderFlat, riderPos, riderRot; }
    [Serializable] class MountScenes { public MountScene[] scenes; }
#pragma warning restore 0649

    public static void ImportAndTest() { DFCharacterImport.ImportAll(); DFCharacterImport.ImportParts(); Test(); }

    static MirrorFakeWriter.FakeCharacter Char(string model, uint kind, double x, double z, float yaw)
    {
        var p = MirrorCharacterLibrary.FindNow(model);
        if (!p) { Debug.LogError($"[DFMirror] R2CHARS no prefab for {model}"); return null; }
        var fc = DFCharacterImport.Fake(p, x, z, yaw, false, kind);
        fc.model = model;
        return fc;
    }

    static MirrorPartState Rigid(string meshKey, ulong source = 0)
    {
        const float inch = 1 / 0.0254f;
        return new MirrorPartState { meshName = "mesh/" + meshKey, partIndex = 0, attachBone = -1, materialCount = 1, sourceObjectId = source,
            flags = MirrorProtocol.PartVisible | (source != 0 ? MirrorProtocol.PartAttachedObject : 0), qw = 1, sx = inch, sy = inch, sz = inch };
    }

    static MirrorFakeWriter.FakeCharacter Object(string name, uint kind, double x, double y, double z, float yaw, params string[] meshes)
    {
        var fc = new MirrorFakeWriter.FakeCharacter { model = name, kind = kind, x = x, z = z, y = y, yawDegrees = yaw, refPos = new float[0], refRot = new float[0], boneNames = new string[0] };
        for (int i = 0; i < meshes.Length; i++) fc.parts.Add(Rigid(meshes[i], i == 0 ? 0 : 900000 + (ulong)(name.GetHashCode() & 0xffff) * 16 + (ulong)i));
        return fc;
    }

    static Quaternion Yaw(float deg) => Quaternion.Euler(0, deg, 0);

    [MenuItem("Darkfall/Mirror/Round 2 chars visual checks")]
    public static void Test()
    {
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        MirrorCharacterLibrary.Reload(); MirrorPartLibrary.Reload();
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        reader.mappingName = DFMirrorTools.TestMapping;
        env.Init();
        var mounts = File.Exists(MountPoses) ? JsonUtility.FromJson<MountScenes>(File.ReadAllText(MountPoses)).scenes : new MountScene[0];
        string[] races = { "hum_m", "hum_f", "alfar_m", "alfar_f", "mirdain_m", "mirdain_f", "mahirim_m", "mahirim_f", "ork_m", "ork_f", "dwarf_m", "dwarf_f" };
        int fails = 0;
        using (var w = new MirrorFakeWriter(DFMirrorTools.TestMapping))
        {
            w.GroundY = DFMirrorTools.TerrainY;
            w.orbitSeconds = 1e9;   // camera at centre + (0, h, -r), looking +Z
            double vx = 3060.8, vz = -1583.1;   // the village test spot (open grass) of the earlier captures
            void Center(double x, double z) { w.centerX = x; w.centerZ = z; w.centerY = DFMirrorTools.TerrainY(x, z); }
            // open water for the ships: nearest point within 1.5 km whose terrain is 4 m below sea level
            double sx = double.NaN, sz = double.NaN;
            for (int r = 0; r <= 1500 && double.IsNaN(sx); r += 25)
                for (int a = 0; a < 360 && double.IsNaN(sx); a += 10)
                {
                    double x = vx + r * Math.Sin(a * Math.PI / 180), z = vz + r * Math.Cos(a * Math.PI / 180);
                    bool deep = true;
                    for (int k = -2; k <= 2 && deep; k++) for (int m = -2; m <= 2 && deep; m++) deep = DFMirrorTools.TerrainY(x + k * 15, z + m * 15) < SeaLevel - 4;
                    if (deep) { sx = x; sz = z; }
                }
            Debug.Log(double.IsNaN(sx) ? "[DFMirror] R2CHARS no open water near the test spot - ships drawn on land" : $"[DFMirror] R2CHARS ships at open water ({sx:F0}, {sz:F0})");
            if (double.IsNaN(sx)) { sx = vx + 40; sz = vz; }

            var shots = new List<(string name, Action setup, double r, double h, double look, int frames)>();
            // 0. lazy swap (models pending for a few polls, then real)
            shots.Add(("r2c00a_lazy_pending", () =>
            {
                Center(vx, vz); actors.Clear();
                w.characters.Clear();
                foreach (var (m, i) in new[] { "hum_m", "ork_f", "horse", "goblin_fighter" }.Select((m, i) => (m, i)))
                {
                    var fc = Char(m, m == "horse" ? 4u : 2u, vx + (i - 1.5) * 1.6, vz, 0);
                    if (fc != null && (m == "hum_m" || m == "ork_f")) fc.parts.AddRange(DFCharacterImport.OutfitPartsFor(m, "banded", 71000 + (ulong)i * 100));
                    if (fc != null) w.characters.Add(fc);
                }
                // fakes built (FindNow); now forget every loaded model so the reader side meets them as 'still loading'
                MirrorCharacterLibrary.Reload(); MirrorPartLibrary.Reload(); MirrorLazyAsset.DebugDelayPolls = 6;
            }, 6, 1.6, 1.0, 1));
            shots.Add(("r2c00b_lazy_ready", () => { }, 6, 1.6, 1.0, 12));
            // 1. ships
            shots.Add(("r2c01a_ship_cog", () =>
            {
                MirrorLazyAsset.DebugDelayPolls = 0; Center(sx, sz); w.centerY = SeaLevel;
                w.characters.Clear();
                w.characters.Add(Object("xml/prop/all/boats_playercontrolled/all_boat_playercontrolled_01.xml", 5, sx, SeaLevel, sz, 60,
                    "all_boat_playercontrolled_01.sfm", "all_boat_playercontrolled_01_sails.sfm", "all_boat_playercontrolled_01_water_sides.sfm", "all_boat_playercontrolled_01_water_back.sfm"));
            }, 32, 7, 4, 1));
            shots.Add(("r2c01b_ship_warship", () =>
            {
                w.characters.Clear();
                w.characters.Add(Object("xml/prop/all/boats_playercontrolled/all_boat_playercontrolled_medium_warship_01.xml", 5, sx, SeaLevel, sz, 70,
                    "all_boat_playercontrolled_medium_warship_01.sfm", "all_boat_playercontrolled_medium_warship_01_sails.sfm"));
            }, 70, 14, 9, 1));
            // 2. clan city, 3. player house (village spot)
            shots.Add(("r2c02_clan_city", () =>
            {
                Center(vx, vz); w.characters.Clear();
                double gy = DFMirrorTools.TerrainY(vx, vz);
                w.characters.Add(Object("xml/building/all/clan_cities/clan_building_human_clan_keep_01.xml", 6, vx, gy, vz + 18, 180, "clan_building_human_clan_keep_01.sfm"));
                w.characters.Add(Object("xml/building/all/clan_cities/clan_building_human_house_01.xml", 6, vx - 22, DFMirrorTools.TerrainY(vx - 22, vz + 4), vz + 4, 90, "clan_building_human_house_01.sfm"));
                w.characters.Add(Object("xml/building/all/clan_cities/clan_building_human_wall_01_a.xml", 6, vx + 20, DFMirrorTools.TerrainY(vx + 20, vz + 2), vz + 2, 0, "clan_building_human_wall_01_a.sfm"));
            }, 55, 14, 9, 1));
            shots.Add(("r2c03_player_house", () =>
            {
                w.characters.Clear();
                double gy = DFMirrorTools.TerrainY(vx, vz);
                w.characters.Add(Object("xml/building/all/player_housing/playerhouse_base_03.xml", 6, vx, gy, vz, 200, "playerhouse_base_03.sfm", "playerhouse_house_03.sfm"));
            }, 24, 7, 3, 1));
            // 4. rider on each mount (side view: mount yaw 90)
            foreach (var ms in mounts)
            {
                var m0 = ms;
                shots.Add(($"r2c04_mount_{m0.mount}", () =>
                {
                    Center(vx, vz); w.characters.Clear();
                    float yaw = 90; var q = Yaw(yaw);
                    double gy = DFMirrorTools.TerrainY(vx, vz);
                    var mount = Char(m0.mount, 4, vx, vz, yaw);
                    var rider = Char(m0.rider, 1, vx, vz, yaw);
                    if (mount == null || rider == null) { fails++; return; }
                    int nm = m0.mountFlat.Length / 7, nr = m0.riderFlat.Length / 7;
                    if (nm * 3 != mount.refPos.Length || nr * 3 != rider.refPos.Length) { Debug.LogError($"[DFMirror] R2CHARS {m0.mount}: pose bone count mismatch"); fails++; }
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
                    rider.parts.AddRange(DFCharacterImport.OutfitPartsFor(m0.rider, "banded", 72000));
                    w.characters.Add(mount); w.characters.Add(rider);
                }, m0.mount == "shulgan_drake" ? 6.5 : 5.2, 1.8, 1.4, 1));
            }
            // 5. the ten former grey NPCs + an alfar shopkeeper / blacksmith (NPC outfit texture overrides)
            shots.Add(("r2c05_former_grey_npcs", () =>
            {
                Center(vx, vz); w.characters.Clear();
                var npcs = new[] { "npc_hum_m_normal_01", "npc_hum_m_big_01", "npc_hum_m_elder_01", "npc_hum_f_normal_01", "npc_hum_f_large_01", "npc_ork_m_trader_01",
                                   "npc_ork_m_elder_01", "npc_ork_f_trader_01", "npc_mir_f_trader_01", "npc_dwf_m_elder_01", "npc_alfar_m_normal_01", "npc_alfar_m_normal_01" };
                for (int i = 0; i < npcs.Length; i++)
                {
                    var fc = Char(npcs[i], 3, vx + (i - (npcs.Length - 1) / 2.0) * 1.05, vz, 0);
                    if (fc == null) { fails++; continue; }
                    if (i >= 10)
                    {
                        var p = new MirrorPartState { meshName = "mesh/sfa/npc_alfar_m_normal_01.sfam", partIndex = 0, attachBone = -1, materialCount = 2, qw = 1, sx = 1, sy = 1, sz = 1,
                                                      flags = MirrorProtocol.PartVisible | MirrorProtocol.PartSkinned, shaderName = "shaderanimckey.xml" };
                        p.AddTexture(0, i == 10 ? "dds\\npc_alfar_m_normal_shopkeeper_02.dds" : "dds\\npc_alfar_m_normal_blacksmith_01.dds");
                        fc.parts.Add(p);
                    }
                    w.characters.Add(fc);
                }
            }, 8.5, 1.5, 1.0, 1));
            // 6. dire_zombie
            shots.Add(("r2c06_dire_zombie", () =>
            {
                w.characters.Clear();
                foreach (var (m, dx) in new[] { ("dire_zombie", -0.7), ("zombie_01", 0.7) }) { var fc = Char(m, 3, vx + dx, vz, 0); if (fc != null) w.characters.Add(fc); }
            }, 3.2, 1.5, 1.05, 1));
            // 7. crowd of 30 mixed races in armour
            shots.Add(("r2c07_crowd30", () =>
            {
                w.characters.Clear();
                for (int i = 0; i < 30; i++)
                {
                    string m = races[(i * 5) % races.Length];
                    var fc = Char(m, 2, vx + (i % 6 - 2.5) * 1.5, vz + (i / 6) * 1.6 - 1, (i * 47) % 360 - 180);
                    if (fc == null) continue;
                    fc.parts.AddRange(DFCharacterImport.OutfitPartsFor(m, i % 2 == 0 ? "banded" : "plate", 80000 + (ulong)i * 100));
                    w.characters.Add(fc);
                }
            }, 11, 3.2, 1.0, 1));

            foreach (var s in shots)
            {
                s.setup();
                w.radius = s.r; w.height = s.h; w.lookHeight = s.look;
                for (int f = 0; f < s.frames; f++)
                {
                    w.WriteFrame(f * 0.001, 11f, 0, 0, 0, -1, 0);
                    if (!reader.Poll(true)) { Debug.LogError("[DFMirror] R2CHARS no frame for " + s.name); fails++; break; }
                    cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader);
                }
                DFMirrorTools.Render(cam.GetComponent<Camera>(), Path.Combine(ShotDir, $"mirror_{s.name}.png"), out _, out _);
                var rootGo = GameObject.Find("Mirror Actors");
                var lines = new List<string>(); int real = 0, placeholder = 0, grey = 0;
                foreach (Transform a in rootGo.transform)
                {
                    if (!a.gameObject.activeSelf) continue;
                    var drv = a.GetComponent<MirrorSkeletonDriver>(); var ps = a.GetComponent<MirrorPartSet>();
                    var rends = a.GetComponentsInChildren<Renderer>().Where(r => r.enabled).ToArray();
                    bool isReal = drv || (ps && ps.PartsShown > 0);
                    if (!isReal) { placeholder++; lines.Add($"{a.name}: PLACEHOLDER"); continue; }
                    real++;
                    int g = rends.SelectMany(r => r.sharedMaterials).Count(m => m && (m.name == "DFMirror fallback grey" || (m.HasProperty("_BaseMap") && !m.GetTexture("_BaseMap") && m.shader.name == MirrorPartLibrary.LitShader)));
                    grey += g;
                    var b = rends.Length > 0 ? rends[0].bounds : new Bounds(a.position, Vector3.zero);
                    foreach (var r in rends) b.Encapsulate(r.bounds);
                    lines.Add($"{(drv ? drv.model : a.name.Split(' ').Last())}: size {b.size.x:F1}x{b.size.y:F1}x{b.size.z:F1} bottom {b.min.y - a.position.y:+0.00;-0.00} parts {(ps ? ps.PartsShown : 0)}{(ps && ps.BaseHidden ? " base-hidden" : "")}{(g > 0 ? $" GREY x{g}" : "")}");
                }
                bool expectPlaceholders = s.name == "r2c00a_lazy_pending";
                bool ok = expectPlaceholders ? placeholder > 0 && real == 0 : placeholder == 0 && grey == 0;
                if (!ok) fails++;
                Debug.Log($"[DFMirror] R2CHARS {s.name}: real {real}, placeholders {placeholder}, grey materials {grey}{(ok ? "" : " FAIL")} | " + string.Join(" | ", lines));
            }
        }
        MirrorLazyAsset.DebugDelayPolls = 0;
        actors.Clear();
        Debug.Log($"[DFMirror] R2CHARS done, {fails} failures; libraries: {MirrorCharacterLibrary.LoadedModels} models, {MirrorPartLibrary.LoadedParts} parts, {MirrorPartLibrary.LoadedTextures} textures loaded");
    }
}
