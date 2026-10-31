package dfhost.services;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Ground height stand-in for the native line-containment ray casts (2818 dho, answered with 4866 bpi).
 *
 * The server asks for the ground under a point in two places we care about: GM/recall teleports
 * (beo.S: ray from y = 750 straight down, length 1000; beo.handleLineContainmentResponse teleports to
 * cKs[0] + 10 m, or tells the player "Could not find ground level for wanted position" when cKs is empty)
 * and the jump probe (beo.a(SFVector3, jei, float): ray along the look direction, answered through beo.a(bpi)).
 *
 * Sources, in order: (1) the shipped navmeshes (pathgraphs/nm_*, walkable surface = ground where they exist,
 * loaded once, ~60 ms for all 76); (2) dfhost.terrain.TerrainHeight if that class exists (terrain agent,
 * reflective so this compiles without it; static heightAt(x, z) returning a float/double, NaN = unknown);
 * (3) nothing: the caller gets an empty response and the game reports the failure to the player.
 */
final class Ground {
    private static List<NavMesh> meshes;
    static int navHits = 0, terrainHits = 0, misses = 0;

    private Ground() { }

    private static synchronized List<NavMesh> meshes() {
        if (meshes != null) return meshes;
        List<NavMesh> l = new ArrayList<NavMesh>();
        File dir = new File(NativeServices.DATA_ROOT, "pathgraphs");
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.getName().startsWith("nm_")) continue;
                try { l.add(NavMesh.load(f)); } catch (Throwable ignored) { }
            }
        }
        meshes = l;
        NativeServices.log("ground: " + l.size() + " navmeshes loaded for ray casts");
        return l;
    }

    /** Highest ground under (x, z) between top and top - len, or NaN. [static occlusion 2026-10-21] Includes the
     * static floors of placed level geometry (roofs, bridge decks, stairs) when dfhost.staticWorld.floors is on. */
    static float heightAt(float x, float z, float top, float len) {
        return heightAt(x, z, top, len, STATIC_FLOORS ? top : Float.NaN);
    }

    /**
     * [static occlusion 2026-10-21] Navmesh / terrain ground between top and top - len, raised to the highest static
     * floor (StaticWorld.surfaceBelow, |normal y| &gt;= FLOOR_NY) found between staticTop and top - len. staticTop NaN =
     * no static floors (the shooter and the 2823 sampler do their own static ray). Never blocks: a level that is
     * still loading contributes nothing yet.
     */
    static float heightAt(float x, float z, float top, float len, float staticTop) {
        float base = baseHeightAt(x, z, top, len);
        if (Float.isNaN(staticTop)) return base;
        float sf = staticFloor(x, z, staticTop, top - len, 0L);
        if (Float.isNaN(sf) || (!Float.isNaN(base) && sf <= base)) return base;
        staticFloorHits++;
        return sf;
    }

    // ---------------------------------------------------------------- [static occlusion 2026-10-21]
    // Placed level geometry (dfhost.terrain.StaticWorld, notes/static_occlusion.md): walls stop arrows, line queries and
    // walkers; roofs / bridges / stairs are ground. -Ddfhost.staticWorld=false switches all of it off. Default: on for the
    // GameLogic (300..399) and AI (400..499) nodes only - the stats node 102 fires a random world-wide 2818 ground probe
    // every second (private stack 2026-10-21: 1,500 ticks took 42.5 s with the static world on there), nothing it does
    // needs walls.
    static final boolean STATIC = System.getProperty("dfhost.staticWorld") != null
            ? !"false".equalsIgnoreCase(System.getProperty("dfhost.staticWorld"))
            : NativeServices.OWN_NODE >= 300 && NativeServices.OWN_NODE < 500;
    static final boolean STATIC_FLOORS = STATIC && !"false".equalsIgnoreCase(System.getProperty("dfhost.staticWorld.floors", "true"));
    static final boolean STATIC_WALK = STATIC && !"false".equalsIgnoreCase(System.getProperty("dfhost.staticWorld.walk", "true"));
    static final float FLOOR_NY = Float.parseFloat(System.getProperty("dfhost.staticWorld.floorNy", "0.6"));
    static final float WALL_NY = Float.parseFloat(System.getProperty("dfhost.staticWorld.wallNy", "0.7"));
    static final float WALK_RADIUS = Float.parseFloat(System.getProperty("dfhost.staticWorld.walkRadius", "0.4"));
    static final float STEP_UP = Float.parseFloat(System.getProperty("dfhost.staticWorld.stepUp", "0.6"));
    static final float[] WALK_RAY_HEIGHTS = { 0.5f, 1.4f };
    static long staticFloorHits, walkBlocked, walkSlid, walkStopped, walkEmbedded;
    /** [ai review 2026-10-23] walker steps refused at a ledge (SensorService.walk), and the drop limit (m; 0 = off). */
    static long walkLedge;
    static final float MAX_DROP = Float.parseFloat(System.getProperty("dfhost.walk.maxDrop", "0"));
    private static volatile dfhost.terrain.StaticWorld world;
    private static volatile boolean worldFailed;

    /** The host's static world (lazy, background loader), or null when switched off / unavailable. */
    static dfhost.terrain.StaticWorld world() {
        dfhost.terrain.StaticWorld w = world;
        if (w != null || !STATIC) return w;
        synchronized (Ground.class) {
            if (world != null || worldFailed) return world;
            try {
                File root = new File(NativeServices.DATA_ROOT);
                long maxMb = Long.getLong("dfhost.staticWorld.maxMB", Math.min(1024L, (Runtime.getRuntime().maxMemory() >> 20) / 6)).longValue();
                w = new dfhost.terrain.StaticWorld(root, dfhost.terrain.StaticWorld.defaultTypeTable(root), maxMb << 20, true);
                w.log = new dfhost.terrain.StaticWorld.Log() { public void log(String s) { NativeServices.log(s); } };
                world = w;
                NativeServices.log("ground: static world up, budget " + maxMb + " MB, " + w.typeSource + " (floors=" + STATIC_FLOORS + " walk=" + STATIC_WALK + ")");
            } catch (Throwable e) {
                worldFailed = true;
                NativeServices.log("ground: static world unavailable: " + e);
            }
            return world;
        }
    }

    /** First static hit from o along d within len (d need not be unit; t is in metres), or null. */
    static dfhost.terrain.StaticWorld.Hit staticRay(float ox, float oy, float oz, float dx, float dy, float dz, float len, long waitMs) {
        dfhost.terrain.StaticWorld w = world();
        if (w == null) return null;
        try { return w.raycast(ox, oy, oz, dx, dy, dz, len, -1f, 1f, waitMs); } catch (Throwable e) { return null; }
    }

    // ---------------------------------------------------------------- [static occlusion 2 2026-10-22]
    // Live finding (VPS GL, 2026-10-22): the static world started only with the first shot, and every query on a level
    // that was not loaded yet answered "no hit" - the owner's first spells flew through trees and walls. Now the world
    // is started at host start (startAsync), the levels around every player are kept loaded (SensorService.tick ->
    // prefetchAroundPlayers) and the shooter holds a shot whose answer would be incomplete (staticRay with incomplete).

    /** The static world if it is already up; never creates it (and never blocks on its creation). */
    static dfhost.terrain.StaticWorld worldIfUp() { return world; }

    /** Create the static world on a background thread now (host start), so neither the first shot nor the sensor thread waits for it. */
    private static final java.util.concurrent.atomic.AtomicBoolean startRequested = new java.util.concurrent.atomic.AtomicBoolean();
    static void startAsync() {
        if (!STATIC || world != null || !startRequested.compareAndSet(false, true)) return;   // lock-free: world() holds Ground.class while it creates
        Thread t = new Thread(new Runnable() { public void run() { world(); } }, "dfhost-static-world-start");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Static ray for the shooter: never blocks; incomplete[0] = true when the answer is not final (the world is still
     * being created, or a level on the segment is still loading).
     */
    static dfhost.terrain.StaticWorld.Hit staticRay(float ox, float oy, float oz, float dx, float dy, float dz, float len, boolean[] incomplete) {
        dfhost.terrain.StaticWorld w = world;
        if (w == null) {
            if (STATIC && !worldFailed) { incomplete[0] = true; startAsync(); }
            return null;
        }
        try { return w.raycast(ox, oy, oz, dx, dy, dz, len, -1f, 1f, 0L, incomplete); } catch (Throwable e) { return null; }
    }

    /**
     * [ai review LOS 2026-10-23] Exact first terrain hit of o + t d (d unit), minT &lt; t &lt; maxT: the terrain mesh plus the
     * tile pieces (liquid=false), or the liquid surfaces (liquid=true), of every level the segment touches. NaN = none
     * (or no terrain there: dungeons have none - their floors are static geometry). n receives the face normal.
     */
    static float terrainRay(float ox, float oy, float oz, float dx, float dy, float dz, float minT, float maxT, boolean liquid, float[] n) {
        terrain(ox, oz);   // creates the service on first use
        dfhost.terrain.TerrainHeight svc = terrainSvc;
        if (svc == null || !(maxT > minT)) return Float.NaN;
        java.util.List<dfhost.terrain.TerrainTile> seen = new java.util.ArrayList<dfhost.terrain.TerrainTile>(2);
        int steps = Math.max(1, (int) Math.ceil((maxT - minT) / 32f));
        for (int i = 0; i <= steps; i++) {
            float t = minT + (maxT - minT) * i / steps;
            dfhost.terrain.TerrainTile tile;
            try { tile = svc.tileAt(ox + dx * t, oz + dz * t); } catch (Throwable e) { tile = null; }
            if (tile != null && !seen.contains(tile)) seen.add(tile);
        }
        float best = Float.NaN;
        float[] tmp = new float[3];
        for (dfhost.terrain.TerrainTile tile : seen) {
            float t = tile.ray(ox, oy, oz, dx, dy, dz, minT, Float.isNaN(best) ? maxT : best, liquid, tmp);
            if (!Float.isNaN(t) && (Float.isNaN(best) || t < best)) { best = t; if (n != null) { n[0] = tmp[0]; n[1] = tmp[1]; n[2] = tmp[2]; } }
        }
        return best;
    }

    /** [ai review LOS 2026-10-23] Highest liquid surface at (x, z) (tests), NaN when none. */
    static float liquidHeight(float x, float z) {
        terrain(x, z);
        dfhost.terrain.TerrainHeight svc = terrainSvc;
        try { return svc == null ? Float.NaN : svc.liquidAt(x, z); } catch (Throwable e) { return Float.NaN; }
    }

    /** Raw terrain height (tile terrain + placed terrain pieces) at (x, z), no height window; NaN when unknown. */
    static float terrainHeight(float x, float z) { return terrain(x, z); }

    /** Highest static floor under (x, z) between yTop and yBottom, NaN when none / not loaded. */
    /**
     * [ai review 2026-10-23, notes/ai_review_2026-10-23.md] Ground for a walk-controller step. heightAt's static floors need
     * a face normal y &gt;= FLOOR_NY (0.6, 53 deg) and one exact hit under the point, but the generated navmeshes walk faces up
     * to the type's slope (NORMAL 1.7 = 59.5 deg) and the dungeon kits leave 0.1-0.3 m cracks between rock / floor pieces: on
     * the private stack the walker refused 30-70 % of the steps of the Ubelenfau monsters with "no ground" on floor their
     * navmesh covers (the Java then reports STUCKED and backs off / jumps). Fallbacks, in order: the same window with
     * WALK_FLOOR_NY (0.45), then the highest of four points 0.35 m around (a crack is narrower than a foot).
     */
    static final float WALK_FLOOR_NY = Float.parseFloat(System.getProperty("dfhost.walk.floorNy", "0.45"));
    static long walkGroundSteep, walkGroundCrack;

    static float walkGround(float x, float z, float y) {
        float top = y + 2f, len = 8f, sTop = STATIC_FLOORS ? y + STEP_UP : Float.NaN;
        float g = heightAt(x, z, top, len, sTop);
        if (!Float.isNaN(g) || !STATIC_FLOORS) return g;
        dfhost.terrain.StaticWorld w = world();
        if (w == null) return g;
        try {
            g = w.surfaceBelow(x, z, sTop, top - len, WALK_FLOOR_NY, 0L);
            if (!Float.isNaN(g)) { walkGroundSteep++; return g; }
            float best = Float.NaN;
            final float r = 0.35f;
            float[][] off = { { r, 0 }, { -r, 0 }, { 0, r }, { 0, -r } };
            for (float[] o : off) {
                float h = heightAt(x + o[0], z + o[1], top, len, sTop);
                if (Float.isNaN(h)) h = w.surfaceBelow(x + o[0], z + o[1], sTop, top - len, WALK_FLOOR_NY, 0L);
                if (!Float.isNaN(h) && (Float.isNaN(best) || h > best)) best = h;
            }
            if (!Float.isNaN(best)) walkGroundCrack++;
            return best;
        } catch (Throwable e) {
            return Float.NaN;
        }
    }

    static float staticFloor(float x, float z, float yTop, float yBottom, long waitMs) {
        dfhost.terrain.StaticWorld w = world();
        if (w == null) return Float.NaN;
        try { return w.surfaceBelow(x, z, yTop, yBottom, FLOOR_NY, waitMs); } catch (Throwable e) { return Float.NaN; }
    }

    private static dfhost.terrain.StaticWorld.Hit wallHit(dfhost.terrain.StaticWorld w, float x, float y, float z, float ux, float uz, float len) {
        dfhost.terrain.StaticWorld.Hit best = null;
        for (float hgt : WALK_RAY_HEIGHTS) {
            dfhost.terrain.StaticWorld.Hit h = w.raycast(x, y + hgt, z, ux, 0f, uz, best == null ? len : best.t, -1f, WALL_NY, 0L);
            if (h != null) best = h;
        }
        return best;
    }

    /**
     * A walker's kinematic step (x0, z0) -&gt; (x1, z1) at feet height y0 against static walls (faces steeper than
     * WALL_NY, rays at WALK_RAY_HEIGHTS above the feet, body radius WALK_RADIUS): the step itself when free; else up to
     * the wall plus the part of the step parallel to the wall face (slide) when that is free; null when no movement is
     * possible. A walker already embedded in geometry (a wall just as close behind it) is let through.
     */
    static float[] walkStep(float x0, float y0, float z0, float x1, float z1) {
        dfhost.terrain.StaticWorld w = STATIC_WALK ? world() : null;
        if (w == null) return new float[] {x1, z1};
        try {
            float dx = x1 - x0, dz = z1 - z0, d = (float) Math.sqrt(dx * dx + dz * dz);
            if (d < 1e-5f) return new float[] {x1, z1};
            float ux = dx / d, uz = dz / d;
            dfhost.terrain.StaticWorld.Hit h = wallHit(w, x0, y0, z0, ux, uz, d + WALK_RADIUS);
            if (h == null) return new float[] {x1, z1};
            walkBlocked++;
            if (h.t < WALK_RADIUS + 0.05f && wallHit(w, x0, y0, z0, -ux, -uz, WALK_RADIUS + 0.3f) != null) { walkEmbedded++; return new float[] {x1, z1}; }
            float adv = Math.max(0f, h.t - WALK_RADIUS), rest = d - adv;
            float bx = x0 + ux * adv, bz = z0 + uz * adv;
            float nx = h.nx, nz = h.nz, nl = (float) Math.sqrt(nx * nx + nz * nz);
            if (nl > 1e-3f && rest > 1e-4f) {
                nx /= nl; nz /= nl;
                float dot = ux * nx + uz * nz, sx = (ux - dot * nx) * rest, sz = (uz - dot * nz) * rest, sl = (float) Math.sqrt(sx * sx + sz * sz);
                if (sl > 1e-4f && wallHit(w, bx, y0, bz, sx / sl, sz / sl, sl + WALK_RADIUS) == null) { bx += sx; bz += sz; walkSlid++; }
            }
            if (Math.abs(bx - x0) + Math.abs(bz - z0) < 1e-4f) { walkStopped++; return null; }
            return new float[] {bx, bz};
        } catch (Throwable e) {
            return new float[] {x1, z1};
        }
    }

    /** The original ground: shipped navmeshes first, then the terrain tiles. */
    private static float baseHeightAt(float x, float z, float top, float len) {
        float best = Float.NaN;
        for (NavMesh m : meshes()) {
            if (x < m.bounds[0] || x > m.bounds[3] || z < m.bounds[2] || z > m.bounds[5]) continue;
            NavMesh.Hit h = m.rayDown(x, top, z, len);
            if (h != null && (Float.isNaN(best) || h.y > best)) best = h.y;
        }
        if (!Float.isNaN(best)) { navHits++; return best; }
        float t = terrain(x, z);
        if (!Float.isNaN(t) && t <= top && t >= top - len) { terrainHits++; return t; }
        misses++;
        return Float.NaN;
    }

    private static dfhost.terrain.TerrainHeight terrainSvc;
    private static boolean terrainFailed;
    private static int tileCacheSize;

    /** dfhost.terrain.TerrainHeight (notes/terrain_and_navmesh_gen.md): tile terrain + placed pieces, NaN when unknown. */
    private static synchronized float terrain(float x, float z) {
        if (terrainSvc == null && !terrainFailed) {
            try {
                // Walking visits many occupied tiles every tick. The tooling default (24) evicts
                // tiles still used by other monsters, turning every tick into disk I/O/rebuilding.
                // [stats OOM 2026-10-23, notes/stats_oom_watchdog.md] a tile holds ~3.9 MB (max ~5 MB; 614 terrain levels =
                // 2.37 GB measured at home, ~4.9 MB/tile in the live stats host), and the cache only evicts beyond its size, so 256 tiles = ~1 GB retained for good. The
                // stats host (-Xmx1g on the VPS) reached 182 tiles and died with OutOfMemoryError. Cap the cache to
                // dfhost.groundTileHeapPercent (40) % of the max heap at 5 MB per tile (live stats host: ~4.9 MB/tile).
                int want = Math.max(24, Integer.getInteger("dfhost.groundTileCache", 256).intValue());
                int pct = Math.max(5, Math.min(90, Integer.getInteger("dfhost.groundTileHeapPercent", 40).intValue()));
                long maxMb = Runtime.getRuntime().maxMemory() >> 20;
                int heapCap = (int) Math.min(Integer.MAX_VALUE, maxMb * pct / 100 / 5);
                int size = Math.max(24, Math.min(want, heapCap));
                terrainSvc = new dfhost.terrain.TerrainHeight(new File(NativeServices.DATA_ROOT), true, size);
                tileCacheSize = size;
                NativeServices.log("ground: terrain height service up (" + NativeServices.DATA_ROOT + "), tile cache " + size
                        + " (asked " + want + ", heap cap " + heapCap + " = " + pct + "% of " + maxMb + " MB at 5 MB/tile)");
            } catch (Throwable e) {
                terrainFailed = true;
                NativeServices.log("ground: terrain height service unavailable: " + e);
            }
        }
        if (terrainSvc == null) return Float.NaN;
        try { return terrainSvc.heightAt(x, z); } catch (Throwable e) { return Float.NaN; }
    }

    static String report() {
        return "ground ray casts: navmesh hits=" + navHits + " terrain hits=" + terrainHits + " misses=" + misses
                + (meshes == null ? " (meshes not loaded)" : "")
                + " terrain tiles loaded=" + (terrainSvc == null ? 0 : terrainSvc.tilesLoaded)
                + (terrainSvc == null ? "" : " cached=" + terrainSvc.cachedTiles() + "/" + tileCacheSize)
                + (world == null ? " | static world " + (STATIC ? "not started" : "off") : " | static floors used=" + staticFloorHits + " walk blocked=" + walkBlocked
                        + " (slid " + walkSlid + ", stopped " + walkStopped + ", embedded " + walkEmbedded + ") ledge stops=" + walkLedge + " ground rescued (steep " + walkGroundSteep + ", crack " + walkGroundCrack + ")\n   " + world.report());   // [static occlusion 2026-10-21]
    }
}
