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
 *
 * [confirm-only 2026-11-01] The type table is a best-effort bounds match (972 of 6852 type ids unresolved, ambiguous ids pick one
 * xml: water / lava / swamp plains read as acid, some chests / statues as props), so "no match in the index" alone is not proof.
 * {@link #find} answers FOUND / FAKE / UNSURE, and FAKE (= refuse) only when the index can confirm it: every level around the point
 * read, no record of an unresolved type (the table's "# unresolved" lines; nature/ foliage guesses excepted) within range +
 * -Ddfhost.validate.unknownSlack=15 m, the whole index pre-loaded, and the wanted resource is one the table resolves somewhere.
 * Ambiguous ids count as every candidate's resource ("chosen over [a; b]"), and a clan variant matches its base type
 * (r_clan smelter = r_Smelter, see {@link #related}).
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
        public int res, guid, type;
        public float x, y, z, dist;
        public String level;
        public String toString() { return String.format(Locale.ROOT, "%s guid %d res %d at [%.1f, %.1f, %.1f] %.1f m", level, guid, res, x, y, z, dist); }
    }

    static final class Lvl {
        String name;
        float minX, maxX, minZ, maxZ;
        int n;
        int[] guid, res, type;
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
    private final Map<Integer, String> resNames = new HashMap<Integer, String>();         // id -> lower-case resource name
    private final Map<Integer, List<String>> typeAlt = new HashMap<Integer, List<String>>(); // ambiguous type id -> the other candidates
    private final Map<Integer, String> unresolvedGuess = new HashMap<Integer, String>();  // unresolved type id -> closest xml guess or ""
    private final Map<Integer, int[]> typeAll = new HashMap<Integer, int[]>();            // type id -> every kept candidate resource
    private final java.util.Set<Integer> knownRes = new java.util.HashSet<Integer>();     // resources the table resolves somewhere
    private volatile boolean ready;                                                        // prewarm done: knownRes complete
    static final float UNKNOWN_SLACK = Float.parseFloat(System.getProperty("dfhost.validate.unknownSlack", "15"));
    private final Map<String, Lvl> levels = new HashMap<String, Lvl>();
    long loadMs, kept, levelsLoaded;

    private DfStaticObjects(File root) throws Exception {
        this.root = root;
        this.tiles = new Tiles(root);
        File types = dfhost.terrain.StaticWorld.defaultTypeTable(root);   // -Ddfhost.staticWorld.types or <install>/Source/server_host/gen/static_world_types.csv
        for (String line : new String(read(types), "UTF-8").split("\n")) {
            line = line.trim();
            if (line.startsWith("# unresolved ")) {   // "# unresolved 65979: closest xml object building/x.xml off by 0.59 m (45 objects)"
                try {
                    int tid = Integer.parseInt(line.substring(13, line.indexOf(':')).trim());
                    int g = line.indexOf("closest xml object "), off = line.lastIndexOf(" off by ");
                    unresolvedGuess.put(tid, g >= 0 && off > g ? line.substring(g + 19, off).trim() : "");
                } catch (RuntimeException ignored) { }
                continue;
            }
            if (line.length() == 0 || line.charAt(0) == '#' || line.startsWith("type_id")) continue;
            int c = line.indexOf(','), e = line.indexOf(',', c + 1);
            if (c <= 0) continue;
            try {
                Integer tid = Integer.valueOf(line.substring(0, c).trim());
                typeXml.put(tid, (e < 0 ? line.substring(c + 1) : line.substring(c + 1, e)).trim());
                int o = line.indexOf(" chosen over [");   // note column: "ambiguous: a.xml chosen over [b.xml; c.xml]"
                int z = o < 0 ? -1 : line.indexOf(']', o);
                if (o >= 0 && z > o) {
                    List<String> alt = new ArrayList<String>();
                    for (String a : line.substring(o + 14, z).split(";")) if (a.trim().length() > 0) alt.add(a.trim());
                    typeAlt.put(tid, alt);
                }
            } catch (NumberFormatException ignored) { }
        }
        Matcher m = TREE_ENTRY.matcher(new String(read(new File(root, "xml-files/gamelogicinfo/resourcetree.xml")), "UTF-8"));
        while (m.find()) {
            String n = m.group(1).toLowerCase(Locale.ROOT);
            resIds.put(n, Integer.valueOf(m.group(2)));
            resNames.put(Integer.valueOf(m.group(2)), n);
        }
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
        synchronized (this) { for (Integer tid : typeXml.keySet()) typeAll(tid.intValue()); }   // ids no level uses: knownRes complete
        ready = true;
        DfInteractGuard.log("static objects: pre-loaded " + levelsLoaded + " levels, " + kept + " typed records, " + knownRes.size() + " resolved resource types in "
                + (System.currentTimeMillis() - t0) + " ms");
    }

    /** Lower-case name of a resource id, null when unknown. */
    public String name(int res) { return resNames.get(res); }

    /**
     * Two resource names that are one station type: equal after dropping "r_", a "clan " prefix and trailing digits
     * ("r_clan smelter" = "r_Smelter").
     */
    public boolean related(int a, int b) {
        if (a == b) return true;
        String x = base(name(a)), y = base(name(b));
        return x != null && y != null && x.length() > 2 && x.equals(y);
    }

    static String base(String n) {
        if (n == null) return null;
        n = n.toLowerCase(Locale.ROOT).trim();
        if (n.startsWith("r_")) n = n.substring(2);
        if (n.startsWith("clan ")) n = n.substring(5);
        int e = n.length();
        while (e > 0 && (Character.isDigit(n.charAt(e - 1)) || n.charAt(e - 1) == ' ' || n.charAt(e - 1) == '_')) e--;
        return n.substring(0, e);
    }

    /** Does a static object of resource {@code objRes} serve a use of resource {@code want}. */
    public interface ResMatch { boolean matches(int objRes, int want); }

    /** {@link #find}'s answer: hit != null = FOUND; else unsure != null = cannot confirm (allow); else FAKE (nothing there: refuse). */
    public static final class Verdict {
        public Hit hit;
        public String unsure;
    }

    /**
     * The static record of type {@code want} within {@code range} m of (x, y, z): the one whose .lvl guid matches {@code keyLow}
     * (low 20 bits, -1 = none), else the one nearest to {@code target} (null = the point). Without one: FAKE only when the index
     * can confirm it (see the class comment), else UNSURE with the reason.
     */
    public Verdict find(float x, float y, float z, float range, int want, int keyLow, float[] target, ResMatch rm) {
        Verdict v = new Verdict();
        List<Hit> hits = new ArrayList<Hit>();
        String gap = collect(x, y, z, range, range + UNKNOWN_SLACK, hits);
        float bd = Float.MAX_VALUE;
        Hit unknown = null;
        for (Hit h : hits) {
            if (h.res < 0) { if (unknown == null || h.dist < unknown.dist) unknown = h; continue; }
            if (!rm.matches(h.res, want)) continue;
            if (keyLow >= 0 && keyLow == (h.guid & 0xfffff)) { v.hit = h; return v; }
            float d = target == null ? h.dist : (float) Math.sqrt((h.x - target[0]) * (h.x - target[0]) + (h.y - target[1]) * (h.y - target[1]) + (h.z - target[2]) * (h.z - target[2]));
            if (d < bd) { bd = d; v.hit = h; }
        }
        if (v.hit != null) return v;
        if (gap != null) v.unsure = gap;
        else if (unknown != null) v.unsure = String.format(Locale.ROOT, "unresolved type %d (table guess %s) at %.1f m", unknown.type, unresolvedGuess.get(unknown.type), unknown.dist);
        else if (!ready) v.unsure = "index still loading";
        else if (!known(want, rm)) v.unsure = "type not in the static table";
        return v;
    }

    /** Is there a resolved type anywhere that serves {@code want} (complete once {@link #ready}). */
    boolean known(int want, ResMatch rm) {
        Integer[] k;
        synchronized (this) { k = knownRes.toArray(new Integer[0]); }
        for (Integer r : k) if (rm.matches(r.intValue(), want)) return true;
        return false;
    }

    public boolean ready() { return ready; }

    /** Resource id of a name (case-insensitive), 0 when unknown. */
    public int resource(String name) {
        Integer i = name == null ? null : resIds.get(name.toLowerCase(Locale.ROOT));
        return i == null ? 0 : i.intValue();
    }

    /**
     * Every kept resource of a type id: the chosen xml's, then the other ambiguous candidates'. {-1} = an unresolved type that may be
     * interactive (no table row or the xml is missing, and the table's guess is not nature/ foliage); empty = a prop, not kept.
     */
    private synchronized int[] typeAll(int typeId) {
        int[] a = typeAll.get(typeId);
        if (a != null) return a;
        String chosen = typeXml.get(typeId);
        if (chosen == null || !new File(root, "xml/" + chosen).isFile()) {
            String g = unresolvedGuess.get(typeId);
            a = g != null && g.toLowerCase(Locale.ROOT).startsWith("nature/") ? new int[0] : new int[] { -1 };
        } else {
            List<Integer> rs = new ArrayList<Integer>();
            int r0 = typeResource(typeId, chosen, true);
            if (r0 > 0) rs.add(r0);
            List<String> alt = typeAlt.get(typeId);
            if (alt != null) for (String p : alt) {
                int r = typeResource(typeId, p, false);
                if (r > 0 && !rs.contains(r)) rs.add(r);
            }
            a = new int[rs.size()];
            for (int i = 0; i < a.length; i++) { a[i] = rs.get(i); knownRes.add(rs.get(i)); }
        }
        typeAll.put(typeId, a);
        return a;
    }

    /** The kept resource of one xml (0 = a prop / unknown); records the type's bounds from the chosen xml (else the first candidate's). */
    private int typeResource(int typeId, String path, boolean primary) {
        int res = 0;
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
                    if (res > 0 && (primary || !typeExt.containsKey(typeId)) && b.find()) {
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
        if (primary) typeRes.put(typeId, res);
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
            if (!f.isFile()) {   // zones.xml names a level with no file (test levels): the game places nothing there either
                l = new Lvl();
                l.name = tl.name; l.minX = tl.minX; l.maxX = tl.maxX; l.minZ = tl.minZ; l.maxZ = tl.maxZ;
                l.guid = l.res = l.type = new int[0]; l.pos = l.ext = l.box = new float[0];
            } else {
                LevelObjects.Lvl raw = LevelObjects.readLvl(f);
                List<LevelObjects.Placed> keep = new ArrayList<LevelObjects.Placed>();
                List<Integer> rs = new ArrayList<Integer>();
                for (LevelObjects.Placed o : raw.objects) {
                    for (int r : typeAll(o.typeId)) { keep.add(o); rs.add(r); }   // one row per candidate resource; -1 = unresolved
                }
                l = new Lvl();
                l.name = tl.name; l.minX = tl.minX; l.maxX = tl.maxX; l.minZ = tl.minZ; l.maxZ = tl.maxZ;
                l.n = keep.size();
                l.guid = new int[l.n]; l.res = new int[l.n]; l.type = new int[l.n]; l.pos = new float[3 * l.n]; l.ext = new float[3 * l.n]; l.box = new float[6 * l.n];
                for (int i = 0; i < l.n; i++) {
                    LevelObjects.Placed o = keep.get(i);
                    l.guid[i] = o.guid; l.res[i] = rs.get(i); l.type[i] = o.typeId;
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
                if (l != null) for (int r : l.res) if (r > 0) kept++;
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
        collect(x, y, z, range, -1f, out);
        return out;
    }

    /**
     * Adds the kept records within {@code range} and (unknownRange >= 0) the unresolved ones (res -1, distance to the origin) within
     * {@code unknownRange}. Returns why the area is not fully indexed (no level there / a level unreadable), or null.
     */
    String collect(float x, float y, float z, float range, float unknownRange, List<Hit> out) {
        String gap = "no indexed level here";
        float pad = Math.max(range, unknownRange);
        for (Tiles.Level tl : tiles.levels) {
            if (x < tl.minX - pad || x > tl.maxX + pad || z < tl.minZ - pad || z > tl.maxZ + pad) continue;
            Lvl l = level(tl);
            if (l == null) { if (unknownRange >= 0) return "level " + tl.name + " unreadable"; continue; }
            if (x >= tl.minX && x <= tl.maxX && z >= tl.minZ && z <= tl.maxZ) gap = null;
            for (int i = 0; i < l.n; i++) {
                if (l.res[i] < 0) {
                    if (unknownRange < 0) continue;
                    float ux = l.pos[3 * i] - x, uy = l.pos[3 * i + 1] - y, uz = l.pos[3 * i + 2] - z;
                    float ud = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
                    if (ud > unknownRange) continue;
                    Hit h = new Hit();
                    h.res = -1; h.guid = l.guid[i]; h.type = l.type[i]; h.x = l.pos[3 * i]; h.y = l.pos[3 * i + 1]; h.z = l.pos[3 * i + 2]; h.dist = ud; h.level = l.name;
                    out.add(h);
                    continue;
                }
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
                h.res = l.res[i]; h.guid = l.guid[i]; h.type = l.type[i]; h.x = l.pos[3 * i]; h.y = l.pos[3 * i + 1]; h.z = l.pos[3 * i + 2]; h.dist = d; h.level = l.name;
                out.add(h);
            }
        }
        return gap;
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
        if (a.length > 4 && !a[0].equals("check")) System.setProperty("dfhost.dataRoot", a[4]);
        DfStaticObjects s = new DfStaticObjects(new File(System.getProperty("dfhost.dataRoot", dfhost.terrain.TerrainHeight.DEFAULT_ROOT)));
        long t0 = System.currentTimeMillis();
        if (a.length > 0 && (a[0].equals("check") || a[0].equals("find"))) {
            // check x y z range resName [bank]: the guard's static verdict (offline matcher: same id, or related(); bank = name has "bank")
            // find nameSubstring: every kept record whose resource name contains it
            s.prewarm();
            if (a[0].equals("find")) {
                for (Tiles.Level tl : s.tiles.levels) {
                    Lvl l = s.level(tl);
                    if (l != null) for (int i = 0; i < l.n; i++) if (l.res[i] > 0 && s.nameOf(l.res[i]).contains(a[1].toLowerCase(Locale.ROOT)))
                        System.out.println(String.format(Locale.ROOT, "%s guid %d type %d %s at [%.1f, %.1f, %.1f]", l.name, l.guid[i], l.type[i], s.nameOf(l.res[i]), l.pos[3 * i], l.pos[3 * i + 1], l.pos[3 * i + 2]));
                }
                return;
            }
            final DfStaticObjects fs = s;
            final boolean bankOnly = a.length > 6 && a[6].equals("bank");
            int want = s.resource(a[5]);
            Verdict v = s.find(Float.parseFloat(a[1]), Float.parseFloat(a[2]), Float.parseFloat(a[3]), Float.parseFloat(a[4]), want, -1, null, new ResMatch() {
                public boolean matches(int o, int w) { return (!bankOnly || fs.nameOf(o).contains("bank")) && fs.related(o, w); }
            });
            System.out.println((v.hit != null ? "FOUND " + v.hit + " " + s.nameOf(v.hit.res) : v.unsure != null ? "UNSURE (allow): " + v.unsure : "FAKE (refuse)")
                    + "  [" + a[5] + " res " + want + " at " + a[1] + ", " + a[2] + ", " + a[3] + " range " + a[4] + "]");
            return;
        }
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
        String n = resNames.get(res);
        return n == null ? "?" : n;
    }
}
