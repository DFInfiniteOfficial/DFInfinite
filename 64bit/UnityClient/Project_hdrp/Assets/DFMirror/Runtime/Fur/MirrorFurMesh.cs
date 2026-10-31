// Shell-fur geometry (2026-10-27): the fur mesh of one body part submesh and its armour coverage.
//  - Build: the submesh's triangles that carry fur (fur map R > 0 somewhere on them), subdivided (each level splits every
//    triangle in 4; midpoints are pushed onto the Phong surface of the welded normals so the low-poly Darkfall bodies get a
//    rounder fur silhouette), skin weights blended per midpoint (top 4), extrusion normal = the normal welded across every
//    naked body part of the model (no cracks at UV seams or between head / torso / arms / legs).
//    uv1.x = length factor (bone region factors by skin weight * fur-map taper), uv1.y = coverage (1 = free).
//  - Coverage: for every fur vertex a short ray along its extrusion normal (started a little below the skin) against the
//    actor's armour in the body's bind space - rigid attached pieces (boots, gloves, helmets, pads, girdles ...) mapped
//    through their attach bone, swapped skinned sections (torso02, robes) as they are. Fur is cut to the free distance
//    (minus a gap), so nothing grows through armour; vertices next to cut ones are shortened too (short tufts at edges).
//    Results are cached per (fur mesh, armour signature): thirty identically dressed actors share one mesh.
using System.Collections.Generic;
using UnityEngine;
using UnityEngine.Rendering;

public sealed class MirrorFurMesh
{
    public Mesh mesh;
    public Vector3[] pos, nrm;
    public float[] len;            // length factor per vertex (before coverage)
    public BoneWeight[] weights;
    public int[] tris;
    public float meshUnitsPerUv;   // average body size of one uv unit (mesh units, inches for Darkfall characters)
    public int finTriCount;
    public Vector2[] uv1;
    public string key;

    static readonly Dictionary<string, MirrorFurMesh> cache = new Dictionary<string, MirrorFurMesh>();
    static readonly Dictionary<string, Mesh> coveredCache = new Dictionary<string, Mesh>();
    public static int CoverageBuilds, CoverageRays; public static double CoverageMs, BuildMs;

    public static void ClearCache()
    {
        foreach (var m in cache.Values) if (m.mesh) Kill(m.mesh);
        foreach (var m in coveredCache.Values) if (m) Kill(m);
        cache.Clear(); coveredCache.Clear(); welds.Clear();
    }

    static void Kill(Object o) { if (Application.isPlaying) Object.Destroy(o); else Object.DestroyImmediate(o); }

    // ------------------------------------------------------------------ welded normals per model
    static readonly Dictionary<string, Dictionary<Vector3Int, Vector3>> welds = new Dictionary<string, Dictionary<Vector3Int, Vector3>>();
    static Vector3Int Q(Vector3 p) => new Vector3Int(Mathf.RoundToInt(p.x * 50), Mathf.RoundToInt(p.y * 50), Mathf.RoundToInt(p.z * 50));

    public static Dictionary<string, Dictionary<Vector3Int, Vector3>> Welds => welds;

    /// <summary>Normal sums at every vertex position of the model's naked body meshes (mesh space is shared by all parts).</summary>
    public static Dictionary<Vector3Int, Vector3> WeldFor(string model, IEnumerable<Mesh> bodyMeshes)
    {
        if (welds.TryGetValue(model, out var w)) return w;
        w = new Dictionary<Vector3Int, Vector3>();
        var seen = new HashSet<string>();
        foreach (var m in bodyMeshes)
        {
            if (!m || !m.isReadable || !seen.Add(Stem(m.name))) continue;
            var v = m.vertices; var n = m.normals;
            if (n == null || n.Length != v.Length) continue;
            for (int i = 0; i < v.Length; i++) { var k = Q(v[i]); w.TryGetValue(k, out var s); w[k] = s + n[i]; }
        }
        welds[model] = w;
        return w;
    }

    public static string Stem(string meshName)
    {
        if (string.IsNullOrEmpty(meshName)) return "";
        int s = Mathf.Max(meshName.LastIndexOf('/'), meshName.LastIndexOf('\\'));
        var b = s >= 0 ? meshName.Substring(s + 1) : meshName;
        int d = b.IndexOf('.');
        return (d > 0 ? b.Substring(0, d) : b).ToLowerInvariant();
    }

