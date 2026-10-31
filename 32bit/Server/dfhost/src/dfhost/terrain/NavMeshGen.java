package dfhost.terrain;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Offline navmesh generator: writes pathgraphs/nm_&lt;spawnpoint&gt; files in the shipped format from the static
 * ground ({@link TerrainHeight}), following the Java side of the original generator (rr = SFAINavMeshGenerator,
 * concrete class krr for spawnpoints) step by step, and replacing the native mesher (SFNavigationMeshCreator,
 * FUN_012c0f90 "createFromGrid") with a restricted quadtree triangulation of the same walkable grid.
 *
 * <ul>
 * <li>Grid (krr constructor): cell size MW, agent height MM and slope ratio Na per SFAINavMeshType (rr.a(type));
 *     radius = min(spawn radius, hpf.c(type)) rounded down to a multiple of 2*MW; origin MJ = round(x - R),
 *     MK = round(z - R); MZ = ceil(2R / MW) samples per side; sample (i, j) is at (MJ + i*MW, MK + j*MW).</li>
 * <li>Hits (rr.a(jjq), the physics containment answers): every solid / liquid surface under the sample, quantised to
 *     MW/3 above (y - R), kept inside the sphere of radius R around the spawnpoint (krr.a(x,y,z)). Up to
 *     {@link #LAYERS} surfaces per cell (cave floors under overhanging terrain).</li>
 * <li>Headroom (rr.mx): a liquid surface is never walkable; ground deeper than 0.35*MM under liquid is dropped (kept
 *     instead for WATER_DWELLER); a solid surface with less than MM clearance to the surface above is dropped.</li>
 * <li>Neighbours (rr.mF): cell n links to n-MZ, n-MZ+1, n+1 when |dh| / MW &lt;= Na.</li>
 * <li>Connectivity (rr.mG / rr.a(gms)): flood fill from the surface closest to the spawnpoint height in its cell; nodes
 *     not reached are removed, so the file is one connected component like every shipped mesh.</li>
 * <li>Mesher: the reached nodes are split into sheets (one surface per cell per sheet, as Recast layers); each sheet is
 *     a height field meshed with a restricted quadtree: blocks of up to 32 x 32 cells (the shipped meshes' longest
 *     edges are 32 cells = 9.6 m at MW 0.3) whose heights stay within {@link #tolerance} of the bilinear corner
 *     interpolation; neighbours differ by at most one level and every block is fanned from its centre with edge
 *     midpoints where the neighbour is finer, so the triangulation is conforming (every interior edge shared by exactly
 *     two triangles) and the adjacency table exact. Sheets share vertices where their surfaces meet (ramps).</li>
 * </ul>
 */
public final class NavMeshGen {
    /** rr.a(SFAINavMeshType): MM = agent height (headroom), MW = grid cell size, Na = max |dh|/MW between neighbours. */
    public static final class Params {
        public final String type; public final float agentHeight, cell, slope, maxRadius;
        Params(String t, float mm, float mw, float na, float maxR) { type = t; agentHeight = mm; cell = mw; slope = na; maxRadius = maxR; }
    }
    static final Map<String, Params> PARAMS = new HashMap<String, Params>();
    static {
        // hpf.c(type): radius cap 150 NORMAL/QUADRUPED_NORMAL, 250 BIG/QUADRUPED_BIG/WATER_DWELLER, 450 HUGE/QUADRUPED_HUGE,
        // 700 GIGANTIC/QUADRUPED_GIGANTIC, 2500 AIR/UNDERWATER/WATER_FLOATER
        PARAMS.put("NORMAL", new Params("NORMAL", 2.2f, 0.3f, 1.7f, 150f));
        PARAMS.put("QUADRUPED_NORMAL", new Params("QUADRUPED_NORMAL", 1.1f, 0.3f, 1.7f, 150f));
        PARAMS.put("BIG", new Params("BIG", 3.6f, 0.45f, 1.4f, 250f));
        PARAMS.put("QUADRUPED_BIG", new Params("QUADRUPED_BIG", 1.8f, 0.45f, 1.4f, 250f));
        PARAMS.put("WATER_DWELLER", new Params("WATER_DWELLER", 4.0f, 0.45f, 1.1f, 250f));
        PARAMS.put("WILDLIFE", new Params("WILDLIFE", 2.0f, 0.5f, 1.1f, 500f));
        PARAMS.put("HUGE", new Params("HUGE", 5.2f, 0.7f, 1.4f, 450f));
        PARAMS.put("QUADRUPED_HUGE", new Params("QUADRUPED_HUGE", 2.6f, 0.7f, 1.4f, 450f));
        PARAMS.put("WATER_FLOATER", new Params("WATER_FLOATER", 5.0f, 5.0f, 1.4f, 2500f));
        PARAMS.put("QUADRUPED_GIGANTIC", new Params("QUADRUPED_GIGANTIC", 9.0f, 1.5f, 1.4f, 700f));
        PARAMS.put("GIGANTIC", new Params("GIGANTIC", 8.0f, 1.0f, 1.1f, 700f));
        PARAMS.put("AIR", new Params("AIR", 1000f, 5.0f, 1.4f, 2500f));
        PARAMS.put("UNDERWATER", new Params("UNDERWATER", 36f, 5.0f, 1.4f, 2500f));
    }
    public static Params params(String type) { return PARAMS.get(type == null ? "NORMAL" : type.toUpperCase(Locale.ROOT)); }

    public static final class Result {
        public String name, type, reason;
        public File file, hmpFile;
        public float x, y, z, radius, groundY;
        /** [spawn census] closest walkable cell of a non-tiny component (NaN = none) and its distance / component size */
        public float relX = Float.NaN, relY = Float.NaN, relZ = Float.NaN, relDist = Float.NaN;
        public int relComp;
        /** [spawn census] reachOnly: reached floor cells, x, y, z triples */
        public float[] reach;
        public String relocation() {
            return Float.isNaN(relX) ? "relocate none" : String.format(Locale.ROOT, "relocate (%.2f, %.2f, %.2f) d=%.1f comp=%d", relX, relY, relZ, relDist, relComp);
        }
        public int gridSize, cellsSampled, cellsWalkable, nodesReached, sheets, tris, verts, nodes, components;
        public float tolerance;
        public long sampleMs, meshMs;
        public String leafHistogram = "";
        public String source = "terrain";
        public boolean ok() { return reason == null; }
        public String toString() {
            if (!ok()) return String.format(Locale.ROOT, "%-22s %-16s SKIPPED: %s [%s]", name, type, reason, relocation());
            return String.format(Locale.ROOT, "%-22s %-16s r=%-5.1f grid %4d^2 walkable %7d reached %7d sheets %d start y %.1f (spawn %.1f) -> tris %6d verts %6d nodes %6d tol %.2f comps %d leaves %s (%d + %d ms) [%s%s]",
                    name, type, radius, gridSize, cellsWalkable, nodesReached, sheets, groundY, y, tris, verts, nodes, tolerance, components, leafHistogram, sampleMs, meshMs, source, hmpFile == null ? "" : ", _hmp") + " [" + relocation() + "]";
        }
    }

    public final TerrainHeight terrain;
    public final File outDir;
    /** Height error allowed when merging cells into one block, metres (raised by 1.6 per retry while a mesh exceeds maxTris, up to maxTolerance). */
    public float tolerance = 0.5f;
    public float maxTolerance = 2.0f;
    public int maxTris = 24000;
    public int maxBlock = 32;
    /** Deviation from native: when the spawnpoint's own cell has no walkable surface, search this many cells around it. */
    public int startSearchCells = 8;
    /** Dungeons: spawnpoints were often placed inside the rock of a cave piece; search at least this far (m) for the start. */
    public float dungeonStartSearch = 6f;
    /** Surfaces kept per grid cell (cave floors under overhangs need more than one). */
    public static final int LAYERS = 4;
    /**
     * Deviation from native: blocks on the sphere rim may extend over cells the sphere test excluded when at least this
     * fraction of the block is inside (0 = cut the rim at cell size like the native grid, ~2 triangles per rim cell).
     */
    public float softRim = 0.5f;
    /** Debug: also write &lt;name&gt;.pgm (grey = reached, dark = soft rim, white = mesh vertex). */
    public boolean dumpGrid = false;

    /** [spawn census] &gt; 0: use this radius cap instead of the type's (DungeonFloors: one grid over a whole dungeon). */
    public float radiusCap = 0f;
    /** [spawn census] stop after the flood fill and return the reached cells (every reachStride-th cell) in Result.reach. */
    public boolean reachOnly = false;
    /**
     * [ai review 2026-10-23, notes/ai_review_2026-10-23.md] Deviation from rr.mF, off (0) by default (dungeon levels: -Dnavgen.dungeonStep=0.6
     * turns it on for them): two neighbouring cells also link when their height difference is at most this many metres,
     * whatever the cell size. The NORMAL type (0.3 m cells, slope 1.7) links at most 0.51 m per cell, so 0.5-0.6 m treads cannot
     * link while the server's walker climbs 0.6 m (Ground.STEP_UP). Measured on Ubelenfau it did NOT explain the 142-4,800 m2
     * islands (those are cliffs > 2.75 m and the mesher's sheets, notes/ai_review_2026-10-23.md 3.2), so it stays off. Steep faces
     * stay unwalkable (minNy still uses the type's slope); only the link between two walkable cells is relaxed.
     */
    public float stepHeight = 0f;
    public float dungeonStepHeight = Float.parseFloat(System.getProperty("navgen.dungeonStep", "0"));
    public int reachStride = 7;

    public NavMeshGen(TerrainHeight terrain, File outDir) { this.terrain = terrain; this.outDir = outDir; }

    // ------------------------------------------------------------------ generation

    public Result generate(Tiles.Spawnpoint sp) {
        Result r = new Result();
        r.name = sp.navMeshName; r.type = sp.navMeshType;
        r.x = sp.x; r.y = sp.y; r.z = sp.z;
        Params p = params(sp.navMeshType);
        if (p == null) { r.reason = "unknown navmesh type " + sp.navMeshType; return r; }
        Tiles.Level lv = terrain.tiles.byId.get(sp.levelId);
        TerrainTile fixed = null;
        if (lv != null && terrain.tiles.terrainFile(lv) == null) {
            // a dungeon level: the floors are placed objects (pass 2), the level is sampled on its own
            if (terrain.placed == null) { r.reason = "level " + lv.name + " has no terrain mesh (dungeon / interior)"; return r; }
            fixed = terrain.tile(lv);
            if (fixed == null) { r.reason = "level " + lv.name + " has no placed geometry: " + terrain.missingReason(lv); return r; }
            r.source = "placed " + fixed.placedObjects + " objects";
        } else {
            if (Float.isNaN(terrain.heightAt(sp.x, sp.z))) { r.reason = "no terrain under the spawnpoint"; return r; }
            if (terrain.placedEverywhere) r.source = "terrain+placed";
        }
        try {
            build(sp, p, r, fixed);
        } catch (IOException e) {
            r.reason = "io: " + e.getMessage();
        } catch (RuntimeException e) {
            StackTraceElement[] st = e.getStackTrace();
            r.reason = "error: " + e + (st.length > 0 ? " at " + st[0] + (st.length > 1 ? " / " + st[1] : "") : "");
        }
        return r;
    }

    /** Hit kinds of one sample column, top down (rr.mx sees every physics hit). */
    private static final byte WALK = 0, BLOCK = 1, LIQ = 2;

    /** [arena 2026-10-24] -blockers x,z,r;x,z,r: no walkable cell inside these circles. Vertical objects whose mesh has no
     *  bottom face (the arena's columns and cover posts) leave the floor under them walkable with a ceiling far above, so
     *  monsters ran into them; the arena mesh is generated with their footprints (+ the agent's radius) cut out. */
    static float[] blockers = new float[0];

    static boolean blocked(float x, float z) {
        for (int i = 0; i + 2 < blockers.length; i += 3) {
            float dx = x - blockers[i], dz = z - blockers[i + 1];
            if (dx * dx + dz * dz <= blockers[i + 2] * blockers[i + 2]) return true;
        }
        return false;
    }

    private void build(Tiles.Spawnpoint sp, Params p, Result r, TerrainTile fixed) throws IOException {
        long t0 = System.currentTimeMillis();
        final float mw = p.cell, mm = p.agentHeight, na = p.slope;
        final float stepH = fixed != null ? Math.max(stepHeight, dungeonStepHeight) : stepHeight;   // [ai review 2026-10-23]
        float radius = Math.min(sp.radius, radiusCap > 0f ? radiusCap : p.maxRadius);
        float f4 = mw * 4f / 2f;
        radius = (float) (Math.floor(radius / f4) * (double) f4);
        final int mj = Math.round(sp.x - radius), mk = Math.round(sp.z - radius);
        final int mz = (int) Math.ceil(radius * 2f / mw);
        r.radius = radius; r.gridSize = mz;
        if (mz < 4) { r.reason = "grid too small (" + mz + ")"; return; }
        final int ne = mz * mz, L = LAYERS;
        final float py = sp.y, base = py - radius, q = mw / 3f;
        final String type = p.type;
        final boolean deepWater = type.equals("WATER_DWELLER") || type.equals("UNDERWATER");   // rr.mx: ground under liquid kept when deep
        final boolean overWater = type.equals("WILDLIFE") || type.equals("AIR");                 // rr.mx: ground under liquid always dropped
        final boolean air = type.equals("AIR"), underwater = type.equals("UNDERWATER"), floater = type.equals("WATER_FLOATER");
        final boolean liquidWalkable = air || floater;                                           // rr.mx: AIR keeps liquid hits, WATER_FLOATER keeps only a liquid top
        final boolean heightMap = air || underwater;                                             // eal.a(cso): these two need nm_<name>_hmp (rr.mB)
        // a face steeper than the slope limit (|dh|/MW > Na between neighbours) can never carry a walkable cell
        final float minNy = (float) (1.0 / Math.sqrt(1.0 + na * na));

        // 1. hits per cell: up to L walkable surfaces (highest first), flagged inside / outside the sphere
        float[] hl = new float[ne * L];
        Arrays.fill(hl, Float.NaN);
        boolean[] inSphere = new boolean[ne * L];
        float[] sol = new float[24], all = new float[48], liq = new float[8], hits = new float[64];
        byte[] kind = new byte[64];
        boolean[] drop = new boolean[64];
        // rr.mB height map: highest in-sphere hit per cell (liquid excluded for UNDERWATER), MD = lowest liquid (UNDERWATER)
        float[] hmp = heightMap ? new float[ne] : null;
        if (hmp != null) Arrays.fill(hmp, -Float.MAX_VALUE);
        float md = Float.MAX_VALUE;
        int walkable = 0;
        for (int j = 0; j < mz; j++) {
            float z = mk + j * mw;
            TerrainTile tile = fixed;
            for (int i = 0; i < mz; i++) {
                float x = mj + i * mw;
                if (blocked(x, z)) continue;   // [arena 2026-10-24] -blockers: a pillar / post whose mesh has no bottom face
                if (fixed == null && (tile == null || !tile.level.contains(x, z))) tile = terrain.tileAt(x, z);
                if (tile == null) continue;
                int ns = tile.solidSurfaces(x, z, sol, minNy);
                int nl = tile.liquidSurfaces(x, z, liq);
                if (ns == 0 && !(liquidWalkable && nl > 0) && hmp == null) continue;
                int na2 = tile.allSurfaces(x, z, all);
                // merge every solid surface (walkable or blocking) with the liquid surfaces, top down
                int n = 0, a = 0, b = 0, w = 0;
                while ((a < na2 || b < nl) && n < hits.length) {
                    if (b >= nl || (a < na2 && all[a] >= liq[b])) {
                        float h = all[a++];
                        while (w < ns && sol[w] > h + 1e-3f) w++;
                        boolean isWalk = w < ns && Math.abs(sol[w] - h) <= 1e-3f;
                        hits[n] = h; kind[n++] = isWalk ? WALK : BLOCK;
                    } else { hits[n] = liq[b++]; kind[n++] = LIQ; }
                }
                float dx = x - sp.x, dz = z - sp.z;
                // rr.mx first pass: the reference is the previous hit, dropped or not (the rim outside the sphere, which
                // krr.a would not record, is classified the same way and only flagged, for the soft rim)
                Arrays.fill(drop, 0, n, false);
                int ref = -1;
                for (int k = 0; k < n; k++) {
                    float h = hits[k];
                    boolean in = (dx * dx + (h - py) * (h - py) + dz * dz) / (radius * radius) < 1f;
                    if (in && hmp != null && !(underwater && kind[k] == LIQ)) hmp[j * mz + i] = Math.max(hmp[j * mz + i], base + Math.round((h - base) / q) * q);
                    if (kind[k] == LIQ) {
                        if (in && underwater) md = Math.min(md, h);
                        if (floater) drop[k] = ref >= 0;                               // WATER_FLOATER: only a liquid top surface
                        else drop[k] = !air;                                           // AIR: a liquid surface is a walkable top
                        ref = k;
                        continue;
                    }
                    if (floater) { drop[k] = true; ref = k; continue; }
                    if (kind[k] == BLOCK) drop[k] = true;                              // steep face / ceiling / underside: never walkable, but a reference
                    if (ref >= 0) {
                        float gap = hits[ref] - h;
                        if (kind[ref] == LIQ) {
                            if (deepWater ? gap < mm * 0.35f : (overWater || gap >= mm * 0.35f)) drop[k] = true;
                        } else if (gap <= mm) drop[k] = true;
                    }
                    ref = k;
                }
                // rr.mx second pass: among the survivors, a layer closer than MM under the one above goes too
                int prev = -1;
                for (int k = 0; k < n; k++) {
                    if (drop[k]) continue;
                    if (prev >= 0 && hits[prev] - hits[k] <= mm) { drop[k] = true; continue; }
                    prev = k;
                }
                int kept = 0;
                boolean any = false;
                for (int k = 0; k < n && kept < L; k++) {
                    if (drop[k]) continue;
                    float h = hits[k];
                    boolean in = (dx * dx + (h - py) * (h - py) + dz * dz) / (radius * radius) < 1f;
                    hl[(j * mz + i) * L + kept] = base + Math.round((h - base) / q) * q;
                    inSphere[(j * mz + i) * L + kept] = in;
                    if (in) any = true;
                    kept++;
                }
                if (any) walkable++;
            }
        }
        r.cellsSampled = ne; r.cellsWalkable = walkable;
        r.sampleMs = System.currentTimeMillis() - t0;
        if (walkable == 0) { r.reason = "no walkable surface inside the radius"; return; }
        if (hmp != null) {
            r.hmpFile = new File(outDir, sp.navMeshName + "_hmp");
            writeHeightMap(r.hmpFile, mj, mk, mz, mw, md, hmp);
        }

        // 2. links (rr.mF): node (cell n, layer l) -> layer of n-mz, n-mz+1, n+1 with |dh|/mw <= na (closest), else -1
        byte[] link = new byte[ne * L * 3];
        Arrays.fill(link, (byte) -1);
        for (int n = 0; n < ne; n++) {
            for (int l = 0; l < L; l++) {
                float hy = hl[n * L + l];
                if (Float.isNaN(hy) || !inSphere[n * L + l]) continue;
                for (int d = 0; d < 3; d++) {
                    int m = d == 0 ? n - mz : d == 1 ? n - mz + 1 : n + 1;
                    if (m < 0 || m >= ne) continue;
                    if (d >= 1 && (n + 1) % mz == 0) continue;            // last column has no +x neighbour
                    int best = -1; float bestD = Float.MAX_VALUE;
                    for (int l2 = 0; l2 < L; l2++) {
                        float hm = hl[m * L + l2];
                        if (Float.isNaN(hm) || !inSphere[m * L + l2]) continue;
                        float dd = Math.abs(hy - hm);
                        if ((dd / mw <= na || dd <= stepH) && dd < bestD) { bestD = dd; best = l2; }
                    }
                    link[(n * L + l) * 3 + d] = (byte) best;
                }
            }
        }

        // 3. start node (rr.mG: the surface closest to the spawnpoint height in its cell) and flood fill (rr.a(gms))
        int si = Math.max(0, Math.min(mz - 1, Math.round((sp.x - mj) / mw)));
        int sj = Math.max(0, Math.min(mz - 1, Math.round((sp.z - mk) / mw)));
        int start = -1;
        int searchCells = fixed != null ? Math.max(startSearchCells, (int) Math.ceil(dungeonStartSearch / mw)) : startSearchCells;
        // candidates ring by ring (closest cells first), closest height first within a ring - rr.mG takes the first ring only
        List<int[]> cands = new ArrayList<int[]>();   // {node, ring, |dy| * 1000}
        for (int ring = 0; ring <= searchCells; ring++) {
            for (int dj = -ring; dj <= ring; dj++) for (int di = -ring; di <= ring; di++) {
                if (Math.max(Math.abs(di), Math.abs(dj)) != ring) continue;
                int i = si + di, j = sj + dj;
                if (i < 0 || j < 0 || i >= mz || j >= mz) continue;
                int n = j * mz + i;
                for (int l = 0; l < L; l++) {
                    float hy = hl[n * L + l];
                    if (Float.isNaN(hy) || !inSphere[n * L + l]) continue;
                    cands.add(new int[] { n * L + l, ring, (int) (Math.abs(hy - py) * 1000) });
                }
            }
            if (!cands.isEmpty() && ring >= startSearchCells) break;   // beyond the native-like search only when nothing was found yet
        }
        java.util.Collections.sort(cands, new java.util.Comparator<int[]>() {
            public int compare(int[] a, int[] b) { return a[1] != b[1] ? a[1] - b[1] : a[2] - b[2]; }
        });
        int[] comp = new int[ne * L];
        List<Integer> sizes = new ArrayList<Integer>();
        int minComp;
        {
            // deviation: a start on a prop top / isolated ledge would give a mesh of a few triangles (verify: "no spawn
            // positions"); label the components once and take the first candidate whose component is not tiny
            Arrays.fill(comp, -1);
            int[] st = new int[ne * L];
            int total = 0;
            for (int seed = 0; seed < ne * L; seed++) {
                if (comp[seed] >= 0 || Float.isNaN(hl[seed]) || !inSphere[seed]) continue;
                int c = sizes.size(), spp = 0, cnt = 0;
                comp[seed] = c; st[spp++] = seed;
                while (spp > 0) {
                    int cur = st[--spp]; cnt++;
                    int n = cur / L, lcur = cur % L;
                    for (int d = 0; d < 3; d++) {
                        int l2 = link[cur * 3 + d];
                        if (l2 < 0) continue;
                        int m = d == 0 ? n - mz : d == 1 ? n - mz + 1 : n + 1;
                        int node = m * L + l2;
                        if (comp[node] < 0) { comp[node] = c; st[spp++] = node; }
                    }
                    for (int d = 0; d < 3; d++) {
                        int m = d == 0 ? n + mz : d == 1 ? n + mz - 1 : n - 1;
                        if (m < 0 || m >= ne) continue;
                        if (d >= 1 && (m + 1) % mz == 0) continue;
                        for (int l2 = 0; l2 < L; l2++) {
                            int node = m * L + l2;
                            if (link[node * 3 + d] == lcur && comp[node] < 0) { comp[node] = c; st[spp++] = node; }
                        }
                    }
                }
                sizes.add(cnt); total += cnt;
            }
            minComp = Math.max(60, total / 100);
        }
        // [spawn census 2026-10-23] relocation proposal: the walkable cell of a non-tiny component closest (3D) to the
        // spawnpoint - reported for every spawnpoint, used by -relocate (notes/spawn_census.md)
        {
            float bestD = Float.MAX_VALUE; int bestN = -1;
            for (int nd = 0; nd < ne * L; nd++) {
                if (comp[nd] < 0 || sizes.get(comp[nd]) < minComp) continue;
                int n = nd / L;
                float cx = mj + (n % mz) * mw, cz = mk + (n / mz) * mw, cy = hl[nd];
                float dd = (cx - sp.x) * (cx - sp.x) + (cy - py) * (cy - py) + (cz - sp.z) * (cz - sp.z);
                if (dd < bestD) { bestD = dd; bestN = nd; }
            }
            if (bestN >= 0) {
                int n = bestN / L;
                r.relX = mj + (n % mz) * mw; r.relY = hl[bestN]; r.relZ = mk + (n / mz) * mw;
                r.relDist = (float) Math.sqrt(bestD); r.relComp = sizes.get(comp[bestN]);
            }
        }
        if (!cands.isEmpty()) {
            int bestCand = -1, bestSize = -1;
            for (int[] c : cands) {
                int size = sizes.get(comp[c[0]]);
                if (size >= minComp) { start = c[0]; break; }
                if (size > bestSize) { bestSize = size; bestCand = c[0]; }
            }
            if (start < 0) start = bestCand;
        }
        if (start < 0) {
            // how far is the closest walkable cell at all (for the report)
            float best = Float.MAX_VALUE;
            for (int n = 0; n < ne; n++) for (int l = 0; l < L; l++) {
                if (Float.isNaN(hl[n * L + l]) || !inSphere[n * L + l]) continue;
                float ddx = (n % mz) - si, ddz = (n / mz) - sj;
                best = Math.min(best, (float) Math.sqrt(ddx * ddx + ddz * ddz) * mw);
            }
            r.reason = String.format(Locale.ROOT, "spawnpoint cell has no walkable surface within %d cells (%.1f m); closest walkable cell %.1f m away", searchCells, searchCells * mw, best);
            return;
        }
        r.groundY = hl[start];
        boolean[] reached = new boolean[ne * L];
        int[] stack = new int[ne * L];
        int[] order = new int[ne * L];
        int sp2 = 0, nReached = 0;
        reached[start] = true; stack[sp2++] = start;
        while (sp2 > 0) {
            int cur = stack[--sp2];
            order[nReached++] = cur;
            int n = cur / L, lcur = cur % L;
            for (int d = 0; d < 3; d++) {                        // forward
                int l2 = link[cur * 3 + d];
                if (l2 < 0) continue;
                int m = d == 0 ? n - mz : d == 1 ? n - mz + 1 : n + 1;
                int node = m * L + l2;
                if (!reached[node]) { reached[node] = true; stack[sp2++] = node; }
            }
            for (int d = 0; d < 3; d++) {                        // backward: nodes whose link d points at cur
                int m = d == 0 ? n + mz : d == 1 ? n + mz - 1 : n - 1;
                if (m < 0 || m >= ne) continue;
                if (d >= 1 && (m + 1) % mz == 0) continue;
                for (int l2 = 0; l2 < L; l2++) {
                    int node = m * L + l2;
                    if (link[node * 3 + d] == lcur && !reached[node]) { reached[node] = true; stack[sp2++] = node; }
                }
            }
        }
        r.nodesReached = nReached;
        if (Boolean.getBoolean("navgen.diag")) {   // [ai review 2026-10-23] TEST ONLY: why the flood stopped (4-neighbours of reached nodes)
            int hole = 0, outSph = 0, steep = 0, linked = 0; int[] hist = new int[12];
            StringBuilder ex = new StringBuilder();
            for (int k = 0; k < nReached; k++) {
                int cur = order[k], n = cur / L; float hy = hl[cur];
                int i = n % mz, j = n / mz;
                for (int d = 0; d < 4; d++) {
                    int ii = i + (d == 0 ? 1 : d == 1 ? -1 : 0), jj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if (ii < 0 || jj < 0 || ii >= mz || jj >= mz) continue;
                    int m = jj * mz + ii; boolean any = false, anyIn = false, rch = false; float best = Float.MAX_VALUE;
                    for (int l2 = 0; l2 < L; l2++) {
                        float hm = hl[m * L + l2]; if (Float.isNaN(hm)) continue;
                        any = true; if (inSphere[m * L + l2]) anyIn = true; if (reached[m * L + l2]) rch = true;
                        best = Math.min(best, Math.abs(hm - hy));
                    }
                    if (rch) { linked++; continue; }
                    if (!any) hole++; else if (!anyIn) outSph++; else { steep++; hist[Math.min(11, (int) (best / 0.25f))]++;
                        if (ex.length() < 600 && best < 1.0f) ex.append(String.format(Locale.ROOT, " (%.2f,%.2f,%.2f d%.2f)", mj + i * mw, hy, mk + j * mw, best)); }
                }
            }
            System.out.println("navgen diag " + sp.navMeshName + ": boundary edges to holes " + hole + ", outside sphere " + outSph + ", unlinked surfaces " + steep
                    + " (|dh| per 0.25 m " + Arrays.toString(hist) + ")" + ex);
        }
        if (reachOnly) {
            // [spawn census] reached floor cells on a coarse grid: x, y, z per cell kept
            float[] out = new float[nReached * 3];
            int k = 0;
            for (int o = 0; o < nReached; o++) {
                int nd = order[o], n = nd / L, ci = n % mz, cj = n / mz;
                if (ci % reachStride != 0 || cj % reachStride != 0) continue;
                out[k++] = mj + ci * mw; out[k++] = hl[nd]; out[k++] = mk + cj * mw;
            }
            r.reach = Arrays.copyOf(out, k);
            return;
        }

        // 4. sheets: reached nodes split so that a sheet has at most one node per cell (BFS over the links, one sheet at
        //    a time, in flood-fill order so the start node's sheet comes first)
        int[] sheetOf = new int[ne * L];
        Arrays.fill(sheetOf, -1);
        int nSheets = 0;
        int[] cellNode = new int[ne];       // per sheet pass: node of this sheet in the cell, -1
        Arrays.fill(cellNode, -1);
        List<int[]> sheetNodes = new ArrayList<int[]>();
        for (int o = 0; o < nReached; o++) {
            int seed = order[o];
            if (sheetOf[seed] >= 0) continue;
            int s = nSheets++;
            List<Integer> members = new ArrayList<Integer>();
            sp2 = 0; stack[sp2++] = seed; sheetOf[seed] = s; cellNode[seed / L] = seed;
            while (sp2 > 0) {
                int cur = stack[--sp2];
                members.add(cur);
                int n = cur / L, lcur = cur % L;
                for (int d = 0; d < 3; d++) {
                    int l2 = link[cur * 3 + d];
                    if (l2 < 0) continue;
                    int m = d == 0 ? n - mz : d == 1 ? n - mz + 1 : n + 1;
                    int node = m * L + l2;
                    if (sheetOf[node] < 0 && cellNode[m] < 0) { sheetOf[node] = s; cellNode[m] = node; stack[sp2++] = node; }
                }
                for (int d = 0; d < 3; d++) {
                    int m = d == 0 ? n + mz : d == 1 ? n + mz - 1 : n - 1;
                    if (m < 0 || m >= ne) continue;
                    if (d >= 1 && (m + 1) % mz == 0) continue;
                    for (int l2 = 0; l2 < L; l2++) {
                        int node = m * L + l2;
                        if (link[node * 3 + d] == lcur && sheetOf[node] < 0 && cellNode[m] < 0) { sheetOf[node] = s; cellNode[m] = node; stack[sp2++] = node; }
                    }
                }
            }
            int[] arr = new int[members.size()];
            for (int k = 0; k < arr.length; k++) { arr[k] = members.get(k); cellNode[arr[k] / L] = -1; }
            sheetNodes.add(arr);
        }
        r.sheets = nSheets;
        link = null; reached = null; stack = null; order = null;

        // 5. mesh every sheet (height field = its nodes + the fringe of other sheets' nodes next to them + the soft
        //    rim), with growing tolerance until the triangle budget holds
        long t1 = System.currentTimeMillis();
        float tol = tolerance;
        VertexPool pool = null;
        int[] softClaim = new int[ne];
        float[] hs = new float[ne];
        int[] nodeOf = new int[ne];
        int[] owner = new int[ne];
        boolean[] softS = new boolean[ne];
        int[] leafHist = new int[8];
        for (int attempt = 0; attempt < 10; attempt++) {
            pool = new VertexPool(mz, mw, mj, mk, hl);
            Arrays.fill(softClaim, -1);
            Arrays.fill(leafHist, 0);
            for (int s = 0; s < nSheets; s++) {
                Arrays.fill(hs, Float.NaN); Arrays.fill(nodeOf, -1); Arrays.fill(owner, -1); Arrays.fill(softS, false);
                int[] nodes = sheetNodes.get(s);
                for (int node : nodes) { int n = node / L; hs[n] = hl[node]; nodeOf[n] = node; owner[n] = s; }
                for (int node : nodes) {
                    int n = node / L, i = n % mz, j = n / mz;
                    float hy = hl[node];
                    for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                        int ii = i + di, jj = j + dj;
                        if ((di == 0 && dj == 0) || ii < 0 || jj < 0 || ii >= mz || jj >= mz) continue;
                        int m = jj * mz + ii;
                        if (nodeOf[m] >= 0) continue;
                        int bestNode = -1; float bestD = Float.MAX_VALUE;
                        for (int l2 = 0; l2 < L; l2++) {
                            int nb = m * L + l2;
                            int so = sheetOf[nb];
                            if (so < 0 || so == s) continue;
                            float dd = Math.abs(hl[nb] - hy);
                            if ((dd / mw <= na || dd <= stepH) && dd < bestD) { bestD = dd; bestNode = nb; }
                        }
                        if (bestNode >= 0) { hs[m] = hl[bestNode]; nodeOf[m] = bestNode; owner[m] = sheetOf[bestNode]; }
                    }
                }
                if (softRim > 0) {
                    for (int pass = 0; pass < maxBlock + 2; pass++) {
                        int grown = 0;
                        for (int n = 0; n < ne; n++) {
                            if (nodeOf[n] >= 0 || (softClaim[n] >= 0 && softClaim[n] != s)) continue;
                            int i = n % mz, j = n / mz;
                            for (int l = 0; l < L; l++) {
                                float hy = hl[n * L + l];
                                if (Float.isNaN(hy) || inSphere[n * L + l]) continue;
                                boolean nb = false;
                                for (int d = 0; d < 4 && !nb; d++) {
                                    int ii = i + (d == 0 ? 1 : d == 1 ? -1 : 0), jj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                                    if (ii < 0 || jj < 0 || ii >= mz || jj >= mz) continue;
                                    int m = jj * mz + ii;
                                    if (!Float.isNaN(hs[m]) && owner[m] == s && (Math.abs(hs[m] - hy) / mw <= na || Math.abs(hs[m] - hy) <= stepH)) nb = true;
                                }
                                if (nb) { hs[n] = hy; nodeOf[n] = n * L + l; owner[n] = s; softS[n] = true; softClaim[n] = s; grown++; break; }
                            }
                        }
                        if (grown == 0) break;
                    }
                }
                Mesher m = new Mesher(hs, nodeOf, owner, softS, s, mz, mw, na, tol, maxBlock, softRim, pool, stepH);
                m.run(leafHist);
            }
            if (pool.triCount() <= maxTris || tol * 1.6f > maxTolerance) break;
            tol *= 1.6f;
        }
        r.tolerance = tol;
        StringBuilder lh = new StringBuilder("[");
        for (int k = 0; k < leafHist.length; k++) if (leafHist[k] > 0) lh.append(lh.length() > 1 ? " " : "").append(1 << k).append(':').append(leafHist[k]);
        r.leafHistogram = lh.append(']').toString();
        if (pool.triCount() == 0) { r.reason = "no walkable cells after connectivity"; return; }
        NmFile nm = NmFile.build(pool.vertices(), pool.indices());
        // keep the one edge-connected component that holds the start node (every shipped mesh is a single component);
        // the start sample is usually inside a merged block, so look the triangle up by position and height
        int startTri = nm.triangleAt(mj + ((start / L) % mz) * mw, mk + ((start / L) / mz) * mw, hl[start]);
        int[] ncomp = new int[1];
        nm = nm.component(startTri, ncomp);
        r.components = ncomp[0];
        if (dumpGrid) dumpPgm(new File(outDir, sp.navMeshName + ".pgm"), sheetOf, softClaim, mz, nm, mj, mk, mw);
        r.tris = nm.triCount(); r.verts = nm.vertCount(); r.nodes = nm.nodeCount();
        r.file = new File(outDir, sp.navMeshName);
        nm.write(r.file);
        r.meshMs = System.currentTimeMillis() - t1;
    }

    /**
     * rr.mB: pathgraphs/&lt;FileName&gt;_hmp, read by eqw (java.io.DataOutputStream, i.e. big endian): int MJ, MK, Ne, MZ,
     * float MW, MD, MP, MO, then Ne int16: (h - MP) * (65534 / (MO - MP)) - 32767, Short.MIN_VALUE where no hit.
     * eqw.aL() reads a cell back as (s + 32767) * ((MO - MP) / 65534) + MP, so the resolution is (MO - MP) / 65534.
     * MD is the lowest liquid surface (UNDERWATER), Float.MAX_VALUE otherwise; eqw.aHr() returns it.
     */
    static void writeHeightMap(File f, int mj, int mk, int mz, float mw, float md, float[] hmp) throws IOException {
        float mp = Float.MAX_VALUE, mo = -Float.MAX_VALUE;
        for (float h : hmp) if (h != -Float.MAX_VALUE) { mp = Math.min(mp, h); mo = Math.max(mo, h); }
        if (mp == Float.MAX_VALUE) { mp = 0; mo = 1; }
        if (mo - mp < 1e-3f) mo = mp + 1e-3f;
        java.io.DataOutputStream out = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(f)));
        try {
            out.writeInt(mj); out.writeInt(mk); out.writeInt(hmp.length); out.writeInt(mz);
            out.writeFloat(mw); out.writeFloat(md); out.writeFloat(mp); out.writeFloat(mo);
            float scale = 65534f / (mo - mp);
            for (float h : hmp) out.writeShort(h == -Float.MAX_VALUE ? Short.MIN_VALUE : (short) ((h - mp) * scale - 32767f));
        } finally { out.close(); }
    }

    /** eqw reader for the verification: returns {MJ, MK, Ne, MZ, MW, MD, MP, MO} and the heights (NaN where none) in out[0]. */
    static float[] readHeightMap(File f, float[][] out) throws IOException {
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(f)));
        try {
            int mj = in.readInt(), mk = in.readInt(), ne = in.readInt(), mz = in.readInt();
            float mw = in.readFloat(), md = in.readFloat(), mp = in.readFloat(), mo = in.readFloat();
            if (ne != mz * mz || ne < 0) throw new IOException("Ne " + ne + " != MZ^2 " + mz);
            float[] h = new float[ne];
            for (int i = 0; i < ne; i++) {
                short s = in.readShort();
                h[i] = s == Short.MIN_VALUE ? Float.NaN : (s + 32767f) * ((mo - mp) / 65534f) + mp;
            }
            if (in.read() >= 0) throw new IOException("trailing bytes");
            if (out != null) out[0] = h;
            return new float[] { mj, mk, ne, mz, mw, md, mp, mo };
        } finally { in.close(); }
    }

    static void dumpPgm(File f, int[] sheetOf, int[] softClaim, int mz, NmFile nm, int mj, int mk, float mw) throws IOException {
        byte[] img = new byte[mz * mz];
        for (int n = 0; n < mz * mz; n++) {
            int v = softClaim[n] >= 0 ? 48 : 0;
            for (int l = 0; l < LAYERS; l++) if (sheetOf[n * LAYERS + l] >= 0) v = Math.max(v, 96 + 40 * Math.min(3, sheetOf[n * LAYERS + l]));
            img[n] = (byte) v;
        }
        for (int i = 0; i < nm.v.length; i += 3) {
            int ci = Math.round((nm.v[i] - mj) / mw), cj = Math.round((nm.v[i + 2] - mk) / mw);
            if (ci >= 0 && cj >= 0 && ci < mz && cj < mz) img[cj * mz + ci] = (byte) 255;
        }
        java.io.OutputStream out = new java.io.FileOutputStream(f);
        try { out.write(("P5\n" + mz + " " + mz + "\n255\n").getBytes("US-ASCII")); out.write(img); } finally { out.close(); }
    }

    /** Vertices keyed by grid node (cell * LAYERS + layer) so that sheets share them, and the triangle list. */
    static final class VertexPool {
        final int mz; final float mw; final int mj, mk; final float[] hl;
        final Map<Integer, Integer> vid = new HashMap<Integer, Integer>();
        final List<Integer> nodes = new ArrayList<Integer>();
        final List<Integer> tri = new ArrayList<Integer>();
        VertexPool(int mz, float mw, int mj, int mk, float[] hl) { this.mz = mz; this.mw = mw; this.mj = mj; this.mk = mk; this.hl = hl; }
        int vertex(int node) {
            Integer id = vid.get(node);
            if (id != null) return id;
            vid.put(node, nodes.size());
            nodes.add(node);
            return nodes.size() - 1;
        }
        int triCount() { return tri.size() / 3; }
        float[] vertices() {
            float[] v = new float[3 * nodes.size()];
            for (int k = 0; k < nodes.size(); k++) {
                int node = nodes.get(k), s = node / LAYERS;
                v[3 * k] = mj + (s % mz) * mw;
                v[3 * k + 1] = hl[node];
                v[3 * k + 2] = mk + (s / mz) * mw;
            }
            return v;
        }
        int[] indices() {
            int[] idx = new int[tri.size()];
            for (int k = 0; k < idx.length; k++) idx[k] = tri.get(k);
            return idx;
        }
    }

    // ------------------------------------------------------------------ restricted quadtree mesher (one sheet)

    static final class Mesher {
        final float[] hf; final int[] nodeOf, owner; final boolean[] soft; final int sheet;
        final int mz, cells, P; final float mw, na, tol; final int maxBlock; final float softRim;
        final float stepH;   // [ai review 2026-10-23] see NavMeshGen.stepHeight
        final VertexPool pool;
        final byte[] ok;        // cell (i, j): 1 = walkable, 2 = soft (rim), 3 = owned by another sheet, 0 = none; P x P
        final int[] sat;        // summed area of ok == 1
        final int[] satSoft;    // summed area of ok == 1 or 2
        int[] leafSize;         // per cell: size of the leaf covering it (1 for foreign cells), 0 = none
        final List<int[]> leaves = new ArrayList<int[]>();   // {i0, j0, k, alive}

        Mesher(float[] hf, int[] nodeOf, int[] owner, boolean[] soft, int sheet, int mz, float mw, float na, float tol, int maxBlock, float softRim, VertexPool pool, float stepH) {
            this.stepH = stepH;
            this.hf = hf; this.nodeOf = nodeOf; this.owner = owner; this.soft = soft; this.sheet = sheet;
            this.mz = mz; this.mw = mw; this.na = na; this.tol = tol; this.maxBlock = maxBlock; this.softRim = softRim; this.pool = pool;
            cells = mz - 1;
            int p = 1; while (p < cells) p <<= 1;
            P = p;
            ok = new byte[P * P];
            int[] ss = new int[4];
            for (int j = 0; j < cells; j++) for (int i = 0; i < cells; i++) {
                int s0 = j * mz + i, s1 = s0 + 1, s2 = s0 + mz, s3 = s2 + 1;
                float a = hf[s0], b = hf[s1], c = hf[s2], d = hf[s3];
                if (Float.isNaN(a) || Float.isNaN(b) || Float.isNaN(c) || Float.isNaN(d)) continue;
                // rr.mF slope test on the quad edges and the diagonal (c -> b: the Java cell's neighbour 1)
                if (!(step(a, b) && step(c, d) && step(a, c) && step(b, d) && step(c, b))) continue;
                // the quad belongs to the lowest sheet among its true (non-soft) corners
                ss[0] = s0; ss[1] = s1; ss[2] = s2; ss[3] = s3;
                int min = Integer.MAX_VALUE, nTrue = 0;
                boolean anySoft = false;
                for (int k = 0; k < 4; k++) {
                    if (soft[ss[k]]) anySoft = true;
                    else { min = Math.min(min, owner[ss[k]]); nTrue++; }
                }
                if (nTrue > 0 && min != sheet) { ok[j * P + i] = 3; continue; }
                ok[j * P + i] = (byte) (anySoft ? 2 : 1);
            }
            sat = new int[(P + 1) * (P + 1)];
            satSoft = new int[(P + 1) * (P + 1)];
            for (int j = 0; j < P; j++) for (int i = 0; i < P; i++) {
                int o = ok[j * P + i];
                sat[(j + 1) * (P + 1) + i + 1] = (o == 1 ? 1 : 0) + sat[j * (P + 1) + i + 1] + sat[(j + 1) * (P + 1) + i] - sat[j * (P + 1) + i];
                satSoft[(j + 1) * (P + 1) + i + 1] = (o == 1 || o == 2 ? 1 : 0) + satSoft[j * (P + 1) + i + 1] + satSoft[(j + 1) * (P + 1) + i] - satSoft[j * (P + 1) + i];
            }
        }

        private boolean step(float a, float b) { float d = Math.abs(a - b); return d / mw <= na || d <= stepH; }

        int solidCount(int i0, int j0, int k) { return area(sat, i0, j0, k); }
        int anyCount(int i0, int j0, int k) { return area(satSoft, i0, j0, k); }
        private int area(int[] s, int i0, int j0, int k) {
            int i1 = Math.min(P, i0 + k), j1 = Math.min(P, j0 + k);
            return s[j1 * (P + 1) + i1] - s[j0 * (P + 1) + i1] - s[j1 * (P + 1) + i0] + s[j0 * (P + 1) + i0];
        }

        float sample(int i, int j) { return hf[j * mz + i]; }

        /** Max |h - bilinear(corners)| over the block's samples (early exit above tol). */
        float planarError(int i0, int j0, int k) {
            float a = sample(i0, j0), b = sample(i0 + k, j0), c = sample(i0, j0 + k), d = sample(i0 + k, j0 + k);
            float worst = 0;
            for (int j = 0; j <= k; j++) {
                float fj = j / (float) k;
                for (int i = 0; i <= k; i++) {
                    float fi = i / (float) k;
                    float e = (a * (1 - fi) + b * fi) * (1 - fj) + (c * (1 - fi) + d * fi) * fj;
                    float dd = Math.abs(sample(i0 + i, j0 + j) - e);
                    if (dd > worst) { worst = dd; if (worst > tol) return worst; }
                }
            }
            return worst;
        }

        void run(int[] leafHist) {
            leafSize = new int[P * P];
            for (int c = 0; c < P * P; c++) if (ok[c] == 3) leafSize[c] = 1;   // foreign quads behave like unit leaves
            split(0, 0, P);
            balance();
            for (int[] L : leaves) if (L[3] == 1) {
                triangulate(L[0], L[1], L[2]);
                int lg = 31 - Integer.numberOfLeadingZeros(L[2]);
                if (lg < leafHist.length) leafHist[lg]++;
            }
        }

        private void split(int i0, int j0, int k) {
            if (i0 >= cells || j0 >= cells) return;
            int sc = solidCount(i0, j0, k);
            if (sc == 0) return;
            int ac = anyCount(i0, j0, k);
            boolean full = sc == k * k || (ac == k * k && sc >= softRim * k * k);
            if (full && k <= maxBlock && (k == 1 || planarError(i0, j0, k) <= tol)) { addLeaf(i0, j0, k); return; }
            if (k == 1) return;
            int h = k / 2;
            split(i0, j0, h); split(i0 + h, j0, h); split(i0, j0 + h, h); split(i0 + h, j0 + h, h);
        }

        private void addLeaf(int i0, int j0, int k) {
            leaves.add(new int[] { i0, j0, k, 1 });
            for (int j = j0; j < j0 + k; j++) for (int i = i0; i < i0 + k; i++) leafSize[j * P + i] = k;
        }

        /** Any leaf (or foreign quad) adjacent to side s of the block smaller than limit? Sides: 0 = -z, 1 = +x, 2 = +z, 3 = -x. */
        private boolean finerNeighbour(int i0, int j0, int k, int s, int limit) {
            for (int t = 0; t < k; t++) {
                int i, j;
                switch (s) {
                    case 0: i = i0 + t; j = j0 - 1; break;
                    case 1: i = i0 + k; j = j0 + t; break;
                    case 2: i = i0 + t; j = j0 + k; break;
                    default: i = i0 - 1; j = j0 + t; break;
                }
                if (i < 0 || j < 0 || i >= P || j >= P) continue;
                int ls = leafSize[j * P + i];
                if (ls > 0 && ls < limit) return true;
            }
            return false;
        }

        private void balance() {
            boolean changed = true;
            while (changed) {
                changed = false;
                int n = leaves.size();
                for (int x = 0; x < n; x++) {
                    int[] L = leaves.get(x);
                    if (L[3] == 0 || L[2] < 2) continue;
                    int k = L[2];
                    boolean need = false;
                    for (int s = 0; s < 4 && !need; s++) need = finerNeighbour(L[0], L[1], k, s, k / 2);
                    if (!need) continue;
                    L[3] = 0;
                    int h = k / 2;
                    addLeaf(L[0], L[1], h); addLeaf(L[0] + h, L[1], h); addLeaf(L[0], L[1] + h, h); addLeaf(L[0] + h, L[1] + h, h);
                    changed = true;
                }
            }
        }

        private int vertex(int i, int j) { return pool.vertex(nodeOf[j * mz + i]); }

        private void emit(int a, int b, int c) {
            // shipped winding: (b - a) x (c - a) in XZ is negative
            int sa = pool.nodes.get(a) / LAYERS, sb = pool.nodes.get(b) / LAYERS, sc = pool.nodes.get(c) / LAYERS;
            float ax = sa % mz, az = sa / mz, bx = sb % mz, bz = sb / mz, cx = sc % mz, cz = sc / mz;
            float cross = (bx - ax) * (cz - az) - (bz - az) * (cx - ax);
            if (cross == 0) return;
            pool.tri.add(a);
            if (cross < 0) { pool.tri.add(b); pool.tri.add(c); } else { pool.tri.add(c); pool.tri.add(b); }
        }

        private void triangulate(int i0, int j0, int k) {
            if (k == 1) {
                // the Java cell c = (i0, j0+1) with neighbours (i0, j0), (i0+1, j0), (i0+1, j0+1)
                int c = vertex(i0, j0 + 1), n0 = vertex(i0, j0), n1 = vertex(i0 + 1, j0), n2 = vertex(i0 + 1, j0 + 1);
                emit(c, n0, n1);
                emit(c, n1, n2);
                return;
            }
            int h = k / 2;
            boolean[] finer = new boolean[4];
            boolean anyFiner = false;
            for (int s = 0; s < 4; s++) { finer[s] = finerNeighbour(i0, j0, k, s, k); anyFiner |= finer[s]; }
            if (!anyFiner) {
                // no midpoints needed: two triangles along the diagonal whose plane is closer to the centre height
                float a = sample(i0, j0), b = sample(i0 + k, j0), c = sample(i0 + k, j0 + k), d = sample(i0, j0 + k), m = sample(i0 + h, j0 + h);
                float eAC = Math.abs(m - (a + c) / 2), eBD = Math.abs(m - (b + d) / 2);
                if (Math.min(eAC, eBD) <= tol) {
                    int va = vertex(i0, j0), vb = vertex(i0 + k, j0), vc = vertex(i0 + k, j0 + k), vd = vertex(i0, j0 + k);
                    if (eAC <= eBD) { emit(va, vb, vc); emit(va, vc, vd); } else { emit(vb, vc, vd); emit(vb, vd, va); }
                    return;
                }
            }
            int centre = vertex(i0 + h, j0 + h);
            int[][] corner = { { i0, j0 }, { i0 + k, j0 }, { i0 + k, j0 + k }, { i0, j0 + k } };
            int[][] mid = { { i0 + h, j0 }, { i0 + k, j0 + h }, { i0 + h, j0 + k }, { i0, j0 + h } };
            for (int s = 0; s < 4; s++) {
                int a = vertex(corner[s][0], corner[s][1]), b = vertex(corner[(s + 1) % 4][0], corner[(s + 1) % 4][1]);
                if (finer[s]) {
                    int m = vertex(mid[s][0], mid[s][1]);
                    emit(centre, a, m);
                    emit(centre, m, b);
                } else {
                    emit(centre, a, b);
                }
            }
        }
    }

    // ------------------------------------------------------------------ command line

    /**
     * java -cp classes;test1048.jar dfhost.terrain.NavMeshGen [-root dfdata] [-out dir] [-only name,name] [-tile s18]
     *      [-all | -missing] [-tol 0.5] [-maxtris 24000] [-softrim 0.5] [-threads 4] [-noverify] [-dump]
     * -missing (default): every spawnpoint without a pathgraphs/nm_ file; -all: every spawnpoint (for the comparison).
     */
    public static void main(String[] args) throws Exception {
        String root = TerrainHeight.DEFAULT_ROOT;
        String out = null;
        java.util.Set<String> only = null;
        String tile = null;
        boolean all = false, verify = true, dump = false, placed = true, placedEverywhere = false, dungeonsOnly = false, skipExisting = false, deleteFailed = true;
        float minObject = 0.6f;
        float tol = 0.5f, softRim = 0.5f; int maxTris = 24000, threads = 4, cacheTiles = 48;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("-root")) root = args[++i];
            else if (a.equals("-out")) out = args[++i];
            else if (a.equals("-only")) only = new java.util.HashSet<String>(Arrays.asList(args[++i].toLowerCase(Locale.ROOT).split(",")));
            else if (a.equals("-tile")) tile = args[++i].toLowerCase(Locale.ROOT);
            else if (a.equals("-all")) all = true;
            else if (a.equals("-missing")) all = false;
            else if (a.equals("-skipexisting")) skipExisting = true;
            else if (a.equals("-dungeons")) dungeonsOnly = true;
            else if (a.equals("-noplaced")) placed = false;
            else if (a.equals("-placed")) placedEverywhere = true;
            else if (a.equals("-tol")) tol = Float.parseFloat(args[++i]);
            else if (a.equals("-softrim")) softRim = Float.parseFloat(args[++i]);
            else if (a.equals("-maxtris")) maxTris = Integer.parseInt(args[++i]);
            else if (a.equals("-noverify")) verify = false;
            else if (a.equals("-dump")) dump = true;
            else if (a.equals("-threads")) threads = Integer.parseInt(args[++i]);
            else if (a.equals("-cache")) cacheTiles = Integer.parseInt(args[++i]);
            else if (a.equals("-keepfailed")) deleteFailed = false;
            else if (a.equals("-minobject")) minObject = Float.parseFloat(args[++i]);
            else if (a.equals("-blockers")) {
                String[] cs = args[++i].split(";");
                blockers = new float[cs.length * 3];
                for (int k = 0; k < cs.length; k++) {
                    String[] f = cs[k].split(",");
                    for (int m = 0; m < 3; m++) blockers[k * 3 + m] = Float.parseFloat(f[m].trim());
                }
            }
            else { System.out.println("unknown argument " + a); System.exit(2); }
        }
        File rootF = new File(root);
        File outDir = out != null ? new File(out) : new File(rootF, "pathgraphs_generated");
        outDir.mkdirs();
        long t0 = System.currentTimeMillis();
        TerrainHeight th = new TerrainHeight(rootF, true, placedEverywhere ? Math.min(cacheTiles, 12) : cacheTiles);
        if (placed) {
            th.placed = new LevelObjects(rootF);
            th.placed.minObjectSize = minObject;
            th.placedEverywhere = placedEverywhere;
            // resolve the dungeon levels' type ids in one go (the object library is shared by all of them)
            List<LevelObjects.Lvl> dl = new ArrayList<LevelObjects.Lvl>();
            java.util.Set<String> seen = new java.util.HashSet<String>();
            for (Tiles.Level l : th.tiles.levels) if (th.tiles.terrainFile(l) == null && l.name.contains("_dungeon") && seen.add(l.name)) { LevelObjects.Lvl lv = th.placed.level(l); if (lv != null) dl.add(lv); }
            int n = th.placed.resolve(dl);
            System.out.println(String.format(Locale.ROOT, "placed objects: %d xml definitions, %d dungeon levels, %d type ids resolved, %d unresolved, %d ambiguous/loose (%d ms)%s",
                    th.placed.library.size(), dl.size(), n, th.placed.unresolved.size(), th.placed.notes.size(), System.currentTimeMillis() - t0, placedEverywhere ? "; placed objects also added to terrain tiles" : ""));
        }
        NavMeshGen gen = new NavMeshGen(th, outDir);
        gen.tolerance = tol; gen.maxTris = maxTris; gen.dumpGrid = dump; gen.softRim = softRim;
        Official official = verify ? new Official() : null;
        List<Tiles.Spawnpoint> sps = th.tiles.spawnpoints();
        java.util.Collections.sort(sps, new java.util.Comparator<Tiles.Spawnpoint>() {
            public int compare(Tiles.Spawnpoint a, Tiles.Spawnpoint b) { return a.levelId != b.levelId ? a.levelId - b.levelId : a.name.compareTo(b.name); }
        });
        File shipped = new File(rootF, "pathgraphs");
        final int[] counts = new int[3];   // done, skipped, verifyFail
        final Map<String, Integer> reasons = new java.util.TreeMap<String, Integer>();
        final long[] tris = new long[1];
        List<Tiles.Spawnpoint> todo = new ArrayList<Tiles.Spawnpoint>();
        for (Tiles.Spawnpoint sp : sps) {
            String ln = sp.name.toLowerCase(Locale.ROOT);
            if (only != null && !only.contains(ln) && !only.contains(sp.navMeshName.toLowerCase(Locale.ROOT))) continue;
            if (tile != null) {
                Tiles.Level lv = th.tiles.byId.get(sp.levelId);
                if (lv == null || !lv.name.equals(tile)) continue;
            }
            if (!sp.descriptionFound) { counts[1]++; count(reasons, "description file missing"); continue; }
            boolean hasShipped = new File(shipped, sp.navMeshName).isFile();
            if (!all && hasShipped) continue;
            if (skipExisting && new File(outDir, sp.navMeshName).isFile()) continue;
            if (dungeonsOnly && !th.isDungeon(sp)) continue;
            todo.add(sp);
        }
        System.out.println(todo.size() + " spawnpoints to generate");
        final NavMeshGen fgen = gen;
        final Official fofficial = official;
        final TerrainHeight fth = th;
        final boolean fdelete = deleteFailed;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(Math.max(1, threads));
        List<java.util.concurrent.Future<?>> futures = new ArrayList<java.util.concurrent.Future<?>>();
        for (final Tiles.Spawnpoint sp : todo) {
            futures.add(pool.submit(new Runnable() {
                public void run() {
                    Result r = fgen.generate(sp);
                    String v = "";
                    if (r.ok() && fofficial != null) v = NavMeshVerify.verify(fofficial, r.file, sp, fth);
                    if (r.ok() && r.hmpFile != null && !v.startsWith("FAIL")) {
                        String hv = NavMeshVerify.verifyHeightMap(r.hmpFile, r.file, sp, r.gridSize);
                        v = hv.startsWith("FAIL") ? hv : v + " " + hv;
                    }
                    boolean failed = r.ok() && v.startsWith("FAIL");
                    if (failed && fdelete) {
                        // never leave a mesh the production reader rejects in the output folder
                        r.file.delete();
                        if (r.hmpFile != null) r.hmpFile.delete();
                    }
                    synchronized (counts) {
                        if (!r.ok()) {
                            counts[1]++;
                            count(reasons, r.reason.replaceAll("level \\S+ has", "level has").replaceAll("\\d+", "N"));
                            System.out.println(r);
                        } else {
                            if (failed) counts[2]++; else { counts[0]++; tris[0] += r.tris; }
                            System.out.println(r + (v.length() == 0 ? "" : "  | " + v) + (failed && fdelete ? "  (deleted)" : ""));
                        }
                    }
                }
            }));
        }
        for (java.util.concurrent.Future<?> f : futures) f.get();
        pool.shutdown();
        System.out.println(String.format(Locale.ROOT, "NAVMESH GENERATION: %d written to %s (%d triangles, avg %d), %d skipped, %d verify failures, %d ms, %d threads; skip reasons %s",
                counts[0], outDir, tris[0], counts[0] == 0 ? 0 : tris[0] / counts[0], counts[1], counts[2], System.currentTimeMillis() - t0, threads, reasons));
        System.exit(counts[2] == 0 ? 0 : 1);
    }

    private static void count(Map<String, Integer> m, String k) { Integer c = m.get(k); m.put(k, c == null ? 1 : c + 1); }
}
