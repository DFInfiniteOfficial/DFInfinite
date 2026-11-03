// Trailer footage (2026-11-01, 64bit\Media\Trailer_2026-11-01): scripted camera moves rendered frame by frame in the real HDRP
// world look, piped straight into ffmpeg (one MP4 per clip, 1920x1080 at 60 fps). Batch, PRIVATE mapping only:
//   Unity.exe -batchmode -projectPath ...\Project_hdrp -executeMethod DFTrailerShots.Run -dfMirrorName Local\DF64UnityMirror_v1_trailer_<n>
//       -dfTrailerOut <dir> -dfTrailerFfmpeg <ffmpeg.exe> [-dfTrailerOnly name1,name2]   (no -quit: play mode, exits when done)
// DFMirror_World enters play mode with the whole rig (sky, Crest, weather, effects); a fake client publishes the camera, clock,
// weather, ocean and a few actors. Time.captureFramerate = 60 makes every player-loop frame exactly 1/60 s of game time; a
// player-loop hook (PostLateUpdate) poses the camera, renders it and hands the pixels to ffmpeg, then publishes the next frame.
// Per clip: stream in at the start pose, fly the path once (streams everything on it), hold at the start, then record.
#if DF_HDRP
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.LowLevel;
using Debug = UnityEngine.Debug;

[InitializeOnLoad]
public static class DFTrailerShots
{
    const string Flag = "DFTrailerShots.run";
    const double Sea = 214.8376;
    const uint OceanSeed = 20261028;
    const int W = 1920, H = 1080, Fps = 60;

