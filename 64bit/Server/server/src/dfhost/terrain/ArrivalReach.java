package dfhost.terrain;

import java.io.File;
import java.io.PrintStream;
import java.util.*;

/**
 * Probe: flood the walkable floor of each dungeon on the SERVER's static collision (StaticWorld, the same data
 * FallProbe / SafeArrival use) from the dungeon's spawnpoints and data exits, then check every dungeon arrival spot
 * (data target after DfPortalArrivals.FIX) and every way-back exit (r_portal stone, y < -1000) against it.
 * args: <out.tsv>   rows: kind name x y z  floor reach  propX propY propZ
 */
public final class ArrivalReach {
    static StaticWorld sw;
    static final long W = 20000L;
    static final float CELL = 1f;

    static final class Flood {
        Tiles.Level lv;
        Map<Long, Float> cells = new HashMap<Long, Float>();
        float minX, maxX, minZ, maxZ;
    }

    static long key(int ix, int iz, int iy) { return ((long) (ix & 0xFFFFF) << 40) | ((long) (iz & 0xFFFFF) << 20) | (iy & 0xFFFFF); }
    static int iy(float f) { return (int) Math.floor(f / 2.5f); }

    static float floorAt(float x, float z, float top, float bottom) { return sw.surfaceBelow(x, z, top, bottom, 0.6f, W); }

    static boolean headroom(float x, float f, float z) { return sw.raycast(x, f + 0.2f, z, 0f, 1f, 0f, 1.8f, -1f, 1f, W) == null; }

    static Flood flood(Tiles.Level lv, List<float[]> seeds) {
        Flood fl = new Flood();
        fl.lv = lv;
        fl.minX = lv.minX - 40; fl.maxX = lv.maxX + 40; fl.minZ = lv.minZ - 40; fl.maxZ = lv.maxZ + 40;
        ArrayDeque<float[]> q = new ArrayDeque<float[]>();
        for (float[] s : seeds) {
            float f = floorAt(s[0], s[2], s[1] + 2f, s[1] - 6f);
            if (Float.isNaN(f)) { System.out.println("  seed " + v(s) + ": no static floor"); continue; }
            int ix = Math.round(s[0] / CELL), iz = Math.round(s[2] / CELL);
            float cf = floorAt(ix * CELL, iz * CELL, f + 1f, f - 1.5f);
            if (Float.isNaN(cf)) continue;
            long k = key(ix, iz, iy(cf));
            if (fl.cells.containsKey(k)) continue;
            fl.cells.put(k, cf);
            q.add(new float[] { ix, iz, cf });
        }
        int[][] nb = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
        while (!q.isEmpty() && fl.cells.size() < 400000) {
            float[] c = q.poll();
            int ix = (int) c[0], iz = (int) c[1];
            float f = c[2];
            for (int[] d : nb) {
                int nx = ix + d[0], nz = iz + d[1];
                float x = nx * CELL, z = nz * CELL;
                if (x < fl.minX || x > fl.maxX || z < fl.minZ || z > fl.maxZ) continue;
                float g = floorAt(x, z, f + 0.8f, f - 1.5f);
                if (Float.isNaN(g)) continue;
                long k = key(nx, nz, iy(g));
                if (fl.cells.containsKey(k)) continue;
                if (!headroom(x, g, z)) continue;
                float ox = ix * CELL, oz = iz * CELL;
                if (sw.raycast(ox, f + 1.0f, oz, x - ox, (g - f), z - oz, (float) Math.hypot(CELL, g - f), -1f, 0.7f, W) != null) continue;
                fl.cells.put(k, g);
                q.add(new float[] { nx, nz, g });
            }
        }
        System.out.println(String.format(Locale.ROOT, "%s: %d reachable floor cells from %d seed(s)", lv.name, fl.cells.size(), seeds.size()));
        return fl;
    }

