package dfhost.terrain;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Static world collision for the server (2026-10-21, notes/static_occlusion.md): the placed objects of every level
 * (level/&lt;level&gt;.lvl resolved to their dfdata/xml definitions by {@link LevelObjects}) with a static AABB-tree
 * collision scheme - buildings, walls, towers, bridges, rocks, trees with collision hulls, dungeon halls, tile pieces
 * such as v19_stone_wall_01 - in world coordinates, one bounding volume hierarchy per level, loaded lazily and kept in
 * an LRU sized in bytes. The terrain itself is not in here (that stays {@link TerrainHeight}); liquids, animated
 * objects, dummy / sphere collision schemes and objects under {@link LevelObjects#minObjectSize} are left out exactly as
 * the navmesh generator leaves them out.
 *
 * <p>Queries: {@link #raycast} (first hit along a segment: distance, point, face normal, object), {@link #surfaceBelow}
 * (highest walkable surface under (x, z) between two heights). Both see only levels that are loaded; a level that is
 * needed but not yet loaded is queued for the background loader (a game thread never reads files) unless the caller
 * passes a wait budget. Thread safe: tiles are immutable once published; one loader thread does all file work.
 *
 * <p>Type ids: the .lvl type ids are resolved once for all 1,204 levels ({@code -buildtypes}) into a table
 * {@code type_id,xml path} so a host never runs the 7 s xml scan and the 20 s per-tile resolution; without the table the
 * loader falls back to LevelObjects' own scan and per-level resolution (slow, logged).
 */
public final class StaticWorld {
    /** How far placed geometry may reach outside its level's zones.xml box (objects are placed by their origin). */
    public static final float EDGE = 128f;
    static final int LEAF = 4;

    public interface Log { void log(String s); }

    /** Result of a ray query. */
    public static final class Hit {
        public float t, x, y, z, nx, ny, nz;
        public String object, level;
        public String toString() {
            return String.format(Locale.ROOT, "hit %s (%s) t=%.2f at [%.2f,%.2f,%.2f] n=[%.2f,%.2f,%.2f]", object, level, t, x, y, z, nx, ny, nz);
        }
    }

    /** One level's collision geometry: triangles in BVH leaf order plus the BVH. Immutable after build. */
    public static final class Tile {
        public final String name;
        public int objects, tris, nodes, flipped;
        public long bytes, loadMs, buildMs;
        public float[] bounds;
        float[] tv;        // 9 floats per triangle (a, b, c), BVH leaf order
        int[] tobj;        // object index per triangle
        String[] names;    // object names (mesh file)
        float[] nb;        // 6 floats per node: min xyz, max xyz
        int[] nc;          // 2 ints per node: first triangle (leaf) or left child (interior; right = left + 1), count (0 = interior)
        Tile(String name) { this.name = name; }
    }

    static final class LevelState {
        final Tiles.Level level;
        final boolean fullTile;
        float[] meta;              // bounds of the level's collision geometry, null until computed
        boolean empty;             // computed: nothing collides
        String error;
        volatile Tile tile;
        volatile long lastUse;
        boolean queued;
        float[] pendingBox;        // the query box that wants the geometry
        LevelState(Tiles.Level l, boolean full) { level = l; fullTile = full; }
    }

    public final File root;
    public final Tiles tiles;
    private final LevelObjects lo;
    private final Map<Integer, String> typeTable;      // null = fallback (full scan + per-level resolve)
    private final Map<Integer, LevelObjects.XmlObject> typeCache = new HashMap<Integer, LevelObjects.XmlObject>();
    private final Map<String, LevelState> states = new HashMap<String, LevelState>();
    private final List<LevelState> odd = new ArrayList<LevelState>();
    private final long budgetBytes;
    private final boolean async;
    private final LinkedList<LevelState> queue = new LinkedList<LevelState>();
    private final Object lock = new Object();
    private Thread loader;
    public Log log = new Log() { public void log(String s) { System.out.println(s); } };
    public final String typeSource;

    // statistics (approximate under concurrency)
    public volatile long rays, rayHits, floors, floorHits, loads, loadMsTotal, evictions, metas, waits, waitMsTotal, missedNotLoaded;
    private long residentBytes;
    private int resident;

    /**
     * @param root dfdata
     * @param typeTableFile the -buildtypes table, or null / missing for the slow fallback
     * @param budgetBytes LRU size of the loaded tiles
     * @param async true: a background loader thread; false: queries load inline (tools, tests)
     */
    public StaticWorld(File root, File typeTableFile, long budgetBytes, boolean async) throws IOException {
        this.root = root;
        this.tiles = new Tiles(root);
        this.budgetBytes = budgetBytes;
        this.async = async;
        Map<Integer, String> table = null;
        if (typeTableFile != null && typeTableFile.isFile()) table = readTypeTable(typeTableFile);
        this.typeTable = table;
        this.lo = new LevelObjects(root, table == null);
        this.typeSource = table != null ? table.size() + " type ids from " + typeTableFile : "no type table (" + typeTableFile + "): full xml scan, per-level resolution";
        lo.vertCacheLimit = 4000000L;     // 16 MB: only the resolution fallback reads render vertices
        lo.collCacheLimit = 6000000L;     // 24 MB of object-local collision soups shared by the instances
        lo.minObjectSize = Float.parseFloat(System.getProperty("dfhost.staticWorld.minObject", "0.6"));
        for (Tiles.Level l : tiles.levels) {
            if (states.containsKey(l.name)) continue;
            boolean full = Math.abs(l.maxX - l.minX - Tiles.TILE) < 0.01f && Math.abs(l.maxZ - l.minZ - Tiles.TILE) < 0.01f;
            LevelState s = new LevelState(l, full);
            states.put(l.name, s);
            if (!full) odd.add(s);
        }
    }

    static Map<Integer, String> readTypeTable(File f) throws IOException {
        Map<Integer, String> m = new HashMap<Integer, String>();
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        try {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.length() == 0 || line.charAt(0) == '#' || line.startsWith("type_id")) continue;
                int c = line.indexOf(',');
                if (c <= 0) continue;
                int e = line.indexOf(',', c + 1);
                m.put(Integer.valueOf(line.substring(0, c).trim()), (e < 0 ? line.substring(c + 1) : line.substring(c + 1, e)).trim());
            }
        } finally { r.close(); }
        return m;
    }

    // ------------------------------------------------------------------ queries

    /**
     * First static hit along o + t * d, 0 &lt;= t &lt;= maxT (d is normalised here; t is in metres). Faces count from both
     * sides; the normal returned faces the ray. Filters (see {@link #ray}): minUpNy = -1 and maxAbsNy = 1 for every face,
     * walls only: -1, 0.7; up-facing floors only: 0.6, 1. waitMs &gt; 0 waits that long for levels that still
     * have to load (never on a hot path). Returns null when nothing is hit.
     */
    public Hit raycast(float ox, float oy, float oz, float dx, float dy, float dz, float maxT, float minUpNy, float maxAbsNy, long waitMs) {
        return raycast(ox, oy, oz, dx, dy, dz, maxT, minUpNy, maxAbsNy, waitMs, null);
    }

    /**
     * [static occlusion 2 2026-10-22] As {@link #raycast(float, float, float, float, float, float, float, float, float, long)};
     * incomplete[0] is set true when a level the segment needs is not loaded yet (queued now), i.e. "no hit" is not a
     * real answer. The shooter holds a shot on that instead of letting it pass through.
     */
    public Hit raycast(float ox, float oy, float oz, float dx, float dy, float dz, float maxT, float minUpNy, float maxAbsNy, long waitMs, boolean[] incomplete) {
        float n = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!(n > 1e-9f) || !(maxT > 0f) || Float.isNaN(ox + oy + oz)) return null;
        dx /= n; dy /= n; dz /= n;
        float ex = ox + dx * maxT, ey = oy + dy * maxT, ez = oz + dz * maxT;
        float[] box = { Math.min(ox, ex), Math.min(oy, ey), Math.min(oz, ez), Math.max(ox, ex), Math.max(oy, ey), Math.max(oz, ez) };
        List<Tile> ts = tilesFor(box, waitMs, incomplete);
        rays++;
        if (ts.isEmpty()) return null;
        float[] out = new float[5];
        float best = maxT;
        Tile bestTile = null;
        int bestTri = -1;
        float bnx = 0, bny = 0, bnz = 0;
        for (Tile t : ts) {
            int tri = ray(t, ox, oy, oz, dx, dy, dz, best, minUpNy, maxAbsNy, out);
            if (tri >= 0) { best = out[0]; bestTile = t; bestTri = tri; bnx = out[1]; bny = out[2]; bnz = out[3]; }
        }
        if (bestTile == null) return null;
        rayHits++;
        Hit h = new Hit();
        h.t = best; h.x = ox + dx * best; h.y = oy + dy * best; h.z = oz + dz * best;
        h.nx = bnx; h.ny = bny; h.nz = bnz;
        h.object = bestTile.names[bestTile.tobj[bestTri]];
        h.level = bestTile.name;
        return h;
    }

    /**
     * Highest static surface under (x, z) between yBottom and yTop whose oriented face normal has y &gt;= minNy (an
     * up-facing walkable floor, roof, bridge deck or stair tread; ceilings and undersides do not count), NaN when there is none or the level is not loaded yet.
     */
    public float surfaceBelow(float x, float z, float yTop, float yBottom, float minNy, long waitMs) {
        if (!(yTop > yBottom)) return Float.NaN;
        float[] box = { x, yBottom, z, x, yTop, z };
        List<Tile> ts = tilesFor(box, waitMs, null);
        floors++;
        if (ts.isEmpty()) return Float.NaN;
        float[] out = new float[5];
        float best = yTop - yBottom;
        boolean hit = false;
        for (Tile t : ts) {
            if (ray(t, x, yTop, z, 0f, -1f, 0f, best, minNy, 1f, out) >= 0) { best = out[0]; hit = true; }
        }
        if (!hit) return Float.NaN;
        floorHits++;
        return yTop - best;
    }

    /** Queue the levels around (x, y, z) for loading (no wait). */
    public void prefetch(float x, float y, float z, float r) {
        tilesFor(new float[] { x - r, y - r, z - r, x + r, y + r, z + r }, 0, null);
    }

    /** [static occlusion 2 2026-10-22] Queue the levels around (x, y, z) without counting it as a not-loaded miss; true when all of them are loaded. */
    public boolean prefetchReady(float x, float y, float z, float r) {
        boolean[] inc = new boolean[1];
        long before = missedNotLoaded;
        tilesFor(new float[] { x - r, y - r, z - r, x + r, y + r, z + r }, 0, inc);
        missedNotLoaded = before;   // a prefetch is not a query that missed (benign race with a concurrent query: report counter only)
        return !inc[0];
    }

    /** Loaded tiles whose geometry bounds overlap the box; queues the ones that still have to load. */
    private List<Tile> tilesFor(float[] box, long waitMs, boolean[] incomplete) {
        List<Tile> out = new ArrayList<Tile>(4);
        List<LevelState> need = null;
        int ix0 = (int) Math.floor((box[0] - EDGE) / Tiles.TILE), ix1 = (int) Math.floor((box[3] + EDGE) / Tiles.TILE);
        int iz0 = (int) Math.floor((box[2] - EDGE) / Tiles.TILE), iz1 = (int) Math.floor((box[5] + EDGE) / Tiles.TILE);
        if ((long) (ix1 - ix0 + 1) * (iz1 - iz0 + 1) > 64) return out;   // absurd query box (world-spanning line)
        long now = System.nanoTime();
        for (int ix = ix0; ix <= ix1; ix++) {
            for (int iz = iz0; iz <= iz1; iz++) {
                Tiles.Level l = tiles.levelAt(ix * Tiles.TILE + 512f, iz * Tiles.TILE + 512f);
                if (l == null) continue;
                LevelState s = states.get(l.name);
                if (s == null || !s.fullTile) continue;
                need = consider(s, box, out, need, now);
            }
        }
        for (LevelState s : odd) {
            Tiles.Level l = s.level;
            if (box[3] < l.minX - EDGE || box[0] > l.maxX + EDGE || box[5] < l.minZ - EDGE || box[2] > l.maxZ + EDGE || box[4] < l.minY - EDGE || box[1] > l.maxY + EDGE) continue;
            need = consider(s, box, out, need, now);
        }
        if (need != null && waitMs > 0) {
            long t0 = System.currentTimeMillis(), deadline = t0 + waitMs;
            waits++;
            for (LevelState s : need) {
                while (true) {
                    Tile t = s.tile;
                    if (t != null) { if (overlaps(t.bounds, box) && !out.contains(t)) out.add(t); break; }
                    synchronized (lock) {
                        if (s.error != null || s.empty || (s.meta != null && !overlaps(s.meta, box))) break;
                        if (!s.queued) request(s, box);
                        long left = deadline - System.currentTimeMillis();
                        if (left <= 0) break;
                        if (!async) continue;
                        try { lock.wait(Math.min(left, 50)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                    }
                }
            }
            waitMsTotal += System.currentTimeMillis() - t0;
        }
        if (need != null && incomplete != null) {   // [static occlusion 2 2026-10-22] still missing after any wait?
            for (LevelState s : need) {
                Tile t = s.tile;
                if (t == null && s.error == null && !s.empty && (s.meta == null || overlaps(s.meta, box))) { incomplete[0] = true; break; }
            }
        }
        return out;
    }

    private List<LevelState> consider(LevelState s, float[] box, List<Tile> out, List<LevelState> need, long now) {
        Tile t = s.tile;
        if (t != null) {
            if (overlaps(t.bounds, box)) { out.add(t); s.lastUse = now; }
            return need;
        }
        float[] m = s.meta;
        if (s.empty || s.error != null || (m != null && !overlaps(m, box))) return need;
        synchronized (lock) {
            if (s.tile == null && s.error == null && !s.empty) request(s, box);
        }
        if (s.tile != null) { if (overlaps(s.tile.bounds, box)) out.add(s.tile); return need; }
        missedNotLoaded++;
        if (need == null) need = new ArrayList<LevelState>(2);
        need.add(s);
        return need;
    }

    /** Under lock: queue s with the box that wants it (or load inline when synchronous). */
    private void request(LevelState s, float[] box) {
        s.pendingBox = s.pendingBox == null ? box.clone() : union(s.pendingBox, box);
        if (!async) { process(s); return; }
        if (s.queued) return;
        s.queued = true;
        queue.add(s);
        if (loader == null) {
            loader = new Thread(new Runnable() { public void run() { loaderLoop(); } }, "dfhost-static-world");
            loader.setDaemon(true);
            loader.setPriority(Thread.NORM_PRIORITY - 1);
            loader.start();
        }
        lock.notifyAll();
    }

    private void loaderLoop() {
        while (true) {
            LevelState s;
            synchronized (lock) {
                while (queue.isEmpty()) { try { lock.wait(); } catch (InterruptedException e) { return; } }
                s = queue.removeFirst();
            }
            try { process(s); } catch (Throwable e) { synchronized (lock) { s.error = e.toString(); } log.log("static world: loading " + s.level.name + " failed: " + e); }
            synchronized (lock) { s.queued = false; lock.notifyAll(); }
        }
    }

    /** Meta, then the geometry when the pending box overlaps it. Loader thread (or inline when synchronous). */
    private void process(LevelState s) {
        float[] box;
        synchronized (lock) { box = s.pendingBox; s.pendingBox = null; }
        if (s.meta == null && !s.empty && s.error == null) computeMeta(s);
        if (s.empty || s.error != null || s.tile != null || box == null || !overlaps(s.meta, box)) return;
        Tile t = load(s);
        synchronized (lock) {
            if (t == null) { s.empty = true; return; }
            s.tile = t;
            s.lastUse = System.nanoTime();
            residentBytes += t.bytes;
            resident++;
            evict(s);
        }
        Runtime rt = Runtime.getRuntime();
        log.log(String.format(Locale.ROOT, "static world: loaded %s: %d objects, %d triangles, %d nodes, %.1f MB in %d ms (build %d ms); resident %d level(s) %.1f MB of %.0f MB budget; heap used %d MB of %d MB",
                t.name, t.objects, t.tris, t.nodes, t.bytes / 1048576.0, t.loadMs, t.buildMs, resident, residentBytes / 1048576.0, budgetBytes / 1048576.0,
                (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20));
    }

    /** Under lock: drop least recently used tiles over the budget (never the one just loaded). */
    private void evict(LevelState keep) {
        while (residentBytes > budgetBytes) {
            LevelState victim = null;
            for (LevelState s : states.values()) {
                if (s == keep || s.tile == null) continue;
                if (victim == null || s.lastUse < victim.lastUse) victim = s;
            }
            if (victim == null) return;
            Tile t = victim.tile;
            victim.tile = null;
            residentBytes -= t.bytes;
            resident--;
            evictions++;
            log.log(String.format(Locale.ROOT, "static world: evicted %s (%.1f MB); resident %d level(s) %.1f MB", t.name, t.bytes / 1048576.0, resident, residentBytes / 1048576.0));
        }
    }

    // ------------------------------------------------------------------ loading

    private LevelObjects.XmlObject typeOf(int id) {
        Integer k = Integer.valueOf(id);
        if (typeCache.containsKey(k)) return typeCache.get(k);
        String p = typeTable.get(k);
        LevelObjects.XmlObject o = p == null ? null : lo.definition(p);
        typeCache.put(k, o);
        return o;
    }

    /** The level's .lvl with every object's definition set (table or fallback resolution). */
    private LevelObjects.Lvl resolved(LevelState s) {
        LevelObjects.Lvl lv = lo.level(s.level);
        if (lv == null) return null;
        if (typeTable != null) {
            for (LevelObjects.Placed p : lv.objects) p.type = typeOf(p.typeId);
        } else {
            lo.resolve(Collections.singletonList(lv));
        }
        return lv;
    }

    private boolean collides(LevelObjects.XmlObject o) {
        return o != null && !LevelObjects.isTerrainObject(o) && LevelObjects.usable(o) && !lo.tooSmall(o)
                && !TerrainTile.isLiquidName(o.mesh != null ? o.mesh : o.path);
    }

    private void computeMeta(LevelState s) {
        LevelObjects.Lvl lv = resolved(s);
        float[] b = { Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE };
        int n = 0;
        if (lv != null) {
            for (LevelObjects.Placed p : lv.objects) {
                if (!collides(p.type)) continue;
                n++;
                if (p.box != null) {
                    for (int k = 0; k < 3; k++) { b[k] = Math.min(b[k], p.box[k]); b[3 + k] = Math.max(b[3 + k], p.box[3 + k]); }
                } else {
                    float[] c = { p.x, p.y, p.z };
                    for (int k = 0; k < 3; k++) { b[k] = Math.min(b[k], c[k] - 60f); b[3 + k] = Math.max(b[3 + k], c[k] + 60f); }
                }
            }
        }
        lo.forget(s.level.name);
        synchronized (lock) {
            metas++;
            if (n == 0) { s.empty = true; s.meta = new float[6]; }
            else { for (int k = 0; k < 3; k++) { b[k] -= 1f; b[3 + k] += 1f; } s.meta = b; }
        }
    }

    private Tile load(LevelState s) {
        long t0 = System.currentTimeMillis();
        LevelObjects.Lvl lv = resolved(s);
        if (lv == null) return null;
        LevelObjects.GeometryStats st = new LevelObjects.GeometryStats();
        List<LevelObjects.PlacedSoup> soups = lo.geometry(lv, null, st);
        lo.forget(s.level.name);
        int tris = 0;
        List<LevelObjects.PlacedSoup> keep = new ArrayList<LevelObjects.PlacedSoup>();
        for (LevelObjects.PlacedSoup ps : soups) {
            if (ps.liquid) continue;
            keep.add(ps);
            tris += ps.soup.tris();
        }
        if (tris == 0) return null;
        Tile t = new Tile(s.level.name);
        float[] v = new float[9 * tris];
        int[] obj = new int[tris];
        t.names = new String[keep.size()];
        int p = 0, flipped = 0;
        for (int i = 0; i < keep.size(); i++) {
            MeshFiles.Soup so = keep.get(i).soup;
            t.names[i] = keep.get(i).name;
            for (int k = 0; k < so.idx.length; k += 3) {
                for (int c = 0; c < 3; c++) {
                    int vi = 3 * so.idx[k + c];
                    v[9 * p + 3 * c] = so.v[vi]; v[9 * p + 3 * c + 1] = so.v[vi + 1]; v[9 * p + 3 * c + 2] = so.v[vi + 2];
                }
                if (so.n != null && !windingAgrees(v, p, so.n, so.idx[k], so.idx[k + 1], so.idx[k + 2])) {
                    // the render normals say the winding is reversed (as TerrainTile.Grid.add decides): swap b and c
                    for (int c = 0; c < 3; c++) { float x = v[9 * p + 3 + c]; v[9 * p + 3 + c] = v[9 * p + 6 + c]; v[9 * p + 6 + c] = x; }
                    flipped++;
                }
                obj[p++] = i;
            }
        }
        t.objects = keep.size();
        t.flipped = flipped;
        long t1 = System.currentTimeMillis();
        build(t, v, obj);
        t.buildMs = System.currentTimeMillis() - t1;
        t.loadMs = System.currentTimeMillis() - t0;
        synchronized (lock) { loads++; loadMsTotal += t.loadMs; }
        return t;
    }

    /** Does the winding normal of triangle p agree with the sum of its (world-rotated) vertex normals? */
    static boolean windingAgrees(float[] v, int p, float[] n, int a, int b, int c) {
        int q = 9 * p;
        float e1x = v[q + 3] - v[q], e1y = v[q + 4] - v[q + 1], e1z = v[q + 5] - v[q + 2];
        float e2x = v[q + 6] - v[q], e2y = v[q + 7] - v[q + 1], e2z = v[q + 8] - v[q + 2];
        float fx = e1y * e2z - e1z * e2y, fy = e1z * e2x - e1x * e2z, fz = e1x * e2y - e1y * e2x;
        float sx = n[3 * a] + n[3 * b] + n[3 * c], sy = n[3 * a + 1] + n[3 * b + 1] + n[3 * c + 1], sz = n[3 * a + 2] + n[3 * b + 2] + n[3 * c + 2];
        return fx * sx + fy * sy + fz * sz >= 0f;
    }

    /** Builds a tile directly from world-space triangles (tests). */
    /** [safe arrival 2026-11-01] First hit (any face, both sides) of ONE tile along o + t d (d need not be unit), t in metres, or NaN. */
    public static float rayTile(Tile t, float ox, float oy, float oz, float dx, float dy, float dz, float maxT) {
        float n = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (t == null || !(n > 1e-9f) || !(maxT > 0f)) return Float.NaN;
        float[] out = new float[5];
        return ray(t, ox, oy, oz, dx / n, dy / n, dz / n, maxT, -1f, 1f, out) >= 0 ? out[0] : Float.NaN;
    }

    public static Tile tileOf(String name, float[] v9, String objectName) {
        Tile t = new Tile(name);
        t.names = new String[] { objectName };
        t.objects = 1;
        build(t, v9.clone(), new int[v9.length / 9]);
        return t;
    }

    // ------------------------------------------------------------------ BVH

    /** Median-split BVH over the triangle centroids (longest axis), LEAF triangles per leaf. */
    static void build(Tile t, float[] v, int[] obj) {
        int n = v.length / 9;
        float[] cen = new float[3 * n];
        for (int i = 0; i < n; i++) {
            for (int k = 0; k < 3; k++) cen[3 * i + k] = (v[9 * i + k] + v[9 * i + 3 + k] + v[9 * i + 6 + k]) / 3f;
        }
        int[] ids = new int[n];
        for (int i = 0; i < n; i++) ids[i] = i;
        int cap = Math.max(2, 2 * (n / LEAF + 1) + 1);
        float[] nb = new float[6 * cap];
        int[] nc = new int[2 * cap];
        int nodes = 1;
        int[] stack = new int[3 * 128];
        int sp = 0;
        stack[sp++] = 0; stack[sp++] = 0; stack[sp++] = n;
        while (sp > 0) {
            int end = stack[--sp], start = stack[--sp], node = stack[--sp];
            float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, z0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE, z1 = -Float.MAX_VALUE;
            float cx0 = Float.MAX_VALUE, cy0 = Float.MAX_VALUE, cz0 = Float.MAX_VALUE, cx1 = -Float.MAX_VALUE, cy1 = -Float.MAX_VALUE, cz1 = -Float.MAX_VALUE;
            for (int i = start; i < end; i++) {
                int tr = ids[i];
                for (int c = 0; c < 9; c += 3) {
                    float x = v[9 * tr + c], y = v[9 * tr + c + 1], z = v[9 * tr + c + 2];
                    if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y; if (z < z0) z0 = z; if (z > z1) z1 = z;
                }
                float cx = cen[3 * tr], cy = cen[3 * tr + 1], cz = cen[3 * tr + 2];
                if (cx < cx0) cx0 = cx; if (cx > cx1) cx1 = cx; if (cy < cy0) cy0 = cy; if (cy > cy1) cy1 = cy; if (cz < cz0) cz0 = cz; if (cz > cz1) cz1 = cz;
            }
            nb[6 * node] = x0; nb[6 * node + 1] = y0; nb[6 * node + 2] = z0; nb[6 * node + 3] = x1; nb[6 * node + 4] = y1; nb[6 * node + 5] = z1;
            int count = end - start;
            float ex = cx1 - cx0, ey = cy1 - cy0, ez = cz1 - cz0;
            if (count <= LEAF || Math.max(ex, Math.max(ey, ez)) < 1e-5f || sp + 6 > stack.length) {
                nc[2 * node] = start; nc[2 * node + 1] = count;
                continue;
            }
            int axis = ex >= ey && ex >= ez ? 0 : ey >= ez ? 1 : 2;
            int mid = (start + end) >>> 1;
            select(ids, cen, axis, start, end, mid);
            if (nodes + 2 > cap) {
                cap = cap * 2;
                nb = Arrays.copyOf(nb, 6 * cap);
                nc = Arrays.copyOf(nc, 2 * cap);
            }
            int left = nodes;
            nodes += 2;
            nc[2 * node] = left; nc[2 * node + 1] = 0;
            stack[sp++] = left; stack[sp++] = start; stack[sp++] = mid;
            stack[sp++] = left + 1; stack[sp++] = mid; stack[sp++] = end;
        }
        float[] tv = new float[9 * n];
        int[] tobj = new int[n];
        for (int i = 0; i < n; i++) {
            System.arraycopy(v, 9 * ids[i], tv, 9 * i, 9);
            tobj[i] = obj[ids[i]];
        }
        t.tv = tv;
        t.tobj = tobj;
        t.nb = Arrays.copyOf(nb, 6 * nodes);
        t.nc = Arrays.copyOf(nc, 2 * nodes);
        t.nodes = nodes;
        t.tris = n;
        t.bounds = new float[] { t.nb[0], t.nb[1], t.nb[2], t.nb[3], t.nb[4], t.nb[5] };
        t.bytes = 40L * n + 32L * nodes + 64L * t.names.length + 256;
    }

    /** nth_element on ids[lo, hi) by cen[3 * id + axis] so that position k holds the median. */
    static void select(int[] a, float[] key, int axis, int lo, int hi, int k) {
        hi--;
        while (hi > lo) {
            float pivot = key[3 * a[(lo + hi) >>> 1] + axis];
            int i = lo, j = hi;
            while (i <= j) {
                while (key[3 * a[i] + axis] < pivot) i++;
                while (key[3 * a[j] + axis] > pivot) j--;
                if (i <= j) { int x = a[i]; a[i] = a[j]; a[j] = x; i++; j--; }
            }
            if (k <= j) hi = j;
            else if (k >= i) lo = i;
            else return;
        }
    }

    /**
     * Closest triangle of t hit before maxT; out = {t, nx, ny, nz} (normal turned to face the ray); returns the triangle
     * index or -1. Filters: the oriented (winding) face normal y must be &gt;= minUpNy (pass -1 for none; floors: an
     * up-facing surface, so ceilings and undersides are not floors) and |normal y| &lt;= maxAbsNy (1 for none; walls).
     */
    static int ray(Tile t, float ox, float oy, float oz, float dx, float dy, float dz, float maxT, float minUpNy, float maxAbsNy, float[] out) {
        float[] nb = t.nb, tv = t.tv;
        int[] nc = t.nc;
        float ix = 1f / (Math.abs(dx) < 1e-20f ? (dx < 0 ? -1e-20f : 1e-20f) : dx);
        float iy = 1f / (Math.abs(dy) < 1e-20f ? (dy < 0 ? -1e-20f : 1e-20f) : dy);
        float iz = 1f / (Math.abs(dz) < 1e-20f ? (dz < 0 ? -1e-20f : 1e-20f) : dz);
        boolean filter = minUpNy > -1f || maxAbsNy < 1f;
        int[] stack = new int[96];
        int sp = 0;
        stack[sp++] = 0;
        float best = maxT;
        int bestTri = -1;
        while (sp > 0) {
            int node = stack[--sp];
            int b = 6 * node;
            float tx0 = (nb[b] - ox) * ix, tx1 = (nb[b + 3] - ox) * ix;
            float tmin = Math.min(tx0, tx1), tmax = Math.max(tx0, tx1);
            float ty0 = (nb[b + 1] - oy) * iy, ty1 = (nb[b + 4] - oy) * iy;
            tmin = Math.max(tmin, Math.min(ty0, ty1)); tmax = Math.min(tmax, Math.max(ty0, ty1));
            float tz0 = (nb[b + 2] - oz) * iz, tz1 = (nb[b + 5] - oz) * iz;
            tmin = Math.max(tmin, Math.min(tz0, tz1)); tmax = Math.min(tmax, Math.max(tz0, tz1));
            if (tmax < Math.max(tmin, 0f) || tmin > best) continue;
            int count = nc[2 * node + 1], first = nc[2 * node];
            if (count == 0) {
                if (sp + 2 > stack.length) stack = Arrays.copyOf(stack, stack.length * 2);
                stack[sp++] = first + 1;
                stack[sp++] = first;
                continue;
            }
            for (int tri = first; tri < first + count; tri++) {
                int p = 9 * tri;
                float ax = tv[p], ay = tv[p + 1], az = tv[p + 2];
                float e1x = tv[p + 3] - ax, e1y = tv[p + 4] - ay, e1z = tv[p + 5] - az;
                float e2x = tv[p + 6] - ax, e2y = tv[p + 7] - ay, e2z = tv[p + 8] - az;
                float px = dy * e2z - dz * e2y, py = dz * e2x - dx * e2z, pz = dx * e2y - dy * e2x;
                float det = e1x * px + e1y * py + e1z * pz;
                if (det > -1e-12f && det < 1e-12f) continue;
                float inv = 1f / det;
                float sx = ox - ax, sy = oy - ay, sz = oz - az;
                float u = (sx * px + sy * py + sz * pz) * inv;
                if (u < 0f || u > 1f) continue;
                float qx = sy * e1z - sz * e1y, qy = sz * e1x - sx * e1z, qz = sx * e1y - sy * e1x;
                float w = (dx * qx + dy * qy + dz * qz) * inv;
                if (w < 0f || u + w > 1f) continue;
                float tt = (e2x * qx + e2y * qy + e2z * qz) * inv;
                if (tt < 0f || tt >= best) continue;
                float nx = e1y * e2z - e1z * e2y, ny = e1z * e2x - e1x * e2z, nz = e1x * e2y - e1y * e2x;
                float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (nl < 1e-12f) continue;
                nx /= nl; ny /= nl; nz /= nl;
                if (filter && (ny < minUpNy || Math.abs(ny) > maxAbsNy)) continue;
                if (nx * dx + ny * dy + nz * dz > 0f) { nx = -nx; ny = -ny; nz = -nz; }
                best = tt; bestTri = tri;
                out[0] = tt; out[1] = nx; out[2] = ny; out[3] = nz;
            }
        }
        return bestTri;
    }

    static boolean overlaps(float[] a, float[] b) {
        return a != null && b != null && a[0] <= b[3] && a[3] >= b[0] && a[1] <= b[4] && a[4] >= b[1] && a[2] <= b[5] && a[5] >= b[2];
    }

    static float[] union(float[] a, float[] b) {
        return new float[] { Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.min(a[2], b[2]), Math.max(a[3], b[3]), Math.max(a[4], b[4]), Math.max(a[5], b[5]) };
    }

    // ------------------------------------------------------------------ reporting

    /** Loaded tile of a level (tests / tools), loading it synchronously when needed. */
    public Tile tile(String level, long waitMs) {
        LevelState s = states.get(level.toLowerCase(Locale.ROOT));
        if (s == null) return null;
        if (s.tile == null) {
            synchronized (lock) {
                if (s.meta == null || s.empty) request(s, new float[] { -1e9f, -1e9f, -1e9f, 1e9f, 1e9f, 1e9f });
                else request(s, s.meta);
            }
            long deadline = System.currentTimeMillis() + waitMs;
            while (s.tile == null && s.error == null && !s.empty && System.currentTimeMillis() < deadline) {
                synchronized (lock) {
                    if (!s.queued && s.tile == null && s.meta != null && !s.empty) request(s, s.meta);
                    try { lock.wait(50); } catch (InterruptedException e) { break; }
                }
            }
        }
        return s.tile;
    }

    public String report() {
        Runtime rt = Runtime.getRuntime();
        synchronized (lock) {
            return String.format(Locale.ROOT, "static world: resident %d level(s) %.1f MB / %.0f MB, loads %d (avg %d ms), evictions %d, metas %d, queued %d | rays %d (hits %d) floors %d (hits %d) not-loaded %d waits %d (%d ms) | heap %d/%d MB | %s",
                    resident, residentBytes / 1048576.0, budgetBytes / 1048576.0, loads, loads == 0 ? 0 : loadMsTotal / loads, evictions, metas, queue.size(),
                    rays, rayHits, floors, floorHits, missedNotLoaded, waits, waitMsTotal, (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20, typeSource);
        }
    }

    // ------------------------------------------------------------------ command line: type table, self test

    /** Default type table location: Source/server_host/gen/static_world_types.csv next to the classes' sources. */
    public static File defaultTypeTable(File dfdata) {
        String p = System.getProperty("dfhost.staticWorld.types");
        if (p != null) return new File(p);
        File installRoot = dfdata.getAbsoluteFile().getParentFile();           // data/dev
        if (installRoot != null) installRoot = installRoot.getParentFile();    // data
        if (installRoot != null) installRoot = installRoot.getParentFile();    // install root
        // [2026-10-31] an old-layout install root has Source/server_host (the VPS, the 32-bit tree); the 64-bit client folder
        // (the data root's install root in the workspace) has only Source/override_ui, and the table was looked for there
        // (missing: DfInteractGuard's static checks allowed everything). Such a root falls through to the workspace path.
        if (installRoot != null && new File(installRoot, "Source/server_host").isDirectory()) return new File(installRoot, "Source/server_host/gen/static_world_types.csv");
        return new File(dfhost.Home.path("Source/server_host/gen/static_world_types.csv"));   // workspace: 64bit/Server/server/gen
    }

    /**
     * java -Xmx8g -cp classes;test1048.jar dfhost.terrain.StaticWorld -buildtypes [out.csv]   (all levels, ~10 min)
     * java -Xmx4g -cp classes;test1048.jar dfhost.terrain.StaticWorld -selftest
     * java ... StaticWorld -ray x y z dx dy dz len | -floor x z yTop yBottom
     */
    public static void main(String[] args) throws Exception {
        String root = TerrainHeight.DEFAULT_ROOT;
        File rootF = new File(root);
        if (args.length > 0 && args[0].equals("-buildtypes")) {
            File out = args.length > 1 ? new File(args[1]) : defaultTypeTable(rootF);
            buildTypes(rootF, out);
            return;
        }
        StaticWorld w = new StaticWorld(rootF, defaultTypeTable(rootF), 2048L << 20, false);
        if (args.length > 0 && args[0].equals("-ray")) {
            float[] a = new float[7];
            for (int i = 0; i < 7; i++) a[i] = Float.parseFloat(args[1 + i]);
            System.out.println(w.raycast(a[0], a[1], a[2], a[3], a[4], a[5], a[6], -1f, 1f, 1));
            System.out.println(w.report());
            return;
        }
        if (args.length > 0 && args[0].equals("-floor")) {
            float[] a = new float[4];
            for (int i = 0; i < 4; i++) a[i] = Float.parseFloat(args[1 + i]);
            System.out.println("surface " + w.surfaceBelow(a[0], a[1], a[2], a[3], 0.6f, 1));
            System.out.println(w.report());
            return;
        }
        System.exit(selfTest(w, rootF) == 0 ? 0 : 1);
    }

    static void buildTypes(File root, File out) throws IOException {
        long t0 = System.currentTimeMillis();
        Tiles tiles = new Tiles(root);
        LevelObjects lo = new LevelObjects(root);
        System.out.println("xml library: " + lo.library.size() + " definitions with bounds (" + (System.currentTimeMillis() - t0) + " ms)");
        List<LevelObjects.Lvl> all = new ArrayList<LevelObjects.Lvl>();
        Set<String> seen = new HashSet<String>();
        int objs = 0;
        for (Tiles.Level l : tiles.levels) {
            if (!seen.add(l.name)) continue;
            LevelObjects.Lvl lv = lo.level(l);
            if (lv != null) { all.add(lv); objs += lv.objects.size(); }
        }
        System.out.println("levels " + all.size() + ", objects " + objs);
        int n = lo.resolve(all);
        int resolvedObjs = 0, colliding = 0;
        for (LevelObjects.Lvl l : all) for (LevelObjects.Placed p : l.objects) {
            if (p.type != null) resolvedObjs++;
            if (p.type != null && LevelObjects.usable(p.type)) colliding++;
        }
        File tmp = new File(out.getPath() + ".tmp");
        if (out.getParentFile() != null) out.getParentFile().mkdirs();
        PrintStream ps = new PrintStream(new FileOutputStream(tmp), false, "UTF-8");
        ps.println("# StaticWorld type table: .lvl type id -> dfdata/xml definition, resolved over all " + all.size() + " levels by LevelObjects.resolve ("
                + new java.util.Date() + "); " + n + " type ids, " + lo.unresolved.size() + " unresolved; objects " + objs + ", resolved " + resolvedObjs + ", with static AABB scheme " + colliding);
        ps.println("type_id,xml,mesh,scheme_file,note");
        for (Map.Entry<Integer, LevelObjects.XmlObject> e : new java.util.TreeMap<Integer, LevelObjects.XmlObject>(lo.types).entrySet()) {
            LevelObjects.XmlObject o = e.getValue();
            String note = lo.notes.get(e.getKey());
            ps.println(e.getKey() + "," + o.path + "," + o.mesh + "," + o.schemeFile + "," + (note == null ? "" : note.replace(',', ';')));
        }
        for (Map.Entry<Integer, String> e : lo.unresolved.entrySet()) ps.println("# unresolved " + e.getKey() + ": " + e.getValue().replace(',', ';'));
        ps.close();
        if (out.exists() && !out.delete()) throw new IOException("cannot replace " + out);
        if (!tmp.renameTo(out)) throw new IOException("cannot rename " + tmp);
        System.out.println(String.format(Locale.ROOT, "wrote %s: %d type ids (%d unresolved); objects %d, resolved %d (%.1f%%), with static AABB scheme %d; %d s",
                out, lo.types.size(), lo.unresolved.size(), objs, resolvedObjs, 100.0 * resolvedObjs / Math.max(1, objs), colliding, (System.currentTimeMillis() - t0) / 1000));
    }

    // ---- self test against real tiles

    private static int pass, fail;
    private static void check(String what, boolean ok, String detail) {
        if (ok) pass++; else fail++;
        System.out.println((ok ? "PASS " : "FAIL ") + what + (detail == null ? "" : " - " + detail));
    }

    static int selfTest(StaticWorld w, File root) throws IOException {
        pass = 0; fail = 0;
        System.out.println("type table: " + w.typeSource);
        // synthetic: one wall quad, one floor quad
        Tile syn = tileOf("synthetic", new float[] {
                0, 0, 0, 0, 10, 0, 0, 0, 10,   0, 10, 0, 0, 10, 10, 0, 0, 10,       // wall x = 0
                2, 3, 0, 2, 3, 10, 12, 3, 0,   12, 3, 0, 2, 3, 10, 12, 3, 10 }, "synthetic");   // floor y = 3, wound up-facing
        float[] out = new float[5];
        check("synthetic: horizontal ray hits the x=0 wall at t=5", ray(syn, -5, 5, 5, 1, 0, 0, 100, -1, 1, out) >= 0 && Math.abs(out[0] - 5) < 1e-4 && out[1] == -1f, "t=" + out[0] + " n=" + out[1]);
        check("synthetic: from the other side too (normal faces the ray)", ray(syn, 1, 5, 5, -1, 0, 0, 100, -1, 1, out) >= 0 && Math.abs(out[0] - 1) < 1e-4 && out[1] == 1f, "t=" + out[0] + " n=" + out[1]);
        check("synthetic: walls-only filter ignores the floor", ray(syn, 5, 10, 5, 0, -1, 0, 100, -1, 0.7f, out) < 0, null);
        check("synthetic: floor-only probe finds the floor at y=3", ray(syn, 5, 10, 5, 0, -1, 0, 100, 0.6f, 1, out) >= 0 && Math.abs(out[0] - 7) < 1e-4, "t=" + out[0]);
        Tile room = tileOf("room", new float[] {
                2, 3, 0, 2, 3, 10, 12, 3, 0,   12, 3, 0, 2, 3, 10, 12, 3, 10,      // floor y = 3, up-facing
                2, 8, 0, 12, 8, 0, 2, 8, 10,   12, 8, 0, 12, 8, 10, 2, 8, 10 }, "room");   // ceiling y = 8, down-facing
        check("synthetic: a downward floor probe skips a down-facing ceiling (y=8) and finds the floor (y=3)", ray(room, 5, 10, 5, 0, -1, 0, 100, 0.6f, 1, out) >= 0 && Math.abs(out[0] - 7) < 1e-4, "t=" + out[0]);
        check("synthetic: without the floor filter the ceiling is the first face", ray(room, 5, 10, 5, 0, -1, 0, 100, -1, 1, out) >= 0 && Math.abs(out[0] - 2) < 1e-4, "t=" + out[0]);
        check("synthetic: a too-short segment misses", ray(syn, -5, 5, 5, 1, 0, 0, 4.9f, -1, 1, out) < 0, null);

        // BVH vs brute force on a real tile
        long t0 = System.currentTimeMillis();
        Tile v19 = w.tile("v19", 600000);
        long loadMs = System.currentTimeMillis() - t0;
        check("v19 loads", v19 != null, v19 == null ? null : String.format(Locale.ROOT, "%d objects, %d triangles, %d nodes, %.1f MB, %d ms (build %d ms)", v19.objects, v19.tris, v19.nodes, v19.bytes / 1048576.0, loadMs, v19.buildMs));
        if (v19 == null) return 1;
        Random rnd = new Random(42);
        int agree = 0, total = 400;
        for (int i = 0; i < total; i++) {
            float ox = 5300 + rnd.nextFloat() * 200, oz = -2650 + rnd.nextFloat() * 200, oy = 214 + rnd.nextFloat() * 25;
            double a = rnd.nextDouble() * Math.PI * 2, e = (rnd.nextDouble() - 0.5) * 0.6;
            float dx = (float) (Math.cos(a) * Math.cos(e)), dy = (float) Math.sin(e), dz = (float) (Math.sin(a) * Math.cos(e));
            int bt = ray(v19, ox, oy, oz, dx, dy, dz, 80, -1, 1, out);
            float bvhT = bt >= 0 ? out[0] : -1;
            float bruteT = brute(v19, ox, oy, oz, dx, dy, dz, 80);
            if (Math.abs(bvhT - bruteT) < 1e-3f) agree++;
        }
        check("v19: BVH first hit == brute force over every triangle (400 random rays, 80 m)", agree == total, agree + "/" + total);

        // the known walls of the starting city near [5384, 218, -2551]: every placed object whose mesh name says wall
        LevelObjects.Lvl lv = w.resolved(w.states.get("v19"));
        List<LevelObjects.Placed> walls = new ArrayList<LevelObjects.Placed>();
        for (LevelObjects.Placed p : lv.objects) {
            if (p.type == null || p.type.mesh == null || !w.collides(p.type)) continue;
            String m = p.type.mesh.toLowerCase(Locale.ROOT);
            if (m.contains("wall") && !m.contains("entrance") && !m.contains("door") && !m.contains("gate") && !m.startsWith("v19_") && Math.hypot(p.x - 5384, p.z + 2551) < 120) walls.add(p);
        }
        Collections.sort(walls, new java.util.Comparator<LevelObjects.Placed>() {
            public int compare(LevelObjects.Placed a, LevelObjects.Placed b) { return Double.compare(Math.hypot(a.x - 5384, a.z + 2551), Math.hypot(b.x - 5384, b.z + 2551)); }
        });
        int wallTests = 0, wallStops = 0;
        StringBuilder wd = new StringBuilder();
        for (LevelObjects.Placed p : walls) {
            if (wallTests >= 8) break;
            // the wall's thin horizontal axis from its rotation: local x and z extents of the definition box
            float[] bb = p.type.bb;
            if (bb == null) continue;
            float[] R = p.rotation();
            boolean thinX = (bb[3] - bb[0]) < (bb[5] - bb[2]);
            float lx = thinX ? 1 : 0, lz = thinX ? 0 : 1;
            float nx = R[0] * lx + R[2] * lz, nz = R[6] * lx + R[8] * lz;
            float hl = (float) Math.hypot(nx, nz);
            nx /= hl; nz /= hl;
            // centre of the definition box in world space, a third of the way up
            float cxl = (bb[0] + bb[3]) / 2, cyl = bb[1] + (bb[4] - bb[1]) * 0.35f, czl = (bb[2] + bb[5]) / 2;
            float cx = R[0] * cxl + R[1] * cyl + R[2] * czl + p.x, cy = R[3] * cxl + R[4] * cyl + R[5] * czl + p.y, cz = R[6] * cxl + R[7] * cyl + R[8] * czl + p.z;
            float sx = cx - nx * 15, sz = cz - nz * 15;
            Hit h = w.raycast(sx, cy, sz, nx, 0, nz, 30, -1, 1, 0);
            wallTests++;
            boolean stops = h != null && h.t < 15.5f + 3f;
            if (stops) wallStops++;
            wd.append(String.format(Locale.ROOT, "%n      %s at [%.1f,%.1f,%.1f] ry %.2f: ray from [%.1f,%.1f,%.1f] dir [%.2f,0,%.2f] -> %s", p.type.mesh, p.x, p.y, p.z, p.ry, sx, cy, sz, nx, nz, h));
        }
        check("v19 town walls: a 30 m ray through the middle of the wall stops at it (the arrow does not pass)", wallTests >= 3 && wallStops == wallTests, wallStops + "/" + wallTests + wd);

        // the keep wall named in the task area: human_keep_new_wall_03 at (5375.1, 220.2, -2587.7)
        Hit kh = w.raycast(5374, 224, -2560, 0, 0, -1, 60, -1, 1, 0);
        check("v19 keep: a ray south from the square at y=224 stops at the keep before 60 m", kh != null, String.valueOf(kh));

        // roof: a house of the starting city; surfaceBelow from 300 m
        TerrainHeight th = new TerrainHeight(root, true, 8);
        LevelObjects.Placed house = null;
        for (LevelObjects.Placed p : lv.objects) {
            if (p.type == null || p.type.mesh == null || !w.collides(p.type)) continue;
            String m = p.type.mesh.toLowerCase(Locale.ROOT);
            if (m.startsWith("human_house") && !m.contains("chimney") && !m.contains("door") && Math.hypot(p.x - 5384, p.z + 2551) < 150
                    && (house == null || Math.hypot(p.x - 5384, p.z + 2551) < Math.hypot(house.x - 5384, house.z + 2551))) house = p;
        }
        if (house != null) {
            float cx = (house.box[0] + house.box[3]) / 2, cz = (house.box[2] + house.box[5]) / 2;
            float roof = w.surfaceBelow(cx, cz, 300, -100, 0.3f, 0);
            Hit up = w.raycast(cx, 300, cz, 0, -1, 0, 400, -1, 1, 0);
            float ground = th.heightAt(cx, cz);
            check("v19 roof: highest static surface over " + house.type.mesh + " is well above the terrain", !Float.isNaN(roof) && roof > ground + 2.5f,
                    String.format(Locale.ROOT, "at (%.1f, %.1f): static %.2f, terrain %.2f, object box y %.1f..%.1f, first face from above %s", cx, cz, roof, ground, house.box[1], house.box[4], up));
        } else check("v19 roof: found a house near the city", false, null);

        // bridge: the nearest placed object whose mesh says bridge (any tile around the city), its deck above the ground
        String[] bridgeTiles = { "v19", "u19", "w19", "v18", "v20", "u18", "u20", "w18", "w20" };
        LevelObjects.Placed bridge = null;
        String bridgeTile = null;
        for (String tn : bridgeTiles) {
            Tiles.Level l = w.tiles.byName.get(tn);
            if (l == null) continue;
            LevelObjects.Lvl bl = w.resolved(w.states.get(tn));
            if (bl == null) continue;
            for (LevelObjects.Placed p : bl.objects) {
                if (p.type == null || p.type.mesh == null || !w.collides(p.type) || p.box == null) continue;
                if (!p.type.mesh.toLowerCase(Locale.ROOT).contains("bridge")) continue;
                if (bridge == null || Math.hypot(p.x - 5384, p.z + 2551) < Math.hypot(bridge.x - 5384, bridge.z + 2551)) { bridge = p; bridgeTile = tn; }
            }
            if (bridge != null) break;
        }
        if (bridge != null) {
            w.tile(bridgeTile, 600000);
            float cx = (bridge.box[0] + bridge.box[3]) / 2, cz = (bridge.box[2] + bridge.box[5]) / 2;
            float deck = w.surfaceBelow(cx, cz, bridge.box[4] + 1, bridge.box[1] - 1, 0.6f, 0);
            float ground = th.heightAt(cx, cz);
            check("bridge deck: walkable static surface on " + bridge.type.mesh + " (" + bridgeTile + ")", !Float.isNaN(deck),
                    String.format(Locale.ROOT, "at (%.1f, %.1f): deck %.2f, terrain %.2f, liquid %.2f, box y %.1f..%.1f", cx, cz, deck, ground, th.liquidAt(cx, cz), bridge.box[1], bridge.box[4]));
        } else System.out.println("INFO no bridge object within the 9 tiles around v19");

        // dungeon: a ray across a hall of s19_dungeon1 hits its walls, and its floors are found
        Tile dun = w.tile("s19_dungeon1", 600000);
        check("s19_dungeon1 loads", dun != null, dun == null ? null : dun.tris + " triangles, " + dun.objects + " objects");
        if (dun != null) {
            float f = w.surfaceBelow(2517.4f, -2637.1f, -1980f, -2010f, 0.6f, 0);
            check("s19_dungeon1 floor under (2517.4, -2637.1) = TerrainHeight -probelevel walkable -2000.001 (the ceiling at -1990.73 is not a floor)", Math.abs(f + 2000.001f) < 0.01f, "floor " + f);
        }

        // performance
        perf(w, v19, rnd);
        System.out.println(w.report());
        System.out.println(String.format(Locale.ROOT, "SELFTEST %d passed, %d failed", pass, fail));
        return fail;
    }

    static float brute(Tile t, float ox, float oy, float oz, float dx, float dy, float dz, float maxT) {
        Tile one = new Tile("brute");
        one.tv = t.tv; one.tobj = t.tobj; one.names = t.names;
        one.nb = new float[] { -1e9f, -1e9f, -1e9f, 1e9f, 1e9f, 1e9f };
        one.nc = new int[] { 0, t.tris };
        float[] out = new float[5];
        return ray(one, ox, oy, oz, dx, dy, dz, maxT, -1, 1, out) >= 0 ? out[0] : -1;
    }

    static void perf(StaticWorld w, Tile v19, Random rnd) {
        int n = 200000;
        float[] q = new float[7 * n];
        for (int i = 0; i < n; i++) {
            q[7 * i] = 5250 + rnd.nextFloat() * 300; q[7 * i + 2] = -2700 + rnd.nextFloat() * 300; q[7 * i + 1] = 215 + rnd.nextFloat() * 6;
            double a = rnd.nextDouble() * Math.PI * 2;
            q[7 * i + 3] = (float) Math.cos(a); q[7 * i + 4] = 0; q[7 * i + 5] = (float) Math.sin(a);
        }
        for (int len : new int[] { 2, 30, 150 }) {
            int hits = 0;
            for (int i = 0; i < 20000; i++) if (w.raycast(q[7 * i], q[7 * i + 1], q[7 * i + 2], q[7 * i + 3], 0, q[7 * i + 5], len, -1, 1, 0) != null) hits++;   // warm-up
            long t0 = System.nanoTime();
            hits = 0;
            for (int i = 0; i < n; i++) if (w.raycast(q[7 * i], q[7 * i + 1], q[7 * i + 2], q[7 * i + 3], 0, q[7 * i + 5], len, -1, 1, 0) != null) hits++;
            long ns = System.nanoTime() - t0;
            System.out.println(String.format(Locale.ROOT, "PERF raycast %3d m horizontal in the v19 town: %.2f us/query (%d queries, %.1f%% hit)", len, ns / 1000.0 / n, n, 100.0 * hits / n));
        }
        long t0 = System.nanoTime();
        int hits = 0;
        for (int i = 0; i < n; i++) if (!Float.isNaN(w.surfaceBelow(q[7 * i], q[7 * i + 2], q[7 * i + 1] + 0.6f, q[7 * i + 1] - 6f, 0.6f, 0))) hits++;
        long ns = System.nanoTime() - t0;
        System.out.println(String.format(Locale.ROOT, "PERF surfaceBelow (walker window y+0.6 .. y-6): %.2f us/query (%.1f%% found a static floor)", ns / 1000.0 / n, 100.0 * hits / n));
        t0 = System.nanoTime();
        hits = 0;
        for (int i = 0; i < n / 10; i++) if (!Float.isNaN(w.surfaceBelow(q[7 * i], q[7 * i + 2], 750, -250, 0.3f, 0))) hits++;
        ns = System.nanoTime() - t0;
        System.out.println(String.format(Locale.ROOT, "PERF surfaceBelow teleport probe (750 .. -250): %.2f us/query (%.1f%% found)", ns / 1000.0 / (n / 10), 100.0 * hits / (n / 10)));
    }
}
