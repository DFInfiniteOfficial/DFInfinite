/*
 * [parity validation 2026-10-29, notes/parity_validation.md] SERVER-SIDE index of the STATIC level objects a player can interact
 * with (banks, workstations, harvest nodes, water, doors / lifts ...), for DfInteractGuard.
 *
 * In 1.0 a static object (one of the .lvl records, no server object of its own) is used with a 4617 cgs / 4873 hhj whose target is
 * RESERVED and which only CLAIMS the object's resource type and position: the bank opens at the client's Position (aqr.y), a
 * workstation session starts at the client's view position (kcn.bXa -> dgy.nP), harvesting keys a 50-use counter by the client's
 * IU (do -> jrx.N). Nothing on the server looks the object up, so a modified client banked, crafted and harvested anywhere.
 * This index reads the same data the client places (data/dev/dfdata/level/*.lvl via dfhost.terrain.LevelObjects.readLvl and the
 * type table Source/server_host/gen/static_world_types.csv -> xml/<path> GameInfo ResourceType) and answers "which typed static
 * objects are within R metres of this point". Records typed r_Generic Prop / r_Props / r_Terrain (or untyped) are not kept.
 * Levels load lazily and are kept (a few MB for the whole world); a daemon thread pre-loads the type table and every level after
 * the first use so the game thread normally never reads a file. -Ddfhost.validate.prewarm=false: lazy only.
 */
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dfhost.terrain.LevelObjects;
import dfhost.terrain.Tiles;

public final class DfStaticObjects {
    /** One kept record of a level: its resource id, .lvl guid, origin and world bounds (NaN when it has none). */
    public static final class Hit {
        public int res, guid;
        public float x, y, z, dist;
        public String level;
        public String toString() { return String.format(Locale.ROOT, "%s guid %d res %d at [%.1f, %.1f, %.1f] %.1f m", level, guid, res, x, y, z, dist); }
    }

    static final class Lvl {
        String name;
        float minX, maxX, minZ, maxZ;
        int n;
        int[] guid, res;
        float[] pos, ext, box;   // per record: origin (3), type bounds (3: horizontal radius, y min, y max relative to the origin;
                                 // NaN = the type has none), the record's own leaf box (6; NaN unless the leaf holds only it)
    }

    private static final Pattern BOUNDS = Pattern.compile("<BoundingBox>\\s*<Min>\\s*<SFVector3 X=\"([^\"]+)\" Y=\"([^\"]+)\" Z=\"([^\"]+)\"\\s*/>\\s*</Min>\\s*<Max>\\s*<SFVector3 X=\"([^\"]+)\" Y=\"([^\"]+)\" Z=\"([^\"]+)\"");
    private static final Pattern GAMEINFO_RES = Pattern.compile("<GameInfo>\\s*<ResourceType Value=\"([^\"]*)\"");
    private static final Pattern TREE_ENTRY = Pattern.compile("<SFName>\\s*<SFString Value=\"([^\"]*)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(-?\\d+)\"");
    /** Horizontal radius used for trees (their xml bounds are the crown, median 15 m): -Ddfhost.validate.trunk=2. */
    static final float TRUNK = Float.parseFloat(System.getProperty("dfhost.validate.trunk", "2"));
    private static volatile DfStaticObjects instance;
    private static volatile boolean failed;

    final File root;
    final Tiles tiles;
    private final Map<Integer, String> typeXml = new HashMap<Integer, String>();
    private final Map<Integer, Integer> typeRes = new HashMap<Integer, Integer>();        // type id -> resource id, 0 = not kept
    private final Map<Integer, float[]> typeExt = new HashMap<Integer, float[]>();       // type id -> {radius xz, y min, y max} or null
    private final Map<String, Integer> resIds = new HashMap<String, Integer>();           // lower-case resource name -> id
    private final Map<String, Lvl> levels = new HashMap<String, Lvl>();
    long loadMs, kept, levelsLoaded;

    private DfStaticObjects(File root) throws Exception {
        this.root = root;
        this.tiles = new Tiles(root);
        File types = dfhost.terrain.StaticWorld.defaultTypeTable(root);   // -Ddfhost.staticWorld.types or <install>/Source/server_host/gen/static_world_types.csv
        for (String line : new String(read(types), "UTF-8").split("\n")) {
            if (line.length() == 0 || line.charAt(0) == '#' || line.startsWith("type_id")) continue;
            int c = line.indexOf(','), e = line.indexOf(',', c + 1);
            if (c <= 0) continue;
            try { typeXml.put(Integer.valueOf(line.substring(0, c).trim()), (e < 0 ? line.substring(c + 1) : line.substring(c + 1, e)).trim()); } catch (NumberFormatException ignored) { }
        }
        Matcher m = TREE_ENTRY.matcher(new String(read(new File(root, "xml-files/gamelogicinfo/resourcetree.xml")), "UTF-8"));
        while (m.find()) resIds.put(m.group(1).toLowerCase(Locale.ROOT), Integer.valueOf(m.group(2)));
    }

