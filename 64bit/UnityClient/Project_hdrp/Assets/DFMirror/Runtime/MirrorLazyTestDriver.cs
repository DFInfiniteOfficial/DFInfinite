// Round 2 (chars, 2026-10-26): play-mode check of the LAZY character / part libraries. Only with -dfMirrorLazyTest <outDir>
// and a PRIVATE -dfMirrorName (editor play mode in batch: DFMirrorLazyTest.PlayTest, or a -batchmode player). A fake client
// publishes a crowd of 30 mixed models (bind pose from Tools\out\characters\<model>.json, outfits from Tools\out\outfits.json)
// from the first frame; the driver logs per frame how many are still placeholders, the frame times while the models stream in
// (Resources.LoadAsync per model), the time until every actor is real, memory / loaded objects before and after, a PNG, then exits.
using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using DFMirror;
using UnityEngine;
using UnityEngine.Profiling;

[DefaultExecutionOrder(-2000)]
public class MirrorLazyTestDriver : MonoBehaviour
{
    [RuntimeInitializeOnLoadMethod(RuntimeInitializeLoadType.AfterSceneLoad)]
    static void Init()
    {
        if (MirrorArgs.Get("-dfMirrorLazyTest") == null || FindFirstObjectByType<MirrorLazyTestDriver>()) return;
        new GameObject("DFMirror Lazy Test").AddComponent<MirrorLazyTestDriver>();
    }

#pragma warning disable 0649
    [Serializable] class BoneJ { public string name; public int parent; public float[] pos; public float[] rot; }
    [Serializable] class CharJ { public string model; public BoneJ[] bones; }
    [Serializable] class TexJ { public int material; public string name; }
    [Serializable] class OutfitPartJ { public string mesh, shader; public int partIndex, bone; public bool attached; public float[] t, r; public TexJ[] textures; }
    [Serializable] class OutfitJ { public string model, name; public OutfitPartJ[] parts; }
    [Serializable] class OutfitsJ { public OutfitJ[] outfits; }
#pragma warning restore 0649

    static readonly string[] Crowd =
    {
        "hum_m", "hum_f", "alfar_m", "alfar_f", "mirdain_m", "mirdain_f", "mahirim_m", "mahirim_f", "ork_m", "ork_f", "dwarf_m", "dwarf_f",
        "horse", "wolf", "goblin_fighter", "skeleton_warrior", "troll", "ogre", "npc_human_normal_m_01", "npc_ork_normal_m_01",
        "battlehorn", "eradan", "death_pig", "shulgan_drake", "dire_zombie", "zombie_01", "spider_giant", "bear_brown", "minotaur", "human_man_at_arms",
    };

    MirrorFakeWriter writer;
    string outDir, mapping;
    double t;

    static string ToolsOut => DFPaths.ToolsOut;

    static float[] Floats(IEnumerable<float> f) => f.ToArray();

    static Quaternion YawPitchRoll(float rx, float ry, float rz)
    {
        float x = rx * .5f, y = ry * .5f, z = rz * .5f;
        float sx = Mathf.Sin(x), cx = Mathf.Cos(x), sy = Mathf.Sin(y), cy = Mathf.Cos(y), sz = Mathf.Sin(z), cz = Mathf.Cos(z);
        return Quaternion.Normalize(new Quaternion(cy * sx * cz + sy * cx * sz, sy * cx * cz - cy * sx * sz, cy * cx * sz - sy * sx * cz, cy * cx * cz + sy * sx * sz));
    }

