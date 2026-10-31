package dfhost.terrain;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Reader / writer for dfdata/pathgraphs/nm_&lt;spawnpoint&gt; in the exact shipped layout
 * (Source/notes/navmesh_impl.md section 1; loader FUN_012bf670 -> FUN_012bc880 -> FUN_013694e0 / FUN_01362d50):
 * <pre>
 *  int32 version = 1 | uint8 0xC5 | uint8 0x0C | uint8 0x00
 *  int32 N, N x { float min[3], max[3]; int32 first; int32 count }   (count 0: children first, first+1; else leaf)
 *  int32 M, M x int32 item (= 3 * triangle)
 *  int32 I, I x int32 vertex index
 *  int32 V, V x { float x, y, z }
 *  int32 I, I x int32 adjacency (3 * neighbour triangle across edge k, or -1)
 * </pre>
 * {@link #build} derives adjacency and the AABB tree from a triangle list the way the shipped files have them:
 * binary tree, children stored consecutively after their parent, leaves of 1..3 triangles, root box = vertex bounds.
 */
public final class NmFile {
    public int headerB5 = 0x0C, headerB6 = 0;
    public float[] nodeBox;      // 6 * N
    public int[] nodeFirst, nodeCount;
    public int[] items;          // M, stores triangle numbers (file: 3*t)
    public int[] idx;            // 3 * T
    public float[] v;            // 3 * V
    public int[] adj;            // 3 * T, triangle numbers or -1 (file: 3*n)

    public int triCount() { return idx.length / 3; }
    public int vertCount() { return v.length / 3; }
    public int nodeCount() { return nodeFirst.length; }

    public static NmFile read(File f) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(Tiles.readBytes(f)).order(ByteOrder.LITTLE_ENDIAN);
        NmFile m = new NmFile();
        try {
            int version = b.getInt();
            if (version != 1) throw new IOException("version " + version);
            int magic = b.get() & 0xff;
            if (magic != 0xC5) throw new IOException("magic " + magic);
            m.headerB5 = b.get() & 0xff;
            m.headerB6 = b.get() & 0xff;
            int n = count(b, 32);
            m.nodeBox = new float[6 * n]; m.nodeFirst = new int[n]; m.nodeCount = new int[n];
            for (int i = 0; i < n; i++) {
                for (int k = 0; k < 6; k++) m.nodeBox[6 * i + k] = b.getFloat();
                m.nodeFirst[i] = b.getInt(); m.nodeCount[i] = b.getInt();
            }
            int mm = count(b, 4);
            m.items = new int[mm];
            for (int i = 0; i < mm; i++) m.items[i] = b.getInt() / 3;
            int ni = count(b, 4);
            m.idx = new int[ni];
            for (int i = 0; i < ni; i++) m.idx[i] = b.getInt();
            int nv = count(b, 12);
            m.v = new float[3 * nv];
            for (int i = 0; i < m.v.length; i++) m.v[i] = b.getFloat();
            int na = count(b, 4);
            if (na != ni) throw new IOException("adjacency count " + na + " != " + ni);
            m.adj = new int[na];
            for (int i = 0; i < na; i++) { int a = b.getInt(); m.adj[i] = a < 0 ? -1 : a / 3; }
            if (b.remaining() != 0) throw new IOException(b.remaining() + " trailing bytes");
        } catch (java.nio.BufferUnderflowException e) {
            throw new IOException("truncated: " + f);
        }
        return m;
    }

    private static int count(ByteBuffer b, int size) throws IOException {
        int n = b.getInt();
        if (n < 0 || (long) n * size > b.remaining()) throw new IOException("bad count " + n);
        return n;
    }

    public void write(File f) throws IOException {
        byte[] data = bytes();
        File parent = f.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        OutputStream out = new FileOutputStream(f);
        try { out.write(data); } finally { out.close(); }
    }

    /** [pirate ships 2026-10-28] the file image (write() writes exactly these bytes; PirateDecks builds deck meshes in memory). */
    public byte[] bytes() throws IOException {
        int n = nodeFirst.length, t = triCount();
        ByteBuffer b = ByteBuffer.allocate(7 + 4 + 32 * n + 4 + 4 * items.length + 4 + 12 * t + 4 + 12 * vertCount() + 4 + 12 * t).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(1);
        b.put((byte) 0xC5); b.put((byte) headerB5); b.put((byte) headerB6);
        b.putInt(n);
        for (int i = 0; i < n; i++) {
            for (int k = 0; k < 6; k++) b.putFloat(nodeBox[6 * i + k]);
            b.putInt(nodeFirst[i]); b.putInt(nodeCount[i]);
        }
        b.putInt(items.length);
        for (int it : items) b.putInt(3 * it);
        b.putInt(idx.length);
        for (int i : idx) b.putInt(i);
        b.putInt(vertCount());
        for (float x : v) b.putFloat(x);
        b.putInt(adj.length);
        for (int a : adj) b.putInt(a < 0 ? -1 : 3 * a);
        if (b.remaining() != 0) throw new IOException("size mismatch");
        return b.array();
    }

    /** Vertex bounds as minX, minY, minZ, maxX, maxY, maxZ. */
    public float[] bounds() {
        float[] bb = { Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE };
        for (int i = 0; i < v.length; i += 3) for (int k = 0; k < 3; k++) { bb[k] = Math.min(bb[k], v[i + k]); bb[3 + k] = Math.max(bb[3 + k], v[i + k]); }
        return bb;
    }

    /** Heights of every triangle under (x, z) (all layers, via the AABB tree), appended to out; returns the count. */
    public int heightsAt(float x, float z, float[] out) {
        int n = 0;
        if (nodeFirst.length == 0) return 0;
        int[] stack = new int[128];
        int sp = 0;
        stack[sp++] = 0;
        while (sp > 0) {
            int nd = stack[--sp];
            int o = 6 * nd;
            if (x < nodeBox[o] - 1e-3f || x > nodeBox[o + 3] + 1e-3f || z < nodeBox[o + 2] - 1e-3f || z > nodeBox[o + 5] + 1e-3f) continue;
            if (nodeCount[nd] == 0) {
                if (sp + 2 > stack.length) stack = Arrays.copyOf(stack, stack.length * 2);
                stack[sp++] = nodeFirst[nd]; stack[sp++] = nodeFirst[nd] + 1;
            } else {
                for (int i = nodeFirst[nd]; i < nodeFirst[nd] + nodeCount[nd]; i++) {
                    int t = items[i];
                    int a = idx[3 * t], b = idx[3 * t + 1], c = idx[3 * t + 2];
                    double ax = v[3 * a], az = v[3 * a + 2], bx = v[3 * b], bz = v[3 * b + 2], cx = v[3 * c], cz = v[3 * c + 2];
                    double d = (bz - cz) * (ax - cx) + (cx - bx) * (az - cz);
                    if (Math.abs(d) < 1e-9) continue;
                    double l1 = ((bz - cz) * (x - cx) + (cx - bx) * (z - cz)) / d;
                    double l2 = ((cz - az) * (x - cx) + (ax - cx) * (z - cz)) / d;
                    double l3 = 1 - l1 - l2;
                    if (l1 < -1e-5 || l2 < -1e-5 || l3 < -1e-5) continue;
                    if (n < out.length) out[n++] = (float) (l1 * v[3 * a + 1] + l2 * v[3 * b + 1] + l3 * v[3 * c + 1]);
                }
            }
        }
        return n;
    }

    /** The triangle under (x, z) whose surface height is closest to y, or -1 (brute force; used once per mesh). */
    public int triangleAt(float x, float z, float y) {
        int best = -1;
        float bestD = Float.MAX_VALUE;
        for (int t = 0; t < triCount(); t++) {
            int a = idx[3 * t], b = idx[3 * t + 1], c = idx[3 * t + 2];
            double ax = v[3 * a], az = v[3 * a + 2], bx = v[3 * b], bz = v[3 * b + 2], cx = v[3 * c], cz = v[3 * c + 2];
            double d = (bz - cz) * (ax - cx) + (cx - bx) * (az - cz);
            if (Math.abs(d) < 1e-9) continue;
            double l1 = ((bz - cz) * (x - cx) + (cx - bx) * (z - cz)) / d;
            double l2 = ((cz - az) * (x - cx) + (ax - cx) * (z - cz)) / d;
            double l3 = 1 - l1 - l2;
            if (l1 < -1e-4 || l2 < -1e-4 || l3 < -1e-4) continue;
            float h = (float) (l1 * v[3 * a + 1] + l2 * v[3 * b + 1] + l3 * v[3 * c + 1]);
            if (Math.abs(h - y) < bestD) { bestD = Math.abs(h - y); best = t; }
        }
        return best;
    }

    // ------------------------------------------------------------------ construction

    /**
     * The triangles edge-connected (through the adjacency) with triangle start, or the largest component when
     * start &lt; 0, as a new mesh with compacted vertices. Returns the component count in count[0].
     */
    public NmFile component(int start, int[] count) {
        int t = triCount();
        int[] comp = new int[t];
        Arrays.fill(comp, -1);
        int[] stack = new int[Math.max(1, t)];
        java.util.ArrayList<Integer> sizes = new java.util.ArrayList<Integer>();
        for (int s = 0; s < t; s++) {
            if (comp[s] >= 0) continue;
            int c = sizes.size(), sp = 0, n = 0;
            comp[s] = c; stack[sp++] = s;
            while (sp > 0) {
                int u = stack[--sp]; n++;
                for (int k = 0; k < 3; k++) { int w = adj[3 * u + k]; if (w >= 0 && comp[w] < 0) { comp[w] = c; stack[sp++] = w; } }
            }
            sizes.add(n);
        }
        if (count != null && count.length > 0) count[0] = sizes.size();
        int keep = start >= 0 ? comp[start] : 0;
        if (start < 0) for (int c = 1; c < sizes.size(); c++) if (sizes.get(c) > sizes.get(keep)) keep = c;
        if (sizes.size() == 1) return this;
        int[] vmap = new int[vertCount()];
        Arrays.fill(vmap, -1);
        int nv = 0, nt = 0;
        for (int i = 0; i < t; i++) if (comp[i] == keep) { nt++; for (int k = 0; k < 3; k++) if (vmap[idx[3 * i + k]] < 0) vmap[idx[3 * i + k]] = nv++; }
        float[] nvv = new float[3 * nv];
        for (int i = 0; i < vmap.length; i++) if (vmap[i] >= 0) System.arraycopy(v, 3 * i, nvv, 3 * vmap[i], 3);
        int[] nidx = new int[3 * nt];
        int p = 0;
        for (int i = 0; i < t; i++) if (comp[i] == keep) for (int k = 0; k < 3; k++) nidx[p++] = vmap[idx[3 * i + k]];
        return build(nvv, nidx);
    }

    /** Builds adjacency and the AABB tree for an indexed triangle list (vertices must all be referenced). */
    public static NmFile build(float[] v, int[] idx) {
        NmFile m = new NmFile();
        m.v = v;
        m.idx = idx;
        int t = idx.length / 3;
        // adjacency: edge (a,b) -> triangle*3+k, matched with the reverse edge (b,a) or the same orientation
        Map<Long, Integer> edges = new HashMap<Long, Integer>(2 * idx.length);
        m.adj = new int[idx.length];
        Arrays.fill(m.adj, -1);
        for (int i = 0; i < t; i++) {
            for (int k = 0; k < 3; k++) {
                int a = idx[3 * i + k], b = idx[3 * i + (k + 1) % 3];
                long key = a < b ? ((long) a << 32) | b : ((long) b << 32) | a;
                Integer other = edges.get(key);
                if (other == null) edges.put(key, 3 * i + k);
                else {
                    m.adj[3 * i + k] = other / 3;
                    m.adj[other] = i;
                }
            }
        }
        // AABB tree
        float[] cen = new float[3 * t];
        for (int i = 0; i < t; i++) for (int k = 0; k < 3; k++) cen[3 * i + k] = (v[3 * idx[3 * i] + k] + v[3 * idx[3 * i + 1] + k] + v[3 * idx[3 * i + 2] + k]) / 3f;
        int[] order = new int[t];
        for (int i = 0; i < t; i++) order[i] = i;
        TreeBuilder tb = new TreeBuilder(m, cen, order);
        tb.nodes.add(null);
        tb.build(0, 0, t);
        int n = tb.nodes.size();
        m.nodeBox = new float[6 * n]; m.nodeFirst = new int[n]; m.nodeCount = new int[n];
        for (int i = 0; i < n; i++) {
            float[] nd = tb.nodes.get(i);
            System.arraycopy(nd, 0, m.nodeBox, 6 * i, 6);
            m.nodeFirst[i] = (int) nd[6]; m.nodeCount[i] = (int) nd[7];
        }
        m.items = new int[tb.items.size()];
        for (int i = 0; i < m.items.length; i++) m.items[i] = tb.items.get(i);
        return m;
    }

    private static final class TreeBuilder {
        static final int LEAF = 3;
        final NmFile m; final float[] cen; final int[] order;
        final java.util.ArrayList<float[]> nodes = new java.util.ArrayList<float[]>();
        final java.util.ArrayList<Integer> items = new java.util.ArrayList<Integer>();
        TreeBuilder(NmFile m, float[] cen, int[] order) { this.m = m; this.cen = cen; this.order = order; }

        void build(int node, int from, int to) {
            float[] nd = new float[8];
            Arrays.fill(nd, 0, 3, Float.MAX_VALUE); Arrays.fill(nd, 3, 6, -Float.MAX_VALUE);
            float[] cmin = { Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE }, cmax = { -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE };
            for (int i = from; i < to; i++) {
                int t = order[i];
                for (int c = 0; c < 3; c++) {
                    int vi = m.idx[3 * t + c];
                    for (int k = 0; k < 3; k++) { nd[k] = Math.min(nd[k], m.v[3 * vi + k]); nd[3 + k] = Math.max(nd[3 + k], m.v[3 * vi + k]); }
                }
                for (int k = 0; k < 3; k++) { cmin[k] = Math.min(cmin[k], cen[3 * t + k]); cmax[k] = Math.max(cmax[k], cen[3 * t + k]); }
            }
            int count = to - from;
            if (count <= LEAF) {
                nd[6] = items.size(); nd[7] = count;
                for (int i = from; i < to; i++) items.add(order[i]);
                nodes.set(node, nd);
                return;
            }
            int axis = 0;
            for (int k = 1; k < 3; k++) if (cmax[k] - cmin[k] > cmax[axis] - cmin[axis]) axis = k;
            // median split along the axis (partial sort)
            sortRange(from, to, axis);
            int mid = (from + to) / 2;
            int child = nodes.size();
            nodes.add(null); nodes.add(null);
            nd[6] = child; nd[7] = 0;
            nodes.set(node, nd);
            build(child, from, mid);
            build(child + 1, mid, to);
        }

        private void sortRange(int from, int to, final int axis) {
            Integer[] tmp = new Integer[to - from];
            for (int i = from; i < to; i++) tmp[i - from] = order[i];
            Arrays.sort(tmp, new java.util.Comparator<Integer>() {
                public int compare(Integer a, Integer b) { return Float.compare(cen[3 * a + axis], cen[3 * b + axis]); }
            });
            for (int i = from; i < to; i++) order[i] = tmp[i - from];
        }
    }
}
