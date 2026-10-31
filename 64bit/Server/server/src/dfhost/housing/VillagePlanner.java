package dfhost.housing;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import dfhost.terrain.LevelObjects;
import dfhost.terrain.TerrainHeight;
import dfhost.terrain.TerrainTile;

/**
 * [housing villages 2026-10-23, notes/housing_impl.md section 8] Offline planner for NEW player-house villages (the 1048
 * data has only Chilbourne). No game classes, no server: terrain (TerrainHeight without placed objects) and the placed level
 * geometry (TerrainHeight with LevelObjects) of the shipped tiles.
 *
 * For every request "village name x z plots" it searches a flat site near (x, z) and lays out the plots:
 *  - the footprint of each house type (the base mesh's BoundingBox, rotated to face the village centre, + 2 m margin) is sampled
 *    on a 7 x 7 grid: terrain only (no placed object surface between terrain - 0.5 and terrain + 25 m: no buildings, rocks,
 *    trees with collision, roofs), no water, height spread <= maxSpread;
 *  - plots keep 6 m between footprints, the control point a 6 m clear disc; biggest houses are placed first, nearest to the centre;
 *  - the foundation's pivot Y = the lowest footprint sample + the mesh's pivot height above its bottom - sink (default 0.2 m), so
 *    the plinth never floats; on a slope the high side is buried by at most maxSpread.
 *  - exclusions (x z radius per line: cities / hamlets, dungeon portals, bindstones, vendors, monster spawn points) are honoured.
 * If a site fails, the next centre candidate (rings of 60 m around the request, up to searchRadius) is tried.
 * <pre>
 * java -Xmx8g -cp classes;test1048.jar dfhost.housing.VillagePlanner -root dfdata -req requests.tsv -excl exclusions.tsv -out plan.tsv
 *   requests.tsv : name TAB x TAB z TAB plots (e.g. 05:1,04:1,03:2,02:3,01:5) [TAB searchRadius]
 *   plan.tsv     : name TAB kind TAB x TAB y TAB z TAB yawRadians TAB spread   (kind = cp | 01..05)
 * </pre>
 */
public final class VillagePlanner {
    // base meshes playerhouse_base_0N.xml BoundingBox: min x, min y, min z, max x, max y, max z
    static final float[][] BB = {
        {-7.960f, -1.756f, -7.734f, 8.315f, 4.549f, 8.147f},
        {-9.204f, -1.639f, -10.188f, 9.189f, 5.220f, 10.810f},
        {-11.547f, -1.500f, -11.569f, 11.489f, 5.573f, 11.615f},
        {-8.995f, -1.500f, -13.426f, 8.995f, 5.929f, 13.352f},
        {-15.992f, -1.532f, -14.634f, 16.285f, 5.970f, 14.341f},
    };
    static float villageSpacing = 600f, maxSpread = 2.0f, sink = 0.2f, margin = 2f, gap = 6f;
    TerrainHeight terrain, placed;
    final List<float[]> excl = new ArrayList<float[]>();
    final float[] tmp = new float[64];

    /** terrain height (no placed objects) or NaN; also NaN when placed geometry / water is there */
    float clear(float x, float z) {
        float g = terrain.heightAt(x, z);
        if (Float.isNaN(g)) return Float.NaN;
        float w = terrain.liquidAt(x, z);
        if (!Float.isNaN(w) && w > g - 0.3f) return Float.NaN;
        TerrainTile t = placed.tileAt(x, z);
        if (t == null) return Float.NaN;
        int n = t.allSurfaces(x, z, tmp);
        for (int k = 0; k < n; k++) if (tmp[k] > g + 0.5f && tmp[k] < g + 25f) return Float.NaN;
        return g;
    }

    boolean excluded(float x, float z, float r) {
        for (float[] e : excl) { float dx = x - e[0], dz = z - e[1]; if (dx * dx + dz * dz < (e[2] + r) * (e[2] + r)) return true; }
        return false;
    }

    /** lowest sample and spread of a rotated footprint, or null */
    float[] footprint(float cx, float cz, float yaw, float[] bb) {
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        float c = (float) Math.cos(yaw), s = (float) Math.sin(yaw);
        for (int i = 0; i <= 6; i++) for (int j = 0; j <= 6; j++) {
            float lx = bb[0] - margin + (bb[3] - bb[0] + 2 * margin) * i / 6f, lz = bb[2] - margin + (bb[5] - bb[2] + 2 * margin) * j / 6f;
            float x = cx + lx * c + lz * s, z = cz - lx * s + lz * c;
            float g = clear(x, z);
            if (Float.isNaN(g)) return null;
            lo = Math.min(lo, g); hi = Math.max(hi, g);
            if (hi - lo > maxSpread) return null;
        }
        return new float[] {lo, hi - lo};
    }

    static float radius(float[] bb) {
        float x = Math.max(-bb[0], bb[3]) + margin, z = Math.max(-bb[2], bb[5]) + margin;
        return (float) Math.sqrt(x * x + z * z);
    }

