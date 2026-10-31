// HDRP pass 8 proof (2026-10-31): the ground weather layer's coverage, numeric, no screenshots.
//   hdrp_unity.ps1 -What "groundfx check" -Log groundfx_check -UArgs "-executeMethod DFMirrorGroundFxTest.Run"
// One 1024 m snow terrain tile (hills ~40..220 m over the sea), an HDRP camera standing on it 3.5 m over the ground, 48 views
// (4 places x 4 headings x 3 pitches). Per view the real MirrorHdGroundFx.Draw runs in a mask mode (every pixel its fragment
// test accepts = pure green; post-processing off) and the frame is read back. Reference = a ray cast per pixel against the terrain
// collider: the pixels whose terrain lies inside the far plane. Hole = reference pixel the layer does not cover.
// Modes: screen rect (pass 8), the pass-6 tile box, the box with the reverted hdrp7b far-plane pull; at the live far plane
// (380 m) and at 5000 m (the tile box then lies inside the far plane). Control: mask on, no draw -> must stay 0.
// Writes Logs/hdrp/groundfx_check.txt.
#if DF_HDRP
using System.Globalization;
using System.IO;
using System.Text;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;
using UnityEngine.Rendering.HighDefinition;

public static class DFMirrorGroundFxTest
{
    static readonly StringBuilder log = new StringBuilder();
    static void L(string s) { log.AppendLine(s); Debug.Log("[GroundFxTest] " + s); }
    static string F(float v) => v.ToString("0.###", CultureInfo.InvariantCulture);
    const int W = 480, H = 270;

    public static void Run()
    {
        try { RunInner(); }
        catch (System.Exception e) { L("EXCEPTION " + e); }
        MirrorHdGroundFx.DebugMode = 0;
        var path = Path.Combine(Path.GetDirectoryName(Application.dataPath), "..", "Logs", "hdrp", "groundfx_check.txt");
        Directory.CreateDirectory(Path.GetDirectoryName(path));
        File.WriteAllText(path, log.ToString());
        Debug.Log("[GroundFxTest] written " + Path.GetFullPath(path));
    }

    static void RunInner()
    {
        EditorSettings.asyncShaderCompilation = false; ShaderUtil.allowAsyncCompilation = false;
        var sh = Shader.Find("DFMirror/HDRP/GroundFx");
        L($"ground fx shader: {(sh ? "found" : "MISSING")}, supported {(sh && sh.isSupported)}, errors {(sh ? ShaderUtil.ShaderHasError(sh).ToString() : "-")}");
        if (sh) foreach (var m in ShaderUtil.GetShaderMessages(sh)) L($"  shader message: {m.severity} {m.message} (line {m.line})");

        EditorSceneManager.NewScene(NewSceneSetup.EmptyScene, NewSceneMode.Single);
        MirrorOrigin.Streamer = null; MirrorOrigin.X = MirrorOrigin.Y = MirrorOrigin.Z = 0;
        var sunGo = new GameObject("sun"); var sun = sunGo.AddComponent<Light>(); sun.type = LightType.Directional; sunGo.AddComponent<HDAdditionalLightData>();
        sunGo.transform.rotation = Quaternion.Euler(40, 30, 0);

        const int res = 513;
        var td = new TerrainData { heightmapResolution = res };
        td.size = new Vector3(1024, 400, 1024);
        var hts = new float[res, res];
        for (int y = 0; y < res; y++) for (int x = 0; x < res; x++)
                hts[y, x] = 0.1f + 0.35f * Mathf.PerlinNoise(x * 0.006f + 3.1f, y * 0.006f + 7.7f) + 0.1f * Mathf.PerlinNoise(x * 0.03f, y * 0.03f);
        td.SetHeights(0, 0, hts);
        var lSnow = new TerrainLayer { name = "test snow", diffuseTexture = Texture2D.whiteTexture };
        td.terrainLayers = new[] { lSnow }; td.alphamapResolution = 64;
        var am = new float[64, 64, 1]; for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) am[y, x, 0] = 1;
        td.SetAlphamaps(0, 0, am);
        var tgo = Terrain.CreateTerrainGameObject(td); var terrain = tgo.GetComponent<Terrain>();
        terrain.heightmapPixelError = 1;
        terrain.transform.position = new Vector3(0, MirrorRegions.SeaLevel + 25f, 0);
        terrain.Flush(); Physics.SyncTransforms();
        var tb = td.bounds;
        L($"tile: 1024 x 1024 m, box height {F(tb.size.y + 6)} m (terrain {F(tb.min.y + terrain.transform.position.y)}..{F(tb.max.y + terrain.transform.position.y)} m)");