    /** The host's index, or null when the data is missing (logged once). */
    public static DfStaticObjects get() {
        DfStaticObjects s = instance;
        if (s != null || failed) return s;
        synchronized (DfStaticObjects.class) {
            if (instance != null || failed) return instance;
            try {
                File root = new File(System.getProperty("dfhost.dataRoot", dfhost.terrain.TerrainHeight.DEFAULT_ROOT));
                long t0 = System.currentTimeMillis();
                s = new DfStaticObjects(root);
                instance = s;
                DfInteractGuard.log("static objects: " + s.typeXml.size() + " type ids, " + s.resIds.size() + " resources, " + s.tiles.levels.size() + " levels under " + root
                        + " (" + (System.currentTimeMillis() - t0) + " ms)");
                if (!"false".equalsIgnoreCase(System.getProperty("dfhost.validate.prewarm", "true"))) {
                    final DfStaticObjects w = s;
                    Thread t = new Thread(new Runnable() { public void run() { w.prewarm(); } }, "dfhost-validate-static");
                    t.setDaemon(true);
                    t.setPriority(Thread.MIN_PRIORITY);
                    t.start();
                }
            } catch (Throwable e) {
                failed = true;
                DfInteractGuard.log("static objects UNAVAILABLE (static checks allow everything): " + e);
            }
            return instance;
        }
    }

    void prewarm() {
        long t0 = System.currentTimeMillis();
        for (Tiles.Level l : tiles.levels) {
            try { level(l); } catch (Throwable ignored) { }
            Thread.yield();
        }
        DfInteractGuard.log("static objects: pre-loaded " + levelsLoaded + " levels, " + kept + " typed records in " + (System.currentTimeMillis() - t0) + " ms");
    }

    /** Resource id of a name (case-insensitive), 0 when unknown. */
    public int resource(String name) {
        Integer i = name == null ? null : resIds.get(name.toLowerCase(Locale.ROOT));
        return i == null ? 0 : i.intValue();
    }

    private synchronized int typeResource(int typeId) {
        Integer r = typeRes.get(typeId);
        if (r != null) return r.intValue();
        int res = 0;
        String path = typeXml.get(typeId);
        if (path != null) {
            try {
                File f = new File(root, "xml/" + path);
                if (f.isFile()) {
                    String x = new String(read(f), "UTF-8");
                    Matcher m = GAMEINFO_RES.matcher(x);
                    if (m.find()) {
                        String n = m.group(1).trim().toLowerCase(Locale.ROOT);
                        if (!n.equals("r_generic prop") && !n.equals("r_props") && !n.equals("r_terrain")) res = resource(n);
                    }
                    Matcher b = BOUNDS.matcher(x);
                    if (res > 0 && b.find()) {
                        float x0 = Float.parseFloat(b.group(1)), y0 = Float.parseFloat(b.group(2)), z0 = Float.parseFloat(b.group(3));
                        float x1 = Float.parseFloat(b.group(4)), y1 = Float.parseFloat(b.group(5)), z1 = Float.parseFloat(b.group(6));
                        float ax = Math.max(Math.abs(x0), Math.abs(x1)), az = Math.max(Math.abs(z0), Math.abs(z1));
                        float rad = (float) Math.sqrt(ax * ax + az * az);   // any yaw
                        if (m.group(1).trim().toLowerCase(Locale.ROOT).startsWith("r_logging")) rad = Math.min(rad, TRUNK);   // a tree is cut at its trunk, not its crown
                        typeExt.put(typeId, new float[] { rad, Math.min(y0, y1), Math.max(y0, y1) });
                    }
                }
            } catch (Exception ignored) { }
        }
        typeRes.put(typeId, res);
        return res;
    }

