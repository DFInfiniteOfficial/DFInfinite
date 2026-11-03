// 2026-10-31 HDRP creator: headless check of the creator path (only with -dfMirrorCreatorTest <outDir> and a PRIVATE -dfMirrorName;
// editor entry DFMirrorCreatorTest.Run). A fake writer publishes the creator camera at the human station of zz_charcreator.lvl
// with a lineup of 6 characters and header bit7, then without it, and checks: creator mode on, the creator scene loaded and the
// eye inside it, no world tile loaded, the creator terrain under the lineup at Darkfall's height, the studio stage lit (key = the
// sun at the stage lux, characters found); then creator mode off, the creator scene unloaded, the stage gone. No images.
using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using DFMirror;
using UnityEngine;
using UnityEngine.SceneManagement;

[DefaultExecutionOrder(-2000)]
public class MirrorCreatorTestDriver : MonoBehaviour
{
    // the human station of the original creator (cc_setup.xml): ground 219.06 (the page's own terrain), the world tile O15 is ~226 there
    // pass 2: the creator flow's line-up (DfCharCreate: x = -1872 + (i - 2.5) * 1.6, z = 1872, floor 219.40; cameras look along +Z)
    const double CX = MirrorCreatorStage.LineCX, CZ = MirrorCreatorStage.LineCZ, Ground = MirrorCreatorStage.LineFloor;
    MirrorFakeWriter writer; string outDir, mapping; bool writing; int fails;
    readonly List<string> lines = new List<string>();

    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void Init()
    {
        if (MirrorArgs.Get("-dfMirrorCreatorTest") == null || FindFirstObjectByType<MirrorCreatorTestDriver>()) return;
        new GameObject("DFMirror Creator Test").AddComponent<MirrorCreatorTestDriver>();
    }

    void Awake()
    {
        outDir = MirrorArgs.Get("-dfMirrorCreatorTest"); mapping = MirrorArgs.Get("-dfMirrorName");
        if (string.IsNullOrEmpty(mapping) || string.Equals(mapping, MirrorProtocol.MappingName, StringComparison.OrdinalIgnoreCase))
        { Debug.LogError("[DFMirror] CREATORTEST needs a private -dfMirrorName"); Finish(2); enabled = false; return; }
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(mapping) { fov = 45, near = 0.1f, far = 2000, orbitSeconds = 1e9, centerX = CX, centerY = Ground, centerZ = CZ, radius = 8.4, height = 1.45, lookHeight = 1.2 };   // cc_lineup.properties overview
        writer.GroundY = (x, z) => Ground;
        string[] models = { "hum_m", "dwarf_m", "alfar_m", "mahirim_m", "mirdain_m", "ork_m" };
        for (int i = 0; i < models.Length; i++)
            writer.characters.Add(new MirrorFakeWriter.FakeCharacter { model = models[i], kind = 3, x = CX + (i - 2.5) * MirrorCreatorStage.LineSpacing, z = CZ, yawDegrees = 0, refPos = new float[0], refRot = new float[0], boneNames = new string[0] });
    }

    void Start() { if (writer != null) StartCoroutine(Run()); }
    void OnDestroy() { writer?.Dispose(); writer = null; }
    void Update() { if (writing && writer != null) writer.WriteFrame(0, 13, 0, 0, 0, -1, 0); }

    void Check(bool ok, string what) { if (!ok) fails++; lines.Add((ok ? "OK   " : "FAIL ") + what); Debug.Log("[DFMirror] CREATORTEST " + (ok ? "OK " : "FAIL ") + what); }

    void SetCharacters(string[] models, double[] xs, double z)
    {
        writer.characters.Clear();
        for (int i = 0; i < models.Length; i++)
            writer.characters.Add(new MirrorFakeWriter.FakeCharacter { model = models[i], kind = 3, x = xs[i], z = z, yawDegrees = 0, refPos = new float[0], refRot = new float[0], boneNames = new string[0] });
    }

    IEnumerator Shot(string name)
    {
        for (int i = 0; i < 90; i++) yield return null;   // eased stage, exposure, volumetric history
        var cam = Camera.main; if (!cam) yield break;
        var rt = new RenderTexture(1280, 720, 24, RenderTextureFormat.ARGB32); var prev = cam.targetTexture;
        cam.targetTexture = rt; for (int i = 0; i < 4; i++) cam.Render(); cam.targetTexture = prev;   // history (TAA / motion vectors) settles
        var tex = new Texture2D(1280, 720, TextureFormat.RGB24, false); var was = RenderTexture.active; RenderTexture.active = rt;
        tex.ReadPixels(new Rect(0, 0, 1280, 720), 0, 0); tex.Apply(); RenderTexture.active = was;
        File.WriteAllBytes(Path.Combine(outDir, name + ".png"), tex.EncodeToPNG());
        Destroy(tex); rt.Release(); Destroy(rt);
        lines.Add("shot " + name + ".png");
    }

    static int TileScenesLoaded()
    {
        int n = 0;
        for (int i = 0; i < SceneManager.sceneCount; i++)
        {
            var s = SceneManager.GetSceneAt(i);
            if (s.isLoaded && s.path.StartsWith("Assets/DFWorld/Scenes/")) n++;
        }
        return n;
    }

