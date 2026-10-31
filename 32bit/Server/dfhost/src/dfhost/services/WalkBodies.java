package dfhost.services;

import java.io.File;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * [monstercollision 2026-10-29, notes/parity_monstercollision.md] Body collision for the server's monster walker (AI node):
 * the stand-in for the native swept step of SFWalkPhysicsController (sfmiddleware FUN_0133f460 -> FUN_0133d380 ->
 * FUN_012e5ae0 / FUN_0133ec20). What the original did (evidence in the notes):
 * <ul>
 * <li>the AI node turned dynamic-vs-dynamic collision ON (kjn.java:105-125: gfn 3331 hiu 232 + hiw=true when hip.bqy(),
 *     native handler FUN_01333520 -> [scene+0x15c]+4); the candidate filter FUN_013d9160 then lets every character / mount /
 *     wildlife / monster body collide with a walker; only tombstones and targetable-non-colliders (mask 0x10010) are
 *     walked through. So monsters blocked each other and the AI node's player bodies;</li>
 * <li>the swept shape is the creature's authored collision scheme (sphere collections, actor_collision.bin);</li>
 * <li>on contact the mover slides along the contact (tangent projection, skin 0.005) or stops; the other body is never
 *     pushed (FUN_0133ec20 writes only the mover).</li>
 * </ul>
 * Here: every body is a set of vertical cylinders (the scheme's spheres, merged when stacked), turned by the yaw. A walker's
 * step is swept against the other bodies (switch {@code dfhost.walk.separation}) and against the static level geometry with
 * its own cylinders (switch {@code dfhost.walk.bodySweep}, dfhost.terrain.BodySweep; off = the old two rays at 0.4 m), up
 * to 4 slide passes. A body already overlapping another may move away or along it, never deeper (nothing is pushed apart).
 *
 * <p>Body shapes for other agents: {@link #shapeOf(SensorService.Obj)} (cached, posture-aware through
 * DiscService.missileBody) gives the cylinders of any indexed object; {@link Shape} documents the layout.
 *
 * <p>Threading: used from SensorService.walk / walkTickBegin under the SensorService lock (scratch arrays, no allocation
 * per step once warm).
 */
final class WalkBodies {
    // ------------------------------------------------------------------ switches
    // [walk bodies 2026-10-30] ON by default (doorway + crowd + tick-cost tests: notes/parity_monstercollision.md section 8);
    // -Ddfhost.walk.separation=false / -Ddfhost.walk.bodySweep=false give back the old walker (two 0.4 m rays, no bodies)
    static final boolean SEPARATION_DEFAULT = !"false".equalsIgnoreCase(System.getProperty("dfhost.walk.separation", "true").trim());
    static final boolean SWEEP_DEFAULT = !"false".equalsIgnoreCase(System.getProperty("dfhost.walk.bodySweep", "true").trim());
    /** [walk bodies 2026-10-30] land walkers treat water deeper than their own swim depth as a wall (dfhost.walk.waterWall, default on) */
    static final boolean WATER_WALL_DEFAULT = !"false".equalsIgnoreCase(System.getProperty("dfhost.walk.waterWall", "true").trim());
    static final boolean PROBE_DEFAULT = Boolean.getBoolean("dfhost.walk.probe");
    /** TEST: a properties file (separation / bodySweep / probe = true|false) re-read when it changes, so a test can compare
     *  both behaviours without a restart. Default none. */
    static final String SWITCH_FILE = System.getProperty("dfhost.walk.switchFile", "");
    static final float SKIN = 0.005f;   // FUN_013d3f10 skin 0x3ba3d70a
    static final int PASSES = 4;
    /** physics bits that are bodies for a walker (FUN_013d9160: 0x1ebfc0 character, mount, smallboat, wildlife, monsters) and the
     *  ones every walker passes through (scene default mask 0x10010: tombstone, targetable non-collider) */
    static final int BODY_BITS = 0x1ebfc0, PASS_BITS = 0x10010;

    volatile boolean separation = SEPARATION_DEFAULT, sweep = SWEEP_DEFAULT, probe = PROBE_DEFAULT, waterWall = WATER_WALL_DEFAULT;
    private final NativeServices s;
    private DiscService disc;
    private boolean discTried;

    WalkBodies(NativeServices s) { this.s = s; }

    boolean active() { return separation || sweep; }

    // ------------------------------------------------------------------ shapes
    /** A body as vertical cylinders, object-local: 5 floats each = x, z, radius, y0, y1 (feet = 0, forward = -z). */
    static final class Shape {
        final float[] cyl; final int n; final float extent, top; final String name; final int physics;
        /** [monstercollision 2026-10-30] a dynamic structure (clan wall / gate leaf / house / ship): its object-local collision as a BVH
         *  tile, the radius of its bounds around its origin; null for a living body */
        dfhost.terrain.StaticWorld.Tile tile; float reach;
        Shape(float[] c, int n, String name, int physics) {
            this.cyl = c; this.n = n; this.name = name; this.physics = physics;
            float e = 0, t = 0;
            for (int i = 0; i < n; i++) { e = Math.max(e, (float) Math.hypot(c[5 * i], c[5 * i + 1]) + c[5 * i + 2]); t = Math.max(t, c[5 * i + 4]); }
            extent = e; top = t;
        }
        /** widest radius (the horizontal half width a gap must have) */
        float radius() { float r = 0; for (int i = 0; i < n; i++) r = Math.max(r, c(i, 2)); return r; }
        float c(int i, int k) { return cyl[5 * i + k]; }
    }
    private static final Shape NONE = new Shape(new float[0], 0, "none", 0);
    private final Map<DiscService.Body, Shape> shapes = new IdentityHashMap<DiscService.Body, Shape>();
    long shapeLookups;

    private DiscService disc() {
        if (disc != null || discTried) return disc;
        discTried = true;
        try { disc = s.requests == null ? null : s.requests.disc(); } catch (Throwable ignored) { }
        if (disc == null) { disc = new DiscService(s); NativeServices.log("walk bodies: own body-scheme reader (melee faithful off)"); }
        NativeServices.log("walk bodies: " + disc.loaded() + " authored body schemes; separation=" + separation + " bodySweep=" + sweep + " probe=" + probe
                + (SWITCH_FILE.length() > 0 ? " switch file " + SWITCH_FILE : ""));
        return disc;
    }

    /** The cylinders of an indexed object (posture-aware), or null when it is not a body a walker collides with. Cached on the
     *  object: players (remote replicas, character spaces) re-read every second (crouch / downed swaps), others every 10 s. */
    Shape shapeOf(SensorService.Obj o) { return shapeOf(o, System.nanoTime()); }

    /** now = System.nanoTime() of the caller (the grid rebuild reads the clock once per tick, not once per indexed object) */
    Shape shapeOf(SensorService.Obj o, long now) {
        Object c = o.walkShape;
        // re-read: a player's body every second (crouch / downed scheme swaps, DiscService.missileBody), everything else every 10 s
        if (c != null && now - o.walkShapeNs < (c != NONE && isPlayer(o) ? 1000000000L : 10000000000L)) return c == NONE ? null : (Shape) c;
        Shape sh = NONE;
        DiscService d = disc();
        if (d != null && o.type >= 0) {
            try {
                DiscService.Body b = d.moveBody(o);   // [walk bodies 2026-10-30] the Dynamic scheme (was missileBody = the Static hit scheme)
                if (b != null && b.box == null && b.spheres != null && b.spheres.length >= 4 && (b.physics & BODY_BITS) != 0 && (b.physics & PASS_BITS) == 0) {
                    sh = shapes.get(b);
                    if (sh == null) { sh = build(b); shapes.put(b, sh); }
                } else if (b != null && b.box != null && (b.physics & PASS_BITS) == 0) {
                    // [monstercollision 2026-10-30] a dynamic structure (gate leaf, clan wall, house, ship): it blocks walkers in the pose
                    // the game put it in (a gate's leaf is an engine object the game moves between its closed and open poses, jgo.e)
                    sh = shapes.get(b);
                    if (sh == null) { sh = structure(b); shapes.put(b, sh); }
                }
            } catch (Throwable e) { sh = NONE; }
        }
        shapeLookups++;
        o.walkShape = sh; o.walkShapeNs = now;
        return sh == NONE ? null : sh;
    }

    // ------------------------------------------------------------------ [walk bodies 2026-10-30] water wall for land walkers
    // notes/parity_monstercollision.md 6 + 8: in 1.0 a land monster had no swim mode (lzi: r_Grounded Monsters get the land walker
    // map, r_Aquatic Monsters the water mover bku, r_Water Floaters / r_Water Dwellers keep deep-water ground on their navmesh) and
    // its navmesh never led into deep water (rr drops ground under liquid deeper than 0.35 x the agent height). Off-mesh steps
    // (straight chases, falls) still could. A land walker now refuses a step into water deeper than its own swim depth
    // (WaterTransition/Surface of its animation definition: the depth where the native water query says "swimming"), unless the
    // step makes it shallower (a walker already in deep water can always walk out). Falls are never stopped.
    static final String[] WATER_FAMILIES = { "r_Aquatic Monsters", "r_Water Dwellers", "r_Water Floaters", "r_Flying Monsters" };
    private final java.util.HashMap<Integer, Float> waterLimits = new java.util.HashMap<Integer, Float>();
    private int[] waterFamilies;
    long refusedWater, waterFallback;

    /** The water depth a land walker of this type never steps into (m), or NaN for swimmers / floaters / fliers. */
    float waterLimit(SensorService.Obj o) {
        Float v = waterLimits.get(o.type);
        if (v != null) return v;
        if (waterFamilies == null) {
            waterFamilies = new int[WATER_FAMILIES.length];
            for (int i = 0; i < WATER_FAMILIES.length; i++) {
                DataFiles.TreeEntry e = null;
                try { e = s.data.treeEntry(WATER_FAMILIES[i]); } catch (Throwable ignored) { }
                waterFamilies[i] = e == null ? -1 : e.type;
            }
        }
        float lim = Float.NaN;
        boolean swimmer = false;
        for (int f : waterFamilies) if (f >= 0 && (o.type == f || SensorService.isDescendant(o.type, f) || s.data.treeDescends(o.type, f))) { swimmer = true; break; }
        if (!swimmer) {
            DiscService d = disc();
            DiscService.Movement mv = null;
            try { mv = d == null ? null : d.movement(o); } catch (Throwable ignored) { }
            if (mv != null && !Float.isNaN(mv.swimDepth)) lim = mv.swimDepth;
            else {   // no WaterTransition: the navmesh generator's rule, 0.35 x the body height
                float h = 2f;
                try { h = LosService.bodyDims(o.type)[1]; } catch (Throwable ignored) { }
                lim = Math.max(0.5f, 0.35f * h);
                waterFallback++;
            }
        }
        waterLimits.put(o.type, lim);
        return lim;
    }

    /** A structure's object-local triangles (or its box as 12 triangles) as a BVH tile. */
    static Shape structure(DiscService.Body b) {
        float[] t = b.tris;
        float[] bb = b.box;
        if (t == null || t.length < 9) {
            float x0 = bb[0], y0 = bb[1], z0 = bb[2], x1 = bb[3], y1 = bb[4], z1 = bb[5];
            float[][] c = { {x0,y0,z0},{x1,y0,z0},{x1,y0,z1},{x0,y0,z1},{x0,y1,z0},{x1,y1,z0},{x1,y1,z1},{x0,y1,z1} };
            int[] f = { 0,1,5, 0,5,4, 1,2,6, 1,6,5, 2,3,7, 2,7,6, 3,0,4, 3,4,7, 4,5,6, 4,6,7, 0,2,1, 0,3,2 };
            t = new float[f.length * 3];
            for (int i = 0; i < f.length; i++) for (int k = 0; k < 3; k++) t[3 * i + k] = c[f[i]][k];
        }
        Shape sh = new Shape(new float[0], 0, b.name, b.physics);
        sh.tile = dfhost.terrain.StaticWorld.tileOf(b.name == null ? "structure" : b.name, t, b.name == null ? "structure" : b.name);
        float r = 0;
        for (int i = 0; i < 8; i++) r = Math.max(r, (float) Math.sqrt(sq((i & 1) == 0 ? bb[0] : bb[3]) + sq((i & 2) == 0 ? bb[1] : bb[4]) + sq((i & 4) == 0 ? bb[2] : bb[5])));
        sh.reach = r;
        return sh;
    }
    static float sq(float v) { return v * v; }

    /** Spheres -&gt; cylinders; spheres stacked on one axis with one radius merge into one cylinder. */
    static Shape build(DiscService.Body b) {
        float[] sp = b.spheres;
        int k = sp.length / 4;
        float[] c = new float[5 * k];
        int n = 0;
        for (int i = 0; i < k; i++) {
            float x = sp[4 * i], y = sp[4 * i + 1], z = sp[4 * i + 2], r = sp[4 * i + 3];
            if (!(r > 0.05f) || r > 12f) continue;
            int m = -1;
            for (int j = 0; j < n; j++) if (Math.abs(c[5 * j] - x) < 0.05f && Math.abs(c[5 * j + 1] - z) < 0.05f && Math.abs(c[5 * j + 2] - r) < 0.05f) { m = j; break; }
            if (m >= 0) { c[5 * m + 3] = Math.min(c[5 * m + 3], y - r); c[5 * m + 4] = Math.max(c[5 * m + 4], y + r); continue; }
            c[5 * n] = x; c[5 * n + 1] = z; c[5 * n + 2] = r; c[5 * n + 3] = y - r; c[5 * n + 4] = y + r; n++;
        }
        return new Shape(c, n, b.name, b.physics);
    }

    // ------------------------------------------------------------------ the body grid (rebuilt once per walk tick)
    static final float GCELL = 4f;
    private static final int GMASK = 8191;
    private final int[] head = new int[GMASK + 1];
    private int[] next = new int[1024];
    private SensorService.Obj[] items = new SensorService.Obj[1024];
    private Shape[] gShape = new Shape[1024];
    private float[] gCos = new float[1024], gSin = new float[1024];
    private int gN;
    float maxExtent;

    private static int hash(int cx, int cz) { return ((cx * 73856093) ^ (cz * 19349663)) & GMASK; }

    private long gridNs;
    void gridClear() { java.util.Arrays.fill(head, -1); gN = 0; maxExtent = 0; firstLookups = 0; sN = 0; gridNs = System.nanoTime(); }
    private SensorService.Obj[] sItems = new SensorService.Obj[64];
    private Shape[] sShape = new Shape[64];
    private int sN;
    long sweptStructure;

    /** first-time body lookups per walk tick (a new object type may read its definition file): spread over ticks */
    static final int FIRST_LOOKUPS_PER_TICK = Integer.getInteger("dfhost.walk.bodyLookupsPerTick", 200).intValue();
    private int firstLookups;
    static final long LOOKUP_BUDGET_NS = Long.getLong("dfhost.walk.lookupBudgetUs", 3000L).longValue() * 1000L;

    void gridAdd(SensorService.Obj o) {
        if (o.removed || o.type < 0) return;
        // [walk bodies 2026-10-30] first lookups read definition files (structures: their collision trees); besides the count, a
        // time budget per tick keeps a node that just loaded thousands of houses / walls from stalling the sensor thread (private
        // stack: one 1.9 s tick when 3,806 structures were looked up at once)
        if (o.walkShape == null && (++firstLookups > FIRST_LOOKUPS_PER_TICK || System.nanoTime() - gridNs > LOOKUP_BUDGET_NS)) return;
        Shape sh = shapeOf(o, gridNs);
        if (sh == null) return;
        if (sh.tile != null) {   // a structure: its own short list, only for the body sweep
            if (!sweep) return;
            if (sN == sItems.length) { sItems = java.util.Arrays.copyOf(sItems, sN * 2); sShape = java.util.Arrays.copyOf(sShape, sN * 2); }
            sItems[sN] = o; sShape[sN] = sh; sN++;
            return;
        }
        if (gN == items.length) {
            int cap = gN * 2;
            next = java.util.Arrays.copyOf(next, cap); items = java.util.Arrays.copyOf(items, cap); gShape = java.util.Arrays.copyOf(gShape, cap);
            gCos = java.util.Arrays.copyOf(gCos, cap); gSin = java.util.Arrays.copyOf(gSin, cap);
        }
        double yaw = yaw(o);
        int i = gN++;
        items[i] = o; gShape[i] = sh; gCos[i] = (float) Math.cos(yaw); gSin[i] = (float) Math.sin(yaw);
        int h = hash((int) Math.floor(o.x / GCELL), (int) Math.floor(o.z / GCELL));
        next[i] = head[h]; head[h] = i;
        if (sh.extent > maxExtent) maxExtent = sh.extent;
    }

    int gridSize() { return gN; }

    static double yaw(SensorService.Obj o) { return Math.atan2(2 * (o.qx * o.qz + o.qw * o.qy), 1 - 2 * (o.qx * o.qx + o.qy * o.qy)); }

    // ------------------------------------------------------------------ the step
    private final float[] mcyl = new float[5 * 16];   // the mover's cylinders, world offsets (x, z turned by the yaw)
    private final float[] out = new float[2];
    private dfhost.terrain.BodySweep bodySweep;
    private boolean bodySweepFailed;
    /** result detail of the last step: "" free, "wall", "body" (what stopped or deflected it first) */
    String lastHit = "";
    long steps, sweptWall, sweptBody, slid, stopped, noShape, wallLegacy;
    float hitT, hitNx, hitNz;
    SensorService.Obj hitObj;

    private dfhost.terrain.BodySweep sweeper() {
        if (bodySweep != null || bodySweepFailed) return bodySweep;
        dfhost.terrain.StaticWorld w = Ground.STATIC_WALK ? Ground.world() : null;
        if (w == null) return null;
        try { bodySweep = new dfhost.terrain.BodySweep(w); }
        catch (Throwable e) { bodySweepFailed = true; NativeServices.log("walk bodies: body sweep unavailable (" + e + "), the old wall rays stay"); }
        return bodySweep;
    }

    private int moverCylinders(SensorService.Obj o, Shape sh) {
        double yaw = yaw(o);
        float cs = (float) Math.cos(yaw), sn = (float) Math.sin(yaw);
        int n = Math.min(sh.n, 16);
        for (int i = 0; i < n; i++) {
            float lx = sh.cyl[5 * i], lz = sh.cyl[5 * i + 1];
            mcyl[5 * i] = cs * lx + sn * lz; mcyl[5 * i + 1] = -sn * lx + cs * lz;
            mcyl[5 * i + 2] = sh.cyl[5 * i + 2]; mcyl[5 * i + 3] = sh.cyl[5 * i + 3]; mcyl[5 * i + 4] = sh.cyl[5 * i + 4];
        }
        return n;
    }

    /** A walker's free end point for the step (o.x, o.z) -&gt; (x1, z1): {x, z} (scratch array, valid until the next call), or
     *  null when it cannot move at all. Only called when active(). */
    float[] step(SensorService.Obj o, float x1, float z1) {
        steps++;
        lastHit = ""; hitObj = null;
        Shape sh = shapeOf(o);
        float px = o.x, pz = o.z, py = o.y;
        if (sh == null || sh.tile != null) {   // no authored body: the old wall rays, a 0.4 m body for the others
            noShape++;
            return legacy(o, x1, z1);
        }
        dfhost.terrain.BodySweep bs = sweep ? sweeper() : null;
        if (bs == null) {   // old wall rays, then the bodies along what they leave
            float[] f = Ground.walkStep(px, py, pz, x1, z1);
            if (f == null) { wallLegacy++; lastHit = "wall"; return null; }
            x1 = f[0]; z1 = f[1];
            if (!separation) { out[0] = x1; out[1] = z1; return out; }
        }
        int nc = moverCylinders(o, sh);
        float dx = x1 - px, dz = z1 - pz;
        boolean deflected = false;
        for (int pass = 0; pass < PASSES; pass++) {
            float len = (float) Math.sqrt(dx * dx + dz * dz);
            if (len < 1e-5f) break;
            float t = 2f, nx = 0f, nz = 0f;
            String what = null;
            if (bs != null && bs.sweep(mcyl, nc, px, py, pz, dx, dz, Ground.STEP_UP, Ground.WALL_NY)) { t = bs.toi; nx = bs.nx; nz = bs.nz; what = "wall"; }
            if (bs != null && sN > 0 && structures(o, nc, px, py, pz, dx, dz, t)) { t = hitT; nx = hitNx; nz = hitNz; what = "wall"; sweptStructure++; }
            if (separation && bodies(o, nc, px, py, pz, dx, dz, t)) { t = hitT; nx = hitNx; nz = hitNz; what = "body"; }
            if (what == null) { px += dx; pz += dz; break; }
            if (lastHit.length() == 0) lastHit = what;
            if ("wall".equals(what)) sweptWall++; else sweptBody++;
            float adv = Math.max(0f, t * len - SKIN);
            px += dx / len * adv; pz += dz / len * adv;
            float rx = dx * (1f - t), rz = dz * (1f - t), dot = rx * nx + rz * nz;
            if (dot < 0f) { rx -= dot * nx; rz -= dot * nz; }
            dx = rx; dz = rz; deflected = true;
        }
        if (bs == null && deflected && separation) {   // a slide off a body must still respect the old wall rays
            float[] f = Ground.walkStep(o.x, py, o.z, px, pz);
            if (f == null) { lastHit = "wall"; return null; }
            px = f[0]; pz = f[1];
        }
        if (Math.abs(px - o.x) + Math.abs(pz - o.z) < 1e-4f) { stopped++; return null; }
        if (deflected) slid++;
        out[0] = px; out[1] = pz;
        return out;
    }

    private float[] legacy(SensorService.Obj o, float x1, float z1) {
        float[] f = Ground.walkStep(o.x, o.y, o.z, x1, z1);
        if (f == null) { lastHit = "wall"; return null; }
        out[0] = f[0]; out[1] = f[1];
        return out;
    }

    private final float[] lcyl = new float[5 * 16], qv = new float[4];

    /** v = rotation (qx, qy, qz, qw) applied to (x, y, z), into out[0..2] (allocation free). */
    static void rot(float qx, float qy, float qz, float qw, float x, float y, float z, float[] out) {
        float tx = 2 * (qy * z - qz * y), ty = 2 * (qz * x - qx * z), tz = 2 * (qx * y - qy * x);
        out[0] = x + qw * tx + qy * tz - qz * ty; out[1] = y + qw * ty + qz * tx - qx * tz; out[2] = z + qw * tz + qx * ty - qy * tx;
    }

    /**
     * One structure (shape sh at position (ox, oy, oz), rotation q) against the mover's world cylinders mcyl moving from feet
     * (px, py, pz) by (dx, dz): the sweep in the structure's own frame. On contact: out = {toi, world nx, world nz}, true.
     * lcyl (5 x nc) and v (3) are scratch.
     */
    static boolean sweepStructure(dfhost.terrain.BodySweep bs, Shape sh, float ox, float oy, float oz, float qx, float qy, float qz, float qw,
                                  float[] mcyl, int nc, float px, float py, float pz, float dx, float dz, float[] lcyl, float[] v, float[] out) {
        rot(-qx, -qy, -qz, qw, px - ox, py - oy, pz - oz, v);   // world -> object: the conjugate
        float lpx = v[0], lpy = v[1], lpz = v[2];
        rot(-qx, -qy, -qz, qw, dx, 0f, dz, v);
        float ldx = v[0], ldz = v[2];
        for (int i = 0; i < nc; i++) {
            rot(-qx, -qy, -qz, qw, mcyl[5 * i], 0f, mcyl[5 * i + 1], v);
            lcyl[5 * i] = v[0]; lcyl[5 * i + 1] = v[2];
            lcyl[5 * i + 2] = mcyl[5 * i + 2]; lcyl[5 * i + 3] = mcyl[5 * i + 3]; lcyl[5 * i + 4] = mcyl[5 * i + 4];
        }
        if (!bs.sweepLocal(sh.tile, lcyl, nc, lpx, lpy, lpz, ldx, ldz, Ground.STEP_UP, Ground.WALL_NY)) return false;
        rot(qx, qy, qz, qw, bs.nx, 0f, bs.nz, v);   // the normal back to the world
        float nl = (float) Math.sqrt(v[0] * v[0] + v[2] * v[2]);
        if (nl < 1e-6f) return false;
        out[0] = bs.toi; out[1] = v[0] / nl; out[2] = v[2] / nl;
        return true;
    }
    private final float[] sOut = new float[3];

    /** Earliest contact (before maxT) with a dynamic structure, tested in the structure's own frame: hitT / hitNx / hitNz. */
    private boolean structures(SensorService.Obj self, int nc, float px, float py, float pz, float dx, float dz, float maxT) {
        dfhost.terrain.BodySweep bs = bodySweep;
        if (bs == null) return false;
        float reach = 0f;
        for (int i = 0; i < nc; i++) reach = Math.max(reach, (float) Math.hypot(mcyl[5 * i], mcyl[5 * i + 1]) + mcyl[5 * i + 2]);
        float len = (float) Math.sqrt(dx * dx + dz * dz);
        float best = maxT; boolean hit = false;
        for (int s = 0; s < sN; s++) {
            SensorService.Obj o = sItems[s];
            Shape sh = sShape[s];
            if (o == self || o.removed) continue;
            float ox = px - o.x, oz = pz - o.z, lim = sh.reach + reach + len + 0.5f;
            if (ox * ox + oz * oz > lim * lim || py > o.y + sh.reach + 1f || py + 30f < o.y - sh.reach) continue;
            if (!sweepStructure(bs, sh, o.x, o.y, o.z, o.qx, o.qy, o.qz, o.qw, mcyl, nc, px, py, pz, dx, dz, lcyl, qv, sOut) || sOut[0] >= best) continue;
            best = sOut[0]; hitNx = sOut[1]; hitNz = sOut[2]; hitObj = o; hit = true;
        }
        if (hit) hitT = best;
        return hit;
    }

    /** Earliest contact (before maxT) of the mover's cylinders moving by (dx, dz) with another body: hitT / hitNx / hitNz. */
    private boolean bodies(SensorService.Obj self, int nc, float px, float py, float pz, float dx, float dz, float maxT) {
        float best = maxT;
        boolean hit = false;
        float reach = 0f;
        for (int i = 0; i < nc; i++) reach = Math.max(reach, (float) Math.hypot(mcyl[5 * i], mcyl[5 * i + 1]) + mcyl[5 * i + 2]);
        float span = reach + maxExtent + 1.0f;   // + 1 m: grid positions are from the tick start
        float ax0 = Math.min(px, px + dx) - span, ax1 = Math.max(px, px + dx) + span, az0 = Math.min(pz, pz + dz) - span, az1 = Math.max(pz, pz + dz) + span;
        int cx0 = (int) Math.floor(ax0 / GCELL), cx1 = (int) Math.floor(ax1 / GCELL), cz0 = (int) Math.floor(az0 / GCELL), cz1 = (int) Math.floor(az1 / GCELL);
        if ((long) (cx1 - cx0 + 1) * (cz1 - cz0 + 1) > 400) return false;
        int sos = self.engine.getObjectSpaceGUID();
        float dl2 = dx * dx + dz * dz;
        if (dl2 < 1e-12f) return false;
        float dl = (float) Math.sqrt(dl2);
        for (int gx = cx0; gx <= cx1; gx++) for (int gz = cz0; gz <= cz1; gz++) {
            for (int i = head[hash(gx, gz)]; i >= 0; i = next[i]) {
                SensorService.Obj o = items[i];
                if (o == self || o.removed) continue;
                if (o.x < ax0 || o.x > ax1 || o.z < az0 || o.z > az1) continue;
                if (o.engine.getObjectSpaceGUID() == sos) continue;   // the mover's own object space (its other copies, its gear)
                Shape sh = gShape[i];
                float cs = gCos[i], sn = gSin[i];
                for (int a = 0; a < nc; a++) {
                    float ay0 = py + mcyl[5 * a + 3], ay1 = py + mcyl[5 * a + 4];
                    float acx = px + mcyl[5 * a], acz = pz + mcyl[5 * a + 1], ar = mcyl[5 * a + 2];
                    for (int b = 0; b < sh.n; b++) {
                        float by0 = o.y + sh.cyl[5 * b + 3], by1 = o.y + sh.cyl[5 * b + 4];
                        if (by1 <= ay0 || by0 >= ay1) continue;
                        float lx = sh.cyl[5 * b], lz = sh.cyl[5 * b + 1];
                        float bcx = o.x + cs * lx + sn * lz, bcz = o.z - sn * lx + cs * lz, R = ar + sh.cyl[5 * b + 2];
                        float ox = acx - bcx, oz = acz - bcz, d2 = ox * ox + oz * oz;
                        if (d2 < R * R) {   // already overlapping: only motion toward it is blocked
                            float d = (float) Math.sqrt(d2);
                            if (d < 0.05f) {
                                // [walk bodies 2026-10-30] two bodies on (almost) the very same spot: no contact direction. Build 2 gave
                                // each pair a fixed opposite direction, but with several bodies stacked on one point (GM spawns, private
                                // stack 2026-10-30: 10 monsters) the half-planes of all pairs left no free direction and the whole stack
                                // stood still for good. Such a pair does not block at all; bodies part as soon as their paths or speeds differ.
                                continue;
                            }
                            if ((dx * ox + dz * oz) / (d * dl) < -1e-3f && 0f < best) { best = 0f; hitNx = ox / d; hitNz = oz / d; hitObj = o; hit = true; }
                            continue;
                        }
                        float t = dfhost.terrain.BodySweep.rayCircle(acx, acz, dx, dz, dl2, bcx, bcz, R * R);
                        if (t < 0f || t >= best) continue;
                        float hx = acx + dx * t - bcx, hz = acz + dz * t - bcz, hl = (float) Math.sqrt(hx * hx + hz * hz);
                        if (hl < 1e-6f) continue;
                        best = t; hitNx = hx / hl; hitNz = hz / hl; hitObj = o; hit = true;
                    }
                }
            }
        }
        if (hit) hitT = best;
        return hit;
    }

    // ------------------------------------------------------------------ test switch file
    private File switchFile;
    private long switchMod = -1, nextSwitchCheck;

    void pollSwitches(long nowMs) {
        if (SWITCH_FILE.length() == 0 || nowMs < nextSwitchCheck) return;
        nextSwitchCheck = nowMs + 2000;
        if (switchFile == null) switchFile = new File(SWITCH_FILE);
        long m = switchFile.lastModified();
        if (m == switchMod) return;
        switchMod = m;
        if (m == 0L) return;
        try {
            java.util.Properties p = new java.util.Properties();
            java.io.FileInputStream in = new java.io.FileInputStream(switchFile);
            try { p.load(in); } finally { in.close(); }
            separation = Boolean.parseBoolean(p.getProperty("separation", String.valueOf(SEPARATION_DEFAULT)).trim());
            sweep = Boolean.parseBoolean(p.getProperty("bodySweep", String.valueOf(SWEEP_DEFAULT)).trim());
            probe = Boolean.parseBoolean(p.getProperty("probe", String.valueOf(PROBE_DEFAULT)).trim());
            waterWall = Boolean.parseBoolean(p.getProperty("waterWall", String.valueOf(WATER_WALL_DEFAULT)).trim());
            NativeServices.log("walk bodies: switches from " + switchFile + ": separation=" + separation + " bodySweep=" + sweep + " probe=" + probe + " waterWall=" + waterWall
                    + " (cost so far: " + tickLine() + "; counters reset)");
            tickCount = 0; tickNs = 0; tickMaxNs = 0; java.util.Arrays.fill(tickHist, 0L);
            steps = sweptWall = sweptBody = slid = stopped = noShape = wallLegacy = refusedBody = refusedWater = 0;
        } catch (Exception e) { NativeServices.log("walk bodies: switch file " + switchFile + " unreadable: " + e); }
    }

    // ------------------------------------------------------------------ timing + probe
    long tickCount, tickNs, tickMaxNs, refusedBody, refusedWall;
    final long[] tickHist = new long[40];   // 0.05 ms buckets up to 2 ms

    void tickTime(long ns) {
        tickCount++; tickNs += ns; if (ns > tickMaxNs) tickMaxNs = ns;
        int b = (int) Math.min(tickHist.length - 1, ns / 50000L);
        tickHist[b]++;
    }

    String tickLine() {
        long n = tickCount, cum = 0; int p99 = tickHist.length - 1, p50 = -1;
        for (int i = 0; i < tickHist.length; i++) { cum += tickHist[i]; if (p50 < 0 && cum * 2 >= n) p50 = i; if (cum * 100 >= n * 99) { p99 = i; break; } }
        return String.format(Locale.ROOT, "walk tick: %d ticks avg %.3f ms p50 <%.2f p99 <%.2f max %.2f ms", n, n == 0 ? 0.0 : tickNs / 1e6 / n,
                (p50 + 1) * 0.05, (p99 + 1) * 0.05, tickMaxNs / 1e6);
    }

    /**
     * Probe (dfhost.walk.probe / switch file, TEST): once a second, every grid body that is a local walker (a monster) within
     * 25 m of a player: the deepest overlap with another body (R - centre distance of two cylinders whose heights overlap), and
     * the gap to its nearest body (centre distance - R). One summary line plus one line per such monster.
     */
    private long nextProbe;
    private SensorService.Obj[] players = new SensorService.Obj[16];
    static boolean isPlayer(SensorService.Obj o) { int os = o.engine.getObjectSpaceGUID(); return os >= 50000 && os < 1100000; }
    void maybeProbe(long nowMs) {
        if (!probe || nowMs < nextProbe) return;
        nextProbe = nowMs + 1000;
        int np = 0;
        for (int i = 0; i < gN; i++) if (isPlayer(items[i])) { if (np == players.length) players = java.util.Arrays.copyOf(players, np * 2); players[np++] = items[i]; }
        StringBuilder sb = new StringBuilder();
        int n = 0, overl = 0; float maxDepth = 0f, sumGap = 0f; int gaps = 0;
        for (int i = 0; i < gN; i++) {
            SensorService.Obj o = items[i];
            if (o.remoteReplica || o.remoteDriven || isPlayer(o)) continue;
            int os = o.engine.getObjectSpaceGUID();
            SensorService.Obj near = null; float nd = Float.MAX_VALUE;
            for (int q = 0; q < np; q++) { SensorService.Obj p = players[q]; float d = (float) Math.hypot(p.x - o.x, p.z - o.z); if (d < nd) { nd = d; near = p; } }
            if (near == null || nd > 25f) continue;
            n++;
            float depth = 0f, gap = Float.MAX_VALUE; String with = "-", gapWith = "-";
            Shape sa = gShape[i];
            for (int j = 0; j < gN; j++) {
                if (j == i) continue;
                SensorService.Obj b = items[j];
                if (Math.abs(b.x - o.x) > 15f || Math.abs(b.z - o.z) > 15f) continue;
                if (b.engine.getObjectSpaceGUID() == os && b.engine.getObjectGUID() == o.engine.getObjectGUID()) continue;
                Shape sb2 = gShape[j];
                for (int a = 0; a < sa.n; a++) for (int c = 0; c < sb2.n; c++) {
                    float ay0 = o.y + sa.cyl[5 * a + 3], ay1 = o.y + sa.cyl[5 * a + 4], by0 = b.y + sb2.cyl[5 * c + 3], by1 = b.y + sb2.cyl[5 * c + 4];
                    if (by1 <= ay0 || by0 >= ay1) continue;
                    float ax = o.x + gCos[i] * sa.cyl[5 * a] + gSin[i] * sa.cyl[5 * a + 1], az = o.z - gSin[i] * sa.cyl[5 * a] + gCos[i] * sa.cyl[5 * a + 1];
                    float bx = b.x + gCos[j] * sb2.cyl[5 * c] + gSin[j] * sb2.cyl[5 * c + 1], bz = b.z - gSin[j] * sb2.cyl[5 * c] + gCos[j] * sb2.cyl[5 * c + 1];
                    float R = sa.cyl[5 * a + 2] + sb2.cyl[5 * c + 2], d = (float) Math.hypot(ax - bx, az - bz);
                    if (R - d > depth) { depth = R - d; with = tag(b); }
                    if (d - R < gap) { gap = d - R; gapWith = tag(b); }
                }
            }
            if (depth > 0.01f) overl++;
            if (depth > maxDepth) maxDepth = depth;
            if (gap < Float.MAX_VALUE && gap >= 0f) { sumGap += gap; gaps++; }
            if (sb.length() < 6000) sb.append(String.format(Locale.ROOT, "\n   walk-probe m=%s %s pos=%.2f,%.2f,%.2f r=%.2f dPlayer=%.2f overlap=%.2f(%s) gap=%.2f(%s)",
                    tag(o), sa.name, o.x, o.y, o.z, sa.radius(), nd, depth, with, gap == Float.MAX_VALUE ? -1f : gap, gapWith));
        }
        if (n == 0) return;
        // [staging 2026-10-30] TEST: a faithful player sword swing (DiscService fan: 10 rays, 60 deg, reach 2.0074 m, eye height,
        // aimed at the chest of the monsters within 3 m) - how many of the crowd one swing would hit (first body on each ray)
        DiscService ds = disc();
        for (int q = 0; q < np && ds != null; q++) {
            SensorService.Obj pl = players[q];
            float cx = 0, cy = 0, cz = 0; int k = 0;
            for (int i = 0; i < gN; i++) {
                SensorService.Obj o = items[i];
                if (o.remoteReplica || o.remoteDriven || isPlayer(o)) continue;
                if (Math.hypot(o.x - pl.x, o.z - pl.z) > 3f || Math.abs(o.y - pl.y) > 3f) continue;
                cx += o.x; cy += o.y; cz += o.z; k++;
            }
            if (k == 0) continue;
            cx /= k; cy /= k; cz /= k;
            spenefett.util.SFVector3 eye = new spenefett.util.SFVector3(pl.x, pl.y + 1.6f, pl.z);
            spenefett.util.SFVector3 dir = new spenefett.util.SFVector3(cx - pl.x, cy + 1.0f - eye.y, cz - pl.z), up = new spenefett.util.SFVector3(0f, 1f, 0f);
            java.util.Set<String> hitSet = new java.util.TreeSet<String>();
            float half = (float) Math.toRadians(30);
            for (int r = 0; r < 10; r++) {
                float[] ray = DiscService.fan(dir, up, (r / 9f - .5f) * 2 * half);
                if (ray == null) break;
                float best = 2.0074418f; String who = null;
                for (int i = 0; i < gN; i++) {
                    SensorService.Obj o = items[i];
                    if (o == pl || isPlayer(o) || Math.hypot(o.x - pl.x, o.z - pl.z) > 5f) continue;
                    DiscService.Body b = ds.missileBody(o);
                    if (b == null || b.box != null) continue;
                    float t = DiscService.bodyRay(b, o, eye, ray, best);
                    if (!Float.isNaN(t) && t < best) { best = t; who = tag(o); }
                }
                if (who != null) hitSet.add(who);
            }
            sb.append(String.format(Locale.ROOT, "\n   walk-probe swing: player %s monsters within 3 m %d, a sword swing at them hits %d %s", tag(pl), k, hitSet.size(), hitSet));
        }
        NativeServices.log(String.format(Locale.ROOT, "walk-probe: monsters near players=%d overlapping=%d maxDepth=%.2f meanGap(non-overlapping)=%.2f separation=%s bodySweep=%s | %s | steps=%d swept wall=%d body=%d slid=%d stopped=%d noShape=%d",
                n, overl, maxDepth, gaps == 0 ? 0.0 : sumGap / gaps, separation, sweep, tickLine(), steps, sweptWall, sweptBody, slid, stopped, noShape) + sb);
    }

    static String tag(SensorService.Obj o) { return o.engine.getObjectSpaceGUID() + ":" + o.engine.getObjectGUID() + (isPlayer(o) ? "P" : ""); }

    String report() {
        return "walk bodies: separation=" + separation + " bodySweep=" + sweep + " waterWall=" + waterWall + " (refused " + refusedWater + ", fallback depth types " + waterFallback + ")"
                + (disc == null ? "" : " dynamic schemes " + disc.dynamicBodies + " (unreadable " + disc.dynamicMissing + ")")
                + " grid=" + gN + " shapes=" + shapes.size() + " lookups=" + shapeLookups
                + " structures=" + sN + " | steps=" + steps + " swept wall=" + sweptWall + " (structures " + sweptStructure + ") body=" + sweptBody + " slid=" + slid + " stopped=" + stopped + " noShape=" + noShape + " legacyWall=" + wallLegacy
                + " | " + tickLine() + (bodySweep == null ? "" : " | " + bodySweep.report());
    }
}