    // ------------------------------------------------------------------ build
    public static MirrorFurMesh Get(Mesh src, int submesh, Texture2D map, MirrorFurProfile prof, Transform[] bones, Dictionary<Vector3Int, Vector3> weld, int subdiv)
    {
        string key = $"{src.GetInstanceID()}|{submesh}|{map.GetInstanceID()}|{subdiv}|{prof.model}";
        if (cache.TryGetValue(key, out var fm) && fm.mesh) return fm;
        var t0 = System.Diagnostics.Stopwatch.StartNew();
        fm = Build(src, submesh, map, prof, bones, weld, subdiv);
        BuildMs += t0.Elapsed.TotalMilliseconds;
        if (fm != null) fm.key = key;
        cache[key] = fm;
        return fm;
    }

    static float Mask(Texture2D map, Vector2 uv) => map.isReadable ? map.GetPixelBilinear(uv.x, uv.y).r : 1f;

    static MirrorFurMesh Build(Mesh src, int submesh, Texture2D map, MirrorFurProfile prof, Transform[] bones, Dictionary<Vector3Int, Vector3> weld, int subdiv)
    {
        if (!src || !src.isReadable || submesh >= src.subMeshCount) return null;
        var sv = src.vertices; var sn = src.normals; var suv = src.uv; var sbw = src.boneWeights;
        if (suv == null || suv.Length != sv.Length || sbw == null || sbw.Length != sv.Length) return null;
        var st = src.GetTriangles(submesh);
        var P = new List<Vector3>(); var N = new List<Vector3>(); var U = new List<Vector2>(); var W = new List<BoneWeight>();
        var remap = new Dictionary<int, int>();
        int Add(int i)
        {
            if (remap.TryGetValue(i, out var j)) return j;
            j = P.Count; remap[i] = j;
            var n = sn != null && sn.Length == sv.Length ? sn[i] : Vector3.up;
            if (weld != null && weld.TryGetValue(Q(sv[i]), out var ws) && ws.sqrMagnitude > 1e-8f) n = ws;
            P.Add(sv[i]); N.Add(n.normalized); U.Add(suv[i]); W.Add(sbw[i]);
            return j;
        }
        var T = new List<int>();
        for (int t = 0; t + 2 < st.Length; t += 3)
        {
            Vector2 a = suv[st[t]], b = suv[st[t + 1]], c = suv[st[t + 2]];
            float m = Mathf.Max(Mathf.Max(Mask(map, a), Mask(map, b)), Mathf.Max(Mask(map, c), Mask(map, (a + b + c) / 3f)));
            if (m < 0.12f) continue;
            T.Add(Add(st[t])); T.Add(Add(st[t + 1])); T.Add(Add(st[t + 2]));
        }
        if (T.Count == 0) return null;
        List<int> finTris = subdiv == 0 ? new List<int>(T) : null;   // fins run along the level-1 edges (fewer, longer cards)
        for (int level = 0; level < subdiv; level++)
        {
            var mids = new Dictionary<long, int>();
            int Mid(int a, int b)
            {
                long k = a < b ? (long)a * 1000003 + b : (long)b * 1000003 + a;
                if (mids.TryGetValue(k, out var j)) return j;
                Vector3 pa = P[a], pb = P[b], na = N[a], nb = N[b];
                var p = (pa + pb) * 0.5f;
                var qa = p - Vector3.Dot(p - pa, na) * na; var qb = p - Vector3.Dot(p - pb, nb) * nb;
                p = Vector3.Lerp(p, (qa + qb) * 0.5f, 0.6f);
                var n = (na + nb); n = n.sqrMagnitude > 1e-8f ? n.normalized : na;
                j = P.Count; mids[k] = j;
                P.Add(p); N.Add(n); U.Add((U[a] + U[b]) * 0.5f); W.Add(Blend(W[a], W[b]));
                return j;
            }
            var T2 = new List<int>(T.Count * 4);
            for (int t = 0; t + 2 < T.Count; t += 3)
            {
                int a = T[t], b = T[t + 1], c = T[t + 2];
                int ab = Mid(a, b), bc = Mid(b, c), ca = Mid(c, a);
                T2.Add(a); T2.Add(ab); T2.Add(ca);
                T2.Add(ab); T2.Add(b); T2.Add(bc);
                T2.Add(ca); T2.Add(bc); T2.Add(c);
                T2.Add(ab); T2.Add(bc); T2.Add(ca);
            }
            T = T2;
            if (level == 0) finTris = new List<int>(T);
        }
        // per-vertex length factor (bone regions * fur-map taper) and comb direction (along the bones, never upward)
        var mask = new float[P.Count];
        for (int i = 0; i < P.Count; i++) mask[i] = Mask(map, U[i]);
        int nBones = bones != null ? bones.Length : 0;
        var boneF = new float[nBones]; var boneDir = new Vector3[nBones];
        var bind = src.bindposes;
        Vector3 BonePos(int b) => b < bind.Length ? bind[b].inverse.MultiplyPoint3x4(Vector3.zero) : Vector3.zero;
        for (int b = 0; b < nBones; b++)
        {
            boneF[b] = bones[b] ? prof.BoneFactor(bones[b].name) : 1;
            if (!bones[b] || b >= bind.Length) { boneDir[b] = Vector3.down; continue; }
            Vector3 o = BonePos(b);
            int pi = System.Array.IndexOf(bones, bones[b].parent);
            Vector3 inDir = pi >= 0 && pi < bind.Length ? (o - BonePos(pi)) : Vector3.zero;
            Vector3 best = Vector3.zero; float bestScore = -9;
            for (int c = 0; c < nBones; c++)
            {
                if (c == b || !bones[c] || bones[c].parent != bones[b] || c >= bind.Length) continue;
                var d = BonePos(c) - o; if (d.sqrMagnitude < 1e-6f) continue;
                float score = inDir.sqrMagnitude > 1e-6f ? Vector3.Dot(d.normalized, inDir.normalized) : d.magnitude;
                if (score > bestScore) { bestScore = score; best = d; }
            }
            var dir = best.sqrMagnitude > 1e-6f ? best.normalized : inDir.sqrMagnitude > 1e-6f ? inDir.normalized : Vector3.down;
            if (dir.y > 0.3f) dir = -dir;   // spine / neck / head: comb down the back
            boneDir[b] = dir;
        }
        float BF(int b) => b >= 0 && b < nBones ? boneF[b] : 1;
        Vector3 BD(int b) => b >= 0 && b < nBones ? boneDir[b] : Vector3.down;
        float LenOf(int i)
        {
            var w = W[i];
            float f = BF(w.boneIndex0) * w.weight0 + BF(w.boneIndex1) * w.weight1 + BF(w.boneIndex2) * w.weight2 + BF(w.boneIndex3) * w.weight3;
            float ws = w.weight0 + w.weight1 + w.weight2 + w.weight3;
            f = ws > 1e-4f ? f / ws : 1;
            return f * Mathf.SmoothStep(0, 1, Mathf.InverseLerp(0.05f, 0.5f, mask[i]));
        }
        Vector4 CombOf(int i)
        {
            var w = W[i];
            var d = BD(w.boneIndex0) * w.weight0 + BD(w.boneIndex1) * w.weight1 + BD(w.boneIndex2) * w.weight2 + BD(w.boneIndex3) * w.weight3;
            var n = N[i];
            d -= Vector3.Dot(d, n) * n;
            if (d.sqrMagnitude < 1e-4f) { d = Vector3.down - Vector3.Dot(Vector3.down, n) * n; if (d.sqrMagnitude < 1e-4f) d = Vector3.Cross(n, Vector3.right); }
            d.Normalize();
            return new Vector4(d.x, d.y, d.z, 1);
        }
        // shells: drop sub-triangles that ended up fully bald, compact the vertices
        var keep = new List<int>(T.Count);
        for (int t = 0; t + 2 < T.Count; t += 3)
        {
            int a = T[t], b = T[t + 1], c = T[t + 2];
            if (Mathf.Max(mask[a], Mathf.Max(mask[b], mask[c])) < 0.08f && Mask(map, (U[a] + U[b] + U[c]) / 3f) < 0.08f) continue;
            keep.Add(a); keep.Add(b); keep.Add(c);
        }
        var used = new int[P.Count]; for (int i = 0; i < used.Length; i++) used[i] = -1;
        var vP = new List<Vector3>(); var vN = new List<Vector3>(); var vU = new List<Vector2>(); var vU1 = new List<Vector2>(); var vU2 = new List<Vector3>();
        var vT = new List<Vector4>(); var vW = new List<BoneWeight>(); var vL = new List<float>();
        void Emit(int i, Vector3 fin)
        {
            float l = LenOf(i);
            vP.Add(P[i]); vN.Add(N[i]); vU.Add(U[i]); vU1.Add(new Vector2(l, 1)); vU2.Add(fin); vT.Add(CombOf(i)); vW.Add(W[i]); vL.Add(l);
        }
        foreach (var i in keep) if (used[i] < 0) { used[i] = vP.Count; Emit(i, Vector3.zero); }
        var shellTris = new int[keep.Count];
        for (int k = 0; k < keep.Count; k++) shellTris[k] = used[keep[k]];
        // fins: one strand card per level-1 edge with long enough fur (3 rows: root, middle, tip; the shader bends them like the
        // shells and shows them only near the silhouette). x = distance along the edge (metres for inch meshes), y = height, z = 1
        var fins = new List<int>();
        var seenEdge = new HashSet<long>();
        if (finTris != null)
            for (int t = 0; t + 2 < finTris.Count; t += 3)
                for (int e = 0; e < 3; e++)
                {
                    int a = finTris[t + e], b = finTris[t + (e + 1) % 3];
                    long k = a < b ? (long)a * 1000003 + b : (long)b * 1000003 + a;
                    if (!seenEdge.Add(k)) continue;
                    if (Mathf.Min(LenOf(a), LenOf(b)) < prof.finMinLength || Mathf.Max(mask[a], mask[b]) < 0.3f) continue;
                    float el = Vector3.Distance(P[a], P[b]) * 0.0254f;
                    float u0 = (k % 997) * 0.37f;   // a different clump pattern per edge
                    int bi = vP.Count;
                    for (int row = 0; row < 3; row++) { Emit(a, new Vector3(u0, row * 0.5f, 1)); Emit(b, new Vector3(u0 + el, row * 0.5f, 1)); }
                    for (int row = 0; row < 2; row++)
                    {
                        int r0 = bi + row * 2, r1 = r0 + 2;
                        fins.Add(r0); fins.Add(r0 + 1); fins.Add(r1 + 1);
                        fins.Add(r0); fins.Add(r1 + 1); fins.Add(r1);
                    }
                }
        var fm = new MirrorFurMesh();
        int nv = vP.Count;
        fm.pos = vP.ToArray(); fm.nrm = vN.ToArray(); fm.len = vL.ToArray(); fm.weights = vW.ToArray();
        fm.tris = new int[shellTris.Length + fins.Count]; shellTris.CopyTo(fm.tris, 0); fins.CopyTo(fm.tris, shellTris.Length);
        fm.finTriCount = fins.Count / 3;
        // body size of one uv unit (strand spacing is set in mesh space, not in texels)
        double area = 0, uvArea = 0;
        for (int t = 0; t + 2 < shellTris.Length; t += 3)
        {
            int a = shellTris[t], b = shellTris[t + 1], c = shellTris[t + 2];
            area += Vector3.Cross(fm.pos[b] - fm.pos[a], fm.pos[c] - fm.pos[a]).magnitude * 0.5;
            var e1 = vU[b] - vU[a]; var e2 = vU[c] - vU[a];
            uvArea += Mathf.Abs(e1.x * e2.y - e1.y * e2.x) * 0.5;
        }
        fm.meshUnitsPerUv = uvArea > 1e-9 ? (float)System.Math.Sqrt(area / uvArea) : 50;
        var mesh = new Mesh { name = $"fur {Stem(src.name)} s{submesh} d{subdiv}" };
        if (nv > 65535) mesh.indexFormat = IndexFormat.UInt32;
        mesh.SetVertices(vP); mesh.SetNormals(vN); mesh.SetTangents(vT); mesh.SetUVs(0, vU); mesh.SetUVs(1, vU1); mesh.SetUVs(2, vU2);
        mesh.boneWeights = fm.weights; mesh.bindposes = src.bindposes;
        mesh.subMeshCount = 2;   // 0 = fins (drawn once, fin material), 1 = shells (the last submesh: drawn once per shell material)
        mesh.SetTriangles(fins, 0, false);
        mesh.SetTriangles(shellTris, 1, false);
        mesh.RecalculateBounds();
        fm.mesh = mesh;
        fm.uv1 = vU1.ToArray();
        return fm;
    }