    IEnumerator Run()
    {
        var ws = MirrorWorldStreamer.Instance;
        if (!ws) { Check(false, "no MirrorWorldStreamer"); Done(); yield break; }
        Check(ws.HasCreatorScene, "creator scene registered and in the build list (Resources/DFMirrorCreator.txt)");
        writer.extraFlags = MirrorProtocol.FlagCreatorScene; writing = true;
        float t0 = Time.realtimeSinceStartup;
        while (!(ws.Ready && ws.InCreator != null) && Time.realtimeSinceStartup - t0 < 180) yield return null;
        Check(ws.CreatorMode, "header bit7 -> creator mode");
        Check(ws.InCreator == "ZZ_CHARCREATOR", $"eye inside the creator scene ({ws.InCreator ?? "none"}) after {Time.realtimeSinceStartup - t0:F1} s");
        for (int i = 0; i < 30; i++) yield return null;   // dismantles / stage settle
        Check(TileScenesLoaded() == 0, $"no world tile loaded in creator mode ({TileScenesLoaded()})");
        // ground under the lineup = the creator terrain at Darkfall's height
        var u = MirrorOrigin.ToUnity(CX, 0, CZ); float best = float.NaN;
        foreach (var t in Terrain.activeTerrains)
        {
            var p = t.transform.position; var sz = t.terrainData.size;
            if (u.x < p.x || u.z < p.z || u.x > p.x + sz.x || u.z > p.z + sz.z) continue;
            best = t.SampleHeight(new Vector3(u.x, 0, u.z)) + p.y;
        }
        double dfY = double.IsNaN(best) ? double.NaN : best + (MirrorOrigin.Streamer ? MirrorOrigin.Streamer.worldShift.y : 0);
        Check(!double.IsNaN(dfY) && dfY < Ground + 0.05 && dfY > Ground - 1.0, $"terrain under the lineup {dfY:F2} (Darkfall {Ground:F2})");
        var st = MirrorCreatorStage.Active;
        Check(st && st.Lit, "studio stage lit");
        Check(st && st.CharactersInView >= 5, $"stage sees the lineup ({(st ? st.CharactersInView : 0)} of 6)");
        var sun = RenderSettings.sun;
        Check(st && sun && Mathf.Abs(sun.intensity - (MirrorHd.On ? st.sunLux : 1.4f)) < 1f && Vector3.Dot(sun.transform.forward, MirrorCreatorStage.SunTravel) > 0.99f, $"the one main light is the dusk sun behind the arch ({(sun ? sun.intensity : -1):F0}, dir {(sun ? sun.transform.forward : Vector3.zero):F2})");
        if (st) Check(Vector3.Distance(st.Focus, MirrorOrigin.ToUnity(CX - 0.8, Ground + 1.3, CZ)) < 1.7f, $"focus = a middle character of the lineup ({st.Focus:F1})");
        if (st) Check(st.FireCount >= 4 && st.BannerCount == 6 && st.AmbientCount >= 2, $"set effects: {st.FireCount} fires, {st.BannerCount} banners, {st.AmbientCount} ambient emitters");
        // composition renders for the author's own review (not proof of the live look)
        yield return Shot("1_lineup");
        writer.radius = 7.2; writer.height = 1.45; writer.lookHeight = 1.2; writer.centerX = CX - 4.0 * 0.7;   // focus camera on the Human (far left, lean 0.3)
        yield return Shot("2_race_focus");
        SetCharacters(new[] { "hum_m", "hum_f" }, new[] { CX - 1.6, CX - 0.6 }, CZ - 2.2);
        writer.centerX = CX - 1.1; writer.centerZ = CZ - 2.2; writer.radius = 3.6; writer.height = 1.35; writer.lookHeight = 1.05;
        yield return Shot("3_gender");
        SetCharacters(new[] { "hum_m" }, new[] { CX - 1.6 }, CZ - 3.6);
        writer.centerX = CX - 1.6; writer.centerZ = CZ - 3.6; writer.radius = 2.9; writer.height = 1.15; writer.lookHeight = 0.95;
        yield return Shot("4_closeup");
        Check(st && st.FocusDistance < 3.7f, $"close-up focus distance {(st ? st.FocusDistance : -1):F1} m (depth of field strong)");
        writer.radius = 0.95; writer.height = 1.62; writer.lookHeight = 1.6;
        yield return Shot("5_face");
        // leave the creator
        writer.extraFlags = 0;
        t0 = Time.realtimeSinceStartup;
        while ((ws.CreatorMode || ws.IsLoaded("ZZ_CHARCREATOR")) && Time.realtimeSinceStartup - t0 < 30) yield return null;
        for (int i = 0; i < 10; i++) yield return null;
        Check(!ws.CreatorMode && !ws.IsLoaded("ZZ_CHARCREATOR"), "bit7 cleared -> creator scene unloaded");
        Check(MirrorCreatorStage.Active == null, "stage gone with its scene");
        Done();
    }

    void Done()
    {
        writing = false;
        lines.Insert(0, $"DFMirror creator test {DateTime.Now:yyyy-MM-dd HH:mm}: {(fails == 0 ? "ALL OK" : fails + " FAILED")}");
        File.WriteAllLines(Path.Combine(outDir, "creator_test.txt"), lines);
        Debug.Log("[DFMirror] CREATORTEST " + (fails == 0 ? "ALL OK" : fails + " FAILED"));
        Finish(fails == 0 ? 0 : 1);
    }

    static void Finish(int code)
    {
#if UNITY_EDITOR
        UnityEditor.EditorApplication.Exit(code);
#else
        Application.Quit(code);
#endif
    }
}
