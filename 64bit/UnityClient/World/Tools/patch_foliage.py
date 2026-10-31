import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
p = str(dfi.UNITY_WORLD / "Project" / "Assets" / "DFWorld" / "Editor" / "DFWorldGen.cs")
s = open(p, encoding="utf-8").read()


def rep(a, b):
    global s
    assert a in s, a[:80]
    s = s.replace(a, b)


# remember which Darkfall materials use the foliage shaders (treepine / treepinevp)
rep('''            if (isWater && water != null) { outp[name] = water; continue; }''', '''            if (shader.Contains("treepine")) foliageMats.Add(name);
            if (isWater && water != null) { outp[name] = water; continue; }''')
rep('''    // Parses the OBJ written by export.py''', '''    // Darkfall lights foliage cards (treepine*.teq) softly from both sides. URP Lit with culling off lights a card's
    // back with its front normal, so leaves facing away from the sun go almost black. Foliage subsets therefore get
    // normals bent mostly upwards (like grass cards): even, soft lighting from every side.
    static readonly HashSet<string> foliageMats = new HashSet<string>();
    static void SoftenFoliageNormals(Mesh mesh, IList<string> subMats)
    {
        var n = new List<Vector3>(); mesh.GetNormals(n);
        if (n.Count != mesh.vertexCount) { mesh.RecalculateNormals(); mesh.GetNormals(n); }
        bool changed = false;
        for (int i = 0; i < subMats.Count && i < mesh.subMeshCount; i++)
        {
            if (!foliageMats.Contains(subMats[i])) continue;
            foreach (var v in mesh.GetTriangles(i)) { n[v] = Vector3.Normalize(Vector3.Lerp(n[v], Vector3.up, 0.8f)); }
            changed = true;
        }
        if (changed) { mesh.SetNormals(n); mesh.RecalculateTangents(); }
    }

    // Fixes the foliage normals of the Darkfall meshes already imported, in place (asset GUIDs and every tile scene
    // that uses them stay valid). Batch: -executeMethod DFWorldGen.FixFoliageMeshes
    public static void FixFoliageMeshes()
    {
        foreach (var dir in Directory.GetDirectories(ExportRoot))
        {
            var csv = Path.Combine(dir, "materials.csv"); if (!File.Exists(csv)) continue;
            foreach (var line in File.ReadAllLines(csv).Skip(1)) { var f = line.Split(','); if (f.Length > 4 && f[4].ToLowerInvariant().Contains("treepine")) foliageMats.Add(f[0]); }
        }
        var meshes = foliageMats.Select(m => m.Substring(0, m.LastIndexOf("_m"))).Distinct().ToList();
        int done = 0;
        foreach (var name in meshes)
        {
            var mesh = AssetDatabase.LoadAssetAtPath<Mesh>($"{DFShared}/Meshes/{name}.asset");
            if (mesh == null) continue;
            var subMats = Enumerable.Range(0, mesh.subMeshCount).Select(i => $"{name}_m{i}").ToList();
            SoftenFoliageNormals(mesh, subMats); EditorUtility.SetDirty(mesh); done++;
        }
        AssetDatabase.SaveAssets();
        Debug.Log($"[DFWorld] softened foliage normals on {done} Darkfall meshes");
    }

    // Parses the OBJ written by export.py''')
# new builds: apply when the mesh is created
rep('''        if (vn.Count == v.Count) mesh.SetNormals(vn); else mesh.RecalculateNormals();
        mesh.RecalculateBounds(); mesh.RecalculateTangents();''', '''        if (vn.Count == v.Count) mesh.SetNormals(vn); else mesh.RecalculateNormals();
        mesh.RecalculateBounds(); mesh.RecalculateTangents();
        SoftenFoliageNormals(mesh, subMats);''')
open(p, "w", encoding="utf-8").write(s)
print("ok")
