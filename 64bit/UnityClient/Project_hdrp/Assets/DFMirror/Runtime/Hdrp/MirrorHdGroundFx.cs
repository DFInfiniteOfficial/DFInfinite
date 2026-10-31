// HDRP pass 6 (2026-10-30): weather on the terrain surface, to the view distance - blowing snow over the snow ground and wet
// ground in rain (shader DFMirror/HDRP/GroundFx, kept in the build by Resources/DFMirrorGroundFxHD.mat).
// One draw per visible terrain tile with its own heightmap / alphamaps; the shader keeps only the pixels on that terrain, so it
// follows every slope and stops at walls, trees and characters. HDRP pass 8: the draw is a screen-space rectangle (the tile
// box's projection, built in the vertex shader), not the tile box itself - the box's far faces lay beyond the game's 380 m far
// plane and were clipped, leaving a camera-following hole in the layer (proof: DFMirrorGroundFxTest). Per tile: drift = the tile's
// blizzard (Niflheim) or wind over snow ground, wetness = the rain's wetness outside cold land (Niflheim is never wet).
// Wind: two fixed direction layers cross-faded by the wind's angle (a turning wind does not swing the pattern around the
// map), each scrolled downwind by its own wrapped offset. Particles add only the near 3D detail on top.
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.Rendering;

public sealed class MirrorHdGroundFx
{
    public static MirrorHdGroundFx Instance { get; private set; }
    Material mat; Mesh quad, box; bool tried;
    /// <summary>DFMirrorGroundFxTest only: 0 live; 1 = mask, screen rect; 2 = mask, pass-6 tile box; 3 = mask, pass-6 box pulled
    /// inside the far plane (the reverted hdrp7b try). Mask modes draw every visible tile at full strength for this camera only.</summary>
    public static int DebugMode;
    float nextLog; int inView, terrainsSeen; float maxBlizzard; string reason = "";
    class Tile { public readonly MaterialPropertyBlock mpb = new MaterialPropertyBlock(); public Vector4 snowW0, snowW1; public bool ctrl1; public float snowShare, blizzard, cold; public bool known; }
    readonly Dictionary<TerrainData, Tile> tiles = new Dictionary<TerrainData, Tile>();
    readonly float[] offsets = new float[8];
    const float Wrap = 22400f;   // common period of the three noise scales along the wind (70 / 160 / 640 m with their speed ratios)
    public int Drawn { get; private set; }
    public float LastDrift { get; private set; }
    public float LastWet { get; private set; }
    public string State { get; private set; } = "-";

    static readonly int HeightId = Shader.PropertyToID("_HeightTex"), Ctrl0Id = Shader.PropertyToID("_Ctrl0"), Ctrl1Id = Shader.PropertyToID("_Ctrl1"),
        OriginId = Shader.PropertyToID("_TileOrigin"), SizeId = Shader.PropertyToID("_TileSize"), SnowW0Id = Shader.PropertyToID("_SnowW0"), SnowW1Id = Shader.PropertyToID("_SnowW1"),
        FxId = Shader.PropertyToID("_TileFx"), WindAId = Shader.PropertyToID("_DFGfxWindA"), WindBId = Shader.PropertyToID("_DFGfxWindB"), ShiftId = Shader.PropertyToID("_DFGfxShift"),
        NoiseId = Shader.PropertyToID("_Noise"), BoxMinId = Shader.PropertyToID("_TileBoxMin"), BoxMaxId = Shader.PropertyToID("_TileBoxMax"),
        DebugId = Shader.PropertyToID("_DFGfxDebug"), CullId = Shader.PropertyToID("_DFGfxCull");

    public MirrorHdGroundFx() { Instance = this; }
    public void Destroy() { if (Instance == this) Instance = null; }
    /// <summary>Forget the per-tile facts (tests move one terrain between places).</summary>
    public void ResetCache() => tiles.Clear();

