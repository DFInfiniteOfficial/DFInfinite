// Lava test frames (2026-11-02, MirrorHdLava). Batch, PRIVATE mapping only, hidden:
//   Unity.exe -batchmode -projectPath ...\Project_hdrp -executeMethod DFLavaShots.Run -dfMirrorName Local\DF64UnityMirror_v1_lava_<n>
//       -dfLavaOut <dir> [-dfLavaOnly name1,name2]      (no -quit: play mode, the editor exits when done)
// Same rig as DFGuideShots (DFMirror_World in play mode, fake client frames, Ultra settings), no actors. Every shot is rendered
// twice 1.5 s apart (<name>_a.png / <name>_b.png) so the frames show whether the lava moves; the lava stats go to the log.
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
public static class DFLavaShots
{
    const string Flag = "DFLavaShots.run";
    static DFLavaShots()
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
        { Debug.LogError("[DFLava] needs a private -dfMirrorName"); EditorApplication.Exit(2); return; }
        DFMirrorWaterSetup.SetupLava();   // the lava / heat template materials in Resources/DFMirrorWaterAssets
        EditorSceneManager.OpenScene(DFMirrorWorld.MirrorWorldScene, OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        SessionState.SetBool(Flag, true);
        EditorApplication.EnterPlaymode();
    }

    class Shot { public string name; public double x, z, r, h, look, absY = double.NaN; public float hours = 14f, cloud = 0.15f, fov = 55f; public double yawDeg; }

    static MirrorFakeWriter writer; static List<Shot> shots; static int idx; static string outDir;
    static double phaseStart; static int phase; static bool ultraDone;
    static double Now => EditorApplication.timeSinceStartup;

    static List<Shot> Build() => new List<Shot>
    {
        // O25 volcano: the crater lake (385.9 m) and the lava river running down its flank
        new Shot { name = "o25_crater_day",   x = -1667.7, z = -8659.1, absY = 386.0, r = 70, h = 30, look = 0, hours = 14f },
        new Shot { name = "o25_crater_night", x = -1667.7, z = -8659.1, absY = 386.0, r = 70, h = 30, look = 0, hours = 23f },
        new Shot { name = "o25_crater_close", x = -1667.7, z = -8659.1, absY = 386.0, r = 22, h = 7, look = 0, hours = 18.5f },
        new Shot { name = "o25_river_dusk",   x = -1647.0, z = -8553.8, r = 70, h = 28, look = 0, hours = 19.5f },
        // V13 (Flaming Skull lands): the lava lake
        new Shot { name = "v13_lake_night",   x = 5598.1, z = 3828.9, absY = 254.4, r = 80, h = 30, look = 0, hours = 22f },
        // lava dungeons: O17 (lava plains + lava streams), K10
        new Shot { name = "o17_dungeon_a",    x = -1337.26, z = -550.79, absY = -1977.06, r = 22, h = 5, look = 0 },
        new Shot { name = "o17_dungeon_b",    x = -1440.18, z = -498.23, absY = -1976.96, r = 20, h = 5, look = 0 },
        new Shot { name = "k10_dungeon",      x = -5674.09, z = 6681.0, absY = -2005.07, r = 16, h = 4, look = 0 },
    };

    static void Begin()
    {
        outDir = MirrorArgs.Get("-dfLavaOut") ?? DFPaths.Combine(DFPaths.Screenshots, "lava");
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(MirrorArgs.Get("-dfMirrorName")) { fov = 55, near = 0.2f, far = 4000, orbitSeconds = 1e9, livePlanets = 1, minorVersion = 7 };
        writer.GroundY = (x, z) => { var g = Ground(x, z); return double.IsNaN(g) ? 230 : g; };
        shots = Build();
        var only = MirrorArgs.Get("-dfLavaOnly");
        if (!string.IsNullOrEmpty(only)) { var set = new HashSet<string>(only.Split(',')); shots = shots.Where(s => set.Contains(s.name)).ToList(); }
        idx = 0; phase = 0; phaseStart = Now;
        EditorApplication.update += Tick;
        Debug.Log($"[DFLava] begin, {shots.Count} shots -> {outDir}");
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

    static void Tick()
    {
        try
        {
            if (idx >= shots.Count) { Finish(0); return; }
            var s = shots[idx];
            var ws = MirrorWorldStreamer.Instance;
            if (phase == 0)
            {
                writer.centerX = s.x; writer.centerZ = s.z; writer.radius = s.r; writer.height = s.h; writer.lookHeight = s.look; writer.fov = s.fov;
                var g = Ground(s.x, s.z);
                writer.centerY = !double.IsNaN(s.absY) ? s.absY : double.IsNaN(g) ? 300 : g;
                phase = 1; phaseStart = Now;
            }
            writer.WriteFrame(5e8, s.hours, 0, 0, 0, s.cloud, 0);
            double el = Now - phaseStart;
            if (phase == 1)
            {
                bool ready = ws && ws.Ready && ws.CoverAlpha <= 0 && ws.PendingCount == 0;
                if (el > 4 && double.IsNaN(s.absY)) { var g = Ground(s.x, s.z); if (!double.IsNaN(g)) writer.centerY = g; }
                if ((ready && el > 8) || el > 150) { phase = 2; phaseStart = Now; ApplyUltra(); }
            }
            else if (phase == 2 && el > (idx == 0 ? 25 : 12))
            {
                Render(Camera.main, Path.Combine(outDir, s.name + "_a.png"));
                phase = 3; phaseStart = Now;
            }
            else if (phase == 3 && el > 1.5)
            {
                Render(Camera.main, Path.Combine(outDir, s.name + "_b.png"));
                Debug.Log($"[DFLava] SHOT {s.name}: lava slots {MirrorHdLava.LavaSlots}, bodies {MirrorHdLava.LavaBodies} (rivers {MirrorHdLava.RiverBodies}), anchors {MirrorHdLava.Anchors}, lights lit {MirrorHdLava.LightsLit}, fx active {MirrorHdLava.FxActive}, in dungeon {(ws ? ws.InDungeon : "-")}");
                idx++; phase = 0;
            }
        }
        catch (Exception e) { Debug.LogException(e); idx++; phase = 0; }
    }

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
        if (!cam) { Debug.LogError("[DFLava] no camera"); return; }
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
        foreach (var line in MirrorHdLava.Report.Take(80)) Debug.Log("[DFLava] " + line);
        Debug.Log("[DFLava] done");
        EditorApplication.Exit(code);
    }
}
#endif