    static DFTrailerShots()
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
        { Debug.LogError("[DFTrailer] needs a private -dfMirrorName"); EditorApplication.Exit(2); return; }
        EditorSceneManager.OpenScene(DFMirrorWorld.MirrorWorldScene, OpenSceneMode.Single);
        DFMirrorTools.AsyncShaders(false);
        SessionState.SetBool(Flag, true);
        EditorApplication.EnterPlaymode();
    }

    // ---- clip description: a camera path in metres around an anchor (x, ground or absY, z)
    class Ship { public MirrorFakeWriter.FakeCharacter hull, sails; public double x, z, vx, vz; public float yaw; }
    class Clip
    {
        public string name; public double x, z, absY = double.NaN; public float dur = 6f;
        public float h0 = 15, h1 = float.NaN, rain, snow, storm, cloud = 0.2f, fov = 50, settle = 4;
        public int ocean;                                   // 0 = none, 1 = modern calm, 2 = modern storm swell
        public bool underwater;                             // the camera is under the sea (header water flags)
        public float oceanScale;                            // 0 = 1 (calm) / 2 (ocean 2); the server's legal range is 0..4 (OceanWaves.java stormScale, default 3)
        public bool rideWaves;                              // the camera height follows the swell under it (a camera on a boat)
        public bool towardSun;
        public Func<double, (Vector3 p, Vector3 l)> path;   // u 0..1 -> camera / look-at offsets from the anchor
        public Action<Clip> setup;                          // actors
        public Action<Clip, double> animate;                // per frame (clip seconds)
        public float Hours(double u) => float.IsNaN(h1) ? h0 : (float)(h0 + (h1 - h0) * u);
    }

    // 65 % constant speed + 35 % smoothstep: a steady glide with soft starts / stops
    static double Ease(double u) { u = Math.Max(0, Math.Min(1, u)); return u + (3 * u * u - 2 * u * u * u - u) * 0.35; }
    static Func<double, (Vector3, Vector3)> Line(Vector3 p0, Vector3 p1, Vector3 l0, Vector3 l1) =>
        u => { var e = (float)Ease(u); return (Vector3.Lerp(p0, p1, e), Vector3.Lerp(l0, l1, e)); };
    static Func<double, (Vector3, Vector3)> Orbit(float r0, float r1, float y0, float y1, float a0, float a1, float look) =>
        u =>
        {
            var e = (float)Ease(u); float a = Mathf.Lerp(a0, a1, e) * Mathf.Deg2Rad, r = Mathf.Lerp(r0, r1, e);
            return (new Vector3(Mathf.Sin(a) * r, Mathf.Lerp(y0, y1, e), -Mathf.Cos(a) * r), new Vector3(0, look, 0));
        };

    static MirrorFakeWriter writer; static List<Clip> clips; static int idx; static string outDir, ffmpegExe;
    static int phase, phaseFrames; static double anchorY; static float sunYaw;
    static readonly List<Ship> ships = new List<Ship>();
    static DFOceanWaves waves; static readonly float[] ph = new float[DFOceanWaves.Components]; static double wave0;
    static RenderTexture rt; static Texture2D tex; static Process ff; static Stream ffIn;
    static double startReal; static int recorded;

    static void Begin()
    {
        outDir = MirrorArgs.Get("-dfTrailerOut") ?? DFPaths.Combine(DFPaths.Screenshots, "trailer");
        ffmpegExe = MirrorArgs.Get("-dfTrailerFfmpeg");
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(MirrorArgs.Get("-dfMirrorName")) { fov = 50, near = 0.2f, far = 4000, orbitSeconds = 2 * Math.PI, livePlanets = 1, minorVersion = 7 };
        writer.GroundY = (x, z) => { var g = Ground(x, z); return double.IsNaN(g) ? 226 : g; };
        wave0 = 41000;
        clips = Build();
        var only = MirrorArgs.Get("-dfTrailerOnly");
        if (!string.IsNullOrEmpty(only)) { var set = new HashSet<string>(only.Split(',')); clips = clips.Where(c => set.Contains(c.name)).ToList(); }
        idx = 0; phase = 0; phaseFrames = 0; startReal = EditorApplication.timeSinceStartup;
        Time.captureFramerate = Fps;
        rt = new RenderTexture(W, H, 24, RenderTextureFormat.ARGB32) { antiAliasing = 1, name = "trailer" };
        tex = new Texture2D(W, H, TextureFormat.RGB24, false);
        Hook(true);
        Debug.Log($"[DFTrailer] begin, {clips.Count} clips -> {outDir}");
    }

    // ---- player-loop hook: one call per frame, after the scripts' LateUpdate
    struct TrailerFrame { }
    static void Hook(bool on)
    {
        var loop = PlayerLoop.GetCurrentPlayerLoop();
        for (int i = 0; i < loop.subSystemList.Length; i++)
        {
            if (loop.subSystemList[i].type != typeof(UnityEngine.PlayerLoop.PostLateUpdate)) continue;
            var subs = loop.subSystemList[i].subSystemList.Where(s => s.type != typeof(TrailerFrame)).ToList();
            if (on) subs.Insert(0, new PlayerLoopSystem { type = typeof(TrailerFrame), updateDelegate = OnFrame });
            loop.subSystemList[i].subSystemList = subs.ToArray();
        }
        PlayerLoop.SetPlayerLoop(loop);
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
    static MirrorFakeWriter.FakeCharacter Char(string model, uint kind, double x, double z, float yaw)
    {
        var p = MirrorCharacterLibrary.FindNow(model);
        if (!p) { Debug.LogError("[DFTrailer] no prefab " + model); return null; }
        var fc = DFCharacterImport.Fake(p, x, z, yaw, false, kind); fc.model = model; return fc;
    }
    static MirrorFakeWriter.FakeCharacter Item(string meshKey, double x, double z, float yaw, double y, ulong id)
    {
        var fc = new MirrorFakeWriter.FakeCharacter { model = "item_" + Path.GetFileNameWithoutExtension(meshKey) + id, kind = 6, x = x, z = z, y = y, yawDegrees = yaw,
                                                      refPos = new float[0], refRot = new float[0], boneNames = new string[0] };
        fc.parts.Add(new MirrorPartState { meshName = "mesh/" + meshKey, partIndex = 0, attachBone = -1, materialCount = 1, flags = MirrorProtocol.PartVisible,
                                           qw = 1, sx = 1 / 0.0254f, sy = 1 / 0.0254f, sz = 1 / 0.0254f });
        return fc;
    }
    static void AddShip(string key, double x, double z, float yaw, ulong id, double speed = 0)
    {
        var s = new Ship { hull = Item(key + ".sfm", x, z, yaw, Sea, id), sails = Item(key + "_sails.sfm", x, z, yaw, Sea, id + 1), x = x, z = z, yaw = yaw };
        var fwd = Quaternion.Euler(0, yaw, 0) * Vector3.forward; s.vx = fwd.x * speed; s.vz = fwd.z * speed;
        writer.characters.Add(s.hull); writer.characters.Add(s.sails); ships.Add(s);
    }
    static void MoveShips(Clip c, double t)
    {
        foreach (var s in ships)
        {
            double x = s.x + s.vx * t, z = s.z + s.vz * t, y = Sea; var rot = Quaternion.Euler(0, s.yaw, 0);
            if (c.ocean > 0 && waves != null)
            {
                float fx = (float)x, fz = (float)z, d = 6f;
                float h0 = waves.HeightAt(ph, fx, fz), hx = waves.HeightAt(ph, fx + d, fz) - waves.HeightAt(ph, fx - d, fz), hz = waves.HeightAt(ph, fx, fz + d) - waves.HeightAt(ph, fx, fz - d);
                y = Sea + h0 * 0.85 - 1.1;   // sit a little deeper than flat water (the hull showed its keel on the swell)
                var n = new Vector3(-hx / (2 * d), 1, -hz / (2 * d)).normalized;
                rot = Quaternion.Slerp(Quaternion.identity, Quaternion.FromToRotation(Vector3.up, n), 0.55f) * rot;
            }
            foreach (var fc in new[] { s.hull, s.sails }) { fc.x = x; fc.z = z; fc.y = y; fc.rotation = new[] { rot.x, rot.y, rot.z, rot.w }; }
        }
    }

    static List<Clip> Build()
    {
        var l = new List<Clip>();
        double vx = 3060.8, vz = -1583.1;   // open grass near the S18 village
        // --- the sea (Shoal coast, the Burning Glory sea fortress R5)
        l.Add(new Clip { name = "sea_dawn", x = -2400, z = -7150, absY = Sea, h0 = 6.0f, h1 = 6.5f, cloud = 0.35f, ocean = 1, dur = 7,
            path = Line(new Vector3(-30, 7, -230), new Vector3(-10, 11, -150), new Vector3(0, 12, 40), new Vector3(0, 14, 60)),
            setup = c => { AddShip("all_boat_playercontrolled_medium_warship_03", -2400 + 40, -7150 - 60, 20, 501, 3); } });
        l.Add(new Clip { name = "fleet", x = -2400, z = -7150, absY = Sea, h0 = 16.8f, cloud = 0.25f, ocean = 1, dur = 7,
            path = Orbit(110, 85, 16, 10, -40, 5, 5),
            setup = c => { AddShip("all_boat_playercontrolled_medium_warship_03", -2430, -7140, 70, 501, 2.5); AddShip("all_boat_playercontrolled_medium_junk_01", -2372, -7155, 100, 511, 2.5); AddShip("all_boat_playercontrolled_01", -2395, -7180, 60, 521, 3); } });
        l.Add(new Clip { name = "underwater", x = -2400, z = -7150, absY = Sea, h0 = 14f, cloud = 0.2f, ocean = 1, underwater = true, dur = 6,
            path = Line(new Vector3(-26, -7, -34), new Vector3(-14, -5.5f, -16), new Vector3(0, -1, 0), new Vector3(0, 0, 4)),
            setup = c => { AddShip("all_boat_playercontrolled_medium_warship_01", -2400, -7150, 30, 571, 1.5); } });
        l.Add(new Clip { name = "storm_sea", x = 1024, z = 11776, absY = Sea, h0 = 14f, rain = 0.8f, storm = 1, cloud = 1, ocean = 2, dur = 7, settle = 8,
            path = Line(new Vector3(-55, 9, -45), new Vector3(-35, 7, 10), new Vector3(0, 6, 0), new Vector3(10, 6, 20)),
            setup = c => { AddShip("all_boat_playercontrolled_medium_warship_01", 1024, 11776, 40, 531, 4); AddShip("all_boat_playercontrolled_medium_warship_02", 1024 + 70, 11776 + 60, 220, 541, 3); } });
        l.Add(new Clip { name = "storm_sea_low", x = 1024, z = 11776, absY = Sea, h0 = 15f, rain = 1f, storm = 1, cloud = 1, ocean = 2, dur = 6, settle = 8,
            path = Line(new Vector3(-28, 2.5f, -40), new Vector3(-24, 3.0f, 6), new Vector3(0, 5, -5), new Vector3(0, 5, 30)),
            setup = c => { AddShip("all_boat_playercontrolled_medium_warship_02", 1024, 11776, 0, 581, 5); } });
        l.Add(new Clip { name = "pirate_chase", x = 1024, z = 11776, absY = Sea, h0 = 17.6f, cloud = 0.4f, ocean = 2, dur = 6, settle = 6,
            path = Line(new Vector3(30, 5, -40), new Vector3(35, 6, 15), new Vector3(0, 7, 20), new Vector3(0, 7, 60)),
            setup = c => { AddShip("all_boat_playercontrolled_medium_warship_02", 1024 - 12, 11776, 0, 551, 6); AddShip("all_boat_playercontrolled_medium_warship_03", 1024 + 15, 11776 - 70, 0, 561, 6.5); } });
        // --- capitals and lands (hero spots ranked from the guide stills: Shoal, Flaming Skull town, Ymir's Tear, the Shoal coast)
        l.Add(new Clip { name = "shoal_day", x = -2546, z = -7001, h0 = 16.6f, cloud = 0.2f, dur = 8, path = Orbit(215, 175, 95, 70, -25, 20, 10) });
        l.Add(new Clip { name = "shoal_dusk_night", x = -2546, z = -7001, h0 = 18.1f, h1 = 19.3f, cloud = 0.2f, dur = 7, path = Orbit(185, 170, 70, 62, 25, 45, 10) });
        l.Add(new Clip { name = "shoal_night", x = -2552, z = -6966, h0 = 23.5f, cloud = 0.05f, dur = 6, path = Orbit(70, 55, 14, 10, -10, 20, 9) });
        l.Add(new Clip { name = "shoal_town", x = -2552, z = -6966, h0 = 17.2f, cloud = 0.2f, dur = 6, path = Orbit(66, 48, 13, 9, -15, 15, 8) });
        l.Add(new Clip { name = "shoal_halls", x = -2573.15, z = -6651.61, absY = -2004.56, h0 = 13f, cloud = 0.2f, dur = 6, path = Line(new Vector3(-20, 3, -20), new Vector3(-8, 3, -8), new Vector3(10, 2, 10), new Vector3(14, 2, 14)) });
        l.Add(new Clip { name = "flaming_skull_town", x = 5714, z = 3725, h0 = 17.4f, cloud = 0.3f, dur = 6, path = Orbit(72, 52, 15, 10, -15, 20, 8) });
        l.Add(new Clip { name = "flaming_skull", x = 5952, z = 3617, h0 = 17.0f, cloud = 0.3f, dur = 6, path = Orbit(180, 150, 70, 55, 0, 30, 10) });
        l.Add(new Clip { name = "ymirs_tear", x = -515, z = 7307, h0 = 11.5f, snow = 0.35f, cloud = 0.6f, dur = 7, settle = 6, path = Orbit(330, 260, 190, 120, 20, 45, 20) });
        l.Add(new Clip { name = "niflheim", x = -12800, z = 9728, h0 = 13f, snow = 1, cloud = 1, dur = 6, settle = 8,
            path = Line(new Vector3(0, 3, -30), new Vector3(0, 3.5f, -8), new Vector3(0, 3, 30), new Vector3(0, 4, 50)) });
        l.Add(new Clip { name = "niflheim_high", x = -12800, z = 9728, h0 = 13f, snow = 1, cloud = 1, dur = 6, settle = 8, path = Orbit(120, 100, 30, 24, 0, 25, 4) });
        l.Add(new Clip { name = "yssam_peaks", x = 11776, z = 12800, h0 = 17.3f, cloud = 0.3f, dur = 7, path = Orbit(460, 380, 260, 200, -20, 15, 60) });
        l.Add(new Clip { name = "yssam_jungle", x = 12800, z = 10752, h0 = 9.5f, cloud = 0.3f, dur = 6, path = Orbit(240, 200, 80, 60, -20, 10, 5) });
        l.Add(new Clip { name = "redmoon_dawn", x = -6382, z = 4888, h0 = 5.25f, h1 = 6.4f, cloud = 0.25f, dur = 7, path = Orbit(210, 180, 65, 50, 0, 25, 8) });
        l.Add(new Clip { name = "sanguine_noon_rays", x = 4793, z = -2634, h0 = 12.4f, cloud = 0.3f, dur = 6, towardSun = true,
            path = Line(new Vector3(0, 2.0f, -16), new Vector3(0, 2.2f, -4), new Vector3(0, 22, 30), new Vector3(0, 24, 30)) });
        l.Add(new Clip { name = "godrays", x = 5632, z = -512, h0 = 7.5f, cloud = 0.15f, dur = 6, towardSun = true,
            path = Line(new Vector3(0, 1.8f, -14), new Vector3(0, 2.0f, -4), new Vector3(0, 7, 30), new Vector3(0, 7.5f, 30)) });
        l.Add(new Clip { name = "mirdain_rays", x = -5632, z = -3584, h0 = 8.3f, cloud = 0.15f, dur = 6, towardSun = true,
            path = Line(new Vector3(0, 1.8f, -14), new Vector3(0, 2.0f, -4), new Vector3(0, 7, 30), new Vector3(0, 7.5f, 30)) });
        l.Add(new Clip { name = "storm_land", x = 2700, z = -1650, h0 = 15f, rain = 1, storm = 1, cloud = 1, dur = 6, settle = 8, path = Orbit(70, 55, 14, 10, 0, 25, 4) });
        l.Add(new Clip { name = "night_moons", x = 4777, z = -2654, h0 = 1.0f, cloud = 0.05f, dur = 6, path = Orbit(130, 115, 30, 26, 10, 25, 25) });
        l.Add(new Clip { name = "desert", x = -10752, z = -11776, h0 = 17.0f, cloud = 0.1f, dur = 6,
            path = Line(new Vector3(-160, 45, -220), new Vector3(60, 38, -200), new Vector3(0, 10, 0), new Vector3(60, 10, 0)) });
        // --- v1b retakes (2026-11-01): the first framings put the camera inside the mountain / in front of a slope.
        //     Ymir's Tear on the guide's working orbit; Niflheim and Yssam from an absolute height above the tile's highest
        //     ground (DFMirrorRegions max_h: Niflheim ~320 m, Yssam BB04 554 m); Sanguine's rays framed on the town.
        l.Add(new Clip { name = "ymir_a", x = -515, z = 7307, h0 = 11.5f, snow = 0.25f, cloud = 0.5f, dur = 6, settle = 6, path = Orbit(290, 262, 152, 140, -14, 12, 10) });
        l.Add(new Clip { name = "ymir_b", x = -515, z = 7307, h0 = 11.0f, snow = 0.25f, cloud = 0.5f, dur = 6, settle = 6, path = Orbit(345, 322, 190, 178, 168, 194, 10) });
        l.Add(new Clip { name = "nifl_a", x = -12800, z = 9728, absY = 335, h0 = 13f, snow = 1, cloud = 1, dur = 6, settle = 8, path = Orbit(330, 290, 45, 35, 0, 28, -105) });
        l.Add(new Clip { name = "nifl_b", x = -12800, z = 9728, h0 = 13f, snow = 1, cloud = 1, dur = 6, settle = 8,
            path = Line(new Vector3(0, 4, 20), new Vector3(0, 4.5f, 2), new Vector3(0, 3, -200), new Vector3(0, 3, -220)) });
        l.Add(new Clip { name = "nifl_c", x = -12800, z = 9728, h0 = 13f, snow = 1, cloud = 1, dur = 6, settle = 8,
            path = Line(new Vector3(-20, 6, 0), new Vector3(-2, 6.5f, 0), new Vector3(200, 2, 0), new Vector3(220, 2, 10)) });
        l.Add(new Clip { name = "yssam_a", x = 11776, z = 12800, absY = 610, h0 = 17.3f, cloud = 0.3f, dur = 7, path = Orbit(560, 500, 40, 30, -20, 15, -320) });
        l.Add(new Clip { name = "yssam_b", x = 10752, z = 10752, absY = 560, h0 = 16.8f, cloud = 0.3f, dur = 7, path = Orbit(520, 470, 35, 25, 150, 185, -300) });
        l.Add(new Clip { name = "sanguine_rays_a", x = 4793, z = -2634, h0 = 11.0f, cloud = 0.35f, dur = 6, towardSun = true,
            path = Line(new Vector3(0, 5, -34), new Vector3(0, 5.5f, -18), new Vector3(0, 9, 40), new Vector3(0, 10, 40)) });
        l.Add(new Clip { name = "sanguine_rays_b", x = 4793, z = -2634, h0 = 12.4f, cloud = 0.35f, dur = 6, towardSun = true,
            path = Line(new Vector3(0, 3, -26), new Vector3(0, 3.3f, -12), new Vector3(0, 16, 40), new Vector3(0, 17, 40)) });
        // retakes round 2: Ymir's Tear sits in the cliff above the orbit (tilt up to it); Sanguine's walls are west of the
        // capital point (the aerial showed them on the left looking north)
        l.Add(new Clip { name = "ymir_c", x = -515, z = 7307, h0 = 11.5f, snow = 0.25f, cloud = 0.5f, dur = 6, settle = 6, path = Orbit(300, 272, 120, 112, -14, 12, 90) });
        l.Add(new Clip { name = "sanguine_rays_c", x = 4690, z = -2630, h0 = 12.0f, cloud = 0.35f, dur = 6, towardSun = true,
            path = Line(new Vector3(0, 6, -40), new Vector3(0, 6.5f, -22), new Vector3(0, 12, 40), new Vector3(0, 13, 40)) });
        l.Add(new Clip { name = "sanguine_rays_d", x = 4720, z = -2600, h0 = 12.0f, cloud = 0.35f, dur = 6, towardSun = true,
            path = Line(new Vector3(-10, 28, -70), new Vector3(10, 26, -55), new Vector3(0, 8, 30), new Vector3(0, 8, 30)) });
        // max swell (owner, 2026-11-02): the top of the server's legal storm range (OceanWaves.java stormScale 0..4, live default 3)
        l.Add(new Clip { name = "maxswell_a", x = 1024, z = 11776, absY = Sea, h0 = 15f, rain = 1f, storm = 1, cloud = 1, ocean = 2, oceanScale = 4f, rideWaves = true, dur = 6, settle = 8,
            path = Line(new Vector3(-42, 3.5f, -34), new Vector3(-30, 3.5f, 4), new Vector3(0, 5, 0), new Vector3(10, 5, 18)),
            setup = c => { AddShip("all_boat_playercontrolled_medium_warship_01", 1024, 11776, 40, 591, 4); } });
        l.Add(new Clip { name = "maxswell_b", x = 1024, z = 11776, absY = Sea, h0 = 16f, rain = 1f, storm = 1, cloud = 1, ocean = 2, oceanScale = 4f, rideWaves = true, dur = 6, settle = 8,
            path = Line(new Vector3(28, 2.2f, -55), new Vector3(24, 2.4f, -18), new Vector3(0, 6, 0), new Vector3(0, 6, 24)),
            setup = c => { AddShip("all_boat_playercontrolled_medium_warship_02", 1024, 11776, 0, 601, 5); AddShip("all_boat_playercontrolled_medium_warship_03", 1024 - 45, 11776 - 60, 10, 611, 5.5); } });
        l.Add(new Clip { name = "maxswell_c", x = 1024, z = 11776, absY = Sea, h0 = 14.5f, rain = 0.9f, storm = 1, cloud = 1, ocean = 2, oceanScale = 4f, dur = 6, settle = 8,
            path = Orbit(95, 78, 14, 10, -35, 5, 4),
            setup = c => { AddShip("all_boat_playercontrolled_medium_warship_01", 1004, 11786, 60, 621, 3.5); AddShip("all_boat_playercontrolled_medium_junk_01", 1052, 11770, 75, 631, 3.5); AddShip("all_boat_playercontrolled_01", 1028, 11745, 50, 641, 4); } });
        // Niflheim scouting (v4): the highest ice tiles (DFMirrorRegions max_h) and the frozen coast; ground-anchored, framed
        // close enough that the blizzard hides the streaming edge
        l.Add(new Clip { name = "nifl_peak", x = -8704, z = 11776, h0 = 13f, snow = 1, cloud = 1, dur = 6, settle = 8, path = Orbit(260, 230, 90, 75, -15, 15, 40) });
        l.Add(new Clip { name = "nifl_coast", x = -6656, z = 10752, h0 = 13f, snow = 1, cloud = 1, dur = 6, settle = 8, path = Orbit(300, 260, 70, 60, 0, 25, 20) });
        l.Add(new Clip { name = "nifl_valley", x = -7680, z = 11776, h0 = 13f, snow = 1, cloud = 1, dur = 6, settle = 8,
            path = Line(new Vector3(-12, 4, -30), new Vector3(-4, 4.5f, -8), new Vector3(0, 30, 300), new Vector3(10, 30, 300)) });
        l.Add(new Clip { name = "nifl_ridge", x = -9216, z = 12800, h0 = 13f, snow = 1, cloud = 1, dur = 6, settle = 8, path = Orbit(180, 160, 45, 38, 160, 190, 25) });
        // --- creatures, mounts, portal, clan city
        l.Add(new Clip { name = "dragon_flight", x = vx, z = vz, h0 = 16.5f, cloud = 0.3f, dur = 6,
            path = Line(new Vector3(-8, 3, -14), new Vector3(8, 3, -14), new Vector3(-70, 15, 32), new Vector3(70, 18, 32)),
            setup = c => { var d = Char("fire_dragon", 3, vx - 70, vz + 32, 270); if (d != null) writer.characters.Add(d); },   // 270: faces +X, its travel (90 flew backwards); still bind-posed, no flap - not used in v1
            animate = (c, t) =>
            {   // the dragon flies along the look-at line, the camera pans with it
                if (writer.characters.Count == 0) return;
                var d = writer.characters[0]; var (_, l0) = c.path(Math.Min(1, t / c.dur));
                d.x = vx + l0.x; d.z = vz + l0.z; d.y = anchorY + l0.y + 1.5 * Math.Sin(t * 1.3);
            } });
        l.Add(new Clip { name = "dragons", x = vx, z = vz, h0 = 15.5f, cloud = 0.2f, dur = 6, path = Orbit(32, 26, 4, 6, -25, 10, 5),
            setup = c => { foreach (var (m, dx, yaw) in new[] { ("fire_dragon", -7.5, 40f), ("dragon_ice", 7.5, 40f) }) { var d = Char(m, 3, vx + dx, vz, yaw); if (d != null) writer.characters.Add(d); } } });
        l.Add(new Clip { name = "mount_drake", x = vx, z = vz, h0 = 16.8f, cloud = 0.2f, dur = 5, path = Orbit(7.5f, 6.0f, 1.4f, 1.8f, -60, -20, 1.4f), setup = c => Mount("shulgan_drake") });
        l.Add(new Clip { name = "portal", x = vx + 40, z = vz + 40, h0 = 19.2f, cloud = 0.1f, dur = 6, path = Orbit(26, 18, 5, 3.5f, -20, 20, 3),
            setup = c =>
            {
                var p = Resources.Load<GameObject>("DFPortalChamber/portal_chamber");
                if (!p || !p.GetComponent<MirrorSkeletonDriver>()) { Debug.LogError("[DFTrailer] no portal chamber prefab"); return; }
                var fc = DFCharacterImport.Fake(p, vx + 40, vz + 40, 0, false, 3); fc.model = "portal_chamber"; writer.characters.Add(fc);
            } });
        l.Add(new Clip { name = "clan_city", x = vx, z = vz, h0 = 14.5f, cloud = 0.2f, dur = 6, path = Orbit(65, 50, 16, 11, -30, 5, 8),
            setup = c =>
            {
                writer.characters.Add(Item("clan_building_human_clan_keep_01.sfm", vx, vz + 18, 180, double.NaN, 601));
                writer.characters.Add(Item("clan_building_human_house_01.sfm", vx - 24, vz + 4, 90, double.NaN, 602));
                writer.characters.Add(Item("clan_building_human_wall_01_a.sfm", vx + 20, vz + 2, 0, double.NaN, 603));
            } });
        return l;
    }

#pragma warning disable 0649
    [Serializable] class MountScene { public string mount, rider, frame; public float[] mountFlat, riderFlat, riderPos, riderRot; }
    [Serializable] class MountScenes { public MountScene[] scenes; }
#pragma warning restore 0649
    static void Mount(string which)
    {
        double vx = 3060.8, vz = -1583.1;
        var mp = DFPaths.Combine(DFPaths.ToolsOut, "mount_poses.json");
        if (!File.Exists(mp)) return;
        var m0 = JsonUtility.FromJson<MountScenes>(File.ReadAllText(mp)).scenes.FirstOrDefault(s => s.mount == which);
        if (m0 == null) return;
        float yaw = 90; var q = Quaternion.Euler(0, yaw, 0); double gy = writer.GroundY(vx, vz);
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
        writer.characters.Add(mount); writer.characters.Add(rider);
    }

    // ---- per frame
    // phases: 0 set up -> 1 stream at the start pose -> 2 fly the path once (pre-stream) -> 3 hold at the start (settle) -> 4 record
    const int PreFlyFrames = 240;
    static (Vector3 p, Vector3 l) Pose(Clip c, double u)
    {
        var (p, l) = c.path(u);
        if (c.towardSun) { var q = Quaternion.Euler(0, sunYaw, 0); p = q * p; l = q * l; }
        return (p, l);
    }

    static void Publish(Clip c, double u, double tClip)
    {
        var (p, l) = Pose(c, u);
        if (c.ocean > 0)
        {
            double wt = wave0 + tClip;
            float scale = c.oceanScale > 0 ? c.oceanScale : c.ocean == 2 ? 2f : 1f;
            if (waves == null || waves.scale != scale) waves = new DFOceanWaves(OceanSeed, scale);
            waves.PhasesAt(wt, ph);
            writer.oceanMode = 1; writer.oceanSeed = OceanSeed; writer.oceanScale = scale; writer.oceanFlags = 1; writer.oceanWaveTime = wt;
        }
        else { writer.oceanMode = 0; writer.oceanFlags = 0; }
        double px = c.x + p.x, py = anchorY + p.y, pz = c.z + p.z, lx = c.x + l.x, ly = anchorY + l.y, lz = c.z + l.z;
        if (c.rideWaves && waves != null) { float hw = waves.HeightAt(ph, (float)px, (float)pz); py += hw * 0.85; ly += hw * 0.4; }
        if (double.IsNaN(c.absY))
        {   // never under the ground
            var g = Ground(px, pz); if (!double.IsNaN(g) && py < g + 1.2) py = g + 1.2;
        }
        double dx = px - lx, dz = pz - lz, r = Math.Sqrt(dx * dx + dz * dz);
        if (r < 0.01) { r = 0.01; dz = -0.01; }
        writer.centerX = lx; writer.centerY = ly; writer.centerZ = lz; writer.lookHeight = 0; writer.height = py - ly; writer.radius = r; writer.fov = c.fov;
        double a = Math.Atan2(dx, -dz); writerT = a;
        writer.waterSurfaceY = c.ocean > 0 ? (float)Sea : 0; writer.waterFlags = c.ocean > 0 ? MirrorProtocol.WaterSurfaceFound | (c.underwater ? MirrorProtocol.WaterCameraUnder : 0u) : 0u;
        MoveShips(c, tClip);
        c.animate?.Invoke(c, tClip);
        writer.WriteFrame(a, c.Hours(u), c.rain, c.snow, c.storm, c.cloud, 0);
    }

    static void PoseCamera(Camera cam)
    {
        writer.CameraPose(writerT, out double x, out double y, out double z, out float qx, out float qy, out float qz, out float qw);
        cam.transform.SetPositionAndRotation(MirrorOrigin.ToUnity(x, y, z), new Quaternion(qx, qy, qz, qw));
        cam.fieldOfView = writer.fov;
    }
    static double writerT;   // the orbit angle of the last published frame (orbitSeconds = 2 pi: t = angle)

    static void OnFrame()
    {
        if (!EditorApplication.isPlaying) return;
        try
        {
            if (idx >= clips.Count) { Finish(0); return; }
            var c = clips[idx]; var ws = MirrorWorldStreamer.Instance; var cam = Camera.main;
            phaseFrames++;
            int recFrames = Mathf.RoundToInt(c.dur * Fps);
            double u = 0, tClip = 0;
            switch (phase)
            {
                case 0:
                    writer.characters.Clear(); ships.Clear(); waves = null;
                    anchorY = !double.IsNaN(c.absY) ? c.absY : 230;
                    c.setup?.Invoke(c);
                    phase = 1; phaseFrames = 0; startReal = EditorApplication.timeSinceStartup;
                    Debug.Log($"[DFTrailer] {c.name}: start, {writer.characters.Count} actors");
                    break;
                case 1:
                {
                    bool ready = ws && ws.Ready && ws.CoverAlpha <= 0 && ws.PendingCount == 0;
                    double el = EditorApplication.timeSinceStartup - startReal;
                    if (double.IsNaN(c.absY) && phaseFrames % 30 == 0)
                    {
                        var g = Ground(c.x, c.z);
                        if (!double.IsNaN(g) && Math.Abs(g - anchorY) > 0.5) { anchorY = g; writer.characters.Clear(); ships.Clear(); c.setup?.Invoke(c); }
                    }
                    if ((ready && phaseFrames > 120) || el > 150)
                    {
                        if (c.towardSun) { var env = UnityEngine.Object.FindFirstObjectByType<MirrorEnvironment>(); if (env) { var d = env.ToSun; sunYaw = Mathf.Atan2(d.x, d.z) * Mathf.Rad2Deg; } }
                        ApplyUltra(); phase = 2; phaseFrames = 0;
                    }
                    break;
                }
                case 2:
                    u = Math.Min(1, phaseFrames / (double)PreFlyFrames); tClip = u * c.dur;
                    if (phaseFrames >= PreFlyFrames && (!ws || ws.PendingCount == 0 || phaseFrames > PreFlyFrames + 1800)) { phase = 3; phaseFrames = 0; }
                    break;
                case 3:
                    u = 0; tClip = 0;
                    if (phaseFrames >= (int)(c.settle * Fps)) { phase = 4; phaseFrames = 0; recorded = 0; OpenFfmpeg(c.name); }
                    break;
                case 4:
                    u = Math.Min(1, (phaseFrames - 1) / (double)(recFrames - 1)); tClip = (phaseFrames - 1) / (double)Fps;
                    break;
            }
            if (cam)
            {
                // the frame published last time is what the world shows now: render it, then publish the next one
                if (phase >= 2 && writer != null) PoseCamera(cam);
                cam.targetTexture = rt; cam.Render();
                if (phase == 4)
                {
                    RenderTexture.active = rt; tex.ReadPixels(new Rect(0, 0, W, H), 0, 0); tex.Apply(false); RenderTexture.active = null;
                    var raw = tex.GetRawTextureData<byte>().ToArray();
                    ffIn.Write(raw, 0, raw.Length); recorded++;
                    if (recorded == 1) File.WriteAllBytes(Path.Combine(outDir, c.name + "_first.jpg"), tex.EncodeToJPG(90));
                    if (recorded >= recFrames + 2)
                    {
                        CloseFfmpeg();
                        Debug.Log($"[DFTrailer] CLIP {c.name} written ({recorded} frames, ws pending {(ws ? ws.PendingCount : -1)})");
                        idx++; phase = 0; phaseFrames = 0; return;
                    }
                }
            }
            if (phase == 4) { u = Math.Min(1, phaseFrames / (double)(recFrames - 1)); tClip = phaseFrames / (double)Fps; }
            else if (phase == 2) { u = Math.Min(1, (phaseFrames + 1) / (double)PreFlyFrames); tClip = u * c.dur; }
            if (phase >= 1) Publish(c, u, tClip);
            else writer.WriteFrame(0, c.h0, 0, 0, 0, c.cloud, 0);
        }
        catch (Exception e) { Debug.LogException(e); CloseFfmpeg(); idx++; phase = 0; phaseFrames = 0; }
    }

    static void OpenFfmpeg(string name)
    {
        var mp4 = Path.Combine(outDir, name + ".mp4");
        var psi = new ProcessStartInfo(ffmpegExe,
            $"-y -loglevel error -f rawvideo -pix_fmt rgb24 -s {W}x{H} -framerate {Fps} -i - -vf vflip -c:v libx264 -preset medium -crf 14 -pix_fmt yuv420p \"{mp4}\"")
        { UseShellExecute = false, RedirectStandardInput = true, CreateNoWindow = true };
        ff = Process.Start(psi); ffIn = ff.StandardInput.BaseStream;
    }
    static void CloseFfmpeg()
    {
        try { ffIn?.Flush(); ffIn?.Close(); ff?.WaitForExit(60000); } catch (Exception e) { Debug.LogException(e); }
        ffIn = null; ff = null;
    }

    static bool ultraDone;
    static void ApplyUltra()
    {
        if (ultraDone) return; ultraDone = true;
        var text = "hdrp_preset = ultra\nshadow_quality = ultra\nshadow_distance = 875\nvolumetric_fog = 1\nvolumetric_quality = high\nvolumetric_clouds = 1\n" +
                   "cloud_quality = quality\nssr = 1\nssao = 1\ncontact_shadows = 1\nview_distance = 200\ndetail_distance = 150\nvegetation_density = 100\n" +
                   "lod_bias = 4.0\neffects_intensity = 120\nground_weather_layer = 1\nfootprints = 1\ngod_rays = 1\nmotion_blur = 0\ndepth_of_field = 0\n" +
                   "upscaler = taau\nupscaler_quality = quality\nrender_scale = 100\naa = smaa";
        MirrorGraphics.Apply(MirrorGraphics.Parse(text));
    }

    static void Finish(int code)
    {
        Hook(false); Time.captureFramerate = 0; CloseFfmpeg();
        SessionState.EraseBool(Flag);
        writer?.WriteShutdown(); writer?.Dispose(); writer = null;
        Debug.Log($"[DFTrailer] done in {(EditorApplication.timeSinceStartup - startReal):F0} s (last clip)");
        EditorApplication.Exit(code);
    }
}
#endif