    /** the reachable cell under / next to p (same floor +-1.2 m within 1 m horizontally), NaN floor when none */
    static Float reachAt(Flood fl, float x, float y, float z) {
        int ix = Math.round(x / CELL), iz = Math.round(z / CELL);
        Float best = null;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) {
            int iyy = iy(y) + dy;
            Float f = fl.cells.get(key(ix + dx, iz + dz, iyy));
            if (f != null && y - f > -1.0f && y - f < 3.0f && (best == null || Math.abs(y - f) < Math.abs(y - best))) best = f;
        }
        return best;
    }

    static boolean open(Flood fl, int ix, int iz, float f, int r) {
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            if (dx * dx + dz * dz > r * r) continue;
            boolean ok = false;
            for (int dy = -1; dy <= 1 && !ok; dy++) { Float g = fl.cells.get(key(ix + dx, iz + dz, iy(f) + dy)); if (g != null && Math.abs(g - f) < 0.7f) ok = true; }
            if (!ok) return false;
        }
        return true;
    }

    /** nearest open reachable cell (2 m radius all reachable) to p, score horizontal + 3 x height, avoiding 'taken' by 2.5 m */
    static float[] nearestOpen(Flood fl, float[] p, List<float[]> taken) {
        float[] best = null;
        double bs = Double.MAX_VALUE;
        for (Map.Entry<Long, Float> e : fl.cells.entrySet()) {
            long k = e.getKey();
            int ix = (int) ((k >> 40) & 0xFFFFF), iz = (int) ((k >> 20) & 0xFFFFF);
            if (ix >= 0x80000) ix -= 0x100000;
            if (iz >= 0x80000) iz -= 0x100000;
            float x = ix * CELL, z = iz * CELL, f = e.getValue();
            double sc = Math.hypot(x - p[0], z - p[2]) + 3.0 * Math.abs(f + 0.5 - p[1]);
            if (sc >= bs) continue;
            boolean busy = false;
            for (float[] t : taken) if (Math.hypot(t[0] - x, t[2] - z) < 2.5) busy = true;
            if (busy) continue;
            if (!open(fl, ix, iz, f, 2)) continue;
            bs = sc; best = new float[] { x, f, z };
        }
        return best;
    }

    public static void main(String[] args) throws Exception {
        File root = new File(TerrainHeight.DEFAULT_ROOT);
        sw = new StaticWorld(root, StaticWorld.defaultTypeTable(root), 3072L << 20, false);
        Tiles tiles = new Tiles(root);
        List<DungeonWayBack.P> orig = DungeonWayBack.parse(new String(DungeonWayBack.read(new File(root, "xml-files/zones/dynamic_objects_portals.xml.orig-2026-11-01-wayback")), "UTF-8"));
        List<DungeonWayBack.P> cur = DungeonWayBack.parse(new String(DungeonWayBack.read(new File(root, "xml-files/zones/dynamic_objects_portals.xml")), "UTF-8"));
        List<Tiles.Spawnpoint> sps = tiles.spawnpoints();
        List<Tiles.Level> dls = new ArrayList<Tiles.Level>();
        Set<String> seen = new HashSet<String>();
        for (Tiles.Level l : tiles.levels) if (l.name.contains("_dungeon") && seen.add(l.name)) dls.add(l);

        // points: kind, name, pos, raw-data target (arrivals)
        List<Object[]> pts = new ArrayList<Object[]>();
        for (DungeonWayBack.P p : orig) {
            if (p.exit()) continue;
            for (float[] t : p.targets) if (t[1] < -1000f) pts.add(new Object[] { "ARRIVAL", p.name, DungeonWayBack.arrival(t), t });
        }
        for (DungeonWayBack.P p : cur) if (p.exit() && p.body.contains("r_portal stone")) pts.add(new Object[] { "EXIT", p.name, p.pos, p.pos });

        Map<String, Flood> floods = new HashMap<String, Flood>();
        PrintStream out = new PrintStream(new java.io.FileOutputStream(args[0]), false, "UTF-8");
        Map<String, List<float[]>> taken = new HashMap<String, List<float[]>>();
        String only = System.getProperty("only", "");
        for (Object[] o : pts) {
            String kind = (String) o[0], name = (String) o[1];
            if (only.length() > 0 && !only.contains(name)) continue;
            float[] p = (float[]) o[2], raw = (float[]) o[3];
            Tiles.Level lv = null;
            double bd = Double.MAX_VALUE;
            for (Tiles.Level l : dls) {
                if (p[1] < l.minY - 10 || p[1] > l.maxY + 10) continue;
                double dx = Math.max(0, Math.max(l.minX - p[0], p[0] - l.maxX)), dz = Math.max(0, Math.max(l.minZ - p[2], p[2] - l.maxZ));
                double d = Math.hypot(dx, dz);
                if (d < 40 && d < bd) { bd = d; lv = l; }
            }
            if (lv == null) { out.println(kind + "\t" + name + "\t" + v(p) + "\tNO_LEVEL"); continue; }
            Flood fl = floods.get(lv.name);
            if (fl == null) {
                List<float[]> seeds = new ArrayList<float[]>();
                for (Tiles.Spawnpoint s : sps) if (s.y < -1000f && s.x > lv.minX - 5 && s.x < lv.maxX + 5 && s.z > lv.minZ - 5 && s.z < lv.maxZ + 5) seeds.add(new float[] { s.x, s.y, s.z });
                for (DungeonWayBack.P e : orig) if (e.exit() && e.pos[0] > lv.minX - 5 && e.pos[0] < lv.maxX + 5 && e.pos[2] > lv.minZ - 5 && e.pos[2] < lv.maxZ + 5) seeds.add(e.pos);
                floods.put(lv.name, fl = flood(lv, seeds));
            }
            int sharedCells = -1;
            if (true) {
                List<float[]> one = new ArrayList<float[]>(); one.add(p);
                Flood sf = flood(lv, one);
                float x0 = 1e9f, x1 = -1e9f, z0 = 1e9f, z1 = -1e9f, y0 = 1e9f, y1 = -1e9f; int shared = 0;
                for (Map.Entry<Long, Float> e : sf.cells.entrySet()) { long k = e.getKey(); int ix = (int) ((k >> 40) & 0xFFFFF), iz = (int) ((k >> 20) & 0xFFFFF); if (ix >= 0x80000) ix -= 0x100000; if (iz >= 0x80000) iz -= 0x100000;
                    x0 = Math.min(x0, ix); x1 = Math.max(x1, ix); z0 = Math.min(z0, iz); z1 = Math.max(z1, iz); y0 = Math.min(y0, e.getValue()); y1 = Math.max(y1, e.getValue()); if (fl.cells.containsKey(k)) shared++; }
                sharedCells = shared;
                System.out.println(String.format(Locale.ROOT, "  SELF %s %s: %d cells x %.0f..%.0f z %.0f..%.0f y %.1f..%.1f, shared with the seed flood %d", kind, name, sf.cells.size(), x0, x1, z0, z1, y0, y1, shared));
            }
            float under = floorAt(p[0], p[2], p[1] + 1.5f, p[1] - 6f);
            Float r = reachAt(fl, p[0], Float.isNaN(under) ? p[1] : under + 0.5f, p[2]);
            String line = String.format(Locale.ROOT, "%s\t%s\t%s\t%.3f\t%.3f\t%.3f\t%s\tfloor %s\t%s\traw %.4f %.4f %.4f",
                    kind, name, lv.name, p[0], p[1], p[2], r != null ? "REACH" : sharedCells >= 20 ? "CONNECTED(downhill " + sharedCells + ")" : "NOREACH", Float.isNaN(under) ? "none" : String.format(Locale.ROOT, "%.2f (%.1f m below)", under, p[1] - under),
                    "", raw[0], raw[1], raw[2]);
            if (r == null && sharedCells < 20) {
                List<float[]> tk = taken.get(lv.name);
                if (tk == null) taken.put(lv.name, tk = new ArrayList<float[]>());
                float[] n = fl.cells.isEmpty() ? null : nearestOpen(fl, p, tk);
                if (n != null) {
                    tk.add(n);
                    line += String.format(Locale.ROOT, "\tPROPOSE %.2f %.2f %.2f (%.1f m away, %.1f m height)", n[0], n[1] + 0.5f, n[2], Math.hypot(n[0] - p[0], n[2] - p[2]), n[1] + 0.5f - p[1]);
                } else line += "\tPROPOSE none";
            }
            out.println(line);
            System.out.println(line);
        }
        out.close();
        System.out.println(sw.report());
    }

    static String v(float[] p) { return String.format(Locale.ROOT, "[%.1f, %.1f, %.1f]", p[0], p[1], p[2]); }
}