    bool Init()
    {
        if (tried) return mat;
        tried = true;
        var tmpl = Resources.Load<Material>("DFMirrorGroundFxHD");
        var sh = tmpl ? tmpl.shader : Shader.Find("DFMirror/HDRP/GroundFx");
        if (!sh || !sh.isSupported) { Debug.LogWarning("[DFMirror] ground fx: shader DFMirror/HDRP/GroundFx missing - no blowing snow / wet ground layer"); return false; }
        mat = new Material(sh) { name = "dfm ground fx (runtime)" };
        mat.SetTexture(NoiseId, MirrorFxTextures.GroundNoise);
        mat.SetFloat(CullId, (float)CullMode.Off);
        // unit quad: the vertex shader places it on the tile's screen rectangle (positions are 0..1 corners, not world space)
        quad = new Mesh { name = "dfm ground fx quad", hideFlags = HideFlags.HideAndDontSave };
        quad.vertices = new[] { new Vector3(0, 0, 0), new Vector3(1, 0, 0), new Vector3(0, 1, 0), new Vector3(1, 1, 0) };
        quad.triangles = new[] { 0, 2, 1, 1, 2, 3 };
        quad.bounds = new Bounds(Vector3.zero, Vector3.one * 1e6f);   // culling uses RenderParams.worldBounds (the tile box)
        Debug.Log("[DFMirror] ground fx: blowing snow + wet ground layer on the terrain (one screen-space draw per visible tile, to the view distance)");
        return true;
    }

    Tile Info(Terrain t, Vector3 offset)
    {
        var d = t.terrainData;
        if (tiles.TryGetValue(d, out var ti) && ti.known) return ti;
        ti = new Tile();
        var layers = d.terrainLayers; int L = layers.Length;
        for (int i = 0; i < Mathf.Min(L, 8); i++)
        {
            var l = layers[i]; if (!l) continue;
            string n = ((l.diffuseTexture ? l.diffuseTexture.name : "") + " " + l.name).ToLowerInvariant();
            if (n.Contains("(frost)")) continue;
            float s = n.Contains("snow") || n.Contains("glacier") ? 1f : n.Contains("ice") ? 0.8f : 0f;
            if (i < 4) ti.snowW0[i] = s; else ti.snowW1[i - 4] = s;
        }
        ti.ctrl1 = d.alphamapTextureCount > 1;
        var c = t.GetPosition() + d.size * 0.5f + offset;
        var cell = MirrorWorldCells.At(c.x, c.z);
        ti.snowShare = cell.snow; ti.blizzard = cell.blizzard; ti.cold = cell.cold;
        ti.known = MirrorRegions.Loaded;
        tiles[d] = ti;
        if (tiles.Count > 400) tiles.Clear();
        return ti;
    }

    /// <summary>Per frame. windDrift = blowing-snow strength over snow ground (wind), blizzardOn x the tile's Niflheim share,
    /// coldStorm = storm over cold land (x the tile's cold share), wet = rain wetness (0..1), wind / windDir from the weather, gust 0..1.</summary>
    public void Draw(Camera cam, float windDrift, float blizzardOn, float coldStorm, float wet, float wind, Vector3 windDir, float gust, float dt, bool covered)
    {
        Drawn = 0; LastDrift = 0; LastWet = 0; inView = 0; terrainsSeen = 0; maxBlizzard = 0;
        DrawInner(cam, windDrift, blizzardOn, coldStorm, wet, wind, windDir, gust, dt, covered);
        StatusLog(cam, windDrift, blizzardOn, coldStorm, wet);
    }

