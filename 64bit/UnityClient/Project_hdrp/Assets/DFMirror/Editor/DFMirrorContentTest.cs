// Wave C/D headless verification (2026-10-26): newly converted content (NPCs, dragons, dire_zombie, crouch alias, ships +
// sails, player house, clan-city building, siege / portal props, lightning weapon) and the Darkfall shader families
// (alpha-test monsters, ghost / elemental translucency, metal shine). Fake writer on the PRIVATE test mapping.
// Batch: Unity.exe -batchmode -quit -projectPath ...\Project -executeMethod DFMirrorContentTest.ImportAndTest -logFile ...
//   (ImportAll + ImportParts + TestParts (gear captures p01..p07) + Test below), or -executeMethod DFMirrorContentTest.Test.
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorContentTest
{
    static string ShotDir => DFPaths.Screenshots;

    public static void PartsAndTest() { DFCharacterImport.ImportParts(); Test(); }

    public static void ImportAndTest()
    {
        DFCharacterImport.ImportAll();
        DFCharacterImport.ImportParts();
        DFCharacterImport.TestParts();
        Test();
    }

    static MirrorFakeWriter.FakeCharacter Item(string meshKey, double x, double z, float yaw, double y = double.NaN)
    {
        var fc = new MirrorFakeWriter.FakeCharacter { model = "item_" + Path.GetFileNameWithoutExtension(meshKey), kind = 6, x = x, z = z, y = y, yawDegrees = yaw,
                                                      refPos = new float[0], refRot = new float[0], boneNames = new string[0] };
        fc.parts.Add(new MirrorPartState { meshName = "mesh/" + meshKey, partIndex = 0, attachBone = -1, materialCount = 1, flags = MirrorProtocol.PartVisible,
                                           qw = 1, sx = 1 / 0.0254f, sy = 1 / 0.0254f, sz = 1 / 0.0254f });
        return fc;
    }

    [MenuItem("Darkfall/Mirror/Test converted content (screenshots)")]
    public static void Test()
    {
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        MirrorCharacterLibrary.Reload(); MirrorPartLibrary.Reload();
        var lib = AssetDatabase.LoadAssetAtPath<MirrorCharacterLibrary>("Assets/DFMirror/Resources/DFMirrorCharacters.asset");
        var byName = new Dictionary<string, GameObject>();
        for (int i = 0; i < lib.names.Length; i++) byName[lib.names[i]] = lib.PrefabAt(i);
        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        reader.mappingName = DFMirrorTools.TestMapping;
        env.Init();
        int fails = 0;
        using (var w = new MirrorFakeWriter(DFMirrorTools.TestMapping))
        {
            w.GroundY = DFMirrorTools.TerrainY;
            w.orbitSeconds = 1e9;
            w.centerX = 3060.8; w.centerZ = -1583.1; w.centerY = DFMirrorTools.TerrainY(w.centerX, w.centerZ);
            MirrorFakeWriter.FakeCharacter Char(string model, string prefab, double x, double z, float yaw)
            {
                if (!byName.TryGetValue(prefab, out var p)) { Debug.LogError($"[DFMirror] CONTENTTEST no prefab {prefab}"); fails++; return null; }
                var fc = DFCharacterImport.Fake(p, x, z, yaw, false, 3);
                fc.model = model; // e.g. hum_m_crouch / npc_hum_m_guard -> library alias
                return fc;
            }
            void Row(string[] models, double spacing, float yaw)
            {
                w.characters.Clear();
                for (int i = 0; i < models.Length; i++)
                {
                    var fc = Char(models[i], MirrorCharacterLibrary.Find(models[i]) ? MirrorCharacterLibrary.Find(models[i]).name : models[i],
                                  w.centerX + (i - (models.Length - 1) / 2.0) * spacing, w.centerZ, yaw);
                    if (fc != null) w.characters.Add(fc);
                }
            }
            void Items(params (string key, double dx, double dz, float yaw)[] list)
            {
                w.characters.Clear();
                foreach (var it in list) w.characters.Add(Item(it.key, w.centerX + it.dx, w.centerZ + it.dz, it.yaw));
            }
            var shots = new List<(string name, Action setup, double r, double h, double look, double t)>
            {
                ("cd01_ckey_monsters", () => Row(new[] { "beastman", "akathar", "badger_01", "baradron", "sadayel_chief" }, 2.4, 20), 8, 1.8, 1.1, 0),
                ("cd02_translucent", () => Row(new[] { "ghost", "elfwraith", "fire_elemental", "air_elemental", "ice_elemental" }, 2.6, 0), 9, 2.0, 1.3, 0),
                ("cd02b_lightning_weapons", () => { Items(("waw_sithras_lightning_01.sfm", -0.5, 0, 90), ("waw_bow_elemental_lightning_01.sfm", 0.6, 0, 90)); foreach (var c in w.characters) c.y = w.centerY + 1.3; }, 2.6, 1.6, 1.3, 0),
                ("cd03_ship", () => Items(("all_boat_playercontrolled_01.sfm", -9, 0, 70), ("all_boat_playercontrolled_01_sails.sfm", -9, 0, 70),
                                          ("all_boat_playercontrolled_medium_warship_01.sfm", 25, 15, 70), ("all_boat_playercontrolled_medium_warship_01_sails.sfm", 25, 15, 70)), 75, 18, 8, 0),
                ("cd04_player_house", () => Items(("playerhouse_base_01.sfm", 0, 0, 20), ("playerhouse_house_01.sfm", 0, 0, 20)), 22, 8, 4, 0),
                ("cd05_clan_city", () => Items(("clan_building_alfar_wall_tower_01_a.sfm", 0, 0, 0)), 30, 10, 7, 0),
                ("cd06_siege_portal", () => Items(("funhulk_01_body.sfm", -7, 0, 30), ("all_portal_stone_01.sfm", 7, 0, 0)), 24, 6, 3, 0),
                ("cd07_dragons", () => Row(new[] { "dire_zombie", "fire_dragon", "dragon_ice" }, 14, 60), 40, 12, 6, 0),
                ("cd07b_dire_zombie_ghost", () => Row(new[] { "dire_zombie", "zombie_01", "ghost" }, 1.6, 15), 4.5, 1.6, 1.0, 0),
                ("cd08_npcs_alias", () => Row(new[] { "npc_human_normal_m_01", "npc_alfar_f_normal_01", "npc_ork_m_trader_01", "npc_hum_m_guard", "hum_m_crouch", "npc_mahirim_f_trader_01" }, 1.4, 0), 8, 1.7, 1.0, 0),
            };
            foreach (var s in shots)
            {
                s.setup();
                w.radius = s.r; w.height = s.h; w.lookHeight = s.look;
                w.WriteFrame(s.t, 11f, 0, 0, 0, -1, 0);
                if (!reader.Poll(true)) { Debug.LogError("[DFMirror] CONTENTTEST no frame for " + s.name); fails++; continue; }
                cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader);
                DFMirrorTools.Render(cam.GetComponent<Camera>(), Path.Combine(ShotDir, $"mirror_{s.name}.png"), out _, out _);
                var rootGo = GameObject.Find("Mirror Actors");
                var lines = new List<string>(); int expected = w.characters.Count, drawn = 0;
                foreach (Transform a in rootGo.transform)
                {
                    if (!a.gameObject.activeSelf) continue;
                    var drv = a.GetComponent<MirrorSkeletonDriver>(); var ps = a.GetComponent<MirrorPartSet>();
                    var rends = a.GetComponentsInChildren<Renderer>().Where(r => r.enabled).ToArray();
                    bool real = drv || (ps && ps.PartsShown > 0);
                    if (!real) { lines.Add($"{a.name}: PLACEHOLDER FAIL"); fails++; continue; }
                    drawn++;
                    var b = rends.Length > 0 ? rends[0].bounds : new Bounds(a.position, Vector3.zero);
                    foreach (var r in rends) b.Encapsulate(r.bounds);
                    var styles = rends.SelectMany(r => r.sharedMaterials).Where(m => m).Select(m =>
                        m.shader.name == "DFMirror/ActorFx" ? "fx" + m.GetFloat("_Mode") : m.shader.name == "DFMirror/MeshSfx" ? "sfx"
                        : m.IsKeywordEnabled("_ALPHATEST_ON") ? $"cut{m.GetFloat("_Cutoff"):0.##}" + (m.GetFloat("_Cull") == 0 ? "x2" : "")
                        : m.IsKeywordEnabled("_SMOOTHNESS_TEXTURE_ALBEDO_CHANNEL_A") ? "metal" : m.IsKeywordEnabled("_EMISSION") ? "glow" : "lit")
                        .GroupBy(x => x).Select(g => $"{g.Key}x{g.Count()}");
                    lines.Add($"{(drv ? drv.model : a.name)}: size {b.size.x:F1}x{b.size.y:F1}x{b.size.z:F1} [{string.Join(",", styles)}]");
                }
                if (drawn != expected) { fails++; lines.Add($"drawn {drawn}/{expected} FAIL"); }
                Debug.Log($"[DFMirror] CONTENTTEST {s.name}: " + string.Join(" | ", lines));
            }
        }
        actors.Clear();
        Debug.Log($"[DFMirror] CONTENTTEST done, {fails} failures");
    }
}
