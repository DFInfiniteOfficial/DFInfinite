package dfhost.terrain;

import java.io.File;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * [portal arrivals with no floor 2026-11-01, notes/dungeon_portals.md section 9] Dungeon portal arrival spots that
 * PortalArrivals could not fix: the dungeon level's own geometry has NOTHING under (or within 40 m of) them (Banegorge,
 * Zahnal, Myntharn, Bakathuk, Larethain: the level files of 2014 hold no entrance hall there), or the spot hangs 3-8 m above
 * the only floor (Romanyr, Iyrtan's Shadow). A player arriving there fell until DfFallRescue picked him up.
 *
 * For every such target this tool
 *   - floods the walkable floor of the dungeon (NavMeshGen.reachOnly, BIG agent: 0.45 m cells, 3.6 m headroom - the same
 *     sampling the dungeon navmeshes use) from real floor seeds: the dungeon's spawnpoints and its data exit portals;
 *   - takes the open floor (a 5 m disc at least 70 % walkable at about the same height) nearest to the old arrival group
 *     (horizontal distance + 3 x height difference) as the anchor;
 *   - gives each old target its own spot on that floor (at least 3 m apart, nearest the anchor first), y = floor + 0.5;
 *   - "DROP": a target hanging 3-8 m above a floor goes straight down onto it.
 * Output rows: "data x y z TAB new x y z TAB comment" (arrival_floors.tsv), read by PortalArrivals into DfPortalArrivals.FIX.
 *
 * java -Xmx16g -cp classes;test1048.jar dfhost.terrain.DungeonArrivalFloors <out.tsv>     (dfhost.dataRoot = dfdata)
 */
public final class DungeonArrivalFloors {
    static final class Tgt {
        String name;
        float x, y, z;
        float nx, ny, nz;
        String how = "";
        Tiles.Level level;
    }

    public static void main(String[] args) throws Exception {
        File root = new File(TerrainHeight.DEFAULT_ROOT);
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

        // the portals (level guid, name, position, targets), the way-back tool's parser, run on the ORIGINAL data
        File pf = new File(root, "xml-files/zones/dynamic_objects_portals.xml.orig-2026-11-01-wayback");
        if (!pf.exists()) pf = new File(root, "xml-files/zones/dynamic_objects_portals.xml");
        List<DungeonWayBack.P> ps = DungeonWayBack.parse(new String(DungeonWayBack.read(pf), "UTF-8"));
        Map<String, List<float[]>> exits = new HashMap<String, List<float[]>>();
        for (DungeonWayBack.P p : ps) if (p.exit()) { List<float[]> l = exits.get(p.name); if (l == null) exits.put(p.name, l = new ArrayList<float[]>()); l.add(p.pos); }

        // already handled by PortalArrivals' own rules (RAISE / MOVE): the rows in DfPortalArrivals.FIX
        float[][] fix = new float[0][];
        try {
            java.lang.reflect.Field f = Class.forName("DfPortalArrivals").getDeclaredField("FIX");
            f.setAccessible(true);
            fix = (float[][]) f.get(null);
        } catch (Throwable e) {
            System.out.println("no DfPortalArrivals on the class path: no rows skipped");
        }

        List<Tgt> bad = new ArrayList<Tgt>();
        for (DungeonWayBack.P p : ps) {
            if (p.exit()) continue;
            for (float[] t : p.targets) {
                if (t[1] > -1000f) continue;
                boolean done = false;
                for (float[] r : fix) if (Math.abs(r[0] - t[0]) < 0.05f && Math.abs(r[1] - t[1]) < 0.05f && Math.abs(r[2] - t[2]) < 0.05f) done = true;
                if (done) continue;
                TerrainTile tile = PortalArrivals.tileFor(th, t[0], t[1], t[2]);
                if (tile == null) continue;
                if (!Float.isNaN(PortalArrivals.surface(tile, t[0], t[2], t[1], 0f, 3f))) continue;           // OK
                if (!Float.isNaN(PortalArrivals.surface(tile, t[0], t[2], t[1], -8f, 0f))) continue;          // RAISE (PortalArrivals)
                Tgt g = new Tgt();
                g.name = p.name; g.x = t[0]; g.y = t[1]; g.z = t[2];
                g.level = tile.level;
                float below = PortalArrivals.surface(tile, t[0], t[2], t[1], 3f, 8f);
                if (!Float.isNaN(below)) { g.nx = t[0]; g.ny = below + 0.5f; g.nz = t[2]; g.how = "DROP"; bad.add(g); continue; }
                if (!Float.isNaN(PortalArrivals.surface(tile, t[0], t[2], t[1], -8f, 8f))) continue;
                // a floor within 40 m at about its height: the spot stands in a hole / beside a ledge (PortalArrivals' NOTE case,
                // which it does not apply): EDGE, moved to the nearest open walkable floor instead of the group anchor
                boolean near = false;
                for (int r = 1; r <= 40 && !near; r++)
                    for (int k = 0; k < 8 * r && !near; k++) {
                        double a = 2 * Math.PI * k / (8 * r);
                        float px = t[0] + (float) (r * Math.cos(a)), pz = t[2] + (float) (r * Math.sin(a));
                        TerrainTile pt = PortalArrivals.tileFor(th, px, t[1], pz);
                        if (pt != null && !Float.isNaN(PortalArrivals.surface(pt, px, pz, t[1], -8f, 8f))) near = true;
                    }
                g.how = near ? "EDGE" : "FLOOR";
                bad.add(g);
            }
        }
        System.out.println(bad.size() + " dungeon arrival spot(s) without a floor");

        // per level: flood the floor, choose the anchor and the spots
        Map<Integer, List<Tgt>> byLevel = new java.util.LinkedHashMap<Integer, List<Tgt>>();
        for (Tgt g : bad) if (g.how.equals("FLOOR") || g.how.equals("EDGE")) { List<Tgt> l = byLevel.get(g.level.id); if (l == null) byLevel.put(g.level.id, l = new ArrayList<Tgt>()); l.add(g); }
        List<Tiles.Spawnpoint> sps = th.tiles.spawnpoints();
        NavMeshGen gen = new NavMeshGen(th, new File(System.getProperty("java.io.tmpdir")));
        gen.reachOnly = true; gen.reachStride = 3; gen.radiusCap = Float.parseFloat(System.getProperty("arrival.radius", "700"));
        for (Map.Entry<Integer, List<Tgt>> e : byLevel.entrySet()) {
            Tiles.Level lv = th.tiles.byId.get(e.getKey());
            List<Tgt> all = e.getValue();
            List<Tgt> gs = new ArrayList<Tgt>(), edge = new ArrayList<Tgt>();
            for (Tgt g : all) (g.how.equals("EDGE") ? edge : gs).add(g);
            float cx = 0, cy = 0, cz = 0;
            if (gs.isEmpty()) gs = all;
            for (Tgt g : all) { cx += g.x; cy += g.y; cz += g.z; }
            cx /= all.size(); cy /= all.size(); cz /= all.size();
            // seeds: the dungeon's spawnpoints and data exits, nearest to the arrival group first
            List<float[]> seeds = new ArrayList<float[]>();
            for (Tiles.Spawnpoint s : sps) if (s.levelId == lv.id) seeds.add(new float[] { s.x, s.y, s.z });
            List<float[]> ex = exits.get(gs.get(0).name);
            if (ex != null) seeds.addAll(ex);
            final float fx = cx, fz = cz;
            Collections.sort(seeds, new Comparator<float[]>() {
                public int compare(float[] a, float[] b) { return Double.compare(Math.hypot(a[0] - fx, a[2] - fz), Math.hypot(b[0] - fx, b[2] - fz)); }
            });
            List<float[]> floor = new ArrayList<float[]>();
            int used = 0;
            for (float[] sd : seeds) {
                boolean covered = false;
                for (float[] q : floor) if (Math.abs(q[0] - sd[0]) < 3f && Math.abs(q[2] - sd[2]) < 3f && Math.abs(q[1] - sd[1]) < 4f) { covered = true; break; }
                if (covered) continue;
                Tiles.Spawnpoint sp = new Tiles.Spawnpoint(lv.id, sd[0], sd[1], sd[2], "arrival_floors.xml");
                sp.radius = gen.radiusCap;
                sp.navMeshType = "BIG";
                NavMeshGen.Result r = gen.generate(sp);
                int n = r.reach == null ? 0 : r.reach.length / 3;
                System.out.println(String.format(Locale.ROOT, "%s seed (%.1f, %.1f, %.1f): %s reached %d kept %d", lv.name, sd[0], sd[1], sd[2], r.reason == null ? "ok" : r.reason, r.nodesReached, n));
                for (int k = 0; k < n; k++) floor.add(new float[] { r.reach[3 * k], r.reach[3 * k + 1], r.reach[3 * k + 2] });
                used++;
                if (used >= 6) break;
            }
            System.out.println(lv.name + ": " + floor.size() + " floor cells from " + used + " seed(s)");
            if (floor.isEmpty()) { for (Tgt g : all) g.how = "NONE"; continue; }
            // open floor: >= 70 % of a 5 m disc at about the same height (cells are 1.35 m apart: ~43 in a full disc)
            float cell = 0.45f * 3f;
            List<float[]> open = new ArrayList<float[]>();
            Map<Long, List<float[]>> grid = new HashMap<Long, List<float[]>>();
            for (float[] f : floor) { long k = ((long) Math.floor(f[0] / 8f) << 32) ^ (((long) Math.floor(f[2] / 8f)) & 0xffffffffL); List<float[]> l = grid.get(k); if (l == null) grid.put(k, l = new ArrayList<float[]>()); l.add(f); }
            int full = (int) (Math.PI * 25f / (cell * cell));
            for (float[] f : floor) {
                int n = 0;
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++) {
                        List<float[]> l = grid.get(((long) (Math.floor(f[0] / 8f) + dx) << 32) ^ (((long) (Math.floor(f[2] / 8f) + dz)) & 0xffffffffL));
                        if (l == null) continue;
                        for (float[] q : l) if (Math.abs(q[1] - f[1]) < 0.8f && Math.hypot(q[0] - f[0], q[2] - f[2]) <= 5f) n++;
                    }
                if (n >= 0.7f * full) open.add(f);
            }
            System.out.println(lv.name + ": " + open.size() + " open floor cells");
            if (open.isEmpty()) { for (Tgt g : all) g.how = "NONE"; continue; }
            List<float[]> taken = new ArrayList<float[]>();
            for (Tgt g : edge) {
                float[] bf = null;
                double bs = Double.MAX_VALUE;
                for (float[] f : open) {
                    boolean busy = false;
                    for (float[] c : taken) if (Math.hypot(f[0] - c[0], f[2] - c[2]) < 2f) busy = true;
                    if (busy) continue;
                    double sc = Math.hypot(f[0] - g.x, f[2] - g.z) + 3.0 * Math.abs(f[1] + 0.5 - g.y);
                    if (sc < bs) { bs = sc; bf = f; }
                }
                if (bf == null || Math.hypot(bf[0] - g.x, bf[2] - g.z) > 40f || Math.abs(bf[1] - g.y) > 8f) { g.how = "NONE"; continue; }
                taken.add(bf);
                g.nx = bf[0]; g.ny = bf[1] + 0.5f; g.nz = bf[2];
                g.how = String.format(Locale.ROOT, "EDGE open floor %.1f m away", Math.hypot(bf[0] - g.x, bf[2] - g.z));
            }
            if (gs == all) continue;
            float[] anchor = null;
            double best = Double.MAX_VALUE;
            for (float[] f : open) {
                double sc = Math.hypot(f[0] - cx, f[2] - cz) + 3.0 * Math.abs(f[1] + 0.5 - cy);
                if (sc < best) { best = sc; anchor = f; }
            }
            final float[] an = anchor;
            List<float[]> cand = new ArrayList<float[]>();
            for (float[] f : open) if (Math.hypot(f[0] - an[0], f[2] - an[2]) <= 14f && Math.abs(f[1] - an[1]) < 1.2f) cand.add(f);
            Collections.sort(cand, new Comparator<float[]>() {
                public int compare(float[] a, float[] b) { return Double.compare(Math.hypot(a[0] - an[0], a[2] - an[2]), Math.hypot(b[0] - an[0], b[2] - an[2])); }
            });
            List<float[]> chosen = new ArrayList<float[]>();
            for (float[] f : cand) {
                boolean ok = true;
                for (float[] c : chosen) if (Math.hypot(f[0] - c[0], f[2] - c[2]) < 3f) ok = false;
                if (ok) chosen.add(f);
                if (chosen.size() >= gs.size()) break;
            }
            // targets in a stable order, mapped to the spots by angle around the old group centre (keeps the spread)
            for (int i = 0; i < gs.size(); i++) {
                Tgt g = gs.get(i);
                float[] f = chosen.get(i % chosen.size());
                g.nx = f[0]; g.ny = f[1] + 0.5f; g.nz = f[2];
                g.how = "FLOOR " + String.format(Locale.ROOT, "anchor [%.1f, %.1f, %.1f] %.0f m from the old group", an[0], an[1], an[2], Math.hypot(an[0] - cx, an[2] - cz));
            }
        }

        PrintStream ps2 = args.length > 0 ? new PrintStream(new java.io.FileOutputStream(args[0]), false, "UTF-8") : null;
        for (Tgt g : bad) {
            System.out.println(String.format(Locale.ROOT, "%-18s %-22s [%.1f, %.1f, %.1f] -> [%.1f, %.1f, %.1f] (%s)", g.how.split(" ")[0], g.name, g.x, g.y, g.z, g.nx, g.ny, g.nz, g.how));
            if (ps2 != null && (g.how.startsWith("FLOOR ") || g.how.startsWith("EDGE ") || g.how.equals("DROP")))
                ps2.println(String.format(Locale.ROOT, "%.4f\t%.4f\t%.4f\t%.2f\t%.2f\t%.2f\t%s %s", g.x, g.y, g.z, g.nx, g.ny, g.nz, g.how.split(" ")[0], g.name));
        }
        if (ps2 != null) ps2.close();
    }
}
