package dfhost.terrain;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Ground height service for the whole of Agon, in world coordinates (the frame of the spawnpoint positions and
 * of the navmesh vertices): {@link #heightAt(float, float)} is the highest static solid surface under (x, z),
 * {@link #liquidAt(float, float)} the highest liquid surface (sea level is 214.84 m in every coastal water plane).
 *
 * Source data per level (see {@link TerrainTile}, {@link MeshFiles}): mesh/terrain_&lt;level&gt;.ter placed at the
 * centre of the level's zones.xml bounding box, plus the tile-local collision pieces of collision/partial.
 * Tiles are loaded lazily and kept in a small LRU cache.
 *
 * Self test: {@code java -cp classes;test1048.jar dfhost.terrain.TerrainHeight [dataRoot]} compares the heights with
 * the 500 542 vertices of the 76 shipped navmeshes (their y is the walkable surface the native generator sampled),
 * with the spawnpoint positions and with the bindstone positions, and prints the accuracy numbers.
 */
public final class TerrainHeight {
    public static final String DEFAULT_ROOT = System.getProperty("dfhost.dataRoot", dfhost.Home.win("data\\dev\\dfdata"));

    public final Tiles tiles;
    private final boolean withPieces;
    private final int cacheSize;
    private final LinkedHashMap<String, TerrainTile> cache = new LinkedHashMap<String, TerrainTile>(16, 0.75f, true);
    private final java.util.Map<String, String> missing = new java.util.HashMap<String, String>();
    public int tilesLoaded;
    /** Pass 2: placed objects (level/*.lvl resolved through dfdata/xml), null = terrain only. */
    public LevelObjects placed;
    /** Pass 2: add the placed objects to terrain tiles as well (buildings, ruins, bridges); dungeons always use them. */
    public boolean placedEverywhere;

    public TerrainHeight(File root) throws IOException { this(root, true, 24); }

    public TerrainHeight(File root, boolean withPieces, int cacheSize) throws IOException {
        this.tiles = new Tiles(root);
        this.withPieces = withPieces;
        this.cacheSize = cacheSize;
    }

    /** Tiles held by the LRU cache now (tilesLoaded counts every load, evicted ones included). */
    public synchronized int cachedTiles() { return cache.size(); }

    /** Why a level could not be loaded (after tile() returned null), or null. */
    public synchronized String missingReason(Tiles.Level l) { return missing.get(l.name); }

    /** True when the spawnpoint's level has no terrain mesh (a dungeon): its ground is placed geometry only. */
    public boolean isDungeon(Tiles.Spawnpoint sp) {
        Tiles.Level l = tiles.byId.get(sp.levelId);
        return l != null && tiles.terrainFile(l) == null;
    }

    /** The level a spawnpoint belongs to (dynamic_objects_spawnpoints.xml), or null. */
    public Tiles.Level levelOf(Tiles.Spawnpoint sp) { return tiles.byId.get(sp.levelId); }

    /** Ground under (x, z) for a spawnpoint: its dungeon's placed floors when it is in a dungeon, else the terrain. */
    public float heightFor(Tiles.Spawnpoint sp, float x, float z) {
        if (isDungeon(sp)) {
            TerrainTile t = tile(levelOf(sp));
            return t == null ? Float.NaN : t.heightAt(x, z);
        }
        return heightAt(x, z);
    }

    /** The loaded tile under (x, z), or null when the level has no terrain mesh. */
    public TerrainTile tileAt(float x, float z) {
        Tiles.Level l = tiles.levelAt(x, z);
        if (l == null) return null;
        return tile(l);
    }

    public synchronized TerrainTile tile(Tiles.Level l) {
        TerrainTile t = cache.get(l.name);
        if (t != null) return t;
        if (missing.containsKey(l.name)) return null;
        try {
            t = new TerrainTile(tiles, l, withPieces, placed, placedEverywhere);
        } catch (IOException e) {
            missing.put(l.name, e.getMessage());
            return null;
        } catch (RuntimeException e) {
            missing.put(l.name, e.toString());
            return null;
        }
        tilesLoaded++;
        cache.put(l.name, t);
        while (cache.size() > cacheSize) {
            String first = cache.keySet().iterator().next();
            cache.remove(first);
        }
        return t;
    }

    /** Highest solid ground at (x, z), or NaN outside the terrain. */
    public float heightAt(float x, float z) {
        TerrainTile t = tileAt(x, z);
        return t == null ? Float.NaN : t.heightAt(x, z);
    }

    /** Highest liquid surface at (x, z), or NaN when there is none. */
    public float liquidAt(float x, float z) {
        TerrainTile t = tileAt(x, z);
        if (t == null) return Float.NaN;
        float[] tmp = new float[8];
        int n = t.liquidSurfaces(x, z, tmp);
        return n == 0 ? Float.NaN : tmp[0];
    }

    // ------------------------------------------------------------------ self test

    static final class Stats {
        final List<Float> d = new ArrayList<Float>();
        int miss;
        void add(float x) { d.add(x); }
        String report() {
            if (d.isEmpty()) return "no samples";
            float[] a = new float[d.size()];
            for (int i = 0; i < a.length; i++) a[i] = d.get(i);
            Arrays.sort(a);
            int n = a.length, w01 = 0, w05 = 0, w1 = 0, w2 = 0;
            for (float x : a) { float ab = Math.abs(x); if (ab < 0.1f) w01++; if (ab < 0.5f) w05++; if (ab < 1f) w1++; if (ab < 2f) w2++; }
            return String.format(Locale.ROOT, "n=%d miss=%d median=%+.3f p5=%+.2f p95=%+.2f min=%+.1f max=%+.1f | |d|<0.1: %.1f%%  <0.5: %.1f%%  <1: %.1f%%  <2: %.1f%%",
                    n, miss, a[n / 2], a[n / 20], a[19 * n / 20], a[0], a[n - 1], 100.0 * w01 / n, 100.0 * w05 / n, 100.0 * w1 / n, 100.0 * w2 / n);
        }
    }

    public static void main(String[] args) throws Exception {
        String root = args.length > 0 && !args[0].startsWith("-") ? args[0] : DEFAULT_ROOT;
        boolean pieces = true;
        for (String a : args) if (a.equals("-nopieces")) pieces = false;
        long t0 = System.currentTimeMillis();
        TerrainHeight th = new TerrainHeight(new File(root), pieces, 32);
        for (int i = 0; i < args.length; i++) if (args[i].equals("-placed")) { th.placed = new LevelObjects(new File(root)); th.placedEverywhere = true; }
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("-probelevel") && i + 3 < args.length) {
                // every surface of one level (a dungeon: placed objects only) under (x, z)
                if (th.placed == null) th.placed = new LevelObjects(new File(root));
                Tiles.Level l = th.tiles.byName.get(args[i + 1].toLowerCase(Locale.ROOT));
                float x = Float.parseFloat(args[i + 2]), z = Float.parseFloat(args[i + 3]);
                TerrainTile t = l == null ? null : th.tile(l);
                if (t == null) { System.out.println("level " + args[i + 1] + ": " + (l == null ? "unknown" : th.missingReason(l))); return; }
                float[] tmp = new float[48];
                StringBuilder sb = new StringBuilder();
                int n = t.solidSurfaces(x, z, tmp);
                for (int k = 0; k < n; k++) sb.append(k == 0 ? "" : ", ").append(tmp[k]);
                StringBuilder sa = new StringBuilder();
                n = t.allSurfaces(x, z, tmp);
                for (int k = 0; k < n; k++) sa.append(k == 0 ? "" : ", ").append(tmp[k]);
                System.out.println(String.format(Locale.ROOT, "probe level %s (%.2f, %.2f): walkable [%s], all solid [%s], liquid %.3f; tile: terrain tris %d, placed %d objects / %d tris (%d liquid),%s skipped=%s",
                        l.name, x, z, sb, sa, th.liquidAt(x, z), t.terrainTris, t.placedObjects, t.placedTris, t.placedLiquidTris, t.placedNote, t.skipped));
                return;
            }
            if (args[i].equals("-probe") && i + 2 < args.length) {
                float x = Float.parseFloat(args[i + 1]), z = Float.parseFloat(args[i + 2]);
                Tiles.Level l = th.tiles.levelAt(x, z);
                TerrainTile t = th.tileAt(x, z);
                float[] tmp = new float[16];
                int n = t == null ? 0 : t.solidSurfaces(x, z, tmp);
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < n; k++) sb.append(k == 0 ? "" : ", ").append(tmp[k]);
                System.out.println(String.format(Locale.ROOT, "probe (%.2f, %.2f): level %s, ground %.3f, solid surfaces [%s], liquid %.3f%s", x, z, l,
                        th.heightAt(x, z), sb, th.liquidAt(x, z), t == null ? "" : ", tile tris=" + t.solidTris() + " pieces=" + t.pieces + " skipped=" + t.skipped));
                return;
            }
        }
        System.out.println("levels with bbox: " + th.tiles.levels.size());
        int withTer = 0;
        for (Tiles.Level l : th.tiles.levels) if (th.tiles.terrainFile(l) != null) withTer++;
        System.out.println("levels with mesh/terrain_<name>.ter: " + withTer);

        // 1. navmesh vertices
        File dir = new File(root, "pathgraphs");
        File[] files = dir.listFiles();
        Stats all = new Stats(), spawnGap = new Stats(), spawnGapLiquid = new Stats();
        if (files != null) {
            Arrays.sort(files);
            for (File f : files) {
                if (!f.getName().startsWith("nm_")) continue;
                NmFile nm = NmFile.read(f);
                Stats s = new Stats();
                int below2 = 0;
                for (int i = 0; i < nm.vertCount(); i++) {
                    float x = nm.v[3 * i], y = nm.v[3 * i + 1], z = nm.v[3 * i + 2];
                    float h = th.heightAt(x, z);
                    if (Float.isNaN(h)) { s.miss++; all.miss++; continue; }
                    s.add(y - h); all.add(y - h);
                    if (y - h < -2f) below2++;
                }
                System.out.println(String.format(Locale.ROOT, "%-18s %s%s", f.getName().substring(3), s.report(), below2 > 0 ? "  (" + below2 + " vertices >2 m under the terrain: caves / placed objects)" : ""));
            }
        }
        System.out.println("ALL NAVMESH VERTICES (mesh y - terrain height): " + all.report());

        // 2. spawnpoints
        List<Tiles.Spawnpoint> sps = th.tiles.spawnpoints();
        int noTerrain = 0, inLiquid = 0, withMesh = 0;
        Stats gapAll = new Stats();
        for (Tiles.Spawnpoint p : sps) {
            Tiles.Level lv = th.tiles.byId.get(p.levelId);
            if (lv == null || th.tiles.terrainFile(lv) == null) { noTerrain++; continue; }   // dungeon levels sit at y ~ -2000 under the tiles
            float h = th.heightAt(p.x, p.z);
            if (Float.isNaN(h)) { noTerrain++; continue; }
            gapAll.add(p.y - h);
            float w = th.liquidAt(p.x, p.z);
            if (!Float.isNaN(w) && w > h) { inLiquid++; spawnGapLiquid.add(p.y - h); }
            if (new File(dir, "nm_" + p.name).isFile() || new File(dir, p.navMeshName).isFile()) { spawnGap.add(p.y - h); withMesh++; }
        }
        System.out.println("spawnpoints: " + sps.size() + ", without terrain under them (dungeons etc.): " + noTerrain + ", over liquid: " + inLiquid);
        System.out.println("spawnpoint y - ground, all with terrain:        " + gapAll.report());
        System.out.println("spawnpoint y - ground, the " + withMesh + " with a shipped mesh: " + spawnGap.report());

        // 3. bindstones
        Stats bs = new Stats();
        for (Tiles.Bindstone b : th.tiles.bindstones()) {
            float h = th.heightAt(b.x, b.z);
            if (Float.isNaN(h)) { bs.miss++; continue; }
            bs.add(b.y - h);
        }
        System.out.println("bindstone y - ground: " + bs.report());

        // 4. liquid levels seen
        java.util.TreeMap<Integer, Integer> liq = new java.util.TreeMap<Integer, Integer>();
        for (Tiles.Spawnpoint p : sps) {
            float w = th.liquidAt(p.x, p.z);
            if (Float.isNaN(w)) continue;
            int k = Math.round(w * 100);
            Integer c = liq.get(k);
            liq.put(k, c == null ? 1 : c + 1);
        }
        System.out.println("liquid surface heights under spawnpoints (cm -> count): " + liq);
        System.out.println(String.format(Locale.ROOT, "tiles loaded %d, %d ms", th.tilesLoaded, System.currentTimeMillis() - t0));
    }
}