    void DrawInner(Camera cam, float windDrift, float blizzardOn, float coldStorm, float wet, float wind, Vector3 windDir, float gust, float dt, bool covered)
    {
        bool dbg = DebugMode != 0;
        if (!cam) { State = "off"; reason = "no camera"; return; }
        if (!MirrorFx.OnOr("ground_weather_layer", true)) { State = "off"; reason = "ground_weather_layer = 0 in the visuals ini"; return; }
        if (!dbg && windDrift < 0.003f && blizzardOn < 0.003f && coldStorm < 0.003f && wet < 0.003f)
        { State = "idle"; reason = blizzardOn < 0.003f ? "no weather on the ground (wind drift, storm, rain all 0; world_precip off, underwater or underground also give 0)" : "no weather on the ground"; return; }
        if (!Init()) { State = "no shader"; reason = "shader DFMirror/HDRP/GroundFx missing or unsupported"; return; }

        // wind layers: 8 fixed axes, the two around the wind's angle cross-faded; every offset advances (no jump on a switch)
        float speed = Mathf.Lerp(4f, 22f, wind) * Mathf.Lerp(0.8f, 1.3f, gust);
        for (int i = 0; i < 8; i++) offsets[i] = Mathf.Repeat(offsets[i] + speed * dt, Wrap);
        float ang = Mathf.Repeat(Mathf.Atan2(windDir.z, windDir.x) * Mathf.Rad2Deg, 360f) / 45f;
        int ia = Mathf.FloorToInt(ang) % 8, ib = (ia + 1) % 8; float wb = Mathf.SmoothStep(0, 1, ang - Mathf.Floor(ang));
        Vector2 Axis(int i) { float r = i * 45f * Mathf.Deg2Rad; return new Vector2(Mathf.Cos(r), Mathf.Sin(r)); }
        var aa = Axis(ia); var ab = Axis(ib);
        Shader.SetGlobalVector(WindAId, new Vector4(aa.x, aa.y, offsets[ia], wb));
        Shader.SetGlobalVector(WindBId, new Vector4(ab.x, ab.y, offsets[ib], Mathf.Clamp01(gust)));
        var off = MirrorOriginOffset.Get(out _, out _, out _);
        Shader.SetGlobalVector(ShiftId, off);
        Shader.SetGlobalVector(DebugId, dbg ? new Vector4(1, DebugMode - 1, 0, 0) : Vector4.zero);
        mat.SetFloat(CullId, (float)(DebugMode >= 2 ? CullMode.Front : CullMode.Off));
        if (DebugMode >= 2 && !box) { var go = GameObject.CreatePrimitive(PrimitiveType.Cube); box = go.GetComponent<MeshFilter>().sharedMesh; Object.DestroyImmediate(go); }
        float seaY = (float)(MirrorRegions.SeaLevel - off.y);

        // the farthest visible point: the far plane at the frustum's corner rays (farther than the far distance itself)
        float tv = Mathf.Tan(cam.fieldOfView * 0.5f * Mathf.Deg2Rad), th = tv * cam.aspect;
        float reach = cam.farClipPlane * Mathf.Sqrt(1 + tv * tv + th * th);
        var planes = GeometryUtility.CalculateFrustumPlanes(cam);
        var cp = cam.transform.position;
        var rp = new RenderParams(mat) { layer = 26, shadowCastingMode = ShadowCastingMode.Off, receiveShadows = false, camera = dbg ? cam : null };   // layer 26: kept out of the reflection probe (as the flame sheets)
        foreach (var t in MirrorGround.Terrains)
        {
            if (!t || !t.terrainData || !t.drawHeightmap) continue;
            terrainsSeen++;
            var d = t.terrainData;
            var b = d.bounds; var tp = t.GetPosition();
            var center = tp + b.center; var size = b.size + new Vector3(0, 6f, 0);
            var wb3 = new Bounds(center, size);
            if (wb3.SqrDistance(cp) > reach * reach || !GeometryUtility.TestPlanesAABB(planes, wb3)) continue;
            inView++;
            var ti = Info(t, off);
            float drift = Mathf.Clamp01(Mathf.Max(Mathf.Max(blizzardOn * ti.blizzard, coldStorm * ti.cold) * 0.85f, windDrift * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.3f, 0.65f, ti.snowShare))));
            float w = wet * (1 - Mathf.Clamp01(ti.cold));
            if (covered) { drift *= 0.25f; }
            if (dbg) { drift = 1; w = 0; }
            if (drift < 0.003f && w < 0.003f) continue;
            var hm = d.heightmapTexture; var c0 = d.alphamapTextureCount > 0 ? d.GetAlphamapTexture(0) : null;
            if (!hm || !c0) continue;
            var mpb = ti.mpb; mpb.Clear();
            mpb.SetTexture(HeightId, hm); mpb.SetTexture(Ctrl0Id, c0); mpb.SetTexture(Ctrl1Id, ti.ctrl1 ? d.GetAlphamapTexture(1) : c0);
            mpb.SetVector(OriginId, new Vector4(tp.x, tp.y, tp.z, d.size.y * (65535f / 32766f)));
            mpb.SetVector(SizeId, new Vector4(d.size.x, d.size.y, d.size.z, seaY));
            mpb.SetVector(SnowW0Id, ti.snowW0); mpb.SetVector(SnowW1Id, ti.snowW1);
            // the screen rectangle covers this box: the tile box cut to the camera's reach (no pixel beyond it can hold terrain)
            Vector3 bmin = Vector3.Max(wb3.min, cp - Vector3.one * reach), bmax = Vector3.Min(wb3.max, cp + Vector3.one * reach);
            mpb.SetVector(BoxMinId, bmin); mpb.SetVector(BoxMaxId, bmax);
            // a Niflheim tile with no snow layer named as such is still snow ground (share from the region)
            float snowFallback = ti.snowW0 == Vector4.zero && ti.snowW1 == Vector4.zero ? Mathf.Max(ti.blizzard, Mathf.InverseLerp(0.5f, 0.9f, ti.snowShare)) : 0;
            mpb.SetVector(FxId, new Vector4(drift, w, ti.ctrl1 ? 1 : 0, snowFallback));
            rp.matProps = mpb;
            rp.worldBounds = wb3;   // culling / transparent sorting by the tile box, as before
            if (DebugMode >= 2) Graphics.RenderMesh(rp, box, 0, Matrix4x4.TRS(center, Quaternion.identity, size));
            else Graphics.RenderMesh(rp, quad, 0, Matrix4x4.identity);
            Drawn++; LastDrift = Mathf.Max(LastDrift, drift); LastWet = Mathf.Max(LastWet, w); maxBlizzard = Mathf.Max(maxBlizzard, blizzardOn * ti.blizzard);
        }
        State = $"ground layer: {Drawn} tiles, drift {LastDrift:F2}, wet {LastWet:F2}, wind {speed:F0} m/s";
        reason = Drawn > 0 ? "" : terrainsSeen == 0 ? "no terrain loaded" : inView == 0 ? "no terrain tile in view" : "tiles in view have no snow drift / wet ground (region or weather)";
    }

    // HDRP pass 8: one status line every ~15 s, so a live run can be checked from the Player.log
    void StatusLog(Camera cam, float windDrift, float blizzardOn, float coldStorm, float wet)
    {
        if (DebugMode != 0 || !Application.isPlaying) return;
        float now = Time.unscaledTime;
        if (now < nextLog) return;
        nextLog = now + 15f;
        string st = State.StartsWith("ground layer") ? (Drawn > 0 ? "on" : "on, nothing to draw") : State;
        Debug.Log($"[DFMirror] ground fx: {st}; tiles drawn {Drawn} (in view {inView}, loaded {terrainsSeen}), drift {LastDrift:F2}, wet {LastWet:F2}, blizzard {maxBlizzard:F2}; " +
                  $"inputs: wind drift {windDrift:F2}, blizzard on {blizzardOn:F2}, cold storm {coldStorm:F2}, wet {wet:F2}; screen-rect draw, far plane {(cam ? cam.farClipPlane : 0):F0} m" +
                  (reason.Length > 0 ? $"; reason: {reason}" : ""));
    }
}
