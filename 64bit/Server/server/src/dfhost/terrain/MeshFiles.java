package dfhost.terrain;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Readers for the three binary geometry formats the ground height needs. All little endian.
 *
 * <b>mesh/terrain_&lt;tile&gt;.ter</b> ("SFTE", the terrain render mesh, SFTerrain* in SF3DEngine):
 * <pre>
 *  0   char[4] "SFTE"
 *  4   int32   version (1)
 *  8   int32   V vertex count          (terrain_s18: 42326)
 *  12  int32   I index count (3*T)     (terrain_s18: 184458 = 3 * 61486; the collision tree
 *                                        collision/partial/terrain_s18.static.sfaabbtreecollisionscheme.sfc
 *                                        has exactly 61486 items = these triangles)
 *  16  int32   C material chunk count (13 in s18)
 *  20  int32   1
 *  24  C x (int32 n, n x int32 texture layer ids)
 *  ..  C x 4 int32  per chunk: (triangle count?, index start, vertex start, ...) - not needed here
 *  ..  V x 32  vertex: float x, y, z (tile-local, origin = centre of the level bbox, y = world height),
 *              float nx, ny, nz, 4 bytes blend weights, 4 bytes blend indices
 *  ..  I x int32 triangle vertex indices
 * </pre>
 * The vertex block is located from the end of the file (len - 4*I - 32*V) so the chunk table need not be
 * understood exactly; the header counts are checked against that position.
 *
 * <b>mesh/&lt;name&gt;.sfm</b> ("SFME", static render mesh):
 * header int32 version, V, I, submesh/material counts, vertex stride (32 or 36 bytes, offset 24), ...,
 * material names, then V x stride vertices (position first) and I x uint16 (int32 when V &gt; 65535) indices.
 * Vertex block again located from the end: len - isz*I - stride*V. Tile pieces (s18_lake_01, terrain_v20_waterplain_coast,
 * a05_stairs_01 ...) are stored in the tile-local frame like the terrain; generic objects are object-local.
 *
 * <b>collision/partial/*.sfaabbtreecollisionscheme.sfc</b>: byte 0xC5, byte flags, byte 0, then the AABB tree in the
 * same serialisation as the navmesh files (int32 N, N x {6 float box, int32 first, int32 count}, int32 M, M x int32
 * item = index-buffer offset 3*t). flags 0x0C: tree only, the triangles are those of the .sfm/.ter index buffer
 * ("usingIndexedMeshData" in sf3dengine). flags 0x2C: followed by its own geometry: int32 I, I x int32 indices,
 * int32 V, V x 12 vertices, int32 I, I x int32 adjacency - exactly the navmesh layout (FUN_01362d50 reads both).
 */
public final class MeshFiles {

    /** Plain indexed triangle soup. */
    public static final class Soup {
        public float[] v;     // 3 * vertex count
        public float[] n;     // 3 * vertex count vertex normals, or null (collision-scheme geometry has none)
        public int[] idx;     // 3 * triangle count
        public int tris() { return idx.length / 3; }
        public float minY() { float m = Float.MAX_VALUE; for (int i = 1; i < v.length; i += 3) m = Math.min(m, v[i]); return m; }
        public float maxY() { float m = -Float.MAX_VALUE; for (int i = 1; i < v.length; i += 3) m = Math.max(m, v[i]); return m; }
        public float minX() { float m = Float.MAX_VALUE; for (int i = 0; i < v.length; i += 3) m = Math.min(m, v[i]); return m; }
        public float maxX() { float m = -Float.MAX_VALUE; for (int i = 0; i < v.length; i += 3) m = Math.max(m, v[i]); return m; }
        public float minZ() { float m = Float.MAX_VALUE; for (int i = 2; i < v.length; i += 3) m = Math.min(m, v[i]); return m; }
        public float maxZ() { float m = -Float.MAX_VALUE; for (int i = 2; i < v.length; i += 3) m = Math.max(m, v[i]); return m; }
    }

    private MeshFiles() {}