    void Awake()
    {
        outDir = MirrorArgs.Get("-dfMirrorLazyTest");
        mapping = MirrorArgs.Get("-dfMirrorName");
        if (string.IsNullOrEmpty(mapping) || string.Equals(mapping, MirrorProtocol.MappingName, StringComparison.OrdinalIgnoreCase))
        { Debug.LogError("[DFMirror] LAZYPLAY refuses to run without a private -dfMirrorName"); Finish(2); enabled = false; return; }
        Directory.CreateDirectory(outDir);
        writer = new MirrorFakeWriter(mapping) { fov = 60, near = 0.3f, far = 4000, orbitSeconds = 1e9, radius = 12, height = 3.5, lookHeight = 1.0 };
        writer.centerX = 3060.8; writer.centerZ = -1583.1;
        writer.GroundY = (x, z) =>
        {
            foreach (var tt in Terrain.activeTerrains)   // the fixed test scene is in Darkfall coordinates (no origin shift near the test spot)
            {
                var p = tt.transform.position; var s = tt.terrainData.size;
                if (x >= p.x && x <= p.x + s.x && z >= p.z && z <= p.z + s.z) return tt.SampleHeight(new Vector3((float)x, 0, (float)z)) + p.y;
            }
            return 226;
        };
        writer.centerY = writer.GroundY(writer.centerX, writer.centerZ);
        var outfits = File.Exists(Path.Combine(ToolsOut, "outfits.json")) ? JsonUtility.FromJson<OutfitsJ>(File.ReadAllText(Path.Combine(ToolsOut, "outfits.json"))).outfits : new OutfitJ[0];
        const float inch = 1 / 0.0254f;
        for (int i = 0; i < Crowd.Length; i++)
        {
            var path = Path.Combine(ToolsOut, "characters", Crowd[i] + ".json");
            if (!File.Exists(path)) { Debug.LogError("[DFMirror] LAZYPLAY no json for " + Crowd[i]); continue; }
            var c = JsonUtility.FromJson<CharJ>(File.ReadAllText(path));
            int nb = c.bones.Length;
            var fc = new MirrorFakeWriter.FakeCharacter { model = Crowd[i], kind = i < 12 ? 2u : 3u, x = writer.centerX + (i % 6 - 2.5) * 2.2, z = writer.centerZ + (i / 6) * 2.4 - 2, yawDegrees = (i * 47) % 360 - 180, animate = true };
            fc.refPos = new float[nb * 3]; fc.refRot = new float[nb * 4]; fc.boneNames = new string[nb];
            for (int b = 0; b < nb; b++)
            {
                var q = Quaternion.Normalize(new Quaternion(c.bones[b].rot[0], c.bones[b].rot[1], c.bones[b].rot[2], c.bones[b].rot[3]));
                if (b == 0) q = Quaternion.Inverse(q);   // root: inverse of the authored quaternion (as the importer / client)
                for (int k = 0; k < 3; k++) fc.refPos[3 * b + k] = c.bones[b].pos[k];
                fc.refRot[4 * b] = q.x; fc.refRot[4 * b + 1] = q.y; fc.refRot[4 * b + 2] = q.z; fc.refRot[4 * b + 3] = q.w;
                fc.boneNames[b] = c.bones[b].name;
            }
            var o = outfits.FirstOrDefault(x => x.model == Crowd[i] && x.name == (i % 2 == 0 ? "banded" : "plate"));
            if (o != null)
                for (int k = 0; k < o.parts.Length; k++)
                {
                    var p = o.parts[k];
                    var q = new MirrorPartState { meshName = "mesh/" + p.mesh, shaderName = p.shader, materialCount = 1, qw = 1, sx = 1, sy = 1, sz = 1 };
                    if (p.attached)
                    {
                        var r = YawPitchRoll(p.r[0], p.r[1], p.r[2]);
                        q.sourceObjectId = 90000 + (ulong)i * 100 + (ulong)k; q.attachBone = p.bone;
                        q.flags = MirrorProtocol.PartVisible | MirrorProtocol.PartAttachedObject | MirrorProtocol.PartBoneAttached;
                        q.px = p.t[0] * inch; q.py = p.t[1] * inch; q.pz = p.t[2] * inch; q.qx = r.x; q.qy = r.y; q.qz = r.z; q.qw = r.w; q.sx = q.sy = q.sz = inch;
                    }
                    else { q.partIndex = (uint)p.partIndex; q.attachBone = -1; q.flags = MirrorProtocol.PartVisible | MirrorProtocol.PartSkinned; }
                    if (p.textures != null) foreach (var tx in p.textures) q.AddTexture((uint)tx.material, tx.name);
                    fc.parts.Add(q);
                }
            writer.characters.Add(fc);
        }
        Debug.Log($"[DFMirror] LAZYPLAY writer on {mapping}, {writer.characters.Count} actors");
    }

    void Start() { if (writer != null) StartCoroutine(Run()); }

    static string Mem()
    {
        long mb = 1 << 20;
        var meshes = Resources.FindObjectsOfTypeAll<Mesh>(); var texs = Resources.FindObjectsOfTypeAll<Texture2D>();
        return $"meshes {meshes.Length} ({meshes.Sum(m => Profiler.GetRuntimeMemorySizeLong(m)) / mb} MB), textures {texs.Length} ({texs.Sum(x => Profiler.GetRuntimeMemorySizeLong(x)) / mb} MB), " +
               $"allocated {Profiler.GetTotalAllocatedMemoryLong() / mb} MB, reserved {Profiler.GetTotalReservedMemoryLong() / mb} MB, mono {Profiler.GetMonoUsedSizeLong() / mb} MB";
    }

