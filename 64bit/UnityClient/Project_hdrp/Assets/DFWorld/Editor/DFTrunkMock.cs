// Mock-up only (nothing saved): one Gaia tree with its trunk widened to the Darkfall trunk collision profile, before/after shots.
// -executeMethod DFTrunkMock.Run -dfScene <scene> -dfTree x,z -dfProfile <json [[h, r], ...]> -dfTag <name>
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFTrunkMock
{
    static readonly Regex Bark = new Regex("Bark|Trunk|Wood|Stem", RegexOptions.IgnoreCase);

    public static void Run()
    {
        var a = Environment.GetCommandLineArgs();
        string scene = "Assets/DFWorld/Scenes/S18.unity", prof = null, tag = "trunkmock"; Vector2 at = Vector2.zero;
        for (int i = 0; i < a.Length - 1; i++)
        {
            if (a[i] == "-dfScene") scene = a[i + 1];
            if (a[i] == "-dfProfile") prof = a[i + 1];
            if (a[i] == "-dfTag") tag = a[i + 1];
            if (a[i] == "-dfTree") { var p = a[i + 1].Split(','); at = new Vector2(float.Parse(p[0], CultureInfo.InvariantCulture), float.Parse(p[1], CultureInfo.InvariantCulture)); }
        }
        var df = Regex.Matches(File.ReadAllText(prof), @"\[\s*([-0-9.eE]+)\s*,\s*([-0-9.eE]+)\s*\]")
            .Cast<Match>().Select(m => new Vector2(float.Parse(m.Groups[1].Value, CultureInfo.InvariantCulture), float.Parse(m.Groups[2].Value, CultureInfo.InvariantCulture))).ToList();
        EditorSceneManager.OpenScene(scene);

        // the terrain tree instance nearest the Darkfall placement
        Terrain terrain = null; int best = -1; float bd = 1e9f; Vector3 basePos = default;
        foreach (var t in UnityEngine.Object.FindObjectsByType<Terrain>(FindObjectsSortMode.None))
        {
            var td = t.terrainData; var ti = td.treeInstances;
            for (int i = 0; i < ti.Length; i++)
            {
                var w = t.transform.position + Vector3.Scale(ti[i].position, td.size);
                float d = (new Vector2(w.x, w.z) - at).sqrMagnitude;
                if (d < bd) { bd = d; best = i; terrain = t; basePos = w; }
            }
        }
        var data = UnityEngine.Object.Instantiate(terrain.terrainData); terrain.terrainData = data; // in-memory copy
        var inst = data.treeInstances[best]; var prefab = data.treePrototypes[inst.prototypeIndex].prefab;
        Debug.Log($"[TrunkMock] tree {prefab.name} at {basePos} (off {Mathf.Sqrt(bd):F2} m) height x{inst.heightScale:F2} width x{inst.widthScale:F2}");

        var cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>(); cam.farClipPlane = 3000; cam.fieldOfView = 50;
        var away = new Vector3(2330 - at.x, 0, -1600 - at.y).normalized;
        var shots = new[] { ("near", 16f, 1.8f, 5f), ("mid", 34f, 4f, 14f), ("far", 70f, 8f, 26f) };
        void Shoot(string phase)
        {
            foreach (var (n, dist, eye, look) in shots)
            {
                var p = basePos + away * dist; p.y = terrain.SampleHeight(p) + terrain.transform.position.y + eye;
                cam.transform.position = p; cam.transform.LookAt(basePos + Vector3.up * look);
                DFWorldGen.RenderShot(cam, Path.Combine(DFWorldGen.ShotRoot, $"{tag}_{n}_{phase}.png"));
            }
        }
        Shoot("before");

        // swap the terrain instance for a GameObject copy whose meshes we can bend
        var list = data.treeInstances.ToList(); list.RemoveAt(best); data.SetTreeInstances(list.ToArray(), false);
        var go = UnityEngine.Object.Instantiate(prefab);
        go.transform.SetPositionAndRotation(basePos, Quaternion.Euler(0, inst.rotation * Mathf.Rad2Deg, 0));
        go.transform.localScale = new Vector3(inst.widthScale, inst.heightScale, inst.widthScale);

        // Gaia's trunk radius per metre of height (bark submeshes, world units)
        var filters = go.GetComponentsInChildren<MeshFilter>().Where(f => f.sharedMesh != null && f.GetComponent<MeshRenderer>()).ToList();
        var buckets = new Dictionary<int, List<float>>(); var axisPts = new List<Vector3>();
        foreach (var f in filters)
        {
            var mats = f.GetComponent<MeshRenderer>().sharedMaterials; var m = f.sharedMesh; var v = m.vertices;
            for (int s = 0; s < m.subMeshCount && s < mats.Length; s++)
            {
                if (mats[s] == null || !Bark.IsMatch(mats[s].name)) continue;
                foreach (int idx in m.GetIndices(s).Distinct())
                {
                    var w = f.transform.TransformPoint(v[idx]); float hw = w.y - basePos.y;
                    if (hw < 2.5f && hw > 0.3f) axisPts.Add(w);
                }
            }
        }
        var axis = axisPts.Count > 0 ? new Vector3(axisPts.Average(p => p.x), 0, axisPts.Average(p => p.z)) : new Vector3(basePos.x, 0, basePos.z);
        foreach (var f in filters)
        {
            var mats = f.GetComponent<MeshRenderer>().sharedMaterials; var m = f.sharedMesh; var v = m.vertices;
            for (int s = 0; s < m.subMeshCount && s < mats.Length; s++)
            {
                if (mats[s] == null || !Bark.IsMatch(mats[s].name)) continue;
                foreach (int idx in m.GetIndices(s).Distinct())
                {
                    var w = f.transform.TransformPoint(v[idx]); int k = Mathf.FloorToInt(w.y - basePos.y);
                    if (k < 0) continue;
                    if (!buckets.TryGetValue(k, out var l)) buckets[k] = l = new List<float>();
                    l.Add(new Vector2(w.x - axis.x, w.z - axis.z).magnitude);
                }
            }
        }
        float Gaia(float h) { int k = Mathf.Clamp(Mathf.FloorToInt(h), 0, 999); for (int d = 0; d < 6; d++) { if (buckets.TryGetValue(k - d, out var l)) return Median(l); if (buckets.TryGetValue(k + d, out l)) return Median(l); } return 0; }
        float Df(float h)
        {
            if (h <= df[0].x) return df[0].y; if (h >= df[df.Count - 1].x) return 0;
            for (int i = 1; i < df.Count; i++) if (h <= df[i].x) return Mathf.Lerp(df[i - 1].y, df[i].y, (h - df[i - 1].x) / Mathf.Max(0.001f, df[i].x - df[i - 1].x));
            return 0;
        }
        var log = string.Join(" ", new[] { 1f, 3f, 6f, 10f, 15f, 20f, 30f }.Select(h => $"{h}m gaia {Gaia(h):F2} df {Df(h):F2}"));
        Debug.Log($"[TrunkMock] radius: {log}  (bark verts {buckets.Values.Sum(l => l.Count)})");

        // push every vertex out from the trunk axis by the missing radius at its height: trunk matches, branches stay attached
        foreach (var f in filters)
        {
            var m = UnityEngine.Object.Instantiate(f.sharedMesh); var v = m.vertices;
            for (int i = 0; i < v.Length; i++)
            {
                var w = f.transform.TransformPoint(v[i]); float h = w.y - basePos.y;
                float d = Mathf.Max(0, Df(Mathf.Max(0.5f, h)) - Gaia(Mathf.Max(0.5f, h)));
                var r = new Vector2(w.x - axis.x, w.z - axis.z); if (d <= 0 || r.magnitude < 1e-3f) continue;
                r = r.normalized * d; w.x += r.x; w.z += r.y; v[i] = f.transform.InverseTransformPoint(w);
            }
            m.vertices = v; m.RecalculateBounds(); f.sharedMesh = m;
        }
        foreach (var g in go.GetComponentsInChildren<LODGroup>()) g.RecalculateBounds();
        Shoot("after");
    }

    static float Median(List<float> l) { var s = l.OrderBy(x => x).ToList(); return s[s.Count / 2]; }
}
