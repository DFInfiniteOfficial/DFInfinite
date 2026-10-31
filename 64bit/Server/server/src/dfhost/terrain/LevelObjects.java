package dfhost.terrain;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Placed objects of a level: the object records of level/&lt;level&gt;.lvl resolved to the object definitions of
 * dfdata/xml/**.xml, and their static collision geometry transformed into world coordinates. This is the
 * "placed geometry" surface source of the navmesh generator (dungeon floors, buildings, ruins, bridges ...).
 *
 * <b>level/&lt;name&gt;.lvl</b> ("SFLV", little endian):
 * <pre>
 *  0   "SFLV", int32 1, float centre x, y, z, float radius, int32 N
 *  28  N x 37 bytes: int32 guid, int32 2, uint8 flags, float x, y, z (world), float rx, ry, rz (radians),
 *      int32 type id
 *  ..  int32 N2, N2 x { int32 guid, int32 2, int32 slot }   (slot = item index in the tree below; a few lights have none)
 *  ..  int32 T, T x { float min[3], max[3] (relative to the centre), int32 first, int32 count }  AABB tree over the
 *      objects: a leaf with count 1 at item slot s is the bounding box of the object whose slot is s
 *  ..  int32 M, M x int32 items (all zero in the shipped files)
 * </pre>
 * The type ids (65589, 72048 ...) are the worldbuilder's object database keys and appear nowhere else in the data.
 * They are recovered here from the leaf boxes: a leaf box is the axis aligned bounds of the object's <i>rotated
 * render mesh</i> padded by exactly 0.2 m on every side (verified on 11,209 yaw-only and 4,631 fully rotated
 * instances, median error 0.0004 m), and the xml object definitions carry the unrotated mesh bounds
 * (VisibilityInformation/BoundingInformation/BoundingBox) plus the mesh and collision scheme file names. The
 * rotation is R = Ry(ry) * Rx(rx) * Rz(rz) (column vectors, right handed, verified with the mesh vertices).
 * Resolution: shortlist by the rotated xml box, confirm with the tight bounds of the rotated mesh vertices.
 * Variants that share one mesh size (ice / stone / burrows cave kits, tapestry 01..03) stay ambiguous by nature;
 * the pick is recorded in {@link #notes}.
 */
public final class LevelObjects {
    public static final float PAD = 0.2f;

    /** One SFObject definition of dfdata/xml. */
    public static final class XmlObject {
        public String path;           // relative to dfdata/xml, forward slashes
        public String mesh;           // render mesh file name (mesh/<mesh>), may be null
        public float[] bb;            // unrotated bounds min xyz, max xyz, or null
        public String schemeType;     // SFAABBTREECOLLISIONSCHEME / SFSPHERE... / SFDUMMYCOLLISIONSCHEME / null
        public String schemeFile;     // collision/partial/<schemeFile>
        public boolean animated;
        public String folder() { int i = path.lastIndexOf('/'); return i < 0 ? "" : path.substring(0, i); }
        public String toString() { return path; }
    }

    /** One object record of a .lvl file. */
    public static final class Placed {
        public int guid, typeId, flags;
        public float x, y, z, rx, ry, rz;
        public float[] box;           // world bounds from the tree leaf, or null; padded by PAD
        public boolean single;        // leaf holds only this object (box is its own)
        public XmlObject type;        // resolved definition or null
        /** Rotation matrix R = Ry * Rx * Rz, row major. */
        public float[] rotation() { return LevelObjects.rotation(rx, ry, rz); }
    }

    public static final class Lvl {
        public String name;
        public float cx, cy, cz, radius;
        public final List<Placed> objects = new ArrayList<Placed>();
    }

    /** Collision geometry of one placed object in world coordinates. */
    public static final class PlacedSoup {
        public MeshFiles.Soup soup;
        public boolean liquid;
        public String name;
        public Placed placed;
    }