    static BoneWeight Blend(BoneWeight a, BoneWeight b)
    {
        var idx = new int[8]; var wt = new float[8]; int n = 0;
        void Put(int i, float w)
        {
            if (w <= 0) return;
            for (int k = 0; k < n; k++) if (idx[k] == i) { wt[k] += w; return; }
            idx[n] = i; wt[n] = w; n++;
        }
        Put(a.boneIndex0, a.weight0 * 0.5f); Put(a.boneIndex1, a.weight1 * 0.5f); Put(a.boneIndex2, a.weight2 * 0.5f); Put(a.boneIndex3, a.weight3 * 0.5f);
        Put(b.boneIndex0, b.weight0 * 0.5f); Put(b.boneIndex1, b.weight1 * 0.5f); Put(b.boneIndex2, b.weight2 * 0.5f); Put(b.boneIndex3, b.weight3 * 0.5f);
        for (int i = 1; i < n; i++) for (int k = i; k > 0 && wt[k] > wt[k - 1]; k--) { (wt[k], wt[k - 1]) = (wt[k - 1], wt[k]); (idx[k], idx[k - 1]) = (idx[k - 1], idx[k]); }
        float s = 0; for (int k = 0; k < Mathf.Min(n, 4); k++) s += wt[k];
        if (s <= 0) return a;
        var r = new BoneWeight();
        if (n > 0) { r.boneIndex0 = idx[0]; r.weight0 = wt[0] / s; }
        if (n > 1) { r.boneIndex1 = idx[1]; r.weight1 = wt[1] / s; }
        if (n > 2) { r.boneIndex2 = idx[2]; r.weight2 = wt[2] / s; }
        if (n > 3) { r.boneIndex3 = idx[3]; r.weight3 = wt[3] / s; }
        return r;
    }