        var camGo = new GameObject("cam") { tag = "MainCamera" }; var cam = camGo.AddComponent<Camera>(); var hd = camGo.AddComponent<HDAdditionalCameraData>();
        cam.fieldOfView = 60; cam.nearClipPlane = 0.3f; cam.aspect = (float)W / H;
        hd.customRenderingSettings = true;
        hd.renderingPathCustomFrameSettingsOverrideMask.mask[(uint)FrameSettingsField.Postprocess] = true;
        hd.renderingPathCustomFrameSettings.SetEnabled(FrameSettingsField.Postprocess, false);
        var rt = new RenderTexture(W, H, 24, RenderTextureFormat.ARGB32); cam.targetTexture = rt;
        var tex = new Texture2D(W, H, TextureFormat.RGBA32, false);

        var gfx = new MirrorHdGroundFx();
        var tp = terrain.transform.position;
        var places = new[] { new Vector2(512, 512), new Vector2(150, 200), new Vector2(850, 700), new Vector2(300, 850) };
        float[] yaws = { 0, 90, 180, 270 }, pitches = { 20, 5, -8 };   // Unity pitch: + looks down
        var modes = new (string name, int mode, float far)[]
        {
            ("pass 8 screen rect, far 380", 1, 380), ("pass 6 tile box, far 380", 2, 380), ("pass 6 box + hdrp7b far pull, far 380", 3, 380),
            ("pass 6 tile box, far 5000", 2, 5000), ("pass 8 screen rect, far 5000", 1, 5000),
        };
        var refAt = new bool[W * H];
        long[] refSum = new long[modes.Length], cover = new long[modes.Length], hole = new long[modes.Length], extra = new long[modes.Length];
        float[] worst = new float[modes.Length]; string[] worstAt = new string[modes.Length];
        long control = 0; int views = 0;
        // warm-up: HDRP's first frames (render targets, depth pyramid, shader variants) before anything is counted
        cam.transform.SetPositionAndRotation(tp + new Vector3(512, 300, 512), Quaternion.Euler(30, 0, 0)); cam.farClipPlane = 380;
        for (int i = 0; i < 4; i++) { MirrorHdGroundFx.DebugMode = 1; gfx.Draw(cam, 0, 0, 0, 0, 0.5f, Vector3.right, 0.5f, 0, false); Grab(cam, rt, tex); }
        MirrorHdGroundFx.DebugMode = 0; Shader.SetGlobalVector("_DFGfxDebug", new Vector4(1, 0, 0, 0));
        { long w0 = 0; foreach (var b in Grab(cam, rt, tex)) if (b) w0++; L($"warm-up done; control right after: {w0} mask pixels"); }
        Shader.SetGlobalVector("_DFGfxDebug", Vector4.zero);
        foreach (var pl in places)
            foreach (var yaw in yaws)
                foreach (var pitch in pitches)
                {
                    var p = new Vector3(tp.x + pl.x, 0, tp.z + pl.y); p.y = terrain.SampleHeight(p) + tp.y + 3.5f;
                    cam.transform.SetPositionAndRotation(p, Quaternion.Euler(pitch, yaw, 0));
                    views++;
                    float lastFar = -1;
                    for (int mi = 0; mi < modes.Length; mi++)
                    {
                        var (name, mode, far) = modes[mi];
                        cam.farClipPlane = far;
                        if (far != lastFar) { Reference(cam, refAt); lastFar = far; }
                        MirrorHdGroundFx.DebugMode = mode;
                        gfx.Draw(cam, 0, 0, 0, 0, 0.5f, Vector3.right, 0.5f, 0, false);
                        var red = Grab(cam, rt, tex);
                        long r = 0, c = 0, h = 0, e = 0;
                        for (int k = 0; k < red.Length; k++)
                        {
                            if (refAt[k]) { r++; if (red[k]) c++; else h++; }
                            else if (red[k]) e++;
                        }
                        refSum[mi] += r; cover[mi] += c; hole[mi] += h; extra[mi] += e;
                        float hf = r > 0 ? (float)h / r : 0;
                        if (views <= 3) L($"  view {views} ({F(pl.x)}, {F(pl.y)}) yaw {F(yaw)} pitch {F(pitch)} | {name}: terrain {r}, hole {h}, outside {e}");
                        if (hf > worst[mi]) { worst[mi] = hf; worstAt[mi] = $"place ({F(pl.x)}, {F(pl.y)}) yaw {F(yaw)} pitch {F(pitch)}: {h} of {r} terrain pixels"; }
                    }
                    // control: mask stays on in the shader globals, no draw this frame -> no mask pixel (no stale draws)
                    MirrorHdGroundFx.DebugMode = 0;
                    Shader.SetGlobalVector("_DFGfxDebug", new Vector4(1, 0, 0, 0));
                    var none = Grab(cam, rt, tex); long cv = 0, cOn = 0; int y0 = H, y1 = -1; Color32 sample = default;
                    var cpx = tex.GetPixels32();
                    for (int k = 0; k < none.Length; k++) if (none[k]) { cv++; if (refAt[k]) cOn++; y0 = Mathf.Min(y0, k / W); y1 = Mathf.Max(y1, k / W); sample = cpx[k]; }
                    control += cv; if (cv > 0 || views <= 3) L($"  view {views} control: {cv} mask pixels ({cOn} on terrain), rows {y0}..{y1}, e.g. {sample}");

                    Shader.SetGlobalVector("_DFGfxDebug", Vector4.zero);
                }
        L($"{views} views ({W}x{H}, fov 60, camera 3.5 m over the ground, 4 places x 4 headings x 3 pitches)");
        for (int mi = 0; mi < modes.Length; mi++)
            L($"{modes[mi].name}: terrain pixels {refSum[mi]}, covered {cover[mi]} ({F(100f * cover[mi] / Mathf.Max(1, refSum[mi]))} %), HOLE {hole[mi]} ({F(100f * hole[mi] / Mathf.Max(1, refSum[mi]))} %), " +
              $"outside the terrain reference {extra[mi]}; worst view {F(100f * worst[mi])} %{(worstAt[mi] != null ? " at " + worstAt[mi] : "")}");
        L($"control (mask on, no draw): {control} mask pixels");
        Object.DestroyImmediate(rt);
    }

    // pixels whose ray hits the terrain inside the far plane (view depth), pixel centres as the rasteriser samples them
    static void Reference(Camera cam, bool[] at)
    {
        var fwd = cam.transform.forward; var o = cam.transform.position; float far = cam.farClipPlane;
        float reach = far * 2f;
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++)
            {
                var ray = cam.ViewportPointToRay(new Vector3((x + 0.5f) / W, (y + 0.5f) / H, 0));
                at[y * W + x] = Physics.Raycast(ray, out var hit, reach) && Vector3.Dot(hit.point - o, fwd) < far * 0.995f;
            }
    }

    static bool[] Grab(Camera cam, RenderTexture rt, Texture2D tex)
    {
        cam.Render();
        RenderTexture.active = rt; tex.ReadPixels(new Rect(0, 0, W, H), 0, 0); tex.Apply(); RenderTexture.active = null;
        var px = tex.GetPixels32(); var red = new bool[px.Length];
        for (int k = 0; k < px.Length; k++) red[k] = px[k].g >= 250 && px[k].r <= 6 && px[k].b <= 6;   // the mask is pure green (0, 1, 0)
        return red;
    }
}
#endif