    public final File root;
    /**
     * [DF64 tree collision 2026-10-28] Data overlay (-Ddfhost.collisionOverlay=&lt;folder&gt;, e.g. 64bit\Client\data_trees_v1), or null.
     * &lt;overlay&gt;/collision/partial/* is indexed after dfdata's folder and wins in {@link #collisionFile(String)};
     * &lt;overlay&gt;/xml/&lt;path&gt; wins in {@link #definition(String)} and the library scan. Unset / "off" = dfdata only (unchanged).
     */
    public final File overlay;
    public int overlaySchemes, overlayXml;
    public final List<XmlObject> library = new ArrayList<XmlObject>();
    public final Map<String, XmlObject> byPath = new HashMap<String, XmlObject>();
    public final Map<Integer, XmlObject> types = new HashMap<Integer, XmlObject>();
    public final Map<Integer, String> notes = new TreeMap<Integer, String>();      // ambiguity / loose matches
    public final Map<Integer, String> unresolved = new TreeMap<Integer, String>();
    public int xmlFiles;
    private final Map<String, String> meshDir = new HashMap<String, String>();      // lower case -> real name
    private final Map<String, File> collDir = new HashMap<String, File>();          // lower case -> file (overlay wins)
    private final Map<String, Lvl> lvlCache = new HashMap<String, Lvl>();
    private final Map<String, float[]> vertCache = new LinkedHashMap<String, float[]>(64, 0.75f, true);
    private long vertCacheFloats;
    private final Map<String, MeshFiles.Soup> collCache = new LinkedHashMap<String, MeshFiles.Soup>(64, 0.75f, true);
    private long collCacheFloats;
    public boolean verbose;

    public LevelObjects(File root) throws IOException { this(root, true); }

    /**
     * [static occlusion 2026-10-21] scanLibrary=false indexes only the mesh / collision folders and skips the 7 s scan of
     * the 23,767 xml files: the caller supplies the type table itself (StaticWorld reads a precomputed type id -&gt;
     * xml path table and parses only the definitions it meets with {@link #definition(String)}).
     */
    public LevelObjects(File root, boolean scanLibrary) throws IOException {
        this.root = root;
        this.overlay = overlayFolder();
        index(new File(root, "mesh"), meshDir);
        indexFiles(new File(root, "collision/partial"), collDir);
        if (overlay != null) {
            overlaySchemes = indexFiles(new File(overlay, "collision/partial"), collDir);
            overlayXml = countXml(new File(overlay, "xml"));
            System.out.println("LevelObjects: collision overlay " + overlay + ": " + overlaySchemes + " scheme files, " + overlayXml + " xml definitions");
        }
        if (scanLibrary) scanXml(new File(root, "xml"), "");
        Collections.sort(library, new Comparator<XmlObject>() { public int compare(XmlObject a, XmlObject b) { return a.path.compareTo(b.path); } });
    }

    /** [static occlusion 2026-10-21] The definition dfdata/xml/&lt;path&gt; (cached in byPath), or null. */
    public synchronized XmlObject definition(String path) {
        XmlObject o = byPath.get(path);
        if (o != null || byPath.containsKey(path)) return o;
        try { o = parseXml(xmlFile(path), path); } catch (IOException e) { o = null; }
        byPath.put(path, o);
        return o;
    }

    /** [static occlusion 2026-10-21] Cache limits in floats (the navmesh tools keep the large defaults; a game host lowers them). */
    public long vertCacheLimit = 60000000L, collCacheLimit = 80000000L;

    private static void index(File dir, Map<String, String> out) {
        String[] names = dir.list();
        if (names == null) return;
        for (String n : names) out.put(n.toLowerCase(Locale.ROOT), n);
    }

    public File meshFile(String name) { String r = meshDir.get(name.toLowerCase(Locale.ROOT)); return r == null ? null : new File(root, "mesh/" + r); }
    public File collisionFile(String name) { return collDir.get(name.toLowerCase(Locale.ROOT)); }

    /** [DF64 tree collision] The property dfhost.collisionOverlay as a folder with collision/partial, or null (unset, "off", "none", missing). */
    static File overlayFolder() {
        String v = System.getProperty("dfhost.collisionOverlay", "").trim();
        if (v.length() == 0 || v.equalsIgnoreCase("off") || v.equalsIgnoreCase("none") || v.equalsIgnoreCase("false")) return null;
        File f = new File(v);
        if (!new File(f, "collision/partial").isDirectory()) { System.out.println("LevelObjects: collision overlay " + f + " has no collision/partial folder - ignored"); return null; }
        return f;
    }

    private static int indexFiles(File dir, Map<String, File> out) {
        String[] names = dir.list();
        if (names == null) return 0;
        int n = 0;
        for (String nm : names) { out.put(nm.toLowerCase(Locale.ROOT), new File(dir, nm)); n++; }   // like index(): no per-file stat
        return n;
    }

    private static int countXml(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int n = 0;
        for (File f : files) n += f.isDirectory() ? countXml(f) : f.getName().toLowerCase(Locale.ROOT).endsWith(".xml") ? 1 : 0;
        return n;
    }