    IEnumerator Run()
    {
        var reader = MirrorReader.Instance;
        // warm the INDEX only (what MirrorWorldStreamer does under the cover)
        var sw = System.Diagnostics.Stopwatch.StartNew();
        MirrorCharacterLibrary.Find(""); var lib = MirrorPartLibrary.Instance;
        long indexMs = sw.ElapsedMilliseconds;
        for (int i = 0; i < 10; i++) yield return null;   // settle (scene, shaders) with no actors published yet
        string before = Mem();
        var dts = new List<float>(); int firstAllReal = -1; float tAllReal = -1; float t0 = Time.realtimeSinceStartup;
        int frames = 0, maxPlaceholders = 0;
        while (Time.realtimeSinceStartup - t0 < 40)
        {
            writer.WriteFrame(t, 11f, 0, 0, 0, -1, 0); t += 1 / 60.0;
            yield return null;
            frames++; dts.Add(Time.unscaledDeltaTime * 1000);
            int real = 0, placeholders = 0, waitingParts = 0;
            var root = GameObject.Find("Mirror Actors");
            if (root)
                foreach (Transform a in root.transform)
                {
                    if (!a.gameObject.activeSelf) continue;
                    if (a.GetComponent<MirrorSkeletonDriver>() || (a.GetComponent<MirrorPartSet>() is MirrorPartSet ps && ps.PartsShown > 0)) real++; else placeholders++;
                }
            waitingParts = MirrorPartLibrary.PendingLoads;
            maxPlaceholders = Math.Max(maxPlaceholders, placeholders);
            if (frames % 10 == 1) Debug.Log($"[DFMirror] LAZYPLAY frame {frames}: real {real}, placeholders {placeholders}, pending loads: models {MirrorCharacterLibrary.PendingModels}, parts/textures {waitingParts}, dt {dts[dts.Count - 1]:F1} ms");
            if (firstAllReal < 0 && real >= writer.characters.Count && placeholders == 0 && MirrorCharacterLibrary.PendingModels == 0 && waitingParts == 0)
            { firstAllReal = frames; tAllReal = Time.realtimeSinceStartup - t0; }
            if (firstAllReal >= 0 && frames > firstAllReal + 60) break;
        }
        var sorted = dts.OrderBy(x => x).ToArray();
        float P(float q) => sorted.Length == 0 ? 0 : sorted[Mathf.Clamp((int)(q * (sorted.Length - 1)), 0, sorted.Length - 1)];
        Debug.Log($"[DFMirror] LAZYPLAY index load {indexMs} ms; before crowd: {before}");
        Debug.Log($"[DFMirror] LAZYPLAY all {writer.characters.Count} real after {firstAllReal} frames / {tAllReal:F2} s (max placeholders {maxPlaceholders}); " +
                  $"frame ms p50 {P(0.5f):F1} p95 {P(0.95f):F1} p99 {P(0.99f):F1} max {(sorted.Length > 0 ? sorted[sorted.Length - 1] : 0):F1} over {frames} frames; loaded {MirrorCharacterLibrary.LoadedModels} models, {MirrorPartLibrary.LoadedParts} parts, {MirrorPartLibrary.LoadedTextures} textures");
        Debug.Log($"[DFMirror] LAZYPLAY after crowd: {Mem()}");
        var cam = Camera.main ? Camera.main : FindFirstObjectByType<Camera>();
        if (cam)
        {
            var rt = new RenderTexture(1280, 720, 24, RenderTextureFormat.ARGB32);
            var old = cam.targetTexture; cam.targetTexture = rt; cam.Render(); cam.targetTexture = old;
            RenderTexture.active = rt; var tex = new Texture2D(1280, 720, TextureFormat.RGB24, false); tex.ReadPixels(new Rect(0, 0, 1280, 720), 0, 0); tex.Apply(); RenderTexture.active = null;
            File.WriteAllBytes(Path.Combine(outDir, "mirror_r2c08_lazy_play_crowd.png"), tex.EncodeToPNG());
        }
        writer.Dispose(); writer = null;
        Finish(firstAllReal >= 0 ? 0 : 1);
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
