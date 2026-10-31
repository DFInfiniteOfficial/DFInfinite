// Natural Gaia trees -> new game collision (tree pilot, 2026-10-27).
//   Export: every Darkfall tree type that DFWorldGen.NaturalTree maps to a Gaia tree -> the Gaia trunk measured as rings
//           (centre + radius every metre, Darkfall model space = Unity model space, at the scale the generator places it)
//           -> JSON for 64bit\UnityClient\Tools\trees\make_tree_collision.py
//           -executeMethod DFTreeTrunks.Export -dfTiles O13,I23,K13 -dfOut <json>
//   Shot:   render a view with each nearby natural tree's new collision (red rings) and Darkfall's old trunk collision
//           (blue rings, Tools\ref\tree_profiles.txt) drawn as lines, plus the same view without them
//           -executeMethod DFTreeTrunks.Shot -dfScene <scene> -dfPos x,y,z -dfAt x,y,z -dfTag name
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class DFTreeTrunks
{
    static string Arg(string name, string def = null)
    {
        var a = Environment.GetCommandLineArgs();
        for (int i = 0; i < a.Length - 1; i++) if (a[i] == name) return a[i + 1];
        return def;
    }
    static Vector3 V3(string s) { var p = s.Split(','); return new Vector3(float.Parse(p[0], CultureInfo.InvariantCulture), float.Parse(p[1], CultureInfo.InvariantCulture), float.Parse(p[2], CultureInfo.InvariantCulture)); }

    // Trunk rings of a Gaia tree at uniform scale s: bark vertices of the first LOD, per metre the median centre and
    // median distance, up to 3/4 of the tree height or where the trunk ends (too few bark points, thinner than 6 cm).
    // Above 3 m a ring may not widen (branch whorls pull the median out): it keeps the ring below, so the collision
    // follows the trunk up through the crown for arrows / line of sight without swallowing the branches.
    public static List<Vector4> Rings(GameObject prefab, float s)
    {
        var r = Rings(prefab, s, 0.75f, true);
        if (r.Count == 0) r = Rings(prefab, s, 1.5f, false);   // low-poly small trees: all LODs, wider slices
        if (r.Count == 0)   // still nothing: a thin default trunk at the origin rather than no collision at all
        {
            Debug.LogWarning($"[DFTrees] {prefab.name}: no bark rings found, default 0.12 m trunk");
            for (float h = 0.5f; h <= 3.5f; h += 1) r.Add(new Vector4(h, 0, 0, 0.12f * s));
        }
        return r;
    }

    static List<Vector4> Rings(GameObject prefab, float s, float half, bool lod0Only)
    {
        var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab);
        go.transform.SetPositionAndRotation(Vector3.zero, Quaternion.identity); go.transform.localScale = Vector3.one * s;
        var lod = go.GetComponentInChildren<LODGroup>();
        var rends = lod0Only && lod != null && lod.GetLODs().Length > 0 ? lod.GetLODs()[0].renderers.OfType<MeshRenderer>().ToArray() : go.GetComponentsInChildren<MeshRenderer>();
        var bark = new List<Vector3>();
        foreach (var r in rends)
        {
            var f = r.GetComponent<MeshFilter>(); if (f == null || f.sharedMesh == null) continue;
            var m = f.sharedMesh; var v = m.vertices; var mats = r.sharedMaterials;
            for (int k = 0; k < m.subMeshCount && k < mats.Length; k++)
                if (mats[k] != null && DFWorldGen.IsBark(mats[k].name))
                    foreach (int i in m.GetIndices(k).Distinct()) bark.Add(f.transform.TransformPoint(v[i]));
        }
        UnityEngine.Object.DestroyImmediate(go);
        var rings = new List<Vector4>(); float prev = -1, top = bark.Count > 0 ? bark.Max(p => p.y) : 0;
        Vector2 c0 = Vector2.zero; int miss = 0;
        for (float h = 0.5f; h < top * 0.75f; h += 1f)
        {
            var pts = bark.Where(p => Mathf.Abs(p.y - h) < half).ToList();
            if (pts.Count < 6) { if (++miss >= 3) break; continue; }   // low-poly trunks: a sparse slice is not the end
            miss = 0;
            // centre: the bark points nearest the previous centre (the trunk), not the whole whorl
            if (rings.Count > 0) { var cp = c0; pts = pts.OrderBy(p => new Vector2(p.x - cp.x, p.z - cp.y).sqrMagnitude).Take(Mathf.Max(6, pts.Count / 3)).ToList(); }
            float cx = Median(pts.Select(p => p.x)), cz = Median(pts.Select(p => p.z));
            if (rings.Count > 0)   // a trunk leans gently: at most 0.15 m (or a third of its radius) per metre, never jumps onto a branch
            {
                var step = Vector2.ClampMagnitude(new Vector2(cx, cz) - c0, Mathf.Max(0.15f, prev / 3)); cx = c0.x + step.x; cz = c0.y + step.y;
            }
            float r = Median(pts.Select(p => new Vector2(p.x - cx, p.z - cz).magnitude));
            if (prev > 0 && h > 3) r = Mathf.Min(r, prev);
            if (r < 0.06f) break;
            rings.Add(new Vector4(h, cx, cz, r)); prev = r; c0 = new Vector2(cx, cz);
        }
        // even the smallest tree blocks at least to head height + a bit (thin low-poly tops end the scan early)
        if (rings.Count > 0) { var last = rings[rings.Count - 1]; for (float h = last.x + 1; h <= 3.5f; h += 1) rings.Add(new Vector4(h, last.y, last.z, Mathf.Max(0.06f, last.w))); }
        return rings;
    }
    static float Median(IEnumerable<float> xs) { var o = xs.OrderBy(x => x).ToList(); return o.Count == 0 ? 0 : o[o.Count / 2]; }

    public static void Export()
    {
        var tl = Arg("-dfTiles", "all");   // "all" = every exported tile
        var tiles = tl == "all" ? Directory.GetDirectories(DFWorldGen.ExportRoot).Select(Path.GetFileName).Where(t => File.Exists(Path.Combine(DFWorldGen.ExportRoot, t, "placements.csv"))).ToArray() : tl.Split(','); var outp = Arg("-dfOut", DFPaths.Combine(DFPaths.UnityTools, "trees", "pilot_trunks.json"));
        var types = new SortedDictionary<string, (string xml, GameObject prefab, float s, float dfH)>();
        foreach (var t in tiles)
            foreach (var line in File.ReadAllLines(Path.Combine(DFWorldGen.ExportRoot, t.Trim(), "placements.csv")).Skip(1))
            {
                var f = line.Split(','); if (f[0] != "tree" || types.ContainsKey(f[1])) continue;
                var nat = DFWorldGen.NaturalTree(f[1]); if (nat == null) continue;
                float dfH = float.Parse(f[15], CultureInfo.InvariantCulture) - float.Parse(f[12], CultureInfo.InvariantCulture);
                types[f[1]] = (f[18], nat, DFWorldGen.NaturalScale(nat, dfH), dfH);
            }
        var sb = new StringBuilder("{\"types\": {\n"); int n = 0;
        foreach (var kv in types)
        {
            var rings = Rings(kv.Value.prefab, kv.Value.s);
            sb.Append(n++ > 0 ? ",\n" : "").Append($"  \"{kv.Key}\": {{\"source_xml\": \"{kv.Value.xml}\", \"unity_tree\": \"{kv.Value.prefab.name}\", \"scale\": {kv.Value.s.ToString("F3", CultureInfo.InvariantCulture)}, \"darkfall_height\": {kv.Value.dfH.ToString("F1", CultureInfo.InvariantCulture)}, \"parts\": [{{\"kind\": \"trunk\", \"rings\": [");
            sb.Append(string.Join(", ", rings.Select(r => string.Format(CultureInfo.InvariantCulture, "[{0:F2}, {1:F3}, {2:F3}, {3:F3}]", r.x, r.y, r.z, r.w))));
            sb.Append("]}]}");
            Debug.Log($"[DFTrees] {kv.Key} -> {kv.Value.prefab.name} x{kv.Value.s:F2} (Darkfall {kv.Value.dfH:F0} m): {rings.Count} rings, r0 {(rings.Count > 0 ? rings[0].w : 0):F2} m");
        }
        sb.Append("\n}}\n");
        Directory.CreateDirectory(Path.GetDirectoryName(outp)); File.WriteAllText(outp, sb.ToString());
        Debug.Log($"[DFTrees] {types.Count} types -> {outp}");
    }

    static Mesh RingLines(List<Vector4> rings, int sides = 12)
    {
        var v = new List<Vector3>(); var idx = new List<int>();
        foreach (var r in rings)
        {
            int b = v.Count;
            for (int i = 0; i < sides; i++) { float a = i * Mathf.PI * 2 / sides; v.Add(new Vector3(r.y + Mathf.Cos(a) * r.w, r.x, r.z + Mathf.Sin(a) * r.w)); }
            for (int i = 0; i < sides; i++) { idx.Add(b + i); idx.Add(b + (i + 1) % sides); }
        }
        for (int k = 0; k + 1 < rings.Count; k++) for (int i = 0; i < sides; i += 3) { idx.Add(k * sides + i); idx.Add((k + 1) * sides + i); }
        var m = new Mesh(); m.SetVertices(v); m.SetIndices(idx, MeshTopology.Lines, 0); return m;
    }

    public static void Shot()
    {
        var scene = Arg("-dfScene"); var pos = V3(Arg("-dfPos")); var at = V3(Arg("-dfAt")); var tag = Arg("-dfTag", "trees");
        EditorSceneManager.OpenScene(scene);
        var tile = Path.GetFileNameWithoutExtension(scene);
        var red = new Material(Shader.Find("Universal Render Pipeline/Unlit")); red.SetColor("_BaseColor", new Color(1f, 0.1f, 0.05f));
        var blue = new Material(Shader.Find("Universal Render Pipeline/Unlit")); blue.SetColor("_BaseColor", new Color(0.1f, 0.4f, 1f));
        var cache = new Dictionary<string, List<Vector4>>(); var overlay = new GameObject("collision overlay"); int shown = 0;
        foreach (var line in File.ReadAllLines(Path.Combine(DFWorldGen.ExportRoot, tile, "placements.csv")).Skip(1))
        {
            var f = line.Split(','); if (f[0] != "tree") continue;
            var p = new Vector3(float.Parse(f[3], CultureInfo.InvariantCulture), float.Parse(f[4], CultureInfo.InvariantCulture), float.Parse(f[5], CultureInfo.InvariantCulture));
            if ((new Vector2(p.x, p.z) - new Vector2(at.x, at.z)).magnitude > 70) continue;
            var nat = DFWorldGen.NaturalTree(f[1]); if (nat == null) continue;
            var rot = Quaternion.Euler(0, new Quaternion(float.Parse(f[6], CultureInfo.InvariantCulture), float.Parse(f[7], CultureInfo.InvariantCulture), float.Parse(f[8], CultureInfo.InvariantCulture), float.Parse(f[9], CultureInfo.InvariantCulture)).eulerAngles.y, 0);
            if (!cache.TryGetValue(f[1], out var rings))
            {
                float dfH = float.Parse(f[15], CultureInfo.InvariantCulture) - float.Parse(f[12], CultureInfo.InvariantCulture);
                cache[f[1]] = rings = Rings(nat, DFWorldGen.NaturalScale(nat, dfH));
            }
            void Add(List<Vector4> rs, Material m)
            {
                if (rs == null || rs.Count == 0) return;
                var g = new GameObject("c"); g.transform.SetParent(overlay.transform); g.transform.SetPositionAndRotation(p, rot);
                g.AddComponent<MeshFilter>().sharedMesh = RingLines(rs); g.AddComponent<MeshRenderer>().sharedMaterial = m;
            }
            Add(rings, red);
            var old = DFWorldGen.TrunkProfilePublic(f[1]); if (old != null) Add(old.ToList(), blue);
            shown++;
        }
        var cam = Camera.main ?? UnityEngine.Object.FindFirstObjectByType<Camera>(); cam.farClipPlane = 3000; cam.fieldOfView = 55;
        cam.transform.position = pos; cam.transform.LookAt(at);
        DFWorldGen.RenderShot(cam, Path.Combine(DFPaths.EnsureDir(DFPaths.Combine(DFPaths.Screenshots, "trees")), tag + "_collision.png"));
        overlay.SetActive(false);
        DFWorldGen.RenderShot(cam, Path.Combine(DFPaths.EnsureDir(DFPaths.Combine(DFPaths.Screenshots, "trees")), tag + "_plain.png"));
        Debug.Log($"[DFTrees] {tag}: {shown} natural trees with collision drawn");
    }
}
