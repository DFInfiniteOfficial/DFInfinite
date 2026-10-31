// v1.4 first-person camera layer + the "invisible body after first person" bug (owner live test 2026-10-26):
// third person -> first person (hands in the camera layer) -> third person, published with the fake writer exactly like the
// client: the hands actor (hum_m_hands, actor reserved bit0) hangs on the camera; in third person after first person DfAim keeps
// the camera->hands relation active (hands sent invisible and parked 500 m below / behind the camera), which the v1.3 native
// writer reported as header bit1 (first person) - the reader then hid the local body for good.
// Batch: -executeMethod DFMirrorFpTest.Run   (ImportRunBuild = character + parts import, this test, player build;
//        -dfMirrorBuildExe <exe> picks the build output).
using System;
using System.Collections.Generic;
using System.IO;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFMirrorFpTest
{
    static string ShotDir => DFPaths.Screenshots;
    const string LibPath = "Assets/DFMirror/Resources/DFMirrorCharacters.asset";

    public static void ImportRunBuild()
    {
        DFCharacterImport.ImportAll();
        DFCharacterImport.ImportParts();
        int fails = Run();
        if (fails == 0) DFMirrorTools.Build();
        else if (Application.isBatchMode) EditorApplication.Exit(1);
    }

    public static void RunBuild()
    {
        if (Run() == 0) DFMirrorTools.Build();
        else if (Application.isBatchMode) EditorApplication.Exit(1);
    }

    [MenuItem("Darkfall/Mirror/Test first-person layer")]
    public static int Run()
    {
        EditorSceneManager.OpenScene(DFMirrorTools.MirrorScene);
        DFMirrorTools.AsyncShaders(false);
        Directory.CreateDirectory(ShotDir);
        MirrorCharacterLibrary.Reload();
        var lib = AssetDatabase.LoadAssetAtPath<MirrorCharacterLibrary>(LibPath);
        var byName = new Dictionary<string, GameObject>();
        for (int i = 0; i < lib.names.Length; i++) byName[lib.names[i]] = lib.PrefabAt(i);
        int fails = 0;
        void Check(bool ok, string what) { if (!ok) fails++; Debug.Log($"[DFMirror] FPTEST {(ok ? "ok  " : "FAIL")} {what}"); }
        Check(byName.ContainsKey("hum_m") && byName.ContainsKey("hum_m_hands"), "hum_m and hum_m_hands in the character library");
        if (fails > 0) return fails;

        var reader = UnityEngine.Object.FindFirstObjectByType<MirrorReader>();
        var env = reader.GetComponent<MirrorEnvironment>();
        var actors = reader.GetComponent<MirrorActors>();
        var cam = UnityEngine.Object.FindFirstObjectByType<MirrorCamera>();
        // private mapping: never Local\DF64UnityMirror_v1 (a running client owns that one and would overwrite / be overwritten)
        string mapping = @"Local\DF64UnityMirror_v1_fptest_" + System.Diagnostics.Process.GetCurrentProcess().Id;
        reader.mappingName = mapping;
        typeof(MirrorReader).GetMethod("OnEnable", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance).Invoke(reader, null);
        env.Init();
        var camera = cam.GetComponent<Camera>();

        using (var w = new MirrorFakeWriter(mapping))
        {
            w.GroundY = DFMirrorTools.TerrainY;
            w.orbitSeconds = 1e9; // fixed orbit angle 0: camera at centre + (0, h, -r) looking +Z
            w.centerX = 3060.8; w.centerZ = -1583.1; w.centerY = DFMirrorTools.TerrainY(w.centerX, w.centerZ);
            var body = DFCharacterImport.Fake(byName["hum_m"], w.centerX, w.centerZ, 180, false, 1); // local player, facing the 3rd-person camera
            var hands = DFCharacterImport.Fake(byName["hum_m_hands"], 0, 0, 0, false, 3);
            hands.reserved = 1; // first-person camera layer
            hands.parts.Add(new MirrorPartState { sourceObjectId = 0, flags = MirrorProtocol.PartVisible | MirrorProtocol.PartSkinned, attachBone = -1, partIndex = 0,
                qw = 1, sx = 1, sy = 1, sz = 1, materialCount = 1, meshName = "mesh/sfa/hum_m_hands.sfam", shaderName = "shaderanim.xml" });

            // stage: third (no relation yet) / first (hands on the camera, visible) / thirdAfter (relation kept, hands hidden + parked)
            void Stage(string stage, uint minor)
            {
                w.minorVersion = minor;
                w.characters.Clear(); w.characters.Add(body);
                bool first = stage == "first";
                if (first) { w.radius = 0.05; w.height = 1.68; w.lookHeight = 1.55; }
                else { w.radius = 3.2; w.height = 1.9; w.lookHeight = 1.2; }
                w.CameraPose(0, out double cx, out double cy, out double cz, out float qx, out float qy, out float qz, out float qw);
                if (stage != "third")
                {
                    var q = new Quaternion(qx, qy, qz, qw);
                    var p = new Vector3d(cx, cy, cz);
                    if (!first) { var away = q * new Vector3(0, -500, -500); p = new Vector3d(cx + away.x, cy + away.y, cz + away.z); } // DfAim DF_AWAY
                    hands.x = p.x; hands.y = p.y; hands.z = p.z; hands.rotation = new[] { qx, qy, qz, qw }; hands.visible = first;
                    w.characters.Add(hands);
                }
                // v1.3 native: bit1 = "a camera->hands relation exists" (stays set in thirdAfter); v1.4: the view decision.
                w.firstPerson = minor >= 4 ? first : stage != "third";
                w.viewFlags = minor >= 4 && first ? MirrorProtocol.ViewCameraLayerInView | MirrorProtocol.ViewFirstPersonController : 0;
                w.cameraLayerNear = stage != "third" ? MirrorProtocol.CameraLayerNear : 0;
            }

            GameObject Find(ulong id) { var root = GameObject.Find("Mirror Actors"); if (!root) return null; foreach (Transform t in root.transform) if (t.name.StartsWith($"Actor {id} ")) return t.gameObject; return null; }
            bool Drawn(GameObject go) { if (!go || !go.activeInHierarchy) return false; foreach (var rr in go.GetComponentsInChildren<Renderer>()) if (rr.enabled && rr.gameObject.activeInHierarchy) return true; return false; }

            var seq = new List<(string shot, string stage, uint minor)>
            {
                ("fp01_third_start", "third", 4), ("fp02_first", "first", 4), ("fp03_third_after", "thirdAfter", 4),
                ("fp04_first_again", "first", 4), ("fp05_third_after_v13_writer", "thirdAfter", 3), ("fp06_first_v13_writer", "first", 3),
            };
            foreach (var (shot, stage, minor) in seq)
            {
                Stage(stage, minor);
                w.WriteFrame(0, 11f, 0, 0, 0, -1, 0);
                if (!reader.Poll(true)) { Check(false, "frame for " + shot); continue; }
                cam.Apply(reader.Current); env.Apply(reader.Current, cam.transform); actors.Apply(reader);
                cam.Apply(reader.Current); // layer camera enabled from this frame's actors (live: next frame)
                {
                    var hc = reader.Current; var names = new List<string>(); var rootGo = GameObject.Find("Mirror Actors");
                    if (rootGo) foreach (Transform t in rootGo.transform) names.Add(t.name + (t.gameObject.activeSelf ? "" : " (inactive)"));
                    Debug.Log($"[DFMirror] FPTEST {shot}: frame {hc.frameIndex} flags {hc.flags} minor {hc.minorVersion} cam ({hc.camX:F2},{hc.camY:F2},{hc.camZ:F2}) q ({hc.qx:F3},{hc.qy:F3},{hc.qz:F3},{hc.qw:F3}) unity cam {camera.transform.position} {camera.transform.eulerAngles} actors {reader.Actors.Count} parts {reader.Parts.Count} | {string.Join(" | ", names)}");
                }
                var file = Path.Combine(ShotDir, $"mirror_{shot}.png");
                DFMirrorTools.Render(camera, file, out _, out _);
                var bodyGo = Find(5000); var handsGo = Find(5001);
                bool first = stage == "first";
                Check(Drawn(bodyGo) == !first, $"{shot}: local body {(first ? "hidden" : "drawn")} (drawn={Drawn(bodyGo)})");
                if (stage != "third")
                {
                    bool handsLayer = handsGo && handsGo.layer == MirrorActors.FirstPersonUnityLayer;
                    foreach (var rr in handsGo ? handsGo.GetComponentsInChildren<Renderer>(true) : new Renderer[0]) handsLayer &= rr.gameObject.layer == MirrorActors.FirstPersonUnityLayer;
                    Check(handsLayer, $"{shot}: hands actor + parts on the first-person layer");
                    Check(Drawn(handsGo) == first, $"{shot}: hands {(first ? "drawn" : "hidden")} (drawn={Drawn(handsGo)})");
                }
                var lc = cam.LayerCamera;
                Check(lc && lc.enabled == (first) && Mathf.Approximately(lc.nearClipPlane, 0.01f) && (camera.cullingMask & (1 << MirrorActors.FirstPersonUnityLayer)) == 0,
                    $"{shot}: layer camera enabled={(lc ? lc.enabled : false)} near {(lc ? lc.nearClipPlane : 0):F3}, main camera culls the layer");
                if (first && handsGo)
                {
                    var b = new Bounds(); bool any = false;
                    foreach (var rr in handsGo.GetComponentsInChildren<Renderer>()) { if (!any) b = rr.bounds; else b.Encapsulate(rr.bounds); any = true; }
                    var local = camera.transform.InverseTransformPoint(b.center);
                    Debug.Log($"[DFMirror] FPTEST {shot}: hands bounds size {b.size} centre in camera space {local}");
                }
            }
        }
        actors.Clear();
        Debug.Log($"[DFMirror] FPTEST done, {fails} failures");
        return fails;
    }

    struct Vector3d { public double x, y, z; public Vector3d(double x, double y, double z) { this.x = x; this.y = y; this.z = z; } }
}