    // ------------------------------------------------------------------ armour coverage
    public sealed class Occluder
    {
        public Vector3[] v; public int[] t; public Bounds b;
        public int attachBone = -1;   // fallback (mesh not readable): cut fur on this bone and its children
    }

    /// <summary>The fur mesh with coverage against the given armour (cached by signature); this mesh when nothing covers it.</summary>
    public Mesh Covered(List<Occluder> occ, string occSig, float lenMesh, Transform[] bones)
    {
        if (occ == null || occ.Count == 0) return mesh;
        string ck = key + "|" + occSig + "|" + lenMesh.ToString("0.00", System.Globalization.CultureInfo.InvariantCulture);
        if (coveredCache.TryGetValue(ck, out var m) && m) return m;
        var t0 = System.Diagnostics.Stopwatch.StartNew();
        var cov = Coverage(occ, lenMesh, bones);
        bool any = false; for (int i = 0; i < cov.Length && !any; i++) any = cov[i] < 0.999f;
        if (!any) m = mesh;
        else
        {
            m = Object.Instantiate(mesh); m.name = mesh.name + " covered";
            var uv1 = new Vector2[pos.Length];
            for (int i = 0; i < uv1.Length; i++) uv1[i] = new Vector2(this.uv1[i].x, cov[i]);
            m.SetUVs(1, uv1);
        }
        coveredCache[ck] = m;
        CoverageBuilds++; CoverageMs += t0.Elapsed.TotalMilliseconds;
        return m;
    }

