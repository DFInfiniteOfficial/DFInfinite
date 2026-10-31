package dfhost.services;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Reader and queries for the Darkfall 1.0 AI navigation meshes, dfdata/pathgraphs/nm_* (one per spawnpoint),
 * as loaded by the native SFAIModule (SFNavigationMesh.cpp, loader FUN_012bf670 -> FUN_012bc880).
 *
 * File format (little endian; every one of the 76 shipped files parses to exactly its length):
 * <pre>
 *  off  size        what                                   native evidence
 *  0    int32       version, must be 1                     FUN_012bf670: read 4 bytes, "local_78 != 1" -> fail
 *  4    uint8       magic 0xC5                             FUN_012bc880: first byte == -0x3b
 *  5    uint8       0x0C (all files)  - read, unused       FUN_012bc880: two more 1-byte reads into locals
 *  6    uint8       0x00 (all files)  - read, unused
 *  7    int32       N = AABB tree node count               FUN_013694e0: alloc N*0x20, read N<<5 bytes
 *  11   N * 32      node: float minX,minY,minZ,maxX,maxY,maxZ, int32 first, int32 count
 *                     count == 0: inner node, children are nodes first and first+1
 *                     count  > 0: leaf, items[first .. first+count)
 *  ..   int32       M = item count                         FUN_013694e0: read 4, alloc M*4, read M*4
 *  ..   M * int32   item = index-buffer offset of a triangle (3*t); every triangle appears once (M = T)
 *  ..   int32       I = index count (3*T)                  FUN_01362d50 -> FUN_013632d0 (count + int vector)
 *  ..   I * int32   triangle vertex indices
 *  ..   int32       V = vertex count                       FUN_01363350 (count, V*0xc bytes)
 *  ..   V * 12      vertex float x, y (up), z  - world coordinates, same frame as spawnpoint positions
 *  ..   int32       I again                                FUN_013632d0 (second call)
 *  ..   I * int32   adjacency: for edge k of triangle t (vertices idx[3t+k] -> idx[3t+(k+1)%3]) the
 *                     index-buffer offset (3*n) of the neighbour triangle sharing that edge, or -1
 * </pre>
 * Validation over all 76 files: every neighbour shares exactly that edge's two vertices, leaf counts sum to T,
 * the root box equals the vertex bounding box, and every spawnpoint position (dynamic_objects_spawnpoints.xml)
 * lies inside its mesh's XZ bounds (run {@link #main}).
 *
 * Query semantics follow the native code (see Source/notes/navmesh_impl.md):
 *  - {@link #locate}: FUN_012bec10. A vertical ray from p + 2 m down to p - 2 m (length 4); on a miss, modes
 *    1/2/3 search the closest point of the mesh within 0.5 / 5 / 15 m. Point-in-navmesh uses mode 0 (ray only);
 *    path sources use mode 3, path destinations mode 2.
 *  - {@link #randomPoints}: FUN_012be780. Centroids of interior triangles (all 3 neighbours present) whose centroid
 *    lies within R/3 of the centre are picked first (random, unique), then those between R/3 and R/sqrt(3).
 *  - {@link #path}: FUN_012beeb0 / FUN_012c00c0 / FUN_012c01a0. A* over triangles, then a funnel (string pulling)
 *    in the XZ plane; a path through fewer than 3 triangles is just [start, end]. SFVector2 = (x, z).
 *  - {@link #randomTarget}: FUN_012bf200 / FUN_012bf0c0 / FUN_012c0340: a random triangle (with "prefer high":
 *    the highest of 20 random triangles if it is not lower than the source and the mean height), and a random
 *    barycentric point inside it.
 */
final class NavMesh {
    static final float RAY_HALF = 2f;                              // FUN_012bec10: start p + 2*up, length 4
    static final float[] MODE_RADIUS = { 0f, 0.5f, 5f, 15f };       // FUN_012bec10 modes 0..3

    final String name;
    final int headerB5, headerB6;
    final int triCount, vertCount, nodeCount;
    final float[] v;          // 3 * vertCount
    final int[] idx;          // 3 * triCount (vertex indices)
    final int[] nbr;          // 3 * triCount (neighbour triangle number, -1 = border)
    final float[] nodeBox;    // 6 * nodeCount
    final int[] nodeFirst, nodeCount_;
    final int[] items;        // triangle numbers (file stores 3*t)
    // derived
    final float[] cen;        // 3 * triCount centroids
    final int[] comp;         // connected component per triangle
    final int[] compSize;
    final float meanY;
    final float[] bounds = new float[6];

    private NavMesh(String name, ByteBuffer b) throws IOException {
        this.name = name;
        int version = b.getInt();
        if (version != 1) throw new IOException("version " + version + " != 1");
        int magic = b.get() & 0xff;
        if (magic != 0xC5) throw new IOException("magic 0x" + Integer.toHexString(magic) + " != 0xC5");
        headerB5 = b.get() & 0xff;
        headerB6 = b.get() & 0xff;
        nodeCount = count(b, 32);
        nodeBox = new float[6 * nodeCount];
        nodeFirst = new int[nodeCount];
        nodeCount_ = new int[nodeCount];
        for (int i = 0; i < nodeCount; i++) {
            for (int k = 0; k < 6; k++) nodeBox[6 * i + k] = b.getFloat();
            nodeFirst[i] = b.getInt();
            nodeCount_[i] = b.getInt();
        }
        int m = count(b, 4);
        items = new int[m];
        for (int i = 0; i < m; i++) items[i] = b.getInt() / 3;
        int ni = count(b, 4);
        if (ni % 3 != 0) throw new IOException("index count " + ni + " not a multiple of 3");
        triCount = ni / 3;
        idx = new int[ni];
        for (int i = 0; i < ni; i++) idx[i] = b.getInt();
        vertCount = count(b, 12);
        v = new float[3 * vertCount];
        for (int i = 0; i < v.length; i++) v[i] = b.getFloat();
        int na = count(b, 4);
        if (na != ni) throw new IOException("adjacency count " + na + " != index count " + ni);
        nbr = new int[na];
        for (int i = 0; i < na; i++) { int a = b.getInt(); nbr[i] = a < 0 ? -1 : a / 3; }
        if (b.remaining() != 0) throw new IOException(b.remaining() + " trailing bytes");
        for (int i = 0; i < ni; i++) if (idx[i] < 0 || idx[i] >= vertCount) throw new IOException("vertex index out of range at " + i);
        for (int i = 0; i < na; i++) if (nbr[i] >= triCount) throw new IOException("neighbour out of range at " + i);
        for (int i = 0; i < m; i++) if (items[i] < 0 || items[i] >= triCount) throw new IOException("item out of range at " + i);
        for (int i = 0; i < nodeCount; i++) {
            if (nodeCount_[i] == 0 ? nodeFirst[i] + 1 >= nodeCount || nodeFirst[i] <= i
                                   : nodeFirst[i] < 0 || nodeFirst[i] + nodeCount_[i] > m)
                throw new IOException("bad tree node " + i);
        }

        cen = new float[3 * triCount];
        double sumY = 0;
        for (int t = 0; t < triCount; t++) {
            for (int k = 0; k < 3; k++) {
                cen[3 * t + k] = (v[3 * idx[3 * t] + k] + v[3 * idx[3 * t + 1] + k] + v[3 * idx[3 * t + 2] + k]) / 3f;
            }
            sumY += cen[3 * t + 1];
        }
        meanY = triCount == 0 ? 0 : (float) (sumY / triCount);
        Arrays.fill(bounds, 0, 3, Float.MAX_VALUE);
        Arrays.fill(bounds, 3, 6, -Float.MAX_VALUE);
        for (int i = 0; i < vertCount; i++) for (int k = 0; k < 3; k++) {
            bounds[k] = Math.min(bounds[k], v[3 * i + k]);
            bounds[3 + k] = Math.max(bounds[3 + k], v[3 * i + k]);
        }
        // connected components over the adjacency
        comp = new int[triCount];
        Arrays.fill(comp, -1);
        List<Integer> sizes = new ArrayList<Integer>();
        int[] stack = new int[Math.max(1, triCount)];
        for (int s = 0; s < triCount; s++) {
            if (comp[s] >= 0) continue;
            int c = sizes.size(), sp = 0, n = 0;
            comp[s] = c; stack[sp++] = s;
            while (sp > 0) {
                int t = stack[--sp]; n++;
                for (int k = 0; k < 3; k++) {
                    int u = nbr[3 * t + k];
                    if (u >= 0 && comp[u] < 0) { comp[u] = c; stack[sp++] = u; }
                }
            }
            sizes.add(n);
        }
        compSize = new int[sizes.size()];
        for (int i = 0; i < compSize.length; i++) compSize[i] = sizes.get(i);
    }

    private static int count(ByteBuffer b, int elemSize) throws IOException {
        int n = b.getInt();
        if (n < 0 || (long) n * elemSize > b.remaining()) throw new IOException("bad count " + n + " at " + (b.position() - 4));
        return n;
    }

    /** [pirate ships 2026-10-28] a mesh from a file image held in memory (PirateDecks: the deck grid of a moving hull). */
    static NavMesh fromBytes(String name, byte[] data) throws IOException {
        try {
            return new NavMesh(name, ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN));
        } catch (java.nio.BufferUnderflowException e) {
            throw new IOException("truncated image");
        }
    }

    static NavMesh load(File f) throws IOException {
        byte[] data = new byte[(int) f.length()];
        InputStream in = new FileInputStream(f);
        try {
            int off = 0;
            while (off < data.length) {
                int r = in.read(data, off, data.length - off);
                if (r < 0) throw new IOException("short read");
                off += r;
            }
        } finally { in.close(); }
        try {
            return new NavMesh(f.getName(), ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN));
        } catch (java.nio.BufferUnderflowException e) {
            throw new IOException("truncated file");
        }
    }

    // ------------------------------------------------------------------ geometry helpers
    float vx(int t, int k) { return v[3 * idx[3 * t + k]]; }
    float vy(int t, int k) { return v[3 * idx[3 * t + k] + 1]; }
    float vz(int t, int k) { return v[3 * idx[3 * t + k] + 2]; }

    /** Height of triangle t's plane at (x, z), or NaN when (x, z) is outside its XZ projection (eps tolerance). */
    float heightAt(int t, float x, float z) {
        double ax = vx(t, 0), az = vz(t, 0), bx = vx(t, 1), bz = vz(t, 1), cx = vx(t, 2), cz = vz(t, 2);
        double d = (bz - cz) * (ax - cx) + (cx - bx) * (az - cz);
        if (Math.abs(d) < 1e-9) return Float.NaN;   // vertical / degenerate in XZ
        double l1 = ((bz - cz) * (x - cx) + (cx - bx) * (z - cz)) / d;
        double l2 = ((cz - az) * (x - cx) + (ax - cx) * (z - cz)) / d;
        double l3 = 1 - l1 - l2;
        final double e = -1e-5;
        if (l1 < e || l2 < e || l3 < e) return Float.NaN;
        return (float) (l1 * vy(t, 0) + l2 * vy(t, 1) + l3 * vy(t, 2));
    }

    /** Result of {@link #locate}: triangle and the point on the mesh. */
    static final class Hit {
        int tri = -1;
        float x, y, z;
        boolean ok() { return tri >= 0; }
    }

    /**
     * FUN_012bec10: vertical ray from y + 2 down to y - 2 (first hit from the top), else, for mode 1..3, the
     * closest mesh point within 0.5 / 5 / 15 m. Returns null when nothing is found.
     */
    Hit locate(float x, float y, float z, int mode) {
        Hit h = rayDown(x, y + RAY_HALF, z, 2 * RAY_HALF);
        if (h != null || mode <= 0) return h;
        return nearest(x, y, z, MODE_RADIUS[Math.min(mode, 3)]);
    }

    /** Highest triangle surface under (x, z) in [top - len, top]. */
    Hit rayDown(float x, float top, float z, float len) {
        Hit best = null;
        float lo = top - len;
        int[] stack = new int[64];
        int sp = 0;
        if (nodeCount == 0) return null;
        stack[sp++] = 0;
        while (sp > 0) {
            int n = stack[--sp];
            int o = 6 * n;
            if (x < nodeBox[o] - 1e-3f || x > nodeBox[o + 3] + 1e-3f || z < nodeBox[o + 2] - 1e-3f || z > nodeBox[o + 5] + 1e-3f
                    || nodeBox[o + 1] > top + 1e-3f || nodeBox[o + 4] < lo - 1e-3f) continue;
            if (nodeCount_[n] == 0) {
                if (sp + 2 > stack.length) stack = Arrays.copyOf(stack, stack.length * 2);
                stack[sp++] = nodeFirst[n];
                stack[sp++] = nodeFirst[n] + 1;
            } else {
                for (int i = nodeFirst[n]; i < nodeFirst[n] + nodeCount_[n]; i++) {
                    int t = items[i];
                    float hy = heightAt(t, x, z);
                    if (Float.isNaN(hy) || hy > top || hy < lo) continue;
                    if (best == null || hy > best.y) {
                        if (best == null) best = new Hit();
                        best.tri = t; best.x = x; best.y = hy; best.z = z;
                    }
                }
            }
        }
        return best;
    }

    /** Closest point of the mesh to p within radius (3D), or null. */
    Hit nearest(float x, float y, float z, float radius) {
        Hit best = null;
        float bestD2 = radius * radius;
        float[] q = new float[3];
        int[] stack = new int[64];
        int sp = 0;
        if (nodeCount == 0) return null;
        stack[sp++] = 0;
        while (sp > 0) {
            int n = stack[--sp];
            int o = 6 * n;
            float dx = Math.max(0, Math.max(nodeBox[o] - x, x - nodeBox[o + 3]));
            float dy = Math.max(0, Math.max(nodeBox[o + 1] - y, y - nodeBox[o + 4]));
            float dz = Math.max(0, Math.max(nodeBox[o + 2] - z, z - nodeBox[o + 5]));
            if (dx * dx + dy * dy + dz * dz > bestD2) continue;
            if (nodeCount_[n] == 0) {
                if (sp + 2 > stack.length) stack = Arrays.copyOf(stack, stack.length * 2);
                stack[sp++] = nodeFirst[n];
                stack[sp++] = nodeFirst[n] + 1;
            } else {
                for (int i = nodeFirst[n]; i < nodeFirst[n] + nodeCount_[n]; i++) {
                    int t = items[i];
                    closestOnTriangle(t, x, y, z, q);
                    float ex = q[0] - x, ey = q[1] - y, ez = q[2] - z;
                    float d2 = ex * ex + ey * ey + ez * ez;
                    if (d2 <= bestD2) {
                        bestD2 = d2;
                        if (best == null) best = new Hit();
                        best.tri = t; best.x = q[0]; best.y = q[1]; best.z = q[2];
                    }
                }
            }
        }
        return best;
    }

    /** Closest point on triangle t to p (Ericson, Real-Time Collision Detection 5.1.5). */
    void closestOnTriangle(int t, float px, float py, float pz, float[] out) {
        float ax = vx(t, 0), ay = vy(t, 0), az = vz(t, 0);
        float bx = vx(t, 1), by = vy(t, 1), bz = vz(t, 1);
        float cx = vx(t, 2), cy = vy(t, 2), cz = vz(t, 2);
        float abx = bx - ax, aby = by - ay, abz = bz - az;
        float acx = cx - ax, acy = cy - ay, acz = cz - az;
        float apx = px - ax, apy = py - ay, apz = pz - az;
        float d1 = abx * apx + aby * apy + abz * apz, d2 = acx * apx + acy * apy + acz * apz;
        if (d1 <= 0 && d2 <= 0) { set(out, ax, ay, az); return; }
        float bpx = px - bx, bpy = py - by, bpz = pz - bz;
        float d3 = abx * bpx + aby * bpy + abz * bpz, d4 = acx * bpx + acy * bpy + acz * bpz;
        if (d3 >= 0 && d4 <= d3) { set(out, bx, by, bz); return; }
        float vc = d1 * d4 - d3 * d2;
        if (vc <= 0 && d1 >= 0 && d3 <= 0) { float w = d1 / (d1 - d3); set(out, ax + w * abx, ay + w * aby, az + w * abz); return; }
        float cpx = px - cx, cpy = py - cy, cpz = pz - cz;
        float d5 = abx * cpx + aby * cpy + abz * cpz, d6 = acx * cpx + acy * cpy + acz * cpz;
        if (d6 >= 0 && d5 <= d6) { set(out, cx, cy, cz); return; }
        float vb = d5 * d2 - d1 * d6;
        if (vb <= 0 && d2 >= 0 && d6 <= 0) { float w = d2 / (d2 - d6); set(out, ax + w * acx, ay + w * acy, az + w * acz); return; }
        float va = d3 * d6 - d5 * d4;
        if (va <= 0 && (d4 - d3) >= 0 && (d5 - d6) >= 0) {
            float w = (d4 - d3) / ((d4 - d3) + (d5 - d6));
            set(out, bx + w * (cx - bx), by + w * (cy - by), bz + w * (cz - bz)); return;
        }
        float den = va + vb + vc;
        if (Math.abs(den) < 1e-12f) { set(out, ax, ay, az); return; }
        float vv = vb / den, ww = vc / den;
        set(out, ax + abx * vv + acx * ww, ay + aby * vv + acy * ww, az + abz * vv + acz * ww);
    }

    private static void set(float[] o, float x, float y, float z) { o[0] = x; o[1] = y; o[2] = z; }

    boolean interior(int t) { return nbr[3 * t] >= 0 && nbr[3 * t + 1] >= 0 && nbr[3 * t + 2] >= 0; }

    // ------------------------------------------------------------------ random spawn points (FUN_012be780)
    /**
     * Up to count centroids of interior triangles near (x, y, z): first those with centroid distance &lt; R/3,
     * then R/3 .. R/sqrt(3), each picked at random without repeats (8*count attempts per band, like the native
     * loop). Deviation from native: when the centre locates on the mesh (15 m), only triangles of that connected
     * component are used, so every spawn position can path back to the spawnpoint.
     */
    float[][] randomPoints(float x, float y, float z, float radius, int count, Random rnd) {
        if (count <= 0 || radius <= 0 || triCount == 0) return new float[0][];
        float inner2 = radius * radius / 9f, outer2 = radius * radius / 3f;
        Hit c = locate(x, y, z, 3);
        int want = c == null ? -1 : comp[c.tri];
        int[] in = new int[triCount], out = new int[triCount];
        int nIn = 0, nOut = 0;
        for (int t = 0; t < triCount; t++) {
            if (!interior(t) || (want >= 0 && comp[t] != want)) continue;
            float dx = cen[3 * t] - x, dy = cen[3 * t + 1] - y, dz = cen[3 * t + 2] - z;
            float d2 = dx * dx + dy * dy + dz * dz;
            if (d2 < inner2) in[nIn++] = t;
            else if (d2 < outer2) out[nOut++] = t;
        }
        List<float[]> res = new ArrayList<float[]>();
        pick(in, nIn, count, res, rnd);
        pick(out, nOut, count, res, rnd);
        return res.toArray(new float[res.size()][]);
    }

    private void pick(int[] list, int n, int count, List<float[]> res, Random rnd) {
        if (n == 0) return;
        for (int attempt = 0; attempt < count * 8 && res.size() < count; attempt++) {
            int i = rnd.nextInt(n);
            int t = list[i];
            if (t < 0) continue;
            res.add(new float[] { cen[3 * t], cen[3 * t + 1], cen[3 * t + 2] });
            list[i] = -1;
        }
    }

    // ------------------------------------------------------------------ paths
    /** Path result: source/destination triangle (-1 = not found) and the XZ waypoints (empty = no connection). */
    static final class PathResult {
        int src = -1, dst = -1;
        float[] xz = new float[0];   // x0, z0, x1, z1, ...
        int triangles;               // corridor length
        int points() { return xz.length / 2; }
    }

    /**
     * FUN_012beeb0: source = locate(from, mode 3), destination = locate(to, mode 2); with jitter (bqq.cLB) a missed
     * destination is retried once at to + random(-10..10) per axis with mode 3.
     */
    PathResult path(float[] from, float[] to, boolean jitter, Random rnd) {
        PathResult r = new PathResult();
        Hit s = locate(from[0], from[1], from[2], 3);
        if (s == null) return r;
        r.src = s.tri;
        Hit d = locate(to[0], to[1], to[2], 2);
        if (d == null) {
            if (!jitter) return r;
            d = locate(to[0] + rnd.nextInt(21) - 10, to[1] + rnd.nextInt(21) - 10, to[2] + rnd.nextInt(21) - 10, 3);
            if (d == null) return r;
        }
        r.dst = d.tri;
        route(r, s, d, rnd);
        return r;
    }

    /**
     * FUN_012bf200: source = locate(from, mode 3); destination = a random triangle (with preferHigh FUN_012bf0c0:
     * the highest of 20 random triangles, weighted by 1.0..2.0, if it is not lower than the source and the mean
     * height) and a random barycentric point in it (FUN_012c0340). Deviation: the random triangle is drawn from
     * the source's connected component, so the path always connects.
     */
    PathResult randomPath(float[] from, boolean preferHigh, Random rnd) {
        PathResult r = new PathResult();
        Hit s = locate(from[0], from[1], from[2], 3);
        if (s == null) return r;
        r.src = s.tri;
        int c = comp[s.tri];
        int dst = randomTriangle(c, rnd);
        if (preferHigh) {
            float bestW = -Float.MAX_VALUE; int best = -1;
            for (int i = 0; i < 20; i++) {
                int t = randomTriangle(c, rnd);
                float w = cen[3 * t + 1] * (rnd.nextInt(11) * 0.1f + 1f);
                if (bestW < w) { bestW = w; best = t; }
            }
            if (best >= 0 && cen[3 * s.tri + 1] <= bestW && meanY <= bestW) dst = best;
        }
        r.dst = dst;
        float a = rnd.nextFloat(), b = rnd.nextFloat(), e = rnd.nextFloat();
        float sum = a + b + e;
        if (sum < 1e-5f) { a = b = e = 1f / 3; sum = 1f; }
        a /= sum; b /= sum; e = 1f - a - b;
        Hit d = new Hit();
        d.tri = dst;
        d.x = vx(dst, 0) * a + vx(dst, 1) * b + vx(dst, 2) * e;
        d.y = vy(dst, 0) * a + vy(dst, 1) * b + vy(dst, 2) * e;
        d.z = vz(dst, 0) * a + vz(dst, 1) * b + vz(dst, 2) * e;
        route(r, s, d, rnd);
        return r;
    }

    private int randomTriangle(int component, Random rnd) {
        if (compSize[component] == triCount) return rnd.nextInt(triCount);
        for (int i = 0; i < 64; i++) {
            int t = rnd.nextInt(triCount);
            if (comp[t] == component) return t;
        }
        int k = rnd.nextInt(compSize[component]);
        for (int t = 0; t < triCount; t++) if (comp[t] == component && k-- == 0) return t;
        return 0;
    }

    /**
     * [ai review 2026-10-23, notes/ai_review_2026-10-23.md, native port] FUN_012c00c0 + FUN_01395440.
     * Route: the native answers from landmark next-hop tables (FUN_012bdef0: up to 3 tables, seeds 42/43/44, edge cost
     * pow(d^2, e) with e = 0.1 / 0.4 / 0.7 between centroids; a query picks one table at random). We search the corridor
     * directly (Dijkstra) with the same edge cost and the same random choice of e per request, which gives the native's
     * spread of near-shortest routes without 3 x N x sqrt(N) tables per mesh (2,195 meshes). Unreachable -> no path, no
     * partial paths, no node limit (native has neither).
     * Shape: FUN_01395440 (iterative edge relaxation, not a funnel): fewer than 3 triangles -> [start, end] (FUN_012c01a0);
     * else one point on every shared edge crossed, starting at the edge midpoint, up to 50 passes in which each point moves
     * to where the line from its predecessor to its successor crosses its edge (XZ), clamped 0.05 m from the edge's end
     * vertices; stop when no point moved by more than 0.1 of its edge. Output start, every edge point, end.
     * -Ddfhost.nav.nativePath=false restores the 2026-10-20 A* + funnel.
     */
    static final float[] COST_EXP = { 0.1f, 0.4f, 0.7f };   // 0x15cc920 = 0.1 start, 0x169c1e0 = 0.3 step
    static final boolean NATIVE_SHAPE = !"false".equalsIgnoreCase(System.getProperty("dfhost.nav.nativePath", "true"));

    private void route(PathResult r, Hit s, Hit d, Random rnd) {
        int[] corridor = NATIVE_SHAPE ? dijkstra(s.tri, d.tri, COST_EXP[rnd == null ? 1 : rnd.nextInt(3)]) : astar(s.tri, d.tri, s, d);
        if (corridor == null) return;   // PATH_NO_CONNECTION
        r.triangles = corridor.length;
        if (corridor.length < 3) {      // FUN_012c01a0: fewer than 3 triangles -> [start, end]
            r.xz = new float[] { s.x, s.z, d.x, d.z };
            return;
        }
        r.xz = NATIVE_SHAPE ? relax(corridor, s, d) : funnel(corridor, s, d);
    }

    /** Dijkstra over triangle adjacency with the native edge cost pow(|c_t - c_u|^2, e) between centroids. */
    int[] dijkstra(int start, int goal, float e) {
        if (start == goal) return new int[] { start };
        if (comp[start] != comp[goal]) return null;
        float[] g = new float[triCount];
        Arrays.fill(g, Float.MAX_VALUE);
        int[] prev = new int[triCount];
        boolean[] closed = new boolean[triCount];
        float[] hf = new float[64]; int[] ht = new int[64]; int hn;
        g[start] = 0; prev[start] = -1; hf[0] = 0; ht[0] = start; hn = 1;
        while (hn > 0) {
            int t = ht[0];
            hn--;
            if (hn > 0) {
                float lf = hf[hn]; int lt = ht[hn]; int i = 0;
                while (true) {
                    int l = 2 * i + 1; if (l >= hn) break;
                    int m = (l + 1 < hn && hf[l + 1] < hf[l]) ? l + 1 : l;
                    if (hf[m] >= lf) break;
                    hf[i] = hf[m]; ht[i] = ht[m]; i = m;
                }
                hf[i] = lf; ht[i] = lt;
            }
            if (closed[t]) continue;
            closed[t] = true;
            if (t == goal) break;
            for (int k = 0; k < 3; k++) {
                int u = nbr[3 * t + k];
                if (u < 0 || closed[u]) continue;
                float dx = cen[3 * t] - cen[3 * u], dy = cen[3 * t + 1] - cen[3 * u + 1], dz = cen[3 * t + 2] - cen[3 * u + 2];
                float ng = g[t] + (float) Math.pow(dx * dx + dy * dy + dz * dz, e);
                if (ng >= g[u]) continue;
                g[u] = ng; prev[u] = t;
                if (hn == hf.length) { hf = Arrays.copyOf(hf, hn * 2); ht = Arrays.copyOf(ht, hn * 2); }
                int i = hn++;
                while (i > 0) {
                    int pp = (i - 1) / 2;
                    if (hf[pp] <= ng) break;
                    hf[i] = hf[pp]; ht[i] = ht[pp]; i = pp;
                }
                hf[i] = ng; ht[i] = u;
            }
        }
        if (!closed[goal]) return null;
        int n = 0;
        for (int t = goal; t != -1; t = prev[t]) n++;
        int[] res = new int[n];
        for (int t = goal; t != -1; t = prev[t]) res[--n] = t;
        return res;
    }

    /** FUN_01395440: one point per crossed edge, iteratively pulled straight (see route). */
    float[] relax(int[] corridor, Hit s, Hit d) {
        int ne = corridor.length - 1;
        float[] ax = new float[ne], az = new float[ne], bx = new float[ne], bz = new float[ne], sv = new float[ne];
        for (int i = 0; i < ne; i++) {
            int t = corridor[i], u = corridor[i + 1];
            int k = 0;
            while (k < 3 && nbr[3 * t + k] != u) k++;
            if (k == 3) throw new IllegalStateException("corridor not adjacent");
            ax[i] = vx(t, k); az[i] = vz(t, k); bx[i] = vx(t, (k + 1) % 3); bz[i] = vz(t, (k + 1) % 3);
            sv[i] = 0.5f;
        }
        for (int pass = 0; pass < 50; pass++) {
            boolean moved = false;
            for (int i = 0; i < ne; i++) {
                float px = i == 0 ? s.x : ax[i - 1] + sv[i - 1] * (bx[i - 1] - ax[i - 1]);
                float pz = i == 0 ? s.z : az[i - 1] + sv[i - 1] * (bz[i - 1] - az[i - 1]);
                float qx = i == ne - 1 ? d.x : ax[i + 1] + sv[i + 1] * (bx[i + 1] - ax[i + 1]);
                float qz = i == ne - 1 ? d.z : az[i + 1] + sv[i + 1] * (bz[i + 1] - az[i + 1]);
                float ex = bx[i] - ax[i], ez = bz[i] - az[i];
                float len = (float) Math.sqrt(ex * ex + ez * ez);
                float ns;
                if (len < 0.1f) ns = 0.1f;
                else {
                    float rx = qx - px, rz = qz - pz;           // line p -> q against edge a + s (b - a), XZ
                    float den = ex * rz - ez * rx;
                    if (Math.abs(den) < 1e-9f) continue;
                    ns = ((px - ax[i]) * rz - (pz - az[i]) * rx) / den;
                    float lo = 0.05f / len, hi = (len - 0.05f) / len;
                    if (ns < lo) ns = lo; else if (ns > hi) ns = hi;
                }
                if (Math.abs(ns - sv[i]) > 0.1f) moved = true;
                sv[i] = ns;
            }
            if (!moved) break;
        }
        float[] out = new float[2 * (ne + 2)];
        out[0] = s.x; out[1] = s.z;
        for (int i = 0; i < ne; i++) { out[2 + 2 * i] = ax[i] + sv[i] * (bx[i] - ax[i]); out[3 + 2 * i] = az[i] + sv[i] * (bz[i] - az[i]); }
        out[2 * ne + 2] = d.x; out[2 * ne + 3] = d.z;
        return out;
    }

    /** A* over triangle adjacency; node positions are centroids, start/goal use the located points. */
    int[] astar(int start, int goal, Hit sp, Hit gp) {
        if (start == goal) return new int[] { start };
        if (comp[start] != comp[goal]) return null;
        float[] g = new float[triCount];
        Arrays.fill(g, Float.MAX_VALUE);
        int[] prev = new int[triCount];
        boolean[] closed = new boolean[triCount];
        // binary heap of (f, tri)
        float[] hf = new float[64]; int[] ht = new int[64]; int hn = 0;
        g[start] = 0;
        prev[start] = -1;
        float gx = gp.x, gy = gp.y, gz = gp.z;
        hf[0] = dist(sp.x, sp.y, sp.z, gx, gy, gz); ht[0] = start; hn = 1;
        while (hn > 0) {
            int t = ht[0];
            // pop
            hn--;
            if (hn > 0) {
                float lf = hf[hn]; int lt = ht[hn]; int i = 0;
                while (true) {
                    int l = 2 * i + 1; if (l >= hn) break;
                    int m = (l + 1 < hn && hf[l + 1] < hf[l]) ? l + 1 : l;
                    if (hf[m] >= lf) break;
                    hf[i] = hf[m]; ht[i] = ht[m]; i = m;
                }
                hf[i] = lf; ht[i] = lt;
            }
            if (closed[t]) continue;
            closed[t] = true;
            if (t == goal) break;
            float tx = t == start ? sp.x : cen[3 * t], ty = t == start ? sp.y : cen[3 * t + 1], tz = t == start ? sp.z : cen[3 * t + 2];
            for (int k = 0; k < 3; k++) {
                int u = nbr[3 * t + k];
                if (u < 0 || closed[u]) continue;
                float ux = u == goal ? gx : cen[3 * u], uy = u == goal ? gy : cen[3 * u + 1], uz = u == goal ? gz : cen[3 * u + 2];
                float ng = g[t] + dist(tx, ty, tz, ux, uy, uz);
                if (ng >= g[u]) continue;
                g[u] = ng; prev[u] = t;
                float f = ng + dist(ux, uy, uz, gx, gy, gz);
                if (hn == hf.length) { hf = Arrays.copyOf(hf, hn * 2); ht = Arrays.copyOf(ht, hn * 2); }
                int i = hn++;
                while (i > 0) {
                    int p = (i - 1) / 2;
                    if (hf[p] <= f) break;
                    hf[i] = hf[p]; ht[i] = ht[p]; i = p;
                }
                hf[i] = f; ht[i] = u;
            }
        }
        if (!closed[goal]) return null;
        int n = 0;
        for (int t = goal; t != -1; t = prev[t]) n++;
        int[] res = new int[n];
        for (int t = goal; t != -1; t = prev[t]) res[--n] = t;
        return res;
    }

    private static float dist(float ax, float ay, float az, float bx, float by, float bz) {
        float dx = ax - bx, dy = ay - by, dz = az - bz;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** cross of (a - o) and (b - o) in the XZ plane; > 0 = b is left of o->a (our convention). */
    private static float cross(float ox, float oz, float ax, float az, float bx, float bz) {
        return (ax - ox) * (bz - oz) - (az - oz) * (bx - ox);
    }

    /** Simple stupid funnel algorithm (string pulling) through the corridor's shared edges, in XZ. */
    float[] funnel(int[] corridor, Hit s, Hit d) {
        int np = corridor.length + 1;
        float[] lx = new float[np], lz = new float[np], rx = new float[np], rz = new float[np];
        lx[0] = rx[0] = s.x; lz[0] = rz[0] = s.z;
        for (int i = 0; i + 1 < corridor.length; i++) {
            int t = corridor[i], u = corridor[i + 1];
            int k = 0;
            while (k < 3 && nbr[3 * t + k] != u) k++;
            if (k == 3) throw new IllegalStateException("corridor not adjacent");
            float ax = vx(t, k), az = vz(t, k), bx = vx(t, (k + 1) % 3), bz = vz(t, (k + 1) % 3);
            // orient by the travel direction from t's centroid to u's centroid
            float cx = cen[3 * t], cz = cen[3 * t + 2], ux = cen[3 * u], uz = cen[3 * u + 2];
            float sa = cross(cx, cz, ux, uz, ax, az);
            float sb = cross(cx, cz, ux, uz, bx, bz);
            if (sa > sb) { lx[i + 1] = ax; lz[i + 1] = az; rx[i + 1] = bx; rz[i + 1] = bz; }
            else { lx[i + 1] = bx; lz[i + 1] = bz; rx[i + 1] = ax; rz[i + 1] = az; }
        }
        lx[np - 1] = rx[np - 1] = d.x; lz[np - 1] = rz[np - 1] = d.z;

        float[] out = new float[2 * (np + 2)];
        int no = 0;
        out[no++] = s.x; out[no++] = s.z;
        float apx = s.x, apz = s.z, Lx = lx[0], Lz = lz[0], Rx = rx[0], Rz = rz[0];
        int ai = 0, li = 0, ri = 0;
        for (int i = 1; i < np; i++) {
            float plx = lx[i], plz = lz[i], prx = rx[i], prz = rz[i];
            // right side: tighten when the new right point is left of (or on) apex->R
            if (cross(apx, apz, Rx, Rz, prx, prz) >= 0) {
                if ((apx == Rx && apz == Rz) || cross(apx, apz, Lx, Lz, prx, prz) < 0) {
                    Rx = prx; Rz = prz; ri = i;
                } else {
                    if (no + 2 > out.length) out = Arrays.copyOf(out, out.length * 2);
                    out[no++] = Lx; out[no++] = Lz;
                    apx = Lx; apz = Lz; ai = li;
                    Rx = Lx; Rz = Lz; ri = ai;
                    i = ai;
                    continue;
                }
            }
            // left side: tighten when the new left point is right of (or on) apex->L
            if (cross(apx, apz, Lx, Lz, plx, plz) <= 0) {
                if ((apx == Lx && apz == Lz) || cross(apx, apz, Rx, Rz, plx, plz) > 0) {
                    Lx = plx; Lz = plz; li = i;
                } else {
                    if (no + 2 > out.length) out = Arrays.copyOf(out, out.length * 2);
                    out[no++] = Rx; out[no++] = Rz;
                    apx = Rx; apz = Rz; ai = ri;
                    Lx = Rx; Lz = Rz; li = ai;
                    i = ai;
                    continue;
                }
            }
        }
        float ex = d.x, ez = d.z;
        if (!(no >= 2 && out[no - 2] == ex && out[no - 1] == ez)) {
            if (no + 2 > out.length) out = Arrays.copyOf(out, out.length + 2);
            out[no++] = ex; out[no++] = ez;
        }
        return Arrays.copyOf(out, no);
    }

    // ------------------------------------------------------------------ self test
    /**
     * Loads every dfdata/pathgraphs/nm_* file, prints counts and bounds, validates the structure, checks the
     * spawnpoint position (xml-files/zones/dynamic_objects_spawnpoints.xml) against the mesh bounds and runs the
     * queries at the spawnpoint. Exit code 0 = all files pass.
     *   java -cp classes;test1048.jar dfhost.services.NavMesh [dataRoot]
     */
    public static void main(String[] args) throws Exception {
        String root = args.length > 0 ? args[0] : NativeServices.DATA_ROOT;
        File dir = new File(root, "pathgraphs");
        File[] files = dir.listFiles();
        if (files == null) { System.out.println("no directory " + dir); System.exit(2); }
        Arrays.sort(files);
        java.util.Map<String, float[]> sp = spawnpoints(new File(root, "xml-files/zones/dynamic_objects_spawnpoints.xml"));
        Random rnd = new Random(7);
        int nFiles = 0, failures = 0;
        long tris = 0, verts = 0, t0 = System.currentTimeMillis();
        int sumPts = 0, pathsOk = 0, pathsTried = 0, rpOk = 0, inside = 0, nearOk = 0;
        double pathMs = 0;
        for (File f : files) {
            if (!f.getName().startsWith("nm_")) continue;
            nFiles++;
            List<String> errs = new ArrayList<String>();
            NavMesh m;
            try { m = load(f); } catch (IOException e) { System.out.println("FAIL " + f.getName() + ": " + e.getMessage()); failures++; continue; }
            tris += m.triCount; verts += m.vertCount;
            errs.addAll(m.validate());
            String spName = f.getName().substring(3);
            float[] p = sp.get(spName.toLowerCase());
            float radius = spawnRadius(new File(root, "xml-files/object/spawnpoint/" + spName + ".xml"));
            String spInfo;
            if (p == null) { spInfo = "spawnpoint not in dynamic_objects_spawnpoints.xml"; errs.add(spInfo); }
            else {
                boolean inXZ = p[0] >= m.bounds[0] && p[0] <= m.bounds[3] && p[2] >= m.bounds[2] && p[2] <= m.bounds[5];
                if (!inXZ) errs.add("spawnpoint outside the mesh XZ bounds");
                Hit h0 = m.locate(p[0], p[1], p[2], 0);
                Hit h3 = m.locate(p[0], p[1], p[2], 3);
                if (h0 != null) inside++;
                if (h3 != null) nearOk++;
                float[][] pts = m.randomPoints(p[0], p[1], p[2], radius, 100, rnd);
                sumPts += pts.length;
                if (pts.length == 0) errs.add("no spawn points");
                for (float[] q : pts) if (m.locate(q[0], q[1], q[2], 0) == null) { errs.add("spawn point not on mesh"); break; }
                // paths: spawnpoint -> each of 5 random spawn points, plus 3 random paths
                long ps = System.nanoTime();
                for (int i = 0; i < Math.min(5, pts.length); i++) {
                    pathsTried++;
                    PathResult r = m.path(p, pts[rnd.nextInt(pts.length)], false, rnd);
                    if (r.src >= 0 && r.dst >= 0 && r.points() >= 2) { pathsOk++; String e = m.checkPath(r); if (e != null) errs.add(e); }
                }
                for (int i = 0; i < 3; i++) {
                    PathResult r = m.randomPath(p, i == 2, rnd);
                    if (r.src >= 0 && r.points() >= 2) { rpOk++; String e = m.checkPath(r); if (e != null) errs.add(e); }
                }
                pathMs += (System.nanoTime() - ps) / 1e6;
                spInfo = String.format("sp (%.1f, %.1f, %.1f) r=%.0f in-bounds=%s ray=%s near15=%s(dy %.1f) spawnPts=%d",
                        p[0], p[1], p[2], radius, inXZ, h0 != null, h3 != null, h3 == null ? 0f : h3.y - p[1], pts.length);
            }
            int maxComp = 0;
            for (int c : m.compSize) maxComp = Math.max(maxComp, c);
            System.out.println(String.format("%-18s tris=%-6d verts=%-6d nodes=%-6d comps=%-4d largest=%-6d bbox x %.1f..%.1f y %.1f..%.1f z %.1f..%.1f | %s%s",
                    spName, m.triCount, m.vertCount, m.nodeCount, m.compSize.length, maxComp,
                    m.bounds[0], m.bounds[3], m.bounds[1], m.bounds[4], m.bounds[2], m.bounds[5], spInfo,
                    errs.isEmpty() ? "" : "  FAIL: " + errs));
            if (!errs.isEmpty()) failures++;
        }
        System.out.println(String.format("NAVMESH SELFTEST %s: %d files, %d failed, %d triangles, %d vertices; spawnpoint on mesh by ray %d, within 15 m %d; "
                + "spawn points %d (avg %.1f); paths spawnpoint->spawn point %d/%d, random paths %d/%d; query time %.0f ms; total %d ms",
                failures == 0 ? "PASSED" : "FAILED", nFiles, failures, tris, verts, inside, nearOk, sumPts, nFiles == 0 ? 0 : sumPts / (double) nFiles,
                pathsOk, pathsTried, rpOk, 3 * nFiles, pathMs, System.currentTimeMillis() - t0));
        System.exit(failures == 0 && nFiles > 0 ? 0 : 1);
    }

    /** Structural checks (adjacency shares the edge and is symmetric, tree covers each triangle once, boxes nest). */
    List<String> validate() {
        List<String> e = new ArrayList<String>();
        for (int t = 0; t < triCount && e.size() < 5; t++) {
            for (int k = 0; k < 3; k++) {
                int u = nbr[3 * t + k];
                if (u < 0) continue;
                int a = idx[3 * t + k], b = idx[3 * t + (k + 1) % 3];
                boolean ha = false, hb = false, back = false;
                for (int j = 0; j < 3; j++) {
                    ha |= idx[3 * u + j] == a; hb |= idx[3 * u + j] == b; back |= nbr[3 * u + j] == t;
                }
                if (!ha || !hb) e.add("triangle " + t + " edge " + k + " neighbour " + u + " does not share the edge");
                if (!back) e.add("adjacency not symmetric " + t + "/" + u);
            }
        }
        int[] seen = new int[triCount];
        for (int n = 0; n < nodeCount; n++) {
            int o = 6 * n;
            if (nodeCount_[n] > 0) {
                for (int i = nodeFirst[n]; i < nodeFirst[n] + nodeCount_[n]; i++) {
                    int t = items[i];
                    seen[t]++;
                    for (int k = 0; k < 3; k++) {
                        float x = vx(t, k), y = vy(t, k), z = vz(t, k);
                        if (x < nodeBox[o] - 1e-2f || x > nodeBox[o + 3] + 1e-2f || y < nodeBox[o + 1] - 1e-2f || y > nodeBox[o + 4] + 1e-2f
                                || z < nodeBox[o + 2] - 1e-2f || z > nodeBox[o + 5] + 1e-2f) {
                            if (e.size() < 8) e.add("triangle " + t + " outside leaf box " + n);
                        }
                    }
                }
            } else {
                for (int c = nodeFirst[n]; c <= nodeFirst[n] + 1; c++) {
                    int q = 6 * c;
                    for (int k = 0; k < 3; k++) {
                        if (nodeBox[q + k] < nodeBox[o + k] - 1e-2f || nodeBox[q + 3 + k] > nodeBox[o + 3 + k] + 1e-2f) {
                            if (e.size() < 8) e.add("child box " + c + " outside node " + n);
                            break;
                        }
                    }
                }
            }
        }
        int miss = 0;
        for (int t = 0; t < triCount; t++) if (seen[t] != 1) miss++;
        if (miss > 0) e.add(miss + " triangles not covered exactly once by the tree");
        for (int k = 0; k < 6; k++) if (nodeCount > 0 && Math.abs(nodeBox[k] - bounds[k]) > 0.01f) { e.add("root box != vertex bounds"); break; }
        return e;
    }

    /** A path is valid when every waypoint and every segment midpoint lies over the mesh (XZ). */
    String checkPath(PathResult r) {
        for (int i = 0; i < r.points(); i++) {
            if (!overMesh(r.xz[2 * i], r.xz[2 * i + 1])) return "waypoint " + i + " off the mesh";
            if (i > 0) {
                for (int s = 1; s < 4; s++) {
                    float f = s / 4f;
                    float x = r.xz[2 * i - 2] + f * (r.xz[2 * i] - r.xz[2 * i - 2]);
                    float z = r.xz[2 * i - 1] + f * (r.xz[2 * i + 1] - r.xz[2 * i - 1]);
                    if (!overMesh(x, z)) return String.format("segment %d leaves the mesh at (%.2f, %.2f)", i, x, z);
                }
            }
        }
        return null;
    }

    boolean overMesh(float x, float z) {
        // tolerance: points on shared edges / vertices count, test a tiny cross around the point as well
        if (rayDown(x, 1e6f, z, 2e6f) != null) return true;
        final float e = 0.02f;
        return rayDown(x + e, 1e6f, z, 2e6f) != null || rayDown(x - e, 1e6f, z, 2e6f) != null
                || rayDown(x, 1e6f, z + e, 2e6f) != null || rayDown(x, 1e6f, z - e, 2e6f) != null;
    }

    static java.util.Map<String, float[]> spawnpoints(File xml) throws IOException {
        java.util.Map<String, float[]> m = new java.util.HashMap<String, float[]>();
        if (!xml.isFile()) return m;
        byte[] data = new byte[(int) xml.length()];
        InputStream in = new FileInputStream(xml);
        try { int o = 0; while (o < data.length) { int r = in.read(data, o, data.length - o); if (r < 0) break; o += r; } } finally { in.close(); }
        String s = new String(data, "UTF-8");
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile(
                "<SFVector3 X=\"([^\"]+)\" Y=\"([^\"]+)\" Z=\"([^\"]+)\"/>\\s*</Position>\\s*<DescriptionFilename>\\s*<SFString Value=\"([^\"]+)\\.xml\"").matcher(s);
        while (mt.find()) {
            m.put(mt.group(4).toLowerCase(), new float[] { Float.parseFloat(mt.group(1)), Float.parseFloat(mt.group(2)), Float.parseFloat(mt.group(3)) });
        }
        return m;
    }

    static float spawnRadius(File xml) {
        try {
            if (!xml.isFile()) return 100f;
            byte[] data = new byte[(int) xml.length()];
            InputStream in = new FileInputStream(xml);
            try { int o = 0; while (o < data.length) { int r = in.read(data, o, data.length - o); if (r < 0) break; o += r; } } finally { in.close(); }
            java.util.regex.Matcher mt = java.util.regex.Pattern.compile("<Radius>\\s*<SFFloat Value=\"([^\"]+)\"").matcher(new String(data, "UTF-8"));
            return mt.find() ? Float.parseFloat(mt.group(1)) : 100f;
        } catch (Exception e) { return 100f; }
    }
}
