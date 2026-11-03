package dfhost.terrain;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * [dungeon way back 2026-11-01] Every dungeon gets an EXIT portal next to the spot where its entrance lands you.
 *
 * In the data (zones/dynamic_objects_portals.xml) each dungeon has its entrance on the surface (targets inside the dungeon)
 * and one exit portal deep inside, usually hundreds of metres from where the entrance lands you (Banegorge: the arrival
 * cluster at [5487..5570, -1971, 5685..5780], the exit at [5667.8, -2006.6, 5365.1], ~400 m away). A player who walked in had
 * no way back out short of crossing the whole dungeon. This tool adds, per dungeon entrance and per group of its arrival spots
 * (spots closer than 15 m share one), one more SFLevelObjectPortal:
 *   - level: the Level block of the dungeon's data exit (else the dungeon level, Tiles, that holds the arrival spot)
 *   - position: a ground spot 3..8 m from the group's central arrival spot at its floor height (+-1.2 m; the server's own
 *     support rule FallProbe.support: terrain layers, static floors, navmeshes), 2.6 m headroom, level floor and no wall within
 *     1 m, at least 2.5 m from every arrival spot (nobody arrives inside it) and a clear line to the arrival spot. Rooms with no
 *     collision data at all (the static extraction lacks some dungeon rooms, e.g. Banegorge's entrance hall) get the portal 3 m
 *     from the arrival spot toward the dungeon's other arrival spots at the arrival floor, reported as "unverified".
 *   - targets: the targets of that dungeon's data exit (surface spots next to the entrance); without a data exit, four
 *     spots 6 m around the entrance itself
 *   - resource r_portal stone (4 x 1 m footprint, the smallest portal; the planar / vortex portals are 7-9 m wide), name = the
 *     dungeon's name (the portal channel says "Leaving <name>")
 * DfPortal / DfSafeArrival then run the usual channel and land the player on a free spot outside.
 *
 * Idempotent: it always reads the untouched data from dynamic_objects_portals.xml.orig-2026-11-01-wayback (made from the
 * current file on the first run) and writes dynamic_objects_portals.xml.
 * java -Ddfhost.staticWorld=true -cp classes;test1048.jar dfhost.terrain.DungeonWayBack [--dry]   (cwd: data/dev; one line per dungeon)
 */
public final class DungeonWayBack {
    static final String ORIG_SUFFIX = ".orig-2026-11-01-wayback";
    static final Pattern VEC = Pattern.compile("<SFVector3 X=\"([-0-9.eE]+)\" Y=\"([-0-9.eE]+)\" Z=\"([-0-9.eE]+)\"");

    static final class P {
        String name, body;
        int level;
        float[] pos;
        List<float[]> targets = new ArrayList<float[]>();
        boolean exit() { return pos[1] < -1000f; }
    }

    public static void main(String[] args) throws Exception {
        boolean dry = args.length > 0 && args[0].equals("--dry");
        File root = new File(TerrainHeight.DEFAULT_ROOT);
        File pf = new File(root, "xml-files/zones/dynamic_objects_portals.xml");
        File orig = new File(pf.getPath() + ORIG_SUFFIX);
        if (!orig.exists()) {
            if (dry) orig = pf;
            else write(orig, read(pf));
        }
        String s = new String(read(orig), "UTF-8");
        List<P> all = parse(s);
        // the server's own static collision (the world SafeArrival / LOS / walking use; the dungeon floors and walls are in
        // it - TerrainHeight's extraction lacks most dungeon geometry)
        StaticWorld sw = new StaticWorld(root, StaticWorld.defaultTypeTable(root), 2048L << 20, false);
        Tiles tiles = new Tiles(root);

        Map<String, P> exitOf = new LinkedHashMap<String, P>();
        for (P p : all) if (p.exit() && !exitOf.containsKey(p.name)) exitOf.put(p.name, p);
        Map<Integer, StringBuilder> add = new LinkedHashMap<Integer, StringBuilder>();
        int made = 0, skipped = 0;
        int verified = 0, unverified = 0, roughFloor = 0;
        for (P p : all) {
            if (p.exit()) continue;
            List<float[]> in = new ArrayList<float[]>();
            for (float[] t : p.targets) if (t[1] < -1000f) in.add(arrival(t));
            if (in.isEmpty()) continue;   // a surface-to-surface portal: not a dungeon
            float[] all3 = centre(in);
            P ex = exitOf.get(p.name);
            List<float[]> out = new ArrayList<float[]>();
            if (ex != null) out.addAll(ex.targets);
            else for (int k = 0; k < 4; k++) {
                double a = Math.PI / 2 * k;
                out.add(new float[] { p.pos[0] + 6f * (float) Math.cos(a), p.pos[1] + 0.5f, p.pos[2] + 6f * (float) Math.sin(a) });
            }
            // the arrival spots in groups of CLUSTER m: one exit per group, so every arrival has one close by
            for (List<float[]> group : clusters(in)) {
                float[] c = centre(group), anchor = null;
                float bd = Float.MAX_VALUE;
                for (float[] t : group) {
                    float d = (t[0] - c[0]) * (t[0] - c[0]) + (t[2] - c[2]) * (t[2] - c[2]);
                    if (d < bd) { bd = d; anchor = t; }
                }
                Tiles.Level lv = levelFor(tiles, anchor[0], anchor[1], anchor[2]);
                if (lv == null) { skipped++; System.out.println("SKIP   " + p.name + " " + v(anchor) + ": no level"); continue; }
                float[] spot = spot(sw, anchor, in);
                String how;
                if (spot != null) { how = "floor checked"; verified++; }
                else if ((spot = extractionSpot(root, anchor, in)) != null) {
                    how = "floor in the geometry extraction (rough / steep ground the walk rule skips), headroom not checked";
                    roughFloor++;
                }
                else {
                    // no collision data for this room (the extraction lacks some dungeon rooms): 3 m from the arrival spot
                    // toward the other arrival spots of the dungeon (open floor between them), at the arrival floor
                    float dx = all3[0] - anchor[0], dz = all3[2] - anchor[2], l = (float) Math.hypot(dx, dz);
                    if (l < 1f) {
                        float[] o = null;
                        for (float[] t : in) if (t != anchor && (o == null || Math.hypot(t[0] - anchor[0], t[2] - anchor[2]) < Math.hypot(o[0] - anchor[0], o[2] - anchor[2]))) o = t;
                        if (o != null) { dx = o[0] - anchor[0]; dz = o[2] - anchor[2]; l = (float) Math.hypot(dx, dz); }
                        if (l < 1f) { dx = 1f; dz = 0f; l = 1f; }
                    }
                    float f = floorWide(sw, anchor[0], anchor[2], anchor[1]);
                    spot = new float[] { anchor[0] + 3f * dx / l, (Float.isNaN(f) ? anchor[1] - 0.5f : f) + 0.05f, anchor[2] + 3f * dz / l };
                    how = "NO COLLISION DATA - placed 3 m toward the other arrivals, unverified";
                    unverified++;
                }
                int levelId = ex != null ? ex.level : lv.id;
                float yaw = (float) Math.atan2(anchor[0] - spot[0], anchor[2] - spot[2]);   // the opening toward the arrival spot
                StringBuilder b = add.get(levelId);
                if (b == null) add.put(levelId, b = new StringBuilder());
                b.append(entry(spot, yaw, p.name, out));
                made++;
                System.out.println(String.format(Locale.ROOT, "ADD    %-24s level %d (%s) exit at %s, %.1f m from the arrival %s (%d arrival spot(s) in this group) -> %d target(s)%s; %s",
                        p.name, levelId, lv.name, v(spot), dist(spot, anchor), v(anchor), group.size(), out.size(), ex == null ? " around the entrance" : " of the data exit", how));
            }
        }
        System.out.println("way back: " + made + " exit(s) added (" + verified + " floor checked, " + roughFloor + " floor in the extraction only, " + unverified + " unverified), " + skipped + " skipped");
        if (dry) return;
        String r = s;
        for (Map.Entry<Integer, StringBuilder> e : add.entrySet()) {
            Matcher m = Pattern.compile("<Level>\\s*<Guid>\\s*<SFInteger Value=\"" + e.getKey() + "\"\\s*/>\\s*</Guid>\\s*<LevelObjectList>").matcher(r);
            if (m.find()) r = r.substring(0, m.end()) + "\n" + e.getValue() + r.substring(m.end());
            else {
                String lvl = "  <Level>\n    <Guid>\n      <SFInteger Value=\"" + e.getKey() + "\"/>\n    </Guid>\n    <LevelObjectList>\n" + e.getValue() + "    </LevelObjectList>\n  </Level>\n";
                int end = r.lastIndexOf("</SFLevelInfoFile>");
                r = r.substring(0, end) + lvl + r.substring(end);
            }
        }
        write(pf, r.getBytes("UTF-8"));
        System.out.println("wrote " + pf + " (original kept as " + orig.getName() + ")");
    }

    static List<P> parse(String s) {
        List<P> r = new ArrayList<P>();
        Matcher m = Pattern.compile("<Level>\\s*<Guid>\\s*<SFInteger Value=\"(\\d+)\"|<SFLevelObjectPortal>(.*?)</SFLevelObjectPortal>", Pattern.DOTALL).matcher(s);
        int lv = 0;
        while (m.find()) {
            if (m.group(1) != null) { lv = Integer.parseInt(m.group(1)); continue; }
            P p = new P();
            p.body = m.group(2);
            p.level = lv;
            Matcher dn = Pattern.compile("<DisplayName>\\s*<SFString Value=\"([^\"]*)\"").matcher(p.body);
            p.name = dn.find() ? dn.group(1) : "?";
            int tgt = p.body.indexOf("<Targets>");
            Matcher v = VEC.matcher(p.body);
            while (v.find()) {
                float[] q = { Float.parseFloat(v.group(1)), Float.parseFloat(v.group(2)), Float.parseFloat(v.group(3)) };
                if (p.pos == null) p.pos = q;
                else if (tgt >= 0 && v.start() > tgt) p.targets.add(q);
            }
            r.add(p);
        }
        return r;
    }

    static byte[] read(File f) throws java.io.IOException {
        byte[] b = new byte[(int) f.length()];
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f));
        try { in.readFully(b); } finally { in.close(); }
        return b;
    }

    static void write(File f, byte[] b) throws java.io.IOException {
        java.io.FileOutputStream o = new java.io.FileOutputStream(f);
        try { o.write(b); } finally { o.close(); }
    }

    static final float CLUSTER = 15f;

    static float[] centre(List<float[]> l) {
        float[] c = new float[3];
        for (float[] t : l) { c[0] += t[0]; c[1] += t[1]; c[2] += t[2]; }
        for (int i = 0; i < 3; i++) c[i] /= l.size();
        return c;
    }

    /** single-link groups: arrival spots closer than CLUSTER m share one exit */
    static List<List<float[]>> clusters(List<float[]> in) {
        List<List<float[]>> r = new ArrayList<List<float[]>>();
        boolean[] used = new boolean[in.size()];
        for (int i = 0; i < in.size(); i++) {
            if (used[i]) continue;
            List<float[]> g = new ArrayList<float[]>();
            g.add(in.get(i));
            used[i] = true;
            for (int k = 0; k < g.size(); k++)
                for (int j = 0; j < in.size(); j++)
                    if (!used[j] && dist(g.get(k), in.get(j)) < CLUSTER) { used[j] = true; g.add(in.get(j)); }
            r.add(g);
        }
        return r;
    }

    /** the floor-corrected arrival spot (DfPortalArrivals.FIX, by reflection: it lives in the default package) */
    static float[] arrival(float[] t) {
        try {
            java.lang.reflect.Field fld = Class.forName("DfPortalArrivals").getDeclaredField("FIX");
            fld.setAccessible(true);   // package-private class and field: without this the lookup always failed and the raw data spot was used
            float[][] f = (float[][]) fld.get(null);
            for (float[] row : f)
                if (Math.abs(row[0] - t[0]) < 0.05f && Math.abs(row[1] - t[1]) < 0.05f && Math.abs(row[2] - t[2]) < 0.05f) return new float[] { row[3], row[4], row[5] };
        } catch (Throwable e) {
            // not on the class path: the data spot
        }
        return t.clone();
    }

    static Tiles.Level levelFor(Tiles tiles, float x, float y, float z) {
        Tiles.Level best = null;
        for (Tiles.Level l : tiles.levels)
            if (l.contains(x, z) && y >= l.minY - 5 && y <= l.maxY + 5 && (best == null || (l.maxY - l.minY) < (best.maxY - best.minY))) best = l;
        return best;
    }

    static final long WAIT = 20000L;

    static TerrainHeight TH;

    /** The offline extraction (TerrainHeight: tile terrain + placed level objects, any surface normal), built once. */
    static TerrainHeight extraction(File root) throws java.io.IOException {
        if (TH != null) return TH;
        TerrainHeight th = new TerrainHeight(root, true, 8);
        th.placed = new LevelObjects(root);
        th.placed.minObjectSize = 0.6f;
        List<LevelObjects.Lvl> dl = new ArrayList<LevelObjects.Lvl>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (Tiles.Level l : th.tiles.levels)
            if (th.tiles.terrainFile(l) == null && l.name.contains("_dungeon") && seen.add(l.name)) {
                LevelObjects.Lvl lv = th.placed.level(l);
                if (lv != null) dl.add(lv);
            }
        th.placed.resolve(dl);
        return TH = th;
    }

    /**
     * Second tier for rooms where the walk rule (StaticWorld, face normal y >= 0.6) finds no ground: the same ring search
     * (3..8 m, 16 angles, 2.5 m from every arrival spot) on the extraction's surfaces at the arrival's floor height +-1 m, with the
     * ground also present 1 m around the spot (4 of 8 directions at +-0.8 m). Null when none.
     */
    static float[] extractionSpot(File root, float[] anchor, List<float[]> targets) {
        try {
            TerrainHeight th = extraction(root);
            TerrainTile t0 = PortalArrivals.tileFor(th, anchor[0], anchor[1], anchor[2]);
            if (t0 == null) return null;
            float f0 = PortalArrivals.surface(t0, anchor[0], anchor[2], anchor[1], -1.5f, 5f);
            if (Float.isNaN(f0)) return null;
            for (float r = 3f; r <= 8f; r += 1f)
                for (int k = 0; k < 16; k++) {
                    double a = 2 * Math.PI * k / 16;
                    float x = anchor[0] + r * (float) Math.cos(a), z = anchor[2] + r * (float) Math.sin(a);
                    boolean clear = true;
                    for (float[] tg : targets) if (Math.hypot(tg[0] - x, tg[2] - z) < 2.5f) clear = false;
                    if (!clear) continue;
                    TerrainTile t = PortalArrivals.tileFor(th, x, f0, z);
                    if (t == null) continue;
                    float f = PortalArrivals.surface(t, x, z, f0, -1f, 1f);
                    if (Float.isNaN(f)) continue;
                    int around = 0;
                    for (int j = 0; j < 8; j++) {
                        double b = 2 * Math.PI * j / 8;
                        float qx = x + (float) Math.cos(b), qz = z + (float) Math.sin(b);
                        TerrainTile q = PortalArrivals.tileFor(th, qx, f, qz);
                        if (q != null && !Float.isNaN(PortalArrivals.surface(q, qx, qz, f, -0.8f, 0.8f))) around++;
                    }
                    if (around >= 4) return new float[] { x, f + 0.05f, z };
                }
        } catch (Throwable e) {
            System.out.println("  extraction check failed: " + e);
        }
        return null;
    }

    /**
     * The ground at (x, z) within -1.2 .. +1.2 m of y, NaN when none: the server's own support rule (FallProbe.support:
     * terrain layers, static floors, shipped navmeshes - the ground SafeArrival snaps to), waiting until the levels are loaded.
     */
    static float floor(StaticWorld sw, float x, float z, float y) {
        int[] out = new int[2];
        float f = Float.NaN;
        for (int i = 0; i < 400; i++) {
            f = dfhost.services.FallProbe.support(x, y, z, 1.2f, 1.2f, out);
            if (out[1] == 0) break;
            try { Thread.sleep(50); } catch (InterruptedException e) { break; }
        }
        if (Float.isNaN(f)) f = sw.surfaceBelow(x, z, y + 1.2f, y - 1.2f, 0.6f, WAIT);
        return f;
    }

    /** the floor under an arrival spot that hangs up to 5 m above it (the data spots are often 1-3 m high), NaN when none */
    static float floorWide(StaticWorld sw, float x, float z, float y) {
        float f = floor(sw, x, z, y);
        return Float.isNaN(f) ? sw.surfaceBelow(x, z, y + 1.2f, y - 5f, 0.6f, WAIT) : f;
    }

    /** nothing static between the floor + 0.2 m and 2.6 m above it */
    static boolean headroom(StaticWorld sw, float x, float f, float z) {
        return sw.raycast(x, f + 0.2f, z, 0f, 1f, 0f, 2.4f, -1f, 1f, WAIT) == null;
    }

    /**
     * A floor spot 3..8 m from the anchor at its floor height (+-1.2 m), with headroom, a level floor 1 m around it (no ledge,
     * no wall within 1 m at chest height), at least 2.5 m from every arrival target, and a clear line to the anchor.
     */
    static float[] spot(StaticWorld sw, float[] anchor, List<float[]> targets) {
        float f0 = floorWide(sw, anchor[0], anchor[2], anchor[1]);
        int[] why = new int[6];
        if (Float.isNaN(f0)) f0 = anchor[1] - 0.5f;
        for (float r = 3f; r <= 8f; r += 1f) {
            for (int k = 0; k < 16; k++) {
                double a = 2 * Math.PI * k / 16;
                float x = anchor[0] + r * (float) Math.cos(a), z = anchor[2] + r * (float) Math.sin(a);
                boolean clear = true;
                for (float[] tg : targets) if (Math.hypot(tg[0] - x, tg[2] - z) < 2.5f) clear = false;
                if (!clear) { why[0]++; continue; }
                float f = floor(sw, x, z, f0);
                if (Float.isNaN(f)) { why[1]++; continue; }
                if (!headroom(sw, x, f, z)) { why[2]++; continue; }
                boolean ok = true;
                for (int j = 0; j < 8 && ok; j++) {
                    double b = 2 * Math.PI * j / 8;
                    float dx = (float) Math.cos(b), dz = (float) Math.sin(b);
                    float g = floor(sw, x + dx, z + dz, f);
                    if (Float.isNaN(g) || Math.abs(g - f) > 0.6f) ok = false;
                    else if (sw.raycast(x, f + 1.2f, z, dx, 0f, dz, 1.0f, -1f, 1f, WAIT) != null) ok = false;
                }
                if (!ok) { why[3]++; continue; }
                // clear line at 1.2 m from the arrival spot to the portal
                float ax = anchor[0], ay = f0 + 1.2f, az = anchor[2], ex = x - ax, ey = f + 1.2f - ay, ez = z - az;
                float len = (float) Math.sqrt(ex * ex + ey * ey + ez * ez);
                if (sw.raycast(ax, ay, az, ex, ey, ez, len, -1f, 1f, WAIT) != null) { why[4]++; continue; }
                return new float[] { x, f + 0.05f, z };
            }
        }
        System.out.println(String.format(Locale.ROOT, "  rejected: near a target %d, no floor %d, no headroom %d, ledge / wall %d, no line %d (anchor floor %.2f, anchor y %.2f)",
                why[0], why[1], why[2], why[3], why[4], f0, anchor[1]));
        return null;
    }

    static String entry(float[] p, float yaw, String name, List<float[]> targets) {
        StringBuilder b = new StringBuilder();
        b.append("      <SFLevelObjectPortal>\n");
        b.append("        <Position>\n          ").append(vec(p)).append("\n        </Position>\n");
        b.append("        <Rotation>\n          <SFVector3 X=\"-0.0\" Y=\"").append(String.format(Locale.ROOT, "%.6f", yaw)).append("\" Z=\"0.0\"/>\n        </Rotation>\n");
        b.append("        <SFResourceName>\n          <SFString Value=\"r_portal stone\"/>\n        </SFResourceName>\n");
        b.append("        <DisplayName>\n          <SFString Value=\"").append(name).append("\"/>\n        </DisplayName>\n");
        b.append("        <KeyResource>\n          <SFString Value=\"\"/>\n        </KeyResource>\n");
        b.append("        <NeedsKey>\n          <SFBool Value=\"FALSE\"/>\n        </NeedsKey>\n");
        b.append("        <Targets>\n");
        for (float[] t : targets) b.append("          <Target>\n            ").append(vec(t)).append("\n          </Target>\n");
        b.append("        </Targets>\n");
        b.append("      </SFLevelObjectPortal>\n");
        return b.toString();
    }

    static String vec(float[] p) { return String.format(Locale.ROOT, "<SFVector3 X=\"%.4f\" Y=\"%.4f\" Z=\"%.4f\"/>", p[0], p[1], p[2]); }
    static String v(float[] p) { return p == null ? "-" : String.format(Locale.ROOT, "[%.1f, %.1f, %.1f]", p[0], p[1], p[2]); }
    static float dist(float[] a, float[] b) { return (float) Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2])); }
}