    static ByteBuffer buf(File f) throws IOException {
        return ByteBuffer.wrap(Tiles.readBytes(f)).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** mesh/terrain_*.ter */
    public static Soup readTer(File f) throws IOException {
        ByteBuffer b = buf(f);
        if (b.remaining() < 24) throw new IOException("too short: " + f);
        int magic = b.getInt(0);
        if (magic != 0x45544653) throw new IOException("not SFTE: " + f);   // 'S','F','T','E'
        int version = b.getInt(4);
        int nv = b.getInt(8), ni = b.getInt(12);
        if (version != 1) throw new IOException("SFTE version " + version + ": " + f);
        if (nv <= 0 || ni <= 0 || ni % 3 != 0) throw new IOException("bad counts V=" + nv + " I=" + ni + ": " + f);
        long vstart = (long) b.limit() - 4L * ni - 32L * nv;
        if (vstart < 24) throw new IOException("vertex block offset " + vstart + " < header: " + f);
        Soup s = new Soup();
        s.v = new float[3 * nv];
        s.n = new float[3 * nv];
        int p = (int) vstart;
        for (int i = 0; i < nv; i++) {
            s.v[3 * i] = b.getFloat(p);
            s.v[3 * i + 1] = b.getFloat(p + 4);
            s.v[3 * i + 2] = b.getFloat(p + 8);
            s.n[3 * i] = b.getFloat(p + 12);
            s.n[3 * i + 1] = b.getFloat(p + 16);
            s.n[3 * i + 2] = b.getFloat(p + 20);
            p += 32;
        }
        s.idx = new int[ni];
        for (int i = 0; i < ni; i++) {
            int k = b.getInt(p); p += 4;
            if (k < 0 || k >= nv) throw new IOException("index " + k + " out of range at " + i + ": " + f);
            s.idx[i] = k;
        }
        return s;
    }

    /** mesh/*.sfm: positions and the full index buffer. */
    public static Soup readSfm(File f) throws IOException {
        ByteBuffer b = buf(f);
        if (b.remaining() < 48) throw new IOException("too short: " + f);
        if (b.getInt(0) != 0x454d4653) throw new IOException("not SFME: " + f);   // 'S','F','M','E'
        int nv = b.getInt(8), ni = b.getInt(12), stride = b.getInt(24);
        if (nv <= 0 || ni <= 0 || ni % 3 != 0) throw new IOException("bad counts V=" + nv + " I=" + ni + ": " + f);
        if (stride < 12 || stride > 128) throw new IOException("vertex stride " + stride + ": " + f);
        int isz = -1;
        long vstart = -1;
        for (int cand = 2; cand <= 4; cand += 2) {
            long vs = (long) b.limit() - (long) cand * ni - (long) stride * nv;
            if (vs >= 28 && vs <= 65536) { isz = cand; vstart = vs; if (cand == 2 && nv <= 65536) break; }
        }
        if (isz < 0) throw new IOException("cannot locate the vertex block (V=" + nv + " I=" + ni + " stride=" + stride + " len=" + b.limit() + "): " + f);
        Soup s = new Soup();
        s.v = new float[3 * nv];
        s.n = stride >= 24 ? new float[3 * nv] : null;
        int p = (int) vstart;
        for (int i = 0; i < nv; i++) {
            s.v[3 * i] = b.getFloat(p);
            s.v[3 * i + 1] = b.getFloat(p + 4);
            s.v[3 * i + 2] = b.getFloat(p + 8);
            if (s.n != null) { s.n[3 * i] = b.getFloat(p + 12); s.n[3 * i + 1] = b.getFloat(p + 16); s.n[3 * i + 2] = b.getFloat(p + 20); }
            p += stride;
        }
        s.idx = new int[ni];
        for (int i = 0; i < ni; i++) {
            int k = isz == 2 ? (b.getShort(p) & 0xffff) : b.getInt(p);
            p += isz;
            if (k < 0 || k >= nv) throw new IOException("index " + k + " out of range at " + i + ": " + f);
            s.idx[i] = k;
        }
        return s;
    }

    /** Parsed collision scheme: which triangles (of the referenced mesh, or its own geometry) collide. */
    public static final class Collision {
        public int flags;
        public int[] items;        // triangle numbers
        public Soup own;           // non-null for flags 0x2C (self-contained geometry)
        public float[] rootBox;    // 6 floats
    }

    /** collision/partial/*.sfaabbtreecollisionscheme.sfc */
    public static Collision readCollision(File f) throws IOException {
        ByteBuffer b = buf(f);
        if (b.remaining() < 7) throw new IOException("too short: " + f);
        int magic = b.get() & 0xff;
        if (magic != 0xC5) throw new IOException("magic 0x" + Integer.toHexString(magic) + ": " + f);
        Collision c = new Collision();
        c.flags = b.get() & 0xff;
        b.get();
        int n = b.getInt();
        if (n < 0 || (long) n * 32 > b.remaining()) throw new IOException("bad node count " + n + ": " + f);
        c.rootBox = new float[6];
        for (int i = 0; i < n; i++) {
            if (i == 0) for (int k = 0; k < 6; k++) c.rootBox[k] = b.getFloat();
            else b.position(b.position() + 24);
            b.getInt(); b.getInt();
        }
        int m = b.getInt();
        if (m < 0 || (long) m * 4 > b.remaining()) throw new IOException("bad item count " + m + ": " + f);
        c.items = new int[m];
        for (int i = 0; i < m; i++) {
            int o = b.getInt();
            if (o < 0 || o % 3 != 0) throw new IOException("bad item " + o + ": " + f);
            c.items[i] = o / 3;
        }
        if (b.remaining() >= 8) {
            int ni = b.getInt();
            if (ni < 0 || ni % 3 != 0 || (long) ni * 4 > b.remaining()) throw new IOException("bad own index count " + ni + ": " + f);
            Soup s = new Soup();
            s.idx = new int[ni];
            for (int i = 0; i < ni; i++) s.idx[i] = b.getInt();
            int nv = b.getInt();
            if (nv < 0 || (long) nv * 12 > b.remaining()) throw new IOException("bad own vertex count " + nv + ": " + f);
            s.v = new float[3 * nv];
            for (int i = 0; i < s.v.length; i++) s.v[i] = b.getFloat();
            for (int i = 0; i < ni; i++) if (s.idx[i] < 0 || s.idx[i] >= nv) throw new IOException("own index out of range: " + f);
            c.own = s;
            // adjacency follows (ni ints); not needed
        }
        return c;
    }
}