    /** one village at centre (cx, cz) or null */
    List<String> layout(String name, float cx, float cz, int[] counts) {
        List<String> out = new ArrayList<String>();
        List<float[]> taken = new ArrayList<float[]>();   // x, z, r
        // control point: a 6 m clear disc nearest to the centre
        float[] cp = null;
        for (float rr = 0; rr <= 40 && cp == null; rr += 4) {
            for (int a = 0; a < Math.max(1, (int) (rr * 0.8f)); a++) {
                float ang = (float) (2 * Math.PI * a / Math.max(1, (int) (rr * 0.8f)));
                float x = cx + rr * (float) Math.cos(ang), z = cz + rr * (float) Math.sin(ang);
                if (excluded(x, z, 6)) continue;
                float[] f = footprint(x, z, 0, new float[] {-4, 0, -4, 4, 0, 4});
                if (f == null) continue;
                cp = new float[] {x, f[0], z};
                break;
            }
        }
        if (cp == null) return null;
        out.add(String.format(Locale.ROOT, "%s\tcp\t%.2f\t%.2f\t%.2f\t0\t0", name, cp[0], cp[1] + 0.05f, cp[2]));
        taken.add(new float[] {cp[0], cp[2], 8});
        for (int type = 5; type >= 1; type--) {
            float[] bb = BB[type - 1];
            float r = radius(bb);
            for (int n = 0; n < counts[type - 1]; n++) {
                boolean ok = false;
                for (float rr = r + 10; rr <= 170 && !ok; rr += 4) {
                    int steps = Math.max(8, (int) (2 * Math.PI * rr / 6));
                    for (int a = 0; a < steps && !ok; a++) {
                        float ang = (float) (2 * Math.PI * (a + 0.5f * (type % 2)) / steps);
                        float x = cp[0] + rr * (float) Math.cos(ang), z = cp[2] + rr * (float) Math.sin(ang);
                        boolean free = !excluded(x, z, r);
                        for (int k = 0; k < taken.size() && free; k++) {
                            float[] t = taken.get(k); float dx = x - t[0], dz = z - t[1];
                            if (dx * dx + dz * dz < (r + t[2] + gap) * (r + t[2] + gap)) free = false;
                        }
                        if (!free) continue;
                        // face the control point: local +Z towards the centre
                        float yaw = (float) Math.atan2(cp[0] - x, cp[2] - z);
                        yaw = (float) (Math.round(yaw / (Math.PI / 4)) * (Math.PI / 4));
                        float[] f = footprint(x, z, yaw, bb);
                        if (f == null) continue;
                        float y = f[0] - bb[1] - sink;
                        out.add(String.format(Locale.ROOT, "%s\t%02d\t%.2f\t%.2f\t%.2f\t%.4f\t%.2f", name, type, x, y, z, yaw, f[1]));
                        taken.add(new float[] {x, z, r});
                        ok = true;
                    }
                }
                if (!ok) return null;
            }
        }
        return out;
    }

    public static void main(String[] args) throws Exception {
        String root = TerrainHeight.DEFAULT_ROOT, req = null, ex = null, outF = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("-root")) root = args[++i];
            else if (args[i].equals("-req")) req = args[++i];
            else if (args[i].equals("-excl")) ex = args[++i];
            else if (args[i].equals("-out")) outF = args[++i];
            else if (args[i].equals("-spread")) maxSpread = Float.parseFloat(args[++i]);
        }
        VillagePlanner p = new VillagePlanner();
        p.terrain = new TerrainHeight(new File(root), true, 12);
        p.placed = new TerrainHeight(new File(root), true, 12);
        p.placed.placed = new LevelObjects(new File(root));
        p.placed.placedEverywhere = true;
        if (ex != null) for (String l : lines(ex)) { String[] f = l.split("\t"); p.excl.add(new float[] {Float.parseFloat(f[0]), Float.parseFloat(f[1]), Float.parseFloat(f[2])}); }
        PrintStream ps = new PrintStream(new java.io.FileOutputStream(outF), false, "UTF-8");
        int ok = 0, fail = 0;
        for (String l : lines(req)) {
            String[] f = l.split("\t");
            String name = f[0];
            float x0 = Float.parseFloat(f[1]), z0 = Float.parseFloat(f[2]);
            int[] counts = new int[5];
            for (String c : f[3].split(",")) { String[] kv = c.split(":"); counts[Integer.parseInt(kv[0]) - 1] = Integer.parseInt(kv[1]); }
            float search = f.length > 4 ? Float.parseFloat(f[4]) : 300f;
            List<String> got = null;
            String where = "";
            for (float rr = 0; rr <= search && got == null; rr += 60) {
                int steps = rr == 0 ? 1 : Math.max(6, (int) (2 * Math.PI * rr / 60));
                for (int a = 0; a < steps && got == null; a++) {
                    float ang = (float) (2 * Math.PI * a / steps);
                    float cx = x0 + rr * (float) Math.cos(ang), cz = z0 + rr * (float) Math.sin(ang);
                    if (p.excluded(cx, cz, 30)) continue;
                    got = p.layout(name, cx, cz, counts);
                    if (got != null) where = String.format(Locale.ROOT, "centre (%.0f, %.0f), %.0f m from the request", cx, cz, rr);
                }
            }
            if (got == null) { System.out.println("FAIL " + name + " near (" + x0 + ", " + z0 + ")"); fail++; continue; }
            for (String g : got) ps.println(g);
            // later villages keep away from this one: every plot (+40 m) and its centre (villageSpacing)
            for (String g : got) { String[] q = g.split("	"); p.excl.add(new float[] {Float.parseFloat(q[2]), Float.parseFloat(q[4]), 60f}); }
            String[] c0 = got.get(0).split("	");
            p.excl.add(new float[] {Float.parseFloat(c0[2]), Float.parseFloat(c0[4]), villageSpacing});
            ps.flush();
            System.out.println("OK   " + name + ": " + (got.size() - 1) + " plots, " + where);
            ok++;
        }
        ps.close();
        System.out.println("villages planned " + ok + ", failed " + fail);
    }

    static List<String> lines(String f) throws Exception {
        List<String> r = new ArrayList<String>();
        BufferedReader b = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        for (String l; (l = b.readLine()) != null; ) if (!l.trim().isEmpty() && !l.startsWith("#")) r.add(l);
        b.close();
        return r;
    }
}
