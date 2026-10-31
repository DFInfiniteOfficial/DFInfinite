package dfhost.terrain;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * [spawn census 2026-10-23, notes/spawn_census.md] Walkable floor reachable from given seed points (dungeon arrival
 * spots), sampled with the navmesh generator's own rules (NavMeshGen grid, slope, headroom, flood fill) over one big
 * sphere, written as "level,seed,x,y,z" lines (one per reachStride cells). Used to place dead dungeon spawnpoints on
 * floors a player can walk to.
 *   java -Xmx20g -cp ... dfhost.terrain.DungeonFloors seeds.csv out.csv [type NORMAL] [stride 7]
 *   seeds.csv: level,x,y,z,radius   (level = zones.xml level name, e.g. o17_dungeon1)
 */
public final class DungeonFloors {
    public static void main(String[] args) throws Exception {
        File root = new File("dfdata");
        String type = args.length > 2 ? args[2] : "NORMAL";
        int stride = args.length > 3 ? Integer.parseInt(args[3]) : 7;
        TerrainHeight th = new TerrainHeight(root, true, 4);
        th.placed = new LevelObjects(root);
        th.placed.minObjectSize = 0.6f;
        List<LevelObjects.Lvl> dl = new ArrayList<LevelObjects.Lvl>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (Tiles.Level l : th.tiles.levels) if (th.tiles.terrainFile(l) == null && l.name.contains("_dungeon") && seen.add(l.name)) { LevelObjects.Lvl lv = th.placed.level(l); if (lv != null) dl.add(lv); }
        th.placed.resolve(dl);
        NavMeshGen gen = new NavMeshGen(th, new File(System.getProperty("java.io.tmpdir")));
        gen.reachOnly = true; gen.reachStride = stride; gen.radiusCap = 2000f;
        PrintWriter out = new PrintWriter(new File(args[1]), "UTF-8");
        out.println("level,seed,x,y,z");
        BufferedReader in = new BufferedReader(new FileReader(args[0]));
        String line; int seed = 0;
        java.util.Map<String, List<float[]>> done = new java.util.HashMap<String, List<float[]>>();
        while ((line = in.readLine()) != null) {
            line = line.trim();
            if (line.length() == 0 || line.startsWith("level")) continue;
            String[] f = line.split(",");
            Tiles.Level lv = th.tiles.byName.get(f[0].toLowerCase(Locale.ROOT));
            if (lv == null) { System.out.println("unknown level " + f[0]); continue; }
            float sx = Float.parseFloat(f[1]), sy = Float.parseFloat(f[2]), sz = Float.parseFloat(f[3]);
            List<float[]> prev = done.get(f[0]);
            if (prev == null) done.put(f[0], prev = new ArrayList<float[]>());
            boolean covered = false;
            for (float[] q : prev) if (Math.abs(q[0] - sx) < 3f && Math.abs(q[2] - sz) < 3f && q[1] - sy < 1f && sy - q[1] < 4f) { covered = true; break; }
            if (covered) { System.out.println(f[0] + " seed " + seed + " already reached - skipped"); seed++; continue; }
            Tiles.Spawnpoint sp = new Tiles.Spawnpoint(lv.id, Float.parseFloat(f[1]), Float.parseFloat(f[2]), Float.parseFloat(f[3]), "floors_" + f[0] + "_" + seed + ".xml");
            sp.radius = Float.parseFloat(f[4]);
            sp.navMeshType = type;
            long t0 = System.currentTimeMillis();
            NavMeshGen.Result r = gen.generate(sp);
            int n = r.reach == null ? 0 : r.reach.length / 3;
            System.out.println(String.format(Locale.ROOT, "%s seed %d (%.1f, %.1f, %.1f) r=%.0f: %s reached=%d kept=%d (%d ms)", f[0], seed, sp.x, sp.y, sp.z, sp.radius,
                    r.reason == null ? "ok" : r.reason, r.nodesReached, n, System.currentTimeMillis() - t0));
            for (int k = 0; k < n; k++) prev.add(new float[] { r.reach[3 * k], r.reach[3 * k + 1], r.reach[3 * k + 2] });
            for (int k = 0; k < n; k++)
                out.println(String.format(Locale.ROOT, "%s,%d,%.2f,%.2f,%.2f", f[0], seed, r.reach[3 * k], r.reach[3 * k + 1], r.reach[3 * k + 2]));
            out.flush();
            seed++;
        }
        out.close();
    }
}