    /** dfdata/xml/&lt;path&gt;, or the overlay's copy when it has one. */
    public File xmlFile(String path) {
        if (overlay != null) { File o = new File(overlay, "xml/" + path); if (o.isFile()) return o; }
        return new File(root, "xml/" + path);
    }

    // ------------------------------------------------------------------ xml object definitions

    private void scanXml(File dir, String rel) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) return;
        Arrays.sort(files);
        for (File f : files) {
            if (f.isDirectory()) { scanXml(f, rel + f.getName() + "/"); continue; }
            if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".xml")) continue;
            xmlFiles++;
            XmlObject o = parseXml(overlay != null ? xmlFile(rel + f.getName()) : f, rel + f.getName());
            if (o == null) continue;
            byPath.put(o.path, o);
            if (o.bb != null) library.add(o);
        }
    }

    static XmlObject parseXml(File f, String rel) throws IOException {
        String s = new String(Tiles.readBytes(f), "ISO-8859-1");
        int ot = s.indexOf("<ObjectType>");
        if (ot < 0) return null;
        String type = value(s, s.indexOf("<SFString", ot));
        XmlObject o = new XmlObject();
        o.path = rel;
        o.animated = type != null && type.equalsIgnoreCase("ANIMATEDOBJECT");
        int fn = s.indexOf("<FileName>");
        if (fn >= 0) {
            int nm = s.indexOf("<Normal>", fn);
            if (nm >= 0) o.mesh = value(s, s.indexOf("<SFString", nm));
        }
        int bb = s.indexOf("<BoundingBox>");
        if (bb >= 0) {
            int mn = s.indexOf("<Min>", bb), mx = s.indexOf("<Max>", bb);
            if (mn >= 0 && mx >= 0) {
                float[] a = vec3(s, s.indexOf("<SFVector3", mn)), b = vec3(s, s.indexOf("<SFVector3", mx));
                if (a != null && b != null) o.bb = new float[] { a[0], a[1], a[2], b[0], b[1], b[2] };
            }
        }
        int sc = s.indexOf("<StaticScheme>");
        if (sc >= 0) {
            int end = s.indexOf("</StaticScheme>", sc);
            o.schemeType = attr(s, sc, end, "<Type Value=\"");
            o.schemeFile = attr(s, sc, end, "<FileName Value=\"");
        }
        return o;
    }

    private static String value(String s, int at) {
        if (at < 0) return null;
        int q = s.indexOf("Value=\"", at);
        if (q < 0) return null;
        int e = s.indexOf('"', q + 7);
        return e < 0 ? null : s.substring(q + 7, e);
    }

    private static String attr(String s, int from, int to, String key) {
        int i = s.indexOf(key, from);
        if (i < 0 || (to >= 0 && i > to)) return null;
        int e = s.indexOf('"', i + key.length());
        return e < 0 ? null : s.substring(i + key.length(), e);
    }

    private static float[] vec3(String s, int at) {
        if (at < 0) return null;
        try {
            int x = s.indexOf("X=\"", at), y = s.indexOf("Y=\"", at), z = s.indexOf("Z=\"", at);
            if (x < 0 || y < 0 || z < 0) return null;
            return new float[] { Float.parseFloat(s.substring(x + 3, s.indexOf('"', x + 3))), Float.parseFloat(s.substring(y + 3, s.indexOf('"', y + 3))), Float.parseFloat(s.substring(z + 3, s.indexOf('"', z + 3))) };
        } catch (NumberFormatException e) { return null; }
    }

    // ------------------------------------------------------------------ .lvl files

    public static Lvl readLvl(File f) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(Tiles.readBytes(f)).order(ByteOrder.LITTLE_ENDIAN);
        if (b.remaining() < 28 || b.getInt(0) != 0x564c4653) throw new IOException("not SFLV: " + f);   // 'S','F','L','V'
        Lvl l = new Lvl();
        l.name = f.getName().toLowerCase(Locale.ROOT).replace(".lvl", "");
        l.cx = b.getFloat(8); l.cy = b.getFloat(12); l.cz = b.getFloat(16); l.radius = b.getFloat(20);
        int n = b.getInt(24);
        if (n < 0 || 28 + 37L * n > b.limit()) throw new IOException("bad object count " + n + ": " + f);
        int p = 28;
        Map<Integer, Placed> byGuid = new HashMap<Integer, Placed>();
        for (int i = 0; i < n; i++) {
            Placed o = new Placed();
            o.guid = b.getInt(p); o.flags = b.get(p + 8) & 0xff;
            o.x = b.getFloat(p + 9); o.y = b.getFloat(p + 13); o.z = b.getFloat(p + 17);
            o.rx = b.getFloat(p + 21); o.ry = b.getFloat(p + 25); o.rz = b.getFloat(p + 29);
            o.typeId = b.getInt(p + 33);
            l.objects.add(o);
            byGuid.put(o.guid, o);
            p += 37;
        }
        if (p + 4 > b.limit()) return l;
        int n2 = b.getInt(p); p += 4;
        if (n2 < 0 || p + 12L * n2 > b.limit()) return l;
        Map<Integer, Placed> bySlot = new HashMap<Integer, Placed>();
        for (int i = 0; i < n2; i++) {
            Placed o = byGuid.get(b.getInt(p));
            int slot = b.getInt(p + 8);
            if (o != null) bySlot.put(slot, o);
            p += 12;
        }
        if (p + 4 > b.limit()) return l;
        int t = b.getInt(p); p += 4;
        if (t < 0 || p + 32L * t > b.limit()) return l;
        for (int i = 0; i < t; i++) {
            int first = b.getInt(p + 24), count = b.getInt(p + 28);
            if (count > 0) {
                float[] box = { b.getFloat(p) + l.cx, b.getFloat(p + 4) + l.cy, b.getFloat(p + 8) + l.cz, b.getFloat(p + 12) + l.cx, b.getFloat(p + 16) + l.cy, b.getFloat(p + 20) + l.cz };
                for (int k = 0; k < count; k++) {
                    Placed o = bySlot.get(first + k);
                    if (o != null) { o.box = box; o.single = count == 1; }
                }
            }
            p += 32;
        }
        return l;
    }

    /** The .lvl of a zones.xml level (cached), or null when the file is missing. */
    public synchronized Lvl level(Tiles.Level level) {
        Lvl l = lvlCache.get(level.name);
        if (l != null || lvlCache.containsKey(level.name)) return l;
        File f = new File(root, "level/" + level.file);
        if (!f.isFile()) f = new File(root, "level/" + level.name + ".lvl");
        try { l = f.isFile() ? readLvl(f) : null; } catch (IOException e) { l = null; }
        lvlCache.put(level.name, l);
        return l;
    }

    /** [static occlusion 2026-10-21] Drop a cached .lvl (a game host keeps only the levels it has loaded). */
    public synchronized void forget(String levelName) { lvlCache.remove(levelName); }

    // ------------------------------------------------------------------ rotation

    /** R = Ry(ry) * Rx(rx) * Rz(rz), row major 3x3; world = R * local + position. */
    public static float[] rotation(float rx, float ry, float rz) {
        double cx = Math.cos(rx), sx = Math.sin(rx), cy = Math.cos(ry), sy = Math.sin(ry), cz = Math.cos(rz), sz = Math.sin(rz);
        // Rx * Rz
        double[] a = { cz, -sz, 0, cx * sz, cx * cz, -sx, sx * sz, sx * cz, cx };
        // Ry * (Rx * Rz)
        return new float[] {
            (float) (cy * a[0] + sy * a[6]), (float) (cy * a[1] + sy * a[7]), (float) (cy * a[2] + sy * a[8]),
            (float) a[3], (float) a[4], (float) a[5],
            (float) (-sy * a[0] + cy * a[6]), (float) (-sy * a[1] + cy * a[7]), (float) (-sy * a[2] + cy * a[8]) };
    }

    static boolean identity(float rx, float ry, float rz) { return Math.abs(rx) < 1e-4f && Math.abs(ry) < 1e-4f && Math.abs(rz) < 1e-4f; }

    /** Bounds of the 8 corners of bb under R. */
    static float[] rotatedBox(float[] bb, float[] R) {
        float[] o = { Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE };
        for (int c = 0; c < 8; c++) {
            float x = bb[(c & 1) == 0 ? 0 : 3], y = bb[(c & 2) == 0 ? 1 : 4], z = bb[(c & 4) == 0 ? 2 : 5];
            for (int k = 0; k < 3; k++) {
                float v = R[3 * k] * x + R[3 * k + 1] * y + R[3 * k + 2] * z;
                o[k] = Math.min(o[k], v); o[3 + k] = Math.max(o[3 + k], v);
            }
        }
        return o;
    }

    static float[] tightBox(float[] verts, float[] R) {
        float[] o = { Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE };
        for (int i = 0; i < verts.length; i += 3) {
            float x = verts[i], y = verts[i + 1], z = verts[i + 2];
            for (int k = 0; k < 3; k++) {
                float v = R[3 * k] * x + R[3 * k + 1] * y + R[3 * k + 2] * z;
                if (v < o[k]) o[k] = v;
                if (v > o[3 + k]) o[3 + k] = v;
            }
        }
        return o;
    }

    private synchronized float[] vertices(String mesh) {
        String key = mesh.toLowerCase(Locale.ROOT);
        float[] v = vertCache.get(key);
        if (v != null || vertCache.containsKey(key)) return v;
        File f = meshFile(mesh);
        try { v = f == null ? null : MeshFiles.readSfm(f).v; } catch (IOException e) { v = null; }
        if (v != null) {
            vertCacheFloats += v.length;
            while (vertCacheFloats > vertCacheLimit && !vertCache.isEmpty()) {
                String first = vertCache.keySet().iterator().next();
                float[] old = vertCache.remove(first);
                if (old != null) vertCacheFloats -= old.length;
            }
        }
        vertCache.put(key, v);
        return v;
    }

    // ------------------------------------------------------------------ type resolution

    private static final class Cand { XmlObject o; float err; Cand(XmlObject o, float e) { this.o = o; this.err = e; } }

    /** Resolves the type ids of the given levels (adds to {@link #types}); returns the number newly resolved. */
    public synchronized int resolve(Collection<Lvl> levels) {
        Map<Integer, List<Placed>> inst = new HashMap<Integer, List<Placed>>();
        Map<Integer, Integer> count = new TreeMap<Integer, Integer>();
        for (Lvl l : levels) for (Placed o : l.objects) {
            Integer c = count.get(o.typeId); count.put(o.typeId, c == null ? 1 : c + 1);
            if (o.box == null || !o.single) continue;
            List<Placed> li = inst.get(o.typeId);
            if (li == null) inst.put(o.typeId, li = new ArrayList<Placed>());
            li.add(o);
        }
        int done = 0;
        for (Map.Entry<Integer, Integer> e : count.entrySet()) {
            int tid = e.getKey();
            if (types.containsKey(tid)) continue;
            List<Placed> li = inst.get(tid);
            if (li == null) { unresolved.put(tid, "no single-object leaf box (" + e.getValue() + " objects)"); continue; }
            // least rotated instances first
            Collections.sort(li, new Comparator<Placed>() {
                public int compare(Placed a, Placed b) { return Float.compare(Math.abs(a.rx) + Math.abs(a.rz) + 0.01f * Math.abs(a.ry), Math.abs(b.rx) + Math.abs(b.rz) + 0.01f * Math.abs(b.ry)); }
            });
            String why = null;
            for (int k = 0; k < Math.min(3, li.size()); k++) {
                Placed p = li.get(k);
                float[] rel = { p.box[0] - p.x + PAD, p.box[1] - p.y + PAD, p.box[2] - p.z + PAD, p.box[3] - p.x - PAD, p.box[4] - p.y - PAD, p.box[5] - p.z - PAD };
                List<Cand> c = candidates(rel, p.rotation());
                if (c.isEmpty()) { why = "no xml object with matching bounds " + fmt(rel) + " rot (" + fmt3(p.rx, p.ry, p.rz) + ")"; continue; }
                Cand best = c.get(0);
                if (best.err > 0.3f) { why = String.format(Locale.ROOT, "closest xml object %s off by %.2f m", best.o.path, best.err); continue; }
                // ties: same error within 2 cm and a different mesh
                List<String> alt = new ArrayList<String>();
                for (int i = 1; i < c.size() && c.get(i).err < best.err + 0.02f; i++) if (!same(c.get(i).o, best.o)) alt.add(c.get(i).o.path);
                types.put(tid, best.o);
                done++;
                if (!alt.isEmpty()) notes.put(tid, "ambiguous: " + best.o.path + " chosen over " + alt);
                else if (best.err > 0.05f) notes.put(tid, String.format(Locale.ROOT, "loose match %.2f m: %s", best.err, best.o.path));
                why = null;
                break;
            }
            if (why != null && !types.containsKey(tid)) unresolved.put(tid, why + " (" + e.getValue() + " objects)");
        }
        for (Lvl l : levels) for (Placed o : l.objects) o.type = types.get(o.typeId);
        return done;
    }

    private static boolean same(XmlObject a, XmlObject b) {
        return a.mesh != null && b.mesh != null && a.mesh.equalsIgnoreCase(b.mesh);
    }

    /** Library objects whose rotated bounds could produce rel, confirmed with the tight rotated mesh bounds; sorted by error. */
    private List<Cand> candidates(float[] rel, float[] R) {
        boolean id = Math.abs(R[0] - 1) < 1e-6 && Math.abs(R[4] - 1) < 1e-6 && Math.abs(R[8] - 1) < 1e-6;
        List<Cand> pre = new ArrayList<Cand>();
        float relDx = rel[3] - rel[0], relDy = rel[4] - rel[1], relDz = rel[5] - rel[2];
        for (XmlObject o : library) {
            float[] rb = id ? o.bb : rotatedBox(o.bb, R);
            // the tight box lies inside the rotated box; sizes must be comparable
            float tol = 0.12f;
            if (rb[0] > rel[0] + tol || rb[1] > rel[1] + tol || rb[2] > rel[2] + tol || rb[3] < rel[3] - tol || rb[4] < rel[4] - tol || rb[5] < rel[5] - tol) continue;
            float dx = rb[3] - rb[0], dy = rb[4] - rb[1], dz = rb[5] - rb[2];
            if (relDx < 0.45f * dx - tol || relDy < 0.45f * dy - tol || relDz < 0.45f * dz - tol) continue;
            float err = 0;
            for (int k = 0; k < 6; k++) err = Math.max(err, Math.abs(rb[k] - rel[k]));
            pre.add(new Cand(o, err));
        }
        Collections.sort(pre, new Comparator<Cand>() { public int compare(Cand a, Cand b) { return Float.compare(a.err, b.err); } });
        List<Cand> out = new ArrayList<Cand>();
        int checked = 0;
        for (Cand c : pre) {
            if (checked >= 40 && !out.isEmpty()) break;
            if (c.o.mesh == null) continue;
            float[] v = vertices(c.o.mesh);
            checked++;
            if (v == null) {
                // no mesh file: trust the xml box only when it matches exactly and nothing better exists
                if (id && c.err < 0.03f) out.add(new Cand(c.o, c.err + 0.02f));
                continue;
            }
            float[] tb = tightBox(v, R);
            float err = 0;
            for (int k = 0; k < 6; k++) err = Math.max(err, Math.abs(tb[k] - rel[k]));
            out.add(new Cand(c.o, err));
        }
        Collections.sort(out, new Comparator<Cand>() { public int compare(Cand a, Cand b) { return Float.compare(a.err, b.err); } });
        return out;
    }

    static String fmt(float[] b) { StringBuilder sb = new StringBuilder("["); for (int i = 0; i < b.length; i++) sb.append(i == 0 ? "" : ", ").append(String.format(Locale.ROOT, "%.2f", b[i])); return sb.append(']').toString(); }
    static String fmt3(float a, float b, float c) { return String.format(Locale.ROOT, "%.3f, %.3f, %.3f", a, b, c); }

    // ------------------------------------------------------------------ geometry

    /** Object-local collision geometry of a static AABB-tree scheme (cached). */
    private synchronized MeshFiles.Soup collisionSoup(XmlObject o) {
        String key = o.schemeFile.toLowerCase(Locale.ROOT);
        MeshFiles.Soup s = collCache.get(key);
        if (s != null || collCache.containsKey(key)) return s;
        try {
            File f = collisionFile(o.schemeFile);
            if (f == null) { collCache.put(key, null); return null; }
            MeshFiles.Collision c = MeshFiles.readCollision(f);
            if (c.own != null) {
                s = c.own;
            } else {
                String base = key;
                int i = base.indexOf(".static.");
                if (i > 0) base = base.substring(0, i);
                if (!base.endsWith(".sfm")) base = base + ".sfm";
                File mf = meshFile(base);
                if (mf == null && o.mesh != null) mf = meshFile(o.mesh);
                if (mf == null) { collCache.put(key, null); return null; }
                MeshFiles.Soup m = MeshFiles.readSfm(mf);
                s = new MeshFiles.Soup();
                s.v = m.v; s.n = m.n;
                int[] idx = new int[3 * c.items.length];
                int p = 0;
                for (int t : c.items) {
                    if (3 * t + 2 >= m.idx.length) continue;
                    idx[p++] = m.idx[3 * t]; idx[p++] = m.idx[3 * t + 1]; idx[p++] = m.idx[3 * t + 2];
                }
                s.idx = p == idx.length ? idx : Arrays.copyOf(idx, p);
            }
        } catch (IOException e) {
            s = null;
        }
        if (s != null) {
            collCacheFloats += s.v.length + s.idx.length;
            while (collCacheFloats > collCacheLimit && !collCache.isEmpty()) {
                String first = collCache.keySet().iterator().next();
                MeshFiles.Soup old = collCache.remove(first);
                if (old != null) collCacheFloats -= old.v.length + old.idx.length;
            }
        }
        collCache.put(key, s);
        return s;
    }

    /** [faithful melee 2026-10-29] DiscService: the definition of a dynamic object (clan wall, gate, cannon ...) read from its own file. */
    public static XmlObject parseDefinition(File f, String rel) throws IOException { return parseXml(f, rel); }

    /** [faithful melee 2026-10-29] DiscService: object-local triangles of a definition's static AABB-tree scheme (cached), or null. */
    public MeshFiles.Soup localCollision(XmlObject o) { return usable(o) ? collisionSoup(o) : null; }

    public static boolean usable(XmlObject o) {
        return o != null && o.schemeType != null && o.schemeType.equalsIgnoreCase("SFAABBTREECOLLISIONSCHEME") && o.schemeFile != null && !o.animated;
    }

    /** Terrain pieces come from the .ter / tile pieces already; the .lvl also lists them as objects. */
    public static boolean isTerrainObject(XmlObject o) {
        String m = o.mesh == null ? "" : o.mesh.toLowerCase(Locale.ROOT);
        return o.path.toLowerCase(Locale.ROOT).startsWith("terrain/") || m.startsWith("terrain_");
    }

    /** Statistics of the last geometry() call. */
    public static final class GeometryStats { public int objects, resolved, usable, placed, skippedTerrain, noScheme, small, tris; public final List<String> missing = new ArrayList<String>(); }

    /**
     * Objects whose footprint is smaller than this (both XZ extents, m) or flatter than 0.25 m are left out: torches,
     * pots, mugs, candles, rugs and floor decals would punch holes into the grid (or lift it by centimetres) at the cost
     * of thousands of triangles without changing where a monster can walk. Liquids are always kept.
     */
    public float minObjectSize = 0.6f;

    boolean tooSmall(XmlObject o) {
        if (o.bb == null || TerrainTile.isLiquidName(o.mesh != null ? o.mesh : o.path)) return false;
        float dx = o.bb[3] - o.bb[0], dy = o.bb[4] - o.bb[1], dz = o.bb[5] - o.bb[2];
        return (dx < minObjectSize && dz < minObjectSize) || dy < 0.25f;
    }

    /**
     * World-space collision geometry of every resolved object of the level with a static AABB-tree scheme.
     * skipNames: lower-case piece names (without extension) already loaded as tile pieces, or null.
     */
    public List<PlacedSoup> geometry(Lvl l, java.util.Set<String> skipNames, GeometryStats st) {
        List<PlacedSoup> out = new ArrayList<PlacedSoup>();
        if (l == null) return out;
        if (st == null) st = new GeometryStats();
        for (Placed p : l.objects) {
            st.objects++;
            XmlObject o = p.type;
            if (o == null) continue;
            st.resolved++;
            if (isTerrainObject(o)) { st.skippedTerrain++; continue; }
            if (!usable(o)) { st.noScheme++; continue; }
            if (tooSmall(o)) { st.small++; continue; }
            st.usable++;
            if (skipNames != null) {
                String base = o.schemeFile.toLowerCase(Locale.ROOT);
                int i = base.indexOf(".static.");
                if (i > 0) base = base.substring(0, i);
                if (base.endsWith(".sfm")) base = base.substring(0, base.length() - 4);
                if (skipNames.contains(base)) continue;
            }
            MeshFiles.Soup s = collisionSoup(o);
            if (s == null) { if (st.missing.size() < 50) st.missing.add(o.schemeFile); continue; }
            PlacedSoup ps = new PlacedSoup();
            ps.placed = p;
            ps.name = o.mesh != null ? o.mesh : o.path;
            ps.liquid = TerrainTile.isLiquidName(ps.name);
            MeshFiles.Soup w = new MeshFiles.Soup();
            float[] R = p.rotation();
            w.v = new float[s.v.length];
            for (int i = 0; i < s.v.length; i += 3) {
                float x = s.v[i], y = s.v[i + 1], z = s.v[i + 2];
                w.v[i] = R[0] * x + R[1] * y + R[2] * z + p.x;
                w.v[i + 1] = R[3] * x + R[4] * y + R[5] * z + p.y;
                w.v[i + 2] = R[6] * x + R[7] * y + R[8] * z + p.z;
            }
            if (s.n != null) {
                w.n = new float[s.n.length];
                for (int i = 0; i < s.n.length; i += 3) {
                    float x = s.n[i], y = s.n[i + 1], z = s.n[i + 2];
                    w.n[i] = R[0] * x + R[1] * y + R[2] * z;
                    w.n[i + 1] = R[3] * x + R[4] * y + R[5] * z;
                    w.n[i + 2] = R[6] * x + R[7] * y + R[8] * z;
                }
            }
            w.idx = s.idx;
            ps.soup = w;
            st.placed++;
            st.tris += w.idx.length / 3;
            out.add(ps);
        }
        return out;
    }

    // ------------------------------------------------------------------ command line

    /**
     * java -cp classes;test1048.jar dfhost.terrain.LevelObjects [-root dfdata] [-dungeons | -levels a,b,c | -all]
     * [-csv file]: resolves the type ids of the named levels and prints the mapping, the ambiguities and the unresolved ids.
     */
    public static void main(String[] args) throws Exception {
        String root = TerrainHeight.DEFAULT_ROOT;
        List<String> names = new ArrayList<String>();
        boolean dungeons = false, all = false;
        String csv = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("-root")) root = args[++i];
            else if (args[i].equals("-dungeons")) dungeons = true;
            else if (args[i].equals("-all")) all = true;
            else if (args[i].equals("-levels")) names.addAll(Arrays.asList(args[++i].toLowerCase(Locale.ROOT).split(",")));
            else if (args[i].equals("-csv")) csv = args[++i];
        }
        long t0 = System.currentTimeMillis();
        File rootF = new File(root);
        Tiles tiles = new Tiles(rootF);
        LevelObjects lo = new LevelObjects(rootF);
        System.out.println(String.format(Locale.ROOT, "xml objects: %d files, %d definitions, %d with bounds (%d ms)", lo.xmlFiles, lo.byPath.size(), lo.library.size(), System.currentTimeMillis() - t0));
        List<Lvl> lvls = new ArrayList<Lvl>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (Tiles.Level l : tiles.levels) {
            boolean want = all || names.contains(l.name) || (dungeons && l.name.contains("_dungeon"));
            if (!want || !seen.add(l.name)) continue;
            Lvl lv = lo.level(l);
            if (lv != null) lvls.add(lv);
        }
        int objs = 0;
        for (Lvl l : lvls) objs += l.objects.size();
        System.out.println("levels: " + lvls.size() + ", objects: " + objs);
        long t1 = System.currentTimeMillis();
        int n = lo.resolve(lvls);
        System.out.println(String.format(Locale.ROOT, "resolved %d type ids, %d unresolved, %d notes (%d ms)", n, lo.unresolved.size(), lo.notes.size(), System.currentTimeMillis() - t1));
        int placedObjs = 0, placedTris = 0, resolvedObjs = 0;
        for (Lvl l : lvls) {
            GeometryStats st = new GeometryStats();
            List<PlacedSoup> g = lo.geometry(l, null, st);
            placedObjs += st.placed; placedTris += st.tris; resolvedObjs += st.resolved;
            System.out.println(String.format(Locale.ROOT, "%-16s objects %5d resolved %5d usable %5d placed %5d tris %8d terrain-objects %d no-scheme %d%s", l.name, st.objects, st.resolved, st.usable, st.placed, st.tris, st.skippedTerrain, st.noScheme, st.missing.isEmpty() ? "" : " missing schemes " + st.missing));
        }
        System.out.println(String.format(Locale.ROOT, "objects %d, resolved %d (%.1f%%), with collision geometry %d, %d triangles", objs, resolvedObjs, 100.0 * resolvedObjs / Math.max(1, objs), placedObjs, placedTris));
        for (Map.Entry<Integer, String> e : lo.notes.entrySet()) System.out.println("note " + e.getKey() + ": " + e.getValue());
        for (Map.Entry<Integer, String> e : lo.unresolved.entrySet()) System.out.println("unresolved " + e.getKey() + ": " + e.getValue());
        if (csv != null) {
            java.io.PrintStream ps = new java.io.PrintStream(new java.io.FileOutputStream(csv), false, "UTF-8");
            ps.println("type_id,xml,mesh,scheme_type,scheme_file,note");
            for (Map.Entry<Integer, XmlObject> e : new TreeMap<Integer, XmlObject>(lo.types).entrySet()) {
                XmlObject o = e.getValue();
                String note = lo.notes.get(e.getKey());
                ps.println(e.getKey() + "," + o.path + "," + o.mesh + "," + o.schemeType + "," + o.schemeFile + "," + (note == null ? "" : note.replace(',', ';')));
            }
            ps.close();
        }
        System.out.println("total " + (System.currentTimeMillis() - t0) + " ms");
    }
}