    const float Back = 0.6f, Gap = 0.15f, Cell = 2.5f;

    float[] Coverage(List<Occluder> occ, float lenMesh, Transform[] bones)
    {
        int n = pos.Length;
        var cov = new float[n];
        for (int i = 0; i < n; i++) cov[i] = 1;
        foreach (var o in occ)
        {
            if (o.v == null)
            {
                // no geometry (mesh not readable): cut the fur on the attach bone and everything below it
                if (o.attachBone < 0 || bones == null || o.attachBone >= bones.Length || !bones[o.attachBone]) continue;
                var ab = bones[o.attachBone];
                for (int i = 0; i < n; i++)
                {
                    var w = weights[i];
                    float s = 0;
                    if (Under(bones, w.boneIndex0, ab)) s += w.weight0; if (Under(bones, w.boneIndex1, ab)) s += w.weight1;
                    if (Under(bones, w.boneIndex2, ab)) s += w.weight2; if (Under(bones, w.boneIndex3, ab)) s += w.weight3;
                    if (s > 0.4f) cov[i] = 0;
                }
                continue;
            }
            // uniform grid of the piece's triangles
            var grid = new Dictionary<Vector3Int, List<int>>();
            for (int t = 0; t + 2 < o.t.Length; t += 3)
            {
                Vector3 a = o.v[o.t[t]], b = o.v[o.t[t + 1]], c = o.v[o.t[t + 2]];
                var lo = Vector3.Min(a, Vector3.Min(b, c)); var hi = Vector3.Max(a, Vector3.Max(b, c));
                var c0 = CellOf(lo); var c1 = CellOf(hi);
                if ((c1.x - c0.x + 1) * (c1.y - c0.y + 1) * (c1.z - c0.z + 1) > 512) continue;   // degenerate giant triangle
                for (int x = c0.x; x <= c1.x; x++) for (int y = c0.y; y <= c1.y; y++) for (int z = c0.z; z <= c1.z; z++)
                {
                    var k = new Vector3Int(x, y, z);
                    if (!grid.TryGetValue(k, out var l)) grid[k] = l = new List<int>();
                    l.Add(t);
                }
            }
            var stamp = new int[o.t.Length / 3 + 1]; int ray = 0;
            var ob = o.b; ob.Expand(2 * (Back + lenMesh * 2.2f + Gap));
            for (int i = 0; i < n; i++)
            {
                if (cov[i] <= 0 || !ob.Contains(pos[i])) continue;
                float L = lenMesh * len[i];
                if (L <= 1e-4f) continue;
                var d = nrm[i]; var org = pos[i] - d * Back;
                float tmax = Back + L * 1.2f + Gap;
                var end = org + d * tmax;
                var c0 = CellOf(Vector3.Min(org, end)); var c1 = CellOf(Vector3.Max(org, end));
                ray++; CoverageRays++;
                float best = float.MaxValue;
                for (int x = c0.x; x <= c1.x; x++) for (int y = c0.y; y <= c1.y; y++) for (int z = c0.z; z <= c1.z; z++)
                {
                    if (!grid.TryGetValue(new Vector3Int(x, y, z), out var l)) continue;
                    foreach (int t in l)
                    {
                        if (stamp[t / 3] == ray) continue;
                        stamp[t / 3] = ray;
                        if (Ray(org, d, o.v[o.t[t]], o.v[o.t[t + 1]], o.v[o.t[t + 2]], out float h) && h < best && h <= tmax) best = h;
                    }
                }
                if (best == float.MaxValue) continue;
                float free = best - Back - Gap;
                float c = free <= 0 ? 0 : Mathf.Clamp01(free / (L * 1.2f));
                if (c < cov[i]) cov[i] = c;
            }
        }
        // shorten next to cut vertices (no full-length fur leaning into a rim), keep a short tuft
        var nb = new float[n]; for (int i = 0; i < n; i++) nb[i] = 1;
        for (int t = 0; t + 2 < tris.Length; t += 3)
        {
            int a = tris[t], b = tris[t + 1], c = tris[t + 2];
            float m = Mathf.Min(cov[a], Mathf.Min(cov[b], cov[c]));
            if (m < nb[a]) nb[a] = m; if (m < nb[b]) nb[b] = m; if (m < nb[c]) nb[c] = m;
        }
        for (int i = 0; i < n; i++) cov[i] = Mathf.Min(cov[i], 0.45f + nb[i]);
        return cov;
    }

    static bool Under(Transform[] bones, int bi, Transform root) => bi >= 0 && bi < bones.Length && bones[bi] && bones[bi].IsChildOf(root);
    static Vector3Int CellOf(Vector3 p) => new Vector3Int(Mathf.FloorToInt(p.x / Cell), Mathf.FloorToInt(p.y / Cell), Mathf.FloorToInt(p.z / Cell));

    // two-sided Moller-Trumbore, t >= 0
    static bool Ray(Vector3 o, Vector3 d, Vector3 a, Vector3 b, Vector3 c, out float t)
    {
        t = 0;
        var e1 = b - a; var e2 = c - a;
        var p = Vector3.Cross(d, e2);
        float det = Vector3.Dot(e1, p);
        if (det > -1e-9f && det < 1e-9f) return false;
        float inv = 1 / det;
        var s = o - a;
        float u = Vector3.Dot(s, p) * inv; if (u < 0 || u > 1) return false;
        var q = Vector3.Cross(s, e1);
        float v = Vector3.Dot(d, q) * inv; if (v < 0 || u + v > 1) return false;
        t = Vector3.Dot(e2, q) * inv;
        return t >= 0;
    }
}