    private Lvl level(Tiles.Level tl) {
        synchronized (levels) {
            Lvl l = levels.get(tl.name);
            if (l != null || levels.containsKey(tl.name)) return l;
        }
        long t0 = System.currentTimeMillis();
        Lvl l = null;
        try {
            File f = new File(root, "level/" + tl.file);
            if (!f.isFile()) f = new File(root, "level/" + tl.name + ".lvl");
            if (f.isFile()) {
                LevelObjects.Lvl raw = LevelObjects.readLvl(f);
                List<LevelObjects.Placed> keep = new ArrayList<LevelObjects.Placed>();
                List<Integer> rs = new ArrayList<Integer>();
                for (LevelObjects.Placed o : raw.objects) {
                    int r = typeResource(o.typeId);
                    if (r > 0) { keep.add(o); rs.add(r); }
                }
                l = new Lvl();
                l.name = tl.name; l.minX = tl.minX; l.maxX = tl.maxX; l.minZ = tl.minZ; l.maxZ = tl.maxZ;
                l.n = keep.size();
                l.guid = new int[l.n]; l.res = new int[l.n]; l.pos = new float[3 * l.n]; l.ext = new float[3 * l.n]; l.box = new float[6 * l.n];
                for (int i = 0; i < l.n; i++) {
                    LevelObjects.Placed o = keep.get(i);
                    l.guid[i] = o.guid; l.res[i] = rs.get(i);
                    l.pos[3 * i] = o.x; l.pos[3 * i + 1] = o.y; l.pos[3 * i + 2] = o.z;
                    float[] e;
                    synchronized (this) { e = typeExt.get(o.typeId); }
                    for (int k = 0; k < 3; k++) l.ext[3 * i + k] = e == null ? Float.NaN : e[k];
                    for (int k = 0; k < 6; k++) l.box[6 * i + k] = o.box == null || !o.single ? Float.NaN : o.box[k];
                }
            }
        } catch (Exception e) {
            DfInteractGuard.log("static objects: level " + tl.name + " unreadable: " + e);
        }
        synchronized (levels) {
            if (!levels.containsKey(tl.name)) {
                levels.put(tl.name, l);
                levelsLoaded++;
                if (l != null) kept += l.n;
                loadMs += System.currentTimeMillis() - t0;
            }
            return levels.get(tl.name);
        }
    }

    /**
     * Every kept record within {@code range} m of (x, y, z). Distance = to the type's bounds around the origin (xml BoundingBox, as a
     * vertical cylinder so any yaw is covered), else to the record's own leaf box, else to its origin.
     */
    public List<Hit> near(float x, float y, float z, float range) {
        List<Hit> out = new ArrayList<Hit>();
        for (Tiles.Level tl : tiles.levels) {
            if (x < tl.minX - range || x > tl.maxX + range || z < tl.minZ - range || z > tl.maxZ + range) continue;
            Lvl l = level(tl);
            if (l == null) continue;
            for (int i = 0; i < l.n; i++) {
                float dx = l.pos[3 * i] - x, dy = l.pos[3 * i + 1] - y, dz = l.pos[3 * i + 2] - z;
                float d;
                if (!Float.isNaN(l.ext[3 * i])) {
                    float hd = Math.max(0f, (float) Math.sqrt(dx * dx + dz * dz) - l.ext[3 * i]);
                    float vd = Math.max(0f, Math.max(l.pos[3 * i + 1] + l.ext[3 * i + 1] - y, y - (l.pos[3 * i + 1] + l.ext[3 * i + 2])));
                    d = (float) Math.sqrt(hd * hd + vd * vd);
                } else if (!Float.isNaN(l.box[6 * i])) d = boxDist(l.box, 6 * i, x, y, z);
                else d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (d > range) continue;
                Hit h = new Hit();
                h.res = l.res[i]; h.guid = l.guid[i]; h.x = l.pos[3 * i]; h.y = l.pos[3 * i + 1]; h.z = l.pos[3 * i + 2]; h.dist = d; h.level = l.name;
                out.add(h);
            }
        }
        return out;
    }

    static float boxDist(float[] b, int o, float x, float y, float z) {
        float dx = Math.max(Math.max(b[o] - x, 0f), x - b[o + 3]);
        float dy = Math.max(Math.max(b[o + 1] - y, 0f), y - b[o + 4]);
        float dz = Math.max(Math.max(b[o + 2] - z, 0f), z - b[o + 5]);
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public String report() {
        synchronized (levels) {
            return "static objects: " + levelsLoaded + " of " + tiles.levels.size() + " levels loaded, " + kept + " typed records, " + loadMs + " ms reading";
        }
    }

    static byte[] read(File f) throws java.io.IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[(int) f.length()];
            int o = 0;
            while (o < b.length) { int n = in.read(b, o, b.length - o); if (n < 0) break; o += n; }
            return b;
        } finally {
            in.close();
        }
    }

    /** Offline check: java DfStaticObjects x y z range [dataRoot] - lists the typed static objects there. */
    public static void main(String[] a) throws Exception {
        if (a.length > 4) System.setProperty("dfhost.dataRoot", a[4]);
        DfStaticObjects s = new DfStaticObjects(new File(System.getProperty("dfhost.dataRoot", dfhost.terrain.TerrainHeight.DEFAULT_ROOT)));
        long t0 = System.currentTimeMillis();
        if (a.length > 0 && a[0].equals("all")) {
            s.prewarm();
            System.out.println(s.report() + ", heap used " + ((Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20) + " MB");
            return;
        }
        List<Hit> h = s.near(Float.parseFloat(a[0]), Float.parseFloat(a[1]), Float.parseFloat(a[2]), Float.parseFloat(a[3]));
        for (Hit x : h) System.out.println(x + " " + s.nameOf(x.res));
        System.out.println(h.size() + " hits in " + (System.currentTimeMillis() - t0) + " ms; " + s.report());
    }

    String nameOf(int res) {
        for (Map.Entry<String, Integer> e : resIds.entrySet()) if (e.getValue().intValue() == res) return e.getKey();
        return "?";
    }
}
